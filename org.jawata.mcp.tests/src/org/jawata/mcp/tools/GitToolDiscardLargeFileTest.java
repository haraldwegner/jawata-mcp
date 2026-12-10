package org.jawata.mcp.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.jawata.mcp.execution.HireRegistry;
import org.jawata.mcp.execution.WrittenFiles;
import org.jawata.mcp.learn.GatedStep;
import org.jawata.mcp.learn.PlanLedger;
import org.jawata.mcp.models.CallerIdentity;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.mcp.step.GateOutcome;
import org.jawata.mcp.step.PlanId;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * 28hb-224 (piece B2a): red tests for the git discard of a large file (over 20_000 characters) that a hire's answer lists under
 * {@code changesOmitted}. The answer's {@code changesOmittedFiles} rows carry the facts that let discard decide such a file by its
 * blob id; these tests pin the decisions that discard must make from them.
 */
class GitToolDiscardLargeFileTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final int LARGE = 25_000;

    @TempDir
    Path work;

    private Path repo;
    private PlanLedger ledger;
    private GitTool git;

    private static String run(Path dir, String... command) throws IOException, InterruptedException {
        List<String> line = new ArrayList<>(List.of("git", "-C", dir.toString()));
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
        run(repo, "config", "core.autocrlf", "false");
        Files.writeString(repo.resolve("a.txt"), "one\n");
        run(repo, "add", "a.txt");
        run(repo, "commit", "-q", "-m", "start");
        ledger = new PlanLedger();
        git = new GitTool(ledger);
    }

    /** A text of the large size, made of one character. */
    private static String large(char c) {
        return String.valueOf(c).repeat(LARGE);
    }

    /** A large file tracked at HEAD with the given text. */
    private void commitLarge(String path, String text) throws Exception {
        Files.writeString(repo.resolve(path), text);
        run(repo, "add", path);
        run(repo, "commit", "-q", "-m", "large " + path);
    }

    /** The blob id git gives the file as it lies on disk now. */
    private String blobOf(String path) throws IOException, InterruptedException {
        return run(repo, "hash-object", "--", path);
    }

    /** One row of the answer's changesOmittedFiles. */
    private static ObjectNode row(String path, boolean cleanBefore, boolean createdByRun, String blobAfter) {
        return JSON.createObjectNode().put("path", path).put("cleanBefore", cleanBefore).put("createdByRun", createdByRun)
            .put("blobAfter", blobAfter);
    }

    /**
     * A hire that passed its one step and whose answer lists the named files under changesOmitted, with the given rows under
     * changesOmittedFiles; the hire is recorded as writing each file and as started by the caller.
     */
    private String hireAnswer(String caller, List<String> omitted, ObjectNode... rows) {
        PlanId plan = ledger.open(List.of(new GatedStep(0, "compile_workspace", JSON.createObjectNode())));
        ledger.advanceIfGatePassed(plan, new GateOutcome("compile_workspace", JSON.createObjectNode(), 0, true));
        ObjectNode answer = JSON.createObjectNode().put("plan", plan.toString()).put("cleanExit", true);
        var changedFiles = answer.putArray("changedFiles");
        answer.putArray("changes");
        var left = answer.putArray("changesOmitted");
        var leftRows = answer.putArray("changesOmittedFiles");
        List<String> written = new ArrayList<>();
        for (String file : omitted) {
            changedFiles.add(file);
            left.add(file);
            written.add(repo.resolve(file).toString());
        }
        for (ObjectNode each : rows) {
            leftRows.add(each);
        }
        HireRegistry.shared().record("developer", "brief for " + plan, answer);
        WrittenFiles.shared().record(plan.toString(), written);
        HireRegistry.shared().startedBy(plan.toString(), caller);
        return plan.toString();
    }

    /** The discard call the hire's caller makes for the named files of a plan. */
    private ToolResponse discard(String caller, String plan, String... files) {
        ObjectNode arguments = JSON.createObjectNode().put("action", "discard").put("folder", repo.toString()).put("planId", plan);
        var named = arguments.putArray("files");
        for (String file : files) {
            named.add(file);
        }
        return CallerIdentity.supplied(caller).speaking(() -> git.execute(arguments));
    }

    /** The strings a successful answer holds under a key; a refusal fails here with its own message. */
    private static List<String> listed(ToolResponse answer, String key) {
        assertTrue(answer.isSuccess(), String.valueOf(answer.getError()));
        Object value = ((java.util.Map<?, ?>) answer.getData()).get(key);
        return ((List<?>) value).stream().map(String::valueOf).toList();
    }

    @Test
    @DisplayName("LF-1 a tracked large file, clean before and rewritten by the hire: discard answers thrownAway naming it, and the file holds HEAD's text again")
    void lf1CleanTrackedLargeFileRewrittenByTheHireIsThrownAway() throws Exception {
        String caller = "lf-1-" + System.nanoTime();
        commitLarge("big.txt", large('h'));
        Files.writeString(repo.resolve("big.txt"), large('w'));
        String plan = hireAnswer(caller, List.of("big.txt"), row("big.txt", true, false, blobOf("big.txt")));

        ToolResponse answer = discard(caller, plan, "big.txt");

        assertEquals(List.of("big.txt"), listed(answer, "thrownAway"));
        assertEquals(large('h'), Files.readString(repo.resolve("big.txt")), "the file was not put back to HEAD's text");
    }

    @Test
    @DisplayName("LF-2 a large file whose disk text differs from what the hire left: kept with a 'changed since the hire' reason, not 'too large', nothing thrown away, file unchanged")
    void lf2LargeFileChangedSinceTheHireIsKeptAndUnchanged() throws Exception {
        String caller = "lf-2-" + System.nanoTime();
        commitLarge("big.txt", large('h'));
        Files.writeString(repo.resolve("big.txt"), large('w'));
        String plan = hireAnswer(caller, List.of("big.txt"), row("big.txt", true, false, blobOf("big.txt")));
        Files.writeString(repo.resolve("big.txt"), large('x'));

        ToolResponse answer = discard(caller, plan, "big.txt");

        String kept = String.join("\n", listed(answer, "kept"));
        assertTrue(kept.contains("changed since the hire"), "the kept reason does not say the file changed since the hire: " + kept);
        assertFalse(kept.contains("too large"), "the kept reason still says too large: " + kept);
        assertEquals(List.of(), listed(answer, "thrownAway"));
        assertEquals(large('x'), Files.readString(repo.resolve("big.txt")), "the changed file was touched");
    }

    @Test
    @DisplayName("LF-3 a large file the hire created, untracked and clean before: discard answers thrownAway naming it, and the file is gone")
    void lf3LargeFileTheHireCreatedIsThrownAwayAndGone() throws Exception {
        String caller = "lf-3-" + System.nanoTime();
        Files.writeString(repo.resolve("big.txt"), large('n'));
        String plan = hireAnswer(caller, List.of("big.txt"), row("big.txt", true, true, blobOf("big.txt")));

        ToolResponse answer = discard(caller, plan, "big.txt");

        assertEquals(List.of("big.txt"), listed(answer, "thrownAway"));
        assertFalse(Files.exists(repo.resolve("big.txt")), "the file the hire created was not removed");
    }

    @Test
    @DisplayName("LF-4 a large file with changes in it before the hire ran: kept with the 'you had changes in it before the hire ran' reason, and the file on disk is unchanged")
    void lf4LargeFileWithChangesBeforeTheHireIsKeptAndUnchanged() throws Exception {
        String caller = "lf-4-" + System.nanoTime();
        commitLarge("big.txt", large('h'));
        Files.writeString(repo.resolve("big.txt"), large('w'));
        String plan = hireAnswer(caller, List.of("big.txt"), row("big.txt", false, false, blobOf("big.txt")));

        ToolResponse answer = discard(caller, plan, "big.txt");

        String kept = String.join("\n", listed(answer, "kept"));
        assertTrue(kept.contains("you had changes in it before the hire ran"), "the kept reason is not the before-the-hire one: " + kept);
        assertEquals(List.of(), listed(answer, "thrownAway"));
        assertEquals(large('w'), Files.readString(repo.resolve("big.txt")), "the file was touched although it had changes before the hire");
    }

    @Test
    @DisplayName("LF-5 control: a named omitted file with no changesOmittedFiles row is kept with the 'too large to compare' reason, and the file is unchanged")
    void lf5OmittedFileWithoutARowIsKeptAsTooLarge() throws Exception {
        String caller = "lf-5-" + System.nanoTime();
        commitLarge("big.txt", large('h'));
        Files.writeString(repo.resolve("big.txt"), large('w'));
        String plan = hireAnswer(caller, List.of("big.txt"));

        ToolResponse answer = discard(caller, plan, "big.txt");

        String kept = String.join("\n", listed(answer, "kept"));
        assertTrue(kept.contains("too large to compare"), "the kept reason is not the too-large one: " + kept);
        assertEquals(large('w'), Files.readString(repo.resolve("big.txt")), "the file was touched");
    }

    @Test
    @DisplayName("LF-6 control: the LF-1 arrangement discarded by a caller that did not issue the hire is refused NOT_YOUR_HIRE, and the large file is unchanged")
    void lf6LargeFileDiscardedByAStrangerCallerIsRefusedNotYourHire() throws Exception {
        String nanos = String.valueOf(System.nanoTime());
        commitLarge("big.txt", large('h'));
        Files.writeString(repo.resolve("big.txt"), large('w'));
        String plan = hireAnswer("lf-6-issuer-" + nanos, List.of("big.txt"), row("big.txt", true, false, blobOf("big.txt")));

        ToolResponse answer = discard("lf-6-stranger-" + nanos, plan, "big.txt");

        assertFalse(answer.isSuccess(), "a caller that did not issue the hire was not refused");
        assertEquals("NOT_YOUR_HIRE", answer.getError().getCode(), String.valueOf(answer.getError()));
        assertEquals(large('w'), Files.readString(repo.resolve("big.txt")), "the large file was changed by a stranger's discard");
    }

    @Test
    @DisplayName("LF-7 two large files named under changesOmitted, each with its own row: only the clean rewritten one is thrown away, the one with changes before the hire is kept and unchanged")
    void lf7TwoLargeFilesEachDecidedByItsOwnRow() throws Exception {
        String caller = "lf-7-" + System.nanoTime();
        commitLarge("a.big", large('h'));
        Files.writeString(repo.resolve("a.big"), large('w'));
        commitLarge("b.big", large('g'));
        Files.writeString(repo.resolve("b.big"), large('v'));
        String plan = hireAnswer(caller, List.of("a.big", "b.big"),
            row("a.big", true, false, blobOf("a.big")),
            row("b.big", false, false, blobOf("b.big")));

        ToolResponse answer = discard(caller, plan, "a.big", "b.big");

        assertEquals(List.of("a.big"), listed(answer, "thrownAway"), "the decision used the wrong file's row");
        String kept = String.join("\n", listed(answer, "kept"));
        assertTrue(kept.contains("b.big"), "b.big is not in kept: " + kept);
        assertTrue(kept.contains("you had changes in it before the hire ran"), "the kept reason for b.big is not the before-the-hire one: " + kept);
        assertEquals(large('v'), Files.readString(repo.resolve("b.big")), "b.big was touched although it had changes before the hire");
    }

    @Test
    @DisplayName("LF-8 a large file with a row whose blob matches disk but which is not tracked at HEAD: kept with the 'git could not put it back' reason, nothing thrown away, file unchanged")
    void lf8UntrackedLargeFileWithMatchingBlobIsKeptWhenGitCannotPutItBack() throws Exception {
        String caller = "lf-8-" + System.nanoTime();
        Files.writeString(repo.resolve("n.big"), large('u'));
        String plan = hireAnswer(caller, List.of("n.big"), row("n.big", true, false, blobOf("n.big")));

        ToolResponse answer = discard(caller, plan, "n.big");

        String kept = String.join("\n", listed(answer, "kept"));
        assertTrue(kept.contains("git could not put it back"), "the kept reason is not the git-could-not-put-it-back one: " + kept);
        assertEquals(List.of(), listed(answer, "thrownAway"));
        assertEquals(large('u'), Files.readString(repo.resolve("n.big")), "the untracked file was changed");
    }
}
