package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.jawata.mcp.agent.Channel;
import org.jawata.mcp.learn.ProjectRecord.Sprint;
import org.jawata.mcp.step.GateOutcome;
import org.jawata.mcp.step.PlanId;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 28i R1.1 C2c G5 (design 5.3 and 6): {@code Sprint#progress} gives one row per deliverable, then fixes, not placed and release where a stage needs
 * them, and the whole as their sum; the snapshot carries the same rows and the same whole under {@code progress} and {@code whole}.
 */
class SprintProgressRowsTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @TempDir
    java.nio.file.Path planFolder;

    private final ProjectRecord record = ProjectRecord.inMemory();

    /** How many plans the test opened: the ledger refuses a second open plan of the same name. */
    private int plans;

    private PlanId planWithChecks(int checks, int passed) {
        List<PlannedStep> chain = new ArrayList<>();
        for (int step = 0; step < checks; step++) {
            chain.add(new PlannedStep("step " + step, "compile_workspace", JSON.createObjectNode(), null, false, false));
        }
        PlanId plan = record.ledger().openSprint("plan " + (++plans), "", chain);
        for (int step = 0; step < passed; step++) {
            record.ledger().advanceIfGatePassed(plan, new GateOutcome("compile_workspace", JSON.createObjectNode(), 0, true));
        }
        return plan;
    }

    /** A stage of the sprint with one plan of {@code checks} checks, {@code passed} of them passed. */
    private void stage(Sprint sprint, String id, String after, boolean release, int checks, int passed) {
        sprint.addStage(id, after, "stage " + id, "from the plan", "", release, "");
        record.attach(planWithChecks(checks, passed), sprint.name(), id);
    }

    /** Sprint 28p: deliverables A and B; S1 and S5 serve A, S2 serves B, S3 is a fix, S4 serves nothing, S5 gets a release. */
    private Sprint fullSprint() {
        Sprint sprint = record.addSprint("28p");
        sprint.holdDeliverables(List.of("A", "B"));
        ApprovedPlan.heldBy(sprint, planFolder);
        stage(sprint, "S1", "", false, 3, 2);
        stage(sprint, "S2", "S1", false, 2, 2);
        stage(sprint, "S3", "S2", false, 1, 0);
        stage(sprint, "S4", "S3", false, 4, 1);
        stage(sprint, "S5", "S4", true, 2, 1);
        sprint.placeStage("S1", null, "A", null);
        sprint.placeStage("S2", null, "B", null);
        sprint.placeStage("S3", null, null, true);
        sprint.placeStage("S5", null, "A", null);
        return sprint;
    }

    private static List<String> keysOf(SprintProgress progress) {
        return progress.rows().stream().map(SprintProgress.Row::key).toList();
    }

    private static SprintProgress.Row row(SprintProgress progress, String key) {
        return progress.rows().stream().filter(row -> row.key().equals(key)).findFirst().orElseThrow();
    }

    private JsonNode snapshotOf(String sprintName) {
        for (JsonNode sprint : ProjectSnapshot.of(record).get("sprints")) {
            if (sprintName.equals(sprint.get("name").asText())) {
                return sprint;
            }
        }
        throw new AssertionError("sprint " + sprintName + " is not in the snapshot");
    }

    @Test
    @DisplayName("(1) two deliverables, a fix, an unplaced and a release stage give five rows in order plus the whole, the whole being their sum")
    void fiveRowsInOrderAndTheWholeIsTheirSum() {
        Sprint sprint = fullSprint();

        SprintProgress progress = sprint.progress();

        SprintProgress.Row a = progress.rows().get(0);
        SprintProgress.Row b = progress.rows().get(1);
        assertAll(
            () -> assertEquals(List.of("deliverable:A", "deliverable:B", "fixes", "unplaced", "release"), keysOf(progress)),
            () -> assertEquals(List.of("A", "B", "Fixes", "Not placed", "Release"), progress.rows().stream().map(SprintProgress.Row::name).toList()),
            () -> assertEquals(List.of("S1", "S5"), a.stages()),
            () -> assertEquals(List.of("S2"), b.stages()),
            () -> assertEquals(List.of("S3"), row(progress, "fixes").stages()),
            () -> assertEquals(List.of("S4"), row(progress, "unplaced").stages()),
            () -> assertEquals(List.of("S5"), row(progress, "release").stages()),
            () -> assertEquals(3, a.passed(), "S1 passed 2 and S5 passed 1"),
            () -> assertEquals(5, a.total()),
            () -> assertEquals(2, b.passed()),
            () -> assertEquals(2, b.total()),
            () -> assertEquals(0, row(progress, "fixes").passed()),
            () -> assertEquals(1, row(progress, "fixes").total()),
            () -> assertEquals(1, row(progress, "unplaced").passed()),
            () -> assertEquals(4, row(progress, "unplaced").total()),
            () -> assertEquals(0, row(progress, "release").passed(), "no release order is given"),
            () -> assertEquals(1, row(progress, "release").total()),
            () -> assertEquals(progress.rows().stream().mapToInt(SprintProgress.Row::passed).sum(), progress.whole().passed()),
            () -> assertEquals(progress.rows().stream().mapToInt(SprintProgress.Row::total).sum(), progress.whole().total()),
            () -> assertEquals(6, progress.whole().passed()),
            () -> assertEquals(13, progress.whole().total()),
            () -> assertEquals("whole", progress.whole().key()),
            () -> assertEquals(List.of(), progress.whole().stages()));
    }

    @Test
    @DisplayName("(1b) each row's passed and total equal the sums the record's own stage counts give")
    void theRowsEqualTheStageCounts() {
        Sprint sprint = fullSprint();
        Map<PlanId, PlanLedger.PlanView> held = StageProgress.held(record);

        SprintProgress progress = sprint.progress(held);

        assertEquals(5, progress.rows().size(), "five rows");
        for (SprintProgress.Row row : progress.rows()) {
            if (row.key().equals("release")) {
                continue;
            }
            int passed = 0;
            int total = 0;
            for (String id : row.stages()) {
                StageProgress counted = StageProgress.ofStage(record, held, sprint, sprint.stage(id).orElseThrow());
                passed += counted.passed();
                total += counted.entered();
            }
            assertEquals(passed, row.passed(), row.key());
            assertEquals(total, row.total(), row.key());
        }
    }

    @Test
    @DisplayName("(2) a deliverable with no stage has total 0, percent null and says no steps yet")
    void aDeliverableWithNoStageHasNoSteps() {
        Sprint sprint = record.addSprint("28q");
        sprint.holdDeliverables(List.of("A"));

        SprintProgress progress = sprint.progress();
        SprintProgress.Row only = progress.rows().get(0);

        assertAll(
            () -> assertEquals(1, progress.rows().size()),
            () -> assertEquals("deliverable:A", only.key()),
            () -> assertEquals(0, only.total()),
            () -> assertNull(only.percent()),
            () -> assertEquals("no steps yet", only.said()));
    }

    @Test
    @DisplayName("(3) percent is the floor: 7 of 9 is 77, 0 of 3 is 0, 3 of 3 is 100; a row says passed of total steps and its kind")
    void percentIsTheFloor() {
        assertAll(
            () -> assertEquals(77, new SprintProgress.Row("whole", "", 7, 9, List.of()).percent()),
            () -> assertEquals(0, new SprintProgress.Row("whole", "", 0, 3, List.of()).percent()),
            () -> assertEquals(100, new SprintProgress.Row("whole", "", 3, 3, List.of()).percent()),
            () -> assertEquals("7 of 9 steps", new SprintProgress.Row("whole", "", 7, 9, List.of()).said()),
            () -> assertEquals("deliverable", new SprintProgress.Row("deliverable:x", "x", 0, 0, List.of()).kind()),
            () -> assertEquals("fixes", new SprintProgress.Row("fixes", "Fixes", 0, 0, List.of()).kind()),
            () -> assertEquals("unplaced", new SprintProgress.Row("unplaced", "Not placed", 0, 0, List.of()).kind()),
            () -> assertEquals("release", new SprintProgress.Row("release", "Release", 0, 0, List.of()).kind()),
            () -> assertEquals("whole", new SprintProgress.Row("whole", "", 0, 0, List.of()).kind()));
    }

    @Test
    @DisplayName("(4) the release row counts a stage as passed when its release order is used, and not while the order is open")
    void theReleaseRowCountsAUsedOrder() {
        Sprint sprint = record.addSprint("28r");
        sprint.addStage("R1", "", "release stage", "from the plan", "", true, "");

        boolean opened = record.openReleaseOrder(Channel.HOST, "", ReleaseOrder.How.TYPED_WORD, Instant.parse("2026-12-12T10:00:00Z")).applied();
        SprintProgress.Row whileOpen = row(sprint.progress(), "release");
        boolean used = record.useReleaseOrder();
        SprintProgress.Row afterUse = row(sprint.progress(), "release");

        assertAll(
            () -> assertTrue(opened, "the order was refused"),
            () -> assertTrue(used, "the order was not used"),
            () -> assertEquals(0, whileOpen.passed(), "an open order is not a release"),
            () -> assertEquals(1, whileOpen.total()),
            () -> assertEquals(1, afterUse.passed(), "a used order is"),
            () -> assertEquals(1, afterUse.total()));
    }

    @Test
    @DisplayName("(5) the snapshot's progress and whole carry the numbers of Sprint#progress, percent null for total 0, changedAt, changedBy and said as the sprint kept them")
    void theSnapshotCarriesTheRows() {
        Sprint sprint = fullSprint();
        sprint.holdDeliverables(List.of("A", "B", "C"));
        SprintProgress expected = sprint.progress();

        JsonNode shown = snapshotOf("28p");
        JsonNode rows = shown.get("progress");
        JsonNode whole = shown.get("whole");

        assertEquals(expected.rows().size(), rows.size(), rows.toString());
        for (int index = 0; index < expected.rows().size(); index++) {
            SprintProgress.Row want = expected.rows().get(index);
            JsonNode got = rows.get(index);
            assertEquals(want.kind(), got.get("row").asText(), got.toString());
            assertEquals(want.name(), got.get("name").asText(), got.toString());
            assertEquals(want.passed(), got.get("passed").asInt(), got.toString());
            assertEquals(want.total(), got.get("total").asInt(), got.toString());
            if (want.percent() == null) {
                assertTrue(got.has("percent") && got.get("percent").isNull(), "percent is JSON null: " + got);
            } else {
                assertEquals(want.percent(), got.get("percent").asInt(), got.toString());
            }
            assertEquals(want.saidWithChange(), got.get("said").asText(), got.toString());
            assertEquals(want.changedAt() == null ? null : want.changedAt().toString(), got.get("changedAt").isNull() ? null : got.get("changedAt").asText(), got.toString());
            assertEquals(want.changedBy(), got.get("changedBy").isNull() ? null : Integer.valueOf(got.get("changedBy").asInt()), got.toString());
            List<String> stages = new ArrayList<>();
            got.get("stages").forEach(id -> stages.add(id.asText()));
            assertEquals(want.stages(), stages, got.toString());
        }
        JsonNode empty = rows.get(2);
        assertAll(
            () -> assertEquals("deliverable", rows.get(0).get("row").asText()),
            () -> assertEquals("C", empty.get("name").asText(), empty.toString()),
            () -> assertEquals(0, empty.get("total").asInt(), "the deliverable C has no stage: " + empty),
            () -> assertTrue(empty.get("percent").isNull(), empty.toString()),
            () -> assertEquals(expected.whole().passed(), whole.get("passed").asInt()),
            () -> assertEquals(expected.whole().total(), whole.get("total").asInt()),
            () -> assertEquals(expected.whole().percent(), whole.get("percent").asInt()),
            () -> assertEquals(expected.whole().saidWithChange(), whole.get("said").asText()),
            () -> assertEquals(expected.whole().changedAt().toString(), whole.get("changedAt").asText(), whole.toString()),
            () -> assertEquals(expected.whole().changedBy(), Integer.valueOf(whole.get("changedBy").asInt()), whole.toString()));
    }

    @Test
    @DisplayName("(6) a sprint with no fix, no unplaced and no release stage has no fixes, unplaced or release row")
    void theOptionalRowsAreOnlyThereWhenAStageNeedsThem() {
        Sprint sprint = record.addSprint("28s");
        sprint.holdDeliverables(List.of("A"));
        ApprovedPlan.heldBy(sprint, planFolder);
        stage(sprint, "S1", "", false, 2, 1);
        sprint.placeStage("S1", null, "A", null);

        SprintProgress progress = sprint.progress();
        JsonNode rows = snapshotOf("28s").get("progress");

        assertAll(
            () -> assertEquals(List.of("deliverable:A"), keysOf(progress)),
            () -> assertEquals(1, rows.size(), rows.toString()),
            () -> assertFalse(rows.toString().contains("\"fixes\"")),
            () -> assertFalse(rows.toString().contains("\"unplaced\"")),
            () -> assertFalse(rows.toString().contains("\"release\"")));
    }
}
