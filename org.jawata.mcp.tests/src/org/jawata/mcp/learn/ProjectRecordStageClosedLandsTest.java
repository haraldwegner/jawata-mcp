package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.jawata.mcp.agent.Channel;
import org.jawata.mcp.learn.Audit.Gate;
import org.jawata.mcp.learn.ProjectRecord.DocumentStep;
import org.jawata.mcp.learn.ProjectRecord.Sprint;
import org.jawata.mcp.step.GateOutcome;
import org.jawata.mcp.step.PlanId;
import org.jawata.mcp.tools.GitRecordPublisher;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 28i R1.1 Stage 2 repair R-E3 (F8): a record change is committed and pushed once for each trigger D1 names; here the trigger that was missing, a
 * stage first reading closed, and the landing of his mark, his sign-off and his release choice that had no landing test. Every repository is a
 * local bare one made inside the test.
 */
class ProjectRecordStageClosedLandsTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String CLOSED = "stage S1 closed in sprint 28p";
    private static final String SIGN_OFF = "The checkpoint holds.\nVERDICT: SIGN-OFF\n";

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

    /** The record of the plans folder, kept in its project-control.json and published through the git adapter to the local bare repository. */
    private ProjectRecord recordOnTheRemote() {
        ProjectRecord record = ProjectRecord.placed(scratch.resolve("engine"), plans.toString());
        record.publishTo(GitRecordPublisher.over(plans, record.ledger()).orElseThrow());
        return record;
    }

    private int commitsOnTheRemote() throws Exception {
        return Integer.parseInt(git(bare, "rev-list", "--count", "main"));
    }

    private List<String> subjectsOnTheRemote() throws Exception {
        return List.of(git(bare, "log", "--format=%s", "main").split("\n"));
    }

    private long closedSubjects() throws Exception {
        return subjectsOnTheRemote().stream().filter(subject -> subject.contains("closed")).count();
    }

    /** Waits up to five seconds for the remote to hold that many commits: a ledger's change reaches the record on the ledger's own thread. */
    private int commitsOnTheRemoteWhenAtLeast(int expected) throws Exception {
        long end = System.nanoTime() + 5_000_000_000L;
        while (commitsOnTheRemote() < expected && System.nanoTime() < end) {
            Thread.sleep(50);
        }
        return commitsOnTheRemote();
    }

    private String pushStateOnceSettled(ProjectRecord record) throws Exception {
        long end = System.nanoTime() + 5_000_000_000L;
        while (!"pushed".equals(record.pushState()) && System.nanoTime() < end) {
            Thread.sleep(50);
        }
        return record.pushState();
    }

    private static PlannedStep checked(String title) {
        return new PlannedStep(title, "compile_workspace", JSON.createObjectNode(), null, false, false);
    }

    private static void passTheCheck(ProjectRecord record, PlanId plan) {
        assertTrue(record.ledger().advanceIfGatePassed(plan, new GateOutcome("compile_workspace", JSON.createObjectNode(), 0, true)).advanced());
    }

    /** Sprint 28p with one stage S1 of that checkpoint (empty for none) and one one-check plan under it that has not passed yet. */
    private PlanId sprintWithStageAndPlan(ProjectRecord record, String checkpoint) {
        record.addSprint("28p").addStage("S1", "", "first", "from the plan", checkpoint, false, "");
        PlanId plan = record.ledger().openSprint("work", "", List.of(checked("A")));
        assertTrue(record.attach(plan, "28p", "S1"));
        return plan;
    }

    private static AuditOrder checkpointOrder() {
        return new AuditOrder("28p", Gate.CHECKPOINT, "C1");
    }

    @Test
    @DisplayName("(1) a stage with plans all passed and no checkpoint closes the moment its last check passes: the bare upstream holds one more commit that names the stage as closed, and the push state reads pushed")
    void aStageWithNoCheckpointLandsWhenItsLastCheckPasses() throws Exception {
        ProjectRecord record = recordOnTheRemote();
        PlanId plan = sprintWithStageAndPlan(record, "");
        int before = commitsOnTheRemote();
        assertFalse(record.stageClosed("28p", "S1"));

        passTheCheck(record, plan);

        assertEquals(before + 1, commitsOnTheRemoteWhenAtLeast(before + 1), "one more commit on the bare upstream");
        assertTrue(subjectsOnTheRemote().get(0).contains(CLOSED), subjectsOnTheRemote().toString());
        assertTrue(record.stageClosed("28p", "S1"));
        assertEquals("pushed", pushStateOnceSettled(record));
        assertEquals(git(plans, "rev-parse", "HEAD"), git(bare, "rev-parse", "main"));
    }

    @Test
    @DisplayName("(2) a stage with a checkpoint whose plans have all passed closes when a hired audit of its checkpoint lands: the commit appears then and not before")
    void aStageWithACheckpointLandsWhenItsHiredAuditLands() throws Exception {
        ProjectRecord record = recordOnTheRemote();
        PlanId plan = sprintWithStageAndPlan(record, "C1");
        passTheCheck(record, plan);
        int beforeTheAudit = commitsOnTheRemote();
        assertFalse(record.stageClosed("28p", "S1"), "the checkpoint has no audit yet");
        assertEquals(0, closedSubjects(), "nothing says closed before the audit: " + subjectsOnTheRemote());

        assertTrue(record.auditHireEnded("hire-1", "spec-auditor", checkpointOrder(), SIGN_OFF).applied());

        assertTrue(record.stageClosed("28p", "S1"));
        assertEquals(beforeTheAudit + 1, commitsOnTheRemote(), "the audit's change and the closing land as one commit");
        assertTrue(subjectsOnTheRemote().get(0).contains(CLOSED), subjectsOnTheRemote().toString());
        assertEquals("pushed", record.pushState());
        assertEquals(git(plans, "rev-parse", "HEAD"), git(bare, "rev-parse", "main"));
    }

    @Test
    @DisplayName("(2b) the same stage closes when an imported audit of its checkpoint is signed by the import (importedByOrder): the commit appears then, not when the file was found")
    void aStageWithACheckpointLandsWhenItsImportedAuditIsSigned() throws Exception {
        ProjectRecord record = recordOnTheRemote();
        ImportOrderInWork.importOrderInWork(record);
        Path auditFile = Files.writeString(scratch.resolve("audit.md"), SIGN_OFF);
        ProjectRecord.FoundStage stage = new ProjectRecord.FoundStage("S1", "", "first", "from the plan", "C1", false, "", List.of());
        ProjectRecord.Answer found = record.found("28p", ProjectRecord.Documents.none(), List.of(stage),
            List.of(new ProjectRecord.FoundAudit(Gate.CHECKPOINT, "C1", auditFile.toString(), 0)), List.of(), List.of(), null, null, null);
        assertTrue(found.applied(), found.reason());
        PlanId plan = record.ledger().openSprint("work", "", List.of(checked("A")));
        assertTrue(record.attach(plan, "28p", "S1"));
        passTheCheck(record, plan);
        int beforeTheSigning = commitsOnTheRemote();
        assertFalse(record.stageClosed("28p", "S1"), "an unsigned import does not count");
        assertEquals(0, closedSubjects(), "the found file does not close it: " + subjectsOnTheRemote());

        assertTrue(record.importedByOrder("28p").applied());

        assertTrue(record.stageClosed("28p", "S1"));
        assertEquals(beforeTheSigning + 1, commitsOnTheRemote(), "the signing and the closing land as one commit");
        assertTrue(subjectsOnTheRemote().get(0).contains(CLOSED), subjectsOnTheRemote().toString());
        assertEquals("pushed", record.pushState());
    }

    @Test
    @DisplayName("(3) a stage already closed does not publish again: a second snapshot, a second audit of the same checkpoint, a later change and a restart of the record from its file all leave one closing commit")
    void aClosedStageIsPublishedOnce() throws Exception {
        ProjectRecord record = recordOnTheRemote();
        PlanId plan = sprintWithStageAndPlan(record, "C1");
        passTheCheck(record, plan);
        assertTrue(record.auditHireEnded("hire-1", "spec-auditor", checkpointOrder(), SIGN_OFF).applied());
        assertEquals(1, closedSubjects(), "the first closing: " + subjectsOnTheRemote());
        int afterTheClosing = commitsOnTheRemote();

        ProjectSnapshot.of(record);
        ProjectSnapshot.of(record);
        assertEquals(afterTheClosing, commitsOnTheRemote(), "a second snapshot publishes nothing");

        assertTrue(record.auditHireEnded("hire-2", "spec-auditor", checkpointOrder(), SIGN_OFF).applied());
        record.addSprint("28q");
        assertEquals(1, closedSubjects(), "a second audit and a later change do not name the stage closed again: " + subjectsOnTheRemote());
        int afterTheOthers = commitsOnTheRemote();

        ProjectRecord restarted = recordOnTheRemote();
        assertTrue(restarted.stageClosed("28p", "S1"), "the restarted record reads the stage closed");
        ProjectSnapshot.of(restarted);
        assertEquals(afterTheOthers, commitsOnTheRemote(), "a restart publishes nothing");
        restarted.addSprint("28r");
        assertEquals(1, closedSubjects(), "after the restart a later change does not name the stage closed again: " + subjectsOnTheRemote());
    }

    @Test
    @DisplayName("(3b) a record restarted from its control file with the same upstream reads the closed stage as announced: a snapshot and one unrelated change add one commit, and no second commit names the stage closed")
    void aRestartedRecordDoesNotNameTheClosedStageAgain() throws Exception {
        ProjectRecord record = recordOnTheRemote();
        PlanId plan = sprintWithStageAndPlan(record, "");
        int before = commitsOnTheRemote();
        passTheCheck(record, plan);
        assertEquals(before + 1, commitsOnTheRemoteWhenAtLeast(before + 1), "the closing lands once");
        assertEquals(1, closedSubjects(), "one closing commit before the restart: " + subjectsOnTheRemote());
        int afterTheClosing = commitsOnTheRemote();

        ProjectRecord restarted = ProjectRecord.keptInFile(plans.resolve("project-control.json"), null);
        restarted.publishTo(GitRecordPublisher.over(plans, restarted.ledger()).orElseThrow());
        assertTrue(restarted.stageClosed("28p", "S1"), "the restarted record reads the stage closed");
        ProjectSnapshot.of(restarted);
        restarted.addSprint("28r");
        Thread.sleep(300);

        assertEquals(afterTheClosing + 1, commitsOnTheRemote(), "only the unrelated change added a commit");
        assertEquals(1, closedSubjects(), "no second commit names the stage closed: " + subjectsOnTheRemote());
    }

    @Test
    @DisplayName("(4a) his mark has no landing test today: the bare upstream holds one more commit after the mark")
    void aMarkLandsOnTheRemote() throws Exception {
        ProjectRecord record = recordOnTheRemote();
        Sprint sprint = record.addSprint("28p");
        sprint.addStage("S1", "", "first", "from the plan", "", false, "");
        int before = commitsOnTheRemote();

        assertTrue(sprint.mark(Channel.HOST, "S1"));

        assertEquals(before + 1, commitsOnTheRemote());
        assertTrue(subjectsOnTheRemote().get(0).contains("stage S1 marked"), subjectsOnTheRemote().toString());
        assertEquals("pushed", record.pushState());
        assertEquals(git(plans, "rev-parse", "HEAD"), git(bare, "rev-parse", "main"));
    }

    @Test
    @DisplayName("(4b) his sign-off has no landing test today: the bare upstream holds one more commit after the sign-off")
    void aSignOffLandsOnTheRemote() throws Exception {
        ProjectRecord record = recordOnTheRemote();
        Path documents = Files.createDirectories(plans.resolve("sprints"));
        record.addSprint("28p", documents, null);
        int before = commitsOnTheRemote();

        assertTrue(record.signOff(Channel.HOST, "28p", DocumentStep.BRAINSTORM).applied());

        assertEquals(before + 1, commitsOnTheRemote());
        assertTrue(subjectsOnTheRemote().get(0).contains("documentStep BRAINSTORM of sprint 28p signed off"), subjectsOnTheRemote().toString());
        assertEquals("pushed", record.pushState());
        assertEquals(git(plans, "rev-parse", "HEAD"), git(bare, "rev-parse", "main"));
    }

    @Test
    @DisplayName("(4c) his release choice has no landing test today: the bare upstream holds one more commit after the choice")
    void aReleaseChoiceLandsOnTheRemote() throws Exception {
        ProjectRecord record = recordOnTheRemote();
        Sprint sprint = record.addSprint("28p");
        sprint.addStage("S1", "", "first", "from the plan", "", false, "");
        int before = commitsOnTheRemote();

        assertTrue(sprint.chooseRelease(Channel.HOST, "S1", true).applied());

        assertEquals(before + 1, commitsOnTheRemote());
        assertTrue(subjectsOnTheRemote().get(0).contains("stage S1 release chosen: yes"), subjectsOnTheRemote().toString());
        assertEquals("pushed", record.pushState());
        assertEquals(git(plans, "rev-parse", "HEAD"), git(bare, "rev-parse", "main"));
    }
}
