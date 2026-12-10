package org.jawata.mcp.execution;

import java.time.Instant;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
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

    /** The clock the age of a recorded release word is read by; a test sets it and puts the system clock back (28h-bugfixes 2b_1 item 7). */
    private static volatile java.time.Clock clock = java.time.Clock.systemUTC();

    /** Sets the clock the recorded release word's age is read by; the system clock is the default. */
    public static void setClock(java.time.Clock to) {
        clock = to;
    }

    /** The release word the engine recorded for one key: when the person gave it, and the tag it named, if any. */
    private record Word(Instant at, Optional<String> tag) {
    }

    private static final Map<String, Word> RECORD = new ConcurrentHashMap<>();

    /** How long a recorded release word stays good (28h-bugfixes 2b_1 item 7). */
    private static final java.time.Duration LIFETIME = java.time.Duration.ofHours(24);

    /** The tag an order names: the first token after \"/release\" or \"release\" that has the shape of a version tag. */
    private static final Pattern TAG_AFTER_ORDER = Pattern.compile(
        "^\\s*(?:/release|(?:please\\s+)?release(?:\\s+it)?(?:\\s+now)?)\\s+(v?\\d[\\w.\\-]*)", Pattern.CASE_INSENSITIVE);

    /**
     * The order itself, and nothing that only mentions it: his typed command "/release" (with a tag or notes after it), or the bare word alone,
     * with at most "please", "it" or "now" about it, in any case. "do not release yet", "release notes look wrong" and "is it ready to release?"
     * mention a release and do not order one, and a release publishes, so a sentence is never read for the word (architect finding 21).
     */
    private static final Pattern RELEASE = Pattern.compile("^\\s*(?:/release(?:\\s.*)?|(?:please\\s+)?release(?:\\s+it)?(?:\\s+now)?(?:\\s+v?\\d[\\w.\\-]*)?)\\s*[.!]?\\s*$", Pattern.DOTALL);

    private PersonsWords() {
    }

    /** Records the message the person typed to the conversation whose principal brain presents this key. */
    public static void said(String brainKey, String text) {
        if (brainKey != null && !brainKey.isBlank() && text != null) {
            LAST.put(brainKey, text);
            if (RELEASE.matcher(text.toLowerCase(Locale.ROOT)).find()) {
                RECORD.put(brainKey, new Word(clock.instant(), tagIn(text)));
            }
        }
    }

    /** The last message the person typed to the principal presenting this key; none when nothing was recorded for it. */
    public static Optional<String> lastSaid(String brainKey) {
        return brainKey == null ? Optional.empty() : Optional.ofNullable(LAST.get(brainKey));
    }

    /** Whether the person's last message to the principal presenting this key gives the release word. */
    public static boolean gaveTheReleaseWord(String brainKey) {
        return lastSaid(brainKey).map(text -> RELEASE.matcher(text.toLowerCase(Locale.ROOT)).find()).orElse(false);
    }

    /**
     * Whether a release word this key gave earlier is still recorded, is under 24 hours old by the clock, and, when it named a tag, names
     * this one (one leading v is ignored on both).
     */
    public static boolean recordedWordFits(String brainKey, String tag) {
        Word word = brainKey == null ? null : RECORD.get(brainKey);
        if (word == null || !clock.instant().isBefore(word.at().plus(LIFETIME))) {
            return false;
        }
        return word.tag().map(named -> withoutV(named).equals(withoutV(tag))).orElse(true);
    }

    /** Whether the person's last message to the principal presenting this key, stripped, is exactly this text. */
    public static boolean gaveTheOrder(String caller, String exactText) {
        return lastSaid(caller).map(text -> text.strip().equals(exactText)).orElse(false);
    }

    /** Removes the release word recorded for this key: a release uses it once. */
    public static void consumeRecordedWord(String brainKey) {
        if (brainKey != null) {
            RECORD.remove(brainKey);
        }
    }

    private static Optional<String> tagIn(String text) {
        var tag = TAG_AFTER_ORDER.matcher(text);
        return tag.find() ? Optional.of(tag.group(1)) : Optional.empty();
    }

    private static String withoutV(String tag) {
        return tag.startsWith("v") ? tag.substring(1) : tag;
    }
}
