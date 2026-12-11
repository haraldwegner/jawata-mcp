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
 * {@code widen} grows the claims of one hire under the caller, and {@code narrow} (28hb-234) shrinks them, and {@code instruct} (28hb-234 F2)
 * gives a lead under the caller an instruction that opens a working turn of its own, where {@code ask} is answer-only. {@code ask} and
 * {@code widen} lived in the hire tool as actions; the hire tool now only hires.
 */
public final class TeamTool implements Tool {

    @Override
    public String getName() {
        return "team";
    }

    @Override
    public String getDescription() {
        return "The team under you: ask what every hire is doing, widen or narrow the claims of one hire, or instruct a lead.\n\n"
            + "USAGE:\n"
            + "- team(action=\"ask\", question=\"...\") asks every hire under you what it is doing: a waiting lead answers in its own words,"
            + " a working hire is answered from what ran; it starts no hire. ask is answer-only: the lead does no work for it.\n"
            + "- team(action=\"widen\", hireId=\"...\", claims=[...] [, workingDirectory=\"...\"]) grows the claims of a hire under you;"
            + " refused, naming the holder, while another running hire holds one; a hire writes only inside its claims.\n"
            + "- team(action=\"narrow\", hireId=\"...\", claims=[...] [, workingDirectory=\"...\"]) shrinks the claims of a hire under you to"
            + " exactly these paths and frees the rest for other hires; refused, naming the holder, while a hire under that hire holds a path"
            + " that would be dropped, and for a path the hire does not hold now (use widen to add one).\n"
            + "- team(action=\"instruct\", hireId=\"...\", text=\"...\") hands a lead you hired, or one below you, an instruction that opens a"
            + " working turn: the lead does it with its own tools and hires if it needs hires. A waiting lead takes it at once, one inside a turn"
            + " after that turn; refused when you are not above that lead, when the hire is no lead, or when its run has ended.";
    }

    @Override
    public Map<String, Object> getInputSchema() {
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("action", Map.of("type", "string", "enum", List.of("ask", "widen", "narrow", "instruct"),
            "description", "ask: put question to every hire under you, answer-only; widen: grow the claims of your hire hireId;"
                + " narrow: shrink the claims of your hire hireId to claims; instruct: give the lead hireId an instruction that opens a working turn."));
        properties.put("question", Map.of("type", "string",
            "description", "ask: what to ask the team, e.g. what are you doing?"));
        properties.put("hireId", Map.of("type", "string",
            "description", "widen, narrow: the hireId of your hire whose claims grow or shrink; instruct: the hireId of the lead to instruct."));
        properties.put("text", Map.of("type", "string",
            "description", "instruct: what the lead is to do."));
        properties.put("claims", Map.of("type", "array", "items", Map.of("type", "string"),
            "description", "widen: paths of the files or folders the hire may now change; narrow: the paths it keeps, all it may change from now on."));
        properties.put("workingDirectory", Map.of("type", "string",
            "description", "widen, narrow: the folder relative claims are read against."));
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
        if ("narrow".equals(action)) {
            return narrowTheClaim(arguments, serving.map(CallerIdentity::id).orElse(""));
        }
        if ("instruct".equals(action)) {
            return instructTheLead(arguments, serving.map(CallerIdentity::id).orElse(""));
        }
        return ToolResponse.invalidParameter("action", "action must be ask, widen, narrow or instruct");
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
        return changeTheClaim(arguments, callerId, false);
    }

    /**
     * 28hb-234 F1: a lead narrows the claim of a hire it runs to the paths given, the other way round from {@link #widenTheClaim}; a path the hire
     * holds that none of them covers is freed for other hires. Refused when the caller is not above the hire, when a hire under that hire holds a
     * dropped path (naming the holder), and when a given path is not inside the claims the hire holds now. Sprint claims stay.
     */
    static ToolResponse narrowTheClaim(JsonNode arguments, String callerId) {
        return changeTheClaim(arguments, callerId, true);
    }

    /**
     * 28hb-234 F2: a lead gives the lead it hired, or one below it, an instruction that opens a working turn of that lead, where {@code ask} only
     * gets an answer. The registry decides: refused when the caller is not above the lead, when the hire is no lead or its run has ended. A
     * waiting lead takes the instruction at once, one inside a turn after that turn.
     */
    static ToolResponse instructTheLead(JsonNode arguments, String callerId) {
        String hireId = arguments.path("hireId").asText("");
        if (hireId.isBlank()) {
            return ToolResponse.invalidParameter("hireId", "instruct names the lead to instruct: the hireId its hire call answered");
        }
        String text = arguments.path("text").asText("");
        if (text.isBlank()) {
            return ToolResponse.invalidParameter("text", "instruct says what the lead is to do, for example text=\"write the failing test first\"");
        }
        Optional<String> refused = HireRegistry.shared().instruct(callerId, hireId, text);
        if (refused.isPresent()) {
            return ToolResponse.error("INSTRUCTION_REFUSED", "refused: " + refused.get(),
                "instruct a lead you hired, or one below you, while its run lasts; to ask what it is doing use action=ask");
        }
        return ToolResponse.success(Map.of("hireId", hireId, "delivered", true));
    }

    /** What widening and narrowing share: the hire and the paths are read the same way, the registry decides, and the answer is the claims now held. */
    private static ToolResponse changeTheClaim(JsonNode arguments, String callerId, boolean narrow) {
        String verb = narrow ? "narrow" : "widen";
        String hireId = arguments.path("hireId").asText("");
        if (hireId.isBlank()) {
            return ToolResponse.invalidParameter("hireId", verb + " names the hire whose claim " + (narrow ? "shrinks" : "grows")
                + ": the hireId its hire call answered");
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
            return ToolResponse.invalidParameter("claims", verb + " names the files or folders the hire's claim "
                + (narrow ? "shrinks to" : "grows by"));
        }
        Optional<String> refused = narrow ? HireRegistry.shared().narrow(callerId, hireId, files)
            : HireRegistry.shared().widen(callerId, hireId, files);
        if (refused.isPresent()) {
            return ToolResponse.error("CLAIM_REFUSED", "refused: " + refused.get(),
                "wait for the holder to end, which releases its claim, or let the hire do without that file");
        }
        return ToolResponse.success(Map.of("hireId", hireId, "claims", HireRegistry.shared().claimsOf(hireId)));
    }
}
