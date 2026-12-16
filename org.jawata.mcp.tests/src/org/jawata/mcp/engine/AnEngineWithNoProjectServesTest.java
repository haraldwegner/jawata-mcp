package org.jawata.mcp.engine;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;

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
            SettingKeys.EMBED_DISABLED.name(), "true",
            // no real agent ever starts: a stand-in for main, and a registry that holds no command for claude-code
            "jawata.agent.brain", "{\"command\":[\"true\"],\"env\":{}}",
            "jawata.agent.hireBrains", "{\"claude-code\":{\"vendor\":\"anthropic\",\"model\":\"Haiku 5.5\"}}"));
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
    @DisplayName("E4, M1's missing proof: a chat of a window held by the workspace for windows without Java is told it has no Java project by the engine's own Java tool, while health_check and files still answer")
    void aChatOfAWindowWithoutJavaIsToldSoAndIsServedTheRest() throws Exception {
        // the engine's own tool list decides which Java tool it holds with no project: search_symbols where it is there, else the first marked one
        org.jawata.mcp.tools.ToolRegistry registry = engine.getToolRegistry();
        String javaTool = registry.getTool("search_symbols").isPresent() ? "search_symbols"
            : registry.getToolNames().stream().sorted().filter(name -> registry.getTool(name).orElseThrow().answersAboutJava()).findFirst().orElse("");
        assertFalse(javaTool.isEmpty(), "the engine holds no tool marked as Java, so no Java tool could be refused");
        registry.sessionFolders().declare("chat-m1", List.of(window), false, java.util.Optional.of("windows-without-java"), "", "");
        org.jawata.mcp.models.CallerIdentity chat = org.jawata.mcp.models.CallerIdentity.supplied("chat-m1");

        ToolResponse java = registry.callTool(javaTool, JSON.createObjectNode(), chat);
        ToolResponse health = registry.callTool("health_check", JSON.createObjectNode(), chat);
        ToolResponse files = registry.callTool("files", JSON.createObjectNode().put("action", "write")
            .put("path", window.resolve("note.md").toString()).put("content", "x"), chat);

        org.junit.jupiter.api.Assertions.assertAll(
            () -> assertFalse(java.isSuccess(), javaTool + " answered a chat of a window without Java"),
            () -> org.junit.jupiter.api.Assertions.assertEquals("This window has no Java project.", java.isSuccess() ? "" : java.getError().getMessage()),
            () -> assertTrue(health.isSuccess(), "health_check was refused: " + health.getError()),
            () -> assertTrue(files.isSuccess(), "files in the window's folder was refused: " + files.getError()));
    }

    /** The refusals of the Java rule, by the text they carry: the no-Java sentence and the held-elsewhere code. */
    private static boolean isTheJavaRefusal(ToolResponse response) {
        if (response.isSuccess()) {
            return false;
        }
        String said = String.valueOf(response.getError().getMessage()) + " " + response.getError().getCode();
        return said.contains("This window has no Java project.") || said.contains("WINDOW_JAVA_ELSEWHERE");
    }

    @Test
    @DisplayName("R2F2: a chat of a window without Java is answered by project(status) and project(order_done) as the Project Manager's record, and is told it has no Java project by project(list)")
    void aWindowWithoutJavaIsServedTheRecordActionsOfProjectAndNotItsJavaActions() throws Exception {
        org.jawata.mcp.tools.ToolRegistry registry = engine.getToolRegistry();
        assertTrue(registry.getTool("project").isPresent(), "this engine holds no project tool, so no project action could be judged");
        registry.sessionFolders().declare("chat-r2f2", List.of(window), false, java.util.Optional.of("windows-without-java"), "", "");
        org.jawata.mcp.models.CallerIdentity chat = org.jawata.mcp.models.CallerIdentity.supplied("chat-r2f2");

        ToolResponse status = registry.callTool("project", JSON.createObjectNode().put("action", "status"), chat);
        ToolResponse list = registry.callTool("project", JSON.createObjectNode().put("action", "list"), chat);
        ToolResponse orderDone = registry.callTool("project", JSON.createObjectNode().put("action", "order_done"), chat);

        org.junit.jupiter.api.Assertions.assertAll(
            () -> assertFalse(isTheJavaRefusal(status), "project(status), a record action, was refused by the Java rule: " + status.getError()),
            () -> assertFalse(list.isSuccess(), "project(list) was answered for a window without Java"),
            () -> org.junit.jupiter.api.Assertions.assertEquals("This window has no Java project.", list.isSuccess() ? "" : list.getError().getMessage()),
            () -> assertFalse(isTheJavaRefusal(orderDone), "project(order_done), a record action, was refused by the Java rule: " + orderDone.getError()));
    }

    @Test
    @DisplayName("a chat declared on a project-less engine may write inside its window's folder, and is refused a file outside it")
    void aDeclaredChatWritesItsWindowAndIsRefusedOutside() throws Exception {
        folders.declare("chat-m1", List.of(window), false, Optional.empty(), "", "");
        AccessCheck check = new AccessCheck(policy,
            session -> folders.workspaceOf(session, List.of(), List.of(), List.of()), home, temp);
        Path outside = Files.createDirectories(scratch.resolve("elsewhere"));

        assertTrue(check.refuse("chat-m1", JSON.readTree("{\"file_path\":" + JSON.writeValueAsString(window.resolve("note.md").toString()) + "}"))
            .isEmpty(), "the declared chat was refused a file inside its window's folder");
        assertFalse(check.refuse("chat-m1", JSON.readTree("{\"file_path\":" + JSON.writeValueAsString(outside.resolve("E.md").toString()) + "}"))
            .isEmpty(), "CONTROL: a file outside the window's folder was let through");
    }
}
