package org.jawata.mcp.tools;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.jawata.mcp.engine.BoundLanguages;
import org.jawata.mcp.engine.EngineWhiteboard;
import org.jawata.mcp.field.ClientDirectory;
import org.jawata.mcp.field.FieldEvent;
import org.jawata.mcp.field.FieldPile;
import org.jawata.mcp.field.FieldRecorder;
import org.jawata.mcp.learn.EventTap;
import org.jawata.mcp.learn.SessionLedger;
import org.jawata.mcp.models.CallerIdentity;
import org.jawata.mcp.models.ToolResponse;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A call the one applicability check refuses (NOT_APPLICABLE) is a finished call like any other:
 * it lands one shape in the field pile, and the pile never holds the call's arguments.
 */
class ANotApplicableRefusalIsRecordedInTheFieldPileTest {

    private static final ObjectMapper OM = new ObjectMapper();
    private static final String SYMBOL = "com.acme.SecretLedger";

    private static Tool stand(String name, Set<String> languages, boolean requiresProject) {
        return new Tool() {
            @Override public String getName() {
                return name;
            }
            @Override public String getDescription() {
                return "a stand-in tool of the languages " + languages;
            }
            @Override public Map<String, Object> getInputSchema() {
                return Map.of();
            }
            @Override public Set<String> languages() {
                return languages;
            }
            @Override public boolean requiresProject() {
                return requiresProject;
            }
            @Override public ToolResponse execute(JsonNode arguments) {
                return ToolResponse.success(Map.of("ran", true));
            }
        };
    }

    /** A registry whose calls are recorded into the given pile by the production tap, with no language bound at all. */
    private static ToolRegistry registryRecordingInto(FieldPile pile, Tool tool) {
        ClientDirectory clients = new ClientDirectory();
        clients.record("session-9", "claude-code");
        FieldRecorder recorder = new FieldRecorder(pile, clients, "3.11.0");
        EventTap tap = new EventTap(new SessionLedger(), null);
        tap.setFieldRecorder(recorder);
        ToolRegistry registry = new ToolRegistry();
        registry.setEventTap(tap);
        registry.register(tool);
        registry.setLanguages(() -> BoundLanguages.over(new EngineWhiteboard(), null));
        return registry;
    }

    @Test
    void aRefusedCallLandsExactlyOneShapeNamingTheToolWithNotApplicable(@TempDir Path dir) throws Exception {
        FieldPile pile = new FieldPile(dir);
        ToolRegistry registry = registryRecordingInto(pile, stand("x_tool", Set.of("x"), true));

        ToolResponse response = registry.callTool("x_tool",
            OM.createObjectNode().put("typeName", SYMBOL), CallerIdentity.supplied("session-9"));
        assertEquals("NOT_APPLICABLE", response.getError().getCode());

        List<FieldEvent> events = pile.fold();
        assertEquals(1, events.size(), "the refused call lands exactly one shape in the pile");
        FieldEvent event = events.get(0);
        assertTrue(event.shapeKey().startsWith("x_tool"), "the shape names the tool: " + event.shapeKey());
        assertTrue(event.shapeKey().contains("NOT_APPLICABLE"), "the shape carries the code: " + event.shapeKey());
        assertFalse(event.ok());
    }

    @Test
    void thePileHoldsNoPartOfTheRefusedCallsArguments(@TempDir Path dir) throws Exception {
        FieldPile pile = new FieldPile(dir);
        ToolRegistry registry = registryRecordingInto(pile, stand("x_tool", Set.of("x"), true));

        registry.callTool("x_tool",
            OM.createObjectNode().put("typeName", SYMBOL), CallerIdentity.supplied("session-9"));

        assertEquals(1, pile.fold().size(), "the refused call is in the pile, so the absence below is not vacuous");
        String text = Files.readString(dir.resolve(FieldPile.FILE_NAME));
        assertFalse(text.contains(SYMBOL), "the symbol of the arguments appears nowhere in the pile: " + text);
    }

    @Test
    void aCallThatAppliesAndSucceedsLandsOneOkShape(@TempDir Path dir) throws Exception {
        FieldPile pile = new FieldPile(dir);
        ToolRegistry registry = registryRecordingInto(pile, stand("free_tool", Set.of(), false));

        registry.callTool("free_tool",
            OM.createObjectNode().put("typeName", SYMBOL), CallerIdentity.supplied("session-9"));

        List<FieldEvent> events = pile.fold();
        assertEquals(1, events.size(), "the control call lands exactly one shape in the pile");
        assertTrue(events.get(0).ok(), "the control call is recorded as ok");
    }
}
