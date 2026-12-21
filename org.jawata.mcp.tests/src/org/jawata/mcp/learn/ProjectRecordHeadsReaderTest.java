package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.jawata.mcp.learn.ProjectRecord.Stage;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 28i R1.1 C2c G3: the record asks a replaceable reader for the heads of a stage's repositories, so a test can see whether git is asked.
 */
class ProjectRecordHeadsReaderTest {

    private final ProjectRecord record = ProjectRecord.inMemory();

    private Stage stageShipping(List<String> repositories) {
        ProjectRecord.Sprint sprint = record.addSprint("28p");
        sprint.addStage("S1", "", "first", "from the plan", "C1", false, "", repositories);
        return sprint.stage("S1").orElseThrow();
    }

    @Test
    @DisplayName("(a) a record whose reader was replaced answers checkpointVersion from the stand-in, called with the stage's own repositories list")
    void aReplacedReaderAnswersTheVersion() {
        String folder = Path.of("/tmp/some-repository").toAbsolutePath().normalize().toString();
        Stage stage = stageShipping(List.of(folder));
        List<List<String>> asked = new ArrayList<>();
        record.readHeadsWith(repositories -> {
            asked.add(repositories);
            return "stand-in-version";
        });

        String version = record.checkpointVersion(stage);

        assertEquals("stand-in-version", version);
        assertEquals(List.of(stage.repositories()), asked);
    }

    @Test
    @DisplayName("(b) a fresh record answers the empty string for a stage with no repositories, as before")
    void aFreshRecordAnswersEmptyForNoRepositories() {
        Stage stage = stageShipping(List.of());

        assertEquals("", record.checkpointVersion(stage));
    }
}
