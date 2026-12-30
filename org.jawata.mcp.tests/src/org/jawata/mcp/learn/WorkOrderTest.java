package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.jawata.mcp.agent.Channel;
import org.jawata.mcp.learn.Order.Kind;
import org.jawata.mcp.learn.ProjectRecord.Answer;
import org.jawata.mcp.learn.ProjectRecord.CommandEntry;
import org.jawata.mcp.learn.ProjectRecord.Phase;
import org.jawata.mcp.learn.ProjectRecord.Sprint;
import org.jawata.mcp.learn.ReleaseOrder.How;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * The life of an order for work in the record (28i R1.1 B2 cut, step E5b): it waits, is handed on and is then in work, and its agent says
 * that it is done; the engine does not hand on again an order it finds in work at its start; each kind owns the sentence its agent is
 * given; an order of the kind RELEASE is his order to release; and the record's file keeps an order for work whole.
 */
class WorkOrderTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Instant GIVEN = Instant.parse("2026-12-16T08:00:00Z");

    @TempDir
    Path folder;

    private static ObjectNode order(String kind, String subject) {
        return JSON.createObjectNode().put("kind", kind).put("subject", subject);
    }

    @Test
    @DisplayName("the oldest waiting order is handed on and is then in work; while it is in work no other is handed on; when it is done the next is; with none waiting nothing is handed on")
    void theOldestWaitingOrderIsHandedOn() {
        ProjectRecord record = ProjectRecord.inMemory();
        record.addSprint("28h").addStage("W1", "", "a stage", "from the plan", "", false, "");
        record.command(Channel.HOST, "give_order", order("STARTUP_DOCUMENT", ""));
        record.command(Channel.HOST, "give_order", order("PHASES", "28h"));

        Optional<Order> first = record.handOnTheNextOrder();
        Optional<Order> whileTheFirstIsInWork = record.handOnTheNextOrder();
        boolean done = record.orderDone("o1").applied();
        Optional<Order> second = record.handOnTheNextOrder();
        Optional<Order> none = record.handOnTheNextOrder();
        List<CommandEntry> handed = record.history().stream().filter(entry -> entry.name().equals("order handed on")).toList();

        assertAll(
            () -> assertEquals("o1", first.orElseThrow().id()),
            () -> assertEquals(Order.State.OPEN, first.orElseThrow().state()),
            () -> assertNotNull(first.orElseThrow().handedAt()),
            () -> assertTrue(whileTheFirstIsInWork.isEmpty(), "one order for work is in work at a time"),
            () -> assertTrue(done, "the CONTROL: the first order's agent said it is done"),
            () -> assertEquals("o2", second.orElseThrow().id()),
            () -> assertTrue(none.isEmpty(), "no order waits any more"),
            () -> assertEquals(List.of(Order.State.USED, Order.State.OPEN), record.orders().stream().map(Order::state).toList()),
            () -> assertEquals(2, handed.size(), "each hand-on is in the history, and the empty calls are not"),
            () -> assertEquals(JSON.createObjectNode().put("order", "o1"), handed.get(0).arguments()));
    }

    @Test
    @DisplayName("an agent ends the order it was handed: it is done, with the time, once in the history as an agent's call; a second call is refused")
    void anAgentEndsTheOrderItWasHanded() {
        ProjectRecord record = ProjectRecord.inMemory();
        record.command(Channel.HOST, "give_order", order("IMPORT", "/plans"));
        record.handOnTheNextOrder();

        Answer done = record.orderDone("o1");
        Answer again = record.orderDone("o1");
        Order order = record.orders().get(0);
        List<CommandEntry> recorded = record.history().stream().filter(entry -> entry.name().equals("order_done")).toList();

        assertAll(
            () -> assertTrue(done.applied(), done.reason()),
            () -> assertEquals(Order.State.USED, order.state()),
            () -> assertNotNull(order.endedAt()),
            () -> assertEquals("", order.reason()),
            () -> assertEquals(1, recorded.size()),
            () -> assertEquals("BRAIN", recorded.get(0).channel(), "an agent's call, not his"),
            () -> assertEquals(JSON.createObjectNode().put("order", "o1"), recorded.get(0).arguments()),
            () -> assertFalse(again.applied()),
            () -> assertEquals("order o1 is used: order_done ends an order that is in work", again.reason()));
    }

    @Test
    @DisplayName("after a restart a waiting order still waits and is the one handed on; one that was in work is ended with its reason, kept in the file, and not handed on again; an order to release is as it was")
    void afterARestart() throws IOException {
        Path file = folder.resolve("project-control.json");
        ProjectRecord first = ProjectRecord.keptInFile(file, null);
        first.command(Channel.HOST, "give_order", order("IMPORT", "/plans"));
        Optional<Order> inWork = first.handOnTheNextOrder();
        first.command(Channel.HOST, "give_order", order("STARTUP_DOCUMENT", ""));
        boolean released = first.openReleaseOrder(Channel.HOST, "v1", How.VIEW, GIVEN).applied();

        ProjectRecord restarted = ProjectRecord.keptInFile(file, null);
        List<Order> found = restarted.orders();
        Optional<Order> handed = restarted.handOnTheNextOrder();
        Order keptInTheFile = ProjectRecord.keptInFile(file, null).orders().get(0);

        assertAll(
            () -> assertTrue(released, "the CONTROL: an order to release was given"),
            () -> assertEquals("o1", inWork.orElseThrow().id(), "the CONTROL: the import was in work when the engine ended"),
            () -> assertEquals(List.of(Order.State.ENDED, Order.State.WAITING, Order.State.OPEN), found.stream().map(Order::state).toList()),
            () -> assertEquals("the engine restarted while it was in work; give it again", found.get(0).reason()),
            () -> assertNotNull(found.get(0).endedAt()),
            () -> assertEquals(inWork.orElseThrow().handedAt(), found.get(0).handedAt(), "when it was handed on is kept"),
            () -> assertEquals(Kind.RELEASE, found.get(2).kind(), "the order to release is in work as before"),
            () -> assertEquals("o2", handed.orElseThrow().id(), "the waiting order is handed on, the ended one never again"),
            () -> assertEquals(Order.State.ENDED, keptInTheFile.state()),
            () -> assertEquals(Order.RESTARTED, keptInTheFile.reason(), "the reason is kept in the file"));
    }

    @Test
    @DisplayName("an order of the kind phases is worked by cutting phases: they are written, no stage is marked, and the order is done; that no run starts is shown over the chat's connection in AcpServerOrderHandOnTest")
    void anOrderForPhasesWritesPhasesAndStartsNoRun() {
        ProjectRecord record = ProjectRecord.inMemory();
        Sprint sprint = record.addSprint("28h");
        sprint.addStage("W1", "", "a stage", "from the plan", "", false, "");
        record.command(Channel.HOST, "give_order", order("PHASES", "28h"));
        Order handed = record.handOnTheNextOrder().orElseThrow();

        boolean cut = sprint.addPhase("2e", "") && sprint.addPhase("2f", "");
        Answer done = record.orderDone(handed.id());

        assertAll(
            () -> assertTrue(handed.words().startsWith("Cut sprint 28h into phases with me."), handed.words()),
            () -> assertTrue(handed.words().endsWith("When this is done, call the project tool (action order_done, order = o1)."), handed.words()),
            () -> assertTrue(cut, "the CONTROL: the agent's two phase_add calls"),
            () -> assertTrue(done.applied(), done.reason()),
            () -> assertEquals(List.of("2e", "2f"), sprint.phases().stream().map(Phase::name).toList()),
            () -> assertFalse(sprint.stage("W1").orElseThrow().toDo().marked(), "nothing is marked"),
            () -> assertEquals(Order.State.USED, record.orders().get(0).state()));
    }

    @Test
    @DisplayName("each kind owns the sentence its agent is given, with what the order is about in it; an order for work adds how the agent says it is done, an order to release does not")
    void eachKindOwnsItsWords() {
        String startUp = "Write a start-up document with me: ask me what the project is to do and which sprints it needs, write the document, then cut it"
            + " into sprints with the project tool (action sprint_add, startupDocument = the path of the document), one call for each sprint it names.";

        assertAll(
            () -> assertEquals("release v4.6.42", Kind.RELEASE.words("v4.6.42")),
            () -> assertEquals("release", Kind.RELEASE.words("")),
            () -> assertTrue(Kind.IMPORT.words("/plans").startsWith("Import starts the record fresh: every sprint, plan and order in it is replaced by what the plans folder holds,"
                + " and a backup copy of the record is kept beside it. "), Kind.IMPORT.words("/plans")),
            () -> assertTrue(Kind.IMPORT.words("/plans").contains("Import the existing sprints of this project: list every sprint not marked finished in the plans"
                + " folder /plans that holds a working document"), Kind.IMPORT.words("/plans")),
            () -> assertTrue(Kind.IMPORT.words("").contains("in the plans folder that holds a working document"), Kind.IMPORT.words("")),
            () -> assertEquals(startUp, Kind.STARTUP_DOCUMENT.words("")),
            () -> assertTrue(Kind.PHASES.words("28h").contains("(action phase_add, sprint = 28h), and put each stage into its phase with the project tool"
                + " (action stage_place, sprint = 28h, stage, phase). Enter no stage, mark nothing and start no work."),
                Kind.PHASES.words("28h")),
            () -> assertEquals(startUp + " When this is done, call the project tool (action order_done, order = o4).",
                Order.waiting("o4", Kind.STARTUP_DOCUMENT, "", How.VIEW, GIVEN).words()),
            () -> assertEquals("release v4.6.42",
                Order.ofRelease("o1", new ReleaseOrder("28i", "1.4", "v4.6.42", GIVEN, How.VIEW, ReleaseOrder.State.OPEN)).words()),
            () -> assertEquals(Optional.of(Kind.PHASES), Kind.named("PHASES")),
            () -> assertEquals(Optional.empty(), Kind.named("phases"), "the exact name"));
    }

    @Test
    @DisplayName("give_order with the kind RELEASE opens his order to release as his typed word does: open at once and never waiting; the engine's hand-on tells its agent, once")
    void anOrderOfTheKindReleaseIsHisOrderToRelease() {
        ProjectRecord record = ProjectRecord.inMemory();

        JsonNode given = record.command(Channel.HOST, "give_order", order("RELEASE", "v4.6.42"));
        JsonNode again = record.command(Channel.HOST, "give_order", order("RELEASE", "v4.6.42"));
        ReleaseOrder release = record.releaseOrder().orElseThrow();
        Order beforeTheHandOn = record.orders().get(0);
        Optional<Order> handed = record.handOnTheNextOrder();
        Optional<Order> handedAgain = record.handOnTheNextOrder();

        assertAll(
            () -> assertTrue(beforeTheHandOn.needsHandOn(), "given from the page, its agent has not been told yet"),
            () -> assertEquals("o1", handed.orElseThrow().id()),
            () -> assertNotNull(handed.orElseThrow().handedAt()),
            () -> assertEquals(Order.State.OPEN, handed.orElseThrow().state(), "the hand-on leaves the order to release open"),
            () -> assertTrue(handedAgain.isEmpty(), "it is handed on once"),
            () -> assertTrue(given.path("ok").asBoolean(), given.toString()),
            () -> assertEquals(ReleaseOrder.State.OPEN, release.state()),
            () -> assertEquals("v4.6.42", release.releaseStage()),
            () -> assertEquals(How.VIEW, release.how()),
            () -> assertEquals(1, record.orders().size()),
            () -> assertEquals(Kind.RELEASE, record.orders().get(0).kind()),
            () -> assertEquals(Order.State.OPEN, record.orders().get(0).state()),
            () -> assertEquals(List.of("release order given", "order handed on"), record.history().stream().map(CommandEntry::name).toList(),
                "the entry his typed word leaves, then the engine's hand-on"),
            () -> assertEquals("a release order is already open", again.path("refused").asText()));
    }

    @Test
    @DisplayName("an order to release moves only with its release order: handing it on, ending it or calling it done as work is refused by the order itself")
    void anOrderToReleaseMovesOnlyWithItsReleaseOrder() {
        // his typed word: handed on by his own message (since 28i R1.1 A1 an order from the page is built awaiting its one hand-on, which is not refused)
        Order release = Order.ofRelease("o1", new ReleaseOrder("28i", "1.4", "v4.6.42", GIVEN, How.TYPED_WORD, ReleaseOrder.State.OPEN));

        assertAll(
            () -> assertThrows(IllegalStateException.class, () -> release.handedOn(GIVEN)),
            () -> assertThrows(IllegalStateException.class, () -> release.done(GIVEN)),
            () -> assertThrows(IllegalStateException.class, () -> release.ended(GIVEN, Order.WITHDRAWN)),
            () -> assertEquals(release, release.afterARestart(GIVEN), "a restart leaves an order to release as it was"));
    }

    @Test
    @DisplayName("the record's file keeps an order for work whole: when it was handed on, when it ended and why; such an order has no release detail in the file")
    void theFileKeepsAnOrderForWork() throws IOException {
        Path file = folder.resolve("project-control.json");
        ProjectRecord first = ProjectRecord.keptInFile(file, null);
        first.command(Channel.HOST, "give_order", order("IMPORT", "/plans"));
        first.handOnTheNextOrder();
        first.command(Channel.HOST, "give_order", order("STARTUP_DOCUMENT", ""));
        boolean done = first.orderDone("o1").applied();
        boolean withdrawn = first.withdrawOrder(Channel.HOST, "o2").applied();

        JsonNode stored = JSON.readTree(Files.readAllBytes(file)).path("orders");
        List<Order> back = ProjectRecord.keptInFile(file, null).orders();

        assertAll(
            () -> assertTrue(done && withdrawn, "the CONTROL: the first order was done and the second withdrawn"),
            () -> assertEquals(first.orders(), back, "both orders read back equal"),
            () -> assertEquals("USED", stored.path(0).path("state").asText()),
            () -> assertTrue(stored.path(0).hasNonNull("handedAt") && stored.path(0).hasNonNull("endedAt"), stored.path(0).toString()),
            () -> assertEquals("withdrawn by him", stored.path(1).path("reason").asText()),
            () -> assertFalse(stored.path(1).has("handedAt"), "an order that was never handed on says no time for it"),
            () -> assertFalse(stored.path(0).has("release") || stored.path(1).has("release"), "an order for work has no release detail"));
    }

    @Test
    @DisplayName("28i R1.1 A1: an order to release given from the page is written once: the file the publisher is handed already says that nobody told its agent, and the file is not written again after it")
    void anOrderToReleaseFromThePageIsWrittenOnce() throws IOException {
        Path file = folder.resolve("project-control.json");
        ProjectRecord record = ProjectRecord.keptInFile(file, null);
        List<JsonNode> published = new java.util.ArrayList<>();
        record.publishTo((recordFile, message) -> {
            try {
                published.add(JSON.readTree(Files.readAllBytes(recordFile)).path("orders"));
            } catch (IOException unreadable) {
                throw new java.io.UncheckedIOException(unreadable);
            }
            return new RecordPublisher.PushState(RecordPublisher.PUSHED, "", "");
        });

        JsonNode given = record.command(Channel.HOST, "give_order", order("RELEASE", "v4.6.42"));
        JsonNode kept = JSON.readTree(Files.readAllBytes(file)).path("orders");

        assertAll(
            () -> assertTrue(given.path("ok").asBoolean(), given.toString()),
            () -> assertEquals(1, published.size(), "the order is published once"),
            () -> assertFalse(published.isEmpty() || published.get(0).path(0).hasNonNull("handedAt"),
                "the published file says the order was handed on although nobody told its agent: " + published),
            () -> assertEquals(kept, published.isEmpty() ? null : published.get(0), "the file was written again after it was published"),
            () -> assertTrue(record.orders().get(0).needsHandOn(), "the CONTROL: the engine's hand-on still owes main the release word"));
    }
}
