package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.jawata.mcp.knowledge.H2ExperienceStore;
import org.jawata.mcp.knowledge.LearnerEventStore;
import org.jawata.mcp.models.CallerIdentity;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.mcp.step.PlanId;
import org.jawata.mcp.tools.LookupTool;
import org.jawata.mcp.tools.ToolRegistry;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Sprint 28h 2b_1 item 4 (c): a lead that reads a seat's tool shapes through lookup(kind=seat_tools) is not thereby allowed to call those
 * tools. The read changes no plan, and the engine still refuses, at its one choke, a hired session's call to a tool its seat does not list.
 *
 * <p>Each refusal comes with the control that is let through: a check that refused everything, or nothing, would pass one half.</p>
 */
class ASeatToolsReadByALeadAreNotCalledByItTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @Test
    @DisplayName("28h 2b_1 item 4 (c): after lookup seat_tools has shown a tool the chief-engineer does not hold, a call to that tool by a chief-engineer session is still refused; a tool it holds is let through")
    void aShapeReadDoesNotOpenACallToTheSeat(@TempDir Path seats) throws Exception {
        Files.writeString(seats.resolve("test-manager.md"), "---\nname: test-manager\ntools: [compile_workspace, get_diagnostics, search_symbols, find_references, find_duplicate_code, find_tests, lookup]\n---\nbody\n");
        ToolRegistry registry = new ToolRegistry();
        registry.register(new LookupTool());
        ToolResponse shape = new LookupTool(org.jawata.mcp.execution.SeatToolShapes.forEngine(() -> registry, () -> key -> org.jawata.mcp.execution.ScheduledHires.SEATS_SETTING.equals(key) ? java.util.Optional.of(seats.toString()) : java.util.Optional.empty()))
                .execute(JSON.createObjectNode().put("kind", "seat_tools").put("seat", "test-manager"));
        assertTrue(shape.isSuccess(), () -> String.valueOf(shape.getError()));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> tools = (List<Map<String, Object>>) ((Map<String, Object>) shape.getData()).get("tools");
        assertTrue(tools.stream().anyMatch(row -> "find_duplicate_code".equals(row.get("name"))), "the shape read does not show find_duplicate_code");

        H2ExperienceStore store = H2ExperienceStore.openMemory();
        try {
            PlanLedger plans = new PlanLedger();
            ServerChecks checks = new ServerChecks(new LearnerEventStore(store), (summary, details) -> { },
                    org.jawata.mcp.fixtures.ShippedGates.registry(), plans);
            PlanId plan = plans.open(List.of(new GatedStep(0, "compile_workspace", JSON.createObjectNode())));
            plans.allowTools(plan, List.of("files", "lookup", "find_tests", "search_symbols", "find_references", "get_call_hierarchy", "inspect",
                    "analyze", "find_quality_issue", "compile_workspace", "get_diagnostics", "experience", "find_string_literals",
                    "find_pattern_usages", "find_field_writes", "validate_syntax", "project", "hire", "hire_wait", "git", "publish"));

            ToolResponse refused = checks.acceptance(CallerIdentity.supplied(plan.value()), "find_duplicate_code", JSON.createObjectNode(), new SessionLedger());
            ToolResponse control = checks.acceptance(CallerIdentity.supplied(plan.value()), "files", JSON.createObjectNode(), new SessionLedger());

            assertAll(
                () -> assertNotNull(refused, "a tool the seat does not hold was let through after the shape was read"),
                () -> assertEquals("TOOL_NOT_ALLOWED", refused.getError().getCode()),
                () -> assertNull(control, "control: a tool the chief-engineer holds was refused"));
        } finally {
            store.close();
        }
    }
}
