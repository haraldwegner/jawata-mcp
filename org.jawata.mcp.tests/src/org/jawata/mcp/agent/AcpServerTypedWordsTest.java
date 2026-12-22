package org.jawata.mcp.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

import org.jawata.mcp.engine.EngineApi;
import org.jawata.mcp.execution.Mode;
import org.jawata.mcp.execution.PersonsWords;
import org.jawata.mcp.execution.ScheduledHires;
import org.jawata.mcp.learn.ProjectRecord;
import org.jawata.mcp.protocol.JsonRpcMessage;
import org.jawata.spi.host.EngineSettings;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * Sprint 28h-bugfixes, 2f W5: the words a person types reach main through the typed-word table. The server is the one the agent face builds,
 * over a seats folder and a commands folder of fixtures; the stand-in brain keeps every prompt it is given and lists {@code compact} as its
 * own command. No test here starts a real agent.
 */
class AcpServerTypedWordsTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String MARKER = "SEAT-STANCE-MARKER-4410";
    /** The key the stand-in brain presents on its tool calls, which is where PersonsWords keeps what he typed. */
    private static final String KEY = "typed-words-brain-key-4410";

    private final List<JsonNode> said = new CopyOnWriteArrayList<>();
    private final List<String> prompts = new CopyOnWriteArrayList<>();
    private AcpServer server;
    private String sessionId;
    private int requests = 1;

    /** The stand-in program: it keeps each prompt, answers "ok", and has the command {@code compact} of its own. */
    private final AgentBrain brain = new AgentBrain() {
        @Override
        public void answer(String prompt, Consumer<String> chunks) {
            prompts.add(prompt);
            chunks.accept("ok");
        }

        @Override
        public List<AdvertisedCommand> ownCommands() {
            return List.of(new AdvertisedCommand("compact", "Compacts the conversation", "command"));
        }

        @Override
        public Optional<String> toolSessionKey() {
            return Optional.of(KEY);
        }
    };

    private static void put(Path folder, String file, String text) throws Exception {
        Files.writeString(folder.resolve(file), text, StandardCharsets.UTF_8);
    }

    @BeforeEach
    void anOpenChatOverTheFixtures(@TempDir Path dir) throws Exception {
        Path seats = Files.createDirectory(dir.resolve("seats"));
        Path commands = Files.createDirectory(dir.resolve("commands"));
        put(seats, "debugger.md", "---\nname: debugger\ncommand: debug\npurpose: Finds the fault.\n---\n\nYou are the debugger. " + MARKER + "\n");
        put(seats, "release-manager.md", "---\nname: release-manager\ncommand: release\npurpose: Makes the release.\n---\n\nYou are the release manager.\n");
        put(commands, "_hire.md", "---\nname: _hire\nkind: template\n---\n\nHe typed {words} and it is his order.\n\n"
            + "Hire a fresh {seat} with this task: {message}\n");
        put(commands, "refactor.md", "---\nname: refactor\nkind: command\ninput: What should I refactor?\npurpose: Refactors.\n---\n\nREFACTOR PART: {input}\n");
        put(commands, "cover.md", "---\nname: cover\nkind: command\npurpose: Covers.\n---\n\nCOVER PART: {input}\n");
        put(commands, "autocontinue.md", "---\nname: autocontinue\nkind: command\nacts: start\npurpose: Team on.\n---\n\nAUTOCONTINUE ON BODY\n");
        put(commands, "autocontinue-off.md", "---\nname: autocontinue-off\nkind: command\nacts: start\npurpose: Team off.\n---\n\nAUTOCONTINUE OFF BODY\n");
        EngineSettings settings = key -> switch (key) {
            case ScheduledHires.SEATS_SETTING -> Optional.of(seats.toString());
            case AgentFace.SKILLS_SETTING -> Optional.of(commands.toString());
            default -> Optional.empty();
        };
        EngineApi engine = (EngineApi) Proxy.newProxyInstance(EngineApi.class.getClassLoader(), new Class<?>[] {EngineApi.class},
            (proxy, method, args) -> "settings".equals(method.getName()) ? settings : null);
        AgentFace face = new AgentFace();
        face.attach(engine);
        server = face.open(brain, message -> said.add(JSON.valueToTree(message)), null);
        server.receive(JsonRpcMessage.request(requests++, "session/new", JSON.createObjectNode().put("cwd", "/w")));
        sessionId = said.stream().filter(m -> m.path("result").has("sessionId")).findFirst().orElseThrow().path("result").path("sessionId").asText();
    }

    /** Sends the person's message and answers the stop reason of the turn. */
    private String say(String text) {
        int id = requests++;
        ObjectNode params = JSON.createObjectNode().put("sessionId", sessionId);
        params.putArray("prompt").addObject().put("type", "text").put("text", text);
        server.receive(JsonRpcMessage.request(id, "session/prompt", params));
        return said.stream().filter(m -> m.path("id").asInt(-1) == id).findFirst().orElseThrow().path("result").path("stopReason").asText();
    }

    /** The texts of the message chunks the chat was sent. */
    private List<String> chunks() {
        List<String> texts = new ArrayList<>();
        for (JsonNode message : said) {
            JsonNode update = message.path("params").path("update");
            if ("agent_message_chunk".equals(update.path("sessionUpdate").asText())) {
                texts.add(update.path("content").path("text").asText());
            }
        }
        return texts;
    }

    @Test
    void anUnknownWordReachesTheBrainExactlyAsTyped() {
        say("/nonsense");

        assertEquals(List.of("/nonsense"), prompts);
    }

    @Test
    void aProgramWordIsNoOrderTextInTheMiddleOrAtTheStart() {
        say("ok /compact");
        say("/compact");

        assertEquals(List.of("ok /compact", "/compact"), prompts);
    }

    @Test
    void aWordThatNeedsInputAloneIsAnsweredWithItsQuestionAndNoBrainCall() {
        String stop = say("/refactor");

        assertEquals(List.of(), prompts, "the brain is not called");
        assertTrue(chunks().contains("What should I refactor?"), "the question reached the chat: " + chunks());
        assertEquals("end_turn", stop);
    }

    @Test
    void twoWordsInOneMessageReachTheBrainAsOneTextInOrder() {
        say("/refactor x /cover y");

        assertEquals(1, prompts.size());
        int refactor = prompts.get(0).indexOf("REFACTOR PART: x");
        int cover = prompts.get(0).indexOf("COVER PART: y");
        assertTrue(refactor >= 0 && cover > refactor, prompts.get(0));
    }

    @Test
    void everyExpansionStartsWithTheHeadLine() {
        say("/refactor x");
        say("fix this /debug please");

        assertEquals("He typed /refactor and it is his order.", prompts.get(0).lines().findFirst().orElseThrow());
        assertEquals("He typed /debug and it is his order.", prompts.get(1).lines().findFirst().orElseThrow());
    }

    @Test
    void aHireWordReachesTheBrainAsTheHireTextAndNeverAsTheSeatsStance() {
        String message = "fix this /debug please";

        say(message);

        assertEquals(1, prompts.size());
        assertTrue(prompts.get(0).contains("Hire a fresh debugger with this task: " + message), prompts.get(0));
        assertFalse(prompts.get(0).contains(MARKER), "the seat's stance reached main: " + prompts.get(0));
    }

    @Test
    void aHireWordAtTheStartOfTheMessageSendsNoStanceEither() {
        String message = "/debug fix this please";

        say(message);

        assertEquals(1, prompts.size());
        assertFalse(prompts.get(0).contains(MARKER), "the seat's stance reached main: " + prompts.get(0));
        assertTrue(prompts.get(0).contains("Hire a fresh debugger with this task: " + message), prompts.get(0));
    }

    @Test
    void theSeatsHisMessageNamedAreKeptForTheChatsKeyAndReplacedByTheNextMessage() {
        PersonsWords.said(KEY, "an earlier message", Set.of("old-seat"));

        say("fix this /debug please");
        assertEquals(Set.of("debugger"), PersonsWords.hireSeatsOf(KEY), "the seat file's name, from the hire word in the middle of the sentence");

        say("a plain message");
        assertEquals(Set.of(), PersonsWords.hireSeatsOf(KEY), "a message with no hire word leaves no seat");
    }

    @Test
    void theTypedReleaseWordOpensTheOrderAndTheTextMainReceivesNamesTheHireOfTheReleaseManager() {
        ProjectRecord record = ProjectRecord.inMemory();
        server.offerProjectRecord(() -> record);

        say("/release v1.2.3");

        assertTrue(record.releaseOrder().isPresent(), "the typed release word opened no order");
        assertEquals(1, prompts.size());
        assertTrue(prompts.get(0).contains("Hire a fresh release-manager with this task: /release v1.2.3"), prompts.get(0));
    }

    @Test
    void theAdvertisedListCarriesTheHintAndTheGroupOfAWordAndNoInputWithoutHint() {
        List<JsonNode> listed = new ArrayList<>();
        for (JsonNode message : said) {
            message.path("params").path("update").path("availableCommands").forEach(listed::add);
        }

        JsonNode refactor = listed.stream().filter(c -> "refactor".equals(c.path("name").asText())).findFirst().orElseThrow();
        assertEquals("What should I refactor?", refactor.path("input").path("hint").asText());
        assertEquals("command", refactor.path("_meta").path("jawata/group").asText());
        JsonNode cover = listed.stream().filter(c -> "cover".equals(c.path("name").asText())).findFirst().orElseThrow();
        assertFalse(cover.has("input"), "an entry without a hint has no input member: " + cover);
        assertFalse(listed.stream().anyMatch(c -> "_hire".equals(c.path("name").asText())), "the template is not advertised");
    }

    @Test
    void theAutocontinueWordsSetTheModeAndReachMainAsOrderTextsAndOnlyAtTheStart() {
        say("/autocontinue");
        assertEquals(Mode.TEAM, server.sessionById(sessionId).mode());
        assertTrue(prompts.get(0).contains("AUTOCONTINUE ON BODY"), prompts.get(0));

        say("/autocontinue-off");
        assertEquals(Mode.SINGLE, server.sessionById(sessionId).mode());
        assertTrue(prompts.get(1).contains("AUTOCONTINUE OFF BODY"), prompts.get(1));

        say("ok /autocontinue");
        assertEquals(Mode.SINGLE, server.sessionById(sessionId).mode(), "in the middle of a message it changes nothing");
        assertEquals("ok /autocontinue", prompts.get(2));
    }
}
