package org.jawata.mcp.java.lsp;

import java.io.File;
import java.io.IOException;
import java.lang.module.ModuleDescriptor;
import java.lang.module.ModuleFinder;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeSet;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.eclipse.core.resources.IResource;
import org.eclipse.core.runtime.CoreException;
import org.eclipse.core.runtime.IPath;
import org.eclipse.jdt.core.IJavaProject;
import org.eclipse.jdt.core.IPackageFragmentRoot;
import org.eclipse.jdt.core.JavaModelException;
import org.jawata.core.IJdtService;
import org.jawata.core.LoadedProject;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * S10c-3: the editor-only command that writes a {@code module-info.java} into the root of a loaded Java project's first
 * source folder, naming the packages that folder holds and the JDK modules its non-static imports need. The command is
 * {@code jawata.project.createModuleInfo}; its argument names a path inside the project. The file is written at once and
 * the source folder is refreshed, so that the workspace model holds it.
 */
final class LspModuleInfoCommand {

    /** The id of the command that creates a module-info.java for the project a path lies in. */
    static final String COMMAND = "jawata.project.createModuleInfo";

    private static final String MODULE_INFO = "module-info.java";

    private static final String BASE = "java.base";

    /** A non-static import line; group 1 is the word static when present, group 2 the imported name, with any trailing star. */
    private static final Pattern IMPORT = Pattern.compile("(?m)^\\s*import\\s+(static\\s+)?([\\w.*]+)\\s*;");

    private final Supplier<IJdtService> engine;

    /**
     * The command over the engine's Java model.
     *
     * @param engine the engine's Java model at each ask; it may answer null while no model is loaded
     */
    LspModuleInfoCommand(Supplier<IJdtService> engine) {
        this.engine = engine;
    }

    /**
     * The ids the command serves.
     *
     * @return the one id, {@link #COMMAND}
     */
    List<String> names() {
        return List.of(COMMAND);
    }

    /**
     * Whether the command serves the id.
     *
     * @param command the id a request names
     * @return true when the id is {@link #COMMAND}
     */
    boolean serves(String command) {
        return names().contains(command);
    }

    /**
     * Writes the module-info.java of the project the path in the argument lies in, and answers what happened. It never throws
     * for a bad argument: a path no loaded project contains, a project without a source folder or without a .java file, and an
     * existing module-info.java each answer a refusal with a message that names what is wrong, and leave the disk untouched.
     *
     * @param command the id the command serves, as {@link #serves(String)} accepts it
     * @param argument the object whose {@code projectPath} is an absolute path of a file or folder inside a loaded project
     * @return on success {@code ok} true with the written file's {@code path} and its {@code content}; on refusal {@code ok}
     *         false with the {@code message}
     */
    Map<String, Object> run(String command, JsonNode argument) {
        if (!serves(command)) {
            throw new IllegalArgumentException("no editor command serves " + command);
        }
        String projectPath = argument.path("projectPath").asText("");
        if (projectPath.isEmpty()) {
            return refused("no projectPath was given");
        }
        Path target;
        try {
            target = Path.of(projectPath);
        } catch (InvalidPathException e) {
            return refused("the projectPath " + projectPath + " is not a path");
        }
        IJavaProject project = projectContaining(target);
        if (project == null) {
            return refused("no loaded project contains the path " + projectPath);
        }
        IPackageFragmentRoot root = firstSourceFolder(project);
        if (root == null) {
            return refused("the project " + project.getElementName() + " has no source folder");
        }
        IResource resource = root.getResource();
        IPath location = resource == null ? null : resource.getLocation();
        if (location == null) {
            return refused("the source folder of the project " + project.getElementName() + " has no location on disk");
        }
        Path folder = Path.of(location.toOSString());
        try {
            List<Path> sources;
            try (Stream<Path> walk = Files.walk(folder)) {
                sources = walk.filter(p -> p.toString().endsWith(".java") && Files.isRegularFile(p)).sorted().toList();
            }
            if (sources.isEmpty()) {
                return refused("the source folder " + folder + " holds no .java file");
            }
            Path existing = folder.resolve(MODULE_INFO);
            if (Files.exists(existing)) {
                return refused("a module-info.java already exists at " + existing + "; it was not changed");
            }
            TreeSet<String> packages = new TreeSet<>();
            TreeSet<String> imports = new TreeSet<>();
            for (Path source : sources) {
                packages.add(packageOf(folder, source));
                Matcher matcher = IMPORT.matcher(Files.readString(source));
                while (matcher.find()) {
                    if (matcher.group(1) == null) {
                        String name = matcher.group(2);
                        imports.add(name.endsWith(".*") ? name.substring(0, name.length() - 2) : name);
                    }
                }
            }
            String name = moduleNameOf(project.getProject().getName());
            if (name.isEmpty()) {
                return refused("the project " + project.getElementName() + " gives no module name");
            }
            StringBuilder text = new StringBuilder("module ").append(name).append(" {\n");
            for (String packageName : packages) {
                if (!packageName.isEmpty()) {
                    text.append("    exports ").append(packageName).append(";\n");
                }
            }
            for (String module : requiredModules(imports)) {
                text.append("    requires ").append(module).append(";\n");
            }
            text.append("}\n");
            Files.writeString(existing, text.toString());
            resource.refreshLocal(IResource.DEPTH_ONE, null);
            Map<String, Object> answer = new LinkedHashMap<>();
            answer.put("ok", true);
            answer.put("path", existing.toString());
            answer.put("content", text.toString());
            return answer;
        } catch (IOException | CoreException e) {
            return refused("could not write the module-info.java of " + folder + ": " + e.getMessage());
        }
    }

    /** The Java project that owns the path in the engine's model, or null when there is no model or no owning project. */
    private IJavaProject projectContaining(Path target) {
        IJdtService model = engine.get();
        if (model == null) {
            return null;
        }
        LoadedProject holding = LoadedProject.owning(model.allProjects(), target.toAbsolutePath().normalize());
        return holding == null ? null : holding.javaProject();
    }

    /** The first source folder of the project, or null when it has none. */
    private static IPackageFragmentRoot firstSourceFolder(IJavaProject project) {
        try {
            for (IPackageFragmentRoot root : project.getPackageFragmentRoots()) {
                if (root.getKind() == IPackageFragmentRoot.K_SOURCE) {
                    return root;
                }
            }
        } catch (JavaModelException e) {
            return null;
        }
        return null;
    }

    /** The dotted package of a .java file under the folder; the empty string for the default package. */
    private static String packageOf(Path folder, Path source) {
        Path directory = source.getParent();
        if (directory == null || directory.equals(folder)) {
            return "";
        }
        return folder.relativize(directory).toString().replace(File.separatorChar, '.');
    }

    /**
     * The module name of a project: its name in lower case with every run of characters that is not a letter or a digit as
     * one dot, the dots at the ends removed, and the prefix m when the first character is a digit.
     */
    static String moduleNameOf(String projectName) {
        String dotted = projectName.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{Nd}]+", ".").replaceAll("^\\.+|\\.+$", "");
        if (!dotted.isEmpty() && Character.isDigit(dotted.charAt(0))) {
            return "m" + dotted;
        }
        return dotted;
    }

    /**
     * The JDK modules, other than java.base, that export a package an import names: the import's own name or any dotted
     * prefix of it, so that a nested-class import still finds its package.
     */
    private static TreeSet<String> requiredModules(TreeSet<String> imports) {
        List<ModuleDescriptor> jdk = ModuleFinder.ofSystem().findAll().stream()
            .map(reference -> reference.descriptor())
            .filter(descriptor -> !BASE.equals(descriptor.name()))
            .toList();
        TreeSet<String> modules = new TreeSet<>();
        for (String name : imports) {
            String[] parts = name.split("\\.");
            for (int count = 1; count <= parts.length; count++) {
                String candidate = String.join(".", Arrays.copyOf(parts, count));
                for (ModuleDescriptor descriptor : jdk) {
                    if (descriptor.exports().stream().anyMatch(e -> !e.isQualified() && e.source().equals(candidate))) {
                        modules.add(descriptor.name());
                    }
                }
            }
        }
        return modules;
    }

    /** A refusal: {@code ok} false with the message that names what is wrong. */
    private static Map<String, Object> refused(String message) {
        Map<String, Object> answer = new LinkedHashMap<>();
        answer.put("ok", false);
        answer.put("message", message);
        return answer;
    }
}
