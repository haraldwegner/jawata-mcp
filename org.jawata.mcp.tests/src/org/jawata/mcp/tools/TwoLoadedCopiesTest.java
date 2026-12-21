package org.jawata.mcp.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import org.jawata.mcp.fixtures.TestProjectHelper;
import org.jawata.mcp.models.ErrorInfo;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.resident.workspace.JdtServiceImpl;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * P3 Step 1 (row 28i-R11main-7): which loaded project answers a type name, when two loaded projects hold the same type.
 * Copy A is the default project and is loaded first; copy B is a plain file copy of A's folder whose SharedHelper gains
 * {@code onlyInB}. Cases (a), (b) and (c) are red today; (d) is the one-copy answer that must not change.
 */
class TwoLoadedCopiesTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String TYPE = "com.example.SharedHelper";
    private static final String FILE = "src/main/java/com/example/SharedHelper.java";

    @RegisterExtension
    TestProjectHelper fixtures = new TestProjectHelper();

    /** The two loaded copies: the service, A's key, B's key and B's folder. */
    private static final class Copies {
        final JdtServiceImpl service;
        final String aKey;
        final String bKey;
        final Path bDir;

        Copies(JdtServiceImpl service, String aKey, String bKey, Path bDir) {
            this.service = service;
            this.aKey = aKey;
            this.bKey = bKey;
            this.bDir = bDir;
        }
    }

    private Copies twoCopies() throws Exception {
        JdtServiceImpl service = fixtures.loadProjectCopy("simple-maven");
        Path aDir = fixtures.getTempDirectory().resolve("simple-maven");
        String aKey = service.projectKeys().iterator().next();
        Path bDir = fixtures.getTempDirectory().resolve("simple-maven-b");
        copyTree(aDir, bDir);
        Path bHelper = bDir.resolve(FILE);
        Files.writeString(bHelper, Files.readString(bHelper).replace("public int value() {",
            "public int onlyInB() {\n        return 7;\n    }\n\n    public int value() {"));
        String bKey = service.addProject(bDir).projectKey();
        return new Copies(service, aKey, bKey, bDir);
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

    private static String describe(ToolResponse response) {
        if (response.isSuccess()) {
            return "success";
        }
        ErrorInfo error = response.getError();
        return error.getCode() + ": " + error.getMessage() + " hint: " + error.getHint();
    }

    private static List<String> methodNames(ToolResponse response) {
        List<String> names = new ArrayList<>();
        if (response.getData() instanceof Map<?, ?> data && data.get("methods") instanceof List<?> rows) {
            for (Object row : rows) {
                names.add(String.valueOf(((Map<?, ?>) row).get("name")));
            }
        }
        return names;
    }

    @Test
    @DisplayName("a: source asked with either copy's key is that copy's source, attributed to the key asked, and contains onlyInB exactly when the key is B's")
    void sourceAskedWithTheKeyOfACopyIsThatCopysSourceWhicheverKeyIsAsked() throws Exception {
        Copies c = twoCopies();
        for (String key : List.of(c.aKey, c.bKey)) {
            ObjectNode args = JSON.createObjectNode()
                .put("kind", "source")
                .put("typeName", TYPE)
                .put("projectKey", key)
                .put("whole", true);
            ToolResponse response = new InspectTool(() -> c.service).execute(args);

            assertTrue(response.isSuccess(), "asked with key " + key + ", refused: " + describe(response));
            Map<?, ?> data = (Map<?, ?>) response.getData();
            String source = String.valueOf(data.get("source"));
            assertEquals(key, data.get("projectKey"), "asked with key " + key + ", the source is attributed to another copy; filePath: " + data.get("filePath"));
            assertEquals(key.equals(c.bKey), source.contains("onlyInB"), "asked with key " + key + ", the source has onlyInB " + source.contains("onlyInB") + "; projectKey: " + data.get("projectKey") + ", filePath: " + data.get("filePath"));
        }
    }

    @Test
    @DisplayName("b: members asked with no key and no file, while two copies hold the type, are refused as AMBIGUOUS_TYPE naming both keys")
    void membersAskedWithNoKeyAreAmbiguousNamingBothCopies() throws Exception {
        Copies c = twoCopies();
        ObjectNode args = JSON.createObjectNode().put("typeName", TYPE);
        ToolResponse response = new GetTypeMembersTool(() -> c.service).execute(args);

        assertFalse(response.isSuccess(), "answered from one copy instead of refusing: " + describe(response));
        assertEquals("AMBIGUOUS_TYPE", response.getError().getCode());
        ErrorInfo error = response.getError();
        String rendered = error.getMessage() + " " + error.getHint();
        assertTrue(rendered.contains(c.aKey) && rendered.contains(c.bKey),
            "the refusal does not name both keys (" + c.aKey + ", " + c.bKey + "): " + rendered);
    }

    @Test
    @DisplayName("c: members asked with a file of copy B and no key are B's members")
    void membersAskedWithAFileOfACopyAreThatCopysMembers() throws Exception {
        Copies c = twoCopies();
        ObjectNode args = JSON.createObjectNode()
            .put("kind", "type_members")
            .put("typeName", TYPE)
            .put("filePath", c.bDir.resolve(FILE).toString());
        ToolResponse response = new InspectTool(() -> c.service).execute(args);

        assertTrue(response.isSuccess(), "refused: " + describe(response));
        String answer = String.valueOf(response.getData());
        assertTrue(answer.contains("onlyInB"), "the members are the other copy's, not B's: " + answer);
    }

    @Test
    @DisplayName("d: with only copy A loaded, members asked with only the type name are A's members, exactly [value]")
    void oneLoadedCopyIsTodaysAnswer() throws Exception {
        JdtServiceImpl service = fixtures.loadProjectCopy("simple-maven");
        ObjectNode args = JSON.createObjectNode().put("typeName", TYPE);
        ToolResponse response = new GetTypeMembersTool(() -> service).execute(args);

        assertTrue(response.isSuccess(), "refused: " + describe(response));
        assertEquals(List.of("value"), methodNames(response));
    }
}
