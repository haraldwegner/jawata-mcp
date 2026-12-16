package org.jawata.mcp.access;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * The folders the engine's access check allows, for the brains the engine starts (28h-C27-31, his word 2026-11-20: "the workspace of VSCode
 * has to be included. Otherwise the jawata agents have no access"). A hired brain runs in a client of its own whose guard keeps its own rule;
 * the engine tells each brain it starts where to read what the engine allows, so that guard allows what the engine allows.
 *
 * <p><b>Nothing a brain is told is a picture of its start</b> (second audit 2026-11-20, finding 1). The folders of the loaded Java projects
 * are kept in a file the engine rewrites at every access question and at least every {@link #KEEP_SECONDS} seconds when they changed, and
 * the editor windows' folders in the windows' own lists; the guard reads
 * both on every call, so a folder a window closes, or a project that is unloaded, stops being allowed while the brain still runs. Only a host
 * with no place for that file tells a brain the projects' folders as they stand at its start, which does not hold the windows' folders.</p>
 */
public final class BrainAccess {

    /** The variable naming the file of the loaded projects' folders, one to a line; the studio's guard (jawata-hook {@code local.rs}) reads it. */
    public static final String ACCESS_FOLDERS_FILE = "JAWATA_ACCESS_FOLDERS_FILE";

    /** The variable naming those folders as a path list of the platform, for a host with no place for the file. */
    public static final String ACCESS_FOLDERS = "JAWATA_ACCESS_FOLDERS";

    /** The variable naming the folder of the editor windows' lists (jawata-studio {@code EDITOR_FOLDERS_DIR_ENV}, jawata-hook {@code local.rs}). */
    public static final String EDITOR_FOLDERS_DIR = "JAWATA_EDITOR_FOLDERS_DIR";

    /** The variable marking a brain whose access the engine decides, whatever it is allowed; the studio's guard reads it. */
    public static final String FROM_ENGINE = "JAWATA_ACCESS_FROM_ENGINE";

    /** The file's name, beside the folder of the windows' lists. */
    static final String ACCESS_FILE_NAME = "engine-access.txt";

    /** The loaded projects' folders as they stand now, without the windows'; null when no access check is installed. */
    private static volatile Supplier<List<Path>> projectFolders;

    /** The folder of the editor windows' lists; null when there is none. */
    private static volatile Path editorLists;

    /** What each file holds, so a file is rewritten only when its folders changed; touched only under the class's monitor. */
    private static final Map<Path, String> written = new HashMap<>();

    /** The workspace of a chat session the engine declared, or none for one nobody declared; null when the engine registered none. */
    private static volatile Function<String, Optional<List<Path>>> sessionWorkspaces;

    /** The file written for each chat session a brain was told, by the session's id, so the beat keeps each up to date. */
    private static final Map<String, Path> sessionFiles = new ConcurrentHashMap<>();

    /** The folder, beside the engine's file, that holds the chat sessions' files. */
    static final String SESSIONS_FOLDER = "sessions";

    private BrainAccess() {
    }

    /**
     * Publishes how the engine reads the loaded projects' folders now and where the editor windows' lists are; nulls withdraw them, which
     * the engine does when it stops, so nothing answers for a workspace that is gone.
     */
    public static void publish(Supplier<List<Path>> projectFoldersNow, Path editorListsFolder) {
        synchronized (BrainAccess.class) {
            projectFolders = projectFoldersNow;
            editorLists = editorListsFolder;
            written.clear();
            if (projectFoldersNow == null) {
                sessionFiles.clear();
            }
            if (keeping != null) {
                keeping.cancel(false);
                keeping = null;
            }
            // A project can be loaded or unloaded with no access question after it (the engine loads at its start, a brain calls load_project
            // and then reads with its own tools), so the file is read again on a short beat as well (third audit 2026-11-20, finding A).
            if (projectFoldersNow != null && editorListsFolder != null) {
                keeping = BEAT.scheduleWithFixedDelay(BrainAccess::refreshNow, KEEP_SECONDS, KEEP_SECONDS, TimeUnit.SECONDS);
            }
        }
    }

    /** How often the file is brought up to date when no access question asks; a brain's guard lags the engine by at most this. */
    static final long KEEP_SECONDS = 2;

    private static final ScheduledExecutorService BEAT = Executors.newSingleThreadScheduledExecutor(task -> {
        Thread thread = new Thread(task, "jawata-brain-access");
        thread.setDaemon(true);
        return thread;
    });

    private static ScheduledFuture<?> keeping;

    /** Reads the projects' folders now and rewrites the file when they changed; a failed reading leaves the file as it is. */
    private static void refreshNow() {
        Supplier<List<Path>> reading = projectFolders;
        if (reading == null) {
            return;
        }
        try {
            refresh(reading.get());
        } catch (RuntimeException unreadable) {
            // the next beat reads again; the file keeps the last folders that were read
        }
        refreshSessionFiles();
    }

    /**
     * Rewrites each chat session's file from what the engine answers for that session now, when it changed; a session the engine no longer
     * answers is no longer kept (its file stays where it is), and a failed answer leaves the file as it is until the next beat.
     */
    private static void refreshSessionFiles() {
        Function<String, Optional<List<Path>>> answering = sessionWorkspaces;
        if (answering == null) {
            return;
        }
        sessionFiles.forEach((session, file) -> {
            try {
                Optional<List<Path>> now = answering.apply(session);
                if (now.isPresent()) {
                    write(file, now.get());
                } else {
                    sessionFiles.remove(session);
                }
            } catch (RuntimeException unreadable) {
                // the next beat asks again
            }
        });
    }

    /**
     * Registers how the engine answers the workspace of a chat session, empty for one nobody declared; null withdraws it, which the engine
     * does when it stops, and the files kept for chat sessions are then no longer kept.
     */
    public static void registerSessionWorkspaces(Function<String, Optional<List<Path>>> workspaceOfRoot) {
        sessionWorkspaces = workspaceOfRoot;
        if (workspaceOfRoot == null) {
            sessionFiles.clear();
        }
    }

    /**
     * Rewrites the file of the projects' folders when they changed; the engine's access check hands it each reading it makes, so a project
     * loaded or unloaded while a brain runs reaches that brain's guard at the next call.
     */
    public static void refresh(List<Path> folders) {
        Path file = accessFile();
        if (file != null) {
            write(file, folders);
        }
    }

    /**
     * What a brain the engine starts is told: where the projects' folders and the windows' lists are read; none when no access check is
     * installed. A reading that fails tells the brain no folder rather than the wrong ones.
     */
    public static Map<String, String> environment() {
        return environment(null);
    }

    /**
     * What a brain below the chat session {@code rootSession} is told. For a chat session the engine declared it is a file of that session's
     * own workspace and no list of the editor windows, so its guard allows that workspace and no other window's folders; for a null root, or
     * one nobody declared, it is what {@link #environment()} says.
     */
    public static Map<String, String> environment(String rootSession) {
        Map<String, String> told = new LinkedHashMap<>();
        Supplier<List<Path>> reading = projectFolders;
        if (reading == null) {
            return told;
        }
        Optional<List<Path>> own = ownWorkspace(rootSession);
        if (own.isPresent()) {
            told.put(FROM_ENGINE, "1");
            Path file = sessionFile(rootSession);
            if (file != null && write(file, own.get())) {
                sessionFiles.put(rootSession, file);
                told.put(ACCESS_FOLDERS_FILE, file.toString());
            } else if (!own.get().isEmpty()) {
                told.put(ACCESS_FOLDERS, String.join(File.pathSeparator, own.get().stream().map(Path::toString).toList()));
            }
            return told;
        }
        // the brain is the engine's even when it is allowed nothing, so its guard takes no person's fallback (sign-off audit 2026-11-20, note 5)
        told.put(FROM_ENGINE, "1");
        List<Path> folders;
        try {
            folders = reading.get();
        } catch (RuntimeException unreadable) {
            folders = List.of();
        }
        Path file = accessFile();
        if (file != null && write(file, folders)) {
            told.put(ACCESS_FOLDERS_FILE, file.toString());
        } else if (!folders.isEmpty()) {
            told.put(ACCESS_FOLDERS, String.join(File.pathSeparator, folders.stream().map(Path::toString).toList()));
        }
        Path lists = editorLists;
        if (lists != null) {
            told.put(EDITOR_FOLDERS_DIR, lists.toString());
        }
        return told;
    }

    private static Path accessFile() {
        Path lists = editorLists;
        return lists == null ? null : lists.resolveSibling(ACCESS_FILE_NAME);
    }

    /** What the engine answers for that chat session, empty for no session, for one nobody declared, and for an answer that fails. */
    private static Optional<List<Path>> ownWorkspace(String rootSession) {
        Function<String, Optional<List<Path>>> answering = sessionWorkspaces;
        if (rootSession == null || answering == null) {
            return Optional.empty();
        }
        try {
            return answering.apply(rootSession);
        } catch (RuntimeException unreadable) {
            return Optional.empty();
        }
    }

    /** The file of a chat session, beside the engine's file, named by the session's id cut to letters, digits, dot, dash and underscore. */
    private static Path sessionFile(String rootSession) {
        Path engineFile = accessFile();
        if (engineFile == null) {
            return null;
        }
        String name = rootSession.replaceAll("[^A-Za-z0-9._-]", "_");
        if (!name.equals(rootSession)) {
            // two ids that differ only in a cut character must not share a file
            name = name + "-" + Integer.toHexString(rootSession.hashCode());
        }
        return engineFile.resolveSibling(SESSIONS_FOLDER).resolve(name + ".txt");
    }

    /** Writes the folders, one to a line, replacing the file in one step so a reader never sees half of it; false when it cannot be written. */
    private static synchronized boolean write(Path file, List<Path> folders) {
        String text = String.join("\n", folders.stream().map(Path::toString).toList());
        if (text.equals(written.get(file)) && Files.exists(file)) {
            return true;
        }
        try {
            Files.createDirectories(file.getParent());
            Path partial = file.resolveSibling(file.getFileName() + ".partial");
            Files.writeString(partial, text, StandardCharsets.UTF_8);
            Files.move(partial, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            written.put(file, text);
            return true;
        } catch (IOException | RuntimeException unwritable) {
            return false;
        }
    }
}
