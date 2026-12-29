package org.jawata.mcp.engine;

import org.eclipse.core.runtime.CoreException;
import org.jawata.spi.host.BuildScope;

/**
 * A language provider that must do work before the host builds its projects (Java: annotation processing) implements this. The
 * reconciler calls it, for every provider that implements it, at the start of each rebuild, before anything is built. It names no Java
 * or platform type besides the scope and the exception of the build call itself.
 */
public interface BeforeBuild {

    /** Does the provider's work ahead of the build of {@code scope}; the scope may be null when the host is asked to build everything. */
    void beforeBuild(BuildScope scope) throws CoreException;
}
