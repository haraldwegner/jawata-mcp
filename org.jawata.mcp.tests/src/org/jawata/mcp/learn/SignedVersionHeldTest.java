package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

import org.jawata.mcp.agent.Channel;
import org.jawata.mcp.learn.ProjectRecord.DocumentStep;
import org.jawata.mcp.learn.ProjectRecord.DocumentStepEntry;
import org.jawata.mcp.learn.ProjectRecord.DocumentStepState;
import org.jawata.mcp.learn.ProjectRecord.Sprint;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * 28i R1.1 stage 2 P102: the version of a phase's document as he signed it off is kept on the phase entry for as long as the sprint lives, in
 * the control file, and does not depend on the command history, which keeps only its last 200 entries.
 */
class SignedVersionHeldTest {

    private static final Instant SIGNED_AT = Instant.parse("2026-12-13T10:00:00Z");

    @TempDir
    Path folder;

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

    /** A record kept in {@code file} whose clock is {@code clock}. */
    private static ProjectRecord kept(Path file, Clock clock) {
        PlanLedger ledger = new PlanLedger();
        ProjectRecord record = new ProjectRecord(ledger, ledger.getPlanRecordFile(), clock);
        ledger.getPlanRecordFile().keepRecord(record, file);
        return record;
    }

    private Path controlFile() {
        return folder.resolve("project-control.json");
    }

    /** Writes the spec document with {@code text} and returns its path. */
    private String spec(String text) throws IOException {
        Path spec = folder.resolve("spec.md");
        Files.writeString(spec, text);
        return spec.toString();
    }

    /** A sprint "s" in {@code record} whose SPEC phase has the document at {@code document}. */
    private static Sprint sprintWithSpec(ProjectRecord record, String document) {
        Sprint sprint = record.addSprint("s");
        sprint.setDocumentStep(DocumentStep.SPEC, document, DocumentStepState.NOT_STARTED);
        return sprint;
    }

    private static String shaOf(String text) {
        return PlanRecordFile.sha256Hex(text.getBytes(StandardCharsets.UTF_8));
    }

    /** The stored control file with the SPEC phase of its first sprint changed by {@code change}, written back. */
    private void editStoredSpec(java.util.function.Consumer<ObjectNode> change) throws IOException {
        ObjectMapper json = new ObjectMapper();
        JsonNode root = json.readTree(Files.readAllBytes(controlFile()));
        change.accept((ObjectNode) root.path("sprints").get(0).path("documentSteps").path("SPEC"));
        Files.write(controlFile(), json.writeValueAsBytes(root));
    }

    @Test
    @DisplayName("P102: after sign_off the SPEC entry carries the SHA-256 of the document's bytes as signed and the clock's instant; editing the document afterwards does not change it")
    void theSignedVersionIsTheOneAtSigning() throws IOException {
        ProjectRecord record = kept(controlFile(), Clock.fixed(SIGNED_AT, ZoneOffset.UTC));
        Sprint sprint = sprintWithSpec(record, spec("as signed"));

        AuditFixtures.signOffRawSpec(sprint);
        assertTrue(record.signOff(Channel.HOST, "s", DocumentStep.SPEC).applied());
        Files.writeString(folder.resolve("spec.md"), "edited after the signing");

        DocumentStepEntry entry = sprint.documentStep(DocumentStep.SPEC);
        assertNotNull(entry.signed(), "the signed phase carries its signed version");
        assertAll(
            () -> assertEquals(DocumentStepState.DONE, entry.state()),
            () -> assertEquals(shaOf("as signed"), entry.signed().sha256(), "the bytes at the signing"),
            () -> assertNotEquals(shaOf("edited after the signing"), entry.signed().sha256(), "not the file as it is now"),
            () -> assertEquals(SIGNED_AT, entry.signed().at()));
    }

    @Test
    @DisplayName("P102: the signed version is still held after 201 later commands have pushed the sign_off out of the 200-entry history")
    void theSignedVersionOutlivesTheHistory() throws IOException {
        ProjectRecord record = kept(controlFile(), Clock.fixed(SIGNED_AT, ZoneOffset.UTC));
        Sprint sprint = sprintWithSpec(record, spec("as signed"));
        AuditFixtures.signOffRawSpec(sprint);
        assertTrue(record.signOff(Channel.HOST, "s", DocumentStep.SPEC).applied());
        assertTrue(record.history().stream().anyMatch(entry -> entry.name().equals("sign_off")), "the sign_off is in the history first");

        for (int command = 0; command < 201; command++) {
            assertTrue(record.run(Channel.HOST).applied());
        }

        DocumentStepEntry entry = sprint.documentStep(DocumentStep.SPEC);
        assertAll(
            () -> assertEquals(200, record.history().size()),
            () -> assertFalse(record.history().stream().anyMatch(held -> held.name().equals("sign_off")), "the history dropped the sign_off"),
            () -> assertNotNull(entry.signed()),
            () -> assertEquals(shaOf("as signed"), entry.signed().sha256()),
            () -> assertEquals(SIGNED_AT, entry.signed().at()));
    }

    @Test
    @DisplayName("P102: the signed version survives a file round trip, and the control file holds it as {sha256, at} inside the phase")
    void theSignedVersionSurvivesTheFile() throws IOException {
        ProjectRecord record = kept(controlFile(), Clock.fixed(SIGNED_AT, ZoneOffset.UTC));
        Sprint sprint = sprintWithSpec(record, spec("as signed"));
        AuditFixtures.signOffRawSpec(sprint);
        assertTrue(record.signOff(Channel.HOST, "s", DocumentStep.SPEC).applied());
        DocumentStepEntry before = sprint.documentStep(DocumentStep.SPEC);

        JsonNode stored = new ObjectMapper().readTree(Files.readAllBytes(controlFile())).path("sprints").get(0).path("documentSteps").path("SPEC");
        DocumentStepEntry back = ProjectRecord.keptInFile(controlFile(), null).sprint("s").orElseThrow().documentStep(DocumentStep.SPEC);

        assertAll(
            () -> assertTrue(stored.path("signed").isObject(), "the phase object holds a signed object"),
            () -> assertEquals(shaOf("as signed"), stored.path("signed").path("sha256").asText()),
            () -> assertEquals(SIGNED_AT.toString(), stored.path("signed").path("at").asText()),
            () -> assertEquals(2, stored.path("signed").size(), "only sha256 and at"),
            () -> assertEquals(DocumentStepState.DONE, back.state()),
            () -> assertEquals(before.document(), back.document()),
            () -> assertEquals(before.signed(), back.signed()));
    }

    @Test
    @DisplayName("P102, restated by R1.3 S4: a second sign_off after the document changed appends an entry; the latest entry governs the signed version (new sha, new instant) and the first stays")
    void aSecondSignOffAppendsAndTheLatestEntryGovernsTheSignedVersion() throws IOException {
        MovingClock clock = new MovingClock(SIGNED_AT);
        ProjectRecord record = kept(controlFile(), clock);
        Sprint sprint = sprintWithSpec(record, spec("first version"));
        AuditFixtures.signOffRawSpec(sprint);
        assertTrue(record.signOff(Channel.HOST, "s", DocumentStep.SPEC).applied());
        Instant later = SIGNED_AT.plusSeconds(3600);
        clock.moveTo(later);
        Files.writeString(folder.resolve("spec.md"), "second version");
        AuditFixtures.signOffRawSpec(sprint);

        assertTrue(record.signOff(Channel.HOST, "s", DocumentStep.SPEC).applied());

        DocumentStepEntry entry = sprint.documentStep(DocumentStep.SPEC);
        assertAll(
            () -> assertEquals(shaOf("second version"), entry.signed().sha256()),
            () -> assertEquals(later, entry.signed().at()),
            () -> assertEquals(2, entry.entries().size(), "the second sign-off is a second entry"),
            () -> assertEquals(shaOf("first version"), entry.entries().get(0).sha256(), "the first entry stays"));
    }

    @Test
    @DisplayName("P102: a phase never signed off has no signed version; P103: a plan approved with approve_plan holds the plan document's SHA-256 and the clock's instant as its signed version")
    void aDocumentStepNotSignedOffHasNoSignedVersionAndAnApprovedPlanHoldsItsOwn() throws IOException {
        ProjectRecord record = kept(controlFile(), Clock.fixed(SIGNED_AT, ZoneOffset.UTC));
        Sprint sprint = sprintWithSpec(record, spec("as signed"));
        Files.writeString(folder.resolve("plan.md"), "the plan as approved");
        sprint.setDocumentStep(DocumentStep.PLAN, folder.resolve("plan.md").toString(), DocumentStepState.NOT_STARTED);
        AuditFixtures.signOffSpecPlan(sprint);

        assertTrue(record.approvePlan(Channel.HOST, "s", "").applied());

        assertAll(
            () -> assertNull(sprint.documentStep(DocumentStep.SPEC).signed(), "never signed"),
            () -> assertNull(sprint.documentStep(DocumentStep.BRAINSTORM).signed(), "never set"),
            () -> assertEquals(DocumentStepState.DONE, sprint.documentStep(DocumentStep.PLAN).state()),
            () -> assertNotNull(sprint.documentStep(DocumentStep.PLAN).signed(), "approve_plan holds the plan's own version"),
            () -> assertEquals(shaOf("the plan as approved"), sprint.documentStep(DocumentStep.PLAN).signed().sha256(), "the plan document's SHA-256"),
            () -> assertEquals(SIGNED_AT, sprint.documentStep(DocumentStep.PLAN).signed().at(), "the clock's instant"));
    }

    @Test
    @DisplayName("P102: an older control file whose DONE phase has no signed object reads as DONE with no signed version")
    void anOlderFileReadsAsNotSigned() throws IOException {
        Files.writeString(controlFile(), """
            {"sprints":[
              {"name":"old","phases":{"SPEC":{"document":"spec.md","state":"DONE"}},"stages":[]}
            ]}
            """);

        DocumentStepEntry entry = ProjectRecord.keptInFile(controlFile(), null).sprint("old").orElseThrow().documentStep(DocumentStep.SPEC);

        assertAll(
            () -> assertEquals(DocumentStepState.DONE, entry.state()),
            () -> assertEquals("spec.md", entry.document()),
            () -> assertNull(entry.signed()),
            () -> assertFalse(Files.exists(folder.resolve("project-control.json.corrupt")), "the file was not moved aside"));
    }

    @Test
    @DisplayName("P102: a signed object with an unreadable at fails the read strictly: the file is moved aside and the new record starts empty")
    void anUnreadableSignedInstantMovesTheFileAside() throws IOException {
        ProjectRecord record = kept(controlFile(), Clock.fixed(SIGNED_AT, ZoneOffset.UTC));
        AuditFixtures.signOffRawSpec(sprintWithSpec(record, spec("as signed")));
        assertTrue(record.signOff(Channel.HOST, "s", DocumentStep.SPEC).applied());
        editStoredSpec(spec -> ((ObjectNode) spec.path("signed")).put("at", "not an instant"));

        ProjectRecord restored = ProjectRecord.keptInFile(controlFile(), null);

        assertAll(
            () -> assertTrue(Files.exists(folder.resolve("project-control.json.corrupt")), "the file was moved aside"),
            () -> assertTrue(restored.sprint("s").map(sprint -> sprint.documentStep(DocumentStep.SPEC).signed() == null).orElse(true),
                "the record starts as far as it got: no signed version of the bad stored object is held"));
    }

    @Test
    @DisplayName("P102: a phase whose stored state is not DONE ignores a signed object in the file")
    void aDocumentStepNotDoneIgnoresASignedObject() throws IOException {
        ProjectRecord record = kept(controlFile(), Clock.fixed(SIGNED_AT, ZoneOffset.UTC));
        AuditFixtures.signOffRawSpec(sprintWithSpec(record, spec("as signed")));
        assertTrue(record.signOff(Channel.HOST, "s", DocumentStep.SPEC).applied());
        editStoredSpec(spec -> spec.put("state", DocumentStepState.IN_PROGRESS.name()));

        DocumentStepEntry entry = ProjectRecord.keptInFile(controlFile(), null).sprint("s").orElseThrow().documentStep(DocumentStep.SPEC);

        assertAll(
            () -> assertNotEquals(DocumentStepState.DONE, entry.state()),
            () -> assertNull(entry.signed()),
            () -> assertFalse(Files.exists(folder.resolve("project-control.json.corrupt")), "the file was not moved aside"));
    }
}
