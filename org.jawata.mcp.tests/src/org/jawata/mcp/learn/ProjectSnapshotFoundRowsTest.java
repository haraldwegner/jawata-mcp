package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.jawata.mcp.models.ToolResponse;
import org.jawata.mcp.tools.ProjectTool;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * R1.2-1 (d): the snapshot row of a FOUND sprint carries the count of the headings that fit nowhere and the progress rows a sprint in the record
 * has, so the page can draw a found sprint by its deliverables before anything is imported.
 */
class ProjectSnapshotFoundRowsTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @TempDir
    Path scratch;

    @Test
    @DisplayName("the snapshot row of the found 28l sprint carries otherHeadings 7, 14 deliverable rows, one release row and one unplaced row, each 0 of 0 with percent null, a whole of total 0, and the progress object")
    void theFoundRowCarriesTheRowsOfTheProgress() throws IOException {
        Path plan = scratch.resolve("sprint-28l-theia-plan.md");
        try (InputStream in = ProjectSnapshotFoundRowsTest.class.getResourceAsStream("/test-resources/plans/sprint-28l-theia-plan.md")) {
            assertNotNull(in, "the copy of the plan is on the test classpath");
            Files.write(plan, in.readAllBytes());
        }
        ProjectRecord record = ProjectRecord.inMemory();
        ObjectNode call = JSON.createObjectNode().put("action", "sprint_found").put("name", "28l");
        call.putObject("documents").put("plan", plan.toAbsolutePath().toString());
        ToolResponse answer = new ProjectTool(() -> null, null, record).execute(call);
        assertTrue(answer.isSuccess(), String.valueOf(answer.getError()));

        JsonNode row = ProjectSnapshot.of(record, new ProjectSnapshot.RunBlock(null, false, "team")).path("notInTheRecordYet").path("sprints").get(0);

        JsonNode rows = row.path("rows");
        List<String> kinds = new ArrayList<>();
        rows.forEach(each -> kinds.add(each.path("row").asText()));
        assertAll(
            () -> assertEquals("28l", row.path("name").asText()),
            () -> assertEquals(7, row.path("otherHeadings").asInt(-1), "the headings that are no stage"),
            () -> assertEquals(14, kinds.stream().filter("deliverable"::equals).count(), "one row per deliverable: " + kinds),
            () -> assertEquals(1, kinds.stream().filter("release"::equals).count(), "the release row: " + kinds),
            () -> assertEquals(1, kinds.stream().filter("unplaced"::equals).count(), "the row of the stages serving nothing: " + kinds),
            () -> assertTrue(deliverableRowsAreEmpty(rows), "each deliverable row is 0 of 0 with percent null: " + rows),
            () -> assertTrue(passedNothing(rows), "no row has a step passed, and a row with steps says 0 percent: " + rows),
            () -> assertEquals(sumOfTotals(rows), row.path("whole").path("total").asInt(-1), "the whole is the sum of the rows, as the engine counts it"),
            () -> assertEquals(0, row.path("whole").path("passed").asInt(-1), "the whole has no step passed"),
            () -> assertEquals(0, row.path("progress").path("passed").asInt(-1), "the existing progress object stays"),
            () -> assertTrue(row.path("progress").has("entered"), "the existing progress object stays"));
    }

    private static boolean deliverableRowsAreEmpty(JsonNode rows) {
        for (JsonNode each : rows) {
            if ("deliverable".equals(each.path("row").asText())
                && (each.path("passed").asInt(-1) != 0 || each.path("total").asInt(-1) != 0 || !each.path("percent").isNull())) {
                return false;
            }
        }
        return rows.size() > 0;
    }

    private static boolean passedNothing(JsonNode rows) {
        for (JsonNode each : rows) {
            boolean noSteps = each.path("total").asInt(-1) == 0;
            if (each.path("passed").asInt(-1) != 0 || (noSteps ? !each.path("percent").isNull() : each.path("percent").asInt(-1) != 0)) {
                return false;
            }
        }
        return rows.size() > 0;
    }

    private static int sumOfTotals(JsonNode rows) {
        int sum = 0;
        for (JsonNode each : rows) {
            sum += each.path("total").asInt();
        }
        return sum;
    }
}
