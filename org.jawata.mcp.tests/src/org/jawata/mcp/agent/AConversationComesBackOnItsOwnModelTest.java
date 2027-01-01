package org.jawata.mcp.agent;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;

import org.jawata.core.host.HostProcesses;
import org.jawata.mcp.engine.ToolCalls;
import org.jawata.mcp.execution.AcpBrainSession;
import org.jawata.mcp.execution.HireSite;
import org.jawata.mcp.execution.HiredBrain;
import org.jawata.mcp.execution.Hirer;
import org.jawata.mcp.execution.Mode;
import org.jawata.mcp.execution.SeatTree;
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
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * Row 28hb-254 (28h-bugfixes Stage 2e, W2), his words of 2026-12-14: "Again the models were not shown correctly and the studio should be start
 * with the model config which was running last and not with a default on." Three faults were measured on the built engine with the real Claude
 * adapter (jawata-plans, 28h-bugfixes-evidence/2e-W2-evidence.md), and each has its test here: a conversation opened again was put on main's
 * stored choice and not on the agent and model it ran last; the menu's row lost its models while main's agent was between two sessions; and a
 * model changed inside the agent's own session (the person typed /model into it) was not taken.
 */
class AConversationComesBackOnItsOwnModelTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static final String REGISTRY = "{\"claude-code\":{\"command\":[\"claude-agent-acp\"],\"vendor\":\"anthropic\"},"
        + "\"codex\":{\"command\":[\"codex-acp\"],\"vendor\":\"openai\"}}";

    private Path dir;
    private H2ExperienceStore store;
    private final List<AcpServer> opened = new ArrayList<>();

    @BeforeEach
    void openTheLaneAndTheSessionFiles() throws IOException {
        dir = Files.createTempDirectory("jawata-own-model-");
        store = H2ExperienceStore.openMemory();
        MainSessions.install(dir.resolve("main-sessions"));
        try (InputStream in = AConversationComesBackOnItsOwnModelTest.class.getResourceAsStream("/test-resources/acp/FakeAcpAgent.java.txt")) {
            assertNotNull(in, "the stand-in agent is not among the test resources");
            Files.write(dir.resolve("FakeAcpAgent.java"), in.readAllBytes());
        }
    }

    @AfterEach
    void removeWhatWasCreated() throws IOException {
        opened.forEach(AcpServer::closed);
        opened.clear();
        MainSessions.uninstall();
        store.close();
        try (var walk = Files.walk(dir)) {
            walk.sorted(Comparator.reverseOrder()).forEach(path -> path.toFile().delete());
        }
    }

    @Test
    @DisplayName("28hb-254 (i): a conversation that ran on Claude's Haiku is opened again by an engine whose main is on another agent, and it is "
        + "put back onto Claude and onto Haiku")
    void aLoadedConversationGoesBackOntoItsAgentAndModel() {
        ExperienceTool experience = new ExperienceTool(() -> null, store);
        experience.setTranscriptStore(new TranscriptStore(store));
        ToolCalls lane = new ToolCalls() {
            @Override
            public ToolResponse callTool(String name, JsonNode arguments, CallerIdentity caller) {
                return "experience".equals(name) ? experience.execute(arguments) : ToolResponse.error("NO_SUCH_TOOL", name, "none");
            }

            @Override
            public List<Map<String, Object>> getToolDefinitions() {
                return List.of();
            }
        };
        // the conversation: one turn, answered by Claude whose session is on Haiku when the turn ends
        AgentBrain claudeOnHaiku = new AgentBrain() {
            @Override
            public void answer(String prompt, Consumer<String> chunks) {
                chunks.accept("pong");
            }

            @Override
            public Optional<String> currentBrain() {
                return Optional.of("claude-code");
            }

            @Override
            public Optional<String> programSession() {
                return Optional.of("claude-sid-1");
            }

            @Override
            public Optional<String> currentModelValue() {
                return Optional.of("haiku");
            }
        };
        List<JsonNode> said = new ArrayList<>();
        AcpServer first = new AcpServer(claudeOnHaiku, List::of, message -> said.add(JSON.valueToTree(message)), TurnBoundary.open(),
            new AgentRecorder(lane, AgentRecorder.Depth.ALL), null);
        opened.add(first);
        first.receive(JsonRpcMessage.request(1, "session/new", JSON.createObjectNode().put("cwd", "/w")));
        String session = said.stream().filter(message -> message.path("id").asInt() == 1 && message.has("result")).findFirst().orElseThrow()
            .path("result").path("sessionId").asText();
        ObjectNode prompt = JSON.createObjectNode().put("sessionId", session);
        prompt.putArray("prompt").addObject().put("type", "text").put("text", "Reply with exactly the one word: pong");
        first.receive(JsonRpcMessage.request(2, "session/prompt", prompt));

        // the engine after a restart: main is on another agent, as its stored choice has it
        List<String> putOn = new ArrayList<>();
        AgentBrain onCodex = new AgentBrain() {
            @Override
            public void answer(String asked, Consumer<String> chunks) {
                chunks.accept("pong");
            }

            @Override
            public Optional<String> currentBrain() {
                return Optional.of("codex");
            }

            @Override
            public boolean useBrain(String registry, String name) {
                putOn.add("agent " + name);
                return true;
            }

            @Override
            public boolean useModel(String model) {
                putOn.add("model " + model);
                return true;
            }
        };
        AcpServer later = new AcpServer(onCodex, List::of, message -> { }, TurnBoundary.open(), new AgentRecorder(lane, AgentRecorder.Depth.ALL), null);
        opened.add(later);
        later.offerBrains(() -> REGISTRY);

        later.receive(JsonRpcMessage.request(3, "session/load", JSON.createObjectNode().put("sessionId", session).put("cwd", "/w")));

        assertEquals(List.of("agent claude-code", "model haiku"), putOn,
            "THE CLAIM: the conversation opened again was not put back onto the agent and the model its last turn was answered on");
    }

    @Test
    @DisplayName("28hb-254 (ii): while main's agent is between two sessions of one program, the menu is still given the models it offered and the "
        + "model it was on")
    void betweenTwoSessionsTheModelsAndTheModelStay() throws InterruptedException {
        // the agent takes 0.8 seconds to open a new session, so the time between two sessions is long enough to be read
        AcpBrainSession.Program program = new AcpBrainSession.Program(List.of(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
            dir.resolve("FakeAcpAgent.java").toString(), "claude-code"),
            Map.of("FAKE_ACP_STATE", dir.toString(), "FAKE_ACP_MODELS", "a=Model A,b=Model B", "FAKE_ACP_SLOW_NEW", "800"));
        PrincipalBrain brain = new PrincipalBrain(HostProcesses.system(), Optional.of(program), HireSite.in(dir), null, List.of("inspect"),
            new Hirer(SeatTree.standard(), Map.of(), Set.of()), HiredBrain.Ceilings.of(Duration.ofSeconds(60)));
        try {
            brain.useModel("b");
            brain.answer("WHICHMODEL", piece -> { });
            assertEquals(Optional.of("b"), brain.currentModelValue(), "the session was not opened on the picked model, so the test shows nothing");

            // the conversation is opened again: its next message closes the session and starts another, and main's agent is between the two meanwhile
            brain.reopen("conv-between", List.of(new AgentRecorder.Turn(List.of("hello"), List.of("hi"), List.of())));
            Thread nextMessage = new Thread(() -> brain.answer("WHICHMODEL", piece -> { }), "the-next-message");
            nextMessage.start();
            List<String> given = new ArrayList<>();
            long firstSample = -1;
            long lastSample = -1;
            while (nextMessage.isAlive()) {
                long now = System.nanoTime();
                if (firstSample < 0) {
                    firstSample = now;
                }
                lastSample = now;
                given.add(brain.models().stream().map(AcpBrainSession.Model::value).toList() + " on " + brain.currentModelValue().orElse("no model")
                    + " (" + brain.currentModel().orElse("no name") + ")");
                Thread.sleep(20);
            }
            nextMessage.join();
            long spanMillis = Duration.ofNanos(Math.max(0, lastSample - firstSample)).toMillis();

            assertAll(
                () -> assertEquals(List.of("[a, b] on b (Model B)"), given.stream().distinct().toList(),
                    "THE CLAIM: while the next session was being started the menu was given something else than the models and the model of the "
                        + "program main is on, so its row showed the bare agent"),
                () -> assertTrue(spanMillis >= 400, "the time between the two sessions was not read often enough to show anything: " + spanMillis + " ms"));
        } finally {
            brain.close();
        }
    }

    @Test
    @DisplayName("28hb-254: a model changed inside the agent's own session is the model the menu names, and a later session of the conversation "
        + "comes back on it")
    void aModelChangedInsideTheSessionIsTaken() {
        AcpBrainSession.Program program = new AcpBrainSession.Program(List.of(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
            dir.resolve("FakeAcpAgent.java").toString(), "claude-code"),
            Map.of("FAKE_ACP_STATE", dir.toString(), "FAKE_ACP_MODELS", "a=Model A,b=Model B", "FAKE_ACP_LOAD_NAMES_MODELS", "1"));
        PrincipalBrain brain = new PrincipalBrain(HostProcesses.system(), Optional.of(program), HireSite.in(dir), null, List.of("inspect"),
            new Hirer(SeatTree.standard(), Map.of(), Set.of()), HiredBrain.Ceilings.of(Duration.ofSeconds(60)));
        try {
            brain.answer("WHICHMODEL", piece -> { });
            assertEquals(Optional.of("a"), brain.currentModelValue(), "the session did not open on the program's first model, so the test shows nothing");

            // the person types /model into the agent: it moves on its own and says so
            brain.answer("SWITCHMODEL:b", piece -> { });
            assertEquals(Optional.of("b"), brain.currentModelValue(), "THE CLAIM: the menu still names the model the session left");

            // the same conversation gets a new session in the same engine, as a change of the mode does: it must come back on the model it ran last
            brain.autonomyChanged(Mode.TEAM, "");
            List<String> pieces = new ArrayList<>();
            brain.answer("WHICHMODEL", pieces::add);
            assertEquals("b", String.join("", pieces).strip(), "THE CLAIM: the conversation's next session was not put on the model it ran last");
        } finally {
            brain.close();
        }
    }
}
