package org.jawata.mcp.agent;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.jawata.mcp.execution.HireOutcome;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * The pages in which a recorded conversation is shown to the host again (28i R1.2 round 8, step 8c): opening a conversation replays only its last
 * page of {@value #REPLAY_PAGE_TURNS} turns and says that earlier turns exist, and the host asks for the page before a cursor when the person scrolls
 * back. Turns are numbered over the whole recording, from 1, and the ids of replayed entries keep that number.
 */
public final class ReplayPages {

    /** How many turns one page holds: what {@code session/load} replays and what {@code _jawata/session/older} answers unless it is asked for another size. */
    public static final int REPLAY_PAGE_TURNS = 20;

    private ReplayPages() {
    }

    /** The most turns one {@code _jawata/session/older} call answers, whatever size it is asked for. */
    public static final int MOST_TURNS_PER_OLDER_CALL = 100;

    /**
     * Which turns of a recording one call covers.
     *
     * @param total the number of turns the whole recording holds
     * @param first the absolute number of the oldest turn covered, 1-based
     * @param last the absolute number of the newest turn covered
     */
    public record Window(int total, int first, int last) {

        /**
         * Whether the recording holds turns before this window.
         *
         * @return true when {@code first} is above 1
         */
        public boolean earlier() {
            return first > 1;
        }

        /**
         * The cursor that asks for the page before this window: the number of its oldest turn, as text.
         *
         * @return the cursor, meaningful only when {@link #earlier()}
         */
        public String cursor() {
            return Integer.toString(first);
        }
    }

    /**
     * The window a {@code session/load} replays: the last {@value #REPLAY_PAGE_TURNS} turns, or all of them when the recording holds no more.
     *
     * @param total the number of turns the recording holds, at least 1
     * @return the window of the last page
     */
    public static Window lastPage(int total) {
        return new Window(total, Math.max(1, total - REPLAY_PAGE_TURNS + 1), total);
    }

    /**
     * Reads the cursor of an older call: the number of the oldest turn the person already has, which must be a whole number from 2 (a turn before it
     * exists) to the total.
     *
     * @param before the text the host sent as {@code before}, may be null
     * @param total the number of turns the recording holds
     * @return the cursor as a number, or empty when the text is not a cursor of this recording
     */
    public static OptionalInt cursor(String before, int total) {
        if (before == null) {
            return OptionalInt.empty();
        }
        try {
            int number = Integer.parseInt(before.trim());
            return number >= 2 && number <= total ? OptionalInt.of(number) : OptionalInt.empty();
        } catch (NumberFormatException notANumber) {
            return OptionalInt.empty();
        }
    }

    /**
     * The size of an older call's page: the number the host sent, at least 1 and at most {@value #MOST_TURNS_PER_OLDER_CALL}, else
     * {@value #REPLAY_PAGE_TURNS}.
     *
     * @param asked the {@code size} parameter of the call, may be missing or null
     * @return the number of turns to answer
     */
    public static int sizeOf(JsonNode asked) {
        if (asked == null || !asked.canConvertToInt()) {
            return REPLAY_PAGE_TURNS;
        }
        return Math.max(1, Math.min(MOST_TURNS_PER_OLDER_CALL, asked.asInt()));
    }

    /**
     * The window just before a cursor: the {@code size} turns that come before turn {@code cursor}.
     *
     * @param total the number of turns the recording holds
     * @param cursor the number of the oldest turn the person already has, from {@link #cursor(String, int)}
     * @param size how many turns to cover at most
     * @return the window of the older page
     */
    public static Window before(int total, int cursor, int size) {
        return new Window(total, Math.max(1, cursor - size), cursor - 1);
    }

    /**
     * What {@code session/load} tells the host of the page it replayed, for {@code _meta["jawata/replay"]}: the total, the first and last turn replayed,
     * the page size, whether earlier turns exist and, only then, the cursor that asks for them.
     *
     * @param window the window that was replayed
     * @return the object for the result's {@code _meta}
     */
    public static ObjectNode replayMeta(Window window) {
        ObjectNode meta = AcpServer.JSON.createObjectNode();
        meta.put("total", window.total());
        meta.put("first", window.first());
        meta.put("last", window.last());
        meta.put("page", REPLAY_PAGE_TURNS);
        meta.put("earlier", window.earlier());
        if (window.earlier()) {
            meta.put("cursor", window.cursor());
        }
        return meta;
    }

    /**
     * The update objects one recorded turn is shown as, in the order a replay sends them: what was typed, each tool line as one finished line (a hire card
     * line as the hire it was), then what the agent answered. The ids carry the absolute turn number.
     *
     * @param turnNo the absolute number of the turn, 1-based
     * @param turn the recorded turn
     * @param shownCards the plan ids of the hire cards already shown in this replay; a card of a plan not in it is a {@code tool_call}, a later one an
     *     update of it, and each plan shown is added
     * @return the update objects of the turn, none sent
     */
    public static List<ObjectNode> entries(int turnNo, AgentRecorder.Turn turn, Set<String> shownCards) {
        List<ObjectNode> entries = new ArrayList<>();
        for (String typed : turn.his()) {
            entries.add(messageChunk("user_message_chunk", typed, "replay_" + turnNo + "_u"));
        }
        int line = 0;
        for (String call : turn.tools()) {
            Optional<ObjectNode> card = HireEntry.readCardLine(call);
            if (card.isPresent()) {
                entries.add(cardUpdate(card.get(), shownCards));
                continue;
            }
            ObjectNode update = AcpServer.JSON.createObjectNode();
            update.put("sessionUpdate", "tool_call");
            update.put("toolCallId", "replay_" + turnNo + "_t" + (++line));
            update.put("title", call);
            update.put("status", "completed");
            entries.add(update);
        }
        for (String said : turn.agent()) {
            entries.add(messageChunk("agent_message_chunk", said, "replay_" + turnNo + "_a"));
        }
        return entries;
    }

    /**
     * Marks a stored hire card that was still running, compacting or stalled as cut off with its session: its state becomes failed, as before, and its
     * outcome CUT_OFF (FX-E5). A card in any other state is left as it is.
     *
     * @param card a stored hire card, changed in place
     * @return the same card
     */
    public static ObjectNode cutOff(ObjectNode card) {
        String state = card.path("state").asText("");
        if (HireEntry.RUNNING.equals(state) || HireEntry.COMPACTING.equals(state) || HireEntry.STALLED.equals(state)) {
            card.put("state", HireEntry.FAILED);
            // FX-E5 b: the state word stays failed as before, and the card says how it ended in the outcome's own words: cut off with its session
            card.set("outcome", HireEntry.outcomeMeta(HireOutcome.Kind.CUT_OFF));
        }
        return card;
    }

    /**
     * Shapes one stored hire card as the tool call it was: the first line of a hire is a {@code tool_call}, a later line of the same hire (its verdict, for
     * one) an update of it. A hire stored as still running or compacting was cut off with its session, so it is shown with its state failed and the outcome
     * CUT_OFF, and never as running forever. The title and the wire status of a card that carries an outcome are the outcome's words and the status of its kind.
     *
     * @param card a stored hire card, changed in place by {@link #cutOff(ObjectNode)}
     * @param shownBefore the plan ids already shown; the card's plan id is added
     * @return the update object that shows the card
     */
    public static ObjectNode cardUpdate(ObjectNode card, Set<String> shownBefore) {
        cutOff(card);
        String state = card.path("state").asText("");
        // a card that carries an outcome says it in its title and takes the wire status of its kind; one that carries none keeps the old rule
        String ended = card.path("outcome").path("words").asText(state);
        String status = HireEntry.FAILED.equals(state) ? "failed" : "completed";
        if (card.path("outcome").path("kind").isTextual()) {
            try {
                status = HireOutcome.Kind.valueOf(card.path("outcome").path("kind").asText()).acpStatus();
            } catch (IllegalArgumentException unknownKind) {
                // a kind this engine does not know: the card's state decides, as it did before there were outcomes
            }
        }
        String planId = card.path("planId").asText();
        ObjectNode shown = AcpServer.JSON.createObjectNode();
        shown.put("sessionUpdate", shownBefore.add(planId) ? "tool_call" : "tool_call_update");
        shown.put("toolCallId", planId);
        shown.put("kind", "execute");
        shown.put("title", Stream.of(card.path("seat").asText(""), card.path("brain").asText(""), card.path("model").asText(""))
            .filter(part -> !part.isEmpty()).collect(Collectors.joining(" · ")) + " — " + ended);
        shown.put("status", status);
        shown.putObject("_meta").set("jawata/hire", card);
        return shown;
    }

    /**
     * The result of {@code _jawata/session/older}: the turns of a window, oldest first, each with the entries a replay would have sent for it, and where
     * the next older page starts. Hire cards are shown once per call, so the first card of a hire in the page is a {@code tool_call}.
     *
     * @param turns all the turns of the recording, oldest first
     * @param window the window to answer, within the recording
     * @return the result object: {@code turns}, {@code first}, {@code earlier} and, only when earlier, {@code cursor}
     */
    public static ObjectNode olderResult(List<AgentRecorder.Turn> turns, Window window) {
        ObjectNode result = AcpServer.JSON.createObjectNode();
        ArrayNode answered = result.putArray("turns");
        Set<String> shownCards = new HashSet<>();
        for (int turnNo = window.first(); turnNo <= window.last(); turnNo++) {
            ObjectNode row = answered.addObject();
            row.put("turn", turnNo);
            ArrayNode shown = row.putArray("entries");
            entries(turnNo, turns.get(turnNo - 1), shownCards).forEach(shown::add);
        }
        result.put("first", window.first());
        result.put("earlier", window.earlier());
        if (window.earlier()) {
            result.put("cursor", window.cursor());
        }
        return result;
    }

    /**
     * The result of {@code _jawata/session/runs}: one row per hire of the whole recording, in the order each first appears, with the absolute number of
     * the turn where it first appears and the last card stored for it (cut off when it was stored as still running).
     *
     * @param turns all the turns of the recording, oldest first
     * @return the result object: {@code runs} and {@code total}
     */
    public static ObjectNode runsResult(List<AgentRecorder.Turn> turns) {
        Map<String, Integer> firstTurn = new LinkedHashMap<>();
        Map<String, ObjectNode> lastCard = new HashMap<>();
        for (int turnNo = 1; turnNo <= turns.size(); turnNo++) {
            for (String call : turns.get(turnNo - 1).tools()) {
                Optional<ObjectNode> card = HireEntry.readCardLine(call);
                if (card.isPresent()) {
                    String planId = card.get().path("planId").asText();
                    firstTurn.putIfAbsent(planId, turnNo);
                    lastCard.put(planId, card.get());
                }
            }
        }
        ObjectNode result = AcpServer.JSON.createObjectNode();
        ArrayNode runs = result.putArray("runs");
        firstTurn.forEach((planId, turnNo) -> {
            ObjectNode row = runs.addObject();
            row.put("turn", turnNo);
            row.set("card", cutOff(lastCard.get(planId)));
        });
        result.put("total", firstTurn.size());
        return result;
    }

    /** One piece of a message as an ACP update; {@code kind} says whose it is: {@code user_message_chunk} or {@code agent_message_chunk}. */
    static ObjectNode messageChunk(String kind, String text, String messageId) {
        ObjectNode update = AcpServer.JSON.createObjectNode();
        update.put("sessionUpdate", kind);
        update.putObject("content").put("type", "text").put("text", text);
        update.put("messageId", messageId);
        return update;
    }
}
