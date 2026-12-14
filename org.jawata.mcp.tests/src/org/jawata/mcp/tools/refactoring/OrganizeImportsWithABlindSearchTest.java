package org.jawata.mcp.tools.refactoring;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.eclipse.core.runtime.preferences.IEclipsePreferences;
import org.eclipse.core.runtime.preferences.InstanceScope;
import org.eclipse.jdt.core.manipulation.JavaManipulation;
import org.jawata.mcp.change.RefactoringChangeCache;
import org.jawata.mcp.fixtures.TestProjectHelper;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.mcp.tools.OrganizeImportsTool;
import org.jawata.mcp.tools.shared.HeadlessJdtConfig;
import org.jawata.resident.workspace.JdtServiceImpl;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * 28h-bugfixes 2e W20a (row 28hb-257): {@code organize_imports} keeps what the file still uses, does not guess a JDK name, and does not
 * call a file with unresolved names compile-verified.
 *
 * <p>The row was seen on a real file: the tool removed three imports a lambda's body used, added a Gradle class for the JDK's
 * {@code UncheckedIOException}, left two JDK names unresolved and answered {@code compileVerified: true}. Measured again on the running
 * engine: its name search returned no JDK type at all (a second tool, the symbol search, confirmed it), so every decision the import
 * engine takes from that search was taken blind. A name it cannot find it drops, with the import that named it; a name it finds once it
 * adds, whoever else has it.</p>
 *
 * <p>A search that does not return a JDK package is made here on purpose, through the type filter the search collector reads
 * ({@code org.eclipse.jdt.ui.typefilter.enabled}). Each test that needs it also asserts that it took, on a name only the JDK has.</p>
 */
class OrganizeImportsWithABlindSearchTest {

    private static final String TYPE_FILTER = "org.eclipse.jdt.ui.typefilter.enabled";

    @RegisterExtension
    TestProjectHelper helper = new TestProjectHelper();

    @AfterEach
    void theSearchSeesEverythingAgain() {
        HeadlessJdtConfig.ensureInitialized();
        InstanceScope.INSTANCE.getNode(JavaManipulation.getPreferenceNodeId()).remove(TYPE_FILTER);
    }

    /** From here on the name search returns no type of these packages, as the running engine's returned none of the JDK's. */
    private static void theSearchDoesNotReturn(String packages) {
        HeadlessJdtConfig.ensureInitialized();
        IEclipsePreferences node = InstanceScope.INSTANCE.getNode(JavaManipulation.getPreferenceNodeId());
        node.put(TYPE_FILTER, packages);
    }

    private Path written(JdtServiceImpl service, String path, String body) throws Exception {
        Path file = service.getProjectRoot().resolve("src/main/java/" + path);
        Files.createDirectories(file.getParent());
        Files.writeString(file, body);
        new org.jawata.resident.workspace.OwnedReconciler(() -> service).syncBeforeCall();
        return file;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> organized(JdtServiceImpl service, Path file) {
        ObjectNode args = new ObjectMapper().createObjectNode();
        args.put("filePath", file.toString());
        ToolResponse response = new OrganizeImportsTool(() -> service, new RefactoringChangeCache()).execute(args);
        assertTrue(response.isSuccess(), "organize_imports failed: " + response.getError());
        return (Map<String, Object>) response.getData();
    }

    @Test
    @DisplayName("2e W20a: an import whose name the file still uses stays when its type cannot be found: one of a type that is not on the classpath, used inside a lambda")
    void anImportTheFileStillUsesStaysWhenItsTypeCannotBeFound() throws Exception {
        JdtServiceImpl service = helper.loadProjectCopy("simple-maven");
        Path file = written(service, "com/example/KeepsWhatItUses.java", """
            package com.example;

            import com.acme.Gone;
            import java.util.Set;

            public class KeepsWhatItUses {
                Runnable later = () -> Gone.create();
            }
            """);

        Map<String, Object> data = organized(service, file);
        String after = Files.readString(file);

        assertAll(
            () -> assertTrue(after.contains("import com.acme.Gone;"), "THE CLAIM: the import of a name the file still uses was removed: " + after),
            () -> assertFalse(after.contains("import java.util.Set;"), "CONTROL: an import nothing uses was kept, so nothing was organized: " + after),
            () -> assertEquals(1, data.get("importsRemoved"), "the import that was kept is counted as removed: " + data));
    }

    @Test
    @DisplayName("2e W20a: with a search that returns no JDK type, an import a lambda's body uses stays although the lambda's own type is unresolved")
    void anImportALambdaUsesStaysWhenTheSearchDoesNotSeeTheJdk() throws Exception {
        JdtServiceImpl service = helper.loadProjectCopy("simple-maven");
        theSearchDoesNotReturn("java.net.*;java.util.function.*;java.util.*");
        Path file = written(service, "com/example/LambdaUses.java", """
            package com.example;

            import java.net.URI;

            public class LambdaUses {
                BiFunction<String, String, Object> call = (tool, arguments) -> URI.create(tool + arguments);
                LinkedHashMap<String, String> names;
            }
            """);

        organized(service, file);
        String after = Files.readString(file);

        assertAll(
            () -> assertFalse(after.contains("import java.util.LinkedHashMap;"),
                "CONTROL: the search of this test was to return no JDK type, and it returned one: " + after),
            () -> assertTrue(after.contains("import java.net.URI;"), "THE CLAIM: the import the lambda's body uses was removed: " + after));
    }

    @Test
    @DisplayName("2e W20a: a name the JDK also has is not guessed: where the search returns only another library's class of that name, it is declined with both named, and no import is added")
    @SuppressWarnings("unchecked")
    void aNameTheJdkAlsoHasIsNotGuessed() throws Exception {
        JdtServiceImpl service = helper.loadProjectCopy("simple-maven");
        written(service, "org/gradle/api/UncheckedIOException.java", "package org.gradle.api;\n\npublic class UncheckedIOException extends RuntimeException {\n}\n");
        theSearchDoesNotReturn("java.io.*;java.util.*");
        Path file = written(service, "com/example/NamesAJdkClass.java", """
            package com.example;

            public class NamesAJdkClass {
                UncheckedIOException failure;
                LinkedHashMap<String, String> names;
            }
            """);

        Map<String, Object> data = organized(service, file);
        String after = Files.readString(file);
        List<Map<String, Object>> declined = (List<Map<String, Object>>) data.getOrDefault("declinedAmbiguous", List.of());

        assertAll(
            () -> assertFalse(after.contains("import java.util.LinkedHashMap;"),
                "CONTROL: the search of this test was to return no JDK type, and it returned one: " + after),
            () -> assertFalse(after.contains("import org.gradle.api.UncheckedIOException;"), "THE CLAIM: another library's class was imported for a name the JDK has: " + after),
            () -> assertTrue(declined.stream().anyMatch(entry -> "UncheckedIOException".equals(entry.get("name"))
                    && String.valueOf(entry.get("candidates")).contains("java.io.UncheckedIOException")
                    && String.valueOf(entry.get("candidates")).contains("org.gradle.api.UncheckedIOException")),
                "the name is not declined with the JDK's class and the other one both named: " + data));
    }

    @Test
    @DisplayName("2e W20a: an answer that leaves a name unresolved does not say the compile was verified, and says why")
    void anAnswerWithUnresolvedNamesDoesNotSayTheCompileWasVerified() throws Exception {
        JdtServiceImpl service = helper.loadProjectCopy("simple-maven");
        Path file = written(service, "com/example/StillBroken.java", """
            package com.example;

            public class StillBroken {
                ArrayList<String> made = new ArrayList<>();

                int biggest(int a, int b) {
                    return max(a, b);
                }
            }
            """);

        Map<String, Object> data = organized(service, file);

        assertAll(
            () -> assertEquals(1, data.get("importsAdded"), "CONTROL: the import that can be added was not added, so nothing was applied: " + data),
            () -> assertTrue(String.valueOf(data.get("unresolved")).contains("max"), "CONTROL: the name no import fixes is not reported: " + data),
            () -> assertEquals(false, data.get("compileVerified"), "THE CLAIM: a file with an unresolved name is called compile-verified: " + data),
            () -> assertTrue(String.valueOf(data.get("verificationNote")).contains("unresolved"), "the answer does not say why the compile is not verified: " + data));
    }
}
