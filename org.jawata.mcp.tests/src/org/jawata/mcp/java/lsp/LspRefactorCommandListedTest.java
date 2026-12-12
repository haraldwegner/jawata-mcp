package org.jawata.mcp.java.lsp;

import static org.junit.jupiter.api.Assertions.assertEquals;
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
 * 28h-bugfixes 2d, decision 21 (Sprint 28i Stage 25): the language server lists {@code jawata.refactor} in its {@code executeCommandProvider}, so an
 * editor that wires commands from that list (Theia) needs no hand wiring, and running it reaches the staging of the catalogue.
 */
class LspRefactorCommandListedTest {

    @RegisterExtension
    TestProjectHelper helper = new TestProjectHelper();

    @Test
    @DisplayName("the initialize answer lists jawata.refactor among the commands of executeCommandProvider, beside the engine's tools")
    void theInitializeAnswerListsTheRefactorCommand() throws Exception {
        LspSession session = new LspSession(helper.loadProject("simple-maven"), "refactor-command-test");

        JsonNode commands = session.ask("initialize", Map.of()).path("capabilities").path("executeCommandProvider").path("commands");

        List<String> listed = new ArrayList<>();
        commands.forEach(name -> listed.add(name.asText()));
        assertTrue(listed.contains(LspRefactorings.COMMAND), listed.toString());
        assertEquals("jawata.refactor", LspRefactorings.COMMAND);
        assertTrue(listed.contains("search_symbols"), "the tools stay listed: " + listed);
    }

    @Test
    @DisplayName("a command that is not listed is refused, as before")
    void aCommandThatIsNotListedIsRefused() throws Exception {
        LspSession session = new LspSession(helper.loadProject("simple-maven"), "refactor-command-test");

        String refusal = session.refusalOf("workspace/executeCommand", Map.of("command", "no.such.command", "arguments", List.of(Map.of())));

        assertTrue(refusal.contains("no.such.command"), refusal);
    }

    @Test
    @DisplayName("running jawata.refactor through executeCommand reaches the staging of the catalogue, which refuses an id it does not offer with its own sentence")
    void theListedCommandReachesTheStaging() throws Exception {
        LspSession session = new LspSession(helper.loadProject("simple-maven"), "refactor-command-test");

        String refusal = session.refusalOf("workspace/executeCommand",
            Map.of("command", LspRefactorings.COMMAND, "arguments", List.of(Map.of("id", "no.such.refactoring", "uri", "file:///x/Foo.java"))));

        assertTrue(refusal.contains("no refactoring is offered under the id 'no.such.refactoring'"), refusal);
    }
}
