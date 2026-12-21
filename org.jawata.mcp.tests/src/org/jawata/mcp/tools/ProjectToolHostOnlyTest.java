package org.jawata.mcp.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

import org.jawata.mcp.agent.Channel;
import org.jawata.mcp.learn.ProjectRecord;
import org.jawata.mcp.models.ToolResponse;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 1.4b-4: his commands (mark, unmark, release_yes, release_no, approve_plan, sign_off, close_plan, remove_stage) are given on
 * the person's channel; the {@code project} tool, which an agent calls, refuses each of them naming it as his command and applies none.
 */
class ProjectToolHostOnlyTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static final List<String> HIS_COMMANDS = List.of("mark", "unmark", "release_yes", "release_no", "approve_plan", "sign_off",
        "close_plan", "remove_stage", "import_sprint", "close_sprint", "sign_import", "add_audit_from_file", "override");

    @TempDir
    Path scratch;

    /** A record with one sprint and one stage whose release he has chosen and ordered, so that marks, history and orders are not empty. */
    private ProjectRecord recordWithHisWork() throws IOException {
        ProjectRecord record = ProjectRecord.placed(scratch.resolve("engine"), Files.createDirectories(scratch.resolve("plans")).toString());
        new ProjectTool(() -> null, null, record).execute(JSON.readTree("{\"action\":\"sprint_add\",\"name\":\"28j\"}"));
        new ProjectTool(() -> null, null, record).execute(JSON.readTree("{\"action\":\"stage_add\",\"sprint\":\"28j\",\"id\":\"1.4\",\"title\":\"T\","
            + "\"origin\":\"from the plan\",\"releaseAdvice\":\"yes\"}"));
        assertTrue(record.command(Channel.HOST, "mark", JSON.readTree("{\"sprint\":\"28j\",\"stage\":\"1.4\"}")).path("ok").asBoolean());
        assertTrue(record.command(Channel.HOST, "release_yes", JSON.readTree("{\"sprint\":\"28j\",\"stage\":\"1.4\"}")).path("ok").asBoolean());
        assertTrue(record.openReleaseOrder(Channel.HOST, "", org.jawata.mcp.learn.ReleaseOrder.How.TYPED_WORD, java.time.Instant.now()).applied());
        return record;
    }

    /** What the record holds: its stages with marks and choices, the history, the orders, and the bytes of the control file. */
    private String held(ProjectRecord record) throws IOException {
        StringBuilder held = new StringBuilder();
        record.sprints().forEach(sprint -> sprint.stages().forEach(stage -> held.append(stage.id()).append(" marked=").append(stage.toDo().marked())
            .append(" choice=").append(stage.releaseChoice().isPresent()).append('\n')));
        held.append("history=").append(record.history().stream().filter(entry -> !entry.name().equals("steps_changed")).count()).append(" orders=").append(record.releaseOrders().size()).append('\n');
        try (Stream<Path> files = Files.walk(scratch)) {
            for (Path file : files.filter(f -> f.getFileName().toString().equals("project-control.json")).sorted().toList()) {
                held.append(Files.readString(file));
            }
        }
        return held.toString();
    }

    @Test
    @DisplayName("each of his thirteen commands called through the project tool is refused naming it as his command, and the record is equal before and after")
    void eachOfHisCommandsIsRefusedAndTheRecordIsUnchanged() throws IOException {
        ProjectRecord record = recordWithHisWork();
        String before = held(record);
        assertTrue(before.contains("history=3 orders=1"), before);

        for (String name : HIS_COMMANDS) {
            ToolResponse answer = new ProjectTool(() -> null, null, record).execute(JSON.readTree("{\"action\":\"" + name
                + "\",\"sprint\":\"28j\",\"stage\":\"1.4\",\"documentStep\":\"SPEC\",\"plan\":\"p1\",\"channel\":\"HOST\"}"));

            assertFalse(answer.isSuccess(), name + " must be refused");
            String why = answer.getError().getMessage();
            assertTrue(why.contains(name) && why.contains("his command"), name + " is refused naming it as his command: " + why);
            assertEquals(before, held(record), name + " changed the record");
        }
    }

    @Test
    @DisplayName("the tool's description and its action parameter each name every command of ProjectRecord.HIS_COMMANDS")
    void theToolTextNamesEachOfHisCommands() {
        ProjectTool tool = new ProjectTool(() -> null, null, ProjectRecord.inMemory());
        String description = tool.getDescription();
        @SuppressWarnings("unchecked")
        java.util.Map<String, Object> properties = (java.util.Map<String, Object>) tool.getInputSchema().get("properties");
        @SuppressWarnings("unchecked")
        java.util.Map<String, Object> action = (java.util.Map<String, Object>) properties.get("action");
        String actionText = (String) action.get("description");

        for (String command : ProjectRecord.HIS_COMMANDS) {
            assertTrue(description.contains(command), "the description does not name his command " + command);
            assertTrue(actionText.contains(command), "the action parameter does not name his command " + command);
        }
    }

    @Test
    @DisplayName("neither the tool's description nor its action parameter names release_order, and its action enum does not list it")
    void theToolTextDoesNotNameTheDeletedCommand() {
        ProjectTool tool = new ProjectTool(() -> null, null, ProjectRecord.inMemory());
        @SuppressWarnings("unchecked")
        java.util.Map<String, Object> properties = (java.util.Map<String, Object>) tool.getInputSchema().get("properties");
        @SuppressWarnings("unchecked")
        java.util.Map<String, Object> action = (java.util.Map<String, Object>) properties.get("action");

        assertFalse(tool.getDescription().contains("release_order"), "the description still names release_order");
        assertFalse(((String) action.get("description")).contains("release_order"), "the action parameter still names release_order");
        assertFalse(((List<?>) action.get("enum")).contains("release_order"), "the action enum still lists release_order");
    }

    @Test
    @DisplayName("an agent calling the project tool with the action release_order is answered as an unknown action and opens no order")
    void anAgentsReleaseOrderCallOpensNoOrder() throws IOException {
        ProjectRecord record = ProjectRecord.inMemory();
        record.addSprint("28j").addStage("1.4", "", "T", "from the plan", "", true, "");

        ToolResponse answer = new ProjectTool(() -> null, null, record).execute(JSON.readTree("{\"action\":\"release_order\",\"sprint\":\"28j\",\"stage\":\"1.4\"}"));

        assertFalse(answer.isSuccess());
        assertTrue(answer.getError().getMessage().contains("Unknown action 'release_order'"), answer.getError().getMessage());
        assertTrue(record.releaseOrders().isEmpty());
        assertTrue(record.history().stream().allMatch(entry -> entry.name().equals("steps_changed")), "the history holds no command row: " + record.history());
    }
}
