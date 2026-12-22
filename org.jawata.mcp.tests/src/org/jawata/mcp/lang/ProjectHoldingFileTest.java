package org.jawata.mcp.lang;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.jawata.spi.lang.LoadedWorkspace;
import org.junit.jupiter.api.Test;

/**
 * P3 Step 7: the file-to-project rule is the workspace's. {@code LoadedWorkspace#projectHoldingFile} answers the deepest loaded
 * project whose folder holds an absolute path, and none for a relative path, a path inside no folder, or no project loaded. Pure
 * over {@code ProjectInfo} lists: no fixture, no engine.
 */
class ProjectHoldingFileTest {

    private static final Path ROOT = Path.of("").toAbsolutePath().getRoot();

    private static LoadedWorkspace.ProjectInfo project(String key, Path root) {
        return new LoadedWorkspace.ProjectInfo(key, root, "maven", 0, 0, 0, 0, Instant.EPOCH, key);
    }

    private static LoadedWorkspace workspaceOf(List<LoadedWorkspace.ProjectInfo> projects) {
        return new LoadedWorkspace() {
            @Override
            public List<ProjectInfo> projects() {
                return projects;
            }

            @Override
            public Optional<ProjectInfo> project(String key) {
                return Optional.empty();
            }

            @Override
            public Optional<String> defaultProjectKey() {
                return Optional.empty();
            }

            @Override
            public Optional<Long> wasRecentlyDropped(String key) {
                return Optional.empty();
            }

            @Override
            public ProjectInfo addProjectAt(Path root) {
                throw new IllegalStateException("stand-in workspace");
            }

            @Override
            public boolean removeProject(String key) {
                return false;
            }

            @Override
            public void reresolveWorkspace() {
                // nothing to resolve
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
        };
    }

    @Test
    void theDeepestRootThatHoldsTheFileAnswers() {
        LoadedWorkspace workspace = workspaceOf(List.of(project("a", ROOT.resolve("w/a")), project("nested", ROOT.resolve("w/a/nested"))));

        assertEquals("nested", workspace.projectHoldingFile(ROOT.resolve("w/a/nested/src/X.java")).orElseThrow().key());
        assertEquals("a", workspace.projectHoldingFile(ROOT.resolve("w/a/src/X.java")).orElseThrow().key());
    }

    @Test
    void aPathInsideNoRootAnswersNone() {
        LoadedWorkspace workspace = workspaceOf(List.of(project("a", ROOT.resolve("w/a")), project("nested", ROOT.resolve("w/a/nested"))));

        assertEquals(Optional.empty(), workspace.projectHoldingFile(ROOT.resolve("elsewhere/X.java")));
    }

    @Test
    void aRelativePathAnswersNoneEvenWhereTheWorkingFolderHoldsIt() {
        Path workingFolder = Path.of("").toAbsolutePath().normalize();
        LoadedWorkspace workspace = workspaceOf(List.of(new LoadedWorkspace.ProjectInfo("cwd", workingFolder, "maven", 0, 0, 0, 0,
            Instant.EPOCH, "cwd")));

        assertEquals(Optional.empty(), workspace.projectHoldingFile(Path.of("src/X.java")));
    }

    @Test
    void aPathWithDotDotSegmentsIsNormalisedBeforeItIsJudged() {
        LoadedWorkspace workspace = workspaceOf(List.of(project("a", ROOT.resolve("w/a")), project("b", ROOT.resolve("w/b"))));

        assertEquals("b", workspace.projectHoldingFile(ROOT.resolve("w/a/../b/X.java")).orElseThrow().key());
        assertTrue(workspaceOf(List.of(project("a", ROOT.resolve("w/a")))).projectHoldingFile(ROOT.resolve("w/a/../b/X.java")).isEmpty());
    }

    @Test
    void noProjectLoadedAnswersNone() {
        assertEquals(Optional.empty(), workspaceOf(List.of()).projectHoldingFile(ROOT.resolve("w/a/src/X.java")));
    }
}
