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

    /**
     * The registry that holds the hire tool, asked when an instruction is a correction for a worker whose run has ended (28h-bugfixes 2e
     * W10); it answers null where this tool was made to start nothing.
     */
    private final java.util.function.Supplier<ToolRegistry> registry;

    /** A team tool that starts nothing: an instruction reaches a running lead, and a worker whose run has ended cannot be continued. */
    public TeamTool() {
        this(() -> null);
    }

    /** @param registry the registry that holds the hire tool, through which a correction continues an ended worker */
    public TeamTool(java.util.function.Supplier<ToolRegistry> registry) {
        this.registry = registry;
    }

    @Override
    public String getName() {
        return "team";
    }

    @Override
    public String getDescription() {
        return "The team under you: ask what every hire is doing, widen or narrow the claims of one hire, instruct a running hire or correct"
            + " an ended hire's work, or replace a lead at its context limit (handover).\n\n"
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
            + " after that turn. A running worker takes it the same way (at once while it waits for a command of its own, else after its turn)"
            + " and then goes on with its work; refused when you are not above that hire, or when its brain takes no further turn. For a hire"
            + " whose run has ended"
            + " the text is a correction of its work: a run is started that continues that same worker in its own session, and the answer"
            + " names its hireId; refused when nothing is kept of that hire to continue (then hire the seat with fixes).\n"
            + "- team(action=\"handover\", hireId=\"...\", successorHireId=\"...\") replaces a lead that is at its context limit while its hires run:"
            + " the hires it started become the successor's (their reports come to it), the reports waiting for the old lead move to the successor,"
            + " and the old lead's plan is held by the successor. The answer lists the hires moved and which had already ended. Refused, moving"
            + " nothing, when the successor has ended or is a lead of another seat, when the lead is not yours, or when one lead is named twice.";
    }

    @Override
    public Map<String, Object> getInputSchema() {
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("action", Map.of("type", "string", "enum", List.of("ask", "widen", "narrow", "instruct", "handover"),
            "description", "ask: put question to every hire under you, answer-only; widen: grow the claims of your hire hireId;"
                + " narrow: shrink the claims of your hire hireId to claims; instruct: give the running hire hireId an instruction that opens a"
                + " working turn, or correct the work of the ended hire hireId;"
                + " handover: move the running hires, waiting reports and plan of your lead hireId to your lead successorHireId."));
        properties.put("successorHireId", Map.of("type", "string",
            "description", "handover: the hireId of the running lead of the same seat that takes over; it is not hireId."));
        properties.put("question", Map.of("type", "string",
            "description", "ask: what to ask the team, e.g. what are you doing?"));
        properties.put("hireId", Map.of("type", "string",
            "description", "widen, narrow: the hireId of your hire whose claims grow or shrink; instruct: the hireId of the running lead or"
                + " worker to instruct, or of an ended hire whose work is corrected."));
        properties.put("text", Map.of("type", "string",
            "description", "instruct: what the hire is to do, or the correction for an ended hire."));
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
            return instructOrCorrect(arguments, serving);
        }
        if ("handover".equals(action)) {
            return handOverTheLead(arguments, serving.map(CallerIdentity::id).orElse(""));
        }
        return ToolResponse.invalidParameter("action", "action must be ask, widen, narrow, instruct or handover");
    }

    /**
     * 28h-bugfixes 2e W10 (D13 item 6: a correction continues the worker who did the work). An instruction for a running hire goes to
     * its inbox as before. An instruction for a hire whose run has ended is a correction of its work: no turn can be opened in a program that
     * has ended, so the hire tool is asked, as the caller, to start a run that continues that worker's own session with the text as its
     * brief. Refused, naming the other way (a new agent, hired with {@code fixes}), when nothing is kept of the hire to continue, when the
     * caller is not above its lead, and when this tool was made to start nothing.
     */
    private ToolResponse instructOrCorrect(JsonNode arguments, Optional<CallerIdentity> serving) {
        String callerId = serving.map(CallerIdentity::id).orElse("");
        String hireId = arguments.path("hireId").asText("");
        String text = arguments.path("text").asText("");
        if (hireId.isBlank() || text.isBlank() || HireRegistry.shared().isRunningPlan(hireId)) {
            return instructTheLead(arguments, callerId);
        }
        String otherWay = "to give the correction to a new agent, hire the seat again with fixes=\"" + hireId + "\"";
        Optional<HireRegistry.Continuable> kept = HireRegistry.shared().continuableOf(hireId);
        ToolRegistry tools = registry.get();
        if (kept.isEmpty() || tools == null) {
            return ToolResponse.error("INSTRUCTION_REFUSED", "refused: hire " + hireId + " is not running, and nothing is kept of it that a correction"
                + " could continue (this engine did not run it, or it ended at its context limit, was stopped, or did not end clean)", otherWay);
        }
        if (!HireRegistry.shared().leadsOrIsAbove(callerId, kept.get().leadId())) {
            return ToolResponse.error("INSTRUCTION_REFUSED", "refused: only the lead of hire " + hireId + " ("
                + (kept.get().leadId().isEmpty() ? "nobody" : kept.get().leadId()) + ") or one above it corrects its work",
                "correct the work of a hire you hired, or one below you");
        }
        ToolResponse started;
        try {
            started = tools.callTool("hire", com.fasterxml.jackson.databind.node.JsonNodeFactory.instance.objectNode()
                .put("continues", hireId).put("brief", text), serving.orElse(CallerIdentity.IN_PROCESS));
        } catch (Exception failed) {
            return ToolResponse.error("INSTRUCTION_REFUSED", "refused: the run that continues hire " + hireId + " could not be started: " + failed,
                otherWay);
        }
        if (started == null || !started.isSuccess()) {
            return started == null ? ToolResponse.error("INSTRUCTION_REFUSED", "refused: the hire tool gave no answer", otherWay) : started;
        }
        Map<String, Object> answer = new LinkedHashMap<>();
        if (started.getData() instanceof Map<?, ?> data) {
            data.forEach((key, value) -> answer.put(String.valueOf(key), value));
        }
        answer.put("continues", hireId);
        answer.put("delivered", true);
        return ToolResponse.success(answer);
    }

    /**
     * 28hb-236 (b), decision 15: a lead at its context limit hands its running hires, their reports and its plan to a successor lead of the
     * same seat. The registry decides and moves nothing when it refuses. The answer lists the hires moved by name and plan id, says which of
     * them had already ended, and lists the reports that moved with them.
     */
    static ToolResponse handOverTheLead(JsonNode arguments, String callerId) {
        String lead = arguments.path("hireId").asText("");
        if (lead.isBlank()) {
            return ToolResponse.invalidParameter("hireId", "handover names the lead being replaced: the hireId its hire call answered");
        }
        String successor = arguments.path("successorHireId").asText("");
        if (successor.isBlank()) {
            return ToolResponse.invalidParameter("successorHireId", "handover names the lead that takes over: the hireId its hire call answered");
        }
        HireRegistry.HandOver done = HireRegistry.shared().handOver(callerId, lead, successor);
        if (done.refusal().isPresent()) {
            return ToolResponse.error("HANDOVER_REFUSED", "refused: " + done.refusal().get(),
                "hand over to a running lead of the same seat that you hired, and name two different leads");
        }
        List<Map<String, Object>> hires = new ArrayList<>();
        for (HireRegistry.MovedHire moved : done.hires()) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("hire", moved.label());
            row.put("planId", moved.planId());
            row.put("ended", moved.ended());
            row.put("note", moved.ended() ? "already ended: only its report is still to come, and it comes to the successor"
                : "still running: its report comes to the successor");
            hires.add(row);
        }
        List<Map<String, Object>> reports = new ArrayList<>();
        for (HireRegistry.MovedReport moved : done.reports()) {
            reports.add(new LinkedHashMap<>(Map.of("from", moved.from(), "planId", moved.planId())));
        }
        Map<String, Object> plan = new LinkedHashMap<>();
        plan.put("planId", done.plan());
        plan.put("heldBy", successor);
        done.steps().ifPresent(steps -> plan.put("steps", steps[0] + " of " + steps[1] + " passed"));
        done.lastCheck().ifPresent(check -> plan.put("lastCheck", check));
        long ended = done.hires().stream().filter(HireRegistry.MovedHire::ended).count();
        Map<String, Object> answer = new LinkedHashMap<>();
        answer.put("hireId", lead);
        answer.put("successorHireId", successor);
        answer.put("hires", hires);
        answer.put("reports", reports);
        answer.put("plan", plan);
        answer.put("summary", done.hires().size() + " hire(s) moved to " + successor + ", " + ended + " of them already ended; "
            + done.reports().size() + " waiting report(s) moved; the plan " + done.plan() + " is held by " + successor + " from now on");
        return ToolResponse.success(answer);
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
     * waiting lead takes the instruction at once, one inside a turn after that turn. 28h-bugfixes 2e W12: a running hire that is no lead
     * takes it the same way while its run takes turns, and then goes on with its own work.
     */
    static ToolResponse instructTheLead(JsonNode arguments, String callerId) {
        String hireId = arguments.path("hireId").asText("");
        if (hireId.isBlank()) {
            return ToolResponse.invalidParameter("hireId", "instruct names the hire to instruct: the hireId its hire call answered");
        }
        String text = arguments.path("text").asText("");
        if (text.isBlank()) {
            return ToolResponse.invalidParameter("text", "instruct says what the hire is to do, for example text=\"write the failing test first\"");
        }
        Optional<String> refused = HireRegistry.shared().instruct(callerId, hireId, text);
        if (refused.isPresent()) {
            return ToolResponse.error("INSTRUCTION_REFUSED", "refused: " + refused.get(),
                "instruct a hire you hired, or one below you, while its run lasts; to ask what it is doing use action=ask");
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
