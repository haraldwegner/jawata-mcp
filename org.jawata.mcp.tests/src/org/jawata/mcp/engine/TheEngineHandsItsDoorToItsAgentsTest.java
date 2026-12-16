package org.jawata.mcp.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.jawata.mcp.contract.FakeHost;
import org.jawata.mcp.execution.HireRegistry;
import org.jawata.mcp.execution.SelfEndpoint;
import org.jawata.mcp.models.WorkspaceIdentity;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Step E6b of interim cut B1: the engine gives every endpoint it creates the source of the doors of its sessions, built from the two door
 * settings, the chats declared on this engine and the hire lineage. The host here is a stand-in with no workspace file; no agent and no
 * program of the door is started: only the values the engine would put in an agent's tool server are read.
 */
class TheEngineHandsItsDoorToItsAgentsTest {

    @TempDir
    Path scratch;

    private JawataEngine engine;

    private void assembleWith(Map<String, String> doorSettings) throws Exception {
        Map<String, String> settings = new HashMap<>(doorSettings);
        settings.put(SettingKeys.EXPERIENCE_STORE.name(), "memory");
        settings.put(SettingKeys.EMBED_DISABLED.name(), "true");
        engine = JawataEngine.assemble(new FakeHost(scratch.resolve("engine"), settings));
        EngineState.current().booted();
    }

    @AfterEach
    void stopTheEngine() {
        if (engine != null) {
            engine.stop();
            engine = null;
        }
        EngineEnvironment.hostedBy(null, null);
        EngineState.current().reset();
        org.jawata.mcp.knowledge.EmbeddingServiceTestHooks.forgetTheSharedService();
    }

    private String aHireOfADeclaredChat() {
        String chat = "chat-" + UUID.randomUUID();
        String hire = "hire-" + UUID.randomUUID();
        HireRegistry.shared().speaksFor(hire, chat);
        engine.getToolRegistry().sessionFolders().declare(chat, List.of(), false, Optional.of("java-ws"), "win-a", "/w");
        return hire;
    }

    @Test
    @DisplayName("E6b: an engine started with both door settings answers a hire's door: the program and routes, the host's name, the chat the hire leads back to and the chat's window, cwd and java workspace; its api hands out the same source")
    void anEngineWithBothSettingsAnswersTheDoorOfAHire() throws Exception {
        assembleWith(Map.of(DoorSource.PROGRAM_SETTING, "/opt/door/jawata-forwarder", DoorSource.ROUTES_SETTING, "/opt/door/routes.json"));
        String hire = aHireOfADeclaredChat();

        SelfEndpoint.Door door = engine.api().doorSource().apply(hire);

        assertNotNull(door, "the engine answered no door for a hire");
        assertEquals("/opt/door/jawata-forwarder", door.program());
        assertEquals("/opt/door/routes.json", door.routes());
        assertEquals(WorkspaceIdentity.name() == null ? "" : WorkspaceIdentity.name(), door.host());
        assertEquals(HireRegistry.shared().rootOf(hire), door.chatSession());
        assertEquals("win-a", door.window());
        assertEquals("/w", door.cwd());
        assertEquals("java-ws", door.javaWorkspace());
    }

    @Test
    @DisplayName("E6b: every endpoint the engine creates carries the door of the session it is bound to, and an engine without both settings gives none")
    void anEndpointOfTheEngineCarriesTheDoorOfItsSession() throws Exception {
        assembleWith(Map.of(DoorSource.PROGRAM_SETTING, "/opt/door/jawata-forwarder", DoorSource.ROUTES_SETTING, "/opt/door/routes.json"));
        String hire = aHireOfADeclaredChat();
        SelfEndpoint bound = engine.endpointAt("http://127.0.0.1:41234/mcp", "secret-key").forSession(hire);

        assertNotNull(bound.door(), "the endpoint of the engine bound to a hire carries no door");
        assertEquals("win-a", bound.door().window());
        org.junit.jupiter.api.Assertions.assertTrue(bound.claudeMcpConfig().contains("\"JAWATA_DOOR_SESSION\":\"" + hire + "\""), bound.claudeMcpConfig());
    }

    @Test
    @DisplayName("E6b, the control: an engine started with only one of the two settings answers no door and its endpoints carry none")
    void anEngineWithOnlyOneSettingGivesNoDoor() throws Exception {
        assembleWith(Map.of(DoorSource.PROGRAM_SETTING, "/opt/door/jawata-forwarder"));
        String hire = aHireOfADeclaredChat();

        assertNull(engine.api().doorSource().apply(hire), "with one setting the engine answered a door");
        assertNull(engine.endpointAt("http://127.0.0.1:41234/mcp", "secret-key").forSession(hire).door(), "with one setting the endpoint carried a door");
    }
}
