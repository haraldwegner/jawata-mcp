package org.jawata.mcp.tools;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collection;
import java.util.Comparator;
import java.util.Map;

import org.jawata.core.host.HostProcesses;
import org.jawata.mcp.learn.PlanLedger;
import org.jawata.mcp.runtime.RuntimeArtifactStore;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 28h-bugfixes row 28hb-141 (S9b, item 1): a lead's first hire call was refused only because it carried no {@code steps}, and the published
 * hire tool never said a hire needs them. The rule is read here the way {@code tools/list} reads it, from the registry's definition of the tool
 * "hire", and not from the tool's own fields. Since Phase 2b_1 item 6 asking and widening are the {@code team} tool's, the hire tool only hires,
 * so {@code required} lists {@code steps}, the steps text says so, and the schema has no {@code action}, {@code hireId} or {@code question}.
 */
class HireToolPublishesItsStepsRuleTest {

    private static final String RULE = "at least one gate; a hire with none is refused";

    private Path dir;

    @BeforeEach
    void setUp() throws Exception {
        dir = Files.createTempDirectory("jawata-hire-steps-rule-");
    }

    @AfterEach
    void tearDown() throws Exception {
        try (var walk = Files.walk(dir)) {
            walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
        }
    }

    /** The definition of the tool "hire" as the registry publishes it. */
    private Map<String, Object> publishedHire() {
        ToolRegistry registry = new ToolRegistry();
        registry.register(new HireTool(HostProcesses.system(), new RuntimeArtifactStore(dir.resolve("artifacts")), new PlanLedger(),
            () -> null, () -> registry));
        return registry.getToolDefinitions().stream().filter(definition -> "hire".equals(definition.get("name"))).findFirst().orElseThrow();
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> schemaOfHire() {
        return (Map<String, Object>) publishedHire().get("inputSchema");
    }

    @Test
    @DisplayName("28hb-141 (1a): the description of the published tool says a hire needs at least one gate")
    void theToolDescriptionSaysAHireNeedsAtLeastOneGate() {
        String description = String.valueOf(publishedHire().get("description"));

        assertTrue(description.contains(RULE), "the description of 'hire' names the rule, it reads: " + description);
    }

    @Test
    @DisplayName("28hb-141 (1b): the steps parameter is described as REQUIRED, and says what a hire needs")
    @SuppressWarnings("unchecked")
    void theStepsParameterIsDescribedAsRequiredForAHire() {
        Map<String, Object> properties = (Map<String, Object>) schemaOfHire().get("properties");
        Map<String, Object> steps = (Map<String, Object>) properties.get("steps");
        assertNotNull(steps, "the schema has a steps property");
        String description = String.valueOf(steps.get("description"));

        assertTrue(description.startsWith("REQUIRED: at least one gate"), "it starts with the word REQUIRED, it reads: " + description);
        assertTrue(description.contains(RULE), "it names the rule, it reads: " + description);
    }

    @Test
    @DisplayName("28hb-141 (1c), item 6: steps are required, and the hire tool has no property action, hireId or question: asking and widening are the team tool's")
    @SuppressWarnings("unchecked")
    void stepsAreRequiredAndHireHasNoActionProperty() {
        Map<String, Object> schema = schemaOfHire();
        Object required = schema.get("required");
        Map<String, Object> properties = (Map<String, Object>) schema.get("properties");

        assertAll(
            () -> assertTrue(required instanceof Collection<?> listed && listed.contains("steps"), "required must list steps; it reads: " + required),
            () -> assertFalse(properties.containsKey("action"), "the hire tool still has the property action"),
            () -> assertFalse(properties.containsKey("hireId"), "the hire tool still has the property hireId"),
            () -> assertFalse(properties.containsKey("question"), "the hire tool still has the property question"));
    }
}
