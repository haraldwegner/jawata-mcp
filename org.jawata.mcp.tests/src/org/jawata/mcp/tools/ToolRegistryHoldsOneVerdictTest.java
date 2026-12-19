package org.jawata.mcp.tools;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import org.jawata.mcp.engine.BoundLanguages;
import org.jawata.mcp.engine.BoundLanguagesTest;
import org.jawata.mcp.engine.EngineStateStandIn;
import org.jawata.mcp.engine.EngineWhiteboard;
import org.jawata.mcp.field.ClientDirectory;
import org.jawata.mcp.field.FieldEvent;
import org.jawata.mcp.field.FieldPile;
import org.jawata.mcp.field.FieldRecorder;
import org.jawata.mcp.learn.EventTap;
import org.jawata.mcp.learn.SessionLedger;
import org.jawata.mcp.models.CallerIdentity;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.spi.lang.LoadedWorkspace.ProjectInfo;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Sprint 28i, R1.1 step 5.4 repair (M2): the registry asks for the applicability verdict once per call and holds it, and a verdict that cannot
 * be computed is a refusal that says so, never a skip. Stand-in tools and bound languages; no engine.
 */
class ToolRegistryHoldsOneVerdictTest {

    private static final ObjectMapper OM = new ObjectMapper();
    private static final JsonNode NO_ARGUMENTS = OM.createObjectNode();
    private static final String UNDECIDED_HINT = "The engine could not read which languages hold a project; ask again, or read health_check.";

    private final AtomicInteger executed = new AtomicInteger();

    @BeforeEach
    void noEngine() {
        EngineStateStandIn.reset();
    }

    @AfterEach
    void noEngineAgain() {
        EngineStateStandIn.reset();
    }

    private Tool stand(String name, Set<String> languages) {
        return new Tool() {
            @Override public String getName() {
                return name;
            }
            @Override public String getDescription() {
                return "a counting stand-in for a tool of the languages " + languages;
            }
            @Override public Map<String, Object> getInputSchema() {
                return Map.of();
            }
            @Override public Set<String> languages() {
                return languages;
            }
            @Override public boolean stampsWhatItSearched(JsonNode arguments) {
                return ToolRegistry.isReadOnly(name);
            }
            @Override public ToolResponse execute(JsonNode arguments) {
                executed.incrementAndGet();
                return ToolResponse.success(Map.of("ran", true));
            }
        };
    }

    /** The language bound with one project for each key, in the order given. */
    private static BoundLanguages boundWithProjects(String language, String... keys) {
        ProjectInfo[] projects = new ProjectInfo[keys.length];
        for (int i = 0; i < keys.length; i++) {
            projects[i] = BoundLanguagesTest.project(keys[i], Path.of("/tmp/" + keys[i]));
        }
        EngineWhiteboard board = new EngineWhiteboard();
        board.bindProvider(new BoundLanguagesTest.StandProvider(language, BoundLanguagesTest.workspace(projects), Set.of("x.build")));
        return BoundLanguages.over(board, null);
    }

    private static BoundLanguages cannotBeRead() {
        throw new IllegalStateException("the providers cannot be read");
    }

    @Test
    @DisplayName("a successful read-only language call stamps the projects of the verdict taken before the tool ran, and asks the supplier once")
    void theStampComesFromTheVerdictTakenBeforeTheToolRan() throws Exception {
        AtomicInteger asked = new AtomicInteger();
        ToolRegistry registry = new ToolRegistry();
        registry.register(stand("get_things", Set.of("x")));
        registry.setLanguages(() -> asked.incrementAndGet() == 1 ? boundWithProjects("x", "p1") : boundWithProjects("x", "p2"));

        ToolResponse response = registry.callTool("get_things", NO_ARGUMENTS);

        JsonNode projects = OM.valueToTree(response).path("meta").path("searched").path("x").path("projects");
        assertAll(
            () -> assertTrue(response.isSuccess(), String.valueOf(response.getError())),
            () -> assertEquals(1, asked.get(), "the bound languages were asked for more than once in one call"),
            () -> assertEquals("[\"p1\"]", projects.toString(), "the stamp names the projects of another verdict than the one before the tool ran"));
    }

    @Test
    @DisplayName("a supplier that throws refuses the call of a tool of a language with APPLICABILITY_UNDECIDED, naming the tool and the exception, and the tool never runs")
    void aSupplierThatThrowsRefusesTheCall() throws Exception {
        ToolRegistry registry = new ToolRegistry();
        registry.register(stand("x_tool", Set.of("x")));
        registry.setLanguages(ToolRegistryHoldsOneVerdictTest::cannotBeRead);

        ToolResponse response = registry.callTool("x_tool", NO_ARGUMENTS);

        assertFalse(response.isSuccess(), "the call was answered although its applicability could not be judged");
        assertAll(
            () -> assertEquals("APPLICABILITY_UNDECIDED", response.getError().getCode()),
            () -> assertEquals("The applicability of x_tool could not be judged (java.lang.IllegalStateException: the providers cannot be read), "
                + "so the call is refused.", response.getError().getMessage()),
            () -> assertEquals(UNDECIDED_HINT, response.getError().getHint()),
            () -> assertEquals(0, executed.get(), "the tool ran although its applicability could not be judged"));
    }

    @Test
    @DisplayName("a tool with no language is unaffected by a supplier that throws")
    void aToolWithNoLanguageIsUnaffected() throws Exception {
        ToolRegistry registry = new ToolRegistry();
        registry.register(stand("free_tool", Set.of()));
        registry.setLanguages(ToolRegistryHoldsOneVerdictTest::cannotBeRead);

        ToolResponse response = registry.callTool("free_tool", NO_ARGUMENTS);

        assertAll(() -> assertTrue(response.isSuccess(), String.valueOf(response.getError())), () -> assertEquals(1, executed.get()));
    }

    @Test
    @DisplayName("the undecided refusal is a finished call like any other: one shape in the field pile, naming the tool and the code")
    void theUndecidedRefusalReachesTheFieldPile(@TempDir Path dir) throws Exception {
        FieldPile pile = new FieldPile(dir);
        ClientDirectory clients = new ClientDirectory();
        clients.record("session-9", "claude-code");
        EventTap tap = new EventTap(new SessionLedger(), null);
        tap.setFieldRecorder(new FieldRecorder(pile, clients, "3.11.0"));
        ToolRegistry registry = new ToolRegistry();
        registry.setEventTap(tap);
        registry.register(stand("x_tool", Set.of("x")));
        registry.setLanguages(ToolRegistryHoldsOneVerdictTest::cannotBeRead);

        ToolResponse response = registry.callTool("x_tool", OM.createObjectNode().put("typeName", "com.acme.Ledger"),
            CallerIdentity.supplied("session-9"));

        List<FieldEvent> events = pile.fold();
        assertEquals("APPLICABILITY_UNDECIDED", response.getError().getCode());
        assertEquals(1, events.size(), "the refused call lands exactly one shape in the pile");
        assertTrue(events.get(0).shapeKey().startsWith("x_tool"), events.get(0).shapeKey());
        assertTrue(events.get(0).shapeKey().contains("APPLICABILITY_UNDECIDED"), events.get(0).shapeKey());
        assertFalse(events.get(0).ok());
    }
}
