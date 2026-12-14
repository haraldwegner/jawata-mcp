package org.jawata.mcp.execution;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.jawata.mcp.models.ToolResponse;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * What each hire read, kept by the engine (28h-bugfixes 2e W19, D13 item 9): per hire the reads by kind and by item, with the size of each
 * answer, and the kind of each arrival of the hire's agent. The figures of Stage 2e's measurement (2e.2a) had to be worked out from the
 * agents' transcripts afterwards; here the engine, which answers every call of a hire, writes them down as it answers.
 *
 * <p>A read is a call the engine answered that gave the hire the content of a file or a document, or a compiler tool's answer about the
 * code. Its kind says how much was taken: a whole file, a line range, a compiler answer, a document whole or by section. Its item is what
 * was read (the path, the type, or the call), so the same thing read twice, by one agent or by two, is seen. A read with the program's
 * own reader does not pass the engine: its call is seen in the hire's stream at its end and counted with no size.</p>
 *
 * <p>An arrival is one time the hire's agent was given work: the hire's start, and each instruction its lead gave it while it ran. The
 * start is {@link #FIRST} for a new session, {@link #NEW_TASK} for a hire that continues its seat's session, and {@link #CORRECTION} for
 * a hire with {@code fixes} or one that continues a worker whose result is corrected; an instruction taken while running is a
 * correction. What was read is counted under the arrival it was read in.</p>
 *
 * <p>Bounded: the latest {@value #HIRES_KEPT} hires are kept, and of one hire the first {@value #ITEMS_PER_HIRE} different items by
 * name. A read beyond that is still counted in every total, and the hire's record says how many items it does not name.</p>
 */
public final class ReadRecord {

    /** How much of a thing one read took. */
    public enum Kind {
        /** A code file, or a type's source, read whole. */
        WHOLE_FILE("wholeFile"),
        /** Lines of a code file, or one member's source. */
        LINE_RANGE("lineRange"),
        /** The answer of a compiler tool: a symbol search, references, a type's members, diagnostics. */
        COMPILER_ANSWER("compilerAnswer"),
        /** A plan, spec or evidence document (a text document), read whole. */
        DOCUMENT_WHOLE("documentWhole"),
        /** Lines of such a document. */
        DOCUMENT_SECTION("documentSection");

        private final String key;

        Kind(String key) {
            this.key = key;
        }

        /** The key this kind has in a hire's record. */
        public String key() {
            return key;
        }
    }

    /**
     * One read.
     *
     * @param kind  how much was taken
     * @param item  what was read: a file's path, a type's name, or the call of a compiler tool
     * @param chars the size of the answer in characters; negative when the engine did not see the answer
     */
    public record Read(Kind kind, String item, int chars) {
    }

    /** The arrival of a hire that starts a new session. */
    public static final String FIRST = "first";
    /** The arrival of a hire that continues its seat's session with a new task. */
    public static final String NEW_TASK = "new task";
    /** The arrival of a correction: a hire with {@code fixes}, a run that continues a corrected worker, or an instruction taken while running. */
    public static final String CORRECTION = "correction";

    /** How many hires are kept; the latest ones. */
    static final int HIRES_KEPT = 300;
    /** How many different items of one hire are kept by name. */
    static final int ITEMS_PER_HIRE = 500;
    /** How many rows a list of repeated items shows; the count of the rest is said. */
    static final int ROWS_SHOWN = 25;
    /** The longest item kept: a compiler call's arguments are cut here. */
    private static final int ITEM_LIMIT = 240;

    private static final ObjectMapper JSON = new ObjectMapper();

    private static final Set<String> OWN_FILE_READERS = Set.of("Read", "read_file", "view", "ReadFile");

    private static final ReadRecord SHARED = new ReadRecord();

    /** Reads, their size, and how many of them had a size the engine did not see. */
    private static final class Totals {
        int reads;
        long chars;
        int sizeNotSeen;

        void add(Read read) {
            reads++;
            if (read.chars() < 0) {
                sizeNotSeen++;
            } else {
                chars += read.chars();
            }
        }

        Map<String, Object> asMap() {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("reads", reads);
            map.put("chars", chars);
            if (sizeNotSeen > 0) {
                map.put("sizeNotSeen", sizeNotSeen);
            }
            return map;
        }
    }

    private static final class Item {
        final Set<Kind> kinds = EnumSet.noneOf(Kind.class);
        final Totals totals = new Totals();
    }

    private static final class OfHire {
        /** One entry per arrival, in order; the first is the hire's start, each later one an instruction it took while it ran. */
        final List<Totals> arrivals = new ArrayList<>(List.of(new Totals()));
        final Map<Kind, Totals> byKind = new EnumMap<>(Kind.class);
        final Map<String, Item> items = new LinkedHashMap<>();
        int readsOfItemsNotKept;
    }

    private final Map<String, OfHire> byHire = new LinkedHashMap<>() {
        private static final long serialVersionUID = 1L;

        @Override
        protected boolean removeEldestEntry(Map.Entry<String, OfHire> eldest) {
            return size() > HIRES_KEPT;
        }
    };

    /** The record the registry writes into as it answers and a hire's answer and Ask the team read. */
    public static ReadRecord shared() {
        return SHARED;
    }

    /**
     * What kind of read an answered call was. None for a call that failed, and for a tool that gives no content of a file or document and
     * is no compiler tool.
     *
     * @param readsCode whether the tool is one of the engine's readers of code (the tools the engine publishes as read-only)
     */
    public static Optional<Read> readOf(String tool, JsonNode arguments, ToolResponse response, boolean readsCode) {
        if (tool == null || response == null || !response.isSuccess()) {
            return Optional.empty();
        }
        JsonNode asked = arguments == null ? JSON.createObjectNode() : arguments;
        JsonNode data = JSON.valueToTree(response.getData());
        int chars = data.toString().length();
        if ("files".equals(tool)) {
            if (!"read".equals(asked.path("action").asText())) {
                return Optional.empty();
            }
            String path = data.path("path").asText(asked.path("path").asText(""));
            boolean whole = !data.path("truncated").asBoolean(false);
            boolean document = OwnWrites.isTextDocument(path);
            return Optional.of(new Read(document ? (whole ? Kind.DOCUMENT_WHOLE : Kind.DOCUMENT_SECTION) : (whole ? Kind.WHOLE_FILE : Kind.LINE_RANGE), path, chars));
        }
        if (!readsCode) {
            return Optional.empty();
        }
        if ("inspect".equals(tool) && "source".equals(asked.path("kind").asText()) && data.has("source")) {
            String type = asked.path("typeName").asText("");
            boolean whole = !type.contains("#") && asked.path("offset").asInt(0) == 0 && !data.path("truncated").asBoolean(false);
            return Optional.of(new Read(whole ? Kind.WHOLE_FILE : Kind.LINE_RANGE, type, chars));
        }
        String call = tool + " " + asked;
        return Optional.of(new Read(Kind.COMPILER_ANSWER, call.length() > ITEM_LIMIT ? call.substring(0, ITEM_LIMIT) + "…" : call, chars));
    }

    /**
     * The read a call of a program's own file reader was, as the hire's stream names it: the file, whole or by lines. Its size is not seen.
     * None for any other call.
     */
    public static Optional<Read> ownRead(ToolCall call) {
        if (call == null || call.name().startsWith("mcp__") || !OWN_FILE_READERS.contains(call.bareName())) {
            return Optional.empty();
        }
        JsonNode asked = call.arguments();
        String path = java.util.stream.Stream.of("file_path", "filePath", "path", "target_file").map(key -> asked.path(key).asText(""))
            .filter(given -> !given.isEmpty()).findFirst().orElse("");
        if (path.isEmpty()) {
            return Optional.empty();
        }
        boolean whole = java.util.stream.Stream.of("offset", "limit", "start_line", "end_line", "view_range")
            .allMatch(key -> asked.path(key).isMissingNode() || asked.path(key).isNull());
        boolean document = OwnWrites.isTextDocument(path);
        return Optional.of(new Read(document ? (whole ? Kind.DOCUMENT_WHOLE : Kind.DOCUMENT_SECTION) : (whole ? Kind.WHOLE_FILE : Kind.LINE_RANGE), path, -1));
    }

    /** Keeps one read of the hire of this plan, under the arrival it is in. */
    public synchronized void record(String planId, Read read) {
        if (planId == null || planId.isEmpty() || read == null) {
            return;
        }
        OfHire hire = byHire.computeIfAbsent(planId, id -> new OfHire());
        // a read the engine did not answer is added from the hire's stream when the hire has ended, so which arrival it was read in is
        // not known: it is counted in the totals and under no arrival
        if (read.chars() >= 0) {
            hire.arrivals.get(hire.arrivals.size() - 1).add(read);
        }
        hire.byKind.computeIfAbsent(read.kind(), kind -> new Totals()).add(read);
        Item item = hire.items.get(read.item());
        if (item == null && hire.items.size() >= ITEMS_PER_HIRE) {
            hire.readsOfItemsNotKept++;
            return;
        }
        if (item == null) {
            item = new Item();
            hire.items.put(read.item(), item);
        }
        item.kinds.add(read.kind());
        item.totals.add(read);
    }

    /** The hire of this plan took an instruction of its lead while it ran: what it reads from now on is read in a correction. */
    public synchronized void instructed(String planId) {
        if (planId == null || planId.isEmpty()) {
            return;
        }
        byHire.computeIfAbsent(planId, id -> new OfHire()).arrivals.add(new Totals());
    }

    /**
     * What the hire of this plan read so far, as its record and its row of Ask the team carry it: the totals, the totals per kind, each
     * arrival with its kind, and the items it read more than once.
     *
     * @param startedAs the kind of the hire's first arrival: {@link #FIRST}, {@link #NEW_TASK} or {@link #CORRECTION}
     */
    public synchronized Map<String, Object> of(String planId, String startedAs) {
        OfHire hire = planId == null ? null : byHire.get(planId);
        if (hire == null) {
            hire = new OfHire();
        }
        Totals all = new Totals();
        Map<String, Object> byKind = new LinkedHashMap<>();
        for (Map.Entry<Kind, Totals> kind : hire.byKind.entrySet()) {
            byKind.put(kind.getKey().key(), kind.getValue().asMap());
            all.reads += kind.getValue().reads;
            all.chars += kind.getValue().chars;
            all.sizeNotSeen += kind.getValue().sizeNotSeen;
        }
        List<Map<String, Object>> arrivals = new ArrayList<>();
        for (int at = 0; at < hire.arrivals.size(); at++) {
            Map<String, Object> arrival = new LinkedHashMap<>();
            arrival.put("kind", at == 0 ? (startedAs == null || startedAs.isBlank() ? FIRST : startedAs) : CORRECTION);
            arrival.putAll(hire.arrivals.get(at).asMap());
            arrivals.add(arrival);
        }
        Map<String, Object> read = new LinkedHashMap<>(all.asMap());
        read.put("byKind", byKind);
        read.put("arrivals", arrivals);
        List<Map<String, Object>> repeated = rowsOf(hire.items.entrySet().stream().filter(item -> item.getValue().totals.reads > 1)
            .map(item -> rowOf(item.getKey(), item.getValue().totals, item.getValue().kinds, null)).toList());
        if (!repeated.isEmpty()) {
            read.put("readMoreThanOnce", repeated);
        }
        if (hire.readsOfItemsNotKept > 0) {
            read.put("readsOfItemsNotNamed", hire.readsOfItemsNotKept);
        }
        read.put("basis", "the calls the engine answered for this hire, each under the arrival it was read in; a read with the program's own reader"
            + " is added at the hire's end from its stream, with no size and under no arrival");
        return read;
    }

    /**
     * The items more than one of these agents read, largest first: the item, who read it, how often and how much in all.
     *
     * @param agents the agents of one plan: each hire's plan id with the name its rows carry
     */
    public synchronized List<Map<String, Object>> byMoreThanOne(Map<String, String> agents) {
        Map<String, Totals> totals = new LinkedHashMap<>();
        Map<String, Set<Kind>> kinds = new LinkedHashMap<>();
        Map<String, List<String>> readers = new LinkedHashMap<>();
        for (Map.Entry<String, String> agent : agents.entrySet()) {
            OfHire hire = byHire.get(agent.getKey());
            if (hire == null) {
                continue;
            }
            for (Map.Entry<String, Item> item : hire.items.entrySet()) {
                Totals sum = totals.computeIfAbsent(item.getKey(), key -> new Totals());
                sum.reads += item.getValue().totals.reads;
                sum.chars += item.getValue().totals.chars;
                sum.sizeNotSeen += item.getValue().totals.sizeNotSeen;
                kinds.computeIfAbsent(item.getKey(), key -> EnumSet.noneOf(Kind.class)).addAll(item.getValue().kinds);
                readers.computeIfAbsent(item.getKey(), key -> new ArrayList<>()).add(agent.getValue());
            }
        }
        return rowsOf(readers.entrySet().stream().filter(item -> item.getValue().size() > 1)
            .map(item -> rowOf(item.getKey(), totals.get(item.getKey()), kinds.get(item.getKey()), item.getValue())).toList());
    }

    private static Map<String, Object> rowOf(String item, Totals totals, Set<Kind> kinds, List<String> readers) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("item", item);
        row.put("kinds", kinds.stream().map(Kind::key).toList());
        if (readers != null) {
            row.put("readBy", readers);
        }
        row.putAll(totals.asMap());
        return row;
    }

    /** The rows largest first, cut at {@link #ROWS_SHOWN}; a last row says how many were left out, so a cut list is not read as the whole. */
    private static List<Map<String, Object>> rowsOf(List<Map<String, Object>> rows) {
        List<Map<String, Object>> sorted = new ArrayList<>(rows);
        sorted.sort(Comparator.comparingLong((Map<String, Object> row) -> ((Number) row.get("chars")).longValue()).reversed());
        if (sorted.size() <= ROWS_SHOWN) {
            return sorted;
        }
        List<Map<String, Object>> shown = new ArrayList<>(sorted.subList(0, ROWS_SHOWN));
        shown.add(Map.of("notShown", sorted.size() - ROWS_SHOWN));
        return shown;
    }
}
