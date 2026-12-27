package org.jawata.mcp.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

import org.jawata.mcp.execution.TypedWords;
import org.jawata.mcp.protocol.JsonRpcMessage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * A word he types that needs input, sent without any, is answered with its question and kept in the conversation's history like any other turn
 * (S2 W5; the gap the history of such a turn left). The server is built over a recorder that holds every principal turn in memory, so the history
 * is read back with {@code AgentRecorder#turns} on the same recorder; the stand-in brain keeps every prompt it is given.
 */
class AcpServerMissingInputIsRecordedTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private final List<JsonNode> said = new CopyOnWriteArrayList<>();
    private final List<String> prompts = new CopyOnWriteArrayList<>();
    private final AgentRecorder recorder = new AgentRecorder(null, AgentRecorder.Depth.PRINCIPAL);
    private AcpServer server;
    private String sessionId;
    private int requests = 1;

    /** The stand-in program: it keeps each prompt and answers "ok". */
    private final AgentBrain brain = new AgentBrain() {
        @Override
        public void answer(String prompt, Consumer<String> chunks) {
            prompts.add(prompt);
            chunks.accept("ok");
        }

        @Override
        public List<AdvertisedCommand> ownCommands() {
            return List.of();
        }
    };

    @BeforeEach
    void anOpenChatWithOneWordThatNeedsInput(@TempDir Path dir) throws Exception {
        Path commands = Files.createDirectory(dir.resolve("commands"));
        Files.writeString(commands.resolve("refactor.md"),
            "---\nname: refactor\nkind: command\ninput: What should I refactor?\npurpose: Refactors.\n---\n\nREFACTOR PART: {input}\n", StandardCharsets.UTF_8);
        server = new AcpServer(brain, List::of, message -> said.add(JSON.valueToTree(message)), TurnBoundary.open(), recorder, null);
        server.offerTypedWords(() -> TypedWords.over(Optional::empty, () -> Optional.of(commands)));
        server.receive(JsonRpcMessage.request(requests++, "session/new", JSON.createObjectNode().put("cwd", "/w")));
        sessionId = said.stream().filter(m -> m.path("result").has("sessionId")).findFirst().orElseThrow().path("result").path("sessionId").asText();
    }

    /** Sends the person's message. */
    private void say(String text) {
        ObjectNode params = JSON.createObjectNode().put("sessionId", sessionId);
        params.putArray("prompt").addObject().put("type", "text").put("text", text);
        server.receive(JsonRpcMessage.request(requests++, "session/prompt", params));
    }

    @Test
    void aWordThatNeedsInputSentWithoutItLeavesExactlyOneTurnInTheHistory() {
        say("/refactor");

        assertEquals(1, recorder.turns(sessionId).size(), "the history: " + recorder.turns(sessionId));
    }

    @Test
    void thatTurnHoldsTheTypedMessageAndTheQuestion() {
        say("/refactor");

        AgentRecorder.Turn turn = recorder.turns(sessionId).get(0);
        assertEquals(List.of("/refactor"), turn.his());
        assertEquals(List.of("What should I refactor?"), turn.agent());
    }

    @Test
    void theBrainIsNotCalledSoTheTurnIsTheAnswerOfTheQuestionAlone() {
        say("/refactor");

        assertEquals(List.of(), prompts, "the brain was called");
        assertEquals(1, recorder.turns(sessionId).size(), "more than the question's turn was recorded: " + recorder.turns(sessionId));
    }
}
