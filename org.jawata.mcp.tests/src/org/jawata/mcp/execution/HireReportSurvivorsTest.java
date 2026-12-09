package org.jawata.mcp.execution;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Pins the lines of {@link HireReport} that the mutation run left alive (2b-F, H1 to H9). The expected values are what the code does on those
 * lines: line 57 (the header count), lines 166 and 168 (shortOf), lines 267 and 272 (the under-it line) and line 314 (endedBecause).
 */
class HireReportSurvivorsTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static HireRegistry.Event eventOf(String answerJson) throws Exception {
        JsonNode answer = JSON.readTree(answerJson);
        return new HireRegistry.Event("finished", "plan-1", "Dora", "developer", "brief", "plan-ce", answer);
    }

    @Test
    @DisplayName("H1, H2 (line 57, events.size() > 1): the report header counts hires only when more than one hire ended")
    void theHeaderCountsOnlyWhenMoreThanOneHireEnded() throws Exception {
        HireRegistry.Event one = eventOf("{\"cleanExit\":true,\"answer\":\"done\"}");
        HireRegistry.Event two = eventOf("{\"cleanExit\":true,\"answer\":\"done\"}");

        String single = HireReport.ofAll(List.of(one), List.of());
        String pair = HireReport.ofAll(List.of(one, two), List.of());

        assertAll(
            // One hire ended: the header has no count at all, so the comparison is false at 1.
            () -> assertTrue(single.contains("has ended. What follows"), single),
            () -> assertFalse(single.contains("of them"), single),
            // Two hires ended: the header counts them, so the comparison is true at 2.
            () -> assertTrue(pair.contains("has ended (2 of them). What follows"), pair));
    }

    @Test
    @DisplayName("H3, H4 (lines 166, 168): a done hire has no reasons, a failed hire has each of its reasons listed")
    void shortOfGivesDoneWithoutReasonsAndFailedWithThem() throws Exception {
        JsonNode done = JSON.readTree("{\"cleanExit\":true,\"answer\":\"done\"}");
        JsonNode failed = JSON.readTree("{\"cleanExit\":false,\"answer\":\"done\",\"stoppedBy\":\"the user\",\"timedOut\":true}");

        var told = HireReport.shortOf(done);
        var refused = HireReport.shortOf(failed);

        assertAll(
            // Line 166: no reasons, so the state is done and no endedBecause list is written.
            () -> assertEquals("done", told.path("state").asText()),
            () -> assertFalse(told.has("endedBecause"), "a done hire has no reasons to list"),
            // Line 166 negated would call this done; with reasons it is failed.
            () -> assertEquals("failed", refused.path("state").asText()),
            // Line 168: every reason is appended, in the order endedBecause gives them.
            () -> assertEquals(2, refused.path("endedBecause").size(), refused.toString()),
            () -> assertEquals("stopped: the user", refused.path("endedBecause").get(0).asText()),
            () -> assertEquals("timed out", refused.path("endedBecause").get(1).asText()));
    }

    @Test
    @DisplayName("H6, H7, H8 (lines 267, 272): the under-it line shows each optional count only when it is positive, pinned at 0 and at 1")
    void theUnderItLineShowsOptionalCountsOnlyWhenPositive() throws Exception {
        // Both optional counts at zero: the line has neither parenthetical.
        String none = HireReport.ofAll(List.of(eventOf(
            "{\"cleanExit\":true,\"answer\":\"done\",\"below\":{\"hires\":2,\"costUsd\":0.5,\"withoutCost\":0,\"elapsedMs\":3000,"
                + "\"tokens\":100,\"withoutTokens\":0}}")), List.of());
        // Both optional counts at one: each shows its parenthetical.
        String some = HireReport.ofAll(List.of(eventOf(
            "{\"cleanExit\":true,\"answer\":\"done\",\"below\":{\"hires\":2,\"costUsd\":0.5,\"withoutCost\":1,\"elapsedMs\":3000,"
                + "\"tokens\":100,\"withoutTokens\":1}}")), List.of());

        assertAll(
            () -> assertTrue(none.contains("Under it: 2 hires, 0.5 USD, 3 s, 100 tokens\n"), none),
            () -> assertFalse(none.contains("with no money figure"), none),
            () -> assertFalse(none.contains("with no token figure"), none),
            () -> assertTrue(some.contains("Under it: 2 hires, 0.5 USD (1 with no money figure), 3 s, 100 tokens (1 with no token figure)\n"), some));
    }

    @Test
    @DisplayName("H9 (line 314): endedBecause names the exit code only for an unclean run with a non-zero code")
    void endedBecauseNamesTheExitCodeOnlyForAnUncleanNonZeroRun() throws Exception {
        List<String> unclean = HireReport.endedBecause(JSON.readTree("{\"cleanExit\":false,\"answer\":\"done\",\"exitCode\":2}"));
        List<String> clean = HireReport.endedBecause(JSON.readTree("{\"cleanExit\":true,\"answer\":\"done\",\"exitCode\":2}"));
        List<String> zeroUnclean = HireReport.endedBecause(JSON.readTree("{\"cleanExit\":false,\"answer\":\"done\",\"exitCode\":0}"));

        assertAll(
            () -> assertTrue(unclean.contains("brain exited with code 2"), unclean.toString()),
            // A clean exit with a non-zero code names no exit code, and with no other reason it names none at all.
            () -> assertTrue(clean.isEmpty(), clean.toString()),
            // An unclean exit with code 0 names no exit code; the run-did-not-end-cleanly fallback is the reason.
            () -> assertFalse(zeroUnclean.contains("brain exited with code 0"), zeroUnclean.toString()),
            () -> assertEquals(List.of("the run did not end cleanly"), zeroUnclean));
    }

    @Test
    @DisplayName("M5a, no coverage in HireReport#soFar (the costUsd and contextTokens ternaries, the below.ifPresent put): a figure the brain sent is shown, one it did not send says 'no figure', below appears only when present")
    void soFarShowsSentFiguresAndSaysNoFigureForTheOthers() {
        HireRegistry.SoFar sent = new HireRegistry.SoFar(
            new HireRegistry.Progress(3, java.util.OptionalLong.of(5000L), java.util.OptionalDouble.of(0.25)), 42L, List.of("one", "two"));
        HireTotals totals = new HireTotals(1, 0.5, 0, 3000L, 100L, 0, 1, 1);
        HireRegistry.SoFar silent = new HireRegistry.SoFar(
            new HireRegistry.Progress(0, java.util.OptionalLong.empty(), java.util.OptionalDouble.empty()), 0L, List.of());

        var withFigures = HireReport.soFar(sent, java.util.Optional.of(totals));
        var withoutFigures = HireReport.soFar(silent, java.util.Optional.empty());

        assertAll(
            () -> assertEquals(3, withFigures.get("toolSteps")),
            () -> assertEquals(42L, withFigures.get("seconds")),
            () -> assertEquals(0.25, withFigures.get("costUsd")),
            () -> assertEquals(5000L, withFigures.get("contextTokens")),
            () -> assertEquals(List.of("one", "two"), withFigures.get("progressLines")),
            () -> assertEquals(totals.asMap(), withFigures.get("below")),
            // A figure the brain did not send is never zero; with no total below, the key is absent.
            () -> assertEquals("no figure", withoutFigures.get("costUsd")),
            () -> assertEquals("no figure", withoutFigures.get("contextTokens")),
            () -> assertEquals(0, withoutFigures.get("toolSteps")),
            () -> assertFalse(withoutFigures.containsKey("below"), withoutFigures.toString()),
            () -> assertEquals(List.of("toolSteps", "seconds", "costUsd", "contextTokens", "progressLines"),
                List.copyOf(withoutFigures.keySet())));
    }

    @Test
    @DisplayName("M5a, no coverage in HireReport#handoverOf (line 212, answerText == null ? \"\" : answerText): the summary under the last REPORT line is handed over, and a null or empty answer is named empty")
    void handoverOfGivesTheSummaryUnderTheLastReportLine() {
        assertAll(
            () -> assertEquals("all done", HireReport.handoverOf("working\nREPORT: first\nmore\nREPORT: all done")),
            () -> assertEquals("(empty answer)", HireReport.handoverOf(null)),
            () -> assertEquals("(empty answer)", HireReport.handoverOf("")),
            () -> assertEquals("no REPORT section was written; the whole answer is in the record", HireReport.handoverOf("just working")));
    }

    @Test
    @DisplayName("Q2, lines 78, 91, 94-96, 107, 111 (HireReport#ofAll): each optional line is written when its field is set, with its own words")
    void ofAllWritesEachOptionalLineWhenItsFieldIsSet() throws Exception {
        String report = HireReport.ofAll(List.of(eventOf(
            "{\"cleanExit\":true,\"answer\":\"done\",\"orphanOf\":\"Dora\",\"verdict\":\"PASS\","
                + "\"fullRunReasons\":[\"widened\"],\"replacement\":\"Dora2\",\"error\":\"boom\"}")), List.of());

        assertAll(
            // Line 78: the hire's lead has ended before it read the report.
            () -> assertTrue(report.contains("Hired by Dora, which has ended before it read this report\n"), report),
            // Line 91: the verdict the hire carried.
            () -> assertTrue(report.contains("Verdict: PASS\n"), report),
            // Lines 94 to 96: the full-run reasons, each followed by a semicolon, on one line.
            () -> assertTrue(report.contains("Full test runs, because: widened;\n"), report),
            // Line 107: the context-limit replacement.
            () -> assertTrue(report.contains("Context limit: Dora2\n"), report),
            // Line 111: the error text.
            () -> assertTrue(report.contains("Error: boom\n"), report));
    }
}
