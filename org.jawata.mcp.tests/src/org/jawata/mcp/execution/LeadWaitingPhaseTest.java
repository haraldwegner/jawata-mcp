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
 * 28h-bugfixes Stage 2b, piece B, row 2: the waiting phase of a hired lead's run, taken out of {@code AcpBrainSession#runAsLead} into
 * {@link LeadWaitingPhase}. The pure parts are pinned without a brain; the wait itself runs against the stand-in agent of {@link LeadLoopTest}.
 */
class LeadWaitingPhaseTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String ANSWER_OF_ABOVE = "[jawata] Your lead answered your Upward message: \"";

    private final HostProcesses host = HostProcesses.system();
    private Path dir;
    private AcpBrainSession.Program agent;
    private final List<Thread> children = new ArrayList<>();
    private AcpBrainSession.Conversation conversation;

    @BeforeEach
    void startAgentSource() throws IOException {
        dir = Files.createTempDirectory("jawata-lead-waiting-");
        try (InputStream in = LeadWaitingPhaseTest.class.getResourceAsStream("/test-resources/acp/FakeAcpAgent.java.txt")) {
            assertNotNull(in, "the stand-in agent is not among the test resources");
            Files.write(dir.resolve("FakeAcpAgent.java"), in.readAllBytes());
        }
        Path java = Path.of(System.getProperty("java.home"), "bin", "java");
        agent = new AcpBrainSession.Program(List.of(java.toString(), dir.resolve("FakeAcpAgent.java").toString()),
            Map.of("FAKE_ACP_STATE", dir.toString()));
    }

    @AfterEach
    void removeWhatWasCreated() throws IOException, InterruptedException {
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

    /** As LeadLoopTest's hire: on a thread of its own, it works once {@code startsWorkWhen} is released and keeps its report after its registration closed. */
    private void aHireIsOut(String leadId, String planId, String answer, long workMillis, CountDownLatch startsWorkWhen) throws InterruptedException {
        CountDownLatch started = new CountDownLatch(1);
        Thread child = new Thread(() -> {
            HireRegistry.shared().nextHireIsBackground();
            try {
                try (HireRegistry.Registration ignored = HireRegistry.shared().begin("developer", "2b-B " + planId, "", leadId, Optional.empty())) {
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
                ObjectNode kept = JSON.createObjectNode().put("plan", planId).put("name", "Joe").put("cleanExit", true).put("answer", answer);
                HireRegistry.shared().record("developer", "2b-B " + planId, kept);
            } finally {
                HireRegistry.shared().releaseUnrecorded("the stand-in hire ended before its report was kept");
            }
        });
        child.setDaemon(true);
        children.add(child);
        child.start();
        assertTrue(started.await(5, TimeUnit.SECONDS), "the hire did not start");
    }

    private static HireRegistry.Event anEvent(String planId) {
        return new HireRegistry.Event("done", planId, "Joe", "developer", "a brief", "lead", JSON.createObjectNode().put("state", "done"));
    }

    @Test
    @DisplayName("a message equal to the last one sent is not sent again, and a different one is")
    void aMessageEqualToTheLastOneSentIsNotSentAgain() {
        assertAll(
            () -> assertFalse(LeadWaitingPhase.sendsUp("I need the schema", "I need the schema"), "the same message was sent a second time"),
            () -> assertTrue(LeadWaitingPhase.sendsUp("I need the schema", "I need the plan"), "a different message was not sent"),
            () -> assertTrue(LeadWaitingPhase.sendsUp("I need the schema", ""), "the first message was not sent"));
    }

    @Test
    @DisplayName("an absent or unsettled upward question gives no text from above")
    void anAbsentOrUnsettledUpwardQuestionGivesNoTextFromAbove() {
        HireRegistry.Question waiting = new HireRegistry.Question("lead above", "what next?", true);
        assertAll(
            () -> assertEquals("", LeadWaitingPhase.fromAbove(Optional.empty()), "no question gave text"),
            () -> assertEquals("", LeadWaitingPhase.fromAbove(Optional.of(waiting)), "a question not answered yet gave text"));
    }

    @Test
    @DisplayName("a settled upward question gives the text with its answer")
    void aSettledUpwardQuestionGivesTheTextWithItsAnswer() {
        HireRegistry.Question asked = new HireRegistry.Question("lead above", "what next?", true);
        HireRegistry.shared().answered(asked, "go on with the schema");
        assertEquals(ANSWER_OF_ABOVE + "go on with the schema\"", LeadWaitingPhase.fromAbove(Optional.of(asked)));
    }

    @Test
    @DisplayName("a settled upward question without an answer says it ended without one")
    void aSettledUpwardQuestionWithoutAnAnswerSaysSo() {
        HireRegistry.Question asked = new HireRegistry.Question("lead above", "what next?", true);
        HireRegistry.shared().answered(asked, "");
        assertEquals(ANSWER_OF_ABOVE + "(it ended without an answer)\"", LeadWaitingPhase.fromAbove(Optional.of(asked)));
    }

    @Test
    @DisplayName("the next prompt is the answer alone with no reports, the report text alone with no answer, and both with two newlines between")
    void theNextPromptJoinsWhatCame() {
        List<HireRegistry.Event> reports = List.of(anEvent("2b-B-plan-1"));
        List<String> stillRunning = List.of("Ann · tester");
        String reportText = HireReport.ofAll(reports, stillRunning);
        String answer = ANSWER_OF_ABOVE + "go on\"";
        assertAll(
            () -> assertEquals(answer, new LeadWaitingPhase.Result(List.of(), answer, Optional.empty(), "").nextPrompt(stillRunning),
                "no reports: the answer alone"),
            () -> assertEquals(reportText, new LeadWaitingPhase.Result(reports, "", Optional.empty(), "").nextPrompt(stillRunning),
                "no answer: the report text alone"),
            () -> assertEquals(answer + "\n\n" + reportText, new LeadWaitingPhase.Result(reports, answer, Optional.empty(), "").nextPrompt(stillRunning),
                "both: the answer, two newlines, the report text"));
    }

    @Test
    @DisplayName("a wait returns the report of a hire that reports while the lead waits and leaves answerStopped empty")
    void aWaitReturnsTheReportOfAHireThatReportsWhileTheLeadWaits() throws Exception {
        String lead = "2b-B-lead-waits";
        HiredBrain.Ceilings ceilings = HiredBrain.Ceilings.of(Duration.ofSeconds(60));
        HireRegistry.Inbox inbox = HireRegistry.shared().inboxFor(lead);
        CountDownLatch mayWork = new CountDownLatch(1);
        aHireIsOut(lead, "2b-B-child-waits", "the code is written", 300, mayWork);
        conversation = AcpBrainSession.Conversation.start(host, agent, HireSite.in(dir), null, List.of(), Optional.empty(), ceilings,
            AcpBrainSession.OwnTools.WITHHELD);
        HiredBrain.Outcome first = conversation.prompt("REMEMBER:bluebird", List.of(), ceilings, null, update -> { }, null);
        LeadWaitingPhase phase = AcpBrainSession.waitingPhaseOf(conversation, inbox, ceilings, lead, null, update -> { }, null, new ArrayList<>(),
            System::currentTimeMillis);

        mayWork.countDown();
        LeadWaitingPhase.Result waited = phase.await(first.text(), first.toolSteps());

        assertAll(
            () -> assertEquals(1, waited.reports().size(), "the report of the hire did not come"),
            () -> assertEquals("2b-B-child-waits", waited.reports().get(0).planId(), "the report is not the hire's"),
            () -> assertTrue(waited.answerStopped().isEmpty(), "the wait said the run must end: " + waited.answerStopped()),
            () -> assertEquals("", waited.fromAbove(), "an answer from above came with no upward message put"));
    }
}
