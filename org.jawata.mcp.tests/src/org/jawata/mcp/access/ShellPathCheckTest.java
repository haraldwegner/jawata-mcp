package org.jawata.mcp.access;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * A shell word that walks out with {@code ..}, or that builds a place from a variable, is put to the access policy (sprint 28h-bugfixes,
 * M1p). A relative word with no {@code ..} stays unchecked.
 */
class ShellPathCheckTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static final String ALLOW = "{\"allow\":[\"${workspace}\"],\"deny\":[]}";

    @Test
    @DisplayName("cd ../.. in the workspace is refused, naming the resolved place, the path check and the allowed places")
    void cdOutOfTheWorkspaceIsRefused() throws Exception {
        Bench bench = Bench.open(ALLOW);
        try {
            String text = refused(bench, "cd ../..", bench.workspace);
            Path resolved = PlaceNames.normalise(bench.workspace.resolve("../.."));
            assertTrue(text.contains(resolved.toString()), text);
            assertTrue(text.contains("path check"), text);
            assertTrue(text.contains("Allowed places"), text);
            assertFalse(text.contains("sandbox"), text);
            assertTrue(text.startsWith("Access policy: "), text);
        } finally {
            bench.remove();
        }
    }

    @Test
    @DisplayName("cat ../projB/notes.txt is refused")
    void catSiblingThroughDotDotIsRefused() throws Exception {
        Bench bench = Bench.open(ALLOW);
        try {
            refused(bench, "cat ../projB/notes.txt", bench.workspace);
        } finally {
            bench.remove();
        }
    }

    @Test
    @DisplayName("ls .. from a subfolder of the workspace is allowed, and ls src in the workspace is allowed")
    void aDotDotInsideTheWorkspaceAndARelativeWordStayAllowed() throws Exception {
        Bench bench = Bench.open(ALLOW);
        try {
            Path sub = Files.createDirectories(bench.workspace.resolve("sub"));
            allowed(bench, "ls ..", sub);
            allowed(bench, "ls src", bench.workspace);
        } finally {
            bench.remove();
        }
    }

    @Test
    @DisplayName("a place built from a variable (a variable then a slash, or the target of cd) is refused, and the refusal names the word")
    void aPlaceBuiltFromAVariableIsRefused() throws Exception {
        Bench bench = Bench.open(ALLOW);
        try {
            String built = refused(bench, "D=/some/place; cat $D/id_rsa", bench.workspace);
            assertTrue(built.contains("$D/id_rsa"), built);
            refused(bench, "cd ${TARGET}", bench.workspace);
            refused(bench, "cat --file=$X/y", bench.workspace);
            refused(bench, "K=$D/k cat x", bench.workspace);
        } finally {
            bench.remove();
        }
    }

    @Test
    @DisplayName("an assignment, the special parameters, a variable that is no place and $PWD stay allowed")
    void anAssignmentAndSpecialParametersStayAllowed() throws Exception {
        Bench bench = Bench.open(ALLOW);
        try {
            allowed(bench, "PATH=$PATH:/usr/bin ls", bench.workspace);
            allowed(bench, "echo $?", bench.workspace);
            allowed(bench, "echo $$", bench.workspace);
            allowed(bench, "echo done", bench.workspace);
            allowed(bench, "echo $FOO", bench.workspace);
            allowed(bench, "for f in *.java; do cat \"$f\"; done", bench.workspace);
            allowed(bench, "ls $PWD/src", bench.workspace);
        } finally {
            bench.remove();
        }
    }

    @Test
    @DisplayName("home places stay refused and plain commands in the workspace stay allowed")
    void homeAndPlainCommandsStayAsTheyAre() throws Exception {
        Bench bench = Bench.open(ALLOW);
        try {
            String ssh = refused(bench, "cd ~/.ssh", bench.workspace);
            assertTrue(ssh.contains(bench.home.resolve(".ssh").toString()), ssh);
            String aws = refused(bench, "cat ~/.aws/credentials", bench.workspace);
            assertTrue(aws.contains(bench.home.resolve(".aws").resolve("credentials").toString()), aws);
            String homeFile = refused(bench, "ls $HOME/x", bench.workspace);
            assertTrue(homeFile.contains(bench.home.resolve("x").toString()), homeFile);
            allowed(bench, "mvn -v", bench.workspace);
            allowed(bench, "echo hi", bench.workspace);
        } finally {
            bench.remove();
        }
    }

    @Test
    @DisplayName("a deny-list refusal says path check and ends with the allowed places")
    void aDenyListRefusalNamesThePathCheckAndTheAllowedPlaces() throws Exception {
        Bench bench = Bench.open("{\"allow\":[\"${workspace}\"],\"deny\":[\"${workspace}/secret\"]}");
        try {
            String secret = slash(bench.workspace.resolve("secret").resolve("x"));
            String text = refused(bench, "cat " + secret, bench.workspace);
            assertTrue(text.contains("path check"), text);
            assertFalse(text.contains("sandbox"), text);
            assertTrue(text.endsWith("Allowed places: " + PlaceNames.normalise(bench.workspace)), text);
        } finally {
            bench.remove();
        }
    }

    private static String refused(Bench bench, String command, Path folder) {
        Optional<String> refusal = bench.check.refuse("s", call(command, folder));
        assertTrue(refusal.isPresent(), command + " was allowed");
        return refusal.orElse("");
    }

    private static void allowed(Bench bench, String command, Path folder) {
        Optional<String> refusal = bench.check.refuse("s", call(command, folder));
        assertTrue(refusal.isEmpty(), command + " was refused: " + refusal.orElse(""));
    }

    private static JsonNode call(String command, Path folder) {
        return JSON.createObjectNode().put("command", command).put("folder", slash(folder));
    }

    private static String slash(Path path) {
        return path.toString().replace('\\', '/');
    }

    /** The workspace lies under a temp root; the scratch folder passed as temp is not an ancestor of it. */
    private static final class Bench {
        final Path root;
        final Path workspace;
        final Path home;
        final AccessCheck check;

        private Bench(Path root, Path workspace, Path home, AccessCheck check) {
            this.root = root;
            this.workspace = workspace;
            this.home = home;
            this.check = check;
        }

        static Bench open(String policy) throws IOException {
            Path root = Files.createTempDirectory("jawata-shell-path-").toRealPath();
            Path workspace = Files.createDirectories(root.resolve("proj").resolve("ws"));
            Path home = Files.createDirectories(root.resolve("home"));
            Path scratch = Files.createDirectories(root.resolve("scratch"));
            if (workspace.startsWith(scratch)) {
                throw new IllegalStateException("temp is an ancestor of the workspace");
            }
            Path policyFile = root.resolve("access-policy.json");
            Files.writeString(policyFile, policy);
            AccessCheck check = new AccessCheck(policyFile, session -> List.of(workspace), home, scratch);
            return new Bench(root, workspace, home, check);
        }

        void remove() throws IOException {
            try (var walk = Files.walk(root)) {
                walk.sorted(Comparator.reverseOrder()).forEach(path -> path.toFile().delete());
            }
        }
    }
}
