package org.jawata.mcp.agent;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * The chat's one autocontinue state where the jawata hook inside the principal's brain can read it (D57 (m), his words 2026-11-17: "The button is
 * not wired"). The engine holds the state and switches it on the button and on a typed /autocontinue or /autocontinue-off; the hook runs inside the
 * brain's own process and cannot ask the engine, so the engine names this file to that process in {@link #VARIABLE} and writes {@code on} or
 * {@code off} into it on every change. The brain that created the file removes it when it closes.
 */
final class AutonomyFile implements AutoCloseable {

    /** The environment variable that names this file to the brain's process, and so to the hook inside it. */
    static final String VARIABLE = "JAWATA_AUTONOMY_FILE";

    private final Path path;

    private AutonomyFile(Path path) {
        this.path = path;
    }

    /** A new file in the temporary folder, holding {@code off}: nothing is granted until the person grants it. */
    static AutonomyFile create() throws IOException {
        AutonomyFile file = new AutonomyFile(Files.createTempFile("jawata-autonomy-", ".state"));
        // 28h-bugfixes 1b (H14's measurement, 2026-12-05): 85 of these files were left in the temporary folder, 84 by the test runs of 2026-12-03,
        // from brains nobody closed; whoever creates it removes it, so the engine's process takes it at its exit when no close did
        file.path.toFile().deleteOnExit();
        file.write(org.jawata.mcp.execution.Mode.SINGLE, "");
        return file;
    }

    /** The file's path, as the brain's process is told it. */
    Path path() {
        return path;
    }

    /**
     * Writes the file in one step: line 1 is {@code on} for Team and {@code off} for Single, ended by a newline; line 2 is the engine's {@code line},
     * with no newline after it, and a null or empty {@code line} leaves the one-line file. The hook reads line 1 as the state and shows the rest.
     * A write that fails leaves the last content written, which the hook then keeps reading.
     */
    void write(org.jawata.mcp.execution.Mode mode, String line) {
        try {
            // line 1 is the state with its newline; line 2 is the engine's line with nothing after it, and no line leaves the one-line file
            String state = (mode == org.jawata.mcp.execution.Mode.TEAM ? "on" : "off") + "\n";
            Files.writeString(path, line == null || line.isEmpty() ? state : state + line);
        } catch (IOException ignored) {
            // the hook keeps the last state it could read
        }
    }

    @Override
    public void close() {
        try {
            Files.deleteIfExists(path);
        } catch (IOException ignored) {
            // the temporary folder's own clean-up takes it
        }
    }
}
