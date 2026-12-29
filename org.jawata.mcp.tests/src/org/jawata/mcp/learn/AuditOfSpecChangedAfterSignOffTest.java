package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

import org.jawata.mcp.agent.Channel;
import org.jawata.mcp.learn.Audit.Gate;
import org.jawata.mcp.learn.ProjectRecord.DocumentStep;
import org.jawata.mcp.learn.ProjectRecord.SignOffEntry;
import org.jawata.mcp.learn.ProjectRecord.Sprint;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 28i R1.3 S4 group D, D6 and D5 (e): the order of a plan audit names the sign-off entry that governs the spec (its way, date and commit) and says
 * when the spec changed after that sign-off; the entry's own sign-off line, written into the spec by whoever wrote the entry, is no change.
 */
class AuditOfSpecChangedAfterSignOffTest {

    private static final Instant AT = Instant.parse("2026-12-29T12:00:00Z");
    private static final String DATE = "2026-12-29";
    private static final String WORDS = "Sign off the spec. It is right, I read it twice.";

    @TempDir
    Path scratch;

    private ProjectRecord record;
    private Sprint sprint;
    private Path spec;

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
    void aRecordKeptInAFileWithASprintOfRealDocuments() throws Exception {
        PlanLedger ledger = new PlanLedger();
        record = new ProjectRecord(ledger, ledger.getPlanRecordFile(), new FixedClock());
        ledger.getPlanRecordFile().keepRecord(record, scratch.resolve("project-control.json"));
        Path plans = Files.createDirectory(scratch.resolve("plans"));
        sprint = record.addSprint("28k", plans, null);
        spec = Path.of(sprint.documents().spec());
        Files.writeString(Path.of(sprint.documents().brainstorm()), "the brainstorm of 28k");
        Files.writeString(spec, "the spec of 28k\n");
        Files.writeString(Path.of(sprint.documents().plan()), "the plan of 28k\n");
    }

    private void signedByHisClick() {
        AuditFixtures.signOffRawSpec(sprint);
        assertTrue(record.signOff(Channel.HOST, "28k", DocumentStep.SPEC).applied(), "CONTROL: the click signed the spec");
    }

    private void signedByTypedWords() {
        AuditFixtures.signOffRawSpec(sprint);
        assertTrue(record.signOffTyped("28k", DocumentStep.SPEC, WORDS).applied(), "CONTROL: his typed words signed the spec");
    }

    private AuditOrder planOrder() {
        AuditOrder.Result result = record.auditOrder(new AuditOrder("28k", Gate.SPEC_PLAN, ""));
        assertFalse(result.refused(), result.refusal());
        return result.order();
    }

    @Test
    @DisplayName("a spec edited after its sign-off makes the composed order name the change after the sign-off, with the entry's date and way")
    void aSpecEditedAfterItsSignOffIsNamedInTheOrder() throws Exception {
        signedByHisClick();
        Files.writeString(spec, "the spec of 28k, edited after the sign-off\n");

        AuditOrder order = planOrder();

        assertAll(
            () -> assertTrue(order.specChangeNote().contains("changed after its sign-off"), order.specChangeNote()),
            () -> assertTrue(order.specChangeNote().contains(DATE), order.specChangeNote()),
            () -> assertTrue(order.specChangeNote().contains("VIEW"), order.specChangeNote()),
            () -> assertEquals("VIEW", order.entryWay()),
            () -> assertTrue(order.briefLines().contains(order.specChangeNote()), order.briefLines()));
    }

    @Test
    @DisplayName("a spec that only gained the entry's own sign-off line after the sign-off makes no note of a change")
    void aSpecThatOnlyGainedTheEntrysOwnLineMakesNoNote() throws Exception {
        signedByTypedWords();
        Files.writeString(spec, "the spec of 28k\n" + WORDS + "\n");

        AuditOrder order = planOrder();

        assertAll(
            () -> assertEquals("", order.specChangeNote()),
            () -> assertEquals("CHAT", order.entryWay()),
            () -> assertFalse(order.briefLines().contains("changed after its sign-off"), order.briefLines()));
    }

    @Test
    @DisplayName("a spec that gained the entry's own line AND another edit makes the note")
    void aSpecThatGainedTheEntrysLineAndAnotherEditMakesTheNote() throws Exception {
        signedByTypedWords();
        Files.writeString(spec, "the spec of 28k, and one more thing\n" + WORDS + "\n");

        AuditOrder order = planOrder();

        assertAll(
            () -> assertTrue(order.specChangeNote().contains("changed after its sign-off"), order.specChangeNote()),
            () -> assertTrue(order.specChangeNote().contains(DATE), order.specChangeNote()),
            () -> assertTrue(order.specChangeNote().contains("CHAT"), order.specChangeNote()));
    }

    @Test
    @DisplayName("a spec not changed after its sign-off makes no note, and the order names the entry that governs it")
    void aSpecNotChangedMakesNoNote() {
        signedByHisClick();

        AuditOrder order = planOrder();
        SignOffEntry entry = sprint.documentStep(DocumentStep.SPEC).entries().get(0);

        assertAll(
            () -> assertEquals("", order.specChangeNote()),
            () -> assertEquals("VIEW", order.entryWay()),
            () -> assertEquals(entry.commit(), order.entryCommit()),
            () -> assertEquals(entry.sha256(), order.baselineSha()));
    }

    @Test
    @DisplayName("a second sign-off entry after a change makes the note vanish for the document as it now stands: the latest entry governs")
    void aSecondEntryAfterAChangeTakesTheNoteAway() throws Exception {
        signedByHisClick();
        Files.writeString(spec, "the spec of 28k, edited after the first sign-off\n");
        AuditOrder changed = planOrder();

        assertTrue(record.signOffTyped("28k", DocumentStep.SPEC, "Sign off the edited spec.").applied(), "CONTROL: a second entry was made");
        AuditOrder signedAgain = planOrder();

        assertAll(
            () -> assertTrue(changed.specChangeNote().contains("changed after its sign-off"), "CONTROL: the first entry saw the change: " + changed.specChangeNote()),
            () -> assertEquals(2, sprint.documentStep(DocumentStep.SPEC).entries().size()),
            () -> assertEquals("", signedAgain.specChangeNote()),
            () -> assertEquals("CHAT", signedAgain.entryWay()));
    }
}
