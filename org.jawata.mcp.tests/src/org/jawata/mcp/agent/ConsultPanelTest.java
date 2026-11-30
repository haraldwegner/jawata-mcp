package org.jawata.mcp.agent;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import org.jawata.mcp.protocol.JsonRpcMessage;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/** 28h-bugfixes 1a M7: the consult is a side panel with a conversation and an agent of its own, and main writes its prompt. */
class ConsultPanelTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private final List<JsonNode> said = new ArrayList<>();
    private final List<String> mainAsked = new ArrayList<>();
    private final List<String> consultAsked = new ArrayList<>();
    private final List<String> btwAsked = new ArrayList<>();

    private static AgentBrain answering(List<String> asked, String answer) {
        return new AgentBrain() {
            @Override
            public void answer(String prompt, Consumer<String> chunks) {
                asked.add(prompt);
                chunks.accept(answer);
            }
        };
    }

    private AcpServer server() {
        AcpServer server = new AcpServer(answering(mainAsked, "Look at Foo.java: does it close its stream?"), List::of,
            message -> said.add(JSON.valueToTree(message)), TurnBoundary.open(), AgentRecorder.off(), () -> answering(btwAsked, "btw"));
        server.offerConsultBrains(() -> answering(consultAsked, "It does not."));
        return server;
    }

    private String open(AcpServer server, int id, String meta) {
        ObjectNode params = JSON.createObjectNode().put("cwd", "/w");
        if (meta != null) {
            ObjectNode kinds = params.putObject("_meta").put("jawata/side", true);
            if ("consult".equals(meta)) {
                kinds.put("jawata/consult", true);
            }
        }
        server.receive(JsonRpcMessage.request(id, "session/new", params));
        return said.stream().filter(m -> m.path("id").asInt() == id && m.path("result").has("sessionId")).findFirst().orElseThrow()
            .path("result").path("sessionId").asText();
    }

    @Test
    @DisplayName("main writes the consultant's prompt and nothing of it shows in main's conversation; the consult runs on the consultant's own brain")
    void mainWritesThePromptAndTheConsultHasItsOwnBrain() {
        AcpServer server = server();
        try {
            String main = open(server, 1, null);
            String consult = open(server, 2, "consult");
            int before = said.size();
            server.receive(JsonRpcMessage.request(3, "_jawata/consult/brief", JSON.createObjectNode().put("sessionId", main).put("topic", "the stream in Foo")));
            List<JsonNode> sinceBrief = new ArrayList<>(said.subList(before, said.size()));
            ObjectNode prompt = JSON.createObjectNode().put("sessionId", consult);
            prompt.putArray("prompt").addObject().put("type", "text").put("text", "Look at Foo.java: does it close its stream?");
            server.receive(JsonRpcMessage.request(4, "session/prompt", prompt));

            JsonNode brief = said.stream().filter(m -> m.path("id").asInt() == 3).findFirst().orElseThrow().path("result");
            assertAll(
                () -> assertEquals("Look at Foo.java: does it close its stream?", brief.path("prompt").asText(), "brief: " + brief),
                () -> assertTrue(mainAsked.size() == 1 && mainAsked.get(0).contains("the stream in Foo"), "main was not asked for the prompt: " + mainAsked),
                () -> assertTrue(sinceBrief.stream().noneMatch(m -> "session/update".equals(m.path("method").asText())
                    && main.equals(m.path("params").path("sessionId").asText())), "the brief showed in main's conversation: " + sinceBrief),
                () -> assertEquals(1, consultAsked.size(), "the consult did not run on the consultant's brain"),
                () -> assertEquals(List.of(), btwAsked, "the consult ran on btw's brain"));
        } finally {
            server.closed();
        }
    }
}
