package org.jawata.mcp.tools;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import org.jawata.mcp.execution.ToolGateRunner;
import org.jawata.mcp.learn.GatedStep;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.mcp.step.GateOutcome;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 28hb-292, step E4: a hire is gated by calling tools, and a gate call that runs under the engine's own in-process identity has no chat
 * lineage, so it would still be answered with this engine's projects for a window whose Java is elsewhere. The gate call carries the
 * hire's caller identity, so the lineage reaches the chat. No agent is started: the registry holds a counting stand-in for
 * {@code compile_workspace} that is marked as Java, and the lineage is the one a hire registry would answer.
 */
class AHireGatedOnJavaOnAWindowWithoutJavaTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private final AtomicInteger compiled = new AtomicInteger();

    private ToolRegistry registryWithADeclaredChat(boolean held) {
        ToolRegistry registry = new ToolRegistry();
        registry.register(new Tool() {
            @Override public String getName() {
                return "compile_workspace";
            }
            @Override public String getDescription() {
                return "a counting stand-in for the compile gate, marked as Java";
            }
            @Override public Map<String, Object> getInputSchema() {
                return Map.of();
            }
            @Override public boolean answersAboutJava() {
                return true;
            }
            @Override public ToolResponse execute(JsonNode arguments) {
                compiled.incrementAndGet();
                return ToolResponse.success(Map.of("errorCount", 0));
            }
        });
        registry.sessionFolders().useLineage(caller -> caller.startsWith("hire-") ? "chat-1" : caller);
        registry.sessionFolders().declare("chat-1", List.of(Path.of("/tmp")), held, java.util.Optional.of("other-ws"), "", "");
        return registry;
    }

    private static GatedStep compileStep() {
        return new GatedStep(0, "compile_workspace", JSON.createObjectNode());
    }

    @Test
    @DisplayName("E4: a hire under a chat whose Java is held by another workspace has its compile gate reported as not answered, with the sentence, and the gate's tool never runs")
    void theGateOfAHireOfAChatWhoseJavaIsElsewhereDoesNotAnswer() {
        ToolRegistry registry = registryWithADeclaredChat(false);

        GateOutcome outcome = new ToolGateRunner(registry, java.util.Set::of, () -> "hire-7").run(compileStep());

        assertAll(
            () -> assertFalse(outcome.succeeded(), "the gate answered from this engine's projects for a window whose Java is elsewhere"),
            () -> assertTrue(String.valueOf(outcome.notAnsweredBecause()).contains("This window's Java is held by workspace other-ws."),
                String.valueOf(outcome.notAnsweredBecause())),
            () -> assertEquals(0, compiled.get(), "the compile tool must not have run"));
    }

    @Test
    @DisplayName("E4 parity: the gate of a hire under a chat this engine holds, and a gate run for no hire, are answered as before")
    void theGateOfAHireOfAHeldChatAndOfNoHireAnswersAsBefore() {
        GateOutcome held = new ToolGateRunner(registryWithADeclaredChat(true), java.util.Set::of, () -> "hire-7").run(compileStep());
        GateOutcome noHire = new ToolGateRunner(registryWithADeclaredChat(false), java.util.Set::of).run(compileStep());

        assertAll(
            () -> assertTrue(held.succeeded(), String.valueOf(held.notAnsweredBecause())),
            () -> assertTrue(noHire.succeeded(), "a gate run for no hire was refused: " + noHire.notAnsweredBecause()),
            () -> assertEquals(2, compiled.get()));
    }
}
