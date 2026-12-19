package org.jawata.mcp.tools;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

import org.jawata.mcp.models.SiblingPassOn;
import org.jawata.mcp.models.SiblingPeek;
import org.jawata.mcp.models.SiblingRegistry;
import org.jawata.mcp.models.ToolResponse;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.TextNode;
import com.sun.net.httpserver.HttpServer;

/**
 * Row 28hb-255 (28h-bugfixes Stage 2e, W3), his words: "why can't you see java-design-patterns? it is in the VSCode workspace and in the
 * engine". The calls here go through {@link ToolRegistry#callTool}, the one place every call's answer passes, in an engine whose own tools
 * answer that the named file lies outside every project it loaded. Its siblings are stand-in engines over HTTP that speak the envelope
 * {@code McpProtocolHandler} builds: {@code orb-strategy}, which holds another folder, and {@code patterns}, which holds the folder the
 * calls name. Each stand-in keeps what it was asked and whether the ask said it came from a sibling.
 */
class ACallOnAnotherWorkspacesFileIsPassedOnTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    /**
     * The top of this machine's file system, written with forward slashes: {@code /} on Linux and macOS, {@code C:/} or another drive on
     * Windows. The paths of this test start with it, so that each is a full path on the system the test runs on: the engine passes a call on
     * only for a full path, and {@code /work/...} is none on Windows, where all three cases asked no sibling (CI run 49524629162).
     */
    private static final String TOP = java.nio.file.Path.of("").toAbsolutePath().getRoot().toString().replace('\\', '/');

    /** A file of the project the sibling {@code patterns} holds. */
    private static final String THEIR_FILE = TOP + "work/java-design-patterns/singleton/src/main/java/com/iluwatar/singleton/IvoryTower.java";

    private final List<HttpServer> servers = new ArrayList<>();
    /** What each stand-in was asked, in order: "workspace tool peek-header". */
    private final List<String> asked = new CopyOnWriteArrayList<>();
    private ToolRegistry registry;
    /** An existing file that lies under no root of the one Java project this engine holds: the seam judges only a place that exists. */
    private java.nio.file.Path scratchUnderNoProjectRoot;

    @BeforeEach
    void thisEngineAndItsTwoSiblings() throws IOException {
        scratchUnderNoProjectRoot = java.nio.file.Files.createTempFile("passed-on-", ".java");
        registry = new ToolRegistry();
        for (boolean changes : new boolean[] {false, true}) {
            registry.register(new Tool() {
                @Override
                public String getName() {
                    return changes ? "rename_symbol" : "inspect";
                }

                @Override
                public String getDescription() {
                    return "answers as this engine does for a file outside every project it loaded";
                }

                @Override
                public Map<String, Object> getInputSchema() {
                    return Map.of("type", "object", "properties", Map.of());
                }

                @Override
                public boolean changesCode() {
                    return changes;
                }

                @Override
                public ToolResponse execute(JsonNode arguments) {
                    org.jawata.mcp.engine.EngineWhiteboard board = new org.jawata.mcp.engine.EngineWhiteboard();
                    board.bindProvider(new org.jawata.mcp.engine.BoundLanguagesTest.StandProvider("java",
                        org.jawata.mcp.engine.BoundLanguagesTest.workspace(org.jawata.mcp.engine.BoundLanguagesTest.project("app",
                            java.nio.file.Path.of(TOP + "work/this-engines-project"))),
                        java.util.Set.of()));
                    return org.jawata.mcp.engine.BoundLanguages.over(board, null)
                        .verdictFor(java.util.Set.of("java"), List.of(scratchUnderNoProjectRoot), org.jawata.mcp.engine.ProjectLoadingState.LOADED)
                        .refusal(null, java.util.Map.of()).orElseThrow();
                }
            });
        }
        List<SiblingRegistry.Sibling> siblings = new ArrayList<>();
        for (String[] sibling : new String[][] {{"orb-strategy", TOP + "work/ORB"}, {"patterns", TOP + "work/java-design-patterns"}}) {
            HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/mcp", exchange -> {
                String tool = JSON.readTree(exchange.getRequestBody()).path("params").path("name").asText();
                asked.add(sibling[0] + " " + tool + " " + exchange.getRequestHeaders().getFirst(SiblingPeek.PEEK_HEADER));
                String answer = "project".equals(tool)
                    ? "{\"success\":true,\"data\":{\"projects\":[{\"projectKey\":\"" + sibling[0] + "\",\"projectPath\":\"" + sibling[1] + "\"}]}}"
                    : "{\"success\":true,\"data\":{\"symbols\":[\"IvoryTower\"],\"answeredIn\":\"" + sibling[0] + "\"}}";
                byte[] out = ("{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":{\"content\":[{\"type\":\"text\",\"text\":" + TextNode.valueOf(answer) + "}]}}")
                    .getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, out.length);
                exchange.getResponseBody().write(out);
                exchange.close();
            });
            server.start();
            servers.add(server);
            siblings.add(new SiblingRegistry.Sibling(sibling[0], server.getAddress().getPort(), "tok"));
        }
        SiblingPassOn.install(() -> siblings, HttpClient.newBuilder().connectTimeout(Duration.ofMillis(500)).build());
    }

    @AfterEach
    void stopTheSiblings() throws IOException {
        java.nio.file.Files.deleteIfExists(scratchUnderNoProjectRoot);
        SiblingPassOn.install(null, null);
        SiblingPeek.servingAPeek(false);
        servers.forEach(server -> server.stop(0));
    }

    @Test
    @DisplayName("28hb-255: a call that changes no code and names a file a sibling workspace holds is answered by that sibling's engine, and "
        + "the answer says which workspace answered")
    void aReadOfAnotherWorkspacesFileIsAnsweredByTheEngineThatHoldsIt() throws Exception {
        JsonNode answer = JSON.valueToTree(registry.callTool("inspect",
            JSON.createObjectNode().put("kind", "document_symbols").put("filePath", THEIR_FILE)));

        assertAll(
            () -> assertTrue(answer.path("success").asBoolean(false), "THE CLAIM: the call was not answered by the engine that holds the file: " + answer),
            () -> assertEquals("patterns", answer.path("data").path("answeredIn").asText(), "another engine than the holder answered: " + answer),
            () -> assertTrue(answer.toString().contains("'patterns' workspace"), "the answer does not say which workspace answered: " + answer),
            () -> assertEquals(List.of("orb-strategy project 1", "patterns project 1", "patterns inspect 1"), asked,
                "each sibling is asked for its projects until one holds the file, and only that one is given the call; every ask says it comes "
                    + "from a sibling, so it is not passed on again"));
    }

    @Test
    @DisplayName("28hb-255: a call that changes code is not passed on; it keeps this engine's answer and is told which workspace holds the file")
    void aCallThatChangesCodeIsNotPassedOn() throws Exception {
        JsonNode answer = JSON.valueToTree(registry.callTool("rename_symbol", JSON.createObjectNode().put("filePath", THEIR_FILE).put("newName", "x")));

        assertAll(
            () -> assertFalse(answer.path("success").asBoolean(true), "a call that changes code was answered by another workspace's engine: " + answer),
            () -> assertEquals("NOT_APPLICABLE", answer.path("error").path("code").asText(), "this engine's own answer was replaced: " + answer),
            () -> assertTrue(answer.toString().contains("'patterns' workspace holds this file"), "the answer does not say which workspace holds the file: " + answer),
            () -> assertFalse(asked.contains("patterns rename_symbol 1"), "the call that changes code was sent to the sibling: " + asked));
    }

    @Test
    @DisplayName("28hb-255: a call that itself arrived from a sibling is not passed on again, and a file no sibling holds keeps this engine's answer")
    void nothingIsPassedOnInACircleOrToNobody() throws Exception {
        SiblingPeek.servingAPeek(true);
        JsonNode fromASibling = JSON.valueToTree(registry.callTool("inspect", JSON.createObjectNode().put("filePath", THEIR_FILE)));
        List<String> askedWhileServingASibling = List.copyOf(asked);
        SiblingPeek.servingAPeek(false);

        JsonNode heldByNobody = JSON.valueToTree(registry.callTool("inspect", JSON.createObjectNode().put("filePath", TOP + "work/elsewhere/A.java")));

        assertAll(
            () -> assertEquals("NOT_APPLICABLE", fromASibling.path("error").path("code").asText(), "a call from a sibling was passed on: " + fromASibling),
            () -> assertEquals(List.of(), askedWhileServingASibling, "a sibling was asked while this engine served a sibling's call"),
            () -> assertEquals("NOT_APPLICABLE", heldByNobody.path("error").path("code").asText(), "a file no sibling holds was answered by one: " + heldByNobody),
            () -> assertEquals(List.of("orb-strategy project 1", "patterns project 1"), asked, "for a file nobody holds each sibling is asked once for its projects"));
    }

    /** The empty bound languages, built the way production builds them: over a board that binds no provider. */
    private static org.jawata.mcp.engine.BoundLanguages boundWithNone() {
        return org.jawata.mcp.engine.BoundLanguages.over(new org.jawata.mcp.engine.EngineWhiteboard(), null);
    }

    @Test
    @DisplayName("28hb-255: a window without Java passes a sibling's file on: its own answer names no place, the call names one a sibling holds, and the sibling's answer is given back; a call naming no place keeps this engine's answer and asks no sibling")
    void aWindowWithoutJavaPassesASiblingsFileOn() throws Exception {
        ToolResponse here = boundWithNone()
                .verdictFor(java.util.Set.of("java"), List.of(), org.jawata.mcp.engine.ProjectLoadingState.LOADED)
                .refusal("inspect", java.util.Map.of()).orElseThrow();
        assertAll(
            () -> assertEquals("NOT_APPLICABLE", here.getError().getCode(), "the window's own answer"),
            () -> assertEquals("NO_PROJECT_OF_LANGUAGE", ((java.util.Map<?, ?>) here.getData()).get("reason"), "the window has no Java project"));

        int askedBefore = asked.size();
        JsonNode passedOn = JSON.valueToTree(org.jawata.mcp.models.SiblingPassOn.instead("inspect",
                JSON.createObjectNode().put("filePath", THEIR_FILE), here, false));
        assertAll(
            () -> assertTrue(passedOn.toString().contains("'patterns' workspace"), "the sibling's answer was not given back: " + passedOn),
            () -> assertTrue(asked.size() > askedBefore, "no sibling was asked for a file it holds"));

        int askedAfterPassOn = asked.size();
        ToolResponse noPlace = org.jawata.mcp.models.SiblingPassOn.instead("inspect", JSON.createObjectNode(), here, false);
        assertAll(
            () -> assertEquals("NOT_APPLICABLE", noPlace.getError().getCode(), "a call naming no place lost this engine's answer"),
            () -> assertEquals(askedAfterPassOn, asked.size(), "a call naming no place asked a sibling"));
    }
}
