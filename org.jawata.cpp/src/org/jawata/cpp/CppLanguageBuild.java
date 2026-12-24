package org.jawata.cpp;

import java.util.Set;
import java.util.stream.Collectors;

import org.eclipse.core.runtime.CoreException;
import org.eclipse.core.runtime.IProgressMonitor;
import org.jawata.spi.host.BuildKind;
import org.jawata.spi.host.BuildScope;
import org.jawata.spi.lang.LanguageBuild;
import org.jawata.spi.lang.LoadedWorkspace.ProjectInfo;

/**
 * C++'s own build (35a M10b): runs nothing and writes nothing. The compile check is clangd's, read afterwards by the verdict, so the
 * build answers the names of the scope's projects that this provider's workspace holds; a name no loaded project has is left out.
 */
final class CppLanguageBuild implements LanguageBuild {

    private final CppWorkspace workspace;

    CppLanguageBuild(CppWorkspace workspace) {
        this.workspace = workspace;
    }

    @Override
    public Set<String> build(BuildScope scope, BuildKind kind, IProgressMonitor monitor) throws CoreException {
        Set<String> loaded = workspace.projects().stream().map(ProjectInfo::buildName).collect(Collectors.toSet());
        return scope.projects().stream().filter(loaded::contains).collect(Collectors.toSet());
    }
}
