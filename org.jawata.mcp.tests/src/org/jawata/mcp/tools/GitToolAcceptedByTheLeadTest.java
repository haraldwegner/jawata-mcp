package org.jawata.mcp.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.jawata.mcp.execution.HireRegistry;
import org.jawata.mcp.execution.Judgement;
import org.jawata.mcp.execution.WrittenFiles;
import org.jawata.mcp.learn.GatedStep;
import org.jawata.mcp.learn.PlanLedger;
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
 * FX-E6 (design S7, DC2 of 2d-235): a commit by plan id that succeeds records the lead's judgement of that plan, word accepted, with the
 * sha of the commit; {@code acceptedBecause} lets a lead commit a plan whose checks did not pass, and its sentence is the judgement's
 * reason. Without it (absent or blank) a plan whose checks did not pass is refused CHECKS_NOT_PASSED and no judgement is recorded.
 */
class GitToolAcceptedByTheLeadTest {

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
        String out = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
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

    /** A hire whose plan has one step, passed or not, that reported a.txt changed and is recorded as writing it. */
    private String hireThatChanged(boolean passed) throws IOException {
        Files.writeString(repo.resolve("a.txt"), "two\n");
        PlanId plan = ledger.open(List.of(new GatedStep(0, "compile_workspace", JSON.createObjectNode())));
        if (passed) {
            ledger.advanceIfGatePassed(plan, new GateOutcome("compile_workspace", JSON.createObjectNode(), 0, true));
        }
        ObjectNode answer = JSON.createObjectNode().put("plan", plan.toString()).put("cleanExit", true);
        answer.putArray("changedFiles").add("a.txt");
        HireRegistry.shared().record("developer", "brief for " + plan, answer);
        WrittenFiles.shared().record(plan.toString(), List.of(repo.resolve("a.txt").toString()));
        return plan.toString();
    }

    private ToolResponse commit(String plan, String acceptedBecause) {
        ObjectNode arguments = JSON.createObjectNode().put("action", "commit").put("folder", repo.toString()).put("planId", plan)
            .put("message", "Step of " + plan);
        if (acceptedBecause != null) {
            arguments.put("acceptedBecause", acceptedBecause);
        }
        return git.execute(arguments);
    }

    private static String shaOf(ToolResponse answer) {
        return String.valueOf(((java.util.Map<?, ?>) answer.getData()).get("commit"));
    }

    @Test
    @DisplayName("FX-E6 (a): a commit by plan id whose checks all passed records the lead's judgement: accepted, no reason, the sha of the commit")
    void aCommitOfAPassedPlanRecordsTheLeadsAcceptance() throws Exception {
        String plan = hireThatChanged(true);

        ToolResponse answer = commit(plan, null);

        assertTrue(answer.isSuccess(), String.valueOf(answer.getError()));
        String sha = shaOf(answer);
        assertEquals(run(repo, "rev-parse", "HEAD"), sha);
        Optional<Judgement> judged = HireRegistry.shared().judgementOf(plan);
        assertTrue(judged.isPresent(), "the commit recorded no judgement of plan " + plan);
        assertEquals(Judgement.By.LEAD, judged.get().by());
        assertEquals(Judgement.ACCEPTED, judged.get().word());
        assertEquals(Optional.empty(), judged.get().why());
        assertEquals(Optional.of(sha), judged.get().commit());
    }

    @Test
    @DisplayName("FX-E6 (b): a plan whose checks did not pass and no acceptedBecause is refused CHECKS_NOT_PASSED, nothing is committed, no judgement is recorded")
    void aFailedPlanWithoutAReasonIsRefusedAndNotJudged() throws Exception {
        String plan = hireThatChanged(false);
        String head = run(repo, "rev-parse", "HEAD");

        ToolResponse refused = commit(plan, null);

        assertFalse(refused.isSuccess(), "a plan whose checks did not pass was committed");
        assertEquals("CHECKS_NOT_PASSED", refused.getError().getCode());
        assertEquals(head, run(repo, "rev-parse", "HEAD"), "a commit was made");
        assertEquals(Optional.empty(), HireRegistry.shared().judgementOf(plan), "a refused commit recorded a judgement");
    }

    @Test
    @DisplayName("FX-E6 (c): a plan whose checks did not pass is committed when acceptedBecause gives a sentence, which is the judgement's reason")
    void aFailedPlanWithAReasonIsCommittedAndJudgedWithThatReason() throws Exception {
        String plan = hireThatChanged(false);
        String reason = "the one failing check is the stand-in's own and the lead read the change";

        ToolResponse answer = commit(plan, reason);

        assertTrue(answer.isSuccess(), String.valueOf(answer.getError()));
        String sha = shaOf(answer);
        assertEquals(run(repo, "rev-parse", "HEAD"), sha);
        Optional<Judgement> judged = HireRegistry.shared().judgementOf(plan);
        assertTrue(judged.isPresent(), "the commit recorded no judgement of plan " + plan);
        assertEquals(Judgement.By.LEAD, judged.get().by());
        assertEquals(Judgement.ACCEPTED, judged.get().word());
        assertEquals(Optional.of(reason), judged.get().why());
        assertEquals(Optional.of(sha), judged.get().commit());
    }

    @Test
    @DisplayName("FX-E6 (d): a blank acceptedBecause counts as absent: the plan whose checks did not pass is refused, nothing is committed, no judgement is recorded")
    void aBlankReasonIsNoReason() throws Exception {
        String plan = hireThatChanged(false);
        String head = run(repo, "rev-parse", "HEAD");

        ToolResponse refused = commit(plan, "   ");

        assertFalse(refused.isSuccess(), "a blank acceptedBecause let a plan whose checks did not pass be committed");
        assertEquals("CHECKS_NOT_PASSED", refused.getError().getCode());
        assertEquals(head, run(repo, "rev-parse", "HEAD"), "a commit was made");
        assertEquals(Optional.empty(), HireRegistry.shared().judgementOf(plan), "a refused commit recorded a judgement");
    }
}
