package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import org.jawata.core.host.HostCommand;
import org.jawata.core.host.HostProcessOutcome;
import org.jawata.core.host.HostProcesses;
import org.jawata.mcp.agent.Channel;
import org.jawata.mcp.learn.Audit.Gate;
import org.jawata.mcp.learn.ProjectRecord.DocumentStep;
import org.jawata.mcp.learn.ProjectRecord.SignOffEntry;
import org.jawata.mcp.learn.ProjectRecord.Sprint;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.mcp.tools.ProjectTool;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * 28i R1.3 round 3, Fix 2 (the hash half of F3): the hash of a sign-off entry that has a commit belongs to that commit. It is the SHA-256 of the
 * document as the commit holds it, without the lines that carry the entry's words, so a change made after the commit is seen as a change after the
 * sign-off. An entry without a commit (the line is not committed yet) and his click keep the rule of the document now. The plans folder is a real git
 * repository under the test's scratch folder, and the expected hashes are computed here from the output of {@code git show}.
 */
class SignOffHashIsOfTheCommitTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Instant AT = Instant.parse("2026-12-30T11:00:00Z");
    private static final String WORDS = "Harald: the spec is signed";

    @TempDir
    Path scratch;

    private ProjectRecord record;
    private Path plans;

    /** A clock that stands still. */
    private static final class FixedClock extends Clock {
        @java.lang.Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @java.lang.Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @java.lang.Override
        public Instant instant() {
            return AT;
        }
    }

    @BeforeEach
    void aRecordKeptInAFileAndAPlansFolderThatIsAGitRepository() throws Exception {
        PlanLedger ledger = new PlanLedger();
        record = new ProjectRecord(ledger, ledger.getPlanRecordFile(), new FixedClock());
        ledger.getPlanRecordFile().keepRecord(record, scratch.resolve("project-control.json"));
        plans = Files.createDirectory(scratch.resolve("plans"));
        git("init", "-q");
    }

    private String git(String... arguments) throws Exception {
        List<String> command = new ArrayList<>(List.of("git", "-C", plans.toString(), "-c", "user.email=t@example.org", "-c", "user.name=t", "-c",
            "commit.gpgsign=false"));
        command.addAll(List.of(arguments));
        HostProcessOutcome ran = HostProcesses.system().run(HostCommand.of(command.toArray(new String[0])).withSeparateStderr()
            .waitingAtMost(Duration.ofSeconds(30)));
        assertTrue(ran.succeeded(), "CONTROL: git " + List.of(arguments) + " answered " + ran.output());
        return ran.output().trim();
    }

    /** Commits everything in the plans folder and answers the new commit. */
    private String commit(String message) throws Exception {
        git("add", "-A");
        git("commit", "-q", "-m", message);
        return git("rev-parse", "HEAD");
    }

    /** The bytes {@code git show <commit>:<file>} prints, read here as they are and not through the engine's reader. */
    private byte[] blobAt(String commit, Path file) throws Exception {
        Process shown = HostProcesses.system().start(HostCommand.of("git", "-C", plans.toString(), "show", commit + ":" + gitPath(plans.relativize(file).toString(), java.io.File.separator))
            .withSeparateStderr());
        byte[] blob = shown.getInputStream().readAllBytes();
        assertTrue(shown.waitFor(30, TimeUnit.SECONDS) && shown.exitValue() == 0, "CONTROL: git show of " + file + " at " + commit + " failed");
        return blob;
    }

    private static String sha(String text) {
        return PlanRecordFile.sha256Hex(text.getBytes(StandardCharsets.UTF_8));
    }

    /** The SHA-256 of the text without the lines that contain the words: what the entry of a commit must hold. */
    private static String shaWithoutTheLinesOfTheWords(byte[] blob) {
        String text = new String(blob, StandardCharsets.UTF_8);
        return sha(Arrays.stream(text.split("\n", -1)).filter(line -> !line.contains(WORDS)).collect(Collectors.joining("\n")));
    }

    private void anImportOrderInWork() {
        assertTrue(record.giveOrder(Channel.HOST, "IMPORT", plans.toString()).applied(), "CONTROL: the order was given");
        assertTrue(record.handOnTheNextOrder().isPresent(), "CONTROL: the order was handed on, so it is in work");
    }

    /** A sprint's folder in the plans repository with its spec and plan written; answers the spec. */
    private Path documents(String name, String specText) throws IOException {
        Path folder = Files.createDirectories(plans.resolve(name));
        Files.writeString(folder.resolve("plan.md"), "the plan of " + name + "\n");
        Path spec = folder.resolve("spec.md");
        Files.writeString(spec, specText);
        return spec;
    }

    /** The sprint_found call of a sprint whose spec carries one sign-off line quoting {@link #WORDS}. */
    private void found(String name, Path spec) throws IOException {
        ObjectNode call = JSON.createObjectNode().put("action", "sprint_found").put("name", name);
        call.putObject("documents").put("spec", spec.toString()).put("plan", spec.resolveSibling("plan.md").toString());
        call.withArray("stages").addObject().put("id", "1.1").put("title", "First").put("origin", "from the plan").put("releaseAdvice", "no");
        Path line = Files.writeString(scratch.resolve("spec-signoff-" + name + ".md"), "signed");
        call.withArray("signOffs").addObject().put("documentStep", "SPEC").put("file", line.toString()).put("date", "2026-12-20").put("words", WORDS);
        ToolResponse answer = new ProjectTool(() -> null, null, record).execute(call);
        assertTrue(answer.isSuccess(), "CONTROL: the sprint was found and imported: " + answer.getError());
    }

    private SignOffEntry specEntry(String name) {
        return record.sprint(name).orElseThrow().documentStep(DocumentStep.SPEC).entries().get(0);
    }

    private AuditOrder planOrder(String name) {
        AuditOrder.Result result = record.auditOrder(new AuditOrder(name, Gate.SPEC_PLAN, ""));
        assertFalse(result.refused(), result.refusal());
        return result.order();
    }

    /** A spec whose line is committed, then changed after that commit, left uncommitted; the imported sprint's spec. */
    private Path anImportedSpecChangedAfterTheCommitOfItsLine(String[] commitOut) throws Exception {
        anImportOrderInWork();
        Path spec = documents("28q", "the spec of 28q\n" + WORDS + "\nthe end\n");
        commitOut[0] = commit("the spec with its sign-off line");
        Files.writeString(spec, "the spec of 28q\n" + WORDS + "\nthe end\nand one more thing, written after the commit\n");
        found("28q", spec);
        return spec;
    }

    @Test
    @DisplayName("(1) a typed sign-off takes the hash of the document at the commit that holds its line, without that line, and not the hash of the document changed since")
    void aTypedSignOffHashesTheBlobAtItsCommit() throws Exception {
        Sprint sprint = record.addSprint("28k", plans, null);
        Path spec = Path.of(sprint.documents().spec());
        Files.writeString(Path.of(sprint.documents().brainstorm()), "the brainstorm of 28k\n");
        Files.writeString(spec, "the spec of 28k\n" + WORDS + "\nthe end\n");
        Files.writeString(Path.of(sprint.documents().plan()), "the plan of 28k\n");
        String holding = commit("the documents of 28k with the typed line");
        String changed = "the spec of 28k\n" + WORDS + "\nthe end\nadded after the commit\n";
        Files.writeString(spec, changed);
        AuditFixtures.signOffRawSpec(sprint);
        assertTrue(record.signOffTyped("28k", DocumentStep.SPEC, WORDS).applied(), "CONTROL: his typed words signed the spec");

        SignOffEntry entry = specEntry("28k");

        assertAll(
            () -> assertEquals(holding, entry.commit(), "CONTROL: the entry's commit is the one that holds the line"),
            () -> assertEquals(shaWithoutTheLinesOfTheWords(blobAt(holding, spec)), entry.sha256(), "the hash is not that of the blob at the entry's commit"),
            () -> assertNotEquals(sha("the spec of 28k\nthe end\nadded after the commit\n"), entry.sha256(), "the hash is that of the document now"),
            () -> assertNotEquals(sha(changed), entry.sha256(), "the hash is that of the whole document now"));
    }

    @Test
    @DisplayName("(2) the Import's FILE way takes the same hash: the blob at the first commit that holds the sign-off line, without that line")
    void anImportedSignOffHashesTheBlobAtItsCommit() throws Exception {
        String[] commit = new String[1];
        Path spec = anImportedSpecChangedAfterTheCommitOfItsLine(commit);

        SignOffEntry entry = specEntry("28q");

        assertAll(
            () -> assertEquals(commit[0], entry.commit(), "CONTROL: the entry's commit is the one that holds the line"),
            () -> assertEquals(shaWithoutTheLinesOfTheWords(blobAt(commit[0], spec)), entry.sha256(), "the hash is not that of the blob at the entry's commit"),
            () -> assertNotEquals(sha("the spec of 28q\nthe end\nand one more thing, written after the commit\n"), entry.sha256(),
                "the hash is that of the document now"));
    }

    @Test
    @DisplayName("(3) the audit order of an entry whose document changed after the commit of its line names the change after the sign-off")
    void theAuditOrderNamesTheChangeAfterTheSignOff() throws Exception {
        anImportedSpecChangedAfterTheCommitOfItsLine(new String[1]);

        String note = planOrder("28q").specChangeNote();

        assertTrue(note.contains("changed after its sign-off"), "the change after the sign-off is not named: '" + note + "'");
    }

    @Test
    @DisplayName("(4) a typed sign-off whose line is not committed yet keeps the rule of the document now: no commit, the hash of the document without its line")
    void aLineNotCommittedYetKeepsTheRuleOfTheDocumentNow() throws Exception {
        Sprint sprint = record.addSprint("28k", plans, null);
        Path spec = Path.of(sprint.documents().spec());
        Files.writeString(Path.of(sprint.documents().brainstorm()), "the brainstorm of 28k\n");
        Files.writeString(spec, "the spec of 28k\n");
        Files.writeString(Path.of(sprint.documents().plan()), "the plan of 28k\n");
        commit("the documents of 28k");
        Files.writeString(spec, "the spec of 28k\n" + WORDS + "\nthe end\n");
        AuditFixtures.signOffRawSpec(sprint);
        assertTrue(record.signOffTyped("28k", DocumentStep.SPEC, WORDS).applied(), "CONTROL: his typed words signed the spec");

        SignOffEntry entry = specEntry("28k");

        assertAll(
            () -> assertEquals("", entry.commit(), "the line was not committed: no commit"),
            () -> assertEquals(sha("the spec of 28k\nthe end\n"), entry.sha256(), "the hash is not that of the document now without its line"));
    }

    @Test
    @DisplayName("(5) his click (VIEW) keeps the rule of the document now: the hash of the whole document and the head as the commit")
    void hisClickKeepsTheRuleOfTheDocumentNow() throws Exception {
        Sprint sprint = record.addSprint("28v", plans, null);
        Path spec = Path.of(sprint.documents().spec());
        Files.writeString(Path.of(sprint.documents().brainstorm()), "the brainstorm of 28v\n");
        Files.writeString(spec, "the spec of 28v\n");
        Files.writeString(Path.of(sprint.documents().plan()), "the plan of 28v\n");
        String head = commit("the documents of 28v");
        String now = "the spec of 28v\nchanged after the commit\n";
        Files.writeString(spec, now);
        AuditFixtures.signOffRawSpec(sprint);
        assertTrue(record.signOff(Channel.HOST, "28v", DocumentStep.SPEC).applied(), "CONTROL: the click signed the spec");

        SignOffEntry entry = specEntry("28v");

        assertAll(
            () -> assertEquals(SignOffEntry.Way.VIEW, entry.way()),
            () -> assertEquals(head, entry.commit(), "the commit of his click is the head"),
            () -> assertEquals(sha(now), entry.sha256(), "the hash is not that of the whole document now"));
    }

    @Test
    @DisplayName("(6) StageHeads.contentAt answers the exact bytes of a committed blob, a trailing newline and multi-byte characters included, and null where it cannot")
    void contentAtAnswersTheExactBytesOrNull() throws Exception {
        Path other = Files.writeString(Files.createDirectories(plans.resolve("x")).resolve("other.md"), "another document\n");
        String before = commit("another document only");
        Path blob = plans.resolve("x").resolve("blob.md");
        // longer than one read of the process boundary (8192 bytes), and with multi-byte characters, so a character cut by a read would show
        String text = "ünï€ 日本\n".repeat(4000);
        Files.writeString(blob, text, StandardCharsets.UTF_8);
        String holding = commit("the blob");
        Path noRepository = Files.writeString(Files.createDirectories(scratch.resolve("norepository")).resolve("blob.md"), text);

        assertAll(
            () -> assertArrayEquals(text.getBytes(StandardCharsets.UTF_8), StageHeads.contentAt(blob.toString(), holding), "not the bytes of the blob"),
            () -> assertArrayEquals(Files.readAllBytes(other), StageHeads.contentAt(other.toString(), holding), "not the bytes of the other document"),
            () -> assertNull(StageHeads.contentAt(blob.toString(), before), "a commit that does not hold the file"),
            () -> assertNull(StageHeads.contentAt(blob.toString(), ""), "a blank commit"),
            () -> assertNull(StageHeads.contentAt(blob.toString(), "0".repeat(40)), "a commit that does not exist"),
            () -> assertNull(StageHeads.contentAt(noRepository.toString(), holding), "a folder that is no repository"));
    }

    @Test
    @DisplayName("(7) the path git show is given is written with forward slashes whatever the platform separator: a Windows relative path becomes the git form")
    void theGitPathOfAWindowsRelativePathUsesForwardSlashes() {
        assertAll(
            () -> assertEquals("28k/spec.md", gitPath("28k\\spec.md", "\\"), "the Windows separator is not turned into the git form"),
            () -> assertEquals("28k/spec.md", gitPath("28k/spec.md", "/"), "the Linux path changed"));
    }

    /** The relative path as git names it in {@code <commit>:<path>}: git takes forward slashes on every platform. */
    private static String gitPath(String relativeText, String separator) {
        return relativeText.replace(separator, "/");
    }
}
