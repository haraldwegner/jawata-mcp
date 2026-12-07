package org.jawata.mcp.agent;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import org.jawata.mcp.engine.ToolCalls;
import org.jawata.mcp.execution.HireRegistry;
import org.jawata.mcp.knowledge.H2ExperienceStore;
import org.jawata.mcp.knowledge.TranscriptStore;
import org.jawata.mcp.models.CallerIdentity;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.mcp.protocol.JsonRpcMessage;
import org.jawata.mcp.tools.ExperienceTool;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * Stage 24, M14, ND4 (D55): a hire whose lead has ended reports to the principal, with a line saying whose hire it was, and a hire that finished
 * while the chat was closed is reported when the chat is opened again.
 */
class HireEndingsTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private H2ExperienceStore store;
    private final List<Thread> threads = new ArrayList<>();
    private final List<AcpServer> servers = new ArrayList<>();

    @BeforeEach
    void openTheLane() {
        store = H2ExperienceStore.openMemory();
    }

    @AfterEach
    void closeEverything() throws InterruptedException {
        for (Thread thread : threads) {
            thread.interrupt();
            thread.join(5_000);
        }
        servers.forEach(AcpServer::closed);
        store.close();
    }

    /** The engine's tool surface as the agent sees it: only {@code experience}, backed by the real transcript lane. */
    private ToolCalls tools() {
        ExperienceTool experience = new ExperienceTool(() -> null, store);
        experience.setTranscriptStore(new TranscriptStore(store));
        return new ToolCalls() {
            @Override public ToolResponse callTool(String name, JsonNode arguments, CallerIdentity caller) {
                return "experience".equals(name) ? experience.execute(arguments) : ToolResponse.error("NO_SUCH_TOOL", name, "none");
            }
            @Override public List<Map<String, Object>> getToolDefinitions() {
                return List.of();
            }
        };
    }

    /** A connection whose brain notes every prompt it is given, and makes the tool calls a test gives it on its first turn. */
    private final class Connection {
        final List<JsonNode> said = new CopyOnWriteArrayList<>();
        final List<String> prompts = new CopyOnWriteArrayList<>();
        final AcpServer server;
        String session;
        volatile Consumer<Consumer<JsonNode>> firstTurnCalls = calls -> { };

        Connection() {
            AgentBrain brain = new AgentBrain() {
                @Override
                public void answer(String prompt, Consumer<String> chunks) {
                    answer(prompt, chunks, call -> { });
                }

                @Override
                public void answer(String prompt, Consumer<String> chunks, Consumer<JsonNode> toolCalls) {
                    prompts.add(prompt);
                    Consumer<Consumer<JsonNode>> calls = firstTurnCalls;
                    firstTurnCalls = made -> { };
                    calls.accept(toolCalls);
                    chunks.accept("ok");
                }
            };
            server = new AcpServer(brain, List::of, m -> said.add(JSON.valueToTree(m)), TurnBoundary.open(),
                new AgentRecorder(tools(), AgentRecorder.Depth.ALL), null);
            servers.add(server);
        }

        void open() {
            server.receive(JsonRpcMessage.request(1, "session/new", JSON.createObjectNode().put("cwd", "/w")));
            session = said.stream().filter(m -> m.path("result").has("sessionId")).findFirst().orElseThrow().path("result").path("sessionId").asText();
        }

        void personSays(String words) {
            ObjectNode params = JSON.createObjectNode().put("sessionId", session);
            params.putArray("prompt").addObject().put("type", "text").put("text", words);
            server.receive(JsonRpcMessage.request(9, "session/prompt", params));
        }
    }

    /** A hire running on a thread of its own as the engine runs one, issued by this caller; it ends when its latch is released. */
    private CountDownLatch aHireIsOut(String seat, String brief, String issuedBy, String planId, boolean inTheBackground) throws InterruptedException {
        CountDownLatch registered = new CountDownLatch(1);
        CountDownLatch end = new CountDownLatch(1);
        Thread thread = new Thread(() -> {
            if (inTheBackground) {
                HireRegistry.shared().nextHireIsBackground();
            }
            try (HireRegistry.Registration ignored = HireRegistry.shared().begin(seat, brief, "", issuedBy, Optional.empty())) {
                HireRegistry.shared().planOpened(planId);
                registered.countDown();
                end.await();
            } catch (InterruptedException ended) {
                Thread.currentThread().interrupt();
            }
        });
        thread.setDaemon(true);
        threads.add(thread);
        thread.start();
        assertTrue(registered.await(5, TimeUnit.SECONDS), "the hire did not register as running");
        return end;
    }

    private static ObjectNode answered(String planId, String name, String text) {
        // 28h z52: only a hire's REPORT section reaches the one that hired it.
        return JSON.createObjectNode().put("plan", planId).put("name", name).put("cleanExit", true).put("answer", "REPORT: " + text);
    }

    private static boolean waitUntil(java.util.function.BooleanSupplier condition, int seconds) throws InterruptedException {
        for (int i = 0; i < seconds * 20 && !condition.getAsBoolean(); i++) {
            Thread.sleep(50);
        }
        return condition.getAsBoolean();
    }

    @Test
    @DisplayName("28h-bugfixes 2b_0 S3 (28hb-111): when everything is stopped, a hire whose lead ended reports to the principal once, also after the lead's own end is recorded")
    void aStoppedLeadsHireReportsOnceAlsoWhenTheLeadsEndComesAfter() throws Exception {
        Connection chat = new Connection();
        chat.open();
        CountDownLatch leadEnds = aHireIsOut("chief-engineer", "s3 the lead", chat.session, "s3-once-lead", true);
        aHireIsOut("developer", "s3 the child", "s3-once-lead", "s3-once-child", true);

        // A stop of all: the lead's run is over first, its hire's end is recorded, and the lead's own end is recorded after it.
        leadEnds.countDown();
        Thread.sleep(300);
        HireRegistry.shared().record("developer", "s3 the child", answered("s3-once-child", "Zoe", "the child's work"));
        HireRegistry.shared().record("chief-engineer", "s3 the lead", answered("s3-once-lead", "Karl", "the lead's work"));

        waitUntil(() -> chat.prompts.stream().anyMatch(p -> p.contains("the lead's work")), 10);
        Thread.sleep(1_000);
        assertAll(
            () -> assertEquals(1, chat.prompts.stream().filter(p -> p.contains("the child's work")).count(),
                "the hire's report reached the principal other than once: " + chat.prompts),
            () -> assertEquals(1, chat.prompts.stream().filter(p -> p.contains("the lead's work")).count(),
                "CONTROL: the lead's report reached the principal other than once: " + chat.prompts));
    }

    @Test
    @DisplayName("28h-bugfixes 2b_0 S3, candidate (iii) (28hb-111): reports that wait for the principal's turn come as one turn, in the order the hires ended")
    void reportsThatWaitForTheTurnComeAsOneTurnInTheOrderTheyEnded() throws Exception {
        Connection chat = new Connection();
        chat.open();
        CountDownLatch turnRuns = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        chat.firstTurnCalls = calls -> {
            turnRuns.countDown();
            try {
                release.await(10, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        };
        Thread person = new Thread(() -> chat.personSays("stop all"));
        person.setDaemon(true);
        threads.add(person);
        person.start();
        assertTrue(turnRuns.await(5, TimeUnit.SECONDS), "the person's turn did not start");

        // A stop of all while the principal's turn runs: three hires of its own end, one after another.
        for (String name : List.of("Ada", "Ben", "Cyd")) {
            String plan = "s3-turn-" + name;
            CountDownLatch end = aHireIsOut("developer", "s3 turn " + name, chat.session, plan, true);
            end.countDown();
            Thread.sleep(150);
            HireRegistry.shared().record("developer", "s3 turn " + name, answered(plan, name, "work of " + name));
            Thread.sleep(150);
        }
        release.countDown();

        waitUntil(() -> chat.prompts.stream().filter(p -> p.contains("work of ")).mapToLong(p -> p.split("work of ", -1).length - 1).sum() >= 3, 10);
        Thread.sleep(1_000);
        List<String> reports = chat.prompts.stream().filter(p -> p.contains("work of ")).toList();
        assertAll(
            () -> assertEquals(1, reports.size(), "the three reports came as " + reports.size() + " turns: " + reports),
            () -> assertTrue(reports.size() == 1 && reports.get(0).indexOf("work of Ada") < reports.get(0).indexOf("work of Ben")
                && reports.get(0).indexOf("work of Ben") < reports.get(0).indexOf("work of Cyd"), "not in the order the hires ended: " + reports));
    }

    @Test
    @DisplayName("T8: a hire whose lead has ended reports to the principal, and the report says whose hire it was and that the lead has ended")
    void aDeadLeadsHireReportsToThePrincipal() throws Exception {
        Connection chat = new Connection();
        chat.open();
        CountDownLatch leadEnds = aHireIsOut("pm", "m14 the lead", chat.session, "m14-dead-lead", false);
        aHireIsOut("developer", "m14 the child", "m14-dead-lead", "m14-dead-child", true);

        // The lead's run is over while its hire is still out.
        leadEnds.countDown();
        Thread.sleep(300);
        HireRegistry.shared().record("developer", "m14 the child", answered("m14-dead-child", "Joe", "the code is written"));

        boolean reported = waitUntil(() -> !chat.prompts.isEmpty(), 10);
        assertAll(
            () -> assertTrue(reported, "the report of the dead lead's hire never reached the principal"),
            () -> assertTrue(chat.prompts.get(0).contains("which has ended"), "the report does not say the lead has ended: " + chat.prompts),
            () -> assertTrue(chat.prompts.get(0).contains("pm"), "the report does not say whose hire it was: " + chat.prompts),
            () -> assertTrue(chat.prompts.get(0).contains("Joe · developer"), "the report does not name the hire: " + chat.prompts));
    }

    @Test
    @DisplayName("28h D55: a hire whose lead has ended while the lead above it still runs reports to that lead, not to the principal, saying whose hire it was; what it used counts under that lead")
    void aDeadLeadsHireGoesToTheLivingLeadAboveIt() throws Exception {
        Connection chat = new Connection();
        chat.open();
        aHireIsOut("pm", "d55 the upper lead", chat.session, "d55-upper", false);
        CountDownLatch leadEnds = aHireIsOut("chief-engineer", "d55 the lead", "d55-upper", "d55-lead", false);
        aHireIsOut("developer", "d55 the child", "d55-lead", "d55-child", true);
        HireRegistry.Inbox upper = HireRegistry.shared().inboxFor("d55-upper");
        List<HireRegistry.Event> got = new java.util.ArrayList<>();
        try {
            leadEnds.countDown();
            Thread.sleep(300);
            HireRegistry.shared().record("developer", "d55 the child", answered("d55-child", "Joe", "the code is written").put("costUsd", 0.5));
            got.addAll(upper.await(5_000));
            Thread.sleep(500);

            assertAll(
                () -> assertEquals(List.of("d55-child"), got.stream().map(HireRegistry.Event::planId).toList(), "the lead above never got the report"),
                () -> assertEquals("d55-upper", got.isEmpty() ? "" : got.get(0).leadId()),
                () -> assertTrue(!got.isEmpty() && got.get(0).answer().path("orphanOf").asText().contains("chief-engineer"),
                    "the report does not say whose hire it was: " + got),
                () -> assertTrue(!got.isEmpty() && org.jawata.mcp.execution.HireReport.of(got.get(0), List.of())
                    .contains("chief-engineer, which has ended before it read this report"), "the lead above is not told so in words: " + got),
                () -> assertTrue(chat.prompts.isEmpty(), "the principal was given it too: " + chat.prompts),
                () -> assertTrue(HireRegistry.shared().undeliveredFor(chat.session).stream().noneMatch(e -> "d55-child".equals(e.planId())),
                    "it is also kept for the chat"),
                () -> assertEquals(0.5, HireRegistry.shared().usedUnder("d55-upper").map(used -> used.costUsd()).orElse(0.0),
                    "what it used is not counted under the lead above"));
        } finally {
            upper.delivered(got);
            upper.close();
        }
    }

    @Test
    @DisplayName("D57 (l): a hire the chat's own brain started reports back to that chat as a turn, whatever caller id the engine saw the call under")
    void aHireTheChatsBrainStartedReportsBackWhateverCallerIdTheEngineSaw() throws Exception {
        Connection chat = new Connection();
        chat.open();
        String plan = "l-unregistered-caller-plan";
        // Seen live 2026-11-16: the engine recorded the principal's hires under a caller id that no chat had registered, so no report and no
        // card update ever reached the chat. The chat does see its own brain's hire call come back with the hire's plan id.
        CountDownLatch end = aHireIsOut("pm", "l probe brief", "mcp-session-the-chat-never-registered", plan, true);
        chat.firstTurnCalls = calls -> {
            ObjectNode asked = JSON.createObjectNode().put("toolCallId", "toolu_l_probe").put("title", "mcp__jawata__hire").put("status", "pending");
            asked.putObject("rawInput").put("hirer", "main").put("seat", "pm").put("brief", "l probe brief");
            calls.accept(asked);
            ObjectNode answeredAtOnce = JSON.createObjectNode().put("toolCallId", "toolu_l_probe").put("status", "completed");
            answeredAtOnce.putObject("rawOutput").putObject("data").put("hireId", plan).put("name", "Henrik").put("state", "running");
            calls.accept(answeredAtOnce);
        };
        chat.personSays("hire the pm for a probe");
        assertTrue(waitUntil(() -> chat.prompts.size() == 1, 5), "the person's turn never ran: " + chat.prompts);

        end.countDown();
        Thread.sleep(300);
        HireRegistry.shared().record("pm", "l probe brief", answered(plan, "Henrik", "PROBE 2 OK claude-sonnet-5-5"));

        boolean reported = waitUntil(() -> chat.prompts.stream().anyMatch(p -> p.contains("PROBE 2 OK")), 10);
        assertAll(
            () -> assertTrue(reported, "the hire's report never reached the chat whose brain started it: " + chat.prompts),
            () -> assertTrue(chat.said.stream().anyMatch(m -> m.path("params").path("update").path("_meta").path("jawata/hire")
                    .path("state").asText("").matches("done|completed|finished")),
                "the hire's card was never moved off running: " + chat.said));
    }

    @Test
    @DisplayName("D57 (l): a hire that ended before the chat saw its own call's answer is still reported to that chat, once")
    void aHireThatEndedBeforeTheChatSawItsAnswerIsStillReported() throws Exception {
        Connection chat = new Connection();
        chat.open();
        String plan = "l-ended-early-plan";
        CountDownLatch end = aHireIsOut("pm", "l early brief", "mcp-session-the-chat-never-registered", plan, true);
        end.countDown();
        Thread.sleep(300);
        HireRegistry.shared().record("pm", "l early brief", answered(plan, "Ines", "PROBE OK early"));
        chat.firstTurnCalls = calls -> {
            ObjectNode asked = JSON.createObjectNode().put("toolCallId", "toolu_l_early").put("title", "mcp__jawata__hire").put("status", "pending");
            asked.putObject("rawInput").put("hirer", "main").put("seat", "pm").put("brief", "l early brief");
            calls.accept(asked);
            ObjectNode answeredAtOnce = JSON.createObjectNode().put("toolCallId", "toolu_l_early").put("status", "completed");
            answeredAtOnce.putObject("rawOutput").putObject("data").put("hireId", plan).put("name", "Ines").put("state", "running");
            calls.accept(answeredAtOnce);
        };
        chat.personSays("hire the pm for an early probe");

        boolean reported = waitUntil(() -> chat.prompts.stream().anyMatch(p -> p.contains("PROBE OK early")), 10);
        Thread.sleep(300);
        assertAll(
            () -> assertTrue(reported, "the report of a hire that ended first never reached the chat: " + chat.prompts),
            () -> assertEquals(1, chat.prompts.stream().filter(p -> p.contains("PROBE OK early")).count(), "reported more than once: " + chat.prompts));
    }

    @Test
    @DisplayName("ND4: a hire that finishes while the chat is closed is reported when the chat is opened again, once, with a line saying so")
    void aReportThatCameWhileTheChatWasClosedIsDeliveredWhenItIsOpenedAgain() throws Exception {
        Connection first = new Connection();
        first.open();
        first.personSays("start the work");
        String session = first.session;
        first.server.closed();

        aHireIsOut("developer", "m14 closed brief", session, "m14-closed-plan", true);
        HireRegistry.shared().record("developer", "m14 closed brief", answered("m14-closed-plan", "Joe", "done while you were away"));
        int waiting = HireRegistry.shared().undeliveredFor(session).size();

        Connection later = new Connection();
        later.server.receive(JsonRpcMessage.request(2, "session/load", JSON.createObjectNode().put("sessionId", session).put("cwd", "/w")));
        boolean told = waitUntil(() -> !later.prompts.isEmpty(), 10);
        Thread.sleep(300);

        assertAll(
            () -> assertEquals(1, waiting, "the report was not kept for the chat that was closed"),
            () -> assertTrue(told, "the chat opened again was never told what finished while it was closed"),
            () -> assertTrue(later.prompts.get(0).contains("arrived while the chat was closed"), String.valueOf(later.prompts)),
            () -> assertTrue(later.prompts.get(0).contains("done while you were away")),
            () -> assertEquals(1, later.prompts.size(), "the report was delivered more than once: " + later.prompts),
            () -> assertTrue(HireRegistry.shared().undeliveredFor(session).isEmpty(), "a delivered report is still kept for the next connection"));
    }
}
