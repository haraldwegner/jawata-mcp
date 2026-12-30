package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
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
import java.util.List;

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
 * 28i R1.3 A3 and F3: the three ways a spec is signed off (his click VIEW, his typed words CHAT, the line of the Import order FILE) keep ONE hash
 * and ONE commit rule. The hash is the SHA-256 of the document without the lines that carry the entry's own words (nothing is removed for his
 * click); the commit of a FILE or CHAT entry is the first commit of the plans repository that holds the line, empty while the line is not
 * committed, and looked up when the audit order is composed. The plans folder here is a real git repository under the test's scratch folder.
 */
class OneHashOneCommitForEveryWayTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Instant AT = Instant.parse("2026-12-29T11:00:00Z");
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

    private static String sha(String text) {
        return PlanRecordFile.sha256Hex(text.getBytes(StandardCharsets.UTF_8));
    }

    @Test
    @DisplayName("(a) an imported sprint whose spec holds the sign-off line quoting his words gets an audit order with no note of a change: the line is not a change")
    void anImportedSprintsOwnLineIsNoChangeInItsAuditOrder() throws Exception {
        anImportOrderInWork();
        Path spec = documents("28q", "the spec of 28q\n" + WORDS + "\n");
        commit("the spec with its sign-off line");
        found("28q", spec);

        AuditOrder order = planOrder("28q");

        assertAll(
            () -> assertEquals("FILE", order.entryWay()),
            () -> assertEquals("", order.specChangeNote(), "the spec changed after its sign-off is said of a spec whose only difference is its own line"),
            () -> assertFalse(order.briefLines().contains("changed after its sign-off"), order.briefLines()));
    }

    @Test
    @DisplayName("(b) the commit of a FILE entry is the FIRST commit of the plans repository that holds the sign-off line, even when a later commit changed the document again")
    void aFileEntrysCommitIsTheFirstCommitThatHoldsTheLine() throws Exception {
        anImportOrderInWork();
        Path spec = documents("28q", "the spec of 28q\n" + WORDS + "\n");
        String first = commit("the spec with its sign-off line");
        Files.writeString(spec, "the spec of 28q\n" + WORDS + "\nand one more thing, written later\n");
        String head = commit("the spec changed again");
        found("28q", spec);

        SignOffEntry entry = specEntry("28q");

        assertAll(
            () -> assertNotEquals(first, head, "CONTROL: two commits"),
            () -> assertEquals(first, entry.commit(), "the commit of the entry is the first one that holds the line, not the head " + head),
            () -> assertEquals(first, planOrder("28q").entryCommit()));
    }

    @Test
    @DisplayName("(c) a spec that is unchanged after the line's commit makes no note, and a spec changed after it makes the audit order name the change")
    void aSpecChangedAfterTheLinesCommitIsNamed() throws Exception {
        anImportOrderInWork();
        Path spec = documents("28q", "the spec of 28q\n" + WORDS + "\n");
        commit("the spec with its sign-off line");
        found("28q", spec);
        String unchanged = planOrder("28q").specChangeNote();
        Files.writeString(spec, "the spec of 28q\n" + WORDS + "\nedited after the sign-off\n");

        String changed = planOrder("28q").specChangeNote();

        assertAll(
            () -> assertEquals("", unchanged, "CONTROL: nothing changed after the sign-off yet"),
            () -> assertTrue(changed.contains("changed after its sign-off"), changed),
            () -> assertTrue(changed.contains("changed after its sign-off of 2026-12-20 (FILE)"),
                "the note names the date of the sign-off line and the way, and nothing else is said of the unchanged spec: " + changed));
    }

    @Test
    @DisplayName("(d) a typed sign-off whose line is not committed yet has an empty commit; once the line is committed an audit order composed afterwards carries the commit that holds the line, not the head")
    void aTypedSignOffTakesTheCommitThatHoldsItsLineWhenItIsCommitted() throws Exception {
        Sprint sprint = record.addSprint("28k", plans, null);
        Path spec = Path.of(sprint.documents().spec());
        Files.writeString(Path.of(sprint.documents().brainstorm()), "the brainstorm of 28k\n");
        Files.writeString(spec, "the spec of 28k\n");
        Files.writeString(Path.of(sprint.documents().plan()), "the plan of 28k\n");
        commit("the documents of 28k");
        Files.writeString(spec, "the spec of 28k\n" + WORDS + "\n");
        AuditFixtures.signOffRawSpec(sprint);
        assertTrue(record.signOffTyped("28k", DocumentStep.SPEC, WORDS).applied(), "CONTROL: his typed words signed the spec");
        String whileNotCommitted = specEntry("28k").commit();
        String holding = commit("the spec with his typed line");
        Files.writeString(Path.of(sprint.documents().plan()), "the plan of 28k, changed later\n");
        String head = commit("the plan changed later");

        AuditOrder order = planOrder("28k");

        assertAll(
            () -> assertEquals("", whileNotCommitted, "the line was not committed when he typed his words: no commit, and the head is not one"),
            () -> assertNotEquals(holding, head, "CONTROL: a commit after the line's"),
            () -> assertEquals("CHAT", order.entryWay()),
            () -> assertEquals(holding, order.entryCommit(), "looked up when the order is composed: the commit that holds the line, not the head " + head),
            () -> assertEquals("", order.specChangeNote()));
    }

    @Test
    @DisplayName("(e) the sha256 of a FILE entry and of a CHAT entry of the same document with the same line is one value: the SHA-256 of the document without the lines that carry the words")
    void aFileEntryAndAChatEntryOfOneDocumentHashTheSame() throws Exception {
        anImportOrderInWork();
        String text = "the spec of it\n" + WORDS + "\nthe end\n";
        Path imported = documents("28a", text);
        commit("the imported spec");
        found("28a", imported);
        Sprint typed = record.addSprint("28b", plans, null);
        Files.writeString(Path.of(typed.documents().spec()), text);
        AuditFixtures.signOffRawSpec(typed);
        assertTrue(record.signOffTyped("28b", DocumentStep.SPEC, WORDS).applied(), "CONTROL: his typed words signed the spec");
        String expected = sha("the spec of it\nthe end\n");

        assertAll(
            () -> assertEquals(expected, specEntry("28a").sha256(), "FILE"),
            () -> assertEquals(expected, specEntry("28b").sha256(), "CHAT"),
            () -> assertNotEquals(sha(text), specEntry("28a").sha256(), "not the hash of the whole document with its line"));
    }

    @Test
    @DisplayName("(f) his click (VIEW, no words) keeps hashing the whole document: no line is taken out of it")
    void hisClickHashesTheWholeDocument() throws Exception {
        Sprint sprint = record.addSprint("28v", plans, null);
        String text = "the spec of 28v\n" + WORDS + "\nthe end\n";
        Files.writeString(Path.of(sprint.documents().spec()), text);
        AuditFixtures.signOffRawSpec(sprint);
        assertTrue(record.signOff(Channel.HOST, "28v", DocumentStep.SPEC).applied(), "CONTROL: the click signed the spec");

        SignOffEntry entry = specEntry("28v");

        assertAll(
            () -> assertEquals(SignOffEntry.Way.VIEW, entry.way()),
            () -> assertEquals("", entry.words()),
            () -> assertEquals(sha(text), entry.sha256(), "the whole document, nothing removed"));
    }
}
