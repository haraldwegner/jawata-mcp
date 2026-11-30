package org.jawata.mcp.execution;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * The tokens a brain reported spending, read from its own final event (the sprint spec, 2026-10-11:
 * "read from each brain's own final event. Where a brain does not report tokens, the record says so;
 * it never shows zero").
 *
 * <p>ABSENT IS NOT ZERO, for the same reason a missing dollar cost is not zero: a brain that reported
 * nothing is not a brain that spent nothing, and a figure of 0 would be read as an efficient run.
 * So a dialect that does not read a usage block, or whose final event carried none, yields no
 * {@code TokenUsage} at all, and the record says "NOT REPORTED BY THIS BRAIN".</p>
 *
 * <p>The fields are normalised so that {@link #spent()} means the same thing for every brain: {@code
 * input} is ALL the input tokens, with any cached part included, and {@code cached} is how much of
 * that the brain said it served from cache. Vendors differ in whether their own input figure already
 * includes the cached part (codex's does, claude's does not), so each dialect adds the cached part
 * where the vendor leaves it out. {@code reasoning} is the part of {@code output} spent thinking and is
 * informational: it is already inside {@code output}.</p>
 *
 * @param input     all input tokens, cached part included
 * @param cached    the part of {@code input} re-read from the cache, left out of {@link #spent()}
 * @param output    all output tokens, reasoning included
 * @param reasoning the part of {@code output} that was reasoning; informational
 * @param basis     one line saying how the figures were read, so a reader sees what is vendor-reported
 *                  and what this class normalised
 * @param reReadsApart whether the program reported its cache re-reads apart; false means {@link #spent()} could
 *                  not leave them out, and the card says so
 */
public record TokenUsage(long input, long cached, long output, long reasoning, String basis, boolean reReadsApart) {

    /**
     * What the run spent: new input plus output. Input re-read from the cache is left out (28h-bugfixes 1a.11): a
     * conversation re-read on every model call is not new work, and counting it made a five-minute hire read as millions
     * of tokens. Input written to the cache stays in. Where the program does not report its re-reads apart
     * ({@link #reReadsApart()} false), nothing can be left out, and the figure is the program's whole input.
     */
    public long spent() {
        return input - cached + output;
    }

    /**
     * Reads a usage block whose keys the vendor names: {@code reReadKey} is the input re-read from the cache,
     * {@code writeKeys} the input written to it; both are added to the input when the vendor leaves them out.
     *
     * @return empty when the node is missing, is not an object, or carries neither an input nor an
     *         output count: a block with neither is not a report
     */
    static Optional<TokenUsage> read(JsonNode usage, String inputKey, boolean inputIncludesCached, String reReadKey, String[] writeKeys, String outputKey, String reasoningKey, String basis) {
        if (usage == null || !usage.isObject()) {
            return Optional.empty();
        }
        boolean hasInput = usage.path(inputKey).isNumber();
        boolean hasOutput = usage.path(outputKey).isNumber();
        if (!hasInput && !hasOutput) {
            return Optional.empty();
        }
        long input = usage.path(inputKey).asLong(0);
        boolean reReadsApart = reReadKey != null && usage.path(reReadKey).isNumber();
        long cached = reReadsApart ? usage.path(reReadKey).asLong(0) : 0;
        long written = 0;
        for (String key : writeKeys) {
            written += usage.path(key).asLong(0);
        }
        long output = usage.path(outputKey).asLong(0);
        long reasoning = reasoningKey == null ? 0 : usage.path(reasoningKey).asLong(0);
        return Optional.of(new TokenUsage(inputIncludesCached ? input : input + cached + written, cached, output,
            reasoning, basis, reReadsApart));
    }

    /** The figures as an object for a record or an answer, with the one that is divided and the basis. */
    public Map<String, Object> asMap() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("input", input);
        m.put("cached", cached);
        m.put("output", output);
        m.put("reasoning", reasoning);
        m.put("spent", spent());
        m.put("reReadsApart", reReadsApart);
        m.put("basis", basis);
        return m;
    }

    /** Two reports of one run added together, for a brain that reports per turn rather than once. */
    TokenUsage plus(TokenUsage other) {
        return new TokenUsage(input + other.input, cached + other.cached, output + other.output,
            reasoning + other.reasoning, basis, reReadsApart && other.reReadsApart);
    }
}
