package org.jawata.mcp.execution;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The read side of the typed-word table (S2 W5): which words a message holds, the order text the brain is sent for them, and the question a
 * word that needs input is answered with. The fixtures are written like those of {@link TypedWordsTest}; the wording of the head line and
 * of the hire text is the fixture's {@code _hire.md}, because none of it is written in Java.
 */
class TypedWordsReadTest {

    private static final String MARKER = "SEAT-STANCE-MARKER-7731";

    private static void write(Path folder, String file, String text) throws Exception {
        Files.writeString(folder.resolve(file), text, StandardCharsets.UTF_8);
    }

    /** A seats folder with the seat debugger (command debug) and a skills folder with the template, two commands, an act-at-start command and a skill. */
    private static TypedWords table(Path dir, boolean withTemplate) throws Exception {
        Path seats = Files.createDirectory(dir.resolve("seats"));
        Path skills = Files.createDirectory(dir.resolve("skills"));
        write(seats, "debugger.md", "---\nname: debugger\ncommand: debug\npurpose: Finds the fault.\n---\n\nYou are the debugger. " + MARKER + "\n");
        if (withTemplate) {
            write(skills, "_hire.md", "---\nname: _hire\nkind: template\n---\n\nHe typed {words} and it is his order.\n\n"
                + "Hire a fresh {seat} with this task: {message}\n");
        }
        write(skills, "refactor.md", "---\nname: refactor\nkind: command\ninput: What should I refactor?\npurpose: Refactors.\n---\n\nREFACTOR PART: {input}\n");
        write(skills, "cover.md", "---\nname: cover\nkind: command\npurpose: Covers.\n---\n\nCOVER PART: {input}\n");
        write(skills, "autocontinue.md", "---\nname: autocontinue\nkind: command\nacts: start\npurpose: Lets the team go on.\n---\n\nTurn the team on.\n");
        write(skills, "sprint.md", "---\nname: sprint\npurpose: Runs the pipeline.\n---\n\nThe sprint text.\n");
        return TypedWords.over(() -> Optional.of(seats), () -> Optional.of(skills));
    }

    @Test
    void aPathOrAnUnknownWordIsNoWord(@TempDir Path dir) throws Exception {
        TypedWords words = table(dir, true);

        assertTrue(words.read("skill/seat/command").isEmpty(), "slashes inside a word are no candidate");
        assertTrue(words.read("/home/x").isEmpty(), "a path is no candidate");
        assertTrue(words.read("/nonsense").isEmpty(), "a word the table does not know is text");
    }

    @Test
    void aProgramWordCountsOnlyAtTheStartOfTheMessage(@TempDir Path dir) throws Exception {
        TypedWords words = table(dir, true);

        assertTrue(words.read("ok /compact", Set.of("compact")).isEmpty(), "in the middle of a message a program word is text");
        List<TypedWord> read = words.read("/compact", Set.of("compact"));
        assertEquals(1, read.size(), "at the start it is one word");
        assertEquals("program", read.get(0).kind());
        assertTrue(read.get(0).atStart(), "it is at the start");
        assertEquals("compact", read.get(0).word());
    }

    @Test
    void aWordWhoseFileActsAtTheStartCountsOnlyThere(@TempDir Path dir) throws Exception {
        TypedWords words = table(dir, true);

        assertTrue(words.read("ok /autocontinue").isEmpty(), "acts: start in the middle is text");
        List<TypedWord> read = words.read("  /autocontinue", Set.of());
        assertEquals(List.of("command"), read.stream().map(TypedWord::kind).toList(), "at the start it is a command word");
        assertTrue(read.get(0).atStart());
    }

    @Test
    void aHireWordCountsAlsoInTheMiddleOfASentence(@TempDir Path dir) throws Exception {
        TypedWords words = table(dir, true);
        String message = "fix this /debug please";

        List<TypedWord> read = words.read(message);

        assertEquals(1, read.size());
        assertEquals("seat", read.get(0).kind());
        assertEquals("debug", read.get(0).word());
        assertEquals(message.indexOf("/debug"), read.get(0).offset(), "the offset is the place of the slash");
        assertTrue(read.get(0).offset() > 0);
        assertFalse(read.get(0).atStart(), "it is not at the start");
    }

    @Test
    void twoWordsComeInMessageOrderWithTheirOffsets(@TempDir Path dir) throws Exception {
        TypedWords words = table(dir, true);
        String message = "/refactor x /cover y";

        List<TypedWord> read = words.read(message);

        assertEquals(List.of("refactor", "cover"), read.stream().map(TypedWord::word).toList());
        assertEquals(List.of(0, message.indexOf("/cover")), read.stream().map(TypedWord::offset).toList());
    }

    @Test
    void aRefusedTableReadsNoWord(@TempDir Path dir) throws Exception {
        Path seats = Files.createDirectory(dir.resolve("seats"));
        Path skills = Files.createDirectory(dir.resolve("skills"));
        write(seats, "a.md", "---\nname: a\ncommand: refactor\n---\n\nThe a seat.\n");
        write(skills, "refactor.md", "---\nname: refactor\nkind: command\n---\n\nREFACTOR\n");

        assertTrue(TypedWords.over(() -> Optional.of(seats), () -> Optional.of(skills)).read("/refactor x").isEmpty());
    }

    @Test
    void withoutTheHireTemplateAHireWordIsNoWordButStaysListed(@TempDir Path dir) throws Exception {
        TypedWords words = table(dir, false);

        assertTrue(words.read("fix this /debug please").isEmpty(), "no template, no hire word");
        assertTrue(words.list().stream().anyMatch(entry -> "debug".equals(entry.name())), "the hire word is still listed");
        assertEquals(1, words.read("/refactor x").size(), "a command word is still a word");
    }

    @Test
    void theTemplateIsNeverListedAndNeverAWord(@TempDir Path dir) throws Exception {
        TypedWords words = table(dir, true);

        assertFalse(words.list().stream().anyMatch(entry -> "_hire".equals(entry.name())), "the template is not listed");
        assertTrue(words.read("/_hire").isEmpty(), "the template is not a word");
    }

    @Test
    void anOrderForNoWordOrForAProgramWordIsTheMessageAsGiven(@TempDir Path dir) throws Exception {
        TypedWords words = table(dir, true);

        assertEquals("hello /nonsense", words.order(List.of(), "hello /nonsense"));
        String message = "/compact now";
        assertEquals(message, words.order(words.read(message, Set.of("compact")), message), "a program word leaves the message alone");
    }

    @Test
    void everyOrderStartsWithTheHeadLineOfTheTemplate(@TempDir Path dir) throws Exception {
        TypedWords words = table(dir, true);

        String command = "/refactor x";
        assertEquals("He typed /refactor and it is his order.", words.order(words.read(command), command).lines().findFirst().orElseThrow());
        String hire = "fix this /debug please";
        assertEquals("He typed /debug and it is his order.", words.order(words.read(hire), hire).lines().findFirst().orElseThrow());
        String two = "/refactor x /cover y";
        assertEquals("He typed /refactor, /cover and it is his order.", words.order(words.read(two), two).lines().findFirst().orElseThrow());
    }

    @Test
    void aHirePartNamesTheSeatAndTheWholeMessageAndNeverTheSeatsStance(@TempDir Path dir) throws Exception {
        TypedWords words = table(dir, true);
        String message = "fix this /debug please";

        String order = words.order(words.read(message), message);

        assertTrue(order.contains("Hire a fresh debugger with this task: " + message), order);
        assertFalse(order.contains(MARKER), "the seat's stance does not reach the order: " + order);
    }

    @Test
    void aCommandBodyGetsHisTextAndASkillBodyGetsArguments(@TempDir Path dir) throws Exception {
        TypedWords words = table(dir, true);

        String command = "/refactor the parser";
        assertTrue(words.order(words.read(command), command).contains("REFACTOR PART: the parser"), "{input} is his text");
        String skill = "/sprint the plan";
        String order = words.order(words.read(skill), skill);
        assertTrue(order.contains("The sprint text."), order);
        assertTrue(order.endsWith("\n\nARGUMENTS: the plan"), order);
    }

    @Test
    void twoWordsRunInOrderEachWithItsOwnText(@TempDir Path dir) throws Exception {
        TypedWords words = table(dir, true);
        String message = "/refactor x /cover y";

        String order = words.order(words.read(message), message);

        int refactor = order.indexOf("REFACTOR PART: x");
        int cover = order.indexOf("COVER PART: y");
        assertTrue(refactor >= 0 && cover > refactor, "the refactor part with x comes before the cover part with y: " + order);
    }

    @Test
    void aWordThatNeedsInputAndHasNoneIsAnsweredWithItsQuestion(@TempDir Path dir) throws Exception {
        TypedWords words = table(dir, true);

        assertEquals(Optional.of("What should I refactor?"), words.missingInput(words.read("/refactor"), "/refactor"));
        assertEquals(Optional.empty(), words.missingInput(words.read("/refactor x"), "/refactor x"));
        assertEquals(Optional.empty(), words.missingInput(words.read("/cover"), "/cover"), "a word whose file declares no input asks nothing");
    }

    @Test
    void theSeatsAMessageHiresAreTheSeatFilesNamesAndACommandWordHiresNone(@TempDir Path dir) throws Exception {
        TypedWords words = table(dir, true);

        assertEquals(Set.of("debugger"), words.hiredSeats(words.read("fix this /debug please")), "the seat file's name, not its command word");
        assertEquals(Set.of(), words.hiredSeats(words.read("/cover the parser")), "a command word hires no seat");
        assertEquals(Set.of(), words.hiredSeats(words.read("a plain message")), "no word, no seat");
    }

    @Test
    void theListCarriesTheHintAndTheKindOfTheFile(@TempDir Path dir) throws Exception {
        List<TypedWords.Entry> list = table(dir, true).list();

        TypedWords.Entry refactor = list.stream().filter(entry -> "refactor".equals(entry.name())).findFirst().orElseThrow();
        assertEquals("What should I refactor?", refactor.hint());
        assertEquals("command", refactor.kind());
        TypedWords.Entry sprint = list.stream().filter(entry -> "sprint".equals(entry.name())).findFirst().orElseThrow();
        assertEquals("", sprint.hint(), "a file without input has no hint");
        assertEquals("skill", sprint.kind(), "a file without kind is a skill");
        assertEquals("seat", list.stream().filter(entry -> "debug".equals(entry.name())).findFirst().orElseThrow().kind());
    }
}
