package org.jawata.mcp.java;

import java.nio.file.Path;
import java.util.Optional;

import org.eclipse.core.resources.IFile;
import org.eclipse.jdt.core.ICompilationUnit;
import org.jawata.core.IJdtService;
import org.jawata.spi.lang.ChangePaths;

/**
 * How Java names the files a change touches: through the loaded model's own path formatting (relative or absolute as the
 * headless host is configured, the canonical spelling retried, {@code /} as separator), and a compilation unit as its file.
 */
public final class JavaChangePaths implements ChangePaths {

    private final IJdtService service;

    public JavaChangePaths(IJdtService service) {
        this.service = service;
    }

    @Override
    public String display(Path absolute) {
        return service == null ? absolute.toString() : service.getPathUtils().formatPath(absolute);   // no model: as before E7
    }

    @Override
    public Optional<IFile> fileOf(Object modifiedElement) {
        if (modifiedElement instanceof ICompilationUnit cu && cu.getResource() instanceof IFile file) {
            return Optional.of(file);
        }
        return Optional.empty();
    }

    /**
     * Also anything under the project's build output folder or a source folder's own output folder (28hb-101, M6a). A project whose output
     * folder is the project itself or one of its source folders is not taken for an output folder, since a source file lives there too.
     */
    @Override
    public boolean writtenByABuild(IFile file) {
        if (ChangePaths.super.writtenByABuild(file)) {
            return true;
        }
        org.eclipse.jdt.core.IJavaProject project = org.eclipse.jdt.core.JavaCore.create(file.getProject());
        try {
            org.eclipse.core.runtime.IPath inProject = file.getFullPath();
            if (isUnderAnOutputFolder(project.getOutputLocation(), project, inProject)) {
                return true;
            }
            for (org.eclipse.jdt.core.IClasspathEntry entry : project.getRawClasspath()) {
                if (entry.getOutputLocation() != null && isUnderAnOutputFolder(entry.getOutputLocation(), project, inProject)) {
                    return true;
                }
            }
        } catch (org.eclipse.jdt.core.JavaModelException notAJavaProject) {
            // Not a Java project, or its classpath is unreadable: nothing says this file is a build's.
        }
        return false;
    }

    private static boolean isUnderAnOutputFolder(org.eclipse.core.runtime.IPath output, org.eclipse.jdt.core.IJavaProject project,
                                                  org.eclipse.core.runtime.IPath file) throws org.eclipse.jdt.core.JavaModelException {
        if (output.segmentCount() <= 1 || !output.isPrefixOf(file)) {
            return false;
        }
        for (org.eclipse.jdt.core.IClasspathEntry entry : project.getRawClasspath()) {
            if (entry.getEntryKind() == org.eclipse.jdt.core.IClasspathEntry.CPE_SOURCE && entry.getPath().isPrefixOf(output)) {
                return false;
            }
        }
        return true;
    }
}
