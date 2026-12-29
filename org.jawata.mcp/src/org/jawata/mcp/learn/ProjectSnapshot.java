package org.jawata.mcp.learn;

import java.time.Instant;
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
 * The read-only json projection of a {@link ProjectRecord}, format 2: what the project page draws, counted here and nowhere else. The page
 * counts nothing itself; the schema is documented in the evidence of 28i step 1.4 part 1.4c-1 under "Snapshot format 1", changed to format 2
 * by the cut of 28i R1.1 block B2: a sprint's six document steps lie under {@code documentSteps} (each row names its step as {@code documentStep}),
 * {@code phases} are his phases, and a stage and a found sprint name theirs.
 */
public final class ProjectSnapshot {

    /** The wire format of the snapshot: the page and the engine ship separately and each checks this number. */
    public static final int FORMAT = 2;

    /** Why an order that waits does not run: no chat is open. */
    public static final String NO_CHAT_IS_OPEN = "no chat is open";

    /** Why an order that waits does not run: a turn of the open chat runs. */
    public static final String A_TURN_RUNS = "a turn runs";

    /** Why an order that waits does not run: an order for work that stands before it is in work. */
    public static final String AN_ORDER_IS_IN_WORK_BEFORE_IT = "an order is in work before it";

    /** How many of the last commands the snapshot carries. */
    private static final int HISTORY_SHOWN = 20;

    private ProjectSnapshot() {
    }

    /**
     * Writes the row of an open showstopper (28i R1.1 C2c H3): its sprint, id, the stage of a checkpoint step or the document step of a spec or plan
     * step (the other is null), the step, the rounds counted now, the words and the choices with their positions.
     */
    private static void showstopperRow(ObjectNode row, Sprint sprint, ProjectRecord.Showstopper open) {
        ProjectRecord.AuditStep step = open.step();
        boolean checkpoint = step.gate() == Audit.Gate.CHECKPOINT;
        row.put("kind", "showstopper").put("sprint", sprint.name()).put("id", open.id());
        if (checkpoint) {
            row.put("stage", sprint.stages().stream().filter(stage -> step.checkpoint().equals(stage.checkpoint())).findFirst().map(Stage::id).orElse(null));
            row.putNull("documentStep");
        } else {
            row.putNull("stage");
            row.put("documentStep", step.gate() == Audit.Gate.RAW_SPEC ? DocumentStep.SPEC.name() : DocumentStep.PLAN.name());
        }
        WaitingWords.putForShowstopper(row, checkpoint ? null : row.path("documentStep").asText(), step.checkpoint());
        ObjectNode shown = row.putObject("step");
        shown.put("gate", step.gate().name()).put("checkpoint", checkpoint ? step.checkpoint() : "");
        shown.put("phase", step.phase().orElse(null));
        row.put("rounds", sprint.roundsOf(open)).put("watch", open.watch()).put("requirement", open.requirement());
        row.put("noErrorFound", open.noErrorFound()).put("said", open.said());
        ArrayNode choices = row.putArray("choices");
        for (int index = 0; index < open.choices().size(); index++) {
            ProjectRecord.Choice choice = open.choices().get(index);
            choices.addObject().put("index", index).put("label", choice.label()).put("means", choice.means()).put("kind", choice.kind().name());
        }
    }

    /**
     * The run block of the snapshot: the chat that runs (null when none), whether the run is paused, and the mode of the chat. Strings only, so that
     * this package depends neither on the agent nor on the execution package.
     *
     * @param chat   the id of the chat that runs, or null when no chat runs
     * @param paused whether the run is paused
     * @param mode   the mode of the chat as the page shows it, such as {@code "team"} or {@code "single"}
     * @param turnRuns whether a turn of the chat runs now; an order that waits is not handed on while it does
     * @param open     whether a chat session is open, with or without a run
     */
    public record RunBlock(String chat, boolean paused, String mode, boolean turnRuns, boolean open) {

        /** A run block that tells of no turn running. */
        public RunBlock(String chat, boolean paused, String mode) {
            this(chat, paused, mode, false);
        }

        /** A run block whose chat is open when it names one. */
        public RunBlock(String chat, boolean paused, String mode, boolean turnRuns) {
            this(chat, paused, mode, turnRuns, chat != null);
        }
    }

    /**
     * The snapshot of the record, as it is now, with the placeholder run block: no chat, not paused, team. The record is read under its own lock, so
     * the snapshot shows one state; nothing is written and no listener is told.
     *
     * @param record the record to project; it is only read
     * @return the snapshot, with {@code "format": 2}
     */
    public static ObjectNode of(ProjectRecord record) {
        return of(record, new RunBlock(null, false, "team"));
    }

    /**
     * The snapshot of the record, as it is now, with the given run block in {@code run}. Apart from {@code run} it equals {@link #of(ProjectRecord)}.
     * The record is read under its own lock, so the snapshot shows one state; nothing is written and no listener is told.
     * A sprint row carries {@code stateStep}, the name of the document step {@link Sprint#waitsAt()} answers, or JSON null when it answers none (a stage
     * of the sprint has started, the sprint is CLOSED, or every document step is DONE), and {@code statePhrase}, empty exactly when {@code stateStep} is
     * null; a sprint whose step is BRAINSTORM also gets a {@code decisions} row in {@code waitingForYou}. A phase's own plan approval row in
     * {@code waitingForYou} carries {@code phase} and {@code reason}, and its {@code gateWord} names the phase (see {@link WaitingWords#put}). The
     * release row where the run stops has {@code runStopsHere} true (its copy in {@code waitingForYou} carries the same value): the first release row at or
     * after the first marked stage, over the OPEN and IMPORTED sprints in the record's order. Every stage row of a sprint that is not FOUND has
     * {@code runEndsHere}, true only on the last marked stage and only when no release row has {@code runStopsHere}. A sprint's {@code additions} is the
     * count the record holds ({@link ProjectRecord#rawAdditions}), not recounted here: only found and the REFRESH order count it.
     *
     * @param record the record to project; it is only read
     * @param run    the run block to write into {@code run}
     * @return the snapshot, with {@code "format": 2}
     */
    public static ObjectNode of(ProjectRecord record, RunBlock run) {
        synchronized (record) {
            Map<PlanId, PlanLedger.PlanView> held = StageProgress.held(record);
            ObjectNode snapshot = PlanLedger.JSON.createObjectNode();
            snapshot.put("format", FORMAT);
            snapshot.put("fileState", record.fileState());
            snapshot.put("fileNote", record.fileNote());
            RecordPublisher.PushState pushed = record.pushedState();
            snapshot.putObject("pushState").put("state", pushed.state()).put("reason", pushed.reason()).put("commit", pushed.commit()).put("retry", RecordPublisher.PUSH_REFUSED.equals(pushed.state()));
            snapshot.put("plansFolder", record.plansFolder().map(Object::toString).orElse(null));
            ArrayNode sprints = snapshot.putArray("sprints");
            ArrayNode releases = snapshot.putArray("releases");
            ArrayNode waiting = snapshot.putArray("waitingForYou");
            ArrayNode closed = snapshot.putArray("closed");
            // where the run stops (the first release row it reaches), or, when no release lies in its range, where it ends (the last marked stage)
            ProjectRecord.RunWalk walk = record.walkTheRun(Instant.MAX);
            Optional<ProjectRecord.Attachment> runStop = walk.stopsAt();
            Optional<ProjectRecord.Attachment> runEnd = walk.endsAt();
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
                ArrayNode unplaced = shown.putArray("unplaced");
                sprint.unplaced().forEach(unplaced::add);
                shown.put("otherHeadings", sprint.otherHeadings());
                if (sprint.standing() != Sprint.Standing.CLOSED) {
                    ArrayNode audits = shown.putArray("audits");
                    sprint.audits().forEach(audit -> auditRow(audits.addObject(), audit));
                }
                ArrayNode documentSteps = shown.putArray("documentSteps");
                for (DocumentStep step : DocumentStep.values()) {
                    DocumentStepEntry entry = sprint.documentStep(step);
                    ObjectNode stepRow = documentSteps.addObject();
                    stepRow.put("documentStep", step.name()).put("state", entry.state().name()).put("document", entry.document());
                    stepRow.put("documentMissing", documentMissing(entry.document()));
                    // each sign-off of the step, oldest first; the last governs the step's signed version
                    ArrayNode signOffs = stepRow.putArray("entries");
                    for (ProjectRecord.SignOffEntry signOff : entry.entries()) {
                        signOffs.addObject().put("at", signOff.at().toString()).put("words", signOff.words()).put("way", signOff.way().name())
                            .put("document", signOff.document()).put("commit", signOff.commit()).put("sha256", signOff.sha256());
                    }
                    Optional<AuditDisplay> audit = record.documentStepAudit(sprint.name(), step);
                    if (audit.isPresent()) {
                        ObjectNode auditRow = stepRow.putObject("audit");
                        writeAudit(auditRow, audit.get());
                        writeSkipped(auditRow, record.documentStepSkip(sprint.name(), step));
                        Optional<ProjectRecord.Lock> lock = record.documentStepLockOf(sprint.name(), step);
                        stepRow.put("lock", lock.map(ProjectRecord.Lock::sentence).orElse(null));
                        // the agents' exact hire call for the locked step: the person's sentence names no argument, this field does
                        stepRow.set("lockHire", lock.isPresent() ? lock.get().hireCall() : stepRow.nullNode());
                    }
                }
                phasesOf(shown.putArray("phases"), record, sprint, true);
                ArrayNode deliverables = shown.putArray("deliverables");
                sprint.deliverables().forEach(deliverables::add);
                if (sprint.standing() != Sprint.Standing.CLOSED) {
                    if (sprint.waitsAt().equals(Optional.of(DocumentStep.BRAINSTORM))) {
                        WaitingWords.put(waiting.addObject().put("kind", "decisions").put("sprint", sprint.name())
                            .put("documentStep", DocumentStep.BRAINSTORM.name()), "decisions");
                    }
                    for (ProjectRecord.Wait wait : sprint.waits()) {
                        if (wait.kind() == ProjectRecord.Wait.Kind.SHOWSTOPPER || wait.kind() == ProjectRecord.Wait.Kind.SEE_LIVE) {
                            continue;
                        }
                        boolean spec = wait.kind() == ProjectRecord.Wait.Kind.SIGN_OFF;
                        WaitingWords.put(waiting.addObject().put("kind", spec ? "signOff" : "approvePlan").put("sprint", sprint.name())
                            .put("documentStep", spec ? DocumentStep.SPEC.name() : DocumentStep.PLAN.name()), spec ? "signOff" : "approvePlan");
                    }
                    sprint.openShowstoppers().forEach(open -> showstopperRow(waiting.addObject(), sprint, open));
                    sprint.findings().stream().filter(built -> built.state() == SprintFinding.State.BUILT).forEach(built -> waiting.addObject()
                        .put("kind", "seeLive").put("sprint", sprint.name()).put("stage", built.home()).put("finding", built.id()).put("text", built.text()));
                }
                if (sprint.standing() != Sprint.Standing.CLOSED) {
                    for (ProjectRecord.Phase phase : sprint.phases()) {
                        Optional<String> why = sprint.whyPhasePlanWaits(phase);
                        if (why.isPresent()) {
                            WaitingWords.put(waiting.addObject().put("kind", "approvePlan").put("sprint", sprint.name()).put("documentStep", DocumentStep.PLAN.name())
                                .put("phase", phase.name()).put("reason", why.get()), "approvePlan");
                        }
                    }
                }
                shown.put("stagesDone", record.stagesDone(sprint.name())).put("stagesTotal", sprint.stages().size());
                shown.put("additions", record.rawAdditions(sprint));
                shown.put("statePhrase", SprintStatePhrase.of(sprint));
                shown.put("stateStep", sprint.waitsAt().map(DocumentStep::name).orElse(null));
                // The sprint's findings ledger, when its file exists: the count of its data rows and the file's absolute path.
                var ledger = FindingsLedger.fileOf(record, sprint);
                List<String[]> ledgerRows = ledger.map(FindingsLedger::dataRows).orElse(List.of());
                if (ledger.isPresent()) {
                    shown.putObject("findings").put("count", ledgerRows.size()).put("file", ledger.get().toAbsolutePath().toString());
                }
                ArrayNode stages = shown.putArray("stages");
                for (Stage stage : sprint.stages()) {
                    ObjectNode counted = stageOf(record, held, sprint, stage);
                    // true on the one stage row where the run ends: the last marked stage, when no release row is where the run stops
                    counted.put("runEndsHere", runEnd.isPresent() && runEnd.get().sprint().equals(sprint.name())
                        && runEnd.get().stage().equals(stage.id()));
                    // The findings homed in the stage: a stage with no homed row sends no findings key.
                    int homed = FindingsLedger.homedIn(ledgerRows, stage.id());
                    if (homed > 0) {
                        counted.putObject("findings").put("count", homed).put("file", ledger.get().toAbsolutePath().toString());
                    }
                    stages.add(counted);
                    boolean stageClosed = record.stageClosed(sprint.name(), stage.id());
                    if (stage.getsRelease()) {
                        ObjectNode row = releases.addObject().put("sprint", sprint.name()).put("stage", stage.id());
                        boolean ordered = record.released(sprint.name(), stage.id());
                        row.put("state", ordered ? "ordered" : stageClosed ? "ready" : "waiting");
                        row.put("kind", "release");
                        row.put("runStopsHere", runStop.isPresent() && runStop.get().sprint().equals(sprint.name())
                            && runStop.get().stage().equals(stage.id()));
                        if (!ordered && stageClosed) {
                            waiting.add(row.deepCopy());
                        }
                    }
                    if (stageClosed) {
                        closed.addObject().put("sprint", sprint.name()).put("stage", stage.id());
                    }
                }
                progressOfSprint(shown, record, sprint);
            }
            // Where his release word binds: the barrier stage the record names, or the json null when every release stage is released.
            Optional<ProjectRecord.Attachment> barrier = record.barrierStage();
            if (barrier.isPresent()) {
                ObjectNode binding = snapshot.putObject("releaseWordBindsTo").put("sprint", barrier.get().sprint()).put("stage", barrier.get().stage());
                // What the release order ships, with the checkpoint of each shipped stage and the checks the shipped stages hold: the counting is StageProgress's.
                ArrayNode ships = binding.putArray("ships");
                ArrayNode checkpoints = binding.putArray("checkpoints");
                int checksPassed = 0;
                int checksEntered = 0;
                for (ProjectRecord.Attachment shipped : record.shippedStages()) {
                    Sprint owner = record.sprints().stream().filter(candidate -> candidate.name().equals(shipped.sprint())).findFirst().orElseThrow();
                    Stage stage = owner.stages().stream().filter(candidate -> candidate.id().equals(shipped.stage())).findFirst().orElseThrow();
                    ships.add(stage.id());
                    StageProgress progress = StageProgress.ofStage(record, held, owner, stage);
                    checksPassed += progress.passed();
                    checksEntered += progress.entered();
                    if (stage.checkpoint() != null && !stage.checkpoint().isEmpty()) {
                        checkpoints.addObject().put("stage", stage.id()).put("checkpoint", stage.checkpoint())
                            .put("passed", record.checkpointPassed(shipped));
                    }
                }
                binding.put("checksPassed", checksPassed).put("checksEntered", checksEntered);
            } else {
                snapshot.putNull("releaseWordBindsTo");
            }
            // What is not in the record yet: the sprints found in the plans folder and not imported. The loose plans of the ledger are no longer drawn.
            ObjectNode notYet = snapshot.putObject("notInTheRecordYet");
            notYet.put("count", foundSprints.size());
            notYet.putArray("plans");
            notAttachedPlansOf(snapshot, record);
            ArrayNode foundRows = notYet.putArray("sprints");
            foundSprints.forEach(sprint -> foundRow(foundRows.addObject(), record, held, sprint));
            // The orders, oldest first: each with the words the agent is given (read from the order, written nowhere else), why a waiting one does not run
            // now, and whether he can withdraw it.
            ArrayNode ordersShown = snapshot.putArray("orders");
            List<Order> heldOrders = record.orders();
            for (int at = 0; at < heldOrders.size(); at++) {
                Order order = heldOrders.get(at);
                ordersShown.addObject().put("id", order.id()).put("kind", order.kind().name()).put("state", order.state().name())
                    .put("subject", order.subject().isEmpty() ? null : order.subject())
                    .put("words", order.words()).put("waits", waitsOf(heldOrders, at, run)).put("withdrawable", order.notWithdrawable().isEmpty());
            }
            // The words of each kind before any order: read from Order.Kind#words at each snapshot, written nowhere else.
            ObjectNode orderWords = snapshot.putObject("orderWords");
            orderWords.put("IMPORT", Order.Kind.IMPORT.words(""));
            orderWords.put("STARTUP_DOCUMENT", Order.Kind.STARTUP_DOCUMENT.words(""));
            orderWords.put("RELEASE", Order.Kind.RELEASE.words(""));
            orderWords.put("REFRESH", Order.Kind.REFRESH.words(record.plansFolder().map(Object::toString).orElse("")));
            orderWords.put("SETUP", Order.Kind.SETUP.words(record.plansFolder().map(Object::toString).orElse("")));
            orderWords.put("CUT_AGAIN", Order.Kind.CUT_AGAIN.words(""));
            // The refresh: the one order that brings the status up to date, as waiting or running (in work), JSON null when none is asked.
            Optional<Order> refreshAsked = record.refreshAsked();
            if (refreshAsked.isPresent()) {
                snapshot.putObject("refresh").put("order", refreshAsked.get().id())
                    .put("state", refreshAsked.get().state() == Order.State.OPEN ? "running" : "waiting");
            } else {
                snapshot.putNull("refresh");
            }
            ArrayNode phaseWords = orderWords.putArray("PHASES");
            for (Sprint sprint : record.sprints()) {
                phaseWords.addObject().put("sprint", sprint.name()).put("words", Order.Kind.PHASES.words(sprint.name()));
            }
            // The run: the chat that runs (null when none), paused or not, Team or Single.
            ObjectNode runNode = snapshot.putObject("run");
            if (run.chat() == null) {
                runNode.putNull("chat");
            } else {
                runNode.put("chat", run.chat());
            }
            runNode.put("paused", run.paused()).put("mode", run.mode());
            // The marks of the paths of each sprint's folder and documents: computed in PathMarks and nowhere else.
            PathMarks.write(snapshot, record, run);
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

    /**
     * Why the order at {@code at} does not run now, when it waits: no chat is open; else a turn runs; else an order for work stands in work before it
     * (the rule {@link ProjectRecord#orderToHandOn} holds the next order by); else nothing, the empty text. An order that does not wait has none.
     */
    private static String waitsOf(List<Order> orders, int at, RunBlock run) {
        if (orders.get(at).state() != Order.State.WAITING) {
            return "";
        }
        if (!run.open()) {
            return NO_CHAT_IS_OPEN;
        }
        if (run.turnRuns()) {
            return A_TURN_RUNS;
        }
        for (int before = 0; before < at; before++) {
            if (orders.get(before).workInProgress()) {
                return AN_ORDER_IS_IN_WORK_BEFORE_IT;
            }
        }
        return "";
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

    /**
     * One stage with its marks, its release block, and its bar counted from the plans under it. Its key {@code noPlan} is the sprint's own sentence
     * {@link Sprint#whyNoPlan} for why no approved plan holds the stage, unchanged, and JSON null when one does.
     */
    private static ObjectNode stageOf(ProjectRecord record, Map<PlanId, PlanLedger.PlanView> held, Sprint sprint, Stage stage) {
        ObjectNode shown = PlanLedger.JSON.createObjectNode();
        shown.put("id", stage.id()).put("order", stage.order()).put("title", stage.title()).put("origin", stage.origin());
        shown.put("checkpoint", stage.checkpoint()).put("mark", stage.toDo().marked()).put("phase", stage.phase());
        shown.put("checkpointSummary", CheckpointSummary.pathOf(record, sprint, stage).map(path -> path.toAbsolutePath().toString()).orElse(null));
        String served = stage.serves().deliverable();
        shown.putObject("serves").put("deliverable", served.isEmpty() ? null : served).put("fix", stage.serves().fixed());
        ObjectNode release = shown.putObject("release");
        release.put("advice", stage.releaseAdvice()).put("reason", stage.releaseReason());
        Optional<ProjectRecord.ReleaseChoice> choice = stage.releaseChoice();
        release.put("choice", choice.map(chosen -> chosen.release() ? "yes" : "no").orElse(null));
        release.put("row", stage.getsRelease());
        ArrayNode plans = PlanLedger.JSON.createArrayNode();
        List<PlanId> under = record.plansUnder(sprint.name(), stage.id());
        StageProgress progress = StageProgress.ofStage(record, held, sprint, stage);
        for (PlanId id : under) {
            if (held.get(id) == null) {
                continue;
            }
            planRow(plans.addObject(), record, held, id);
        }
        shown.putObject("bar").put("passed", progress.passed()).put("entered", progress.entered());
        shown.put("running", progress.running());
        shown.put("noPlan", sprint.whyNoPlan(stage).orElse(null));
        shown.set("plans", plans);
        // 28i S2 2.2: the findings whose home is this stage, in the order entered, under recordFindings (the key findings is the ledger count of R1.2); their bar is kept apart from the bar of the plans.
        ArrayNode findings = shown.putArray("recordFindings");
        int seenLive = 0;
        int homed = 0;
        for (SprintFinding finding : sprint.findings()) {
            if (!finding.home().equals(stage.id())) {
                continue;
            }
            homed++;
            seenLive += finding.state() == SprintFinding.State.SEEN_LIVE ? 1 : 0;
            findings.addObject().put("id", finding.id()).put("sourceSeat", finding.sourceSeat()).put("sourceKind", finding.sourceKind())
                .put("text", finding.text()).put("state", finding.state().name()).put("enteredAt", finding.enteredAt().toString());
        }
        shown.putObject("findingsBar").put("done", seenLive).put("homed", homed);
        Optional<AuditDisplay> checkpointAudit = record.stageAudit(sprint.name(), stage.id());
        if (checkpointAudit.isPresent()) {
            ObjectNode auditRow = shown.putObject("audit");
            writeAudit(auditRow, checkpointAudit.get());
            writeSkipped(auditRow, record.stageSkip(sprint.name(), stage.id()));
            Optional<ProjectRecord.Lock> lock = record.stageLockOf(sprint.name(), stage.id());
            shown.put("lock", lock.map(ProjectRecord.Lock::sentence).orElse(null));
            shown.set("lockHire", lock.isPresent() ? lock.get().hireCall() : shown.nullNode());
        }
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

    /**
     * The audit drawn as skipped (28i R1.3 S4 group B): under {@code skipped} his words, the date and the how of the override that skipped it
     * ({@code VIEW} for his right-click, {@code TYPED_WORD} for a typed override, {@code CHAT} for his sign-off typed in the chat). The key is absent
     * where the audit is not skipped.
     */
    private static void writeSkipped(ObjectNode audit, Optional<ProjectRecord.Override> skipped) {
        skipped.ifPresent(override -> audit.putObject("skipped").put("words", override.words()).put("at", override.at().toString())
            .put("how", override.how().name()));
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
        row.put("awaitsSignature", audit.awaitsSignature());
    }

    /** One sprint found in the plans folder and not yet imported: its name, its five documents, its stages counted, its progress and its unread names. */
    private static void foundRow(ObjectNode row, ProjectRecord record, Map<PlanId, PlanLedger.PlanView> held, Sprint sprint) {
        row.put("name", sprint.name());
        ProjectRecord.Documents documents = sprint.documents();
        row.putObject("documents").put("raw", documents.raw()).put("brainstorm", documents.brainstorm()).put("spec", documents.spec())
            .put("plan", documents.plan()).put("design", documents.design());
        SprintProgress progress = sprint.progress(held);
        SprintProgress.Row whole = progress.whole();
        row.put("stageCount", sprint.stages().size());
        row.putObject("progress").put("entered", whole.total()).put("passed", whole.passed());
        row.put("otherHeadings", sprint.otherHeadings());
        rowsOf(row.putArray("rows"), progress);
        counted(row.putObject("whole"), whole);
        ArrayNode unread = row.putArray("unread");
        sprint.unread().forEach(unread::add);
        ArrayNode unplaced = row.putArray("unplaced");
        sprint.unplaced().forEach(unplaced::add);
        phasesOf(row.putArray("phases"), record, sprint, false);
        ArrayNode deliverables = row.putArray("deliverables");
        sprint.deliverables().forEach(deliverables::add);
    }

    /**
     * Writes {@code releaseState} on the sprint's release progress row: "released" when every release stage is published, else
     * "waits for you" when the first unpublished release stage is closed, else "after &lt;stage&gt;" naming that stage. A stage is published
     * only when a release order bound to it is USED; an OPEN order does not publish it. The word comes from the record, never from the percent. Only the release row carries the key; a sprint with no release stage gets none.
     *
     * @param shown  the sprint's snapshot row, whose {@code progress} array is already written
     * @param record the record the sprint belongs to; only read
     * @param sprint the sprint whose release row gets the key
     */
    private static void writeReleaseState(ObjectNode shown, ProjectRecord record, Sprint sprint) {
        if (sprint.stages().stream().noneMatch(Stage::getsRelease)) {
            return;
        }
        Optional<Stage> unpublished = sprint.stages().stream().filter(Stage::getsRelease)
            .filter(stage -> record.releaseOrders().stream().noneMatch(order -> order.sprint().equals(sprint.name())
                && order.stage().equals(stage.id()) && order.state() == ReleaseOrder.State.USED))
            .findFirst();
        String state = unpublished.isEmpty() ? "released"
            : record.stageClosed(sprint.name(), unpublished.get().id()) ? "waits for you" : "after " + unpublished.get().id();
        for (var row : shown.path("progress")) {
            if (row.path("row").asText().equals("release")) {
                ((ObjectNode) row).put("releaseState", state);
            }
        }
    }

    /**
     * Writes the progress of one sprint into {@code into}, the same rows the project page draws: {@code progress} (one row per
     * {@link SprintProgress#rows()}, the release row with {@code releaseState} when the sprint has a release stage) and {@code whole}, the
     * sprint's own figure. Counted over the record's held plans under the record's lock, so the snapshot and the status answer cannot differ.
     *
     * @param into   the object that receives the keys {@code progress} and {@code whole}
     * @param record the record the sprint belongs to; only read
     * @param sprint the sprint to count
     */
    public static void progressOfSprint(ObjectNode into, ProjectRecord record, Sprint sprint) {
        synchronized (record) {
            Map<PlanId, PlanLedger.PlanView> held = StageProgress.held(record);
            progressOf(into, sprint.progress(held));
            writeReleaseState(into, record, sprint);
        }
    }

    /**
     * Writes the key {@code notAttachedPlans} into {@code into}: an array with one object per plan the record holds under no stage, in the
     * order {@link ProjectRecord#notAttached()} answers, each with {@code planId} (the plan id's text) and {@code name} (the name the ledger
     * marks the plan with, the empty text when it has no marks).
     *
     * @param into   the object that receives the array
     * @param record the record whose unattached plans are written; only read
     */
    public static void notAttachedPlansOf(ObjectNode into, ProjectRecord record) {
        ArrayNode plans = into.putArray("notAttachedPlans");
        for (PlanId plan : record.notAttached()) {
            plans.addObject().put("planId", plan.toString())
                .put("name", record.ledger().marks(plan).map(PlanMarks::name).orElse(""));
        }
    }

    /**
     * The progress of a sprint as the project page draws it: {@code progress}, one row per {@link SprintProgress#rows()}, and {@code whole}. The
     * percent is the engine's own, so every host shows the same number, JSON null for a row with no steps; {@code changedAt} and {@code changedBy}
     * are JSON null until the record says when and by whom a row last moved.
     */
    private static void progressOf(ObjectNode into, SprintProgress progress) {
        rowsOf(into.putArray("progress"), progress);
        counted(into.putObject("whole"), progress.whole());
    }

    /** The rows of a sprint's progress written into {@code rows}, one object each: its kind, its name, its counts and the stages it counts. */
    private static void rowsOf(ArrayNode rows, SprintProgress progress) {
        for (SprintProgress.Row row : progress.rows()) {
            ObjectNode shown = rows.addObject();
            shown.put("row", row.kind()).put("name", row.name());
            counted(shown, row);
            ArrayNode stages = shown.putArray("stages");
            row.stages().forEach(stages::add);
        }
    }

    /** The counts of one row, with its percent, its words and the keys of who changed it last, which are null for now. */
    private static void counted(ObjectNode into, SprintProgress.Row row) {
        into.put("passed", row.passed()).put("total", row.total());
        if (row.percent() == null) {
            into.putNull("percent");
        } else {
            into.put("percent", row.percent().intValue());
        }
        if (row.changedAt() == null) {
            into.putNull("changedAt");
            into.putNull("changedBy");
        } else {
            into.put("changedAt", row.changedAt().toString());
            into.put("changedBy", row.changedBy().intValue());
        }
        into.put("said", row.saidWithChange());
    }

    /**
     * His phases of a sprint, in the sprint's order, one row each: the name and the phase's plan document (the empty text when the sprint's plan holds its
     * stages). With {@code withApproval} a row says too whether the plan that holds the phase is approved, as {@link Sprint#planOf} decides it: the phase's own
     * plan when it has one, else the sprint's plan. For a phase with a plan of its own in a sprint that is not CLOSED the row carries {@code lock} (the lock's
     * sentence) and {@code lockHire} (the agents' hire call), each JSON null when nothing locks the plan, as the SPEC and PLAN rows of the sprint do.
     */
    private static void phasesOf(ArrayNode into, ProjectRecord record, Sprint sprint, boolean withApproval) {
        for (ProjectRecord.Phase phase : sprint.phases()) {
            ObjectNode row = into.addObject();
            row.put("name", phase.name()).put("plan", phase.planDocument());
            if (withApproval) {
                boolean own = !phase.planDocument().isEmpty();
                row.put("approved", own ? phase.approved() != null : sprint.documentStep(DocumentStep.PLAN).state() == ProjectRecord.DocumentStepState.DONE);
                if (own && sprint.standing() != Sprint.Standing.CLOSED) {
                    Optional<ProjectRecord.Lock> lock = record.phaseLockOf(sprint.name(), phase.name());
                    row.put("lock", lock.map(ProjectRecord.Lock::sentence).orElse(null));
                    row.set("lockHire", lock.isPresent() ? lock.get().hireCall() : row.nullNode());
                }
            }
        }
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
