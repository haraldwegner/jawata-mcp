package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.jawata.mcp.access.CallPlaces;
import org.jawata.mcp.agent.Channel;
import org.jawata.mcp.learn.Audit.Gate;
import org.jawata.mcp.learn.Audit.Verdict;
import org.jawata.mcp.learn.ProjectRecord.DocumentStep;
import org.jawata.mcp.learn.ProjectRecord.DocumentStepState;
import org.jawata.mcp.learn.ProjectRecord.Documents;
import org.jawata.mcp.learn.ProjectRecord.Sprint;
import org.jawata.mcp.learn.ProjectSnapshot.RunBlock;
import org.jawata.mcp.step.GateOutcome;
import org.jawata.mcp.step.PlanId;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 28i R1.1 E10.3: the snapshot's {@code marks}: one row {@code {path, mark, meaning, propagate}} for each path of a sprint's folder and documents,
 * computed in the engine only; the sentences, the order of precedence, the paused run as a break and the one form of every path.
 */
class ProjectSnapshotMarksTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String BASELINE = "b".repeat(64);
    private static final RunBlock RUNNING = new RunBlock("chat-1", false, "team");
    private static final RunBlock PAUSED = new RunBlock("chat-1", true, "team");
    private static final RunBlock PAUSED_NO_CHAT = new RunBlock(null, true, "team");
    private static final RunBlock NO_CHAT = new RunBlock(null, false, "team");

    @TempDir
    Path folder;

    private final ProjectRecord record = ProjectRecord.inMemory();

    private Path scratchFile(String sprint, String name) throws IOException {
        Path file = Files.createDirectories(folder.resolve(sprint)).resolve(name + ".md");
        Files.writeString(file, "the " + name + " of " + sprint);
        return file;
    }

    private static void step(Sprint sprint, DocumentStep step, Path file, DocumentStepState state) {
        sprint.setDocumentStep(step, file.toString(), state);
    }

    /** A marked stage S1 with one plan hanging under it that has not passed: the stage is not closed and work is being built. */
    private void openStage(Sprint sprint) {
        openStage(sprint, true);
    }

    /** A stage S1 with one plan hanging under it that has not passed, marked or not: only a marked stage is worked by the run. */
    private void openStage(Sprint sprint, boolean marked) {
        sprint.addStage("S1", "", "first", "from the plan", "", false, "");
        if (marked) {
            assertTrue(sprint.mark(Channel.HOST, "S1"), "the stage is marked");
        }
        PlanId plan = record.ledger().openSprint("work of " + sprint.name(), "", List.of(planned()));
        record.attach(plan, sprint.name(), "S1");
    }

    /** A stage S1 whose plan has passed and that gets a release that nobody ordered: it is ready for release. */
    private void readyStage(Sprint sprint) {
        sprint.addStage("S1", "", "first", "from the plan", "", true, "");
        PlanId plan = record.ledger().openSprint("work of " + sprint.name(), "", List.of(planned()));
        record.ledger().advanceIfGatePassed(plan, new GateOutcome("compile_workspace", MAPPER.createObjectNode(), 0, true));
        record.attach(plan, sprint.name(), "S1");
        assertTrue(record.stageClosed(sprint.name(), "S1"), "the stage is closed");
    }

    private static PlannedStep planned() {
        return new PlannedStep("step", "compile_workspace", MAPPER.createObjectNode(), null, false, false);
    }

    private static void refuse(Sprint sprint, Gate gate, Path file) {
        AuditFixtures.record(sprint, gate, "", Verdict.REFUSE, BASELINE, AuditFixtures.shaOf(file.toString()), new Audit.Hired("hire-7"));
    }

    private static String form(Path path) {
        return CallPlaces.comparable(path.toString());
    }

    /** The one row of that path, or null when there is none; more than one row for a path fails here. */
    private static JsonNode rowOf(JsonNode snapshot, Path path) {
        JsonNode found = null;
        for (JsonNode row : snapshot.path("marks")) {
            if (row.path("path").asText().equals(form(path))) {
                assertNull(found, "one row for " + path + " in " + snapshot.path("marks"));
                found = row;
            }
        }
        return found;
    }

    private static void assertMark(JsonNode snapshot, Path path, String mark, String meaning, boolean propagate) {
        JsonNode row = rowOf(snapshot, path);
        assertNotNull(row, "a row for " + path + " in " + snapshot.path("marks"));
        assertAll(
            () -> assertEquals(mark, row.path("mark").asText(), row.toString()),
            () -> assertEquals(meaning, row.path("meaning").asText(), row.toString()),
            () -> assertEquals(propagate, row.path("propagate").asBoolean(), row.toString()),
            () -> assertEquals(4, row.size(), row.toString()));
    }

    private JsonNode marksOf(RunBlock run) {
        return ProjectSnapshot.of(record, run);
    }

    @Test
    @DisplayName("(1) one recorded state with a row of each kind gives each mark with its sentence and propagate; the paused run gives the break")
    void eachKindOfMarkWithItsSentence() throws IOException {
        Sprint waits = record.addSprint("w");
        Path waitsSpec = scratchFile("w", "spec");
        step(waits, DocumentStep.SPEC, waitsSpec, DocumentStepState.IN_PROGRESS);
        AuditFixtures.signOffRawSpec(waits);

        Sprint refused = record.addSprint("r");
        Path refusedPlan = scratchFile("r", "plan");
        step(refused, DocumentStep.PLAN, refusedPlan, DocumentStepState.NOT_STARTED);
        refuse(refused, Gate.SPEC_PLAN, refusedPlan);

        Sprint running = record.addSprint("u");
        Path runningPlan = scratchFile("u", "plan");
        step(running, DocumentStep.PLAN, runningPlan, DocumentStepState.DONE);
        openStage(running);

        Sprint done = record.addSprint("d");
        Path doneSpec = scratchFile("d", "spec");
        step(done, DocumentStep.SPEC, doneSpec, DocumentStepState.DONE);

        JsonNode now = marksOf(RUNNING);
        JsonNode paused = marksOf(PAUSED);

        assertAll(
            () -> assertMark(now, waitsSpec, "WAITS", "waits for you: sign off the spec", true),
            () -> assertMark(now, refusedPlan, "REFUSED", "refused: the audit of the plan refused it", true),
            () -> assertMark(now, runningPlan, "RUNNING", "running: a stage of this sprint is being built", false),
            () -> assertMark(now, doneSpec, "DONE", "done: the spec is signed off or approved", false),
            () -> assertMark(paused, runningPlan, "BREAK", "break: the run of this sprint is paused", false),
            () -> assertMark(paused, waitsSpec, "WAITS", "waits for you: sign off the spec", true));
    }

    @Test
    @DisplayName("(1) a refused audit of the spec reads refused: the audit of the spec refused it")
    void aRefusedSpecAudit() throws IOException {
        Sprint sprint = record.addSprint("rs");
        Path spec = scratchFile("rs", "spec");
        step(sprint, DocumentStep.SPEC, spec, DocumentStepState.NOT_STARTED);
        refuse(sprint, Gate.RAW_SPEC, spec);

        assertMark(marksOf(NO_CHAT), spec, "REFUSED", "refused: the audit of the spec refused it", true);
    }

    @Test
    @DisplayName("(2) precedence: refused over waits, waits over running, running over done, break over done")
    void theOrderOfPrecedence() throws IOException {
        Sprint both = record.addSprint("pa");
        Path bothPlan = scratchFile("pa", "plan");
        step(both, DocumentStep.PLAN, bothPlan, DocumentStepState.IN_PROGRESS);
        refuse(both, Gate.SPEC_PLAN, bothPlan);

        Sprint waitsAndRuns = record.addSprint("pb");
        Path waitsPlan = scratchFile("pb", "plan");
        step(waitsAndRuns, DocumentStep.PLAN, waitsPlan, DocumentStepState.IN_PROGRESS);
        AuditFixtures.signOffSpecPlan(waitsAndRuns);
        openStage(waitsAndRuns);

        Sprint runsAndDone = record.addSprint("pc");
        Path donePlan = scratchFile("pc", "plan");
        step(runsAndDone, DocumentStep.PLAN, donePlan, DocumentStepState.DONE);
        openStage(runsAndDone);

        JsonNode now = marksOf(RUNNING);
        JsonNode paused = marksOf(PAUSED);

        assertAll(
            () -> assertMark(now, bothPlan, "REFUSED", "refused: the audit of the plan refused it", true),
            () -> assertMark(now, waitsPlan, "WAITS", "waits for you: approve the plan", true),
            () -> assertMark(now, donePlan, "RUNNING", "running: a stage of this sprint is being built", false),
            () -> assertMark(paused, waitsPlan, "WAITS", "waits for you: approve the plan", true),
            () -> assertMark(paused, donePlan, "BREAK", "break: the run of this sprint is paused", false));
    }

    @Test
    @DisplayName("(3) a break is the paused run: not paused shows running, paused shows the break, a paused run with no chat shows neither")
    void aBreakIsThePausedRun() throws IOException {
        Sprint sprint = record.addSprint("run");
        Path plan = scratchFile("run", "plan");
        step(sprint, DocumentStep.PLAN, plan, DocumentStepState.DONE);
        openStage(sprint);
        String done = "done: the plan is signed off or approved";

        assertAll(
            () -> assertMark(marksOf(RUNNING), plan, "RUNNING", "running: a stage of this sprint is being built", false),
            () -> assertMark(marksOf(PAUSED), plan, "BREAK", "break: the run of this sprint is paused", false),
            () -> assertMark(marksOf(PAUSED_NO_CHAT), plan, "DONE", done, false),
            () -> assertMark(marksOf(NO_CHAT), plan, "DONE", done, false));
    }

    @Test
    @DisplayName("(3) with a run in a chat, a sprint whose planned stage is marked shows running, a sprint whose planned stage is not marked does not")
    void onlyTheSprintWhoseMarkedStageIsBuiltShowsRunning() throws IOException {
        Sprint worked = record.addSprint("mk");
        Path workedPlan = scratchFile("mk", "plan");
        step(worked, DocumentStep.PLAN, workedPlan, DocumentStepState.DONE);
        openStage(worked, true);

        Sprint idle = record.addSprint("um");
        Path idlePlan = scratchFile("um", "plan");
        step(idle, DocumentStep.PLAN, idlePlan, DocumentStepState.DONE);
        openStage(idle, false);

        JsonNode now = marksOf(RUNNING);

        assertAll(
            () -> assertMark(now, workedPlan, "RUNNING", "running: a stage of this sprint is being built", false),
            () -> assertMark(now, idlePlan, "DONE", "done: the plan is signed off or approved", false));
    }

    @Test
    @DisplayName("(3) a stage that is closed is not being built: no running mark")
    void aClosedStageIsNotBeingBuilt() throws IOException {
        Sprint sprint = record.addSprint("cl");
        Path plan = scratchFile("cl", "plan");
        step(sprint, DocumentStep.PLAN, plan, DocumentStepState.DONE);
        readyStage(sprint);

        assertMark(marksOf(RUNNING), plan, "DONE", "done: the plan is signed off or approved", false);
    }

    @Test
    @DisplayName("(4) the sprint's folder has a row with the strongest mark of its documents and the sentence of the fact that gave it; propagate follows the mark")
    void theFolderCarriesTheStrongestMark() throws IOException {
        Sprint mixed = record.addSprint("fa");
        Path mixedSpec = scratchFile("fa", "spec");
        Path mixedPlan = scratchFile("fa", "plan");
        step(mixed, DocumentStep.SPEC, mixedSpec, DocumentStepState.DONE);
        step(mixed, DocumentStep.PLAN, mixedPlan, DocumentStepState.IN_PROGRESS);
        AuditFixtures.signOffSpecPlan(mixed);

        Sprint onlyDone = record.addSprint("fb");
        Path doneSpec = scratchFile("fb", "spec");
        step(onlyDone, DocumentStep.SPEC, doneSpec, DocumentStepState.DONE);

        Sprint release = record.addSprint("fc");
        Path releaseSpec = scratchFile("fc", "spec");
        step(release, DocumentStep.SPEC, releaseSpec, DocumentStepState.DONE);
        readyStage(release);

        Sprint apart = record.addSprint("fd");
        Path apartBrainstorm = scratchFile("fd/b", "brainstorm");
        Path apartSpec = scratchFile("fd/s", "spec");
        step(apart, DocumentStep.BRAINSTORM, apartBrainstorm, DocumentStepState.DONE);
        step(apart, DocumentStep.SPEC, apartSpec, DocumentStepState.IN_PROGRESS);
        AuditFixtures.signOffRawSpec(apart);

        Sprint refused = record.addSprint("fe");
        Path refusedPlan = scratchFile("fe", "plan");
        step(refused, DocumentStep.PLAN, refusedPlan, DocumentStepState.NOT_STARTED);
        refuse(refused, Gate.SPEC_PLAN, refusedPlan);

        JsonNode now = marksOf(NO_CHAT);

        assertAll(
            () -> assertMark(now, mixedSpec.getParent(), "WAITS", "waits for you: approve the plan", true),
            () -> assertMark(now, doneSpec.getParent(), "DONE", "done: the spec is signed off or approved", false),
            () -> assertMark(now, releaseSpec.getParent(), "WAITS", "waits for you: release stage S1", true),
            () -> assertMark(now, releaseSpec, "DONE", "done: the spec is signed off or approved", false),
            () -> assertMark(now, apartBrainstorm.getParent(), "WAITS", "waits for you: sign off the spec", true),
            () -> assertNull(rowOf(now, apartSpec.getParent()), "the folder is the one of the first document, not the one of the spec"),
            () -> assertMark(now, refusedPlan.getParent(), "REFUSED", "refused: the audit of the plan refused it", true));
    }

    @Test
    @DisplayName("(5) a sprint with no documents has no row, and a found sprint has none")
    void noDocumentsAndFoundGiveNoRow() throws IOException {
        record.addSprint("bare");
        Path spec = scratchFile("fnd", "spec");
        assertTrue(record.found("fnd", new Documents("", "", spec.toString(), "", ""), List.of(), List.of(), List.of(), List.of(), null, null, null).applied(), "found");

        JsonNode snapshot = marksOf(RUNNING);

        assertAll(
            () -> assertTrue(snapshot.path("marks").isArray(), "marks is an array"),
            () -> assertEquals(0, snapshot.path("marks").size(), snapshot.path("marks").toString()));
    }

    @Test
    @DisplayName("(5) a closed sprint has done rows for its documents, its phase plans and its folder, each worded: this sprint is closed")
    void aClosedSprintIsDone() throws IOException {
        Sprint sprint = record.addSprint("old");
        Path spec = scratchFile("old", "spec");
        Path plan = scratchFile("old", "plan");
        Path phasePlan = scratchFile("old", "phase-plan");
        step(sprint, DocumentStep.SPEC, spec, DocumentStepState.IN_PROGRESS);
        step(sprint, DocumentStep.PLAN, plan, DocumentStepState.NOT_STARTED);
        sprint.addPhase("2e", phasePlan.toString());
        assertTrue(record.closeSprint(Channel.HOST, "old").applied(), "the sprint is closed");

        JsonNode snapshot = marksOf(RUNNING);

        assertAll(
            () -> assertMark(snapshot, spec, "DONE", "done: this sprint is closed", false),
            () -> assertMark(snapshot, plan, "DONE", "done: this sprint is closed", false),
            () -> assertMark(snapshot, phasePlan, "DONE", "done: this sprint is closed", false),
            () -> assertMark(snapshot, spec.getParent(), "DONE", "done: this sprint is closed", false));
    }

    @Test
    @DisplayName("(6) a phase's own plan document that waits for approval is WAITS with the phase named; an approved one is DONE; a phase with no plan has no row")
    void aPhasePlanThatWaits() throws IOException {
        Sprint sprint = record.addSprint("ph");
        Path spec = scratchFile("ph", "spec");
        Path planOfApproved = scratchFile("ph", "plan-2e");
        Path planOfWaiting = scratchFile("ph", "plan-2f");
        step(sprint, DocumentStep.SPEC, spec, DocumentStepState.DONE);
        sprint.addPhase("2e", planOfApproved.toString());
        sprint.addPhase("2f", planOfWaiting.toString());
        sprint.addPhase("2g", "");
        sprint.approvePhase("2e", "abc123");
        // a phase plan waits for him only after its plan audit passed
        AuditFixtures.record(sprint, Gate.SPEC_PLAN, "phase:2f", Verdict.SIGN_OFF, AuditFixtures.shaOf(planOfWaiting.toString()), new Audit.Hired("fixture"));

        JsonNode snapshot = marksOf(NO_CHAT);

        assertAll(
            () -> assertMark(snapshot, planOfWaiting, "WAITS", "waits for you: approve the plan of phase 2f", true),
            () -> assertMark(snapshot, planOfApproved, "DONE", "done: the plan is signed off or approved", false),
            () -> assertMark(snapshot, spec.getParent(), "WAITS", "waits for you: approve the plan of phase 2f", true),
            () -> assertEquals(4, snapshot.path("marks").size(), snapshot.path("marks").toString()));
    }

    @Test
    @DisplayName("(7) the path of a row is the CallPlaces form of the document's path, forward slashes, and a path two facts name has one row, the strongest")
    void thePathIsTheOneForm() throws IOException {
        Sprint sprint = record.addSprint("pt");
        Path plan = scratchFile("pt", "plan");
        Files.createDirectories(plan.getParent().resolve("sub"));
        String spelled = plan.getParent().toString() + "/./sub/../plan.md";
        step(sprint, DocumentStep.PLAN, Path.of(spelled), DocumentStepState.IN_PROGRESS);
        AuditFixtures.signOffSpecPlan(sprint);
        sprint.addPhase("2e", plan.toString());
        sprint.approvePhase("2e", "abc123");

        JsonNode snapshot = marksOf(NO_CHAT);

        assertAll(
            () -> assertNotEquals(spelled, CallPlaces.comparable(spelled), "the test's spelling is not yet the one form"),
            () -> assertEquals(CallPlaces.comparable(spelled), CallPlaces.comparable(plan.toString())),
            () -> assertMark(snapshot, plan, "WAITS", "waits for you: approve the plan", true),
            () -> assertEquals(2, snapshot.path("marks").size(), "the plan's row and the folder's row: " + snapshot.path("marks")),
            () -> {
                for (JsonNode row : snapshot.path("marks")) {
                    assertFalse(row.path("path").asText().contains("\\"), row.toString());
                    assertFalse(row.path("path").asText().contains("/./"), row.toString());
                }
            });
    }
}
