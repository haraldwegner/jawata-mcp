package org.jawata.mcp.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import org.jawata.mcp.engine.ToolCalls;
import org.jawata.mcp.learn.PlanLedger;
import org.jawata.mcp.learn.ProjectRecord;
import org.jawata.mcp.models.CallerIdentity;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.mcp.protocol.JsonRpcMessage;
import org.jawata.mcp.step.GateOutcome;
import org.jawata.mcp.tools.PlanStepsTool;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * Sprint 28h, S8 (D12, D18, D19): a brain ending its turn does not end the prompt while a step still waits for its gate; the person's
 * grant of autonomy is changed by the person's channel only; the loop pays for a bounded number of tries at one step. The step state
 * is the plan ledger's, reached the way the agent reaches it, through the {@code plan_steps} tool.
 */
class TurnBoundaryTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    /** Whose key the agent's ledger asks with; the plan the tests enter is recorded for it. */
    private static final String OWNER = "turn-boundary-owner";

    /** What the turn says when it stops resuming a step nothing moved (28hb-134). */
    private static final String CANNOT_MOVE = "cannot move";

    private static PlanLedger ledgerWithTwoSteps() {
        PlanLedger ledger = new PlanLedger();
        var id = ledger.openSprint("turn boundary", "", List.of(
            new org.jawata.mcp.learn.PlannedStep("First", "compile_workspace", JSON.createObjectNode(), null, false, false),
            new org.jawata.mcp.learn.PlannedStep("Second", "run_tests", JSON.createObjectNode(), null, false, false)));
        ledger.ownedBy(id, OWNER);
        return ledger;
    }

    private static StepLedger agentsLedger(PlanLedger ledger) {
        return new ToolStepLedger(toolsOver(ledger), java.util.Optional.of(OWNER));
    }

    /** The engine's tool surface as the agent sees it, with only the tool that reads the plan ledger. */
    private static ToolCalls toolsOver(PlanLedger ledger) {
        PlanStepsTool steps = new PlanStepsTool(ledger);
        return new ToolCalls() {
            @Override public ToolResponse callTool(String name, JsonNode arguments, CallerIdentity caller) {
                return "plan_steps".equals(name) ? caller.speaking(() -> steps.execute(arguments)) : ToolResponse.error("NO_SUCH_TOOL", name, "none");
            }
            @Override public List<Map<String, Object>> getToolDefinitions() {
                return List.of();
            }
        };
    }

    private static TurnBoundary boundaryOver(PlanLedger ledger, Supplier<ProjectRecord> record) {
        return new TurnBoundary(agentsLedger(ledger), new AttemptLedger(), s -> false, s -> java.util.Optional.empty(), record);
    }

    private static PrincipalSession session(boolean team) {
        PrincipalSession session = new PrincipalSession("s1", "/w", false);
        session.setMode(Channel.HOST, team ? org.jawata.mcp.execution.Mode.TEAM : org.jawata.mcp.execution.Mode.SINGLE);
        return session;
    }

    /** The option {@code mode} among {@code options}, the list an answer or an update carries, or a missing node when it is not there. */
    private static JsonNode modeOptionOf(JsonNode options) {
        for (JsonNode option : options) {
            if ("mode".equals(option.path("id").asText())) {
                return option;
            }
        }
        return JSON.missingNode();
    }

    /** What the agent said to the chat so far, as the chat shows it. */
    private static String textSaid(List<JsonNode> said) {
        StringBuilder text = new StringBuilder();
        for (JsonNode m : said) {
            JsonNode update = m.path("params").path("update");
            if ("agent_message_chunk".equals(update.path("sessionUpdate").asText())) {
                text.append(update.path("content").path("text").asText());
            }
        }
        return text.toString();
    }

    /**
     * Waits for the turn that the person's command {@code run} starts by itself to ask the brain {@code count} times (one answer and two
     * resumptions), then lets it finish. The turn runs on the server's own thread. The report it ends with is not said to the chat since
     * fix-turnline (a): the server keeps it as the note of the session's next prompt, so there is no word of it to wait for.
     */
    private static void awaitBrainAsked(List<String> brainSaw, int count) throws InterruptedException {
        long end = System.currentTimeMillis() + 10_000;
        while (brainSaw.size() < count && System.currentTimeMillis() < end) {
            Thread.sleep(25);
        }
        assertTrue(brainSaw.size() >= count, "the run's turn did not ask the brain " + count + " times: " + brainSaw);
        Thread.sleep(300);
    }

    /**
     * The report {@code reference} writes for {@code session} as it stands now, asked of a boundary that has not reported before: since
     * fix-turnline (a) the server keeps it as the note that main's next prompt in the session starts with, and never sends it to the person.
     */
    private static String reportOf(TurnBoundary reference, PrincipalSession session) {
        for (int tries = 0; tries < 6; tries++) {
            TurnBoundary.Verdict verdict = reference.atTurnEnd(session);
            if (verdict.kind() == TurnBoundary.Kind.REPORT) {
                return verdict.text();
            }
        }
        throw new AssertionError("CONTROL: the boundary wrote no report for the session as it stands");
    }

    private static void pass(PlanLedger ledger, String... gates) {
        var id = ledger.pending().get(0).id();
        for (String gate : gates) {
            ledger.advanceIfGatePassed(id, new GateOutcome(gate, JSON.createObjectNode(), 0, true));
        }
    }

    @Test
    @DisplayName("plan_steps lists the step whose gate comes next, and lists nothing once every gate has passed")
    void theToolReadsThePlanLedger() {
        PlanLedger ledger = ledgerWithTwoSteps();
        PlanStepsTool tool = new PlanStepsTool(ledger);

        JsonNode before = JSON.valueToTree(tool.execute(JSON.createObjectNode()).getData()).path("pending");
        assertEquals(1, before.size());
        assertEquals(0, before.get(0).path("step").path("index").asInt());
        assertEquals("compile_workspace", before.get(0).path("step").path("tool").asText());

        pass(ledger, "compile_workspace");
        JsonNode midway = JSON.valueToTree(tool.execute(JSON.createObjectNode()).getData()).path("pending");
        assertEquals("run_tests", midway.get(0).path("step").path("tool").asText());

        pass(ledger, "run_tests");
        assertEquals(0, JSON.valueToTree(tool.execute(JSON.createObjectNode()).getData()).path("pending").size());
    }

    @Test
    @DisplayName("with no step waiting the end of the turn is forwarded; a waiting one is not; one whose gates have all passed no longer waits")
    void noStepWaitingForwardsTheTurn(@org.junit.jupiter.api.io.TempDir java.nio.file.Path scratch) {
        PlanLedger ledger = ledgerWithTwoSteps();
        Supplier<ProjectRecord> record = ResumableRunFixture.supplying(ResumableRunFixture.markedStageWithWork(scratch));
        PrincipalSession person = ResumableRunFixture.startRun(session(false));

        assertEquals(TurnBoundary.Kind.RESUME, boundaryOver(ledger, record).atTurnEnd(person).kind(), "CONTROL: a waiting step must not be forwarded");
        assertEquals(TurnBoundary.Kind.FORWARD, boundaryOver(new PlanLedger(), record).atTurnEnd(person).kind());

        pass(ledger, "compile_workspace", "run_tests");
        assertEquals(TurnBoundary.Kind.FORWARD, boundaryOver(ledger, record).atTurnEnd(person).kind(), "both gates passed and the turn was still held");
    }

    @Test
    @DisplayName("a plan whose work has ended no longer holds the turn and no longer shows in plan_steps, though a step of it never passed")
    void aClosedPlanNoLongerHoldsTheTurnOrShowsInPlanSteps(@org.junit.jupiter.api.io.TempDir java.nio.file.Path scratch) {
        PlanLedger ledger = ledgerWithTwoSteps();
        Supplier<ProjectRecord> record = ResumableRunFixture.supplying(ResumableRunFixture.markedStageWithWork(scratch));
        PrincipalSession person = ResumableRunFixture.startRun(session(false));
        assertEquals(TurnBoundary.Kind.RESUME, boundaryOver(ledger, record).atTurnEnd(person).kind(), "CONTROL: while open, its waiting step holds the turn");

        ledger.close(ledger.pending().get(0).id());

        assertEquals(TurnBoundary.Kind.FORWARD, boundaryOver(ledger, record).atTurnEnd(person).kind(), "a closed plan still held the turn");
        assertEquals(0, JSON.valueToTree(new PlanStepsTool(ledger).execute(JSON.createObjectNode()).getData()).path("pending").size(),
            "a closed plan still shows in plan_steps");
    }

    @Test
    @DisplayName("while the person is at the keyboard a waiting step is reported by name with its gate, and nobody resumes it")
    void aWaitingStepWithTheGrantOffIsReported() {
        TurnBoundary.Verdict verdict = boundaryOver(ledgerWithTwoSteps(), () -> null).atTurnEnd(session(false));

        assertEquals(TurnBoundary.Kind.REPORT, verdict.kind());
        assertTrue(verdict.text().contains("step 0") && verdict.text().contains("compile_workspace"), verdict.text());
        assertTrue(verdict.text().contains("tell it to go on"), "the line does not say how the agent goes on: " + verdict.text());
        org.junit.jupiter.api.Assertions.assertFalse(verdict.text().contains("yourself"),
            "the person is told to do the agent's work: " + verdict.text());
    }

    @Test
    @DisplayName("28hb-134: a step main was sent back to twice with no step passed and no hire run in between is not resumed a third time;"
        + " the turn ends naming the step, and the person's word starts the count again")
    void aStepThatCannotMoveIsNotResumedAThirdTime(@org.junit.jupiter.api.io.TempDir java.nio.file.Path scratch) {
        TurnBoundary boundary = boundaryOver(ledgerWithTwoSteps(), ResumableRunFixture.supplying(ResumableRunFixture.markedStageWithWork(scratch)));
        PrincipalSession person = ResumableRunFixture.startRun(session(false));
        List<TurnBoundary.Kind> kinds = new ArrayList<>();
        TurnBoundary.Verdict last = null;
        for (int i = 0; i < 4; i++) {
            last = boundary.atTurnEnd(person);
            kinds.add(last.kind());
        }

        assertEquals(List.of(TurnBoundary.Kind.RESUME, TurnBoundary.Kind.RESUME, TurnBoundary.Kind.REPORT, TurnBoundary.Kind.REPORT), kinds,
            "a step that cannot move was resumed past the second time (on 2026-12-08 one step was resumed at least 756 times): " + kinds);
        assertTrue(last.text().contains("step 0") && last.text().contains("compile_workspace") && last.text().contains("cannot move"),
            "the line does not name the step, its gate and that it cannot move: " + last.text());

        boundary.personSpoke(person);
        TurnBoundary.Verdict again = boundary.atTurnEnd(person);
        assertEquals(TurnBoundary.Kind.RESUME, again.kind(), "the person's word did not let the step be resumed again");
        assertTrue(again.text().contains("resumption 1"), "the person's word did not restart the count: " + again.text());
    }

    @Test
    @DisplayName("28hb-134: a hire of main's that ran between two resumptions starts the count again, so a step whose work moves keeps being resumed")
    void aHireThatRanStartsTheCountAgain(@org.junit.jupiter.api.io.TempDir java.nio.file.Path scratch) {
        boolean[] hireRuns = {false};
        TurnBoundary boundary = new TurnBoundary(agentsLedger(ledgerWithTwoSteps()), new AttemptLedger(), session -> hireRuns[0], s -> java.util.Optional.empty(),
            ResumableRunFixture.supplying(ResumableRunFixture.markedStageWithWork(scratch)));
        PrincipalSession person = ResumableRunFixture.startRun(session(false));
        boundary.atTurnEnd(person);
        boundary.atTurnEnd(person);

        hireRuns[0] = true;
        assertEquals(TurnBoundary.Kind.FORWARD, boundary.atTurnEnd(person).kind(), "CONTROL: while main's hire runs the turn is forwarded");
        hireRuns[0] = false;
        TurnBoundary.Verdict after = boundary.atTurnEnd(person);

        assertEquals(TurnBoundary.Kind.RESUME, after.kind(), "a step whose work moved (a hire ran) was not resumed again");
        assertTrue(after.text().contains("resumption 1"), "the hire that ran did not start the count again: " + after.text());
    }

    @Test
    @DisplayName("two sessions waiting on the same step each count their own resumptions")
    void eachSessionSpendsItsOwnTries(@org.junit.jupiter.api.io.TempDir java.nio.file.Path scratch) {
        TurnBoundary boundary = boundaryOver(ledgerWithTwoSteps(), ResumableRunFixture.supplying(ResumableRunFixture.markedStageWithWork(scratch)));
        PrincipalSession one = ResumableRunFixture.startRun(new PrincipalSession("one", "/w", false));
        PrincipalSession two = ResumableRunFixture.startRun(new PrincipalSession("two", "/w", false));
        boundary.atTurnEnd(one);
        String ofOne = boundary.atTurnEnd(one).text();

        TurnBoundary.Verdict other = boundary.atTurnEnd(two);

        assertTrue(ofOne.contains("resumption 2 of this step"), "CONTROL: session one is not at its second: " + ofOne);
        assertTrue(other.text().contains("resumption 1 of this step"), "session one's count ran into session two: " + other.text());
    }

    @Test
    @DisplayName("a tool that cannot be asked, or answers wrongly, shows no pending step: the turn is forwarded rather than held on a guess")
    void aLedgerThatCannotBeAskedHoldsNothing() {
        ToolCalls broken = new ToolCalls() {
            @Override public ToolResponse callTool(String name, JsonNode arguments, CallerIdentity caller) {
                throw new IllegalStateException("no such tool");
            }
            @Override public List<Map<String, Object>> getToolDefinitions() {
                return List.of();
            }
        };

        assertEquals(List.of(), new ToolStepLedger(broken).pending(session(true)));
        assertEquals(List.of(), new ToolStepLedger(null).pending(session(true)));
    }

    // --- the server around it: a fake brain that never passes its step is resumed twice and then reported (28hb-134) -------------

    /** One agent connection with a brain that answers {@code says}, and optionally flips the person's switch during its first turn. */
    private static final class Run {

        // the turn that the command run starts runs on the server's own thread, so what it records is read from another
        final List<JsonNode> said = new java.util.concurrent.CopyOnWriteArrayList<>();
        final List<String> brainSaw = new java.util.concurrent.CopyOnWriteArrayList<>();
        /** What the brain was told of the grant, in order (true = on). */
        final List<Boolean> told = new java.util.concurrent.CopyOnWriteArrayList<>();
        final AcpServer server;
        private String session;
        private final PlanLedger ledger;
        private final Supplier<ProjectRecord> record;

        /** A server with no project record and no run: nothing is resumed under the run rule. */
        Run(PlanLedger ledger, boolean switchedOnDuringTurn, String says) {
            this(ledger, switchedOnDuringTurn, says, null);
        }

        /** A server offered a record with a marked stage with work kept in {@code scratch}, and a run started on its session by the person's {@code run} command. */
        Run(PlanLedger ledger, boolean switchedOnDuringTurn, String says, java.nio.file.Path scratch) {
            this.ledger = ledger;
            this.record = scratch == null ? () -> null : ResumableRunFixture.supplying(ResumableRunFixture.markedStageWithWork(scratch));
            AcpServer[] self = new AcpServer[1];
            AgentBrain brain = new AgentBrain() {
                @Override
                public void answer(String prompt, java.util.function.Consumer<String> chunks) {
                    brainSaw.add(prompt);
                    if (brainSaw.size() > 12) {
                        throw new AssertionError("the loop did not stop: the brain has been prompted " + brainSaw.size() + " times");
                    }
                    if (switchedOnDuringTurn) {
                        self[0].receive(set(100 + brainSaw.size(), "team"), Channel.HOST);
                    }
                    chunks.accept(says);
                }

                @Override
                public void autonomyChanged(org.jawata.mcp.execution.Mode mode, String line) {
                    told.add(mode == org.jawata.mcp.execution.Mode.TEAM);
                }
            };
            server = new AcpServer(brain, List::of, message -> said.add(JSON.valueToTree(message)), boundaryOver(ledger, record), AgentRecorder.off(), null);
            self[0] = server;
            server.receive(JsonRpcMessage.request(1, "session/new", JSON.createObjectNode().put("cwd", "/w")));
            session = said.stream().filter(m -> m.path("result").has("sessionId")).findFirst().orElseThrow().path("result").path("sessionId").asText();
            if (scratch != null) {
                ServerRunFixture.offer(server, record);
                ServerRunFixture.runOn(server, session);
            }
        }

        /** The request that sets the option {@code mode} (team or single) to {@code value}. */
        JsonRpcMessage set(int id, String value) {
            return JsonRpcMessage.request(id, "session/set_config_option",
                JSON.createObjectNode().put("sessionId", session).put("configId", "mode").put("value", value));
        }

        /** The person's own end of the grant: the option {@code mode} set to {@code value} (team or single), sent on {@code from}. */
        JsonNode setMode(String value, Channel from) {
            return call(8, set(8, value), from);
        }

        /** The person puts the chat in Team and sends the command {@code run}: the run's turn starts by itself, on the server's own thread. */
        void switchOn() {
            setMode("team", Channel.HOST);
            ServerRunFixture.runCommandOn(server, session);
        }

        JsonNode prompt(String text) {
            ObjectNode params = JSON.createObjectNode().put("sessionId", session);
            params.putArray("prompt").addObject().put("type", "text").put("text", text);
            return call(9, JsonRpcMessage.request(9, "session/prompt", params), Channel.HOST);
        }

        private JsonNode call(int id, JsonRpcMessage request, Channel from) {
            said.clear();
            server.receive(request, from);
            return said.stream().filter(m -> m.has("id") && m.get("id").asInt() == id).findFirst().orElseThrow();
        }

        String answer() {
            return textSaid(said);
        }

        /**
         * Waits for the turn that the command run starts to end: two resumptions, then the step is reported as unable to move (28hb-134); the report
         * is the note of the session's next prompt (fix-turnline (a)).
         */
        void awaitTurnEnd() throws InterruptedException {
            awaitBrainAsked(brainSaw, 3);
        }

        /** The report the boundary writes for the session as it stands now: what the session's next prompt starts with, a blank line before the text typed. */
        String theReportNow() {
            return reportOf(boundaryOver(ledger, record), server.sessionById(session));
        }
    }

    @Test
    @DisplayName("on the running server, with the grant off, a step pending at the end of the turn is reported and the brain is not resumed")
    void aPendingStepWithNoGrantIsReportedOnTheServer() {
        Run run = new Run(ledgerWithTwoSteps(), false, "working");

        JsonNode result = run.prompt("build it");

        assertEquals("end_turn", result.path("result").path("stopReason").asText());
        assertEquals(1, run.brainSaw.size(), "with the grant off the brain was resumed");
        assertFalse(run.answer().contains("step 0") || run.answer().contains("compile_workspace"), "the report was sent to the person's chat: " + run.answer());
        String note = run.theReportNow();
        assertTrue(note.contains("step 0") && note.contains("compile_workspace"), note);

        run.prompt("and now");

        assertEquals(note + "\n\nand now", run.brainSaw.get(1), "the report was not the front of the brain's next prompt");
    }

    @Test
    @DisplayName("on the running server, under a grant, a pending step has the brain resumed with the state re-asserted and each resumption numbered")
    void aGrantedLoopResumesThenStops(@org.junit.jupiter.api.io.TempDir java.nio.file.Path scratch) {
        Run run = new Run(ledgerWithTwoSteps(), true, "working", scratch);
        // the meaning is "the grant is on and the loop goes on": a new chat is in Single, where his message would pause the run (C2a-2), so the mode is Team
        run.setMode("team", Channel.HOST);

        JsonNode result = run.prompt("build it");

        assertEquals("end_turn", result.path("result").path("stopReason").asText());
        assertEquals(3, run.brainSaw.size(), "one turn and two resumptions: " + run.brainSaw);
        assertTrue(run.brainSaw.get(1).startsWith("[jawata] run: resumed\n"), "the resumption was not marked as the run's: " + run.brainSaw.get(1));
        assertTrue(run.brainSaw.stream().noneMatch(prompt -> prompt.contains("[jawata] autonomy")), "a prompt still names autonomy: " + run.brainSaw);
        assertTrue(run.answer().contains("resumption 2 of this step") && run.answer().contains("compile_workspace"), run.answer());
        assertFalse(run.answer().contains(CANNOT_MOVE), "the report was sent to the person's chat: " + run.answer());
        String note = run.theReportNow();
        assertTrue(note.contains(CANNOT_MOVE), note);

        run.prompt("next");

        assertEquals(note + "\n\nnext", run.brainSaw.get(3), "the report was not the front of the brain's next prompt");
    }

    @Test
    @DisplayName("1.5 (d) D1b-3: the resumption prompt of a run's turn names the run and depends on nothing else: in Single, where the person never set a mode, it still begins [jawata] run: resumed")
    void theResumptionPromptNamesTheRunInSingle(@org.junit.jupiter.api.io.TempDir java.nio.file.Path scratch) throws InterruptedException {
        Run run = new Run(ledgerWithTwoSteps(), false, "working", scratch);
        assertEquals(org.jawata.mcp.execution.Mode.SINGLE, run.server.sessionById(run.session).mode(), "CONTROL: the mode was not Single before the run's turn");

        ServerRunFixture.runCommandOn(run.server, run.session);
        run.awaitTurnEnd();

        assertEquals(3, run.brainSaw.size(), "the run's turn and its two resumptions: " + run.brainSaw);
        org.junit.jupiter.api.Assertions.assertAll(
            () -> assertTrue(run.brainSaw.get(1).startsWith("[jawata] run: resumed\n"), run.brainSaw.get(1)),
            () -> assertTrue(run.brainSaw.get(2).startsWith("[jawata] run: resumed\n"), run.brainSaw.get(2)),
            () -> assertTrue(run.brainSaw.stream().noneMatch(prompt -> prompt.contains("[jawata] autonomy")), "a prompt names autonomy: " + run.brainSaw),
            () -> assertEquals(org.jawata.mcp.execution.Mode.SINGLE, run.server.sessionById(run.session).mode(), "the run's turn changed the mode"));
    }

    @Test
    @DisplayName("a brain's words never change the grant: its own message saying so leaves the resumptions running, and a brain-channel set is refused")
    void onlyThePersonsChannelChangesTheGrant(@org.junit.jupiter.api.io.TempDir java.nio.file.Path scratch) throws InterruptedException {
        Run run = new Run(ledgerWithTwoSteps(), true, "autonomy: off", scratch);
        JsonNode refused = run.setMode("team", Channel.BRAIN);
        assertTrue(refused.has("error"), "a brain-channel message set the grant: " + refused);
        assertEquals(0, run.brainSaw.size(), "a refused brain-channel set started a turn: " + run.brainSaw);

        JsonNode accepted = run.setMode("team", Channel.HOST);
        assertEquals("team", modeOptionOf(accepted.path("result").path("configOptions")).path("currentValue").asText());

        // The person's command run starts one turn by itself (1.5 C2b): it is that turn, and its two resumptions, that the brain's words must not end.
        ServerRunFixture.runCommandOn(run.server, run.session);
        run.awaitTurnEnd();
        assertEquals(3, run.brainSaw.size(), "the brain's words ended the grant: " + run.brainSaw);

        run.prompt("build it");
        assertEquals(6, run.brainSaw.size(), "the brain's words ended the grant: " + run.brainSaw);
    }

    @Test
    @DisplayName("28h z99 (reverses D57 m): a message the person types while the grant is on leaves it on, and only the person's option (mode set to single) ends it and switches the button off")
    void aTypedMessageLeavesTheGrantOn(@org.junit.jupiter.api.io.TempDir java.nio.file.Path scratch) throws InterruptedException {
        Run run = new Run(ledgerWithTwoSteps(), false, "ok", scratch);
        run.switchOn();
        run.awaitTurnEnd();
        assertEquals(3, run.brainSaw.size(), "CONTROL: the switch-on did not start one turn and its two resumptions: " + run.brainSaw);

        String note = run.theReportNow();

        run.prompt("Fix");

        assertFalse(run.answer().contains("Autonomy ended"), "a typed message ended the grant: " + run.answer());
        assertTrue(run.said.stream().noneMatch(m -> "config_option_update".equals(m.path("params").path("update").path("sessionUpdate").asText())
            && "single".equals(modeOptionOf(m.path("params").path("update").path("configOptions")).path("currentValue").asText())),
            "a typed message switched the mode to single: " + run.said);
        assertEquals(note + "\n\nFix", run.brainSaw.get(3), "the brain was told something else than the report's note and the message, or that the grant ended: " + run.brainSaw);
        assertEquals(6, run.brainSaw.size(), "the grant stood and the person's word started the count again, so the loop resumed the brain twice"
            + " after the message: " + run.brainSaw);

        // the run, not the grant, decides whether the brain is resumed (1.5 b2, C2a-2): the person's option mode single ends the grant, and his
        // next message ("Next" below) pauses the run in Single after the brain has answered it, so the verdict stays "not resumed"
        run.setMode("single", Channel.HOST);

        // the option's own answer carries the whole list: the mode entry reads single
        assertTrue(run.said.stream().anyMatch(m -> "single".equals(modeOptionOf(m.path("result").path("configOptions")).path("currentValue").asText())),
            "the person's option (mode single) did not show the mode as single: " + run.said);
        assertEquals(org.jawata.mcp.execution.Mode.SINGLE, run.server.sessionById(run.session).mode(), "the person's option (mode single) did not end the grant");
        assertEquals(Boolean.FALSE, run.told.get(run.told.size() - 1), "the brain was not told the grant ended: " + run.told);
        run.prompt("Next");
        assertEquals(note + "\n\nNext", run.brainSaw.get(6), "the brain was told something else than the report's note and the message: " + run.brainSaw.get(6));
        assertEquals(7, run.brainSaw.size(), "with the grant ended the brain was resumed: " + run.brainSaw);
        assertTrue(run.server.sessionById(run.session).run().paused(), "the person's message in Single did not pause the run, so it is not why the brain was not resumed");
    }

    @Test
    @DisplayName("D57 (m): the brain is told of every change of the grant, by the option mode set to team and set to single, so the hook inside it obeys the same switch")
    void theBrainIsToldOfEveryChangeOfTheGrant(@org.junit.jupiter.api.io.TempDir java.nio.file.Path scratch) throws InterruptedException {
        Supplier<ProjectRecord> record = ResumableRunFixture.supplying(ResumableRunFixture.markedStageWithWork(scratch));
        List<Boolean> told = new java.util.concurrent.CopyOnWriteArrayList<>();
        List<JsonNode> said = new java.util.concurrent.CopyOnWriteArrayList<>();
        List<String> saw = new java.util.concurrent.CopyOnWriteArrayList<>();
        AgentBrain brain = new AgentBrain() {
            @Override
            public void answer(String prompt, java.util.function.Consumer<String> chunks) {
                saw.add(prompt);
                chunks.accept("ok");
            }

            @Override
            public void autonomyChanged(org.jawata.mcp.execution.Mode mode, String line) {
                told.add(mode == org.jawata.mcp.execution.Mode.TEAM);
            }
        };
        // a step is open, so the grant the switch gives stands until the person ends it: with none open the engine would end it itself
        AcpServer server = new AcpServer(brain, List::of, message -> said.add(JSON.valueToTree(message)), boundaryOver(ledgerWithTwoSteps(), record),
            AgentRecorder.off(), null);
        server.receive(JsonRpcMessage.request(1, "session/new", JSON.createObjectNode().put("cwd", "/w")));
        String session = said.stream().filter(m -> m.path("result").has("sessionId")).findFirst().orElseThrow().path("result").path("sessionId").asText();
        ServerRunFixture.offer(server, record);
        ServerRunFixture.runOn(server, session);
        // what the opening of the session told is not a change of the grant
        told.clear();

        server.receive(JsonRpcMessage.request(2, "session/set_config_option",
            JSON.createObjectNode().put("sessionId", session).put("configId", "mode").put("value", "team")), Channel.HOST);
        ServerRunFixture.runCommandOn(server, session);
        awaitBrainAsked(saw, 3);
        server.receive(JsonRpcMessage.request(3, "session/set_config_option",
            JSON.createObjectNode().put("sessionId", session).put("configId", "mode").put("value", "single")), Channel.HOST);

        assertEquals(List.of(true, false), told, "the brain was not told of the option mode set to team and set to single");
    }

    @Test
    @DisplayName("28h-C26-16, as 28h-bugfixes H14 moved it: the first turn of a session opened after another was granted autonomy tells the brain off, so the hook inside it does not go on with the earlier grant; opening it and a side thread tell it nothing")
    void aNewSessionTellsTheBrainItsOwnGrant(@org.junit.jupiter.api.io.TempDir java.nio.file.Path scratch) throws InterruptedException {
        Supplier<ProjectRecord> record = ResumableRunFixture.supplying(ResumableRunFixture.markedStageWithWork(scratch));
        List<Boolean> told = new java.util.concurrent.CopyOnWriteArrayList<>();
        List<JsonNode> said = new java.util.concurrent.CopyOnWriteArrayList<>();
        List<String> saw = new java.util.concurrent.CopyOnWriteArrayList<>();
        AgentBrain brain = new AgentBrain() {
            @Override
            public void answer(String prompt, java.util.function.Consumer<String> chunks) {
                saw.add(prompt);
                chunks.accept("ok");
            }

            @Override
            public void autonomyChanged(org.jawata.mcp.execution.Mode mode, String line) {
                told.add(mode == org.jawata.mcp.execution.Mode.TEAM);
            }
        };
        // a step is open, so the first session's grant stands after its switch-on: with none open the engine would end it itself
        AcpServer server = new AcpServer(brain, List::of, message -> said.add(JSON.valueToTree(message)), boundaryOver(ledgerWithTwoSteps(), record),
            AgentRecorder.off(), null);
        server.receive(JsonRpcMessage.request(1, "session/new", JSON.createObjectNode().put("cwd", "/w")));
        String first = said.stream().filter(m -> m.path("result").has("sessionId")).findFirst().orElseThrow().path("result").path("sessionId").asText();
        ServerRunFixture.offer(server, record);
        ServerRunFixture.runOn(server, first);
        server.receive(JsonRpcMessage.request(2, "session/set_config_option",
            JSON.createObjectNode().put("sessionId", first).put("configId", "mode").put("value", "team")), Channel.HOST);
        ServerRunFixture.runCommandOn(server, first);
        awaitBrainAsked(saw, 3);
        told.clear();

        ObjectNode side = JSON.createObjectNode().put("cwd", "/w");
        side.putObject("_meta").put("jawata/side", true);
        server.receive(JsonRpcMessage.request(3, "session/new", side));
        assertEquals(List.of(), told, "a side question ended the grant of the conversation beside it");

        server.receive(JsonRpcMessage.request(4, "session/new", JSON.createObjectNode().put("cwd", "/w")));
        // 28h-bugfixes H14: opening a conversation tells the one shared brain nothing, so the first conversation's hook keeps its grant; the new
        // conversation's own first turn tells it off, before the brain answers, so that turn does not go on with the earlier grant
        assertEquals(List.of(), told, "opening a second conversation switched the first one's hook off");
        String second = said.stream().filter(m -> m.path("id").asInt() == 4).findFirst().orElseThrow().path("result").path("sessionId").asText();
        ObjectNode prompt = JSON.createObjectNode().put("sessionId", second);
        prompt.putArray("prompt").addObject().put("type", "text").put("text", "a question in the new conversation");
        server.receive(JsonRpcMessage.request(5, "session/prompt", prompt), Channel.HOST);
        assertEquals(List.of(false), told, "the new conversation's first turn ran with the earlier grant");
    }

    @Test
    @DisplayName("1.5 C1b: a typed /autocontinue and a typed /autocontinue-off are ordinary messages: each reaches the brain as typed and changes neither the flag nor the mode, with the grant off and with it on, and the brain is told nothing about a grant")
    void aTypedAutocontinueIsAnOrdinaryMessage(@org.junit.jupiter.api.io.TempDir java.nio.file.Path scratch) throws InterruptedException {
        Run run = new Run(new PlanLedger(), false, "ok");
        PrincipalSession plain = run.server.sessionById(run.session);

        run.prompt("/autocontinue");
        assertEquals("/autocontinue", run.brainSaw.get(0), "a typed /autocontinue did not reach the brain as typed: " + run.brainSaw);
        org.junit.jupiter.api.Assertions.assertAll("after a typed /autocontinue with the grant off",
            () -> assertEquals(org.jawata.mcp.execution.Mode.SINGLE, plain.mode(), "a typed /autocontinue changed the mode"),
            () -> assertTrue(run.said.stream().noneMatch(m -> "config_option_update".equals(m.path("params").path("update").path("sessionUpdate").asText())),
                "a typed /autocontinue changed the button: " + run.said),
            () -> assertFalse(run.answer().contains("Autonomy on"), "a typed /autocontinue was answered as a switch: " + run.answer()),
            () -> assertFalse(run.told.contains(Boolean.TRUE), "the brain was told a grant began: " + run.told));

        run.prompt("/autocontinue-off");
        assertEquals("/autocontinue-off", run.brainSaw.get(1), "a typed /autocontinue-off did not reach the brain as typed: " + run.brainSaw);
        org.junit.jupiter.api.Assertions.assertAll("after a typed /autocontinue-off with the grant off",
            () -> assertEquals(org.jawata.mcp.execution.Mode.SINGLE, plain.mode(), "a typed /autocontinue-off changed the mode"),
            () -> assertFalse(run.answer().contains("Autonomy ended"), "a typed /autocontinue-off was answered as a switch: " + run.answer()),
            () -> assertFalse(run.told.contains(Boolean.TRUE), "the brain was told a grant began: " + run.told));

        // with the grant ON, a typed /autocontinue-off does not end it, and a typed /autocontinue changes nothing either
        Run granted = new Run(ledgerWithTwoSteps(), false, "ok", scratch);
        PrincipalSession held = granted.server.sessionById(granted.session);
        granted.switchOn();
        granted.awaitTurnEnd();
        assertEquals(3, granted.brainSaw.size(), "CONTROL: the switch-on did not start one turn and its two resumptions: " + granted.brainSaw);
        assertEquals(org.jawata.mcp.execution.Mode.TEAM, held.mode(), "CONTROL: the mode was not Team");
        org.jawata.mcp.execution.Mode modeWhileGranted = held.mode();
        int toldWhenGranted = granted.told.size();
        String note = granted.theReportNow();

        granted.prompt("/autocontinue-off");
        assertEquals(note + "\n\n/autocontinue-off", granted.brainSaw.get(3),
            "a typed /autocontinue-off did not reach the brain as the report's note and then as typed: " + granted.brainSaw);
        org.junit.jupiter.api.Assertions.assertAll("after a typed /autocontinue-off with the grant on",
            () -> assertEquals(org.jawata.mcp.execution.Mode.TEAM, held.mode(), "a typed /autocontinue-off ended the grant"),
            () -> assertEquals(modeWhileGranted, held.mode(), "a typed /autocontinue-off changed the mode"),
            () -> assertFalse(granted.answer().contains("Autonomy ended"), "a typed /autocontinue-off was answered as a switch: " + granted.answer()),
            () -> assertFalse(granted.told.subList(toldWhenGranted, granted.told.size()).contains(Boolean.FALSE),
                "the brain was told the grant ended: " + granted.told));

        int promptsBefore = granted.brainSaw.size();
        granted.prompt("/autocontinue");
        assertEquals(note + "\n\n/autocontinue", granted.brainSaw.get(promptsBefore),
            "a typed /autocontinue did not reach the brain as the report's note and then as typed: " + granted.brainSaw);
        org.junit.jupiter.api.Assertions.assertAll("after a typed /autocontinue with the grant on",
            () -> assertEquals(org.jawata.mcp.execution.Mode.TEAM, held.mode(), "a typed /autocontinue ended the grant"),
            () -> assertEquals(modeWhileGranted, held.mode(), "a typed /autocontinue changed the mode"));
    }

    @Test
    @DisplayName("a prompt that arrives on the hired agent's channel is not the person's word: it neither ends the grant nor restarts the tries")
    void aBrainChannelPromptIsNotThePersonsWord(@org.junit.jupiter.api.io.TempDir java.nio.file.Path scratch) throws InterruptedException {
        Run run = new Run(ledgerWithTwoSteps(), false, "working", scratch);
        run.switchOn();
        // the run command starts one turn by itself (1.5 C2b) and spends the tries on the waiting step: one turn and two resumptions
        run.awaitTurnEnd();
        assertEquals(3, run.brainSaw.size(), "CONTROL: the switch-on did not start one turn and its two resumptions: " + run.brainSaw);
        ObjectNode params = JSON.createObjectNode().put("sessionId", run.session);
        params.putArray("prompt").addObject().put("type", "text").put("text", "a subagent reports back");
        String note = run.theReportNow();

        run.call(9, JsonRpcMessage.request(9, "session/prompt", params), Channel.BRAIN);

        assertFalse(run.answer().contains("Autonomy ended"), "a hired agent's prompt ended the grant: " + run.answer());
        assertTrue(run.said.stream().noneMatch(m -> "config_option_update".equals(m.path("params").path("update").path("sessionUpdate").asText())),
            "a hired agent's prompt changed the switch");
        // the grant stood (so the turn was held on the waiting step), and the count was not restarted: the step, resumed twice already, is
        // reported at once and not resumed again; a restarted count would have resumed it twice more
        assertEquals(4, run.brainSaw.size(), "the hired agent's prompt restarted the count: " + run.brainSaw);
        assertEquals(note + "\n\na subagent reports back", run.brainSaw.get(3));
        assertFalse(run.answer().contains(CANNOT_MOVE), "the report was sent to the person's chat: " + run.answer());
        run.call(10, JsonRpcMessage.request(10, "session/prompt", promptParams(run.session, "a subagent reports again")), Channel.BRAIN);
        assertEquals(5, run.brainSaw.size(), "the grant did not stand, or the count was restarted: " + run.brainSaw);
        assertEquals(note + "\n\na subagent reports again", run.brainSaw.get(4), "the report of the earlier turn was not the front of the brain's next prompt");

        run.setMode("single", Channel.HOST);
        assertEquals(org.jawata.mcp.execution.Mode.SINGLE, run.server.sessionById(run.session).mode(), "CONTROL: the person's own option (mode single) must still end the grant");
        assertEquals(Boolean.FALSE, run.told.get(run.told.size() - 1), "CONTROL: the brain was not told the person's option ended the grant: " + run.told);
    }

    @Test
    @DisplayName("a side question put beside a granted main conversation is answered by its own brain and leaves the steps, the tries and the grant as they were")
    void aSideThreadLeavesTheStepsTheTriesAndTheGrantAsTheyWere(@org.junit.jupiter.api.io.TempDir java.nio.file.Path scratch) throws InterruptedException {
        PlanLedger ledger = ledgerWithTwoSteps();
        Supplier<ProjectRecord> record = ResumableRunFixture.supplying(ResumableRunFixture.markedStageWithWork(scratch));
        List<String> mainSaw = new java.util.concurrent.CopyOnWriteArrayList<>();
        List<String> sideSaw = new java.util.concurrent.CopyOnWriteArrayList<>();
        List<JsonNode> said = new java.util.concurrent.CopyOnWriteArrayList<>();
        AcpServer server = new AcpServer((prompt, chunks) -> {
            mainSaw.add(prompt);
            if (mainSaw.size() > 12) {
                throw new AssertionError("the loop did not stop: " + mainSaw.size() + " prompts");
            }
            chunks.accept("main working");
        }, List::of, message -> said.add(JSON.valueToTree(message)), boundaryOver(ledger, record), AgentRecorder.off(),
            () -> (prompt, chunks) -> {
                sideSaw.add(prompt);
                chunks.accept("side answer");
            });
        server.receive(JsonRpcMessage.request(1, "session/new", JSON.createObjectNode().put("cwd", "/w")));
        String main = said.stream().filter(m -> m.path("result").has("sessionId")).findFirst().orElseThrow().path("result").path("sessionId").asText();
        ServerRunFixture.offer(server, record);
        ServerRunFixture.runOn(server, main);
        server.receive(JsonRpcMessage.request(2, "session/set_config_option",
            JSON.createObjectNode().put("sessionId", main).put("configId", "mode").put("value", "team")), Channel.HOST);
        ServerRunFixture.runCommandOn(server, main);
        // the run command starts the main conversation's own turn (1.5 C2b): one turn and two resumptions
        awaitBrainAsked(mainSaw, 3);
        assertEquals(3, mainSaw.size(), "CONTROL: the switch-on did not start one turn and its two resumptions: " + mainSaw);
        String note = reportOf(boundaryOver(ledger, record), server.sessionById(main));
        ObjectNode sideParams = JSON.createObjectNode().put("cwd", "/w");
        sideParams.putObject("_meta").put("jawata/side", true);
        said.clear();
        server.receive(JsonRpcMessage.request(3, "session/new", sideParams));
        String side = said.stream().filter(m -> m.has("id") && m.get("id").asInt() == 3).findFirst().orElseThrow().path("result").path("sessionId").asText();

        List<PlanLedger.Pending> before = ledger.pending();
        ObjectNode ask = JSON.createObjectNode().put("sessionId", side);
        ask.putArray("prompt").addObject().put("type", "text").put("text", "how many files did you read?");
        said.clear();
        server.receive(JsonRpcMessage.request(4, "session/prompt", ask), Channel.HOST);

        assertEquals(List.of("how many files did you read?"), sideSaw, "the side thread's own brain was not the one asked");
        assertEquals(3, mainSaw.size(), "the side question reached the main conversation's brain: " + mainSaw);
        assertFalse(before.isEmpty(), "CONTROL: the ledger held nothing pending, so an unchanged ledger proves nothing");
        assertEquals(before, ledger.pending(), "the side question moved the step ledger");
        assertTrue(said.stream().noneMatch(m -> m.path("params").path("update").path("content").path("text").asText().contains("Autonomy ended")),
            "a question on the side thread ended the main conversation's grant");

        ObjectNode build = JSON.createObjectNode().put("sessionId", main);
        build.putArray("prompt").addObject().put("type", "text").put("text", "build it");
        said.clear();
        server.receive(JsonRpcMessage.request(5, "session/prompt", build), Channel.BRAIN);
        // the grant stood and the count was as the turn left it: the step, resumed twice already, is reported at once and not resumed again
        assertEquals(4, mainSaw.size(), "the side question restarted the count: " + mainSaw);
        assertFalse(textSaid(said).contains(CANNOT_MOVE), "the report was sent to the person's chat: " + textSaid(said));
        assertEquals(note + "\n\nbuild it", mainSaw.get(3), "the report of the run's turn was not the front of the brain's next prompt");
        ObjectNode once = JSON.createObjectNode().put("sessionId", main);
        once.putArray("prompt").addObject().put("type", "text").put("text", "once more");
        server.receive(JsonRpcMessage.request(6, "session/prompt", once), Channel.BRAIN);
        assertEquals(note + "\n\nonce more", mainSaw.get(4), "the report of the earlier turn was not the front of the brain's next prompt");
    }

    @Test
    @DisplayName("one session's typed message restarts that session's tries and no other session's: the tries are kept per session on one connection")
    void aPersonsMessageInOneSessionLeavesTheOtherSessionsTriesAlone(@org.junit.jupiter.api.io.TempDir java.nio.file.Path scratch) throws InterruptedException {
        PlanLedger ledger = ledgerWithTwoSteps();
        Supplier<ProjectRecord> record = ResumableRunFixture.supplying(ResumableRunFixture.markedStageWithWork(scratch));
        List<String> saw = new java.util.concurrent.CopyOnWriteArrayList<>();
        List<JsonNode> said = new java.util.concurrent.CopyOnWriteArrayList<>();
        AcpServer server = new AcpServer((prompt, chunks) -> {
            saw.add(prompt);
            if (saw.size() > 20) {
                throw new AssertionError("the loop did not stop: " + saw.size() + " prompts");
            }
            chunks.accept("working");
        }, List::of, message -> said.add(JSON.valueToTree(message)), boundaryOver(ledger, record), AgentRecorder.off(), null);
        ServerRunFixture.offer(server, record);
        String[] ids = new String[2];
        for (int i = 0; i < 2; i++) {
            said.clear();
            server.receive(JsonRpcMessage.request(10 + i, "session/new", JSON.createObjectNode().put("cwd", "/w")));
            ids[i] = said.stream().filter(m -> m.path("result").has("sessionId")).findFirst().orElseThrow().path("result").path("sessionId").asText();
        }
        // only session one has the person's run; session two has none
        ServerRunFixture.runOn(server, ids[0]);
        server.receive(JsonRpcMessage.request(20, "session/set_config_option",
            JSON.createObjectNode().put("sessionId", ids[0]).put("configId", "mode").put("value", "team")), Channel.HOST);
        ServerRunFixture.runCommandOn(server, ids[0]);

        // the run command starts session one's own turn (1.5 C2b): one turn and two resumptions
        awaitBrainAsked(saw, 3);
        assertEquals(3, saw.size(), "CONTROL: the switch-on did not start one turn and two resumptions: " + saw);
        String note = reportOf(boundaryOver(ledger, record), server.sessionById(ids[0]));

        server.receive(JsonRpcMessage.request(31, "session/prompt", promptParams(ids[1], "the person speaks in session two")), Channel.HOST);
        int afterTwo = saw.size();
        said.clear();
        server.receive(JsonRpcMessage.request(32, "session/prompt", promptParams(ids[0], "a subagent reports back")), Channel.BRAIN);

        // session one's count was not restarted by the person's word in session two: its step, resumed twice already, is reported at once;
        // a restarted count would have resumed it twice more
        assertEquals(1, saw.size() - afterTwo, "the person's message in session two restarted session one's count: " + saw);
        assertFalse(textSaid(said).contains(CANNOT_MOVE), "the report was sent to the person's chat: " + textSaid(said));
        assertEquals(note + "\n\na subagent reports back", saw.get(afterTwo), "the report of session one's run turn was not the front of its next prompt");
        said.clear();
        server.receive(JsonRpcMessage.request(33, "session/prompt", promptParams(ids[0], "once more")), Channel.BRAIN);
        assertEquals(note + "\n\nonce more", saw.get(afterTwo + 1), "the report of the earlier turn was not the front of the session's next prompt");
    }

    private static ObjectNode promptParams(String session, String text) {
        ObjectNode params = JSON.createObjectNode().put("sessionId", session);
        params.putArray("prompt").addObject().put("type", "text").put("text", text);
        return params;
    }

    @Test
    @DisplayName("the person's cancel stops a running prompt with stop reason cancelled, and the brain is not resumed on the step that still waits")
    void aCancelEndsTheRunningPrompt() throws Exception {
        List<JsonNode> said = new java.util.concurrent.CopyOnWriteArrayList<>();
        java.util.concurrent.CountDownLatch inBrain = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.atomic.AtomicInteger turns = new java.util.concurrent.atomic.AtomicInteger();
        String[] session = new String[1];
        AcpServer[] self = new AcpServer[1];
        AgentBrain slow = (prompt, chunks) -> {
            turns.incrementAndGet();
            ObjectNode on = JSON.createObjectNode().put("sessionId", session[0]).put("configId", "mode").put("value", "team");
            self[0].receive(JsonRpcMessage.request(50, "session/set_config_option", on), Channel.HOST);
            inBrain.countDown();
            try {
                Thread.sleep(30_000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        };
        self[0] = new AcpServer(slow, List::of, message -> said.add(JSON.valueToTree(message)), boundaryOver(ledgerWithTwoSteps(), () -> null), AgentRecorder.off(), null);
        self[0].receive(JsonRpcMessage.request(1, "session/new", JSON.createObjectNode().put("cwd", "/w")));
        session[0] = said.stream().filter(m -> m.path("result").has("sessionId")).findFirst().orElseThrow().path("result").path("sessionId").asText();
        ObjectNode params = JSON.createObjectNode().put("sessionId", session[0]);
        params.putArray("prompt").addObject().put("type", "text").put("text", "build it");
        Thread running = new Thread(() -> self[0].receive(JsonRpcMessage.request(9, "session/prompt", params)));
        running.start();
        assertTrue(inBrain.await(10, java.util.concurrent.TimeUnit.SECONDS), "the brain never started");

        self[0].receive(JsonRpcMessage.notification("session/cancel", JSON.createObjectNode().put("sessionId", session[0])));
        running.join(10_000);

        assertFalse(running.isAlive(), "the prompt kept running after the person cancelled it");
        assertEquals("cancelled", said.stream().filter(m -> m.has("id") && m.get("id").asInt() == 9).findFirst().orElseThrow()
            .path("result").path("stopReason").asText());
        assertEquals(1, turns.get(), "a cancelled prompt was resumed on the waiting step");
    }
}
