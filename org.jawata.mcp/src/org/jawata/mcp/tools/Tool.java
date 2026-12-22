package org.jawata.mcp.tools;

import com.fasterxml.jackson.databind.JsonNode;
import org.jawata.mcp.models.ToolResponse;

import java.util.Map;

/**
 * Interface for all JAWATA tools.
 * Each tool provides semantic code analysis or modification capabilities.
 */
public interface Tool {

    /**
     * Get the unique name of this tool.
     * This is used in tools/call requests.
     */
    String getName();

    /**
     * Get the human-readable description of this tool.
     * This should include USAGE, OUTPUT, and WORKFLOW information
     * to help AI agents understand how to use the tool effectively.
     */
    String getDescription();

    /**
     * Get the JSON Schema for the tool's input parameters.
     * Returns a map representing the schema in JSON Schema format.
     */
    Map<String, Object> getInputSchema();

    /**
     * Execute the tool with the given arguments.
     *
     * @param arguments The arguments from the tools/call request
     * @return The tool response with data or error
     */
    ToolResponse execute(JsonNode arguments);

    /**
     * Is this tool's work BEHAVIOUR-PRESERVING — a refactoring rather than new code?
     *
     * <p>Read by the done-time coverage advisory: a rename needs no new test, new
     * behaviour does. It used to be a {@code Set.of(...)} of tool NAMES kept in
     * {@code MechanicalChangeJournal}, and stage 1's fold walked straight past it — four
     * of the six retired names were in that set and the two renamed tools left it
     * silently, so a pull-up and a field encapsulation started being asked for tests
     * they cannot need. A tool knows what it does; a list in another package only knows
     * what it was told once.</p>
     *
     * <p>Default false, because most tools answer questions. The refactoring bases
     * override it once for every refactoring, so no operation has to remember.</p>
     */
    default boolean isMechanical() {
        return false;
    }

    /**
     * Can this tool's work be REVERTED — does it change the workspace in a way that has an undo?
     *
     * <p>Read by the precedent guard (D8b). The guard warns "this tool was reverted or errored
     * on this target before" and charges a written reason to use it anyway, and the whole
     * premise is that a change can be wrong, undone, and wrong again. A tool that only answers
     * a question has no such history to learn from: it cannot be undone and it costs nothing
     * to repeat, so a refusal to repeat it buys nothing and costs the caller a turn. In Sprint 8
     * the guard refused {@code inspect} twice and {@code experience record} once for exactly
     * that, and kept a count of its own refusals as evidence.</p>
     *
     * <p>Same history as the three declarations above, and the same cure: the list of which
     * tools this applied to was implicit in what the recorder happened to capture. The
     * refactoring bases answer true once, so no operation has to remember; everything that
     * answers a question inherits false and is outside the guard whatever it is called.</p>
     */
    default boolean isRevertible() {
        return false;
    }

    /**
     * Can a call to this tool change source or build files in the workspace?
     *
     * <p>Read by the hire path to classify what a hired brain's run did (Sprint 28g M11: <i>the
     * PM seat performs 0 operations the engine classifies as changing code</i>). It is NOT
     * {@link #isRevertible()}: that flag means "has an undo" and exists for the precedent guard.
     * {@code format}, {@code quick_fix} and {@code dependency} write files and have no such
     * undo, so reading the revertible flag as "changes code" classified a PM that formatted the
     * tree as having touched nothing — a clean bill the measure exists to withhold.</p>
     *
     * <p>Defaults to {@link #isRevertible()}, so every refactoring base answers true once and no
     * operation has to remember; a tool that writes without an undo overrides it. The answer is
     * per TOOL, not per action: a tool that can write on one action and reads on another says
     * true, so the measure over-reports rather than under-reports.</p>
     */
    default boolean changesCode() {
        return isRevertible();
    }

    /**
     * Does this tool change a SIGNATURE or a HIERARCHY, whatever kind is asked for?
     *
     * <p>Read by the architect-involvement gate, which fires a review steer on a
     * structural edit. Same history as {@link #isMechanical()}: it was a set of names in
     * {@code learn/}, two of the four names it held were retired by stage 1, and the
     * gate went quiet for pull-up, push-down and the method move without anything
     * failing.</p>
     */
    default boolean isStructural() {
        return false;
    }

    /**
     * Is this tool a GATE — is its answer evidence that a claim was actually verified?
     *
     * <p>Read by the enforcement lane in {@code learn/}: a seat outcome recorded in a
     * session whose ledger holds no gate call is a gate that never ran, and a gate you did
     * not run has NOT passed. {@code compile_workspace}, {@code get_diagnostics} and
     * {@code run_tests} answer true; every other tool answers a question.</p>
     *
     * <p><b>Third instance of the history the two methods above record, and the worst of
     * the three.</b> Gate-ness lived as a byte-identical {@code Set.of("compile_workspace",
     * "get_diagnostics", "run_tests")} in THREE separate classes of {@code learn/} — the
     * event tap, the server checks and the experience recorder — each with its own reader,
     * beside an inline {@code "run_tests".equals(...)} and a steering message
     * re-enumerating all three names in prose. Four places to keep in step and no compiler
     * anywhere able to say so, because no reference-updating refactoring touches a string
     * literal. {@link #isStructural()} already made this repair and {@code ArchitectGate}
     * wrote down what the old shape cost: the gate <em>"went quiet for pull-up, push-down
     * and the method move without anything failing"</em>.</p>
     *
     * <p>Default false for the same reason as above: most tools answer questions. A gate
     * declares itself, so a gate that is renamed or retired takes its gate-ness with it
     * instead of leaving a stale name behind in another package.</p>
     */
    default boolean isGate() {
        return false;
    }

    /**
     * The kinds this tool publishes, read off its OWN schema.
     *
     * <p>A parametric front door dispatches on a discriminator — {@code kind} on most,
     * {@code direction} on {@code hierarchy} — declared in its schema as an enum. This
     * returns that enum's values, and an empty list for the ordinary tool that has no
     * discriminator at all.</p>
     *
     * <p><b>The object answers for itself.</b> This reader lived as a private method on
     * {@code ToolRegistry} that walked another object's schema from outside, and four test
     * copies of it grew beside it — which is what happens to a fact its owner will not
     * publish. Asking the tool is the same question with one place to ask it.</p>
     *
     * <p><b>What this deliberately does NOT decide: whether those kinds are OPERATIONS.</b>
     * A {@code kind} enum is a common shape — {@code find_quality_issue} publishes
     * {@code god_class}, {@code analyze} publishes {@code method} — and harvesting every
     * one of them into the operation namespace would let a cure step name a smell and be
     * called runnable. That judgement is a POLICY about the published surface, not a fact
     * about the tool, and it lives on {@code OperationSurface.operationKindsOf} — moved
     * there by Stage 6a's M8, out of a private method on {@code ToolRegistry} that a test
     * had to build a whole registry to reach. This method answers "what do you dispatch
     * on", never "may a cure name it".</p>
     *
     * <p>{@code action} is not read here. A lifecycle verb — apply, undo, plan — is not a
     * transformation. {@code refactoring} is the one tool that publishes them, and it
     * OVERRIDES this method to return its own seven, because its schema also declares a
     * {@code kind} enum belonging to one of those actions and the reader below would
     * otherwise answer with another door's operations.</p>
     */
    default java.util.List<String> publishedKinds() {
        try {
            Object props = getInputSchema().get("properties");
            if (!(props instanceof Map<?, ?> properties)) {
                return java.util.List.of();
            }
            for (String discriminator : java.util.List.of("kind", "direction")) {
                Object schema = properties.get(discriminator);
                if (!(schema instanceof Map<?, ?> discriminatorSchema)) {
                    continue;
                }
                // ANY collection, not just a List: apply_cleanup publishes its enum as a
                // Set, which every List-typed reader before this one skipped in silence.
                Object values = discriminatorSchema.get("enum");
                if (!(values instanceof java.util.Collection<?> enumeration)) {
                    continue;
                }
                java.util.List<String> kinds = new java.util.ArrayList<>();
                for (Object value : enumeration) {
                    if (value instanceof String s) {
                        kinds.add(s);
                    }
                }
                return java.util.List.copyOf(kinds);
            }
            return java.util.List.of();
        } catch (RuntimeException e) {
            // A schema this malformed is a defect the schema tests catch loudly; it must
            // not take registration down with it.
            return java.util.List.of();
        }
    }

    /**
     * The KINDS of a parametric front door that are structural, when the tool as a
     * whole is not.
     *
     * <p>{@code extract} is the standing example — extracting a superclass or an
     * interface changes the hierarchy, extracting a local variable does not — and
     * {@code move} joined it when {@code move_method} folded in. The gate used to carry
     * {@code extract}'s two kinds itself, in a set beside the tool names, which is the
     * same defect one level down.</p>
     */
    default java.util.Set<String> structuralKinds() {
        return java.util.Set.of();
    }

    /**
     * Whether this tool's answer concerns Java code, which only the engine that holds the window's Java can give (28hb-292, E5a).
     *
     * <p>The door that forwards a call to an engine reads it from {@code tools/list}, where it is published as
     * {@code _meta "jawata/code": "java"}, so no list of names is kept in the door. A tool built on the Java model says
     * {@code true} through its base class, and the few that name no language but answer about Java code say it themselves; every
     * other tool answers {@code false}, so a call of it needs no Java at all.</p>
     */
    default boolean answersAboutJava() {
        return !languages().isEmpty();
    }

    /**
     * The languages whose projects this tool answers about, by the name a language provider publishes (R1.1, stage 5.4).
     *
     * <p>A tool that names none is never checked against a language: a call of it needs no project of any language to be there. A tool
     * built on the Java model says {@code {"java"}} through its base class, and the few that name no language but answer about Java
     * code say it themselves.</p>
     */
    default java.util.Set<String> languages() {
        return java.util.Set.of();
    }

    /**
     * Whether a call of this tool needs at least one readable project in the workspace. Nearly every tool does: it answers about code.
     * The exceptions load a project, or discover and attach to running JVMs, which is meaningful with none loaded at all.
     */
    default boolean requiresProject() {
        return true;
    }

    /**
     * Whether this tool's languages are rendered at each call from the providers that answer it, so an empty set means no provider
     * answers it, not that the tool names no language.
     */
    default boolean routedThroughProviders() {
        return false;
    }

    /**
     * Whether the registry names what this call searched in {@code meta.searched} when it succeeds, an empty answer too (28i, R1.1 stage 5
     * repair, finding 15). It is the tool's own declaration, and it is NOT derived from the tool's name: it is true when the call, with these
     * arguments, only searches or reads, so it writes no source, no project file, no store and no process state. A tool that answers an empty
     * search without saying what it searched leaves the caller guessing whether the thing is absent or was never looked for.
     *
     * @param arguments the arguments the call carries, since one tool can read for some of them and write for another (a quality sweep that
     *        saves a baseline)
     */
    default boolean stampsWhatItSearched(JsonNode arguments) {
        return false;
    }
}
