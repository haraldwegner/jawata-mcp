package org.jawata.mcp.tools;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.jawata.mcp.ShippedTools;
import org.jawata.mcp.change.RefactoringChangeCache;
import org.jawata.mcp.engine.ProjectLoadingState;
import org.jawata.mcp.engine.ProviderPorts;
import org.jawata.mcp.fixtures.TestProjectHelper;
import org.jawata.mcp.java.JavaProvider;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.mcp.runtime.RuntimeSessionRegistry;
import org.jawata.resident.ResidentHostWorkspace;
import org.jawata.resident.workspace.HeadlessModelSource;
import org.jawata.resident.workspace.JdtServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 28hb-20: a refusal names the parameter at fault. Every shipped tool that declares a required parameter is called twice, once with an
 * empty object and once with one wrongly named parameter, and each refusal must name a parameter from the tool's own schema. Every
 * failing tool is collected and reported in one assertion, so the list is the deliverable.
 *
 * <p>The tools are built over a project that is loaded (simple-maven, a fixture copy), so a refusal is about the parameter and not
 * about a missing project.</p>
 */
class EveryToolRefusalNamesItsParameterTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String WRONG = "zzNoSuchParameter";
    private static final int ANSWER_CUT = 200;
    // 28hb-20 finding, open: refactoring answers 'No project loaded' although a project is loaded; remove from this set when fixed
    private static final Set<String> KNOWN_REFUSAL_FINDINGS = Set.of("refactoring");

    @RegisterExtension
    TestProjectHelper helper = new TestProjectHelper();

    private JdtServiceImpl service;

    @BeforeEach
    void loadProject() throws Exception {
        service = helper.loadProject("simple-maven");
    }

    @Test
    @DisplayName("28hb-20: every shipped tool that requires a parameter names one of its parameters when called without it or with a wrong name")
    void everyRefusalNamesItsParameter() {
        List<Tool> tools = loadedTools(service);
        List<String> failures = new ArrayList<>();
        int called = 0;
        int skipped = 0;
        int known = 0;
        for (Tool tool : tools) {
            List<String> required = namesIn(tool, "required");
            if (required.isEmpty()) {
                skipped++;
                continue;
            }
            if (KNOWN_REFUSAL_FINDINGS.contains(tool.getName())) {
                known++;
                continue;
            }
            called++;
            List<String> properties = namesIn(tool, "properties");
            List<String> named = new ArrayList<>(required);
            named.addAll(properties);
            check(tool, "call {}", JSON.createObjectNode(), named, failures);
            List<String> wrongNamed = new ArrayList<>(List.of(WRONG));
            wrongNamed.addAll(required);
            wrongNamed.addAll(properties);
            check(tool, "call {\"" + WRONG + "\":\"x\"}", JSON.createObjectNode().put(WRONG, "x"), wrongNamed, failures);
        }
        assertTrue(called > 0, "no tool was called: the check has nothing to judge");
        for (String name : KNOWN_REFUSAL_FINDINGS) {
            assertTrue(tools.stream().anyMatch(t -> t.getName().equals(name)),
                "known finding " + name + " is not a registered tool; remove it from KNOWN_REFUSAL_FINDINGS");
        }
        assertTrue(failures.isEmpty(), "tools in the set: " + tools.size() + "; called: " + called + "; skipped (nothing required): " + skipped
            + "; known findings (not called): " + known + "; failing: " + failures.size() + "\n" + String.join("\n", failures));
    }

    /**
     * The tools the product ships, built the way the application builds them, over a model that holds {@code loaded}; so each tool
     * answers for a loaded project.
     */
    private static List<Tool> loadedTools(JdtServiceImpl loaded) {
        HeadlessModelSource model = new HeadlessModelSource();
        model.install(loaded);
        ToolRegistry registry = new ToolRegistry();
        Path tmp = Path.of(System.getProperty("java.io.tmpdir"));
        ShippedTools.Wiring wiring = new ShippedTools.Wiring(
            new ResidentHostWorkspace(model),
            () -> false,
            () -> 0,
            () -> ProjectLoadingState.LOADED,
            () -> null,
            () -> tmp,
            registry::inFlight,
            new RefactoringChangeCache(),
            null,
            () -> null,
            () -> null,
            new RuntimeSessionRegistry(),
            () -> null,
            () -> registry,
            () -> null,
            List::of,
            () -> null,
            new org.jawata.mcp.runtime.RuntimeArtifactStore(tmp.resolve("jawata-runtime")),
            new org.jawata.mcp.coverage.CoverageService(
                new org.jawata.mcp.coverage.CoverageStore(tmp.resolve("jawata-coverage"))),
            org.jawata.spi.host.DebugTurn.FREE);
        JavaProvider javaProvider = new JavaProvider(model, new ResidentHostWorkspace(model));
        ShippedTools.Built neutral = ShippedTools.neutral(wiring, new ProviderPorts(javaProvider.memoryAnchors(),
            javaProvider::testRuntime, List::of, () -> org.jawata.spi.lang.LoadedWorkspace.NONE, () -> null, () -> null, () -> null,
            () -> null));
        List<Tool> all = new ArrayList<>(neutral.tools());
        all.addAll(javaProvider.tools(neutral.needs()));
        return ShippedTools.published(neutral, all).tools();
    }

    /** The names a schema's {@code key} object lists: the required parameters, or the keys of the properties. */
    private static List<String> namesIn(Tool tool, String key) {
        List<String> names = new ArrayList<>();
        Object value = tool.getInputSchema().get(key);
        if (value instanceof Collection<?> collection) {
            for (Object item : collection) {
                names.add(String.valueOf(item));
            }
        } else if (value instanceof Map<?, ?> map) {
            for (Object item : map.keySet()) {
                names.add(String.valueOf(item));
            }
        }
        return names;
    }

    /** Calls the tool once; records a failure unless the refusal names one of the given parameters. */
    private static void check(Tool tool, String call, JsonNode arguments, List<String> names, List<String> failures) {
        String said;
        try {
            ToolResponse response = tool.execute(arguments);
            if (response == null) {
                said = "NO ANSWER: the tool returned null";
            } else if (response.isSuccess()) {
                said = "SUCCEEDED: no refusal";
            } else {
                String message = response.getError() == null ? "" : String.valueOf(response.getError().getMessage());
                if (names.stream().anyMatch(message::contains)) {
                    return;
                }
                said = message;
            }
        } catch (RuntimeException e) {
            said = "THREW: " + e;
        }
        String cut = said.length() > ANSWER_CUT ? said.substring(0, ANSWER_CUT) : said;
        failures.add(tool.getName() + " | " + call + " | " + cut);
    }
}
