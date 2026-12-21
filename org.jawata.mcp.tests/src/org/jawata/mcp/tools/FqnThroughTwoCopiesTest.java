package org.jawata.mcp.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import org.jawata.mcp.change.RefactoringChangeCache;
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
 * P3 Step 5 (row 28i-R11main-7): a symbol written as a fully qualified name resolves its type through the view's findType, so with two
 * loaded copies that both declare the type, a call with no project key is refused as AMBIGUOUS_TYPE, and a call with a key answers the
 * copy the key names. Copy A is the default project; copy B is a plain file copy of A's folder whose SharedHelper gains {@code onlyInB}.
 */
class FqnThroughTwoCopiesTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String SYMBOL = "com.example.SharedHelper#value";
    private static final String FILE = "src/main/java/com/example/SharedHelper.java";

    @RegisterExtension
    TestProjectHelper fixtures = new TestProjectHelper();

    /** The two loaded copies: the service, A's key, B's key, A's folder and B's folder. */
    private record Copies(JdtServiceImpl service, String aKey, String bKey, Path aDir, Path bDir) {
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
        return new Copies(service, aKey, bKey, aDir, bDir);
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

    @Test
    @DisplayName("find_references by symbol with no key, while two loaded copies declare the type, is refused as AMBIGUOUS_TYPE naming both keys")
    void findReferencesWithNoKeyIsRefusedWhileTwoCopiesDeclareTheType() throws Exception {
        Copies c = twoCopies();
        ObjectNode args = JSON.createObjectNode().put("symbol", SYMBOL);
        ToolResponse response = new FindReferencesTool(() -> c.service).execute(args);

        assertFalse(response.isSuccess(), "find_references with no key answered success while two copies declare the type: " + describe(response));
        assertEquals("AMBIGUOUS_TYPE", String.valueOf(response.getError().getCode()), "wrong refusal: " + describe(response));
        String text = response.getError().getMessage() + " " + response.getError().getHint();
        assertTrue(text.contains(c.aKey) && text.contains(c.bKey), "the refusal does not name both keys: " + describe(response));
    }

    @Test
    @DisplayName("rename by symbol with no key, while two loaded copies declare the type, is refused as AMBIGUOUS_TYPE and changes neither copy")
    void renameWithNoKeyIsRefusedWhileTwoCopiesDeclareTheType() throws Exception {
        Copies c = twoCopies();
        ObjectNode args = JSON.createObjectNode().put("symbol", SYMBOL).put("newName", "amountRenamed");
        ToolResponse response = new RenameSymbolTool(() -> c.service, new RefactoringChangeCache(), () -> null).execute(args);

        assertFalse(response.isSuccess(), "rename with no key answered success while two copies declare the type: " + describe(response));
        assertEquals("AMBIGUOUS_TYPE", String.valueOf(response.getError().getCode()), "wrong refusal: " + describe(response));
        assertFalse(Files.readString(c.aDir.resolve(FILE)).contains("amountRenamed"), "copy A's SharedHelper was renamed despite the refusal");
        assertFalse(Files.readString(c.bDir.resolve(FILE)).contains("amountRenamed"), "copy B's SharedHelper was renamed despite the refusal");
    }

    @Test
    @DisplayName("find_references by symbol naming a member only copy B has: with copy A's key it is refused, with copy B's key it answers success")
    void findReferencesWithEachCopysKeyStaysInThatCopy() throws Exception {
        Copies c = twoCopies();
        String symbol = "com.example.SharedHelper#onlyInB";
        ObjectNode withA = JSON.createObjectNode().put("symbol", symbol).put("projectKey", c.aKey);
        ToolResponse keyedToA = new FindReferencesTool(() -> c.service).execute(withA);
        assertFalse(keyedToA.isSuccess(), "asked with copy A's key " + c.aKey + " for a member only copy B has, the call answered success: " + describe(keyedToA));

        ObjectNode withB = JSON.createObjectNode().put("symbol", symbol).put("projectKey", c.bKey);
        ToolResponse keyedToB = new FindReferencesTool(() -> c.service).execute(withB);
        assertTrue(keyedToB.isSuccess(), "asked with copy B's key " + c.bKey + " for its own member, the call was refused: " + describe(keyedToB));
    }
}
