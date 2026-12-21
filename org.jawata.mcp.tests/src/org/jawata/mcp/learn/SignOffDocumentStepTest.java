package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.jawata.mcp.agent.Channel;
import org.jawata.mcp.learn.ProjectRecord.Answer;
import org.jawata.mcp.learn.ProjectRecord.CommandEntry;
import org.jawata.mcp.learn.ProjectRecord.DocumentStep;
import org.jawata.mcp.learn.ProjectRecord.DocumentStepState;
import org.jawata.mcp.learn.ProjectRecord.Sprint;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * 28i R1.1 E10b, Decision 6 in his command {@code sign_off}: the argument that names the document step is {@code documentStep}, the refusal says
 * {@code no documentStep ...}, and the sentences {@code signOff} refuses or publishes with say {@code documentStep}, never {@code phase}.
 */
class SignOffDocumentStepTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @TempDir
    Path scratch;

    private ProjectRecord record;
    private Sprint sprint;
    private Path spec;
    private final List<String> published = new ArrayList<>();

    @BeforeEach
    void aRecordWithASprintAndASpec() throws IOException {
        record = ProjectRecord.keptInFile(scratch.resolve("project-control.json"), null);
        record.publishTo((file, message) -> {
            published.add(message);
            return new RecordPublisher.PushState("pushed", "", "c1");
        });
        sprint = record.addSprint("28i");
        spec = scratch.resolve("spec.md");
        Files.writeString(spec, "# the spec\n");
        sprint.setDocumentStep(DocumentStep.SPEC, spec.toString(), DocumentStepState.NOT_STARTED);
        AuditFixtures.signOffRawSpec(sprint);
    }

    private ObjectNode signOff(ObjectNode arguments) {
        return record.command(Channel.HOST, "sign_off", arguments);
    }

    @Test
    @DisplayName("(a) his command sign_off with {sprint, documentStep: SPEC} signs off the spec: state DONE and the signed version held")
    void documentStepIsTheArgument() {
        ObjectNode answer = signOff(JSON.createObjectNode().put("sprint", "28i").put("documentStep", "SPEC"));

        ProjectRecord.DocumentStepEntry entry = sprint.documentStep(DocumentStep.SPEC);
        assertAll(
            () -> assertTrue(answer.path("ok").asBoolean(), answer.toString()),
            () -> assertEquals(DocumentStepState.DONE, entry.state()),
            () -> assertNotNull(entry.signed(), "the signed version is held"),
            () -> assertEquals(AuditFixtures.shaOf(spec.toString()), entry.signed().sha256()));
    }

    @Test
    @DisplayName("(b) the old argument {sprint, phase: SPEC} alone is refused with a reason that starts no documentStep, and nothing is signed")
    void theOldArgumentIsRefused() {
        ObjectNode answer = signOff(JSON.createObjectNode().put("sprint", "28i").put("phase", "SPEC"));

        assertAll(
            () -> assertFalse(answer.path("ok").asBoolean(), answer.toString()),
            () -> assertTrue(answer.path("refused").asText().startsWith("no documentStep "), answer.toString()),
            () -> assertNull(sprint.documentStep(DocumentStep.SPEC).signed(), "nothing is signed"),
            () -> assertTrue(record.history().isEmpty(), "no history entry"));
    }

    @Test
    @DisplayName("(c) a documentStep that is none of the steps is refused with exactly: no documentStep NOSUCH")
    void anUnknownStepIsRefusedInItsWords() {
        ObjectNode answer = signOff(JSON.createObjectNode().put("sprint", "28i").put("documentStep", "NOSUCH"));

        assertAll(
            () -> assertFalse(answer.path("ok").asBoolean(), answer.toString()),
            () -> assertEquals("no documentStep NOSUCH", answer.path("refused").asText(), answer.toString()));
    }

    @Test
    @DisplayName("(d) the history entry of a sign-off holds documentStep, document, contentSha256 and sprint, and no key phase")
    void theHistoryEntryHoldsDocumentStepAndNoPhase() {
        assertTrue(record.signOff(Channel.HOST, "28i", DocumentStep.SPEC).applied());

        CommandEntry entry = record.history().get(record.history().size() - 1);
        JsonNode arguments = entry.arguments();
        List<String> keys = new ArrayList<>();
        arguments.fieldNames().forEachRemaining(keys::add);
        assertAll(
            () -> assertEquals("sign_off", entry.name()),
            () -> assertEquals("SPEC", arguments.path("documentStep").asText()),
            () -> assertEquals(spec.toString(), arguments.path("document").asText()),
            () -> assertEquals(AuditFixtures.shaOf(spec.toString()), arguments.path("contentSha256").asText()),
            () -> assertEquals("28i", arguments.path("sprint").asText()),
            () -> assertFalse(keys.contains("phase"), keys.toString()));
    }

    @Test
    @DisplayName("(e) the refusals and the published sentence of signOff say documentStep and hold no phase")
    void theSentencesSayDocumentStep() {
        Answer noDocument = record.signOff(Channel.HOST, "28i", DocumentStep.DESIGN);
        Path missing = scratch.resolve("missing.md");
        sprint.setDocumentStep(DocumentStep.DESIGN, missing.toString(), DocumentStepState.DONE);
        Answer unreadable = record.signOff(Channel.HOST, "28i", DocumentStep.DESIGN);
        assertTrue(record.signOff(Channel.HOST, "28i", DocumentStep.SPEC).applied());

        assertAll(
            () -> assertEquals("documentStep DESIGN of sprint 28i has no document to sign off", noDocument.reason()),
            () -> assertEquals("the document " + missing + " of documentStep DESIGN of sprint 28i does not exist or cannot be read", unreadable.reason()),
            () -> assertEquals("documentStep SPEC of sprint 28i signed off", published.get(published.size() - 1)),
            () -> assertFalse(noDocument.reason().contains("phase "), noDocument.reason()),
            () -> assertFalse(unreadable.reason().contains("phase "), unreadable.reason()),
            () -> assertFalse(published.get(published.size() - 1).contains("phase "), published.toString()));
    }
}
