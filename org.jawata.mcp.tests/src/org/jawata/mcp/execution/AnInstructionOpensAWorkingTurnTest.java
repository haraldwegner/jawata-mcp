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
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.jawata.core.host.HostProcesses;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * 28hb-234 (F2): a lead that hired a lead can tell it what to do. {@code team(action=ask)} is answer-only; an instruction is a separate thing that
 * opens a WORKING turn of the lead it is given to, the way the upward message of a lead it hired reaches it. Run against the stand-in agent of
 * {@link AcpBrainSessionTest}, whose prompt marker {@code INSTRUCTION.} makes one tool call and says what it was told.
 */
class AnInstructionOpensAWorkingTurnTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private final HostProcesses host = HostProcesses.system();
    private Path dir;
    private AcpBrainSession.Program agent;
    private final CountDownLatch finishTheChildren = new CountDownLatch(1);
    private final List<Thread> children = new ArrayList<>();
    /** What the lead's brain reported of its tool calls: the engine shows no current call of a lead it marks waiting, so the stream is the witness. */
    private final List<Object> toolUpdates = new CopyOnWriteArrayList<>();

    @BeforeEach
    void startAgentSource() throws IOException {
        dir = Files.createTempDirectory("jawata-instruct-");
        try (InputStream in = AnInstructionOpensAWorkingTurnTest.class.getResourceAsStream("/test-resources/acp/FakeAcpAgent.java.txt")) {
            assertNotNull(in, "the stand-in agent is not among the test resources");
            Files.write(dir.resolve("FakeAcpAgent.java"), in.readAllBytes());
        }
        Path java = Path.of(System.getProperty("java.home"), "bin", "java");
        agent = new AcpBrainSession.Program(List.of(java.toString(), dir.resolve("FakeAcpAgent.java").toString()), Map.of("FAKE_ACP_STATE", dir.toString()));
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
        assertEquals(0, HireRegistry.shared().runningCount(), "a hire of this test is still registered as running after the test ended");
    }

    /**
     * A hire this lead's brain started in the background: it works on a thread of its own until the test says that what it waited for has happened
     * ({@code finishTheChildren}), at most for this long, then keeps its report. It does not work for a fixed time: the lead's stand-in agent is a
     * program that starts first, and on a loaded machine a hire that reported after three seconds had reported before the lead was waiting at all, so
     * the lead read the report and ended and what the test put to the waiting lead reached nobody.
     */
    private void aHireIsOut(String leadId, String planId, long workMillis) throws InterruptedException {
        CountDownLatch started = new CountDownLatch(1);
        Thread child = new Thread(() -> {
            HireRegistry.shared().nextHireIsBackground();
            try {
                try (HireRegistry.Registration ignored = HireRegistry.shared().begin("developer", "f2 " + planId, "", leadId, Optional.empty())) {
                    HireRegistry.shared().planOpened(planId);
                    started.countDown();
                    finishTheChildren.await(workMillis, TimeUnit.MILLISECONDS);
                } catch (InterruptedException ended) {
                    Thread.currentThread().interrupt();
                    return;
                }
                ObjectNode kept = JSON.createObjectNode().put("plan", planId).put("name", "Joe").put("cleanExit", true).put("answer", "the code is written");
                HireRegistry.shared().record("developer", "f2 " + planId, kept);
            } finally {
                HireRegistry.shared().releaseUnrecorded("the stand-in hire ended before its report was kept");
            }
        });
        child.setDaemon(true);
        children.add(child);
        child.start();
        assertTrue(started.await(5, TimeUnit.SECONDS), "the hire did not start");
    }

    /** Waits until the engine sees this lead waiting for its hires, so what is put to it finds it between its turns. */
    private static void untilWaiting(String lead) throws InterruptedException {
        long until = System.currentTimeMillis() + 20_000;
        while (!HireRegistry.shared().factsOf(lead).map(facts -> "waiting".equals(facts.get("state"))).orElse(false) && System.currentTimeMillis() < until) {
            Thread.sleep(50);
        }
    }

    /** The lead's run as the engine runs it: the first prompt, then its waiting phase for the hires out; what its brain streams goes to {@code streamed}. */
    private HiredBrain.Outcome runAsLead(String prompt, String leadId, HireRegistry.Inbox inbox, java.util.function.Consumer<String> streamed) throws Exception {
        return AcpBrainSession.runAsLead(host, agent, HireSite.in(dir), prompt, null, List.of(), Optional.empty(), HiredBrain.Ceilings.of(Duration.ofSeconds(60)),
            streamed, toolUpdates::add, update -> { }, inbox, leadId, null, text -> Optional.empty(), null);
    }

    @Test
    @DisplayName("28hb-234 F2 (1): an instruction to a WAITING lead opens a working turn: the brain is prompted with the instruction and not with the answer-only wording, and the lead makes a tool call its facts show")
    void anInstructionToAWaitingLeadOpensAWorkingTurnThatCallsATool() throws Exception {
        String lead = "f2-lead-1";
        HireRegistry.Registration leadRun = HireRegistry.shared().begin("pm", "f2 a waiting lead is instructed", "", "f2-main-1", Optional.empty());
        AtomicReference<Optional<String>> given = new AtomicReference<>();
        List<String> streamed = new CopyOnWriteArrayList<>();
        Path hold = dir.resolve("hold-instruct");
        Thread instructor = new Thread(() -> {
            try {
                untilWaiting(lead);
                Files.writeString(hold, "hold");
                given.set(HireRegistry.shared().instruct("f2-main-1", lead, "write the failing test first"));
                long until = System.currentTimeMillis() + 20_000;
                while (toolUpdates.isEmpty() && System.currentTimeMillis() < until) {
                    Thread.sleep(50);
                }
            } catch (Exception ended) {
                Thread.currentThread().interrupt();
            } finally {
                try {
                    Files.deleteIfExists(hold);
                } catch (IOException ignored) {
                    // the folder is removed after the test
                }
                // the instruction was given and its tool call seen: the hire may report now
                finishTheChildren.countDown();
            }
        });
        try {
            HireRegistry.shared().planOpened(lead);
            HireRegistry.Inbox watching = HireRegistry.shared().inboxFor(lead);
            aHireIsOut(lead, "f2-child-1", 45_000);
            instructor.start();
            runAsLead("REMEMBER:bluebird", lead, watching, streamed::add);
        } finally {
            instructor.join(30_000);
            children.get(children.size() - 1).join(10_000);
            leadRun.close();
        }

        String said = String.join("", streamed);
        assertAll(
            () -> assertEquals(Optional.empty(), given.get(), "the instruction was refused: " + given.get()),
            () -> assertTrue(said.contains("instructed: INSTRUCTION."), "the brain was never prompted with an instruction: " + said),
            () -> assertTrue(said.contains("write the failing test first"), "the prompt does not carry the instruction text: " + said),
            () -> assertTrue(said.contains("INSTRUCTION. main"), "the prompt does not say who gave it: " + said),
            () -> assertFalse(said.contains("ANSWER ONLY"), "the instruction came as an answer-only turn: " + said),
            () -> assertTrue(toolUpdates.stream().anyMatch(update -> update.toString().contains("mcp__jawata__inspect")),
                "the lead's tool call did not show in its brain's tool updates: " + toolUpdates));
    }

    @Test
    @DisplayName("28hb-234 F2 (2): a plain ask to the same waiting lead still gets the answer-only prompt and makes no tool call")
    void aPlainAskToAWaitingLeadStaysAnswerOnly() throws Exception {
        String lead = "f2-lead-2";
        HireRegistry.Registration leadRun = HireRegistry.shared().begin("pm", "f2 a waiting lead is asked", "", "f2-main-2", Optional.empty());
        AtomicReference<Map<String, Object>> asked = new AtomicReference<>();
        List<Object> calls = new CopyOnWriteArrayList<>();
        List<String> streamed = new CopyOnWriteArrayList<>();
        Thread asker = new Thread(() -> {
            try {
                untilWaiting(lead);
                asked.set(HireRegistry.shared().askTeam("f2-main-2", "main", "what are you doing?", 30_000));
                HireRegistry.shared().factsOf(lead).map(facts -> facts.get("currentCall")).ifPresent(calls::add);
            } catch (InterruptedException ended) {
                Thread.currentThread().interrupt();
            } finally {
                // the ask was answered, or its time ran out: the hire may report now
                finishTheChildren.countDown();
            }
        });
        try {
            HireRegistry.shared().planOpened(lead);
            HireRegistry.Inbox watching = HireRegistry.shared().inboxFor(lead);
            aHireIsOut(lead, "f2-child-2", 55_000);
            asker.start();
            runAsLead("REMEMBER:bluebird", lead, watching, streamed::add);
        } finally {
            asker.join(15_000);
            children.get(children.size() - 1).join(10_000);
            leadRun.close();
        }

        String said = String.join("", streamed);
        assertAll(
            () -> assertTrue(said.contains("answer: bluebird; tests green"), "the lead did not answer the ask answer-only: " + said),
            () -> assertFalse(said.contains("instructed:"), "a plain ask was given as an instruction: " + said),
            () -> assertTrue(calls.isEmpty() && toolUpdates.isEmpty(), "the answer-only turn made a tool call: " + calls + " " + toolUpdates));
    }

    @Test
    @DisplayName("28hb-234 F2 (3): a caller that is not above the lead is refused with the wording the other team actions use, and nothing is delivered")
    void aCallerThatIsNotAboveTheLeadIsRefusedAndNothingIsDelivered() throws Exception {
        String lead = "f2-lead-3";
        HireRegistry.Registration leadRun = HireRegistry.shared().begin("pm", "f2 an instruction from a stranger", "", "f2-main-3", Optional.empty());
        try {
            HireRegistry.shared().planOpened(lead);
            try (HireRegistry.Inbox watching = HireRegistry.shared().inboxFor(lead)) {
                Optional<String> refused = HireRegistry.shared().instruct("f2-stranger-3", lead, "do it");
                Optional<String> widenRefused = HireRegistry.shared().widen("f2-stranger-3", lead, List.of("/f2/x/A.java"));

                assertAll(
                    () -> assertTrue(refused.isPresent(), "a caller that is not above the lead gave it an instruction"),
                    () -> assertEquals(widenRefused, refused, "the refusal is not the one the other team actions give"),
                    () -> assertFalse(watching.hasQuestion(), "an instruction was delivered although it was refused"));
            }
        } finally {
            leadRun.close();
        }
    }

    @Test
    @DisplayName("28hb-234 F2 (4): an instruction to a hire that has no inbox (not a lead) and one to an unknown plan are refused, and so is blank text")
    void aHireWithoutAnInboxAnUnknownPlanAndBlankTextAreRefused() throws Exception {
        HireRegistry.Registration workerRun = HireRegistry.shared().begin("developer", "f2 a worker is instructed", "", "f2-main-4", Optional.empty());
        try {
            HireRegistry.shared().planOpened("f2-worker-4");
            Optional<String> noInbox = HireRegistry.shared().instruct("f2-main-4", "f2-worker-4", "do it");
            Optional<String> unknown = HireRegistry.shared().instruct("f2-main-4", "f2-unknown-4", "do it");
            try (HireRegistry.Inbox watching = HireRegistry.shared().inboxFor("f2-worker-4")) {
                Optional<String> blank = HireRegistry.shared().instruct("f2-main-4", "f2-worker-4", "  ");
                assertAll(
                    () -> assertTrue(blank.isPresent(), "blank text was delivered"),
                    () -> assertFalse(watching.hasQuestion(), "blank text reached the lead's inbox"));
            }

            assertAll(
                () -> assertTrue(noInbox.orElse("").contains("f2-worker-4"), "a hire with no inbox was not refused naming it: " + noInbox),
                () -> assertTrue(noInbox.orElse("").contains("inbox"), "the refusal does not say why: " + noInbox),
                () -> assertTrue(unknown.orElse("").contains("f2-unknown-4"), "an unknown plan was not refused naming it: " + unknown));
        } finally {
            workerRun.close();
        }
    }

    @Test
    @DisplayName("28hb-234 F2 (5): an instruction given while the lead is inside a turn is delivered after that turn, once")
    void anInstructionGivenInsideATurnIsDeliveredAfterItOnce() throws Exception {
        String lead = "f2-lead-5";
        HireRegistry.Registration leadRun = HireRegistry.shared().begin("pm", "f2 a working lead is instructed", "", "f2-main-5", Optional.empty());
        AtomicReference<Optional<String>> given = new AtomicReference<>();
        AtomicReference<Object> stateWhenGiven = new AtomicReference<>();
        List<String> streamed = new CopyOnWriteArrayList<>();
        try {
            HireRegistry.shared().planOpened(lead);
            HireRegistry.Inbox watching = HireRegistry.shared().inboxFor(lead);
            aHireIsOut(lead, "f2-child-5", 45_000);
            // given from the brain's own first text: the lead is inside a turn
            runAsLead("STREAM", lead, watching, text -> {
                streamed.add(text);
                if (given.get() == null) {
                    stateWhenGiven.set(HireRegistry.shared().factsOf(lead).map(facts -> facts.get("state")).orElse("unknown"));
                    given.set(HireRegistry.shared().instruct("f2-main-5", lead, "write the failing test first"));
                }
                if (String.join("", streamed).contains("instructed: INSTRUCTION.")) {
                    // the instruction was delivered after the turn: the hire may report now
                    finishTheChildren.countDown();
                }
            });
        } finally {
            children.get(children.size() - 1).join(10_000);
            leadRun.close();
        }

        String said = String.join("", streamed);
        int times = said.split("instructed: INSTRUCTION\\.", -1).length - 1;
        assertAll(
            () -> assertEquals("working", stateWhenGiven.get(), "the instruction was not given inside a turn"),
            () -> assertEquals(Optional.empty(), given.get(), "the instruction was refused: " + given.get()),
            () -> assertEquals(1, times, "the instruction was not delivered exactly once after the turn: " + said));
    }

    /** A worker's run as the engine runs it: one prompt to a hire that is no lead, under its plan id; what its brain streams goes to {@code streamed}. */
    private HiredBrain.Outcome runAsWorker(String prompt, String planId, java.util.function.Consumer<String> streamed) throws Exception {
        return AcpBrainSession.run(host, agent, new HireSite(dir, Map.of(HireProcesses.VARIABLE, planId), false), prompt, null, tool -> false,
            Optional.empty(), HiredBrain.Ceilings.of(Duration.ofSeconds(60)), streamed, null, update -> { }, null, null, AcpBrainSession.OwnTools.KEPT,
            soFar -> Optional.empty());
    }

    @Test
    @DisplayName("2e W12 (D13 item 6): a worker that waits for its background command is given its lead's instruction as a working turn at once, before the command ends, and goes on waiting after it")
    void aWorkerWaitingForItsCommandIsGivenItsLeadsInstructionAtOnce() throws Exception {
        String worker = "w12-worker-waiting";
        String lead = "w12-lead-waiting";
        HireRegistry.Registration workerRun = HireRegistry.shared().begin("developer", "w12 a waiting worker is instructed", "", lead, Optional.empty());
        AtomicReference<Optional<String>> given = new AtomicReference<>();
        List<String> streamed = new CopyOnWriteArrayList<>();
        HiredBrain.Outcome outcome;
        try {
            HireRegistry.shared().planOpened(worker);
            // the worker's own command ends when the test lets it, and not after a fixed time: the worker's stand-in agent is a program that starts
            // first, and on a loaded machine a command of six seconds had ended before the worker waited at all, so no instruction found it waiting
            Path letTheCommandEnd = dir.resolve("let-the-command-end");
            Files.writeString(dir.resolve("Sleep.java"),
                "class Sleep { public static void main(String[] a) throws Exception { long until = System.currentTimeMillis() + 50000;"
                    + " while (!new java.io.File(a[0]).exists() && System.currentTimeMillis() < until) { Thread.sleep(50); }"
                    + " System.out.println(\"the-command-ended\"); } }");
            Path java = Path.of(System.getProperty("java.home"), "bin", "java");
            org.jawata.mcp.tools.ShellJobs.shared().start(org.jawata.core.host.HostCommand.of(List.of(java.toString(), dir.resolve("Sleep.java").toString(),
                letTheCommandEnd.toString())).in(dir), "java Sleep.java", worker, Duration.ofSeconds(60));
            Thread instructing = new Thread(() -> {
                try {
                    untilWaiting(worker);
                    given.set(HireRegistry.shared().instruct(lead, worker, "use the other class"));
                    // the command may end once the instruction's turn shows in what the worker's brain streams, or after 20 seconds without it
                    long until = System.currentTimeMillis() + 20_000;
                    while (streamed.stream().noneMatch(text -> text.contains("instructed: INSTRUCTION.")) && System.currentTimeMillis() < until) {
                        Thread.sleep(50);
                    }
                } catch (InterruptedException ended) {
                    Thread.currentThread().interrupt();
                } finally {
                    try {
                        Files.writeString(letTheCommandEnd, "end");
                    } catch (IOException ignored) {
                        // the command then ends at its own limit of 50 seconds
                    }
                }
            });
            instructing.setDaemon(true);
            children.add(instructing);
            instructing.start();
            outcome = runAsWorker("RECALL", worker, streamed::add);
        } finally {
            workerRun.close();
        }

        int instructedAt = -1;
        int endedAt = -1;
        for (int i = 0; i < streamed.size(); i++) {
            instructedAt = instructedAt < 0 && streamed.get(i).contains("instructed: INSTRUCTION.") ? i : instructedAt;
            endedAt = endedAt < 0 && streamed.get(i).contains("saw the end of") ? i : endedAt;
        }
        int instructed = instructedAt;
        int ended = endedAt;
        assertAll(
            () -> assertEquals(Optional.empty(), given.get(), "the instruction for a waiting worker was refused: " + given.get()),
            () -> assertTrue(instructed >= 0 && streamed.get(instructed).contains("use the other class"),
                "the waiting worker was not given the instruction as a turn: " + streamed),
            () -> assertTrue(ended > instructed, "the instruction came only after the command had ended, not while the worker waited: " + streamed),
            () -> assertTrue(outcome.text().contains("saw the end of the command"), "after the instruction the worker did not go on waiting for its command: "
                + outcome.text()),
            () -> assertEquals(1, outcome.toolSteps(), "the run does not count the tool call of the instructed turn: " + outcome.toolCalls()));
    }

    @Test
    @DisplayName("2e W12: an instruction given while a worker is inside its turn is given to it after that turn, once, before its hire ends; a worker whose run has ended takes none")
    void anInstructionGivenWhileAWorkerWorksIsGivenAfterItsTurnOnce() throws Exception {
        String worker = "w12-worker-working";
        String lead = "w12-lead-working";
        HireRegistry.Registration workerRun = HireRegistry.shared().begin("developer", "w12 a working worker is instructed", "", lead, Optional.empty());
        AtomicReference<Optional<String>> given = new AtomicReference<>();
        List<String> streamed = new CopyOnWriteArrayList<>();
        HiredBrain.Outcome outcome;
        Optional<String> afterTheRun;
        try {
            HireRegistry.shared().planOpened(worker);
            // given from the brain's own first text: the worker is inside its turn
            outcome = runAsWorker("STREAM", worker, text -> {
                streamed.add(text);
                if (given.get() == null) {
                    given.set(HireRegistry.shared().instruct(lead, worker, "write the failing test first"));
                }
            });
            afterTheRun = HireRegistry.shared().instruct(lead, worker, "one more thing");
        } finally {
            workerRun.close();
        }

        String said = String.join("", streamed);
        int times = said.split("instructed: INSTRUCTION\\.", -1).length - 1;
        assertAll(
            () -> assertEquals(Optional.empty(), given.get(), "the instruction for a working worker was refused: " + given.get()),
            () -> assertEquals(1, times, "the instruction was not given exactly once after the turn: " + said),
            () -> assertTrue(outcome.text().contains("write the failing test first"), "the run's answer is not the instructed turn's: " + outcome.text()),
            () -> assertTrue(afterTheRun.orElse("").contains(worker), "an instruction for a worker whose run had ended was taken: " + afterTheRun));
    }

    @Test
    @DisplayName("2e W12: once a run has had its last look and nothing waited, an instruction for that hire is refused, naming the other way; one accepted by a run that ended without a look is answered to that run, not lost")
    void anInstructionIsNotAcceptedOnceNoTurnWouldReadIt() throws Exception {
        String worker = "w12-worker-ending";
        String lead = "w12-lead-ending";
        HireRegistry hires = HireRegistry.shared();
        HireRegistry.Registration workerRun = hires.begin("developer", "w12 an ending worker is instructed", "", lead, Optional.empty());
        try {
            hires.planOpened(worker);
            hires.takesInstructions(worker);
            Optional<String> accepted = hires.instruct(lead, worker, "first");
            Optional<String> taken = hires.takeInstructionOrEnd(worker);
            Optional<String> lastLook = hires.takeInstructionOrEnd(worker);
            Optional<String> tooLate = hires.instruct(lead, worker, "too late");
            hires.takesInstructions(worker);
            Optional<String> acceptedAgain = hires.instruct(lead, worker, "second");
            List<String> unread = hires.endInstructions(worker);
            Optional<String> afterTheEnd = hires.instruct(lead, worker, "third");

            assertAll(
                () -> assertEquals(Optional.empty(), accepted, "an instruction for a hire whose run takes them was refused"),
                () -> assertTrue(taken.orElse("").startsWith("INSTRUCTION.") && taken.orElse("").contains("first"), "the run was not given the instruction as a turn: " + taken),
                () -> assertEquals(Optional.empty(), lastLook, "the last look found an instruction nobody gave"),
                () -> assertTrue(tooLate.orElse("").contains("when its report has come"), "an instruction after the run's last look was accepted, or refused without the other way: " + tooLate),
                () -> assertEquals(Optional.empty(), acceptedAgain),
                () -> assertTrue(unread.size() == 1 && unread.get(0).contains("second"), "the instruction no turn read was not answered to the run: " + unread),
                () -> assertTrue(afterTheEnd.isPresent(), "an instruction was accepted after the hire's taking had ended"));
        } finally {
            workerRun.close();
        }
    }
}
