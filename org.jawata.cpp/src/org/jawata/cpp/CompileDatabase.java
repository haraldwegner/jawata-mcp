package org.jawata.cpp;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.List;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/** The units of a compile_commands.json: one per entry, resolved against its directory, each named once. */
final class CompileDatabase {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final List<Path> units;

    private CompileDatabase(List<Path> units) {
        this.units = units;
    }

    /** Reads the database; refuses with a sentence when the file is missing, not a JSON array, or an entry has no file. */
    static CompileDatabase read(Path databaseFile) {
        Path absolute = databaseFile.toAbsolutePath();
        if (!Files.isRegularFile(databaseFile)) {
            throw new IllegalStateException("No compile database at " + absolute + ".");
        }
        JsonNode root;
        try {
            root = MAPPER.readTree(Files.readString(databaseFile));
        } catch (IOException e) {
            throw new IllegalStateException(notAnArray(absolute), e);
        }
        if (root == null || !root.isArray()) {
            throw new IllegalStateException(notAnArray(absolute));
        }
        LinkedHashSet<Path> units = new LinkedHashSet<>();
        for (int index = 0; index < root.size(); index++) {
            JsonNode entry = root.get(index);
            JsonNode file = entry.get("file");
            if (file == null || !file.isTextual()) {
                throw new IllegalStateException("Entry " + index + " of " + absolute + " has no file.");
            }
            Path unit = Path.of(file.asText());
            if (!unit.isAbsolute()) {
                JsonNode directory = entry.get("directory");
                Path base = directory != null && directory.isTextual()
                    ? Path.of(directory.asText()) : absolute.getParent();
                unit = base.resolve(unit);
            }
            units.add(unit.toAbsolutePath().normalize());
        }
        return new CompileDatabase(List.copyOf(units));
    }

    /** The units in the order of the file, each once. */
    List<Path> units() {
        return units;
    }

    private static String notAnArray(Path absolute) {
        return absolute + " is not a compile database: it must be a JSON array of entries.";
    }
}
