package org.jawata.mcp.execution;

import java.util.OptionalLong;
import java.util.logging.Logger;

import org.jawata.mcp.engine.ToolCalls;
import org.jawata.mcp.engine.ToolNotFoundException;
import org.jawata.mcp.learn.GatedStep;
import org.jawata.mcp.learn.ResponseFacts;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.mcp.step.GateOutcome;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * Runs a hired plan's declared gate by calling the real jawata tool it names (Sprint 28g S16).
 *
 * <p>{@link HiredRun} deliberately leaves this to its caller — it decides WHEN a gate runs and not
 * what a gate IS. Until now every implementation was a test double, so the hire path could be
 * driven and could not actually gate anything. This is the production one.</p>
 *
 * <h2>FOUR WAYS A GATE CAN FAIL TO ANSWER, and all four report as not having answered</h2>
 *
 * <p>This is the whole content of the class, and it is why it is not three lines. A gate that did
 * not answer reports ZERO ERRORS exactly as a clean one does, so reading that zero as a pass
 * certifies a step nothing checked and lets the ledger advance a plan on it. The four:</p>
 *
 * <ol>
 *   <li><b>The step names a tool that does not exist.</b> A plan declaring {@code compile_wrokspace}
 *       must not pass; it has been gated by nothing.</li>
 *   <li><b>The tool threw</b> — and it does NOT arrive here as an exception, which is worth saying
 *       because this class first claimed it did. Measured by a mutation that stayed green:
 *       {@link ToolCalls#callTool} (the registry behind it) catches {@code Exception} AND {@code Error} around its own
 *       dispatch, taps the failure, and returns {@code internalError}. So a crashing gate reaches
 *       this runner as case 3, a refusal. There is no {@code RuntimeException} catch for the rest of
 *       the registry's machinery either: each part of it fails open on its own, which is pinned where
 *       a fault can be injected (S16-11), so the catch that stood here had nothing to catch.</li>
 *   <li><b>The tool REFUSED</b> — no project loaded, an invalid parameter, a precondition unmet, or
 *       a crash converted by the line above. It answered about ITSELF and not about the tree, so it
 *       has no error count to give. <b>And it is not enough that it usually publishes none:</b> the
 *       four-argument {@code ToolResponse.error} sets the response's own data, so a refusal carrying
 *       a diagnosis map can publish {@code errorCount: 0} — which case 4 would then read as a clean
 *       gate. That shape is what makes this branch a claim of its own rather than a duplicate.</li>
 *   <li><b>The tool succeeded in a shape this runner cannot read.</b> Measured: the error count
 *       lives under {@code errorCount} for the compile, diagnostics, refresh and syntax tools and
 *       under {@code failed} for the test runner. A response carrying neither is a response nothing
 *       here can speak for, and {@link ResponseFacts#errorCount} reports that as ABSENT precisely so
 *       this line can refuse rather than read it as zero.</li>
 * </ol>
 *
 * <p>Only the fifth case — a tool that ran, succeeded, and published a count — answers, and the
 * count is the gate's verdict. Whether that verdict passes the plan is the LEDGER's call, not
 * this class's: it reports what the gate said.</p>
 *
 * <h2>Why it calls through the registry rather than the tool object</h2>
 *
 * <p>{@link ToolCalls#callTool} is the same path a client's request takes, so a gate run is
 * recorded, steered and tapped exactly as the equivalent hand-call would be. Reaching past it to
 * {@code Tool#execute} would make an unattended run the one caller whose gates leave no trace,
 * which is the opposite of what a hired run is for.</p>
 */
public final class ToolGateRunner implements HiredRun.GateRunner {

    private static final Logger log = Logger.getLogger(ToolGateRunner.class.getName());

    private final ToolCalls tools;

    /** Who a gate call is made as: the hire's own caller id, or none for the engine's in-process identity (28hb-292, step E4). */
    private java.util.function.Supplier<String> caller = () -> null;

    /** The files and folders the hire whose gates this runs holds, asked at each gate (28h-bugfixes H27 (b)); none for a run of no hire. */
    private final java.util.function.Supplier<java.util.Set<String>> claims;

    public ToolGateRunner(ToolCalls tools) {
        this(tools, java.util.Set::of);
    }

    /**
     * A runner for one hire's gates: its compile check counts only the errors in the files {@code claims} answers (28h-bugfixes H27 (b)).
     *
     * @param claims asked at each gate, since a lead may widen a hire's claims while it runs
     */
    public ToolGateRunner(ToolCalls tools, java.util.function.Supplier<java.util.Set<String>> claims) {
        if (tools == null) {
            throw new IllegalArgumentException("a gate runner with no tool registry can run no"
                + " gate, and would report every step as unanswered — which is honest and useless");
        }
        this.tools = tools;
        this.claims = claims == null ? java.util.Set::of : claims;
    }

    /**
     * A runner for one hire's gates whose calls carry that hire's caller identity (28hb-292, step E4), so that the call's lineage reaches the
     * chat the hire serves and a Java gate is answered, or refused, as for that chat. {@code caller} is asked at each gate; an empty answer
     * is the engine's own in-process identity, as for a run of no hire.
     */
    public ToolGateRunner(ToolCalls tools, java.util.function.Supplier<java.util.Set<String>> claims, java.util.function.Supplier<String> caller) {
        this(tools, claims);
        this.caller = caller == null ? () -> null : caller;
    }

    @Override
    public GateOutcome run(GatedStep step) {
        if (step == null) {
            throw new IllegalArgumentException("a gate outcome must say which step it is about");
        }
        ToolResponse response;
        try {
            String as = caller.get();
            response = as == null || as.isBlank() ? tools.callTool(step.tool(), step.gateArguments())
                : tools.callTool(step.tool(), step.gateArguments(), org.jawata.mcp.models.CallerIdentity.supplied(as));
        } catch (ToolNotFoundException e) {
            // Case 1, and this is the ONLY place it can be caught — a misspelled gate is the
            // quietest way to gate nothing at all, and so is a tool that was present when the
            // plan was read and gone when the gate ran.
            //
            // A `tools.hasTool(...)` pre-check stood here and was DELETED (and `hasTool` with it,
            // S16-9, once nothing but its own tests called it), because a mutation
            // disabling it changed nothing any test could see. Measured rather than reasoned:
            // `hasTool` is `containsKey` on the same map `callTool` does `get` on, so the two
            // cannot disagree; and the null check is `callTool`'s FIRST statement, before the
            // log, the disk sync, the precedent charge and the tap, so a pre-check saves no
            // work and suppresses no recording either. It was one fact expressed twice.
            return didNotAnswer(step, "no tool named '" + step.tool() + "' answered the gate");
        }
        // NO CATCH FOR A RuntimeException, DELIBERATELY (S16-11). One stood here as a backstop, and
        // a mutation that made it rethrow stayed green: `callTool` answers a throwing TOOL with an
        // `internalError`, and every collaborator it runs before dispatch (the precedent charge, the
        // acceptance check, the prior-work lookup, the disk sync, the store notice) catches its own
        // failure and fails open, while the remainder cannot throw on any input. The property the
        // backstop stood for is pinned at its source, where a fault can be injected:
        // ToolRegistryAnswersWhateverItsOwnMachineryDoesTest, including a gate run through it.
        return outcomeOf(step, response, claims.get());
    }

    /**
     * The same reading for a hire that holds {@code claims}: its compile check counts only the errors in those files, and the files with errors
     * outside them are named in the log as ignored (28h-bugfixes H27 (b)).
     */
    public static GateOutcome outcomeOf(GatedStep step, ToolResponse response, java.util.Set<String> claims) {
        if (response == null) {
            return didNotAnswer(step, "it returned nothing at all");
        }
        if (!response.isSuccess()) {
            // Case 3. It answered about ITSELF, not about the tree — and this is where a crashing
            // tool lands too, as `internalError`. Load-bearing even when the refusal publishes a
            // count, which the four-argument `ToolResponse.error` allows: `ResponseFacts` reads a
            // response's data without asking whether the call succeeded, correctly, since it
            // reports what was published and leaves the judgement to the caller. This line IS
            // that judgement for a gate.
            return didNotAnswer(step, "it refused" + (response.getError() == null ? ""
                : ": " + response.getError().getCode() + " — " + response.getError().getMessage()));
        }

        // Stage 27 (s): a SEARCH answers with matches, and what a match count means is the step's to say. A step that states `expect.matches`
        // passes on that count and no other (zero included, for "nothing of this is left"); a step that states nothing needs at least one, because
        // a search that found nothing proved nothing: both PM hires of 2026-11-18 ran search gates over a plan they never changed. A failed check
        // is an ANSWERED gate with an error, not an unanswered one: the search ran and told what it found.
        OptionalLong found = matchCount(step.tool(), response);
        if (found.isPresent()) {
            JsonNode stated = step.expect() == null ? null : step.expect().path("matches");
            boolean met = stated != null && stated.isNumber() ? found.getAsLong() == stated.asLong() : found.getAsLong() >= 1;
            return new GateOutcome(step.tool(), step.gateArguments(), met ? 0 : 1, true, null, null, found.getAsLong(),
                stated != null && stated.isNumber() ? stated.asLong() : null);
        }
        // Stage 27 (s), "that the file changed": a step that states `expect.changed` is a look at a change (the lookup tool's git_diff), and it
        // passes when the answer's text is non-blank exactly as often as the step said. A step that states it and gets an answer with no text to
        // read is unanswered, never a pass: what it asked about was not told.
        JsonNode changedStated = step.expect() == null ? null : step.expect().path("changed");
        if (changedStated != null && changedStated.isBoolean()) {
            // Only a git_diff is a look at a change: a git_status always carries its branch line, so it would read as changed whatever the tree
            // held, and a gate that checks nothing passes silently. A diff shows the unstaged changes of tracked files and nothing else.
            if (!"lookup".equals(step.tool()) || !"git_diff".equals(step.gateArguments().path("kind").asText(""))) {
                return didNotAnswer(step, "a step that states whether something changed is a lookup of kind git_diff and nothing else");
            }
            if (response.getData() instanceof java.util.Map<?, ?> data && data.get("output") instanceof String text) {
                boolean changed = !text.isBlank();
                return new GateOutcome(step.tool(), step.gateArguments(), changed == changedStated.asBoolean() ? 0 : 1, true);
            }
            return didNotAnswer(step, "the step states whether something changed, and the answer carries no text to read that from");
        }
        // 28hb-133: a lookup is a look, and a step that states no expect asked only for one. A successful lookup whose answer carries its text
        // is answered with no error, so a gate on git_status passes when the look ran; a stated expect this runner does not read stays unanswered.
        if (lookedAt(step, response)) {
            return new GateOutcome(step.tool(), step.gateArguments(), 0, true);
        }
        // 28hb-136: a health_check that states no expect asks whether the engine is ready, and its status says it: no error when it reads Ready,
        // one when it reads anything else. The observer's plan is gated so, and the gate never answered.
        if ("health_check".equals(step.tool()) && statesNothing(step)
            && response.getData() instanceof java.util.Map<?, ?> data && data.get("status") instanceof String status) {
            return new GateOutcome(step.tool(), step.gateArguments(), "Ready".equals(status) ? 0 : 1, true);
        }
        if ("compile_workspace".equals(step.tool())) {
            java.util.Optional<ClaimedErrors> narrowed = ClaimedErrors.of(response, claims);
            if (narrowed.isPresent()) {
                if (!narrowed.get().ignoredFiles().isEmpty()) {
                    log.info(() -> "gate compile_workspace counted the hire's claimed files only; ignored errors in "
                        + narrowed.get().ignoredFiles());
                }
                return new GateOutcome(step.tool(), step.gateArguments(), narrowed.get().counted(), true);
            }
        }
        OptionalLong errors = ResponseFacts.errorCount(response);
        if (errors.isEmpty()) {
            // Case 4. The one that would otherwise pass silently.
            return didNotAnswer(step, "it succeeded but published no error count this runner reads" + unansweredReason(response));
        }
        // Passed through as a long, which is what GateOutcome stores. An earlier version saturated
        // it to Integer.MAX_VALUE on the belief the record held an int; reading the record is what
        // corrected that. Narrowing a count nothing asked to be narrowed would have invented a
        // ceiling and lost information above it, for no reader's benefit.
        // 28h-bugfixes H8 (b): a failed test run says which tests failed, so the hire's lead reads them without running the tests again
        String failing = errors.getAsLong() > 0 && "run_tests".equals(step.tool()) ? failingTests(response) : null;
        return new GateOutcome(step.tool(), step.gateArguments(), errors.getAsLong(), true, null, failing);
    }

    /** Whether a successful lookup answer with its text is the answer a step with no stated expect asked for (28hb-133). */
    private static boolean lookedAt(GatedStep step, ToolResponse response) {
        return "lookup".equals(step.tool()) && statesNothing(step)
            && response.getData() instanceof java.util.Map<?, ?> data && data.get("output") instanceof String;
    }

    /** Whether the step states no expect of its gate's answer. */
    private static boolean statesNothing(GatedStep step) {
        return step.expect() == null || (step.expect().isObject() && step.expect().isEmpty());
    }

    /** The most failing tests a gate names. */
    static final int FAILING_SHOWN = 10;

    /**
     * Why a run_tests answer that published no error count did not answer, read from the run's own summary: a leading ": " and the reason.
     * Cancelled, timed out, ended abnormally (evidence not finalized), found no test; otherwise the reason is unknown.
     */
    private static String unansweredReason(ToolResponse response) {
        if (!(response.getData() instanceof java.util.Map<?, ?> data)
            || !(data.get("summary") instanceof java.util.Map<?, ?> summary)) {
            return ": the reason is unknown";
        }
        if (Boolean.TRUE.equals(summary.get("cancelled"))) {
            return ": the run was cancelled";
        }
        if (Boolean.TRUE.equals(summary.get("timedOut"))) {
            return ": the run timed out";
        }
        if (Boolean.FALSE.equals(summary.get("evidenceFinalized"))) {
            return ": the run ended abnormally";
        }
        if (summary.get("total") instanceof Number total && total.longValue() == 0) {
            return ": the run found no test";
        }
        return ": the reason is unknown";
    }

    /** The first failing tests of a run_tests answer, one line each (class#method: the first line of its message); null when it names none. */
    static String failingTests(ToolResponse response) {
        if (!(response.getData() instanceof java.util.Map<?, ?> data) || !(data.get("failures") instanceof java.util.List<?> failures) || failures.isEmpty()) {
            return null;
        }
        StringBuilder lines = new StringBuilder();
        int shown = 0;
        for (Object one : failures) {
            if (!(one instanceof java.util.Map<?, ?> failure) || shown == FAILING_SHOWN) {
                continue;
            }
            String message = failure.get("message") == null ? "" : String.valueOf(failure.get("message")).strip();
            int lineEnd = message.indexOf('\n');
            lines.append(failure.get("testClass")).append('#').append(failure.get("testMethod"))
                .append(message.isEmpty() ? "" : ": " + (lineEnd < 0 ? message : message.substring(0, lineEnd))).append('\n');
            shown++;
        }
        if (failures.size() > shown) {
            lines.append("and ").append(failures.size() - shown).append(" more\n");
        }
        return lines.toString().strip();
    }

    /** The keys under which each search tool answers what it found, as (list, total) pairs; a total that is not published is null. */
    private static final java.util.Map<String, java.util.List<String[]>> MATCH_KEYS = java.util.Map.of(
        "search_symbols", java.util.List.<String[]>of(new String[] {"results", null}),
        "find_references", java.util.List.<String[]>of(new String[] {"references", "totalReferences"},
            new String[] {"implementations", "totalImplementations"}, new String[] {"methodReferences", "totalMethodReferences"}),
        "find_pattern_usages", java.util.List.<String[]>of(new String[] {"usages", "totalUsages"}),
        "find_field_writes", java.util.List.<String[]>of(new String[] {"writeLocations", "totalWriteLocations"}),
        "get_call_hierarchy", java.util.List.<String[]>of(new String[] {"callers", "totalCallers"}, new String[] {"callees", "totalCallees"}));

    /**
     * How many matches a search answer carries. A tool answers a search under its own names ({@code results}, {@code references},
     * {@code callers}, ...), so a gate reads the keys of its step's tool, and {@code matches}/{@code totalMatches} for any tool. A total wins over
     * the list, which a tool may cut short. Absent for an answer that is not a search: without this a gate naming a search tool other than
     * those answering {@code matches} read as unanswered and failed the hire that had done its work (28h-bugfixes, Stage 2a, Elena's hire).
     */
    private static OptionalLong matchCount(String tool, ToolResponse response) {
        if (response.getData() instanceof java.util.Map<?, ?> data) {
            java.util.List<String[]> keys = new java.util.ArrayList<>(MATCH_KEYS.getOrDefault(tool, java.util.List.of()));
            keys.add(new String[] {"matches", "totalMatches"});
            for (String[] pair : keys) {
                if (pair[1] != null && data.get(pair[1]) instanceof Number total) {
                    return OptionalLong.of(total.longValue());
                }
                if (data.get(pair[0]) instanceof java.util.List<?> listed) {
                    return OptionalLong.of(listed.size());
                }
            }
        }
        return OptionalLong.empty();
    }

    /**
     * A gate that did not answer — zero errors and {@code succeeded: false}, which is the pair a
     * reader must not collapse — carrying WHICH of the four reasons it was (S16-10).
     *
     * <p>Until {@link GateOutcome#notAnsweredBecause()} existed the reason was only logged, so a
     * proposal's record could say DID NOT ANSWER and never which, and the log was the one place the
     * distinction survived.</p>
     */
    private static GateOutcome didNotAnswer(GatedStep step, String why) {
        log.info(() -> "gate " + step.tool() + " did not answer: " + why);
        return new GateOutcome(step.tool(), step.gateArguments(), 0, false, why);
    }
}
