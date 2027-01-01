package org.jawata.mcp.execution;

import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Enumeration;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import org.osgi.framework.Bundle;
import org.osgi.framework.FrameworkUtil;

/**
 * The one reader of seat files (Sprint 28h, S14, D21; Sprint 28k, Amendment 3, M10).
 *
 * <p>Two consumers need the seats a folder holds: the scheduler, which wants the ones that declare a schedule, and the prompt list, which
 * wants the ones a person has not switched off. Each used to need its own walk of the folder and its own reading of the frontmatter; this is
 * the walk, so a seat file is found, named and parsed in one place and a file that cannot be read is reported by name, never skipped
 * quietly. The seats sealed in the engine's own bundle are read here too, from inside the bundle and never extracted.</p>
 */
final class SeatFiles {

    /** Where the sealed seats sit in the engine bundle; the build generates them there from jawata-studio at {@code build/seats.ref}. */
    static final String SEALED_FOLDER = "seats";

    /**
     * The folder beside the release's role texts that holds the person's own texts (Sprint 28h-bugfixes D1). The seats folder itself holds the
     * release's text of every role, written by the studio at every start; a role whose own text lies in {@code own/<role>.md} runs on that one.
     */
    static final String OWN_FOLDER = "own";

    /**
     * The studio's settings file beside the role texts: per role, on or off, program and model, the size at which a hire is replaced, and the
     * place in the workflow (Sprint 28h-bugfixes D1). The engine lays these over a role's text when it reads it, so they are never written into
     * the text and nothing has to guess whether a text was edited.
     */
    static final String SETTINGS_FILE = ".settings.json";

    /** The frontmatter keys a stored setting may stand for, in the order they are laid in. */
    private static final List<String> LAID_KEYS =
        List.of("brain", "model", "accepts_uncontained_writes", "enabled", "replace_at", "parent", "role", "escalates_to");

    /**
     * {@code text} with the settings stored for {@code role} in {@code folder}'s settings file laid over its frontmatter: each stored setting
     * replaces the line of that key, an unstored key keeps the text's own line. The text on disk is never changed. A settings file that cannot be
     * read lays nothing.
     */
    static String laid(Path folder, String role, String text) {
        Map<String, String> stored = storedFor(folder, role);
        if (stored.isEmpty() || !text.startsWith("---")) {
            return text;
        }
        StringBuilder out = new StringBuilder(text.length() + 96);
        int fences = 0;
        boolean placed = false;
        for (String line : text.split("(?<=\n)")) {
            String trimmed = line.strip();
            if (trimmed.equals("---")) {
                fences++;
                if (fences == 2 && !placed) {
                    appendLines(out, stored);
                    placed = true;
                }
            } else if (fences == 1 && stored.keySet().stream().anyMatch(key -> trimmed.startsWith(key + ":"))) {
                continue;
            }
            out.append(line);
            if (fences == 1 && !placed && trimmed.startsWith("name:")) {
                appendLines(out, stored);
                placed = true;
            }
        }
        return out.toString();
    }

    private static void appendLines(StringBuilder out, Map<String, String> stored) {
        stored.forEach((key, value) -> out.append(key).append(": ").append(value).append('\n'));
    }

    /** The settings stored for one role, as frontmatter key and value in {@link #LAID_KEYS} order; empty when none, or when the file cannot be read. */
    private static Map<String, String> storedFor(Path folder, String role) {
        Path file = folder.resolve(SETTINGS_FILE);
        if (!Files.isRegularFile(file)) {
            return Map.of();
        }
        com.fasterxml.jackson.databind.JsonNode seat;
        try {
            seat = new com.fasterxml.jackson.databind.ObjectMapper().readTree(Files.readString(file)).path("seats").path(role);
        } catch (IOException | RuntimeException unreadable) {
            return Map.of();
        }
        Map<String, String> found = new java.util.HashMap<>();
        if (seat.path("enabled").isBoolean() && !seat.path("enabled").asBoolean()) {
            found.put("enabled", "false");
        }
        put(found, "brain", seat.path("brain"));
        put(found, "model", seat.path("model"));
        // the person's word that a program only an instruction holds may write, which goes with choosing that program
        if (seat.path("accepts_uncontained_writes").asBoolean(false)) {
            found.put("accepts_uncontained_writes", "true");
        }
        put(found, "replace_at", seat.path("replace_at"));
        put(found, "parent", seat.path("workflow").path("parent"));
        put(found, "role", seat.path("workflow").path("role"));
        if (seat.path("workflow").isObject()) {
            found.put("escalates_to", seat.path("workflow").path("escalates_to").asText(""));
        }
        Map<String, String> ordered = new java.util.LinkedHashMap<>();
        LAID_KEYS.stream().filter(found::containsKey).forEach(key -> ordered.put(key, found.get(key)));
        return ordered;
    }

    private static void put(Map<String, String> found, String key, com.fasterxml.jackson.databind.JsonNode value) {
        if (value.isTextual() && !value.asText().isBlank()) {
            found.put(key, value.asText().strip());
        }
    }

    /**
     * The file a role's text is read from: the person's own text when there is one, otherwise the release's (Sprint 28h-bugfixes D1).
     *
     * @param folder the seats folder
     * @param role   the role's file name without {@code .md}
     * @return {@code folder/own/<role>.md} when it is a file, else {@code folder/<role>.md}, whether or not that exists
     */
    static Path fileOf(Path folder, String role) {
        Path own = folder.resolve(OWN_FOLDER).resolve(role + ".md");
        return Files.isRegularFile(own) ? own : folder.resolve(role + ".md");
    }

    /**
     * The file of {@code role} in the seats folder that holds {@code roleFile}, read through {@link #fileOf}: a role file in {@code own/}
     * belongs to the folder above it.
     */
    static Path beside(Path roleFile, String role) {
        Path folder = roleFile.toAbsolutePath().getParent();
        if (folder.getFileName() != null && folder.getFileName().toString().equals(OWN_FOLDER)) {
            folder = folder.getParent();
        }
        return fileOf(folder, role);
    }

    private SeatFiles() {
    }

    /**
     * One seat file read.
     *
     * @param name  the seat's {@code name:}, or the file's name without {@code .md} when it declares none
     * @param file  the file; for a sealed seat its place inside the bundle, {@code seats/<file>}, which names it and is never opened
     * @param front its frontmatter, as written
     * @param body  everything below the frontmatter: the seat's stance
     * @param text  the whole file as written, which a hire reads its seat from; empty for a seat a stored workflow adds and no file declares
     */
    record SeatFile(String name, Path file, Map<String, String> front, String body, String text) {
    }

    /**
     * What reading a folder found.
     *
     * @param seats      every {@code *.md} in the folder that could be read, sorted by file name
     * @param unreadable a line for each file or folder that could not be read
     */
    record Listing(List<SeatFile> seats, List<String> unreadable) {

        Listing {
            seats = List.copyOf(seats);
            unreadable = List.copyOf(unreadable);
        }
    }

    /** Read every {@code *.md} of the folder. A folder that cannot be listed is one unreadable line and no seats. */
    static Listing read(Path folder) {
        List<Path> candidates;
        try (Stream<Path> listing = Files.list(folder)) {
            candidates = listing.filter(p -> p.getFileName().toString().endsWith(".md")).sorted().toList();
        } catch (IOException e) {
            return new Listing(List.of(), List.of(folder + ": " + e.getMessage()));
        }
        List<SeatFile> seats = new ArrayList<>();
        List<String> unreadable = new ArrayList<>();
        for (Path release : candidates) {
            // Sprint 28h-bugfixes D1: a role the person gave an own text runs on that one; the release's text stays the fallback.
            String role = release.getFileName().toString().replaceFirst("\\.md$", "");
            Path file = fileOf(folder, role);
            try {
                // and with the settings the studio stores beside the texts laid over it, in memory only
                // Windows line ends are read as plain ones: a file checked out on Windows carries CRLF, and the text a
                // seat or a typed word hands on must be the same on every system (28h Windows CI, btw's body).
                seats.add(parsed(file, laid(folder, role, Files.readString(file).replace("\r\n", "\n"))));
            } catch (IOException | RuntimeException e) {
                unreadable.add(file.getFileName() + ": " + e.getMessage());
            }
        }
        return new Listing(seats, unreadable);
    }

    /**
     * Read the seats sealed in the bundle that holds {@code owner}, through the framework, so a bundle installed as a jar or as a folder is
     * read the same way and nothing is extracted. Outside a framework there is no bundle to read, which is one unreadable line and no seats.
     *
     * @param owner a class of the bundle whose seats are read
     * @return the seats, sorted by file name
     */
    static Listing sealed(Class<?> owner) {
        Bundle bundle = FrameworkUtil.getBundle(owner);
        if (bundle == null) {
            return new Listing(List.of(), List.of("the engine runs outside an OSGi framework, so it has no sealed seats to read"));
        }
        Enumeration<URL> entries = bundle.findEntries(SEALED_FOLDER, "*.md", false);
        // a list that can be sorted either way: a bundle with no seats folder has none, which is an answer, not a failure
        List<URL> found = entries == null ? new ArrayList<>() : new ArrayList<>(Collections.list(entries));
        found.sort(Comparator.comparing(URL::getPath));
        List<SeatFile> seats = new ArrayList<>();
        List<String> unreadable = new ArrayList<>();
        for (URL entry : found) {
            String fileName = entry.getPath().substring(entry.getPath().lastIndexOf('/') + 1);
            try (InputStream in = entry.openStream()) {
                seats.add(parsed(Path.of(SEALED_FOLDER, fileName), new String(in.readAllBytes(), StandardCharsets.UTF_8)));
            } catch (IOException | RuntimeException e) {
                unreadable.add(SEALED_FOLDER + "/" + fileName + ": " + e.getMessage());
            }
        }
        return new Listing(seats, unreadable);
    }

    /**
     * The seats a sealed source holds: the bundle of a class in production, a folder a test hands in.
     *
     * @param source where the sealed seats are read from
     * @return the seats, sorted by file name
     */
    static Listing sealed(SealedSource source) {
        return source.listing();
    }

    /** One seat file's text, named by its {@code name:} or else its file name. */
    private static SeatFile parsed(Path file, String text) {
        Map<String, String> front = Frontmatter.frontmatter(text);
        String name = Frontmatter.emptyToNull(front.get("name"));
        if (name == null) {
            name = file.getFileName().toString().replaceFirst("\\.md$", "");
        }
        return new SeatFile(name, file, front, Frontmatter.body(text), text);
    }
}
