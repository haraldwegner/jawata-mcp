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
import java.util.Optional;

import org.jawata.mcp.models.CallerIdentity;
import org.jawata.mcp.models.ToolResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * R1.1 stage 1, E7a: the push refuses credit lines that name an AI agent in the prose files it adds. Every repository is a temporary one: a local
 * bare repository is the origin, the clone named repo is the working repository, and the added content is always in an unpushed commit.
 */
class GitToolAgentCreditInProseTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static final String CREDIT = "Generated with [Claude Code]";

    @TempDir
    Path work;

    private Path repo;
    private Path upstream;

    private static String run(Path dir, String... command) throws IOException, InterruptedException {
        List<String> line = new ArrayList<>(List.of("git", "-C", dir.toString()));
        line.addAll(List.of(command));
        Process process = new ProcessBuilder(line).redirectErrorStream(true).start();
        String out = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertEquals(0, process.waitFor(), String.join(" ", line) + ": " + out);
        return out.strip();
    }

    @BeforeEach
    void aBareOriginAndAClonePushedOnce() throws Exception {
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
    }

    /** Writes each file of the pairs (name, text) into the clone and commits them in one commit, as given: no push. */
    private void commitFiles(String... namesAndTexts) throws Exception {
        for (int at = 0; at < namesAndTexts.length; at += 2) {
            Path file = repo.resolve(namesAndTexts[at]);
            Files.createDirectories(file.getParent());
            Files.writeString(file, namesAndTexts[at + 1]);
        }
        run(repo, "add", "-A");
        run(repo, "commit", "-q", "-m", "unpushed");
    }

    private List<String> credits() throws Exception {
        return GitTool.agentCreditsInProse(repo, "origin/main");
    }

    private ToolResponse push() {
        ObjectNode arguments = JSON.createObjectNode().put("action", "push").put("folder", repo.toString());
        return CallerIdentity.supplied("principal-" + System.nanoTime()).speaking(() -> new PublishTool("gh").execute(arguments));
    }

    @Test
    @DisplayName("E7a (a): a credit line added to README.md is found as README.md:<line>: <the line>")
    void aCreditLineAddedToReadmeIsFound() throws Exception {
        commitFiles("README.md", "# Title\n" + CREDIT + "\n");

        assertEquals(List.of("README.md:2: " + CREDIT), credits());
    }

    @Test
    @DisplayName("E7a (b): the line is found in docs/guide.txt and in docs/page.html, a file under docs of an unlisted extension")
    void aCreditLineUnderDocsIsFound() throws Exception {
        commitFiles("docs/guide.txt", CREDIT + "\n", "docs/page.html", "<p>\n" + CREDIT + "\n");

        assertEquals(List.of("docs/guide.txt:1: " + CREDIT, "docs/page.html:2: " + CREDIT), credits());
    }

    @Test
    @DisplayName("E7a (c): the line is found in notes.rst, in CHANGELOG without an extension and in RELEASE.txt")
    void aCreditLineInRstChangelogAndReleaseIsFound() throws Exception {
        commitFiles("notes.rst", CREDIT + "\n", "CHANGELOG", CREDIT + "\n", "RELEASE.txt", CREDIT + "\n");

        assertEquals(List.of("CHANGELOG:1: " + CREDIT, "RELEASE.txt:1: " + CREDIT, "notes.rst:1: " + CREDIT), credits());
    }

    @Test
    @DisplayName("E7a (d): the same line added to Foo.java is not found, a source file is not prose")
    void aCreditLineInSourceIsNotFound() throws Exception {
        commitFiles("Foo.java", "// " + CREDIT + "\nclass Foo {}\n");

        assertEquals(List.of(), credits());
    }

    @Test
    @DisplayName("E7a (e): a plain mention of an agent added to README.md is not a credit line")
    void aMentionIsNotACreditLine() throws Exception {
        commitFiles("README.md", "jawata works with Claude Code and Cursor\n");

        assertEquals(List.of(), credits());
    }

    @Test
    @DisplayName("E7a (f): a credit line already in a file pushed earlier is not found when another line is added now: only added lines are read")
    void aCreditLineAlreadyPushedIsNotFound() throws Exception {
        commitFiles("README.md", CREDIT + "\n");
        run(repo, "push", "-q", "origin", "main");
        commitFiles("README.md", CREDIT + "\nand a plain line\n");

        assertEquals(List.of(), credits());
    }

    @Test
    @DisplayName("E7a (g): a co-author line naming an agent in docs/x.md is found, with the noreply address and without it")
    void aCoAuthorLineIsFound() throws Exception {
        commitFiles("docs/x.md", "Co-authored-by: Claude <noreply@anthropic.com>\n", "docs/y.md", "Co-authored-by: Cursor Agent <agent@example.invalid>\n");

        assertEquals(List.of("docs/x.md:1: Co-authored-by: Claude <noreply@anthropic.com>",
            "docs/y.md:1: Co-authored-by: Cursor Agent <agent@example.invalid>"), credits());
    }

    @Test
    @DisplayName("E7a (h): the robot mark with the word Claude on a line is found, the robot mark alone is not")
    void theRobotMarkWithAnAgentWordIsFound() throws Exception {
        commitFiles("README.md", "🤖 Claude\n🤖 beep\n");

        assertEquals(List.of("README.md:1: 🤖 Claude"), credits());
    }

    @Test
    @DisplayName("E7a (i): Generated by Copilot is found, Generated by hand is not")
    void generatedByAnAgentIsFoundAndByHandIsNot() throws Exception {
        commitFiles("README.md", "Generated by Copilot\nGenerated by hand\n");

        assertEquals(List.of("README.md:1: Generated by Copilot"), credits());
    }

    @Test
    @DisplayName("E7a (j): a line holding noreply@anthropic.com is found, and a GitHub noreply address with [bot] is; one without [bot] is not")
    void anAnthropicNoreplyAddressIsFound() throws Exception {
        commitFiles("README.md", "write to noreply@anthropic.com\n12345+dev[bot]@users.noreply.github.com\nsomeone@users.noreply.github.com\n");

        assertEquals(List.of("README.md:1: write to noreply@anthropic.com", "README.md:2: 12345+dev[bot]@users.noreply.github.com"), credits());
    }

    @Test
    @DisplayName("E7a (k): agentCreditIn answers the first credit line of a text, and empty for a text without one")
    void theCreditLineOfATextIsAnswered() {
        assertEquals(Optional.of("Generated with Claude Code"), GitTool.agentCreditIn("notes\nGenerated with Claude Code\nmore"));
        assertEquals(Optional.empty(), GitTool.agentCreditIn("fixes the push path"));
        assertEquals(Optional.empty(), GitTool.agentCreditIn("jawata works with Claude Code and Cursor\nWritten by hand, created with care"));
    }

    @Test
    @DisplayName("E7a (l): two credit lines in two files come back in file order, then line order")
    void theCreditLinesComeBackInFileThenLineOrder() throws Exception {
        commitFiles("docs/guide.md", "Generated with Claude\nplain\nGenerated by Copilot\n", "README.md", "Generated with Cursor\n");

        assertEquals(List.of("README.md:1: Generated with Cursor", "docs/guide.md:1: Generated with Claude", "docs/guide.md:3: Generated by Copilot"),
            credits());
    }

    @Test
    @DisplayName("E7a push: a push of a commit that adds a README credit line is refused AGENT_ATTRIBUTION with the list, and the remote head is unchanged")
    void aPushAddingACreditLineIsRefused() throws Exception {
        commitFiles("README.md", CREDIT + "\n");
        String headBefore = run(upstream, "rev-parse", "main");

        ToolResponse answer = push();

        assertFalse(answer.isSuccess(), "a credit line was pushed");
        assertEquals("AGENT_ATTRIBUTION", answer.getError().getCode());
        assertTrue(answer.getError().getMessage().contains("credit lines naming an AI agent in files this push adds: [README.md:1: " + CREDIT
            + "]; nothing was pushed; scrub them and push again"), answer.getError().getMessage());
        assertEquals(headBefore, run(upstream, "rev-parse", "main"), "the branch head of the remote moved");
    }

    @Test
    @DisplayName("E7a push: a push of a commit that adds a plain mention goes through")
    void aPushAddingAMentionGoesThrough() throws Exception {
        commitFiles("README.md", "jawata works with Claude Code and Cursor\n");

        ToolResponse answer = push();

        assertTrue(answer.isSuccess(), String.valueOf(answer.getError()));
        assertEquals(run(repo, "rev-parse", "HEAD"), run(upstream, "rev-parse", "main"));
    }

    @Test
    @DisplayName("E7a push: with an agent co-author commit and a credit line both, the answer is the commit text: the commit check comes first")
    void theCommitCheckComesBeforeTheCreditCheck() throws Exception {
        Files.writeString(repo.resolve("README.md"), CREDIT + "\n");
        run(repo, "add", "README.md");
        run(repo, "commit", "-q", "-m", "unpushed", "-m", "Co-authored-by: Claude <noreply@anthropic.com>");

        ToolResponse answer = push();

        assertFalse(answer.isSuccess(), "an attributed commit was pushed");
        assertEquals("AGENT_ATTRIBUTION", answer.getError().getCode());
        assertTrue(answer.getError().getMessage().startsWith("unpushed commits name an AI agent as author, committer or co-author"), answer.getError().getMessage());
    }
}
