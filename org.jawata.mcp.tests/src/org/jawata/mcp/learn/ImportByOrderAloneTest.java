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
import java.util.List;

import org.jawata.mcp.agent.Channel;
import org.jawata.mcp.learn.ProjectRecord.Answer;
import org.jawata.mcp.learn.ProjectRecord.AuditStep;
import org.jawata.mcp.learn.ProjectRecord.DocumentStep;
import org.jawata.mcp.learn.ProjectRecord.DocumentStepState;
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
 * 28i R1.3 S4 group C1a, D5 (d) and (f): while his Import order is in work, main's {@code sprint_found} takes a found sprint straight to OPEN with
 * its sign-off lines as FILE entries and its audits counted, with no {@code import_sprint} and no {@code sign_import}; an imported sign-off whose
 * audit has no file marks the audit skipped "by his sign-off of &lt;date&gt;", and an audit file that exists is imported, never overridden.
 */
class ImportByOrderAloneTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Instant AT = Instant.parse("2026-12-29T11:00:00Z");

    @TempDir
    Path scratch;

    private ProjectRecord record;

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
    void aRecordKeptInAFile() {
        PlanLedger ledger = new PlanLedger();
        record = new ProjectRecord(ledger, ledger.getPlanRecordFile(), new FixedClock());
        ledger.getPlanRecordFile().keepRecord(record, scratch.resolve("project-control.json"));
    }

    private void anImportOrderInWork() {
        assertTrue(record.giveOrder(Channel.HOST, "IMPORT", "/plans").applied(), "CONTROL: the order was given");
        assertTrue(record.handOnTheNextOrder().isPresent(), "CONTROL: the order was handed on, so it is in work");
    }

    private String file(String name, String text) throws IOException {
        Path path = scratch.resolve(name);
        Files.writeString(path, text);
        return path.toString();
    }

    /** The sprint_found call: a spec document, one sign-off line of the SPEC step, and an audit file when {@code withAudit}. */
    private ToolResponse found(String name, boolean withAudit, String date, String words) throws IOException {
        return found(name, withAudit, date, words, "VERDICT: SIGN-OFF");
    }

    private ToolResponse found(String name, boolean withAudit, String date, String words, String auditText) throws IOException {
        ObjectNode call = JSON.createObjectNode().put("action", "sprint_found").put("name", name);
        call.putObject("documents").put("spec", file("spec.md", "the spec"));
        call.withArray("stages").addObject().put("id", "1.1").put("title", "First").put("origin", "from the plan").put("releaseAdvice", "no");
        if (withAudit) {
            call.withArray("audits").addObject().put("gate", "RAW_SPEC").put("file", file("a1.md", auditText)).put("round", 0);
        }
        ObjectNode line = call.withArray("signOffs").addObject().put("documentStep", "SPEC").put("file", file("spec-signoff.md", "signed"));
        if (date != null) {
            line.put("date", date);
        }
        if (words != null) {
            line.put("words", words);
        }
        return new ProjectTool(() -> null, null, record).execute(call);
    }

    @Test
    @DisplayName("with an Import order in work, one sprint_found with a sign-off line and an audit file leaves the sprint OPEN, SPEC DONE with one FILE entry (date, words, path, sha256), the audit signed and counted, and no other command was given")
    void oneFoundCallSignsTheLineAndCountsTheAudit() throws IOException {
        anImportOrderInWork();

        ToolResponse answer = found("28p", true, "2026-12-20", "Harald: spec is signed");

        Sprint sprint = record.sprint("28p").orElseThrow();
        SignOffEntry entry = sprint.documentStep(DocumentStep.SPEC).entries().get(0);
        String history = record.history().toString();
        assertAll(
            () -> assertTrue(answer.isSuccess(), String.valueOf(answer.getError())),
            () -> assertEquals(Sprint.Standing.OPEN, sprint.standing()),
            () -> assertEquals(DocumentStepState.DONE, sprint.documentStep(DocumentStep.SPEC).state()),
            () -> assertEquals(1, sprint.documentStep(DocumentStep.SPEC).entries().size()),
            () -> assertEquals(SignOffEntry.Way.FILE, entry.way()),
            () -> assertEquals(Instant.parse("2026-12-20T00:00:00Z"), entry.at()),
            () -> assertEquals("Harald: spec is signed", entry.words()),
            () -> assertEquals(sprint.documentStep(DocumentStep.SPEC).document(), entry.document()),
            () -> assertEquals(PlanRecordFile.sha256Hex("the spec".getBytes(java.nio.charset.StandardCharsets.UTF_8)), entry.sha256()),
            () -> assertEquals(1, sprint.audits().size()),
            () -> assertTrue(sprint.audits().get(0).counts(), "the audit is signed and counts"),
            () -> assertTrue(history.contains("import_by_order"), history),
            () -> assertFalse(history.contains("sign_import") || history.contains("import_sprint"), history));
    }

    @Test
    @DisplayName("with an Import order in work, a sign-off line and NO audit file marks the audit step skipped with the how IMPORT and the words 'by his sign-off of <date>', and the spec step is signed")
    void aLineWithNoAuditFileSkipsTheAuditBySignOff() throws IOException {
        anImportOrderInWork();

        ToolResponse answer = found("28p", false, "2026-12-20", "signed by him");

        Sprint sprint = record.sprint("28p").orElseThrow();
        assertAll(
            () -> assertTrue(answer.isSuccess(), String.valueOf(answer.getError())),
            () -> assertEquals(Sprint.Standing.OPEN, sprint.standing()),
            () -> assertEquals(1, sprint.overrides().size()),
            () -> assertEquals(AuditStep.spec(), sprint.overrides().get(0).step()),
            () -> assertEquals(org.jawata.mcp.learn.ReleaseOrder.How.IMPORT, sprint.overrides().get(0).how()),
            () -> assertEquals("by his sign-off of 2026-12-20", sprint.overrides().get(0).words()),
            () -> assertEquals(DocumentStepState.DONE, sprint.documentStep(DocumentStep.SPEC).state()),
            () -> assertEquals(1, sprint.documentStep(DocumentStep.SPEC).entries().size()));
    }

    @Test
    @DisplayName("with an Import order in work, a sign-off line AND an audit file imports the audit as signed and does not override it, even where the file's own verdict is a REFUSE that would leave the step locked")
    void anAuditFileIsImportedAndNeverOverridden() throws IOException {
        anImportOrderInWork();

        found("28p", true, "2026-12-20", "signed by him", "VERDICT: REFUSE");

        Sprint sprint = record.sprint("28p").orElseThrow();
        assertAll(
            () -> assertEquals(List.of(), sprint.overrides(), "no override: the audit file stands"),
            () -> assertEquals(1, sprint.audits().size()),
            () -> assertTrue(sprint.audits().get(0).counts()),
            () -> assertEquals(Audit.Verdict.REFUSE, sprint.audits().get(0).verdict(), "the file's own verdict is kept"),
            () -> assertFalse(sprint.audits().get(0).awaitsSignature()));
    }

    @Test
    @DisplayName("with NO Import order in work, sprint_found leaves the sprint FOUND and signs nothing, and importedByOrder refuses with a sentence naming the missing order")
    void withoutAnImportOrderNothingIsSigned() throws IOException {
        ToolResponse answer = found("28p", true, "2026-12-20", "signed by him");

        Sprint sprint = record.sprint("28p").orElseThrow();
        Answer refused = record.importedByOrder("28p");
        assertAll(
            () -> assertTrue(answer.isSuccess(), String.valueOf(answer.getError())),
            () -> assertEquals(Sprint.Standing.FOUND, sprint.standing()),
            () -> assertEquals(List.of(), sprint.documentStep(DocumentStep.SPEC).entries()),
            () -> assertTrue(sprint.audits().get(0).awaitsSignature(), "the audit is still unsigned"),
            () -> assertFalse(refused.applied()),
            () -> assertTrue(refused.reason().contains("Import order"), refused.reason()),
            () -> assertEquals(Sprint.Standing.FOUND, sprint.standing(), "the refusal changed nothing"));
    }

    @Test
    @DisplayName("a sign-off line with no words has the words 'signed off, as the document says (<file name>)', and one with no date takes the day of the clock")
    void aLineWithNoWordsHasTheDocumentsOwnWords() throws IOException {
        anImportOrderInWork();

        found("28p", true, null, null);

        Sprint sprint = record.sprint("28p").orElseThrow();
        SignOffEntry entry = sprint.documentStep(DocumentStep.SPEC).entries().get(0);
        assertAll(
            () -> assertEquals("signed off, as the document says (spec-signoff.md)", entry.words()),
            () -> assertEquals(AT, entry.at(), "no date: the clock's instant"));
    }

    @Test
    @DisplayName("an imported sign-off keeps its date and words in the record file, and an old record file whose imported sign-off has no date and no words still loads, with both empty")
    void anOldFileWithNoDateAndNoWordsStillLoads() throws IOException {
        found("28p", true, "2026-12-20", "kept words");
        found("28q", true, null, null);

        Sprint kept = ProjectRecord.keptInFile(scratch.resolve("project-control.json"), null).sprint("28p").orElseThrow();
        Sprint noDateNoWords = ProjectRecord.keptInFile(scratch.resolve("project-control.json"), null).sprint("28q").orElseThrow();
        assertAll(
            () -> assertEquals("2026-12-20", kept.importedSignOffs().get(0).date()),
            () -> assertEquals("kept words", kept.importedSignOffs().get(0).words()),
            () -> assertEquals(Sprint.Standing.FOUND, noDateNoWords.standing()),
            () -> assertEquals(1, noDateNoWords.importedSignOffs().size()),
            () -> assertEquals("", noDateNoWords.importedSignOffs().get(0).date()),
            () -> assertEquals("", noDateNoWords.importedSignOffs().get(0).words()));
    }
}
