package org.jawata.mcp.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.jawata.mcp.execution.HireRegistry;
import org.jawata.mcp.learn.PlanLedger;
import org.jawata.mcp.models.CallerIdentity;
import org.jawata.mcp.models.ToolResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * 28h-bugfixes 2b_1 item 7: git(action="bump") runs the repository's own build/bump-version.sh with the version, edits no file itself,
 * and answers the exit code, the last lines of its output and the files it changed. Each test runs on a scratch repository in its own
 * temp folder; the script is a stand-in the test writes there, never the real build/bump-version.sh.
 */
class GitToolBumpTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @TempDir
    Path work;

    private Path repo;
    private GitTool git;

    private static String run(Path dir, String... command) throws IOException, InterruptedException {
        List<String> line = new java.util.ArrayList<>(List.of("git", "-C", dir.toString()));
        line.addAll(List.of(command));
        Process process = new ProcessBuilder(line).redirectErrorStream(true).start();
        String out = new String(process.getInputStream().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        assertEquals(0, process.waitFor(), String.join(" ", line) + ": " + out);
        return out.strip();
    }

    @BeforeEach
    void aRepositoryWithOneCommit() throws Exception {
        repo = Files.createDirectories(work.resolve("repo"));
        run(repo, "init", "-q", "-b", "main");
        run(repo, "config", "user.name", "Person");
        run(repo, "config", "user.email", "person@example.invalid");
        // the tests compare file text byte for byte, and Git for Windows would rewrite line endings
        run(repo, "config", "core.autocrlf", "false");
        Files.writeString(repo.resolve("a.txt"), "one\n");
        run(repo, "add", "a.txt");
        run(repo, "commit", "-q", "-m", "start");
        git = new GitTool(new PlanLedger());
    }

    /** Writes the stand-in build/bump-version.sh with the given body and commits it, so only what the script writes shows as changed. */
    private void stand(String body) throws Exception {
        Files.createDirectories(repo.resolve("build"));
        Files.writeString(repo.resolve("build/bump-version.sh"), "#!/usr/bin/env bash\n" + body + "\n");
        run(repo, "add", "build/bump-version.sh");
        run(repo, "commit", "-q", "-m", "the stand-in script");
    }

    private ToolResponse bump(Path folder, String version) {
        ObjectNode arguments = JSON.createObjectNode().put("action", "bump").put("folder", folder.toString());
        if (version != null) {
            arguments.put("version", version);
        }
        return git.execute(arguments);
    }

    /** The data of a successful answer; a refusal fails here with its own message. */
    private static Map<?, ?> dataOf(ToolResponse answer) {
        assertTrue(answer.isSuccess(), String.valueOf(answer.getError()));
        return (Map<?, ?>) answer.getData();
    }

    @Test
    @DisplayName("28h-bugfixes 2b_1 item 7: bump runs the repository's script with the version, answers exit 0, its output and the files it changed")
    void aBumpRunsTheScriptInTheRepository() throws Exception {
        stand("echo \"bumped to $1\"\nprintf '%s\\n' \"$1\" > VERSION");

        Map<?, ?> data = dataOf(bump(repo, "1.2.4"));

        assertEquals(0, ((Number) data.get("exitCode")).intValue());
        assertTrue(String.valueOf(data.get("output")).contains("bumped to 1.2.4"), "the output lacks the script's line: " + data.get("output"));
        assertEquals(List.of("VERSION"), data.get("changedFiles"));
        assertEquals("1.2.4", Files.readString(repo.resolve("VERSION")).strip());
    }

    @Test
    @DisplayName("28h-bugfixes 2b_1 item 7: bump from a folder inside the repository runs the same script in the repository's top folder")
    void aBumpFromAFolderInsideTheRepositoryRunsTheSameScript() throws Exception {
        stand("echo \"bumped to $1\"\nprintf '%s\\n' \"$1\" > VERSION");
        Files.createDirectories(repo.resolve("sub"));

        Map<?, ?> data = dataOf(bump(repo.resolve("sub"), "1.2.4"));

        assertEquals(List.of("VERSION"), data.get("changedFiles"));
        assertEquals("1.2.4", Files.readString(repo.resolve("VERSION")).strip());
    }

    @Test
    @DisplayName("28h-bugfixes 2b_1 item 7: a script that prints more than 20 lines leaves only its last 20 lines in the output")
    void aLongOutputKeepsItsLastTwentyLines() throws Exception {
        stand("for i in $(seq 1 25); do echo \"line$i\"; done\nprintf '%s\\n' \"$1\" > VERSION");

        String output = String.valueOf(dataOf(bump(repo, "1.2.4")).get("output"));
        String[] lines = output.split("\n");

        assertEquals(20, lines.length, "the output is not 20 lines: " + output);
        assertEquals("line6", lines[0]);
        assertEquals("line25", lines[19]);
    }

    @Test
    @DisplayName("28h-bugfixes 2b_1 item 7: a script that changes nothing answers success with no changed files")
    void aScriptThatChangesNothingListsNoFiles() throws Exception {
        stand("echo \"nothing to change\"");

        assertEquals(List.of(), dataOf(bump(repo, "1.2.4")).get("changedFiles"));
    }

    @Test
    @DisplayName("28h-bugfixes 2b_1 item 7: a repository without build/bump-version.sh is refused INVALID_PARAMETER on folder, naming the script, and nothing changes")
    void aRepositoryWithoutTheScriptIsRefused() throws Exception {
        ToolResponse answer = bump(repo, "1.2.4");

        assertFalse(answer.isSuccess(), "a repository with no script was bumped");
        assertEquals("INVALID_PARAMETER", answer.getError().getCode());
        assertTrue(answer.getError().getMessage().contains("build/bump-version.sh"), answer.getError().getMessage());
        assertEquals("", run(repo, "status", "--porcelain"), "a file changed");
    }

    @Test
    @DisplayName("28h-bugfixes 2b_1 item 7: a malformed or absent version is refused INVALID_PARAMETER on version before the script runs")
    void aMalformedVersionIsRefusedBeforeTheScriptRuns() throws Exception {
        stand("touch ran\nprintf '%s\\n' \"$1\" > VERSION");

        for (String version : Arrays.asList("1.2", "v1.2.3", "1.2.3-rc1", "", null)) {
            ToolResponse answer = bump(repo, version);
            String label = "version \"" + version + "\"";
            assertFalse(answer.isSuccess(), label + " was accepted");
            assertEquals("INVALID_PARAMETER", answer.getError().getCode(), label);
            assertTrue(answer.getError().getMessage().contains("version"), label + ": " + answer.getError().getMessage());
            assertFalse(Files.exists(repo.resolve("ran")), label + " ran the script");
        }
    }

    @Test
    @DisplayName("28h-bugfixes 2b_1 item 7: a script that exits 3 answers BUMP_FAILED naming the exit code and the script's last line")
    void aFailingScriptAnswersBumpFailed() throws Exception {
        stand("echo \"step one\"\necho \"the last line\"\nexit 3");

        ToolResponse answer = bump(repo, "1.2.4");

        assertFalse(answer.isSuccess(), "a failing script was reported as a success");
        assertEquals("BUMP_FAILED", answer.getError().getCode());
        assertTrue(answer.getError().getMessage().contains("ended with exit code 3"), answer.getError().getMessage());
        assertTrue(answer.getError().getMessage().contains("the last line"), answer.getError().getMessage());
    }

    @Test
    @DisplayName("28i I4d2 (was 28h-bugfixes 2b_1 item 7): a hire of the developer seat is not refused bump by its seat; the bump is answered by its own outcome: the script runs and the bump succeeds")
    void aDeveloperHireIsNotRefusedBumpBySeat() throws Exception {
        stand("touch ran\nprintf '%s\\n' \"$1\" > VERSION");

        ToolResponse answer;
        try (HireRegistry.Registration running = HireRegistry.shared().begin("developer", "item 7 developer asks to bump", "", "", Optional.empty())) {
            HireRegistry.shared().planOpened("i7-developer");
            answer = CallerIdentity.supplied("i7-developer").speaking(() -> bump(repo, "1.2.4"));
        }

        assertTrue(answer.isSuccess(), "a developer hire's bump was refused: " + (answer.isSuccess() ? "" : answer.getError().getCode() + " " + answer.getError().getMessage()));
        assertTrue(Files.exists(repo.resolve("ran")), "the script did not run for a caller its seat does not refuse");
        assertEquals("1.2.4", Files.readString(repo.resolve("VERSION")).strip());
    }

    @Test
    @DisplayName("28h-bugfixes 2b_1 item 7: a hire of the pm seat may bump, as it may commit")
    void aPmHireMayBump() throws Exception {
        stand("printf '%s\\n' \"$1\" > VERSION");

        ToolResponse answer;
        try (HireRegistry.Registration running = HireRegistry.shared().begin("pm", "item 7 pm bumps", "", "", Optional.empty())) {
            HireRegistry.shared().planOpened("i7-pm");
            answer = CallerIdentity.supplied("i7-pm").speaking(() -> bump(repo, "1.2.4"));
        }

        assertEquals(List.of("VERSION"), dataOf(answer).get("changedFiles"));
    }

    @Test
    @DisplayName("28h-bugfixes 2b_1 item 7: a hire of the main seat may bump, and is not refused SEAT_NOT_ALLOWED")
    void aMainHireMayBump() throws Exception {
        stand("printf '%s\\n' \"$1\" > VERSION");

        ToolResponse answer;
        try (HireRegistry.Registration running = HireRegistry.shared().begin("main", "item 7 main bumps", "", "", Optional.empty())) {
            HireRegistry.shared().planOpened("i7-main");
            answer = CallerIdentity.supplied("i7-main").speaking(() -> bump(repo, "1.2.4"));
        }

        assertEquals(List.of("VERSION"), dataOf(answer).get("changedFiles"));
        assertEquals("1.2.4", Files.readString(repo.resolve("VERSION")).strip());
    }

    @Test
    @DisplayName("28h-bugfixes 2b_1 item 7: a caller with no seat may bump")
    void aCallerWithNoSeatMayBump() throws Exception {
        stand("printf '%s\\n' \"$1\" > VERSION");

        assertEquals(List.of("VERSION"), dataOf(bump(repo, "1.2.4")).get("changedFiles"));
    }

    @Test
    @DisplayName("28h-bugfixes 2b_1 item 7 CONTROL: commit without a plan id is still refused INVALID_PARAMETER, and release without the person's word is still refused NO_RELEASE_WORD")
    void commitAndReleaseAnswerAsBefore() throws Exception {
        ToolResponse commit = git.execute(JSON.createObjectNode().put("action", "commit").put("folder", repo.toString()));
        ToolResponse release = new PublishTool("gh").execute(JSON.createObjectNode().put("action", "release").put("folder", repo.toString())
            .put("tag", "v9.9.9").put("notes", "notes"));

        assertFalse(commit.isSuccess());
        assertEquals("INVALID_PARAMETER", commit.getError().getCode());
        assertFalse(release.isSuccess());
        assertEquals("NO_RELEASE_WORD", release.getError().getCode());
    }

    @Test
    @DisplayName("28h-bugfixes 2b_1 item 7 CONTROL: an unknown action names the git tool's fourteen actions, bump among them")
    void anUnknownActionNamesTheGitToolsFourteenActions() throws Exception {
        ToolResponse answer = git.execute(JSON.createObjectNode().put("action", "nope").put("folder", repo.toString()));

        assertFalse(answer.isSuccess());
        assertTrue(answer.getError().getMessage().contains("action must be one of commit, discard, bump, fetch, merge, merge_abort, ci_runs, ci_log, latest_release, issue_create, issue_comment, issue_close, pr_create, pr_comment, pr_close"), answer.getError().getMessage());
    }
}
