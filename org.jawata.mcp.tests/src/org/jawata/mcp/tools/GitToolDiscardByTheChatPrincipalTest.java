package org.jawata.mcp.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.jawata.mcp.execution.HireRegistry;
import org.jawata.mcp.learn.GatedStep;
import org.jawata.mcp.learn.PlanLedger;
import org.jawata.mcp.models.CallerIdentity;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.mcp.step.PlanId;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * Row 28hb-219: the chat's principal discards the files of a developer hire three levels below its own pm, though it calls under its principal
 * key and the registry recorded the pm as issued from the chat session. The chain is built with the registry's own calls in the order the engine
 * makes them: the key speaks for the session, the pm is started from the session, the chief engineer by the pm, the developer by the chief
 * engineer; none of them runs any more.
 */
class GitToolDiscardByTheChatPrincipalTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @TempDir
    Path work;

    private Path repo;
    private PlanLedger ledger;
    private GitTool git;

    private String stamp;
    private String principalKey;
    private String chatSession;
    private String pmPlan;
    private String chiefEngineerPlan;
    private String developerPlan;

    private static String run(Path dir, String... command) throws IOException, InterruptedException {
        List<String> line = new ArrayList<>(List.of("git", "-C", dir.toString()));
        line.addAll(List.of(command));
        Process process = new ProcessBuilder(line).redirectErrorStream(true).start();
        String out = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertEquals(0, process.waitFor(), String.join(" ", line) + ": " + out);
        return out.strip();
    }

    @BeforeEach
    void aChatWithAPmChiefEngineerAndDeveloperThatCarriedAChange() throws Exception {
        repo = Files.createDirectories(work.resolve("repo"));
        run(repo, "init", "-q", "-b", "main");
        run(repo, "config", "user.name", "Person");
        run(repo, "config", "user.email", "person@example.invalid");
        run(repo, "config", "core.autocrlf", "false");
        Files.writeString(repo.resolve("a.txt"), "one\n");
        run(repo, "add", "a.txt");
        run(repo, "commit", "-q", "-m", "start");
        ledger = new PlanLedger();
        git = new GitTool(ledger);

        stamp = Long.toString(System.nanoTime());
        principalKey = "principal-key-" + stamp;
        chatSession = "chat-session-" + stamp;
        pmPlan = "pm-plan-" + stamp;
        chiefEngineerPlan = "chief-engineer-plan-" + stamp;
        HireRegistry registry = HireRegistry.shared();
        registry.speaksFor(principalKey, chatSession);
        registry.startedFrom(pmPlan, chatSession);
        registry.startedBy(chiefEngineerPlan, pmPlan);

        Files.writeString(repo.resolve("a.txt"), "two\n");
        PlanId plan = ledger.open(List.of(new GatedStep(0, "compile_workspace", JSON.createObjectNode())));
        ObjectNode answer = JSON.createObjectNode().put("plan", plan.toString()).put("cleanExit", true);
        answer.putArray("changedFiles").add("a.txt");
        answer.putArray("changes").add(JSON.createObjectNode().put("path", "a.txt").put("oldText", "one\n").put("newText", "two\n").put("cleanBefore", true));
        answer.putArray("changesOmitted");
        registry.record("developer", "brief for " + plan, answer);
        developerPlan = plan.toString();
        registry.startedBy(developerPlan, chiefEngineerPlan);
    }

    /** The discard call for the developer's plan, run as the given caller, or with no caller identity at all when callerId is null. */
    private ToolResponse discardAs(String callerId) {
        ObjectNode arguments = JSON.createObjectNode().put("action", "discard").put("folder", repo.toString()).put("planId", developerPlan);
        arguments.putArray("files").add("a.txt");
        if (callerId == null) {
            return git.execute(arguments);
        }
        return CallerIdentity.supplied(callerId).speaking(() -> git.execute(arguments));
    }

    private static String refusedWith(ToolResponse answer) {
        assertFalse(answer.isSuccess(), "the call was not refused");
        return answer.getError().getCode() + ": " + answer.getError().getMessage();
    }

    private void assertPutBack(ToolResponse answer) throws IOException {
        assertTrue(answer.isSuccess(), String.valueOf(answer.getError()));
        assertEquals("one\n", Files.readString(repo.resolve("a.txt")), "the file does not hold the old text again");
    }

    private void assertRefusedAndUntouched(ToolResponse answer) throws IOException {
        String said = refusedWith(answer);
        assertTrue(said.startsWith("NOT_YOUR_HIRE"), said);
        assertEquals("two\n", Files.readString(repo.resolve("a.txt")), "a file was put back although the call was refused");
    }

    @Test
    @DisplayName("28hb-219: the chat's principal key puts back the file of a developer three levels below its pm")
    void thePrincipalKeyDiscardsADeveloperHireOfItsChat() throws Exception {
        assertPutBack(discardAs(principalKey));
    }

    @Test
    @DisplayName("28hb-219: the pm plan id puts back the file of the developer below its chief engineer")
    void thePmDiscardsTheDevelopersFile() throws Exception {
        assertPutBack(discardAs(pmPlan));
    }

    @Test
    @DisplayName("28hb-219: the chief engineer plan id puts back the file of the developer it hired")
    void theChiefEngineerDiscardsTheDevelopersFile() throws Exception {
        assertPutBack(discardAs(chiefEngineerPlan));
    }

    @Test
    @DisplayName("28hb-219: a sibling pm and its chief engineer under the same chat are refused NOT_YOUR_HIRE and the file stays")
    void aSiblingLeadIsRefused() throws Exception {
        String siblingPm = "sibling-pm-plan-" + stamp;
        String siblingChiefEngineer = "sibling-chief-engineer-plan-" + stamp;
        HireRegistry.shared().startedFrom(siblingPm, chatSession);
        HireRegistry.shared().startedBy(siblingChiefEngineer, siblingPm);

        assertRefusedAndUntouched(discardAs(siblingPm));
        assertRefusedAndUntouched(discardAs(siblingChiefEngineer));
    }

    @Test
    @DisplayName("28hb-219: the principal key of another chat is refused NOT_YOUR_HIRE and the file stays")
    void thePrincipalKeyOfAnotherChatIsRefused() throws Exception {
        String otherKey = "other-principal-key-" + stamp;
        HireRegistry.shared().speaksFor(otherKey, "other-chat-session-" + stamp);

        assertRefusedAndUntouched(discardAs(otherKey));
    }

    @Test
    @DisplayName("28hb-219: a call with no caller is refused NOT_YOUR_HIRE and the file stays")
    void aCallWithNoCallerIsRefused() throws Exception {
        assertRefusedAndUntouched(discardAs(null));
    }
}
