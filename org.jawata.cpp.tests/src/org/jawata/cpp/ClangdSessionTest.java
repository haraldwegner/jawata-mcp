package org.jawata.cpp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Sprint 35a M8 slice B1: a ClangdSession starts clangd with the designed flags, initializes it, matches answers
 * by id, bounds a silent request, carries the end of stderr on a failed start, and closes through shutdown and exit.
 * The stand-in clangd is FakeClangd, started through FakeClangdLauncher in a fresh folder for each test.
 */
class ClangdSessionTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static ClangdInstall stub(String mode) throws IOException {
        Path dir = Files.createTempDirectory("jawata-clangd-session-").toRealPath();
        Path launcher = FakeClangdLauncher.write(dir, mode);
        assertTrue(launcher.toFile().canExecute(), "the stub is executable: " + launcher);
        return new ClangdInstall(launcher, "23.1.8");
    }

    private static Path folder() throws IOException {
        return Files.createTempDirectory("jawata-clangd-session-dir-").toRealPath();
    }

    private static List<JsonNode> received(Path dir) throws IOException {
        List<JsonNode> out = new ArrayList<>();
        Path log = dir.resolve("received.log");
        if (Files.exists(log)) {
            for (String line : Files.readAllLines(log)) {
                if (!line.isBlank()) {
                    out.add(MAPPER.readTree(line));
                }
            }
        }
        return out;
    }

    @Test
    void startRunsTheStubWithTheDesignedFlags() throws IOException {
        ClangdInstall install = stub("normal");
        Path dir = install.executable().getParent();
        Path cc = folder();
        ClangdSession session = ClangdSession.start(install, folder(), cc);
        try {
            assertEquals(List.of("--compile-commands-dir=" + cc.toString(), "--background-index", "--log=error",
                "--limit-results=0", "--limit-references=0"), Files.readAllLines(dir.resolve("argv.txt")),
                "the flags of the start");
        } finally {
            session.close();
        }
    }

    @Test
    void initializeComesFirstThenInitializedWithTheRootAndProgressCapability() throws IOException {
        ClangdInstall install = stub("normal");
        Path dir = install.executable().getParent();
        Path root = folder();
        ClangdSession session = ClangdSession.start(install, root, folder());
        try {
            session.close();
            List<JsonNode> got = received(dir);
            assertTrue(got.size() >= 2, "the stub received initialize and initialized: " + got.size());
            JsonNode init = got.get(0);
            assertEquals("initialize", init.get("method").asText(), "the first message is initialize");
            assertEquals(root.toUri().toString(), init.get("params").get("rootUri").asText(), "the root uri");
            assertTrue(init.get("params").get("capabilities").get("window").get("workDoneProgress").asBoolean(),
                "the work done progress capability");
            assertEquals("initialized", got.get(1).get("method").asText(), "the second message is initialized");
        } finally {
            session.close();
        }
    }

    @Test
    void resultsAreMatchedByIdNotByArrival() throws Exception {
        ClangdInstall install = stub("reverse");
        ClangdSession session = ClangdSession.start(install, folder(), folder());
        try {
            CompletableFuture<JsonNode> a = CompletableFuture.supplyAsync(
                () -> session.request("test/a", MAPPER.createObjectNode(), Duration.ofSeconds(10)));
            Thread.sleep(200);
            CompletableFuture<JsonNode> b = CompletableFuture.supplyAsync(
                () -> session.request("test/b", MAPPER.createObjectNode(), Duration.ofSeconds(10)));
            assertEquals("test/a", a.get(10, TimeUnit.SECONDS).get("echo").asText(), "the test/a sender gets its answer");
            assertEquals("test/b", b.get(10, TimeUnit.SECONDS).get("echo").asText(), "the test/b sender gets its answer");
        } finally {
            session.close();
        }
    }

    @Test
    void anUnansweredRequestFailsAtItsBound() throws IOException {
        ClangdInstall install = stub("silent");
        ClangdSession session = ClangdSession.start(install, folder(), folder());
        try {
            ClangdSession.Failure failure = assertThrows(ClangdSession.Failure.class,
                () -> session.request("test/silent", MAPPER.createObjectNode(), Duration.ofMillis(300)));
            assertTrue(failure.getMessage().contains("test/silent"), "the message names the method: " + failure.getMessage());
            assertTrue(failure.getMessage().contains("did not answer"), "the message says no answer: " + failure.getMessage());
            assertTrue(failure.getMessage().contains("300 ms"), "the message names the bound: " + failure.getMessage());
            JsonNode other = session.request("test/other", MAPPER.createObjectNode(), Duration.ofSeconds(10));
            assertEquals("test/other", other.get("echo").asText(), "a later request is still answered");
        } finally {
            session.close();
        }
    }

    @Test
    void aStartThatFailsCarriesTheEndOfStderr() throws IOException {
        ClangdInstall install = stub("noisy");
        ClangdSession.Failure failure = assertThrows(ClangdSession.Failure.class,
            () -> ClangdSession.start(install, folder(), folder()));
        assertTrue(failure.getMessage().contains("STUB-LAST-LINE"), "the message carries the last stderr line: " + failure.getMessage());
        assertTrue(failure.getMessage().length() < 10000, "the message is shorter than 10000 characters");
    }

    @Test
    void closeSendsShutdownThenExitAndTheProcessIsGone() throws IOException {
        ClangdInstall install = stub("normal");
        Path dir = install.executable().getParent();
        ClangdSession session = ClangdSession.start(install, folder(), folder());
        try {
            long pid = session.pid();
            session.close();
            session.close();
            List<JsonNode> got = received(dir);
            int n = got.size();
            assertTrue(n >= 2, "the stub received shutdown and exit");
            assertEquals("shutdown", got.get(n - 2).get("method").asText(), "shutdown comes second to last");
            assertEquals("exit", got.get(n - 1).get("method").asText(), "exit comes last");
            assertFalse(session.alive(), "the session is not alive after close");
            assertFalse(ProcessHandle.of(pid).map(ProcessHandle::isAlive).orElse(false), "the process is gone");
        } finally {
            session.close();
        }
    }

    @Test
    void aServerRequestIsAnsweredWithANullResult() throws Exception {
        ClangdInstall install = stub("chatty");
        Path dir = install.executable().getParent();
        ClangdSession session = ClangdSession.start(install, folder(), folder());
        try {
            session.request("test/after", MAPPER.createObjectNode(), Duration.ofSeconds(5));
            boolean answered = false;
            for (JsonNode message : received(dir)) {
                JsonNode id = message.get("id");
                if (id != null && "s1".equals(id.asText()) && message.get("method") == null
                    && message.has("result") && message.get("result").isNull()) {
                    answered = true;
                }
            }
            assertTrue(answered, "the server request s1 is answered with a null result and no method");
        } finally {
            session.close();
        }
    }

    @Test
    void aNotificationReachesTheListenerBeforeTheLaterAnswer() throws Exception {
        ClangdInstall install = stub("chatty");
        ClangdSession session = ClangdSession.start(install, folder(), folder());
        List<JsonNode> seen = new java.util.concurrent.CopyOnWriteArrayList<>();
        try {
            session.addNotificationListener(seen::add);
            session.request("test/after", MAPPER.createObjectNode(), Duration.ofSeconds(5));
            assertEquals(1, seen.size(), "the listener stored exactly one notification");
            assertEquals("$/progress", seen.get(0).get("method").asText(), "the notification's method");
            assertEquals("backgroundIndexProgress", seen.get(0).get("params").get("token").asText(),
                "the notification's token");
        } finally {
            session.close();
        }
    }

    @Test
    void aClangdThatIgnoresEveryEndingSignalIsDestroyedForcibly() throws IOException {
        ClangdInstall install = stub("deaf");
        ClangdSession session = ClangdSession.start(install, folder(), folder());
        long pid = session.pid();
        try {
            session.close(Duration.ofMillis(300));
            assertFalse(session.alive(), "the deaf clangd is gone after close");
        } finally {
            ProcessHandle.of(pid).ifPresent(ProcessHandle::destroyForcibly);
        }
    }
}
