package org.jawata.mcp.execution;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The typed-word table over the seat folder and the skill folder: what it lists, what a typed word answers, and when it refuses. */
class TypedWordsTest {

    private static void seat(Path folder, String file, String name, String command, boolean typed, String body) throws Exception {
        StringBuilder text = new StringBuilder("---\nname: " + name + "\n");
        if (!command.isEmpty()) {
            text.append("command: ").append(command).append("\n");
        }
        if (!typed) {
            text.append("typed: false\n");
        }
        text.append("purpose: Purpose of ").append(name).append(".\n---\n\n").append(body).append("\n");
        Files.writeString(folder.resolve(file), text.toString(), StandardCharsets.UTF_8);
    }

    private static void skill(Path folder, String name, String body) throws Exception {
        Files.writeString(folder.resolve(name + ".md"),
            "---\nname: " + name + "\npurpose: Purpose of " + name + ".\n---\n\n" + body + "\n", StandardCharsets.UTF_8);
    }

    @Test
    void theTypedSeatsComeFirstThenTheSkillsAndTheSeatSwitchedOffIsNotListed(@TempDir Path dir) throws Exception {
        Path seats = Files.createDirectory(dir.resolve("seats"));
        Path skills = Files.createDirectory(dir.resolve("skills"));
        seat(seats, "architect.md", "architect", "refactor", true, "You are the architect seat.");
        seat(seats, "main.md", "main", "", true, "You are the main seat.");
        seat(seats, "tester.md", "tester", "", false, "You are the tester seat.");
        skill(skills, "brainstorm", "The brainstorm text.");
        skill(skills, "memorize", "The memorize text.");

        List<TypedWords.Entry> list = TypedWords.over(() -> Optional.of(seats), () -> Optional.of(skills)).list();

        // 2f-arch-6b: a seat file with no command: is no word, so main and tester are not listed; only architect (which has a command) is a seat word.
        List<TypedWords.Entry> seatEntries = list.stream().filter(entry -> "seat".equals(entry.kind())).toList();
        List<TypedWords.Entry> skillEntries = list.stream().filter(entry -> "skill".equals(entry.kind())).toList();
        assertEquals(list, List.of(seatEntries.get(0), skillEntries.get(0), skillEntries.get(1)),
            "the seats come first, then the skills");
        assertEquals(1, seatEntries.size(), "one seat is listed: the one whose file declares a command");
        assertEquals(List.of("refactor"), seatEntries.stream().map(TypedWords.Entry::name).toList(),
            "a seat is named by its command");
        assertFalse(list.stream().anyMatch(entry -> "main".equals(entry.name())), "the seat with no command is not listed");
        assertEquals("Purpose of architect.", seatEntries.get(0).description(), "the purpose is the description");
        assertEquals(List.of("brainstorm", "memorize"), skillEntries.stream().map(TypedWords.Entry::name).toList(), "the skills by name");
        assertFalse(list.stream().anyMatch(entry -> "tester".equals(entry.name())), "the typed-false seat is not listed");
    }

    @Test
    void aTypedWordAnswersTheBodyOfItsSeatOrSkillAndAnUnknownWordAnswersNothing(@TempDir Path dir) throws Exception {
        Path seats = Files.createDirectory(dir.resolve("seats"));
        Path skills = Files.createDirectory(dir.resolve("skills"));
        seat(seats, "architect.md", "architect", "refactor", true, "You are the architect seat.");
        seat(seats, "tester.md", "tester", "", false, "You are the tester seat.");
        skill(skills, "brainstorm", "The brainstorm text.");
        TypedWords words = TypedWords.over(() -> Optional.of(seats), () -> Optional.of(skills));

        assertEquals("You are the architect seat.", words.text("refactor").orElseThrow(), "a seat word answers the seat's body");
        assertEquals("The brainstorm text.", words.text("brainstorm").orElseThrow(), "a skill word answers the skill's body");
        // 2f-arch-6b: tester has no command:, so it is no word and its name answers nothing; the old typed: false line is not read.
        assertEquals(Optional.empty(), words.text("tester"), "a seat with no command answers nothing");
        assertEquals(Optional.empty(), words.text("nosuchword"), "an unknown word answers nothing");
    }

    @Test
    void withBothFoldersEmptyTheListAndEveryWordAndTheRefusalAreEmpty(@TempDir Path dir) {
        TypedWords words = TypedWords.over(Optional::empty, Optional::empty);

        assertTrue(words.list().isEmpty(), "no entries");
        assertEquals(Optional.empty(), words.text("anything"), "no word answers");
        assertEquals(Optional.empty(), words.refusal(), "no refusal");
    }

    @Test
    void aWordClaimedBySeatAndSkillRefusesTheWholeTable(@TempDir Path dir) throws Exception {
        Path seats = Files.createDirectory(dir.resolve("seats"));
        Path skills = Files.createDirectory(dir.resolve("skills"));
        seat(seats, "sprint.md", "sprint-seat", "sprint", true, "You are the sprint seat.");
        skill(skills, "sprint", "The sprint text.");
        TypedWords words = TypedWords.over(() -> Optional.of(seats), () -> Optional.of(skills));

        assertTrue(words.list().isEmpty(), "the list is empty when a word is claimed twice");
        assertEquals(Optional.empty(), words.text("sprint"), "the claimed word answers nothing");
        assertTrue(words.refusal().orElseThrow().contains("sprint"), "the refusal names the claimed word");
    }

    @Test
    void aSeatFileWrittenAfterTheTableWasBuiltAppearsInTheNextList(@TempDir Path dir) throws Exception {
        Path seats = Files.createDirectory(dir.resolve("seats"));
        Path skills = Files.createDirectory(dir.resolve("skills"));
        TypedWords words = TypedWords.over(() -> Optional.of(seats), () -> Optional.of(skills));
        assertTrue(words.list().isEmpty(), "nothing before the file exists");

        seat(seats, "report.md", "report", "report", true, "You are the report seat.");

        assertEquals(List.of("report"), words.list().stream().map(TypedWords.Entry::name).toList(),
            "the file written after the table was built is seen on the next call");
    }

    @Test
    void aSeatWithACommandAndAnOldTypedFalseLineIsAWordAndASeatWithoutCommandIsNone(@TempDir Path dir) throws Exception {
        // 2f-arch-6b: the old typed: false line is not read; a command makes the word, and a seat without a command is no word.
        Path seats = Files.createDirectory(dir.resolve("seats"));
        Path skills = Files.createDirectory(dir.resolve("skills"));
        seat(seats, "observer.md", "observer", "watch", false, "You watch.");
        seat(seats, "bare.md", "bare", "", true, "You are bare.");
        TypedWords words = TypedWords.over(() -> Optional.of(seats), () -> Optional.of(skills));

        assertEquals(List.of("watch"), words.list().stream().map(TypedWords.Entry::name).toList(),
            "the seat with a command is a word despite its typed: false line; the seat without one is not");
        assertEquals(Optional.of("You watch."), words.text("watch"), "the word answers the seat's body");
        assertEquals(Optional.empty(), words.text("bare"), "a seat without a command answers nothing");
    }
}
