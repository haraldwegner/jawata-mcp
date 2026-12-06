package org.jawata.mcp.agent;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.jawata.mcp.knowledge.H2ExperienceStore;
import org.jawata.mcp.knowledge.TranscriptStore;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.mcp.tools.ExperienceTool;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * 28h-bugfixes Phase 2a_2 P3, his "Yes, add it to P3": the read a summary needs is offered to agents: one conversation's last N turns, both sides,
 * by its session; an unknown session is refused by name; and the chat's history load through {@code full} is not changed.
 */
class ConversationTurnsReadTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private H2ExperienceStore store;
    private ExperienceTool experience;

    @BeforeEach
    void openTheLane() {
        store = H2ExperienceStore.openMemory();
        experience = new ExperienceTool(() -> null, store);
        experience.setTranscriptStore(new TranscriptStore(store));
    }

    @AfterEach
    void closeTheLane() {
        store.close();
    }

    private void said(String session, String key, String his, String agent) {
        ObjectNode args = JSON.createObjectNode().put("kind", "transcript_append").put("session", session).put("key", key).put("client", "jawata-agent")
            .put("capture", "turn").put("his", his).put("agent", agent);
        args.putArray("tools");
        assertTrue(experience.execute(args).isSuccess(), "a turn was not kept");
    }

    private JsonNode recall(ObjectNode args) {
        ToolResponse answer = experience.execute(args.put("kind", "recall").put("lane", "transcript"));
        return JSON.valueToTree(answer);
    }

    @Test
    @DisplayName("2a_2 P3 (c): turns=N with a session returns that conversation's last N turns, both sides, and none of another")
    void theLastTurnsOfOneConversation() {
        said("conv-a", "a1", "first question", "first answer");
        said("conv-a", "a2", "second question", "second answer");
        said("conv-a", "a3", "third question", "third answer");
        said("conv-b", "b1", "other question", "other answer");

        JsonNode read = recall(JSON.createObjectNode().put("session", "conv-a").put("turns", 2));
        String text = read.toString();
        assertAll(
            () -> assertTrue(text.contains("second question") && text.contains("third answer"), "THE CLAIM: the last two turns, both sides, were not returned: " + text),
            () -> assertTrue(!text.contains("first question"), "an older turn than asked for was returned: " + text),
            () -> assertTrue(!text.contains("other question"), "a turn of another conversation was returned: " + text));
    }

    @Test
    @DisplayName("2a_2 P3 (c): turns=N with an unknown session is refused by name, never answered with other turns")
    void anUnknownConversationIsRefusedByName() {
        said("conv-a", "a1", "first question", "first answer");

        String text = recall(JSON.createObjectNode().put("session", "conv-nobody").put("turns", 2)).toString();
        assertAll(
            () -> assertTrue(text.contains("conv-nobody"), "the refusal does not name the session: " + text),
            () -> assertTrue(!text.contains("first question"), "another conversation's turns were given for an unknown one: " + text));
    }

    @Test
    @DisplayName("2a_2 P3 (d), CONTROL: full with a session answers as before, every turn of it, since the chat's history load reads through it")
    void fullWithASessionIsUnchanged() {
        said("conv-a", "a1", "first question", "first answer");
        said("conv-a", "a2", "second question", "second answer");

        JsonNode full = recall(JSON.createObjectNode().put("session", "conv-a").put("full", true));
        assertEquals(2, full.path("data").path("turns").size(), "full did not answer every turn of the session: " + full);
        assertEquals(List.of(true, true), List.of(full.path("data").path("turns").get(0).toString().contains("first question"),
            full.path("data").path("turns").get(1).toString().contains("second question")), "full did not answer the turns in their order: " + full);
    }

    @Test
    @DisplayName("2a_2 P3 (d), CONTROL: the chat's history load (AgentRecorder#turns) reads the whole conversation unchanged with a session")
    void theChatsHistoryLoadReadsWholeConversationUnchangedWithASession() {
        said("conv-a", "a1", "first question", "first answer");
        said("conv-a", "a2", "second question", "second answer");

        org.jawata.mcp.engine.ToolCalls over = new org.jawata.mcp.engine.ToolCalls() {
            @Override
            public ToolResponse callTool(String name, JsonNode arguments, org.jawata.mcp.models.CallerIdentity caller) {
                return "experience".equals(name) ? experience.execute((ObjectNode) arguments) : null;
            }

            @Override
            public List<java.util.Map<String, Object>> getToolDefinitions() {
                return List.of();
            }
        };
        AgentRecorder recorder = new AgentRecorder(over, AgentRecorder.Depth.OFF);

        List<AgentRecorder.Turn> turns = recorder.turns("conv-a");
        assertEquals(2, turns.size(), "the history load did not return every turn of the conversation: " + turns);
        assertEquals(List.of("first question"), turns.get(0).his(), "turn 1: what the person typed");
        assertEquals(List.of("first answer"), turns.get(0).agent(), "turn 1: what the agent said");
        assertEquals(List.of("second question"), turns.get(1).his(), "turn 2: what the person typed");
        assertEquals(List.of("second answer"), turns.get(1).agent(), "turn 2: what the agent said");
        assertTrue(recorder.turns("conv-nobody").isEmpty(), "a session with no turns gave some back");
    }
}
