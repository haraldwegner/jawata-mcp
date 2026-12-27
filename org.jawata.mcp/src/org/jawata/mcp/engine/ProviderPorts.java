package org.jawata.mcp.engine;

import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;

import org.jawata.spi.lang.LanguageProvider;
import org.jawata.spi.lang.LoadedWorkspace;
import org.jawata.spi.lang.ProviderContext;
import org.jawata.spi.lang.SymbolAnchors;
import org.jawata.spi.lang.TestRuntime;

/**
 * What the tools that name no language hold of the languages (Sprint 28k, E19; contract §4.5): memory's symbol anchors and the
 * forked-run port. Each is read at the moment of the ask from one bound provider: the owner of a place the call names decides;
 * with no owner the providers holding a loaded project answer, every provider only while none holds one; while several answer
 * one port it answers null. {@code over(board, context, places)} is the builder. A tool holding these never names a provider,
 * and starts working when a language arrives.
 *
 * @param anchors the anchors of the one bound provider that has them, or null while none or several have them
 * @param tests   the test runtime of the one bound provider that can run tests, or null while none or several can
 * @param languages the names of the languages bound now, in the order they bound; empty while none is
 * @param testLanguages the names of the bound languages whose providers answer tests, in the order they bound; empty while none does
 */
public record ProviderPorts(Supplier<SymbolAnchors> anchors, Supplier<TestRuntime> tests, Supplier<java.util.List<String>> languages, java.util.function.Supplier<org.jawata.spi.lang.LoadedWorkspace> workspace, java.util.function.Supplier<org.jawata.spi.lang.LoadedWorkspace> projects, java.util.function.Supplier<org.jawata.spi.lang.BuildVerdict> verdict, java.util.function.Supplier<org.jawata.spi.lang.SourceDiagnostics> diagnostics, java.util.function.Supplier<org.jawata.spi.lang.SourceUnits> sourceUnits, java.util.function.Function<java.util.List<String>, org.jawata.mcp.change.ChangeContext> changes, java.util.function.BiFunction<String, String, java.util.List<org.jawata.spi.lang.SymbolNavigation>> navigationsAt,Supplier<java.util.List<String>> testLanguages, Supplier<String> editingRules,
                          Supplier<java.util.List<String>> diagnosticLanguages, Supplier<java.util.List<String>> buildLanguages,
                          java.util.function.Function<String, Optional<RenameRoute>> renameRoute,
                          Supplier<java.util.List<String>> renamingLanguages) {

    /** The owner of a file that a rename of its place goes to: the owner's language and its renaming. */
    public record RenameRoute(String language, org.jawata.spi.lang.Renaming renaming) {
    }

    /** The ports over the languages bound on {@code board} now and later, each provider asked under {@code context}. */
    public static ProviderPorts over(EngineWhiteboard board, ProviderContext context, List<Path> places) {
        return new ProviderPorts(
            () -> only(choice(board, context, places).stream()
                .map(provider -> provider.anchors(context))
                .filter(Objects::nonNull)
                .toList(), null),
            () -> tests(board, context, places),
            () -> board.providers().stream().map(LanguageProvider::language).toList(),
            () -> only(choice(board, context, places).stream()
                .map((LanguageProvider provider) -> provider.workspace(context))
                .flatMap(Optional::stream)
                .toList(), LoadedWorkspace.NONE),
            // all bound languages' workspaces as one, for the readers of every project (project list, add, remove, health_check); the workspace port above keeps the one-language answer the Java tools cast
            () -> org.jawata.mcp.engine.CombinedWorkspace.of(BoundLanguages.over(board, context).bounds()),
            () -> verdict(board, context, places),
            () -> diagnostics(board, context, places),
            () -> only(choice(board, context, places).stream()
                .map((LanguageProvider provider) -> provider.sourceUnits(context))
                .flatMap(Optional::stream)
                .toList(), null),
            // What a change is applied under: the host's writes and reconciler, and the verdict and paths of the one bound language
            // that owns its files; none or several owners answer null.
            files -> changeFor(board, context, files),
            (file, projectKey) -> navigationsAt(board, context, file, projectKey),
            () -> board.providers().stream()
                .filter((LanguageProvider provider) -> provider.tests(context).isPresent())
                .map(LanguageProvider::language)
                .toList(),
            // The editing rules of the providers bound now, read at each ask.
            () -> new org.jawata.mcp.execution.RoleTools(board.providers()).render(),
            // The languages whose providers answer a per-file check, and those whose compile check is bound: the build is the host's
            // for every bound language that names no build of its own (35a M4).
            () -> board.providers().stream()
                .filter((LanguageProvider provider) -> provider.diagnostics(context).isPresent())
                .map(LanguageProvider::language)
                .toList(),
            () -> board.providers().stream()
                .filter((LanguageProvider provider) -> provider.verdict(context) != null)
                .map(LanguageProvider::language)
                .toList(),
            // The rename route of a file: its owner's language and renaming; no owner, no route.
            file -> parsed(file).flatMap(place -> ownerOfPlace(BoundLanguages.over(board, context), place))
                .flatMap(owner -> owner.renaming(context)
                    .map(renaming -> new RenameRoute(owner.language(), renaming))),
            // The languages, in bind order, whose providers offer a renaming.
            () -> board.providers().stream()
                .filter((LanguageProvider provider) -> provider.renaming(context).isPresent())
                .map(LanguageProvider::language)
                .toList());
    }

    /**
     * The ports of the languages bound now and later, choosing by no place: every port is answered by the one provider that
     * holds a loaded project, or by every provider while none holds one.
     */
    public static ProviderPorts over(EngineWhiteboard board, ProviderContext context) {
        return over(board, context, List.of());
    }

    /** The change context of the one provider that owns the files, or null while none or several own them. */
    private static org.jawata.mcp.change.ChangeContext changeFor(EngineWhiteboard board, ProviderContext context, List<String> files) {
        List<Path> places = files.stream().map(ProviderPorts::parsed).flatMap(Optional::stream).toList();
        List<LanguageProvider> providers = choice(board, context, places);
        if (providers.size() != 1) {
            return null;
        }
        LanguageProvider provider = providers.iterator().next();
        return new org.jawata.mcp.change.ChangeContext(context.writes(), context.reconciler(), provider.verdict(context),
            provider.paths(context));
    }

    /**
     * The providers a call is for: the owner of the first place that has one (a relative place is tried against the project
     * roots of every bound workspace and counts where the file exists there); with no owner, the providers whose workspace holds
     * a loaded project, in bind order; every provider only while none holds a project.
     */
    private static List<LanguageProvider> choice(EngineWhiteboard board, ProviderContext context, List<Path> places) {
        BoundLanguages bound = BoundLanguages.over(board, context);
        for (Path place : places) {
            Optional<LanguageProvider> owner = ownerOfPlace(bound, place);
            if (owner.isPresent()) {
                return List.of(owner.get());
            }
        }
        List<LanguageProvider> providers = board.providers();
        List<BoundLanguages.Bound> bounds = bound.bounds();
        List<LanguageProvider> holding = new java.util.ArrayList<>();
        for (int i = 0; i < bounds.size() && i < providers.size(); i++) {
            if (!bounds.get(i).workspace().projects().isEmpty()) {
                holding.add(providers.get(i));
            }
        }
        return holding.isEmpty() ? providers : holding;
    }

    /** The owner of one place: an absolute place asks the bound languages; a relative one is resolved against each project root. */
    private static Optional<LanguageProvider> ownerOfPlace(BoundLanguages bound, Path place) {
        if (place.isAbsolute()) {
            return bound.ownerOf(place);
        }
        for (BoundLanguages.Bound language : bound.bounds()) {
            for (LoadedWorkspace.ProjectInfo project : language.workspace().projects()) {
                Path candidate = project.root().resolve(place);
                if (java.nio.file.Files.exists(candidate)) {
                    Optional<LanguageProvider> owner = bound.ownerOf(candidate);
                    if (owner.isPresent()) {
                        return owner;
                    }
                }
            }
        }
        return Optional.empty();
    }

    /**
     * The navigations a call is for: the navigation of the owner of its file; with no owner, the navigations of the providers
     * whose workspace holds a project with the call's key; with neither, every provider's navigation in bind order.
     */
    private static List<org.jawata.spi.lang.SymbolNavigation> navigationsAt(EngineWhiteboard board, ProviderContext context, String file,
            String projectKey) {
        BoundLanguages bound = BoundLanguages.over(board, context);
        Optional<Path> place = file == null ? Optional.empty() : parsed(file);
        if (place.isPresent()) {
            Optional<LanguageProvider> owner = ownerOfPlace(bound, place.get());
            if (owner.isPresent()) {
                return owner.get().navigation(context).stream().toList();
            }
        }
        List<LanguageProvider> providers = board.providers();
        if (projectKey != null && !projectKey.isBlank()) {
            List<BoundLanguages.Bound> bounds = bound.bounds();
            List<org.jawata.spi.lang.SymbolNavigation> holding = new java.util.ArrayList<>();
            boolean anyHolds = false;
            for (int i = 0; i < bounds.size() && i < providers.size(); i++) {
                boolean holds = bounds.get(i).workspace().projects().stream()
                    .anyMatch(project -> projectKey.equals(project.key()));
                if (holds) {
                    anyHolds = true;
                    providers.get(i).navigation(context).ifPresent(holding::add);
                }
            }
            if (anyHolds) {
                return holding;
            }
        }
        return providers.stream()
            .map((LanguageProvider provider) -> provider.navigation(context))
            .flatMap(Optional::stream)
            .toList();
    }

    /** The path of a file string, or nothing when the string is not a valid path of the platform. */
    private static Optional<Path> parsed(String file) {
        try {
            return Optional.of(Path.of(file));
        } catch (java.nio.file.InvalidPathException e) {
            return Optional.empty();
        }
    }

    /** One chosen provider's answer to a port, with the workspace it holds (null when it holds none). */
    private record Answer<P>(LoadedWorkspace workspace, P port) {
    }

    /** The answers of the chosen providers to one port, each with its own workspace; a provider that answers null is left out. */
    private static <P> List<Answer<P>> answers(EngineWhiteboard board, ProviderContext context, List<Path> places,
            java.util.function.Function<LanguageProvider, P> port) {
        List<BoundLanguages.Bound> bounds = BoundLanguages.over(board, context).bounds();
        List<LanguageProvider> providers = board.providers();
        List<Answer<P>> answers = new java.util.ArrayList<>();
        for (LanguageProvider provider : choice(board, context, places)) {
            P answer = port.apply(provider);
            if (answer != null) {
                int index = providers.indexOf(provider);
                answers.add(new Answer<>(index >= 0 && index < bounds.size() ? bounds.get(index).workspace() : null, answer));
            }
        }
        return answers;
    }

    /** The test port: the one runtime of the one answering provider, or one routed runtime over two or more. */
    private static TestRuntime tests(EngineWhiteboard board, ProviderContext context, List<Path> places) {
        List<Answer<TestRuntime>> answers = answers(board, context, places, provider -> provider.tests(context).orElse(null));
        if (answers.size() < 2) {
            return only(answers.stream().map(Answer::port).toList(), null);
        }
        return new RoutedTests(answers.stream().map(a -> new RoutedTests.Part(a.workspace(), a.port())).toList());
    }

    /** The verdict port: the one verdict of the one answering provider, or one routed verdict over two or more. */
    private static org.jawata.spi.lang.BuildVerdict verdict(EngineWhiteboard board, ProviderContext context, List<Path> places) {
        List<Answer<org.jawata.spi.lang.BuildVerdict>> answers = answers(board, context, places, provider -> provider.verdict(context));
        if (answers.size() < 2) {
            return only(answers.stream().map(Answer::port).toList(), null);
        }
        return new RoutedVerdict(answers.stream().map(a -> new RoutedVerdict.Part(a.workspace(), a.port())).toList());
    }

    /** The per-file check port: the one check of the one answering provider, or one routed check over two or more. */
    private static org.jawata.spi.lang.SourceDiagnostics diagnostics(EngineWhiteboard board, ProviderContext context, List<Path> places) {
        List<Answer<org.jawata.spi.lang.SourceDiagnostics>> answers =
            answers(board, context, places, provider -> provider.diagnostics(context).orElse(null));
        if (answers.size() < 2) {
            return only(answers.stream().map(Answer::port).toList(), null);
        }
        return new RoutedDiagnostics(answers.stream().map(a -> new RoutedDiagnostics.Part(a.workspace(), a.port())).toList());
    }

    /** The port when exactly one provider answered it, otherwise the given answer for none or several. */
    private static <T> T only(List<T> ports, T otherwise) {
        return ports.size() == 1 ? ports.iterator().next() : otherwise;
    }
}
