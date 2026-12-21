package org.jawata.mcp.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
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
 * P3 Step 8 (row 28i-R11main-7): the call's file breaks the tie between loaded projects that declare the same type.
 * Copy A is the default project; copy B is a plain file copy of A's folder whose SharedHelper gains {@code onlyInB}.
 * A third project (a copy of compile-clean) is loaded in one case; it does not declare the type.
 */
class FileBreaksTheTieTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String TYPE = "com.example.SharedHelper";
    private static final String SYMBOL = "com.example.SharedHelper#onlyInB";
    private static final String FILE = "src/main/java/com/example/SharedHelper.java";

    @RegisterExtension
    TestProjectHelper fixtures = new TestProjectHelper();

    /** The two loaded copies: the service, A's key, A's folder and B's folder. */
    private static final class Copies {
        final JdtServiceImpl service;
        final String aKey;
        final Path aDir;
        final Path bDir;

        Copies(JdtServiceImpl service, String aKey, Path aDir, Path bDir) {
            this.service = service;
            this.aKey = aKey;
            this.aDir = aDir;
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
        service.addProject(bDir);
        return new Copies(service, aKey, aDir, bDir);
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

    private static String membersOf(ToolResponse response) {
        return String.valueOf(response.getData());
    }

    @Test
    @DisplayName("1: members asked with copy B's file and no key are B's members, which include onlyInB")
    void membersAskedWithBFileAreBsMembers() throws Exception {
        Copies c = twoCopies();
        ObjectNode args = JSON.createObjectNode()
            .put("kind", "type_members")
            .put("typeName", TYPE)
            .put("filePath", c.bDir.resolve(FILE).toString());
        ToolResponse response = new InspectTool(() -> c.service).execute(args);

        assertTrue(response.isSuccess(), "refused: " + describe(response));
        assertTrue(membersOf(response).contains("onlyInB"),
            "the members are not B's (no onlyInB): " + membersOf(response));
    }

    @Test
    @DisplayName("2: members asked with copy A's file and no key are A's members, which do not include onlyInB")
    void membersAskedWithAFileAreAsMembers() throws Exception {
        Copies c = twoCopies();
        ObjectNode args = JSON.createObjectNode()
            .put("kind", "type_members")
            .put("typeName", TYPE)
            .put("filePath", c.aDir.resolve(FILE).toString());
        ToolResponse response = new InspectTool(() -> c.service).execute(args);

        assertTrue(response.isSuccess(), "refused: " + describe(response));
        assertFalse(membersOf(response).contains("onlyInB"),
            "the members are B's, not A's (onlyInB present): " + membersOf(response));
    }

    @Test
    @DisplayName("3: members asked with the file of a third project that does not declare the type are refused AMBIGUOUS_TYPE")
    void membersAskedWithAThirdProjectsFileAreStillAmbiguous() throws Exception {
        Copies c = twoCopies();
        Path third = fixtures.copyFixture("compile-clean");
        c.service.addProject(third);
        ObjectNode args = JSON.createObjectNode()
            .put("kind", "type_members")
            .put("typeName", TYPE)
            .put("filePath", third.resolve("pom.xml").toString());
        ToolResponse response = new InspectTool(() -> c.service).execute(args);

        assertFalse(response.isSuccess(), "answered although the file's project does not declare the type: " + describe(response));
        assertEquals("AMBIGUOUS_TYPE", response.getError().getCode());
    }

    @Test
    @DisplayName("4: members asked with a relative file path are still refused AMBIGUOUS_TYPE")
    void membersAskedWithARelativeFileAreStillAmbiguous() throws Exception {
        Copies c = twoCopies();
        ObjectNode args = JSON.createObjectNode()
            .put("kind", "type_members")
            .put("typeName", TYPE)
            .put("filePath", FILE);
        ToolResponse response = new InspectTool(() -> c.service).execute(args);

        assertFalse(response.isSuccess(), "answered for a relative file path: " + describe(response));
        assertEquals("AMBIGUOUS_TYPE", response.getError().getCode());
    }

    @Test
    @DisplayName("5: a projectKey of copy A with copy B's file answers A's members, the key wins")
    void projectKeyWinsOverFile() throws Exception {
        Copies c = twoCopies();
        ObjectNode args = JSON.createObjectNode()
            .put("kind", "type_members")
            .put("typeName", TYPE)
            .put("projectKey", c.aKey)
            .put("filePath", c.bDir.resolve(FILE).toString());
        ToolResponse response = new InspectTool(() -> c.service).execute(args);

        assertTrue(response.isSuccess(), "refused: " + describe(response));
        assertFalse(membersOf(response).contains("onlyInB"),
            "the file overrode the key: B's members answered for key " + c.aKey + ": " + membersOf(response));
    }

    @Test
    @DisplayName("6: find_references of a member only copy B has, with copy B's file and no key, succeeds; with copy A's file it does not")
    void findReferencesWithAFileIsThatCopysMember() throws Exception {
        Copies c = twoCopies();
        ObjectNode withB = JSON.createObjectNode()
            .put("symbol", SYMBOL)
            .put("filePath", c.bDir.resolve(FILE).toString());
        ToolResponse keyedToB = new FindReferencesTool(() -> c.service).execute(withB);
        assertTrue(keyedToB.isSuccess(), "asked with copy B's file for its own member, refused: " + describe(keyedToB));

        ObjectNode withA = JSON.createObjectNode()
            .put("symbol", SYMBOL)
            .put("filePath", c.aDir.resolve(FILE).toString());
        ToolResponse keyedToA = new FindReferencesTool(() -> c.service).execute(withA);
        assertFalse(keyedToA.isSuccess(), "asked with copy A's file for a member only copy B has, answered success: " + describe(keyedToA));
    }

    @Test
    @DisplayName("7: with one project loaded, members asked with a file answer exactly as without it")
    void oneProjectAnswersTheSameWithAFile() throws Exception {
        JdtServiceImpl service = fixtures.loadProjectCopy("simple-maven");
        Path file = fixtures.getTempDirectory().resolve("simple-maven").resolve(FILE);

        ObjectNode withoutFile = JSON.createObjectNode().put("kind", "type_members").put("typeName", TYPE);
        ToolResponse plain = new InspectTool(() -> service).execute(withoutFile);
        ObjectNode withFile = JSON.createObjectNode().put("kind", "type_members").put("typeName", TYPE)
            .put("filePath", file.toString());
        ToolResponse filed = new InspectTool(() -> service).execute(withFile);

        assertTrue(plain.isSuccess(), "refused without a file: " + describe(plain));
        assertTrue(filed.isSuccess(), "refused with a file: " + describe(filed));
        assertEquals(membersOf(plain), membersOf(filed), "the answer changed with a file in a one-project workspace");
    }
}
