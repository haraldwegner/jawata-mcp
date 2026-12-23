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
 * forked-run port. Each is read at the moment of the ask from the one bound provider that has it; while several providers have one,
 * and no place says which, it answers null. A tool holding these never names a provider, and starts working when a language arrives.
 *
 * @param anchors the anchors of the one bound provider that has them, or null while none or several have them
 * @param tests   the test runtime of the one bound provider that can run tests, or null while none or several can
 * @param languages the names of the languages bound now, in the order they bound; empty while none is
 * @param testLanguages the names of the bound languages whose providers answer tests, in the order they bound; empty while none does
 */
public record ProviderPorts(Supplier<SymbolAnchors> anchors, Supplier<TestRuntime> tests, Supplier<java.util.List<String>> languages, java.util.function.Supplier<org.jawata.spi.lang.LoadedWorkspace> workspace, java.util.function.Supplier<org.jawata.spi.lang.BuildVerdict> verdict, java.util.function.Supplier<org.jawata.spi.lang.SourceDiagnostics> diagnostics, java.util.function.Supplier<org.jawata.spi.lang.SourceUnits> sourceUnits, java.util.function.Function<java.util.List<String>, org.jawata.mcp.change.ChangeContext> changes, java.util.function.Supplier<java.util.List<org.jawata.spi.lang.SymbolNavigation>> navigations, Supplier<java.util.List<String>> testLanguages, Supplier<String> editingRules,
                          Supplier<java.util.List<String>> diagnosticLanguages, Supplier<java.util.List<String>> buildLanguages) {

    /** The ports without the editing rules of the bound languages: the rules of no provider, as the render over an empty list. */
    public ProviderPorts(Supplier<SymbolAnchors> anchors, Supplier<TestRuntime> tests, Supplier<java.util.List<String>> languages,
                         java.util.function.Supplier<org.jawata.spi.lang.LoadedWorkspace> workspace,
                         java.util.function.Supplier<org.jawata.spi.lang.BuildVerdict> verdict,
                         java.util.function.Supplier<org.jawata.spi.lang.SourceDiagnostics> diagnostics,
                         java.util.function.Supplier<org.jawata.spi.lang.SourceUnits> sourceUnits,
                         java.util.function.Function<java.util.List<String>, org.jawata.mcp.change.ChangeContext> changes,
                         java.util.function.Supplier<java.util.List<org.jawata.spi.lang.SymbolNavigation>> navigations,
                         Supplier<java.util.List<String>> testLanguages) {
        this(anchors, tests, languages, workspace, verdict, diagnostics, sourceUnits, changes, navigations, testLanguages,
            () -> new org.jawata.mcp.execution.RoleTools(List.of()).render());
    }

    /**
     * The ports with the diagnostic and build language lists of the eleven-argument form: until a language names its own, the two lists
     * are the Java language alone.
     */
    public ProviderPorts(Supplier<SymbolAnchors> anchors, Supplier<TestRuntime> tests, Supplier<java.util.List<String>> languages,
                         java.util.function.Supplier<org.jawata.spi.lang.LoadedWorkspace> workspace,
                         java.util.function.Supplier<org.jawata.spi.lang.BuildVerdict> verdict,
                         java.util.function.Supplier<org.jawata.spi.lang.SourceDiagnostics> diagnostics,
                         java.util.function.Supplier<org.jawata.spi.lang.SourceUnits> sourceUnits,
                         java.util.function.Function<java.util.List<String>, org.jawata.mcp.change.ChangeContext> changes,
                         java.util.function.Supplier<java.util.List<org.jawata.spi.lang.SymbolNavigation>> navigations,
                         Supplier<java.util.List<String>> testLanguages, Supplier<String> editingRules) {
        this(anchors, tests, languages, workspace, verdict, diagnostics, sourceUnits, changes, navigations, testLanguages, editingRules,
            () -> java.util.List.of("java"), () -> java.util.List.of("java"));
    }

    /** The ports over the languages bound on {@code board} now and later, each provider asked under {@code context}. */
    public static ProviderPorts over(EngineWhiteboard board, ProviderContext context) {
        return new ProviderPorts(
            () -> only(choice(board, context, List.of()).stream()
                .map(provider -> provider.anchors(context))
                .filter(Objects::nonNull)
                .toList(), null),
            () -> only(choice(board, context, List.of()).stream()
                .map((LanguageProvider provider) -> provider.tests(context))
                .flatMap(Optional::stream)
                .toList(), null),
            () -> board.providers().stream().map(LanguageProvider::language).toList(),
            () -> only(choice(board, context, List.of()).stream()
                .map((LanguageProvider provider) -> provider.workspace(context))
                .flatMap(Optional::stream)
                .toList(), LoadedWorkspace.NONE),
            () -> only(choice(board, context, List.of()).stream()
                .map((LanguageProvider provider) -> provider.verdict(context))
                .filter(Objects::nonNull)
                .toList(), null),
            () -> only(choice(board, context, List.of()).stream()
                .map((LanguageProvider provider) -> provider.diagnostics(context))
                .flatMap(Optional::stream)
                .toList(), null),
            () -> only(choice(board, context, List.of()).stream()
                .map((LanguageProvider provider) -> provider.sourceUnits(context))
                .flatMap(Optional::stream)
                .toList(), null),
            // What a change is applied under: the host's writes and reconciler, and the verdict and paths of the one bound language
            // that owns its files; none or several owners answer null.
            files -> changeFor(board, context, files),
            () -> board.providers().stream()
                .map((LanguageProvider provider) -> provider.navigation(context))
                .flatMap(Optional::stream)
                .toList(),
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
                .toList());
    }

    /** The change context of the one provider that owns the files, or null while none or several own them. */
    private static org.jawata.mcp.change.ChangeContext changeFor(EngineWhiteboard board, ProviderContext context, List<String> files) {
        List<Path> places = files.stream().map(ProviderPorts::parsed).flatMap(Optional::stream).filter(Path::isAbsolute).toList();
        List<LanguageProvider> providers = choice(board, context, places);
        if (providers.size() != 1) {
            return null;
        }
        LanguageProvider provider = providers.iterator().next();
        return new org.jawata.mcp.change.ChangeContext(context.writes(), context.reconciler(), provider.verdict(context),
            provider.paths(context));
    }

    /** The providers a call is for: the owner of the first place that has one, otherwise every bound provider. */
    private static List<LanguageProvider> choice(EngineWhiteboard board, ProviderContext context, List<Path> places) {
        if (places.isEmpty()) {
            return board.providers();
        }
        BoundLanguages bound = BoundLanguages.over(board, context);
        for (Path place : places) {
            Optional<LanguageProvider> owner = bound.ownerOf(place);
            if (owner.isPresent()) {
                return List.of(owner.get());
            }
        }
        return board.providers();
    }

    /** The path of a file string, or nothing when the string is not a valid path of the platform. */
    private static Optional<Path> parsed(String file) {
        try {
            return Optional.of(Path.of(file));
        } catch (java.nio.file.InvalidPathException e) {
            return Optional.empty();
        }
    }

    /** The port when exactly one provider answered it, otherwise the given answer for none or several. */
    private static <T> T only(List<T> ports, T otherwise) {
        return ports.size() == 1 ? ports.iterator().next() : otherwise;
    }
}
