package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * 28i R1.3 S1 (engine): the snapshot over a RECORDED record. {@code project-control-three-sprints.json} is a trimmed copy of the real record of the
 * plans folder (format 2, its history and orders, three of its sprints: 35a, 28h and 35b); the snapshot that the {@code _jawata/project/snapshot}
 * path answers is built from the record by {@link ProjectSnapshot}, and a record that holds sprints must show them: the page of the Sprint Dashboard
 * reads "No sprints yet." when the snapshot lists none.
 */
class ProjectSnapshotRecordedRecordTest {

    private static final List<String> THE_THREE = List.of("28h", "35a", "35b");

    @TempDir
    Path scratch;

    /** The engine checkout's root: the folder, found by walking up from the working folder, that holds org.jawata.mcp.tests. */
    private static Path checkoutRoot() {
        Path root = Path.of(System.getProperty("user.dir")).toAbsolutePath();
        Path checkout = root;
        while (checkout != null && !Files.isDirectory(checkout.resolve("org.jawata.mcp.tests"))) {
            checkout = checkout.getParent();
        }
        return checkout == null ? root : checkout;
    }

    /** A copy of the recorded record in {@code folder} under {@code fileName}; the tracked file itself is never opened by a record, which saves. */
    private static Path copyOfTheRecord(Path folder, String fileName) throws IOException {
        Path tracked = checkoutRoot().resolve("org.jawata.mcp.tests/test-resources/project-control-three-sprints.json");
        Files.createDirectories(folder);
        return Files.copy(tracked, folder.resolve(fileName));
    }

    /** The names of the sprints listed in {@code array} of the snapshot (a sprint row's {@code name}), sorted. */
    private static List<String> namesIn(JsonNode array) {
        List<String> names = new ArrayList<>();
        array.forEach(sprint -> names.add(sprint.path("name").asText()));
        names.sort(null);
        return names;
    }

    /**
     * What the three sprints of the copy show as: all three hold the standing FOUND in the real record (none of the 79 sprints of the real record
     * has been imported), and the snapshot keeps a FOUND sprint out of {@code sprints} and lists it under {@code notInTheRecordYet.sprints}. A page
     * that draws only {@code sprints} reads "No sprints yet." for such a record.
     */
    private static void assertTheThreeAreListedAsNotInTheRecordYet(JsonNode snapshot) {
        String shown = snapshot.path("fileState") + " / " + snapshot.path("fileNote");
        assertEquals(THE_THREE, namesIn(snapshot.path("notInTheRecordYet").path("sprints")), shown);
        assertEquals(3, snapshot.path("notInTheRecordYet").path("count").asInt(), shown);
        assertEquals(List.of(), namesIn(snapshot.path("sprints")), shown);
    }

    @Test
    @DisplayName("the record loaded from the copy gives a snapshot that lists the three sprints by their names, as found sprints not in the record yet")
    void aLoadedRecordListsItsThreeSprints() throws IOException {
        Path copy = copyOfTheRecord(scratch.resolve("loaded"), "project-control.json");

        JsonNode snapshot = ProjectSnapshot.of(ProjectRecord.keptInFile(copy, null));

        assertTheThreeAreListedAsNotInTheRecordYet(snapshot);
    }

    @Test
    @DisplayName("the same record placed through placed(engineFolder, plansFolder) with a plans folder given lists the same three sprints and carries that plans folder")
    void aPlacedRecordWithAPlansFolderListsItsThreeSprints() throws IOException {
        Path plans = scratch.resolve("plans");
        copyOfTheRecord(plans, "project-control.json");
        Path engine = Files.createDirectories(scratch.resolve("engine"));

        JsonNode snapshot = ProjectSnapshot.of(ProjectRecord.placed(engine, plans.toString()));

        assertEquals(plans.toString(), snapshot.path("plansFolder").asText(), snapshot.toString());
        assertEquals("plans folder", snapshot.path("fileState").asText(), snapshot.toString());
        assertTheThreeAreListedAsNotInTheRecordYet(snapshot);
    }

    @Test
    @DisplayName("the record placed with no plans folder gives a snapshot whose plansFolder is null (the case-A header); it reads no record file, so it lists none of the three")
    void aPlacedRecordWithNoPlansFolderHasNoPlansFolder() throws IOException {
        Path engine = scratch.resolve("engine-alone");
        copyOfTheRecord(engine, "plan-ledger.json");

        JsonNode snapshot = ProjectSnapshot.of(ProjectRecord.placed(engine, null));

        assertTrue(snapshot.has("plansFolder") && snapshot.path("plansFolder").isNull(), snapshot.toString());
        assertEquals("engine folder: no plans folder handed over", snapshot.path("fileState").asText(), snapshot.toString());
        assertEquals(0, snapshot.path("notInTheRecordYet").path("count").asInt(), snapshot.toString());
        assertEquals(List.of(), namesIn(snapshot.path("sprints")), snapshot.toString());
    }
}
