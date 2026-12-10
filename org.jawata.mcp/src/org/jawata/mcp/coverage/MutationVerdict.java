package org.jawata.mcp.coverage;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

/**
 * What a mutation run's gate counts (28h-bugfixes H20 (d), H8). A gate on a change asks that no mutant survives in the lines the change
 * touched. On 2026-12-04 the gate counted every survivor of a large class as an error, 15 of them none in the changed lines, and the hire read
 * as failed; another answer said "22 error(s)" for 22 survivors. So (row 28hb-225): a survivor is a hint for the author, a change no test
 * noticed, and NEVER counts as an error; only an abort conversion (a test that aborted under the change instead of failing) counts. When the
 * files of the mutated classes have changed lines, only the rows on those lines are hints or counted, and the rest are reported as elsewhere;
 * when they have none, the whole class is judged and every survivor is a hint, and the answer says which it judged.
 *
 * @param judged         {@code "changed lines"} or {@code "whole class"}
 * @param errorCount     the abort conversions the gate counts, and nothing else
 * @param inChangedLines the abort conversions that count: those on changed lines (all of them when the whole class is judged)
 * @param elsewhere      how many survivors and abort conversions lie outside the changed lines
 * @param hints          the survivors on changed lines (all survivors when the whole class is judged); advice, never counted
 */
public record MutationVerdict(String judged, int errorCount, List<Map<String, Object>> inChangedLines, int elsewhere, List<Map<String, Object>> hints) {

    /**
     * Judges the run's rows against the changed lines.
     *
     * @param survivors          rows with {@code symbol} ({@code pkg.Type#method}, a nested type as {@code pkg.Type$Inner#method}) and
     *                           {@code line}
     * @param abortConversions   rows of the same shape
     * @param changedLinesByFile repository-relative path to the changed lines on its new side
     */
    public static MutationVerdict of(List<Map<String, Object>> survivors, List<Map<String, Object>> abortConversions,
            Map<String, Set<Integer>> changedLinesByFile) {
        boolean anyChangeInTheirFiles = Stream.concat(survivors.stream(), abortConversions.stream())
            .anyMatch(row -> !changedLinesOf(row, changedLinesByFile).isEmpty());
        if (!anyChangeInTheirFiles) {
            return new MutationVerdict("whole class", abortConversions.size(), List.copyOf(abortConversions), 0, List.copyOf(survivors));
        }
        List<Map<String, Object>> hints = onChangedLines(survivors, changedLinesByFile);
        List<Map<String, Object>> counted = onChangedLines(abortConversions, changedLinesByFile);
        int elsewhere = survivors.size() - hints.size() + abortConversions.size() - counted.size();
        return new MutationVerdict("changed lines", counted.size(), counted, elsewhere, hints);
    }

    /** The rows whose line is one of the changed lines of their file. */
    private static List<Map<String, Object>> onChangedLines(List<Map<String, Object>> rows, Map<String, Set<Integer>> changedLinesByFile) {
        List<Map<String, Object>> onChange = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            if (row.get("line") instanceof Number number && changedLinesOf(row, changedLinesByFile).contains(number.intValue())) {
                onChange.add(row);
            }
        }
        return List.copyOf(onChange);
    }

    /** The changed lines of the file that holds the row's class: the top-level type's path, found as the end of a changed file's path. */
    static Set<Integer> changedLinesOf(Map<String, Object> row, Map<String, Set<Integer>> changedLinesByFile) {
        String symbol = String.valueOf(row.getOrDefault("symbol", ""));
        String type = symbol.contains("#") ? symbol.substring(0, symbol.indexOf('#')) : symbol;
        if (type.contains("$")) {
            type = type.substring(0, type.indexOf('$'));
        }
        if (type.isEmpty()) {
            return Set.of();
        }
        String file = type.replace('.', '/') + ".java";
        for (Map.Entry<String, Set<Integer>> changed : changedLinesByFile.entrySet()) {
            String path = changed.getKey().replace('\\', '/');
            if (path.equals(file) || path.endsWith("/" + file)) {
                return changed.getValue();
            }
        }
        return Set.of();
    }
}
