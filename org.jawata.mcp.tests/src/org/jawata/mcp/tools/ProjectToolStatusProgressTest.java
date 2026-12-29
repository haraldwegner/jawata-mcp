package org.jawata.mcp.tools;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.jawata.mcp.learn.ApprovedPlan;
import org.jawata.mcp.learn.PlannedStep;
import org.jawata.mcp.learn.ProjectRecord;
import org.jawata.mcp.learn.ProjectRecord.Sprint;
import org.jawata.mcp.learn.ProjectSnapshot;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.mcp.step.GateOutcome;
import org.jawata.mcp.step.PlanId;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 28i R1.3 S3 (D8, D3 (d)): {@code project(action=status)} carries, per sprint, the deliverables' rows ({@code progress}) and the sprint's
 * {@code whole}, drawn by the same function as the project page's snapshot, and the plans that hang under no stage with their names
 * ({@code notAttachedPlans}), which the snapshot carries too.
 */
class ProjectToolStatusProgressTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @TempDir
    Path scratch;

    /** How many plans the test opened: the ledger refuses a second open plan of the same name. */
    private int plans;

    private ProjectRecord record() throws IOException {
        return ProjectRecord.placed(scratch.resolve("engine"), Files.createDirectories(scratch.resolve("plans")).toString());
    }

    /** A plan of {@code checks} steps, {@code passed} of them passed, opened under {@code name}. */
    private PlanId plan(ProjectRecord record, String name, int checks, int passed) {
        List<PlannedStep> chain = new ArrayList<>();
        for (int step = 0; step < checks; step++) {
            chain.add(new PlannedStep("step " + step, "compile_workspace", JSON.createObjectNode(), null, false, false));
        }
        PlanId plan = record.ledger().openSprint(name, "", chain);
        for (int step = 0; step < passed; step++) {
            record.ledger().advanceIfGatePassed(plan, new GateOutcome("compile_workspace", JSON.createObjectNode(), 0, true));
        }
        return plan;
    }

    /** A stage of the sprint serving {@code deliverable}, with one plan of {@code checks} steps, {@code passed} of them passed. */
    private void stage(ProjectRecord record, Sprint sprint, String id, String after, String deliverable, int checks, int passed) {
        sprint.addStage(id, after, "stage " + id, "from the plan", "", false, "");
        record.attach(plan(record, "plan " + (++plans), checks, passed), sprint.name(), id);
        sprint.placeStage(id, null, deliverable, null);
    }

    /** Sprint 28p serves A (S1: 3 steps, 2 passed) and B (S2: 2 steps, 0 passed); sprint 28q serves C (S1: 1 step, 1 passed). */
    private ProjectRecord twoSprints() throws IOException {
        ProjectRecord record = record();
        Sprint first = record.addSprint("28p");
        first.holdDeliverables(List.of("A", "B"));
        ApprovedPlan.heldBy(first, scratch.resolve("approved"));
        stage(record, first, "S1", "", "A", 3, 2);
        stage(record, first, "S2", "S1", "B", 2, 0);
        Sprint second = record.addSprint("28q");
        second.holdDeliverables(List.of("C"));
        ApprovedPlan.heldBy(second, scratch.resolve("approved"));
        stage(record, second, "S1", "", "C", 1, 1);
        return record;
    }

    private static JsonNode statusOf(ProjectRecord record) throws IOException {
        ToolResponse answer = new ProjectTool(() -> null, null, record).execute(JSON.readTree("{\"action\":\"status\"}"));
        assertTrue(answer.isSuccess(), String.valueOf(answer.getError()));
        return JSON.valueToTree(answer.getData());
    }

    private static JsonNode sprintNamed(JsonNode sprints, String name) {
        for (JsonNode sprint : sprints) {
            if (name.equals(sprint.path("name").asText())) {
                return sprint;
            }
        }
        throw new AssertionError("sprint " + name + " is not in " + sprints);
    }

    private static JsonNode rowNamed(JsonNode sprint, String name) {
        for (JsonNode row : sprint.path("progress")) {
            if (name.equals(row.path("name").asText())) {
                return row;
            }
        }
        throw new AssertionError("no row " + name + " in " + sprint.path("progress"));
    }

    @Test
    @DisplayName("(a) every sprint row of the status answer carries progress and whole, JSON-equal to the same sprint's progress and whole in the snapshot")
    void theStatusRowsAreTheSnapshotsRows() throws IOException {
        ProjectRecord record = twoSprints();

        JsonNode status = statusOf(record);
        JsonNode snapshot = ProjectSnapshot.of(record);

        assertEquals(2, status.path("sprints").size(), status.toString());
        for (JsonNode sprint : status.path("sprints")) {
            JsonNode drawn = sprintNamed(snapshot.path("sprints"), sprint.path("name").asText());
            assertTrue(sprint.path("progress").isArray() && sprint.path("progress").size() > 0, "no progress in " + sprint);
            assertEquals(drawn.path("progress"), sprint.path("progress"), sprint.path("name").asText());
            assertTrue(sprint.path("whole").isObject(), "no whole in " + sprint);
            assertEquals(drawn.path("whole"), sprint.path("whole"), sprint.path("name").asText());
        }
    }

    @Test
    @DisplayName("(b) a deliverable served by a plan of three steps of which two passed reads passed 2, total 3, percent 66 and says 2 of 3 steps; the whole is the sum of the rows")
    void aDeliverableReadsItsStepsPassed() throws IOException {
        JsonNode sprint = sprintNamed(statusOf(twoSprints()).path("sprints"), "28p");

        JsonNode a = rowNamed(sprint, "A");
        JsonNode b = rowNamed(sprint, "B");
        JsonNode whole = sprint.path("whole");

        assertAll(
            () -> assertEquals(2, a.path("passed").asInt(), a.toString()),
            () -> assertEquals(3, a.path("total").asInt(), a.toString()),
            () -> assertEquals(66, a.path("percent").asInt(), a.toString()),
            () -> assertTrue(a.path("said").asText().startsWith("2 of 3 steps"), a.toString()),
            () -> assertEquals(0, b.path("passed").asInt(), b.toString()),
            () -> assertEquals(2, b.path("total").asInt(), b.toString()),
            () -> assertEquals(a.path("passed").asInt() + b.path("passed").asInt(), whole.path("passed").asInt(), whole.toString()),
            () -> assertEquals(a.path("total").asInt() + b.path("total").asInt(), whole.path("total").asInt(), whole.toString()));
    }

    @Test
    @DisplayName("(c) a deliverable with no stage reads passed 0, total 0, percent JSON null and says no steps yet")
    void aDeliverableWithNoStageHasNoSteps() throws IOException {
        ProjectRecord record = record();
        record.addSprint("28r").holdDeliverables(List.of("Lonely"));

        JsonNode row = rowNamed(sprintNamed(statusOf(record).path("sprints"), "28r"), "Lonely");

        assertAll(
            () -> assertEquals(0, row.path("passed").asInt(), row.toString()),
            () -> assertEquals(0, row.path("total").asInt(), row.toString()),
            () -> assertTrue(row.has("percent") && row.get("percent").isNull(), "percent is JSON null: " + row),
            () -> assertEquals("no steps yet", row.path("said").asText(), row.toString()));
    }

    @Test
    @DisplayName("(d) notAttachedPlans has one object per plan under no stage, with planId as the notAttached list gives it and the plan's name")
    void theLoosePlansComeWithTheirNames() throws IOException {
        ProjectRecord record = twoSprints();
        plan(record, "loose one", 1, 0);
        plan(record, "loose two", 2, 1);

        JsonNode status = statusOf(record);
        JsonNode loose = status.path("notAttachedPlans");

        assertTrue(loose.isArray(), status.toString());
        assertEquals(status.path("notAttached").size(), loose.size(), loose.toString());
        assertEquals(2, loose.size(), loose.toString());
        List<String> names = new ArrayList<>();
        for (int index = 0; index < loose.size(); index++) {
            assertEquals(status.path("notAttached").get(index).asText(), loose.get(index).path("planId").asText(), loose.toString());
            names.add(loose.get(index).path("name").asText());
        }
        assertEquals(List.of("loose one", "loose two"), names.stream().sorted().toList(), loose.toString());
    }

    @Test
    @DisplayName("(e) a plan attached under a stage is not in notAttachedPlans")
    void anAttachedPlanIsNotLoose() throws IOException {
        ProjectRecord record = twoSprints();
        PlanId loose = plan(record, "loose one", 1, 0);

        JsonNode answer = statusOf(record).path("notAttachedPlans");
        List<String> ids = new ArrayList<>();
        answer.forEach(entry -> ids.add(entry.path("planId").asText()));

        assertEquals(List.of(loose.toString()), ids, answer.toString());
        assertFalse(answer.toString().contains("plan 1"), "the plan attached under S1 is not loose: " + answer);
    }

    @Test
    @DisplayName("(f) the snapshot carries the same top-level notAttachedPlans, JSON-equal to the status answer's")
    void theSnapshotCarriesTheLoosePlansToo() throws IOException {
        ProjectRecord record = twoSprints();
        plan(record, "loose one", 1, 0);
        plan(record, "loose two", 2, 1);

        JsonNode snapshot = ProjectSnapshot.of(record);
        JsonNode status = statusOf(record);

        assertTrue(snapshot.path("notAttachedPlans").isArray(), snapshot.fieldNames().toString());
        assertEquals(2, snapshot.path("notAttachedPlans").size(), snapshot.path("notAttachedPlans").toString());
        assertEquals(status.path("notAttachedPlans"), snapshot.path("notAttachedPlans"));
    }
}
