package org.jawata.mcp.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalLong;
import java.util.concurrent.atomic.AtomicLong;

import org.jawata.mcp.execution.HireRegistry;
import org.jawata.mcp.tools.HireTool;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * Ledger row 28hb-157 (Q10): a hire the engine or the person stopped ended without its brain's final cost event, its answer was an error with no
 * {@code costUsd}, and its card showed no cost though the brain had reported one while the hire ran. The last figure the brain reported while it
 * ran is kept in the answer ({@code costUsd}, with {@code costUsdIsLastReported} true) and the card says it is the last figure; a hire that
 * never reported a cost has none, and a hire that ended cleanly shows its final cost as before. Nothing is invented and nothing is zero.
 */
class HireCostFigureTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private final AtomicLong now = new AtomicLong(1_000);
    private final HireWatch watch = new HireWatch(now::get);

    private static ObjectNode hireCall(String status, String id, String seat, String brief) {
        ObjectNode update = JSON.createObjectNode().put("sessionUpdate", "tool_call_update").put("toolCallId", id).put("status", status);
        update.put("title", "mcp__jawata-javata-dev__hire");
        update.putObject("rawInput").put("hirer", "main").put("seat", seat).put("brief", brief);
        return update;
    }

    private static ObjectNode answered(ObjectNode update, ObjectNode answer) {
        update.put("status", "completed");
        update.put("rawOutput", JSON.createObjectNode().set("data", answer).toString());
        return update;
    }

    /** The engine's own steps for a hire that is stopped: it ran, its brain reported {@code reported} (when present), and it was closed and kept as failed. */
    private static ObjectNode stoppedHire(String seat, String brief, String plan, OptionalDouble reported) {
        HireRegistry.Registration running = HireRegistry.shared().begin(seat, brief, "", "", Optional.empty());
        HireRegistry.shared().planOpened(plan);
        if (reported.isPresent()) {
            HireRegistry.shared().noteUsage(OptionalLong.of(1_000), reported);
        }
        running.close();
        HireRegistry.Ended ended = HireRegistry.shared().takeEnded().orElseThrow();
        ObjectNode failed = JSON.createObjectNode().put("cleanExit", false)
            .put("error", "the hire was stopped from the Agent Control panel while the brain was running");
        failed.put("plan", ended.planId()).put("name", ended.name());
        HireTool.keepLastReportedCost(failed, ended);
        return failed;
    }

    @Test
    @DisplayName("Q10: a stopped hire whose brain reported 0.42 while it ran has that figure in its answer and on its card, marked as the last figure")
    void aStoppedHireKeepsTheLastCostItsBrainReported() {
        String seat = "q10-stopped-seat";
        String brief = "q10 a hire the person stops";
        watch.observe(hireCall("pending", "s1", seat, brief));

        ObjectNode failed = stoppedHire(seat, brief, "q10-plan-stopped", OptionalDouble.of(0.42));
        HireEntry card = watch.observe(answered(hireCall("completed", "s1", seat, brief), failed)).orElseThrow();

        assertEquals(0.42, failed.path("costUsd").asDouble(), "the answer did not keep the last reported cost");
        assertTrue(failed.path("costUsdIsLastReported").asBoolean(false), "the answer did not say the figure is the last one the brain reported");
        assertEquals(HireEntry.FAILED, card.state());
        assertEquals(0.42, card.costUsd().getAsDouble(), "the card shows no cost, or a different one");
        assertEquals(0.42, card.toMeta().path("costUsd").asDouble(), "the cost was not on the wire");
        assertTrue(card.ended().orElse("").contains("last figure"), "the card does not say the cost is the last figure the brain reported: " + card.ended());
        assertTrue(card.ended().orElse("").contains("did not end cleanly; "), "the note replaced the reason the hire ended: " + card.ended());
    }

    @Test
    @DisplayName("K7: a stopped hire's kept answer carries the cost on whichever thread builds it, with no state held by the thread that closed the hire")
    void theCostReachesTheAnswerBuiltOnAnotherThread() throws Exception {
        String seat = "k7-other-thread-seat";
        String brief = "k7 a hire closed on one thread, its answer built on another";
        HireRegistry.Registration running = HireRegistry.shared().begin(seat, brief, "", "", Optional.empty());
        HireRegistry.shared().planOpened("k7-plan-other-thread");
        HireRegistry.shared().noteUsage(OptionalLong.of(1_000), OptionalDouble.of(0.42));
        running.close();
        HireRegistry.Ended ended = HireRegistry.shared().takeEnded().orElseThrow();
        ObjectNode failed = JSON.createObjectNode().put("cleanExit", false).put("error", "the hire was stopped");

        Thread other = new Thread(() -> HireTool.keepLastReportedCost(failed, ended));
        other.start();
        other.join();

        assertEquals(0.42, failed.path("costUsd").asDouble(-1), "the answer built on another thread did not keep the cost: " + failed);
        assertTrue(failed.path("costUsdIsLastReported").asBoolean(false), "the answer did not say the figure is the last one the brain reported: " + failed);
    }

    @Test
    @DisplayName("Q10: a stopped hire whose brain never reported a cost has no cost in its answer and none on its card, never 0")
    void aStoppedHireThatReportedNoCostHasNone() {
        String seat = "q10-silent-seat";
        String brief = "q10 a hire that reported no cost";
        watch.observe(hireCall("pending", "s2", seat, brief));

        ObjectNode failed = stoppedHire(seat, brief, "q10-plan-silent", OptionalDouble.empty());
        HireEntry card = watch.observe(answered(hireCall("completed", "s2", seat, brief), failed)).orElseThrow();

        assertFalse(failed.has("costUsd"), "a cost nobody reported was put in the answer: " + failed);
        assertFalse(failed.has("costUsdIsLastReported"));
        assertTrue(card.costUsd().isEmpty(), "a cost nobody reported was shown on the card");
        assertFalse(card.toMeta().has("costUsd"));
        assertFalse(card.ended().orElse("").contains("last figure"));
    }

    @Test
    @DisplayName("Q10: a hire that ended cleanly with its final cost 0.50 shows 0.50, not the 0.30 it had reported on the way, and is not marked as a last figure")
    void aCleanHireShowsItsFinalCost() {
        String seat = "q10-clean-seat";
        String brief = "q10 a hire that ends cleanly";
        watch.observe(hireCall("pending", "s3", seat, brief));

        HireRegistry.Registration running = HireRegistry.shared().begin(seat, brief, "", "", Optional.empty());
        HireRegistry.shared().planOpened("q10-plan-clean");
        HireRegistry.shared().noteUsage(OptionalLong.of(1_000), OptionalDouble.of(0.30));
        running.close();
        HireRegistry.shared().takeEnded();
        ObjectNode clean = JSON.createObjectNode().put("cleanExit", true).put("plan", "q10-plan-clean").put("costUsd", 0.5);
        HireEntry card = watch.observe(answered(hireCall("completed", "s3", seat, brief), clean)).orElseThrow();

        assertEquals(HireEntry.DONE, card.state());
        assertEquals(0.5, card.costUsd().getAsDouble());
        assertEquals(0.5, card.toMeta().path("costUsd").asDouble());
        assertTrue(card.ended().isEmpty(), "a clean hire's card was marked: " + card.ended());
    }
}
