package org.jawata.mcp.tools.project;

import com.fasterxml.jackson.databind.ObjectMapper;

import org.jawata.mcp.engine.ProjectLoadingState;
import org.jawata.mcp.execution.HireRegistry;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.mcp.tools.HealthCheckTool;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

class HealthCheckAgentsTest {

    private HealthCheckTool tool;
    private ObjectMapper objectMapper;

    @BeforeEach
    void setUp() {
        tool = new HealthCheckTool(() -> true, () -> 56,
            () -> ProjectLoadingState.LOADED, () -> null);
        objectMapper = new ObjectMapper();
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> getData(ToolResponse r) { return (Map<String, Object>) r.getData(); }

    @Test
    @DisplayName("health_check answers a whole-number agents equal to the engine's running hire count")
    void agentsIsTheRunningCount() {
        Map<String, Object> data = getData(tool.execute(objectMapper.createObjectNode()));
        assertInstanceOf(Integer.class, data.get("agents"));
        assertEquals(HireRegistry.shared().runningCount(), data.get("agents"));
    }

    @Test
    @DisplayName("two registered hires add two to agents, and ending both restores the earlier count")
    void agentsFollowsRegisteredHires() {
        int before = (Integer) getData(tool.execute(objectMapper.createObjectNode())).get("agents");
        HireRegistry.Registration first = HireRegistry.shared().begin(
            "health-agents-test-a", "brief a", "task a", "health-agents-test", Optional.empty());
        HireRegistry.Registration second = HireRegistry.shared().begin(
            "health-agents-test-b", "brief b", "task b", "health-agents-test", Optional.empty());
        try {
            int during = (Integer) getData(tool.execute(objectMapper.createObjectNode())).get("agents");
            assertEquals(before + 2, during);
        } finally {
            second.close();
            first.close();
        }
        int after = (Integer) getData(tool.execute(objectMapper.createObjectNode())).get("agents");
        assertEquals(before, after);
    }

    @Test
    @DisplayName("agents stands in the same answer map as version and startedAt")
    void agentsSitsBesideVersionAndStartedAt() {
        Map<String, Object> data = getData(tool.execute(objectMapper.createObjectNode()));
        assertTrue(data.containsKey("agents"), "agents key");
        assertTrue(data.containsKey("version"), "version key");
        assertTrue(data.containsKey("startedAt"), "startedAt key");
    }
}
