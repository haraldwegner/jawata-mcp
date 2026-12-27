package org.jawata.mcp.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Method;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import org.jawata.cpp.CppLspFace;
import org.jawata.cpp.CppProvider;
import org.jawata.mcp.ResidentDegradationTestHooks;
import org.jawata.mcp.contract.FakeHost;
import org.jawata.mcp.fixtures.TransportFixtures;
import org.jawata.mcp.transport.HttpTransport;
import org.jawata.spi.lang.LanguageProvider;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * The C++ language face on a started engine: the engine mounts the attached face on the listener it serves, so {@code /lsp-cpp}
 * answers an editor's {@code initialize} with the two providers the face advertises, refuses a request without the listener's key,
 * and answers 404 when the face is not bound.
 */
class CppLspRouteOnAStartedEngineTest {

    private static final String KEY = "tok";
    private static final String PATH = "/lsp-cpp";
    private static final String INITIALIZE = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\",\"params\":{\"capabilities\":{}}}";
    private static final HttpClient HTTP = HttpClient.newHttpClient();
    private static final ObjectMapper JSON = new ObjectMapper();

    @TempDir
    Path scratch;

    private FakeHost host;
    private JawataEngine engine;
    private Thread serving;

    @BeforeEach
    void assembleOverAHostThatServesNoJava() {
        host = new FakeHost(scratch.resolve("engine"), Map.of(
            SettingKeys.EXPERIENCE_STORE.name(), "memory",
            SettingKeys.EMBED_DISABLED.name(), "true"));
        engine = JawataEngine.assemble(host);
    }

    @AfterEach
    void stopTheEngine() {
        engine.stop();
        EngineEnvironment.hostedBy(null, null);
        EngineState.current().reset();
        ResidentDegradationTestHooks.clear();
        org.jawata.mcp.knowledge.EmbeddingServiceTestHooks.forgetTheSharedService();
    }

    /** Binds one C++ provider to the engine and the face, and gives the face that provider by reflection, as the runtime does. */
    private CppLspFace bindTheFace() throws Exception {
        CppProvider provider = new CppProvider();
        engine.whiteboard().bindProvider(provider);
        CppLspFace face = new CppLspFace();
        Method bind = CppLspFace.class.getDeclaredMethod("bindProvider", LanguageProvider.class);
        bind.setAccessible(true);
        bind.invoke(face, provider);
        engine.whiteboard().bindFace(face);
        return face;
    }

    /** Starts the engine and serves it on a listener on a daemon thread; waits until the listener has a port. */
    private HttpTransport startAndServe() throws Exception {
        engine.start();
        HttpTransport transport = new HttpTransport(TransportFixtures.plainEndpoint(0, "127.0.0.1", KEY),
            new TransportFixtures.RecordingLifecycle());
        serving = new Thread(() -> {
            try {
                engine.serve(transport);
            } catch (Exception ignored) {
                // the listener closed under the test; the test's own asserts report what it did not answer
            }
        }, "cpp-lsp-route-serve");
        serving.setDaemon(true);
        serving.start();
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        while (transport.getActualPort() <= 0 && System.nanoTime() < deadline) {
            Thread.sleep(20);
        }
        return transport;
    }

    private int post(int port, String conn, String key, String body) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + PATH + "?conn=" + conn))
            .POST(HttpRequest.BodyPublishers.ofString(body));
        if (key != null) {
            request.header("Authorization", "Bearer " + key);
        }
        return HTTP.send(request.build(), HttpResponse.BodyHandlers.discarding()).statusCode();
    }

    /** Opens the stream of one connection and collects each message it sends. */
    private static BlockingQueue<JsonNode> stream(int port, String conn, String key) {
        BlockingQueue<JsonNode> messages = new LinkedBlockingQueue<>();
        Thread reader = new Thread(() -> {
            try {
                HttpRequest events = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + PATH + "/events?conn=" + conn))
                    .header("Authorization", "Bearer " + key).GET().build();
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
        }, "cpp-lsp-route-stream-" + conn);
        reader.setDaemon(true);
        reader.start();
        return messages;
    }

    @Test
    void aPostWithTheKeyIsAnsweredWithTheTwoProvidersTheFaceAdvertises() throws Exception {
        bindTheFace();
        HttpTransport transport = startAndServe();
        try {
            int port = transport.getActualPort();
            BlockingQueue<JsonNode> answers = stream(port, "a", KEY);
            assertEquals(202, post(port, "a", KEY, INITIALIZE));

            JsonNode answer = answers.poll(30, TimeUnit.SECONDS);
            assertTrue(answer != null, "no answer reached the connection's stream");
            assertEquals(1, answer.path("id").asInt());

            JsonNode capabilities = answer.path("result").path("capabilities");
            Set<String> providers = new TreeSet<>();
            Iterator<String> names = capabilities.fieldNames();
            while (names.hasNext()) {
                String name = names.next();
                if (name.endsWith("Provider")) {
                    providers.add(name);
                }
            }
            assertEquals(Set.of("definitionProvider", "declarationProvider"), providers);
            assertTrue(capabilities.path("definitionProvider").asBoolean());
            assertTrue(capabilities.path("declarationProvider").asBoolean());
        } finally {
            transport.close();
            serving.join(5000);
        }
    }

    @Test
    void aPostWithoutOrWithAWrongKeyIsRefused() throws Exception {
        bindTheFace();
        HttpTransport transport = startAndServe();
        try {
            int port = transport.getActualPort();
            assertEquals(401, post(port, "a", null, INITIALIZE));
            assertEquals(401, post(port, "a", "wrong", INITIALIZE));
        } finally {
            transport.close();
            serving.join(5000);
        }
    }

    @Test
    void aFaceThatIsNotBoundIsNotMountedAndAPostToItIsNotFound() throws Exception {
        HttpTransport transport = startAndServe();
        try {
            int port = transport.getActualPort();
            assertEquals(404, post(port, "a", KEY, INITIALIZE));
        } finally {
            transport.close();
            serving.join(5000);
        }
    }
}
