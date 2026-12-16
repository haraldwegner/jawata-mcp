package org.jawata.mcp.engine;

import java.util.function.Function;
import java.util.function.Supplier;

import org.jawata.mcp.access.SessionFolders;
import org.jawata.mcp.execution.SelfEndpoint;
import org.jawata.spi.host.EngineSettings;

/**
 * Builds the door of one agent session (step E6b of interim cut B1): the forwarder program of the studio that is the agent's one tool
 * server, with the values the forwarder needs to send each call to the right engine. It lives in the engine package because only there
 * are the settings, the declared chats and the hire lineage all in view; the execution layer is handed the finished function.
 */
public final class DoorSource {

    /** The setting that names the forwarder program, which the studio sets when it starts the engine. */
    public static final String PROGRAM_SETTING = "jawata.door.program";

    /** The setting that names the routes file the forwarder reads. */
    public static final String ROUTES_SETTING = "jawata.door.routes";

    private DoorSource() {
    }

    /**
     * The function that answers the door of a session, or null for a session that has none.
     *
     * @param settings the settings the host gave the engine
     * @param folders  the declared chats, which hold the window, cwd and Java workspace of a chat
     * @param rootOf   how a session leads back to its chat session
     * @param host     the host engine's workspace name, or null when it has none
     */
    public static Function<String, SelfEndpoint.Door> over(EngineSettings settings, SessionFolders folders, Function<String, String> rootOf,
            Supplier<String> host) {
        return session -> {
            String program = settings.get(PROGRAM_SETTING).filter(value -> !value.isBlank()).orElse(null);
            String routes = settings.get(ROUTES_SETTING).filter(value -> !value.isBlank()).orElse(null);
            if (program == null || routes == null) {
                return null;
            }
            String hostName = host.get() == null ? "" : host.get();
            String chat = session == null ? "" : rootOf.apply(session);
            // asked of the chat the session leads back to, so that the answer does not depend on the folders object having been given the lineage
            SessionFolders.ChatWindow window = folders.windowOf(chat).orElse(new SessionFolders.ChatWindow("", ""));
            // empty for none, for windows-without-java (the folders object says so) and where the Java is the host engine's own
            String java = folders.javaWorkspaceOf(chat).filter(name -> !name.equals(hostName)).orElse("");
            return new SelfEndpoint.Door(program, routes, hostName, chat, window.name(), window.cwd(), java);
        };
    }
}
