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

    @Test
    @DisplayName("28hb-127 (1): a nested type the superclass supplies is not reported as unresolved")
    @SuppressWarnings("unchecked")
    void aNestedTypeTheSuperclassSuppliesIsNotReportedUnresolved() throws Exception {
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

        assertTrue(response.isSuccess(), "got: " + response.getError());
        Map<String, Object> data = (Map<String, Object>) response.getData();
        String unresolved = String.valueOf(data.get("unresolved"));
        assertAll(
            () -> assertFalse(unresolved.contains("name=Inner"), "Inner comes by inheritance: " + data),
            () -> assertFalse(unresolved.contains("name=Hook"), "Hook comes by inheritance: " + data));
    }

    @Test
    @DisplayName("28hb-127 (2): a superclass written with type arguments still supplies the nested type")
    @SuppressWarnings("unchecked")
    void aGenericSuperclassSuppliesTheNestedType() throws Exception {
        JdtServiceImpl service = helper.loadProjectCopy("simple-maven");
        write(service, "p/Base.java", """
            package p;

            public class Base<T> {
                protected static class Gadget {
                }
            }
            """);
        Path sub = write(service, "q/Sub2.java", """
            package q;

            public class Sub2<T> extends Base<T> {
                Gadget gadget;
            }
            """);

        ToolResponse response = organize(service, sub);

        String after = Files.readString(sub);
        Map<String, Object> data = (Map<String, Object>) response.getData();
        assertAll(
            () -> assertTrue(response.isSuccess(), "got: " + response.getError()),
            () -> assertTrue(after.contains("import p.Base;"), "the superclass is imported: " + after),
            () -> assertFalse(after.contains("import p.Base.Gadget;"), "the nested type is not imported: " + after),
            () -> assertFalse(String.valueOf(data.get("unresolved")).contains("name=Gadget"),
                "Gadget comes by inheritance: " + data));
    }

    @Test
    @DisplayName("28hb-127 (2): a nested type of a superclass two levels up is supplied through the middle class")
    @SuppressWarnings("unchecked")
    void aNestedTypeTwoLevelsUpIsSuppliedThroughTheMiddleClass() throws Exception {
        JdtServiceImpl service = helper.loadProjectCopy("simple-maven");
        write(service, "p/Base.java", """
            package p;

            public class Base {
                protected static class Gadget {
                }
            }
            """);
        write(service, "p/Mid.java", """
            package p;

            public class Mid extends Base {
            }
            """);
        Path sub = write(service, "q/Sub3.java", """
            package q;

            public class Sub3 extends Mid {
                Gadget gadget;
            }
            """);

        ToolResponse response = organize(service, sub);

        String after = Files.readString(sub);
        Map<String, Object> data = (Map<String, Object>) response.getData();
        assertAll(
            () -> assertTrue(response.isSuccess(), "got: " + response.getError()),
            () -> assertTrue(after.contains("import p.Mid;"), "the middle class is imported: " + after),
            () -> assertFalse(after.contains("import p.Base.Gadget;"), "the nested type is not imported: " + after),
            () -> assertFalse(String.valueOf(data.get("unresolved")).contains("name=Gadget"),
                "Gadget comes by inheritance: " + data));
    }

    @Test
    @DisplayName("28hb-144: a candidate the file cannot see is not offered as one of an ambiguity")
    @SuppressWarnings("unchecked")
    void aCandidateTheFileCannotSeeIsNotListedAsAmbiguous() throws Exception {
        JdtServiceImpl service = helper.loadProjectCopy("simple-maven");
        write(service, "p/Base.java", BASE);
        // simple-maven already holds the one visible candidate, the public com.example.NestedCallTargets.Inner.
        Path sub = write(service, "q/Sub.java", """
            package q;

            public class Sub extends Base {
                Inner inner;
            }
            """);

        ToolResponse response = organize(service, sub);

        Map<String, Object> data = (Map<String, Object>) response.getData();
        String declined = String.valueOf(data.get("declinedAmbiguous"));
        assertAll(
            () -> assertTrue(response.isSuccess(), "got: " + response.getError()),
            () -> assertFalse(declined.contains("p.Base.Inner"),
                "the protected p.Base.Inner is not importable from q, so it is no candidate: " + data),
            () -> assertFalse(declined.contains("name=Inner"),
                "one visible candidate is left, so Inner is not ambiguous: " + data));
    }

    @Test
    @DisplayName("28hb-169: a name an inherited member type already supplies needs no import, even when another visible type has the same simple name")
    void anInheritedMemberTypeShadowsAVisibleTypeOfTheSameName() throws Exception {
        JdtServiceImpl service = helper.loadProjectCopy("simple-maven");
        write(service, "p/Base.java", BASE);
        // simple-maven holds the public com.example.NestedCallTargets.Inner; the inherited p.Base.Inner shadows it.
        Path sub = write(service, "q/Sub.java", """
            package q;

            public class Sub extends Base {
                Inner inner;
            }
            """);

        ToolResponse response = organize(service, sub);

        String after = Files.readString(sub);
        assertAll(
            () -> assertTrue(response.isSuccess(), "got: " + response.getError()),
            () -> assertTrue(after.contains("import p.Base;"), "the superclass is imported: " + after),
            () -> assertFalse(after.contains("import com.example.NestedCallTargets.Inner;"),
                "the inherited p.Base.Inner already means Inner, so this import would be unused: " + after));
    }

    @Test
    @DisplayName("28hb-169 (2): a public nested type inside a package-private outer type of another package is not imported")
    void aPublicNestedTypeInAPackagePrivateOuterTypeOfAnotherPackageIsNotImported() throws Exception {
        JdtServiceImpl service = helper.loadProjectCopy("simple-maven");
        write(service, "r/Hidden.java", """
            package r;

            class Hidden {
                public static class Tucked {
                }
            }
            """);
        Path user = write(service, "q/User.java", """
            package q;

            public class User {
                Tucked tucked;
            }
            """);

        ToolResponse response = organize(service, user);

        String after = Files.readString(user);
        assertAll(
            () -> assertTrue(response.isSuccess(),
                "the answer must not be undone by the compile check: " + response.getError()),
            () -> assertFalse(after.contains("import r.Hidden.Tucked;"),
                "Hidden is package-private in r, so q cannot name Tucked: " + after));
    }
}
