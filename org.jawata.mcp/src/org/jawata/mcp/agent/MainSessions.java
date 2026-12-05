package org.jawata.mcp.agent;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * Which agent program answered each of main's turns in a conversation, and the session id each program has for that conversation (28h-bugfixes
 * Phase 2a_2 P1, his words of 2026-12-04: "check if the previous session was run by the same agent"). Kept on disk, one file per conversation,
 * so a conversation reopened after the engine restarted can reload the program's own session (P2): the engine held the id only in memory,
 * and a reopened conversation started empty although every installed program reloads its session when given the id (P0, 2026-12-06).
 * One session id per program, so Claude, then another program, then Claude again reloads the first Claude session.
 */
public final class MainSessions {

    /** The system property that names the folder the files are kept in. */
    public static final String FOLDER_PROPERTY = "jawata.main.sessions.folder";

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final AtomicReference<MainSessions> OPEN = new AtomicReference<>();

    private final Path folder;

    private MainSessions(Path folder) {
        this.folder = folder;
    }

    /** Which program answered one turn, and that program's session id. */
    public record Answered(String program, String session) {
    }

    /** The folder the files are kept in: the property's, or {@code main-sessions} in the data folder. */
    public static Path folderIn(Path dataHome) {
        String named = System.getProperty(FOLDER_PROPERTY);
        if (named != null && !named.isBlank()) {
            return Path.of(named);
        }
        Path home = dataHome == null ? Path.of(System.getProperty("user.home"), ".local", "share", "jawata") : dataHome;
        return home.resolve("main-sessions");
    }

    /** Opens the files in {@code folder} as the ones this process records into. */
    public static MainSessions install(Path folder) {
        MainSessions sessions = new MainSessions(folder);
        OPEN.set(sessions);
        return sessions;
    }

    /** The files this process records into, when a host opened them. */
    public static Optional<MainSessions> installed() {
        return Optional.ofNullable(OPEN.get());
    }

    /** Drops the process's files; tests use it so one class leaves nothing to the next. */
    public static void uninstall() {
        OPEN.set(null);
    }

    /**
     * Keeps that {@code program} answered the turn {@code turnKey} of {@code conversation} under its session {@code session}, and that this is the
     * program's session for the conversation. A turn without a program or a session keeps nothing, never a guess.
     */
    public synchronized void answered(String conversation, String turnKey, String program, String session) {
        if (blank(conversation) || blank(turnKey) || blank(program) || blank(session)) {
            return;
        }
        ObjectNode file = read(conversation);
        ((ObjectNode) file.with("programs")).put(program, session);
        ArrayNode turns = file.withArray("turns");
        turns.addObject().put("turn", turnKey).put("program", program).put("session", session);
        write(conversation, file);
    }

    /** Which program answered the turn and under which session; none when the turn was not kept, as for one recorded before 2a_2. */
    public synchronized Optional<Answered> turn(String conversation, String turnKey) {
        for (JsonNode turn : read(conversation).path("turns")) {
            if (turnKey.equals(turn.path("turn").asText())) {
                return Optional.of(new Answered(turn.path("program").asText(), turn.path("session").asText()));
            }
        }
        return Optional.empty();
    }

    /** The session id {@code program} has for the conversation; none when it never answered a turn of it. */
    public synchronized Optional<String> sessionOf(String conversation, String program) {
        return Optional.ofNullable(read(conversation).path("programs").path(program).textValue()).filter(id -> !id.isBlank());
    }

    /** The turns kept for the conversation, oldest first. */
    public synchronized List<Answered> turns(String conversation) {
        List<Answered> all = new ArrayList<>();
        read(conversation).path("turns").forEach(turn -> all.add(new Answered(turn.path("program").asText(), turn.path("session").asText())));
        return all;
    }

    /** The keys of the conversation's kept turns, oldest first, beside {@link #turns}. */
    public synchronized List<String> turnKeys(String conversation) {
        List<String> keys = new ArrayList<>();
        read(conversation).path("turns").forEach(turn -> keys.add(turn.path("turn").asText()));
        return keys;
    }

    /** Every program's session id for the conversation, by program. */
    public synchronized Map<String, String> sessions(String conversation) {
        Map<String, String> all = new LinkedHashMap<>();
        read(conversation).path("programs").fields().forEachRemaining(entry -> all.put(entry.getKey(), entry.getValue().asText()));
        return all;
    }

    private Path fileOf(String conversation) {
        // a conversation id names a file: anything but letters, digits, dash and underscore is replaced, so no id reaches outside the folder
        return folder.resolve(conversation.replaceAll("[^A-Za-z0-9_-]", "_") + ".json");
    }

    private ObjectNode read(String conversation) {
        if (blank(conversation)) {
            return JSON.createObjectNode();
        }
        Path file = fileOf(conversation);
        if (!Files.isRegularFile(file)) {
            return JSON.createObjectNode();
        }
        try {
            JsonNode read = JSON.readTree(file.toFile());
            return read instanceof ObjectNode object ? object : JSON.createObjectNode();
        } catch (IOException unreadable) {
            return JSON.createObjectNode();
        }
    }

    private void write(String conversation, ObjectNode file) {
        try {
            Files.createDirectories(folder);
            Path target = fileOf(conversation);
            Path next = Files.createTempFile(folder, "main-session-", ".tmp");
            JSON.writeValue(next.toFile(), file);
            Files.move(next, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException failed) {
            java.util.logging.Logger.getLogger(MainSessions.class.getName()).log(java.util.logging.Level.WARNING,
                "which program answered a turn of conversation " + conversation + " was not kept", failed);
        }
    }

    private static boolean blank(String text) {
        return text == null || text.isBlank();
    }
}
