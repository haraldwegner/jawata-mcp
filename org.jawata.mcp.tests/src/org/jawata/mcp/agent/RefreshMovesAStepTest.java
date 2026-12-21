package org.jawata.mcp.agent;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Optional;
import java.util.function.Function;

import org.jawata.mcp.execution.HireRegistry;
import org.jawata.mcp.fixtures.ShippedGates;
import org.jawata.mcp.learn.GatedStep;
import org.jawata.mcp.learn.Order;
import org.jawata.mcp.learn.ProjectRecord;
import org.jawata.mcp.learn.ProjectSnapshot;
import org.jawata.mcp.learn.ServerChecks;
import org.jawata.mcp.models.CallerIdentity;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.mcp.step.GateOutcome;
import org.jawata.mcp.step.PlanId;
import org.jawata.mcp.tools.PlanStepsTool;
import org.jawata.mcp.tools.ProjectTool;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 28i R1.1 C2c R2: the person's Refresh can move a step that a stopped hire left, and it needs no new mover. The order is handed on to the chat with
 * its words; the chat does what they say (asks {@code plan_steps action list}, makes the pending step's own gate call); the ledger moves the step
 * through {@code ServerChecks#ownCall}, which lets the chat answer for a plan whose owner hire has ended; the snapshot's bar and progress rows show it.
 * FX-E5 (ledger 28i-R11b2w-2): the pin goes through the real filters, {@code PlanStepsTool#ownedBy} and {@code HireRegistry#answersForEndedHire}, with
 * pms registered in the shared registry and no stub; a plan of another chat, or of a lineage nobody can prove, is named by {@code list all=true}
 * and never moved. Each refusal case comes with the control that the same call moves the step.
 */
class RefreshMovesAStepTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    // The shared hire registry is JVM-wide: these keys, sessions and plan ids belong to this class alone.
    private static final String MAIN = "principal-e5-main";
    private static final String MAIN_SESSION = "session-e5-main";
    private static final String OTHER_CHAT = "principal-e5-other";
    private static final String OTHER_SESSION = "session-e5-other";
    private static final String MAINS_PM = "plan-e5-mains-pm";
    private static final String OTHERS_PM = "plan-e5-others-pm";
    private static final String RUNNING_PM = "plan-e5-running-pm";
    private static final String UNKNOWN_LINEAGE = "plan-e5-unknown-lineage";
    private static final String DELIVERABLE = "the page";

    private final Function<GatedStep, GateOutcome> passes = step -> new GateOutcome(step.tool(), step.gateArguments(), 0, true);

    private ProjectRecord record;

    private static JsonNode json(String text) {
        try {
            return JSON.readTree(text);
        } catch (Exception e) {
            throw new IllegalStateException("fixture json is not json: " + text, e);
        }
    }

    /** A sprint with one deliverable and a stage that serves it; each test enters its one two-step plan under that stage with {@link #planEnteredBy}. */
    @BeforeEach
    void aSprintWithAStageThatServesADeliverable() {
        record = ProjectRecord.inMemory();
        ProjectRecord.Sprint sprint = record.addSprint("28i");
        sprint.addPhase("2e", "");
        sprint.holdDeliverables(List.of(DELIVERABLE));
        sprint.addStage("1", "", "One", "from the plan", "", false, "");
        ToolResponse placed = new ProjectTool(() -> null, null, record)
            .execute(JSON.createObjectNode().put("action", "stage_place").put("sprint", "28i").put("stage", "1").put("deliverable", DELIVERABLE));
        assertTrue(placed.isSuccess(), String.valueOf(placed.getError()));
    }

    /** The plan a pm entered, recorded under the pm's own plan id as its owner, as the engine records it for a hire. */
    private PlanId planEnteredBy(String owner) {
        ToolResponse entered = CallerIdentity.supplied(owner).speaking(() -> new PlanStepsTool(record).execute(json(
            "{\"action\":\"enter\",\"name\":\"left by a stopped pm\",\"stage\":\"1\",\"steps\":["
            + "{\"title\":\"A\",\"check\":{\"tool\":\"compile_workspace\",\"arguments\":{\"scope\":\"main\"}}},"
            + "{\"title\":\"B\",\"check\":{\"tool\":\"run_tests\"}}]}")));
        assertTrue(entered.isSuccess(), String.valueOf(entered.getError()));
        PlanId plan = new PlanId((String) ((java.util.Map<?, ?>) entered.getData()).get("planId"));
        assertEquals(owner, record.ledger().ownerOf(plan), "the plan is the pm's");
        return plan;
    }

    /** A chat whose brain's key speaks for its session, as the chat registers it when the brain starts. */
    private static void chatSpeaks(String key, String session) {
        HireRegistry.shared().speaksFor(key, session);
    }

    /** A pm of that chat that opened a plan and has ended, in the shared registry the engine asks: the try block is its run. */
    private static void aPmEnded(String chatKey, String planId) {
        HireRegistry hires = HireRegistry.shared();
        try (HireRegistry.Registration running = hires.begin("pm", "FX-E5 " + planId, "", chatKey, Optional.empty())) {
            hires.planOpened(planId);
        }
    }

    private static JsonNode stageOf(JsonNode snapshot) {
        for (JsonNode stage : snapshot.path("sprints").get(0).path("stages")) {
            if (stage.path("id").asText().equals("1")) {
                return stage;
            }
        }
        throw new AssertionError("no stage 1 in " + snapshot);
    }

    private static JsonNode deliverableRowOf(JsonNode snapshot) {
        for (JsonNode row : snapshot.path("sprints").get(0).path("progress")) {
            if (row.path("name").asText().equals(DELIVERABLE)) {
                return row;
            }
        }
        throw new AssertionError("no progress row for the deliverable in " + snapshot.path("sprints").get(0).path("progress"));
    }

    private static JsonNode wholeOf(JsonNode snapshot) {
        return snapshot.path("sprints").get(0).path("whole");
    }

    /** What the person's page shows of the plan: the bar of the stage, the deliverable's row and the whole, each as passed/entered-or-total. */
    private String shown() {
        JsonNode snapshot = ProjectSnapshot.of(record);
        JsonNode bar = stageOf(snapshot).path("bar");
        return "bar " + bar.path("passed").asInt() + "/" + bar.path("entered").asInt()
            + "; row " + deliverableRowOf(snapshot).path("passed").asInt() + "/" + deliverableRowOf(snapshot).path("total").asInt()
            + "; whole " + wholeOf(snapshot).path("passed").asInt() + "/" + wholeOf(snapshot).path("total").asInt();
    }

    /** What main's brain gets from the real tool when it asks with these arguments: the answer's data, as the caller the engine sees. */
    private JsonNode mainLists(String arguments) {
        ToolResponse listed = CallerIdentity.supplied(MAIN).speaking(() -> new PlanStepsTool(record).execute(json(arguments)));
        assertTrue(listed.isSuccess(), String.valueOf(listed.getError()));
        return JSON.valueToTree(listed.getData());
    }

    /** The row of the plan in a listing, or a missing node when the listing does not name the plan. */
    private static JsonNode rowOf(JsonNode listing, PlanId plan) {
        for (JsonNode row : listing.path("pending")) {
            if (row.path("planId").asText().equals(plan.value())) {
                return row;
            }
        }
        return JSON.missingNode();
    }

    /** The pending step the listing names for the plan; the test fails when the listing does not name the plan. */
    private static JsonNode stepOf(JsonNode listing, PlanId plan) {
        JsonNode row = rowOf(listing, plan);
        if (row.isMissingNode()) {
            throw new AssertionError("plan_steps list does not name the plan's pending step: " + listing);
        }
        return row.path("step");
    }

    /** main's call of a tool through the real mover, ServerChecks#ownCall, with the registry's own answer (HireRegistry#answersForEndedHire, as ToolRegistry hands it in) for who answers for the plan's owner. */
    private void mainCalls(String tool, JsonNode arguments) {
        new ServerChecks(null, null, ShippedGates.registry(), record.ledger()).ownCall(CallerIdentity.supplied(MAIN), tool, arguments, passes, HireRegistry.shared()::answersForEndedHire);
    }

    /** main's call of the gate the listed step declares, as the chat makes it. */
    private void mainMakesTheCallOf(JsonNode step) {
        mainCalls(step.path("tool").asText(), step.path("arguments"));
    }

    private String handedOnToMain() {
        record.command(Channel.HOST, "give_order", JSON.createObjectNode().put("kind", "REFRESH").put("subject", ""));
        PrincipalSession main = new PrincipalSession(MAIN, "/w", false);
        TurnBoundary boundary = new TurnBoundary(session -> List.of(), new AttemptLedger(), session -> false, session -> Optional.empty(), () -> record);
        TurnBoundary.Verdict verdict = boundary.atTurnEnd(main);
        assertEquals("HAND_ON", verdict.kind().name(), verdict.text());
        return verdict.text();
    }

    @Test
    @DisplayName("a refresh given by him is handed on to main with its words, and main's own gate call, taken from what plan_steps action list says of the pending step, moves a plan whose owner hire ended by one step: the bar and the rows rise by one")
    void aRefreshMovesTheStepAStoppedHireLeft() {
        chatSpeaks(MAIN, MAIN_SESSION);
        aPmEnded(MAIN, MAINS_PM);
        PlanId plan = planEnteredBy(MAINS_PM);
        assertEquals(-1, record.ledger().currentStep(plan).orElseThrow(), "BEFORE: nothing has passed");
        assertEquals("bar 0/2; row 0/2; whole 0/2", shown(), "BEFORE the refresh the page shows nothing passed");

        String handedOn = handedOnToMain();
        JsonNode pending = stepOf(mainLists("{\"action\":\"list\"}"), plan);
        assertEquals("compile_workspace", pending.path("tool").asText(), "the pending step as the list names it");
        mainMakesTheCallOf(pending);

        assertAll(
            () -> assertTrue(handedOn.contains(Order.Kind.REFRESH.words("")), "the order's words are handed on: " + handedOn),
            () -> assertTrue(handedOn.contains("plan_steps action list"), "the words name the call: " + handedOn),
            () -> assertEquals(0, record.ledger().currentStep(plan).orElseThrow(), "the plan moved by exactly one step"),
            () -> assertEquals("run_tests", record.ledger().nextStep(plan).orElseThrow().tool(), "and stands before the next one"),
            () -> assertEquals("bar 1/2; row 1/2; whole 1/2", shown(), "the bar's passed, the deliverable's row and the whole rose by one; entered and total stayed"));
    }

    @Test
    @DisplayName("CONTROL: the same gate call, while the owner hire has NOT ended, changes nothing: the step stays pending and the page shows what it showed")
    void aCallWhileTheOwnerStillRunsChangesNothing() {
        chatSpeaks(MAIN, MAIN_SESSION);
        HireRegistry hires = HireRegistry.shared();
        PlanId plan;
        JsonNode pending;
        String before;
        try (HireRegistry.Registration running = hires.begin("pm", "FX-E5 " + RUNNING_PM, "", MAIN, Optional.empty())) {
            hires.planOpened(RUNNING_PM);
            plan = planEnteredBy(RUNNING_PM);
            before = shown();
            pending = stepOf(mainLists("{\"action\":\"list\"}"), plan);

            mainMakesTheCallOf(pending);

            PlanId whileRunning = plan;
            String shownBefore = before;
            assertAll(
                () -> assertEquals(-1, record.ledger().currentStep(whileRunning).orElseThrow(), "the chat moved a plan whose owner still runs"),
                () -> assertEquals(shownBefore, shown(), "the page changed"));
        }
        // the control that the call is the right one: with the owner ended it moves the plan
        mainMakesTheCallOf(pending);
        assertEquals(0, record.ledger().currentStep(plan).orElseThrow(), "CONTROL: the very call did not move the plan once the owner had ended");
        assertFalse(before.equals(shown()), "CONTROL: the page did not change either");
    }

    @Test
    @DisplayName("a call of another tool than the pending step's declared one changes nothing, even though the owner hire ended; the declared tool then moves it")
    void aCallOfAnotherToolChangesNothing() {
        chatSpeaks(MAIN, MAIN_SESSION);
        aPmEnded(MAIN, MAINS_PM);
        PlanId plan = planEnteredBy(MAINS_PM);
        String before = shown();
        JsonNode pending = stepOf(mainLists("{\"action\":\"list\"}"), plan);

        mainCalls("get_diagnostics", pending.path("arguments"));
        mainCalls("run_tests", json("{}"));

        assertAll(
            () -> assertEquals(-1, record.ledger().currentStep(plan).orElseThrow(), "a call of a tool the step did not declare moved the plan"),
            () -> assertEquals(before, shown(), "the page changed"));
        mainMakesTheCallOf(pending);
        assertEquals(0, record.ledger().currentStep(plan).orElseThrow(), "CONTROL: the declared tool did not move the plan");
    }

    @Test
    @DisplayName("a plan of another chat's ended pm is not in main's plain list, is named with its owner by list all=true, and main's gate call of its step moves nothing")
    void anotherChatsPlanIsNamedButNotMoved() {
        chatSpeaks(MAIN, MAIN_SESSION);
        chatSpeaks(OTHER_CHAT, OTHER_SESSION);
        aPmEnded(OTHER_CHAT, OTHERS_PM);
        PlanId plan = planEnteredBy(OTHERS_PM);
        String before = shown();

        JsonNode plain = mainLists("{\"action\":\"list\"}");
        JsonNode everyones = mainLists("{\"action\":\"list\",\"all\":true}");
        JsonNode pending = stepOf(everyones, plan);
        mainMakesTheCallOf(pending);

        assertAll(
            () -> assertTrue(rowOf(plain, plan).isMissingNode(), "main's plain list names another chat's plan: " + plain),
            () -> assertEquals(OTHERS_PM, rowOf(everyones, plan).path("owner").asText(), "list all=true names the plan with its owner"),
            () -> assertEquals("compile_workspace", pending.path("tool").asText(), "list all=true names the step"),
            () -> assertEquals(-1, record.ledger().currentStep(plan).orElseThrow(), "main moved another chat's plan"),
            () -> assertEquals(before, shown(), "the page changed"));
    }

    @Test
    @DisplayName("a plan whose owner no registered hire has (its lineage cannot be proved) is named by list all=true and main's gate call of its step moves nothing")
    void aPlanOfUnprovableLineageIsNamedButNotMoved() {
        chatSpeaks(MAIN, MAIN_SESSION);
        PlanId plan = planEnteredBy(UNKNOWN_LINEAGE);
        String before = shown();

        JsonNode everyones = mainLists("{\"action\":\"list\",\"all\":true}");
        JsonNode pending = stepOf(everyones, plan);
        mainMakesTheCallOf(pending);

        assertAll(
            () -> assertEquals(UNKNOWN_LINEAGE, rowOf(everyones, plan).path("owner").asText(), "list all=true names the plan with its owner"),
            () -> assertEquals(-1, record.ledger().currentStep(plan).orElseThrow(), "main moved a plan whose lineage it cannot prove"),
            () -> assertEquals(before, shown(), "the page changed"));
    }

    @Test
    @DisplayName("the words of a refresh ask plan_steps action list all=true and tell the agent that a step of a plan whose lineage it cannot prove is not moved and is named to him")
    void theWordsOfARefreshAskForEveryPlansAndNameWhatIsNotMoved() {
        String words = Order.Kind.REFRESH.words("");

        assertAll(
            () -> assertTrue(words.contains("plan_steps action list all=true"), "the words do not ask for every plan: " + words),
            () -> assertTrue(words.contains("name it to me with its plan id"), "the words do not name the step that is not moved: " + words));
    }

    @Test
    @DisplayName("the words of a refresh say that a call which moves nothing is not refused, that the ledger says nothing of it, and to ask plan_steps action list again")
    void theWordsOfARefreshSayAMoveThatMovesNothingIsNotRefused() {
        String words = Order.Kind.REFRESH.words("");

        assertAll(
            () -> assertTrue(words.contains("moves nothing"), "the words do not say that the call moves nothing: " + words),
            () -> assertTrue(words.contains("ask plan_steps action list again after your call"), "the words do not ask for a second list: " + words),
            () -> assertFalse(words.contains("refused"), "the words still say refused: " + words),
            () -> assertTrue(words.contains("name it to me with its plan id"), "the words do not name the step that is not moved: " + words));
    }

    @Test
    @DisplayName("E3: the words of a refresh say 'is not moved' exactly once")
    void theWordsOfARefreshSayIsNotMovedOnce() {
        String words = Order.Kind.REFRESH.words("");

        int count = 0;
        for (int i = words.indexOf("is not moved"); i >= 0; i = words.indexOf("is not moved", i + 1)) {
            count++;
        }
        assertEquals(1, count, "the words say 'is not moved' " + count + " times: " + words);
    }
}
