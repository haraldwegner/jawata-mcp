package org.jawata.mcp.access;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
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
    private record Declared(List<Path> folders, boolean engineHoldsTheWindow, Optional<String> javaWorkspace, String window, String cwd) {
    }

    /** The name of the workspace that holds the Java of windows that have none; a window it holds has no Java project. */
    private static final String WORKSPACE_WITHOUT_JAVA = "windows-without-java";

    /** How many sessions declared by the window a call carried (E5b) are kept; the one asked longest ago goes first. */
    public static final int CALL_DECLARED_BOUND = 512;

    /** The chat sessions that declared their window, by session id. */
    private final Map<String, Declared> chats = new ConcurrentHashMap<>();

    /** The callers whose declaration came from the window a call carried, the one noted longest ago first; one that falls out of the bound is forgotten. */
    private final Map<String, Boolean> byCall = new LinkedHashMap<>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Boolean> eldest) {
            if (size() <= CALL_DECLARED_BOUND) {
                return false;
            }
            chats.remove(eldest.getKey());
            return true;
        }
    };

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
        declare(chatSession, windowFolders, engineHoldsTheWindow, Optional.empty());
    }

    /**
     * The same, and {@code javaWorkspace} names the workspace that holds the window's Java where this engine does not (empty: none is
     * known), so that a Java tool asked by this chat can say where the Java is.
     */
    public void declare(String chatSession, List<Path> windowFolders, boolean engineHoldsTheWindow, Optional<String> javaWorkspace) {
        declare(chatSession, windowFolders, engineHoldsTheWindow, javaWorkspace, "", "");
    }

    /** The window name and the working folder a chat declared; an empty string says none was given. */
    public record ChatWindow(String name, String cwd) {
    }

    /** The same, and the window's name and the chat's working folder, so that the door of an agent below this chat can say them. */
    public void declare(String chatSession, List<Path> windowFolders, boolean engineHoldsTheWindow, Optional<String> javaWorkspace,
            String window, String cwd) {
        chats.put(chatSession, new Declared(List.copyOf(windowFolders), engineHoldsTheWindow, javaWorkspace,
            window == null ? "" : window, cwd == null ? "" : cwd));
        synchronized (byCall) {
            byCall.remove(chatSession);
        }
    }

    /** The window name and the working folder of the declared chat that {@code session} traces back to; none for a session of no declared chat. */
    public Optional<ChatWindow> windowOf(String session) {
        if (session == null) {
            return Optional.empty();
        }
        Declared chat = chats.get(lineage.apply(session));
        if (chat == null) {
            return Optional.empty();
        }
        return Optional.of(new ChatWindow(chat.window(), chat.cwd()));
    }

    /** The workspace that holds the Java of the window of the declared chat {@code session} traces back to; none for no chat, no Java or the workspace of windows without Java. */
    public Optional<String> javaWorkspaceOf(String session) {
        if (session == null) {
            return Optional.empty();
        }
        Declared chat = chats.get(lineage.apply(session));
        if (chat == null) {
            return Optional.empty();
        }
        return chat.javaWorkspace().filter(name -> !name.isBlank() && !WORKSPACE_WITHOUT_JAVA.equals(name));
    }

    /** Whether that exact chat session declared its window and has not been forgotten since. */
    public boolean isDeclared(String chatSession) {
        return chatSession != null && chats.containsKey(chatSession);
    }

    /** The chat session closed: its agents go back to the engine's union. */
    public void forget(String chatSession) {
        chats.remove(chatSession);
        synchronized (byCall) {
            byCall.remove(chatSession);
        }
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

    /**
     * The sentence a Java tool answers instead of its answer, when {@code session} traces back to a declared chat whose window's Java this
     * engine does not hold: the workspace that holds it, or that the window has no Java project. Empty for a session that is no declared
     * chat's, and for a chat this engine holds, which keep their answers.
     */
    public Optional<String> javaRefusal(String session) {
        Declared chat = chats.get(lineage.apply(session));
        if (chat == null || chat.engineHoldsTheWindow()) {
            return Optional.empty();
        }
        return Optional.of(chat.javaWorkspace()
            .filter(name -> !name.isBlank() && !WORKSPACE_WITHOUT_JAVA.equals(name))
            .map(name -> "This window's Java is held by workspace " + name + ".")
            .orElse("This window has no Java project."));
    }

    /**
     * The caller {@code callerId}, declared just now from the window its call carried, is noted as declared by a call, so that it is declared
     * anew by a later call and no session/new declaration is overwritten; at the bound the one noted longest ago is forgotten. A caller that
     * is not declared is not noted.
     */
    public void noteDeclaredByCall(String callerId) {
        if (!isDeclared(callerId)) {
            return;
        }
        synchronized (byCall) {
            byCall.put(callerId, Boolean.TRUE);
        }
    }

    /** Whether the caller's declaration is the one a call made, not one a session/new or session/load made. */
    public boolean isDeclaredByCall(String callerId) {
        synchronized (byCall) {
            return callerId != null && byCall.containsKey(callerId);
        }
    }

    /** How many sessions are declared by the window a call carried, never more than the bound. */
    public int callDeclaredCount() {
        synchronized (byCall) {
            return byCall.size();
        }
    }
}
