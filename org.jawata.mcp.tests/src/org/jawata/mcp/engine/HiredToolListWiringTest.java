package org.jawata.mcp.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.jawata.mcp.ResidentDegradationTestHooks;
import org.jawata.mcp.contract.FakeHost;
import org.jawata.mcp.learn.GatedStep;
import org.jawata.mcp.learn.PlanLedger;
import org.jawata.mcp.models.CallerIdentity;
import org.jawata.mcp.step.PlanId;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 28h-bugfixes 2b_r B1 (audit F1 of checkpoint C2b): the engine, as it is assembled, hands its tool-list checks to the protocol handler, so a
 * hired session is sent only its role's tools and the gate of its step.
 *
 * <p>{@code AHiredSessionsToolListHoldsOnlyItsRolesToolsTest} builds its own handler and its own checks; with the line that hands the engine's
 * checks to its handler deleted from {@code JawataEngine#assemble}, all four of its tests stay green. This test goes through the engine as it
 * is assembled: the plan is opened in the engine's own ledger, and {@code tools/list} goes through the engine's own handler.</p>
 */
class HiredToolListWiringTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @TempDir
    Path scratch;

    private JawataEngine engine;

    @AfterEach
    void stopTheEngine() {
        if (engine != null) {
            engine.stop();
        }
        EngineEnvironment.hostedBy(null, null);
        EngineState.current().reset();
        ResidentDegradationTestHooks.clear();
        org.jawata.mcp.knowledge.EmbeddingServiceTestHooks.forgetTheSharedService();
    }

    /** The tool names the engine's own handler answers {@code tools/list} with for this caller. */
    private Set<String> listedFor(String callerId) throws Exception {
        JsonNode answer = JSON.readTree(engine.getProtocolHandler().processMessage(
            "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/list\",\"params\":{}}", CallerIdentity.supplied(callerId)));
        Set<String> names = new LinkedHashSet<>();
        answer.get("result").get("tools").forEach(tool -> names.add(tool.get("name").asText()));
        return names;
    }

    @Test
    @DisplayName("through the assembled engine: a hired session is sent its role's tools and its step's gate only, and a caller with no plan is sent the full list")
    void theAssembledEngineNarrowsAHiredSessionsToolList() throws Exception {
        FakeHost fake = new FakeHost(scratch.resolve("engine"), Map.of(
            SettingKeys.EXPERIENCE_STORE.name(), "memory",
            SettingKeys.EMBED_DISABLED.name(), "true"));
        engine = JawataEngine.assemble(fake);
        // The engine's own ledger, which its checks read; it has no getter.
        Field held = JawataEngine.class.getDeclaredField("planLedger");
        held.setAccessible(true);
        PlanLedger plans = (PlanLedger) held.get(engine);
        PlanId plan = plans.open(List.of(new GatedStep(0, "compile_workspace", JSON.createObjectNode())));
        // Two tools the engine publishes by itself; the language's tools (search_symbols, inspect) arrive only with a language binding.
        plans.allowTools(plan, List.of("files", "lookup"));

        Set<String> person = listedFor("a-persons-client");
        Set<String> hired = listedFor(plan.value());

        assertTrue(person.size() > 10 && person.containsAll(Set.of("hire", "run_tests", "shell", "files", "lookup", "compile_workspace")),
            "CONTROL: a caller with no plan was not sent the full published list: " + person);
        assertEquals(Set.of("files", "lookup", "compile_workspace"), hired,
            "THE CLAIM: a hired session was sent more than its role's tools and its gate, so the engine does not hand its checks to its handler (sent "
                + hired.size() + "): " + hired);
    }
}
