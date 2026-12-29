package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;

import org.jawata.mcp.agent.Channel;
import org.jawata.mcp.learn.ProjectRecord.DocumentStep;
import org.jawata.mcp.learn.ProjectRecord.DocumentStepEntry;
import org.jawata.mcp.learn.ProjectRecord.DocumentStepState;
import org.jawata.mcp.learn.ProjectRecord.SignOffEntry;
import org.jawata.mcp.learn.ProjectRecord.SignOffEntry.Way;
import org.jawata.mcp.learn.ProjectRecord.Sprint;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * 28i R1.3 S4 group A, D5 (a) and (b, way a): each sign-off of a document step is an entry of the step (date, his words, the way, the document's
 * path, the plans-repository commit and the document's SHA-256); entries append, the latest governs the signed version, the earlier ones stay as
 * history; his click in the dashboard is the way VIEW with no words.
 */
class SignOffEntriesTest {

    private static final Instant FIRST_AT = Instant.parse("2026-12-20T10:00:00Z");
    private static final ObjectMapper JSON = new ObjectMapper();

    @TempDir
    Path scratch;

    private Path plans;
    private Path spec;
    private Path file;
    private MovingClock clock;
    private ProjectRecord record;
    private Sprint sprint;

    /** A clock whose instant the test moves. */
    private static final class MovingClock extends Clock {
        private Instant now;

        MovingClock(Instant now) {
            this.now = now;
        }

        void moveTo(Instant to) {
            now = to;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    @BeforeEach
    void aSprintWhoseSpecLiesInAPlansRepository() throws IOException, InterruptedException {
        plans = Files.createDirectory(scratch.resolve("plans"));
        AuditFixtures.git(plans, "init", "-q");
        spec = plans.resolve("spec.md");
        Files.writeString(spec, "the first version");
        AuditFixtures.git(plans, "add", "spec.md");
        AuditFixtures.git(plans, "commit", "-q", "-m", "the first version");
        file = scratch.resolve("project-control.json");
        clock = new MovingClock(FIRST_AT);
        PlanLedger ledger = new PlanLedger();
        record = new ProjectRecord(ledger, ledger.getPlanRecordFile(), clock);
        ledger.getPlanRecordFile().keepRecord(record, file);
        sprint = record.addSprint("s");
        sprint.setDocumentStep(DocumentStep.SPEC, spec.toString(), DocumentStepState.NOT_STARTED);
        AuditFixtures.signOffRawSpec(sprint);
    }

    private static String shaOf(String text) {
        return PlanRecordFile.sha256Hex(text.getBytes(StandardCharsets.UTF_8));
    }

    private String head() throws IOException, InterruptedException {
        return AuditFixtures.git(plans, "rev-parse", "HEAD");
    }

    /** His click, given when the document holds {@code text} and the clock stands at {@code at}; the document is committed first. */
    private String clickWhenTheDocumentIs(String text, Instant at) throws IOException, InterruptedException {
        Files.writeString(spec, text);
        AuditFixtures.git(plans, "commit", "-q", "-a", "--allow-empty", "-m", text);
        clock.moveTo(at);
        AuditFixtures.signOffRawSpec(sprint);
        assertTrue(record.signOff(Channel.HOST, "s", DocumentStep.SPEC).applied());
        return head();
    }

    private JsonNode shownEntries() {
        for (JsonNode shown : ProjectSnapshot.of(record).path("sprints")) {
            if (shown.path("name").asText().equals("s")) {
                for (JsonNode step : shown.path("documentSteps")) {
                    if (step.path("documentStep").asText().equals("SPEC")) {
                        return step.path("entries");
                    }
                }
            }
        }
        throw new AssertionError("no SPEC step of sprint s in the snapshot");
    }

    @Test
    @DisplayName("his click on a document step makes one entry: the way VIEW, no words, the document's path, the SHA-256 of its bytes and the commit that holds it")
    void hisClickMakesOneEntry() throws IOException, InterruptedException {
        String commit = clickWhenTheDocumentIs("the first version", FIRST_AT);

        List<SignOffEntry> entries = sprint.documentStep(DocumentStep.SPEC).entries();
        assertAll(
            () -> assertEquals(1, entries.size()),
            () -> assertEquals(Way.VIEW, entries.get(0).way()),
            () -> assertEquals("", entries.get(0).words()),
            () -> assertEquals(FIRST_AT, entries.get(0).at()),
            () -> assertEquals(spec.toString(), entries.get(0).document()),
            () -> assertEquals(shaOf("the first version"), entries.get(0).sha256()),
            () -> assertEquals(commit, entries.get(0).commit()),
            () -> assertEquals(1, shownEntries().size(), "the snapshot carries it under the step"),
            () -> assertEquals("VIEW", shownEntries().get(0).path("way").asText()),
            () -> assertEquals(commit, shownEntries().get(0).path("commit").asText()));
    }

    @Test
    @DisplayName("a second sign-off of the same step after the document changed makes a SECOND entry: both are in the snapshot in order, the latest holds the new sha, the first is unchanged")
    void aSecondSignOffAppends() throws IOException, InterruptedException {
        clickWhenTheDocumentIs("the first version", FIRST_AT);
        SignOffEntry first = sprint.documentStep(DocumentStep.SPEC).entries().get(0);
        Instant later = FIRST_AT.plusSeconds(3600);

        String secondCommit = clickWhenTheDocumentIs("the second version", later);

        List<SignOffEntry> entries = sprint.documentStep(DocumentStep.SPEC).entries();
        JsonNode shown = shownEntries();
        assertAll(
            () -> assertEquals(2, entries.size(), "the entries the snapshot shows: " + shown),
            () -> assertEquals(first, entries.get(0), "the first entry is as it was"),
            () -> assertEquals(shaOf("the second version"), entries.get(1).sha256()),
            () -> assertEquals(later, entries.get(1).at()),
            () -> assertEquals(secondCommit, entries.get(1).commit()),
            () -> assertEquals(shaOf("the second version"), sprint.documentStep(DocumentStep.SPEC).signed().sha256(), "the latest entry governs the signed version"),
            () -> assertEquals(2, shown.size()),
            () -> assertEquals(shaOf("the first version"), shown.get(0).path("sha256").asText()),
            () -> assertEquals(shaOf("the second version"), shown.get(1).path("sha256").asText()));
    }

    @Test
    @DisplayName("the step is DONE after the first entry and stays DONE after the second")
    void theStepStaysDone() throws IOException, InterruptedException {
        clickWhenTheDocumentIs("the first version", FIRST_AT);
        DocumentStepEntry afterTheFirst = sprint.documentStep(DocumentStep.SPEC);
        clickWhenTheDocumentIs("the second version", FIRST_AT.plusSeconds(60));
        DocumentStepEntry afterTheSecond = sprint.documentStep(DocumentStep.SPEC);

        assertAll(
            () -> assertEquals(DocumentStepState.DONE, afterTheFirst.state()),
            () -> assertEquals(1, afterTheFirst.entries().size()),
            () -> assertEquals(DocumentStepState.DONE, afterTheSecond.state()),
            () -> assertEquals(2, afterTheSecond.entries().size()));
    }

    @Test
    @DisplayName("a record file saved with entries and read again holds the same entries in the same order")
    void theFileKeepsTheEntries() throws IOException, InterruptedException {
        clickWhenTheDocumentIs("the first version", FIRST_AT);
        clickWhenTheDocumentIs("the second version", FIRST_AT.plusSeconds(60));
        List<SignOffEntry> before = sprint.documentStep(DocumentStep.SPEC).entries();

        List<SignOffEntry> back = ProjectRecord.keptInFile(file, null).sprint("s").orElseThrow().documentStep(DocumentStep.SPEC).entries();

        assertAll(
            () -> assertEquals(2, before.size()),
            () -> assertEquals(before, back));
    }

    @Test
    @DisplayName("a record file of the old shape (a step with signed and no entries) loads as one VIEW entry with the old sha and the old date")
    void anOldFileLoadsAsOneViewEntry() throws IOException, InterruptedException {
        clickWhenTheDocumentIs("the first version", FIRST_AT);
        JsonNode root = JSON.readTree(Files.readAllBytes(file));
        ObjectNode step = (ObjectNode) root.path("sprints").get(0).path("documentSteps").path("SPEC");
        step.remove("entries");
        Files.write(file, JSON.writeValueAsBytes(root));

        DocumentStepEntry back = ProjectRecord.keptInFile(file, null).sprint("s").orElseThrow().documentStep(DocumentStep.SPEC);

        assertAll(
            () -> assertTrue(step.path("signed").isObject(), "the premise: the file holds signed and no entries"),
            () -> assertEquals(1, back.entries().size()),
            () -> assertEquals(Way.VIEW, back.entries().get(0).way()),
            () -> assertEquals(shaOf("the first version"), back.entries().get(0).sha256()),
            () -> assertEquals(FIRST_AT, back.entries().get(0).at()),
            () -> assertEquals(DocumentStepState.DONE, back.state()));
    }
}
