package org.jawata.resident.project;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import org.jawata.resident.fixtures.TestProjectHelper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Guard: loading a Gradle sample must never write into the repository's sample folder.
 *
 * <p>The sample in {@code test-resources} is the original; every test loads a copy made by
 * {@link TestProjectHelper}. Each test snapshots the original folder (relative paths, recursive)
 * before and after the action and asserts the two snapshots are equal.</p>
 */
class GradleSamplesStayCleanTest {

    private static final String[] GRADLE_SAMPLES = {"simple-gradle", "gradle-latin1-script"};

    @RegisterExtension
    TestProjectHelper helper = new TestProjectHelper();

    @Test
    void loadProjectLeavesEachGradleSampleAsItWas() throws Exception {
        for (String name : GRADLE_SAMPLES) {
            Path original = originalSample(name);
            Set<String> before = snapshot(original);

            helper.loadProject(name);

            assertEquals(before, snapshot(original), "loadProject changed the repository sample " + name);
        }
    }

    @Test
    void loadProjectCopyLeavesEachGradleSampleAsItWas() throws Exception {
        for (String name : GRADLE_SAMPLES) {
            Path original = originalSample(name);
            Set<String> before = snapshot(original);

            helper.loadProjectCopy(name);

            assertEquals(before, snapshot(original), "loadProjectCopy changed the repository sample " + name);
        }
    }

    @Test
    void readGradleProjectModelOfACopyLeavesEachGradleSampleAsItWas() throws Exception {
        for (String name : GRADLE_SAMPLES) {
            Path original = originalSample(name);
            Set<String> before = snapshot(original);

            ProjectImporter.readGradleProjectModel(helper.getFixturePath(name));

            assertEquals(before, snapshot(original), "reading the Gradle model of a copy changed the sample " + name);
        }
    }

    @Test
    void aStrayWriteIntoACopyIsSeenByTheSnapshotAndNotInTheOriginal() throws Exception {
        String name = GRADLE_SAMPLES[0];
        Path original = originalSample(name);
        Path copy = helper.getFixturePath(name);
        Set<String> originalBefore = snapshot(original);
        Set<String> copyBefore = snapshot(copy);

        Files.writeString(copy.resolve("stray-control.txt"), "planted by the control test");

        assertNotEquals(copyBefore, snapshot(copy), "the snapshot of the copy must see a planted file");
        assertEquals(originalBefore, snapshot(original), "a write into the copy must not reach the original");
    }

    /** Where the sample lives in test-resources: the same place TestProjectHelper reads it from. */
    private static Path originalSample(String projectName) {
        String fixturesDir = System.getProperty("jawata.test.fixtures");
        if (fixturesDir == null) {
            return Path.of("org.jawata.core.tests/test-resources/sample-projects", projectName).toAbsolutePath();
        }
        return Path.of(fixturesDir, projectName);
    }

    /** Relative paths of every entry under {@code root}, recursively, sorted. */
    private static Set<String> snapshot(Path root) throws IOException {
        try (Stream<Path> entries = Files.walk(root)) {
            return entries.map(p -> root.relativize(p).toString())
                .collect(Collectors.toCollection(TreeSet::new));
        }
    }
}
