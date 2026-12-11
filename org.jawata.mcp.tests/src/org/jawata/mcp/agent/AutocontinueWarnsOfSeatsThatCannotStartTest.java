package org.jawata.mcp.agent;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.jawata.mcp.execution.HireRegistry;
import org.jawata.mcp.protocol.JsonRpcMessage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * 28hb-135 (his order 2026-12-08: 'We need to send a warning that not all hires have a working model ... when we switch autocontinue on'):
 * when the person sets the option {@code mode} to {@code team} (the grant goes on), and when main hires a pm, the chat is told each seat of the
 * working chain whose hire would not start, as the notice its status line and Agent Control show ({@code jawata/loadError}, one per seat). It
 * warns and does not block: the mode stays team.
 */
class AutocontinueWarnsOfSeatsThatCannotStartTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private final List<JsonNode> said = new CopyOnWriteArrayList<>();
    private AcpServer server;
    private String session;
    private int ids = 10;

    @AfterEach
    void close() {
        if (server != null) {
            server.closed();
        }
    }

    private void connect(Map<String, String> readiness) {
        AgentBrain brain = (prompt, chunks) -> chunks.accept("ok");
        server = new AcpServer(brain, List::of, message -> said.add(JSON.valueToTree(message)), TurnBoundary.open(), AgentRecorder.off(), null);
        server.offerChainReadiness(() -> readiness);
        server.receive(JsonRpcMessage.request(1, "session/new", JSON.createObjectNode().put("cwd", "/w")));
        session = said.stream().filter(m -> m.path("result").has("sessionId")).findFirst().orElseThrow().path("result").path("sessionId").asText();
    }

    private int send(String method, ObjectNode params) {
        server.receive(JsonRpcMessage.request(++ids, method, params));
        return ids;
    }

    /** The notices told so far, seat by seat, the latest last. */
    private List<String> notices() {
        return said.stream().map(m -> m.path("params").path("update").path("_meta").path("jawata/loadError")).filter(JsonNode::isObject)
            .map(notice -> notice.path("agent").asText() + "=" + notice.path("why").asText()).toList();
    }

    /**
     * The mode option's value in the answer to the request {@code id}: whether the switch was taken. What follows is not read, because with
     * no plan entered the server switches the grant off again by itself a moment later.
     */
    private String modeAnswered(int id) {
        for (JsonNode message : said) {
            if (message.path("id").asInt(-1) == id) {
                for (JsonNode option : message.path("result").path("configOptions")) {
                    if (AcpServer.MODE.equals(option.path("id").asText())) {
                        return option.path("currentValue").asText();
                    }
                }
                return "not in the answer: " + message;
            }
        }
        return "no answer";
    }

    private boolean waitForNotice(String seat) throws InterruptedException {
        long end = System.currentTimeMillis() + 5_000;
        while (System.currentTimeMillis() < end) {
            if (notices().stream().anyMatch(line -> line.startsWith(seat + "=") && line.length() > seat.length() + 1)) {
                return true;
            }
            Thread.sleep(20);
        }
        return false;
    }

    private static final Map<String, String> TESTER_HAS_NONE = orderedOf("pm", "", "tester", "no program is set for it");

    private static Map<String, String> orderedOf(String... pairs) {
        Map<String, String> map = new java.util.LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            map.put(pairs[i], pairs[i + 1]);
        }
        return map;
    }

    @Test
    @DisplayName("28hb-135: setting the option mode to team tells the chat which seat's hire cannot start, and the mode stays team")
    void settingModeToTeamWarnsOfASeatThatCannotStart() throws Exception {
        connect(TESTER_HAS_NONE);
        int switched = send("session/set_config_option", JSON.createObjectNode().put("sessionId", session).put("configId", AcpServer.MODE).put("value", "team"));

        boolean told = waitForNotice("tester");
        List<String> notices = notices();
        assertAll(
            () -> assertTrue(told, "the chat was not told the tester's hire cannot start: " + notices),
            () -> assertTrue(notices.stream().anyMatch(line -> line.startsWith("tester=") && line.contains("no program is set for it")),
                "the notice does not say why: " + notices),
            () -> assertFalse(notices.stream().anyMatch(line -> line.startsWith("pm=") && line.length() > 3), "a ready seat was named: " + notices),
            () -> assertEquals("team", modeAnswered(switched), "the warning blocked the switch"));
    }

    @Test
    @DisplayName("28hb-135, 1.5 C1b: a typed /autocontinue is an ordinary message: it switches nothing on, so it starts no warning (the option's warning is pinned by the other tests of the class)")
    void aTypedAutocontinueIsOrdinaryAndWarnsOfNothing() throws Exception {
        connect(TESTER_HAS_NONE);
        ObjectNode params = JSON.createObjectNode().put("sessionId", session);
        params.putArray("prompt").addObject().put("type", "text").put("text", "/autocontinue");
        send("session/prompt", params);

        assertFalse(waitForNotice("tester"), "a typed /autocontinue warned, so it switched autocontinue on: " + notices());
        assertEquals(List.of(), notices(), "a typed /autocontinue started a notice: " + notices());
    }

    @Test
    @DisplayName("28hb-135: main hiring a pm warns of the seats below it whose hire cannot start; nothing is told while autocontinue is off and no pm is hired")
    void mainHiringAPmWarns() throws Exception {
        connect(TESTER_HAS_NONE);
        Thread.sleep(200);
        assertEquals(List.of(), notices(), "CONTROL: a notice came with no switch and no pm hired");

        CountDownLatch registered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Thread pm = new Thread(() -> {
            try (HireRegistry.Registration ignored = HireRegistry.shared().begin("pm", "135 the pm's brief", "", session, Optional.empty())) {
                HireRegistry.shared().planOpened("plan-135-pm");
                registered.countDown();
                release.await(10, TimeUnit.SECONDS);
            } catch (InterruptedException ended) {
                Thread.currentThread().interrupt();
            }
        });
        pm.setDaemon(true);
        pm.start();
        try {
            assertTrue(registered.await(5, TimeUnit.SECONDS), "CONTROL: the pm did not register");
            assertTrue(waitForNotice("tester"), "main's pm hire did not warn: " + notices());
        } finally {
            release.countDown();
            pm.join(5_000);
        }
    }
}
