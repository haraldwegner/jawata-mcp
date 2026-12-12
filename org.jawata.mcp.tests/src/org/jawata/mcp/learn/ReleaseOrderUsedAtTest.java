package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import org.jawata.mcp.agent.Channel;
import org.jawata.mcp.learn.ReleaseOrder.How;
import org.jawata.mcp.learn.ReleaseOrder.State;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 28i R1.1 E8: a release order knows when it was used, and says from that whether a run started after it may go on. */
class ReleaseOrderUsedAtTest {

    private static final Instant GIVEN = Instant.parse("2026-12-12T08:00:00Z");

    private static final Instant USED = Instant.parse("2026-12-12T09:00:00Z");

    private static ReleaseOrder order(State state, Instant usedAt) {
        return new ReleaseOrder("s1", "st1", "4.6.40", GIVEN, How.TYPED_WORD, state, "", List.of(), Map.of(), usedAt);
    }

    @Test
    @DisplayName("an open order never lets a run past")
    void anOpenOrderNeverLetsARunPast() {
        assertFalse(order(State.OPEN, null).letsTheRunPast(USED.plusSeconds(60)));
        assertFalse(order(State.OPEN, USED).letsTheRunPast(USED.plusSeconds(60)));
    }

    @Test
    @DisplayName("an ended order never lets a run past")
    void anEndedOrderNeverLetsARunPast() {
        assertFalse(order(State.ENDED, null).letsTheRunPast(USED.plusSeconds(60)));
        assertFalse(order(State.ENDED, USED).letsTheRunPast(USED.plusSeconds(60)));
    }

    @Test
    @DisplayName("a used order whose usedAt is before the run's start lets it past")
    void aUsedOrderBeforeTheStartLetsTheRunPast() {
        assertTrue(order(State.USED, USED).letsTheRunPast(USED.plusSeconds(1)));
    }

    @Test
    @DisplayName("a used order whose usedAt equals the run's start does not let it past")
    void aUsedOrderAtTheStartDoesNotLetTheRunPast() {
        assertFalse(order(State.USED, USED).letsTheRunPast(USED));
    }

    @Test
    @DisplayName("a used order whose usedAt follows the run's start does not let it past")
    void aUsedOrderAfterTheStartDoesNotLetTheRunPast() {
        assertFalse(order(State.USED, USED).letsTheRunPast(USED.minusSeconds(1)));
    }

    @Test
    @DisplayName("a used order with no usedAt lets the run past")
    void aUsedOrderWithNoUsedAtLetsTheRunPast() {
        assertTrue(order(State.USED, null).letsTheRunPast(USED));
    }

    @Test
    @DisplayName("noting a gate green keeps the instant the order was used")
    void notingAGateGreenKeepsUsedAt() {
        ReleaseOrder kept = order(State.USED, USED).withGreen("/repo", "abc123");

        assertEquals(USED, kept.usedAt());
    }

    @Test
    @DisplayName("using the order through the record stamps usedAt from the record's own clock")
    void usingTheOrderStampsUsedAtFromTheRecordsClock() {
        PlanLedger ledger = new PlanLedger();
        ProjectRecord record = new ProjectRecord(ledger, ledger.getPlanRecordFile(), Clock.fixed(USED, ZoneOffset.UTC));
        record.openReleaseOrder(Channel.HOST, "4.6.40", How.VIEW, GIVEN);
        assertNull(record.releaseOrder().orElseThrow().usedAt());

        assertTrue(record.useReleaseOrder());

        assertEquals(USED, record.releaseOrder().orElseThrow().usedAt());
    }

    @Test
    @DisplayName("ending the order through the record leaves usedAt null")
    void endingTheOrderLeavesUsedAtNull() {
        PlanLedger ledger = new PlanLedger();
        ProjectRecord record = new ProjectRecord(ledger, ledger.getPlanRecordFile(), Clock.fixed(USED, ZoneOffset.UTC));
        record.openReleaseOrder(Channel.HOST, "4.6.40", How.VIEW, GIVEN);

        assertTrue(record.endReleaseOrder("a gate was red"));

        assertEquals(State.ENDED, record.releaseOrder().orElseThrow().state());
        assertNull(record.releaseOrder().orElseThrow().usedAt());
    }
}
