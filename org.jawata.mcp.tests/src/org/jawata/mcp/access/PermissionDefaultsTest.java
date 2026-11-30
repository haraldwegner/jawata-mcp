package org.jawata.mcp.access;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * The one permission set (sprint 28h-bugfixes, 1a, M1a): the shipped defaults close every password, key, token and login file they name,
 * a file the person changed keeps the change and gains what it lacks, and a change decides the next call.
 */
class PermissionDefaultsTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    /** Each file the defaults close, relative to home: named from each program's documentation or by its file name, never opened. */
    private static final List<String> PASSWORD_FILES = List.of(".m2/settings.xml", ".m2/settings-security.xml", ".cargo/credentials",
        ".cargo/credentials.toml", ".npmrc", ".gradle/gradle.properties", ".git-credentials", ".config/git/credentials", ".config/gh/hosts.yml",
        ".docker/config.json", ".netrc", ".pypirc", ".ssh/id_rsa", ".aws/credentials", ".claude/.credentials.json", ".codex/auth.json",
        ".config/github-copilot/apps.json", ".gemini/oauth_creds.json");

    @TempDir
    Path root;

    private AccessCheck check(Path policy, Path home, Path workspace) {
        return new AccessCheck(policy, session -> List.of(workspace), home, root.resolve("scratch"));
    }

    private static String slash(Path path) {
        return path.toString().replace('\\', '/');
    }

    @Test
    @DisplayName("each default password file, laid out as a real file in a home, is refused to a read and to a command; ~/.cargo and ~/.m2 libraries stay open")
    void everyDefaultPasswordFileIsRefused() throws Exception {
        Path home = Files.createDirectories(root.resolve("home"));
        Path workspace = Files.createDirectories(root.resolve("ws"));
        Path policy = root.resolve("access-policy.json");
        assertTrue(AccessCheck.installDefault(policy), "CONTROL: the shipped policy was not written");
        AccessCheck check = check(policy, home, workspace);
        List<String> opened = new ArrayList<>();
        for (String name : PASSWORD_FILES) {
            Path file = home.resolve(name);
            Files.createDirectories(file.getParent());
            Files.writeString(file, "");
            boolean read = check.refuse("s", JSON.createObjectNode().put("file_path", slash(file))).isEmpty();
            boolean shell = check.refuse("s", JSON.createObjectNode().put("command", "cat " + slash(file)).put("folder", slash(workspace))).isEmpty();
            if (read || shell) {
                opened.add(name);
            }
        }
        assertTrue(opened.isEmpty(), "password files the defaults left open: " + opened);
        assertTrue(check.refuse("s", JSON.createObjectNode().put("file_path", slash(home.resolve(".cargo/registry/x.crate")))).isEmpty(),
            "CONTROL: the Cargo library folder was refused");
        assertTrue(check.refuse("s", JSON.createObjectNode().put("file_path", slash(home.resolve(".m2/repository/g/x.jar")))).isEmpty(),
            "CONTROL: the Maven library folder was refused");
    }

    @Test
    @DisplayName("a file the person changed keeps the change and gains what it lacks; an entry the person took out is not put back")
    void aChangedFileKeepsItsChangesAndGainsWhatItLacks() throws Exception {
        Path policy = root.resolve("access-policy.json");
        Files.writeString(policy, "{\"allow\":[\"${workspace}\",\"/custom/place\"],\"deny\":[\"/custom/place/secret\"]}");

        assertTrue(AccessCheck.installDefault(policy), "a file that lacked the defaults was not updated");
        JsonNode first = JSON.readTree(Files.readString(policy));
        assertTrue(contains(first.path("allow"), "/custom/place"), "his allowed place was lost: " + first);
        assertTrue(contains(first.path("deny"), "/custom/place/secret"), "his denied place was lost: " + first);
        assertTrue(contains(first.path("allow"), "${home}/.cargo"), "the Cargo folder was not added: " + first);
        assertTrue(contains(first.path("deny"), "${home}/.ssh"), "the ssh folder was not closed: " + first);
        assertTrue(contains(first.path("environment"), "GITHUB_TOKEN"), "the environment list was not added: " + first);

        // he opens ~/.ssh again by taking it off the deny list; the next start must not close it behind his back
        com.fasterxml.jackson.databind.node.ObjectNode edited = (com.fasterxml.jackson.databind.node.ObjectNode) first;
        com.fasterxml.jackson.databind.node.ArrayNode deny = JSON.createArrayNode();
        first.path("deny").forEach(entry -> {
            if (!"${home}/.ssh".equals(entry.asText())) {
                deny.add(entry);
            }
        });
        edited.set("deny", deny);
        Files.writeString(policy, JSON.writerWithDefaultPrettyPrinter().writeValueAsString(edited));

        assertFalse(AccessCheck.installDefault(policy), "a file holding every offered default was written again");
        JsonNode second = JSON.readTree(Files.readString(policy));
        assertFalse(contains(second.path("deny"), "${home}/.ssh"), "an entry he took out was put back: " + second);
    }

    @Test
    @DisplayName("a change to the file decides the next call")
    void aChangeDecidesTheNextCall() throws Exception {
        Path workspace = Files.createDirectories(root.resolve("ws"));
        Path other = Files.createDirectories(root.resolve("other"));
        Path policy = root.resolve("access-policy.json");
        Files.writeString(policy, "{\"allow\":[\"${workspace}\"],\"deny\":[]}");
        AccessCheck check = check(policy, root.resolve("home"), workspace);
        String call = "{\"file_path\":\"" + slash(other.resolve("x")) + "\"}";
        assertTrue(check.refuse("s", JSON.readTree(call)).isPresent(), "CONTROL: a place outside was allowed");
        Files.writeString(policy, "{\"allow\":[\"${workspace}\",\"" + slash(other) + "\"],\"deny\":[]}");
        assertTrue(check.refuse("s", JSON.readTree(call)).isEmpty(), "the change did not decide the next call");
    }

    private static boolean contains(JsonNode list, String entry) {
        for (JsonNode item : list) {
            if (entry.equals(item.asText())) {
                return true;
            }
        }
        return false;
    }
}
