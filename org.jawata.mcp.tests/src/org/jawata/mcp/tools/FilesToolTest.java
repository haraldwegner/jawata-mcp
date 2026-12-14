package org.jawata.mcp.tools;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.jawata.mcp.models.ToolResponse;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * Sprint 28h, D57 (j): the principal changes no code, so its brain's own editors and shell are withheld; what it still needs to read and
 * search any file and to write a document comes from this tool. It reads and searches every file, writes a {@code .md} file, and refuses to
 * write any other.
 */
class FilesToolTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private final FilesTool files = new FilesTool();

    private ToolResponse call(String action, Map<String, String> arguments) {
        ObjectNode node = JSON.createObjectNode().put("action", action);
        arguments.forEach(node::put);
        return files.execute(node);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> data(ToolResponse response) {
        assertTrue(response.isSuccess(), () -> String.valueOf(response.getError()));
        return (Map<String, Object>) response.getData();
    }

    @Test
    @DisplayName("28h-bugfixes H21: a developer writes its figures into the sprint's evidence folder and nowhere else, and reads anywhere; a caller of another seat writes as before")
    void aDeveloperWritesOnlyIntoTheEvidenceFolder(@TempDir Path folder) throws Exception {
        Path figures = folder.resolve("28h-bugfixes-evidence").resolve("h21-figures.md");
        Path elsewhere = folder.resolve("docs").resolve("notes.md");
        Files.createDirectories(elsewhere.getParent());
        Files.writeString(elsewhere, "the person's notes\n");
        ToolResponse inside;
        ToolResponse outside;
        ToolResponse edited;
        ToolResponse read;
        try (org.jawata.mcp.execution.HireRegistry.Registration hire =
                 org.jawata.mcp.execution.HireRegistry.shared().begin("developer", "h21 writes figures", "", "", java.util.Optional.empty())) {
            org.jawata.mcp.execution.HireRegistry.shared().planOpened("plan-h21-developer");
            org.jawata.mcp.models.CallerIdentity developer = org.jawata.mcp.models.CallerIdentity.supplied("plan-h21-developer");
            inside = developer.speaking(() -> call("write", Map.of("path", figures.toString(), "content", "red: 1 failed\n")));
            outside = developer.speaking(() -> call("write", Map.of("path", elsewhere.toString(), "content", "overwritten\n")));
            edited = developer.speaking(() -> call("edit", Map.of("path", elsewhere.toString(), "oldText", "notes", "newText", "edit")));
            read = developer.speaking(() -> call("read", Map.of("path", elsewhere.toString())));
        }
        ToolResponse anyoneElse = call("write", Map.of("path", folder.resolve("docs").resolve("other.md").toString(), "content", "x\n"));

        assertAll(
            () -> assertTrue(inside.isSuccess(), "the developer could not write its figures file: " + inside.getError()),
            () -> assertFalse(outside.isSuccess(), "the developer wrote a document outside the evidence folder"),
            () -> assertFalse(edited.isSuccess(), "the developer edited a document outside the evidence folder"),
            () -> assertEquals("the person's notes\n", Files.readString(elsewhere), "the document outside was changed"),
            () -> assertTrue(read.isSuccess(), "the developer could not read a document"),
            () -> assertTrue(anyoneElse.isSuccess(), "CONTROL: a caller with no developer seat could not write a document"));
    }

    @Test
    @DisplayName("28h D57 (j): a document is written, and read back as it was written")
    void aDocumentIsWrittenAndReadBack(@TempDir Path folder) throws Exception {
        Path plan = folder.resolve("docs").resolve("plan.md");

        data(call("write", Map.of("path", plan.toString(), "content", "# Plan\n\nStep 1.\n")));

        assertEquals("# Plan\n\nStep 1.\n", Files.readString(plan), "the folder that did not exist was not made, or the text differs");
        assertEquals("# Plan\n\nStep 1.\n", data(call("read", Map.of("path", plan.toString()))).get("content"));
    }

    @Test
    @DisplayName("C27-27 (the C27 audit, finding 3): read given a folder, and search given a file, are answered as an invalid parameter that says what they need, not as a path that is not there; a path that is not there is still not found")
    void aFolderToReadAndAFileToSearchAreSaidSoAndNotAnAbsence(@TempDir Path folder) throws Exception {
        Path file = Files.writeString(folder.resolve("a.txt"), "x");

        ToolResponse readFolder = call("read", Map.of("path", folder.toString()));
        ToolResponse searchFile = call("search", Map.of("folder", file.toString(), "pattern", "x"));
        ToolResponse missing = call("read", Map.of("path", folder.resolve("none.txt").toString()));

        assertAll(
            () -> assertEquals("INVALID_PARAMETER", readFolder.getError().getCode(), "read of a folder: " + readFolder.getError().getMessage()),
            () -> assertEquals("INVALID_PARAMETER", searchFile.getError().getCode(), "search of a file: " + searchFile.getError().getMessage()),
            () -> assertEquals("FILE_NOT_FOUND", missing.getError().getCode(), "CONTROL: a path that is not there was answered as present"));
    }

    @Test
    @DisplayName("28h D57 (j): any file that is not a .md document is refused, and nothing is written")
    void anythingButADocumentIsRefused(@TempDir Path folder) throws Exception {
        for (String name : List.of("Foo.java", "main.rs", "view.tsx", "pom.xml", "notes.md.java", "README")) {
            Path target = folder.resolve(name);
            ToolResponse answer = call("write", Map.of("path", target.toString(), "content", "x"));

            assertFalse(answer.isSuccess(), name + " was written");
            assertFalse(Files.exists(target), name + " exists after the refusal");
        }
    }

    @Test
    @DisplayName("C27-24, his word 2026-11-19 (\"pictures, csv, websites\"): a text document of the kinds the main seat and a lead may write is written here as well as a .md, the same kinds OwnWrites names, while a picture, which a text cannot be, and code are refused")
    void dataAndWebDocumentsAreWrittenAndCodeAndPicturesAreNot(@TempDir Path folder) throws Exception {
        for (String name : List.of("table.csv", "notes.txt", "page.html", "style.css", "figure.svg")) {
            data(call("write", Map.of("path", folder.resolve(name).toString(), "content", "x")));
            assertTrue(Files.exists(folder.resolve(name)), name + " was refused though a lead may write it");
            assertTrue(call("edit", Map.of("path", folder.resolve(name).toString(), "oldText", "x", "newText", "y")).isSuccess(), name + " was written but not edited");
        }
        for (String name : List.of("shot.png", "paper.pdf", "Foo.java", "build.gradle", "run.sh")) {
            assertFalse(call("write", Map.of("path", folder.resolve(name).toString(), "content", "x")).isSuccess(), name + " was written");
            assertFalse(Files.exists(folder.resolve(name)), name + " exists after the refusal");
        }
    }

    @Test
    @DisplayName("the C27 audit: a write that reaches a seat or an agent's folder by a .. step or by a link higher up the path, through folders still to be made, is refused with the reason that applies, and nothing is written there")
    void aWriteThatReachesAnInstructionFolderByAnyWayIsRefused(@TempDir Path folder) throws Exception {
        Path seats = Files.createDirectories(folder.resolve("seats"));
        Path claude = Files.createDirectories(folder.resolve(".claude"));
        Files.createSymbolicLink(folder.resolve("link"), claude);
        String byStep = seats + "/zz/../pm.md";
        String byLink = folder.resolve("link").resolve("agents").resolve("x.md").toString();

        ToolResponse stepped = call("write", Map.of("path", byStep, "content", "x"));
        ToolResponse linked = call("write", Map.of("path", byLink, "content", "x"));
        ToolResponse named = call("write", Map.of("path", folder.resolve("CLAUDE.md").toString(), "content", "x"));

        assertAll(
            () -> assertFalse(stepped.isSuccess(), "a .. step wrote a seat"),
            () -> assertFalse(Files.exists(seats.resolve("pm.md")), "the seat exists after the refusal"),
            () -> assertFalse(linked.isSuccess(), "a link higher up the path wrote into .claude"),
            () -> assertFalse(Files.exists(claude.resolve("agents")), "the folder under .claude was made after the refusal"),
            () -> assertTrue(String.valueOf(named.getError()).contains("tells an agent what it may do"),
                "CLAUDE.md was refused for another reason than the one that applies: " + named.getError()),
            () -> assertTrue(call("write", Map.of("path", folder.resolve("docs").resolve("plan.md").toString(), "content", "ok")).isSuccess(),
                "CONTROL: an ordinary document was refused"));
    }

    @Test
    @DisplayName("28h C26 (architect finding 20): a document that tells an agent what it may do is refused, though it is a .md, and an ordinary one beside it is written")
    void aDocumentThatConfiguresAnAgentIsRefused(@TempDir Path folder) throws Exception {
        for (String name : List.of("CLAUDE.md", "AGENTS.md", "SKILL.md", ".claude/skills/x/skill.md", ".cursor/rules/r.md", "seats/main.md",
            ".github/copilot-instructions.md", "jawata-studio/seats/pm.md", ".config/jawata-studio/seats/pm.md")) {
            Path target = folder.resolve(name);
            ToolResponse answer = call("write", Map.of("path", target.toString(), "content", "x"));

            assertFalse(answer.isSuccess(), name + " was written");
            assertFalse(Files.exists(target), name + " exists after the refusal");
        }
        Path plan = folder.resolve("docs").resolve("plan.md");
        data(call("write", Map.of("path", plan.toString(), "content", "ok")));
        assertTrue(Files.exists(plan), "an ordinary document was refused with the others");
    }

    @Test
    @DisplayName("Stage 27 (q): one passage of a document is replaced and everything else in it is left exactly as it was, which a whole-document write cannot promise for a long plan")
    void aPassageOfADocumentIsReplaced(@TempDir Path folder) throws Exception {
        Path plan = folder.resolve("plan.md");
        String before = "# Plan\n\n" + "A long stage that must not be retyped.\n".repeat(500) + "\nStage 2: build X.\n\nEnd.\n";
        Files.writeString(plan, before);

        Map<String, Object> answer = data(call("edit", Map.of("path", plan.toString(), "oldText", "Stage 2: build X.", "newText", "Stage 2: build X and Y.")));

        assertEquals(before.replace("Stage 2: build X.", "Stage 2: build X and Y."), Files.readString(plan), "the passage was not the only thing that changed");
        assertEquals(1, answer.get("replaced"), "the answer does not say one passage was replaced");
    }

    @Test
    @DisplayName("Stage 27 (q): a passage found twice or not at all is refused and the document is not touched, since a replacement that cannot say where is a guess")
    void aPassageThatIsNotOneIsRefused(@TempDir Path folder) throws Exception {
        Path plan = folder.resolve("plan.md");
        Files.writeString(plan, "same\nsame\nonce\n");

        ToolResponse twice = call("edit", Map.of("path", plan.toString(), "oldText", "same", "newText", "x"));
        ToolResponse never = call("edit", Map.of("path", plan.toString(), "oldText", "absent", "newText", "x"));
        ToolResponse empty = call("edit", Map.of("path", plan.toString(), "oldText", "", "newText", "x"));

        assertFalse(twice.isSuccess(), "a passage found twice was replaced");
        assertFalse(never.isSuccess(), "a passage found nowhere was reported as replaced");
        assertFalse(empty.isSuccess(), "an empty passage was accepted");
        assertEquals("same\nsame\nonce\n", Files.readString(plan), "a refused edit changed the document");
        assertTrue(call("edit", Map.of("path", plan.toString(), "oldText", "once", "newText", "twice")).isSuccess(), "CONTROL: a passage that occurs once was refused");
    }

    @Test
    @DisplayName("28h z112: a passage not found is refused naming the line where it parts from the document")
    void aPassageNotFoundNamesWhereItParts(@TempDir Path folder) throws Exception {
        Path plan = Files.writeString(folder.resolve("plan.md"), "# Plan\nthe pm said \"go\" today\nEnd.\n");

        ToolResponse answer = call("edit", Map.of("path", plan.toString(), "oldText", "the pm said \\\"go\\\" today", "newText", "x"));

        assertFalse(answer.isSuccess(), "an escaped passage was replaced");
        String message = answer.getError().getMessage();
        assertTrue(message.contains("line 2") && message.contains("the pm said \"go\" today"), "the nearest line is not named: " + message);
    }

    @Test
    @DisplayName("28h z126: a passage over a blank line before a heading is found in a document with Windows line endings, which are kept")
    void aPassageOverLinesIsFoundWhateverTheLineEnding(@TempDir Path folder) throws Exception {
        Path plan = Files.writeString(folder.resolve("plan.md"), "- last sentence.\r\n\r\n## 5. Deliverable\r\n");

        data(call("edit", Map.of("path", plan.toString(), "oldText", "last sentence.\n\n## 5. Deliverable", "newText",
            "last sentence.\nMore.\n\n## 5. Deliverable")));

        assertEquals("- last sentence.\r\nMore.\r\n\r\n## 5. Deliverable\r\n", Files.readString(plan));
    }

    @Test
    @DisplayName("28h z127: a row appended is numbered one above the highest, after the last row and its continuation lines")
    void aRowIsNumberedAndPlaced(@TempDir Path folder) throws Exception {
        Path plan = Files.writeString(folder.resolve("plan.md"), "# Plan\n- **(z7) One.** text.\n  BUILT.\n\n## Next\n(z12) is named here.\n");

        Map<String, Object> answer = data(call("append_row", Map.of("path", plan.toString(), "prefix", "z", "content", "- **({row}) Two.** more.")));

        assertEquals("z13", answer.get("row"));
        assertEquals("# Plan\n- **(z7) One.** text.\n  BUILT.\n- **(z13) Two.** more.\n\n## Next\n(z12) is named here.\n", Files.readString(plan));
    }

    @Test
    @DisplayName("28h-bugfixes H22: a table's ids are counted with their prefix as written (letters, digits, a hyphen); two calls give two numbers and the prefix is written once")
    void aTablesIdsAreCountedWithTheirPrefixAsWritten(@TempDir Path folder) throws Exception {
        Path table = Files.writeString(folder.resolve("findings.tsv"), "id\twhat\n28h-z217\tone\n28h-z218\ttwo\n");
        Path other = Files.writeString(folder.resolve("other.tsv"), "id\twhat\n28hb-57\tone\n28hb-58\ttwo\n");

        Object first = data(call("append_row", Map.of("path", table.toString(), "prefix", "28h-z", "content", "{row}\tthree"))).get("row");
        Object second = data(call("append_row", Map.of("path", table.toString(), "prefix", "28h-z", "content", "28h-z{row}\tfour"))).get("row");
        Object hb = data(call("append_row", Map.of("path", other.toString(), "prefix", "28hb-", "content", "{row}\tthree"))).get("row");

        assertAll(
            () -> assertEquals("28h-z219", first),
            () -> assertEquals("28h-z220", second, "the second call took the first one's number"),
            () -> assertEquals("28hb-59", hb, "a prefix with digits and a hyphen was refused or misread"),
            () -> assertEquals("id\twhat\n28h-z217\tone\n28h-z218\ttwo\n28h-z219\tthree\n28h-z220\tfour\n", Files.readString(table)),
            () -> assertEquals("id\twhat\n28hb-57\tone\n28hb-58\ttwo\n28hb-59\tthree\n", Files.readString(other)));
    }

    @Test
    @DisplayName("28h z127: two writers appending at once get different numbers and both rows stay")
    void concurrentAppendsGetDistinctNumbers(@TempDir Path folder) throws Exception {
        Path plan = Files.writeString(folder.resolve("plan.md"), "- **(z1) First.**\n");
        java.util.Set<Object> distinct = new java.util.HashSet<>();
        try (java.util.concurrent.ExecutorService writers = java.util.concurrent.Executors.newFixedThreadPool(8)) {
            List<java.util.concurrent.Future<Object>> numbers = new java.util.ArrayList<>();
            for (int i = 0; i < 40; i++) {
                numbers.add(writers.submit(() -> data(call("append_row", Map.of("path", plan.toString(), "prefix", "z", "content",
                    "- **({row}) Row.**"))).get("row")));
            }
            for (java.util.concurrent.Future<Object> number : numbers) {
                distinct.add(number.get());
            }
        }

        assertEquals(40, distinct.size(), "two appends took one number");
        assertEquals(41, Files.readAllLines(plan).size(), "a row was lost");
    }

    @Test
    @DisplayName("Stage 27 (q): an edit is held to the writer's refusals: any file that is not a .md, a document that tells an agent what it may do, and a file that is not there")
    void anEditIsHeldToTheWritersRefusals(@TempDir Path folder) throws Exception {
        for (String name : List.of("Foo.java", "main.rs", "view.tsx", "CLAUDE.md", "seats/main.md", ".claude/skills/x/skill.md")) {
            Path target = folder.resolve(name);
            Files.createDirectories(target.getParent());
            Files.writeString(target, "alpha\n");

            ToolResponse answer = call("edit", Map.of("path", target.toString(), "oldText", "alpha", "newText", "beta"));

            assertFalse(answer.isSuccess(), name + " was edited");
            assertEquals("alpha\n", Files.readString(target), name + " changed after the refusal");
        }
        assertFalse(call("edit", Map.of("path", folder.resolve("missing.md").toString(), "oldText", "a", "newText", "b")).isSuccess(), "an edit made a file");
        assertFalse(Files.exists(folder.resolve("missing.md")), "the missing document exists after the refusal");
    }

    @Test
    @DisplayName("28h D57 (j): a source file can be read, though not written; since 2e W8 a Java source by a line range, any other source whole")
    void aSourceFileIsRead(@TempDir Path folder) throws Exception {
        Path source = folder.resolve("Foo.java");
        Files.writeString(source, "class Foo {}\n");
        Path rust = folder.resolve("main.rs");
        Files.writeString(rust, "fn main() {}\n");

        assertEquals("class Foo {}\n", data(call("read", Map.of("path", source.toString(), "offset", "0", "limit", "10"))).get("content"));
        assertEquals("fn main() {}\n", data(call("read", Map.of("path", rust.toString()))).get("content"));
    }

    @Test
    @DisplayName("28h D57 (j): a search names each matching line by file and line number, in every file under the folder, and a control finds nothing")
    @SuppressWarnings("unchecked")
    void aSearchNamesFileAndLine(@TempDir Path folder) throws Exception {
        Files.createDirectories(folder.resolve("src"));
        Files.writeString(folder.resolve("src").resolve("A.java"), "class A {\n  int colour = 1;\n}\n");
        Files.writeString(folder.resolve("notes.md"), "colour: red\n");

        List<Map<String, Object>> hits = (List<Map<String, Object>>) data(call("search", Map.of("folder", folder.toString(), "pattern", "colour")))
            .get("matches");

        assertEquals(2, hits.size(), hits.toString());
        assertTrue(hits.stream().anyMatch(h -> String.valueOf(h.get("path")).endsWith("A.java") && Integer.valueOf(2).equals(h.get("line"))), hits.toString());
        assertTrue(((List<?>) data(call("search", Map.of("folder", folder.toString(), "pattern", "nowhere"))).get("matches")).isEmpty(),
            "CONTROL: a pattern in no file was found");
    }

    @Test
    @DisplayName("28h second review: a relative path is refused, since the access check judges it in a workspace folder and this tool would open it in the engine's own folder")
    void aRelativePathIsRefused() throws Exception {
        Path stray = Path.of("jawata-relative-probe.md");
        try {
            ToolResponse written = call("write", Map.of("path", stray.toString(), "content", "x"));
            ToolResponse read = call("read", Map.of("path", stray.toString()));
            ToolResponse edited = call("edit", Map.of("path", stray.toString(), "oldText", "x", "newText", "y"));
            ToolResponse searched = call("search", Map.of("folder", ".", "pattern", "x"));

            org.junit.jupiter.api.Assertions.assertAll(
                () -> assertFalse(Files.exists(stray), "a relative path was written into the engine's own folder"),
                () -> assertEquals("INVALID_PARAMETER", written.isSuccess() ? "written" : written.getError().getCode(), "write"),
                () -> assertEquals("INVALID_PARAMETER", read.isSuccess() ? "read" : read.getError().getCode(), "read"),
                () -> assertEquals("INVALID_PARAMETER", edited.isSuccess() ? "edited" : edited.getError().getCode(), "edit"),
                () -> assertEquals("INVALID_PARAMETER", searched.isSuccess() ? "searched" : searched.getError().getCode(), "search"));
        } finally {
            Files.deleteIfExists(stray);
        }
    }

    @Test
    @DisplayName("28h second review: a link named like a document that leads to code is code, so neither a write nor an edit changes it")
    void aLinkNamedLikeADocumentDoesNotChangeCode(@TempDir Path folder) throws Exception {
        Path source = Files.writeString(folder.resolve("Foo.java"), "class Foo {}\n");
        Path link = Files.createSymbolicLink(folder.resolve("notes.md"), source);

        ToolResponse written = call("write", Map.of("path", link.toString(), "content", "x"));
        ToolResponse edited = call("edit", Map.of("path", link.toString(), "oldText", "class Foo", "newText", "class Bar"));

        org.junit.jupiter.api.Assertions.assertAll(
            () -> assertFalse(written.isSuccess(), "code was written through a link named notes.md"),
            () -> assertFalse(edited.isSuccess(), "code was edited through a link named notes.md"),
            () -> assertEquals("class Foo {}\n", Files.readString(source), "the source file changed"));
    }

    @Test
    @DisplayName("28h D57 (j): the tool says it changes no code, so a seat that changes none may carry it")
    void itChangesNoCode() {
        assertFalse(files.changesCode());
        assertEquals("files", files.getName());
    }

    @Test
    @DisplayName("28h-bugfixes 2e W8 (D13 item 4): a whole Java file is not read without a line range, and the refusal names the compiler tool; "
        + "with a line range, and for a file that is not Java, the read is as before")
    void aWholeJavaFileIsNotReadWithoutALineRange(@TempDir Path folder) throws Exception {
        Path java = folder.resolve("src").resolve("demo").resolve("Thing.java");
        Files.createDirectories(java.getParent());
        Files.writeString(java, "package demo;\n\nclass Thing {\n    int one() {\n        return 1;\n    }\n}\n");
        Path notes = folder.resolve("Thing.java.md");
        Files.writeString(notes, "notes on Thing\n");

        ToolResponse whole = call("read", Map.of("path", java.toString()));
        ToolResponse ranged = call("read", Map.of("path", java.toString(), "offset", "3", "limit", "3"));
        ToolResponse fromTheStart = call("read", Map.of("path", java.toString(), "limit", "2"));
        ToolResponse other = call("read", Map.of("path", notes.toString()));

        assertAll(
            () -> assertFalse(whole.isSuccess(), "THE CLAIM: a whole Java file was read without a line range"),
            () -> assertEquals("WHOLE_JAVA_FILE", whole.getError().getReason(), "the refusal does not say which rule refused: " + whole.getError()),
            () -> assertTrue((whole.getError().getMessage() + " " + whole.getError().getHint()).contains("inspect(kind=source"),
                "the refusal does not name the compiler tool: " + whole.getError()),
            () -> assertTrue((whole.getError().getMessage() + " " + whole.getError().getHint()).contains("offset")
                && (whole.getError().getMessage() + " " + whole.getError().getHint()).contains("limit"),
                "the refusal does not say how a line range is read: " + whole.getError()),
            () -> assertEquals("    int one() {\n        return 1;\n    }\n", data(ranged).get("content"), "a line range of a Java file is not read"),
            () -> assertEquals("package demo;\n\n", data(fromTheStart).get("content"), "a limit alone is a line range from the first line"),
            () -> assertEquals("notes on Thing\n", data(other).get("content"), "CONTROL: a file that is not Java is no longer read whole"));
    }
}
