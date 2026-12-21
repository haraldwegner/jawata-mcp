package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import org.jawata.mcp.learn.Audit.Gate;
import org.jawata.mcp.learn.ProjectRecord.AuditStep;
import org.jawata.mcp.learn.ProjectRecord.Lock;
import org.jawata.mcp.learn.ProjectRecord.Sprint;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 28i R1.1 F2: one owner in learn writes and reads the agents' hire-call field. The {@code audit} argument a step stands for
 * ({@link AuditStep#asArgument}) read back by {@link AuditOrder#from} gives the order of that step; the refusals of a malformed argument keep
 * the sentences the hire's front door always gave; and a {@link Lock} holds the person's sentence and the agents' hire call of one step.
 */
class AuditOrderRoundTripTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static JsonNode json(String text) throws Exception {
        return JSON.readTree(text);
    }

    @Test
    @DisplayName("F2 T1: the argument of each of the four kinds of step reads back as the order of that step")
    void theArgumentOfAStepReadsBackAsItsOrder() {
        List<AuditStep> steps = List.of(AuditStep.spec(), AuditStep.plan(), AuditStep.plan("B"), AuditStep.checkpoint("C1"));

        for (AuditStep step : steps) {
            AuditOrder order = AuditOrder.from(step.asArgument("s"));
            assertAll(step.toString(),
                () -> assertEquals("s", order.sprint()),
                () -> assertEquals(step.gate(), order.gate()),
                () -> assertEquals(step.checkpoint(), order.checkpoint()));
        }
    }

    @Test
    @DisplayName("F2 T2: asArgument writes the sprint and the gate, then the checkpoint of a checkpoint step and the phase of a phase's plan, nothing else")
    void asArgumentHasTheShapeOfTheFourKinds() throws Exception {
        assertAll(
            () -> assertEquals(json("{\"sprint\":\"s\",\"gate\":\"RAW_SPEC\"}"), AuditStep.spec().asArgument("s")),
            () -> assertEquals(json("{\"sprint\":\"s\",\"gate\":\"SPEC_PLAN\"}"), AuditStep.plan().asArgument("s")),
            () -> assertEquals(json("{\"sprint\":\"s\",\"gate\":\"SPEC_PLAN\",\"phase\":\"B\"}"), AuditStep.plan("B").asArgument("s")),
            () -> assertEquals(json("{\"sprint\":\"s\",\"gate\":\"CHECKPOINT\",\"checkpoint\":\"C1\"}"), AuditStep.checkpoint("C1").asArgument("s")));
    }

    @Test
    @DisplayName("F2 T3: from refuses a malformed argument with the sentence that names what is wrong")
    void fromRefusesWithTheSentencesOfTheFrontDoor() throws Exception {
        assertAll(
            () -> assertEquals("audit is not an object: give {sprint, gate, checkpoint}, for example {\"sprint\":\"28k\",\"gate\":\"RAW_SPEC\"}",
                assertThrows(IllegalArgumentException.class, () -> AuditOrder.from(json("\"x\""))).getMessage()),
            () -> assertEquals("audit has no sprint: name the sprint the audit is of",
                assertThrows(IllegalArgumentException.class, () -> AuditOrder.from(json("{\"gate\":\"RAW_SPEC\"}"))).getMessage()),
            () -> assertEquals("audit gate 'NOPE' is not a gate: it is one of " + java.util.Arrays.toString(Gate.values()),
                assertThrows(IllegalArgumentException.class, () -> AuditOrder.from(json("{\"sprint\":\"s\",\"gate\":\"NOPE\"}"))).getMessage()),
            () -> assertEquals("audit gate CHECKPOINT needs its checkpoint: name it, for example {\"checkpoint\":\"C1\"}",
                assertThrows(IllegalArgumentException.class, () -> AuditOrder.from(json("{\"sprint\":\"s\",\"gate\":\"CHECKPOINT\"}"))).getMessage()),
            () -> assertEquals(AuditStep.phaseWithOtherGateRefusal("audit", "B", Gate.RAW_SPEC),
                assertThrows(IllegalArgumentException.class, () -> AuditOrder.from(json("{\"sprint\":\"s\",\"gate\":\"RAW_SPEC\",\"phase\":\"B\"}"))).getMessage()));
    }

    @Test
    @DisplayName("F2 T4: the lock of a sprint with no audit holds the step, the state not audited, the sprint and no stage; its sentence and hire call follow")
    void theLockOfASprintWithNoAudit() {
        PlanLedger ledger = new PlanLedger();
        ProjectRecord record = new ProjectRecord(ledger, ledger.getPlanRecordFile(), Clock.fixed(Instant.parse("2026-12-13T10:00:00Z"), ZoneOffset.UTC));
        Sprint sprint = record.addSprint("s");

        Lock lock = sprint.lockOf(AuditStep.spec(), "").orElseThrow();

        assertAll(
            () -> assertEquals(new Lock("s", AuditStep.spec(), "not audited", ""), lock),
            () -> assertEquals("The spec of s waits for its audit: not audited. Type /override s spec to let it through.", lock.sentence()),
            () -> assertEquals(AuditStep.spec().asArgument("s"), lock.hireCall()),
            () -> assertEquals(lock.sentence(), sprint.lockOn(AuditStep.spec(), "").orElseThrow()));
    }
}
