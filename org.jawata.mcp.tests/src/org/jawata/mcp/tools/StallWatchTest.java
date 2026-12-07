package org.jawata.mcp.tools;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Optional;

import org.jawata.mcp.execution.HireRegistry;
import org.jawata.mcp.models.ToolResponse;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Sprint 28h, Stage 27, row (z28), the second ceiling as the hire tool carries it: a watchdog the hire tool starts stops a hire that has shown no
 * sign of life past the ceiling the host sets, and the answer of a hire stopped that way says it was a stall and for how long, where a person's
 * stop is still answered as the person's.
 */
class StallWatchTest {

    @Test
    @DisplayName("28h z28: the watchdog tick stops a hire quiet past the ceiling the host set and answers it as a stall with the seconds; with the ceiling off nothing is stopped")
    void aQuietHireIsStoppedByTheTickAndAnsweredAsAStall() throws Exception {
        HireRegistry hires = HireRegistry.shared();
        try (HireRegistry.Registration quiet = hires.begin("developer", "z28 watch quiet", "", "", Optional.empty())) {
            hires.planOpened("plan-z28-watch-quiet");
            Thread.sleep(1_300);

            HireTool.watchForStalls(0);
            List<String> whenOff = HireTool.stopQuietHires();
            HireTool.watchForStalls(1);
            List<String> stopped = HireTool.stopQuietHires();
            Thread.interrupted();
            ToolResponse answer = HireTool.stoppedAnswer(quiet);

            assertAll(
                () -> assertEquals(List.of(), whenOff, "CONTROL: a hire was stopped with the ceiling off"),
                () -> assertEquals(1, stopped.size(), "the quiet hire was not stopped by the tick: " + stopped),
                () -> assertFalse(answer.isSuccess()),
                () -> assertEquals("HIRE_STALLED", answer.getError().getCode()),
                () -> assertTrue(answer.getError().getMessage().contains("no sign of life"), "the answer does not say it was a stall: " + answer.getError().getMessage()));
        } finally {
            HireTool.watchForStalls(0);
        }
    }

    @Test
    @DisplayName("28h z28: the watchdog tick tells that a quiet hire is stalled, before the second ceiling stops it; a hire quiet for less than the first ceiling is told of nothing")
    void theTickTellsAQuietHireIsStalled() throws Exception {
        HireRegistry hires = HireRegistry.shared();
        List<HireRegistry.Event> heard = new java.util.concurrent.CopyOnWriteArrayList<>();
        Runnable unsubscribe = hires.subscribe(heard::add);
        try (HireRegistry.Registration quiet = hires.begin("developer", "z28 watch tells", "", "", Optional.empty())) {
            hires.planOpened("plan-z28-watch-tells");
            Thread.sleep(1_300);

            HireTool.watchForStalls(0);
            HireTool.stopQuietHires();
            long whenTheCeilingIsOff = heard.stream().filter(event -> "stalled".equals(event.kind()) && "plan-z28-watch-tells".equals(event.planId())).count();
            HireTool.watchForStalls(1);
            HireTool.stopQuietHires();
            Thread.interrupted();
            long afterTheTick = heard.stream().filter(event -> "stalled".equals(event.kind()) && "plan-z28-watch-tells".equals(event.planId())).count();

            assertAll(
                () -> assertEquals(0, whenTheCeilingIsOff, "CONTROL: a hire quiet for 1 s was told as stalled at the first ceiling of five minutes"),
                () -> assertEquals(1, afterTheTick, "the tick did not tell the quiet hire was stalled"));
        } finally {
            HireTool.watchForStalls(0);
            unsubscribe.run();
        }
    }

    @Test
    @DisplayName("28h D58 (c): a hire stopped for running past its context limit answers with that, its progress lines and a successor for the rest; the lead's report says when a hire reached its limit")
    void aHireStoppedAtItsLimitSaysSo() throws Exception {
        HireRegistry hires = HireRegistry.shared();
        ToolResponse[] answered = new ToolResponse[1];
        Thread hire = new Thread(() -> {
            try (HireRegistry.Registration running = hires.begin("developer", "d58c cut answer", "", "", Optional.empty())) {
                hires.planOpened("plan-d58c-cut-answer");
                running.replaceAt(1_000);
                hires.noteText("STEP: wrote the first file\n");
                hires.noteUsage(java.util.OptionalLong.of(1_300), java.util.OptionalDouble.empty());
                answered[0] = HireTool.stoppedAnswer(running);
            }
        });
        hire.start();
        hire.join(10_000);

        com.fasterxml.jackson.databind.node.ObjectNode ended = new com.fasterxml.jackson.databind.ObjectMapper().createObjectNode();
        ended.put("replacement", "this hire reached its limit");
        String report = org.jawata.mcp.execution.HireReport.of(
            new HireRegistry.Event("ended", "plan-d58c-cut-answer", "Ada", "developer", "d58c", "", ended, true), List.of());

        assertAll(
            () -> assertEquals("HIRE_AT_LIMIT", answered[0].getError().getCode()),
            () -> assertTrue(answered[0].getError().getMessage().contains("1300"), answered[0].getError().getMessage()),
            () -> assertTrue(answered[0].getError().getMessage().contains("wrote the first file"), answered[0].getError().getMessage()),
            () -> assertTrue(report.contains("Context limit: this hire reached its limit"), report));
    }

    @Test
    @DisplayName("28h z28: a hire stopped by the person is answered as the person's stop, not as a stall")
    void aPersonsStopIsStillThePersons() throws Exception {
        HireRegistry hires = HireRegistry.shared();
        try (HireRegistry.Registration stoppedByPerson = hires.begin("developer", "z28 watch person", "", "", Optional.empty())) {
            hires.planOpened("plan-z28-watch-person");
            hires.stopTree("plan-z28-watch-person", null);
            Thread.interrupted();

            ToolResponse answer = HireTool.stoppedAnswer(stoppedByPerson);

            assertAll(
                () -> assertEquals("HIRE_STOPPED", answer.getError().getCode()),
                () -> assertTrue(answer.getError().getMessage().contains("Agent Control"), "the person's stop lost its wording: " + answer.getError().getMessage()));
        }
    }

    @Test
    @DisplayName("28hb-73 (K22): a hire stopped as stalled, or by the person, hands up the progress lines it wrote; one that wrote none says so, and is not left with the stop alone")
    void aStoppedHireHandsUpWhatItSaidItHadDone() throws Exception {
        HireRegistry hires = HireRegistry.shared();
        ToolResponse stalledAnswer;
        ToolResponse personsAnswer;
        ToolResponse silentAnswer;
        try (HireRegistry.Registration stalled = hires.begin("pm", "k22 stalled lead", "", "", Optional.empty())) {
            hires.planOpened("plan-k22-stalled");
            hires.noteText("STEP: the take-back fix is committed\nSTEP: the full suite is running under the test manager\n");
            Thread.sleep(1_300);
            HireTool.watchForStalls(1);
            HireTool.stopQuietHires();
            Thread.interrupted();
            stalledAnswer = HireTool.stoppedAnswer(stalled);
        } finally {
            HireTool.watchForStalls(0);
        }
        try (HireRegistry.Registration byPerson = hires.begin("pm", "k22 stopped lead", "", "", Optional.empty())) {
            hires.planOpened("plan-k22-person");
            hires.noteText("STEP: three rows are fixed\n");
            hires.stopTree("plan-k22-person", null);
            Thread.interrupted();
            personsAnswer = HireTool.stoppedAnswer(byPerson);
        }
        try (HireRegistry.Registration silent = hires.begin("pm", "k22 silent lead", "", "", Optional.empty())) {
            hires.planOpened("plan-k22-silent");
            hires.stopTree("plan-k22-silent", null);
            Thread.interrupted();
            silentAnswer = HireTool.stoppedAnswer(silent);
        }

        String stalledSaid = stalledAnswer.getError().getMessage();
        String personsSaid = personsAnswer.getError().getMessage();
        String silentSaid = silentAnswer.getError().getMessage();
        assertAll(
            () -> assertEquals("HIRE_STALLED", stalledAnswer.getError().getCode()),
            () -> assertTrue(stalledSaid.contains("the take-back fix is committed"), "the stalled hire's first progress line is not handed up: " + stalledSaid),
            () -> assertTrue(stalledSaid.contains("the full suite is running under the test manager"), "its last progress line is not handed up: " + stalledSaid),
            () -> assertEquals("HIRE_STOPPED", personsAnswer.getError().getCode()),
            () -> assertTrue(personsSaid.contains("three rows are fixed"), "the progress line of a hire the person stopped is not handed up: " + personsSaid),
            () -> assertTrue(silentSaid.contains("no progress line"), "a stopped hire that wrote nothing does not say so: " + silentSaid));
    }
}
