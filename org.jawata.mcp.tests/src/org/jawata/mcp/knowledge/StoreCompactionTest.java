package org.jawata.mcp.knowledge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Slice Q1, the one-shot compaction of the knowledge store: the shrink and the same rows (E1-a), the refusal while another process
 * holds the file (E1-b), a cancel during the compaction (E1-c), every exit code with its last line (E1-d), and the two new store
 * members it stands on, {@code storeDirOf} and {@code openExclusive}.
 */
class StoreCompactionTest {

    /** What a run answered: its exit code and the lines it printed. */
    private record Result(int code, List<String> lines) {
        String last() {
            return lines.get(lines.size() - 1);
        }
    }

    private static Path file(Path dir) {
        return dir.resolve("experience.mv.db");
    }

    private static long size(Path dir) throws IOException {
        return Files.size(file(dir));
    }

    /** Writes {@code live} rows and {@code garbage} rows of {@code bytes} characters each, deletes the garbage and closes; answers the live ids. */
    private static List<String> fill(Path dir, int live, int garbage, int bytes) {
        List<String> liveIds = new ArrayList<>();
        List<String> garbageIds = new ArrayList<>();
        String text = "x".repeat(bytes);
        try (H2ExperienceStore store = H2ExperienceStore.openAt(dir)) {
            for (int i = 0; i < live + garbage; i++) {
                String id = store.put(SymbolFact.of("domain_fact", "row " + i, Confidence.MEDIUM)
                    .symbol("com.example.Target").details(text).build());
                (i < live ? liveIds : garbageIds).add(id);
            }
            if (!garbageIds.isEmpty()) {
                store.deleteByIds(garbageIds);
            }
        }
        return liveIds;
    }

    private static Result runIt(StoreCompaction compaction) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        int code;
        try (PrintStream out = new PrintStream(bytes, true, StandardCharsets.UTF_8)) {
            code = compaction.run(out);
        }
        List<String> lines = bytes.toString(StandardCharsets.UTF_8).lines().filter(l -> !l.isBlank()).toList();
        return new Result(code, lines);
    }

    private static Path dist() {
        return Path.of(System.getProperty("user.dir"), "build", "dist", "target", "dist");
    }

    private static Path jarIn(Path folder, String glob) throws IOException {
        try (DirectoryStream<Path> found = Files.newDirectoryStream(folder, glob)) {
            for (Path p : found) {
                return p;
            }
        }
        throw new IllegalStateException("no " + glob + " in " + folder);
    }

    private static String java() {
        return Path.of(System.getProperty("java.home"), "bin", "java").toString();
    }

    /** Another process that holds the store file through the AUTO_SERVER URL: H2's own shell on a connection kept open by an open stdin. */
    private static final class Holder implements AutoCloseable {
        private final Process process;

        private Holder(Process process) {
            this.process = process;
        }

        /** Whether the holder process still runs, so that a refusal can be put down to its hold. */
        boolean isAlive() {
            return process.isAlive();
        }

        static Holder start(Path dir) throws Exception {
            Path h2 = jarIn(dist().resolve("bundles"), "h2-*.jar");
            Path base = dir.resolve("experience");
            Path scratch = Files.createTempDirectory("nr-q1-");
            Path out = Files.createTempFile(scratch, "holder-", ".log");
            Process p = new ProcessBuilder(java(), "-cp", h2.toString(), "org.h2.tools.Shell", "-url",
                "jdbc:h2:file:" + base.toAbsolutePath() + ";AUTO_SERVER=TRUE;LOCK_TIMEOUT=10000", "-user", "", "-password", "")
                .redirectErrorStream(true).redirectOutput(out.toFile()).start();
            Holder holder = new Holder(p);
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
            while (!Files.exists(dir.resolve("experience.lock.db"))) {
                if (System.nanoTime() > deadline || !p.isAlive()) {
                    holder.close();
                    throw new IllegalStateException("the holder did not take the lock file");
                }
                Thread.sleep(100);
            }
            // the holder answers a checkpoint on its stdin, so that it is idle before the test measures the file
            java.io.OutputStream in = p.getOutputStream();
            in.write("CHECKPOINT SYNC;\n".getBytes(java.nio.charset.StandardCharsets.UTF_8));
            in.flush();
            long answerDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
            while (!Files.readString(out).contains("Update count")) {
                if (System.nanoTime() > answerDeadline || !p.isAlive()) {
                    holder.close();
                    throw new IllegalStateException("the holder did not answer the checkpoint");
                }
                Thread.sleep(100);
            }
            // the holder's own start-up may still write; wait until the file keeps its size for a second
            long last = -1;
            int stable = 0;
            while (stable < 10) {
                long now = Files.size(dir.resolve("experience.mv.db"));
                stable = now == last ? stable + 1 : 0;
                last = now;
                Thread.sleep(100);
            }
            return holder;
        }

        @Override
        public void close() throws IOException, InterruptedException {
            process.getOutputStream().close();
            if (!process.waitFor(15, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                process.waitFor(15, TimeUnit.SECONDS);
            }
        }
    }

    /** The child process that runs a compaction and cancels it when its stdin ends, as {@code CompactStoreApplication} does. */
    public static final class Runner {
        /**
         * Runs the compaction of the store directory in {@code args[0]} and exits with its code; with {@code args[0]} equal to
         * {@code open} and the directory in {@code args[1]} it only opens the store exclusively and prints one line that starts
         * with {@code OPEN}: {@code OPEN opened} (exit 0) or {@code OPEN refused: <the messages of the cause chain>} (exit 7).
         *
         * @param args the store directory, or {@code open} and the store directory
         * @throws Exception when the run fails to start
         */
        public static void main(String[] args) throws Exception {
            if ("open".equals(args[0])) {
                try (H2ExperienceStore store = H2ExperienceStore.openExclusive(Path.of(args[1]))) {
                    System.out.println("OPEN opened " + store.count());
                    System.exit(0);
                } catch (RuntimeException e) {
                    StringBuilder chain = new StringBuilder();
                    for (Throwable t = e; t != null; t = t.getCause()) {
                        chain.append(t.getClass().getSimpleName()).append(": ").append(String.valueOf(t.getMessage()).replace('\n', ' '))
                            .append(" | ");
                    }
                    System.out.println("OPEN refused: " + chain);
                    System.exit(7);
                }
            }
            StoreCompaction compaction = new StoreCompaction(args[0], null);
            compaction.progressEvery(100L);
            Thread watcher = new Thread(() -> {
                try {
                    while (System.in.read() >= 0) {
                        // drain
                    }
                } catch (IOException e) {
                    // an unreadable stdin ends like its end
                }
                compaction.cancel();
            }, "stdin-watcher");
            watcher.setDaemon(true);
            watcher.start();
            System.exit(compaction.run(System.out));
        }
    }

    private static Process startRunner(Path dir, String... mode) throws Exception {
        Path dist = dist();
        String cp = String.join(java.io.File.pathSeparator, dist.resolve("bundles").toString() + "/*",
            jarIn(dist, "slf4j-api-*.jar").toString(), jarIn(dist, "slf4j-simple-*.jar").toString(),
            jarIn(dist.resolve("test-bundles"), "org.jawata.mcp.tests-*.jar").toString());
        List<String> command = new ArrayList<>(List.of(java(), "-cp", cp, StoreCompactionTest.class.getName() + "$Runner"));
        command.addAll(List.of(mode));
        command.add(dir.toString());
        return new ProcessBuilder(command).redirectErrorStream(true).start();
    }

    /**
     * Runs {@link Runner} in a child JVM on the directory and answers its exit code with the lines that start with
     * {@code prefix} (its slf4j lines are left out). The test JVM must hold no connection to the store when this is called.
     */
    private static Result runInChild(Path dir, String prefix, String... mode) throws Exception {
        Process runner = startRunner(dir, mode);
        BlockingQueue<String> lines = linesOf(runner);
        assertTrue(runner.waitFor(240, TimeUnit.SECONDS), "the child must end");
        List<String> kept = new ArrayList<>();
        String line;
        while ((line = lines.poll(5, TimeUnit.SECONDS)) != null && !"<end of output>".equals(line)) {
            if (line.startsWith(prefix)) {
                kept.add(line);
            }
        }
        return new Result(runner.exitValue(), kept);
    }

    private static BlockingQueue<String> linesOf(Process process) {
        BlockingQueue<String> queue = new LinkedBlockingQueue<>();
        Thread reader = new Thread(() -> {
            try (BufferedReader in = new BufferedReader(new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = in.readLine()) != null) {
                    queue.add(line);
                }
            } catch (IOException e) {
                // the process ended
            }
            queue.add("<end of output>");
        }, "runner-lines");
        reader.setDaemon(true);
        reader.start();
        return queue;
    }

    @Test
    void e1a_aStoreWithGarbageShrinksToItsLiveSizeAndReadsBackWithTheSameRows(@TempDir Path dir) throws Exception {
        fill(dir, 50, 600, 20_000);
        long before = size(dir);

        Result result = runIt(new StoreCompaction(dir.toString(), null));

        assertEquals(StoreCompaction.DONE, result.code(), result.lines().toString());
        assertTrue(result.lines().get(0).startsWith("COMPACT store "), result.lines().toString());
        assertTrue(result.lines().contains("COMPACT counted 50 entries"), result.lines().toString());
        assertTrue(result.lines().contains("COMPACT backup verified"), result.lines().toString());
        long after = size(dir);
        assertTrue(result.last().startsWith("COMPACT done: "), result.last());
        assertTrue(result.last().contains(" -> " + after + " bytes in "), result.last() + " but the file is " + after);
        assertTrue(result.last().endsWith(", 50 entries"), result.last());
        assertTrue(after < before / 2, "the file must shrink to its live size: " + before + " -> " + after);
        try (H2ExperienceStore store = H2ExperienceStore.openExclusive(dir)) {
            assertEquals(50L, store.count());
            assertEquals(50, store.all().size(), "every row reads back");
        }
    }

    @Test
    void e1b_theRunIsRefusedWithExit4AndLeavesTheFileUnchangedWhileAnotherProcessHoldsIt(@TempDir Path dir) throws Exception {
        fill(dir, 5, 0, 100);
        try (Holder holder = Holder.start(dir)) {
            // Size and time are taken AFTER the holder has opened the store: its own open grows the
            // file, so a snapshot from before the lock is not the held state. Bytes are not read at all:
            // on Windows a byte read of a region another process holds locked throws, size and time do not.
            long sizeBefore = Files.size(file(dir));
            FileTime timeBefore = Files.getLastModifiedTime(file(dir));
            Result result = runInChild(dir, "COMPACT");

            assertTrue(holder.isAlive(), "the holder must still hold the file when the child answers");
            assertEquals(StoreCompaction.HELD, result.code(), result.lines().toString());
            assertTrue(result.last().startsWith("COMPACT held: "), result.last());
            assertEquals(sizeBefore, Files.size(file(dir)), "the held file's size must not change");
            assertEquals(timeBefore, Files.getLastModifiedTime(file(dir)), "the held file must not be touched");
        }
        try (H2ExperienceStore store = H2ExperienceStore.openExclusive(dir)) {
            assertEquals(5L, store.count());
        }
    }

    @Test
    void e1c_closingStdinDuringACompactionLeavesTheOldFileReadableWithItsRows(@TempDir Path dir) throws Exception {
        fill(dir, 1200, 0, 1_000_000);
        Process runner = startRunner(dir);
        BlockingQueue<String> lines = linesOf(runner);
        List<String> seen = new ArrayList<>();
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(240);
        String line;
        do {
            line = lines.poll(1, TimeUnit.SECONDS);
            if (line != null) {
                seen.add(line);
            }
        } while ((line == null || !line.startsWith("COMPACT compacting:")) && !"<end of output>".equals(line)
            && System.nanoTime() < deadline);
        assertTrue(seen.stream().anyMatch(l -> l.startsWith("COMPACT compacting:")),
            "the compaction must run longer than 2 s and print a progress line: " + seen);

        System.out.println("E1C progress lines: " + seen.stream().filter(l -> l.startsWith("COMPACT")).toList());
        runner.getOutputStream().close();

        assertTrue(runner.waitFor(60, TimeUnit.SECONDS), "the runner must end after its stdin ends");
        assertEquals(StoreCompaction.CANCELLED, runner.exitValue(), seen.toString());
        assertTrue(seen.stream().noneMatch(l -> l.startsWith("COMPACT done") || l.startsWith("COMPACT cancelled")),
            "the cancel fell inside the compaction step (a halt), not before it and not after it: " + seen);
        try (H2ExperienceStore store = H2ExperienceStore.openAt(dir)) {
            assertEquals(1200L, store.count(), "the old file reads with its rows");
        }
        try (H2ExperienceStore store = H2ExperienceStore.openAt(dir)) {
            assertEquals(1200L, store.count(), "the file reopens once more with its rows");
        }
        assertFalse(Files.exists(dir.resolve("experience.mv.db.tempFile")), "H2 removes the stale temp file at the next open");
    }

    @Test
    void e1d_eachExitCodeFrom2To6HasItsLastLine(@TempDir Path root) throws Exception {
        // 2: a mode without a single store file
        Result none = runIt(new StoreCompaction("memory", null));
        assertEquals(StoreCompaction.NO_SINGLE_FILE, none.code());
        assertEquals("COMPACT failed: no single store file in mode memory", none.last());
        Result workspace = runIt(new StoreCompaction("workspace", null));
        assertEquals(StoreCompaction.NO_SINGLE_FILE, workspace.code());
        assertEquals("COMPACT failed: no single store file in mode workspace", workspace.last());

        // 4: the file is held by another process
        Path heldDir = Files.createDirectory(root.resolve("held"));
        fill(heldDir, 3, 0, 100);
        try (Holder holder = Holder.start(heldDir)) {
            Result held = runInChild(heldDir, "COMPACT");
            assertTrue(holder.isAlive(), "the holder must still hold the file when the child answers");
            assertEquals(StoreCompaction.HELD, held.code(), held.lines().toString());
            assertTrue(held.last().startsWith("COMPACT held: "), held.last());
        }

        // 5: no verified backup
        Path noBackup = Files.createDirectory(root.resolve("nobackup"));
        fill(noBackup, 3, 200, 20_000);
        java.util.concurrent.atomic.AtomicInteger compactCalls = new java.util.concurrent.atomic.AtomicInteger();
        Result noCopy = runIt(new StoreCompaction(noBackup.toString(), null,
            store -> new StoreBackups(store, (h2, target) -> {
                throw new IllegalStateException("disk full");
            }), store -> {
                compactCalls.incrementAndGet();
                store.compact();
            }));
        assertEquals(0, compactCalls.get(), "the compaction step is never reached without a backup");
        assertEquals(StoreCompaction.NO_VERIFIED_BACKUP, noCopy.code(), noCopy.lines().toString());
        assertTrue(noCopy.last().startsWith("COMPACT failed: no verified backup: "), noCopy.last());

        // 3: cancelled while the backup is taken: the backup zip is deleted and the file is as it was
        Path cancelled = Files.createDirectory(root.resolve("cancelled"));
        fill(cancelled, 3, 200, 20_000);
        java.util.concurrent.atomic.AtomicInteger cancelCalls = new java.util.concurrent.atomic.AtomicInteger();
        AtomicReference<StoreCompaction> self = new AtomicReference<>();
        self.set(new StoreCompaction(cancelled.toString(), null,
            store -> new StoreBackups(store, (h2, target) -> {
                self.get().cancel();
                h2.backupTo(target);
            }), store -> {
                cancelCalls.incrementAndGet();
                store.compact();
            }));
        Result stopped = runIt(self.get());
        assertEquals(0, cancelCalls.get(), "the compaction step is not reached after a cancel");
        assertEquals(StoreCompaction.CANCELLED, stopped.code(), stopped.lines().toString());
        assertEquals("COMPACT cancelled", stopped.last());
        try (var zips = Files.exists(cancelled.resolve("backups")) ? Files.list(cancelled.resolve("backups")) : java.util.stream.Stream.<Path>empty()) {
            assertEquals(0L, zips.count(), "the partial backup is deleted");
        }

        // 6: a different row count after the compaction restores the backup
        Path differ = Files.createDirectory(root.resolve("differ"));
        List<String> ids = fill(differ, 4, 0, 100);
        Result rows = runIt(new StoreCompaction(differ.toString(), null, StoreBackups::new, store -> {
            store.compact();
            store.deleteByIds(List.of(ids.get(0)));
        }));
        assertEquals(StoreCompaction.ROWS_DIFFER, rows.code(), rows.lines().toString());
        assertTrue(rows.last().startsWith("COMPACT failed: rows differ after compaction (4 vs 3); restored "), rows.last());
        try (H2ExperienceStore store = H2ExperienceStore.openExclusive(differ)) {
            assertEquals(4L, store.count(), "the backup was put back");
        }

        // 1: any other failure names the backup
        Path boom = Files.createDirectory(root.resolve("boom"));
        fill(boom, 2, 0, 100);
        Result failed = runIt(new StoreCompaction(boom.toString(), null, StoreBackups::new, store -> {
            throw new IllegalStateException("boom");
        }));
        assertEquals(StoreCompaction.FAILED, failed.code(), failed.lines().toString());
        assertTrue(failed.last().startsWith("COMPACT failed: boom; backup "), failed.last());
    }

    @Test
    void storeDirOfAnswersTheDirectoryOfAMode() {
        Path shared = Path.of("/tmp/some-shared");
        Path workspace = Path.of("/tmp/some-workspace");
        assertEquals(Optional.of(shared), H2ExperienceStore.storeDirOf("shared", shared, workspace));
        assertEquals(Optional.of(shared), H2ExperienceStore.storeDirOf("", shared, workspace));
        assertEquals(Optional.of(Path.of("/tmp/a-store")), H2ExperienceStore.storeDirOf("/tmp/a-store", shared, workspace));
        assertEquals(Optional.empty(), H2ExperienceStore.storeDirOf("memory", shared, workspace));
        assertEquals(Optional.empty(), H2ExperienceStore.storeDirOf("workspace", shared, workspace));
    }

    @Test
    void openExclusiveOpensAFreeStoreAndReadsItsRows(@TempDir Path dir) {
        fill(dir, 3, 0, 100);
        try (H2ExperienceStore store = H2ExperienceStore.openExclusive(dir)) {
            assertEquals(3L, store.count());
        }
    }

    @Test
    void openExclusiveRefusesADirectoryWithNoStoreFileAndCreatesNoFile(@TempDir Path dir) throws IOException {
        assertThrows(IllegalStateException.class, () -> H2ExperienceStore.openExclusive(dir));
        try (var children = Files.list(dir)) {
            assertEquals(0L, children.count(), "no file may be created");
        }
    }

    @Test
    void openExclusiveIsRefusedWithH2sOwnSentenceWhileAnotherProcessHoldsTheFile(@TempDir Path dir) throws Exception {
        fill(dir, 3, 0, 100);
        try (Holder holder = Holder.start(dir)) {
            Result refused = runInChild(dir, "OPEN", "open");

            assertTrue(holder.isAlive(), "the holder must still hold the file when the child answers");
            assertEquals(7, refused.code(), refused.lines().toString());
            assertTrue(refused.last().startsWith("OPEN refused: "), refused.last());
            assertTrue(refused.last().contains("Database may be already in use"), "H2's own sentence: " + refused.last());
        }
    }
}
