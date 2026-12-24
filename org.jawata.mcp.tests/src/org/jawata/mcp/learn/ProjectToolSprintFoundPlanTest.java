package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.jawata.mcp.models.ToolResponse;
import org.jawata.mcp.tools.ProjectTool;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * R1.2-1 (c): {@code sprint_found} given only the path of sprint 28l's plan enters the plan's own stages, checkpoints and releases, its 14
 * deliverables and the deliverable each stage serves, and answers the count of the headings that fit nowhere.
 */
class ProjectToolSprintFoundPlanTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @TempDir
    Path scratch;

    @Test
    @DisplayName("sprint_found with only documents.plan = the 28l plan enters 36 stages (3 releases, 6 checkpoints), 14 deliverables, S0 serving D12, and answers otherHeadings 7, unplaced empty")
    @SuppressWarnings("unchecked")
    void thePlanAloneFillsTheSprint() throws IOException {
        Path plan = scratch.resolve("sprint-28l-theia-plan.md");
        try (InputStream in = ProjectToolSprintFoundPlanTest.class.getResourceAsStream("/test-resources/plans/sprint-28l-theia-plan.md")) {
            assertNotNull(in, "the copy of the plan is on the test classpath");
            Files.write(plan, in.readAllBytes());
        }
        ProjectRecord record = ProjectRecord.inMemory();
        ObjectNode call = JSON.createObjectNode().put("action", "sprint_found").put("name", "28l");
        call.putObject("documents").put("plan", plan.toAbsolutePath().toString());

        ToolResponse answer = new ProjectTool(() -> null, null, record).execute(call);

        assertTrue(answer.isSuccess(), String.valueOf(answer.getError()));
        Map<String, Object> data = (Map<String, Object>) answer.getData();
        ProjectRecord.Sprint sprint = record.sprint("28l").orElseThrow();
        List<String> releases = sprint.stages().stream().filter(ProjectRecord.Stage::releaseAdvice).map(ProjectRecord.Stage::id).toList();
        List<String> checkpoints = sprint.stages().stream().map(ProjectRecord.Stage::checkpoint).filter(c -> !c.isEmpty()).toList();
        assertAll(
            () -> assertEquals(36, sprint.stages().size(), "the stages of the plan"),
            () -> assertEquals(List.of("REL-A", "REL-A2", "REL-B"), releases),
            () -> assertEquals(List.of("C1", "C2", "C3", "C4", "C5", "C6"), checkpoints),
            () -> assertEquals(14, sprint.deliverables().size(), "the deliverables of the plan"),
            () -> assertEquals("D12", sprint.stage("S0").orElseThrow().serves().deliverable(), "S0 serves D12"),
            () -> assertEquals(7, data.get("otherHeadings"), "the headings that are no stage"),
            () -> assertEquals(List.of(), data.get("unplaced"), "nothing is listed by name"));
    }
}
