package org.jawata.mcp.java;

import java.io.File;
import java.io.PrintWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import java.util.zip.ZipFile;

import org.eclipse.core.resources.IFolder;
import org.eclipse.core.resources.IProject;
import org.eclipse.core.resources.IResource;
import org.eclipse.core.resources.ResourcesPlugin;
import org.eclipse.core.runtime.CoreException;
import org.eclipse.core.runtime.IPath;
import org.eclipse.jdt.core.IClasspathEntry;
import org.eclipse.jdt.core.IJavaProject;
import org.eclipse.jdt.core.JavaCore;
import org.eclipse.jdt.core.compiler.batch.BatchCompiler;
import org.jawata.mcp.engine.SettingKeys;
import org.jawata.spi.host.BuildScope;

/**
 * Runs a project's annotation processors before the host builds the project, so that a class a processor generates
 * resolves in the build (Sprint 28l, S10c fix mcp 3). The pass runs only when the setting {@code jawata.annotation.processing}
 * is true and the project has a processor on its classpath. The processors run through the batch compiler's processing-only
 * mode; the generated sources go to a source folder of the project, which the pass adds to the project's classpath when missing.
 */
public final class AnnotationProcessingPass {

    /** The project folder the generated sources are written into; it is a source folder of the project. */
    static final String GENERATED_FOLDER = ".apt_generated";

    private static final String PROCESSOR_SERVICE = "META-INF/services/javax.annotation.processing.Processor";

    private AnnotationProcessingPass() {
    }

    /**
     * Runs the annotation processors of each project the scope names, when the setting is on and the project has a processor.
     *
     * @param scope the projects the host builds
     * @throws CoreException when the workspace cannot be read or the project's classpath cannot be written
     */
    public static void runFor(BuildScope scope) throws CoreException {
        if (!SettingKeys.ANNOTATION_PROCESSING.flag()) {
            return;
        }
        for (String name : scope.projects()) {
            IProject project = ResourcesPlugin.getWorkspace().getRoot().getProject(name);
            if (!project.isOpen()) {
                continue;
            }
            IJavaProject java = JavaCore.create(project);
            List<String> classpath = absoluteClasspath(java);
            if (!hasProcessor(classpath)) {
                continue;
            }
            IFolder generated = ensureGeneratedFolder(project, java);
            process(java, generated, classpath);
            generated.refreshLocal(IResource.DEPTH_INFINITE, null);
        }
    }

    /** The project's resolved classpath as absolute paths: libraries as they are, source and project entries as workspace locations. */
    static List<String> absoluteClasspath(IJavaProject java) throws CoreException {
        List<String> entries = new ArrayList<>();
        for (IClasspathEntry entry : java.getResolvedClasspath(true)) {
            IPath path = entry.getPath();
            if (entry.getEntryKind() == IClasspathEntry.CPE_LIBRARY) {
                entries.add(path.toOSString());
            } else {
                IResource member = ResourcesPlugin.getWorkspace().getRoot().findMember(path);
                if (member != null && member.getLocation() != null) {
                    entries.add(member.getLocation().toOSString());
                }
            }
        }
        return entries;
    }

    /** Whether any folder or jar on the classpath carries a processor service entry. */
    static boolean hasProcessor(List<String> classpath) {
        for (String entry : classpath) {
            File file = new File(entry);
            if (file.isDirectory()) {
                if (Files.exists(file.toPath().resolve(PROCESSOR_SERVICE))) {
                    return true;
                }
            } else if (file.isFile() && entry.endsWith(".jar") && jarHasProcessor(file)) {
                return true;
            }
        }
        return false;
    }

    private static boolean jarHasProcessor(File jar) {
        try (ZipFile zip = new ZipFile(jar)) {
            return zip.getEntry(PROCESSOR_SERVICE) != null;
        } catch (java.io.IOException e) {
            return false;
        }
    }

    /** The generated folder of the project, created when missing and added to the project's classpath as a source entry. */
    static IFolder ensureGeneratedFolder(IProject project, IJavaProject java) throws CoreException {
        IFolder folder = project.getFolder(GENERATED_FOLDER);
        if (!folder.exists()) {
            folder.create(true, true, null);
        }
        List<IClasspathEntry> raw = new ArrayList<>(Arrays.asList(java.getRawClasspath()));
        boolean present = raw.stream().anyMatch(e -> e.getEntryKind() == IClasspathEntry.CPE_SOURCE
            && e.getPath().equals(folder.getFullPath()));
        if (!present) {
            raw.add(JavaCore.newSourceEntry(folder.getFullPath()));
            java.setRawClasspath(raw.toArray(new IClasspathEntry[0]), null);
        }
        return folder;
    }

    /** Runs the batch compiler in processing-only mode over the project's sources, writing generated sources into the folder. */
    private static void process(IJavaProject java, IFolder generated, List<String> classpath) throws CoreException {
        String cp = String.join(File.pathSeparator, classpath);
        List<String> args = new ArrayList<>(List.of("-proc:only", "-nowarn", "-d", "none",
            "-s", generated.getLocation().toOSString(), "-processorpath", cp, "-cp", cp));
        for (IClasspathEntry entry : java.getRawClasspath()) {
            if (entry.getEntryKind() == IClasspathEntry.CPE_SOURCE && !entry.getPath().equals(generated.getFullPath())) {
                IResource folder = ResourcesPlugin.getWorkspace().getRoot().findMember(entry.getPath());
                if (folder != null && folder.getLocation() != null) {
                    args.addAll(javaFiles(folder.getLocation().toFile().toPath()));
                }
            }
        }
        PrintWriter out = new PrintWriter(System.out, true);
        PrintWriter err = new PrintWriter(System.err, true);
        BatchCompiler.compile(args.toArray(new String[0]), out, err, null);
    }

    private static List<String> javaFiles(Path root) {
        if (!Files.isDirectory(root)) {
            return List.of();
        }
        try (Stream<Path> walk = Files.walk(root)) {
            return walk.filter(p -> p.toString().endsWith(".java")).map(Path::toString).collect(Collectors.toList());
        } catch (java.io.IOException e) {
            return List.of();
        }
    }
}
