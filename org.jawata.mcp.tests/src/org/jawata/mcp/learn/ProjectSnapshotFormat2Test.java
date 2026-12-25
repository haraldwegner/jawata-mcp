package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.jawata.mcp.learn.ProjectRecord.Documents;
import org.jawata.mcp.learn.ProjectRecord.DocumentStep;
import org.jawata.mcp.learn.ProjectRecord.DocumentStepState;
import org.jawata.mcp.learn.ProjectRecord.FoundPhase;
import org.jawata.mcp.learn.ProjectRecord.FoundStage;
import org.jawata.mcp.learn.ProjectRecord.Sprint;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * The snapshot in format 2 (28i R1.1 B2 cut, step E10, first part): {@code documentSteps} holds the six steps of a sprint and each row names
 * its step as {@code documentStep}; {@code phases} holds his phases; each stage row names its phase; the sprint carries its deliverables; a
 * found sprint shows its phases and deliverables; {@code fileNote} says {@code unreadable} for a file a newer jawata wrote.
 */
class ProjectSnapshotFormat2Test {

    private static final String NEWER = "{\"format\":3,\"sprints\":[{\"name\":\"28z\",\"somethingNewer\":true,\"stages\":[]}]}";

    @TempDir
    Path scratch;

    private static JsonNode sprintNamed(JsonNode snapshot, String name) {
        for (JsonNode sprint : snapshot.path("sprints")) {
            if (sprint.path("name").asText().equals(name)) {
                return sprint;
            }
        }
        throw new AssertionError("no sprint " + name + " in " + snapshot.path("sprints"));
    }

    private static List<String> textsOf(JsonNode array) {
        List<String> texts = new ArrayList<>();
        array.forEach(one -> texts.add(one.asText()));
        return texts;
    }

    @Test
    @DisplayName("(1) the snapshot's format is 2")
    void theFormatIsTwo() {
        JsonNode snapshot = ProjectSnapshot.of(ProjectRecord.inMemory());

        assertAll(
            () -> assertEquals(2, snapshot.path("format").asInt(), snapshot.path("format").toString()),
            () -> assertEquals(2, ProjectSnapshot.FORMAT));
    }

    @Test
    @DisplayName("(2) a sprint row has documentSteps of six rows, each naming documentStep and holding no phase key; its phases hold no document step")
    void documentStepsHoldTheSixSteps() {
        ProjectRecord record = ProjectRecord.inMemory();
        record.addSprint("28j");

        JsonNode sprint = sprintNamed(ProjectSnapshot.of(record), "28j");

        List<String> named = new ArrayList<>();
        List<String> withAPhaseKey = new ArrayList<>();
        for (JsonNode row : sprint.path("documentSteps")) {
            named.add(row.path("documentStep").asText());
            if (row.has("phase")) {
                withAPhaseKey.add(row.toString());
            }
        }
        List<String> expected = new ArrayList<>();
        for (DocumentStep step : DocumentStep.values()) {
            expected.add(step.name());
        }
        assertAll(
            () -> assertEquals(6, sprint.path("documentSteps").size(), sprint.path("documentSteps").toString()),
            () -> assertEquals(expected, named),
            () -> assertEquals(List.of(), withAPhaseKey, "rows that still carry the key phase"),
            () -> assertTrue(sprint.path("phases").isArray(), "phases is an array"),
            () -> assertEquals(0, sprint.path("phases").size(), "his phases: none, and no document step among them: " + sprint.path("phases")));
    }

    @Test
    @DisplayName("(3) the waitingForYou row of a sprint whose spec waits for his sign-off carries documentStep SPEC and no phase")
    void theWaitingRowNamesTheDocumentStep() throws IOException {
        ProjectRecord record = ProjectRecord.keptInFile(scratch.resolve("project-control.json"), null);
        Sprint sprint = record.addSprint("28j");
        Path spec = scratch.resolve("spec.md");
        Files.writeString(spec, "the text of the spec");
        sprint.setDocumentStep(DocumentStep.BRAINSTORM, scratch.resolve("brainstorm.md").toString(), DocumentStepState.DONE);
        sprint.setDocumentStep(DocumentStep.SPEC, spec.toString(), DocumentStepState.NOT_STARTED);
        AuditFixtures.signOffRawSpec(sprint);

        JsonNode waiting = ProjectSnapshot.of(record).path("waitingForYou");

        assertEquals(1, waiting.size(), waiting.toString());
        JsonNode row = waiting.get(0);
        assertAll(
            () -> assertEquals("signOff", row.path("kind").asText(), row.toString()),
            () -> assertEquals("SPEC", row.path("documentStep").asText(), row.toString()),
            () -> assertFalse(row.has("phase"), row.toString()));
    }

    @Test
    @DisplayName("(4) a sprint of two phases shows each with name, plan and approved; a sprint of none shows an empty array")
    void hisPhasesAreShown() {
        ProjectRecord record = ProjectRecord.inMemory();
        Sprint sprint = record.addSprint("28h");
        sprint.addPhase("2e", "plans/2e-plan.md");
        sprint.addPhase("2f", "");
        sprint.approvePhase("2e", "abc123");
        record.addSprint("plain");

        JsonNode snapshot = ProjectSnapshot.of(record);
        JsonNode phases = sprintNamed(snapshot, "28h").path("phases");

        assertAll(
            () -> assertEquals(2, phases.size(), phases.toString()),
            () -> assertEquals("2e", phases.get(0).path("name").asText()),
            () -> assertEquals("plans/2e-plan.md", phases.get(0).path("plan").asText()),
            () -> assertTrue(phases.get(0).path("approved").isBoolean() && phases.get(0).path("approved").asBoolean(), phases.get(0).toString()),
            () -> assertEquals("2f", phases.get(1).path("name").asText()),
            () -> assertEquals("", phases.get(1).path("plan").asText()),
            () -> assertTrue(phases.get(1).path("approved").isBoolean() && !phases.get(1).path("approved").asBoolean(), phases.get(1).toString()),
            () -> assertTrue(sprintNamed(snapshot, "plain").path("phases").isArray()),
            () -> assertEquals(0, sprintNamed(snapshot, "plain").path("phases").size()));
    }

    @Test
    @DisplayName("(5) a stage in a phase shows that phase's name in its row's phase, and a stage in none shows an empty text")
    void aStageShowsItsPhase() {
        ProjectRecord record = ProjectRecord.inMemory();
        Sprint sprint = record.addSprint("28h");
        sprint.addPhase("2e", "");
        sprint.addStage("W1", "", "stage W1", "from the plan", "", false, "");
        sprint.addStage("W2", "", "stage W2", "from the plan", "", false, "", List.of(), "2e");

        JsonNode stages = sprintNamed(ProjectSnapshot.of(record), "28h").path("stages");

        assertAll(
            () -> assertEquals(2, stages.size(), stages.toString()),
            () -> assertTrue(stages.get(0).has("phase"), stages.get(0).toString()),
            () -> assertEquals("", stages.get(0).path("phase").asText(), stages.get(0).toString()),
            () -> assertEquals("2e", stages.get(1).path("phase").asText(), stages.get(1).toString()));
    }

    @Test
    @DisplayName("(6) deliverables lists what sprint_deliverables held, and is an empty array when none")
    void deliverablesAreListed() {
        ProjectRecord record = ProjectRecord.inMemory();
        record.addSprint("28h").holdDeliverables(List.of("A. One", "B. Two"));
        record.addSprint("plain");

        JsonNode snapshot = ProjectSnapshot.of(record);

        assertAll(
            () -> assertEquals(List.of("A. One", "B. Two"), textsOf(sprintNamed(snapshot, "28h").path("deliverables"))),
            () -> assertTrue(sprintNamed(snapshot, "plain").path("deliverables").isArray()),
            () -> assertEquals(0, sprintNamed(snapshot, "plain").path("deliverables").size()));
    }

    @Test
    @DisplayName("(7) a found sprint's row carries its phases with name and plan, and its deliverables")
    void aFoundSprintShowsPhasesAndDeliverables() {
        ProjectRecord record = ProjectRecord.inMemory();
        assertTrue(record.found("28k", Documents.none(), List.of(new FoundStage("W1", "", "title W1", "found", "", false, "", List.of(), "2e")),
            List.of(), List.of(), List.of(), List.of(new FoundPhase("2e", "plans/p.md"), new FoundPhase("2f", "")),
            List.of("A. One", "B. Two"), List.of()).applied());
        assertTrue(record.found("plain", Documents.none(), List.of(), List.of(), List.of(), List.of(), null, null, null).applied());

        JsonNode rows = ProjectSnapshot.of(record).path("notInTheRecordYet").path("sprints");
        JsonNode some = null;
        JsonNode none = null;
        for (JsonNode row : rows) {
            if (row.path("name").asText().equals("28k")) {
                some = row;
            } else if (row.path("name").asText().equals("plain")) {
                none = row;
            }
        }
        JsonNode shown = some;
        JsonNode bare = none;
        assertAll(
            () -> assertEquals(2, shown.path("phases").size(), shown.toString()),
            () -> assertEquals("2e", shown.path("phases").get(0).path("name").asText()),
            () -> assertEquals("plans/p.md", shown.path("phases").get(0).path("plan").asText()),
            () -> assertEquals("2f", shown.path("phases").get(1).path("name").asText()),
            () -> assertEquals("", shown.path("phases").get(1).path("plan").asText()),
            () -> assertEquals(List.of("A. One", "B. Two"), textsOf(shown.path("deliverables"))),
            () -> assertTrue(bare.path("phases").isArray() && bare.path("phases").isEmpty(), bare.toString()),
            () -> assertTrue(bare.path("deliverables").isArray() && bare.path("deliverables").isEmpty(), bare.toString()));
    }

    @Test
    @DisplayName("(9) a readable record, kept in a file or in memory, has fileNote none")
    void aReadableRecordHasNoteNone() {
        ProjectRecord kept = ProjectRecord.keptInFile(scratch.resolve("project-control.json"), null);
        kept.addSprint("28j");

        assertAll(
            () -> assertEquals("none", ProjectSnapshot.of(kept).path("fileNote").asText(), ProjectSnapshot.of(kept).path("fileNote").toString()),
            () -> assertEquals("none", ProjectSnapshot.of(ProjectRecord.inMemory()).path("fileNote").asText()));
    }

    @Test
    @DisplayName("(8) a record whose file a newer jawata wrote has fileNote unreadable and a fileState that says so")
    void aNewerFileIsUnreadable() throws IOException {
        Path file = scratch.resolve("project-control.json");
        Files.writeString(file, NEWER);
        ProjectRecord record = ProjectRecord.keptInFile(file, null);

        JsonNode snapshot = ProjectSnapshot.of(record);

        assertAll(
            () -> assertEquals("unreadable", snapshot.path("fileNote").asText(), snapshot.path("fileNote").toString()),
            () -> assertTrue(snapshot.path("fileState").asText().contains("newer jawata"), snapshot.path("fileState").toString()));
    }
}
