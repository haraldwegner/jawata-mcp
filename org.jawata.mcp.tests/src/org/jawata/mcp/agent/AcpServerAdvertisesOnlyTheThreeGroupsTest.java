package org.jawata.mcp.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;

import org.jawata.core.host.HostProcesses;
import org.jawata.mcp.execution.AcpBrainSession;
import org.jawata.mcp.execution.HireSite;
import org.jawata.mcp.execution.HiredBrain;
import org.jawata.mcp.execution.Hirer;
import org.jawata.mcp.execution.SeatTree;
import org.jawata.mcp.protocol.JsonRpcMessage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * The engine sends each command of the chat's list in one of three groups, {@code command}, {@code seat} or {@code skill} (S5 step 5, design
 * section 7): the program's own commands, such as {@code /compact}, are commands. The server here is built over a real {@link PrincipalBrain}
 * on the claude-code stand-in, which is registered and never started, so the group of {@code compact} is the one the engine itself gives it.
 */
class AcpServerAdvertisesOnlyTheThreeGroupsTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Set<String> THE_THREE = Set.of("command", "seat", "skill");
    private static final String REGISTRY = "{\"claude-code\":{\"command\":[\"stand-in-never-started\"]}}";

    @TempDir
    Path dir;

    private final List<JsonNode> said = new CopyOnWriteArrayList<>();
    private AcpServer server;

    @AfterEach
    void closeTheServer() {
        if (server != null) {
            server.closed();
        }
        org.jawata.mcp.execution.SeatBrains.uninstall();
    }

    /** Opens a session on a server whose brain is main on the claude-code stand-in, beside one seat and one skill; answers the commands the session was last sent as name@group. */
    private List<String> advertised() {
        PrincipalBrain brain = new PrincipalBrain(HostProcesses.system(), AcpBrainSession.programFor(REGISTRY, "claude-code"), HireSite.in(dir), null,
            List.of("inspect"), new Hirer(SeatTree.standard(), Map.of(), Set.of()), HiredBrain.Ceilings.of(Duration.ofSeconds(60)));
        server = new AcpServer(brain,
            () -> List.of(new AdvertisedCommand("refactor", "Refactors the code", "seat"), new AdvertisedCommand("review", "Reviews a change", "skill")),
            message -> said.add(JSON.valueToTree(message)), TurnBoundary.open(), AgentRecorder.off(), () -> brain);
        server.receive(JsonRpcMessage.request(1, "session/new", JSON.createObjectNode().put("cwd", "/w")));
        String session = said.stream().filter(m -> m.path("id").asInt() == 1 && m.path("result").has("sessionId")).findFirst().orElseThrow()
            .path("result").path("sessionId").asText();
        List<JsonNode> lists = said.stream().filter(m -> "session/update".equals(m.path("method").asText())
            && session.equals(m.path("params").path("sessionId").asText())
            && "available_commands_update".equals(m.path("params").path("update").path("sessionUpdate").asText()))
            .map(m -> m.path("params").path("update").path("availableCommands")).toList();
        assertFalse(lists.isEmpty(), "no available_commands_update was sent to the session: " + said);
        List<String> named = new ArrayList<>();
        lists.get(lists.size() - 1).forEach(c -> named.add(c.path("name").asText() + "@" + c.path("_meta").path("jawata/group").asText()));
        return named;
    }

    @Test
    void everyAdvertisedCommandCarriesExactlyOneOfCommandSeatOrSkill() {
        List<String> advertised = advertised();

        assertTrue(advertised.size() >= 3, "the list holds the seat, the skill and the program's own command: " + advertised);
        for (String entry : advertised) {
            String group = entry.substring(entry.indexOf('@') + 1);
            assertTrue(THE_THREE.contains(group), "a group other than command, seat or skill: " + entry + " in " + advertised);
        }
    }

    @Test
    void thePrincipalsOwnCommandCompactIsAdvertisedInTheGroupCommand() {
        List<String> advertised = advertised();

        assertEquals(1, advertised.stream().filter(entry -> entry.startsWith("compact@")).count(), "compact is listed once: " + advertised);
        assertTrue(advertised.contains("compact@command"), "compact is not in the group command: " + advertised);
    }
}
