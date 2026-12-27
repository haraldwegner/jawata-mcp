package org.jawata.mcp.lsp;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Predicate;

import org.jawata.mcp.protocol.JsonRpcMessage;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * What a language answers to a language-server conversation (Sprint 35a, M5): the conversation owns the protocol, the open-file
 * bookkeeping, the debounced problems and the progress; the language owns its model of the files, the text of the open buffers and
 * every feature it answers. The conversation holds one of these (strategy by composition) and asks it; it names no type of any
 * language's model.
 */
public interface LanguageAnswers {

    /**
     * Registers every request the language answers, each with the capability that tells the editor it may ask.
     *
     * @param requests      where the requests are registered
     * @param out           where the server's own messages go (for a request that reports progress)
     * @param editorHasOpen whether the editor has the file the URI names open
     */
    void register(LspRequests requests, Consumer<JsonRpcMessage> out, Predicate<String> editorHasOpen);

    /** Whether the language's model holds the file the URI names; a file outside every loaded project is not held. */
    boolean holds(String uri);

    /** Opens the editor's buffer for the file with the editor's text; called only after {@link #holds} was true for the URI. */
    void open(String uri, String text) throws Exception;

    /**
     * Applies the editor's incremental changes to the open buffer.
     *
     * @return false when the file is not held or has no open buffer
     */
    boolean change(String uri, JsonNode contentChanges) throws Exception;

    /**
     * Closes the buffer.
     *
     * @return false when the file is not held or the buffer was not closed
     */
    boolean close(String uri) throws Exception;

    /** The open buffer's text; empty when the file is not held or not open. */
    Optional<String> textOf(String uri) throws Exception;

    /** The protocol diagnostics of the engine's {@code get_diagnostics} rows, for the text they were asked about. */
    List<Map<String, Object>> diagnostics(String text, List<Map<String, Object>> rows);

    /** Whether a loaded project contains the folder or lies inside it. */
    boolean holdsFolder(Path folder);

    /** The globs the editor is asked to watch. */
    List<String> watchedGlobs();

    /** The filters of {@code workspace.fileOperations.willRename}. */
    List<Map<String, Object>> renameFileFilters();

    /**
     * Takes the language's part of the editor's settings from a {@code workspace/didChangeConfiguration}; a language with no settings of
     * its own does nothing. A RuntimeException is logged by the conversation and never reaches the editor.
     *
     * @param settings the notification's {@code settings} object
     */
    default void configurationChanged(JsonNode settings) {
    }
}
