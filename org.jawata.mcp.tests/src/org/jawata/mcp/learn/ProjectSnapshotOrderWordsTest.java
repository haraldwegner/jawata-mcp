package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import org.jawata.mcp.agent.Channel;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * The words the snapshot carries for the orders (E10d): the subject of each order row, and the key {@code orderWords} with the words each kind
 * of order gets before any order exists. Every expected sentence is read from {@link Order.Kind#words} by calling the member, never typed here.
 */
class ProjectSnapshotOrderWordsTest {

    private static final Instant AT = Instant.parse("2026-12-12T10:00:00Z");

    @Test
    @DisplayName("(1) the snapshot of an empty record has orderWords with IMPORT, STARTUP_DOCUMENT and RELEASE as the words with no subject, and an empty PHASES list")
    void emptyRecordHasTheWordsOfEachKind() {
        JsonNode words = ProjectSnapshot.of(ProjectRecord.inMemory()).path("orderWords");

        assertEquals(7, words.size(), "exactly seven keys, CUT_AGAIN among them");
        assertEquals(Order.Kind.REFRESH.words(""), words.path("REFRESH").asText(), "REFRESH");
        assertEquals(Order.Kind.IMPORT.words(""), words.path("IMPORT").asText(), "IMPORT");
        assertEquals(Order.Kind.STARTUP_DOCUMENT.words(""), words.path("STARTUP_DOCUMENT").asText(), "STARTUP_DOCUMENT");
        assertEquals(Order.Kind.RELEASE.words(""), words.path("RELEASE").asText(), "RELEASE");
        assertTrue(words.path("PHASES").isArray() && words.path("PHASES").isEmpty(), "PHASES is an empty array");
    }

    @Test
    @DisplayName("(2) PHASES gives one row per sprint the record holds, in the record's order, with the words Order.Kind.PHASES gives for that sprint's name")
    void phasesHasARowForEverySprint() {
        ProjectRecord record = ProjectRecord.inMemory();
        record.addSprint("28a").addStage("1", "", "One", "from the plan", "", false, "");
        assertTrue(record.addSprint("28b").addPhase("2e", ""), "28b cuts phase 2e");
        record.addSprint("28c");
        assertTrue(record.closeSprint(Channel.HOST, "28c").applied(), "28c is closed");
        assertTrue(record.found("28d", ProjectRecord.Documents.none(), List.of(), List.of(), List.of(), List.of(), null, null, null).applied(), "28d is found");
        List<String> names = new ArrayList<>();
        record.sprints().forEach(sprint -> names.add(sprint.name()));

        JsonNode snapshot = ProjectSnapshot.of(record);
        JsonNode phases = snapshot.path("orderWords").path("PHASES");
        assertTrue(snapshot.path("notInTheRecordYet").toString().contains("28d"), "the found sprint 28d is set aside in notInTheRecordYet");

        assertEquals(names.size(), phases.size(), "one row for each sprint the record holds");
        for (int at = 0; at < names.size(); at++) {
            JsonNode row = phases.get(at);
            assertEquals(names.get(at), row.path("sprint").asText(), "sprint, row " + at);
            assertEquals(Order.Kind.PHASES.words(names.get(at)), row.path("words").asText(), "words, row " + at);
        }
    }

    @Test
    @DisplayName("(3) giving an order does not change the three words of orderWords that the empty record has")
    void givingAnOrderLeavesTheWordsAlone() {
        JsonNode before = ProjectSnapshot.of(ProjectRecord.inMemory()).path("orderWords");
        ProjectRecord record = ProjectRecord.inMemory();
        assertTrue(record.giveOrder(Channel.HOST, "IMPORT", "plans").applied());

        JsonNode after = ProjectSnapshot.of(record).path("orderWords");

        assertEquals(Order.Kind.IMPORT.words(""), before.path("IMPORT").asText(), "IMPORT before");
        assertEquals(Order.Kind.IMPORT.words(""), after.path("IMPORT").asText(), "IMPORT after");
        assertEquals(Order.Kind.STARTUP_DOCUMENT.words(""), before.path("STARTUP_DOCUMENT").asText(), "STARTUP_DOCUMENT before");
        assertEquals(Order.Kind.STARTUP_DOCUMENT.words(""), after.path("STARTUP_DOCUMENT").asText(), "STARTUP_DOCUMENT after");
        assertEquals(Order.Kind.RELEASE.words(""), before.path("RELEASE").asText(), "RELEASE before");
        assertEquals(Order.Kind.RELEASE.words(""), after.path("RELEASE").asText(), "RELEASE after");
    }

    @Test
    @DisplayName("(4) each order row carries its subject: the sprint of a PHASES order, the tag of a RELEASE order, and a JSON null when the subject is empty; its words equal Order#words")
    void orderRowsCarrySubjectAndWords() {
        ProjectRecord record = ProjectRecord.inMemory();
        record.addSprint("28k");
        assertTrue(record.giveOrder(Channel.HOST, "IMPORT", "").applied(), "the Import is given first: it is refused while another order is open");
        assertTrue(record.giveOrder(Channel.HOST, "PHASES", "28k").applied());
        assertTrue(record.giveOrder(Channel.HOST, "STARTUP_DOCUMENT", "").applied());
        assertTrue(record.openReleaseOrder(Channel.HOST, "v1.0", ReleaseOrder.How.TYPED_WORD, AT).applied());

        JsonNode rows = ProjectSnapshot.of(record).path("orders");
        List<Order> held = record.orders();

        assertEquals(held.size(), rows.size(), "one row for each order");
        assertEquals("28k", rows.get(1).path("subject").asText(), "PHASES subject is its sprint");
        assertTrue(rows.get(0).path("subject").isNull(), "IMPORT with no subject: JSON null");
        assertTrue(rows.get(2).path("subject").isNull(), "STARTUP_DOCUMENT with no subject: JSON null");
        assertEquals("v1.0", rows.get(3).path("subject").asText(), "RELEASE subject is its tag");
        for (int at = 0; at < held.size(); at++) {
            assertEquals(held.get(at).words(), rows.get(at).path("words").asText(), "words of " + held.get(at).id());
        }
    }
}
