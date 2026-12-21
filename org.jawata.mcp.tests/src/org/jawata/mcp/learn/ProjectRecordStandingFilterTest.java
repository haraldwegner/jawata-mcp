package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;

import org.jawata.mcp.agent.Channel;
import org.jawata.mcp.learn.ProjectRecord.Attachment;
import org.jawata.mcp.learn.ProjectRecord.Documents;
import org.jawata.mcp.learn.ProjectRecord.Sprint;
import org.jawata.mcp.learn.ReleaseOrder.How;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 28i R1.1 R-E6 (D7): the run and the release barrier look only at the sprints that are OPEN or IMPORTED, as the stages a release order ships do. An
 * unreleased stage with release advice in a CLOSED or a FOUND sprint is neither where the run stops nor where a release order is bound.
 */
class ProjectRecordStandingFilterTest {

    private static final Instant AT = Instant.parse("2026-12-19T09:00:00Z");

    private final Clock clock = Clock.fixed(AT, ZoneOffset.UTC);

    private final ProjectRecord record = ProjectRecord.inMemory();

    /** A sprint with one stage R that gets a release and has no order, entered in the standing given. */
    private Sprint withAReleaseStage(String name, Sprint.Standing standing) {
        Sprint sprint = record.addSprint(name);
        sprint.addStage("R", "", "R", "from the plan", "", true, "the person sees the page");
        sprint.restoreStanding(standing, Documents.none(), "");
        return sprint;
    }

    /** Sprint 28j, open: stage T is marked and has work (no plan), and stage U after it gets a release and has no order. */
    private void theOpenSprint() {
        Sprint sprint = record.addSprint("28j");
        sprint.addStage("T", "", "T", "from the plan", "", false, "");
        sprint.addStage("U", "T", "U", "from the plan", "", true, "the person sees the page");
        sprint.mark(Channel.HOST, "T");
    }

    /** The record of the audit: a CLOSED and a FOUND sprint first, each with an unreleased release stage, then the OPEN one. */
    private void closedFoundThenOpen() {
        withAReleaseStage("28c", Sprint.Standing.CLOSED);
        withAReleaseStage("28f", Sprint.Standing.FOUND);
        theOpenSprint();
    }

    @Test
    @DisplayName("the barrier is the open sprint's release stage, not that of a closed or a found sprint before it")
    void theBarrierIsTheOpenSprintsStage() {
        closedFoundThenOpen();

        assertEquals(Optional.of(new Attachment("28j", "U")), record.barrierStage());
    }

    @Test
    @DisplayName("the run's reason names the open sprint and neither the closed nor the found one")
    void theRunReachesTheOpenSprint() {
        closedFoundThenOpen();

        String reason = record.whyTheRunStops(new Run(clock)).orElseThrow();

        assertTrue(reason.contains("28j"), reason);
        assertFalse(reason.contains("28c") || reason.contains("28f"), reason);
    }

    @Test
    @DisplayName("his release order is bound to the open sprint's release stage")
    void theOrderIsBoundToTheOpenSprintsStage() {
        closedFoundThenOpen();

        assertTrue(record.openReleaseOrder(Channel.HOST, "", How.TYPED_WORD, AT).applied());

        ReleaseOrder order = record.releaseOrders().get(record.releaseOrders().size() - 1);
        assertEquals("28j U", order.sprint() + " " + order.stage());
    }

    @Test
    @DisplayName("control: an imported sprint's unreleased release stage is still a barrier, and the open sprint alone has the barrier of the case above")
    void anImportedSprintStillCounts() {
        withAReleaseStage("28i", Sprint.Standing.IMPORTED);
        assertEquals(Optional.of(new Attachment("28i", "R")), record.barrierStage());

        ProjectRecord openOnly = ProjectRecord.inMemory();
        Sprint sprint = openOnly.addSprint("28j");
        sprint.addStage("T", "", "T", "from the plan", "", false, "");
        sprint.addStage("U", "T", "U", "from the plan", "", true, "the person sees the page");
        sprint.mark(Channel.HOST, "T");
        assertEquals(Optional.of(new Attachment("28j", "U")), openOnly.barrierStage());
    }
}
