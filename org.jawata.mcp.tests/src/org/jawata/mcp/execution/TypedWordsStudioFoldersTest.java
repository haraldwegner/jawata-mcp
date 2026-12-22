package org.jawata.mcp.execution;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The typed-word table read over the studio's REAL seat and command folders, named by the system property {@code jawata.studio}. A missing
 * property or folder fails the test; nothing here is skipped.
 */
class TypedWordsStudioFoldersTest {

    private static Path studio() {
        String named = System.getProperty("jawata.studio");
        if (named == null || named.isBlank()) {
            fail("the system property jawata.studio is not set: name the studio checkout, which must hold a seats folder and a commands folder");
        }
        Path root = Path.of(named);
        Path seats = root.resolve("seats");
        Path commands = root.resolve("commands");
        if (!Files.isDirectory(seats) || !Files.isDirectory(commands)) {
            fail("the studio checkout named by jawata.studio (" + root + ") must hold a seats folder and a commands folder");
        }
        return root;
    }

    private static TypedWords tableOverRealFolders() {
        Path root = studio();
        return TypedWords.over(() -> Optional.of(root.resolve("seats")), () -> Optional.of(root.resolve("commands")));
    }

    private static String read(Path file) {
        try {
            return Files.readString(file, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new AssertionError("cannot read " + file, e);
        }
    }

    /** The frontmatter of a file as key to value, the lines between its first two lines of three dashes. */
    private static Map<String, String> frontmatter(String text) {
        Map<String, String> keys = new HashMap<>();
        List<String> lines = text.lines().toList();
        if (lines.isEmpty() || !lines.get(0).strip().equals("---")) {
            return keys;
        }
        for (int i = 1; i < lines.size() && !lines.get(i).strip().equals("---"); i++) {
            int colon = lines.get(i).indexOf(':');
            if (colon > 0) {
                String value = lines.get(i).substring(colon + 1).strip();
                if (value.length() >= 2 && value.startsWith("\"") && value.endsWith("\"")) {
                    value = value.substring(1, value.length() - 1);
                }
                keys.put(lines.get(i).substring(0, colon).strip(), value);
            }
        }
        return keys;
    }

    /** The body of a file: what follows the closing line of three dashes of its frontmatter, stripped. */
    private static String body(String text) {
        List<String> lines = text.lines().toList();
        int close = -1;
        for (int i = 1; i < lines.size(); i++) {
            if (lines.get(i).strip().equals("---")) {
                close = i;
                break;
            }
        }
        if (close < 0) {
            return text.strip();
        }
        return String.join("\n", lines.subList(close + 1, lines.size())).strip();
    }

    @Test
    @DisplayName("the whole word table of the studio's real folders is accepted: no refusal, and some words")
    void theWholeWordTableOfTheStudiosRealFoldersIsAccepted() {
        TypedWords table = tableOverRealFolders();
        assertEquals(Optional.empty(), table.refusal(), "the table is refused");
        assertFalse(table.list().isEmpty(), "the table holds no words");
    }

    @Test
    @DisplayName("btw is the command, held once, and its text is the command's body and not the seat's")
    void btwIsTheCommandAndNotTheSeat() throws IOException {
        Path root = studio();
        TypedWords table = tableOverRealFolders();
        List<TypedWords.Entry> btw = table.list().stream().filter(e -> e.name().equals("btw")).toList();
        assertEquals(1, btw.size(), "the word btw is held once");
        assertEquals("command", btw.get(0).kind(), "btw is a command");
        String commandBody = body(read(root.resolve("commands").resolve("btw.md")));
        assertEquals(Optional.of(commandBody), table.text("btw"));
    }

    @Test
    @DisplayName("a seat file with no command gives no word; a seat file with a command is the word its command names")
    void aSeatFileWithoutCommandGivesNoWord() {
        Path seats = studio().resolve("seats");
        List<Path> files;
        try (Stream<Path> listed = Files.list(seats)) {
            files = listed.filter(p -> p.getFileName().toString().endsWith(".md")).sorted().collect(Collectors.toList());
        } catch (IOException e) {
            throw new AssertionError("cannot list " + seats, e);
        }
        List<String> withCommand = new ArrayList<>();
        List<String> withoutCommand = new ArrayList<>();
        for (Path file : files) {
            Map<String, String> keys = frontmatter(read(file));
            String command = keys.getOrDefault("command", "").strip();
            String name = keys.getOrDefault("name", "");
            if (command.isEmpty()) {
                withoutCommand.add(name);
            } else {
                withCommand.add(command);
            }
        }
        assertFalse(withCommand.isEmpty(), "no seat file in " + seats + " has a command: line, so this test would prove nothing");
        assertFalse(withoutCommand.isEmpty(), "every seat file in " + seats + " has a command: line, so this test would prove nothing");

        List<String> seatWords = tableOverRealFolders().list().stream()
            .filter(e -> e.kind().equals("seat")).map(TypedWords.Entry::name).toList();
        for (String name : withoutCommand) {
            assertFalse(seatWords.contains(name), "the seat " + name + " has no command: and must give no word, but the table names it");
        }
        for (String command : withCommand) {
            assertTrue(seatWords.contains(command), "the seat command " + command + " must be a word, and the table does not name it");
        }
    }
}
