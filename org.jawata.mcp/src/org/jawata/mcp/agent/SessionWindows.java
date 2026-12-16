package org.jawata.mcp.agent;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.jawata.mcp.engine.EngineApi;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * What the ACP server tells the engine about the editor window of a chat session (ledger row 28hb-292, step E2): when a session opens, the
 * window it was opened from, named in the request's {@code _meta} as {@code jawata/window} and with further folders in
 * {@code jawata/folders}, and the folder the chat works in; when the connection ends, that the session is gone. The server holds one of
 * these and does not know what the engine makes of it.
 */
public interface SessionWindows {

    /** The one that does nothing, for a server whose engine takes no declaration. */
    SessionWindows NONE = new SessionWindows() {
        @Override
        public void declare(String session, String cwd, JsonNode params) {
            // nothing to tell
        }

        @Override
        public void forget(String session) {
            // nothing to tell
        }
    };

    /** A chat session opened: the engine is told its window, from the request's {@code _meta} and the working folder. */
    void declare(String session, String cwd, JsonNode params);

    /** A chat session is gone: the engine takes back what it was told of it. */
    void forget(String session);

    /** Hands what a session request says of its window to {@code engine}, which decides what the declaration is worth. */
    static SessionWindows over(EngineApi engine) {
        return new SessionWindows() {
            @Override
            public void declare(String session, String cwd, JsonNode params) {
                JsonNode meta = params == null ? null : params.path("_meta");
                String window = meta == null || !meta.path("jawata/window").isTextual() ? null : meta.get("jawata/window").asText();
                List<Path> extra = new ArrayList<>();
                if (meta != null && meta.path("jawata/folders").isArray()) {
                    for (JsonNode folder : meta.get("jawata/folders")) {
                        if (folder.isTextual() && !folder.asText().isBlank()) {
                            try {
                                extra.add(Path.of(folder.asText().strip()));
                            } catch (RuntimeException notAPath) {
                                // a line that names no place is skipped, as in a window's list
                            }
                        }
                    }
                }
                Path place = null;
                if (cwd != null && !cwd.isBlank()) {
                    try {
                        place = Path.of(cwd);
                    } catch (RuntimeException notAPath) {
                        // a working folder that names no place is no folder of the window
                    }
                }
                engine.declareWindow(session, window, place, extra);
            }

            @Override
            public void forget(String session) {
                engine.forgetWindow(session);
            }
        };
    }
}
