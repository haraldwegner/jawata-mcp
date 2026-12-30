package org.jawata.mcp.learn;

import java.time.Instant;

/**
 * One order of the person for work an agent must do (28i R1.1 B2 cut, step E5a): the one envelope every order is kept in, in the one list
 * of the {@link ProjectRecord}, saved with the record. An order to release is this envelope around its {@link ReleaseOrder}, which stays
 * the one place that knows a release order's gate, its published repositories and when it lets a run past.
 *
 * <p>
 * Around a release order the envelope holds two things of its own, the id and when the order was handed to its agent: what the order is
 * about, how and when it was given and how far it has got are read from the release order whenever an envelope is built, so the two cannot
 * disagree.
 *
 * @param id       the order's name in the record: unique in it and never given twice
 * @param kind     what the order is for
 * @param subject  what the order is about; for an order to release the release stage or tag, the empty string when his typed word names none
 * @param how      how the person gave it
 * @param state    how far it has got
 * @param given    when it was given
 * @param handedAt when it was handed to the agent that works it; null while an order for work waits. An order to release he typed is handed
 *                 on by his own message, when it is given; one he gave from the page is open at once and has no hand-on until the engine
 *                 told its agent
 * @param endedAt  when it was done or ended; null while it is not, and for an order to release that was ended and not used, whose end the
 *                 record's history holds
 * @param reason   why an order for work ended without being done: he withdrew it, or the engine restarted while it was in work; the empty
 *                 string otherwise, and for an order to release, whose end the record's history explains
 * @param release  the release order this envelope is around; null for every other kind
 */
public record Order(String id, Kind kind, String subject, ReleaseOrder.How how, State state, Instant given, Instant handedAt, Instant endedAt,
        String reason, ReleaseOrder release) {

    /**
     * What an order is for: a release, or work an agent does for him: the import of the sprints that exist in the plans folder, a start-up
     * document, cutting a sprint into phases, or cutting a start-up document into sprints again.
     */
    public enum Kind {
        /** Release a stage or tag; the one kind that is open from the moment it is given, never waits, and carries a release order. */
        RELEASE,
        /**
         * Import the sprints that exist in the plans folder; it starts the record fresh, so every sprint, plan and order in the record is replaced and a
         * backup copy of the record is kept beside its file (its words say so first). The agent calls the project tool's sprint_found once for each sprint, with its
         * documents, audits and sign-off lines. While an order of this kind is in work, that call takes a found sprint OPEN in the one call,
         * its audits counted and its sign-off lines signed, with no import_sprint by him.
         */
        IMPORT,
        /** Write a start-up document with him and cut it into sprints with sprint_add. */
        STARTUP_DOCUMENT,
        /** Cut a sprint into phases with him: phase_add and stage_place, no stage entered, nothing marked. */
        PHASES,
        /** Carry out his decision on a showstopper as he chose it. */
        DECISION,
        /** Bring the project status up to date from the plans folder, the evidence files and the hires that run. */
        REFRESH,
        /** Set up the project: find out its stack, build and source folders and write jawata-project.md at its root. */
        SETUP,
        /** Cut the start-up document the subject names into sprints again: enter the sprints the record lacks and touch no other sprint. */
        CUT_AGAIN;

        /**
         * The sentence the agent that works an order of this kind is given. The page shows the same sentence as the mouseover of the entry
         * that gives the order, so he reads what a click sends before he clicks.
         *
         * @param subject what the order is about: the release stage or tag, the plans folder, nothing, or the sprint
         * @return the sentence, in which a subject that is given is named
         */
        public String words(String subject) {
            String about = subject == null ? "" : subject;
            return switch (this) {
                case RELEASE -> about.isEmpty() ? "release" : "release " + about;
                case IMPORT -> "Import starts the record fresh: every sprint, plan and order in it is replaced by what the plans folder holds,"
                    + " and a backup copy of the record is kept beside it. "
                    + "Import the existing sprints of this project: list every sprint not marked finished in the plans folder"
                    + (about.isEmpty() ? "" : " " + about) + " that holds a working document (a sprint whose plan or spec has a status line that"
                    + " says finished, closed or complete is marked finished: leave it out), and call the project tool (action sprint_found) once"
                    + " for each sprint, giving its plan as documents.plan so that its stage table is read from it. Pass a sprint's audits and"
                    + " sign-offs when its plan lists them, else its documents only: pass the sign-off lines (documentStep, file, date, words) and the audit"
                    + " files in that same call, and the sprint then stands OPEN. When the sprint's folder holds a findings ledger, pass findings.ledger"
                    + " and findings.stages (the absolute paths of the ledger and of its stages file) in that same call: its open findings are read in"
                    + " with the sprint, with no second command. Name every document you could not read.";
                case STARTUP_DOCUMENT -> "Write a start-up document with me: ask me what the project is to do and which sprints it needs, write the"
                    + " document, then cut it into sprints with the project tool (action sprint_add, startupDocument = the path of the document), one"
                    + " call for each sprint it names.";
                case PHASES -> "Cut sprint " + about + " into phases with me. A phase is a slice of several stages of the sprint. Read the sprint's plan,"
                    + " propose the phases and the stages each one holds, and enter each phase I agree to with the project tool (action phase_add,"
                    + " sprint = " + about + "), and put each stage into its phase with the project tool (action stage_place, sprint = " + about
                    + ", stage, phase). Enter no stage, mark nothing and start no work.";
                case DECISION -> "His decision on a showstopper: " + about
                    + ". Carry it out as he chose it, change nothing he did not choose, and say what you did when it is done.";
                case REFRESH -> "Bring the project status up to date. Read the plans folder " + (about.isEmpty() ? "of this project" : about)
                    + ", the evidence files the open sprints' plans name, and the hires that run (plan_steps action list marks a step inFlight when a hire"
                    + " of its plan runs). For each step whose evidence says it is closed and that the record shows open, make that step's own gate call"
                    + " (plan_steps action list all=true names the tool and its arguments of each pending step). The ledger moves it; never report a step done any"
                    + " other way. A step whose call moves nothing, because you cannot prove its plan is your own chat's, is not moved, and the ledger says nothing of it: ask plan_steps action list again after your call; a step that is still pending after that: name it to me with its plan id"
                    + " and report it as not done. Enter what the plans hold and the record lacks with the project tool (action stage_add, action stage_place and action"
                    + " sprint_deliverables).";
                case SETUP -> "Set up this project: establish what this project is, its stack, its build, its source folders and the command that says"
                    + " it is green, and write jawata-project.md at the project's root"
                    + (about.isEmpty() ? "" : " (the plans folder " + about + ")") + ".";
                case CUT_AGAIN -> "Cut " + (about.isEmpty() ? "the start-up document" : "the start-up document " + about)
                    + " into sprints again with me: read the document, list the sprints it names, and compare them with the sprints the record"
                    + " already holds. Enter each sprint the record lacks with the project tool (action sprint_add, name = the sprint,"
                    + " startupDocument = the path of the document), one call for each; no sprint the record already holds is touched.";
            };
        }

        /**
         * The kind his command names in text.
         *
         * @param name the exact name of a kind
         * @return the kind, or empty when no kind has that name
         */
        public static java.util.Optional<Kind> named(String name) {
            return java.util.Arrays.stream(values()).filter(kind -> kind.name().equals(name)).findFirst();
        }
    }

    /** The reason an order for work carries when the engine found it in work at its start: its work may be done or half done, so it is not handed on again. */
    public static final String RESTARTED = "the engine restarted while it was in work; give it again";

    /** The reason an order carries that he withdrew while it waited. */
    public static final String WITHDRAWN = "withdrawn by him";

    /** The reason an order carries that he withdrew while it was in work: its agent may have done part of it. */
    public static final String WITHDRAWN_IN_WORK = "withdrawn by him while it was in work";

    /**
     * How far an order has got: waiting while it is given and not handed on, open while it is in work, used when its work is done, ended when
     * it was withdrawn, refused or ended otherwise. An order to release is open from the moment it is given and never waits.
     */
    public enum State {
        /** The order is given and not handed on yet. */
        WAITING,
        /** The order is in work. */
        OPEN,
        /** The order's work is done. */
        USED,
        /** The order was withdrawn, refused or ended otherwise. */
        ENDED
    }

    /** An order has an id and a kind; an order to release is kept around its release order and takes everything else from it, and no other kind carries one. */
    public Order {
        if (id == null || id.isBlank()) {
            throw new IllegalArgumentException("an order has an id");
        }
        if (kind == null) {
            throw new IllegalArgumentException("order " + id + " has no kind");
        }
        if ((kind == Kind.RELEASE) != (release != null)) {
            throw new IllegalArgumentException(kind == Kind.RELEASE ? "order " + id + " is an order to release and is kept around its release order"
                : "order " + id + " is no order to release and carries no release order");
        }
        if (release != null) {
            subject = release.releaseStage();
            how = release.how();
            state = release.state().orderState();
            given = release.given();
            endedAt = release.usedAt();
            reason = "";
        } else if (how == null || state == null || given == null) {
            throw new IllegalArgumentException("order " + id + " for work says how and when it was given and how far it has got");
        }
        subject = subject == null ? "" : subject;
        reason = reason == null ? "" : reason;
    }

    /**
     * The envelope of an order to release, as it is at the moment the order is given. How he gave it says whether its agent has been told:
     * his typed word is his own message and so its own hand-on, at the moment it is given; an order he gave from the page is open at once
     * and nobody has told the agent yet, so the engine's hand-on owes main the release word ({@link #needsHandOn}). The envelope is built
     * so in one go: an order from the page is never first written as handed on (28i R1.1 A1, ledger row 28i-R11pm-9).
     *
     * @param id      the order's name in the record
     * @param release the release order it is around
     * @return the order, whose subject, giving and state are those of the release order
     */
    public static Order ofRelease(String id, ReleaseOrder release) {
        Instant byHisOwnMessage = release != null && release.how() == ReleaseOrder.How.TYPED_WORD ? release.given() : null;
        return new Order(id, Kind.RELEASE, null, null, null, null, byHisOwnMessage, null, null, release);
    }

    /**
     * Whether the engine still has to hand this order to an agent: an order for work that waits, or an open order to release he gave from
     * the page and nobody told the agent about.
     *
     * @return true while the hand-on is owed
     */
    public boolean needsHandOn() {
        return state == State.WAITING || (kind == Kind.RELEASE && state == State.OPEN && handedAt == null);
    }

    /**
     * Whether this is an order for work that stands in work: handed to its agent and neither done nor ended. While one does, the engine
     * hands no other order on, so that one order for work is in work at a time.
     *
     * @return true for an order for work in work; false for an order to release, which is worked under its own rules
     */
    public boolean workInProgress() {
        return kind != Kind.RELEASE && state == State.OPEN;
    }

    /**
     * Whether this order is in work, of whatever kind: an order for work that was handed to its agent, or an order to release that is open.
     * While one is, the record is not moved to another plans folder, because its agent works on the record as it is.
     *
     * @return true for an order that is open, an order to release too
     */
    public boolean inWork() {
        return state == State.OPEN;
    }

    /**
     * This order around its release order as that now is, under the same id.
     *
     * @param changed the release order after a change: used, ended, a gate green or red, a repository published
     * @return the order to release with the changed detail
     * @throws IllegalStateException when this is no order to release
     */
    public Order withRelease(ReleaseOrder changed) {
        if (kind != Kind.RELEASE) {
            throw new IllegalStateException("order " + id + " is no order to release");
        }
        return new Order(id, kind, null, null, null, null, handedAt, null, null, changed);
    }

    /**
     * A new order for work: given and not yet handed to an agent.
     *
     * @param id      the order's name in the record
     * @param kind    what the work is; not a release, which is in work from the moment it is given
     * @param subject what the order is about
     * @param how     how he gave it
     * @param given   when he gave it
     * @return the waiting order
     */
    public static Order waiting(String id, Kind kind, String subject, ReleaseOrder.How how, Instant given) {
        return new Order(id, kind, subject, how, State.WAITING, given, null, null, "", null);
    }

    /**
     * What the agent that works this order is told: the sentence of its kind and, for an order for work, how the agent says that the work is
     * done. An order to release has no such ending: it is used when the release is published.
     *
     * @return the words handed on with the order
     */
    public String words() {
        String sentence = kind.words(subject);
        return kind == Kind.RELEASE ? sentence : sentence + " When this is done, call the project tool (action order_done, order = " + id + ").";
    }

    /** What the agent is told for this order, up to the sentence of its words: an order to release says it was given with Release, any other kind says it was given in the Jawata Sprint Dashboard. */
    public String handOnText() {
        return kind == Kind.RELEASE
            ? "[jawata] order " + id + ", given by him with Release… in the Jawata Sprint Dashboard:\n" + words()
            : "[jawata] order " + id + ", given by him in the Jawata Sprint Dashboard:\n" + words();
    }

    /**
     * Why he cannot withdraw this order. He withdraws an order for work while it waits and also while it is in work (decided at checkpoint
     * C-B2-1, ledger row 28i-R11pm-11): one order for work is in work at a time, and an order in work that nobody works any more would
     * otherwise hold every later one back until the engine restarts; he is the one who can tell a dialogue from a stuck order. An order
     * that is done or ended is not withdrawn, and an order to release is not withdrawn here: it moves with its release order.
     *
     * @return empty for an order for work that waits or is in work, else the sentence that refuses the withdrawal
     */
    public java.util.Optional<String> notWithdrawable() {
        if (kind == Kind.RELEASE) {
            return java.util.Optional.of("order " + id + " is an order to release and is not withdrawn here");
        }
        if (state == State.WAITING || state == State.OPEN) {
            return java.util.Optional.empty();
        }
        return java.util.Optional.of("order " + id + " is " + state.name().toLowerCase(java.util.Locale.ROOT)
            + ": an order is withdrawn while it waits or is in work");
    }

    /**
     * This order for work, withdrawn by him: ended, with the reason that says whether it still waited or was in work already.
     *
     * @param at when he withdrew it
     * @return the ended order
     */
    public Order withdrawn(Instant at) {
        return ended(at, state == State.OPEN ? WITHDRAWN_IN_WORK : WITHDRAWN);
    }

    /**
     * Why an agent cannot say that this order is done: an order to release is used by the publishing of the release, and an order for work
     * is ended by its agent only while it is in work.
     *
     * @return empty for an order for work that is in work, else the sentence that refuses
     */
    public java.util.Optional<String> notEndableByAnAgent() {
        if (kind == Kind.RELEASE) {
            return java.util.Optional.of("order " + id + " is an order to release: it is used when the release is published, not by order_done");
        }
        if (state != State.OPEN) {
            return java.util.Optional.of("order " + id + " is " + state.name().toLowerCase(java.util.Locale.ROOT) + ": order_done ends an order that is in work");
        }
        return java.util.Optional.empty();
    }

    /**
     * This order, handed to the agent that works it: an order for work is then in work; an order to release he gave from the page was open
     * already and now says when its agent was told.
     *
     * @param at when it was handed on
     * @return the order after the hand-on
     * @throws IllegalStateException for an order to release that was handed on already, by his own message or by an earlier hand-on
     */
    public Order handedOn(Instant at) {
        if (kind == Kind.RELEASE && handedAt == null) {
            return new Order(id, kind, null, null, null, null, at, null, null, release);
        }
        return moved(State.OPEN, at, null, "");
    }

    /**
     * This order for work, done.
     *
     * @param at when its agent said so
     * @return the used order
     */
    public Order done(Instant at) {
        return moved(State.USED, handedAt, at, "");
    }

    /**
     * This order for work, ended without being done.
     *
     * @param at  when it ended
     * @param why the reason the order keeps
     * @return the ended order
     */
    public Order ended(Instant at, String why) {
        return moved(State.ENDED, handedAt, at, why);
    }

    /**
     * This order as the engine takes it up at its start. An order for work that was in work then is ended with the reason
     * {@link #RESTARTED} and is not handed on again by itself; a waiting order still waits; an order to release is as it was.
     *
     * @param at the engine's start
     * @return the order to keep
     */
    public Order afterARestart(Instant at) {
        return kind != Kind.RELEASE && state == State.OPEN ? ended(at, RESTARTED) : this;
    }

    /** This order for work in another state; an order to release moves with its release order and is refused here. */
    private Order moved(State to, Instant handed, Instant ended, String why) {
        if (kind == Kind.RELEASE) {
            throw new IllegalStateException("order " + id + " is an order to release and moves with its release order");
        }
        return new Order(id, kind, subject, how, to, given, handed, ended, why, null);
    }
}
