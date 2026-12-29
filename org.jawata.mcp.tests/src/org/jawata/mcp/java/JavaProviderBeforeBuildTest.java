package org.jawata.mcp.java;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

import org.jawata.mcp.engine.BeforeBuild;
import org.jawata.mcp.engine.EditorSettings;
import org.jawata.mcp.fixtures.TestProjectHelper;
import org.jawata.resident.workspace.JdtServiceImpl;
import org.jawata.spi.host.BuildScope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

/**
 * The Java provider's part of the engine's before-build hook: it is a {@link BeforeBuild}, and what it does before a build (the
 * annotation-processing pass) leaves a project that holds no processor exactly as it was.
 */
class JavaProviderBeforeBuildTest {

    @RegisterExtension
    TestProjectHelper helper = new TestProjectHelper();

    @RegisterExtension
    org.jawata.mcp.fixtures.AnnotationProcessingStateGuard guard = new org.jawata.mcp.fixtures.AnnotationProcessingStateGuard();

    @Test
    @DisplayName("the Java provider is a BeforeBuild")
    void theJavaProviderIsABeforeBuild() {
        assertInstanceOf(BeforeBuild.class, new JavaProvider(() -> null));
    }

    @Test
    @DisplayName("beforeBuild of a project with no processor on its classpath changes nothing and throws nothing")
    void beforeBuildOfAProjectWithNoProcessorChangesNothing() throws Exception {
        EditorSettings.set("jawata.annotation.processing", "true");
        Path project = helper.copyFixtureAs("compile-clean", "no-apt-proj");
        JdtServiceImpl service = helper.disposeAfter(new JdtServiceImpl());
        service.loadProject(project);
        List<String> before = tree(project);
        BuildScope scope = new BuildScope(List.copyOf(service.projectKeys()));
        assertFalse(scope.projects().isEmpty(), "the scope names the loaded project");

        Object built = new JavaProvider(() -> service);
        BeforeBuild provider = (BeforeBuild) built;
        provider.beforeBuild(scope);

        assertEquals(before, tree(project), "no file of the project was added, removed or renamed");
    }

    /** The relative path of every file and folder under the project, sorted. */
    private static List<String> tree(Path root) throws Exception {
        try (Stream<Path> walk = Files.walk(root)) {
            return walk.map(path -> root.relativize(path).toString()).sorted().toList();
        }
    }
}
