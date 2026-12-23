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
 * 28hb-65 (M1): a file a hire reported changed and that a discard then removed is neither on disk nor in HEAD, so a commit of that plan
 * must leave it out instead of failing on it. A file the hire deleted itself, tracked and absent on disk, is still a change and is
 * committed as a deletion.
 */
class GitToolDiscardedFileCommitTest {

    private static final ObjectMapper JSON = new ObjectMapper();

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

    /** A hire whose one step passed and whose answer reports these changes; the hire is recorded as writing each file. */
    private String passedHire(ObjectNode... changes) {
        PlanId plan = ledger.open(List.of(new GatedStep(0, "compile_workspace", JSON.createObjectNode())));
        ledger.advanceIfGatePassed(plan, new GateOutcome("compile_workspace", JSON.createObjectNode(), 0, true));
        ObjectNode answer = JSON.createObjectNode().put("plan", plan.toString()).put("cleanExit", true);
        var changedFiles = answer.putArray("changedFiles");
        var carried = answer.putArray("changes");
        List<String> written = new ArrayList<>();
        for (ObjectNode change : changes) {
            String path = change.get("path").asText();
            changedFiles.add(path);
            carried.add(change);
            written.add(repo.resolve(path).toString());
        }
        HireRegistry.shared().record("developer", "brief for " + plan, answer);
        WrittenFiles.shared().record(plan.toString(), written);
        return plan.toString();
    }

    /** One entry of a hire's answer under `changes`: oldText and newText may be null. */
    private static ObjectNode change(String path, String oldText, String newText, boolean cleanBefore) {
        return JSON.createObjectNode().put("path", path).put("oldText", oldText).put("newText", newText).put("cleanBefore", cleanBefore);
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

    private ToolResponse commit(String plan) {
        return git.execute(JSON.createObjectNode().put("action", "commit").put("folder", repo.toString()).put("planId", plan)
            .put("message", "Step 1"));
    }

    @Test
    @DisplayName("28hb-65 (M1) (a): a file the hire reported and a discard then removed is left out of the commit, and the other new file is committed alone")
    void aFileDiscardedBeforeTheCommitIsLeftOutAndTheOtherIsCommitted() throws Exception {
        Files.writeString(repo.resolve("kept.txt"), "kept\n");
        Files.writeString(repo.resolve("thrown.txt"), "thrown\n");
        String plan = passedHire(change("kept.txt", null, "kept\n", true), change("thrown.txt", null, "thrown\n", true));
        String caller = "discard-m1a-" + System.nanoTime();
        HireRegistry.shared().startedBy(plan, caller);
        ToolResponse put = discard(caller, plan, "thrown.txt");
        assertTrue(put.isSuccess(), String.valueOf(put.getError()));
        assertFalse(Files.exists(repo.resolve("thrown.txt")), "the discard did not remove the file the hire created");

        ToolResponse answer = commit(plan);

        assertTrue(answer.isSuccess(), String.valueOf(answer.getError()));
        assertEquals("kept.txt", run(repo, "show", "--name-only", "--format=", "HEAD"), "the commit did not hold the kept file alone");
    }

    @Test
    @DisplayName("28hb-65 (M1) (b): CONTROL: a tracked file the hire deleted itself is still committed as a deletion")
    void aTrackedFileTheHireDeletedIsCommittedAsADeletion() throws Exception {
        Files.delete(repo.resolve("a.txt"));
        String plan = passedHire(change("a.txt", "one\n", null, true));

        ToolResponse answer = commit(plan);

        assertTrue(answer.isSuccess(), String.valueOf(answer.getError()));
        assertEquals("", run(repo, "ls-tree", "--name-only", "HEAD"), "the deletion of the tracked file was not committed");
    }

    @Test
    @DisplayName("28hb-324 (d): a by-plan commit whose hire deleted a tracked file that is already staged as deleted succeeds, and the tree is empty afterwards")
    void aDeletionTheHireAlreadyStagedIsCommittedAsADeletion() throws Exception {
        run(repo, "rm", "-q", "a.txt");
        String plan = passedHire(change("a.txt", "one\n", null, true));

        ToolResponse answer = commit(plan);

        assertTrue(answer.isSuccess(), String.valueOf(answer.getError()));
        assertEquals("", run(repo, "ls-tree", "--name-only", "HEAD"), "the staged deletion of the tracked file was not committed");
    }

    @Test
    @DisplayName("28hb-65 (M1) (c): a plan whose only reported file was discarded is refused with NOTHING_PRODUCED, and no commit is made")
    void aPlanWhoseOnlyFileWasDiscardedIsRefusedWithNothingProduced() throws Exception {
        Files.writeString(repo.resolve("new.txt"), "new\n");
        String plan = passedHire(change("new.txt", null, "new\n", true));
        String caller = "discard-m1c-" + System.nanoTime();
        HireRegistry.shared().startedBy(plan, caller);
        assertTrue(discard(caller, plan, "new.txt").isSuccess(), "the discard was refused");

        ToolResponse refused = commit(plan);

        assertFalse(refused.isSuccess(), "a commit was made for a plan whose only file was discarded");
        assertEquals("NOTHING_PRODUCED", refused.getError().getCode(), String.valueOf(refused.getError()));
        assertEquals("start", run(repo, "log", "-1", "--format=%s"), "a commit was made");
    }
}
