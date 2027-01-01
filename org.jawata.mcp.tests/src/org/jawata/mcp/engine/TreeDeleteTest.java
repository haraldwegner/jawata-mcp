package org.jawata.mcp.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.FileSystemException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class TreeDeleteTest {

    @TempDir
    Path temp;

    @Test
    void aPassThatFailsOnceThenDeletesLetsDeleteReturnWithTheTreeGone() throws IOException {
        Path root = tree("a/b.txt");
        AtomicInteger calls = new AtomicInteger();
        TreeDelete.Pass pass = r -> {
            if (calls.incrementAndGet() == 1) {
                throw new FileSystemException(r.toString(), null, "held");
            }
            deleteBottomUp(r);
        };

        TreeDelete.delete(root, pass, 10_000);

        assertEquals(2, calls.get(), "the pass ran twice");
        assertFalse(Files.exists(root), "the tree is gone");
    }

    @Test
    void aPassThatWrapsANoSuchFileOnceThenDeletesLetsDeleteReturn() throws IOException {
        Path root = tree("x.txt");
        AtomicInteger calls = new AtomicInteger();
        TreeDelete.Pass pass = r -> {
            if (calls.incrementAndGet() == 1) {
                throw new UncheckedIOException(new NoSuchFileException(r.toString()));
            }
            deleteBottomUp(r);
        };

        TreeDelete.delete(root, pass, 10_000);

        assertFalse(Files.exists(root), "the tree is gone after the second pass");
    }

    @Test
    void aPassThatAlwaysFailsThrowsTheLastExceptionAfterTheBoundAndLeavesTheTree() throws IOException {
        Path root = tree("keep.txt");
        TreeDelete.Pass pass = r -> {
            throw new FileSystemException(r.toString(), null, "always");
        };

        long started = System.nanoTime();
        FileSystemException thrown = assertThrows(FileSystemException.class, () -> TreeDelete.delete(root, pass, 200));
        long elapsedMillis = (System.nanoTime() - started) / 1_000_000;

        assertEquals("always", thrown.getReason(), "the last exception is the one thrown");
        assertTrue(elapsedMillis >= 200, "delete waited at least the bound, was " + elapsedMillis + " ms");
        assertTrue(Files.exists(root), "the tree is untouched");
    }

    @Test
    void theRealPassDeletesANestedTree() throws IOException {
        Path root = tree("one/two/three.txt", "one/four.txt", "five.txt");

        TreeDelete.delete(root);

        assertFalse(Files.exists(root), "the tree is gone after delete(root)");
    }

    @Test
    void aRootThatDoesNotExistReturnsAtOnceWithoutError() throws IOException {
        Path missing = temp.resolve("never-created");

        TreeDelete.delete(missing);

        assertFalse(Files.exists(missing));
    }

    private Path tree(String... relatives) throws IOException {
        Path root = temp.resolve("tree");
        for (String relative : relatives) {
            Path file = root.resolve(relative);
            Files.createDirectories(file.getParent());
            Files.writeString(file, "x");
        }
        return root;
    }

    private static void deleteBottomUp(Path root) throws IOException {
        try (Stream<Path> walk = Files.walk(root)) {
            for (Path path : walk.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(path);
            }
        }
    }
}
