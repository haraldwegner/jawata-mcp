package org.jawata.cpp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;

import org.junit.jupiter.api.Test;

/**
 * Sprint 35a C2fix-5 piece 9: the readiness a session answers, over a stand-in clangd that sends no progress, one that
 * indexes at 3 of 10, and one that ends its indexing after about half a second. No real clangd is started by this class.
 */
class ClangdReadinessTest {

    private static final String BOUND = "jawata.cpp.notBegunBoundMillis";

    /**
     * The Java stand-in clangd (FakeClangdLauncher, family ready), so the class runs where no python3 is, Windows
     * included. Mode "silent" sends no progress. Mode "indexing" answers initialized with a begin and a report of 3/10
     * and nothing more. Mode "ending" does the same, then sends the end after about 500 ms.
     */
    private static Path stub(String mode) throws IOException {
        Path dir = Files.createTempDirectory("jawata-readiness-stub-").toRealPath();
        return FakeClangdLauncher.write(dir, "ready:" + mode, "clangd version 23.1.8");
    }

    /** Starts a session on the stand-in launcher; the caller closes it. */
    private static ClangdSession start(Path launcher) throws IOException {
        Path root = Files.createTempDirectory("jawata-readiness-root-").toRealPath();
        return ClangdSession.start(new ClangdInstall(launcher, "23.1.8"), root, root);
    }

    private static final String NOT_BEGUN_SENTENCE = "C++ project has not begun indexing yet; ask again in a moment.";

    @Test
    void aSilentClangdYoungerThanTheBoundIsNotBegun() throws Exception {
        ClangdSession session = start(stub("silent"));
        try {
            ClangdSession.Readiness readiness = session.readiness();
            assertEquals(ClangdSession.Readiness.Phase.NOT_BEGUN, readiness.phase());
            assertEquals(NOT_BEGUN_SENTENCE, readiness.sentence());
        } finally {
            session.close();
        }
    }

    @Test
    void aSilentClangdOlderThanTheBoundIsReady() throws Exception {
        System.setProperty(BOUND, "300");
        try {
            ClangdSession session = start(stub("silent"));
            try {
                Thread.sleep(600);
                ClangdSession.Readiness readiness = session.readiness();
                assertEquals(ClangdSession.Readiness.Phase.READY, readiness.phase());
                assertEquals("", readiness.sentence());
            } finally {
                session.close();
            }
        } finally {
            System.clearProperty(BOUND);
        }
    }

    @Test
    void anIndexingClangdAnswersIndexingWithItsCount() throws Exception {
        ClangdSession session = start(stub("indexing"));
        try {
            session.awaitProgress(p -> p.indexing() && p.done() == 3, Duration.ofSeconds(10));
            ClangdSession.Readiness readiness = session.readiness();
            assertEquals(ClangdSession.Readiness.Phase.INDEXING, readiness.phase());
            assertEquals(3, readiness.done());
            assertEquals(10, readiness.total());
            assertEquals("C++ project is indexing, 3 of 10 files; ask again when it is done.", readiness.sentence());
        } finally {
            session.close();
        }
    }

    @Test
    void awaitReadyAnswersReadyAfterTheEnd() throws Exception {
        ClangdSession session = start(stub("ending"));
        try {
            ClangdSession.Readiness readiness = session.awaitReady(Duration.ofSeconds(5));
            assertEquals(ClangdSession.Readiness.Phase.READY, readiness.phase());
        } finally {
            session.close();
        }
    }

    @Test
    void awaitReadyOverASilentClangdEndsAtTheBoundNotTheWholeWait() throws Exception {
        System.setProperty(BOUND, "300");
        try {
            ClangdSession session = start(stub("silent"));
            try {
                long began = System.nanoTime();
                ClangdSession.Readiness readiness = session.awaitReady(Duration.ofSeconds(10));
                long elapsedMillis = Duration.ofNanos(System.nanoTime() - began).toMillis();
                assertEquals(ClangdSession.Readiness.Phase.READY, readiness.phase());
                assertTrue(elapsedMillis < 3000, "awaitReady answered in " + elapsedMillis + " ms, not within 3 s");
            } finally {
                session.close();
            }
        } finally {
            System.clearProperty(BOUND);
        }
    }

    @Test
    void awaitReadyOverAnIndexingClangdAnswersIndexingWhenItsBoundIsSpent() throws Exception {
        ClangdSession session = start(stub("indexing"));
        try {
            long began = System.nanoTime();
            ClangdSession.Readiness readiness = session.awaitReady(Duration.ofMillis(400));
            long elapsedMillis = Duration.ofNanos(System.nanoTime() - began).toMillis();
            assertEquals(ClangdSession.Readiness.Phase.INDEXING, readiness.phase());
            assertTrue(elapsedMillis >= 300 && elapsedMillis < 2000,
                "awaitReady answered after " + elapsedMillis + " ms, not after about 400 ms");
        } finally {
            session.close();
        }
    }
}
