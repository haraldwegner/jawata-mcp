package org.jawata.mcp.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.OptionalLong;

import org.jawata.mcp.models.ToolResponse;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * The shell keeps its environment and takes out only what the forbid list names, after the login profile has set its variables
 * (sprint 28h-bugfixes, 1a, M1p). The list is the one in the access policy; with no policy serving the call, the shipped one.
 */
class ShellEnvironmentTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final boolean WINDOWS = System.getProperty("os.name", "").toLowerCase().contains("win");

    @TempDir
    Path dir;

    private String run(Map<String, String> environment, String command) throws Exception {
        ToolResponse answer = new ShellTool(OptionalLong::empty, environment)
            .execute(JSON.createObjectNode().put("command", command).put("folder", dir.toString()));
        assertTrue(answer.isSuccess(), String.valueOf(answer.getError()));
        String json = JSON.writeValueAsString(answer.getData());
        String output = JSON.readTree(json).path("output").asText().strip();
        // the person's own login profile may print a line of its own first; the command's answer is the last line
        return output.substring(output.lastIndexOf('\n') + 1);
    }

    @Test
    @DisplayName("a forbidden variable set in the engine's environment is gone in the command, and one not on the list is still there")
    void aForbiddenVariableFromTheEngineIsTakenOut() throws Exception {
        assumeFalse(WINDOWS, "the fixture is a POSIX shell; the Windows path has no equivalent one-liner");
        String out = run(Map.of("GITHUB_TOKEN", "ghp-secret", "MY_SERVICE_API_KEY", "k-secret", "KEEP_ME", "kept"),
            "echo \"[$GITHUB_TOKEN][$MY_SERVICE_API_KEY][$KEEP_ME]\"");
        assertEquals("[][][kept]", out);
    }

    @Test
    @DisplayName("a forbidden variable the login profile sets is gone in the command too")
    void aForbiddenVariableFromTheLoginProfileIsTakenOut() throws Exception {
        assumeFalse(WINDOWS, "the fixture is a POSIX shell; the Windows path has no equivalent one-liner");
        Path home = Files.createDirectories(dir.resolve("home"));
        Files.writeString(home.resolve(".bash_profile"), "export DEPLOY_TOKEN=from-profile\nexport PROFILE_KEEP=here\nPLAIN_PASSWORD=p\n");
        String out = run(Map.of("HOME", home.toString()), "echo \"[$DEPLOY_TOKEN][$PLAIN_PASSWORD][$PROFILE_KEEP]\"");
        assertEquals("[][][here]", out);
    }

    @Test
    @DisplayName("a build tool on the path is still found")
    void theBuildToolsAreStillFound() throws Exception {
        assumeFalse(WINDOWS, "the fixture is a POSIX shell; the Windows path has no equivalent one-liner");
        assertTrue(run(Map.of(), "command -v bash").endsWith("bash"));
    }
}
