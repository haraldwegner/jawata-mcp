package org.jawata.mcp.execution;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;

import org.jawata.mcp.fixtures.ShippedGates;
import org.jawata.mcp.knowledge.H2ExperienceStore;
import org.jawata.mcp.knowledge.LearnerEventStore;
import org.jawata.mcp.learn.GatedStep;
import org.jawata.mcp.learn.PlanLedger;
import org.jawata.mcp.learn.ServerChecks;
import org.jawata.mcp.models.CallerIdentity;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.mcp.step.GateOutcome;
import org.jawata.mcp.step.PlanId;
import org.jawata.mcp.tools.LookupTool;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * 28hb-133: a plan step gated on lookup(kind=git_status) passes when the lookup answered success. Runs the live path: a real repository,
 * the real LookupTool, ServerChecks#ownCall with ToolGateRunner#outcomeOf as the judge.
 */
class LookupGateAdvancesItsPlanStepTest {

    @TempDir
    Path work;

    private H2ExperienceStore store;
    private LearnerEventStore events;
    private PlanLedger ledger;
    private Path repoA;
    private Path repoB;
    private Path plain;

    private static final ObjectMapper JSON = new ObjectMapper();

    @BeforeEach
    void aRepositoryAndAFolderThatIsNotOne() throws Exception {
        store = H2ExperienceStore.openMemory();
        events = new LearnerEventStore(store);
        ledger = new PlanLedger();
        repoA = Files.createDirectories(work.resolve("repoA"));
        repoB = Files.createDirectories(work.resolve("repoB"));
        plain = Files.createDirectories(work.resolve("plain"));
        for (Path repo : List.of(repoA, repoB)) {
            gitIn(repo, "init", "-q", "-b", "main");
            gitIn(repo, "config", "user.name", "Person");
            gitIn(repo, "config", "user.email", "person@example.invalid");
            Files.writeString(repo.resolve("a.txt"), "one\n");
            gitIn(repo, "add", "a.txt");
            gitIn(repo, "commit", "-q", "-m", "start");
        }
    }

    @AfterEach
    void tearDown() throws Exception {
        store.close();
    }

    private static void gitIn(Path dir, String... command) throws Exception {
        List<String> line = new java.util.ArrayList<>(List.of("git", "-C", dir.toString()));
        line.addAll(List.of(command));
        Process process = new ProcessBuilder(line).redirectErrorStream(true).start();
        process.getInputStream().readAllBytes();
        assertEquals(0, process.waitFor(), String.join(" ", line));
    }

    @Test
    void aStepGatedOnGitStatusOfACleanRepositoryPassesWhenTheLookupAnswered() throws Exception {
        ObjectNode gate = JSON.createObjectNode().put("kind", "git_status").put("folder", repoA.toString());
        PlanId plan = ledger.open(List.of(new GatedStep(0, "lookup", gate, null)));
        String session = plan.toString();
        ledger.ownedBy(plan, session);
        assertEquals(-1, ledger.currentStep(plan).orElse(-9), "before the lookup the step is open");

        ToolResponse answer = new LookupTool().execute(gate);
        assertEquals(true, answer.isSuccess(), "the lookup must answer success for this test to mean anything");
        ServerChecks checks = new ServerChecks(events, (s, d) -> { }, ShippedGates.registry(), ledger);
        checks.ownCall(CallerIdentity.supplied(session), "lookup", gate,
            step -> ToolGateRunner.outcomeOf(step, answer, Set.of()), (chatId, owner) -> false);

        assertEquals(0, ledger.currentStep(plan).orElse(-9), "a successful git_status lookup must advance the step");
    }

    @Test
    void aStepGatedOnRepositoryAStaysOpenWhenTheCallNamesRepositoryB() throws Exception {
        ObjectNode gate = JSON.createObjectNode().put("kind", "git_status").put("folder", repoA.toString());
        ObjectNode call = JSON.createObjectNode().put("kind", "git_status").put("folder", repoB.toString());
        PlanId plan = ledger.open(List.of(new GatedStep(0, "lookup", gate, null)));
        String session = plan.toString();
        ledger.ownedBy(plan, session);

        ToolResponse answer = new LookupTool().execute(call);
        assertEquals(true, answer.isSuccess(), "the lookup of repository B must answer success");
        ServerChecks checks = new ServerChecks(events, (s, d) -> { }, ShippedGates.registry(), ledger);
        checks.ownCall(CallerIdentity.supplied(session), "lookup", call,
            step -> ToolGateRunner.outcomeOf(step, answer, Set.of()), (chatId, owner) -> false);

        assertEquals(-1, ledger.currentStep(plan).orElse(-9), "a lookup of another repository must not pass this step");
    }

    @Test
    void aStepGatedOnGitStatusStaysOpenWhenTheLookupIsRefused() throws Exception {
        ObjectNode gate = JSON.createObjectNode().put("kind", "git_status").put("folder", plain.toString());
        PlanId plan = ledger.open(List.of(new GatedStep(0, "lookup", gate, null)));
        String session = plan.toString();
        ledger.ownedBy(plan, session);

        ToolResponse answer = new LookupTool().execute(gate);
        assertEquals(false, answer.isSuccess(), "a folder that is not a repository must be refused by the lookup");
        ServerChecks checks = new ServerChecks(events, (s, d) -> { }, ShippedGates.registry(), ledger);
        checks.ownCall(CallerIdentity.supplied(session), "lookup", gate,
            step -> ToolGateRunner.outcomeOf(step, answer, Set.of()), (chatId, owner) -> false);

        assertEquals(-1, ledger.currentStep(plan).orElse(-9), "a refused lookup must not pass its step");
    }

    @Test
    void aLookupStepThatStatesAMatchCountStaysOpenAfterASuccessfulGitStatus() throws Exception {
        ObjectNode gate = JSON.createObjectNode().put("kind", "git_status").put("folder", repoA.toString());
        ObjectNode expect = JSON.createObjectNode().put("matches", 1);
        PlanId plan = ledger.open(List.of(new GatedStep(0, "lookup", gate, expect)));
        String session = plan.toString();
        ledger.ownedBy(plan, session);

        ToolResponse answer = new LookupTool().execute(gate);
        assertEquals(true, answer.isSuccess(), "the lookup must answer success");
        ServerChecks checks = new ServerChecks(events, (s, d) -> { }, ShippedGates.registry(), ledger);
        checks.ownCall(CallerIdentity.supplied(session), "lookup", gate,
            step -> ToolGateRunner.outcomeOf(step, answer, Set.of()), (chatId, owner) -> false);

        assertEquals(-1, ledger.currentStep(plan).orElse(-9), "an expect the runner does not read for a lookup is unanswered, not a pass");
    }

    @Test
    void aStepGatedOnGitStatusWithAnEmptyExpectPassesWhenTheLookupAnswered() throws Exception {
        ObjectNode gate = JSON.createObjectNode().put("kind", "git_status").put("folder", repoA.toString());
        ObjectNode expect = JSON.createObjectNode();
        PlanId plan = ledger.open(List.of(new GatedStep(0, "lookup", gate, expect)));
        String session = plan.toString();
        ledger.ownedBy(plan, session);
        assertEquals(-1, ledger.currentStep(plan).orElse(-9), "before the lookup the step is open");

        ToolResponse answer = new LookupTool().execute(gate);
        assertEquals(true, answer.isSuccess(), "the lookup must answer success for this test to mean anything");
        ServerChecks checks = new ServerChecks(events, (s, d) -> { }, ShippedGates.registry(), ledger);
        checks.ownCall(CallerIdentity.supplied(session), "lookup", gate,
            step -> ToolGateRunner.outcomeOf(step, answer, Set.of()), (chatId, owner) -> false);

        assertEquals(0, ledger.currentStep(plan).orElse(-9), "an empty expect states nothing, so a successful lookup advances the step");
    }

    @Test
    void aStepGatedOnGitStatusWithANonObjectExpectStaysOpenAfterASuccessfulLookup() throws Exception {
        ObjectNode gate = JSON.createObjectNode().put("kind", "git_status").put("folder", repoA.toString());
        PlanId plan = ledger.open(List.of(new GatedStep(0, "lookup", gate, JSON.getNodeFactory().numberNode(5))));
        String session = plan.toString();
        ledger.ownedBy(plan, session);

        ToolResponse answer = new LookupTool().execute(gate);
        assertEquals(true, answer.isSuccess(), "the lookup must answer success for this test to mean anything");
        ServerChecks checks = new ServerChecks(events, (s, d) -> { }, ShippedGates.registry(), ledger);
        checks.ownCall(CallerIdentity.supplied(session), "lookup", gate,
            step -> ToolGateRunner.outcomeOf(step, answer, Set.of()), (chatId, owner) -> false);

        assertEquals(-1, ledger.currentStep(plan).orElse(-9), "a stated expect this runner does not read for a lookup is unanswered, not a pass");
    }

    @Test
    void aSuccessfulLookupWithoutAnOutputTextIsNotAnAnsweredGate() throws Exception {
        ObjectNode gate = JSON.createObjectNode().put("kind", "processes");
        ToolResponse answer = ToolResponse.success(java.util.Map.of("processes", java.util.List.of()));
        GateOutcome outcome = ToolGateRunner.outcomeOf(
            new GatedStep(0, "lookup", gate, null), answer, Set.of());

        assertEquals(false, outcome.succeeded(), "a lookup answer with no output text is not an answered gate");
    }
}
