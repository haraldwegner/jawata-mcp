package org.jawata.mcp.execution;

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

    private PersonsWords() {
    }

    /** Records the message the person typed to the conversation whose principal brain presents this key. */
    public static void said(String brainKey, String text) {
        if (brainKey != null && !brainKey.isBlank() && text != null) {
            LAST.put(brainKey, text);
        }
    }

    /** The last message the person typed to the principal presenting this key; none when nothing was recorded for it. */
    public static Optional<String> lastSaid(String brainKey) {
        return brainKey == null ? Optional.empty() : Optional.ofNullable(LAST.get(brainKey));
    }

    /** Whether the typed message is the release word, judged by the one pattern RELEASE; null is not it. No state, no side effect. */
    public static boolean isReleaseWord(String typed) {
        return isWholeWord(RELEASE, typed);
    }

    /**
     * Whether the tag a release word or a release order named fits the tag a release asks for: one leading v is ignored on both, and a word or order
     * that named no tag (null or empty) fits any tag.
     */
    public static boolean namedTagFits(String named, String tag) {
        return named == null || named.isEmpty() || withoutV(named).equals(withoutV(tag));
    }

    /** Whether the person's last message to the principal presenting this key, stripped, is exactly this text. */
    public static boolean gaveTheOrder(String caller, String exactText) {
        return lastSaid(caller).map(text -> text.strip().equals(exactText)).orElse(false);
    }

    public static Optional<String> tagIn(String text) {
        var tag = TAG_AFTER_ORDER.matcher(text);
        return tag.find() ? Optional.of(tag.group(1)) : Optional.empty();
    }

    private static String withoutV(String tag) {
        return tag.startsWith("v") ? tag.substring(1) : tag;
    }

    /**
     * Whether the person's whole message is the two words "go on" (28i D3): matched the way the release word is, by {@link #isWholeWord}, in
     * any case, with whitespace around it and at most one "." or "!" after it. A message that only contains "go on" is not the word.
     */
    public static boolean saidGoOn(String message) {
        return isWholeWord(GO_ON, message);
    }

    /** The one rule both words are matched by: the pattern, which anchors the whole message, is run on the lower-cased text; null never matches. */
    private static boolean isWholeWord(Pattern word, String text) {
        return text != null && word.matcher(text.toLowerCase(Locale.ROOT)).find();
    }
}
