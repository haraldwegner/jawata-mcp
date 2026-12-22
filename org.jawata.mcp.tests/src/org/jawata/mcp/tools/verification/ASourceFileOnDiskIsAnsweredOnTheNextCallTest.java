package org.jawata.mcp.tools.verification;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.jawata.mcp.engine.LanguageAwareReconciler;
import org.jawata.mcp.fixtures.TestProjectHelper;
import org.jawata.mcp.java.JavaProvider;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.mcp.tools.SearchSymbolsTool;
import org.jawata.mcp.tools.ToolRegistry;
import org.jawata.resident.workspace.JdtServiceImpl;
import org.jawata.resident.workspace.OwnedReconciler;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * Sprint 28i R1.1 S0, pin (a): a {@code .java} file written on disk into the loaded project's
 * {@code src/main/java} is answered by the next {@code search_symbols} call: a new type is found,
 * a changed body answers its new type, and a deleted file is gone. Expected green on today's code.
 */
class ASourceFileOnDiskIsAnsweredOnTheNextCallTest {

    private static final String FIRST = "ZzPinAlphaOne";
    private static final String SECOND = "ZzPinAlphaTwo";

    @RegisterExtension
    TestProjectHelper helper = new TestProjectHelper();

    private final ObjectMapper mapper = new ObjectMapper();
    private JdtServiceImpl service;
    private ToolRegistry registry;

    private void wire() throws Exception {
        service = helper.loadProjectCopy("simple-maven");
        registry = new ToolRegistry();
        registry.register(org.jawata.mcp.tools.JavaNavigationTools.search(() -> service));
        OwnedReconciler host = new OwnedReconciler(() -> service);
        registry.setReconciler(new LanguageAwareReconciler(host, () -> List.of(new JavaProvider())));
    }

    private Path root() {
        return service.allProjects().iterator().next().projectRoot();
    }

    private ToolResponse search(String query) throws Exception {
        ObjectNode args = mapper.createObjectNode();
        args.put("query", query);
        ToolResponse answer = registry.callTool("search_symbols", args);
        assertTrue(answer.isSuccess(), "search_symbols for " + query + " must succeed; got: " + answer.getError());
        return answer;
    }

    private boolean finds(String name) throws Exception {
        ToolResponse answer = search(name);
        // only the results: the answer's data echoes the query, so the whole data contains any name
        return mapper.valueToTree(answer).path("data").path("results").toString().contains("\"" + name + "\"");
    }

    @Test
    @DisplayName("a .java file written after the baseline is found by the next search_symbols call for its type name")
    void aNewSourceFileIsFoundOnTheNextCall() throws Exception {
        wire();
        search("ZzPinBaseline");   // the baseline: the first call after the load takes it
        Path file = root().resolve("src/main/java/com/example/ZzPinAlphaOne.java");
        Files.createDirectories(file.getParent());
        Files.writeString(file, "package com.example;\npublic class " + FIRST + " {\n}\n");

        assertTrue(finds(FIRST), "the next search_symbols call finds " + FIRST + ", a type written to " + file + " after the baseline");
    }

    @Test
    @DisplayName("a changed .java file answers its new type name on the next search_symbols call")
    void aChangedSourceFileAnswersItsNewType() throws Exception {
        wire();
        search("ZzPinBaseline");
        Path file = root().resolve("src/main/java/com/example/ZzPinAlphaOne.java");
        Files.createDirectories(file.getParent());
        Files.writeString(file, "package com.example;\npublic class " + FIRST + " {\n}\n");
        assertTrue(finds(FIRST), "the first write is found before the change: " + FIRST);

        Files.writeString(file, "package com.example;\npublic class " + SECOND + " {\n}\n");

        assertTrue(finds(SECOND), "after the body of " + file + " was changed to declare " + SECOND + ", the next search_symbols call finds " + SECOND);
    }

    @Test
    @DisplayName("a deleted .java file is gone from the next search_symbols call for its type name")
    void aDeletedSourceFileIsGone() throws Exception {
        wire();
        search("ZzPinBaseline");
        Path file = root().resolve("src/main/java/com/example/ZzPinAlphaOne.java");
        Files.createDirectories(file.getParent());
        assertFalse(finds("ZzPinNeverWritten"), "a type that was never written is not found");
        Files.writeString(file, "package com.example;\npublic class " + FIRST + " {\n}\n");
        assertTrue(finds(FIRST), "the write is found before the delete: " + FIRST);

        Files.delete(file);

        assertFalse(finds(FIRST), "after " + file + " was deleted, the next search_symbols call no longer finds " + FIRST);
    }
}
