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
import java.util.Map;
import java.util.Optional;

import org.jawata.mcp.agent.Channel;
import org.jawata.mcp.learn.ReleaseOrder.How;
import org.jawata.mcp.learn.ReleaseOrder.State;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * The record's one list of orders in its file (28i R1.1 B2 cut, step E5a): every order is written under the key {@code orders}, an order
 * to release as the envelope (id, kind, subject, given, how, state) around its release detail. A file an engine up to 4.6.41 wrote, with
 * the orders to release under {@code givenOrders}, and a file of the older shape still, with one order under {@code releaseOrder}, restore
 * to the same orders and are written in the new shape at the next save.
 */
class ProjectRecordOrdersFileTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    /** As an engine up to 4.6.41 wrote it: two orders to release, the first used with its green gate and published repository, the second open and bound to no stage. */
    private static final String WITH_GIVEN_ORDERS = """
        {"sprints":[{"name":"28i","standing":"OPEN","phases":{},"stages":[]}],
         "history":[],
         "givenOrders":[
          {"sprint":"28i","stage":"1.4","releaseStage":"v4.6.40","given":"2026-12-01T10:00:00Z","how":"TYPED_WORD","state":"USED",
           "gateGreenAt":"abc123","usedAt":"2026-12-01T11:00:00Z","published":["/repos/a"],"gateGreen":{"/repos/a":"abc123"}},
          {"sprint":"","stage":"","releaseStage":"","given":"2026-12-02T10:00:00Z","how":"VIEW","state":"OPEN","gateGreenAt":""}]}
        """;

    /** The older shape still: the one order the record held, under the key releaseOrder. */
    private static final String WITH_ONE_RELEASE_ORDER = """
        {"sprints":[{"name":"28i","standing":"OPEN","phases":{},"stages":[]}],
         "history":[],
         "releaseOrder":{"releaseStage":"r1","given":"2026-11-30T09:00:00Z","how":"VIEW","state":"OPEN"}}
        """;

    @TempDir
    Path folder;

    @Test
    @DisplayName("a file with the old givenOrders restores the same two orders to release; the next save writes them under orders, each an envelope around its release detail, and that file reads back equal")
    void aFileWithTheOldGivenOrdersRestoresTheSameOrders() throws IOException {
        Path file = folder.resolve("project-control.json");
        Files.writeString(file, WITH_GIVEN_ORDERS);
        ReleaseOrder used = new ReleaseOrder("28i", "1.4", "v4.6.40", Instant.parse("2026-12-01T10:00:00Z"), How.TYPED_WORD, State.USED, "abc123",
            List.of("/repos/a"), Map.of("/repos/a", "abc123"), Instant.parse("2026-12-01T11:00:00Z"));
        ReleaseOrder open = new ReleaseOrder("", "", "", Instant.parse("2026-12-02T10:00:00Z"), How.VIEW, State.OPEN);

        ProjectRecord record = ProjectRecord.keptInFile(file, null);
        List<ReleaseOrder> read = record.releaseOrders();
        boolean owedAHandOn = record.orderToHandOn().isPresent();
        boolean saved = record.gateWentGreen("/repos/b", "def456");
        JsonNode root = JSON.readTree(Files.readAllBytes(file));
        JsonNode first = root.path("orders").path(0);
        JsonNode second = root.path("orders").path(1);
        ProjectRecord readBack = ProjectRecord.keptInFile(file, null);
        List<ReleaseOrder> back = readBack.releaseOrders();

        assertAll(
            () -> assertFalse(owedAHandOn, "28i R1.1 A1: an open order to release of an old file, given from the page then, is not handed on anew by this engine"),
            () -> assertTrue(readBack.orderToHandOn().isEmpty(), "nor after the file was written in the new shape"),
            () -> assertEquals(List.of(used, open), read, "the two orders of the old file"),
            () -> assertTrue(saved, "the CONTROL: the open order took a green gate, which saves the record"),
            () -> assertFalse(root.has("givenOrders"), "the old key is written no more"),
            () -> assertEquals(2, root.path("orders").size()),
            () -> assertEquals("o1", first.path("id").asText()),
            () -> assertEquals("RELEASE", first.path("kind").asText()),
            () -> assertEquals("v4.6.40", first.path("subject").asText()),
            () -> assertEquals("2026-12-01T10:00:00Z", first.path("given").asText()),
            () -> assertEquals("TYPED_WORD", first.path("how").asText()),
            () -> assertEquals("USED", first.path("state").asText()),
            () -> assertEquals("28i", first.path("release").path("sprint").asText()),
            () -> assertEquals("1.4", first.path("release").path("stage").asText()),
            () -> assertEquals("abc123", first.path("release").path("gateGreenAt").asText()),
            () -> assertEquals("2026-12-01T11:00:00Z", first.path("release").path("usedAt").asText()),
            () -> assertEquals("/repos/a", first.path("release").path("published").path(0).asText()),
            () -> assertEquals("abc123", first.path("release").path("gateGreen").path("/repos/a").asText()),
            () -> assertEquals("o2", second.path("id").asText()),
            () -> assertEquals("OPEN", second.path("state").asText()),
            () -> assertEquals("def456", second.path("release").path("gateGreen").path("/repos/b").asText()),
            () -> assertEquals(List.of(used, open.withGreen("/repos/b", "def456")), back, "read back from the new shape"));
    }

    @Test
    @DisplayName("a file with the older single releaseOrder restores that order; the next save writes it under orders and that file reads back equal")
    void aFileWithTheOlderSingleReleaseOrderRestoresIt() throws IOException {
        Path file = folder.resolve("project-control.json");
        Files.writeString(file, WITH_ONE_RELEASE_ORDER);

        ProjectRecord record = ProjectRecord.keptInFile(file, null);
        Optional<ReleaseOrder> read = record.releaseOrder();
        boolean saved = record.useReleaseOrder();
        JsonNode root = JSON.readTree(Files.readAllBytes(file));
        ProjectRecord back = ProjectRecord.keptInFile(file, null);

        assertAll(
            () -> assertEquals(Optional.of(new ReleaseOrder("r1", Instant.parse("2026-11-30T09:00:00Z"), How.VIEW, State.OPEN)), read),
            () -> assertTrue(saved, "the CONTROL: the order was used, which saves the record"),
            () -> assertFalse(root.has("givenOrders") || root.has("releaseOrder"), "no old key is written"),
            () -> assertEquals(1, root.path("orders").size()),
            () -> assertEquals("o1", root.path("orders").path(0).path("id").asText()),
            () -> assertEquals("r1", root.path("orders").path(0).path("subject").asText()),
            () -> assertEquals("USED", root.path("orders").path(0).path("state").asText()),
            () -> assertEquals(record.releaseOrders(), back.releaseOrders()),
            () -> assertEquals(State.USED, back.releaseOrder().orElseThrow().state()));
    }

    @Test
    @DisplayName("an order he gives today is written under orders with its id, its kind and what it is for, and reads back equal")
    void anOrderGivenTodayIsWrittenUnderOrders() throws IOException {
        Path file = folder.resolve("project-control.json");
        ProjectRecord record = ProjectRecord.keptInFile(file, null);
        Instant given = Instant.parse("2026-12-16T08:00:00Z");

        boolean opened = record.openReleaseOrder(Channel.HOST, "v9.9.9", How.TYPED_WORD, given).applied();
        JsonNode root = JSON.readTree(Files.readAllBytes(file));
        JsonNode stored = root.path("orders").path(0);

        assertAll(
            () -> assertTrue(opened, "the CONTROL: the order was given"),
            () -> assertFalse(root.has("givenOrders"), "the old key is written no more"),
            () -> assertEquals("o1", stored.path("id").asText()),
            () -> assertEquals("RELEASE", stored.path("kind").asText()),
            () -> assertEquals("v9.9.9", stored.path("subject").asText()),
            () -> assertEquals("TYPED_WORD", stored.path("how").asText()),
            () -> assertEquals("OPEN", stored.path("state").asText()),
            () -> assertEquals(given.toString(), stored.path("given").asText()),
            () -> assertEquals(record.releaseOrder(), ProjectRecord.keptInFile(file, null).releaseOrder()));
    }
}
