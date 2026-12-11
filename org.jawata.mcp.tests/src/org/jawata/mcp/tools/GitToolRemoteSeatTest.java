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
 * 28hb-221 piece 4: the published shape of the git tool and the publish tool, which together hold the nineteen actions (the git
 * tool fourteen, the publish tool push, release, delete_ref, ci_rerun and, since 28i 1.9 I5b, gate). The seat's tool list is the only permission (28hb-202):
 * no action is refused by a seat rule, and the descriptions say so; the schemas, the descriptions and the unknown-action answers name all
 * nineteen. gh is a stand-in script that
 * only logs its arguments, so no call can reach GitHub; the repository is a scratch one with no remote.
 */
class GitToolRemoteSeatTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static final List<String> ALL = List.of("commit", "release", "discard", "bump", "push", "fetch", "merge", "ci_runs", "ci_log", "ci_rerun",
        "latest_release", "issue_create", "issue_comment", "issue_close", "pr_create", "pr_comment", "pr_close", "delete_ref", "gate");

    /** The publish tool's five actions, in the order its schema names them: the four it took from the git tool, and the release gate (I5b). */
    private static final List<String> PUBLISH_ACTIONS = List.of("push", "release", "delete_ref", "ci_rerun", "gate");

    /** The git tool's own fourteen actions, in the order its schema names them. */
    private static final List<String> GIT_ACTIONS = List.of("commit", "discard", "bump", "fetch", "merge", "ci_runs", "ci_log",
        "latest_release", "issue_create", "issue_comment", "issue_close", "pr_create", "pr_comment", "pr_close");

    private static final List<String> NOT_DISCARD = ALL.stream().filter(name -> !name.equals("discard")).toList();

    @TempDir
    Path work;

    private Path repo;
    private Path ghLog;
    private GitTool git;
    private PublishTool publish;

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
        publish = new PublishTool(gh.toString());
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
            Tool tool = PUBLISH_ACTIONS.contains(arguments.path("action").asText()) ? publish : git;
            return CallerIdentity.supplied(key).speaking(() -> tool.execute(arguments));
        }
    }

    @Test
    @DisplayName("28i I4d2 (was 28hb-221 R5): a hire of the test-manager seat is refused none of the 18 actions but discard by its seat (I5b3: gate among them); each answers its own outcome, delete_ref NO_HIS_WORD and release and gate NO_RELEASE_WORD, no gate job is started; nothing changes; discard is not refused")
    void aTestManagerHireIsNotRefusedAnyActionBySeat() throws Exception {
        for (String action : NOT_DISCARD) {
            ObjectNode call = arguments(action);
            if (action.equals("delete_ref")) {
                call.put("refKind", "tag").put("name", "v0.0.1");
            }
            ToolResponse answer = callAs("test-manager", "p4-test-manager-" + action, call);

            String code = answer.isSuccess() ? "" : answer.getError().getCode();
            assertNotEquals("SEAT_NOT_ALLOWED", code, "a test-manager hire was refused " + action + " by its seat");
            if (action.equals("delete_ref")) {
                assertEquals("NO_HIS_WORD", code, "delete_ref without his word");
            }
            if (action.equals("release")) {
                assertEquals("NO_RELEASE_WORD", code, "release without an order");
            }
            if (action.equals("gate")) {
                assertEquals("NO_RELEASE_WORD", code, "gate without an order");
                assertTrue(ShellJobs.shared().runningFor("p4-test-manager-gate").isEmpty(), "a gate job was started with no order");
            }
        }
        assertEquals("start", run(repo, "log", "-1", "--format=%s"), "a commit was made");
        assertEquals("", run(repo, "tag"), "a tag was made");
        assertEquals("M a.txt", run(repo, "status", "--porcelain").replaceAll("^\\s+", "M "), "the working tree changed");
        assertEquals(List.of(), ghWrites(), "gh was asked something that changes GitHub: " + ghCalls());

        ToolResponse discard = callAs("test-manager", "p4-test-manager-discard", arguments("discard"));
        assertFalse(discard.isSuccess(), "a discard without files succeeded");
        assertEquals("INVALID_PARAMETER", discard.getError().getCode(), "discard was refused by the seat rule: " + discard.getError().getMessage());
    }

    @Test
    @DisplayName("28hb-221 R5: a hire of the pm seat and one of the main seat are refused none of the 18 actions by their seat, and gh is asked nothing that changes anything")
    void aPmHireAndAMainHireAreRefusedNoActionBySeat() throws Exception {
        for (String seat : List.of("pm", "main")) {
            for (String action : NOT_DISCARD) {
                ToolResponse answer = callAs(seat, "p4-" + seat + "-" + action, arguments(action));

                assertNotEquals("SEAT_NOT_ALLOWED", answer.isSuccess() ? "" : answer.getError().getCode(), "a " + seat + " hire was refused " + action + " by its seat");
            }
        }
        assertEquals("start", run(repo, "log", "-1", "--format=%s"), "a commit was made");
        assertEquals("", run(repo, "tag"), "a tag was made");
        assertEquals(List.of(), ghWrites(), "gh was asked something that changes GitHub: " + ghCalls());
    }

    @Test
    @DisplayName("28hb-221 R5: a call with no calling hire is not refused by the seat rule for any of the 18 actions")
    void aCallWithNoCallingHireIsNotRefusedBySeat() throws Exception {
        for (String action : NOT_DISCARD) {
            Tool tool = PUBLISH_ACTIONS.contains(action) ? publish : git;
            ToolResponse answer = tool.execute(arguments(action));

            assertNotEquals("SEAT_NOT_ALLOWED", answer.isSuccess() ? "" : answer.getError().getCode(), "a caller with no hire was refused " + action + " by a seat");
        }
        assertEquals(List.of(), ghWrites(), "gh was asked something that changes GitHub: " + ghCalls());
    }

    @Test
    @DisplayName("28hb-221 R5: the action enum of the schema lists the 19 actions in order (git 14, publish 5), and the required parameters are still action and folder")
    void theSchemaNamesTheNineteenActionsInOrder() {
        Map<String, Object> schema = git.getInputSchema();
        Map<?, ?> properties = (Map<?, ?>) schema.get("properties");

        assertEquals(GIT_ACTIONS, ((Map<?, ?>) properties.get("action")).get("enum"));
        assertEquals(List.of("action", "folder"), schema.get("required"));
        Map<String, Object> publishSchema = publish.getInputSchema();
        assertEquals(PUBLISH_ACTIONS, ((Map<?, ?>) ((Map<?, ?>) publishSchema.get("properties")).get("action")).get("enum"));
        assertEquals(List.of("action", "folder"), publishSchema.get("required"));
        List<String> together = new ArrayList<>(GIT_ACTIONS);
        together.addAll(PUBLISH_ACTIONS);
        assertEquals(ALL.stream().sorted().toList(), together.stream().sorted().toList(), "the two tools together no longer name the 19 actions");
    }

    @Test
    @DisplayName("28hb-221 R5: each new parameter of the schema exists with its type, each description starts with the actions it belongs to, and refKind is an enum of tag, branch, release")
    void theNewParametersAreInTheSchema() {
        Map<?, ?> properties = (Map<?, ?>) git.getInputSchema().get("properties");
        Map<?, ?> publishProperties = (Map<?, ?>) publish.getInputSchema().get("properties");
        Map<String, String> types = Map.of("sha", "string", "runId", "integer", "number", "integer", "title", "string", "body", "string",
            "base", "string", "head", "string");
        Map<String, String> firstWords = Map.of("sha", "ci_runs", "runId", "ci_log", "number", "issue_comment", "title", "issue_create",
            "body", "issue_create", "base", "pr_create", "head", "pr_create");
        Map<String, String> publishTypes = Map.of("force", "boolean", "runId", "integer", "refKind", "string", "name", "string");
        Map<String, String> publishFirstWords = Map.of("force", "push", "runId", "ci_rerun", "refKind", "delete_ref", "name", "delete_ref");

        for (Map.Entry<String, String> entry : types.entrySet()) {
            Map<?, ?> property = (Map<?, ?>) properties.get(entry.getKey());
            assertTrue(property != null, "the schema has no property " + entry.getKey());
            assertEquals(entry.getValue(), property.get("type"), entry.getKey());
            String description = String.valueOf(property.get("description"));
            assertTrue(description.startsWith(firstWords.get(entry.getKey())), entry.getKey() + ": " + description);
        }
        for (Map.Entry<String, String> entry : publishTypes.entrySet()) {
            Map<?, ?> property = (Map<?, ?>) publishProperties.get(entry.getKey());
            assertTrue(property != null, "the publish schema has no property " + entry.getKey());
            assertEquals(entry.getValue(), property.get("type"), entry.getKey());
            String description = String.valueOf(property.get("description"));
            assertTrue(description.startsWith(publishFirstWords.get(entry.getKey())), entry.getKey() + ": " + description);
        }
        assertEquals(List.of("tag", "branch", "release"), ((Map<?, ?>) publishProperties.get("refKind")).get("enum"));
        for (String old : List.of("folder", "planId", "message", "files", "recheck", "version")) {
            assertTrue(properties.containsKey(old), "the property " + old + " is gone");
        }
        for (String old : List.of("folder", "tag", "notes", "publish")) {
            assertTrue(publishProperties.containsKey(old), "the publish property " + old + " is gone");
        }
    }

    @Test
    @DisplayName("28hb-221 R5 / 28i I4d2b: each description names its actions within its first 1,500 characters (git 14, publish 5), stays under 4,096, no longer names the seat rule, and says the seat's tool list decides")
    void theDescriptionsNameTheirActionsAndStayShort() {
        String description = git.getDescription();
        String publishDescription = publish.getDescription();

        String head = description.substring(0, Math.min(1500, description.length()));
        for (String action : GIT_ACTIONS) {
            assertTrue(head.contains(action), action + " is not named in the first 1,500 characters");
        }
        String publishHead = publishDescription.substring(0, Math.min(1500, publishDescription.length()));
        for (String action : PUBLISH_ACTIONS) {
            assertTrue(publishHead.contains(action), action + " is not named in the first 1,500 characters of the publish description");
        }
        assertTrue(description.length() < 4096, "the description is " + description.length() + " characters");
        assertTrue(publishDescription.length() < 4096, "the publish description is " + publishDescription.length() + " characters");
        assertFalse(description.contains("No other git write."), "the old sentence stands");
        assertFalse(description.contains("every action except discard"), description);
        assertFalse(publishDescription.contains("other than the pm or main"), publishDescription);
        assertTrue(description.contains("seat's tool list"), description);
        assertTrue(publishDescription.contains("seat's tool list"), publishDescription);
    }

    @Test
    @DisplayName("28hb-221 R5: an unknown action is refused INVALID_PARAMETER naming action, with a message that lists all 19 actions (git 14, publish 5)")
    void anUnknownActionAnswerListsTheNineteenActions() {
        ToolResponse answer = git.execute(JSON.createObjectNode().put("action", "frobnicate").put("folder", repo.toString()));

        assertEquals("INVALID_PARAMETER", answer.getError().getCode());
        String message = answer.getError().getMessage();
        assertTrue(message.contains("'action'"), message);
        assertTrue(message.contains("action must be one of " + String.join(", ", GIT_ACTIONS)), message);

        ToolResponse publishAnswer = publish.execute(JSON.createObjectNode().put("action", "frobnicate").put("folder", repo.toString()));

        assertEquals("INVALID_PARAMETER", publishAnswer.getError().getCode());
        String publishMessage = publishAnswer.getError().getMessage();
        assertTrue(publishMessage.contains("'action'"), publishMessage);
        assertTrue(publishMessage.contains("action must be one of " + String.join(", ", PUBLISH_ACTIONS)), publishMessage);
    }
}
