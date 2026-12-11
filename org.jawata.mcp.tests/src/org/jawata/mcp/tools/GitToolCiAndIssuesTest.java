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
import java.util.Map;
import java.util.Set;
import java.util.stream.IntStream;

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
 * 28hb-221 piece 3: the gh actions of the git tool (ci_runs, ci_log, latest_release, issue_create, issue_comment, issue_close, pr_create,
 * pr_comment, pr_close) and ci_rerun of the publish tool. The real GitHub is never reached: gh is a stand-in bash script that appends its arguments, joined by one space, to a log
 * file and prints the canned text the test put in a file. Every action is reached through GitTool#execute, except ci_rerun, which goes through PublishTool#execute.
 */
class GitToolCiAndIssuesTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @TempDir
    Path work;

    private Path repo;
    private Path log;
    private Path canned;
    private Path gh;
    private String key;

    private static String git(Path dir, String... command) throws IOException, InterruptedException {
        List<String> line = new ArrayList<>(List.of("git", "-C", dir.toString()));
        line.addAll(List.of(command));
        Process process = new ProcessBuilder(line).redirectErrorStream(true).start();
        String out = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertEquals(0, process.waitFor(), String.join(" ", line) + ": " + out);
        return out.strip();
    }

    @BeforeEach
    void aRepositoryWithOneCommitAndAStandInGh() throws Exception {
        repo = Files.createDirectories(work.resolve("repo"));
        git(repo, "init", "-q", "-b", "main");
        git(repo, "config", "user.name", "Person");
        git(repo, "config", "user.email", "person@example.invalid");
        git(repo, "config", "core.autocrlf", "false");
        Files.writeString(repo.resolve("a.txt"), "one\n");
        git(repo, "add", "a.txt");
        git(repo, "commit", "-q", "-m", "start");
        log = work.resolve("gh.log");
        canned = work.resolve("gh.canned");
        Files.writeString(canned, "");
        gh = GhStandIn.write(work, "gh-stand-in", "echo \"$*\" >> '" + GhStandIn.inScript(log) + "'\ncat '" + GhStandIn.inScript(canned) + "'\n");
        key = "principal-" + System.nanoTime();
    }

    private ToolResponse call(ObjectNode arguments) {
        return CallerIdentity.supplied(key).speaking(() -> new GitTool(new PlanLedger(), () -> null, gh.toString()).execute(arguments));
    }

    private ObjectNode arguments(String action) {
        return JSON.createObjectNode().put("action", action).put("folder", repo.toString());
    }

    private List<String> ghCalls() throws IOException {
        return Files.exists(log) ? Files.readAllLines(log) : List.of();
    }

    private Map<?, ?> data(ToolResponse answer) {
        assertTrue(answer.isSuccess(), String.valueOf(answer.getError()));
        return (Map<?, ?>) answer.getData();
    }

    private void ghAnswers(String text) throws IOException {
        Files.writeString(canned, text);
    }

    @Test
    @DisplayName("28hb-221 R4: a failed run's log is read back: ci_log runs gh run view <id> --log-failed and answers the three lines")
    void aFailedRunsLogIsReadBack() throws Exception {
        ghAnswers("first\nsecond\nthird\n");

        Map<?, ?> data = data(call(arguments("ci_log").put("runId", "123")));

        assertEquals(List.of("run view 123 --log-failed"), ghCalls());
        assertEquals(List.of("first", "second", "third"), data.get("lines"));
        assertEquals("123", String.valueOf(data.get("runId")));
    }

    @Test
    @DisplayName("28hb-221 R4: a log of 250 lines is answered as its last 200 lines, the first being line 51")
    void aLongLogIsCutToItsLastTwoHundredLines() throws Exception {
        ghAnswers(String.join("\n", IntStream.rangeClosed(1, 250).mapToObj(n -> "line " + n).toList()) + "\n");

        Map<?, ?> data = data(call(arguments("ci_log").put("runId", "9")));

        List<?> lines = (List<?>) data.get("lines");
        assertEquals(200, lines.size());
        assertEquals("line 51", lines.get(0));
        assertEquals("line 250", lines.get(199));
    }

    @Test
    @DisplayName("28hb-221 R4: ci_runs with a sha lists the runs of that commit and reduces gh's JSON to id, workflow, status, conclusion and url")
    void ciRunsOfAGivenShaAreListed() throws Exception {
        ghAnswers("[{\"databaseId\":7,\"status\":\"completed\",\"conclusion\":\"failure\",\"workflowName\":\"CI\","
            + "\"url\":\"https://example.invalid/runs/7\"}]\n");

        Map<?, ?> data = data(call(arguments("ci_runs").put("sha", "abc123")));

        assertEquals(List.of("run list --commit abc123 --json databaseId,status,conclusion,workflowName,url"), ghCalls());
        List<?> runs = (List<?>) data.get("runs");
        assertEquals(1, runs.size());
        Map<?, ?> run = (Map<?, ?>) runs.get(0);
        assertEquals("7", String.valueOf(run.get("id")));
        assertEquals("CI", run.get("workflow"));
        assertEquals("completed", run.get("status"));
        assertEquals("failure", run.get("conclusion"));
        assertEquals("https://example.invalid/runs/7", run.get("url"));
        assertEquals(Set.of("id", "workflow", "status", "conclusion", "url"), run.keySet());
    }

    @Test
    @DisplayName("28hb-221 R4: ci_runs without a sha asks for the folder's full HEAD hash")
    void ciRunsWithoutAShaTakesTheHeadOfTheFolder() throws Exception {
        ghAnswers("[]\n");
        String head = git(repo, "rev-parse", "HEAD");

        Map<?, ?> data = data(call(arguments("ci_runs")));

        assertEquals(40, head.length());
        assertEquals(List.of("run list --commit " + head + " --json databaseId,status,conclusion,workflowName,url"), ghCalls());
        assertEquals(List.of(), data.get("runs"));
    }

    @Test
    @DisplayName("28hb-221 R4: ci_rerun runs gh run rerun <id> --failed and answers the id and gh's output")
    void aFailedRunIsRerun() throws Exception {
        ghAnswers("Requested rerun of run 55\n");

        ObjectNode rerun = arguments("ci_rerun").put("runId", "55");
        Map<?, ?> data = data(CallerIdentity.supplied(key).speaking(() -> new PublishTool(gh.toString()).execute(rerun)));

        assertEquals(List.of("run rerun 55 --failed"), ghCalls());
        assertEquals("55", String.valueOf(data.get("rerun")));
        assertTrue(String.valueOf(data.get("output")).contains("Requested rerun of run 55"), String.valueOf(data.get("output")));
    }

    @Test
    @DisplayName("28hb-221 R4: latest_release reads the latest release of the repository and answers tag_name, name, published_at and html_url only")
    void theLatestReleaseIsReducedToFourFields() throws Exception {
        ghAnswers("{\"tag_name\":\"v1.2.3\",\"name\":\"Version 1.2.3\",\"published_at\":\"2026-12-01T10:00:00Z\","
            + "\"html_url\":\"https://example.invalid/releases/v1.2.3\",\"draft\":false}\n");

        Map<?, ?> data = data(call(arguments("latest_release")));

        assertEquals(List.of("api repos/{owner}/{repo}/releases/latest"), ghCalls());
        assertEquals(Set.of("tag_name", "name", "published_at", "html_url"), data.keySet());
        assertEquals("v1.2.3", data.get("tag_name"));
        assertEquals("Version 1.2.3", data.get("name"));
        assertEquals("2026-12-01T10:00:00Z", data.get("published_at"));
        assertEquals("https://example.invalid/releases/v1.2.3", data.get("html_url"));
    }

    private void anIssueOrPrAction(ObjectNode arguments, String expectedLine) throws Exception {
        ghAnswers("Working on it\nhttps://example.invalid/answer/1\n");

        Map<?, ?> data = data(call(arguments));

        assertEquals(List.of(expectedLine), ghCalls());
        assertEquals("https://example.invalid/answer/1", data.get("output"));
    }

    @Test
    @DisplayName("28hb-221: issue_create runs gh issue create --title <title> --body <body> and answers gh's last line")
    void anIssueIsCreated() throws Exception {
        anIssueOrPrAction(arguments("issue_create").put("title", "Bug").put("body", "It breaks"), "issue create --title Bug --body It breaks");
    }

    @Test
    @DisplayName("28hb-221: issue_comment runs gh issue comment <number> --body <body>")
    void anIssueIsCommented() throws Exception {
        anIssueOrPrAction(arguments("issue_comment").put("number", "12").put("body", "Seen too"), "issue comment 12 --body Seen too");
    }

    @Test
    @DisplayName("28hb-221: issue_close runs gh issue close <number>")
    void anIssueIsClosed() throws Exception {
        anIssueOrPrAction(arguments("issue_close").put("number", "12"), "issue close 12");
    }

    @Test
    @DisplayName("28hb-221: pr_create runs gh pr create with title, body, base and head")
    void aPullRequestIsCreated() throws Exception {
        anIssueOrPrAction(arguments("pr_create").put("title", "Fix").put("body", "The fix").put("base", "main").put("head", "topic"),
            "pr create --title Fix --body The fix --base main --head topic");
    }

    @Test
    @DisplayName("28hb-221: pr_comment runs gh pr comment <number> --body <body>")
    void aPullRequestIsCommented() throws Exception {
        anIssueOrPrAction(arguments("pr_comment").put("number", "7").put("body", "Looks fine"), "pr comment 7 --body Looks fine");
    }

    @Test
    @DisplayName("28hb-221: pr_close runs gh pr close <number>")
    void aPullRequestIsClosed() throws Exception {
        anIssueOrPrAction(arguments("pr_close").put("number", "7"), "pr close 7");
    }

    private void isRefusedNaming(ObjectNode arguments, String parameter) throws IOException {
        ToolResponse answer = call(arguments);

        assertFalse(answer.isSuccess(), arguments + " was accepted");
        assertEquals("INVALID_PARAMETER", answer.getError().getCode());
        assertTrue(answer.getError().getMessage().contains(parameter), answer.getError().getMessage());
        assertFalse(Files.exists(log), "gh was called for " + arguments + ": " + ghCalls());
    }

    @Test
    @DisplayName("28hb-221: ci_log without a runId is INVALID_PARAMETER naming runId and gh is not called")
    void aMissingRunIdIsRefused() throws Exception {
        isRefusedNaming(arguments("ci_log"), "runId");
    }

    @Test
    @DisplayName("28hb-221: a runId that is not all digits is INVALID_PARAMETER naming runId and gh is not called")
    void aRunIdThatIsNotANumberIsRefused() throws Exception {
        ObjectNode rerun = arguments("ci_rerun").put("runId", "12x");

        ToolResponse answer = CallerIdentity.supplied(key).speaking(() -> new PublishTool(gh.toString()).execute(rerun));

        assertFalse(answer.isSuccess(), rerun + " was accepted");
        assertEquals("INVALID_PARAMETER", answer.getError().getCode());
        assertTrue(answer.getError().getMessage().contains("runId"), answer.getError().getMessage());
        assertFalse(Files.exists(log), "gh was called for " + rerun + ": " + ghCalls());
    }

    @Test
    @DisplayName("28hb-221: a number that is not all digits is INVALID_PARAMETER naming number and gh is not called")
    void aNumberThatIsNotANumberIsRefused() throws Exception {
        isRefusedNaming(arguments("issue_close").put("number", "abc"), "number");
    }

    @Test
    @DisplayName("28hb-221: issue_create without a title is INVALID_PARAMETER naming title and gh is not called")
    void aMissingTitleIsRefused() throws Exception {
        isRefusedNaming(arguments("issue_create").put("body", "It breaks"), "title");
    }

    @Test
    @DisplayName("28hb-221: pr_create without a base is INVALID_PARAMETER naming base and gh is not called")
    void aMissingBaseIsRefused() throws Exception {
        isRefusedNaming(arguments("pr_create").put("title", "Fix").put("body", "The fix").put("head", "topic"), "base");
    }

    @Test
    @DisplayName("28hb-221 P5: a missing number says digits only, a missing title says only that the title is needed")
    void theRefusalOfAMissingNumberSaysDigitsOnlyAndTheRefusalOfAMissingTitleDoesNot() throws Exception {
        ToolResponse number = call(arguments("issue_close"));
        ToolResponse title = call(arguments("issue_create").put("body", "It breaks"));

        assertEquals("INVALID_PARAMETER", number.getError().getCode());
        assertTrue(number.getError().getMessage().contains("the number is needed, digits only"), number.getError().getMessage());
        assertEquals("INVALID_PARAMETER", title.getError().getCode());
        assertTrue(title.getError().getMessage().contains("the title is needed"), title.getError().getMessage());
        assertFalse(title.getError().getMessage().contains("digits only"), title.getError().getMessage());
        assertFalse(Files.exists(log), "gh was called by a refused action: " + ghCalls());
    }
}
