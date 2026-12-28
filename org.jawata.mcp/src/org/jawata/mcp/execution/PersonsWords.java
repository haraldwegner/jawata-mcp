package org.jawata.mcp.execution;

import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * What the person last typed, kept by the key the principal brain presents on its tool calls (Sprint 28h, D57 (j)). A step that is the person's
 * own decision, a release above all, is taken only when his own message asks for it: the release tool reads here whether the message that
 * started the principal's turn says "release", and an agent's words, a hire's report or a seat's text never reach this record, because only the
 * agent face's prompt from the host writes it.
 */
public final class PersonsWords {

    private static final Map<String, String> LAST = new ConcurrentHashMap<>();
    /** The seats the last message of a key named by their hire words. */
    private static final Map<String, Set<String>> HIRE_SEATS = new ConcurrentHashMap<>();

    /** The tag an order names: the first token after \"/release\" or \"release\" that has the shape of a version tag. */
    private static final Pattern TAG_AFTER_ORDER = Pattern.compile(
        "^\\s*(?:/release|(?:please\\s+)?release(?:\\s+it)?(?:\\s+now)?)\\s+(v?\\d[\\w.\\-]*)", Pattern.CASE_INSENSITIVE);

    /**
     * The order itself, and nothing that only mentions it: his typed command "/release" (with a tag or notes after it), or the bare word alone,
     * with at most "please", "it" or "now" about it, in any case. "do not release yet", "release notes look wrong" and "is it ready to release?"
     * mention a release and do not order one, and a release publishes, so a sentence is never read for the word (architect finding 21).
     */
    private static final Pattern RELEASE = Pattern.compile("^\\s*(?:/release(?:\\s.*)?|(?:please\\s+)?release(?:\\s+it)?(?:\\s+now)?(?:\\s+v?\\d[\\w.\\-]*)?)\\s*[.!]?\\s*$", Pattern.DOTALL);

    /** The person's go on, the whole message and nothing else in it: shaped like {@link #RELEASE}, with the two words in place of the release order. */
    private static final Pattern GO_ON = Pattern.compile("^\\s*go\\s+on\\s*[.!]?\\s*$", Pattern.DOTALL);

    /**
     * His typed override, the whole trimmed message and case-sensitive: /override, a sprint, then spec, plan, plan with a phase, or checkpoint with
     * its stage. Groups: 1 sprint, 2 spec, 3 plan, 4 the phase of plan, 5 checkpoint, 6 the stage of checkpoint.
     */
    private static final Pattern OVERRIDE = Pattern.compile("/override\\s+(\\S+)\\s+(?:(spec)|(plan)(?:\\s+(\\S+))?|(checkpoint)\\s+(\\S+))");

    private PersonsWords() {
    }

    /** Records the message the person typed to the conversation whose principal brain presents this key. */
    public static void said(String brainKey, String text) {
        said(brainKey, text, Set.of());
    }

    /**
     * Records the message as {@link #said(String, String)} does, and the seats it named by their hire words, replacing the set of the message
     * before; those seats are his permission for those hires in Single (S2 W6).
     */
    public static void said(String brainKey, String text, Set<String> hireSeats) {
        if (brainKey != null && !brainKey.isBlank() && text != null) {
            LAST.put(brainKey, text);
            HIRE_SEATS.put(brainKey, hireSeats == null ? Set.of() : Set.copyOf(hireSeats));
        }
    }

    /** The seats the last message named by their hire words; an empty set, never null, for a key that recorded none or is not known. */
    public static Set<String> hireSeatsOf(String brainKey) {
        return brainKey == null ? Set.of() : HIRE_SEATS.getOrDefault(brainKey, Set.of());
    }

    /** The last message the person typed to the principal presenting this key; none when nothing was recorded for it. */
    public static Optional<String> lastSaid(String brainKey) {
        return brainKey == null ? Optional.empty() : Optional.ofNullable(LAST.get(brainKey));
    }

    /** Whether the typed message is the release word, judged by the one pattern RELEASE; null is not it. No state, no side effect. */
    public static boolean isReleaseWord(String typed) {
        return isWholeWord(RELEASE, typed);
    }

    /** Whether the person's last message to the principal presenting this key, stripped, is exactly this text. */
    public static boolean gaveTheOrder(String caller, String exactText) {
        return lastSaid(caller).map(text -> text.strip().equals(exactText)).orElse(false);
    }

    /**
     * The version tag a release order names, read from the start of the message: the first token after the order that has the shape of a
     * version tag.
     *
     * @param text the message the person typed
     * @return the tag, or empty when the message names none
     */
    public static Optional<String> tagIn(String text) {
        var tag = TAG_AFTER_ORDER.matcher(text);
        return tag.find() ? Optional.of(tag.group(1)) : Optional.empty();
    }

    /**
     * Whether the person's whole message is the two words "go on" (28i D3): matched the way the release word is, by {@link #isWholeWord}, in
     * any case, with whitespace around it and at most one "." or "!" after it. A message that only contains "go on" is not the word.
     */
    public static boolean saidGoOn(String message) {
        return isWholeWord(GO_ON, message);
    }

    /** What his typed /override names: the sprint, the step (spec, plan or checkpoint) and, for a checkpoint, the stage ("" for the other two). */
    public record OverrideWord(String sprint, String step, String stage, String phase) {
        /**
         * An override that names no phase; the phase is set to the empty string.
         *
         * @param sprint the sprint the override is for
         * @param step the step: spec, plan or checkpoint
         * @param stage the stage of a checkpoint, or the empty string for the other two
         */
        public OverrideWord(String sprint, String step, String stage) {
            this(sprint, step, stage, "");
        }
    }

    /** The override his typed message is, or nothing: the whole message is "/override" then a sprint then spec, plan, or checkpoint with a stage. */
    public static Optional<OverrideWord> overrideIn(String typed) {
        if (typed == null) {
            return Optional.empty();
        }
        var form = OVERRIDE.matcher(typed.strip());
        if (!form.matches()) {
            return Optional.empty();
        }
        if (form.group(2) != null) {
            return Optional.of(new OverrideWord(form.group(1), "spec", "", ""));
        }
        if (form.group(3) != null) {
            return Optional.of(new OverrideWord(form.group(1), "plan", "", form.group(4) == null ? "" : form.group(4)));
        }
        return Optional.of(new OverrideWord(form.group(1), "checkpoint", form.group(6), ""));
    }

    /** The one rule both words are matched by: the pattern, which anchors the whole message, is run on the lower-cased text; null never matches. */
    private static boolean isWholeWord(Pattern word, String text) {
        return text != null && word.matcher(text.toLowerCase(Locale.ROOT)).find();
    }
}
