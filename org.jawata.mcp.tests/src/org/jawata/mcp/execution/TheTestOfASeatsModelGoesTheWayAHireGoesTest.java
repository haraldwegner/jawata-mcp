package org.jawata.mcp.execution;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * 28h-bugfixes Stage 2e, step W20c (ledger row 28hb-100). His case, twice: on 2026-12-07 the Seats page showed a seat on Fable 5.2 whose
 * test had run on claude-fable-5-1, and on 2026-12-14 it refused his pick of Fable 5.2 for that reason. Measured on 2026-12-14: the test went
 * through the program's command line, which read the short value {@code fable} as Fable 5.1, while a hire goes through the program's agent
 * session, which ran that value on claude-fable-5-2. So the test refused a choice whose hire would have run on exactly the chosen model.
 *
 * <p>The stand-in agent here is told, as Claude's adapter is built, which model each of its values stands for in its own session
 * ({@code FAKE_ACP_MODEL_IDS}), and names the models of a turn where that adapter names them. It keeps what a test session was opened with
 * in its state folder.</p>
 */
class TheTestOfASeatsModelGoesTheWayAHireGoesTest {

    private static final String LISTED = "opus=Opus 5.5,fable=Fable 5.2,claude-fable-5-1=Fable 5.1";
    private static final String RUNS_ON = "opus=claude-opus-5-5,fable=claude-fable-5-2,claude-fable-5-1=claude-fable-5-1";

    @Test
    void theTestRunsOnTheModelASessionOfTheProgramRunsTheSeatsChoiceOn(@TempDir Path dir) throws IOException {
        try (InputStream in = TheTestOfASeatsModelGoesTheWayAHireGoesTest.class.getResourceAsStream("/test-resources/acp/FakeAcpAgent.java.txt")) {
            Files.write(dir.resolve("FakeAcpAgent.java"), in.readAllBytes());
        }
        AcpBrainSession.Program claude = new AcpBrainSession.Program(
            List.of(Path.of(System.getProperty("java.home"), "bin", "java").toString(), dir.resolve("FakeAcpAgent.java").toString()),
            Map.of("FAKE_ACP_STATE", dir.toString(), "FAKE_ACP_MODELS", LISTED, "FAKE_ACP_MODEL_IDS", RUNS_ON)).named("claude-code");

        BrainRoster.Probe his = TimedProbe.modelTest(claude, "claude-code", "Fable 5.2");
        String asked = Files.exists(dir.resolve("model-test-asked")) ? Files.readString(dir.resolve("model-test-asked")) : "the session was not opened as a test";
        BrainRoster.Probe older = TimedProbe.modelTest(claude, "claude-code", "Fable 5.1");
        BrainRoster.Probe notOffered = TimedProbe.modelTest(claude, "claude-code", "Fable 9");

        assertAll(
            () -> assertTrue(his.ok(), "the test of Fable 5.2 through the agent session did not answer: " + his.error()),
            () -> assertTrue(his.answer().isPresent(), "the test brought no answer back"),
            () -> assertEquals(List.of("claude-haiku-5-5", "claude-fable-5-2"), his.modelsUsed(), "the models the session named for the turn were not read"),
            () -> assertEquals(Optional.empty(), SeatSettingsService.modelMismatch("Fable 5.2", "fable", his.modelsUsed()),
                "HIS CASE: a seat set to Fable 5.2, whose session ran on claude-fable-5-2, is still refused"),
            () -> assertTrue(asked.contains("systemPrompt=" + TimedProbe.MODEL_TEST_PROMPT), "the test session kept the program's own instructions: " + asked),
            () -> assertTrue(asked.contains("tools=[]"), "the test session was given tools of the program: " + asked),
            () -> assertTrue(asked.contains("settingSources=[]"), "the test session reads the person's settings, so their hooks run on a test prompt: " + asked),
            () -> assertEquals(List.of("claude-haiku-5-5", "claude-fable-5-1"), older.modelsUsed(), "CONTROL: another choice is read as its own model"),
            () -> assertTrue(SeatSettingsService.modelMismatch("Fable 5.2", "fable", older.modelsUsed()).isPresent(),
                "CONTROL: a session that ran on claude-fable-5-1 passes for a seat set to Fable 5.2"),
            () -> assertFalse(notOffered.ok(), "a model the session does not offer was tested as if it were"),
            () -> assertTrue(notOffered.error().orElse("").contains("offers no model \"Fable 9\""), "the refusal does not name the model: " + notOffered.error()));
    }

    @Test
    void whatTheAdapterAsksOfATestSessionAndReadsFromItsAnswer() throws IOException {
        AcpAdapter claude = SeatHire.Brain.named("claude-code").orElseThrow().adapter();
        ObjectNode params = new ObjectMapper().createObjectNode();
        claude.sessionOptions(params, AcpBrainSession.OwnTools.WITHHELD);
        claude.modelTestOptions(params, "one sentence");
        ObjectNode options = (ObjectNode) params.path("_meta").path("claudeCode").path("options");
        ObjectNode untouched = new ObjectMapper().createObjectNode();
        AcpAdapter.NEUTRAL.modelTestOptions(untouched, "one sentence");

        assertAll(
            () -> assertEquals("one sentence", options.path("systemPrompt").asText(), "the test's sentence does not replace the program's instructions"),
            () -> assertTrue(options.path("tools").isArray() && options.path("tools").isEmpty(), "the test session is not asked for no tools: " + options),
            () -> assertTrue(options.path("settingSources").isArray() && options.path("settingSources").isEmpty(),
                "the test session still reads a settings source: " + options),
            () -> assertTrue(options.path("strictMcpConfig").asBoolean(), "CONTROL: what every session of the program is asked was lost: " + options),
            () -> assertEquals(0, untouched.size(), "CONTROL: a program that takes no such option was given one: " + untouched),
            () -> assertEquals(List.of("claude-haiku-5-5", "claude-fable-5-2"), claude.modelsOfTurn(new ObjectMapper().readTree(
                "{\"stopReason\":\"end_turn\",\"_meta\":{\"quota\":{\"model_usage\":[{\"model\":\"claude-haiku-5-5\"},{\"model\":\"claude-fable-5-2\"},"
                    + "{\"model\":\"claude-haiku-5-5\"}]}}}")), "the models of a turn were not read from where Claude's adapter names them"),
            () -> assertEquals(List.of(), claude.modelsOfTurn(null), "CONTROL: a turn the program did not answer named a model"),
            () -> assertEquals(List.of(), AcpAdapter.NEUTRAL.modelsOfTurn(new ObjectMapper().readTree(
                "{\"_meta\":{\"quota\":{\"model_usage\":[{\"model\":\"claude-fable-5-2\"}]}}}")), "CONTROL: a program of no known brain was read as Claude's"));
    }

    @Test
    void aProgramThatCannotBeStartedIsSaidAndNotTakenForAnAnswer(@TempDir Path dir) {
        AcpBrainSession.Program missing = new AcpBrainSession.Program(List.of(dir.resolve("no-such-program").toString()), Map.of()).named("claude-code");

        BrainRoster.Probe run = TimedProbe.modelTest(missing, "claude-code", "Fable 5.2");

        assertAll(
            () -> assertFalse(run.ok(), "a program that is not there passed its test"),
            () -> assertTrue(run.error().orElse("").contains("could not be started"), "the failure does not say the program could not be started: " + run.error()),
            () -> assertTrue(run.answer().isEmpty(), "a program that is not there brought an answer"));
    }
}
