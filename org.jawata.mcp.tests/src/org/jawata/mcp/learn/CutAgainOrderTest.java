package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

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
 * Round 5 (R1.2-3): his command {@code give_order {kind: CUT_AGAIN, subject: the start-up document's path}} gives one order to cut that
 * document into sprints again; it is refused without a document, without a sprint cut from it, and to an agent's channel, is kept in the
 * file, and shows in the snapshot with its words.
 */
class CutAgainOrderTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String DOCUMENT = "/plans/startup-28p.md";
    private static final String KIND = "CUT_AGAIN";

    @TempDir
    Path folder;

    private static ObjectNode cutAgain(String subject) {
        return JSON.createObjectNode().put("kind", KIND).put("subject", subject);
    }

    private static List<Order> cutAgainsOf(ProjectRecord record) {
        return record.orders().stream().filter(order -> order.kind().name().equals(KIND)).toList();
    }

    /** A record holding sprint 28p, cut from the start-up document DOCUMENT. */
    private ProjectRecord recordCutFromDocument() {
        ProjectRecord record = ProjectRecord.inMemory();
        record.addSprint("28p", folder.resolve("plans"), DOCUMENT);
        return record;
    }

    @Test
    void theHostGivesOneWaitingCutAgainOrderWithThePathAsSubject() {
        ProjectRecord record = recordCutFromDocument();

        record.command(Channel.HOST, "give_order", cutAgain(DOCUMENT));

        List<Order> cuts = cutAgainsOf(record);
        assertAll(
            () -> assertEquals(1, cuts.size(), "one order of the kind CUT_AGAIN"),
            () -> assertEquals(Order.State.WAITING, cuts.get(0).state()),
            () -> assertEquals(ReleaseOrder.How.VIEW, cuts.get(0).how()),
            () -> assertEquals(DOCUMENT, cuts.get(0).subject()));
    }

    @Test
    void aBlankSubjectIsRefusedAndRecordsNothing() {
        ProjectRecord record = recordCutFromDocument();

        Answer answer = record.giveOrder(Channel.HOST, KIND, "");

        assertAll(
            () -> assertFalse(answer.applied()),
            () -> assertEquals("no document named: a CUT_AGAIN order is about a start-up document, give its path as the subject", answer.reason()),
            () -> assertTrue(cutAgainsOf(record).isEmpty(), "no order is entered"));
    }

    @Test
    void aSubjectCutFromNoSprintIsRefusedAndRecordsNothing() {
        ProjectRecord record = recordCutFromDocument();

        Answer answer = record.giveOrder(Channel.HOST, KIND, "/plans/other.md");

        assertAll(
            () -> assertFalse(answer.applied()),
            () -> assertEquals("no sprint is cut from the document /plans/other.md", answer.reason()),
            () -> assertTrue(cutAgainsOf(record).isEmpty(), "no order is entered"));
    }

    @Test
    void anAgentsGiveIsRefusedAndRecordsNothing() {
        ProjectRecord record = recordCutFromDocument();

        Answer answer = record.giveOrder(Channel.BRAIN, KIND, DOCUMENT);

        assertAll(
            () -> assertFalse(answer.applied()),
            () -> assertTrue(answer.reason().startsWith("give_order is his command"), answer.reason()),
            () -> assertTrue(cutAgainsOf(record).isEmpty(), "no order is entered"),
            () -> assertTrue(record.history().isEmpty(), "nothing is recorded in the history"));
    }

    @Test
    void aCutAgainOrderIsKeptInTheFile() {
        Path file = folder.resolve("project-control.json");
        ProjectRecord first = ProjectRecord.keptInFile(file, null);
        first.addSprint("28p", folder.resolve("plans"), DOCUMENT);
        first.command(Channel.HOST, "give_order", cutAgain(DOCUMENT));

        List<Order> found = cutAgainsOf(ProjectRecord.keptInFile(file, null));

        assertAll(
            () -> assertEquals(1, found.size()),
            () -> assertEquals(Order.State.WAITING, found.get(0).state()),
            () -> assertEquals(DOCUMENT, found.get(0).subject()));
    }

    @Test
    void theWordsWithThePathNameTheDocumentTheToolActionAndLeaveTheSprintsAlone() {
        String words = Order.Kind.named(KIND).orElseThrow().words(DOCUMENT);

        assertAll(
            () -> assertTrue(words.contains(DOCUMENT), words),
            () -> assertTrue(words.contains("sprint_add"), words),
            () -> assertTrue(words.contains("startupDocument"), words),
            () -> assertTrue(words.contains("no sprint the record already holds is touched"), words));
    }

    @Test
    void theWordsWithNoSubjectSayTheStartUpDocumentWithoutAPath() {
        String words = Order.Kind.named(KIND).orElseThrow().words("");

        assertAll(
            () -> assertTrue(words.contains("the start-up document"), words),
            () -> assertFalse(words.contains(".md"), words));
    }

    @Test
    void theSnapshotShowsTheOrderWithItsWordsAndTheKindsWords() {
        ProjectRecord record = recordCutFromDocument();
        record.command(Channel.HOST, "give_order", cutAgain(DOCUMENT));

        JsonNode snapshot = ProjectSnapshot.of(record);
        JsonNode row = null;
        for (JsonNode candidate : snapshot.path("orders")) {
            if (KIND.equals(candidate.path("kind").asText())) {
                row = candidate;
            }
        }

        JsonNode found = row;
        assertAll(
            () -> assertTrue(found != null, "the order is a row of the snapshot"),
            () -> assertEquals(DOCUMENT, found.path("subject").asText()),
            () -> assertTrue(found.path("words").asText().startsWith(Order.Kind.named(KIND).orElseThrow().words(DOCUMENT)),
                found.path("words").asText()),
            () -> assertEquals(Order.Kind.named(KIND).orElseThrow().words(""), snapshot.path("orderWords").path(KIND).asText(),
                "orderWords carries the kind's words of the empty subject"));
    }

    @Test
    void theRefusalOfAnUnknownKindListsCutAgainLast() {
        ProjectRecord record = ProjectRecord.inMemory();

        Answer answer = record.giveOrder(Channel.HOST, "FLY", "");

        assertEquals("no order of the kind FLY: an order is one of RELEASE, IMPORT, STARTUP_DOCUMENT, PHASES, DECISION, REFRESH, SETUP, CUT_AGAIN",
            answer.reason());
    }
}
