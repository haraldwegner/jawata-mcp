package org.jawata.mcp.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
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
 * 28i 1.9 I3a: the publish tool, which holds the four actions that reach the remote and cannot be taken back (push, release, delete_ref,
 * ci_rerun) and which the git tool no longer answers, and (I5b) its fifth action, gate, which starts the repository's release gate. The repository is a temporary one: a local bare repository is the origin, the clone named
 * repo is the working repository, and gh is a stand-in script that appends its arguments to a log and prints canned text.
 */
class PublishToolTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static final List<String> FOUR = List.of("push", "release", "delete_ref", "ci_rerun");

    /** The publish tool's actions: the four that moved from the git tool, and the release gate (28i 1.9 I5b). */
    private static final List<String> FIVE = List.of("push", "release", "delete_ref", "ci_rerun", "gate");

    @TempDir
    Path work;

    private Path repo;
    private Path upstream;
    private Path ghLog;
    private Path canned;
    private Path gh;

    private static String git(Path dir, String... command) throws IOException, InterruptedException {
        List<String> line = new ArrayList<>(List.of("git", "-C", dir.toString()));
        line.addAll(List.of(command));
        Process process = new ProcessBuilder(line).redirectErrorStream(true).start();
        String out = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertEquals(0, process.waitFor(), String.join(" ", line) + ": " + out);
        return out.strip();
    }

    @BeforeEach
    void aCloneOfABareOriginAndAStandInGh() throws Exception {
        upstream = work.resolve("upstream.git");
        git(work, "init", "-q", "--bare", upstream.toString());
        repo = Files.createDirectories(work.resolve("repo"));
        git(repo, "init", "-q", "-b", "main");
        git(repo, "config", "user.name", "Person");
        git(repo, "config", "user.email", "person@example.invalid");
        git(repo, "config", "core.autocrlf", "false");
        Files.writeString(repo.resolve("a.txt"), "one\n");
        git(repo, "add", "a.txt");
        git(repo, "commit", "-q", "-m", "start");
        git(repo, "remote", "add", "origin", upstream.toString());
        git(repo, "push", "-q", "-u", "origin", "main");
        ghLog = work.resolve("gh.log");
        canned = work.resolve("gh.canned");
        Files.writeString(canned, "");
        gh = GhStandIn.write(work, "gh-stand-in", "echo \"$*\" >> '" + GhStandIn.inScript(ghLog) + "'\ncat '" + GhStandIn.inScript(canned) + "'\n");
    }

    private ObjectNode arguments(String action) {
        ObjectNode arguments = JSON.createObjectNode().put("action", action).put("folder", repo.toString());
        if (action.equals("release")) {
            arguments.put("tag", "v9.9.9").put("notes", "notes").put("publish", false);
        }
        return arguments;
    }

    private List<String> ghCalls() throws IOException {
        return Files.exists(ghLog) ? Files.readAllLines(ghLog) : List.of();
    }

    /** The call of a hire of the given seat: the registry knows the caller's key as the plan of a hire of that seat. */
    private ToolResponse callAs(String seat, ObjectNode arguments) {
        String key = "i3a-" + seat + "-" + arguments.path("action").asText() + "-" + System.nanoTime();
        try (HireRegistry.Registration running = HireRegistry.shared().begin(seat, "I3a " + seat + " calls " + arguments.path("action").asText(), "", "", Optional.empty())) {
            HireRegistry.shared().planOpened(key);
            return CallerIdentity.supplied(key).speaking(() -> new PublishTool(gh.toString()).execute(arguments));
        }
    }

    @Test
    @DisplayName("28i I3a (1), I5b3: the tool is named publish and the action enum of its schema is exactly push, release, delete_ref, ci_rerun, gate")
    void theToolIsNamedPublishAndItsActionsAreTheFive() {
        PublishTool publish = new PublishTool(gh.toString());

        Map<?, ?> properties = (Map<?, ?>) publish.getInputSchema().get("properties");

        assertEquals("publish", publish.getName());
        assertEquals(FIVE, ((Map<?, ?>) properties.get("action")).get("enum"));
        assertEquals(List.of("action", "folder"), publish.getInputSchema().get("required"));
        for (String parameter : List.of("folder", "tag", "notes", "publish", "force", "refKind", "name", "runId")) {
            assertTrue(properties.containsKey(parameter), "the schema has no property " + parameter);
        }
        String description = publish.getDescription();
        for (String action : FIVE) {
            assertTrue(description.contains(action), action + " is not named in the description");
        }
    }

    @Test
    @DisplayName("28i I3a (2): publish(action=push) of a pm caller pushes the branch to the upstream of the repository, as git(action=push) did")
    void aPmCallersPushReachesTheUpstream() throws Exception {
        Files.writeString(repo.resolve("b.txt"), "two\n");
        git(repo, "add", "b.txt");
        git(repo, "commit", "-q", "-m", "clean commit");
        String head = git(repo, "rev-parse", "HEAD");

        ToolResponse answer = callAs("pm", arguments("push"));

        assertTrue(answer.isSuccess(), String.valueOf(answer.getError()));
        Map<?, ?> data = (Map<?, ?>) answer.getData();
        assertEquals(head, git(upstream, "rev-parse", "main"));
        assertEquals(head, data.get("pushed"));
        assertEquals("main", data.get("branch"));
        assertEquals(Boolean.FALSE, data.get("forced"));
    }

    @Test
    @DisplayName("28i I3a (3): publish(action=ci_rerun, runId) through the stand-in gh runs `run rerun <id> --failed` and answers the id and gh's output")
    void aFailedRunIsRerunThroughPublish() throws Exception {
        Files.writeString(canned, "Requested rerun of run 55\n");

        ToolResponse answer = CallerIdentity.supplied("i3a-rerun-" + System.nanoTime())
            .speaking(() -> new PublishTool(gh.toString()).execute(arguments("ci_rerun").put("runId", "55")));

        assertTrue(answer.isSuccess(), String.valueOf(answer.getError()));
        Map<?, ?> data = (Map<?, ?>) answer.getData();
        assertEquals(List.of("run rerun 55 --failed"), ghCalls());
        assertEquals("55", String.valueOf(data.get("rerun")));
        assertTrue(String.valueOf(data.get("output")).contains("Requested rerun of run 55"), String.valueOf(data.get("output")));
    }

    @Test
    @DisplayName("28i I3a (4): publish(action=delete_ref) with a refKind that is not tag, branch or release is INVALID_PARAMETER naming refKind, and gh is not called")
    void aDeleteWithAnUnknownRefKindIsRefused() throws Exception {
        ToolResponse answer = CallerIdentity.supplied("i3a-delete-" + System.nanoTime())
            .speaking(() -> new PublishTool(gh.toString()).execute(arguments("delete_ref").put("refKind", "stash").put("name", "x")));

        assertFalse(answer.isSuccess(), "a delete of an unknown kind of ref was accepted");
        assertEquals("INVALID_PARAMETER", answer.getError().getCode());
        assertTrue(answer.getError().getMessage().contains("refKind"), answer.getError().getMessage());
        assertEquals(List.of(), ghCalls());
    }

    @Test
    @DisplayName("28i I3a (5): publish(action=release) without the person's release word is refused NO_RELEASE_WORD as the git tool refused it; no tag is made and gh is not called")
    void aReleaseWithoutTheReleaseWordIsRefused() throws Exception {
        ToolResponse answer = CallerIdentity.supplied("i3a-release-" + System.nanoTime())
            .speaking(() -> new PublishTool(gh.toString()).execute(arguments("release")));

        assertFalse(answer.isSuccess(), "a release was made without the person's word");
        assertEquals("NO_RELEASE_WORD", answer.getError().getCode());
        assertTrue(answer.getError().getMessage().contains("release order is needed") && answer.getError().getMessage().contains("none is held"),
            answer.getError().getMessage());
        assertFalse(answer.getError().getMessage().contains("his last message"), answer.getError().getMessage());
        assertEquals("", git(repo, "tag"), "a tag was made");
        assertEquals("", git(upstream, "tag"), "a tag reached the remote");
        assertEquals(List.of(), ghCalls());
    }

    @Test
    @DisplayName("28i I3a (6), I5b3: an unknown action is INVALID_PARAMETER naming action, and its message lists exactly push, release, delete_ref, ci_rerun, gate")
    void anUnknownActionNamesTheFiveActions() {
        ToolResponse answer = new PublishTool(gh.toString()).execute(JSON.createObjectNode().put("action", "frobnicate").put("folder", repo.toString()));

        assertFalse(answer.isSuccess());
        assertEquals("INVALID_PARAMETER", answer.getError().getCode());
        String message = answer.getError().getMessage();
        assertTrue(message.contains("'action'"), message);
        assertTrue(message.endsWith("action must be one of push, release, delete_ref, ci_rerun, gate"), message);
    }

    @Test
    @DisplayName("28i 1.9 I4d1 (was 28i I3a (7)): a hire of the test-manager seat is not refused SEAT_NOT_ALLOWED for any of the five actions (I5b3: gate too); each is answered for its own reason (release and gate NO_RELEASE_WORD without an order, delete_ref NO_HIS_WORD), no tag is made, no gate job is started and the remote does not move")
    void aHireOfAnySeatIsNotRefusedBySeatByPublish() throws Exception {
        String remoteHead = git(upstream, "rev-parse", "main");
        java.util.Map<String, ToolResponse> answers = new java.util.HashMap<>();
        for (String action : FIVE) {
            ToolResponse answer = callAs("test-manager", arguments(action).put("runId", "55").put("refKind", "tag").put("name", "v9.9.9"));

            String code = answer.isSuccess() ? "" : answer.getError().getCode();
            assertFalse("SEAT_NOT_ALLOWED".equals(code), "a test-manager hire was refused " + action + " by its seat: " + answer.getError());
            answers.put(action, answer);
        }
        assertTrue(answers.containsKey("release"), "release was not walked");
        assertTrue(answers.containsKey("gate"), "gate was not walked");
        assertTrue(answers.containsKey("delete_ref"), "delete_ref was not walked");
        assertEquals("NO_RELEASE_WORD", answers.get("release").getError().getCode(), "release: " + answers.get("release").getError());
        assertFalse(answers.get("release").isSuccess(), "release was started with no order: " + answers.get("release").getData());
        assertEquals("NO_RELEASE_WORD", answers.get("gate").getError().getCode(), "gate: " + answers.get("gate").getError());
        assertFalse(answers.get("gate").isSuccess(), "gate was started with no order: " + answers.get("gate").getData());
        assertEquals("NO_HIS_WORD", answers.get("delete_ref").getError().getCode(), "delete_ref: " + answers.get("delete_ref").getError());
        assertEquals("", git(repo, "tag"), "a tag was made");
        assertEquals(remoteHead, git(upstream, "rev-parse", "main"), "the remote moved");
        assertEquals(List.of("run rerun 55 --failed"), ghCalls(), "gh was called for anything but the rerun");
    }

    @Test
    @DisplayName("28i 1.9 I4d1: neither the git tool's nor the publish tool's description says an action is refused to a seat other than the pm or main, and the publish tool's names neither a 24-hour word nor a release word")
    void theDescriptionsNoLongerNameTheSeatRuleOrTheReleaseWord() {
        String git = new GitTool(new PlanLedger(), () -> null, gh.toString()).getDescription();
        String publish = new PublishTool(gh.toString()).getDescription();

        assertFalse(git.contains("other than the pm or main"), git);
        assertFalse(publish.contains("other than the pm or main"), publish);
        assertFalse(publish.contains("24 hours"), publish);
        assertFalse(publish.contains("release word"), publish);
        assertTrue(publish.contains("gate"), "the publish tool's description does not name its gate action: " + publish);
        assertTrue(git.contains("seat's tool list") && publish.contains("seat's tool list"), "the descriptions do not say the seat's tool list decides");
    }

    @Test
    @DisplayName("28i I3a (8): git(action=push) is INVALID_PARAMETER and the actions its message lists include none of push, release, delete_ref, ci_rerun")
    void theGitToolNoLongerAnswersTheFourActions() {
        for (String action : FOUR) {
            ToolResponse answer = new GitTool(new PlanLedger(), () -> null, gh.toString()).execute(arguments(action));

            assertFalse(answer.isSuccess(), "the git tool still answered " + action);
            assertEquals("INVALID_PARAMETER", answer.getError().getCode(), action);
            String message = answer.getError().getMessage();
            String listed = message.substring(message.indexOf("action must be one of ") + "action must be one of ".length());
            List<String> names = Arrays.stream(listed.split(",\\s*")).map(String::strip).toList();
            for (String moved : FOUR) {
                assertFalse(names.contains(moved), "the git tool's message lists " + moved + ": " + message);
            }
        }
    }
}
