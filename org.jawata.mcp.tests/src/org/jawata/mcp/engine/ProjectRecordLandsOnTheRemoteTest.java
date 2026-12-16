package org.jawata.mcp.engine;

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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 1.3 part B2b, the wiring: the engine's project record of a workspace whose plans folder was handed over, and that is inside a git work tree,
 * lands each change on the remote; with no plans folder, or a folder that is no git repository, it publishes nothing. Every repository is
 * made inside the test.
 */
class ProjectRecordLandsOnTheRemoteTest {

    private static final String NOT_HANDED_OVER = "not published: no plans repository handed over";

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

    @Test
    @DisplayName("with the plans folder handed over and inside a git work tree, a stage added to the engine's record lands in the changed project-control.json on the remote, and the push state reads pushed")
    void aStageLandsOnTheRemote() throws Exception {
        FakeHost host = new FakeHost(scratch.resolve("engine"), Map.of("jawata.plans.folder", plans.toString()));
        ProjectRecord record = JawataEngine.projectRecordFor(host);

        record.addSprint("28i").addStage("1.4", "", "Zeta title", "from the plan", "", false, "");

        assertEquals("plans folder", record.fileState());
        assertEquals("pushed", record.pushState());
        String onTheRemote = git(bare, "show", "main:project-control.json");
        assertTrue(onTheRemote.contains("Zeta title"), onTheRemote);
        assertEquals("project-control.json", git(bare, "show", "--name-only", "--format=", "main"));
        assertEquals(git(plans, "rev-parse", "HEAD"), git(bare, "rev-parse", "main"));
    }

    @Test
    @DisplayName("with no plans folder handed over, nothing is committed or pushed and the push state reads that no plans repository was handed over")
    void withNoPlansFolderNothingIsPublished() throws Exception {
        FakeHost host = new FakeHost(scratch.resolve("engine"), Map.of());
        ProjectRecord record = JawataEngine.projectRecordFor(host);

        record.addSprint("28i").addStage("1.4", "", "Zeta title", "from the plan", "", false, "");

        assertEquals(NOT_HANDED_OVER, record.pushState());
        assertEquals("1", git(plans, "rev-list", "--count", "HEAD"));
        assertEquals("1", git(bare, "rev-list", "--count", "main"));
        assertFalse(Files.exists(plans.resolve("project-control.json")));
    }

    @Test
    @DisplayName("with a plans folder that is no git repository, the record is kept there but nothing is committed or pushed and the push state reads that no plans repository was handed over")
    void aFolderThatIsNoRepositoryPublishesNothing() throws Exception {
        Path alone = scratch.resolve("alone");
        Files.createDirectories(alone);
        FakeHost host = new FakeHost(scratch.resolve("engine"), Map.of("jawata.plans.folder", alone.toString()));
        ProjectRecord record = JawataEngine.projectRecordFor(host);

        record.addSprint("28i").addStage("1.4", "", "Zeta title", "from the plan", "", false, "");

        assertEquals("plans folder", record.fileState());
        assertEquals(NOT_HANDED_OVER, record.pushState());
        assertTrue(Files.readString(alone.resolve("project-control.json")).contains("Zeta title"));
        assertFalse(Files.exists(alone.resolve(".git")));
        assertEquals("1", git(bare, "rev-list", "--count", "main"));
    }

    @Test
    @DisplayName("28i R1.1 E7: the engine's record started with no plans folder; after his command names a folder inside a git work tree, the move and each later change land on that folder's remote")
    void afterHisCommandTheRecordLandsInTheNamedFoldersRepository() throws Exception {
        FakeHost host = new FakeHost(scratch.resolve("engine"), Map.of());
        ProjectRecord record = JawataEngine.projectRecordFor(host);
        record.addSprint("28i");

        com.fasterxml.jackson.databind.JsonNode answer = record.command(org.jawata.mcp.agent.Channel.HOST, "use_plans_folder",
            new com.fasterxml.jackson.databind.ObjectMapper().createObjectNode().put("path", plans.toString()));
        String commitsAfterTheMove = git(bare, "rev-list", "--count", "main");
        record.addSprint("28i").addStage("1.4", "", "Zeta title", "from the plan", "", false, "");

        assertTrue(answer.path("ok").asBoolean(), answer.toString());
        assertEquals("2", commitsAfterTheMove, "the move itself is one commit on the named folder's remote");
        assertEquals("pushed", record.pushState());
        assertTrue(git(bare, "show", "main:project-control.json").contains("Zeta title"), "the change after the move is on the remote");
        assertEquals(git(plans, "rev-parse", "HEAD"), git(bare, "rev-parse", "main"));
    }

    @Test
    @DisplayName("28i R1.1 E7: after his command moved the record out of the repository into a folder that is none, nothing more is committed in the old repository and the push state reads that no plans repository was handed over")
    void afterAMoveOutOfTheRepositoryNothingMoreIsCommittedThere() throws Exception {
        Path alone = Files.createDirectories(scratch.resolve("alone"));
        FakeHost host = new FakeHost(scratch.resolve("engine"), Map.of("jawata.plans.folder", plans.toString()));
        ProjectRecord record = JawataEngine.projectRecordFor(host);
        record.addSprint("28i");
        String commitsBefore = git(bare, "rev-list", "--count", "main");

        com.fasterxml.jackson.databind.JsonNode answer = record.command(org.jawata.mcp.agent.Channel.HOST, "use_plans_folder",
            new com.fasterxml.jackson.databind.ObjectMapper().createObjectNode().put("path", alone.toString()));
        record.addSprint("28j");

        assertTrue(answer.path("ok").asBoolean(), answer.toString());
        assertEquals("2", commitsBefore, "the CONTROL: the sprint entered before the move was committed in the repository");
        assertEquals(commitsBefore, git(bare, "rev-list", "--count", "main"), "a change after the move was committed in the old repository");
        assertEquals(commitsBefore, git(plans, "rev-list", "--count", "HEAD"), "a change after the move was committed in the old work tree");
        assertEquals(NOT_HANDED_OVER, record.pushState());
        assertTrue(Files.readString(alone.resolve("project-control.json")).contains("28j"), "the change after the move is in the named folder's file");
    }
}
