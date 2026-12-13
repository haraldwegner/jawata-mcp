package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** 28i R1.1 P107a: the version of a stage's commits is the head of its repository, or one SHA-256 over the heads of several, and empty when any is unreadable. */
class StageHeadsTest {

    @TempDir
    Path scratch;

    /** Runs git with the arguments in the folder, answers its output (trimmed), and fails the test when git does not end with 0. */
    private static String git(Path folder, String... arguments) throws IOException, InterruptedException {
        List<String> command = new java.util.ArrayList<>(List.of("git", "-C", folder.toString(), "-c", "user.name=t", "-c", "user.email=t@t",
            "-c", "commit.gpgsign=false"));
        command.addAll(List.of(arguments));
        Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
        String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8).trim();
        assertEquals(0, process.waitFor(), "git " + String.join(" ", arguments) + ": " + output);
        return output;
    }

    /** A new git repository in the scratch folder of that name, with no commit. */
    private Path emptyRepository(String name) throws Exception {
        Path folder = Files.createDirectory(scratch.resolve(name));
        git(folder, "init");
        return folder;
    }

    /** A new git repository with one commit. */
    private Path repository(String name) throws Exception {
        Path folder = emptyRepository(name);
        commit(folder);
        return folder;
    }

    private static void commit(Path folder) throws Exception {
        git(folder, "commit", "--allow-empty", "-m", "x");
    }

    private static String head(Path folder) throws Exception {
        return git(folder, "rev-parse", "HEAD");
    }

    private static String sha256Hex(String text) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    void oneRepositoryWithOneCommitAnswersItsHead() throws Exception {
        Path one = repository("one");

        String version = StageHeads.versionOf(List.of(one.toString()));

        assertEquals(40, version.length(), "a head has 40 characters");
        assertEquals(head(one), version);
    }

    @Test
    void aSecondCommitAnswersTheNewHead() throws Exception {
        Path one = repository("one");
        String first = StageHeads.versionOf(List.of(one.toString()));
        commit(one);

        String second = StageHeads.versionOf(List.of(one.toString()));

        assertEquals(head(one), second);
        assertNotEquals(first, second);
    }

    @Test
    void twoRepositoriesAnswerTheSha256OfTheHeadsEachFollowedByANewlineAndTheOrderMatters() throws Exception {
        Path a = repository("a");
        Path b = repository("b");
        commit(b);

        String ab = StageHeads.versionOf(List.of(a.toString(), b.toString()));
        String ba = StageHeads.versionOf(List.of(b.toString(), a.toString()));

        assertEquals(sha256Hex(head(a) + "\n" + head(b) + "\n"), ab);
        assertEquals(sha256Hex(head(b) + "\n" + head(a) + "\n"), ba);
        assertNotEquals(ab, ba);
        assertEquals(64, ab.length());
    }

    @Test
    void aNewCommitInEitherOfTwoRepositoriesChangesTheAnswer() throws Exception {
        Path a = repository("a");
        Path b = repository("b");
        List<String> both = List.of(a.toString(), b.toString());
        String before = StageHeads.versionOf(both);
        commit(a);
        String afterA = StageHeads.versionOf(both);
        commit(b);
        String afterB = StageHeads.versionOf(both);

        assertNotEquals(before, afterA, "a commit in the first");
        assertNotEquals(afterA, afterB, "a commit in the second");
        assertTrue(!afterA.isEmpty() && !afterB.isEmpty());
    }

    @Test
    void anEmptyListAndANullListAnswerTheEmptyString() {
        assertEquals("", StageHeads.versionOf(List.of()));
        assertEquals("", StageHeads.versionOf(null));
    }

    @Test
    void aFolderThatDoesNotExistAnswersTheEmptyStringAlsoAsTheSecondOfTwo() throws Exception {
        Path good = repository("good");
        String missing = scratch.resolve("missing").toString();

        assertEquals("", StageHeads.versionOf(List.of(missing)), "alone");
        assertEquals("", StageHeads.versionOf(List.of(good.toString(), missing)), "second of two");
    }

    @Test
    void aFolderThatIsNoGitRepositoryAnswersTheEmptyStringAlsoAsTheSecondOfTwo() throws Exception {
        Path good = repository("good");
        Path plain = Files.createDirectory(scratch.resolve("plain"));

        assertEquals("", StageHeads.versionOf(List.of(plain.toString())), "alone");
        assertEquals("", StageHeads.versionOf(List.of(good.toString(), plain.toString())), "second of two");
    }

    @Test
    void aRepositoryWithNoCommitAnswersTheEmptyStringAlsoAsTheSecondOfTwo() throws Exception {
        Path good = repository("good");
        Path unborn = emptyRepository("unborn");

        assertEquals("", StageHeads.versionOf(List.of(unborn.toString())), "alone");
        assertEquals("", StageHeads.versionOf(List.of(good.toString(), unborn.toString())), "second of two");
    }
}
