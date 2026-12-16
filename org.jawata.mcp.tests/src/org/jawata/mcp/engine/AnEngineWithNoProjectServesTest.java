package org.jawata.mcp.engine;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.jawata.mcp.access.AccessCheck;
import org.jawata.mcp.access.SessionFolders;
import org.jawata.mcp.contract.FakeHost;
import org.jawata.mcp.models.ToolResponse;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * The proof of the assumption the studio's own engine for a window without Java relies on (sprint 28i, step M1): an engine whose workspace
 * holds no Java project answers {@code health_check}, and lets a chat declared on it write inside its window's folder and no further.
 * READY is not proved here: {@code build/empty-workspace-engine-check.sh} proves it on a real launch of the built jar, and a stand-in
 * engine booted with no workspace file at all stays NOT_LOADED (pending), which is why the studio writes an empty {@code workspace.json}.
 * The host here is a stand-in with no workspace file, so nothing is loaded and no agent process is started: no test here runs a real
 * agent.
 */
class AnEngineWithNoProjectServesTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @TempDir
    Path scratch;

    private FakeHost host;
    private JawataEngine engine;
    private Path window;
    private Path policy;
    private Path home;
    private Path temp;
    private final SessionFolders folders = new SessionFolders();

    @BeforeEach
    void assembleAnEngineWithNoProject() throws Exception {
        host = new FakeHost(scratch.resolve("engine"), Map.of(
            SettingKeys.EXPERIENCE_STORE.name(), "memory",
            SettingKeys.EMBED_DISABLED.name(), "true"));
        engine = JawataEngine.assemble(host);
        EngineState.current().booted();
        window = Files.createDirectories(scratch.resolve("window"));
        policy = scratch.resolve("access-policy.json");
        Files.writeString(policy, "{\"allow\":[\"${workspace}\"],\"deny\":[]}");
        home = Files.createDirectories(scratch.resolve("home"));
        temp = Files.createDirectories(scratch.resolve("temp"));
    }

    @AfterEach
    void stopTheEngine() {
        engine.stop();
        EngineEnvironment.hostedBy(null, null);
        EngineState.current().reset();
        org.jawata.mcp.knowledge.EmbeddingServiceTestHooks.forgetTheSharedService();
    }

    private ToolResponse call(String tool, String argumentsJson) throws Exception {
        JsonNode arguments = JSON.readTree(argumentsJson);
        return engine.api().tools().callTool(tool, arguments);
    }

    @Test
    @DisplayName("an engine whose workspace holds no project answers health_check with success")
    void anEngineWithNoProjectAnswersHealthCheck() throws Exception {
        ToolResponse response = call("health_check", "{}");

        assertTrue(response.isSuccess(), "health_check of a project-less engine failed: " + response.getError());
    }

    @Test
    @DisplayName("a chat declared on a project-less engine may write inside its window's folder, and is refused a file outside it")
    void aDeclaredChatWritesItsWindowAndIsRefusedOutside() throws Exception {
        folders.declare("chat-m1", List.of(window), false);
        AccessCheck check = new AccessCheck(policy,
            session -> folders.workspaceOf(session, List.of(), List.of(), List.of()), home, temp);
        Path outside = Files.createDirectories(scratch.resolve("elsewhere"));

        assertTrue(check.refuse("chat-m1", JSON.readTree("{\"file_path\":" + JSON.writeValueAsString(window.resolve("note.md").toString()) + "}"))
            .isEmpty(), "the declared chat was refused a file inside its window's folder");
        assertFalse(check.refuse("chat-m1", JSON.readTree("{\"file_path\":" + JSON.writeValueAsString(outside.resolve("E.md").toString()) + "}"))
            .isEmpty(), "CONTROL: a file outside the window's folder was let through");
    }
}
