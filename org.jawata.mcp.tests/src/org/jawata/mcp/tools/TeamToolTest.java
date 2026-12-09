package org.jawata.mcp.tools;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Collection;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import org.jawata.mcp.models.ToolResponse;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Phase 2b_1 item 6: the {@code team} tool holds the two things a lead says to the hires under it, {@code ask} and {@code widen}, which were
 * actions of the hire tool. The shape is read here the way {@code tools/list} reads it, from the registry's definition of the tool.
 */
class TeamToolTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @Test
    @DisplayName("item 6: the team tool is published with the actions ask and widen, and action is required")
    @SuppressWarnings("unchecked")
    void theTeamToolIsPublishedWithAskAndWiden() {
        ToolRegistry registry = new ToolRegistry();
        registry.register(new TeamTool());
        Map<String, Object> definition = registry.getToolDefinitions().stream()
            .filter(published -> "team".equals(published.get("name"))).findFirst().orElseThrow();
        Map<String, Object> schema = (Map<String, Object>) definition.get("inputSchema");
        Map<String, Object> action = (Map<String, Object>) ((Map<String, Object>) schema.get("properties")).get("action");

        assertAll(
            () -> assertEquals(Set.of("ask", "widen"), new HashSet<>((Collection<?>) action.get("enum")), "the actions: " + action),
            () -> assertTrue(((Collection<?>) schema.get("required")).contains("action"), "required: " + schema.get("required")));
    }

    @Test
    @DisplayName("item 6, moved from the hire tool: an ask without a question is refused naming question")
    void askWithoutAQuestionIsRefusedNamingQuestion() {
        ToolResponse refused = new TeamTool().execute(JSON.createObjectNode().put("action", "ask"));

        assertAll(
            () -> assertFalse(refused.isSuccess(), "an ask without a question was answered"),
            () -> assertTrue(String.valueOf(refused.getError()).contains("question"), String.valueOf(refused.getError())));
    }

    @Test
    @DisplayName("item 6, moved from the hire tool: a widen without a hireId is refused naming hireId")
    void widenWithoutAHireIdIsRefusedNamingHireId() {
        ToolResponse refused = new TeamTool().execute(JSON.createObjectNode().put("action", "widen"));

        assertAll(
            () -> assertFalse(refused.isSuccess(), "a widen without a hireId was answered"),
            () -> assertTrue(String.valueOf(refused.getError()).contains("hireId"), String.valueOf(refused.getError())));
    }

    @Test
    @DisplayName("item 6: an action that is neither ask nor widen is refused naming action")
    void anyOtherActionIsRefusedNamingAction() {
        ToolResponse refused = new TeamTool().execute(JSON.createObjectNode().put("action", "hire"));

        assertAll(
            () -> assertFalse(refused.isSuccess(), "an action of the hire tool was answered by the team tool"),
            () -> assertTrue(String.valueOf(refused.getError()).contains("action"), String.valueOf(refused.getError())));
    }
}
