package org.jawata.cpp;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Set;

import org.jawata.spi.lang.EditingRule;
import org.jawata.spi.lang.LanguageProvider;
import org.jawata.spi.lang.SymbolNavigation;
import org.junit.jupiter.api.Test;

/** The empty C++ language of sprint 35a M6: it names itself, its suffixes and its rule, and answers nothing else yet. */
class CppProviderTest {

    @Test
    void theLanguageIsCpp() {
        assertEquals("cpp", new CppProvider().language());
    }

    @Test
    void itsSourceExtensionsAreTheSevenSuffixes() {
        assertEquals(Set.of(".cpp", ".cc", ".cxx", ".hpp", ".hh", ".hxx", ".h", "CMakeLists.txt", "compile_commands.json"), new CppProvider().sourceExtensions());
    }

    @Test
    void itsEditingRuleIsFree() {
        assertEquals(EditingRule.FREE, new CppProvider().editing());
    }

    @Test
    void itsVerdictAnswersNoProblemsForTwoFileNames() {
        assertTrue(new CppProvider().verdict(null).problemsIn(List.of("a.cpp", "b.h")).isEmpty());
    }

    @Test
    void itsAnchorsAnswerNoAnchorForAFreeText() {
        assertTrue(new CppProvider().anchors(null).anchorFor("some free text").isEmpty());
    }

    @Test
    void itsTestsAreTheCtestRuntime() {
        assertTrue(new CppProvider().tests(null).isPresent());
        assertTrue(new CppProvider().tests(null).get() instanceof CppTestRuntime);
    }

    @Test
    void itsNavigationAnswersCppWithReferencesAndImplementations() {
        java.util.Optional<SymbolNavigation> navigation = new CppProvider().navigation(null);
        assertTrue(navigation.isPresent(), "the provider answers a navigation");
        assertEquals("cpp", navigation.get().language());
        assertEquals(Set.of(SymbolNavigation.ReferenceKind.REFERENCES, SymbolNavigation.ReferenceKind.IMPLEMENTATIONS),
            navigation.get().referenceKinds());
    }

    @Test
    void itImplementsNoToolSourceAndOnlyTheLanguageProvider() {
        assertArrayEquals(new Class<?>[] {LanguageProvider.class}, CppProvider.class.getInterfaces());
    }
}
