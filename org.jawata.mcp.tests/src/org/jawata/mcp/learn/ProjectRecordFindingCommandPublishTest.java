package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.jawata.mcp.agent.Channel;
import org.jawata.mcp.tools.GitRecordPublisher;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * 28i C2-arch-7: his finding commands record their history entry and then publish once, the order of his other commands, so the one commit a
 * command makes holds the history entry and the plans repository is clean afterwards. Every repository is a local bare one made inside the test.
 */
class ProjectRecordFindingCommandPublishTest {

    private static final ObjectMapper JSON = new ObjectMapper();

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

    /** Waits up to five seconds for the plans work tree to be clean, and answers what git status then says. */
    private String statusOfThePlansWorkTree() throws Exception {
        long end = System.nanoTime() + 5_000_000_000L;
        String status = git(plans, "status", "--porcelain");
        while (!status.isEmpty() && System.nanoTime() < end) {
            Thread.sleep(50);
            status = git(plans, "status", "--porcelain");
        }
        return status;
    }

    @Test
    @DisplayName("his finding_close command is answered ok, the one commit it makes on the remote holds its history entry, and the plans work tree is clean after it")
    void hisFindingCloseCommandPublishesItsHistoryEntryInTheCommit() throws Exception {
        ProjectRecord record = aRecordOnTheRemoteWithASprintAndAStage();
        assertTrue(record.enterFinding(Channel.BRAIN, "28p", "S1", "tester", "audit", "the button does nothing").applied());

        ObjectNode arguments = JSON.createObjectNode().put("sprint", "28p").put("finding", "f1").put("words", "I checked it by hand");
        ObjectNode answer = record.command(Channel.HOST, "finding_close", arguments);

        theCommandIsInTheOneCommit(answer, "finding_close", "finding f1 closed on his word");
    }

    @Test
    @DisplayName("his finding_seen_live command is answered ok, the one commit it makes on the remote holds its history entry, and the plans work tree is clean after it")
    void hisFindingSeenLiveCommandPublishesItsHistoryEntryInTheCommit() throws Exception {
        ProjectRecord record = aRecordOnTheRemoteWithASprintAndAStage();
        assertTrue(record.enterFinding(Channel.BRAIN, "28p", "S1", "tester", "audit", "the button does nothing").applied());
        org.jawata.mcp.step.GateOutcome clean = new org.jawata.mcp.step.GateOutcome("compile_workspace",
            JSON.createObjectNode(), 0, true);
        assertTrue(record.findingBuilt("28p", "f1", clean).applied());

        ObjectNode arguments = JSON.createObjectNode().put("sprint", "28p").put("finding", "f1").put("words", "I saw it work");
        ObjectNode answer = record.command(Channel.HOST, "finding_seen_live", arguments);

        theCommandIsInTheOneCommit(answer, "finding_seen_live", "finding f1 seen live");
    }

    @Test
    @DisplayName("his finding_read_in command is answered ok, the one commit it makes on the remote holds its history entry, and the plans work tree is clean after it")
    void hisFindingReadInCommandPublishesItsHistoryEntryInTheCommit() throws Exception {
        ProjectRecord record = aRecordOnTheRemoteWithASprintAndAStage();
        Path ledger = scratch.resolve("ledger.tsv");
        Path stages = scratch.resolve("stages.tsv");
        Files.writeString(ledger, String.join("\n",
            "id\traisedAt\tsource\tstate\treason\tclosed_by_test\thome\tfinding",
            "L1\t2026-12-01\tauditor\topen\t\t\thome A\tthe page is slow",
            ""), StandardCharsets.UTF_8);
        Files.writeString(stages, "home A\tS1\n", StandardCharsets.UTF_8);

        ObjectNode arguments = JSON.createObjectNode().put("sprint", "28p").put("ledger", ledger.toString()).put("stages", stages.toString());
        ObjectNode answer = record.command(Channel.HOST, "finding_read_in", arguments);

        theCommandIsInTheOneCommit(answer, "finding_read_in", "findings read in to sprint 28p");
    }

    /** A record on the remote whose sprint 28p holds a stage S1. */
    private ProjectRecord aRecordOnTheRemoteWithASprintAndAStage() {
        ProjectRecord record = recordOnTheRemote();
        record.addSprint("28p").addStage("S1", "", "first", "from the plan", "", false, "");
        return record;
    }

    /**
     * The answer of his command is ok; the remote holds exactly one commit with the message, whose record file, as the commit holds it, has a
     * history entry of the command; and the plans work tree is clean.
     */
    private void theCommandIsInTheOneCommit(ObjectNode answer, String command, String message) throws Exception {
        assertTrue(answer.path("ok").asBoolean(false), "the answer: " + answer);
        assertTrue(remoteHolds(message), "the remote's subjects: " + subjectsOnTheRemote());
        String status = statusOfThePlansWorkTree();
        String committed = git(bare, "show", "main:project-control.json");
        JsonNode history = JSON.readTree(committed).path("history");
        List<String> names = new ArrayList<>();
        history.forEach(entry -> names.add(entry.path("name").asText()));
        assertTrue(names.contains(command), "the history of the committed record file: " + names);
        assertEquals(1, subjectsOnTheRemote().stream().filter(subject -> isTheMessage(subject, message)).count(),
            "the remote's subjects: " + subjectsOnTheRemote());
        assertEquals("", status, "the plans work tree after the command");
    }
}
