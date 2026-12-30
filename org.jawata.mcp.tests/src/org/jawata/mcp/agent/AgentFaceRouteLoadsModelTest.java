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
 * Slice 3.6r-C3b, restated for 28i R1.3 round 2 (the model loads at the flags and not at chat open): a chat connection through the
 * agent's route loads nothing; the connection's own flags request ({@code _jawata/complete/flags}, the model flag on) loads the model, and
 * the last connection to end releases it. Driven over HTTP as {@link AcpRouteTest} drives the route.
 */
class AgentFaceRouteLoadsModelTest {

    private static final HttpClient HTTP = HttpClient.newHttpClient();

    private final AtomicInteger runs = new AtomicInteger();
    private final AtomicInteger closes = new AtomicInteger();
    private final List<String> opened = new java.util.concurrent.CopyOnWriteArrayList<>();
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
            // every connection this test opened is ended through the route, so the shared door keeps no chat, no flag and no held model of this test
            for (String conn : List.copyOf(opened)) {
                endConnection(conn);
            }
            long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
            while (route != null && route.openConnections() > 0 && System.nanoTime() < until) {
                Thread.sleep(50);
            }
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
        opened.add(conn);
        HttpRequest events = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/acp/events?conn=" + conn))
            .header("Authorization", "Bearer tok").GET().build();
        return HTTP.send(events, HttpResponse.BodyHandlers.ofInputStream()).body();
    }

    private int endConnection(String conn) throws Exception {
        HttpRequest delete = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/acp?conn=" + conn))
            .header("Authorization", "Bearer tok").method("DELETE", HttpRequest.BodyPublishers.noBody()).build();
        return HTTP.send(delete, HttpResponse.BodyHandlers.discarding()).statusCode();
    }

    /** Posts the flags request of the host (both flags, the model flag as given) on the connection and answers the HTTP status of the post. */
    private int postFlags(String conn, boolean useModel) throws Exception {
        String body = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"_jawata/complete/flags\",\"params\":{\"useList\":true,\"useModel\":" + useModel + "}}";
        HttpRequest post = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/acp?conn=" + conn))
            .header("Authorization", "Bearer tok").header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(body)).build();
        return HTTP.send(post, HttpResponse.BodyHandlers.discarding()).statusCode();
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
    @DisplayName("a chat connection opened through the route loads nothing; its flags request with the model flag on loads the model once")
    void aConnectionLoadsNothingUntilItsFlagsSwitchTheModelOn() throws Exception {
        openConnection("c1");
        awaitTrue(() -> route.openConnections() == 1, "the connection did not open");
        Thread.sleep(1000);
        assertEquals(0, runs.get(), "the loader ran at the opening of the connection");
        assertFalse(CompletionDoor.shared().modelSlot().isLoaded(), "the slot is loaded by an open connection alone");

        assertEquals(202, postFlags("c1", true), "the flags request was not accepted");
        awaitTrue(() -> runs.get() == 1, "the loader did not run once after the flags request");
        assertEquals(1, runs.get(), "the loader did not run exactly once");
        assertTrue(CompletionDoor.shared().modelSlot().isLoaded(), "the slot is not loaded after the flags request");
    }

    @Test
    @DisplayName("a connection that posts its flags with the model flag off loads nothing")
    void flagsWithTheModelOffLoadNothing() throws Exception {
        openConnection("c1");
        awaitTrue(() -> route.openConnections() == 1, "the connection did not open");

        assertEquals(202, postFlags("c1", false), "the flags request was not accepted");
        Thread.sleep(1000);
        assertEquals(0, runs.get(), "the loader ran for flags with the model off");
        assertFalse(CompletionDoor.shared().modelSlot().isLoaded(), "the slot is loaded for flags with the model off");
    }

    @Test
    @DisplayName("ending the one connection that switched the model on closes the loaded model's handle once and leaves the slot empty")
    void endingTheConnectionReleasesTheModelItsFlagsLoaded() throws Exception {
        openConnection("c1");
        assertEquals(202, postFlags("c1", true), "the flags request was not accepted");
        awaitTrue(() -> runs.get() == 1, "the loader did not run once after the flags request");
        assertEquals(204, endConnection("c1"), "the connection was not ended");
        awaitTrue(() -> route.openConnections() == 0, "the connection did not end");
        assertEquals(1, closes.get(), "the loaded model's handle was not closed exactly once");
        assertFalse(CompletionDoor.shared().modelSlot().isLoaded(), "the slot is still loaded after the chat closed");
    }

    @Test
    @DisplayName("two connections that both switched the model on share one load, and it is released only when the second one ends")
    void twoConnectionsWithTheModelOnShareOneLoad() throws Exception {
        openConnection("c1");
        assertEquals(202, postFlags("c1", true), "the first flags request was not accepted");
        awaitTrue(() -> runs.get() == 1, "the loader did not run once for the first connection");
        openConnection("c2");
        awaitTrue(() -> route.openConnections() == 2, "the second connection did not open");
        assertEquals(202, postFlags("c2", true), "the second flags request was not accepted");
        Thread.sleep(1000);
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
