package org.jawata.mcp.learn;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * The findings ledger of a sprint, as the snapshot reads it: the file {@code findings-<sprint>.tsv} in the folder of the sprint's
 * SPEC document, else of its PLAN document, else the plans folder. Its data rows are the findings; a row is homed in a stage when
 * the stage's id is one whole token of the row's home column (tokens split at anything that is not a letter, digit or underscore).
 */
final class FindingsLedger {

    /** The index of the home column of a ledger row: id, raised_at, source, state, reason, closed_by_test, home, finding. */
    static final int HOME_COLUMN = 6;

    private FindingsLedger() {
    }

    /**
     * The ledger file of a sprint, when that file exists on disk.
     *
     * @param record the record the sprint belongs to; it is only read
     * @param sprint the sprint whose ledger is sought
     * @return the path of {@code findings-<sprint>.tsv} in the folder of the sprint's SPEC document, else of its PLAN document, else
     *         the plans folder; empty when no such file exists
     */
    static Optional<Path> fileOf(ProjectRecord record, ProjectRecord.Sprint sprint) {
        String name = "findings-" + sprint.name() + ".tsv";
        Optional<Path> folder = documentFolder(sprint, ProjectRecord.DocumentStep.SPEC)
            .or(() -> documentFolder(sprint, ProjectRecord.DocumentStep.PLAN))
            .or(() -> record.plansFolder().map(Object::toString).map(text -> Path.of(text)));
        return folder.map(where -> where.resolve(name)).filter(Files::isRegularFile);
    }

    /**
     * The folder of a sprint's document of the given step. A text that is not a valid path names no folder, so the lookup falls
     * through to the next step.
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

    /**
     * The data rows of a ledger: every line that is not blank, not a {@code #} line and not the header (a line starting with
     * {@code id} and a tab). Each row is split at its tabs.
     *
     * @param file the ledger file
     * @return the data rows; empty when the file cannot be read
     */
    static List<String[]> dataRows(Path file) {
        List<String[]> rows = new ArrayList<>();
        try {
            for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                if (line.isBlank() || line.startsWith("#") || line.startsWith("id\t")) {
                    continue;
                }
                rows.add(line.split("\t", -1));
            }
        } catch (IOException unreadable) {
            return List.of();
        }
        return rows;
    }

    /**
     * The number of rows homed in a stage: the rows whose home column holds the stage id as one whole token, case-sensitively.
     *
     * @param rows    the data rows of the ledger
     * @param stageId the id of the stage
     * @return how many rows are homed in the stage
     */
    static int homedIn(List<String[]> rows, String stageId) {
        int homed = 0;
        for (String[] row : rows) {
            if (row.length > HOME_COLUMN && List.of(row[HOME_COLUMN].split("[^A-Za-z0-9_]+")).contains(stageId)) {
                homed++;
            }
        }
        return homed;
    }
}
