package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.jawata.mcp.agent.Channel;
import org.jawata.mcp.learn.ProjectRecord.Answer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * Ruling 7 (R1.2): his command {@code give_order {kind: SETUP}} gives one order for work that has the chat set the project up; it takes
 * the plans folder as its subject when none is given, is refused to an agent's channel, is kept in the file, and shows in the snapshot.
 */
class SetupOrderTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String ASKS = "Set up this project";
    private static final String STACK = "its stack, its build, its source folders and the command that says it is green";
    private static final String FILE = "jawata-project.md at the project's root";

    @TempDir
    Path folder;

    private static ObjectNode setup() {
        return JSON.createObjectNode().put("kind", "SETUP");
    }

    private static List<Order> setupsOf(ProjectRecord record) {
        return record.orders().stream().filter(order -> order.kind() == Order.Kind.SETUP).toList();
    }

    private static JsonNode setupRow(JsonNode orders) {
        for (JsonNode candidate : orders) {
            if ("SETUP".equals(candidate.path("kind").asText())) {
                return candidate;
            }
        }
        return null;
    }

    @Test
    void theHostGivesOneWaitingSetupHowView() {
        ProjectRecord record = ProjectRecord.inMemory();

        record.command(Channel.HOST, "give_order", setup());

        List<Order> setups = setupsOf(record);
        assertAll(
            () -> assertEquals(1, setups.size(), "one order of the kind SETUP"),
            () -> assertEquals(Order.State.WAITING, setups.get(0).state()),
            () -> assertEquals(ReleaseOrder.How.VIEW, setups.get(0).how()));
    }

    @Test
    void theBlankSubjectTakesThePlansFolderOrIsEmpty() throws IOException {
        Path plans = Files.createDirectories(folder.resolve("plans"));
        ProjectRecord withPlans = ProjectRecord.keptInFile(folder.resolve("project-control.json"), null);
        assertTrue(withPlans.usePlansFolder(Channel.HOST, plans.toString()).answer().applied());
        withPlans.command(Channel.HOST, "give_order", setup());

        ProjectRecord without = ProjectRecord.inMemory();
        without.command(Channel.HOST, "give_order", setup());

        assertAll(
            () -> assertEquals(withPlans.plansFolder().orElseThrow().toString(), setupsOf(withPlans).get(0).subject()),
            () -> assertEquals("", setupsOf(without).get(0).subject(), "no plans folder, empty subject"));
    }

    @Test
    void anAgentsGiveIsRefusedAndRecordsNothing() {
        ProjectRecord record = ProjectRecord.inMemory();

        Answer answer = record.giveOrder(Channel.BRAIN, "SETUP", "");

        assertAll(
            () -> assertFalse(answer.applied()),
            () -> assertTrue(answer.reason().startsWith("give_order is his command"), answer.reason()),
            () -> assertTrue(setupsOf(record).isEmpty(), "no order is entered"),
            () -> assertTrue(record.history().isEmpty(), "nothing is recorded in the history"));
    }

    @Test
    void aSetupOrderIsKeptInTheFile() {
        Path file = folder.resolve("project-control.json");
        ProjectRecord first = ProjectRecord.keptInFile(file, null);
        first.command(Channel.HOST, "give_order", setup());

        List<Order> found = setupsOf(ProjectRecord.keptInFile(file, null));

        assertAll(
            () -> assertEquals(1, found.size()),
            () -> assertEquals(Order.Kind.SETUP, found.get(0).kind()),
            () -> assertEquals(Order.State.WAITING, found.get(0).state()));
    }

    @Test
    void theWordsOfTheKindAreAsked() {
        String words = Order.Kind.SETUP.words("");
        String named = Order.Kind.SETUP.words("/plans");
        assertAll(
            () -> assertTrue(words.startsWith(ASKS), words),
            () -> assertTrue(words.contains(STACK), words),
            () -> assertTrue(words.contains(FILE), words),
            () -> assertTrue(named.contains("the plans folder /plans"), named),
            () -> assertTrue(named.length() > words.length(), "a named plans folder is said"));
    }

    @Test
    void theOrderCarriesTheWordsOfTheKind() {
        ProjectRecord record = ProjectRecord.inMemory();
        record.command(Channel.HOST, "give_order", setup());
        Order order = setupsOf(record).get(0);

        String kindWords = Order.Kind.SETUP.words(order.subject());
        assertAll(
            () -> assertTrue(order.words().contains(kindWords), order.words()),
            () -> assertTrue(order.handOnText().contains(kindWords), order.handOnText()));
    }

    @Test
    void theSnapshotShowsTheOrderAndItsWords() {
        ProjectRecord record = ProjectRecord.inMemory();
        record.command(Channel.HOST, "give_order", setup());
        Order order = setupsOf(record).get(0);

        JsonNode snapshot = ProjectSnapshot.of(record);
        JsonNode row = setupRow(snapshot.path("orders"));

        assertAll(
            () -> assertTrue(row != null, "a row of the kind SETUP in orders"),
            () -> assertEquals(order.id(), row.path("id").asText()),
            () -> assertEquals(order.state().name(), row.path("state").asText()),
            () -> assertTrue(row.path("subject").isNull(), "an empty subject is JSON null"),
            () -> assertEquals(order.words(), row.path("words").asText()),
            () -> assertEquals(Order.Kind.SETUP.words(""),
                snapshot.path("orderWords").path("SETUP").asText()));
    }
}
