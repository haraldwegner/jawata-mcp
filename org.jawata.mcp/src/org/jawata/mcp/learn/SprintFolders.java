package org.jawata.mcp.learn;

import java.io.IOException;
import java.nio.file.Path;

/**
 * Makes a new sprint's folder in the plans folder from the one template (28i 1.4a): {@code <plans folder>/<sprint>/} with {@code brainstorm.md},
 * {@code spec.md}, {@code plan.md} and the folder {@code evidence/}, and no findings file of any kind.
 */
public final class SprintFolders {

    /**
     * What was made.
     *
     * @param folder     the sprint's folder
     * @param brainstorm the brainstorm document
     * @param spec       the spec document
     * @param plan       the plan document
     * @param evidence   the evidence folder
     */
    public record Made(Path folder, Path brainstorm, Path spec, Path plan, Path evidence) {
    }

    private SprintFolders() {
    }

    /**
     * Makes the sprint's folder.
     *
     * @param plansFolder     the plans folder
     * @param sprint          the sprint's name, one folder name
     * @param startupDocument the path of the start-up document the sprint was cut from, or null
     * @return the paths it made
     * @throws IOException when the sprint's folder exists and is not empty, or the files cannot be written
     */
    public static Made create(Path plansFolder, String sprint, String startupDocument) throws IOException {
        if (sprint == null || sprint.isBlank() || sprint.equals(".") || sprint.equals("..") || sprint.contains("/") || sprint.contains("\\")) {
            throw new IllegalArgumentException("a sprint name is one folder name, not '" + sprint + "'");
        }
        Path folder = plansFolder.resolve(sprint);
        if (java.nio.file.Files.exists(folder)) {
            try (java.util.stream.Stream<Path> held = java.nio.file.Files.isDirectory(folder) ? java.nio.file.Files.list(folder)
                : java.util.stream.Stream.of(folder)) {
                if (held.findAny().isPresent()) {
                    throw new java.nio.file.DirectoryNotEmptyException(folder.toString());
                }
            }
        }
        Path evidence = java.nio.file.Files.createDirectories(folder.resolve("evidence"));
        Path brainstorm = java.nio.file.Files.writeString(folder.resolve("brainstorm.md"), "# Sprint " + sprint + " - brainstorm\n"
            + (startupDocument == null ? "" : "\nCut from the start-up document: " + startupDocument + "\n"));
        Path spec = java.nio.file.Files.writeString(folder.resolve("spec.md"), "# Sprint " + sprint + " - spec\n");
        Path plan = java.nio.file.Files.writeString(folder.resolve("plan.md"), "# Sprint " + sprint + " - plan\n");
        return new Made(folder, brainstorm, spec, plan, evidence);
    }
}
