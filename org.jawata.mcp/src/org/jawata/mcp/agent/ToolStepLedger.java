package org.jawata.mcp.agent;

import java.util.ArrayList;
import java.util.List;

import org.jawata.mcp.engine.ToolCalls;
import org.jawata.mcp.models.ToolResponse;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * The agent's reading of the engine's step state (Sprint 28h, S8): it asks the {@code plan_steps} tool, which is all the face contract
 * allows and all it needs. A tool that is not there, a refusal, or an answer it cannot read all mean that no step can be shown to be
 * pending, so the turn is forwarded as before instead of being held on a guess.
 */
public final class ToolStepLedger implements StepLedger {

    static final String TOOL = "plan_steps";

    private static final ObjectMapper JSON = new ObjectMapper();

    private final ToolCalls tools;
    private final java.util.Optional<String> askAs;
    private final org.jawata.mcp.execution.HireRegistry hires;

    public ToolStepLedger(ToolCalls tools) {
        this(tools, java.util.Optional.empty());
    }

    /**
     * Asks as the session key the brain's own calls carry, so the plans its hires opened are the ones it hears about (S10): a hire another
     * caller is running does not hold this turn.
     */
    public ToolStepLedger(ToolCalls tools, java.util.Optional<String> askAs) {
        this(tools, askAs, org.jawata.mcp.execution.HireRegistry.shared());
    }

    /**
     * @param hires the registry that says whether the hire that owns a plan has ended and was corrected by a later hire through {@code fixes}
     *              (28i R-A5, TB1); the two shorter forms ask the engine's shared one
     */
    public ToolStepLedger(ToolCalls tools, java.util.Optional<String> askAs, org.jawata.mcp.execution.HireRegistry hires) {
        this.tools = tools;
        this.askAs = askAs;
        this.hires = hires;
    }

    /** What {@code plan_steps} answered to this session, or empty when it could not be asked or refused. */
    private java.util.Optional<JsonNode> ask(PrincipalSession session) {
        ToolResponse response;
        try {
            response = tools.callTool(TOOL, JSON.createObjectNode(),
                askAs.map(org.jawata.mcp.models.CallerIdentity::supplied).orElseGet(session::identity));
        } catch (Exception e) {
            return java.util.Optional.empty();
        }
        if (response == null || !response.isSuccess()) {
            return java.util.Optional.empty();
        }
        return java.util.Optional.of(JSON.valueToTree(response.getData()));
    }

    /**
     * No plan is known when {@code plan_steps} answered and the caller has no plan of its own and no entered one it can be sent on with
     * (28h-bugfixes 1a, M3); an answer it cannot read is yes, as the interface says.
     */
    @Override
    public boolean planKnown(PrincipalSession session) {
        java.util.Optional<JsonNode> data = ask(session);
        return data.isEmpty() || data.get().path("planStanding").isObject();
    }

    /** A plan counts when it was entered (it has a name) and somebody was recorded for it. */
    @Override
    public boolean entered(PrincipalSession session, Pending step) {
        java.util.Optional<JsonNode> data = ask(session);
        if (data.isEmpty()) {
            return false;
        }
        for (JsonNode row : data.get().path("pending")) {
            if (step.planId().equals(row.path("planId").asText())) {
                return wasEntered(row);
            }
        }
        return false;
    }

    private boolean wasEntered(JsonNode row) {
        return row.hasNonNull("name") && !row.path("owner").asText("").isEmpty();
    }

    /** The caller's own plan only when {@code plan_steps} answered an object planStanding and a boolean goOn; every other case is empty. */
    @Override
    public java.util.Optional<OwnPlan> ownPlan(PrincipalSession session) {
        return ask(session)
            .filter(data -> data.path("planStanding").isObject() && data.path("goOn").isBoolean())
            .map(data -> new OwnPlan(data.get("goOn").asBoolean(), data.get("planStanding")));
    }

    @Override
    public List<Pending> pending(PrincipalSession session) {
        java.util.Optional<JsonNode> data = ask(session);
        if (data.isEmpty()) {
            return List.of();
        }
        JsonNode rows = data.get().path("pending");
        List<Pending> pending = new ArrayList<>();
        for (int at = 0; at < rows.size(); at++) {
            JsonNode row = rows.get(at);
            JsonNode step = row.path("step");
            if (supersededByALaterOne(rows, at)) {
                continue;
            }
            if (row.hasNonNull("planId") && step.hasNonNull("tool")) {
                pending.add(new Pending(row.get("planId").asText(), step.path("index").asInt(), step.get("tool").asText(), row.path("inFlight").asBoolean(false)));
            }
        }
        return pending;
    }

    /**
     * 28i R-A5c, TB1: whether the plan in row {@code at} of the {@code plan_steps} answer is left out of {@link #pending}. Its owner must be a
     * hire that has ended ({@link org.jawata.mcp.execution.HireRegistry#ownerHasEnded}); a plan owned by a running hire, or by the session
     * itself, always stays. Then it is left out when a later hire named that owner in its {@code fixes}, or when a LATER row of the answer is a
     * plan of the session (the rows are the caller's plans only, oldest plan first, and a row counts when it was entered). The newest plan of an
     * ended owner stays, so a pm that died mid-work is still gone back to. Both readers of the list (the turn end and the opening) take the
     * rule from here; {@code plan_steps} itself still lists the plan.
     */
    private boolean supersededByALaterOne(JsonNode rows, int at) {
        String owner = rows.get(at).path("owner").asText("");
        if (!hires.ownerHasEnded(owner)) {
            return false;
        }
        if (hires.isSupersededByFix(owner)) {
            return true;
        }
        for (int later = at + 1; later < rows.size(); later++) {
            if (wasEntered(rows.get(later))) {
                return true;
            }
        }
        return false;
    }
}
