package org.jawata.mcp.engine;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Supplier;

import org.eclipse.core.runtime.CoreException;
import org.eclipse.core.runtime.IProgressMonitor;
import org.jawata.spi.host.BuildKind;
import org.jawata.spi.host.BuildScope;
import org.jawata.spi.host.Reconciler;
import org.jawata.spi.host.SyncReport;
import org.jawata.spi.lang.LanguageProvider;

/**
 * Sprint 28h S14 (D15): the host's reconciler, handed the source suffixes of the languages the engine serves at the moment of every
 * call. The per-call disk-sync scan used to look for {@code .java} only, written in the scan itself, so a language other than Java had
 * no channel by which a change on disk reached it; now each bound language names the suffixes of its own files
 * ({@link LanguageProvider#sourceExtensions()}) and the scan looks for those and nothing else. The providers are asked on every call,
 * because a language may bind after the engine starts and leave again; with none bound the scan has no suffix, and so no file.
 */
public final class LanguageAwareReconciler implements Reconciler {

    private final Reconciler host;
    private final Supplier<List<LanguageProvider>> languages;
    /** The context the providers are asked under, read at each call; null when the reconciler has none (every project goes to the host). */
    private final Supplier<org.jawata.spi.lang.ProviderContext> context;

    /** A reconciler with no context: every project goes to the host, as before 35a M4. */
    public LanguageAwareReconciler(Reconciler host, Supplier<List<LanguageProvider>> languages) {
        this(host, languages, null);
    }

    public LanguageAwareReconciler(Reconciler host, Supplier<List<LanguageProvider>> languages,
            Supplier<org.jawata.spi.lang.ProviderContext> context) {
        this.host = host;
        this.languages = languages;
        this.context = context;
    }

    /** The union of what every language bound now declares for its source files. */
    Set<String> sourceExtensions() {
        Set<String> union = new HashSet<>();
        for (LanguageProvider language : languages.get()) {
            union.addAll(language.sourceExtensions());
        }
        return Set.copyOf(union);
    }

    @Override
    public SyncReport syncBeforeCall() throws CoreException {
        return host.syncBeforeCall(sourceExtensions());
    }

    @Override
    public SyncReport syncBeforeCall(Set<String> sourceExtensions) throws CoreException {
        return host.syncBeforeCall(sourceExtensions);
    }

    /**
     * Splits the scope by owner (35a M4): each provider whose own build is present builds the scope's projects that its verdict owns, and
     * the host builds the rest. With no context, no scope, or no provider holding a build of its own, the call goes to the host unchanged.
     */
    @Override
    public Set<String> rebuild(BuildScope scope, BuildKind kind, IProgressMonitor monitor) throws CoreException {
        for (LanguageProvider provider : languages.get()) {
            if (provider instanceof BeforeBuild before) {
                before.beforeBuild(scope);
            }
        }
        if (context == null || scope == null) {
            return host.rebuild(scope, kind, monitor);
        }
        org.jawata.spi.lang.ProviderContext ctx = context.get();
        if (languages.get().stream().noneMatch(provider -> provider.build(ctx).isPresent())) {
            return host.rebuild(scope, kind, monitor);
        }
        java.util.List<String> remaining = new java.util.ArrayList<>(scope.projects());
        Set<String> built = new HashSet<>();
        for (LanguageProvider provider : languages.get()) {
            java.util.Optional<org.jawata.spi.lang.LanguageBuild> own = provider.build(ctx);
            if (own.isEmpty()) {
                continue;
            }
            org.jawata.spi.lang.BuildVerdict verdict = provider.verdict(ctx);
            if (verdict == null) {
                continue;
            }
            Set<String> owned = new HashSet<>(verdict.owned().projects());
            java.util.List<String> mine = remaining.stream().filter(owned::contains).toList();
            if (mine.isEmpty()) {
                continue;
            }
            remaining.removeAll(mine);
            built.addAll(own.get().build(new BuildScope(mine), kind, monitor));
        }
        if (!remaining.isEmpty()) {
            built.addAll(host.rebuild(new BuildScope(remaining), kind, monitor));
        }
        return built;
    }
}
