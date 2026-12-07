package org.jawata.mcp.agent;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Collectors;

import org.jawata.mcp.execution.HireRegistry;

/**
 * What running hires hold, where the jawata hook inside the principal's brain can read it (28hb-85, K28). With autocontinue off main changes
 * code itself, with its brain's own editor, and a hire started before the switch may still be running: the two would write one file and undo
 * each other. The hook runs inside the brain's own process and decides a write before it happens, so the engine names this file to that process
 * in {@link #VARIABLE} and rewrites it each time a running hire takes, widens or gives up a claim. One line for each held file or folder: its
 * path in the form the registry compares paths in, a tab, and the holder. The brain that created the file removes it when it closes.
 */
final class HeldFilesFile implements AutoCloseable {

    /** The environment variable that names this file to the brain's process, and so to the hook inside it. */
    static final String VARIABLE = "JAWATA_HELD_FILES";

    private final Path path;
    private final HireRegistry hires;
    private final Runnable unwatch;

    private HeldFilesFile(Path path, HireRegistry hires) {
        this.path = path;
        this.hires = hires;
        this.unwatch = hires.watchClaims(this::write);
    }

    /** A new file in the temporary folder that lists what the running hires of this registry hold, and follows them from now on. */
    static HeldFilesFile following(HireRegistry hires) throws IOException {
        Path created = Files.createTempFile("jawata-held-", ".list");
        // whoever creates it removes it: the engine's process takes it at its exit when no close did
        created.toFile().deleteOnExit();
        HeldFilesFile file = new HeldFilesFile(created, hires);
        file.write();
        return file;
    }

    /** The file's path, as the brain's process is told it. */
    Path path() {
        return path;
    }

    /** Writes what is held now; a write that fails leaves the last list written, which the hook then keeps reading. */
    private synchronized void write() {
        String lines = hires.heldByRunningHires().stream().map(held -> held.path() + "\t" + held.holder()).collect(Collectors.joining("\n"));
        try {
            Files.writeString(path, lines);
        } catch (IOException ignored) {
            // the hook keeps the last list it could read
        }
    }

    @Override
    public void close() {
        unwatch.run();
        try {
            Files.deleteIfExists(path);
        } catch (IOException ignored) {
            // the temporary folder's own clean-up takes it
        }
    }
}
