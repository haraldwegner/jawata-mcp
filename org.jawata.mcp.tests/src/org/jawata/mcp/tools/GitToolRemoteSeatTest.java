package org.jawata.mcp.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.jawata.mcp.execution.HireRegistry;
import org.jawata.mcp.learn.PlanLedger;
import org.jawata.mcp.models.CallerIdentity;
import org.jawata.mcp.models.ToolResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * 28hb-221 piece 4: the seat rule and the published shape of the git tool with its eighteen actions. A calling hire of a seat other than pm and main
 * is refused every action but discard; the schema, the description and the unknown-action answer name all eighteen. gh is a stand-in script that
 * only logs its arguments, so no call can reach GitHub; the repository is a scratch one with no remote.
 */
class GitToolRemoteSeatTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static final List<String> ALL = List.of("commit", "release", "discard", "bump", "push", "fetch", "merge", "ci_runs", "ci_log", "ci_rerun",
        "latest_release", "issue_create", "issue_comment", "issue_close", "pr_create", "pr_comment", "pr_close", "delete_ref");

    private static final List<String> NOT_DISCARD = ALL.stream().filter(name -> !name.equals("discard")).toList();

    @TempDir
    Path work;

    private Path repo;
    private Path ghLog;
    private GitTool git;

    private static String run(Path dir, String... command) throws IOException, InterruptedException {
        List<String> line = new ArrayList<>(List.of("git", "-C", dir.toString()));
        line.addAll(List.of(command));
        Process process = new ProcessBuilder(line).redirectErrorStream(true).start();
        String out = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertEquals(0, process.waitFor(), String.join(" ", line) + ": " + out);
        return out.strip();
    }

    @BeforeEach
    void aRepositoryWithOneCommitNoRemoteAndAStandInGh() throws Exception {
        repo = Files.createDirectories(work.resolve("repo"));
        run(repo, "init", "-q", "-b", "main");
        run(repo, "config", "user.name", "Person");
        run(repo, "config", "user.email", "person@example.invalid");
        run(repo, "config", "core.autocrlf", "false");
        Files.writeString(repo.resolve("a.txt"), "one\n");
        run(repo, "add", "a.txt");
        run(repo, "commit", "-q", "-m", "start");
        Files.writeString(repo.resolve("a.txt"), "two\n");
        ghLog = work.resolve("gh.log");
        Path gh = work.resolve("gh-stand-in.sh");
        Files.writeString(gh, "#!/bin/bash\necho \"$*\" >> '" + ghLog + "'\n");
        assertTrue(gh.toFile().setExecutable(true), "the stand-in gh could not be made executable");
        git = new GitTool(new PlanLedger(), () -> null, gh.toString());
    }

    /** The arguments of one action, as little as a caller would send: the release and the bump carry what they need to get as far as their own refusal. */
    private ObjectNode arguments(String action) {
        ObjectNode arguments = JSON.createObjectNode().put("action", action).put("folder", repo.toString());
        if (action.equals("release")) {
            arguments.put("tag", "v9.9.9").put("notes", "notes").put("publish", false);
        }
        if (action.equals("bump")) {
            arguments.put("version", "1.2.4");
        }
        return arguments;
    }

    private List<String> ghCalls() throws IOException {
        return Files.exists(ghLog) ? Files.readAllLines(ghLog) : List.of();
    }

    /** What the stand-in gh was asked, with the lines that would change something on GitHub picked out. */
    private List<String> ghWrites() throws IOException {
        return ghCalls().stream().filter(call -> call.startsWith("issue create") || call.startsWith("issue comment") || call.startsWith("issue close")
            || call.startsWith("pr create") || call.startsWith("pr comment") || call.startsWith("pr close") || call.startsWith("run rerun")
            || call.startsWith("release")).toList();
    }

    private ToolResponse callAs(String seat, String key, ObjectNode arguments) {
        try (HireRegistry.Registration running = HireRegistry.shared().begin(seat, "221 P4 " + seat + " calls " + arguments.path("action").asText(), "", "", Optional.empty())) {
            HireRegistry.shared().planOpened(key);
            return CallerIdentity.supplied(key).speaking(() -> git.execute(arguments));
        }
    }

    @Test
    @DisplayName("28hb-221 R5: a hire of the test-manager seat is refused each of the 17 actions but discard with SEAT_NOT_ALLOWED naming the action; nothing changes; discard is not refused")
    void aTestManagerHireIsRefusedEveryActionButDiscard() throws Exception {
        for (String action : NOT_DISCARD) {
            ToolResponse answer = callAs("test-manager", "p4-test-manager-" + action, arguments(action));

            assertFalse(answer.isSuccess(), "a test-manager hire was let through for " + action);
            assertEquals("SEAT_NOT_ALLOWED", answer.getError().getCode(), "first action not refused by its seat: " + action + " (" + answer.getError().getMessage() + ")");
            assertTrue(answer.getError().getMessage().contains(action), action + ": " + answer.getError().getMessage());
            assertTrue(answer.getError().getMessage().contains("test-manager"), action + ": " + answer.getError().getMessage());
        }
        assertEquals("start", run(repo, "log", "-1", "--format=%s"), "a commit was made");
        assertEquals("", run(repo, "tag"), "a tag was made");
        assertEquals("M a.txt", run(repo, "status", "--porcelain").replaceAll("^\\s+", "M "), "the working tree changed");
        assertEquals(List.of(), ghCalls(), "the stand-in gh was called for a refused seat");

        ToolResponse discard = callAs("test-manager", "p4-test-manager-discard", arguments("discard"));
        assertFalse(discard.isSuccess(), "a discard without files succeeded");
        assertEquals("INVALID_PARAMETER", discard.getError().getCode(), "discard was refused by the seat rule: " + discard.getError().getMessage());
    }

    @Test
    @DisplayName("28hb-221 R5: a hire of the pm seat and one of the main seat are refused none of the 17 actions by their seat, and gh is asked nothing that changes anything")
    void aPmHireAndAMainHireAreRefusedNoActionBySeat() throws Exception {
        for (String seat : List.of("pm", "main")) {
            for (String action : NOT_DISCARD) {
                ToolResponse answer = callAs(seat, "p4-" + seat + "-" + action, arguments(action));

                if (!answer.isSuccess()) {
                    assertNotEquals("SEAT_NOT_ALLOWED", answer.getError().getCode(), "a " + seat + " hire was refused " + action + " by its seat");
                }
            }
        }
        assertEquals("start", run(repo, "log", "-1", "--format=%s"), "a commit was made");
        assertEquals("", run(repo, "tag"), "a tag was made");
        assertEquals(List.of(), ghWrites(), "gh was asked something that changes GitHub: " + ghCalls());
    }

    @Test
    @DisplayName("28hb-221 R5: a call with no calling hire is not refused by the seat rule for any of the 17 actions")
    void aCallWithNoCallingHireIsNotRefusedBySeat() throws Exception {
        for (String action : NOT_DISCARD) {
            ToolResponse answer = git.execute(arguments(action));

            if (!answer.isSuccess()) {
                assertNotEquals("SEAT_NOT_ALLOWED", answer.getError().getCode(), "a caller with no hire was refused " + action + " by a seat");
            }
        }
        assertEquals(List.of(), ghWrites(), "gh was asked something that changes GitHub: " + ghCalls());
    }

    @Test
    @DisplayName("28hb-221 R5: the action enum of the schema lists the 18 actions in order, and the required parameters are still action and folder")
    void theSchemaNamesTheEighteenActionsInOrder() {
        Map<String, Object> schema = git.getInputSchema();
        Map<?, ?> properties = (Map<?, ?>) schema.get("properties");

        assertEquals(ALL, ((Map<?, ?>) properties.get("action")).get("enum"));
        assertEquals(List.of("action", "folder"), schema.get("required"));
    }

    @Test
    @DisplayName("28hb-221 R5: each new parameter of the schema exists with its type, each description starts with the actions it belongs to, and refKind is an enum of tag, branch, release")
    void theNewParametersAreInTheSchema() {
        Map<?, ?> properties = (Map<?, ?>) git.getInputSchema().get("properties");
        Map<String, String> types = Map.of("force", "boolean", "sha", "string", "runId", "integer", "number", "integer", "title", "string", "body", "string",
            "base", "string", "head", "string", "refKind", "string", "name", "string");
        Map<String, String> firstWords = Map.of("force", "push", "sha", "ci_runs", "runId", "ci_log", "number", "issue_comment", "title", "issue_create",
            "body", "issue_create", "base", "pr_create", "head", "pr_create", "refKind", "delete_ref", "name", "delete_ref");

        for (Map.Entry<String, String> entry : types.entrySet()) {
            Map<?, ?> property = (Map<?, ?>) properties.get(entry.getKey());
            assertTrue(property != null, "the schema has no property " + entry.getKey());
            assertEquals(entry.getValue(), property.get("type"), entry.getKey());
            String description = String.valueOf(property.get("description"));
            assertTrue(description.startsWith(firstWords.get(entry.getKey())), entry.getKey() + ": " + description);
        }
        assertEquals(List.of("tag", "branch", "release"), ((Map<?, ?>) properties.get("refKind")).get("enum"));
        for (String old : List.of("folder", "planId", "message", "files", "recheck", "tag", "notes", "publish", "version")) {
            assertTrue(properties.containsKey(old), "the property " + old + " is gone");
        }
    }

    @Test
    @DisplayName("28hb-221 R5: the description names all 18 actions within its first 1,500 characters, stays under 4,096, and says every action except discard is refused to another seat")
    void theDescriptionNamesTheEighteenActionsAndStaysShort() {
        String description = git.getDescription();

        String head = description.substring(0, Math.min(1500, description.length()));
        for (String action : ALL) {
            assertTrue(head.contains(action), action + " is not named in the first 1,500 characters");
        }
        assertTrue(description.length() < 4096, "the description is " + description.length() + " characters");
        assertFalse(description.contains("No other git write."), "the old sentence stands");
        assertTrue(description.contains("every action except discard"), description);
    }

    @Test
    @DisplayName("28hb-221 R5: an unknown action is refused INVALID_PARAMETER naming action, with a message that lists all 18 actions")
    void anUnknownActionAnswerListsTheEighteenActions() {
        ToolResponse answer = git.execute(JSON.createObjectNode().put("action", "frobnicate").put("folder", repo.toString()));

        assertEquals("INVALID_PARAMETER", answer.getError().getCode());
        String message = answer.getError().getMessage();
        assertTrue(message.contains("'action'"), message);
        assertTrue(message.contains("action must be one of " + String.join(", ", ALL)), message);
    }
}
