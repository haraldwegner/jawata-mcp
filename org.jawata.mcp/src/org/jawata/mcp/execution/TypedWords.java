package org.jawata.mcp.execution;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;
import java.util.logging.Logger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The words a person types to start a seat or a skill: the seat files and the skill files, read again on every call, so a file changed on
 * disk is seen on the next call and nothing is held between calls (S2 W1, W5).
 *
 * <p>The seats come first, each by its {@code command:}: a seat file with no {@code command:} is no word, and a {@code typed:} line in a seat
 * file is not read at all; the skills follow, each by its name. A word claimed twice inside one folder stays as {@link SeatPrompts} handles
 * it: the first wins and the log says so. A word claimed by a seat file and by a skill file makes the whole table refused: no word is
 * offered, {@link #text(String)} answers nothing, and {@link #refusal()} says which word it was, because a word that starts one of two things
 * cannot be told apart by the person who typed it.</p>
 *
 * <p>A file of the skills folder may carry the keys {@code kind:} ({@code command}, {@code skill} or {@code template}; {@code skill} when
 * absent), {@code input:} (the question asked when the word is typed with nothing after it) and {@code acts: start} (the word counts only as
 * the first thing of a message). The file {@code _hire.md} there, of kind {@code template}, is the hire template: its first line is the head
 * every order starts with, with the place {@code {words}}, and what follows its blank line is the text of a hire, with the places
 * {@code {seat}} and {@code {message}}. No wording of either is written here.</p>
 */
public final class TypedWords {

    private static final Logger log = Logger.getLogger(TypedWords.class.getName());

    /** The name of the template file in the skills folder that holds the head line and the hire text. */
    private static final String HIRE_TEMPLATE = "_hire";

    /** A slash at the start of the message or after a blank, a word of letters, digits, underscore and hyphen, then a blank or the end. */
    private static final Pattern A_CANDIDATE = Pattern.compile("(?<!\\S)/([\\w-]+)(?!\\S)");

    private final Supplier<Optional<Path>> seatsFolder;
    private final Supplier<Optional<Path>> skillsFolder;

    private TypedWords(Supplier<Optional<Path>> seatsFolder, Supplier<Optional<Path>> skillsFolder) {
        this.seatsFolder = seatsFolder;
        this.skillsFolder = skillsFolder;
    }

    /**
     * @param seatsFolder  where the seat files are now; empty when no folder is set
     * @param skillsFolder where the skill files are now; empty when no folder is set
     * @return the table over the two folders, which reads them again on each call
     */
    public static TypedWords over(Supplier<Optional<Path>> seatsFolder, Supplier<Optional<Path>> skillsFolder) {
        return new TypedWords(seatsFolder, skillsFolder);
    }

    /**
     * One word a person can type to start.
     *
     * @param name        the word without its slash
     * @param description the purpose it was written with
     * @param kind        {@code seat} for a seat, else the file's kind: {@code command} or {@code skill}
     * @param hint        the file's {@code input:} text, or empty
     */
    public record Entry(String name, String description, String kind, String hint) {
    }

    /** What the two folders hold right now, read once for one call. */
    private record Snapshot(List<SeatPrompts.Word> seats, List<SeatPrompts.Word> skills, Optional<String> template) {

        List<Entry> seatEntries() {
            return seats.stream().map(seat -> new Entry(seat.name(), seat.description(), "seat", "")).toList();
        }

        List<Entry> skillEntries() {
            return skills.stream().map(skill -> new Entry(skill.name(), skill.description(), skill.kind(), skill.hint())).toList();
        }

        Optional<SeatPrompts.Word> seatNamed(String word) {
            return seats.stream().filter(seat -> seat.name().equals(word)).findFirst();
        }

        Optional<SeatPrompts.Word> skillNamed(String word) {
            return skills.stream().filter(skill -> skill.name().equals(word)).findFirst();
        }
    }

    private Snapshot snapshot() {
        SeatPrompts seats = new SeatPrompts(seatsFolder);
        SeatPrompts skills = new SeatPrompts(skillsFolder);
        return new Snapshot(seats.words().stream().filter(SeatPrompts.Word::commanded).toList(),
            skills.words().stream().toList(), skills.templateText(HIRE_TEMPLATE));
    }

    /** The typed words, the seats first and then the skills, each group in the order {@link SeatPrompts} gives; empty when the table is refused. */
    public List<Entry> list() {
        Snapshot now = snapshot();
        if (refusedFor(now.seatEntries(), now.skillEntries()).isPresent()) {
            return List.of();
        }
        List<Entry> all = new ArrayList<>(now.seatEntries());
        all.addAll(now.skillEntries());
        return all;
    }

    /**
     * The body of the seat or skill a word starts: the seat's when a seat holds the word as its command, else the skill's. A seat file with no
     * command has no word, so a skill's word such as {@code btw} answers the skill's body and never the seat's of the same name.
     *
     * @param word the word, as a seat's command or a skill's name
     * @return the body, or empty when no seat or skill has the word or the table is refused
     */
    public Optional<String> text(String word) {
        if (refusal().isPresent()) {
            return Optional.empty();
        }
        Snapshot now = snapshot();
        return now.seatNamed(word).map(SeatPrompts.Word::text)
            .or(() -> new SeatPrompts(skillsFolder).text(word));
    }

    /**
     * The reason no typed word is offered, logged at WARNING on each call that finds it.
     *
     * @return one sentence naming the word a seat file and a skill file both claim, or empty when the table is sound
     */
    public Optional<String> refusal() {
        Snapshot now = snapshot();
        return refusedFor(now.seatEntries(), now.skillEntries());
    }

    /** The reason the two groups of words cannot stand together, logged; empty when no word is in both. */
    private static Optional<String> refusedFor(List<Entry> seats, List<Entry> skills) {
        Set<String> skillWords = new HashSet<>();
        skills.forEach(skill -> skillWords.add(skill.name()));
        Optional<String> reason = seats.stream().map(Entry::name).filter(skillWords::contains).findFirst()
            .map(word -> "the word " + word + " is claimed by a seat file and by a skill file, so no typed word is offered");
        reason.ifPresent(sentence -> log.warning(sentence));
        return reason;
    }

    /**
     * The words a message holds, in message order. A word is a slash at the start of the message or after a blank and the letters, digits,
     * underscore and hyphen that follow it up to a blank or the end; a word the table does not know is text. A hire word counts wherever it
     * stands, and only while the hire template is in the skills folder; a word whose file says {@code acts: start} counts only as the first
     * thing of the message, and so does every program word.
     *
     * @param message the message as the person typed it
     * @return the words, none when the table is refused
     */
    public List<TypedWord> read(String message) {
        return read(message, List.of());
    }

    /**
     * The words a message holds, with the words the person's program has of its own.
     *
     * @param message      the message as the person typed it
     * @param programWords the names, without a slash, of the commands the program offers
     * @return the words in message order, none when the table is refused
     * @see #read(String)
     */
    public List<TypedWord> read(String message, Collection<String> programWords) {
        Snapshot now = snapshot();
        if (refusedFor(now.seatEntries(), now.skillEntries()).isPresent()) {
            return List.of();
        }
        int first = 0;
        while (first < message.length() && Character.isWhitespace(message.charAt(first))) {
            first++;
        }
        List<TypedWord> words = new ArrayList<>();
        Matcher candidate = A_CANDIDATE.matcher(message);
        while (candidate.find()) {
            String word = candidate.group(1);
            int offset = candidate.start();
            boolean atStart = offset == first;
            Optional<SeatPrompts.Word> seat = now.seatNamed(word);
            Optional<SeatPrompts.Word> skill = now.skillNamed(word);
            if (seat.isPresent()) {
                if (now.template().isEmpty()) {
                    log.warning(() -> "the word " + word + " is a seat, but the skills folder has no " + HIRE_TEMPLATE + ".md, so it is read as text");
                } else {
                    words.add(new TypedWord(word, "seat", atStart, offset));
                }
            } else if (skill.isPresent()) {
                if (atStart || !skill.get().startOnly()) {
                    words.add(new TypedWord(word, skill.get().kind(), atStart, offset));
                }
            } else if (atStart && programWords.contains(word)) {
                words.add(new TypedWord(word, "program", true, offset));
            }
        }
        return words;
    }

    /**
     * The seats a message named by their hire words.
     *
     * @param words the words {@link #read(String, Collection)} found in the message
     * @return the names of the seat files (not their command words) of the words of kind {@code seat}; empty when there is none
     */
    public Set<String> hiredSeats(List<TypedWord> words) {
        Snapshot now = snapshot();
        Set<String> seats = new LinkedHashSet<>();
        for (TypedWord word : words) {
            if ("seat".equals(word.kind())) {
                now.seatNamed(word.word()).ifPresent(seat -> seats.add(seat.seatName()));
            }
        }
        return seats;
    }

    /**
     * The text the brain is sent for what the person typed. A message with no word, or with a program word, goes as it was. Otherwise it is the
     * head line of the hire template with the words filled in, a blank line, and the part of each word in message order, parts apart by a blank
     * line: for a hire word the hire text with the seat and the message, for a command or skill word its file's body with his text after the
     * word in the place {@code {input}}, or, where the body has none, after {@code ARGUMENTS: }. A seat's own stance never appears in it.
     *
     * @param words   the words {@link #read(String, Collection)} found in the message
     * @param message the message as the person typed it
     * @return the text for the brain
     */
    public String order(List<TypedWord> words, String message) {
        if (words.isEmpty() || words.stream().anyMatch(word -> "program".equals(word.kind()))) {
            return message;
        }
        Snapshot now = snapshot();
        List<String> parts = new ArrayList<>();
        for (TypedWord word : words) {
            if ("seat".equals(word.kind())) {
                Optional<SeatPrompts.Word> seat = now.seatNamed(word.word());
                if (seat.isPresent() && now.template().isPresent()) {
                    parts.add(hireTextOf(now.template().get()).replace("{seat}", seat.get().seatName()).replace("{message}", message));
                }
            } else {
                now.skillNamed(word.word()).ifPresent(skill -> parts.add(partOf(skill.text(), textAfter(words, word, message))));
            }
        }
        if (parts.isEmpty()) {
            return message;
        }
        String body = String.join("\n\n", parts);
        return now.template().map(template -> headLineOf(template, words) + "\n\n" + body).orElse(body);
    }

    /**
     * The question to ask instead of running his words: the {@code input:} text of the first command or skill word whose file declares one and
     * which has nothing typed after it.
     *
     * @param words   the words {@link #read(String, Collection)} found in the message
     * @param message the message as the person typed it
     * @return the question, verbatim from the file, or empty when no word lacks its input
     */
    public Optional<String> missingInput(List<TypedWord> words, String message) {
        Snapshot now = snapshot();
        for (TypedWord word : words) {
            if ("seat".equals(word.kind()) || "program".equals(word.kind())) {
                continue;
            }
            Optional<String> hint = now.skillNamed(word.word()).map(SeatPrompts.Word::hint).filter(question -> !question.isBlank());
            if (hint.isPresent() && textAfter(words, word, message).isBlank()) {
                return hint;
            }
        }
        return Optional.empty();
    }

    /** What he typed after the word, up to the next word or the end of the message, stripped. */
    private static String textAfter(List<TypedWord> words, TypedWord word, String message) {
        int from = Math.min(message.length(), word.offset() + 1 + word.word().length());
        int index = words.indexOf(word);
        int to = index + 1 < words.size() ? Math.max(from, words.get(index + 1).offset()) : message.length();
        return message.substring(from, to).strip();
    }

    /** A command or skill word's part: its body with his text in the place {@code {input}}, or after ARGUMENTS when the body has none. */
    private static String partOf(String body, String input) {
        if (body.contains("{input}")) {
            return body.replace("{input}", input);
        }
        return input.isBlank() ? body : body + "\n\nARGUMENTS: " + input;
    }

    /** The template's first line with the typed words, each with its slash, in the place {@code {words}}. */
    private static String headLineOf(String template, List<TypedWord> words) {
        int end = template.indexOf('\n');
        String head = end < 0 ? template : template.substring(0, end);
        return head.replace("{words}", String.join(", ", words.stream().map(word -> "/" + word.word()).toList()));
    }

    /** What the template holds below its head line and the blank line after it: the text of a hire. */
    private static String hireTextOf(String template) {
        int end = template.indexOf('\n');
        return end < 0 ? "" : template.substring(end + 1).strip();
    }
}
