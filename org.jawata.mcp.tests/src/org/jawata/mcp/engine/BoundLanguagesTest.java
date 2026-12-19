package org.jawata.mcp.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.jawata.spi.lang.BuildVerdict;
import org.jawata.spi.lang.ChangePaths;
import org.jawata.spi.lang.LanguageProvider;
import org.jawata.spi.lang.LoadedWorkspace;
import org.jawata.spi.lang.LoadedWorkspace.ProblemInfo;
import org.jawata.spi.lang.LoadedWorkspace.ProjectInfo;
import org.jawata.spi.lang.ProviderContext;
import org.jawata.spi.lang.SymbolAnchors;
import org.jawata.spi.lang.TestRuntime;
import org.junit.jupiter.api.Test;

/**
 * The verdict table of {@link BoundLanguages}: environment-independent, with stand-in workspaces and providers written here.
 */
class BoundLanguagesTest {

    /** A workspace that holds the given projects and nothing else. */
    static final class StandWorkspace implements LoadedWorkspace {
        private final List<ProjectInfo> projects;

        StandWorkspace(List<ProjectInfo> projects) {
            this.projects = projects;
        }

        @Override
        public List<ProjectInfo> projects() {
            return projects;
        }

        @Override
        public Optional<ProjectInfo> project(String key) {
            return projects.stream().filter(p -> p.key().equals(key)).findFirst();
        }

        @Override
        public Optional<String> defaultProjectKey() {
            return projects.isEmpty() ? Optional.empty() : Optional.of(projects.get(0).key());
        }

        @Override
        public Optional<Long> wasRecentlyDropped(String key) {
            return Optional.empty();
        }

        @Override
        public ProjectInfo addProjectAt(Path root) {
            throw new UnsupportedOperationException("a stand-in workspace adds no project");
        }

        @Override
        public boolean removeProject(String key) {
            return false;
        }

        @Override
        public void reresolveWorkspace() {
        }

        @Override
        public String display(Path path) {
            return path.toString();
        }

        @Override
        public Path resolvePath(String path) {
            return Path.of(path);
        }

        @Override
        public List<ProblemInfo> problems() {
            return List.of();
        }

        @Override
        public LoadedWorkspace scoped(String key) {
            return null;
        }

        @Override
        public int unitCount(String key) {
            return 0;
        }
    }

    /** A language that owns the given workspace and declares the given source extensions. */
    static final class StandProvider implements LanguageProvider {
        private final String language;
        private final LoadedWorkspace workspace;
        private final Set<String> extensions;

        StandProvider(String language, LoadedWorkspace workspace, Set<String> extensions) {
            this.language = language;
            this.workspace = workspace;
            this.extensions = extensions;
        }

        @Override
        public String language() {
            return language;
        }

        @Override
        public BuildVerdict verdict(ProviderContext context) {
            return null;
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
            return Optional.empty();
        }

        @Override
        public Optional<LoadedWorkspace> workspace(ProviderContext context) {
            return Optional.ofNullable(workspace);
        }

        @Override
        public Set<String> sourceExtensions() {
            return extensions;
        }
    }

    static ProjectInfo project(String key, Path root) {
        return new ProjectInfo(key, root, "maven", 1, 1, 1, 0, Instant.EPOCH, key);
    }

    static LoadedWorkspace workspace(ProjectInfo... projects) {
        return new StandWorkspace(List.of(projects));
    }

    static BoundLanguages.Bound bound(String language, LoadedWorkspace workspace, String... buildFiles) {
        return new BoundLanguages.Bound(language, workspace, Set.of(buildFiles));
    }

    static Path tempFolder() throws IOException {
        return Files.createTempDirectory("boundlanguages-test");
    }

    static Path file(Path folder, String name) throws IOException {
        Path file = folder.resolve(name);
        Files.createDirectories(file.getParent());
        Files.writeString(file, "class Scratch {}");
        return file;
    }

    /** The bounds as the engine would hold them: one provider per bound, its build files as its extensions. */
    static BoundLanguages boundLanguages(List<BoundLanguages.Bound> bounds) {
        EngineWhiteboard board = new EngineWhiteboard();
        for (BoundLanguages.Bound bound : bounds) {
            board.bindProvider(new StandProvider(bound.language(), bound.workspace(), bound.buildFiles()));
        }
        return BoundLanguages.over(board, null);
    }

    /** The data of the NOT_APPLICABLE answer, read from its public refusal. */
    @SuppressWarnings("unchecked")
    static java.util.Map<String, Object> refusalData(Applicability answer) {
        return (java.util.Map<String, Object>) answer.refusal("any_tool", java.util.Map.of("java", Set.of())).get().getData();
    }

    @Test
    void toolWithNoLanguageAppliesWhateverElseHolds() {
        Applicability answer = boundLanguages(List.of())
                .verdictFor(Set.of(), true, List.of(), ProjectLoadingState.LOADED);
        assertEquals(Applicability.Kind.APPLIES, answer.kind());
    }

    @Test
    void toolThatDoesNotRequireAProjectAppliesWhateverElseHolds() {
        Applicability answer = boundLanguages(List.of())
                .verdictFor(Set.of("java"), false, List.of(), ProjectLoadingState.LOADED);
        assertEquals(Applicability.Kind.APPLIES, answer.kind());
    }

    @Test
    void loadingAndFailedAreAnsweredBeforeAnyProjectQuestion() {
        BoundLanguages none = boundLanguages(List.of(bound("java", workspace())));
        assertEquals(Applicability.Kind.LOADING,
                none.verdictFor(Set.of("java"), true, List.of(), ProjectLoadingState.LOADING).kind());
        assertEquals(Applicability.Kind.FAILED,
                none.verdictFor(Set.of("java"), true, List.of(), ProjectLoadingState.FAILED).kind());
    }

    @Test
    void noProjectOfTheToolsLanguageGivesNotApplicableWithNoLanguageHere() {
        Applicability answer = boundLanguages(List.of(bound("java", workspace())))
                .verdictFor(Set.of("java"), true, List.of(), ProjectLoadingState.LOADED);
        assertEquals(Applicability.Kind.NOT_APPLICABLE, answer.kind());
        assertEquals("NO_PROJECT_OF_LANGUAGE", refusalData(answer).get("reason"));
        assertTrue(((List<?>) refusalData(answer).get("languagesHere")).isEmpty());
    }

    @Test
    void aLanguageNotBoundGivesTheSameNoProjectAnswer() {
        Applicability answer = boundLanguages(List.of())
                .verdictFor(Set.of("java"), true, List.of(), ProjectLoadingState.LOADED);
        assertEquals(Applicability.Kind.NOT_APPLICABLE, answer.kind());
        assertEquals("NO_PROJECT_OF_LANGUAGE", refusalData(answer).get("reason"));
        assertTrue(((List<?>) refusalData(answer).get("languagesHere")).isEmpty());
    }

    @Test
    void oneProjectAndNoPlaceAppliesAndNamesJava() {
        Applicability answer = boundLanguages(List.of(bound("java", workspace(project("app", Path.of("/x/app"))))))
                .verdictFor(Set.of("java"), true, List.of(), ProjectLoadingState.LOADED);
        assertEquals(Applicability.Kind.APPLIES, answer.kind());
        assertEquals(List.of("java"), List.copyOf(answer.searched().keySet()));
    }

    @Test
    void oneProjectAndAnExistingFileUnderItsRootApplies() throws IOException {
        Path root = tempFolder();
        Path scratch = file(root, "src/Scratch.java");
        Applicability answer = boundLanguages(List.of(bound("java", workspace(project("app", root)))))
                .verdictFor(Set.of("java"), true, List.of(scratch), ProjectLoadingState.LOADED);
        assertEquals(Applicability.Kind.APPLIES, answer.kind());
    }

    @Test
    void oneProjectAndAnExistingFileOutsideItsRootIsOutsideEveryProject() throws IOException {
        Path root = tempFolder();
        Path elsewhere = tempFolder();
        Path scratch = file(elsewhere, "Scratch.java");
        Applicability answer = boundLanguages(List.of(bound("java", workspace(project("app", root)))))
                .verdictFor(Set.of("java"), true, List.of(scratch), ProjectLoadingState.LOADED);
        assertEquals(Applicability.Kind.NOT_APPLICABLE, answer.kind());
        assertEquals("OUTSIDE_EVERY_PROJECT_OF_LANGUAGE", refusalData(answer).get("reason"));
        assertEquals(scratch.toString(), refusalData(answer).get("place"));
    }

    @Test
    void aRelativePathAndAPathThatDoesNotExistAreIgnored() throws IOException {
        Path root = tempFolder();
        List<Path> places = List.of(Path.of("relative/Scratch.java"), Path.of("/no/such/folder/Scratch.java"));
        Applicability withProject = boundLanguages(List.of(bound("java", workspace(project("app", root)))))
                .verdictFor(Set.of("java"), true, places, ProjectLoadingState.LOADED);
        assertEquals(Applicability.Kind.APPLIES, withProject.kind());

        Applicability withoutProject = boundLanguages(List.of(bound("java", workspace())))
                .verdictFor(Set.of("java"), true, places, ProjectLoadingState.LOADED);
        assertEquals(Applicability.Kind.NOT_APPLICABLE, withoutProject.kind());
        assertEquals("NO_PROJECT_OF_LANGUAGE", refusalData(withoutProject).get("reason"));
    }

    @Test
    void twoToolLanguagesOfWhichOneHasAProjectAppliesWithThatOneHere() {
        Applicability answer = boundLanguages(List.of(bound("java", workspace(project("app", Path.of("/x/app"))))))
                .verdictFor(Set.of("cpp", "java"), true, List.of(), ProjectLoadingState.LOADED);
        assertEquals(Applicability.Kind.APPLIES, answer.kind());
        assertEquals(List.of("java"), List.copyOf(answer.searched().keySet()));
    }

    @Test
    void overReadsTheProvidersAtTheMomentOfTheCallAndTakesBuildFilesFromTheDeclaration() {
        EngineWhiteboard board = new EngineWhiteboard();
        BoundLanguages first = BoundLanguages.over(board, null);
        assertTrue(first.bounds().isEmpty());

        board.bindProvider(new StandProvider("java", workspace(project("app", Path.of("/x/app"))),
                Set.of(".java", ".classpath", "pom.xml", "build.gradle", "MANIFEST.MF")));
        BoundLanguages second = BoundLanguages.over(board, null);
        assertEquals(1, second.bounds().size());
        assertEquals("java", second.bounds().get(0).language());
        assertEquals(Set.of("pom.xml", "build.gradle", "MANIFEST.MF"), second.bounds().get(0).buildFiles());
    }

    @Test
    void loadingWithAProjectOfTheToolsLanguageStillApplies() {
        Applicability answer = boundLanguages(List.of(bound("java", workspace(project("app", Path.of("/x/app"))))))
                .verdictFor(Set.of("java"), true, List.of(), ProjectLoadingState.LOADING);
        assertEquals(Applicability.Kind.APPLIES, answer.kind());
        assertEquals(List.of("java"), List.copyOf(answer.searched().keySet()));
    }

    @Test
    void failedWithAProjectOfTheToolsLanguageStillApplies() {
        Applicability answer = boundLanguages(List.of(bound("java", workspace(project("app", Path.of("/x/app"))))))
                .verdictFor(Set.of("java"), true, List.of(), ProjectLoadingState.FAILED);
        assertEquals(Applicability.Kind.APPLIES, answer.kind());
        assertEquals(List.of("java"), List.copyOf(answer.searched().keySet()));
    }

    @Test
    void loadingWithAnExistingPlaceOutsideTheOnlyProjectIsLoading() throws IOException {
        Path root = tempFolder();
        Path elsewhere = tempFolder();
        Path scratch = file(elsewhere, "Scratch.java");
        Applicability answer = boundLanguages(List.of(bound("java", workspace(project("app", root)))))
                .verdictFor(Set.of("java"), true, List.of(scratch), ProjectLoadingState.LOADING);
        assertEquals(Applicability.Kind.LOADING, answer.kind());
    }

    @Test
    void aToolThatDoesNotRequireAProjectAppliesWhileLoading() {
        Applicability answer = boundLanguages(List.of())
                .verdictFor(Set.of("java"), false, List.of(), ProjectLoadingState.LOADING);
        assertEquals(Applicability.Kind.APPLIES, answer.kind());
    }

    @Test
    void anExistingFolderAboveTheOnlyProjectRootApplies() throws IOException {
        Path root = tempFolder();
        Applicability answer = boundLanguages(List.of(bound("java", workspace(project("app", root)))))
                .verdictFor(Set.of("java"), true, List.of(root.getParent()), ProjectLoadingState.LOADED);
        assertEquals(Applicability.Kind.APPLIES, answer.kind());
    }

    @Test
    void anExistingFolderEqualToTheOnlyProjectRootApplies() throws IOException {
        Path root = tempFolder();
        Applicability answer = boundLanguages(List.of(bound("java", workspace(project("app", root)))))
                .verdictFor(Set.of("java"), true, List.of(root), ProjectLoadingState.LOADED);
        assertEquals(Applicability.Kind.APPLIES, answer.kind());
    }

    @Test
    void anExistingFileUnderNoRootAndNotAboveOneIsOutsideEveryProjectAtThatFile() throws IOException {
        Path root = tempFolder();
        Path elsewhere = tempFolder();
        Path scratch = file(elsewhere, "Scratch.java");
        Applicability answer = boundLanguages(List.of(bound("java", workspace(project("app", root)))))
                .verdictFor(Set.of("java"), true, List.of(scratch), ProjectLoadingState.LOADED);
        assertEquals(Applicability.Kind.NOT_APPLICABLE, answer.kind());
        assertEquals("OUTSIDE_EVERY_PROJECT_OF_LANGUAGE", refusalData(answer).get("reason"));
        assertEquals(scratch.toString(), refusalData(answer).get("place"));
    }
}
