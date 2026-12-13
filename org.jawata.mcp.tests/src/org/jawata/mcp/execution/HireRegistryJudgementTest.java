package org.jawata.mcp.execution;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * FX-E1d: the registry is the one owner of what a person or a lead decided about a hire's result. It is tested on a registry the test
 * owns, so no other test class writes into it.
 */
class HireRegistryJudgementTest {

    private static Judgement by(Judgement.By who, String word) {
        return new Judgement(who, word, Optional.empty(), Optional.empty());
    }

    @Test
    @DisplayName("a plan nobody judged has no judgement")
    void aPlanNobodyJudgedHasNone() {
        assertTrue(new HireRegistry().judgementOf("judged-none").isEmpty());
    }

    @Test
    @DisplayName("after the person accepts a plan, the registry gives back that judgement: by the person, word accepted")
    void aJudgementIsGivenBack() {
        HireRegistry hires = new HireRegistry();
        hires.judge("judged-one", by(Judgement.By.PERSON, Judgement.ACCEPTED));
        Optional<Judgement> kept = hires.judgementOf("judged-one");
        assertAll(
            () -> assertTrue(kept.isPresent(), "the judgement was not kept"),
            () -> assertEquals(Judgement.By.PERSON, kept.orElseThrow().by()),
            () -> assertEquals("accepted", kept.orElseThrow().word()));
    }

    @Test
    @DisplayName("a second judgement of the same plan replaces the first: the latest act wins")
    void theLatestActWins() {
        HireRegistry hires = new HireRegistry();
        hires.judge("judged-two", by(Judgement.By.PERSON, Judgement.ACCEPTED));
        hires.judge("judged-two", by(Judgement.By.LEAD, Judgement.ACCEPTED_WITH_FIX));
        Judgement kept = hires.judgementOf("judged-two").orElseThrow();
        assertAll(
            () -> assertEquals(Judgement.By.LEAD, kept.by()),
            () -> assertEquals("accepted-with-fix", kept.word()));
    }

    @Test
    @DisplayName("the three words are accepted, rejected and accepted-with-fix")
    void theThreeWords() {
        assertAll(
            () -> assertEquals("accepted", Judgement.ACCEPTED),
            () -> assertEquals("rejected", Judgement.REJECTED),
            () -> assertEquals("accepted-with-fix", Judgement.ACCEPTED_WITH_FIX));
    }

    @Test
    @DisplayName("judging a plan tells a listener with an event of kind judged that names the plan")
    void judgingTellsTheListeners() {
        HireRegistry hires = new HireRegistry();
        List<String> heard = new CopyOnWriteArrayList<>();
        Runnable listening = hires.subscribe(event -> heard.add(event.kind() + ":" + event.planId()));
        try {
            hires.judge("judged-told", by(Judgement.By.PERSON, Judgement.REJECTED));
        } finally {
            listening.run();
        }
        assertTrue(heard.contains("judged:judged-told"), "the listener did not hear the judgement; it heard " + heard);
    }

    @Test
    @DisplayName("a lead is told the judgement of a hire's answer: a line Judgement: <word> by the <lead>, with no commit and no reason when it has none")
    void theReportTellsTheJudgementWord() throws Exception {
        com.fasterxml.jackson.databind.JsonNode answer = new com.fasterxml.jackson.databind.ObjectMapper()
            .readTree("{\"judgement\":{\"by\":\"LEAD\",\"word\":\"accepted-with-fix\"}}");

        String report = HireReport.of(new HireRegistry.Event("finished", "plan-j1", "Dora", "developer", "brief", "", answer), List.of());

        String line = report.lines().filter(each -> each.startsWith("Judgement:")).findFirst().orElse("(no Judgement line)");
        assertAll(
            () -> assertEquals("Judgement: accepted-with-fix by the lead", line),
            () -> org.junit.jupiter.api.Assertions.assertFalse(report.contains("Verdict:"), "a judgement is not the audit verdict: " + report));
    }

    @Test
    @DisplayName("the Judgement line names the commit in brackets and the reason after a colon when the answer has them")
    void theReportTellsTheCommitAndTheReason() throws Exception {
        com.fasterxml.jackson.databind.JsonNode answer = new com.fasterxml.jackson.databind.ObjectMapper()
            .readTree("{\"judgement\":{\"by\":\"PERSON\",\"word\":\"accepted\",\"commit\":\"abc123\",\"why\":\"kept the passing files\"}}");

        String report = HireReport.of(new HireRegistry.Event("finished", "plan-j2", "Dora", "developer", "brief", "", answer), List.of());

        String line = report.lines().filter(each -> each.startsWith("Judgement:")).findFirst().orElse("(no Judgement line)");
        assertEquals("Judgement: accepted by the person (commit abc123): kept the passing files", line);
    }

    @Test
    @DisplayName("CONTROL: an answer with only the audit's verdict prints Verdict: and no Judgement line")
    void theAuditVerdictIsNoJudgement() throws Exception {
        com.fasterxml.jackson.databind.JsonNode answer = new com.fasterxml.jackson.databind.ObjectMapper().readTree("{\"verdict\":\"SIGN-OFF\"}");

        String report = HireReport.of(new HireRegistry.Event("finished", "plan-j3", "Dora", "developer", "brief", "", answer), List.of());

        assertAll(
            () -> assertTrue(report.contains("Verdict: SIGN-OFF"), report),
            () -> org.junit.jupiter.api.Assertions.assertFalse(report.contains("Judgement:"), "a Judgement line for an audit verdict: " + report));
    }

    @Test
    @DisplayName("the judgement of one plan is not the judgement of another")
    void aJudgementBelongsToItsPlan() {
        HireRegistry hires = new HireRegistry();
        hires.judge("judged-here", by(Judgement.By.PERSON, Judgement.ACCEPTED));
        assertAll(
            () -> assertTrue(hires.judgementOf("judged-here").isPresent()),
            () -> assertTrue(hires.judgementOf("judged-elsewhere").isEmpty(), "another plan was judged too"));
    }
}
