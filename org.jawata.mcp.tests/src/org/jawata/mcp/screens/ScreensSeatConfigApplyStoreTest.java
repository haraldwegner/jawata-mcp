package org.jawata.mcp.screens;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.lang.reflect.Proxy;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import org.jawata.mcp.engine.EngineApi;
import org.jawata.mcp.engine.SeatSettings;
import org.jawata.mcp.engine.ToolCalls;
import org.jawata.mcp.engine.ToolNotFoundException;
import org.jawata.mcp.execution.SeatBrains;
import org.jawata.mcp.execution.SeatSettingsService;
import org.jawata.mcp.fixtures.TransportFixtures;
import org.jawata.mcp.models.CallerIdentity;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.mcp.transport.HttpTransport;
import org.jawata.spi.host.EngineSettings;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * The engine's seatConfigApply, asked through the screen's route (28l S6b, checkpoint C4 piece 2), replaces the stored seat choices in
 * the store the engine has open, not in a store of its own: the refused pair goes back on the events stream, and the choice it stored
 * reads back from the installed store. The test is written as ScreensRouteTest is written, but the seat settings are the real service
 * ({@link SeatSettingsService#forEngine}), so the production path that opens the store runs. Closes the ledger row 28l-s6-4.
 */
class ScreensSeatConfigApplyStoreTest {

    private static final HttpClient HTTP = HttpClient.newHttpClient();
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String KEY = "tok";

    /** The one call of this test: developer on claude-code with model x (stored), pm on codex (refused by the registry). */
    private static final String APPLY = "{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"seatConfigApply\",\"params\":{\"choices\":["
        + "{\"seat\":\"developer\",\"brain\":\"claude-code\",\"model\":\"x\"},"
        + "{\"seat\":\"pm\",\"brain\":\"codex\",\"model\":\"\"}]}}";

    /** A stand-in tool surface that answers nothing: the seat settings read the registry without a tool. */
    private static final class Silent implements ToolCalls {
        /**
         * Answers every call with a refusal, since the test calls no tool.
         *
         * @param name the tool name, not used
         * @param arguments the arguments, not used
         * @param caller the caller, not used
         * @return an error response
         * @throws ToolNotFoundException never, this stand-in answers every name
         */
        @Override
        public ToolResponse callTool(String name, JsonNode arguments, CallerIdentity caller) throws ToolNotFoundException {
            return ToolResponse.error("TEST", "not called", "the seat-choice call reads the registry without a tool");
        }

        /**
         * Lists no tool definitions.
         *
         * @return an empty list
         */
        @Override
        public List<Map<String, Object>> getToolDefinitions() {
            return List.of();
        }
    }

    /**
     * The engine stand-in: its seats are the given ones, its tools the given ones, and every other member answers null.
     *
     * @param seats the seat settings the engine answers the seat calls with
     * @param tools the tool surface the engine answers the tool calls with
     * @return the engine stand-in
     */
    private static EngineApi engine(SeatSettings seats, ToolCalls tools) {
        return (EngineApi) Proxy.newProxyInstance(EngineApi.class.getClassLoader(), new Class<?>[] {EngineApi.class},
            (proxy, method, args) -> "seats".equals(method.getName()) ? seats : "tools".equals(method.getName()) ? tools : null);
    }

    /**
     * Starts a plain listener with the screen's route mounted on it.
     *
     * @param face the screen's face to mount
     * @return the started transport; its actual port is the listener's
     * @throws Exception when the listener cannot start
     */
    private static HttpTransport listenOn(ScreensFace face) throws Exception {
        HttpTransport transport = new HttpTransport(TransportFixtures.plainEndpoint(0, "127.0.0.1", KEY), new TransportFixtures.RecordingLifecycle());
        transport.mount(face.path(), face.handler());
        TransportFixtures.runInBackground(transport);
        transport.getActualPort();
        return transport;
    }

    /**
     * Posts a body to the screen route of one connection.
     *
     * @param port the listener's port
     * @param conn the connection name
     * @param key the bearer key, or null for none
     * @param body the JSON-RPC body
     * @return the HTTP status the route answered
     * @throws Exception when the post fails
     */
    private static int post(int port, String conn, String key, String body) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/screens?conn=" + conn))
            .POST(HttpRequest.BodyPublishers.ofString(body));
        if (key != null) {
            request.header("Authorization", "Bearer " + key);
        }
        return HTTP.send(request.build(), HttpResponse.BodyHandlers.discarding()).statusCode();
    }

    /**
     * Opens the events stream of one connection and collects each message it sends.
     *
     * @param port the listener's port
     * @param conn the connection name
     * @return the queue the messages arrive in, as parsed JSON
     */
    private static BlockingQueue<JsonNode> stream(int port, String conn) {
        BlockingQueue<JsonNode> messages = new LinkedBlockingQueue<>();
        Thread reader = new Thread(() -> {
            try {
                HttpRequest events = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/screens/events?conn=" + conn))
                    .header("Authorization", "Bearer " + KEY).GET().build();
                HTTP.send(events, HttpResponse.BodyHandlers.ofLines()).body().forEach(line -> {
                    if (line.startsWith("data: ")) {
                        try {
                            messages.add(JSON.readTree(line.substring("data: ".length())));
                        } catch (Exception e) {
                            throw new IllegalStateException(e);
                        }
                    }
                });
            } catch (Exception ignored) {
                // a stream the resident closed ends here either way
            }
        }, "screens-test-stream-" + conn);
        reader.setDaemon(true);
        reader.start();
        return messages;
    }

    /**
     * Deletes a folder and everything in it, when it exists.
     *
     * @param root the folder to delete
     * @throws IOException when a file cannot be listed
     */
    private static void deleteTree(Path root) throws IOException {
        if (!Files.exists(root)) {
            return;
        }
        try (Stream<Path> paths = Files.walk(root)) {
            paths.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
        }
    }

    /**
     * The seatConfigApply call through the screen's route: the stored choice for developer, the refused pair for pm, read back from the
     * installed store, and the scratch folder and the installed store gone afterwards.
     *
     * @throws Exception when the listener, the stream or the store fails
     */
    @Test
    @DisplayName("seatConfigApply through the screen stores the choices in the installed store and answers the refused pair")
    void seatConfigApplyStoresInTheInstalledStore() throws Exception {
        Path folder = Files.createTempDirectory("c4-seat-store-");
        Map<String, String> stored = new HashMap<>();
        stored.put("jawata.agent.hireBrains", "{\"cursor\":{\"model\":\"m\"},\"claude-code\":{\"model\":\"h\"}}");
        EngineSettings settings = key -> Optional.ofNullable(stored.get(key));
        SeatSettings seats = SeatSettingsService.forEngine(settings, new Silent());
        ScreensFace face = new ScreensFace();
        face.attach(engine(seats, new Silent()));
        HttpTransport transport = listenOn(face);
        SeatBrains.Store store = SeatBrains.install(folder.resolve("choices"));
        try {
            int port = transport.getActualPort();
            BlockingQueue<JsonNode> answers = stream(port, "c1");
            assertEquals(202, post(port, "c1", KEY, APPLY));

            JsonNode answer = answers.poll(30, TimeUnit.SECONDS);
            assertTrue(answer != null, "no answer reached the stream");
            List<String> refusedSeats = new ArrayList<>();
            for (JsonNode row : answer.path("result").path("refused")) {
                refusedSeats.add(row.path("seat").asText());
            }
            assertEquals(List.of("pm"), refusedSeats, () -> "the refused pair is the seat pm and nothing else; the answer was " + answer);
            assertEquals("developer=claude-code/x", store.text(), "the stored choice reads back from the installed store");
            assertFalse(store.text().contains("pm"), "the seat pm is not stored");
        } finally {
            transport.close();
            SeatBrains.uninstall();
            deleteTree(folder);
        }
        assertFalse(Files.exists(folder), "the scratch folder is removed after the test");
        assertTrue(SeatBrains.installed().isEmpty(), "no store is installed after the test");
    }
}
