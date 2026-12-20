package org.jawata.mcp.agent;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

import org.jawata.mcp.protocol.JsonRpcMessage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * fix-turnline (a): the note a turn boundary writes when a turn ends with a step still open is for main's agent and never for the person's
 * chat. The server holds it as the one pending note of the session and puts it in front of the next prompt the session sends to the brain,
 * once.
 *
 * <p>The server is built through its six-argument constructor over a recording brain, a ledger with one open step and a boundary with no
 * project record, so that the end of the first turn with that step open is a REPORT verdict. The same plan is reported once, so the turns
 * after the first end with no verdict.</p>
 */
class AcpServerReportNoteTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    /** The start of the REPORT verdict's text for the one open step the ledger holds. */
    private static final String NAMED = "The turn ended with step 0 of plan plan-1 (its gate is compile_workspace) still open. The run does not go on by itself: no project record. Tell it to go on, or answer what waits for you.";

    private final List<Wire> opened = new java.util.ArrayList<>();

    @AfterEach
    void closeTheServers() {
        opened.forEach(wire -> wire.server.closed());
    }

    /** A brain that records each prompt it was given and answers "ok". */
    private static final class Brain implements AgentBrain {
        final List<String> prompts = new CopyOnWriteArrayList<>();

        @Override
        public void answer(String prompt, Consumer<String> chunks) {
            prompts.add(prompt);
            chunks.accept("ok");
        }
    }

    /** One connection: the server, what it sent to the client, and the person's messages to it. */
    private final class Wire {
        final List<JsonNode> sent = new CopyOnWriteArrayList<>();
        final Brain brain = new Brain();
        final AcpServer server;
        final String session;
        private int ids = 100;

        Wire() {
            StepLedger oneOpenStep = conversation -> List.of(new StepLedger.Pending("plan-1", 0, "compile_workspace"));
            server = new AcpServer(brain, List::of, message -> sent.add(JSON.valueToTree(message)),
                new TurnBoundary(oneOpenStep, new AttemptLedger()), AgentRecorder.off(), null);
            opened.add(this);
            JsonNode created = send("session/new", JSON.createObjectNode().put("cwd", "/workspace"));
            session = created.path("result").path("sessionId").asText();
            assertFalse(session.isEmpty(), "CONTROL: no session was opened: " + created);
            // Team mode with no run: autonomy on, as the fix's rule for the note (the same switch AcpServerRunPauseTest uses)
            ObjectNode team = JSON.createObjectNode().put("sessionId", session).put("configId", "mode").put("value", "team");
            server.receive(JsonRpcMessage.request(++ids, "session/set_config_option", team), Channel.HOST);
        }

        JsonNode send(String method, ObjectNode params) {
            int id = ++ids;
            server.receive(JsonRpcMessage.request(id, method, params));
            for (JsonNode message : sent) {
                if (message.path("id").asInt(-1) == id && (message.has("result") || message.has("error"))) {
                    return message;
                }
            }
            throw new AssertionError("no answer to " + method + " was sent");
        }

        /** The person types {@code text}; the answer to the prompt has come back when this returns. */
        void type(String text) {
            ObjectNode params = JSON.createObjectNode().put("sessionId", session);
            params.putArray("prompt").addObject().put("type", "text").put("text", text);
            JsonNode answer = send("session/prompt", params);
            assertTrue(answer.has("result"), "CONTROL: the prompt was not answered: " + answer);
        }

        /** Everything the client was sent as the agent's own words. */
        String clientWasSent() {
            StringBuilder said = new StringBuilder();
            for (JsonNode message : sent) {
                JsonNode update = message.path("params").path("update");
                if ("agent_message_chunk".equals(update.path("sessionUpdate").asText())) {
                    said.append(update.path("content").path("text").asText());
                }
            }
            return said.toString();
        }
    }

    private static int occurrences(String whole, String part) {
        int count = 0;
        for (int at = whole.indexOf(part); at >= 0; at = whole.indexOf(part, at + part.length())) {
            count++;
        }
        return count;
    }

    @Test
    @DisplayName("a1: a turn that ends with a REPORT verdict sends the client no agent_message_chunk carrying the verdict's text")
    void theVerdictTextIsNotSentToTheClient() {
        Wire wire = new Wire();

        wire.type("first");
        wire.type("second");

        String sent = wire.clientWasSent();
        assertAll(
            // the verdict was reached: the turn ended with the step open, and the note reached the brain with the next prompt
            () -> assertEquals(2, wire.brain.prompts.size(), "CONTROL: the brain was asked " + wire.brain.prompts),
            () -> assertTrue(wire.brain.prompts.get(1).contains(NAMED), "CONTROL: no REPORT verdict was reached, the brain's second prompt: "
                + wire.brain.prompts.get(1)),
            () -> assertFalse(sent.contains("still open"), "the client was sent the verdict's text: " + sent),
            () -> assertFalse(sent.contains("The turn ended with"), "the client was sent the verdict's text: " + sent));
    }

    @Test
    @DisplayName("a2: the next prompt the session sends to the brain starts with the verdict's text exactly once, and the prompt after that is as typed")
    void theNextPromptStartsWithTheNoteOnceAndTheOneAfterIsAsTyped() {
        Wire wire = new Wire();

        wire.type("first");
        wire.type("second");
        wire.type("third");

        assertEquals(3, wire.brain.prompts.size(), "CONTROL: the brain was asked " + wire.brain.prompts);
        String second = wire.brain.prompts.get(1);
        assertAll(
            () -> assertEquals("first", wire.brain.prompts.get(0), "the prompt before the note"),
            () -> assertTrue(second.startsWith(NAMED), "the second prompt does not start with the note: " + second),
            () -> assertTrue(second.endsWith("\n\nsecond"), "the note is not followed by a blank line and the prompt as typed: " + second),
            () -> assertEquals(1, occurrences(second, "The turn ended with"), "the note is not in the prompt exactly once: " + second),
            () -> assertEquals("third", wire.brain.prompts.get(2), "the note was not cleared"));
    }
}
