package org.jawata.mcp.engine;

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
 * Round-3 finding N1: the engine's "a project is loaded" check must answer false while a bound language provider holds no
 * project, and true once one project is in its workspace. The check is the supplier the engine hands to health_check.
 */
class JawataEngineWorkspaceLoadedTest {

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

    /** A language provider stand-in: its workspace is the one holding the given list; everything else is the shared stand-in. */
    private static LanguageProvider providerWorkspace(List<LoadedWorkspace.ProjectInfo> projects) {
        org.jawata.standin.FakeLanguageProvider standIn = new org.jawata.standin.FakeLanguageProvider();
        return (LanguageProvider) java.lang.reflect.Proxy.newProxyInstance(
            LanguageProvider.class.getClassLoader(), new Class<?>[] {LanguageProvider.class},
            (proxy, method, args) -> {
                switch (method.getName()) {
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

    /** The supplier the engine handed to the health_check tool, read from its private field. */
    @SuppressWarnings("unchecked")
    private static Supplier<Boolean> projectLoadedSupplierOf(JawataEngine running) throws Exception {
        Object tool = running.getToolRegistry().getTool("health_check").orElseThrow();
        Field field = HealthCheckTool.class.getDeclaredField("projectLoadedSupplier");
        field.setAccessible(true);
        return (Supplier<Boolean>) field.get(tool);
    }

    @Test
    @DisplayName("with a language provider bound and holding no project, the engine's project-loaded check answers false; after one project is added it answers true")
    void theProjectLoadedCheckFollowsTheProjectsOfTheBoundWorkspace() throws Exception {
        FakeHost host = new FakeHost(scratch.resolve("engine"), Map.of(
            SettingKeys.EXPERIENCE_STORE.name(), "memory",
            SettingKeys.EMBED_DISABLED.name(), "true"));
        engine = JawataEngine.assemble(host);
        engine.start();
        List<LoadedWorkspace.ProjectInfo> projects = new ArrayList<>();
        engine.whiteboard().bindProvider(providerWorkspace(projects));
        Supplier<Boolean> loaded = projectLoadedSupplierOf(engine);

        assertFalse(loaded.get(),
            "the provider is bound and its workspace holds no project, so no project is loaded");

        projects.add(new LoadedWorkspace.ProjectInfo("probe-project", scratch, "maven", 0, 0, 0, 0, Instant.now(), "probe-project"));

        assertTrue(loaded.get(),
            "one project is now in the bound workspace, so a project is loaded");
    }
}
