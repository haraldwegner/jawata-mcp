package org.jawata.mcp.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.jawata.mcp.learn.Audit;
import org.jawata.mcp.learn.ProjectRecord;
import org.jawata.mcp.learn.ProjectRecord.Sprint;
import org.jawata.mcp.models.ToolResponse;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * 28i R1.1 stage 2, P5, the tool side: an agent enters a sprint it found in the plans folder through {@code sprint_found};
 * the record holds it FOUND, with its audits unsigned and its sign-off files held, and the verdict of an audit is read from its file only.
 */
class ProjectToolImportTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @TempDir
    Path scratch;

    private String file(String name, String text) throws IOException {
        Path path = scratch.resolve(name);
        Files.writeString(path, text);
        return path.toString();
    }

    private ToolResponse call(ProjectRecord record, JsonNode arguments) {
        return new ProjectTool(() -> null, null, record).execute(arguments);
    }

    private ObjectNode foundCall(String name) {
        return JSON.createObjectNode().put("action", "sprint_found").put("name", name);
    }

    private ObjectNode stageNode(ObjectNode parent, String id, String title) {
        ObjectNode stage = parent.withArray("stages").addObject();
        stage.put("id", id).put("title", title).put("origin", "from the plan").put("releaseAdvice", "no");
        return stage;
    }

    @Test
    @DisplayName("sprint_found with a name, documents, two stages, an audit file and a sign-off file enters a FOUND sprint holding them, and answers the counts")
    void aFoundSprintIsEnteredWithItsStagesAuditAndSignOff() throws IOException {
        ProjectRecord record = ProjectRecord.inMemory();
        ObjectNode call = foundCall("28k");
        call.putObject("documents").put("spec", file("spec.md", "the spec")).put("plan", file("plan.md", "the plan"));
        stageNode(call, "1.1", "First");
        stageNode(call, "1.2", "Second").put("after", "1.1");
        call.withArray("audits").addObject().put("gate", "RAW_SPEC").put("file", file("a1.md", "VERDICT: SIGN-OFF")).put("round", 0);
        call.withArray("signOffs").addObject().put("documentStep", "SPEC").put("file", file("spec-signoff.md", "signed"));
        call.withArray("unread").add("odd.txt");

        ToolResponse answer = call(record, call);

        assertTrue(answer.isSuccess(), String.valueOf(answer.getError()));
        @SuppressWarnings("unchecked")
        Map<String, Object> data = (Map<String, Object>) answer.getData();
        assertEquals("28k", data.get("sprint"));
        assertEquals("found", data.get("standing"));
        assertEquals(2, data.get("stageCount"));
        assertEquals(1, data.get("auditCount"));
        assertEquals(1, data.get("signOffCount"));
        assertEquals(List.of("odd.txt"), data.get("unread"));
        Sprint sprint = record.sprint("28k").orElseThrow();
        assertEquals(Sprint.Standing.FOUND, sprint.standing());
        assertEquals(List.of("1.1", "1.2"), sprint.stages().stream().map(ProjectRecord.Stage::id).toList());
        assertEquals(1, sprint.audits().size());
        assertTrue(sprint.audits().get(0).source() instanceof Audit.Imported imported && imported.signedAt() == null, "the audit is imported and unsigned");
        assertEquals(1, sprint.importedSignOffs().size());
        assertEquals(ProjectRecord.DocumentStep.SPEC, sprint.importedSignOffs().get(0).step());
    }

    @Test
    @DisplayName("sprint_found of the same name twice is refused the second time with FOUND_REFUSED and the words of the second import")
    void aSecondFoundOfTheSameNameIsRefused() {
        ProjectRecord record = ProjectRecord.inMemory();
        assertTrue(call(record, foundCall("28k")).isSuccess());

        ToolResponse second = call(record, foundCall("28k"));

        assertFalse(second.isSuccess());
        assertEquals("FOUND_REFUSED", second.getError().getReason());
        assertTrue(second.getError().getMessage().contains("a second import of a sprint is refused"), second.getError().getMessage());
        assertEquals(1, record.sprints().size());
    }

    @Test
    @DisplayName("sprint_found with an audit file that does not exist is refused with FOUND_REFUSED naming the file, and the record holds no such sprint")
    void aMissingAuditFileIsRefusedAndEntersNothing() {
        ProjectRecord record = ProjectRecord.inMemory();
        String missing = scratch.resolve("no-such-audit.md").toString();
        ObjectNode call = foundCall("28k");
        call.withArray("audits").addObject().put("gate", "RAW_SPEC").put("file", missing).put("round", 0);

        ToolResponse answer = call(record, call);

        assertFalse(answer.isSuccess());
        assertEquals("FOUND_REFUSED", answer.getError().getReason());
        assertTrue(answer.getError().getMessage().contains(missing), answer.getError().getMessage());
        assertTrue(record.sprint("28k").isEmpty());
    }

    @Test
    @DisplayName("a verdict key in the call changes nothing: the audit reads the verdict of its file, and the input schema has no property named after a verdict")
    void aVerdictInTheCallIsNotRead() throws IOException {
        ProjectRecord record = ProjectRecord.inMemory();
        ObjectNode call = foundCall("28k").put("verdict", "SIGN-OFF");
        call.withArray("audits").addObject().put("gate", "RAW_SPEC").put("file", file("a1.md", "VERDICT: REFUSE")).put("round", 0)
            .put("verdict", "SIGN-OFF");

        ToolResponse answer = call(record, call);

        assertTrue(answer.isSuccess(), String.valueOf(answer.getError()));
        assertEquals(Audit.Verdict.REFUSE, record.sprint("28k").orElseThrow().audits().get(0).verdict());
        assertFalse(schemaNamesAVerdict(new ProjectTool(() -> null, null, record).getInputSchema()), "the schema names a verdict");
    }

    private static boolean schemaNamesAVerdict(Object node) {
        if (node instanceof Map<?, ?> map) {
            return map.entrySet().stream().anyMatch(entry -> String.valueOf(entry.getKey()).toLowerCase().contains("verdict") || schemaNamesAVerdict(entry.getValue()));
        }
        if (node instanceof List<?> list) {
            return list.stream().anyMatch(ProjectToolImportTest::schemaNamesAVerdict);
        }
        return false;
    }

    @Test
    @DisplayName("a missing name and an unknown gate or phase are invalid-parameter answers and enter nothing")
    void aMissingNameAndAnUnknownGateOrDocumentStepEnterNothing() throws IOException {
        ProjectRecord record = ProjectRecord.inMemory();
        ToolResponse noName = call(record, JSON.createObjectNode().put("action", "sprint_found"));
        ObjectNode badGate = foundCall("28k");
        badGate.withArray("audits").addObject().put("gate", "NOT_A_GATE").put("file", file("a1.md", "VERDICT: SIGN-OFF"));
        ObjectNode badPhase = foundCall("28m");
        badPhase.withArray("signOffs").addObject().put("documentStep", "NOT_A_PHASE").put("file", file("s.md", "signed"));

        for (ToolResponse answer : List.of(noName, call(record, badGate), call(record, badPhase))) {
            assertFalse(answer.isSuccess());
            assertEquals("INVALID_PARAMETER", answer.getError().getCode(), answer.getError().getMessage());
        }
        assertTrue(record.sprints().isEmpty());
    }

    @Test
    @DisplayName("each of import_sprint, close_sprint, sign_import and add_audit_from_file called through the tool is refused naming it as his command, and the record is equal")
    void hisFourImportCommandsAreRefusedAndTheRecordIsUnchanged() throws IOException {
        ProjectRecord record = ProjectRecord.inMemory();
        assertTrue(call(record, foundCall("28k")).isSuccess());
        String before = record.sprints() + " " + record.sprint("28k").orElseThrow().standing() + " history=" + record.history().size();

        for (String name : List.of("import_sprint", "close_sprint", "sign_import", "add_audit_from_file")) {
            ToolResponse answer = call(record, JSON.createObjectNode().put("action", name).put("sprint", "28k").put("name", "28k")
                .put("gate", "RAW_SPEC").put("file", file("a.md", "VERDICT: SIGN-OFF")));

            assertFalse(answer.isSuccess(), name);
            String why = answer.getError().getMessage();
            assertTrue(why.contains(name) && why.contains("his command"), name + ": " + why);
            assertEquals(before, record.sprints() + " " + record.sprint("28k").orElseThrow().standing() + " history=" + record.history().size(), name);
        }
        assertEquals(Sprint.Standing.FOUND, record.sprint("28k").orElseThrow().standing());
    }

    @Test
    @DisplayName("the description and the action parameter carry the list of his commands verbatim and name sprint_found; the action enum lists each command once")
    void theToolTextIsRenderedFromHisCommands() {
        ProjectTool tool = new ProjectTool(() -> null, null, ProjectRecord.inMemory());
        String joined = String.join(", ", ProjectRecord.HIS_COMMANDS);
        @SuppressWarnings("unchecked")
        Map<String, Object> properties = (Map<String, Object>) tool.getInputSchema().get("properties");
        @SuppressWarnings("unchecked")
        Map<String, Object> action = (Map<String, Object>) properties.get("action");

        assertTrue(tool.getDescription().contains(joined), "the description does not carry the list of his commands");
        assertTrue(((String) action.get("description")).contains(joined), "the action parameter does not carry the list of his commands");
        assertTrue(tool.getDescription().contains("sprint_found"));
        List<?> values = (List<?>) action.get("enum");
        assertEquals(1, values.stream().filter("sprint_found"::equals).count());
        for (String command : ProjectRecord.HIS_COMMANDS) {
            assertEquals(1, values.stream().filter(command::equals).count(), command);
        }
    }
}
