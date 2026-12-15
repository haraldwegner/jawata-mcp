package org.jawata.mcp.learn;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

import org.jawata.mcp.learn.ProjectRecord.DocumentStep;
import org.jawata.mcp.learn.ProjectRecord.DocumentStepEntry;
import org.jawata.mcp.learn.ProjectRecord.Sprint;
import org.jawata.mcp.learn.ProjectRecord.Stage;
import org.jawata.mcp.step.PlanId;

import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * The read-only json projection of a {@link ProjectRecord}, format 1: what the project page draws, counted here and nowhere else. The page
 * counts nothing itself; the schema is documented in the evidence of 28i step 1.4 part 1.4c-1 under "Snapshot format 1".
 */
public final class ProjectSnapshot {

    /** The wire format of the snapshot: the page and the engine ship separately and each checks this number. */
    public static final int FORMAT = 1;

    /** How many of the last commands the snapshot carries. */
    private static final int HISTORY_SHOWN = 20;

    private ProjectSnapshot() {
    }

    /**
     * The run block of the snapshot: the chat that runs (null when none), whether the run is paused, and the mode of the chat. Strings only, so that
     * this package depends neither on the agent nor on the execution package.
     *
     * @param chat   the id of the chat that runs, or null when no chat runs
     * @param paused whether the run is paused
     * @param mode   the mode of the chat as the page shows it, such as {@code "team"} or {@code "single"}
     */
    public record RunBlock(String chat, boolean paused, String mode) {
    }

    /**
     * The snapshot of the record, as it is now, with the placeholder run block: no chat, not paused, team. The record is read under its own lock, so
     * the snapshot shows one state; nothing is written and no listener is told.
     *
     * @param record the record to project; it is only read
     * @return the snapshot, with {@code "format": 1}
     */
    public static ObjectNode of(ProjectRecord record) {
        return of(record, new RunBlock(null, false, "team"));
    }

    /**
     * The snapshot of the record, as it is now, with the given run block in {@code run}. Apart from {@code run} it equals {@link #of(ProjectRecord)}.
     * The record is read under its own lock, so the snapshot shows one state; nothing is written and no listener is told.
     *
     * @param record the record to project; it is only read
     * @param run    the run block to write into {@code run}
     * @return the snapshot, with {@code "format": 1}
     */
    public static ObjectNode of(ProjectRecord record, RunBlock run) {
        synchronized (record) {
            Map<PlanId, PlanLedger.PlanView> held = StageProgress.held(record);
            ObjectNode snapshot = PlanLedger.JSON.createObjectNode();
            snapshot.put("format", FORMAT);
            snapshot.put("fileState", record.fileState());
            RecordPublisher.PushState pushed = record.pushedState();
            snapshot.putObject("pushState").put("state", pushed.state()).put("reason", pushed.reason()).put("commit", pushed.commit());
            snapshot.put("plansFolder", record.plansFolder().map(Object::toString).orElse(null));
            ArrayNode sprints = snapshot.putArray("sprints");
            ArrayNode releases = snapshot.putArray("releases");
            ArrayNode waiting = snapshot.putArray("waitingForYou");
            ArrayNode closed = snapshot.putArray("closed");
            List<Sprint> foundSprints = new ArrayList<>();
            for (Sprint sprint : record.sprints()) {
                if (sprint.standing() == Sprint.Standing.FOUND) {
                    foundSprints.add(sprint);
                    continue;
                }
                ObjectNode shown = sprints.addObject();
                shown.put("name", sprint.name());
                shown.put("standing", sprint.standing().name().toLowerCase(Locale.ROOT));
                shown.put("cutFrom", sprint.cutFrom());
                ArrayNode unread = shown.putArray("unread");
                sprint.unread().forEach(unread::add);
                if (sprint.standing() != Sprint.Standing.CLOSED) {
                    ArrayNode audits = shown.putArray("audits");
                    sprint.audits().forEach(audit -> auditRow(audits.addObject(), audit));
                }
                ArrayNode phases = shown.putArray("phases");
                for (DocumentStep phase : DocumentStep.values()) {
                    DocumentStepEntry entry = sprint.documentStep(phase);
                    ObjectNode phaseRow = phases.addObject();
                    phaseRow.put("phase", phase.name()).put("state", entry.state().name()).put("document", entry.document());
                    phaseRow.put("documentMissing", documentMissing(entry.document()));
                    Optional<AuditDisplay> audit = record.documentStepAudit(sprint.name(), phase);
                    if (audit.isPresent()) {
                        writeAudit(phaseRow.putObject("audit"), audit.get());
                        phaseRow.put("lock", record.documentStepLock(sprint.name(), phase).orElse(null));
                    }
                }
                if (sprint.standing() != Sprint.Standing.CLOSED && sprint.waitsForHim().isPresent()) {
                    boolean spec = sprint.documentStep(DocumentStep.SPEC).state() == ProjectRecord.DocumentStepState.IN_PROGRESS;
                    waiting.addObject().put("kind", spec ? "signOff" : "approvePlan").put("sprint", sprint.name())
                        .put("phase", spec ? DocumentStep.SPEC.name() : DocumentStep.PLAN.name());
                }
                ArrayNode stages = shown.putArray("stages");
                for (Stage stage : sprint.stages()) {
                    ObjectNode counted = stageOf(record, held, sprint.name(), stage);
                    stages.add(counted);
                    boolean stageClosed = record.stageClosed(sprint.name(), stage.id());
                    if (stage.getsRelease()) {
                        ObjectNode row = releases.addObject().put("sprint", sprint.name()).put("stage", stage.id());
                        boolean ordered = record.released(sprint.name(), stage.id());
                        row.put("state", ordered ? "ordered" : stageClosed ? "ready" : "waiting");
                        row.put("kind", "release");
                        if (!ordered && stageClosed) {
                            waiting.add(row.deepCopy());
                        }
                    }
                    if (stageClosed) {
                        closed.addObject().put("sprint", sprint.name()).put("stage", stage.id());
                    }
                }
            }
            // Where his release word binds: the barrier stage the record names, or the json null when every release stage is released.
            Optional<ProjectRecord.Attachment> barrier = record.barrierStage();
            if (barrier.isPresent()) {
                snapshot.putObject("releaseWordBindsTo").put("sprint", barrier.get().sprint()).put("stage", barrier.get().stage());
            } else {
                snapshot.putNull("releaseWordBindsTo");
            }
            // What is not in the record yet: the sprints found in the plans folder and not imported. The loose plans of the ledger are no longer drawn.
            ObjectNode notYet = snapshot.putObject("notInTheRecordYet");
            notYet.put("count", foundSprints.size());
            notYet.putArray("plans");
            ArrayNode foundRows = notYet.putArray("sprints");
            foundSprints.forEach(sprint -> foundRow(foundRows.addObject(), record, held, sprint));
            // The run: the chat that runs (null when none), paused or not, Team or Single.
            ObjectNode runNode = snapshot.putObject("run");
            if (run.chat() == null) {
                runNode.putNull("chat");
            } else {
                runNode.put("chat", run.chat());
            }
            runNode.put("paused", run.paused()).put("mode", run.mode());
            ArrayNode history = snapshot.putArray("history");
            List<ProjectRecord.CommandEntry> commands = record.history();
            for (ProjectRecord.CommandEntry entry : commands.subList(Math.max(0, commands.size() - HISTORY_SHOWN), commands.size())) {
                ObjectNode shown = history.addObject();
                shown.put("name", entry.name());
                shown.set("arguments", entry.arguments().deepCopy());
                shown.put("channel", entry.channel()).put("at", entry.at().toString()).put("hash", entry.hash());
            }
            return snapshot;
        }
    }

    /** True when the phase names a document (not empty) and that file is not on disk. */
    private static boolean documentMissing(String document) {
        if (document.isEmpty()) {
            return false;
        }
        try {
            return !java.nio.file.Files.exists(java.nio.file.Path.of(document));
        } catch (RuntimeException unparsable) {
            return true;
        }
    }

    /** One stage with its marks, its release block, and its bar counted from the plans under it. */
    private static ObjectNode stageOf(ProjectRecord record, Map<PlanId, PlanLedger.PlanView> held, String sprint, Stage stage) {
        ObjectNode shown = PlanLedger.JSON.createObjectNode();
        shown.put("id", stage.id()).put("order", stage.order()).put("title", stage.title()).put("origin", stage.origin());
        shown.put("checkpoint", stage.checkpoint()).put("mark", stage.toDo().marked());
        ObjectNode release = shown.putObject("release");
        release.put("advice", stage.releaseAdvice()).put("reason", stage.releaseReason());
        Optional<ProjectRecord.ReleaseChoice> choice = stage.releaseChoice();
        release.put("choice", choice.map(chosen -> chosen.release() ? "yes" : "no").orElse(null));
        release.put("row", stage.getsRelease());
        ArrayNode plans = PlanLedger.JSON.createArrayNode();
        List<PlanId> under = record.plansUnder(sprint, stage.id());
        StageProgress progress = StageProgress.of(under, held);
        for (PlanId id : under) {
            if (held.get(id) == null) {
                continue;
            }
            planRow(plans.addObject(), record, held, id);
        }
        shown.putObject("bar").put("passed", progress.passed()).put("entered", progress.entered());
        shown.put("running", progress.running());
        shown.set("plans", plans);
        record.stageAudit(sprint, stage.id()).ifPresent(audit -> writeAudit(shown.putObject("audit"), audit));
        return shown;
    }

    /** One audit as the page draws it: the seven keys of {@link AuditDisplay} in order, a JSON null where the display holds none. */
    private static void writeAudit(ObjectNode node, AuditDisplay audit) {
        node.put("state", audit.state().name()).put("text", audit.text()).put("against", audit.against());
        node.put("file", audit.file());
        node.put("hireId", audit.hireId());
        if (audit.round() == null) {
            node.putNull("round");
        } else {
            node.put("round", audit.round().intValue());
        }
        node.put("overridable", audit.overridable());
    }

    /** One audit: its identity, its verdict, the shas it saw, whether it counts, and where it comes from (a hire, or a file and when he signed it). */
    private static void auditRow(ObjectNode row, Audit audit) {
        row.put("id", audit.id()).put("gate", audit.gate().name()).put("checkpoint", audit.checkpoint()).put("round", audit.round());
        row.put("verdict", audit.verdict().name());
        switch (audit.source()) {
            case Audit.Hired hired -> {
                row.put("kind", "hire").put("hireId", hired.hireId());
                row.putNull("file");
                row.putNull("signedAt");
            }
            case Audit.Imported imported -> {
                row.put("kind", "imported");
                row.putNull("hireId");
                row.put("file", imported.file());
                if (imported.signedAt() == null) {
                    row.putNull("signedAt");
                } else {
                    row.put("signedAt", imported.signedAt().toString());
                }
            }
        }
        row.put("baseline", audit.baselineSha()).put("audited", audit.auditedSha()).put("counts", audit.counts());
    }

    /** One sprint found in the plans folder and not yet imported: its name, its five documents, its stages counted, its progress and its unread names. */
    private static void foundRow(ObjectNode row, ProjectRecord record, Map<PlanId, PlanLedger.PlanView> held, Sprint sprint) {
        row.put("name", sprint.name());
        ProjectRecord.Documents documents = sprint.documents();
        row.putObject("documents").put("raw", documents.raw()).put("brainstorm", documents.brainstorm()).put("spec", documents.spec())
            .put("plan", documents.plan()).put("design", documents.design());
        int entered = 0;
        int passed = 0;
        for (Stage stage : sprint.stages()) {
            StageProgress progress = StageProgress.of(record.plansUnder(sprint.name(), stage.id()), held);
            entered += progress.entered();
            passed += progress.passed();
        }
        row.put("stageCount", sprint.stages().size());
        row.putObject("progress").put("entered", entered).put("passed", passed);
        ArrayNode unread = row.putArray("unread");
        sprint.unread().forEach(unread::add);
    }

    /** One plan: its id, its name, how many of its checks passed of those entered. */
    private static void planRow(ObjectNode row, ProjectRecord record, Map<PlanId, PlanLedger.PlanView> held, PlanId id) {
        PlanLedger.PlanView plan = held.get(id);
        row.put("id", id.value());
        row.put("name", record.ledger().marks(id).map(PlanMarks::name).orElse(""));
        row.put("passed", plan == null ? 0 : plan.passedStep() + 1);
        row.put("entered", plan == null ? 0 : plan.steps().size());
    }
}
