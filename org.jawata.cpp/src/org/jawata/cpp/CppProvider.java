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
 * The empty C++ language of sprint 35a M6: it names itself, its source suffixes and its editing rule, and answers nothing else yet. It is
 * a language provider only; it names no tools.
 */
public final class CppProvider implements LanguageProvider {

    /** The language's name in the engine's list of languages. */
    public static final String LANGUAGE = "cpp";

    @Override
    public String language() {
        return LANGUAGE;
    }

    @Override
    public Set<String> sourceExtensions() {
        return Set.of(".cpp", ".cc", ".cxx", ".hpp", ".hh", ".hxx", ".h");
    }

    @Override
    public EditingRule editing() {
        return EditingRule.FREE;
    }

    @Override
    public BuildVerdict verdict(ProviderContext context) {
        return new CppBuildVerdict();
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
        return Optional.empty();
    }
}
