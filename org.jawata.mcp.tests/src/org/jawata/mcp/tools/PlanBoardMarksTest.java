package org.jawata.mcp.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.jawata.mcp.agent.Channel;
import org.jawata.mcp.learn.GatedStep;
import org.jawata.mcp.learn.PlanLedger;
import org.jawata.mcp.learn.PlannedStep;
import org.jawata.mcp.learn.ProjectRecord;
import org.jawata.mcp.learn.ProjectRecord.Sprint;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.mcp.step.GateOutcome;
import org.jawata.mcp.step.PlanId;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Sprint 28h item 9 (i) slice 3: the board draws what an entered sprint plan marks beside its chain: the title of each chain step, its checkpoint
 * mark, and the person's steps in the place they hold in the plan. A plan opened without marks is drawn exactly as before.
 */
class PlanBoardMarksTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private final PlanLedger ledger = new PlanLedger();

    private static JsonNode noArguments() {
        return JSON.createObjectNode();
    }

    private static PlannedStep checked(String title, String gate, boolean checkpoint) {
        return new PlannedStep(title, gate, noArguments(), null, checkpoint, false);
    }

    private static PlannedStep person(String title) {
        return new PlannedStep(title, null, null, null, false, true);
    }

    @Test
    @DisplayName("a sprint plan's row shows each step's title, the checkpoint mark and the person's step between the chain steps it falls between")
    void aSprintPlansRowShowsItsMarks() {
        PlanId id = ledger.openSprint("sprint", "", List.of(
            checked("A", "compile_workspace", false), checked("B", "get_diagnostics", true), person("P"), checked("C", "run_tests", false)));
        ledger.advanceIfGatePassed(id, new GateOutcome("compile_workspace", noArguments(), 0, true));

        String board = PlanBoardTool.render(ledger.view(), ledger::marks);

        assertEquals(true, board.contains("| " + id + " | open, no hire running | 1 of 3 | 0 A (compile_workspace): passed; "
            + "1 B [checkpoint] (get_diagnostics): not run; person: P: waits for the person; 2 C (run_tests): not run |"), board);
    }

    @Test
    @DisplayName("the board drawn into a real plan file by the tool carries the checkpoint mark and the person's step of an entered plan")
    void theToolDrawsTheMarksIntoThePlanFile() throws IOException {
        ledger.openSprint("sprint", "", List.of(checked("A", "compile_workspace", false), checked("B", "get_diagnostics", true), person("P")));
        Path file = Files.createTempDirectory("plan-board-marks").resolve("s-plan.md");
        Files.writeString(file, "# Plan\n\n" + PlanBoardTool.BEGIN + "\n" + PlanBoardTool.END + "\n");

        ToolResponse response = new PlanBoardTool(ledger).execute(JSON.createObjectNode().put("file", file.toString()));

        String text = Files.readString(file);
        assertEquals(true, response.isSuccess(), String.valueOf(response));
        assertEquals(true, text.contains("[checkpoint]"), text);
        assertEquals(true, text.contains("person: P: waits for the person"), text);
    }

    @Test
    @DisplayName("a person step in front of the first chain step is drawn before step 0")
    void aPersonStepFirstIsDrawnBeforeTheFirstChainStep() {
        ledger.openSprint("sprint", "", List.of(person("P"), checked("X", "run_tests", false)));

        String board = PlanBoardTool.render(ledger.view(), ledger::marks);

        assertEquals(true, board.contains("| 0 of 1 | person: P: waits for the person; 0 X (run_tests): not run |"), board);
    }

    @Test
    @DisplayName("a person step after the last chain step is drawn after it")
    void aPersonStepLastIsDrawnAfterTheLastChainStep() {
        ledger.openSprint("sprint", "", List.of(checked("X", "run_tests", false), person("P")));

        String board = PlanBoardTool.render(ledger.view(), ledger::marks);

        assertEquals(true, board.contains("| 0 of 1 | 0 X (run_tests): not run; person: P: waits for the person |"), board);
    }

    @Test
    @DisplayName("a closed plan with marks draws its unpassed chain steps as not reached, and the person's step still waits for the person")
    void aClosedPlanWithMarksDrawsItsStepsAsNotReached() {
        PlanId id = ledger.openSprint("sprint", "", List.of(checked("A", "compile_workspace", false), person("P"), checked("B", "run_tests", false)));
        ledger.close(id);

        String board = PlanBoardTool.render(ledger.view(), ledger::marks);

        assertEquals(true, board.contains("| " + id + " | closed | 0 of 2 | 0 A (compile_workspace): not reached; "
            + "person: P: waits for the person; 1 B (run_tests): not reached |"), board);
    }

    @Test
    @DisplayName("a plan opened from gated steps is drawn byte for byte as before, with the old render and with the new one given no marks")
    void aPlanWithoutMarksIsDrawnByteForByteAsBefore() {
        PlanId id = ledger.open(List.of(new GatedStep(0, "compile_workspace", noArguments()), new GatedStep(1, "run_tests", noArguments())));
        String drawn = "_Drawn by plan_board from the plan ledger; edit outside the markers._\n\n| plan | state | passed | steps |\n|---|---|---|---|\n| "
            + id + " | open, no hire running | 0 of 2 | 0 compile_workspace: not run; 1 run_tests: not run |\n";

        assertEquals(drawn, PlanBoardTool.render(ledger.view()));
        assertEquals(drawn, PlanBoardTool.render(ledger.view(), planId -> Optional.empty()));
    }

    // ---- 28i step 1.11: the stages of the project record, with their check bars and release rows ----

    @TempDir
    Path scratch;

    private ProjectRecord record() {
        return ProjectRecord.keptInFile(scratch.resolve("project-control.json"), null);
    }

    /** A plan of {@code steps} checked steps entered into the ledger of the record, with {@code passed} of them passed. */
    private static PlanId planOf(ProjectRecord record, String name, int steps, int passed) {
        List<PlannedStep> chain = new ArrayList<>();
        for (int step = 0; step < steps; step++) {
            chain.add(checked("step " + step, "compile_workspace", false));
        }
        PlanId plan = record.ledger().openSprint(name, "", chain);
        for (int step = 0; step < passed; step++) {
            record.ledger().advanceIfGatePassed(plan, new GateOutcome("compile_workspace", noArguments(), 0, true));
        }
        return plan;
    }

    /** What the tool, given the record, draws into a fresh plan file: the whole file text. */
    private String drawnFrom(ProjectRecord record) throws IOException {
        Path file = scratch.resolve("board-plan.md");
        Files.writeString(file, "# Plan\n\n" + PlanBoardTool.BEGIN + "\n" + PlanBoardTool.END + "\n");
        ToolResponse response = new PlanBoardTool(record.ledger(), record).execute(JSON.createObjectNode().put("file", file.toString()));
        assertEquals(true, response.isSuccess(), String.valueOf(response));
        return Files.readString(file);
    }

    @Test
    @DisplayName("a record with one sprint and two stages: the block lists both stages in order, each with its check bar as the snapshot gives it")
    void theBlockListsTheStagesInOrderWithTheirBars() throws IOException {
        ProjectRecord record = record();
        Sprint sprint = record.addSprint("28j");
        sprint.addStage("1", "", "First", "from the plan", "", false, "");
        sprint.addStage("2", "1", "Second", "from the plan", "", false, "");
        record.attach(planOf(record, "work one", 3, 1), "28j", "1");
        record.attach(planOf(record, "work two", 4, 0), "28j", "2");

        String text = drawnFrom(record);

        String first = "- 28j stage 1 First: checks 1 of 3\n";
        String second = "- 28j stage 2 Second: checks 0 of 4\n";
        assertEquals(true, text.contains(first), text);
        assertEquals(true, text.contains(second), text);
        assertEquals(true, text.indexOf(first) < text.indexOf(second), "the stages are not in stage order: " + text);
    }

    @Test
    @DisplayName("a stage added through the record after the first call appears in the block of the next call")
    void aStageAddedThroughTheRecordAppearsOnTheNextCall() throws IOException {
        ProjectRecord record = record();
        Sprint sprint = record.addSprint("28j");
        sprint.addStage("1", "", "First", "from the plan", "", false, "");
        assertEquals(false, drawnFrom(record).contains("Third"));

        sprint.addStage("3", "1", "Third", "from the plan", "", false, "");

        assertEquals(true, drawnFrom(record).contains("- 28j stage 3 Third: checks 0 of 0\n"));
    }

    @Test
    @DisplayName("a marked stage shows its mark and an unmarked one does not")
    void aMarkedStageShowsItsMark() throws IOException {
        ProjectRecord record = record();
        Sprint sprint = record.addSprint("28j");
        sprint.addStage("1", "", "First", "from the plan", "", false, "");
        sprint.addStage("2", "1", "Second", "from the plan", "", false, "");
        sprint.mark(Channel.HOST, "1");

        String text = drawnFrom(record);

        assertEquals(true, text.contains("- 28j stage 1 First: checks 0 of 0, marked\n"), text);
        assertEquals(true, text.contains("- 28j stage 2 Second: checks 0 of 0\n"), text);
    }

    @Test
    @DisplayName("a stage that gets a release shows its release row after it, waiting then ready then ordered, with its reason; a stage without a release shows none")
    void aStageThatGetsAReleaseShowsItsReleaseRow() throws IOException {
        ProjectRecord record = record();
        Sprint sprint = record.addSprint("28j");
        sprint.addStage("1", "", "First", "from the plan", "", true, "ships the fix");
        sprint.addStage("2", "1", "Second", "from the plan", "", false, "");
        PlanId work = planOf(record, "work one", 2, 1);
        record.attach(work, "28j", "1");

        String waiting = drawnFrom(record);
        assertEquals(true, waiting.contains("- 28j stage 1 First: checks 1 of 2\n  - release row: waiting; reason: ships the fix\n- 28j stage 2 Second"), waiting);
        assertEquals(1, waiting.split("release row", -1).length - 1, "the stage without a release got a row: " + waiting);

        record.ledger().advanceIfGatePassed(work, new GateOutcome("compile_workspace", noArguments(), 0, true));
        assertEquals(true, drawnFrom(record).contains("  - release row: ready; reason: ships the fix\n"));

        record.openReleaseOrder(Channel.HOST, "", org.jawata.mcp.learn.ReleaseOrder.How.TYPED_WORD, java.time.Instant.now());
        assertEquals(true, drawnFrom(record).contains("  - release row: ordered; reason: ships the fix\n"));
    }

    @Test
    @DisplayName("given no record the block is exactly the old block, with no stage line and no error")
    void withoutARecordTheBlockIsTheOldBlock() throws IOException {
        PlanId id = ledger.open(List.of(new GatedStep(0, "compile_workspace", noArguments())));
        Path file = scratch.resolve("none-plan.md");
        Files.writeString(file, "# Plan\n\n" + PlanBoardTool.BEGIN + "\n" + PlanBoardTool.END + "\n");

        ToolResponse response = new PlanBoardTool(ledger).execute(JSON.createObjectNode().put("file", file.toString()));

        assertEquals(true, response.isSuccess(), String.valueOf(response));
        assertEquals("# Plan\n\n" + PlanBoardTool.BEGIN + "\n" + PlanBoardTool.render(ledger.view(), ledger::marks) + PlanBoardTool.END + "\n", Files.readString(file));
        assertEquals(PlanBoardTool.render(ledger.view(), ledger::marks), PlanBoardTool.render(ledger.view(), ledger::marks, null));
        assertEquals(false, Files.readString(file).contains(" stage "));
        assertEquals(true, Files.readString(file).contains(id.toString()));
    }

    @Test
    @DisplayName("a stage whose plans are all passed shows its bar full, passed equal to entered, summed over its plans")
    void aStageWhosePlansAllPassedShowsItsBarFull() throws IOException {
        ProjectRecord record = record();
        Sprint sprint = record.addSprint("28j");
        sprint.addStage("1", "", "First", "from the plan", "", false, "");
        record.attach(planOf(record, "work one", 2, 2), "28j", "1");
        record.attach(planOf(record, "work two", 1, 1), "28j", "1");

        assertEquals(true, drawnFrom(record).contains("- 28j stage 1 First: checks 3 of 3\n"));
    }
}
