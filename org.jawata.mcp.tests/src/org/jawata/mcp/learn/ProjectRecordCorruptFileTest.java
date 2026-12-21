package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 28i R1.1 Stage 2 repair R-E4 (audit finding C1.1-2 F10): a project-control.json that cannot be read half way leaves no part of itself in the
 * record, and the first file moved aside is never replaced by a later one.
 */
class ProjectRecordCorruptFileTest {

    @TempDir
    Path folder;

    /** A first sprint that reads whole, with a plan of the ledger, and a second sprint whose standing no sprint has. */
    private static final String SECOND_SPRINT_HAS_AN_UNKNOWN_STANDING = """
        {"plans":[{"id":"plan-1","name":"a plan","closed":false,"steps":[]}],
         "sprints":[
          {"name":"28a","standing":"OPEN","phases":{"SPEC":{"document":"spec.md","state":"NOT_STARTED"}},
           "stages":[{"id":"1.1","title":"First","origin":"from the plan","checkpoint":"","order":1,"releaseAdvice":false,
                      "toDo":{"marked":false},"plans":[]}]},
          {"name":"28b","standing":"NO_SUCH_STANDING","phases":{},"stages":[]}
         ],
         "history":[{"name":"mark","arguments":{},"channel":"HOST","at":"2026-12-01T10:00:00Z","hash":"h1"}],
         "givenOrders":[{"sprint":"","stage":"","releaseStage":"r1","given":"2026-12-01T10:00:00Z","how":"VIEW","state":"OPEN","gateGreenAt":""}]}
        """;

    /** A file whose history reads whole and whose given order has a state no order has: the failing row comes AFTER the history was put into the record. */
    private static final String A_GIVEN_ORDER_HAS_AN_UNKNOWN_STATE = """
        {"sprints":[{"name":"28a","standing":"OPEN","phases":{},"stages":[]}],
         "history":[{"name":"mark","arguments":{},"channel":"HOST","at":"2026-12-01T10:00:00Z","hash":"h1"},
                    {"name":"unmark","arguments":{},"channel":"HOST","at":"2026-12-01T10:05:00Z","hash":"h2"}],
         "givenOrders":[{"sprint":"","stage":"","releaseStage":"r1","given":"2026-12-01T10:00:00Z","how":"VIEW","state":"NO_SUCH_STATE","gateGreenAt":""}]}
        """;

    private static final String ANOTHER_CORRUPT_TEXT = """
        {"sprints":[{"name":"28z","standing":"ALSO_NO_SUCH_STANDING","phases":{},"stages":[]}]}
        """;

    @Test
    @DisplayName("(1) a file whose second sprint has an unknown standing leaves no sprint, no history, no given order and no plan in the record")
    void aFileThatFailsHalfWayLeavesNothingOfItselfInTheRecord() throws IOException {
        Path file = folder.resolve("project-control.json");
        Files.writeString(file, SECOND_SPRINT_HAS_AN_UNKNOWN_STANDING);

        ProjectRecord record = ProjectRecord.keptInFile(file, null);

        assertAll(
            () -> assertTrue(record.sprints().isEmpty(), "no sprint: " + record.sprints().stream().map(ProjectRecord.Sprint::name).toList()),
            () -> assertTrue(record.history().isEmpty(), "no history"),
            () -> assertTrue(record.releaseOrders().isEmpty(), "no given order"),
            () -> assertTrue(record.ledger().plans.isEmpty(), "the ledger holds no plan"));
    }

    @Test
    @DisplayName("(1b) a file whose history was read before a given order failed leaves no history in the record")
    void aHistoryReadBeforeTheFailureIsForgotten() throws IOException {
        Path file = folder.resolve("project-control.json");
        Files.writeString(file, A_GIVEN_ORDER_HAS_AN_UNKNOWN_STATE);

        ProjectRecord record = ProjectRecord.keptInFile(file, null);

        assertAll(
            () -> assertTrue(record.history().isEmpty(), "no history: " + record.history().size() + " entries"),
            () -> assertTrue(record.releaseOrders().isEmpty(), "no given order"),
            () -> assertTrue(record.sprints().isEmpty(), "no sprint"));
    }

    @Test
    @DisplayName("(2) the record says the file could not be read and was kept as .corrupt")
    void theFileStateNamesTheCorruptFile() throws IOException {
        Path file = folder.resolve("project-control.json");
        Files.writeString(file, SECOND_SPRINT_HAS_AN_UNKNOWN_STANDING);

        ProjectRecord record = ProjectRecord.keptInFile(file, null);

        assertEquals("project-control.json could not be read, kept as .corrupt", record.fileState());
    }

    @Test
    @DisplayName("(3) the corrupt file's bytes are kept unchanged as project-control.json.corrupt, and the new project-control.json holds no sprint")
    void theCorruptFileIsKeptByteForByteAndTheNewFileIsEmpty() throws IOException {
        Path file = folder.resolve("project-control.json");
        Files.writeString(file, SECOND_SPRINT_HAS_AN_UNKNOWN_STANDING);
        byte[] before = Files.readAllBytes(file);

        ProjectRecord.keptInFile(file, null);

        ProjectRecord readBack = ProjectRecord.keptInFile(file, null);
        assertAll(
            () -> assertArrayEquals(before, Files.readAllBytes(folder.resolve("project-control.json.corrupt")), "the corrupt file's bytes"),
            () -> assertTrue(readBack.sprints().isEmpty(), "the new project-control.json holds no sprint"),
            () -> assertTrue(readBack.history().isEmpty(), "and no history"));
    }

    @Test
    @DisplayName("(4) a second corrupt file leaves the first .corrupt as it was, is kept as .corrupt.2, and the record says so")
    void aSecondCorruptFileDoesNotReplaceTheFirst() throws IOException {
        Path file = folder.resolve("project-control.json");
        Files.writeString(file, SECOND_SPRINT_HAS_AN_UNKNOWN_STANDING);
        byte[] first = Files.readAllBytes(file);
        ProjectRecord.keptInFile(file, null);
        Files.writeString(file, ANOTHER_CORRUPT_TEXT);
        byte[] second = ANOTHER_CORRUPT_TEXT.getBytes(StandardCharsets.UTF_8);

        ProjectRecord record = ProjectRecord.keptInFile(file, null);

        assertAll(
            () -> assertArrayEquals(first, Files.readAllBytes(folder.resolve("project-control.json.corrupt")), "the first file's bytes are still there"),
            () -> assertArrayEquals(second, Files.readAllBytes(folder.resolve("project-control.json.corrupt.2")), "the second file's bytes"),
            () -> assertEquals("project-control.json could not be read, kept as .corrupt.2", record.fileState()));
    }

    @Test
    @DisplayName("(5) a readable file still restores fully, and its file state is the plans folder's, as before")
    void aReadableFileStillRestoresFully() throws IOException {
        Path plans = Files.createDirectory(folder.resolve("plans"));
        Path engine = Files.createDirectory(folder.resolve("engine"));
        ProjectRecord first = ProjectRecord.placed(engine, plans.toString());
        first.addSprint("28a").addStage("1.1", "", "First", "from the plan", "", false, "");

        ProjectRecord back = ProjectRecord.placed(engine, plans.toString());

        assertAll(
            () -> assertEquals("plans folder", back.fileState()),
            () -> assertEquals(1, back.sprint("28a").orElseThrow().stages().size(), "the sprint and its stage are restored"),
            () -> assertTrue(Files.notExists(plans.resolve("project-control.json.corrupt")), "nothing was moved aside"));
    }
}
