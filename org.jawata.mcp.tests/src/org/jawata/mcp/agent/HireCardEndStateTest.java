package org.jawata.mcp.agent;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;

import org.jawata.mcp.execution.HireRegistry;
import org.jawata.mcp.execution.HireReport;
import org.jawata.mcp.execution.Judgement;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * 28h-bugfixes FX-E1a (S3): the word an ended hire carries, done or failed, is worked out in one place, so the card of the hire in the panel, the
 * report the lead reads and the engine's list of ended hires say the same for the same answer. The one cell where the card and the report differed
 * was an answer with no answer text whose checks did not pass: the report said failed, the card said done.
 */
class HireCardEndStateTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    /** An engine answer with no answer text, an error text, and one of two checks passed. */
    private static final String NO_TEXT_ONE_OF_TWO = "{\"cleanExit\":true,\"error\":\"x\",\"stepsPassed\":1,\"stepsDeclared\":2}";
    /** An engine answer with answer text and one of two checks passed. */
    private static final String TEXT_ONE_OF_TWO = "{\"cleanExit\":true,\"answer\":\"done\",\"stepsPassed\":1,\"stepsDeclared\":2}";
    /** An engine answer with answer text, a clean exit and every check passed. */
    private static final String TEXT_ALL_PASSED = "{\"cleanExit\":true,\"answer\":\"done\",\"stepsPassed\":2,\"stepsDeclared\":2}";

    private final AtomicLong now = new AtomicLong(1_000);
    private final HireWatch watch = new HireWatch(now::get);

    /** The card of a hire the host streamed as a hire call, which ends with this answer wrapped as the hire tool wraps it. */
    private HireEntry cardEndedWith(String id, String answerJson) {
        ObjectNode start = JSON.createObjectNode().put("sessionUpdate", "tool_call").put("toolCallId", id).put("status", "pending")
            .put("title", "mcp__jawata-javata-dev__hire");
        start.putObject("rawInput").put("hirer", "main").put("seat", "developer").put("brief", "card end state " + id);
        watch.observe(start);
        ObjectNode end = JSON.createObjectNode().put("sessionUpdate", "tool_call_update").put("toolCallId", id).put("status", "completed")
            .put("title", "mcp__jawata-javata-dev__hire");
        end.put("rawOutput", "{\"data\":" + answerJson + "}");
        return watch.observe(end).orElseThrow();
    }

    /** The state the engine's list of ended hires gives for a hire of this chat that ended with this answer (a background hire of the chat's principal). */
    private static String stateInEndedList(String chat, String plan, String answerJson) throws Exception {
        HireRegistry hires = HireRegistry.shared();
        hires.speaksFor(chat + "-key", chat);
        String brief = "ended list " + plan;
        ObjectNode answer = (ObjectNode) JSON.readTree(answerJson);
        answer.put("plan", plan);
        Thread hire = new Thread(() -> {
            hires.nextHireIsBackground();
            try (HireRegistry.Registration ignored = hires.begin("developer", brief, "", chat + "-key", Optional.empty())) {
                hires.planOpened(plan);
            }
            hires.record("developer", brief, answer);
        });
        hire.start();
        hire.join(5_000);
        List<Map<String, Object>> rows = hires.endedOf(chat);
        return rows.stream().filter(row -> plan.equals(row.get("planId"))).map(row -> String.valueOf(row.get("state"))).findFirst()
            .orElse("NOT LISTED: " + rows);
    }

    @Test
    @DisplayName("S3 (1): an answer with no answer text, an error text and 1 of 2 checks passed ends the card failed, as the report says")
    void anAnswerWithNoTextAndFailedChecksEndsTheCardFailed() throws Exception {
        JsonNode answer = JSON.readTree(NO_TEXT_ONE_OF_TWO);

        HireEntry card = cardEndedWith("fxe1a-s3-1", NO_TEXT_ONE_OF_TWO);

        assertAll(
            () -> assertEquals("failed", HireReport.shortOf(answer).path("state").asText(), "the report does not say failed"),
            () -> assertEquals(HireEntry.FAILED, card.state(), "the card says " + card.state() + " where the report says failed"));
    }

    @Test
    @DisplayName("S3 (2) CONTROL: an answer with answer text and 1 of 2 checks passed ends the card failed")
    void anAnswerWithTextAndFailedChecksEndsTheCardFailed() {
        assertEquals(HireEntry.FAILED, cardEndedWith("fxe1a-s3-2", TEXT_ONE_OF_TWO).state());
    }

    @Test
    @DisplayName("S3 (3) CONTROL: an answer with no answer key and no error, the shape of a brain's echo, leaves the card done")
    void anAnswerOfTheEchoShapeLeavesTheCardDone() throws Exception {
        // the engine kept an answer with no answer key; the brain's echo is only {"success": true}, so the card takes the kept one (HireWatch#readAnswer)
        HireRegistry.shared().record("developer", "card end state fxe1a-s3-3b", JSON.readTree("{\"cleanExit\":true}"));
        ObjectNode start = JSON.createObjectNode().put("sessionUpdate", "tool_call_update").put("toolCallId", "fxe1a-s3-3b").put("title", "jawata: hire");
        start.putObject("rawInput").put("toolName", "hire").putObject("args").put("hirer", "main").put("seat", "developer").put("brief", "card end state fxe1a-s3-3b");
        watch.observe(start);
        ObjectNode end = JSON.createObjectNode().put("sessionUpdate", "tool_call_update").put("toolCallId", "fxe1a-s3-3b").put("status", "completed");
        end.putObject("rawOutput").put("success", true);

        HireEntry echoed = watch.observe(end).orElseThrow();

        assertAll(
            () -> assertEquals(HireEntry.DONE, cardEndedWith("fxe1a-s3-3a", "{\"cleanExit\":true}").state(), "an answer with no answer key ended the card failed"),
            () -> assertEquals(HireEntry.DONE, echoed.state(), "the echo with the engine's kept answer ended the card failed"));
    }

    @Test
    @DisplayName("S3 (4) CONTROL: an answer with answer text, a clean exit and every check passed ends the card done, and the report says done")
    void anAnswerWithTextAndAllChecksPassedEndsTheCardDone() throws Exception {
        HireEntry card = cardEndedWith("fxe1a-s3-4", TEXT_ALL_PASSED);

        assertAll(
            () -> assertEquals(HireEntry.DONE, card.state()),
            () -> assertEquals("done", HireReport.shortOf(JSON.readTree(TEXT_ALL_PASSED)).path("state").asText()));
    }

    /** An answer that ended well and names its engine plan, so the registry's judgement of that plan is the card's. */
    private static String doneAnswerOfPlan(String plan) {
        return "{\"cleanExit\":true,\"answer\":\"done\",\"stepsPassed\":2,\"stepsDeclared\":2,\"plan\":\"" + plan + "\"}";
    }

    private static HireRegistry.Event judgedEvent(String plan) {
        return new HireRegistry.Event("judged", plan, "", "", "", "", null);
    }

    @Test
    @DisplayName("FX-E1d: a card whose engine plan the person accepted shows accepted though nothing wrote a verdict on the card")
    void aPlanThePersonAcceptedShowsAcceptedOnItsCard() {
        cardEndedWith("fxe1d-card-1", doneAnswerOfPlan("fxe1d-plan-1"));
        HireRegistry.shared().judge("fxe1d-plan-1", new Judgement(Judgement.By.PERSON, Judgement.ACCEPTED, Optional.empty(), Optional.empty()));

        assertEquals(Optional.of("accepted"), watch.entry("fxe1d-card-1").orElseThrow().verdict());
    }

    @Test
    @DisplayName("FX-E1d: a plan the lead accepted with a fix shows accepted-with-fix, and the card is handed on once for the transcript line")
    void aPlanTheLeadAcceptedWithAFixShowsItAndIsHandedOnOnce() {
        cardEndedWith("fxe1d-card-2", doneAnswerOfPlan("fxe1d-plan-2"));
        HireRegistry.shared().judge("fxe1d-plan-2", new Judgement(Judgement.By.LEAD, Judgement.ACCEPTED_WITH_FIX, Optional.empty(), Optional.empty()));
        watch.engineEvent(judgedEvent("fxe1d-plan-2"));

        Optional<HireEntry> first = watch.takeFixed();
        Optional<HireEntry> second = watch.takeFixed();
        assertAll(
            () -> assertEquals(Optional.of("accepted-with-fix"), watch.entry("fxe1d-card-2").orElseThrow().verdict()),
            () -> assertEquals("fxe1d-card-2", first.orElseThrow().planId(), "the corrected card was not handed on"),
            () -> assertEquals(Optional.empty(), second, "the corrected card was handed on twice"));
    }

    @Test
    @DisplayName("FX-E1d: a plan the person rejected shows rejected and is not handed on as fixed")
    void aPlanThePersonRejectedShowsRejectedAndIsNotFixed() {
        cardEndedWith("fxe1d-card-3", doneAnswerOfPlan("fxe1d-plan-3"));
        HireRegistry.shared().judge("fxe1d-plan-3", new Judgement(Judgement.By.PERSON, Judgement.REJECTED, Optional.empty(), Optional.empty()));
        watch.engineEvent(judgedEvent("fxe1d-plan-3"));

        assertAll(
            () -> assertEquals(Optional.of("rejected"), watch.entry("fxe1d-card-3").orElseThrow().verdict()),
            () -> assertEquals(Optional.empty(), watch.takeFixed(), "the person's reject was taken for a fix"));
    }

    @Test
    @DisplayName("S3 (5): the engine's list of ended hires says for an answer what the report says")
    void theEndedListSaysWhatTheReportSays() throws Exception {
        assertAll(
            () -> assertEquals(HireReport.shortOf(JSON.readTree(NO_TEXT_ONE_OF_TWO)).path("state").asText(),
                stateInEndedList("fxe1a-chat-1", "fxe1a-plan-1", NO_TEXT_ONE_OF_TWO), "no answer text, 1 of 2 checks"),
            () -> assertEquals(HireReport.shortOf(JSON.readTree(TEXT_ONE_OF_TWO)).path("state").asText(),
                stateInEndedList("fxe1a-chat-2", "fxe1a-plan-2", TEXT_ONE_OF_TWO), "answer text, 1 of 2 checks"),
            () -> assertEquals(HireReport.shortOf(JSON.readTree(TEXT_ALL_PASSED)).path("state").asText(),
                stateInEndedList("fxe1a-chat-4", "fxe1a-plan-4", TEXT_ALL_PASSED), "answer text, all checks"));
    }
}
