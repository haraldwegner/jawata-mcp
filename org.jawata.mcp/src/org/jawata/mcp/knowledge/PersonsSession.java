package org.jawata.mcp.knowledge;

/**
 * The one test of whether a session of the transcript lane is a conversation of the person's. The engine's own mark is the client name: a
 * brain the engine started has the studio's hook write its session under the client's name with {@code -machine} after it. Sessions
 * written before the mark existed are told by their first words, which are the principal's or a seat's own prompt. Every reader of his
 * words and the History listing ask this one test.
 */
public final class PersonsSession {

    private PersonsSession() {
    }

    /**
     * Whether a session is a conversation of the person's.
     *
     * @param client the client name the session was written under; null, blank or ending in {@code -machine} is not the person's
     * @param title the session's title, its first words; a title that starts with "You are jawata" or is a seat's prompt
     *     ("You are the ... seat") is not the person's
     * @return true when the session is the person's own
     */
    public static boolean isPersons(String client, String title) {
        if (client == null || client.isBlank() || client.endsWith("-machine")) {
            return false;
        }
        return !(title.startsWith("You are jawata") || title.matches("(?s)^You are the [A-Za-z][A-Za-z -]{0,40} seat\\b.*"));
    }
}
