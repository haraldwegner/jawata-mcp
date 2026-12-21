package org.jawata.mcp.execution;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.jawata.mcp.models.ToolResponse;

/**
 * The compile errors a hire's check counts (28h-bugfixes H27 (b), his design of 2026-12-05): writers run side by side, so another hire's
 * broken file must not fail this hire's compile check. Only the errors in the files the hire claimed count, together with every error that
 * names no file (a project that could not be built at all); the files outside the claims are named as ignored.
 *
 * @param counted      the errors the check counts
 * @param ignoredFiles the files with errors outside the claims, which the check passed over
 */
public record ClaimedErrors(long counted, List<String> ignoredFiles) {

    /**
     * Reads a {@code compile_workspace} answer against a hire's claims. Empty when there is nothing to narrow: no claim on a file or folder,
     * or an answer that does not say its errors by file, and then the check counts every error, as before.
     *
     * @param response the answer of a compile check that succeeded
     * @param claims   the absolute paths of the files and folders the hire holds
     */
    public static Optional<ClaimedErrors> of(ToolResponse response, Set<String> claims) {
        List<String> held = claims == null ? List.of()
            : claims.stream().filter(claim -> claim.startsWith("/") || claim.matches("^[A-Za-z]:/.*")).map(org.jawata.mcp.access.CallPlaces::comparable).toList();
        if (held.isEmpty() || !(response.getData() instanceof Map<?, ?> data) || !(data.get("errorCount") instanceof Number total)) {
            return Optional.empty();
        }
        Object byFile = data.get("errorsByFile");
        if (byFile == null) {
            // no error names a file: every error there is is project-wide, and each counts
            return Optional.of(new ClaimedErrors(total.longValue(), List.of()));
        }
        if (!(byFile instanceof Map<?, ?> files)) {
            return Optional.empty();
        }
        long inFiles = 0;
        long claimed = 0;
        List<String> ignored = new ArrayList<>();
        for (Map.Entry<?, ?> entry : files.entrySet()) {
            String named = String.valueOf(entry.getKey());
            // the file and the claims in one form (drive letter, links, slashes), as the write check compares them
            String file = org.jawata.mcp.access.CallPlaces.comparable(named);
            long errors = entry.getValue() instanceof Number number ? number.longValue() : 0;
            inFiles += errors;
            if (held.stream().anyMatch(claim -> file.equals(claim) || file.startsWith(claim + "/"))) {
                claimed += errors;
            } else {
                ignored.add(named);
            }
        }
        return Optional.of(new ClaimedErrors(claimed + Math.max(0, total.longValue() - inFiles), List.copyOf(ignored)));
    }
}
