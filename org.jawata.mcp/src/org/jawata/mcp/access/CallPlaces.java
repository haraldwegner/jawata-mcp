package org.jawata.mcp.access;

import java.nio.file.Path;
import java.util.List;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * The public door to the absolute places a tool call names, and the form in which two places are compared. The reader of the keys stays {@link ToolPaths}, the one place that knows
 * which arguments are paths; this class holds no key list of its own and answers only what that reader answers.
 */
public final class CallPlaces {

    private CallPlaces() {
    }

    /**
     * The absolute places the call names, as {@link ToolPaths#absolutePlacesOf} reads them; a relative path names no place and is left out.
     *
     * @param arguments the call's arguments, or null
     * @return the absolute places, empty when the call names none
     */
    public static List<Path> absolute(JsonNode arguments) {
        return ToolPaths.absolutePlacesOf(arguments);
    }

    /**
     * A claimed path or a written file in the one form they are compared in: absolute, with {@code .} and {@code ..} removed, its links resolved
     * as far as the path exists, and forward slashes. Without it the v4.6.29 CI run refused, on Windows, a write inside the claim because the
     * written file carried a drive letter the claim did not, and committed, on macOS and Windows, a file another hire held because git names the
     * repository by its resolved path ({@code /private/var} for {@code /var} on macOS). A {@code sprint:} claim is no path and stays as it is.
     */
    public static String comparable(String path) {
        if (path == null || path.startsWith("sprint:")) {
            return path;
        }
        try {
            java.nio.file.Path absolute = java.nio.file.Path.of(path.strip()).toAbsolutePath().normalize();
            java.nio.file.Path existing = absolute;
            while (existing != null && !java.nio.file.Files.exists(existing)) {
                existing = existing.getParent();
            }
            java.nio.file.Path resolved = existing == null ? absolute : existing.toRealPath().resolve(existing.relativize(absolute)).normalize();
            return resolved.toString().replace('\\', '/');
        } catch (java.nio.file.InvalidPathException | java.io.IOException | SecurityException unreadable) {
            return path.strip().replace('\\', '/');
        }
    }
}
