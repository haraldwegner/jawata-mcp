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
        Path brainstorm = java.nio.file.Files.writeString(folder.resolve(BRAINSTORM), template("brainstorm", sprint, startupDocument));
        Path spec = java.nio.file.Files.writeString(folder.resolve(SPEC), template("spec", sprint, null));
        Path plan = java.nio.file.Files.writeString(folder.resolve(PLAN), template("plan", sprint, null));
        return new Made(folder, brainstorm, spec, plan, evidence);
    }

    private static final String BRAINSTORM = "brainstorm.md";
    private static final String SPEC = "spec.md";
    private static final String PLAN = "plan.md";
    private static final String HEADING = "# Sprint ";
    private static final String STARTUP_LINE = "\nCut from the start-up document: ";

    /** The one template text of a document kind: a heading naming the sprint and, for a brainstorm made with a start-up document, the line naming it. */
    private static String template(String kind, String sprint, String startupDocument) {
        return HEADING + sprint + " - " + kind + "\n"
            + (startupDocument == null ? "" : STARTUP_LINE + startupDocument + "\n");
    }

    /**
     * Whether the file is still the template text {@link #create} wrote for its kind (brainstorm.md, spec.md, plan.md).
     *
     * @param file the document
     * @return true only when the file exists and holds exactly the template text of its kind
     */
    public static boolean untouched(Path file) {
        Path fileName = file.getFileName();
        String kind = fileName == null ? "" : switch (fileName.toString()) {
            case BRAINSTORM -> "brainstorm";
            case SPEC -> "spec";
            case PLAN -> "plan";
            default -> "";
        };
        if (kind.isEmpty()) {
            return false;
        }
        String text;
        try {
            text = java.nio.file.Files.readString(file);
        } catch (IOException | RuntimeException unreadable) {
            return false;
        }
        String closing = " - " + kind;
        int headingEnd = text.indexOf('\n');
        if (headingEnd < HEADING.length() + closing.length() || !text.startsWith(HEADING) || !text.substring(0, headingEnd).endsWith(closing)) {
            return false;
        }
        String sprint = text.substring(HEADING.length(), headingEnd - closing.length());
        String rest = text.substring(headingEnd + 1);
        String startupDocument = null;
        if (kind.equals("brainstorm") && rest.startsWith(STARTUP_LINE) && rest.endsWith("\n") && rest.length() > STARTUP_LINE.length()) {
            String named = rest.substring(STARTUP_LINE.length(), rest.length() - 1);
            startupDocument = named.indexOf('\n') < 0 ? named : null;
        }
        return text.equals(template(kind, sprint, startupDocument));
    }
}
