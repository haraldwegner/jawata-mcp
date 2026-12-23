package org.jawata.cpp;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.eclipse.core.runtime.IProgressMonitor;
import org.jawata.spi.host.BuildScope;
import org.jawata.spi.lang.BuildVerdict;
import org.jawata.spi.lang.Diagnostic;

/** The empty C++ build verdict: nothing is compiled yet, so no file has a problem. */
final class CppBuildVerdict implements BuildVerdict {

    @Override
    public Map<String, Set<SourceProblem>> problemsIn(List<String> files) {
        return Map.of();
    }

    @Override
    public void settle(List<String> files) {
        // Nothing is compiled, so nothing needs to settle before the next ask.
    }

    @Override
    public Optional<String> describeCreated(String file) {
        return Optional.empty();
    }

    @Override
    public BuildScope owned() {
        return BuildScope.of();
    }

    @Override
    public List<Diagnostic> errors(BuildScope scope, IProgressMonitor monitor) {
        return List.of();
    }
}
