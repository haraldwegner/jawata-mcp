package org.jawata.mcp.tools;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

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
 * 28h-bugfixes B3a (architect F2): a discard puts a hire's file back, but the record of who wrote it
 * still names that hire, so the next hire that writes the same file is held back from its own commit.
 * The fixture is the one of GitToolDiscardedFileCommitTest.
 */
class GitToolDiscardThenOtherHireCommitTest {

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
        return passedHire(true, changes);
    }

    /** As passedHire; with recordWrites false the hire is recorded as writing none of the files (a write its own editor made without a record). */
    private String passedHire(boolean recordWrites, ObjectNode... changes) {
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
        if (recordWrites) {
            WrittenFiles.shared().record(plan.toString(), written);
        }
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
    @DisplayName("28h-B3a CONTROL: a file both hires recorded, one discarded, is committed by the next hire that writes it")
    @SuppressWarnings("unchecked")
    void aFileBothHiresRecordedIsCommittedByTheNextHire() throws Exception {
        Files.writeString(repo.resolve("shared.txt"), "from A\n");
        String planA = passedHire(change("shared.txt", null, "from A\n", true));
        String callerA = "discard-b3a-" + System.nanoTime();
        HireRegistry.shared().startedBy(planA, callerA);
        assertTrue(discard(callerA, planA, "shared.txt").isSuccess(), "the discard was refused");
        assertFalse(Files.exists(repo.resolve("shared.txt")), "the discard did not remove the file the hire created");

        Files.writeString(repo.resolve("shared.txt"), "from B\n");
        String planB = passedHire(change("shared.txt", null, "from B\n", true));
        ToolResponse answer = commit(planB);

        assertTrue(answer.isSuccess(), String.valueOf(answer.getError()));
        Map<String, Object> data = (Map<String, Object>) answer.getData();
        assertAll(
            () -> assertEquals("shared.txt", run(repo, "show", "--name-only", "--format=", "HEAD"),
                "the commit of the next hire did not hold the file it wrote"),
            () -> assertNull(data.get("leftOut"),
                "the file was left out as written by the hire that discarded it: " + data));
    }

    @Test
    @DisplayName("28h-B3a (a): a file a hire wrote and then discarded is not held against the next hire whose own write nobody recorded: that hire's commit holds it, and leftOut names no hire")
    @SuppressWarnings("unchecked")
    void aFileADiscardedHireWroteIsCommittedByTheNextHireWhoseWriteNobodyRecorded() throws Exception {
        Files.writeString(repo.resolve("shared.txt"), "from A\n");
        String planA = passedHire(change("shared.txt", null, "from A\n", true));
        String callerA = "discard-b3a-a-" + System.nanoTime();
        HireRegistry.shared().startedBy(planA, callerA);
        assertTrue(discard(callerA, planA, "shared.txt").isSuccess(), "the discard was refused");
        assertFalse(Files.exists(repo.resolve("shared.txt")), "the discard did not remove the file the hire created");

        Files.writeString(repo.resolve("shared.txt"), "from B\n");
        String planB = passedHire(false, change("shared.txt", null, "from B\n", true));
        ToolResponse answer = commit(planB);

        assertTrue(answer.isSuccess(), String.valueOf(answer.getError()));
        Map<String, Object> data = (Map<String, Object>) answer.getData();
        assertAll(
            () -> assertEquals("shared.txt", run(repo, "show", "--name-only", "--format=", "HEAD"),
                "the commit of the next hire did not hold the file it wrote"),
            () -> assertNull(data.get("leftOut"),
                "the file was left out as written by the hire that discarded it: " + data));
    }

    @Test
    @DisplayName("28h-B3a (b): CONTROL: a file the hire wrote and did not discard stays recorded for that hire")
    void aFileNotDiscardedStaysRecordedForItsHire() throws Exception {
        Files.writeString(repo.resolve("keep.txt"), "keep\n");
        Files.writeString(repo.resolve("gone.txt"), "gone\n");
        String planA = passedHire(change("keep.txt", null, "keep\n", true), change("gone.txt", null, "gone\n", true));
        String callerA = "discard-b3a-b-" + System.nanoTime();
        HireRegistry.shared().startedBy(planA, callerA);
        assertTrue(discard(callerA, planA, "gone.txt").isSuccess(), "the discard was refused");

        // the record keeps a path with forward slashes on every system, so on Windows the native spelling is never in it
        assertTrue(WrittenFiles.shared().writtenBy(planA).contains(repo.resolve("keep.txt").toString().replace('\\', '/')),
            "the file the discard did not name is no longer recorded for its hire");
    }

    @Test
    @DisplayName("28h-B3a (c): forget removes a file from one plan's record, absolute and relative alike, and leaves another plan's record of it and an unknown plan alone")
    void forgetRemovesOnlyThatPlansRecordOfTheFile() {
        WrittenFiles written = new WrittenFiles();
        String absolute = repo.resolve("x.txt").toString();
        written.record("A", List.of(absolute, "x.txt"));
        written.record("B", List.of(absolute));
        // as the record keeps it: forward slashes on every system
        String kept = absolute.replace('\\', '/');

        written.forget("A", repo, "x.txt");

        assertAll(
            () -> assertTrue(written.writtenBy("A").isEmpty(),
                "A's records of x.txt, absolute and relative, must both be forgotten: " + written.writtenBy("A")),
            () -> assertEquals(Set.of(kept), written.writtenBy("B"),
                "another plan's record of the same file must stay"));

        written.forget("unknown", repo, "x.txt");
        written.forget(null, repo, "x.txt");
        assertEquals(Set.of(kept), written.writtenBy("B"), "an unknown or null plan id must change nothing");
    }
}
