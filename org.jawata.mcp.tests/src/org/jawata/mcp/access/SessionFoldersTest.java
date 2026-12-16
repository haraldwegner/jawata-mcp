package org.jawata.mcp.access;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Sprint 28h Stage 27 (p), his rulings 2026-11-18 ({@code "this is always the union of the VSCode workspace and the jawata workspace"}) and
 * 2026-11-20 ({@code "the workspace of VSCode has to be included. Otherwise the jawata agents have no access"}). Every session, a hire's or a
 * person's, reaches the whole union, and a folder outside both is still refused. The workspace is two Java projects the engine loaded and one
 * folder only the editor holds (a TypeScript or documents folder), so a rule that forgets the editor's folders fails the cases about
 * {@code docs}. Each case has the control that must not trigger it.
 */
class SessionFoldersTest {

    private static final ObjectMapper OM = new ObjectMapper();

    private Path root;
    private Path alpha;
    private Path beta;
    private Path docs;
    private Path policy;
    private final SessionFolders folders = new SessionFolders();

    @BeforeEach
    void layOutTheWorkspace() throws IOException {
        root = Files.createTempDirectory("jawata-session-folders-").toRealPath();
        alpha = Files.createDirectories(root.resolve("manifest").resolve("alpha"));
        beta = Files.createDirectories(root.resolve("manifest").resolve("beta"));
        docs = Files.createDirectories(root.resolve("manifest").resolve("docs"));
        policy = root.resolve("access-policy.json");
        Files.writeString(policy, "{\"allow\":[\"${workspace}\"],\"deny\":[]}");
    }

    @AfterEach
    void removeThem() throws IOException {
        try (var walk = Files.walk(root)) {
            walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
        }
    }

    private String refusalFor(String session, Path place) throws IOException {
        AccessCheck check = new AccessCheck(policy, s -> folders.workspaceOf(s, List.of(alpha, beta), List.of(), List.of(docs)), root.resolve("home"),
            root.resolve("scratch"));
        return check.refuse(session, OM.readTree("{\"file_path\":" + OM.writeValueAsString(place.toString()) + "}")).orElse("");
    }

    @Test
    @DisplayName("(p): every session reaches both loaded projects and the editor's own folder, whoever it is")
    void everySessionReachesTheWholeWorkspace() throws IOException {
        assertAll(
            () -> assertEquals("", refusalFor("hire-1", beta.resolve("B.java")), "THE CLAIM: a hire was refused a loaded project"),
            () -> assertEquals("", refusalFor("hire-1", docs.resolve("plan.md")), "THE CLAIM: a hire was refused the editor's own folder"),
            () -> assertEquals("", refusalFor("a-persons-client", alpha.resolve("A.java")), "a person's client was refused a loaded project"),
            () -> assertEquals("", refusalFor("a-persons-client", docs.resolve("plan.md")), "a person's client was refused the editor's folder"));
    }

    @Test
    @DisplayName("(p), the control: a folder outside both the loaded projects and the editor's folders is refused")
    void aFolderOutsideBothIsRefused() throws IOException {
        Path elsewhere = Files.createDirectories(root.resolve("elsewhere"));
        assertFalse(refusalFor("hire-1", elsewhere.resolve("E.java")).isEmpty(), "a folder outside the workspace was let through");
    }

    private Path declareTheChatWithAWindowOfItsOwn(boolean servedHere) throws IOException {
        Path window = Files.createDirectories(root.resolve("window"));
        // the registry's rootOf answers the chat at the top of the chain in one step, whichever hire in the chain asks
        folders.useLineage(caller -> caller.startsWith("hire-") ? "chat-1" : caller);
        folders.declare("chat-1", List.of(window), servedHere, Optional.empty(), "", "");
        return window;
    }

    @Test
    @DisplayName("28hb-292 (E1): a hire of a hire of a declared chat is allowed its window's folders and nothing of an engine that does not hold that window")
    void aHireOfAHireOfADeclaredChatGetsTheWindowsFoldersAndNotTheEnginesProjects() throws IOException {
        Path window = declareTheChatWithAWindowOfItsOwn(false);
        assertAll(
            () -> assertEquals(List.of(PlaceNames.normalise(window)), folders.workspaceOf("hire-2", List.of(alpha, beta), List.of(), List.of(docs)),
                "THE CLAIM: the session's workspace is its window's folders, and the union of the engine is not"),
            () -> assertEquals("", refusalFor("hire-2", window.resolve("note.md")), "the lowest hire was refused its chat's window"),
            () -> assertFalse(refusalFor("hire-2", alpha.resolve("A.java")).isEmpty(), "CONTROL: the engine's project was let through"),
            () -> assertFalse(refusalFor("hire-2", docs.resolve("plan.md")).isEmpty(), "CONTROL: another window's folder was let through"));
    }

    @Test
    @DisplayName("28hb-292 (E1): where the engine holds the chat's window, what the engine publishes is added, and still no other window's folder")
    void aDeclaredChatOfAWindowTheEngineHoldsGetsTheUnionOfItsWindowAndWhatTheEnginePublishes() throws IOException {
        Path window = declareTheChatWithAWindowOfItsOwn(true);
        assertEquals(List.of(PlaceNames.normalise(window), PlaceNames.normalise(alpha), PlaceNames.normalise(beta)),
            folders.workspaceOf("hire-2", List.of(alpha, beta), List.of(), List.of(docs)));
    }

    @Test
    @DisplayName("28hb-292 (E1), the control: a caller that is no declared chat's keeps the union, and a chat that is forgotten gives it back")
    void aCallerThatIsNoDeclaredChatsKeepsTheUnion() throws IOException {
        declareTheChatWithAWindowOfItsOwn(false);
        List<Path> union = List.of(PlaceNames.normalise(alpha), PlaceNames.normalise(beta), PlaceNames.normalise(docs));
        assertEquals(union, folders.workspaceOf("a-persons-client", List.of(alpha, beta), List.of(), List.of(docs)));
        folders.forget("chat-1");
        assertEquals(union, folders.workspaceOf("hire-2", List.of(alpha, beta), List.of(), List.of(docs)), "a forgotten chat still had a workspace of its own");
    }

    @Test
    @DisplayName("28hb-292 (E3a): isDeclared is true for the chat id that declared, false for another id, and false again after forget")
    void isDeclaredIsTrueOnlyForADeclaredChat() throws IOException {
        Path window = Files.createDirectories(root.resolve("window"));
        folders.declare("chat-1", List.of(window), false, Optional.empty(), "", "");
        boolean declared = folders.isDeclared("chat-1");
        boolean another = folders.isDeclared("chat-2");
        boolean nothing = folders.isDeclared(null);
        folders.forget("chat-1");
        boolean afterForget = folders.isDeclared("chat-1");
        assertAll(
            () -> assertEquals(true, declared, "THE CLAIM: the declared chat is not called declared"),
            () -> assertEquals(false, another, "CONTROL: an id nobody declared is called declared"),
            () -> assertEquals(false, nothing, "CONTROL: null is called declared"),
            () -> assertEquals(false, afterForget, "a forgotten chat is still called declared"));
    }

    @Test
    @DisplayName("(p): a folder the projects and the editor both hold is listed once, projects first")
    void eachFolderIsListedOnce() {
        assertEquals(List.of(PlaceNames.normalise(alpha), PlaceNames.normalise(beta), PlaceNames.normalise(docs)),
            folders.workspaceOf("nobody", List.of(alpha, beta), List.of(), List.of(docs, alpha)));
    }

    @Test
    @DisplayName("E4: javaRefusal is empty for a session that is no declared chat's, and for a chat this engine holds")
    void noJavaRefusalForAnUndeclaredSessionAndForAHeldChat() throws IOException {
        Path window = Files.createDirectories(root.resolve("window"));
        folders.declare("chat-held", List.of(window), true, java.util.Optional.of("this-ws"), "", "");
        assertAll(
            () -> assertEquals(java.util.Optional.empty(), folders.javaRefusal("a-persons-client"), "an undeclared session was refused Java"),
            () -> assertEquals(java.util.Optional.empty(), folders.javaRefusal("chat-held"), "a chat this engine holds was refused Java"));
    }

    @Test
    @DisplayName("E4: javaRefusal says which workspace holds the Java, or that the window has none")
    void javaRefusalSaysWhereTheJavaIsOrThatThereIsNone() throws IOException {
        Path window = Files.createDirectories(root.resolve("window"));
        folders.declare("chat-else", List.of(window), false, java.util.Optional.of("other-ws"), "", "");
        folders.declare("chat-none", List.of(window), false, java.util.Optional.empty(), "", "");
        folders.declare("chat-plain", List.of(window), false, java.util.Optional.of("windows-without-java"), "", "");
        folders.declare("chat-old", List.of(window), false, Optional.empty(), "", "");
        assertAll(
            () -> assertEquals(java.util.Optional.of("This window's Java is held by workspace other-ws."), folders.javaRefusal("chat-else")),
            () -> assertEquals(java.util.Optional.of("This window has no Java project."), folders.javaRefusal("chat-none")),
            () -> assertEquals(java.util.Optional.of("This window has no Java project."), folders.javaRefusal("chat-plain")),
            () -> assertEquals(java.util.Optional.of("This window has no Java project."), folders.javaRefusal("chat-old"),
                "the three-argument declare means no J is known"));
    }

    @Test
    @DisplayName("E6b: a chat declared with a window name and a cwd answers both through windowOf, and a chat declared without them answers empty strings")
    void aDeclaredChatAnswersItsWindowNameAndCwd() throws IOException {
        Path window = Files.createDirectories(root.resolve("window"));
        folders.declare("chat-1", List.of(window), false, java.util.Optional.of("other-ws"), "win-a", "/w");
        folders.declare("chat-old", List.of(window), false, Optional.empty(), "", "");
        assertAll(
            () -> assertEquals(java.util.Optional.of(new SessionFolders.ChatWindow("win-a", "/w")), folders.windowOf("chat-1"),
                "THE CLAIM: the declared window name and cwd are answered"),
            () -> assertEquals(java.util.Optional.of(new SessionFolders.ChatWindow("", "")), folders.windowOf("chat-old"),
                "a declaration made without them answers empty strings"));
    }

    @Test
    @DisplayName("E6b: javaWorkspaceOf answers the workspace of the chat's Java, through the lineage, and none for no Java, for windows-without-java and for an undeclared chat")
    void theJavaWorkspaceOfAChatIsAnsweredThroughTheLineage() throws IOException {
        Path window = Files.createDirectories(root.resolve("window"));
        folders.useLineage(caller -> caller.startsWith("hire-") ? "chat-1" : caller);
        folders.declare("chat-1", List.of(window), false, java.util.Optional.of("other-ws"), "win-a", "/w");
        folders.declare("chat-plain", List.of(window), false, java.util.Optional.of("windows-without-java"), "win-b", "/v");
        folders.declare("chat-none", List.of(window), false, java.util.Optional.empty(), "win-c", "/u");
        assertAll(
            () -> assertEquals(java.util.Optional.of("other-ws"), folders.javaWorkspaceOf("chat-1")),
            () -> assertEquals(java.util.Optional.of("other-ws"), folders.javaWorkspaceOf("hire-2"), "a hire did not answer its chat's"),
            () -> assertEquals(java.util.Optional.empty(), folders.javaWorkspaceOf("chat-plain")),
            () -> assertEquals(java.util.Optional.empty(), folders.javaWorkspaceOf("chat-none")),
            () -> assertEquals(java.util.Optional.empty(), folders.javaWorkspaceOf("a-persons-client")),
            () -> assertEquals(java.util.Optional.empty(), folders.javaWorkspaceOf(null)));
    }

    @Test
    @DisplayName("R2F3: javaRefusal answers the no-Java sentence for a held window whose workspace is windows-without-java, and no refusal for a control")
    void aHeldWindowOfTheOwnEngineIsToldItHasNoJava() throws IOException {
        Path window = Files.createDirectories(root.resolve("window"));
        folders.declare("chat-own", List.of(window), true, java.util.Optional.of("windows-without-java"), "win-own", "/o");
        folders.declare("chat-held", List.of(window), true, java.util.Optional.empty(), "win-held", "/h");
        assertAll(
            () -> assertEquals(java.util.Optional.of("This window has no Java project."), folders.javaRefusal("chat-own"),
                "a held window of the own engine was not told it has no Java project"),
            () -> assertEquals(java.util.Optional.empty(), folders.javaRefusal("chat-held"),
                "a held window with no Java workspace got a refusal"));
    }

    @Test
    @DisplayName("E6b: an undeclared chat answers no window")
    void anUndeclaredChatAnswersNoWindow() throws IOException {
        Path window = Files.createDirectories(root.resolve("window"));
        folders.declare("chat-1", List.of(window), false, java.util.Optional.empty(), "win-a", "/w");
        assertAll(
            () -> assertEquals(java.util.Optional.empty(), folders.windowOf("a-persons-client"), "an undeclared caller answered a window"),
            () -> assertEquals(java.util.Optional.empty(), folders.windowOf(null), "null answered a window"));
    }

    @Test
    @DisplayName("E6b: a hire of a hire answers the window and cwd of its chat, and forget removes them")
    void aHireOfAHireAnswersItsChatsWindowAndForgetRemovesIt() throws IOException {
        Path window = Files.createDirectories(root.resolve("window"));
        folders.useLineage(caller -> caller.startsWith("hire-") ? "chat-1" : caller);
        folders.declare("chat-1", List.of(window), false, java.util.Optional.empty(), "win-a", "/w");
        java.util.Optional<SessionFolders.ChatWindow> before = folders.windowOf("hire-2");
        folders.forget("chat-1");
        assertAll(
            () -> assertEquals(java.util.Optional.of(new SessionFolders.ChatWindow("win-a", "/w")), before),
            () -> assertEquals(java.util.Optional.empty(), folders.windowOf("hire-2"), "a forgotten chat still answered a window"),
            () -> assertEquals(java.util.Optional.empty(), folders.windowOf("chat-1"), "a forgotten chat still answered a window"));
    }

    @Test
    @DisplayName("E4: a hire of a hire of such a chat gets the same sentence as the chat")
    void aHireOfAHireGetsTheChatsSentence() throws IOException {
        Path window = Files.createDirectories(root.resolve("window"));
        folders.useLineage(caller -> caller.startsWith("hire-") ? "chat-1" : caller);
        folders.declare("chat-1", List.of(window), false, java.util.Optional.of("other-ws"), "", "");
        assertAll(
            () -> assertEquals(folders.javaRefusal("chat-1"), folders.javaRefusal("hire-2")),
            () -> assertEquals(java.util.Optional.of("This window's Java is held by workspace other-ws."), folders.javaRefusal("hire-2")));
    }
}
