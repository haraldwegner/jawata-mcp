package org.jawata.mcp.execution;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;
import java.util.logging.Logger;

import org.jawata.mcp.engine.PromptSource;

/**
 * The seat files of one folder, served as MCP prompts (Sprint 28h, S14, D21).
 *
 * <p>A host that lists prompts shows each seat the person has not switched off, so a seat added to jawata appears in a host with no change
 * to the host, and the per-client command files stay the fallback for the clients that do not list prompts. The folder is the one the
 * scheduler reads ({@link ScheduledHires#SEATS_SETTING}) and it is read through the same reader ({@link SeatFiles}); the folder is asked
 * for and read again on every call, so a seat switched off ({@code enabled: false}) or written since the last call is seen at once.</p>
 *
 * <p>The prompt's name is the seat's {@code command:} when its file declares one, because that is the word a person types in a client that
 * has the seat as a command, and the seat's name otherwise. The title always carries the seat's name, so a person who knows the seat by
 * either word finds it. The text is the seat's stance, everything below its frontmatter.</p>
 */
public final class SeatPrompts implements PromptSource {

    private static final Logger log = Logger.getLogger(SeatPrompts.class.getName());

    private final Supplier<Optional<Path>> folder;

    /**
     * @param folder where the seat files are now; empty when no folder is set, which offers no prompt
     */
    public SeatPrompts(Supplier<Optional<Path>> folder) {
        this.folder = folder;
    }

    @Override
    public List<Prompt> list() {
        List<Prompt> prompts = new ArrayList<>();
        for (Offered offered : offered().values()) {
            prompts.add(offered.prompt());
        }
        return prompts;
    }

    @Override
    public Optional<String> text(String name) {
        Offered found = offered().get(name);
        return found == null ? Optional.empty() : Optional.of(found.text());
    }

    /** The brain a seat's own file names, when it names one (D53 (j)). */
    public Optional<String> brainNamedBy(String seatName) {
        return namedBy(seatName, "brain");
    }

    /** The model a seat's own file names beside its brain, when it names one (D56 (f)): the default the person set in the studio's Seats view. */
    public Optional<String> modelNamedBy(String seatName) {
        return namedBy(seatName, "model");
    }

    /**
     * The compaction size chosen for a conversation seat on the Seats page, in tokens (28h-bugfixes D3): its {@code replace_at} line as the
     * settings file lays it over the seat's text; zero when none is chosen or it is none, and then the conversation is started without one.
     */
    public long compactionSizeOf(String seatName) {
        return namedBy(seatName, "replace_at").map(SeatHire::replaceAtOf).orElse(0L);
    }

    private Optional<String> namedBy(String seatName, String key) {
        return folder.get().flatMap(where -> SeatFiles.read(where).seats().stream().filter(seat -> seatName.equals(seat.name())).findFirst())
            .map(seat -> seat.front().get(key)).filter(value -> value != null && !value.isBlank()).map(String::strip);
    }

    /** The seats a person starts by typing their word (D53 (d)): those whose file does not say {@code typed: false}. */
    public List<Prompt> typedByAPerson() {
        List<Prompt> prompts = new ArrayList<>();
        for (Offered offered : offered().values()) {
            if (offered.typed()) {
                prompts.add(offered.prompt());
            }
        }
        return prompts;
    }

    /**
     * A file on offer with what the typed-word table reads of it (S2 W5): its word, the seat's own name, its purpose, its kind, the hint its
     * {@code input:} gives, whether its {@code acts:} says it acts only at the start of a message, whether a person types it, and its text.
     *
     * @param name      the word: the seat's {@code command:}, or the file's name
     * @param seatName  the seat's name, which a hire of the seat is made by
     * @param kind      {@code command} when the file's {@code kind:} says so, else {@code skill}
     * @param hint      the file's {@code input:}, or empty
     * @param startOnly the file's {@code acts:} is {@code start}
     * @param typed     the file does not say {@code typed: false}
     */
    public record Word(String name, String seatName, String description, String kind, String hint, boolean startOnly, boolean typed, String text) {
    }

    /** A seat that is on offer: what the list shows of it, what a get returns, and whether a person starts it by typing. */
    private record Offered(Prompt prompt, String text, boolean typed, String seatName, String kind, String hint, boolean startOnly) {
    }

    /** What the file's frontmatter says under the key, stripped; empty when it says nothing. */
    private static String valueOf(SeatFiles.SeatFile seat, String key) {
        String value = seat.front().get(key);
        return value == null ? "" : value.strip();
    }

    /** Whether the file says {@code kind: template}: a template is read by name for what it holds and is never on offer as a prompt. */
    private static boolean isTemplate(SeatFiles.SeatFile seat) {
        String kind = seat.front().get("kind");
        return kind != null && "template".equals(kind.strip());
    }

    /** Every file on offer, those a person types and those the file switches off, with the keys the typed-word table reads (S2 W5). */
    public List<Word> words() {
        List<Word> words = new ArrayList<>();
        for (Offered offered : offered().values()) {
            words.add(new Word(offered.prompt().name(), offered.seatName(), offered.prompt().description(), offered.kind(), offered.hint(),
                offered.startOnly(), offered.typed(), offered.text()));
        }
        return words;
    }

    /**
     * The body of the template file of this name, the file whose {@code kind:} is {@code template}; a template is never a word.
     *
     * @param name the template's name
     * @return its body, stripped, or empty when no such file is in the folder
     */
    public Optional<String> templateText(String name) {
        return folder.get().flatMap(where -> SeatFiles.read(where).seats().stream()
            .filter(seat -> isTemplate(seat) && name.equals(seat.name())).findFirst()).map(seat -> seat.body().strip());
    }

    /** The seats on offer now, by prompt name, in the order of their files. A name two seats claim goes to the first, and the log says so. */
    private Map<String, Offered> offered() {
        Map<String, Offered> offered = new LinkedHashMap<>();
        Optional<Path> where = folder.get();
        if (where.isEmpty()) {
            return offered;
        }
        SeatFiles.Listing listing = SeatFiles.read(where.get());
        for (String line : listing.unreadable()) {
            log.warning(() -> "a seat file could not be read, so it is NOT offered as a prompt: " + line);
        }
        for (SeatFiles.SeatFile seat : listing.seats()) {
            try {
                if (!Frontmatter.readSwitch("enabled", seat.front().get("enabled"), true)) {
                    continue;
                }
            } catch (RuntimeException e) {
                log.warning(() -> seat.file().getFileName() + ": " + e.getMessage() + ", so it is NOT offered as a prompt");
                continue;
            }
            if (isTemplate(seat)) {
                continue;
            }
            String stance = seat.body().strip();
            if (stance.isEmpty()) {
                log.warning(() -> seat.file().getFileName() + " has no text below its frontmatter, so it is NOT offered as a prompt");
                continue;
            }
            String command = Frontmatter.emptyToNull(seat.front().get("command"));
            String name = command == null ? seat.name() : command;
            String title = command == null ? seat.name() : seat.name() + " (/" + command + ")";
            String purpose = Frontmatter.emptyToNull(seat.front().get("purpose"));
            String kind = "command".equals(valueOf(seat, "kind")) ? "command" : "skill";
            Offered prompt = new Offered(new Prompt(name, title, purpose == null ? "" : purpose), stance, Frontmatter.readSwitch("typed", seat.front().get("typed"), true),
                seat.name(), kind, valueOf(seat, "input"), "start".equals(valueOf(seat, "acts")));
            if (offered.putIfAbsent(name, prompt) != null) {
                log.warning(() -> seat.file().getFileName() + " claims the prompt name '" + name + "' that another seat already has, so it is NOT offered");
            }
        }
        return offered;
    }
}
