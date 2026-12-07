package org.jawata.mcp.execution;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Whose record a file of the engine's runtime folder is, and who may read it (28hb-56, K8). A hire's record holds its brief, its steps and its
 * answer. Its lead must read it; another hire must not, or a worker reads a neighbour's brief and an auditor reads the reasoning of the hire
 * it audits. The record's folder carries a manifest that names the plan of the hire that wrote it, and the registry knows who hired whom, so
 * a running hire reads the records of its own plan and of the hires under it, and no other. A caller that is no running hire, the person's
 * own client or a chat's principal, reads as before.
 */
public final class HireRecords {

    private static final ObjectMapper JSON = new ObjectMapper();

    /** The name of the file that says what produced a folder of the runtime folder, as the artifact store writes it. */
    private static final String MANIFEST = "manifest.json";

    private HireRecords() {
    }

    /**
     * Whether this caller may read this file of the runtime folder.
     *
     * @param hires         who runs and who hired whom
     * @param runtimeFolder the engine's runtime folder; none when the host set none
     * @param callerId      the caller id of the call that reads, which for a hired brain is its plan id
     * @param place         the file or folder the call names
     */
    public static boolean readableBy(HireRegistry hires, Optional<Path> runtimeFolder, String callerId, Path place) {
        if (callerId == null || !hires.isRunningPlan(callerId)) {
            return true;
        }
        // a hire: only what the manifest says is its own record or one of a hire under it; a folder of several records, a file with no
        // manifest beside it and a manifest that names no plan are none of those
        return runtimeFolder.flatMap(folder -> planOf(folder, place)).map(plan -> hires.isOfAccount(plan, callerId)).orElse(false);
    }

    /** The plan of the hire whose record this file belongs to: what the manifest of its folder under the runtime folder names. */
    static Optional<String> planOf(Path runtimeFolder, Path place) {
        Path root = runtimeFolder.toAbsolutePath().normalize();
        Path file = place.toAbsolutePath().normalize();
        if (!file.startsWith(root) || file.equals(root)) {
            return Optional.empty();
        }
        Path manifest = root.resolve(root.relativize(file).getName(0)).resolve(MANIFEST);
        if (!Files.isRegularFile(manifest)) {
            return Optional.empty();
        }
        try {
            JsonNode plan = JSON.readTree(manifest.toFile()).path("plan");
            return plan.isTextual() && !plan.asText().isBlank() ? Optional.of(plan.asText()) : Optional.empty();
        } catch (java.io.IOException unreadable) {
            return Optional.empty();
        }
    }
}
