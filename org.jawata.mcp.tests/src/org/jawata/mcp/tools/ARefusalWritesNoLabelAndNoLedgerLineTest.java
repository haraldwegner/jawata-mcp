package org.jawata.mcp.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.Map;

import org.jawata.mcp.knowledge.H2ExperienceStore;
import org.jawata.mcp.knowledge.LearnerEventStore;
import org.jawata.mcp.learn.EventTap;
import org.jawata.mcp.learn.LearnerEvent;
import org.jawata.mcp.learn.SessionLedger;
import org.jawata.mcp.models.CallerIdentity;
import org.jawata.mcp.models.ToolResponse;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Sprint 28i, R1.1 stage 5 repair, step M3 (architect's caution): a refusal the registry answers before the call runs is no outcome of a tool.
 * It writes no learner label (KIND_TOOL_ERROR) and no line into the session ledger that acceptance reads, though it reaches the field pile.
 * The control is a call that runs and fails: it does write both, so the absence above is not a store that records nothing.
 */
class ARefusalWritesNoLabelAndNoLedgerLineTest {

    private H2ExperienceStore store;
    private LearnerEventStore labels;
    private SessionLedger ledger;
    private EventTap tap;

    @BeforeEach
    void aTapOverARealLabelStore() {
        store = H2ExperienceStore.openMemory();
        labels = new LearnerEventStore(store);
        ledger = new SessionLedger();
        tap = new EventTap(ledger, labels);
    }

    @AfterEach
    void closeTheStore() {
        store.close();
    }

    private long labelsOfErrors() {
        return labels.countByKind().getOrDefault(LearnerEvent.KIND_TOOL_ERROR, 0L);
    }

    @ParameterizedTest
    @EnumSource(RefusedCall.class)
    void aRefusalWritesNoLearnerLabel(RefusedCall refusal, @TempDir Path dir) throws Exception {
        RefusedCall.Provoked provoked = refusal.provoke(dir, tap);

        assertEquals(provoked.code(), provoked.response().getError().getCode(), "the call was refused with the expected code");
        assertEquals(0L, labelsOfErrors(), "a refusal is no tool error: " + labels.countByKind());
    }

    @ParameterizedTest
    @EnumSource(RefusedCall.class)
    void aRefusalWritesNoLineIntoTheSessionLedger(RefusedCall refusal, @TempDir Path dir) throws Exception {
        RefusedCall.Provoked provoked = refusal.provoke(dir, tap);

        assertEquals(provoked.code(), provoked.response().getError().getCode(), "the call was refused with the expected code");
        assertFalse(ledger.calls(provoked.caller()).stream().anyMatch(call -> call.tool().equals(provoked.tool()) && !call.ok()),
            "the ledger acceptance reads holds a failed call of the refused tool: " + ledger.calls(provoked.caller()));
    }

    @Test
    void theControlACallThatRunsAndFailsWritesALabelAndALedgerLine() throws Exception {
        ToolRegistry registry = new ToolRegistry();
        registry.setEventTap(tap);
        registry.register(new Tool() {
            @Override public String getName() {
                return "failing_tool";
            }
            @Override public String getDescription() {
                return "a tool that runs and fails";
            }
            @Override public Map<String, Object> getInputSchema() {
                return Map.of();
            }
            @Override public ToolResponse execute(JsonNode arguments) {
                return ToolResponse.error("INTERNAL_ERROR", "it ran and failed", "none");
            }
        });
        CallerIdentity caller = CallerIdentity.supplied(RefusedCall.SESSION);

        registry.callTool("failing_tool", new ObjectMapper().createObjectNode(), caller);

        assertEquals(1L, labelsOfErrors(), "a failed call that ran is labelled: " + labels.countByKind());
        assertTrue(ledger.calls(caller).stream().anyMatch(call -> call.tool().equals("failing_tool") && !call.ok()), "and it is in the ledger");
    }
}
