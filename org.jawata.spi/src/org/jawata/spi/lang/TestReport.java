package org.jawata.spi.lang;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * What a language's test runtime answers a run with: one row per test, the output tail, the language's own answer fields, and the
 * reason when it would not run.
 *
 * @param rows       one row per test the run reported
 * @param outputTail the end of the run's output
 * @param details    language-specific answer fields the tool adds to its answer unchanged
 * @param refusal    why the run was not made; empty for a run that was made
 */
public record TestReport(List<TestRow> rows, String outputTail, Map<String, Object> details, Optional<String> refusal) {

    /** A report of a run that was not made. */
    public static TestReport refused(String reason) {
        return new TestReport(List.of(), "", Map.of(), Optional.of(reason));
    }

    /** A report of a run that was made. */
    public static TestReport of(List<TestRow> rows, String outputTail, Map<String, Object> details) {
        return new TestReport(rows, outputTail, details, Optional.empty());
    }
}
