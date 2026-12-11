package org.jawata.mcp.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Supplier;

import org.jawata.mcp.engine.ToolCalls;
import org.jawata.mcp.learn.PlanLedger;
import org.jawata.mcp.learn.ProjectRecord;
import org.jawata.mcp.models.CallerIdentity;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.mcp.protocol.JsonRpcMessage;
import org.jawata.mcp.tools.PlanStepsTool;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * Sprint 28h, plan row z99: autonomy switched on starts a turn by itself, and a message the person types no longer ends it. Autonomy ends
 * only when the person switches it off (the option; a typed {@code /autocontinue-off} is an ordinary message since 1.5 C1b), or when no step is open.
 *
 * <p>The server is built through its six-argument constructor over a recording brain, a boundary whose open step the test controls, and a
 * sink that collects everything the server sends. Every message is the host's.</p>
 */
class AcpServerAutocontinueTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    /** What the chat is told when autonomy is switched on and no plan is entered (28h Stage 28 (i), M5). */
    private static final String NO_PLAN_SAID = "Autonomy is on, but no plan is entered, so nothing was started.";

    private final List<Wire> opened = new ArrayList<>();

    @AfterEach
    void closeTheServers() {
        opened.forEach(wire -> wire.server.closed());
    }

    /** What answers: it records each prompt and each time it was told autonomy changed, and can be held inside an answer. */
    private static final class Brain implements AgentBrain {
        final List<String> prompts = new CopyOnWriteArrayList<>();
        final List<Boolean> autonomyTold = new CopyOnWriteArrayList<>();
        final CountDownLatch firstAnswerStarted = new CountDownLatch(1);
        volatile CountDownLatch hold;
        volatile Runnable afterAnswer = () -> { };

        @Override
        public void answer(String prompt, Consumer<String> chunks) {
            prompts.add(prompt);
            firstAnswerStarted.countDown();
            CountDownLatch holding = hold;
            if (holding != null) {
                try {
                    holding.await(10, TimeUnit.SECONDS);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                }
            }
            chunks.accept("ok");
            afterAnswer.run();
        }

        @Override
        public void autonomyChanged(boolean on) {
            autonomyTold.add(on);
        }

        long toldOff() {
            return autonomyTold.stream().filter(on -> !on).count();
        }
    }

    /** The steps waiting for their gate, as the test sets them; whether any plan is known at all is set apart from whether a step is open. */
    private static final class Plan implements StepLedger {
        volatile List<Pending> open = List.of();
        volatile boolean known = true;

        @Override
        public List<Pending> pending(PrincipalSession session) {
            return open;
        }

        @Override
        public boolean planKnown(PrincipalSession session) {
            return known;
        }

        /** One step waits, and the brain's answer passes its gate. */
        void oneStepThatAnswerClears(Brain brain) {
            open = List.of(new Pending("plan-1", 0, "compile_workspace"));
            brain.afterAnswer = () -> open = List.of();
        }
    }

    /** One connection: the server, what it sent, and the host's messages to it. */
    private final class Wire {
        final List<JsonNode> sent = new CopyOnWriteArrayList<>();
        final Brain brain = new Brain();
        final Plan plan = new Plan();
        final AcpServer server;
        final String session;
        private final AtomicInteger ids = new AtomicInteger(100);

        Wire() {
            this(null, null);
        }

        /**
         * A connection whose boundary reads {@code ledger}, or the test's own {@link Plan} when that is null.
         *
         * @param record the project record the boundary reads to decide whether a run goes on; null means the boundary has none, so no run
         *               resumes a turn
         */
        Wire(StepLedger ledger, Supplier<ProjectRecord> record) {
            server = new AcpServer(brain, List::of, message -> sent.add(JSON.valueToTree(message)),
                record == null
                    ? new TurnBoundary(ledger == null ? plan : ledger, new AttemptLedger())
                    : new TurnBoundary(ledger == null ? plan : ledger, new AttemptLedger(), s -> false, s -> java.util.Optional.empty(), record),
                AgentRecorder.off(), null);
            opened.add(this);
            JsonNode created = send("session/new", JSON.createObjectNode().put("cwd", "/workspace"));
            session = created.path("result").path("sessionId").asText();
            assertFalse(session.isEmpty(), "CONTROL: no session was opened: " + created);
            // Opening a session tells the brain the grant it starts with; only what is told after that is a change.
            brain.autonomyTold.clear();
        }

        JsonNode send(String method, ObjectNode params) {
            int id = ids.incrementAndGet();
            server.receive(JsonRpcMessage.request(id, method, params));
            for (JsonNode message : sent) {
                if (message.path("id").asInt(-1) == id && (message.has("result") || message.has("error"))) {
                    return message;
                }
            }
            throw new AssertionError("no answer to " + method + " was sent");
        }

        JsonNode setAutonomy(String value) {
            return send("session/set_config_option", JSON.createObjectNode().put("sessionId", session).put("configId", AcpServer.AUTONOMY).put("value", value));
        }

        void type(String text) {
            typeIn(session, text);
        }

        void typeIn(String conversation, String text) {
            ObjectNode params = JSON.createObjectNode().put("sessionId", conversation);
            params.putArray("prompt").addObject().put("type", "text").put("text", text);
            send("session/prompt", params);
        }

        void stop() {
            server.receive(JsonRpcMessage.notification("session/cancel", JSON.createObjectNode().put("sessionId", session)));
        }

        /** The autonomy option as the host last saw it, from an update or from the answer to a set; null when it was never shown. */
        JsonNode autonomyOption() {
            JsonNode last = null;
            for (JsonNode message : sent) {
                JsonNode options = message.path("params").path("update").path("sessionUpdate").asText().equals("config_option_update")
                    ? message.path("params").path("update").path("configOptions")
                    : message.path("result").path("configOptions");
                for (JsonNode option : options) {
                    if (AcpServer.AUTONOMY.equals(option.path("id").asText())) {
                        last = option;
                    }
                }
            }
            return last;
        }

        String autonomyNow() {
            JsonNode option = autonomyOption();
            return option == null ? "never shown" : option.path("currentValue").asText();
        }

        String agentSaid() {
            StringBuilder said = new StringBuilder();
            for (JsonNode message : sent) {
                JsonNode update = message.path("params").path("update");
                if ("agent_message_chunk".equals(update.path("sessionUpdate").asText())) {
                    said.append(update.path("content").path("text").asText());
                }
            }
            return said.toString();
        }

        boolean waitFor(BooleanSupplier condition, long millis) {
            long end = System.currentTimeMillis() + millis;
            while (System.currentTimeMillis() < end) {
                if (condition.getAsBoolean()) {
                    return true;
                }
                pause(25);
            }
            return condition.getAsBoolean();
        }

        /** Autonomy on, one step open that the brain's answer clears; waits for the turn that starts, as long as one does. */
        void switchOnAndLetTheFirstTurnEnd() {
            plan.oneStepThatAnswerClears(brain);
            setAutonomy("on");
            waitFor(() -> !brain.prompts.isEmpty(), 1_500);
            pause(300);
        }
    }

    private static void pause(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    @Test
    @DisplayName("28h-bugfixes H14 root cause: a second conversation opened on the same connection must not tell the one shared brain its own grant while the first conversation's button stays on")
    void aSecondConversationDoesNotSwitchTheSharedBrainOff() {
        Wire wire = new Wire();
        // the answer passes the step's gate: a step that never passes resumes the turn without end (v4.6.28's release run ran out of memory)
        wire.plan.oneStepThatAnswerClears(wire.brain);
        wire.setAutonomy("on");
        wire.waitFor(() -> !wire.brain.autonomyTold.isEmpty(), 1_500);
        Boolean afterTheButton = wire.brain.autonomyTold.get(wire.brain.autonomyTold.size() - 1);

        wire.send("session/new", JSON.createObjectNode().put("cwd", "/workspace"));
        Boolean afterASecondConversation = wire.brain.autonomyTold.get(wire.brain.autonomyTold.size() - 1);

        assertEquals(Boolean.TRUE, afterTheButton, "CONTROL: the button did not reach the brain");
        assertEquals(Boolean.TRUE, afterASecondConversation,
            "the shared brain, and so the hook inside it, was told off by a second conversation while the first one's button reads on: "
                + wire.brain.autonomyTold);
    }

    @Test
    @DisplayName("v4.6.28 release run: a turn that autonomy keeps resuming on a step whose gate never passes ends when the connection closes")
    void aClosedConnectionEndsTheTurnAutonomyResumes(@org.junit.jupiter.api.io.TempDir java.nio.file.Path scratch) {
        // the run rule resumes the turn, not the flag: a record with a marked stage that has work, and a run started on the conversation
        java.util.function.Supplier<org.jawata.mcp.learn.ProjectRecord> record =
            ResumableRunFixture.supplying(ResumableRunFixture.markedStageWithWork(scratch));
        Wire wire = new Wire(null, record);
        ServerRunFixture.offer(wire.server, record);
        ServerRunFixture.runOn(wire.server, wire.session);
        wire.plan.open = List.of(new StepLedger.Pending("plan-endless", 0, "compile_workspace"));
        wire.setAutonomy("on");
        assertTrue(wire.waitFor(() -> wire.brain.prompts.size() >= 3, 3_000), "CONTROL: the turn was not resumed: " + wire.brain.prompts.size());

        wire.server.closed();
        pause(300);
        int afterTheClose = wire.brain.prompts.size();
        pause(700);

        assertEquals(afterTheClose, wire.brain.prompts.size(), "THE CLAIM: the brain was still prompted after the connection had closed");
    }

    @Test
    @DisplayName("28h-bugfixes H14 fix: each turn tells the one shared brain the grant of the conversation whose turn it is, so its hook reads that conversation's switch")
    void eachTurnTellsTheBrainTheGrantOfItsOwnConversation() {
        Wire wire = new Wire();
        // no plan entered: switching on keeps autonomy on and starts no turn of its own, so only the typed turns below run
        wire.plan.known = false;
        wire.setAutonomy("on");
        wire.waitFor(() -> wire.agentSaid().contains(NO_PLAN_SAID), 1_500);
        String other = wire.send("session/new", JSON.createObjectNode().put("cwd", "/workspace")).path("result").path("sessionId").asText();

        wire.typeIn(other, "a question in the other conversation");
        Boolean inTheOther = wire.brain.autonomyTold.get(wire.brain.autonomyTold.size() - 1);
        wire.typeIn(wire.session, "back in the first conversation");
        Boolean backInTheFirst = wire.brain.autonomyTold.get(wire.brain.autonomyTold.size() - 1);

        assertEquals(Boolean.FALSE, inTheOther, "a turn of the other conversation ran with the first one's grant: " + wire.brain.autonomyTold);
        assertEquals(Boolean.TRUE, backInTheFirst, "a turn of the first conversation ran with the other one's grant: " + wire.brain.autonomyTold);
    }

    @Test
    @DisplayName("28h-bugfixes H14 fix: a switch the chat sends is said in the conversation, on and off, so one nobody remembers pressing shows")
    void aSwitchFromTheChatIsSaidInTheConversation() {
        Wire wire = new Wire();
        wire.plan.known = false;

        wire.setAutonomy("on");
        wire.waitFor(() -> wire.agentSaid().contains(NO_PLAN_SAID), 1_500);
        wire.setAutonomy("off");

        assertTrue(wire.agentSaid().contains(AcpServer.SWITCHED_BY_THE_CHAT.formatted("on").strip()), "the switch on was not said: " + wire.agentSaid());
        assertTrue(wire.agentSaid().contains(AcpServer.SWITCHED_BY_THE_CHAT.formatted("off").strip()), "the switch off was not said: " + wire.agentSaid());
    }

    @Test
    @DisplayName("z99 (a): switching autonomy on with a step open makes the brain answer once with no message of the person's, and that turn asks it to take the next open step")
    void switchingOnStartsATurnThatTakesTheNextOpenStep() {
        Wire wire = new Wire();
        wire.plan.oneStepThatAnswerClears(wire.brain);

        wire.setAutonomy("on");

        assertTrue(wire.waitFor(() -> !wire.brain.prompts.isEmpty(), 3_000), "switching autonomy on started no turn: the brain was never prompted");
        pause(300);
        assertEquals(1, wire.brain.prompts.size(), "the brain was prompted more than once: " + wire.brain.prompts);
        String text = wire.brain.prompts.get(0);
        assertTrue(text.contains("[jawata] autonomy: on"), text);
        assertTrue(text.contains("next open step"), "the turn does not ask for the next open step: " + text);
        assertTrue(text.contains("compile_workspace"), "the turn does not name the step's gate: " + text);
    }

    @Test
    @DisplayName("z99 (b): with autonomy on, a message the person types leaves it on, and reaches the brain as typed")
    void aTypedMessageDoesNotEndAutonomy() {
        Wire wire = new Wire();
        wire.switchOnAndLetTheFirstTurnEnd();
        int before = wire.brain.prompts.size();

        wire.type("what is the state of the plan?");

        assertEquals("on", wire.autonomyNow(), "a typed message ended autonomy");
        assertEquals(0, wire.brain.toldOff(), "the brain was told autonomy ended: " + wire.brain.autonomyTold);
        assertEquals(before + 1, wire.brain.prompts.size());
        assertEquals("what is the state of the plan?", wire.brain.prompts.get(before), "the message did not reach the brain as typed");
    }

    @Test
    @DisplayName("z99 (c), 28h-bugfixes 1a M3, 1.5 C1b: the option set to off ends autonomy (a typed /autocontinue-off no longer does); Stop and Esc end the turn only and leave the switch on")
    void autonomyEndsOnTheOptionOffAndStaysOnStop() {
        Wire stopped = new Wire();
        stopped.switchOnAndLetTheFirstTurnEnd();
        stopped.stop();
        pause(300);
        assertEquals("on", stopped.autonomyNow(), "Stop switched autonomy off");
        assertEquals(0, stopped.brain.toldOff(), "Stop told the brain autonomy ended: " + stopped.brain.autonomyTold);
        assertEnds("the option set to off", wire -> wire.setAutonomy("off"));
    }

    @Test
    @DisplayName("1.5 C1b: a typed /autocontinue and a typed /autocontinue-off are ordinary messages: each reaches the brain as typed, changes neither the flag nor the mode, says nothing of a switch and tells the brain nothing about a grant")
    void aTypedAutocontinueCommandIsAnOrdinaryMessage() {
        Wire off = new Wire();
        PrincipalSession withoutGrant = off.server.sessionById(off.session);

        off.type("/autocontinue");
        off.type("/autocontinue-off");
        pause(300);

        assertEquals(List.of("/autocontinue", "/autocontinue-off"), off.brain.prompts, "the typed commands did not reach the brain as typed");
        assertFalse(withoutGrant.autonomy(), "a typed command switched the flag on");
        assertEquals(org.jawata.mcp.execution.Mode.SINGLE, withoutGrant.mode(), "a typed command changed the mode");
        assertFalse(off.agentSaid().contains("Autonomy on") || off.agentSaid().contains("Autonomy ended"), "a typed command was answered as a switch: " + off.agentSaid());
        assertFalse(off.brain.autonomyTold.contains(Boolean.TRUE), "the brain was told a grant began: " + off.brain.autonomyTold);

        Wire on = new Wire();
        PrincipalSession withGrant = on.server.sessionById(on.session);
        on.switchOnAndLetTheFirstTurnEnd();
        assertEquals("on", on.autonomyNow(), "CONTROL: autonomy was not on before the typed commands");
        org.jawata.mcp.execution.Mode modeWhileOn = withGrant.mode();
        int before = on.brain.prompts.size();

        on.type("/autocontinue-off");
        on.type("/autocontinue");
        pause(300);

        assertEquals("on", on.autonomyNow(), "a typed /autocontinue-off ended autonomy");
        assertTrue(withGrant.autonomy(), "a typed command changed the flag");
        assertEquals(modeWhileOn, withGrant.mode(), "a typed command changed the mode");
        assertEquals(0, on.brain.toldOff(), "the brain was told autonomy ended: " + on.brain.autonomyTold);
        assertEquals("/autocontinue-off", on.brain.prompts.get(before), "a typed /autocontinue-off did not reach the brain as typed: " + on.brain.prompts);
        assertEquals("/autocontinue", on.brain.prompts.get(before + 1), "a typed /autocontinue did not reach the brain as typed: " + on.brain.prompts);
        assertFalse(on.agentSaid().contains("Autonomy ended"), "a typed command was answered as a switch: " + on.agentSaid());
    }

    private void assertEnds(String how, Consumer<Wire> ending) {
        Wire wire = new Wire();
        wire.switchOnAndLetTheFirstTurnEnd();
        assertEquals("on", wire.autonomyNow(), "CONTROL (" + how + "): autonomy was not on before it was ended");

        ending.accept(wire);

        assertEquals("off", wire.autonomyNow(), how + " did not end autonomy: the option still reads on");
        assertEquals(1, wire.brain.toldOff(), how + ": the brain was not told once that autonomy ended: " + wire.brain.autonomyTold);
    }

    @Test
    @DisplayName("z99 (d): switching on when no step is open says so in the chat, switches autonomy off, and starts no turn")
    void switchingOnWithNoStepOpenSaysSoAndSwitchesOff() {
        Wire wire = new Wire();
        wire.plan.open = List.of();

        wire.setAutonomy("on");
        // The turn runs on the server's own thread: wait until it has said so, switched autonomy off and told the brain (the option update comes last),
        // however long that takes on this machine; the assertions below then name whichever did not happen.
        wire.waitFor(() -> wire.agentSaid().toLowerCase().contains("no step is open") && "off".equals(wire.autonomyNow()) && wire.brain.toldOff() == 1, 3_000);

        assertTrue(wire.agentSaid().toLowerCase().contains("no step is open"), "the chat was not told that no step is open: [" + wire.agentSaid() + "]");
        assertEquals("off", wire.autonomyNow(), "autonomy stayed on with no step open");
        assertEquals(1, wire.brain.toldOff(), "the brain was not told autonomy ended: " + wire.brain.autonomyTold);
        assertFalse(wire.waitFor(() -> !wire.brain.prompts.isEmpty(), 300), "a turn started with no step open: " + wire.brain.prompts);
    }

    @Test
    @DisplayName("z99 (e): switching on while a turn is running only sets the flag: no second turn starts, not while it runs and not when it ends")
    void switchingOnWhileATurnRunsStartsNoSecondTurn() throws Exception {
        Wire wire = new Wire();
        wire.plan.oneStepThatAnswerClears(wire.brain);
        wire.brain.hold = new CountDownLatch(1);
        Thread running = new Thread(() -> wire.type("work on it"), "typed-turn");
        running.setDaemon(true);
        running.start();
        assertTrue(wire.brain.firstAnswerStarted.await(5, TimeUnit.SECONDS), "CONTROL: the typed turn never began");

        wire.setAutonomy("on");
        pause(400);

        assertEquals(1, wire.brain.prompts.size(), "a second turn started while one was running: " + wire.brain.prompts);
        assertEquals("on", wire.autonomyNow(), "the flag was not set");

        wire.brain.hold.countDown();
        running.join(10_000);
        pause(400);

        assertEquals(1, wire.brain.prompts.size(), "a second turn started when the running one ended: " + wire.brain.prompts);
        assertEquals("on", wire.autonomyNow());
    }

    @Test
    @DisplayName("28h Stage 28 (i) M5: switching on when no plan is known says so in the chat, starts no turn, and keeps autonomy on")
    void switchingOnWithNoPlanKnownSaysSoAndStartsNothing() {
        Wire wire = new Wire();
        wire.plan.known = false;
        wire.plan.open = List.of();

        wire.setAutonomy("on");

        // The chat is told on the server's own thread: wait for that first, then check that no turn followed it.
        assertTrue(wire.waitFor(() -> wire.agentSaid().contains(NO_PLAN_SAID), 3_000), "the chat was not told that no plan is entered: [" + wire.agentSaid() + "]");
        assertFalse(wire.waitFor(() -> !wire.brain.prompts.isEmpty(), 300), "a turn started with no plan entered: " + wire.brain.prompts);
        assertEquals("on", wire.autonomyNow(), "autonomy was switched off with no plan entered");
        assertEquals(0, wire.brain.toldOff(), "the brain was told autonomy ended: " + wire.brain.autonomyTold);
    }

    @Test
    @DisplayName("28h Stage 28 (i) M5: over the production step ledger and a real plan_steps tool on an empty plan ledger, switching on says so in the chat, starts no turn, and does not switch autonomy off")
    void anEmptyPlanLedgerSaysSoAndStartsNothing() {
        PlanStepsTool steps = new PlanStepsTool(new PlanLedger());
        ToolCalls calls = new ToolCalls() {
            @Override public ToolResponse callTool(String name, JsonNode arguments, CallerIdentity caller) {
                return "plan_steps".equals(name) ? steps.execute(arguments) : ToolResponse.error("NO_SUCH_TOOL", name, "none");
            }
            @Override public List<Map<String, Object>> getToolDefinitions() {
                return List.of();
            }
        };
        Wire wire = new Wire(new ToolStepLedger(calls), null);

        wire.setAutonomy("on");

        // The chat is told on the server's own thread: wait for that first, then check that no turn followed it.
        assertTrue(wire.waitFor(() -> wire.agentSaid().contains(NO_PLAN_SAID), 3_000), "the chat was not told that no plan is entered: [" + wire.agentSaid() + "]");
        assertFalse(wire.waitFor(() -> !wire.brain.prompts.isEmpty(), 300), "a turn started over an empty plan ledger: " + wire.brain.prompts);
        assertEquals("on", wire.autonomyNow(), "autonomy was switched off by an empty ledger: " + wire.agentSaid());
        assertEquals(0, wire.brain.toldOff(), "the brain was told autonomy ended: " + wire.brain.autonomyTold);
    }

    @Test
    @DisplayName("z99 (i): switching on when the only open step has a hire working on it leaves autonomy on, starts no turn, and says it is waiting for the hire")
    void aStepWithAHireWorkingOnItKeepsAutonomyOnAndWaits() {
        Wire wire = new Wire();
        wire.plan.open = List.of(new StepLedger.Pending("plan-7", 2, "run_tests", true));

        wire.setAutonomy("on");

        assertTrue(wire.waitFor(() -> wire.agentSaid().contains("waiting for"), 3_000), "the chat was not told it waits: [" + wire.agentSaid() + "]");
        pause(400);
        assertTrue(wire.agentSaid().contains("waiting for plan-7"), "the chat does not name the plan: [" + wire.agentSaid() + "]");
        assertEquals("on", wire.autonomyNow(), "autonomy was switched off while a hire works");
        assertEquals(0, wire.brain.toldOff(), "the brain was told autonomy ended: " + wire.brain.autonomyTold);
        assertEquals(List.of(), wire.brain.prompts, "a turn started while a hire works on the step");
    }

    @Test
    @DisplayName("z99 (g):the Autonomy option no longer says a message you type ends it, and says it ends only on off, on Esc or Stop, or when no step is open")
    void theOptionDescriptionSaysWhatEndsAutonomy() {
        Wire wire = new Wire();

        wire.setAutonomy("off");

        JsonNode option = wire.autonomyOption();
        assertNotNull(option, "the autonomy option was not offered");
        String description = option.path("description").asText();
        assertFalse(description.matches("(?is).*message[^.]*you type[^.]*\\bends\\b.*"), "it still says a typed message ends autonomy: " + description);
        assertTrue(description.contains("ends only when"), "it does not say when autonomy ends: " + description);
        assertFalse(description.contains("/autocontinue"), "it still names a typed command: " + description);
        assertTrue(description.contains("set this option to off"), "it does not say the option set to off ends autonomy: " + description);
        assertTrue(description.contains("Esc") && description.contains("Stop"), "it does not name Esc and Stop: " + description);
        assertTrue(description.contains("no step is open"), "it does not name the end when no step is open: " + description);
    }

    @Test
    @DisplayName("28h-bugfixes 1a M4: the chat's stop-all request stops the hires under its session and names them")
    void theStopAllRequestStopsTheSessionsHires() throws Exception {
        Wire wire = new Wire();
        org.jawata.mcp.execution.HireRegistry hires = org.jawata.mcp.execution.HireRegistry.shared();
        hires.speaksFor("m4-wire-key-" + wire.session, wire.session);
        CountDownLatch registered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Thread hire = new Thread(() -> {
            try (org.jawata.mcp.execution.HireRegistry.Registration running =
                    hires.begin("pm", "m4 wire", "", "m4-wire-key-" + wire.session, java.util.Optional.empty())) {
                hires.planOpened("plan-m4-wire-" + wire.session);
                registered.countDown();
                release.await();
            } catch (InterruptedException stopped) {
                // stopped by the request
            }
        });
        hire.setDaemon(true);
        hire.start();
        try {
            assertTrue(registered.await(5, TimeUnit.SECONDS), "the hire did not register");

            JsonNode answer = wire.send("_jawata/hire/stopAll", JSON.createObjectNode().put("sessionId", wire.session));

            assertEquals(1, answer.path("result").path("stopped").asInt(), "answer: " + answer);
            assertTrue(answer.path("result").path("stoppedNames").toString().contains("pm"), "answer: " + answer);
        } finally {
            release.countDown();
            hire.join(5_000);
        }
    }
}
