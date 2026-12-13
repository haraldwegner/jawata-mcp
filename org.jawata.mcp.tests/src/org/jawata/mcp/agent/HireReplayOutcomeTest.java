package org.jawata.mcp.agent;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalInt;
import java.util.OptionalLong;

import org.jawata.mcp.engine.ToolCalls;
import org.jawata.mcp.execution.HireOutcome.Kind;
import org.jawata.mcp.knowledge.H2ExperienceStore;
import org.jawata.mcp.knowledge.TranscriptStore;
import org.jawata.mcp.models.CallerIdentity;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.mcp.protocol.JsonRpcMessage;
import org.jawata.mcp.tools.ExperienceTool;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * FX-E5 part b: a hire's stored card is shown to the host again when a session is loaded, and what the host is told of it comes from the
 * card's outcome. A card stored as still running, compacting or stalled was cut off with its session: it replays with the outcome CUT_OFF, its
 * state failed as before, the outcome's words in its title and the status {@code completed}. A stored card that carries an outcome takes the
 * wire status of that outcome's kind; one that carries none keeps the old rule (failed when its state is failed, else completed).
 */
class HireReplayOutcomeTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private H2ExperienceStore store;

    @BeforeEach
    void openTheLane() {
        store = H2ExperienceStore.openMemory();
    }

    @AfterEach
    void closeTheLane() {
        store.close();
    }

    /** The engine's tool surface as the agent sees it: only {@code experience}, backed by the real transcript lane. */
    private ToolCalls tools() {
        ExperienceTool experience = new ExperienceTool(() -> null, store);
        experience.setTranscriptStore(new TranscriptStore(store));
        return new ToolCalls() {
            @Override public ToolResponse callTool(String name, JsonNode arguments, CallerIdentity caller) {
                return "experience".equals(name) ? experience.execute(arguments) : ToolResponse.error("NO_SUCH_TOOL", name, "none");
            }
            @Override public List<Map<String, Object>> getToolDefinitions() {
                return List.of();
            }
        };
    }

    /** The card of a hire of the developer seat as an older or a newer engine stored it. */
    private static HireEntry storedCard(String planId, String state, Optional<Kind> outcome) {
        return new HireEntry(planId, "developer", Optional.empty(), Optional.empty(), state, 5L, 0L, OptionalDouble.empty(), "stored " + planId,
            Optional.empty(), Optional.empty(), Optional.empty(), 0, 0, OptionalLong.empty(), Optional.empty(), Optional.empty(), Optional.empty(),
            OptionalInt.empty(), Optional.empty(), Optional.empty(), Optional.empty(), "", Optional.empty(), Optional.empty(), outcome);
    }

    /**
     * Stores one turn of a chat holding these cards, then loads that chat from a later connection, and gives what the host was told of each card:
     * the last update of its tool call, keyed by plan id.
     */
    private Map<String, JsonNode> replayed(List<HireEntry> cards) {
        AgentRecorder recorder = new AgentRecorder(tools(), AgentRecorder.Depth.ALL);
        List<JsonNode> firstSaid = new ArrayList<>();
        AcpServer first = new AcpServer((prompt, chunks) -> chunks.accept("ok"), List::of, message -> firstSaid.add(JSON.valueToTree(message)),
            TurnBoundary.open(), recorder, null);
        first.receive(JsonRpcMessage.request(1, "session/new", JSON.createObjectNode().put("cwd", "/w")));
        String session = firstSaid.stream().filter(m -> m.path("result").has("sessionId")).findFirst().orElseThrow().path("result").path("sessionId").asText();
        recorder.record(AgentRecorder.Level.PRINCIPAL, first.sessionById(session), "turn_replay", "go", "ok", cards.stream().map(HireEntry::cardLine).toList());

        List<JsonNode> said = new ArrayList<>();
        AcpServer later = new AcpServer((prompt, chunks) -> chunks.accept("ok"), List::of, message -> said.add(JSON.valueToTree(message)),
            TurnBoundary.open(), new AgentRecorder(tools(), AgentRecorder.Depth.ALL), null);
        later.receive(JsonRpcMessage.request(2, "session/load", JSON.createObjectNode().put("sessionId", session).put("cwd", "/w")));
        Map<String, JsonNode> told = new java.util.LinkedHashMap<>();
        for (JsonNode message : said) {
            JsonNode update = message.path("params").path("update");
            if (update.path("_meta").has("jawata/hire")) {
                told.put(update.path("toolCallId").asText(), update);
            }
        }
        first.closed();
        later.closed();
        return told;
    }

    @Test
    @DisplayName("FX-E5 (b6): a stored card still running, compacting or stalled replays with the outcome CUT_OFF, its words in the title, state failed, and status completed")
    void aCardCutOffWithItsSessionReplaysAsCutOff() {
        Map<String, JsonNode> told = replayed(List.of(storedCard("cut-running", HireEntry.RUNNING, Optional.empty()),
            storedCard("cut-compacting", HireEntry.COMPACTING, Optional.empty()), storedCard("cut-stalled", HireEntry.STALLED, Optional.empty())));

        List<org.junit.jupiter.api.function.Executable> checks = new ArrayList<>();
        for (String plan : List.of("cut-running", "cut-compacting", "cut-stalled")) {
            JsonNode update = told.get(plan);
            checks.add(() -> assertTrue(update != null, plan + " was not replayed: " + told.keySet()));
            if (update != null) {
                JsonNode card = update.path("_meta").path("jawata/hire");
                checks.add(() -> assertEquals("CUT_OFF", card.path("outcome").path("kind").asText(), plan + ": " + card));
                checks.add(() -> assertEquals(Kind.CUT_OFF.words(), card.path("outcome").path("words").asText(), plan));
                checks.add(() -> assertEquals(Kind.CUT_OFF.counted(), card.path("outcome").path("counted").asText(), plan));
                checks.add(() -> assertEquals("failed", card.path("state").asText(), plan + ": the state word stays failed"));
                checks.add(() -> assertTrue(update.path("title").asText().endsWith("— ended with its session, not known"), update.path("title").asText()));
                checks.add(() -> assertEquals("completed", update.path("status").asText(), plan + ": " + update));
            }
        }
        assertAll(checks);
    }

    @Test
    @DisplayName("FX-E5 (b7): a stored card with an outcome replays with that outcome's wire status and words: a hire that left nothing failed, one that left work completed with no failed in its title")
    void aStoredOutcomeGivesTheStatusAndTheTitleWords() {
        Map<String, JsonNode> told = replayed(List.of(storedCard("kept-nothing", HireEntry.FAILED, Optional.of(Kind.NOTHING_DONE)),
            storedCard("kept-work", HireEntry.FAILED, Optional.of(Kind.NOT_PROVEN)), storedCard("kept-limit", HireEntry.FAILED, Optional.of(Kind.LIMIT_NOTHING)),
            storedCard("kept-done", HireEntry.DONE, Optional.of(Kind.DONE))));

        assertAll(
            () -> assertEquals("failed", told.get("kept-nothing").path("status").asText(), told.get("kept-nothing").toString()),
            () -> assertTrue(told.get("kept-nothing").path("title").asText().endsWith("— nothing done"), told.get("kept-nothing").path("title").asText()),
            () -> assertEquals("completed", told.get("kept-work").path("status").asText(), told.get("kept-work").toString()),
            () -> assertTrue(told.get("kept-work").path("title").asText().endsWith("— not proven, work kept"), told.get("kept-work").path("title").asText()),
            () -> assertFalse(told.get("kept-work").path("title").asText().contains("failed"), told.get("kept-work").path("title").asText()),
            () -> assertEquals("failed", told.get("kept-work").path("_meta").path("jawata/hire").path("state").asText(), "the state word stays as stored"),
            () -> assertEquals("failed", told.get("kept-limit").path("status").asText(), told.get("kept-limit").toString()),
            () -> assertEquals("completed", told.get("kept-done").path("status").asText(), told.get("kept-done").toString()));
    }

    @Test
    @DisplayName("FX-E5 (b8): an old stored card with no outcome replays as before: failed state is failed on the wire and in its title, done state is completed")
    void anOldCardWithNoOutcomeReplaysAsBefore() {
        Map<String, JsonNode> told = replayed(List.of(storedCard("old-failed", HireEntry.FAILED, Optional.empty()),
            storedCard("old-done", HireEntry.DONE, Optional.empty())));

        assertAll(
            () -> assertEquals("failed", told.get("old-failed").path("status").asText(), told.get("old-failed").toString()),
            () -> assertTrue(told.get("old-failed").path("title").asText().endsWith("— failed"), told.get("old-failed").path("title").asText()),
            () -> assertFalse(told.get("old-failed").path("_meta").path("jawata/hire").has("outcome"), "an old card was given an outcome: " + told.get("old-failed")),
            () -> assertEquals("completed", told.get("old-done").path("status").asText(), told.get("old-done").toString()),
            () -> assertTrue(told.get("old-done").path("title").asText().endsWith("— done"), told.get("old-done").path("title").asText()),
            () -> assertFalse(told.get("old-done").path("_meta").path("jawata/hire").has("outcome")));
    }
}
