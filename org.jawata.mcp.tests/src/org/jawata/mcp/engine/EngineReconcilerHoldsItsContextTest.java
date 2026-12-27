package org.jawata.mcp.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import java.lang.reflect.Proxy;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;

import org.jawata.mcp.contract.FakeHost;
import org.jawata.spi.host.BuildKind;
import org.jawata.spi.host.BuildScope;
import org.jawata.spi.lang.BuildVerdict;
import org.jawata.spi.lang.ChangePaths;
import org.jawata.spi.lang.LanguageBuild;
import org.jawata.spi.lang.LanguageProvider;
import org.jawata.spi.lang.ProviderContext;
import org.jawata.spi.lang.SourceDiagnostics;
import org.jawata.spi.lang.SymbolAnchors;
import org.jawata.spi.lang.TestRuntime;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 35a M4, the wiring: the reconciler the engine registers is built over the context the engine hands its languages, so a bound language's
 * own build is reached. The engine is the real one over an in-memory host; the language is a stand-in whose verdict owns the project "p" and
 * whose own build writes down each scope it is given. The registry keeps its reconciler to itself, so the test reaches the registered
 * reconciler the way a language does: through the {@code reconciler()} of the context the engine passes to the stand-in when a tool call
 * asks it (the context is the engine's own and answers the very reconciler it registered). No agent is started.
 */
class EngineReconcilerHoldsItsContextTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @TempDir
    java.nio.file.Path scratch;

    private JawataEngine engine;

    /** A stand-in language that owns "p"; its own build records each scope, and the first context the engine passes it is kept. */
    private static final class StandIn implements LanguageProvider {
        final List<BuildScope> received = new CopyOnWriteArrayList<>();
        final AtomicReference<ProviderContext> seen = new AtomicReference<>();

        @Override
        public String language() {
            return "standin";
        }

        @Override
        public BuildVerdict verdict(ProviderContext context) {
            seen.compareAndSet(null, context);
            return (BuildVerdict) Proxy.newProxyInstance(BuildVerdict.class.getClassLoader(), new Class<?>[] {BuildVerdict.class},
                (proxy, method, args) -> {
                    if (method.getName().equals("owned")) {
                        return BuildScope.of("p");
                    }
                    throw new UnsupportedOperationException(method.getName());
                });
        }

        @Override
        public ChangePaths paths(ProviderContext context) {
            seen.compareAndSet(null, context);
            return null;
        }

        @Override
        public SymbolAnchors anchors(ProviderContext context) {
            seen.compareAndSet(null, context);
            return null;
        }

        @Override
        public Optional<TestRuntime> tests(ProviderContext context) {
            seen.compareAndSet(null, context);
            return Optional.empty();
        }

        @Override
        public Optional<SourceDiagnostics> diagnostics(ProviderContext context) {
            seen.compareAndSet(null, context);
            return Optional.empty();
        }

        @Override
        public Optional<LanguageBuild> build(ProviderContext context) {
            seen.compareAndSet(null, context);
            return Optional.of((scope, kind, monitor) -> {
                received.add(scope);
                return Set.copyOf(scope.projects());
            });
        }
    }

    @BeforeEach
    void assembleTheEngine() throws Exception {
        FakeHost host = new FakeHost(scratch.resolve("engine"), Map.of(
            SettingKeys.EXPERIENCE_STORE.name(), "memory",
            SettingKeys.EMBED_DISABLED.name(), "true",
            "jawata.agent.brain", "{\"command\":[\"true\"],\"env\":{}}",
            "jawata.agent.hireBrains", "{\"claude-code\":{\"vendor\":\"anthropic\",\"model\":\"Haiku 5.5\"}}"));
        engine = JawataEngine.assemble(host);
        EngineState.current().booted();
    }

    @AfterEach
    void stopTheEngine() {
        engine.stop();
        EngineEnvironment.hostedBy(null, null);
        EngineState.current().reset();
        org.jawata.mcp.knowledge.EmbeddingServiceTestHooks.forgetTheSharedService();
    }

    @Test
    @DisplayName("with the engine's registered reconciler, a bound language's own build receives the project its verdict owns")
    void aStandInsOwnBuildReceivesItsProjectThroughTheEnginesReconciler() throws Exception {
        StandIn standIn = new StandIn();
        engine.whiteboard().bindProvider(standIn);
        // a call that asks the bound languages under the engine's context hands the stand-in that context
        try {
            engine.api().tools().callTool("get_diagnostics", JSON.createObjectNode());
        } catch (Exception e) {
            // the call is only the occasion on which the engine passes its context; what it answers is not what is proved here
        }
        ProviderContext context = standIn.seen.get();
        assertNotNull(context, "the engine passed the stand-in no context on a get_diagnostics call");

        context.reconciler().rebuild(BuildScope.of("p"), BuildKind.FULL, null);

        assertEquals(List.of(BuildScope.of("p")), standIn.received, "the stand-in's own build got its project through the engine's reconciler");
    }
}
