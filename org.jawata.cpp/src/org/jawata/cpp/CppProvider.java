package org.jawata.cpp;

import java.util.Optional;
import java.util.Set;

import org.jawata.spi.lang.BuildVerdict;
import org.jawata.spi.lang.ChangePaths;
import org.jawata.spi.lang.EditingRule;
import org.jawata.spi.lang.LanguageProvider;
import org.jawata.spi.lang.ProviderContext;
import org.jawata.spi.lang.SymbolAnchors;
import org.jawata.spi.lang.TestRuntime;

/**
 * The C++ language of sprint 35a: it names its language, source suffixes, build files and editing rule, answers a workspace of C++
 * projects each owned by one clangd, and names no tools.
 */
public final class CppProvider implements LanguageProvider {

    /** The language's name in the engine's list of languages. */
    public static final String LANGUAGE = "cpp";

    private final CppWorkspace workspace;
    private final CppBuildVerdict verdict;
    private final java.util.function.Supplier<String> pathValue;

    public CppProvider() {
        this(() -> System.getenv("PATH"));
    }

    CppProvider(java.util.function.Supplier<String> pathValue) {
        this.pathValue = pathValue;
        this.workspace = new CppWorkspace(pathValue);
        this.verdict = new CppBuildVerdict(workspace);
    }

    /** Ends every clangd this provider started, when the engine or the bundle stops. */
    public void deactivate() {
        workspace.close();
        // The engine stopping or the bundle stopping ends every clangd this provider started.
    }

    /** The C++ workspace this provider holds, for the bundle's own language face. */
    CppWorkspace workspace() {
        return workspace;
    }

    @Override
    public Optional<org.jawata.spi.lang.LoadedWorkspace> workspace(ProviderContext context) {
        // The first C++ project is added to an engine that has none, so the workspace answers before any project is loaded.
        return Optional.of(workspace);
    }

    /** C++'s own build: it runs nothing; the compile check is read afterwards by the verdict. */
    @Override
    public Optional<org.jawata.spi.lang.LanguageBuild> build(ProviderContext context) {
        return Optional.of(new CppLanguageBuild(workspace));
    }

    @Override
    public String language() {
        return LANGUAGE;
    }

    @Override
    public Set<String> sourceExtensions() {
        // The two dot-less names are the build files that make a folder a C++ project.
        return Set.of(".cpp", ".cc", ".cxx", ".hpp", ".hh", ".hxx", ".h", "CMakeLists.txt", "compile_commands.json");
    }

    @Override
    public EditingRule editing() {
        return EditingRule.FREE;
    }

    @Override
    public BuildVerdict verdict(ProviderContext context) {
        return verdict;
    }

    @Override
    public ChangePaths paths(ProviderContext context) {
        return new CppChangePaths();
    }

    @Override
    public SymbolAnchors anchors(ProviderContext context) {
        return new CppSymbolAnchors();
    }

    @Override
    public Optional<TestRuntime> tests(ProviderContext context) {
        return Optional.of(new CppTestRuntime(workspace, pathValue));
    }

    /** C++'s per-file check, answered from the compile check of the provider's own verdict. */
    @Override
    public Optional<org.jawata.spi.lang.SourceDiagnostics> diagnostics(ProviderContext context) {
        return Optional.of(new CppSourceDiagnostics(verdict));
    }

    /** C++'s navigation, answered over the provider's own workspace: search, definition and the references of clangd. */
    @Override
    public Optional<org.jawata.spi.lang.SymbolNavigation> navigation(ProviderContext context) {
        return Optional.of(new ClangdNavigation(workspace));
    }

    /** C++'s rename, answered by clangd over the provider's own workspace; nothing is written until the change is performed. */
    @Override
    public Optional<org.jawata.spi.lang.Renaming> renaming(ProviderContext context) {
        return Optional.of(new ClangdRenaming(workspace));
    }
}
