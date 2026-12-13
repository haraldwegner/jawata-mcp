package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.jawata.mcp.learn.Audit.Gate;
import org.jawata.mcp.learn.Audit.Verdict;
import org.jawata.mcp.learn.AuditDisplay.State;
import org.jawata.mcp.learn.ProjectRecord.AuditStep;
import org.jawata.mcp.learn.ProjectRecord.Phase;
import org.jawata.mcp.learn.ProjectRecord.PhaseState;
import org.jawata.mcp.learn.ProjectRecord.Sprint;
import org.jawata.mcp.step.GateOutcome;
import org.jawata.mcp.step.PlanId;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 28i R1.1 P106: what the project page draws of the audits: the state of the audit of the SPEC and PLAN phases and of each stage's checkpoint, the
 * lock sentence of the spec and the plan, and where each of them is written into the snapshot.
 */
class ProjectSnapshotAuditRowsTest {

    private static final Instant SIGNED_AT = Instant.parse("2026-12-13T10:00:00Z");
    private static final String OTHER = "a".repeat(64);
    private static final String BASELINE = "b".repeat(64);
    private static final Audit.Source HIRED = new Audit.Hired("hire-7");

    @TempDir
    Path folder;

    private final ProjectRecord record = ProjectRecord.inMemory();

    /** Sprint 28p with a brainstorm, a spec and a plan document on disk, a stage S1 with checkpoint C1 and a stage S2 with none. */
    private Sprint sprint() throws IOException {
        Sprint sprint = record.addSprint("28p");
        for (Phase phase : new Phase[] {Phase.BRAINSTORM, Phase.SPEC, Phase.PLAN}) {
            Path document = Files.createDirectories(folder.resolve("28p")).resolve(phase.name().toLowerCase() + ".md");
            Files.writeString(document, "the " + phase + " of 28p");
            sprint.setPhase(phase, document.toString(), PhaseState.NOT_STARTED);
        }
        sprint.addStage("S1", "", "first", "from the plan", "C1", false, "");
        sprint.addStage("S2", "S1", "second", "from the plan", "", false, "");
        return sprint;
    }

    private static String sha12(String sha) {
        return sha.substring(0, 12);
    }

    private static String versionOf(Sprint sprint, Phase phase) {
        return AuditFixtures.shaOf(sprint.phase(phase).document());
    }

    private AuditDisplay phaseAudit(Phase phase) {
        return record.phaseAudit("28p", phase).orElseThrow();
    }

    /** The kinds of audit a step can hold, as the page tells them apart. */
    private enum Kind { HIRED_SIGN_OFF, HIRED_REFUSE, OTHER_VERSION, VERDICT_NONE, IMPORTED_UNSIGNED, IMPORTED_SIGNED }

    /** Records an audit of that kind on the gate and checkpoint, where {@code version} is the sha the step reads now. */
    private static void record(Sprint sprint, Gate gate, String checkpoint, String version, Kind kind) {
        switch (kind) {
            case HIRED_SIGN_OFF -> AuditFixtures.record(sprint, gate, checkpoint, Verdict.SIGN_OFF, BASELINE, version, HIRED);
            case HIRED_REFUSE -> AuditFixtures.record(sprint, gate, checkpoint, Verdict.REFUSE, BASELINE, version, HIRED);
            case OTHER_VERSION -> AuditFixtures.record(sprint, gate, checkpoint, Verdict.SIGN_OFF, BASELINE, OTHER, HIRED);
            case VERDICT_NONE -> AuditFixtures.record(sprint, gate, checkpoint, Verdict.NONE, BASELINE, version, HIRED);
            case IMPORTED_UNSIGNED -> AuditFixtures.record(sprint, gate, checkpoint, Verdict.SIGN_OFF, BASELINE, version,
                new Audit.Imported("audit.md", "filesha", null));
            case IMPORTED_SIGNED -> AuditFixtures.record(sprint, gate, checkpoint, Verdict.SIGN_OFF, BASELINE, version,
                new Audit.Imported("audit.md", "filesha", SIGNED_AT));
        }
    }

    @Test
    @DisplayName("P106 T1: a SPEC row of a sprint with no audit reads missing, not audited, no file, hire or round, overridable, and its lock is lockOn's reason")
    void aSpecRowWithNoAuditReadsMissing() throws IOException {
        Sprint sprint = sprint();
        AuditDisplay shown = phaseAudit(Phase.SPEC);
        Optional<String> oracle = sprint.lockOn(AuditStep.spec(), versionOf(sprint, Phase.SPEC));

        assertAll(
            () -> assertEquals(State.missing, shown.state()),
            () -> assertEquals("not audited", shown.text()),
            () -> assertEquals("", shown.against()),
            () -> assertNull(shown.file()),
            () -> assertNull(shown.hireId()),
            () -> assertNull(shown.round()),
            () -> assertTrue(shown.overridable()),
            () -> assertTrue(oracle.isPresent(), "lockOn locks it"),
            () -> assertEquals(oracle, record.phaseLock("28p", Phase.SPEC)));
    }

    @Test
    @DisplayName("P106 T2: a hire SIGN_OFF on the version now reads signed with its round, hire and baseline, is not overridable and has no lock")
    void aHireSignOffReadsSigned() throws IOException {
        Sprint sprint = sprint();
        record(sprint, Gate.RAW_SPEC, "", versionOf(sprint, Phase.SPEC), Kind.HIRED_SIGN_OFF);
        AuditDisplay shown = phaseAudit(Phase.SPEC);

        assertAll(
            () -> assertEquals(State.signed, shown.state()),
            () -> assertEquals("audited, SIGN-OFF, round 1", shown.text()),
            () -> assertEquals(sprint.phase(Phase.BRAINSTORM).document() + " at " + sha12(BASELINE), shown.against()),
            () -> assertNull(shown.file()),
            () -> assertEquals("hire-7", shown.hireId()),
            () -> assertEquals(1, shown.round()),
            () -> assertFalse(shown.overridable()),
            () -> assertEquals(Optional.empty(), record.phaseLock("28p", Phase.SPEC)));
    }

    @Test
    @DisplayName("P106 T3: a hire REFUSE reads refused with its round, is overridable and its lock is present")
    void aHireRefuseReadsRefused() throws IOException {
        Sprint sprint = sprint();
        record(sprint, Gate.RAW_SPEC, "", versionOf(sprint, Phase.SPEC), Kind.HIRED_REFUSE);
        record(sprint, Gate.RAW_SPEC, "", versionOf(sprint, Phase.SPEC), Kind.HIRED_REFUSE);
        AuditDisplay shown = phaseAudit(Phase.SPEC);

        assertAll(
            () -> assertEquals(State.refused, shown.state()),
            () -> assertEquals("REFUSE, round 2", shown.text()),
            () -> assertEquals(2, shown.round()),
            () -> assertTrue(shown.overridable()),
            () -> assertEquals(sprint.lockOn(AuditStep.spec(), versionOf(sprint, Phase.SPEC)), record.phaseLock("28p", Phase.SPEC)),
            () -> assertTrue(record.phaseLock("28p", Phase.SPEC).isPresent()));
    }

    @Test
    @DisplayName("P106 T4: a hire SIGN_OFF on another version reads otherVersion with both shas cut to 12 characters, is overridable and its lock is lockOn's")
    void aSignOffOnAnotherVersionReadsOtherVersion() throws IOException {
        Sprint sprint = sprint();
        record(sprint, Gate.RAW_SPEC, "", versionOf(sprint, Phase.SPEC), Kind.OTHER_VERSION);
        AuditDisplay shown = phaseAudit(Phase.SPEC);
        String now = versionOf(sprint, Phase.SPEC);

        assertAll(
            () -> assertEquals(State.otherVersion, shown.state()),
            () -> assertEquals("audited on another version (" + sha12(OTHER) + "), the document is now " + sha12(now), shown.text()),
            () -> assertTrue(shown.overridable()),
            () -> assertEquals(sprint.lockOn(AuditStep.spec(), now), record.phaseLock("28p", Phase.SPEC)),
            () -> assertTrue(record.phaseLock("28p", Phase.SPEC).isPresent()));
    }

    @Test
    @DisplayName("P106 T5: an audit with the verdict NONE reads missing, not audited, and is overridable")
    void aVerdictNoneReadsMissing() throws IOException {
        Sprint sprint = sprint();
        record(sprint, Gate.RAW_SPEC, "", versionOf(sprint, Phase.SPEC), Kind.VERDICT_NONE);
        AuditDisplay shown = phaseAudit(Phase.SPEC);

        assertAll(
            () -> assertEquals(State.missing, shown.state()),
            () -> assertEquals("not audited", shown.text()),
            () -> assertEquals("hire-7", shown.hireId()),
            () -> assertEquals(1, shown.round()),
            () -> assertTrue(shown.overridable()),
            () -> assertTrue(record.phaseLock("28p", Phase.SPEC).isPresent()));
    }

    @Test
    @DisplayName("P106 T6: an imported audit he has not signed reads importedUnsigned with its file, no hire, and is overridable")
    void anUnsignedImportedAuditReadsImportedUnsigned() throws IOException {
        Sprint sprint = sprint();
        record(sprint, Gate.RAW_SPEC, "", versionOf(sprint, Phase.SPEC), Kind.IMPORTED_UNSIGNED);
        AuditDisplay shown = phaseAudit(Phase.SPEC);

        assertAll(
            () -> assertEquals(State.importedUnsigned, shown.state()),
            () -> assertEquals("imported from audit.md, not yet signed", shown.text()),
            () -> assertEquals("audit.md", shown.file()),
            () -> assertNull(shown.hireId()),
            () -> assertTrue(shown.overridable()),
            () -> assertTrue(record.phaseLock("28p", Phase.SPEC).isPresent()));
    }

    @Test
    @DisplayName("P106 T7: an imported audit he signed with SIGN_OFF on the version reads imported, is not overridable and has no lock")
    void aSignedImportedAuditReadsImported() throws IOException {
        Sprint sprint = sprint();
        record(sprint, Gate.RAW_SPEC, "", versionOf(sprint, Phase.SPEC), Kind.IMPORTED_SIGNED);
        AuditDisplay shown = phaseAudit(Phase.SPEC);

        assertAll(
            () -> assertEquals(State.imported, shown.state()),
            () -> assertEquals("imported from audit.md, signed by you", shown.text()),
            () -> assertEquals("audit.md", shown.file()),
            () -> assertNull(shown.hireId()),
            () -> assertFalse(shown.overridable()),
            () -> assertEquals(Optional.empty(), record.phaseLock("28p", Phase.SPEC)));
    }

    @Test
    @DisplayName("P106 T8: a PLAN row reads the same way against the plan step and the plan document's sha, one signed and one missing")
    void aPlanRowReadsAgainstThePlanStep() throws IOException {
        Sprint sprint = sprint();
        AuditDisplay none = phaseAudit(Phase.PLAN);
        Optional<String> noneLock = record.phaseLock("28p", Phase.PLAN);
        Optional<String> expectedLock = sprint.lockOn(AuditStep.plan(), versionOf(sprint, Phase.PLAN));
        record(sprint, Gate.SPEC_PLAN, "", versionOf(sprint, Phase.PLAN), Kind.HIRED_SIGN_OFF);
        AuditDisplay signed = phaseAudit(Phase.PLAN);

        assertAll(
            () -> assertEquals(State.missing, none.state()),
            () -> assertEquals(expectedLock, noneLock),
            () -> assertTrue(noneLock.isPresent()),
            () -> assertEquals(State.signed, signed.state()),
            () -> assertEquals("audited, SIGN-OFF, round 1", signed.text()),
            () -> assertEquals(sprint.phase(Phase.SPEC).document() + " at " + sha12(BASELINE), signed.against()),
            () -> assertFalse(signed.overridable()),
            () -> assertEquals(Optional.empty(), record.phaseLock("28p", Phase.PLAN)),
            () -> assertEquals(State.missing, phaseAudit(Phase.SPEC).state(), "the SPEC row does not read the plan's audit"));
    }

    @Test
    @DisplayName("P106 T9: a stage with a checkpoint reads the same words from its checkpoint audit, one signed and one missing; a stage without a checkpoint has no audit")
    void aStageReadsItsCheckpointAudit() throws IOException {
        Sprint sprint = sprint();
        AuditDisplay none = record.stageAudit("28p", "S1").orElseThrow();
        AuditFixtures.signOffCheckpoint(sprint, "C1");
        AuditDisplay signed = record.stageAudit("28p", "S1").orElseThrow();

        assertAll(
            () -> assertEquals(State.missing, none.state()),
            () -> assertEquals("not audited", none.text()),
            () -> assertTrue(none.overridable()),
            () -> assertEquals(State.signed, signed.state()),
            () -> assertEquals("audited, SIGN-OFF, round 1", signed.text()),
            () -> assertEquals("fixture", signed.hireId()),
            () -> assertFalse(signed.overridable()),
            () -> assertEquals(Optional.empty(), record.stageAudit("28p", "S2"), "no checkpoint: no audit"));
    }

    @Test
    @DisplayName("P106 T10: for every kind of audit on the spec, the plan and a checkpoint the lock is empty exactly when the state is signed or imported, and it is lockOn's reason")
    void theLockIsEmptyExactlyWhenTheStateCounts() throws IOException {
        for (Kind kind : Kind.values()) {
            ProjectRecord held = ProjectRecord.inMemory();
            String name = "k" + kind.ordinal();
            Sprint sprint = held.addSprint(name);
            for (Phase phase : new Phase[] {Phase.BRAINSTORM, Phase.SPEC, Phase.PLAN}) {
                Path document = Files.createDirectories(folder.resolve(name)).resolve(phase.name().toLowerCase() + ".md");
                Files.writeString(document, "the " + phase + " of " + name);
                sprint.setPhase(phase, document.toString(), PhaseState.NOT_STARTED);
            }
            sprint.addStage("S1", "", "first", "from the plan", "C1", false, "");
            String spec = versionOf(sprint, Phase.SPEC);
            String plan = versionOf(sprint, Phase.PLAN);
            record(sprint, Gate.RAW_SPEC, "", spec, kind);
            record(sprint, Gate.SPEC_PLAN, "", plan, kind);
            record(sprint, Gate.CHECKPOINT, "C1", "", kind);
            boolean counts = kind == Kind.HIRED_SIGN_OFF || kind == Kind.IMPORTED_SIGNED;

            AuditDisplay specRow = held.phaseAudit(name, Phase.SPEC).orElseThrow();
            AuditDisplay planRow = held.phaseAudit(name, Phase.PLAN).orElseThrow();
            AuditDisplay stageRow = held.stageAudit(name, "S1").orElseThrow();
            assertAll(kind.name(),
                () -> assertEquals(counts, specRow.state() == State.signed || specRow.state() == State.imported, "spec state " + specRow.state()),
                () -> assertEquals(counts, planRow.state() == State.signed || planRow.state() == State.imported, "plan state " + planRow.state()),
                () -> assertEquals(counts, stageRow.state() == State.signed || stageRow.state() == State.imported, "stage state " + stageRow.state()),
                () -> assertEquals(sprint.lockOn(AuditStep.spec(), spec), held.phaseLock(name, Phase.SPEC), "spec lock"),
                () -> assertEquals(sprint.lockOn(AuditStep.plan(), plan), held.phaseLock(name, Phase.PLAN), "plan lock"),
                () -> assertEquals(counts, sprint.lockOn(AuditStep.checkpoint("C1"), "").isEmpty(), "checkpoint lock"),
                () -> assertEquals(counts, held.phaseLock(name, Phase.SPEC).isEmpty(), "spec lock empty"),
                () -> assertEquals(counts, held.phaseLock(name, Phase.PLAN).isEmpty(), "plan lock empty"),
                () -> assertEquals(!counts, stageRow.overridable(), "stage overridable"));
        }
    }

    @Test
    @DisplayName("P106 T11: no audit and no lock for BRAINSTORM, AUDIT, SIGN_OFF, DESIGN, an unknown sprint or any phase or stage of a CLOSED sprint")
    void whereThereIsNoAuditRow() throws IOException {
        sprint();
        List<Phase> others = List.of(Phase.BRAINSTORM, Phase.AUDIT, Phase.SIGN_OFF, Phase.DESIGN);
        Sprint closed = record.addSprint("28q");
        closed.addStage("S1", "", "first", "from the plan", "C1", false, "");
        closed.restoreStanding(Sprint.Standing.CLOSED, closed.documents(), closed.cutFrom());

        assertAll(
            () -> others.forEach(phase -> assertEquals(Optional.empty(), record.phaseAudit("28p", phase), "audit of " + phase)),
            () -> others.forEach(phase -> assertEquals(Optional.empty(), record.phaseLock("28p", phase), "lock of " + phase)),
            () -> assertEquals(Optional.empty(), record.phaseAudit("nope", Phase.SPEC)),
            () -> assertEquals(Optional.empty(), record.phaseLock("nope", Phase.SPEC)),
            () -> assertEquals(Optional.empty(), record.stageAudit("nope", "S1")),
            () -> assertEquals(Optional.empty(), record.stageAudit("28p", "nope")),
            () -> {
                for (Phase phase : Phase.values()) {
                    assertEquals(Optional.empty(), record.phaseAudit("28q", phase), "closed audit of " + phase);
                    assertEquals(Optional.empty(), record.phaseLock("28q", phase), "closed lock of " + phase);
                }
            },
            () -> assertEquals(Optional.empty(), record.stageAudit("28q", "S1"), "closed stage"));
    }

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static final List<String> KEYS = List.of("state", "text", "against", "file", "hireId", "round", "overridable");

    private static JsonNode phaseRow(JsonNode snapshot, String sprint, Phase phase) {
        for (JsonNode shown : snapshot.path("sprints")) {
            if (shown.path("name").asText().equals(sprint)) {
                for (JsonNode row : shown.path("phases")) {
                    if (row.path("phase").asText().equals(phase.name())) {
                        return row;
                    }
                }
            }
        }
        throw new AssertionError("no phase row " + sprint + "/" + phase);
    }

    private static JsonNode stageRow(JsonNode snapshot, String sprint, String stage) {
        for (JsonNode shown : snapshot.path("sprints")) {
            if (shown.path("name").asText().equals(sprint)) {
                for (JsonNode row : shown.path("stages")) {
                    if (row.path("id").asText().equals(stage)) {
                        return row;
                    }
                }
            }
        }
        throw new AssertionError("no stage row " + sprint + "/" + stage);
    }

    private static List<String> keysOf(JsonNode node) {
        List<String> keys = new ArrayList<>();
        node.fieldNames().forEachRemaining(keys::add);
        return keys;
    }

    @Test
    @DisplayName("P106 S1: the snapshot of a sprint with no audits has the SPEC and PLAN rows' audit.state missing and a lock string equal to the record's lockOn reason")
    void theSnapshotOfASprintWithNoAudits() throws IOException {
        Sprint sprint = sprint();
        JsonNode snapshot = ProjectSnapshot.of(record);
        JsonNode spec = phaseRow(snapshot, "28p", Phase.SPEC);
        JsonNode plan = phaseRow(snapshot, "28p", Phase.PLAN);

        assertAll(
            () -> assertEquals("missing", spec.path("audit").path("state").asText()),
            () -> assertTrue(spec.path("lock").isTextual(), "spec lock is a string"),
            () -> assertEquals(sprint.lockOn(AuditStep.spec(), versionOf(sprint, Phase.SPEC)).orElseThrow(), spec.path("lock").asText()),
            () -> assertEquals("missing", plan.path("audit").path("state").asText()),
            () -> assertTrue(plan.path("lock").isTextual(), "plan lock is a string"),
            () -> assertEquals(sprint.lockOn(AuditStep.plan(), versionOf(sprint, Phase.PLAN)).orElseThrow(), plan.path("lock").asText()));
    }

    @Test
    @DisplayName("P106 S2: the audit object has exactly the seven keys in order, and JSON null for file, hireId and round where there is none")
    void theAuditObjectHasSevenKeysInOrder() throws IOException {
        Sprint sprint = sprint();
        JsonNode none = phaseRow(ProjectSnapshot.of(record), "28p", Phase.SPEC).path("audit");
        record(sprint, Gate.RAW_SPEC, "", versionOf(sprint, Phase.SPEC), Kind.HIRED_SIGN_OFF);
        record(sprint, Gate.SPEC_PLAN, "", versionOf(sprint, Phase.PLAN), Kind.IMPORTED_SIGNED);
        JsonNode hired = phaseRow(ProjectSnapshot.of(record), "28p", Phase.SPEC).path("audit");
        JsonNode imported = phaseRow(ProjectSnapshot.of(record), "28p", Phase.PLAN).path("audit");

        assertAll(
            () -> assertEquals(KEYS, keysOf(none), "no audit"),
            () -> assertTrue(none.path("file").isNull() && none.path("hireId").isNull() && none.path("round").isNull(), "nulls for no audit"),
            () -> assertEquals("", none.path("against").asText()),
            () -> assertEquals(KEYS, keysOf(hired), "hired"),
            () -> assertTrue(hired.path("file").isNull(), "hired has no file"),
            () -> assertEquals("hire-7", hired.path("hireId").asText()),
            () -> assertEquals(1, hired.path("round").asInt()),
            () -> assertEquals(KEYS, keysOf(imported), "imported"),
            () -> assertEquals("audit.md", imported.path("file").asText()),
            () -> assertTrue(imported.path("hireId").isNull(), "imported has no hire"));
    }

    @Test
    @DisplayName("P106 S3: each producible state reaches the JSON with its text and overridable, and the SPEC lock is JSON null for signed and imported")
    void eachStateReachesTheJson() throws IOException {
        for (Kind kind : Kind.values()) {
            ProjectRecord held = ProjectRecord.inMemory();
            String name = "k" + kind.ordinal();
            Sprint sprint = held.addSprint(name);
            Path document = Files.createDirectories(folder.resolve(name)).resolve("spec.md");
            Files.writeString(document, "the spec of " + name);
            sprint.setPhase(Phase.SPEC, document.toString(), PhaseState.NOT_STARTED);
            String version = versionOf(sprint, Phase.SPEC);
            record(sprint, Gate.RAW_SPEC, "", version, kind);
            JsonNode row = phaseRow(ProjectSnapshot.of(held), name, Phase.SPEC);
            JsonNode audit = row.path("audit");
            String text = switch (kind) {
                case HIRED_SIGN_OFF -> "audited, SIGN-OFF, round 1";
                case HIRED_REFUSE -> "REFUSE, round 1";
                case OTHER_VERSION -> "audited on another version (" + sha12(OTHER) + "), the document is now " + sha12(version);
                case VERDICT_NONE -> "not audited";
                case IMPORTED_UNSIGNED -> "imported from audit.md, not yet signed";
                case IMPORTED_SIGNED -> "imported from audit.md, signed by you";
            };
            String state = switch (kind) {
                case HIRED_SIGN_OFF -> "signed";
                case HIRED_REFUSE -> "refused";
                case OTHER_VERSION -> "otherVersion";
                case VERDICT_NONE -> "missing";
                case IMPORTED_UNSIGNED -> "importedUnsigned";
                case IMPORTED_SIGNED -> "imported";
            };
            boolean counts = kind == Kind.HIRED_SIGN_OFF || kind == Kind.IMPORTED_SIGNED;
            assertAll(kind.name(),
                () -> assertEquals(state, audit.path("state").asText()),
                () -> assertEquals(text, audit.path("text").asText()),
                () -> assertEquals(!counts, audit.path("overridable").asBoolean()),
                () -> assertTrue(audit.path("overridable").isBoolean()),
                () -> assertEquals(counts, row.path("lock").isNull(), "lock is JSON null exactly when the audit counts"),
                () -> assertTrue(row.has("lock"), "the lock key is always written"));
        }
    }

    @Test
    @DisplayName("P106 S4: the BRAINSTORM, AUDIT, SIGN_OFF and DESIGN phase entries carry neither audit nor lock")
    void theOtherPhasesCarryNeither() throws IOException {
        sprint();
        JsonNode snapshot = ProjectSnapshot.of(record);

        for (Phase phase : List.of(Phase.BRAINSTORM, Phase.AUDIT, Phase.SIGN_OFF, Phase.DESIGN)) {
            JsonNode row = phaseRow(snapshot, "28p", phase);
            assertAll(phase.name(),
                () -> assertFalse(row.has("audit"), phase + " has audit"),
                () -> assertFalse(row.has("lock"), phase + " has lock"));
        }
    }

    @Test
    @DisplayName("P106 S5: a stage with a checkpoint carries audit and a stage without one carries no audit key")
    void aStageCarriesAnAuditOnlyWithACheckpoint() throws IOException {
        sprint();
        JsonNode snapshot = ProjectSnapshot.of(record);

        assertAll(
            () -> assertEquals(KEYS, keysOf(stageRow(snapshot, "28p", "S1").path("audit"))),
            () -> assertEquals("missing", stageRow(snapshot, "28p", "S1").path("audit").path("state").asText()),
            () -> assertFalse(stageRow(snapshot, "28p", "S2").has("audit")),
            () -> assertFalse(stageRow(snapshot, "28p", "S1").has("lock"), "a stage carries no lock"));
    }

    @Test
    @DisplayName("P106 S6: a CLOSED sprint's phases and stages carry no audit or lock keys")
    void aClosedSprintCarriesNoAuditRows() throws IOException {
        sprint();
        Sprint closed = record.addSprint("28q");
        closed.addStage("S1", "", "first", "from the plan", "C1", false, "");
        closed.restoreStanding(Sprint.Standing.CLOSED, closed.documents(), closed.cutFrom());
        JsonNode snapshot = ProjectSnapshot.of(record);

        assertEquals("closed", snapshot.path("sprints").get(1).path("standing").asText());
        for (Phase phase : Phase.values()) {
            JsonNode row = phaseRow(snapshot, "28q", phase);
            assertAll(phase.name(),
                () -> assertFalse(row.has("audit"), phase + " has audit"),
                () -> assertFalse(row.has("lock"), phase + " has lock"));
        }
        assertAll(
            () -> assertFalse(stageRow(snapshot, "28q", "S1").has("audit")),
            () -> assertTrue(phaseRow(snapshot, "28p", Phase.SPEC).has("audit"), "the open sprint beside it still has them"));
    }

    @Test
    @DisplayName("P106 S7: the lock text equals lockOn for the SPEC and PLAN, and a stage's audit.state follows stageClosed: plans passed with a missing audit is not closed, with a signed audit it is")
    void theLockIsLockOnAndTheStageStateFollowsStageClosed() throws IOException {
        Sprint sprint = sprint();
        List<PlannedStep> chain = new ArrayList<>();
        for (int step = 0; step < 2; step++) {
            chain.add(new PlannedStep("step " + step, "compile_workspace", MAPPER.createObjectNode(), null, false, false));
        }
        PlanId plan = record.ledger().openSprint("work", "", chain);
        for (int step = 0; step < 2; step++) {
            record.ledger().advanceIfGatePassed(plan, new GateOutcome("compile_workspace", MAPPER.createObjectNode(), 0, true));
        }
        record.attach(plan, "28p", "S1");
        record(sprint, Gate.RAW_SPEC, "", versionOf(sprint, Phase.SPEC), Kind.HIRED_REFUSE);
        JsonNode before = ProjectSnapshot.of(record);
        boolean closedBefore = record.stageClosed("28p", "S1");
        AuditFixtures.signOffCheckpoint(sprint, "C1");
        JsonNode after = ProjectSnapshot.of(record);

        assertAll(
            () -> assertEquals(sprint.lockOn(AuditStep.spec(), versionOf(sprint, Phase.SPEC)).orElseThrow(),
                phaseRow(before, "28p", Phase.SPEC).path("lock").asText(), "spec lock"),
            () -> assertEquals(sprint.lockOn(AuditStep.plan(), versionOf(sprint, Phase.PLAN)).orElseThrow(),
                phaseRow(before, "28p", Phase.PLAN).path("lock").asText(), "plan lock"),
            () -> assertFalse(closedBefore, "plans passed, audit missing: not closed"),
            () -> assertFalse(before.path("closed").findValuesAsText("stage").contains("S1"), "not in closed"),
            () -> assertEquals("missing", stageRow(before, "28p", "S1").path("audit").path("state").asText()),
            () -> assertTrue(record.stageClosed("28p", "S1"), "after the signed audit: closed"),
            () -> assertTrue(after.path("closed").findValuesAsText("stage").contains("S1"), "in closed"),
            () -> assertEquals("signed", stageRow(after, "28p", "S1").path("audit").path("state").asText()));
    }
}
