package org.jawata.mcp.agent;

import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.function.Supplier;

import org.jawata.mcp.complete.CompletionModel;
import org.jawata.mcp.complete.CompletionModelSlot;
import org.jawata.mcp.complete.Dictionary;
import org.jawata.mcp.complete.HisMessages;
import org.jawata.mcp.complete.HisWordCounts;
import org.jawata.mcp.complete.NameFeed;
import org.jawata.mcp.complete.NextWords;
import org.jawata.mcp.complete.ProjectNames;
import org.jawata.mcp.knowledge.TranscriptStore;
import org.jawata.mcp.protocol.JsonRpcMessage;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * The door of the completion package (step 3.1b): the one class outside {@code org.jawata.mcp.complete} that refers to it. It answers
 * the request {@code _jawata/complete} from the person's channel with the words to offer after the text before the cursor, his own
 * words first and the loaded projects' names after. A hire's channel is answered as for a method that does not exist: a hired agent
 * has no input to complete. While no store or no names are installed the answer is an empty list, never an error.
 *
 * <p>The package itself knows no store and no model: it reads his messages and the project names through the two small readers
 * this class owns, each with a generation that {@link #connectionOpened()} raises, so the counts and the names are rebuilt once per
 * connection of the host and not once per request.</p>
 */
public final class CompletionDoor {

    /** The most candidates one request answers. */
    public static final int CANDIDATE_LIMIT = 20;

    private static final String METHOD = "_jawata/complete";

    /** The notification that carries one grey word to the chat. */
    private static final String WORD_METHOD = "_jawata/complete/word";
    /** The notification that tells the chat a typo of the typed text was corrected. */
    private static final String CORRECTION_METHOD = "_jawata/complete/correction";

    /** The letters at the end of a text: the word being typed. */
    private static final java.util.regex.Pattern TRAILING_LETTERS = java.util.regex.Pattern.compile("\\p{L}+$");

    private static final int METHOD_NOT_FOUND = -32601;

    private static final int INVALID_PARAMS = -32602;

    private static final ObjectMapper JSON = new ObjectMapper();

    /** The monotonic time the connection opened: the zero of the timing line's arrived figure. */
    private volatile long connectedAt = System.nanoTime();
    /** The last timing line the door wrote, and how many it has written; read by the tests. */
    private volatile String lastTiming;
    private final java.util.concurrent.atomic.AtomicInteger timingLines = new java.util.concurrent.atomic.AtomicInteger();

    private static final class Holder {
        private static final CompletionDoor SHARED = new CompletionDoor();
    }

    private volatile Supplier<TranscriptStore> store;
    private volatile Supplier<Iterable<String>> names;
    private final His his = new His();
    private final Names projectNames = new Names();
    private final NextWords words;
    private final Dictionary dictionary;
    /** The ranked English words: the known words of the typo rules (28i 3.6 W29). */
    private final org.jawata.mcp.complete.RankedWords rankedWords;
    private final HisWordCounts hisCounts;
    private final ProjectNames knownNames;
    private final CompletionModelSlot modelSlot = new CompletionModelSlot();
    /** Changed only inside the synchronized chat methods; volatile because the feed thread reads it under the model lock. */
    private volatile int openChats;

    /** The connections whose model flag is off, by identity; changed and read only under this door's monitor. */
    private final java.util.Set<Object> modelOff = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());

    /** The connections whose list flag is off, by identity; changed and read only under this door's monitor. */
    private final java.util.Set<Object> listOff = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());

    /** Whether the answer at a space after a typed word may correct it; on by default. */
    private volatile boolean typoCorrection = true;

    /** Guards the word list: its state is read and changed one request at a time. */
    private final Object wordsLock = new Object();

    /** Guards the model: one request at a time uses it, and a model is never closed under a running request. */
    private final Object modelLock = new Object();

    /** Whether the model is not held: true at the start, after a release and after the last chat closed; read and changed only under the model lock. */
    private boolean modelReleased = true;

    /** The ticket of the newest request of this door; a request whose ticket is lower is superseded. */
    private final AtomicLong tickets = new AtomicLong();

    /** The most ids the background feed gives the model in one go; the model lock is free between two slices. */
    static final int FEED_SLICE_IDS = 8;

    /** Guards the kept context, the feed ticket and the feed thread's running flag. */
    private final Object contextLock = new Object();

    /** The user's last message kept for the background feed; guarded by {@code contextLock}. */
    private String keptUser = "";

    /** The agent's last answer kept for the background feed; guarded by {@code contextLock}. */
    private String keptAgent = "";

    /** The newest feed ticket; a feed whose ticket is lower is replaced. Written under {@code contextLock}. */
    private volatile long feedTicket;

    /** Whether the feed thread is alive and looking for work; guarded by {@code contextLock}. */
    private boolean feedRunning;

    /** How many requests of this door are inside {@code answer}; the feed gives way to them. */
    private final java.util.concurrent.atomic.AtomicInteger requestsInFlight = new java.util.concurrent.atomic.AtomicInteger();

    /** Woken when a request leaves {@code answer}, so a waiting feed goes on. */
    private final Object flightLock = new Object();

    /** A door with no store and no names installed. */
    public CompletionDoor() {
        this(null, null);
    }

    /** A door over the given suppliers; either may be {@code null} while nothing is installed. */
    public CompletionDoor(Supplier<TranscriptStore> store, Supplier<Iterable<String>> names) {
        this.store = store;
        this.names = names;
        ProjectNames known = new ProjectNames(projectNames);
        this.knownNames = known;
        this.hisCounts = new HisWordCounts(his);
        this.dictionary = Dictionary.bundled();
        this.rankedWords = org.jawata.mcp.complete.RankedWords.bundled();
        this.words = new NextWords(List.of(hisCounts, known, rankedWords), known, dictionary);
    }

    /** The door of this process. */
    public static CompletionDoor shared() {
        return Holder.SHARED;
    }

    /** Hands the shared door the transcript store its words of his are read from; {@code null} takes it away. */
    public static void installStore(Supplier<TranscriptStore> store) {
        CompletionDoor door = shared();
        door.store = store;
        door.connectionOpened();
    }

    /** Hands the shared door the project names it offers; {@code null} takes them away. */
    public static void installNames(Supplier<Iterable<String>> names) {
        CompletionDoor door = shared();
        door.names = names;
        door.connectionOpened();
    }

    /** The logger of the completion door: the background build of the word counts and names logs its failures here. */
    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger(CompletionDoor.class);

    /**
     * Raises the generation of both readers and starts, on a daemon thread, the build of his word counts and of the
     * project names, so the next request does not pay for them; a failure of that build is logged and never reaches the
     * connection.
     */
    public void connectionOpened() {
        his.generation.incrementAndGet();
        projectNames.generation.incrementAndGet();
        connectedAt = System.nanoTime();
        Thread build = new Thread(() -> {
            try {
                hisCounts.counts();
                knownNames.containsIgnoringCase("");
            } catch (RuntimeException e) {
                LOG.warn("completion build of his word counts and names failed", e);
            }
        }, "jawata-completion-build");
        build.setDaemon(true);
        build.start();
    }

    /**
     * The answer to a {@code _jawata/complete} request received from {@code from}. Method not found from any channel but the
     * person's; invalid params when {@code before} is not text.
     *
     * <p>Request fields: {@code before} and {@code prefix} (the word candidates of 3.4a); for grey text also
     * {@code requestId} (number), {@code typed} (the whole input up to the caret), {@code context} ({@code user} and
     * {@code agent}, both optional text) and {@code stream} (boolean, default true). The reply holds {@code candidates}, at
     * most {@link #CANDIDATE_LIMIT}, computed on the typed text alone. With letters typed the model is asked every time and its candidates
     * come after the project names and his counts, and before the rest of the word list; without letters the model is asked only when the list shows no candidate.</p>
     *
     * <p>A request without {@code requestId} answers {@code candidates} only: no phrase, no correction, no notification,
     * and it takes no ticket, so it stops no running request. A streaming request (with {@code requestId}, {@code stream}
     * not false) takes a ticket, so a newer one stops it; it sends one {@code _jawata/complete/word} notification
     * {@code {requestId, index, word, last}} for each grey word as soon as it is computed, and the grey text ends at the end of the
     * sentence (full stop, question mark, exclamation mark, line break) with a safety limit of 40 words; with the typo correction on, at most one
     * {@code _jawata/complete/correction} notification {@code {requestId, from, to}} before its first word (rule one of that correction is sent without waiting for the model; rule two waits for the model); its reply adds
     * {@code requestId}, {@code done} true and {@code phrase}, the sent words joined. With no notifier nothing is sent and
     * {@code phrase} holds the whole phrase. A request with {@code stream} false sends nothing, makes no correction, takes
     * no ticket, and replies {@code requestId}, {@code done} true and the whole {@code phrase}: the grey text ends at the end of the
     * sentence (full stop, question mark, exclamation mark, line break) with a safety limit of 40 words. A {@code typed} of only blanks asks the model nothing and replies {@code candidates}, {@code requestId} and
     * {@code done}. The model's text is {@code context.user}, {@code context.agent}, then {@code typed}, a blank line apart; a candidate request with {@code context} asks the model with the same text as the phrase request.</p>
     *
     * <p>Two flags of the connection the request comes from switch parts of the answer: the list flag and the model flag, both on
     * for a connection the door has no flags for (and for a null connection). With the list flag off {@code candidates} is the empty
     * array. With the model flag off no {@code phrase} and no word notification is answered and the model is not asked. A request
     * carries no flags of its own: a {@code useList} or {@code useModel} field in it is ignored, and a request never loads
     * or releases the model for another connection; only {@link #flagsChanged(Object, boolean, boolean)} and
     * {@link #chatClosed(Object)} release it, and only when no open chat wants it.</p>
     *
     * <p>The two flags are set once per connection, outside any completion request, by the request
     * {@code _jawata/complete/flags} with the boolean params {@code useList} and {@code useModel} (host channel only, answered with
     * an empty result), which the server hands to {@link #flagsChanged(Object, boolean, boolean)}; with the model flag off a chat opened
     * loads, warms and feeds nothing.</p>
     *
     * <p>Each answer that is not an error writes one {@code complete-timing} INFO line with the request, its kind, and the
     * milliseconds of arrival, rule one, the model lock, the first word and the end, and the ids fed under the lock.</p>
     *
     * @param id the request id
     * @param params the request params
     * @param from the channel the request arrived on
     * @param notifier takes each notification of the wire; null sends none
     * @param connection the connection the request comes from, by identity, whose two flags answer it; null or a connection with no flags counts as on for both
     * @return the response
     */
    public JsonRpcMessage answer(Object id, JsonNode params, Channel from, java.util.function.Consumer<JsonRpcMessage> notifier, Object connection) {
        requestsInFlight.incrementAndGet();
        try {
            return answerRequest(id, params, from, notifier, connection);
        } finally {
            requestsInFlight.decrementAndGet();
            synchronized (flightLock) {
                flightLock.notifyAll();
            }
        }
    }

    /** The loaded model of the slot; a model released while no open chat wanted it is loaded again first when a chat is open. */
    private AutoCloseable heldModel() {
        boolean chatOpen;
        synchronized (this) {
            chatOpen = openChats > 0;
        }
        synchronized (modelLock) {
            if (modelReleased && chatOpen) {
                modelReleased = false;
                modelSlot.chatOpened();
            }
            return modelSlot.current();
        }
    }

    /** The body of {@link #answer(Object, JsonNode, Channel, java.util.function.Consumer, Object)}, run while the request counts as in flight. */
    private JsonRpcMessage answerRequest(Object id, JsonNode params, Channel from, java.util.function.Consumer<JsonRpcMessage> notifier, Object connection) {
        long arrival = System.nanoTime();
        if (from != Channel.HOST) {
            return JsonRpcMessage.errorResponse(id, METHOD_NOT_FOUND, "Method not found: " + METHOD, null);
        }
        JsonNode before = params == null ? null : params.get("before");
        if (before == null || !before.isTextual()) {
            return JsonRpcMessage.errorResponse(id, INVALID_PARAMS, "before must be text", null);
        }
        JsonNode prefixNode = params.get("prefix");
        String prefix = prefixNode != null && prefixNode.isTextual() ? prefixNode.asText() : null;
        JsonNode requestId = params.get("requestId");
        boolean wire = requestId != null && requestId.isNumber();
        JsonNode typedNode = params.get("typed");
        String typed = wire && typedNode != null && typedNode.isTextual() ? typedNode.asText() : before.asText();
        JsonNode streamNode = params.get("stream");
        boolean streaming = wire && !(streamNode != null && streamNode.isBoolean() && !streamNode.asBoolean());
        boolean listOn;
        boolean modelOn;
        synchronized (this) {
            listOn = !listOff.contains(connection);
            modelOn = !modelOff.contains(connection);
        }
        final long[] firstWordAt = {-1L};
        if (notifier != null) {
            java.util.function.Consumer<JsonRpcMessage> original = notifier;
            notifier = message -> {
                if (firstWordAt[0] < 0 && WORD_METHOD.equals(message.getMethod())) {
                    firstWordAt[0] = System.nanoTime();
                }
                original.accept(message);
            };
        }
        long ticket = streaming ? tickets.incrementAndGet() : 0L;
        java.util.function.BooleanSupplier superseded = streaming ? () -> tickets.get() > ticket : () -> false;
        boolean hasLetters = prefix != null && !prefix.isEmpty();
        boolean hasText = typed.chars().anyMatch(c -> !Character.isWhitespace(c));
        boolean asksTypo = streaming && hasText && typoCorrection && !superseded.getAsBoolean();
        // rule one needs no model, so it is sent before the model lock is taken
        Correction fix = asksTypo ? correctionOf(typed, null) : null;
        long correctionReady = asksTypo ? millisSince(arrival) : -1L;
        if (fix != null && notifier != null && !superseded.getAsBoolean()) {
            sendCorrection(requestId, fix, notifier);
        }
        AutoCloseable held = modelOn ? heldModel() : null;
        // rule two waits for the model, and runs only when rule one gave no correction and the model is on
        if (fix == null && asksTypo && modelOn) {
            fix = correctionOf(typed, held);
            if (fix != null && notifier != null && !superseded.getAsBoolean()) {
                sendCorrection(requestId, fix, notifier);
            }
        }
        String text = fix == null ? before.asText() : fix.corrected();
        List<String> shown = List.of();
        if (listOn) {
            synchronized (wordsLock) {
                shown = words.complete(text, prefix, CANDIDATE_LIMIT);
            }
        }
        String phrase = null;
        long lockAcquired = millisSince(arrival);
        long fedBefore = -1L;
        long fedAfter = -1L;
        synchronized (modelLock) {
            fedBefore = held instanceof CompletionModel counted ? counted.words().fedIds() : -1L;
            boolean asksModel = hasText && (hasLetters || !showsCandidate(shown, prefix));
            if (listOn && !superseded.getAsBoolean() && asksModel && held instanceof CompletionModel model) {
                List<String> fromModel = model.words().candidates(modelText(params.get("context"), text), hasLetters ? prefix : "", CANDIDATE_LIMIT);
                if (!fromModel.isEmpty()) {
                    shown = hasLetters ? mergeCandidates(shown, fromModel, prefix) : fromModel;
                }
            }
            if (wire && hasText && !superseded.getAsBoolean()) {
                String typedNow = fix == null ? typed : fix.corrected();
                String letters = trailingLetters(typedNow);
                String modelText = modelText(params.get("context"), typedNow);
                String modelBefore = modelText.substring(0, modelText.length() - letters.length());
                if (streaming) {
                    phrase = streamedPhrase(held, modelBefore, letters, typedNow, requestId, superseded, notifier);
                } else {
                    phrase = phraseText(held, modelBefore, letters, superseded);
                }
            }
            fedAfter = held instanceof CompletionModel counted ? counted.words().fedIds() : -1L;
        }
        if (superseded.getAsBoolean() && notifier == null) {
            phrase = null;
        }
        ArrayNode candidates = JSON.createArrayNode();
        shown.forEach(candidates::add);
        ObjectNode result = JSON.createObjectNode();
        result.set("candidates", candidates);
        if (phrase != null) {
            result.put("phrase", phrase);
        }
        if (wire) {
            result.set("requestId", requestId);
            result.put("done", true);
        }
        long done = millisSince(arrival);
        long contextIds = fedBefore < 0 || fedAfter <= fedBefore ? -1L : fedAfter - fedBefore;
        long firstWord = firstWordAt[0] < 0 ? -1L : (firstWordAt[0] - arrival) / 1_000_000L;
        logTiming(String.format("complete-timing request=%s kind=%s arrived=%d correction-ready=%d lock-acquired=%d first-word=%d done=%d context-ids=%d",
            wire ? requestId.asText() : "none", wire ? "phrase" : "candidates", (arrival - connectedAt) / 1_000_000L,
            correctionReady, lockAcquired, firstWord, done, contextIds));
        return JsonRpcMessage.successResponse(id, result);
    }

    /** The letters at the end of a text, the part of a word being typed; empty when the text ends in a non-letter. */
    private static String trailingLetters(String text) {
        java.util.regex.Matcher m = TRAILING_LETTERS.matcher(text);
        return m.find() ? m.group() : "";
    }

    /**
     * The text the model reads: the user's last message, the agent's last answer and the typed text, a blank line apart; a
     * missing or empty field is left out.
     *
     * @param context the {@code context} object of the request, or null
     * @param typed the typed text, as corrected
     * @return the model text
     */
    private static String modelText(JsonNode context, String typed) {
        List<String> parts = new java.util.ArrayList<>();
        for (String field : new String[] {"user", "agent"}) {
            JsonNode value = context == null ? null : context.get(field);
            if (value != null && value.isTextual() && !value.asText().isEmpty()) {
                parts.add(value.asText());
            }
        }
        parts.add(typed);
        return String.join("\n\n", parts);
    }

    /**
     * Streams the grey words of the loaded model: each word is sent as a {@code _jawata/complete/word} notification as soon as
     * it is computed, with no confidence cut (D6 (3)); the stream ends at a sentence end or the safety limit. The first word is
     * the rest of the word being typed when the typed text ends in letters, else it takes a blank
     * unless the typed text ends in a whitespace character; every further word takes a blank. A failure of the model never
     * reaches the answer.
     *
     * @param held what the model slot holds
     * @param modelBefore the model text without the typed letters at its end
     * @param letters the letters typed of the word, empty at a word start
     * @param typed the typed text, as corrected
     * @param requestId the request's number, echoed in each notification
     * @param superseded asked before each further word; true stops the stream
     * @param notifier takes each notification; null sends none
     * @return the sent words joined, a leading blank cut, or null when no word was sent
     */
    private static String streamedPhrase(AutoCloseable held, String modelBefore, String letters, String typed, JsonNode requestId,
            java.util.function.BooleanSupplier superseded, Consumer<JsonRpcMessage> notifier) {
        if (!(held instanceof CompletionModel model)) {
            return null;
        }
        boolean endsInWhitespace = Character.isWhitespace(typed.charAt(typed.length() - 1));
        StringBuilder sent = new StringBuilder();
        int[] counts = new int[2];
        try {
            model.words().streamFrom(modelBefore, letters, superseded, (word, confidence, last) -> {
                int position = counts[0]++;
                String piece;
                if (position > 0) {
                    piece = " " + word;
                } else if (!letters.isEmpty()) {
                    piece = word.length() >= letters.length() ? word.substring(letters.length()) : "";
                } else {
                    piece = endsInWhitespace ? word : " " + word;
                }
                if (piece.isEmpty()) {
                    return true;
                }
                sent.append(piece);
                if (notifier != null) {
                    ObjectNode note = JSON.createObjectNode();
                    note.set("requestId", requestId);
                    note.put("index", counts[1]);
                    note.put("word", piece);
                    note.put("last", last);
                    notifier.accept(JsonRpcMessage.notification(WORD_METHOD, note));
                }
                counts[1]++;
                return true;
            });
        } catch (RuntimeException e) {
            // a failing model ends the stream; what was sent stays sent
        }
        String phrase = sent.toString();
        if (phrase.startsWith(" ")) {
            phrase = phrase.substring(1);
        }
        return phrase.isEmpty() ? null : phrase;
    }

    /**
     * The candidates for typed letters, in this order: the project's names, his own counts for the prefix, the model's
     * candidates, then the rest of the word list (the plain English words); no duplicates, at most {@link #CANDIDATE_LIMIT}.
     *
     * @param shown the word list's candidates, in the order the word list gives them
     * @param fromModel the model's candidates for the typed letters
     * @param prefix the letters typed
     * @return the merged candidates
     */
    private List<String> mergeCandidates(List<String> shown, List<String> fromModel, String prefix) {
        java.util.LinkedHashSet<String> merged = new java.util.LinkedHashSet<>();
        shown.stream().filter(knownNames::contains).forEach(merged::add);
        merged.addAll(hisCounts.candidates(prefix, CANDIDATE_LIMIT));
        merged.addAll(fromModel);
        merged.addAll(shown);
        return merged.stream().limit(CANDIDATE_LIMIT).toList();
    }

    /**
     * The answer to a {@code _jawata/complete} request with no notifier: the four-argument answer with {@code notifier} null,
     * so a streaming request sends nothing and its reply carries the whole phrase.
     *
     * @param id the request id
     * @param params the request params
     * @param from the channel the request arrived on
     * @return the response
     */
    public JsonRpcMessage answer(Object id, JsonNode params, Channel from) {
        return answer(id, params, from, null, null);
    }

    /** Sends the {@code _jawata/complete/correction} notification {@code {requestId, from, to}} of one correction. */
    private void sendCorrection(JsonNode requestId, Correction fix, java.util.function.Consumer<JsonRpcMessage> notifier) {
        ObjectNode note = JSON.createObjectNode();
        note.set("requestId", requestId);
        note.put("from", fix.typed());
        note.put("to", fix.replacement());
        notifier.accept(JsonRpcMessage.notification(CORRECTION_METHOD, note));
    }

    /**
     * The grey phrase of the loaded model after a text and a typed prefix (empty at a word start), its words joined by one space,
     * when the model is loaded and it has words for the phrase; null otherwise. A failure of the model never
     * reaches the answer.
     *
     * @param held what the model slot holds
     * @param before the text before the cursor
     * @param prefix the letters typed of the word, empty at a word start
     * @param superseded asked before each further word; true stops the phrase
     * @return the phrase text, or null when no phrase is answered
     */
    private static String phraseText(AutoCloseable held, String before, String prefix,
            java.util.function.BooleanSupplier superseded) {
        if (!(held instanceof CompletionModel model)) {
            return null;
        }
        try {
            org.jawata.mcp.complete.ModelWords.Phrase phrase = model.words().phraseFrom(before, prefix, superseded);
            if (phrase == null || phrase.words().isEmpty()) {
                return null;
            }
            return String.join(" ", phrase.words());
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** A correction at the space after a typed word: the word as typed, its replacement, and the text with it replaced. */
    private record Correction(String typed, String replacement, String corrected) {
    }

    /**
     * The typo correction of the last word of a text, when the text ends in one space after a word of letters: the
     * word is run through the typo rules with the door's dictionary, his counts, the project names and the loaded
     * model's scores (none when no model is loaded).
     *
     * @param text the text before the cursor
     * @param held what the model slot holds
     * @return the correction, or null when nothing changes
     */
    private Correction correctionOf(String text, AutoCloseable held) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("(?<![\\p{L}\\p{Nd}'])(\\p{L}+(?:'\\p{L}+)*) $").matcher(text);
        if (!m.find()) {
            return null;
        }
        String typed = m.group(1);
        String textBefore = text.substring(0, m.start(1));
        if (textBefore.endsWith(" ")) {
            textBefore = textBefore.substring(0, textBefore.length() - 1);
        }
        org.jawata.mcp.complete.TypoCorrection.Scorer scorer = held instanceof CompletionModel model ? model.words().memoScorer() : null;
        String replacement = new org.jawata.mcp.complete.TypoCorrection(rankedWords::contains, hisCounts.counts(), knownNames::containsIgnoringCase)
            .correct(typed, textBefore, scorer);
        if (replacement.equals(typed)) {
            return null;
        }
        return new Correction(typed, replacement, text.substring(0, m.start(1)) + replacement + text.substring(m.end(1)));
    }

    /** His typed texts, read from the installed store. */
    private final class His implements HisMessages {
        private final AtomicLong generation = new AtomicLong();

        @Override
        public Iterable<String> messages() {
            try {
                Supplier<TranscriptStore> held = store;
                TranscriptStore lane = held == null ? null : held.get();
                return lane == null ? List.of() : lane.hisMessages(null);
            } catch (RuntimeException e) {
                // a store that is stuck or broken (StoreReadLimit.StoreNotAnsweringException is one) never breaks a request
                return List.of();
            }
        }

        @Override
        public long generation() {
            return generation.get();
        }
    }

    /** The project names, read from the installed supplier. */
    private final class Names implements NameFeed {
        private final AtomicLong generation = new AtomicLong();

        @Override
        public Iterable<String> names() {
            try {
                Supplier<Iterable<String>> held = names;
                Iterable<String> all = held == null ? null : held.get();
                return all == null ? List.of() : all;
            } catch (RuntimeException e) {
                // a model that is gone or cannot search never breaks a request
                return List.of();
            }
        }

        @Override
        public long generation() {
            return generation.get();
        }
    }

    /**
     * Installs the bundled completion model as the shared door's loader; loads nothing.
     */
    public static void installModelLoader() {
        shared().modelSlot().install(() -> CompletionModel.openBundled());
    }

    /**
     * Whether the word list already shows a candidate: among its first three entries, one with at least three letters still to
     * type after the typed prefix, counting its position as the entry's rank.
     */
    private static boolean showsCandidate(List<String> list, String prefix) {
        int typedLetters = prefix == null ? 0 : prefix.length();
        for (int i = 0; i < Math.min(3, list.size()); i++) {
            if (list.get(i).length() - typedLetters - (i + 1) >= 3) {
                return true;
            }
        }
        return false;
    }

    /**
     * Turns the typo correction at the space after a typed word on or off. On (the default), an answer to a request whose
     * text ends in one space after a word of letters may carry a {@code correction} object; off, it never does, so the
     * timing can be run without it.
     *
     * @param on whether the correction is made
     */
    public void setTypoCorrection(boolean on) {
        this.typoCorrection = on;
    }

    /** Returns the completion model slot this door holds for its model text. */
    public CompletionModelSlot modelSlot() {
        return modelSlot;
    }

    /** Whether some open chat wants the model: more chats are open than connections have switched the model off. Call with this door's monitor held. */
    private boolean wantsModel() {
        return openChats > modelOff.size();
    }

    /**
     * Brings the model in line with what the open chats want, called with this door's monitor NOT held, because a release waits
     * for a load in flight and must not hold up a chat that opens meanwhile. Under the model lock it reads whether some open chat
     * wants the model: if so and the model is not held it starts the load, and resumes the feed of the kept context afterwards;
     * if not it releases the model. Whichever call runs last sees the latest wishes, so a flags-on that arrives while a release
     * runs still ends with a held model.
     */
    private void settleModel() {
        boolean resume = false;
        synchronized (modelLock) {
            boolean wants;
            synchronized (this) {
                wants = wantsModel();
            }
            if (!wants) {
                modelSlot.chatClosed();
                modelReleased = true;
            } else if (modelReleased) {
                modelReleased = false;
                modelSlot.chatOpened();
                resume = true;
            }
        }
        if (resume) {
            resumeFeed();
        }
    }

    /**
     * A chat of this connection opened: it is counted and nothing is loaded, warmed or fed. The model is loaded at the first
     * {@link #flagsChanged(Object, boolean, boolean) flags message} that switches it on, or at the first request that wants it, so a chat whose
     * flags arrive with the model off never costs the memory.
     *
     * @param connection the connection the chat belongs to, kept by identity
     */
    public synchronized void chatOpened(Object connection) {
        openChats++;
    }

    /**
     * A chat of this connection closed: the connection's flag is forgotten, the chat is not counted any more, and the model is
     * released when only chats with the model flag off remain, or when no chat is left; the release runs after this door's monitor is
     * left, because it waits for a load in flight. Does nothing for a connection with no open chat.
     *
     * @param connection the connection the chat belonged to
     */
    public void chatClosed(Object connection) {
        boolean release = false;
        synchronized (this) {
            boolean before = wantsModel();
            modelOff.remove(connection);
            listOff.remove(connection);
            if (openChats > 0) {
                openChats--;
                release = openChats == 0 || (before && !wantsModel());
            }
        }
        if (release) {
            settleModel();
        }
    }

    /**
     * The connection switched its two completion flags, which the door keeps for it until its chat closes. A flip to off that leaves no open chat wanting the model releases the model; a
     * flags message that switches the model on while some open chat wants it and none is held loads the model and resumes the
     * feed, once. The load or release runs after this door's monitor is left, because a release waits for a load in flight.
     * Every connection counts as on until it says off.
     *
     * @param connection the connection that switched, kept by identity
     * @param useList the new list flag; off empties the candidates of this connection's requests
     * @param useModel the new model flag
     */
    public void flagsChanged(Object connection, boolean useList, boolean useModel) {
        boolean settle;
        synchronized (this) {
            boolean before = wantsModel();
            if (useList) {
                listOff.remove(connection);
            } else {
                listOff.add(connection);
            }
            if (useModel) {
                modelOff.remove(connection);
            } else {
                modelOff.add(connection);
            }
            settle = useModel || (before && !wantsModel());
        }
        if (settle) {
            settleModel();
        }
    }

    /** The last {@code complete-timing} line the door wrote, or null when it has written none. */
    public String lastTimingLine() {
        return lastTiming;
    }

    /** How many {@code complete-timing} lines the door has written. */
    public int timingLineCount() {
        return timingLines.get();
    }

    /** Whole milliseconds from a monotonic start to now. */
    private static long millisSince(long start) {
        return (System.nanoTime() - start) / 1_000_000L;
    }

    /** Writes one {@code complete-timing} line at INFO and keeps it for the tests that read it. */
    private void logTiming(String line) {
        timingLines.incrementAndGet();
        lastTiming = line;
        LOG.info(line);
    }

    /**
     * His message arrived: its words count at once (no read of the lane), it becomes the kept user text with no agent text,
     * and the model is fed that context in the background, so the next request does not pay for it. Returns at once; the
     * feeding runs on the door's own thread {@code jawata-completion-feed}.
     *
     * @param message the message he sent
     */
    public void hisMessageArrived(String message) {
        String text = message == null ? "" : message;
        hisCounts.addMessage(text);
        synchronized (contextLock) {
            keptUser = text;
            keptAgent = "";
        }
        startFeed();
    }

    /**
     * The agent's answer arrived: it becomes the kept agent text, and the model is fed the context again in the
     * background. Returns at once.
     *
     * @param answer the agent's answer
     */
    public void agentAnswerArrived(String answer) {
        synchronized (contextLock) {
            keptAgent = answer == null ? "" : answer;
        }
        startFeed();
    }

    /**
     * A session was resumed: the last user message and the last agent answer become the kept context, and the model is fed
     * it in the background. Returns at once.
     *
     * @param lastUser the user's last message of the session
     * @param lastAgent the agent's last answer of the session
     */
    public void contextResumed(String lastUser, String lastAgent) {
        synchronized (contextLock) {
            keptUser = lastUser == null ? "" : lastUser;
            keptAgent = lastAgent == null ? "" : lastAgent;
        }
        startFeed();
    }

    /**
     * The text the model reads before the typed text: the kept user and agent texts as a request would join them with an
     * empty typed text, or null when both are empty. Call with {@code contextLock} held.
     */
    private String feedText() {
        if (keptUser.isEmpty() && keptAgent.isEmpty()) {
            return null;
        }
        ObjectNode context = JSON.createObjectNode();
        context.put("user", keptUser);
        context.put("agent", keptAgent);
        return modelText(context, "");
    }

    /** Replaces the running feed by a new ticket and starts the feed thread when none is looking for work. */
    private void startFeed() {
        boolean wanted;
        synchronized (this) {
            wanted = wantsModel();
        }
        if (!wanted) {
            return;
        }
        synchronized (contextLock) {
            feedTicket++;
            if (!feedRunning && feedText() != null) {
                feedRunning = true;
                Thread feed = new Thread(this::runFeed, "jawata-completion-feed");
                feed.setDaemon(true);
                feed.start();
            }
        }
    }

    /** Starts the feed again when a context is kept, as a chat opens after the context arrived. */
    private void resumeFeed() {
        boolean kept;
        synchronized (contextLock) {
            kept = feedText() != null;
        }
        if (kept) {
            startFeed();
        }
    }

    /**
     * The feed thread: takes the newest ticket and its text, feeds it, and ends when no newer ticket is waiting. A
     * RuntimeException ends the feed of that ticket and is logged.
     */
    private void runFeed() {
        long handled = 0L;
        while (true) {
            long ticket;
            String text;
            synchronized (contextLock) {
                if (feedTicket == handled) {
                    feedRunning = false;
                    return;
                }
                ticket = feedTicket;
                handled = ticket;
                text = feedText();
            }
            if (text != null) {
                try {
                    feedInSlices(ticket, text);
                } catch (RuntimeException e) {
                    LOG.warn("completion background feed failed", e);
                }
            }
        }
    }

    /**
     * Feeds the text to the loaded model {@link #FEED_SLICE_IDS} ids at a time, taking the model lock for one slice only
     * and never while a request of this door is in flight. Stops when nothing remains unfed, when the ticket was
     * replaced, when no chat is open, or when the model is gone or another.
     */
    private void feedInSlices(long ticket, String text) {
        if (openChats == 0) {
            return;
        }
        AutoCloseable held = modelSlot.current();
        if (!(held instanceof CompletionModel model)) {
            return;
        }
        while (true) {
            if (!awaitNoRequest()) {
                return;
            }
            synchronized (modelLock) {
                if (requestsInFlight.get() > 0) {
                    continue;
                }
                if (feedTicket != ticket || openChats == 0 || modelSlot.current() != held) {
                    return;
                }
                if (model.words().feedSlice(text, FEED_SLICE_IDS) == 0) {
                    return;
                }
            }
        }
    }

    /** Waits until no request of this door is in flight; false when interrupted. */
    private boolean awaitNoRequest() {
        synchronized (flightLock) {
            while (requestsInFlight.get() > 0) {
                try {
                    flightLock.wait();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return false;
                }
            }
        }
        return true;
    }
}
