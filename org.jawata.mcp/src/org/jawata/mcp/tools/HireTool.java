package org.jawata.mcp.tools;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Supplier;

import org.jawata.core.host.HostProcesses;
import org.jawata.mcp.engine.SeatSettings;
import org.jawata.mcp.engine.SettingKeys;
import org.jawata.mcp.execution.AcpBrainSession;
import org.jawata.mcp.execution.AcpBrainSession.Program;
import org.jawata.mcp.execution.BrainDialect;
import org.jawata.mcp.execution.Continuation;
import org.jawata.mcp.execution.EndedWork;
import org.jawata.mcp.execution.Hire;
import org.jawata.mcp.execution.HireRegistry;
import org.jawata.mcp.execution.HireRegistry.Ended;
import org.jawata.mcp.execution.HireRegistry.Event;
import org.jawata.mcp.execution.HireRegistry.Registration;
import org.jawata.mcp.execution.HireSite;
import org.jawata.mcp.execution.HiredBrain;
import org.jawata.mcp.execution.HiredRun;
import org.jawata.mcp.execution.HiredRun.Proposal;
import org.jawata.mcp.execution.Hirer;
import org.jawata.mcp.execution.Instructions;
import org.jawata.mcp.execution.Observer;
import org.jawata.mcp.execution.RunEffects;
import org.jawata.mcp.execution.SeatHire;
import org.jawata.mcp.execution.SeatSettingsService;
import org.jawata.mcp.execution.SeatTree;
import org.jawata.mcp.execution.SeatTree.Loaded;
import org.jawata.mcp.execution.SelfEndpoint;
import org.jawata.mcp.execution.ToolGateRunner;
import org.jawata.mcp.execution.TreeAttribution;
import org.jawata.mcp.execution.WriteContainment;
import org.jawata.mcp.knowledge.ExperienceRetrieval.AreaMap;
import org.jawata.mcp.knowledge.ExperienceStore;
import org.jawata.mcp.knowledge.LearnerEventStore;
import org.jawata.mcp.learn.GatedStep;
import org.jawata.mcp.learn.LearnerEvent;
import org.jawata.mcp.learn.PlanLedger;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.mcp.runtime.RuntimeArtifactStore;
import org.jawata.spi.host.EngineSettings;
import org.jawata.spi.lang.SourceUnits;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * One seat hires another: the front door onto {@link HiredRun} (Sprint 28g S16, C16).
 *
 * <p>This is the production caller the capability had been missing. {@code HiredRun.issue} had
 * seven callers and every one was a test — filed as S16-5 — so the hire path could be driven and
 * nothing in the live process could reach it. C16's first clause is what wires it: <i>the PM seat
 * hires the cataloguer, named hirer, named hired, not a script, and that run goes end to end —
 * brief issued, gates run, result journalled.</i></p>
 *
 * <h2>Why a tool and not a scheduler entry</h2>
 *
 * <p>Because the hirer is an AGENT. {@code SeatScheduler} already fires a seat with nobody
 * present, which is the unattended case; this is the other one — a seat that has read a ledger,
 * formed a judgement and decided to delegate. The PM seat's own stance ends by emitting a brief
 * and says plainly <i>"if the right next step is an edit, you say which operation on which symbol
 * and hand it to an engineer or a seat"</i>. Handing it over is this call. Hiring is not editing,
 * which is why a seat forbidden to write code may still do it.</p>
 *
 * <h2>The hired seat's own file IS the hire</h2>
 *
 * <p>{@code seatFile} is required and nothing is discovered. The brain, the model, the tools the
 * brain may attach come from that file's frontmatter through
 * {@link SeatHire#read}, so changing which brain a seat uses is an edit to a settings file and
 * never a product edit — which is C16's own clause, met by construction rather than by assertion.
 * A resident guessing where a client keeps its seat files would be guessing at a layout that
 * differs per client, and the caller executing a seat already knows where its own came from.</p>
 *
 * <h2>What this call is NOT</h2>
 *
 * <p>It does NOT wait for the hire (Sprint 28h, Stage 24, D55). The hire runs on the engine's own
 * thread, under no limit of time or cost (28h z132), and the call answers as soon as the
 * plan is open with the hire's id and name and no result. The result reaches the seat that hired
 * as a new turn, so a caller whose own request times out after a minute no longer makes a long
 * hire fail, and the record still lands, because the journal write is the hire's, not the
 * caller's.</p>
 */
public class HireTool extends NeutralTool {

    /*
     * THERE IS NO `binary` INPUT, AND THE REASON IS A DEFECT THIS TOOL SHIPPED FOR ONE HOUR.
     *
     * The first version published one, defaulted per brain, documented as "give an absolute path
     * when the CLI is installed somewhere else". It was INERT: HiredBrain.hire builds its command
     * as `new HostCommand(dialect.command(prompt, tools), base.workingDirectory(), ...)` and says
     * so in its own comment — "the dialect owns argv; the caller owns where and with what
     * environment" — so base.argv() is DISCARDED and the dialect's own binary is what runs.
     *
     * WHAT THAT COST, measured rather than imagined: a front-door probe pointed `binary` at a
     * harmless shell stand-in, the input was ignored, and the resident spawned the REAL claude in
     * the developer's own repository — 54 tool steps, $1.28, exit 1 — which by its own output
     * recorded job rows into the live knowledge store. The unit test could not have caught it: its
     * spy replaces the PROCESS, so it asserts the argv the dialect would ASK FOR and then runs a
     * stand-in whatever argv[0] said.
     *
     * So the input is GONE rather than fixed, for two reasons. Honouring it would mean `hire`
     * running an arbitrary executable named in a tool ARGUMENT with a brain's flags appended — an
     * execution surface held by any agent that can call this tool. And the override already has a
     * home that is a settings file rather than a call: every dialect takes its binary as a
     * constructor parameter, and SeatHire.dialect() is the one place that chooses it. A seat's
     * frontmatter is where "which executable" belongs, and a `binary:` field there would be read
     * by the same reader that already reads the brain and the model.
     *
     * A PROBE THAT MUST NOT SPEND A BRAIN SUBSTITUTES AT THE OS LEVEL instead — a directory on
     * PATH holding an executable of the brain's own name. That is where "which claude" is decided
     * for every other program on the machine, and it needs no product surface at all.
     */

    /** Reads a journal row's payload back into an object for the answer (S16-27). */
    private static final ObjectMapper JSON = new ObjectMapper();

    private final HostProcesses host;
    private final RuntimeArtifactStore artifacts;
    private final PlanLedger plans;
    private final Supplier<LearnerEventStore> journal;
    private final Supplier<ToolRegistry> registry;

    /**
     * The resident's own endpoint, asked per call and answering NULL when there is none — on stdio,
     * or before the transport is listening. A Claude hire given an endpoint starts with only this
     * resident as its MCP server; without one it keeps the user's own setup. See {@link SelfEndpoint}.
     */
    private final Supplier<SelfEndpoint> self;

    /** Where the accepted rules that bind a hired seat are read from, per hire (D45). */
    private final Supplier<ExperienceStore> rules;

    /** Nullable: the area's jobs for a brief, handed to every run this tool conducts for a seat that changes code (S14, D16). */
    private final java.util.function.Function<String, org.jawata.mcp.knowledge.ExperienceRetrieval.AreaMap> area;

    /**
     * The host setting that names, per brain, the program that speaks ACP: {@code {"claude-code":{"command":[...],"env":{...}},...}}. A brain
     * without an entry is started the way it always was, by its own dialect's command line.
     */
    public static final String BRAINS_SETTING = Hirer.BRAINS_SETTING;

    private final Supplier<EngineSettings> settings;

    /** The loaded languages' source units, asked per hire for whether a file is test code; a SUPPLIER that may answer null while none is loaded (28h-C27-24). */
    private final Supplier<SourceUnits> sourceUnits;
    /** The project record of the chat a hire is made in, read for the chat's release order (28i 1.9 (a), I6a); a chat the supplier does not know answers null. */
    private final Function<String, org.jawata.mcp.learn.ProjectRecord> recordOfChat;

    /** Where the seats sealed in the engine are read from: the engine's own bundle, unless a test of a plain JVM hands in a folder (K8). */
    private volatile org.jawata.mcp.execution.SealedSource sealedSource = org.jawata.mcp.execution.SealedSource.bundleOf(SeatSettingsService.class);

    /** A hire with no endpoint of its own to hand the brain — the stdio resident's case. */
    public HireTool(HostProcesses host,
            RuntimeArtifactStore artifacts, PlanLedger plans,
            Supplier<LearnerEventStore> journal, Supplier<ToolRegistry> registry) {
        this(host, artifacts, plans, journal, registry, () -> null);
    }

    /**
     * @param journal a SUPPLIER that may answer NULL, because the journal is conditional: it rides
     *     the experience store's H2 file, and a degraded resident has a non-H2 store and therefore
     *     no journal at all. The alternative was to register this tool only where the journal
     *     exists — which hides the degradation on the one channel a client cannot see, so the tool
     *     is always published and REFUSES with the reason instead.
     * @param registry a SUPPLIER because the cycle is real — this tool lives in the registry and
     *     its gates run through it. {@link ToolGateRunner} is built per call from whatever the
     *     supplier answers, so a tool registered after this one is still a reachable gate.
     * @param self the resident's own endpoint, a SUPPLIER that may answer null for the same reason
     *     the journal's may: whether this resident has one is known only once its transport listens.
     */
    public HireTool(HostProcesses host,
            RuntimeArtifactStore artifacts, PlanLedger plans,
            Supplier<LearnerEventStore> journal, Supplier<ToolRegistry> registry,
            Supplier<SelfEndpoint> self) {
        this(host, artifacts, plans, journal, registry, self, () -> null, () -> key -> java.util.Optional.empty(), null, () -> null);
    }

    /** As the full constructor, with no project record of any chat: a hire of the release manager is then refused for want of an order. */
    public HireTool(HostProcesses host,
            RuntimeArtifactStore artifacts, PlanLedger plans,
            Supplier<LearnerEventStore> journal, Supplier<ToolRegistry> registry,
            Supplier<SelfEndpoint> self, Supplier<ExperienceStore> rules, Supplier<EngineSettings> settings,
            Function<String, AreaMap> area, Supplier<SourceUnits> sourceUnits) {
        this(host, artifacts, plans, journal, registry, self, rules, settings, area, sourceUnits, chat -> null);
    }

    /**
     * @param rules where the accepted rules a hired seat is bound by are read (Sprint 28g D45): a
     *     SUPPLIER that may answer null, for the same reason the journal's may — a degraded resident
     *     has no store, and a hire still goes ahead without its rules.
     * @param settings the host's settings, read per call (the brains' programs and the cap on running hires)
     * @param area what the catalogue says about the ground a brief is about (Sprint 28h S14, D16), burned into the prompt of a seat that
     *     changes code; null for none, and a hire then carries no ground
     * @param sourceUnits the loaded languages' source units, a SUPPLIER that may answer null while no language is loaded: the test-first check
     *     of a worker's writes asks them whether a file is test code before it falls back to a path rule (28h-C27-24)
     * @param recordOfChat the project record of a chat, by the chat's root key; it answers the release order that alone lets the release manager
     *     be hired (28i 1.9 (a), I6a); a chat it does not know answers null, which is no order
     */
    public HireTool(HostProcesses host,
            RuntimeArtifactStore artifacts, PlanLedger plans,
            Supplier<LearnerEventStore> journal, Supplier<ToolRegistry> registry,
            Supplier<SelfEndpoint> self, Supplier<ExperienceStore> rules, Supplier<EngineSettings> settings,
            Function<String, AreaMap> area, Supplier<SourceUnits> sourceUnits,
            Function<String, org.jawata.mcp.learn.ProjectRecord> recordOfChat) {
        this.recordOfChat = recordOfChat == null ? chat -> null : recordOfChat;
        this.area = area;
        this.rules = rules == null ? () -> null : rules;
        this.settings = settings == null ? () -> key -> java.util.Optional.empty() : settings;
        this.sourceUnits = sourceUnits == null ? () -> null : sourceUnits;
        if (host == null || artifacts == null || plans == null || journal == null
                || registry == null) {
            throw new IllegalArgumentException("a hire needs a host to spawn on, somewhere to put"
                + " the artifact, a plan to gate against, a journal to land in, and a registry to"
                + " run the gates through — a hire missing any of them would report a run nobody"
                + " can audit");
        }
        this.host = host;
        this.artifacts = artifacts;
        this.plans = plans;
        this.journal = journal;
        this.registry = registry;
        this.self = self == null ? () -> null : self;
        // Phase 1b H3: a running hire's facts carry how many steps of its plan passed, read from the ledger this tool gates against
        HireRegistry.shared().readStepsWith(planId -> {
            org.jawata.mcp.step.PlanId id = new org.jawata.mcp.step.PlanId(planId);
            int total = plans.steps(id).size();
            return total == 0 ? java.util.Optional.empty() : java.util.Optional.of(new int[] {plans.passedOutcomes(id).size(), total});
        });
    }

    /**
     * What a hire's test-first check asks whether a file is test code (28h-C27-24): the language's own answer from its loaded model, read at the
     * moment of the ask. A path in full is asked as it is, a relative one from the folder the hire worked in, and a place the model does not hold
     * (no language loaded, a project the engine has not loaded, a file that is no source of one) answers empty, which leaves it to the path rule.
     */
    private java.util.function.Function<String, Optional<Boolean>> modelSaysTest(HireSite base) {
        return path -> {
            SourceUnits units = sourceUnits.get();
            if (units == null) {
                return Optional.empty();
            }
            try {
                Path named = Path.of(path);
                return units.isTest(named.isAbsolute() || base.workingDirectory() == null ? named : base.workingDirectory().resolve(named));
            } catch (InvalidPathException unusual) {
                return Optional.empty();
            }
        };
    }

    @Override
    public String getName() {
        return "hire";
    }

    @Override
    public String getDescription() {
        return """
            One seat hires another to do a slice of work; the run is recorded.

            USAGE: hire(seat="cataloguer", task="describing the execution package", brief="...", steps=[...], workingDirectory="...")

            Name the seat; its own file sets brain, model and tools. hirer is known from your session.
            steps are the gates, run after the brain answers; a gate that did not answer is reported so.
            steps: at least one gate; a hire with none is refused.
            ANSWERS AT ONCE with {hireId, state: running} and no result. The report comes back later as a new
            turn of the hiring seat (or ask hire_wait): start parallel hires, then end your turn. A hire has no
            limit of time, cost or number of calls.
            A claim overlapping a running hire's is refused.
            """;
    }

    @Override
    public Map<String, Object> getInputSchema() {
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("hirer", Map.of("type", "string",
            "description", "Omit unless the engine does not know you."));
        properties.put("seat", Map.of("type", "string",
            "description", "Seat name, e.g. test-manager."));
        properties.put("seatFile", Map.of("type", "string",
            "description", "Only for a seat not in the engine's seats folder."));
        properties.put("task", Map.of("type", "string",
            "description", "What this hire works on, in a few words of yours, e.g. implementing compaction size. Its card shows it. REQUIRED."));
        properties.put("brief", Map.of("type", "string",
            "description", "Given to the hired brain verbatim."));
        properties.put("steps", Map.of("type", "array",
            "description", "REQUIRED: at least one gate; a hire with none is refused. "
                + "Gates in order: jawata tool calls {tool, arguments[, expect]}. A search gate passes on at least one "
                + "match unless expect {\"matches\": N} says otherwise.",
            "items", Map.of("type", "object", "properties", Map.of(
                "tool", Map.of("type", "string"),
                "arguments", Map.of("type", "object"),
                "expect", Map.of("type", "object", "description", "{\"matches\": N}, or {\"changed\": true|false} for lookup git_diff "
                    + "only (unstaged changes of tracked files).")))));
        properties.put("instructionsFrom", Map.of("type", "string",
            "description", "Plan id of the pm/chief-engineer hire whose instructions this one carries out (scores them)."));
        properties.put("fixes", Map.of("type", "string",
            "description", "Plan id of an earlier hire this one corrects; this hire is a new agent with a clean session, which starts from that hire's report when it reached its size."));
        properties.put("fresh", Map.of("type", "boolean",
            "description", "Start a clean session (default false; a hire continues no session unless it names continues)."));
        properties.put("continues", Map.of("type", "string",
            "description", "Plan id of an ended hire of yours: the same worker goes on with brief as a correction of its work, which must name a file the"
                + " worker changed; seat, folder, claims and checks are taken from that hire. Up to 80 % of the seat's size it goes on in the worker's own"
                + " session, above that in a new session filled from the engine's record of the worker. A hire that names no continues continues no"
                + " session. team(action=instruct) on an ended worker does this."));
        properties.put("observerSeatFile", Map.of("type", "string",
            "description", "With instructionsFrom: observer seat file that judges steps not run as written."));
        properties.put("boardFile", Map.of("type", "string",
            "description", "Sprint ...-plan.md whose plan board is redrawn."));
        properties.put("claims", Map.of("type", "array", "items", Map.of("type", "string"),
            "description", "Paths of the files or folders this hire changes."));
        properties.put("workingDirectory", Map.of("type", "string",
            "description", "Where the brain runs, reads and may write. REQUIRED."));
        properties.put("audit", Map.of("type", "object",
            "description", "Only for a spec-auditor hire: the audit it stands for. When the hire ends the engine writes it into the project record with the hire's id.",
            "properties", Map.of(
                "checkpoint", Map.of("type", "string", "description", "The checkpoint, for gate CHECKPOINT only."),
                "gate", Map.of("type", "string", "description", "RAW_SPEC, SPEC_PLAN or CHECKPOINT."),
                "phase", Map.of("type", "string", "description", "With gate SPEC_PLAN only: the phase of the sprint whose own plan is audited; without it the sprint's plan."),
                "sprint", Map.of("type", "string", "description", "The sprint the audit is of."))));
        // seat, task, brief and workingDirectory are required of a hire too, and it refuses each one missing by name; only steps is listed here
        return Map.of(
            "type", "object",
            "properties", properties,
            "required", List.of("steps"));
    }

    /**
     * The names of the inputs this tool reads — the keys of its own published schema, so the
     * refusal of an unread argument and the schema a client is shown cannot disagree.
     *
     * @return the property names of {@link #getInputSchema()}
     */
    @SuppressWarnings("unchecked")
    private Set<String> schemaProperties() {
        return ((Map<String, Object>) getInputSchema().get("properties")).keySet();
    }

    /**
     * A hire does not need a loaded project, and its GATES answer for themselves: refusing the whole hire with
     * {@code PROJECT_NOT_LOADED} would tell a reader nothing about the brain, the brief or the gates. The brain runs, each gate
     * reports whether it could answer, and a gate that needed a project says so in its own row. That is the difference between one
     * refusal standing in for a run and a record of a run that happened.
     */
    @Override
    public ToolResponse execute(JsonNode arguments) {
        // 28h-bugfixes 2e W10: a hire that continues an ended worker is that worker's own call again, with the correction as its brief
        if (arguments != null && !arguments.path("continues").asText("").isBlank()) {
            Object continued = theCallContinued(arguments, org.jawata.mcp.models.CallerIdentity.serving());
            if (continued instanceof ToolResponse refused) {
                return withNoFilesChanged(refused);
            }
            JsonNode itsOwnCall = (JsonNode) continued;
            return withNoFilesChanged(startInBackground(itsOwnCall, new HireCall(itsOwnCall, org.jawata.mcp.models.CallerIdentity.serving())));
        }
        // The caller is read here, on the thread the call arrived on: a hire started on an engine thread would find no caller there.
        HireCall call = new HireCall(arguments, org.jawata.mcp.models.CallerIdentity.serving());
        String action = arguments == null ? "hire" : arguments.path("action").asText("hire");
        if ("ask".equals(action) || "widen".equals(action)) {
            return withNoFilesChanged(ToolResponse.invalidParameter("action", "this tool only hires; use the team tool: team(action=\"ask\", question=...) "
                + "or team(action=\"widen\", hireId=..., claims=[...])"));
        }
        return withNoFilesChanged(startInBackground(arguments, call));
    }

    /**
     * The call that continues an ended worker (28h-bugfixes 2e W10, D13 item 6: a correction continues the worker who did the work): that
     * worker's own call, so its seat, folder, claims and checks, with the brief of this call as the correction and without the words that
     * ask for a new agent. Answers a refusal, as a {@link ToolResponse}, when the call names no correction, when the worker is still
     * running, when nothing is kept of it, or when the caller is not its lead or above it.
     */
    private static Object theCallContinued(JsonNode arguments, Optional<org.jawata.mcp.models.CallerIdentity> serving) {
        String plan = arguments.path("continues").asText("").strip();
        String correction = arguments.path("brief").asText("");
        String otherWay = "to give the correction to a new agent, hire the seat again with fixes=\"" + plan + "\"";
        if (correction.isBlank()) {
            return ToolResponse.invalidParameter("brief", "a hire that continues another names the correction as its brief");
        }
        if (HireRegistry.shared().isRunningPlan(plan)) {
            return ToolResponse.error("PRECONDITION_NOT_MET", "refused: hire " + plan + " is still running; its work is corrected when it has reported",
                "wait for its report, or ask what it is doing with team(action=\"ask\")");
        }
        Optional<EndedWork> kept = HireRegistry.shared().endedWorkOf(plan);
        if (kept.isEmpty()) {
            return ToolResponse.error("PRECONDITION_NOT_MET", "refused: nothing is kept of hire " + plan + " that a correction could continue (this"
                + " engine did not run it)", otherWay);
        }
        if (!HireRegistry.shared().leadsOrIsAbove(serving.map(org.jawata.mcp.models.CallerIdentity::id).orElse(""), kept.get().leadId())) {
            return ToolResponse.error("PRECONDITION_NOT_MET", "refused: only the lead of hire " + plan + " or one above it corrects its work",
                "correct the work of a hire you hired, or one below you");
        }
        // 2f S6 (b): a correction whose files share none with the files the worker changed is the fresh hire's, and the sentence names it. The seat's
        // size is not known here, and the refusal does not depend on it: the size is asked again where the seat is read, in hire.
        List<String> named = new ArrayList<>();
        arguments.path("claims").forEach(claim -> named.add(claim.asText()));
        if (kept.get().continuedBy(correction, named, SIZE_NOT_YET_KNOWN, System.currentTimeMillis()) instanceof Continuation.Refused refused) {
            return ToolResponse.error("PRECONDITION_NOT_MET", "refused: " + refused.sentence(), otherWay);
        }
        com.fasterxml.jackson.databind.node.ObjectNode call = kept.get().call().deepCopy();
        call.remove(List.of("fixes", "fresh"));
        if (named.stream().anyMatch(claim -> !claim.isBlank())) {
            // the claims the correction names replace the worker's for it
            call.set("claims", arguments.path("claims").deepCopy());
        }
        call.put("brief", correction);
        call.put("task", arguments.path("task").asText("").isBlank() ? "a correction of " + kept.get().name() + "'s work" : arguments.path("task").asText());
        call.put("continues", plan);
        return call;
    }

    /**
     * The one place every refusal of this tool passes (2d fix engine E1b, S4): an error answer whose data does not name {@code changedFileCount}
     * is given 0 beside the data it already has, because a hire that was refused, or whose start failed, changed nothing and a reader of the
     * answer is told that as a number. The error keeps its code, message, hint, reason and next step. A success is left as it is: the
     * acknowledgement of a hire that is running is not an ended hire's answer.
     */
    private static ToolResponse withNoFilesChanged(ToolResponse answer) {
        if (answer.isSuccess() || answer.getError() == null || (answer.getData() != null && !(answer.getData() instanceof Map))) {
            return answer;
        }
        Map<String, Object> data = new LinkedHashMap<>();
        if (answer.getData() instanceof Map<?, ?> given) {
            given.forEach((key, value) -> data.put(String.valueOf(key), value));
        }
        if (data.containsKey("changedFileCount")) {
            return answer;
        }
        data.put("changedFileCount", 0);
        return answer.withData(data);
    }

    /** The number of changed files a refused or failed hire's answer names in its data, and 0 when it names none: nothing was looked at then. */
    private static int changedFileCountOf(ToolResponse failed) {
        return failed.getData() instanceof Map<?, ?> data && data.get("changedFileCount") instanceof Number count ? count.intValue() : 0;
    }

    /** The folder a hire call names for the hire to run in (2e W14: a relative path of its brief is read against it); null when it names none. */
    private static java.nio.file.Path folderNamedBy(JsonNode arguments) {
        String folder = arguments == null ? "" : arguments.path("workingDirectory").asText("");
        try {
            return folder.isBlank() ? null : java.nio.file.Path.of(folder.strip());
        } catch (java.nio.file.InvalidPathException notAPath) {
            return null;
        }
    }

    /** The keys of the projects the gates' registry has loaded, as its project tool lists them; empty when it cannot say, which refuses nothing. */
    private static Set<String> loadedProjectKeys(ToolRegistry known) {
        ToolResponse listed;
        try {
            listed = known.callTool("project", JSON.createObjectNode().put("action", "list"), org.jawata.mcp.models.CallerIdentity.IN_PROCESS);
        } catch (Exception noProjectTool) {
            return Set.of();
        }
        if (listed == null || !listed.isSuccess() || listed.getData() == null) {
            return Set.of();
        }
        Set<String> keys = new java.util.HashSet<>();
        JSON.valueToTree(listed.getData()).path("projects").forEach(project -> {
            String key = project.path("projectKey").asText("");
            if (!key.isEmpty()) {
                keys.add(key);
            }
        });
        return keys;
    }

    /**
     * The host setting that names the least free memory, in MB, a new hire is admitted on (28h Stage 27, z29): each hire starts an agent process of
     * its own and runs builds and tests, so a machine out of memory swaps and dies, as it did with a single agent. Zero or less switches the check off.
     */
    public static final String MIN_FREE_MEMORY_SETTING = "jawata.hire.minFreeMemoryMb";

    private static final long DEFAULT_MIN_FREE_MEMORY_MB = 1024;

    /**
     * The host setting that names how many seconds a running hire may show no sign of life before the engine stops it (28h Stage 27, z28, the second
     * ceiling), after the first one (a client that asks {@code hire_wait} is told it is stalled). Zero or less switches the stop off.
     */
    public static final String STALL_STOP_SETTING = "jawata.hire.stallStopSeconds";

    private static final long DEFAULT_STALL_STOP_SECONDS = 1200;

    /**
     * The host setting that names how many seconds a running hire may show no sign of life before it is told as stalled (28h Stage 27, z28, the
     * first ceiling): its card says stalled and the brain that started it is told. It comes before the stop ceiling; absent, not a number or not
     * above zero, it is {@value HireRegistry#STALLED_AFTER_SECONDS} seconds.
     */
    public static final String STALL_SETTING = "jawata.hire.stallSeconds";

    /** The first ceiling the host's setting names, or the default when it names none that can be used. */
    static long quietCeilingOf(java.util.Optional<String> setting) {
        return setting.map(text -> {
            try {
                long seconds = Long.parseLong(text.strip());
                return seconds > 0 ? seconds : HireRegistry.STALLED_AFTER_SECONDS;
            } catch (NumberFormatException notANumber) {
                return HireRegistry.STALLED_AFTER_SECONDS;
            }
        }).orElse(HireRegistry.STALLED_AFTER_SECONDS);
    }

    private static final java.util.concurrent.atomic.AtomicLong STALL_CEILING = new java.util.concurrent.atomic.AtomicLong(0);

    private static final java.util.concurrent.atomic.AtomicBoolean WATCHING = new java.util.concurrent.atomic.AtomicBoolean();

    /**
     * Records the stall ceiling the host set, which the watchdog reads on every tick, and starts the watchdog the first time: one daemon thread of the
     * engine that asks the registry every half minute to stop what has been quiet past the ceiling, so a hire that goes quiet is never left running
     * for ever. Asked on every hire, so a changed setting takes effect with the next hire.
     */
    static void watchForStalls(long ceilingSeconds) {
        STALL_CEILING.set(ceilingSeconds);
        if (WATCHING.compareAndSet(false, true)) {
            java.util.concurrent.ScheduledExecutorService watch = java.util.concurrent.Executors.newSingleThreadScheduledExecutor(job -> {
                Thread thread = new Thread(job, "jawata-hire-stall-watch");
                thread.setDaemon(true);
                return thread;
            });
            watch.scheduleWithFixedDelay(() -> {
                try {
                    stopQuietHires();
                } catch (RuntimeException failed) {
                    // a failing tick must not end the watch: the next one asks again
                }
            }, 30, 30, java.util.concurrent.TimeUnit.SECONDS);
        }
    }

    /**
     * One tick of the watchdog: tells that every running hire quiet past the first ceiling is stalled (the card and the lead hear it), then stops
     * every one quiet past the second and answers who was stopped; nothing is stopped when the second ceiling is off.
     */
    static java.util.List<String> stopQuietHires() {
        long ceiling = STALL_CEILING.get();
        long first = HireRegistry.shared().quietCeiling();
        HireRegistry.shared().noteQuiet(ceiling > 0 ? Math.min(first, ceiling) : first);
        return ceiling > 0 ? HireRegistry.shared().stopStalled(ceiling) : java.util.List.of();
    }

    /**
     * What a hire that was stopped answers: a stop the engine made because the hire showed no sign of life says so and for how long, so its hirer can
     * tell a stall from a person's stop; a person's stop is answered as before.
     */
    public static ToolResponse stoppedAnswer(HireRegistry.Registration stopped) {
        // 28h D58 (c): a hire that ran on past its context limit was stopped by the engine; its lead gets its progress lines and hires a successor.
        java.util.OptionalLong cut = stopped.cutAt();
        if (cut.isPresent()) {
            // The sizes as numbers, and the count of the files its census names: none here, the caller that has a census says it (2d fix engine E1b, S4).
            Map<String, Object> numbers = new LinkedHashMap<>();
            stopped.limitReachedAt().ifPresent(at -> numbers.put("limitReachedAt", at));
            numbers.put("cutAt", cut.getAsLong());
            numbers.put("changedFileCount", 0);
            return ToolResponse.error("HIRE_AT_LIMIT",
                "the hire was stopped by the engine: its context reached " + cut.getAsLong() + " tokens, a quarter past the size at which its role"
                    + " is replaced, and it had not ended. Its progress lines: " + String.join(" | ", stopped.progressLines()),
                "check what it changed, keep what passes, and hire a new one for what is left; the task stays open until its checks pass", numbers);
        }
        // 28hb-73 (K22): a stopped hire wrote no report of its own, so its reader is handed what it had said it had done; a pm stopped while it
        // waited for a suite left its lead nothing but the stop, and the state of its work with it.
        java.util.List<String> lines = stopped.progressLines();
        String said = lines.isEmpty() ? ". It wrote no progress line before it was stopped"
            : ". Its progress lines, in its own words: " + String.join(" | ", lines);
        java.util.OptionalLong quiet = stopped.stalledFor();
        if (quiet.isPresent()) {
            return ToolResponse.error("HIRE_STALLED",
                "the hire was stopped by the engine: it showed no sign of life for " + quiet.getAsLong() + " seconds" + said,
                "the child process is reaped; nothing is left running; hire again with a smaller task if the work is still wanted");
        }
        // 28h z136: a hirer that stopped its own hire is named, so the stopped hire's record does not read as the person's stop.
        String by = stopped.stoppedByHirer()
            .map(hirer -> "by " + HireRegistry.shared().labelOf(hirer) + " (" + hirer + "), which hired it,")
            .orElse("from the Agent Control panel");
        return ToolResponse.error("HIRE_STOPPED",
            "the hire was stopped " + by + " while the brain was running" + said,
            "the child process is reaped; nothing is left running; hire again if the work is still wanted");
    }

    /**
     * Puts the cost the registry noted when the hire closed ({@link Ended#lastReportedCost()}) into the answer kept for a hire that failed or was
     * stopped, as {@code costUsd} and marked {@value Ended#COST_IS_LAST_REPORTED}; an answer whose hire noted no figure, or one that already has a
     * cost, is left as it is.
     *
     * @param failed the answer kept for the failed or stopped hire
     * @param ended the hire's end as the registry handed it over, with the cost read at the close
     */
    public static void keepLastReportedCost(com.fasterxml.jackson.databind.node.ObjectNode failed, Ended ended) {
        if (ended.lastReportedCost().isPresent() && !failed.has("costUsd")) {
            failed.put("costUsd", ended.lastReportedCost().getAsDouble()).put(Ended.COST_IS_LAST_REPORTED, true);
        }
    }

    /** {@link #stoppedAnswer} naming the files the tree shows changed since the hire started: they are left as they are (28h z130). */
    private static ToolResponse stoppedAnswer(HireRegistry.Registration stopped, java.util.List<String> left) {
        ToolResponse answered = stoppedAnswer(stopped);
        if (left.isEmpty()) {
            return answered;
        }
        // What the answer carried as data (the cut's numbers) stays, and the count is the files the census names (2d fix engine E1b, S4).
        Map<String, Object> carried = new LinkedHashMap<>();
        if (answered.getData() instanceof Map<?, ?> given) {
            given.forEach((key, value) -> carried.put(String.valueOf(key), value));
        }
        carried.put("changedFileCount", left.size());
        return ToolResponse.error(answered.getError().getCode(), answered.getError().getMessage()
            + ". Since it started the tree shows uncommitted, unchecked changes, left as they are: " + String.join(", ", left),
            answered.getError().getHint(), carried);
    }

    private static java.util.List<String> leftChanged(org.jawata.mcp.execution.TreeAttribution census) {
        return census == null ? java.util.List.of() : census.after().changed().orElse(java.util.List.of());
    }

    /** 28hb-141: what a lead who sent a hire without gates is told a step is, ending both refusals of it. */
    private static final String WHAT_A_STEP_IS =
        "A step is {tool, arguments[, expect]}: the gate call that closes it, for example {\"tool\": \"compile_workspace\", \"arguments\": {}}.";

    /** How long a call waits for a hire to open its plan before it gives up: opening a plan is quick, and nothing in it waits for a brain. */
    private static final long OPENS_WITHIN_SECONDS = 30;

    /**
     * The seat size handed to {@link EndedWork#continuedBy} where the seat is not read yet, in {@link #theCallContinued}: only its refusal is used
     * there, which does not depend on the size, and a size this large never counts as past 80 %.
     */
    private static final long SIZE_NOT_YET_KNOWN = Long.MAX_VALUE / 8;

    /**
     * The engine's own threads that run hires started in the background (28h Stage 27, z28): virtual threads, because a hire spends nearly all its
     * time waiting on its agent process and a platform thread each is a thread paid for to wait. A virtual thread is a daemon and ends with the
     * engine, keeps a thread's identity, so the registry's maps keyed by {@code Thread} and {@code interrupt} work as they did, and carries its own
     * thread-locals, so the caller's identity set on it is its own.
     */
    private static final java.util.concurrent.ExecutorService HIRES = java.util.concurrent.Executors.newThreadPerTaskExecutor(
        Thread.ofVirtual().name("jawata-hire-", 1).factory());

    /**
     * Runs the hire on one of the engine's threads and answers once its plan is open, with the hire's identity and no result: the hire's plan id, its
     * first name and the state running. A refusal, or a hire that ends before it opens a plan, is answered as it is. The brain's work is not waited
     * for, so a caller whose own request times out after a minute is no longer a reason for a hire to fail.
     */
    private ToolResponse startInBackground(JsonNode arguments, HireCall call) {
        // THE MEMORY FLOOR (28h Stage 27, z29): each hire is a process of its own, so the machine is asked. No number of running hires refuses one
        // (28h z132). A machine that cannot say how much it has free is admitted, not guessed at.
        long floorMb = settings.get().get(MIN_FREE_MEMORY_SETTING).map(text -> {
            try {
                return Long.parseLong(text.strip());
            } catch (NumberFormatException notANumber) {
                return DEFAULT_MIN_FREE_MEMORY_MB;
            }
        }).orElse(DEFAULT_MIN_FREE_MEMORY_MB);
        java.util.OptionalLong freeMb = floorMb > 0 ? org.jawata.mcp.execution.MachineMemory.availableMb() : java.util.OptionalLong.empty();
        if (freeMb.isPresent() && freeMb.getAsLong() < floorMb) {
            return ToolResponse.error("TOO_LITTLE_MEMORY", "refused: this machine has " + freeMb.getAsLong() + " MB of memory available and a hire is"
                + " admitted on at least " + floorMb + " MB; " + HireRegistry.shared().runningCount() + " hires are running",
                "wait for a hire to end, close what else uses the memory, or lower the floor, which is the setting " + MIN_FREE_MEMORY_SETTING);
        }
        // THE SECOND CEILING (28h Stage 27, z28): a hire quiet for this long is stopped by the engine's watchdog, which reads the ceiling the host sets.
        HireRegistry.shared().quietCeiling(quietCeilingOf(settings.get().get(STALL_SETTING)));
        watchForStalls(settings.get().get(STALL_STOP_SETTING).map(text -> {
            try {
                return Long.parseLong(text.strip());
            } catch (NumberFormatException notANumber) {
                return DEFAULT_STALL_STOP_SECONDS;
            }
        }).orElse(DEFAULT_STALL_STOP_SECONDS));
        java.util.concurrent.CompletableFuture<Map<String, Object>> opened = new java.util.concurrent.CompletableFuture<>();
        java.util.concurrent.CompletableFuture<ToolResponse> ended = new java.util.concurrent.CompletableFuture<>();
        HIRES.execute(() -> {
            HireRegistry.shared().whenPlanOpened((plan, name) -> {
                Map<String, Object> answer = new LinkedHashMap<>();
                answer.put("hireId", plan);
                answer.put("name", name);
                answer.put("state", "running");
                answer.put("hirer", getStringParam(completed(arguments, call.getServing()), "hirer"));
                answer.put("hired", getStringParam(arguments, "seat"));
                // A client that runs this server without the jawata chat has no turn the report can come back in (28h Stage 27, z30): it collects it.
                // The principal of the chat has one (28h z62): it is told to end its turn, and never to wait in the foreground.
                String callerId = call.getServing().map(org.jawata.mcp.models.CallerIdentity::id).orElse("");
                answer.put("next", HireRegistry.shared().reportComesAsTurn(callerId)
                    ? "end your turn now: this hire's report comes back to you as a new turn, and the person's messages are answered meanwhile; do not call hire_wait"
                    : "call hire_wait with hireId=" + plan + " (waitSeconds up to 50) to learn when this hire has finished and to take its report");
                opened.complete(answer);
            });
            HireRegistry.shared().nextHireIsBackground();
            String why = "the hire's run ended before its report was kept";
            try {
                ended.complete(runAndKeep(arguments, call));
            } catch (RuntimeException | Error failure) {
                why = "the engine failed while it ran the hire: " + failure;
                ended.completeExceptionally(failure);
            } finally {
                HireRegistry.shared().forgetPlanListener();
                // C1b A2: a hire that ended with no report kept gets one from the engine that says why
                HireRegistry.shared().releaseUnrecorded(why);
            }
        });
        try {
            java.util.concurrent.CompletableFuture.anyOf(opened, ended).get(OPENS_WITHIN_SECONDS, java.util.concurrent.TimeUnit.SECONDS);
            return opened.isDone() ? ToolResponse.success(opened.get()) : ended.get();
        } catch (java.util.concurrent.ExecutionException failed) {
            return ToolResponse.error("INTERNAL_ERROR", "the hire could not be started: " + failed.getCause(),
                "the hire ran on the engine's own thread and ended with that error before it opened its plan");
        } catch (java.util.concurrent.TimeoutException slow) {
            return ToolResponse.error("INTERNAL_ERROR", "the hire did not open its plan within " + OPENS_WITHIN_SECONDS + " seconds",
                "it is still starting on the engine's own thread; its record lands when it ends");
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return ToolResponse.error("INTERNAL_ERROR", "the call was interrupted while the hire was starting",
                "the hire goes on starting on the engine's own thread");
        }
    }

    /**
     * 28h z88: what a hire may leave out, filled in from what the engine knows. A hire that names no hirer is made by the caller's own seat,
     * and one that names no seat file gets the file of that name in the engine's own seats folder, so no agent has to guess where its own
     * program keeps a copy. A sealed engine hires by name already and is left alone; what cannot be filled in is left for the hire to refuse.
     */
    private JsonNode completed(JsonNode arguments, Optional<org.jawata.mcp.models.CallerIdentity> serving) {
        if (!(arguments instanceof com.fasterxml.jackson.databind.node.ObjectNode given)) {
            return arguments;
        }
        com.fasterxml.jackson.databind.node.ObjectNode complete = given.deepCopy();
        if (given.path("hirer").asText("").isBlank()) {
            serving.flatMap(caller -> HireRegistry.shared().seatOfCaller(caller.id())).ifPresent(seat -> complete.put("hirer", seat));
        }
        String seat = given.path("seat").asText("");
        if (given.path("seatFile").asText("").isBlank() && !sealedSeats() && seat.matches("[a-z][a-z0-9-]*")) {
            // Sprint 28h-bugfixes D1: the person's own text of the role when there is one, the release's otherwise.
            seatsFolder().map(folder -> SeatSettingsService.roleFile(folder, seat)).filter(Files::isRegularFile)
                .ifPresent(file -> complete.put("seatFile", file.toString()));
        }
        return complete;
    }

    /**
     * Sprint 28h-bugfixes D1: a role file passed for a role the engine's seats folder holds is refused unless it is the file the engine reads
     * for that role, so no caller can hire a role on a stale copy of its text kept somewhere else. Empty when the hire may go on.
     */
    private Optional<ToolResponse> roleFileBesideTheDoor(JsonNode arguments) {
        String seat = arguments.path("seat").asText("");
        String passed = arguments.path("seatFile").asText("");
        if (passed.isBlank() || sealedSeats() || !seat.matches("[a-z][a-z0-9-]*")) {
            return Optional.empty();
        }
        return seatsFolder().map(folder -> SeatSettingsService.roleFile(folder, seat)).filter(Files::isRegularFile)
            .filter(door -> !samePlace(door, passed))
            .map(door -> ToolResponse.error("INVALID_PARAMETER",
                "seat '" + seat + "' is in the engine's seats folder, and its text is read from " + door + ", not from " + passed,
                "leave seatFile out and the engine reads the role's text itself"));
    }

    /** Where the role file the call names came from (Sprint 28h-bugfixes D1); null for a call that names none, as a sealed engine's. */
    private org.jawata.mcp.learn.RoleText roleTextOfTheCall(HireCall call) {
        String file = getStringParam(call.getArguments(), "seatFile");
        if (file == null || file.isBlank()) {
            return null;
        }
        try {
            return SeatSettingsService.roleTextOf(Path.of(file));
        } catch (InvalidPathException e) {
            return null;
        }
    }

    private static boolean samePlace(Path door, String passed) {
        try {
            return door.toAbsolutePath().normalize().equals(Path.of(passed).toAbsolutePath().normalize());
        } catch (InvalidPathException e) {
            return false;
        }
    }

    /**
     * Where this tool reads the engine's sealed seats from instead of the engine's own bundle (K8): a test of a plain JVM, which has no bundle,
     * hands in a folder of seat files. Production never calls it, and the bundle is the default.
     *
     * @param source the sealed seats
     */
    void sealedFrom(org.jawata.mcp.execution.SealedSource source) {
        this.sealedSource = source;
    }

    private boolean sealedSeats() {
        return settings.get().get(SettingKeys.SEATS_SEALED.name()).map(Boolean::parseBoolean).orElse(false);
    }

    private Optional<Path> seatsFolder() {
        return settings.get().get(org.jawata.mcp.execution.ScheduledHires.SEATS_SETTING).filter(folder -> !folder.isBlank()).map(Path::of);
    }

    ToolResponse runAndKeep(JsonNode given, HireCall asked) {
        JsonNode arguments = completed(given, asked.getServing());
        HireCall call = new HireCall(arguments, asked.getServing());
        ToolResponse response = roleFileBesideTheDoor(arguments).orElseGet(() -> hire(call));
        java.util.Optional<HireRegistry.Ended> ended = HireRegistry.shared().takeEnded();
        // Every exit of the hire, a refusal included, is kept for the agent face, which cannot rely on a brain echoing the answer back.
        JsonNode outcome = response.isSuccess() ? JSON.valueToTree(response.getData())
            : JSON.createObjectNode().put("cleanExit", false).put("error", response.getError().getMessage())
                .put("changedFileCount", changedFileCountOf(response));
        // A hire that opened its plan and then failed or was stopped is announced under that plan and name, or no card and no lead can tell it ended.
        if (!response.isSuccess() && outcome instanceof com.fasterxml.jackson.databind.node.ObjectNode failed) {
            ended.ifPresent(end -> {
                failed.put("plan", end.planId()).put("name", end.name());
                keepLastReportedCost(failed, end);
            });
            // 28h z39: a hire that ended before its plan opened never started a brain, so the engine refused it: the answer says so, and a card
            // must not show the program as failing. A hire whose plan opened and then failed is not marked.
            if (ended.isEmpty()) {
                failed.put("refusedByEngine", true);
                call.getHireThrough().ifPresent(parent -> failed.put("hireThrough", parent));
            }
        }
        HireRegistry.shared().record(arguments.path("seat").asText(""), arguments.path("brief").asText(""), outcome);
        return response;
    }

    /**
     * One request to hire: the arguments the caller sent and the caller who sent it. The caller is read from the thread's context when the call
     * is made, because the context lives on the calling thread and an engine thread that carries the call out later would find it empty.
     */
    public static class HireCall {
        private final JsonNode arguments;
        private final Optional<org.jawata.mcp.models.CallerIdentity> serving;
        private Optional<String> hireThrough = Optional.empty();
        private Optional<org.jawata.mcp.learn.AuditOrder> heldOrder = Optional.empty();

        /**
         * Makes one hire request from the arguments the caller sent and the caller it serves. The constructor only keeps both as given: it checks
         * neither, and an empty {@code serving} means no caller was identified when the call was made.
         *
         * @param arguments the JSON arguments of the hire call, as sent
         * @param serving the caller this hire serves, or empty when none was identified
         */
        public HireCall(JsonNode arguments, Optional<org.jawata.mcp.models.CallerIdentity> serving) {
            this.arguments = arguments;
            this.serving = serving;
        }

        public JsonNode getArguments() {
            return arguments;
        }

        /** The caller this hire serves, captured when the call was made; empty when none was identified. */
        public Optional<org.jawata.mcp.models.CallerIdentity> getServing() {
            return serving;
        }

        /** The seat a refused hire must go through: set when the signed tree refused it, empty otherwise. */
        public Optional<String> getHireThrough() {
            return hireThrough;
        }

        public void setHireThrough(Optional<String> parent) {
            this.hireThrough = parent;
        }

        /**
         * The order the record composed for a spec-auditor hire given an {@code audit} (28i R1.1 P107b): the baseline and the audited version taken
         * when the hire started; empty for a hire with no audit, a hire of another seat and a chat with no record.
         */
        public Optional<org.jawata.mcp.learn.AuditOrder> getHeldOrder() {
            return heldOrder;
        }

        /** Holds the composed order with the hire; the one place it is set, when the hire is admitted. */
        public void setHeldOrder(Optional<org.jawata.mcp.learn.AuditOrder> composed) {
            this.heldOrder = composed;
        }
    }

    ToolResponse hire(HireCall call) {
        LearnerEventStore landsIn = journal.get();
        if (landsIn == null) {
            // DEGRADATION ON THE RESPONSE CHANNEL, which is the only one a client can see. A hire
            // whose record cannot land is a run nobody can audit afterwards, and running it anyway
            // would spend a brain's time and a budget to produce exactly that.
            return ToolResponse.error("PRECONDITION_NOT_MET",
                "this resident has no journal, so a hire's record could not land anywhere a reader"
                    + " would find it",
                "the journal rides the experience store's H2 file; a degraded (non-H2) store has"
                    + " none, which the resident's own startup log states");
        }
        // S16-12: AN ARGUMENT THIS TOOL DOES NOT READ IS REFUSED, NEVER IGNORED. The first version
        // published a `binary` input and ignored it, and a probe that set it to a stand-in ran the
        // real claude in the developer's repository. Deleting the input from the schema left the
        // same hole for any caller still sending it, because an ignored argument IS an inert
        // input. Which executable a brain is comes from the seat file alone.
        if (call.getArguments() != null) {
            Set<String> read = schemaProperties();
            List<String> unread = new ArrayList<>();
            call.getArguments().fieldNames().forEachRemaining(name -> {
                if (!read.contains(name) && !"action".equals(name)) {
                    unread.add(name);
                }
            });
            if (!unread.isEmpty()) {
                return ToolResponse.error("INVALID_PARAMETER",
                    "hire does not read " + unread + ", so passing it changes nothing a hire does",
                    "drop it; which brain and which executable a hire runs is the seat file's"
                        + " frontmatter, and the inputs hire reads are " + read);
            }
        }
        // D15 (Sprint 28k, Amendment 3): an engine whose host keeps its seats sealed (Eclipse) hires by NAME from the seats sealed in it, with
        // on, off, brain and workflow from the seat settings; a seat file named by path is refused there, so no agent can hand a hire a seat
        // it wrote. Every other engine reads the file the caller names, or the one of the seat's name in its seats folder (28h z88).
        boolean sealedSeats = sealedSeats();
        String seatName = call.getArguments().path("seat").asText("");
        if (!sealedSeats && !seatName.isBlank() && call.getArguments().path("seatFile").asText("").isBlank() && seatsFolder().isPresent()) {
            List<String> held;
            try (var files = Files.list(seatsFolder().get())) {
                held = files.map(file -> file.getFileName().toString()).filter(name -> name.endsWith(".md"))
                    .map(name -> name.substring(0, name.length() - 3)).sorted().toList();
            } catch (IOException unreadable) {
                held = List.of();
            }
            return ToolResponse.error("INVALID_PARAMETER", "no seat named '" + seatName + "' is in the engine's seats folder, which holds " + held,
                "name one of them, or pass seatFile for a seat that is not there");
        }
        // 28h-bugfixes D4: the card says what the hire is working on, in the hirer's own words, so a hire without them is refused before it starts.
        if (call.getArguments().path("task").asText("").isBlank()) {
            return ToolResponse.error("INVALID_PARAMETER", "a hire names what it works on in a few words of yours (task), which its card shows",
                "add task, for example task=\"implementing compaction size\"");
        }
        // 28i R1.1 P7: an audit the hire stands for is read once, here, before any brain starts or plan opens; a malformed one is refused whatever seat is hired
        JsonNode auditGiven = call.getArguments().get("audit");
        if (auditGiven != null && !auditGiven.isNull()) {
            org.jawata.mcp.learn.AuditOrder asked;
            try {
                asked = org.jawata.mcp.learn.AuditOrder.from(auditGiven);
            } catch (IllegalArgumentException malformed) {
                return ToolResponse.invalidParameter("audit", malformed.getMessage());
            }
            // 28i R1.1 P107b: the spec-auditor's record composes the baseline and the audited version before any brain starts; its refusal refuses the
            // hire with its own sentence, and a composed order is held with the call for the brief and for the audit written when the hire ends
            org.jawata.mcp.learn.ProjectRecord record = "spec-auditor".equals(seatName) ? recordOfTheChat(call) : null;
            if (record != null) {
                org.jawata.mcp.learn.AuditOrder.Result composed = record.auditOrder(asked);
                if (composed.refused()) {
                    return ToolResponse.error("PRECONDITION_NOT_MET", composed.refusal(),
                        "sign the spec of the sprint first, or give the document the audit is of; then hire the spec-auditor again");
                }
                call.setHeldOrder(Optional.of(composed.order()));
            }
        }
        for (String required : sealedSeats ? List.of("hirer", "seat", "brief", "workingDirectory") : List.of("hirer", "seat", "seatFile", "brief", "workingDirectory")) {
            ToolResponse missing = requireParam(call.getArguments(), required);
            if (missing != null) {
                return missing;
            }
        }
        String hirer = getStringParam(call.getArguments(), "hirer");
        String hired = getStringParam(call.getArguments(), "seat");
        String brief = getStringParam(call.getArguments(), "brief");

        SeatSettingsService sealedDoor = null;
        SeatSettings.Seat sealedRow = null;
        SeatHire seat;
        try {
            if (sealedSeats) {
                String named = getStringParam(call.getArguments(), "seatFile");
                if (named != null && !named.isBlank()) {
                    return ToolResponse.error("INVALID_PARAMETER", "this engine hires only the seats sealed in it, so a seat file named by path ("
                        + named + ") is refused", "name the seat with seat and leave seatFile out; the seats are those of the plug-in");
                }
                sealedDoor = SeatSettingsService.sealed(settings.get(), registry.get(), sealedSource);
                Optional<SeatSettingsService.Hireable> sealed = sealedDoor.hireable(hired);
                if (sealed.isEmpty()) {
                    return ToolResponse.error("INVALID_PARAMETER", "no seat named '" + hired + "' is sealed in this engine",
                        "name one of the seats the plug-in carries; Preferences > jawata > Seats lists them");
                }
                sealedRow = sealed.get().row();
                if (!sealedRow.on()) {
                    return ToolResponse.error("PRECONDITION_NOT_MET", "seat '" + hired + "' is switched off in the seat settings",
                        "turn it on in Preferences > jawata > Seats, or hire a seat that is on");
                }
                seat = SeatHire.read(sealed.get().text());
            } else {
                seat = SeatHire.read(readSeatFile(getStringParam(call.getArguments(), "seatFile")));
            }
        } catch (IOException | InvalidPathException e) {
            return ToolResponse.error("FILE_NOT_FOUND",
                "the hired seat's file could not be read: " + e.getMessage(),
                "seatFile must be a path to the seat's markdown, whose frontmatter is the hire");
        } catch (IllegalArgumentException e) {
            // SeatHire.read REFUSES an unknown brain rather than defaulting to one, which is the
            // whole reason this is a refusal and not a fallback: hiring the wrong brain would run
            // and report a result.
            return ToolResponse.error("INVALID_PARAMETER",
                "the seat file does not describe a hireable seat: " + e.getMessage(),
                "check its brain: field — an unknown brain is refused rather than defaulted");
        }

        // THE STORED CHOICE, read once. The seat file's brain and model are not a choice, and a running hire is not moved.
        Optional<String> brainsRegistry = settings.get().get(BRAINS_SETTING);
        String registryText = brainsRegistry.orElse("");
        String storedText = org.jawata.mcp.execution.SeatBrains.installed()
            .map(org.jawata.mcp.execution.SeatBrains.Store::text)
            .orElseGet(() -> settings.get().get(org.jawata.mcp.engine.SettingKeys.SEATS_BRAINS.name()).orElse(""));
        org.jawata.mcp.execution.SeatBrains.Choice choice;
        try {
            choice = org.jawata.mcp.execution.SeatBrains.choose(storedText, registryText, hired);
        } catch (IllegalArgumentException refused) {
            return ToolResponse.error("PRECONDITION_NOT_MET", refused.getMessage(), org.jawata.mcp.execution.SeatBrains.WHERE);
        }
        SeatHire.Brain chosenBrain = SeatHire.Brain.named(choice.brain()).orElseThrow();
        String launch = org.jawata.mcp.execution.AcpBrainSession.commandLineModelIn(registryText, choice.brain(), choice.model());
        try {
            seat = seat.apply(chosenBrain, choice.model(), launch);
        } catch (IllegalArgumentException refused) {
            return ToolResponse.error("PRECONDITION_NOT_MET", refused.getMessage(),
                "the stored brain cannot carry what this seat declares");
        }
        boolean modelFromRegistry = choice.modelTakenFromRegistry();

        // THE VENDOR RULE (S12, D11, D48). The hirer decides with what is known of main's brain and of this seat's.
        String brainLabel = seat.brain().label();
        Optional<Hirer.Brain> brainOffered = brainsRegistry.flatMap(reg -> Hirer.brainIn(reg, brainLabel));
        // D51: who hires whom is what the seat files of the hired seat's folder declare, laid over the signed tree; a tree that breaks a rule is
        // refused as a whole, the signed tree is used in its place and the hire's answer says which rules it broke.
        ToolRegistry known = registry.get();
        Set<String> codeChanging = known == null ? Set.of() : SeatTree.codeChangingIn(known.getToolDefinitions());
        SeatTree.Loaded declaredTree = sealedDoor != null ? sealedDoor.workflow()
            : SeatTree.in(Path.of(getStringParam(call.getArguments(), "seatFile")).toAbsolutePath().getParent(), codeChanging);
        Hirer hiring = new Hirer(declaredTree.tree(), Map.of(), Set.of());
        Hirer deciding = settings.get().get(Hirer.MAIN_BRAIN_SETTING).flatMap(Hirer::brainOf)
            .map(main -> hiring.withBrain("main", main)).orElse(hiring);
        if (brainOffered.isPresent()) {
            deciding = deciding.withBrain(hired, brainOffered.get());
        }
        // 28h Stage 27 (z25): `hirer` is free text, so the seat the engine knows the caller to be is checked against it first; a caller the registry does
        // not know keeps what it wrote.
        // 28h z156: the caller the hire captured, not the thread's: a hire runs on the engine's own thread, which serves nobody.
        // 28h-bugfixes 1a M2: with autocontinue off main works itself; 28hb-86: it still hires a reviewer, which changes no code
        // 28i 1.9 (a) I6a3: the release manager is judged by the chat's release order alone, whatever the mode, and also when no session serves the call
        // (the person's own script); every other seat is judged as before, and none when no session serves.
        boolean releaseManager = org.jawata.mcp.execution.ReleaseManagerSeat.NAME.equals(hired);
        // 2f-arch-7: the mode and his words are both held under the key of the chain's root, so one key is read for both
        String principalKey = call.getServing().map(caller -> HireRegistry.shared().principalKeyOf(caller.id())).orElse(null);
        Optional<String> switchedOff = call.getServing().isPresent() || releaseManager
            ? org.jawata.mcp.execution.PrincipalGrant.refuseHire(principalKey, hired,
                declaredTree.tree().roleOf(hired),
                Optional.ofNullable(recordOfChat.apply(call.getServing().map(caller -> HireRegistry.shared().rootOf(caller.id())).orElse(null)))
                    .flatMap(record -> record.releaseOrder()),
                // S2 W6: his typed hire word is his permission for that one hire in Single; the key is the one PersonsWords holds his message under
                org.jawata.mcp.execution.PersonsWords.hireSeatsOf(principalKey))
            : Optional.empty();
        if (switchedOff.isPresent()) {
            return ToolResponse.error("HIRE_NOT_ALLOWED", switchedOff.get(),
                releaseManager
                    ? "the person gives the release order by typing the release word or in the release view; the release manager is hired only while that order is open"
                    : "in Single, main hires only reviewers and, on his release word, the release manager: hire one of those (a reviewer's role is in the seat tree), "
                        + "or switch the mode to Team to hire the project manager");
        }
        Optional<String> notHirable = deciding.refuseClaim(hirer, call.getServing()
            .flatMap(caller -> HireRegistry.shared().seatOfCaller(caller.id())), call.getServing().isPresent());
        if (notHirable.isEmpty()) {
            notHirable = deciding.refuseKnown(hirer, hired);
            // 28h z39: when the tree is what refused, the seat to hire through is told with the refusal, so a card can say it and not show a failure.
            if (notHirable.isPresent() && !declaredTree.tree().mayHire(hirer, hired)) {
                call.setHireThrough(declaredTree.tree().parentOf(hired));
            }
        }
        if (notHirable.isPresent()) {
            return ToolResponse.error("PRECONDITION_NOT_MET", notHirable.get(),
                "a seat is hired by its own parent in the signed tree, and the consultant runs on another vendor than main: the reason above names which; hire through the seat that does hire it, or set the vendors in the host settings");
        }

        if (!seat.enabled()) {
            // C11-6: the user switched this seat OFF in studio, which writes `enabled: false` into
            // the seat file. Refused before any brain starts — a hire is a paid run, and the switch
            // is the user's written word that this seat does not run.
            return ToolResponse.error("PRECONDITION_NOT_MET",
                "seat '" + seat.seat() + "' is switched off (its file says enabled: false)",
                "turn it on in studio's Seats view, or hire a seat that is on");
        }

        // 28hb-19 (his word 2026-12-07): the observer judges a worker against the numbered instructions of its brief. A worker briefed in
        // prose could not be judged and was marked "not checked", while the observer's role text says jawata puts it on every worker; such a
        // brief is refused here, before any brain starts, so that sentence is true.
        if (declaredTree.tree().roleOf(hired).filter(SeatTree.Role.WORKER::equals).isPresent()) {
            String briefed = getStringParam(call.getArguments(), "brief");
            String from = getStringParam(call.getArguments(), "instructionsFrom");
            boolean numbered = (from != null && !from.isBlank()) || !Instructions.parse(briefed).isEmpty() || !Instructions.builds(briefed).isEmpty();
            if (!numbered) {
                return ToolResponse.error("BRIEF_NOT_NUMBERED",
                    "the brief of the worker '" + hired + "' carries no numbered instruction, so the observer could not check a step of it",
                    "write each step as a block of its own: a line 'INSTRUCTION 1', then 'TOOL: <the tool>' and 'ARGUMENTS: <one JSON object>' for a call"
                        + " the worker makes as written, or 'BUILD: <what is built and where>' and 'TESTS:' with one line per behaviour for new"
                        + " behaviour; number them 1, 2, 3");
            }
        }

        // 28h-bugfixes 2e W14 (D13 item 6): a brief is checked before the hire starts. What an instruction's own arguments name must be
        // there: the file a tool reads or edits, the full name an engine tool acts on (asked of the compiler), and a build or test command,
        // which is a row of the repository's table (W13). A hire whose brief names what is not there is refused here, before any brain
        // starts, with each missing thing named.
        org.jawata.mcp.execution.BriefCheck.Found inTheBrief = org.jawata.mcp.execution.BriefCheck.of(getStringParam(call.getArguments(), "brief"),
            folderNamedBy(call.getArguments()), tool -> known != null && known.getTool(tool).map(Tool::changesCode).orElse(false),
            CompilerNames.missingBy(known, call.getServing()));
        if (!inTheBrief.missing().isEmpty()) {
            return ToolResponse.error("BRIEF_NAMES_WHAT_IS_NOT_THERE",
                "refused: the brief names what is not there, so the hire was not started. " + String.join("; ", inTheBrief.missing()),
                "correct the instruction and hire again; a build or test command is taken word for word from the repository's "
                    + org.jawata.mcp.access.CommandTable.FILE
                    + (inTheBrief.notJudged().isEmpty() ? "" : ". Not judged: " + String.join("; ", inTheBrief.notJudged())));
        }

        List<GatedStep> steps;
        try {
            steps = gatedSteps(call.getArguments());
        } catch (IllegalArgumentException e) {
            return ToolResponse.invalidParameter("steps", e.getMessage());
        }
        // Phase 1b H2 (a): a declared check naming a tool this engine does not have can never pass, and the engine would run the hire to find that
        // out; it is refused here, naming the check. A check naming a project key the gate's registry has no project for is refused the same way
        // (C1b A3: Ines's compile_workspace named a project her engine did not know).
        Optional<String> unresolvable = known == null ? Optional.empty() : steps.stream().filter(step -> known.getTool(step.tool()).isEmpty())
            .map(step -> "declared check " + (step.index() + 1) + " names the tool '" + step.tool() + "', which this engine does not have, so it could never pass")
            .findFirst();
        if (unresolvable.isEmpty() && known != null && steps.stream().anyMatch(step -> !step.gateArguments().path("projectKey").asText("").isBlank())) {
            Set<String> loaded = loadedProjectKeys(known);
            unresolvable = loaded.isEmpty() ? Optional.empty() : steps.stream()
                .filter(step -> { String key = step.gateArguments().path("projectKey").asText(""); return !key.isBlank() && !loaded.contains(key); })
                .map(step -> "declared check " + (step.index() + 1) + " names the project '" + step.gateArguments().path("projectKey").asText()
                    + "', which this engine has not loaded (it has " + new java.util.TreeSet<>(loaded) + "), so it could never pass")
                .findFirst();
        }
        if (unresolvable.isPresent()) {
            return ToolResponse.invalidParameter("steps", unresolvable.get());
        }
        // 28h z27: the engine runs a hire's checks itself, under no caller, so a test run only some seats may order is judged here.
        Optional<String> asks = call.getServing().flatMap(caller -> HireRegistry.shared().seatOfCaller(caller.id()));
        Optional<String> checkRefused = steps.stream().map(step -> hiring.refuseCheck(step, hired, asks)).flatMap(Optional::stream).findFirst();
        if (checkRefused.isPresent()) {
            return ToolResponse.error("PRECONDITION_NOT_MET", checkRefused.get(),
                "name the classes or methods the change reaches in the check, or have the test manager hire with the run and its reason");
        }
        if (steps.isEmpty()) {
            // PlanLedger.open refuses an empty step list, so this would fail one layer down with a
            // message about a plan rather than about the gates the caller did not declare.
            return ToolResponse.invalidParameter("steps",
                "a hire with no gates proves nothing was checked — declare at least one. " + WHAT_A_STEP_IS);
        }

        // THE ARGV HERE IS A PLACEHOLDER AND NOTHING READS IT. `HiredBrain.hire` takes only the
        // working directory, the environment and the clean-environment flag off this base; the
        // dialect builds the whole argv including its own binary. It carries the brain's LABEL
        // rather than a guess at its executable — `name()` answers the vendor ("claude-code"), not
        // the binary ("claude"), deliberately, so that a run pointed at a double is still
        // attributable to the brain whose dialect read it.
        // THE RESIDENT'S OWN ENDPOINT, so a Claude hire talks to this resident and nothing else.
        SelfEndpoint endpoint = self.get();
        if (endpoint == null && seat.brain() == SeatHire.Brain.CLAUDE_CODE) {
            // S16-36. Without an endpoint the claude CLI keeps the machine's own MCP servers,
            // settings and hooks — measured $2.26 for a one-word answer — and the containment that
            // actually removes its editors (--tools "") is sent only WITH one. A hire that cannot
            // be bounded is refused before anything is spawned, which is cheaper than reporting it
            // afterwards.
            return ToolResponse.error("PRECONDITION_NOT_MET",
                "a claude hire needs this resident's own endpoint, and this resident has none —"
                    + " it is serving stdio, so there is nothing to attach the brain to",
                "without an endpoint the brain would load every MCP server, setting and hook on"
                    + " this machine and keep its own editors. Hire from a resident serving HTTP,"
                    + " or give the seat another brain (cursor, codex or copilot)");
        }
        // REL44-6: the engine's code-changing tools the seat did not name are taken away from a
        // brain that attaches this resident, by the engine's own flag. --allowedTools only
        // PRE-APPROVES; the rest stayed offered (a read-only PM's init event listed all 44).
        ToolRegistry engineTools = registry.get();
        List<String> hiddenTools = seat.toolsToHide(engineTools.getToolNames().stream()
            .filter(name -> engineTools.getTool(name).map(Tool::changesCode).orElse(false))
            .toList());
        BrainDialect dialect = seat.dialect(endpoint, hiddenTools);
        // THE ONE START PATH (S12): a brain the host setting gives a program that speaks ACP is started through the engine's ACP client. The
        // registry names a brain by its product name, as the panel's choices and the vendor rule do ("cursor"); the dialect names itself otherwise
        // ("cursor-agent"), so the product name is tried first and the dialect's after.
        String productName = seat.brain().label();
        Optional<AcpBrainSession.Program> acp = brainsRegistry
            .flatMap(registryJson -> AcpBrainSession.programFor(registryJson, productName)
                .or(() -> AcpBrainSession.programFor(registryJson, dialect.name())));
        // Design step 9: a seat that hires is told what its hires report in a later turn. A brain started by its command line takes one turn, so
        // such a lead would end before they report; it is refused here instead.
        if (declaredTree.tree().isLead(hired) && acp.isEmpty()) {
            return ToolResponse.error("PRECONDITION_NOT_MET",
                "seat '" + hired + "' hires others, and " + productName + " as set up here cannot take a second turn, so it would end before its hires report",
                "install the agent protocol program of " + productName + " and deploy again from the studio, or give the seat a brain that has one");
        }
        WriteContainment containment = dialect.writeContainment();
        // REQUIRED, and that is the other half of the fix above. Defaulting it meant the brain ran
        // in the RESIDENT's own directory — which is how a real claude came to run in the
        // developer's repository with the store attached. A hire that does not say where the brain
        // works is a hire whose blast radius nobody stated. (A site has no argv: what the brain
        // runs is the dialect's alone.)
        HireSite base;
        try {
            base = HireSite.in(Path.of(getStringParam(call.getArguments(), "workingDirectory")));
        } catch (InvalidPathException e) {
            return ToolResponse.invalidParameter("workingDirectory", e.getMessage());
        }

        // 28h-bugfixes H8 (e), F14: a hire that names `fixes` is a new attempt by a new agent (a successor at the context limit, a retry after a
        // useless return), so it continues neither the session nor the name of the hire it corrects.
        // Seen 2026-12-04: a successor pm was shown as "Ines", the pm it replaced, and could not tell whether the label was stale.
        String corrects = getStringParam(call.getArguments(), "fixes");
        // 28h-bugfixes 2e W10 (D13 item 6), 2f S6 (a) to (c): a hire continues no session unless its hirer names `continues`, a correction of that
        // worker's work, and how it goes on is EndedWork#continuedBy's answer, obeyed here: in the worker's own brain session, or in a new session
        // filled from the engine's record of the worker, both under the worker's name. Any other hire (`fresh` included) starts a new session.
        String continuedPlan = getStringParam(call.getArguments(), "continues");
        Optional<EndedWork> continued = continuedPlan == null || continuedPlan.isBlank() ? Optional.empty()
            : HireRegistry.shared().endedWorkOf(continuedPlan.strip());
        List<String> namedClaims = new ArrayList<>();
        call.getArguments().path("claims").forEach(claim -> namedClaims.add(claim.asText()));
        long seatSize = seat.replaceAtTokens();
        Optional<Continuation> continuation = continued.map(worker -> worker.continuedBy(brief, namedClaims, seatSize, System.currentTimeMillis()));
        if (continuation.orElse(null) instanceof Continuation.Refused refused) {
            return ToolResponse.error("PRECONDITION_NOT_MET", "refused: " + refused.sentence(),
                "to give the correction to a new agent, hire the seat again with fixes=\"" + continuedPlan.strip() + "\"");
        }
        Optional<String> earlierSession = continuation.filter(Continuation.InItsSession.class::isInstance)
            .map(answer -> ((Continuation.InItsSession) answer).session());
        Optional<String> earlierName = continuation.flatMap(answer -> answer instanceof Continuation.InItsSession inSession ? Optional.of(inSession.name())
            : answer instanceof Continuation.FromTheRecord fromTheRecord ? Optional.of(fromTheRecord.name()) : Optional.<String>empty());
        Optional<String> record = continuation.filter(Continuation.FromTheRecord.class::isInstance)
            .map(answer -> ((Continuation.FromTheRecord) answer).text());
        // 28h Stage 27 (z26): a pm runs one sprint plan, so a pm hire names it. Without a plan file there is nothing to hold a second pm to, and a pm
        // would start for a few fixes outside any sprint, which is the slicing the chief engineer does.
        String namedPlanFile = getStringParam(call.getArguments(), "boardFile");
        if ("pm".equals(hired) && (namedPlanFile == null || namedPlanFile.isBlank())) {
            return ToolResponse.error("PRECONDITION_NOT_MET", "a pm hire names the sprint plan it runs: pass boardFile, the sprint's ...-plan.md",
                "a few fixes outside a sprint plan go to the chief engineer, not to a pm");
        }
        // FX-E1d: a hire issued with fixes is the lead's own word that the result it corrects is accepted, with a fix to come; it is kept before the hire starts
        // and only once for a hire that is not already so judged
        if (corrects != null && !corrects.isBlank()
            && HireRegistry.shared().judgementOf(corrects.strip()).filter(kept -> org.jawata.mcp.execution.Judgement.ACCEPTED_WITH_FIX.equals(kept.word())).isEmpty()) {
            HireRegistry.shared().judge(corrects.strip(), new org.jawata.mcp.execution.Judgement(org.jawata.mcp.execution.Judgement.By.LEAD,
                org.jawata.mcp.execution.Judgement.ACCEPTED_WITH_FIX, Optional.empty(), Optional.empty()));
        }
        // 2e W10: a correction that continues the worker is the lead's same word on the result it corrects: accepted, with a fix to come
        if (continued.isPresent()
            && HireRegistry.shared().judgementOf(continuedPlan.strip()).filter(kept -> org.jawata.mcp.execution.Judgement.ACCEPTED_WITH_FIX.equals(kept.word())).isEmpty()) {
            HireRegistry.shared().judge(continuedPlan.strip(), new org.jawata.mcp.execution.Judgement(org.jawata.mcp.execution.Judgement.By.LEAD,
                org.jawata.mcp.execution.Judgement.ACCEPTED_WITH_FIX, Optional.empty(), Optional.empty()));
        }
        // While the brain runs this hire can be stopped from the Agent Control panel (S9): the panel's stop interrupts this thread, which ends the
        // run the way any interruption does, and the answer says the person stopped it. The hire is registered before the run is built because
        // registering gives it its first name (Stage 24, D55), which the run writes into its journal row.
        // 28h-bugfixes D4: the task its card shows, and a hire that continues the seat's earlier session keeps that hire's name: one agent, a new task.
        HireRegistry.Registration running = HireRegistry.shared().begin(hired, brief, getStringParam(call.getArguments(), "task"),
            call.getServing().map(org.jawata.mcp.models.CallerIdentity::id).orElse(""),
            earlierName);
        // 28h-bugfixes H24: its facts say whether it carries on the seat's earlier session or starts a new one
        running.continuing(earlierSession.isPresent());
        // 28h-bugfixes 2e W19 (D13 item 9): what kind of arrival of its seat's agent this start is. A hire with fixes, and a run that
        // continues a worker whose result is corrected, is a correction; any other is the first. The record of what the hire read carries it.
        String correctsAHire = getStringParam(call.getArguments(), "fixes");
        running.arrivingAs(continued.isPresent() || correctsAHire != null && !correctsAHire.isBlank() ? org.jawata.mcp.execution.ReadRecord.CORRECTION
            : org.jawata.mcp.execution.ReadRecord.FIRST);
        // 28h D58 (c): the context size at which this hire is told to finish and report, from its seat.
        running.replaceAt(seat.replaceAtTokens());
        // 28h-bugfixes: its card names the program and model from the start, not only once it has answered
        running.runsOn(productName, seat.model());
        // THE CLAIM (Stage 24, M13): the files this hire will change, taken before anything starts. An overlap with another running agent's
        // claim is refused with who holds it, and nothing has been spent; the claim is released when the registration closes, however the hire ends.
        List<String> claimed = new ArrayList<>();
        Path claimsFrom = Path.of(getStringParam(call.getArguments(), "workingDirectory"));
        for (JsonNode claim : call.getArguments().path("claims")) {
            if (claim.asText().isBlank()) {
                continue;
            }
            Optional<String> file = HireRegistry.shared().fileClaim(claimsFrom, claim.asText());
            if (file.isEmpty()) {
                running.close();
                return ToolResponse.invalidParameter("claims", "a claim is the path of a file or folder this hire changes, relative to "
                    + "workingDirectory or absolute; '" + claim.asText() + "' is no path to one");
            }
            claimed.add(file.get());
        }
        // 28h Stage 27 (z26): one pm runs a sprint. The sprint is the plan file the hire names (no sprint id is on the call), and a pm that names one
        // takes it as a claim through this same admission, so a second pm for it is refused naming the first.
        String sprintFile = getStringParam(call.getArguments(), "boardFile");
        if ("pm".equals(hired) && sprintFile != null && !sprintFile.isBlank()) {
            claimed.add(HireRegistry.shared().sprintClaim(sprintFile));
        }
        if (!claimed.isEmpty()) {
            Optional<String> refused = running.claim(claimed);
            if (refused.isPresent()) {
                running.close();
                return ToolResponse.error("CLAIM_REFUSED", "refused: " + refused.get(),
                    "wait for that agent to end, which releases its claim, or claim files that do not overlap");
            }
        }
        HiredRun run = new HiredRun(host, artifacts, plans, landsIn, endpoint, rules, area)
            .resuming(earlierSession)
            // The plan this hire opens belongs to the session that issued it, whoever it is: only that session's turn waits on its step (S10).
            .ownedBy(call.getServing().map(org.jawata.mcp.models.CallerIdentity::id))
            // 28i R1.3 S2 (c): the plan of this hire hangs under the sprint and stage its lead entered its own plan under, when that is one pair.
            .attachingUnder(recordOfTheChat(call))
            .labelled(hired, hirer, running.name())
            // Sprint 28h-bugfixes D1: the role file's origin, so a refused tool names it; a sealed seat names no file.
            .readingRoleFrom(roleTextOfTheCall(call))
            .leading(declaredTree.tree().isLead(hired))
            .changing(declaredTree.tree().mayEditCode(hired))
            // What this worker's test runs showed is read from the store the registry fills as it answers its calls (Stage 27 (z5)).
            .readingTestRunsFrom(org.jawata.mcp.execution.TestRuns.shared()::take)
            // Which of its calls changed code through a jawata tool is the registry's own answer (28h-C27-22).
            .classifyingToolsBy(bare -> registry.get().getTool(bare).map(Tool::changesCode))
            // Which of its files are test code is the loaded model's answer where the model holds the file (28h-C27-24).
            .judgingTestFilesBy(modelSaysTest(base))
            // Which shell commands run a test is the access package's reading (28h z209b).
            .recognisingTestCommandsBy(org.jawata.mcp.access.TestCommands::runsTests)
            // Which files the hirer claimed for the hire and which files the hire recorded writing are the registry's and the written-files record's
            // own answers (28h-bugfixes FX-E1c, design 2d-235 S8, DC5).
            .readingClaimsFrom(org.jawata.mcp.execution.HireRegistry.shared()::claimsOf)
            .readingWritesFrom(org.jawata.mcp.execution.WrittenFiles.shared()::writtenBy)
            .fixing(getStringParam(call.getArguments(), "fixes"))
            .issuedFrom(getStringParam(call.getArguments(), "instructionsFrom"));
        HiredRun.Proposal proposal;
        // The ACP program the brain was started through, kept to say which PATH it had (28h z21).
        Optional<AcpBrainSession.Program> brainProgram = Optional.empty();
        boolean stoppedByPerson = false;
        // 28h Stage 27 (z53): the hires that end while this run is on, kept so a lead's end can tell the code its own hires wrote from its own.
        List<HireRegistry.Event> hiresThatEnded = new java.util.concurrent.CopyOnWriteArrayList<>();
        Runnable stopListening = listeningForEndedHires(hiresThatEnded);
        // 28h z130: the tree before the brain runs, so a stopped hire can say what it left behind.
        org.jawata.mcp.execution.TreeAttribution census = base.workingDirectory() == null ? null
            : org.jawata.mcp.execution.TreeAttribution.before(host, base.workingDirectory());
        // 28h-bugfixes H15, 2f S6 (d): a hire takes the handover only as the successor of a worker that reached its size: the hire that names the
        // worker in `fixes`, from the engine's own record of that worker's last report, once; taken here, after every refusal, so a refused hire
        // does not use it up
        String fixedPlan = corrects == null ? "" : corrects.strip();
        Optional<String> handover = fixedPlan.isEmpty() ? Optional.empty()
            : HireRegistry.shared().endedWorkOf(fixedPlan).filter(EndedWork::reachedItsSize)
                .filter(worker -> HireRegistry.shared().handsOverOnce(fixedPlan)).map(EndedWork::lastReport);
        running.fromHandover(handover.isPresent());
        // 28i R1.1 P107b: a spec-auditor hire whose order the record composed is told its baseline and its audited version first, by the engine, so
        // whatever main wrote about them follows and cannot replace that line
        String enginesLine = call.getHeldOrder().map(order -> order.briefLines() + "\n\n").orElse("");
        // 2f S6 (c): a continuation that starts from the engine's record takes the record and the correction as the first prompt, in a new session
        String briefForTheBrain = enginesLine + record.orElseGet(() -> handover.map(text -> "HANDOVER: the earlier agent of your seat reached its context size and was closed. Its report:\n"
            + text + "\n\nYOUR BRIEF:\n" + brief).orElse(brief));
        try {
            brainProgram = acp;
            // 28h-bugfixes H27 (b): its compile check counts only the errors in the files this hire holds
            proposal = run.issue(seat, base, briefForTheBrain, steps, new ToolGateRunner(registry.get(), running::claims,
                    // 28hb-292, step E4: its gate calls are made as the caller that issued it, whose lineage reaches the chat it serves
                    () -> call.getServing().map(org.jawata.mcp.models.CallerIdentity::id).orElse(null)),
                hiddenTools, acp);
        } catch (IOException e) {
            if (running.wasStopped()) {
                // FX-E1p2: a stop (the person's, a stall's, or the cut past the context limit) reaps the brain's process, and a read of its closed
                // stream ends in this IOException ("Stream closed") as often as in a plain end of stream. The stop is the cause and the answer.
                // The stop also interrupted this thread, and no InterruptedException cleared it here, so it is cleared for the next request.
                Thread.interrupted();
                return stoppedAnswer(running, leftChanged(census));
            }
            return ToolResponse.error("INTERNAL_ERROR",
                "the brain could not be spawned: " + e.getMessage(),
                "the " + dialect.name() + " dialect runs its own executable — check that"
                    + " that CLI is installed and on the resident's PATH. Which executable a brain"
                    + " IS cannot be set per call; it is the dialect's, chosen by the seat's brain");
        } catch (InterruptedException e) {
            if (running.wasStopped()) {
                // The person's stop, or the engine's for a stall, is handled here and ends with this answer, so the thread is left as it is for the next request.
                return stoppedAnswer(running, leftChanged(census));
            }
            Thread.currentThread().interrupt();
            return ToolResponse.error("INTERNAL_ERROR",
                "the hire was interrupted while the brain was running",
                "the child process is reaped; nothing is left running");
        } finally {
            stopListening.run();
            // A killed process ends the read normally and no interrupt exception follows, so the stop is looked for here as well.
            stoppedByPerson = running.wasStopped() || stoppedByPerson;
            running.close();
            if (stoppedByPerson) {
                // The stop interrupted this thread too, and a killed process ends the read with no exception to clear it: the next request
                // served on this thread must not start interrupted.
                Thread.interrupted();
            }
        }
        if (stoppedByPerson) {
            return stoppedAnswer(running, leftChanged(census));
        }

        RanHire ran = new RanHire(call, landsIn, hirer, hired, brief, seat, modelFromRegistry, declaredTree, deciding, steps, endpoint,
            dialect, containment, base, running, proposal, brainProgram, hiresThatEnded);
        ran.startedFromHandover = handover.isPresent();
        return account(ran);
    }

    /** Everything admission decided and the run produced, which {@link #account} turns into the hire's answer (28h, design step 4). */
    public static class RanHire {
        /** The hire request this run carries out. */
        public HireCall call;
        /** The learner event store the run's events land in (the constructor's {@code landsIn}). */
        public LearnerEventStore landsIn;
        /** The seat the hire is for. */
        public SeatHire seat;
        /** True when the stored entry named the brain and no model, so the model comes from the registry setting; the hire's answer then carries a {@code modelFromRegistry} note. */
        public boolean modelFromRegistry;
        /** The declared tree the hire was admitted against. */
        public Loaded declaredTree;
        /** The hirer that decided the admission. */
        public Hirer deciding;
        /** The gated steps the run must pass, in order. */
        public List<GatedStep> steps;
        /** The self endpoint the run calls back through. */
        public SelfEndpoint endpoint;
        /** The brain dialect the run speaks. */
        public BrainDialect dialect;
        /** The write containment the run's writes are held to. */
        public WriteContainment containment;
        /** The hire site the run is based at. */
        public HireSite base;
        /** The hire record: its hirer, hired seat and brief, running entry and proposal, all set by the constructor. */
        public Hire hire = new Hire();
        /** The brain program the run is started through, empty when none is set. */
        public Optional<Program> brainProgram;
        /** The events of the hires of the same seat that have ended, which this run is told about. */
        public List<Event> hiresThatEnded;
        /** Whether it started from the handover of an earlier hire of its seat that reached its compaction size (28h-bugfixes H15). */
        public boolean startedFromHandover;

        /**
         * Records everything admission decided, so that {@link #account} can answer the hire. The hirer, hired seat and brief are set on the hire
         * record, and the running entry and proposal are held there too; the other arguments are kept in the fields of the same names.
         *
         * @param call the hire request
         * @param landsIn the learner event store the run's events land in
         * @param hirer the name of the seat or lead that hires
         * @param hired the name of the seat hired
         * @param brief the brief the hire was given
         * @param seat the seat hire
         * @param modelFromRegistry whether the model was read from the seat registry
         * @param declaredTree the declared tree the hire was admitted against
         * @param deciding the hirer that decided the admission
         * @param steps the gated steps the run must pass
         * @param endpoint the self endpoint the run calls back through
         * @param dialect the brain dialect the run speaks
         * @param containment the write containment the run's writes are held to
         * @param base the hire site the run is based at
         * @param running the running entry of the hire
         * @param proposal the proposal the run produced
         * @param brainProgram the brain program, empty when none is set
         * @param hiresThatEnded the events of the hires that have ended
         */
        public RanHire(HireCall call, LearnerEventStore landsIn, String hirer, String hired, String brief,
                SeatHire seat, boolean modelFromRegistry, Loaded declaredTree, Hirer deciding, List<GatedStep> steps,
                SelfEndpoint endpoint, BrainDialect dialect, WriteContainment containment, HireSite base,
                Registration running, Proposal proposal,
                Optional<Program> brainProgram, List<Event> hiresThatEnded) {
            this.call = call;
            this.landsIn = landsIn;
            this.hire.setHirer(hirer);
            this.hire.setHired(hired);
            this.hire.setBrief(brief);
            this.seat = seat;
            this.modelFromRegistry = modelFromRegistry;
            this.declaredTree = declaredTree;
            this.deciding = deciding;
            this.steps = steps;
            this.endpoint = endpoint;
            this.dialect = dialect;
            this.containment = containment;
            this.base = base;
            this.hire.setRunning(running);
            this.hire.setProposal(proposal);
            this.brainProgram = brainProgram;
            this.hiresThatEnded = hiresThatEnded;
        }
    }

    /**
     * 28i R1.1 P7: a hire of the spec-auditor that carried an {@code audit} argument writes the audit into the project record of the hirer's chat when
     * it has run, whether its gates passed or not, through {@link org.jawata.mcp.learn.ProjectRecord#auditHireEnded} and nothing else. A hire of
     * another seat and a hire with no {@code audit} write nothing and their answer carries no {@code auditRecorded}; a chat the record supplier does not
     * know, and a record that refuses the audit, write nothing, and the answer then says so in {@code auditRecorded {ok, refused}} (28i R1.1 R-A3(c)).
     */
    /** The project record of the chat the call serves, as the supplier knows it; null for a chat it does not know. */
    private org.jawata.mcp.learn.ProjectRecord recordOfTheChat(HireCall call) {
        return recordOfChat.apply(call.getServing().map(caller -> HireRegistry.shared().rootOf(caller.id())).orElse(null));
    }

    private Map<String, Object> writeAuditOfTheHire(RanHire ran) {
        Optional<org.jawata.mcp.learn.AuditOrder> held = ran.call.getHeldOrder();
        if (!"spec-auditor".equals(ran.hire.getHired()) || held.isEmpty()) {
            return Map.of();
        }
        // the entry auditRecorded of the hire's answer: whether the record took the audit, and the record's reason when it did not
        Map<String, Object> recorded = new LinkedHashMap<>();
        org.jawata.mcp.learn.ProjectRecord record = recordOfTheChat(ran.call);
        if (record == null) {
            recorded.put("ok", false);
            recorded.put("refused", "no project record is known for this chat");
            return recorded;
        }
        // 28i R1.1 P107b: the order composed when the hire started, so the row carries the versions the auditor was handed and not those of the end
        org.jawata.mcp.learn.ProjectRecord.Answer written = record.auditHireEnded(ran.hire.getProposal().plan().value(), ran.hire.getHired(), held.get(),
            ran.hire.getProposal().outcome().text());
        recorded.put("ok", written.applied());
        recorded.put("refused", written.applied() ? "" : written.reason());
        return recorded;
    }

    private ToolResponse account(RanHire ran) {
        Map<String, Object> data = new LinkedHashMap<>();
        // The two names C16 asks for, FIRST, because a record that cannot say who asked and who
        // answered is not an attribution.
        data.put("hirer", ran.hire.getHirer());
        data.put("hired", ran.hire.getHired());
        data.put("name", ran.hire.getRunning().name());
        // 28h-bugfixes H20 (e): the engine version it ran on, the one health_check reports, so a card says which engine did the work
        data.put("engineVersion", org.jawata.mcp.protocol.McpProtocolHandler.serverVersion());
        // 28h z85: the lines it wrote for its lead while it worked; an empty list is a hire that wrote none, not even a kick-off.
        data.put("progressLines", ran.hire.getRunning().progressLines());
        String corrects = getStringParam(ran.call.getArguments(), "fixes");
        if (corrects != null && !corrects.isBlank()) {
            data.put("fixes", corrects.strip());
            // FX-E1d: what the lead decided about the result it corrects, as the registry keeps it; under judgement, never verdict (the audit's key)
            HireRegistry.shared().judgementOf(corrects.strip()).ifPresent(judged -> data.put("judgement", judged.asAnswer()));
            // 28h z137: which attempt at the same task this is, so the lead sees the second useless return.
            data.put("attempt", HireRegistry.shared().attemptOf(corrects.strip()) + 1);
        }
        // 28h-bugfixes 2e W10: a run that continues a worker names the hire it continues, and the lead's word on that hire's result
        String continuedPlan = getStringParam(ran.call.getArguments(), "continues");
        if (continuedPlan != null && !continuedPlan.isBlank()) {
            data.put("continues", continuedPlan.strip());
            HireRegistry.shared().judgementOf(continuedPlan.strip()).ifPresent(judged -> data.put("judgement", judged.asAnswer()));
        }
        // WHICH BRAIN ANSWERED (D11, D48): its name, the vendor and model the registry setting names for it, and the model the run used.
        Map<String, Object> brainRow = new LinkedHashMap<>();
        brainRow.put("brain", ran.dialect.name());
        brainRow.put("vendor", ran.deciding.brainFor(ran.hire.getHired()).map(Hirer.Brain::vendor).filter(v -> !v.isBlank()).orElse("NOT NAMED IN THE REGISTRY SETTING"));
        brainRow.put("model", ran.seat.model());
        if (ran.modelFromRegistry) {
            brainRow.put("modelFromRegistry", "the registry names this model; the stored entry named the brain and no model");
        }
        data.put("brain", brainRow);
        data.put("plan", ran.hire.getProposal().plan().value());
        // The file a human reads, and the artifact it was stored as. The RUN writes both; this call
        // points at them rather than copying them into its own answer, so the record a reader opens
        // and the record the journal refers to cannot drift apart.
        data.put("artifactId", ran.hire.getProposal().artifactId());
        data.put("record", ran.hire.getProposal().record().toString());
        // S16-27: what the journal HOLDS for this run, read back by its plan id rather than
        // assumed from the write — `HiredRun` appends inside a catch that swallows, so a run whose
        // row was lost still returns a proposal.
        data.putAll(journalReportFor(ran.landsIn, ran.hire.getProposal().plan().value()));
        data.put("complete", ran.hire.getProposal().complete());
        data.put("stepsPassed", ran.hire.getProposal().stepsPassed());
        // The seat's own checks over its answer are steps of the plan too, ahead of the hirer's.
        data.put("stepsDeclared", ran.steps.size() + ran.seat.answerGates().size());
        if (!ran.seat.answerGates().isEmpty()) {
            data.put("answerGates", ran.seat.answerGates());
            data.put("answerGateRefusals", ran.hire.getProposal().answerGateRefusals());
        }
        data.put("gates", gateRows(ran.hire.getProposal()));
        // 28h z136: the one total of what the hires under this one used, so a report up the tree carries the money and time of everything below.
        HireRegistry.shared().usedUnder(ran.hire.getProposal().plan().value()).ifPresent(used -> data.put("below", used.asMap()));
        // 28h Stage 28 (i), M4: where the sprint plan this hire entered stands, so its lead reads the plan's standing and not only the hire's claim.
        plans.standingOf(ran.hire.getProposal().plan().value()).ifPresent(standing -> data.put("planStanding", standing.asMap()));
        // S10 (D18): the plan board is drawn from the ledger the moment the gates have run, by the
        // hire itself, so the plan file says what the gates say without anyone remembering to ask.
        String boardFile = getStringParam(ran.call.getArguments(), "boardFile");
        if (boardFile != null && !boardFile.isBlank()) {
            ToolResponse drawn = new PlanBoardTool(plans).execute(JSON.createObjectNode().put("file", boardFile));
            data.put("board", drawn.isSuccess() ? drawn.getData() : "NOT DRAWN: " + drawn.getError());
        }
        // EVERY CHANGED FILE ATTRIBUTED TO THE RUN — C16's clause, and the absence is an absence.
        // `changedFiles` is left OUT of the answer entirely when no census could be taken, rather
        // than sent as an empty list: a caller reading [] would be told the brain touched nothing
        // when in truth nobody looked, which is the one fact they most need right before deciding
        // whether to accept a proposal. `changedFilesBasis` is always present and says which.
        String workingDirectory = getStringParam(ran.call.getArguments(), "workingDirectory");
        ran.hire.getProposal().changed().changed().ifPresent(files -> {
            // 28h-bugfixes K23: the census is what changed in the folder while the hire ran, which holds what hires beside it wrote. A file
            // whose only recorded writers are hires outside this one's account is theirs: it is named under changedByOthers, never credited here.
            // 2b_0, the architect's C2b finding 1: a file no call recorded is another hire's only when that running hire's claims hold it, the
            // rule the commit asks too (GitTool, F28/F29), so what this answer credits is what a commit of it takes
            java.nio.file.Path top = workingDirectory == null || workingDirectory.isBlank() ? null
                : org.jawata.mcp.execution.TreeAttribution.repositoryRoot(org.jawata.core.host.HostProcesses.system(), java.nio.file.Path.of(workingDirectory));
            String plan = ran.hire.getProposal().plan().value();
            org.jawata.mcp.execution.CensusCredit.Split split = top == null
                ? new org.jawata.mcp.execution.CensusCredit.Split(files, Map.of())
                : org.jawata.mcp.execution.CensusCredit.split(files, plan, top, org.jawata.mcp.execution.WrittenFiles.shared()::writersOf,
                    HireRegistry.shared()::isOfAccount, file -> HireRegistry.shared().claimantOutside(top.resolve(file), plan));
            data.put("changedFiles", split.credited());
            data.put("changedFileCount", split.credited().size());
            if (!split.others().isEmpty()) {
                data.put("changedByOthers", split.others());
            }
            // 28h-bugfixes 2e W16 (D13 item 6): of the credited files, the ones no write was recorded for. They stay credited (a commit takes
            // them as before), but a lead is told only their number: nothing says this hire wrote them, and they may be another track's.
            // Only for a brain started over ACP, whose own editor's writes the engine sees; where the engine sees none of a brain's
            // writes, every file would be one of these, and the names are told as before.
            if (top != null && ran.brainProgram != null && ran.brainProgram.isPresent()) {
                List<String> unrecorded = org.jawata.mcp.execution.CensusCredit.unrecorded(split.credited(), top,
                    org.jawata.mcp.execution.WrittenFiles.shared()::writersOf);
                if (!unrecorded.isEmpty()) {
                    data.put("changedUnrecorded", unrecorded);
                }
            }
        });
        data.put("changedFilesBasis", ran.hire.getProposal().changed().basis());
        // 28h-bugfixes 1a M4a: what the hire wrote in other folders is counted too; changedFiles stays the census, which a commit reads
        if (workingDirectory != null && !workingDirectory.isBlank()) {
            java.nio.file.Path top = org.jawata.mcp.execution.TreeAttribution.repositoryRoot(org.jawata.core.host.HostProcesses.system(),
                java.nio.file.Path.of(workingDirectory));
            java.util.List<String> outside = org.jawata.mcp.execution.WrittenFiles.shared().outside(ran.hire.getProposal().plan().value(), top,
                ran.hire.getProposal().changed().changed().orElse(java.util.List.of()));
            if (!outside.isEmpty()) {
                data.put("changedOutside", outside);
                data.put("changedFileCount", ran.hire.getProposal().changed().changed().map(java.util.List::size).orElse(0) + outside.size());
                data.put("changedFilesBasis", data.get("changedFilesBasis") + " Files its calls and its own editor wrote outside that folder are in "
                    + "changedOutside and counted; a write a shell made outside it is not seen.");
            }
        }
        // The change file by file as old and new text, so the person asked to accept the proposal can read it (R7); a file too large to show
        // is named in changesOmitted, and the whole key is left out when there is nothing to show.
        ran.hire.getProposal().changed().changes().ifPresent(changes -> {
            data.put("changes", changes.shown().stream().map(change -> {
                Map<String, Object> file = new LinkedHashMap<>();
                file.put("path", change.path());
                file.put("oldText", change.oldText());
                file.put("newText", change.newText());
                // whether the file held nothing but HEAD when the run began: only such a file can be put back exactly (a rejected proposal)
                file.put("cleanBefore", change.cleanBefore());
                return file;
            }).toList());
            data.put("changesOmitted", changes.omitted());
                data.put(TreeAttribution.OmittedFile.ANSWER_KEY, changes.omittedFiles().stream().map(TreeAttribution.OmittedFile::toAnswer).toList());
        });
        // WHAT THE BRAIN DID, and the three absences are reported as absences. A brain that
        // published no dollar cost is not a brain that cost nothing — only one of the four does —
        // and `saidNothing` is what keeps "it produced nothing" apart from "it failed".
        data.put("cleanExit", ran.hire.getProposal().outcome().clean());
        // The brain's own session id, when the dialect has one (ACP does): a host's Agent Control can open the hire as the brain's session.
        ran.hire.getProposal().outcome().brainSessionId().ifPresent(id -> data.put("brainSessionId", id));
        // 28h-bugfixes H12, 2f S6: a hire that reached the seat's compaction size, or was cut past it, is kept as such: its successor with fixes starts from its report
        java.util.OptionalLong reachedAt = ran.hire.getRunning().limitReachedAt();
        java.util.OptionalLong cut = ran.hire.getRunning().cutAt();
        boolean pastItsSize = reachedAt.isPresent() || cut.isPresent();
        // 28h-bugfixes 2e W10 (D13 item 6), 2f S6 (c): what a correction of this hire's work goes on from, kept for EVERY ended hire, clean or not
        // and within its size or not: its own call, the session it ended in, its answer data, the context size it ended at and when. How a
        // correction goes on is EndedWork#continuedBy's to say, not this keep's.
        if (ran.call.getArguments() != null) {
            HireRegistry.shared().keepForACorrection(ran.hire.getProposal().plan().value(), new EndedWork(ran.call.getArguments().deepCopy(),
                ran.hire.getProposal().outcome().brainSessionId().orElse(""), ran.hire.getRunning().name(), ran.hire.getHired(),
                ran.call.getServing().map(org.jawata.mcp.models.CallerIdentity::id).orElse(""),
                answerDataToKeep(data, ran.hire.getProposal().outcome().text()), ran.hire.getRunning().contextTokens(),
                ran.hire.getProposal().outcome().clean(), pastItsSize, System.currentTimeMillis()));
        }
        if (pastItsSize) {
            // 28h-bugfixes H15, 2f S6 (d): the hire that names this one in fixes starts from this one's report, once
            data.put("nextHireOfThisSeat", "a hire with fixes=" + ran.hire.getProposal().plan().value() + " starts from this one's report: this one reached the seat's compaction size at "
                + (cut.isPresent() ? cut.getAsLong() : reachedAt.getAsLong()) + " tokens");
        }
        if (ran.startedFromHandover) {
            data.put("startedFrom", "the report of the earlier agent of this seat, which reached its compaction size");
        }
        // WHY it was not clean: a `false` above told a reader nothing while the exit status and the
        // last of stderr sat in a record file the run's own scratch cleanup could remove. Measured
        // 2026-10-14: a test-manager hire ended mid-sentence with cleanExit false, stoppedBy
        // absent and timedOut false, and nothing in the answer said why. Absent exit status means
        // the child was reaped before it exited.
        data.put("exitCode", ran.hire.getProposal().outcome().exitCode().isPresent()
            ? ran.hire.getProposal().outcome().exitCode().getAsInt() : null);
        if (!ran.hire.getProposal().outcome().stderrTail().isBlank()) {
            data.put("stderrTail", ran.hire.getProposal().outcome().stderrTail());
        }
        data.put("toolSteps", ran.hire.getProposal().outcome().toolSteps());
        // 28h D58 (c): a hire that reached its role's context limit says so, so its lead hires a successor for what it left.
        // The two sizes are published as numbers beside the sentence, each only when the hire reached it (2d fix engine E1b, S4).
        reachedAt.ifPresent(at -> {
            data.put("limitReachedAt", at);
            data.put("replacement", "this hire's context reached " + at
                + " tokens, the size at which its role is replaced; hire a new one for what is left, and keep the task open until its checks pass");
        });
        cut.ifPresent(at -> data.put("cutAt", at));
        // M11: WHICH calls, classified by the ENGINE's own flag. A count of calls says nothing
        // about whether any of them changed code; the names do, and the three lists that are not
        // "changed code" are reported beside the zero because a zero that hides a shell call, an
        // unclassifiable name or a call nobody could name is a clean bill for the runs the
        // measure understood least.
        ToolRegistry engine = registry.get();
        RunEffects.Classification effects = RunEffects.classify(
            ran.hire.getProposal().outcome().toolNames(), ran.hire.getProposal().outcome().unnamedToolSteps(),
            bare -> engine.getTool(bare).map(Tool::changesCode), ran.hire.getProposal().outcome().toolsOffered());
        List<String> incomplete = incompleteReasons(effects, ran.hire.getProposal().outcome(), ran.dialect);
        data.put("toolsCalled", ran.hire.getProposal().outcome().toolNames());
        // The card's line for each call, with what it looked at (28h z129). The lead is not sent it: it is not among the keys a report sends up.
        List<String> callLines = org.jawata.mcp.execution.ToolCall.lines(ran.hire.getProposal().outcome().toolNames(), ran.hire.getProposal().outcome().toolCalls());
        data.put("callLines", callLines);
        // What each of those calls' updates said (28h-C26-25 B: status, diff, output), by the same position, taken from the registration before the registry
        // forgets the hire's record; absent when no call kept anything. Like callLines it is not among the keys a report sends up.
        Map<String, Map<String, Object>> callDetails = ran.hire.getRunning().callDetailsAnswer(callLines.size());
        if (!callDetails.isEmpty()) {
            data.put("callDetails", callDetails);
        }
        // WHAT A FULL TEST RUN WAS ARGUED FOR (28h Stage 27, z27): the reasons this hire gave for the full runs it ordered stay on its record for
        // the pm that reads it; absent when it ordered none.
        List<String> fullRunReasons = HireRegistry.shared().fullRunReasonsOf(ran.hire.getProposal().plan().value());
        if (!fullRunReasons.isEmpty()) {
            data.put("fullRunReasons", fullRunReasons);
        }
        // WHAT THE CLI SAID IT OFFERED, and which of the brain's calls named something else. A call
        // to an unoffered tool is an ATTEMPT the CLI refused, not a call that ran; it is listed here
        // and kept out of the four buckets below, so a refused Write cannot read as a code change.
        ran.hire.getProposal().outcome().toolsOffered().ifPresent(offered -> data.put("toolsOffered", offered));
        data.put("attemptedButNotOffered", effects.notOffered());
        data.put("codeChangingCalls", effects.changesCode());
        // THE WORKER'S MEASURE (sprint spec, 2026-10-11): the share of its code changes made through an
        // engine tool against those made by the brain CLI's own editors, where a hand edit counts against
        // it. A run that changed no code has no share, and says so in words rather than 0.0 or 1.0.
        data.put("codeChangesThroughTools", effects.changesThroughTools());
        data.put("codeChangesByHand", effects.changesByHand());
        data.put("shareThroughTools", effects.shareThroughTools().isPresent()
            ? (Object) effects.shareThroughTools().getAsDouble() : "NO CODE CHANGE MADE");
        // TOKENS, from the brain's own final event. A brain that reported none is NOT a brain that spent
        // none: the record says so in words, and never shows zero.
        data.put("tokensReported", ran.hire.getProposal().outcome().tokens().isPresent());
        data.put("tokens", ran.hire.getProposal().outcome().tokens().isPresent()
            ? (Object) ran.hire.getProposal().outcome().tokens().get().asMap() : "NOT REPORTED BY THIS BRAIN");
        // WHAT THIS RUN ISSUED, for a PM or a chief engineer: the INSTRUCTION blocks of its answer.
        List<Instructions.Instruction> issuedHere = Instructions.parse(ran.hire.getProposal().outcome().text());
        if (!issuedHere.isEmpty()) {
            data.put("instructionsIssued", Instructions.rows(issuedHere));
        }
        // A block that is not a whole instruction (no TOOL: line, or ARGUMENTS that are no JSON object) is named here, so it cannot
        // vanish from the list above without a trace (D8).
        List<String> instructionFaults = Instructions.faults(ran.hire.getProposal().outcome().text());
        if (!instructionFaults.isEmpty()) {
            data.put("instructionFaults", instructionFaults);
        }
        // THE PM'S MEASURE, for a worker hired to carry those instructions out.
        String instructionsFrom = getStringParam(ran.call.getArguments(), "instructionsFrom");
        boolean named = instructionsFrom != null && !instructionsFrom.isBlank();
        // D57 (d): a WORKER whose brief carries INSTRUCTION blocks is scored against them by the engine itself, and its deviating steps go to
        // the observer seat beside its own seat file. No hirer has to remember to pass instructionsFrom or observerSeatFile: no real session ever
        // did, so no worker was ever checked. The blocks are read from the brief because the lead that wrote them is still running when it hires.
        List<Instructions.Instruction> briefed = named ? List.of()
            : ran.declaredTree.tree().roleOf(ran.hire.getHired()).filter(SeatTree.Role.WORKER::equals).map(worker -> Instructions.parse(ran.hire.getBrief())).orElse(List.of());
        // Stage 27 (z5): a worker briefed with BUILD instructions (new behaviour) is held to working test first; what its record broke goes to the
        // observer beside the flags of the instructions that did not run as written, and the observer is asked about the whole run once (z1).
        List<Instructions.Build> briefedBuilds = ran.declaredTree.tree().roleOf(ran.hire.getHired()).filter(SeatTree.Role.WORKER::equals)
            .map(worker -> Instructions.builds(ran.hire.getBrief())).orElse(List.of());
        List<Observer.Flag> notTestFirst = briefedBuilds.isEmpty() ? List.<Observer.Flag>of()
            : ran.hire.getProposal().notTestFirst().stream().map(why -> new Observer.Flag(briefedBuilds.size() == 1 ? briefedBuilds.get(0).number() : 0, why)).toList();
        if (named || !briefed.isEmpty() || !briefedBuilds.isEmpty()) {
            Observer.BatchJudge judge = observerJudgeOf(ran.call, ran.landsIn, ran.endpoint, ran.base, ran.hire.getProposal().plan().value());
            data.put("instructionScore", named
                ? instructionScore(ran.landsIn, instructionsFrom.trim(), ran.hire.getProposal().outcome(), engine, effects.notOffered(), judge, notTestFirst, !briefedBuilds.isEmpty())
                : briefScore(ran.call.getServing().map(org.jawata.mcp.models.CallerIdentity::id).orElse(""), briefed, ran.hire.getProposal().outcome(), engine,
                    effects.notOffered(), judge, notTestFirst, !briefedBuilds.isEmpty()));
        }
        // 28hb-19: a worker briefed in prose never comes here. Its brief is refused before it starts (BRIEF_NOT_NUMBERED), which replaces the
        // "not checked" score of 28h-C26-11.
        // Stage 27 (z2): a lead edits no code. Its brain may keep an editor of its own (Cursor's agent runs in its normal mode, which is what
        // keeps `hire` for it), so what it wrote outside the documents is read from its own stream and goes to the observer, once, and to the
        // hirer in this answer.
        // 28h-bugfixes K24: and a reviewer. The architect and the consultant run on brains (cursor-agent) whose write bound is only an
        // instruction, breached in 5 of 15 measured runs, so a review that wrote code had it put back no more than a lead's did: not at all.
        if (ran.declaredTree.tree().roleOf(ran.hire.getHired()).filter(role -> role != SeatTree.Role.WORKER).isPresent()) {
            List<Observer.Flag> ownWrites = org.jawata.mcp.execution.OwnWrites.flags(ran.hire.getProposal().outcome().toolCalls());
            if (!ownWrites.isEmpty()) {
                data.put("ownWrites", observedOf(Observer.observe(List.of(), ran.hire.getProposal().outcome().toolCalls(),
                    bare -> engine.getTool(bare).map(Tool::changesCode), ownWrites, observerJudgeOf(ran.call, ran.landsIn, ran.endpoint, ran.base, ran.hire.getProposal().plan().value()), false)));
            }
            // C27-22, his word that it must not be possible: the code it wrote is put back, whatever way it wrote it (the folder is read, not the
            // stream, so a shell or a patch is seen too), and a file that held the person's own changes before the run is kept and named.
            // 28h Stage 27 (z53): only what the lead itself wrote. A file a hire it started changed is that hire's code and stays.
            String putBack = ran.base.workingDirectory() == null ? ""
                : org.jawata.mcp.agent.OwnCodeTakeBack.of(host, ran.base.workingDirectory().toString(),
                    org.jawata.mcp.execution.LeadTakeBack.seen(
                        withoutPaths(ran.hire.getProposal().changed(), pathsChangedByHiresOf(ran.hire.getProposal().plan().value(), ran.hiresThatEnded)),
                        org.jawata.mcp.execution.LeadTakeBack.othersWorked(ran.hire.getProposal().plan().value(), HireRegistry.shared().runningOutside(ran.hire.getProposal().plan().value()), ran.hiresThatEnded),
                        org.jawata.mcp.execution.OwnWrites.pathsWritten(ran.hire.getProposal().outcome().toolCalls())));
            if (!putBack.isEmpty()) {
                data.put("ownCodePutBack", putBack);
            }
        }
        data.put("shellCalls", effects.shell());
        // Stage 27 (o): how the run used jawata, for the card Agent Control draws. Not observed when calls were counted and none named.
        Map<String, Object> toolUse = new LinkedHashMap<>(org.jawata.mcp.execution.ToolUse.of(
            ran.hire.getProposal().outcome().toolCalls(), ran.hire.getProposal().outcome().toolSteps(), bare -> engine.getTool(bare).isPresent(),
            org.jawata.mcp.execution.CallOutcomes.shared().take(ran.hire.getProposal().plan().value())).asMap());
        // The steps the run declared whose gate did not pass: a run that ended with such a step is not one whose steps were checked.
        int stepsOpen = ran.steps.size() + ran.seat.answerGates().size() - ran.hire.getProposal().stepsPassed();
        if (stepsOpen > 0) {
            toolUse.put("stepsOpen", stepsOpen);
        }
        // 28h-bugfixes H34: a program that can start agents of its own, which jawata cannot switch off, is named on every card it runs, never
        // left silent; a call it made to one is listed under ownAgents
        if (ran.seat.brain().can(org.jawata.mcp.execution.SeatHire.Brain.Can.START_UNHELD_AGENTS)) {
            toolUse.put("ownAgentsUnheld", ran.seat.brain().label());
        }
        data.put("toolUse", toolUse);
        // 28h-bugfixes 2e W19 (D13 item 9): what the hire read, by kind, by item and by arrival. The engine kept what it answered while the
        // hire ran; its reads with the program's own reader are in its stream and are added here, with no size. A lead's record also names
        // the items more than one agent read: itself and the hires that ended under it while it ran.
        String planOfTheRun = ran.hire.getProposal().plan().value();
        org.jawata.mcp.execution.ReadRecord reads = org.jawata.mcp.execution.ReadRecord.shared();
        ran.hire.getProposal().outcome().toolCalls()
            .forEach(call -> org.jawata.mcp.execution.ReadRecord.ownRead(call).ifPresent(read -> reads.record(planOfTheRun, read)));
        Map<String, Object> read = reads.of(planOfTheRun, ran.hire.getRunning().arrival());
        Map<String, String> agentsOfTheRun = new LinkedHashMap<>();
        agentsOfTheRun.put(planOfTheRun, ran.hire.getRunning().name() + " · " + ran.hire.getHired());
        for (HireRegistry.Event ended : ran.hiresThatEnded) {
            if (!ended.planId().isEmpty() && HireRegistry.shared().leadsOrIsAbove(planOfTheRun, ended.leadId())) {
                agentsOfTheRun.put(ended.planId(), ended.name() + " · " + ended.seat());
            }
        }
        List<Map<String, Object>> readByMoreThanOne = reads.byMoreThanOne(agentsOfTheRun);
        if (!readByMoreThanOne.isEmpty()) {
            read.put("readByMoreThanOne", readByMoreThanOne);
        }
        data.put("read", read);
        data.put("unclassifiedCalls", effects.unknown());
        data.put("unnamedToolSteps", effects.unnamed());
        data.put("performedNoCodeChangingOperation", effects.performedNoCodeChangingOperation());
        data.put("noCodeChangeIsComplete", incomplete.isEmpty());
        data.put("noCodeChangeIncompleteBecause", incomplete);
        data.put("timedOut", ran.hire.getProposal().outcome().timedOut());
        ran.hire.getProposal().outcome().costUsd().ifPresentOrElse(
            cost -> data.put("costUsd", cost),
            () -> data.put("costUsd", "NOT PUBLISHED BY THIS BRAIN"));
        ran.hire.getProposal().outcome().stoppedBy().ifPresent(why -> data.put("stoppedBy", why));
        data.put("answer", ran.hire.getProposal().outcome().text());
        // S11 (D50b): a review routed to the spec-auditor seat comes back with its verdict read out, SIGN-OFF or REFUSE, so the issuer
        // acts on the verdict and not on a reading of prose. An answer with no verdict line says so and is not a sign-off.
        if ("spec-auditor".equals(ran.hire.getHired())) {
            data.put("verdict", verdictWord(org.jawata.mcp.learn.Audit.Verdict.readFrom(ran.hire.getProposal().outcome().text())));
        }
        Map<String, Object> auditRecorded = writeAuditOfTheHire(ran);
        if (!auditRecorded.isEmpty()) {
            data.put("auditRecorded", auditRecorded);
        }
        // C16's own clause: a brain that cannot be told which tools to attach is REPORTED here
        // rather than quietly left out of the count.
        data.put("toolAttachment", ran.dialect.toolAttachment().report());
        // 28h Stage 27 (z21): the PATH the brain was started with (an ACP program's own environment first, otherwise the engine's), so a tool the
        // hire could not find ("mvn: not found") can be read against it
        data.put("brainPath", ran.brainProgram.map(program -> AcpBrainSession.Conversation.pathOf(ran.base, program))
            .orElse(java.util.Optional.ofNullable(System.getenv("PATH")).orElse("NOT SET")));
        // WHAT STOPS THIS BRAIN WRITING, and whether this run's own log bears it out.
        data.put("writeContainment", ran.containment.report());
        data.put("writeContainmentBasis", ran.containment.basis().name());
        data.put("writeContainmentWitnessed",
            HiredRun.writeWitness(ran.containment, ran.hire.getProposal().outcome().toolsOffered()));
        data.put("toolsSettableByTheHirer", ran.dialect.toolAttachment().settableByTheHirer());
        // A brain whose writes no mechanism refuses is hired, and the answer says so, in the words the run's own manifest carries.
        List<String> writeWarnings = HiredRun.writeWarnings(ran.dialect.name(), ran.containment);
        // 28h-bugfixes 2d (C27-51, decision 16): a seat that must not write, on a brain whose writes only an instruction holds back, is told so in
        // words after the brain's own warning, and as data. A warning only: the hire above has run.
        java.util.Optional<org.jawata.mcp.execution.SeatWriteWarning.Warning> seatWarning = org.jawata.mcp.execution.SeatWriteWarning.about(ran.seat);
        if (seatWarning.isPresent()) {
            writeWarnings = seatWarning.get().appendedTo(writeWarnings);
            data.put("seatWriteWarning", seatWarning.get().asMap());
        }
        if (!writeWarnings.isEmpty()) {
            data.put("warnings", writeWarnings);
        }
        // 28h z137: where this seat's work goes when its returns stay useless (a developer's to the senior developer). The lead judges the return
        // and makes that hire; the engine hires nobody by itself.
        ran.deciding.escalateTo(ran.hire.getHired()).ifPresent(next -> data.put("escalatesTo", next));
        if (ran.declaredTree.refused()) {
            data.put("seatTreeRefused", ran.declaredTree.refusals());
        }
        if (!ran.declaredTree.unreadable().isEmpty()) {
            data.put("seatFilesNotRead", ran.declaredTree.unreadable());
        }
        return ToolResponse.success(data);
    }

    /**
     * The answer data of an ended hire that a later correction reads (2f S6): its plan, changed files, changes, steps, gate rows and, as {@code answer}, what
     * the brain answered, as JSON text. The keys not listed here stay out, so what is kept is what {@link EndedWork} reads and no more.
     *
     * @param data       the answer data built so far for the hire
     * @param answerText what the brain answered
     * @return the JSON text of the kept answer data
     */
    private static String answerDataToKeep(Map<String, Object> data, String answerText) {
        com.fasterxml.jackson.databind.node.ObjectNode kept = JSON.createObjectNode();
        for (String key : List.of("plan", "changedFiles", "changes", "stepsPassed", "stepsDeclared", "gates")) {
            if (data.containsKey(key)) {
                kept.set(key, JSON.valueToTree(data.get(key)));
            }
        }
        kept.put("answer", answerText == null ? "" : answerText);
        return kept.toString();
    }

    /** Collects every hire the registry reports finished until the returned action is run (28h Stage 27, z53). */
    private static Runnable listeningForEndedHires(List<HireRegistry.Event> into) {
        return HireRegistry.shared().subscribe(event -> {
            if ("finished".equals(event.kind())) {
                into.add(event);
            }
        });
    }

    /**
     * The files named as changed by the answers of the hires this lead started, directly or through other hires: an event belongs to the lead when its
     * lead id is the lead's plan id or the plan id of a hire already shown to belong to it (28h Stage 27, z53). The tree is the one the lead's
     * take-back asks too ({@link org.jawata.mcp.execution.LeadTakeBack#treeOf}), computed in one place (2b_0, the architect's C2b finding 8).
     */
    private static Set<String> pathsChangedByHiresOf(String leadPlan, List<HireRegistry.Event> ended) {
        Set<String> tree = org.jawata.mcp.execution.LeadTakeBack.treeOf(leadPlan, ended);
        Set<String> paths = new java.util.HashSet<>();
        for (HireRegistry.Event event : ended) {
            if (!event.planId().equals(leadPlan) && tree.contains(event.planId()) && event.answer() != null) {
                event.answer().path("changedFiles").forEach(file -> paths.add(file.asText()));
            }
        }
        return paths;
    }

    /** What the run changed without the named paths: the shown rows and the changed list lose them, the omitted names and the basis are kept. */
    private static org.jawata.mcp.execution.TreeAttribution.Attribution withoutPaths(org.jawata.mcp.execution.TreeAttribution.Attribution changed, Set<String> paths) {
        if (paths.isEmpty()) {
            return changed;
        }
        return new org.jawata.mcp.execution.TreeAttribution.Attribution(
            changed.changed().map(files -> files.stream().filter(file -> !paths.contains(file)).toList()),
            changed.basis(),
            changed.changes().map(changes -> new org.jawata.mcp.execution.TreeAttribution.Changes(
                changes.shown().stream().filter(row -> !paths.contains(row.path())).toList(), changes.omitted(), changes.omittedFiles())));
    }

    /**
     * What the journal holds for a run, from its rows read back by the run's plan id (S16-27) — so
     * "journalled" is something the answer SHOWS rather than something a caller assumes.
     *
     * <p>THREE states, never two. {@code landed} carries the run's own row: which brain, and the
     * payload naming the artifact and how far the plan got. {@code not landed} means the journal
     * was read and holds no hired-run row for the plan; the store's own count of dropped writes is
     * named beside it, because a write the store gave up on is how that usually happens.
     * {@code unknown} means the journal could not be read at all. That says nothing about the row,
     * and reporting it as "not landed" would be a claim nobody established.</p>
     *
     * @param read          the journal's rows for the plan, or absent when it could not be read
     * @param droppedWrites the store's own count of writes it gave up on
     */
    static Map<String, Object> journalReport(Optional<List<LearnerEvent>> read, long droppedWrites) {
        Map<String, Object> report = new LinkedHashMap<>();
        if (read.isEmpty()) {
            report.put("journal", "unknown");
            report.put("journalBasis", "the journal could not be read back, so whether this run's row"
                + " landed is not established — which is not the same as its being absent");
            return report;
        }
        Optional<LearnerEvent> row = read.get().stream()
            .filter(event -> LearnerEvent.KIND_HIRED_RUN.equals(event.kind()))
            .reduce((earlier, later) -> later);
        if (row.isEmpty()) {
            report.put("journal", "not landed");
            report.put("journalBasis", "read back from the journal by this run's plan id: no"
                + " hired-run row is there. The journal has counted " + droppedWrites
                + " dropped write(s) since this resident started");
            return report;
        }
        Map<String, Object> shown = new LinkedHashMap<>();
        shown.put("kind", row.get().kind());
        shown.put("brain", row.get().tool());
        shown.put("detail", detailOf(row.get().detailJson()));
        report.put("journal", "landed");
        report.put("journalRow", shown);
        report.put("journalBasis", "read back from the journal by this run's plan id");
        return report;
    }

    /**
     * What the hire answer carries for a run's journal: the journal is read by the run's plan id, and a read that
     * does not answer is named as not an absence.
     */
    static Map<String, Object> journalReportFor(LearnerEventStore journal, String plan) {
        try {
            return journalReport(journal.eventsOfSession(plan), journal.failedWrites());
        } catch (org.jawata.mcp.knowledge.StoreReadLimit.StoreNotAnsweringException notAnswering) {
            Map<String, Object> report = journalReport(Optional.empty(), journal.failedWrites());
            report.put("journalNotAnswering", "The journal was NOT read — this is not an absence: " + notAnswering.getMessage());
            return report;
        }
    }

    /**
     * HOW MANY OF THE ISSUER'S INSTRUCTIONS THE WORKER RAN AS WRITTEN, and what the issuer spent per
     * instruction that did (the sprint spec's measure for the PM). Both halves are read from the hire
     * records: the issuer's from its journal row (the instructions its answer carried and the tokens its
     * brain reported), the worker's from the calls its own event stream showed. Whatever cannot be
     * computed says why in words; a missing figure is never a zero.
     * @param refusedAttempts the names of calls the brain's CLI never offered, which it answered with an
     *     error and did nothing: neither the instruction nor rework nor a code change, the same
     *     reading the worker's share-through-tools figure takes
     * @param buildInstructed whether the worker's brief also holds a BUILD instruction, whose work is its own editor writes
     */
    static Map<String,Object> instructionScore(LearnerEventStore journal, String issuerPlan, HiredBrain.Outcome worker, ToolRegistry engine, List<String> refusedAttempts, Observer.BatchJudge judge, List<Observer.Flag> more, boolean buildInstructed) {
        Map<String, Object> score = new LinkedHashMap<>();
        score.put("issuerPlan", issuerPlan);
        Optional<List<LearnerEvent>> read;
        try {
            read = journal.eventsOfSession(issuerPlan);
        } catch (org.jawata.mcp.knowledge.StoreReadLimit.StoreNotAnsweringException notAnswering) {
            score.put("computable", false);
            score.put("because", "the journal was not read: " + notAnswering.getMessage());
            return score;
        }
        Optional<LearnerEvent> row = read.flatMap(events -> events.stream()
            .filter(event -> LearnerEvent.KIND_HIRED_RUN.equals(event.kind()))
            .reduce((earlier, later) -> later));
        if (row.isEmpty()) {
            score.put("computable", false);
            score.put("because", "the journal holds no hired-run row for plan " + issuerPlan
                + (read.isEmpty() ? " (the journal could not be read)" : ""));
            return score;
        }
        JsonNode detail;
        try {
            detail = JSON.readTree(row.get().detailJson());
        } catch (IOException | RuntimeException e) {
            score.put("computable", false);
            score.put("because", "the issuer's journal row could not be read back: " + e.getMessage());
            return score;
        }
        List<Instructions.Instruction> issued = Instructions.fromRows(detail.path("instructions"));
        // C27 audit: an issuer that only asked for behaviour to be built has nothing the worker could have run as written, and what the worker
        // did against its BUILD instruction is still read and judged, so only a run with neither has nothing to say.
        if (issued.isEmpty() && more.isEmpty()) {
            score.put("computable", false);
            score.put("because", "the issuer's answer carried no INSTRUCTION block, so there is nothing to have run as written");
            return score;
        }
        if (worker.toolCalls().isEmpty() && worker.toolSteps() > 0) {
            score.put("computable", false);
            score.put("because", "the worker's brain shows how many calls it made but not what it passed, so"
                + " whether any ran as written cannot be read");
            return score;
        }
        Instructions.Score s = scoreAndObserve(worker, engine, refusedAttempts, judge, score, issued, more, buildInstructed);
        JsonNode spent = detail.path("tokensSpent");
        if (!spent.isNumber()) {
            score.put("issuerTokensPerInstruction", "NOT COMPUTABLE: the issuer's brain reported no tokens");
        } else if (s.ranAsWritten() == 0) {
            score.put("issuerTokensSpent", spent.asLong());
            score.put("issuerTokensPerInstruction", "NOT COMPUTABLE: no instruction ran as written");
        } else {
            score.put("issuerTokensSpent", spent.asLong());
            score.put("issuerTokensPerInstruction", (double) spent.asLong() / s.ranAsWritten());
        }
        return score;
    }

    /**
     * D57 (d): the score of a worker against the INSTRUCTION blocks of its own brief, which is how a lead hands its instructions over while it
     * is still running. The same reading as {@link #instructionScore}, except that the issuer's tokens are not recorded yet, which is said.
     *
     * @param issuer the id of the caller that issued the worker: the plan of the lead's own hire, or a conversation's id
     * @param buildInstructed whether the brief also holds a BUILD instruction, whose work is the worker's own editor writes
     */
    static Map<String,Object> briefScore(String issuer, List<Instructions.Instruction> issued, HiredBrain.Outcome worker, ToolRegistry engine,
            List<String> refusedAttempts, Observer.BatchJudge judge, List<Observer.Flag> more, boolean buildInstructed) {
        Map<String, Object> score = new LinkedHashMap<>();
        score.put("issuerPlan", issuer);
        score.put("instructionsFrom", "the brief of this hire");
        if (worker.toolCalls().isEmpty() && worker.toolSteps() > 0) {
            score.put("computable", false);
            score.put("because", "the worker's brain shows how many calls it made but not what it passed, so"
                + " whether any ran as written cannot be read");
            return score;
        }
        scoreAndObserve(worker, engine, refusedAttempts, judge, score, issued, more, buildInstructed);
        score.put("issuerTokensPerInstruction", "NOT COMPUTABLE: the instructions came in this hire's brief while their issuer was still"
            + " running, so its tokens are not recorded yet");
        return score;
    }

    /**
     * D57 (d): the observer seat file in the same folder as the worker's own seat file, when there is one and it is switched on. A seat
     * switched off in the Seats view judges nothing, so a deviating step is then listed as unjudged.
     */
    private Optional<String> observerBeside(String workerSeatFile) {
        if (workerSeatFile == null || workerSeatFile.isBlank()) {
            return Optional.empty();
        }
        try {
            // Sprint 28h-bugfixes D1: through the role door, so a worker on its own text still finds the seats folder's observer.
            Path observer = SeatSettingsService.roleBeside(Path.of(workerSeatFile.trim()), "observer");
            if (!Files.isRegularFile(observer) || !SeatHire.read(readSeatFile(observer.toString())).enabled()) {
                return Optional.empty();
            }
            return Optional.of(observer.toString());
        } catch (IOException | RuntimeException unreadable) {
            return Optional.empty();
        }
    }

    private static Instructions.Score scoreAndObserve(HiredBrain.Outcome worker, ToolRegistry engine,
            List<String> refusedAttempts, Observer.BatchJudge judge, Map<String, Object> score,
            List<Instructions.Instruction> issued, List<Observer.Flag> more, boolean buildInstructed) {
        var made = worker.toolCalls().stream()
            .filter(call -> !refusedAttempts.contains(call.name()))
            .toList();
        Instructions.Score s = Instructions.score(issued, made,
            bare -> engine.getTool(bare).map(Tool::changesCode));
        score.put("computable", true);
        score.put("instructionsIssued", s.issued());
        score.put("ranAsWritten", s.ranAsWritten());
        score.put("notAsWritten", s.notAsWritten());
        score.put("extraCodeChangingCalls", s.extraCodeChangingCalls());
        // THE OBSERVER (S11, D13): the rule tier always runs; the judging tier runs when a judge is given. A correction names the number
        // of the instruction it came from, and it goes to the issuer by being in the answer the issuer reads. A flag nobody judged is
        // listed as unjudged, never dropped.
        // Stage 27 (z1): the judge is asked ONCE about this whole run, over every flag the rules raised, and not once per flag.
        Observer.Observation seen = Observer.observe(issued, made, bare -> engine.getTool(bare).map(Tool::changesCode), more, judge, buildInstructed);
        score.put("observer", observedOf(seen));
        return s;
    }

    /** What one observation found, as the answer carries it: the flags, the corrections by instruction number and the flags nobody judged. */
    private static Map<String, Object> observedOf(Observer.Observation seen) {
        Map<String, Object> observed = new LinkedHashMap<>();
        observed.put("flagged", seen.flagged().stream().map(f -> Map.of("instruction", f.instruction(), "why", f.why())).toList());
        observed.put("corrections", seen.corrections().stream().map(c -> Map.of("instruction", c.instruction(), "text", c.text())).toList());
        observed.put("unjudged", seen.unjudged().stream().map(f -> Map.of("instruction", f.instruction(), "why", f.why())).toList());
        return observed;
    }

    /**
     * The judge of the observer seat that sits beside the hired seat's own file, or null when there is none or it is switched off: the flags
     * of a run are then listed as unjudged and not as clear.
     *
     * @param judged the plan id of the worker whose steps the observer checks; the observer runs as a hire under it (28hb-136)
     */
    private Observer.BatchJudge observerJudgeOf(HireCall call, LearnerEventStore landsIn, SelfEndpoint endpoint, HireSite base, String judged) {
        String observerSeatFile = Optional.ofNullable(getStringParam(call.getArguments(), "observerSeatFile")).filter(file -> !file.isBlank())
            .or(() -> observerBeside(getStringParam(call.getArguments(), "seatFile")))
            .orElse(null);
        return observerSeatFile == null
            ? null
            : hiredJudge(observerSeatFile.trim(), landsIn, endpoint, base, call.getServing().map(org.jawata.mcp.models.CallerIdentity::id), judged);
    }

    /**
     * The observer's judging tier: the observer seat, hired through the same path as any seat, shown every flagged step of one worker's run
     * in ONE hire (Stage 27 (z1)). A hire that cannot be made or answers with no verdict line gives no verdict, so the flags are reported as
     * unjudged and not as clear.
     *
     * @param judgeIssuer the id of the caller that issued the worker the judge judges, captured when the hire was requested
     * @param judged      the plan id of the worker whose steps the observer checks; the observer runs as a hire of its own under it (28hb-136)
     */
    private Observer.BatchJudge hiredJudge(String seatFile, LearnerEventStore landsIn, SelfEndpoint endpoint, HireSite base, Optional<String> judgeIssuer, String judged) {
        // The judge's plan belongs to the session that issued the worker it judges: a plan nobody owns is listed to every caller and would hold
        // their turns while the judge runs (S10, F7). It is handed in by the call, which read it from the thread that made the call, because this
        // method may run on an engine thread that has no caller of its own.
        Optional<String> issuer = judgeIssuer;
        return (flags, issued, window) -> {
            try {
                SeatHire observerSeat = SeatHire.read(readSeatFile(seatFile));
                ToolRegistry engineTools = registry.get();
                List<String> hidden = observerSeat.toolsToHide(engineTools.getToolNames().stream()
                    .filter(name -> engineTools.getTool(name).map(Tool::changesCode).orElse(false))
                    .toList());
                // Each flagged batch is its own hire and record and starts its own observer session (C2f P5): the observer's brain is started over
                // the agent protocol, like any hire, and no session is recalled from an earlier batch or kept for a later one.
                String observerBrain = observerSeat.brain().label();
                Optional<AcpBrainSession.Program> acp = settings.get().get(BRAINS_SETTING).flatMap(text -> AcpBrainSession.programFor(text, observerBrain));
                HiredRun judging = new HiredRun(host, artifacts, plans, landsIn, endpoint, rules).ownedBy(issuer)
                    // 28i R1.3 S2 (c): the record of the chat the observed worker's issuer belongs to, the same record recordOfTheChat answers from.
                    .attachingUnder(issuer.map(id -> recordOfChat.apply(HireRegistry.shared().rootOf(id))).orElse(null));
                // 28hb-136: the observer is a hire of its own under the worker it checks. Run on the worker's thread, while the worker is still
                // registered there, its plan became the worker's and its card showed the worker's name, ending as a failed hire.
                String brief = Observer.briefFor(flags, issued, window);
                HiredRun.Proposal verdict = HireRegistry.shared().asOwnHire("observer", brief, "checks the steps of "
                    + HireRegistry.shared().labelOf(judged), judged, own -> {
                        try {
                            HiredRun.Proposal made = judging.issue(observerSeat, base, brief,
                                List.of(new GatedStep(0, "health_check", JSON.createObjectNode())), new ToolGateRunner(engineTools), hidden, acp);
                            com.fasterxml.jackson.databind.node.ObjectNode answer = JSON.createObjectNode().put("plan", made.plan().value())
                                .put("name", own.name()).put("cleanExit", made.outcome().clean()).put("answer", made.outcome().text());
                            made.outcome().costUsd().ifPresent(cost -> answer.put("costUsd", cost));
                            HireRegistry.shared().record("observer", brief, answer);
                            return made;
                        } catch (IOException e) {
                            throw new java.io.UncheckedIOException(e);
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                            return null;
                        }
                    });
                if (verdict == null) {
                    return Optional.empty();
                }
                List<Observer.Point> points = Observer.pointsOf(verdict.outcome().text());
                return points.isEmpty() ? Optional.empty() : Optional.of(points);
            } catch (IOException | RuntimeException e) {
                return Optional.empty();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return Optional.empty();
            }
        };
    }

    /** The words a hire's answer gives for a verdict the one reader {@link org.jawata.mcp.learn.Audit.Verdict#readFrom} read: SIGN-OFF, REFUSE, or NO VERDICT. */
    private static String verdictWord(org.jawata.mcp.learn.Audit.Verdict verdict) {
        return switch (verdict) {
            case SIGN_OFF -> "SIGN-OFF";
            case REFUSE -> "REFUSE";
            case NONE -> "NO VERDICT";
        };
    }

    /** A row's payload as an object, or as the text it was written as when it does not parse. */
    private static Object detailOf(String json) {
        if (json == null) {
            return null;
        }
        try {
            return JSON.readValue(json, Map.class);
        } catch (IOException e) {
            return json;
        }
    }

    /**
     * Why "this run changed no code" cannot be taken as complete — empty only when it can.
     *
     * <p>The call classification is not the whole question. A zero over a stream the dialect
     * only partly observes, over lines the reader could not parse, or over a run a ceiling cut
     * short (calls the brain made after the reader stopped are not in the list) is a clean bill
     * for exactly the runs the measure saw least. Every reason is named, so a reader sees WHICH
     * blind spot stands behind the zero rather than a bare false.</p>
     */
    private static List<String> incompleteReasons(RunEffects.Classification effects,
            HiredBrain.Outcome outcome, BrainDialect dialect) {
        List<String> reasons = new ArrayList<>(effects.incompleteBecause());
        if (!dialect.observesEveryCall()) {
            reasons.add(dialect.name() + " does not show every call it makes, by name");
        }
        if (outcome.unreadableLines() > 0) {
            reasons.add(outcome.unreadableLines() + " output line(s) could not be read");
        }
        if (!outcome.clean() || outcome.stoppedBy().isPresent()) {
            reasons.add("the run did not end on its own: calls after the reader stopped are unseen");
        }
        return List.copyOf(reasons);
    }

    /**
     * One row per declared gate, in order, each saying whether it ANSWERED as well as what it
     * counted.
     *
     * <p>Both fields, always, and never the count alone. A gate that did not answer reports zero
     * errors exactly as a clean one does — {@link ToolGateRunner} exists for that reason — so a row
     * carrying only {@code errorCount} would let a reader take four distinct failures for a pass.
     * What it cannot say is WHICH of those four, because {@code GateOutcome} has nowhere to put it;
     * that is filed as S16-10 and lives in the resident's log meanwhile.</p>
     */
    private static List<Map<String, Object>> gateRows(HiredRun.Proposal proposal) {
        List<Map<String, Object>> rows = new ArrayList<>();
        proposal.gates().forEach(gate -> {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("tool", gate.tool());
            row.put("errorCount", gate.errorCount());
            row.put("answered", gate.succeeded());
            // S16-10: WHICH of the four ways it failed to answer, so the hirer is sent to the
            // plan, the tool's complaint or the reader rather than to the log.
            if (gate.notAnsweredBecause() != null) {
                row.put("notAnsweredBecause", gate.notAnsweredBecause());
            }
            // Q11b: a search gate carries how many matches it found, so a search that found none reads as found no match
            if (gate.found() != null) {
                row.put("found", gate.found());
            }
            // 28h-bugfixes H8 (b): the tests a failed test check names, for the lead to read
            if (gate.failures() != null) {
                row.put("failures", gate.failures());
            }
            // K6 (Q5.2): the gate's own words, stated once by GateOutcome; the card and the report print them
            row.put("verdict", gate.verdict());
            rows.add(row);
        });
        return rows;
    }

    /** Package-private so a test can hand over text without a file on disk. */
    String readSeatFile(String path) throws IOException {
        // Sprint 28h-bugfixes D1: with the settings the studio stores beside the role texts laid over it, never written into it.
        return SeatSettingsService.roleTextLaid(Path.of(path));
    }

    /**
     * The declared gates, in the order given — and the INDEX is the position, not a caller input.
     *
     * <p>A step that named its own index could name one twice or skip one, and the plan ledger
     * advances by position; letting a caller choose it would make a plan that cannot be followed
     * expressible.</p>
     */
    private static List<GatedStep> gatedSteps(JsonNode arguments) {
        JsonNode declared = arguments.path("steps");
        if (!declared.isArray()) {
            throw new IllegalArgumentException("steps must be an array, and a hire needs at least one gate. " + WHAT_A_STEP_IS);
        }
        List<GatedStep> steps = new ArrayList<>();
        for (int i = 0; i < declared.size(); i++) {
            JsonNode step = declared.get(i);
            String tool = step.path("tool").asText("");
            if (tool.isBlank()) {
                throw new IllegalArgumentException("step " + i + " names no tool");
            }
            JsonNode args = step.path("arguments");
            steps.add(new GatedStep(i, tool, args.isObject() ? args
                : com.fasterxml.jackson.databind.node.JsonNodeFactory.instance.objectNode(), step.path("expect").isObject() ? step.path("expect") : null));
        }
        return steps;
    }
}
