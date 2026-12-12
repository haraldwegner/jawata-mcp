package org.jawata.mcp.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.jawata.mcp.agent.Channel;
import org.jawata.mcp.learn.ProjectRecord;
import org.jawata.mcp.learn.ReleaseOrder;
import org.jawata.mcp.models.CallerIdentity;
import org.jawata.mcp.models.ToolResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * 28i C1rep-2 (decision 4 of section 9 of the 28i plan): a release order lives until the release is published in every repository the stage ships. Two
 * scratch repositories with local bare upstreams stand in for the two repositories; publish is false, so nothing reaches a real remote.
 */
class PublishReleaseOrderRepositoriesTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @TempDir
    Path work;

    private Path first;
    private Path second;
    private Path firstUpstream;
    private ProjectRecord record;
    private PublishTool publish;
    private String chat;

    private static String run(Path dir, String... command) throws IOException, InterruptedException {
        List<String> line = new ArrayList<>(List.of("git", "-C", dir.toString()));
        line.addAll(List.of(command));
        Process process = new ProcessBuilder(line).redirectErrorStream(true).start();
        String out = new String(process.getInputStream().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        assertEquals(0, process.waitFor(), String.join(" ", line) + ": " + out);
        return out.strip();
    }

    /** A repository named {@code name} with a bare upstream {@code <name>-upstream.git} and one unpushed commit. */
    private Path aRepositoryWithAnUpstream(String name) throws Exception {
        Path upstream = work.resolve(name + "-upstream.git");
        run(work, "init", "-q", "--bare", upstream.toString());
        Path repo = Files.createDirectories(work.resolve(name));
        run(repo, "init", "-q", "-b", "main");
        run(repo, "config", "user.name", "Person");
        run(repo, "config", "user.email", "person@example.invalid");
        run(repo, "config", "core.autocrlf", "false");
        Files.writeString(repo.resolve("a.txt"), "one\n");
        run(repo, "add", "a.txt");
        run(repo, "commit", "-q", "-m", "start");
        run(repo, "remote", "add", "origin", upstream.toString());
        run(repo, "push", "-q", "-u", "origin", "main");
        Files.writeString(repo.resolve("b.txt"), "two\n");
        run(repo, "add", "b.txt");
        run(repo, "commit", "-q", "-m", "unpushed");
        return repo;
    }

    @BeforeEach
    void twoRepositoriesAndAChat() throws Exception {
        first = aRepositoryWithAnUpstream("first");
        second = aRepositoryWithAnUpstream("second");
        firstUpstream = work.resolve("first-upstream.git");
        chat = "chat-" + System.nanoTime();
        record = ProjectRecord.inMemory();
        String known = chat;
        publish = new PublishTool("gh", root -> known.equals(root) ? record : null);
    }

    /** A sprint with one stage that names the repositories, and the open order of the view for that stage. */
    private void anOrderForAStageNaming(List<String> repositories) {
        ProjectRecord.Sprint sprint = record.addSprint("s1");
        assertTrue(sprint.addStage("st1", "", "title", "origin", "", true, "", repositories), "CONTROL: the stage was not added");
        assertTrue(record.openReleaseOrder(Channel.HOST, "", ReleaseOrder.How.TYPED_WORD, java.time.Instant.now()).applied(), "CONTROL: the order was not opened");
    }

    private ToolResponse releaseIn(Path folder, String tag) throws Exception {
        assertTrue(record.gateWentGreen(folder.toAbsolutePath().normalize().toString(), run(folder, "rev-parse", "HEAD")), "CONTROL: the green gate was not taken by the order");
        return releaseWithTheGatesAsTheyAre(folder, tag);
    }

    /** The release as the order stands: no gate is noted green first, so what an earlier gate noted is what the release is checked against. */
    private ToolResponse releaseWithTheGatesAsTheyAre(Path folder, String tag) throws Exception {
        ObjectNode arguments = JSON.createObjectNode().put("action", "release").put("folder", folder.toString())
            .put("tag", tag).put("notes", "notes").put("publish", false);
        return CallerIdentity.supplied(chat).speaking(() -> publish.execute(arguments));
    }

    private static boolean hasTag(Path upstream, String tag) throws Exception {
        return Arrays.asList(run(upstream, "tag", "-l").split("\n")).contains(tag);
    }

    @Test
    @DisplayName("C1rep-2: a stage naming two repositories: the first publish tags and pushes it and leaves the order OPEN")
    void theFirstPublishOfTwoRepositoriesLeavesTheOrderOpen() throws Exception {
        anOrderForAStageNaming(List.of(first.toAbsolutePath().normalize().toString(), second.toAbsolutePath().normalize().toString()));

        ToolResponse answer = releaseIn(first, "v1.0.1");

        assertTrue(answer.isSuccess(), String.valueOf(answer.getError()));
        assertTrue(hasTag(firstUpstream, "v1.0.1"), "the tag did not reach the first upstream");
        assertEquals(ReleaseOrder.State.OPEN, record.releaseOrder().orElseThrow().state());
    }

    private List<String> bothRepositories() {
        return List.of(first.toAbsolutePath().normalize().toString(), second.toAbsolutePath().normalize().toString());
    }

    @Test
    @DisplayName("C1rep-2: the second publish, in the other repository of the stage, ends the order USED")
    void theSecondPublishEndsTheOrder() throws Exception {
        anOrderForAStageNaming(bothRepositories());
        assertTrue(releaseIn(first, "v1.0.1").isSuccess(), "CONTROL: the first publish was refused");

        ToolResponse answer = releaseIn(second, "v1.0.1");

        assertTrue(answer.isSuccess(), String.valueOf(answer.getError()));
        assertEquals(ReleaseOrder.State.USED, record.releaseOrder().orElseThrow().state());
        assertEquals(bothRepositories(), record.releaseOrder().orElseThrow().published());
    }

    @Test
    @DisplayName("C1rep-2: a publish in a repository the stage does not name is refused NO_RELEASE_WORD, nothing is pushed or tagged, and the order stays OPEN")
    void aRepositoryTheStageDoesNotNameIsRefused() throws Exception {
        Path third = aRepositoryWithAnUpstream("third");
        anOrderForAStageNaming(bothRepositories());

        ToolResponse answer = releaseIn(third, "v1.0.1");

        assertFalse(answer.isSuccess(), "a repository the stage does not name was accepted");
        assertEquals("NO_RELEASE_WORD", answer.getError().getCode());
        assertFalse(hasTag(work.resolve("third-upstream.git"), "v1.0.1"), "the tag reached the upstream");
        assertEquals(ReleaseOrder.State.OPEN, record.releaseOrder().orElseThrow().state());
    }

    @Test
    @DisplayName("C1rep-2: a second publish in a repository already published is refused NO_RELEASE_WORD and the order stays OPEN")
    void aRepositoryAlreadyPublishedIsRefused() throws Exception {
        anOrderForAStageNaming(bothRepositories());
        assertTrue(releaseIn(first, "v1.0.1").isSuccess(), "CONTROL: the first publish was refused");

        ToolResponse again = releaseIn(first, "v1.0.2");

        assertFalse(again.isSuccess(), "the same repository was published twice");
        assertEquals("NO_RELEASE_WORD", again.getError().getCode());
        assertFalse(hasTag(firstUpstream, "v1.0.2"), "the second tag reached the upstream");
        assertEquals(ReleaseOrder.State.OPEN, record.releaseOrder().orElseThrow().state());
    }

    @Test
    @DisplayName("C1rep-2: matching rule: an entry equals the folder's absolute normalized path, so a folder given with a dot-dot segment is the repository it leads to")
    void aFolderIsMatchedByItsAbsoluteNormalizedPath() throws Exception {
        anOrderForAStageNaming(bothRepositories());

        ToolResponse answer = releaseIn(first.resolve("..").resolve("second"), "v1.0.1");

        assertTrue(answer.isSuccess(), String.valueOf(answer.getError()));
        assertEquals(List.of(bothRepositories().get(1)), record.releaseOrder().orElseThrow().published());
        assertEquals(ReleaseOrder.State.OPEN, record.releaseOrder().orElseThrow().state());
    }

    @Test
    @DisplayName("28i E2 (N3): a stage naming two repositories: the gate ends green in the first and then in the second, and a release of the first is accepted, then a release of the second")
    void bothGatesGreenThenEitherRepositoryIsReleased() throws Exception {
        anOrderForAStageNaming(bothRepositories());
        Files.writeString(second.resolve("c.txt"), "three\n");
        run(second, "add", "c.txt");
        run(second, "commit", "-q", "-m", "only in the second");
        assertFalse(run(first, "rev-parse", "HEAD").equals(run(second, "rev-parse", "HEAD")), "CONTROL: the two repositories share one HEAD, so no gate could be mixed up");
        assertTrue(record.gateWentGreen(bothRepositories().get(0), run(first, "rev-parse", "HEAD")), "CONTROL: the first gate was not taken by the order");
        assertTrue(record.gateWentGreen(bothRepositories().get(1), run(second, "rev-parse", "HEAD")), "CONTROL: the second gate was not taken by the order");

        ToolResponse inFirst = releaseWithTheGatesAsTheyAre(first, "v1.0.1");
        assertTrue(inFirst.isSuccess(), "the release of the first repository was refused after both gates ended green: " + inFirst.getError());
        ToolResponse inSecond = releaseWithTheGatesAsTheyAre(second, "v1.0.1");

        assertTrue(inSecond.isSuccess(), "the release of the second repository was refused: " + inSecond.getError());
        assertEquals(ReleaseOrder.State.USED, record.releaseOrder().orElseThrow().state());
    }

    @Test
    @DisplayName("28i E2 (N3): the gate ended green in the first repository only: a release of the second is refused NO_GATE_RUN and nothing reaches its upstream")
    void aRepositoryWhoseGateDidNotEndGreenIsRefused() throws Exception {
        anOrderForAStageNaming(bothRepositories());
        Files.writeString(second.resolve("c.txt"), "three\n");
        run(second, "add", "c.txt");
        run(second, "commit", "-q", "-m", "only in the second");
        assertFalse(run(first, "rev-parse", "HEAD").equals(run(second, "rev-parse", "HEAD")), "CONTROL: the two repositories share one HEAD, so no gate could be mixed up");
        assertTrue(record.gateWentGreen(bothRepositories().get(0), run(first, "rev-parse", "HEAD")), "CONTROL: the first gate was not taken by the order");

        ToolResponse inSecond = releaseWithTheGatesAsTheyAre(second, "v1.0.1");

        assertFalse(inSecond.isSuccess(), "the second repository was released with no green gate of its own");
        assertEquals("NO_GATE_RUN", inSecond.getError().getCode());
        assertFalse(hasTag(work.resolve("second-upstream.git"), "v1.0.1"), "the tag reached the second upstream");
    }

    @Test
    @DisplayName("C1rep-2: a stage naming exactly one repository ends the order after the one publish, as before")
    void aStageNamingOneRepositoryEndsTheOrderAtOnce() throws Exception {
        anOrderForAStageNaming(List.of(first.toAbsolutePath().normalize().toString()));

        assertTrue(releaseIn(first, "v1.0.1").isSuccess(), "the publish was refused");

        assertEquals(ReleaseOrder.State.USED, record.releaseOrder().orElseThrow().state());
    }

    @Test
    @DisplayName("C1rep-2: a stage naming no repository ends the order after the one publish, in any folder, as before")
    void aStageNamingNoRepositoryEndsTheOrderAtOnce() throws Exception {
        anOrderForAStageNaming(List.of());

        assertTrue(releaseIn(second, "v1.0.1").isSuccess(), "the publish was refused");

        assertEquals(ReleaseOrder.State.USED, record.releaseOrder().orElseThrow().state());
    }

    @Test
    @DisplayName("C1rep-2: the record reloaded from its file: the stage still names both repositories and one is shown published")
    void aReloadedRecordKeepsTheRepositoriesAndThePublishedOne() throws Exception {
        Path file = work.resolve("project.json");
        ProjectRecord kept = ProjectRecord.keptInFile(file, work.resolve("no-old-ledger.json"));
        assertTrue(kept.addSprint("s1").addStage("st1", "", "title", "origin", "", true, "", bothRepositories()), "CONTROL: the stage was not added");
        assertTrue(kept.openReleaseOrder(Channel.HOST, "", ReleaseOrder.How.TYPED_WORD, java.time.Instant.now()).applied(), "CONTROL: the order was not opened");
        assertTrue(kept.repositoryPublished(bothRepositories().get(0)), "CONTROL: the repository was not noted as published");

        ProjectRecord reloaded = ProjectRecord.keptInFile(file, work.resolve("no-old-ledger.json"));

        assertEquals(bothRepositories(), reloaded.sprint("s1").orElseThrow().stage("st1").orElseThrow().repositories());
        assertEquals(List.of(bothRepositories().get(0)), reloaded.releaseOrder().orElseThrow().published());
        assertEquals(ReleaseOrder.State.OPEN, reloaded.releaseOrder().orElseThrow().state());
    }
}
