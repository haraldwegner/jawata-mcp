package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.OptionalInt;

import org.jawata.mcp.step.GateOutcome;
import org.jawata.mcp.step.PlanId;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Sprint 28i step 1.2, instruction 3: the plan file's own save and restore. {@link PlanRecordFile} writes the entered plans of a ledger and
 * reads them back, and a file the code wrote before the two methods moved out of {@link PlanLedger} is restored to the same plans and is
 * written again byte for byte.
 */
class PlanRecordFileTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    /** The id the fixture below carries; the file was written by PlanLedger before save and restore moved into PlanRecordFile. */
    private static final String FIXTURE_ID = "plan-20b1a5af-0b62-4727-b310-908c753e65eb";

    /**
     * The plan file the unchanged code wrote at the start of step 1.2 for: a sprint plan "fixture plan" with steps A (compile_workspace with
     * scope both, a checkpoint), the person's step P after it and B (run_tests), owned by owner-1, with step A passed and one return counted.
     */
    private static final String FIXTURE = """
        {
          "plans" : [ {
            "id" : "plan-20b1a5af-0b62-4727-b310-908c753e65eb",
            "name" : "fixture plan",
            "closed" : false,
            "owner" : "owner-1",
            "sequence" : 1,
            "returns" : 1,
            "returnsAtStep" : 0,
            "steps" : [ {
              "title" : "A",
              "tool" : "compile_workspace",
              "arguments" : {
                "scope" : "both"
              },
              "expect" : null,
              "checkpoint" : true
            }, {
              "title" : "B",
              "tool" : "run_tests",
              "arguments" : { },
              "expect" : null,
              "checkpoint" : false
            } ],
            "person" : [ {
              "title" : "P",
              "after" : 1
            } ],
            "passed" : [ {
              "tool" : "compile_workspace",
              "arguments" : {
                "scope" : "both"
              },
              "errorCount" : 0,
              "succeeded" : true
            } ]
          } ]
        }""";

    @TempDir
    Path directory;

    @Test
    @DisplayName("PlanRecordFile saves the plans of a ledger and restores the same plans from the file into another ledger")
    void savesThePlansOfALedgerAndRestoresTheSamePlans() {
        PlanLedger source = new PlanLedger();
        PlanId one = source.openSprint("one", "", List.of(
            new PlannedStep("A", "compile_workspace", JSON.createObjectNode(), null, true, false),
            new PlannedStep("P", null, null, null, false, true),
            new PlannedStep("B", "run_tests", JSON.createObjectNode(), null, false, false)));
        source.ownedBy(one, "session-1");
        source.advanceIfGatePassed(one, new GateOutcome("compile_workspace", JSON.createObjectNode(), 0, true));
        PlanId two = source.openSprint("two", "", List.of(new PlannedStep("C", "get_diagnostics", JSON.createObjectNode(), null, false, false)));
        source.close(two);
        source.open(List.of(new GatedStep(0, "compile_workspace", JSON.createObjectNode())));
        PlanRecordFile file = new PlanRecordFile();
        file.setPlanFile(directory.resolve("nested").resolve("plans.json"));

        file.save(source);
        PlanLedger restored = new PlanLedger();
        file.restore(restored);

        assertTrue(Files.isRegularFile(file.getPlanFile()), "save wrote no file");
        assertEquals(2, restored.planCount(), "only the entered sprint plans are stored; the hire's plan opened without marks is not");
        assertEquals(source.view().subList(0, 2), restored.view());
        assertEquals(source.marks(one), restored.marks(one));
        assertEquals(source.marks(two), restored.marks(two));
        assertEquals(OptionalInt.of(0), restored.currentStep(one));
        assertEquals("session-1", restored.ownerOf(one));
        assertEquals(source.passedOutcomes(one), restored.passedOutcomes(one));
        assertEquals(true, restored.view().stream().filter(plan -> plan.id().equals(two)).findFirst().orElseThrow().closed());
    }

    @Test
    @DisplayName("a ledger with no plan file, and a plan file that does not exist, save and restore nothing and write nothing")
    void withoutAFileNothingIsSavedAndNothingIsRestored() throws IOException {
        PlanLedger ledger = new PlanLedger();
        ledger.openSprint("one", "", List.of(new PlannedStep("A", "compile_workspace", JSON.createObjectNode(), null, false, false)));
        PlanRecordFile none = new PlanRecordFile();
        none.save(ledger);
        PlanRecordFile missing = new PlanRecordFile();
        missing.setPlanFile(directory.resolve("absent.json"));
        PlanLedger target = new PlanLedger();

        missing.restore(target);

        assertEquals(0, target.planCount());
        assertEquals(false, Files.exists(directory.resolve("absent.json")));
        try (var listing = Files.list(directory)) {
            assertEquals(0, listing.count(), "a save without a file wrote something");
        }
    }

    @Test
    @DisplayName("a plan file written by the code before save and restore moved restores to the same plans")
    void aFileWrittenBeforeTheMoveRestoresToTheSamePlans() throws IOException {
        Path file = directory.resolve("plans.json");
        Files.writeString(file, FIXTURE);

        PlanLedger restored = new PlanLedger(file);

        PlanId id = new PlanId(FIXTURE_ID);
        assertEquals(1, restored.planCount());
        assertEquals(List.of(id), restored.view().stream().map(PlanLedger.PlanView::id).toList());
        assertEquals(OptionalInt.of(0), restored.currentStep(id));
        assertEquals("owner-1", restored.ownerOf(id));
        PlanMarks marks = restored.marks(id).orElseThrow();
        assertEquals("fixture plan", marks.name());
        assertEquals(List.of("A", "B"), marks.titles());
        assertEquals(List.of(0), marks.checkpoints());
        assertEquals(1, marks.reserved().size());
        assertEquals("P", marks.reserved().get(0).title());
        assertEquals(1, marks.reserved().get(0).after());
        assertEquals(List.of(new GateOutcome("compile_workspace", JSON.createObjectNode().put("scope", "both"), 0, true)), restored.passedOutcomes(id));
        assertEquals("run_tests", restored.nextStep(id).orElseThrow().tool());
        assertEquals(1, restored.standingOf("owner-1").orElseThrow().returns(), "the stored return count was not restored");
    }

    @Test
    @DisplayName("the same plans built the same way are written to the same bytes the unchanged code wrote")
    void theSamePlansAreWrittenToTheSameBytes() throws IOException {
        Path file = directory.resolve("plans.json");
        PlanLedger ledger = new PlanLedger(file);
        PlanId id = ledger.openSprint("fixture plan", "", List.of(
            new PlannedStep("A", "compile_workspace", JSON.createObjectNode().put("scope", "both"), null, true, false),
            new PlannedStep("P", null, null, null, false, true),
            new PlannedStep("B", "run_tests", JSON.createObjectNode(), null, false, false)));
        ledger.ownedBy(id, "owner-1");
        ledger.advanceIfGatePassed(id, new GateOutcome("compile_workspace", JSON.createObjectNode().put("scope", "both"), 0, true));
        ledger.noteReturn("owner-1");

        String written = Files.readString(file).replace("\r\n", "\n").replace(id.value(), FIXTURE_ID);

        assertEquals(FIXTURE, written);
    }
}
