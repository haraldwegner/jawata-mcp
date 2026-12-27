package org.jawata.mcp.runtime;

import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.eclipse.jdt.core.IJavaProject;
import org.eclipse.jdt.core.JavaCore;
import org.jawata.core.JavaRuntimes;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * The Java runtimes an editor declares under {@code jawataJava.runtimes} in its configuration (Sprint 28l, S10c fix round 2). They are
 * for the child JVMs the engine starts (test runs, mutation runs, debug launches) and are not set as a project's compile-time JRE: no
 * engine code sets that.
 *
 * <p>A project's runtime is the entry named {@code JavaSE-} followed by the project's compiler compliance, else the entry marked
 * default, else none.</p>
 */
public final class EditorRuntimes implements JavaRuntimes {

    /** One declared runtime: its name, its home and whether it is the default. */
    private record Entry(String name, Path home, boolean isDefault) {
    }

    private static volatile List<Entry> declared = List.of();

    private EditorRuntimes() {
    }

    /**
     * Replaces the declared runtimes with those of the {@code settings} node of a configuration notification. An entry with a blank name
     * or path, or whose path holds neither {@code bin/java} nor {@code bin/java.exe}, is dropped; a null, missing or non-object node
     * empties the list.
     *
     * @param settings the {@code settings} node, or null
     */
    public static void apply(JsonNode settings) {
        JsonNode list = null;
        if (settings != null && settings.isObject()) {
            JsonNode flat = settings.get("jawataJava.runtimes");
            JsonNode nested = settings.get("jawataJava");
            list = flat != null ? flat : nested == null ? null : nested.get("runtimes");
        }
        List<Entry> kept = new ArrayList<>();
        if (list != null && list.isArray()) {
            for (JsonNode item : list) {
                Entry entry = usable(item);
                if (entry != null) {
                    kept.add(entry);
                }
            }
        }
        declared = List.copyOf(kept);
    }

    /** The entry an item of the list describes, or null when its name or path is blank or its path holds no java binary. */
    private static Entry usable(JsonNode item) {
        String name = item.path("name").asText("").trim();
        String path = item.path("path").asText("").trim();
        if (name.isEmpty() || path.isEmpty()) {
            return null;
        }
        try {
            Path home = Path.of(path);
            boolean hasJava = Files.isRegularFile(home.resolve("bin").resolve("java"))
                || Files.isRegularFile(home.resolve("bin").resolve("java.exe"));
            return hasJava ? new Entry(name, home, item.path("default").asBoolean(false)) : null;
        } catch (InvalidPathException notAPath) {
            return null;
        }
    }

    /** The declared runtime for the project, by name then by default; null when none applies. */
    private static Path declaredFor(IJavaProject project) {
        String compliance = project.getOption(JavaCore.COMPILER_COMPLIANCE, true);
        List<Entry> entries = declared;
        if (compliance != null) {
            for (Entry entry : entries) {
                if (entry.name().equals("JavaSE-" + compliance)) {
                    return entry.home();
                }
            }
        }
        for (Entry entry : entries) {
            if (entry.isDefault()) {
                return entry.home();
            }
        }
        return null;
    }

    /**
     * The runtime for a project: the declared entry named after its compiler compliance, else the default entry, else null.
     *
     * @param project the project asking
     * @return the runtime's home directory, or null when the editor declares none for it
     */
    @Override
    public Path jreFor(IJavaProject project) {
        return declaredFor(project);
    }

    /**
     * The editor's runtimes first, then the fallback's answer.
     *
     * @param fallback the host's runtimes, or null
     * @return a runtimes object answering the editor's runtime, else the fallback's, else null
     */
    public static JavaRuntimes over(JavaRuntimes fallback) {
        return project -> {
            Path own = declaredFor(project);
            if (own != null) {
                return own;
            }
            return fallback == null ? null : fallback.jreFor(project);
        };
    }
}
