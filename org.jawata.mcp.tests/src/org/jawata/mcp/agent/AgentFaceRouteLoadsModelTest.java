package org.jawata.mcp.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStream;
import java.lang.reflect.Proxy;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

import org.jawata.mcp.complete.CompletionModelSlot;
import org.jawata.mcp.engine.EngineApi;
import org.jawata.mcp.fixtures.TransportFixtures;
import org.jawata.mcp.protocol.MessageRoute;
import org.jawata.mcp.transport.HttpTransport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Slice 3.6r-C3b: a chat connection through the agent's route loads the completion model while it is open, and the last
 * connection to end releases it. Driven over HTTP as {@link AcpRouteTest} drives the route.
 */
class AgentFaceRouteLoadsModelTest {

    private static final HttpClient HTTP = HttpClient.newHttpClient();

    private final AtomicInteger runs = new AtomicInteger();
    private final AtomicInteger closes = new AtomicInteger();
    private HttpTransport transport;
    private MessageRoute route;
    private int port;

    @BeforeEach
    void mountTheRoute() throws Exception {
        CompletionDoor.shared().modelSlot().install(() -> {
            runs.incrementAndGet();
            return () -> {
                closes.incrementAndGet();
            };
        });
        AgentFace face = new AgentFace(List::of);
        face.attach((EngineApi) Proxy.newProxyInstance(EngineApi.class.getClassLoader(), new Class<?>[] {EngineApi.class},
            (proxy, method, args) -> null));
        route = face.route(() -> (prompt, chunks) -> { }, 1);
        transport = new HttpTransport(TransportFixtures.plainEndpoint(0, "127.0.0.1", "tok"),
            new TransportFixtures.RecordingLifecycle());
        transport.mount("/acp", route);
        TransportFixtures.runInBackground(transport);
        port = transport.getActualPort();
    }

    @AfterEach
    void restoreTheDoor() throws Exception {
        try {
            if (transport != null) {
                transport.close();
            }
        } finally {
            CompletionDoor.shared().modelSlot().install(null);
            CompletionModelSlot slot = CompletionDoor.shared().modelSlot();
            Object standIn = new Object();
            for (int i = 0; i < 10 && slot.isLoaded(); i++) {
                CompletionDoor.shared().chatClosed(standIn);
            }
        }
    }

    private InputStream openConnection(String conn) throws Exception {
        HttpRequest events = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/acp/events?conn=" + conn))
            .header("Authorization", "Bearer tok").GET().build();
        return HTTP.send(events, HttpResponse.BodyHandlers.ofInputStream()).body();
    }

    private int endConnection(String conn) throws Exception {
        HttpRequest delete = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/acp?conn=" + conn))
            .header("Authorization", "Bearer tok").method("DELETE", HttpRequest.BodyPublishers.noBody()).build();
        return HTTP.send(delete, HttpResponse.BodyHandlers.discarding()).statusCode();
    }

    private static void awaitTrue(BooleanSupplier condition, String failure) throws InterruptedException {
        long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
        while (!condition.getAsBoolean() && System.nanoTime() < until) {
            Thread.sleep(50);
        }
        assertTrue(condition.getAsBoolean(), failure);
    }

    @Test
    @DisplayName("before any connection is opened, the completion model has not been loaded")
    void noConnectionNoLoad() {
        assertEquals(0, runs.get(), "the loader ran before any connection was opened");
        assertFalse(CompletionDoor.shared().modelSlot().isLoaded(), "the slot is loaded before any connection");
    }

    @Test
    @DisplayName("one chat connection opened through the route loads the completion model once")
    void oneConnectionLoadsOnce() throws Exception {
        openConnection("c1");
        awaitTrue(() -> route.openConnections() == 1, "the connection did not open");
        awaitTrue(() -> runs.get() == 1, "the loader did not run once for the connection");
        assertEquals(1, runs.get(), "the loader did not run exactly once");
        assertTrue(CompletionDoor.shared().modelSlot().isLoaded(), "the slot is not loaded while the chat is open");
    }

    @Test
    @DisplayName("ending the one chat connection closes the loaded model's handle once and leaves the slot empty")
    void endingTheConnectionReleasesTheModel() throws Exception {
        openConnection("c1");
        awaitTrue(() -> runs.get() == 1, "the loader did not run once for the connection");
        assertEquals(204, endConnection("c1"), "the connection was not ended");
        awaitTrue(() -> route.openConnections() == 0, "the connection did not end");
        assertEquals(1, closes.get(), "the loaded model's handle was not closed exactly once");
        assertFalse(CompletionDoor.shared().modelSlot().isLoaded(), "the slot is still loaded after the chat closed");
    }

    @Test
    @DisplayName("two chat connections load the model once, and it is released only when the second one ends")
    void twoConnectionsShareOneLoad() throws Exception {
        openConnection("c1");
        awaitTrue(() -> runs.get() == 1, "the loader did not run once for the first connection");
        openConnection("c2");
        awaitTrue(() -> route.openConnections() == 2, "the second connection did not open");
        assertEquals(1, runs.get(), "a second connection loaded the model again");

        assertEquals(204, endConnection("c1"), "the first connection was not ended");
        awaitTrue(() -> route.openConnections() == 1, "the first connection did not end");
        assertTrue(CompletionDoor.shared().modelSlot().isLoaded(), "ending one of two chats released the model");
        assertEquals(0, closes.get(), "ending one of two chats closed the model");

        assertEquals(204, endConnection("c2"), "the second connection was not ended");
        awaitTrue(() -> route.openConnections() == 0, "the second connection did not end");
        assertEquals(1, closes.get(), "the model was not released when the last chat ended");
        assertFalse(CompletionDoor.shared().modelSlot().isLoaded(), "the slot is still loaded after the last chat closed");
    }
}
