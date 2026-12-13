package org.jawata.mcp.agent;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.concurrent.atomic.AtomicLong;

import org.jawata.mcp.execution.HireOutcome.Kind;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * FX-E5 part a: an ended hire's card carries its outcome, the one of six kinds that says how it ended, as {@code outcome} {kind, words, counted}
 * next to its {@code state}, and its title says the outcome's words, so no card says "failed" for a hire that left something. The state word of an
 * ended hire stays done or failed as before. This test also writes the six cards as the golden file the part's readers compare against.
 */
class HireCardOutcomeTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    /**
     * Where the golden file is written, and read by whoever compares the published shape of the card: beside this test's source in the
     * checkout the test runs from, found from the test bundle's own location (a fixed path held one machine's folder, and the release
     * build on GitHub failed writing to it).
     */
    private static final Path GOLDEN = org.jawata.mcp.TestRepository.root()
        .resolve("org.jawata.mcp.tests/src/org/jawata/mcp/agent/hire-card-outcome.json");

    private final AtomicLong now = new AtomicLong(1_000);
    private final HireWatch watch = new HireWatch(now::get);

    /** The card of a hire the host streamed as a hire call, which ends with this answer wrapped as the hire tool wraps it. */
    private HireEntry cardEndedWith(String id, String answerJson) {
        ObjectNode start = JSON.createObjectNode().put("sessionUpdate", "tool_call").put("toolCallId", id).put("status", "pending")
            .put("title", "mcp__jawata-javata-dev__hire");
        start.putObject("rawInput").put("hirer", "main").put("seat", "developer").put("brief", "outcome card " + id);
        watch.observe(start);
        ObjectNode end = JSON.createObjectNode().put("sessionUpdate", "tool_call_update").put("toolCallId", id).put("status", "completed")
            .put("title", "mcp__jawata-javata-dev__hire");
        end.put("rawOutput", "{\"data\":" + answerJson + "}");
        return watch.observe(end).orElseThrow();
    }

    private static final String DONE_ANSWER = "{\"cleanExit\":true,\"answer\":\"done\",\"stepsPassed\":2,\"stepsDeclared\":2,\"plan\":\"plan-done\",\"changedFileCount\":3}";
    private static final String NOT_PROVEN_ANSWER = "{\"cleanExit\":true,\"answer\":\"text\",\"stepsPassed\":1,\"stepsDeclared\":2,\"plan\":\"plan-not-proven\",\"changedFileCount\":3}";
    private static final String LIMIT_KEPT_ANSWER = "{\"cleanExit\":false,\"answer\":\"text\",\"stoppedBy\":\"context limit\",\"limitReachedAt\":120000,\"plan\":\"plan-limit-kept\",\"changedFileCount\":3}";
    private static final String LIMIT_NOTHING_ANSWER = "{\"cleanExit\":false,\"answer\":\"text\",\"stoppedBy\":\"cost limit\",\"cutAt\":4,\"plan\":\"plan-limit-nothing\",\"changedFileCount\":0}";
    private static final String NOTHING_DONE_ANSWER = "{\"cleanExit\":true,\"answer\":\"text\",\"stepsPassed\":0,\"stepsDeclared\":1,\"plan\":\"plan-nothing-done\",\"changedFileCount\":0}";

    /** The card a session that ended with a hire still stored as running would be given (part b makes it; here it is built straight). */
    private static HireEntry cutOffCard() {
        return new HireEntry("plan-cut-off", "developer", Optional.empty(), Optional.empty(), HireEntry.RUNNING, 0L, 0L, OptionalDouble.empty(),
            "outcome card cut off", Optional.empty(), Optional.empty(), Optional.empty(), 0, 0, OptionalLong.empty(), Optional.empty(), Optional.empty(),
            Optional.empty(), OptionalInt.empty(), Optional.empty(), Optional.empty(), Optional.empty(), "", Optional.empty(), Optional.empty(),
            Optional.of(Kind.CUT_OFF));
    }

    @Test
    @DisplayName("FX-E5 (a1): each kind of ended hire carries its outcome {kind, words, counted} next to a state that is still done or failed as before")
    void eachEndedCardCarriesItsOutcomeAndKeepsItsState() {
        HireEntry done = cardEndedWith("o-done", DONE_ANSWER);
        HireEntry notProven = cardEndedWith("o-not-proven", NOT_PROVEN_ANSWER);
        HireEntry limitKept = cardEndedWith("o-limit-kept", LIMIT_KEPT_ANSWER);
        HireEntry limitNothing = cardEndedWith("o-limit-nothing", LIMIT_NOTHING_ANSWER);
        HireEntry nothingDone = cardEndedWith("o-nothing-done", NOTHING_DONE_ANSWER);

        assertAll(
            () -> assertEquals("{\"kind\":\"DONE\",\"words\":\"done\",\"counted\":\"done\"}", done.toMeta().path("outcome").toString()),
            () -> assertEquals("{\"kind\":\"NOT_PROVEN\",\"words\":\"not proven, work kept\",\"counted\":\"not proven\"}", notProven.toMeta().path("outcome").toString()),
            () -> assertEquals("{\"kind\":\"LIMIT_KEPT\",\"words\":\"ended at its limit, work kept\",\"counted\":\"ended at its limit\"}", limitKept.toMeta().path("outcome").toString()),
            () -> assertEquals("{\"kind\":\"LIMIT_NOTHING\",\"words\":\"ended at its limit, nothing changed\",\"counted\":\"ended at its limit\"}", limitNothing.toMeta().path("outcome").toString()),
            () -> assertEquals("{\"kind\":\"NOTHING_DONE\",\"words\":\"nothing done\",\"counted\":\"nothing done\"}", nothingDone.toMeta().path("outcome").toString()),
            () -> assertEquals(HireEntry.DONE, done.state()),
            () -> assertEquals(HireEntry.FAILED, notProven.state()),
            () -> assertEquals(HireEntry.FAILED, limitKept.state()),
            () -> assertEquals(HireEntry.FAILED, limitNothing.state()),
            () -> assertEquals(HireEntry.FAILED, nothingDone.state()),
            () -> assertEquals("failed", nothingDone.toMeta().path("state").asText(), "the state word on the wire stays as it was"));
    }

    @Test
    @DisplayName("FX-E5 (a2): a hire that is still running carries no outcome, and neither does an older card that never had one")
    void aRunningCardAndAnOlderCardCarryNoOutcome() {
        ObjectNode start = JSON.createObjectNode().put("sessionUpdate", "tool_call").put("toolCallId", "o-running").put("status", "pending")
            .put("title", "mcp__jawata-javata-dev__hire");
        start.putObject("rawInput").put("hirer", "main").put("seat", "developer").put("brief", "outcome card o-running");
        HireEntry running = watch.observe(start).orElseThrow();
        HireEntry older = new HireEntry("older", "developer", Optional.empty(), Optional.empty(), HireEntry.FAILED, 0L, 0L, OptionalDouble.empty(), "t", Optional.empty());

        assertAll(
            () -> assertEquals(HireEntry.RUNNING, running.state()),
            () -> assertFalse(running.toMeta().has("outcome"), "a running card carries an outcome: " + running.toMeta()),
            () -> assertFalse(older.toMeta().has("outcome"), "an older card carries an outcome: " + older.toMeta()),
            () -> assertEquals("developer — failed", older.title(), "a card without an outcome keeps its old title"));
    }

    @Test
    @DisplayName("FX-E5 (a3): the title of an ended card says its outcome's words, so no card title says failed")
    void theTitleSaysTheOutcomesWordsAndNeverFailed() {
        HireEntry notProven = cardEndedWith("o-t-not-proven", NOT_PROVEN_ANSWER);
        HireEntry limitKept = cardEndedWith("o-t-limit-kept", LIMIT_KEPT_ANSWER);
        HireEntry limitNothing = cardEndedWith("o-t-limit-nothing", LIMIT_NOTHING_ANSWER);
        HireEntry nothingDone = cardEndedWith("o-t-nothing-done", NOTHING_DONE_ANSWER);
        HireEntry done = cardEndedWith("o-t-done", DONE_ANSWER);

        assertAll(
            () -> assertTrue(notProven.title().contains("not proven, work kept"), notProven.title()),
            () -> assertTrue(limitKept.title().endsWith("— ended at its limit, work kept"), limitKept.title()),
            () -> assertTrue(limitNothing.title().endsWith("— ended at its limit, nothing changed"), limitNothing.title()),
            () -> assertTrue(nothingDone.title().endsWith("— nothing done"), nothingDone.title()),
            () -> assertTrue(done.title().endsWith("— done"), done.title()),
            () -> assertTrue(cutOffCard().title().endsWith("— ended with its session, not known"), cutOffCard().title()),
            () -> assertFalse((notProven.title() + limitKept.title() + limitNothing.title() + nothingDone.title() + done.title() + cutOffCard().title()).contains("failed")));
    }

    @Test
    @DisplayName("FX-E5 (a4): the six cards' meta objects, in kind order, are written as one pretty-printed JSON array, the same bytes on every run")
    void theSixCardsAreWrittenAsTheGoldenFile() throws Exception {
        ArrayNode cards = JSON.createArrayNode();
        cards.add(cardEndedWith("g-done", DONE_ANSWER).toMeta());
        cards.add(cardEndedWith("g-not-proven", NOT_PROVEN_ANSWER).toMeta());
        cards.add(cardEndedWith("g-limit-kept", LIMIT_KEPT_ANSWER).toMeta());
        cards.add(cardEndedWith("g-limit-nothing", LIMIT_NOTHING_ANSWER).toMeta());
        cards.add(cardEndedWith("g-nothing-done", NOTHING_DONE_ANSWER).toMeta());
        cards.add(cutOffCard().toMeta());

        // the pretty printer ends its lines with the system's separator; the tracked file has \n on every system, so Windows does not change it
        String text = JSON.writerWithDefaultPrettyPrinter().writeValueAsString(cards).replace("\r\n", "\n") + "\n";
        Files.writeString(GOLDEN, text, StandardCharsets.UTF_8);

        assertAll(
            () -> assertEquals(6, cards.size()),
            () -> assertEquals("DONE", cards.get(0).path("outcome").path("kind").asText()),
            () -> assertEquals("NOT_PROVEN", cards.get(1).path("outcome").path("kind").asText()),
            () -> assertEquals("LIMIT_KEPT", cards.get(2).path("outcome").path("kind").asText()),
            () -> assertEquals("LIMIT_NOTHING", cards.get(3).path("outcome").path("kind").asText()),
            () -> assertEquals("NOTHING_DONE", cards.get(4).path("outcome").path("kind").asText()),
            () -> assertEquals("CUT_OFF", cards.get(5).path("outcome").path("kind").asText()),
            () -> assertEquals("ended with its session, not known", cards.get(5).path("outcome").path("words").asText()));
    }
}
