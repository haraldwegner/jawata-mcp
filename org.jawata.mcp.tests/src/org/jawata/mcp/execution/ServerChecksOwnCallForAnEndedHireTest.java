package org.jawata.mcp.execution;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.jawata.mcp.fixtures.ShippedGates;
import org.jawata.mcp.knowledge.H2ExperienceStore;
import org.jawata.mcp.knowledge.LearnerEventStore;
import org.jawata.mcp.learn.GatedStep;
import org.jawata.mcp.learn.PlanLedger;
import org.jawata.mcp.learn.ServerChecks;
import org.jawata.mcp.models.CallerIdentity;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.mcp.tools.LookupTool;
import org.jawata.mcp.step.PlanId;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * 28hb-122, kept when package learn lost its edge to package execution (28i-C1.1-12arch-2): the plan of a hire that has ended is moved
 * through {@link ServerChecks#ownCall} by the chat that hire traces back to, and by no other chat.
 */
class ServerChecksOwnCallForAnEndedHireTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @TempDir
    Path work;

    private H2ExperienceStore store;
    private LearnerEventStore events;
    private PlanLedger ledger;
    private Path repo;

    @BeforeEach
    void aRepository() throws Exception {
        store = H2ExperienceStore.openMemory();
        events = new LearnerEventStore(store);
        ledger = new PlanLedger();
        repo = Files.createDirectories(work.resolve("repo"));
        gitIn("init", "-q", "-b", "main");
        gitIn("config", "user.name", "Person");
        gitIn("config", "user.email", "person@example.invalid");
        Files.writeString(repo.resolve("a.txt"), "one\n");
        gitIn("add", "a.txt");
        gitIn("commit", "-q", "-m", "start");
    }

    @AfterEach
    void tearDown() throws Exception {
        store.close();
    }

    private void gitIn(String... command) throws Exception {
        List<String> line = new java.util.ArrayList<>(List.of("git", "-C", repo.toString()));
        line.addAll(List.of(command));
        Process process = new ProcessBuilder(line).redirectErrorStream(true).start();
        process.getInputStream().readAllBytes();
        assertEquals(0, process.waitFor(), String.join(" ", line));
    }

    /** A pm that opened {@code hirePlan} for {@code chatBrain} and has ended: the chat answers for that plan now. */
    private static void anEndedHire(String chatBrain, String chatSession, String hirePlan) throws Exception {
        HireRegistry hires = HireRegistry.shared();
        hires.speaksFor(chatBrain, chatSession);
        CountDownLatch registered = new CountDownLatch(1);
        Thread pm = new Thread(() -> {
            try (HireRegistry.Registration running = hires.begin("pm", "ended owner", "", chatBrain, Optional.empty())) {
                hires.planOpened(hirePlan);
                registered.countDown();
            }
        });
        pm.start();
        assertTrue(registered.await(10, TimeUnit.SECONDS), "the pm did not register");
        pm.join(10_000);
        assertTrue(hires.answersForEndedHire(chatBrain, hirePlan), "set-up: the chat must answer for the ended hire's plan");
    }

    private PlanId aPlanOwnedBy(ObjectNode gate, String owner) {
        PlanId plan = ledger.open(List.of(new GatedStep(0, "lookup", gate, null)));
        ledger.ownedBy(plan, owner);
        assertEquals(-1, ledger.currentStep(plan).orElse(-9), "before the call the step is open");
        return plan;
    }

    private ServerChecks checks() {
        return new ServerChecks(events, (s, d) -> { }, ShippedGates.registry(), ledger);
    }

    @Test
    void anEndedHiresPlanIsMovedByTheChatItTracesBackToAndNotByAnotherChat() throws Exception {
        anEndedHire("principal-s5-chat", "session-s5-chat", "plan-s5-pm");
        HireRegistry.shared().speaksFor("principal-s5-other", "session-s5-other");
        ObjectNode gate = JSON.createObjectNode().put("kind", "git_status").put("folder", repo.toString());
        PlanId plan = aPlanOwnedBy(gate, "plan-s5-pm");
        ToolResponse answer = new LookupTool().execute(gate);
        assertTrue(answer.isSuccess(), "the lookup must answer success for this test to mean anything");

        checks().ownCall(CallerIdentity.supplied("principal-s5-other"), "lookup", gate,
            step -> ToolGateRunner.outcomeOf(step, answer, Set.of()), HireRegistry.shared()::answersForEndedHire);
        assertEquals(-1, ledger.currentStep(plan).orElse(-9), "CONTROL: another chat moved the ended hire's plan");

        checks().ownCall(CallerIdentity.supplied("principal-s5-chat"), "lookup", gate,
            step -> ToolGateRunner.outcomeOf(step, answer, Set.of()), HireRegistry.shared()::answersForEndedHire);
        assertEquals(0, ledger.currentStep(plan).orElse(-9), "the chat the ended hire traces back to must move its plan one step");
    }

    @Test
    void theHandedInFunctionDecidesWhoAnswersForTheEndedHire() throws Exception {
        anEndedHire("principal-s5b-chat", "session-s5b-chat", "plan-s5b-pm");
        ObjectNode gate = JSON.createObjectNode().put("kind", "git_status").put("folder", repo.toString());
        ToolResponse answer = new LookupTool().execute(gate);
        assertTrue(answer.isSuccess(), "the lookup must answer success for this test to mean anything");
        CallerIdentity chat = CallerIdentity.supplied("principal-s5b-chat");

        PlanId shut = aPlanOwnedBy(gate, "plan-s5b-pm");
        checks().ownCall(chat, "lookup", gate, step -> ToolGateRunner.outcomeOf(step, answer, Set.of()), (callerId, owner) -> false);
        assertEquals(-1, ledger.currentStep(shut).orElse(-9), "a function that answers false for every chat must leave the plan where it was");

        ledger = new PlanLedger();
        PlanId none = aPlanOwnedBy(gate, "plan-s5b-pm");
        checks().ownCall(chat, "lookup", gate, step -> ToolGateRunner.outcomeOf(step, answer, Set.of()), (chatId, owner) -> false);
        assertEquals(-1, ledger.currentStep(none).orElse(-9), "a function that answers false for every chat leaves the plan where it was, as the removed four-parameter overload did");

        ledger = new PlanLedger();
        PlanId open = aPlanOwnedBy(gate, "plan-s5b-pm");
        checks().ownCall(chat, "lookup", gate, step -> ToolGateRunner.outcomeOf(step, answer, Set.of()), (callerId, owner) -> true);
        assertEquals(0, ledger.currentStep(open).orElse(-9), "a function that answers true for every chat must move the plan");

        ledger = new PlanLedger();
        PlanId shared = aPlanOwnedBy(gate, "plan-s5b-pm");
        checks().ownCall(chat, "lookup", gate, step -> ToolGateRunner.outcomeOf(step, answer, Set.of()),
            HireRegistry.shared()::answersForEndedHire);
        assertEquals(0, ledger.currentStep(shared).orElse(-9), "the registry's own answer must move the ended hire's plan");
    }
}
