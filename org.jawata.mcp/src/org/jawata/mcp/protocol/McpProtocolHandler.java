package org.jawata.mcp.protocol;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.jawata.mcp.engine.ToolCalls;
import org.jawata.mcp.engine.ToolNotFoundException;
import org.jawata.mcp.models.CallerIdentity;
import org.osgi.framework.Bundle;
import org.osgi.framework.FrameworkUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Handles MCP protocol messages over JSON-RPC 2.0.
 * Routes requests to appropriate handlers and formats responses.
 */
public class McpProtocolHandler {

    private static final Logger log = LoggerFactory.getLogger(McpProtocolHandler.class);

    private final ObjectMapper objectMapper;
    private final ToolCalls tools;
    private boolean initialized = false;
    private String clientName;
    private String clientVersion;

    /** Sprint 28b D1: session → client attribution for the field recording;
     *  null until the application wires it. */
    private org.jawata.mcp.field.ClientDirectory clientDirectory;

    /** Sprint 28h S14 (D21): where {@code prompts/list} and {@code prompts/get} get the seats; null until the engine wires it. */
    private volatile org.jawata.mcp.engine.PromptSource prompts;

    /**
     * 28h-bugfixes 2b_1 M7: the checks that say which tools a hired session's {@code tools/list} may hold; null until the engine wires them,
     * and then the list is not narrowed.
     */
    private volatile org.jawata.mcp.learn.ServerChecks toolListChecks;

    /** 28h-bugfixes 2b_1 M7: install the checks that narrow a hired session's tool list (application wiring); null leaves every list whole. */
    public void setToolListChecks(org.jawata.mcp.learn.ServerChecks checks) {
        this.toolListChecks = checks;
    }

    /** Step E5b: what a {@code tools/call} carrying its window in {@code _meta} hands the window to; null until the engine installs it, and then {@code _meta} is not read. */
    private volatile CallWindowDeclaration callWindows;

    /** Step E5b: install the declaration of a caller's window from the call (application wiring); null leaves {@code _meta} unread. */
    public void setCallWindowDeclaration(CallWindowDeclaration declaration) {
        this.callWindows = declaration;
    }

    public McpProtocolHandler(ToolCalls toolRegistry) {
        this.objectMapper = new ObjectMapper();
        this.tools = toolRegistry;
    }

    /** Sprint 28h S14 (D21): install the prompt source (application wiring). With none, the prompt methods are not found. */
    public void setPromptSource(org.jawata.mcp.engine.PromptSource source) {
        this.prompts = source;
    }

    /** Sprint 28b D1: install the client directory (application wiring). */
    public void setClientDirectory(org.jawata.mcp.field.ClientDirectory directory) {
        this.clientDirectory = directory;
    }

    /**
     * Process an incoming JSON-RPC message and return a response.
     * Returns null for notifications (no response required).
     */
    public String processMessage(String jsonMessage) {
        // Sprint 28g S9a M4: a DECLARED in-process identity, where this used
        // to pass the literal "local". The literal was one of four sites that
        // manufactured an identity out of an absence, and a reader meeting it
        // in the ledger could not tell it from a session actually called that.
        return processMessage(jsonMessage, CallerIdentity.IN_PROCESS);
    }

    /**
     * Sprint 26, amended 28g S9a M4: the caller-scoped entry — {@code caller}
     * comes from the transport and flows to the tool registry (ledger +
     * learner events). It carries HOW the identity came to be, so a shared
     * resident-minted bucket is not read as one agent's session.
     */
    public String processMessage(String jsonMessage, CallerIdentity caller) {
        try {
            JsonRpcMessage request = objectMapper.readValue(jsonMessage, JsonRpcMessage.class);

            // Validate JSON-RPC version
            if (!"2.0".equals(request.getJsonrpc())) {
                return formatError(request.getId(),
                    JsonRpcMessage.JsonRpcError.INVALID_REQUEST,
                    "Invalid JSON-RPC version. Expected 2.0",
                    null);
            }

            // Handle request
            if (request.isRequest()) {
                return handleRequest(request, caller);
            }

            // Handle notification (no response needed)
            if (request.isNotification()) {
                handleNotification(request);
                return null;
            }

            // Unknown message type
            return formatError(request.getId(),
                JsonRpcMessage.JsonRpcError.INVALID_REQUEST,
                "Invalid message type",
                null);

        } catch (JsonProcessingException e) {
            log.error("Failed to parse JSON-RPC message", e);
            return formatError(null,
                JsonRpcMessage.JsonRpcError.PARSE_ERROR,
                "Parse error: " + e.getMessage(),
                null);
        } catch (Exception e) {
            log.error("Error processing message", e);
            return formatError(null,
                JsonRpcMessage.JsonRpcError.INTERNAL_ERROR,
                "Internal error: " + e.getMessage(),
                null);
        }
    }

    private String handleRequest(JsonRpcMessage request, CallerIdentity caller) {
        String method = request.getMethod();
        Object id = request.getId();
        JsonNode params = request.getParams();

        log.debug("Handling request: method={}, id={}", method, id);

        try {
            Object result = switch (method) {
                case "initialize" -> handleInitialize(params, caller);
                case "initialized" -> handleInitialized();
                case "tools/list" -> handleToolsList(params, caller);
                case "tools/call" -> handleToolsCall(params, caller);
                case "prompts/list" -> handlePromptsList();
                case "prompts/get" -> handlePromptsGet(params);
                case "shutdown" -> handleShutdown();
                default -> throw new MethodNotFoundException("Method not found: " + method);
            };

            return formatSuccess(id, result);

        } catch (MethodNotFoundException e) {
            return formatError(id,
                JsonRpcMessage.JsonRpcError.METHOD_NOT_FOUND,
                e.getMessage(),
                null);
        } catch (InvalidParamsException e) {
            return formatError(id,
                JsonRpcMessage.JsonRpcError.INVALID_PARAMS,
                e.getMessage(),
                null);
        } catch (Exception e) {
            log.error("Error handling request: " + method, e);
            return formatError(id,
                JsonRpcMessage.JsonRpcError.INTERNAL_ERROR,
                e.getMessage(),
                null);
        }
    }

    private void handleNotification(JsonRpcMessage notification) {
        String method = notification.getMethod();
        log.debug("Handling notification: method={}", method);

        switch (method) {
            case "notifications/cancelled" -> {
                // Client cancelled a request - log and ignore
                log.debug("Request cancelled by client");
            }
            case "initialized" -> {
                // Some clients send initialized as notification
                handleInitialized();
            }
            default -> log.warn("Unknown notification: {}", method);
        }
    }

    /**
     * MCP protocol versions this server is compatible with. We respond
     * with the client's requested version when it's in this set, falling
     * back to the latest entry otherwise. The basic JSON-RPC / tools
     * surface is identical across these versions; we just need to
     * negotiate a value the client will accept.
     *
     * <p>v1.8.6 (Sprint 14a hotfix): pre-v1.8.6 the server always
     * responded with the obsolete "2024-11-05" value, so clients that
     * required a newer spec (Claude Code v2.1.x and similar) disconnected
     * after initialize. Per the MCP spec, the server MUST respond with a
     * version the client supports or the client SHOULD disconnect.
     */
    static final String LATEST_PROTOCOL_VERSION = "2025-06-18";
    static final java.util.Set<String> SUPPORTED_PROTOCOL_VERSIONS = java.util.Set.of(
        "2024-11-05",
        "2025-03-26",
        "2025-06-18"
    );

    /**
     * Sprint 22 (MCP injector): the protocol-level GUIDE. Clients that honour the MCP
     * initialize {@code instructions} field (e.g. Claude Code) inject this into the
     * agent's context, so "use JAWATA, not grep/hand-edit for Java" travels with the
     * connection itself — not only via a deploy-written rule block, and in every client.
     * Kept tight (a long instruction is ignored) and pinned to the real tool surface.
     */
    static final String SERVER_INSTRUCTIONS = """
        JAWATA is compiler-accurate Java analysis + refactoring. For ANY Java semantic, structural, or runtime task, use JAWATA FIRST — not grep/rg, not a hand-edit, not a hand-rolled stopwatch, not debug-logging. HOW to drive each family, and the reflex each replaces:

        FIND / UNDERSTAND (grep misses/overmatches symbols):
        - Find a symbol -> search_symbols; callers/usages -> find_references / get_call_hierarchy; type members/hierarchy -> analyze / inspect; a definition -> go_to_definition.
        - Address symbols by fully-qualified name ('com.foo.Bar#method'); coordinates are 0-based; pass fields=[...] to trim large result rows.

        CHANGE (a hand-edit misses references):
        - Rename (updates ALL references) -> rename_symbol; move / extract / change a signature -> move / extract / change_method_signature; duplicate a class -> generate(kind=copy_class); any structural change -> refactoring(action=plan) then apply_plan.
        - STAGE before you apply: pass auto_apply=false to get the diff + a changeId, review it, THEN apply — every change is compile-verified and reversible via undo. A large or structural edit is flagged for architect review.
        - Compile / errors -> compile_workspace + get_diagnostics (the outcome gate).

        DIAGNOSE AT RUNTIME (adding debug-logging edits production code — the tool needs ZERO code change):
        - A bug / bad value / NPE -> debug: launch or attach, set a breakpoint or a probe (probe_set kind=logpoint, also field_watch / method_trace / conditional) and read LIVE values while the program keeps running. Hand-adding System.out/logger lines to diagnose is unnecessary and touches production code — debug gives the value without editing a line.

        MEASURE AT RUNTIME (a hand-rolled stopwatch edits production code — the tool needs ZERO code change):
        - Performance / a hotspot / latency -> profile: sample the running JVM and it names the hotspot as a symbol (hotspots / latency_seam / call_counts). A hand-added System.nanoTime/currentTimeMillis timer is unnecessary and touches production code — profile measures at runtime with none.

        grep is a FALLBACK ONLY — non-Java / non-semantic text (build files, configs, logs).""";

    /**
     * Handle initialize request - MCP handshake.
     */
    private Object handleInitialize(JsonNode params, CallerIdentity caller) {
        String requestedVersion = null;
        if (params != null) {
            JsonNode clientInfo = params.get("clientInfo");
            if (clientInfo != null) {
                clientName = clientInfo.has("name") ? clientInfo.get("name").asText() : "unknown";
                clientVersion = clientInfo.has("version") ? clientInfo.get("version").asText() : "unknown";
                log.info("Client connected: {} v{}", clientName, clientVersion);
                // Sprint 28b D1: remember which client this session is, for
                // the sanitized field recording's client attribution.
                if (clientDirectory != null) {
                    clientDirectory.record(caller.id(), clientName);
                }
            }
            JsonNode versionNode = params.get("protocolVersion");
            if (versionNode != null && versionNode.isTextual()) {
                requestedVersion = versionNode.asText();
            }
        }

        initialized = true;

        Map<String, Object> result = new LinkedHashMap<>();

        // Protocol-version negotiation: echo the client's requested
        // version when it's in our supported set; otherwise return our
        // latest. Pre-v1.8.6 this was hardcoded to "2024-11-05" and the
        // result was that clients targeting newer specs (Claude Code et
        // al.) hung up after initialize.
        String negotiated;
        if (requestedVersion != null && SUPPORTED_PROTOCOL_VERSIONS.contains(requestedVersion)) {
            negotiated = requestedVersion;
        } else {
            negotiated = LATEST_PROTOCOL_VERSION;
        }
        log.info("Protocol version: client requested {}, negotiated {}",
            requestedVersion == null ? "<none>" : requestedVersion, negotiated);
        result.put("protocolVersion", negotiated);

        // Server info
        Map<String, Object> serverInfo = new LinkedHashMap<>();
        serverInfo.put("name", "JAWATA");
        serverInfo.put("version", serverVersion());
        result.put("serverInfo", serverInfo);

        // Capabilities
        Map<String, Object> capabilities = new LinkedHashMap<>();
        capabilities.put("tools", Map.of());  // We support tools
        // Sprint 28h S14 (D21): prompts are advertised only while a seat is there to offer, so a client is never told of a list that is empty.
        // The seat folder is asked again on every call, so a seat written after this handshake is found by a client that asks anyway.
        org.jawata.mcp.engine.PromptSource source = prompts;
        if (source != null && !source.list().isEmpty()) {
            capabilities.put("prompts", Map.of("listChanged", false));
        }
        result.put("capabilities", capabilities);

        // Sprint 22 (MCP injector): the protocol-level guide — "use JAWATA, not grep".
        // Clients that honour the initialize `instructions` field inject it into context.
        // Sprint 28a (D11): plus this server's own workspace roster, so an agent facing
        // several jawata servers can pick the right one BEFORE its first search.
        String identity = org.jawata.mcp.models.WorkspaceIdentity.describe();
        result.put("instructions", identity == null
            ? SERVER_INSTRUCTIONS
            : SERVER_INSTRUCTIONS + "\n\n" + identity);

        return result;
    }

    /**
     * Server version for the initialize handshake, resolved from the OSGi
     * bundle manifest. Falls back to the JAR Implementation-Version, then
     * "unknown" on plain-classpath runtimes (unit tests) — never hardcoded.
     * Public so HealthCheckTool (different package) reports the same value
     * the initialize handshake does (bugs.md #14).
     */
    public static String serverVersion() {
        try {
            Bundle bundle = FrameworkUtil.getBundle(McpProtocolHandler.class);
            if (bundle != null) {
                return bundle.getVersion().toString();
            }
        } catch (NoClassDefFoundError ignored) {
            // OSGi framework classes absent on a plain classpath.
        }
        String implementationVersion =
            McpProtocolHandler.class.getPackage().getImplementationVersion();
        return implementationVersion != null ? implementationVersion : "unknown";
    }

    /**
     * Handle initialized notification - client acknowledged handshake.
     */
    private Object handleInitialized() {
        log.info("Client initialization complete");
        return null;
    }

    /**
     * Handle tools/list - return available tools.
     * @param params the request's parameters; a client that names a limit in their {@code _meta} is given definitions cut to it (28h z67,
     *               see {@link ToolDefinitionFit})
     */
    private Object handleToolsList(JsonNode params, CallerIdentity caller) {
        Map<String, Object> result = new LinkedHashMap<>();
        // 28h-bugfixes 1a M2: main is not sent the tool its switch takes away, hire while off and the shell while on
        java.util.Set<String> hidden = caller == null ? java.util.Set.of() : org.jawata.mcp.execution.PrincipalGrant.hidden(caller.id());
        List<Map<String, Object>> definitions = tools.getToolDefinitions().stream()
            .filter(definition -> !hidden.contains(String.valueOf(definition.get("name"))))
            // 28h-bugfixes 1a M7: a consultant is sent the tools that read
            .filter(definition -> caller == null
                || !org.jawata.mcp.execution.ConsultAccess.hidden(caller.id(), String.valueOf(definition.get("name"))))
            // 28h-bugfixes 2b_1 M7: a hired session is sent the tools its role lists and the gate of its step, and no others; the call is refused at the choke all the same
            .filter(definition -> toolListChecks == null || caller == null
                || toolListChecks.mayList(caller, String.valueOf(definition.get("name")))).toList();
        result.put("tools", ToolDefinitionFit.fitAll(definitions, ToolDefinitionFit.limitOf(params, ToolDefinitionFit.META_KEY),
            ToolDefinitionFit.limitOf(params, ToolDefinitionFit.META_TOTAL_KEY), ToolDefinitionFit.onlyOf(params)));
        return result;
    }

    /**
     * Handle prompts/list - the seats on offer now (Sprint 28h S14, D21). Not found while no prompt source is wired, the answer a client gets
     * from a server that has no prompts.
     */
    private Object handlePromptsList() throws MethodNotFoundException {
        org.jawata.mcp.engine.PromptSource source = prompts;
        if (source == null) {
            throw new MethodNotFoundException("Method not found: prompts/list");
        }
        List<Map<String, Object>> listed = new ArrayList<>();
        for (org.jawata.mcp.engine.PromptSource.Prompt prompt : source.list()) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("name", prompt.name());
            row.put("title", prompt.title());
            row.put("description", prompt.description());
            listed.add(row);
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("prompts", listed);
        return result;
    }

    /**
     * Handle prompts/get - one seat's text as the single user message of the prompt. A name no seat has is an invalid parameter, as the
     * protocol says, so a host sees the difference between "no such prompt" and "no such method".
     */
    private Object handlePromptsGet(JsonNode params) throws InvalidParamsException, MethodNotFoundException {
        org.jawata.mcp.engine.PromptSource source = prompts;
        if (source == null) {
            throw new MethodNotFoundException("Method not found: prompts/get");
        }
        JsonNode nameNode = params == null ? null : params.get("name");
        if (nameNode == null || !nameNode.isTextual()) {
            throw new InvalidParamsException("Missing or invalid 'name' parameter");
        }
        String name = nameNode.asText();
        String text = source.text(name)
            .orElseThrow(() -> new InvalidParamsException("Unknown prompt: " + name));
        String description = source.list().stream()
            .filter(prompt -> prompt.name().equals(name))
            .map(org.jawata.mcp.engine.PromptSource.Prompt::description)
            .findFirst().orElse("");
        Map<String, Object> content = new LinkedHashMap<>();
        content.put("type", "text");
        content.put("text", text);
        Map<String, Object> message = new LinkedHashMap<>();
        message.put("role", "user");
        message.put("content", content);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("description", description);
        result.put("messages", List.of(message));
        return result;
    }

    /**
     * Step E5b: a call whose {@code _meta} names a window ({@code jawata/window}) or a working folder ({@code jawata/cwd}) hands them, with the
     * chat's id ({@code jawata/root}), to the engine's declaration before the tool runs. A call with no such {@code _meta}, from a caller that
     * is not one the client supplied, or with no declaration installed changes nothing; a declaration that fails is logged and the call goes on.
     */
    private void declareTheWindowOfTheCall(JsonNode meta, CallerIdentity caller) {
        CallWindowDeclaration declaration = this.callWindows;
        if (declaration == null || caller == null || caller.origin() != CallerIdentity.Origin.CLIENT_SUPPLIED
                || meta == null || !meta.isObject()) {
            return;
        }
        String window = metaText(meta, "jawata/window");
        String cwd = metaText(meta, "jawata/cwd");
        if (window == null && cwd == null) {
            return;
        }
        try {
            declaration.declare(caller.id(), metaText(meta, "jawata/root"), window, cwd);
        } catch (RuntimeException e) {
            log.warn("The window a tools/call carried could not be declared; the call goes on as it is: {}", e.toString());
        }
    }

    private static String metaText(JsonNode meta, String key) {
        JsonNode value = meta.get(key);
        return value != null && value.isTextual() && !value.asText().isBlank() ? value.asText() : null;
    }

    /**
     * Handle tools/call - execute a tool.
     */
    private Object handleToolsCall(JsonNode params, CallerIdentity caller)
            throws InvalidParamsException, MethodNotFoundException {
        if (params == null) {
            throw new InvalidParamsException("Missing params");
        }

        JsonNode nameNode = params.get("name");
        if (nameNode == null || !nameNode.isTextual()) {
            throw new InvalidParamsException("Missing or invalid 'name' parameter");
        }
        String toolName = nameNode.asText();

        JsonNode arguments = params.get("arguments");

        log.debug("Calling tool: {} with arguments: {}", toolName, arguments);

        declareTheWindowOfTheCall(params.get("_meta"), caller);

        try {
            java.util.Optional<String> readOnly = caller == null ? java.util.Optional.empty()
                : org.jawata.mcp.execution.ConsultAccess.refuse(caller.id(), toolName, arguments);
            Object toolResult = readOnly.isPresent()
                ? org.jawata.mcp.models.ToolResponse.error("CONSULT_IS_READ_ONLY", readOnly.get(), "answer from what you can read; main makes the changes")
                : tools.callTool(toolName, arguments, caller);

            // MCP expects content array format for tool results
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("content", new Object[] {
                Map.of(
                    "type", "text",
                    "text", objectMapper.writeValueAsString(toolResult)
                )
            });

            return result;
        } catch (ToolNotFoundException e) {
            // The registry's own text, not a rebuilt one: it carries the "Did you mean" pointer
            // for a retired name, and rebuilding the bare form here is what kept it from every
            // client (REL44-35).
            throw new MethodNotFoundException(e.getMessage());
        } catch (JsonProcessingException e) {
            throw new RuntimeException("Failed to serialize tool result", e);
        }
    }

    /**
     * Handle shutdown request.
     */
    private Object handleShutdown() {
        log.info("Shutdown requested");
        return null;
    }

    /**
     * Format a successful response.
     */
    private String formatSuccess(Object id, Object result) {
        try {
            JsonRpcMessage response = JsonRpcMessage.successResponse(id, result);
            return objectMapper.writeValueAsString(response);
        } catch (JsonProcessingException e) {
            log.error("Failed to serialize response", e);
            return formatError(id,
                JsonRpcMessage.JsonRpcError.INTERNAL_ERROR,
                "Failed to serialize response",
                null);
        }
    }

    /**
     * Format an error response.
     */
    private String formatError(Object id, int code, String message, Object data) {
        try {
            JsonRpcMessage response = JsonRpcMessage.errorResponse(id, code, message, data);
            return objectMapper.writeValueAsString(response);
        } catch (JsonProcessingException e) {
            log.error("Failed to serialize error response", e);
            // Fallback to hardcoded error
            return "{\"jsonrpc\":\"2.0\",\"id\":" + id + ",\"error\":{\"code\":-32603,\"message\":\"Internal error\"}}";
        }
    }

    public boolean isInitialized() {
        return initialized;
    }

    public String getClientName() {
        return clientName;
    }

    public String getClientVersion() {
        return clientVersion;
    }

    // Exception classes
    public static class MethodNotFoundException extends Exception {
        public MethodNotFoundException(String message) {
            super(message);
        }
    }

    public static class InvalidParamsException extends Exception {
        public InvalidParamsException(String message) {
            super(message);
        }
    }
}
