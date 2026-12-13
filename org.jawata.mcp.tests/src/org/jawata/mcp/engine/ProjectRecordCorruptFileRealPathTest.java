package org.jawata.mcp.engine;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.jawata.mcp.contract.FakeHost;
import org.jawata.mcp.learn.ProjectRecord;
import org.jawata.mcp.learn.ProjectSnapshot;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.mcp.tools.ProjectTool;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * R-E4b (audit C1.1-2 F10): on the engine's real path, the one that builds the record of a plans folder, a project-control.json that could not
 * be read leaves its sentence in the record's file state and in the snapshot, while the record is still kept in the plans folder: the git
 * publisher is wired and {@code sprint_add} still makes the sprint's folder. Every repository is made inside the test.
 */
class ProjectRecordCorruptFileRealPathTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static final String CORRUPT_SENTENCE = "project-control.json could not be read, kept as .corrupt";

    private static final String A_SPRINT_WITH_AN_UNKNOWN_STANDING = """
        {"sprints":[{"name":"28a","standing":"NO_SUCH_STANDING","phases":{},"stages":[]}]}
        """;

    private static final String ANOTHER_CORRUPT_TEXT = """
        {"sprints":[{"name":"28z","standing":"ALSO_NO_SUCH_STANDING","phases":{},"stages":[]}]}
        """;

    @TempDir
    Path scratch;

    private Path bare;
    private Path plans;

    @BeforeEach
    void aPlansWorkTreeWithABareRemoteAndAnUpstream() throws Exception {
        bare = scratch.resolve("remote.git");
        plans = scratch.resolve("plans");
        Files.createDirectories(bare);
        Files.createDirectories(plans);
        git(bare, "-c", "init.defaultBranch=main", "init", "--bare", "-q");
        git(plans, "-c", "init.defaultBranch=main", "init", "-q");
        git(plans, "config", "user.name", "Test Person");
        git(plans, "config", "user.email", "person@example.com");
        Files.writeString(plans.resolve("README.md"), "plans\n");
        git(plans, "add", "--", "README.md");
        git(plans, "commit", "-q", "-m", "start");
        git(plans, "remote", "add", "origin", bare.toString());
        git(plans, "push", "-q", "-u", "origin", "HEAD:main");
    }

    private static String git(Path folder, String... arguments) throws IOException, InterruptedException {
        List<String> command = new ArrayList<>(List.of("git"));
        command.addAll(List.of(arguments));
        Process process = new ProcessBuilder(command).directory(folder.toFile()).redirectErrorStream(true).start();
        String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8).strip();
        if (process.waitFor() != 0) {
            throw new IOException("git " + String.join(" ", arguments) + " failed: " + output);
        }
        return output;
    }

    private ProjectRecord theEnginesRecord(String engineFolder) {
        return JawataEngine.projectRecordFor(new FakeHost(scratch.resolve(engineFolder), Map.of("jawata.plans.folder", plans.toString())));
    }

    @Test
    @DisplayName("(1) a corrupt project-control.json in the plans folder: the engine's record and its snapshot both say it could not be read and was kept as .corrupt")
    void theSentenceSurvivesTheEnginesPath() throws IOException {
        Files.writeString(plans.resolve("project-control.json"), A_SPRINT_WITH_AN_UNKNOWN_STANDING);

        ProjectRecord record = theEnginesRecord("engine");

        JsonNode snapshot = ProjectSnapshot.of(record);
        assertAll(
            () -> assertEquals(CORRUPT_SENTENCE, record.fileState()),
            () -> assertEquals(CORRUPT_SENTENCE, snapshot.path("fileState").asText(), "the snapshot's fileState"),
            () -> assertTrue(Files.exists(plans.resolve("project-control.json.corrupt")), "the corrupt file is kept"));
    }

    @Test
    @DisplayName("(2) the git publisher is still wired for that plans folder: a stage added to the record lands on the bare upstream")
    void theGitPublisherIsStillWired() throws Exception {
        Files.writeString(plans.resolve("project-control.json"), A_SPRINT_WITH_AN_UNKNOWN_STANDING);
        ProjectRecord record = theEnginesRecord("engine");

        record.addSprint("28i").addStage("1.4", "", "Zeta title", "from the plan", "", false, "");

        String onTheRemote = git(bare, "show", "main:project-control.json");
        assertAll(
            () -> assertEquals("pushed", record.pushState()),
            () -> assertTrue(onTheRemote.contains("Zeta title"), onTheRemote),
            () -> assertEquals(git(plans, "rev-parse", "HEAD"), git(bare, "rev-parse", "main")));
    }

    @Test
    @DisplayName("(3) sprint_add through the project tool is not refused for that record, and the sprint's folder is made")
    void sprintAddIsNotRefused() throws IOException {
        Files.writeString(plans.resolve("project-control.json"), A_SPRINT_WITH_AN_UNKNOWN_STANDING);
        ProjectRecord record = theEnginesRecord("engine");

        ToolResponse answer = new ProjectTool(() -> null, null, record).execute(JSON.readTree("{\"action\":\"sprint_add\",\"name\":\"28j\"}"));

        assertAll(
            () -> assertTrue(answer.isSuccess(), String.valueOf(answer.getError())),
            () -> assertTrue(Files.isRegularFile(plans.resolve("28j/spec.md")), "the sprint's folder is made"),
            () -> assertTrue(record.sprint("28j").isPresent(), "the sprint is entered"));
    }

    @Test
    @DisplayName("(4a) a plans folder with a good file still reads 'plans folder'")
    void aGoodFileStillReadsPlansFolder() throws IOException {
        theEnginesRecord("engine").addSprint("28a");

        ProjectRecord back = theEnginesRecord("engine2");

        assertAll(
            () -> assertEquals("plans folder", back.fileState()),
            () -> assertEquals("plans folder", ProjectSnapshot.of(back).path("fileState").asText()),
            () -> assertTrue(back.sprint("28a").isPresent(), "the sprint is restored"));
    }

    @Test
    @DisplayName("(4b) a second corrupt file is kept as .corrupt.2, and the engine's record says so")
    void aSecondCorruptFileIsNamedToo() throws IOException {
        Files.writeString(plans.resolve("project-control.json"), A_SPRINT_WITH_AN_UNKNOWN_STANDING);
        theEnginesRecord("engine");
        Files.writeString(plans.resolve("project-control.json"), ANOTHER_CORRUPT_TEXT);

        ProjectRecord record = theEnginesRecord("engine2");

        assertAll(
            () -> assertEquals(CORRUPT_SENTENCE + ".2", record.fileState()),
            () -> assertEquals(CORRUPT_SENTENCE + ".2", ProjectSnapshot.of(record).path("fileState").asText()),
            () -> assertFalse(Files.notExists(plans.resolve("project-control.json.corrupt.2")), "the second file is kept"));
    }
}
