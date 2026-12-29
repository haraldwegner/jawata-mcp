package org.jawata.mcp.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.lang.reflect.Proxy;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;

import org.jawata.mcp.contract.FakeHost;
import org.jawata.mcp.java.JavaProvider;
import org.jawata.spi.lang.LanguageProvider;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Sprint 28h S14 (D15): the disk-sync scan's source suffixes come from the language providers. The host's reconciler is handed, at each
 * call, the union of what the languages bound now declare, and Java declares its own suffix; nothing in the scan names one.
 */
class LanguageAwareReconcilerTest {

    /** A language that declares only its suffixes; every other question is one nobody asks of it in these tests. */
    private static LanguageProvider declaring(String... suffixes) {
        return (LanguageProvider) Proxy.newProxyInstance(LanguageProvider.class.getClassLoader(), new Class<?>[] {LanguageProvider.class},
            (proxy, method, args) -> {
                if (method.getName().equals("sourceExtensions")) {
                    return Set.of(suffixes);
                }
                throw new UnsupportedOperationException(method.getName());
            });
    }

    /** What Java declares: the suffix of its own source files, and the four names of the build files a change to which is named (S14, item d). */
    private static final Set<String> JAVA = Set.of(".java", "pom.xml", "build.gradle", ".classpath", "MANIFEST.MF");

    @Test
    @DisplayName("Java declares the suffix of its own source files and the names of its four build files, so the scan does not have to")
    void javaDeclaresTheSuffixOfItsOwnFiles() {
        assertEquals(JAVA, new JavaProvider().sourceExtensions());
    }

    @Test
    @DisplayName("the host is told the union of the suffixes the bound languages declare")
    void theHostIsToldTheUnionOfTheBoundLanguages() throws Exception {
        FakeHost.Counting host = new FakeHost.Counting();
        List<LanguageProvider> bound = List.of(new JavaProvider(), declaring(".cpp", ".h"));

        new LanguageAwareReconciler(host, () -> bound).syncBeforeCall();

        Set<String> expected = new java.util.HashSet<>(JAVA);
        expected.addAll(Set.of(".cpp", ".h"));
        assertEquals(List.of(expected), host.extensionSets(), "every bound language's suffixes, and no suffix nobody declared");
    }

    @Test
    @DisplayName("with no language bound the host is told no suffix, so the scan looks at no file")
    void noLanguageBoundMeansTheHostIsToldNoSuffix() throws Exception {
        FakeHost.Counting host = new FakeHost.Counting();

        new LanguageAwareReconciler(host, List::of).syncBeforeCall();

        assertEquals(List.of(Set.<String>of()), host.extensionSets());
    }

    @Test
    @DisplayName("a language that binds after the engine started is asked on the next call")
    void aLanguageThatBindsLaterIsAskedOnTheNextCall() throws Exception {
        FakeHost.Counting host = new FakeHost.Counting();
        List<LanguageProvider> bound = new CopyOnWriteArrayList<>();
        LanguageAwareReconciler reconciler = new LanguageAwareReconciler(host, () -> bound);

        reconciler.syncBeforeCall();
        bound.add(declaring(".cpp"));
        reconciler.syncBeforeCall();

        assertEquals(List.of(Set.<String>of(), Set.of(".cpp")), host.extensionSets());
    }

    @Test
    @DisplayName("a caller that names the suffixes itself is passed through as it named them")
    void aCallerThatNamesTheSuffixesItselfIsPassedThrough() throws Exception {
        FakeHost.Counting host = new FakeHost.Counting();

        new LanguageAwareReconciler(host, () -> List.of(new JavaProvider())).syncBeforeCall(Set.of(".rs"));

        assertEquals(List.of(Set.of(".rs")), host.extensionSets());
    }

    /** A host that knows only the plain sync, as an Eclipse host does: it waits for its own build and ignores any suffix. */
    private static final class PlainSyncOnly implements org.jawata.spi.host.Reconciler {
        final org.jawata.spi.host.SyncReport answer = new org.jawata.spi.host.SyncReport(true, 0, 0, 0, 0, 7L, false);
        int plainSyncs;
        org.jawata.spi.host.BuildKind rebuiltAs;

        @Override
        public org.jawata.spi.host.SyncReport syncBeforeCall() {
            plainSyncs++;
            return answer;
        }

        @Override
        public Set<String> rebuild(org.jawata.spi.host.BuildScope scope, org.jawata.spi.host.BuildKind kind,
                org.eclipse.core.runtime.IProgressMonitor monitor) {
            rebuiltAs = kind;
            return Set.of("rebuilt");
        }
    }

    @Test
    @DisplayName("a host that implements only the plain sync is still synced through the wrapper, and its answer is the one that comes back")
    void aHostThatKnowsOnlyThePlainSyncIsStillSynced() throws Exception {
        PlainSyncOnly host = new PlainSyncOnly();

        org.jawata.spi.host.SyncReport told = new LanguageAwareReconciler(host, () -> List.of(new JavaProvider())).syncBeforeCall();

        assertEquals(1, host.plainSyncs, "the suffixes it was handed fell through the default to the plain form, which ran once");
        org.junit.jupiter.api.Assertions.assertSame(host.answer, told, "and what it answered is what the caller gets");
    }

    @Test
    @DisplayName("a rebuild is the host's: the wrapper hands it on as asked and returns what the host built")
    void aRebuildIsHandedToTheHost() throws Exception {
        PlainSyncOnly host = new PlainSyncOnly();

        Set<String> built = new LanguageAwareReconciler(host, List::of).rebuild(null, org.jawata.spi.host.BuildKind.FULL, null);

        assertEquals(Set.of("rebuilt"), built);
        assertEquals(org.jawata.spi.host.BuildKind.FULL, host.rebuiltAs);
    }

    /** A host that records each rebuild it is asked, with its scope, kind and monitor, and answers the names of the scope. */
    private static final class RecordingHost implements org.jawata.spi.host.Reconciler {
        final List<org.jawata.spi.host.BuildScope> scopes = new CopyOnWriteArrayList<>();
        final List<org.jawata.spi.host.BuildKind> kinds = new CopyOnWriteArrayList<>();
        final List<org.eclipse.core.runtime.IProgressMonitor> monitors = new CopyOnWriteArrayList<>();

        @Override
        public org.jawata.spi.host.SyncReport syncBeforeCall() {
            return new org.jawata.spi.host.SyncReport(true, 0, 0, 0, 0, 7L, false);
        }

        @Override
        public Set<String> rebuild(org.jawata.spi.host.BuildScope scope, org.jawata.spi.host.BuildKind kind,
                org.eclipse.core.runtime.IProgressMonitor monitor) {
            scopes.add(scope);
            kinds.add(kind);
            monitors.add(monitor);
            return scope == null ? Set.of() : Set.copyOf(scope.projects());
        }

        /** The project names the host was asked to build, over every call. */
        List<String> projectsAsked() {
            return scopes.stream().filter(java.util.Objects::nonNull).flatMap(scope -> scope.projects().stream()).toList();
        }
    }

    /** A stand-in language that owns the project "p"; its own build records each scope it is given and answers its names. */
    private static final class StandIn implements LanguageProvider {
        final List<org.jawata.spi.host.BuildScope> received = new CopyOnWriteArrayList<>();

        @Override
        public String language() {
            return "standin";
        }

        @Override
        public org.jawata.spi.lang.BuildVerdict verdict(org.jawata.spi.lang.ProviderContext context) {
            return (org.jawata.spi.lang.BuildVerdict) Proxy.newProxyInstance(org.jawata.spi.lang.BuildVerdict.class.getClassLoader(),
                new Class<?>[] {org.jawata.spi.lang.BuildVerdict.class}, (proxy, method, args) -> {
                    if (method.getName().equals("owned")) {
                        return org.jawata.spi.host.BuildScope.of("p");
                    }
                    throw new UnsupportedOperationException(method.getName());
                });
        }

        @Override
        public org.jawata.spi.lang.ChangePaths paths(org.jawata.spi.lang.ProviderContext context) {
            return null;
        }

        @Override
        public org.jawata.spi.lang.SymbolAnchors anchors(org.jawata.spi.lang.ProviderContext context) {
            return null;
        }

        @Override
        public java.util.Optional<org.jawata.spi.lang.TestRuntime> tests(org.jawata.spi.lang.ProviderContext context) {
            return java.util.Optional.empty();
        }

        @Override
        public java.util.Optional<org.jawata.spi.lang.LanguageBuild> build(org.jawata.spi.lang.ProviderContext context) {
            return java.util.Optional.of((scope, kind, monitor) -> {
                received.add(scope);
                return Set.copyOf(scope.projects());
            });
        }
    }

    /** The context the reconciler asks the providers under: no reconciler and direct writes, as the tools' tests use. */
    private static final org.jawata.spi.lang.ProviderContext CONTEXT = new org.jawata.spi.lang.ProviderContext() {
        @Override
        public org.jawata.spi.host.Reconciler reconciler() {
            return null;
        }

        @Override
        public org.jawata.spi.host.WorkspaceWrites writes() {
            return org.jawata.spi.host.WorkspaceWrites.DIRECT;
        }
    };

    @Test
    @DisplayName("a stand-in's own build receives its project, and the host's rebuild is never asked for that project")
    void aStandInsOwnBuildReceivesItsProjectAndTheHostDoesNot() throws Exception {
        RecordingHost host = new RecordingHost();
        StandIn standIn = new StandIn();

        new LanguageAwareReconciler(host, () -> List.of(standIn), () -> CONTEXT)
            .rebuild(org.jawata.spi.host.BuildScope.of("p"), org.jawata.spi.host.BuildKind.FULL, null);

        assertEquals(List.of(org.jawata.spi.host.BuildScope.of("p")), standIn.received, "the stand-in's own build got its project");
        assertEquals(List.of(), host.projectsAsked(), "the host was asked for no project of the stand-in");
    }

    @Test
    @DisplayName("a mixed scope splits by owner: the stand-in builds its project, the host the rest, and the answer is the union")
    void aMixedScopeSplitsByOwnerAndAnswersTheUnionOfTheBuiltNames() throws Exception {
        RecordingHost host = new RecordingHost();
        StandIn standIn = new StandIn();

        Set<String> answer = new LanguageAwareReconciler(host, () -> List.of(new JavaProvider(), standIn), () -> CONTEXT)
            .rebuild(org.jawata.spi.host.BuildScope.of("java1", "p"), org.jawata.spi.host.BuildKind.FULL, null);

        assertEquals(List.of(org.jawata.spi.host.BuildScope.of("p")), standIn.received, "the stand-in built its own project");
        assertEquals(List.of("java1"), host.projectsAsked(), "the host built the project no own build took");
        assertEquals(Set.of("java1", "p"), answer, "the answer is the union of both answers");
    }

    @Test
    @DisplayName("with no own build the host receives the very same scope, kind and monitor, a null scope included")
    void aScopeNoOwnBuildTakesGoesToTheHostUnchanged() throws Exception {
        RecordingHost host = new RecordingHost();
        LanguageAwareReconciler reconciler = new LanguageAwareReconciler(host, () -> List.of(new JavaProvider()), () -> CONTEXT);
        org.jawata.spi.host.BuildScope scope = org.jawata.spi.host.BuildScope.of("java1");
        org.eclipse.core.runtime.NullProgressMonitor monitor = new org.eclipse.core.runtime.NullProgressMonitor();

        reconciler.rebuild(scope, org.jawata.spi.host.BuildKind.FULL, monitor);
        reconciler.rebuild(null, org.jawata.spi.host.BuildKind.FULL, null);

        assertEquals(2, host.scopes.size());
        org.junit.jupiter.api.Assertions.assertSame(scope, host.scopes.get(0), "the same scope object");
        org.junit.jupiter.api.Assertions.assertSame(monitor, host.monitors.get(0), "the same monitor");
        org.junit.jupiter.api.Assertions.assertNull(host.scopes.get(1), "a null scope is forwarded as null");
        assertEquals(List.of(org.jawata.spi.host.BuildKind.FULL, org.jawata.spi.host.BuildKind.FULL), host.kinds);
    }

    /**
     * A language that is also a {@link BeforeBuild}: each call of beforeBuild appends "name:scope:hostRebuildsSoFar" to the shared log,
     * and any other question of the provider is one nobody asks of it in these tests.
     */
    private static LanguageProvider preparing(String name, List<String> log, RecordingHost host) {
        return (LanguageProvider) Proxy.newProxyInstance(BeforeBuild.class.getClassLoader(),
            new Class<?>[] {LanguageProvider.class, BeforeBuild.class}, (proxy, method, args) -> {
                if (method.getName().equals("beforeBuild")) {
                    log.add(name + ":" + args[0] + ":" + host.scopes.size());
                    return null;
                }
                throw new UnsupportedOperationException(method.getName());
            });
    }

    @Test
    @DisplayName("a provider that is a BeforeBuild is called once with the rebuild's scope, before the host's rebuild")
    void aBeforeBuildProviderIsCalledOnceWithTheScopeAheadOfTheHost() throws Exception {
        RecordingHost host = new RecordingHost();
        List<String> log = new CopyOnWriteArrayList<>();
        org.jawata.spi.host.BuildScope scope = org.jawata.spi.host.BuildScope.of("java1");

        new LanguageAwareReconciler(host, () -> List.of(preparing("a", log, host))).rebuild(scope, org.jawata.spi.host.BuildKind.FULL, null);

        assertEquals(List.of("a:" + scope + ":0"), log, "called once, with the scope given, when the host had been asked for no rebuild");
        assertEquals(1, host.scopes.size(), "the rebuild still reached the host");
    }

    @Test
    @DisplayName("a provider that is not a BeforeBuild is not asked, and the rebuild still reaches the host")
    void aProviderThatIsNoBeforeBuildIsNotAskedAndTheHostRebuilds() throws Exception {
        RecordingHost host = new RecordingHost();
        org.jawata.spi.host.BuildScope scope = org.jawata.spi.host.BuildScope.of("java1");

        new LanguageAwareReconciler(host, () -> List.of(declaring(".x"))).rebuild(scope, org.jawata.spi.host.BuildKind.FULL, null);

        assertEquals(List.of(scope), host.scopes, "the host received the rebuild; the provider answered nothing, or it would have thrown");
    }

    @Test
    @DisplayName("two BeforeBuild providers are both called, in the order they are listed")
    void twoBeforeBuildProvidersAreCalledInListOrder() throws Exception {
        RecordingHost host = new RecordingHost();
        List<String> log = new CopyOnWriteArrayList<>();
        org.jawata.spi.host.BuildScope scope = org.jawata.spi.host.BuildScope.of("java1");

        new LanguageAwareReconciler(host, () -> List.of(preparing("first", log, host), declaring(".x"), preparing("second", log, host)))
            .rebuild(scope, org.jawata.spi.host.BuildKind.FULL, null);

        assertEquals(List.of("first:" + scope + ":0", "second:" + scope + ":0"), log);
    }
}
