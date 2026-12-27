package org.jawata.mcp.java.lsp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.jawata.mcp.fixtures.TestProjectHelper;
import org.jawata.resident.workspace.JdtServiceImpl;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * S10c-4: the jawata.pasteJavaFile command sets the package line of a Java file the editor has just pasted into a
 * folder to the package that folder names under its source root. Each test copies the fixture, writes the pasted
 * file to disk, loads the copy and asks the server for the edit through workspace/executeCommand.
 */
class LspPasteJavaFileTest {

    @RegisterExtension
    TestProjectHelper helper = new TestProjectHelper();

    /** A copy of a class saying package a, pasted into the folder of package b: one edit replaces a with b. */
    @Test
    @DisplayName("a pasted file whose package is another one gets exactly one edit that names the folder's package")
    void aPastedFileWithAnotherPackageGetsOneEditNamingTheFolder() throws Exception {
        Path root = helper.copyFixture("simple-maven");
        Path pasted = write(root, "src/main/java/b/Pasted.java", "package a;\n\nclass Pasted {}\n");
        LspSession session = session(root);

        JsonNode result = paste(session, pasted);

        JsonNode edits = result.path("changes").path(pasted.toUri().toString());
        assertEquals(1, edits.size(), result.toString());
        assertTrue(applied(Files.readString(pasted), edits.get(0)).startsWith("package b;"), result.toString());
    }

    /** A pasted file whose package line already names the folder's package needs no change: the answer is null. */
    @Test
    @DisplayName("a pasted file whose package line already names its folder's package answers null")
    void aPastedFileAlreadyInItsFolderPackageAnswersNull() throws Exception {
        Path root = helper.copyFixture("simple-maven");
        Path pasted = write(root, "src/main/java/b/Pasted.java", "package b;\n\nclass Pasted {}\n");
        LspSession session = session(root);

        JsonNode result = paste(session, pasted);

        assertTrue(result.isNull() || result.isMissingNode(), result.toString());
    }

    /** A pasted file with no package declaration, in a folder naming package c, gets one insertion of package c. */
    @Test
    @DisplayName("a pasted file with no package declaration gets one edit that inserts the folder's package")
    void aPastedFileWithoutAPackageLineGetsAnInsertion() throws Exception {
        Path root = helper.copyFixture("simple-maven");
        Path pasted = write(root, "src/main/java/c/Pasted.java", "class Pasted {}\n");
        LspSession session = session(root);

        JsonNode result = paste(session, pasted);

        JsonNode edits = result.path("changes").path(pasted.toUri().toString());
        assertEquals(1, edits.size(), result.toString());
        assertTrue(applied(Files.readString(pasted), edits.get(0)).startsWith("package c;"), result.toString());
    }

    /** A pasted file directly in the source root (the default package) with no package line answers null. */
    @Test
    @DisplayName("a pasted file in the source root with no package declaration answers null")
    void aPastedFileInTheSourceRootAnswersNull() throws Exception {
        Path root = helper.copyFixture("simple-maven");
        Path pasted = write(root, "src/main/java/Pasted.java", "class Pasted {}\n");
        LspSession session = session(root);

        JsonNode result = paste(session, pasted);

        assertTrue(result.isNull() || result.isMissingNode(), result.toString());
    }

    /** A pasted file outside every source root answers null and does not throw to the editor. */
    @Test
    @DisplayName("a pasted file outside every source root answers null and no error")
    void aPastedFileOutsideEverySourceRootAnswersNull() throws Exception {
        Path root = helper.copyFixture("simple-maven");
        Path pasted = write(root, "scratch/Pasted.java", "package a;\n\nclass Pasted {}\n");
        LspSession session = session(root);

        JsonNode result = paste(session, pasted);

        assertTrue(result.isNull() || result.isMissingNode(), result.toString());
    }

    /** A uri that names no existing file answers null and does not throw to the editor. */
    @Test
    @DisplayName("a uri that is not an existing file answers null and no error")
    void aUriThatIsNoFileAnswersNull() throws Exception {
        Path root = helper.copyFixture("simple-maven");
        Path missing = root.resolve("src/main/java/b/Missing.java");
        LspSession session = session(root);

        JsonNode result = paste(session, missing);

        assertTrue(result.isNull() || result.isMissingNode(), result.toString());
    }

    /** S10c-4 fix: a class written after the project loaded, into the folder of package b, gets one edit naming b. */
    @Test
    @DisplayName("a file written after the load into the folder of another package gets one edit that names the folder's package")
    void aFileWrittenAfterTheLoadGetsOneEditNamingTheFolder() throws Exception {
        Path root = helper.copyFixture("simple-maven");
        LspSession session = session(root);
        Path pasted = write(root, "src/main/java/b/Pasted.java", "package a;\n\nclass Pasted {}\n");

        JsonNode result = paste(session, pasted);

        JsonNode edits = result.path("changes").path(pasted.toUri().toString());
        assertEquals(1, edits.size(), result.toString());
        assertTrue(applied(Files.readString(pasted), edits.get(0)).startsWith("package b;"), result.toString());
    }

    /** S10c-4 fix: a file with no package line, written after the load into the folder of package c, gets one insertion. */
    @Test
    @DisplayName("a file written after the load with no package declaration gets one edit that inserts the folder's package")
    void aFileWrittenAfterTheLoadWithoutAPackageLineGetsAnInsertion() throws Exception {
        Path root = helper.copyFixture("simple-maven");
        LspSession session = session(root);
        Path pasted = write(root, "src/main/java/c/Pasted.java", "class Pasted {}\n");

        JsonNode result = paste(session, pasted);

        JsonNode edits = result.path("changes").path(pasted.toUri().toString());
        assertEquals(1, edits.size(), result.toString());
        assertTrue(applied(Files.readString(pasted), edits.get(0)).startsWith("package c;"), result.toString());
    }

    /** S10c-4 fix: a file written after the load directly in the source root, with no package line, answers null. */
    @Test
    @DisplayName("a file written after the load in the source root with no package declaration answers null")
    void aFileWrittenAfterTheLoadInTheSourceRootAnswersNull() throws Exception {
        Path root = helper.copyFixture("simple-maven");
        LspSession session = session(root);
        Path pasted = write(root, "src/main/java/Pasted.java", "class Pasted {}\n");

        JsonNode result = paste(session, pasted);

        assertTrue(result.isNull() || result.isMissingNode(), result.toString());
    }

    /** Writes a file under the copy, creating its folders, and answers its path. */
    private static Path write(Path root, String relative, String text) throws Exception {
        Path file = root.resolve(relative);
        Files.createDirectories(file.getParent());
        Files.writeString(file, text);
        return file;
    }

    /** A server over the loaded copy; the service is disposed with the test. */
    private LspSession session(Path root) throws Exception {
        JdtServiceImpl service = helper.disposeAfter(new JdtServiceImpl());
        service.loadProject(root);
        return new LspSession(service, "paste-java-file-test");
    }

    /** Asks the server to paste the file at the path and answers the result of its answer. */
    private static JsonNode paste(LspSession session, Path file) throws Exception {
        return session.ask("workspace/executeCommand",
            Map.of("command", "jawata.pasteJavaFile", "arguments", List.of(Map.of("uri", file.toUri().toString()))));
    }

    /** The text after one TextEdit from the answer is applied to the text, for a single-line edit on line 0 or a plain insertion. */
    private static String applied(String text, JsonNode edit) {
        JsonNode range = edit.path("range");
        assertFalse(range.isMissingNode(), edit.toString());
        assertEquals(range.path("start").path("line").asInt(), range.path("end").path("line").asInt(), edit.toString());
        String[] lines = text.split("\n", -1);
        int line = range.path("start").path("line").asInt();
        String row = lines[line];
        int from = range.path("start").path("character").asInt();
        int to = range.path("end").path("character").asInt();
        lines[line] = row.substring(0, from) + edit.path("newText").asText() + row.substring(to);
        return String.join("\n", lines);
    }
}
