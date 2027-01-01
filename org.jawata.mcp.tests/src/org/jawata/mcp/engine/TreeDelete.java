package org.jawata.mcp.engine;

import java.io.IOException;
import java.nio.file.FileSystemException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.stream.Stream;

/**
 * Deletes a test's temporary tree while the clangd child may still write its index files into it (cause F of
 * fix-windows-4): one pass that fails with a file-system error is run again until the bound passes.
 */
final class TreeDelete {

    private TreeDelete() {
    }

    /** One walk-and-delete pass over the tree, bottom-up. */
    @FunctionalInterface
    interface Pass {
        void run(Path root) throws IOException;
    }

    /** Deletes the tree with the real walk-and-delete pass, retried for up to 10 seconds. */
    static void delete(Path root) throws IOException {
        delete(root, TreeDelete::deleteBottomUp, 10_000);
    }

    /**
     * Runs {@code pass} over {@code root}; a file-system failure is retried every 50 ms while the root still exists and
     * {@code boundMillis} has not passed. When the root is gone the tree is deleted; when the bound passes with the root
     * still there, the last failure is thrown.
     */
    static void delete(Path root, Pass pass, long boundMillis) throws IOException {
        if (!Files.exists(root)) {
            return;
        }
        long deadline = System.nanoTime() + boundMillis * 1_000_000L;
        while (true) {
            try {
                pass.run(root);
                return;
            } catch (FileSystemException | java.io.UncheckedIOException failure) {
                if (!Files.exists(root)) {
                    return;
                }
                if (System.nanoTime() >= deadline) {
                    throw failure;
                }
                try {
                    Thread.sleep(50);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw failure;
                }
            }
        }
    }

    private static void deleteBottomUp(Path root) throws IOException {
        try (Stream<Path> walk = Files.walk(root)) {
            for (Path path : walk.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(path);
            }
        }
    }
}
