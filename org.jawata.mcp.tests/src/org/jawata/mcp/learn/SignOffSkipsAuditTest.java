package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

import org.jawata.mcp.agent.Channel;
import org.jawata.mcp.learn.ProjectRecord.Answer;
import org.jawata.mcp.learn.ProjectRecord.AuditStep;
import org.jawata.mcp.learn.ProjectRecord.DocumentStep;
import org.jawata.mcp.learn.ProjectRecord.DocumentStepState;
import org.jawata.mcp.learn.ProjectRecord.SignOffEntry.Way;
import org.jawata.mcp.learn.ProjectRecord.Sprint;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * 28i R1.3 S4 group B, D5 (d, dashboard way): his right-click Skip audit is the existing override from his channel with the how VIEW; it marks the
 * audit skipped with his words and the date, and his sign-off by click then goes through where it was refused before.
 */
class SignOffSkipsAuditTest {

    private static final Instant AT = Instant.parse("2026-12-29T11:00:00Z");
    private static final String QUESTION = "Skip the audit of the spec of s? It will let the spec sign-off through.";

    @TempDir
    Path scratch;

    private ProjectRecord record;
    private Sprint sprint;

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
    void aSprintWhoseSpecHasNoAudit() throws IOException {
        Path spec = scratch.resolve("spec.md");
        Files.writeString(spec, "the spec");
        PlanLedger ledger = new PlanLedger();
        record = new ProjectRecord(ledger, ledger.getPlanRecordFile(), new FixedClock());
        ledger.getPlanRecordFile().keepRecord(record, scratch.resolve("project-control.json"));
        sprint = record.addSprint("s");
        sprint.setDocumentStep(DocumentStep.SPEC, spec.toString(), DocumentStepState.NOT_STARTED);
    }

    private JsonNode shownSpecAudit() {
        for (JsonNode shown : ProjectSnapshot.of(record).path("sprints")) {
            if (shown.path("name").asText().equals("s")) {
                for (JsonNode step : shown.path("documentSteps")) {
                    if (step.path("documentStep").asText().equals("SPEC")) {
                        return step.path("audit");
                    }
                }
            }
        }
        throw new AssertionError("no SPEC step of sprint s in the snapshot");
    }

    @Test
    @DisplayName("his right-click Skip audit (the override from his channel with the how VIEW) marks the audit skipped with his words and the date; his sign-off by click then goes through where it was refused, and the snapshot's audit row shows skipped with how VIEW")
    void skipAuditThenTheClickSignsOff() {
        Answer before = record.signOff(Channel.HOST, "s", DocumentStep.SPEC);
        Answer skip = record.override(Channel.HOST, "s", AuditStep.spec(), QUESTION, org.jawata.mcp.learn.ReleaseOrder.How.VIEW);
        JsonNode audit = shownSpecAudit();
        Answer after = record.signOff(Channel.HOST, "s", DocumentStep.SPEC);

        assertAll(
            () -> assertFalse(before.applied(), "CONTROL: with the audit missing the click was refused"),
            () -> assertTrue(skip.applied(), skip.reason()),
            () -> assertEquals("overridden", audit.path("state").asText()),
            () -> assertEquals("VIEW", audit.path("skipped").path("how").asText()),
            () -> assertEquals(QUESTION, audit.path("skipped").path("words").asText()),
            () -> assertEquals(AT.toString(), audit.path("skipped").path("at").asText()),
            () -> assertTrue(after.applied(), after.reason()),
            () -> assertEquals(Way.VIEW, sprint.documentStep(DocumentStep.SPEC).entries().get(0).way()),
            () -> assertEquals(DocumentStepState.DONE, sprint.documentStep(DocumentStep.SPEC).state()));
    }
}
