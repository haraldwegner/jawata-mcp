package org.jawata.mcp.engine;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * What a host's settings screen may ask the engine about seats (Sprint 28k, Amendment 3, D15). It lists the seats with their on or off, brain
 * and place in the workflow as the engine would use them, and it checks a change the person is about to make. It writes nothing, seat files
 * least of all: a host stores the three settings named in {@link SettingKeys} itself. It is not a published tool, so no agent can reach it.
 */
public interface SeatSettings {

    /**
     * One seat as the engine would use it now.
     *
     * @param name        the seat's name
     * @param command     the word a person types for it, without the slash, when it has one
     * @param purpose     what the seat is for, in the seat file's own words; empty when the file declares none
     * @param on          whether the seat can be offered and hired
     * @param brain       the brain a hire of it starts
     * @param model       the model asked of that brain, when one is named
     * @param parent      the seat that hires it, or none for main
     * @param role        lead, worker or reviewer
     * @param escalatesTo where a task it could not do goes next, when anywhere
     * @param when        when the seat is meant to be used, in the seat file's own words; empty when the file declares none
     * @param customised  whether the person switched it off or gave it a brain: what a screen's Reset takes back
     * @param placed      whether the person gave it a place in the workflow: what a screen's Back to default takes back
     * @param acceptsUncontainedWrites whether the seat's file accepts a brain whose writes are held only by an instruction to the model;
     *                    the seat file's own word, read when a brain is picked per run; a stored choice of such a brain is taken as the consent (28h z56)
     * @param editsFiles  whether the seat's effective tool list holds one of the program's own file editors: a screen warns that a brain whose
     *                    writes only an instruction holds cannot be kept from writing, on a seat for which this is false, and offers the brain all the same
     * @param about       the short explanation of the seat for the person, from the seat file's about line, unquoted; empty when the file has none;
     *                    it decides nothing
     * @param tools       the seat file's tools list as written, categories not expanded; immutable
     * @param writeWarning the sentence a screen shows when the seat must not write ({@code editsFiles} is false) and the brain it is given, the stored
     *                    one when the person gave it one, holds its writes back by nothing but an instruction; null when there is nothing to warn of.
     *                    A warning only: it never stops a brain from being stored or a seat from being hired (28h-bugfixes 2d, C27-51)
     * @param refusal     what a hire of the seat on its brain would refuse (the table's state REFUSED and the hire's own sentence), so a screen can show it;
     *                    empty when the seat has no brain a hire can start, or the hire would not refuse it
     */
    record Seat(String name, Optional<String> command, String purpose, boolean on, String brain, Optional<String> model, Optional<String> parent,
        String role, Optional<String> escalatesTo, String when, boolean customised, boolean placed, boolean acceptsUncontainedWrites, boolean editsFiles, String about, List<String> tools, String writeWarning, Optional<Refusal> refusal) {

        /** The list is copied, so a seat is not changed by whoever built it. */
        public Seat {
            tools = List.copyOf(tools);
        }

        public Seat(String name, Optional<String> command, String purpose, boolean on, String brain, Optional<String> model, Optional<String> parent, String role, Optional<String> escalatesTo, String when, boolean customised, boolean placed, boolean acceptsUncontainedWrites, boolean editsFiles, String about, List<String> tools) {
            this(name, command, purpose, on, brain, model, parent, role, escalatesTo, when, customised, placed, acceptsUncontainedWrites, editsFiles, about, tools, null);
        }

        public Seat(String name, Optional<String> command, String purpose, boolean on, String brain, Optional<String> model, Optional<String> parent, String role, Optional<String> escalatesTo, String when, boolean customised, boolean placed, boolean acceptsUncontainedWrites, boolean editsFiles, String about, List<String> tools, String writeWarning) {
            this(name, command, purpose, on, brain, model, parent, role, escalatesTo, when, customised, placed, acceptsUncontainedWrites, editsFiles, about, tools, writeWarning, Optional.empty());
        }
    }

    /**
     * What a hire of a seat on its brain refuses, as the engine's one table of programs by roles answers it. Plain strings, so this interface
     * names nothing of the engine's execution.
     *
     * @param state    the name of the table's state, {@code REFUSED}
     * @param sentence the sentence the hire's own refusal throws
     */
    record Refusal(String state, String sentence) {
    }

    /**
     * The seats and what could not be used.
     *
     * @param seats  every seat that could be read, sorted by name
     * @param errors   one line for each seat file or stored setting the engine could not use, each naming what it refused
     * @param refusals the rules the workflow broke; the engine then uses its default tree in place of the stored one
     */
    record View(List<Seat> seats, List<String> errors, List<String> refusals) {

        /** The lists are copied, so a view is not changed by whoever built it. */
        public View {
            seats = List.copyOf(seats);
            errors = List.copyOf(errors);
            refusals = List.copyOf(refusals);
        }
    }

    /**
     * One change a settings screen makes to one seat, held until the screen's Apply.
     *
     * @param kind        what is changed
     * @param on          for {@link Kind#SWITCH}: on or off
     * @param brain       for {@link Kind#BRAIN}: the brain's name
     * @param model       for {@link Kind#BRAIN}: the model, or null for the brain's own default
     * @param parent      for {@link Kind#PLACE}: the seat that hires it
     * @param role        for {@link Kind#PLACE}: lead, worker or reviewer
     * @param escalatesTo for {@link Kind#PLACE}: where a task it could not do goes next, or null
     */
    record Change(Kind kind, boolean on, String brain, String model, String parent, String role, String escalatesTo) {

        /** What a change does to a seat. */
        public enum Kind {
            /** Switches it on or off. */
            SWITCH,
            /** Gives it a brain, and optionally a model. */
            BRAIN,
            /** Takes back its switch and its brain, so the shipped seat applies. */
            RESET,
            /** Gives it a place in the workflow. */
            PLACE,
            /** Takes back its place, so the default tree applies. */
            DEFAULT_PLACE
        }

        /** A change names what it does. */
        public Change {
            if (kind == null) {
                throw new IllegalArgumentException("A change says what it does.");
            }
        }

        /** Switches the seat on or off. */
        public static Change switched(boolean on) {
            return new Change(Kind.SWITCH, on, null, null, null, null, null);
        }

        /** Gives the seat this brain and model; a null model is the brain's own default. */
        public static Change brain(String brain, String model) {
            return new Change(Kind.BRAIN, true, brain, model, null, null, null);
        }

        /** Takes back the seat's switch and brain. */
        public static Change reset() {
            return new Change(Kind.RESET, true, null, null, null, null, null);
        }

        /** Gives the seat this place in the workflow; a null {@code escalatesTo} sends its failures nowhere. */
        public static Change place(String parent, String role, String escalatesTo) {
            return new Change(Kind.PLACE, true, null, null, parent, role, escalatesTo);
        }

        /** Takes back the seat's place in the workflow. */
        public static Change defaultPlace() {
            return new Change(Kind.DEFAULT_PLACE, true, null, null, null, null, null);
        }
    }

    /**
     * The three settings after one change, and whether the engine would take them.
     *
     * @param values  the three settings by key, with the change made
     * @param refusal the engine's refusal in words; when present, the values must not be held
     */
    record Edited(Map<String, String> values, Optional<String> refusal) {

        /** The values are copied, so an answer is not changed by whoever built it. */
        public Edited {
            values = Map.copyOf(values);
        }
    }

    /**
     * Makes one change to one seat in these values and asks whether the engine would take the result. Only the seat's own entry is touched:
     * every other entry stays as it is written, so an entry the engine cannot read is not lost by a change to another seat, and the refusal
     * names it.
     *
     * @param held   the values a screen holds, by key; a key left out is the stored value
     * @param seat   the seat changed
     * @param change the change
     * @return the three settings with the change made, and the engine's refusal of them if it would refuse
     * @throws IllegalArgumentException when the seat is blank, or a brain change names no brain, or a place no parent or role
     */
    Edited edit(Map<String, String> held, String seat, Change change);

    /** The seats as the engine would use them with the settings stored now. */
    default View seats() {
        return seats(Map.of());
    }

    /**
     * The seats as the engine would use them with these values in place of the stored ones: what a settings screen shows while a change is
     * held for its Apply.
     *
     * @param proposed the values of {@link SettingKeys#SEATS_OFF}, {@link SettingKeys#SEATS_BRAINS} and {@link SettingKeys#SEATS_WORKFLOW} by key;
     *                 a key left out keeps its stored value
     * @return the seats and what could not be used
     */
    View seats(Map<String, String> proposed);

    /**
     * One agent program as this machine has it now.
     *
     * @param id                      the brain's name, as a seat names it
     * @param label                   the name a person reads
     * @param installed               whether the program answered
     * @param login                   {@code loggedIn}, {@code notLoggedIn} or {@code unknown}
     * @param reason                  its own words when it is not logged in or not installed, or why the check could not answer
     * @param loginCommand            what to type in a terminal to log in
     * @param models                  the models it names for itself; absent where it names none
     * @param hirable                 whether a hire can start it
     * @param takesModel              whether a hire passes it a model
     * @param writesHeldByInstruction whether its writes are held only by an instruction to the model
     */
    record Brain(String id, String label, boolean installed, String login, Optional<String> reason, String loginCommand, Optional<List<String>> models,
        boolean hirable, boolean takesModel, boolean writesHeldByInstruction) {
    }

    /**
     * What one test run through a brain showed.
     *
     * @param brain        the brain
     * @param ok           whether it answered
     * @param answer       what it answered
     * @param modelsUsed   the models the run reported using, most expensive first
     * @param costUsd      the cost it reported, where it reports one
     * @param seconds      how long the run took
     * @param error        its own words when the run failed
     * @param loginCommand what to type in a terminal to log in
     */
    record Probe(String brain, boolean ok, Optional<String> answer, List<String> modelsUsed, Optional<Double> costUsd, double seconds, Optional<String> error,
        String loginCommand) {
    }

    /**
     * Every agent program a seat could be given, asked of the programs on this machine now. Starts a short program per brain, so a screen asks
     * it off its interface thread.
     *
     * @return the brains
     */
    List<Brain> brains();

    /**
     * A one-word run through a brain, so a screen keeps a choice only if it answers. It costs a real run (Claude Code: under a cent) and can
     * take up to two minutes; a brain or model the engine does not know is refused with an {@link IllegalArgumentException} saying which.
     *
     * @param brain the brain's name
     * @param model the model to ask for, or null for the brain's own default
     * @return what the run showed
     */
    Probe probe(String brain, String model);

    /**
     * A brain the chat could run on (Sprint 28k, Amendment 3, Stage 25m): one the engine's brain registry names, which can be started, or one
     * whose ACP adapter is not on this machine, which says how to get it.
     *
     * @param id      the brain's name, as a seat names it
     * @param label   the name a person reads
     * @param ready   whether the registry names a program for it, so a conversation can run on it
     * @param install the command that installs its adapter, when it is not ready; empty when it is
     */
    record ConversationBrain(String id, String label, boolean ready, Optional<String> install) {
    }

    /**
     * The brains the chat could run on: those the brain registry names, then those whose adapter is missing, each named once.
     *
     * @return the brains
     */
    List<ConversationBrain> conversationBrains();

    /**
     * The models a conversation brain's own session offers, as the brain names them. The first ask opens a session of the brain's adapter
     * and ends it; the answer is kept, so later asks start nothing. A screen asks off its interface thread, and only when the person opens the
     * choice, so reading a page starts no program.
     *
     * @param brain the brain's name, one the registry names
     * @return the models' names, empty when the brain offers no choice of model; the brain's own default is left out, since a screen offers it
     *         first as "its default model"
     * @throws IllegalArgumentException when the registry names no program for the brain
     * @throws java.io.UncheckedIOException when its adapter could not be started
     */
    List<String> conversationModels(String brain);

    /**
     * The value a brain's command line takes for a model its session offers under {@code model} (28h D57 (c)): a seat stores the name a Brain
     * list shows ("Haiku 5.5"), and Claude's command line takes only the session's value ("haiku"). A model no kept catalogue holds is answered
     * as it is.
     *
     * @param brain the brain's name
     * @param model the model's name or value, or null
     * @return the value for the command line, or {@code model} when none is known
     */
    default String commandLineModel(String brain, String model) {
        return model;
    }

    /**
     * Whether the engine would accept these values.
     *
     * @param proposed the values of {@link SettingKeys#SEATS_OFF}, {@link SettingKeys#SEATS_BRAINS} and {@link SettingKeys#SEATS_WORKFLOW} by key;
     *                 a key left out keeps its stored value
     * @return the engine's refusal in words, or nothing when the values can be stored
     */
    Optional<String> check(Map<String, String> proposed);

    /**
     * Stores one seat's brain and model in the engine's one choice, after checking both against the brain registry.
     * A wrong brain or model is not stored. The map is the seat, brain and model that were stored, and {@code applies}.
     *
     * @param seat  the seat
     * @param brain the brain
     * @param model the model, or blank when the entry names only the brain
     * @return what was stored
     */
    default Map<String, String> storedSeatChoice(String seat, String brain, String model) {
        throw new UnsupportedOperationException("no seat-choice store is open");
    }

    /**
     * Every stored choice, one row per seat. Empty when nothing is stored. A store that cannot be read is refused.
     *
     * @return the rows, each with seat, brain and model
     */
    default List<Map<String, String>> storedSeatChoices() {
        return List.of();
    }

    /**
     * Replaces every stored choice with these in one write (28h D58 (d)): a hire reads either the old set or the new one. A choice the brain
     * registry refuses leaves that seat's old choice in place; a stored seat that is not listed loses its choice.
     *
     * @param choices one map per seat with seat, brain and, optionally, model
     * @return {@code seats} (every choice stored now), {@code refused} (seat and reason), {@code removed} (seats) and {@code applies}
     */
    default Map<String, Object> replaceStoredSeatChoices(List<Map<String, String>> choices) {
        throw new UnsupportedOperationException("no seat-choice store is open");
    }

    /**
     * Drops one seat's stored choice (28h z173).
     *
     * @param seat the seat
     * @return {@code seat}, {@code removed} (whether one was stored) and {@code applies}
     */
    default Map<String, Object> removeStoredSeatChoice(String seat) {
        throw new UnsupportedOperationException("no seat-choice store is open");
    }

    /** The seats a run of the work hires, in the order they are hired (28hb-135, the list of his order of 2026-12-08). */
    List<String> WORKING_CHAIN = List.of("pm", "chief-engineer", "senior-developer", "developer", "test-manager", "tester", "observer");

    /**
     * What keeps the hire of each seat of {@link #WORKING_CHAIN} from starting (28hb-135): no program stored for it, a program this machine
     * does not list, one not installed, or one not logged in. A seat that is switched off is not hired and is left out. It runs no paid probe:
     * a program that is logged in and still cannot answer is found only when it is hired.
     *
     * @return each seat of the chain that is on, in the chain's order, with what keeps its hire from starting; empty text when nothing does
     */
    default Map<String, String> chainReadiness() {
        java.util.Set<String> on = new java.util.HashSet<>();
        seats().seats().stream().filter(Seat::on).forEach(seat -> on.add(seat.name()));
        Map<String, String> stored = new java.util.HashMap<>();
        storedSeatChoices().forEach(row -> stored.put(row.getOrDefault("seat", ""), row.getOrDefault("brain", "")));
        Map<String, Brain> programs = new java.util.HashMap<>();
        brains().forEach(program -> programs.put(program.id(), program));
        Map<String, String> readiness = new java.util.LinkedHashMap<>();
        for (String seat : WORKING_CHAIN) {
            if (!on.contains(seat)) {
                continue;
            }
            String brain = stored.getOrDefault(seat, "");
            Brain program = programs.get(brain);
            String gap;
            if (brain.isBlank()) {
                gap = "no program is set for it";
            } else if (program == null) {
                gap = "its program '" + brain + "' is not one this machine lists";
            } else if (!program.installed()) {
                gap = program.label() + " is not installed" + program.reason().map(why -> " (" + why + ")").orElse("");
            } else if ("notLoggedIn".equals(program.login())) {
                gap = program.label() + " is not logged in; log in with: " + program.loginCommand();
            } else {
                gap = "";
            }
            readiness.put(seat, gap);
        }
        return readiness;
    }

    /**
     * Times one prompt through a brain's own program, run after run, with no tools, so a lead can learn how fast a model answers without a
     * shell.
     *
     * @param brain       the brain's id
     * @param model       the model as a Brain list shows it; null for the brain's own default
     * @param prompt      the prompt every run is given
     * @param repeat      how many runs, 1 to 20
     * @param keepRunning true to start the program once and time each run from its prompt, each run then carrying the earlier ones; false to
     *                    start a program per run and count its start
     * @return one row per run, in order: run, seconds, secondsToFirstText, answer, outputTokens, thinkingTokens and costUsd, a figure the
     *         brain did not publish being null, and error when the run did not answer
     * @throws IllegalArgumentException when the brain or the model is not known, or repeat is out of range
     */
    java.util.List<java.util.Map<String, Object>> timedProbe(String brain, String model, String prompt, int repeat,
            boolean keepRunning);
}
