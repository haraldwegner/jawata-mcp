package org.jawata.mcp.execution;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Objects;
import java.util.Optional;

import org.jawata.mcp.runtime.ChildJvm;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * The hiring resident's own MCP endpoint — what a hired brain is given as its ONE tool server.
 *
 * <p><b>Why a hired brain gets only this.</b> Started in print mode with nothing else said, a
 * brain loads its user's whole setup: every MCP server the user configured, the user's settings
 * and hooks, the user's instruction files. Measured in Sprint 28g (M12): a one-word probe through
 * Claude Code cost $2.26 with zero tool steps, almost all of it that context. And the seat's tool
 * allowlist named jawata tools by their bare names ({@code inspect}), which the CLI does not
 * recognise, so it bounded nothing. Given exactly this server under a fixed name, the brain's
 * tools have the predictable names {@code mcp__jawata__<tool>}, the allowlist can say them, and
 * the brain talks to the resident that hired it rather than to whichever servers the user has.</p>
 *
 * @param url   the {@code /mcp} URL this resident listens on
 * @param token the bearer token this resident requires
 * @param sessionId the session id every request carries, or null for none (the stdio and anonymous cases)
 */
public record SelfEndpoint(String url, String token, String sessionId, SelfEndpoint.Door door, java.util.function.Function<String, SelfEndpoint.Door> doors) {

    /** The server name a hired brain sees; its tools are {@code mcp__jawata__<tool>}. */
    public static final String SERVER_NAME = "jawata";

    /** The header the resident reads a caller's session id from; every request carrying it is that caller's own history. */
    public static final String SESSION_HEADER = "Mcp-Session-Id";

    private static final ObjectMapper MAPPER = new ObjectMapper();

    /**
     * The door of one agent: the forwarder program of the studio that is given to the agent as its one tool server, which sends each call to
     * the engine that holds the workspace the call is for (his words 2026-12-16: "One door with all tools"). The names are pinned in
     * b1-build-cut.md, section "Names pinned for the two sides".
     *
     * @param program       the absolute path of the forwarder program
     * @param routes        the absolute path of the routes file the forwarder reads
     * @param host          the host engine's workspace name as it stands in the routes file, empty for none
     * @param chatSession   the chat session the agent leads back to
     * @param window        the chat window's name, empty for none
     * @param cwd           the chat's working folder, empty for none
     * @param javaWorkspace the workspace that holds the window's Java, empty for none or for the own engine
     */
    public record Door(String program, String routes, String host, String chatSession, String window, String cwd, String javaWorkspace) {
        /** The engine start variable that names the forwarder program. */
        public static final String ENV_PROGRAM = "JAWATA_DOOR_PROGRAM";
        /** The engine start variable that names the routes file. */
        public static final String ENV_ROUTES = "JAWATA_DOOR_ROUTES";
        /** The agent variable that carries the agent's own session id. */
        public static final String ENV_SESSION = "JAWATA_DOOR_SESSION";
        /** The agent variable that carries the host engine's workspace name. */
        public static final String ENV_HOST = "JAWATA_DOOR_HOST";
        /** The agent variable that carries the chat session. */
        public static final String ENV_CHAT_SESSION = "JAWATA_DOOR_CHAT_SESSION";
        /** The agent variable that carries the chat window's name. */
        public static final String ENV_WINDOW = "JAWATA_DOOR_WINDOW";
        /** The agent variable that carries the chat's working folder. */
        public static final String ENV_CWD = "JAWATA_DOOR_CWD";
        /** The agent variable that carries the workspace that holds the window's Java. */
        public static final String ENV_JAVA_WORKSPACE = "JAWATA_DOOR_JAVA_WORKSPACE";

        /** The arguments the forwarder program is started with: its routes file, and the mark that an agent, not a person, is the client. */
        java.util.List<String> args() {
            return java.util.List.of("--routes", routes, "--agent");
        }

        /** The variables the forwarder program is started with, in the order the plan pins them; {@code session} is the agent's own id, empty when it has none. */
        java.util.Map<String, String> environment(String session) {
            java.util.Map<String, String> env = new java.util.LinkedHashMap<>();
            env.put(ENV_SESSION, session == null ? "" : session);
            env.put(ENV_HOST, host);
            env.put(ENV_CHAT_SESSION, chatSession);
            env.put(ENV_WINDOW, window);
            env.put(ENV_CWD, cwd);
            env.put(ENV_JAVA_WORKSPACE, javaWorkspace);
            return env;
        }
    }

    public SelfEndpoint {
        Objects.requireNonNull(url, "an endpoint with no URL reaches nothing");
        Objects.requireNonNull(token, "this resident refuses a request with no bearer token");
    }

    /**
     * Claude Code's {@code --mcp-config} JSON naming this one server — the same entry shape
     * jawata-studio's deploy writes for a client: {@code type}, {@code url} and an
     * {@code Authorization: Bearer} header.
     */
    public String claudeMcpConfig() {
        ObjectNode root = MAPPER.createObjectNode();
        ObjectNode server = root.putObject("mcpServers").putObject(SERVER_NAME);
        if (door != null) {
            // E6b: the agent's one tool server is the door, which carries each call to the right engine; nothing of this engine's URL or key goes in
            server.put("type", "stdio");
            server.put("command", door.program());
            door.args().forEach(server.putArray("args")::add);
            ObjectNode env = server.putObject("env");
            door.environment(sessionId).forEach(env::put);
            return root.toString();
        }
        server.put("type", "http");
        server.put("url", urlWithSession());
        ObjectNode headers = server.putObject("headers");
        headers.put("Authorization", "Bearer " + token);
        if (sessionId != null) {
            headers.put(SESSION_HEADER, sessionId);
        }
        return root.toString();
    }

    /**
     * The URL a brain is given: the session id goes in it as well as in a header, because a brain's tool server was seen to keep the URL and
     * drop the header, which left every call the brain made to the anonymous caller (28h Stage 27, findings 28h-C27-1 and 28h-C27-3, and the
     * dogfood after release, z34, for a Claude started through the command line). An unbound endpoint's URL is its own.
     */
    public String urlWithSession() {
        return sessionId == null ? url : url + "?session=" + java.net.URLEncoder.encode(sessionId, java.nio.charset.StandardCharsets.UTF_8);
    }

    /** A jawata tool's name as a brain given this server sees it. */
    public static String claudeToolName(String jawataTool) {
        return "mcp__" + SERVER_NAME + "__" + jawataTool;
    }

    public SelfEndpoint(String url, String token) {
        this(url, token, null);
    }

    /**
     * This endpoint as one hire's brain is given it: every request the brain sends carries {@code session}, so the resident keeps that
     * brain's calls in a history of their own and not in the one shared by callers that send no session id (Sprint 28h, S3, D30).
     */
    public SelfEndpoint forSession(String session) {
        return new SelfEndpoint(url, token, session, doors == null ? door : doors.apply(session), doors);
    }

    /** This endpoint with the source of the doors of its sessions: {@link #forSession} asks it for the door of the session it binds. */
    public SelfEndpoint withDoors(java.util.function.Function<String, Door> source) {
        return new SelfEndpoint(url, token, sessionId, door, source);
    }

    /** The resident as the brain's one tool server: over HTTP where the brain can attach one, else as a stdio program; none when there is no endpoint. */
    static ArrayNode mcpServers(SelfEndpoint mcp, boolean brainCanAttachHttp) {
        ArrayNode servers = AcpBrainSession.JSON.createArrayNode();
        if (mcp != null && mcp.door() != null) {
            // E6b: with a door the agent has exactly one server, the forwarder as a stdio program, whatever the brain could attach
            ObjectNode server = servers.addObject();
            server.put("name", SERVER_NAME);
            server.put("command", mcp.door().program());
            mcp.door().args().forEach(server.putArray("args")::add);
            ArrayNode env = server.putArray("env");
            mcp.door().environment(mcp.sessionId()).forEach((name, value) -> env.addObject().put("name", name).put("value", value));
        } else if (mcp != null && brainCanAttachHttp) {
            ObjectNode server = servers.addObject();
            server.put("type", "http");
            server.put("name", SERVER_NAME);
            // The session id goes in the URL as well as in a header (see SelfEndpoint#urlWithSession).
            server.put("url", mcp.urlWithSession());
            ArrayNode headers = server.putArray("headers");
            ObjectNode header = headers.addObject();
            header.put("name", "Authorization");
            header.put("value", "Bearer " + mcp.token());
            if (mcp.sessionId() != null) {
                ObjectNode session = headers.addObject();
                session.put("name", SESSION_HEADER);
                session.put("value", mcp.sessionId());
            }
        } else if (mcp != null) {
            // 28h z67: a brain that cannot attach an HTTP server (Antigravity: mcpCapabilities.http false) is given the same endpoint as a stdio program
            // that carries each message to it, so its calls reach THIS engine, under this session, and its hires are seen by the chat.
            stdioServerFor(mcp).ifPresent(servers::add);
        }
        return servers;
    }

    /**
     * The resident as a stdio server (the program {@code jawata.jar --mcp} of the dist this engine runs from), or none when the dist's boot jar
     * cannot be found. Every ACP agent must accept a stdio server, which is why this is the way in for a brain that takes no HTTP one.
     */
    static Optional<ObjectNode> stdioServerFor(SelfEndpoint mcp) {
        String dist = System.getProperty("jawata.dist.root");
        if (dist == null || dist.isBlank()) {
            return Optional.empty();
        }
        java.nio.file.Path jar = java.nio.file.Path.of(dist, "jawata.jar");
        if (!java.nio.file.Files.isRegularFile(jar)) {
            return Optional.empty();
        }
        ObjectNode server = AcpBrainSession.JSON.createObjectNode();
        server.put("name", SERVER_NAME + "-engine");
        server.put("command", org.jawata.mcp.runtime.ChildJvm.binary(null, "java").toString());
        ArrayNode args = server.putArray("args");
        args.add("-jar");
        args.add(jar.toString());
        args.add("--mcp");
        ArrayNode env = server.putArray("env");
        env.addObject().put("name", "JAWATA_MCP_URL").put("value", mcp.urlWithSession());
        env.addObject().put("name", "JAWATA_KEY").put("value", mcp.token());
        // The program is told no tool names: the engine narrows the list it answers this session by the plan's allowance (the seat's tools and the
        // gate of every step ahead), so a copy of the seat's list here could only disagree with it (28hb B2).
        return Optional.of(server);
    }

    public SelfEndpoint(String url, String token, String sessionId) {
        this(url, token, sessionId, null);
    }

    public SelfEndpoint(String url, String token, String sessionId, SelfEndpoint.Door door) {
        this(url, token, sessionId, door, null);
    }
}
