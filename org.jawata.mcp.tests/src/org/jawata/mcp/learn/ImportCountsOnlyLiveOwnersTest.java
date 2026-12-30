package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;

import org.jawata.mcp.agent.Channel;
import org.jawata.mcp.learn.ProjectRecord.Answer;
import org.jawata.mcp.step.PlanId;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 28i R1.3 round 3, R2-1: the Import counts a ledger plan only when a live hire holds it. The plan of an owner that no running hire holds is a
 * leftover and does not stop the Import; an open order still does.
 */
class ImportCountsOnlyLiveOwnersTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Instant AT = Instant.parse("2026-12-29T12:00:00Z");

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

    @TempDir
    Path folder;

    private ProjectRecord record;

    @BeforeEach
    void aRecordKeptInAFile() {
        record = ProjectRecord.keptInFile(folder.resolve("project-control.json"), null, new FixedClock());
    }

    private PlanId anOpenPlanOf(String owner) {
        PlanId plan = record.ledger().open(List.of(new GatedStep(0, "compile_workspace", JSON.createObjectNode())));
        record.ledger().ownedBy(plan, owner);
        return plan;
    }

    private void manyLeftoverPlans(int count) {
        for (int n = 0; n < count; n++) {
            anOpenPlanOf("plan-dead-" + n);
        }
    }

    @Test
    @DisplayName("(1) 300 unclosed plans whose owners no hire holds do not stop the Import: it is applied and its order is entered")
    void leftoverPlansDoNotStopTheImport() {
        manyLeftoverPlans(300);
        record.ownersLiveBy(owner -> !owner.startsWith("plan-dead-"));

        Answer answer = record.giveOrder(Channel.HOST, "IMPORT", "/plans");

        assertAll(
            () -> assertTrue(answer.applied(), "the Import was refused over leftover plans: " + shortened(answer.reason())),
            () -> assertEquals(1, record.orders().size(), "the Import order was not entered: " + record.orders()));
    }

    @Test
    @DisplayName("(2) one more plan held by a live owner refuses the Import: the reason names that plan and its owner and no dead owner")
    void aLiveHiresPlanStillRefusesTheImport() {
        manyLeftoverPlans(300);
        PlanId live = anOpenPlanOf("plan-live-1");
        record.ownersLiveBy(owner -> !owner.startsWith("plan-dead-"));

        Answer answer = record.giveOrder(Channel.HOST, "IMPORT", "/plans");

        assertAll(
            () -> assertFalse(answer.applied(), "the Import was given while a live hire's plan is open"),
            () -> assertTrue(answer.reason().contains(live.value()), "the reason does not name the plan: " + shortened(answer.reason())),
            () -> assertTrue(answer.reason().contains("plan-live-1"), "the reason does not name the owner: " + shortened(answer.reason())),
            () -> assertFalse(answer.reason().contains("plan-dead-"), "the reason names a dead owner: " + shortened(answer.reason())),
            () -> assertEquals(List.of(), record.orders(), "an order was entered"));
    }

    @Test
    @DisplayName("(3) with the predicate left at its default a plan owned by pm-1 still refuses the Import")
    void theDefaultCountsEveryOwner() {
        PlanId open = anOpenPlanOf("pm-1");

        Answer answer = record.giveOrder(Channel.HOST, "IMPORT", "/plans");

        assertAll(
            () -> assertFalse(answer.applied(), "the Import was given while a plan of pm-1 is open"),
            () -> assertTrue(answer.reason().contains(open.value()), "the reason does not name the plan: " + shortened(answer.reason())),
            () -> assertTrue(answer.reason().contains("pm-1"), "the reason does not name the owner: " + shortened(answer.reason())));
    }

    @Test
    @DisplayName("(4) an order in work still refuses the Import even when every plan owner is dead")
    void anOpenOrderStillRefusesTheImport() {
        manyLeftoverPlans(3);
        record.ownersLiveBy(owner -> !owner.startsWith("plan-dead-"));
        assertTrue(record.giveOrder(Channel.HOST, "REFRESH", "").applied(), "CONTROL: the other order was given");
        String other = record.orders().get(0).id();
        assertTrue(record.handOnTheNextOrder().isPresent(), "CONTROL: the other order was handed on, so it is in work");

        Answer answer = record.giveOrder(Channel.HOST, "IMPORT", "/plans");

        assertAll(
            () -> assertFalse(answer.applied(), "the Import was given while another order is open"),
            () -> assertTrue(answer.reason().contains(other) && answer.reason().contains("REFRESH"), "the reason does not name the order: " + shortened(answer.reason())),
            () -> assertEquals(1, record.orders().size(), "an Import order was entered: " + record.orders()));
    }

    private static String shortened(String reason) {
        return reason.length() <= 300 ? reason : reason.substring(0, 300) + "... (" + reason.length() + " characters)";
    }
}
