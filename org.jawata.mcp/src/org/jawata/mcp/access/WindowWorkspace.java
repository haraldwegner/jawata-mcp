package org.jawata.mcp.access;

import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;

/**
 * Which editor window a chat session belongs to and what that window may touch (ledger row 28hb-292, step E2): the window's folders, the
 * workspace folder (a studio folder holding one engine's data) whose list names the window, and the Java project folders the engine of that
 * workspace folder publishes. It reads from the disk only, with plain paths and strings, so the access layer stays free of the agent and
 * execution layers.
 */
public final class WindowWorkspace {

    /**
     * What a declaration found for a window.
     *
     * @param window          the window's name, none when no list was found
     * @param workspaceFolder the workspace folder that holds the window's list, none when no list was found
     * @param folders         the window's folders: its list, the working folder of the chat and the extra folders the declaration named
     * @param published       the folders the engine of that workspace folder publishes; empty when that is this engine or none was found
     * @param held            whether this engine holds the window, that is whether the window's list lies in this engine's own workspace folder
     */
    public record Resolved(Optional<String> window, Optional<Path> workspaceFolder, List<Path> folders, List<Path> published, boolean held) {
    }

    private final AccessFolders access;

    /** Resolves windows over the lists this engine's access reads, and over those of the workspace folders beside its own. */
    public WindowWorkspace(AccessFolders access) {
        this.access = access;
    }

    /**
     * Resolves a window.
     *
     * @param window the window's name when the declaration gave one, else null or blank
     * @param cwd    the folder the chat works in
     * @param extra  the further folders the declaration named
     */
    public Resolved resolve(String window, Path cwd, List<Path> extra) {
        Path place = cwd == null ? null : PlaceNames.normalise(cwd);
        boolean named = window != null && !window.isBlank();
        Optional<AccessFolders.WindowList> found = access.windowLists().stream()
            .filter(list -> named ? list.window().equals(window.strip()) : place != null && list.folders().stream().anyMatch(place::startsWith))
            .findFirst();
        LinkedHashSet<Path> folders = new LinkedHashSet<>();
        found.ifPresent(list -> folders.addAll(list.folders()));
        if (place != null) {
            folders.add(place);
        }
        extra.forEach(folder -> folders.add(PlaceNames.normalise(folder)));
        boolean held = found.isPresent() && access.ownWorkspaceFolder().filter(found.get().workspaceFolder()::equals).isPresent();
        List<Path> published = found.isPresent() && !held ? access.publishedBy(found.get().workspaceFolder()) : List.of();
        return new Resolved(found.map(AccessFolders.WindowList::window), found.map(AccessFolders.WindowList::workspaceFolder), List.copyOf(folders), published, held);
    }
}
