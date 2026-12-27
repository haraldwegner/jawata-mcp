package org.jawata.mcp.java.lsp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.jawata.mcp.fixtures.TestProjectHelper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * S10c-4: the language server serves the editor-only commands from its own table ({@link LspEditorCommands}),
 * lists them in its {@code executeCommandProvider} beside the refactor command and the published tools, and
 * sends an id that no table serves to the navigation tools exactly as before.
 */
class LspEditorCommandsTest {

    @RegisterExtension
    TestProjectHelper helper = new TestProjectHelper();

    /** The initialize answer lists the table's command and still lists jawata.refactor and a published tool. */
    @Test
    @DisplayName("the initialize answer lists jawata.pasteJavaFile beside jawata.refactor and a published tool")
    void theInitializeAnswerListsThePasteCommandBesideTheRefactorCommandAndAPublishedTool() throws Exception {
        LspSession session = new LspSession(helper.loadProject("simple-maven"), "editor-commands-test");

        JsonNode commands = session.ask("initialize", Map.of()).path("capabilities").path("executeCommandProvider").path("commands");

        List<String> listed = new ArrayList<>();
        commands.forEach(name -> listed.add(name.asText()));
        assertTrue(listed.contains("jawata.pasteJavaFile"), listed.toString());
        assertTrue(listed.contains(LspRefactorings.COMMAND), listed.toString());
        assertTrue(listed.contains("search_symbols"), "the tools stay listed: " + listed);
    }

    /** A workspace/executeCommand for the table's command is answered by the table: no error answer. */
    @Test
    @DisplayName("workspace/executeCommand for jawata.pasteJavaFile is answered by the table, never with the failed-command error")
    void aTableCommandIsAnsweredByTheTableAndNotRefused() throws Exception {
        LspSession session = new LspSession(helper.loadProject("simple-maven"), "editor-commands-test");

        JsonNode answer = session.ask("workspace/executeCommand",
            Map.of("command", "jawata.pasteJavaFile", "arguments", List.of(Map.of("uri", "file:///no/such/Pasted.java"))));

        assertTrue(answer.isNull() || answer.isMissingNode() || answer.isObject(), answer.toString());
    }

    /** An id no table serves still goes to the navigation tools, which refuse an unknown name as before. */
    @Test
    @DisplayName("an id that no table serves still goes to the navigation tools and is refused as before")
    void anIdNoTableServesStillGoesToTheNavigationTools() throws Exception {
        LspSession session = new LspSession(helper.loadProject("simple-maven"), "editor-commands-test");

        String refusal = session.refusalOf("workspace/executeCommand", Map.of("command", "no.such.command", "arguments", List.of(Map.of())));

        assertTrue(refusal.contains("no.such.command"), refusal);
    }

    /** The initialize answer lists the five new ids after jawata.pasteJavaFile, in the order the table gives. */
    @Test
    @DisplayName("the initialize answer lists the five new ids after jawata.pasteJavaFile, in the table's order")
    void theInitializeAnswerListsTheSourcePathAndModuleInfoIdsAfterThePasteCommand() throws Exception {
        LspSession session = new LspSession(helper.loadProject("simple-maven"), "editor-commands-test");

        JsonNode commands = session.ask("initialize", Map.of()).path("capabilities").path("executeCommandProvider").path("commands");

        List<String> listed = new ArrayList<>();
        commands.forEach(name -> listed.add(name.asText()));
        int paste = listed.indexOf("jawata.pasteJavaFile");
        assertTrue(paste > listed.indexOf(LspRefactorings.COMMAND), listed.toString());
        assertEquals(List.of("jawata.pasteJavaFile", "jawata.project.updateSourceAttachment", "jawata.project.addToSourcePath",
            "jawata.project.removeFromSourcePath", "jawata.project.listSourcePaths", "jawata.project.createModuleInfo"),
            listed.subList(paste, listed.size()), listed.toString());
    }

    /** listSourcePaths with a projectPath no loaded project holds is answered ok=false naming the path, not refused as an error. */
    @Test
    @DisplayName("workspace/executeCommand for jawata.project.listSourcePaths with an unloaded projectPath answers ok=false naming it")
    void listSourcePathsWithAnUnloadedProjectIsAnsweredNotRefused() throws Exception {
        LspSession session = new LspSession(helper.loadProject("simple-maven"), "editor-commands-test");
        String unloaded = "/nonexistent-jawata-editor-commands/Outside";

        JsonNode answer = session.ask("workspace/executeCommand",
            Map.of("command", "jawata.project.listSourcePaths", "arguments", List.of(Map.of("projectPath", unloaded))));

        assertFalse(answer.path("ok").asBoolean(), answer.toString());
        assertTrue(answer.path("message").asText().contains(unloaded), answer.toString());
    }

    /** createModuleInfo with a projectPath no loaded project holds is answered ok=false naming the path, not refused as an error. */
    @Test
    @DisplayName("workspace/executeCommand for jawata.project.createModuleInfo with an unloaded projectPath answers ok=false naming it")
    void createModuleInfoWithAnUnloadedProjectIsAnsweredNotRefused() throws Exception {
        LspSession session = new LspSession(helper.loadProject("simple-maven"), "editor-commands-test");
        String unloaded = "/nonexistent-jawata-editor-commands/Outside.java";

        JsonNode answer = session.ask("workspace/executeCommand",
            Map.of("command", "jawata.project.createModuleInfo", "arguments", List.of(Map.of("projectPath", unloaded))));

        assertFalse(answer.path("ok").asBoolean(), answer.toString());
        assertTrue(answer.path("message").asText().contains(unloaded), answer.toString());
    }
}
