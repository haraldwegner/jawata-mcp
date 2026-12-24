package org.jawata.mcp.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import org.jawata.mcp.change.RefactoringChangeCache;
import org.junit.jupiter.api.Test;

/**
 * The refactoring door answers for Java and for every language whose staged change the engine's cache holds: the staging
 * languages are asked at each call, so a language that binds later is answered without a new door.
 */
class RefactoringToolLanguagesTest {

    private static RefactoringTool doorWith(List<String> stagingLanguages) {
        return new RefactoringTool(() -> null, new RefactoringChangeCache(), files -> null, () -> null,
            () -> stagingLanguages);
    }

    @Test
    void withNoStagingLanguageTheDoorAnswersJavaOnly() {
        assertEquals(Set.of("java"), doorWith(List.of()).languages());
    }

    @Test
    void withACppStagingLanguageTheDoorAnswersJavaAndCpp() {
        assertEquals(Set.of("java", "cpp"), doorWith(List.of("cpp")).languages());
    }

    @Test
    void theStagingLanguagesAreAskedAtEachCallNotOnceAtConstruction() {
        List<String> staging = new ArrayList<>();
        RefactoringTool door = doorWith(staging);
        assertEquals(Set.of("java"), door.languages(), "no staging language yet");
        staging.add("cpp");
        assertEquals(Set.of("java", "cpp"), door.languages(), "the same door answers cpp once the language is filled");
    }

    @Test
    void aStagingLanguageThatIsJavaAlreadyGivesNoDuplicate() {
        assertEquals(Set.of("java", "cpp"), doorWith(List.of("java", "cpp")).languages());
    }
}
