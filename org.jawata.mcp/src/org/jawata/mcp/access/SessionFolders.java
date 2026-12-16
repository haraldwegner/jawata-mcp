package org.jawata.mcp.access;

import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

/**
 * The workspace the access policy hands to a session (Sprint 28h, S13, D20, ACL4, replaced by Stage 27 (p) on his rulings 2026-11-18 and
 * 2026-11-20). Every session, a hire's or a person's own client, sees the same workspace: the union of the projects the engine loaded and the
 * folders the editor windows hold (a TypeScript or documents folder is not a Java project, and the windows name it). A folder a hire is told
 * to work in is never added, so naming one is never a way to reach a place the workspace does not hold.
 */
public final class SessionFolders {

    /** What a chat session declared when it opened: the folders of its editor window, and whether this engine holds that window's Java. */
    private record Declared(List<Path> folders, boolean engineHoldsTheWindow) {
    }

    /** The chat sessions that declared their window, by session id. */
    private final Map<String, Declared> chats = new ConcurrentHashMap<>();

    /** The id at the top of the chain of hires a caller belongs to, which is the chat session it traces back to; a caller is its own root until told. */
    private volatile Function<String, String> lineage = Function.identity();

    /** Tells this object how a caller leads back to its chat session (the engine hands it the hire registry's lineage). */
    public void useLineage(Function<String, String> rootOf) {
        this.lineage = rootOf == null ? Function.identity() : rootOf;
    }

    /**
     * A chat session declares its window: those folders are the workspace of the chat and of every agent below it, and
     * {@code engineHoldsTheWindow} says whether this engine holds the window's Java, which adds what this engine publishes.
     */
    public void declare(String chatSession, List<Path> windowFolders, boolean engineHoldsTheWindow) {
        chats.put(chatSession, new Declared(List.copyOf(windowFolders), engineHoldsTheWindow));
    }

    /** The chat session closed: its agents go back to the engine's union. */
    public void forget(String chatSession) {
        chats.remove(chatSession);
    }

    /**
     * The folders of the workspace {@code session} is concerned with: the loaded projects, the projects the workspace is configured with
     * (a project whose load failed is still the workspace's own, and {@code load_project} must be able to name it again) and the editor's
     * folders, all of them, each listed once (his ruling 2026-11-18: "always the union of the VSCode workspace and the jawata workspace"). The answer is the same for every
     * session; a hire told to work outside the workspace is refused that folder and keeps the workspace (audit 2026-11-20).
     */
    public List<Path> workspaceOf(String session, List<Path> loadedProjects, List<Path> configuredProjects, List<Path> editorFolders) {
        LinkedHashSet<Path> workspace = new LinkedHashSet<>();
        Declared chat = chats.get(lineage.apply(session));
        if (chat != null) {
            // 28hb-292 (his words: "jawata gets the union of the vscode workspace and what is published by the jawata engine"): a chat session
            // that declared its window has that window's folders for itself and for every agent below it, and what this engine publishes only
            // where this engine holds the window's Java; no other window's folders and no other session's
            chat.folders().forEach(folder -> workspace.add(PlaceNames.normalise(folder)));
            if (chat.engineHoldsTheWindow()) {
                loadedProjects.forEach(project -> workspace.add(PlaceNames.normalise(project)));
                configuredProjects.forEach(project -> workspace.add(PlaceNames.normalise(project)));
            }
            return List.copyOf(workspace);
        }
        loadedProjects.forEach(project -> workspace.add(PlaceNames.normalise(project)));
        configuredProjects.forEach(project -> workspace.add(PlaceNames.normalise(project)));
        editorFolders.forEach(folder -> workspace.add(PlaceNames.normalise(folder)));
        return List.copyOf(workspace);
    }
}
