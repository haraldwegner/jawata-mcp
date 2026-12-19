package org.jawata.mcp.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import org.jawata.mcp.ResidentDegradation;
import org.jawata.mcp.ResidentDegradationTestHooks;
import org.jawata.mcp.contract.FakeHost;
import org.jawata.spi.lang.BuildVerdict;
import org.jawata.spi.lang.ChangePaths;
import org.jawata.spi.lang.LanguageProvider;
import org.jawata.spi.lang.ProviderContext;
import org.jawata.spi.lang.SymbolAnchors;
import org.jawata.spi.lang.TestRuntime;
import org.jawata.standin.FakeLanguageProvider;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Sprint 28i, R1.1 Stage 5, step 5.5 (B5 requirement 5): "loading" means a load is running. The engine waits only for the languages its
 * workspace's projects need, read at each call, so an engine over a workspace without a project is never loading because of a language
 * and says nothing about loading, and a project added while it runs makes it loading until the language it needs has bound, without a
 * restart.
 */
class TheEngineWaitsOnlyForWhatItsProjectsNeedTest {

    private static final String STILL_LOADING = "still LOADING";

    @TempDir
    Path scratch;

    private FakeHost host;
    private JawataEngine engine;

    private void assemble(boolean projectFromTheStart, String... servedLanguages) throws Exception {
        // The engine boots the process-wide embedding service; start from none, so this test's own settings decide it.
        org.jawata.mcp.knowledge.EmbeddingServiceTestHooks.forgetTheSharedService();
        host = new FakeHost(scratch.resolve("engine"), Map.of(SettingKeys.EXPERIENCE_STORE.name(), "memory",
            SettingKeys.EMBED_DISABLED.name(), "true"));
        host.serves(servedLanguages);
        if (projectFromTheStart) {
            theHostDeclaresAProject();
        }
        engine = JawataEngine.assemble(host);
        EngineState.current().booted();
    }

    private void theHostDeclaresAProject() throws Exception {
        host.declaresProject(Files.createDirectories(scratch.resolve("a-project")));
    }

    private static boolean stampPresent() {
        return ResidentDegradation.notices().stream().anyMatch(notice -> notice.contains(STILL_LOADING));
    }

    @AfterEach
    void stopTheEngine() {
        if (engine != null) {
            engine.stop();
        }
        EngineEnvironment.hostedBy(null, null);
        EngineState.current().reset();
        ResidentDegradationTestHooks.clear();
        // Left cached and switched off, it would make every later test in this JVM that needs the model abort.
        org.jawata.mcp.knowledge.EmbeddingServiceTestHooks.forgetTheSharedService();
    }

    @Test
    @DisplayName("an engine whose host serves a language but declares no project is not loading and stamps no 'still LOADING'")
    void noProjectIsNeverLoadingBecauseOfALanguage() throws Exception {
        assemble(false, "fake");

        assertNotEquals(ProjectLoadingState.LOADING, EngineState.current().loading(),
            "no project needs the language, so nothing is awaited");
        assertFalse(stampPresent(), "and no answer says it is still loading: " + ResidentDegradation.notices());
    }

    @Test
    @DisplayName("a project declared while the engine runs makes it loading until the language binds, then it is not, and the stamp goes")
    void aProjectAddedWhileRunningIsAwaitedWithoutARestart() throws Exception {
        assemble(false, "fake");
        ProjectLoadingState beforeTheProject = EngineState.current().loading();

        theHostDeclaresAProject();
        ProjectLoadingState afterTheProject = EngineState.current().loading();
        boolean stampWhileLoading = stampPresent();

        engine.whiteboard().bindProvider(new FakeLanguageProvider());
        ProjectLoadingState afterTheLanguage = EngineState.current().loading();

        assertNotEquals(ProjectLoadingState.LOADING, beforeTheProject, "no project yet");
        assertEquals(ProjectLoadingState.LOADING, afterTheProject, "the added project needs a language that has not bound");
        assertTrue(stampWhileLoading, "and the answers say so");
        assertNotEquals(ProjectLoadingState.LOADING, afterTheLanguage, "the language has bound");
        assertFalse(stampPresent(), "and the stamp is gone: " + ResidentDegradation.notices());
    }

    @Test
    @DisplayName("a host that declares a project from the start and serves a language is loading until the language binds")
    void aProjectFromTheStartIsAwaitedUntilItsLanguageBinds() throws Exception {
        assemble(true, "fake");

        ProjectLoadingState before = EngineState.current().loading();
        engine.whiteboard().bindProvider(new FakeLanguageProvider());
        ProjectLoadingState after = EngineState.current().loading();

        assertEquals(ProjectLoadingState.LOADING, before, "the project's language has not bound");
        assertNotEquals(ProjectLoadingState.LOADING, after, "and it is ready once it has");
    }

    @Test
    @DisplayName("a host that serves no language is never loading, with a project folder or without")
    void noLanguageIsNeverAwaited() throws Exception {
        assemble(false);
        ProjectLoadingState without = EngineState.current().loading();

        theHostDeclaresAProject();
        ProjectLoadingState with = EngineState.current().loading();

        assertNotEquals(ProjectLoadingState.LOADING, without, "no project");
        assertNotEquals(ProjectLoadingState.LOADING, with, "a project, but the host serves no language for it to wait on");
    }

    @Test
    @DisplayName("the published-surface check runs once when the language binds although no project needs it, and a language that leaves puts a declared-project engine back to loading")
    void theSurfaceCheckStillRunsAndALeavingLanguageIsAwaitedAgain() throws Exception {
        assemble(false, "fake");
        AtomicInteger checks = new AtomicInteger();
        FakeLanguageProvider standIn = new FakeLanguageProvider();
        LanguageProvider counting = new LanguageProvider() {
            @Override
            public String language() {
                return standIn.language();
            }

            @Override
            public BuildVerdict verdict(ProviderContext context) {
                return standIn.verdict(context);
            }

            @Override
            public ChangePaths paths(ProviderContext context) {
                return standIn.paths(context);
            }

            @Override
            public SymbolAnchors anchors(ProviderContext context) {
                return standIn.anchors(context);
            }

            @Override
            public Optional<TestRuntime> tests(ProviderContext context) {
                return standIn.tests(context);
            }

            @Override
            public void verifyPublishedSurface() {
                checks.incrementAndGet();
            }
        };

        engine.whiteboard().bindProvider(counting);
        int checksWithNoProject = checks.get();

        theHostDeclaresAProject();
        ProjectLoadingState whileBound = EngineState.current().loading();
        engine.whiteboard().unbindProvider(counting);
        ProjectLoadingState afterLeaving = EngineState.current().loading();

        assertEquals(1, checksWithNoProject, "the engine's own check ran once, whatever the projects need");
        assertNotEquals(ProjectLoadingState.LOADING, whileBound, "the project's language is bound");
        assertEquals(ProjectLoadingState.LOADING, afterLeaving, "the language left, and the project needs it again");
    }
}
