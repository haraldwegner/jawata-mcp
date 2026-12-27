package org.jawata.cpp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Stream;

import org.eclipse.core.runtime.NullProgressMonitor;
import org.jawata.spi.host.BuildKind;
import org.jawata.spi.host.BuildScope;
import org.jawata.spi.lang.LoadedWorkspace;
import org.junit.jupiter.api.Test;

class CppLanguageBuildTest {

    private static final String MISSING = "no-such-project";

    private static String onlyBuildName(LoadedWorkspace workspace) {
        assertEquals(1, workspace.projects().size(), "one loaded project");
        return workspace.projects().get(0).buildName();
    }

    /**
     * Snapshots every regular file under the copy except clangd's own index folder, build/.cache/clangd:
     * clangd's background index writes there by design (ARCHITECTURE-35a.md section 5.2), asynchronously,
     * after the build check's snapshot.
     */
    private static Map<String, byte[]> contentsOf(Path root) throws IOException {
        Path clangdIndex = root.resolve("build").resolve(".cache").resolve("clangd");
        Map<String, byte[]> contents = new TreeMap<>();
        try (Stream<Path> paths = Files.walk(root)) {
            for (Path path : paths.filter(Files::isRegularFile).filter(p -> !p.startsWith(clangdIndex)).toList()) {
                contents.put(root.relativize(path).toString(), Files.readAllBytes(path));
            }
        }
        return contents;
    }

    @Test
    void theProviderAnswersItsOwnBuild() {
        assertTrue(new CppProvider().build(null).isPresent(), "no own build from the provider");
    }

    @Test
    void aLoadedProjectsBuildNameIsAnsweredAsBuilt() throws Exception {
        SampleCopy copy = SampleCopy.fresh();
        copy.writeCompileDatabase();
        CppProvider provider = new CppProvider();
        var workspace = provider.workspace(null).orElseThrow();
        workspace.addProjectAt(copy.root());
        try {
            String name = onlyBuildName(workspace);
            Set<String> built = provider.build(null).orElseThrow()
                    .build(BuildScope.of(name), BuildKind.FULL, new NullProgressMonitor());
            assertEquals(Set.of(name), built, "the loaded project's build name is answered as built");
        } finally {
            provider.deactivate();
            copy.delete();
        }
    }

    @Test
    void aNameNoLoadedProjectHasIsLeftOut() throws Exception {
        SampleCopy copy = SampleCopy.fresh();
        copy.writeCompileDatabase();
        CppProvider provider = new CppProvider();
        var workspace = provider.workspace(null).orElseThrow();
        workspace.addProjectAt(copy.root());
        try {
            String name = onlyBuildName(workspace);
            Set<String> built = provider.build(null).orElseThrow()
                    .build(BuildScope.of(name, MISSING), BuildKind.FULL, new NullProgressMonitor());
            assertEquals(Set.of(name), built, "only the loaded project is answered");
        } finally {
            provider.deactivate();
            copy.delete();
        }
    }

    @Test
    void aCleanBuildWritesNothing() throws Exception {
        SampleCopy copy = SampleCopy.fresh();
        copy.writeCompileDatabase();
        CppProvider provider = new CppProvider();
        var workspace = provider.workspace(null).orElseThrow();
        workspace.addProjectAt(copy.root());
        try {
            String name = onlyBuildName(workspace);
            Map<String, byte[]> before = contentsOf(copy.root());
            Set<String> built = provider.build(null).orElseThrow()
                    .build(BuildScope.of(name), BuildKind.CLEAN_FULL, new NullProgressMonitor());
            assertEquals(Set.of(name), built, "the clean build answers the same name");
            Map<String, byte[]> after = contentsOf(copy.root());
            assertEquals(before.keySet(), after.keySet(), "the set of paths under the copy");
            for (String relative : before.keySet()) {
                assertTrue(Arrays.equals(before.get(relative), after.get(relative)),
                        "not byte-identical: " + relative);
            }
        } finally {
            provider.deactivate();
            copy.delete();
        }
    }
}
