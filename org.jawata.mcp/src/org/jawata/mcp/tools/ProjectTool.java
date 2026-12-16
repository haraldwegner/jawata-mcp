package org.jawata.mcp.tools;

import java.io.UncheckedIOException;
import java.nio.file.DirectoryNotEmptyException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import org.jawata.mcp.learn.ProjectRecord;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.spi.host.HostWorkspace;
import org.jawata.spi.lang.LoadedWorkspace;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * Sprint 16b/A (v1.1.1) — workspace-membership front door, collapsing
 * list_projects / add_project / remove_project by {@code action}. (load_project
 * stays separate — it installs the workspace service.) Not read-only (add/remove
 * mutate workspace state).
 */
public class ProjectTool implements Tool {

    /** His commands: given on the person's channel in the view; this tool, which agents call, refuses each and never applies one. */
    private static final List<String> HIS_COMMANDS = ProjectRecord.HIS_COMMANDS;

    private static final List<String> ACTIONS = java.util.stream.Stream.concat(
        List.of("list", "add", "remove", "sprint_add", "stage_add", "phase_add", "sprint_deliverables", "status", "sprint_found", "unowned_decisions",
            "order_done").stream(),
        HIS_COMMANDS.stream()).toList();

    /** The agent-side actions that change the project record; each is refused while the record cannot be written ({@link ProjectRecord#cannotBeWritten}). */
    private static final List<String> CHANGES_THE_RECORD = List.of("sprint_add", "stage_add", "phase_add", "sprint_deliverables", "sprint_found", "order_done");

    private final ListProjectsTool list;
    private final AddProjectTool add;
    private final RemoveProjectTool remove;
    private final org.jawata.mcp.learn.ProjectRecord record;

    /**
     * @param serviceSupplier the language's loaded workspace, read at call time
     * @param workspace       whether the engine owns the workspace; when it does not, add and remove are refused
     */
    public ProjectTool(Supplier<? extends LoadedWorkspace> serviceSupplier, HostWorkspace workspace) {
        this.list = new ListProjectsTool(serviceSupplier);
        this.add = new AddProjectTool(serviceSupplier, workspace);
        this.remove = new RemoveProjectTool(serviceSupplier, workspace);
        this.record = org.jawata.mcp.learn.ProjectRecord.inMemory();
    }

    /**
     * The tool over the project record of the engine's workspace: the agent-side actions enter sprints and stages into it and read it.
     *
     * @param serviceSupplier the language's loaded workspace, read at call time
     * @param workspace       whether the engine owns the workspace; when it does not, add and remove are refused
     * @param record          the project record of the engine's workspace
     */
    public ProjectTool(Supplier<? extends LoadedWorkspace> serviceSupplier, HostWorkspace workspace, org.jawata.mcp.learn.ProjectRecord record) {
        this.list = new ListProjectsTool(serviceSupplier);
        this.add = new AddProjectTool(serviceSupplier, workspace);
        this.remove = new RemoveProjectTool(serviceSupplier, workspace);
        this.record = record;
    }

    @Override
    public String getName() {
        return "project";
    }

    /** The tool as a whole names no language and is not Java: its record actions are the Project Manager's record, which the host holds. */
    @Override
    public boolean answersAboutJava() {
        return false;
    }

    /** The actions that are about the Java projects of the workspace; every other action is the project record. */
    private static final List<String> ABOUT_JAVA = List.of("list", "add", "remove");

    /** Only {@code list}, {@code add} and {@code remove} concern the Java projects of the workspace (28hb-292, R2F2); a call with no action is not Java. */
    @Override
    public boolean answersAboutJava(JsonNode arguments) {
        return arguments != null && arguments.hasNonNull("action") && ABOUT_JAVA.contains(arguments.get("action").asText());
    }

    @Override
    public String getDescription() {
        return """
            Manage projects in the loaded workspace.

            USAGE: project(action="<action>", ...)
            ACTIONS: list, add, remove, sprint_add, stage_add, phase_add, sprint_deliverables, status, unowned_decisions, sprint_found, order_done.
            HIS COMMANDS, given by the person on his channel in the view and refused for agents (a call of one changes nothing):
            %s.

            - list   — list loaded projects (projectKey, path, counts). (no params)
            - add    — add a project to the workspace. Needs: projectPath.
            - remove — drop a project from the workspace. Needs: projectKey.
            - sprint_add — make a sprint's folder in the plans folder (brainstorm.md, spec.md, plan.md, evidence/) and enter the sprint in
                           the project record. Needs: name. Optional: startupDocument (path of the start-up document the sprint was cut from).
            - stage_add  — enter a stage UNMARKED into a sprint. Needs: sprint, id, title, origin (his quoted words, finding ids, or
                           'from the plan'), releaseAdvice (yes or no). Optional: after (stage id to enter it after), releaseReason,
                           phase (the phase of the sprint the stage is in; cut it with phase_add first).
            - phase_add  — cut a phase into a sprint: a named slice of several of its stages. It marks nothing and starts no work.
                           Needs: sprint, name. Optional: planDocument (path of the phase's own plan; without it the sprint's plan
                           holds the phase's stages).
            - sprint_deliverables — hold what a sprint delivers, in the spec's words; it replaces what was held. A sprint may have
                           deliverables and no stages. Needs: sprint, deliverables (a list of texts).
            - status     — read the sprints, their stages and plans, the plans not attached, the file and push state. (no params)
            - unowned_decisions — list the decisions of a sprint's spec (paragraphs that open with **D and a number) that no line of
                           its plan names. Needs: sprint (its spec and plan are the record's), or spec and plan (two file paths).
            - sprint_found — enter a found sprint, unsigned. Needs: name. Optional: documents, stages, audits, signOffs, unread.
                           An audit's outcome is read from its file.
            - order_done — say that the order for work you were handed is done. Needs: order (its id, as the order's words name it).
                           Refused for an order to release, which is used when the release is published, and for an order that is not in work.

            (Use load_project to (re)install the workspace.) Requires a loaded workspace.
            """.formatted(String.join(", ", HIS_COMMANDS));
    }

    @Override
    public Map<String, Object> getInputSchema() {
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        Map<String, Object> properties = new LinkedHashMap<>();
        Map<String, Object> action = new LinkedHashMap<>();
        action.put("type", "string");
        action.put("enum", ACTIONS);
        action.put("description", "Which workspace-membership action to run. " + String.join(", ", HIS_COMMANDS)
            + " are his commands: refused for agents, they change nothing.");
        properties.put("action", action);
        properties.put("projectPath", Map.of("type", "string", "description", "add: absolute path of the project to add."));
        properties.put("projectKey", Map.of("type", "string", "description", "remove: key of the project to drop."));
        properties.put("name", Map.of("type", "string", "description", "sprint_add and sprint_found: the sprint's name. phase_add: the phase's name, used once in its sprint."));
        properties.put("phase", Map.of("type", "string", "description", "stage_add: the name of the phase of the sprint the stage is in (optional); a phase is a slice of several stages."));
        properties.put("planDocument", Map.of("type", "string", "description", "phase_add: path of the phase's own plan document (optional); without it the sprint's plan holds the phase's stages."));
        properties.put("deliverables", Map.of("type", "array", "items", Map.of("type", "string"), "description", "sprint_deliverables: what the sprint delivers, each in the spec's words."));
        properties.put("documents", Map.of("type", "object", "description", "sprint_found: the sprint's documents, each the path of a file (optional).",
            "properties", Map.of(
                "raw", Map.of("type", "string", "description", "path of the raw working document."),
                "brainstorm", Map.of("type", "string", "description", "path of the brainstorm."),
                "spec", Map.of("type", "string", "description", "path of the spec."),
                "plan", Map.of("type", "string", "description", "path of the plan."),
                "design", Map.of("type", "string", "description", "path of the design."))));
        properties.put("stages", Map.of("type", "array", "description", "sprint_found: the stages the sprint holds, entered unmarked.",
            "items", Map.of("type", "object", "properties", Map.of(
                "id", Map.of("type", "string", "description", "the stage's id."),
                "title", Map.of("type", "string", "description", "the stage's title."),
                "origin", Map.of("type", "string", "description", "his quoted words, finding ids, or 'from the plan'."),
                "releaseAdvice", Map.of("type", "string", "enum", List.of("yes", "no"), "description", "the plan's advice about a release."),
                "after", Map.of("type", "string", "description", "id of the stage it enters after (optional)."),
                "checkpoint", Map.of("type", "string", "description", "the checkpoint the stage belongs to (optional)."),
                "releaseReason", Map.of("type", "string", "description", "the reason for the advice (optional)."),
                "repositories", Map.of("type", "array", "items", Map.of("type", "string"), "description", "folders of the repositories the stage ships (optional).")),
                "required", List.of("id", "title", "origin", "releaseAdvice"))));
        properties.put("audits", Map.of("type", "array", "description", "sprint_found: the audit files found; each is held unsigned and its outcome is read from the file.",
            "items", Map.of("type", "object", "properties", Map.of(
                "gate", Map.of("type", "string", "enum", List.of("RAW_SPEC", "SPEC_PLAN", "CHECKPOINT"), "description", "which gate the audit is of."),
                "checkpoint", Map.of("type", "string", "description", "the checkpoint of a CHECKPOINT audit."),
                "file", Map.of("type", "string", "description", "path of the audit's file."),
                "round", Map.of("type", "integer", "description", "the round of the audit (default 0).")),
                "required", List.of("gate", "file"))));
        properties.put("signOffs", Map.of("type", "array", "description", "sprint_found: the sign-off files found; held until his sign_import.",
            "items", Map.of("type", "object", "properties", Map.of(
                "phase", Map.of("type", "string", "enum", java.util.stream.Stream.of(ProjectRecord.DocumentStep.values()).map(Enum::name).toList(), "description", "the phase the file signs off."),
                "file", Map.of("type", "string", "description", "path of the sign-off file.")),
                "required", List.of("phase", "file"))));
        properties.put("unread", Map.of("type", "array", "items", Map.of("type", "string"), "description", "sprint_found: names of files in the sprint's folder that could not be read."));
        properties.put("startupDocument", Map.of("type", "string", "description", "sprint_add: path of the start-up document the sprint was cut from."));
        properties.put("order", Map.of("type", "string", "description", "order_done: the id of the order for work that is done, for example o3."));
        properties.put("sprint", Map.of("type", "string", "description", "stage_add: the sprint the stage enters. unowned_decisions: the sprint whose spec and plan are read."));
        properties.put("spec", Map.of("type", "string", "description", "unowned_decisions: path of the spec, where no sprint is named or its record holds none."));
        properties.put("plan", Map.of("type", "string", "description", "unowned_decisions: path of the plan, where no sprint is named or its record holds none."));
        properties.put("id", Map.of("type", "string", "description", "stage_add: the stage's id; an id is used once."));
        properties.put("after", Map.of("type", "string", "description", "stage_add: id of the stage it enters after; empty puts it last."));
        properties.put("title", Map.of("type", "string", "description", "stage_add: the stage's title."));
        properties.put("origin", Map.of("type", "string", "description", "stage_add: his quoted words, or finding ids, or 'from the plan'."));
        properties.put("releaseAdvice", Map.of("type", "string", "enum", List.of("yes", "no"), "description", "stage_add: the plan's advice about a release."));
        properties.put("releaseReason", Map.of("type", "string", "description", "stage_add: the reason for the advice (kept in the record, shown by status)."));
        properties.put("repositories", Map.of("type", "array", "items", Map.of("type", "string"), "description",
            "stage_add: the folders of the repositories the stage ships (optional); a release order of the stage lives until the release is published in each of them."));
        schema.put("properties", properties);
        schema.put("required", List.of("action"));
        return schema;
    }

    // The project-membership delegates override execute() (not executeWithService)
    // because they handle the no-workspace-loaded case themselves, so dispatch via
    // their public execute().
    @Override
    public ToolResponse execute(JsonNode arguments) {
        String action = arguments != null && arguments.hasNonNull("action") ? arguments.get("action").asText() : null;
        if (action == null || action.isBlank()) {
            return ToolResponse.invalidParameter("action", "action is required; one of " + ACTIONS);
        }
        // His commands are refused here, before the record is reached: no channel is passed, so the tool can never apply one.
        if (HIS_COMMANDS.contains(action)) {
            return ToolResponse.preconditionNotMet(action + " is his command, given by the person on his channel in the view; "
                + "an agent's call of it through this tool changes nothing", "HIS_COMMAND");
        }
        // 28i-R11pm-6: an action that changes the record first asks the record whether it can be written at all. A record whose file a newer
        // jawata wrote takes no change, and the agent is told so, never answered a success that is gone at the engine's next start.
        if (CHANGES_THE_RECORD.contains(action)) {
            java.util.Optional<String> unwritable = record.cannotBeWritten();
            if (unwritable.isPresent()) {
                return ToolResponse.preconditionNotMet(unwritable.get(), "RECORD_NOT_WRITABLE");
            }
        }
        // Reading the workspace is always allowed; add and remove each ask the host whether they may change it.
        return switch (action) {
            case "list"   -> list.execute(arguments);
            case "add"    -> add.execute(arguments);
            case "remove" -> remove.execute(arguments);
            case "sprint_add" -> sprintAdd(arguments);
            case "stage_add"  -> stageAdd(arguments);
            case "phase_add"  -> phaseAdd(arguments);
            case "sprint_deliverables" -> sprintDeliverables(arguments);
            case "status"     -> status();
            case "sprint_found" -> sprintFound(arguments);
            case "unowned_decisions" -> unownedDecisions(arguments);
            case "order_done" -> orderDone(arguments);
            default -> ToolResponse.invalidParameter("action",
                "Unknown action '" + action + "'. Allowed: " + ACTIONS);
        };
    }

    /**
     * unowned_decisions (28h-bugfixes 2e W17, D13 item 6: every signed decision has an owner in the plan before building starts): reads a
     * sprint's spec and plan and lists the decisions of the spec no line of the plan names. The two files are the record's for the sprint
     * named, or the two paths given. A file that cannot be read, and a spec in which no decision is found, are refused and said: "none
     * unowned" from a file nobody read would pass for a plan that owns everything.
     */
    private ToolResponse unownedDecisions(JsonNode arguments) {
        String sprintName = text(arguments, "sprint");
        String spec = text(arguments, "spec");
        String plan = text(arguments, "plan");
        if (!sprintName.isEmpty() && (spec.isEmpty() || plan.isEmpty())) {
            java.util.Optional<ProjectRecord.Sprint> sprint = record.sprint(sprintName);
            if (sprint.isEmpty()) {
                return ToolResponse.preconditionNotMet("The record holds no sprint '" + sprintName + "'; give its two files with spec and plan",
                    "NO_SUCH_SPRINT");
            }
            ProjectRecord.Documents held = sprint.get().documents();
            spec = spec.isEmpty() && held != null && held.spec() != null ? held.spec().strip() : spec;
            plan = plan.isEmpty() && held != null && held.plan() != null ? held.plan().strip() : plan;
        }
        if (spec.isEmpty() || plan.isEmpty()) {
            String missing = spec.isEmpty() ? "spec" : "plan";
            return ToolResponse.invalidParameter(missing, "unowned_decisions reads a spec and a plan: name the sprint, whose two files are the record's,"
                + " or give spec and plan, each the path of a file"
                + (sprintName.isEmpty() ? "" : "; the record of sprint " + sprintName + " holds no " + missing));
        }
        String[] texts = new String[2];
        for (int i = 0; i < 2; i++) {
            String file = i == 0 ? spec : plan;
            try {
                // Checkpoint C2e, the architect's finding B1: the tool opens these two files itself, whether the call names them or the
                // record holds them, and "spec" and "plan" are not argument names the access check reads as places; so each is put to the
                // policy here, before it is read (28h z70: a file a tool finds by itself is put to the same policy)
                if (!org.jawata.mcp.access.AccessCheck.openable().test(Path.of(file).toAbsolutePath().normalize())) {
                    return ToolResponse.preconditionNotMet("The " + (i == 0 ? "spec " : "plan ") + file + " lies in a place this session may not open"
                        + " (the access policy), so it was not read and no decision was checked", "FILE_NOT_READ");
                }
                texts[i] = java.nio.file.Files.readString(Path.of(file));
            } catch (java.io.IOException | RuntimeException unread) {
                return ToolResponse.preconditionNotMet("The " + (i == 0 ? "spec " : "plan ") + file + " could not be read (" + unread
                    + "), so no decision was checked", "FILE_NOT_READ");
            }
        }
        List<org.jawata.mcp.learn.DecisionOwners.Decision> decisions = org.jawata.mcp.learn.DecisionOwners.of(texts[0], texts[1]);
        if (decisions.isEmpty()) {
            return ToolResponse.preconditionNotMet("No decision was found in " + spec + ": a decision is a paragraph that opens with **D and a"
                + " number, such as **D13; a spec that writes its decisions otherwise is not read by this action", "NO_DECISION_FOUND");
        }
        List<Map<String, Object>> rows = new ArrayList<>();
        List<String> unowned = new ArrayList<>();
        for (org.jawata.mcp.learn.DecisionOwners.Decision decision : decisions) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", decision.id());
            row.put("title", decision.title());
            row.put("specLine", decision.specLine());
            row.put("owned", decision.owned());
            row.put("named", decision.named());
            row.put("planLines", decision.planLines());
            rows.add(row);
            if (!decision.owned()) {
                unowned.add(decision.id());
            }
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("spec", spec);
        data.put("plan", plan);
        data.put("decisions", rows);
        data.put("unowned", unowned);
        data.put("summary", unowned.isEmpty()
            ? "every one of the " + decisions.size() + " decisions of the spec is named by a line of the plan"
            : unowned.size() + " of " + decisions.size() + " decisions of the spec are named by no line of the plan: " + String.join(", ", unowned));
        data.put("basis", "a decision is named when a line of the plan holds its id as a word; what the line says about it is not judged");
        return ToolResponse.success(data);
    }

    private static String text(JsonNode arguments, String field) {
        return arguments.path(field).asText("").strip();
    }

    /** sprint_add: makes the sprint's folder in the plans folder and enters the sprint in the record; never overwrites a folder. */
    private ToolResponse sprintAdd(JsonNode arguments) {
        String name = text(arguments, "name");
        if (name.isEmpty()) {
            return ToolResponse.invalidParameter("name", "name is required for sprint_add");
        }
        java.util.Optional<Path> plans = record.plansFolder();
        if (plans.isEmpty()) {
            return ToolResponse.preconditionNotMet("sprint_add needs the plans folder the host hands over, and this workspace has none ("
                + record.fileState() + ")", "NO_PLANS_FOLDER");
        }
        String startup = text(arguments, "startupDocument");
        try {
            record.addSprint(name, plans.get(), startup.isEmpty() ? null : startup);
        } catch (UncheckedIOException failure) {
            Path folder = plans.get().resolve(name);
            if (failure.getCause() instanceof DirectoryNotEmptyException) {
                return ToolResponse.preconditionNotMet("The folder of sprint " + name + " (" + folder
                    + ") already holds files; sprint_add never overwrites a folder", "FOLDER_NOT_EMPTY");
            }
            return ToolResponse.internalError("The folder of sprint " + name + " (" + folder + ") could not be made: " + failure.getCause());
        } catch (IllegalArgumentException refused) {
            return ToolResponse.invalidParameter("name", String.valueOf(refused.getMessage()));
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("sprint", name);
        data.put("folder", plans.get().resolve(name).toString());
        return ToolResponse.success(data);
    }

    /** stage_add: enters a stage UNMARKED into a sprint of the record, with its origin and the plan's advice about a release. */
    private ToolResponse stageAdd(JsonNode arguments) {
        String sprintName = text(arguments, "sprint");
        String id = text(arguments, "id");
        String title = text(arguments, "title");
        String origin = text(arguments, "origin");
        String advice = text(arguments, "releaseAdvice");
        String after = text(arguments, "after");
        for (String[] required : new String[][] {{"sprint", sprintName}, {"id", id}, {"title", title}, {"origin", origin}}) {
            if (required[1].isEmpty()) {
                return ToolResponse.invalidParameter(required[0], required[0] + " is required for stage_add");
            }
        }
        if (!"yes".equals(advice) && !"no".equals(advice)) {
            return ToolResponse.invalidParameter("releaseAdvice", "releaseAdvice is yes or no");
        }
        java.util.Optional<ProjectRecord.Sprint> sprint = record.sprint(sprintName);
        if (sprint.isEmpty()) {
            return ToolResponse.preconditionNotMet("The record holds no sprint '" + sprintName + "'; add it with sprint_add first", "NO_SUCH_SPRINT");
        }
        if (sprint.get().stage(id).isPresent()) {
            return ToolResponse.preconditionNotMet("Stage id '" + id + "' is already used in sprint " + sprintName
                + "; an id is used once", "STAGE_ID_USED");
        }
        List<String> repositories = new ArrayList<>();
        for (JsonNode folder : arguments.path("repositories")) {
            repositories.add(Path.of(folder.asText()).toAbsolutePath().normalize().toString());
        }
        String phase = text(arguments, "phase");
        if (!phase.isEmpty() && sprint.get().phaseNamed(phase).isEmpty()) {
            return ToolResponse.preconditionNotMet("Sprint " + sprintName + " has no phase '" + phase + "'; cut it with phase_add first", "NO_SUCH_PHASE");
        }
        if (!sprint.get().addStage(id, after, title, origin, "", "yes".equals(advice), text(arguments, "releaseReason"), repositories, phase)) {
            return ToolResponse.invalidParameter("after", "Sprint " + sprintName + " holds no stage '" + after + "' to enter stage '" + id + "' after");
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("sprint", sprintName);
        data.put("stage", id);
        data.put("phase", phase);
        data.put("marked", false);
        data.put("releaseAdvice", advice);
        data.put("releaseReason", text(arguments, "releaseReason"));
        return ToolResponse.success(data);
    }

    /** phase_add: cuts a phase, a named slice of several stages, into a sprint of the record; it marks nothing and starts no work. */
    private ToolResponse phaseAdd(JsonNode arguments) {
        String sprintName = text(arguments, "sprint");
        String name = text(arguments, "name");
        for (String[] required : new String[][] {{"sprint", sprintName}, {"name", name}}) {
            if (required[1].isBlank()) {
                return ToolResponse.invalidParameter(required[0], required[0] + " is required for phase_add");
            }
        }
        java.util.Optional<ProjectRecord.Sprint> sprint = record.sprint(sprintName);
        if (sprint.isEmpty()) {
            return ToolResponse.preconditionNotMet("The record holds no sprint '" + sprintName + "'; add it with sprint_add first", "NO_SUCH_SPRINT");
        }
        String plan = text(arguments, "planDocument");
        String planDocument = plan.isEmpty() ? "" : Path.of(plan).toAbsolutePath().normalize().toString();
        if (!sprint.get().addPhase(name, planDocument)) {
            return ToolResponse.preconditionNotMet("Sprint " + sprintName + " already has a phase '" + name + "'; a phase name is used once", "PHASE_NAME_USED");
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("sprint", sprintName);
        data.put("phase", name);
        data.put("planDocument", planDocument);
        data.put("started", false);
        return ToolResponse.success(data);
    }

    /** order_done: the agent that was handed an order for work says it is done; the record decides, and refuses an order to release and one not in work. */
    private ToolResponse orderDone(JsonNode arguments) {
        String order = text(arguments, "order");
        if (order.isEmpty()) {
            return ToolResponse.invalidParameter("order", "order is required for order_done: the id of the order that is done, for example o3");
        }
        ProjectRecord.Answer answer = record.orderDone(order);
        if (!answer.applied()) {
            return ToolResponse.preconditionNotMet(answer.reason(), "ORDER_NOT_DONE");
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("order", order);
        data.put("state", "used");
        return ToolResponse.success(data);
    }

    /** sprint_deliverables: holds what a sprint delivers, in the spec's words, in place of what was held; it starts no work. */
    private ToolResponse sprintDeliverables(JsonNode arguments) {
        String sprintName = text(arguments, "sprint");
        if (sprintName.isBlank()) {
            return ToolResponse.invalidParameter("sprint", "sprint is required for sprint_deliverables");
        }
        if (!arguments.path("deliverables").isArray()) {
            return ToolResponse.invalidParameter("deliverables", "deliverables is a list of texts, one per deliverable");
        }
        java.util.Optional<ProjectRecord.Sprint> sprint = record.sprint(sprintName);
        if (sprint.isEmpty()) {
            return ToolResponse.preconditionNotMet("The record holds no sprint '" + sprintName + "'; add it with sprint_add first", "NO_SUCH_SPRINT");
        }
        List<String> deliverables = new ArrayList<>();
        for (JsonNode deliverable : arguments.path("deliverables")) {
            if (!deliverable.asText().isBlank()) {
                deliverables.add(deliverable.asText().strip());
            }
        }
        sprint.get().holdDeliverables(deliverables);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("sprint", sprintName);
        data.put("deliverables", deliverables);
        data.put("stageCount", sprint.get().stages().size());
        return ToolResponse.success(data);
    }

    /**
     * sprint_found: enters a sprint that stands in the plans folder as FOUND, with its stages, unsigned audits and held sign-off files, once and whole.
     * The outcome of an audit is read from its file by the record; this tool takes no outcome from the call.
     */
    private ToolResponse sprintFound(JsonNode arguments) {
        String name = text(arguments, "name");
        if (name.isEmpty()) {
            return ToolResponse.invalidParameter("name", "name is required for sprint_found");
        }
        JsonNode docs = arguments.path("documents");
        ProjectRecord.Documents documents = new ProjectRecord.Documents(text(docs, "raw"), text(docs, "brainstorm"), text(docs, "spec"),
            text(docs, "plan"), text(docs, "design"));
        List<ProjectRecord.FoundStage> stages = new ArrayList<>();
        for (JsonNode node : arguments.path("stages")) {
            for (String required : new String[] {"id", "title", "origin"}) {
                if (text(node, required).isEmpty()) {
                    return ToolResponse.invalidParameter("stages", required + " is required for each stage of sprint_found");
                }
            }
            String advice = text(node, "releaseAdvice");
            if (!"yes".equals(advice) && !"no".equals(advice)) {
                return ToolResponse.invalidParameter("stages", "releaseAdvice is yes or no for each stage of sprint_found");
            }
            List<String> repositories = new ArrayList<>();
            for (JsonNode folder : node.path("repositories")) {
                repositories.add(Path.of(folder.asText()).toAbsolutePath().normalize().toString());
            }
            stages.add(new ProjectRecord.FoundStage(text(node, "id"), text(node, "after"), text(node, "title"), text(node, "origin"),
                text(node, "checkpoint"), "yes".equals(advice), text(node, "releaseReason"), repositories));
        }
        List<ProjectRecord.FoundAudit> audits = new ArrayList<>();
        for (JsonNode node : arguments.path("audits")) {
            org.jawata.mcp.learn.Audit.Gate gate;
            try {
                gate = org.jawata.mcp.learn.Audit.Gate.valueOf(text(node, "gate"));
            } catch (IllegalArgumentException unknown) {
                return ToolResponse.invalidParameter("audits", "Unknown gate '" + text(node, "gate") + "'. One of RAW_SPEC, SPEC_PLAN, CHECKPOINT");
            }
            if (text(node, "file").isEmpty()) {
                return ToolResponse.invalidParameter("audits", "file is required for each audit of sprint_found");
            }
            audits.add(new ProjectRecord.FoundAudit(gate, text(node, "checkpoint"), text(node, "file"), node.path("round").asInt(0)));
        }
        List<ProjectRecord.FoundSignOff> signOffs = new ArrayList<>();
        for (JsonNode node : arguments.path("signOffs")) {
            ProjectRecord.DocumentStep phase;
            try {
                phase = ProjectRecord.DocumentStep.valueOf(text(node, "phase"));
            } catch (IllegalArgumentException unknown) {
                return ToolResponse.invalidParameter("signOffs", "Unknown phase '" + text(node, "phase") + "'. One of "
                    + java.util.Arrays.toString(ProjectRecord.DocumentStep.values()));
            }
            if (text(node, "file").isEmpty()) {
                return ToolResponse.invalidParameter("signOffs", "file is required for each sign-off of sprint_found");
            }
            signOffs.add(new ProjectRecord.FoundSignOff(phase, text(node, "file")));
        }
        List<String> unread = new ArrayList<>();
        for (JsonNode node : arguments.path("unread")) {
            unread.add(node.asText());
        }
        ProjectRecord.Answer answer = record.found(name, documents, stages, audits, signOffs, unread);
        if (!answer.applied()) {
            return ToolResponse.preconditionNotMet(answer.reason(), "FOUND_REFUSED");
        }
        ProjectRecord.Sprint held = record.sprint(name).orElseThrow();
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("sprint", name);
        data.put("standing", held.standing().name().toLowerCase());
        data.put("stageCount", held.stages().size());
        data.put("auditCount", held.audits().size());
        data.put("signOffCount", held.importedSignOffs().size());
        data.put("unread", held.unread());
        return ToolResponse.success(data);
    }

    /** status: a read of the record: sprints with their stages, the plans under each stage and the plans not attached, the file and push state. */
    private ToolResponse status() {
        List<Object> sprints = new ArrayList<>();
        for (ProjectRecord.Sprint sprint : record.sprints()) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("name", sprint.name());
            Map<String, Object> phases = new LinkedHashMap<>();
            for (ProjectRecord.DocumentStep phase : ProjectRecord.DocumentStep.values()) {
                ProjectRecord.DocumentStepEntry entry = sprint.documentStep(phase);
                phases.put(phase.name(), Map.of("document", entry.document(), "state", entry.state().name()));
            }
            row.put("phases", phases);
            List<Object> stages = new ArrayList<>();
            for (ProjectRecord.Stage stage : sprint.stages()) {
                Map<String, Object> stageRow = new LinkedHashMap<>();
                stageRow.put("id", stage.id());
                stageRow.put("title", stage.title());
                stageRow.put("origin", stage.origin());
                stageRow.put("checkpoint", stage.checkpoint());
                stageRow.put("order", stage.order());
                stageRow.put("marked", stage.toDo().marked());
                stageRow.put("releaseAdvice", stage.releaseAdvice());
                stageRow.put("releaseReason", stage.releaseReason());
                stageRow.put("releaseChoice", stage.releaseChoice().map(choice -> choice.release() ? "yes" : "no").orElse("not chosen"));
                stageRow.put("getsRelease", stage.getsRelease());
                stageRow.put("repositories", stage.repositories());
                stageRow.put("plans", record.plansUnder(sprint.name(), stage.id()).stream().map(Object::toString).toList());
                stages.add(stageRow);
            }
            row.put("stages", stages);
            sprints.add(row);
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("sprints", sprints);
        data.put("notAttached", record.notAttached().stream().map(Object::toString).toList());
        data.put("fileState", record.fileState());
        data.put("pushState", record.pushState());
        return ToolResponse.success(data);
    }
}
