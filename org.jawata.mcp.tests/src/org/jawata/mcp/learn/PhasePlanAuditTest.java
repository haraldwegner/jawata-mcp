package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

import org.jawata.mcp.agent.Channel;
import org.jawata.mcp.learn.Audit.Gate;
import org.jawata.mcp.learn.ProjectRecord.Answer;
import org.jawata.mcp.learn.ProjectRecord.AuditStep;
import org.jawata.mcp.learn.ProjectRecord.DocumentStep;
import org.jawata.mcp.learn.ProjectRecord.Sprint;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * How an audit of one phase's plan enters the record (28i R1.1 B2 cut, step E4, design addition E4a). There are two doors: the order of a
 * spec-auditor hire, and an audit he adds from a file. Each is asked with the phase, takes the version of the phase's own plan document, and
 * writes its row under the phase's subject, so that the lock of that phase's plan finds it and the lock of the sprint's plan does not. A phase
 * the sprint does not have, and a phase with no plan of its own, are refused at both doors with one sentence each.
 */
class PhasePlanAuditTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String SIGN_OFF = "The plan holds.\nVERDICT: SIGN-OFF\n";
    private static final String PHASE_2E = "phase:2e";

    @TempDir
    Path folder;

    private final ProjectRecord record = ProjectRecord.inMemory();

    /** Sprint 28h with its documents written and its spec signed by him, the phase 2e with a written plan of its own and the phase 2f with none. */
    private Sprint sprintWithPhases() throws IOException {
        Path plans = Files.createTempDirectory(folder, "plans");
        Sprint sprint = record.addSprint("28h", plans, null);
        Files.writeString(Path.of(sprint.documents().brainstorm()), "the brainstorm of 28h");
        Files.writeString(Path.of(sprint.documents().spec()), "the spec of 28h");
        Files.writeString(Path.of(sprint.documents().plan()), "the plan of 28h");
        sprint.addPhase("2e", Files.writeString(plans.resolve("plan-2e.md"), "the plan of phase 2e").toString());
        sprint.addPhase("2f", "");
        AuditFixtures.signOffRawSpec(sprint);
        assertTrue(record.signOff(Channel.HOST, "28h", DocumentStep.SPEC).applied(), "the spec is signed");
        return sprint;
    }

    @Test
    @DisplayName("the order for a phase's plan composes that phase's own plan document against the signed spec and keeps the phase as its subject; the sprint's order is unchanged")
    void theOrderOfAPhasesPlanComposesThatPlanAgainstTheSignedSpec() throws IOException {
        Sprint sprint = sprintWithPhases();
        String phasePlan = sprint.planDocument(AuditStep.plan("2e"));

        AuditOrder ofThePhase = record.auditOrder(new AuditOrder("28h", Gate.SPEC_PLAN, PHASE_2E)).order();
        AuditOrder ofTheSprint = record.auditOrder(new AuditOrder("28h", Gate.SPEC_PLAN, "")).order();

        assertAll(
            () -> assertEquals(PHASE_2E, ofThePhase.checkpoint(), "the order keeps the phase as its subject"),
            () -> assertEquals(phasePlan, ofThePhase.auditedPath()),
            () -> assertEquals(AuditFixtures.shaOf(phasePlan), ofThePhase.auditedSha()),
            () -> assertEquals(sprint.documents().spec(), ofThePhase.baselinePath()),
            () -> assertEquals(sprint.documentStep(DocumentStep.SPEC).signed().sha256(), ofThePhase.baselineSha()),
            () -> assertTrue(ofThePhase.composed()),
            () -> assertEquals("", ofTheSprint.checkpoint()),
            () -> assertEquals(sprint.documents().plan(), ofTheSprint.auditedPath()),
            () -> assertNotEquals(ofThePhase.auditedSha(), ofTheSprint.auditedSha(), "two documents, two versions"));
    }

    @Test
    @DisplayName("no order is composed for a phase the sprint does not have, a phase with no plan of its own, or a phase whose plan document is gone; an unsigned spec refuses first")
    void anOrderForAPhaseThatCannotBeAuditedIsRefused() throws IOException {
        Sprint sprint = sprintWithPhases();
        ProjectRecord unsignedRecord = ProjectRecord.inMemory();
        unsignedRecord.addSprint("28h", Files.createTempDirectory(folder, "plans"), null).addPhase("2e", "");

        AuditOrder.Result unknown = record.auditOrder(new AuditOrder("28h", Gate.SPEC_PLAN, "phase:9z"));
        AuditOrder.Result noOwnPlan = record.auditOrder(new AuditOrder("28h", Gate.SPEC_PLAN, "phase:2f"));
        Files.delete(Path.of(sprint.planDocument(AuditStep.plan("2e"))));
        AuditOrder.Result noDocument = record.auditOrder(new AuditOrder("28h", Gate.SPEC_PLAN, PHASE_2E));
        AuditOrder.Result unsigned = unsignedRecord.auditOrder(new AuditOrder("28h", Gate.SPEC_PLAN, PHASE_2E));

        assertAll(
            () -> assertTrue(unknown.refused()),
            () -> assertNull(unknown.order()),
            () -> assertEquals("sprint 28h has no phase 9z", unknown.refusal()),
            () -> assertEquals("phase 2f of sprint 28h has no plan of its own: the sprint's plan holds its stages", noOwnPlan.refusal()),
            () -> assertEquals("the plan of phase 2e of 28h has no document to audit", noDocument.refusal()),
            () -> assertEquals("the plan is audited against the signed spec; 28h's spec is not signed", unsigned.refusal()));
    }

    @Test
    @DisplayName("a hire that ends writes its audit under the phase, with the version of the phase's plan whether or not the order was composed; each phase's plan counts its own rounds and the sprint's plan its own")
    void aHireThatEndsWritesItsAuditUnderThePhase() throws IOException {
        Sprint sprint = sprintWithPhases();
        String versionOfThePhasesPlan = AuditFixtures.shaOf(sprint.planDocument(AuditStep.plan("2e")));

        Answer notComposed = record.auditHireEnded("hire-1", "spec-auditor", new AuditOrder("28h", Gate.SPEC_PLAN, PHASE_2E), "VERDICT: REFUSE");
        Optional<String> lockAfterTheRefusal = sprint.lockOn(AuditStep.plan("2e"), versionOfThePhasesPlan);
        Answer composed = record.auditHireEnded("hire-2", "spec-auditor", record.auditOrder(new AuditOrder("28h", Gate.SPEC_PLAN, PHASE_2E)).order(), SIGN_OFF);
        Answer ofTheSprint = record.auditHireEnded("hire-3", "spec-auditor", record.auditOrder(new AuditOrder("28h", Gate.SPEC_PLAN, "")).order(), SIGN_OFF);
        List<Audit> ofThePlanGate = sprint.audits().stream().filter(audit -> audit.gate() == Gate.SPEC_PLAN).toList();

        assertAll(
            () -> assertTrue(notComposed.applied() && composed.applied() && ofTheSprint.applied(), "three audits written"),
            () -> assertEquals(List.of("SPEC_PLAN:phase:2e#1", "SPEC_PLAN:phase:2e#2", "SPEC_PLAN#1"), ofThePlanGate.stream().map(Audit::id).toList()),
            () -> assertEquals(List.of(PHASE_2E, PHASE_2E, ""), ofThePlanGate.stream().map(Audit::checkpoint).toList()),
            () -> assertEquals(versionOfThePhasesPlan, ofThePlanGate.get(0).auditedSha(), "an order that was not composed takes the phase's plan as it is now"),
            () -> assertEquals(versionOfThePhasesPlan, ofThePlanGate.get(1).auditedSha()),
            () -> assertEquals(AuditFixtures.shaOf(sprint.documents().plan()), ofThePlanGate.get(2).auditedSha()),
            () -> assertTrue(lockAfterTheRefusal.isPresent(), "a REFUSE keeps the phase's plan locked"),
            () -> assertEquals(Optional.empty(), sprint.lockOn(AuditStep.plan("2e"), versionOfThePhasesPlan), "the last audit of the phase's plan signs off this version"),
            () -> assertTrue(sprint.lockOn(AuditStep.plan("2e"), "the-sha-of-another-version").isPresent(), "and no other version"));
    }

    @Test
    @DisplayName("an audit file of a found sprint for a phase is written under that phase and counts once the import by order signed it; then the phase's plan is approved and the sprint's plan stays locked")
    void anAuditFromAFileForAPhaseCountsOnceTheImportByOrderSignedIt() throws IOException {
        Path plans = Files.createTempDirectory(folder, "plans");
        String spec = Files.writeString(plans.resolve("28h-spec.md"), "the spec of 28h").toString();
        String plan = Files.writeString(plans.resolve("28h-plan.md"), "the plan of 28h").toString();
        String phasePlan = Files.writeString(plans.resolve("plan-2e.md"), "the plan of phase 2e").toString();
        String specSignOff = Files.writeString(plans.resolve("spec-signoff.md"), "signed").toString();
        String file = Files.writeString(folder.resolve("audit-2e.md"), SIGN_OFF).toString();
        Answer added = record.found("28h", new ProjectRecord.Documents("", "", spec, plan, ""), List.of(),
            List.of(new ProjectRecord.FoundAudit(Gate.SPEC_PLAN, PHASE_2E, file, 0)),
            List.of(new ProjectRecord.FoundSignOff(DocumentStep.SPEC, specSignOff)), List.of(),
            List.of(new ProjectRecord.FoundPhase("2e", phasePlan), new ProjectRecord.FoundPhase("2f", "")), List.of(), List.of());
        Sprint sprint = record.sprint("28h").orElseThrow();
        String versionOfThePhasesPlan = AuditFixtures.shaOf(sprint.planDocument(AuditStep.plan("2e")));
        boolean lockedBeforeHeSigned = !record.approvePlan(Channel.HOST, "28h", "2e").applied();
        ImportOrderInWork.importOrderInWork(record);
        Answer signed = record.importedByOrder("28h");
        Answer approved = record.approvePlan(Channel.HOST, "28h", "2e");
        List<Audit> ofThePlanGate = sprint.audits().stream().filter(audit -> audit.gate() == Gate.SPEC_PLAN).toList();

        assertAll(
            () -> assertTrue(added.applied(), added.reason()),
            () -> assertEquals(List.of("SPEC_PLAN:phase:2e#1"), ofThePlanGate.stream().map(Audit::id).toList()),
            () -> assertEquals(PHASE_2E, ofThePlanGate.get(0).checkpoint()),
            () -> assertEquals(versionOfThePhasesPlan, ofThePlanGate.get(0).auditedSha(), "stamped with the phase's plan, not the sprint's"),
            () -> assertTrue(ofThePlanGate.get(0).source() instanceof Audit.Imported, "the source is the file"),
            () -> assertTrue(lockedBeforeHeSigned, "an imported audit he has not signed does not count"),
            () -> assertTrue(signed.applied(), signed.reason()),
            () -> assertTrue(approved.applied(), approved.reason()),
            () -> assertEquals(versionOfThePhasesPlan, sprint.phaseNamed("2e").orElseThrow().approved().sha256()),
            () -> assertTrue(sprint.lockOn(AuditStep.plan(), AuditFixtures.shaOf(sprint.documents().plan())).isPresent(), "the sprint's plan is still locked"));
    }

    /** The rows of {@code waitingForYou} that name the phase 2e. */
    private List<JsonNode> rowsOfPhase2e() {
        List<JsonNode> rows = new java.util.ArrayList<>();
        for (JsonNode row : ProjectSnapshot.of(record).path("waitingForYou")) {
            if (row.path("phase").asText().equals("2e")) {
                rows.add(row);
            }
        }
        return rows;
    }

    /** The marks of the snapshot that sit on the path of the phase 2e's plan document. */
    private List<String> marksOnPhase2ePlan(Sprint sprint) {
        String path = org.jawata.mcp.access.CallPlaces.comparable(sprint.planDocument(AuditStep.plan("2e")));
        List<String> marks = new java.util.ArrayList<>();
        for (JsonNode row : ProjectSnapshot.of(record).path("marks")) {
            if (row.path("path").asText().equals(path)) {
                marks.add(row.path("mark").asText());
            }
        }
        return marks;
    }

    @Test
    @DisplayName("a phase's plan whose audit is missing or refused is not waiting for him: no approvePlan row, no WAITS mark; once its audit signs off that version both are there")
    void aPhasePlanWhoseAuditIsRefusedOrMissingIsNotWaitingForHim() throws IOException {
        Sprint sprint = sprintWithPhases();
        String version = AuditFixtures.shaOf(sprint.planDocument(AuditStep.plan("2e")));

        List<JsonNode> rowsWithoutAudit = rowsOfPhase2e();
        List<String> marksWithoutAudit = marksOnPhase2ePlan(sprint);
        AuditFixtures.record(sprint, Gate.SPEC_PLAN, PHASE_2E, Audit.Verdict.REFUSE, version, new Audit.Hired("fixture"));
        List<JsonNode> rowsRefused = rowsOfPhase2e();
        List<String> marksRefused = marksOnPhase2ePlan(sprint);
        AuditFixtures.record(sprint, Gate.SPEC_PLAN, PHASE_2E, Audit.Verdict.SIGN_OFF, version, new Audit.Hired("fixture"));
        List<JsonNode> rowsPassed = rowsOfPhase2e();
        List<String> marksPassed = marksOnPhase2ePlan(sprint);

        assertAll(
            () -> assertEquals(List.of(), rowsWithoutAudit, "no audit: no row"),
            () -> assertFalse(marksWithoutAudit.contains("WAITS"), "no audit: no WAITS mark, was " + marksWithoutAudit),
            () -> assertEquals(List.of(), rowsRefused, "a refused audit: no row"),
            () -> assertFalse(marksRefused.contains("WAITS"), "a refused audit: no WAITS mark, was " + marksRefused),
            () -> assertEquals(1, rowsPassed.size(), "a passed audit: the row is there, " + rowsPassed),
            () -> assertEquals("the plan of phase 2e waits for his approval", rowsPassed.isEmpty() ? "" : rowsPassed.get(0).path("reason").asText()),
            () -> assertEquals("approvePlan", rowsPassed.isEmpty() ? "" : rowsPassed.get(0).path("kind").asText()),
            () -> assertTrue(marksPassed.contains("WAITS"), "a passed audit: the WAITS mark is there, was " + marksPassed));
    }

    @Test
    @DisplayName("an audit from a file is refused for a phase the sprint does not have, for a phase with no plan of its own, and for a phase given with another gate; nothing is written")
    void anAuditFromAFileForAPhaseThatCannotBeAuditedIsRefused() throws IOException {
        Sprint sprint = sprintWithPhases();
        int auditsBefore = sprint.audits().size();
        int historyBefore = record.history().size();
        String file = Files.writeString(folder.resolve("audit.md"), SIGN_OFF).toString();
        ObjectNode add = JSON.createObjectNode().put("sprint", "28h").put("gate", "SPEC_PLAN").put("file", file);

        JsonNode unknown = record.command(Channel.HOST, "add_audit_from_file", add.deepCopy().put("phase", "9z"));
        JsonNode noOwnPlan = record.command(Channel.HOST, "add_audit_from_file", add.deepCopy().put("phase", "2f"));
        JsonNode anotherGate = record.command(Channel.HOST, "add_audit_from_file", add.deepCopy().put("gate", "RAW_SPEC").put("phase", "2e"));

        assertAll(
            () -> assertEquals("sprint 28h has no phase 9z", unknown.path("refused").asText()),
            () -> assertEquals("phase 2f of sprint 28h has no plan of its own: the sprint's plan holds its stages", noOwnPlan.path("refused").asText()),
            () -> assertEquals("add_audit_from_file names the phase 2e with gate RAW_SPEC: only the plan of a phase is audited, so a phase goes with gate SPEC_PLAN",
                anotherGate.path("refused").asText()),
            () -> assertFalse(unknown.path("ok").asBoolean() || noOwnPlan.path("ok").asBoolean() || anotherGate.path("ok").asBoolean()),
            () -> assertEquals(auditsBefore, sprint.audits().size(), "no audit was written"),
            () -> assertEquals(historyBefore, record.history().size(), "and no command was recorded"));
    }
}
