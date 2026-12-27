package org.jawata.mcp.learn;

import java.nio.file.Path;
import java.util.Optional;

/**
 * Finds the checkpoint summary of a reached checkpoint: the document the project page opens when it is clicked. The snapshot sends its path, so
 * the page does not work out where the file lives.
 */
public final class CheckpointSummary {

    private CheckpointSummary() {
    }

    /**
     * The summary file of a stage's checkpoint: {@code <checkpoint in lower case>-checkpoint-summary.md} in the folder {@code <sprint name>-evidence}
     * inside the folder that holds the sprint's spec document, else its plan document.
     *
     * @param record the record the sprint belongs to; it is only read
     * @param sprint the sprint the stage belongs to
     * @param stage  the stage whose checkpoint summary is sought
     * @return the path of the file; empty unless the stage names a checkpoint, the stage is closed and the file exists
     */
    public static Optional<Path> pathOf(ProjectRecord record, ProjectRecord.Sprint sprint, ProjectRecord.Stage stage) {
        String checkpoint = stage.checkpoint();
        if (checkpoint == null || checkpoint.isEmpty() || !record.stageClosed(sprint.name(), stage.id())) {
            return Optional.empty();
        }
        String name = checkpoint.toLowerCase(java.util.Locale.ROOT) + "-checkpoint-summary.md";
        return documentFolder(sprint, ProjectRecord.DocumentStep.SPEC)
            .or(() -> documentFolder(sprint, ProjectRecord.DocumentStep.PLAN))
            .map(where -> where.resolve(sprint.name() + "-evidence").resolve(name))
            .filter(java.nio.file.Files::isRegularFile);
    }

    /**
     * The folder of a sprint's document of the given step; a text that is not a valid path names no folder.
     *
     * @param sprint the sprint
     * @param step   the document step whose document's folder is sought
     * @return the folder of the document, empty when the step names no document or the text is not a valid path
     */
    private static Optional<Path> documentFolder(ProjectRecord.Sprint sprint, ProjectRecord.DocumentStep step) {
        String document = sprint.documentStep(step).document();
        if (document == null || document.isEmpty()) {
            return Optional.empty();
        }
        try {
            return Optional.ofNullable(Path.of(document).getParent());
        } catch (java.nio.file.InvalidPathException notAPath) {
            return Optional.empty();
        }
    }
}
