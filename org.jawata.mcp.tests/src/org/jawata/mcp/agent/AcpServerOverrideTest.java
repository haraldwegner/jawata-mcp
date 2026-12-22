package org.jawata.mcp.agent;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

import org.jawata.mcp.learn.Audit;
import org.jawata.mcp.learn.AuditFixtures;
import org.jawata.mcp.learn.ProjectRecord;
import org.jawata.mcp.learn.ProjectRecord.Answer;
import org.jawata.mcp.learn.ProjectRecord.AuditStep;
import org.jawata.mcp.learn.ProjectRecord.DocumentStep;
import org.jawata.mcp.learn.ProjectRecord.Override;
import org.jawata.mcp.learn.ProjectRecord.Sprint;
import org.jawata.mcp.learn.ReleaseOrder;
import org.jawata.mcp.protocol.JsonRpcMessage;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * 28i R1.1 R-A3(b): his typed {@code /override <sprint> <step>} on the host's channel lets the refused step through; the same text on a hire's channel
 * changes nothing; the record's answer goes in front of the text the brain receives, and the message itself still reaches the brain after it.
 */
class AcpServerOverrideTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String TYPED = "/override s spec";

    @TempDir
    Path folder;

    /** What the server sent, every message as the host would read it. */
    private final List<JsonNode> said = new CopyOnWriteArrayList<>();

    /** The prompts the brain was given, in order. */
    private final List<String> brainSaw = new CopyOnWriteArrayList<>();

    private AcpServer serverOver(ProjectRecord record) {
        AgentBrain brain = new AgentBrain() {
            @java.lang.Override
            public void answer(String prompt, Consumer<String> chunks) {
                brainSaw.add(prompt);
                chunks.accept("ok");
            }
        };
        AcpServer server = new AcpServer(brain, List::of, message -> said.add(JSON.valueToTree(message)), TurnBoundary.open(), AgentRecorder.off(), null);
        server.offerProjectRecord(() -> record);
        return server;
    }

    /** A record holding sprint s with a real brainstorm, spec and plan, whose spec step is locked. */
    private ProjectRecord recordWithLockedSpec() throws IOException {
        ProjectRecord record = ProjectRecord.inMemory();
        Sprint sprint = record.addSprint("s", folder, null);
        Files.writeString(Path.of(sprint.documents().brainstorm()), "the brainstorm of s");
        Files.writeString(Path.of(sprint.documents().spec()), "the spec of s");
        Files.writeString(Path.of(sprint.documents().plan()), "the plan of s");
        return record;
    }

    private String openSession(AcpServer server) {
        server.receive(JsonRpcMessage.request(1, "session/new", JSON.createObjectNode().put("cwd", "/workspace")));
        return said.stream().filter(message -> message.path("id").asInt(-1) == 1).findFirst().orElseThrow().path("result").path("sessionId").asText();
    }

    private void typed(AcpServer server, String session, int id, String text, Channel from) {
        ObjectNode params = JSON.createObjectNode().put("sessionId", session);
        params.putArray("prompt").addObject().put("type", "text").put("text", text);
        server.receive(JsonRpcMessage.request(id, "session/prompt", params), from);
    }

    /** The one prompt the brain was given; waits for the turn to reach the brain. */
    private String theBrainsText() throws InterruptedException {
        long until = System.nanoTime() + 10_000_000_000L;
        while (brainSaw.isEmpty() && System.nanoTime() < until) {
            Thread.sleep(20);
        }
        assertEquals(1, brainSaw.size(), "the brain was given one prompt: " + brainSaw);
        return brainSaw.get(0);
    }

    @Test
    @DisplayName("R-A3b: a HOST prompt '/override s spec' on a record whose spec is locked applies the override with his words and TYPED_WORD, and the sign-off the lock refused goes through")
    void aTypedOverrideFromHimLetsTheRefusedStepThrough() throws Exception {
        ProjectRecord record = recordWithLockedSpec();
        Answer before = record.signOff(Channel.HOST, "s", DocumentStep.SPEC);
        AcpServer server = serverOver(record);
        String session = openSession(server);

        typed(server, session, 2, TYPED, Channel.HOST);
        theBrainsText();

        List<Override> held = record.sprint("s").orElseThrow().overrides();
        Answer after = record.signOff(Channel.HOST, "s", DocumentStep.SPEC);
        assertAll(
            () -> assertFalse(before.applied(), "CONTROL: the spec sign-off was not refused before the override"),
            () -> assertEquals(1, held.size(), held.toString()),
            () -> assertEquals(AuditStep.spec(), held.get(0).step()),
            () -> assertEquals(TYPED, held.get(0).words()),
            () -> assertEquals(ReleaseOrder.How.TYPED_WORD, held.get(0).how()),
            () -> assertTrue(after.applied(), "the sign-off was still refused after his override: " + after.reason()));
    }

    @Test
    @DisplayName("R-A3b: the text the brain receives begins with the record's answer on its own line, and then holds the typed message unchanged")
    void theBrainReceivesTheAnswerThenTheMessage() throws Exception {
        ProjectRecord record = recordWithLockedSpec();
        AcpServer server = serverOver(record);
        String session = openSession(server);

        typed(server, session, 2, TYPED, Channel.HOST);

        String text = theBrainsText();
        assertAll(
            () -> assertTrue(text.startsWith("The record's answer to your /override: applied.\n"), "the text begins with the record's answer: " + text),
            () -> assertTrue(text.endsWith("\n" + TYPED), "the typed message follows unchanged: " + text),
            () -> assertEquals("The record's answer to your /override: applied.\n" + TYPED, text));
    }

    @Test
    @DisplayName("R-A3b: the same text delivered by a hire's channel applies nothing: the lock still refuses, no override is kept, and the brain's text is the message as it came")
    void theSameTextFromAHiresChannelChangesNothing() throws Exception {
        ProjectRecord record = recordWithLockedSpec();
        AcpServer server = serverOver(record);
        String session = openSession(server);

        typed(server, session, 2, TYPED, Channel.BRAIN);

        String text = theBrainsText();
        Answer signOff = record.signOff(Channel.HOST, "s", DocumentStep.SPEC);
        assertAll(
            () -> assertEquals(List.of(), record.sprint("s").orElseThrow().overrides()),
            () -> assertFalse(signOff.applied(), "the lock was opened by a hire's text"),
            () -> assertEquals(TYPED, text));
    }

    @Test
    @DisplayName("R-A3b: a HOST prompt naming a sprint the record does not hold changes nothing, and the brain's text carries the record's refusal before the message")
    void anOverrideOfAnUnknownSprintIsRefusedAndTold() throws Exception {
        ProjectRecord record = recordWithLockedSpec();
        AcpServer server = serverOver(record);
        String session = openSession(server);

        typed(server, session, 2, "/override nobody spec", Channel.HOST);

        String text = theBrainsText();
        assertAll(
            () -> assertEquals(List.of(), record.sprint("s").orElseThrow().overrides()),
            () -> assertFalse(record.signOff(Channel.HOST, "s", DocumentStep.SPEC).applied(), "the lock of s was opened"),
            () -> assertEquals("The record's answer to your /override: refused: no sprint nobody\n/override nobody spec", text));
    }

    /** A record holding sprint s with a stage S1 in checkpoint C1, so the checkpoint's audit lock is held. */
    private ProjectRecord recordWithCheckpointStage() throws IOException {
        ProjectRecord record = recordWithLockedSpec();
        record.sprint("s").orElseThrow().addStage("S1", "", "first", "from the plan", "C1", true, "advised");
        return record;
    }

    @Test
    @DisplayName("R-A3b: a HOST prompt '/override s checkpoint S1' opens that checkpoint's lock and holds the word with TYPED_WORD; the same text from a hire's channel changes nothing")
    void aTypedCheckpointOverrideOpensItsLock() throws Exception {
        ProjectRecord record = recordWithCheckpointStage();
        Sprint sprint = record.sprint("s").orElseThrow();
        String checkpointWord = "/override s checkpoint S1";
        boolean heldBefore = sprint.lockOn(AuditStep.checkpoint("C1"), "").isPresent();
        AcpServer server = serverOver(record);
        String session = openSession(server);

        typed(server, session, 2, checkpointWord, Channel.HOST);
        theBrainsText();

        List<Override> held = record.sprint("s").orElseThrow().overrides();
        assertAll(
            () -> assertTrue(heldBefore, "CONTROL: the checkpoint C1 lock was not held before the override"),
            () -> assertEquals(Optional.empty(), sprint.lockOn(AuditStep.checkpoint("C1"), "")),
            () -> assertEquals(1, held.size(), held.toString()),
            () -> assertEquals(AuditStep.checkpoint("C1"), held.get(0).step()),
            () -> assertEquals(checkpointWord, held.get(0).words()),
            () -> assertEquals(ReleaseOrder.How.TYPED_WORD, held.get(0).how()));
    }

    @Test
    @DisplayName("R-A3b: '/override s checkpoint S1' from a hire's channel opens no checkpoint lock and keeps no override")
    void theSameCheckpointTextFromAHiresChannelChangesNothing() throws Exception {
        ProjectRecord record = recordWithCheckpointStage();
        AcpServer server = serverOver(record);
        String session = openSession(server);

        typed(server, session, 2, "/override s checkpoint S1", Channel.BRAIN);
        theBrainsText();

        Sprint sprint = record.sprint("s").orElseThrow();
        assertAll(
            () -> assertEquals(List.of(), sprint.overrides()),
            () -> assertTrue(sprint.lockOn(AuditStep.checkpoint("C1"), "").isPresent(), "the checkpoint lock was opened by a hire's text"));
    }

    /** A record holding sprint s with its plan approved and a phase 2e with a plan of its own whose spec to plan audit REFUSES. */
    private ProjectRecord recordWithARefusedPhasePlan() throws IOException {
        ProjectRecord record = recordWithLockedSpec();
        Sprint sprint = record.sprint("s").orElseThrow();
        sprint.addPhase("2e", Files.writeString(folder.resolve("plan-2e.md"), "the plan of phase 2e").toString());
        sprint.addStage("W1", "", "first of 2e", "from the plan", "", true, "the person sees it", List.of(), "2e");
        Audit.Source hired = new Audit.Hired("fixture");
        AuditFixtures.record(sprint, Audit.Gate.SPEC_PLAN, "", Audit.Verdict.SIGN_OFF, AuditFixtures.shaOf(sprint.documents().plan()), hired);
        assertTrue(record.approvePlan(Channel.HOST, "s", "").applied(), "CONTROL: the sprint's plan is approved");
        AuditFixtures.record(sprint, Audit.Gate.SPEC_PLAN, AuditStep.plan("2e").checkpoint(), Audit.Verdict.REFUSE,
            AuditFixtures.shaOf(folder.resolve("plan-2e.md").toString()), hired);
        return record;
    }

    /** Waits until the server has answered the prompt request of that id, so the next prompt meets no turn still running. */
    private void turnEnded(int id) throws InterruptedException {
        long until = System.nanoTime() + 10_000_000_000L;
        while (said.stream().noneMatch(message -> message.path("id").asInt(-1) == id && message.has("result")) && System.nanoTime() < until) {
            Thread.sleep(20);
        }
    }

    @Test
    @DisplayName("R-A3b: the word the lock sentence of a phase's plan gives ('/override s plan 2e'), typed as a HOST prompt, lets that phase's plan approval through; the same text from a hire's channel approves nothing")
    void aTypedPhasePlanOverrideTakenFromTheLockSentenceLetsTheApprovalThrough() throws Exception {
        ProjectRecord record = recordWithARefusedPhasePlan();
        Answer before = record.approvePlan(Channel.HOST, "s", "2e");
        String sentence = before.reason();
        String word = sentence.substring(sentence.indexOf("/override"), sentence.indexOf(" to let it through."));
        AcpServer server = serverOver(record);
        String session = openSession(server);

        typed(server, session, 2, word, Channel.BRAIN);
        theBrainsText();
        turnEnded(2);
        Answer afterHire = record.approvePlan(Channel.HOST, "s", "2e");
        typed(server, session, 3, word, Channel.HOST);
        long until = System.nanoTime() + 10_000_000_000L;
        while (brainSaw.size() < 2 && System.nanoTime() < until) {
            Thread.sleep(20);
        }
        turnEnded(3);
        Answer afterHim = record.approvePlan(Channel.HOST, "s", "2e");

        assertAll(
            () -> assertFalse(before.applied(), "CONTROL: the phase's plan approval was not refused before: " + before.reason()),
            () -> assertEquals("/override s plan 2e", word, sentence),
            () -> assertFalse(afterHire.applied(), "a hire's text approved the phase's plan"),
            () -> assertTrue(afterHim.applied(), "the approval was still refused after his typed word: " + afterHim.reason()),
            () -> assertEquals(1, record.sprint("s").orElseThrow().overrides().size(), record.sprint("s").orElseThrow().overrides().toString()),
            () -> assertEquals(AuditStep.plan("2e"), record.sprint("s").orElseThrow().overrides().get(0).step()));
    }
}
