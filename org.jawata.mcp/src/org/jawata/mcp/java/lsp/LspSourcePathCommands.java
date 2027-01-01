package org.jawata.mcp.java.lsp;

import java.io.File;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import org.eclipse.core.resources.IContainer;
import org.eclipse.core.resources.IFolder;
import org.eclipse.core.resources.IProject;
import org.eclipse.core.resources.IResource;
import org.eclipse.core.resources.ResourcesPlugin;
import org.eclipse.core.runtime.IPath;
import org.eclipse.core.runtime.NullProgressMonitor;
import org.eclipse.jdt.core.IClasspathEntry;
import org.eclipse.jdt.core.IJavaProject;
import org.eclipse.jdt.core.JavaCore;
import org.jawata.core.IJdtService;
import org.jawata.core.LoadedProject;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * S10c row 2: the four source-path commands that Red Hat's Java language server sends to the editor, served by the engine under
 * its own ids. {@code jawata.project.updateSourceAttachment} sets or removes the source attachment of a library on the raw classpath;
 * {@code jawata.project.addToSourcePath} and {@code jawata.project.removeFromSourcePath} add and remove a source folder of the raw
 * classpath; {@code jawata.project.listSourcePaths} lists the source folders and the libraries with their attachments. Each takes an
 * argument object with {@code projectPath}, and answers a map with {@code ok} true and its data, or {@code ok} false and a message.
 * The project of a {@code projectPath} is the loaded project that owns it. A source entry's output is its own output folder, or the
 * project's default output folder when it has none; it is null only when the project has no output location.
 */
final class LspSourcePathCommands {

    /** The engine's Java model at each ask; it may answer null while no model is loaded. */
    private final Supplier<IJdtService> engine;

    /** @param engine the engine's Java model at each ask; it may answer null while no model is loaded */
    LspSourcePathCommands(Supplier<IJdtService> engine) {
        this.engine = engine;
    }

    /** The command ids this table serves, in the order the editor lists them. */
    List<String> names() {
        return List.of("jawata.project.updateSourceAttachment", "jawata.project.addToSourcePath",
            "jawata.project.removeFromSourcePath", "jawata.project.listSourcePaths");
    }

    /** Whether the table serves the command id. */
    boolean serves(String command) {
        return names().contains(command);
    }

    /** Runs the command with its argument object and answers its map; no argument is thrown to the caller. */
    Map<String, Object> run(String command, JsonNode argument) {
        if (!serves(command)) {
            return refuse("unknown command " + command);
        }
        String projectPath = argument.path("projectPath").asText("");
        LoadedProject owner = ownerOf(projectPath);
        IJavaProject project = owner == null ? null : owner.javaProject();
        if (project == null) {
            return refuse("no loaded project contains " + projectPath);
        }
        try {
            if (command.equals("jawata.project.updateSourceAttachment")) {
                return updateSourceAttachment(project, argument);
            }
            if (command.equals("jawata.project.addToSourcePath")) {
                return addToSourcePath(project, owner.projectRoot(), argument.path("folderPath").asText(""));
            }
            if (command.equals("jawata.project.removeFromSourcePath")) {
                return removeFromSourcePath(project, argument.path("folderPath").asText(""));
            }
            return listSourcePaths(project);
        } catch (Exception e) {
            return refuse(String.valueOf(e.getMessage()));
        }
    }

    /** Sets or removes the source attachment of one library entry of the raw classpath. */
    private static Map<String, Object> updateSourceAttachment(IJavaProject project, JsonNode argument) throws Exception {
        String libraryPath = argument.path("libraryPath").asText("");
        JsonNode sourceNode = argument.path("sourcePath");
        String sourcePath = sourceNode.isMissingNode() || sourceNode.isNull() ? null : sourceNode.asText();
        IClasspathEntry[] raw = project.getRawClasspath();
        int index = indexOfLibrary(raw, libraryPath);
        if (index < 0) {
            return refuse("library is not on the classpath: " + libraryPath);
        }
        if (sourcePath != null && !new File(sourcePath).exists()) {
            return refuse("source path does not exist: " + sourcePath);
        }
        IClasspathEntry old = raw[index];
        IPath attachment = sourcePath == null ? null : IPath.fromOSString(sourcePath);
        IClasspathEntry replaced = JavaCore.newLibraryEntry(old.getPath(), attachment, old.getSourceAttachmentRootPath(),
            old.getAccessRules(), old.getExtraAttributes(), old.isExported());
        raw[index] = replaced;
        project.setRawClasspath(raw, null);
        Map<String, Object> answer = ok();
        answer.put("libraryPath", libraryPath);
        answer.put("sourcePath", sourcePath);
        return answer;
    }

    /** Adds a folder inside the project root as a source entry of the raw classpath, through a linked folder when the folder is not in the project. */
    private static Map<String, Object> addToSourcePath(IJavaProject project, Path projectRoot, String folderPath) throws Exception {
        Path folder = realOrAbsolute(Paths.get(folderPath));
        if (!folder.startsWith(realOrAbsolute(projectRoot))) {
            return refuse("folder is outside the project: " + folderPath);
        }
        if (!new File(folderPath).isDirectory()) {
            return refuse("folder does not exist: " + folderPath);
        }
        IClasspathEntry[] raw = project.getRawClasspath();
        if (sourceEntryAt(raw, folder) >= 0) {
            return refuse("folder is already a source entry: " + folderPath);
        }
        IPath entryPath = containerPath(project.getProject(), projectRoot, folder);
        List<IClasspathEntry> entries = new ArrayList<>(List.of(raw));
        entries.add(JavaCore.newSourceEntry(entryPath));
        project.setRawClasspath(entries.toArray(new IClasspathEntry[0]), null);
        return ok();
    }

    /** Removes one source entry of the raw classpath, the folder named. */
    private static Map<String, Object> removeFromSourcePath(IJavaProject project, String folderPath) throws Exception {
        Path folder = realOrAbsolute(Paths.get(folderPath));
        IClasspathEntry[] raw = project.getRawClasspath();
        int index = sourceEntryAt(raw, folder);
        if (index < 0) {
            return refuse("folder is not a source entry: " + folderPath);
        }
        List<IClasspathEntry> entries = new ArrayList<>(List.of(raw));
        entries.remove(index);
        project.setRawClasspath(entries.toArray(new IClasspathEntry[0]), null);
        return ok();
    }

    /** Lists the source entries (folder and output) and the library entries (path and attachment) of the raw classpath; an output is the entry's own, or the project's default output folder when the entry has none. */
    private static Map<String, Object> listSourcePaths(IJavaProject project) throws Exception {
        List<Map<String, Object>> sources = new ArrayList<>();
        List<Map<String, Object>> libraries = new ArrayList<>();
        for (IClasspathEntry entry : project.getRawClasspath()) {
            if (entry.getEntryKind() == IClasspathEntry.CPE_SOURCE) {
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("path", absolute(project.getProject(), entry.getPath()));
                IPath output = entry.getOutputLocation() != null ? entry.getOutputLocation() : project.getOutputLocation();
                row.put("output", output == null ? null : absolute(project.getProject(), output));
                sources.add(row);
            } else if (entry.getEntryKind() == IClasspathEntry.CPE_LIBRARY) {
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("path", entry.getPath().toOSString());
                row.put("sourceAttachment", entry.getSourceAttachmentPath() == null ? null
                    : entry.getSourceAttachmentPath().toOSString());
                libraries.add(row);
            }
        }
        Map<String, Object> answer = ok();
        answer.put("sourcePaths", sources);
        answer.put("libraries", libraries);
        return answer;
    }

    /** The loaded project that owns the path, or null when the model or the owner is missing. */
    private LoadedProject ownerOf(String projectPath) {
        IJdtService model = engine.get();
        if (model == null || projectPath.isEmpty()) {
            return null;
        }
        Path wanted = Path.of(projectPath).toAbsolutePath().normalize();
        return LoadedProject.owning(model.allProjects(), wanted);
    }

    /** The index of the library entry whose path is the library, or -1. */
    private static int indexOfLibrary(IClasspathEntry[] raw, String libraryPath) {
        for (int i = 0; i < raw.length; i++) {
            if (raw[i].getEntryKind() == IClasspathEntry.CPE_LIBRARY && raw[i].getPath().toOSString().equals(libraryPath)) {
                return i;
            }
        }
        return -1;
    }

    /** The index of the raw source entry whose folder, resolved in the workspace, is the folder; or -1 when none is. */
    private static int sourceEntryAt(IClasspathEntry[] raw, Path folder) {
        for (int i = 0; i < raw.length; i++) {
            Path entry = resolved(raw[i].getPath());
            if (raw[i].getEntryKind() == IClasspathEntry.CPE_SOURCE && entry != null && folder.equals(realOrAbsolute(entry))) {
                return i;
            }
        }
        return -1;
    }

    /** The real path of a folder that exists (links resolved), or its absolute normal path when it does not. */
    private static Path realOrAbsolute(Path path) {
        try {
            return path.toRealPath();
        } catch (java.io.IOException e) {
            return path.toAbsolutePath().normalize();
        }
    }

    /** The absolute folder a workspace path resolves to, or null when no resource of the workspace is there. */
    private static Path resolved(IPath path) {
        IResource resource = ResourcesPlugin.getWorkspace().getRoot().findMember(path);
        if (resource == null || resource.getLocation() == null) {
            return null;
        }
        return resource.getLocation().toFile().toPath().toAbsolutePath().normalize();
    }

    /** The workspace path of a folder under the project root: its own container when it is in this project, else a linked folder named by its path under the root. */
    private static IPath containerPath(IProject project, Path projectRoot, Path folder) throws Exception {
        IContainer existing = ResourcesPlugin.getWorkspace().getRoot()
            .getContainerForLocation(new org.eclipse.core.runtime.Path(folder.toString()));
        if (existing != null && existing.getProject().equals(project)) {
            return existing.getFullPath();
        }
        String name = projectRoot.relativize(folder).toString().replace(File.separatorChar, '-');
        IFolder link = project.getFolder(name);
        if (!link.exists()) {
            link.createLink(folder.toUri(), IResource.ALLOW_MISSING_LOCAL, new NullProgressMonitor());
        }
        return link.getFullPath();
    }

    /** The absolute folder of a workspace path of the project: where its workspace resource lies, or else the project's own folder. */
    private static String absolute(IProject project, IPath path) {
        Path resolved = resolved(path);
        return resolved != null ? resolved.toString() : project.getLocation().append(path.removeFirstSegments(1)).toOSString();
    }

    /** An answer map with ok true. */
    private static Map<String, Object> ok() {
        Map<String, Object> answer = new LinkedHashMap<>();
        answer.put("ok", true);
        return answer;
    }

    /** An answer map with ok false and the reason. */
    private static Map<String, Object> refuse(String message) {
        Map<String, Object> answer = new LinkedHashMap<>();
        answer.put("ok", false);
        answer.put("message", message);
        return answer;
    }
}
