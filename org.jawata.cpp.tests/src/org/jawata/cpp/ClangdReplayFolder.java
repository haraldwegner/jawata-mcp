package org.jawata.cpp;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * A folder under the host's temp folder holding a launcher named clangd that answers from a recorded exchange instead
 * of running clangd: --version with the recorded version, initialize with the recorded answer, every recorded request
 * with its recorded answer. {@link FakeClangdLauncher} writes the launcher (a clangd.cmd on Windows, a clangd script
 * elsewhere) and it runs the Java stand-in in its replay mode. Sprint 35a M9 slice A2.
 */
final class ClangdReplayFolder {

    private final Path folder;

    private ClangdReplayFolder(Path folder) {
        this.folder = folder;
    }

    /** Makes the folder with the replay clangd, which answers from the recording text given. */
    static ClangdReplayFolder of(String recordingText) {
        try {
            Path dir = Files.createTempDirectory("jawata-clangd-replay-").toRealPath();
            Files.writeString(dir.resolve("recording.jsonl"), recordingText);
            FakeClangdLauncher.write(dir, "replay");
            return new ClangdReplayFolder(dir);
        } catch (IOException e) {
            throw new IllegalStateException("cannot make the replay folder: " + e.getMessage(), e);
        }
    }

    /** The PATH value with the replay's folder first. */
    String pathValue() {
        return folder.toString() + File.pathSeparator + System.getenv("PATH");
    }

    /** Removes the folder. */
    void close() {
        if (!Files.exists(folder)) {
            return;
        }
        try (Stream<Path> walk = Files.walk(folder)) {
            List<Path> all = walk.sorted(Comparator.reverseOrder()).collect(Collectors.toList());
            for (Path p : all) {
                Files.deleteIfExists(p);
            }
        } catch (IOException e) {
            throw new IllegalStateException("cannot remove " + folder + ": " + e.getMessage(), e);
        }
    }
}
