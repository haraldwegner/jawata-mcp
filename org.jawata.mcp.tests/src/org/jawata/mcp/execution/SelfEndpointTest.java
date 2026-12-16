package org.jawata.mcp.execution;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Sprint 28h, the dogfood after release (z34): a real Claude, started through the command line, was not known to the engine as the hire it
 * was. Its plan id travelled only as a header, which a brain's tool server was seen to drop, so the engine took its calls for the anonymous
 * caller's: a full test run it ordered kept no reason on its hire and the seat rules did not see it. The ACP path already puts the id in the
 * URL as well; the command-line path now does too.
 */
class SelfEndpointTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static JsonNode serverOf(SelfEndpoint endpoint) throws Exception {
        return JSON.readTree(endpoint.claudeMcpConfig()).path("mcpServers").path(SelfEndpoint.SERVER_NAME);
    }

    @Test
    @DisplayName("28h z34: a Claude hire's tool server names its session in the URL as well as in the header, so a client that drops the header still arrives as that hire; an unbound endpoint names none")
    void aClaudeHiresToolServerCarriesItsSessionInTheUrl() throws Exception {
        SelfEndpoint bound = new SelfEndpoint("http://127.0.0.1:41234/mcp", "secret-key").forSession("plan-7");
        SelfEndpoint unbound = new SelfEndpoint("http://127.0.0.1:41234/mcp", "secret-key");

        JsonNode with = serverOf(bound);
        JsonNode without = serverOf(unbound);

        assertEquals("http://127.0.0.1:41234/mcp?session=plan-7", with.path("url").asText(),
            "the session id was handed over only as a header, which a brain's tool server was seen to drop: " + with);
        assertEquals("plan-7", with.path("headers").path(SelfEndpoint.SESSION_HEADER).asText(),
            "the header the engine reads first is no longer sent: " + with);
        assertFalse(without.path("url").asText().contains("?session="),
            "CONTROL: an unbound endpoint put a session id in the URL: " + without);
        assertFalse(without.path("headers").has(SelfEndpoint.SESSION_HEADER),
            "CONTROL: an unbound endpoint sent a session header: " + without);
    }

    private static final SelfEndpoint.Door DOOR = new SelfEndpoint.Door("/opt/door/jawata-forwarder", "/opt/door/routes.json",
        "host-ws", "chat-1", "win-a", "/w", "java-ws");

    private static final String THE_DOOR_ARGS = "[\"--routes\",\"/opt/door/routes.json\",\"--agent\"]";

    @Test
    @DisplayName("E6b: with a door, mcpServers answers exactly one stdio entry named jawata, whether or not the brain can attach HTTP, and its env holds the six pinned variables")
    void aDoorIsTheOneStdioServerWhateverTheBrainCanAttach() throws Exception {
        SelfEndpoint endpoint = new SelfEndpoint("http://127.0.0.1:41234/mcp", "secret-key", "hire-7", DOOR);
        for (boolean http : new boolean[] {true, false}) {
            JsonNode servers = JSON.readTree(SelfEndpoint.mcpServers(endpoint, http).toString());
            assertEquals(1, servers.size(), "with http=" + http + " the door was not the one entry: " + servers);
            JsonNode server = servers.get(0);
            assertEquals("jawata", server.path("name").asText(), "http=" + http + ": " + server);
            assertEquals("/opt/door/jawata-forwarder", server.path("command").asText(), "http=" + http + ": " + server);
            assertEquals(JSON.readTree(THE_DOOR_ARGS), server.path("args"), "http=" + http + ": " + server);
            assertEquals(JSON.readTree("[{\"name\":\"JAWATA_DOOR_SESSION\",\"value\":\"hire-7\"},{\"name\":\"JAWATA_DOOR_HOST\",\"value\":\"host-ws\"},"
                + "{\"name\":\"JAWATA_DOOR_CHAT_SESSION\",\"value\":\"chat-1\"},{\"name\":\"JAWATA_DOOR_WINDOW\",\"value\":\"win-a\"},"
                + "{\"name\":\"JAWATA_DOOR_CWD\",\"value\":\"/w\"},{\"name\":\"JAWATA_DOOR_JAVA_WORKSPACE\",\"value\":\"java-ws\"}]"),
                server.path("env"), "http=" + http + ": " + server);
            assertFalse(server.has("url"), "the door entry names the engine's URL: " + server);
        }
    }

    @Test
    @DisplayName("E6b: a door endpoint with no session gives an empty JAWATA_DOOR_SESSION")
    void aDoorWithNoSessionSaysAnEmptySession() throws Exception {
        SelfEndpoint endpoint = new SelfEndpoint("http://127.0.0.1:41234/mcp", "secret-key", null, DOOR);
        JsonNode env = JSON.readTree(SelfEndpoint.mcpServers(endpoint, true).toString()).get(0).path("env");
        assertEquals("JAWATA_DOOR_SESSION", env.get(0).path("name").asText());
        assertEquals("", env.get(0).path("value").asText(), "an absent session was not an empty string: " + env);
    }

    @Test
    @DisplayName("E6b: with a door, claudeMcpConfig holds the same server in Claude's stdio form and nothing of the engine's URL or key")
    void aDoorInClaudesStdioForm() throws Exception {
        SelfEndpoint endpoint = new SelfEndpoint("http://127.0.0.1:41234/mcp", "secret-key", "hire-7", DOOR);
        String config = endpoint.claudeMcpConfig();
        assertEquals(JSON.readTree("{\"mcpServers\":{\"jawata\":{\"type\":\"stdio\",\"command\":\"/opt/door/jawata-forwarder\",\"args\":" + THE_DOOR_ARGS
            + ",\"env\":{\"JAWATA_DOOR_SESSION\":\"hire-7\",\"JAWATA_DOOR_HOST\":\"host-ws\",\"JAWATA_DOOR_CHAT_SESSION\":\"chat-1\","
            + "\"JAWATA_DOOR_WINDOW\":\"win-a\",\"JAWATA_DOOR_CWD\":\"/w\",\"JAWATA_DOOR_JAVA_WORKSPACE\":\"java-ws\"}}}}"),
            JSON.readTree(config), config);
        assertFalse(config.contains("secret-key") || config.contains("127.0.0.1"), "the door config carries the engine's key or URL: " + config);
    }

    @Test
    @DisplayName("E6b, parity: without a door both renderings are today's, byte for byte")
    void withoutADoorTheRenderingsAreTodays() throws Exception {
        SelfEndpoint endpoint = new SelfEndpoint("http://127.0.0.1:41234/mcp", "secret-key", "plan-7");
        assertEquals("{\"mcpServers\":{\"jawata\":{\"type\":\"http\",\"url\":\"http://127.0.0.1:41234/mcp?session=plan-7\","
            + "\"headers\":{\"Authorization\":\"Bearer secret-key\",\"Mcp-Session-Id\":\"plan-7\"}}}}", endpoint.claudeMcpConfig());
        assertEquals("[{\"type\":\"http\",\"name\":\"jawata\",\"url\":\"http://127.0.0.1:41234/mcp?session=plan-7\",\"headers\":"
            + "[{\"name\":\"Authorization\",\"value\":\"Bearer secret-key\"},{\"name\":\"Mcp-Session-Id\",\"value\":\"plan-7\"}]}]",
            SelfEndpoint.mcpServers(endpoint, true).toString());
        assertEquals(SelfEndpoint.stdioServerFor(endpoint).map(node -> "[" + node + "]").orElse("[]"),
            SelfEndpoint.mcpServers(endpoint, false).toString());
    }
}
