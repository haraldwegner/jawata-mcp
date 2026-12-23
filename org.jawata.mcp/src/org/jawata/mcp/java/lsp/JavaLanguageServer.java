package org.jawata.mcp.java.lsp;

import java.util.concurrent.ScheduledExecutorService;
import java.util.function.Consumer;
import java.util.function.Supplier;

import org.jawata.core.IJdtService;
import org.jawata.mcp.engine.ToolCalls;
import org.jawata.mcp.lsp.LanguageServerConversation;
import org.jawata.mcp.models.CallerIdentity;
import org.jawata.mcp.protocol.JsonRpcMessage;

/**
 * One language-server conversation for Java (Sprint 28h, S16a; Sprint 35a, M5): it composes the language-neutral
 * {@link LanguageServerConversation}, which owns the protocol, with {@link JavaLanguageAnswers}, which holds the engine's Java model,
 * the editor's open buffers and every Java feature. What an editor says arrives as {@link JsonRpcMessage}s through {@link #receive},
 * in the order it was said, and what the server says goes out through the consumer it was given. It knows nothing of streams or
 * HTTP: a transport reads frames and feeds this, and writes what comes out.
 */
public final class JavaLanguageServer {

    static final int INVALID_REQUEST = LanguageServerConversation.INVALID_REQUEST;
    static final int METHOD_NOT_FOUND = LanguageServerConversation.METHOD_NOT_FOUND;

    private final LanguageServerConversation conversation;

    /**
     * @param service        the engine's Java model, asked at each use because a workspace may load after the server exists
     * @param tools          the engine's one gate to its tools
     * @param caller         who this conversation's tool calls are recorded as
     * @param out            where the server's messages go
     * @param scheduler      runs the diagnostics a moment after the last change; shared by the conversations of one engine
     * @param debounceMillis how long the text must stay unchanged before its problems are asked for
     */
    public JavaLanguageServer(Supplier<IJdtService> service, ToolCalls tools, CallerIdentity caller, Consumer<JsonRpcMessage> out,
            ScheduledExecutorService scheduler, long debounceMillis) {
        this.conversation = new LanguageServerConversation(new JavaLanguageAnswers(service, tools, caller), tools, caller, out, scheduler,
            debounceMillis);
    }

    /**
     * Handles one message from the editor.
     *
     * @return false once the editor has said {@code exit}, when the conversation is over
     */
    public boolean receive(JsonRpcMessage message) {
        return conversation.receive(message);
    }

    /** The editor's connection is gone: the checks still waiting are dropped and the files the editor had open are released. */
    public void closed() {
        conversation.closed();
    }
}
