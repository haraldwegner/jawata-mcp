package org.jawata.mcp.tools;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import org.jawata.mcp.access.AccessCheck;
import org.jawata.mcp.models.CallerIdentity;
import org.jawata.mcp.models.ToolResponse;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Sprint 28h, S13 (D20, E11): the access policy where every client's call passes. The claim is not only that a call is refused but that it
 * is refused BEFORE the tool runs, so each case counts how often the tool's body executed, and the same call is made by clients that
 * differ only in who they are (ACL8).
 */
class ToolRegistryAccessTest {

    private static final ObjectMapper OM = new ObjectMapper();

    private final AtomicInteger executed = new AtomicInteger();
    private Path root;
    private Path project;
    private Path policy;

    @BeforeEach
    void layOutAMachine() throws IOException {
        root = Files.createTempDirectory("jawata-registry-access-").toRealPath();
        project = Files.createDirectories(root.resolve("home").resolve("project"));
        policy = root.resolve("access-policy.json");
        Files.writeString(policy, "{\"allow\":[\"${workspace}\"],\"deny\":[]}");
    }

    @AfterEach
    void removeTheMachine() throws IOException {
        try (var walk = Files.walk(root)) {
            walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
        }
    }

    private ToolRegistry registry(Path policyFile) {
        ToolRegistry registry = new ToolRegistry();
        registry.register(new Tool() {
            @Override public String getName() {
                return "read_something";
            }
            @Override public String getDescription() {
                return "a counting stand-in for a tool that is handed a file";
            }
            @Override public Map<String, Object> getInputSchema() {
                return Map.of();
            }
            @Override public ToolResponse execute(JsonNode arguments) {
                executed.incrementAndGet();
                return ToolResponse.success(Map.of("read", true));
            }
        });
        if (policyFile != null) {
            registry.setAccessCheck(new AccessCheck(policyFile, session -> List.of(project), root.resolve("home"), root.resolve("scratch")));
        }
        return registry;
    }

    private JsonNode file(Path place) throws IOException {
        return OM.readTree("{\"file_path\":" + OM.writeValueAsString(place.toString()) + "}");
    }

    @Test
    @DisplayName("a call naming a place the policy does not allow is refused with a code a caller can branch on, and the tool never runs")
    void aForbiddenPlaceIsRefusedBeforeTheToolRuns() throws Exception {
        ToolRegistry registry = registry(policy);

        ToolResponse response = registry.callTool("read_something", file(root.resolve("home").resolve("Documents").resolve("notes.txt")),
            CallerIdentity.supplied("claude-session"));

        assertAll(
            () -> assertFalse(response.isSuccess()),
            () -> assertEquals("ACCESS_DENIED", response.getError().getCode()),
            () -> assertTrue(response.getError().getMessage().startsWith("Access policy: "), response.getError().getMessage()),
            () -> assertEquals(0, executed.get(), "THE ORDERING CLAUSE: the tool's body never ran"));
    }

    @Test
    @DisplayName("THE CONTROL: a call naming a place the policy allows runs the tool once")
    void anAllowedPlaceRuns() throws Exception {
        ToolResponse response = registry(policy).callTool("read_something", file(project.resolve("A.java")),
            CallerIdentity.supplied("claude-session"));

        assertAll(() -> assertTrue(response.isSuccess()), () -> assertEquals(1, executed.get()));
    }

    @Test
    @DisplayName("ACL8: the same place is refused to a Cursor session, a Claude Code session and an ACP session alike")
    void everyClientIsHeldToIt() throws Exception {
        ToolRegistry registry = registry(policy);
        JsonNode forbidden = file(root.resolve("home").resolve("Documents").resolve("notes.txt"));

        List<String> codes = new java.util.ArrayList<>();
        for (String client : List.of("cursor-session", "claude-code-session", "acp-session")) {
            codes.add(registry.callTool("read_something", forbidden, CallerIdentity.supplied(client)).getError().getCode());
        }

        assertEquals(List.of("ACCESS_DENIED", "ACCESS_DENIED", "ACCESS_DENIED"), codes);
        assertEquals(0, executed.get());
    }

    @Test
    @DisplayName("ACL5: a policy file that is not there refuses a call naming a place and says so, and a call naming none still runs")
    void aMissingPolicyRefusesWhatNamesAPlace() throws Exception {
        ToolRegistry registry = registry(root.resolve("nowhere.json"));

        ToolResponse naming = registry.callTool("read_something", file(project.resolve("A.java")), CallerIdentity.supplied("s"));
        ToolResponse namingNothing = registry.callTool("read_something", OM.readTree("{\"kind\":\"references\"}"), CallerIdentity.supplied("s"));

        assertAll(
            () -> assertFalse(naming.isSuccess()),
            () -> assertTrue(naming.getError().getMessage().contains("there is no access policy at"), naming.getError().getMessage()),
            () -> assertTrue(namingNothing.isSuccess(), "CONTROL: a call that names no place was refused too"),
            () -> assertEquals(1, executed.get()));
    }

    @Test
    @DisplayName("Stage 27 (p): through the registry's own session folders, every session reaches the whole workspace and is refused a place outside it before the tool runs")
    void everySessionSeesTheWorkspaceAndIsRefusedWhatLiesOutsideIt() throws Exception {
        Path sibling = Files.createDirectories(root.resolve("home").resolve("sibling"));
        Path outside = Files.createDirectories(root.resolve("home").resolve("outside"));
        ToolRegistry registry = registry(null);
        registry.setAccessCheck(new AccessCheck(policy,
            session -> registry.sessionFolders().workspaceOf(session, List.of(project, sibling), List.of(), List.of()), root.resolve("home"), root.resolve("scratch")));

        ToolResponse persons = registry.callTool("read_something", file(sibling.resolve("S.java")), CallerIdentity.supplied("a-persons-client"));
        ToolResponse reachesSibling = registry.callTool("read_something", file(sibling.resolve("S.java")), CallerIdentity.supplied("hire-1"));
        ToolResponse refused = registry.callTool("read_something", file(outside.resolve("O.java")), CallerIdentity.supplied("hire-1"));
        ToolResponse own = registry.callTool("read_something", file(project.resolve("A.java")), CallerIdentity.supplied("hire-1"));

        assertAll(
            () -> assertTrue(persons.isSuccess(), "CONTROL: a person's client was refused the sibling"),
            () -> assertTrue(reachesSibling.isSuccess(), "THE CLAIM: a hire was refused the workspace's other project"),
            () -> assertFalse(refused.isSuccess()),
            () -> assertEquals("ACCESS_DENIED", refused.getError().getCode()),
            () -> assertTrue(own.isSuccess(), "CONTROL: a hire was refused a loaded project"),
            () -> assertEquals(3, executed.get(), "the refused call must not have run the tool"));
    }

    @Test
    @DisplayName("mcp#99: a project the workspace is configured with can be named by load_project after its auto-load failed, and a path outside it is still refused")
    void aConfiguredProjectWhoseLoadFailedCanBeLoaded() throws Exception {
        Path outside = Files.createDirectories(root.resolve("home").resolve("outside"));
        ToolRegistry registry = registry(null);
        registry.register(new Tool() {
            @Override public String getName() {
                return "load_project";
            }
            @Override public String getDescription() {
                return "a counting stand-in for load_project";
            }
            @Override public Map<String, Object> getInputSchema() {
                return Map.of();
            }
            @Override public ToolResponse execute(JsonNode arguments) {
                executed.incrementAndGet();
                return ToolResponse.success(Map.of("loaded", true));
            }
        });
        registry.setAccessCheck(new AccessCheck(policy,
            session -> registry.sessionFolders().workspaceOf(session, List.of(), List.of(project), List.of()), root.resolve("home"), root.resolve("scratch")));

        ToolResponse configured = registry.callTool("load_project", OM.createObjectNode().put("path", project.toString()), CallerIdentity.supplied("s"));
        ToolResponse refused = registry.callTool("load_project", OM.createObjectNode().put("path", outside.toString()), CallerIdentity.supplied("s"));

        assertAll(
            () -> assertTrue(configured.isSuccess(), "THE CLAIM: load_project of a configured project was refused: " + configured.getError()),
            () -> assertFalse(refused.isSuccess(), "CONTROL: a path outside the workspace was let through"),
            () -> assertEquals("ACCESS_DENIED", refused.getError() == null ? null : refused.getError().getCode()),
            () -> assertEquals(1, executed.get(), "the refused call must not have run the tool"));
    }

    @Test
    @DisplayName("28h z70: a files search of a folder the policy does not allow is refused, as a read of a file in it is")
    void aSearchOfAFolderOutsideIsRefused() throws Exception {
        Path outside = Files.createDirectories(root.resolve("home").resolve("outside"));
        Files.writeString(outside.resolve("notes.txt"), "the secret line\n");
        ToolRegistry registry = registry(policy);
        registry.register(new FilesTool());

        ToolResponse read = registry.callTool("files", OM.createObjectNode().put("action", "read").put("path", outside.resolve("notes.txt").toString()),
            CallerIdentity.supplied("s"));
        ToolResponse search = registry.callTool("files", OM.createObjectNode().put("action", "search").put("folder", outside.toString()).put("pattern", "secret"),
            CallerIdentity.supplied("s"));

        assertAll(
            () -> assertEquals("ACCESS_DENIED", read.getError().getCode(), "CONTROL: the read was not refused"),
            () -> assertFalse(search.isSuccess(), "the search answered: " + search.getData()),
            () -> assertEquals("ACCESS_DENIED", search.getError() == null ? null : search.getError().getCode()));
    }

    @Test
    @DisplayName("28h z70: a search of an allowed folder returns no line of a denied file inside it, and says how many files it left out")
    void aSearchLeavesADeniedFileOutAndSaysSo() throws Exception {
        Path denied = Files.writeString(project.resolve("settings.json"), "the secret line\n");
        Files.writeString(project.resolve("notes.txt"), "the secret is elsewhere\n");
        Files.writeString(policy, "{\"allow\":[\"${workspace}\"],\"deny\":[" + OM.writeValueAsString(denied.toString()) + "]}");
        ToolRegistry registry = registry(policy);
        registry.register(new FilesTool());

        ToolResponse search = registry.callTool("files", OM.createObjectNode().put("action", "search").put("folder", project.toString()).put("pattern", "secret"),
            CallerIdentity.supplied("s"));

        assertTrue(search.isSuccess(), () -> String.valueOf(search.getError()));
        JsonNode data = OM.valueToTree(search.getData());
        assertAll(
            () -> assertEquals(1, data.path("matches").size(), data.toString()),
            () -> assertTrue(data.path("matches").path(0).path("path").asText().endsWith("notes.txt"), data.toString()),
            () -> assertEquals(1, data.path("leftOut").asInt(), "the answer does not say a file was left out: " + data));
    }

    @Test
    @DisplayName("28h z70: a hire's seat file may be read from the engine's seats folder though the policy does not list it; one elsewhere, and a denied one, may not")
    void aSeatFileInTheSeatsFolderMayBeNamed() throws Exception {
        Path seats = Files.createDirectories(root.resolve("home").resolve("studio").resolve("seats"));
        Path denied = seats.resolve("denied.md");
        Files.writeString(policy, "{\"allow\":[\"${workspace}\"],\"deny\":[" + OM.writeValueAsString(denied.toString()) + "]}");
        ToolRegistry registry = registry(null);
        registry.setAccessCheck(new AccessCheck(policy, session -> List.of(project), root.resolve("home"), root.resolve("scratch"),
            () -> java.util.Optional.of(seats)));

        ToolResponse own = registry.callTool("read_something", OM.createObjectNode().put("seatFile", seats.resolve("pm.md").toString()),
            CallerIdentity.supplied("s"));
        ToolResponse elsewhere = registry.callTool("read_something", OM.createObjectNode().put("seatFile", root.resolve("home").resolve("pm.md").toString()),
            CallerIdentity.supplied("s"));
        ToolResponse listed = registry.callTool("read_something", OM.createObjectNode().put("seatFile", denied.toString()),
            CallerIdentity.supplied("s"));
        ToolResponse otherArgument = registry.callTool("read_something", file(seats.resolve("pm.md")), CallerIdentity.supplied("s"));

        assertAll(
            () -> assertTrue(own.isSuccess(), () -> "the seat file in the seats folder was refused: " + own.getError()),
            () -> assertFalse(elsewhere.isSuccess(), "a seat file outside every allowed place was named"),
            () -> assertFalse(listed.isSuccess(), "a seat file on the deny list was named"),
            () -> assertFalse(otherArgument.isSuccess(), "the seats folder was opened to every argument, not to seat files only"));
    }

    @Test
    @DisplayName("a registry with no access check installed (a host with no data folder) runs the call, so the check is the only thing that refuses")
    void withoutTheCheckNothingIsRefused() throws Exception {
        ToolResponse response = registry(null).callTool("read_something", file(root.resolve("home").resolve("Documents").resolve("notes.txt")),
            CallerIdentity.supplied("s"));

        assertTrue(response.isSuccess());
        assertEquals(1, executed.get());
    }

    /** A counting stand-in for a tool whose answer concerns Java (it is marked, as search_symbols is). */
    private ToolRegistry registryWithAJavaTool() {
        ToolRegistry registry = registry(null);
        registry.register(new Tool() {
            @Override public String getName() {
                return "search_symbols";
            }
            @Override public String getDescription() {
                return "a counting stand-in for a tool marked as one that answers about Java";
            }
            @Override public Map<String, Object> getInputSchema() {
                return Map.of();
            }
            @Override public boolean answersAboutJava() {
                return true;
            }
            @Override public ToolResponse execute(JsonNode arguments) {
                executed.incrementAndGet();
                return ToolResponse.success(Map.of("projects", "the host's"));
            }
        });
        return registry;
    }

    private static final JsonNode NO_ARGUMENTS = OM.createObjectNode();

    @Test
    @DisplayName("E4: a Java tool called by a chat whose window's Java is held by another workspace answers the held-elsewhere sentence and never runs")
    void aJavaToolOfAChatWhoseJavaIsElsewhereAnswersWhereItIs() throws Exception {
        ToolRegistry registry = registryWithAJavaTool();
        registry.sessionFolders().declare("chat-1", List.of(project), false, java.util.Optional.of("other-ws"), "", "");

        ToolResponse response = registry.callTool("search_symbols", NO_ARGUMENTS, CallerIdentity.supplied("chat-1"));

        assertAll(
            () -> assertFalse(response.isSuccess(), "the host's projects were answered to a window whose Java is elsewhere"),
            () -> assertEquals("This window's Java is held by workspace other-ws.", response.isSuccess() ? "" : response.getError().getMessage()),
            () -> assertEquals(0, executed.get(), "the tool's body must not run"));
    }

    @Test
    @DisplayName("E4: the same, where the window has no Java (no workspace named, or the one for windows without Java), answers the no-Java sentence")
    void aJavaToolOfAChatWithNoJavaAnswersThatThereIsNone() throws Exception {
        ToolRegistry registry = registryWithAJavaTool();
        registry.sessionFolders().declare("chat-none", List.of(project), false, java.util.Optional.empty(), "", "");
        registry.sessionFolders().declare("chat-plain", List.of(project), false, java.util.Optional.of("windows-without-java"), "", "");

        ToolResponse none = registry.callTool("search_symbols", NO_ARGUMENTS, CallerIdentity.supplied("chat-none"));
        ToolResponse plain = registry.callTool("search_symbols", NO_ARGUMENTS, CallerIdentity.supplied("chat-plain"));

        assertAll(
            () -> assertFalse(none.isSuccess()),
            () -> assertEquals("This window has no Java project.", none.isSuccess() ? "" : none.getError().getMessage()),
            () -> assertFalse(plain.isSuccess()),
            () -> assertEquals("This window has no Java project.", plain.isSuccess() ? "" : plain.getError().getMessage()),
            () -> assertEquals(0, executed.get()));
    }

    @Test
    @DisplayName("E4 parity: a Java tool called by a chat this engine holds, and by a caller that is no declared chat, answers as before")
    void aJavaToolOfAHeldChatAndOfNoChatAnswersAsBefore() throws Exception {
        ToolRegistry registry = registryWithAJavaTool();
        registry.sessionFolders().declare("chat-held", List.of(project), true, java.util.Optional.empty(), "", "");

        ToolResponse held = registry.callTool("search_symbols", NO_ARGUMENTS, CallerIdentity.supplied("chat-held"));
        ToolResponse noChat = registry.callTool("search_symbols", NO_ARGUMENTS, CallerIdentity.supplied("a-persons-client"));

        assertAll(
            () -> assertTrue(held.isSuccess()),
            () -> assertTrue(noChat.isSuccess()),
            () -> assertEquals(2, executed.get()));
    }

    @Test
    @DisplayName("E4: a tool that is not Java (files, health_check) called by a chat whose Java is elsewhere answers as before")
    void aToolThatIsNotJavaIsNeverRefusedForWhereTheJavaIs() throws Exception {
        ToolRegistry registry = registryWithAJavaTool();
        registry.sessionFolders().declare("chat-1", List.of(project), false, java.util.Optional.of("other-ws"), "", "");

        ToolResponse response = registry.callTool("read_something", NO_ARGUMENTS, CallerIdentity.supplied("chat-1"));

        assertAll(() -> assertTrue(response.isSuccess()), () -> assertEquals(1, executed.get()));
    }
}
