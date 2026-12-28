package org.jawata.mcp.knowledge;

import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

import org.jawata.mcp.engine.DefaultEngineDirectories;
import org.jawata.mcp.engine.SettingKeys;

/**
 * The one-shot compaction of the knowledge store's single file: opens the store exclusively, takes a verified backup, runs
 * {@code SHUTDOWN COMPACT}, counts the rows again and answers an exit code, printing one {@code COMPACT } line per step.
 */
public final class StoreCompaction {

    /** The compaction ended and the row count is the same. */
    public static final int DONE = 0;
    /** Any other failure; the backup is named in the last line. */
    public static final int FAILED = 1;
    /** The mode has no single store file ({@code memory}, {@code workspace}). */
    public static final int NO_SINGLE_FILE = 2;
    /** The run was cancelled before the compaction step. */
    public static final int CANCELLED = 3;
    /** Another process holds the store file. */
    public static final int HELD = 4;
    /** No verified backup could be taken, so nothing was touched. */
    public static final int NO_VERIFIED_BACKUP = 5;
    /** The row count differs after the compaction; the backup was restored. */
    public static final int ROWS_DIFFER = 6;

    private static final String PREFIX = "COMPACT ";
    private static final long PROGRESS_MILLIS = 2000L;

    private final String mode;
    private final Path sharedDir;
    private final Function<Supplier<H2ExperienceStore>, StoreBackups> backupsOf;
    private final Consumer<H2ExperienceStore> compactor;
    private volatile boolean cancelled;
    private volatile boolean compacting;
    private volatile long progressMillis = PROGRESS_MILLIS;

    /**
     * Changes the time between two {@code COMPACT compacting:} lines (two seconds by default); the tests shorten it so that a
     * cancel can fall inside a compaction that lasts less than two seconds.
     *
     * @param millis the time between two progress lines, in milliseconds
     */
    void progressEvery(long millis) {
        this.progressMillis = millis;
    }

    /**
     * A compaction of the store of {@code mode}.
     *
     * @param mode the knowledge store mode: {@code shared}, the empty text, {@code memory}, {@code workspace} or a directory
     * @param sharedDir the folder of the shared store
     */
    public StoreCompaction(String mode, Path sharedDir) {
        this(mode, sharedDir, StoreBackups::new, H2ExperienceStore::compact);
    }

    StoreCompaction(String mode, Path sharedDir, Function<Supplier<H2ExperienceStore>, StoreBackups> backups,
            Consumer<H2ExperienceStore> compactor) {
        this.mode = mode;
        this.sharedDir = sharedDir;
        this.backupsOf = backups;
        this.compactor = compactor;
    }

    /**
     * A compaction of the store this process is set to open: the mode of {@code jawata.experience.store} (shared by default) and
     * the shared folder of {@code jawata.experience.shared.dir}, else of {@code jawata.data.home}, else {@code ~/.local/share}.
     *
     * @return the compaction
     */
    public static StoreCompaction fromSettings() {
        String mode = SettingKeys.EXPERIENCE_STORE.value().orElse("shared").trim();
        Optional<String> explicit = SettingKeys.EXPERIENCE_SHARED_DIR.value().filter(s -> !s.isBlank());
        Path base = SettingKeys.DATA_HOME.value().filter(s -> !s.isBlank()).map(Path::of)
            .orElseGet(() -> Path.of(System.getProperty("user.home"), ".local", "share"));
        Path shared = explicit.map(Path::of).orElseGet(() -> DefaultEngineDirectories.migrateLegacySharedDir(base));
        return new StoreCompaction(mode, shared);
    }

    /**
     * Runs the compaction.
     *
     * @param out takes the {@code COMPACT } lines
     * @return the exit code
     */
    public int run(PrintStream out) {
        Optional<Path> dir = H2ExperienceStore.storeDirOf(mode, sharedDir, null);
        if (dir.isEmpty()) {
            out.println(PREFIX + "failed: no single store file in mode " + mode);
            return NO_SINGLE_FILE;
        }
        Path storeDir = dir.get();
        Path file = storeDir.resolve("experience.mv.db");
        long before;
        try {
            before = Files.exists(file) ? Files.size(file) : 0L;
        } catch (IOException e) {
            out.println(PREFIX + "failed: " + e.getMessage() + "; backup none");
            return FAILED;
        }
        out.println(PREFIX + "store " + file + " " + before + " bytes");
        H2ExperienceStore store;
        try {
            store = H2ExperienceStore.openExclusive(storeDir);
        } catch (IllegalStateException e) {
            out.println(PREFIX + "held: " + e.getMessage());
            return HELD;
        }
        try {
            return compactOpen(out, store, file, before);
        } finally {
            try {
                store.close();
            } catch (RuntimeException e) {
                // closed already by the run
            }
        }
    }

    private int compactOpen(PrintStream out, H2ExperienceStore store, Path file, long before) {
        Path zip = null;
        try {
            if (cancelled) {
                out.println(PREFIX + "cancelled");
                return CANCELLED;
            }
            long counted = store.count();
            out.println(PREFIX + "counted " + counted + " entries");
            StoreBackups backups = backupsOf.apply(() -> store);
            try {
                zip = backups.before("compact");
            } catch (StoreBackups.UncleanCopyException e) {
                out.println(PREFIX + "failed: no verified backup: " + e.getMessage());
                return NO_VERIFIED_BACKUP;
            }
            if (zip == null) {
                out.println(PREFIX + "failed: no verified backup: the copy could not be written");
                return NO_VERIFIED_BACKUP;
            }
            out.println(PREFIX + "backup " + zip);
            out.println(PREFIX + "backup verified");
            compacting = true;
            if (cancelled) {
                compacting = false;
                Files.deleteIfExists(zip);
                out.println(PREFIX + "cancelled");
                return CANCELLED;
            }
            long started = System.nanoTime();
            Thread progress = progressLines(out, file.resolveSibling("experience.mv.db.tempFile"), started);
            try {
                compactor.accept(store);
            } finally {
                compacting = false;
                progress.interrupt();
            }
            long after = store.count();
            if (after != counted) {
                backups.restore(zip.getFileName().toString());
                out.println(PREFIX + "failed: rows differ after compaction (" + counted + " vs " + after + "); restored " + zip);
                return ROWS_DIFFER;
            }
            store.close();
            long seconds = Math.round((System.nanoTime() - started) / 1_000_000_000.0);
            out.println(String.format(Locale.ROOT, PREFIX + "done: %d -> %d bytes in %d s, %d entries", before, Files.size(file),
                seconds, counted));
            return DONE;
        } catch (IOException | RuntimeException e) {
            out.println(PREFIX + "failed: " + e.getMessage() + "; backup " + (zip == null ? "none" : zip));
            return FAILED;
        }
    }

    private Thread progressLines(PrintStream out, Path tempFile, long started) {
        Thread thread = new Thread(() -> {
            try {
                while (compacting) {
                    Thread.sleep(progressMillis);
                    if (!compacting) {
                        return;
                    }
                    long written = Files.exists(tempFile) ? Files.size(tempFile) : 0L;
                    out.println(String.format(Locale.ROOT, PREFIX + "compacting: %d MB written, %d s", written / 1_048_576L,
                        (System.nanoTime() - started) / 1_000_000_000L));
                }
            } catch (InterruptedException | IOException e) {
                // the compaction ended
            }
        }, "store-compaction-progress");
        thread.setDaemon(true);
        thread.start();
        return thread;
    }

    /**
     * Asks the run to stop: before the compaction step the run ends with {@link #CANCELLED} and deletes its backup, during the
     * step the process halts with that code (H2 swaps the file only at the end, so the old file stays whole).
     */
    public void cancel() {
        cancelled = true;
        if (compacting) {
            Runtime.getRuntime().halt(CANCELLED);
        }
    }
}
