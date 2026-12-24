package org.jawata.mcp.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;

import org.jawata.mcp.contract.FakeHost;
import org.jawata.mcp.tools.HealthCheckTool;
import org.jawata.spi.lang.LanguageProvider;
import org.jawata.spi.lang.LoadedWorkspace;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 35a S5 M11: the engine's status reads the projects of every bound language, not the one-language workspace answer, which
 * is NONE while two or more providers hold a project. Pattern: JawataEngineWorkspaceLoadedTest.
 */
class EngineStatusCountsEveryLanguageTest {

    @TempDir
    Path scratch;

    private JawataEngine engine;

    @AfterEach
    void stopTheEngine() {
        if (engine != null) {
            engine.stop();
        }
        EngineEnvironment.hostedBy(null, null);
        EngineState.current().reset();
        org.jawata.mcp.ResidentDegradationTestHooks.clear();
        org.jawata.mcp.knowledge.EmbeddingServiceTestHooks.forgetTheSharedService();
    }

    /** A workspace stand-in whose project list is the list the test adds to. */
    private static LoadedWorkspace workspaceHolding(List<LoadedWorkspace.ProjectInfo> projects) {
        return (LoadedWorkspace) java.lang.reflect.Proxy.newProxyInstance(
            LoadedWorkspace.class.getClassLoader(), new Class<?>[] {LoadedWorkspace.class},
            (proxy, method, args) -> {
                switch (method.getName()) {
                    case "projects":
                        return projects;
                    case "equals":
                        return proxy == args[0];
                    case "hashCode":
                        return System.identityHashCode(proxy);
                    default:
                        return null;
                }
            });
    }

    /** A language provider stand-in with its own language name and a workspace holding the given list. */
    private static LanguageProvider namedProvider(String language, List<LoadedWorkspace.ProjectInfo> projects) {
        org.jawata.standin.FakeLanguageProvider standIn = new org.jawata.standin.FakeLanguageProvider();
        return (LanguageProvider) java.lang.reflect.Proxy.newProxyInstance(
            LanguageProvider.class.getClassLoader(), new Class<?>[] {LanguageProvider.class},
            (proxy, method, args) -> {
                switch (method.getName()) {
                    case "language":
                        return language;
                    case "workspace":
                        return Optional.of(workspaceHolding(projects));
                    case "equals":
                        return proxy == args[0];
                    case "hashCode":
                        return System.identityHashCode(proxy);
                    default:
                        try {
                            return method.invoke(standIn, args);
                        } catch (java.lang.reflect.InvocationTargetException e) {
                            throw e.getCause();
                        }
                }
            });
    }

    private static LoadedWorkspace.ProjectInfo projectAt(String name, Path root) {
        return new LoadedWorkspace.ProjectInfo(name, root, "maven", 0, 0, 0, 0, Instant.now(), name);
    }

    /** The supplier the engine handed to the health_check tool, read from its private field. */
    @SuppressWarnings("unchecked")
    private static Supplier<Boolean> projectLoadedSupplierOf(JawataEngine running) throws Exception {
        Object tool = running.getToolRegistry().getTool("health_check").orElseThrow();
        Field field = HealthCheckTool.class.getDeclaredField("projectLoadedSupplier");
        field.setAccessible(true);
        return (Supplier<Boolean>) field.get(tool);
    }

    /** The engine's loadedProjectRoots supplier, read from its private field. */
    @SuppressWarnings("unchecked")
    private static Supplier<List<Path>> loadedProjectRootsOf(JawataEngine running) throws Exception {
        Field field = JawataEngine.class.getDeclaredField("loadedProjectRoots");
        field.setAccessible(true);
        return (Supplier<List<Path>>) field.get(running);
    }

    private JawataEngine assembleAndStart() {
        FakeHost host = new FakeHost(scratch.resolve("engine"), Map.of(
            SettingKeys.EXPERIENCE_STORE.name(), "memory",
            SettingKeys.EMBED_DISABLED.name(), "true"));
        engine = JawataEngine.assemble(host);
        engine.start();
        return engine;
    }

    @Test
    @DisplayName("with two bound providers and only the second holding a project, the engine's project-loaded check answers true")
    void theProjectLoadedCheckCountsTheSecondProvider() throws Exception {
        JawataEngine running = assembleAndStart();
        List<LoadedWorkspace.ProjectInfo> first = new ArrayList<>();
        List<LoadedWorkspace.ProjectInfo> second = new ArrayList<>();
        running.whiteboard().bindProvider(namedProvider("alpha", first));
        running.whiteboard().bindProvider(namedProvider("beta", second));
        second.add(projectAt("beta-project", scratch.resolve("beta")));

        assertTrue(projectLoadedSupplierOf(running).get(),
            "the second bound provider holds a project, so a project is loaded");
    }

    @Test
    @DisplayName("with two bound providers each holding one project, the engine's loaded project roots are both roots")
    void theLoadedRootsAreTheRootsOfEveryBoundLanguage() throws Exception {
        JawataEngine running = assembleAndStart();
        List<LoadedWorkspace.ProjectInfo> first = new ArrayList<>();
        List<LoadedWorkspace.ProjectInfo> second = new ArrayList<>();
        running.whiteboard().bindProvider(namedProvider("alpha", first));
        running.whiteboard().bindProvider(namedProvider("beta", second));
        Path alphaRoot = scratch.resolve("alpha");
        Path betaRoot = scratch.resolve("beta");
        first.add(projectAt("alpha-project", alphaRoot));
        second.add(projectAt("beta-project", betaRoot));

        assertEquals(List.of(alphaRoot, betaRoot), loadedProjectRootsOf(running).get(),
            "both bound languages hold one project each, so both roots are loaded");
    }

    @Test
    @DisplayName("with one provider holding one project the check answers true, and with none holding a project it answers false")
    void theProjectLoadedCheckFollowsASingleProvider() throws Exception {
        JawataEngine running = assembleAndStart();
        List<LoadedWorkspace.ProjectInfo> only = new ArrayList<>();
        running.whiteboard().bindProvider(namedProvider("alpha", only));
        Supplier<Boolean> loaded = projectLoadedSupplierOf(running);

        assertFalse(loaded.get(), "the one bound provider holds no project, so none is loaded");

        only.add(projectAt("alpha-project", scratch.resolve("alpha")));

        assertTrue(loaded.get(), "the one bound provider now holds a project, so one is loaded");
    }
}
