package org.jawata.mcp.tools;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import org.jawata.mcp.agent.Channel;
import org.jawata.mcp.learn.ProjectRecord;
import org.jawata.mcp.models.ToolResponse;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * 28i R1.2-2, the tool's side: the agent action {@code sprint_retire} takes a sprint entered by {@code sprint_found} out of the record, refuses
 * through {@code RETIRE_REFUSED} when the record refuses, needs its evidence, and leaves his command {@code close_sprint} refused.
 */
class ProjectToolSprintRetireTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String STATUS_LINE = "> **Status: closed 2026-06-04** with manager v0.14.0 shipped.";

    @TempDir
    Path scratch;

    private static ToolResponse call(ProjectRecord record, ObjectNode arguments) {
        return new ProjectTool(() -> null, null, record).execute(arguments);
    }

    private void foundThroughTheTool(ProjectRecord record, String name) throws IOException {
        Path plan = Files.writeString(scratch.resolve("plan-" + name + ".md"), "# Sprint " + name + "\n" + STATUS_LINE + "\n");
        ObjectNode found = JSON.createObjectNode().put("action", "sprint_found").put("name", name);
        found.putObject("documents").put("plan", plan.toString());
        found.withArray("stages").addObject().put("id", "1.1").put("title", "First").put("origin", "from the plan").put("releaseAdvice", "no");
        ToolResponse answer = call(record, found);
        assertTrue(answer.isSuccess(), String.valueOf(answer.getError()));
    }

    private static ObjectNode retireCall(String sprint, String evidence) {
        ObjectNode retire = JSON.createObjectNode().put("action", "sprint_retire");
        if (sprint != null) {
            retire.put("sprint", sprint);
        }
        if (evidence != null) {
            retire.put("evidence", evidence);
        }
        return retire;
    }

    @Test
    @DisplayName("sprint_retire retires a sprint made by sprint_found and answers retired true; a marked stage answers RETIRE_REFUSED and keeps it; no evidence is an invalid parameter; close_sprint stays his command")
    void theActionRetiresRefusesAndNeedsEvidence() throws IOException {
        ProjectRecord record = ProjectRecord.inMemory();
        foundThroughTheTool(record, "14");
        foundThroughTheTool(record, "15");
        record.sprint("15").orElseThrow().mark(Channel.HOST, "1.1");

        ToolResponse retired = call(record, retireCall("14", STATUS_LINE));
        ToolResponse refused = call(record, retireCall("15", STATUS_LINE));
        ToolResponse withoutEvidence = call(record, retireCall("15", null));
        int historyBefore = record.history().size();
        ToolResponse hisCommand = call(record, JSON.createObjectNode().put("action", "close_sprint").put("sprint", "15"));

        @SuppressWarnings("unchecked")
        Map<String, Object> data = retired.isSuccess() ? (Map<String, Object>) retired.getData() : Map.of();
        assertAll(
            () -> assertTrue(retired.isSuccess(), String.valueOf(retired.getError())),
            () -> assertEquals("14", data.get("sprint")),
            () -> assertEquals(true, data.get("retired")),
            () -> assertEquals(true, data.get("verified")),
            () -> assertTrue(record.sprint("14").isEmpty(), "sprint 14 is out of the record"),
            () -> assertFalse(refused.isSuccess(), "a marked stage refuses the retire"),
            () -> assertEquals("PRECONDITION_NOT_MET", refused.isSuccess() ? "" : refused.getError().getCode()),
            () -> assertEquals("RETIRE_REFUSED", refused.isSuccess() ? "" : refused.getError().getReason()),
            () -> assertTrue(record.sprint("15").isPresent(), "sprint 15 is kept"),
            () -> assertFalse(withoutEvidence.isSuccess(), "a call without evidence fails"),
            () -> assertEquals("INVALID_PARAMETER", withoutEvidence.isSuccess() ? "" : withoutEvidence.getError().getCode()),
            () -> assertFalse(hisCommand.isSuccess(), "close_sprint stays refused"),
            () -> assertEquals("PRECONDITION_NOT_MET", hisCommand.isSuccess() ? "" : hisCommand.getError().getCode()),
            () -> assertEquals("HIS_COMMAND", hisCommand.isSuccess() ? "" : hisCommand.getError().getReason()),
            () -> assertTrue(record.sprint("15").isPresent(), "close_sprint changed nothing"),
            () -> assertEquals(historyBefore, record.history().size(), "close_sprint wrote no history"));
    }
}
