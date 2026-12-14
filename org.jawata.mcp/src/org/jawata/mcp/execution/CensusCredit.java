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
     * The census split: the files credited to the hire, and each file left to others with the hires recorded as writing it or, for a file no
     * call recorded, the running hire whose claims hold it.
     */
    public record Split(List<String> credited, Map<String, List<String>> others) {
    }

    /**
     * Splits a hire's census.
     *
     * @param census      the files that changed in the folder while the hire ran, as paths from {@code top}
     * @param planId      the hire's plan id
     * @param top         the repository's top folder the census paths are relative to
     * @param writersOf   the plans recorded as writing a file, as {@link WrittenFiles#writersOf} answers
     * @param isOfAccount whether a plan is the account plan or a hire under it, as {@link HireRegistry#isOfAccount} answers
     * @param claimantOutside the running hire outside this hire's account whose claims hold a file, as {@link HireRegistry#claimantOutside}
     *     answers; a file no call recorded that such a hire claims is that hire's (the commit asks the same, GitTool, F28/F29), any other
     *     file no call recorded is this hire's, so a write its own shell or editor made is credited, committed and told up (2b_0, the
     *     architect's C2b finding 1: a flag "others worked beside" moved such a file out of every reader's sight)
     */
    public static Split split(List<String> census, String planId, Path top, BiFunction<Path, String, Set<String>> writersOf,
            BiPredicate<String, String> isOfAccount, java.util.function.Function<String, java.util.Optional<String>> claimantOutside) {
        List<String> credited = new ArrayList<>();
        Map<String, List<String>> others = new LinkedHashMap<>();
        for (String file : census) {
            Set<String> writers = writersOf.apply(top, file);
            if (!writers.isEmpty() && writers.stream().noneMatch(writer -> isOfAccount.test(writer, planId))) {
                others.put(file, List.copyOf(writers));
            } else if (writers.isEmpty() && claimantOutside.apply(file).isPresent()) {
                others.put(file, List.of(claimantOutside.apply(file).get()));
            } else {
                credited.add(file);
            }
        }
        return new Split(List.copyOf(credited), Map.copyOf(others));
    }

    /**
     * The credited files for which no write was recorded at all (28h-bugfixes 2e W16, D13 item 6: a hire's report lists only its own
     * changes). Such a file stays credited, so a commit of the hire takes it as before; but nothing says the hire wrote it. It may be the
     * hire's own shell, and it may be the person, another session or a build that changed it while the hire ran. A lead is told the names of
     * the files a write of the hire was recorded for, and the number of these.
     *
     * @param credited  the files {@link #split} credited to the hire, as paths from {@code top}
     * @param top       the repository's top folder the paths are relative to
     * @param writersOf the plans recorded as writing a file, as {@link WrittenFiles#writersOf} answers
     */
    public static List<String> unrecorded(List<String> credited, Path top, BiFunction<Path, String, Set<String>> writersOf) {
        return credited.stream().filter(file -> writersOf.apply(top, file).isEmpty()).toList();
    }
}
