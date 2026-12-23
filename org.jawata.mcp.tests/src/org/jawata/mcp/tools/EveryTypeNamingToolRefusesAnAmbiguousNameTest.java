package org.jawata.mcp.tools;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Stream;

import org.jawata.mcp.ShippedTools;
import org.jawata.mcp.engine.ProviderPorts;
import org.jawata.mcp.fixtures.InertShippedTools;
import org.jawata.mcp.fixtures.TestProjectHelper;
import org.jawata.mcp.java.JavaProvider;
import org.jawata.mcp.models.ErrorInfo;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.resident.workspace.JdtServiceImpl;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * P3 Step 9 (row 28i-R11main-7): every published tool that names a type, asked with the name of a type two loaded copies
 * hold and with no key and no file, refuses the name as ambiguous or refuses another required parameter. No tool answers
 * success about the type. The tools are derived from the registry's published definitions, never from a hand list.
 */
class EveryTypeNamingToolRefusesAnAmbiguousNameTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String TYPE = "com.example.SharedHelper";
    private static final String SYMBOL = TYPE + "#value";
    private static final String FILE = "src/main/java/com/example/SharedHelper.java";

    private static final String NO_TYPE_ADDRESS = "answers about the workspace, takes no Java type address";

    /**
     * Calls excused from the violation rule, keyed by {@code tool#value}, or {@code tool#*} for every value of the tool. A call
     * whose key is here is printed as EXEMPT and is not a violation whatever it answers; an entry no derived call matches is stale.
     */
    private static final Map<String, String> EXEMPTION = Map.of(
        "inspect#classpath", NO_TYPE_ADDRESS,
        "inspect#project_structure", NO_TYPE_ADDRESS,
        "inspect#di_registrations", NO_TYPE_ADDRESS,
        "inspect#landmarks", NO_TYPE_ADDRESS,
        "inspect#suite_policy", NO_TYPE_ADDRESS,
        "inspect#impacted_tests", NO_TYPE_ADDRESS,
        "experience#*", "its symbol is a knowledge-store cue, not a Java type address",
        "quick_fix#suggest_imports", "takes a simple name, not a type address, and searches only the one project it is given "
            + "(ImportCandidates.inProject: service.getJavaProject()); a residual of row 28i-R11main-7, see the evidence");

    @RegisterExtension
    TestProjectHelper fixtures = new TestProjectHelper();

    @Test
    @DisplayName("every published tool naming a type refuses the ambiguous name, and the derivation finds the known type tools")
    void everyTypeNamingToolRefusesAnAmbiguousName() throws Exception {
        JdtServiceImpl service = twoCopies();
        ToolRegistry registry = registryOver(service);

        Set<String> derived = new TreeSet<>();
        Set<String> matched = new TreeSet<>();
        List<String> violations = new ArrayList<>();
        for (Map<String, Object> definition : registry.getToolDefinitions()) {
            String name = String.valueOf(definition.get("name"));
            Map<?, ?> properties = properties(definition.get("inputSchema"));
            if (!properties.containsKey("typeName") && !properties.containsKey("symbol")) {
                continue;
            }
            derived.add(name);
            for (ObjectNode arguments : argumentSets(properties)) {
                String value = valueOf(arguments);
                String choice = choiceOf(arguments);
                String key = exemptionFor(name, value);
                if (key != null) {
                    matched.add(key);
                }
                String code;
                String message;
                try {
                    ToolResponse response = registry.callTool(name, arguments);
                    if (response.isSuccess()) {
                        code = "success";
                        message = "";
                    } else {
                        ErrorInfo error = response.getError();
                        code = error.getCode();
                        message = String.valueOf(error.getMessage());
                    }
                    if (name.equals("quick_fix") && "suggest_imports".equals(value)) {
                        System.out.println("SUGGEST_IMPORTS-ANSWER: " + JSON.writeValueAsString(response.getData()));
                    }
                } catch (Exception e) {
                    code = "THREW " + e.getClass().getSimpleName();
                    message = String.valueOf(e.getMessage());
                }
                System.out.println("COVERED: " + name + "#" + choice + " -> " + code);
                String reason = key == null ? null : EXEMPTION.get(key);
                if (reason != null) {
                    System.out.println("EXEMPT: " + name + "#" + value + " -> " + code + ": " + reason);
                    continue;
                }
                boolean refused = "AMBIGUOUS_TYPE".equals(code) || "INVALID_PARAMETER".equals(code);
                if (!refused) {
                    String start = message.length() > 120 ? message.substring(0, 120) : message;
                    violations.add(name + " " + arguments + " -> " + code + ": " + start);
                }
            }
        }

        assertTrue(violations.isEmpty(),
            violations.size() + " violating call(s), each answered something other than AMBIGUOUS_TYPE or INVALID_PARAMETER:\n"
                + String.join("\n", violations));
        Set<String> stale = new TreeSet<>(EXEMPTION.keySet());
        stale.removeAll(matched);
        assertTrue(stale.isEmpty(), "exemption entries that no derived call exercised (stale): " + stale);
        assertTrue(derived.containsAll(List.of("inspect", "find_references", "rename_symbol")),
            "the derivation did not find the known type tools; derived: " + derived);
    }

    /** The two loaded copies: copy A of simple-maven, and copy B, a plain file copy whose SharedHelper gains onlyInB. */
    private JdtServiceImpl twoCopies() throws Exception {
        JdtServiceImpl service = fixtures.loadProjectCopy("simple-maven");
        Path aDir = fixtures.getTempDirectory().resolve("simple-maven");
        Path bDir = fixtures.getTempDirectory().resolve("simple-maven-b");
        copyTree(aDir, bDir);
        Path bHelper = bDir.resolve(FILE);
        Files.writeString(bHelper, Files.readString(bHelper).replace("public int value() {",
            "public int onlyInB() {\n        return 7;\n    }\n\n    public int value() {"));
        service.addProject(bDir);
        return service;
    }

    private static void copyTree(Path from, Path to) throws IOException {
        try (Stream<Path> walk = Files.walk(from)) {
            for (Path source : walk.toList()) {
                Path target = to.resolve(from.relativize(source).toString());
                if (Files.isDirectory(source)) {
                    Files.createDirectories(target);
                } else {
                    Files.copy(source, target, StandardCopyOption.REPLACE_EXISTING);
                }
            }
        }
    }

    /** A registry that publishes the shipped tools over the two-copy service, through the public publish. */
    private static ToolRegistry registryOver(JdtServiceImpl service) {
        ToolRegistry registry = new ToolRegistry();
        ShippedTools.Wiring wiring = InertShippedTools.wiring(registry);
        JavaProvider javaProvider = new JavaProvider(() -> service);
        ShippedTools.Built neutral = ShippedTools.neutral(wiring, org.jawata.mcp.fixtures.PortsForTests.of(javaProvider.memoryAnchors(),
            javaProvider::testRuntime, java.util.List::of, () -> org.jawata.spi.lang.LoadedWorkspace.NONE,
            () -> null, () -> null, () -> null, files -> null, () -> javaProvider.navigation(null).stream().toList(),
            () -> java.util.List.of(javaProvider.language())));
        List<Tool> all = new ArrayList<>(neutral.tools());
        all.addAll(javaProvider.tools(neutral.needs()));
        registry.publish(ShippedTools.published(neutral, all).tools());
        return registry;
    }

    /** The properties of a published input schema, or none when the schema has no properties. */
    private static Map<?, ?> properties(Object inputSchema) {
        if (inputSchema instanceof Map<?, ?> schema && schema.get("properties") instanceof Map<?, ?> props) {
            return props;
        }
        return Map.of();
    }

    /** The argument sets for one tool: typeName and/or symbol, and one set per enum value of kind or action. */
    private static List<ObjectNode> argumentSets(Map<?, ?> properties) {
        ObjectNode base = JSON.createObjectNode();
        if (properties.containsKey("typeName")) {
            base.put("typeName", TYPE);
        }
        if (properties.containsKey("symbol")) {
            base.put("symbol", SYMBOL);
        }
        List<ObjectNode> sets = new ArrayList<>();
        boolean enumerated = false;
        for (String choice : List.of("kind", "action")) {
            if (properties.get(choice) instanceof Map<?, ?> prop && prop.get("enum") instanceof List<?> values) {
                enumerated = true;
                for (Object value : values) {
                    ObjectNode with = base.deepCopy();
                    with.put(choice, String.valueOf(value));
                    sets.add(with);
                }
            }
        }
        if (!enumerated) {
            sets.add(base);
        }
        return sets;
    }

    /** The value a call names for its kind or action, or the empty string when it names none. */
    private static String valueOf(ObjectNode arguments) {
        for (String choice : List.of("kind", "action")) {
            if (arguments.has(choice)) {
                return arguments.get(choice).asText();
            }
        }
        return "";
    }

    /** The label of one call: the enum value it names, or a dash when the call names none. */
    private static String choiceOf(ObjectNode arguments) {
        for (String choice : List.of("kind", "action")) {
            if (arguments.has(choice)) {
                return choice + "=" + arguments.get(choice).asText();
            }
        }
        return "-";
    }

    /** The exemption key that excuses a call of this tool with this value, or null when none does. */
    private static String exemptionFor(String tool, String value) {
        if (EXEMPTION.containsKey(tool + "#" + value)) {
            return tool + "#" + value;
        }
        if (EXEMPTION.containsKey(tool + "#*")) {
            return tool + "#*";
        }
        return null;
    }
}
