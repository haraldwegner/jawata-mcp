package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.List;

import org.jawata.mcp.learn.Audit.Gate;
import org.jawata.mcp.learn.Audit.Verdict;
import org.jawata.mcp.learn.ProjectRecord.Sprint;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * 28i R1.1 R-A1: the audit row of the snapshot carries {@code awaitsSignature}, written from {@link Audit#awaitsSignature()} of the record's own
 * audit, so that the page reads the engine's choice and does not copy it.
 */
class ProjectSnapshotAwaitsSignatureTest {

    private static final Instant SIGNED_AT = Instant.parse("2026-12-13T10:00:00Z");
    private static final Audit.Source HIRED = new Audit.Hired("hire-7");

    private final ProjectRecord record = ProjectRecord.inMemory();

    @org.junit.jupiter.api.io.TempDir
    java.nio.file.Path scratch;

    /** Sprint 28p holding a hired audit (spec), an imported unsigned audit (plan) and an imported signed audit (checkpoint C1), in that order. */
    private Sprint sprintWithThreeAudits() {
        Sprint sprint = record.addSprint("28p");
        AuditFixtures.record(sprint, Gate.RAW_SPEC, "", Verdict.SIGN_OFF, "b", "a", HIRED);
        AuditFixtures.record(sprint, Gate.SPEC_PLAN, "", Verdict.SIGN_OFF, "b", "a", new Audit.Imported("unsigned.md", "filesha", null));
        AuditFixtures.record(sprint, Gate.CHECKPOINT, "C1", Verdict.REFUSE, "", "a", new Audit.Imported("signed.md", "filesha", SIGNED_AT));
        return sprint;
    }

    private JsonNode auditRowsOfTheSnapshot() {
        for (JsonNode sprint : ProjectSnapshot.of(record).path("sprints")) {
            if ("28p".equals(sprint.path("name").asText())) {
                return sprint.path("audits");
            }
        }
        throw new AssertionError("sprint 28p is not in the snapshot");
    }

    private List<Audit> auditsOfTheRecord() {
        return record.sprints().stream().filter(sprint -> sprint.name().equals("28p")).findFirst().orElseThrow().audits();
    }

    @Test
    @DisplayName("(5) the awaitsSignature of each audit row of a sprint with one hired, one imported unsigned and one imported signed audit is true only for the imported unsigned one, each read against Audit#awaitsSignature of the record's own audit")
    void eachRowCarriesWhatTheAuditSays() {
        sprintWithThreeAudits();

        JsonNode rows = auditRowsOfTheSnapshot();
        List<Audit> audits = auditsOfTheRecord();

        assertEquals(3, rows.size());
        assertEquals(3, audits.size());
        int awaiting = 0;
        for (int at = 0; at < rows.size(); at++) {
            JsonNode row = rows.get(at);
            assertTrue(row.has("awaitsSignature"), "the row of " + audits.get(at).id() + " has no awaitsSignature key: " + row);
            assertTrue(row.path("awaitsSignature").isBoolean(), "a boolean: " + row);
            assertEquals(audits.get(at).id(), row.path("id").asText());
            assertEquals(audits.get(at).awaitsSignature(), row.path("awaitsSignature").asBoolean(), "row " + row.path("id").asText());
            awaiting += audits.get(at).awaitsSignature() ? 1 : 0;
        }
        assertEquals(1, awaiting, "the control: exactly one of the three audits awaits, so the three rows differ");
        assertEquals("unsigned.md", rows.get(1).path("file").asText(), "the one that awaits is the imported unsigned one");
        assertTrue(rows.get(1).path("awaitsSignature").asBoolean());
    }

    @Test
    @DisplayName("(6) the audit rows of a found sprint with three imported audit files await a signature before the import by order and none does after it")
    void theUnsignedRowBecomesFalseAfterTheImportByOrder() throws java.io.IOException {
        String audit = java.nio.file.Files.writeString(scratch.resolve("audit.md"), "VERDICT: SIGN-OFF\n").toString();
        assertTrue(record.found("28p", ProjectRecord.Documents.none(), List.of(),
            List.of(new ProjectRecord.FoundAudit(Gate.RAW_SPEC, "", audit, 0), new ProjectRecord.FoundAudit(Gate.SPEC_PLAN, "", audit, 0),
                new ProjectRecord.FoundAudit(Gate.CHECKPOINT, "C1", audit, 0)),
            List.of(), List.of(), null, null, null).applied());
        assertTrue(auditsOfTheRecord().stream().allMatch(Audit::awaitsSignature), "before: every imported audit of the found sprint awaits");

        ImportOrderInWork.importOrderInWork(record);
        assertTrue(record.importedByOrder("28p").applied());

        JsonNode rows = auditRowsOfTheSnapshot();
        List<Audit> audits = auditsOfTheRecord();
        for (int at = 0; at < rows.size(); at++) {
            assertEquals(audits.get(at).awaitsSignature(), rows.get(at).path("awaitsSignature").asBoolean(), "row " + rows.get(at).path("id").asText());
            assertEquals(false, rows.get(at).path("awaitsSignature").asBoolean(), "after: no row awaits, " + rows.get(at));
        }
    }
}
