package org.jawata.mcp.tools.project;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.jawata.mcp.contract.FakeHost;
import org.jawata.mcp.engine.EngineEnvironment;
import org.jawata.mcp.engine.EngineState;
import org.jawata.mcp.engine.JawataEngine;
import org.jawata.mcp.engine.SettingKeys;
import org.jawata.mcp.java.JavaProvider;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.resident.ResidentHostWorkspace;
import org.jawata.resident.workspace.HeadlessModelSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * R1.1 row 5.5b (audit round 2, R2-1; spec B5 measure 5, second half): a Java project added to a running engine that holds no Java
 * model is loaded and answered by the Java tools without a restart. The language is the REAL Java provider over an empty model, not a
 * stand-in: the defect lived in the one place a stand-in cannot reach, the provider's own answer to "what workspace is loaded".
 */
class AJavaProjectAddedToARunningEngineIsAnsweredWithoutARestartTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String NOTHING = "{\"query\":\"NoSuchThingAnywhere\"}";

    @TempDir
    Path scratch;

    private JawataEngine engine;
    private JavaProvider provider;

    @BeforeEach
    void assembleTheEngineWithTheRealJavaProviderAndNoProject() throws Exception {
        FakeHost host = new FakeHost(scratch.resolve("engine"), Map.of(
            SettingKeys.EXPERIENCE_STORE.name(), "memory",
            SettingKeys.EMBED_DISABLED.name(), "true"));
        engine = JawataEngine.assemble(host);
        EngineState.current().booted();
        HeadlessModelSource model = new HeadlessModelSource();
        provider = new JavaProvider(model, new ResidentHostWorkspace(model));
        engine.whiteboard().bindProvider(provider);
    }

    @AfterEach
    void stopTheEngine() {
        engine.whiteboard().unbindProvider(provider);
        engine.stop();
        EngineEnvironment.hostedBy(null, null);
        org.jawata.mcp.engine.EngineStateReset.reset();
        org.jawata.mcp.knowledge.EmbeddingServiceTestHooks.forgetTheSharedService();
    }

    private JsonNode call(String tool, String arguments) throws Exception {
        ToolResponse response = engine.api().tools().callTool(tool, JSON.readTree(arguments));
        return JSON.valueToTree(response);
    }

    private Path aTinyJavaProject() throws Exception {
        Path root = Files.createDirectories(scratch.resolve("tiny"));
        Files.writeString(root.resolve("pom.xml"), """
            <project xmlns="http://maven.apache.org/POM/4.0.0">
              <modelVersion>4.0.0</modelVersion>
              <groupId>test</groupId><artifactId>tiny</artifactId><version>1</version>
              <properties><maven.compiler.release>21</maven.compiler.release></properties>
            </project>
            """);
        Files.writeString(Files.createDirectories(root.resolve("src/main/java/p")).resolve("A.java"), "package p; public class A {}\n");
        return root;
    }

    @Test
    @DisplayName("project add on an engine whose Java provider holds no model loads the project, and the Java tools then answer it")
    void aProjectAddedToAnEngineWithNoJavaModelIsLoadedAndAnswered() throws Exception {
        JsonNode before = call("search_symbols", NOTHING);
        assertEquals("NOT_APPLICABLE", before.path("error").path("code").asText(""),
            "with no Java project the Java tool is not applicable: " + before);

        String add = JSON.createObjectNode().put("action", "add").put("projectPath", aTinyJavaProject().toString()).toString();
        JsonNode added = call("project", add);
        assertTrue(added.path("success").asBoolean(false),
            "the add must load the project, not fail with 'no language is loaded': " + added.path("error"));
        assertEquals("loaded", added.path("data").path("status").asText(""), "the add answers status loaded: " + added);
        String key = added.path("data").path("projectKey").asText("");
        assertFalse(key.isEmpty(), "the add names the project it loaded: " + added);

        JsonNode after = call("search_symbols", NOTHING);
        assertTrue(after.path("success").asBoolean(false), "the Java tool answers once the project is added: " + after);
        List<String> searched = new ArrayList<>();
        after.path("meta").path("searched").path("java").path("projects").forEach(p -> searched.add(p.asText()));
        assertTrue(searched.contains(key), "meta.searched.java.projects names the added project " + key + ": " + searched);
    }
}
