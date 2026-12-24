package org.jawata.cpp;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Arrays;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;

/**
 * Sprint 35a M9 slice D1: the index progress a session tracks from clangd's background-indexing messages, over the replay
 * of the recorded exchange and over the stand-in clangd that sends no progress. No real clangd is started by this class.
 */
class ClangdIndexProgressTest {

    private static final String RECORDED = "/recorded/geometry-sample.exchange.jsonl";
    private static final Duration TEN_SECONDS = Duration.ofSeconds(10);

    private static String recordingText() {
        try (InputStream in = ClangdIndexProgressTest.class.getResourceAsStream(RECORDED)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("cannot read " + RECORDED + ": " + e.getMessage(), e);
        }
    }

    /** The recording text without the lines holding any of the fragments. */
    private static String without(String text, String... fragments) {
        return text.lines().filter(line -> Arrays.stream(fragments).noneMatch(line::contains))
            .collect(Collectors.joining("\n")) + "\n";
    }

    /** A session started over the replay, with its own project folder. */
    private static ClangdSession replaySession(ClangdReplayFolder replay) throws IOException {
        ClangdInstall install = ClangdInstall.find(replay.pathValue()).install();
        Path root = Files.createTempDirectory(Path.of("/tmp"), "jawata-progress-root-");
        return ClangdSession.start(install, root, root);
    }

    @Test
    void theFullRecordingEndsAtReady() throws IOException {
        ClangdReplayFolder replay = ClangdReplayFolder.of(recordingText());
        try {
            ClangdSession session = replaySession(replay);
            try {
                session.awaitProgress(p -> p.phase() == ClangdSession.IndexProgress.Phase.READY, TEN_SECONDS);
                assertEquals(ClangdSession.IndexProgress.READY, session.indexProgress());
            } finally {
                session.close();
            }
        } finally {
            replay.close();
        }
    }

    @Test
    void withoutTheEndLineTheLastReportIsTheStateFiveOfSix() throws IOException {
        ClangdReplayFolder replay = ClangdReplayFolder.of(without(recordingText(), "\"kind\": \"end\""));
        try {
            ClangdSession session = replaySession(replay);
            try {
                session.awaitProgress(p -> p.indexing() && p.done() == 5 && p.total() == 6, TEN_SECONDS);
                assertEquals(new ClangdSession.IndexProgress(ClangdSession.IndexProgress.Phase.INDEXING, 5, 6), session.indexProgress());
            } finally {
                session.close();
            }
        } finally {
            replay.close();
        }
    }

    @Test
    void withOnlyTheBeginLineTheStateIsIndexingWithoutACount() throws IOException {
        ClangdReplayFolder replay = ClangdReplayFolder.of(without(recordingText(), "\"kind\": \"report\"", "\"kind\": \"end\""));
        try {
            ClangdSession session = replaySession(replay);
            try {
                session.awaitProgress(ClangdSession.IndexProgress::indexing, TEN_SECONDS);
                assertEquals(new ClangdSession.IndexProgress(ClangdSession.IndexProgress.Phase.INDEXING, 0, -1), session.indexProgress());
            } finally {
                session.close();
            }
        } finally {
            replay.close();
        }
    }

    @Test
    void aClangdThatSendsNoProgressIsReadyAtOnce() throws IOException {
        ClangdStubFolder stub = ClangdStubFolder.make("Ubuntu clangd version 23.1.8 (stub)");
        Path root = Files.createTempDirectory(Path.of("/tmp"), "jawata-progress-stub-");
        ClangdSession session = ClangdSession.start(ClangdInstall.find(stub.pathValue()).install(), root, root);
        try {
            assertEquals(ClangdSession.IndexProgress.NOT_SEEN, session.indexProgress());
            assertEquals(false, session.indexProgress().indexing());
        } finally {
            session.close();
        }
    }
}
