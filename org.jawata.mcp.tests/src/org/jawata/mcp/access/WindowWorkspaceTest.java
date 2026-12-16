package org.jawata.mcp.access;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Row 28hb-292, step E2: which window a chat belongs to is read from the lists the studio keeps, one `<window>.txt` per window, in the lists
 * folder of exactly one workspace folder; the engine of another workspace folder publishes its Java projects in `engine-access.txt` beside
 * its lists folder. The layout here: two sibling workspace folders A and B under a scratch root that is not under the system temp folder
 * (the access policy treats that folder specially, which would make a refusal look like an allowance).
 */
class WindowWorkspaceTest {

    private Path root;
    private Path a;
    private Path b;
    private Path window;
    private Path published;
    private Path other;

    @BeforeEach
    void layOutTwoWorkspaceFolders() throws IOException {
        Path cache = Files.createDirectories(Path.of(System.getProperty("user.home"), ".cache"));
        root = Files.createTempDirectory(cache, "jawata-window-workspace-");
        a = Files.createDirectories(root.resolve("A"));
        b = Files.createDirectories(root.resolve("B"));
        Files.createDirectories(a.resolve("editor-folders"));
        Files.createDirectories(b.resolve("editor-folders"));
        window = Files.createDirectories(root.resolve("w"));
        published = Files.createDirectories(root.resolve("p").resolve("a"));
        other = Files.createDirectories(root.resolve("q"));
        Files.writeString(a.resolve("editor-folders").resolve("win1.txt"), window + "\n");
        Files.writeString(a.resolve("engine-access.txt"), published.toString());
    }

    @AfterEach
    void removeTheScratch() throws IOException {
        try (Stream<Path> all = Files.walk(root)) {
            all.sorted(Comparator.reverseOrder()).forEach(path -> path.toFile().delete());
        }
    }

    private WindowWorkspace askedFrom(Path workspaceFolder) {
        return new WindowWorkspace(new AccessFolders(workspaceFolder.resolve("editor-folders"), null));
    }

    private static Path place(Path path) {
        return PlaceNames.normalise(path);
    }

    @Test
    @DisplayName("a window named in the declaration whose list lies in A is resolved from B with A as its workspace folder, its folders, and what A's engine publishes; this engine does not hold it")
    void aNamedWindowOfASiblingIsResolvedWithWhatItsEnginePublishes() throws IOException {
        Path cwd = Files.createDirectories(window.resolve("sub"));

        WindowWorkspace.Resolved found = askedFrom(b).resolve("win1", cwd, List.of(other));

        assertEquals(Optional.of("win1"), found.window());
        assertEquals(Optional.of(place(a)), found.workspaceFolder());
        assertEquals(List.of(place(window), place(cwd), place(other)), found.folders());
        assertEquals(List.of(place(published)), found.published());
        assertFalse(found.held(), "an engine of another workspace folder was said to hold the window");
    }

    @Test
    @DisplayName("the same window asked from A is held by this engine, and what A's engine publishes is not added to it")
    void theSameWindowAskedFromItsOwnWorkspaceFolderIsHeld() throws IOException {
        Path cwd = Files.createDirectories(window.resolve("sub"));

        WindowWorkspace.Resolved found = askedFrom(a).resolve("win1", cwd, List.of(other));

        assertEquals(Optional.of(place(a)), found.workspaceFolder());
        assertEquals(List.of(place(window), place(cwd), place(other)), found.folders());
        assertTrue(found.published().isEmpty(), "this engine's own publication was added to its own window: " + found.published());
        assertTrue(found.held(), "the engine of the window's own workspace folder did not hold it");
    }

    @Test
    @DisplayName("with no window named, the window is the list that holds the working folder, which is a line equal to it or a folder above it, in either workspace folder")
    void withNoWindowNamedTheListHoldingTheWorkingFolderIsTheWindow() throws IOException {
        Path below = Files.createDirectories(window.resolve("deep").resolve("er"));
        Path ownWindow = Files.createDirectories(root.resolve("own"));
        Files.writeString(b.resolve("editor-folders").resolve("win2.txt"), ownWindow + "\n");

        WindowWorkspace.Resolved ofA = askedFrom(b).resolve(null, below, List.of());
        WindowWorkspace.Resolved equalLine = askedFrom(b).resolve("", window, List.of());
        WindowWorkspace.Resolved ofB = askedFrom(b).resolve(null, ownWindow.resolve("x"), List.of());
        WindowWorkspace.Resolved ofBFromA = askedFrom(a).resolve(null, ownWindow, List.of());

        assertEquals(Optional.of(place(a)), ofA.workspaceFolder(), "the list of A that holds a folder above the working folder was not found from B");
        assertEquals(Optional.of("win1"), ofA.window());
        assertEquals(Optional.of(place(a)), equalLine.workspaceFolder(), "a line equal to the working folder did not hold it");
        assertEquals(Optional.of(place(b)), ofB.workspaceFolder());
        assertEquals(Optional.of("win2"), ofB.window());
        assertTrue(ofB.held(), "B's own window was not held by B");
        assertTrue(ofB.published().isEmpty());
        assertEquals(Optional.of(place(b)), ofBFromA.workspaceFolder(), "the list of B was not found from A");
        assertFalse(ofBFromA.held());
    }

    @Test
    @DisplayName("a working folder no list holds has no window and no workspace folder: its folders are the working folder and the extra ones, nothing is published, and it is not held")
    void aWorkingFolderNoListHoldsHasNoWindow() throws IOException {
        Path alone = Files.createDirectories(root.resolve("alone"));

        WindowWorkspace.Resolved found = askedFrom(b).resolve(null, alone, List.of(other));

        assertEquals(Optional.empty(), found.window());
        assertEquals(Optional.empty(), found.workspaceFolder());
        assertEquals(List.of(place(alone), place(other)), found.folders());
        assertTrue(found.published().isEmpty());
        assertFalse(found.held());
    }

    @Test
    @DisplayName("a list file removed between two asks is not used on the second ask")
    void aListRemovedBetweenTwoAsksIsNoLongerUsed() throws IOException {
        WindowWorkspace asked = askedFrom(b);
        assertEquals(Optional.of(place(a)), asked.resolve("win1", window, List.of()).workspaceFolder(), "CONTROL: the list was not found while it lay there");

        Files.delete(a.resolve("editor-folders").resolve("win1.txt"));

        WindowWorkspace.Resolved second = asked.resolve("win1", window, List.of());
        assertEquals(Optional.empty(), second.workspaceFolder(), "a removed list was still used");
        assertTrue(second.published().isEmpty());
        assertEquals(Optional.empty(), asked.resolve(null, window, List.of()).workspaceFolder(), "a removed list still held the working folder");
    }
}
