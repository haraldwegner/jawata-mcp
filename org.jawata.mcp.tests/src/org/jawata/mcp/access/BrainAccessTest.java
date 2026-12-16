package org.jawata.mcp.access;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Third audit 2026-11-20, finding A: a project can be loaded or unloaded with no access question after it (the engine loads at its start, a
 * brain calls load_project and then reads with its own tools), so the file a brain's guard reads must follow the projects on its own.
 */
class BrainAccessTest {

    @AfterEach
    void withdraw() {
        BrainAccess.publish(null, null);
        BrainAccess.registerSessionWorkspaces(null);
    }

    /** The workspaces the registered function answers, by chat session; a chat not in the map is one nobody declared. */
    private static AtomicReference<Map<String, List<Path>>> declaredChats(Path root, Map<String, List<Path>> chats) {
        AtomicReference<Map<String, List<Path>>> declared = new AtomicReference<>(chats);
        BrainAccess.registerSessionWorkspaces(chat -> Optional.ofNullable(declared.get().get(chat)));
        BrainAccess.publish(() -> List.of(root.resolve("core")), root.resolve("editor-folders"));
        return declared;
    }

    @Test
    @DisplayName("28hb-292 (E3a): a declared chat's brain is told sessions/<chat>.txt holding exactly the chat's workspace, and no list of the windows")
    void aDeclaredChatIsToldAFileOfItsOwnWorkspaceAndNoWindowLists(@TempDir Path root) throws Exception {
        Path windowA = root.resolve("windowA");
        Path windowB = root.resolve("windowB");
        declaredChats(root, Map.of("chat-1", List.of(windowA, windowB)));

        Map<String, String> told = BrainAccess.environment("chat-1");

        assertAll(
            () -> assertEquals(root.resolve("sessions").resolve("chat-1.txt").toString(), told.get(BrainAccess.ACCESS_FOLDERS_FILE),
                "THE CLAIM: the brain is not told the chat's own file"),
            () -> assertEquals(windowA + "\n" + windowB, Files.readString(Path.of(told.get(BrainAccess.ACCESS_FOLDERS_FILE))),
                "the chat's file does not hold exactly its workspace"),
            () -> assertFalse(told.containsKey(BrainAccess.EDITOR_FOLDERS_DIR), "the brain of a declared chat is still told every window's lists"),
            () -> assertEquals("1", told.get(BrainAccess.FROM_ENGINE), "the brain is not marked as the engine's"));
    }

    @Test
    @DisplayName("28hb-292 (E3a), the control: no root, or a root nobody declared, is told exactly what environment() tells")
    void aRootNobodyDeclaredIsToldWhatItWasToldBefore(@TempDir Path root) {
        declaredChats(root, Map.of("chat-1", List.of(root.resolve("windowA"))));

        Map<String, String> before = BrainAccess.environment();
        assertAll(
            () -> assertEquals(root.resolve("engine-access.txt").toString(), before.get(BrainAccess.ACCESS_FOLDERS_FILE), "CONTROL: the engine's file"),
            () -> assertEquals(root.resolve("editor-folders").toString(), before.get(BrainAccess.EDITOR_FOLDERS_DIR), "CONTROL: the windows' lists"),
            () -> assertEquals(before, BrainAccess.environment(null), "a null root is told something else than environment()"),
            () -> assertEquals(before, BrainAccess.environment("chat-9"), "a root nobody declared is told something else than environment()"));
    }

    @Test
    @DisplayName("28hb-292 (E3a): two declared chats are told two different files, each holding its own folders")
    void twoChatsAreToldTwoFilesOfTheirOwn(@TempDir Path root) throws Exception {
        Path windowA = root.resolve("windowA");
        Path windowB = root.resolve("windowB");
        declaredChats(root, Map.of("chat-1", List.of(windowA), "chat-2", List.of(windowB)));

        Path first = Path.of(BrainAccess.environment("chat-1").get(BrainAccess.ACCESS_FOLDERS_FILE));
        Path second = Path.of(BrainAccess.environment("chat-2").get(BrainAccess.ACCESS_FOLDERS_FILE));

        assertAll(
            () -> assertNotEquals(first, second, "THE CLAIM: two chats share one file"),
            () -> assertEquals(windowA.toString(), Files.readString(first)),
            () -> assertEquals(windowB.toString(), Files.readString(second)));
    }

    @Test
    @DisplayName("28hb-292 (E3a): a folder a window adds reaches the chat's file on the beat, and an unchanged answer leaves the file alone")
    void theBeatRewritesAChatsFileWhenItsWorkspaceChangesAndOtherwiseLeavesItAlone(@TempDir Path root) throws Exception {
        Path windowA = root.resolve("windowA");
        Path windowB = root.resolve("windowB");
        AtomicReference<Map<String, List<Path>>> declared = declaredChats(root, Map.of("chat-1", List.of(windowA)));
        Path file = Path.of(BrainAccess.environment("chat-1").get(BrainAccess.ACCESS_FOLDERS_FILE));
        assertEquals(windowA.toString(), Files.readString(file), "CONTROL: the file does not hold the window at the brain's start");
        FileTime before = Files.getLastModifiedTime(file);

        Thread.sleep((BrainAccess.KEEP_SECONDS * 2 + 1) * 1000);
        FileTime afterBeats = Files.getLastModifiedTime(file);

        declared.set(Map.of("chat-1", List.of(windowA, windowB)));
        long until = System.currentTimeMillis() + 10_000;
        String afterTheChange = Files.readString(file);
        while (!afterTheChange.equals(windowA + "\n" + windowB) && System.currentTimeMillis() < until) {
            Thread.sleep(100);
            afterTheChange = Files.readString(file);
        }
        String seen = afterTheChange;

        assertAll(
            () -> assertEquals(before, afterBeats, "an unchanged answer was rewritten on the beat"),
            () -> assertEquals(windowA + "\n" + windowB, seen, "a folder a window added did not reach the chat's file within 10 s"));
    }

    @Test
    @DisplayName("third audit 2026-11-20 (finding A): the brains' file follows a project loaded and one unloaded with no access question in between")
    void theBrainsFileFollowsTheProjectsWithNoAccessQuestion(@TempDir Path root) throws Exception {
        Path core = root.resolve("core");
        Path later = root.resolve("later");
        AtomicReference<List<Path>> loaded = new AtomicReference<>(List.of(core));
        BrainAccess.publish(loaded::get, root.resolve("editor-folders"));
        Path file = Path.of(BrainAccess.environment().get(BrainAccess.ACCESS_FOLDERS_FILE));
        assertEquals(core.toString(), Files.readString(file), "CONTROL: the file does not hold the projects at the brain's start");

        loaded.set(List.of(core, later));
        String afterALoad = waitFor(file, core + "\n" + later);
        loaded.set(List.of(later));
        String afterAnUnload = waitFor(file, later.toString());

        assertEquals(core + "\n" + later, afterALoad, "a project loaded with no access question after it did not reach the brains' file");
        assertEquals(later.toString(), afterAnUnload, "a project unloaded with no access question after it stayed in the brains' file");
    }

    /** The file's text once it says {@code expected}, or what it says after three beats. */
    private static String waitFor(Path file, String expected) throws Exception {
        long until = System.currentTimeMillis() + 3 * BrainAccess.KEEP_SECONDS * 1000;
        String text = Files.readString(file);
        while (!text.equals(expected) && System.currentTimeMillis() < until) {
            Thread.sleep(100);
            text = Files.readString(file);
        }
        return text;
    }
}
