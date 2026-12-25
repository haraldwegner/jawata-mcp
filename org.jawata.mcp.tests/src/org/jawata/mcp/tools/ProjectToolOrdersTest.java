package org.jawata.mcp.tools;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.List;

import org.jawata.mcp.agent.Channel;
import org.jawata.mcp.learn.Order;
import org.jawata.mcp.learn.ProjectRecord;
import org.jawata.mcp.learn.ProjectRecord.CommandEntry;
import org.jawata.mcp.learn.ReleaseOrder;
import org.jawata.mcp.models.ToolResponse;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * Work as an order, by the names the page and the agents use (28i R1.1 B2 cut, step E5b): his commands {@code give_order} and
 * {@code withdraw_order}, given on his channel, and the agents' action {@code order_done} of the {@code project} tool. An order for work
 * waits until it is handed on; he can withdraw it only while it waits; an agent ends only an order that is in work and never an order to
 * release; the tool refuses his two commands to an agent.
 */
class ProjectToolOrdersTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static ToolResponse agentCalls(ProjectRecord record, JsonNode arguments) {
        return new ProjectTool(() -> null, null, record).execute(arguments);
    }

    private static ObjectNode order(String kind, String subject) {
        return JSON.createObjectNode().put("kind", kind).put("subject", subject);
    }

    private static String saidBy(ToolResponse answer) {
        return answer.isSuccess() ? "(success)" : answer.getError().getCode() + ": " + answer.getError().getMessage();
    }

    @Test
    @DisplayName("give_order with a kind of work enters a waiting order with its number, its kind and what it is about, once in the history; it changes nothing in the sprint")
    void hisOrderForWorkWaits() {
        ProjectRecord record = ProjectRecord.inMemory();
        record.addSprint("28h").addStage("W1", "", "a stage", "from the plan", "", false, "");

        JsonNode toImport = record.command(Channel.HOST, "give_order", order("IMPORT", "/plans"));
        JsonNode toStart = record.command(Channel.HOST, "give_order", JSON.createObjectNode().put("kind", "STARTUP_DOCUMENT"));
        JsonNode toCut = record.command(Channel.HOST, "give_order", order("PHASES", "28h"));
        List<Order> orders = record.orders();
        List<CommandEntry> given = record.history().stream().filter(entry -> entry.name().equals("give_order")).toList();

        assertAll(
            () -> assertTrue(toImport.path("ok").asBoolean(), toImport.toString()),
            () -> assertTrue(toStart.path("ok").asBoolean(), toStart.toString()),
            () -> assertTrue(toCut.path("ok").asBoolean(), toCut.toString()),
            () -> assertEquals(List.of("o1", "o2", "o3"), orders.stream().map(Order::id).toList()),
            () -> assertEquals(List.of("IMPORT", "STARTUP_DOCUMENT", "PHASES"), orders.stream().map(held -> held.kind().name()).toList()),
            () -> assertEquals(List.of("/plans", "", "28h"), orders.stream().map(Order::subject).toList()),
            () -> assertTrue(orders.stream().allMatch(held -> held.state() == Order.State.WAITING && held.handedAt() == null && held.release() == null),
                "each waits, is handed to nobody and is no order to release"),
            () -> assertEquals(3, given.size(), "each giving is in the history"),
            () -> assertEquals(order("IMPORT", "/plans").put("order", "o1"), given.get(0).arguments()),
            () -> assertTrue(record.sprint("28h").orElseThrow().phases().isEmpty(), "giving the order for phases cuts none"),
            () -> assertFalse(record.sprint("28h").orElseThrow().stage("W1").orElseThrow().toDo().marked(), "and marks nothing"),
            () -> assertTrue(record.releaseOrder().isEmpty(), "and is no order to release"));
    }

    @Test
    @DisplayName("give_order is refused for a kind that is no order, for phases of a sprint the record does not hold and from an agent's channel; no order is entered")
    void whatGiveOrderRefuses() {
        ProjectRecord record = ProjectRecord.inMemory();

        JsonNode noKind = record.command(Channel.HOST, "give_order", order("FLY", ""));
        JsonNode noSprint = record.command(Channel.HOST, "give_order", order("PHASES", "28x"));
        JsonNode fromAnAgent = record.command(Channel.BRAIN, "give_order", order("IMPORT", ""));

        assertAll(
            () -> assertEquals("no order of the kind FLY: an order is one of RELEASE, IMPORT, STARTUP_DOCUMENT, PHASES, DECISION, REFRESH, SETUP, CUT_AGAIN", noKind.path("refused").asText()),
            () -> assertEquals("no sprint 28x", noSprint.path("refused").asText()),
            () -> assertTrue(fromAnAgent.path("refused").asText().startsWith("give_order is his command"), fromAnAgent.toString()),
            () -> assertTrue(record.orders().isEmpty(), "no order was entered"),
            () -> assertTrue(record.history().isEmpty(), "and nothing recorded"));
    }

    @Test
    @DisplayName("withdraw_order ends a waiting order with its reason, once in the history; it is refused for an order that has ended, for an order to release, for one that is not there and from an agent (an order in work: TurnBoundaryOrderHandOnTest)")
    void withdrawOrderEndsAWaitingOrderAndRefusesTheRest() {
        ProjectRecord record = ProjectRecord.inMemory();
        record.command(Channel.HOST, "give_order", order("IMPORT", "/plans"));
        boolean released = record.openReleaseOrder(Channel.HOST, "v1", ReleaseOrder.How.VIEW, Instant.parse("2026-12-16T08:00:00Z")).applied();

        JsonNode fromAnAgent = record.command(Channel.BRAIN, "withdraw_order", JSON.createObjectNode().put("order", "o1"));
        JsonNode withdrawn = record.command(Channel.HOST, "withdraw_order", JSON.createObjectNode().put("order", "o1"));
        JsonNode again = record.command(Channel.HOST, "withdraw_order", JSON.createObjectNode().put("order", "o1"));
        JsonNode inWork = record.command(Channel.HOST, "withdraw_order", JSON.createObjectNode().put("order", "o2"));
        JsonNode notThere = record.command(Channel.HOST, "withdraw_order", JSON.createObjectNode().put("order", "o9"));
        Order first = record.orders().get(0);

        assertAll(
            () -> assertTrue(released, "the CONTROL: an order to release was given, which is in work at once"),
            () -> assertTrue(fromAnAgent.path("refused").asText().startsWith("withdraw_order is his command"), fromAnAgent.toString()),
            () -> assertTrue(withdrawn.path("ok").asBoolean(), withdrawn.toString()),
            () -> assertEquals(Order.State.ENDED, first.state()),
            () -> assertEquals("withdrawn by him", first.reason()),
            () -> assertNotNull(first.endedAt()),
            () -> assertNull(first.handedAt(), "it was never handed on"),
            () -> assertEquals("order o1 is ended: an order is withdrawn while it waits or is in work", again.path("refused").asText()),
            () -> assertEquals("order o2 is an order to release and is not withdrawn here", inWork.path("refused").asText()),
            () -> assertEquals("no order o9", notThere.path("refused").asText()),
            () -> assertEquals(Order.State.OPEN, record.orders().get(1).state(), "the order to release is as it was"),
            () -> assertEquals(1, record.history().stream().filter(entry -> entry.name().equals("withdraw_order")).count()));
    }

    @Test
    @DisplayName("order_done is refused for an order to release, for an order that still waits and for an order that is not there; nothing changes")
    void whatOrderDoneRefuses() {
        ProjectRecord record = ProjectRecord.inMemory();
        boolean released = record.openReleaseOrder(Channel.HOST, "v1", ReleaseOrder.How.VIEW, Instant.parse("2026-12-16T08:00:00Z")).applied();
        record.command(Channel.HOST, "give_order", order("IMPORT", "/plans"));
        int historyBefore = record.history().size();

        ToolResponse ofARelease = agentCalls(record, JSON.createObjectNode().put("action", "order_done").put("order", "o1"));
        ToolResponse stillWaiting = agentCalls(record, JSON.createObjectNode().put("action", "order_done").put("order", "o2"));
        ToolResponse notThere = agentCalls(record, JSON.createObjectNode().put("action", "order_done").put("order", "o9"));
        ToolResponse unnamed = agentCalls(record, JSON.createObjectNode().put("action", "order_done"));

        assertAll(
            () -> assertTrue(released, "the CONTROL: an order to release was given"),
            () -> assertTrue(saidBy(ofARelease).contains("order o1 is an order to release: it is used when the release is published, not by order_done"), saidBy(ofARelease)),
            () -> assertTrue(saidBy(stillWaiting).contains("order o2 is waiting: order_done ends an order that is in work"), saidBy(stillWaiting)),
            () -> assertTrue(saidBy(notThere).contains("no order o9"), saidBy(notThere)),
            () -> assertFalse(unnamed.isSuccess(), "a call that names no order"),
            () -> assertEquals(List.of(Order.State.OPEN, Order.State.WAITING), record.orders().stream().map(Order::state).toList()),
            () -> assertEquals(historyBefore, record.history().size(), "nothing was recorded"));
    }

    @Test
    @DisplayName("the project tool refuses his two commands to an agent, and a refused call enters and withdraws nothing")
    void theToolRefusesHisTwoCommandsToAnAgent() {
        ProjectRecord record = ProjectRecord.inMemory();
        record.command(Channel.HOST, "give_order", order("IMPORT", "/plans"));

        ToolResponse give = agentCalls(record, JSON.createObjectNode().put("action", "give_order").put("kind", "IMPORT"));
        ToolResponse withdraw = agentCalls(record, JSON.createObjectNode().put("action", "withdraw_order").put("order", "o1"));

        assertAll(
            () -> assertTrue(saidBy(give).contains("give_order is his command"), saidBy(give)),
            () -> assertTrue(saidBy(withdraw).contains("withdraw_order is his command"), saidBy(withdraw)),
            () -> assertEquals(1, record.orders().size(), "no order was entered"),
            () -> assertEquals(Order.State.WAITING, record.orders().get(0).state(), "and none withdrawn"));
    }
}
