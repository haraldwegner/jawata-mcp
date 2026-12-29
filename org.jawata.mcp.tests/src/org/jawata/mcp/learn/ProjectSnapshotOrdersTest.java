package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import org.jawata.mcp.agent.Channel;
import org.jawata.mcp.learn.ProjectSnapshot.RunBlock;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * The orders of the record in the snapshot (28i R1.1 B2 cut, step E10, second part): one row for each order, oldest first, with the words
 * {@link Order#words()} gives, why an order that waits does not run now, and whether he can withdraw it.
 */
class ProjectSnapshotOrdersTest {

    private static final Instant AT = Instant.parse("2026-12-12T10:00:00Z");

    private static JsonNode rowOf(JsonNode snapshot, String id) {
        for (JsonNode row : snapshot.path("orders")) {
            if (row.path("id").asText().equals(id)) {
                return row;
            }
        }
        throw new AssertionError("no order " + id + " in " + snapshot.path("orders"));
    }

    private static ProjectRecord recordWithTwoWaitingOrders() {
        ProjectRecord record = ProjectRecord.inMemory();
        record.addSprint("28h");
        assertTrue(record.giveOrder(Channel.HOST, "STARTUP_DOCUMENT", "").applied());
        assertTrue(record.giveOrder(Channel.HOST, "PHASES", "28h").applied());
        return record;
    }

    @Test
    @DisplayName("(1) an order of each kind has a row, in the record's order, whose words are what Order#words gives and whose kind and state are the enum names")
    void everyKindHasItsRow() {
        ProjectRecord record = ProjectRecord.inMemory();
        record.addSprint("28h");
        assertTrue(record.giveOrder(Channel.HOST, "IMPORT", "plans").applied());
        assertTrue(record.giveOrder(Channel.HOST, "STARTUP_DOCUMENT", "").applied());
        assertTrue(record.giveOrder(Channel.HOST, "PHASES", "28h").applied());
        assertTrue(record.openReleaseOrder(Channel.HOST, "", org.jawata.mcp.learn.ReleaseOrder.How.TYPED_WORD, AT).applied());

        JsonNode snapshot = ProjectSnapshot.of(record);

        List<Order> held = record.orders();
        List<String> ids = new ArrayList<>();
        snapshot.path("orders").forEach(row -> ids.add(row.path("id").asText()));
        List<String> expectedIds = held.stream().map(Order::id).toList();
        List<org.junit.jupiter.api.function.Executable> each = new ArrayList<>();
        each.add(() -> assertEquals(4, held.size(), "an order of each kind"));
        each.add(() -> assertEquals(expectedIds, ids, "one row for each order, oldest first"));
        for (Order order : held) {
            each.add(() -> assertEquals(order.words(), rowOf(snapshot, order.id()).path("words").asText(), order.id()));
            each.add(() -> assertEquals(order.kind().name(), rowOf(snapshot, order.id()).path("kind").asText(), order.id()));
            each.add(() -> assertEquals(order.state().name(), rowOf(snapshot, order.id()).path("state").asText(), order.id()));
        }
        assertAll(each);
    }

    @Test
    @DisplayName("(2) a waiting order with no chat open says no chat is open, and the text is the constant")
    void noChatIsOpen() {
        ProjectRecord record = recordWithTwoWaitingOrders();
        String first = record.orders().get(0).id();

        JsonNode snapshot = ProjectSnapshot.of(record, new RunBlock(null, false, "team"));

        assertAll(
            () -> assertEquals(ProjectSnapshot.NO_CHAT_IS_OPEN, rowOf(snapshot, first).path("waits").asText()),
            () -> assertEquals("no chat is open", ProjectSnapshot.NO_CHAT_IS_OPEN, "the one test that pins the text"));
    }

    @Test
    @DisplayName("(3) a waiting order with a chat open and a turn running says a turn runs")
    void aTurnRuns() {
        ProjectRecord record = recordWithTwoWaitingOrders();
        String first = record.orders().get(0).id();

        JsonNode snapshot = ProjectSnapshot.of(record, new RunBlock("chat-1", false, "team", true));

        assertAll(
            () -> assertEquals(ProjectSnapshot.A_TURN_RUNS, rowOf(snapshot, first).path("waits").asText()),
            () -> assertEquals("a turn runs", ProjectSnapshot.A_TURN_RUNS, "the one test that pins the text"));
    }

    @Test
    @DisplayName("(4) a waiting order with a chat open, no turn running and an order in work before it says an order is in work before it")
    void anOrderIsInWorkBeforeIt() {
        ProjectRecord record = recordWithTwoWaitingOrders();
        String first = record.orders().get(0).id();
        String second = record.orders().get(1).id();
        assertTrue(record.handOnTheNextOrder().isPresent(), "the first order is handed on and is in work");

        JsonNode snapshot = ProjectSnapshot.of(record, new RunBlock("chat-1", false, "team", false));

        assertAll(
            () -> assertEquals(Order.State.OPEN.name(), rowOf(snapshot, first).path("state").asText()),
            () -> assertEquals("", rowOf(snapshot, first).path("waits").asText(), "an order in work does not wait"),
            () -> assertEquals(ProjectSnapshot.AN_ORDER_IS_IN_WORK_BEFORE_IT, rowOf(snapshot, second).path("waits").asText()),
            () -> assertEquals("an order is in work before it", ProjectSnapshot.AN_ORDER_IS_IN_WORK_BEFORE_IT, "the one test that pins the text"));
    }

    @Test
    @DisplayName("(5) a waiting order with a chat open, no turn running and nothing in work before it has waits empty; an order that is not waiting has waits empty")
    void nothingHoldsItBack() {
        ProjectRecord record = recordWithTwoWaitingOrders();
        String first = record.orders().get(0).id();

        JsonNode idle = ProjectSnapshot.of(record, new RunBlock("chat-1", false, "team", false));

        assertEquals("", rowOf(idle, first).path("waits").asText(), "nothing holds the first waiting order back");
        record.handOnTheNextOrder();
        record.orderDone(first);
        JsonNode afterwards = ProjectSnapshot.of(record, new RunBlock(null, false, "team", true));

        assertAll(
            () -> assertEquals(Order.State.USED.name(), rowOf(afterwards, first).path("state").asText()),
            () -> assertEquals("", rowOf(afterwards, first).path("waits").asText(), "a used order does not wait, whatever the run block says"));
    }

    @Test
    @DisplayName("(6) withdrawable is true for a waiting order and false for a used order and for an order the record refuses to withdraw, each as notWithdrawable says")
    void withdrawableFollowsTheRecord() {
        ProjectRecord record = recordWithTwoWaitingOrders();
        String first = record.orders().get(0).id();
        String second = record.orders().get(1).id();
        record.handOnTheNextOrder();
        record.orderDone(first);
        assertTrue(record.openReleaseOrder(Channel.HOST, "", org.jawata.mcp.learn.ReleaseOrder.How.TYPED_WORD, AT).applied());

        JsonNode snapshot = ProjectSnapshot.of(record);

        List<org.junit.jupiter.api.function.Executable> each = new ArrayList<>();
        for (Order order : record.orders()) {
            each.add(() -> assertEquals(order.notWithdrawable().isEmpty(), rowOf(snapshot, order.id()).path("withdrawable").asBoolean(), order.id()));
        }
        each.add(() -> assertTrue(rowOf(snapshot, second).path("withdrawable").asBoolean(), "a waiting order is withdrawn"));
        each.add(() -> assertEquals(false, rowOf(snapshot, first).path("withdrawable").asBoolean(), "a used order is not"));
        assertAll(each);
    }
}
