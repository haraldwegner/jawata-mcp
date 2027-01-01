package org.jawata.cpp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * The launcher that starts the Java stand-in clangd: it is executable on this host, it answers
 * initialize, its .cmd and POSIX texts are exact, and it hands its mode to the program.
 */
class FakeClangdLauncherTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static final String INITIALIZED =
        "{\"jsonrpc\":\"2.0\",\"method\":\"initialized\",\"params\":{}}";

    private static final String INITIALIZE =
        "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\",\"params\":{}}";

    @Test
    void theLauncherOnThisHostIsExecutableAndAnswersInitialize(@TempDir Path dir) throws Exception {
        Path launcher = FakeClangdLauncher.write(dir, "plain");
        assertTrue(launcher.toFile().canExecute(), "the launcher is executable: " + launcher);
        Path out = dir.resolve("stdout.txt");
        Process process = new ProcessBuilder(launcher.toString())
            .redirectOutput(out.toFile())
            .redirectError(ProcessBuilder.Redirect.DISCARD)
            .start();
        send(process, INITIALIZE);
        assertEquals(0, process.waitFor());
        String body = replyBody(Files.readString(out, StandardCharsets.UTF_8));
        assertEquals("clangd", MAPPER.readTree(body).path("result").path("serverInfo").path("name").asText());
    }

    @Test
    void theWindowsLauncherTextForAJavaPathWithSpacesIsExact() {
        String text = FakeClangdLauncher.windowsText(
            "C:\\Program Files\\Java\\bin\\java.exe", "C:\\clangd\\FakeClangd.java", "C:\\here", "chatty");
        assertEquals("@echo off\r\n"
            + "\"C:\\Program Files\\Java\\bin\\java.exe\" -Djawata.fake.here=\"C:\\here\" \"C:\\clangd\\FakeClangd.java\""
            + " chatty %*\r\n", text);
    }

    @Test
    void thePosixLauncherTextForAJavaPathWithSpacesIsExact() {
        String text = FakeClangdLauncher.posixText(
            "/opt/java space/bin/java", "/clangd/FakeClangd.java", "/here", "deaf");
        assertEquals("#!/bin/sh\n"
            + "exec \"/opt/java space/bin/java\" -Djawata.fake.here=\"/here\" \"/clangd/FakeClangd.java\""
            + " deaf \"$@\"\n", text);
    }

    @Test
    void theLauncherPassesItsModeToTheProgram(@TempDir Path dir) throws Exception {
        Path launcher = FakeClangdLauncher.write(dir, "noisy");
        Path err = dir.resolve("stderr.txt");
        Process process = new ProcessBuilder(launcher.toString())
            .redirectOutput(ProcessBuilder.Redirect.DISCARD)
            .redirectError(err.toFile())
            .start();
        send(process, INITIALIZE);
        assertEquals(3, process.waitFor(), "mode noisy ends initialize with exit code 3");
        List<String> lines = Files.readAllLines(err, StandardCharsets.UTF_8);
        assertEquals("STUB-LAST-LINE", lines.get(lines.size() - 1));
    }

    @Test
    void theWindowsLauncherTextForTheStubModeHandsOverTheVersionLine() {
        String text = FakeClangdLauncher.windowsText(
            "C:\\Program Files\\Java\\bin\\java.exe", "C:\\clangd\\FakeClangd.java", "C:\\here", "stub",
            "clangd version 23.1.8");
        assertEquals("@echo off\r\n"
            + "\"C:\\Program Files\\Java\\bin\\java.exe\" -Djawata.fake.here=\"C:\\here\""
            + " -Djawata.fake.version=\"clangd version 23.1.8\" \"C:\\clangd\\FakeClangd.java\""
            + " stub %*\r\n", text);
    }

    @Test
    void theStubFolderLauncherAnswersVersionWithTheGivenLine() throws Exception {
        ClangdStubFolder stub = ClangdStubFolder.make("clangd version 23.1.8");
        Path out = stub.folder().resolve("version-out.txt");
        Process process = new ProcessBuilder(launcherIn(stub.folder()).toString(), "--version")
            .redirectOutput(out.toFile())
            .redirectError(ProcessBuilder.Redirect.DISCARD)
            .start();
        process.getOutputStream().close();
        assertEquals(0, process.waitFor());
        assertEquals("clangd version 23.1.8", Files.readString(out, StandardCharsets.UTF_8).strip());
    }

    @Test
    void theStubFolderLauncherAnswersInitializeAndShutdown() throws Exception {
        ClangdStubFolder stub = ClangdStubFolder.make("clangd version 23.1.8");
        Path out = stub.folder().resolve("framed-out.txt");
        Process process = new ProcessBuilder(launcherIn(stub.folder()).toString())
            .redirectOutput(out.toFile())
            .redirectError(ProcessBuilder.Redirect.DISCARD)
            .start();
        sendAll(process, INITIALIZE,
            "{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"shutdown\"}",
            "{\"jsonrpc\":\"2.0\",\"method\":\"exit\"}");
        assertEquals(0, process.waitFor());
        List<JsonNode> replies = repliesIn(out);
        assertEquals(2, replies.size(), "an answer to initialize and one to shutdown: " + replies);
        assertEquals("clangd", replies.get(0).path("result").path("serverInfo").path("name").asText());
        assertEquals(2, replies.get(1).path("id").asInt());
        assertTrue(replies.get(1).get("result").isNull(), "the shutdown answer is null: " + replies.get(1));
        assertEquals(List.of("initialize", "shutdown", "exit"), stub.received());
        assertEquals(1, stub.launches());
    }

    @Test
    void aRootWithBackslashesIsReplayedByteForByte() throws Exception {
        ClangdReplayFolder replay = ClangdReplayFolder.of(
            "{\"dir\":\"c2s\",\"msg\":{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\",\"params\":{\"rootUri\":\"file://${ROOT}\"}}}\n"
            + "{\"dir\":\"s2c\",\"msg\":{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":{\"capabilities\":{}}}}\n"
            + "{\"dir\":\"c2s\",\"msg\":{\"jsonrpc\":\"2.0\",\"method\":\"initialized\",\"params\":{}}}\n"
            + "{\"dir\":\"c2s\",\"msg\":{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"textDocument/hover\",\"params\":{\"uri\":\"file://${ROOT}/x.cpp\"}}}\n"
            + "{\"dir\":\"s2c\",\"msg\":{\"jsonrpc\":\"2.0\",\"id\":2,\"result\":{\"contents\":\"${ROOT}/x.cpp\"}}}\n");
        try {
            Path folder = Path.of(replay.pathValue().split(File.pathSeparator, 2)[0]);
            Path launcher = launcherIn(folder);
            Path out = folder.resolve("framed-out.txt");
            Process process = new ProcessBuilder(launcher.toString())
                .redirectOutput(out.toFile())
                .redirectError(ProcessBuilder.Redirect.DISCARD)
                .start();
            sendAll(process,
                "{\"jsonrpc\":\"2.0\",\"id\":7,\"method\":\"initialize\",\"params\":{\"rootUri\":\"file:///tmp/a\\\\Users\\\\b\"}}",
                "{\"jsonrpc\":\"2.0\",\"method\":\"initialized\",\"params\":{}}",
                "{\"jsonrpc\":\"2.0\",\"id\":8,\"method\":\"textDocument/hover\",\"params\":{\"uri\":\"file:///tmp/a\\\\Users\\\\b/x.cpp\"}}");
            assertEquals(0, process.waitFor());
            List<JsonNode> replies = repliesIn(out);
            assertEquals(2, replies.size(), "initialize and hover: " + replies);
            assertEquals(8, replies.get(1).path("id").asInt());
            assertEquals("/tmp/a\\Users\\b/x.cpp", replies.get(1).path("result").path("contents").asText());
        } finally {
            replay.close();
        }
    }

    @Test
    void theReplayLauncherReplaysARecording() throws Exception {
        ClangdReplayFolder replay = ClangdReplayFolder.of(
            "{\"dir\":\"c2s\",\"msg\":{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\",\"params\":{\"rootUri\":\"file:///r\"}}}\n"
            + "{\"dir\":\"s2c\",\"msg\":{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":{\"capabilities\":{},"
            + "\"serverInfo\":{\"name\":\"clangd\",\"version\":\"clangd version 23.1.8\"}}}}\n"
            + "{\"dir\":\"c2s\",\"msg\":{\"jsonrpc\":\"2.0\",\"method\":\"initialized\",\"params\":{}}}\n"
            + "{\"dir\":\"c2s\",\"msg\":{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"textDocument/hover\",\"params\":{\"x\":1}}}\n"
            + "{\"dir\":\"s2c\",\"msg\":{\"jsonrpc\":\"2.0\",\"id\":2,\"result\":{\"contents\":\"hello\"}}}\n");
        try {
            Path folder = Path.of(replay.pathValue().split(File.pathSeparator, 2)[0]);
            Path launcher = launcherIn(folder);
            Path versionOut = folder.resolve("version-out.txt");
            Process version = new ProcessBuilder(launcher.toString(), "--version")
                .redirectOutput(versionOut.toFile())
                .redirectError(ProcessBuilder.Redirect.DISCARD)
                .start();
            version.getOutputStream().close();
            assertEquals(0, version.waitFor());
            assertEquals("clangd version 23.1.8", Files.readString(versionOut, StandardCharsets.UTF_8).strip());
            Path out = folder.resolve("framed-out.txt");
            Process process = new ProcessBuilder(launcher.toString())
                .redirectOutput(out.toFile())
                .redirectError(ProcessBuilder.Redirect.DISCARD)
                .start();
            sendAll(process,
                "{\"jsonrpc\":\"2.0\",\"id\":7,\"method\":\"initialize\",\"params\":{\"rootUri\":\"file:///work/p\"}}",
                "{\"jsonrpc\":\"2.0\",\"method\":\"initialized\",\"params\":{}}",
                "{\"jsonrpc\":\"2.0\",\"id\":8,\"method\":\"textDocument/hover\",\"params\":{\"x\":1}}",
                "{\"jsonrpc\":\"2.0\",\"id\":9,\"method\":\"textDocument/definition\",\"params\":{\"x\":1}}");
            assertEquals(0, process.waitFor());
            List<JsonNode> replies = repliesIn(out);
            assertEquals(3, replies.size(), "initialize, hover and the unrecorded request: " + replies);
            assertEquals(7, replies.get(0).path("id").asInt());
            assertEquals("clangd version 23.1.8",
                replies.get(0).path("result").path("serverInfo").path("version").asText());
            assertEquals(8, replies.get(1).path("id").asInt());
            assertEquals("hello", replies.get(1).path("result").path("contents").asText());
            assertEquals(9, replies.get(2).path("id").asInt());
            assertEquals("unrecorded request: textDocument/definition",
                replies.get(2).path("error").path("message").asText());
        } finally {
            replay.close();
        }
    }

    @Test
    void theHeldModePublishesEveryOpenAndChangeAndLinksTheReport(@TempDir Path dir) throws Exception {
        Path launcher = FakeClangdLauncher.write(dir, "held");
        Path out = dir.resolve("held-out.txt");
        Process process = new ProcessBuilder(launcher.toString())
            .redirectOutput(out.toFile())
            .redirectError(ProcessBuilder.Redirect.DISCARD)
            .start();
        String circle = "file:///w/src/circle.cpp";
        sendAll(process, INITIALIZE, openOf(circle, 1), openOf(circle, 2), changeOf(circle, 3),
            linkOf(4, "file:///w/src/report.cpp"), linkOf(5, circle));
        assertEquals(0, process.waitFor());
        List<JsonNode> replies = repliesIn(out);
        assertEquals(6, replies.size(), "initialize, three publishes and two links: " + replies);
        assertEquals(1, replies.get(0).path("id").asInt());
        assertPublish(replies.get(1), circle, 1);
        assertPublish(replies.get(2), circle, 2);
        assertPublish(replies.get(3), circle, 3);
        assertEquals(4, replies.get(4).path("id").asInt());
        assertEquals("file:///w/include/geometry/util.hpp",
            replies.get(4).path("result").get(0).path("target").asText());
        assertEquals(5, replies.get(5).path("id").asInt());
        assertEquals(0, replies.get(5).path("result").size(), "circle.cpp has no link: " + replies.get(5));
        List<String> lines = Files.readAllLines(dir.resolve("received.log"), StandardCharsets.UTF_8);
        assertEquals(6, lines.size(), "one line per message received");
        for (String line : lines) {
            assertEquals(-1, line.indexOf(' '), "a compact JSON line: " + line);
            MAPPER.readTree(line);
        }
        assertEquals("initialize", MAPPER.readTree(lines.get(0)).path("method").asText());
    }

    private static String openOf(String uri, int version) {
        return "{\"jsonrpc\":\"2.0\",\"method\":\"textDocument/didOpen\",\"params\":{\"textDocument\":{\"uri\":\""
            + uri + "\",\"languageId\":\"cpp\",\"version\":" + version + ",\"text\":\"x\"}}}";
    }

    private static String changeOf(String uri, int version) {
        return "{\"jsonrpc\":\"2.0\",\"method\":\"textDocument/didChange\",\"params\":{\"textDocument\":{\"uri\":\""
            + uri + "\",\"version\":" + version + "},\"contentChanges\":[]}}";
    }

    private static String linkOf(int id, String uri) {
        return "{\"jsonrpc\":\"2.0\",\"id\":" + id + ",\"method\":\"textDocument/documentLink\",\"params\":{\"textDocument\":{\"uri\":\""
            + uri + "\"}}}";
    }

    private static void assertPublish(JsonNode reply, String uri, int version) {
        assertEquals("textDocument/publishDiagnostics", reply.path("method").asText(), "a publish: " + reply);
        assertEquals(uri, reply.path("params").path("uri").asText());
        assertEquals(version, reply.path("params").path("version").asInt());
        assertEquals(0, reply.path("params").path("diagnostics").size(), "an empty list: " + reply);
    }

    @Test
    void theIndexingLateModeSendsTheBeginAtOnceAndTheCountAboutSixHundredMsLater(@TempDir Path dir) throws Exception {
        Path launcher = FakeClangdLauncher.write(dir, "ready:indexing-late");
        Process process = new ProcessBuilder(launcher.toString())
            .redirectError(ProcessBuilder.Redirect.DISCARD)
            .start();
        frame(process.getOutputStream(), INITIALIZE);
        frame(process.getOutputStream(), INITIALIZED);
        process.getOutputStream().close();
        java.io.InputStream out = process.getInputStream();
        nextBody(out);
        String begin = nextBody(out);
        long begun = System.nanoTime();
        String report = nextBody(out);
        long reported = System.nanoTime();
        assertTrue(begin.contains("begin"), "the begin comes first: " + begin);
        assertTrue(report.contains("3/10"), "then the 3 of 10 report: " + report);
        assertTrue(reported - begun >= 400_000_000L, "the report comes no earlier than about 400 ms after the begin");
    }

    private static void frame(java.io.OutputStream to, String json) throws IOException {
        byte[] body = json.getBytes(StandardCharsets.UTF_8);
        to.write(("Content-Length: " + body.length + "\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
        to.write(body);
        to.flush();
    }

    /** The next framed message the program writes, its body as text; fails when the program has ended. */
    private static String nextBody(java.io.InputStream from) throws IOException {
        int length = -1;
        StringBuilder line = new StringBuilder();
        while (true) {
            int c = from.read();
            if (c < 0) {
                throw new IOException("the stand-in ended before the next message");
            }
            if (c == '\n') {
                String text = line.toString().trim();
                if (text.isEmpty()) {
                    break;
                }
                if (text.startsWith("Content-Length: ")) {
                    length = Integer.parseInt(text.substring("Content-Length: ".length()));
                }
                line.setLength(0);
            } else if (c != '\r') {
                line.append((char) c);
            }
        }
        return new String(from.readNBytes(length), StandardCharsets.UTF_8);
    }

    /** The launcher a folder holds: the clangd.cmd of a Windows host, the clangd script elsewhere. */
    private static Path launcherIn(Path folder) {
        Path cmd = folder.resolve("clangd.cmd");
        return Files.exists(cmd) ? cmd : folder.resolve("clangd");
    }

    /** Frames each message, writes them in order and closes the input. */
    private static void sendAll(Process process, String... messages) throws IOException {
        for (String json : messages) {
            byte[] body = json.getBytes(StandardCharsets.UTF_8);
            process.getOutputStream().write(("Content-Length: " + body.length + "\r\n\r\n")
                .getBytes(StandardCharsets.US_ASCII));
            process.getOutputStream().write(body);
        }
        process.getOutputStream().close();
    }

    /** The framed messages the file holds, parsed, in order. */
    private static List<JsonNode> repliesIn(Path out) throws IOException {
        String framed = Files.readString(out, StandardCharsets.UTF_8);
        List<JsonNode> replies = new ArrayList<>();
        int at = 0;
        while (framed.indexOf("Content-Length: ", at) >= 0) {
            int lengthAt = framed.indexOf("Content-Length: ", at) + "Content-Length: ".length();
            int lineEnd = framed.indexOf("\r\n", lengthAt);
            int length = Integer.parseInt(framed.substring(lengthAt, lineEnd));
            int bodyAt = lineEnd + 4;
            replies.add(MAPPER.readTree(framed.substring(bodyAt, bodyAt + length)));
            at = bodyAt + length;
        }
        return replies;
    }

    private static void send(Process process, String json) throws IOException {
        byte[] body = json.getBytes(StandardCharsets.UTF_8);
        process.getOutputStream().write(("Content-Length: " + body.length + "\r\n\r\n")
            .getBytes(StandardCharsets.US_ASCII));
        process.getOutputStream().write(body);
        process.getOutputStream().close();
    }

    private static String replyBody(String framed) {
        return framed.substring(framed.indexOf("\r\n\r\n") + 4);
    }
}
