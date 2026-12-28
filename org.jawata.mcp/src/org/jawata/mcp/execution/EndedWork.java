package org.jawata.mcp.execution;

import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;

/**
 * What is kept of an ended hire so that a correction can continue it (28h-bugfixes 2e W10, D13 item 6; 2f S6, spec D14 item 23): the call that
 * hired it, the brain session it ended in, its name, its seat and its lead, the answer it gave, the context size it ended at, whether it ended
 * clean, whether it reached its seat's size and when it ended. Kept for the engine's run for every ended hire; {@link #continuedBy} is the one
 * place that decides how a correction of it goes on.
 *
 * @param call               the arguments of the call that hired the worker
 * @param session            the brain session id the worker ended in
 * @param name               the worker's name
 * @param seat               the worker's seat
 * @param leadId             the plan id of the lead that hired the worker
 * @param answer             the JSON text of the worker's answer data (its plan, answer text, changed files, changes, checks); a text that is no
 *                           JSON object is read as the worker's answer text alone
 * @param contextTokensAtEnd the context size in tokens the worker last reported before it ended
 * @param endedClean         whether the worker ended clean
 * @param reachedItsSize     whether the worker reached its seat's compaction size
 * @param endedAtMs          the epoch milliseconds the worker ended at
 */
public record EndedWork(JsonNode call, String session, String name, String seat, String leadId, String answer, long contextTokensAtEnd,
        boolean endedClean, boolean reachedItsSize, long endedAtMs) {

    /** A correction goes on in the worker's session up to this share of its seat's replace-at size: 4 of 5, that is 80 %. */
    private static final long SESSION_SHARE_NUMERATOR = 4L;

    /** The denominator of {@link #SESSION_SHARE_NUMERATOR}. */
    private static final long SESSION_SHARE_DENOMINATOR = 5L;

    /** A pm idle for this long, one hour, starts a correction from its record whatever its size. */
    private static final long PM_IDLE_MS = 3_600_000L;

    /** The seat whose sessions go stale when they idle. */
    private static final String PM_SEAT = "pm";

    private static final ObjectMapper JSON = new ObjectMapper();

    /**
     * How a correction of this worker goes on (spec D14 item 23 (b), (c)). A correction whose files share none with the files the worker changed
     * is {@link Continuation.Refused}, the sentence naming the fresh hire. Otherwise it goes on {@link Continuation.InItsSession} while the worker
     * ended at or below 80 % of {@code seatReplaceAtTokens}, and {@link Continuation.FromTheRecord} above that, and for a pm that has idled
     * for an hour or more at {@code nowMs}.
     *
     * @param correction          what the hirer asks the worker to put right
     * @param claims              the files the correcting call claims, as {@link HireRegistry#fileClaim} writes them; when it names none, the
     *                            test is that the worker changed a file
     * @param seatReplaceAtTokens the seat's replace-at size as the seat file reads now
     * @param nowMs               the epoch milliseconds now
     * @return how the correction goes on
     */
    public Continuation continuedBy(String correction, List<String> claims, long seatReplaceAtTokens, long nowMs) {
        JsonNode data = answerData();
        Set<String> changed = changedFiles(data);
        Set<String> claimed = normalised(claims);
        boolean shares = claimed.isEmpty() ? !changed.isEmpty() : changed.stream().anyMatch(file -> claimed.stream().anyMatch(claim -> covers(claim, file)));
        if (!shares) {
            String plan = data.path("plan").asText("");
            return new Continuation.Refused("A correction continues the worker's own work, and this one names no file the worker changed ("
                + (changed.isEmpty() ? "the worker changed none" : String.join(", ", changed)) + "). Hire a fresh worker for it: hire(fixes=" + plan
                + ", claims=<the files to correct>).");
        }
        boolean pmGoneStale = PM_SEAT.equals(seat) && nowMs - endedAtMs >= PM_IDLE_MS;
        boolean pastEightyPercent = contextTokensAtEnd * SESSION_SHARE_DENOMINATOR > seatReplaceAtTokens * SESSION_SHARE_NUMERATOR;
        if (pmGoneStale || pastEightyPercent) {
            return new Continuation.FromTheRecord(record() + "\nThe correction now asked:\n" + correction + "\n", name);
        }
        return new Continuation.InItsSession(session, name);
    }

    /**
     * The engine's record of this worker that fills a new session in its place, the way main is compacted: the task (and the work it corrected,
     * when the call was itself a correction), the files it changed with their diffs, its checks with their results and its last report.
     *
     * @return the record as text
     */
    public String record() {
        JsonNode data = answerData();
        StringBuilder text = new StringBuilder();
        text.append("Task:\n").append(call.path("brief").asText("")).append('\n');
        if (call.hasNonNull("fixes")) {
            text.append("This task corrected the work of ").append(call.get("fixes").asText()).append(".\n");
        }
        text.append("\nFiles changed:\n");
        if (data.path("changedFiles").isEmpty()) {
            text.append("none\n");
        }
        for (JsonNode file : data.path("changedFiles")) {
            text.append("- ").append(file.asText()).append('\n');
        }
        for (JsonNode change : data.path("changes")) {
            text.append("Diff of ").append(change.path("path").asText()).append(":\n- ").append(change.path("oldText").asText().replace("\n", "\n- "))
                .append("\n+ ").append(change.path("newText").asText().replace("\n", "\n+ ")).append('\n');
        }
        text.append('\n');
        HireReport.appendChecks(text, data);
        text.append("\nLast report:\n").append(lastReport()).append('\n');
        return text.toString();
    }

    /**
     * The last report of this worker's answer: the summary under its last REPORT line, as the lead reads it.
     *
     * @return the last report, or a line that says there is none
     */
    public String lastReport() {
        return HireReport.summaryOf(answerData());
    }

    /** The answer as a JSON object: the parsed answer text, or an object holding the text as the worker's answer when it is no JSON object. */
    private JsonNode answerData() {
        try {
            JsonNode parsed = answer == null ? null : JSON.readTree(answer);
            if (parsed != null && parsed.isObject()) {
                return parsed;
            }
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            // not JSON: the text is the worker's own answer
        }
        return JsonNodeFactory.instance.objectNode().put("answer", answer == null ? "" : answer);
    }

    /** The files the worker changed: its answer's changed files and the files recorded as written under its plan, written as claims are. */
    private Set<String> changedFiles(JsonNode data) {
        Set<String> named = new LinkedHashSet<>();
        data.path("changedFiles").forEach(file -> named.add(file.asText()));
        String plan = data.path("plan").asText("");
        if (!plan.isBlank()) {
            named.addAll(WrittenFiles.shared().writtenBy(plan));
        }
        return normalised(List.copyOf(named));
    }

    /** The paths as {@link HireRegistry#fileClaim} writes a claim, relative ones read from the working directory of the worker's call. */
    private Set<String> normalised(List<String> paths) {
        Path workingDirectory = Path.of(call.path("workingDirectory").asText(""));
        Set<String> claims = new LinkedHashSet<>();
        for (String path : paths) {
            if (path == null || path.isBlank()) {
                continue;
            }
            claims.add(HireRegistry.shared().fileClaim(workingDirectory, path).orElse(path.strip().replace('\\', '/')));
        }
        return claims;
    }

    /** Whether the claim is the file or a folder that holds it. */
    private static boolean covers(String claim, String file) {
        return file.equals(claim) || file.startsWith(claim.endsWith("/") ? claim : claim + "/");
    }
}
