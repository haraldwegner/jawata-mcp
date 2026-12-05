package org.jawata.mcp.coverage;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * What a mutation run's gate counts (28h-bugfixes H20 (d), H8). A gate on a change asks that no mutant survives in the lines the change
 * touched. On 2026-12-04 the gate counted every survivor of a large class as an error, 15 of them none in the changed lines, and the hire read
 * as failed; another answer said "22 error(s)" for 22 survivors. So: when the files of the mutated classes have changed lines, only survivors
 * and abort conversions on those lines count, and the rest are reported as elsewhere; when they have none, the whole class is judged, as
 * before, and the answer says which it judged.
 *
 * @param judged         {@code "changed lines"} or {@code "whole class"}
 * @param errorCount     the mutants the gate counts
 * @param inChangedLines the survivors and abort conversions on changed lines (all of them when the whole class is judged)
 * @param elsewhere      how many survivors and abort conversions lie outside the changed lines
 */
public record MutationVerdict(String judged, int errorCount, List<Map<String, Object>> inChangedLines, int elsewhere) {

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
        List<Map<String, Object>> all = new ArrayList<>(survivors);
        all.addAll(abortConversions);
        boolean anyChangeInTheirFiles = all.stream().anyMatch(row -> !changedLinesOf(row, changedLinesByFile).isEmpty());
        if (!anyChangeInTheirFiles) {
            return new MutationVerdict("whole class", all.size(), List.copyOf(all), 0);
        }
        List<Map<String, Object>> inChange = new ArrayList<>();
        for (Map<String, Object> row : all) {
            Object line = row.get("line");
            if (line instanceof Number number && changedLinesOf(row, changedLinesByFile).contains(number.intValue())) {
                inChange.add(row);
            }
        }
        return new MutationVerdict("changed lines", inChange.size(), List.copyOf(inChange), all.size() - inChange.size());
    }

    /** The changed lines of the file that holds the row's class: the top-level type's path, found as the end of a changed file's path. */
    private static Set<Integer> changedLinesOf(Map<String, Object> row, Map<String, Set<Integer>> changedLinesByFile) {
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
