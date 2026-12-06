package org.jawata.mcp.tools.navigation;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.jawata.mcp.fixtures.TestProjectHelper;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.mcp.tools.FindReferencesTool;
import org.jawata.resident.workspace.JdtServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 28h-bugfixes row z145 — REPRODUCTION. {@code find_references} on a method named {@code of} answered
 * INTERNAL_ERROR 'UnsupportedOperationException at IntersectionTypeBinding18.getPackage' for the whole
 * answer, because JDT's engine threw while resolving ONE file whose inferred type is an intersection type.
 *
 * <p>The fixture is a copy of simple-maven with extra sources written before the load: a class
 * {@code Grant} with a static method {@code of(String)} returning {@code Optional<Boolean>}, whose
 * {@code hidden} method calls it unqualified with the chain and lambda conditional of
 * {@code PrincipalGrant#hidden}, and an ordinary caller of it.</p>
 */
class FindReferencesIntersectionTypeTest {

    private static final String DIR = "src/main/java/com/example/z145/";

    @RegisterExtension
    TestProjectHelper helper = new TestProjectHelper();

    private final ObjectMapper mapper = new ObjectMapper();
    private FindReferencesTool tool;

    @BeforeEach
    void setUp() throws Exception {
        Path copy = helper.copyFixture("simple-maven");
        Files.createDirectories(copy.resolve(DIR));
        write(copy, "Grant.java", """
            package com.example.z145;

            import java.util.Map;
            import java.util.Optional;
            import java.util.Set;
            import java.util.concurrent.ConcurrentHashMap;

            public final class Grant {
                private static final Map<String, Boolean> GRANTS = new ConcurrentHashMap<>();

                private Grant() {
                }

                public static Optional<Boolean> of(String callerKey) {
                    return callerKey == null ? Optional.empty() : Optional.ofNullable(GRANTS.get(callerKey));
                }

                public static Set<String> hidden(String callerKey) {
                    return of(callerKey).map(on -> on ? Set.of("shell") : Set.of("hire")).orElse(Set.of());
                }
            }
            """);
        // CONTROL: an ordinary call of Grant#of, nothing inferred as an intersection.
        write(copy, "OrdinaryCaller.java", """
            package com.example.z145;

            public class OrdinaryCaller {
                public boolean first() {
                    return Grant.of("first").orElse(false);
                }
            }
            """);

        // Shape PrincipalBrain:543: Optional.of(conditional).filter(lambda).
        write(copy, "OptionalOfConditional.java", """
            package com.example.z145;

            import java.util.Optional;

            public class OptionalOfConditional {
                private String sessionFailure = "";
                private String modelFailure = "";

                public Optional<String> loadFailure() {
                    return Optional.of(sessionFailure.isEmpty() ? modelFailure : sessionFailure).filter(why -> !why.isEmpty());
                }
            }
            """);
        // Shape HireWatch:416: Stream.of(nested conditional, second argument).filter(lambda).
        write(copy, "StreamOfConditional.java", """
            package com.example.z145;

            public class StreamOfConditional {
                public String said(String why, boolean timedOut, String check) {
                    return java.util.stream.Stream.of(why.isBlank() ? (timedOut ? "its time ran out" : "") : why, check)
                        .filter(part -> !part.isBlank()).collect(java.util.stream.Collectors.joining("; "));
                }
            }
            """);
        // Shape LspHints:302: Map.of with a conditional string and a List.of of mixed argument types.
        write(copy, "MapOfMixed.java", """
            package com.example.z145;

            import java.util.List;
            import java.util.Map;

            public class MapOfMixed {
                private static final String SHOW_IMPLEMENTATIONS = "a";
                private static final String SHOW_REFERENCES = "b";

                public Object command(boolean implementations, int count, String noun, String uri, int line, int character) {
                    return Map.of("title", count == 1 ? "1 " + noun : count + " " + noun + "s",
                        "command", implementations ? SHOW_IMPLEMENTATIONS : SHOW_REFERENCES,
                        "arguments", List.of(uri, line, character));
                }
            }
            """);

        // Shape ExperienceMaintenance:98 / ScopedJdtService:278 / JavaTestRuntime:72: method references named of.
        write(copy, "OfMethodReferences.java", """
            package com.example.z145;

            import java.nio.file.Path;
            import java.util.List;
            import java.util.Optional;
            import java.util.function.Supplier;
            import java.util.stream.Stream;

            public class OfMethodReferences {
                private final Supplier<List<String>> defaultRoots;

                OfMethodReferences(Supplier<List<String>> roots) {
                    this.defaultRoots = roots == null ? List::of : roots;
                }

                public List<Integer> listed(Optional<Integer> one) {
                    return one.map(List::of).orElse(List.of());
                }

                public List<Path> paths(Stream<String> names) {
                    return names.map(Path::of).distinct().toList();
                }

                public List<String> roots() {
                    return Optional.<List<String>>empty().orElseGet(List::of);
                }
            }
            """);

        JdtServiceImpl service = helper.disposeAfter(new JdtServiceImpl());
        service.loadProject(copy);
        tool = new FindReferencesTool(() -> service);
    }

    private static void write(Path copy, String name, String text) throws Exception {
        Files.writeString(copy.resolve(DIR + name), text);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> dataOf(ToolResponse response) {
        return (Map<String, Object>) response.getData();
    }

    private ToolResponse referencesOfGrantOf() {
        ObjectNode args = mapper.createObjectNode();
        args.put("symbol", "com.example.z145.Grant#of");
        return tool.execute(args);
    }

    @Test
    @DisplayName("z145 (a): a method named of is searched although another file infers an intersection type")
    void aSearchForOfAnswersAlthoughAnotherFileInfersAnIntersectionType() {
        ToolResponse response = referencesOfGrantOf();

        assertTrue(response.isSuccess(),
            () -> "the search must answer, not INTERNAL_ERROR for the whole answer: " + response.getError());
    }

    @Test
    @DisplayName("z145 (b): the ordinary call of Grant#of in its own file is found")
    @SuppressWarnings("unchecked")
    void theOrdinaryCallIsStillFound() {
        ToolResponse response = referencesOfGrantOf();

        assertTrue(response.isSuccess(), () -> "the search must answer: " + response.getError());
        List<Map<String, Object>> references = (List<Map<String, Object>>) dataOf(response).get("references");
        assertFalse(references.isEmpty(), "Grant#of has an ordinary caller");
        assertEquals(1, references.stream()
            .filter(r -> String.valueOf(r.get("filePath")).contains("OrdinaryCaller")).count());
    }
}
