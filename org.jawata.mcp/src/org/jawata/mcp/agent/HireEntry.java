package org.jawata.mcp.agent;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalDouble;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * One hire as the host's Agent Control shows it (Sprint 28h, S9, E3): the entry the agent carries in {@code _meta["jawata/hire"]} on the
 * tool call that is the hire. The figures are what the hire's own answer reported and nothing the agent estimated: a cost the brain did
 * not send is absent, never 0, and tokens are 0 only until the hire has answered.
 *
 * @param planId       the hire's identity on the wire: the id of the brain's tool call that is the hire
 * @param seat         the seat that was hired
 * @param brain        the brain the seat's file names, or none when the file could not be read
 * @param model        the model the seat's file names, or none
 * @param state        {@value #RUNNING}, {@value #DONE} or {@value #FAILED}
 * @param elapsedMs    how long the hire has run, or ran
 * @param tokens       what the hire's brain reported spending, 0 until it answered or when it reported none
 * @param costUsd      the dollar cost, only when the brain sent one
 * @param task         the brief the hire was given
 * @param parentPlanId the hire of the seat that hired this one, when that hire is one the agent saw; absent for a root
 * @param brainSessionId the brain's own session id for this hire, from the hire's answer; absent while it runs and for a brain that has none
 * @param verdict      the person's answer to the hire's proposal, {@value #ACCEPTED} or {@value #REJECTED}; absent until the person has answered
 * @param refusal      why the engine refused the hire before any brain started; absent for every other hire
 * @param step         the latest line the running hire wrote about what it is doing, the one that starts STEP: without that mark; absent
 *                     before it wrote one and once it has ended
 * @param workingOn    what the hire works on, in the few words of the agent that hired it (28h-bugfixes D4): the card's "Working on:" while
 *                     it runs and "Did:" once it ended; empty for a hire nobody named a task for, and then absent on the wire
 */
public record HireEntry(String planId, String seat, Optional<String> brain, Optional<String> model, String state, long elapsedMs,
        long tokens, OptionalDouble costUsd, String task, Optional<String> parentPlanId, Optional<String> brainSessionId,
        Optional<String> verdict, int level, int toolSteps, java.util.OptionalLong contextTokens, Optional<String> seatCommand, Optional<String> enginePlan, Optional<String> name, java.util.OptionalInt changedFiles, java.util.Optional<com.fasterxml.jackson.databind.JsonNode> toolUse, Optional<String> refusal, java.util.Optional<String> step, String workingOn,
        Optional<String> ended, Optional<String> engineVersion) {

    /** An entry that does not say which engine version ran it (28h-bugfixes H20 (e)). */
    public HireEntry(String planId, String seat, Optional<String> brain, Optional<String> model, String state, long elapsedMs, long tokens, OptionalDouble costUsd, String task, Optional<String> parentPlanId, Optional<String> brainSessionId, Optional<String> verdict, int level, int toolSteps, java.util.OptionalLong contextTokens, Optional<String> seatCommand, Optional<String> enginePlan, Optional<String> name, java.util.OptionalInt changedFiles, java.util.Optional<com.fasterxml.jackson.databind.JsonNode> toolUse, Optional<String> refusal, java.util.Optional<String> step, String workingOn, Optional<String> ended) {
        this(planId, seat, brain, model, state, elapsedMs, tokens, costUsd, task, parentPlanId, brainSessionId, verdict, level, toolSteps, contextTokens, seatCommand, enginePlan, name, changedFiles, toolUse, refusal, step, workingOn, ended, Optional.empty());
    }

    /** An entry that has not ended in a failure: no reason why (28h-bugfixes H9). */
    public HireEntry(String planId, String seat, Optional<String> brain, Optional<String> model, String state, long elapsedMs, long tokens, OptionalDouble costUsd, String task, Optional<String> parentPlanId, Optional<String> brainSessionId, Optional<String> verdict, int level, int toolSteps, java.util.OptionalLong contextTokens, Optional<String> seatCommand, Optional<String> enginePlan, Optional<String> name, java.util.OptionalInt changedFiles, java.util.Optional<com.fasterxml.jackson.databind.JsonNode> toolUse, Optional<String> refusal, java.util.Optional<String> step, String workingOn) {
        this(planId, seat, brain, model, state, elapsedMs, tokens, costUsd, task, parentPlanId, brainSessionId, verdict, level, toolSteps, contextTokens, seatCommand, enginePlan, name, changedFiles, toolUse, refusal, step, workingOn, Optional.empty());
    }

    /** An entry the engine did not refuse: the twenty components every hire has, and no refusal. */
    public HireEntry(String planId, String seat, Optional<String> brain, Optional<String> model, String state, long elapsedMs, long tokens, OptionalDouble costUsd, String task, Optional<String> parentPlanId, Optional<String> brainSessionId, Optional<String> verdict, int level, int toolSteps, java.util.OptionalLong contextTokens, Optional<String> seatCommand, Optional<String> enginePlan, Optional<String> name, java.util.OptionalInt changedFiles, java.util.Optional<com.fasterxml.jackson.databind.JsonNode> toolUse) {
        this(planId, seat, brain, model, state, elapsedMs, tokens, costUsd, task, parentPlanId, brainSessionId, verdict, level, toolSteps, contextTokens, seatCommand, enginePlan, name, changedFiles, toolUse, Optional.empty());
    }

    /** An entry at the top of the hierarchy (level 0), whatever else it knows. */
    public HireEntry(String planId, String seat, Optional<String> brain, Optional<String> model, String state, long elapsedMs,
            long tokens, OptionalDouble costUsd, String task, Optional<String> parentPlanId, Optional<String> brainSessionId,
            Optional<String> verdict) {
        this(planId, seat, brain, model, state, elapsedMs, tokens, costUsd, task, parentPlanId, brainSessionId, verdict, 0);
    }

    /** An entry the person has not yet answered a proposal of. */
    public HireEntry(String planId, String seat, Optional<String> brain, Optional<String> model, String state, long elapsedMs,
            long tokens, OptionalDouble costUsd, String task, Optional<String> parentPlanId, Optional<String> brainSessionId) {
        this(planId, seat, brain, model, state, elapsedMs, tokens, costUsd, task, parentPlanId, brainSessionId, Optional.empty());
    }

    /** An entry whose brain has given no session id. */
    public HireEntry(String planId, String seat, Optional<String> brain, Optional<String> model, String state, long elapsedMs,
            long tokens, OptionalDouble costUsd, String task, Optional<String> parentPlanId) {
        this(planId, seat, brain, model, state, elapsedMs, tokens, costUsd, task, parentPlanId, Optional.empty());
    }

    public static final String RUNNING = "running";
    public static final String DONE = "done";
    public static final String FAILED = "failed";
    /** The engine refused the hire before any brain started, so no brain failed: the card names why and the seat to hire through and no brain program (28h z39). */
    public static final String REFUSED = "refused";
    /** The hired brain is compacting its own context, read off its stream while it does; the hire is still running and says so (D6, D40). */
    public static final String COMPACTING = "compacting";
    /** The hire has shown no sign of life for the first ceiling (28h Stage 27, z28); it is still running, and the engine stops it at the second. */
    public static final String STALLED = "stalled";
    public static final String ACCEPTED = "accepted";
    public static final String REJECTED = "rejected";
    /** The superior accepted the result and sent a follow-up hire naming what to correct; set by that hire's {@code fixes} argument. */
    public static final String ACCEPTED_WITH_FIX = "accepted-with-fix";

    private static final ObjectMapper JSON = new ObjectMapper();

    /**
     * The one line a client with no jawata view shows for this hire (contract E3): the seat, then the brain and the model where they are known,
     * then the state, for example {@code developer · claude-code · sonnet — running}. A brain or model that is not known is left out.
     */
    public String title() {
        List<String> parts = new ArrayList<>();
        name.ifPresent(parts::add);
        parts.add(seat);
        brain.ifPresent(parts::add);
        model.ifPresent(parts::add);
        return String.join(" · ", parts) + " — " + state;
    }

    /** The start of the one transcript line that keeps a hire's card, so a session that is loaded later can show the card again (28h item a). */
    public static final String CARD_PREFIX = "jawata/hire ";

    /** The card as the one line the transcript lane keeps: the prefix, then the card as the wire carries it. It holds the brief and the figures and never the hire's answer text. */
    public String cardLine() {
        return CARD_PREFIX + toMeta().toString();
    }

    /** The card a transcript line keeps, or none when the line is not a card line or what follows the prefix is not a card. */
    public static Optional<ObjectNode> readCardLine(String line) {
        if (line == null || !line.startsWith(CARD_PREFIX)) {
            return Optional.empty();
        }
        try {
            com.fasterxml.jackson.databind.JsonNode parsed = JSON.readTree(line.substring(CARD_PREFIX.length()));
            return parsed != null && parsed.isObject() && parsed.hasNonNull("planId") ? Optional.of((ObjectNode) parsed) : Optional.empty();
        } catch (java.io.IOException e) {
            return Optional.empty();
        }
    }

    /** The entry as the wire carries it: only the fields that are known, so a missing cost or parent is absent and never a placeholder. */
    public ObjectNode toMeta() {
        ObjectNode meta = JSON.createObjectNode();
        meta.put("planId", planId);
        meta.put("seat", seat);
        brain.ifPresent(b -> meta.put("brain", b));
        // 28h-bugfixes D4: the program as a person reads its name (Claude Code), from the engine's one description of the programs
        brain.flatMap(org.jawata.mcp.execution.SeatHire.Brain::named).ifPresent(known -> meta.put("brainTitle", known.program().title()));
        model.ifPresent(m -> meta.put("model", m));
        meta.put("state", state);
        meta.put("elapsedMs", elapsedMs);
        meta.put("tokens", tokens);
        costUsd.ifPresent(c -> meta.put("costUsd", c));
        meta.put("task", task);
        parentPlanId.ifPresent(p -> meta.put("parentPlanId", p));
        brainSessionId.ifPresent(s -> meta.put("brainSessionId", s));
        verdict.ifPresent(v -> meta.put("verdict", v));
        meta.put("level", level);
        meta.put("toolSteps", toolSteps);
        contextTokens.ifPresent(c -> meta.put("contextTokens", c));
        seatCommand.ifPresent(c -> meta.put("seatCommand", c));
        enginePlan.ifPresent(p -> meta.put("enginePlan", p));
        name.ifPresent(n -> meta.put("name", n));
        changedFiles.ifPresent(n -> meta.put("changedFileCount", n));
        toolUse.ifPresent(u -> meta.set("toolUse", u));
        refusal.ifPresent(r -> meta.put("refusal", r));
        step.ifPresent(s -> meta.put("step", s));
        if (!workingOn.isEmpty()) {
            meta.put("workingOn", workingOn);
        }
        // 28h-bugfixes H9: why a failed hire failed, the engine's own words, and the check that did not pass
        ended.ifPresent(why -> meta.put("endedBecause", why));
        // 28h-bugfixes H20 (e): the engine version the hire ran on, as its answer names it
        engineVersion.ifPresent(version -> meta.put("engineVersion", version));
        return meta;
    }

    public HireEntry(String planId, String seat, Optional<String> brain, Optional<String> model, String state, long elapsedMs, long tokens, OptionalDouble costUsd, String task, Optional<String> parentPlanId, Optional<String> brainSessionId, Optional<String> verdict, int level) {
        this(planId, seat, brain, model, state, elapsedMs, tokens, costUsd, task, parentPlanId, brainSessionId, verdict, level, 0);
    }

    public HireEntry(String planId, String seat, Optional<String> brain, Optional<String> model, String state, long elapsedMs, long tokens, OptionalDouble costUsd, String task, Optional<String> parentPlanId, Optional<String> brainSessionId, Optional<String> verdict, int level, int toolSteps) {
        this(planId, seat, brain, model, state, elapsedMs, tokens, costUsd, task, parentPlanId, brainSessionId, verdict, level, toolSteps, java.util.OptionalLong.empty());
    }

    public HireEntry(String planId, String seat, Optional<String> brain, Optional<String> model, String state, long elapsedMs, long tokens, OptionalDouble costUsd, String task, Optional<String> parentPlanId, Optional<String> brainSessionId, Optional<String> verdict, int level, int toolSteps, java.util.OptionalLong contextTokens) {
        this(planId, seat, brain, model, state, elapsedMs, tokens, costUsd, task, parentPlanId, brainSessionId, verdict, level, toolSteps, contextTokens, Optional.empty());
    }

    public HireEntry(String planId, String seat, Optional<String> brain, Optional<String> model, String state, long elapsedMs, long tokens, OptionalDouble costUsd, String task, Optional<String> parentPlanId, Optional<String> brainSessionId, Optional<String> verdict, int level, int toolSteps, java.util.OptionalLong contextTokens, Optional<String> seatCommand) {
        this(planId, seat, brain, model, state, elapsedMs, tokens, costUsd, task, parentPlanId, brainSessionId, verdict, level, toolSteps, contextTokens, seatCommand, Optional.empty());
    }

    public HireEntry(String planId, String seat, Optional<String> brain, Optional<String> model, String state, long elapsedMs, long tokens, OptionalDouble costUsd, String task, Optional<String> parentPlanId, Optional<String> brainSessionId, Optional<String> verdict, int level, int toolSteps, java.util.OptionalLong contextTokens, Optional<String> seatCommand, Optional<String> enginePlan) {
        this(planId, seat, brain, model, state, elapsedMs, tokens, costUsd, task, parentPlanId, brainSessionId, verdict, level, toolSteps, contextTokens, seatCommand, enginePlan, Optional.empty());
    }

    public HireEntry(String planId, String seat, Optional<String> brain, Optional<String> model, String state, long elapsedMs, long tokens, OptionalDouble costUsd, String task, Optional<String> parentPlanId, Optional<String> brainSessionId, Optional<String> verdict, int level, int toolSteps, java.util.OptionalLong contextTokens, Optional<String> seatCommand, Optional<String> enginePlan, Optional<String> name) {
        this(planId, seat, brain, model, state, elapsedMs, tokens, costUsd, task, parentPlanId, brainSessionId, verdict, level, toolSteps, contextTokens, seatCommand, enginePlan, name, java.util.OptionalInt.empty());
    }

    public HireEntry(String planId, String seat, Optional<String> brain, Optional<String> model, String state, long elapsedMs, long tokens, OptionalDouble costUsd, String task, Optional<String> parentPlanId, Optional<String> brainSessionId, Optional<String> verdict, int level, int toolSteps, java.util.OptionalLong contextTokens, Optional<String> seatCommand, Optional<String> enginePlan, Optional<String> name, java.util.OptionalInt changedFiles) {
        this(planId, seat, brain, model, state, elapsedMs, tokens, costUsd, task, parentPlanId, brainSessionId, verdict, level, toolSteps, contextTokens, seatCommand, enginePlan, name, changedFiles, java.util.Optional.empty());
    }

    public HireEntry(String planId, String seat, Optional<String> brain, Optional<String> model, String state, long elapsedMs, long tokens, OptionalDouble costUsd, String task, Optional<String> parentPlanId, Optional<String> brainSessionId, Optional<String> verdict, int level, int toolSteps, java.util.OptionalLong contextTokens, Optional<String> seatCommand, Optional<String> enginePlan, Optional<String> name, java.util.OptionalInt changedFiles, java.util.Optional<com.fasterxml.jackson.databind.JsonNode> toolUse, Optional<String> refusal) {
        this(planId, seat, brain, model, state, elapsedMs, tokens, costUsd, task, parentPlanId, brainSessionId, verdict, level, toolSteps, contextTokens, seatCommand, enginePlan, name, changedFiles, toolUse, refusal, java.util.Optional.empty());
    }

    public HireEntry(String planId, String seat, Optional<String> brain, Optional<String> model, String state, long elapsedMs, long tokens, OptionalDouble costUsd, String task, Optional<String> parentPlanId, Optional<String> brainSessionId, Optional<String> verdict, int level, int toolSteps, java.util.OptionalLong contextTokens, Optional<String> seatCommand, Optional<String> enginePlan, Optional<String> name, java.util.OptionalInt changedFiles, java.util.Optional<com.fasterxml.jackson.databind.JsonNode> toolUse, Optional<String> refusal, java.util.Optional<String> step) {
        this(planId, seat, brain, model, state, elapsedMs, tokens, costUsd, task, parentPlanId, brainSessionId, verdict, level, toolSteps, contextTokens, seatCommand, enginePlan, name, changedFiles, toolUse, refusal, step, "");
    }
}
