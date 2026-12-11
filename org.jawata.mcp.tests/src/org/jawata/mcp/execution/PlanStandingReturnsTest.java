package org.jawata.mcp.execution;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Optional;

import org.jawata.mcp.learn.PlanLedger;
import org.jawata.mcp.learn.PlannedStep;
import org.jawata.mcp.learn.Standing;
import org.jawata.mcp.step.GateOutcome;
import org.jawata.mcp.step.PlanId;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * Sprint 28h-bugfixes 28hb-13: a plan's standing counts how many times its pm was sent back to the plan at its current step. The count is
 * shown from the second return on, restarts when the step passes, is kept in the plan file, and never blocks a send-back.
 */
class PlanStandingReturnsTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private final HireRegistry hires = HireRegistry.shared();

    @TempDir
    Path directory;

    private static JsonNode empty() {
        return JSON.createObjectNode();
    }

    private static PlannedStep checked(String title, String tool) {
        return new PlannedStep(title, tool, empty(), null, false, false);
    }

    private static GateOutcome passedGate(String tool) {
        return new GateOutcome(tool, empty(), 0, true);
    }

    /** Enters a plan of three checked steps in this ledger, owned by this lead, and returns its id. */
    private static PlanId threeSteps(PlanLedger plans, String leadId) {
        PlanId id = plans.openSprint("the sprint of " + leadId,
            "", List.of(checked("Compile", "compile_workspace"), checked("Diagnose", "get_diagnostics"), checked("Test", "run_tests")));
        plans.ownedBy(id, leadId);
        return id;
    }

    private static Standing standing(PlanLedger plans, String lead) {
        return plans.standingOf(lead).orElseThrow();
    }

    private static List<String> namesOf(Iterator<String> names) {
        List<String> all = new ArrayList<>();
        names.forEachRemaining(all::add);
        return all;
    }

    @Test
    @DisplayName("28hb-13: the first send-back of a plan at an open step counts one return and the standing does not show the count yet")
    void theFirstSendBackCountsOneAndShowsNothing() {
        PlanLedger plans = new PlanLedger();
        String lead = "d13-first";
        threeSteps(plans, lead);

        assertTrue(PlanStandingSendBack.of(plans, hires, lead).isPresent(), "CONTROL: the open plan was not sent back");

        Standing standing = standing(plans, lead);
        assertAll(
            () -> assertEquals(1, standing.returns(), "the first send-back was not counted"),
            () -> assertFalse(standing.asMap().containsKey("returns"), "the count was shown at the first return"));
    }

    @Test
    @DisplayName("28hb-13: the second send-back at the same step counts two and shows it, and the third counts three, with the plan sent back every time")
    void theSecondAndThirdSendBackShowTheCount() {
        PlanLedger plans = new PlanLedger();
        String lead = "d13-grows";
        threeSteps(plans, lead);

        assertTrue(PlanStandingSendBack.of(plans, hires, lead).isPresent(), "the first ask did not send the plan back");
        assertTrue(PlanStandingSendBack.of(plans, hires, lead).isPresent(), "the second ask did not send the plan back");
        Standing second = standing(plans, lead);
        assertAll(
            () -> assertEquals(2, second.returns(), "the second send-back did not count two"),
            () -> assertEquals(2, second.asMap().get("returns"), "the second return was not shown in the map"));

        assertTrue(PlanStandingSendBack.of(plans, hires, lead).isPresent(), "the third ask did not send the plan back");
        Standing third = standing(plans, lead);
        assertAll(
            () -> assertEquals(3, third.returns(), "the third send-back did not count three"),
            () -> assertEquals(3, third.asMap().get("returns"), "the third return was not shown in the map"));
    }

    @Test
    @DisplayName("28hb-13: when the plan's step passes between two send-backs the count restarts at one and is not shown")
    void theCountRestartsWhenTheStepPasses() {
        PlanLedger plans = new PlanLedger();
        String lead = "d13-restart";
        PlanId id = threeSteps(plans, lead);

        assertTrue(PlanStandingSendBack.of(plans, hires, lead).isPresent(), "the first ask did not send the plan back");
        assertTrue(PlanStandingSendBack.of(plans, hires, lead).isPresent(), "the second ask did not send the plan back");
        plans.advanceIfGatePassed(id, passedGate("compile_workspace"));
        assertTrue(PlanStandingSendBack.of(plans, hires, lead).isPresent(), "the ask after the step passed did not send the plan back");

        Standing standing = standing(plans, lead);
        assertAll(
            () -> assertEquals(1, standing.returns(), "the count did not restart when the step passed"),
            () -> assertFalse(standing.asMap().containsKey("returns"), "the restarted count was shown at one"));
    }

    @Test
    @DisplayName("28hb-13: a count made at a step that has since passed is not shown at the next step, before any new send-back")
    void aCountOfAPassedStepIsNotShownAtTheNextStep() {
        PlanLedger plans = new PlanLedger();
        String lead = "d13-stale";
        PlanId id = threeSteps(plans, lead);
        assertTrue(PlanStandingSendBack.of(plans, hires, lead).isPresent(), "the first ask did not send the plan back");
        assertTrue(PlanStandingSendBack.of(plans, hires, lead).isPresent(), "the second ask did not send the plan back");
        assertEquals(2, standing(plans, lead).returns(), "CONTROL: two send-backs were not counted as two");

        plans.advanceIfGatePassed(id, passedGate("compile_workspace"));

        Standing standing = standing(plans, lead);
        assertAll(
            () -> assertEquals(0, standing.returns(), "the count of the step that passed was shown at the next step"),
            () -> assertFalse(standing.asMap().containsKey("returns"), "the count of the step that passed was put in the map"));
    }

    @Test
    @DisplayName("28hb-13: a closed plan and a plan with every step passed are not sent back and are not counted")
    void aClosedPlanAndAFinishedPlanAreNotCounted() {
        PlanLedger plans = new PlanLedger();
        String closedLead = "d13-closed";
        PlanId closed = threeSteps(plans, closedLead);
        assertTrue(PlanStandingSendBack.of(plans, hires, closedLead).isPresent(), "CONTROL: the open plan was not sent back");
        plans.close(closed);

        assertEquals(Optional.empty(), PlanStandingSendBack.of(plans, hires, closedLead), "a closed plan was sent back");
        assertEquals(1, standing(plans, closedLead).returns(), "the ask of a closed plan was counted");

        String doneLead = "d13-done";
        PlanId done = threeSteps(plans, doneLead);
        plans.advanceIfGatePassed(done, passedGate("compile_workspace"));
        plans.advanceIfGatePassed(done, passedGate("get_diagnostics"));
        plans.advanceIfGatePassed(done, passedGate("run_tests"));

        assertEquals(Optional.empty(), PlanStandingSendBack.of(plans, hires, doneLead), "a plan with every step passed was sent back");
        assertEquals(0, standing(plans, doneLead).returns(), "the ask of a finished plan was counted");
    }

    @Test
    @DisplayName("28hb-13: the count survives a restart: a second ledger on the same plan file reports the same count for the same owner")
    void theCountSurvivesARestart() {
        Path file = directory.resolve("plans.json");
        PlanLedger first = new PlanLedger(file);
        String lead = "d13-persist";
        threeSteps(first, lead);
        assertTrue(PlanStandingSendBack.of(first, hires, lead).isPresent(), "the first ask did not send the plan back");
        assertTrue(PlanStandingSendBack.of(first, hires, lead).isPresent(), "the second ask did not send the plan back");

        PlanLedger second = new PlanLedger(file);

        Standing restored = standing(second, lead);
        assertAll(
            () -> assertEquals(2, restored.returns(), "the count did not survive the restart"),
            () -> assertEquals(2, restored.asMap().get("returns"), "the restored count was not shown in the map"));
    }

    @Test
    @DisplayName("28hb-13: a plan file written before the count restores with no returns")
    void aPlanFileWithoutTheCountRestoresWithNoReturns() throws IOException {
        Path file = directory.resolve("plans.json");
        PlanLedger first = new PlanLedger(file);
        String lead = "d13-oldfile";
        threeSteps(first, lead);
        assertTrue(PlanStandingSendBack.of(first, hires, lead).isPresent(), "the first ask did not send the plan back");
        assertTrue(PlanStandingSendBack.of(first, hires, lead).isPresent(), "the second ask did not send the plan back");

        JsonNode root = JSON.readTree(Files.readAllBytes(file));
        List<String> removed = new ArrayList<>();
        for (JsonNode plan : root.path("plans")) {
            ObjectNode stored = (ObjectNode) plan;
            for (String key : namesOf(stored.fieldNames())) {
                if (key.toLowerCase().startsWith("return")) {
                    removed.add(key);
                    stored.remove(key);
                }
            }
        }
        Files.write(file, JSON.writeValueAsBytes(root));

        PlanLedger second = new PlanLedger(file);

        Standing restored = standing(second, lead);
        assertAll(
            () -> assertEquals(0, restored.returns(), "a plan file without the count did not restore with no returns (keys removed: " + removed + ")"),
            () -> assertFalse(restored.asMap().containsKey("returns"), "a plan file without the count showed a count"));
    }

    @Test
    @DisplayName("28hb-13: the count blocks nothing: after five send-backs the standing still lets the lead go on and the plan is still sent back")
    void theCountBlocksNothing() {
        PlanLedger plans = new PlanLedger();
        String lead = "d13-nolimit";
        threeSteps(plans, lead);

        for (int ask = 1; ask <= 5; ask++) {
            assertTrue(PlanStandingSendBack.of(plans, hires, lead).isPresent(), "ask " + ask + " of 5 did not send the plan back");
        }

        Standing standing = standing(plans, lead);
        assertAll(
            () -> assertEquals(5, standing.returns(), "five send-backs were not counted as five"),
            () -> assertTrue(standing.canGoOn(), "the count held the lead"),
            () -> assertTrue(PlanStandingSendBack.of(plans, hires, lead).isPresent(), "the sixth ask did not send the plan back"));
    }

    @Test
    @DisplayName("28hb-13: a lead with two plans has the newest one counted and the older one left alone")
    void theNewestPlanOfALeadIsTheOneCounted() {
        PlanLedger plans = new PlanLedger();
        String lead = "d13-two-plans";
        PlanId older = threeSteps(plans, lead);
        plans.close(older);
        PlanId newer = threeSteps(plans, lead);
        plans.advanceIfGatePassed(newer, passedGate("compile_workspace"));

        assertTrue(PlanStandingSendBack.of(plans, hires, lead).isPresent(), "the lead was not sent back");

        assertAll(
            () -> assertEquals(1, standing(plans, lead).returns(), "the newest plan was not the one counted"),
            () -> assertEquals(1, standing(plans, lead).passed(), "the standing is not the newest plan's"),
            () -> assertEquals(-1, plans.currentStep(older).getAsInt(), "CONTROL: the older plan moved"));
    }

    @Test
    @DisplayName("28hb-13: a lead without a plan is not sent back and has no standing")
    void aLeadWithoutAPlanIsNotSentBack() {
        PlanLedger plans = new PlanLedger();
        String lead = "d13-no-plan";

        assertAll(
            () -> assertEquals(Optional.empty(), PlanStandingSendBack.of(plans, hires, lead), "a lead without a plan was sent back"),
            () -> assertTrue(plans.standingOf(lead).isEmpty(), "a lead without a plan has a standing"));
    }

    @Test
    @DisplayName("28hb-13 (K11): the second send-back at one step is told to whoever hired the pm, once, with the count; the first and the third are not told")
    void theSecondSendBackIsToldToThePmsHirerOnce() {
        PlanLedger plans = new PlanLedger();
        String pmPlan = "k11-pm-plan";
        threeSteps(plans, pmPlan);
        List<HireRegistry.Event> heard = new java.util.concurrent.CopyOnWriteArrayList<>();
        Runnable unsubscribe = hires.subscribe(heard::add);
        try (HireRegistry.Registration pm = hires.begin("pm", "k11 the sprint", "", "k11-main", Optional.empty())) {
            hires.planOpened(pmPlan);

            PlanStandingSendBack.of(plans, hires, pmPlan);
            long afterTheFirst = heard.stream().filter(event -> "returned".equals(event.kind()) && pmPlan.equals(event.planId())).count();
            PlanStandingSendBack.of(plans, hires, pmPlan);
            long afterTheSecond = heard.stream().filter(event -> "returned".equals(event.kind()) && pmPlan.equals(event.planId())).count();
            PlanStandingSendBack.of(plans, hires, pmPlan);
            long afterTheThird = heard.stream().filter(event -> "returned".equals(event.kind()) && pmPlan.equals(event.planId())).count();

            Optional<HireRegistry.Event> told = heard.stream().filter(event -> "returned".equals(event.kind())).findFirst();
            assertAll(
                () -> assertEquals(0, afterTheFirst, "the first send-back was told"),
                () -> assertEquals(1, afterTheSecond, "the second send-back at the same step was not told"),
                () -> assertEquals(1, afterTheThird, "the third send-back was told again"),
                () -> assertEquals("k11-main", told.map(HireRegistry.Event::leadId).orElse(""), "it was not told as a hire of the pm's hirer"),
                () -> assertEquals("pm", told.map(HireRegistry.Event::seat).orElse(""), "the event does not name the pm's seat"),
                () -> assertEquals(2, told.map(event -> event.answer().path("returns").asInt()).orElse(0), "the event does not carry the count"),
                () -> assertEquals("Compile", told.map(event -> event.answer().path("next").path("title").asText()).orElse(""),
                    "the event does not carry the step the plan stands at"));
        } finally {
            unsubscribe.run();
        }
    }
}
