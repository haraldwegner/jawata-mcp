package org.jawata.cpp;

import java.net.URI;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.fasterxml.jackson.databind.JsonNode;

/** The direct includes recorded per file, from clangd's documentLink answers. */
final class IncludeGraph {

    private final Map<Path, List<Path>> edges = new HashMap<>();

    IncludeGraph() {
    }

    /** The paths of the file targets of a documentLink answer, decoded, in the order given, each once. */
    static List<Path> directIncludes(JsonNode documentLinkResult) {
        if (documentLinkResult == null || !documentLinkResult.isArray()) {
            return List.of();
        }
        LinkedHashSet<Path> includes = new LinkedHashSet<>();
        for (JsonNode element : documentLinkResult) {
            if (element == null || !element.isObject()) {
                continue;
            }
            JsonNode target = element.get("target");
            if (target == null || !target.isTextual() || !target.asText().startsWith("file:")) {
                continue;
            }
            try {
                includes.add(Path.of(URI.create(target.asText())).normalize());
            } catch (IllegalArgumentException e) {
                // a target that is not a usable file URI is skipped like any other non-file target
            }
        }
        return new ArrayList<>(includes);
    }

    /** Sets the direct includes of a file, replacing what was recorded for it. */
    void record(Path file, List<Path> includes) {
        edges.put(file.toAbsolutePath().normalize(), List.copyOf(includes));
    }

    /** Whether an edge was recorded for a file, whatever its includes were. */
    boolean knows(Path file) {
        return edges.containsKey(file.toAbsolutePath().normalize());
    }

    /**
     * The units, in their order, that are changed, that reach a changed file through the recorded
     * edges, or that were never recorded.
     */
    Set<Path> affected(Collection<Path> changed, Collection<Path> units) {
        Set<Path> changedFiles = new HashSet<>();
        for (Path path : changed) {
            changedFiles.add(path.toAbsolutePath().normalize());
        }
        LinkedHashSet<Path> result = new LinkedHashSet<>();
        for (Path unit : units) {
            Path normal = unit.toAbsolutePath().normalize();
            if (changedFiles.contains(normal) || !edges.containsKey(normal) || reaches(normal, changedFiles)) {
                result.add(unit);
            }
        }
        return result;
    }

    /** Whether a file reaches a changed file through the recorded edges, following headers transitively. */
    private boolean reaches(Path from, Set<Path> changedFiles) {
        Set<Path> seen = new HashSet<>();
        ArrayDeque<Path> open = new ArrayDeque<>();
        open.add(from);
        seen.add(from);
        while (!open.isEmpty()) {
            Path current = open.poll();
            for (Path include : edges.getOrDefault(current, List.of())) {
                if (changedFiles.contains(include)) {
                    return true;
                }
                if (seen.add(include)) {
                    open.add(include);
                }
            }
        }
        return false;
    }
}
