package org.jawata.mcp.tools;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.jawata.mcp.execution.HireRegistry;
import org.jawata.mcp.models.CallerIdentity;
import org.jawata.mcp.models.ToolResponse;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * What a lead uses to speak to the hires under it (Phase 2b_1 item 6): {@code ask} puts a question to every hire under the caller, and
 * {@code widen} grows the claims of one hire under the caller. Both lived in the hire tool as actions; the hire tool now only hires.
 */
public final class TeamTool implements Tool {

    @Override
    public String getName() {
        return "team";
    }

    @Override
    public String getDescription() {
        return "The team under you: ask what every hire is doing, or widen the claims of one hire.\n\n"
            + "USAGE:\n"
            + "- team(action=\"ask\", question=\"...\") asks every hire under you what it is doing: a waiting lead answers in its own words,"
            + " a working hire is answered from what ran; it starts no hire.\n"
            + "- team(action=\"widen\", hireId=\"...\", claims=[...] [, workingDirectory=\"...\"]) grows the claims of a hire under you;"
            + " refused, naming the holder, while another running hire holds one; a hire writes only inside its claims.";
    }

    @Override
    public Map<String, Object> getInputSchema() {
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("action", Map.of("type", "string", "enum", List.of("ask", "widen"),
            "description", "ask: put question to every hire under you; widen: grow the claims of your hire hireId."));
        properties.put("question", Map.of("type", "string",
            "description", "ask: what to ask the team, e.g. what are you doing?"));
        properties.put("hireId", Map.of("type", "string",
            "description", "widen: the hireId of your hire whose claims grow."));
        properties.put("claims", Map.of("type", "array", "items", Map.of("type", "string"),
            "description", "widen: paths of the files or folders the hire may now change."));
        properties.put("workingDirectory", Map.of("type", "string",
            "description", "widen: the folder relative claims are read against."));
        return Map.of("type", "object", "properties", properties, "required", List.of("action"));
    }

    @Override
    public ToolResponse execute(JsonNode arguments) {
        // The caller is read here, on the thread the call arrived on.
        Optional<CallerIdentity> serving = CallerIdentity.serving();
        String action = arguments == null ? "" : arguments.path("action").asText("");
        if ("ask".equals(action)) {
            return askTheTeam(arguments, serving);
        }
        if ("widen".equals(action)) {
            return widenTheClaim(arguments, serving.map(CallerIdentity::id).orElse(""));
        }
        return ToolResponse.invalidParameter("action", "action must be ask or widen");
    }

    /** How long asking the team waits for the waiting leads' own answers: under the minute after which some clients give up on a call. */
    static final long ASK_WAIT_MILLIS = 45_000;

    /**
     * Asks every hire under the caller what it is doing (28h-bugfixes 1b H4, his rule: "ask what they are really doing and not what the machine
     * tells me"): one call of the tool main already holds, so no role file changes. The answer is the engine's: the tree of hires with their
     * facts and, under them, each waiting lead's own words, and every count filled in by the engine.
     */
    static ToolResponse askTheTeam(JsonNode arguments, Optional<CallerIdentity> serving) {
        String question = arguments.path("question").asText("").strip();
        if (question.isEmpty()) {
            return ToolResponse.invalidParameter("question", "say what to ask the team, for example question=\"what are you doing?\"");
        }
        String asker = serving.map(CallerIdentity::id).orElse("");
        if (asker.isEmpty()) {
            return ToolResponse.error("CALLER_UNKNOWN", "the engine does not know who is asking, so it cannot tell which hires are yours",
                "ask from the session that started the hires");
        }
        String name = HireRegistry.shared().seatOfCaller(asker).orElse("main");
        Map<String, Object> answer = new LinkedHashMap<>(HireRegistry.shared().askTeam(asker, name, question, ASK_WAIT_MILLIS));
        answer.put("next", "Write one summary for the person of who is doing what, from these rows. Take every count from counts and from each"
            + " row's facts and write none of your own; an agent's words are only what its row says, and a row marked claim not backed is said so.");
        return ToolResponse.success(answer);
    }

    /**
     * 28h-bugfixes H27 (d): a lead widens the claim of a hire it runs, when that hire was refused a write outside it. Refused when the caller is
     * not above the hire, and when another running hire holds one of the files, naming it.
     */
    static ToolResponse widenTheClaim(JsonNode arguments, String callerId) {
        String hireId = arguments.path("hireId").asText("");
        if (hireId.isBlank()) {
            return ToolResponse.invalidParameter("hireId", "widen names the hire whose claim grows: the hireId its hire call answered");
        }
        String folder = arguments.path("workingDirectory").asText("");
        List<String> files = new ArrayList<>();
        for (JsonNode claim : arguments.path("claims")) {
            if (claim.asText().isBlank()) {
                continue;
            }
            Optional<String> file = folder.isBlank() && !Path.of(claim.asText()).isAbsolute() ? Optional.empty()
                : HireRegistry.shared().fileClaim(folder.isBlank() ? Path.of("/") : Path.of(folder), claim.asText());
            if (file.isEmpty()) {
                return ToolResponse.invalidParameter("claims", "a claim is the absolute path of a file or folder, or one relative to "
                    + "workingDirectory; '" + claim.asText() + "' is no path to one");
            }
            files.add(file.get());
        }
        if (files.isEmpty()) {
            return ToolResponse.invalidParameter("claims", "widen names the files or folders the hire's claim grows by");
        }
        Optional<String> refused = HireRegistry.shared().widen(callerId, hireId, files);
        if (refused.isPresent()) {
            return ToolResponse.error("CLAIM_REFUSED", "refused: " + refused.get(),
                "wait for the holder to end, which releases its claim, or let the hire do without that file");
        }
        return ToolResponse.success(Map.of("hireId", hireId, "claims", HireRegistry.shared().claimsOf(hireId)));
    }
}
