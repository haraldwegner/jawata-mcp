package org.jawata.cpp;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.AccessDeniedException;
import java.nio.file.Files;
import java.nio.file.FileSystemException;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

final class SampleCopyDeleteTest {

    @TempDir
    Path temp;

    @Test
    void aPassThatFailsOnceThenDeletesReturnsAndRanTwice() throws IOException {
        Path root = Files.createDirectories(temp.resolve("copy"));
        SampleCopy copy = SampleCopy.at(root);
        AtomicInteger runs = new AtomicInteger();
        SampleCopy.Pass pass = r -> {
            if (runs.incrementAndGet() == 1) {
                throw new FileSystemException(r.toString(), null, "held by another process");
            }
            Files.deleteIfExists(r);
        };

        copy.delete(pass, 10_000);

        assertEquals(2, runs.get());
        assertFalse(Files.exists(root));
    }

    @Test
    void anUncheckedIOExceptionWrappingNoSuchFileOnceReturns() throws IOException {
        Path root = Files.createDirectories(temp.resolve("copy"));
        SampleCopy copy = SampleCopy.at(root);
        AtomicInteger runs = new AtomicInteger();
        SampleCopy.Pass pass = r -> {
            if (runs.incrementAndGet() == 1) {
                throw new UncheckedIOException(new NoSuchFileException(r.toString()));
            }
            Files.deleteIfExists(r);
        };

        assertDoesNotThrow(() -> copy.delete(pass, 10_000));

        assertEquals(2, runs.get());
        assertFalse(Files.exists(root));
    }

    @Test
    void aPassThatAlwaysFailsGivesUpAtTheBoundWithTheCannotRemoveSentence() throws IOException {
        Path root = Files.createDirectories(temp.resolve("copy"));
        SampleCopy copy = SampleCopy.at(root);
        long start = System.nanoTime();

        IllegalStateException failure = assertThrows(IllegalStateException.class,
                () -> copy.delete(r -> {
                    throw new AccessDeniedException(r.toString());
                }, 200));

        long elapsedMillis = (System.nanoTime() - start) / 1_000_000;
        assertTrue(failure.getMessage().startsWith("cannot remove "),
                "message was: " + failure.getMessage());
        assertTrue(elapsedMillis >= 200, "gave up after " + elapsedMillis + " ms, before the 200 ms bound");
        assertTrue(failure.getCause() instanceof AccessDeniedException,
                "cause was: " + failure.getCause());
    }

    @Test
    void aRealCopyFolderWithNestedFilesIsGoneAfterDelete() throws IOException {
        Path root = Files.createDirectories(temp.resolve("copy"));
        Files.createDirectories(root.resolve("build").resolve("nested"));
        Files.writeString(root.resolve("CMakeLists.txt"), "project(x)\n");
        Files.writeString(root.resolve("build").resolve("nested").resolve("a.txt"), "a");
        SampleCopy copy = SampleCopy.at(root);

        copy.delete();

        assertFalse(Files.exists(root));
    }

    @Test
    void aRootThatDoesNotExistReturnsAtOnce() {
        SampleCopy copy = SampleCopy.at(temp.resolve("absent"));

        assertDoesNotThrow(() -> copy.delete());
    }
}
