package org.jawata.mcp.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.jawata.mcp.engine.EngineApi;
import org.jawata.mcp.execution.ScheduledHires;
import org.jawata.mcp.protocol.JsonRpcMessage;
import org.jawata.spi.host.EngineSettings;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;

/**
 * Golden of the commands the agent advertises for the seats and skills the studio ships, captured before the typed-word table moves
 * out of AgentFace. The list the chat sees must stay byte-identical.
 */
class AdvertisedCommandsGoldenTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    /** The availableCommands array as JSON text, captured on the code before the change. */
    private static final String EXPECTED_TEXT = "[{\"name\":\"refactor\",\"description\":\"Purpose of architect.\",\"_meta\":{\"jawata/group\":\"seat\"}},"
        + "{\"name\":\"catalogue\",\"description\":\"Purpose of cataloguer.\",\"_meta\":{\"jawata/group\":\"seat\"}},"
        + "{\"name\":\"chief-engineer\",\"description\":\"Purpose of chief-engineer.\",\"_meta\":{\"jawata/group\":\"seat\"}},"
        + "{\"name\":\"consult\",\"description\":\"Purpose of consultant.\",\"_meta\":{\"jawata/group\":\"seat\"}},"
        + "{\"name\":\"debug\",\"description\":\"Purpose of debugger.\",\"_meta\":{\"jawata/group\":\"seat\"}},"
        + "{\"name\":\"javadocs\",\"description\":\"Purpose of javadoc-writer.\",\"_meta\":{\"jawata/group\":\"seat\"}},"
        + "{\"name\":\"main\",\"description\":\"Purpose of main.\",\"_meta\":{\"jawata/group\":\"seat\"}},"
        // 2f-arch-6b: observer has a command:, so it is a word now even though its file's old typed: false line is no longer read
        + "{\"name\":\"observer\",\"description\":\"Purpose of observer.\",\"_meta\":{\"jawata/group\":\"seat\"}},"
        + "{\"name\":\"pm\",\"description\":\"Purpose of pm.\",\"_meta\":{\"jawata/group\":\"seat\"}},"
        + "{\"name\":\"profile\",\"description\":\"Purpose of profiler.\",\"_meta\":{\"jawata/group\":\"seat\"}},"
        + "{\"name\":\"release\",\"description\":\"Purpose of release-manager.\",\"_meta\":{\"jawata/group\":\"seat\"}},"
        + "{\"name\":\"report\",\"description\":\"Purpose of report.\",\"_meta\":{\"jawata/group\":\"seat\"}},"
        + "{\"name\":\"review\",\"description\":\"Purpose of review.\",\"_meta\":{\"jawata/group\":\"seat\"}},"
        + "{\"name\":\"rottenmeier\",\"description\":\"Purpose of rottenmeier.\",\"_meta\":{\"jawata/group\":\"seat\"}},"
        + "{\"name\":\"test-manager\",\"description\":\"Purpose of test-manager.\",\"_meta\":{\"jawata/group\":\"seat\"}},"
        + "{\"name\":\"cover\",\"description\":\"Purpose of test-writer.\",\"_meta\":{\"jawata/group\":\"seat\"}},"
        + "{\"name\":\"ux\",\"description\":\"Purpose of ux.\",\"_meta\":{\"jawata/group\":\"seat\"}},"
        + "{\"name\":\"brainstorm\",\"description\":\"Purpose of brainstorm.\",\"_meta\":{\"jawata/group\":\"skill\"}},"
        + "{\"name\":\"memorize\",\"description\":\"Purpose of memorize.\",\"_meta\":{\"jawata/group\":\"skill\"}},"
        + "{\"name\":\"setup\",\"description\":\"Purpose of setup.\",\"_meta\":{\"jawata/group\":\"skill\"}},"
        + "{\"name\":\"sprint\",\"description\":\"Purpose of sprint.\",\"_meta\":{\"jawata/group\":\"skill\"}}]";

    /** The UTF-8 byte length of EXPECTED_TEXT: 1778 before the change, plus the 89 bytes of the observer entry (2f-arch-6b). */
    private static final int EXPECTED_BYTES = 1867;

    /** The names in the order the array has them. */
    private static final List<String> EXPECTED_NAMES = List.of("refactor", "catalogue", "chief-engineer", "consult", "debug", "javadocs",
        "main", "observer", "pm", "profile", "release", "report", "review", "rottenmeier", "test-manager", "cover", "ux", "brainstorm",
        "memorize", "setup", "sprint");

    /** name, command (empty: none), typed ("true" or "false"); the typed column is written into the file and is no longer read (2f-arch-6b). */
    private static final String[][] SEATS = {
        {"test-manager", "test-manager", "true"},
        {"main", "main", "true"},
        {"test-writer", "cover", "true"},
        {"spec-auditor", "", "false"},
        {"ux", "ux", "true"},
        {"cataloguer", "catalogue", "true"},
        {"tester", "", "false"},
        {"consultant", "consult", "true"},
        {"architect", "refactor", "true"},
        {"review", "review", "true"},
        {"chief-engineer", "chief-engineer", "true"},
        {"profiler", "profile", "true"},
        {"release-manager", "release", "true"},
        {"spec-editor", "", "false"},
        {"rottenmeier", "rottenmeier", "true"},
        {"report", "report", "true"},
        {"javadoc-writer", "javadocs", "true"},
        {"pm", "pm", "true"},
        {"btw", "", "false"},
        {"debugger", "debug", "true"},
        {"senior-developer", "", "false"},
        {"observer", "observer", "false"},
        {"developer", "", "false"},
    };

    private static final String[] SKILLS = {"brainstorm", "memorize", "setup", "sprint"};

    /** The commands the default face advertises to a session on an engine whose settings name the two folders. */
    private static List<JsonNode> advertised(Path seats, Path skills) {
        EngineSettings settings = key -> switch (key) {
            case ScheduledHires.SEATS_SETTING -> Optional.of(seats.toString());
            case AgentFace.SKILLS_SETTING -> Optional.of(skills.toString());
            default -> Optional.empty();
        };
        EngineApi engine = (EngineApi) Proxy.newProxyInstance(EngineApi.class.getClassLoader(), new Class<?>[] {EngineApi.class},
            (proxy, method, args) -> "settings".equals(method.getName()) ? settings : null);
        List<JsonNode> said = new ArrayList<>();
        AgentFace face = new AgentFace();
        face.attach(engine);
        AcpServer server = face.open((prompt, chunks) -> chunks.accept("x"), message -> said.add(JSON.valueToTree(message)), null);
        server.receive(JsonRpcMessage.request(1, "session/new", JSON.createObjectNode().put("cwd", "/w")));
        List<JsonNode> commands = new ArrayList<>();
        for (JsonNode message : said) {
            JsonNode update = message.path("params").path("update");
            if ("available_commands_update".equals(update.path("sessionUpdate").asText())) {
                update.path("availableCommands").forEach(commands::add);
            }
        }
        return commands;
    }

    private static String seatFile(String name, String command, String typed) {
        StringBuilder text = new StringBuilder("---\nname: " + name + "\n");
        if (!command.isEmpty()) {
            text.append("command: ").append(command).append("\n");
        }
        if ("false".equals(typed)) {
            text.append("typed: false\n");
        }
        return text.append("purpose: Purpose of ").append(name).append(".\n---\n\nYou are the ").append(name).append(" seat.\n").toString();
    }

    /** Writes the folders, reads the advertised list and answers it as the JSON text of its array. */
    private static String listedText(Path dir, List<String> names) throws Exception {
        Path seats = Files.createDirectory(dir.resolve("seats"));
        Path skills = Files.createDirectory(dir.resolve("skills"));
        for (String[] seat : SEATS) {
            Files.writeString(seats.resolve(seat[0] + ".md"), seatFile(seat[0], seat[1], seat[2]), StandardCharsets.UTF_8);
        }
        for (String skill : SKILLS) {
            Files.writeString(skills.resolve(skill + ".md"),
                "---\nname: " + skill + "\npurpose: Purpose of " + skill + ".\n---\n\nThe " + skill + " text.\n", StandardCharsets.UTF_8);
        }
        ArrayNode array = JSON.createArrayNode();
        for (JsonNode command : advertised(seats, skills)) {
            array.add(command);
            names.add(command.path("name").asText());
        }
        return JSON.writeValueAsString(array);
    }

    @Test
    void theAdvertisedArrayIsTheGoldenTextAndByteLength(@TempDir Path dir) throws Exception {
        String text = listedText(dir, new ArrayList<>());
        assertEquals(EXPECTED_TEXT, text, "the advertised array changed");
        assertEquals(EXPECTED_BYTES, text.getBytes(StandardCharsets.UTF_8).length, "the byte length changed");
    }

    @Test
    void aSeatIsListedByItsCommandAndTheOldTypedLineIsNoLongerRead(@TempDir Path dir) throws Exception {
        List<String> names = new ArrayList<>();
        listedText(dir, names);
        assertEquals(EXPECTED_NAMES, names, "the names the array lists, in order");
        for (String[] seat : SEATS) {
            // 2f-arch-6b: a seat is a word only by its command:; the typed column is no longer read, so a seat with a command is listed either way
            boolean commanded = !seat[1].isEmpty();
            assertEquals(commanded, names.contains(commanded ? seat[1] : seat[0]), "seat " + seat[0] + " commanded=" + commanded);
        }
    }
}
