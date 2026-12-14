package org.jawata.mcp.models;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * Row 28hb-255 (28h-bugfixes Stage 2e, W3), his words: "why can't you see java-design-patterns? it is in the VSCode workspace and in the
 * engine". A machine runs one engine per workspace, and the chat's agents are given their own engine as their tool server, under the
 * session that engine made for them; the studio's router, which sends a call to the workspace holding the file it names, serves programs
 * set up by hand and is never in a chat's path. So a call from one workspace's chat naming a file of a project another workspace holds
 * was answered "it lies outside every loaded Java project".
 *
 * <p>This is where such a call is passed on. The engine asks each sibling {@link SiblingRegistry} lists for its projects; the first whose
 * project holds a file the call names is given the same call, and its answer is what the caller gets, with the workspace that answered
 * named. A call arriving from a sibling carries {@link SiblingPeek#PEEK_HEADER} and is never passed on again, so two engines cannot ask
 * each other in a circle.</p>
 *
 * <p><b>Only a call that changes no code is passed on.</b> The engine that holds the file would run a change without knowing the caller:
 * which role it is, whether main works itself or through a team, which files a hired agent claimed; and the undo handle it gave back
 * would be unknown to the caller's own engine. Such a call keeps this engine's answer, and is told which workspace holds the file.</p>
 */
public final class SiblingPassOn {

    private static final Logger log = LoggerFactory.getLogger(SiblingPassOn.class);
    private static final ObjectMapper JSON = new ObjectMapper();

    /** The error code of this engine's own answer for a file outside every project it loaded, built in {@code UnresolvedFile}. */
    static final String OUTSIDE_EVERY_PROJECT = "NOT_A_JAVA_PROJECT";

    /** How long the sibling that holds the file has for the call itself: a read over a large workspace takes its time. */
    static final Duration ANSWER_LIMIT = Duration.ofSeconds(120);

    /** The arguments that name a file or folder, as the studio's router reads them for the same question (route.rs, PATH_NAMES). */
    private static final List<String> PATH_NAMES = List.of("filePath", "path", "folder");

    private static volatile Supplier<List<SiblingRegistry.Sibling>> siblings;
    private static volatile HttpClient client;

    private SiblingPassOn() {
    }

    /** Names who can be asked and with what; the engine does it once when it learns who it is, and a null supplier takes it out again. */
    public static void install(Supplier<List<SiblingRegistry.Sibling>> known, HttpClient with) {
        siblings = known;
        client = with;
    }

    /**
     * What the caller of {@code tool} is given in place of {@code here}, this engine's own answer. That answer is kept unless it says the
     * named file lies outside every project loaded here and a sibling holds it; then a call that changes no code is answered by that
     * sibling, and one that does keeps this engine's answer and is told which workspace holds the file.
     *
     * @param changesCode whether the tool changes code, as the tool itself says
     */
    public static ToolResponse instead(String tool, JsonNode arguments, ToolResponse here, boolean changesCode) {
        Supplier<List<SiblingRegistry.Sibling>> known = siblings;
        HttpClient with = client;
        if (known == null || with == null || here == null || here.isSuccess() || here.getError() == null
                || !OUTSIDE_EVERY_PROJECT.equals(here.getError().getCode()) || SiblingPeek.servingAPeek()) {
            return here;
        }
        try {
            List<Path> named = pathsNamedBy(arguments);
            Optional<SiblingRegistry.Sibling> holder = named.isEmpty() ? Optional.empty() : holderOf(named, known.get(), with);
            if (holder.isEmpty()) {
                return here;
            }
            String workspace = holder.get().workspaceName();
            if (changesCode) {
                // said in the hint, where a refusal says what to do next (its steering is not shown on a refusal); what was stamped on this
                // engine's answer is kept
                String hint = here.getError().getHint() == null ? "" : here.getError().getHint();
                ToolResponse told = ToolResponse.error(here.getError().getCode(), here.getError().getMessage(), (hint + " The engine of the '"
                    + workspace + "' workspace holds this file. A call that changes code is not passed on to another workspace's engine: make it"
                    + " in the chat of that workspace.").strip());
                told.appendStoreAnswer(here.getMeta() == null ? null : here.getMeta().getSteering());
                return told;
            }
            String answeredBy = "Answered by the engine of the '" + workspace + "' workspace, which holds this file; this workspace's engine does"
                + " not, and passed the call on because it changes no code.";
            return call(holder.get(), tool, arguments, with, ANSWER_LIMIT).map(theirs -> asResponse(theirs, answeredBy))
                .orElseGet(() -> ToolResponse.error("SIBLING_DID_NOT_ANSWER", "The engine of the '" + workspace + "' workspace holds this file, but it did"
                    + " not answer the call within " + ANSWER_LIMIT.toSeconds() + " seconds.", "Ask again, or ask in the chat of that workspace."));
        } catch (RuntimeException failed) {
            // the caller already has an answer, and a pass-on that breaks must not take it away
            log.warn("the call of {} could not be passed on to a sibling workspace", tool, failed);
            return here;
        }
    }

    /** The absolute places the call names, under the argument names that name a file or folder, {@code filePaths} and {@code scope.filePath}. */
    static List<Path> pathsNamedBy(JsonNode arguments) {
        List<String> texts = new ArrayList<>();
        if (arguments != null) {
            PATH_NAMES.forEach(name -> texts.add(arguments.path(name).asText("")));
            arguments.path("filePaths").forEach(one -> texts.add(one.asText("")));
            texts.add(arguments.path("scope").path("filePath").asText(""));
        }
        List<Path> places = new ArrayList<>();
        for (String text : texts) {
            try {
                Path place = text.isBlank() ? null : Path.of(text);
                if (place != null && place.isAbsolute()) {
                    places.add(place.normalize());
                }
            } catch (RuntimeException notAPath) {
                // a text that is no path names no place
            }
        }
        return places;
    }

    /**
     * The first sibling with a project that holds one of the places, asked within the budgets a miss may cost ({@link SiblingPeek#PER_SIBLING}
     * each, {@link SiblingPeek#TOTAL_BUDGET} in all): a registry row outlives its engine, so a sibling that does not answer is the ordinary case.
     */
    static Optional<SiblingRegistry.Sibling> holderOf(List<Path> places, List<SiblingRegistry.Sibling> asked, HttpClient with) {
        long deadline = System.nanoTime() + SiblingPeek.TOTAL_BUDGET.toNanos();
        ObjectNode list = JSON.createObjectNode().put("action", "list");
        for (SiblingRegistry.Sibling sibling : asked == null ? List.<SiblingRegistry.Sibling>of() : asked) {
            Duration left = Duration.ofNanos(deadline - System.nanoTime());
            if (left.toMillis() < 1) {
                break;
            }
            Optional<JsonNode> projects = call(sibling, "project", list, with, left.compareTo(SiblingPeek.PER_SIBLING) < 0 ? left : SiblingPeek.PER_SIBLING);
            if (projects.isPresent() && holds(projects.get(), places)) {
                return Optional.of(sibling);
            }
        }
        return Optional.empty();
    }

    /** Whether a project of this answer to {@code project(action=list)} is, or is a folder above, one of the places. */
    static boolean holds(JsonNode projectList, List<Path> places) {
        for (JsonNode project : projectList.path("data").path("projects")) {
            String root = project.path("projectPath").asText("");
            try {
                if (!root.isBlank() && places.stream().anyMatch(place -> place.startsWith(Path.of(root).normalize()))) {
                    return true;
                }
            } catch (RuntimeException notAPath) {
                // a project whose folder cannot be read as a path holds nothing that can be named
            }
        }
        return false;
    }

    /**
     * One tool call to one sibling, answered with the tool's own answer as the sibling sent it; empty when it did not answer within the
     * limit, could not be reached, or would not serve this engine. The whole ask is waited for here and not in the client's timers.
     */
    static Optional<JsonNode> call(SiblingRegistry.Sibling sibling, String tool, JsonNode arguments, HttpClient with, Duration limit) {
        CompletableFuture<HttpResponse<String>> pending = null;
        try {
            ObjectNode message = JSON.createObjectNode().put("jsonrpc", "2.0").put("id", 1).put("method", "tools/call");
            message.putObject("params").put("name", tool).set("arguments", arguments == null ? JSON.createObjectNode() : arguments);
            HttpRequest.Builder request = HttpRequest.newBuilder().uri(URI.create("http://127.0.0.1:" + sibling.port() + "/mcp"))
                .header("Content-Type", "application/json").header(SiblingPeek.PEEK_HEADER, "1").timeout(limit)
                .POST(HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(message)));
            // an engine inside an IDE is reached through its note, which carries no key: it is asked without one
            if (!sibling.token().isBlank()) {
                request.header("Authorization", "Bearer " + sibling.token());
            }
            pending = with.sendAsync(request.build(), HttpResponse.BodyHandlers.ofString());
            HttpResponse<String> response = pending.get(Math.max(1, limit.toMillis()), TimeUnit.MILLISECONDS);
            if (response.statusCode() != 200) {
                return Optional.empty();
            }
            JsonNode text = JSON.readTree(response.body()).path("result").path("content").path(0).path("text");
            return text.isTextual() ? Optional.of(JSON.readTree(text.asText())) : Optional.empty();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return Optional.empty();
        } catch (TimeoutException late) {
            pending.cancel(true);
            return Optional.empty();
        } catch (ExecutionException | java.io.IOException | RuntimeException unreachable) {
            log.debug("the sibling {} on port {} did not answer {}: {}", sibling.workspaceName(), sibling.port(), tool, unreachable.toString());
            return Optional.empty();
        }
    }

    /**
     * A sibling's own answer to the call as a response of this engine, with who answered: its data when it succeeded, its error in its own
     * words when not. A refusal shows no steering, so there the sentence goes into the hint.
     */
    static ToolResponse asResponse(JsonNode theirs, String answeredBy) {
        if (theirs.path("success").asBoolean(false)) {
            ToolResponse answer = ToolResponse.success(theirs.path("data"));
            answer.appendSteering(answeredBy);
            return answer;
        }
        JsonNode error = theirs.path("error");
        return ToolResponse.error(error.path("code").asText("SIBLING_ERROR"), error.path("message").asText("the sibling's engine refused the call"),
            (error.path("hint").asText("") + " " + answeredBy).strip());
    }
}
