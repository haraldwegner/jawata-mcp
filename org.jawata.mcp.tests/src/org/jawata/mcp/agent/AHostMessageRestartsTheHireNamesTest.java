package org.jawata.mcp.agent;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

import org.jawata.mcp.execution.HireNames;
import org.jawata.mcp.execution.HireRegistry;
import org.jawata.mcp.protocol.JsonRpcMessage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * 28hb-227: the names of a chat's hires begin again from the first name of the chat's sequence each time the person sends a message, so the
 * same few names come back message after message ("Alma 8 and Felix 9" read as a number nobody needs). Only the person's message does it: a
 * turn the engine starts by itself, a report delivered or the run starting a plan's step, is not a message of the person.
 */
class AHostMessageRestartsTheHireNamesTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private final List<AcpServer> opened = new ArrayList<>();

    @AfterEach
    void closeTheServers() {
        opened.forEach(AcpServer::closed);
    }

    /** What answers: it records each prompt it was given. */
    private static final class Brain implements AgentBrain {
        final List<String> prompts = new CopyOnWriteArrayList<>();
        volatile Runnable afterAnswer = () -> { };

        @Override
        public void answer(String prompt, Consumer<String> chunks) {
            prompts.add(prompt);
            chunks.accept("ok");
            afterAnswer.run();
        }
    }

    /** The steps waiting for their gate, as the test sets them. */
    private static final class Plan implements StepLedger {
        volatile List<Pending> open = List.of();

        @Override
        public List<Pending> pending(PrincipalSession session) {
            return open;
        }

        @Override
        public boolean planKnown(PrincipalSession session) {
            return true;
        }
    }

    /** One connection: the server, what it sent, and the host's messages to it. */
    private final class Wire {
        final List<JsonNode> sent = new CopyOnWriteArrayList<>();
        final Brain brain = new Brain();
        final Plan plan = new Plan();
        final AcpServer server;
        final String session;
        private int ids = 100;

        Wire() {
            server = new AcpServer(brain, List::of, message -> sent.add(JSON.valueToTree(message)),
                new TurnBoundary(plan, new AttemptLedger()), AgentRecorder.off(), null);
            opened.add(server);
            JsonNode created = send("session/new", JSON.createObjectNode().put("cwd", "/workspace"));
            session = created.path("result").path("sessionId").asText();
            assertFalse(session.isEmpty(), "CONTROL: no session was opened: " + created);
        }

        JsonNode send(String method, ObjectNode params) {
            int id = ++ids;
            server.receive(JsonRpcMessage.request(id, method, params));
            for (JsonNode message : sent) {
                if (message.path("id").asInt(-1) == id && (message.has("result") || message.has("error"))) {
                    return message;
                }
            }
            throw new AssertionError("no answer to " + method + " was sent");
        }

        /** The person types a message in the chat. */
        void type(String text) {
            ObjectNode params = JSON.createObjectNode().put("sessionId", session);
            params.putArray("prompt").addObject().put("type", "text").put("text", text);
            send("session/prompt", params);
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

        /** The names of the next {@code count} hires of this chat, each begun and ended before the next. */
        List<String> hire(int count) {
            List<String> names = new ArrayList<>();
            for (int hire = 0; hire < count; hire++) {
                try (HireRegistry.Registration registered = HireRegistry.shared().begin("pm", "names brief " + session + " " + names.size(),
                    "", session, Optional.empty())) {
                    names.add(registered.name());
                }
            }
            return names;
        }
    }

    private static void pause(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private static List<String> sequenceOf(String chat, int count) {
        HireNames fresh = new HireNames();
        List<String> names = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            names.add(fresh.assign(chat));
        }
        return names;
    }

    @Test
    @DisplayName("28hb-227: a prompt of the person restarts the chat's names, though earlier hires of the chat took others")
    void aMessageOfThePersonRestartsTheNames() {
        Wire wire = new Wire();
        List<String> before = wire.hire(3);

        wire.type("what now?");
        List<String> after = wire.hire(1);

        assertAll(
            () -> assertEquals(sequenceOf(wire.session, 3), before, "CONTROL: the first three hires do not follow the chat's sequence"),
            () -> assertTrue(wire.brain.prompts.size() >= 1, "CONTROL: the person's message did not reach the brain"),
            () -> assertEquals(before.get(0), after.get(0), "the hire after the person's message was not given the chat's first name again: " + before + " then " + after));
    }

    @Test
    @DisplayName("28hb-227: a turn the engine starts by itself, the run starting a plan's step, does not restart the chat's names")
    void aResumptionDoesNotRestartTheNames(@org.junit.jupiter.api.io.TempDir java.nio.file.Path scratch) {
        Wire wire = new Wire();
        java.util.function.Supplier<org.jawata.mcp.learn.ProjectRecord> record =
            ResumableRunFixture.supplying(ResumableRunFixture.markedStageWithWork(scratch));
        ServerRunFixture.offer(wire.server, record);
        List<String> before = wire.hire(3);
        // one step waits, and the brain's answer passes its gate: the person's command run starts a turn by itself
        wire.plan.open = List.of(new StepLedger.Pending("plan-227-resume", 0, "compile_workspace"));
        wire.brain.afterAnswer = () -> wire.plan.open = List.of();
        ServerRunFixture.runCommandOn(wire.server, wire.session);
        boolean resumed = wire.waitFor(() -> !wire.brain.prompts.isEmpty(), 3_000);
        pause(300);

        List<String> after = wire.hire(1);

        assertAll(
            () -> assertTrue(resumed, "CONTROL: the command run started no turn by itself"),
            () -> assertEquals(sequenceOf(wire.session, 4).get(3), after.get(0), "a turn of the engine's own restarted the names: " + before + " then " + after));
    }

    @Test
    @DisplayName("28hb-227: an observer's card, made from the engine's own events, carries no name field, exactly as an entry made without a name")
    void anObserversCardCarriesNoName() throws Exception {
        HireRegistry hires = HireRegistry.shared();
        List<HireRegistry.Event> heard = new CopyOnWriteArrayList<>();
        Runnable listening = hires.subscribe(heard::add);
        String plan = "plan-227-card-observer";
        String brief = "227 card observer brief";
        try {
            hires.asOwnHire("observer", brief, "checks the steps of a worker", "plan-227-card-worker", own -> {
                hires.planOpened(plan);
                hires.record("observer", brief, JSON.createObjectNode().put("plan", plan).put("name", own.name()).put("cleanExit", true).put("answer", "no point"));
                return null;
            });
        } finally {
            listening.run();
        }
        HireWatch watch = new HireWatch(() -> 0L);
        HireEntry card = null;
        for (HireRegistry.Event event : heard) {
            if (plan.equals(event.planId())) {
                card = watch.engineEvent(event).map(HireWatch.Seen::entry).orElse(card);
            }
        }
        HireEntry made = card;
        assertAll(
            () -> assertTrue(made != null, "CONTROL: the engine's events made no card for the observer: " + heard.size() + " events"),
            () -> assertTrue(made.title().startsWith("observer"), "the observer's card does not read as its seat alone: " + made.title()),
            () -> assertFalse(made.toMeta().has("name"), "the observer's card carries a name field: " + made.toMeta()));
    }

    @Test
    @DisplayName("28hb-227: a report delivered to the brain as a turn of its own does not restart the chat's names")
    void aDeliveredReportDoesNotRestartTheNames() throws Exception {
        Wire wire = new Wire();
        HireRegistry hires = HireRegistry.shared();
        List<String> before = wire.hire(3);
        String plan = "plan-227-report-" + wire.session;
        hires.nextHireIsBackground();
        String reporter;
        try (HireRegistry.Registration worker = hires.begin("developer", "a background hire of " + wire.session, "", wire.session, Optional.empty())) {
            reporter = worker.name();
            hires.planOpened(plan);
        }
        hires.record("developer", "a background hire of " + wire.session, JSON.createObjectNode().put("plan", plan).put("name", reporter));
        boolean delivered = wire.waitFor(() -> !wire.brain.prompts.isEmpty(), 3_000);
        pause(300);

        List<String> after = wire.hire(1);

        assertAll(
            () -> assertTrue(delivered, "CONTROL: the report of the finished hire did not come to the brain as a turn"),
            () -> assertEquals(sequenceOf(wire.session, 5).get(4), after.get(0),
                "a delivered report restarted the names: " + before + ", reporter " + reporter + ", then " + after));
    }
}
