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
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.LongSupplier;

import org.jawata.core.host.HostProcesses;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * 28h-bugfixes Stage 2b, piece B, row 4 (28hb-15): a lead whose hire still works and has sent it nothing for ten minutes is given one interim report
 * of the hire's facts as a new turn, one for each ten quiet minutes, and none when the hire has finished. The wait runs against the stand-in agent
 * of {@link LeadLoopTest} and a stand-in clock the test moves; no test waits for ten minutes.
 */
class LeadInterimReportTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final long START = 5_000_000L;
    private static final long MINUTE = 60_000L;

    private final HostProcesses host = HostProcesses.system();
    private Path dir;
    private AcpBrainSession.Program agent;
    private final List<Thread> children = new ArrayList<>();
    private final List<CountDownLatch> held = new ArrayList<>();
    private AcpBrainSession.Conversation conversation;
    private HiredBrain.Outcome first;
    private final AtomicLong time = new AtomicLong(START);
    private final AtomicInteger reads = new AtomicInteger();
    private final AtomicReference<CountDownLatch> began = new AtomicReference<>(new CountDownLatch(1));

    @BeforeEach
    void startAgentSource() throws IOException {
        dir = Files.createTempDirectory("jawata-lead-interim-");
        try (InputStream in = LeadInterimReportTest.class.getResourceAsStream("/test-resources/acp/FakeAcpAgent.java.txt")) {
            assertNotNull(in, "the stand-in agent is not among the test resources");
            Files.write(dir.resolve("FakeAcpAgent.java"), in.readAllBytes());
        }
        Path java = Path.of(System.getProperty("java.home"), "bin", "java");
        agent = new AcpBrainSession.Program(List.of(java.toString(), dir.resolve("FakeAcpAgent.java").toString()),
            Map.of("FAKE_ACP_STATE", dir.toString()));
    }

    @AfterEach
    void removeWhatWasCreated() throws IOException, InterruptedException {
        held.forEach(CountDownLatch::countDown);
        if (conversation != null) {
            conversation.close();
        }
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

    /** A background hire of this lead that works on its own thread once {@code mayReport} is released and then keeps its report after its registration closed. */
    private Thread hireWorkingUntil(String leadId, String planId, CountDownLatch mayReport) throws InterruptedException {
        held.add(mayReport);
        CountDownLatch started = new CountDownLatch(1);
        Thread child = new Thread(() -> {
            HireRegistry.shared().nextHireIsBackground();
            try {
                try (HireRegistry.Registration ignored = HireRegistry.shared().begin("developer", "2b-B-4 " + planId, "", leadId, Optional.empty())) {
                    HireRegistry.shared().planOpened(planId);
                    started.countDown();
                    if (!mayReport.await(60, TimeUnit.SECONDS)) {
                        return;
                    }
                } catch (InterruptedException ended) {
                    Thread.currentThread().interrupt();
                    return;
                }
                ObjectNode kept = JSON.createObjectNode().put("plan", planId).put("name", "Joe").put("cleanExit", true).put("answer", "done " + planId);
                HireRegistry.shared().record("developer", "2b-B-4 " + planId, kept);
            } finally {
                HireRegistry.shared().releaseUnrecorded("the stand-in hire ended before its report was kept");
            }
        });
        child.setDaemon(true);
        children.add(child);
        child.start();
        assertTrue(started.await(5, TimeUnit.SECONDS), "the hire did not start");
        return child;
    }

    /** The stand-in clock: it answers {@link #time} and says that it was read, so a test moves it only after the wait has noted its start. */
    private long readClock() {
        long now = time.get();
        reads.incrementAndGet();
        began.get().countDown();
        return now;
    }

    private LeadWaitingPhase aPhaseOf(String lead, HireRegistry.Inbox inbox, LongSupplier clock) throws Exception {
        HiredBrain.Ceilings ceilings = HiredBrain.Ceilings.of(Duration.ofSeconds(60));
        conversation = AcpBrainSession.Conversation.start(host, agent, HireSite.in(dir), null, List.of(), Optional.empty(), ceilings,
            AcpBrainSession.OwnTools.WITHHELD);
        first = conversation.prompt("REMEMBER:bluebird", List.of(), ceilings, null, update -> { }, null);
        return AcpBrainSession.waitingPhaseOf(conversation, inbox, ceilings, lead, null, update -> { }, null, new ArrayList<>(), clock);
    }

    /** Begins one wait on a thread of its own and answers only once the wait has read the clock for its start. */
    private CompletableFuture<LeadWaitingPhase.Result> waitBegun(LeadWaitingPhase phase) throws InterruptedException {
        began.set(new CountDownLatch(1));
        CompletableFuture<LeadWaitingPhase.Result> waiting = CompletableFuture.supplyAsync(() -> {
            try {
                return phase.await(first.text(), first.toolSteps());
            } catch (Exception failed) {
                throw new IllegalStateException(failed);
            }
        });
        assertTrue(began.get().await(10, TimeUnit.SECONDS), "the wait did not read the clock");
        return waiting;
    }

    /** Holds until the running wait has asked the clock again after {@code readsBefore}, so a wait at the moved clock has surely looked at it. */
    private void untilPolledAfter(int readsBefore) throws InterruptedException {
        long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (reads.get() <= readsBefore && System.nanoTime() < until) {
            Thread.sleep(20);
        }
        assertTrue(reads.get() > readsBefore, "the wait did not look at the moved clock within ten seconds");
    }

    private static HireRegistry.Event anEvent(String planId) {
        return new HireRegistry.Event("done", planId, "Joe", "developer", "a brief", "lead", JSON.createObjectNode().put("state", "done"));
    }

    @Test
    @DisplayName("a hire that still works after ten quiet minutes gives the lead one interim report that names the hire and one of its facts")
    void aHireStillWorkingAfterTenQuietMinutesGivesTheLeadAnInterimReport() throws Exception {
        String lead = "2b-B-4-lead-a";
        HireRegistry.Inbox inbox = HireRegistry.shared().inboxFor(lead);
        hireWorkingUntil(lead, "2b-B-4-child-a", new CountDownLatch(1));
        LeadWaitingPhase phase = aPhaseOf(lead, inbox, this::readClock);

        CompletableFuture<LeadWaitingPhase.Result> waiting = waitBegun(phase);
        time.set(START + 10 * MINUTE);
        LeadWaitingPhase.Result waited = waiting.get(30, TimeUnit.SECONDS);

        String hire = HireRegistry.shared().runningNamesFor(lead).get(0);
        assertAll(
            () -> assertTrue(waited.reports().isEmpty(), "a report came from a hire that is still working: " + waited.reports()),
            () -> assertTrue(waited.answerStopped().isEmpty(), "the wait said the run must end: " + waited.answerStopped()),
            () -> assertEquals("", waited.fromAbove(), "an answer from above came with no upward message put"),
            () -> assertTrue(waited.interim().contains(hire), "the interim report does not name the hire " + hire + ": " + waited.interim()),
            () -> assertTrue(waited.interim().contains("2b-B-4-child-a"), "the interim report does not give the plan of the hire: " + waited.interim()),
            () -> assertTrue(waited.interim().contains("state: working"), "the interim report does not give a fact of the hire: " + waited.interim()),
            () -> assertTrue(waited.interim().contains("10 minutes"), "the interim report does not say for how long the hire was quiet: " + waited.interim()));
    }

    @Test
    @DisplayName("a hire that reports after nine minutes and 59 seconds of quiet gives the report and no interim report")
    void aHireThatReportsJustBeforeTheLimitGivesTheReportAndNoInterimReport() throws Exception {
        String lead = "2b-B-4-lead-b";
        HireRegistry.Inbox inbox = HireRegistry.shared().inboxFor(lead);
        CountDownLatch mayReport = new CountDownLatch(1);
        hireWorkingUntil(lead, "2b-B-4-child-b", mayReport);
        LeadWaitingPhase phase = aPhaseOf(lead, inbox, this::readClock);

        CompletableFuture<LeadWaitingPhase.Result> waiting = waitBegun(phase);
        int readsBefore = reads.get();
        time.set(START + 10 * MINUTE - 1_000);
        untilPolledAfter(readsBefore);
        assertFalse(waiting.isDone(), "the wait ended before the ten minutes were reached");
        mayReport.countDown();
        LeadWaitingPhase.Result waited = waiting.get(30, TimeUnit.SECONDS);

        assertAll(
            () -> assertEquals(1, waited.reports().size(), "the report of the hire did not come"),
            () -> assertEquals("2b-B-4-child-b", waited.reports().get(0).planId(), "the report is not the hire's"),
            () -> assertEquals("", waited.interim(), "an interim report came before the ten minutes were reached"));
    }

    @Test
    @DisplayName("one interim report comes for each ten quiet minutes: none after five more, a second after ten more")
    void oneInterimReportComesForEachTenQuietMinutes() throws Exception {
        String lead = "2b-B-4-lead-c";
        HireRegistry.Inbox inbox = HireRegistry.shared().inboxFor(lead);
        CountDownLatch firstMayReport = new CountDownLatch(1);
        hireWorkingUntil(lead, "2b-B-4-child-c1", firstMayReport);
        hireWorkingUntil(lead, "2b-B-4-child-c2", new CountDownLatch(1));
        LeadWaitingPhase phase = aPhaseOf(lead, inbox, this::readClock);

        CompletableFuture<LeadWaitingPhase.Result> waitOne = waitBegun(phase);
        time.set(START + 10 * MINUTE);
        LeadWaitingPhase.Result one = waitOne.get(30, TimeUnit.SECONDS);

        CompletableFuture<LeadWaitingPhase.Result> waitTwo = waitBegun(phase);
        int readsBefore = reads.get();
        time.set(START + 15 * MINUTE);
        untilPolledAfter(readsBefore);
        boolean endedAfterFiveMinutes = waitTwo.isDone();
        firstMayReport.countDown();
        LeadWaitingPhase.Result two = waitTwo.get(30, TimeUnit.SECONDS);

        CompletableFuture<LeadWaitingPhase.Result> waitThree = waitBegun(phase);
        time.set(START + 25 * MINUTE);
        LeadWaitingPhase.Result three = waitThree.get(30, TimeUnit.SECONDS);

        assertAll(
            () -> assertTrue(one.reports().isEmpty() && !one.interim().isEmpty(), "the first ten minutes gave no interim report: " + one),
            () -> assertFalse(endedAfterFiveMinutes, "the wait ended after five more minutes, which is no new ten"),
            () -> assertEquals(1, two.reports().size(), "the report of the first hire did not come"),
            () -> assertEquals("", two.interim(), "an interim report came after five more minutes"),
            () -> assertTrue(three.reports().isEmpty(), "a report came from a hire that is still working: " + three.reports()),
            () -> assertTrue(three.interim().contains("2b-B-4-child-c2"), "the second interim report does not give the hire that still works: " + three.interim()),
            () -> assertFalse(three.interim().contains("2b-B-4-child-c1"), "the second interim report still gives the hire that reported: " + three.interim()));
    }

    @Test
    @DisplayName("2e W20 (row 28hb-215 (b)): a hire that stays quiet wakes its lead less and less often: after an interim report the next comes only after twenty quiet minutes, the one after that after forty, and every later one after forty; the report says when the next comes; a report from a hire brings it back to ten")
    void aQuietHireWakesItsLeadLessAndLessOften() throws Exception {
        String lead = "2e-w20-lead";
        HireRegistry.Inbox inbox = HireRegistry.shared().inboxFor(lead);
        CountDownLatch otherMayReport = new CountDownLatch(1);
        hireWorkingUntil(lead, "2e-w20-quiet", new CountDownLatch(1));
        hireWorkingUntil(lead, "2e-w20-other", otherMayReport);
        LeadWaitingPhase phase = aPhaseOf(lead, inbox, this::readClock);

        // the first report after ten quiet minutes, as before
        CompletableFuture<LeadWaitingPhase.Result> waitOne = waitBegun(phase);
        time.set(START + 10 * MINUTE);
        LeadWaitingPhase.Result one = waitOne.get(30, TimeUnit.SECONDS);
        // the second wait begins at minute 10: ten more quiet minutes do not wake the lead, twenty do
        CompletableFuture<LeadWaitingPhase.Result> waitTwo = waitBegun(phase);
        int readsBefore = reads.get();
        time.set(START + 20 * MINUTE);
        untilPolledAfter(readsBefore);
        boolean wokenAfterTenMore = waitTwo.isDone();
        time.set(START + 30 * MINUTE);
        LeadWaitingPhase.Result two = waitTwo.get(30, TimeUnit.SECONDS);
        // the third begins at minute 30: twenty more do not wake it, forty do
        CompletableFuture<LeadWaitingPhase.Result> waitThree = waitBegun(phase);
        readsBefore = reads.get();
        time.set(START + 50 * MINUTE);
        untilPolledAfter(readsBefore);
        boolean wokenAfterTwentyMore = waitThree.isDone();
        time.set(START + 70 * MINUTE);
        LeadWaitingPhase.Result three = waitThree.get(30, TimeUnit.SECONDS);
        // the fourth begins at minute 70: it is forty again, not eighty
        CompletableFuture<LeadWaitingPhase.Result> waitFour = waitBegun(phase);
        time.set(START + 110 * MINUTE);
        LeadWaitingPhase.Result four = waitFour.get(30, TimeUnit.SECONDS);
        // a hire reports: the lead has news, and the hire that stays quiet is told of after ten minutes again
        CompletableFuture<LeadWaitingPhase.Result> waitFive = waitBegun(phase);
        otherMayReport.countDown();
        LeadWaitingPhase.Result five = waitFive.get(30, TimeUnit.SECONDS);
        CompletableFuture<LeadWaitingPhase.Result> waitSix = waitBegun(phase);
        time.set(START + 120 * MINUTE);
        LeadWaitingPhase.Result six = waitSix.get(30, TimeUnit.SECONDS);

        assertAll(
            () -> assertTrue(one.interim().contains("for 10 minutes"), "the first interim report did not come after ten quiet minutes: " + one.interim()),
            () -> assertTrue(one.interim().contains("after 20 more minutes"), "the first interim report does not say when the next comes: " + one.interim()),
            () -> assertFalse(wokenAfterTenMore, "THE CLAIM: the lead was woken again after ten more quiet minutes"),
            () -> assertTrue(two.interim().contains("for 20 minutes") && two.interim().contains("after 40 more minutes"),
                "the second interim report did not come after twenty quiet minutes, or does not say the next comes after forty: " + two.interim()),
            () -> assertFalse(wokenAfterTwentyMore, "the lead was woken a third time after twenty more quiet minutes"),
            () -> assertTrue(three.interim().contains("for 40 minutes") && three.interim().contains("after 40 more minutes"),
                "the third interim report did not come after forty quiet minutes: " + three.interim()),
            () -> assertTrue(four.interim().contains("for 40 minutes"), "the fourth interim report did not come after forty quiet minutes: " + four.interim()),
            () -> assertEquals(1, five.reports().size(), "the report of the other hire did not come"),
            () -> assertEquals("", five.interim(), "an interim report came with a report"),
            () -> assertTrue(six.interim().contains("for 10 minutes") && six.interim().contains("2e-w20-quiet"),
                "after a hire's report the quiet hire is not told of after ten minutes again: " + six.interim()));
    }

    @Test
    @DisplayName("a report that has come gives no interim report even after eleven quiet minutes and with another hire still working")
    void aReportThatHasComeGivesNoInterimReportAfterElevenMinutes() throws Exception {
        String lead = "2b-B-4-lead-d";
        HireRegistry.Inbox inbox = HireRegistry.shared().inboxFor(lead);
        CountDownLatch mayReport = new CountDownLatch(1);
        Thread reporting = hireWorkingUntil(lead, "2b-B-4-child-d1", mayReport);
        hireWorkingUntil(lead, "2b-B-4-child-d2", new CountDownLatch(1));
        mayReport.countDown();
        reporting.join(5_000);
        AtomicBoolean firstRead = new AtomicBoolean(true);
        LeadWaitingPhase phase = aPhaseOf(lead, inbox, () -> firstRead.getAndSet(false) ? START : START + 11 * MINUTE);

        LeadWaitingPhase.Result waited = phase.await(first.text(), first.toolSteps());

        assertAll(
            () -> assertEquals(1, waited.reports().size(), "the report of the hire that finished did not come"),
            () -> assertEquals("2b-B-4-child-d1", waited.reports().get(0).planId(), "the report is not the finished hire's"),
            () -> assertEquals("", waited.interim(), "an interim report came with a report"));
    }

    @Test
    @DisplayName("28hb-69 (K17): the wait runs with no brain behind it, and a running hire's facts are found by the plan id the registry gives, not by reading its line")
    void theWaitRunsWithNoBrainAndThePlanIdIsTheRegistrysOwnValue() throws Exception {
        String lead = "k17-lead";
        String planId = "k17 (child) plan";
        HireRegistry.Inbox inbox = HireRegistry.shared().inboxFor(lead);
        hireWorkingUntil(lead, planId, new CountDownLatch(1));
        AtomicBoolean firstRead = new AtomicBoolean(true);
        LeadWaitingPhase phase = new LeadWaitingPhase(HireRegistry.shared(), inbox, lead, stepsSoFar -> Optional.empty(), () -> false, 50L,
            () -> firstRead.getAndSet(false) ? START : START + 10 * MINUTE);

        LeadWaitingPhase.Result waited = phase.await("", 0);

        List<HireRegistry.RunningHire> running = HireRegistry.shared().runningHiresOf(lead);
        assertAll(
            () -> assertEquals(1, running.size(), "the running hires of the lead: " + running),
            () -> assertEquals(planId, running.get(0).planId(), "the plan id is not the registry's own value"),
            () -> assertTrue(running.get(0).line().endsWith("(" + planId + ")"), "the line a person reads: " + running.get(0).line()),
            () -> assertTrue(waited.interim().contains("state: working"),
                "the facts of the hire were not found by its plan id, which holds a bracket: " + waited.interim()));
    }

    @Test
    @DisplayName("the interim text gives the quiet minutes and every hire line it is given")
    void theInterimTextGivesTheQuietMinutesAndEveryHireLine() {
        String text = LeadWaitingPhase.interimText(List.of("Joe · developer (plan-1) — state: working; session: new", "Ann · tester (plan-2) — state: waiting"), 20);
        assertEquals("[jawata] Interim report: your hire(s) are still working and have sent you nothing for 20 minutes. Their facts now:\n"
            + "Joe · developer (plan-1) — state: working; session: new\n"
            + "Ann · tester (plan-2) — state: waiting", text);
    }

    @Test
    @DisplayName("the next prompt puts an interim report between the answer from above and the report text, and gives it alone when it is alone")
    void theNextPromptPutsTheInterimReportBetweenTheAnswerAndTheReports() {
        List<HireRegistry.Event> reports = List.of(anEvent("2b-B-4-plan-1"));
        List<String> stillRunning = List.of("Ann · tester");
        String reportText = HireReport.ofAll(reports, stillRunning);
        String answer = "[jawata] Your lead answered your Upward message: \"go on\"";
        String interim = LeadWaitingPhase.interimText(List.of("Joe · developer (plan-1) — state: working"), 10);
        assertAll(
            () -> assertEquals(answer + "\n\n" + interim + "\n\n" + reportText,
                new LeadWaitingPhase.Result(reports, answer, Optional.empty(), interim).nextPrompt(stillRunning), "all three: answer, interim, report text"),
            () -> assertEquals(interim, new LeadWaitingPhase.Result(List.of(), "", Optional.empty(), interim).nextPrompt(stillRunning),
                "only an interim report: it alone"),
            () -> assertEquals(answer + "\n\n" + interim, new LeadWaitingPhase.Result(List.of(), answer, Optional.empty(), interim).nextPrompt(stillRunning),
                "an answer and an interim report: the two"),
            () -> assertEquals(interim + "\n\n" + reportText, new LeadWaitingPhase.Result(reports, "", Optional.empty(), interim).nextPrompt(stillRunning),
                "an interim report and reports: the two"));
    }
}
