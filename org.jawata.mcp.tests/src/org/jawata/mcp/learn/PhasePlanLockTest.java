package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

import org.jawata.mcp.agent.Channel;
import org.jawata.mcp.learn.Audit.Gate;
import org.jawata.mcp.learn.Audit.Verdict;
import org.jawata.mcp.learn.ProjectRecord.Answer;
import org.jawata.mcp.learn.ProjectRecord.AuditStep;
import org.jawata.mcp.learn.ProjectRecord.Sprint;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * The plan lock for the plan of one phase (28i R1.1 B2 cut, step E4, design addition E4a). A phase, in the person's meaning, is a slice of
 * several stages; one that carries a plan of its own has that plan approved by {@code approve_plan} with the phase, and that approval is held
 * by the same lock as the sprint's plan, asked for this phase's plan: its own spec to plan audit must count, sign off and have seen this
 * version, or he overrode it. The sprint's audit opens no phase's plan and a phase's audit does not open the sprint's.
 */
class PhasePlanLockTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Audit.Source HIRED = new Audit.Hired("hire-1");

    @TempDir
    Path folder;

    /** Sprint 28h with an approved plan of its own, the phase 2e with a written plan of its own, stage W1 in 2e and stage Z in no phase. */
    private Sprint sprintWithAPhase(ProjectRecord record) throws IOException {
        Path plans = Files.createTempDirectory(folder, "plans");
        Sprint sprint = record.addSprint("28h", plans, null);
        Files.writeString(Path.of(sprint.documents().plan()), "the plan of 28h");
        sprint.addPhase("2e", Files.writeString(plans.resolve("plan-2e.md"), "the plan of phase 2e").toString());
        sprint.addStage("W1", "", "first of 2e", "from the plan", "", true, "the person sees it", List.of(), "2e");
        sprint.addStage("Z", "", "in no phase", "from the plan", "", true, "the person sees it");
        AuditFixtures.signOffSpecPlan(sprint);
        assertTrue(record.approvePlan(Channel.HOST, "28h", "").applied(), "the sprint's plan is approved");
        return sprint;
    }

    private static String versionOfThePhasesPlan(Sprint sprint) {
        return AuditFixtures.shaOf(sprint.planDocument(AuditStep.plan("2e")));
    }

    private static void auditOfThePhasesPlan(Sprint sprint, Verdict verdict, String auditedSha, Audit.Source source) {
        AuditFixtures.record(sprint, Gate.SPEC_PLAN, AuditStep.plan("2e").checkpoint(), verdict, auditedSha, source);
    }

    private static long approvals(ProjectRecord record) {
        return record.history().stream().filter(entry -> entry.name().equals("approve_plan") && entry.arguments().has("phase")).count();
    }

    private static Channel anAgentsChannel() {
        return Arrays.stream(Channel.values()).filter(channel -> channel != Channel.HOST).findFirst().orElseThrow();
    }

    @Test
    @DisplayName("the lock's key for a phase's plan is the plan gate with the phase as its subject; a blank phase is the sprint's plan; no other step is of a phase")
    void theKeyOfAPhasesPlan() {
        assertAll(
            () -> assertEquals(new AuditStep(Gate.SPEC_PLAN, "phase:2e"), AuditStep.plan("2e")),
            () -> assertEquals(Optional.of("2e"), AuditStep.plan("2e").phase()),
            () -> assertEquals(AuditStep.plan(), AuditStep.plan(" ")),
            () -> assertEquals(Optional.empty(), AuditStep.plan().phase()),
            () -> assertEquals(Optional.empty(), AuditStep.checkpoint("phase:2e").phase(), "a checkpoint of that name is no phase's plan"));
    }

    @Test
    @DisplayName("with no audit of its own a phase's plan is not approved, although the sprint's plan is: the lock's sentence names the phase and the ways on, and nothing is recorded")
    void theSprintsAuditOpensNoPhasesPlan() throws IOException {
        ProjectRecord record = ProjectRecord.inMemory();
        Sprint sprint = sprintWithAPhase(record);

        Answer answer = record.approvePlan(Channel.HOST, "28h", "2e");
        ProjectRecord.Lock phaseLock = sprint.lockOf(AuditStep.plan("2e"), "").orElseThrow();

        assertAll(
            () -> assertFalse(answer.applied()),
            () -> assertEquals(new ProjectRecord.Lock("28h", AuditStep.plan("2e"), "not audited", ""), phaseLock),
            () -> assertEquals(phaseLock.sentence(), answer.reason()),
            () -> assertNull(sprint.phaseNamed("2e").orElseThrow().approved()),
            () -> assertEquals(0, approvals(record), "no approval of a phase's plan in the history"),
            () -> assertFalse(sprint.whyNoPlan(sprint.stage("W1").orElseThrow()).isEmpty()),
            () -> assertTrue(sprint.stage("W1").orElseThrow().releaseChoice().isEmpty(), "the sprint's approval chose nothing for a stage of the phase's plan"),
            () -> assertTrue(sprint.stage("Z").orElseThrow().releaseChoice().isPresent(), "and chose for the stage its own plan holds"));
    }

    @Test
    @DisplayName("a REFUSE, a sign-off of another version and an unsigned imported sign-off each leave a phase's plan unapproved")
    void anAuditThatDoesNotCountLeavesThePhasesPlanUnapproved() throws IOException {
        ProjectRecord refused = ProjectRecord.inMemory();
        Sprint first = sprintWithAPhase(refused);
        auditOfThePhasesPlan(first, Verdict.REFUSE, versionOfThePhasesPlan(first), HIRED);
        ProjectRecord otherVersion = ProjectRecord.inMemory();
        Sprint second = sprintWithAPhase(otherVersion);
        auditOfThePhasesPlan(second, Verdict.SIGN_OFF, "the-sha-of-another-version", HIRED);
        ProjectRecord unsigned = ProjectRecord.inMemory();
        Sprint third = sprintWithAPhase(unsigned);
        auditOfThePhasesPlan(third, Verdict.SIGN_OFF, versionOfThePhasesPlan(third), new Audit.Imported("audit-2e.md", "file-sha", null));

        assertAll(
            () -> assertFalse(refused.approvePlan(Channel.HOST, "28h", "2e").applied(), "REFUSE"),
            () -> assertFalse(otherVersion.approvePlan(Channel.HOST, "28h", "2e").applied(), "another version"),
            () -> assertFalse(unsigned.approvePlan(Channel.HOST, "28h", "2e").applied(), "imported, not signed"),
            () -> assertNull(first.phaseNamed("2e").orElseThrow().approved()),
            () -> assertNull(second.phaseNamed("2e").orElseThrow().approved()),
            () -> assertNull(third.phaseNamed("2e").orElseThrow().approved()));
    }

    @Test
    @DisplayName("a counting sign-off of this version of the phase's plan approves it: the version and the time are held, a plan holds its stage, and his release choice is set for that phase's stage only")
    void aSignOffOfThisVersionApprovesThePhasesPlan() throws IOException {
        ProjectRecord record = ProjectRecord.inMemory();
        Sprint sprint = sprintWithAPhase(record);
        sprint.mark(Channel.HOST, "W1");
        Optional<String> stopsBefore = record.whyTheRunStops(new Run(Clock.systemUTC()));
        Instant chosenForZ = sprint.stage("Z").orElseThrow().releaseChoice().orElseThrow().at();
        auditOfThePhasesPlan(sprint, Verdict.SIGN_OFF, versionOfThePhasesPlan(sprint), HIRED);

        JsonNode answer = record.command(Channel.HOST, "approve_plan", JSON.createObjectNode().put("sprint", "28h").put("phase", "2e"));

        assertAll(
            () -> assertEquals(Optional.of("the plan of phase 2e of 28h is in its audit (round 1)"), stopsBefore),
            () -> assertTrue(answer.path("ok").asBoolean(), answer.toString()),
            () -> assertEquals(versionOfThePhasesPlan(sprint), sprint.phaseNamed("2e").orElseThrow().approved().sha256()),
            () -> assertTrue(sprint.whyNoPlan(sprint.stage("W1").orElseThrow()).isEmpty()),
            () -> assertTrue(sprint.stage("W1").orElseThrow().releaseChoice().orElseThrow().release(), "the plan's advice became his choice for W1"),
            () -> assertEquals(chosenForZ, sprint.stage("Z").orElseThrow().releaseChoice().orElseThrow().at(), "Z's choice was not touched"),
            () -> assertEquals(1, approvals(record)),
            () -> assertEquals(Optional.empty(), record.whyTheRunStops(new Run(Clock.systemUTC())), "the run goes on"));
    }

    @Test
    @DisplayName("a phase's sign-off does not open the sprint's plan")
    void aPhasesAuditDoesNotOpenTheSprintsPlan() throws IOException {
        ProjectRecord record = ProjectRecord.inMemory();
        Sprint sprint = record.addSprint("28i", Files.createDirectories(folder.resolve("plans")), null);
        Files.writeString(Path.of(sprint.documents().plan()), "the plan of 28i");
        sprint.addPhase("2e", Files.writeString(folder.resolve("plan-2e.md"), "the plan of phase 2e").toString());
        auditOfThePhasesPlan(sprint, Verdict.SIGN_OFF, AuditFixtures.shaOf(sprint.documents().plan()), HIRED);

        Answer answer = record.approvePlan(Channel.HOST, "28i", "");
        ProjectRecord.Lock lock = sprint.lockOf(AuditStep.plan(), AuditFixtures.shaOf(sprint.documents().plan())).orElseThrow();

        assertAll(
            () -> assertFalse(answer.applied()),
            () -> assertEquals(new ProjectRecord.Lock("28i", AuditStep.plan(), "not audited", ""), lock),
            () -> assertEquals(lock.sentence(), answer.reason()));
    }

    @Test
    @DisplayName("approving a phase's plan is refused from an agent's channel, for a phase the sprint does not have and for a phase with no plan of its own")
    void whatIsRefused() throws IOException {
        ProjectRecord record = ProjectRecord.inMemory();
        Sprint sprint = sprintWithAPhase(record);
        sprint.addPhase("3", "");
        auditOfThePhasesPlan(sprint, Verdict.SIGN_OFF, versionOfThePhasesPlan(sprint), HIRED);

        Answer agent = record.approvePlan(anAgentsChannel(), "28h", "2e");
        Answer unknown = record.approvePlan(Channel.HOST, "28h", "9z");
        Answer noOwnPlan = record.approvePlan(Channel.HOST, "28h", "3");

        assertAll(
            () -> assertFalse(agent.applied()),
            () -> assertTrue(agent.reason().startsWith("approve_plan is his command"), agent.reason()),
            () -> assertEquals("sprint 28h has no phase 9z", unknown.reason()),
            () -> assertEquals("phase 3 of sprint 28h has no plan of its own: the sprint's plan holds its stages", noOwnPlan.reason()),
            () -> assertNull(sprint.phaseNamed("2e").orElseThrow().approved(), "the agent's call approved nothing"));
    }

    @Test
    @DisplayName("his override of one phase's plan audit lets that plan's approval through and holds for that version only; an agent's override is refused")
    void hisOverrideOfAPhasesPlanAudit() throws IOException {
        ProjectRecord record = ProjectRecord.inMemory();
        Sprint sprint = sprintWithAPhase(record);
        ObjectNode override = JSON.createObjectNode().put("sprint", "28h").put("step", "plan").put("phase", "2e");

        JsonNode fromAnAgent = record.command(anAgentsChannel(), "override", override);
        boolean lockedBefore = !record.approvePlan(Channel.HOST, "28h", "2e").applied();
        JsonNode fromHim = record.command(Channel.HOST, "override", override);
        Optional<String> lockAfter = sprint.lockOn(AuditStep.plan("2e"), versionOfThePhasesPlan(sprint));
        Files.writeString(Path.of(sprint.planDocument(AuditStep.plan("2e"))), "the plan of phase 2e, edited after the override");
        Answer afterTheEdit = record.approvePlan(Channel.HOST, "28h", "2e");

        assertAll(
            () -> assertFalse(fromAnAgent.path("ok").asBoolean(), fromAnAgent.toString()),
            () -> assertTrue(lockedBefore, "locked before his override"),
            () -> assertTrue(fromHim.path("ok").asBoolean(), fromHim.toString()),
            () -> assertEquals(Optional.empty(), lockAfter, "his override opens the lock for that version"),
            () -> assertFalse(afterTheEdit.applied(), "the override does not hold for another version"));
    }

    @Test
    @DisplayName("an audit of a phase's plan, his override of it and the approval are kept in the record's file, and the audit's row has the keys of every audit row")
    void theFileKeepsAPhasesAuditOverrideAndApproval() throws IOException {
        Path file = folder.resolve("project-control.json");
        ProjectRecord first = ProjectRecord.keptInFile(file, null);
        Sprint sprint = sprintWithAPhase(first);
        auditOfThePhasesPlan(sprint, Verdict.SIGN_OFF, versionOfThePhasesPlan(sprint), HIRED);
        assertTrue(first.approvePlan(Channel.HOST, "28h", "2e").applied(), "the phase's plan is approved");

        JsonNode audits = JSON.readTree(Files.readAllBytes(file)).path("sprints").get(0).path("audits");
        Sprint back = ProjectRecord.keptInFile(file, null).sprint("28h").orElseThrow();

        assertAll(
            () -> assertEquals(2, audits.size(), "the sprint's audit and the phase's"),
            () -> assertEquals(List.copyOf(iterable(audits.get(0).fieldNames())), List.copyOf(iterable(audits.get(1).fieldNames())), "the same keys"),
            () -> assertEquals("phase:2e", audits.get(1).path("checkpoint").asText()),
            () -> assertEquals(sprint.phaseNamed("2e").orElseThrow(), back.phaseNamed("2e").orElseThrow(), "the approval reads back"),
            () -> assertEquals(Optional.empty(), back.lockOn(AuditStep.plan("2e"), versionOfThePhasesPlan(sprint)), "the audit reads back and still opens the lock"),
            () -> assertTrue(back.whyNoPlan(back.stage("W1").orElseThrow()).isEmpty()));
    }

    /** The row of the phase in the snapshot's rows of sprints (the open and closed sprints, or the found ones under notInTheRecordYet). */
    private static JsonNode phaseRow(JsonNode sprints, String sprint, String phase) {
        for (JsonNode shown : sprints) {
            if (shown.path("name").asText().equals(sprint)) {
                for (JsonNode row : shown.path("phases")) {
                    if (row.path("name").asText().equals(phase)) {
                        return row;
                    }
                }
            }
        }
        throw new AssertionError("no phase row " + sprint + "/" + phase + " in " + sprints);
    }

    @Test
    @DisplayName("FIX-E4 a: the phase row of a plan no audit covers carries lock (the sentence of lockOn) and lockHire (an object that AuditOrder.from reads as the SPEC_PLAN order of that phase)")
    void thePhaseRowOfAnUnauditedPlanCarriesItsLockAndItsHireCall() throws IOException {
        ProjectRecord record = ProjectRecord.inMemory();
        Sprint sprint = sprintWithAPhase(record);
        JsonNode row = phaseRow(ProjectSnapshot.of(record).path("sprints"), "28h", "2e");
        Optional<String> oracle = sprint.lockOn(AuditStep.plan("2e"), versionOfThePhasesPlan(sprint));

        assertAll(
            () -> assertTrue(oracle.isPresent(), "lockOn locks the phase's plan"),
            () -> assertTrue(row.path("lock").isTextual(), "lock is a string: " + row),
            () -> assertEquals(oracle.orElseThrow(), row.path("lock").asText()),
            () -> assertTrue(row.path("lockHire").isObject(), "lockHire is an object: " + row),
            () -> {
                AuditOrder order = AuditOrder.from(row.path("lockHire"));
                assertEquals(Gate.SPEC_PLAN, order.gate());
                assertEquals("28h", order.sprint());
                assertEquals(AuditStep.plan("2e").checkpoint(), order.checkpoint());
            });
    }

    @Test
    @DisplayName("FIX-E4 b1: the phase row of a plan whose audit counts carries both keys, JSON null")
    void thePhaseRowOfAnAuditedPlanCarriesNullLocks() throws IOException {
        ProjectRecord record = ProjectRecord.inMemory();
        Sprint sprint = sprintWithAPhase(record);
        auditOfThePhasesPlan(sprint, Verdict.SIGN_OFF, versionOfThePhasesPlan(sprint), HIRED);
        JsonNode row = phaseRow(ProjectSnapshot.of(record).path("sprints"), "28h", "2e");

        assertAll(
            () -> assertTrue(row.has("lock") && row.has("lockHire"), "both keys are written: " + row),
            () -> assertTrue(row.path("lock").isNull(), "a counting audit leaves no lock: " + row),
            () -> assertTrue(row.path("lockHire").isNull(), "and no hire call: " + row));
    }

    @Test
    @DisplayName("FIX-E4 b2: a phase with no plan document of its own carries neither lock nor lockHire; nor does any phase of a found sprint")
    void aPhaseWithNoLockViewCarriesNoLockKeys() throws IOException {
        ProjectRecord record = ProjectRecord.inMemory();
        Sprint sprint = sprintWithAPhase(record);
        sprint.addPhase("3", "");
        Path foundPlan = Files.writeString(folder.resolve("plan-found-2e.md"), "the plan of phase 2e of a found sprint");
        assertTrue(record.found("28f", ProjectRecord.Documents.none(), List.of(), List.of(), List.of(), List.of(),
            List.of(new ProjectRecord.FoundPhase("2e", foundPlan.toString())), null, null).applied(), "the sprint is found");
        JsonNode snapshot = ProjectSnapshot.of(record);
        JsonNode withNoPlan = phaseRow(snapshot.path("sprints"), "28h", "3");
        JsonNode ofFound = phaseRow(snapshot.path("notInTheRecordYet").path("sprints"), "28f", "2e");

        assertAll(
            () -> assertFalse(withNoPlan.has("lock") || withNoPlan.has("lockHire"), "no plan of its own: " + withNoPlan),
            () -> assertEquals(foundPlan.toString(), ofFound.path("plan").asText(), "the found phase has a plan of its own"),
            () -> assertFalse(ofFound.has("lock") || ofFound.has("lockHire"), "a found sprint's phase: " + ofFound));
    }

    private static List<String> iterable(java.util.Iterator<String> names) {
        List<String> all = new java.util.ArrayList<>();
        names.forEachRemaining(all::add);
        return all;
    }
}
