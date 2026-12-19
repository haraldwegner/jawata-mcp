package org.jawata.mcp.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.jawata.mcp.models.ToolResponse;
import org.jawata.spi.lang.LoadedWorkspace;
import org.jawata.spi.lang.LoadedWorkspace.ProjectInfo;
import org.junit.jupiter.api.Test;

/**
 * The refusal and the searched map of {@link Applicability}: field by field, environment-independent.
 */
class ApplicabilityTest {

    private static final Map<String, Set<String>> JAVA_BUILD_FILES =
            Map.of("java", Set.of("pom.xml", "build.gradle", "MANIFEST.MF"));

    /** The languages bound as a workspace binds them: one provider per bound language, read through the whiteboard. */
    static BoundLanguages boundLanguages(List<BoundLanguages.Bound> bounds) {
        EngineWhiteboard board = new EngineWhiteboard();
        for (BoundLanguages.Bound bound : bounds) {
            board.bindProvider(new BoundLanguagesTest.StandProvider(bound.language(), bound.workspace(), bound.buildFiles()));
        }
        return BoundLanguages.over(board, null);
    }

    private static Applicability noJavaProject() {
        return boundLanguages(List.of(BoundLanguagesTest.bound("java", BoundLanguagesTest.workspace())))
                .verdictFor(Set.of("java"), true, List.of(), ProjectLoadingState.LOADED);
    }

    @Test
    void theOutsideEveryProjectVerdictIsNotApplicableWithItsReasonAndPlace() {
        Applicability verdict = Applicability.outsideEveryProject("java", "/x/Scratch.java", List.of("java"));
        assertEquals(Applicability.Kind.NOT_APPLICABLE, verdict.kind());
        Map<?, ?> refused = (Map<?, ?>) verdict.refusal("any_tool", Map.of("java", Set.of())).get().getData();
        assertEquals("OUTSIDE_EVERY_PROJECT_OF_LANGUAGE", refused.get("reason"));
        assertEquals("/x/Scratch.java", refused.get("place"));
        assertEquals(List.of(), refused.get("languagesHere"));
    }

    @Test
    void theOutsideRefusalNamesItsCodeReasonPlaceAndLanguagesAndNoTool() {
        ToolResponse response = Applicability.outsideEveryProject("java", "/x/Scratch.java", List.of("java"))
                .refusal(null, Map.of()).orElseThrow();
        assertEquals("NOT_APPLICABLE", response.getError().getCode());
        String message = response.getError().getMessage();
        assertTrue(message.contains("/x/Scratch.java"), message);
        assertTrue(message.contains("belongs to no Java project"), message);
        assertTrue(message.contains("Languages with a project here: none (jawata serves: java)"), message);

        Map<?, ?> data = (Map<?, ?>) response.getData();
        assertEquals("OUTSIDE_EVERY_PROJECT_OF_LANGUAGE", data.get("reason"));
        assertEquals("/x/Scratch.java", data.get("place"));
        assertEquals(List.of("java"), data.get("toolLanguages"));
        assertEquals(List.of("java"), data.get("languagesServed"));
        assertFalse(data.containsKey("tool"));
    }

    @Test
    void aRefusalNamingAToolStillCarriesItsTool() {
        ToolResponse response = Applicability.outsideEveryProject("java", "/x/Scratch.java", List.of("java"))
                .refusal("search_symbols", Map.of("java", Set.of("pom.xml"))).orElseThrow();
        assertEquals("search_symbols", ((Map<?, ?>) response.getData()).get("tool"));
    }

    @Test
    void theRefusalIsEmptyForAppliesLoadingAndFailed() {
        Applicability applies = boundLanguages(List.of(BoundLanguagesTest.bound("java",
                        BoundLanguagesTest.workspace(BoundLanguagesTest.project("app", Path.of("/x/app"))))))
                .verdictFor(Set.of("java"), true, List.of(), ProjectLoadingState.LOADED);
        Applicability loading = boundLanguages(List.of())
                .verdictFor(Set.of("java"), true, List.of(), ProjectLoadingState.LOADING);
        Applicability failed = boundLanguages(List.of())
                .verdictFor(Set.of("java"), true, List.of(), ProjectLoadingState.FAILED);
        assertTrue(applies.refusal("search_symbols", JAVA_BUILD_FILES).isEmpty());
        assertTrue(loading.refusal("search_symbols", JAVA_BUILD_FILES).isEmpty());
        assertTrue(failed.refusal("search_symbols", JAVA_BUILD_FILES).isEmpty());
    }

    @Test
    void theNoProjectRefusalHasItsCodeMessageHintAndDataFieldByField() {
        ToolResponse response = noJavaProject().refusal("search_symbols", JAVA_BUILD_FILES).orElseThrow();
        assertEquals("NOT_APPLICABLE", response.getError().getCode());
        assertEquals("This tool answers about Java; this workspace has no Java project. "
                + "Languages with a project here: none (jawata serves: java).", response.getError().getMessage());
        assertEquals("A build.gradle, a MANIFEST.MF or a pom.xml makes a folder a Java project; "
                + "the file tools answer for any file.", response.getError().getHint());

        Map<?, ?> data = (Map<?, ?>) response.getData();
        assertEquals("search_symbols", data.get("tool"));
        assertEquals(List.of("java"), data.get("toolLanguages"));
        assertEquals(List.of("java"), data.get("languagesServed"));
        assertEquals(List.of(), data.get("languagesHere"));
        assertEquals("NO_PROJECT_OF_LANGUAGE", data.get("reason"));
        assertNull(data.get("place"));
        assertTrue(data.containsKey("perLanguage"));
    }

    @Test
    void thePlaceRefusalNamesThePlaceInTheMessageAndInTheData() throws IOException {
        Path root = BoundLanguagesTest.tempFolder();
        Path elsewhere = BoundLanguagesTest.tempFolder();
        Path scratch = BoundLanguagesTest.file(elsewhere, "Scratch.java");
        Applicability answer = boundLanguages(List.of(BoundLanguagesTest.bound("java",
                        BoundLanguagesTest.workspace(BoundLanguagesTest.project("app", root)))))
                .verdictFor(Set.of("java"), true, List.of(scratch), ProjectLoadingState.LOADED);
        ToolResponse response = answer.refusal("read_file", JAVA_BUILD_FILES).orElseThrow();
        assertEquals("'" + scratch + "' belongs to no Java project; a build.gradle, a MANIFEST.MF or a pom.xml makes it one. "
                + "Languages with a project here: none (jawata serves: java).", response.getError().getMessage());
        assertEquals("Read or change it with the file tools.", response.getError().getHint());
        Map<?, ?> data = (Map<?, ?>) response.getData();
        assertEquals("OUTSIDE_EVERY_PROJECT_OF_LANGUAGE", data.get("reason"));
        assertEquals(scratch.toString(), data.get("place"));
    }

    @Test
    void theBuildFileNamesInTheWordingAreTheOnesGiven() {
        Applicability answer = boundLanguages(List.of(BoundLanguagesTest.bound("cpp", LoadedWorkspace.NONE)))
                .verdictFor(Set.of("cpp"), true, List.of(), ProjectLoadingState.LOADED);
        ToolResponse response = answer.refusal("search_symbols", Map.of("cpp", Set.of("CMakeLists.txt"))).orElseThrow();
        assertTrue(response.getError().getHint().contains("CMakeLists.txt makes a folder a Cpp project"),
                response.getError().getHint());
    }

    @Test
    void searchedNamesTheProjectsOfAnAppliedLanguageAndCollapsesAboveTwenty() {
        Applicability three = boundLanguages(List.of(BoundLanguagesTest.bound("java", BoundLanguagesTest.workspace(
                        BoundLanguagesTest.project("a", Path.of("/x/a")),
                        BoundLanguagesTest.project("b", Path.of("/x/b")),
                        BoundLanguagesTest.project("c", Path.of("/x/c"))))))
                .verdictFor(Set.of("java"), true, List.of(), ProjectLoadingState.LOADED);
        assertEquals(Map.of("java", Map.of("projects", List.of("a", "b", "c"))), three.searched());

        ProjectInfo[] many = new ProjectInfo[33];
        for (int i = 0; i < many.length; i++) {
            many[i] = BoundLanguagesTest.project("p" + i, Path.of("/x/p" + i));
        }
        Applicability thirtyThree = boundLanguages(List.of(BoundLanguagesTest.bound("java",
                        BoundLanguagesTest.workspace(many))))
                .verdictFor(Set.of("java"), true, List.of(), ProjectLoadingState.LOADED);
        assertEquals(Map.of("java", Map.of("projectCount", 33, "projects", "all loaded")), thirtyThree.searched());
    }

    @Test
    void searchedIsEmptyForARefusal() {
        assertTrue(noJavaProject().searched().isEmpty());
    }
}
