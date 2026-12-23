package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.jawata.mcp.agent.Channel;
import org.jawata.mcp.learn.ProjectRecord.Answer;
import org.jawata.mcp.tools.GitRecordPublisher;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 28i C2 row 1 (D1): a finding entered, built, seen live, closed on his word or read in is a meaningful change of the record, so it reaches a
 * commit of the plans repository like a stage added does. Every repository is a local bare one made inside the test.
 */
class ProjectRecordFindingPublishTest {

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

    private List<String> subjectsOnTheRemote() throws Exception {
        return List.of(git(bare, "log", "--format=%s", "main").split("\n"));
    }

    /** Whether a subject is the message exactly, or the message followed by "; " and the words naming a stage that first read closed. */
    private static boolean isTheMessage(String subject, String message) {
        return subject.equals(message) || subject.startsWith(message + "; ");
    }

    /** Waits up to five seconds for the remote to hold a commit with that message. */
    private boolean remoteHolds(String message) throws Exception {
        long end = System.nanoTime() + 5_000_000_000L;
        while (System.nanoTime() < end) {
            if (subjectsOnTheRemote().stream().anyMatch(subject -> isTheMessage(subject, message))) {
                return true;
            }
            Thread.sleep(50);
        }
        return subjectsOnTheRemote().stream().anyMatch(subject -> isTheMessage(subject, message));
    }

    @Test
    @DisplayName("(T1) a finding entered into a stage is answered applied, and the bare upstream holds a commit whose subject is \"finding f1 entered\"")
    void anEnteredFindingReachesACommit() throws Exception {
        ProjectRecord record = recordOnTheRemote();
        record.addSprint("28p").addStage("S1", "", "first", "from the plan", "", false, "");

        Answer answer = record.enterFinding(Channel.BRAIN, "28p", "S1", "tester", "audit", "the button does nothing");

        assertTrue(answer.applied(), answer.reason());
        assertTrue(remoteHolds("finding f1 entered"), "the remote's subjects: " + subjectsOnTheRemote());
    }

    /** The message of a publish without the tail that names a stage first reading closed in the same commit. */
    private static String withoutClosedTail(String message) {
        int at = message.indexOf("; stage ");
        return at < 0 ? message : message.substring(0, at);
    }

    @Test
    @DisplayName("(T2) the five finding methods each hand the file to the publisher once, with their message, in the order the changes were made")
    void everyFindingChangeIsPublishedWithItsMessage() throws Exception {
        Path controlFile = scratch.resolve("kept").resolve("project-control.json");
        ProjectRecord record = ProjectRecord.keptInFile(controlFile, null);
        ProjectRecord.Sprint sprint = record.addSprint("28p");
        sprint.addStage("S1", "", "first", "from the plan", "", false, "");
        List<String> messages = new java.util.concurrent.CopyOnWriteArrayList<>();
        record.publishTo((recordFile, message) -> {
            messages.add(message);
            return new RecordPublisher.PushState(RecordPublisher.PUSHED, "", "c1");
        });
        org.jawata.mcp.step.GateOutcome clean = new org.jawata.mcp.step.GateOutcome("compile_workspace",
            new com.fasterxml.jackson.databind.ObjectMapper().createObjectNode(), 0, true);
        String ledger = String.join("\n",
            "id\traisedAt\tsource\tstate\treason\tclosed_by_test\thome\tfinding",
            "L1\t2026-12-01\tauditor\topen\t\t\thome A\tthe page is slow",
            "");
        LedgerReadIn.Result read = LedgerReadIn.read(ledger, LedgerReadIn.stagesFrom("home A\tS1\n"), stage -> sprint.stage(stage).isPresent());

        List<Answer> answers = List.of(
            record.enterFinding(Channel.BRAIN, "28p", "S1", "tester", "audit", "the button does nothing"),
            record.findingBuilt("28p", "f1", clean),
            record.findingSeenLive(Channel.HOST, "28p", "f1", "I saw it work"),
            record.enterFinding(Channel.BRAIN, "28p", "S1", "tester", "audit", "the label is wrong"),
            record.findingClosedOnHisWord(Channel.HOST, "28p", "f2", "closed by him"),
            record.readInFindings(Channel.HOST, "28p", read));

        for (Answer answer : answers) {
            assertTrue(answer.applied(), answer.reason());
        }
        org.junit.jupiter.api.Assertions.assertEquals(List.of("finding f1 entered", "finding f1 built", "finding f1 seen live", "finding f2 entered",
            "finding f2 closed on his word", "findings read in to sprint 28p"), messages.stream().map(ProjectRecordFindingPublishTest::withoutClosedTail).toList());
    }
}
