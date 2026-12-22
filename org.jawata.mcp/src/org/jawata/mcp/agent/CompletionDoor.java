package org.jawata.mcp.agent;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;

import org.eclipse.jdt.core.IJavaElement;
import org.eclipse.jdt.core.search.IJavaSearchConstants;
import org.eclipse.jdt.core.search.SearchMatch;
import org.jawata.core.IJdtService;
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

    private static final int METHOD_NOT_FOUND = -32601;

    private static final int INVALID_PARAMS = -32602;

    /** The most matches of one kind that the model is asked for when the project names are read. */
    private static final int NAME_WINDOW = 5000;

    private static final ObjectMapper JSON = new ObjectMapper();

    private static final class Holder {
        private static final CompletionDoor SHARED = new CompletionDoor();
    }

    private volatile Supplier<TranscriptStore> store;
    private volatile Supplier<Iterable<String>> names;
    private final His his = new His();
    private final Names projectNames = new Names();
    private final NextWords words;

    /** A door with no store and no names installed. */
    public CompletionDoor() {
        this(null, null);
    }

    /** A door over the given suppliers; either may be {@code null} while nothing is installed. */
    public CompletionDoor(Supplier<TranscriptStore> store, Supplier<Iterable<String>> names) {
        this.store = store;
        this.names = names;
        ProjectNames known = new ProjectNames(projectNames);
        this.words = new NextWords(List.of(new HisWordCounts(his), known), known, Dictionary.bundled());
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

    /**
     * The names of the loaded project's own source (its types, methods and fields, and no library name), asked of the model at each
     * call. A model that is not there, or a search that fails, gives no names.
     */
    public static Supplier<Iterable<String>> namesOf(Supplier<IJdtService> model) {
        return () -> {
            try {
                IJdtService service = model.get();
                if (service == null) {
                    return List.of();
                }
                Set<String> found = new LinkedHashSet<>();
                for (int kind : new int[] {IJavaSearchConstants.TYPE, IJavaSearchConstants.METHOD, IJavaSearchConstants.FIELD}) {
                    for (SearchMatch match : service.getSearchService().searchSymbolsInSource("*", kind, NAME_WINDOW)) {
                        if (match.getElement() instanceof IJavaElement element && !element.getElementName().isEmpty()) {
                            found.add(element.getElementName());
                        }
                    }
                }
                return found;
            } catch (Exception e) {
                return List.of();
            }
        };
    }

    /** Raises the generation of both readers: called once when a host connection opens, so the next request reads them afresh. */
    public void connectionOpened() {
        his.generation.incrementAndGet();
        projectNames.generation.incrementAndGet();
    }

    /**
     * The answer to a {@code _jawata/complete} request received from {@code from}: {@code {candidates: [...]}}, at most
     * {@link #CANDIDATE_LIMIT}; method not found from any channel but the person's; invalid params when {@code before} is not text.
     */
    public synchronized JsonRpcMessage answer(Object id, JsonNode params, Channel from) {
        if (from != Channel.HOST) {
            return JsonRpcMessage.errorResponse(id, METHOD_NOT_FOUND, "Method not found: " + METHOD, null);
        }
        JsonNode before = params == null ? null : params.get("before");
        if (before == null || !before.isTextual()) {
            return JsonRpcMessage.errorResponse(id, INVALID_PARAMS, "before must be text", null);
        }
        JsonNode typed = params.get("prefix");
        String prefix = typed != null && typed.isTextual() ? typed.asText() : null;
        ArrayNode candidates = JSON.createArrayNode();
        words.complete(before.asText(), prefix, CANDIDATE_LIMIT).forEach(candidates::add);
        ObjectNode result = JSON.createObjectNode();
        result.set("candidates", candidates);
        return JsonRpcMessage.successResponse(id, result);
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
}
