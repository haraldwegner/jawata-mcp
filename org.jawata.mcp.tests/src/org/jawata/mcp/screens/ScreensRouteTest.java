package org.jawata.mcp.screens;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import org.jawata.mcp.engine.EngineApi;
import org.jawata.mcp.engine.SeatSettings;
import org.jawata.mcp.engine.ToolCalls;
import org.jawata.mcp.engine.ToolNotFoundException;
import org.jawata.mcp.fixtures.TransportFixtures;
import org.jawata.mcp.models.CallerIdentity;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.mcp.transport.HttpTransport;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * The screen answers on the engine's listener (28l S6b): a POST of a screen call with the listener's key is answered on the connection's
 * events stream with the answer {@link ScreenAnswers} gives, and a refused or failing call is answered with a JSON-RPC error. Written as
 * the language server's route test is written.
 */
class ScreensRouteTest {

    private static final HttpClient HTTP = HttpClient.newHttpClient();
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String KEY = "tok";

    /** A stand-in tool surface that answers nothing: the seats call reads the seat settings without a tool. */
    private static final class Silent implements ToolCalls {
        @Override
        public ToolResponse callTool(String name, JsonNode arguments, CallerIdentity caller) throws ToolNotFoundException {
            return ToolResponse.error("TEST", "not called", "the seats call is read without a tool");
        }

        @Override
        public List<Map<String, Object>> getToolDefinitions() {
            return List.of();
        }
    }

    /**
     * A stand-in seat settings whose one-argument read answers one refused seat file, or throws the failure's message when one is given.
     *
     * @param failure the message the read throws, or null for the answer
     * @return the stand-in seat settings
     */
    private static SeatSettings seats(String failure) {
        InvocationHandler handler = (proxy, method, args) -> {
            if ("seats".equals(method.getName()) && method.getParameterCount() == 1) {
                if (failure != null) {
                    throw new IllegalStateException(failure);
                }
                return new SeatSettings.View(List.of(), List.of("stand-in seat file refused"), List.of());
            }
            throw new UnsupportedOperationException(method.getName());
        };
        return (SeatSettings) Proxy.newProxyInstance(SeatSettings.class.getClassLoader(), new Class<?>[] {SeatSettings.class}, handler);
    }

    /** The engine stand-in: its seats and its tools are the given ones, and everything else answers null. */
    private static EngineApi engine(SeatSettings seats, ToolCalls tools) {
        return (EngineApi) Proxy.newProxyInstance(EngineApi.class.getClassLoader(), new Class<?>[] {EngineApi.class},
            (proxy, method, args) -> "seats".equals(method.getName()) ? seats : "tools".equals(method.getName()) ? tools : null);
    }

    private static HttpTransport listenOn(ScreensFace face) throws Exception {
        HttpTransport transport = new HttpTransport(TransportFixtures.plainEndpoint(0, "127.0.0.1", KEY), new TransportFixtures.RecordingLifecycle());
        transport.mount(face.path(), face.handler());
        TransportFixtures.runInBackground(transport);
        transport.getActualPort();
        return transport;
    }

    private static int post(int port, String conn, String key, String body) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/screens?conn=" + conn))
            .POST(HttpRequest.BodyPublishers.ofString(body));
        if (key != null) {
            request.header("Authorization", "Bearer " + key);
        }
        return HTTP.send(request.build(), HttpResponse.BodyHandlers.discarding()).statusCode();
    }

    /** Opens the events stream of one connection and collects each message it sends. */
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

    private static final String SEATS_VIEW = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"seatsView\",\"params\":{}}";

    @Test
    @DisplayName("a seatsView POST with the key is answered on the events stream with the answer ScreenAnswers gives")
    void seatsViewIsAnsweredAsScreenAnswersAnswersIt() throws Exception {
        SeatSettings seats = seats(null);
        ToolCalls tools = new Silent();
        ScreensFace face = new ScreensFace();
        face.attach(engine(seats, tools));
        HttpTransport transport = listenOn(face);
        try {
            int port = transport.getActualPort();
            BlockingQueue<JsonNode> answers = stream(port, "c1");
            assertEquals(202, post(port, "c1", KEY, SEATS_VIEW));

            JsonNode answer = answers.poll(30, TimeUnit.SECONDS);
            assertTrue(answer != null, "no answer reached the stream");
            assertEquals(1, answer.path("id").asInt());
            JsonNode expected = new ScreenAnswers(seats, tools).answer("seatsView", JSON.createObjectNode());
            assertEquals(1, expected.path("errors").size(), "the stand-in seats must make seatsView answer something");
            assertEquals(expected, answer.path("result"));
        } finally {
            transport.close();
        }
    }

    @Test
    @DisplayName("a screen POST without the listener's key is refused with 401")
    void aScreenPostWithoutTheKeyIsRefused() throws Exception {
        ScreensFace face = new ScreensFace();
        face.attach(engine(seats(null), new Silent()));
        HttpTransport transport = listenOn(face);
        try {
            assertEquals(401, post(transport.getActualPort(), "c1", null, SEATS_VIEW));
        } finally {
            transport.close();
        }
    }

    @Test
    @DisplayName("a POST of a call the screens do not hold is answered on the stream with a JSON-RPC error naming the call")
    void anUnknownCallIsAnsweredWithAnErrorNamingIt() throws Exception {
        ScreensFace face = new ScreensFace();
        face.attach(engine(seats(null), new Silent()));
        HttpTransport transport = listenOn(face);
        try {
            int port = transport.getActualPort();
            BlockingQueue<JsonNode> answers = stream(port, "c1");
            assertEquals(202, post(port, "c1", KEY, "{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"nobody\",\"params\":{}}"));

            JsonNode answer = answers.poll(30, TimeUnit.SECONDS);
            assertTrue(answer != null, "no answer reached the stream");
            assertTrue(answer.path("error").path("message").asText().contains("nobody"), "the error must name the call: " + answer);
        } finally {
            transport.close();
        }
    }

    @Test
    @DisplayName("a seatsView whose seat read throws is answered on the stream with a JSON-RPC error carrying the exception's message")
    void aFailingCallIsAnsweredWithItsMessage() throws Exception {
        ScreensFace face = new ScreensFace();
        face.attach(engine(seats("boom"), new Silent()));
        HttpTransport transport = listenOn(face);
        try {
            int port = transport.getActualPort();
            BlockingQueue<JsonNode> answers = stream(port, "c1");
            assertEquals(202, post(port, "c1", KEY, SEATS_VIEW));

            JsonNode answer = answers.poll(30, TimeUnit.SECONDS);
            assertTrue(answer != null, "no answer reached the stream");
            assertTrue(answer.path("error").path("message").asText().contains("boom"), "the error must carry the message: " + answer);
        } finally {
            transport.close();
        }
    }
}
