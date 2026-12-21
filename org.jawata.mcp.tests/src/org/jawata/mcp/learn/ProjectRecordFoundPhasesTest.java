package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.jawata.mcp.learn.ProjectRecord.Documents;
import org.jawata.mcp.learn.ProjectRecord.FoundPhase;
import org.jawata.mcp.learn.ProjectRecord.FoundStage;
import org.jawata.mcp.learn.ProjectRecord.Sprint;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * 28i R1.1 step E11, the record's side: a found sprint holds the phases of an old plan (each with its plan), the deliverables of its spec and the
 * headings that were not placed; a stage names its phase; and all of it survives the record file and shows on the page like {@code unread}.
 */
class ProjectRecordFoundPhasesTest {

    @TempDir
    Path folder;

    private static FoundStage inPhase(String id, String phase) {
        return new FoundStage(id, "", "title " + id, "found", "", false, "", List.of(), phase);
    }

    private static final List<FoundPhase> PHASES = List.of(new FoundPhase("2e", "plans/p.md"), new FoundPhase("2f", ""));
    private static final List<String> DELIVERABLES = List.of("A. One", "B. Two");
    private static final List<String> UNPLACED = List.of("Traceability", "6. Phase 2 — x — container, children placed");

    private static ProjectRecord.Answer foundWithAll(ProjectRecord record) {
        return record.found("28k", Documents.none(), List.of(inPhase("W1", "2e"), inPhase("W2", "")), List.of(), List.of(), List.of("odd.txt"),
            PHASES, DELIVERABLES, UNPLACED);
    }

    private static List<String> textsOf(JsonNode array) {
        List<String> texts = new ArrayList<>();
        array.forEach(one -> texts.add(one.asText()));
        return texts;
    }

    @Test
    @DisplayName("found with phases, deliverables and not-placed headings holds them, and a stage that names a phase is in that phase")
    void foundHoldsPhasesDeliverablesAndUnplaced() {
        ProjectRecord record = ProjectRecord.inMemory();

        ProjectRecord.Answer answer = foundWithAll(record);

        Sprint sprint = record.sprint("28k").orElseThrow();
        assertAll(
            () -> assertTrue(answer.applied(), answer.reason()),
            () -> assertEquals(List.of("2e", "2f"), sprint.phases().stream().map(ProjectRecord.Phase::name).toList()),
            () -> assertEquals("plans/p.md", sprint.phaseNamed("2e").orElseThrow().planDocument()),
            () -> assertEquals("", sprint.phaseNamed("2f").orElseThrow().planDocument()),
            () -> assertEquals(DELIVERABLES, sprint.deliverables()),
            () -> assertEquals(UNPLACED, sprint.unplaced()),
            () -> assertEquals("2e", sprint.stage("W1").orElseThrow().phase()),
            () -> assertEquals("", sprint.stage("W2").orElseThrow().phase()),
            () -> assertEquals(List.of("odd.txt"), sprint.unread(), "unread is held beside it, as before"));
    }

    @Test
    @DisplayName("a stage that names a phase the sprint does not have, or two phases of one name, are refused and nothing is entered")
    void aBadPhaseIsRefusedAndNothingIsEntered() {
        ProjectRecord record = ProjectRecord.inMemory();

        ProjectRecord.Answer unknown = record.found("a", Documents.none(), List.of(inPhase("W1", "9z")), List.of(), List.of(), List.of(),
            PHASES, List.of(), List.of());
        ProjectRecord.Answer twice = record.found("b", Documents.none(), List.of(), List.of(), List.of(), List.of(),
            List.of(new FoundPhase("2e", ""), new FoundPhase("2e", "x.md")), List.of(), List.of());

        assertAll(
            () -> assertFalse(unknown.applied(), "a stage in an unknown phase"),
            () -> assertTrue(unknown.reason().contains("9z"), unknown.reason()),
            () -> assertTrue(record.sprint("a").isEmpty(), "nothing was entered for a"),
            () -> assertFalse(twice.applied(), "a phase name twice"),
            () -> assertTrue(record.sprint("b").isEmpty(), "nothing was entered for b"));
    }

    @Test
    @DisplayName("after the record file is saved and read again, the sprint holds the same phases, deliverables, not-placed list and stage-phase membership")
    void theFileKeepsThemAll() throws IOException {
        Path file = folder.resolve("project-control.json");
        ProjectRecord kept = ProjectRecord.keptInFile(file, null);
        assertTrue(foundWithAll(kept).applied());

        Sprint back = ProjectRecord.keptInFile(file, null).sprint("28k").orElseThrow();

        assertAll(
            () -> assertEquals(Sprint.Standing.FOUND, back.standing()),
            () -> assertEquals(List.of("2e", "2f"), back.phases().stream().map(ProjectRecord.Phase::name).toList()),
            () -> assertEquals("plans/p.md", back.phaseNamed("2e").orElseThrow().planDocument()),
            () -> assertEquals(DELIVERABLES, back.deliverables()),
            () -> assertEquals(UNPLACED, back.unplaced()),
            () -> assertEquals("2e", back.stage("W1").orElseThrow().phase()),
            () -> assertEquals("", back.stage("W2").orElseThrow().phase()));
    }

    @Test
    @DisplayName("the snapshot's row of a found sprint carries its not-placed list; a found sprint with none and an open sprint carry an empty list")
    void theSnapshotShowsUnplacedLikeUnread() {
        ProjectRecord record = ProjectRecord.inMemory();
        assertTrue(foundWithAll(record).applied());
        assertTrue(record.found("plain", Documents.none(), List.of(), List.of(), List.of(), List.of(), null, null, null).applied());
        record.addSprint("open-one");

        JsonNode snapshot = ProjectSnapshot.of(record);

        JsonNode some = null;
        JsonNode none = null;
        for (JsonNode row : snapshot.path("notInTheRecordYet").path("sprints")) {
            if (row.path("name").asText().equals("28k")) {
                some = row;
            } else if (row.path("name").asText().equals("plain")) {
                none = row;
            }
        }
        JsonNode open = null;
        for (JsonNode row : snapshot.path("sprints")) {
            if (row.path("name").asText().equals("open-one")) {
                open = row;
            }
        }
        JsonNode foundRow = some;
        JsonNode plainRow = none;
        JsonNode openRow = open;
        assertAll(
            () -> assertTrue(foundRow != null && foundRow.path("unplaced").isArray(), "the found row: " + foundRow),
            () -> assertEquals(UNPLACED, textsOf(foundRow.path("unplaced"))),
            () -> assertTrue(plainRow != null && plainRow.path("unplaced").isArray() && plainRow.path("unplaced").isEmpty(), "the plain found row: " + plainRow),
            () -> assertTrue(openRow != null && openRow.path("unplaced").isArray() && openRow.path("unplaced").isEmpty(), "the open sprint's row: " + openRow));
    }

    @Test
    @DisplayName("the old call, with no phases, deliverables or not-placed list, still enters the sprint and holds none of them")
    void theOldCallStillWorks() {
        ProjectRecord record = ProjectRecord.inMemory();

        ProjectRecord.Answer answer = record.found("28k", Documents.none(), List.of(inPhase("W1", "")), List.of(), List.of(), List.of("odd.txt"), null, null, null);

        Sprint sprint = record.sprint("28k").orElseThrow();
        assertAll(
            () -> assertTrue(answer.applied(), answer.reason()),
            () -> assertEquals(List.of(), sprint.phases()),
            () -> assertEquals(List.of(), sprint.deliverables()),
            () -> assertEquals(List.of(), sprint.unplaced()),
            () -> assertEquals("", sprint.stage("W1").orElseThrow().phase()));
    }
}
