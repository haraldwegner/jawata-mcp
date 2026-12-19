package org.jawata.mcp.tools;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.jawata.mcp.access.AccessCheck;
import org.jawata.mcp.fixtures.ShippedGates;
import org.jawata.mcp.learn.EventTap;
import org.jawata.mcp.learn.ServerChecks;
import org.jawata.mcp.learn.SessionLedger;
import org.jawata.mcp.learn.ToolExperience;
import org.jawata.mcp.models.CallerIdentity;
import org.jawata.mcp.models.ToolResponse;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * The three refusals the registry answers before the in-flight ticket is taken and before the applicability check (sprint 28i, R1.1 stage 5
 * repair, step M3): the access policy, the unpaid precedent charge and the failed acceptance. Each constant provokes its own through a registry
 * wired to the given tap, with the fixtures the registry's own tests use for it.
 */
enum RefusedCall {

    ACCESS("read_something", "ACCESS_DENIED", "secret-notes-9f3.txt"),
    UNPAID_CHARGE("extract", "PRECEDENT_UNJUSTIFIED", "com.foo.SecretBar"),
    FAILED_ACCEPTANCE("experience", "SEAT_GATE_NOT_RUN", "outcome-secret-7c1");

    /** The session every refused call is made as. */
    static final String SESSION = "session-9";

    private static final ObjectMapper OM = new ObjectMapper();

    /** What a provoked refusal was: the tool called, the code it was refused with, a word of its arguments, the caller and the answer. */
    record Provoked(String tool, String code, String secret, CallerIdentity caller, ToolResponse response) { }

    private final String tool;
    private final String code;
    private final String secret;

    RefusedCall(String tool, String code, String secret) {
        this.tool = tool;
        this.code = code;
        this.secret = secret;
    }

    /** Makes the call that is refused, on a registry wired to {@code tap}, and answers what came back. {@code scratch} must exist. */
    Provoked provoke(Path scratch, EventTap tap) throws Exception {
        CallerIdentity caller = CallerIdentity.supplied(SESSION);
        ToolRegistry registry = new ToolRegistry();
        registry.setEventTap(tap);
        ToolResponse response = switch (this) {
            case ACCESS -> provokeAccess(registry, scratch.toRealPath(), caller);
            case UNPAID_CHARGE -> provokeUnpaidCharge(registry, caller);
            case FAILED_ACCEPTANCE -> provokeFailedAcceptance(registry, tap, caller);
        };
        return new Provoked(tool, code, secret, caller, response);
    }

    private ToolResponse provokeAccess(ToolRegistry registry, Path root, CallerIdentity caller) throws Exception {
        Path project = Files.createDirectories(root.resolve("home").resolve("project"));
        Path policy = root.resolve("access-policy.json");
        Files.writeString(policy, "{\"allow\":[\"${workspace}\"],\"deny\":[]}");
        registry.register(stand(tool, false));
        registry.setAccessCheck(new AccessCheck(policy, session -> List.of(project), root.resolve("home"), root.resolve("scratch")));
        Path forbidden = root.resolve("home").resolve("Documents").resolve(secret);
        return registry.callTool(tool, OM.createObjectNode().put("file_path", forbidden.toString()), caller);
    }

    private ToolResponse provokeUnpaidCharge(ToolRegistry registry, CallerIdentity caller) throws Exception {
        registry.setPrecedentRetriever((query, limit) -> List.of(
            new ToolExperience("s1", tool + " " + secret, tool, ToolExperience.OUTCOME_REVERTED, "{}")));
        registry.register(stand(tool, true));
        registry.register(stand("analyze", true));
        // the first call surfaces the negative precedent; using the tool anyway then costs a written reason
        registry.callTool("analyze", OM.createObjectNode().put("typeName", secret), caller);
        return registry.callTool(tool, OM.createObjectNode().put("symbol", secret), caller);
    }

    private ToolResponse provokeFailedAcceptance(ToolRegistry registry, EventTap tap, CallerIdentity caller) throws Exception {
        registry.setServerChecks(new ServerChecks(null, null, ShippedGates.registry()));
        registry.register(stand(tool, false));
        // the session ran no gate, so a seat outcome claimed over it is refused before the tool runs
        tap.ledger().record(caller, new SessionLedger.CallRecord("search_symbols", true, 0, System.currentTimeMillis(), null));
        JsonNode outcome = OM.createObjectNode().put("kind", "record").put("operation", "seat:cover").put("summary", secret);
        return registry.callTool(tool, outcome, caller);
    }

    private static Tool stand(String name, boolean revertible) {
        return new Tool() {
            @Override public String getName() {
                return name;
            }
            @Override public String getDescription() {
                return "a stand-in for " + name;
            }
            @Override public Map<String, Object> getInputSchema() {
                return Map.of();
            }
            @Override public boolean isRevertible() {
                return revertible;
            }
            @Override public ToolResponse execute(JsonNode arguments) {
                return ToolResponse.success(Map.of("ran", true));
            }
        };
    }
}
