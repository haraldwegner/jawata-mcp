package org.jawata.mcp.java.lsp;

import static org.jawata.mcp.java.lsp.LspSession.onName;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import javax.tools.JavaCompiler;
import javax.tools.ToolProvider;

import org.jawata.mcp.fixtures.TestProjectHelper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * 28h-bugfixes 2d, decision 19 (Sprint 28i Stage 25): moving a class is offered at the name of a top-level type, asks the person for the target
 * package, and is staged without applying as one workspace edit that holds both the text edits of the references and the move of the file.
 */
class LspMoveClassOfferTest {

    private static final String TITLE = "Move class to another package";

    @RegisterExtension
    TestProjectHelper helper = new TestProjectHelper();

    @Test
    @DisplayName("moving a class is offered on a top-level type's name, as a command that asks for the target package, and not on a method name or a nested type")
    void theOfferListsMoveClassOnATopLevelTypeNameOnly() throws Exception {
        LspSession session = new LspSession(helper.loadProject("simple-maven"), "move-class-offer-test");
        Path shared = helper.getFixturePath("simple-maven").resolve("src/main/java/com/example/SharedHelper.java");
        Path nested = helper.getFixturePath("simple-maven").resolve("src/main/java/com/example/HideDelegateTargets.java");
        String sharedText = Files.readString(shared);
        String nestedText = Files.readString(nested);
        List<Map<String, Object>> asks = new ArrayList<>();
        for (Map<String, Object> position : List.of(onName(shared, sharedText, "public class SharedHelper", "SharedHelper"),
            onName(shared, sharedText, "public int value()", "value"),
            onName(nested, nestedText, "public static class Person", "Person"))) {
            Map<String, Object> ask = new HashMap<>(position);
            ask.put("range", Map.of("start", position.get("position"), "end", position.get("position")));
            ask.put("context", Map.of("diagnostics", List.of()));
            asks.add(ask);
        }

        JsonNode onTopLevel = session.ask("textDocument/codeAction", asks.get(0));
        JsonNode onMethod = session.ask("textDocument/codeAction", asks.get(1));
        JsonNode onNested = session.ask("textDocument/codeAction", asks.get(2));

        JsonNode move = null;
        List<String> onMethodTitles = new ArrayList<>();
        List<String> onNestedTitles = new ArrayList<>();
        for (JsonNode action : onTopLevel) {
            if (TITLE.equals(action.path("title").asText())) {
                move = action;
            }
        }
        onMethod.forEach(action -> onMethodTitles.add(action.path("title").asText()));
        onNested.forEach(action -> onNestedTitles.add(action.path("title").asText()));
        assertTrue(move != null, "no '" + TITLE + "' on a top-level type's name: " + onTopLevel);
        assertEquals("refactor.move", move.path("kind").asText());
        JsonNode ask = move.path("command").path("arguments").path(0);
        assertEquals("move.class", ask.path("id").asText());
        assertEquals("targetPackage", ask.path("inputs").path(0).path("name").asText(), "the person is asked for the target package");
        assertFalse(move.has("edit"), "nothing is staged before the person has answered");
        assertFalse(onMethodTitles.contains(TITLE), "not on a method name: " + onMethodTitles);
        assertFalse(onNestedTitles.contains(TITLE), "not on a nested type: " + onNestedTitles);
    }

    @Test
    @DisplayName("staging with a target package answers one workspace edit: the move of the file into the package's folder, the package line of the moved file and the import edits of its users")
    void stagingAnswersTheFileMoveAndTheEditsOfTheReferences() throws Exception {
        LspSession session = new LspSession(helper.loadProject("simple-maven"), "move-class-offer-test");
        Path root = helper.getFixturePath("simple-maven").resolve("src/main/java");
        Path shared = root.resolve("com/example/SharedHelper.java");
        String text = Files.readString(shared);
        Map<String, Object> position = onName(shared, text, "public class SharedHelper", "SharedHelper");
        @SuppressWarnings("unchecked")
        Map<String, Object> at = (Map<String, Object>) position.get("position");
        Map<String, Object> picked = new HashMap<>();
        picked.put("id", "move.class");
        picked.put("uri", shared.toUri().toString());
        picked.put("line", at.get("line"));
        picked.put("column", at.get("character"));
        picked.put("inputs", Map.of("targetPackage", "com.example.service"));

        JsonNode edit = session.ask("jawata/refactor/stage", picked);

        JsonNode documents = edit.path("documentChanges");
        assertTrue(documents.isArray() && !documents.isEmpty(), "the answer holds no documentChanges: " + edit);
        JsonNode fileMove = null;
        Map<String, JsonNode> textEdits = new HashMap<>();
        for (JsonNode change : documents) {
            if ("rename".equals(change.path("kind").asText())) {
                fileMove = change;
            } else {
                textEdits.put(change.path("textDocument").path("uri").asText(), change.path("edits"));
            }
        }
        assertTrue(fileMove != null, "no file move in " + documents);
        assertEquals(shared.toUri().toString(), fileMove.path("oldUri").asText());
        assertEquals(root.resolve("com/example/service/SharedHelper.java").toUri().toString(), fileMove.path("newUri").asText());
        String movedAfter = JavaLanguageServerRenameTest.applied(text, textEdits.get(shared.toUri().toString()));
        assertTrue(movedAfter.contains("package com.example.service;"), "the moved file's package line:\n" + movedAfter);
        for (String user : List.of("SharedUserOne.java", "SharedUserTwo.java")) {
            Path file = root.resolve("com/example/" + user);
            JsonNode edits = textEdits.get(file.toUri().toString());
            assertTrue(edits != null, "no edits for " + user + " in " + textEdits.keySet());
            String after = JavaLanguageServerRenameTest.applied(Files.readString(file), edits);
            assertTrue(after.contains("import com.example.service.SharedHelper;"), user + " does not import the moved class:\n" + after);
        }
    }

    @Test
    @DisplayName("the answered edit applied to a copy of the fixture, text edits and file move, gives sources that compile")
    void theAnswerAppliedToACopyCompiles() throws Exception {
        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        assumeTrue(compiler != null, "no system Java compiler in this runtime");
        LspSession session = new LspSession(helper.loadProject("simple-maven"), "move-class-offer-test");
        Path root = helper.getFixturePath("simple-maven").resolve("src/main/java");
        Path shared = root.resolve("com/example/SharedHelper.java");
        String text = Files.readString(shared);
        Map<String, Object> position = onName(shared, text, "public class SharedHelper", "SharedHelper");
        @SuppressWarnings("unchecked")
        Map<String, Object> at = (Map<String, Object>) position.get("position");
        Map<String, Object> picked = new HashMap<>();
        picked.put("id", "move.class");
        picked.put("uri", shared.toUri().toString());
        picked.put("line", at.get("line"));
        picked.put("column", at.get("character"));
        picked.put("inputs", Map.of("targetPackage", "com.example.service"));
        JsonNode edit = session.ask("jawata/refactor/stage", picked);

        List<Path> toCompile = new ArrayList<>();
        for (JsonNode change : edit.path("documentChanges")) {
            if (!"rename".equals(change.path("kind").asText())) {
                Path file = Path.of(java.net.URI.create(change.path("textDocument").path("uri").asText()));
                Files.writeString(file, JavaLanguageServerRenameTest.applied(Files.readString(file), change.path("edits")));
            }
        }
        for (JsonNode change : edit.path("documentChanges")) {
            if ("rename".equals(change.path("kind").asText())) {
                Path to = Path.of(java.net.URI.create(change.path("newUri").asText()));
                Files.createDirectories(to.getParent());
                Files.move(Path.of(java.net.URI.create(change.path("oldUri").asText())), to);
                toCompile.add(to);
            }
        }
        toCompile.add(root.resolve("com/example/SharedUserOne.java"));
        toCompile.add(root.resolve("com/example/SharedUserTwo.java"));
        Path out = Files.createTempDirectory("jawata-move-class-compile");
        List<String> arguments = new ArrayList<>(List.of("-d", out.toString(), "-sourcepath", root.toString()));
        toCompile.forEach(file -> arguments.add(file.toString()));
        java.io.ByteArrayOutputStream errors = new java.io.ByteArrayOutputStream();

        int result = compiler.run(null, null, errors, arguments.toArray(String[]::new));

        assertEquals(0, result, "the sources do not compile after the move:\n" + errors);
    }
}
