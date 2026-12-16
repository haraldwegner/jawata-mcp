package org.jawata.mcp.learn;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;

import org.jawata.mcp.agent.Channel;
import org.jawata.mcp.learn.ProjectRecord.Sprint.Standing;
import org.jawata.mcp.learn.RecordPublisher.PushState;
import org.jawata.mcp.step.PlanId;

import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * The project's record (28i 1.3, part A): the aggregate root that holds the sprints of the project, each with its phases and its stages, and
 * owns the {@link PlanLedger} the work plans are entered into and the {@link PlanRecordFile} the ledger is kept in. A stage may be added by any
 * caller and enters unmarked; marking it, choosing whether it gets a release and removing it are the person's, so each takes the
 * {@link Channel} the call arrived on and is refused from any channel but {@link Channel#HOST}. The state is held in memory in this part.
 */
public final class ProjectRecord {

    /** The name of the record's file in a plans folder. */
    private static final String RECORD_FILE = "project-control.json";

    /** What the push state reads before the record published anything, and again when his command moved it to another plans folder. */
    private static final PushState NOTHING_PUBLISHED = new RecordPublisher.PushState(RecordPublisher.NOT_PUBLISHED,
        "no plans repository handed over", "");

    /** The phases of a sprint, in the order a sprint goes through them. */
    public enum DocumentStep { BRAINSTORM, SPEC, AUDIT, SIGN_OFF, DESIGN, PLAN }

    /** How far a phase has got. */
    public enum DocumentStepState { NOT_STARTED, IN_PROGRESS, DONE }

    /**
     * One phase of a sprint: its document, how far it has got and, once he signed it off, the version he signed.
     *
     * @param document the path of the phase's document, or the empty string when it has none
     * @param state    how far the phase has got
     * @param signed   the version of the document he signed off, or null when the phase was never signed off through {@code sign_off}
     */
    public record DocumentStepEntry(String document, DocumentStepState state, Signed signed) {

        /**
         * The version of a phase's document as he signed it off; it is kept for as long as the sprint lives, where the command history keeps
         * only its last entries.
         *
         * @param sha256 the SHA-256 (hex) of the document's bytes at the moment he signed
         * @param at     when he signed
         */
        public record Signed(String sha256, Instant at) {
        }

        /** A phase entry with no signed version: the phase was not signed off through {@code sign_off}. */
        public DocumentStepEntry(String document, DocumentStepState state) {
            this(document, state, null);
        }
    }

    /**
     * The documents a sprint was made with; the empty string means the sprint has none of that kind.
     *
     * @param raw        the path of the sprint's raw working document
     * @param brainstorm the path of the brainstorm document
     * @param spec       the path of the spec document
     * @param plan       the path of the plan document
     * @param design     the path of the design document
     */
    public record Documents(String raw, String brainstorm, String spec, String plan, String design) {

        /** No documents: five empty strings. */
        public static Documents none() {
            return new Documents("", "", "", "", "");
        }
    }

    /**
     * One stage of a sprint found in the plans folder, as the importer read it.
     *
     * @param id            the stage's id
     * @param after         the id of the stage it comes after, or the empty string
     * @param title         the stage's title
     * @param origin        where the stage came from
     * @param checkpoint    the checkpoint the stage belongs to, or the empty string
     * @param releaseAdvice whether the plan advises a release for the stage
     * @param releaseReason why the plan advises (or does not advise) a release
     * @param repositories  the repositories a release of the stage touches
     */
    public record FoundStage(String id, String after, String title, String origin, String checkpoint, boolean releaseAdvice,
        String releaseReason, List<String> repositories) {
    }

    /**
     * One audit file of a sprint found in the plans folder.
     *
     * @param gate       the gate the audit belongs to
     * @param checkpoint the checkpoint, for the CHECKPOINT gate only
     * @param file       the path of the audit file
     * @param round      the round the audit took, or 0 for the next round
     */
    public record FoundAudit(Audit.Gate gate, String checkpoint, String file, int round) {
    }

    /**
     * One sign-off file of a phase of a sprint found in the plans folder.
     *
     * @param step the phase the file signs off
     * @param file  the path of the sign-off file
     */
    public record FoundSignOff(DocumentStep step, String file) {
    }

    /**
     * A sign-off file of a phase that was imported and is held until he signs the import.
     *
     * @param step   the phase the file signs off
     * @param file    the path of the sign-off file
     * @param fileSha the SHA-256 (hex) of the file's bytes as it was when imported
     */
    public record ImportedSignOff(DocumentStep step, String file, String fileSha) {
    }

    /**
     * The person's to-do mark of a stage: the range of work the engine goes on with is what he marked.
     *
     * @param marked whether the stage is marked to be done
     * @param at     when the mark was last set or removed, or null when it never was
     */
    public record ToDo(boolean marked, Instant at) {
    }

    /**
     * @param release whether he chose that the stage gets a release
     * @param at      when he chose
     */
    public record ReleaseChoice(boolean release, Instant at) {
    }

    /** The row of a stage that gets a release, in the sprint's release stages. */
    public record ReleaseStage(String stageId) {
    }

    /**
     * @param stageId the id of the stage that was removed
     * @param at      when he removed it
     */
    public record Removal(String stageId, Instant at) {
    }

    /** Where a work plan hangs: the sprint and the stage of it. */
    public record Attachment(String sprint, String stage) {
    }

    /**
     * One step of a sprint that waits for an audit before it goes on, as the key of the audit that opens it: the gate and, for a checkpoint, its name.
     *
     * @param gate       the gate whose latest audit the step reads
     * @param checkpoint the checkpoint's name for the CHECKPOINT gate, the empty string for the others
     */
    public record AuditStep(Audit.Gate gate, String checkpoint) {

        /** The spec's sign-off: its raw to spec audit. */
        public static AuditStep spec() {
            return new AuditStep(Audit.Gate.RAW_SPEC, "");
        }

        /** The plan's approval: its spec to plan audit. */
        public static AuditStep plan() {
            return new AuditStep(Audit.Gate.SPEC_PLAN, "");
        }

        /** The checkpoint of that name; a null name reads as the empty string. */
        public static AuditStep checkpoint(String checkpoint) {
            return new AuditStep(Audit.Gate.CHECKPOINT, checkpoint == null ? "" : checkpoint);
        }

        /** What opens the subject of a plan step that is of one phase's own plan; this text is built and read only in this record. */
        private static final String OF_A_PHASE = "phase:";

        /**
         * The approval of the plan of the phase of that name: that plan's own spec to plan audit. A phase here is the person's, a slice of
         * several stages. A blank name is the sprint's plan, {@link #plan()}.
         */
        public static AuditStep plan(String phase) {
            return phase == null || phase.isBlank() ? plan() : new AuditStep(Audit.Gate.SPEC_PLAN, OF_A_PHASE + phase);
        }

        /** The phase whose own plan this step is of; empty for every other step, the sprint's plan among them. */
        public Optional<String> phase() {
            boolean ofAPhase = gate == Audit.Gate.SPEC_PLAN && checkpoint != null && checkpoint.startsWith(OF_A_PHASE);
            return ofAPhase ? Optional.of(checkpoint.substring(OF_A_PHASE.length())) : Optional.empty();
        }
    }

    /**
     * His override of one step's audit lock (28i R1.1 P105): he let the step go on without a counting audit of the version it was given on.
     * It is held on the sprint, not in the command history, because a step with no audit has no audit row to carry it.
     *
     * @param step    the step whose lock he overrode
     * @param version the SHA-256 of the document the step would sign or approve then, the empty string when it had none; the override holds for that version only
     * @param at      when he overrode it
     * @param how     how he gave it: the view's button or the typed word
     * @param words   the question he confirmed, or the words he typed
     */
    public record Override(AuditStep step, String version, Instant at, ReleaseOrder.How how, String words) {
    }

    private final PlanLedger ledger;
    private final PlanRecordFile file;
    private final Clock clock;
    private final Map<String, Sprint> sprints = new LinkedHashMap<>();
    private final Map<PlanId, Attachment> attachments = new LinkedHashMap<>();
    private static final int HISTORY_LIMIT = 200;
    private final List<CommandEntry> history = new ArrayList<>();
    /** Every order of his, oldest first, each in its envelope; an order to release is the envelope around its release order (28i R1.1 E5a). */
    private final List<Order> orders = new ArrayList<>();
    private final java.util.List<Runnable> listeners = new java.util.concurrent.CopyOnWriteArrayList<>();
    private volatile ObjectNode shape;
    private volatile String fileState = "in memory: no file";
    /** Whether the record's control file is in a plans folder, the one the host handed over or the one he named since, whatever {@link #fileState} says about reading it. */
    private volatile boolean keptInPlansFolder;
    private volatile Path controlFile;
    private volatile RecordPublisher publisher;
    /** How the record gets a publisher for a plans folder; the engine hands it over ({@link #publishBy}), and until then no folder has one. */
    private volatile java.util.function.Function<Path, Optional<RecordPublisher>> publishers = folder -> Optional.empty();
    /** Those who may hold a run of the marked stages over this record, each asked for the run it holds now ({@link #runHeldBy}). */
    private final java.util.List<java.util.function.Supplier<Run>> runHolders = new java.util.concurrent.CopyOnWriteArrayList<>();
    private volatile RecordPublisher.PushState pushed = NOTHING_PUBLISHED;
    /** The stages (sprint and stage id) the record has read closed and told the publisher about, so each is published once; guarded by the record's lock. */
    private final java.util.Set<String> announcedClosed = new java.util.HashSet<>();
    /** The latest of the checks that follow a change of a plan, each started after the one before it ended; guarded by {@link #closingTurn}. */
    private java.util.concurrent.CompletableFuture<Void> closing = java.util.concurrent.CompletableFuture.completedFuture(null);
    private final Object closingTurn = new Object();

    /** The record over {@code ledger} and the {@code file} it is kept in. */
    public ProjectRecord(PlanLedger ledger, PlanRecordFile file) {
        this(ledger, file, Clock.systemUTC());
    }

    ProjectRecord(PlanLedger ledger, PlanRecordFile file, Clock clock) {
        this.ledger = ledger;
        this.file = file;
        this.clock = clock;
    }

    /** A record whose ledger keeps the sprint plans in {@code planFile}. */
    public static ProjectRecord keptIn(Path planFile) {
        PlanLedger kept = new PlanLedger(planFile);
        return new ProjectRecord(kept, kept.getPlanRecordFile());
    }

    /** A record whose ledger keeps its plans in memory only. */
    public static ProjectRecord inMemory() {
        PlanLedger kept = new PlanLedger();
        return new ProjectRecord(kept, kept.getPlanRecordFile());
    }

    /**
     * A record kept in {@code controlFile}: what the file holds is restored into it, and each change to it is saved there; when {@code controlFile} does not exist yet and the old plan file {@code oldLedgerFile} does, the old file's
     * plans are read into the record once, not attached to any stage, and the old file is left as it is.
     */
    public static ProjectRecord keptInFile(Path controlFile, Path oldLedgerFile) {
        PlanLedger kept = new PlanLedger();
        ProjectRecord record = new ProjectRecord(kept, kept.getPlanRecordFile());
        if (oldLedgerFile != null && !Files.isRegularFile(controlFile) && Files.isRegularFile(oldLedgerFile)) {
            record.file.readOldLedger(kept, oldLedgerFile);
        }
        record.file.keepRecord(record, controlFile);
        record.controlFile = controlFile;
        record.newlyClosed();
        return record;
    }

    /** Saves the record to its file after a change of the record, then tells the listeners; a record with no file keeps nothing. */
    private void changed() {
        file.saveRecord(this);
        announce();
    }

    /** Saves the record to its file without telling the listeners: the first save of a command, whose history entry is saved and told next. */
    private void save() {
        file.saveRecord(this);
    }

    /**
     * Hands the saved file to the publisher after a meaningful change; what it answers is the push state. A publisher that throws never undoes
     * the change: the push state then says the push was refused, with the exception's message. A record with no publisher or no file publishes nothing.
     * A stage that reads closed for the first time as this change is published goes into the same commit, named at the end of its message (28i R1.1 F8).
     */
    private void publish(String message) {
        List<String> closed = newlyClosed();
        String told = closed.isEmpty() ? message : message + "; " + String.join("; ", closed);
        RecordPublisher target = publisher;
        Path saved = controlFile;
        if (target == null || saved == null) {
            return;
        }
        try {
            pushed = target.publish(saved, told);
        } catch (RuntimeException failure) {
            pushed = new RecordPublisher.PushState(RecordPublisher.PUSH_REFUSED,
                failure.getMessage() == null ? failure.toString() : failure.getMessage(), "");
        }
    }

    /**
     * The words that name each stage that reads closed ({@link #stageClosed}) and that the record has not announced yet, "stage S1 closed in sprint 28p";
     * each such stage is noted as announced, so a stage is named once, when it first reads closed, and not again at the next change, audit or snapshot.
     * Called with no publisher too, and when a record is restored from its file, so what already reads closed then is not published afterwards.
     */
    private synchronized List<String> newlyClosed() {
        List<String> words = new ArrayList<>();
        for (Sprint held : sprints.values()) {
            for (Stage stage : held.stages) {
                String key = held.name + "\u0000" + stage.id();
                if (!announcedClosed.contains(key) && stageClosed(held.name, stage.id())) {
                    announcedClosed.add(key);
                    words.add("stage " + stage.id() + " closed in sprint " + held.name);
                }
            }
        }
        return words;
    }

    /**
     * Publishes the stages that read closed for the first time now, in one commit of the saved file, for a change that has no publish of its own (a
     * plan attached, a plan's check passed); nothing when no stage closed.
     */
    private synchronized void publishClosedStages() {
        List<String> closed = newlyClosed();
        if (!closed.isEmpty()) {
            publish(String.join("; ", closed));
        }
    }

    /** What the sprints held when the record last changed, for the file to write beside the plans when only a plan changed; null before. */
    ObjectNode shape() {
        return shape;
    }

    void holdShape(ObjectNode held) {
        this.shape = held;
    }

    /** The ledger the work plans are entered into. */
    public PlanLedger ledger() {
        return ledger;
    }

    PlanRecordFile file() {
        return file;
    }

    /** The sprint of that name; it is created when the record holds none of that name. */
    public synchronized Sprint addSprint(String name) {
        return enter(name, Documents.none(), Sprint.Standing.OPEN, "");
    }

    /**
     * The one place that makes a sprint: the sprint of that name is got or made. A sprint made now takes the standing; documents that are
     * given (not {@link Documents#none()}) become the sprint's documents with the paths of its brainstorm, spec and plan phases, and the
     * start-up document it was cut from. The record changes when the sprint is new or documents were given, and it is announced only when new.
     */
    private Sprint enter(String name, Documents documents, Standing standing, String cutFrom) {
        boolean added = !sprints.containsKey(name);
        Sprint sprint = sprints.computeIfAbsent(name, Sprint::new);
        boolean given = !documents.equals(Documents.none());
        if (added) {
            sprint.standing = standing;
        }
        if (given) {
            sprint.documents = documents;
            sprint.cutFrom = cutFrom;
            putDocumentStep(sprint, DocumentStep.BRAINSTORM, documents.brainstorm());
            putDocumentStep(sprint, DocumentStep.SPEC, documents.spec());
            putDocumentStep(sprint, DocumentStep.PLAN, documents.plan());
        }
        if (added || given) {
            changed();
        }
        if (added) {
            publish("sprint " + name + " added");
        }
        return sprint;
    }

    private static void putDocumentStep(Sprint sprint, DocumentStep phase, String document) {
        if (!document.isEmpty()) {
            sprint.documentSteps.put(phase, new DocumentStepEntry(document, DocumentStepState.NOT_STARTED));
        }
    }

    /** The sprint of that name, or empty when the record holds none. */
    public synchronized Optional<Sprint> sprint(String name) {
        return Optional.ofNullable(sprints.get(name));
    }

    /** The sprints, in the order they were added. */
    public synchronized List<Sprint> sprints() {
        return List.copyOf(sprints.values());
    }

    /** The sprint that holds a stage of that id, or empty when none does or when more than one sprint does. */
    public synchronized Optional<String> sprintOfStage(String stageId) {
        List<String> holding = sprints.values().stream().filter(sprint -> sprint.stage(stageId).isPresent()).map(Sprint::name).toList();
        return holding.size() == 1 ? Optional.of(holding.get(0)) : Optional.empty();
    }

    /** Hangs the sprint plan under a stage of a sprint; refused (false) for an unknown plan, sprint or stage. */
    public synchronized boolean attach(PlanId plan, String sprint, String stageId) {
        Sprint held = sprints.get(sprint);
        if (ledger.marks(plan).isEmpty() || held == null || held.stage(stageId).isEmpty()) {
            return false;
        }
        attachments.put(plan, new Attachment(sprint, stageId));
        changed();
        publishClosedStages();
        return true;
    }

    /** The plans hanging under that stage of that sprint, oldest first. */
    public synchronized List<PlanId> plansUnder(String sprint, String stageId) {
        Attachment wanted = new Attachment(sprint, stageId);
        return sprintPlans().stream().filter(id -> wanted.equals(attachments.get(id))).toList();
    }

    /** The sprint plans of the ledger that hang under no stage, oldest first. */
    public synchronized List<PlanId> notAttached() {
        return sprintPlans().stream().filter(id -> !attachments.containsKey(id)).toList();
    }

    /** The sprint plans the ledger holds (the plans entered with plan_steps, not a hire's own), oldest first. */
    private List<PlanId> sprintPlans() {
        return ledger.view().stream().map(PlanLedger.PlanView::id).filter(id -> ledger.marks(id).isPresent()).toList();
    }

    /**
     * A phase of a sprint, in the person's meaning: a named slice of several of the sprint's stages. A phase may carry a plan document of its
     * own; the stages of a phase without one are held by the sprint's plan.
     *
     * @param name         the phase's name, used once in its sprint
     * @param planDocument the path of the phase's own plan document, or the empty string when the sprint's plan holds its stages
     * @param approved     the version of the phase's own plan as he approved it, or null while it is not approved
     */
    public record Phase(String name, String planDocument, DocumentStepEntry.Signed approved) {
    }

    /**
     * The plan that holds a stage: the plan document of the stage's phase when the phase carries one of its own, else the sprint's plan document.
     *
     * @param document the path of that plan document; the empty string when neither the phase nor the sprint names one
     * @param approved whether he approved that plan
     * @param phase    the name of the phase whose own plan this is, or the empty string when it is the sprint's plan
     */
    public record PlanOf(String document, boolean approved, String phase) {
    }

    /** One stage of a sprint. */
    public static final class Stage {

        /** The name of the phase the stage is in; the empty string when its sprint is not cut into phases or the stage is in none. */
        private String phase = "";
        private final String id;
        private final String title;
        private final String origin;
        private final String checkpoint;
        private final boolean releaseAdvice;
        private final String releaseReason;
        private final List<String> repositories;
        private int order;
        private ReleaseChoice releaseChoice;
        private ToDo toDo = new ToDo(false, null);

        Stage(String id, String title, String origin, String checkpoint, boolean releaseAdvice, String releaseReason, List<String> repositories) {
            this.repositories = repositories == null ? List.of() : List.copyOf(repositories);
            this.id = id;
            this.title = title;
            this.origin = origin;
            this.checkpoint = checkpoint;
            this.releaseAdvice = releaseAdvice;
            this.releaseReason = releaseReason == null ? "" : releaseReason;
        }

        /** The name of the phase this stage is in; the empty string when its sprint is not cut into phases or the stage is in none. */
        public String phase() {
            return phase;
        }

        public String id() {
            return id;
        }

        public String title() {
            return title;
        }

        /** His quoted words, the finding ids, or "from the plan": on whose word the stage exists. */
        public String origin() {
            return origin;
        }

        public String checkpoint() {
            return checkpoint;
        }

        /** The place of the stage in its sprint, counted from 0. */
        public int order() {
            return order;
        }

        /** Whether the plan advises a release for this stage. */
        public boolean releaseAdvice() {
            return releaseAdvice;
        }

        /** What he chose about the release, or empty while he has not. */
        public Optional<ReleaseChoice> releaseChoice() {
            return Optional.ofNullable(releaseChoice);
        }

        /** Whether the stage gets a release: his choice, or the plan's advice while he has not chosen. */
        public boolean getsRelease() {
            return releaseChoice == null ? releaseAdvice : releaseChoice.release();
        }

        /** His to-do mark of the stage. */
        public ToDo toDo() {
            return toDo;
        }

        /**
         * Makes the plan's release advice his choice for this stage, at the clock's instant, when he has made none yet: what the approval of
         * the plan that holds the stage means for it. A choice he made himself stands, and the clock is then not read.
         */
        void chooseAsAdvised(Clock clock) {
            if (releaseChoice == null) {
                releaseChoice = new ReleaseChoice(releaseAdvice, clock.instant());
            }
        }

        /** Puts back what the file held of his decisions on the stage; the file is the only caller, and it saves nothing while it does. */
        void restoreDecisions(ToDo restoredToDo, ReleaseChoice restoredChoice) {
            this.toDo = restoredToDo;
            this.releaseChoice = restoredChoice;
        }

        /** The repositories this stage ships, each as the absolute normalized path of its folder; empty when the stage names none. */
        public List<String> repositories() {
            return repositories;
        }

        /** Why the plan advises (or does not advise) a release for this stage, in the words it was given; empty when none was given. */
        public String releaseReason() {
            return releaseReason;
        }
    }

    /** One sprint of the project: its phases, its stages in order and its release stages. */
    public final class Sprint {

        /** Where a sprint stands in the project: found in the plans folder, imported, open, or closed. */
        public enum Standing { FOUND, IMPORTED, OPEN, CLOSED }

        private final String name;
        private Standing standing = Standing.OPEN;
        private Documents documents = Documents.none();
        private String cutFrom = "";
        private final Map<DocumentStep, DocumentStepEntry> documentSteps = new EnumMap<>(DocumentStep.class);
        private final List<Stage> stages = new ArrayList<>();
        private final List<Removal> removals = new ArrayList<>();
        private final List<Audit> audits = new ArrayList<>();
        private final List<ImportedSignOff> importedSignOffs = new ArrayList<>();
        private final List<String> unread = new ArrayList<>();
        private final List<Override> overrides = new ArrayList<>();
        /** What the sprint delivers, in the spec's words. A sprint may have deliverables and no stages. */
        private final List<String> deliverables = new ArrayList<>();
        /** The phases the sprint is cut into, in their order; empty for a sprint that is not cut into phases. */
        private final List<Phase> phases = new ArrayList<>();

        Sprint(String name) {
            this.name = name;
        }

        public String name() {
            return name;
        }

        /**
         * The phase's document and its state, worked out now: DONE when it was signed off (the one state that is stored); for AUDIT the state worked out from
         * the audits ({@link #auditStepState()}), whatever state is stored for it; else IN_PROGRESS when the phase has a document that exists and is no longer the template ({@link SprintFolders#untouched}),
         * and NOT_STARTED when it has none, it is missing or it is still the template. A phase nobody set is not started and has no document.
         */
        public DocumentStepEntry documentStep(DocumentStep phase) {
            synchronized (ProjectRecord.this) {
                DocumentStepEntry stored = documentSteps.getOrDefault(phase, new DocumentStepEntry("", DocumentStepState.NOT_STARTED));
                if (phase == DocumentStep.AUDIT) {
                    return new DocumentStepEntry(stored.document(), auditStepState());
                }
                if (stored.state() == DocumentStepState.DONE) {
                    return stored;
                }
                return new DocumentStepEntry(stored.document(), hasBeenEdited(stored.document()) ? DocumentStepState.IN_PROGRESS : DocumentStepState.NOT_STARTED);
            }
        }

        /**
         * The state of the AUDIT phase, worked out from the audits and never from the stored state: NOT_STARTED with no RAW_SPEC audit; DONE when
         * the latest RAW_SPEC audit counts, signs off, and saw the spec as it is now (its audited sha is not empty and equals the sha of the
         * SPEC phase's document now); IN_PROGRESS otherwise.
         */
        private DocumentStepState auditStepState() {
            Optional<Audit> latest = auditFor(Audit.Gate.RAW_SPEC, "");
            if (latest.isEmpty()) {
                return DocumentStepState.NOT_STARTED;
            }
            Audit audit = latest.get();
            boolean signedOffTheCurrentSpec = audit.counts() && audit.verdict() == Audit.Verdict.SIGN_OFF && !audit.auditedSha().isEmpty()
                && audit.auditedSha().equals(shaOfDocument(documentStep(DocumentStep.SPEC).document()));
            return signedOffTheCurrentSpec ? DocumentStepState.DONE : DocumentStepState.IN_PROGRESS;
        }

        /** Whether the document is a file that exists and holds more than the template; false for no document or an unreadable path. */
        private boolean hasBeenEdited(String document) {
            if (document.isEmpty()) {
                return false;
            }
            try {
                Path file = Path.of(document);
                return Files.isRegularFile(file) && !SprintFolders.untouched(file);
            } catch (RuntimeException invalidPath) {
                return false;
            }
        }

        /** Records the document and the state of a phase. */
        void setDocumentStep(DocumentStep phase, String document, DocumentStepState state) {
            synchronized (ProjectRecord.this) {
                documentSteps.put(phase, new DocumentStepEntry(document, state));
                changed();
            }
        }

        /** What of this sprint waits for his sign-off or his approval: the sentence, or empty when nothing does. */
        public Optional<String> waitsForHim() {
            synchronized (ProjectRecord.this) {
                DocumentStepEntry spec = documentStep(DocumentStep.SPEC);
                if (spec.state() == DocumentStepState.IN_PROGRESS) {
                    return Optional.of("the spec of " + name + " waits for your sign-off");
                }
                DocumentStepEntry plan = documentStep(DocumentStep.PLAN);
                if (plan.state() == DocumentStepState.IN_PROGRESS) {
                    return Optional.of("the plan of " + name + " waits for your approval");
                }
                return Optional.empty();
            }
        }

        /** The stages in their order. */
        public List<Stage> stages() {
            synchronized (ProjectRecord.this) {
                return List.copyOf(stages);
            }
        }

        /** The stage of that id, or empty. */
        public Optional<Stage> stage(String id) {
            synchronized (ProjectRecord.this) {
                return stages.stream().filter(stage -> stage.id.equals(id)).findFirst();
            }
        }

        /** What the sprint delivers, in the spec's words; empty when none were entered. A sprint may have deliverables and no stages. */
        public List<String> deliverables() {
            synchronized (ProjectRecord.this) {
                return List.copyOf(deliverables);
            }
        }

        /** Replaces what the sprint delivers; it is saved and the listeners are told. */
        public void holdDeliverables(List<String> held) {
            synchronized (ProjectRecord.this) {
                restoreDeliverables(held);
                changed();
            }
        }

        /** Puts back the deliverables a file held, in its order; it saves nothing. The file's reader is the only production caller. */
        void restoreDeliverables(List<String> held) {
            synchronized (ProjectRecord.this) {
                deliverables.clear();
                deliverables.addAll(held == null ? List.of() : held);
            }
        }

        /** The phases the sprint is cut into, in their order; empty for a sprint that is not cut into phases. */
        public List<Phase> phases() {
            synchronized (ProjectRecord.this) {
                return List.copyOf(phases);
            }
        }

        /** The phase of that name, or empty; the empty name is no phase. */
        public Optional<Phase> phaseNamed(String phaseName) {
            synchronized (ProjectRecord.this) {
                return phases.stream().filter(phase -> phase.name().equals(phaseName)).findFirst();
            }
        }

        /**
         * Cuts a phase into the sprint, after the phases it has: a named slice that stages are then entered into. It marks nothing and starts no
         * work. With {@code planDocument} the phase carries a plan of its own; with the empty string the sprint's plan holds its stages.
         *
         * @return false, and nothing changes, when the name is blank or the sprint already has a phase of that name
         */
        public boolean addPhase(String phaseName, String planDocument) {
            synchronized (ProjectRecord.this) {
                if (phaseName == null || phaseName.isBlank() || phaseNamed(phaseName).isPresent()) {
                    return false;
                }
                phases.add(new Phase(phaseName, planDocument == null ? "" : planDocument, null));
                changed();
                return true;
            }
        }

        /** Puts back the phases a file held, in its order; it saves nothing. The file's reader is the only production caller. */
        void restorePhases(List<Phase> held) {
            synchronized (ProjectRecord.this) {
                phases.clear();
                phases.addAll(held == null ? List.of() : held);
            }
        }

        /**
         * The plan that holds {@code stage}: the plan of the stage's phase when that phase carries one of its own, else the sprint's plan. This is
         * the one answer to "which plan holds this stage"; nothing else decides it.
         */
        public PlanOf planOf(Stage stage) {
            synchronized (ProjectRecord.this) {
                Optional<Phase> in = phaseNamed(stage.phase());
                if (in.isPresent() && !in.get().planDocument().isEmpty()) {
                    return new PlanOf(in.get().planDocument(), in.get().approved() != null, in.get().name());
                }
                DocumentStepEntry plan = documentStep(DocumentStep.PLAN);
                return new PlanOf(plan.document(), plan.state() == DocumentStepState.DONE, "");
            }
        }

        /**
         * Why no plan holds {@code stage}, so that it cannot be built; empty when one does. Asked in this order: the plan {@link #planOf} names
         * is not approved ("has no plan yet" for the sprint's plan; for a phase's own plan the phase is named); it is approved and its document
         * is no file any more ("is missing"); it is approved and its document holds only the template again ("is still the template"). This is
         * the one sentence for it: the run's stop reads it here, and so does the page's row.
         *
         * @return the sentence, which begins with the sprint's name and the stage's id; empty when an approved plan with a text of its own holds the stage
         */
        public Optional<String> whyNoPlan(Stage stage) {
            synchronized (ProjectRecord.this) {
                PlanOf plan = planOf(stage);
                String noPlan = name + " " + stage.id() + " has no plan";
                if (!plan.approved()) {
                    return Optional.of(plan.phase().isEmpty() ? noPlan + " yet" : noPlan + ": the plan of phase " + plan.phase() + " is not approved");
                }
                if (hasBeenEdited(plan.document())) {
                    return Optional.empty();
                }
                boolean aFile;
                try {
                    aFile = !plan.document().isEmpty() && Files.isRegularFile(Path.of(plan.document()));
                } catch (RuntimeException invalidPath) {
                    aFile = false;
                }
                return Optional.of(noPlan + ": its plan document " + plan.document() + (aFile ? " is still the template" : " is missing"));
            }
        }

        /**
         * The document a step of the plan's gate audits and approves: the sprint's plan for the sprint's step, the phase's own plan for a
         * step of that phase. The empty string when the phase is unknown or has no plan of its own, and for a step of another gate.
         */
        String planDocument(AuditStep step) {
            synchronized (ProjectRecord.this) {
                if (step.gate() != Audit.Gate.SPEC_PLAN) {
                    return "";
                }
                Optional<String> ofPhase = step.phase();
                if (ofPhase.isEmpty()) {
                    return documentStep(DocumentStep.PLAN).document();
                }
                return phaseNamed(ofPhase.get()).map(Phase::planDocument).orElse("");
            }
        }

        /**
         * Holds the plan of the phase of that name as approved in the version given, at the clock's instant. This is the only place that
         * approves a phase's plan; the record calls it after the plan's lock answered that nothing holds the approval back.
         */
        void approvePhase(String phaseName, String sha256) {
            synchronized (ProjectRecord.this) {
                for (int at = 0; at < phases.size(); at++) {
                    Phase cut = phases.get(at);
                    if (cut.name().equals(phaseName)) {
                        phases.set(at, new Phase(cut.name(), cut.planDocument(), new DocumentStepEntry.Signed(sha256, clock.instant())));
                    }
                }
            }
        }

        /**
         * Approves a plan of this sprint in the version given: the sprint's plan for the empty string, else the own plan of the phase of that
         * name. The plan's release advice becomes his choice for each stage that this plan holds ({@link #planOf}) and that has no choice yet,
         * and for no other stage: a stage that a phase's own plan holds waits for that plan's approval. This is the one place a plan is
         * approved; the record calls it after the plan's lock answered that nothing holds the approval back.
         *
         * @param phase  the name of the phase whose own plan it is, or the empty string for the sprint's plan
         * @param sha256 the version of the plan document he approves
         */
        void approvePlanOf(String phase, String sha256) {
            synchronized (ProjectRecord.this) {
                for (Stage stage : stages) {
                    if (planOf(stage).phase().equals(phase)) {
                        stage.chooseAsAdvised(clock);
                    }
                }
                if (phase.isEmpty()) {
                    approvePlan(sha256);
                } else {
                    approvePhase(phase, sha256);
                }
            }
        }

        /**
         * Adds a stage after the stage {@code after} (the empty string puts it at the end); the stage enters UNMARKED and starts no work. It carries the stage's checkpoint, the plan's advice about a release and the reason
         * it gives for that advice (empty when none).
         */
        public boolean addStage(String id, String after, String title, String origin, String checkpoint, boolean releaseAdvice, String releaseReason) {
            return addStage(id, after, title, origin, checkpoint, releaseAdvice, releaseReason, List.of());
        }

        /** As the seven-argument form, and the stage names the repositories it ships (the absolute normalized path of each folder). */
        public boolean addStage(String id, String after, String title, String origin, String checkpoint, boolean releaseAdvice, String releaseReason,
                List<String> repositories) {
            return addStage(id, after, title, origin, checkpoint, releaseAdvice, releaseReason, repositories, "");
        }

        /**
         * As the eight-argument form, and the stage is entered into the phase of that name (the empty string: into none). A phase the sprint
         * does not have is refused: false, and nothing changes.
         */
        public boolean addStage(String id, String after, String title, String origin, String checkpoint, boolean releaseAdvice, String releaseReason,
                List<String> repositories, String phase) {
            synchronized (ProjectRecord.this) {
                String in = phase == null ? "" : phase;
                if (stage(id).isPresent() || (!in.isEmpty() && phaseNamed(in).isEmpty())) {
                    return false;
                }
                int at = stages.size();
                if (after != null && !after.isEmpty()) {
                    Optional<Stage> before = stage(after);
                    if (before.isEmpty()) {
                        return false;
                    }
                    at = stages.indexOf(before.get()) + 1;
                }
                Stage added = new Stage(id, title, origin, checkpoint, releaseAdvice, releaseReason, repositories);
                added.phase = in;
                stages.add(at, added);
                renumber();
                changed();
                publish("stage " + id + " added to sprint " + name);
                return true;
            }
        }

        /** Marks the stage to be done. Only {@link Channel#HOST}; any other channel is refused (false) and nothing changes. */
        public boolean mark(Channel from, String stageId) {
            synchronized (ProjectRecord.this) {
                boolean done = decide(from, stageId, stage -> stage.toDo = new ToDo(true, clock.instant()));
                if (done) {
                    recorded("mark", stageArguments(stageId), from);
                    publish("stage " + stageId + " marked");
                }
                return done;
            }
        }

        /** Takes the mark off the stage. Only {@link Channel#HOST}. */
        public boolean unmark(Channel from, String stageId) {
            synchronized (ProjectRecord.this) {
                boolean done = decide(from, stageId, stage -> stage.toDo = new ToDo(false, clock.instant()));
                if (done) {
                    recorded("unmark", stageArguments(stageId), from);
                    publish("stage " + stageId + " unmarked");
                }
                return done;
            }
        }

        /**
         * His box on the whole sprint or on one phase of it (PM2): gives every stage of the phase, or with a blank phase every stage of the
         * sprint, the mark asked for, and records the one command. A stage that already has that mark keeps it with its time. The box itself
         * is not kept: a phase or a sprint is checked when all its stages are. Only {@link Channel#HOST}.
         *
         * @param phase  the phase whose stages are meant; blank for every stage of the sprint
         * @param marked true to mark the stages, false to take their marks off
         * @return applied; else refused with the reason: another channel than his, a phase the sprint does not have, or no stage there
         */
        public Answer markEveryStage(Channel from, String phase, boolean marked) {
            synchronized (ProjectRecord.this) {
                String command = marked ? "mark" : "unmark";
                String refusal = hisCommandOnly(command, from);
                if (refusal != null) {
                    return new Answer(false, refusal);
                }
                boolean ofAPhase = phase != null && !phase.isBlank();
                if (ofAPhase && phaseNamed(phase).isEmpty()) {
                    return new Answer(false, "sprint " + name + " has no phase " + phase);
                }
                String whole = ofAPhase ? "phase " + phase + " of sprint " + name : "sprint " + name;
                List<Stage> meant = stages.stream().filter(stage -> !ofAPhase || stage.phase().equals(phase)).toList();
                if (meant.isEmpty()) {
                    return new Answer(false, whole + " has no stage to " + command);
                }
                Instant now = clock.instant();
                meant.stream().filter(stage -> stage.toDo().marked() != marked).forEach(stage -> stage.toDo = new ToDo(marked, now));
                save();
                ObjectNode arguments = PlanLedger.JSON.createObjectNode().put("sprint", name);
                if (ofAPhase) {
                    arguments.put("phase", phase);
                }
                recorded(command, arguments, from);
                publish(whole + (marked ? " marked" : " unmarked"));
                return new Answer(true, "");
            }
        }

        /** Records whether the stage gets a release. Only {@link Channel#HOST}. */
        public Answer chooseRelease(Channel from, String stageId, boolean release) {
            synchronized (ProjectRecord.this) {
                Answer kept = release ? null : keptAsTheLastRelease(from, stageId);
                if (kept != null) {
                    return kept;
                }
                boolean done = decide(from, stageId, stage -> stage.releaseChoice = new ReleaseChoice(release, clock.instant()));
                if (done) {
                    recorded(release ? "release_yes" : "release_no", stageArguments(stageId), from);
                    publish("stage " + stageId + " release chosen: " + (release ? "yes" : "no"));
                }
                return answered(from, release ? "release_yes" : "release_no", stageId, done);
            }
        }

        /** Removes the stage; the plans that hung under it are not attached any more. Only {@link Channel#HOST}. */
        public Answer removeStage(Channel from, String stageId) {
            synchronized (ProjectRecord.this) {
                Answer kept = keptAsTheLastRelease(from, stageId);
                if (kept != null) {
                    return kept;
                }
                boolean done = decide(from, stageId, stage -> {
                    stages.remove(stage);
                    renumber();
                    removals.add(new Removal(stageId, clock.instant()));
                    attachments.values().removeIf(attached -> attached.sprint().equals(name) && attached.stage().equals(stageId));
                });
                if (done) {
                    recorded("remove_stage", stageArguments(stageId), from);
                    publish("stage " + stageId + " removed");
                }
                return answered(from, "remove_stage", stageId, done);
            }
        }

        /**
         * What a decision of the person on one stage answered: applied when it was done; else refused with the words of the command that
         * arrived on another channel than his, or, on his channel, with the words that the stage is not in the sprint.
         */
        private Answer answered(Channel from, String command, String stageId, boolean done) {
            if (done) {
                return new Answer(true, "");
            }
            String refusal = hisCommandOnly(command, from);
            return new Answer(false, refusal != null ? refusal : "no stage " + stageId + " in sprint " + name);
        }

        /** The arguments of a command on one stage of this sprint, as the history keeps them. */
        private ObjectNode stageArguments(String stageId) {
            return PlanLedger.JSON.createObjectNode().put("sprint", name).put("stage", stageId);
        }

        /** The release rows of the sprint: one for each stage that gets a release, in the order of the stages. */
        public List<ReleaseStage> releaseStages() {
            synchronized (ProjectRecord.this) {
                return stages.stream().filter(Stage::getsRelease).map(stage -> new ReleaseStage(stage.id)).toList();
            }
        }

        /** The stages that were removed, with the time. */
        public List<Removal> removed() {
            synchronized (ProjectRecord.this) {
                return List.copyOf(removals);
            }
        }

        /** Puts back the standing, the documents and the start-up document the file held; the file is the only caller, and it saves nothing while it does. */
        void restoreStanding(Standing held, Documents documentsHeld, String cutFromHeld) {
            this.standing = held;
            this.documents = documentsHeld;
            this.cutFrom = cutFromHeld;
        }

        /** Puts back a removal the file held; the file is the only caller, and it saves nothing while it does. */
        void restoreRemoval(Removal removal) {
            removals.add(removal);
        }

        /** Applies a decision of the person to the stage when it came on the person's channel and the stage is there. */
        private boolean decide(Channel from, String stageId, Consumer<Stage> decision) {
            if (from != Channel.HOST) {
                return false;
            }
            synchronized (ProjectRecord.this) {
                Optional<Stage> held = stage(stageId);
                held.ifPresent(decision);
                if (held.isPresent()) {
                    save();
                }
                return held.isPresent();
            }
        }

        private void renumber() {
            for (int place = 0; place < stages.size(); place++) {
                stages.get(place).order = place;
            }
        }

        /** The id of the last stage, in the stages' order, that gets a release, or empty when none does. */
        public Optional<String> lastReleaseStage() {
            synchronized (ProjectRecord.this) {
                return stages.stream().filter(Stage::getsRelease).reduce((earlier, later) -> later).map(Stage::id);
            }
        }

        /**
         * The refusal of a change that would take the stage away from the release stages while it is the last of them (every sprint ends with a
         * release stage, signed D4); null when the change may go on. A caller that is not HOST is not asked here: its own refusal comes first.
         */
        private Answer keptAsTheLastRelease(Channel from, String stageId) {
            if (from != Channel.HOST || !lastReleaseStage().filter(stageId::equals).isPresent()) {
                return null;
            }
            return new Answer(false, "stage " + stageId + " is the last release stage of sprint " + name
                + "; every sprint ends with a release stage (signed D4); a sprint is removed whole, not by its release stage");
        }

        /** Where the sprint stands in the project. */
        public Standing standing() {
            synchronized (ProjectRecord.this) {
                return standing;
            }
        }

        /** The documents the sprint holds; {@link Documents#none()} when it has none. */
        public Documents documents() {
            synchronized (ProjectRecord.this) {
                return documents;
            }
        }

        /** The path of the start-up document the sprint was cut from, or the empty string when it was cut from none. */
        public String cutFrom() {
            synchronized (ProjectRecord.this) {
                return cutFrom;
            }
        }

        /** The audits recorded for this sprint, in the order recorded. */
        public List<Audit> audits() {
            synchronized (ProjectRecord.this) {
                return List.copyOf(audits);
            }
        }

        /**
         * The latest audit of that gate and checkpoint, or empty when none was recorded; the checkpoint is the empty string for a gate that is not
         * CHECKPOINT, and a null checkpoint reads as the empty string.
         */
        public Optional<Audit> auditFor(Audit.Gate gate, String checkpoint) {
            synchronized (ProjectRecord.this) {
                return auditsOf(gate, checkpoint).reduce((earlier, later) -> later);
            }
        }

        /** The round the next audit of that gate and checkpoint takes: the audits recorded for it, plus one. */
        int nextRound(Audit.Gate gate, String checkpoint) {
            synchronized (ProjectRecord.this) {
                return (int) auditsOf(gate, checkpoint).count() + 1;
            }
        }

        private java.util.stream.Stream<Audit> auditsOf(Audit.Gate gate, String checkpoint) {
            String wanted = checkpoint == null ? "" : checkpoint;
            return audits.stream().filter(audit -> audit.gate() == gate && wanted.equals(audit.checkpoint()));
        }

        /** Appends the audit; it saves nothing, the caller saves. */
        void recordAudit(Audit audit) {
            synchronized (ProjectRecord.this) {
                audits.add(audit);
            }
        }

        /** The sign-off files imported with the sprint and not yet signed, in the order held. */
        public List<ImportedSignOff> importedSignOffs() {
            synchronized (ProjectRecord.this) {
                return List.copyOf(importedSignOffs);
            }
        }

        /** The names of the files the importer could not read, in the order held. */
        public List<String> unread() {
            synchronized (ProjectRecord.this) {
                return List.copyOf(unread);
            }
        }

        /** Replaces the held imported sign-offs; it saves nothing. */
        void holdImportedSignOffs(List<ImportedSignOff> held) {
            synchronized (ProjectRecord.this) {
                importedSignOffs.clear();
                importedSignOffs.addAll(held);
            }
        }

        /** Replaces the held unread names; it saves nothing. */
        void holdUnread(List<String> held) {
            synchronized (ProjectRecord.this) {
                unread.clear();
                unread.addAll(held);
            }
        }

        /** Replaces the audits with what the file held; it saves nothing. The file's reader is the only production caller. */
        void restoreAudits(List<Audit> held) {
            synchronized (ProjectRecord.this) {
                audits.clear();
                audits.addAll(held);
            }
        }

        /** His overrides of this sprint's audit locks, in the order given. */
        public List<Override> overrides() {
            synchronized (ProjectRecord.this) {
                return List.copyOf(overrides);
            }
        }

        /** Replaces the overrides with what the file held; it saves nothing. The file's reader is the only production caller. */
        void restoreOverrides(List<Override> held) {
            synchronized (ProjectRecord.this) {
                overrides.clear();
                overrides.addAll(held);
            }
        }

        /** Marks the phase DONE and keeps the version he signed: the SHA-256 of the document's bytes and the time of the sign-off. */
        void signOff(DocumentStep phase, String document, String sha256) {
            documentSteps.put(phase, new ProjectRecord.DocumentStepEntry(document, DocumentStepState.DONE, new ProjectRecord.DocumentStepEntry.Signed(sha256, clock.instant())));
        }

        /**
         * Puts the signed version the file held on the stored entry of the phase, leaving its document and state as they are; it saves nothing.
         * The file's reader is the only production caller.
         */
        void restoreSigned(DocumentStep phase, ProjectRecord.DocumentStepEntry.Signed signed) {
            synchronized (ProjectRecord.this) {
                ProjectRecord.DocumentStepEntry stored = documentSteps.get(phase);
                if (stored != null) {
                    documentSteps.put(phase, new ProjectRecord.DocumentStepEntry(stored.document(), stored.state(), signed));
                }
            }
        }

        /** Marks the plan DONE and keeps the version approved: the plan document's SHA-256 and the time; a version that is empty (no readable plan document) keeps none. */
        void approvePlan(String sha256) {
            ProjectRecord.DocumentStepEntry.Signed signed = sha256.isEmpty() ? null : new ProjectRecord.DocumentStepEntry.Signed(sha256, clock.instant());
            documentSteps.put(DocumentStep.PLAN, new ProjectRecord.DocumentStepEntry(documentStep(DocumentStep.PLAN).document(), DocumentStepState.DONE, signed));
        }

        /**
         * What holds the step back: empty, and the step goes, when the latest audit of the step's gate and checkpoint counts and signs off {@code version};
         * otherwise the refusal in his words, with the state of that audit and the ways on (hire the auditor, or override).
         *
         * @param step    the step that waits for an audit
         * @param version the SHA-256 of the document the step would sign or approve now, or the empty string when it has none
         * @return empty when the step may go on, else the refusal sentence
         */
        public Optional<String> lockOn(AuditStep step, String version) {
            synchronized (ProjectRecord.this) {
                return auditState(step, version).map(state -> switch (step.gate()) {
                    case RAW_SPEC -> "the spec of " + name + " cannot be signed: its raw → spec audit is " + state + "; hire the spec-auditor with audit="
                        + name + "/spec, or Override… in the view, or /override " + name + " spec";
                    case SPEC_PLAN -> step.phase().isPresent()
                        ? "the plan of phase " + step.phase().get() + " of " + name + " cannot be approved: its spec → plan audit is " + state
                            + "; hire the spec-auditor with audit=" + name + "/plan/" + step.phase().get() + ", or Override… in the view, or /override "
                            + name + " plan " + step.phase().get()
                        : "the plan of " + name + " cannot be approved: its spec → plan audit is " + state + "; hire the spec-auditor with audit="
                            + name + "/plan, or Override… in the view, or /override " + name + " plan";
                    case CHECKPOINT -> "checkpoint " + step.checkpoint() + " of " + name + " waits for its audit: " + state + "; hire the spec-auditor with audit="
                        + name + "/checkpoint/" + step.checkpoint() + ", or Override… in the view, or /override " + name + " checkpoint " + step.checkpoint();
                });
            }
        }

        /**
         * The state of the latest audit of the step's gate and checkpoint in his words, or empty when the audit counts, signs off and saw {@code version}:
         * no audit; an imported audit he has not signed; a verdict NONE; a REFUSE; a SIGN_OFF on another version.
         */
        private Optional<String> auditState(AuditStep step, String version) {
            Reading reading = read(step, version);
            return switch (reading.state()) {
                case signed, imported, overridden -> Optional.empty();
                case missing -> Optional.of(reading.audit().isEmpty() ? "not audited"
                    : "not audited (the auditor's round " + reading.audit().get().round() + " gave no verdict)");
                case refused -> Optional.of("REFUSE in round " + reading.audit().get().round());
                case importedUnsigned -> Optional.of("imported from " + importedFile(reading.audit().get()) + ", not yet signed by you");
                case otherVersion -> Optional.of(anotherVersion(reading.audit().get(), version));
            };
        }

        /**
         * What {@link #read} found: the state word of the step's latest audit and that audit, empty when the step has none.
         *
         * @param state    the state word
         * @param audit    the latest audit of the step's gate and checkpoint, or empty
         * @param override his override of the step on the version read, or empty
         */
        private record Reading(AuditDisplay.State state, Optional<Audit> audit, Optional<Override> override) {
        }

        /**
         * The one rule of what the latest audit of a step is, in this order: his override of the step on {@code version} is overridden, whatever the audits say; no audit is missing; an imported audit he has not signed is importedUnsigned;
         * a verdict NONE is missing; a REFUSE is refused; a SIGN_OFF on another version than {@code version} is otherVersion; a SIGN_OFF on it is imported
         * for an imported audit and signed for a hired one. The lock sentences and the display are both derived from this reading.
         */
        private Reading read(AuditStep step, String version) {
            Optional<Audit> latest = auditFor(step.gate(), step.checkpoint());
            String now = version == null ? "" : version;
            Optional<Override> given = overrides.stream().filter(held -> held.step().equals(step) && held.version().equals(now)).findFirst();
            if (given.isPresent()) {
                return new Reading(AuditDisplay.State.overridden, latest, given);
            }
            if (latest.isEmpty()) {
                return new Reading(AuditDisplay.State.missing, latest, Optional.empty());
            }
            Audit audit = latest.get();
            if (audit.source() instanceof Audit.Imported imported && imported.signedAt() == null) {
                return new Reading(AuditDisplay.State.importedUnsigned, latest, Optional.empty());
            }
            AuditDisplay.State state = switch (audit.verdict()) {
                case NONE -> AuditDisplay.State.missing;
                case REFUSE -> AuditDisplay.State.refused;
                case SIGN_OFF -> !audit.auditedSha().equals(now) ? AuditDisplay.State.otherVersion
                    : audit.source() instanceof Audit.Imported ? AuditDisplay.State.imported : AuditDisplay.State.signed;
            };
            return new Reading(state, latest, Optional.empty());
        }

        /** The words for an audit of another version than the document now, with both shas cut to 12 characters. */
        private String anotherVersion(Audit audit, String version) {
            return "audited on another version (" + shortSha(audit.auditedSha()) + "), the document is now " + shortSha(version == null ? "" : version);
        }

        /** The file an imported audit was read from; the empty string for a hired audit. */
        private String importedFile(Audit audit) {
            return audit.source() instanceof Audit.Imported imported ? imported.file() : "";
        }

        /**
         * How the page shows the latest audit of the step: its state word, its sentence, what it was held against, where it came from and whether he may
         * override the step. The state is the one {@link #lockOn} reads; the page's {@code lock} is {@link #lockOn} itself.
         *
         * @param step    the step whose audit is shown
         * @param version the SHA-256 of the document the step would sign or approve now, or the empty string when it has none
         * @return the display of the step's audit; a step with no audit reads missing
         */
        public AuditDisplay displayOf(AuditStep step, String version) {
            synchronized (ProjectRecord.this) {
                Reading reading = read(step, version);
                AuditDisplay.State state = reading.state();
                Audit audit = reading.audit().orElse(null);
                String text = switch (state) {
                    case missing -> "not audited";
                    case importedUnsigned -> "imported from " + importedFile(audit) + ", not yet signed";
                    case refused -> "REFUSE, round " + audit.round();
                    case signed -> "audited, SIGN-OFF, round " + audit.round();
                    case imported -> "imported from " + importedFile(audit) + ", signed by you";
                    case otherVersion -> anotherVersion(audit, version);
                    case overridden -> "overridden by you, " + reading.override().orElseThrow().at();
                };
                String file = audit != null && audit.source() instanceof Audit.Imported imported ? imported.file() : null;
                String hireId = audit != null && audit.source() instanceof Audit.Hired hired ? hired.hireId() : null;
                boolean overridable = switch (state) {
                    case missing, refused, otherVersion, importedUnsigned -> true;
                    case signed, imported, overridden -> false;
                };
                return new AuditDisplay(state, text, audit == null ? "" : against(step, audit), file, hireId, audit == null ? null : audit.round(), overridable);
            }
        }

        /** The baseline an audit was held against: the BRAINSTORM document for the raw to spec gate, the SPEC document for the others, then " at " and 12 characters of its sha. */
        private String against(AuditStep step, Audit audit) {
            String path = documentStep(step.gate() == Audit.Gate.RAW_SPEC ? DocumentStep.BRAINSTORM : DocumentStep.SPEC).document();
            String sha = audit.baselineSha();
            if (sha == null || sha.isEmpty()) {
                return path;
            }
            return path.isEmpty() ? "at " + shortSha(sha) : path + " at " + shortSha(sha);
        }
    }

    /** Where the record is kept, in words for the header: "plans folder", or why the record stayed in the engine's own folder, or that its file could not be read. */
    public String fileState() {
        return fileState;
    }

    /**
     * The plans folder the host handed over, or the one his command {@code use_plans_folder} named since: the folder of the control file when
     * the record is kept there, else empty. The {@code project} tool makes a new sprint's folder in it.
     */
    public synchronized Optional<Path> plansFolder() {
        if (!keptInPlansFolder || controlFile == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(controlFile.getParent());
    }

    /**
     * What a command of the person answered.
     *
     * @param applied whether the command was applied; false means it was refused and nothing changed
     * @param reason  why it was refused, or the empty string when it was applied
     */
    public record Answer(boolean applied, String reason) {
    }

    /**
     * What his command {@code use_plans_folder} answered.
     *
     * @param answer            whether the record was moved, and why not
     * @param sprintsLeftBehind how many sprints the record held that the named folder's own record file did not take over; 0 when the
     *                          folder held no record file, and when the move was refused
     * @param said              the sentence for him: where the record is kept now, and what stayed behind where, the sprints and the orders
     *                          that still waited; empty when refused
     */
    public record Moved(Answer answer, int sprintsLeftBehind, String said) {
    }

    /**
     * One entry of the command history: a command of the person that was applied.
     *
     * @param name      the command's name, as the dispatcher knows it
     * @param arguments the command's arguments
     * @param channel   the name of the channel it arrived on
     * @param at        when it was applied
     * @param hash      the SHA-256 (hex) of the project-control.json as saved after the change, without its history
     */
    public record CommandEntry(String name, ObjectNode arguments, String channel, Instant at, String hash) {
    }

    /**
     * Approves a plan of a sprint: the sprint's plan when {@code phase} is blank, else the plan of that phase, in his meaning of phase: a
     * slice of several stages that carries a plan of its own. Only HOST. The approval is held by the plan's lock, asked for this plan
     * ({@link AuditStep#plan()}, {@link AuditStep#plan(String)}): it is refused with the lock's sentence unless the latest spec to plan
     * audit of this plan counts, signs off and saw this version, or he overrode it. On approval the plan's release advice becomes his choice
     * for the stages this plan holds that have none yet, and for no other stage ({@link Sprint#approvePlanOf}, the one place a plan is
     * approved). Written once for both kinds of plan since 28i R1.1 A1 (ledger row 28i-R11pm-9).
     *
     * @return applied; else refused with the reason: another channel than his, no such sprint, no such phase, a phase with no plan of its
     *         own, a plan with no readable document, or the lock's sentence
     */
    public synchronized Answer approvePlan(Channel from, String sprint, String phase) {
        String refusal = hisCommandOnly("approve_plan", from);
        if (refusal != null) {
            return new Answer(false, refusal);
        }
        Sprint held = sprints.get(sprint);
        if (held == null) {
            return new Answer(false, "no sprint " + sprint);
        }
        boolean ofThePhase = phase != null && !phase.isBlank();
        AuditStep step = ofThePhase ? AuditStep.plan(phase) : AuditStep.plan();
        String whose = ofThePhase ? "phase " + phase + " of sprint " + sprint : sprint;
        if (ofThePhase && held.phaseNamed(phase).isEmpty()) {
            return new Answer(false, "sprint " + sprint + " has no phase " + phase);
        }
        String document = held.planDocument(step);
        if (ofThePhase && document.isEmpty()) {
            return new Answer(false, whose + " has no plan of its own: the sprint's plan holds its stages");
        }
        if (bytesOf(document) == null) {
            return new Answer(false, "the plan of " + whose + " has no readable document to approve");
        }
        String version = shaOfDocument(document);
        Optional<String> locked = held.lockOn(step, version);
        if (locked.isPresent()) {
            return new Answer(false, locked.get());
        }
        held.approvePlanOf(ofThePhase ? phase : "", version);
        save();
        ObjectNode arguments = PlanLedger.JSON.createObjectNode().put("sprint", sprint);
        if (ofThePhase) {
            arguments.put("phase", phase);
        }
        recorded("approve_plan", arguments, from);
        publish("plan of " + (ofThePhase ? whose : "sprint " + sprint) + " approved");
        return new Answer(true, "");
    }

    /** Records his sign-off of a phase of a sprint with the SHA-256 of the phase's document as it is now. Only HOST. Caller arrives in 1.4b-3 (the dispatcher). */
    public synchronized Answer signOff(Channel from, String sprint, DocumentStep phase) {
        if (from != Channel.HOST) {
            return new Answer(false, "sign_off is his command, given on his channel; the " + from + " channel changes nothing");
        }
        Sprint held = sprints.get(sprint);
        if (held == null) {
            return new Answer(false, "no sprint " + sprint);
        }
        String document = held.documentStep(phase).document();
        if (document.isEmpty()) {
            return new Answer(false, "phase " + phase + " of sprint " + sprint + " has no document to sign off");
        }
        byte[] content;
        try {
            content = Files.readAllBytes(Path.of(document));
        } catch (java.io.IOException | RuntimeException unreadable) {
            return new Answer(false, "the document " + document + " of phase " + phase + " of sprint " + sprint + " does not exist or cannot be read");
        }
        String sha256 = PlanRecordFile.sha256Hex(content);
        if (phase == DocumentStep.SPEC || phase == DocumentStep.PLAN) {
            Optional<String> locked = held.lockOn(phase == DocumentStep.SPEC ? AuditStep.spec() : AuditStep.plan(), sha256);
            if (locked.isPresent()) {
                return new Answer(false, locked.get());
            }
        }
        ObjectNode arguments = PlanLedger.JSON.createObjectNode().put("sprint", sprint).put("documentStep", phase.name())
            .put("document", document).put("contentSha256", sha256);
        held.signOff(phase, document, sha256);
        save();
        recorded("sign_off", arguments, from);
        publish("phase " + phase + " of sprint " + sprint + " signed off");
        return new Answer(true, "");
    }

    /** The first 12 characters of a SHA-256 for a refusal sentence, or the word none when there is none. */
    private static String shortSha(String sha) {
        if (sha == null || sha.isEmpty()) {
            return "none";
        }
        return sha.length() <= 12 ? sha : sha.substring(0, 12);
    }

    /** The SHA-256 (hex) of the file's bytes, or the empty string for an empty path, a missing file or one that cannot be read. */
    private static String shaOfDocument(String document) {
        if (document == null || document.isEmpty()) {
            return "";
        }
        try {
            return PlanRecordFile.sha256Hex(Files.readAllBytes(Path.of(document)));
        } catch (java.io.IOException | RuntimeException unreadable) {
            return "";
        }
    }

    /**
     * Writes the audit of a spec-auditor hire that ended, into the sprint the order names. Only a hire of the seat spec-auditor writes one.
     *
     * @param hireId the id of the hire that ended
     * @param seat   the seat of the hire
     * @param order  what the hire was ordered to audit; a composed order ({@link #auditOrder}) gives the row its baseline and audited shas, any other
     *               order gets the shas of the documents now
     * @param answer the hire's final answer, from which the verdict is read
     * @return applied when an audit row was written, else the reason it was refused
     */
    public synchronized Answer auditHireEnded(String hireId, String seat, AuditOrder order, String answer) {
        if (!"spec-auditor".equals(seat)) {
            return new Answer(false, "the seat '" + seat + "' does not write an audit; an audit is written by a spec-auditor hire only");
        }
        if (hireId == null || hireId.isBlank()) {
            return new Answer(false, "an audit needs the id of the hire that wrote it");
        }
        if (order == null) {
            return new Answer(false, "no audit order");
        }
        Optional<String> unwritable = cannotBeWritten();
        if (unwritable.isPresent()) {
            return new Answer(false, unwritable.get());
        }
        Sprint held = sprints.get(order.sprint());
        if (held == null) {
            return new Answer(false, "no sprint " + order.sprint());
        }
        Audit.Gate gate = order.gate();
        String checkpoint = order.checkpoint() == null ? "" : order.checkpoint();
        int round = held.nextRound(gate, checkpoint);
        String id = auditId(gate, checkpoint, round);
        String baselineSha = order.composed() ? order.baselineSha() : baselineShaOf(held, gate);
        String auditedSha = order.composed() ? order.auditedSha() : auditedShaOf(held, new AuditStep(gate, checkpoint));
        held.recordAudit(new Audit(id, gate, checkpoint, round, Audit.Verdict.readFrom(answer), baselineSha, auditedSha,
            clock.instant(), new Audit.Hired(hireId)));
        changed();
        publish("audit " + id + " of sprint " + held.name() + " recorded");
        return new Answer(true, "");
    }

    private String auditId(Audit.Gate gate, String checkpoint, int round) {
        // a checkpoint's name, or the subject of one phase's plan, is part of the id, so two audits of one sprint never share one
        return (gate == Audit.Gate.CHECKPOINT || !checkpoint.isEmpty() ? gate.name() + ":" + checkpoint : gate.name()) + "#" + round;
    }

    /** The SHA-256 of the document an audit of that gate is measured against: the raw document (else the brainstorm) or the spec; empty for a checkpoint. */
    private static String baselineShaOf(Sprint held, Audit.Gate gate) {
        if (gate == Audit.Gate.RAW_SPEC) {
            return shaOfDocument(rawSpecBaselineDocument(held));
        }
        return gate == Audit.Gate.SPEC_PLAN ? shaOfDocument(held.documentStep(DocumentStep.SPEC).document()) : "";
    }

    private static String rawSpecBaselineDocument(Sprint held) {
        return held.documents.raw().isEmpty() ? held.documentStep(DocumentStep.BRAINSTORM).document() : held.documents.raw();
    }

    /** The SHA-256 of the document an audit of that gate audits: the spec or the plan; empty for a checkpoint. */
    private static String auditedShaOf(Sprint held, Audit.Gate gate) {
        if (gate == Audit.Gate.RAW_SPEC) {
            return shaOfDocument(held.documentStep(DocumentStep.SPEC).document());
        }
        return gate == Audit.Gate.SPEC_PLAN ? shaOfDocument(held.documentStep(DocumentStep.PLAN).document()) : "";
    }

    /**
     * The SHA-256 of the document an audit of that step audits: as {@link #auditedShaOf(Sprint, Audit.Gate)}, and for the plan of one phase that
     * phase's own plan, so that an audit of a phase's plan is never stamped with the version of the sprint's plan.
     */
    private static String auditedShaOf(Sprint held, AuditStep step) {
        return step.phase().isPresent() ? shaOfDocument(held.planDocument(step)) : auditedShaOf(held, step.gate());
    }

    /**
     * Why no audit can be of the plan the step names, for a step of one phase's plan: the sprint has no phase of that name, or the phase has no
     * plan of its own. Null for every other step and when nothing refuses. Both doors of an audit ask it, the hire's order and the file.
     */
    private static String phasePlanRefusal(Sprint held, AuditStep step) {
        if (step.phase().isEmpty()) {
            return null;
        }
        String phase = step.phase().get();
        if (held.phaseNamed(phase).isEmpty()) {
            return "sprint " + held.name() + " has no phase " + phase;
        }
        return held.planDocument(step).isEmpty() ? "phase " + phase + " of sprint " + held.name() + " has no plan of its own: the sprint's plan holds its stages" : null;
    }

    /**
     * The audit an imported file makes: the verdict is read from the file's text, the source is the file with the SHA-256 of its bytes and no sign-off
     * yet; a round of 0 or less takes the next round of the gate and checkpoint.
     */
    private Audit importedAudit(Sprint held, Audit.Gate gate, String checkpoint, String file, byte[] content, int round) {
        String named = checkpoint == null ? "" : checkpoint;
        int taken = round > 0 ? round : held.nextRound(gate, named);
        return new Audit(auditId(gate, named, taken), gate, named, taken, Audit.Verdict.readFrom(new String(content, java.nio.charset.StandardCharsets.UTF_8)),
            baselineShaOf(held, gate), importedAuditedShaOf(held, gate, named), clock.instant(), new Audit.Imported(file, PlanRecordFile.sha256Hex(content), null));
    }

    /**
     * The version an imported audit is stamped as having seen: as {@link #auditedShaOf}, and for a checkpoint the {@link #checkpointVersion} of the stage
     * that carries it now (the stamp the hired path takes from the composed order), so that the audit counts for the commits it was imported on.
     */
    private String importedAuditedShaOf(Sprint held, Audit.Gate gate, String checkpoint) {
        Stage carrier = gate == Audit.Gate.CHECKPOINT ? checkpointStage(held, checkpoint) : null;
        return carrier == null ? auditedShaOf(held, new AuditStep(gate, checkpoint == null ? "" : checkpoint)) : checkpointVersion(carrier);
    }

    /** The bytes of the file, or null when it does not exist or cannot be read. */
    private static byte[] bytesOf(String file) {
        try {
            return Files.readAllBytes(Path.of(file));
        } catch (java.io.IOException | RuntimeException unreadable) {
            return null;
        }
    }

    /** The reason an audit file cannot be taken for the gate and checkpoint, or null when it can. */
    private static String auditFileRefusal(Audit.Gate gate, String checkpoint, String file) {
        if (gate == Audit.Gate.CHECKPOINT && (checkpoint == null || checkpoint.isBlank())) {
            return "a checkpoint audit names its checkpoint";
        }
        return bytesOf(file) == null ? "the audit file " + file + " does not exist or cannot be read" : null;
    }

    /** Closes the work plan in the ledger; a plan already closed answers as already closed. Only HOST. */
    public synchronized Answer closePlan(Channel from, PlanId plan) {
        String refusal = hisCommandOnly("close_plan", from);
        if (refusal != null) {
            return new Answer(false, refusal);
        }
        if (!ledger.close(plan)) {
            boolean known = ledger.view().stream().anyMatch(held -> held.id().equals(plan));
            return new Answer(false, known ? "plan " + plan.value() + " is already closed" : "no plan " + plan.value());
        }
        recorded("close_plan", PlanLedger.JSON.createObjectNode().put("plan", plan.value()), from);
        publish("plan " + plan.value() + " closed");
        return new Answer(true, "");
    }

    /** The words that refuse a command of his that arrived on another channel than his; null when it arrived on his. */
    private static String hisCommandOnly(String name, Channel from) {
        return from == Channel.HOST ? null : name + " is his command, given on his channel; the " + from + " channel changes nothing";
    }

    /**
     * His command to run the marked stages: takes no argument and changes nothing in the record but its history, where it is kept with the
     * time and the hash like the others. Only HOST. Starting the run is the work of the chat the command came from, not of the record.
     */
    public synchronized Answer run(Channel from) {
        String refusal = hisCommandOnly("run", from);
        if (refusal != null) {
            return new Answer(false, refusal);
        }
        save();
        recorded("run", PlanLedger.JSON.createObjectNode(), from);
        publish("run of the marked stages ordered");
        return new Answer(true, "");
    }

    /**
     * Enters a sprint found in the plans folder, with its stages, its audits read from their files, the sign-off files it holds and the names of the
     * files that could not be read. Any channel may do it and no history entry is made: it is the importer's, not his command. Everything is checked
     * first and nothing is entered when a check fails, so the record and its file are as they were; nothing is written into the plans folder. A
     * sign-off file does not make a phase done: that is {@link #signImport}. A null list reads as empty.
     */
    public synchronized Answer found(String name, Documents documents, List<FoundStage> stages, List<FoundAudit> audits,
        List<FoundSignOff> signOffs, List<String> unread) {
        if (name == null || name.isBlank()) {
            return new Answer(false, "a sprint needs a name");
        }
        if (sprints.containsKey(name)) {
            return new Answer(false, "a second import of a sprint is refused: the record already holds sprint " + name);
        }
        List<FoundAudit> foundAudits = audits == null ? List.of() : audits;
        List<FoundSignOff> foundSignOffs = signOffs == null ? List.of() : signOffs;
        for (FoundAudit audit : foundAudits) {
            if (audit.gate() == Audit.Gate.CHECKPOINT && (audit.checkpoint() == null || audit.checkpoint().isBlank())) {
                return new Answer(false, "a checkpoint audit names its checkpoint");
            }
        }
        List<byte[]> auditContents = new ArrayList<>();
        for (FoundAudit audit : foundAudits) {
            byte[] content = bytesOf(audit.file());
            if (content == null) {
                return new Answer(false, "the audit file " + audit.file() + " does not exist or cannot be read");
            }
            auditContents.add(content);
        }
        for (FoundSignOff signOff : foundSignOffs) {
            if (signOff.step() == DocumentStep.AUDIT) {
                return new Answer(false, "the AUDIT phase is worked out from the audits and has no sign-off file");
            }
        }
        List<ImportedSignOff> held = new ArrayList<>();
        for (FoundSignOff signOff : foundSignOffs) {
            byte[] content = bytesOf(signOff.file());
            if (content == null) {
                return new Answer(false, "the sign-off file " + signOff.file() + " does not exist or cannot be read");
            }
            held.add(new ImportedSignOff(signOff.step(), signOff.file(), PlanRecordFile.sha256Hex(content)));
        }
        Sprint sprint = enter(name, documents == null ? Documents.none() : documents, Sprint.Standing.FOUND, "");
        for (FoundStage stage : stages == null ? List.<FoundStage>of() : stages) {
            sprint.addStage(stage.id(), stage.after(), stage.title(), stage.origin(), stage.checkpoint(), stage.releaseAdvice(), stage.releaseReason(),
                stage.repositories());
        }
        for (int i = 0; i < foundAudits.size(); i++) {
            FoundAudit audit = foundAudits.get(i);
            sprint.recordAudit(importedAudit(sprint, audit.gate(), audit.checkpoint(), audit.file(), auditContents.get(i), audit.round()));
        }
        sprint.holdImportedSignOffs(held);
        sprint.holdUnread(unread == null ? List.of() : unread);
        changed();
        return new Answer(true, "");
    }

    private static String lower(Sprint.Standing standing) {
        return standing.name().toLowerCase(java.util.Locale.ROOT);
    }

    /** His command: a FOUND sprint becomes IMPORTED. Only HOST. */
    public synchronized Answer importSprint(Channel from, String sprint) {
        String refusal = hisCommandOnly("import_sprint", from);
        if (refusal != null) {
            return new Answer(false, refusal);
        }
        Sprint held = sprints.get(sprint);
        if (held == null) {
            return new Answer(false, "no sprint " + sprint);
        }
        if (held.standing != Sprint.Standing.FOUND) {
            return new Answer(false, "import_sprint: sprint " + sprint + " is " + lower(held.standing) + "; only a FOUND sprint is imported");
        }
        held.standing = Sprint.Standing.IMPORTED;
        save();
        recorded("import_sprint", PlanLedger.JSON.createObjectNode().put("sprint", sprint), from);
        publish("sprint " + sprint + " imported");
        return new Answer(true, "");
    }

    /** His command: a FOUND, IMPORTED or OPEN sprint becomes CLOSED. Only HOST. */
    public synchronized Answer closeSprint(Channel from, String sprint) {
        String refusal = hisCommandOnly("close_sprint", from);
        if (refusal != null) {
            return new Answer(false, refusal);
        }
        Sprint held = sprints.get(sprint);
        if (held == null) {
            return new Answer(false, "no sprint " + sprint);
        }
        if (held.standing == Sprint.Standing.CLOSED) {
            return new Answer(false, "close_sprint: sprint " + sprint + " is already closed");
        }
        held.standing = Sprint.Standing.CLOSED;
        save();
        recorded("close_sprint", PlanLedger.JSON.createObjectNode().put("sprint", sprint), from);
        publish("sprint " + sprint + " closed");
        return new Answer(true, "");
    }

    /**
     * His command: signs what an imported sprint holds. Every unsigned imported audit is signed now (so it counts), each sign-off file held makes
     * its phase done with the document the phase has, and an IMPORTED sprint becomes OPEN. Only HOST.
     */
    public synchronized Answer signImport(Channel from, String sprint) {
        String refusal = hisCommandOnly("sign_import", from);
        if (refusal != null) {
            return new Answer(false, refusal);
        }
        Sprint held = sprints.get(sprint);
        if (held == null) {
            return new Answer(false, "no sprint " + sprint);
        }
        if (held.standing == Sprint.Standing.FOUND) {
            return new Answer(false, "sign_import: sprint " + sprint + " is found, not imported; import it first");
        }
        if (held.standing == Sprint.Standing.CLOSED) {
            return new Answer(false, "sign_import: sprint " + sprint + " is closed");
        }
        boolean unsigned = held.audits.stream().anyMatch(audit -> audit.source() instanceof Audit.Imported imported && imported.signedAt() == null);
        boolean everySignOffDone = held.importedSignOffs.stream().allMatch(signOff -> held.documentStep(signOff.step()).state() == DocumentStepState.DONE);
        if (held.standing == Sprint.Standing.OPEN && !unsigned && everySignOffDone) {
            return new Answer(false, "sign_import: sprint " + sprint + " has nothing imported to sign");
        }
        Instant now = clock.instant();
        List<Audit> signed = new ArrayList<>();
        for (Audit audit : held.audits) {
            if (audit.source() instanceof Audit.Imported imported && imported.signedAt() == null) {
                audit = new Audit(audit.id(), audit.gate(), audit.checkpoint(), audit.round(), audit.verdict(), audit.baselineSha(), audit.auditedSha(),
                    audit.at(), new Audit.Imported(imported.file(), imported.fileSha(), now));
            }
            signed.add(audit);
        }
        held.restoreAudits(signed);
        for (ImportedSignOff signOff : held.importedSignOffs) {
            held.setDocumentStep(signOff.step(), held.documentStep(signOff.step()).document(), DocumentStepState.DONE);
        }
        held.standing = Sprint.Standing.OPEN;
        save();
        recorded("sign_import", PlanLedger.JSON.createObjectNode().put("sprint", sprint), from);
        publish("import of sprint " + sprint + " signed");
        return new Answer(true, "");
    }

    /** His command: adds one unsigned imported audit, read from a file, to an IMPORTED or OPEN sprint; a round of 0 takes the next round. Only HOST. */
    public synchronized Answer addAuditFromFile(Channel from, String sprint, Audit.Gate gate, String checkpoint, String file, int round) {
        String refusal = hisCommandOnly("add_audit_from_file", from);
        if (refusal != null) {
            return new Answer(false, refusal);
        }
        Sprint held = sprints.get(sprint);
        if (held == null) {
            return new Answer(false, "no sprint " + sprint);
        }
        if (held.standing == Sprint.Standing.FOUND || held.standing == Sprint.Standing.CLOSED) {
            return new Answer(false, "add_audit_from_file: sprint " + sprint + " is " + lower(held.standing)
                + "; an audit is added to an imported or open sprint");
        }
        String fileRefusal = auditFileRefusal(gate, checkpoint, file);
        if (fileRefusal != null) {
            return new Answer(false, fileRefusal);
        }
        String ofAPhase = phasePlanRefusal(held, new AuditStep(gate, checkpoint == null ? "" : checkpoint));
        if (ofAPhase != null) {
            return new Answer(false, ofAPhase);
        }
        Audit added = importedAudit(held, gate, checkpoint, file, bytesOf(file), round);
        held.recordAudit(added);
        ObjectNode arguments = PlanLedger.JSON.createObjectNode().put("sprint", sprint).put("gate", gate.name())
            .put("checkpoint", checkpoint == null ? "" : checkpoint).put("file", file).put("round", round);
        save();
        recorded("add_audit_from_file", arguments, from);
        publish("audit " + added.id() + " of sprint " + sprint + " added from a file");
        return new Answer(true, "");
    }

    /** The commands of the person that were applied, oldest first, the last 200 at most. Caller arrives in 1.4c (the snapshot). */
    public synchronized List<CommandEntry> history() {
        return List.copyOf(history);
    }

    /** Puts back the history the file held; the file is the only caller, and it saves nothing while it does. */
    synchronized void restoreHistory(List<CommandEntry> restored) {
        history.clear();
        history.addAll(restored);
    }

    /**
     * Adds the entry of an applied command to the history after the change was saved: the hash is the one of the file as saved, the history is
     * trimmed to its last {@value #HISTORY_LIMIT} entries and the record is saved again with the entry in it. The caller holds the record's lock.
     */
    private void recorded(String name, ObjectNode arguments, Channel from) {
        String hash = file.hashOfSavedFile();
        history.add(new CommandEntry(name, arguments, from.name(), clock.instant(), hash));
        while (history.size() > HISTORY_LIMIT) {
            history.remove(0);
        }
        changed();
    }

    /** The names of his commands, the one list of them: the dispatcher answers to these and the agent-side project tool refuses each of them. */
    public static final List<String> HIS_COMMANDS = List.of("mark", "unmark", "release_yes", "release_no", "approve_plan", "sign_off",
        "close_plan", "remove_stage", "run", "import_sprint", "close_sprint", "sign_import", "add_audit_from_file", "override", "give_order",
        "withdraw_order", "use_plans_folder");

    /**
     * Routes a command of the person by its name to its method, the seventeen of {@link #HIS_COMMANDS}: mark, unmark, release_yes, release_no,
     * approve_plan, sign_off, close_plan, remove_stage, run, import_sprint, close_sprint, sign_import, add_audit_from_file, override,
     * give_order, withdraw_order, use_plans_folder. Answers {@code {"ok":true}} or {@code {"ok":false,"refused":<reason>}}; a command that
     * has more to tell him than that it was applied adds its own keys to the first ({@code use_plans_folder}: {@code sprintsLeftBehind}
     * and {@code said}). Caller arrives in 1.4c (the ACP command).
     */
    public ObjectNode command(Channel from, String name, com.fasterxml.jackson.databind.JsonNode arguments) {
        String refusal = hisCommandOnly(name, from);
        if (refusal == null) {
            // a record whose file this engine may not write takes no command: the change could not be kept
            refusal = cannotBeWritten().orElse(null);
        }
        ObjectNode more = PlanLedger.JSON.createObjectNode();
        if (refusal == null) {
            refusal = route(from, name, arguments == null ? PlanLedger.JSON.createObjectNode() : arguments, more);
        }
        ObjectNode answer = PlanLedger.JSON.createObjectNode();
        answer.put("ok", refusal == null);
        if (refusal != null) {
            answer.put("refused", refusal);
        } else {
            answer.setAll(more);
        }
        return answer;
    }

    /**
     * Applies the named command of his with its arguments by name; null when it was applied, else the reason it was refused.
     *
     * @param more what an applied command has to tell him beyond that it was applied, written by the command that has something; the
     *             caller puts it into the answer
     */
    private String route(Channel from, String name, com.fasterxml.jackson.databind.JsonNode arguments, ObjectNode more) {
        String sprint = arguments.path("sprint").asText();
        String stage = arguments.path("stage").asText();
        return switch (name) {
            case "mark", "unmark" -> {
                // his box on one stage, on one phase, or with neither on the whole sprint (PM2)
                boolean marked = name.equals("mark");
                String phase = arguments.path("phase").asText("");
                if (!stage.isBlank() && !phase.isBlank()) {
                    yield name + " names the stage " + stage + " and the phase " + phase + ": a box is on one stage, on one phase or on the whole sprint";
                }
                yield onStage(sprint, stage, held -> stage.isBlank() ? held.markEveryStage(from, phase, marked)
                    : held.answered(from, name, stage, marked ? held.mark(from, stage) : held.unmark(from, stage)));
            }
            case "release_yes" -> onStage(sprint, stage, held -> held.chooseRelease(from, stage, true));
            case "release_no" -> onStage(sprint, stage, held -> held.chooseRelease(from, stage, false));
            case "remove_stage" -> onStage(sprint, stage, held -> held.removeStage(from, stage));
            case "approve_plan" -> reasonOf(approvePlan(from, sprint, arguments.path("phase").asText("")));
            case "close_plan" -> reasonOf(closePlan(from, new PlanId(arguments.path("plan").asText())));
            case "run" -> reasonOf(run(from));
            case "import_sprint" -> reasonOf(importSprint(from, sprint));
            case "close_sprint" -> reasonOf(closeSprint(from, sprint));
            case "sign_import" -> reasonOf(signImport(from, sprint));
            case "add_audit_from_file" -> {
                String gateName = arguments.path("gate").asText();
                Audit.Gate gate = gateNamed(gateName);
                String ofPhase = arguments.path("phase").asText("");
                if (gate != null && gate != Audit.Gate.SPEC_PLAN && !ofPhase.isBlank()) {
                    // a phase given with another gate is refused and never dropped: the audit would be written under a subject he did not name
                    yield "add_audit_from_file names the phase " + ofPhase + " with gate " + gate
                        + ": only the plan of a phase is audited, so a phase goes with gate SPEC_PLAN";
                }
                String subject = ofPhase.isBlank() ? arguments.path("checkpoint").asText() : AuditStep.plan(ofPhase).checkpoint();
                yield gate == null ? "no gate " + gateName : reasonOf(addAuditFromFile(from, sprint, gate, subject,
                    arguments.path("file").asText(), arguments.path("round").asInt(0)));
            }
            case "override" -> overrideRoute(from, sprint, arguments);
            case "give_order" -> reasonOf(giveOrder(from, arguments.path("kind").asText(""), arguments.path("subject").asText("")));
            case "withdraw_order" -> reasonOf(withdrawOrder(from, arguments.path("order").asText("")));
            case "use_plans_folder" -> {
                Moved moved = usePlansFolder(from, arguments.path("path").asText(""));
                if (moved.answer().applied()) {
                    more.put("sprintsLeftBehind", moved.sprintsLeftBehind()).put("said", moved.said());
                }
                yield reasonOf(moved.answer());
            }
            case "sign_off" -> {
                try {
                    yield reasonOf(signOff(from, sprint, DocumentStep.valueOf(arguments.path("phase").asText())));
                } catch (IllegalArgumentException noSuchPhase) {
                    yield "no phase " + arguments.path("phase").asText();
                }
            }
            default -> "no command named " + name + "; his commands are " + String.join(", ", HIS_COMMANDS);
        };
    }

    /**
     * Applies his override command from its arguments {sprint, step: spec, plan or checkpoint, stage (for a checkpoint), words, how}; null when it was
     * applied, else the reason. Absent or blank words become the question he confirmed; a how of TYPED_WORD is that, anything else is VIEW.
     */
    private String overrideRoute(Channel from, String sprint, com.fasterxml.jackson.databind.JsonNode arguments) {
        Optional<Sprint> held = sprint(sprint);
        if (held.isEmpty()) {
            return "no sprint " + sprint;
        }
        String stepName = arguments.path("step").asText();
        String stageId = arguments.path("stage").asText();
        AuditStep step;
        String question;
        switch (stepName) {
            case "spec" -> {
                step = AuditStep.spec();
                question = "Override the spec audit of " + sprint + "? It will let the spec sign-off through.";
            }
            case "plan" -> {
                String phase = arguments.path("phase").asText("");
                if (phase.isBlank()) {
                    step = AuditStep.plan();
                    question = "Override the plan audit of " + sprint + "? It will let the plan approval through.";
                } else {
                    step = AuditStep.plan(phase);
                    if (held.get().phaseNamed(phase).isEmpty()) {
                        return "sprint " + sprint + " has no phase " + phase;
                    }
                    if (held.get().planDocument(step).isEmpty()) {
                        return "phase " + phase + " of sprint " + sprint + " has no plan of its own: the sprint's plan holds its stages";
                    }
                    question = "Override the plan audit of phase " + phase + " of " + sprint + "? It will let the approval of that phase's plan through.";
                }
            }
            case "checkpoint" -> {
                Optional<Stage> found = held.get().stage(stageId);
                if (found.isEmpty()) {
                    return "no stage " + stageId + " in sprint " + sprint;
                }
                String checkpoint = found.get().checkpoint();
                if (checkpoint == null || checkpoint.isEmpty()) {
                    return "stage " + stageId + " of sprint " + sprint + " has no checkpoint audit";
                }
                step = AuditStep.checkpoint(checkpoint);
                question = "Override the checkpoint audit of " + sprint + "? It will let checkpoint " + checkpoint + " through.";
            }
            default -> {
                return "no step " + stepName + "; the steps are spec, plan, checkpoint";
            }
        }
        String words = arguments.path("words").asText();
        ReleaseOrder.How how = "TYPED_WORD".equals(arguments.path("how").asText()) ? ReleaseOrder.How.TYPED_WORD : ReleaseOrder.How.VIEW;
        return reasonOf(override(from, sprint, step, words.isBlank() ? question : words, how));
    }

    /** The gate of that name, or null when there is none. */
    private static Audit.Gate gateNamed(String name) {
        try {
            return Audit.Gate.valueOf(name);
        } catch (IllegalArgumentException noSuchGate) {
            return null;
        }
    }

    /** Runs a command on one stage of a sprint; null when it was applied, else why not. */
    private String onStage(String sprint, String stage, java.util.function.Function<Sprint, Answer> command) {
        Optional<Sprint> held = sprint(sprint);
        if (held.isEmpty()) {
            return "no sprint " + sprint;
        }
        return reasonOf(command.apply(held.get()));
    }

    private static String reasonOf(Answer answer) {
        return answer.applied() ? null : answer.reason();
    }

    /**
     * The record of an engine: kept in {@code project-control.json} in the plans folder the host handed over, or, when it handed over none or a
     * folder that does not exist, in the engine's own folder where the ledger's file is.
     *
     * @param engineFolder the engine's own folder
     * @param plansFolder  the folder the host named, or null
     * @return the record, whose {@link #fileState()} says which place it is kept in
     */
    public static ProjectRecord placed(Path engineFolder, String plansFolder) {
        if (plansFolder != null && !plansFolder.isBlank() && Files.isDirectory(Path.of(plansFolder))) {
            ProjectRecord record = keptInFile(Path.of(plansFolder).resolve(RECORD_FILE), engineFolder.resolve("plan-ledger.json"));
            record.keptInPlansFolder = true;
            if ("in memory: no file".equals(record.fileState)) {
                record.fileState = "plans folder";
            }
            return record;
        }
        ProjectRecord record = keptIn(engineFolder.resolve("plan-ledger.json"));
        record.keptInPlansFolder = false;
        record.fileState = "engine folder: no plans folder handed over";
        return record;
    }

    /**
     * Hands the record a publisher: after each meaningful change it saves, the record calls it once with its file. Caller arrives in B2b (the
     * engine, with the git adapter over the plans repository).
     */
    public void publishTo(RecordPublisher target) {
        this.publisher = target;
    }

    /**
     * Hands the record the way to a publisher for a plans folder, and takes the publisher of the folder the record is kept in now. The engine
     * hands over the git adapter, which is present for a folder inside a git work tree. The record asks again when his command moves it to
     * another folder ({@link #usePlansFolder}), so that its changes are then committed in that folder's repository, or nowhere when the
     * folder has none.
     *
     * @param perFolder answers the publisher for a plans folder, or empty when that folder has none
     */
    public void publishBy(java.util.function.Function<Path, Optional<RecordPublisher>> perFolder) {
        this.publishers = perFolder;
        plansFolder().flatMap(perFolder).ifPresent(this::publishTo);
    }

    /**
     * Registers one who may hold a run of the marked stages over this record: a chat connection. The record keeps no run itself; it asks the
     * holders when his command would move it to another plans folder, which is refused while a run exists.
     *
     * @param holder answers the run it holds now, or null when it holds none
     * @return a Runnable that removes the holder again
     */
    public Runnable runHeldBy(java.util.function.Supplier<Run> holder) {
        runHolders.add(holder);
        return () -> runHolders.remove(holder);
    }

    /**
     * His command {@code use_plans_folder}: the record moves to the plans folder he names and is used from there at once (28i R1.1 E7,
     * Decision 3). A folder that holds a record file brings its own record: that file is read and is the record from then on, and what this
     * record held stays behind in the file it had. A folder that holds none gets the record as it stands. From then on the folder is the
     * plans folder: every change is saved there, and published through that folder's repository when it has one. The command is recorded in
     * the history of the record as it is after the move. Only HOST.
     *
     * @param from  the channel the command arrived on
     * @param named the folder he names
     * @return what the move did; refused, with the reason and nothing changed: on another channel than his, on a record that cannot be
     *         written, for a path that is no folder, and for what {@link #notMovableTo} names
     */
    public synchronized Moved usePlansFolder(Channel from, String named) {
        String refusal = hisCommandOnly("use_plans_folder", from);
        if (refusal == null) {
            refusal = cannotBeWritten().orElse(null);
        }
        Path folder = null;
        if (refusal == null) {
            try {
                folder = named == null || named.isBlank() ? null : Path.of(named).toAbsolutePath().normalize();
            } catch (java.nio.file.InvalidPathException noPath) {
                folder = null;
            }
            refusal = folder != null && Files.isDirectory(folder) ? notMovableTo(folder).orElse(null)
                : "no folder " + (named == null ? "" : named) + ": a plans folder is a folder that exists";
        }
        if (refusal != null) {
            return new Moved(new Answer(false, refusal), 0, "");
        }
        Path target = folder.resolve(RECORD_FILE);
        boolean bringsItsOwn = Files.isRegularFile(target);
        int held = sprints.size();
        // an order that still waits is not taken along into a folder that brings its own record, and the engine would never hand it on: he is told
        long waiting = bringsItsOwn ? orders.stream().filter(Order::needsHandOn).count() : 0;
        Path leftIn = keptInPlansFolder ? controlFile : null;
        // while the folder's own record is read nothing is published: each sprint it holds is entered, and none of them is news of the old place
        publisher = null;
        fileState = "plans folder";
        file.moveRecord(this, target);
        controlFile = target;
        keptInPlansFolder = true;
        newlyClosed();
        publisher = publishers.apply(folder).orElse(null);
        pushed = NOTHING_PUBLISHED;
        int leftBehind = bringsItsOwn ? held : 0;
        String said = !bringsItsOwn ? "The record is now kept in " + folder + "." : "The record file found in " + folder + " is used.";
        if (leftBehind > 0) {
            String sprintsWord = leftBehind == 1 ? "1 sprint" : leftBehind + " sprints";
            said += leftIn == null ? " " + sprintsWord + " held in memory only " + (leftBehind == 1 ? "is" : "are") + " gone: no file kept " + (leftBehind == 1 ? "it" : "them") + "."
                : " " + sprintsWord + (leftBehind == 1 ? " stays" : " stay") + " behind in " + leftIn + ".";
        }
        if (waiting > 0) {
            said += waiting == 1 ? " 1 order that waited stays behind too and is not handed on: give it again."
                : " " + waiting + " orders that waited stay behind too and are not handed on: give them again.";
        }
        recorded("use_plans_folder", PlanLedger.JSON.createObjectNode().put("path", folder.toString()).put("sprintsLeftBehind", leftBehind), from);
        publish("plans folder " + folder + " taken into use");
        return new Moved(new Answer(true, ""), leftBehind, said);
    }

    /**
     * Why the record is not moved to {@code folder} now, for {@link #usePlansFolder}: it is kept there already; one of those who hold runs
     * ({@link #runHeldBy}) holds one, going or paused, which works the stages of the record as it is; an order is in work, of whatever
     * kind, whose agent works on the record as it is; or the folder's own record file cannot be read or was written by a newer jawata, and
     * is then left as it is. Read-only; the caller holds the record's lock.
     *
     * @return the reason; empty when the record can be moved there
     */
    private Optional<String> notMovableTo(Path folder) {
        Optional<Path> now = plansFolder();
        boolean inUseAlready;
        try {
            inUseAlready = now.isPresent() && Files.isSameFile(now.get(), folder);
        } catch (java.io.IOException notCompared) {
            // a folder that cannot be compared with the one in use is taken as another one, and the move itself says what fails
            PlanLedger.LOG.warn("the plans folder {} could not be compared with the one in use: {}", folder, notCompared.toString());
            inUseAlready = false;
        }
        if (inUseAlready) {
            return Optional.of("the record is kept in " + folder + " already");
        }
        for (java.util.function.Supplier<Run> holder : runHolders) {
            Run held = holder.get();
            if (held != null) {
                return Optional.of("a run of the marked stages " + (held.paused() ? "is paused" : "is going") + ": the record is not moved while a run exists");
            }
        }
        Optional<Order> inWork = orders.stream().filter(Order::inWork).findFirst();
        if (inWork.isPresent()) {
            return Optional.of("order " + inWork.get().id() + " is in work: the record is not moved while an order is in work");
        }
        return PlanRecordFile.whyNotReadable(folder.resolve(RECORD_FILE)).map(why -> "the record is not moved to " + folder + ": " + why);
    }

    /**
     * Where the last published change got to, in words for the header: the publisher's state, and its reason when it gave one; before any
     * publication, or with no publisher, that no plans repository was handed over. Caller arrives in 1.4 (the snapshot).
     */
    public String pushState() {
        RecordPublisher.PushState held = pushed;
        return held.reason().isEmpty() ? held.state() : held.state() + ": " + held.reason();
    }

    /** Where the last published change got to, as the publisher answered it: the state, the reason and the commit. The snapshot reads it. */
    RecordPublisher.PushState pushedState() {
        return pushed;
    }

    /**
     * The sprint of that name, entered with its folder: when {@code plansFolder} is given the folder is made from the template by
     * {@link SprintFolders}, and the sprint's brainstorm, spec and plan phases hold the paths of its documents. A folder that is refused (it holds
     * files already) enters no sprint and changes nothing. With no plans folder it is {@link #addSprint(String)}.
     *
     * @param name            the sprint's name
     * @param plansFolder     the plans folder, or null
     * @param startupDocument the path of the start-up document the sprint was cut from, or null
     * @throws java.io.UncheckedIOException wrapping the refusal or the failure of making the folder
     */
    public synchronized Sprint addSprint(String name, Path plansFolder, String startupDocument) {
        if (plansFolder == null) {
            return addSprint(name);
        }
        SprintFolders.Made made;
        try {
            made = SprintFolders.create(plansFolder, name, startupDocument);
        } catch (java.io.IOException failure) {
            throw new java.io.UncheckedIOException(failure);
        }
        return enter(name, new Documents("", made.brainstorm().toString(), made.spec().toString(), made.plan().toString(), ""),
            Sprint.Standing.OPEN, startupDocument == null ? "" : startupDocument);
    }

    /**
     * Registers a listener that is told after each change the record saves: once per change, on the thread that made it, after the file is
     * written. A listener that throws is logged and neither stops the others nor undoes the change. A change of a plan made through the
     * ledger is told on the ledger's own lock, so such a listener must not wait for the record; it should only note the change and return.
     * Caller arrives in 1.4c-2 (the ACP routes).
     *
     * @param listener told of each change
     * @return a Runnable that removes the listener again
     */
    public Runnable onChanged(Runnable listener) {
        listeners.add(listener);
        return () -> listeners.remove(listener);
    }

    /**
     * Tells the listeners that the ledger saved a change of a plan (opened, advanced, closed). The file is the only caller. A thread that holds
     * the record's lock is inside one of the record's own commands, which tells the listeners itself when it is done, so it is not told twice.
     */
    void planChanged() {
        if (!Thread.holdsLock(this)) {
            announce();
            if (publisher != null) {
                // The ledger's lock is held here and the record's commands take the record's lock and then the ledger's, so the check that takes
                // the record's lock runs on another thread, one after the other in the order the changes came (28i R1.1 F8).
                synchronized (closingTurn) {
                    closing = closing.thenRunAsync(this::publishClosedStagesQuietly);
                }
            }
        }
    }

    /** {@link #publishClosedStages()} for a task of its own: a failure is logged and never stops the checks that follow it. */
    private void publishClosedStagesQuietly() {
        try {
            publishClosedStages();
        } catch (RuntimeException failed) {
            PlanLedger.LOG.warn("the project record could not publish a closed stage: {}", failed.toString());
        }
    }

    /** Tells every listener of a change that was saved; a listener that throws is logged and the others are still told. */
    private void announce() {
        for (Runnable listener : listeners) {
            try {
                listener.run();
            } catch (RuntimeException failed) {
                PlanLedger.LOG.warn("a listener of the project record failed: {}", failed.toString());
            }
        }
    }

    /**
     * Whether the run can go on, read now from the marks and the plans: true exactly when the run is not null and not paused, and some stage that
     * is marked, lies at or before the barrier, and has work.
     *
     * <ul>
     * <li>A stage <em>has work</em> when it is not finished; finished is what {@link StageProgress} says (plans are attached under it and every
     * check they entered passed), so a stage with no plans yet has work.</li>
     * <li>A stage is <em>let past</em> when a given order bound to its sprint and stage is used and was used before the run began.</li>
     * <li>The <em>barrier</em> is the first stage, over all sprints in the record's order and each sprint's stages in stage order, that gets a
     * release and is not let past. Stages up to and including it may count; stages after it do not. With no such stage there is no barrier.</li>
     * </ul>
     *
     * Marks are read at each call, so a stage marked during the run joins it and a stage unmarked ends its part in it.
     *
     * <p>
     * Since 28i R1.1 E9 this is the projection {@code whyTheRunStops(run).isEmpty()}: a release stage is a barrier unless a used order lets the
     * run past ({@link ReleaseOrder#letsTheRunPast}), so an open order no longer lifts it. Kept for AcpServerRunPauseTest (2d's) until that
     * test moves to {@link #whyTheRunStops}.
     *
     * @param run the run asking; null or paused is never resumable
     * @return whether the run goes on, that is whether {@link #whyTheRunStops} has no reason
     */
    public synchronized boolean resumable(Run run) {
        return whyTheRunStops(run).isEmpty();
    }

    /**
     * Why the run does not go on, in the person's words, or empty when it does. The run stops, in this order of asking: when it is missing
     * ("no run is started") or paused ("the run is paused"); then, walking the sprints in the record's order and each sprint's stages in stage
     * order, at the first stage that is marked and has work, where the sprint's own wait for his sign-off or approval answers
     * ({@link Sprint#waitsForHim}) and none means the run goes on; at a stage that gets a release and has no order that lets this run past
     * ({@link ReleaseOrder#letsTheRunPast}): "waits for your release", or, when a bound order is used but was used after the run began,
     * "is published; it waits for your Run or go on"; and at the end of the walk, with no marked stage with work left. A stage has work when it
     * is not closed ({@link #stageClosed}): its plans have not all passed, or its checkpoint audit lock is closed. Marks and orders are read at
     * each call.
     *
     * @param run the run asking
     * @return the reason the run stops, or empty when it goes on
     */
    public synchronized Optional<String> whyTheRunStops(Run run) {
        if (run == null) {
            return Optional.of("no run is started");
        }
        if (run.paused()) {
            return Optional.of("the run is paused");
        }
        for (Sprint sprint : sprints()) {
            for (Stage stage : sprint.stages()) {
                boolean hasWork = !stageClosed(sprint.name(), stage.id());
                if (stage.toDo().marked() && hasWork) {
                    Optional<String> waits = sprint.waitsForHim();
                    // nothing is implemented without a plan: a marked stage that no approved plan holds stops the run, with the sprint's own sentence
                    return waits.isPresent() ? waits : sprint.whyNoPlan(stage);
                }
                if (stage.getsRelease()) {
                    List<ReleaseOrder> bound = givenOrders().stream()
                        .filter(order -> order.sprint().equals(sprint.name()) && order.stage().equals(stage.id())).toList();
                    if (bound.stream().noneMatch(order -> order.letsTheRunPast(run.startedAt()))) {
                        boolean published = bound.stream().anyMatch(order -> order.state() == ReleaseOrder.State.USED);
                        return Optional.of(sprint.name() + " " + stage.id()
                            + (published ? " is published; it waits for your Run or go on" : " waits for your release"));
                    }
                }
            }
        }
        return Optional.of("no marked stage has work left");
    }

    /**
     * Whether the release of a stage is ordered: a given order bound to that sprint and stage is open or used. An ended order does not release
     * the stage, and an unbound order releases none. The one place that says what "released" means; the barrier of {@link #resumable} and the
     * release rows of {@link ProjectSnapshot} both read it.
     *
     * @param sprint the name of the sprint
     * @param stage  the id of the stage in it
     * @return whether an open or used order is bound to the stage
     */
    synchronized boolean released(String sprint, String stage) {
        return givenOrders().stream().anyMatch(order -> order.sprint().equals(sprint) && order.stage().equals(stage)
            && order.state() != org.jawata.mcp.learn.ReleaseOrder.State.ENDED);
    }

    /**
     * The barrier stage of the record: the first stage that gets a release and is not released, over the sprints in the record's order and each
     * sprint's stages in stage order; empty when every release stage is released.
     */
    Optional<Attachment> barrierStage() {
        for (Sprint sprint : sprints.values()) {
            for (Stage stage : sprint.stages) {
                if (stage.getsRelease() && !released(sprint.name, stage.id)) {
                    return Optional.of(new Attachment(sprint.name, stage.id));
                }
            }
        }
        return Optional.empty();
    }

    /**
     * The stages a release order ships, in the record's order (28i R1.1 P104), over the sprints that are OPEN or IMPORTED (a FOUND or CLOSED sprint
     * ships none). In each such sprint, going over its stages in stage order: let {@code from} be the index after the last stage that gets a
     * release and is released (0 when there is none), and {@code to} the first stage at or after {@code from} that gets a release and is not
     * released; the shipped stages are those from {@code from} up to and including {@code to}, and none when there is no {@code to}. The one place
     * that says what an order ships.
     */
    private List<Attachment> stagesShipped() {
        List<Attachment> shipped = new ArrayList<>();
        for (Sprint sprint : sprints.values()) {
            if (sprint.standing != Sprint.Standing.OPEN && sprint.standing != Sprint.Standing.IMPORTED) {
                continue;
            }
            int from = 0;
            for (int index = 0; index < sprint.stages.size(); index++) {
                Stage stage = sprint.stages.get(index);
                if (stage.getsRelease() && released(sprint.name, stage.id)) {
                    from = index + 1;
                }
            }
            int to = from;
            while (to < sprint.stages.size() && !(sprint.stages.get(to).getsRelease() && !released(sprint.name, sprint.stages.get(to).id))) {
                to++;
            }
            for (int index = from; index <= to && to < sprint.stages.size(); index++) {
                shipped.add(new Attachment(sprint.name, sprint.stages.get(index).id));
            }
        }
        return shipped;
    }

    /**
     * The refusal of a release order for the first shipped stage ({@link #stagesShipped}) whose checkpoint audit is locked, in the record's order,
     * or empty when none is: "the release order is refused: &lt;sprint&gt; &lt;stage&gt; checkpoint &lt;checkpoint&gt; is &lt;state&gt;; nothing was
     * ordered", where the state is the one {@code Sprint#auditState} words. A stage with no checkpoint never refuses.
     */
    private Optional<String> shippedCheckpointRefusal() {
        for (Attachment shipped : stagesShipped()) {
            Sprint sprint = sprints.get(shipped.sprint());
            Stage stage = sprint.stages.stream().filter(candidate -> candidate.id.equals(shipped.stage())).findFirst().orElseThrow();
            if (stage.checkpoint() == null || stage.checkpoint().isEmpty()) {
                continue;
            }
            Optional<String> state = sprint.auditState(AuditStep.checkpoint(stage.checkpoint()), checkpointVersion(stage));
            if (state.isPresent()) {
                return Optional.of("the release order is refused: " + sprint.name + " " + stage.id + " checkpoint " + stage.checkpoint() + " is "
                    + state.get() + "; nothing was ordered");
            }
        }
        return Optional.empty();
    }

    /**
     * His order to release (28i 1.9 (a)), given by his typed word: opened, saved with the record, recorded in the history and published. Only
     * HOST; refused while an order is still open, so the first order stays as it was. The record binds the order to its barrier stage, the first
     * release stage that has no open or used order; with no such stage the order is bound to none.
     *
     * <p>
     * Since 28i R1.1 P104 the order is also refused, when no order is open, while the checkpoint audit of any stage it ships ({@link #stagesShipped})
     * is locked: the answer is not applied, names the first such stage in the record's order and the state of its audit ("the release order is
     * refused: &lt;sprint&gt; &lt;stage&gt; checkpoint &lt;checkpoint&gt; is &lt;state&gt;; nothing was ordered"), and nothing is added, saved,
     * recorded or published.
     */
    public synchronized Answer openReleaseOrder(Channel from, String releaseStage, org.jawata.mcp.learn.ReleaseOrder.How how,
            Instant at) {
        String refusal = hisCommandOnly("release order", from);
        if (refusal != null) {
            return new Answer(false, refusal);
        }
        // his typed release word does not pass through command(): this door asks the record's one question itself (28i-R11pm-6, second audit round)
        Optional<String> unwritable = cannotBeWritten();
        if (unwritable.isPresent()) {
            return new Answer(false, unwritable.get());
        }
        if (!latestOrderIsOpen()) {
            Optional<String> locked = shippedCheckpointRefusal();
            if (locked.isPresent()) {
                return new Answer(false, locked.get());
            }
        }
        String tag = releaseStage == null ? "" : releaseStage;
        Optional<Attachment> barrier = barrierStage();
        return open(from, barrier.map(Attachment::sprint).orElse(""), barrier.map(Attachment::stage).orElse(""), tag, how, at,
            "release order given", PlanLedger.JSON.createObjectNode().put("releaseStage", tag).put("how", how.name()).put("given", at.toString()),
            "release order given");
    }

    /**
     * The one place an order is opened, for the typed word: refused while the latest order is open, else the
     * order is added open, saved, recorded in the history under {@code entry} with {@code arguments}, and published with the message
     * {@code published}.
     */
    private Answer open(Channel from, String sprint, String stage, String releaseStage, org.jawata.mcp.learn.ReleaseOrder.How how, Instant at,
            String entry, ObjectNode arguments, String published) {
        if (latestOrderIsOpen()) {
            return new Answer(false, "a release order is already open");
        }
        orders.add(Order.ofRelease(nextOrderId(),
            new org.jawata.mcp.learn.ReleaseOrder(sprint, stage, releaseStage, at, how, org.jawata.mcp.learn.ReleaseOrder.State.OPEN)));
        save();
        recorded(entry, arguments, from);
        publish(published);
        return new Answer(true, "");
    }

    /** Whether the latest given order is open; false before any order was given. */
    private boolean latestOrderIsOpen() {
        return releaseOrder().filter(order -> order.state() == org.jawata.mcp.learn.ReleaseOrder.State.OPEN).isPresent();
    }

    /** The latest release order in any state; empty before the first one was given. */
    public synchronized Optional<org.jawata.mcp.learn.ReleaseOrder> releaseOrder() {
        int latest = latestRelease();
        return latest < 0 ? Optional.empty() : Optional.of(orders.get(latest).release());
    }

    /** Turns the open release order used; false when none is open. */
    public synchronized boolean useReleaseOrder() {
        return leaveOpen(org.jawata.mcp.learn.ReleaseOrder.State.USED, "release order used", PlanLedger.JSON.createObjectNode());
    }

    /** Turns the open release order ended, with the reason in the history; false when none is open. */
    public synchronized boolean endReleaseOrder(String reason) {
        return leaveOpen(org.jawata.mcp.learn.ReleaseOrder.State.ENDED, "release order ended",
            PlanLedger.JSON.createObjectNode().put("reason", reason));
    }

    /** Moves the open release order to the state, saves, records and publishes; false, with nothing changed, when none is open. */
    private boolean leaveOpen(org.jawata.mcp.learn.ReleaseOrder.State to, String name, ObjectNode arguments) {
        if (!latestOrderIsOpen()) {
            return false;
        }
        changeTheLatestRelease(open -> new org.jawata.mcp.learn.ReleaseOrder(open.sprint(), open.stage(), open.releaseStage(), open.given(), open.how(), to,
            open.gateGreenAt(), open.published(), open.gateGreen(),
            to == org.jawata.mcp.learn.ReleaseOrder.State.USED ? clock.instant() : open.usedAt()));
        save();
        recorded(name, arguments, Channel.HOST);
        publish(name);
        return true;
    }

    /**
     * The orders to release that were given, oldest first, each bound to the sprint and stage whose barrier it lifts (or to none): the
     * release orders inside the one list of orders. The run's barrier and the check whether a stage is released read them here.
     */
    public synchronized java.util.List<org.jawata.mcp.learn.ReleaseOrder> givenOrders() {
        return orders.stream().filter(order -> order.kind() == Order.Kind.RELEASE).map(Order::release).toList();
    }

    /**
     * Puts back orders to release a file of the shape before the one list of orders held (its {@code givenOrders}, or its one
     * {@code releaseOrder}): each gets its envelope and the next id, in the file's order. An engine that wrote such a file knew no hand-on
     * by the engine: each of its orders reached its agent by that engine's own ways, so each is put back as handed on when it was given,
     * however it was given, and none is handed on now. It saves nothing while it does.
     */
    synchronized void restoreGivenOrders(List<org.jawata.mcp.learn.ReleaseOrder> restored) {
        orders.clear();
        for (org.jawata.mcp.learn.ReleaseOrder release : restored) {
            orders.add(new Order(nextOrderId(), Order.Kind.RELEASE, null, null, null, null, release.given(), null, null, release));
        }
    }

    /** Every order that was given, oldest first, each in its envelope. */
    public synchronized List<Order> orders() {
        return List.copyOf(orders);
    }

    /**
     * Puts back the orders the file held at the engine's start, with the ids it held them under. An order for work that was in work when
     * the engine ended is ended here with its reason and is not handed on again ({@link Order#afterARestart}); a waiting order still waits.
     * The file is the only caller, and it saves nothing while it does.
     */
    synchronized void restoreOrders(List<Order> restored) {
        orders.clear();
        Instant start = clock.instant();
        for (Order order : restored) {
            orders.add(order.afterARestart(start));
        }
    }

    /**
     * His order for work an agent must do (his command {@code give_order}): it is entered waiting, with the next id, saved, recorded in the
     * history and published; the engine hands it on later ({@link #handOnTheNextOrder}). It starts no run and changes no sprint. An order of
     * the kind RELEASE is his order to release and is opened as his typed word opens it ({@link #openReleaseOrder}). Only HOST.
     *
     * @param from     the channel the command arrived on
     * @param kindName the exact name of an {@link Order.Kind}
     * @param subject  what the order is about: the plans folder for an import, the sprint for phases, the release stage or tag for a release
     * @return applied; else refused with the reason: another channel than his, a name that is no kind, or phases of a sprint the record does not hold
     */
    public synchronized Answer giveOrder(Channel from, String kindName, String subject) {
        String refusal = hisCommandOnly("give_order", from);
        if (refusal != null) {
            return new Answer(false, refusal);
        }
        Optional<Order.Kind> kind = Order.Kind.named(kindName);
        if (kind.isEmpty()) {
            return new Answer(false, "no order of the kind " + kindName + ": an order is one of "
                + java.util.Arrays.stream(Order.Kind.values()).map(Enum::name).collect(java.util.stream.Collectors.joining(", ")));
        }
        String about = subject == null ? "" : subject;
        if (kind.get() == Order.Kind.RELEASE) {
            // his typed word reaches main as his own message; an order from the page does not, and its envelope says so from the one write on
            // (Order#ofRelease reads it from how the order was given), so the engine's hand-on tells main
            return openReleaseOrder(from, about, org.jawata.mcp.learn.ReleaseOrder.How.VIEW, clock.instant());
        }
        if (kind.get() == Order.Kind.PHASES && !sprints.containsKey(about)) {
            return new Answer(false, "no sprint " + about);
        }
        Order given = Order.waiting(nextOrderId(), kind.get(), about, org.jawata.mcp.learn.ReleaseOrder.How.VIEW, clock.instant());
        orders.add(given);
        save();
        recorded("give_order", PlanLedger.JSON.createObjectNode().put("kind", kind.get().name()).put("subject", about).put("order", given.id()), from);
        publish("order " + given.id() + " given");
        return new Answer(true, "");
    }

    /**
     * His command {@code withdraw_order}: ends an order for work that still waits, with the reason {@link Order#WITHDRAWN}, so that it is
     * never handed on; and, since checkpoint C-B2-1 (ledger row 28i-R11pm-11), also one that is in work, with the reason
     * {@link Order#WITHDRAWN_IN_WORK}, so that an order nobody works any more does not hold the next ones back. Only HOST.
     *
     * @param from    the channel the command arrived on
     * @param orderId the id of the order
     * @return applied; else refused with the reason: another channel than his, no order of that id, an order that is done or ended, or an
     *         order to release ({@link Order#notWithdrawable})
     */
    public synchronized Answer withdrawOrder(Channel from, String orderId) {
        String refusal = hisCommandOnly("withdraw_order", from);
        if (refusal != null) {
            return new Answer(false, refusal);
        }
        int at = orderAt(orderId);
        if (at < 0) {
            return new Answer(false, "no order " + orderId);
        }
        Optional<String> notNow = orders.get(at).notWithdrawable();
        if (notNow.isPresent()) {
            return new Answer(false, notNow.get());
        }
        orders.set(at, orders.get(at).withdrawn(clock.instant()));
        save();
        recorded("withdraw_order", PlanLedger.JSON.createObjectNode().put("order", orderId), from);
        publish("order " + orderId + " withdrawn");
        return new Answer(true, "");
    }

    /**
     * An agent says that the order for work it was handed is done (the {@code project} tool's action {@code order_done}): the order becomes
     * used, saved and recorded in the history as an agent's call. Refused for an order to release, which is used by the publishing of the
     * release, and for an order that is not in work.
     *
     * @param orderId the id of the order
     * @return applied; else refused with the reason
     */
    public synchronized Answer orderDone(String orderId) {
        int at = orderAt(orderId);
        if (at < 0) {
            return new Answer(false, "no order " + orderId);
        }
        Optional<String> notNow = orders.get(at).notEndableByAnAgent();
        if (notNow.isPresent()) {
            return new Answer(false, notNow.get());
        }
        orders.set(at, orders.get(at).done(clock.instant()));
        save();
        recorded("order_done", PlanLedger.JSON.createObjectNode().put("order", orderId), Channel.BRAIN);
        publish("order " + orderId + " done");
        return new Answer(true, "");
    }

    /**
     * The oldest order the engine may hand to an agent now ({@link Order#needsHandOn}): an order for work that waits, or an open order to
     * release he gave from the page. One order for work is in work at a time (ledger row 28i-R11pm-8): while one stands in work, the next
     * is not handed on, so that main is not given a second order in place of his answer to a question of the first. Read-only.
     *
     * @return that order; empty when no hand-on is owed, and while an order for work is in work
     */
    public synchronized Optional<Order> orderToHandOn() {
        // an order to release from the page is not held behind work: his typed release word is not held either, and Decision 7 makes the two alike
        boolean workInProgress = orders.stream().anyMatch(Order::workInProgress);
        return orders.stream().filter(Order::needsHandOn).filter(order -> order.kind() == Order.Kind.RELEASE || !workInProgress).findFirst();
    }

    /**
     * Why nothing can be written to this record now: its file was written by a newer jawata, which this engine neither reads nor writes,
     * so a change would live in memory only and be gone at the next start while its caller was told it was made. Every door that changes
     * the record asks this before it changes anything (ledger row 28i-R11pm-6): his commands, the agents' {@code project} tool and the
     * audit a hire leaves.
     *
     * @return the file's sentence; empty when the record can be written
     */
    public Optional<String> cannotBeWritten() {
        return Optional.ofNullable(file.refusal());
    }

    /**
     * Hands on the oldest order that still needs it ({@link #orderToHandOn}): an order for work becomes an order in work, an order to
     * release from the page says when its agent was told; saved, with a history entry {@code order handed on}. The engine calls this at
     * the one place that decides what an idle chat is told next, and tells the chat's agent the order's {@link Order#words}.
     *
     * @return the order after the hand-on; empty, with nothing changed, when no hand-on is owed
     */
    public synchronized Optional<Order> handOnTheNextOrder() {
        Optional<Order> next = orderToHandOn();
        if (next.isEmpty()) {
            return Optional.empty();
        }
        int at = orderAt(next.get().id());
        Order handed = orders.get(at).handedOn(clock.instant());
        orders.set(at, handed);
        save();
        recorded("order handed on", PlanLedger.JSON.createObjectNode().put("order", handed.id()), Channel.HOST);
        publish("order " + handed.id() + " handed on");
        return Optional.of(handed);
    }

    /** Where the order of that id stands in the list of orders; -1 when the record holds none of that id. */
    private int orderAt(String orderId) {
        for (int at = 0; at < orders.size(); at++) {
            if (orders.get(at).id().equals(orderId)) {
                return at;
            }
        }
        return -1;
    }

    /** The id the next order gets: no order is ever taken out of the list, so its length names each order once. */
    private String nextOrderId() {
        return "o" + (orders.size() + 1);
    }

    /** Where the latest order to release stands in the list of orders; -1 before the first one was given. */
    private int latestRelease() {
        for (int at = orders.size() - 1; at >= 0; at--) {
            if (orders.get(at).kind() == Order.Kind.RELEASE) {
                return at;
            }
        }
        return -1;
    }

    /** Puts what the change makes of the latest order to release in its place, in its envelope under the same id; the caller has seen that one is there. */
    private void changeTheLatestRelease(java.util.function.UnaryOperator<org.jawata.mcp.learn.ReleaseOrder> change) {
        int latest = latestRelease();
        orders.set(latest, orders.get(latest).withRelease(change.apply(orders.get(latest).release())));
    }

    /**
     * Empties what a read of the record's file had put into the record before it failed half way: the sprints, the plans attached to stages, the
     * command history, the given orders and the stages told as closed. The ledger's plans are cleared by the file, which owns them. The file is the
     * only caller, and it saves nothing while it does.
     */
    synchronized void forgetWhatWasRestored() {
        sprints.clear();
        attachments.clear();
        history.clear();
        orders.clear();
        announcedClosed.clear();
    }

    /** Sets what {@link #fileState()} says; the file's read sets it when the file it found could not be read. */
    void holdFileState(String state) {
        this.fileState = state;
    }

    /**
     * Notes that this order's release gate in the repository (the absolute normalized path of its folder) ended green on the commit: the open order
     * keeps it per repository, saved with the record, with a history entry {@code release gate green}; the gates of the order's other repositories
     * are kept. False, with nothing changed, when no order is open.
     */
    public synchronized boolean gateWentGreen(String repository, String commit) {
        if (!latestOrderIsOpen()) {
            return false;
        }
        changeTheLatestRelease(open -> open.withGreen(repository, commit));
        save();
        recorded("release gate green", PlanLedger.JSON.createObjectNode().put("repository", repository).put("commit", commit), Channel.HOST);
        publish("release gate green");
        return true;
    }

    /**
     * Notes that this order's release gate in the repository ended red on the commit, with the reason: a history entry {@code release gate red},
     * and the repository's green gate, if it had one, is taken back. THE ORDER STAYS OPEN (his words of 2026-12-15: one release command means
     * the failures are fixed until it is released): the gate is started again under it once the failing test is fixed, and a release stays
     * refused until a gate is green on the commit to be released. False, with nothing changed, when no order is open.
     */
    public synchronized boolean gateWentRed(String repository, String commit, String reason) {
        if (!latestOrderIsOpen()) {
            return false;
        }
        changeTheLatestRelease(open -> open.withoutGreen(repository));
        save();
        recorded("release gate red", PlanLedger.JSON.createObjectNode().put("repository", repository).put("commit", commit).put("reason", reason),
            Channel.HOST);
        publish("release gate red");
        return true;
    }

    /** The sentence that says an order is needed and the record holds none. */
    public static final String NONE_HELD = org.jawata.mcp.learn.ReleaseOrder.NEEDED + " and none is held";

    /** Why this record gives no order that serves the tag; empty when its latest order is open and fits. */
    public synchronized Optional<String> noOpenOrderFor(String tag) {
        return releaseOrder().map(order -> order.notOpenFor(tag)).orElse(Optional.of(NONE_HELD));
    }

    /** The first reason this record's order does not let the repository release at the commit; empty when it does. */
    public synchronized Optional<org.jawata.mcp.learn.ReleaseOrder.Refusal> releaseRefusal(String repository, String head, String tag) {
        return releaseOrder().map(order -> order.refusalFor(repository, head, tag, repositoriesOfTheOrder()))
            .orElse(Optional.of(new org.jawata.mcp.learn.ReleaseOrder.Refusal("NO_RELEASE_WORD", NONE_HELD)));
    }

    /** The repositories the stage of the latest order ships; empty for an unbound order, for no order, and for a stage that names none. */
    public synchronized List<String> repositoriesOfTheOrder() {
        return releaseOrder().flatMap(order -> sprint(order.sprint()).flatMap(held -> held.stage(order.stage()))).map(Stage::repositories).orElse(List.of());
    }

    /**
     * Notes that the release was published in the repository (the absolute normalized path of its folder). A stage that names fewer than two
     * repositories ends the open order at once, as {@link #useReleaseOrder()} does; a stage that names more keeps the repository in the order's
     * {@code published}, saved and recorded, and ends the order USED when every named repository is published. False, with nothing changed, when no
     * order is open.
     */
    public synchronized boolean repositoryPublished(String repository) {
        Optional<org.jawata.mcp.learn.ReleaseOrder> held = releaseOrder();
        if (held.isEmpty() || !held.get().shipsSeveral(repositoriesOfTheOrder())) {
            return useReleaseOrder();
        }
        if (!latestOrderIsOpen()) {
            return false;
        }
        List<String> published = new ArrayList<>(held.get().published());
        if (!published.contains(repository)) {
            published.add(repository);
        }
        changeTheLatestRelease(open -> new org.jawata.mcp.learn.ReleaseOrder(open.sprint(), open.stage(), open.releaseStage(), open.given(), open.how(),
            open.state(), open.gateGreenAt(), published, open.gateGreen(), open.usedAt()));
        save();
        recorded("release repository published", PlanLedger.JSON.createObjectNode().put("repository", repository), Channel.HOST);
        publish("release repository published");
        if (published.containsAll(repositoriesOfTheOrder())) {
            useReleaseOrder();
        }
        return true;
    }

    /**
     * Whether a stage is closed (28i R1.1 P104): the plans under it have all passed ({@link StageProgress#allPassed}) and, when the stage has a
     * checkpoint, the checkpoint's audit lock is open ({@link Sprint#lockOn} with {@link AuditStep#checkpoint}). A stage with no checkpoint owes no
     * audit. Until a stage is closed it still has work, its release row waits, and it is not listed as closed. The one place that says what
     * "closed" means; the run's walk, the snapshot's {@code closed} and its release rows all ask it.
     *
     * @param sprint the name of the sprint
     * @param stage  the id of the stage in it
     * @return whether the stage is closed; false for an unknown sprint or stage
     */
    public synchronized boolean stageClosed(String sprint, String stage) {
        Sprint held = sprints.get(sprint);
        Optional<Stage> found = held == null ? Optional.empty() : held.stage(stage);
        if (found.isEmpty() || !StageProgress.of(plansUnder(sprint, stage), StageProgress.held(this)).allPassed()) {
            return false;
        }
        String checkpoint = found.get().checkpoint();
        return checkpoint == null || checkpoint.isEmpty() || held.lockOn(AuditStep.checkpoint(checkpoint), checkpointVersion(found.get())).isEmpty();
    }

    /**
     * The version of the stage's work that its checkpoint audit must have seen: the commits of the stage's repositories ({@link StageHeads}). A stage
     * with no repository, or with one that cannot be read, has the empty version. Every caller that needs the version of a checkpoint asks here.
     *
     * @param stage the stage whose checkpoint is asked about
     * @return the version the checkpoint audit must have seen, the empty string when the stage has no readable repositories
     */
    private String checkpointVersion(Stage stage) {
        return StageHeads.versionOf(stage.repositories());
    }

    /**
     * Composes the order of a spec-auditor hire for the sprint, gate and checkpoint asked (28i R1.1 P107a): the baseline the audit is measured against
     * and the version it audits, read from the record, not from anyone's words. Read-only.
     *
     * @param asked the sprint, gate and checkpoint asked
     * @return the composed order, or the sentence that says why the record refuses to compose one
     */
    public synchronized AuditOrder.Result auditOrder(AuditOrder asked) {
        Sprint held = sprints.get(asked.sprint());
        if (held == null) {
            return new AuditOrder.Result(null, "audit order refused: the project record holds no sprint " + asked.sprint());
        }
        String refusal = auditOrderRefusal(held, asked);
        if (refusal != null) {
            return new AuditOrder.Result(null, refusal);
        }
        return new AuditOrder.Result(composedOrder(held, asked), "");
    }

    /**
     * The sentence that refuses to compose the order of a known sprint, in this order: the plan or the checkpoint is audited against a spec that is
     * not signed; the spec of the raw to spec gate or the plan of the spec to plan gate has no readable document; the checkpoint is carried by no
     * stage. Null when none refuses.
     */
    private String auditOrderRefusal(Sprint held, AuditOrder asked) {
        String name = asked.sprint();
        Audit.Gate gate = asked.gate();
        if (gate != Audit.Gate.RAW_SPEC && held.documentStep(DocumentStep.SPEC).signed() == null) {
            return "the " + (gate == Audit.Gate.SPEC_PLAN ? "plan" : "checkpoint") + " is audited against the signed spec; " + name + "'s spec is not signed";
        }
        if (gate == Audit.Gate.RAW_SPEC && shaOfDocument(held.documentStep(DocumentStep.SPEC).document()).isEmpty()) {
            return "the spec of " + name + " has no document to audit";
        }
        AuditStep step = new AuditStep(gate, asked.checkpoint() == null ? "" : asked.checkpoint());
        String ofAPhase = phasePlanRefusal(held, step);
        if (ofAPhase != null) {
            return ofAPhase;
        }
        if (gate == Audit.Gate.SPEC_PLAN && shaOfDocument(held.planDocument(step)).isEmpty()) {
            return "the plan of " + step.phase().map(phase -> "phase " + phase + " of ").orElse("") + name + " has no document to audit";
        }
        if (gate == Audit.Gate.CHECKPOINT && checkpointStage(held, asked.checkpoint()) == null) {
            return name + " has no stage with checkpoint " + (asked.checkpoint() == null ? "" : asked.checkpoint());
        }
        return null;
    }

    /** The first stage of the sprint that carries the checkpoint, or null. */
    private static Stage checkpointStage(Sprint held, String checkpoint) {
        return held.stages.stream().filter(stage -> checkpoint != null && !checkpoint.isEmpty() && checkpoint.equals(stage.checkpoint())).findFirst().orElse(null);
    }

    /** The order of a sprint, gate and checkpoint the record does not refuse: the baseline and the audited version read from the record's own readers. */
    private AuditOrder composedOrder(Sprint held, AuditOrder asked) {
        String name = asked.sprint();
        Audit.Gate gate = asked.gate();
        String spec = held.documentStep(DocumentStep.SPEC).document();
        if (gate == Audit.Gate.RAW_SPEC) {
            String baseline = rawSpecBaselineDocument(held);
            return new AuditOrder(name, gate, "", baseline, shaOfDocument(baseline), null, spec, shaOfDocument(spec), true);
        }
        DocumentStepEntry.Signed signed = held.documentStep(DocumentStep.SPEC).signed();
        if (gate == Audit.Gate.SPEC_PLAN) {
            // the sprint's plan, or the plan of the one phase the order names: the order keeps that subject, so the audit row is written under it
            AuditStep step = new AuditStep(gate, asked.checkpoint() == null ? "" : asked.checkpoint());
            String subject = step.phase().isPresent() ? step.checkpoint() : "";
            String plan = held.planDocument(step.phase().isPresent() ? step : AuditStep.plan());
            return new AuditOrder(name, gate, subject, spec, signed.sha256(), signed.at(), plan, shaOfDocument(plan), true);
        }
        Stage carrier = checkpointStage(held, asked.checkpoint());
        return new AuditOrder(name, gate, asked.checkpoint(), spec, signed.sha256(), signed.at(), String.join(", ", carrier.repositories()),
            checkpointVersion(carrier), true);
    }

    /**
     * How the page shows the audit of the SPEC or PLAN phase of a sprint (28i R1.1 P106): the audit of the step's gate, read against the sha of the
     * phase's document now. Read-only.
     *
     * @param sprint the name of the sprint
     * @param phase  the phase
     * @return the display; empty for an unknown sprint, a CLOSED sprint, or a phase other than SPEC and PLAN
     */
    public synchronized Optional<AuditDisplay> documentStepAudit(String sprint, DocumentStep phase) {
        Sprint held = sprints.get(sprint);
        if (held == null || held.standing() == Standing.CLOSED || (phase != DocumentStep.SPEC && phase != DocumentStep.PLAN)) {
            return Optional.empty();
        }
        return Optional.of(held.displayOf(phase == DocumentStep.SPEC ? AuditStep.spec() : AuditStep.plan(), shaOfDocument(held.documentStep(phase).document())));
    }

    /**
     * What locks the SPEC or PLAN phase of a sprint, the sentence {@link Sprint#lockOn} answers for the step and the sha of the phase's document now.
     * Read-only.
     *
     * @param sprint the name of the sprint
     * @param phase  the phase
     * @return the lock sentence; empty when nothing locks the step, and wherever {@link #phaseAudit} is empty
     */
    public synchronized Optional<String> documentStepLock(String sprint, DocumentStep phase) {
        if (documentStepAudit(sprint, phase).isEmpty()) {
            return Optional.empty();
        }
        Sprint held = sprints.get(sprint);
        return held.lockOn(phase == DocumentStep.SPEC ? AuditStep.spec() : AuditStep.plan(), shaOfDocument(held.documentStep(phase).document()));
    }

    /**
     * How the page shows the audit of a stage's checkpoint (28i R1.1 P106): the audit of the checkpoint gate, read against {@link #checkpointVersion}.
     * Read-only.
     *
     * @param sprint the name of the sprint
     * @param stage  the id of the stage in it
     * @return the display; empty for an unknown sprint or stage, a CLOSED sprint, or a stage with an empty checkpoint
     */
    public synchronized Optional<AuditDisplay> stageAudit(String sprint, String stage) {
        Sprint held = sprints.get(sprint);
        if (held == null || held.standing() == Standing.CLOSED) {
            return Optional.empty();
        }
        return held.stage(stage).filter(found -> found.checkpoint() != null && !found.checkpoint().isEmpty())
            .map(found -> held.displayOf(AuditStep.checkpoint(found.checkpoint()), checkpointVersion(found)));
    }

    /**
     * His command: overrides the lock of one step of an imported or open sprint, for the version the step would sign or approve now, with his words.
     * Refused, and nothing changes, from any channel but HOST, for an unknown sprint, a found or closed sprint, blank words, a checkpoint no stage
     * of the sprint carries, and a step whose lock is already open. The override is held on the sprint and kept in the file.
     *
     * @param from   the channel the command arrived on
     * @param sprint the name of the sprint
     * @param step   the step to override
     * @param words  the question he confirmed or the words he typed
     * @param how    how he gave it
     * @return applied, or the reason it was refused
     */
    public synchronized Answer override(Channel from, String sprint, AuditStep step, String words, ReleaseOrder.How how) {
        String refusal = hisCommandOnly("override", from);
        if (refusal != null) {
            return new Answer(false, refusal);
        }
        Sprint held = sprints.get(sprint);
        if (held == null) {
            return new Answer(false, "no sprint " + sprint);
        }
        if (held.standing == Sprint.Standing.FOUND || held.standing == Sprint.Standing.CLOSED) {
            return new Answer(false, "override: sprint " + sprint + " is " + lower(held.standing) + "; an override is given on an imported or open sprint");
        }
        if (words == null || words.isBlank()) {
            return new Answer(false, "override: the words are blank; give the question he confirmed or the words he typed");
        }
        boolean checkpoint = step.gate() == Audit.Gate.CHECKPOINT;
        Stage carrier = !checkpoint ? null
            : held.stages.stream().filter(stage -> !step.checkpoint().isEmpty() && step.checkpoint().equals(stage.checkpoint())).findFirst().orElse(null);
        if (checkpoint && carrier == null) {
            return new Answer(false, "override: no stage of sprint " + sprint + " carries the checkpoint " + step.checkpoint());
        }
        String word = switch (step.gate()) {
            case RAW_SPEC -> "spec";
            case SPEC_PLAN -> "plan";
            case CHECKPOINT -> "checkpoint";
        };
        String version = versionNow(held, step, carrier);
        if (held.lockOn(step, version).isEmpty()) {
            return new Answer(false, "nothing to override: the " + (checkpoint ? word + " " + step.checkpoint() : word) + " audit of " + sprint + " does not lock its step");
        }
        ReleaseOrder.How given = how == null ? ReleaseOrder.How.VIEW : how;
        held.overrides.add(new Override(step, version, clock.instant(), given, words));
        ObjectNode arguments = PlanLedger.JSON.createObjectNode().put("sprint", sprint).put("step", word);
        if (carrier != null) {
            arguments.put("stage", carrier.id());
        }
        arguments.put("words", words).put("how", given.name());
        save();
        recorded("override", arguments, from);
        publish("override of the " + word + " audit of sprint " + sprint);
        return new Answer(true, "");
    }

    /**
     * The version a step would sign or approve now, as {@link #phaseLock}, {@link #approvePlan} and {@link #stageAudit} read it: the SHA-256 of the
     * SPEC or PLAN document, and {@link #checkpointVersion} of the stage that carries a checkpoint.
     */
    private String versionNow(Sprint held, AuditStep step, Stage carrier) {
        return switch (step.gate()) {
            case RAW_SPEC -> shaOfDocument(held.documentStep(DocumentStep.SPEC).document());
            case SPEC_PLAN -> shaOfDocument(held.planDocument(step));
            case CHECKPOINT -> checkpointVersion(carrier);
        };
    }
}
