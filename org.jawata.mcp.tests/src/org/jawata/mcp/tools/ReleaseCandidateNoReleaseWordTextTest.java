package org.jawata.mcp.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.jawata.mcp.agent.Channel;
import org.jawata.mcp.learn.ProjectRecord;
import org.jawata.mcp.learn.ReleaseOrder;
import org.jawata.mcp.models.ToolResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * R-A8: the text of the NO_RELEASE_WORD refusal from ReleaseCandidate#refusal. With no order held, and with a record that holds no order,
 * the answer starts with the sentence that says a release is the person's decision; with an order already used, the answer is the
 * order's own text and does not carry that sentence. Each test runs on a scratch repository with a local bare upstream.
 */
class ReleaseCandidateNoReleaseWordTextTest {

    private static final String SENTENCE = "a release is the person's decision and is made only on his release order, which a typed word alone does not give: ";

    @TempDir
    Path work;

    private Path repo;
    private Path upstream;

    private static String run(Path dir, String... command) throws IOException, InterruptedException {
        List<String> line = new ArrayList<>(List.of("git", "-C", dir.toString()));
        line.addAll(List.of(command));
        Process process = new ProcessBuilder(line).redirectErrorStream(true).start();
        String out = new String(process.getInputStream().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        assertEquals(0, process.waitFor(), String.join(" ", line) + ": " + out);
        return out.strip();
    }

    @BeforeEach
    void aRepositoryWithAnUpstreamAndOneUnpushedCommit() throws Exception {
        upstream = work.resolve("upstream.git");
        run(work, "init", "-q", "--bare", upstream.toString());
        repo = Files.createDirectories(work.resolve("repo"));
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
    }

    /** The refusal the candidate for the tag gives, against the record (null for no record). */
    private ToolResponse refusalFor(ProjectRecord record, String tag) throws Exception {
        Optional<ToolResponse> answer = ReleaseCandidate.of(repo, tag, "notes").refusal(record, new GitRemote("gh"));
        assertTrue(answer.isPresent(), "CONTROL: the release was not refused");
        return answer.get();
    }

    @Test
    @DisplayName("R-A8: with no order held the NO_RELEASE_WORD text is the decision sentence followed by none is held")
    void noOrderHeldSaysTheDecisionAndNoneIsHeld() throws Exception {
        ToolResponse answer = refusalFor(null, "v1.0.1");

        assertFalse(answer.isSuccess(), "a release was made with no order");
        assertEquals("NO_RELEASE_WORD", answer.getError().getCode());
        assertEquals(SENTENCE + ProjectRecord.NONE_HELD, answer.getError().getMessage());
    }

    @Test
    @DisplayName("R-A8: a record that holds no order says the decision sentence followed by its own text, which starts with a release order is needed")
    void aRecordWithNoOrderSaysTheDecisionAndTheNeed() throws Exception {
        ProjectRecord record = ProjectRecord.inMemory();

        ToolResponse answer = refusalFor(record, "v1.0.1");

        assertFalse(answer.isSuccess(), "a release was made with no order in the record");
        assertEquals("NO_RELEASE_WORD", answer.getError().getCode());
        String message = answer.getError().getMessage();
        assertTrue(message.startsWith(SENTENCE), message);
        assertTrue(message.substring(SENTENCE.length()).startsWith(ReleaseOrder.NEEDED), message);
    }

    @Test
    @DisplayName("R-A8: an order already used refuses NO_RELEASE_WORD with the decision sentence, then the order's own text")
    void aUsedOrderGetsTheSentenceAndItsOwnText() throws Exception {
        ProjectRecord record = ProjectRecord.inMemory();
        assertTrue(record.openReleaseOrder(Channel.HOST, "", ReleaseOrder.How.TYPED_WORD, Instant.now()).applied(), "CONTROL: the order was not opened");
        assertTrue(record.gateWentGreen(repo.toAbsolutePath().normalize().toString(), run(repo, "rev-parse", "HEAD")), "CONTROL: the green gate was not taken by the order");
        ToolResponse first = ReleaseCandidate.of(repo, "v1.0.1", "notes").publish(record, new GitRemote("gh"), false);
        assertTrue(first.isSuccess(), String.valueOf(first.getError()));

        ToolResponse second = refusalFor(record, "v1.0.2");

        assertFalse(second.isSuccess(), "an order was used twice");
        assertEquals("NO_RELEASE_WORD", second.getError().getCode());
        String message = second.getError().getMessage();
        assertTrue(message.startsWith(SENTENCE), message);
        assertTrue(message.endsWith("a release order is needed, and the chat's order is USED"), message);
    }

    @Test
    @DisplayName("R-A8: an open order whose stage ships other repositories refuses NO_RELEASE_WORD with its own text and without the decision sentence")
    void anOrderRefusedForAnotherReasonSaysItsOwnTextOnly() throws Exception {
        ProjectRecord record = ProjectRecord.inMemory();
        ProjectRecord.Sprint sprint = record.addSprint("s1");
        assertTrue(sprint.addStage("st1", "", "title", "origin", "", true, "", List.of("other-a", "other-b")), "CONTROL: the stage was not added");
        assertTrue(record.openReleaseOrder(Channel.HOST, "", ReleaseOrder.How.TYPED_WORD, Instant.now()).applied(), "CONTROL: the order was not opened");
        assertTrue(record.gateWentGreen(repo.toAbsolutePath().normalize().toString(), run(repo, "rev-parse", "HEAD")), "CONTROL: the green gate was not taken by the order");

        ToolResponse answer = refusalFor(record, "v1.0.1");

        assertFalse(answer.isSuccess(), "a release was made with an order whose stage ships other repositories");
        assertEquals("NO_RELEASE_WORD", answer.getError().getCode());
        String message = answer.getError().getMessage();
        assertFalse(message.contains("a release is the person's decision"), message);
        assertTrue(message.contains("is not one of them"), message);
    }
}
