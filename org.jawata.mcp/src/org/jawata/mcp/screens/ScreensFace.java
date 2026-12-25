package org.jawata.mcp.screens;

import java.util.function.Consumer;

import org.jawata.mcp.engine.EngineApi;
import org.jawata.mcp.engine.RoutedFace;
import org.jawata.mcp.protocol.JsonRpcMessage;
import org.jawata.mcp.protocol.MessageRoute;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpHandler;

/**
 * The screen answers as a routed face of the engine, at {@code /screens}, beside {@code /acp}, {@code /lsp} and {@code /dap}. A session
 * answers each request with the engine's {@link ScreenAnswers}: a call the answers hold gets its result, a call they do not hold gets a
 * JSON-RPC error naming it, and a failing call gets an error carrying the exception's message.
 */
public final class ScreensFace implements RoutedFace {

    static final String NAME = "screens";
    static final String PATH = "/screens";

    private static final long KEEPALIVE_SECONDS = 15;
    private static final int METHOD_NOT_FOUND = -32601;
    private static final int INTERNAL_ERROR = -32603;
    private static final ObjectMapper JSON = new ObjectMapper();

    private volatile EngineApi engine;

    /** The face's path on the engine's listener. */
    @Override
    public String path() {
        return PATH;
    }

    /** The listener's handler for the path: a route whose sessions answer the screen calls. */
    @Override
    public HttpHandler handler() {
        return route(KEEPALIVE_SECONDS);
    }

    /** The route of the face, with the given keepalive in seconds. */
    MessageRoute route(long keepaliveSeconds) {
        return new MessageRoute(PATH, this::open, method -> false, keepaliveSeconds);
    }

    /**
     * Opens a session that answers through {@code out}, built from the attached engine's seats and tools.
     *
     * @param out the sink each answer is sent to
     * @return the session of one connection
     * @throws IllegalStateException when no engine is attached
     */
    private MessageRoute.Session open(Consumer<JsonRpcMessage> out) {
        EngineApi attached = engine;
        if (attached == null) {
            throw new IllegalStateException("the screens face is not attached to an engine");
        }
        ScreenAnswers answers = new ScreenAnswers(attached.seats(), attached.tools());
        return new MessageRoute.Session() {
            @Override
            public void receive(JsonRpcMessage message) {
                answer(answers, out, message);
            }

            @Override
            public void closed() {
                // nothing is held per connection, so nothing is closed
            }
        };
    }

    /**
     * Answers one request: a notification or a response is not answered, a call the answers do not hold is refused with a method-not-found
     * error naming it, and a call that fails is answered with an internal error carrying the failure's message.
     *
     * @param answers the answers of the connection
     * @param out the sink each answer is sent to
     * @param message the message received
     */
    private static void answer(ScreenAnswers answers, Consumer<JsonRpcMessage> out, JsonRpcMessage message) {
        if (!message.isRequest()) {
            return;
        }
        Object id = message.getId();
        String method = message.getMethod();
        if (!answers.names().contains(method)) {
            out.accept(JsonRpcMessage.errorResponse(id, METHOD_NOT_FOUND, "no screen call named " + method, null));
            return;
        }
        JsonNode params = message.getParams() == null ? JSON.createObjectNode() : message.getParams();
        try {
            out.accept(JsonRpcMessage.successResponse(id, answers.answer(method, params)));
        } catch (RuntimeException failure) {
            out.accept(JsonRpcMessage.errorResponse(id, INTERNAL_ERROR, failure.getMessage(), null));
        }
    }

    /** The name the face is known by. */
    @Override
    public String name() {
        return NAME;
    }

    /** Keeps the engine the sessions are built from. */
    @Override
    public void attach(EngineApi api) {
        engine = api;
    }

    /** Drops the engine, so a session opened after this is refused. */
    @Override
    public void detach() {
        engine = null;
    }
}
