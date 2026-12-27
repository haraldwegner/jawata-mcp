package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.jawata.mcp.learn.ProjectRecord.DocumentStep;
import org.jawata.mcp.learn.ProjectRecord.DocumentStepState;
import org.jawata.mcp.learn.ProjectRecord.Sprint;
import org.jawata.mcp.learn.ProjectSnapshot.RunBlock;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * 28i R1.2 round 7, finding F1 (engine part): every row of the snapshot's {@code sprints[]} carries {@code statePhrase}, the words for the first
 * document step of the sprint that is not DONE, in the order of {@link DocumentStep}; the empty string when every step is DONE or the sprint is CLOSED.
 */
class ProjectSnapshotStatePhraseTest {

    private static final RunBlock NO_CHAT = new RunBlock(null, false, "team");

    @TempDir
    Path scratch;

    private final ProjectRecord record = ProjectRecord.inMemory();

    /** A document file of the given name under the scratch folder; answers its path. */
    private String document(String name) throws IOException {
        Path file = scratch.resolve(name);
        Files.writeString(file, "the text of " + name);
        return file.toString();
    }

    /**
     * A sprint whose first {@code done} document steps, in the order of {@link DocumentStep}, are DONE and whose other steps are not. The AUDIT step
     * is DONE through a hired SIGN_OFF audit of the spec as it is now, because that step is worked out from the audits and never stored.
     */
    private Sprint sprintDoneThrough(String name, int done) throws IOException {
        Sprint sprint = record.addSprint(name);
        DocumentStep[] steps = DocumentStep.values();
        for (int index = 0; index < done; index++) {
            if (steps[index] == DocumentStep.AUDIT) {
                continue;
            }
            sprint.setDocumentStep(steps[index], document(name + "-" + steps[index].name().toLowerCase() + ".md"), DocumentStepState.DONE);
        }
        if (done > DocumentStep.AUDIT.ordinal()) {
            AuditFixtures.signOffRawSpec(sprint);
        }
        return sprint;
    }

    private JsonNode sprintRow(String name) {
        JsonNode snapshot = ProjectSnapshot.of(record, NO_CHAT);
        for (JsonNode row : snapshot.path("sprints")) {
            if (row.path("name").asText().equals(name)) {
                return row;
            }
        }
        throw new AssertionError("no sprint row named " + name + " in " + snapshot.path("sprints"));
    }

    @Test
    @DisplayName("a sprint whose brainstorm step is not DONE shows 'back at its brainstorm'")
    void aSprintWhoseBrainstormIsNotDoneIsBackAtItsBrainstorm() throws IOException {
        sprintDoneThrough("s1", 0);
        assertEquals("back at its brainstorm", sprintRow("s1").path("statePhrase").asText("<absent>"));
    }

    @Test
    @DisplayName("a sprint whose brainstorm is DONE and whose spec is not shows 'writing its spec'")
    void aSprintWhoseSpecIsNotDoneIsWritingItsSpec() throws IOException {
        sprintDoneThrough("s2", 1);
        assertEquals("writing its spec", sprintRow("s2").path("statePhrase").asText("<absent>"));
    }

    @Test
    @DisplayName("a sprint whose brainstorm and spec are DONE and that has no audit at all does not show 'spec in audit': the audit step is passed over and it shows 'spec not signed off'")
    void aSprintWithNoAuditIsNotInAudit() throws IOException {
        sprintDoneThrough("s3", 2);
        assertEquals("spec not signed off", sprintRow("s3").path("statePhrase").asText("<absent>"));
    }

    /**
     * A sprint whose spec is written and audited so that the record holds an open SIGN_OFF wait (the way the capture scenario of sprint 28j builds it);
     * its brainstorm step is DONE only when {@code brainstormDone}.
     */
    private Sprint sprintWithSignOffWait(String name, boolean brainstormDone) throws IOException {
        Sprint sprint = record.addSprint(name);
        if (brainstormDone) {
            sprint.setDocumentStep(DocumentStep.BRAINSTORM, document(name + "-brainstorm.md"), DocumentStepState.DONE);
        }
        sprint.setDocumentStep(DocumentStep.SPEC, document(name + "-spec.md"), DocumentStepState.NOT_STARTED);
        AuditFixtures.signOffRawSpec(sprint);
        assertTrue(sprint.waits().stream().anyMatch(wait -> wait.kind() == ProjectRecord.Wait.Kind.SIGN_OFF), "the fixture must hold an open sign-off wait");
        return sprint;
    }

    @Test
    @DisplayName("a sprint whose brainstorm is DONE and which holds an open sign-off wait shows 'spec not signed off'")
    void aSprintWithAnOpenSignOffWaitIsNotSignedOff() throws IOException {
        sprintWithSignOffWait("s7", true);
        assertEquals("spec not signed off", sprintRow("s7").path("statePhrase").asText("<absent>"));
    }

    @Test
    @DisplayName("a sprint at its brainstorm keeps 'back at its brainstorm' even when it holds a sign-off wait")
    void aSprintAtItsBrainstormKeepsItsPhraseWithASignOffWait() throws IOException {
        sprintWithSignOffWait("s8", false);
        assertEquals("back at its brainstorm", sprintRow("s8").path("statePhrase").asText("<absent>"));
    }

    @Test
    @DisplayName("a sprint whose brainstorm, spec and audit are DONE and whose sign-off step is not shows 'spec not signed off'")
    void aSprintWhoseSignOffIsNotDoneIsNotSignedOff() throws IOException {
        sprintDoneThrough("s4", 3);
        assertEquals("spec not signed off", sprintRow("s4").path("statePhrase").asText("<absent>"));
    }

    @Test
    @DisplayName("a sprint whose steps up to the sign-off are DONE and whose design is not shows 'in design'")
    void aSprintWhoseDesignIsNotDoneIsInDesign() throws IOException {
        sprintDoneThrough("s5", 4);
        assertEquals("in design", sprintRow("s5").path("statePhrase").asText("<absent>"));
    }

    @Test
    @DisplayName("a sprint whose steps up to the design are DONE and whose plan is not shows 'plan not approved'")
    void aSprintWhosePlanIsNotDoneIsNotApproved() throws IOException {
        sprintDoneThrough("s6", 5);
        assertEquals("plan not approved", sprintRow("s6").path("statePhrase").asText("<absent>"));
    }

    @Test
    @DisplayName("a sprint with every document step DONE shows the empty string, and the key is present and not null")
    void aSprintWithEveryStepDoneShowsTheEmptyString() throws IOException {
        sprintDoneThrough("s7", DocumentStep.values().length);
        JsonNode row = sprintRow("s7");
        assertTrue(row.has("statePhrase"), "the key is present: " + row);
        assertTrue(row.get("statePhrase").isTextual(), "the value is a string, not null: " + row.get("statePhrase"));
        assertEquals("", row.get("statePhrase").asText());
    }

    @Test
    @DisplayName("a CLOSED sprint shows the empty string whatever its steps")
    void aClosedSprintShowsTheEmptyStringWhateverItsSteps() throws IOException {
        Sprint sprint = sprintDoneThrough("s8", 0);
        sprint.restoreStanding(Sprint.Standing.CLOSED, sprint.documents(), "");
        JsonNode row = sprintRow("s8");
        assertTrue(row.has("statePhrase"), "the key is present: " + row);
        assertEquals("", row.get("statePhrase").asText("<absent>"));
    }

    @Test
    @DisplayName("every row of sprints[] of a record with two sprints carries the key")
    void everyRowOfTheSprintsCarriesTheKey() throws IOException {
        sprintDoneThrough("a", 0);
        sprintDoneThrough("b", 3);
        JsonNode rows = ProjectSnapshot.of(record, NO_CHAT).path("sprints");
        assertEquals(2, rows.size(), rows.toString());
        for (JsonNode row : rows) {
            assertTrue(row.has("statePhrase") && row.get("statePhrase").isTextual(), "statePhrase on the row of " + row.path("name").asText());
        }
        assertEquals("back at its brainstorm", sprintRow("a").path("statePhrase").asText("<absent>"));
        assertEquals("spec not signed off", sprintRow("b").path("statePhrase").asText("<absent>"));
    }
}
