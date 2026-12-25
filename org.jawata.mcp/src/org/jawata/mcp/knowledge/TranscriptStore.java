package org.jawata.mcp.knowledge;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

import org.jawata.mcp.engine.EngineEnvironment;
import org.jawata.mcp.engine.SettingKeys;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Sprint 28g S21 — <b>the transcript lane</b>: the discussion, kept so that nothing said is lost
 * when a session is compacted.
 *
 * <p>What it holds is what he typed, what the agent said to him, and one line per tool call (the
 * tool, its key argument, ok or failed). It holds no tool output, none of the host's injected
 * context and none of the agent's reasoning. A turn is one row, its text compressed; a second
 * table maps each word of the turn to the turn, so a search is a lookup in the database and never
 * a scan of the discussion held in memory.</p>
 *
 * <p><b>Its own tables, beside {@code experience_entry}, on purpose.</b> Every verb that walks
 * {@code experience_entry} (export, import, review, prune, describe, wipe and import) would
 * otherwise need one more "leave the transcript alone" filter to remember. Here no such filter
 * exists because the rows are not where those verbs look. Retrieval vocabulary, the database file
 * and its backup are shared; the storage is not.</p>
 *
 * <p><b>The switch.</b> Capture is on unless the deployment turns it off with the system property
 * {@value #ENABLED_PROPERTY} (or the environment variable {@value #ENABLED_ENV}) set to
 * {@code false} / {@code off}. Off is a deployment setting and not a user one: nothing is
 * captured, nothing is searched, and any rows already present are removed the next time this
 * store is touched.</p>
 *
 * <p>Words are tokenised by {@link LexicalIndex#tokenize} and a word carried by most turns is
 * ignored by {@link LexicalIndex#discriminates}; this class adds no tokeniser and no rarity rule
 * of its own.</p>
 */
public final class TranscriptStore {

    private static final Logger log = LoggerFactory.getLogger(TranscriptStore.class);

    /** System property: {@code false} or {@code off} turns the lane off as a whole. */
    public static final String ENABLED_PROPERTY = SettingKeys.TRANSCRIPT_ENABLED.name();

    /** Environment variable with the same meaning, for a deployment that sets no properties. */
    public static final String ENABLED_ENV = "JAWATA_TRANSCRIPT";

    /** Words of one turn that are indexed; a turn is a discussion, not a corpus. */
    static final int MAX_TERMS_PER_TURN = 400;

    /** Words of a cue that are looked up. */
    static final int MAX_CUE_TERMS = 12;

    /** Shortest word that is indexed or looked up. */
    static final int MIN_TERM_CHARS = 3;

    /** Longest word that is indexed; the column holds 48. */
    static final int MAX_TERM_CHARS = 48;

    /** Characters of a quote returned with a hit. */
    static final int QUOTE_CHARS = 280;

    /** Below this many turns the common-word rule has no distribution to judge by. */
    static final int RARITY_NEEDS_TURNS = 20;

    private static final char SEGMENT_END = '\u0000';

    /** Who said a segment of a turn. */
    public enum Who {
        /** Typed by him. */
        HE('H', "he said"),
        /** Said by the agent to him. */
        AGENT('A', "the agent said"),
        /** One line per tool call. */
        TOOL('T', "the agent ran");

        private final char code;
        private final String phrase;

        Who(char code, String phrase) {
            this.code = code;
            this.phrase = phrase;
        }

        /** The one letter stored in the compressed text. */
        public char code() {
            return code;
        }

        /** How the answer says who it was. */
        public String phrase() {
            return phrase;
        }

        static Who of(char code) {
            for (Who w : values()) {
                if (w.code == code) {
                    return w;
                }
            }
            return null;
        }
    }

    /**
     * One captured turn.
     *
     * @param sessionId the client's session
     * @param turnKey the client's own id for the record that opened the turn; stable across
     *     captures of the same turn, which is what makes a second capture complete the first
     * @param ts when the turn ended
     * @param client the client that held the session
     * @param kind {@code turn} for the capture at a turn's end, {@code compaction} for the catch-up
     *     taken before a compaction
     * @param his what he typed, verbatim; may be empty
     * @param agent what the agent said to him, verbatim; may be empty
     * @param tools one line per tool call
     * @param sessionName the name the agent program gave the session itself, or {@code null} when it
     *     sent none; the session's title is this name when the program sent one, else the first own
     *     words with injected blocks left out
     */
    public record Turn(String sessionId, String turnKey, Instant ts, String client, String kind,
            String his, String agent, List<String> tools, String sessionName) {
        public Turn {
            tools = tools == null ? List.of() : List.copyOf(tools);
            his = his == null ? "" : his;
            agent = agent == null ? "" : agent;
            kind = kind == null || kind.isBlank() ? "turn" : kind;
        }

        public Turn(String sessionId, String turnKey, Instant ts, String client, String kind, String his, String agent, List<String> tools) {
            this(sessionId, turnKey, ts, client, kind, his, agent, tools, null);
        }
    }

    /** What {@link #append} did. */
    public enum Appended {
        /** A new turn was stored. */
        STORED,
        /** The turn was already held in full. */
        DUPLICATE,
        /** The turn was held in part and has been completed. */
        COMPLETED,
        /** The lane is off; nothing was stored. */
        DISABLED,
        /** The write failed after its retries; counted, never silent. */
        FAILED
    }

    /**
     * One found quote with the turn it came from.
     *
     * @param sessionId the session
     * @param turnNo the turn within the session
     * @param ts when the turn ended
     * @param who who said it
     * @param quote the words, clipped around the match
     * @param matchedTerms how many of the cue's words the turn carries
     */
    public record Hit(String sessionId, int turnNo, Instant ts, Who who, String quote,
            int matchedTerms) {
    }

    /**
     * What a search found and how many turns it looked through.
     *
     * @param hits the quotes, best first
     * @param rowsSearched the number of turns held, which is what the answer reports as scanned
     */
    public record Found(List<Hit> hits, long rowsSearched) {
    }

    /** What a check of his words came to. */
    public enum Verdict {
        /** A turn holds the words among his. */
        FOUND,
        /** The lane was read in full and no turn holds them among his words. */
        NOT_FOUND,
        /** The lane could not say: off, empty, unreadable, or too many turns to read them all. */
        UNCHECKED
    }

    /**
     * The answer to "did he say this": a verdict, and the turn when it was found. Only
     * {@link Verdict#NOT_FOUND} may be said to him as an accusation; an unchecked answer is a
     * failure to look and is never worded as an absence.
     *
     * @param verdict what the check came to
     * @param hit the turn that holds the words, present only for {@link Verdict#FOUND}
     */
    public record Said(Verdict verdict, Hit hit) {
        static Said found(Hit hit) {
            return new Said(Verdict.FOUND, hit);
        }

        static Said notFound() {
            return new Said(Verdict.NOT_FOUND, null);
        }

        static Said unchecked() {
            return new Said(Verdict.UNCHECKED, null);
        }
    }

    /** Words of a quoted sentence that must all be present in a turn of his. */
    static final int MAX_QUOTE_TERMS = 40;

    /** Turns of his that hold every word of a quote, read in full before the check gives up. */
    static final int MAX_QUOTE_CANDIDATES = 500;

    private final H2ExperienceStore store;
    private long failedWrites;
    private String lastFailure = "";

    /** The most page ends the store remembers. */
    static final int MAX_PAGE_STOPS = 64;

    /**
     * Where a page of what he typed ended: the first message of the page after it, as the turn that holds it (time and id) and its
     * place among that turn's messages of his.
     */
    private record PageStop(Instant ts, long id, int segment) {
    }

    /** The page ends remembered, under the {@code skip} of the page that starts there; oldest first, guarded by itself. */
    private final LinkedHashMap<Integer, PageStop> pageStops = new LinkedHashMap<>();

    private volatile int lastPageTurnsDecoded;

    public TranscriptStore(H2ExperienceStore store) {
        this.store = store;
        if (!enabled()) {
            purge();
        } else {
            ensureSessionNameColumn();
            ensureHisTerms();
        }
    }

    /** Adds the column of a session's own name to a store that predates it; the rows it holds are left as they are (28hb-228). */
    private void ensureSessionNameColumn() {
        synchronized (store) {
            try (Statement s = store.sharedConnection().createStatement()) {
                SchemaMigrations.addSessionName(s);
            } catch (Exception e) {
                log.error("transcript lane: the column of a session's own name could not be prepared; sessions are listed by their first words until it can", e);
            }
        }
    }

    /** Whether the lane captures and answers; read at each call so a deployment can change it. */
    public static boolean enabled() {
        String value = EngineEnvironment.settings().get(ENABLED_PROPERTY).orElse(null);
        if (value == null) {
            return true;
        }
        String v = value.strip().toLowerCase(Locale.ROOT);
        return !(v.equals("false") || v.equals("off") || v.equals("0") || v.equals("no"));
    }

    /** Writes that failed every retry; surfaced, never hidden. */
    public synchronized long failedWrites() {
        return failedWrites;
    }

    /** Why the last write that failed every retry failed; empty when none has. */
    public synchronized String lastFailure() {
        return lastFailure;
    }

    /**
     * Stores one turn, once. A turn already held in full is left alone, and one held in part (a
     * capture taken while the turn was still running) is completed.
     */
    public Appended append(Turn turn) {
        if (!enabled()) {
            purge();
            return Appended.DISABLED;
        }
        synchronized (store) {
            try {
                Appended[] result = new Appended[1];
                LearnerEventStore.withRetry(LearnerEventStore.WRITE_ATTEMPTS,
                    () -> result[0] = write(store.sharedConnection(), turn),
                    store::invalidateSharedConnection);
                if (result[0] == Appended.COMPLETED) {
                    forgetAllPageStops();
                } else if (result[0] == Appended.STORED) {
                    forgetPageStopsFrom(turn.ts());
                }
                return result[0];
            } catch (Exception e) {
                failedWrites++;
                lastFailure = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                log.error("TRANSCRIPT TURN DROPPED after {} attempts — session={} turn={}: the"
                    + " lane is incomplete until this is fixed",
                    LearnerEventStore.WRITE_ATTEMPTS, turn.sessionId(), turn.turnKey(), e);
                return Appended.FAILED;
            }
        }
    }

    /** The name the program gave the session, as the column holds it: stripped and cut to its width; null when the turn carries none. */
    private static String ownName(Turn turn) {
        String name = turn.sessionName() == null ? "" : turn.sessionName().strip();
        return name.isEmpty() ? null : name.substring(0, Math.min(name.length(), 200));
    }

    private Appended write(Connection conn, Turn turn) throws Exception {
        byte[] body = compress(encode(turn));
        int chars = charsOf(turn);
        boolean autoCommit = conn.getAutoCommit();
        conn.setAutoCommit(false);
        try {
            Long existingId = null;
            int existingChars = -1;
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT id, chars FROM transcript_turn WHERE session_id = ? AND turn_key = ?")) {
                ps.setString(1, turn.sessionId());
                ps.setString(2, turn.turnKey());
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) {
                        existingId = rs.getLong(1);
                        existingChars = rs.getInt(2);
                    }
                }
            }
            if (existingId != null && existingChars >= chars) {
                // the turn is held in full, but the name its program gave the session may be newer than the turn
                String name = ownName(turn);
                if (name == null) {
                    conn.rollback();
                } else {
                    try (PreparedStatement ps = conn.prepareStatement("UPDATE transcript_turn SET session_name = ? WHERE id = ?")) {
                        ps.setString(1, name);
                        ps.setLong(2, existingId);
                        ps.executeUpdate();
                    }
                    conn.commit();
                }
                return Appended.DUPLICATE;
            }
            long id;
            if (existingId != null) {
                for (String table : new String[] {"transcript_term", "transcript_his_term"}) {
                    try (PreparedStatement ps = conn.prepareStatement(
                            "DELETE FROM " + table + " WHERE turn_id = ?")) {
                        ps.setLong(1, existingId);
                        ps.executeUpdate();
                    }
                }
                try (PreparedStatement ps = conn.prepareStatement(
                        "UPDATE transcript_turn SET ts = ?, kind = ?, chars = ?, body = ?, session_name = COALESCE(?, session_name)"
                            + " WHERE id = ?")) {
                    ps.setTimestamp(1, Timestamp.from(turn.ts()));
                    ps.setString(2, turn.kind());
                    ps.setInt(3, chars);
                    ps.setBytes(4, body);
                    ps.setString(5, ownName(turn));
                    ps.setLong(6, existingId);
                    ps.executeUpdate();
                }
                id = existingId;
            } else {
                int nextNo = 1;
                try (PreparedStatement ps = conn.prepareStatement(
                        "SELECT COALESCE(MAX(turn_no), 0) + 1 FROM transcript_turn"
                            + " WHERE session_id = ?")) {
                    ps.setString(1, turn.sessionId());
                    try (ResultSet rs = ps.executeQuery()) {
                        if (rs.next()) {
                            nextNo = rs.getInt(1);
                        }
                    }
                }
                try (PreparedStatement ps = conn.prepareStatement(
                        "INSERT INTO transcript_turn (session_id, turn_key, turn_no, ts, client,"
                            + " kind, chars, body, workspace_id, session_name) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                        Statement.RETURN_GENERATED_KEYS)) {
                    ps.setString(1, turn.sessionId());
                    ps.setString(2, turn.turnKey());
                    ps.setInt(3, nextNo);
                    ps.setTimestamp(4, Timestamp.from(turn.ts()));
                    ps.setString(5, turn.client());
                    ps.setString(6, turn.kind());
                    ps.setInt(7, chars);
                    ps.setBytes(8, body);
                    ps.setString(9, store.provenanceWorkspaceId());
                    ps.setString(10, ownName(turn));
                    ps.executeUpdate();
                    try (ResultSet keys = ps.getGeneratedKeys()) {
                        keys.next();
                        id = keys.getLong(1);
                    }
                }
            }
            try (PreparedStatement ps = conn.prepareStatement(
                    "INSERT INTO transcript_term (term, turn_id) VALUES (?, ?)")) {
                for (String term : termsOf(turn)) {
                    ps.setString(1, term);
                    ps.setLong(2, id);
                    ps.addBatch();
                }
                ps.executeBatch();
            }
            if (PersonsSession.isPersons(turn.client(), "")) {
                // Only a turn whose client passes the shared test is posted; the title rule is
                // known only once a session's first turn is stored, so the readers apply it too.
                insertHisTerms(conn, id, turn.his());
            }
            conn.commit();
            return existingId == null ? Appended.STORED : Appended.COMPLETED;
        } catch (Exception e) {
            conn.rollback();
            throw e;
        } finally {
            conn.setAutoCommit(autoCommit);
        }
    }

    /**
     * Posts the words he typed in a turn on their own, so the check of a quote asks the database for
     * his turns and the speaker is decided before anything is cut.
     */
    private void insertHisTerms(Connection conn, long turnId, String his) throws Exception {
        // Every word, with no cap: a pasted passage is his too, and a cut here would answer "not
        // found" for a sentence from the part that was cut.
        List<String> terms = tokensOf(his, Integer.MAX_VALUE);
        if (terms.isEmpty()) {
            return;
        }
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO transcript_his_term (term, turn_id) VALUES (?, ?)")) {
            for (String term : terms) {
                ps.setString(1, term);
                ps.setLong(2, turnId);
                ps.addBatch();
            }
            ps.executeBatch();
        }
    }

    /**
     * Creates the postings of his words if this store predates them, and fills them from the turns
     * already held. A store migrated by an earlier build of version 25 has the turns and not the
     * postings; without this its quotes could not be checked until every old turn was stored again.
     */
    private void ensureHisTerms() {
        synchronized (store) {
            try {
                Connection conn = store.sharedConnection();
                try (Statement s = conn.createStatement()) {
                    SchemaMigrations.createHisTerms(s);
                }
                // Every turn with no posting of his words, not only a wholly empty table: a fill that
                // stopped part way, or a turn written by an older resident sharing this store, would
                // otherwise answer "not found" for words he did say. A turn he typed nothing in has
                // none and is read again each time, which costs one decompression apiece.
                List<Long> missing = new ArrayList<>();
                try (Statement s = conn.createStatement();
                        ResultSet rs = s.executeQuery("SELECT t.id, t.client FROM transcript_turn t WHERE NOT"
                            + " EXISTS (SELECT 1 FROM transcript_his_term h WHERE h.turn_id = t.id)")) {
                    while (rs.next()) {
                        // A turn whose client fails the shared test gets no posting, as at write time.
                        if (PersonsSession.isPersons(rs.getString(2), "")) {
                            missing.add(rs.getLong(1));
                        }
                    }
                }
                int filled = 0;
                for (Long id : missing) {
                    try (PreparedStatement ps = conn.prepareStatement(
                            "SELECT body FROM transcript_turn WHERE id = ?")) {
                        ps.setLong(1, id);
                        try (ResultSet rs = ps.executeQuery()) {
                            if (rs.next()) {
                                String his = String.join("\n", decode(decompress(rs.getBytes(1)))
                                    .getOrDefault(Who.HE, List.of()));
                                if (!his.isBlank()) {
                                    // One transaction per turn, so a failure part way leaves the
                                    // turn with none, which the next open fills again, and never
                                    // with some, which would read as complete.
                                    boolean auto = conn.getAutoCommit();
                                    conn.setAutoCommit(false);
                                    try {
                                        insertHisTerms(conn, id, his);
                                        conn.commit();
                                        filled++;
                                    } catch (Exception e) {
                                        conn.rollback();
                                        throw e;
                                    } finally {
                                        conn.setAutoCommit(auto);
                                    }
                                }
                            }
                        }
                    }
                }
                if (filled > 0) {
                    log.info("transcript lane: postings of his words built for {} turn(s) that had none",
                        filled);
                }
            } catch (Exception e) {
                log.error("transcript lane: the postings of his words could not be prepared; quote"
                    + " checks answer 'could not check' until they can", e);
            }
        }
    }

    /**
     * The quotes that best match {@code cue}, best first.
     *
     * <p>A read that does not answer within {@link StoreReadLimit#SECONDS} throws
     * {@link StoreReadLimit.StoreNotAnsweringException}, never an empty or 'could not check'
     * answer.</p>
     *
     * @param cue the words to look for
     * @param limit the most quotes to return
     * @return the quotes and how many turns were searched; empty hits when the lane is off
     */
    public Found search(String cue, int limit) {
        if (!enabled()) {
            purge();
            return new Found(List.of(), 0);
        }
        return StoreReadLimit.run(() -> {
            synchronized (store) {
                try {
                    Connection conn = store.sharedConnection();
                    long turns = countTurns(conn);
                    List<String> terms = cueTerms(cue);
                    if (terms.isEmpty() || turns == 0) {
                        return new Found(List.of(), turns);
                    }
                    return new Found(rank(conn, terms, turns, Math.max(1,limit)), turns);
                } catch (Exception e) {
                    log.error("transcript search failed for '{}'", cue, e);
                    return new Found(List.of(), -1);
                }
            }
        });
    }

    /**
     * Whether he said these words, and where. Used before something is attributed to him: a quote
     * found here is his; a quote not found is named back to whoever attributed it.
     *
     * <p>A read that does not answer within {@link StoreReadLimit#SECONDS} throws
     * {@link StoreReadLimit.StoreNotAnsweringException}, never an empty or 'could not check'
     * answer.</p>
     *
     * @param quote the words attributed to him
     * @return the turn that holds them among his words in a person's sessions (the test of
     *     {@link PersonsSession}), or empty when none does
     */
    public TranscriptStore.Said findHisWords(String quote) {
        if (!enabled() || quote == null || quote.isBlank()) {
            return Said.unchecked();
        }
        return StoreReadLimit.run(() -> {
            synchronized (store) {
                try {
                    Connection conn = store.sharedConnection();
                    List<String> terms = tokensOf(quote, MAX_QUOTE_TERMS);
                    if (terms.isEmpty() || countTurns(conn) == 0) {
                        // Nothing to look for, or nothing held to look in: the lane cannot vouch either way.
                        return Said.unchecked();
                    }
                    LeftOutSessions leftOut = leftOutSessions(conn);
                    List<Long> candidates = hisTurnsHoldingEvery(conn, terms, leftOut);
                    String wanted = normalise(quote);
                    for (Long id : candidates) {
                        Hit hit = hisSentenceContaining(conn, id, wanted, leftOut);
                        if (hit != null) {
                            return Said.found(hit);
                        }
                    }
                    // Read in full, so a miss is an absence; cut at the cap, it is only a failure to look.
                    return candidates.size() >= MAX_QUOTE_CANDIDATES ? Said.unchecked() : Said.notFound();
                } catch (Exception e) {
                    log.error("transcript quote check failed", e);
                    return Said.unchecked();
                }
            }
        });
    }

    /**
     * The turns, newest first, whose own typed words contain every word of a quote. The speaker is
     * part of the posting, so the cut to {@link #MAX_QUOTE_CANDIDATES} is taken among turns of his
     * and never among everything that mentions the words, where the agent's later echoes of a
     * ruling would push the ruling out. Turns of a session that is not a person's conversation are
     * skipped before they count toward the cap, so they never push a person's turn out of it.
     *
     * @param leftOut the sessions of this read that are not his
     */
    private List<Long> hisTurnsHoldingEvery(Connection conn, List<String> terms, LeftOutSessions leftOut)
            throws Exception {
        String in = String.join(",", Collections.nCopies(terms.size(), "?"));
        List<Long> ids = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT h.turn_id, t.session_id FROM transcript_his_term h JOIN transcript_turn t"
                    + " ON t.id = h.turn_id WHERE h.term IN (" + in
                    + ") GROUP BY h.turn_id, t.session_id HAVING COUNT(*) = ? ORDER BY h.turn_id DESC")) {
            int p = 1;
            for (String term : terms) {
                ps.setString(p++, term);
            }
            ps.setInt(p, terms.size());
            try (ResultSet rs = ps.executeQuery()) {
                while (ids.size() < MAX_QUOTE_CANDIDATES && rs.next()) {
                    if (!leftOut.has(rs.getString(2))) {
                        ids.add(rs.getLong(1));
                    }
                }
            }
        }
        return ids;
    }

    /**
     * The turn {@code id} as a hit when one of his sentences in it contains {@code wanted}; none for a
     * turn of a session that is not a person's conversation.
     */
    private Hit hisSentenceContaining(Connection conn, long id, String wanted, LeftOutSessions leftOut)
            throws Exception {
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT session_id, turn_no, ts, body FROM transcript_turn WHERE id = ?")) {
            ps.setLong(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next() || leftOut.has(rs.getString(1))) {
                    return null;
                }
                for (String sentence : decode(decompress(rs.getBytes(4))).getOrDefault(Who.HE, List.of())) {
                    if (normalise(sentence).contains(wanted)) {
                        return new Hit(rs.getString(1), rs.getInt(2), rs.getTimestamp(3).toInstant(),
                            Who.HE, clip(sentence, 0), 0);
                    }
                }
            }
        }
        return null;
    }

    /**
     * What he typed most recently, newest first: the thread to pick up after a compaction. Only sessions
     * that are a person's conversation count (the test of {@link PersonsSession}).
     *
     * <p>A read that does not answer within {@link StoreReadLimit#SECONDS} throws
     * {@link StoreReadLimit.StoreNotAnsweringException}, never an empty or 'could not check'
     * answer.</p>
     *
     * @param sessionId the session, or {@code null} for any
     * @param limit how many of his messages
     */
    public Found recent(String sessionId, int limit) {
        if (!enabled()) {
            purge();
            return new Found(List.of(), 0);
        }
        return StoreReadLimit.run(() -> {
            synchronized (store) {
                try {
                    Connection conn = store.sharedConnection();
                    long turns = countTurns(conn);
                    List<Hit> hits = new ArrayList<>();
                    String sql = "SELECT session_id, turn_no, ts, body FROM transcript_turn"
                        + (sessionId == null || sessionId.isBlank() ? "" : " WHERE session_id = ?")
                        + " ORDER BY ts DESC, id DESC";
                    // No SQL LIMIT: a turn of a session left out must not use up the limit, so the
                    // limit counts the turns of a person's sessions and the read stops there.
                    LeftOutSessions leftOut = leftOutSessions(conn);
                    int wanted = Math.max(1, limit);
                    int seen = 0;
                    try (PreparedStatement ps = conn.prepareStatement(sql)) {
                        if (sessionId != null && !sessionId.isBlank()) {
                            ps.setString(1, sessionId);
                        }
                        try (ResultSet rs = ps.executeQuery()) {
                            while (seen < wanted && rs.next()) {
                                if (leftOut.has(rs.getString(1))) {
                                    continue;
                                }
                                seen++;
                                Map<Who, List<String>> segments = decode(decompress(rs.getBytes(4)));
                                List<String> his = segments.getOrDefault(Who.HE, List.of());
                                if (!his.isEmpty()) {
                                    hits.add(new Hit(rs.getString(1), rs.getInt(2),
                                        rs.getTimestamp(3).toInstant(), Who.HE,
                                        clip(his.get(0), 0), 0));
                                }
                            }
                        }
                    }
                    return new Found(hits, turns);
                } catch (Exception e) {
                    log.error("transcript recent failed", e);
                    return new Found(List.of(), -1);
                }
            }
        });
    }

    /**
     * The texts he typed (the HE segments only), oldest first across all sessions that are a person's
     * conversation (the test of {@link PersonsSession}; a session an engine started is left out).
     *
     * <p>A read that does not answer within {@link StoreReadLimit#SECONDS} throws
     * {@link StoreReadLimit.StoreNotAnsweringException}.</p>
     *
     * @param since the earliest turn time wanted (inclusive), or {@code null} for all
     * @return his texts in the order of the turns that hold them; empty when the lane is off or cannot be read (logged)
     */
    public List<String> hisMessages(Instant since) {
        if (!enabled()) {
            purge();
            return List.of();
        }
        return StoreReadLimit.run(() -> {
            synchronized (store) {
                try {
                    Connection conn = store.sharedConnection();
                    List<String> out = new ArrayList<>();
                    LeftOutSessions leftOut = leftOutSessions(conn);
                    String sql = "SELECT body, session_id FROM transcript_turn"
                        + (since == null ? "" : " WHERE ts >= ?")
                        + " ORDER BY ts ASC, id ASC";
                    try (PreparedStatement ps = conn.prepareStatement(sql)) {
                        if (since != null) {
                            ps.setTimestamp(1, Timestamp.from(since));
                        }
                        try (ResultSet rs = ps.executeQuery()) {
                            while (rs.next()) {
                                if (leftOut.has(rs.getString(2))) {
                                    continue;
                                }
                                out.addAll(decode(decompress(rs.getBytes(1))).getOrDefault(Who.HE, List.of()));
                            }
                        }
                    }
                    return out;
                } catch (Exception e) {
                    log.error("transcript hisMessages failed", e);
                    return List.<String>of();
                }
            }
        });
    }

    /**
     * One message he typed, with the session and turn that hold it and the time of that turn.
     *
     * @param sessionId the session that holds the turn
     * @param turnNo the number of the turn in its session
     * @param ts the time of the turn
     * @param text the message at full length, as stored
     */
    public record TypedMessage(String sessionId, int turnNo, Instant ts, String text) {
    }

    /**
     * Every message he typed, one record per HE segment of every turn, oldest first by (time, id), at full length;
     * sessions an engine started (the test of {@link PersonsSession}) are left out.
     *
     * @param since the earliest turn time wanted (inclusive), or {@code null} for the whole lane
     * @return his messages with their session, turn and time; empty when the lane is off or cannot be read (logged)
     */
    public List<TypedMessage> typedMessages(Instant since) {
        if (!enabled()) {
            purge();
            return List.of();
        }
        return StoreReadLimit.run(() -> {
            synchronized (store) {
                try {
                    Connection conn = store.sharedConnection();
                    List<TypedMessage> out = new ArrayList<>();
                    LeftOutSessions leftOut = leftOutSessions(conn);
                    String sql = "SELECT session_id, turn_no, ts, body FROM transcript_turn"
                        + (since == null ? "" : " WHERE ts >= ?")
                        + " ORDER BY ts ASC, id ASC";
                    try (PreparedStatement ps = conn.prepareStatement(sql)) {
                        if (since != null) {
                            ps.setTimestamp(1, Timestamp.from(since));
                        }
                        try (ResultSet rs = ps.executeQuery()) {
                            while (rs.next()) {
                                if (leftOut.has(rs.getString(1))) {
                                    continue;
                                }
                                Instant at = rs.getTimestamp(3).toInstant();
                                for (String text : decode(decompress(rs.getBytes(4))).getOrDefault(Who.HE, List.of())) {
                                    out.add(new TypedMessage(rs.getString(1), rs.getInt(2), at, text));
                                }
                            }
                        }
                    }
                    return out;
                } catch (Exception e) {
                    log.error("transcript typedMessages failed", e);
                    return List.<TypedMessage>of();
                }
            }
        });
    }

    /**
     * One page of what he typed.
     *
     * @param rows the messages of the page, oldest first by (time, id)
     * @param more whether the lane holds a message after the last row of the page
     */
    public record TypedPage(List<TypedMessage> rows, boolean more) {
    }

    /**
     * One page of the messages he typed, oldest first by (time, id), at full length. Messages of sessions an
     * engine started (the test of {@link PersonsSession}) are not counted in {@code skip} nor held by a page.
     *
     * @param skip how many of his messages (HE segments, in that order) come before the page
     * @param maxRows the most rows the page holds
     * @param maxChars the page stops after the row that makes its text pass this many characters
     * @return the page; empty when the lane is off or cannot be read (logged)
     */
    public TypedPage typedPage(int skip, int maxRows, int maxChars) {
        if (!enabled()) {
            purge();
            return new TypedPage(List.of(), false);
        }
        return StoreReadLimit.run(() -> {
            synchronized (store) {
                try {
                    Connection conn = store.sharedConnection();
                    PageStop from = skip > 0 ? pageStopFor(skip) : null;
                    TypedPage page = from == null ? null : readPage(conn, from, skip, maxRows, maxChars);
                    return page != null ? page : readPage(conn, null, skip, maxRows, maxChars);
                } catch (Exception e) {
                    log.error("transcript typedPage failed", e);
                    return new TypedPage(List.of(), false);
                }
            }
        });
    }

    /** How many turns the last {@link #typedPage} decoded to answer; for the tests of the page memory. */
    int turnsDecodedByLastTypedPage() {
        return lastPageTurnsDecoded;
    }

    /** How many page positions the store remembers now; for the tests of the page memory. */
    int pageStopsHeld() {
        synchronized (pageStops) {
            return pageStops.size();
        }
    }

    /**
     * Reads one page, from the turn a remembered position names or from the start of the lane.
     *
     * @param from where the page starts, or {@code null} to scan from the first turn
     * @return the page; {@code null} when {@code from} is given and its turn is no longer the first turn read
     */
    private TypedPage readPage(Connection conn, PageStop from, int skip, int maxRows, int maxChars) throws Exception {
        List<TypedMessage> rows = new ArrayList<>();
        int passed = from == null ? 0 : skip - from.segment();
        long chars = 0;
        boolean full = false;
        int decoded = 0;
        boolean first = true;
        LeftOutSessions leftOut = leftOutSessions(conn);
        String sql = "SELECT session_id, turn_no, ts, body, id FROM transcript_turn"
            + (from == null ? "" : " WHERE ts > ? OR (ts = ? AND id >= ?)")
            + " ORDER BY ts ASC, id ASC";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            if (from != null) {
                ps.setTimestamp(1, Timestamp.from(from.ts()));
                ps.setTimestamp(2, Timestamp.from(from.ts()));
                ps.setLong(3, from.id());
            }
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Instant at = rs.getTimestamp(3).toInstant();
                    long id = rs.getLong(5);
                    if (first && from != null && !(at.equals(from.ts()) && id == from.id())) {
                        return null;
                    }
                    first = false;
                    if (leftOut.has(rs.getString(1))) {
                        continue;
                    }
                    decoded++;
                    List<String> his = decode(decompress(rs.getBytes(4))).getOrDefault(Who.HE, List.of());
                    for (int index = 0; index < his.size(); index++) {
                        if (passed < skip) {
                            passed++;
                            continue;
                        }
                        if (full) {
                            rememberPageStop(skip + rows.size(), new PageStop(at, id, index));
                            lastPageTurnsDecoded = decoded;
                            return new TypedPage(rows, true);
                        }
                        rows.add(new TypedMessage(rs.getString(1), rs.getInt(2), at, his.get(index)));
                        chars += his.get(index).length();
                        full = rows.size() >= maxRows || chars > maxChars;
                    }
                }
            }
        }
        if (from != null && first) {
            return null;
        }
        lastPageTurnsDecoded = decoded;
        return new TypedPage(rows, false);
    }

    private PageStop pageStopFor(int skip) {
        synchronized (pageStops) {
            return pageStops.get(skip);
        }
    }

    private void rememberPageStop(int skip, PageStop stop) {
        synchronized (pageStops) {
            pageStops.remove(skip);
            pageStops.put(skip, stop);
            while (pageStops.size() > MAX_PAGE_STOPS) {
                pageStops.remove(pageStops.keySet().iterator().next());
            }
        }
    }

    /** Forgets the positions at or after a turn's time: a turn stored there moves every message behind it. */
    private void forgetPageStopsFrom(Instant ts) {
        synchronized (pageStops) {
            pageStops.values().removeIf(stop -> !stop.ts().isBefore(ts));
        }
    }

    private void forgetAllPageStops() {
        synchronized (pageStops) {
            pageStops.clear();
        }
    }

    /**
     * One session the lane holds.
     *
     * @param sessionId the session
     * @param client the client that held it (the first turn's)
     * @param first when its first turn ended
     * @param last when its latest turn ended
     * @param turns how many turns it holds
     * @param title the latest name the agent program gave the session, when it sent one; else the
     *     first words he typed in it with injected blocks left out, clipped; empty when neither exists
     */
    public record SessionRow(String sessionId, String client, Instant first, Instant last, int turns, String title) {
    }

    /**
     * The sessions held, the most recently active first; empty when the lane is off or cannot be read (logged).
     *
     * <p>A read that does not answer within {@link StoreReadLimit#SECONDS} throws
     * {@link StoreReadLimit.StoreNotAnsweringException}, never an empty or 'could not check'
     * answer.</p>
     */
    public List<SessionRow> sessions(int limit) {
        if (!enabled()) {
            purge();
            return List.of();
        }
        return StoreReadLimit.run(() -> {
            synchronized (store) {
                try {
                    Connection conn = store.sharedConnection();
                    List<SessionRow> rows = new ArrayList<>();
                    String sql = "SELECT session_id, MIN(client), MIN(ts), MAX(ts), COUNT(*) FROM transcript_turn"
                        + " GROUP BY session_id ORDER BY MAX(ts) DESC LIMIT ?";
                    try (PreparedStatement ps = conn.prepareStatement(sql)) {
                        ps.setInt(1, Math.max(1, limit));
                        try (ResultSet rs = ps.executeQuery()) {
                            while (rs.next()) {
                                rows.add(new SessionRow(rs.getString(1), rs.getString(2), rs.getTimestamp(3).toInstant(),
                                    rs.getTimestamp(4).toInstant(), rs.getInt(5), ""));
                            }
                        }
                    }
                    List<SessionRow> titled = new ArrayList<>();
                    for (SessionRow row : rows) {
                        String title = titleOfSession(conn, row.sessionId());
                        titled.add(new SessionRow(row.sessionId(), row.client(), row.first(), row.last(), row.turns(), title));
                    }
                    return titled;
                } catch (Exception e) {
                    log.error("transcript sessions failed", e);
                    return List.of();
                }
            }
        });
    }

    /** The latest name the program gave the session, or empty when none did (28hb-228). */
    private static String ownNameOf(Connection conn, String sessionId) throws Exception {
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT session_name FROM transcript_turn WHERE session_id = ? AND session_name IS NOT NULL ORDER BY turn_no DESC LIMIT 1")) {
            ps.setString(1, sessionId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getString(1) : "";
            }
        }
    }

    /**
     * The title of a session: the first typed message of its first turn that has text left once every injected block
     * (a tag and everything up to its matching closing tag) is removed, clipped; empty when none has.
     */
    private static String titleOf(List<String> typed) {
        java.util.regex.Pattern injected = java.util.regex.Pattern.compile("<([a-z][a-z0-9_-]*)>.*?</\\1>", java.util.regex.Pattern.DOTALL);
        for (String message : typed) {
            String leftover = injected.matcher(message).replaceAll("").strip();
            if (!leftover.isEmpty()) {
                return clip(leftover, 0);
            }
        }
        return "";
    }

    /**
     * The title the listing of sessions shows for a session: the latest name the program gave it, else
     * the first words he typed in its first turn; empty when neither exists. The one place that builds
     * it, so a session is judged alike in the listing and in every reader of his words.
     */
    private static String titleOfSession(Connection conn, String sessionId) throws Exception {
        String title = ownNameOf(conn, sessionId);
        if (title.isEmpty()) {
            List<TurnText> first = turnsOf(conn, sessionId, 1);
            title = first.isEmpty() ? "" : titleOf(first.get(0).his());
        }
        return title;
    }

    /**
     * The sessions one read leaves out because they are not a person's conversation, by the reason.
     *
     * @param byClient the sessions whose client fails the shared test of {@link PersonsSession}
     * @param byTitle the sessions whose client passes and whose title fails it
     */
    private record LeftOutSessions(Set<String> byClient, Set<String> byTitle) {

        /** Whether the session is left out, by either reason. */
        boolean has(String sessionId) {
            return byClient.contains(sessionId) || byTitle.contains(sessionId);
        }
    }

    /**
     * Judges every session of the lane exactly as {@link #sessions(int)} feeds the listing: the client is
     * the least client of the session, the client rule is applied first, then the title the listing
     * would show; the first turn is decoded only for a session whose client passes.
     */
    private static LeftOutSessions leftOutSessions(Connection conn) throws Exception {
        Set<String> byClient = new LinkedHashSet<>();
        Set<String> byTitle = new LinkedHashSet<>();
        Map<String, String> passing = new LinkedHashMap<>();
        try (Statement s = conn.createStatement();
                ResultSet rs = s.executeQuery(
                    "SELECT session_id, MIN(client) FROM transcript_turn GROUP BY session_id")) {
            while (rs.next()) {
                if (PersonsSession.isPersons(rs.getString(2), "")) {
                    passing.put(rs.getString(1), rs.getString(2));
                } else {
                    byClient.add(rs.getString(1));
                }
            }
        }
        for (Map.Entry<String, String> session : passing.entrySet()) {
            if (!PersonsSession.isPersons(session.getValue(), titleOfSession(conn, session.getKey()))) {
                byTitle.add(session.getKey());
            }
        }
        return new LeftOutSessions(byClient, byTitle);
    }

    /**
     * What the readers of his words leave out, in typed messages (HE segments).
     *
     * @param byClient messages of sessions whose client fails the shared test of {@link PersonsSession}
     * @param byTitle messages of sessions whose client passes and whose title fails it
     */
    public record LeftOut(int byClient, int byTitle) {
    }

    /**
     * How many typed messages the readers of his words leave out over the whole lane, by the reason.
     *
     * @return the counts; zeros when the lane is off or cannot be read (logged)
     */
    public LeftOut leftOutOfHis() {
        if (!enabled()) {
            return new LeftOut(0, 0);
        }
        return StoreReadLimit.run(() -> {
            synchronized (store) {
                try {
                    Connection conn = store.sharedConnection();
                    LeftOutSessions leftOut = leftOutSessions(conn);
                    int byClient = 0;
                    int byTitle = 0;
                    try (Statement s = conn.createStatement();
                            ResultSet rs = s.executeQuery("SELECT session_id, body FROM transcript_turn")) {
                        while (rs.next()) {
                            boolean client = leftOut.byClient().contains(rs.getString(1));
                            if (client || leftOut.byTitle().contains(rs.getString(1))) {
                                int segments = decode(decompress(rs.getBytes(2))).getOrDefault(Who.HE, List.of()).size();
                                if (client) {
                                    byClient += segments;
                                } else {
                                    byTitle += segments;
                                }
                            }
                        }
                    }
                    return new LeftOut(byClient, byTitle);
                } catch (Exception e) {
                    log.error("transcript leftOutOfHis failed", e);
                    return new LeftOut(0, 0);
                }
            }
        });
    }

    /**
     * One stored turn, in full.
     *
     * @param turnNo the turn within its session
     * @param ts when it ended
     * @param his what he typed, verbatim, one entry per message
     * @param agent what the agent said, verbatim
     * @param tools one line per tool call
     */
    public record TurnText(int turnNo, Instant ts, List<String> his, List<String> agent, List<String> tools) {
    }

    /**
     * Every turn of {@code sessionId} in order, in full (not clipped); empty when the lane holds none, is off or cannot be read.
     *
     * <p>A read that does not answer within {@link StoreReadLimit#SECONDS} throws
     * {@link StoreReadLimit.StoreNotAnsweringException}, never an empty or 'could not check'
     * answer.</p>
     */
    public List<TurnText> turnsOf(String sessionId) {
        if (!enabled()) {
            return List.of();
        }
        return StoreReadLimit.run(() -> {
            synchronized (store) {
                try {
                    return turnsOf(store.sharedConnection(), sessionId, Integer.MAX_VALUE);
                } catch (Exception e) {
                    log.error("transcript turns failed", e);
                    return List.of();
                }
            }
        });
    }

    /**
     * The last turns of one session and the count of all of them.
     *
     * @param turns the last turns asked for, the oldest of them first
     * @param of how many turns the session holds; 0 for a session the lane does not hold
     */
    public record LastTurns(List<TurnText> turns, int of) {
    }

    /**
     * The last {@code last} turns of {@code sessionId} in order, in full, and how many turns it holds (28h-bugfixes K7). Only the turns
     * asked for are read and decoded: a summary asks for the last few turns of a conversation, and reading the whole of a long one each
     * time to keep those few cost the whole of it. No turns and a count of 0 when the lane holds none, is off or cannot be read.
     *
     * <p>A read that does not answer within {@link StoreReadLimit#SECONDS} throws
     * {@link StoreReadLimit.StoreNotAnsweringException}, never an empty or 'could not check'
     * answer.</p>
     */
    public LastTurns lastTurnsOf(String sessionId, int last) {
        if (!enabled()) {
            return new LastTurns(List.of(), 0);
        }
        return StoreReadLimit.run(() -> {
            synchronized (store) {
                try {
                    Connection conn = store.sharedConnection();
                    int of = 0;
                    try (PreparedStatement ps = conn.prepareStatement("SELECT COUNT(*) FROM transcript_turn WHERE session_id = ?")) {
                        ps.setString(1, sessionId);
                        try (ResultSet rs = ps.executeQuery()) {
                            if (rs.next()) {
                                of = rs.getInt(1);
                            }
                        }
                    }
                    List<TurnText> inOrder = new ArrayList<>(turnsOf(conn, sessionId, Math.max(1, last), true));
                    java.util.Collections.reverse(inOrder);
                    return new LastTurns(inOrder, of);
                } catch (Exception e) {
                    log.error("transcript last turns failed", e);
                    return new LastTurns(List.of(), 0);
                }
            }
        });
    }

    private static List<TurnText> turnsOf(Connection conn, String sessionId, int limit) throws Exception {
        return turnsOf(conn, sessionId, limit, false);
    }

    /** The first {@code limit} turns of a session in order, or its last ones, the newest first: the one place a stored turn is decoded in full. */
    private static List<TurnText> turnsOf(Connection conn, String sessionId, int limit, boolean newestFirst) throws Exception {
        List<TurnText> turns = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT turn_no, ts, body FROM transcript_turn WHERE session_id = ? ORDER BY turn_no" + (newestFirst ? " DESC" : "") + " LIMIT ?")) {
            ps.setString(1, sessionId);
            ps.setInt(2, limit);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Map<Who, List<String>> segments = decode(decompress(rs.getBytes(3)));
                    turns.add(new TurnText(rs.getInt(1), rs.getTimestamp(2).toInstant(), segments.getOrDefault(Who.HE, List.of()),
                        segments.getOrDefault(Who.AGENT, List.of()), segments.getOrDefault(Who.TOOL, List.of())));
                }
            }
        }
        return turns;
    }

    /**
     * Turns held; {@code -1} when the count could not be read, which is never a clean zero.
     *
     * <p>A read that does not answer within {@link StoreReadLimit#SECONDS} throws
     * {@link StoreReadLimit.StoreNotAnsweringException}, never an empty or 'could not check'
     * answer.</p>
     */
    public long count() {
        return StoreReadLimit.run(() -> {
            synchronized (store) {
                try {
                    return countTurns(store.sharedConnection());
                } catch (Exception e) {
                    log.error("transcript count failed", e);
                    return -1L;
                }
            }
        });
    }

    /** Removes every transcript row, and only those. Returns how many turns went. */
    public int purge() {
        forgetAllPageStops();
        synchronized (store) {
            try {
                Connection conn = store.sharedConnection();
                int turns;
                try (Statement s = conn.createStatement()) {
                    s.executeUpdate("DELETE FROM transcript_term");
                    s.executeUpdate("DELETE FROM transcript_his_term");
                    turns = s.executeUpdate("DELETE FROM transcript_turn");
                }
                if (turns > 0) {
                    log.info("transcript lane is off: {} turn(s) removed", turns);
                }
                return turns;
            } catch (Exception e) {
                log.error("transcript purge failed", e);
                return -1;
            }
        }
    }

    // --- ranking -------------------------------------------------------------------------

    private List<Hit> rank(Connection conn, List<String> terms, long turns, int limit) throws Exception {
        String in = String.join(",", Collections.nCopies(terms.size(), "?"));
        Map<String, Integer> docFreq = new HashMap<>();
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT term, COUNT(*) FROM transcript_term WHERE term IN (" + in
                    + ") GROUP BY term")) {
            for (int i = 0; i < terms.size(); i++) {
                ps.setString(i + 1, terms.get(i));
            }
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    docFreq.put(rs.getString(1), rs.getInt(2));
                }
            }
        }
        List<String> used = new ArrayList<>();
        Map<String, Double> idf = new HashMap<>();
        for (String t : terms) {
            Integer df = docFreq.get(t);
            if (df == null) {
                continue;
            }
            if (turns >= RARITY_NEEDS_TURNS && !LexicalIndex.discriminates(df, (int) turns)) {
                continue;
            }
            used.add(t);
            idf.put(t, Math.log(1.0 + (double) turns / df));
        }
        if (used.isEmpty()) {
            return List.of();
        }
        String usedIn = String.join(",", Collections.nCopies(used.size(), "?"));
        Map<Long, double[]> scores = new LinkedHashMap<>();
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT turn_id, term FROM transcript_term WHERE term IN (" + usedIn + ")")) {
            for (int i = 0; i < used.size(); i++) {
                ps.setString(i + 1, used.get(i));
            }
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    double[] s = scores.computeIfAbsent(rs.getLong(1), k -> new double[2]);
                    s[0] += 1;
                    s[1] += idf.get(rs.getString(2));
                }
            }
        }
        int needed = Math.max(1, (used.size() + 1) / 2);
        List<Map.Entry<Long, double[]>> candidates = new ArrayList<>();
        for (Map.Entry<Long, double[]> e : scores.entrySet()) {
            if (e.getValue()[0] >= needed) {
                candidates.add(e);
            }
        }
        candidates.sort(Comparator
            .<Map.Entry<Long, double[]>>comparingDouble(e -> -e.getValue()[0])
            .thenComparingDouble(e -> -e.getValue()[1])
            .thenComparing(e -> -e.getKey()));
        int take = Math.min(candidates.size(), limit * 3);
        List<Long> ids = new ArrayList<>();
        for (int i = 0; i < take; i++) {
            ids.add(candidates.get(i).getKey());
        }
        if (ids.isEmpty()) {
            return List.of();
        }
        String idIn = String.join(",", Collections.nCopies(ids.size(), "?"));
        Map<Long, Object[]> rows = new HashMap<>();
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT id, session_id, turn_no, ts, body FROM transcript_turn WHERE id IN ("
                    + idIn + ")")) {
            for (int i = 0; i < ids.size(); i++) {
                ps.setLong(i + 1, ids.get(i));
            }
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    rows.put(rs.getLong(1), new Object[] {rs.getString(2), rs.getInt(3),
                        rs.getTimestamp(4).toInstant(), rs.getBytes(5)});
                }
            }
        }
        List<Hit> hits = new ArrayList<>();
        for (Long id : ids) {
            Object[] row = rows.get(id);
            if (row == null) {
                continue;
            }
            Map<Who, List<String>> segments = decode(decompress((byte[]) row[3]));
            Hit hit = bestSegment((String) row[0], (int) row[1], (Instant) row[2], segments,
                used, (int) scores.get(id)[0]);
            if (hit != null) {
                hits.add(hit);
            }
            if (hits.size() >= limit) {
                break;
            }
        }
        return hits;
    }

    private static Hit bestSegment(String session, int turnNo, Instant ts,
            Map<Who, List<String>> segments, List<String> terms, int matched) {
        Set<String> wanted = new LinkedHashSet<>(terms);
        Hit best = null;
        int bestOverlap = 0;
        for (Who who : new Who[] {Who.HE, Who.AGENT, Who.TOOL}) {
            for (String segment : segments.getOrDefault(who, List.of())) {
                int overlap = 0;
                Set<String> present = new LinkedHashSet<>(LexicalIndex.tokenize(segment));
                for (String t : wanted) {
                    if (present.contains(t)) {
                        overlap++;
                    }
                }
                if (overlap > bestOverlap) {
                    bestOverlap = overlap;
                    best = new Hit(session, turnNo, ts, who,
                        clip(segment, firstMatchAt(segment, wanted)), matched);
                }
            }
        }
        return best;
    }

    private static int firstMatchAt(String segment, Set<String> wanted) {
        String lower = segment.toLowerCase(Locale.ROOT);
        int at = Integer.MAX_VALUE;
        for (String t : wanted) {
            int i = lower.indexOf(t);
            if (i >= 0 && i < at) {
                at = i;
            }
        }
        return at == Integer.MAX_VALUE ? 0 : at;
    }

    private static String clip(String text, int around) {
        String t = text.strip().replaceAll("\\s+", " ");
        if (t.length() <= QUOTE_CHARS) {
            return t;
        }
        int from = Math.max(0, Math.min(around, t.length() - QUOTE_CHARS) - QUOTE_CHARS / 4);
        from = Math.max(0, Math.min(from, t.length() - QUOTE_CHARS));
        String cut = t.substring(from, from + QUOTE_CHARS);
        return (from > 0 ? "…" : "") + cut + (from + QUOTE_CHARS < t.length() ? "…" : "");
    }

    private static String normalise(String text) {
        return text.toLowerCase(Locale.ROOT).replaceAll("[\\s\"'“”‘’`]+", " ").strip();
    }

    // --- terms, text and compression -----------------------------------------------------

    private static List<String> cueTerms(String cue) {
        return tokensOf(cue, MAX_CUE_TERMS);
    }

    private static List<String> tokensOf(String text, int max) {
        Set<String> out = new LinkedHashSet<>();
        for (String t : LexicalIndex.tokenize(text)) {
            if (t.length() >= MIN_TERM_CHARS && t.length() <= MAX_TERM_CHARS) {
                out.add(t);
                if (out.size() >= max) {
                    break;
                }
            }
        }
        return new ArrayList<>(out);
    }

    private static Set<String> termsOf(Turn turn) {
        StringBuilder sb = new StringBuilder(turn.his()).append(' ').append(turn.agent());
        for (String tool : turn.tools()) {
            sb.append(' ').append(tool);
        }
        return new LinkedHashSet<>(tokensOf(sb.toString(), MAX_TERMS_PER_TURN));
    }

    private static int charsOf(Turn turn) {
        int n = turn.his().length() + turn.agent().length();
        for (String t : turn.tools()) {
            n += t.length();
        }
        return n;
    }

    private static String encode(Turn turn) {
        StringBuilder sb = new StringBuilder();
        if (!turn.his().isEmpty()) {
            sb.append(Who.HE.code()).append(turn.his()).append(SEGMENT_END);
        }
        if (!turn.agent().isEmpty()) {
            sb.append(Who.AGENT.code()).append(turn.agent()).append(SEGMENT_END);
        }
        for (String tool : turn.tools()) {
            sb.append(Who.TOOL.code()).append(tool).append(SEGMENT_END);
        }
        return sb.toString();
    }

    private static Map<Who, List<String>> decode(String text) {
        Map<Who, List<String>> out = new LinkedHashMap<>();
        for (String segment : text.split(String.valueOf(SEGMENT_END))) {
            if (segment.isEmpty()) {
                continue;
            }
            Who who = Who.of(segment.charAt(0));
            if (who != null) {
                out.computeIfAbsent(who, k -> new ArrayList<>()).add(segment.substring(1));
            }
        }
        return out;
    }

    static byte[] compress(String text) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (GZIPOutputStream gz = new GZIPOutputStream(bytes)) {
            gz.write(text.getBytes(StandardCharsets.UTF_8));
        }
        return bytes.toByteArray();
    }

    static String decompress(byte[] packed) throws IOException {
        try (GZIPInputStream gz = new GZIPInputStream(new ByteArrayInputStream(packed))) {
            return new String(gz.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static long countTurns(Connection conn) throws Exception {
        try (Statement s = conn.createStatement();
             ResultSet rs = s.executeQuery("SELECT COUNT(*) FROM transcript_turn")) {
            return rs.next() ? rs.getLong(1) : 0L;
        }
    }
}
