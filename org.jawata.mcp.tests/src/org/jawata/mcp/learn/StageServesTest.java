package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.jawata.mcp.learn.ProjectRecord.Answer;
import org.jawata.mcp.learn.ProjectRecord.Serves;
import org.jawata.mcp.learn.ProjectRecord.Sprint;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * What a stage serves (28i R1.1 C2c, step G4a, design 5.1): a deliverable of its sprint, the fixes, or nothing. A fix is told apart from a
 * deliverable by the stage's {@code serves} and by nothing else; a stage never serves a deliverable and is a fix at once.
 */
class StageServesTest {

    private static Sprint sprintWithDeliverables() {
        ProjectRecord record = ProjectRecord.inMemory();
        Sprint sprint = record.addSprint("g4");
        sprint.holdDeliverables(List.of("x", "y"));
        sprint.addStage("S1", "", "stage S1", "from the plan", "", false, "");
        sprint.addStage("S2", "", "stage S2", "from the plan", "", false, "");
        return sprint;
    }

    private static Serves servesOf(Sprint sprint, String stageId) {
        return sprint.stage(stageId).orElseThrow().serves();
    }

    @Test
    @DisplayName("the row key of a serves is deliverable:<name>, fixes or unplaced, whichever way it was made")
    void theRowKeysAreComposedInOnePlace() {
        assertAll(
            () -> assertEquals("deliverable:x", Serves.deliverable("x").rowKey()),
            () -> assertEquals("deliverable:x", Serves.deliverable("  x ").rowKey(), "the name is stripped"),
            () -> assertEquals("fixes", Serves.fix().rowKey()),
            () -> assertEquals("unplaced", Serves.none().rowKey()));
    }

    @Test
    @DisplayName("a serves with a deliverable and a fix at once is refused when it is made")
    void aServesCannotBeBoth() {
        IllegalArgumentException refused = assertThrows(IllegalArgumentException.class, () -> new Serves("x", true));

        assertEquals("a stage serves a deliverable or is a fix, not both", refused.getMessage());
    }

    @Test
    @DisplayName("a stage is placed into a deliverable, then made a fix in one call, then taken out of the fixes: each is applied and serves() shows it")
    void aStageIsPlacedAsADeliverableThenAsAFixThenTakenOut() {
        Sprint sprint = sprintWithDeliverables();

        Answer intoX = sprint.placeStage("S1", null, "x", null);
        Serves afterX = servesOf(sprint, "S1");
        Answer asFix = sprint.placeStage("S1", null, "", true);
        Serves afterFix = servesOf(sprint, "S1");
        Answer out = sprint.placeStage("S1", null, null, false);
        Serves afterOut = servesOf(sprint, "S1");

        assertAll(
            () -> assertTrue(intoX.applied(), intoX.reason()),
            () -> assertEquals(new Serves("x", false), afterX),
            () -> assertTrue(asFix.applied(), asFix.reason()),
            () -> assertEquals(new Serves("", true), afterFix),
            () -> assertTrue(out.applied(), out.reason()),
            () -> assertEquals(new Serves("", false), afterOut),
            () -> assertEquals(new Serves("", false), servesOf(sprint, "S2"), "another stage is not touched"));
    }

    @Test
    @DisplayName("a call that gives a deliverable to a stage that is a fix, and does not clear the fix, is refused and the stage stays a fix")
    void aDeliverableForAFixIsRefused() {
        Sprint sprint = sprintWithDeliverables();
        sprint.placeStage("S1", null, null, true);

        Answer refused = sprint.placeStage("S1", null, "x", null);

        assertAll(
            () -> assertFalse(refused.applied()),
            () -> assertEquals("stage S1 cannot serve a deliverable and be a fix; give one", refused.reason()),
            () -> assertEquals(new Serves("", true), servesOf(sprint, "S1")));
    }

    @Test
    @DisplayName("a deliverable the sprint does not hold is refused and nothing changes, not even the phase given with it")
    void aDeliverableTheSprintDoesNotHoldIsRefused() {
        Sprint sprint = sprintWithDeliverables();
        sprint.addPhase("P", "");

        Answer refused = sprint.placeStage("S1", "P", "nope", null);
        Answer noStage = sprint.placeStage("S9", null, "x", null);
        Answer noPhase = sprint.placeStage("S1", "Q", "x", null);

        assertAll(
            () -> assertFalse(refused.applied()),
            () -> assertEquals("sprint g4 has no deliverable nope", refused.reason()),
            () -> assertEquals(new Serves("", false), servesOf(sprint, "S1")),
            () -> assertEquals("", sprint.stage("S1").orElseThrow().phase(), "the phase was not set"),
            () -> assertEquals("sprint g4 holds no stage S9", noStage.reason()),
            () -> assertEquals("sprint g4 has no phase Q", noPhase.reason()));
    }

    @Test
    @DisplayName("dropping a deliverable a stage still serves is refused and the deliverables stay; dropping one no stage serves is applied")
    void aDeliverableAStageServesCannotBeDropped() {
        Sprint sprint = sprintWithDeliverables();
        sprint.placeStage("S2", null, "y", null);

        Answer refused = sprint.holdDeliverables(List.of("x"));
        List<String> afterRefusal = sprint.deliverables();
        Answer dropped = sprint.holdDeliverables(List.of("y"));

        assertAll(
            () -> assertFalse(refused.applied()),
            () -> assertEquals("stage S2 serves deliverable y; place stage S2 first", refused.reason()),
            () -> assertEquals(List.of("x", "y"), afterRefusal),
            () -> assertTrue(dropped.applied(), dropped.reason()),
            () -> assertEquals(List.of("y"), sprint.deliverables()));
    }

    @Test
    @DisplayName("the snapshot shows serves on each stage as {deliverable, fix}: the name or null, and whether it is a fix")
    void theSnapshotShowsWhatEachStageServes() {
        ProjectRecord record = ProjectRecord.inMemory();
        Sprint sprint = record.addSprint("g4");
        sprint.holdDeliverables(List.of("x"));
        sprint.addStage("S1", "", "stage S1", "from the plan", "", false, "");
        sprint.addStage("S2", "", "stage S2", "from the plan", "", false, "");
        sprint.addStage("S3", "", "stage S3", "from the plan", "", false, "");
        sprint.placeStage("S1", null, "x", null);
        sprint.placeStage("S2", null, null, true);

        var stages = ProjectSnapshot.of(record).path("sprints").findValues("stages").get(0);

        assertAll(
            () -> assertEquals("{\"deliverable\":\"x\",\"fix\":false}", stages.get(0).path("serves").toString(), stages.get(0).toString()),
            () -> assertEquals("{\"deliverable\":null,\"fix\":true}", stages.get(1).path("serves").toString(), stages.get(1).toString()),
            () -> assertEquals("{\"deliverable\":null,\"fix\":false}", stages.get(2).path("serves").toString(), stages.get(2).toString()));
    }

    @Test
    @DisplayName("placeStage still puts a stage into a phase and takes it out, with the answers it always gave")
    void placeStagePutsAStageIntoAPhaseAndTakesItOut() {
        Sprint sprint = sprintWithDeliverables();
        sprint.addPhase("P", "");

        Answer in = sprint.placeStage("S1", "P", null, null);
        String inPhase = sprint.stage("S1").orElseThrow().phase();
        Answer out = sprint.placeStage("S1", "", null, null);
        Answer noPhase = sprint.placeStage("S1", "Q", null, null);
        Answer noStage = sprint.placeStage("S9", "P", null, null);

        assertAll(
            () -> assertTrue(in.applied()),
            () -> assertEquals("P", inPhase),
            () -> assertTrue(out.applied()),
            () -> assertEquals("", sprint.stage("S1").orElseThrow().phase()),
            () -> assertEquals("sprint g4 has no phase Q", noPhase.reason()),
            () -> assertEquals("sprint g4 holds no stage S9", noStage.reason()));
    }
}
