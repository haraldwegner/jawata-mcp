package org.jawata.mcp.knowledge;

import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Sprint 28g S21 — what the transcript lane says, in the shape every other lane already answers
 * in, so a caller reads a quote exactly as it reads a lesson: a row with a type, a line of words,
 * and a pointer to where it came from.
 *
 * <p>A quote becomes an {@code entries} row of type {@code transcript}: the summary is the words,
 * the situation says who said them and when, and {@code session} / {@code turn} point at the turn.
 * The lane's size travels as {@code scanned.transcript}, the same figure the other lanes report.</p>
 *
 * <p>An absence is always SAID. A lane that is switched off, or not installed on this resident,
 * answers {@code transcript_note} in words and a searched count of zero; it never answers as if it
 * had looked and found nothing.</p>
 */
public final class TranscriptAnswer {

    /** The row type of a quote. */
    public static final String TYPE = "transcript";

    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
        .withZone(ZoneOffset.UTC);

    private TranscriptAnswer() {
    }

    /** One quote as an answer row. */
    public static Map<String, Object> row(TranscriptStore.Hit hit) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", "transcript:" + shortSession(hit.sessionId()) + "#" + hit.turnNo());
        row.put("type", TYPE);
        row.put("lane", KnowledgeLane.TRANSCRIPT.wire());
        row.put("summary", hit.quote());
        row.put("situation", hit.who().phrase() + " on " + DAY.format(hit.ts()) + " UTC, turn "
            + hit.turnNo() + " of session " + shortSession(hit.sessionId()));
        row.put("session", hit.sessionId());
        row.put("turn", hit.turnNo());
        row.put("ts", hit.ts().toString());
        row.put("who", hit.who().name().toLowerCase(java.util.Locale.ROOT));
        return row;
    }

    /**
     * {@code answer} with the transcript's quotes for {@code cue} added to its entries and its row
     * count added to {@code scanned}.
     *
     * @param answer what the other lanes of the call answered
     * @param transcript the lane, or {@code null} when none is installed on this resident
     * @param cue the words to look for
     * @param cap the most quotes to add
     */
    public static Map<String, Object> merge(Map<String, Object> answer, TranscriptStore transcript,
            String cue, int cap) {
        Map<String, Object> out = new LinkedHashMap<>(answer);
        List<Map<String, Object>> entries = entriesOf(out);
        Map<String, Object> scanned = scannedOf(out);
        if (transcript == null) {
            out.put("transcript_note", "The transcript lane is NOT INSTALLED on this resident,"
                + " so it was not searched.");
            scanned.put(KnowledgeLane.TRANSCRIPT.wire(), 0);
        } else if (!TranscriptStore.enabled()) {
            out.put("transcript_note", "The transcript lane is switched OFF on this deployment:"
                + " nothing is captured and nothing was searched.");
            scanned.put(KnowledgeLane.TRANSCRIPT.wire(), 0);
        } else {
            TranscriptStore.Found found = transcript.search(cue, cap);
            scanned.put(KnowledgeLane.TRANSCRIPT.wire(), Math.max(0, found.rowsSearched()));
            if (found.rowsSearched() < 0) {
                out.put("transcript_note", "The transcript lane could not be read; this is NOT"
                    + " an absence.");
            }
            for (TranscriptStore.Hit h : found.hits()) {
                entries.add(row(h));
            }
        }
        return finish(out, entries, scanned);
    }

    /**
     * The thread to pick up again after a compaction: what he typed most recently, newest first.
     *
     * @param base the answer skeleton (its {@code cue}), or an empty map
     * @param transcript the lane, or {@code null} when none is installed
     * @param sessionId the session to take it from, or {@code null} for any
     * @param limit how many of his messages
     */
    public static Map<String, Object> recent(Map<String, Object> base, TranscriptStore transcript,
            String sessionId, int limit) {
        Map<String, Object> out = new LinkedHashMap<>(base);
        out.put("result", ExperienceRetrieval.RESULT_ABSENCE);
        out.put("message", "No earlier discussion is held.");
        List<Map<String, Object>> entries = new ArrayList<>();
        Map<String, Object> scanned = new LinkedHashMap<>();
        if (transcript == null) {
            out.put("transcript_note", "The transcript lane is NOT INSTALLED on this resident.");
            scanned.put(KnowledgeLane.TRANSCRIPT.wire(), 0);
        } else if (!TranscriptStore.enabled()) {
            out.put("transcript_note", "The transcript lane is switched OFF on this deployment.");
            scanned.put(KnowledgeLane.TRANSCRIPT.wire(), 0);
        } else {
            TranscriptStore.Found found = transcript.recent(sessionId, limit);
            scanned.put(KnowledgeLane.TRANSCRIPT.wire(), Math.max(0, found.rowsSearched()));
            for (TranscriptStore.Hit h : found.hits()) {
                entries.add(row(h));
            }
        }
        return finish(out, entries, scanned);
    }

    /**
     * The sessions the lane holds, most recently active first, for a host that lists and reloads them.
     *
     * @return {@code sessions} (each with {@code sessionId}, {@code client}, {@code title}, {@code turns}, {@code first},
     *     {@code updatedAt}) and, when the lane cannot answer, a {@code transcript_note} saying so in words
     */
    public static Map<String, Object> sessions(TranscriptStore transcript, int limit) {
        Map<String, Object> out = new LinkedHashMap<>();
        List<Map<String, Object>> rows = new ArrayList<>();
        if (transcript == null) {
            out.put("transcript_note", "The transcript lane is NOT INSTALLED on this resident.");
        } else if (!TranscriptStore.enabled()) {
            out.put("transcript_note", "The transcript lane is switched OFF on this deployment.");
        } else {
            for (TranscriptStore.SessionRow s : transcript.sessions(limit)) {
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("sessionId", s.sessionId());
                row.put("client", s.client() == null ? "" : s.client());
                row.put("title", s.title());
                row.put("turns", s.turns());
                row.put("first", s.first().toString());
                row.put("updatedAt", s.last().toString());
                rows.add(row);
            }
        }
        out.put("sessions", rows);
        return out;
    }

    /**
     * Every turn of one session in full, for a host reloading it.
     *
     * @return {@code turns} (each with {@code turnNo}, {@code ts}, {@code his}, {@code agent}, {@code tools}); a session the lane
     *     does not hold answers an empty list
     */
    public static Map<String, Object> turns(TranscriptStore transcript, String sessionId) {
        Map<String, Object> out = new LinkedHashMap<>();
        List<Map<String, Object>> rows = new ArrayList<>();
        if (transcript == null) {
            out.put("transcript_note", "The transcript lane is NOT INSTALLED on this resident.");
        } else if (!TranscriptStore.enabled()) {
            out.put("transcript_note", "The transcript lane is switched OFF on this deployment.");
        } else {
            for (TranscriptStore.TurnText t : transcript.turnsOf(sessionId)) {
                Map<String, Object> row = turnRow(t);
                rows.add(row);
            }
        }
        out.put("session", sessionId);
        out.put("turns", rows);
        return out;
    }

    /**
     * The last {@code last} turns of one session in full, read without the turns before them (28h-bugfixes K7).
     *
     * @return what {@link #turns} returns for those turns, and {@code of}: how many turns the session holds, 0 for one the lane does
     *     not hold
     */
    public static Map<String, Object> lastTurns(TranscriptStore transcript, String sessionId, int last) {
        Map<String, Object> out = new LinkedHashMap<>();
        List<Map<String, Object>> rows = new ArrayList<>();
        int of = 0;
        if (transcript == null) {
            out.put("transcript_note", "The transcript lane is NOT INSTALLED on this resident.");
        } else if (!TranscriptStore.enabled()) {
            out.put("transcript_note", "The transcript lane is switched OFF on this deployment.");
        } else {
            TranscriptStore.LastTurns read = transcript.lastTurnsOf(sessionId, last);
            of = read.of();
            for (TranscriptStore.TurnText t : read.turns()) {
                rows.add(turnRow(t));
            }
        }
        out.put("session", sessionId);
        out.put("turns", rows);
        out.put("of", of);
        return out;
    }

    /**
     * Every message he typed, oldest first, at full length, each with its session, turn and time.
     *
     * @return {@code typed} (each row with {@code session}, {@code turnNo}, {@code ts} and {@code text}), {@code of}: the number of
     *     rows, and a {@code transcript_note} in words when the lane is not installed or switched off
     */
    public static Map<String, Object> typed(TranscriptStore transcript) {
        Map<String, Object> out = new LinkedHashMap<>();
        List<Map<String, Object>> rows = new ArrayList<>();
        if (transcript == null) {
            out.put("transcript_note", "The transcript lane is NOT INSTALLED on this resident.");
        } else if (!TranscriptStore.enabled()) {
            out.put("transcript_note", "The transcript lane is switched OFF on this deployment.");
        } else {
            for (TranscriptStore.TypedMessage m : transcript.typedMessages(null)) {
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("session", m.sessionId());
                row.put("turnNo", m.turnNo());
                row.put("ts", m.ts().toString());
                row.put("text", m.text());
                rows.add(row);
            }
        }
        out.put("typed", rows);
        out.put("of", rows.size());
        return out;
    }

    /** The rows of one page of what he typed, unless the caller asks for fewer. */
    public static final int TYPED_PAGE_ROWS = 500;

    /** A page stops after the row that makes its text pass this many characters. */
    public static final int TYPED_PAGE_CHARS = 400000;

    /**
     * One page of what he typed, oldest first, at full length, each row with its session, turn and time.
     *
     * @param transcript the lane, or {@code null} when it is not installed
     * @param skip how many of his messages come before the page
     * @param limit the most rows of the page
     * @return {@code typed} (the rows), {@code of} (their number), {@code skip} and {@code next}: the {@code skip} of the page after
     *     this one, {@code null} on the last page; on the page with {@code skip} 0 also {@code leftOut}
     *     ({@code byClient}, {@code byTitle}): the typed messages the lane holds in sessions an engine started, which no page holds
     */
    public static Map<String, Object> typedPage(TranscriptStore transcript, int skip, int limit) {
        Map<String, Object> out = new LinkedHashMap<>();
        List<Map<String, Object>> rows = new ArrayList<>();
        Integer next = null;
        if (transcript == null) {
            out.put("transcript_note", "The transcript lane is NOT INSTALLED on this resident.");
        } else if (!TranscriptStore.enabled()) {
            out.put("transcript_note", "The transcript lane is switched OFF on this deployment.");
        } else {
            TranscriptStore.TypedPage page = transcript.typedPage(skip, Math.max(1, limit), TYPED_PAGE_CHARS);
            for (TranscriptStore.TypedMessage m : page.rows()) {
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("session", m.sessionId());
                row.put("turnNo", m.turnNo());
                row.put("ts", m.ts().toString());
                row.put("text", m.text());
                rows.add(row);
            }
            next = page.more() ? skip + rows.size() : null;
            if (skip == 0) {
                TranscriptStore.LeftOut left = transcript.leftOutOfHis();
                Map<String, Object> leftOut = new LinkedHashMap<>();
                leftOut.put("byClient", left.byClient());
                leftOut.put("byTitle", left.byTitle());
                out.put("leftOut", leftOut);
            }
        }
        out.put("typed", rows);
        out.put("of", rows.size());
        out.put("skip", skip);
        out.put("next", next);
        return out;
    }

    /** One stored turn as a row of an answer: its number, when it ended, and what he, the agent and the tools said in it. */
    private static Map<String, Object> turnRow(TranscriptStore.TurnText t) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("turnNo", t.turnNo());
        row.put("ts", t.ts().toString());
        row.put("his", t.his());
        row.put("agent", t.agent());
        row.put("tools", t.tools());
        return row;
    }

    /**
     * Whether he said these words, with the turn that holds them.
     *
     * @return a map with {@code found} and, when found, the row; {@code checked} is false when the
     *     lane could not check at all (off, or not installed), which is never the same as not found
     */
    public static Map<String, Object> verify(TranscriptStore transcript, String quote) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("quote", quote);
        if (transcript == null || !TranscriptStore.enabled()) {
            out.put("checked", false);
            out.put("found", false);
            out.put("note", transcript == null
                ? "The transcript lane is not installed on this resident, so nothing was checked."
                : "The transcript lane is switched off, so nothing was checked.");
            return out;
        }
        TranscriptStore.Said said = transcript.findHisWords(quote);
        boolean checked = said.verdict() != TranscriptStore.Verdict.UNCHECKED;
        out.put("checked", checked);
        out.put("found", said.verdict() == TranscriptStore.Verdict.FOUND);
        if (said.hit() != null) {
            out.put("entry", row(said.hit()));
        }
        if (!checked) {
            out.put("note", "The transcript lane could not check these words (nothing held to look"
                + " in, nothing to look for, a read that failed, or too many turns to read them"
                + " all). That is not an absence.");
        }
        return out;
    }

    private static Map<String, Object> finish(Map<String, Object> out,
            List<Map<String, Object>> entries, Map<String, Object> scanned) {
        out.put("entries", entries);
        if (out.containsKey("count")) {
            // The rows are the answer, so the count is theirs; a count of the knowledge rows alone
            // beside quote rows would read as "count 0, result match".
            out.put("count", entries.size());
        }
        out.put("scanned", scanned);
        boolean quotes = entries.stream().anyMatch(e -> TYPE.equals(e.get("type")));
        if (quotes && ExperienceRetrieval.RESULT_ABSENCE.equals(out.get("result"))) {
            out.put("result", ExperienceRetrieval.RESULT_MATCH);
            out.remove("message");
            out.remove("reason");
        }
        return out;
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> entriesOf(Map<String, Object> out) {
        Object existing = out.get("entries");
        return existing instanceof List<?> list
            ? new ArrayList<>((List<Map<String, Object>>) list) : new ArrayList<>();
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> scannedOf(Map<String, Object> out) {
        Object existing = out.get("scanned");
        return existing instanceof Map<?, ?> map
            ? new LinkedHashMap<>((Map<String, Object>) map) : new LinkedHashMap<>();
    }

    private static String shortSession(String sessionId) {
        return sessionId == null ? "?" : sessionId.length() > 8 ? sessionId.substring(0, 8) : sessionId;
    }

    /** The one line a text answer ends with when the lane could not search; empty otherwise. */
    public static String noteLine(Map<String, Object> answer) {
        Object note = answer.get("transcript_note");
        return note == null ? "" : "\n" + note;
    }
}
