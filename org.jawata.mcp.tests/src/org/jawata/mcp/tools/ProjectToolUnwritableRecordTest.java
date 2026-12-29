package org.jawata.mcp.tools;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

import org.jawata.mcp.learn.Audit.Gate;
import org.jawata.mcp.learn.AuditOrder;
import org.jawata.mcp.learn.ProjectRecord;
import org.jawata.mcp.models.ToolResponse;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * A record whose file a newer jawata wrote takes no change through any door (28i R1.1 B2 cut, checkpoint C-B2-1, ledger row 28i-R11pm-6;
 * the plan's E2: "every command is refused with the reason"). This engine does not write such a file, so a change would live in memory
 * only and be gone at the next start while its caller was told it was made. His commands were refused already; here the agents' doors of
 * the {@code project} tool and the audit a hire leaves are refused with the file's sentence, and nothing changes in memory. Reading stays
 * allowed.
 */
class ProjectToolUnwritableRecordTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static final String NEWER = "{\"format\":3,\"sprints\":[{\"name\":\"28z\",\"somethingNewer\":true,\"stages\":[{\"id\":\"1.1\",\"title\":\"First\","
        + "\"origin\":\"from the plan\",\"checkpoint\":\"\",\"order\":0,\"releaseAdvice\":false,\"toDo\":{\"marked\":false},\"plans\":[]}]}]}";

    @TempDir
    Path folder;

    @Test
    @DisplayName("on a file a newer jawata wrote every agent door that changes the record is refused with the file's sentence, the audit of a hire too; nothing changes in memory or in the file, and reading still answers")
    void everyDoorThatChangesTheRecordIsRefused() throws IOException {
        Path file = folder.resolve("project-control.json");
        Files.writeString(file, NEWER);
        ProjectRecord record = ProjectRecord.keptInFile(file, null);
        ProjectTool tool = new ProjectTool(() -> null, null, record);
        int sprintsBefore = record.sprints().size();
        Map<String, ObjectNode> doors = new LinkedHashMap<>();
        doors.put("sprint_add", JSON.createObjectNode().put("action", "sprint_add").put("name", "s2"));
        doors.put("stage_add", JSON.createObjectNode().put("action", "stage_add").put("sprint", "28z").put("id", "1.2").put("title", "Second")
            .put("origin", "from the plan").put("releaseAdvice", "no"));
        doors.put("phase_add", JSON.createObjectNode().put("action", "phase_add").put("sprint", "28z").put("name", "2e"));
        doors.put("stage_place", JSON.createObjectNode().put("action", "stage_place").put("sprint", "28z").put("stage", "1.1").put("phase", "2e"));
        ObjectNode deliverables = JSON.createObjectNode().put("action", "sprint_deliverables").put("sprint", "28z");
        deliverables.putArray("deliverables").add("a deliverable");
        doors.put("sprint_deliverables", deliverables);
        doors.put("sprint_found", JSON.createObjectNode().put("action", "sprint_found").put("name", "found-1"));
        doors.put("order_done", JSON.createObjectNode().put("action", "order_done").put("order", "o1"));

        Map<String, String> said = new LinkedHashMap<>();
        doors.forEach((name, arguments) -> {
            ToolResponse answer = tool.execute(arguments);
            said.put(name, answer.isSuccess() ? "(success)" : answer.getError().getCode() + ": " + answer.getError().getMessage());
        });
        ProjectRecord.Answer audit = record.auditHireEnded("hire-1", "spec-auditor", new AuditOrder("28z", Gate.RAW_SPEC, ""), "VERDICT: SIGN-OFF");
        ProjectRecord.Answer typedRelease = record.openReleaseOrder(org.jawata.mcp.agent.Channel.HOST, "v9.9.9",
            org.jawata.mcp.learn.ReleaseOrder.How.TYPED_WORD, java.time.Instant.parse("2026-12-16T08:00:00Z"));
        ObjectNode plan = JSON.createObjectNode().put("action", "enter").put("name", "a plan");
        plan.putArray("steps").addObject().put("title", "the one step").putObject("check").put("tool", "compile_workspace").putObject("arguments");
        ToolResponse entered = new PlanStepsTool(record).execute(plan);
        Path elsewhere = Files.createDirectories(folder.resolve("elsewhere"));
        ProjectRecord.Moved moved = record.usePlansFolder(org.jawata.mcp.agent.Channel.HOST, elsewhere.toString());
        ToolResponse status = tool.execute(JSON.createObjectNode().put("action", "status"));

        assertAll(
            () -> assertFalse(moved.answer().applied(), "his command moved a record that cannot be written into another folder"),
            () -> assertTrue(moved.answer().reason().contains("newer jawata"), moved.answer().reason()),
            () -> assertFalse(Files.exists(elsewhere.resolve("project-control.json")), "the refused move wrote a record file"),
            () -> said.forEach((name, answer) -> assertTrue(!answer.equals("(success)") && answer.contains("newer jawata"), name + " answered " + answer)),
            () -> assertEquals(7, said.size(), "the CONTROL: seven doors were tried"),
            () -> assertFalse(audit.applied(), "the audit of a hire was written"),
            () -> assertTrue(audit.reason().contains("newer jawata"), audit.reason()),
            () -> assertFalse(typedRelease.applied(), "his typed release word opened an order on a record that cannot be written"),
            () -> assertTrue(typedRelease.reason().contains("newer jawata"), typedRelease.reason()),
            () -> assertTrue(record.orders().isEmpty(), "an order is in memory"),
            () -> assertFalse(entered.isSuccess(), "a work plan was entered through plan_steps on a record that cannot be written"),
            () -> assertTrue(entered.isSuccess() || entered.getError().getMessage().contains("newer jawata"), "plan_steps enter answered without the file's sentence"),
            () -> assertTrue(record.ledger().view().isEmpty(), "a plan is in the ledger"),
            () -> assertEquals(sprintsBefore, record.sprints().size(), "no sprint was entered in memory"),
            () -> assertTrue(record.sprint("28z").map(sprint -> sprint.phases().isEmpty() && sprint.deliverables().isEmpty() && sprint.audits().isEmpty()
                && sprint.stage("1.2").isEmpty()).orElse(true), "nothing was entered into the sprint in memory"),
            () -> assertEquals(NEWER, Files.readString(file), "the file is as the newer jawata wrote it"),
            () -> assertTrue(status.isSuccess(), "reading the record is still answered"));
    }

    @Test
    @SuppressWarnings("unchecked")
    @DisplayName("every action of the project tool that is neither one that leaves the record alone nor his command is refused on a record that cannot be written: an action added to the tool and not to its list of changing actions fails here")
    void everyActionThatChangesTheRecordAsksFirst() throws IOException {
        Path file = folder.resolve("project-control.json");
        Files.writeString(file, NEWER);
        ProjectRecord record = ProjectRecord.keptInFile(file, null);
        ProjectTool tool = new ProjectTool(() -> null, null, record);
        // sign_off_typed is main's own command, not one of his: SignOffChatWayTest proves it.
        java.util.Set<String> leaveTheRecordAlone = java.util.Set.of("list", "add", "remove", "status", "unowned_decisions", "sign_off_typed");
        java.util.List<String> actions = (java.util.List<String>) ((Map<String, Object>) ((Map<String, Object>) tool.getInputSchema().get("properties")).get("action")).get("enum");

        Map<String, String> notAsked = new LinkedHashMap<>();
        for (String action : actions) {
            if (leaveTheRecordAlone.contains(action) || ProjectRecord.HIS_COMMANDS.contains(action)) {
                continue;
            }
            ToolResponse answer = tool.execute(JSON.createObjectNode().put("action", action));
            String said = answer.isSuccess() ? "(success)" : answer.getError().getMessage();
            if (!said.contains("newer jawata")) {
                notAsked.put(action, said);
            }
        }

        assertAll(
            () -> assertEquals(Map.of(), notAsked, "these actions change the record and did not ask whether it can be written"),
            () -> assertTrue(actions.contains("stage_place") && !leaveTheRecordAlone.contains("stage_place") && !ProjectRecord.HIS_COMMANDS.contains("stage_place"),
                "the CONTROL: stage_place is an action that changes the record, so this test walks it"),
            () -> assertTrue(actions.containsAll(leaveTheRecordAlone), "the CONTROL: the actions named as leaving the record alone exist: " + actions),
            () -> assertTrue(actions.size() > leaveTheRecordAlone.size() + ProjectRecord.HIS_COMMANDS.size(), "the CONTROL: at least one action was tried"));
    }

    @Test
    @SuppressWarnings("unchecked")
    @DisplayName("every action of the plan_steps tool but list is refused with the file's sentence on a record that cannot be written: an action added to the tool that enters a plan without asking fails here, and nothing reaches the ledger or the file")
    void everyActionOfPlanStepsThatChangesTheRecordAsksFirst() throws IOException {
        Path file = folder.resolve("project-control.json");
        Files.writeString(file, NEWER);
        ProjectRecord record = ProjectRecord.keptInFile(file, null);
        PlanStepsTool tool = new PlanStepsTool(record);
        java.util.List<String> actions = (java.util.List<String>) ((Map<String, Object>) ((Map<String, Object>) tool.getInputSchema().get("properties")).get("action")).get("enum");

        Map<String, String> notAsked = new LinkedHashMap<>();
        java.util.List<String> walked = new java.util.ArrayList<>();
        for (String action : actions) {
            if (action.equals("list")) {
                continue;
            }
            walked.add(action);
            ToolResponse answer = tool.execute(JSON.createObjectNode().put("action", action));
            String said = answer.isSuccess() ? "(success)" : answer.getError().getMessage();
            if (!said.contains("newer jawata")) {
                notAsked.put(action, said);
            }
        }

        assertAll(
            () -> assertEquals(Map.of(), notAsked, "these actions of plan_steps change the record and did not ask whether it can be written"),
            () -> assertTrue(record.ledger().view().isEmpty(), "a plan is in the ledger"),
            () -> assertEquals(NEWER, Files.readString(file), "the file is as the newer jawata wrote it"),
            () -> assertFalse(walked.isEmpty(), "the CONTROL: at least one action was tried"),
            () -> assertTrue(walked.contains("enter"), "the CONTROL: enter is among the actions walked: " + walked));
    }
}
