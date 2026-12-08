package org.jawata.mcp.tools.refactoring;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.jawata.resident.workspace.JdtServiceImpl;
import org.jawata.mcp.change.RefactoringChangeCache;
import org.jawata.mcp.fixtures.TestProjectHelper;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.mcp.tools.OrganizeImportsTool;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 28hb-102 / 28hb-124. organize_imports proposed an import of a PROTECTED nested type of a
 * superclass in another package; that import does not compile, the tool's own compile check
 * undid the whole change, and the import the file really needed (the superclass) was not added.
 * Rule: a candidate NESTED type is offered only when it is public, or when it lies in the file's
 * own package and is not private. Top-level types are not affected.
 */
class OrganizeImportsInheritedNestedTypeTest {

    @RegisterExtension
    TestProjectHelper helper = new TestProjectHelper();

    private static final String BASE = """
        package p;

        public class Base {
            protected static class Inner {
            }
            protected interface Hook {
            }
        }
        """;

    private Path write(JdtServiceImpl service, String relative, String body) throws Exception {
        Path file = service.getProjectRoot().resolve("src/main/java/" + relative);
        Files.createDirectories(file.getParent());
        Files.writeString(file, body);
        new org.jawata.resident.workspace.OwnedReconciler(() -> service).syncBeforeCall();
        return file;
    }

    private ToolResponse organize(JdtServiceImpl service, Path file) {
        ObjectNode args = new ObjectMapper().createObjectNode();
        args.put("filePath", file.toString());
        return new OrganizeImportsTool(() -> service, new RefactoringChangeCache()).execute(args);
    }

    @Test
    @DisplayName("28hb-102: a protected nested type of a superclass in another package is not imported; the superclass is")
    void aProtectedInheritedNestedTypeIsNotImported() throws Exception {
        JdtServiceImpl service = helper.loadProjectCopy("simple-maven");
        write(service, "p/Base.java", BASE);
        Path sub = write(service, "q/Sub.java", """
            package q;

            public class Sub extends Base {
                Inner inner;
                Hook hook;
            }
            """);

        ToolResponse response = organize(service, sub);

        String after = Files.readString(sub);
        assertAll(
            () -> assertTrue(response.isSuccess(),
                "the answer must not be undone by the compile check: " + response.getError()),
            () -> assertTrue(after.contains("import p.Base;"),
                "the superclass the file needs is imported: " + after),
            () -> assertFalse(after.contains("import p.Base.Inner;"),
                "a protected nested type is not offered: " + after),
            () -> assertFalse(after.contains("import p.Base.Hook;"),
                "a protected nested interface is not offered: " + after));
    }

    @Test
    @DisplayName("28hb-102 CONTROL: a public nested type is still imported by its simple name")
    void aPublicNestedTypeIsStillImported() throws Exception {
        JdtServiceImpl service = helper.loadProjectCopy("simple-maven");
        write(service, "r/Holder.java", """
            package r;

            public class Holder {
                public static class Item {
                }
            }
            """);
        Path user = write(service, "q/User.java", """
            package q;

            public class User {
                Item item;
            }
            """);

        ToolResponse response = organize(service, user);

        assertTrue(response.isSuccess(), "got: " + response.getError());
        String after = Files.readString(user);
        assertTrue(after.contains("import r.Holder.Item;"),
            "the public nested type keeps its import: " + after);
    }

    @Test
    @DisplayName("28hb-102 CONTROL: a file that already imports its superclass gets no change")
    @SuppressWarnings("unchecked")
    void aFileThatAlreadyImportsTheSuperclassChangesNothing() throws Exception {
        JdtServiceImpl service = helper.loadProjectCopy("simple-maven");
        write(service, "p/Base.java", BASE);
        String source = """
            package q;

            import p.Base;

            public class Sub extends Base {
                Inner inner;
                Hook hook;
            }
            """;
        Path sub = write(service, "q/Sub.java", source);

        ToolResponse response = organize(service, sub);

        assertTrue(response.isSuccess(), "got: " + response.getError());
        Map<String, Object> data = (Map<String, Object>) response.getData();
        assertAll(
            () -> assertEquals(false, data.get("hasChanges"), "nothing to change: " + data),
            () -> assertEquals(source, Files.readString(sub), "the file is untouched"));
    }
}
