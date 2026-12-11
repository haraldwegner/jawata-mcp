package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.jawata.mcp.step.GateOutcome;
import org.jawata.mcp.step.PlanId;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/** Sprint 28h item 9 (i) slice 2 (M6): a sprint plan entered into a ledger that has a plan file, and the steps it has passed, survive a restart. */
class PlanLedgerSurvivesRestartTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @TempDir
    Path directory;

    private static JsonNode empty() {
        return JSON.createObjectNode();
    }

    private static PlannedStep checked(String title, String tool) {
        return new PlannedStep(title, tool, empty(), null, false, false);
    }

    private static PlannedStep person(String title) {
        return new PlannedStep(title, null, null, null, false, true);
    }

    @Test
    @DisplayName("an entered plan and the steps it has passed are the same in a second ledger built on the same file")
    void anEnteredPlanAndItsPassedStepsSurviveARestart() {
        Path file = directory.resolve("plans.json");
        PlanLedger first = new PlanLedger(file);
        PlanId id = first.openSprint("sprint", "", List.of(
            checked("A", "compile_workspace"), checked("B", "get_diagnostics"), person("P"), checked("C", "run_tests")));
        GateOutcome passed = new GateOutcome("compile_workspace", empty(), 0, true);
        first.advanceIfGatePassed(id, passed);

        PlanLedger second = new PlanLedger(file);

        assertEquals(first.view(), second.view());
        assertEquals(id, second.view().get(0).id());
        assertEquals(first.marks(id), second.marks(id));
        assertEquals(0, second.currentStep(id).getAsInt());
        assertEquals(List.of(passed), second.passedOutcomes(id));
        assertEquals(1, second.pending().size());
        assertEquals(0, second.pending().get(0).passedStep());
        assertEquals("get_diagnostics", second.pending().get(0).next().tool());
    }

    @Test
    @DisplayName("a closed entered plan is still closed in a second ledger, and nothing is pending")
    void aClosedPlanStaysClosedAfterARestart() {
        Path file = directory.resolve("plans.json");
        PlanLedger first = new PlanLedger(file);
        PlanId id = first.openSprint("sprint", "", List.of(checked("A", "compile_workspace")));
        first.close(id);

        PlanLedger second = new PlanLedger(file);

        assertEquals(1, second.view().size());
        assertEquals(true, second.view().get(0).closed());
        assertEquals(List.of(), second.pending());
    }

    @Test
    @DisplayName("a saved owner comes back after a restart, and the restored plan is pending for that session only")
    void aRestoredPlanKeepsItsOwnerAndIsPendingForThatSessionOnly() {
        Path file = directory.resolve("plans.json");
        PlanLedger first = new PlanLedger(file);
        PlanId id = first.openSprint("sprint", "", List.of(checked("A", "compile_workspace")));
        first.ownedBy(id, "session-1");

        PlanLedger second = new PlanLedger(file);

        assertEquals("session-1", second.ownerOf(id), "the owner recorded by ownedBy is not kept across a restart");
        assertEquals(List.of(), second.pendingWhere("another session"::equals), "a restored plan is pending for a session that is not its owner");
        assertEquals(1, second.pendingWhere("session-1"::equals).size(), "the restored plan is not pending for its owner");
        assertEquals(id, second.pendingWhere("session-1"::equals).get(0).id());
        assertEquals(true, second.standingOf("session-1").isPresent(), "the restored plan has no standing for its owner");
    }

    @Test
    @DisplayName("a plan file in the older format, with no owner and no sequence, loads with an empty owner and is pending for no session")
    void aPlanFileWithoutAnOwnerLoadsWithNoOwnerAndIsPendingForNoSession() throws IOException {
        Path file = directory.resolve("plans.json");
        Files.writeString(file, "{\"plans\":[{\"id\":\"plan-1\",\"name\":\"n\",\"closed\":false,\"steps\":[{\"title\":\"A\",\"tool\":\"compile_workspace\","
            + "\"arguments\":{},\"expect\":null,\"checkpoint\":false}],\"person\":[],\"passed\":[]}]}");

        PlanLedger ledger = new PlanLedger(file);

        assertEquals(1, ledger.planCount());
        assertEquals("", ledger.ownerOf(ledger.view().get(0).id()));
        assertEquals(List.of(), ledger.pendingWhere(any -> true), "a restored sprint plan with no recorded owner is pending for some session");
    }

    @Test
    @DisplayName("a plan opened in memory from gated steps and given no owner is still pending for any session")
    void aHirePlanWithNoOwnerIsStillListedAsPending() {
        PlanLedger ledger = new PlanLedger(directory.resolve("plans.json"));
        ledger.open(List.of(new GatedStep(0, "compile_workspace", empty())));

        assertEquals(1, ledger.pendingWhere(any -> true).size());
    }

    @Test
    @DisplayName("of two plans owned by one session the later entered is the one whose standing comes back after a restart")
    void ofTwoPlansOfOneOwnerTheLaterOneStandsAfterARestart() {
        Path file = directory.resolve("plans.json");
        PlanLedger first = new PlanLedger(file);
        first.ownedBy(first.openSprint("one", "", List.of(checked("A", "compile_workspace"))), "session-1");
        first.ownedBy(first.openSprint("two", "", List.of(checked("B", "run_tests"))), "session-1");

        PlanLedger second = new PlanLedger(file);

        var standing = second.standingWhere("session-1"::equals);
        assertEquals(true, standing.isPresent(), "there is no standing for the owner after a restart");
        assertEquals("B", standing.get().next().get().title(), "the standing is not that of the later plan (its next step is titled B)");
    }

    @Test
    @DisplayName("a plan entered after a restart outranks a restored one of the same owner")
    void aPlanEnteredAfterARestartOutranksARestoredOne() {
        Path file = directory.resolve("plans.json");
        PlanLedger first = new PlanLedger(file);
        first.ownedBy(first.openSprint("one", "", List.of(checked("A", "compile_workspace"))), "session-1");
        PlanLedger second = new PlanLedger(file);
        second.ownedBy(second.openSprint("two", "", List.of(checked("B", "run_tests"))), "session-1");

        PlanLedger third = new PlanLedger(file);

        var standing = third.standingWhere("session-1"::equals);
        assertEquals(true, standing.isPresent(), "there is no standing for the owner after two restarts");
        assertEquals("B", standing.get().next().get().title(), "the standing is not that of plan two (its next step is titled B)");
    }

    @Test
    @DisplayName("a closed plan keeps its owner after a restart")
    void aClosedPlanKeepsItsOwnerAfterARestart() {
        Path file = directory.resolve("plans.json");
        PlanLedger first = new PlanLedger(file);
        PlanId id = first.openSprint("sprint", "", List.of(checked("A", "compile_workspace")));
        first.ownedBy(id, "session-1");
        first.close(id);

        PlanLedger second = new PlanLedger(file);

        assertEquals("session-1", second.ownerOf(id), "a closed plan's owner is not kept across a restart");
    }

    @Test
    @DisplayName("a stored owner that is JSON null loads as an empty owner and not as the text null")
    void aStoredNullOwnerLoadsAsAnEmptyOwner() throws IOException {
        Path file = directory.resolve("plans.json");
        Files.writeString(file, "{\"plans\":[{\"id\":\"plan-1\",\"name\":\"n\",\"closed\":false,\"owner\":null,\"sequence\":3,\"steps\":[{\"title\":\"A\","
            + "\"tool\":\"compile_workspace\",\"arguments\":{},\"expect\":null,\"checkpoint\":false}],\"person\":[],\"passed\":[]}]}");

        PlanLedger ledger = new PlanLedger(file);

        assertEquals(1, ledger.planCount());
        assertEquals("", ledger.ownerOf(ledger.view().get(0).id()), "a null owner in the plan file is not read as an empty owner");
    }

    @Test
    @DisplayName("a plan entered on a ledger restored from a file with one plan lacking a sequence and one with sequence 7 outranks both")
    void aPlanEnteredAfterAMixedFileOutranksBothRestoredPlans() throws IOException {
        Path file = directory.resolve("plans.json");
        String step = "\"steps\":[{\"title\":\"%s\",\"tool\":\"compile_workspace\",\"arguments\":{},\"expect\":null,\"checkpoint\":false}],\"person\":[],\"passed\":[]}";
        Files.writeString(file, "{\"plans\":["
            + "{\"id\":\"plan-1\",\"name\":\"older\",\"closed\":false,\"owner\":\"session-1\"," + step.formatted("OLD") + ","
            + "{\"id\":\"plan-2\",\"name\":\"seven\",\"closed\":false,\"owner\":\"session-1\",\"sequence\":7," + step.formatted("SEVEN") + "]}");
        PlanLedger ledger = new PlanLedger(file);
        ledger.ownedBy(ledger.openSprint("new", "", List.of(checked("NEW", "compile_workspace"))), "session-1");

        var standing = ledger.standingWhere("session-1"::equals);

        assertEquals(true, standing.isPresent(), "there is no standing for the owner");
        assertEquals("NEW", standing.get().next().get().title(), "a plan entered after the restore does not outrank the restored ones (its next step is titled NEW)");
    }

    @Test
    @DisplayName("a plan file that is not JSON is kept as .corrupt, the plan file is gone and the ledger starts empty")
    void aPlanFileThatIsNotJsonIsKeptAsCorrupt() throws IOException {
        Path file = directory.resolve("plans.json");
        Files.writeString(file, "this is not json");

        PlanLedger ledger = new PlanLedger(file);

        assertEquals(0, ledger.planCount());
        assertEquals("this is not json", Files.readString(directory.resolve("plans.json.corrupt")));
        assertEquals(false, Files.exists(file));
    }

    @Test
    @DisplayName("a ledger that set a corrupt file aside still works: a plan entered on it is written and a further ledger holds it")
    void aLedgerThatSetACorruptFileAsideKeepsWorking() throws IOException {
        Path file = directory.resolve("plans.json");
        Files.writeString(file, "this is not json");
        PlanLedger first = new PlanLedger(file);
        PlanId id = first.openSprint("sprint", "", List.of(checked("A", "compile_workspace")));

        PlanLedger second = new PlanLedger(file);

        assertEquals(1, second.planCount());
        assertEquals(id, second.view().get(0).id());
    }

    @Test
    @DisplayName("a plan file whose stored passed step is for another tool than its step is kept whole as .corrupt and the ledger starts empty")
    void aPlanFileThatDoesNotReplayIsKeptAsCorrupt() throws IOException {
        Path file = directory.resolve("plans.json");
        String text = "{\"plans\":[{\"id\":\"plan-1\",\"name\":\"n\",\"closed\":false,\"steps\":[{\"title\":\"A\",\"tool\":\"compile_workspace\","
            + "\"arguments\":{},\"expect\":null,\"checkpoint\":false}],\"person\":[],\"passed\":[{\"tool\":\"run_tests\",\"arguments\":{},"
            + "\"errorCount\":0,\"succeeded\":true}]}]}";
        Files.writeString(file, text);

        PlanLedger ledger = new PlanLedger(file);

        assertEquals(0, ledger.planCount());
        assertEquals(text, Files.readString(directory.resolve("plans.json.corrupt")));
    }

    @Test
    @DisplayName("a plan file that is missing is not corrupt: the ledger is empty and no .corrupt file appears")
    void aMissingPlanFileIsNotCorrupt() {
        Path file = directory.resolve("plans.json");

        PlanLedger ledger = new PlanLedger(file);

        assertEquals(0, ledger.planCount());
        assertEquals(false, Files.exists(directory.resolve("plans.json.corrupt")));
    }

    @Test
    @DisplayName("when the second of two stored plans does not restore, the first is discarded with it and the ledger starts empty")
    void aPlanThatDoesNotRestoreTakesTheEarlierOneWithIt() throws IOException {
        Path file = directory.resolve("plans.json");
        PlanLedger first = new PlanLedger(file);
        first.openSprint("one", "", List.of(checked("A", "compile_workspace")));
        PlanId second = first.openSprint("two", "", List.of(checked("B", "run_tests")));
        first.advanceIfGatePassed(second, new GateOutcome("run_tests", empty(), 0, true));
        String stored = Files.readString(file);
        String tool = "\"tool\" : \"run_tests\"";
        int passedTool = stored.lastIndexOf(tool);
        Files.writeString(file, stored.substring(0, passedTool) + "\"tool\" : \"get_diagnostics\"" + stored.substring(passedTool + tool.length()));

        PlanLedger third = new PlanLedger(file);

        assertEquals(0, third.planCount());
    }

    @Test
    @DisplayName("a plan opened from gated steps is not written to the plan file: only the entered sprint plan comes back")
    void aPlanOpenedFromGatedStepsIsNotPersisted() {
        Path file = directory.resolve("plans.json");
        PlanLedger first = new PlanLedger(file);
        first.open(List.of(new GatedStep(0, "compile_workspace", empty())));
        PlanId sprint = first.openSprint("sprint", "", List.of(checked("A", "run_tests")));

        PlanLedger second = new PlanLedger(file);

        assertEquals(1, second.planCount());
        assertEquals(sprint, second.view().get(0).id());
    }

    @Test
    @DisplayName("a plan entered after a restart is kept together with the earlier one")
    void aPlanEnteredAfterARestartIsKeptWithTheEarlierOne() {
        Path file = directory.resolve("plans.json");
        PlanId one = new PlanLedger(file).openSprint("one", "", List.of(checked("A", "compile_workspace")));
        PlanId two = new PlanLedger(file).openSprint("two", "", List.of(checked("B", "run_tests")));

        PlanLedger third = new PlanLedger(file);

        assertEquals(2, third.planCount());
        assertEquals(true, third.marks(one).isPresent());
        assertEquals(true, third.marks(two).isPresent());
    }

    @Test
    @DisplayName("after a write the folder holds only the plan file: the temporary file has been moved away")
    void noTemporaryFileIsLeftBesideThePlanFile() throws IOException {
        Path file = directory.resolve("plans.json");
        PlanLedger ledger = new PlanLedger(file);
        PlanId id = ledger.openSprint("sprint", "", List.of(checked("A", "compile_workspace")));
        ledger.advanceIfGatePassed(id, new GateOutcome("compile_workspace", empty(), 0, true));

        try (var files = Files.list(directory)) {
            assertEquals(List.of(file), files.toList());
        }
    }
}
