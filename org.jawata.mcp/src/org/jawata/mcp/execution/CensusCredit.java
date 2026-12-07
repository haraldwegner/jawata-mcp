package org.jawata.mcp.execution;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.function.BiPredicate;

/**
 * Which files of a hire's census are its own (28h-bugfixes K23). The census is every file that changed in the folder while the hire ran,
 * so when hires work side by side it holds what the others wrote too: a reviewer told not to write was reported as changing three Java
 * files another lead's developer wrote. A file whose recorded writers are all hires outside this hire's account is theirs; a file no
 * call recorded (a shell or an editor the engine does not see) stays with the census, because nothing says whose it is.
 */
public final class CensusCredit {

    private CensusCredit() {
    }

    /**
     * The census split: the files credited to the hire, each file left to others with the hires recorded as writing it, and the files no call
     * recorded while other hires worked beside this one, which nothing says are this hire's (28h-bugfixes 2b_0 S3).
     */
    public record Split(List<String> credited, Map<String, List<String>> others, List<String> unclaimed) {

        public Split(List<String> credited, Map<String, List<String>> others) {
            this(credited, others, List.of());
        }
    }

    /**
     * Splits a hire's census.
     *
     * @param census      the files that changed in the folder while the hire ran, as paths from {@code top}
     * @param planId      the hire's plan id
     * @param top         the repository's top folder the census paths are relative to
     * @param writersOf   the plans recorded as writing a file, as {@link WrittenFiles#writersOf} answers
     * @param isOfAccount whether a plan is the account plan or a hire under it, as {@link HireRegistry#isOfAccount} answers
     * @param othersWorked whether a hire outside this hire's own tree ran while it ran; then a file no call recorded is unclaimed, not credited,
     *     since a hire beside it may have written it with an editor of its own (the stop of 2026-12-07: a read-only piece was reported as
     *     changing the plan, the ledger and three evidence files its siblings wrote)
     */
    public static Split split(List<String> census, String planId, Path top, BiFunction<Path, String, Set<String>> writersOf,
            BiPredicate<String, String> isOfAccount, boolean othersWorked) {
        List<String> credited = new ArrayList<>();
        Map<String, List<String>> others = new LinkedHashMap<>();
        List<String> unclaimed = new ArrayList<>();
        for (String file : census) {
            Set<String> writers = writersOf.apply(top, file);
            if (!writers.isEmpty() && writers.stream().noneMatch(writer -> isOfAccount.test(writer, planId))) {
                others.put(file, List.copyOf(writers));
            } else if (writers.isEmpty() && othersWorked) {
                unclaimed.add(file);
            } else {
                credited.add(file);
            }
        }
        return new Split(List.copyOf(credited), Map.copyOf(others), List.copyOf(unclaimed));
    }
}
