package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;

import org.jawata.mcp.agent.Channel;
import org.jawata.mcp.learn.ProjectRecord.Documents;
import org.jawata.mcp.learn.ProjectRecord.FoundStage;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * 28i R1.2 arch-6: each release row of the snapshot says whether the run stops at it. The run walks every OPEN or IMPORTED sprint in the
 * record's order, so the stop is the last marked stage of that walk, not the last marked stage of one sprint.
 */
class RunStopsHereTest {

    @TempDir
    Path folder;

    /** Finds the release row of the given sprint and stage in the snapshot's releases, failing when there is none. */
    private static JsonNode releaseRow(JsonNode snapshot, String sprint, String stage) {
        for (JsonNode row : snapshot.path("releases")) {
            if (sprint.equals(row.path("sprint").asText()) && stage.equals(row.path("stage").asText())) {
                return row;
            }
        }
        throw new AssertionError("no release row for " + sprint + " " + stage);
    }

    /** The row's runStopsHere, failing when the key is absent. */
    private static boolean stops(JsonNode row) {
        assertTrue(row.has("runStopsHere"), "the release row has no runStopsHere: " + row);
        return row.path("runStopsHere").asBoolean();
    }

    /** Every stage row of the snapshot, over all its sprints. */
    private static List<JsonNode> allStageRows(JsonNode snapshot) {
        List<JsonNode> rows = new java.util.ArrayList<>();
        for (JsonNode shown : snapshot.path("sprints")) {
            for (JsonNode row : shown.path("stages")) {
                rows.add(row);
            }
        }
        return rows;
    }

    /** Finds the stage row of the given sprint and stage in the snapshot's sprints, failing when there is none. */
    private static JsonNode stageRow(JsonNode snapshot, String sprint, String stage) {
        for (JsonNode shown : snapshot.path("sprints")) {
            if (!sprint.equals(shown.path("name").asText())) {
                continue;
            }
            for (JsonNode row : shown.path("stages")) {
                if (stage.equals(row.path("id").asText())) {
                    return row;
                }
            }
        }
        throw new AssertionError("no stage row for " + sprint + " " + stage);
    }

    /** The stage row's runEndsHere, failing when the key is absent. */
    private static boolean ends(JsonNode row) {
        assertTrue(row.has("runEndsHere"), "the stage row has no runEndsHere: " + row);
        return row.path("runEndsHere").asBoolean();
    }

    private static Documents documents(Path plan) {
        return new Documents("", "", "", plan.toString(), "");
    }

    private static void found(ProjectRecord record, String name, Path plan, FoundStage stage) {
        record.found(name, documents(plan), List.of(stage), List.of(), List.of(), List.of(), null, null, null);
    }

    private static ProjectRecord.Sprint sprintNamed(ProjectRecord record, String name) {
        for (ProjectRecord.Sprint sprint : record.sprints()) {
            if (sprint.name().equals(name)) {
                return sprint;
            }
        }
        throw new AssertionError("no sprint " + name);
    }

    /** A plan of two checks, both passed, attached to a stage makes the stage closed: the way ProjectSnapshotTest closes its stage 3. */
    private static org.jawata.mcp.step.PlanId closedPlan(ProjectRecord record, String name) {
        var chain = new java.util.ArrayList<PlannedStep>();
        for (int step = 0; step < 2; step++) {
            chain.add(new PlannedStep("step " + step, "compile_workspace", new com.fasterxml.jackson.databind.ObjectMapper().createObjectNode(), null, false, false));
        }
        org.jawata.mcp.step.PlanId plan = record.ledger().openSprint(name, "", chain);
        for (int step = 0; step < 2; step++) {
            record.ledger().advanceIfGatePassed(plan, new org.jawata.mcp.step.GateOutcome("compile_workspace",
                new com.fasterxml.jackson.databind.ObjectMapper().createObjectNode(), 0, true));
        }
        return plan;
    }

    @Test
    @DisplayName("with marks in two open sprints the stop is the first marked release of the walk, in the first sprint, and the second sprint's marked release is not a stop")
    void theStopIsAtTheFirstMarkedRelease() {
        ProjectRecord record = ProjectRecord.inMemory();
        ProjectRecord.Sprint first = record.addSprint("28a");
        first.addStage("A1", "", "A1", "from the plan", "", true, "the person sees the page");
        first.mark(Channel.HOST, "A1");
        ProjectRecord.Sprint second = record.addSprint("28b");
        second.addStage("B1", "", "B1", "from the plan", "", true, "the person sees the page");
        second.mark(Channel.HOST, "B1");

        JsonNode snapshot = ProjectSnapshot.of(record);

        assertTrue(stops(releaseRow(snapshot, "28a", "A1")));
        assertFalse(stops(releaseRow(snapshot, "28b", "B1")));
    }

    @Test
    @DisplayName("with two marked releases in one sprint the stop is the first of them, and the later marked release is not a stop")
    void oneSprintStopsAtTheFirstMarkedRelease() {
        ProjectRecord record = ProjectRecord.inMemory();
        ProjectRecord.Sprint sprint = record.addSprint("28c");
        sprint.addStage("C1", "", "C1", "from the plan", "", true, "the person sees the page");
        sprint.addStage("C2", "C1", "C2", "from the plan", "", true, "the person sees the page");
        sprint.mark(Channel.HOST, "C1");
        sprint.mark(Channel.HOST, "C2");

        JsonNode snapshot = ProjectSnapshot.of(record);

        assertTrue(stops(releaseRow(snapshot, "28c", "C1")));
        assertFalse(stops(releaseRow(snapshot, "28c", "C2")));
    }

    @Test
    @DisplayName("with no marked stage anywhere every release row says the run does not stop at it")
    void noMarkNoStop() {
        ProjectRecord record = ProjectRecord.inMemory();
        ProjectRecord.Sprint sprint = record.addSprint("28d");
        sprint.addStage("D1", "", "D1", "from the plan", "", true, "the person sees the page");
        sprint.addStage("D2", "D1", "D2", "from the plan", "", true, "the person sees the page");

        JsonNode snapshot = ProjectSnapshot.of(record);

        assertFalse(stops(releaseRow(snapshot, "28d", "D1")));
        assertFalse(stops(releaseRow(snapshot, "28d", "D2")));
    }

    @Test
    @DisplayName("a marked stage in a closed sprint or in a found sprint does not count for the end of the range")
    void closedAndFoundMarksDoNotCount() throws IOException {
        ProjectRecord record = ProjectRecord.inMemory();
        ProjectRecord.Sprint open = record.addSprint("28e");
        open.addStage("E1", "", "E1", "from the plan", "", true, "the person sees the page");
        open.mark(Channel.HOST, "E1");
        ProjectRecord.Sprint closed = record.addSprint("28f");
        closed.addStage("F1", "", "F1", "from the plan", "", true, "the person sees the page");
        closed.mark(Channel.HOST, "F1");
        record.closeSprint(Channel.HOST, "28f");
        Path plan = Files.writeString(folder.resolve("sprint-28g-plan.md"), "# Sprint 28g\n");
        found(record, "28g", plan, new FoundStage("G1", "", "G1", "found", "", true, "the person sees the page", List.of()));
        sprintNamed(record, "28g").mark(Channel.HOST, "G1");

        JsonNode snapshot = ProjectSnapshot.of(record);

        assertTrue(stops(releaseRow(snapshot, "28e", "E1")));
        assertFalse(stops(releaseRow(snapshot, "28f", "F1")));
    }

    @Test
    @DisplayName("a release row copied into waitingForYou carries the same runStopsHere as its release row")
    void waitingCopyAgreesWithTheReleaseRow() {
        PlanLedger ledger = new PlanLedger();
        ProjectRecord record = new ProjectRecord(ledger, ledger.getPlanRecordFile(), Clock.systemUTC());
        ProjectRecord.Sprint sprint = record.addSprint("28h");
        sprint.addStage("H1", "", "H1", "from the plan", "", true, "the person sees the page");
        sprint.addStage("H2", "H1", "H2", "from the plan", "", true, "the person sees the page");
        record.attach(closedPlan(record, "work h1"), "28h", "H1");
        record.attach(closedPlan(record, "work h2"), "28h", "H2");
        sprint.chooseRelease(Channel.HOST, "H1", true);
        sprint.chooseRelease(Channel.HOST, "H2", true);
        sprint.mark(Channel.HOST, "H2");

        JsonNode snapshot = ProjectSnapshot.of(record);

        // The release copies are collected first, then each is compared with its release row, so no assertion sits inside an if.
        List<JsonNode> copies = new ArrayList<>();
        for (JsonNode waiting : snapshot.path("waitingForYou")) {
            if ("release".equals(waiting.path("kind").asText())) {
                copies.add(waiting);
            }
        }
        assertTrue(!copies.isEmpty(), "no release row was copied into waitingForYou");
        for (JsonNode waiting : copies) {
            JsonNode row = releaseRow(snapshot, waiting.path("sprint").asText(), waiting.path("stage").asText());
            assertEquals(stops(row), stops(waiting));
        }
        assertEquals(2, copies.size());
        assertTrue(stops(releaseRow(snapshot, "28h", "H1")));
        assertFalse(stops(releaseRow(snapshot, "28h", "H2")));
    }

    @Test
    @DisplayName("marked-three: stages 1, 3 and 4 marked, a release only on stage 3: the stop is on stage 3's release row and no stage row says run ends here")
    void markedThreeStopsOnTheFirstMarkedRelease() {
        ProjectRecord record = ProjectRecord.inMemory();
        ProjectRecord.Sprint sprint = record.addSprint("28m");
        sprint.addStage("S1", "", "S1", "from the plan", "", false, "");
        sprint.addStage("S2", "S1", "S2", "from the plan", "", false, "");
        sprint.addStage("S3", "S2", "S3", "from the plan", "", true, "the person sees the page");
        sprint.addStage("S4", "S3", "S4", "from the plan", "", false, "");
        sprint.addStage("S5", "S4", "S5", "from the plan", "", false, "");
        sprint.mark(Channel.HOST, "S1");
        sprint.mark(Channel.HOST, "S3");
        sprint.mark(Channel.HOST, "S4");

        JsonNode snapshot = ProjectSnapshot.of(record);

        assertTrue(stops(releaseRow(snapshot, "28m", "S3")));
        for (JsonNode row : allStageRows(snapshot)) {
            assertFalse(ends(row), "a stage row says run ends here though a release stops it: " + row);
        }
    }

    @Test
    @DisplayName("marked-two: stages 1 and 4 marked, a release only on stage 3: the stop is on stage 3's release row and no stage row says run ends here")
    void markedTwoStopsOnTheReleaseBetween() {
        ProjectRecord record = ProjectRecord.inMemory();
        ProjectRecord.Sprint sprint = record.addSprint("28n");
        sprint.addStage("N1", "", "N1", "from the plan", "", false, "");
        sprint.addStage("N2", "N1", "N2", "from the plan", "", false, "");
        sprint.addStage("N3", "N2", "N3", "from the plan", "", true, "the person sees the page");
        sprint.addStage("N4", "N3", "N4", "from the plan", "", false, "");
        sprint.mark(Channel.HOST, "N1");
        sprint.mark(Channel.HOST, "N4");

        JsonNode snapshot = ProjectSnapshot.of(record);

        assertTrue(stops(releaseRow(snapshot, "28n", "N3")));
        for (JsonNode row : allStageRows(snapshot)) {
            assertFalse(ends(row), "a stage row says run ends here though a release stops it: " + row);
        }
    }

    @Test
    @DisplayName("single-paused: one marked stage with a release at or after it has the stop on that release row; a release before the mark that no order lets past also stops the run, so no stage row says run ends here")
    void singlePausedStopsOrEnds() {
        ProjectRecord record = ProjectRecord.inMemory();
        ProjectRecord.Sprint sprint = record.addSprint("28o");
        sprint.addStage("O1", "", "O1", "from the plan", "", true, "the person sees the page");
        sprint.addStage("O2", "O1", "O2", "from the plan", "", false, "");
        sprint.mark(Channel.HOST, "O1");

        JsonNode snapshot = ProjectSnapshot.of(record);

        assertTrue(stops(releaseRow(snapshot, "28o", "O1")));
        for (JsonNode row : allStageRows(snapshot)) {
            assertFalse(ends(row), "a stage row says run ends here though a release stops it: " + row);
        }

        ProjectRecord paused = ProjectRecord.inMemory();
        ProjectRecord.Sprint other = paused.addSprint("28p");
        other.addStage("P1", "", "P1", "from the plan", "", true, "the person sees the page");
        other.addStage("P2", "P1", "P2", "from the plan", "", false, "");
        other.mark(Channel.HOST, "P2");

        JsonNode pausedSnapshot = ProjectSnapshot.of(paused);

        assertTrue(stops(releaseRow(pausedSnapshot, "28p", "P1")));
        for (JsonNode row : allStageRows(pausedSnapshot)) {
            assertFalse(ends(row), "a stage row says run ends here though a release stops it: " + row);
        }
    }

    @Test
    @DisplayName("marked stages 1 and 4 with no release row at all give runEndsHere true on the row of stage 4 only")
    void noReleaseEndsOnTheLastMark() {
        ProjectRecord record = ProjectRecord.inMemory();
        ProjectRecord.Sprint sprint = record.addSprint("28q");
        sprint.addStage("Q1", "", "Q1", "from the plan", "", false, "");
        sprint.addStage("Q2", "Q1", "Q2", "from the plan", "", false, "");
        sprint.addStage("Q3", "Q2", "Q3", "from the plan", "", false, "");
        sprint.addStage("Q4", "Q3", "Q4", "from the plan", "", false, "");
        sprint.mark(Channel.HOST, "Q1");
        sprint.mark(Channel.HOST, "Q4");

        JsonNode snapshot = ProjectSnapshot.of(record);

        assertEquals(0, snapshot.path("releases").size());
        assertTrue(ends(stageRow(snapshot, "28q", "Q4")));
        for (JsonNode row : allStageRows(snapshot)) {
            assertEquals("Q4".equals(row.path("id").asText()), ends(row), "runEndsHere is wrong on " + row);
        }
    }

    @Test
    @DisplayName("a mark in the first sprint and a release row only in the second sprint: the stop is the first release row of the second sprint")
    void stopIsTheFirstReleaseOfTheLaterSprint() {
        ProjectRecord record = ProjectRecord.inMemory();
        ProjectRecord.Sprint first = record.addSprint("28r");
        first.addStage("R1", "", "R1", "from the plan", "", false, "");
        first.mark(Channel.HOST, "R1");
        ProjectRecord.Sprint second = record.addSprint("28s");
        second.addStage("U1", "", "U1", "from the plan", "", true, "the person sees the page");
        second.addStage("U2", "U1", "U2", "from the plan", "", true, "the person sees the page");

        JsonNode snapshot = ProjectSnapshot.of(record);

        assertTrue(stops(releaseRow(snapshot, "28s", "U1")));
        assertFalse(stops(releaseRow(snapshot, "28s", "U2")));
        for (JsonNode row : allStageRows(snapshot)) {
            assertFalse(ends(row), "a stage row says run ends here though a release stops it: " + row);
        }
    }

    @Test
    @DisplayName("with no marked stage every runStopsHere and every runEndsHere is false")
    void noMarkMeansNoStopAndNoEnd() {
        ProjectRecord record = ProjectRecord.inMemory();
        ProjectRecord.Sprint sprint = record.addSprint("28t");
        sprint.addStage("T1", "", "T1", "from the plan", "", true, "the person sees the page");
        sprint.addStage("T2", "T1", "T2", "from the plan", "", false, "");

        JsonNode snapshot = ProjectSnapshot.of(record);

        assertFalse(stops(releaseRow(snapshot, "28t", "T1")));
        for (JsonNode row : allStageRows(snapshot)) {
            assertFalse(ends(row), "a stage row says run ends here with no stage marked: " + row);
        }
    }

    @Test
    @DisplayName("every stage row of the snapshot carries the key runEndsHere")
    void everyStageRowHasTheKey() {
        ProjectRecord record = ProjectRecord.inMemory();
        ProjectRecord.Sprint sprint = record.addSprint("28u");
        sprint.addStage("V1", "", "V1", "from the plan", "", true, "the person sees the page");
        sprint.addStage("V2", "V1", "V2", "from the plan", "", false, "");
        ProjectRecord.Sprint other = record.addSprint("28v");
        other.addStage("W1", "", "W1", "from the plan", "", false, "");

        JsonNode snapshot = ProjectSnapshot.of(record);

        assertFalse(allStageRows(snapshot).isEmpty());
        for (JsonNode row : allStageRows(snapshot)) {
            assertTrue(row.has("runEndsHere"), "a stage row has no runEndsHere: " + row);
        }
    }
}
