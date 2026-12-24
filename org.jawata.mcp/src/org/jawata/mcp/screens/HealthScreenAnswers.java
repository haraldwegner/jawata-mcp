package org.jawata.mcp.screens;

import java.util.Set;

import org.jawata.mcp.engine.ToolCalls;
import org.jawata.mcp.engine.ToolNotFoundException;
import org.jawata.mcp.models.ToolResponse;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * The two health calls of the screens (28l S6, group 2), answered from the engine's health_check answer: resolutionStatus is the projects
 * that cannot be used as they are, and engineVersions is the engine's version and start time. The studio's own workspace name and URL
 * are its configuration, not the engine's, so they are left to the studio.
 */
public final class HealthScreenAnswers {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static final Set<String> CALLS = Set.of("resolutionStatus", "engineVersions");

    private final ToolCalls tools;

    public HealthScreenAnswers(ToolCalls tools) {
        this.tools = tools;
    }

    /** The names of the calls this answers. */
    public Set<String> names() {
        return CALLS;
    }

    /**
     * @param call the call's name, one of {@link #names()}
     * @param args the call's arguments as the screen sends them (none are used)
     * @return the answer, in the shape the screen reads
     * @throws IllegalArgumentException for a name this does not answer
     * @throws IllegalStateException    when the engine does not answer its health
     */
    public JsonNode answer(String call, JsonNode args) {
        return switch (call) {
            case "resolutionStatus" -> resolutionStatus();
            case "engineVersions" -> engineVersions();
            default -> throw new IllegalArgumentException(call + " is not a call the health screens make.");
        };
    }

    /** The projects that are unresolved or unhealthy, with the count of all projects and the workspace's own health and warning. */
    private JsonNode resolutionStatus() {
        JsonNode body = health();
        JsonNode workspace = body.path("workspace");
        JsonNode rows = workspace.path("projects");
        ObjectNode out = JSON.createObjectNode();
        ArrayNode projects = out.putArray("projects");
        for (JsonNode row : rows) {
            long unresolved = row.path("unresolvedDependencyCount").asLong(0);
            boolean healthy = row.path("healthy").asBoolean(true);
            if (unresolved == 0 && healthy) {
                continue;
            }
            projects.addObject().put("project_key", row.path("projectKey").isTextual() ? row.path("projectKey").asText() : "<unnamed>")
                .put("project_path", row.path("projectPath").asText(""))
                .put("unresolved", (int) unresolved).put("healthy", healthy)
                .put("problem", textOrNull(row.path("problem"))).put("remedy", textOrNull(row.path("remedy")));
        }
        out.put("reachable", true);
        out.put("project_count", rows.size());
        out.put("healthy", workspace.path("healthy").asBoolean(true));
        out.put("warning", textOrNull(workspace.path("warning")));
        out.putNull("error");
        return out;
    }

    /** The engine's version and the time it started, each null when the engine leaves it empty. */
    private JsonNode engineVersions() {
        JsonNode body = health();
        ObjectNode out = JSON.createObjectNode();
        out.put("version", nonBlankOrNull(body.path("version")));
        out.put("startedAt", nonBlankOrNull(body.path("startedAt")));
        return out;
    }

    private JsonNode health() {
        ToolResponse response;
        try {
            response = tools.callTool("health_check", JSON.createObjectNode());
        } catch (ToolNotFoundException notPublished) {
            throw new IllegalStateException("health_check is not a tool this engine publishes.", notPublished);
        }
        if (!response.isSuccess()) {
            throw new IllegalStateException(response.getError() == null ? "The engine did not answer." : response.getError().getMessage());
        }
        return JSON.valueToTree(response.getData());
    }

    private static String textOrNull(JsonNode node) {
        return node.isTextual() ? node.asText() : null;
    }

    private static String nonBlankOrNull(JsonNode node) {
        return node.isTextual() && !node.asText().isBlank() ? node.asText() : null;
    }
}
