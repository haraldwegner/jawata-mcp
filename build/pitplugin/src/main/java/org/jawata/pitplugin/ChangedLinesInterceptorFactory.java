package org.jawata.pitplugin;

import org.pitest.mutationtest.build.InterceptorParameters;
import org.pitest.mutationtest.build.MutationInterceptor;
import org.pitest.mutationtest.build.MutationInterceptorFactory;
import org.pitest.plugin.Feature;

/**
 * Registers {@link ChangedLinesInterceptor} with PIT (by the service file META-INF/services/org.pitest.mutationtest.build.MutationInterceptorFactory).
 * The feature is on by default, so the engine passes no feature switch; the interceptor itself does nothing unless the system property
 * jawata.pit.changedLines names a file.
 */
public final class ChangedLinesInterceptorFactory implements MutationInterceptorFactory {

    @Override
    public Feature provides() {
        return Feature.named("JAWATACHANGEDLINES").withOnByDefault(true)
            .withDescription("Keep only the mutants on the lines the git diff changed, when the engine names the changed lines");
    }

    @Override
    public String description() {
        return "jawata changed-lines mutant filter";
    }

    @Override
    public MutationInterceptor createInterceptor(InterceptorParameters params) {
        return new ChangedLinesInterceptor(System.getProperty(ChangedLinesInterceptor.PROPERTY));
    }
}
