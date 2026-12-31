package org.jawata.mcp.tools;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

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
 * 28hb-337 red tests: the git tool's merge with from, onConflict=keep and take, and its merge_abort action, on real temporary
 * repositories. The main checkout is one folder; the worktree is a linked worktree of it, under the JVM's temporary folder (/tmp).
 * Every test is reached only through GitTool#execute.
 */
class GitToolMergeKeepTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @TempDir
    Path work;

    private Path repo;
    private Path wt;
    private String key;

    /** Stub (fix 5): null when the temp folder may hold the scratch repositories, else the sentence refusing it. */
    static String tempFolderRefusal(String tmpdir, String checkout) {
        if (tmpdir == null || checkout == null) {
            return null;
        }
        boolean inside = tmpdir.equals(checkout) || tmpdir.startsWith(checkout + "/") || tmpdir.startsWith(checkout + "\\");
        return inside ? "java.io.tmpdir " + tmpdir + " is inside the checkout " + checkout
                + ", the scratch repositories must not be made there" : null;
    }

    private static String run(Path dir, String... command) throws IOException, InterruptedException {
        List<String> line = new ArrayList<>(List.of("git", "-C", dir.toString()));
        line.addAll(List.of(command));
        Process process = new ProcessBuilder(line).redirectErrorStream(true).start();
        String out = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertEquals(0, process.waitFor(), String.join(" ", line) + ": " + out);
        return out.strip();
    }

    private static int exitOf(Path dir, String... command) throws IOException, InterruptedException {
        List<String> line = new ArrayList<>(List.of("git", "-C", dir.toString()));
        line.addAll(List.of(command));
        Process process = new ProcessBuilder(line).redirectErrorStream(true).start();
        process.getInputStream().readAllBytes();
        return process.waitFor();
    }

    @Test
    @DisplayName("a root that is a symbolic link to the real folder holding top accepts top")
    void aRootThatIsALinkToTheRealFolderAcceptsATopUnderIt() throws IOException {
        Path real = Files.createDirectories(work.resolve("real"));
        Path top = Files.createDirectories(real.resolve("checkout"));
        Path root = Files.createSymbolicLink(work.resolve("linkedRoot"), real);
        assertTrue(GitTool.isUnderTemporaryRoot(top, List.of(root)),
                "a top under the real folder of a linked root is under that root");
    }

    @Test
    @DisplayName("a link inside the root that points outside every root does not lead out of the roots")
    void aLinkInsideTheRootPointingOutsideIsNotUnderTheRoot() throws IOException {
        Path root = Files.createDirectories(work.resolve("root"));
        Path outside = Files.createDirectories(work.resolve("outside"));
        Path top = Files.createSymbolicLink(root.resolve("escape"), outside);
        assertFalse(GitTool.isUnderTemporaryRoot(top, List.of(root)),
                "a link out of the root is judged by where it leads");
    }

    @Test
    @DisplayName("a top under the real folder of a root given directly is accepted")
    void aTopUnderARootGivenDirectlyIsAccepted() throws IOException {
        Path root = Files.createDirectories(work.resolve("direct"));
        Path top = Files.createDirectories(root.resolve("inner").resolve("checkout"));
        assertTrue(GitTool.isUnderTemporaryRoot(top, List.of(root)), "a top under a real root is accepted");
    }

    @Test
    @DisplayName("a root that does not exist and a top that does not exist answer false")
    void aRootAndATopThatDoNotExistAreNotUnderARoot() {
        assertFalse(GitTool.isUnderTemporaryRoot(work.resolve("no-top"), List.of(work.resolve("no-root"))),
                "nothing that does not exist is under a root");
    }

    @Test
    void aTempFolderOutsideTheCheckoutIsAcceptedAndOneInsideItIsRefused() {
        String checkout = "/home/person/CursorProjects/jawata-mcp";
        assertTrue(tempFolderRefusal("/var/folders/ab/cd/T", checkout) == null,
                "a macOS temp folder outside the checkout is accepted");
        assertTrue(tempFolderRefusal("C:\\Users\\runneradmin\\AppData\\Local\\Temp", "C:\\a\\checkout") == null,
                "a Windows temp folder outside the checkout is accepted");
        assertTrue(tempFolderRefusal(checkout + "/scratch", checkout) != null,
                "a temp folder inside the checkout is refused");
    }

    @BeforeEach
    void aMainCheckoutAndALinkedWorktreeUnderTmp() throws Exception {
        String refusal = tempFolderRefusal(System.getProperty("java.io.tmpdir"), System.getProperty("user.dir"));
        assertTrue(refusal == null, refusal);
        repo = Files.createDirectories(work.resolve("repo"));
        run(repo, "init", "-q", "-b", "main");
        run(repo, "config", "user.name", "Person");
        run(repo, "config", "user.email", "person@example.invalid");
        run(repo, "config", "core.autocrlf", "false");
        Files.writeString(repo.resolve("a.txt"), "one\n");
        Files.writeString(repo.resolve("b.txt"), "one\n");
        run(repo, "add", "a.txt", "b.txt");
        run(repo, "commit", "-q", "-m", "start");
        run(repo, "branch", "other");
        wt = work.resolve("wt");
        run(repo, "worktree", "add", "-q", "-b", "topic", wt.toString(), "main");
        Files.writeString(wt.resolve("a.txt"), "ours-a\n");
        Files.writeString(wt.resolve("b.txt"), "ours-b\n");
        run(wt, "add", "a.txt", "b.txt");
        run(wt, "commit", "-q", "-m", "topic");
        run(repo, "checkout", "-q", "other");
        Files.writeString(repo.resolve("a.txt"), "theirs-a\n");
        Files.writeString(repo.resolve("b.txt"), "theirs-b\n");
        run(repo, "add", "a.txt", "b.txt");
        run(repo, "commit", "-q", "-m", "other");
        run(repo, "checkout", "-q", "main");
        key = "principal-" + System.nanoTime();
    }

    private ToolResponse call(ObjectNode arguments) {
        GitTool tool = new GitTool(new PlanLedger());
        return CallerIdentity.supplied(key).speaking(() -> tool.execute(arguments));
    }

    private static ObjectNode args(Path dir, String action) {
        return JSON.createObjectNode().put("action", action).put("folder", dir.toString());
    }

    private static ObjectNode keepMerge(Path dir, String from) {
        return args(dir, "merge").put("from", from).put("onConflict", "keep");
    }

    private static Map<?, ?> data(ToolResponse answer) {
        assertTrue(answer.isSuccess(), String.valueOf(answer.getError()));
        return (Map<?, ?>) answer.getData();
    }

    private static boolean mergeHeadPresent(Path dir) throws IOException, InterruptedException {
        return Files.exists(Path.of(run(dir, "rev-parse", "--absolute-git-dir"), "MERGE_HEAD"));
    }

    private static Map<String, byte[]> bytesOf(Path dir) throws IOException, InterruptedException {
        Map<String, byte[]> out = new LinkedHashMap<>();
        for (String file : run(dir, "ls-files").split("\n")) {
            if (!file.isEmpty()) {
                out.put(file, Files.readAllBytes(dir.resolve(file)));
            }
        }
        return out;
    }

    private static void assertSameBytes(Map<String, byte[]> before, Map<String, byte[]> after) {
        assertEquals(before.keySet(), after.keySet(), "the tracked files changed");
        for (String file : before.keySet()) {
            assertArrayEquals(before.get(file), after.get(file), file + " is not byte-identical to its bytes before the merge");
        }
    }

    @Test
    @DisplayName("28hb-337 (a): onConflict=keep leaves MERGE_HEAD in the worktree's git directory and answers IN_PROGRESS with both files and their hunks")
    void keepLeavesMergeHeadAndAnswersTheHunks() throws Exception {
        Map<?, ?> answer = data(call(keepMerge(wt, "other")));

        assertEquals("IN_PROGRESS", answer.get("merge"), "the merge is not answered as in progress");
        assertTrue(mergeHeadPresent(wt), "MERGE_HEAD is not in the worktree's git directory");
        List<?> conflicts = (List<?>) answer.get("conflicts");
        assertEquals(2, conflicts.size(), "both conflicted files are listed");
        Set<String> files = new HashSet<>();
        for (Object item : conflicts) {
            Map<?, ?> c = (Map<?, ?>) item;
            files.add((String) c.get("file"));
            List<?> hunks = (List<?>) c.get("hunks");
            assertTrue(hunks.stream().anyMatch(h -> ((String) h).contains("<<<<<<<") && ((String) h).contains(">>>>>>>")),
                    "no hunk with its conflict markers for " + c.get("file"));
        }
        assertEquals(Set.of("a.txt", "b.txt"), files);
    }

    @Test
    @DisplayName("28hb-337 (b): a commit after the two files are resolved and added finishes the merge with two parents and no MERGE_HEAD")
    void aCommitAfterTheResolutionFinishesTheMergeWithTwoParents() throws Exception {
        data(call(keepMerge(wt, "other")));
        Files.writeString(wt.resolve("a.txt"), "resolved-a\n");
        Files.writeString(wt.resolve("b.txt"), "resolved-b\n");
        run(wt, "add", "a.txt", "b.txt");
        ObjectNode commit = args(wt, "commit").put("message", "merge other");
        commit.putArray("files").add("a.txt").add("b.txt");

        data(call(commit));

        assertFalse(mergeHeadPresent(wt), "MERGE_HEAD is still there after the commit");
        assertEquals(3, run(wt, "rev-list", "--parents", "-n", "1", "HEAD").split(" ").length,
                "the commit does not have two parents");
    }

    @Test
    @DisplayName("28hb-337 (c): onConflict=keep in the main checkout answers MERGE_KEEP_NOT_ALLOWED, starts no merge and changes no file")
    void keepInTheMainCheckoutIsRefused() throws Exception {
        Map<String, byte[]> before = bytesOf(repo);

        ToolResponse answer = call(keepMerge(repo, "other"));

        assertFalse(answer.isSuccess(), "the main checkout accepted onConflict=keep");
        assertEquals("MERGE_KEEP_NOT_ALLOWED", answer.getError().getCode());
        assertFalse(mergeHeadPresent(repo), "a merge was started in the main checkout");
        assertSameBytes(before, bytesOf(repo));
    }

    @Test
    @DisplayName("28hb-337 (d): merge_abort after a kept conflict removes MERGE_HEAD, keeps HEAD and every file byte-identical; a second merge_abort answers NO_MERGE_IN_PROGRESS")
    void mergeAbortRestoresTheTreeAndASecondAbortSaysNothingIsInProgress() throws Exception {
        String headBefore = run(wt, "rev-parse", "HEAD");
        Map<String, byte[]> before = bytesOf(wt);
        data(call(keepMerge(wt, "other")));
        assertTrue(mergeHeadPresent(wt), "the kept merge did not start");

        data(call(args(wt, "merge_abort")));

        assertFalse(mergeHeadPresent(wt), "MERGE_HEAD is still there after merge_abort");
        assertEquals(headBefore, run(wt, "rev-parse", "HEAD"), "HEAD moved");
        assertSameBytes(before, bytesOf(wt));
        ToolResponse second = call(args(wt, "merge_abort"));
        assertFalse(second.isSuccess(), "a second merge_abort was accepted");
        assertEquals("NO_MERGE_IN_PROGRESS", second.getError().getCode());
    }

    @Test
    @DisplayName("28hb-337 (e): take resolves only the named file to one side whole; the other file stays conflicted and is listed until its own take")
    void takeResolvesOnlyTheNamedFile() throws Exception {
        ObjectNode first = keepMerge(wt, "other");
        first.putObject("take").put("a.txt", "ours");

        Map<?, ?> answer = data(call(first));

        List<?> conflicts = (List<?>) answer.get("conflicts");
        assertEquals(1, conflicts.size(), "only the second file is still conflicted");
        assertEquals("b.txt", ((Map<?, ?>) conflicts.get(0)).get("file"), "the listed file is not b.txt");
        assertEquals("ours-a\n", Files.readString(wt.resolve("a.txt")), "a.txt is not the worktree branch's version whole");
        assertTrue(mergeHeadPresent(wt), "the merge ended although b.txt is still conflicted");

        ObjectNode second = keepMerge(wt, "other");
        second.putObject("take").put("b.txt", "theirs");
        Map<?, ?> done = data(call(second));

        assertEquals("theirs-b\n", Files.readString(wt.resolve("b.txt")), "b.txt is not the merged-in branch's text whole");
        assertTrue(((List<?>) done.get("conflicts")).isEmpty(), "a conflict is still listed after both takes");
    }

    @Test
    @DisplayName("28hb-337 (f): from merges a ref into a worktree branch with no upstream, and does not fail on the missing upstream")
    void fromMergesARefIntoABranchWithNoUpstream() throws Exception {
        run(repo, "checkout", "-q", "-b", "side", "main");
        Files.writeString(repo.resolve("d.txt"), "side\n");
        run(repo, "add", "d.txt");
        run(repo, "commit", "-q", "-m", "side");
        run(repo, "checkout", "-q", "main");
        assertNotEquals(0, exitOf(wt, "rev-parse", "@{u}"), "the worktree branch has an upstream; the test needs none");

        data(call(args(wt, "merge").put("from", "side")));

        assertEquals("side\n", Files.readString(wt.resolve("d.txt")), "d.txt of the merged ref is not in the worktree");
        assertEquals("side", run(wt, "show", "HEAD:d.txt"), "HEAD does not contain the merged ref's file");
    }

    @Test
    @DisplayName("28hb-337 (g): onConflict with a value other than keep is refused INVALID_PARAMETER and starts no merge")
    void anOnConflictValueOtherThanKeepIsRefused() throws Exception {
        ToolResponse answer = call(args(wt, "merge").put("onConflict", "theirs"));

        assertFalse(answer.isSuccess(), "onConflict=theirs was accepted");
        assertEquals("INVALID_PARAMETER", answer.getError().getCode());
        assertFalse(mergeHeadPresent(wt), "a merge was started");
    }

    @Test
    @DisplayName("28hb-337 (h): take without onConflict=keep is refused INVALID_PARAMETER and starts no merge")
    void takeWithoutKeepIsRefused() throws Exception {
        ObjectNode bad = args(wt, "merge").put("from", "other");
        bad.putObject("take").put("a.txt", "ours");

        ToolResponse answer = call(bad);

        assertFalse(answer.isSuccess(), "take without onConflict=keep was accepted");
        assertEquals("INVALID_PARAMETER", answer.getError().getCode());
        assertFalse(mergeHeadPresent(wt), "a merge was started");
    }

    @Test
    @DisplayName("28hb-337 (i): take with a value other than ours or theirs is refused INVALID_PARAMETER and starts no merge")
    void aTakeValueOtherThanOursOrTheirsIsRefused() throws Exception {
        ObjectNode bad = keepMerge(wt, "other");
        bad.putObject("take").put("a.txt", "both");

        ToolResponse answer = call(bad);

        assertFalse(answer.isSuccess(), "take=both was accepted");
        assertEquals("INVALID_PARAMETER", answer.getError().getCode());
        assertFalse(mergeHeadPresent(wt), "a merge was started");
    }
}
