package org.jawata.mcp.execution;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Optional;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 28i R-A5 and R-A5b, TB1: the registry says whether the plan of a hire has been superseded, that is whether the hire has ended and a later
 * hire was issued with {@code fixes} naming it. The registry keeps that act as a link from the corrected plan to the fixing hire's plan, which
 * the hire writes when it opens its plan; the tests write the link the same way. A judgement word, even accepted-with-fix, is no link: a
 * lead's commit by plan id and the person's answer write it too, and name no later hire. Each test owns its registry, so no other test class
 * writes into it.
 */
class HireRegistrySupersededTest {

    /** The act of a hire issued with {@code fixes} naming {@code plan}: the link from the corrected plan to the new hire's own plan. */
    private static void aLaterHireNames(HireRegistry hires, String plan) {
        hires.noteFixes(plan, "plan-later-hire-of-" + plan);
    }

    /** A hire of {@code plan} that ran and ended on this thread. */
    private static void anEndedHire(HireRegistry hires, String plan) {
        try (HireRegistry.Registration ran = hires.begin("pm", "superseded " + plan, "", "superseded-chat", Optional.empty())) {
            hires.planOpened(plan);
        }
    }

    @Test
    @DisplayName("a plan named in a later hire's fixes is superseded once its owner hire has ended")
    void aPlanNamedInALaterHiresFixesIsSupersededOnceItsOwnerEnded() {
        HireRegistry hires = new HireRegistry();
        anEndedHire(hires, "plan-sup-ended");
        aLaterHireNames(hires, "plan-sup-ended");

        assertTrue(hires.isSupersededByFix("plan-sup-ended"), "the owner ended and a later hire names it in fixes");
    }

    @Test
    @DisplayName("a plan whose owner hire still runs is not superseded, even when a later hire names it")
    void aPlanWhoseOwnerStillRunsIsNotSuperseded() {
        HireRegistry hires = new HireRegistry();
        try (HireRegistry.Registration running = hires.begin("pm", "superseded plan-sup-running", "", "superseded-chat", Optional.empty())) {
            hires.planOpened("plan-sup-running");
            aLaterHireNames(hires, "plan-sup-running");

            assertFalse(hires.isSupersededByFix("plan-sup-running"), "its owner still runs");
        }
    }

    @Test
    @DisplayName("a plan no hire names in fixes is not superseded, whether its owner ended or never ran; accepted and rejected alone do not supersede")
    void aPlanNoHireNamesIsNotSuperseded() {
        HireRegistry hires = new HireRegistry();
        anEndedHire(hires, "plan-sup-orphan");
        anEndedHire(hires, "plan-sup-accepted");
        hires.judge("plan-sup-accepted", new Judgement(Judgement.By.PERSON, Judgement.ACCEPTED, Optional.empty(), Optional.empty()));
        anEndedHire(hires, "plan-sup-rejected");
        hires.judge("plan-sup-rejected", new Judgement(Judgement.By.PERSON, Judgement.REJECTED, Optional.empty(), Optional.empty()));

        assertFalse(hires.isSupersededByFix("plan-sup-orphan"), "an ended hire nobody names");
        assertFalse(hires.isSupersededByFix("plan-sup-accepted"), "accepted is not a fix to come");
        assertFalse(hires.isSupersededByFix("plan-sup-rejected"), "rejected is not a fix to come");
        assertFalse(hires.isSupersededByFix("plan-sup-never-ran"), "a plan the registry never saw");
        assertFalse(hires.isSupersededByFix(""), "no plan id");
        assertFalse(hires.isSupersededByFix(null), "no plan id");
    }

    @Test
    @DisplayName("a plan a lead or the person judged accepted-with-fix, with no hire's fixes naming it, is not superseded though its owner ended")
    void aJudgementWithNoLinkDoesNotSupersede() {
        HireRegistry hires = new HireRegistry();
        anEndedHire(hires, "plan-sup-lead-judged");
        hires.judge("plan-sup-lead-judged", new Judgement(Judgement.By.LEAD, Judgement.ACCEPTED_WITH_FIX, Optional.empty(), Optional.empty()));
        anEndedHire(hires, "plan-sup-person-judged");
        hires.judge("plan-sup-person-judged", new Judgement(Judgement.By.PERSON, Judgement.ACCEPTED_WITH_FIX, Optional.empty(), Optional.empty()));

        assertFalse(hires.isSupersededByFix("plan-sup-lead-judged"), "a lead's commit by plan id names no later hire");
        assertFalse(hires.isSupersededByFix("plan-sup-person-judged"), "the person's answer names no later hire");
    }
}
