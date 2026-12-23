package org.jawata.spi.lang;

import java.util.Set;

import org.eclipse.core.runtime.CoreException;
import org.eclipse.core.runtime.IProgressMonitor;
import org.jawata.spi.host.BuildKind;
import org.jawata.spi.host.BuildScope;

/**
 * A language's own build of the projects it owns (35a M4): the host hands the names of its projects here instead of building them
 * itself. The contract is that of {@link org.jawata.spi.host.Reconciler#rebuild}: it answers the names it built, and a name it does not
 * hold, or whose build failed, is left out.
 */
public interface LanguageBuild {

    /**
     * Builds the projects of this language that the scope names.
     *
     * @return the names it built; a name it does not hold, or whose build failed, is left out
     * @throws CoreException when the build cannot run at all
     */
    Set<String> build(BuildScope scope, BuildKind kind, IProgressMonitor monitor) throws CoreException;
}
