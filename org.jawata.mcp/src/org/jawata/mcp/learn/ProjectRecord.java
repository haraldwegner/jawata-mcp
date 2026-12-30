package org.jawata.mcp.learn;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import java.util.stream.Collectors;

import org.jawata.mcp.agent.Channel;
import org.jawata.mcp.learn.ProjectRecord.Sprint.Standing;
import org.jawata.mcp.learn.RecordPublisher.PushState;
import org.jawata.mcp.step.GateOutcome;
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
    public enum DocumentStep {
        /** The raw idea: the brainstorm document, which the sprint's RAW_SPEC audit reads. */
        BRAINSTORM,
        /** The spec document; the sign-off of it is the one the spec's audit lock waits for. */
        SPEC,
        /** The audit of the raw spec; its state is never stored but worked out from the sprint's audits, and it is passed over while no audit exists. */
        AUDIT,
        /** The wait for his sign-off: the step {@code waitsAt} answers, in place of the step found, while the sprint holds an open sign-off wait. */
        SIGN_OFF,
        /** The design document of the sprint. */
        DESIGN,
        /** The plan document of the sprint; the plan audit and his approval of the plan are about it. */
        PLAN
    }

    /** How far a phase has got. */
    public enum DocumentStepState {
        /** The phase has no document, its document is missing, or it is still the template. */
        NOT_STARTED,
        /** The phase has a document that exists and is no longer the template, and it was not signed off. */
        IN_PROGRESS,
        /** The phase was signed off (for AUDIT: the latest raw-spec audit counts, signs off and saw the spec as it is now). */
        DONE
    }

    /**
     * One thing of a sprint that is really his: a spec or plan whose audit lock is open and that waits for his sign-off or his approval.
     *
     * @param kind     which thing it is
     * @param sentence the sentence he reads
     */
    public record Wait(Kind kind, String sentence) {

        /** What he is waited for: the sign-off of the spec, the approval of the plan, or the decision of an open showstopper. */
        public enum Kind {
            /** A spec whose audit lock is open waits for his sign-off. */
            SIGN_OFF,
            /** A plan whose audit lock is open waits for his approval. */
            APPROVE_PLAN,
            /** A showstopper of the sprint is open and waits for his decision. */
            SHOWSTOPPER,
            /** A finding of the sprint is built and waits for him to see it live. */
            SEE_LIVE
        }
    }

    /**
     * One phase of a sprint: its document, how far it has got and the sign-offs it has had, in the order they came in; the latest governs the
     * version he signed.
     *
     * @param document the path of the phase's document, or the empty string when it has none
     * @param state    how far the phase has got
     * @param entries  the sign-offs of the phase, oldest first; empty when the phase was never signed off (the list is copied and cannot change)
     */
    public record DocumentStepEntry(String document, DocumentStepState state, List<SignOffEntry> entries) {

        /** The entries are copied, so an entry list handed in can change nothing in the step. */
        public DocumentStepEntry {
            entries = List.copyOf(entries);
        }

        /**
         * The version of the document as he signed it off, from the latest entry; null when the phase has no entry.
         *
         * @return the sha and the time of the latest entry, or null when the step has none
         */
        public Signed signed() {
            if (entries.isEmpty()) {
                return null;
            }
            SignOffEntry latest = entries.get(entries.size() - 1);
            return new Signed(latest.sha256(), latest.at());
        }

        /**
         * A phase entry with the one signed version the file of the old shape held: it reads as one entry of the way VIEW, no words, no commit, the
         * version's sha and its time.
         *
         * @param document the path of the phase's document
         * @param state    how far the phase has got
         * @param signed   the signed version, or null when the phase was never signed off
         */
        public DocumentStepEntry(String document, DocumentStepState state, Signed signed) {
            this(document, state, signed == null ? List.<SignOffEntry>of()
                : List.of(new SignOffEntry(signed.at(), "", SignOffEntry.Way.VIEW, document, "", signed.sha256())));
        }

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
            this(document, state, List.<SignOffEntry>of());
        }
    }

    /**
     * One sign-off of a document step, kept as an entry of the step: entries append, the latest governs the signed version of the step and the
     * earlier ones stay as its history.
     *
     * @param at       when the sign-off was given
     * @param words    his words verbatim; the empty string for his click in the dashboard, where the way says where the sign-off came from
     * @param way      the way the sign-off came in
     * @param document the path of the document that was signed
     * @param commit   the commit of the plans repository that holds the document at signing; the empty string when none can be read
     * @param sha256   the SHA-256 (hex) of the document's bytes at the moment of signing
     */
    public record SignOffEntry(Instant at, String words, Way way, String document, String commit, String sha256) {

        /**
         * The way a sign-off came in: {@link #VIEW}, {@link #CHAT} and {@link #FILE}.
         */
        public enum Way {
            /** His click in the dashboard. */
            VIEW,
            /** His sign-off typed in the chat, entered by main with his words verbatim. */
            CHAT,
            /** An entry written in a file (a sign-off line of a document) and taken up by the Import order. */
            FILE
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
     * @param phase         the phase of the sprint the stage is in; the empty string for none
     */
    public record FoundStage(String id, String after, String title, String origin, String checkpoint, boolean releaseAdvice,
        String releaseReason, List<String> repositories, String phase) {

        /** A stage that is in no phase. */
        public FoundStage(String id, String after, String title, String origin, String checkpoint, boolean releaseAdvice, String releaseReason,
            List<String> repositories) {
            this(id, after, title, origin, checkpoint, releaseAdvice, releaseReason, repositories, "");
        }
    }

    /**
     * One phase of a sprint found in the plans folder: its name and the plan document it lives in.
     *
     * @param name the phase's name, such as {@code 2e}
     * @param plan the plan document that holds its stages; the empty string when the sprint's plan holds them
     */
    public record FoundPhase(String name, String plan) {
    }

    /**
     * One audit file of a sprint found in the plans folder. It has no phase of its own: the audit of a phase's own plan is carried as gate
     * SPEC_PLAN with the checkpoint text {@code phase:<name>} (see {@link AuditStep#plan(String)} and {@link AuditStep#phase()}), and
     * {@link ProjectRecord#found} refuses it when the sprint found has no phase of that name.
     *
     * @param gate       the gate the audit belongs to
     * @param checkpoint the checkpoint, for the CHECKPOINT gate; for the SPEC_PLAN gate the text {@code phase:<name>} when the file audits one
     *                   phase's own plan, else the empty string
     * @param file       the path of the audit file
     * @param round      the round the audit took, or 0 for the next round
     */
    public record FoundAudit(Audit.Gate gate, String checkpoint, String file, int round) {
    }

    /**
     * One sign-off file of a phase of a sprint found in the plans folder.
     *
     * @param step  the phase the file signs off
     * @param file  the path of the sign-off file
     * @param date  the ISO date of the sign-off line, or the empty string: the day of the import is then taken from the clock
     * @param words his words as the line quotes them, or the empty string
     */
    public record FoundSignOff(DocumentStep step, String file, String date, String words) {

        /** A sign-off file with no date and no words. */
        public FoundSignOff(DocumentStep step, String file) {
            this(step, file, "", "");
        }
    }

    /**
     * A sign-off file of a phase that was imported with the sprint and is held on it ({@code importedSignOffs}); the Import order turns each one into a
     * sign-off entry of its phase with the way FILE ({@link ProjectRecord#importedByOrder}), taking the date and the words from the line.
     *
     * @param step   the phase the file signs off
     * @param file    the path of the sign-off file
     * @param fileSha the SHA-256 (hex) of the file's bytes as it was when imported
     * @param date    the ISO date of the sign-off line, or the empty string
     * @param words   his words as the line quotes them, or the empty string
     */
    public record ImportedSignOff(DocumentStep step, String file, String fileSha, String date, String words) {

        /** An imported sign-off file with no date and no words, as a record file of before the line carried them reads. */
        public ImportedSignOff(DocumentStep step, String file, String fileSha) {
            this(step, file, fileSha, "", "");
        }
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

    /**
     * Where a work plan hangs: the sprint and the stage of it. It is what {@link #plansUnder} is asked by and what
     * {@link #stagesOfPlansOwnedBy} lists for one session's plans; two attachments are equal when both parts are, which is what makes that list
     * hold each pair once.
     *
     * @param sprint the name of the sprint the plan is attached under
     * @param stage  the id of the stage of that sprint the plan is attached under
     */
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

        /** The refusal of a phase given with a gate other than SPEC_PLAN: the sentence of both doors that take an audit with a phase. */
        public static String phaseWithOtherGateRefusal(String door, String phase, Audit.Gate gate) {
            return door + " names the phase " + phase + " with gate " + gate
                + ": only the plan of a phase is audited, so a phase goes with gate SPEC_PLAN";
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

        /**
         * The {@code audit} argument of a hire that stands for this step, the inverse of {@link AuditOrder#from}: the sprint and the gate, then the
         * checkpoint of a checkpoint step and the phase of a phase's plan, nothing else.
         */
        public ObjectNode asArgument(String sprint) {
            ObjectNode argument = PlanLedger.JSON.createObjectNode().put("sprint", sprint).put("gate", gate.name());
            if (gate == Audit.Gate.CHECKPOINT) {
                argument.put("checkpoint", checkpoint);
            }
            phase().ifPresent(of -> argument.put("phase", of));
            return argument;
        }
    }

    /**
     * What locks a step: the sprint, the step, the state of its audit in his words, and the id of the stage that carries the checkpoint (the empty
     * string when none, or when the step is no checkpoint). The one place that composes the person's sentence and the agents' hire call.
     */
    public record Lock(String sprint, AuditStep step, String state, String stage) {

        /**
         * The sentence shown to the person, on the page and in the chat: that the step waits for its audit, in what state, and the typed override that
         * lets it through. It names no seat and no argument; the agents' exact hire call is {@link #hireCall()}.
         */
        public String sentence() {
            String waits = " of " + sprint + " waits for its audit: " + state + ".";
            String letThrough = " to let it through.";
            return switch (step.gate()) {
                case RAW_SPEC -> "The spec" + waits + " Type /override " + sprint + " spec" + letThrough;
                case SPEC_PLAN -> step.phase().isPresent()
                    ? "The plan of phase " + step.phase().get() + waits + " Type /override " + sprint + " plan " + step.phase().get() + letThrough
                    : "The plan" + waits + " Type /override " + sprint + " plan" + letThrough;
                case CHECKPOINT -> "Checkpoint " + step.checkpoint() + waits
                    + (stage.isEmpty() ? "" : " Type /override " + sprint + " checkpoint " + stage + letThrough);
            };
        }

        /** The exact {@code audit} argument a hire takes for this step, for the agents that read the snapshot. */
        public ObjectNode hireCall() {
            return step.asArgument(sprint);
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

    /**
     * A showstopper (28i R1.1 C2c H2): a fact the record keeps that an agent raised, when the audits of one step went round and the run cannot go on
     * until he decides. It is held on the sprint, like an override, and is written and read by the record's file. Which stage or document step it is
     * of is derived from {@code step}: CHECKPOINT goes to the stage whose checkpoint equals it, RAW_SPEC to the spec, SPEC_PLAN to the plan or the
     * phase's plan. The rounds are not held: {@link Sprint#roundsOf} counts them from the audits at every read.
     *
     * @param id            the id the sprint gave it, such as x1
     * @param step          the step whose audits it follows
     * @param requirement   what must be decided
     * @param watch         the file the raiser watched: the one it points at
     * @param noErrorFound  whether the rounds found no error, so that the engine put its own Analyse choice first
     * @param choices       what he may choose, in the order shown
     * @param raisedAt      when it was raised
     * @param raisedBy      who raised it
     * @param decided       how he decided, or null while it is open
     */
    public record Showstopper(String id, AuditStep step, String requirement, String watch, boolean noErrorFound, List<Choice> choices, Instant raisedAt,
        String raisedBy, Decided decided) {

        /** What the engine's own Analyse choice means: its words belong here. */
        public static final String ANALYSE_MEANS = "find why the audits refuse when the rounds found no error, starting from the history of the lines the rounds changed,"
            + " and report the cause before any further fix";

        /** The label of the engine's own choice. */
        public static final String ANALYSE = "Analyse";

        /** What the row says of the cause: that no error was found, or else the requirement. */
        public String said() {
            return noErrorFound ? "no error found that explains the refusal" : requirement;
        }

        /** This showstopper, decided as given: the one copy a decision makes, held by the sprint's decide. */
        Showstopper decidedBy(Decided how) {
            return new Showstopper(id, step, requirement, watch, noErrorFound, choices, raisedAt, raisedBy, how);
        }
    }

    /**
     * One thing he may choose on a showstopper.
     *
     * @param label what the button says
     * @param means what choosing it does
     * @param kind  ORDER is handed to main, OVERRIDE is D17's override of the step
     */
    public record Choice(String label, String means, Kind kind) {

        /** What choosing it does to the step: an order handed to main, or his override of the step's lock. A retry is neither. */
        public enum Kind {
            /** Choosing it gives main an order (a DECISION order is entered, waiting). */
            ORDER,
            /** Choosing it overrides the step's audit lock with the choice's means as his words. */
            OVERRIDE
        }
    }

    /**
     * How he decided a showstopper.
     *
     * @param choice  the index of the choice he took
     * @param at      when
     * @param orderId the id of the order the choice gave, the empty string for an override
     */
    public record Decided(int choice, Instant at, String orderId) {
    }

    /**
     * One choice as the caller gave it: the kind is the text the caller wrote, which the record reads as ORDER or OVERRIDE and refuses otherwise.
     *
     * @param label the choice's label
     * @param means what choosing it does
     * @param kind  the kind as written
     */
    public record ChoiceAsked(String label, String means, String kind) {
    }

    /**
     * What an agent asks when it raises a showstopper. The rounds are not part of it: the record counts them from the audits.
     *
     * @param sprint        the sprint
     * @param gate          the gate text: RAW_SPEC, SPEC_PLAN or CHECKPOINT
     * @param checkpoint    the checkpoint's name for the CHECKPOINT gate
     * @param phase         the phase whose plan is meant, for the SPEC_PLAN gate; blank for the sprint's plan
     * @param requirement   what must be decided
     * @param watch         the path of the file watched
     * @param noErrorFound  whether the rounds found no error
     * @param choices       the caller's choices
     */
    public record ShowstopperRequest(String sprint, String gate, String checkpoint, String phase, String requirement, String watch, boolean noErrorFound,
        List<ChoiceAsked> choices) {
    }

    private final PlanLedger ledger;
    private final PlanRecordFile file;
    private final Clock clock;
    private final Map<String, Sprint> sprints = new LinkedHashMap<>();
    private final Map<PlanId, Attachment> attachments = new LinkedHashMap<>();
    private static final int HISTORY_LIMIT = 200;
    private final List<CommandEntry> history = new ArrayList<>();
    /** Every order of his, oldest first, each in its envelope; an order to release is the envelope around its release order (28i R1.1 E5a). */
    private final OrderList orders = new OrderList();
    private final java.util.List<Runnable> listeners = new java.util.concurrent.CopyOnWriteArrayList<>();
    private volatile ObjectNode shape;
    private volatile String fileState = "in memory: no file";
    /** Whether the record's control file is in a plans folder, the one the host handed over or the one he named since, whatever {@link #fileState} says about reading it. */
    private volatile boolean keptInPlansFolder;
    private volatile Path controlFile;
    private volatile RecordPublisher publisher;
    /** How the record gets a publisher for a plans folder; the engine hands it over ({@link #publishBy}), and until then no folder has one. */
    private volatile java.util.function.Function<Path, Optional<RecordPublisher>> publishers = folder -> Optional.empty();

    /**
     * Tells whether the owner of a plan is a hire that still runs; the engine hands it over ({@link #ownersLiveBy}). Until then every owner counts as
     * alive, so any plan with an owner stops his Import.
     */
    private volatile java.util.function.Predicate<String> ownerLives = owner -> true;
    /** Those who may hold a run of the marked stages over this record, each asked for the run it holds now ({@link #runHeldBy}). */
    private final java.util.List<java.util.function.Supplier<Run>> runHolders = new java.util.concurrent.CopyOnWriteArrayList<>();
    private volatile RecordPublisher.PushState pushed = NOTHING_PUBLISHED;
    /** The stages (sprint and stage id) the record has read closed and told the publisher about, so each is published once; guarded by the record's lock. */
    private final java.util.Set<String> announcedClosed = new java.util.HashSet<>();
    /** The latest of the checks that follow a change of a plan, each started after the one before it ended; guarded by {@link #closingTurn}. */
    private java.util.concurrent.CompletableFuture<Void> closing = java.util.concurrent.CompletableFuture.completedFuture(null);
    private final Object closingTurn = new Object();
    /** What reads the version of a stage's repositories for its checkpoint: the heads of git by default ({@link #readHeadsWith} replaces it). */
    private volatile java.util.function.Function<java.util.List<String>, String> heads = StageHeads::versionOf;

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
        return keptInFile(controlFile, oldLedgerFile, Clock.systemUTC());
    }

    /** The record of {@link #keptInFile(Path, Path)} that reads its time, for the entries it writes and the names of the copies it keeps, from {@code clock}. */
    static ProjectRecord keptInFile(Path controlFile, Path oldLedgerFile, Clock clock) {
        PlanLedger kept = new PlanLedger();
        ProjectRecord record = new ProjectRecord(kept, kept.getPlanRecordFile(), clock);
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
        noteTotals();
        file.saveRecord(this);
        announce();
    }

    /** Saves the record, tells the listeners, and publishes the saved file with the message: a meaningful change D1 names reaches a commit. */
    private void changed(String message) {
        changed();
        publish(message);
    }

    /** Saves the record to its file without telling the listeners: the first save of a command, whose history entry is saved and told next. */
    private void save() {
        noteTotals();
        file.saveRecord(this);
    }

    /**
     * Notes the totals of every sprint before the record is written, the one place every change passes: each row whose total differs from the one the
     * sprint kept is kept anew and has its {@code steps_changed} entry in the history, which is trimmed to its last {@value #HISTORY_LIMIT} entries.
     */
    private synchronized void noteTotals() {
        if (file.isReading()) {
            return;
        }
        Instant now = clock.instant();
        for (Sprint held : sprints.values()) {
            held.noteTotals(now, history::add);
        }
        while (history.size() > HISTORY_LIMIT) {
            history.remove(0);
        }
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

    /**
     * Hangs the sprint plan under a stage of a sprint, so the plan's steps count toward that stage and the stage's progress, and the
     * attachment is then what {@link #plansUnder} and {@link #notAttached} answer by and what {@link #stagesOfPlansOwnedBy} reads for a session. A plan attached
     * again moves to the new stage. On success the record is changed and saved, and the stages that closed by it are published. Nothing is
     * entered, and false answers, when the record file cannot be written ({@link #cannotBeWritten}: a newer jawata wrote it), when the
     * ledger holds no mark of the plan, and when the sprint or the stage in it is unknown.
     *
     * @param plan    the plan to hang
     * @param sprint  the name of the sprint
     * @param stageId the id of a stage of that sprint
     * @return true when the plan hangs under the stage now, false when it was refused
     */
    public synchronized boolean attach(PlanId plan, String sprint, String stageId) {
        if (cannotBeWritten().isPresent()) {
            return false;
        }
        Sprint held = sprints.get(sprint);
        if (ledger.marks(plan).isEmpty() || held == null || held.stage(stageId).isEmpty()) {
            return false;
        }
        attachments.put(plan, new Attachment(sprint, stageId));
        changed();
        publishClosedStages();
        return true;
    }

    /**
     * The names of every sprint that holds a stage of that id, in the record's order: none, one, or several. A caller that must refuse an id two
     * sprints hold names them all from this list.
     *
     * @param stageId the id of the stage
     * @return the holding sprints' names, empty when no sprint holds the stage
     */
    public synchronized List<String> sprintsHoldingStage(String stageId) {
        return sprints.values().stream().filter(sprint -> sprint.stage(stageId).isPresent()).map(Sprint::name).toList();
    }

    /** The plans hanging under that stage of that sprint, oldest first. */
    public synchronized List<PlanId> plansUnder(String sprint, String stageId) {
        Attachment wanted = new Attachment(sprint, stageId);
        return sprintPlans().stream().filter(id -> wanted.equals(attachments.get(id))).toList();
    }

    /**
     * The sprint and stage pairs the plans of one session hang under: the pairs of the attached sprint plans the ledger records that session as the
     * owner of ({@link PlanLedger#ownerOf}), each pair once however many of its plans hang there, in the order the plans were entered. A plan of
     * that session that hangs under no stage adds no pair.
     *
     * @param owner the session's caller id; a blank one owns nothing
     * @return the distinct pairs, empty when the session owns no attached plan
     */
    public synchronized List<Attachment> stagesOfPlansOwnedBy(String owner) {
        if (owner == null || owner.isBlank()) {
            return List.of();
        }
        return sprintPlans().stream().filter(id -> owner.equals(ledger.ownerOf(id))).map(attachments::get).filter(Objects::nonNull).distinct().toList();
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

    /**
     * What a stage serves: one deliverable of its sprint, or the fixes (a stage that is a fix), or nothing (unplaced). It is never both a
     * deliverable and a fix. A fix is told apart from a deliverable by this value and by nothing else; it is not read from the stage's origin.
     *
     * @param deliverable the deliverable the stage serves, exactly as the sprint holds it; the empty string when it serves none (never null)
     * @param fixed       whether the stage is a fix (named so that it does not clash with the factory {@link #fix()})
     */
    public record Serves(String deliverable, boolean fixed) {

        /** Refuses a deliverable together with a fix, and turns a null deliverable into the empty string. */
        public Serves {
            deliverable = deliverable == null ? "" : deliverable;
            if (!deliverable.isEmpty() && fixed) {
                throw new IllegalArgumentException("a stage serves a deliverable or is a fix, not both");
            }
        }

        /** The serves of a stage that serves the deliverable of that name (stripped). */
        public static Serves deliverable(String name) {
            return new Serves(name == null ? "" : name.strip(), false);
        }

        /** The serves of a stage that is a fix. */
        public static Serves fix() {
            return new Serves("", true);
        }

        /** The serves of a stage placed nowhere. */
        public static Serves none() {
            return new Serves("", false);
        }

        /** The row key of this serves: {@code deliverable:<name>}, {@code fixes} or {@code unplaced}; the only place that composes it. */
        public String rowKey() {
            if (!deliverable.isEmpty()) {
                return "deliverable:" + deliverable;
            }
            return fixed ? "fixes" : "unplaced";
        }
    }

    /** One stage of a sprint. */
    public static final class Stage {

        /** The name of the phase the stage is in; the empty string when its sprint is not cut into phases or the stage is in none. */
        private String phase = "";
        private Serves serves = Serves.none();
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

        /** What this stage serves: a deliverable of its sprint, the fixes, or nothing. */
        public Serves serves() {
            return serves;
        }

        /** The stage's id, the key the sprint holds it under and the one the commands and plan_steps name it by. */
        public String id() {
            return id;
        }

        /** The stage's title, as the plan or his words gave it. */
        public String title() {
            return title;
        }

        /** His quoted words, the finding ids, or "from the plan": on whose word the stage exists. */
        public String origin() {
            return origin;
        }

        /** The name of the checkpoint this stage carries, whose audit the checkpoint gate reads; the empty string when it carries none. */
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
        public enum Standing {
            /** The sprint was found in the plans folder and is only listed: it is imported by his {@code import_sprint} or by the Import order. */
            FOUND,
            /** The sprint was imported but what it holds is not yet signed: its audits do not count until the import is signed. */
            IMPORTED,
            /** The sprint is at work: its phases and stages move. */
            OPEN,
            /** The sprint is closed: it waits at no document step, holds no waits and takes no further work. */
            CLOSED
        }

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
        /** The path of this sprint's findings ledger, held for the Import by order to read in; not kept in the record's file. Empty when none. */
        private String findingsLedger = "";
        /** The path of the stages file of this sprint's findings ledger, held beside {@link #findingsLedger}; not kept in the record's file. */
        private String findingsStages = "";
        /** The headings of the old plan that fit nowhere, for him to settle. */
        private final List<String> unplaced = new ArrayList<>();
        private final List<Override> overrides = new ArrayList<>();
        /** The showstoppers agents raised on this sprint, in the order raised. */
        private final List<Showstopper> showstoppers = new ArrayList<>();
        /** The findings agents entered into this sprint, in the order entered. */
        private final List<SprintFinding> findings = new ArrayList<>();
        /** The total of steps each progress row (and {@code whole}) had when it last changed, when and by how many; noted at every save of the record. */
        private final Map<String, SprintProgress.Kept> totals = new LinkedHashMap<>();
        /** What the sprint delivers, in the spec's words. A sprint may have deliverables and no stages. */
        private final List<String> deliverables = new ArrayList<>();
        /** The phases the sprint is cut into, in their order; empty for a sprint that is not cut into phases. */
        private final List<Phase> phases = new ArrayList<>();
        /** The count of the headings of the imported plan that fit nowhere; 0 for a sprint not imported from a plan that had any. */
        private int otherHeadings;
        /** The calendar day the spec was signed, as the spec's status line named it when the sprint was found; null until one was entered. */
        private java.time.LocalDate specSignedOn;
        /** The count of the raw document's additions after the spec's sign-off, as the record last counted them; 0 until one was written. */
        private int additions;

        Sprint(String name) {
            this.name = name;
        }

        /** The sprint's name: the key it is held under in the record and the one every command and tool names it by. */
        public String name() {
            return name;
        }

        /**
         * The document step the sprint waits at: empty when the sprint is CLOSED, when any of its stages has started (see
         * {@link #anyStageStarted()}: a sprint at work states its progress by its stages, not by its documents), or when every document step is
         * DONE; else the first step, in the order of {@link DocumentStep}, that is not DONE. The AUDIT step is passed over while it is
         * NOT_STARTED (no audit exists, so none runs): AUDIT is answered only when an audit exists and does not yet sign off the current spec.
         * One exception: when the step found is not BRAINSTORM and the sprint holds an open sign-off wait ({@link Wait.Kind#SIGN_OFF}), the
         * answer is {@link DocumentStep#SIGN_OFF}. Never null.
         *
         * @return the step the sprint waits at, or empty when there is none
         */
        public Optional<DocumentStep> waitsAt() {
            if (standing == Standing.CLOSED || anyStageStarted()) {
                return Optional.empty();
            }
            for (DocumentStep step : DocumentStep.values()) {
                DocumentStepState state = documentStep(step).state();
                if (state == DocumentStepState.DONE || step == DocumentStep.AUDIT && state == DocumentStepState.NOT_STARTED) {
                    continue;
                }
                if (step != DocumentStep.BRAINSTORM && holdsOpenSignOffWait()) {
                    return Optional.of(DocumentStep.SIGN_OFF);
                }
                return Optional.of(step);
            }
            return Optional.empty();
        }

        /**
         * Whether any stage of the sprint has started: a plan hangs under it ({@link ProjectRecord#plansUnder}) or it is closed
         * ({@link ProjectRecord#stageClosed}). A sprint with such a stage is at work and waits at no document step.
         *
         * @return true when at least one stage has plans attached or is closed
         */
        public boolean anyStageStarted() {
            for (Stage stage : stages()) {
                if (!plansUnder(name, stage.id()).isEmpty() || stageClosed(name, stage.id())) {
                    return true;
                }
            }
            return false;
        }

        /** Whether the sprint holds an open sign-off wait, that is, its spec is written and waits for his sign-off. */
        private boolean holdsOpenSignOffWait() {
            for (Wait wait : waits()) {
                if (wait.kind() == Wait.Kind.SIGN_OFF) {
                    return true;
                }
            }
            return false;
        }

        /** The sprint's own move to IMPORTED: a FOUND sprint becomes IMPORTED, any other is refused with its standing named; changes nothing when refused. */
        Answer imported() {
            if (standing != Standing.FOUND) {
                return new Answer(false, "import_sprint: sprint " + name + " is " + lower(standing) + "; only a FOUND sprint is imported");
            }
            standing = Standing.IMPORTED;
            return new Answer(true, "");
        }

        /** The sprint's own move to CLOSED: any sprint not closed yet becomes CLOSED, a closed one is refused; changes nothing when refused. */
        Answer closed() {
            if (standing == Standing.CLOSED) {
                return new Answer(false, "close_sprint: sprint " + name + " is already closed");
            }
            standing = Standing.CLOSED;
            return new Answer(true, "");
        }

        /**
         * The sprint's own signing of what it imported: refused when FOUND or CLOSED, or when it is OPEN with nothing left to sign; otherwise every
         * audit that awaits his signature is signed at {@code now}, each imported sign-off makes its phase DONE with the document the phase has,
         * and the sprint becomes OPEN. Changes nothing when refused.
         */
        Answer signedImport(Instant now) {
            if (standing == Standing.FOUND) {
                return new Answer(false, "import: sprint " + name + " is found, not imported; import it first");
            }
            if (standing == Standing.CLOSED) {
                return new Answer(false, "import: sprint " + name + " is closed");
            }
            boolean unsigned = audits.stream().anyMatch(Audit::awaitsSignature);
            boolean everySignOffDone = importedSignOffs.stream().allMatch(signOff -> documentStep(signOff.step()).state() == DocumentStepState.DONE);
            if (standing == Standing.OPEN && !unsigned && everySignOffDone) {
                return new Answer(false, "import: sprint " + name + " has nothing imported to sign");
            }
            List<Audit> signed = new ArrayList<>();
            for (Audit audit : audits) {
                signed.add(audit.signedAt(now));
            }
            restoreAudits(signed);
            for (ImportedSignOff signOff : importedSignOffs) {
                setDocumentStep(signOff.step(), documentStep(signOff.step()).document(), DocumentStepState.DONE);
            }
            standing = Standing.OPEN;
            return new Answer(true, "");
        }

        /** The SHA-256 of the document an audit of that gate is measured against: the raw document (else the brainstorm) or the spec; empty for a checkpoint. */
        private String baselineShaOf(Audit.Gate gate) {
            if (gate == Audit.Gate.RAW_SPEC) {
                return shaOfDocument(rawSpecBaselineDocument());
            }
            return gate == Audit.Gate.SPEC_PLAN ? shaOfDocument(documentStep(DocumentStep.SPEC).document()) : "";
        }

        private String rawSpecBaselineDocument() {
            return documents.raw().isEmpty() ? documentStep(DocumentStep.BRAINSTORM).document() : documents.raw();
        }

        /** The SHA-256 of the document an audit of that gate audits: the spec or the plan; empty for a checkpoint. */
        private String auditedShaOf(Audit.Gate gate) {
            if (gate == Audit.Gate.RAW_SPEC) {
                return shaOfDocument(documentStep(DocumentStep.SPEC).document());
            }
            return gate == Audit.Gate.SPEC_PLAN ? shaOfDocument(documentStep(DocumentStep.PLAN).document()) : "";
        }

        /**
         * The SHA-256 of the document an audit of that step audits: as {@link #auditedShaOf(Audit.Gate)}, and for the plan of one phase that
         * phase's own plan, so that an audit of a phase's plan is never stamped with the version of the sprint's plan.
         */
        private String auditedShaOf(AuditStep step) {
            return step.phase().isPresent() ? shaOfDocument(planDocument(step)) : auditedShaOf(step.gate());
        }

        /**
         * The version an imported audit is stamped as having seen: as {@link #auditedShaOf}, and for a checkpoint the {@link ProjectRecord#checkpointVersion} of the stage
         * that carries it now (the stamp the hired path takes from the composed order), so that the audit counts for the commits it was imported on.
         */
        private String importedAuditedShaOf(Audit.Gate gate, String checkpoint) {
            Stage carrier = gate == Audit.Gate.CHECKPOINT ? checkpointStage(checkpoint) : null;
            return carrier == null ? auditedShaOf(new AuditStep(gate, checkpoint == null ? "" : checkpoint)) : checkpointVersion(carrier);
        }

        /** The first stage of the sprint that carries the checkpoint, or null. */
        private Stage checkpointStage(String checkpoint) {
            return stages.stream().filter(stage -> checkpoint != null && !checkpoint.isEmpty() && checkpoint.equals(stage.checkpoint())).findFirst().orElse(null);
        }

        /**
         * The version a step would sign or approve now, as {@link ProjectRecord#phaseLock}, {@link ProjectRecord#approvePlan} and {@link ProjectRecord#stageAudit} read it: the SHA-256 of the
         * SPEC or PLAN document, and {@link ProjectRecord#checkpointVersion} of the stage that carries a checkpoint.
         */
        private String versionNow(AuditStep step, Stage carrier) {
            return switch (step.gate()) {
                case RAW_SPEC -> shaOfDocument(documentStep(DocumentStep.SPEC).document());
                case SPEC_PLAN -> shaOfDocument(planDocument(step));
                case CHECKPOINT -> checkpointVersion(carrier);
            };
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

        /** What of this sprint waits for his sign-off or his approval: the sentence of the first of {@link #waits}, or empty when nothing is his. */
        public Optional<String> waitsForHim() {
            synchronized (ProjectRecord.this) {
                return waits().stream().filter(wait -> wait.kind() != Wait.Kind.SHOWSTOPPER).findFirst().map(Wait::sentence);
            }
        }

        /**
         * What of this sprint is really his: the SPEC step when it is in progress, else the PLAN step when it is in progress, and only when the step's
         * audit lock is open ({@link ProjectRecord#documentStepLock} is empty), so a step that waits for an audit (none yet, a refusal, another version
         * of the document) is not his. A CLOSED sprint has none.
         *
         * @return one {@code SIGN_OFF} or {@code APPROVE_PLAN}, or an empty list
         */
        public List<Wait> waits() {
            synchronized (ProjectRecord.this) {
                List<Wait> held = new ArrayList<>();
                documentWait().ifPresent(held::add);
                openShowstoppers().forEach(open -> held.add(new Wait(Wait.Kind.SHOWSTOPPER, showstopperSentence(open))));
                findings.stream().filter(built -> built.state() == SprintFinding.State.BUILT && standing() != Standing.CLOSED).forEach(built -> held.add(new Wait(Wait.Kind.SEE_LIVE,
                    "finding " + built.id() + " is built and waits for you to see it live: " + built.text())));
                return List.copyOf(held);
            }
        }

        /** The sign-off of the spec or the approval of the plan that waits for him, when the step is in progress and its audit lock is open. */
        private Optional<Wait> documentWait() {
            Optional<DocumentStep> step = stepInProgress();
            if (step.isEmpty() || documentStepLock(name, step.get()).isPresent()) {
                return Optional.empty();
            }
            return Optional.of(step.get() == DocumentStep.SPEC ? new Wait(Wait.Kind.SIGN_OFF, "the spec of " + name + " waits for your sign-off")
                : new Wait(Wait.Kind.APPROVE_PLAN, "the plan of " + name + " waits for your approval"));
        }

        /**
         * The workflow sentence of the SPEC or PLAN step that is in progress and waits for its audit, such as "the spec of 28i is in its audit (round 2)",
         * the round being the one the next audit takes. That is not his: it is empty when the step's audit lock is open and for a CLOSED sprint.
         */
        public Optional<String> inAudit() {
            synchronized (ProjectRecord.this) {
                Optional<DocumentStep> step = stepInProgress();
                if (step.isEmpty() || documentStepLock(name, step.get()).isEmpty()) {
                    return Optional.empty();
                }
                boolean spec = step.get() == DocumentStep.SPEC;
                AuditStep audited = spec ? AuditStep.spec() : AuditStep.plan();
                return Optional.of("the " + (spec ? "spec" : "plan") + " of " + name + " is in its audit (round " + nextRound(audited.gate(), audited.checkpoint()) + ")");
            }
        }

        /**
         * The workflow sentence of what holds {@code stage} and waits for its audit: the sprint's own {@link #inAudit()} when it speaks; else, when
         * the stage is held by a phase's own plan that is not approved and whose audit lock is closed, "the plan of phase 2e of 28j is in its
         * audit (round 2)", the round being the one the next audit of that plan takes. Empty for a CLOSED sprint and when nothing waits for an audit.
         */
        public Optional<String> inAudit(Stage stage) {
            synchronized (ProjectRecord.this) {
                Optional<String> sprintOwn = inAudit();
                if (sprintOwn.isPresent() || standing == Standing.CLOSED) {
                    return sprintOwn;
                }
                return phasePlanInAudit(stage);
            }
        }

        /** The phase half of {@link #inAudit(Stage)}: the sentence of a phase's own plan that is not approved and whose audit lock is closed; empty otherwise and for a CLOSED sprint. */
        private Optional<String> phasePlanInAudit(Stage stage) {
            synchronized (ProjectRecord.this) {
                if (standing == Standing.CLOSED) {
                    return Optional.empty();
                }
                PlanOf plan = planOf(stage);
                if (plan.phase().isEmpty() || plan.approved()) {
                    return Optional.empty();
                }
                AuditStep audited = AuditStep.plan(plan.phase());
                if (lockOn(audited, shaOfDocument(plan.document())).isEmpty()) {
                    return Optional.empty();
                }
                return Optional.of("the plan of phase " + plan.phase() + " of " + name + " is in its audit (round "
                    + nextRound(Audit.Gate.SPEC_PLAN, audited.checkpoint()) + ")");
            }
        }

        /** The step he would be waited for: the SPEC step when it is in progress, else the PLAN step when it is; none when neither is. */
        private Optional<DocumentStep> stepInProgress() {
            if (documentStep(DocumentStep.SPEC).state() == DocumentStepState.IN_PROGRESS) {
                return Optional.of(DocumentStep.SPEC);
            }
            return documentStep(DocumentStep.PLAN).state() == DocumentStepState.IN_PROGRESS ? Optional.of(DocumentStep.PLAN) : Optional.empty();
        }

        /** The stages in their order. */
        public List<Stage> stages() {
            synchronized (ProjectRecord.this) {
                return List.copyOf(stages);
            }
        }

        /**
         * The sprint's progress counted from the record, in rows: one per deliverable (in {@link #deliverables()} order, also with no stage), then
         * {@code fixes}, {@code unplaced} and {@code release} each only when a stage needs it, and {@code whole}, the sum of the rows. A stage's steps
         * are counted in the row of what it serves; a stage that gets a release adds one step more to the release row, passed when its release order
         * is used.
         *
         * @param held the plans the ledger holds, by id
         */
        SprintProgress progress(Map<PlanId, PlanLedger.PlanView> held) {
            List<Stage> all = stages();
            List<SprintProgress.Row> rows = new java.util.ArrayList<>();
            for (String deliverable : deliverables()) {
                rows.add(servedRow(held, all, Serves.deliverable(deliverable).rowKey(), deliverable));
            }
            if (all.stream().anyMatch(stage -> stage.serves().rowKey().equals(Serves.fix().rowKey()))) {
                rows.add(servedRow(held, all, Serves.fix().rowKey(), "Fixes"));
            }
            if (all.stream().anyMatch(stage -> stage.serves().rowKey().equals(Serves.none().rowKey()))) {
                rows.add(servedRow(held, all, Serves.none().rowKey(), "Not placed"));
            }
            List<Stage> releasing = all.stream().filter(Stage::getsRelease).toList();
            if (!releasing.isEmpty()) {
                int used = (int) releasing.stream().filter(stage -> ProjectRecord.this.releaseOrders().stream()
                    .anyMatch(order -> order.sprint().equals(name) && order.stage().equals(stage.id()) && order.state() == ReleaseOrder.State.USED)).count();
                rows.add(new SprintProgress.Row("release", "Release", used, releasing.size(), releasing.stream().map(Stage::id).toList()));
            }
            int passed = rows.stream().mapToInt(SprintProgress.Row::passed).sum();
            int total = rows.stream().mapToInt(SprintProgress.Row::total).sum();
            java.time.ZoneId zone = clock.getZone();
            List<SprintProgress.Row> kept = rows.stream().map(row -> row.withKept(totals.get(row.key()), zone)).toList();
            return new SprintProgress(kept, new SprintProgress.Row("whole", "", passed, total, List.of()).withKept(totals.get("whole"), zone));
        }

        /** The progress with the plans the ledger holds now. */
        SprintProgress progress() {
            return progress(StageProgress.held(ProjectRecord.this));
        }

        /**
         * The total of steps of each row of {@link #progress}, in the order of the rows, then the whole under the key {@code whole}. A stage's total
         * is counted with no audit lock asked, so no checkpoint heads are read, whatever its plans have passed.
         */
        private Map<String, Integer> computedTotals(Map<PlanId, PlanLedger.PlanView> held) {
            List<Stage> all = stages();
            Map<String, Integer> computed = new LinkedHashMap<>();
            for (String deliverable : deliverables()) {
                String key = Serves.deliverable(deliverable).rowKey();
                computed.put(key, enteredServing(held, all, key));
            }
            for (String key : List.of(Serves.fix().rowKey(), Serves.none().rowKey())) {
                if (all.stream().anyMatch(stage -> stage.serves().rowKey().equals(key))) {
                    computed.put(key, enteredServing(held, all, key));
                }
            }
            long releasing = all.stream().filter(Stage::getsRelease).count();
            if (releasing > 0) {
                computed.put("release", (int) releasing);
            }
            computed.put("whole", computed.values().stream().mapToInt(Integer::intValue).sum());
            return computed;
        }

        /** How many steps the stages that serve what the key names enter, with no audit lock asked. */
        private int enteredServing(Map<PlanId, PlanLedger.PlanView> held, List<Stage> all, String key) {
            int entered = 0;
            for (Stage stage : all) {
                if (stage.serves().rowKey().equals(key)) {
                    entered += StageProgress.enteredOf(ProjectRecord.this, held, this, stage);
                }
            }
            return entered;
        }

        /**
         * Notes the totals of this sprint's rows against the ones it kept: a row whose total differs gets a new kept total with {@code now} and the
         * difference, and one {@code steps_changed} entry is handed to {@code history}, the rows in the order of the progress and the whole last. A
         * row first seen is noted as added by its total, a row seen no longer counts as total 0, and a row first seen with no steps is not kept.
         * The entry's arguments are written with their keys in sorted order, as the file writes them, so a record restored from its file says the same.
         */
        void noteTotals(Instant now, Consumer<CommandEntry> history) {
            synchronized (ProjectRecord.this) {
                Map<String, Integer> computed = computedTotals(StageProgress.held(ProjectRecord.this));
                Integer whole = computed.remove("whole");
                for (String key : totals.keySet()) {
                    if (!key.equals("whole")) {
                        computed.putIfAbsent(key, 0);
                    }
                }
                computed.put("whole", whole);
                for (Map.Entry<String, Integer> row : computed.entrySet()) {
                    SprintProgress.Kept old = totals.get(row.getKey());
                    int from = old == null ? 0 : old.total();
                    int to = row.getValue();
                    if (to == from) {
                        continue;
                    }
                    totals.put(row.getKey(), new SprintProgress.Kept(to, now, to - from));
                    ObjectNode arguments = PlanLedger.JSON.createObjectNode().put("from", from).put("row", row.getKey()).put("sprint", name).put("to", to);
                    history.accept(new CommandEntry("steps_changed", arguments, "engine", now, ""));
                }
            }
        }

        /** Replaces the kept totals with what the file held; it saves nothing. The file's reader is the only production caller. */
        void restoreTotals(Map<String, SprintProgress.Kept> held) {
            synchronized (ProjectRecord.this) {
                totals.clear();
                totals.putAll(held);
            }
        }

        /** The row of the stages that serve what the key names, their steps summed. */
        private SprintProgress.Row servedRow(Map<PlanId, PlanLedger.PlanView> held, List<Stage> all, String key, String rowName) {
            List<Stage> serving = all.stream().filter(stage -> stage.serves().rowKey().equals(key)).toList();
            int passed = 0;
            int total = 0;
            for (Stage stage : serving) {
                StageProgress counted = StageProgress.ofStage(ProjectRecord.this, held, this, stage);
                passed += counted.passed();
                total += counted.entered();
            }
            return new SprintProgress.Row(key, rowName, passed, total, serving.stream().map(Stage::id).toList());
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
        public Answer holdDeliverables(List<String> held) {
            synchronized (ProjectRecord.this) {
                List<String> kept = held == null ? List.of() : held;
                for (Stage stage : stages) {
                    String served = stage.serves.deliverable();
                    if (!served.isEmpty() && !kept.contains(served)) {
                        return new Answer(false, "stage " + stage.id + " serves deliverable " + served + "; place stage " + stage.id + " first");
                    }
                }
                restoreDeliverables(held);
                changed();
                return new Answer(true, "");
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

        /**
         * Places the stage: sets its phase, the deliverable it serves and whether it is a fix. A null argument means "not given": that fact stays as it is;
         * the empty string for {@code phase} or {@code deliverable} takes the stage out; {@code fix} TRUE or FALSE sets or clears the fix.
         *
         * @return not applied, with nothing changed and nothing saved, and the reason, when the sprint holds no such stage, no such phase or no such
         *         deliverable, or when the stage would serve a deliverable and be a fix
         */
        public Answer placeStage(String stageId, String phase, String deliverable, Boolean fix) {
            synchronized (ProjectRecord.this) {
                Optional<Stage> held = stage(stageId);
                if (held.isEmpty()) {
                    return new Answer(false, "sprint " + name + " holds no stage " + stageId);
                }
                if (phase != null && !phase.isEmpty() && phaseNamed(phase).isEmpty()) {
                    return new Answer(false, "sprint " + name + " has no phase " + phase);
                }
                String newDeliverable = deliverable == null ? held.get().serves.deliverable() : deliverable.strip();
                if (!newDeliverable.isEmpty() && !deliverables.contains(newDeliverable)) {
                    return new Answer(false, "sprint " + name + " has no deliverable " + newDeliverable);
                }
                boolean newFixed = fix == null ? held.get().serves.fixed() : fix;
                if (!newDeliverable.isEmpty() && newFixed) {
                    return new Answer(false, "stage " + stageId + " cannot serve a deliverable and be a fix; give one");
                }
                if (phase != null) {
                    held.get().phase = phase;
                }
                held.get().serves = new Serves(newDeliverable, newFixed);
                changed();
                return new Answer(true, "");
            }
        }

        /**
         * Why the plan of a phase waits for his approval: the phase has a plan document of its own and that plan is not approved. This is the one
         * sentence for it; the page's list of what waits for him reads it here. A phase without a plan of its own is held by the sprint's plan, and
         * the sprint's own plan row speaks for it. A phase plan waits for his approval only after its plan audit passed.
         *
         * @param phase one of this sprint's phases
         * @return the sentence; empty when the phase has no plan document of its own, its plan is approved, or its plan audit has not passed
         */
        public Optional<String> whyPhasePlanWaits(Phase phase) {
            synchronized (ProjectRecord.this) {
                if (phase.planDocument().isEmpty() || phase.approved() != null) {
                    return Optional.empty();
                }
                if (lockOn(AuditStep.plan(phase.name()), shaOfDocument(phase.planDocument())).isPresent()) {
                    return Optional.empty();
                }
                return Optional.of("the plan of phase " + phase.name() + " waits for his approval");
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
         * the one sentence for it: the run's stop reads it here, and so does the page's row. For a phase plan that waits for its audit the sentence
         * is the one of {@link #inAudit(Stage)}.
         *
         * @return the sentence, which begins with the sprint's name and the stage's id; empty when an approved plan with a text of its own holds the stage
         */
        public Optional<String> whyNoPlan(Stage stage) {
            synchronized (ProjectRecord.this) {
                PlanOf plan = planOf(stage);
                String noPlan = name + " " + stage.id() + " has no plan";
                if (!plan.approved()) {
                    if (!plan.phase().isEmpty() && phasePlanInAudit(stage).isPresent()) {
                        return phasePlanInAudit(stage);
                    }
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
            return addStage(id, after, title, origin, checkpoint, releaseAdvice, releaseReason, repositories, phase, Serves.none());
        }

        /**
         * As the nine-argument form, and the stage serves what {@code serves} says. A serves that names a deliverable the sprint does not hold is
         * refused: false, and nothing changes.
         */
        public boolean addStage(String id, String after, String title, String origin, String checkpoint, boolean releaseAdvice, String releaseReason,
                List<String> repositories, String phase, Serves serves) {
            synchronized (ProjectRecord.this) {
                String in = phase == null ? "" : phase;
                if (stage(id).isPresent() || (!in.isEmpty() && phaseNamed(in).isEmpty())
                    || (!serves.deliverable().isEmpty() && !deliverables.contains(serves.deliverable()))) {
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
                added.serves = serves;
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

        /**
         * The headings of the sprint's old plan that fit nowhere, listed by name for him to settle, in the order held; a container heading carries
         * its note. Held beside {@link #unread()}.
         */
        /** The count of the headings of the imported plan that fit no stage, phase or deliverable; 0 for a sprint that holds none. */
        public int otherHeadings() {
            return otherHeadings;
        }

        void holdOtherHeadings(int count) {
            otherHeadings = count;
        }

        /** The calendar day the sprint's spec was signed, as the status line of the spec named it when the sprint was found; empty until one was entered. */
        public Optional<java.time.LocalDate> specSignedOn() {
            return Optional.ofNullable(specSignedOn);
        }

        /** Holds the day the spec was signed; null holds none. */
        void holdSpecSignedOn(java.time.LocalDate day) {
            specSignedOn = day;
        }

        /** The count of the raw document's additions after the spec's sign-off, as the record last counted them; 0 until one was written. */
        public int additions() {
            return additions;
        }

        /** Holds the count of the raw document's additions after the spec's sign-off. */
        void holdAdditions(int count) {
            additions = count;
        }

        /**
         * The headings of the sprint's old plan that fit no phase, deliverable or stage, as the importer held them for him to settle.
         *
         * @return a copy of the headings, empty when the sprint had none
         */
        public List<String> unplaced() {
            synchronized (ProjectRecord.this) {
                return List.copyOf(unplaced);
            }
        }

        /** Replaces the held not-placed headings; it saves nothing. */
        void holdUnplaced(List<String> held) {
            synchronized (ProjectRecord.this) {
                unplaced.clear();
                unplaced.addAll(held);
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

        /** The showstoppers raised on this sprint, in the order raised. */
        public List<Showstopper> showstoppers() {
            synchronized (ProjectRecord.this) {
                return List.copyOf(showstoppers);
            }
        }

        /**
         * The showstoppers that wait for him now, in the order held: not decided, and the step's lock still closed on the version the step is read
         * against now ({@link #versionNow}). A showstopper whose step is gone (no stage carries its checkpoint) or whose lock opened since (it
         * lapsed) is not open; a CLOSED sprint has none. Open, decided and lapsed are derived at every read and never stored.
         */
        public List<Showstopper> openShowstoppers() {
            synchronized (ProjectRecord.this) {
                List<Showstopper> open = new ArrayList<>();
                if (standing == Standing.CLOSED) {
                    return open;
                }
                for (Showstopper held : showstoppers) {
                    if (held.decided() == null && stillStopsItsStep(held.step())) {
                        open.add(held);
                    }
                }
                return open;
            }
        }

        /** Whether the step exists and its audit lock is closed now. */
        private boolean stillStopsItsStep(AuditStep step) {
            Stage carrier = step.gate() == Audit.Gate.CHECKPOINT ? checkpointStage(step.checkpoint()) : null;
            if (step.gate() == Audit.Gate.CHECKPOINT && carrier == null) {
                return false;
            }
            return lockOn(step, versionNow(step, carrier)).isPresent();
        }

        /** The sentence he reads of an open showstopper: "&lt;sprint&gt; &lt;what&gt; waits for your decision: &lt;requirement&gt;". */
        private String showstopperSentence(Showstopper open) {
            AuditStep step = open.step();
            String what = switch (step.gate()) {
                case CHECKPOINT -> checkpointStage(step.checkpoint()).id();
                case RAW_SPEC -> "spec";
                case SPEC_PLAN -> step.phase().map(phase -> "plan of phase " + phase).orElse("plan");
            };
            return name + " " + what + " waits for your decision: " + open.requirement();
        }

        /**
         * The subject of the order that choosing {@code choice} of the showstopper gives: "&lt;sprint&gt; &lt;what&gt;: &lt;label&gt;: &lt;means&gt;". The
         * "&lt;sprint&gt; &lt;what&gt;" is the front of the showstopper's wait sentence ({@link #showstopperSentence}), so there is one place that says what it is about.
         */
        String orderSubjectOf(Showstopper held, int choice) {
            String sentence = showstopperSentence(held);
            String about = sentence.substring(0, sentence.length() - (" waits for your decision: " + held.requirement()).length());
            Choice chosen = held.choices().get(choice);
            return about + ": " + chosen.label() + ": " + chosen.means();
        }

        /**
         * Records that he decided the showstopper {@code id} with the choice, at {@code at}, and the id of the order the choice gave (the empty text
         * for an override). The only writer of {@code decided} but the file's reader ({@link #restoreShowstoppers}); it saves nothing, the caller saves.
         */
        void decide(String id, int choice, Instant at, String orderId) {
            synchronized (ProjectRecord.this) {
                showstoppers.replaceAll(held -> held.id().equals(id) ? held.decidedBy(new Decided(choice, at, orderId)) : held);
            }
        }

        /**
         * The sentence of the first open showstopper that stops this stage: one on the stage's own checkpoint, or on the spec or a plan of the sprint;
         * empty when none does.
         */
        Optional<String> showstopperAt(Stage stage) {
            synchronized (ProjectRecord.this) {
                return openShowstoppers().stream()
                    .filter(open -> open.step().gate() != Audit.Gate.CHECKPOINT || open.step().checkpoint().equals(stage.checkpoint()))
                    .findFirst().map(this::showstopperSentence);
            }
        }

        /** Holds a showstopper raised now; the only writer of the list but the file's reader. It saves nothing, the caller saves. */
        void raise(Showstopper raised) {
            synchronized (ProjectRecord.this) {
                showstoppers.add(raised);
            }
        }

        /** Replaces the showstoppers with what the file held; it saves nothing. The file's reader is the only production caller. */
        void restoreShowstoppers(List<Showstopper> held) {
            synchronized (ProjectRecord.this) {
                showstoppers.clear();
                showstoppers.addAll(held);
            }
        }

        /** The findings entered into this sprint, in the order entered. */
        public List<SprintFinding> findings() {
            synchronized (ProjectRecord.this) {
                return List.copyOf(findings);
            }
        }

        /** Replaces the findings with what the file held; it saves nothing. The file's reader is the only production caller. */
        void restoreFindings(List<SprintFinding> held) {
            synchronized (ProjectRecord.this) {
                findings.clear();
                findings.addAll(held);
            }
        }

        /** The audits the showstopper's step has had, counted now: the round the step's next audit takes, less one. */
        public int roundsOf(Showstopper asked) {
            return nextRound(asked.step().gate(), asked.step().checkpoint()) - 1;
        }

        /** What the sprint keeps of its rows' totals of steps, by row key ({@code whole} for the whole). */
        Map<String, SprintProgress.Kept> totals() {
            synchronized (ProjectRecord.this) {
                return new LinkedHashMap<>(totals);
            }
        }

        /** Replaces the overrides with what the file held; it saves nothing. The file's reader is the only production caller. */
        void restoreOverrides(List<Override> held) {
            synchronized (ProjectRecord.this) {
                overrides.clear();
                overrides.addAll(held);
            }
        }

        /** A sign-off of the phase by his click in the dashboard with no commit read; the entry is the one {@link #signOff(DocumentStep, String, String, String)} appends. */
        void signOff(DocumentStep phase, String document, String sha256) {
            signOff(phase, document, sha256, "");
        }

        /**
         * Marks the phase DONE and appends the entry of this sign-off to the phase's entries (his click in the dashboard: the way VIEW, no words);
         * earlier entries stay as they are, and the latest governs the signed version.
         *
         * @param phase    the document step signed
         * @param document the path of the document signed
         * @param sha256   the SHA-256 (hex) of the document's bytes at the moment of signing
         * @param commit   the commit of the plans repository that holds the document at signing, or the empty string when none could be read
         */
        void signOff(DocumentStep phase, String document, String sha256, String commit) {
            signOff(phase, document, sha256, commit, "", ProjectRecord.SignOffEntry.Way.VIEW);
        }

        /**
         * Marks the phase DONE and appends the entry of this sign-off with his words and the way it came in (28i R1.3 S4 group B: his typed
         * sign-off in the chat is the way CHAT with his words verbatim); earlier entries stay as they are, and the latest governs the signed version.
         *
         * @param phase    the document step signed
         * @param document the path of the document signed
         * @param sha256   the SHA-256 (hex) of the document's bytes at the moment of signing
         * @param commit   the commit of the plans repository that holds the document at signing, or the empty string when none could be read
         * @param words    his words verbatim; the empty string for his click
         * @param way      the way the sign-off came in
         */
        void signOff(DocumentStep phase, String document, String sha256, String commit, String words, ProjectRecord.SignOffEntry.Way way) {
            signOff(phase, document, sha256, commit, words, way, clock.instant());
        }

        /** The same sign-off with the moment it is entered under, which the Import by order takes from the date of the sign-off line. */
        void signOff(DocumentStep phase, String document, String sha256, String commit, String words, ProjectRecord.SignOffEntry.Way way, Instant at) {
            ProjectRecord.DocumentStepEntry stored = documentSteps.get(phase);
            List<ProjectRecord.SignOffEntry> entries = new ArrayList<>(stored == null ? List.<ProjectRecord.SignOffEntry>of() : stored.entries());
            entries.add(new ProjectRecord.SignOffEntry(at, words, way, document, commit, sha256));
            documentSteps.put(phase, new ProjectRecord.DocumentStepEntry(document, DocumentStepState.DONE, entries));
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

        /**
         * Puts the entries the file held on the stored entry of the phase, leaving its document and state as they are; it saves nothing. The file's
         * reader is the only production caller.
         */
        void restoreEntries(DocumentStep phase, List<ProjectRecord.SignOffEntry> entries) {
            synchronized (ProjectRecord.this) {
                ProjectRecord.DocumentStepEntry stored = documentSteps.get(phase);
                if (stored != null) {
                    documentSteps.put(phase, new ProjectRecord.DocumentStepEntry(stored.document(), stored.state(), entries));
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
         * otherwise the refusal in his words, with the state of that audit and the typed override that lets the step through.
         *
         * @param step    the step that waits for an audit
         * @param version the SHA-256 of the document the step would sign or approve now, or the empty string when it has none
         * @return empty when the step may go on, else the refusal sentence
         */
        public Optional<Lock> lockOf(AuditStep step, String version) {
            synchronized (ProjectRecord.this) {
                String stageOfIt = step.gate() != Audit.Gate.CHECKPOINT ? "" : stages.stream().filter(stage -> step.checkpoint().equals(stage.checkpoint()))
                    .findFirst().map(stage -> stage.id).orElse("");
                return auditState(step, version).map(state -> new Lock(name, step, state, stageOfIt));
            }
        }

        /**
         * The sentence of {@link #lockOf}: what the person is shown when the step is locked.
         *
         * @param step    the step that waits for an audit
         * @param version the SHA-256 of the document the step would sign or approve now, or the empty string when it has none
         * @return empty when the step may go on, else the refusal sentence
         */
        public Optional<String> lockOn(AuditStep step, String version) {
            return lockOf(step, version).map(Lock::sentence);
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
            if (audit.awaitsSignature()) {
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

        /**
         * His override of the step on {@code version}, which the page draws as the audit skipped; empty when the step is not overridden on it.
         *
         * @param step    the step
         * @param version the SHA-256 of the document the step would sign or approve now, or the empty string when it has none
         * @return the override read by {@link #read}
         */
        public Optional<Override> skippedOn(AuditStep step, String version) {
            synchronized (ProjectRecord.this) {
                return read(step, version).override();
            }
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
        String unreadable = file.compareWithFile(this);
        return unreadable != null ? unreadable : fileState;
    }

    /**
     * The one word the report adds to {@link #fileState()}: {@code unreadable} when the record's file cannot be read now or could not be read at
     * the engine's start and was kept aside, or was written by a newer jawata, otherwise {@code none}. It is always one of these two words.
     */
    public String fileNote() {
        return file.compareWithFile(this) != null || file.keptAside() || file.refusal() != null ? "unreadable" : "none";
    }

    /** Puts into the history that the record's file was changed by something else than this engine and taken up; the file is the only caller. */
    synchronized void tookUpAnOutsideChange() {
        newlyClosed();
        recorded("changed outside the engine", PlanLedger.JSON.createObjectNode(), Channel.HOST);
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
        arguments.put("contentSha256", version);
        recorded("approve_plan", arguments, from);
        publish("plan of " + (ofThePhase ? whose : "sprint " + sprint) + " approved");
        return new Answer(true, "");
    }

    /**
     * The commit of the plans repository that holds the document now: the head the engine reads for a stage's repositories ({@link StageHeads}),
     * read for the folder the document lies in.
     *
     * @param document the path of the document
     * @return the commit, or the empty string when the document lies in no repository or git cannot answer
     */
    private String commitHolding(String document) {
        Path folder = Path.of(document).getParent();
        return folder == null ? "" : heads.apply(List.of(folder.toString()));
    }

    /**
     * The one lifecycle of a sign-off of a document step, for every way it comes in (his click VIEW, his typed words CHAT, the line of the Import
     * order FILE): the document is read, the audit of a SPEC or PLAN step is looked at by the rule of the way, and the entry is appended. The ways
     * differ only in what they pass: the words, the way, the moment and what happens at the audit lock. The caller holds the record's lock and
     * does what follows the sign-off (save, history, the page).
     *
     * <p>The entry's hash belongs to the entry's commit: for the typed way and the Import way the commit is the first one that holds the sign-off line,
     * and the hash is the SHA-256 of the document's blob at that commit with the lines that carry the words taken out, so a change made to the document
     * after the commit never moves it. Only where there is no such blob (his click, which takes the head; a line not committed yet; git cannot
     * answer) is the hash that of the document as it is now, with the same lines taken out.</p>
     *
     * @param held              the sprint the document belongs to
     * @param phase             the document step signed off
     * @param document          the path of the document signed
     * @param way               the way the sign-off comes in
     * @param words             his words verbatim; the empty string for his click
     * @param at                the moment the entry is made under
     * @param shaIfUnreadable   the SHA-256 the entry takes when the document cannot be read, or null when an unreadable document refuses the sign-off
     * @param atTheAuditLock    what the way decides for the audit of a SPEC or PLAN step, given the audit step and the SHA-256 of the document: an
     *                          answer that is not applied refuses the sign-off, and nothing is entered
     * @return applied, or the sentence that tells why it was refused; nothing changes when it is refused
     */
    private Answer signedOff(Sprint held, DocumentStep phase, String document, SignOffEntry.Way way, String words, Instant at, String shaIfUnreadable,
        java.util.function.BiFunction<AuditStep, String, Answer> atTheAuditLock) {
        if (document.isEmpty()) {
            return new Answer(false, "documentStep " + phase + " of sprint " + held.name() + " has no document to sign off");
        }
        byte[] content = bytesOf(document);
        if (content == null && shaIfUnreadable == null) {
            return new Answer(false, "the document " + document + " of documentStep " + phase + " of sprint " + held.name() + " does not exist or cannot be read");
        }
        String wholeSha = content == null ? shaIfUnreadable : PlanRecordFile.sha256Hex(content);
        if (phase == DocumentStep.SPEC || phase == DocumentStep.PLAN) {
            Answer atTheLock = atTheAuditLock.apply(phase == DocumentStep.SPEC ? AuditStep.spec() : AuditStep.plan(), wholeSha);
            if (!atTheLock.applied()) {
                return atTheLock;
            }
        }
        String commit = way == SignOffEntry.Way.VIEW ? commitHolding(document) : StageHeads.firstCommitHolding(document, words);
        byte[] atTheCommit = way == SignOffEntry.Way.VIEW || commit.isEmpty() ? null : StageHeads.contentAt(document, commit);
        String entrySha = atTheCommit != null ? PlanRecordFile.sha256Hex(withoutLinesOf(words, atTheCommit))
            : content == null || words.isBlank() ? wholeSha : PlanRecordFile.sha256Hex(withoutLinesOf(words, content));
        held.signOff(phase, document, entrySha, commit, words, way, at);
        return new Answer(true, "");
    }

    /** The entry the latest sign-off of the step appended; the caller has just signed the step off, so there is one. */
    private static SignOffEntry latestEntry(Sprint held, DocumentStep phase) {
        List<SignOffEntry> entries = held.documentStep(phase).entries();
        return entries.get(entries.size() - 1);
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
        Answer signed = signedOff(held, phase, document, SignOffEntry.Way.VIEW, "", clock.instant(), null,
            (audit, sha256) -> held.lockOn(audit, sha256).map(locked -> new Answer(false, locked)).orElse(new Answer(true, "")));
        if (!signed.applied()) {
            return signed;
        }
        ObjectNode arguments = PlanLedger.JSON.createObjectNode().put("sprint", sprint).put("documentStep", phase.name())
            .put("document", document).put("contentSha256", latestEntry(held, phase).sha256());
        save();
        recorded("sign_off", arguments, from);
        publish("documentStep " + phase + " of sprint " + sprint + " signed off");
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
        String baselineSha = order.composed() ? order.baselineSha() : held.baselineShaOf(gate);
        String auditedSha = order.composed() ? order.auditedSha() : held.auditedShaOf(new AuditStep(gate, checkpoint));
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
            held.baselineShaOf(gate), held.importedAuditedShaOf(gate, named), clock.instant(), new Audit.Imported(file, PlanRecordFile.sha256Hex(content), null));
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
     * sign-off file does not make a phase done here: the sprint is entered FOUND, and the sign-off files become entries only when the sprint is
     * imported ({@link #importedByOrder} for the Import order). The sprint also holds the phases of its plan (each with the plan document it lives in), what it delivers, and
     * the headings of its old plan that fit nowhere ({@code unplaced}, held beside {@code unread}). A stage that names a phase is entered into it. A
     * phase name that is blank or given twice, a stage that names a phase not in {@code phases}, or an audit of a phase's own plan (gate SPEC_PLAN, checkpoint {@code phase:<name>}) whose phase is not in {@code phases}, is refused with nothing entered. A null list
     * reads as empty. Once the checks pass, the call reads the sign-off day from the status line of the spec document once and holds it in the sprint
     * ({@code specSignedOn}), and counts the additions of the sprint's raw document after that day ({@link #refreshRawAdditions()}), which opens the raw
     * document for reading; a snapshot reads that count and opens no file.
     *
     * <p>Further refusals, each with nothing entered: a blank name, a name the record already holds (a second import), a CHECKPOINT audit with
     * no checkpoint, an audit file or a sign-off file that cannot be read, and a sign-off file of the AUDIT step (that step is worked out from
     * the audits). An audit of one phase's own plan is carried as gate SPEC_PLAN with the checkpoint text {@code phase:<name>}
     * ({@link AuditStep#plan(String)}); where the sprint has no phase of that name the refusal is {@code the audit file <file> names the phase
     * <name>, which sprint <sprint> does not have}.
     *
     * @param name        the sprint's name
     * @param documents   the sprint's documents; null reads as none
     * @param stages      the stages found, in order; null reads as empty
     * @param audits      the audit files found; null reads as empty
     * @param signOffs    the sign-off files found, each with the date and words of its line; null reads as empty
     * @param unread      the names of the files that could not be read; null reads as empty
     * @param phases      the phases of the plan; null reads as empty
     * @param deliverables what the sprint delivers; null reads as empty
     * @param unplaced    the headings of the old plan that fit nowhere; null reads as empty
     * @return applied, or the reason the sprint was refused
     */
    public synchronized Answer found(String name, Documents documents, List<FoundStage> stages, List<FoundAudit> audits,
        List<FoundSignOff> signOffs, List<String> unread, List<FoundPhase> phases, List<String> deliverables, List<String> unplaced) {
        if (name == null || name.isBlank()) {
            return new Answer(false, "a sprint needs a name");
        }
        if (sprints.containsKey(name)) {
            return new Answer(false, "a second import of a sprint is refused: the record already holds sprint " + name);
        }
        List<FoundAudit> foundAudits = audits == null ? List.of() : audits;
        List<FoundSignOff> foundSignOffs = signOffs == null ? List.of() : signOffs;
        List<FoundPhase> foundPhases = phases == null ? List.of() : phases;
        java.util.Set<String> phaseNames = new java.util.HashSet<>();
        for (FoundPhase phase : foundPhases) {
            if (phase.name() == null || phase.name().isBlank() || !phaseNames.add(phase.name())) {
                return new Answer(false, "a phase has a name, used once in its sprint: " + phase.name());
            }
        }
        for (FoundStage stage : stages == null ? List.<FoundStage>of() : stages) {
            if (stage.phase() != null && !stage.phase().isEmpty() && !phaseNames.contains(stage.phase())) {
                return new Answer(false, "stage " + stage.id() + " names the phase " + stage.phase() + ", which the sprint does not have");
            }
        }
        for (FoundAudit audit : foundAudits) {
            if (audit.gate() == Audit.Gate.CHECKPOINT && (audit.checkpoint() == null || audit.checkpoint().isBlank())) {
                return new Answer(false, "a checkpoint audit names its checkpoint");
            }
            Optional<String> auditPhase = new AuditStep(audit.gate(), audit.checkpoint()).phase();
            if (auditPhase.isPresent() && !phaseNames.contains(auditPhase.get())) {
                return new Answer(false, "the audit file " + audit.file() + " names the phase " + auditPhase.get() + ", which sprint " + name + " does not have");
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
                return new Answer(false, "the AUDIT document step is worked out from the audits and has no sign-off file");
            }
        }
        List<ImportedSignOff> held = new ArrayList<>();
        for (FoundSignOff signOff : foundSignOffs) {
            byte[] content = bytesOf(signOff.file());
            if (content == null) {
                return new Answer(false, "the sign-off file " + signOff.file() + " does not exist or cannot be read");
            }
            held.add(new ImportedSignOff(signOff.step(), signOff.file(), PlanRecordFile.sha256Hex(content),
                signOff.date() == null ? "" : signOff.date(), signOff.words() == null ? "" : signOff.words()));
        }
        Sprint sprint = enter(name, documents == null ? Documents.none() : documents, Sprint.Standing.FOUND, "");
        List<Phase> cuts = new ArrayList<>();
        for (FoundPhase phase : foundPhases) {
            cuts.add(new Phase(phase.name(), phase.plan() == null ? "" : phase.plan(), null));
        }
        sprint.restorePhases(cuts);
        for (FoundStage stage : stages == null ? List.<FoundStage>of() : stages) {
            sprint.addStage(stage.id(), stage.after(), stage.title(), stage.origin(), stage.checkpoint(), stage.releaseAdvice(), stage.releaseReason(),
                stage.repositories(), stage.phase());
        }
        sprint.restoreDeliverables(deliverables);
        for (int i = 0; i < foundAudits.size(); i++) {
            FoundAudit audit = foundAudits.get(i);
            sprint.recordAudit(importedAudit(sprint, audit.gate(), audit.checkpoint(), audit.file(), auditContents.get(i), audit.round()));
        }
        sprint.holdImportedSignOffs(held);
        sprint.holdUnread(unread == null ? List.of() : unread);
        sprint.holdUnplaced(unplaced == null ? List.of() : unplaced);
        sprint.holdSpecSignedOn(specStatusSignOffDay(sprint.documents().spec()).orElse(null));
        refreshRawAdditions();
        changed();
        return new Answer(true, "");
    }

    /**
     * Enters a sprint found as {@link #found(String, Documents, List, List, List, List, List, List, List)} does, and holds the count of the headings
     * of the plan that fit nowhere ({@code otherHeadings}) and places each stage of {@code stageDeliverables} into its deliverable. A map that names
     * a stage the sprint would not hold, or a deliverable it would not hold, is refused with nothing entered. A null map reads as empty.
     */
    public synchronized Answer found(String name, Documents documents, List<FoundStage> stages, List<FoundAudit> audits,
        List<FoundSignOff> signOffs, List<String> unread, List<FoundPhase> phases, List<String> deliverables, List<String> unplaced,
        int otherHeadings, java.util.Map<String, String> stageDeliverables) {
        java.util.Map<String, String> placements = stageDeliverables == null ? java.util.Map.of() : stageDeliverables;
        List<String> heldDeliverables = deliverables == null ? List.of() : deliverables;
        List<FoundStage> foundStages = stages == null ? List.of() : stages;
        for (java.util.Map.Entry<String, String> place : placements.entrySet()) {
            if (foundStages.stream().noneMatch(stage -> stage.id().equals(place.getKey()))) {
                return new Answer(false, "stage " + place.getKey() + " is not among the stages of the sprint");
            }
            if (!place.getValue().isEmpty() && !heldDeliverables.contains(place.getValue())) {
                return new Answer(false, "sprint " + name + " has no deliverable " + place.getValue());
            }
        }
        Answer entered = found(name, documents, stages, audits, signOffs, unread, phases, deliverables, unplaced);
        if (!entered.applied()) {
            return entered;
        }
        Sprint sprint = sprints.get(name);
        sprint.holdOtherHeadings(otherHeadings);
        for (java.util.Map.Entry<String, String> place : placements.entrySet()) {
            Answer placed = sprint.placeStage(place.getKey(), null, place.getValue(), null);
            if (!placed.applied()) {
                return placed;
            }
        }
        return entered;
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
        Answer moved = held.imported();
        if (!moved.applied()) {
            return moved;
        }
        save();
        recorded("import_sprint", PlanLedger.JSON.createObjectNode().put("sprint", sprint), from);
        publish("sprint " + sprint + " imported");
        return new Answer(true, "");
    }

    /**
     * His command: a brainstorm document, or a folder, inside the plans folder becomes a sprint, entered OPEN through {@link #enter}, the one place a
     * sprint is made. A file {@code X.md} names the sprint {@code X} (its ending {@code .md} and then a closing {@code -brainstorm} are left off); it is
     * the sprint's brainstorm, and {@code X-spec.md}, {@code X-plan.md} and {@code X-design.md} beside it are its spec, plan and design when they exist. A
     * folder names the sprint after itself: with a {@code brainstorm.md} in it (clicking that file is the same) its {@code brainstorm.md},
     * {@code spec.md}, {@code plan.md} and {@code design.md} are the documents; an empty folder gets its documents from the template
     * ({@link SprintFolders#create}). Refused, with the reason and nothing changed (no sprint, no file, no history entry): when no plans folder is
     * named, when the path is not there, when it does not lie inside the plans folder (the plans folder itself too), when the record already holds a
     * sprint of that name (asked before any file is made), and for a folder that holds other files and no {@code brainstorm.md}. Only HOST.
     */
    public synchronized Answer startSprint(Channel from, String document) {
        String refusal = hisCommandOnly("start_sprint", from);
        if (refusal != null) {
            return new Answer(false, refusal);
        }
        Optional<Path> plans = plansFolder();
        if (plans.isEmpty()) {
            return new Answer(false, "start_sprint: no plans folder is named, so a sprint cannot be started from " + document + "; use a plans folder first");
        }
        Path place;
        Path inPlans;
        try {
            if (document.isBlank() || !Files.exists(Path.of(document))) {
                return new Answer(false, "start_sprint: " + document + " does not exist");
            }
            place = Path.of(document).toRealPath();
            inPlans = plans.get().toRealPath();
        } catch (java.io.IOException | java.nio.file.InvalidPathException unreadable) {
            return new Answer(false, "start_sprint: " + document + " cannot be read: " + unreadable.getMessage());
        }
        boolean folder = Files.isDirectory(place);
        Path target = place;
        if (!folder && place.getFileName().toString().equals("brainstorm.md")) {
            target = place.getParent();
            folder = true;
        }
        if (!target.startsWith(inPlans) || target.equals(inPlans)) {
            return new Answer(false, "start_sprint: " + document + " is not inside the plans folder " + inPlans + "; to start a sprint from it, name its folder with Use as plans folder");
        }
        String name = target.getFileName().toString();
        if (!folder) {
            name = name.endsWith(".md") ? name.substring(0, name.length() - ".md".length()) : name;
            name = name.endsWith("-brainstorm") ? name.substring(0, name.length() - "-brainstorm".length()) : name;
        }
        if (name.isBlank()) {
            return new Answer(false, "start_sprint: no sprint name can be made from " + document);
        }
        if (sprints.containsKey(name)) {
            return new Answer(false, "start_sprint: the record already holds a sprint named " + name);
        }
        Documents documents;
        if (folder && !Files.exists(target.resolve("brainstorm.md"))) {
            SprintFolders.Made made;
            try {
                made = SprintFolders.create(target.getParent(), name, null);
            } catch (java.io.IOException failure) {
                return new Answer(false, "start_sprint: " + target + " cannot be made into a sprint folder: " + failure.getClass().getSimpleName() + " " + failure.getMessage());
            }
            documents = new Documents("", made.brainstorm().toString(), made.spec().toString(), made.plan().toString(), "");
        } else {
            Path beside = folder ? target : target.getParent();
            String stem = folder ? "" : name + "-";
            documents = new Documents("", folder ? target.resolve("brainstorm.md").toString() : target.toString(), documentThere(beside.resolve(stem + "spec.md")),
                documentThere(beside.resolve(stem + "plan.md")), documentThere(beside.resolve(stem + "design.md")));
        }
        enter(name, documents, Sprint.Standing.OPEN, "");
        recorded("start_sprint", PlanLedger.JSON.createObjectNode().put("document", document), from);
        return new Answer(true, "");
    }

    /** The path of a document that is there, or the empty string. */
    private static String documentThere(Path document) {
        return Files.isRegularFile(document) ? document.toString() : "";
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
        Answer moved = held.closed();
        if (!moved.applied()) {
            return moved;
        }
        save();
        recorded("close_sprint", PlanLedger.JSON.createObjectNode().put("sprint", sprint), from);
        publish("sprint " + sprint + " closed");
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
        "close_plan", "remove_stage", "run", "import_sprint", "close_sprint", "add_audit_from_file", "override", "give_order",
        "withdraw_order", "use_plans_folder", "start_sprint", "retry_push", "decide", "finding_seen_live", "finding_close", "finding_read_in");

    /**
     * Routes a command of the person by its name to its method, the twenty-two of {@link #HIS_COMMANDS}: mark, unmark, release_yes, release_no,
     * approve_plan, sign_off, close_plan, remove_stage, run, import_sprint, close_sprint, add_audit_from_file, override,
     * give_order, withdraw_order, use_plans_folder, start_sprint, retry_push, decide, finding_seen_live, finding_close, finding_read_in. Answers {@code {"ok":true}} or {@code {"ok":false,"refused":<reason>}}; a command that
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
            case "add_audit_from_file" -> {
                String gateName = arguments.path("gate").asText();
                Audit.Gate gate = gateNamed(gateName);
                String ofPhase = arguments.path("phase").asText("");
                if (gate != null && gate != Audit.Gate.SPEC_PLAN && !ofPhase.isBlank()) {
                    // a phase given with another gate is refused and never dropped: the audit would be written under a subject he did not name
                    yield AuditStep.phaseWithOtherGateRefusal("add_audit_from_file", ofPhase, gate);
                }
                String subject = ofPhase.isBlank() ? arguments.path("checkpoint").asText() : AuditStep.plan(ofPhase).checkpoint();
                yield gate == null ? "no gate " + gateName : reasonOf(addAuditFromFile(from, sprint, gate, subject,
                    arguments.path("file").asText(), arguments.path("round").asInt(0)));
            }
            case "override" -> overrideRoute(from, sprint, arguments);
            case "give_order" -> {
                Answer given = giveOrder(from, arguments.path("kind").asText(""), arguments.path("subject").asText(""));
                if (given.applied() && !given.reason().isEmpty()) {
                    more.put("said", given.reason());
                }
                yield reasonOf(given);
            }
            case "withdraw_order" -> reasonOf(withdrawOrder(from, arguments.path("order").asText("")));
            case "use_plans_folder" -> {
                Moved moved = usePlansFolder(from, arguments.path("path").asText(""));
                if (moved.answer().applied()) {
                    more.put("sprintsLeftBehind", moved.sprintsLeftBehind()).put("said", moved.said());
                }
                yield reasonOf(moved.answer());
            }
            case "start_sprint" -> reasonOf(startSprint(from, arguments.path("document").asText("")));
            case "retry_push" -> reasonOf(retryPush(from));
            case "decide" -> reasonOf(decide(from, sprint, arguments.path("showstopper").asText(""), arguments.path("choice").asInt(-1)));
            case "finding_seen_live", "finding_close" -> {
                String findingId = arguments.path("finding").asText("");
                String words = arguments.path("words").asText("");
                synchronized (this) {
                    Answer answered = name.equals("finding_close") ? findingClosedOnHisWordWithin(from, sprint, findingId, words, false)
                        : findingSeenLiveWithin(from, sprint, findingId, words, false);
                    if (answered.applied()) {
                        recorded(name, PlanLedger.JSON.createObjectNode().put("sprint", sprint).put("finding", findingId).put("words", words), from);
                        publish(name.equals("finding_close") ? closedOnHisWordMessage(findingId) : seenLiveMessage(findingId));
                    }
                    yield reasonOf(answered);
                }
            }
            case "finding_read_in" -> {
                String ledgerPath = arguments.path("ledger").asText("");
                String stagesPath = arguments.path("stages").asText("");
                for (String[] named : new String[][] {{"ledger", ledgerPath}, {"stages", stagesPath}}) {
                    boolean absolute;
                    try {
                        absolute = !named[1].isBlank() && Path.of(named[1]).isAbsolute();
                    } catch (java.nio.file.InvalidPathException notAPath) {
                        absolute = false;
                    }
                    if (!absolute) {
                        yield "finding_read_in: " + named[0] + " must be the absolute path of a file";
                    }
                }
                String ledgerText;
                try {
                    ledgerText = Files.readString(Path.of(ledgerPath), java.nio.charset.StandardCharsets.UTF_8);
                } catch (java.io.IOException unreadable) {
                    yield "finding_read_in: cannot read " + ledgerPath;
                }
                String stagesText;
                try {
                    stagesText = Files.readString(Path.of(stagesPath), java.nio.charset.StandardCharsets.UTF_8);
                } catch (java.io.IOException unreadable) {
                    yield "finding_read_in: cannot read " + stagesPath;
                }
                Optional<Sprint> target = sprint(sprint);
                if (target.isEmpty()) {
                    yield "no sprint " + sprint;
                }
                synchronized (this) {
                    LedgerReadIn.Result read = LedgerReadIn.read(ledgerText, LedgerReadIn.stagesFrom(stagesText), id -> target.get().stage(id).isPresent());
                    Answer answered = readInFindingsWithin(from, sprint, read, false);
                    if (answered.applied()) {
                        more.put("report", read.report()).put("rows", read.rows()).put("imported", read.imports().size());
                        com.fasterxml.jackson.databind.node.ArrayNode irregular = more.putArray("irregular");
                        read.irregular().forEach(bad -> irregular.addObject().put("id", bad.id()).put("why", bad.why()));
                        ObjectNode perState = more.putObject("perState");
                        read.perState().forEach((word, count) -> perState.put(word, count));
                        ObjectNode perHome = more.putObject("perHome");
                        read.perHome().forEach((home, count) -> perHome.put(home, count));
                        recorded(name, PlanLedger.JSON.createObjectNode().put("sprint", sprint).put("ledger", ledgerPath).put("stages", stagesPath), from);
                        publish(readInMessage(sprint));
                    }
                    yield reasonOf(answered);
                }
            }
            case "sign_off" -> {
                try {
                    yield reasonOf(signOff(from, sprint, DocumentStep.valueOf(arguments.path("documentStep").asText())));
                } catch (IllegalArgumentException noSuchDocumentStep) {
                    yield "no documentStep " + arguments.path("documentStep").asText();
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
     * Hands the record the way to tell whether the owner of a plan is a hire that still runs. The plan of an owner that no running hire holds is a
     * leftover and does not stop his Import.
     *
     * @param ownerLives answers whether the owner of a plan is alive
     */
    public void ownersLiveBy(java.util.function.Predicate<String> ownerLives) {
        this.ownerLives = ownerLives;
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
     * Why the run does not go on, in the person's words, or empty when it does. The run stops, in this order of asking: when it is missing
     * ("no run is started") or paused ("the run is paused"); then, walking the sprints in the record's order (only the OPEN and IMPORTED ones) and each sprint's stages in stage
     * order, at the first stage that is marked and has work, where the sprint's own wait for his sign-off or approval answers
     * ({@link Sprint#waitsForHim}), then an open showstopper of the stage's checkpoint, of the spec or of a plan ("waits for your decision",
     * {@link Sprint#showstopperAt}), then the sprint's spec or plan that is in its audit ({@link Sprint#inAudit}), then the stage's missing plan
     * ({@link Sprint#whyNoPlan}), and none of the four means the run goes on; at a stage that gets a release and has no order that lets this run past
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
        return walkTheRun(run.startedAt()).reason();
    }

    /**
     * The answer of one walk of the record: the reason the run stops ({@link #whyTheRunStops}), the stage where it stops and the stage where it
     * ends. Package-private, read by {@link ProjectSnapshot}.
     *
     * @param reason the reason the run stops, or empty when it goes on
     * @param stopsAt the release stage the run stops at, present only when a walked stage is marked
     * @param endsAt the last marked stage with work, present only when the run does not stop at a release
     */
    record RunWalk(Optional<String> reason, Optional<Attachment> stopsAt, Optional<Attachment> endsAt) {
    }

    /**
     * The run stops at the first release row at or after the first marked stage it ships or follows, and where no release lies inside or after the marked range it ends on the last marked stage.
     * The stop is the first stage that gets a release no bound {@link ReleaseOrder} lets the run past, at the run's start; the end is the last marked
     * stage that has work. The reason is the first stop met in walk order, the answer of {@link #whyTheRunStops}, and the stop and the end are read by the snapshot's run rows.
     *
     * @param start the run's start, or {@link Instant#MAX} when there is no run
     * @return the walk's reason, stop and end
     */
    synchronized RunWalk walkTheRun(Instant start) {
        Optional<Attachment> firstRelease = Optional.empty();
        Optional<Attachment> lastWithWork = Optional.empty();
        boolean anyMarked = false;
        Optional<String> reason = Optional.empty();
        boolean reasonFound = false;
        for (Sprint sprint : sprints()) {
            if (sprint.standing != Sprint.Standing.OPEN && sprint.standing != Sprint.Standing.IMPORTED) {
                continue;
            }
            for (Stage stage : sprint.stages()) {
                boolean hasWork = !stageClosed(sprint.name(), stage.id());
                if (stage.toDo().marked()) {
                    anyMarked = true;
                    if (hasWork) {
                        lastWithWork = Optional.of(new Attachment(sprint.name(), stage.id()));
                        if (!reasonFound) {
                            Optional<String> waits = sprint.waitsForHim();
                            Optional<String> decision = waits.isPresent() ? waits : sprint.showstopperAt(stage);
                            if (decision.isEmpty()) {
                                // a spec or plan, the sprint's or a phase's own, that waits for its audit is the workflow's, not his: the run says so before it asks for a plan
                                Optional<String> inAudit = sprint.inAudit(stage);
                                // nothing is implemented without a plan: a marked stage that no approved plan holds stops the run, with the sprint's own sentence
                                decision = inAudit.isPresent() ? inAudit : sprint.whyNoPlan(stage);
                            }
                            reason = decision;
                            reasonFound = true;
                        }
                    }
                }
                List<ReleaseOrder> bound = releaseOrders().stream()
                    .filter(order -> order.sprint().equals(sprint.name()) && order.stage().equals(stage.id())).toList();
                if (stage.getsRelease() && bound.stream().noneMatch(order -> order.letsTheRunPast(start))) {
                    if (!reasonFound) {
                        boolean published = bound.stream().anyMatch(order -> order.state() == ReleaseOrder.State.USED);
                        reason = Optional.of(sprint.name() + " " + stage.id()
                            + (published ? " is published; it waits for your Run or go on" : " waits for your release"));
                        reasonFound = true;
                    }
                    if (firstRelease.isEmpty()) {
                        firstRelease = Optional.of(new Attachment(sprint.name(), stage.id()));
                    }
                }
            }
        }
        if (!reasonFound) {
            reason = Optional.of("no marked stage has work left");
        }
        Optional<Attachment> stopsAt = anyMarked ? firstRelease : Optional.empty();
        Optional<Attachment> endsAt = stopsAt.isEmpty() ? lastWithWork : Optional.empty();
        return new RunWalk(reason, stopsAt, endsAt);
    }

    /**
     * Whether the release of a stage is ordered: a given order bound to that sprint and stage is open or used. An ended order does not release
     * the stage, and an unbound order releases none. The one place that says what "released" means; the barrier of {@link #barrierStage} and the
     * release rows of {@link ProjectSnapshot} both read it.
     *
     * @param sprint the name of the sprint
     * @param stage  the id of the stage in it
     * @return whether an open or used order is bound to the stage
     */
    synchronized boolean released(String sprint, String stage) {
        return releaseOrders().stream().anyMatch(order -> order.sprint().equals(sprint) && order.stage().equals(stage)
            && order.state() != org.jawata.mcp.learn.ReleaseOrder.State.ENDED);
    }

    /**
     * The stages of a sprint that count as done for the snapshot's {@code stagesDone}: a stage closed, and every stage at or before the last
     * stage that gets a release and is released. The one place that holds that rule.
     *
     * @param sprint the name of the sprint
     * @return the number of its stages that count; 0 when no sprint holds that name
     */
    synchronized int stagesDone(String sprint) {
        Optional<Sprint> held = sprint(sprint);
        if (held.isEmpty()) {
            return 0;
        }
        List<Stage> stages = held.get().stages();
        int barrier = -1;
        for (int at = 0; at < stages.size(); at++) {
            if (stages.get(at).getsRelease() && released(sprint, stages.get(at).id())) {
                barrier = at;
            }
        }
        int done = 0;
        for (int at = 0; at < stages.size(); at++) {
            if (at <= barrier || stageClosed(sprint, stages.get(at).id())) {
                done++;
            }
        }
        return done;
    }

    /**
     * The barrier stage of the record: the first stage that gets a release and is not released, over the sprints in the record's order (only the OPEN and
     * IMPORTED ones are walked) and each sprint's stages in stage order; empty when every release stage is released.
     */
    Optional<Attachment> barrierStage() {
        for (Sprint sprint : sprints.values()) {
            if (sprint.standing != Sprint.Standing.OPEN && sprint.standing != Sprint.Standing.IMPORTED) {
                continue;
            }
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
     * The stages a release order ships in the barrier's sprint ({@link #stagesShipped} for that sprint), in stage order; empty when there is no
     * barrier stage.
     */
    List<Attachment> shippedStages() {
        Optional<Attachment> barrier = barrierStage();
        if (barrier.isEmpty()) {
            return List.of();
        }
        String barrierSprint = barrier.get().sprint();
        return stagesShipped().stream().filter(shipped -> shipped.sprint().equals(barrierSprint)).toList();
    }

    /**
     * Whether the checkpoint audit lock of a shipped stage is open, read with the stage's checkpoint version: the lock that
     * {@link StageProgress#ofStage} counts as the stage's extra check. The caller passes only a stage that has a checkpoint.
     */
    boolean checkpointPassed(Attachment shipped) {
        Sprint sprint = sprints.get(shipped.sprint());
        Stage stage = sprint.stages.stream().filter(candidate -> candidate.id.equals(shipped.stage())).findFirst().orElseThrow();
        return sprint.lockOn(AuditStep.checkpoint(stage.checkpoint()), checkpointVersion(stage)).isEmpty();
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
     *
     * <p>
     * The how CHAT is refused with nothing done ("the release order is given by the typed release word or in the release view; the how CHAT is
     * his sign-off typed in the chat, and an order never takes it"): CHAT belongs to {@link SignOffEntry.Way} of a sign-off, not to an order. A record
     * file a newer jawata wrote is also refused, with the file's own sentence ({@link #cannotBeWritten}).
     *
     * @param from         the channel the command arrived on
     * @param releaseStage the release-stage tag the order carries; null reads as the empty string
     * @param how          how he gave the order (the typed word or the view; never CHAT)
     * @param at           when he gave it
     * @return applied, or the reason it was refused
     */
    public synchronized Answer openReleaseOrder(Channel from, String releaseStage, org.jawata.mcp.learn.ReleaseOrder.How how,
            Instant at) {
        String refusal = hisCommandOnly("release order", from);
        if (refusal != null) {
            return new Answer(false, refusal);
        }
        if (how == org.jawata.mcp.learn.ReleaseOrder.How.CHAT) {
            return new Answer(false, "the release order is given by the typed release word or in the release view; the how CHAT is his sign-off typed in the chat, and an order never takes it");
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
        orders.add(Order.ofRelease(orders.nextOrderId(),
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
        int latest = orders.latestRelease();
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
        orders.changeTheLatestRelease(open -> to == org.jawata.mcp.learn.ReleaseOrder.State.USED ? open.used(clock.instant())
            : new org.jawata.mcp.learn.ReleaseOrder(open.sprint(), open.stage(), open.releaseStage(), open.given(), open.how(), to,
                open.gateGreenAt(), open.published(), open.gateGreen(), open.usedAt()));
        save();
        recorded(name, arguments, Channel.HOST);
        publish(name);
        return true;
    }

    /**
     * The orders to release that were given, oldest first, each bound to the sprint and stage whose barrier it lifts (or to none): the
     * release orders inside the one list of orders. The run's barrier and the check whether a stage is released read them here.
     */
    public synchronized java.util.List<org.jawata.mcp.learn.ReleaseOrder> releaseOrders() {
        return orders.stream().filter(order -> order.kind() == Order.Kind.RELEASE).map(Order::release).toList();
    }

    /**
     * Puts back orders to release a file of the shape before the one list of orders held (its {@code givenOrders}, or its one
     * {@code releaseOrder}): each gets its envelope and the next id, in the file's order. An engine that wrote such a file knew no hand-on
     * by the engine: each of its orders reached its agent by that engine's own ways, so each is put back as handed on when it was given,
     * however it was given, and none is handed on now. It saves nothing while it does.
     */
    synchronized void restoreGivenOrders(List<org.jawata.mcp.learn.ReleaseOrder> restored) {
        orders.restoreGiven(restored);
    }

    /** Every order that was given, oldest first, each in its envelope. */
    public synchronized List<Order> orders() {
        return orders.all();
    }

    /**
     * Puts back the orders the file held at the engine's start, with the ids it held them under. An order for work that was in work when
     * the engine ended is ended here with its reason and is not handed on again ({@link Order#afterARestart}); a waiting order still waits.
     * The file is the only caller, and it saves nothing while it does.
     */
    synchronized void restoreOrders(List<Order> restored) {
        Instant start = clock.instant();
        orders.restore(restored, start);
    }

    /**
     * His order for work an agent must do (his command {@code give_order}): it is entered waiting, with the next id, saved, recorded in the
     * history and published; the engine hands it on later ({@link #handOnTheNextOrder}). It starts no run and changes no sprint's documents, stages or marks; the one write it makes to a sprint is that an order of the kind REFRESH first recounts the raw-document additions of every sprint ({@link #refreshRawAdditions()}), before it checks whether a refresh is already asked, so the recount also runs when no order is entered. An order of
     * the kind RELEASE is his order to release and is opened as his typed word opens it ({@link #openReleaseOrder}). Only HOST.
     *
     * @param from     the channel the command arrived on
     * @param kindName the exact name of an {@link Order.Kind}
     * @param subject  what the order is about: the plans folder for an import, the sprint for phases, the release stage or tag for a release
     * An order of the kind IMPORT, which starts the record fresh when it is handed on ({@link #startFresh}), is refused while an order waits or is in
     * work, or a plan with an owner is not closed ({@link #whatAnImportWouldDrop}); the reason names each.
     *
     * @return applied; else refused with the reason: another channel than his, a name that is no kind, phases of a sprint the record does not hold, or an Import while something is open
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
        if (kind.get() == Order.Kind.DECISION) {
            return new Answer(false, "an order of the kind DECISION is given by his decide of a showstopper, not by give_order");
        }
        if (kind.get() == Order.Kind.IMPORT) {
            // the Import starts the record fresh when it is handed on: it is not given while a hire's plan or another order is open, which the reset would drop unseen
            String open = whatAnImportWouldDrop("");
            if (!open.isEmpty()) {
                return new Answer(false, "an Import starts the record fresh and is not given while something is open: " + open);
            }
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
        if (kind.get() == Order.Kind.CUT_AGAIN) {
            // the order names the start-up document a sprint is cut from: it must be given, and some sprint of the record must be cut from it
            if (about.isBlank()) {
                return new Answer(false, "no document named: a CUT_AGAIN order is about a start-up document, give its path as the subject");
            }
            String document = about;
            if (sprints.values().stream().noneMatch(sprint -> document.equals(sprint.cutFrom()))) {
                return new Answer(false, "no sprint is cut from the document " + document);
            }
        }
        if (kind.get() == Order.Kind.REFRESH) {
            // the count is written here, by the step that brings the raw documents in; it writes no order and no history
            refreshRawAdditions();
            // one refresh at a time: while one waits or is in work a second give writes nothing and says which order is there
            Optional<Order> asked = orders.refreshAsked();
            if (asked.isPresent()) {
                return new Answer(true, "a refresh is already asked: order " + asked.get().id());
            }
            if (about.isBlank()) {
                about = plansFolder().map(Path::toString).orElse("");
            }
        }
        if (kind.get() == Order.Kind.SETUP && about.isBlank()) {
            about = plansFolder().map(Path::toString).orElse("");
        }
        Order given = Order.waiting(orders.nextOrderId(), kind.get(), about, org.jawata.mcp.learn.ReleaseOrder.How.VIEW, clock.instant());
        orders.add(given);
        save();
        recorded("give_order", PlanLedger.JSON.createObjectNode().put("kind", kind.get().name()).put("subject", about).put("order", given.id()), from);
        publish("order " + given.id() + " given");
        return new Answer(true, "");
    }

    /**
     * What his Import order would drop unseen, in plain words, one clause for each: every order that waits or is in work (an order of any kind, a release
     * order included) as {@code order o3 (REFRESH) is in work}, and every plan of the ledger that is not closed and has an owner that lives
     * ({@link #ownersLiveBy}), which is how the ledger tells a plan some session runs (a hire's opener or the caller that entered it) from one nobody
     * owns, as {@code the plan <id> of <owner> is open}. The plan of an owner that no running hire holds is a leftover and is not counted.
     * At hand-on ({@code handingOn} names the Import order being handed on) the Import order itself and every other order that waits are not counted:
     * a waiting order is behind the Import, not in its way, so only an order in work and a plan of a live owner stop it. The caller holds the record's lock.
     *
     * @param handingOn the id of the Import order being handed on; empty when the Import is being given, when every order that waits or is in work counts
     * @return the clauses joined by {@code "; "}; empty when nothing is open
     */
    private String whatAnImportWouldDrop(String handingOn) {
        List<String> open = new java.util.ArrayList<>();
        for (Order order : orders.all()) {
            boolean beingHandedOn = order.id().equals(handingOn);
            boolean waitsBehind = !handingOn.isEmpty() && order.state() == Order.State.WAITING;
            if (beingHandedOn || waitsBehind) {
                continue;
            }
            if (order.state() == Order.State.WAITING || order.state() == Order.State.OPEN) {
                open.add("order " + order.id() + " (" + order.kind().name() + ") is " + (order.state() == Order.State.OPEN ? "in work" : "waiting"));
            }
        }
        for (PlanLedger.PlanView plan : ledger.view()) {
            String owner = ledger.ownerOf(plan.id());
            if (!plan.closed() && !owner.isEmpty() && ownerLives.test(owner)) {
                open.add("the plan " + plan.id().value() + " of " + owner + " is open");
            }
        }
        return String.join("; ", open);
    }

    /** The order of the kind REFRESH that waits or is in work; empty when no refresh is asked. The report and the give of a refresh both ask it here. */
    synchronized Optional<Order> refreshAsked() {
        return orders.refreshAsked();
    }

    /**
     * His command {@code retry_push}: pushes the record that is already saved and committed once more, and does nothing else: no publish of a
     * change, no check, no audit, no question. What the publisher answers becomes the push state and the listeners are told. When it reads
     * pushed the command is applied and recorded in the history; when it does not, the command is not applied, the reason is git's own, and no
     * history entry is made. Only HOST.
     *
     * @param from the channel the command arrived on
     * @return applied; else refused with the reason: another channel than his, no plans repository, or the push's own reason
     */
    public synchronized Answer retryPush(Channel from) {
        String refusal = hisCommandOnly("retry_push", from);
        if (refusal != null) {
            return new Answer(false, refusal);
        }
        RecordPublisher target = publisher;
        Path saved = controlFile;
        if (target == null || saved == null) {
            return new Answer(false, "no plans repository handed over");
        }
        RecordPublisher.PushState again;
        try {
            again = target.pushAgain(saved);
        } catch (RuntimeException failure) {
            again = new RecordPublisher.PushState(RecordPublisher.PUSH_REFUSED,
                failure.getMessage() == null ? failure.toString() : failure.getMessage(), "");
        }
        pushed = again;
        if (!RecordPublisher.PUSHED.equals(again.state())) {
            announce();
            return new Answer(false, again.reason());
        }
        recorded("retry_push", PlanLedger.JSON.createObjectNode(), from);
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
        int at = orders.orderAt(orderId);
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
        int at = orders.orderAt(orderId);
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
        String unreadable = file.compareWithFile(this);
        return Optional.ofNullable(unreadable != null ? unreadable : file.refusal());
    }

    /**
     * Hands on the oldest order that still needs it ({@link #orderToHandOn}): an order for work becomes an order in work, an order to
     * release from the page says when its agent was told; saved, with a history entry {@code order handed on}. The engine calls this at
     * the one place that decides what an idle chat is told next, and tells the chat's agent the order's {@link Order#words}. An Import order first has
     * the record's file copied beside it ({@link #copyTheFileBeside}) and then starts the record fresh ({@link #startFresh}); when the copy cannot be
     * written the order is not handed on. An Import is also not handed on while something is open that the reset would drop unseen, a plan of a
     * live owner or an order in work that was opened after the Import was given: it keeps waiting, with nothing copied and nothing changed, and is
     * handed on by a later call once nothing is open.
     *
     * @return the order after the hand-on; empty, with nothing changed, when no hand-on is owed, an Import's backup copy could not be written or
     *         something is open that an Import would drop
     */
    public synchronized Optional<Order> handOnTheNextOrder() {
        if (cannotBeWritten().isPresent()) {
            return Optional.empty();
        }
        Optional<Order> next = orderToHandOn();
        if (next.isEmpty()) {
            return Optional.empty();
        }
        String backup = null;
        if (next.get().kind() == Order.Kind.IMPORT) {
            // the check made when the Import was given is made again: a hire's plan or an order in work opened since would be wiped unseen
            if (!whatAnImportWouldDrop(next.get().id()).isEmpty()) {
                return Optional.empty();
            }
            try {
                backup = copyTheFileBeside();
            } catch (java.io.IOException notCopied) {
                // no copy, no Import: the order keeps waiting and the record is as it was
                return Optional.empty();
            }
        }
        int at = orders.orderAt(next.get().id());
        Order handed = orders.get(at).handedOn(clock.instant());
        orders.set(at, handed);
        if (handed.kind() == Order.Kind.IMPORT) {
            startFresh(handed, backup);
        }
        save();
        recorded("order handed on",PlanLedger.JSON.createObjectNode().put("order", handed.id()), Channel.HOST);
        publish("order " + handed.id() + " handed on");
        return Optional.of(handed);
    }

    /**
     * Starts the record fresh for his Import, which is used once, so nothing is merged into the old record: empties the sprints, the plans attached
     * to stages, the command history, the stages told as closed and every plan of the ledger, and leaves of his orders only the Import order that
     * is now in work, without which the Import's own calls are refused. The caller holds the record's lock, has seen that the record can be
     * written, and saves it right after. The old record was copied beside its file before this ({@link #copyTheFileBeside}); after the clearing the
     * history holds one entry, {@code import backup}, that names the copy's file name, or says that none was written because the record is kept in no file.
     *
     * @param importOrder the Import order that was just handed on
     * @param backup the file name of the copy of the old record beside the record's file; null when the record is kept in no file
     */
    private void startFresh(Order importOrder, String backup) {
        sprints.clear();
        attachments.clear();
        history.clear();
        announcedClosed.clear();
        ledger.clear();
        orders.clear();
        orders.add(importOrder);
        recorded("import backup", PlanLedger.JSON.createObjectNode().put("backup", backup == null ? "none, the record is kept in no file" : backup), Channel.HOST);
    }

    /**
     * Writes the record's file as it is now beside itself, in the same folder, under {@code <file name>.before-import-<yyyyMMdd-HHmmss>} with the date
     * and time of the record's clock in UTC, so that the Import's reset loses nothing. Never overwrites a file that is there. The caller holds the lock.
     *
     * @return the file name of the copy; null when the record is kept in no file and there is nothing to copy
     * @throws java.io.IOException when the copy cannot be written
     */
    private String copyTheFileBeside() throws java.io.IOException {
        Path kept = controlFile;
        if (kept == null) {
            return null;
        }
        String name = kept.getFileName() + ".before-import-" + java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").withZone(java.time.ZoneOffset.UTC).format(clock.instant());
        Files.copy(kept, kept.resolveSibling(name));
        return name;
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
        if (cannotBeWritten().isPresent() || !latestOrderIsOpen()) {
            return false;
        }
        orders.changeTheLatestRelease(open -> open.withGreen(repository, commit));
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
        if (cannotBeWritten().isPresent() || !latestOrderIsOpen()) {
            return false;
        }
        orders.changeTheLatestRelease(open -> open.withoutGreen(repository));
        save();
        recorded("release gate red", PlanLedger.JSON.createObjectNode().put("repository", repository).put("commit", commit).put("reason", reason),
            Channel.HOST);
        publish("release gate red");
        return true;
    }

    /**
     * Notes that a release under the open order was refused, with the refusal's code and message: a history entry {@code release refused}. No state
     * of the order changes: no refusal of a release ends it (his words of 2026-12-15: one release command means the failures are fixed until it is
     * released), the attribution finding included; the cause is fixed and the release given again under the same order. False, with nothing
     * changed, when no order is open.
     *
     * @param code    the code the release was refused with
     * @param message the refusal's own sentence
     * @return whether the entry was written
     */
    public synchronized boolean releaseRefused(String code, String message) {
        if (cannotBeWritten().isPresent() || !latestOrderIsOpen()) {
            return false;
        }
        save();
        recorded("release refused", PlanLedger.JSON.createObjectNode().put("code", code).put("message", message), Channel.HOST);
        publish("release refused");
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
        if (cannotBeWritten().isPresent()) {
            return false;
        }
        Optional<org.jawata.mcp.learn.ReleaseOrder> held = releaseOrder();
        if (held.isEmpty() || !held.get().shipsSeveral(repositoriesOfTheOrder())) {
            return useReleaseOrder();
        }
        if (!latestOrderIsOpen()) {
            return false;
        }
        List<String> published = held.get().publishedIn(repository).published();
        orders.changeTheLatestRelease(open -> open.publishedIn(repository));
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
     * audit. And every finding homed under the stage is SEEN_LIVE ({@link SprintFinding.State}); a stage with no findings owes none. Until a stage
     * is closed it still has work, its release row waits, and it is not listed as closed. The one place that says what
     * "closed" means; the run's walk, the snapshot's {@code closed} and its release rows all ask it.
     *
     * @param sprint the name of the sprint
     * @param stage  the id of the stage in it
     * @return whether the stage is closed; false for an unknown sprint or stage
     */
    public synchronized boolean stageClosed(String sprint, String stage) {
        Sprint held = sprints.get(sprint);
        Optional<Stage> found = held == null ? Optional.empty() : held.stage(stage);
        if (found.isEmpty()) {
            return false;
        }
        boolean findingsAllSeenLive = held.findings().stream()
            .filter(finding -> stage.equals(finding.home()))
            .allMatch(finding -> finding.state() == SprintFinding.State.SEEN_LIVE);
        return findingsAllSeenLive && StageProgress.ofStage(this, StageProgress.held(this), held, found.get()).allPassed();
    }

    /**
     * The version of the stage's work that its checkpoint audit must have seen: the commits of the stage's repositories ({@link StageHeads}). A stage
     * with no repository, or with one that cannot be read, has the empty version. Every caller that needs the version of a checkpoint asks here.
     *
     * @param stage the stage whose checkpoint is asked about
     * @return the version the checkpoint audit must have seen, the empty string when the stage has no readable repositories
     */
    String checkpointVersion(Stage stage) {
        return heads.apply(stage.repositories());
    }

    /** Replaces what reads the heads of a stage's repositories (git by default), so a test can see whether git is asked. */
    void readHeadsWith(java.util.function.Function<java.util.List<String>, String> reader) {
        this.heads = reader;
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
        if (gate == Audit.Gate.CHECKPOINT && held.checkpointStage(asked.checkpoint()) == null) {
            return name + " has no stage with checkpoint " + (asked.checkpoint() == null ? "" : asked.checkpoint());
        }
        return null;
    }

    /** The order of a sprint, gate and checkpoint the record does not refuse: the baseline and the audited version read from the record's own readers. */
    private AuditOrder composedOrder(Sprint held, AuditOrder asked) {
        String name = asked.sprint();
        Audit.Gate gate = asked.gate();
        String spec = held.documentStep(DocumentStep.SPEC).document();
        if (gate == Audit.Gate.RAW_SPEC) {
            String baseline = held.rawSpecBaselineDocument();
            return new AuditOrder(name, gate, "", baseline, shaOfDocument(baseline), null, spec, shaOfDocument(spec), true);
        }
        DocumentStepEntry.Signed signed = held.documentStep(DocumentStep.SPEC).signed();
        List<SignOffEntry> entries = held.documentStep(DocumentStep.SPEC).entries();
        SignOffEntry governing = entries.get(entries.size() - 1);
        String changeNote = specChangedAfterSignOff(spec, governing)
            ? "the spec changed after its sign-off of " + governing.at().atZone(java.time.ZoneOffset.UTC).toLocalDate() + " (" + governing.way()
                + "); the change is part of what is audited"
            : "";
        // an entry whose line was not committed when it was made has no commit: it is looked up now, the first commit that holds the line, never the head
        String entryCommit = governing.commit() == null || governing.commit().isEmpty()
            ? (governing.way() == SignOffEntry.Way.VIEW ? "" : StageHeads.firstCommitHolding(spec, governing.words())) : governing.commit();
        if (gate == Audit.Gate.SPEC_PLAN) {
            // the sprint's plan, or the plan of the one phase the order names: the order keeps that subject, so the audit row is written under it
            AuditStep step = new AuditStep(gate, asked.checkpoint() == null ? "" : asked.checkpoint());
            String subject = step.phase().isPresent() ? step.checkpoint() : "";
            String plan = held.planDocument(step.phase().isPresent() ? step : AuditStep.plan());
            return new AuditOrder(name, gate, subject, spec, signed.sha256(), signed.at(), plan, shaOfDocument(plan), true, governing.way().name(),
                entryCommit, changeNote);
        }
        Stage carrier = held.checkpointStage(asked.checkpoint());
        return new AuditOrder(name, gate, asked.checkpoint(), spec, signed.sha256(), signed.at(), String.join(", ", carrier.repositories()),
            checkpointVersion(carrier), true, governing.way().name(), entryCommit, changeNote);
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
     * What locks the SPEC or PLAN phase of a sprint, as a value: the {@link Lock} {@link Sprint#lockOf} answers for the step and the sha of the
     * phase's document now. Read-only.
     *
     * @param sprint the name of the sprint
     * @param phase  the phase
     * @return the lock; empty when nothing locks the step, and wherever {@link #documentStepAudit} is empty
     */
    public synchronized Optional<Lock> documentStepLockOf(String sprint, DocumentStep phase) {
        if (documentStepAudit(sprint, phase).isEmpty()) {
            return Optional.empty();
        }
        Sprint held = sprints.get(sprint);
        return held.lockOf(phase == DocumentStep.SPEC ? AuditStep.spec() : AuditStep.plan(), shaOfDocument(held.documentStep(phase).document()));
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
        return documentStepLockOf(sprint, phase).map(Lock::sentence);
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
     * The override that marks the audit of a SPEC or PLAN step skipped, as the page draws it: his words, the date and the how, read on the version
     * of the document now. Read-only.
     *
     * @param sprint the name of the sprint
     * @param phase  the document step
     * @return the override; empty where the audit is not skipped, and wherever {@link #documentStepAudit} is empty
     */
    public synchronized Optional<Override> documentStepSkip(String sprint, DocumentStep phase) {
        if (documentStepAudit(sprint, phase).isEmpty()) {
            return Optional.empty();
        }
        Sprint held = sprints.get(sprint);
        return held.skippedOn(phase == DocumentStep.SPEC ? AuditStep.spec() : AuditStep.plan(), shaOfDocument(held.documentStep(phase).document()));
    }

    /**
     * The override that marks the checkpoint audit of a stage skipped, as the page draws it: his words, the date and the how, read on
     * {@link #checkpointVersion}. Read-only.
     *
     * @param sprint the name of the sprint
     * @param stage  the id of the stage in it
     * @return the override; empty where the audit is not skipped, and wherever {@link #stageAudit} is empty
     */
    public synchronized Optional<Override> stageSkip(String sprint, String stage) {
        Sprint held = sprints.get(sprint);
        if (held == null || held.standing() == Standing.CLOSED) {
            return Optional.empty();
        }
        return held.stage(stage).filter(found -> found.checkpoint() != null && !found.checkpoint().isEmpty())
            .flatMap(found -> held.skippedOn(AuditStep.checkpoint(found.checkpoint()), checkpointVersion(found)));
    }

    /**
     * What locks the plan of one phase of a sprint, as a value: the {@link Lock} {@link Sprint#lockOf} answers for the phase's plan step and the sha of
     * the phase's own plan document now. Read-only; the snapshot's phase row takes its {@code lock} and {@code lockHire} from it.
     *
     * @param sprint the name of the sprint
     * @param phase  the name of the phase in it
     * @return the lock; empty when nothing locks the plan, and for an unknown sprint or phase, a CLOSED sprint, or a phase with no plan document of its own
     */
    public synchronized Optional<Lock> phaseLockOf(String sprint, String phase) {
        Sprint held = sprints.get(sprint);
        if (held == null || held.standing() == Standing.CLOSED) {
            return Optional.empty();
        }
        return held.phaseNamed(phase).filter(found -> !found.planDocument().isEmpty())
            .flatMap(found -> held.lockOf(AuditStep.plan(found.name()), shaOfDocument(found.planDocument())));
    }

    /**
     * What locks the checkpoint of one stage of a sprint, as a value: the {@link Lock} {@link Sprint#lockOf} answers for the stage's checkpoint step and
     * {@link #checkpointVersion}. Read-only; the snapshot's stage row takes its {@code lock} and {@code lockHire} from it.
     *
     * @param sprint the name of the sprint
     * @param stage  the id of the stage in it
     * @return the lock; empty when nothing locks the checkpoint, and wherever {@link #stageAudit} is empty
     */
    public synchronized Optional<Lock> stageLockOf(String sprint, String stage) {
        if (stageAudit(sprint, stage).isEmpty()) {
            return Optional.empty();
        }
        Sprint held = sprints.get(sprint);
        return held.stage(stage).flatMap(found -> held.lockOf(AuditStep.checkpoint(found.checkpoint()), checkpointVersion(found)));
    }

    /**
     * An agent raises a showstopper on the step of one sprint's audits.
     *
     * @param from  the channel the call arrived on
     * @param asked what it asks
     * @return applied, or the reason it was refused
     */
    public synchronized Answer raiseShowstopper(Channel from, ShowstopperRequest asked) {
        Optional<String> unwritable = cannotBeWritten();
        if (unwritable.isPresent()) {
            return new Answer(false, unwritable.get());
        }
        Sprint held = sprints.get(asked.sprint());
        if (held == null) {
            return new Answer(false, "no sprint " + asked.sprint());
        }
        Audit.Gate gate = asked.gate() == null ? null : gateNamed(asked.gate());
        if (gate == null) {
            return new Answer(false, "no such gate " + asked.gate() + "; one of RAW_SPEC, SPEC_PLAN, CHECKPOINT");
        }
        AuditStep step = showstopperStep(gate, asked);
        String refusal = showstopperStepRefusal(held, step);
        if (refusal == null) {
            refusal = showstopperTextRefusal(asked);
        }
        List<Choice> choices = new ArrayList<>();
        if (refusal == null) {
            refusal = showstopperChoices(asked, choices);
        }
        if (refusal == null && held.showstoppers.stream().anyMatch(open -> open.step().equals(step) && open.decided() == null)) {
            refusal = "a showstopper is already open on this step";
        }
        if (refusal != null) {
            return new Answer(false, refusal);
        }
        Showstopper raised = new Showstopper("x" + (held.showstoppers.size() + 1), step, asked.requirement(), asked.watch(), asked.noErrorFound(),
            List.copyOf(choices), clock.instant(), "agent", null);
        held.raise(raised);
        save();
        ObjectNode arguments = PlanLedger.JSON.createObjectNode().put("sprint", asked.sprint()).put("id", raised.id()).put("gate", gate.name())
            .put("checkpoint", step.checkpoint()).put("rounds", held.roundsOf(raised));
        recorded("showstopper", arguments, from);
        publish("showstopper " + raised.id() + " raised on sprint " + asked.sprint());
        return new Answer(true, "");
    }

    /**
     * An agent enters a finding into a sprint, on the word of a seat, under a stage of that sprint.
     *
     * @param from       the channel the call arrived on
     * @param sprint     the sprint
     * @param stage      the id of the stage of the sprint the finding is worked under
     * @param sourceSeat the seat whose word the finding is
     * @param sourceKind what kind of word it was
     * @param text       what was found
     * @return applied, or the reason it was refused
     */
    public synchronized Answer enterFinding(Channel from, String sprint, String stage, String sourceSeat, String sourceKind, String text) {
        Optional<String> unwritable = cannotBeWritten();
        if (unwritable.isPresent()) {
            return new Answer(false, unwritable.get());
        }
        Sprint held = sprints.get(sprint);
        if (held == null) {
            return new Answer(false, "no sprint " + sprint);
        }
        if (stage == null || held.stage(stage).isEmpty()) {
            return new Answer(false, "sprint " + sprint + " has no stage " + stage + " to work the finding under");
        }
        if (sourceSeat == null || sourceSeat.isBlank() || sourceKind == null || sourceKind.isBlank()) {
            return new Answer(false, "a finding names on whose word it is: the source seat and the source kind");
        }
        if (text == null || text.isBlank()) {
            return new Answer(false, "a finding with no text says nothing");
        }
        Instant now = clock.instant();
        SprintFinding.Row entered = new SprintFinding.Row(now, from.name(), "entered", text);
        String findingId = "f" + (held.findings.size() + 1);
        held.findings.add(new SprintFinding(findingId, sourceSeat, sourceKind, text, stage, SprintFinding.State.OPEN, now,
            List.of(entered)));
        changed("finding " + findingId + " entered");
        return new Answer(true, "");
    }

    /**
     * The engine saw a check run clean for a finding: the finding is BUILT. The engine's own call, with no channel.
     *
     * @param sprint    the sprint
     * @param findingId the finding
     * @param check     the check the engine saw run
     * @return applied, or the reason it was refused
     */
    public synchronized Answer findingBuilt(String sprint, String findingId, GateOutcome check) {
        Optional<String> unwritable = cannotBeWritten();
        if (unwritable.isPresent()) {
            return new Answer(false, unwritable.get());
        }
        Sprint held = sprints.get(sprint);
        if (held == null) {
            return new Answer(false, "no sprint " + sprint);
        }
        int at = findingIndex(held, findingId);
        if (at < 0) {
            return new Answer(false, "sprint " + sprint + " has no finding " + findingId);
        }
        if (check == null || !check.succeeded() || check.errorCount() != 0) {
            return new Answer(false, "a finding is built only when the engine saw a check run for it that answered with no error");
        }
        SprintFinding found = held.findings.get(at);
        if (found.state() != SprintFinding.State.OPEN) {
            return new Answer(false, "finding " + findingId + " is " + found.state() + ", not OPEN");
        }
        List<SprintFinding.Row> history = new ArrayList<>(found.history());
        history.add(new SprintFinding.Row(clock.instant(), "engine", "built", check.tool() + " " + check.arguments()));
        held.findings.set(at, new SprintFinding(found.id(), found.sourceSeat(), found.sourceKind(), found.text(), found.home(),
            SprintFinding.State.BUILT, found.enteredAt(), history));
        changed("finding " + findingId + " built");
        return new Answer(true, "");
    }

    /**
     * He saw a built finding live: the finding is SEEN_LIVE. Only his word does it, so only the person's channel.
     *
     * @param from      the channel the call arrived on
     * @param sprint    the sprint
     * @param findingId the finding
     * @param words     his words
     * @return applied, or the reason it was refused
     */
    public synchronized Answer findingSeenLive(Channel from, String sprint, String findingId, String words) {
        return findingSeenLiveWithin(from, sprint, findingId, words, true);
    }

    /** The message a finding seen live is published with: the one place of its text, for the method and for the route. */
    private static String seenLiveMessage(String findingId) {
        return "finding " + findingId + " seen live";
    }

    /** The message a finding closed on his word is published with: the one place of its text, for the method and for the route. */
    private static String closedOnHisWordMessage(String findingId) {
        return "finding " + findingId + " closed on his word";
    }

    /** The message a ledger read-in is published with: the one place of its text, for the method and for the route. */
    private static String readInMessage(String sprint) {
        return "findings read in to sprint " + sprint;
    }

    /**
     * {@link #findingSeenLive} with the publish left to the caller when {@code publishHere} is false: the change is then saved and announced
     * only, and the caller publishes after it has recorded the history entry of his command. The caller holds the record's lock.
     */
    private Answer findingSeenLiveWithin(Channel from, String sprint, String findingId, String words, boolean publishHere) {
        if (from != Channel.HOST) {
            return new Answer(false, "only he sees a finding live: a call on the channel " + from + " cannot set finding " + findingId + " seen live");
        }
        Optional<String> unwritable = cannotBeWritten();
        if (unwritable.isPresent()) {
            return new Answer(false, unwritable.get());
        }
        Sprint held = sprints.get(sprint);
        if (held == null) {
            return new Answer(false, "no sprint " + sprint);
        }
        int at = findingIndex(held, findingId);
        if (at < 0) {
            return new Answer(false, "sprint " + sprint + " has no finding " + findingId);
        }
        if (words == null || words.isBlank()) {
            return new Answer(false, "seeing a finding live takes his words");
        }
        SprintFinding found = held.findings.get(at);
        if (found.state() != SprintFinding.State.BUILT) {
            return new Answer(false, "finding " + findingId + " is " + found.state() + ", only a BUILT finding is seen live");
        }
        List<SprintFinding.Row> history = new ArrayList<>(found.history());
        history.add(new SprintFinding.Row(clock.instant(), from.name(), "seenLive", words));
        held.findings.set(at, new SprintFinding(found.id(), found.sourceSeat(), found.sourceKind(), found.text(), found.home(),
            SprintFinding.State.SEEN_LIVE, found.enteredAt(), history));
        if (publishHere) {
            changed(seenLiveMessage(findingId));
        } else {
            save();
        }
        return new Answer(true, "");
    }

    /**
     * His word closes a finding that no check closed: an OPEN or BUILT finding becomes SEEN_LIVE with his words in its history. Only HOST.
     *
     * @param from      the channel the call arrived on
     * @param sprint    the sprint
     * @param findingId the finding
     * @param words     his words
     * @return applied, or the reason it was refused
     */
    public synchronized Answer findingClosedOnHisWord(Channel from, String sprint, String findingId, String words) {
        return findingClosedOnHisWordWithin(from, sprint, findingId, words, true);
    }

    /** {@link #findingClosedOnHisWord} with the publish left to the caller when {@code publishHere} is false, as {@link #findingSeenLiveWithin}. */
    private Answer findingClosedOnHisWordWithin(Channel from, String sprint, String findingId, String words, boolean publishHere) {
        String refusal = hisCommandOnly("finding_close", from);
        if (refusal != null) {
            return new Answer(false, refusal);
        }
        Optional<String> unwritable = cannotBeWritten();
        if (unwritable.isPresent()) {
            return new Answer(false, unwritable.get());
        }
        Sprint held = sprints.get(sprint);
        if (held == null) {
            return new Answer(false, "no sprint " + sprint);
        }
        int at = findingIndex(held, findingId);
        if (at < 0) {
            return new Answer(false, "sprint " + sprint + " has no finding " + findingId);
        }
        if (words == null || words.isBlank()) {
            return new Answer(false, "closing a finding takes his words");
        }
        SprintFinding found = held.findings.get(at);
        if (found.state() == SprintFinding.State.SEEN_LIVE) {
            return new Answer(false, "finding " + findingId + " is already SEEN_LIVE");
        }
        List<SprintFinding.Row> history = new ArrayList<>(found.history());
        history.add(new SprintFinding.Row(clock.instant(), from.name(), "closedOnHisWord", words));
        held.findings.set(at, new SprintFinding(found.id(), found.sourceSeat(), found.sourceKind(), found.text(), found.home(),
            SprintFinding.State.SEEN_LIVE, found.enteredAt(), history));
        if (publishHere) {
            changed(closedOnHisWordMessage(findingId));
        } else {
            save();
        }
        return new Answer(true, "");
    }

    /**
     * His read-in of a findings ledger: the findings of a read ledger enter the sprint, once.
     *
     * @param from   the channel the call arrived on
     * @param sprint the sprint
     * @param read   what {@link LedgerReadIn#read} made of the ledger
     * @return applied, or the reason it was refused
     */
    public synchronized Answer readInFindings(Channel from, String sprint, LedgerReadIn.Result read) {
        return readInFindingsWithin(from, sprint, read, true);
    }

    /** {@link #readInFindings} with the publish left to the caller when {@code publishHere} is false, as {@link #findingSeenLiveWithin}. */
    private Answer readInFindingsWithin(Channel from, String sprint, LedgerReadIn.Result read, boolean publishHere) {
        String refusal = hisCommandOnly("finding_read_in", from);
        if (refusal != null) {
            return new Answer(false, refusal);
        }
        Optional<String> unwritable = cannotBeWritten();
        if (unwritable.isPresent()) {
            return new Answer(false, unwritable.get());
        }
        Sprint held = sprints.get(sprint);
        if (held == null) {
            return new Answer(false, "no sprint " + sprint);
        }
        for (SprintFinding present : held.findings) {
            for (SprintFinding.Row row : present.history()) {
                if (row.what().equals("imported")) {
                    return new Answer(false, "findings of sprint " + sprint + " were already read in; a second read-in is refused");
                }
            }
        }
        Instant now = clock.instant();
        for (LedgerReadIn.Import imported : read.imports()) {
            LedgerReadIn.Row row = imported.row();
            StringBuilder words = new StringBuilder("ledger row ").append(row.id()).append(", ").append(row.stateWord()).append(": imported");
            if (imported.state() == SprintFinding.State.SEEN_LIVE) {
                words.append(", not seen run");
            }
            if (!row.reason().isBlank()) {
                words.append("; reason: ").append(row.reason());
            }
            if (!row.closedByTest().isBlank()) {
                words.append("; closed by: ").append(row.closedByTest());
            }
            held.findings.add(new SprintFinding("f" + (held.findings.size() + 1), row.source().isBlank() ? "ledger" : row.source(), "ledger",
                row.finding(), imported.stage(), imported.state(), now, List.of(new SprintFinding.Row(now, from.name(), "imported", words.toString()))));
        }
        if (!read.imports().isEmpty()) {
            if (publishHere) {
                changed(readInMessage(sprint));
            } else {
                save();
            }
        }
        return new Answer(true, "");
    }

    /** Where the finding with this id sits in the sprint's findings; -1 when the sprint holds none of that id. The caller holds the record's lock. */
    private static int findingIndex(Sprint held, String findingId) {
        for (int at = 0; at < held.findings.size(); at++) {
            if (held.findings.get(at).id().equals(findingId)) {
                return at;
            }
        }
        return -1;
    }

    /** The step a showstopper request is of: the spec, the sprint's plan or the plan of the phase it names, or the checkpoint it names. */
    private static AuditStep showstopperStep(Audit.Gate gate, ShowstopperRequest asked) {
        return switch (gate) {
            case RAW_SPEC -> AuditStep.spec();
            case SPEC_PLAN -> AuditStep.plan(asked.phase());
            case CHECKPOINT -> AuditStep.checkpoint(asked.checkpoint());
        };
    }

    /**
     * The first reason the step cannot carry a showstopper, in this order: the checkpoint no stage carries, the phase the sprint does not hold, no
     * audit run, the step's lock open. Null when none refuses.
     */
    private static String showstopperStepRefusal(Sprint held, AuditStep step) {
        Stage carrier = step.gate() == Audit.Gate.CHECKPOINT ? held.checkpointStage(step.checkpoint()) : null;
        if (step.gate() == Audit.Gate.CHECKPOINT && carrier == null) {
            return "sprint " + held.name() + " has no checkpoint " + step.checkpoint();
        }
        if (step.phase().isPresent() && held.phaseNamed(step.phase().get()).isEmpty()) {
            return "sprint " + held.name() + " has no phase " + step.phase().get();
        }
        if (held.nextRound(step.gate(), step.checkpoint()) == 1) {
            return "a showstopper follows the audits of its step; none was run";
        }
        return held.lockOn(step, held.versionNow(step, carrier)).isEmpty() ? "nothing stops this step" : null;
    }

    /** The first reason the words of a showstopper request are refused: a blank requirement, a watch that is not a readable file. Null when none refuses. */
    private static String showstopperTextRefusal(ShowstopperRequest asked) {
        if (asked.requirement() == null || asked.requirement().isBlank()) {
            return "a showstopper needs its requirement: say what must be decided";
        }
        String watch = asked.watch() == null ? "" : asked.watch();
        boolean readable;
        try {
            readable = !watch.isBlank() && Files.isRegularFile(Path.of(watch)) && Files.isReadable(Path.of(watch));
        } catch (java.nio.file.InvalidPathException notAPath) {
            readable = false;
        }
        return readable ? null : "the watch " + watch + " is not a readable file";
    }

    /**
     * Puts the choices of a showstopper request into {@code into}, the engine's Analyse choice first when no error was found; answers the refusal
     * for a kind that is neither ORDER nor OVERRIDE, or for fewer than two choices counted after Analyse. Null when none refuses.
     */
    private static String showstopperChoices(ShowstopperRequest asked, List<Choice> into) {
        if (asked.noErrorFound()) {
            into.add(new Choice(Showstopper.ANALYSE, Showstopper.ANALYSE_MEANS, Choice.Kind.ORDER));
        }
        for (ChoiceAsked given : asked.choices() == null ? List.<ChoiceAsked>of() : asked.choices()) {
            Choice.Kind kind;
            try {
                kind = Choice.Kind.valueOf(given.kind());
            } catch (IllegalArgumentException | NullPointerException noKind) {
                return "a choice is ORDER or OVERRIDE, not " + given.kind();
            }
            into.add(new Choice(given.label(), given.means(), kind));
        }
        return into.size() < 2 ? "a showstopper needs two choices at least" : null;
    }

    /**
     * His command: overrides the lock of one step of an imported or open sprint, for the version the step would sign or approve now, with his words.
     * Refused, and nothing changes, from any channel but HOST, for an unknown sprint, a found or closed sprint, blank words, a checkpoint no stage
     * of the sprint carries, and a step whose lock is already open. The override is held on the sprint and kept in the file, and the
     * history entry {@code override} is made. It is also what {@link #signOffTyped} makes (how CHAT) where the step's audit has not signed off,
     * and what {@link #importedByOrder} makes (how IMPORT) for a sign-off with no audit file.
     *
     * @param from   the channel the command arrived on
     * @param sprint the name of the sprint
     * @param step   the step to override
     * @param words  the question he confirmed or the words he typed
     * @param how    how he gave it (VIEW, CHAT, IMPORT and so on); null reads as VIEW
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
        String version = held.versionNow(step, carrier);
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
     * His command {@code decide}: answers an open showstopper with one of its choices. An ORDER choice enters a waiting order of the kind DECISION
     * for main, an OVERRIDE choice is his override of the showstopper's step ({@link #override}); then the showstopper is decided and the command
     * is kept once in the history. Refused, and nothing is written, from any channel but HOST, on a record that cannot be written, for an unknown
     * sprint or showstopper, for a showstopper that is not open (decided, or lapsed) and for a choice out of range.
     *
     * @param from       the channel the command arrived on
     * @param sprint     the name of the sprint
     * @param showstopper the id of the showstopper, such as x1
     * @param choice     the index of the choice he took
     * @return applied, or the reason it was refused
     */
    public synchronized Answer decide(Channel from, String sprint, String showstopper, int choice) {
        String refusal = hisCommandOnly("decide", from);
        if (refusal != null) {
            return new Answer(false, refusal);
        }
        Optional<String> unwritable = cannotBeWritten();
        if (unwritable.isPresent()) {
            return new Answer(false, unwritable.get());
        }
        Sprint held = sprints.get(sprint);
        if (held == null) {
            return new Answer(false, "no sprint " + sprint);
        }
        Showstopper asked = held.showstoppers().stream().filter(raised -> raised.id().equals(showstopper)).findFirst().orElse(null);
        if (asked == null) {
            return new Answer(false, "no showstopper " + showstopper + " in sprint " + sprint);
        }
        if (!held.openShowstoppers().contains(asked)) {
            return new Answer(false, "showstopper " + showstopper + " is not open");
        }
        int choices = asked.choices().size();
        if (choice < 0 || choice >= choices) {
            return new Answer(false, "no choice " + choice + ": the showstopper has " + choices + " choices (0 to " + (choices - 1) + ")");
        }
        Choice chosen = asked.choices().get(choice);
        Instant now = clock.instant();
        String orderId = "";
        String published;
        if (chosen.kind() == Choice.Kind.ORDER) {
            Order given = Order.waiting(orders.nextOrderId(), Order.Kind.DECISION, held.orderSubjectOf(asked, choice), ReleaseOrder.How.VIEW, now);
            orders.add(given);
            orderId = given.id();
            published = "order " + orderId + " given";
        } else {
            Answer overridden = override(from, sprint, asked.step(), chosen.means(), ReleaseOrder.How.VIEW);
            if (!overridden.applied()) {
                return overridden;
            }
            published = "showstopper " + showstopper + " of sprint " + sprint + " decided";
        }
        held.decide(showstopper, choice, now, orderId);
        save();
        recorded("decide", PlanLedger.JSON.createObjectNode().put("sprint", sprint).put("showstopper", showstopper).put("choice", choice).put("order", orderId), from);
        publish(published);
        return new Answer(true, "");
    }

    /**
     * An agent takes out of the record a sprint that was only entered by {@code found} and whose plan says it is finished (the {@code project}
     * tool's action {@code sprint_retire}). Refused, with nothing changed and nothing saved, for a sprint the record does not hold, blank
     * evidence, a sprint that was not only found, a marked stage, a plan hanging under a stage that is not closed, an order that waits or is in
     * work about the sprint, an imported sign-off or a signed document step. Otherwise the sprint and the plans attached to its stages are taken
     * out, the record is saved, and one history entry {@code sprint_retire} holds the sprint exactly as the record file stores it, so that one
     * commit of the file reverts it. {@code verified} in that entry says whether the evidence, whitespace folded, stands in a document of the sprint.
     *
     * @param sprintName the sprint to take out
     * @param evidence   the sprint plan's own finished status line, word for word
     * @return applied; else refused with the reason
     */
    public synchronized Answer retireSprint(String sprintName, String evidence) {
        Sprint held = sprints.get(sprintName);
        if (held == null) {
            return new Answer(false, "the record holds no sprint " + sprintName);
        }
        if (evidence == null || evidence.isBlank()) {
            return new Answer(false, "sprint_retire needs the evidence: the sprint plan's own finished status line, word for word");
        }
        Optional<String> notRetirable = whyNotRetirable(held);
        if (notRetirable.isPresent()) {
            return new Answer(false, notRetirable.get());
        }
        ObjectNode removed = PlanLedger.JSON.createObjectNode();
        PlanRecordFile.storeSprint(this, held, removed);
        boolean verified = standsInADocumentOf(held, evidence);
        sprints.remove(sprintName);
        attachments.values().removeIf(attached -> attached.sprint().equals(sprintName));
        save();
        recorded("sprint_retire", retireArguments(sprintName, evidence, verified, removed), Channel.BRAIN);
        publish("sprint " + sprintName + " retired");
        return new Answer(true, "");
    }

    private static ObjectNode retireArguments(String sprintName, String evidence, boolean verified, ObjectNode removed) {
        ObjectNode arguments = PlanLedger.JSON.createObjectNode().put("sprint", sprintName).put("evidence", evidence).put("verified", verified);
        arguments.set("removed", removed);
        return arguments;
    }

    /** Why a sprint may not be retired: it was not only found, a stage is marked, a plan under a stage is open, an order is about it, or a sign-off exists. */
    private Optional<String> whyNotRetirable(Sprint held) {
        String name = held.name();
        if (held.standing() != Sprint.Standing.FOUND) {
            return Optional.of("sprint " + name + " was not only entered by sprint_found (its standing is " + lower(held.standing()) + ")");
        }
        for (Stage stage : held.stages()) {
            if (stage.toDo().marked()) {
                return Optional.of("stage " + stage.id() + " of sprint " + name + " is marked");
            }
        }
        Set<PlanId> closedPlans = ledger.view().stream().filter(PlanLedger.PlanView::closed).map(PlanLedger.PlanView::id).collect(Collectors.toSet());
        for (Stage stage : held.stages()) {
            for (PlanId plan : plansUnder(name, stage.id())) {
                if (!closedPlans.contains(plan)) {
                    return Optional.of("an open plan " + plan.value() + " hangs under stage " + stage.id() + " of sprint " + name);
                }
            }
        }
        for (Order order : orders.all()) {
            boolean aboutIt = name.equals(order.subject()) || order.release() != null && name.equals(order.release().sprint());
            if (aboutIt && (order.state() == Order.State.WAITING || order.state() == Order.State.OPEN)) {
                return Optional.of("order " + order.id() + " about sprint " + name + " waits or is in work");
            }
        }
        if (!held.importedSignOffs().isEmpty()) {
            return Optional.of("sprint " + name + " holds an imported sign-off");
        }
        for (DocumentStep step : DocumentStep.values()) {
            if (held.documentStep(step).signed() != null) {
                return Optional.of("sprint " + name + " holds a signed document step (" + step + ") and its sign-off");
            }
        }
        return Optional.empty();
    }

    /** Whether the evidence, with its whitespace folded, stands in a readable document of the sprint (its raw, brainstorm, spec, plan or design file). */
    private static boolean standsInADocumentOf(Sprint held, String evidence) {
        String wanted = foldedWhitespace(evidence);
        Documents documents = held.documents();
        for (String document : List.of(documents.raw(), documents.brainstorm(), documents.spec(), documents.plan(), documents.design())) {
            if (!document.isEmpty() && textOf(document).map(text -> foldedWhitespace(text).contains(wanted)).orElse(false)) {
                return true;
            }
        }
        return false;
    }

    /** The text of a document, or nothing when it cannot be read: a document that cannot be read cannot vouch for the evidence. */
    private static Optional<String> textOf(String document) {
        try {
            return Optional.of(Files.readString(Path.of(document)));
        } catch (IOException | RuntimeException unreadable) {
            return Optional.empty();
        }
    }

    private static String foldedWhitespace(String text) {
        return text.replaceAll("\\s+", " ").trim();
    }

    /**
     * The raw-document additions after the spec's sign-off, as the record holds them (see {@link #refreshRawAdditions()}): the dated headings
     * {@code ### yyyy-mm-dd, title} under the first {@code ## Appendix B} heading of the raw document, outside fenced code, dated later than the
     * calendar day the spec was signed (in the record's clock zone). 0 when the sprint has no raw path, the raw file could not be read, the spec is
     * not signed, there is no Appendix B heading, or the count was never written. The count is written by found and by the REFRESH order, and no reader refreshes it. Opens no file.
     */
    public int rawAdditions(Sprint sprint) {
        return sprint.additions();
    }

    /**
     * Counts the additions of one sprint from its raw document: the day is the record's Signed time of the spec step when there is one, else the
     * day the sprint holds in {@code specSignedOn}. The only code that opens a raw document for additions; it runs only through refreshRawAdditions, which found and the REFRESH order call.
     */
    private int countRawAdditions(Sprint sprint) {
        String raw = sprint.documents().raw();
        DocumentStepEntry.Signed signed = sprint.documentStep(DocumentStep.SPEC).signed();
        if (raw == null || raw.isBlank()) {
            return 0;
        }
        Optional<java.time.LocalDate> signDayFound = signed != null
            ? Optional.of(signed.at().atZone(clock.getZone()).toLocalDate())
            : sprint.specSignedOn();
        if (signDayFound.isEmpty()) {
            return 0;
        }
        byte[] bytes = bytesOf(raw);
        if (bytes == null) {
            return 0;
        }
        java.time.LocalDate signDay = signDayFound.get();
        int count = 0;
        boolean inAppendix = false;
        boolean fenced = false;
        for (String line : new String(bytes, java.nio.charset.StandardCharsets.UTF_8).split("\\R")) {
            if (!inAppendix) {
                inAppendix = line.startsWith("## Appendix B");
                continue;
            }
            if (line.strip().startsWith("```")) {
                fenced = !fenced;
                continue;
            }
            if (fenced || !line.matches("### \\d{4}-\\d{2}-\\d{2}, .*")) {
                continue;
            }
            try {
                if (java.time.LocalDate.parse(line.substring(4, 14)).isAfter(signDay)) {
                    count++;
                }
            } catch (java.time.DateTimeException notADate) {
                // not a date: not an addition
            }
        }
        return count;
    }

    /**
     * Counts the raw-document additions of every sprint of the record and holds each count in the sprint, so that a snapshot reads the count
     * from the record and opens no document. Called by found and by the REFRESH order only; no reader calls it.
     */
    private synchronized void refreshRawAdditions() {
        for (Sprint sprint : sprints.values()) {
            sprint.holdAdditions(countRawAdditions(sprint));
        }
    }

    /**
     * The sign-off day the status line of the spec document at {@code spec} names, read once when a sprint is found (the one place the prose of a
     * spec is read) and held by the sprint as its {@code specSignedOn}; empty when the path is blank, the file cannot be read, or no status line names a day.
     */
    private static Optional<java.time.LocalDate> specStatusSignOffDay(String spec) {
        if (spec == null || spec.isBlank()) {
            return Optional.empty();
        }
        byte[] bytes = bytesOf(spec);
        if (bytes == null) {
            return Optional.empty();
        }
        // the word "signed" not directly after "not ", and a date inside the 40 characters that follow it (the date takes 10 of them)
        java.util.regex.Pattern status = java.util.regex.Pattern.compile("(?i)(?<!not )\\bsigned.{0,30}?(\\d{4}-\\d{2}-\\d{2})");
        String[] lines = new String(bytes, java.nio.charset.StandardCharsets.UTF_8).split("\\R");
        for (String line : java.util.Arrays.copyOf(lines, Math.min(lines.length, 5))) {
            java.util.regex.Matcher found = status.matcher(line);
            if (found.find()) {
                try {
                    return Optional.of(java.time.LocalDate.parse(found.group(1)));
                } catch (java.time.DateTimeException notADate) {
                    // not a date: not a sign-off day
                }
            }
        }
        return Optional.empty();
    }

    /**
     * His sign-off of a document step typed in the chat, entered by main (28i R1.3 S4 D5 (c)): appends the entry with the way CHAT, his words
     * VERBATIM, the date from the clock, the document's path, the SHA-256 of its bytes now and the commit that holds it, and the step is DONE.
     * Nothing else is looked up and nothing is checked: no transcript, no certificate, no second channel. Where the step's audit has not signed
     * off, his chat sign-off is the override: the audit is marked skipped by {@link #override} with the how CHAT, his same words and the same
     * date, and then the sign-off goes through; where it has signed off, no override is made. Refused, and nothing changes, for blank words, an
     * unknown sprint and a step with no readable document. Who may call it is the tool's rule (main only): the record holds no caller.
     *
     * @param sprint the name of the sprint
     * @param phase  the document step he signed off
     * @param words  his words, kept as typed
     * @return applied, or the reason it was refused
     */
    public synchronized Answer signOffTyped(String sprint, DocumentStep phase, String words) {
        if (words == null || words.isBlank()) {
            return new Answer(false, "sign_off_typed needs his words, verbatim; the words are blank and nothing was signed");
        }
        Sprint held = sprints.get(sprint);
        if (held == null) {
            return new Answer(false, "no sprint " + sprint);
        }
        String document = held.documentStep(phase).document();
        Answer signed = signedOff(held, phase, document, SignOffEntry.Way.CHAT, words, clock.instant(), null,
            (audit, sha256) -> held.lockOn(audit, sha256).isPresent() ? override(Channel.HOST, sprint, audit, words, ReleaseOrder.How.CHAT)
                : new Answer(true, ""));
        if (!signed.applied()) {
            return signed;
        }
        ObjectNode arguments = PlanLedger.JSON.createObjectNode().put("sprint", sprint).put("documentStep", phase.name())
            .put("document", document).put("contentSha256", latestEntry(held, phase).sha256()).put("way", SignOffEntry.Way.CHAT.name()).put("words", words);
        save();
        recorded("sign_off", arguments, Channel.HOST);
        publish("documentStep " + phase + " of sprint " + sprint + " signed off in the chat");
        return new Answer(true, "");
    }

    /**
     * Holds the two files of a found sprint's findings ledger for the Import by order, which reads them in when it takes the sprint open.
     *
     * @param sprint      the name of the sprint
     * @param ledgerPath  the absolute path of the findings ledger
     * @param stagesPath  the absolute path of the stages file that gives each home text its stage id
     * @return applied, or the sentence that tells why it was refused
     */
    public synchronized Answer holdFindingsOf(String sprint, String ledgerPath, String stagesPath) {
        Sprint held = sprints.get(sprint);
        if (held == null) {
            return new Answer(false, "no sprint " + sprint);
        }
        if (held.standing != Sprint.Standing.FOUND) {
            return new Answer(false, "holdFindingsOf: sprint " + sprint + " is " + lower(held.standing)
                + "; only a FOUND sprint holds the files of its findings for the Import order to read in");
        }
        held.findingsLedger = ledgerPath == null ? "" : ledgerPath;
        held.findingsStages = stagesPath == null ? "" : stagesPath;
        return new Answer(true, "");
    }

    /**
     * Reads in the findings of the ledger the found sprint was given ({@link #holdFindingsOf}), once, as his {@code finding_read_in} would:
     * the ledger and its stages file are read, and the open findings enter the sprint under the stage of their home. A file that cannot be read
     * does not refuse the Import: its path is added to the sprint's unread documents. The held paths are dropped afterwards. The caller holds the
     * record's lock and saves.
     *
     * @param held   the sprint the Import has just taken open
     * @param sprint the name of the sprint
     * @return applied, or the refusal of the read-in
     */
    private Answer readHeldFindings(Sprint held, String sprint) {
        String ledgerPath = held.findingsLedger;
        String stagesPath = held.findingsStages;
        held.findingsLedger = "";
        held.findingsStages = "";
        if (ledgerPath.isEmpty() && stagesPath.isEmpty()) {
            return new Answer(true, "");
        }
        List<String> unread = new ArrayList<>(held.unread());
        String ledgerText = textOrUnread(ledgerPath, unread);
        String stagesText = textOrUnread(stagesPath, unread);
        held.holdUnread(unread);
        if (ledgerText == null || stagesText == null) {
            return new Answer(true, "");
        }
        return readInFindingsWithin(Channel.HOST, sprint, LedgerReadIn.read(ledgerText, LedgerReadIn.stagesFrom(stagesText), id -> held.stage(id).isPresent()),
            false);
    }

    /** The text of a file, or null when the path is empty or the file cannot be read; an unreadable path is added to {@code unread}. */
    private static String textOrUnread(String path, List<String> unread) {
        if (path.isEmpty()) {
            return null;
        }
        try {
            return Files.readString(Path.of(path), java.nio.charset.StandardCharsets.UTF_8);
        } catch (java.io.IOException | RuntimeException unreadable) {
            if (!unread.contains(path)) {
                unread.add(path);
            }
            return null;
        }
    }

    /**
     * The Import by order (28i R1.3 S4 D5 (d) and (f)): while his Import order is in work, a FOUND sprint becomes OPEN in one go, with no
     * {@code import_sprint}. The sprint is made IMPORTED and signed as {@link Sprint#signedImport} does, so every audit
     * file counts; and each imported sign-off becomes an ENTRY of its document step with the way {@link SignOffEntry.Way#FILE}: the date of the
     * line (the day of the clock when the line has none), the line's words, the document path of the step (the line's own file when the step has
     * no document), the SHA-256 of that document's bytes now (the line file's sha when it cannot be read) and the commit {@link #commitHolding} reads.
     * Where a line quotes none of his words, the words are the text {@code signed off, as the document says (<file name>)}. For each sign-off of the
     * SPEC or PLAN step whose audit has NO audit among the sprint's audits, the audit step is marked skipped by {@link #override} with the how
     * {@link ReleaseOrder.How#IMPORT} and the words {@code by his sign-off of <date>}; a step that has an audit file is never overridden, its file
     * stands as the audit. Records the history entry {@code import_by_order} once. Refused, and nothing changes, when no order of the kind IMPORT is
     * in work, for an unknown sprint, for a sprint that is not FOUND and for a sign-off line whose date is not an ISO date.
     *
     * @param sprint the name of the sprint
     * @return applied, or the sentence that tells why it was refused
     */
    public synchronized Answer importedByOrder(String sprint) {
        if (orders().stream().noneMatch(order -> order.kind() == Order.Kind.IMPORT && order.inWork())) {
            return new Answer(false, "import_by_order: no Import order is in work; a found sprint is taken open only while the Import order he gave "
                + "is in work, otherwise it stays found until his import_sprint");
        }
        Sprint held = sprints.get(sprint);
        if (held == null) {
            return new Answer(false, "no sprint " + sprint);
        }
        if (held.standing != Sprint.Standing.FOUND) {
            return new Answer(false, "import_by_order: sprint " + sprint + " is " + lower(held.standing) + "; only a FOUND sprint is imported by the order");
        }
        Instant now = clock.instant();
        String today = java.time.LocalDate.ofInstant(now, java.time.ZoneOffset.UTC).toString();
        Map<ImportedSignOff, Instant> moments = new java.util.LinkedHashMap<>();
        for (ImportedSignOff signOff : held.importedSignOffs()) {
            if (signOff.date().isBlank()) {
                moments.put(signOff, now);
                continue;
            }
            try {
                moments.put(signOff, java.time.LocalDate.parse(signOff.date()).atStartOfDay(java.time.ZoneOffset.UTC).toInstant());
            } catch (java.time.DateTimeException notADate) {
                return new Answer(false, "import_by_order: the sign-off line of " + signOff.file() + " has the date " + signOff.date() + ", which is not an ISO date");
            }
        }
        Answer moved = held.imported();
        if (!moved.applied()) {
            return moved;
        }
        Answer signed = held.signedImport(now);
        if (!signed.applied()) {
            return signed;
        }
        for (Map.Entry<ImportedSignOff, Instant> line : moments.entrySet()) {
            ImportedSignOff signOff = line.getKey();
            DocumentStep step = signOff.step();
            String date = signOff.date().isBlank() ? today : signOff.date();
            String document = held.documentStep(step).document().isEmpty() ? signOff.file() : held.documentStep(step).document();
            String words = signOff.words().isBlank() ? "signed off, as the document says (" + Path.of(signOff.file()).getFileName() + ")" : signOff.words();
            Answer entered = signedOff(held, step, document, SignOffEntry.Way.FILE, words, line.getValue(), signOff.fileSha(),
                (audit, sha256) -> held.auditFor(audit.gate(), audit.checkpoint()).isEmpty()
                    ? override(Channel.HOST, sprint, audit, "by his sign-off of " + date, ReleaseOrder.How.IMPORT) : new Answer(true, ""));
            if (!entered.applied()) {
                return entered;
            }
        }
        Answer readIn = readHeldFindings(held, sprint);
        if (!readIn.applied()) {
            return readIn;
        }
        save();
        recorded("import_by_order", PlanLedger.JSON.createObjectNode().put("sprint", sprint), Channel.HOST);
        publish("sprint " + sprint + " imported by his Import order");
        return new Answer(true, "");
    }

    /**
     * Whether a spec document changed after the sign-off entry that governs it (28i R1.3 S4 D6 and D5 (e)): the SHA-256 of the document now is
     * compared with the entry's SHA-256, after the lines of the document that carry the entry's own words are removed, so the sign-off line that
     * whoever wrote the entry put into the spec is no change. Where the entry's words are empty (his click) nothing is removed. Answers false where
     * nothing can be compared: the entry holds no SHA-256 or the document cannot be read.
     *
     * @param documentPath the path of the spec document as it stands now
     * @param entry        the sign-off entry that governs the spec
     * @return true when the document, without the lines of the entry's own words, is not the version the entry hashed
     */
    static boolean specChangedAfterSignOff(String documentPath, SignOffEntry entry) {
        if (entry.sha256() == null || entry.sha256().isEmpty()) {
            return false;
        }
        byte[] content;
        try {
            content = Files.readAllBytes(Path.of(documentPath));
        } catch (java.io.IOException | RuntimeException unreadable) {
            return false;
        }
        return !PlanRecordFile.sha256Hex(withoutLinesOf(entry.words(), content)).equals(entry.sha256());
    }

    /**
     * The one hash rule of every sign-off way: the document as the SHA-256 of the entry takes it, without its own sign-off line. The lines that
     * contain the words (stripped) are removed; nothing is removed when the words are empty (his click), and the bytes come back as they are.
     *
     * @param words   the words of the sign-off entry, or null or empty for his click
     * @param content the bytes of the document
     * @return the document's bytes without the lines of the words, the same bytes when no words are given
     */
    static byte[] withoutLinesOf(String words, byte[] content) {
        String line = words == null ? "" : words.strip();
        if (line.isEmpty()) {
            return content;
        }
        String text = new String(content, java.nio.charset.StandardCharsets.UTF_8);
        String kept = java.util.Arrays.stream(text.split("\n", -1)).filter(each -> !each.contains(line)).collect(java.util.stream.Collectors.joining("\n"));
        return kept.getBytes(java.nio.charset.StandardCharsets.UTF_8);
    }
}
