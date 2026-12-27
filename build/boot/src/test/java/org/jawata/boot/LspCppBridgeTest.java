package org.jawata.boot;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.PrintStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Sprint 35a S6: the launcher's --lsp-cpp flag reaches the engine's /lsp-cpp route, and --lsp keeps reaching /lsp. */
class LspCppBridgeTest {

    private static final String MESSAGE = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\",\"params\":{}}";

    private HttpServer server;
    private final List<String> seen = new CopyOnWriteArrayList<>();
    private final List<HttpExchange> openEvents = new CopyOnWriteArrayList<>();
    private String base;

    @BeforeEach
    void startStandIn() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            String method = exchange.getRequestMethod();
            String path = exchange.getRequestURI().getPath();
            seen.add(method + " " + path);
            exchange.getRequestBody().readAllBytes();
            if ("GET".equals(method) && path.endsWith("/events")) {
                // the event stream: answered 200 and held open, as the engine does, until the bridge's DELETE ends it
                exchange.sendResponseHeaders(200, 0);
                openEvents.add(exchange);
                return;
            }
            if ("DELETE".equals(method)) {
                for (HttpExchange events : openEvents) {
                    events.close();
                }
                openEvents.clear();
            }
            exchange.sendResponseHeaders(202, -1);
            exchange.close();
        });
        server.start();
        base = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterEach
    void stopStandIn() {
        server.stop(0);
    }

    @Test
    @DisplayName("S6 (a): Bridge.runLspCpp posts the framed message to /lsp-cpp and returns 0")
    void runLspCppPostsToTheLspCppRoute() throws IOException {
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        int code = Bridge.runLspCpp(new String[] {"--url", base}, new ByteArrayInputStream(framed()),
            new PrintStream(new ByteArrayOutputStream()), new PrintStream(err));

        assertEquals(0, code, "the exit code; stderr: " + err);
        assertTrue(seen.contains("POST /lsp-cpp"), "the message was not posted to /lsp-cpp: " + seen);
    }

    @Test
    @DisplayName("S6 (b): the launcher started with --lsp-cpp posts to /lsp-cpp and never to /lsp")
    void theLauncherWithLspCppReachesTheLspCppRouteOnly() throws Exception {
        runLauncher("--lsp-cpp");

        assertTrue(seen.contains("POST /lsp-cpp"), "the flag --lsp-cpp did not reach /lsp-cpp: " + seen);
        assertFalse(seen.contains("POST /lsp"), "the flag --lsp-cpp reached /lsp: " + seen);
    }

    @Test
    @DisplayName("S6 (c): the launcher started with --lsp still posts to /lsp and never to /lsp-cpp")
    void theLauncherWithLspStillReachesTheLspRouteOnly() throws Exception {
        runLauncher("--lsp");

        assertTrue(seen.contains("POST /lsp"), "the flag --lsp did not reach /lsp: " + seen);
        assertFalse(seen.contains("POST /lsp-cpp"), "the flag --lsp reached /lsp-cpp: " + seen);
    }

    /** Starts the launcher as the editor does, as a child java process of this test, feeds one framed message, and waits for its end. */
    private void runLauncher(String flag) throws Exception {
        String java = System.getProperty("java.home") + File.separator + "bin" + File.separator + "java";
        Process child = new ProcessBuilder(java, "-cp", System.getProperty("java.class.path"),
                "org.jawata.boot.JawataBoot", flag, "--url", base)
            .redirectOutput(ProcessBuilder.Redirect.DISCARD)
            .redirectError(ProcessBuilder.Redirect.DISCARD)
            .start();
        try (var stdin = child.getOutputStream()) {
            stdin.write(framed());
        }
        if (!child.waitFor(30, TimeUnit.SECONDS)) {
            child.destroy();
            child.waitFor();
            fail("the launcher did not end within 30 seconds after its stdin closed");
        }
    }

    private static byte[] framed() {
        byte[] body = MESSAGE.getBytes(StandardCharsets.UTF_8);
        byte[] header = ("Content-Length: " + body.length + "\r\n\r\n").getBytes(StandardCharsets.UTF_8);
        byte[] all = new byte[header.length + body.length];
        System.arraycopy(header, 0, all, 0, header.length);
        System.arraycopy(body, 0, all, header.length, body.length);
        return all;
    }
}
