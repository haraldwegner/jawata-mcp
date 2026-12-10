package org.jawata.mcp.execution;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

import org.jawata.core.host.HostCommand;
import org.jawata.core.host.HostProcesses;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * What is recorded about a changed file too large to show: whether it held nothing but HEAD before the run, whether the run created it, and
 * its git blob id as the run left it (row 28hb-224, part 2, piece B1).
 */
class TreeAttributionOmittedFilesTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    /** Past TreeAttribution.FILE_TEXT_LIMIT (20_000), so the file is named as omitted and never shown. */
    private static final int LARGE = 25_000;

    private Path dir;
    private HostProcesses host;

    @BeforeEach
    void setUp() throws Exception {
        dir = Files.createTempDirectory("jawata-omitted-files-");
        host = HostProcesses.system();
    }

    @AfterEach
    void tearDown() throws Exception {
        if (dir != null) {
            try (var walk = Files.walk(dir)) {
                walk.sorted(Comparator.reverseOrder()).forEach(p -> {
                    try {
                        Files.deleteIfExists(p);
                    } catch (Exception ignored) {
                        // best effort; the temp dir is the OS's problem after this
                    }
                });
            }
        }
    }

    /** A git working tree with one committed small file. */
    private Path aRepository() throws Exception {
        Path repo = Files.createDirectory(dir.resolve("repo"));
        host.run(HostCommand.of(List.of("git", "init", "-q")).in(repo));
        Files.writeString(repo.resolve("tracked.txt"), "one\n");
        commitAll(repo, "base");
        return repo;
    }

    private void commitAll(Path repo, String message) throws Exception {
        host.run(HostCommand.of(List.of("git", "add", "-A")).in(repo));
        host.run(HostCommand.of(List.of("git", "-c", "user.email=p@p", "-c", "user.name=probe", "commit", "-qm", message)).in(repo));
    }

    private static String large(char letter) {
        return String.valueOf(letter).repeat(LARGE);
    }

    /** What git itself answers for the blob id of a file as it lies now. */
    private String blobOf(Path repo, String path) throws Exception {
        return host.run(HostCommand.of(List.of("git", "hash-object", "--", path)).in(repo)).output().trim();
    }

    private static TreeAttribution.OmittedFile rowOf(TreeAttribution.Changes changes, String path) {
        assertNotNull(changes.omittedFiles(), "the changes carry no omittedFiles list");
        return changes.omittedFiles().stream().filter(row -> row.path().equals(path)).findFirst()
            .orElseThrow(() -> new AssertionError("no OmittedFile for " + path + ": " + changes.omittedFiles()));
    }

    @Test
    @DisplayName("OF-1: an untracked large file the run wrote is named as omitted, was clean before, was created by the run, and carries its blob id")
    void of1AnUntrackedLargeFileTheRunWroteIsRecorded() throws Exception {
        Path repo = aRepository();
        TreeAttribution census = TreeAttribution.before(host, repo);
        Files.writeString(repo.resolve("big.txt"), large('x'));

        TreeAttribution.Changes changes = census.after().changes().orElseThrow();
        TreeAttribution.OmittedFile row = rowOf(changes, "big.txt");

        assertAll(
            () -> assertTrue(changes.omitted().contains("big.txt"), changes.omitted().toString()),
            () -> assertTrue(row.createdByRun(), "the run created it: " + row),
            () -> assertTrue(row.cleanBefore(), "it had no entry before the run: " + row),
            () -> assertEquals(blobOf(repo, "big.txt"), row.blobAfter()));
    }

    @Test
    @DisplayName("OF-2: a tracked large file, clean before the run and rewritten by it, was not created by the run and carries the blob id of its new content")
    void of2ATrackedLargeFileRewrittenByTheRunIsRecorded() throws Exception {
        Path repo = aRepository();
        Files.writeString(repo.resolve("big.txt"), large('a'));
        commitAll(repo, "big");
        TreeAttribution census = TreeAttribution.before(host, repo);
        Files.writeString(repo.resolve("big.txt"), large('b'));

        TreeAttribution.Changes changes = census.after().changes().orElseThrow();
        TreeAttribution.OmittedFile row = rowOf(changes, "big.txt");

        assertAll(
            () -> assertFalse(row.createdByRun(), "it was tracked: " + row),
            () -> assertTrue(row.cleanBefore(), "it was clean before the run: " + row),
            () -> assertEquals(blobOf(repo, "big.txt"), row.blobAfter()));
    }

    @Test
    @DisplayName("OF-3: a tracked large file already modified before the run and modified again by it is not clean before")
    void of3ALargeFileAlreadyModifiedBeforeTheRunIsNotCleanBefore() throws Exception {
        Path repo = aRepository();
        Files.writeString(repo.resolve("big.txt"), large('a'));
        commitAll(repo, "big");
        Files.writeString(repo.resolve("big.txt"), large('c'));
        TreeAttribution census = TreeAttribution.before(host, repo);
        Files.writeString(repo.resolve("big.txt"), large('d'));

        TreeAttribution.OmittedFile row = rowOf(census.after().changes().orElseThrow(), "big.txt");

        assertAll(
            () -> assertFalse(row.cleanBefore(), "the person had modified it before the run: " + row),
            () -> assertFalse(row.createdByRun(), "it was tracked: " + row));
    }

    @Test
    @DisplayName("OF-4: an OmittedFile written as an answer row and read back is equal to itself, and a row without a path reads as nothing")
    void of4AnOmittedFileSurvivesItsAnswerRow() {
        TreeAttribution.OmittedFile withBlob = new TreeAttribution.OmittedFile("a/big.txt", true, false, "0123abcd");
        TreeAttribution.OmittedFile gone = new TreeAttribution.OmittedFile("gone.txt", false, true, null);

        Optional<TreeAttribution.OmittedFile> backWithBlob = TreeAttribution.OmittedFile.fromAnswer(JSON.valueToTree(withBlob.toAnswer()));
        Optional<TreeAttribution.OmittedFile> backGone = TreeAttribution.OmittedFile.fromAnswer(JSON.valueToTree(gone.toAnswer()));
        JsonNode noPath = JSON.createObjectNode().put("cleanBefore", true);
        JsonNode blankPath = JSON.createObjectNode().put("path", "  ");

        assertAll(
            () -> assertEquals(Optional.of(withBlob), backWithBlob),
            () -> assertEquals(Optional.of(gone), backGone),
            () -> assertTrue(TreeAttribution.OmittedFile.fromAnswer(noPath).isEmpty(), "a row with no path"),
            () -> assertTrue(TreeAttribution.OmittedFile.fromAnswer(blankPath).isEmpty(), "a row with a blank path"));
    }

    @Test
    @DisplayName("OF-5: the two-argument Changes constructor gives an empty omittedFiles list")
    void of5TheTwoArgumentConstructorHasNoOmittedFiles() {
        TreeAttribution.Changes changes = new TreeAttribution.Changes(List.of(), List.of("big.txt"));

        assertAll(
            () -> assertNotNull(changes.omittedFiles(), "the list is null"),
            () -> assertTrue(changes.omittedFiles().isEmpty(), String.valueOf(changes.omittedFiles())));
    }
}
