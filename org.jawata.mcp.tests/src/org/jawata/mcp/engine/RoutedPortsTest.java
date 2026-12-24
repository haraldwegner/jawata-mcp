package org.jawata.mcp.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.eclipse.core.runtime.IProgressMonitor;
import org.jawata.spi.host.BuildScope;
import org.jawata.spi.lang.BuildVerdict;
import org.jawata.spi.lang.ChangePaths;
import org.jawata.spi.lang.Diagnostic;
import org.jawata.spi.lang.LanguageProvider;
import org.jawata.spi.lang.LoadedWorkspace;
import org.jawata.spi.lang.ProviderContext;
import org.jawata.spi.lang.SourceDiagnostics;
import org.jawata.spi.lang.SourceUnits;
import org.jawata.spi.lang.SymbolAnchors;
import org.jawata.spi.lang.TestReport;
import org.jawata.spi.lang.TestRuntime;
import org.jawata.spi.lang.TestSelection;
import org.jawata.spi.lang.TestTarget;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Sprint 35a M11-4 (routing by project): the test, verdict and per-file check ports of {@link ProviderPorts} answer one routed
 * object over the languages that hold the project or the file a call is about. The stand-in languages here carry real runtime,
 * verdict and per-file check objects that record the calls they get.
 */
class RoutedPortsTest {

    static final ProviderContext CONTEXT = (ProviderContext) Proxy.newProxyInstance(
        ProviderContext.class.getClassLoader(), new Class<?>[] {ProviderContext.class}, (proxy, method, args) -> switch (method.getName()) {
            case "hashCode" -> System.identityHashCode(proxy);
            case "equals" -> proxy == args[0];
            case "toString" -> "context stand-in";
            default -> null;
        });

    @TempDir
    Path scratch;

    /** A stand-in language with a real runtime, verdict and per-file check, each recording the calls it gets. */
    static final class StandLanguage implements LanguageProvider {
        final String name;
        final LoadedWorkspace workspace;
        final boolean answersTests;
        final List<Path> files;
        final List<String> runs = new ArrayList<>();
        final List<String> scopes = new ArrayList<>();
        final List<String> problemFiles = new ArrayList<>();
        final List<Path> inFileAsked = new ArrayList<>();
        final List<Path> visited = new ArrayList<>();
        LoadedWorkspace workspaceSeen;
        final RuntimeSide runtimeSide = new RuntimeSide();
        final VerdictSide verdictSide = new VerdictSide();
        final ChecksSide checksSide = new ChecksSide();

        StandLanguage(String name, LoadedWorkspace workspace, boolean answersTests, List<Path> files) {
            this.name = name;
            this.workspace = workspace;
            this.answersTests = answersTests;
            this.files = files;
        }

        @Override
        public String language() {
            return name;
        }

        @Override
        public BuildVerdict verdict(ProviderContext context) {
            return verdictSide;
        }

        @Override
        public ChangePaths paths(ProviderContext context) {
            return null;
        }

        @Override
        public SymbolAnchors anchors(ProviderContext context) {
            return null;
        }

        @Override
        public Optional<TestRuntime> tests(ProviderContext context) {
            return answersTests ? Optional.of(runtimeSide) : Optional.empty();
        }

        @Override
        public Optional<LoadedWorkspace> workspace(ProviderContext context) {
            return Optional.ofNullable(workspace);
        }

        @Override
        public Optional<SourceDiagnostics> diagnostics(ProviderContext context) {
            return Optional.of(checksSide);
        }

        @Override
        public Optional<SourceUnits> sourceUnits(ProviderContext context) {
            return Optional.empty();
        }

        @Override
        public Set<String> sourceExtensions() {
            return Set.of();
        }

        final class RuntimeSide implements TestRuntime {
            @Override
            public Optional<String> buildAndCheck(String projectName, IProgressMonitor monitor) {
                return Optional.empty();
            }

            @Override
            public Optional<String> frameworkFor(String projectName, String requested) {
                return Optional.empty();
            }

            @Override
            public Path workingFolder(String projectName) {
                return Path.of(projectName);
            }

            @Override
            public Optional<TestTarget> testAt(Path file, int line, int column, boolean wantMethod) {
                return Optional.empty();
            }

            @Override
            public TestReport run(TestSelection selection, IProgressMonitor monitor) {
                runs.add(selection.projectName());
                return new TestReport(List.of(), name, Map.of(), Optional.empty());
            }
        }

        final class VerdictSide implements BuildVerdict {
            @Override
            public Map<String, Set<BuildVerdict.SourceProblem>> problemsIn(List<String> files) {
                problemFiles.addAll(files);
                return Map.of();
            }

            @Override
            public void settle(List<String> files) {
            }

            @Override
            public Optional<String> describeCreated(String file) {
                return Optional.empty();
            }

            @Override
            public BuildScope owned() {
                if (workspace == null) {
                    return BuildScope.of();
                }
                return BuildScope.of(workspace.projects().stream().map(LoadedWorkspace.ProjectInfo::buildName).toArray(String[]::new));
            }

            @Override
            public List<Diagnostic> errors(BuildScope scope, IProgressMonitor monitor) {
                scopes.add(String.join(",", scope.projects()));
                return List.of(row());
            }

            @Override
            public List<Diagnostic> diagnostics(BuildScope scope, IProgressMonitor monitor) {
                scopes.add(String.join(",", scope.projects()));
                return List.of(row());
            }

            private Diagnostic row() {
                return new Diagnostic(name, 0, name, Diagnostic.Severity.ERROR, name, null, null);
            }
        }

        final class ChecksSide implements SourceDiagnostics {
            @Override
            public Optional<List<SourceDiagnostics.Row>> inFile(LoadedWorkspace workspace, Path file) {
                inFileAsked.add(file);
                workspaceSeen = workspace;
                return Optional.of(List.of(new SourceDiagnostics.Row(0, null, null, "error", name, null, null)));
            }

            @Override
            public void inEveryFile(LoadedWorkspace workspace, SourceDiagnostics.FileVisitor visitor) {
                for (Path file : files) {
                    visited.add(file);
                    if (!visitor.visit(file, List.of())) {
                        return;
                    }
                }
            }
        }
    }

    /** Two languages: a holds project pa under folder a, b holds project pb under folder b; each holds one file. */
    record Fixture(StandLanguage a, StandLanguage b, Path aFile, Path bFile) {
    }

    private Fixture fixture(boolean bLoaded, boolean bAnswersTests) throws IOException {
        Path rootA = scratch.resolve("a");
        Path rootB = scratch.resolve("b");
        Path aFile = file(rootA, "src/A.java");
        Path bFile = file(rootB, "src/X.java");
        StandLanguage a = new StandLanguage("a", BoundLanguagesTest.workspace(BoundLanguagesTest.project("pa", rootA)), true, List.of(aFile));
        StandLanguage b = new StandLanguage("b",
            bLoaded ? BoundLanguagesTest.workspace(BoundLanguagesTest.project("pb", rootB)) : null, bAnswersTests, List.of(bFile));
        return new Fixture(a, b, aFile, bFile);
    }

    private static Path file(Path root, String relative) throws IOException {
        Path file = root.resolve(relative);
        Files.createDirectories(file.getParent());
        Files.writeString(file, "class Scratch {}");
        return file;
    }

    private static EngineWhiteboard board(StandLanguage... languages) {
        EngineWhiteboard board = new EngineWhiteboard();
        for (StandLanguage language : languages) {
            board.bindProvider(language);
        }
        return board;
    }

    private static TestSelection selection(String project) {
        return new TestSelection(project, "junit", List.of(), List.of(), List.of(), 60);
    }

    @Test
    void twoLoadedLanguagesAnswerOneTestRuntimeThatRunsEachProjectInItsOwnLanguage() throws IOException {
        Fixture f = fixture(true, true);
        ProviderPorts ports = ProviderPorts.over(board(f.a(), f.b()), CONTEXT, List.of());
        TestRuntime runtime = ports.tests().get();
        assertNotNull(runtime, "two loaded languages answer one test runtime");
        runtime.run(selection("pb"), null);
        assertEquals(List.of("pb"), f.b().runs);
        assertEquals(List.of(), f.a().runs);
        runtime.run(selection("pa"), null);
        assertEquals(List.of("pa"), f.a().runs);
        assertEquals(List.of("pb"), f.b().runs);
    }

    @Test
    void aProjectNoLanguageHoldsIsRefusedNotLoaded() throws IOException {
        Fixture f = fixture(true, true);
        ProviderPorts ports = ProviderPorts.over(board(f.a(), f.b()), CONTEXT, List.of());
        TestRuntime runtime = ports.tests().get();
        assertNotNull(runtime, "two loaded languages answer one test runtime");
        TestReport report = runtime.run(selection("nobody"), null);
        assertTrue(report.refusal().orElse("").contains("is not loaded"), "refusal: " + report.refusal());
        assertEquals(List.of(), f.a().runs);
        assertEquals(List.of(), f.b().runs);
    }

    @Test
    void theVerdictAsksEachLanguageOnlyForItsOwnProjects() throws IOException {
        Fixture f = fixture(true, true);
        ProviderPorts ports = ProviderPorts.over(board(f.a(), f.b()), CONTEXT, List.of());
        BuildVerdict verdict = ports.verdict().get();
        assertNotNull(verdict, "two loaded languages answer one verdict");
        assertEquals(List.of("pa"), f.a().verdictSide.owned().projects());
        assertEquals(List.of("pb"), f.b().verdictSide.owned().projects());
        List<Diagnostic> rows = verdict.diagnostics(BuildScope.of("pa", "pb"), null);
        assertEquals(List.of("a", "b"), rows.stream().map(Diagnostic::message).toList(), "the rows of a, then the rows of b");
        assertEquals(List.of("pa"), f.a().scopes, "a is asked with the scope of pa only");
        assertEquals(List.of("pb"), f.b().scopes, "b is asked with the scope of pb only");
        verdict.problemsIn(List.of(f.aFile().toString(), f.bFile().toString()));
        assertEquals(List.of(f.aFile().toString()), f.a().problemFiles, "a is asked about its own file only");
        assertEquals(List.of(f.bFile().toString()), f.b().problemFiles, "b is asked about its own file only");
    }

    @Test
    void theDiagnosticsGoToTheLanguageHoldingTheFile() throws IOException {
        Fixture f = fixture(true, true);
        ProviderPorts ports = ProviderPorts.over(board(f.a(), f.b()), CONTEXT, List.of());
        SourceDiagnostics checks = ports.diagnostics().get();
        assertNotNull(checks, "two loaded languages answer one per-file check");
        Optional<List<SourceDiagnostics.Row>> rows = checks.inFile(ports.projects().get(), f.bFile());
        assertTrue(rows.isPresent(), "b answers for its own file");
        assertEquals(List.of(f.bFile()), f.b().inFileAsked);
        assertEquals(List.of(), f.a().inFileAsked);
        assertSame(f.b().workspace, f.b().workspaceSeen, "b is handed its own workspace, not the combined one");
        Path outside = scratch.resolve("nowhere").resolve("Z.java");
        assertTrue(checks.inFile(ports.projects().get(), outside).isEmpty(), "a file under no project root is answered empty");
    }

    @Test
    void theSweepStopsAllLanguagesWhenTheVisitorSaysEnough() throws IOException {
        Fixture f = fixture(true, true);
        ProviderPorts ports = ProviderPorts.over(board(f.a(), f.b()), CONTEXT, List.of());
        SourceDiagnostics checks = ports.diagnostics().get();
        assertNotNull(checks, "two loaded languages answer one per-file check");
        List<Path> visits = new ArrayList<>();
        checks.inEveryFile(ports.projects().get(), (file, rows) -> {
            visits.add(file);
            return false;
        });
        assertEquals(1, visits.size(), "the visitor's first no stops every language");
    }

    @Test
    void oneLoadedLanguageKeepsItsOwnObjects() throws IOException {
        Fixture f = fixture(false, true);
        ProviderPorts ports = ProviderPorts.over(board(f.a(), f.b()), CONTEXT, List.of());
        assertSame(f.a().runtimeSide, ports.tests().get());
        assertSame(f.a().verdictSide, ports.verdict().get());
        assertSame(f.a().checksSide, ports.diagnostics().get());
    }

    @Test
    void twoLanguagesButOnlyOneAnswersTheTestPortKeepsThatOnesObject() throws IOException {
        Fixture f = fixture(true, false);
        ProviderPorts ports = ProviderPorts.over(board(f.a(), f.b()), CONTEXT, List.of());
        assertSame(f.a().runtimeSide, ports.tests().get());
    }
}
