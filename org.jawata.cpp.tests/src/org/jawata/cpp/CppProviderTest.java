package org.jawata.cpp;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Set;

import org.jawata.spi.lang.EditingRule;
import org.jawata.spi.lang.LanguageProvider;
import org.junit.jupiter.api.Test;

/** The empty C++ language of sprint 35a M6: it names itself, its suffixes and its rule, and answers nothing else yet. */
class CppProviderTest {

    @Test
    void theLanguageIsCpp() {
        assertEquals("cpp", new CppProvider().language());
    }

    @Test
    void itsSourceExtensionsAreTheSevenSuffixes() {
        assertEquals(Set.of(".cpp", ".cc", ".cxx", ".hpp", ".hh", ".hxx", ".h"), new CppProvider().sourceExtensions());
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
    void itsTestsAreEmpty() {
        assertTrue(new CppProvider().tests(null).isEmpty());
    }

    @Test
    void itImplementsNoToolSourceAndOnlyTheLanguageProvider() {
        assertArrayEquals(new Class<?>[] {LanguageProvider.class}, CppProvider.class.getInterfaces());
    }
}
