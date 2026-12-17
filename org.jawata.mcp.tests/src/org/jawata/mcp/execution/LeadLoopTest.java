package org.jawata.mcp.execution;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.jawata.core.host.HostProcesses;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * Stage 24, M12 (D55): a hired lead's brain stays alive while the hires it started in the background are out, and is prompted with each
 * report; its tool-step ceiling is counted across all its turns. Run against the stand-in agent of {@link AcpBrainSessionTest}.
 */
class LeadLoopTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private final HostProcesses host = HostProcesses.system();
    private Path dir;
    private AcpBrainSession.Program agent;
    private final CountDownLatch finishTheChildren = new CountDownLatch(1);
    private final java.util.List<Thread> children = new java.util.ArrayList<>();
    /** How long a hire of {@link #aHireIsOut} waits between closing its registration and keeping its report; 0 keeps it at once. */
    private volatile long gapBeforeRecordMillis;

    @BeforeEach
    void startAgentSource() throws IOException {
        dir = Files.createTempDirectory("jawata-lead-loop-");
        try (InputStream in = LeadLoopTest.class.getResourceAsStream("/test-resources/acp/FakeAcpAgent.java.txt")) {
            assertNotNull(in, "the stand-in agent is not among the test resources");
            Files.write(dir.resolve("FakeAcpAgent.java"), in.readAllBytes());
        }
        Path java = Path.of(System.getProperty("java.home"), "bin", "java");
        agent = new AcpBrainSession.Program(List.of(java.toString(), dir.resolve("FakeAcpAgent.java").toString()),
            Map.of("FAKE_ACP_STATE", dir.toString()));
    }

    @AfterEach
    void removeWhatWasCreated() throws IOException, InterruptedException {
        finishTheChildren.countDown();
        for (Thread child : children) {
            child.join(5_000);
        }
        if (dir != null) {
            try (var walk = Files.walk(dir)) {
                walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
            }
        }
        // whoever creates it removes it: no hire of this test may stay registered as running for the class that runs next in this JVM
        assertEquals(0, HireRegistry.shared().runningCount(), "a hire of this test is still registered as running after the test ended");
    }

    /**
     * A hire this lead's brain started in the background, running on a thread of its own as the engine runs one. It ends a moment after the lead's
     * run has begun, and what it answers is kept after its registration has closed, as the hire tool keeps it.
     * @param workMillis how long the hire works before it reports
     * @param startsWorkWhen released when the hire may begin its work, so a test can fix the order of the hire's report and the lead's brain's first
     *                       answer instead of racing them on a loaded machine; null when the hire works from the moment it starts
     */
    private void aHireIsOut(String leadId, String planId, String answer, long workMillis, CountDownLatch startsWorkWhen) throws InterruptedException {
        CountDownLatch started = new CountDownLatch(1);
        Thread child = new Thread(() -> {
            HireRegistry.shared().nextHireIsBackground();
            try {
                try (HireRegistry.Registration ignored = HireRegistry.shared().begin("developer", "m12 " + planId, "", leadId, Optional.empty())) {
                    HireRegistry.shared().planOpened(planId);
                    started.countDown();
                    if (startsWorkWhen != null && !startsWorkWhen.await(60, TimeUnit.SECONDS)) {
                        return;
                    }
                    Thread.sleep(workMillis);
                } catch (InterruptedException ended) {
                    Thread.currentThread().interrupt();
                    return;
                }
                if (gapBeforeRecordMillis > 0) {
                    try {
                        Thread.sleep(gapBeforeRecordMillis);
                    } catch (InterruptedException cut) {
                        Thread.currentThread().interrupt();
                        return;
                    }
                }
                ObjectNode kept = JSON.createObjectNode().put("plan", planId).put("name", "Joe").put("cleanExit", true).put("answer", answer);
                HireRegistry.shared().record("developer", "m12 " + planId, kept);
            } finally {
                // as the hire tool's own thread does: a hire that ended with no report is let go of, so nothing stays registered
                HireRegistry.shared().releaseUnrecorded("the stand-in hire ended before its report was kept");
            }
        });
        child.setDaemon(true);
        children.add(child);
        child.start();
        assertTrue(started.await(5, TimeUnit.SECONDS), "the hire did not start");
    }

    private HiredBrain.Outcome runAsLead(String prompt, HiredBrain.Ceilings ceilings, String leadId, HireRegistry.Inbox inbox) throws Exception {
        return AcpBrainSession.runAsLead(host, agent, HireSite.in(dir), prompt, null, List.of(), Optional.empty(), ceilings, null, null, update -> { },
            inbox, leadId, null, text -> java.util.Optional.empty(), null);
    }

    @Test
    @DisplayName("28h-bugfixes 1b H1: a lead keeps waiting for the report of a hire whose registration has closed and whose report is not kept yet, and reads it as a new turn")
    void aLeadWaitsForAReportKeptAfterItsHiresRegistrationClosed() throws Exception {
        String lead = "h1b-lead-gap";
        HireRegistry.Inbox watching = HireRegistry.shared().inboxFor(lead);
        // The hire closes its registration after 0.5 s and keeps its report 3 s later, three of the lead's one-second looks.
        gapBeforeRecordMillis = 3_000;
        aHireIsOut(lead, "h1b-child-gap", "the code is written", 500, null);

        HiredBrain.Outcome reported = runAsLead("REMEMBER:bluebird", HiredBrain.Ceilings.of(Duration.ofSeconds(60)), lead, watching);

        assertTrue(reported.text().contains("report read: Hire: Joe · developer (h1b-child-gap)"),
            "the lead ended before the report of its hire, which had closed its registration and not yet kept the report: " + reported.text());
    }

    @Test
    @DisplayName("28h-bugfixes 1b H3: the engine keeps whether a lead is working in its turn or waiting for its hires, since when, and for whom")
    void theEngineKeepsWhetherALeadWorksOrWaits() throws Exception {
        String lead = "h3-lead-states";
        HireRegistry.Registration leadRun = HireRegistry.shared().begin("pm", "h3 a lead that works and waits", "", "h3-main", Optional.empty());
        List<java.util.Map<String, Object>> seen = new java.util.concurrent.CopyOnWriteArrayList<>();
        List<java.util.Map<String, Object>> inTheTurn = new java.util.concurrent.CopyOnWriteArrayList<>();
        java.util.concurrent.atomic.AtomicBoolean looking = new java.util.concurrent.atomic.AtomicBoolean(true);
        // the hire starts its work only once the engine says the lead waits, so a lead's turn that a loaded machine makes longer than a fixed work
        // time cannot end after the hire is done (a run beside three other suites saw the lead only working): an engine that never says
        // waiting leaves the hire unstarted and the waiting assertions red
        CountDownLatch leadWaits = new CountDownLatch(1);
        Thread looker = new Thread(() -> {
            while (looking.get()) {
                HireRegistry.shared().factsOf(lead).ifPresent(facts -> {
                    seen.add(facts);
                    if ("waiting".equals(facts.get("state"))) {
                        leadWaits.countDown();
                    }
                });
                try {
                    Thread.sleep(50);
                } catch (InterruptedException ended) {
                    return;
                }
            }
        });
        try {
            HireRegistry.shared().planOpened(lead);
            HireRegistry.Inbox watching = HireRegistry.shared().inboxFor(lead);
            aHireIsOut(lead, "h3-child-states", "the code is written", 500, leadWaits);
            looker.start();
            AcpBrainSession.runAsLead(host, agent, HireSite.in(dir), "REMEMBER:bluebird", null, List.of(), Optional.empty(),
                HiredBrain.Ceilings.of(Duration.ofSeconds(60)), text -> HireRegistry.shared().factsOf(lead).ifPresent(inTheTurn::add),
                null, update -> { }, watching, lead, null, text -> java.util.Optional.empty(), null);
        } finally {
            looking.set(false);
            looker.join(5_000);
            children.get(children.size() - 1).join(10_000);
            leadRun.close();
        }

        java.util.Optional<java.util.Map<String, Object>> waiting = seen.stream().filter(facts -> "waiting".equals(facts.get("state"))).findFirst();
        assertAll(
            () -> assertFalse(inTheTurn.isEmpty(), "the lead's turn streamed no text, so nothing was read during it"),
            () -> assertTrue(inTheTurn.stream().allMatch(facts -> "working".equals(facts.get("state"))), "read during its turn the lead was not working: " + inTheTurn),
            () -> assertTrue(seen.stream().anyMatch(facts -> "working".equals(facts.get("state"))), "the lead was never seen working: " + seen),
            () -> assertTrue(waiting.isPresent(), "the lead was never seen waiting while its hire worked: " + seen),
            () -> assertTrue(waiting.map(facts -> facts.get("waitingFor") instanceof List<?> names && !names.isEmpty()).orElse(false),
                "waiting did not say for whom: " + waiting),
            () -> assertTrue(seen.stream().allMatch(facts -> facts.get("sinceSeconds") instanceof Number), "a state came without since when: " + seen));
    }

    /** The row of one hire in what asking the team answered, looked up through the tree of hires under hires. */
    @SuppressWarnings("unchecked")
    private static java.util.Map<String, Object> rowOf(java.util.Map<String, Object> answered, String planId) {
        java.util.Deque<Object> rows = new java.util.ArrayDeque<>(answered == null ? List.of() : (List<Object>) answered.getOrDefault("team", List.of()));
        while (!rows.isEmpty()) {
            java.util.Map<String, Object> row = (java.util.Map<String, Object>) rows.pop();
            if (planId.equals(row.get("planId"))) {
                return row;
            }
            rows.addAll((List<Object>) row.getOrDefault("team", List.of()));
        }
        return java.util.Map.of();
    }

    /** Waits until the engine sees this lead waiting for its hires, so a question finds it between its turns. */
    private static void untilWaiting(String lead) throws InterruptedException {
        long until = System.currentTimeMillis() + 20_000;
        while (!HireRegistry.shared().factsOf(lead).map(facts -> "waiting".equals(facts.get("state"))).orElse(false)
            && System.currentTimeMillis() < until) {
            Thread.sleep(50);
        }
    }

    @Test
    @DisplayName("28h-bugfixes 1b H4 (a): a waiting lead that is asked answers in its own words in an answer-only turn, then goes on waiting for its hire and reads its report")
    void aWaitingLeadAnswersAQuestionInItsOwnWordsAndGoesOnWaiting() throws Exception {
        String lead = "h4-lead-waiting";
        HireRegistry.Registration leadRun = HireRegistry.shared().begin("pm", "h4 a waiting lead is asked", "", "h4-main-a", Optional.empty());
        java.util.concurrent.atomic.AtomicReference<java.util.Map<String, Object>> asked = new java.util.concurrent.atomic.AtomicReference<>();
        java.util.concurrent.atomic.AtomicReference<java.util.Map<String, Object>> afterwards = new java.util.concurrent.atomic.AtomicReference<>(java.util.Map.of());
        java.util.concurrent.atomic.AtomicBoolean hireStillOut = new java.util.concurrent.atomic.AtomicBoolean();
        java.util.concurrent.CountDownLatch askedNow = new java.util.concurrent.CountDownLatch(1);
        Thread asker = new Thread(() -> {
            try {
                untilWaiting(lead);
                asked.set(HireRegistry.shared().askTeam("h4-main-a", "main", "what are you doing?", 30_000));
                askedNow.countDown();
                Thread.sleep(300);
                afterwards.set(HireRegistry.shared().factsOf(lead).orElse(java.util.Map.of()));
                hireStillOut.set(HireRegistry.shared().isRunningPlan("h4-child-a"));
            } catch (InterruptedException ended) {
                Thread.currentThread().interrupt();
            }
        });
        HiredBrain.Outcome outcome;
        try {
            HireRegistry.shared().planOpened(lead);
            HireRegistry.Inbox watching = HireRegistry.shared().inboxFor(lead);
            aHireIsOut(lead, "h4-child-a", "the code is written", 5_000, askedNow);
            asker.start();
            outcome = runAsLead("REMEMBER:bluebird", HiredBrain.Ceilings.of(Duration.ofSeconds(60)), lead, watching);
        } finally {
            askedNow.countDown();
            asker.join(15_000);
            children.get(children.size() - 1).join(10_000);
            leadRun.close();
        }

        java.util.Map<String, Object> row = rowOf(asked.get(), lead);
        HiredBrain.Outcome ran = outcome;
        assertAll(
            () -> assertEquals("answer: bluebird; tests green", row.get("says"), "the lead did not answer in its own words, from its own session: " + asked.get()),
            () -> assertEquals("its own words", row.get("saysIs"), "the answer is not marked as the agent's own: " + row),
            () -> assertEquals("waiting", afterwards.get().get("state"), "after its answer the lead did not go back to waiting: " + afterwards.get()),
            () -> assertTrue(afterwards.get().get("waitingFor") instanceof List<?> names && !names.isEmpty(), "after its answer the lead waits for nobody: " + afterwards.get()),
            () -> assertTrue(hireStillOut.get(), "the lead's hire was not out any more right after the answer"),
            () -> assertTrue(ran.text().contains("report read: Hire: Joe · developer (h4-child-a)"), "after its answer the lead never read its hire's report: " + ran.text()),
            () -> assertEquals(0, ran.toolSteps(), "the answer-only turn made a tool call"),
            () -> assertTrue(ran.clean(), "the lead's run did not end cleanly: " + ran.stderrTail()));
    }

    @Test
    @DisplayName("28h-bugfixes H10: a lead that ends a turn with an Upward message while its hire is out puts it to its own lead, which gets a turn "
        + "with it; the answer comes back to the first lead as its next turn, and meanwhile it reads as waiting for its lead (the 2026-12-04 standoff)")
    void aLeadsUpwardMessageReachesItsLeadAndTheAnswerComesBack() throws Exception {
        UpwardRun run = upwardRun();

        assertAll(
            () -> assertTrue(run.pmSaid().contains("cleared: bluebird"), "the lead above never got a turn with the Upward message: " + run.pmSaid()),
            () -> assertTrue(run.ceSaid().contains("got the lead's answer: cleared"), "the answer of the lead above never came back as a turn: " + run.ceSaid()),
            () -> assertTrue(run.ceSaid().contains("report read: Hire: Joe"), "after its lead's answer the lead below no longer read its hire's report: " + run.ceSaid()),
            () -> assertFalse(run.ceWaitedFor().isEmpty() || run.ceWaitedFor().contains(""), "while its Upward message was open the lead below never read as waiting for its lead: " + run.ceWaitedFor()),
            () -> assertTrue(run.pmOutcome().text().contains("report read: Hire: Henrik"), "the lead above never read the report of the lead below: " + run.pmOutcome().text()),
            () -> assertTrue(run.pmOutcome().clean(), "the lead above did not end cleanly: " + run.pmOutcome().stderrTail()));
    }

    @Test
    @DisplayName("28h-bugfixes 2b-B row 1: with a brain that is slow to open its session, a lead's upward message still reaches its lead, the answer comes back to the lead below as its next turn, and the lead below still reads its hire's report")
    void anUpwardMessageComesBackWhenTheBrainsAreSlowToStart() throws Exception {
        Path java = Path.of(System.getProperty("java.home"), "bin", "java");
        agent = new AcpBrainSession.Program(List.of(java.toString(), dir.resolve("FakeAcpAgent.java").toString()),
            Map.of("FAKE_ACP_STATE", dir.toString(), "FAKE_ACP_SLOW_NEW", "9000"));
        UpwardRun run = upwardRun();

        assertAll(
            () -> assertTrue(run.pmSaid().contains("cleared: bluebird"), "the lead above never got a turn with the Upward message: " + run.pmSaid()),
            () -> assertTrue(run.ceSaid().contains("got the lead's answer: cleared"), "the answer of the lead above never came back as a turn: " + run.ceSaid()),
            () -> assertTrue(run.ceSaid().contains("report read: Hire: Joe"), "after its lead's answer the lead below no longer read its hire's report: " + run.ceSaid()),
            () -> assertFalse(run.ceWaitedFor().isEmpty() || run.ceWaitedFor().contains(""), "while its Upward message was open the lead below never read as waiting for its lead: " + run.ceWaitedFor()),
            () -> assertTrue(run.pmOutcome().text().contains("report read: Hire: Henrik"), "the lead above never read the report of the lead below: " + run.pmOutcome().text()),
            () -> assertTrue(run.pmOutcome().clean(), "the lead above did not end cleanly: " + run.pmOutcome().stderrTail()));
    }

    @Test
    @DisplayName("28h-bugfixes C1b-2 audit: a lead that writes the same Upward message again after its lead answered does not send it up again, "
        + "so the two leads do not trade the same question and answer for as long as its hire works")
    void theSameUpwardMessageGoesUpOnlyOnce() throws Exception {
        Files.writeString(dir.resolve("stubborn.marker"), "again");
        UpwardRun run = upwardRun();

        assertAll(
            () -> assertEquals(1, run.pmSaid().split("cleared: bluebird", -1).length - 1, "THE CLAIM: the same Upward message went up again: " + run.pmSaid()),
            () -> assertTrue(run.ceSaid().contains("report read: Hire: Joe"), "the lead below no longer read its hire's report: " + run.ceSaid()),
            () -> assertTrue(run.pmOutcome().clean(), "the lead above did not end cleanly: " + run.pmOutcome().stderrTail()));
    }

    /** What a stand-in pm and the chief engineer it hired said and showed in one run of the Upward channel (28h-bugfixes H10). */
    private record UpwardRun(String pmSaid, String ceSaid, java.util.Set<String> ceWaitedFor, HiredBrain.Outcome pmOutcome) {
    }

    /**
     * Runs a stand-in pm that hired a stand-in chief engineer; the chief engineer ends its first turn with an Upward message while a developer of
     * its own works, and reports to the pm when it is done. Nothing in the run depends on how long anything takes (28h-bugfixes 2b-B row 1): the
     * pm's answer is held until the engine has shown the open question to this test, and the developer's report comes only after the chief
     * engineer has been given its lead's answer, so the order of the turns is fixed whatever a slow machine or a slow brain takes.
     */
    private UpwardRun upwardRun() throws Exception {
        String pm = "h10-pm";
        String ce = "h10-ce";
        HireRegistry.Registration pmRun = HireRegistry.shared().begin("pm", "h10 the lead above", "", "h10-main", Optional.empty());
        StringBuilder pmSaid = new StringBuilder();
        // a buffer, since the chief engineer's turns stream on another thread that the developer's latch reads
        StringBuffer ceSaid = new StringBuffer();
        CountDownLatch answerGiven = new CountDownLatch(1);
        java.util.Set<String> ceWaitedFor = java.util.concurrent.ConcurrentHashMap.newKeySet();
        java.util.concurrent.atomic.AtomicBoolean looking = new java.util.concurrent.atomic.AtomicBoolean(true);
        Thread looker = new Thread(() -> {
            while (looking.get()) {
                HireRegistry.shared().factsOf(ce).map(facts -> facts.get("waitingForLead")).ifPresent(whom -> {
                    ceWaitedFor.add(String.valueOf(whom));
                    // the question is seen open, so the pm's answer may now be given
                    try {
                        Files.deleteIfExists(dir.resolve("hold-answer"));
                    } catch (IOException ignored) {
                        // the answer is then held until the run's end, which fails the run instead of hanging it
                    }
                });
                try {
                    Thread.sleep(20);
                } catch (InterruptedException ended) {
                    return;
                }
            }
        });
        CountDownLatch ceStarted = new CountDownLatch(1);
        Thread chiefEngineer = new Thread(() -> {
            HireRegistry.shared().nextHireIsBackground();
            try {
                try (HireRegistry.Registration ignored = HireRegistry.shared().begin("chief-engineer", "h10 the lead below", "", pm, Optional.empty())) {
                    HireRegistry.shared().planOpened(ce);
                    HireRegistry.Inbox ceInbox = HireRegistry.shared().inboxFor(ce);
                    ceStarted.countDown();
                    aHireIsOut(ce, "h10-dev", "the code is written", 500, answerGiven);
                    HiredBrain.Outcome ceOutcome = AcpBrainSession.runAsLead(host, agent, HireSite.in(dir), "NEEDLEAD", null, List.of(), Optional.empty(),
                        HiredBrain.Ceilings.of(Duration.ofSeconds(60)), text -> {
                            ceSaid.append(text);
                            if (ceSaid.indexOf("got the lead's answer") >= 0) {
                                answerGiven.countDown();
                            }
                        }, null, update -> { }, ceInbox, ce, null, text -> Optional.empty(), null);
                    ObjectNode kept = JSON.createObjectNode().put("plan", ce).put("name", "Henrik").put("cleanExit", true).put("answer", ceOutcome.text());
                    HireRegistry.shared().record("chief-engineer", "h10 the lead below", kept);
                }
            } catch (Exception failed) {
                ceSaid.append(" FAILED: ").append(failed);
            } finally {
                HireRegistry.shared().releaseUnrecorded("the stand-in chief engineer ended before its report was kept");
            }
        });
        chiefEngineer.setDaemon(true);
        HiredBrain.Outcome pmOutcome;
        // the pm's answer is held until the looker has seen the open question (the stand-in removes this file then)
        Files.writeString(dir.resolve("hold-answer"), "held");
        try {
            HireRegistry.shared().planOpened(pm);
            HireRegistry.Inbox pmInbox = HireRegistry.shared().inboxFor(pm);
            chiefEngineer.start();
            assertTrue(ceStarted.await(5, TimeUnit.SECONDS), "the chief engineer did not start");
            looker.start();
            pmOutcome = AcpBrainSession.runAsLead(host, agent, HireSite.in(dir), "REMEMBER:bluebird", null, List.of(), Optional.empty(),
                HiredBrain.Ceilings.of(Duration.ofSeconds(60)), pmSaid::append, null, update -> { }, pmInbox, pm, null, text -> Optional.empty(), null);
        } finally {
            // a run that failed before the answer came must not leave the developer waiting for it
            answerGiven.countDown();
            chiefEngineer.join(30_000);
            looking.set(false);
            looker.join(5_000);
            pmRun.close();
        }
        return new UpwardRun(pmSaid.toString(), ceSaid.toString(), ceWaitedFor, pmOutcome);
    }

    @Test
    @DisplayName("28h-bugfixes 1b H4 (b): a lead asked in its turn and a hire that works are answered from the engine's facts at once; the lead gets the question when its turn ends and answers it in its own words")
    void aWorkingLeadIsAnsweredFromTheFactsAndGetsTheQuestionWhenItsTurnEnds() throws Exception {
        String lead = "h4-lead-working";
        HireRegistry.Registration leadRun = HireRegistry.shared().begin("pm", "h4 a working lead is asked", "", "h4-main-b", Optional.empty());
        java.util.concurrent.atomic.AtomicReference<java.util.Map<String, Object>> asked = new java.util.concurrent.atomic.AtomicReference<>();
        java.util.concurrent.atomic.AtomicReference<String> lateAnswer = new java.util.concurrent.atomic.AtomicReference<>("");
        java.util.concurrent.atomic.AtomicBoolean looking = new java.util.concurrent.atomic.AtomicBoolean(true);
        Thread looker = new Thread(() -> {
            while (looking.get() && lateAnswer.get().isEmpty()) {
                HireRegistry.shared().lastAnswerOf(lead).ifPresent(lateAnswer::set);
                try {
                    Thread.sleep(50);
                } catch (InterruptedException ended) {
                    return;
                }
            }
        });
        java.util.concurrent.CountDownLatch askedNow = new java.util.concurrent.CountDownLatch(1);
        try {
            HireRegistry.shared().planOpened(lead);
            HireRegistry.Inbox watching = HireRegistry.shared().inboxFor(lead);
            aHireIsOut(lead, "h4-child-b", "the code is written", 5_000, askedNow);
            looker.start();
            // asked while its first turn streams, from the brain's own text: the lead is inside a turn, and so is its hire
            AcpBrainSession.runAsLead(host, agent, HireSite.in(dir), "STREAM", null, List.of(), Optional.empty(),
                HiredBrain.Ceilings.of(Duration.ofSeconds(60)), text -> {
                    if (asked.get() == null) {
                        asked.set(HireRegistry.shared().askTeam("h4-main-b", "main", "what are you doing?", 30_000));
                        askedNow.countDown();
                    }
                }, null, update -> { }, watching, lead, null, text -> java.util.Optional.empty(), null);
        } finally {
            askedNow.countDown();
            looking.set(false);
            looker.join(5_000);
            children.get(children.size() - 1).join(10_000);
            leadRun.close();
        }

        java.util.Map<String, Object> leadRow = rowOf(asked.get(), lead);
        java.util.Map<String, Object> hireRow = rowOf(asked.get(), "h4-child-b");
        assertAll(
            () -> assertFalse(leadRow.containsKey("says"), "a lead inside its turn was asked, which would cancel the turn: " + leadRow),
            () -> assertEquals("the engine, from what ran", leadRow.get("answeredBy"), "the working lead's answer is not marked as the engine's: " + leadRow),
            () -> assertTrue(leadRow.get("facts") instanceof java.util.Map<?, ?> facts && "working".equals(facts.get("state")), "the working lead's facts: " + leadRow),
            () -> assertEquals("when its turn ends", leadRow.get("questionDelivered"), "the working lead was not promised the question: " + leadRow),
            () -> assertEquals("the engine, from what ran", hireRow.get("answeredBy"), "the working hire under the lead is missing or not answered from the facts: " + asked.get()),
            () -> assertEquals("answer: nothing; tests green", lateAnswer.get(), "the lead was never given the question when its turn ended, or did not answer it in its own words"),
            () -> assertEquals(2, asked.get() == null ? -1 : ((java.util.Map<?, ?>) asked.get().get("counts")).get("hires"), "not every hire under main was counted: " + asked.get()),
            () -> assertEquals(2, asked.get() == null ? -1 : ((java.util.Map<?, ?>) asked.get().get("counts")).get("fromFacts"), "the engine's own count of answers from the facts: " + asked.get()));
    }

    @Test
    @DisplayName("28h-bugfixes 1b H4 (c): an answer that says the tests are green after the hire's last run_tests had a failure is marked claim not backed; after a green run it is not")
    void aClaimThatDisagreesWithWhatRanIsMarkedNotBacked() throws Exception {
        String lead = "h4-lead-claims";
        HireRegistry.Registration leadRun = HireRegistry.shared().begin("pm", "h4 a lead's claim is checked", "", "h4-main-c", Optional.empty());
        java.util.concurrent.atomic.AtomicReference<java.util.Map<String, Object>> afterRed = new java.util.concurrent.atomic.AtomicReference<>();
        java.util.concurrent.atomic.AtomicReference<java.util.Map<String, Object>> afterGreen = new java.util.concurrent.atomic.AtomicReference<>();
        java.util.concurrent.CountDownLatch askedTwice = new java.util.concurrent.CountDownLatch(1);
        Thread asker = new Thread(() -> {
            try {
                untilWaiting(lead);
                HireRegistry.shared().noteTestResult(lead, 13, 12, 1);
                afterRed.set(HireRegistry.shared().askTeam("h4-main-c", "main", "are the tests green?", 30_000));
                HireRegistry.shared().noteTestResult(lead, 13, 13, 0);
                afterGreen.set(HireRegistry.shared().askTeam("h4-main-c", "main", "are the tests green?", 30_000));
                askedTwice.countDown();
            } catch (InterruptedException ended) {
                Thread.currentThread().interrupt();
            }
        });
        try {
            HireRegistry.shared().planOpened(lead);
            HireRegistry.Inbox watching = HireRegistry.shared().inboxFor(lead);
            aHireIsOut(lead, "h4-child-c", "the code is written", 6_000, askedTwice);
            asker.start();
            runAsLead("REMEMBER:bluebird", HiredBrain.Ceilings.of(Duration.ofSeconds(60)), lead, watching);
        } finally {
            askedTwice.countDown();
            asker.join(15_000);
            children.get(children.size() - 1).join(10_000);
            leadRun.close();
        }

        java.util.Map<String, Object> red = rowOf(afterRed.get(), lead);
        java.util.Map<String, Object> green = rowOf(afterGreen.get(), lead);
        assertAll(
            () -> assertEquals("answer: bluebird; tests green", red.get("says"), "the lead was not asked: " + afterRed.get()),
            () -> assertEquals("claim not backed: it says the tests are green; its last run_tests had 1 of 13 failing", red.get("claim"),
                "a green claim after a red run is not marked: " + red),
            () -> assertTrue(red.get("facts") instanceof java.util.Map<?, ?> facts && "12 of 13 passed, 1 failed".equals(facts.get("lastTests")),
                "the facts do not carry the last test run: " + red),
            () -> assertEquals(1, afterRed.get() == null ? -1 : ((java.util.Map<?, ?>) afterRed.get().get("counts")).get("claimsNotBacked")),
            () -> assertEquals("answer: bluebird; tests green", green.get("says"), "the lead was not asked the second time: " + afterGreen.get()),
            () -> assertTrue(String.valueOf(green.get("claim")).startsWith("backed"), "CONTROL: a green claim after a green run is not marked backed: " + green));
    }

    @Test
    @DisplayName("a lead with a hire out is prompted with its report and answers it; a lead with nothing out ends after its first turn")
    void aLeadIsPromptedWithTheReportOfAHireItStarted() throws Exception {
        // THE CONTROL: nothing is out, so the run is one turn, as it was.
        HiredBrain.Outcome alone = runAsLead("REMEMBER:bluebird", HiredBrain.Ceilings.of(Duration.ofSeconds(60)), "m12-lead-alone",
            HireRegistry.shared().inboxFor("m12-lead-alone"));

        String lead = "m12-lead-reported";
        HireRegistry.Inbox watching = HireRegistry.shared().inboxFor(lead);
        aHireIsOut(lead, "m12-child-report", "the code is written", 1_500, null);
        HiredBrain.Outcome reported = runAsLead("REMEMBER:bluebird", HiredBrain.Ceilings.of(Duration.ofSeconds(60)), lead, watching);

        assertAll(
            () -> assertEquals("noted", alone.text(), "a lead with nothing out was prompted again"),
            () -> assertTrue(reported.text().contains("report read: Hire: Joe · developer (m12-child-report)"),
                "the lead was never prompted with the report of its hire: " + reported.text()),
            () -> assertTrue(reported.clean(), "the lead's run did not end cleanly: " + reported.stderrTail()));
    }

    private HiredBrain.Outcome runWithChecks(String leadId, java.util.function.Function<String, Optional<AcpBrainSession.OpenCheck>> open)
            throws Exception {
        return AcpBrainSession.runAsLead(host, agent, HireSite.in(dir), "REMEMBER:bluebird", null, List.of(), Optional.empty(),
            HiredBrain.Ceilings.of(Duration.ofSeconds(60)), null, null, update -> { }, HireRegistry.shared().inboxFor(leadId), leadId, null, open, null);
    }

    @Test
    @DisplayName("28h design step 9: a lead whose declared check is still open gets another turn that says so; one that moves nothing gets no further one, one that moves gets one more")
    void aLeadWithAnOpenCheckGetsAnotherTurnWhileItMakesProgress() throws Exception {
        String told = "ASKGREETING: answered at once";
        List<String> askedWith = new java.util.ArrayList<>();
        HiredBrain.Outcome closed = runWithChecks("d9-closes", text -> {
            askedWith.add(text);
            return askedWith.size() == 1 ? Optional.of(new AcpBrainSession.OpenCheck(0, told)) : Optional.empty();
        });
        int[] stuck = {0};
        HiredBrain.Outcome unmoved = runWithChecks("d9-stuck", text -> {
            stuck[0]++;
            return Optional.of(new AcpBrainSession.OpenCheck(0, told));
        });
        int[] moving = {0};
        runWithChecks("d9-moves", text -> {
            moving[0]++;
            return Optional.of(new AcpBrainSession.OpenCheck(moving[0] == 1 ? 0 : 1, told));
        });

        assertAll(
            () -> assertEquals(List.of("noted", "told"), askedWith, "the lead was not given another turn that says what is open"),
            () -> assertEquals("told", closed.text()),
            () -> assertEquals(2, stuck[0], "a check that did not move: asked, one more turn, asked again, no further turn"),
            () -> assertTrue(unmoved.clean(), "left work open is the checks' verdict, not a stopped run: " + unmoved.stoppedBy()),
            () -> assertEquals(3, moving[0], "a check that moved once earns exactly one more turn"));
    }

    @Test
    @DisplayName("28h-C27-15 and -18: a lead whose brain dies while a hire it started is out ends instead of waiting on, and the hire's report goes up to whoever hired the lead once the lead's run has ended")
    void aLeadWhoseBrainDiedEndsAndHandsTheReportUp() throws Exception {
        String lead = "c27-lead-died";
        String child = "c27-child-of-dead";
        List<HireRegistry.Event> told = new java.util.concurrent.CopyOnWriteArrayList<>();
        Runnable unsubscribe = HireRegistry.shared().subscribe(event -> {
            if (child.equals(event.planId()) && "finished".equals(event.kind())) {
                told.add(event);
            }
        });
        HireRegistry.Registration leadRun = HireRegistry.shared().begin("pm", "c27 a lead whose brain dies", "", "c27-main", Optional.empty());
        try {
            HireRegistry.shared().planOpened(lead);
            HireRegistry.Inbox watching = HireRegistry.shared().inboxFor(lead);
            // The hire's work begins when the brain's first answer has streamed, and the stand-in is killed 300 ms after it answers, so the report
            // comes 1.2 s after the brain is gone whatever time the stand-in took to start: started at once, the hire could report before a slow
            // start had answered, and the brain then died in the report's turn (the full suite, twice, on a loaded machine).
            CountDownLatch answered = new CountDownLatch(1);
            aHireIsOut(lead, child, "the code is written", 1_500, answered);
            long began = System.nanoTime();
            HiredBrain.Outcome ended = AcpBrainSession.runAsLead(host, agent, HireSite.in(dir), "ANSWERTHENDIE", null, List.of(), Optional.empty(),
                HiredBrain.Ceilings.of(Duration.ofSeconds(60)), text -> {
                    if (text.contains("noted")) {
                        answered.countDown();
                    }
                }, null, update -> { }, watching, lead, null, text -> java.util.Optional.empty(), null);
            long seconds = TimeUnit.NANOSECONDS.toSeconds(System.nanoTime() - began);
            // the hire ends while the lead is still registered, whether the lead saw its brain die while waiting or before it waited
            children.get(children.size() - 1).join(10_000);
            int whileTheLeadRuns = told.size();
            leadRun.close();

            assertAll(
                // The brain's answer streamed before it died: that answer is what let the hire begin its work. The outcome's own text is the LAST
                // turn's, and on a slow machine (the macOS runner) the brain's end is seen after the hire's report came, so the lead was prompted
                // once more and the dead brain's reply is "ended before it answered" (CI 4.6.10, three runs); what this test is about is that the
                // lead then ended at once and handed the report up, which the assertions below say.
                () -> assertEquals(0, answered.getCount(), "CONTROL: the lead's brain did not answer its turn before it died (clean=" + ended.clean() + ", stopped by "
                    + ended.stoppedBy() + ", its text: " + ended.text() + ", its stderr: " + ended.stderrTail() + ")"),
                () -> assertTrue(seconds < 30, "the lead waited on with a dead brain: " + seconds + " s"),
                () -> assertTrue(ended.stoppedBy().isPresent(), "a lead whose brain died with a hire out was reported as a clean run"),
                () -> assertEquals(whileTheLeadRuns + 1, told.size(), "the hire's report did not go up once the lead whose brain died had ended: " + told),
                () -> assertEquals(lead, told.get(told.size() - 1).leadId(), "the report that went up does not name the lead that ended"),
                () -> assertTrue(HireRegistry.shared().undeliveredFor(HireRegistry.shared().rootOf(lead)).stream().anyMatch(e -> child.equals(e.planId())),
                    "the report was not kept for the chat above the lead"));
        } finally {
            leadRun.close();
            unsubscribe.run();
            told.forEach(HireRegistry.shared()::markDelivered);
        }
    }

    @Test
    @DisplayName("28h-C27-18: a report that comes while its lead still runs but reads no inbox any more (its brain's turns are over) is held, and told for the lead's chat once it ends; its hire's finish is told at once, so its card ends")
    void aReportForALeadThatReadsNoInboxIsHeldUntilTheLeadEnds() throws Exception {
        String lead = "c27-lead-no-inbox";
        String child = "c27-child-no-inbox";
        List<HireRegistry.Event> told = new java.util.concurrent.CopyOnWriteArrayList<>();
        Runnable unsubscribe = HireRegistry.shared().subscribe(event -> {
            if (child.equals(event.planId()) && "finished".equals(event.kind())) {
                told.add(event);
            }
        });
        HireRegistry.Registration leadRun = HireRegistry.shared().begin("pm", "c27 a lead that reads no inbox", "", "c27-main-2", Optional.empty());
        try {
            HireRegistry.shared().planOpened(lead);
            aHireIsOut(lead, child, "the code is written", 1_500, null);
            children.get(children.size() - 1).join(10_000);
            int whileTheLeadRuns = told.size();
            boolean keptWhileTheLeadRuns = HireRegistry.shared().undeliveredFor(HireRegistry.shared().rootOf(lead)).stream()
                .anyMatch(e -> child.equals(e.planId()));
            leadRun.close();

            assertAll(
                () -> assertEquals(1, whileTheLeadRuns, "the hire's finish was not told when it finished, so its card stayed running: " + told),
                () -> assertFalse(keptWhileTheLeadRuns, "the report was handed to the chat while its lead still ran"),
                () -> assertEquals(2, told.size(), "the report was not told again once its lead had ended: " + told),
                () -> assertTrue(HireRegistry.shared().undeliveredFor(HireRegistry.shared().rootOf(lead)).stream().anyMatch(e -> child.equals(e.planId())),
                    "the report was not kept for the chat above the lead"));
        } finally {
            leadRun.close();
            unsubscribe.run();
            told.forEach(HireRegistry.shared()::markDelivered);
        }
    }

    @Test
    @DisplayName("28h-C27-18, the C27 audit: a report the lead's run took but never showed its brain, and one that comes after its inbox closed, reach the lead's chat once the lead ends, and not before")
    void aReportTheLeadsBrainWasNeverShownGoesUpWhenItsInboxCloses() throws Exception {
        String lead = "c27-lead-unshown";
        String taken = "c27-child-taken";
        String late = "c27-child-late";
        HireRegistry.Registration leadRun = HireRegistry.shared().begin("pm", "c27 a lead whose run took a report it never showed", "", "c27-main-3", Optional.empty());
        try {
            HireRegistry.shared().planOpened(lead);
            HireRegistry.Inbox inbox = HireRegistry.shared().inboxFor(lead);
            aHireIsOut(lead, taken, "the first is written", 100, null);
            children.get(children.size() - 1).join(10_000);
            List<HireRegistry.Event> got = inbox.await(5_000);
            inbox.close();
            aHireIsOut(lead, late, "the second is written", 100, null);
            children.get(children.size() - 1).join(10_000);
            String chat = HireRegistry.shared().rootOf(lead);
            boolean keptWhileTheLeadRuns = HireRegistry.shared().undeliveredFor(chat).stream()
                .anyMatch(e -> taken.equals(e.planId()) || late.equals(e.planId()));
            leadRun.close();
            List<String> kept = HireRegistry.shared().undeliveredFor(chat).stream().map(HireRegistry.Event::planId).toList();

            assertAll(
                () -> assertEquals(List.of(taken), got.stream().map(HireRegistry.Event::planId).toList(), "CONTROL: the lead's run did not take the first report"),
                () -> assertFalse(keptWhileTheLeadRuns, "a report went to the chat while its lead still ran"),
                () -> assertTrue(kept.contains(taken), "a report the lead's brain was never shown was lost when its inbox closed: " + kept),
                () -> assertTrue(kept.contains(late), "a report that came after the inbox closed was lost: " + kept));
        } finally {
            leadRun.close();
            HireRegistry.shared().undeliveredFor(HireRegistry.shared().rootOf(lead)).forEach(HireRegistry.shared()::markDelivered);
        }
    }

    @Test
    @DisplayName("the full suite, 2026-11-20: a brain whose output ends in the turn that showed it a report, while its process is still seen alive, has not read the report: it reaches the lead's chat and the lead is reported stopped")
    void aReportShownToABrainWhoseOutputEndedIsNotTakenAsRead() throws Exception {
        String lead = "c27-lead-output-ended";
        String child = "c27-child-output-ended";
        HireRegistry.Registration leadRun = HireRegistry.shared().begin("pm", "c27 a lead whose brain's output ends", "", "c27-main-5", Optional.empty());
        try {
            HireRegistry.shared().planOpened(lead);
            HireRegistry.Inbox watching = HireRegistry.shared().inboxFor(lead);
            aHireIsOut(lead, child, "the code is written", 1_500, null);
            HiredBrain.Outcome ended = runAsLead("ANSWERTHENCLOSE", HiredBrain.Ceilings.of(Duration.ofSeconds(60)), lead, watching);
            children.get(children.size() - 1).join(10_000);
            boolean keptWhileTheLeadRuns = HireRegistry.shared().undeliveredFor(HireRegistry.shared().rootOf(lead)).stream()
                .anyMatch(e -> child.equals(e.planId()));
            leadRun.close();

            assertAll(
                () -> assertTrue(ended.text().contains("ended before it answered"), "CONTROL: the brain answered the report's turn: " + ended.text()),
                () -> assertTrue(ended.stoppedBy().isPresent(), "a lead whose brain's output ended with a report unread was reported as a clean run"),
                () -> assertFalse(keptWhileTheLeadRuns, "the report went to the chat while its lead still ran"),
                () -> assertTrue(HireRegistry.shared().undeliveredFor(HireRegistry.shared().rootOf(lead)).stream().anyMatch(e -> child.equals(e.planId())),
                    "the report shown to a brain whose output ended was taken as read and lost"));
        } finally {
            leadRun.close();
            HireRegistry.shared().undeliveredFor(HireRegistry.shared().rootOf(lead)).forEach(HireRegistry.shared()::markDelivered);
        }
    }

    @Test
    @DisplayName("the C27 audit: a lead whose brain dies while a hire of its runs long ends within seconds, not after its own wall-clock ceiling")
    void aLeadWhoseBrainDiesWithALongHireOutEndsWithinSeconds() throws Exception {
        String lead = "c27-lead-died-long";
        HireRegistry.Registration leadRun = HireRegistry.shared().begin("pm", "c27 a lead whose brain dies with a long hire out", "", "c27-main-4", Optional.empty());
        try {
            HireRegistry.shared().planOpened(lead);
            HireRegistry.Inbox watching = HireRegistry.shared().inboxFor(lead);
            aHireIsOut(lead, "c27-child-long", "the code is written", 30_000, null);
            long began = System.nanoTime();
            HiredBrain.Outcome ended = runAsLead("ANSWERTHENDIE", HiredBrain.Ceilings.of(Duration.ofSeconds(120)), lead, watching);
            long seconds = TimeUnit.NANOSECONDS.toSeconds(System.nanoTime() - began);

            assertAll(
                () -> assertEquals("noted", ended.text(), "CONTROL: the lead's brain did not answer its turn before it died (clean=" + ended.clean() + ", stopped by "
                    + ended.stoppedBy() + ", its stderr: " + ended.stderrTail() + ")"),
                () -> assertTrue(seconds < 15, "the lead waited " + seconds + " s on a dead brain while its hire ran on"),
                () -> assertTrue(ended.stoppedBy().isPresent(), "a lead whose brain died with a hire out was reported as a clean run"));
        } finally {
            children.get(children.size() - 1).interrupt();
            leadRun.close();
            HireRegistry.shared().undeliveredFor(HireRegistry.shared().rootOf(lead)).forEach(HireRegistry.shared()::markDelivered);
        }
    }

    @Test
    @DisplayName("28h Stage 27, finding 28h-C27-1: a hire the lead's brain started but the engine saw under another caller id is the lead's once its call's answer names the plan, so the lead waits for its report and is prompted with it")
    void aHireSeenUnderAnotherCallerIdIsTheLeadsOnceItsAnswerNamesIt() throws Exception {
        String lead = "c27-lead";
        // THE CONTROL: the hire is out under the engine's own session id and the lead's brain never says it started one, so nothing is the lead's.
        HireRegistry.Inbox unaware = HireRegistry.shared().inboxFor("c27-lead-unaware");
        aHireIsOut("c27-server-session-a", "c27-child-a", "the code is written", 1_500, null);
        HiredBrain.Outcome ignored = runAsLead("REMEMBER:bluebird", HiredBrain.Ceilings.of(Duration.ofSeconds(60)), "c27-lead-unaware", unaware);

        HireRegistry.Inbox watching = HireRegistry.shared().inboxFor(lead);
        aHireIsOut("c27-server-session-b", "c27-child-b", "the code is written", 1_500, null);
        HiredBrain.Outcome reported = runAsLead("STARTHIRE:c27-child-b", HiredBrain.Ceilings.of(Duration.ofSeconds(60)), lead, watching);

        assertAll(
            () -> assertEquals("noted", ignored.text(), "the control was prompted with a report of a hire that was not its own"),
            () -> assertTrue(reported.text().contains("report read: Hire: Joe · developer (c27-child-b)"),
                "the lead never waited for the hire its brain started, or was never prompted with its report: " + reported.text()));
    }

    @Test
    @DisplayName("28h-C27-1: a hire that closed and has not yet had its report kept when the lead names it is counted until the report comes, and the count never goes wrong")
    void aHireNamedBetweenItsCloseAndItsReportIsStillWaitedFor() {
        String lead = "c27-lead-window";
        try (HireRegistry.Inbox watching = HireRegistry.shared().inboxFor(lead)) {
            HireRegistry.shared().nextHireIsBackground();
            try (HireRegistry.Registration closing = HireRegistry.shared().begin("developer", "window c27-child-w", "", "c27-server-session-w", Optional.empty())) {
                HireRegistry.shared().planOpened("c27-child-w");
            }

            HireRegistry.shared().startedBy("c27-child-w", lead);
            int whileTheReportIsStillToCome = watching.outstanding();
            HireRegistry.shared().record("developer", "window c27-child-w", JSON.createObjectNode().put("plan", "c27-child-w").put("name", "Joe"));

            assertAll(
                () -> assertEquals(1, whileTheReportIsStillToCome, "the lead would have ended instead of waiting for this report"),
                () -> assertEquals(0, watching.outstanding(), "the count went wrong, so a later hire would not be waited for"),
                () -> assertFalse(watching.isEmpty(), "the report did not reach the lead's inbox"));
        }
    }

    @Test
    @DisplayName("28h-C27-1: a hire that closes between the lead naming it and the lead's inbox hearing of it is not counted as out for ever")
    void aHireClosingWhileTheLeadTakesItOverIsNotCountedForEver() {
        String lead = "c27-lead-race";
        HireRegistry.Registration[] hire = new HireRegistry.Registration[1];
        // Subscribed before the inbox, so it hears the hire named first: the hire ends and its report is kept before the inbox hears the name.
        Runnable ending = HireRegistry.shared().subscribe(event -> {
            if (lead.equals(event.leadId()) && "started".equals(event.kind()) && hire[0] != null) {
                HireRegistry.Registration closing = hire[0];
                hire[0] = null;
                closing.close();
                HireRegistry.shared().record("developer", "race c27-child-r", JSON.createObjectNode().put("plan", "c27-child-r").put("name", "Joe"));
            }
        });
        try (HireRegistry.Inbox watching = HireRegistry.shared().inboxFor(lead)) {
            HireRegistry.shared().nextHireIsBackground();
            hire[0] = HireRegistry.shared().begin("developer", "race c27-child-r", "", "c27-server-session-r", Optional.empty());
            HireRegistry.shared().planOpened("c27-child-r");

            HireRegistry.shared().startedBy("c27-child-r", lead);

            assertAll(
                () -> assertTrue(hire[0] == null, "CONTROL: the hire never ended while it was being taken over"),
                () -> assertFalse(watching.isEmpty(), "the report did not reach the lead's inbox"),
                () -> assertEquals(0, watching.outstanding(), "a reported hire is counted as out for ever, so the lead waits on nothing"));
        } finally {
            ending.run();
        }
    }

    @Test
    @DisplayName("28h-C27-1: a hire that had already ended when the lead's brain named it still reaches that lead's brain")
    void aHireThatEndedBeforeTheLeadLearnedOfItIsStillReportedToIt() throws Exception {
        String lead = "c27-lead-late";
        HireRegistry.Inbox watching = HireRegistry.shared().inboxFor(lead);
        aHireIsOut("c27-server-session-c", "c27-child-c", "the code is written", 0, null);
        children.get(children.size() - 1).join(5_000);

        HiredBrain.Outcome reported = runAsLead("STARTHIRE:c27-child-c", HiredBrain.Ceilings.of(Duration.ofSeconds(60)), lead, watching);

        assertAll(
            () -> assertTrue(reported.text().contains("report read: Hire: Joe · developer (c27-child-c)"),
                "the report of a hire that ended first was lost: " + reported.text()),
            () -> assertEquals(0, watching.outstanding(), "the count of hires out was left wrong, so a later hire would not be waited for"));
    }

    @Test
    @DisplayName("28h D57 (l): a hired lead's session is opened with its brain's own editors and shell withheld, as the principal's is, since a lead plans and hires and changes no code")
    void aLeadRunsWithItsOwnEditorsAndShellWithheld() throws Exception {
        agent = agent.named("claude-code");
        String lead = "d57l-lead";
        HiredBrain.Outcome outcome = runAsLead("WITHHELD", HiredBrain.Ceilings.of(Duration.ofSeconds(60)), lead, HireRegistry.shared().inboxFor(lead));

        for (String tool : List.of("Edit", "Write", "MultiEdit", "NotebookEdit", "Bash")) {
            assertTrue(outcome.text().contains("\"" + tool + "\""), tool + " was not withheld from a lead: " + outcome.text());
        }
    }

    @Test
    @DisplayName("z109, z113: a lead stopped by its cost ceiling while a hire of its own runs names that hire and its plan id, which now belong to whoever hired the lead")
    void aLeadStoppedByItsCostCeilingNamesItsRunningHires() throws Exception {
        String lead = "z109-lead-cost";
        HireRegistry.Inbox inbox = HireRegistry.shared().inboxFor(lead);
        CountDownLatch hireMayEnd = new CountDownLatch(1);
        aHireIsOut(lead, "z109-child", "done", 0, hireMayEnd);

        HiredBrain.Outcome capped;
        try {
            capped = runAsLead("SPEND", new HiredBrain.Ceilings(Duration.ofSeconds(60), 0, 0.0001), lead, inbox);
        } finally {
            hireMayEnd.countDown();
        }

        String stopped = capped.stoppedBy().orElse("");
        assertAll(
            () -> assertTrue(stopped.startsWith("cost: "), "CONTROL: the lead was not stopped by its cost ceiling: " + stopped),
            () -> assertTrue(stopped.contains("still running") && stopped.contains("(z109-child)"),
                "the stop does not name the hire left running: " + stopped));
    }

    @Test
    @DisplayName("28h z142: a lead's tokens are the sum of what each of its turns reports")
    void aLeadsTokensAreAddedOverItsTurns() throws Exception {
        Files.writeString(dir.resolve("usage"),
            "{\"inputTokens\":2,\"outputTokens\":4,\"cachedReadTokens\":10,\"cachedWriteTokens\":30,\"totalTokens\":46}");
        String lead = "z142-lead";
        HireRegistry.Inbox inbox = HireRegistry.shared().inboxFor(lead);
        aHireIsOut(lead, "z142-child", "REPORT: done", 300, null);

        HiredBrain.Outcome two = runAsLead("hello", HiredBrain.Ceilings.of(Duration.ofSeconds(60)), lead, inbox);

        TokenUsage tokens = two.tokens().orElseThrow();
        assertAll(
            () -> assertEquals(84, tokens.input(), "two turns, not three: " + tokens),
            () -> assertEquals(8, tokens.output(), "two turns, not three: " + tokens),
            () -> assertEquals(20, tokens.cached(), "re-reads only, twice one turn's 10: " + tokens),
            () -> assertEquals(72, tokens.spent(), "twice one turn's 36, not three times: " + tokens));
    }

    @Test
    @DisplayName("T9: a lead's tool-step ceiling is counted across its turns, so a lead that keeps going stops; with no ceiling the same two turns end clean")
    void aLeadOverSeveralTurnsStopsAtItsToolStepCeiling() throws Exception {
        // THE CONTROL: no ceiling, the same two turns of five tool calls each end clean.
        String free = "m12-lead-free";
        HireRegistry.Inbox freeInbox = HireRegistry.shared().inboxFor(free);
        // 28h z52: only a child's REPORT section reaches the lead, so the word that makes the stand-in spend again is written there.
        aHireIsOut(free, "m12-child-free", "REPORT: SPEND", 1_500, null);
        HiredBrain.Outcome unlimited = runAsLead("SPEND", HiredBrain.Ceilings.of(Duration.ofSeconds(60)), free, freeInbox);

        // WITH A CEILING OF SEVEN across the turns: the first turn spends five, and the second goes over.
        String bounded = "m12-lead-bounded";
        HireRegistry.Inbox boundedInbox = HireRegistry.shared().inboxFor(bounded);
        aHireIsOut(bounded, "m12-child-bounded", "REPORT: SPEND", 1_500, null);
        HiredBrain.Outcome capped = runAsLead("SPEND", new HiredBrain.Ceilings(Duration.ofSeconds(60), 7, null), bounded, boundedInbox);

        assertAll(
            () -> assertTrue(unlimited.stoppedBy().isEmpty(), "the control stopped without a ceiling: " + unlimited.stoppedBy()),
            () -> assertEquals(10, unlimited.toolSteps(), "the control did not run both turns of five tool calls"),
            () -> assertTrue(capped.stoppedBy().isPresent(), "a lead over its ceiling across turns was not stopped"),
            () -> assertTrue(capped.stoppedBy().orElse("").contains("over the ceiling of 7"), String.valueOf(capped.stoppedBy())));
    }
}
