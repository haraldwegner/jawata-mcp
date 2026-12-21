package org.jawata.mcp.learn;

import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

import org.jawata.mcp.access.CallPlaces;
import org.jawata.mcp.learn.ProjectRecord.DocumentStep;
import org.jawata.mcp.learn.ProjectRecord.DocumentStepState;
import org.jawata.mcp.learn.ProjectRecord.Phase;
import org.jawata.mcp.learn.ProjectRecord.Sprint;
import org.jawata.mcp.learn.ProjectRecord.Stage;

import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * The marks of the paths of a sprint's folder and documents (28i R1.1 E10.3): for each path one row {@code {path, mark, meaning, propagate}} in the
 * snapshot's top-level {@code marks}. The engine decides the mark and its mouseover sentence; no host computes one. One mark for a path, the
 * strongest by the order refused, waits, running, break, done. Every path is written in the one form {@link CallPlaces#comparable} gives.
 */
public final class PathMarks {

    /** The marks, the strongest first: the order of the constants is the order of precedence. */
    enum Mark { REFUSED, WAITS, RUNNING, BREAK, DONE }

    /** The sentence of a REFUSED mark; the step is {@code spec} or {@code plan}. */
    static final String REFUSED_SENTENCE = "refused: the audit of the %s refused it";

    /** The sentence of a WAITS mark on the spec. */
    static final String WAITS_SIGN_OFF_SPEC = "waits for you: sign off the spec";

    /** The sentence of a WAITS mark on the plan. */
    static final String WAITS_APPROVE_PLAN = "waits for you: approve the plan";

    /** The sentence of a WAITS mark on the plan of a phase. */
    static final String WAITS_APPROVE_PHASE_PLAN = "waits for you: approve the plan of phase %s";

    /** The sentence of a WAITS mark on a stage ready for release. */
    static final String WAITS_RELEASE_STAGE = "waits for you: release stage %s";

    /** The sentence of a RUNNING mark. */
    static final String RUNNING_SENTENCE = "running: a stage of this sprint is being built";

    /** The sentence of a BREAK mark. */
    static final String BREAK_SENTENCE = "break: the run of this sprint is paused";

    /** The sentence of a DONE mark of a step. */
    static final String DONE_SENTENCE = "done: the %s is signed off or approved";

    /** The sentence of a DONE mark of a closed sprint's folder or document. */
    static final String DONE_CLOSED_SENTENCE = "done: this sprint is closed";

    /** One mark and the sentence of the fact that gave it. */
    private record Fact(Mark mark, String meaning) {
    }

    /** One document path of a sprint: the path as held, its step, and the phase when it is the plan of a phase. */
    private record Document(String path, DocumentStep step, Phase phase) {
    }

    private PathMarks() {
    }

    /**
     * Writes the top-level array {@code marks} into the snapshot; it is empty when no sprint has documents. A sprint that is only found in the
     * plans folder gets no row.
     *
     * @param snapshot the snapshot being written
     * @param record   the record, read only
     * @param run      the run block of the snapshot
     */
    public static void write(ObjectNode snapshot, ProjectRecord record, ProjectSnapshot.RunBlock run) {
        Map<String, Fact> rows = new LinkedHashMap<>();
        for (Sprint sprint : record.sprints()) {
            if (sprint.standing() != Sprint.Standing.FOUND) {
                marksOf(rows, record, sprint, run);
            }
        }
        ArrayNode marks = snapshot.putArray("marks");
        rows.forEach((path, fact) -> marks.addObject().put("path", path).put("mark", fact.mark().name()).put("meaning", fact.meaning())
            .put("propagate", fact.mark() == Mark.WAITS || fact.mark() == Mark.REFUSED));
    }

    private static void marksOf(Map<String, Fact> rows, ProjectRecord record, Sprint sprint, ProjectSnapshot.RunBlock run) {
        List<Document> documents = documentsOf(sprint);
        if (documents.isEmpty()) {
            return;
        }
        boolean closed = sprint.standing() == Sprint.Standing.CLOSED;
        boolean runOn = !closed && run.chat() != null && stageIsBeingBuilt(record, sprint);
        List<Fact> ofDocuments = new ArrayList<>();
        for (Document document : documents) {
            Optional<Fact> fact = closed ? Optional.of(new Fact(Mark.DONE, DONE_CLOSED_SENTENCE)) : factOf(record, sprint, document, runOn, run.paused());
            if (fact.isPresent()) {
                strongest(rows, form(document.path()), fact.get());
                ofDocuments.add(fact.get());
            }
        }
        Optional<String> folder = folderOf(documents);
        if (folder.isEmpty()) {
            return;
        }
        List<Fact> ofFolder = new ArrayList<>(ofDocuments);
        if (closed) {
            ofFolder.add(new Fact(Mark.DONE, DONE_CLOSED_SENTENCE));
        } else {
            for (Stage stage : sprint.stages()) {
                if (stage.getsRelease() && !record.released(sprint.name(), stage.id()) && record.stageClosed(sprint.name(), stage.id())) {
                    ofFolder.add(new Fact(Mark.WAITS, String.format(WAITS_RELEASE_STAGE, stage.id())));
                }
            }
        }
        Fact first = null;
        for (Fact fact : ofFolder) {
            if (first == null || fact.mark().compareTo(first.mark()) < 0) {
                first = fact;
            }
        }
        if (first != null) {
            strongest(rows, form(folder.get()), first);
        }
    }

    /** The non-empty document paths of the sprint: the five it holds and the plan document of each of its phases. */
    private static List<Document> documentsOf(Sprint sprint) {
        ProjectRecord.Documents held = sprint.documents();
        List<Document> documents = new ArrayList<>();
        addIfNamed(documents, held.raw(), DocumentStep.BRAINSTORM, null);
        addIfNamed(documents, stepPath(sprint, DocumentStep.BRAINSTORM, held.brainstorm()), DocumentStep.BRAINSTORM, null);
        addIfNamed(documents, stepPath(sprint, DocumentStep.SPEC, held.spec()), DocumentStep.SPEC, null);
        addIfNamed(documents, stepPath(sprint, DocumentStep.PLAN, held.plan()), DocumentStep.PLAN, null);
        addIfNamed(documents, stepPath(sprint, DocumentStep.DESIGN, held.design()), DocumentStep.DESIGN, null);
        for (Phase phase : sprint.phases()) {
            addIfNamed(documents, phase.planDocument(), DocumentStep.PLAN, phase);
        }
        return documents;
    }

    /** The path the step holds, or the one the sprint's documents name when the step holds none. */
    private static String stepPath(Sprint sprint, DocumentStep step, String named) {
        String held = sprint.documentStep(step).document();
        return held == null || held.isEmpty() ? named : held;
    }

    private static void addIfNamed(List<Document> documents, String path, DocumentStep step, Phase phase) {
        if (path != null && !path.isBlank()) {
            documents.add(new Document(path, step, phase));
        }
    }

    /** The folder of the first document in the order brainstorm, spec, plan, design, raw: its parent folder; empty when that has none. */
    private static Optional<String> folderOf(List<Document> documents) {
        Document first = null;
        for (DocumentStep step : new DocumentStep[] {DocumentStep.BRAINSTORM, DocumentStep.SPEC, DocumentStep.PLAN, DocumentStep.DESIGN}) {
            for (Document document : documents) {
                if (first == null && document.phase() == null && document.step() == step) {
                    first = document;
                }
            }
        }
        if (first == null) {
            first = documents.get(0);
        }
        try {
            Path parent = Path.of(first.path().strip()).toAbsolutePath().getParent();
            return parent == null ? Optional.empty() : Optional.of(parent.toString());
        } catch (InvalidPathException unreadable) {
            return Optional.empty();
        }
    }

    /**
     * Whether a stage of the sprint that is marked, not closed and has a plan under it exists; the run works marked stages only. The caller
     * has checked that a chat is open.
     */
    private static boolean stageIsBeingBuilt(ProjectRecord record, Sprint sprint) {
        for (Stage stage : sprint.stages()) {
            if (stage.toDo().marked() && !record.stageClosed(sprint.name(), stage.id()) && !record.plansUnder(sprint.name(), stage.id()).isEmpty()) {
                return true;
            }
        }
        return false;
    }

    /** The mark of one document of a sprint that is not closed: the first fact that holds, in the order refused, waits, running or break, done. */
    private static Optional<Fact> factOf(ProjectRecord record, Sprint sprint, Document document, boolean runOn, boolean paused) {
        String step = document.step().name().toLowerCase(Locale.ROOT);
        if (document.phase() == null && (document.step() == DocumentStep.SPEC || document.step() == DocumentStep.PLAN)) {
            Optional<AuditDisplay> audit = record.documentStepAudit(sprint.name(), document.step());
            if (audit.isPresent() && audit.get().state() == AuditDisplay.State.refused) {
                return Optional.of(new Fact(Mark.REFUSED, String.format(REFUSED_SENTENCE, step)));
            }
        }
        if (document.phase() == null && sprint.waitsForHim().isPresent()) {
            boolean spec = sprint.documentStep(DocumentStep.SPEC).state() == DocumentStepState.IN_PROGRESS;
            if (spec && document.step() == DocumentStep.SPEC) {
                return Optional.of(new Fact(Mark.WAITS, WAITS_SIGN_OFF_SPEC));
            }
            if (!spec && document.step() == DocumentStep.PLAN) {
                return Optional.of(new Fact(Mark.WAITS, WAITS_APPROVE_PLAN));
            }
        }
        if (document.phase() != null && sprint.whyPhasePlanWaits(document.phase()).isPresent()) {
            return Optional.of(new Fact(Mark.WAITS, String.format(WAITS_APPROVE_PHASE_PLAN, document.phase().name())));
        }
        if (runOn && document.step() == DocumentStep.PLAN) {
            return Optional.of(paused ? new Fact(Mark.BREAK, BREAK_SENTENCE) : new Fact(Mark.RUNNING, RUNNING_SENTENCE));
        }
        boolean done = document.phase() == null ? sprint.documentStep(document.step()).state() == DocumentStepState.DONE
            : document.phase().approved() != null;
        return done ? Optional.of(new Fact(Mark.DONE, String.format(DONE_SENTENCE, step))) : Optional.empty();
    }

    /** Keeps, for the path, the stronger of the mark it has and the new one; on a tie the first stays. */
    private static void strongest(Map<String, Fact> rows, String path, Fact fact) {
        Fact held = rows.get(path);
        if (held == null || fact.mark().compareTo(held.mark()) < 0) {
            rows.put(path, fact);
        }
    }

    /** The one form a path is written in: {@link CallPlaces#comparable}, and no other. */
    private static String form(String path) {
        return CallPlaces.comparable(path);
    }
}
