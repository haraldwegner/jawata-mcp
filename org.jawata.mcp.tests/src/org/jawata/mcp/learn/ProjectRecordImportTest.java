package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.stream.Stream;

import org.jawata.mcp.agent.Channel;
import org.jawata.mcp.learn.Audit.Gate;
import org.jawata.mcp.learn.Audit.Hired;
import org.jawata.mcp.learn.Audit.Imported;
import org.jawata.mcp.learn.Audit.Verdict;
import org.jawata.mcp.learn.ProjectRecord.Answer;
import org.jawata.mcp.learn.ProjectRecord.Documents;
import org.jawata.mcp.learn.ProjectRecord.FoundAudit;
import org.jawata.mcp.learn.ProjectRecord.FoundSignOff;
import org.jawata.mcp.learn.ProjectRecord.FoundStage;
import org.jawata.mcp.learn.ProjectRecord.ImportedSignOff;
import org.jawata.mcp.learn.ProjectRecord.DocumentStep;
import org.jawata.mcp.learn.ProjectRecord.DocumentStepState;
import org.jawata.mcp.learn.ProjectRecord.Sprint;
import org.jawata.mcp.learn.ProjectRecord.Sprint.Standing;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * 28i R1.1 stage 2, P5, the record side: a sprint found in the plans folder is entered whole or not at all, and his four commands
 * (import_sprint, close_sprint, sign_import, add_audit_from_file) move it through its standing, each refused from any channel but HOST.
 */
class ProjectRecordImportTest {

    private static final Instant AT = Instant.parse("2026-12-10T09:00:00Z");
    private static final ObjectMapper JSON = new ObjectMapper();

    @TempDir
    Path scratch;

    private ProjectRecord record;

    @BeforeEach
    void aRecordWithAFixedClock() {
        PlanLedger ledger = new PlanLedger();
        record = new ProjectRecord(ledger, ledger.getPlanRecordFile(), Clock.fixed(AT, ZoneOffset.UTC));
    }

    private String written(String name, String text) throws IOException {
        Path path = scratch.resolve(name);
        Files.writeString(path, text);
        return path.toString();
    }

    private static String sha256(String path) throws IOException {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(Path.of(path))));
        } catch (NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
    }

    private static FoundStage stage(String id) {
        return new FoundStage(id, "", "title " + id, "found", "", false, "", List.of());
    }

    private Answer foundWith(String name, List<FoundAudit> audits, List<FoundSignOff> signOffs) {
        return record.found(name, Documents.none(), List.of(stage("1.1")), audits, signOffs, List.of(), null, null, null);
    }

    private Answer foundPlain(String name) {
        return foundWith(name, List.of(), List.of());
    }

    private static List<Channel> otherChannels() {
        return Stream.of(Channel.values()).filter(channel -> channel != Channel.HOST).toList();
    }

    /** What a refusal must leave as it was: every sprint with its standing, counts and held lists, and the length of the history. */
    private String stateOf() {
        StringBuilder state = new StringBuilder("history=" + record.history().size());
        for (Sprint sprint : record.sprints()) {
            state.append(" | ").append(sprint.name()).append(' ').append(sprint.standing()).append(" stages=").append(sprint.stages().size())
                .append(" audits=").append(sprint.audits()).append(" signoffs=").append(sprint.importedSignOffs())
                .append(" unread=").append(sprint.unread()).append(" phases=");
            for (DocumentStep phase : DocumentStep.values()) {
                state.append(sprint.documentStep(phase));
            }
        }
        return state.toString();
    }

    private static ObjectNode arguments(String sprint) {
        return JSON.createObjectNode().put("sprint", sprint);
    }

    // ---- found

    @Test
    void foundEntersAFoundSprintWithItsDocumentsAndStagesInOrderAndWritesNoFile() throws IOException {
        Path engine = Files.createDirectory(scratch.resolve("engine"));
        Path plans = Files.createDirectory(scratch.resolve("plans"));
        ProjectRecord placed = ProjectRecord.placed(engine, plans.toString());
        placed.addSprint("warm-up");
        List<Path> before = filesUnder(scratch);
        Documents documents = new Documents("raw.md", "brainstorm.md", "spec.md", "plan.md", "design.md");

        Answer answer = placed.found("28k", documents, List.of(stage("2.1"), stage("1.1"), stage("1.2")), List.of(), List.of(), List.of(), null, null, null);

        assertTrue(answer.applied(), answer.reason());
        Sprint sprint = placed.sprint("28k").orElseThrow();
        assertEquals(Standing.FOUND, sprint.standing());
        assertEquals(documents, sprint.documents());
        assertEquals(List.of("2.1", "1.1", "1.2"), sprint.stages().stream().map(ProjectRecord.Stage::id).toList());
        assertEquals(0, placed.history().size(), "found is no command of his: no history entry");
        List<Path> after = filesUnder(scratch);
        assertEquals(before, after, "found creates no file or folder; the control file already existed");
    }

    private static List<Path> filesUnder(Path root) throws IOException {
        try (Stream<Path> walk = Files.walk(root)) {
            return walk.sorted().toList();
        }
    }

    @Test
    void aSecondFoundOfAHeldNameIsRefusedInEveryStandingAndTheRecordIsUnchanged() {
        assertTrue(foundPlain("found-one").applied());
        record.addSprint("open-one");
        assertTrue(foundPlain("closed-one").applied());
        assertTrue(record.closeSprint(Channel.HOST, "closed-one").applied());
        String before = stateOf();

        for (String name : List.of("found-one", "open-one", "closed-one")) {
            Answer answer = foundWith(name, List.of(), List.of());
            assertFalse(answer.applied(), name);
            assertEquals("a second import of a sprint is refused: the record already holds sprint " + name, answer.reason());
        }

        assertEquals(before, stateOf());
    }

    @Test
    void aBlankNameIsRefused() {
        Answer answer = foundPlain("  ");

        assertFalse(answer.applied());
        assertEquals("a sprint needs a name", answer.reason());
        assertTrue(record.sprints().isEmpty());
    }

    @Test
    void anAuditFileThatDoesNotExistRefusesTheWholeFoundAndEntersNothing() {
        String missing = scratch.resolve("no-such-audit.md").toString();

        Answer answer = foundWith("28k", List.of(new FoundAudit(Gate.RAW_SPEC, "", missing, 0)), List.of());

        assertFalse(answer.applied());
        assertEquals("the audit file " + missing + " does not exist or cannot be read", answer.reason());
        assertTrue(record.sprint("28k").isEmpty(), "no sprint");
        assertTrue(record.sprints().isEmpty());
    }

    @Test
    void aSignOffFileThatDoesNotExistRefusesTheWholeFoundAndEntersNothing() {
        String missing = scratch.resolve("no-such-signoff.md").toString();

        Answer answer = foundWith("28k", List.of(), List.of(new FoundSignOff(DocumentStep.SPEC, missing)));

        assertFalse(answer.applied());
        assertEquals("the sign-off file " + missing + " does not exist or cannot be read", answer.reason());
        assertTrue(record.sprints().isEmpty());
    }

    @Test
    void aCheckpointAuditWithABlankCheckpointRefusesTheWholeFoundAndEntersNothing() throws IOException {
        String file = written("audit.md", "VERDICT: REFUSE");

        Answer answer = foundWith("28k", List.of(new FoundAudit(Gate.CHECKPOINT, " ", file, 0)), List.of());

        assertFalse(answer.applied());
        assertEquals("a checkpoint audit names its checkpoint", answer.reason());
        assertTrue(record.sprints().isEmpty());
    }

    @Test
    void aSignOffOfTheStepAuditRefusesTheWholeFoundAndEntersNothing() throws IOException {
        String file = written("signoff.md", "signed");

        Answer answer = foundWith("28k", List.of(), List.of(new FoundSignOff(DocumentStep.AUDIT, file)));

        assertFalse(answer.applied());
        assertEquals("the AUDIT document step is worked out from the audits and has no sign-off file", answer.reason());
        assertTrue(record.sprints().isEmpty());
    }

    @Test
    void theChecksRunInTheOrderOfTheBriefAndANameHeldBeatsAMissingFile() {
        record.addSprint("28k");
        String missing = scratch.resolve("nothing.md").toString();

        Answer answer = foundWith("28k", List.of(new FoundAudit(Gate.RAW_SPEC, "", missing, 0)), List.of());

        assertEquals("a second import of a sprint is refused: the record already holds sprint 28k", answer.reason());
    }

    @Test
    void foundRecordsOneImportedAuditPerFoundAuditWithTheVerdictReadFromTheFileText() throws IOException {
        String refuse = written("a1.md", "the auditor says\nVERDICT: REFUSE\n");
        String signOff = written("a2.md", "**Verdict: SIGN-OFF.**\n");
        String neither = written("a3.md", "no verdict in here");
        String checkpoint = written("a4.md", "VERDICT: SIGN-OFF");

        Answer answer = foundWith("28k", List.of(new FoundAudit(Gate.RAW_SPEC, "", refuse, 0), new FoundAudit(Gate.RAW_SPEC, "", signOff, 0),
            new FoundAudit(Gate.SPEC_PLAN, "", neither, 3), new FoundAudit(Gate.CHECKPOINT, "C1", checkpoint, 0)), List.of());

        assertTrue(answer.applied(), answer.reason());
        List<Audit> audits = record.sprint("28k").orElseThrow().audits();
        assertEquals(List.of("RAW_SPEC#1", "RAW_SPEC#2", "SPEC_PLAN#3", "CHECKPOINT:C1#1"), audits.stream().map(Audit::id).toList());
        assertEquals(List.of(Verdict.REFUSE, Verdict.SIGN_OFF, Verdict.NONE, Verdict.SIGN_OFF), audits.stream().map(Audit::verdict).toList());
        assertEquals(List.of(1, 2, 3, 1), audits.stream().map(Audit::round).toList());
        assertEquals(List.of(Gate.RAW_SPEC, Gate.RAW_SPEC, Gate.SPEC_PLAN, Gate.CHECKPOINT), audits.stream().map(Audit::gate).toList());
        assertEquals("C1", audits.get(3).checkpoint());
        assertEquals("", audits.get(0).checkpoint());
        String[] files = {refuse, signOff, neither, checkpoint};
        for (int i = 0; i < audits.size(); i++) {
            Audit audit = audits.get(i);
            assertEquals(new Imported(files[i], sha256(files[i]), null), audit.source(), "file, its SHA-256, not signed");
            assertFalse(audit.counts(), "an imported audit does not count before his sign-off");
            assertEquals(AT, audit.at(), "the record's clock");
        }
    }

    @Test
    void anImportedAuditTakesItsShasFromTheDocumentsAsAHiredOneDoes() throws IOException {
        String raw = written("raw.md", "raw text");
        String spec = written("spec.md", "spec text");
        String plan = written("plan.md", "plan text");
        String audit = written("a.md", "VERDICT: REFUSE");
        Documents documents = new Documents(raw, "", spec, plan, "");

        record.found("28k", documents, List.of(), List.of(new FoundAudit(Gate.RAW_SPEC, "", audit, 0),
            new FoundAudit(Gate.SPEC_PLAN, "", audit, 0), new FoundAudit(Gate.CHECKPOINT, "C1", audit, 0)), List.of(), List.of(), null, null, null);

        List<Audit> audits = record.sprint("28k").orElseThrow().audits();
        assertEquals(sha256(raw), audits.get(0).baselineSha());
        assertEquals(sha256(spec), audits.get(0).auditedSha());
        assertEquals(sha256(spec), audits.get(1).baselineSha());
        assertEquals(sha256(plan), audits.get(1).auditedSha());
        assertEquals("", audits.get(2).baselineSha());
        assertEquals("", audits.get(2).auditedSha());
    }

    @Test
    void foundHoldsTheSignOffsAndTheUnreadNamesAndMarksNoDocumentStepDone() throws IOException {
        String spec = written("spec.md", "the spec");
        String signoff = written("spec-signoff.md", "signed by him");
        String design = written("design-signoff.md", "design signed");
        Documents documents = new Documents("", "", spec, "", "");

        Answer answer = record.found("28k", documents, List.of(stage("1.1")), List.of(),
            List.of(new FoundSignOff(DocumentStep.SPEC, signoff), new FoundSignOff(DocumentStep.DESIGN, design)), List.of("notes.txt", "x.bin"), null, null, null);

        assertTrue(answer.applied(), answer.reason());
        Sprint sprint = record.sprint("28k").orElseThrow();
        assertEquals(List.of(new ImportedSignOff(DocumentStep.SPEC, signoff, sha256(signoff)), new ImportedSignOff(DocumentStep.DESIGN, design, sha256(design))),
            sprint.importedSignOffs());
        assertEquals(List.of("notes.txt", "x.bin"), sprint.unread());
        assertNotEquals(DocumentStepState.DONE, sprint.documentStep(DocumentStep.SPEC).state());
        assertNotEquals(DocumentStepState.DONE, sprint.documentStep(DocumentStep.AUDIT).state());
        assertNotEquals(DocumentStepState.DONE, sprint.documentStep(DocumentStep.DESIGN).state());
    }

    @Test
    void foundReadsNullListsAsEmpty() {
        Answer answer = record.found("28k", Documents.none(), null, null, null, null, null, null, null);

        assertTrue(answer.applied(), answer.reason());
        Sprint sprint = record.sprint("28k").orElseThrow();
        assertTrue(sprint.stages().isEmpty());
        assertTrue(sprint.audits().isEmpty());
        assertTrue(sprint.importedSignOffs().isEmpty());
        assertTrue(sprint.unread().isEmpty());
    }

    // ---- import_sprint, close_sprint

    @Test
    void importSprintTakesAFoundSprintToImportedFromHost() {
        foundPlain("28k");

        Answer answer = record.importSprint(Channel.HOST, "28k");

        assertTrue(answer.applied(), answer.reason());
        assertEquals(Standing.IMPORTED, record.sprint("28k").orElseThrow().standing());
    }

    @Test
    void importSprintIsRefusedForEveryStandingButFoundWithTheWordsAndNothingChanged() {
        record.addSprint("open-one");
        foundPlain("imported-one");
        record.importSprint(Channel.HOST, "imported-one");
        foundPlain("closed-one");
        record.closeSprint(Channel.HOST, "closed-one");
        String before = stateOf();

        assertEquals("import_sprint: sprint open-one is open; only a FOUND sprint is imported", record.importSprint(Channel.HOST, "open-one").reason());
        assertEquals("import_sprint: sprint imported-one is imported; only a FOUND sprint is imported",
            record.importSprint(Channel.HOST, "imported-one").reason());
        assertEquals("import_sprint: sprint closed-one is closed; only a FOUND sprint is imported", record.importSprint(Channel.HOST, "closed-one").reason());

        assertEquals(before, stateOf());
    }

    @Test
    void importSprintIsRefusedFromEveryOtherChannelAndAnUnknownSprintIsRefused() {
        foundPlain("28k");
        String before = stateOf();

        for (Channel channel : otherChannels()) {
            Answer answer = record.importSprint(channel, "28k");
            assertFalse(answer.applied());
            assertEquals("import_sprint is his command, given on his channel; the " + channel + " channel changes nothing", answer.reason());
        }
        assertEquals(before, stateOf());
        assertEquals("no sprint x", record.importSprint(Channel.HOST, "x").reason());
    }

    @Test
    void closeSprintTakesFoundImportedAndOpenEachToClosedFromHost() {
        foundPlain("found-one");
        foundPlain("imported-one");
        record.importSprint(Channel.HOST, "imported-one");
        record.addSprint("open-one");

        for (String name : List.of("found-one", "imported-one", "open-one")) {
            Answer answer = record.closeSprint(Channel.HOST, name);
            assertTrue(answer.applied(), name + ": " + answer.reason());
            assertEquals(Standing.CLOSED, record.sprint(name).orElseThrow().standing(), name);
        }
    }

    @Test
    void closeSprintIsRefusedForAClosedSprintFromEveryOtherChannelAndForAnUnknownSprint() {
        foundPlain("closed-one");
        record.closeSprint(Channel.HOST, "closed-one");
        record.addSprint("open-one");
        String before = stateOf();

        assertEquals("close_sprint: sprint closed-one is already closed", record.closeSprint(Channel.HOST, "closed-one").reason());
        for (Channel channel : otherChannels()) {
            Answer answer = record.closeSprint(channel, "open-one");
            assertFalse(answer.applied());
            assertEquals("close_sprint is his command, given on his channel; the " + channel + " channel changes nothing", answer.reason());
        }
        assertEquals(before, stateOf());
        assertEquals("no sprint x", record.closeSprint(Channel.HOST, "x").reason());
    }

    // ---- sign_import

    @Test
    void signImportSignsEveryUnsignedImportedAuditMarksTheSignOffDocumentStepsDoneAndOpensTheSprint() throws IOException {
        String spec = written("spec.md", "the spec");
        String signoff = written("spec-signoff.md", "signed");
        String signOffAudit = written("a1.md", "VERDICT: SIGN-OFF");
        String refuseAudit = written("a2.md", "VERDICT: REFUSE");
        String noneAudit = written("a3.md", "nothing");
        record.found("28k", new Documents("", "", spec, "", ""), List.of(),
            List.of(new FoundAudit(Gate.RAW_SPEC, "", signOffAudit, 0), new FoundAudit(Gate.RAW_SPEC, "", refuseAudit, 0),
                new FoundAudit(Gate.SPEC_PLAN, "", noneAudit, 0)),
            List.of(new FoundSignOff(DocumentStep.SPEC, signoff)), List.of(), null, null, null);
        Sprint sprint = record.sprint("28k").orElseThrow();
        Audit hired = new Audit("CHECKPOINT:C1#1", Gate.CHECKPOINT, "C1", 1, Verdict.SIGN_OFF, "", "", AT.minusSeconds(60), new Hired("h1"));
        sprint.recordAudit(hired);
        record.importSprint(Channel.HOST, "28k");
        List<Audit> before = sprint.audits();
        assertTrue(before.stream().limit(3).noneMatch(Audit::counts));
        assertTrue(before.stream().limit(3).allMatch(audit -> ((Imported) audit.source()).signedAt() == null));

        Answer answer = record.signImport(Channel.HOST, "28k");

        assertTrue(answer.applied(), answer.reason());
        List<Audit> after = sprint.audits();
        assertEquals(before.stream().map(Audit::id).toList(), after.stream().map(Audit::id).toList(), "the order is kept");
        for (int i = 0; i < 3; i++) {
            Imported signed = (Imported) after.get(i).source();
            assertEquals(AT, signed.signedAt(), "signed at the record's clock");
            assertEquals(((Imported) before.get(i).source()).file(), signed.file());
            assertEquals(((Imported) before.get(i).source()).fileSha(), signed.fileSha());
            assertEquals(before.get(i).verdict(), after.get(i).verdict());
        }
        assertTrue(after.get(0).counts());
        assertTrue(after.get(1).counts());
        assertFalse(after.get(2).counts(), "an audit with no verdict still does not count");
        assertEquals(hired, after.get(3), "a hired audit is untouched");
        assertEquals(DocumentStepState.DONE, sprint.documentStep(DocumentStep.SPEC).state());
        assertEquals(spec, sprint.documentStep(DocumentStep.SPEC).document(), "the phase keeps its document");
        assertEquals(Standing.OPEN, sprint.standing());
    }

    @Test
    void signImportIsRefusedForFoundAndClosedAndForAnOpenSprintWithNothingImported() {
        foundPlain("found-one");
        foundPlain("closed-one");
        record.closeSprint(Channel.HOST, "closed-one");
        record.addSprint("open-one");
        String before = stateOf();

        assertEquals("sign_import: sprint found-one is found, not imported; import it first", record.signImport(Channel.HOST, "found-one").reason());
        assertEquals("sign_import: sprint closed-one is closed", record.signImport(Channel.HOST, "closed-one").reason());
        assertEquals("sign_import: sprint open-one has nothing imported to sign", record.signImport(Channel.HOST, "open-one").reason());
        assertEquals("no sprint x", record.signImport(Channel.HOST, "x").reason());
        assertEquals(before, stateOf());
    }

    @Test
    void aSecondSignImportOnTheSprintTheFirstOneOpenedIsRefusedAndChangesNothing() throws IOException {
        String spec = written("spec.md", "the spec");
        String signoff = written("spec-signoff.md", "signed");
        String audit = written("a1.md", "VERDICT: SIGN-OFF");
        record.found("28k", new Documents("", "", spec, "", ""), List.of(),
            List.of(new FoundAudit(Gate.RAW_SPEC, "", audit, 0)), List.of(new FoundSignOff(DocumentStep.SPEC, signoff)), List.of(), null, null, null);
        record.importSprint(Channel.HOST, "28k");
        assertTrue(record.signImport(Channel.HOST, "28k").applied());
        Sprint sprint = record.sprint("28k").orElseThrow();
        assertEquals(Standing.OPEN, sprint.standing());
        assertEquals(1, sprint.importedSignOffs().size(), "the sign-off stays held after signing");
        List<Audit> signedOnce = sprint.audits();
        String before = stateOf();

        Answer second = record.signImport(Channel.HOST, "28k");

        assertFalse(second.applied());
        assertEquals("sign_import: sprint 28k has nothing imported to sign", second.reason());
        assertEquals(before, stateOf(), "no history entry, nothing moved");
        assertEquals(signedOnce, sprint.audits(), "signedAt stays as the first call set it");
        assertEquals(AT, ((Imported) sprint.audits().get(0).source()).signedAt());
    }

    @Test
    void anAuditAddedToTheOpenSprintAfterTheFirstSignImportIsSignedByAFurtherSignImport() throws IOException {
        String spec = written("spec.md", "the spec");
        String signoff = written("spec-signoff.md", "signed");
        String first = written("a1.md", "VERDICT: SIGN-OFF");
        String later = written("a2.md", "VERDICT: SIGN-OFF");
        record.found("28k", new Documents("", "", spec, "", ""), List.of(),
            List.of(new FoundAudit(Gate.RAW_SPEC, "", first, 0)), List.of(new FoundSignOff(DocumentStep.SPEC, signoff)), List.of(), null, null, null);
        record.importSprint(Channel.HOST, "28k");
        assertTrue(record.signImport(Channel.HOST, "28k").applied());
        Sprint sprint = record.sprint("28k").orElseThrow();
        Answer added = record.addAuditFromFile(Channel.HOST, "28k", Gate.SPEC_PLAN, "", later, 0);
        assertTrue(added.applied(), added.reason());
        List<Audit> beforeFurther = sprint.audits();
        assertEquals(2, beforeFurther.size());
        assertTrue(((Imported) beforeFurther.get(1).source()).signedAt() == null, "the added audit is unsigned");

        Answer further = record.signImport(Channel.HOST, "28k");

        assertTrue(further.applied(), further.reason());
        List<Audit> after = sprint.audits();
        assertEquals(beforeFurther.get(0), after.get(0), "the audit signed before is untouched");
        assertEquals(AT, ((Imported) after.get(1).source()).signedAt(), "exactly the added audit is signed now");
        assertEquals(Standing.OPEN, sprint.standing());
    }

    @Test
    void signImportIsRefusedFromEveryOtherChannelAndSignsNothing() throws IOException {
        String audit = written("a.md", "VERDICT: SIGN-OFF");
        foundWith("28k", List.of(new FoundAudit(Gate.RAW_SPEC, "", audit, 0)), List.of());
        record.importSprint(Channel.HOST, "28k");
        String before = stateOf();

        for (Channel channel : otherChannels()) {
            Answer answer = record.signImport(channel, "28k");
            assertFalse(answer.applied());
            assertEquals("sign_import is his command, given on his channel; the " + channel + " channel changes nothing", answer.reason());
        }

        assertEquals(before, stateOf());
        assertEquals(Standing.IMPORTED, record.sprint("28k").orElseThrow().standing());
    }

    // ---- add_audit_from_file

    @Test
    void addAuditFromFileAddsOneUnsignedImportedAuditToAnOpenAndToAnImportedSprint() throws IOException {
        String file = written("a.md", "VERDICT: REFUSE");
        record.addSprint("open-one");
        foundPlain("imported-one");
        record.importSprint(Channel.HOST, "imported-one");

        for (String name : List.of("open-one", "imported-one")) {
            Answer first = record.addAuditFromFile(Channel.HOST, name, Gate.RAW_SPEC, "", file, 0);
            Answer second = record.addAuditFromFile(Channel.HOST, name, Gate.RAW_SPEC, "", file, 0);
            Answer third = record.addAuditFromFile(Channel.HOST, name, Gate.SPEC_PLAN, "", file, 5);
            assertTrue(first.applied() && second.applied() && third.applied(), name);

            List<Audit> audits = record.sprint(name).orElseThrow().audits();
            assertEquals(List.of("RAW_SPEC#1", "RAW_SPEC#2", "SPEC_PLAN#5"), audits.stream().map(Audit::id).toList(), name);
            assertEquals(new Imported(file, sha256(file), null), audits.get(0).source());
            assertEquals(Verdict.REFUSE, audits.get(0).verdict());
            assertFalse(audits.get(0).counts());
            assertEquals(AT, audits.get(0).at());
        }
    }

    @Test
    void addAuditFromFileIsRefusedForFoundAndClosedWithTheWordsAndNothingChanged() throws IOException {
        String file = written("a.md", "VERDICT: REFUSE");
        foundPlain("found-one");
        foundPlain("closed-one");
        record.closeSprint(Channel.HOST, "closed-one");
        String before = stateOf();

        assertEquals("add_audit_from_file: sprint found-one is found; an audit is added to an imported or open sprint",
            record.addAuditFromFile(Channel.HOST, "found-one", Gate.RAW_SPEC, "", file, 0).reason());
        assertEquals("add_audit_from_file: sprint closed-one is closed; an audit is added to an imported or open sprint",
            record.addAuditFromFile(Channel.HOST, "closed-one", Gate.RAW_SPEC, "", file, 0).reason());
        assertEquals("no sprint x", record.addAuditFromFile(Channel.HOST, "x", Gate.RAW_SPEC, "", file, 0).reason());
        assertEquals(before, stateOf());
    }

    @Test
    void addAuditFromFileIsRefusedForAMissingFileAndABlankCheckpointAndFromEveryOtherChannel() throws IOException {
        String file = written("a.md", "VERDICT: REFUSE");
        String missing = scratch.resolve("gone.md").toString();
        record.addSprint("open-one");
        String before = stateOf();

        assertEquals("the audit file " + missing + " does not exist or cannot be read",
            record.addAuditFromFile(Channel.HOST, "open-one", Gate.RAW_SPEC, "", missing, 0).reason());
        assertEquals("a checkpoint audit names its checkpoint", record.addAuditFromFile(Channel.HOST, "open-one", Gate.CHECKPOINT, "", file, 0).reason());
        for (Channel channel : otherChannels()) {
            Answer answer = record.addAuditFromFile(channel, "open-one", Gate.RAW_SPEC, "", file, 0);
            assertFalse(answer.applied());
            assertEquals("add_audit_from_file is his command, given on his channel; the " + channel + " channel changes nothing", answer.reason());
        }
        assertEquals(before, stateOf());
    }

    @Test
    void aSignImportAfterAnAddedAuditSignsExactlyThatAudit() throws IOException {
        String file = written("a.md", "VERDICT: SIGN-OFF");
        Sprint sprint = record.addSprint("open-one");
        Audit hired = new Audit("RAW_SPEC#1", Gate.RAW_SPEC, "", 1, Verdict.REFUSE, "", "", AT.minusSeconds(60), new Hired("h1"));
        sprint.recordAudit(hired);
        record.addAuditFromFile(Channel.HOST, "open-one", Gate.RAW_SPEC, "", file, 0);
        assertFalse(sprint.audits().get(1).counts());

        Answer answer = record.signImport(Channel.HOST, "open-one");

        assertTrue(answer.applied(), answer.reason());
        assertEquals(hired, sprint.audits().get(0));
        assertEquals(new Imported(file, sha256(file), AT), sprint.audits().get(1).source());
        assertTrue(sprint.audits().get(1).counts());
        assertEquals(Standing.OPEN, sprint.standing());
    }

    // ---- history, the list of his commands, the router

    @Test
    void eachOfTheFourCommandsAppliedFromHostAddsOneHistoryEntryNamedAfterItAndARefusedOneAddsNone() throws IOException {
        String file = written("a.md", "VERDICT: SIGN-OFF");
        foundPlain("28k");
        assertEquals(0, record.history().size());

        record.importSprint(Channel.HOST, "28k");
        assertEquals(List.of("import_sprint"), record.history().stream().map(ProjectRecord.CommandEntry::name).toList());
        record.addAuditFromFile(Channel.HOST, "28k", Gate.CHECKPOINT, "C1", file, 2);
        record.signImport(Channel.HOST, "28k");
        record.closeSprint(Channel.HOST, "28k");
        List<ProjectRecord.CommandEntry> history = record.history();

        assertEquals(List.of("import_sprint", "add_audit_from_file", "sign_import", "close_sprint"),
            history.stream().map(ProjectRecord.CommandEntry::name).toList());
        assertEquals("28k", history.get(0).arguments().path("sprint").asText());
        ObjectNode added = history.get(1).arguments();
        assertEquals("28k", added.path("sprint").asText());
        assertEquals("CHECKPOINT", added.path("gate").asText());
        assertEquals("C1", added.path("checkpoint").asText());
        assertEquals(file, added.path("file").asText());
        assertEquals(2, added.path("round").asInt());
        assertEquals("28k", history.get(2).arguments().path("sprint").asText());
        assertEquals("28k", history.get(3).arguments().path("sprint").asText());
        assertEquals(Channel.HOST.name(), history.get(0).channel());

        record.closeSprint(Channel.HOST, "28k");
        record.importSprint(Channel.BRAIN, "28k");
        record.signImport(Channel.HOST, "x");
        assertEquals(4, record.history().size(), "a refused command adds no entry");
    }

    @Test
    void hisCommandsEndWithTheFourNewNamesInOrder() {
        List<String> all = ProjectRecord.HIS_COMMANDS;

        assertEquals(23, all.size(), "the fourteen up to override, since 28i R1.1 E5b give_order and withdraw_order, since E7 use_plans_folder, since E9 start_sprint, since R-A9 retry_push, since C2c H4 decide, since 28i S2 finding_seen_live and finding_close, and since 2.3 finding_read_in");
        assertEquals(List.of("import_sprint", "close_sprint", "sign_import", "add_audit_from_file"), all.subList(9, 13));
        assertEquals("override", all.get(13));
        assertEquals("run", all.get(8));
    }

    @Test
    void theRouterAppliesTheFourCommandsFromHostAndRefusesThemFromAnotherChannel() throws IOException {
        String file = written("a.md", "VERDICT: SIGN-OFF");
        foundPlain("28k");

        assertTrue(record.command(Channel.HOST, "import_sprint", arguments("28k")).path("ok").asBoolean());
        assertEquals(Standing.IMPORTED, record.sprint("28k").orElseThrow().standing());
        ObjectNode add = arguments("28k").put("gate", "RAW_SPEC").put("file", file);
        assertTrue(record.command(Channel.HOST, "add_audit_from_file", add).path("ok").asBoolean());
        assertEquals("RAW_SPEC#1", record.sprint("28k").orElseThrow().audits().get(0).id(), "checkpoint defaults to empty and round to 0");
        ObjectNode withRound = arguments("28k").put("gate", "CHECKPOINT").put("checkpoint", "C2").put("file", file).put("round", 4);
        assertTrue(record.command(Channel.HOST, "add_audit_from_file", withRound).path("ok").asBoolean());
        assertEquals("CHECKPOINT:C2#4", record.sprint("28k").orElseThrow().audits().get(1).id());
        assertTrue(record.command(Channel.HOST, "sign_import", arguments("28k")).path("ok").asBoolean());
        assertTrue(record.command(Channel.HOST, "close_sprint", arguments("28k")).path("ok").asBoolean());
        assertEquals(Standing.CLOSED, record.sprint("28k").orElseThrow().standing());

        for (Channel channel : otherChannels()) {
            for (String name : List.of("import_sprint", "close_sprint", "sign_import", "add_audit_from_file")) {
                ObjectNode answer = record.command(channel, name, add);
                assertFalse(answer.path("ok").asBoolean(), name);
                assertTrue(answer.path("refused").asText().contains("his command"), name);
            }
        }
    }

    @Test
    void theRouterRefusesAnUnknownGateByName() throws IOException {
        String file = written("a.md", "VERDICT: SIGN-OFF");
        record.addSprint("open-one");

        ObjectNode answer = record.command(Channel.HOST, "add_audit_from_file", arguments("open-one").put("gate", "NOPE").put("file", file));

        assertFalse(answer.path("ok").asBoolean());
        assertEquals("no gate NOPE", answer.path("refused").asText());
    }

    // ---- a refusal leaves a record kept in a file untouched

    @Test
    void aRefusedFoundLeavesTheControlFileOfAFileKeptRecordByteEqual() throws IOException {
        Path control = scratch.resolve("project-control.json");
        ProjectRecord kept = ProjectRecord.keptInFile(control, null);
        kept.addSprint("warm-up");
        byte[] before = Files.readAllBytes(control);
        String missing = scratch.resolve("missing-audit.md").toString();
        List<FoundAudit> audits = new ArrayList<>(List.of(new FoundAudit(Gate.RAW_SPEC, "", missing, 0)));

        Answer answer = kept.found("28k", Documents.none(), List.of(stage("1.1")), audits, List.of(), List.of(), null, null, null);

        assertFalse(answer.applied());
        assertEquals(new String(before, StandardCharsets.UTF_8), new String(Files.readAllBytes(control), StandardCharsets.UTF_8));
        assertTrue(kept.sprint("28k").isEmpty());
    }
}
