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
 * 28hb-220 (piece A): tests that kill four mutants of {@code GitTool#discard} that survived the 219 mutation run: the collection of
 * {@code changesOmitted}, the forgetting of a put-back file's record, the stranger filter, and the choice of the named files to put back.
 */
class GitToolDiscardMutantsTest {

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

    /** A hire whose one step passed and whose answer reports these changes and, under changesOmitted, these files; the hire is recorded as writing each. */
    private String passedHire(List<String> omitted, ObjectNode... changes) {
        PlanId plan = ledger.open(List.of(new GatedStep(0, "compile_workspace", JSON.createObjectNode())));
        ledger.advanceIfGatePassed(plan, new GateOutcome("compile_workspace", JSON.createObjectNode(), 0, true));
        ObjectNode answer = JSON.createObjectNode().put("plan", plan.toString()).put("cleanExit", true);
        var changedFiles = answer.putArray("changedFiles");
        var carried = answer.putArray("changes");
        var left = answer.putArray("changesOmitted");
        List<String> written = new ArrayList<>();
        for (ObjectNode change : changes) {
            String path = change.get("path").asText();
            changedFiles.add(path);
            carried.add(change);
            written.add(repo.resolve(path).toString());
        }
        for (String file : omitted) {
            changedFiles.add(file);
            left.add(file);
            written.add(repo.resolve(file).toString());
        }
        HireRegistry.shared().record("developer", "brief for " + plan, answer);
        WrittenFiles.shared().record(plan.toString(), written);
        return plan.toString();
    }

    /** One entry of a hire's answer under `changes`: oldText and newText may be null. */
    private static ObjectNode change(String path, String oldText, String newText, boolean cleanBefore) {
        return JSON.createObjectNode().put("path", path).put("oldText", oldText).put("newText", newText).put("cleanBefore", cleanBefore);
    }

    /** The discard call the hire's caller makes for the named files of a plan; the files array is empty when none is named. */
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

    /** The strings a successful answer holds under a key; a refusal fails here with its own message. */
    private static List<String> listed(ToolResponse answer, String key) {
        assertTrue(answer.isSuccess(), String.valueOf(answer.getError()));
        Object value = ((java.util.Map<?, ?>) answer.getData()).get(key);
        return ((List<?>) value).stream().map(String::valueOf).toList();
    }

    @Test
    @DisplayName("28hb-220 (M1): a named file that the plan's answer lists only under changesOmitted is not refused as a stranger; it is kept, with the reason")
    void aFileOnlyInChangesOmittedIsNotRefusedAsAStranger() throws Exception {
        Files.writeString(repo.resolve("a.txt"), "two\n");
        Files.writeString(repo.resolve("big.txt"), "very large\n");
        String plan = passedHire(List.of("big.txt"), change("a.txt", "one\n", "two\n", true));
        String caller = "discard-220-m1-" + System.nanoTime();
        HireRegistry.shared().startedBy(plan, caller);

        ToolResponse answer = discard(caller, plan, "big.txt");

        assertTrue(answer.isSuccess(), "the discard was refused: " + answer.getError());
        assertEquals(List.of("big.txt (too large to compare, put it back yourself)"), listed(answer, "kept"));
        assertEquals(List.of(), listed(answer, "thrownAway"));
    }

    @Test
    @DisplayName("28hb-220 (M2): the record of a file the plan created and a discard put back is forgotten, so the plan's next commit leaves it out and takes the other file alone")
    void theRecordOfADiscardedFileIsForgottenSoTheNextCommitLeavesItOut() throws Exception {
        Files.writeString(repo.resolve("kept.txt"), "kept\n");
        Files.writeString(repo.resolve("thrown.txt"), "thrown\n");
        String plan = passedHire(List.of(), change("kept.txt", null, "kept\n", true), change("thrown.txt", null, "thrown\n", true));
        String caller = "discard-220-m2-" + System.nanoTime();
        HireRegistry.shared().startedBy(plan, caller);
        Path top = Path.of(run(repo, "rev-parse", "--show-toplevel"));
        assertFalse(WrittenFiles.shared().writersOf(top, "thrown.txt").isEmpty(), "the set-up did not record the plan as writing the file");

        ToolResponse put = discard(caller, plan, "thrown.txt");

        assertTrue(put.isSuccess(), String.valueOf(put.getError()));
        assertFalse(Files.exists(repo.resolve("thrown.txt")), "the discard did not remove the file the plan created");
        assertEquals(java.util.Set.of(), WrittenFiles.shared().writersOf(top, "thrown.txt"), "the record of the discarded file was not forgotten");
        assertTrue(WrittenFiles.shared().writersOf(top, "kept.txt").contains(plan), "the record of the file that was not discarded was forgotten too");

        ToolResponse answer = commit(plan);

        assertTrue(answer.isSuccess(), String.valueOf(answer.getError()));
        assertEquals("kept.txt", run(repo, "show", "--name-only", "--format=", "HEAD"), "the commit did not hold the kept file alone");
    }

    @Test
    @DisplayName("28hb-220 (M3): a stranger among the named files refuses the whole discard with FILE_NOT_CHANGED_BY_PLAN, names the stranger, and puts nothing back")
    void aStrangerAmongTheNamedFilesRefusesTheWholeDiscardAndPutsNothingBack() throws Exception {
        Files.writeString(repo.resolve("a.txt"), "two\n");
        Files.writeString(repo.resolve("stranger.txt"), "not the plan's\n");
        String plan = passedHire(List.of(), change("a.txt", "one\n", "two\n", true));
        String caller = "discard-220-m3-" + System.nanoTime();
        HireRegistry.shared().startedBy(plan, caller);

        ToolResponse answer = discard(caller, plan, "a.txt", "stranger.txt");

        assertFalse(answer.isSuccess(), "a discard naming a stranger was not refused");
        assertEquals("FILE_NOT_CHANGED_BY_PLAN", answer.getError().getCode(), String.valueOf(answer.getError()));
        assertTrue(answer.getError().getMessage().contains("stranger.txt"), "the refusal does not name the stranger: " + answer.getError().getMessage());
        assertEquals("two\n", Files.readString(repo.resolve("a.txt")), "the plan's own file was put back although the discard was refused");
    }

    @Test
    @DisplayName("28hb-220 (M4): a discard that names one of the plan's two changed files puts back that one only")
    void aDiscardPutsBackOnlyTheNamedFileOfTwoTheStepChanged() throws Exception {
        Files.writeString(repo.resolve("b.txt"), "b\n");
        run(repo, "add", "b.txt");
        run(repo, "commit", "-q", "-m", "second");
        Files.writeString(repo.resolve("a.txt"), "two\n");
        Files.writeString(repo.resolve("b.txt"), "bb\n");
        String plan = passedHire(List.of(), change("a.txt", "one\n", "two\n", true), change("b.txt", "b\n", "bb\n", true));
        String caller = "discard-220-m4-" + System.nanoTime();
        HireRegistry.shared().startedBy(plan, caller);

        ToolResponse answer = discard(caller, plan, "a.txt");

        assertEquals(List.of("a.txt"), listed(answer, "thrownAway"));
        assertEquals("one\n", Files.readString(repo.resolve("a.txt")), "the named file was not put back");
        assertEquals("bb\n", Files.readString(repo.resolve("b.txt")), "a file the discard did not name was put back");
    }

    @Test
    @DisplayName("28hb-220 (extra): a discard whose files array is empty is refused INVALID_PARAMETER naming files")
    void aDiscardWithAnEmptyFilesArrayIsRefusedAsAnInvalidParameterNamingFiles() throws Exception {
        Files.writeString(repo.resolve("a.txt"), "two\n");
        String plan = passedHire(List.of(), change("a.txt", "one\n", "two\n", true));
        String caller = "discard-220-empty-" + System.nanoTime();
        HireRegistry.shared().startedBy(plan, caller);

        ToolResponse answer = discard(caller, plan);

        assertFalse(answer.isSuccess(), "a discard naming no file was not refused");
        assertEquals("INVALID_PARAMETER", answer.getError().getCode(), String.valueOf(answer.getError()));
        assertTrue(answer.getError().getMessage().contains("files"), "the refusal does not name files: " + answer.getError().getMessage());
        assertEquals("two\n", Files.readString(repo.resolve("a.txt")), "a file was put back although nothing was named");
    }

    @Test
    @DisplayName("28hb-220 (C1): a commit with a plan id and an empty files array is a plan commit, answered by the plan path")
    void aCommitWithAPlanIdAndAnEmptyFilesArrayIsAPlanCommit() throws Exception {
        ObjectNode arguments = JSON.createObjectNode().put("action", "commit").put("folder", repo.toString())
            .put("planId", "plan-220-c1-nobody").put("message", "Step 1");
        arguments.putArray("files");

        ToolResponse answer = git.execute(arguments);

        assertFalse(answer.isSuccess(), "a commit for an unknown plan was not refused");
        assertEquals("NO_SUCH_PLAN", answer.getError().getCode(), String.valueOf(answer.getError()));
    }

    @Test
    @DisplayName("28hb-220 (C1): a commit with a named file and no plan id goes to the named-files path and commits that file alone")
    void aCommitWithANamedFileAndNoPlanIdCommitsThatFileAlone() throws Exception {
        Files.writeString(repo.resolve("a.txt"), "two\n");
        Files.writeString(repo.resolve("other.txt"), "other\n");
        ObjectNode arguments = JSON.createObjectNode().put("action", "commit").put("folder", repo.toString()).put("message", "Named");
        arguments.putArray("files").add("a.txt");

        ToolResponse answer = git.execute(arguments);

        assertTrue(answer.isSuccess(), String.valueOf(answer.getError()));
        assertEquals("a.txt", run(repo, "show", "--name-only", "--format=", "HEAD"), "the commit did not hold the named file alone");
        assertEquals("Named", run(repo, "log", "-1", "--format=%s"));
    }

    @Test
    @DisplayName("28hb-220 (C2): a commit with named files and a blank message is refused INVALID_PARAMETER naming message, and no commit is made")
    void aCommitWithNamedFilesAndABlankMessageIsRefusedNamingMessage() throws Exception {
        Files.writeString(repo.resolve("a.txt"), "two\n");
        ObjectNode arguments = JSON.createObjectNode().put("action", "commit").put("folder", repo.toString()).put("message", "  ");
        arguments.putArray("files").add("a.txt");

        ToolResponse answer = git.execute(arguments);

        assertFalse(answer.isSuccess(), "a commit with a blank message was not refused");
        assertEquals("INVALID_PARAMETER", answer.getError().getCode(), String.valueOf(answer.getError()));
        assertTrue(answer.getError().getMessage().contains("Invalid parameter 'message'"), answer.getError().getMessage());
        assertEquals("start", run(repo, "log", "-1", "--format=%s"), "a commit was made");
    }

    @Test
    @DisplayName("28hb-220 (C3): a plan commit with a blank message names message, and one with a blank plan id names planId")
    void aPlanCommitWithABlankMessageNamesMessageAndWithABlankPlanIdNamesPlanId() throws Exception {
        ToolResponse noMessage = git.execute(JSON.createObjectNode().put("action", "commit").put("folder", repo.toString())
            .put("planId", "plan-220-c3").put("message", ""));
        ToolResponse noPlan = git.execute(JSON.createObjectNode().put("action", "commit").put("folder", repo.toString())
            .put("planId", "").put("message", "Step 1"));

        assertEquals("INVALID_PARAMETER", noMessage.getError().getCode(), String.valueOf(noMessage.getError()));
        assertTrue(noMessage.getError().getMessage().contains("Invalid parameter 'message'"), noMessage.getError().getMessage());
        assertEquals("INVALID_PARAMETER", noPlan.getError().getCode(), String.valueOf(noPlan.getError()));
        assertTrue(noPlan.getError().getMessage().contains("Invalid parameter 'planId'"), noPlan.getError().getMessage());
    }

    @Test
    @DisplayName("28hb-220 (C4): the CHECKS_NOT_PASSED refusal offers recheck=true when recheck is not given, and does not when it is")
    void theRefusalForAnOpenCheckOffersRecheckOnlyWhenRecheckIsNotGiven() throws Exception {
        PlanId plan = ledger.open(List.of(new GatedStep(0, "compile_workspace", JSON.createObjectNode())));

        ToolResponse without = commit(plan.toString());
        ToolResponse with = git.execute(JSON.createObjectNode().put("action", "commit").put("folder", repo.toString())
            .put("planId", plan.toString()).put("message", "Step 1").put("recheck", true));

        assertEquals("CHECKS_NOT_PASSED", without.getError().getCode(), String.valueOf(without.getError()));
        assertTrue(without.getError().getMessage().contains("recheck=true runs the open checks"), without.getError().getMessage());
        assertEquals("CHECKS_NOT_PASSED", with.getError().getCode(), String.valueOf(with.getError()));
        assertFalse(with.getError().getMessage().contains("recheck=true runs the open checks"), with.getError().getMessage());
    }

    @Test
    @DisplayName("28hb-220 (C5): a recorded answer with an empty changedFiles is refused NOTHING_PRODUCED, and a plan with no answer and no recorded write is refused CHANGES_UNKNOWN")
    void anEmptyRecordedAnswerIsNothingProducedAndNoAnswerAndNoWriteIsChangesUnknown() throws Exception {
        String answered = passedHire(List.of());
        PlanId unanswered = ledger.open(List.of(new GatedStep(0, "compile_workspace", JSON.createObjectNode())));
        ledger.advanceIfGatePassed(unanswered, new GateOutcome("compile_workspace", JSON.createObjectNode(), 0, true));

        ToolResponse empty = commit(answered);
        ToolResponse unknown = commit(unanswered.toString());

        assertEquals("NOTHING_PRODUCED", empty.getError().getCode(), String.valueOf(empty.getError()));
        assertEquals("CHANGES_UNKNOWN", unknown.getError().getCode(), String.valueOf(unknown.getError()));
    }

    @Test
    @DisplayName("28hb-220 (C6): a NOTHING_PRODUCED refusal names the files written or claimed by other hires when some were left out, and does not when none were")
    void theNothingProducedRefusalNamesTheFilesOtherHiresWroteOnlyWhenSomeWereLeftOut() throws Exception {
        Files.writeString(repo.resolve("x.txt"), "x\n");
        PlanId plan = ledger.open(List.of(new GatedStep(0, "compile_workspace", JSON.createObjectNode())));
        ledger.advanceIfGatePassed(plan, new GateOutcome("compile_workspace", JSON.createObjectNode(), 0, true));
        ObjectNode recorded = JSON.createObjectNode().put("plan", plan.toString()).put("cleanExit", true);
        recorded.putArray("changedFiles").add("x.txt");
        HireRegistry.shared().record("developer", "brief for " + plan, recorded);
        WrittenFiles.shared().record("other-220-c6-" + System.nanoTime(), List.of(repo.resolve("x.txt").toString()));
        String ghost = passedHire(List.of(), change("ghost.txt", null, "g\n", true));

        ToolResponse leftOut = commit(plan.toString());
        ToolResponse noneLeftOut = commit(ghost);

        assertEquals("NOTHING_PRODUCED", leftOut.getError().getCode(), String.valueOf(leftOut.getError()));
        assertTrue(leftOut.getError().getMessage().contains("Written or claimed by other hires"), leftOut.getError().getMessage());
        assertEquals("NOTHING_PRODUCED", noneLeftOut.getError().getCode(), String.valueOf(noneLeftOut.getError()));
        assertFalse(noneLeftOut.getError().getMessage().contains("Written or claimed by other hires"), noneLeftOut.getError().getMessage());
    }

    @Test
    @DisplayName("28hb-220 (C7): with an earlier plan holding an open check, a commit by a later plan whose checks passed is committed, not refused for the earlier plan")
    void aCommitByTheSecondPlanIsNotRefusedForTheFirstPlansOpenCheck() throws Exception {
        ledger.open(List.of(new GatedStep(0, "compile_workspace", JSON.createObjectNode())));
        Files.writeString(repo.resolve("a.txt"), "two\n");
        String second = passedHire(List.of(), change("a.txt", "one\n", "two\n", true));

        ToolResponse answer = commit(second);

        assertTrue(answer.isSuccess(), String.valueOf(answer.getError()));
        assertEquals("a.txt", run(repo, "show", "--name-only", "--format=", "HEAD"));
    }

    @Test
    @DisplayName("28hb-220 (C8): the CHECKS_NOT_PASSED refusal names 'Check 2,' when the first of two checks passed and the second is open")
    void theRefusalNamesCheck2WhenTheFirstOfTwoChecksPassed() throws Exception {
        PlanId plan = ledger.open(List.of(new GatedStep(0, "compile_workspace", JSON.createObjectNode()),
            new GatedStep(1, "run_tests", JSON.createObjectNode())));
        ledger.advanceIfGatePassed(plan, new GateOutcome("compile_workspace", JSON.createObjectNode(), 0, true));

        ToolResponse answer = commit(plan.toString());

        assertEquals("CHECKS_NOT_PASSED", answer.getError().getCode(), String.valueOf(answer.getError()));
        assertTrue(answer.getError().getMessage().contains("Check 2,"), answer.getError().getMessage());
    }

    @Test
    @DisplayName("28hb-220 (C9): with recheck=true the re-run text of the refusal names 'Check 2,' when the first of two checks passed and the second is open")
    void theRecheckRefusalNamesCheck2WhenTheFirstOfTwoChecksPassed() throws Exception {
        PlanId plan = ledger.open(List.of(new GatedStep(0, "compile_workspace", JSON.createObjectNode()),
            new GatedStep(1, "run_tests", JSON.createObjectNode())));
        ledger.advanceIfGatePassed(plan, new GateOutcome("compile_workspace", JSON.createObjectNode(), 0, true));

        ToolResponse answer = git.execute(JSON.createObjectNode().put("action", "commit").put("folder", repo.toString())
            .put("planId", plan.toString()).put("message", "Step 1").put("recheck", true));

        assertEquals("CHECKS_NOT_PASSED", answer.getError().getCode(), String.valueOf(answer.getError()));
        assertTrue(answer.getError().getMessage().contains("Check 2,"), answer.getError().getMessage());
    }

    @Test
    @DisplayName("28hb-220 (E1, E2): a commit by the id of a plan whose hire still runs and has no recorded answer holds exactly the changed file its own calls wrote, and leaves a changed file it did not write out")
    void aRunningPmWithoutARecordedAnswerCommitsOnlyTheFileItsOwnCallsWrote() throws Exception {
        PlanId plan = ledger.open(List.of(new GatedStep(0, "compile_workspace", JSON.createObjectNode())));
        ledger.advanceIfGatePassed(plan, new GateOutcome("compile_workspace", JSON.createObjectNode(), 0, true));
        Files.writeString(repo.resolve("note.md"), "the pm's note\n");
        Files.writeString(repo.resolve("a.txt"), "two\n");
        Files.writeString(repo.resolve("stranger.txt"), "somebody else's\n");
        WrittenFiles.shared().record(plan.toString(), List.of(repo.resolve("note.md").toString()));

        ToolResponse answer = commit(plan.toString());

        assertTrue(answer.isSuccess(), String.valueOf(answer.getError()));
        assertEquals("note.md", run(repo, "show", "--name-only", "--format=", "HEAD"), "the commit did not hold the written file alone");
        assertTrue(String.valueOf(answer.getData()).contains("files=[note.md]"), "the answer does not list the written file: " + answer.getData());
        String status = run(repo, "status", "--porcelain");
        assertTrue(status.contains("a.txt") && status.contains("stranger.txt"), "a file the pm did not write was committed or lost: " + status);
    }

    @Test
    @DisplayName("28hb-220 (E2): a running pm's commit takes a file a hire under it wrote, not a file another lead's hire wrote, and not a file it wrote that is unchanged against HEAD")
    void aRunningPmCommitsWhatAHireUnderItWroteAndNotWhatIsUnchangedOrAnotherLeadsHireWrote() throws Exception {
        PlanId plan = ledger.open(List.of(new GatedStep(0, "compile_workspace", JSON.createObjectNode())));
        ledger.advanceIfGatePassed(plan, new GateOutcome("compile_workspace", JSON.createObjectNode(), 0, true));
        String underIt = "plan-under-220-e-" + System.nanoTime();
        String elsewhere = "plan-elsewhere-220-e-" + System.nanoTime();
        HireRegistry.shared().startedBy(underIt, plan.toString());
        HireRegistry.shared().startedBy(elsewhere, "plan-another-lead-220-e-" + System.nanoTime());
        Files.writeString(repo.resolve("fix.md"), "the hire's fix\n");
        Files.writeString(repo.resolve("theirs.md"), "another lead's note\n");
        WrittenFiles.shared().record(underIt, List.of(repo.resolve("fix.md").toString()));
        WrittenFiles.shared().record(elsewhere, List.of(repo.resolve("theirs.md").toString()));
        WrittenFiles.shared().record(plan.toString(), List.of(repo.resolve("a.txt").toString()));

        ToolResponse answer = commit(plan.toString());

        assertTrue(answer.isSuccess(), String.valueOf(answer.getError()));
        assertEquals("fix.md", run(repo, "show", "--name-only", "--format=", "HEAD"), "the commit did not hold the hire's file alone");
        assertTrue(String.valueOf(answer.getData()).contains("files=[fix.md]"), "the answer does not list the hire's file alone: " + answer.getData());
        assertTrue(run(repo, "status", "--porcelain").contains("theirs.md"), "another lead's hire's file was committed or lost");
    }

    @Test
    @DisplayName("28hb-220 (F1): a path outside the repository that a running pm is recorded as writing is left out of its commit, which holds the changed file inside alone")
    void aPathOutsideTheRepositoryAPmWroteIsLeftOutOfItsCommit() throws Exception {
        PlanId plan = ledger.open(List.of(new GatedStep(0, "compile_workspace", JSON.createObjectNode())));
        ledger.advanceIfGatePassed(plan, new GateOutcome("compile_workspace", JSON.createObjectNode(), 0, true));
        Path elsewhere = Files.createDirectories(work.resolve("elsewhere"));
        Files.writeString(elsewhere.resolve("outside.txt"), "not in the repository\n");
        Files.writeString(repo.resolve("note.md"), "the pm's note\n");
        WrittenFiles.shared().record(plan.toString(), List.of(elsewhere.resolve("outside.txt").toString(), repo.resolve("note.md").toString()));

        ToolResponse answer = commit(plan.toString());

        assertTrue(answer.isSuccess(), String.valueOf(answer.getError()));
        assertEquals("note.md", run(repo, "show", "--name-only", "--format=", "HEAD"), "the commit did not hold the file inside the repository alone");
        assertTrue(String.valueOf(answer.getData()).contains("files=[note.md]"), "the answer does not list the inside file alone: " + answer.getData());
    }

    @Test
    @DisplayName("28hb-220 (F2): a running pm with no recorded answer whose only changed file was written by a plan that is not under it is refused CHANGES_UNKNOWN, not NOTHING_PRODUCED")
    void aFileOnlyAnotherAccountWroteIsNotTheRunningPmsChange() throws Exception {
        PlanId plan = ledger.open(List.of(new GatedStep(0, "compile_workspace", JSON.createObjectNode())));
        ledger.advanceIfGatePassed(plan, new GateOutcome("compile_workspace", JSON.createObjectNode(), 0, true));
        Files.writeString(repo.resolve("theirs.md"), "another account's note\n");
        WrittenFiles.shared().record("plan-another-account-220-f2-" + System.nanoTime(), List.of(repo.resolve("theirs.md").toString()));

        ToolResponse answer = commit(plan.toString());

        assertFalse(answer.isSuccess(), "a commit was made for a pm that wrote no changed file");
        assertEquals("CHANGES_UNKNOWN", answer.getError().getCode(), String.valueOf(answer.getError()));
        assertEquals("start", run(repo, "log", "-1", "--format=%s"), "a commit was made");
    }

    @Test
    @DisplayName("28hb-220 (F3): a file written by a hire under the pm that still runs is not committed with the pm's work; the pm's own file is")
    void aFileAHireUnderThePmStillWritesIsNotCommittedWithThePmsWork() throws Exception {
        PlanId plan = ledger.open(List.of(new GatedStep(0, "compile_workspace", JSON.createObjectNode())));
        ledger.advanceIfGatePassed(plan, new GateOutcome("compile_workspace", JSON.createObjectNode(), 0, true));
        String underIt = "plan-under-220-f3-" + System.nanoTime();
        Files.writeString(repo.resolve("mine.md"), "the pm's own note\n");
        Files.writeString(repo.resolve("working.md"), "work in progress\n");
        WrittenFiles.shared().record(plan.toString(), List.of(repo.resolve("mine.md").toString()));
        WrittenFiles.shared().record(underIt, List.of(repo.resolve("working.md").toString()));

        ToolResponse answer;
        try (HireRegistry.Registration running = HireRegistry.shared().begin("developer", "220 f3 still working " + underIt, "", "", java.util.Optional.empty())) {
            HireRegistry.shared().planOpened(underIt);
            HireRegistry.shared().startedBy(underIt, plan.toString());
            assertTrue(HireRegistry.shared().isRunningPlan(underIt), "the set-up did not make the hire under the pm run");

            answer = commit(plan.toString());
        }

        assertTrue(answer.isSuccess(), String.valueOf(answer.getError()));
        assertEquals("mine.md", run(repo, "show", "--name-only", "--format=", "HEAD"), "the commit did not hold the pm's own file alone");
        assertTrue(String.valueOf(answer.getData()).contains("files=[mine.md]"), "the answer does not list the pm's own file alone: " + answer.getData());
        assertTrue(run(repo, "status", "--porcelain").contains("working.md"), "the file of a hire still running was committed or lost");
    }

    @Test
    @DisplayName("28hb-220 (F1b): a changed file inside the repository that the running pm itself wrote is committed with its work even when a hire under it, still running, wrote it too")
    void aFileThePmWroteItselfIsCommittedEvenWhenARunningHireUnderItWroteItToo() throws Exception {
        PlanId plan = ledger.open(List.of(new GatedStep(0, "compile_workspace", JSON.createObjectNode())));
        ledger.advanceIfGatePassed(plan, new GateOutcome("compile_workspace", JSON.createObjectNode(), 0, true));
        String underIt = "plan-under-220-f1b-" + System.nanoTime();
        Files.writeString(repo.resolve("shared.md"), "written by the pm and by its hire\n");
        WrittenFiles.shared().record(plan.toString(), List.of(repo.resolve("shared.md").toString()));
        WrittenFiles.shared().record(underIt, List.of(repo.resolve("shared.md").toString()));

        ToolResponse answer;
        try (HireRegistry.Registration running = HireRegistry.shared().begin("developer", "220 f1b still working " + underIt, "", "", java.util.Optional.empty())) {
            HireRegistry.shared().planOpened(underIt);
            HireRegistry.shared().startedBy(underIt, plan.toString());
            assertTrue(HireRegistry.shared().isRunningPlan(underIt), "the set-up did not make the hire under the pm run");

            answer = commit(plan.toString());
        }

        assertTrue(answer.isSuccess(), String.valueOf(answer.getError()));
        assertEquals("shared.md", run(repo, "show", "--name-only", "--format=", "HEAD"), "the commit did not hold the file the pm itself wrote");
    }
}
