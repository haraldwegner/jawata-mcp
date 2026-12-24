package org.jawata.mcp.engine;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.eclipse.core.runtime.IProgressMonitor;
import org.jawata.spi.host.BuildScope;
import org.jawata.spi.lang.BuildVerdict;
import org.jawata.spi.lang.Diagnostic;
import org.jawata.spi.lang.LoadedWorkspace;

/**
 * The build verdict the verdict port answers when two or more bound languages answer it: the file calls go to the part whose
 * project root holds each file, the project calls to the parts whose own projects the scope names.
 */
final class RoutedVerdict implements BuildVerdict {

    /** One language's workspace and its own verdict. */
    record Part(LoadedWorkspace workspace, BuildVerdict verdict) {
    }

    private final List<Part> parts;

    RoutedVerdict(List<Part> parts) {
        this.parts = List.copyOf(parts);
    }

    @Override
    public Map<String, Set<BuildVerdict.SourceProblem>> problemsIn(List<String> files) {
        Map<String, Set<BuildVerdict.SourceProblem>> answer = new LinkedHashMap<>();
        for (Part part : parts) {
            List<String> own = filesHeldBy(part, files);
            if (!own.isEmpty()) {
                answer.putAll(part.verdict().problemsIn(own));
            }
        }
        return answer;
    }

    @Override
    public void settle(List<String> files) {
        for (Part part : parts) {
            List<String> own = filesHeldBy(part, files);
            if (!own.isEmpty()) {
                part.verdict().settle(own);
            }
        }
    }

    @Override
    public Optional<String> describeCreated(String file) {
        return partOfFile(file).flatMap(part -> part.verdict().describeCreated(file));
    }

    @Override
    public BuildScope owned() {
        List<String> names = new ArrayList<>();
        for (Part part : parts) {
            names.addAll(part.verdict().owned().projects());
        }
        return BuildScope.of(names.toArray(String[]::new));
    }

    @Override
    public List<Diagnostic> errors(BuildScope scope, IProgressMonitor monitor) {
        return gather(scope, (part, own) -> part.verdict().errors(own, monitor));
    }

    @Override
    public List<Diagnostic> diagnostics(BuildScope scope, IProgressMonitor monitor) {
        return gather(scope, (part, own) -> part.verdict().diagnostics(own, monitor));
    }

    @Override
    public List<Diagnostic> tasks(BuildScope scope, IProgressMonitor monitor) {
        return gather(scope, (part, own) -> part.verdict().tasks(own, monitor));
    }

    @Override
    public List<Diagnostic> diagnosticsIn(String file) {
        return partOfFile(file).map(part -> part.verdict().diagnosticsIn(file)).orElse(List.of());
    }

    /** Asks each part only for the names of the scope its own owned projects list, and concatenates the answers in part order. */
    private List<Diagnostic> gather(BuildScope scope, PartCall call) {
        List<Diagnostic> answer = new ArrayList<>();
        for (Part part : parts) {
            List<String> names = new ArrayList<>();
            List<String> owned = part.verdict().owned().projects();
            for (String name : scope.projects()) {
                if (owned.contains(name)) {
                    names.add(name);
                }
            }
            if (!names.isEmpty()) {
                answer.addAll(call.ask(part, BuildScope.of(names.toArray(String[]::new))));
            }
        }
        return answer;
    }

    private Optional<Part> partOfFile(String file) {
        Path absolute = Path.of(file).toAbsolutePath().normalize();
        return parts.stream().filter(part -> RoutedTests.holdsFile(part.workspace(), absolute)).findFirst();
    }

    private static List<String> filesHeldBy(Part part, List<String> files) {
        List<String> own = new ArrayList<>();
        for (String file : files) {
            Path absolute = Path.of(file).toAbsolutePath().normalize();
            if (RoutedTests.holdsFile(part.workspace(), absolute)) {
                own.add(file);
            }
        }
        return own;
    }

    /** One part's call over the scope it is asked for. */
    private interface PartCall {
        List<Diagnostic> ask(Part part, BuildScope scope);
    }
}
