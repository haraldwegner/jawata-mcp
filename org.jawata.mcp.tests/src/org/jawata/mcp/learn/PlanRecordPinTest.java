package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;

import org.jawata.mcp.agent.AttemptLedger;
import org.jawata.mcp.agent.Channel;
import org.jawata.mcp.agent.PrincipalSession;
import org.jawata.mcp.agent.ToolStepLedger;
import org.jawata.mcp.agent.TurnBoundary;
import org.jawata.mcp.engine.ToolCalls;
import org.jawata.mcp.models.CallerIdentity;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.mcp.step.GateOutcome;
import org.jawata.mcp.step.PlanId;
import org.jawata.mcp.tools.PlanBoardTool;
import org.jawata.mcp.tools.PlanStepsTool;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Sprint 28i step 1.2, instruction 1: pins what the plan record does TODAY, before its file moves into its own class and before the
 * eviction rule changes for sprint plans: what a second ledger restores from the plan file, what past sixteen ended plans drops, whether
 * the turn boundary sends main back to an ended pm's plan, and the exact text the plan board draws.
 */
class PlanRecordPinTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static final String OWNER = "plan-record-pin-owner";

    @TempDir
    Path directory;

    private static JsonNode empty() {
        return JSON.createObjectNode();
    }

    private static PlannedStep checked(String title, String tool, boolean checkpoint) {
        return new PlannedStep(title, tool, empty(), null, checkpoint, false);
    }

    private static PlannedStep person(String title) {
        return new PlannedStep(title, null, null, null, false, true);
    }

    @Test
    @DisplayName("a plan opened with PlanLedger(Path) and one step passed is restored by a second ledger on the same file with the same steps, progress and owner")
    void aPlanWithAPassedStepIsRestoredWithItsStepsProgressAndOwner() {
        Path file = directory.resolve("plans.json");
        PlanLedger first = new PlanLedger(file);
        PlanId id = first.openSprint("pinned", "", List.of(checked("A", "compile_workspace", false), checked("B", "run_tests", false)));
        first.ownedBy(id, "owner-1");
        first.advanceIfGatePassed(id, new GateOutcome("compile_workspace", empty(), 0, true));

        PlanLedger second = new PlanLedger(file);

        assertEquals(first.steps(id), second.steps(id), "the steps were not restored");
        assertEquals(2, second.steps(id).size());
        assertEquals(OptionalInt.of(0), second.currentStep(id), "the progress was not restored");
        assertEquals("owner-1", second.ownerOf(id), "the owner was not restored");
    }

    @Test
    @DisplayName("today a plan a hire opens past sixteen ended plans drops the oldest ended one")
    void aSeventeenthPlanDropsTheOldestEndedHirePlan() {
        PlanLedger ledger = new PlanLedger();
        List<PlanId> ended = new ArrayList<>();
        for (int i = 0; i < 16; i++) {
            PlanId id = ledger.open(List.of(new GatedStep(0, "compile_workspace", empty())));
            ledger.close(id);
            ended.add(id);
        }
        assertEquals(16, ledger.planCount(), "CONTROL: sixteen plans are held before the seventeenth");

        PlanId seventeenth = ledger.open(List.of(new GatedStep(0, "compile_workspace", empty())));

        assertEquals(16, ledger.planCount());
        assertEquals(OptionalInt.empty(), ledger.currentStep(ended.get(0)), "the oldest ended plan was not dropped");
        assertTrue(ledger.currentStep(ended.get(1)).isPresent(), "the second oldest ended plan was dropped too");
        assertTrue(ledger.currentStep(seventeenth).isPresent(), "the plan just opened is not held");
    }

    @Test
    @DisplayName("a sprint plan opened with openSprint is restored by a second ledger on the same file with its marks and its plan id")
    void aSprintPlanIsRestoredWithItsMarksAndItsId() {
        Path file = directory.resolve("plans.json");
        PlanLedger first = new PlanLedger(file);
        PlanId id = first.openSprint("marked", "", List.of(
            checked("A", "compile_workspace", false), checked("B", "get_diagnostics", true), person("P"), checked("C", "run_tests", false)));

        PlanLedger second = new PlanLedger(file);

        assertEquals(List.of(id), second.view().stream().map(PlanLedger.PlanView::id).toList(), "the plan id was not restored");
        PlanMarks marks = second.marks(id).orElseThrow();
        assertEquals(first.marks(id).orElseThrow(), marks, "the marks were not restored");
        assertEquals("marked", marks.name());
        assertEquals(List.of("A", "B", "C"), marks.titles());
        assertEquals(List.of(1), marks.checkpoints());
        assertEquals(1, marks.reserved().size());
        assertEquals("P", marks.reserved().get(0).title());
    }

    /** The engine's tool surface as the agent sees it, with only the tool that reads the plan ledger. */
    private static ToolCalls toolsOver(PlanLedger ledger) {
        PlanStepsTool steps = new PlanStepsTool(ledger);
        return new ToolCalls() {
            @Override public ToolResponse callTool(String name, JsonNode arguments, CallerIdentity caller) {
                return "plan_steps".equals(name) ? caller.speaking(() -> steps.execute(arguments)) : ToolResponse.error("NO_SUCH_TOOL", name, "none");
            }
            @Override public List<Map<String, Object>> getToolDefinitions() {
                return List.of();
            }
        };
    }

    private static int resumptionsWithoutMove() throws ReflectiveOperationException {
        Field limit = TurnBoundary.class.getDeclaredField("RESUMPTIONS_WITHOUT_MOVE");
        limit.setAccessible(true);
        return limit.getInt(null);
    }

    @Test
    @DisplayName("the turn boundary sends main back to the plan of an ended pm (no hire running, no step passed) RESUMPTIONS_WITHOUT_MOVE times, then reports it")
    void theTurnBoundaryResumesAnEndedPmsPlanUpToTheConstantThenReports(@TempDir Path scratch) throws ReflectiveOperationException {
        PlanLedger ledger = new PlanLedger();
        PlanId id = ledger.openSprint("pm plan", "", List.of(checked("First", "compile_workspace", false), checked("Second", "run_tests", false)));
        ledger.ownedBy(id, OWNER);
        TurnBoundary boundary = new TurnBoundary(new ToolStepLedger(toolsOver(ledger), java.util.Optional.of(OWNER)), new AttemptLedger(), session -> false,
            session -> java.util.Optional.empty(),
            org.jawata.mcp.agent.ResumableRunFixture.supplying(org.jawata.mcp.agent.ResumableRunFixture.markedStageWithWork(scratch)));
        PrincipalSession main = org.jawata.mcp.agent.ResumableRunFixture.startRun(new PrincipalSession("s1", "/w", false));
        int limit = resumptionsWithoutMove();

        List<TurnBoundary.Kind> kinds = new ArrayList<>();
        for (int i = 0; i < limit + 2; i++) {
            kinds.add(boundary.atTurnEnd(main).kind());
        }

        List<TurnBoundary.Kind> expected = new ArrayList<>();
        for (int i = 0; i < limit; i++) {
            expected.add(TurnBoundary.Kind.RESUME);
        }
        expected.add(TurnBoundary.Kind.REPORT);
        expected.add(TurnBoundary.Kind.REPORT);
        assertEquals(expected, kinds, "main was not sent back exactly RESUMPTIONS_WITHOUT_MOVE (" + limit + ") times");
    }

    @Test
    @DisplayName("plan_board draws, for one open plan with two steps and one passed gate, exactly the block it drew before")
    void thePlanBoardBlockOfOneOpenPlanIsPinnedAsText() throws IOException {
        PlanLedger ledger = new PlanLedger();
        PlanId id = ledger.open(List.of(new GatedStep(0, "compile_workspace", empty()), new GatedStep(1, "run_tests", empty())));
        ledger.advanceIfGatePassed(id, new GateOutcome("compile_workspace", empty(), 0, true));
        Path file = directory.resolve("pin-plan.md");
        Files.writeString(file, "# Plan\n\n<!-- board:begin -->\n<!-- board:end -->\n");

        ToolResponse response = new PlanBoardTool(ledger).execute(JSON.createObjectNode().put("file", file.toString()));

        assertTrue(response.isSuccess(), String.valueOf(response));
        String text = Files.readString(file);
        String block = text.substring(text.indexOf("<!-- board:begin -->"), text.indexOf("<!-- board:end -->") + "<!-- board:end -->".length());
        assertEquals("<!-- board:begin -->\n"
            + "_Drawn by plan_board from the plan ledger; edit outside the markers._\n\n"
            + "| plan | state | passed | steps |\n"
            + "|---|---|---|---|\n"
            + "| " + id + " | open, no hire running | 1 of 2 | 0 compile_workspace: passed; 1 run_tests: not run |\n"
            + "<!-- board:end -->", block);
    }
}
