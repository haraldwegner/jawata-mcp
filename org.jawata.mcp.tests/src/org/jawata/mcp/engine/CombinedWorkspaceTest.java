package org.jawata.mcp.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.jawata.spi.lang.LoadedWorkspace;
import org.jawata.spi.lang.LoadedWorkspace.ProblemInfo;
import org.jawata.spi.lang.LoadedWorkspace.ProjectInfo;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Sprint 35a M8 slice D1: CombinedWorkspace holds the projects of every bound language as one workspace, and routes each call
 * to the language that holds the project it is about. The stand-ins record what they were asked.
 */
class CombinedWorkspaceTest {

    /** A stand-in language workspace: it holds projects it was given, records what it was asked, and answers by its name. */
    private static final class Fake implements LoadedWorkspace {
        final String name;
        final List<ProjectInfo> held = new ArrayList<>();
        final List<Path> added = new ArrayList<>();
        final List<String> removed = new ArrayList<>();
        final Map<String, Integer> units = new HashMap<>();
        final List<ProblemInfo> problems = new ArrayList<>();
        LoadedWorkspace scopedView;
        IllegalArgumentException refusal;
        int reresolved;

        Fake(String name) {
            this.name = name;
        }

        @Override
        public List<ProjectInfo> projects() {
            return List.copyOf(held);
        }

        @Override
        public Optional<ProjectInfo> project(String key) {
            return held.stream().filter(p -> p.key().equals(key)).findFirst();
        }

        @Override
        public Optional<String> defaultProjectKey() {
            return held.isEmpty() ? Optional.empty() : Optional.of(held.get(0).key());
        }

        @Override
        public Optional<Long> wasRecentlyDropped(String key) {
            return Optional.empty();
        }

        @Override
        public ProjectInfo addProjectAt(Path root) {
            if (refusal != null) {
                throw refusal;
            }
            added.add(root);
            String key = root.getFileName().toString();
            ProjectInfo info = new ProjectInfo(key, root, "x", 1, 0, 0, 0, Instant.EPOCH, key);
            held.add(info);
            return info;
        }

        @Override
        public boolean removeProject(String key) {
            boolean was = held.removeIf(p -> p.key().equals(key));
            if (was) {
                removed.add(key);
            }
            return was;
        }

        @Override
        public void reresolveWorkspace() {
            reresolved++;
        }

        @Override
        public String display(Path path) {
            return name + ":" + path;
        }

        @Override
        public Path resolvePath(String path) {
            return Path.of("/" + name + "/" + path);
        }

        @Override
        public List<ProblemInfo> problems() {
            return List.copyOf(problems);
        }

        @Override
        public LoadedWorkspace scoped(String key) {
            return held.stream().anyMatch(p -> p.key().equals(key)) ? scopedView : null;
        }

        @Override
        public int unitCount(String key) {
            return units.getOrDefault(key, 0);
        }
    }

    private static BoundLanguages.Bound java(Fake fake) {
        return new BoundLanguages.Bound("java", fake, Set.of("pom.xml"));
    }

    private static BoundLanguages.Bound cpp(Fake fake) {
        return new BoundLanguages.Bound("cpp", fake, Set.of("CMakeLists.txt", "compile_commands.json"));
    }

    private static ProjectInfo info(String key, Path root) {
        return new ProjectInfo(key, root, "x", 1, 0, 0, 0, Instant.EPOCH, key);
    }

    @Test
    void ofNoPartsIsNone() {
        assertSame(LoadedWorkspace.NONE, CombinedWorkspace.of(List.of()));
    }

    @Test
    void ofOnePartIsThatWorkspaceItself() {
        Fake javaFake = new Fake("java");
        assertSame(javaFake, CombinedWorkspace.of(List.of(java(javaFake))));
    }

    @Test
    void ofTwoPartsIsACombinedOne() {
        LoadedWorkspace combined = CombinedWorkspace.of(List.of(java(new Fake("java")), cpp(new Fake("cpp"))));
        assertInstanceOf(CombinedWorkspace.class, combined);
    }

    @Test
    void projectsAreTheListsOfEveryPartInBindOrder() {
        Fake javaFake = new Fake("java");
        Fake cppFake = new Fake("cpp");
        javaFake.held.add(info("a", Path.of("/a")));
        cppFake.held.add(info("b", Path.of("/b")));
        LoadedWorkspace combined = CombinedWorkspace.of(List.of(java(javaFake), cpp(cppFake)));
        assertEquals(List.of("a", "b"), combined.projects().stream().map(ProjectInfo::key).toList());
        assertTrue(combined.project("b").isPresent());
        assertTrue(combined.project("zzz").isEmpty());
        assertEquals(Optional.of("a"), combined.defaultProjectKey());

        Fake emptyJava = new Fake("java");
        Fake holdingCpp = new Fake("cpp");
        holdingCpp.held.add(info("b", Path.of("/b")));
        LoadedWorkspace second = CombinedWorkspace.of(List.of(java(emptyJava), cpp(holdingCpp)));
        assertEquals(Optional.of("b"), second.defaultProjectKey());
    }

    @Test
    void anAddGoesToTheLanguageWhoseBuildFileTheFolderHolds(@TempDir Path dir) throws Exception {
        Path cmake = Files.createDirectory(dir.resolve("native"));
        Files.writeString(cmake.resolve("CMakeLists.txt"), "project(x)\n");
        Path maven = Files.createDirectory(dir.resolve("maven"));
        Files.writeString(maven.resolve("pom.xml"), "<project/>\n");
        Fake javaFake = new Fake("java");
        Fake cppFake = new Fake("cpp");
        LoadedWorkspace combined = CombinedWorkspace.of(List.of(java(javaFake), cpp(cppFake)));
        combined.addProjectAt(cmake);
        combined.addProjectAt(maven);
        assertEquals(List.of(cmake), cppFake.added);
        assertEquals(List.of(maven), javaFake.added);
    }

    @Test
    void aFolderHoldingBothBuildFilesGoesToTheFirstBoundLanguage(@TempDir Path dir) throws Exception {
        Files.writeString(dir.resolve("CMakeLists.txt"), "project(x)\n");
        Files.writeString(dir.resolve("pom.xml"), "<project/>\n");
        Fake javaFirst = new Fake("java");
        Fake cppSecond = new Fake("cpp");
        CombinedWorkspace.of(List.of(java(javaFirst), cpp(cppSecond))).addProjectAt(dir);
        assertEquals(List.of(dir), javaFirst.added);
        assertTrue(cppSecond.added.isEmpty());

        Fake cppFirst = new Fake("cpp");
        Fake javaSecond = new Fake("java");
        CombinedWorkspace.of(List.of(cpp(cppFirst), java(javaSecond))).addProjectAt(dir);
        assertEquals(List.of(dir), cppFirst.added);
        assertTrue(javaSecond.added.isEmpty());
    }

    @Test
    void aFolderWithNoBuildFileGoesToTheFirstPartThatHoldsAProject(@TempDir Path dir) throws Exception {
        Fake javaFake = new Fake("java");
        Fake cppFake = new Fake("cpp");
        cppFake.held.add(info("held", Path.of("/held")));
        CombinedWorkspace.of(List.of(java(javaFake), cpp(cppFake))).addProjectAt(dir);
        assertEquals(List.of(dir), cppFake.added);
        assertTrue(javaFake.added.isEmpty());

        Fake javaEmpty = new Fake("java");
        Fake cppEmpty = new Fake("cpp");
        CombinedWorkspace.of(List.of(java(javaEmpty), cpp(cppEmpty))).addProjectAt(dir.resolve("none"));
        assertEquals(1, javaEmpty.added.size());
        assertTrue(cppEmpty.added.isEmpty());
    }

    @Test
    void removeGoesToTheHolderOfTheKey() {
        Fake javaFake = new Fake("java");
        Fake cppFake = new Fake("cpp");
        cppFake.held.add(info("b", Path.of("/b")));
        LoadedWorkspace combined = CombinedWorkspace.of(List.of(java(javaFake), cpp(cppFake)));
        assertTrue(combined.removeProject("b"));
        assertEquals(List.of("b"), cppFake.removed);
        assertTrue(javaFake.removed.isEmpty());
        assertFalse(combined.removeProject("zzz"));
        combined.reresolveWorkspace();
        assertEquals(1, javaFake.reresolved);
        assertEquals(1, cppFake.reresolved);
    }

    @Test
    void displayAndResolveUseTheHolderOfTheAbsolutePath() {
        Fake javaFake = new Fake("java");
        Fake cppFake = new Fake("cpp");
        cppFake.held.add(info("proj", Path.of("/tmp/x/proj")));
        LoadedWorkspace combined = CombinedWorkspace.of(List.of(java(javaFake), cpp(cppFake)));
        // the path as this system writes it: on Windows /tmp/x/proj/a.cpp is \tmp\x\proj\a.cpp
        assertEquals("cpp:" + Path.of("/tmp/x/proj/a.cpp"), combined.display(Path.of("/tmp/x/proj/a.cpp")));
        assertEquals(Path.of("/cpp/rel"), combined.resolvePath("rel"));

        Fake javaHolds = new Fake("java");
        javaHolds.held.add(info("j", Path.of("/tmp/j")));
        Fake cppHolds = new Fake("cpp");
        cppHolds.held.add(info("proj", Path.of("/tmp/x/proj")));
        LoadedWorkspace both = CombinedWorkspace.of(List.of(java(javaHolds), cpp(cppHolds)));
        assertEquals("java:" + Path.of("/tmp/other/a.txt"), both.display(Path.of("/tmp/other/a.txt")));
        assertEquals(Path.of("/java/rel"), both.resolvePath("rel"));
    }

    @Test
    void problemsAreTheListsOfEveryPartConcatenated() {
        Fake javaFake = new Fake("java");
        Fake cppFake = new Fake("cpp");
        javaFake.problems.add(new ProblemInfo("j", "/j", "p1", "r1"));
        cppFake.problems.add(new ProblemInfo("c", "/c", "p2", "r2"));
        List<ProblemInfo> problems = CombinedWorkspace.of(List.of(java(javaFake), cpp(cppFake))).problems();
        assertEquals(List.of("j", "c"), problems.stream().map(ProblemInfo::projectKey).toList());
    }

    @Test
    void unitCountAndScopedAskTheHolderOfTheKey() {
        Fake javaFake = new Fake("java");
        Fake cppFake = new Fake("cpp");
        cppFake.held.add(info("b", Path.of("/b")));
        cppFake.units.put("b", 7);
        cppFake.scopedView = new Fake("view");
        LoadedWorkspace combined = CombinedWorkspace.of(List.of(java(javaFake), cpp(cppFake)));
        assertEquals(7, combined.unitCount("b"));
        assertEquals(0, combined.unitCount("zzz"));
        assertSame(cppFake.scopedView, combined.scoped("b"));
        assertNull(combined.scoped("zzz"));
    }

    @Test
    void anExceptionOfTheRoutedPartPassesThroughUnchanged(@TempDir Path dir) throws IOException {
        Files.writeString(dir.resolve("CMakeLists.txt"), "project(x)\n");
        Fake javaFake = new Fake("java");
        Fake cppFake = new Fake("cpp");
        cppFake.refusal = new IllegalArgumentException("refused");
        LoadedWorkspace combined = CombinedWorkspace.of(List.of(java(javaFake), cpp(cppFake)));
        IllegalArgumentException thrown = assertThrows(IllegalArgumentException.class, () -> combined.addProjectAt(dir));
        assertSame(cppFake.refusal, thrown);
    }
}
