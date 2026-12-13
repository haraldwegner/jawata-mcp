package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import org.jawata.mcp.agent.Channel;
import org.jawata.mcp.learn.ProjectRecord.Sprint;
import org.jawata.mcp.step.GateOutcome;
import org.jawata.mcp.step.PlanId;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 28i R1.1 P107a: the version a checkpoint audit must have seen is the commits of the stage's repositories ({@link StageHeads}); a stage with no
 * repositories keeps the empty version.
 */
class AuditLockCheckpointHeadsTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @TempDir
    Path scratch;

    private final ProjectRecord record = ProjectRecord.inMemory();

    /** Runs git in the folder and answers its trimmed output. */
    private static String run(Path folder, String... arguments) throws Exception {
        List<String> command = new ArrayList<>(List.of("git", "-C", folder.toString(), "-c", "user.name=t", "-c", "user.email=t@t", "-c", "commit.gpgsign=false"));
        command.addAll(List.of(arguments));
        Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
        String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8).trim();
        assertEquals(0, process.waitFor(), "git " + String.join(" ", arguments) + ": " + output);
        return output;
    }

    /** A git repository with one commit. */
    private Path repositoryWithACommit() throws Exception {
        Path folder = Files.createDirectory(scratch.resolve("stage-repository"));
        run(folder, "init");
        run(folder, "commit", "--allow-empty", "-m", "x");
        return folder;
    }

    private PlanId planWithBothChecksPassed() {
        List<PlannedStep> chain = new ArrayList<>();
        for (int step = 0; step < 2; step++) {
            chain.add(new PlannedStep("step " + step, "compile_workspace", JSON.createObjectNode(), null, false, false));
        }
        PlanId plan = record.ledger().openSprint("work", "", chain);
        for (int step = 0; step < 2; step++) {
            record.ledger().advanceIfGatePassed(plan, new GateOutcome("compile_workspace", JSON.createObjectNode(), 0, true));
        }
        return plan;
    }

    /** Sprint 28p with stage S1 of checkpoint C1 that names the repositories (none for an empty list), its plans all passed, shipping a release. */
    private Sprint sprintWhoseStageNames(List<String> repositories) {
        Sprint sprint = record.addSprint("28p");
        sprint.addStage("S1", "", "first", "from the plan", "C1", false, "", repositories);
        sprint.chooseRelease(Channel.HOST, "S1", true);
        record.attach(planWithBothChecksPassed(), "28p", "S1");
        return sprint;
    }

    private String refusalOfAReleaseOrder() {
        ProjectRecord.Answer answer = record.openReleaseOrder(Channel.HOST, "", ReleaseOrder.How.TYPED_WORD, Instant.parse("2026-12-13T10:00:00Z"));
        assertFalse(answer.applied(), "the order is refused");
        return answer.reason();
    }

    @Test
    void aHiredAuditOfTheRepositorysHeadClosesTheStage() throws Exception {
        Path repository = repositoryWithACommit();
        Sprint sprint = sprintWhoseStageNames(List.of(repository.toString()));
        AuditFixtures.signOffCheckpoint(sprint, "C1", run(repository, "rev-parse", "HEAD"));

        assertTrue(record.stageClosed("28p", "S1"));
    }

    @Test
    void anotherCommitAfterTheAuditMakesItAnAuditOfAnotherVersion() throws Exception {
        Path repository = repositoryWithACommit();
        Sprint sprint = sprintWhoseStageNames(List.of(repository.toString()));
        String old = run(repository, "rev-parse", "HEAD");
        AuditFixtures.signOffCheckpoint(sprint, "C1", old);
        boolean closedBefore = record.stageClosed("28p", "S1");
        run(repository, "commit", "--allow-empty", "-m", "y");
        String now = run(repository, "rev-parse", "HEAD");

        String refusal = refusalOfAReleaseOrder();

        assertAll(
            () -> assertTrue(closedBefore, "closed on the head it was audited on"),
            () -> assertFalse(record.stageClosed("28p", "S1"), "not closed after one more commit"),
            () -> assertTrue(refusal.contains("audited on another version (" + old.substring(0, 12) + "), the document is now " + now.substring(0, 12)),
                refusal));
    }

    @Test
    void aStageWithNoRepositoriesKeepsTheEmptyVersionSoAnEmptyAuditedShaCloses() {
        Sprint sprint = sprintWhoseStageNames(List.of());
        AuditFixtures.signOffCheckpoint(sprint, "C1");

        assertTrue(record.stageClosed("28p", "S1"));
    }

    @Test
    void aHiredAuditWithAnEmptyAuditedShaIsRefusedWhenTheStageHasARepositoryWithACommit() throws Exception {
        Path repository = repositoryWithACommit();
        Sprint sprint = sprintWhoseStageNames(List.of(repository.toString()));
        AuditFixtures.signOffCheckpoint(sprint, "C1");
        String now = run(repository, "rev-parse", "HEAD");

        String refusal = refusalOfAReleaseOrder();

        assertAll(
            () -> assertFalse(record.stageClosed("28p", "S1")),
            () -> assertTrue(refusal.contains("audited on another version (none), the document is now " + now.substring(0, 12)), refusal));
    }
}
