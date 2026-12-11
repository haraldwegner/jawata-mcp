package org.jawata.mcp.agent;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import org.jawata.mcp.execution.HireRegistry;
import org.jawata.mcp.protocol.JsonRpcMessage;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Sprint 28h-bugfixes, Phase 1b H5: the Agent Control panel asks the engine which hires run under its chat, and the answer is the registry's,
 * so a card is drawn for every hire that runs and the panel can be rebuilt on a refresh or a reconnect.
 */
class AgentControlTeamTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @Test
    @DisplayName("28h-bugfixes 1b H5: _jawata/hire/team answers the hires running under the chat as the registry holds them, at once, and none for another chat")
    void theTeamRequestAnswersTheRegistrysHiresOfTheChat() throws Exception {
        List<JsonNode> said = new ArrayList<>();
        AgentBrain brain = new AgentBrain() {
            @Override
            public void answer(String prompt, Consumer<String> chunks) {
                chunks.accept("ok");
            }
        };
        AcpServer server = new AcpServer(brain, List::of, message -> said.add(JSON.valueToTree(message)), TurnBoundary.open(), AgentRecorder.off(), null);
        server.receive(JsonRpcMessage.request(1, "session/new", JSON.createObjectNode().put("cwd", "/w")));
        String session = said.stream().filter(m -> m.path("result").has("sessionId")).findFirst().orElseThrow().path("result").path("sessionId").asText();
        CountDownLatch end = new CountDownLatch(1);
        CountDownLatch registered = new CountDownLatch(1);
        Thread hire = new Thread(() -> {
            try (HireRegistry.Registration running = HireRegistry.shared().begin("pm", "h5 wire", "planning the wire test", session, Optional.empty())) {
                HireRegistry.shared().planOpened("plan-h5-wire");
                registered.countDown();
                end.await();
            } catch (InterruptedException ended) {
                Thread.currentThread().interrupt();
            }
        });
        hire.setDaemon(true);
        hire.start();
        JsonNode team;
        JsonNode other;
        try {
            assertTrue(registered.await(5, TimeUnit.SECONDS), "the hire did not register");
            server.receive(JsonRpcMessage.request(7, "_jawata/hire/team", JSON.createObjectNode().put("sessionId", session)));
            server.receive(JsonRpcMessage.request(8, "_jawata/hire/team", JSON.createObjectNode().put("sessionId", "h5-wire-another-chat")));
            team = said.stream().filter(m -> m.path("id").asInt() == 7).findFirst().orElseThrow().path("result");
            other = said.stream().filter(m -> m.path("id").asInt() == 8).findFirst().orElseThrow().path("result");
        } finally {
            end.countDown();
            hire.join(5_000);
        }

        JsonNode row = team.path("running").path(0);
        assertAll(
            () -> assertEquals(1, team.path("running").size(), "the chat's running hires: " + team),
            () -> assertEquals("plan-h5-wire", row.path("planId").asText(), "the row: " + row),
            () -> assertEquals("planning the wire test", row.path("task").asText(), "the row's task: " + row),
            () -> assertEquals("working", row.path("facts").path("state").asText(), "the row's facts: " + row),
            () -> assertTrue(AgentFace.runsAtOnce("_jawata/hire/team"), "the panel's ask would wait behind a running prompt"),
            () -> assertTrue(team.path("ended").isArray(), "the answer does not carry the hires that ended lately: " + team),
            () -> assertEquals(0, other.path("running").size(), "CONTROL: another chat was answered this chat's hires: " + other));
    }

    @Test
    @DisplayName("28h-z42: a hire of the chat that has ended is not in running and stands in ended by its plan id, so the panel can drop its card; a hire of another chat is in neither list")
    void aHireThatEndedLeavesRunningAndStandsInEndedByItsPlanId() throws Exception {
        List<JsonNode> said = new ArrayList<>();
        AgentBrain brain = new AgentBrain() {
            @Override
            public void answer(String prompt, Consumer<String> chunks) {
                chunks.accept("ok");
            }
        };
        AcpServer server = new AcpServer(brain, List::of, message -> said.add(JSON.valueToTree(message)), TurnBoundary.open(), AgentRecorder.off(), null);
        server.receive(JsonRpcMessage.request(1, "session/new", JSON.createObjectNode().put("cwd", "/w")));
        String session = said.stream().filter(m -> m.path("result").has("sessionId")).findFirst().orElseThrow().path("result").path("sessionId").asText();
        HireRegistry hires = HireRegistry.shared();
        CountDownLatch end = new CountDownLatch(1);
        CountDownLatch registered = new CountDownLatch(1);
        Thread live = new Thread(() -> {
            try (HireRegistry.Registration running = hires.begin("pm", "z42 live", "z42 live task", session, Optional.empty())) {
                hires.planOpened("plan-z42-live");
                registered.countDown();
                end.await();
            } catch (InterruptedException ended) {
                Thread.currentThread().interrupt();
            }
        });
        live.setDaemon(true);
        live.start();
        JsonNode team;
        JsonNode other;
        try {
            assertTrue(registered.await(5, TimeUnit.SECONDS), "the live hire did not register");
            // one hire under this chat and one under another chat each run to their end, with no report of their own
            for (String[] ended : new String[][] {{session, "plan-z42-ended"}, {"z42-another-chat", "plan-z42-other-ended"}}) {
                Thread gone = new Thread(() -> {
                    hires.nextHireIsBackground();
                    try (HireRegistry.Registration done = hires.begin("developer", "z42 " + ended[1], "", ended[0], Optional.empty())) {
                        hires.planOpened(ended[1]);
                    }
                    hires.releaseUnrecorded("z42: the hire ended without a report");
                });
                gone.start();
                gone.join(5_000);
            }
            server.receive(JsonRpcMessage.request(7, "_jawata/hire/team", JSON.createObjectNode().put("sessionId", session)));
            server.receive(JsonRpcMessage.request(8, "_jawata/hire/team", JSON.createObjectNode().put("sessionId", "z42-another-chat")));
            team = said.stream().filter(m -> m.path("id").asInt() == 7).findFirst().orElseThrow().path("result");
            other = said.stream().filter(m -> m.path("id").asInt() == 8).findFirst().orElseThrow().path("result");
        } finally {
            end.countDown();
            live.join(5_000);
        }

        java.util.function.Function<JsonNode, List<String>> plans = rows -> {
            List<String> ids = new ArrayList<>();
            rows.forEach(row -> ids.add(row.path("planId").asText()));
            return ids;
        };
        assertAll(
            () -> assertEquals(List.of("plan-z42-live"), plans.apply(team.path("running")), "the hire that ended is still listed as running, or the live one is not: " + team),
            () -> assertEquals(List.of("plan-z42-ended"), plans.apply(team.path("ended")), "the hire that ended does not stand in ended by its plan id: " + team),
            () -> assertEquals("failed", team.path("ended").path(0).path("state").asText(), "the ended row says how it ended: " + team),
            () -> assertEquals(List.of(), plans.apply(other.path("running")), "CONTROL: another chat was answered this chat's running hires: " + other),
            () -> assertEquals(List.of("plan-z42-other-ended"), plans.apply(other.path("ended")), "another chat's ended hire is in this chat's list, or missing from its own: " + other));
    }
}
