package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;

import org.jawata.mcp.agent.Channel;
import org.jawata.mcp.learn.ProjectRecord.Answer;
import org.jawata.mcp.learn.ReleaseOrder.How;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * 28i R1.1 C2c R1: his command {@code give_order {kind: REFRESH}} gives ONE order for work that has main bring the project status up to date: a
 * second click while one waits or is in work gives no new order and says which one is there, and the report says whether one waits or runs.
 */
class RefreshOrderTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Instant GIVEN = Instant.parse("2026-12-20T10:00:00Z");
    private static final String OK = "{\"ok\":true}";
    private static final String BODY = "Bring the project status up to date. Read the plans folder ";

    @TempDir
    Path folder;

    private static ObjectNode refresh() {
        return JSON.createObjectNode().put("kind", "REFRESH");
    }

    private static List<Order> refreshesOf(ProjectRecord record) {
        return record.orders().stream().filter(order -> order.kind() == Order.Kind.REFRESH).toList();
    }

    private static String said(String orderId) {
        return "a refresh is already asked: order " + orderId;
    }

    @Test
    @DisplayName("(1) two give_order REFRESH leave one order, waiting, how VIEW, with no subject without a plans folder; the first answer is ok, the second says which order is there and changes nothing")
    void twoClicksGiveOneOrder() throws IOException {
        Path file = folder.resolve("project-control.json");
        ProjectRecord record = ProjectRecord.keptInFile(file, null);

        JsonNode first = record.command(Channel.HOST, "give_order", refresh());
        String afterTheFirst = Files.readString(file) + "\nhistory=" + record.history() + "\norders=" + record.orders();
        JsonNode second = record.command(Channel.HOST, "give_order", refresh());
        String afterTheSecond = Files.readString(file) + "\nhistory=" + record.history() + "\norders=" + record.orders();

        List<Order> refreshes = refreshesOf(record);
        assertAll(
            () -> assertEquals(OK, first.toString()),
            () -> assertEquals(1, refreshes.size()),
            () -> assertEquals(Order.State.WAITING, refreshes.get(0).state()),
            () -> assertEquals(How.VIEW, refreshes.get(0).how()),
            () -> assertEquals("", refreshes.get(0).subject(), "no plans folder, no subject"),
            () -> assertEquals("{\"ok\":true,\"said\":\"" + said(refreshes.get(0).id()) + "\"}", second.toString()),
            () -> assertEquals(afterTheFirst, afterTheSecond, "the second call changed nothing: file bytes, history, orders"));
    }

    @Test
    @DisplayName("(1b) with a plans folder in use the order's subject is the folder's text")
    void theSubjectIsThePlansFolder() throws IOException {
        Path plans = Files.createDirectories(folder.resolve("plans"));
        ProjectRecord record = ProjectRecord.keptInFile(folder.resolve("project-control.json"), null);
        assertTrue(record.usePlansFolder(Channel.HOST, plans.toString()).answer().applied());

        record.command(Channel.HOST, "give_order", refresh());

        assertEquals(record.plansFolder().orElseThrow().toString(), refreshesOf(record).get(0).subject());
    }

    @Test
    @DisplayName("(2) a subject given in the call is the order's subject; an agent's give_order REFRESH is refused as every give_order of an agent and writes nothing")
    void aGivenSubjectAndTheAgentsRefusal() throws IOException {
        Path file = folder.resolve("project-control.json");
        ProjectRecord record = ProjectRecord.keptInFile(file, null);
        String before = Files.exists(file) ? Files.readString(file) : "";
        Answer agent = record.giveOrder(Channel.BRAIN, "REFRESH", "");
        Answer sameForAnotherKind = record.giveOrder(Channel.BRAIN, "IMPORT", "");
        String afterTheAgent = Files.exists(file) ? Files.readString(file) : "";

        record.command(Channel.HOST, "give_order", refresh().put("subject", "/some/plans"));

        assertAll(
            () -> assertFalse(agent.applied()),
            () -> assertEquals(sameForAnotherKind.reason(), agent.reason(), "the host-only sentence"),
            () -> assertEquals(before, afterTheAgent, "nothing written"),
            () -> assertEquals("/some/plans", refreshesOf(record).get(0).subject()),
            () -> assertEquals(1, record.history().size()));
    }

    @Test
    @DisplayName("(3) refreshAsked is empty with no refresh, present while one waits and while it is in work, empty once it is done or ended")
    void refreshAskedOfTheList() {
        OrderList list = new OrderList();
        assertTrue(list.refreshAsked().isEmpty(), "before");
        list.add(Order.waiting("o1", Order.Kind.IMPORT, "", How.VIEW, GIVEN));
        assertTrue(list.refreshAsked().isEmpty(), "an order of another kind is no refresh");
        Order waiting = Order.waiting("o2", Order.Kind.REFRESH, "", How.VIEW, GIVEN);
        list.add(waiting);
        Order inWork = waiting.handedOn(GIVEN);
        Order done = inWork.done(GIVEN);
        Order withdrawn = waiting.withdrawn(GIVEN);
        assertAll(
            () -> assertEquals("o2", list.refreshAsked().orElseThrow().id(), "while it waits"),
            () -> {
                list.set(1, inWork);
                assertEquals("o2", list.refreshAsked().orElseThrow().id(), "while it is in work");
            },
            () -> {
                list.set(1, done);
                assertTrue(list.refreshAsked().isEmpty(), "after it is done");
            },
            () -> {
                list.set(1, withdrawn);
                assertTrue(list.refreshAsked().isEmpty(), "after it was withdrawn");
            });
    }

    @Test
    @DisplayName("(3b) a second give_order REFRESH is answered as there while the order waits and while it is in work; after done, and after a withdrawal, a give_order REFRESH makes a new order")
    void aNewOrderOnlyWhenNoneIsAsked() {
        ProjectRecord record = ProjectRecord.inMemory();
        record.command(Channel.HOST, "give_order", refresh());
        JsonNode whileWaiting = record.command(Channel.HOST, "give_order", refresh());
        Order handed = record.handOnTheNextOrder().orElseThrow();
        JsonNode whileInWork = record.command(Channel.HOST, "give_order", refresh());
        int count = record.orders().size();
        assertTrue(record.orderDone(handed.id()).applied());
        JsonNode afterDone = record.command(Channel.HOST, "give_order", refresh());
        String secondId = record.orders().get(record.orders().size() - 1).id();
        assertTrue(record.withdrawOrder(Channel.HOST, secondId).applied(), "the CONTROL: a waiting order is withdrawn");
        JsonNode afterWithdrawn = record.command(Channel.HOST, "give_order", refresh());

        assertAll(
            () -> assertEquals(said(handed.id()), whileWaiting.path("said").asText()),
            () -> assertEquals(said(handed.id()), whileInWork.path("said").asText()),
            () -> assertEquals(1, count, "no order was added by the two repeated calls"),
            () -> assertEquals(OK, afterDone.toString(), "a new order, not answered as already there"),
            () -> assertEquals(OK, afterWithdrawn.toString(), "a new order after the withdrawal"),
            () -> assertEquals(3, refreshesOf(record).size()));
    }

    @Test
    @DisplayName("(4) the report's refresh is null before, waiting after the first give, running after the hand-on, null after order_done; orders[] shows the order with its words and withdrawable as for other kinds")
    void theReportSaysWaitingThenRunningThenNull() {
        ProjectRecord record = ProjectRecord.inMemory();
        JsonNode before = ProjectSnapshot.of(record).path("refresh");
        record.command(Channel.HOST, "give_order", refresh());
        String id = record.orders().get(0).id();
        JsonNode waiting = ProjectSnapshot.of(record);
        record.handOnTheNextOrder();
        JsonNode running = ProjectSnapshot.of(record).path("refresh");
        record.orderDone(id);
        JsonNode after = ProjectSnapshot.of(record).path("refresh");
        JsonNode row = waiting.path("orders").get(0);

        assertAll(
            () -> assertTrue(before.isNull(), "before: JSON null, not missing: " + before),
            () -> assertEquals(id, waiting.path("refresh").path("order").asText()),
            () -> assertEquals("waiting", waiting.path("refresh").path("state").asText()),
            () -> assertEquals(id, running.path("order").asText()),
            () -> assertEquals("running", running.path("state").asText()),
            () -> assertTrue(after.isNull(), "after order_done: " + after),
            () -> assertEquals("REFRESH", row.path("kind").asText()),
            () -> assertEquals(record.orders().get(0).words(), row.path("words").asText()),
            () -> assertTrue(row.path("withdrawable").asBoolean()));
    }

    @Test
    @DisplayName("(5) the words of a REFRESH order are the words of the kind with the plans folder named, then the order_done sentence; the report's orderWords.REFRESH is Kind.REFRESH.words(folder text or empty)")
    void theWordsOfTheKind() {
        ProjectRecord record = ProjectRecord.inMemory();
        record.command(Channel.HOST, "give_order", refresh().put("subject", "/the/plans"));
        Order order = record.orders().get(0);
        String words = Order.Kind.REFRESH.words("/the/plans");

        JsonNode snapshot = ProjectSnapshot.of(record);

        assertAll(
            () -> assertTrue(words.startsWith(BODY + "/the/plans, "), words),
            () -> assertEquals(words + " When this is done, call the project tool (action order_done, order = " + order.id() + ").", order.words()),
            () -> assertTrue(Order.Kind.REFRESH.words("").startsWith(BODY + "of this project, "), "no subject names the project's folder"),
            () -> assertEquals(Order.Kind.REFRESH.words(record.plansFolder().map(Object::toString).orElse("")),
                snapshot.path("orderWords").path("REFRESH").asText()));
    }

    @Test
    @DisplayName("(6) a waiting REFRESH order with an order for work in work before it says so, as any kind does")
    void aRefreshWaitsBehindAnOrderInWork() {
        ProjectRecord record = ProjectRecord.inMemory();
        assertTrue(record.giveOrder(Channel.HOST, "IMPORT", "plans").applied());
        record.command(Channel.HOST, "give_order", refresh());
        String refreshId = record.orders().get(1).id();
        assertTrue(record.handOnTheNextOrder().isPresent(), "the import is in work");

        JsonNode snapshot = ProjectSnapshot.of(record, new ProjectSnapshot.RunBlock("chat-1", false, "team", false));

        JsonNode row = snapshot.path("orders").get(1);
        assertAll(
            () -> assertEquals(refreshId, row.path("id").asText()),
            () -> assertEquals(ProjectSnapshot.AN_ORDER_IS_IN_WORK_BEFORE_IT, row.path("waits").asText()),
            () -> assertEquals("waiting", snapshot.path("refresh").path("state").asText()));
    }

    @Test
    @DisplayName("(7) a REFRESH order survives the file round trip with its kind and state")
    void aRefreshOrderIsKeptInTheFile() {
        Path file = folder.resolve("project-control.json");
        ProjectRecord first = ProjectRecord.keptInFile(file, null);
        first.command(Channel.HOST, "give_order", refresh());

        List<Order> found = ProjectRecord.keptInFile(file, null).orders();

        assertAll(
            () -> assertEquals(1, found.size()),
            () -> assertEquals(Order.Kind.REFRESH, found.get(0).kind()),
            () -> assertEquals(Order.State.WAITING, found.get(0).state()));
    }
}
