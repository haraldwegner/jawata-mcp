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

import org.jawata.mcp.agent.Channel;
import org.jawata.mcp.learn.ProjectRecord;
import org.jawata.mcp.models.CallerIdentity;
import org.jawata.mcp.models.ToolResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * 28i R1.1 Stage 1, step E3: a release tags locally first, pushes the branch through GitRemote's one push path, then pushes the tag alone, so a
 * release that cannot go out leaves the clone and the upstream as they were. The repository is a temporary clone of a local bare upstream; gh is
 * a stand-in script that logs its arguments and records the tags the upstream holds when it runs.
 */
class ReleaseCandidateTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @TempDir
    Path work;

    private Path repo;
    private Path upstream;
    private Path ghLog;
    private Path ghSeen;
    private Path canned;
    private Path gh;
    private ProjectRecord record;
    private PublishTool publish;
    private String chat;

    private static String git(Path dir, String... command) throws IOException, InterruptedException {
        List<String> line = new ArrayList<>(List.of("git", "-C", dir.toString()));
        line.addAll(List.of(command));
        Process process = new ProcessBuilder(line).redirectErrorStream(true).start();
        String out = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertEquals(0, process.waitFor(), String.join(" ", line) + ": " + out);
        return out.strip();
    }

    @BeforeEach
    void aCloneWithAnUnpushedCommitAndAStandInGh() throws Exception {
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
        Files.writeString(repo.resolve("b.txt"), "two\n");
        git(repo, "add", "b.txt");
        git(repo, "commit", "-q", "-m", "unpushed");
        ghLog = work.resolve("gh.log");
        ghSeen = work.resolve("gh.seen");
        canned = work.resolve("gh.canned");
        Files.writeString(canned, "");
        gh = GhStandIn.write(work, "gh-stand-in",
            "echo \"$*\" >> '" + GhStandIn.inScript(ghLog) + "'\n"
                + "git -C '" + GhStandIn.inScript(upstream) + "' tag -l >> '" + GhStandIn.inScript(ghSeen) + "'\n"
                + "cat '" + GhStandIn.inScript(canned) + "'\n");
        chat = "chat-" + System.nanoTime();
        record = ProjectRecord.inMemory();
        publish = toolWith(gh.toString());
    }

    private PublishTool toolWith(String ghProgram) {
        String known = chat;
        return new PublishTool(ghProgram, root -> known.equals(root) ? record : null);
    }

    /** A sprint with one stage that names the given repositories, and the open order of the view for that stage. */
    private void anOrderForAStageNaming(List<String> repositories) {
        ProjectRecord.Sprint sprint = record.addSprint("s1");
        assertTrue(sprint.addStage("st1", "", "title", "origin", "", true, "", repositories), "CONTROL: the stage was not added");
        assertTrue(record.openReleaseOrder(Channel.HOST, "", org.jawata.mcp.learn.ReleaseOrder.How.TYPED_WORD, java.time.Instant.now()).applied(), "CONTROL: the order was not opened");
    }

    /** The release asked through the tool as the chat asks it, after the green gate the order needs is noted for this repository. */
    private ToolResponse releaseWith(PublishTool tool, Path folder, String tag, boolean publishToGitHub) throws Exception {
        assertTrue(record.gateWentGreen(folder.toAbsolutePath().normalize().toString(), git(folder, "rev-parse", "HEAD")),
            "CONTROL: the green gate was not taken by the order");
        ObjectNode arguments = JSON.createObjectNode().put("action", "release").put("folder", folder.toString())
            .put("tag", tag).put("notes", "notes").put("publish", publishToGitHub);
        return CallerIdentity.supplied(chat).speaking(() -> tool.execute(arguments));
    }

    private List<String> ghCalls() throws IOException {
        return Files.exists(ghLog) ? Files.readAllLines(ghLog) : List.of();
    }

    @Test
    @DisplayName("28i E3: a release whose tag already exists locally leaves the upstream's branch as it was and pushes no tag")
    void aTagThatAlreadyExistsLeavesTheBranchAndNoTagUpstream() throws Exception {
        anOrderForAStageNaming(List.of());
        git(repo, "tag", "v1.0.2");
        String before = git(upstream, "rev-parse", "main");

        ToolResponse answer = releaseWith(publish, repo, "v1.0.2", false);

        assertFalse(answer.isSuccess(), "a release over an existing local tag was accepted");
        assertEquals(before, git(upstream, "rev-parse", "main"), "the branch reached the upstream although the tag could not be made");
        assertEquals("", git(upstream, "tag", "-l"), "a tag reached the upstream");
    }

    @Test
    @DisplayName("28i E3: a release whose branch push the remote refuses, because the upstream moved on, leaves no local tag and no tag upstream")
    void aRefusedBranchPushLeavesNoLocalTag() throws Exception {
        anOrderForAStageNaming(List.of());
        Path other = work.resolve("other");
        git(work, "clone", "-q", "-b", "main", upstream.toString(), other.toString());
        git(other, "config", "user.name", "Person");
        git(other, "config", "user.email", "person@example.invalid");
        Files.writeString(other.resolve("c.txt"), "elsewhere\n");
        git(other, "add", "c.txt");
        git(other, "commit", "-q", "-m", "elsewhere");
        git(other, "push", "-q", "origin", "main");

        ToolResponse answer = releaseWith(publish, repo, "v1.0.3", false);

        assertFalse(answer.isSuccess(), "the release went on past a refused push");
        assertEquals("", git(repo, "tag", "-l"), "a local tag was left by the refused push");
        assertEquals("", git(upstream, "tag", "-l"), "a tag reached the upstream");
    }

    @Test
    @DisplayName("28i E3: a release whose configured author names an AI agent is refused AGENT_ATTRIBUTION, leaves no local tag and moves nothing on the remote")
    void anAgentAuthorRefusesTheReleaseBeforeAnythingMoves() throws Exception {
        anOrderForAStageNaming(List.of());
        git(repo, "config", "user.name", "Claude");
        String before = git(upstream, "rev-parse", "main");

        ToolResponse answer = releaseWith(publish, repo, "v1.0.4", false);

        assertFalse(answer.isSuccess(), "a release with an agent as the configured author was accepted");
        assertEquals("AGENT_ATTRIBUTION", answer.getError().getCode());
        assertEquals("", git(repo, "tag", "-l"), "a local tag was left by the refused release");
        assertEquals(before, git(upstream, "rev-parse", "main"), "the branch reached the upstream");
        assertEquals("", git(upstream, "tag", "-l"), "a tag reached the upstream");
    }

    @Test
    @DisplayName("28i E3: a plain release pushes the branch, makes the tag, pushes the tag and publishes through gh once, with the tag upstream when gh runs")
    void aPlainReleasePublishesInOrder() throws Exception {
        anOrderForAStageNaming(List.of());

        ToolResponse answer = releaseWith(publish, repo, "v1.0.5", true);

        assertTrue(answer.isSuccess(), String.valueOf(answer.getError()));
        assertEquals(git(repo, "rev-parse", "HEAD"), git(upstream, "rev-parse", "main"), "the branch commit did not reach the upstream");
        assertEquals("v1.0.5", git(upstream, "tag", "-l"), "the tag did not reach the upstream");
        assertEquals(1, ghCalls().size(), "gh was not called exactly once");
        assertTrue(Files.readString(ghSeen).contains("v1.0.5"), "the tag was not upstream when gh ran");
    }

    @Test
    @DisplayName("28i E3: pushTag pushes only the named tag to the upstream's remote, not the other local tags")
    void pushTagPushesOnlyTheNamedTag() throws Exception {
        git(repo, "tag", "v0.9");
        git(repo, "tag", "v1.0");

        new GitRemote(gh.toString()).pushTag(repo, "v1.0");

        assertEquals("v1.0", git(upstream, "tag", "-l"), "pushTag did not push exactly the named tag");
    }

    @Test
    @DisplayName("28i E3: a gh failure after the tag reached the upstream still marks the repository published in the order")
    void aFailingGhStillMarksTheRepositoryPublished() throws Exception {
        Path failing = GhStandIn.write(work, "gh-failing", "exit 1\n");
        String here = repo.toAbsolutePath().normalize().toString();
        anOrderForAStageNaming(List.of(here, work.resolve("elsewhere").toAbsolutePath().normalize().toString()));

        ToolResponse answer = releaseWith(toolWith(failing.toString()), repo, "v1.0.6", true);

        assertFalse(answer.isSuccess(), "a release whose gh failed was reported as published");
        assertEquals("v1.0.6", git(upstream, "tag", "-l"), "the tag did not reach the upstream before gh ran");
        assertEquals(List.of(here), record.releaseOrder().orElseThrow().published(), "the repository was not marked published after its tag was out");
    }

    @Test
    @DisplayName("28i E4: a release whose tag already exists in this clone is refused TAG_EXISTS, naming the tag and the fix, and moves nothing")
    void aTagThatExistsInThisCloneIsRefusedBeforeAnythingMoves() throws Exception {
        anOrderForAStageNaming(List.of());
        git(repo, "tag", "v1.0.8");
        String before = git(upstream, "rev-parse", "main");

        ToolResponse answer = releaseWith(publish, repo, "v1.0.8", false);

        assertFalse(answer.isSuccess(), "a release over an existing local tag was accepted");
        assertEquals("TAG_EXISTS", answer.getError().getCode());
        assertEquals("tag v1.0.8 exists in this clone; it was not pushed. If no release of it was published, delete it with `git tag -d v1.0.8` and release again",
            answer.getError().getMessage());
        assertEquals(before, git(upstream, "rev-parse", "main"), "the branch reached the upstream although the tag exists");
        assertEquals("", git(upstream, "tag", "-l"), "a tag reached the upstream");
        assertEquals("v1.0.8", git(repo, "tag", "-l"), "the existing local tag was removed");
        assertEquals(List.of(), record.releaseOrder().orElseThrow().published(), "a refused release marked the repository published");
    }

    @Test
    @DisplayName("28i E4: a local tag whose name only starts with the release's tag does not refuse the release")
    void aLocalTagOfAnotherNameDoesNotRefuseTheRelease() throws Exception {
        anOrderForAStageNaming(List.of());
        git(repo, "tag", "v1.0");

        ToolResponse answer = releaseWith(publish, repo, "v1", false);

        assertTrue(answer.isSuccess(), String.valueOf(answer.getError()));
        assertEquals("v1", git(upstream, "tag", "-l"), "the tag did not reach the upstream");
    }

    @Test
    @DisplayName("28i E4: with no release order a release is refused NO_RELEASE_WORD even when its tag already exists, the order refusal comes first")
    void theOrderRefusalComesBeforeTheTagCheck() throws Exception {
        git(repo, "tag", "v1.0.9");
        ObjectNode arguments = JSON.createObjectNode().put("action", "release").put("folder", repo.toString())
            .put("tag", "v1.0.9").put("notes", "notes").put("publish", false);

        ToolResponse answer = CallerIdentity.supplied(chat).speaking(() -> publish.execute(arguments));

        assertFalse(answer.isSuccess(), "a release with no release order was accepted");
        assertEquals("NO_RELEASE_WORD", answer.getError().getCode());
    }

    @Test
    @DisplayName("28i E4: a release whose tag exists and whose unpushed commits name an AI agent is refused TAG_EXISTS, the tag check comes before the attribution check")
    void theTagCheckComesBeforeTheAttributionCheck() throws Exception {
        anOrderForAStageNaming(List.of());
        git(repo, "commit", "-q", "--allow-empty", "-m", "unpushed agent", "-m", "Co-authored-by: Claude <noreply@anthropic.com>");
        git(repo, "tag", "v1.0.10");
        String before = git(upstream, "rev-parse", "main");

        ToolResponse answer = releaseWith(publish, repo, "v1.0.10", false);

        assertFalse(answer.isSuccess(), "a release with an agent author and an existing tag was accepted");
        assertEquals("TAG_EXISTS", answer.getError().getCode());
        assertEquals(before, git(upstream, "rev-parse", "main"), "the branch reached the upstream");
        assertEquals("", git(upstream, "tag", "-l"), "a tag reached the upstream");
    }

    @Test
    @DisplayName("28i E3: a tag step that fails leaves the bare upstream's branch as it was, with no tag upstream and no local tag")
    void aFailingTagStepLeavesTheBareUpstreamUnchanged() throws Exception {
        anOrderForAStageNaming(List.of());
        Path failing = GhStandIn.write(work, "gpg-failing", "exit 1\n");
        git(repo, "config", "tag.gpgSign", "true");
        git(repo, "config", "gpg.program", failing.toString());
        String before = git(upstream, "rev-parse", "main");

        ToolResponse answer;
        try {
            answer = releaseWith(publish, repo, "v1.0.11", false);
        } catch (IOException failedTag) {
            answer = null;
        }

        assertTrue(answer == null || !answer.isSuccess(), "a release whose tag step failed was reported as published");
        assertEquals(before, git(upstream, "rev-parse", "main"), "the branch reached the upstream although the tag step failed");
        assertEquals("", git(upstream, "tag", "-l"), "a tag reached the upstream");
        assertEquals("", git(repo, "tag", "-l"), "a local tag was left by the failed tag step");
    }

    @Test
    @DisplayName("28i E6: a release of a repository whose build/engine.pin names an engine release without its linux-x64 download is refused ENGINE_DOWNLOAD and moves nothing")
    void aPinnedEngineWithoutItsDownloadRefusesTheRelease() throws Exception {
        anOrderForAStageNaming(List.of());
        Files.createDirectories(repo.resolve("build"));
        Files.writeString(repo.resolve("build/engine.pin"), "4.6.38\n");
        Files.writeString(canned, "{\"tag_name\":\"v4.6.38\",\"assets\":[{\"name\":\"jawata-4.6.38.zip\"}]}");
        String before = git(upstream, "rev-parse", "main");

        ToolResponse answer = releaseWith(publish, repo, "v1.0.12", false);

        assertFalse(answer.isSuccess(), "a release over an engine release without its download was accepted");
        assertEquals("ENGINE_DOWNLOAD", answer.getError().getCode());
        assertEquals("the engine release v4.6.38 carries no linux-x64 download: wait until the engine's Release run attached it (`git ci_runs` on the engine's release commit), then release again",
            answer.getError().getMessage());
        assertEquals(before, git(upstream, "rev-parse", "main"), "the branch reached the upstream although the engine download is missing");
        assertEquals("", git(upstream, "tag", "-l"), "a tag reached the upstream");
    }

    @Test
    @DisplayName("28i E6: a pinned engine release that carries its linux-x64 download is not refused for it, and the release asks gh for the pinned tag")
    void aPinnedEngineWithItsDownloadIsNotRefusedForIt() throws Exception {
        anOrderForAStageNaming(List.of());
        Files.createDirectories(repo.resolve("build"));
        Files.writeString(repo.resolve("build/engine.pin"), "4.6.38\n");
        Files.writeString(canned, "{\"tag_name\":\"v4.6.38\",\"assets\":[{\"name\":\"jawata-v4.6.38-linux-x64.tar.gz\"}]}");

        ToolResponse answer = releaseWith(publish, repo, "v1.0.13", false);

        assertTrue(answer.isSuccess(), String.valueOf(answer.getError()));
        assertTrue(ghCalls().contains("api repos/haraldwegner/jawata-mcp/releases/tags/v4.6.38"), "the pinned engine release was not asked: " + ghCalls());
    }

    @Test
    @DisplayName("28i E6: a repository with no build/engine.pin is not checked, and gh is not asked for an engine release")
    void aRepositoryWithoutAnEnginePinIsNotChecked() throws Exception {
        anOrderForAStageNaming(List.of());

        ToolResponse answer = releaseWith(publish, repo, "v1.0.14", false);

        assertTrue(answer.isSuccess(), String.valueOf(answer.getError()));
        assertFalse(ghCalls().stream().anyMatch(line -> line.startsWith("api ")), "gh was asked an api call although no build/engine.pin exists: " + ghCalls());
    }

    @Test
    @DisplayName("28i E6: a build/engine.pin with spaces and a newline is read as the bare version, so the pinned release is asked by its tag")
    void aPinFileWithSpacesAndANewlineIsReadAsTheBareVersion() throws Exception {
        anOrderForAStageNaming(List.of());
        Files.createDirectories(repo.resolve("build"));
        Files.writeString(repo.resolve("build/engine.pin"), "  4.6.38 \n\n");
        Files.writeString(canned, "{\"tag_name\":\"v4.6.38\",\"assets\":[{\"name\":\"jawata-v4.6.38-linux-x64.tar.gz\"}]}");

        ToolResponse answer = releaseWith(publish, repo, "v1.0.15", false);

        assertTrue(answer.isSuccess(), String.valueOf(answer.getError()));
        assertTrue(ghCalls().contains("api repos/haraldwegner/jawata-mcp/releases/tags/v4.6.38"), "the pin was not read as the bare version: " + ghCalls());
    }

    @Test
    @DisplayName("28i E6: a pinned engine release that gh cannot find is refused ENGINE_LOOKUP_FAILED and moves nothing")
    void aPinnedEngineReleaseGhCannotFindIsRefused() throws Exception {
        anOrderForAStageNaming(List.of());
        Files.createDirectories(repo.resolve("build"));
        Files.writeString(repo.resolve("build/engine.pin"), "4.6.38\n");
        Path failing = GhStandIn.write(work, "gh-no-engine-release", "exit 1\n");

        ToolResponse answer = releaseWith(toolWith(failing.toString()), repo, "v1.0.16", false);

        assertFalse(answer.isSuccess(), "a release whose pinned engine release gh cannot find was accepted");
        assertEquals("ENGINE_LOOKUP_FAILED", answer.getError().getCode());
        assertEquals("", git(upstream, "tag", "-l"), "a tag reached the upstream");
    }

    @Test
    @DisplayName("28i E6: a build/engine.pin holding no version is refused ENGINE_DOWNLOAD, saying the pin holds no engine version")
    void aPinFileWithNoVersionIsRefused() throws Exception {
        anOrderForAStageNaming(List.of());
        Files.createDirectories(repo.resolve("build"));
        Files.writeString(repo.resolve("build/engine.pin"), "  \n");

        ToolResponse answer = releaseWith(publish, repo, "v1.0.19", false);

        assertFalse(answer.isSuccess(), "a release with an empty engine pin was accepted");
        assertEquals("ENGINE_DOWNLOAD", answer.getError().getCode());
        assertEquals("build/engine.pin holds no engine version", answer.getError().getMessage());
    }

    @Test
    @DisplayName("28i E6: with an existing tag and a missing engine download the refusal is TAG_EXISTS, the tag check comes before the engine check")
    void theTagRefusalComesBeforeTheEngineDownloadRefusal() throws Exception {
        anOrderForAStageNaming(List.of());
        Files.createDirectories(repo.resolve("build"));
        Files.writeString(repo.resolve("build/engine.pin"), "4.6.38\n");
        Files.writeString(canned, "{\"tag_name\":\"v4.6.38\",\"assets\":[]}");
        git(repo, "tag", "v1.0.17");

        ToolResponse answer = releaseWith(publish, repo, "v1.0.17", false);

        assertFalse(answer.isSuccess(), "a release over an existing tag was accepted");
        assertEquals("TAG_EXISTS", answer.getError().getCode());
    }

    @Test
    @DisplayName("28i E6: with an unpushed agent co-author commit and a missing engine download the refusal is ENGINE_DOWNLOAD, the engine check comes before the attribution check")
    void theEngineDownloadRefusalComesBeforeTheAgentAttribution() throws Exception {
        anOrderForAStageNaming(List.of());
        Files.createDirectories(repo.resolve("build"));
        Files.writeString(repo.resolve("build/engine.pin"), "4.6.38\n");
        Files.writeString(canned, "{\"tag_name\":\"v4.6.38\",\"assets\":[]}");
        git(repo, "commit", "-q", "--allow-empty", "-m", "unpushed agent", "-m", "Co-authored-by: Claude <noreply@anthropic.com>");

        ToolResponse answer = releaseWith(publish, repo, "v1.0.18", false);

        assertFalse(answer.isSuccess(), "a release with an agent co-author and a missing engine download was accepted");
        assertEquals("ENGINE_DOWNLOAD", answer.getError().getCode());
    }

    @Test
    @DisplayName("28i E6: GitRemote's release asks gh for the tag it is given, and for the latest release only when the tag is latest")
    void gitRemoteReleaseAsksTheTagItIsGiven() throws Exception {
        Files.writeString(canned, "{\"tag_name\":\"v4.6.38\",\"assets\":[]}");
        GitRemote remote = new GitRemote(gh.toString());

        remote.release(repo, "haraldwegner/jawata-mcp", "v4.6.38");
        remote.release(repo, "haraldwegner/jawata-mcp", "latest");

        assertEquals(List.of("api repos/haraldwegner/jawata-mcp/releases/tags/v4.6.38", "api repos/haraldwegner/jawata-mcp/releases/latest"), ghCalls(),
            "release did not ask gh for the tag it was given");
    }

    @Test
    @DisplayName("28i E7b: a release whose unpushed commit adds a credit line to a prose file is refused AGENT_ATTRIBUTION, leaves no local tag and moves nothing")
    void aCreditLineInAProseFileRefusesTheReleaseBeforeAnythingMoves() throws Exception {
        anOrderForAStageNaming(List.of());
        Files.writeString(repo.resolve("README.md"), "# Repo\n\nGenerated with [Claude Code](https://claude.com/claude-code)\n");
        git(repo, "add", "README.md");
        git(repo, "commit", "-q", "-m", "docs");
        String before = git(upstream, "rev-parse", "main");

        ToolResponse answer = releaseWith(publish, repo, "v1.0.20", false);

        assertFalse(answer.isSuccess(), "a release whose prose file names an AI agent was accepted");
        assertEquals("AGENT_ATTRIBUTION", answer.getError().getCode());
        assertTrue(answer.getError().getMessage().contains("credit lines naming an AI agent in files this release adds: "), answer.getError().getMessage());
        assertTrue(answer.getError().getMessage().contains("; nothing was pushed; the release order stays open and the release goes on once they are scrubbed"), answer.getError().getMessage());
        assertFalse(answer.getError().getMessage().contains("order the release again"), answer.getError().getMessage());
        assertEquals("", git(repo, "tag", "-l"), "a local tag was left by the refused release");
        assertEquals(before, git(upstream, "rev-parse", "main"), "the branch reached the upstream");
    }

    @Test
    @DisplayName("28i E7b: a release whose notes hold a credit line is refused AGENT_ATTRIBUTION, leaves no local tag and moves nothing")
    void aCreditLineInTheNotesRefusesTheReleaseBeforeAnythingMoves() throws Exception {
        anOrderForAStageNaming(List.of());
        String before = git(upstream, "rev-parse", "main");
        assertTrue(record.gateWentGreen(repo.toAbsolutePath().normalize().toString(), git(repo, "rev-parse", "HEAD")),
            "CONTROL: the green gate was not taken by the order");
        ObjectNode arguments = JSON.createObjectNode().put("action", "release").put("folder", repo.toString())
            .put("tag", "v1.0.21").put("notes", "Notes\n\nGenerated with Claude Code\n").put("publish", false);

        ToolResponse answer = CallerIdentity.supplied(chat).speaking(() -> publish.execute(arguments));

        assertFalse(answer.isSuccess(), "a release whose notes name an AI agent was accepted");
        assertEquals("AGENT_ATTRIBUTION", answer.getError().getCode());
        assertTrue(answer.getError().getMessage().contains("a credit line naming an AI agent in the release notes: "), answer.getError().getMessage());
        assertTrue(answer.getError().getMessage().contains("; nothing was pushed; the release order stays open and the release goes on once it is scrubbed"), answer.getError().getMessage());
        assertFalse(answer.getError().getMessage().contains("order the release again"), answer.getError().getMessage());
        assertEquals("", git(repo, "tag", "-l"), "a local tag was left by the refused release");
        assertEquals(before, git(upstream, "rev-parse", "main"), "the branch reached the upstream");
    }

    @Test
    @DisplayName("28i E7b: a plain mention of Claude Code in the notes and in an added docs line does not refuse the release for credit")
    void aPlainMentionOfAnAgentIsNotRefusedForCredit() throws Exception {
        anOrderForAStageNaming(List.of());
        Files.writeString(repo.resolve("README.md"), "# Repo\n\nworks with Claude Code and Cursor\n");
        git(repo, "add", "README.md");
        git(repo, "commit", "-q", "-m", "docs");
        assertTrue(record.gateWentGreen(repo.toAbsolutePath().normalize().toString(), git(repo, "rev-parse", "HEAD")),
            "CONTROL: the green gate was not taken by the order");
        ObjectNode arguments = JSON.createObjectNode().put("action", "release").put("folder", repo.toString())
            .put("tag", "v1.0.22").put("notes", "works with Claude Code and Cursor").put("publish", false);

        ToolResponse answer = CallerIdentity.supplied(chat).speaking(() -> publish.execute(arguments));

        assertTrue(answer.isSuccess(), String.valueOf(answer.getError()));
    }

    @Test
    @DisplayName("28i E7b: an unpushed agent co-author commit with a credit line in a prose file answers the commit's text, the commit check comes first")
    void theCommitCheckComesBeforeTheProseCreditCheck() throws Exception {
        anOrderForAStageNaming(List.of());
        git(repo, "commit", "-q", "--allow-empty", "-m", "unpushed agent", "-m", "Co-authored-by: Claude <noreply@anthropic.com>");
        Files.writeString(repo.resolve("README.md"), "# Repo\n\nGenerated with [Claude Code](https://claude.com/claude-code)\n");
        git(repo, "add", "README.md");
        git(repo, "commit", "-q", "-m", "docs");

        ToolResponse answer = releaseWith(publish, repo, "v1.0.23", false);

        assertFalse(answer.isSuccess(), "a release with an agent co-author was accepted");
        assertEquals("AGENT_ATTRIBUTION", answer.getError().getCode());
        assertTrue(answer.getError().getMessage().contains("unpushed commits name an AI agent as author, committer or co-author"), answer.getError().getMessage());
    }

    @Test
    @DisplayName("R-A6: the release refusal for an unpushed commit whose committer is an agent names the committer: author, committer or co-author")
    void theReleaseRefusalForAnAgentNamedCommitterNamesTheCommitter() throws Exception {
        anOrderForAStageNaming(List.of());
        git(repo, "-c", "user.name=Claude", "-c", "user.email=noreply@anthropic.com", "commit", "-q", "--allow-empty", "--author=Dev <dev@example.org>", "-m", "agent committed");

        ToolResponse answer = releaseWith(publish, repo, "v1.0.25", false);

        assertFalse(answer.isSuccess(), "a release with an agent committer was accepted");
        assertEquals("AGENT_ATTRIBUTION", answer.getError().getCode());
        assertTrue(answer.getError().getMessage().contains("unpushed commits name an AI agent as author, committer or co-author"), answer.getError().getMessage());
    }

    @Test
    @DisplayName("28i E7b: a credit line in a prose file together with one in the notes answers the prose file's text, the prose check comes before the notes check")
    void theProseCheckComesBeforeTheNotesCheck() throws Exception {
        anOrderForAStageNaming(List.of());
        Files.writeString(repo.resolve("README.md"), "# Repo\n\nGenerated with [Claude Code](https://claude.com/claude-code)\n");
        git(repo, "add", "README.md");
        git(repo, "commit", "-q", "-m", "docs");
        assertTrue(record.gateWentGreen(repo.toAbsolutePath().normalize().toString(), git(repo, "rev-parse", "HEAD")),
            "CONTROL: the green gate was not taken by the order");
        ObjectNode arguments = JSON.createObjectNode().put("action", "release").put("folder", repo.toString())
            .put("tag", "v1.0.24").put("notes", "Notes\n\nGenerated with Claude Code\n").put("publish", false);

        ToolResponse answer = CallerIdentity.supplied(chat).speaking(() -> publish.execute(arguments));

        assertFalse(answer.isSuccess(), "a release with credit lines in the file and the notes was accepted");
        assertEquals("AGENT_ATTRIBUTION", answer.getError().getCode());
        assertTrue(answer.getError().getMessage().contains("credit lines naming an AI agent in files this release adds: "), answer.getError().getMessage());
    }

    @Test
    @DisplayName("28hb-319 RT.1: a pinned engine release whose asset is named as the release workflow names it, jawata-vX-linux-x64.tar.gz, is not refused ENGINE_DOWNLOAD, and gh is asked for the pinned tag")
    void aPinnedEngineWithItsRealAssetNameIsNotRefusedForIt() throws Exception {
        anOrderForAStageNaming(List.of());
        Files.createDirectories(repo.resolve("build"));
        Files.writeString(repo.resolve("build/engine.pin"), "4.6.45\n");
        Files.writeString(canned, "{\"tag_name\":\"v4.6.45\",\"assets\":[{\"name\":\"jawata-v4.6.45-linux-x64.tar.gz\"}]}");

        ToolResponse answer = releaseWith(publish, repo, "v1.0.26", false);

        assertFalse(!answer.isSuccess() && "ENGINE_DOWNLOAD".equals(answer.getError().getCode()),
            "the real linux-x64 asset name was refused ENGINE_DOWNLOAD: " + (answer.getError() == null ? "" : answer.getError().getMessage()));
        assertTrue(ghCalls().contains("api repos/haraldwegner/jawata-mcp/releases/tags/v4.6.45"), "the pinned engine release was not asked: " + ghCalls());
    }

    @Test
    @DisplayName("28hb-319 RT.1: a pinned engine release that gh cannot look up is refused ENGINE_LOOKUP_FAILED, not as a missing download, and moves nothing")
    void aPinnedEngineGhCannotLookUpIsRefusedAsALookupFailure() throws Exception {
        anOrderForAStageNaming(List.of());
        Files.createDirectories(repo.resolve("build"));
        Files.writeString(repo.resolve("build/engine.pin"), "4.6.45\n");
        Path failing = GhStandIn.write(work, "gh-lookup-fails", "exit 1\n");
        String before = git(upstream, "rev-parse", "main");

        ToolResponse answer = releaseWith(toolWith(failing.toString()), repo, "v1.0.27", false);

        assertFalse(answer.isSuccess(), "a release whose pinned engine release gh cannot look up was accepted");
        assertEquals("ENGINE_LOOKUP_FAILED", answer.getError().getCode());
        assertFalse(answer.getError().getMessage().contains("carries no linux-x64 download"),
            "a failed lookup was reported as a missing download: " + answer.getError().getMessage());
        assertEquals(before, git(upstream, "rev-parse", "main"), "the branch reached the upstream although the lookup failed");
        assertEquals("", git(upstream, "tag", "-l"), "a tag reached the upstream");
    }

    @Test
    @DisplayName("28hb-319 RT.1: a pinned engine release whose only download is the arm64 asset is refused ENGINE_DOWNLOAD, the x64 download being the one the engine needs")
    void aPinnedEngineWithOnlyTheArm64DownloadIsRefusedForIt() throws Exception {
        anOrderForAStageNaming(List.of());
        Files.createDirectories(repo.resolve("build"));
        Files.writeString(repo.resolve("build/engine.pin"), "4.6.45\n");
        Files.writeString(canned, "{\"tag_name\":\"v4.6.45\",\"assets\":[{\"name\":\"jawata-v4.6.45-linux-arm64.tar.gz\"}]}");

        ToolResponse answer = releaseWith(publish, repo, "v1.0.28", false);

        assertFalse(answer.isSuccess(), "a release whose engine release carries only the arm64 download was accepted");
        assertEquals("ENGINE_DOWNLOAD", answer.getError().getCode());
    }
}
