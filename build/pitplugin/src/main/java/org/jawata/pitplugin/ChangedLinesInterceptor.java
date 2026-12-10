package org.jawata.pitplugin;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.pitest.bytecode.analysis.ClassTree;
import org.pitest.mutationtest.build.InterceptorType;
import org.pitest.mutationtest.build.MutationInterceptor;
import org.pitest.mutationtest.engine.Mutater;
import org.pitest.mutationtest.engine.MutationDetails;

/**
 * Keeps only the mutants that sit on a line the git diff changed. The engine writes the changed lines to a file, one line per changed Java file
 * ({@code <repository-relative path> TAB <comma-separated 1-based lines>}) and names that file in the system property
 * {@value #PROPERTY} of the PIT JVM. With the property absent or blank every mutant is kept, so plain PIT use is unchanged.
 *
 * <p>A mutant belongs to a changed file when the path of its source (its package path, a slash, its file name) equals the changed path or is the
 * end of it after a slash. That is the same rule as MutationVerdict#changedLinesOf in the engine, written a second time because the two live in
 * different jars; CoverageMutationChangedLinesTest is what fails if the two drift.
 */
public final class ChangedLinesInterceptor implements MutationInterceptor {

    /** The system property the engine's MutationService names the changed-lines file in. */
    static final String PROPERTY = "jawata.pit.changedLines";

    /** The changed lines by path, or null when every mutant is kept. */
    private final Map<String, Set<Integer>> changed;

    ChangedLinesInterceptor(String file) {
        this.changed = file == null || file.isBlank() ? null : read(Path.of(file));
    }

    private static Map<String, Set<Integer>> read(Path file) {
        Map<String, Set<Integer>> byPath = new HashMap<>();
        try {
            for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                int tab = line.indexOf('\t');
                if (tab <= 0) {
                    continue;
                }
                Set<Integer> lines = byPath.computeIfAbsent(line.substring(0, tab), key -> new HashSet<>());
                for (String number : line.substring(tab + 1).split(",")) {
                    if (!number.isBlank()) {
                        lines.add(Integer.parseInt(number.trim()));
                    }
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException("the changed-lines file " + file + " could not be read", e);
        }
        return byPath;
    }

    @Override
    public InterceptorType type() {
        return InterceptorType.FILTER;
    }

    @Override
    public void begin(ClassTree clazz) {
        // nothing to prepare: the decision is made per mutant
    }

    @Override
    public Collection<MutationDetails> intercept(Collection<MutationDetails> mutations, Mutater m) {
        if (changed == null) {
            return mutations;
        }
        List<MutationDetails> kept = new ArrayList<>();
        for (MutationDetails mutation : mutations) {
            if (isChanged(mutation)) {
                kept.add(mutation);
            }
        }
        return kept;
    }

    private boolean isChanged(MutationDetails mutation) {
        String internal = mutation.getClassName().asInternalName();
        int slash = internal.lastIndexOf('/');
        String source = (slash < 0 ? "" : internal.substring(0, slash + 1)) + mutation.getFilename();
        for (Map.Entry<String, Set<Integer>> one : changed.entrySet()) {
            String path = one.getKey();
            if ((path.equals(source) || path.endsWith("/" + source)) && one.getValue().contains(mutation.getLineNumber())) {
                return true;
            }
        }
        return false;
    }

    @Override
    public void end() {
        // nothing to release
    }
}
