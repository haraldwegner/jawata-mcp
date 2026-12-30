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
import org.jawata.mcp.learn.ProjectSnapshot;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.spi.host.HostWorkspace;
import org.jawata.spi.lang.LoadedWorkspace;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;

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
        List.of("list", "add", "remove", "sprint_add", "stage_add", "stage_place", "phase_add", "sprint_deliverables", "status", "sprint_found", "unowned_decisions",
            "order_done", "showstopper", "finding_enter", "finding_built", "sprint_retire", "sign_off_typed").stream(),
        HIS_COMMANDS.stream()).toList();

    /** The agent-side actions that change the project record; each is refused while the record cannot be written ({@link ProjectRecord#cannotBeWritten}). */
    private static final List<String> CHANGES_THE_RECORD = List.of("sprint_add", "stage_add", "stage_place", "phase_add", "sprint_deliverables", "sprint_found", "order_done", "showstopper", "finding_enter", "finding_built", "sprint_retire", "sign_off_typed");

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

    /**
     * The tool as a whole names no language and is not Java: its record actions are the Project Manager's record, which the host holds. Its
     * actions {@code list}, {@code add} and {@code remove} concern the workspace's Java projects; the door that routes them by the Java rule
     * keeps that list itself (the studio forwarder's {@code is_java_project_action}, pinned by its own test), and no engine code reads it.
     */
    @Override
    public boolean answersAboutJava() {
        return false;
    }

    @Override
    public String getDescription() {
        return """
            Manage projects in the loaded workspace.

            USAGE: project(action="<action>", ...)
            ACTIONS: list, add, remove, sprint_add, stage_add, stage_place, phase_add, sprint_deliverables, status, sprint_retire, unowned_decisions, sprint_found, order_done, showstopper, finding_enter, finding_built, sign_off_typed.
            HIS COMMANDS, given by the person on his channel in the view and refused for agents (a call of one changes nothing):
            %s.

            - list   — list loaded projects (projectKey, path, counts). (no params)
            - add    — add a project to the workspace. Needs: projectPath.
            - remove — drop a project from the workspace. Needs: projectKey.
            - sprint_add — make a sprint's folder in the plans folder and enter the sprint in the project record. Needs: name. Optional: startupDocument (path of the start-up document the sprint was cut from).
            - stage_add  — enter a stage UNMARKED into a sprint. Needs: sprint, id, title, origin (his quoted words, finding ids, or
                           'from the plan'), releaseAdvice (yes or no). Optional: after (stage id to enter it after), releaseReason,
                           phase (the phase of the sprint the stage is in; cut it with phase_add first), deliverable, fix.
            - stage_place — put a stage into a phase, a deliverable or the fixes, or take it out ("" or false); it marks nothing and approves no plan.
                           Needs: sprint, stage, and one or more of phase, deliverable, fix (a stage serves a deliverable or is a fix, not both).
            - phase_add  — cut a phase into a sprint: a named slice of several of its stages.
                           Needs: sprint, name. Optional: planDocument (path of the phase's own plan; without it the sprint's plan
                           holds the phase's stages).
            - sprint_deliverables — hold what a sprint delivers, in the spec's words; it replaces what was held. Needs: sprint, deliverables (a list of texts).
            - status     — read the sprints, their stages and plans, the plans not attached, the file and push state. (no params)
            - unowned_decisions — list the decisions of a sprint's spec (paragraphs that open with **D and a number) that no line of
                           its plan names. Needs: sprint, or spec and plan (two file paths).
            - sprint_found — enter a found sprint: OPEN, its sign-offs signed, while his Import order is in work; else FOUND. Needs: name. Optional: documents, stages, audits, signOffs, findings, unread, phases, deliverables, unplaced (the last three are read from the plan and spec when absent).
            - order_done — say that the order for work you were handed is done. Needs: order (its id, as the order's words name it).
                           Refused for an order to release or not in work.
            - showstopper — raise a showstopper on a step whose audits went round and whose lock holds, for him to decide; the run's holder raises it. Needs: sprint, gate (RAW_SPEC, SPEC_PLAN or CHECKPOINT), requirement, watch (a readable file),
                           choices (two or more {label, means, kind}, kind ORDER or OVERRIDE). CHECKPOINT takes checkpoint or stage; SPEC_PLAN takes phase for a
                           phase's own plan. Optional: noErrorFound.
            - sprint_retire — take a sprint that was only entered by sprint_found, and that its plan marks finished, out of the record. Needs: sprint, evidence (the plan's own finished status line, word for word). Refused on a mark, an open plan, an order or a sign-off.
            - finding_enter — enter a finding under a stage the sprint holds. Needs: sprint, stage, sourceSeat, sourceKind, findingText. Answers its id.
            - finding_built — BUILT on a check the engine saw: the checkStep-th (from 1) passed gate of plan planId. Needs: sprint, findingId, planId, checkStep.
            - sign_off_typed — main only: his chat sign-off. Needs: sprint, documentStep, words. Skips an unsigned audit.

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
        properties.put("phase", Map.of("type", "string", "description", "stage_add: the name of the phase of the sprint the stage is in (optional); a phase is a slice of several stages."
            + " stage_place: the phase to put the stage into (optional); \"\" takes the stage out of its phase."
            + " showstopper: with gate SPEC_PLAN, the phase whose own plan is meant (optional); without it the sprint's plan."));
        properties.put("stage", Map.of("type", "string", "description", "stage_place: the id of the stage, held by the sprint, that is placed: put into a phase or a deliverable, made a fix, or taken out. showstopper: with gate CHECKPOINT, the stage whose checkpoint is meant, in place of checkpoint. finding_enter: the stage of the sprint the finding is worked under."));
        properties.put("deliverable", Map.of("type", "string", "description", "stage_add: the deliverable of the sprint the stage serves (optional); one of the sprint's deliverables, held with sprint_deliverables."
            + " stage_place: the deliverable to put the stage into (optional); \"\" takes the stage out of its deliverable."));
        properties.put("fix", Map.of("type", "boolean", "description", "stage_add: true enters the stage as a fix (optional); a stage serves a deliverable or is a fix, not both."
            + " stage_place: true makes the stage a fix, false takes it out of the fixes (optional)."));
        properties.put("planDocument", Map.of("type", "string", "description", "phase_add: path of the phase's own plan document (optional); without it the sprint's plan holds the phase's stages."));
        properties.put("deliverables", Map.of("type", "array", "items", Map.of("type", "string"), "description", "sprint_deliverables and sprint_found: what the sprint delivers, each in the spec's words. For sprint_found, when absent and documents.spec names a file that can be read, they are read from its Deliverables section."));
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
                "repositories", Map.of("type", "array", "items", Map.of("type", "string"), "description", "folders of the repositories the stage ships (optional)."),
                "phase", Map.of("type", "string", "description", "the name of one of the sprint's phases (see phases) the stage is in (optional).")),
                "required", List.of("id", "title", "origin", "releaseAdvice"))));
        properties.put("audits", Map.of("type", "array", "description", "sprint_found: the audit files found; each is held unsigned and its outcome is read from the file.",
            "items", Map.of("type", "object", "properties", Map.of(
                "gate", Map.of("type", "string", "enum", List.of("RAW_SPEC", "SPEC_PLAN", "CHECKPOINT"), "description", "which gate the audit is of."),
                "checkpoint", Map.of("type", "string", "description", "the checkpoint of a CHECKPOINT audit."),
                "phase", Map.of("type", "string", "description", "the phase this SPEC_PLAN audit is of; its own plan's audit. Leave out for the sprint's plan."),
                "file", Map.of("type", "string", "description", "path of the audit's file."),
                "round", Map.of("type", "integer", "description", "the round of the audit (default 0).")),
                "required", List.of("gate", "file"))));
        properties.put("signOffs", Map.of("type", "array", "description", "sprint_found: the sign-off lines found; with his Import order in work they are signed at once, else they are held and the sprint stays found.",
            "items", Map.of("type", "object", "properties", Map.of(
                "documentStep", Map.of("type", "string", "enum", java.util.stream.Stream.of(ProjectRecord.DocumentStep.values()).map(Enum::name).toList(), "description", "the document step the file signs off."),
                "file", Map.of("type", "string", "description", "path of the sign-off file."),
                "date", Map.of("type", "string", "description", "ISO date of the sign-off line; the day of the call when absent."),
                "words", Map.of("type", "string", "description", "his words as the line quotes them; the line's own text stands when absent.")),
                "required", List.of("documentStep", "file"))));
        properties.put("unread", Map.of("type", "array", "items", Map.of("type", "string"), "description", "sprint_found: names of files in the sprint's folder that could not be read."));
        properties.put("findings", Map.of("type", "object", "description", "sprint_found: the sprint's findings ledger, read in with the sprint while his Import order is in work (no second command). Pass it when the sprint's folder holds a findings ledger; a file that cannot be read is named among the sprint's unread documents.",
            "properties", Map.of(
                "ledger", Map.of("type", "string", "description", "absolute path of the findings ledger."),
                "stages", Map.of("type", "string", "description", "absolute path of the stages file: one line per home text, the home text, a tab, the id of the stage.")),
            "required", List.of("ledger", "stages")));
        properties.put("phases", Map.of("type", "array", "description", "sprint_found: his phases of the sprint, each with the plan document that holds its stages. When absent and documents.plan names a file that can be read, they are read from that old plan.",
            "items", Map.of("type", "object", "properties", Map.of(
                "name", Map.of("type", "string", "description", "the phase's name, such as 2e; used once in the sprint."),
                "plan", Map.of("type", "string", "description", "path of the plan document that holds the phase's stages (optional).")),
                "required", List.of("name"))));
        properties.put("unplaced", Map.of("type", "array", "items", Map.of("type", "string"), "description", "sprint_found: the headings of the old plan that fit nowhere, by name, for him to settle. When phases is absent and documents.plan can be read, they are read from it."));
        properties.put("startupDocument", Map.of("type", "string", "description", "sprint_add: path of the start-up document the sprint was cut from."));
        properties.put("order", Map.of("type", "string", "description", "order_done: the id of the order for work that is done, for example o3."));
        properties.put("findingId", Map.of("type", "string", "description", "finding_built: the id the engine gave the finding, for example f1."));
        properties.put("sourceSeat", Map.of("type", "string", "description", "finding_enter: the seat whose word the finding is."));
        properties.put("sourceKind", Map.of("type", "string", "description", "finding_enter: what kind of word the finding is, for example audit."));
        properties.put("findingText", Map.of("type", "string", "description", "finding_enter: what was found, in words."));
        properties.put("planId", Map.of("type", "string", "description", "finding_built: the id of the plan in the engine's plan ledger whose passed check closes the finding."));
        properties.put("checkStep", Map.of("type", "integer", "description", "finding_built: which passed gate outcome of that plan, counted from 1, is the check."));
        properties.put("sprint", Map.of("type", "string", "description", "stage_add: the sprint the stage enters. stage_place: the sprint that holds the stage. unowned_decisions: the sprint whose spec and plan are read. showstopper: the sprint whose step the showstopper is raised on. sprint_retire: the sprint taken out of the record."));
        properties.put("documentStep", Map.of("type", "string", "description", "sign_off_typed: the document step he signed off, as sign_off takes it (SPEC, PLAN, ...)."));
        properties.put("words", Map.of("type", "string", "description", "sign_off_typed: his words, verbatim; blank words are refused."));
        properties.put("evidence", Map.of("type", "string", "description", "sprint_retire: the sprint plan's own finished status line, word for word."));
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
        properties.put("gate", Map.of("type", "string", "enum", List.of("RAW_SPEC", "SPEC_PLAN", "CHECKPOINT"), "description", "showstopper: the gate whose audits went round: RAW_SPEC (the spec), SPEC_PLAN (the plan, or a phase's plan with phase) or CHECKPOINT (with checkpoint or stage)."));
        properties.put("checkpoint", Map.of("type", "string", "description", "showstopper: the checkpoint's name for gate CHECKPOINT; or give stage."));
        properties.put("requirement", Map.of("type", "string", "description", "showstopper: what must be decided, in words."));
        properties.put("watch", Map.of("type", "string", "description", "showstopper: the path of a readable file that shows what the rounds changed."));
        properties.put("noErrorFound", Map.of("type", "boolean", "description", "showstopper: true when the rounds found no error; the engine then puts its own choice Analyse first."));
        properties.put("choices", Map.of("type", "array", "description", "showstopper: what he may choose; two at least, counted after the engine's own Analyse choice.",
            "items", Map.of("type", "object", "properties", Map.of(
                "label", Map.of("type", "string", "description", "what the choice is called."),
                "means", Map.of("type", "string", "description", "what choosing it does."),
                "kind", Map.of("type", "string", "enum", List.of("ORDER", "OVERRIDE"), "description", "ORDER is handed to main; OVERRIDE is his override of the step.")),
                "required", List.of("label", "means", "kind"))));
        schema.put("properties", properties);
        schema.put("required", List.of("action"));
        return schema;
    }

    // The project-membership delegates override execute() (not executeWithService)
    // because they handle the no-workspace-loaded case themselves, so dispatch via
    // their public execute().
    /**
     * Runs one action of the project tool. An action that is his command is refused before the record is reached ({@code HIS_COMMAND}); the action
     * {@code sign_off_typed} is refused ({@code MAIN_ONLY}) unless the caller is main, the top seat of the hire tree, so a hire, a caller that is no seat
     * and a call with no identity change nothing; every other action goes to its own method.
     *
     * @param arguments the call's arguments; {@code action} names the action and is required
     * @return the action's answer, or an invalid-parameter answer naming the missing action, or a precondition refusal that names its code
     */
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
        // 28i R1.3 S4 D5 (c): his sign-off typed in the chat is entered by main, the seat that talks to him; the engine knows the seat of a caller
        // (the hire's plan id, the principal brain's key), so a hire, a caller no seat and a call with no identity are refused before the record is reached.
        if (action.equals("sign_off_typed")) {
            java.util.Optional<String> seat = org.jawata.mcp.models.CallerIdentity.serving()
                .flatMap(caller -> org.jawata.mcp.execution.HireRegistry.shared().seatOfCaller(caller.id()));
            if (!seat.equals(java.util.Optional.of(org.jawata.mcp.execution.SeatTree.TOP))) {
                return ToolResponse.preconditionNotMet("sign_off_typed is main's command: it enters his sign-off typed in the chat, and only main, the seat that talks to him, "
                    + "may give it; this call is made by " + seat.orElse("a caller that is no seat") + " and changes nothing", "MAIN_ONLY");
            }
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
            case "stage_place" -> stagePlace(arguments);
            case "phase_add"  -> phaseAdd(arguments);
            case "sprint_deliverables" -> sprintDeliverables(arguments);
            case "status"     -> status();
            case "sprint_found" -> sprintFound(arguments);
            case "unowned_decisions" -> unownedDecisions(arguments);
            case "order_done" -> orderDone(arguments);
            case "showstopper" -> showstopper(arguments);
            case "finding_enter" -> findingEnter(arguments);
            case "finding_built" -> findingBuilt(arguments);
            case "sprint_retire" -> sprintRetire(arguments);
            case "sign_off_typed" -> signOffTyped(arguments);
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
        String deliverable = text(arguments, "deliverable");
        boolean fix = arguments.path("fix").asBoolean(false);
        if (!deliverable.isEmpty() && fix) {
            return ToolResponse.invalidParameter("fix", "a stage serves a deliverable or is a fix, not both");
        }
        if (!deliverable.isEmpty() && !sprint.get().deliverables().contains(deliverable)) {
            return ToolResponse.preconditionNotMet("Sprint " + sprintName + " has no deliverable '" + deliverable + "'; hold it with sprint_deliverables first", "NO_SUCH_DELIVERABLE");
        }
        ProjectRecord.Serves serves = fix ? ProjectRecord.Serves.fix() : deliverable.isEmpty() ? ProjectRecord.Serves.none() : ProjectRecord.Serves.deliverable(deliverable);
        if (!sprint.get().addStage(id, after, title, origin, "", "yes".equals(advice), text(arguments, "releaseReason"), repositories, phase, serves)) {
            return ToolResponse.invalidParameter("after", "Sprint " + sprintName + " holds no stage '" + after + "' to enter stage '" + id + "' after");
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("sprint", sprintName);
        data.put("stage", id);
        data.put("phase", phase);
        data.put("deliverable", deliverable);
        data.put("fix", fix);
        data.put("marked", false);
        data.put("releaseAdvice", advice);
        data.put("releaseReason", text(arguments, "releaseReason"));
        return ToolResponse.success(data);
    }

    /**
     * stage_place: places a stage the sprint already holds: into one of its phases, into one of its deliverables, or among its fixes, or takes it
     * out. A key that is given changes that fact; phase "" and deliverable "" take the stage out. It marks nothing.
     */
    private ToolResponse stagePlace(JsonNode arguments) {
        String sprintName = text(arguments, "sprint");
        String stageId = text(arguments, "stage");
        for (String[] required : new String[][] {{"sprint", sprintName}, {"stage", stageId}}) {
            if (required[1].isEmpty()) {
                return ToolResponse.invalidParameter(required[0], required[0] + " is required for stage_place");
            }
        }
        boolean phaseGiven = arguments.hasNonNull("phase");
        boolean deliverableGiven = arguments.hasNonNull("deliverable");
        boolean fixGiven = arguments.hasNonNull("fix");
        if (!phaseGiven && !deliverableGiven && !fixGiven) {
            return ToolResponse.invalidParameter("phase", "stage_place needs at least one of phase, deliverable and fix: say what to change");
        }
        java.util.Optional<ProjectRecord.Sprint> sprint = record.sprint(sprintName);
        if (sprint.isEmpty()) {
            return ToolResponse.preconditionNotMet("The record holds no sprint '" + sprintName + "'; add it with sprint_add first", "NO_SUCH_SPRINT");
        }
        if (sprint.get().stage(stageId).isEmpty()) {
            return ToolResponse.preconditionNotMet("Sprint " + sprintName + " holds no stage '" + stageId + "'", "NO_SUCH_STAGE");
        }
        String phase = phaseGiven ? text(arguments, "phase") : null;
        if (phase != null && !phase.isEmpty() && sprint.get().phaseNamed(phase).isEmpty()) {
            return ToolResponse.preconditionNotMet("Sprint " + sprintName + " has no phase '" + phase + "'; cut it with phase_add first", "NO_SUCH_PHASE");
        }
        String deliverable = deliverableGiven ? text(arguments, "deliverable") : null;
        if (deliverable != null && !deliverable.isEmpty() && !sprint.get().deliverables().contains(deliverable)) {
            return ToolResponse.preconditionNotMet("Sprint " + sprintName + " has no deliverable '" + deliverable + "'; hold it with sprint_deliverables first", "NO_SUCH_DELIVERABLE");
        }
        Boolean fix = fixGiven ? arguments.get("fix").asBoolean() : null;
        ProjectRecord.Answer placed = sprint.get().placeStage(stageId, phase, deliverable, fix);
        if (!placed.applied()) {
            return ToolResponse.preconditionNotMet(placed.reason(), "STAGE_SERVES_BOTH");
        }
        ProjectRecord.Stage now = sprint.get().stage(stageId).orElseThrow();
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("sprint", sprintName);
        data.put("stage", stageId);
        data.put("phase", now.phase());
        data.put("deliverable", now.serves().deliverable());
        data.put("fix", now.serves().fixed());
        data.put("marked", now.toDo().marked());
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

    /**
     * sign_off_typed: enters his sign-off of a document step typed in the chat, with his words verbatim; the caller was judged to be main by
     * {@link #execute}. The record decides and refuses, naming the cause; where the step's audit has not signed off it is marked skipped.
     */
    private ToolResponse signOffTyped(JsonNode arguments) {
        String sprint = text(arguments, "sprint");
        if (sprint.isEmpty()) {
            return ToolResponse.invalidParameter("sprint", "sprint is required for sign_off_typed: the sprint whose step he signed off");
        }
        ProjectRecord.DocumentStep step;
        try {
            step = ProjectRecord.DocumentStep.valueOf(text(arguments, "documentStep"));
        } catch (IllegalArgumentException unknown) {
            return ToolResponse.invalidParameter("documentStep", "documentStep is required for sign_off_typed, one of "
                + java.util.Arrays.toString(ProjectRecord.DocumentStep.values()));
        }
        ProjectRecord.Answer answer = record.signOffTyped(sprint, step, arguments.path("words").asText(""));
        if (!answer.applied()) {
            return ToolResponse.preconditionNotMet(answer.reason(), "SIGN_OFF_TYPED_REFUSED");
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("sprint", sprint);
        data.put("documentStep", step.name());
        data.put("signedOff", true);
        return ToolResponse.success(data);
    }

    /**
     * sprint_retire: takes a sprint that was only entered by sprint_found out of the record, on the sprint plan's own finished status line; the record
     * decides and refuses, naming the cause, a sprint with a mark, an open plan, an order about it or a sign-off. Not his command: no mark, sign-off or close.
     */
    private ToolResponse sprintRetire(JsonNode arguments) {
        String sprint = text(arguments, "sprint");
        if (sprint.isEmpty()) {
            return ToolResponse.invalidParameter("sprint", "sprint is required for sprint_retire: the sprint to take out of the record");
        }
        String evidence = text(arguments, "evidence");
        if (evidence.isEmpty()) {
            return ToolResponse.invalidParameter("evidence", "evidence is required for sprint_retire: the sprint plan's own finished status line, word for word");
        }
        ProjectRecord.Answer answer = record.retireSprint(sprint, evidence);
        if (!answer.applied()) {
            return ToolResponse.preconditionNotMet(answer.reason(), "RETIRE_REFUSED");
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("sprint", sprint);
        data.put("retired", true);
        data.put("verified", record.history().get(record.history().size() - 1).arguments().path("verified").asBoolean());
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

    /**
     * showstopper: an agent raises a showstopper on the step of a sprint whose audits went round; the record decides and counts the rounds from the
     * audits, the call gives none. A stage named for a CHECKPOINT gate gives its checkpoint; a stage that holds none is passed as the checkpoint, so the
     * record refuses it in its own sentence and its own place in the order.
     */
    private ToolResponse showstopper(JsonNode arguments) {
        for (String required : new String[] {"sprint", "gate", "requirement"}) {
            if (text(arguments, required).isEmpty()) {
                return ToolResponse.invalidParameter(required, required + " is required for showstopper");
            }
        }
        String sprintName = text(arguments, "sprint");
        String checkpoint = text(arguments, "checkpoint");
        if (checkpoint.isEmpty() && !text(arguments, "stage").isEmpty()) {
            String stageId = text(arguments, "stage");
            checkpoint = record.sprint(sprintName).flatMap(held -> held.stage(stageId)).map(ProjectRecord.Stage::checkpoint)
                .filter(held -> held != null && !held.isEmpty()).orElse(stageId);
        }
        List<ProjectRecord.ChoiceAsked> choices = new ArrayList<>();
        for (JsonNode choice : arguments.path("choices")) {
            choices.add(new ProjectRecord.ChoiceAsked(text(choice, "label"), text(choice, "means"), text(choice, "kind")));
        }
        ProjectRecord.ShowstopperRequest asked = new ProjectRecord.ShowstopperRequest(sprintName, text(arguments, "gate"), checkpoint, text(arguments, "phase"),
            text(arguments, "requirement"), text(arguments, "watch"), arguments.path("noErrorFound").asBoolean(false), choices);
        ProjectRecord.Answer answer = record.raiseShowstopper(org.jawata.mcp.agent.Channel.BRAIN, asked);
        if (!answer.applied()) {
            return ToolResponse.preconditionNotMet(answer.reason(), "SHOWSTOPPER_REFUSED");
        }
        ProjectRecord.Sprint held = record.sprint(sprintName).orElseThrow();
        ProjectRecord.Showstopper raised = held.showstoppers().get(held.showstoppers().size() - 1);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("id", raised.id());
        data.put("sprint", sprintName);
        data.put("rounds", held.roundsOf(raised));
        data.put("choices", raised.choices().size());
        return ToolResponse.success(data);
    }

    /** finding_enter: an agent enters a finding under a stage of a sprint, OPEN; the record refuses an unknown sprint or stage. */
    private ToolResponse findingEnter(JsonNode arguments) {
        for (String required : new String[] {"sprint", "stage", "sourceSeat", "sourceKind", "findingText"}) {
            if (text(arguments, required).isEmpty()) {
                return ToolResponse.invalidParameter(required, required + " is required for finding_enter");
            }
        }
        String sprintName = text(arguments, "sprint");
        String stage = text(arguments, "stage");
        ProjectRecord.Answer answer = record.enterFinding(org.jawata.mcp.agent.Channel.BRAIN, sprintName, stage, text(arguments, "sourceSeat"),
            text(arguments, "sourceKind"), text(arguments, "findingText"));
        if (!answer.applied()) {
            return ToolResponse.preconditionNotMet(answer.reason(), "FINDING_REFUSED");
        }
        List<org.jawata.mcp.learn.SprintFinding> held = record.sprint(sprintName).orElseThrow().findings();
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("sprint", sprintName);
        data.put("stage", stage);
        data.put("finding", held.get(held.size() - 1).id());
        data.put("state", org.jawata.mcp.learn.SprintFinding.State.OPEN.name());
        return ToolResponse.success(data);
    }

    /**
     * finding_built: a finding is BUILT on a check the engine's own plan ledger saw pass: the outcome is the checkStep-th (counted from 1) passed gate
     * outcome of the named plan. A plan the ledger does not know, or a step outside its passed outcomes, is answered without calling the record.
     */
    private ToolResponse findingBuilt(JsonNode arguments) {
        for (String required : new String[] {"sprint", "findingId", "planId"}) {
            if (text(arguments, required).isEmpty()) {
                return ToolResponse.invalidParameter(required, required + " is required for finding_built");
            }
        }
        if (!arguments.path("checkStep").isInt()) {
            return ToolResponse.invalidParameter("checkStep", "checkStep is required for finding_built: a whole number counted from 1");
        }
        String sprintName = text(arguments, "sprint");
        String findingId = text(arguments, "findingId");
        String planId = text(arguments, "planId");
        int checkStep = arguments.path("checkStep").asInt();
        List<org.jawata.mcp.step.GateOutcome> passed = record.ledger().passedOutcomes(new org.jawata.mcp.step.PlanId(planId));
        if (checkStep < 1 || checkStep > passed.size()) {
            return ToolResponse.preconditionNotMet("The engine saw no such check run: plan " + planId + " has " + passed.size()
                + " passed check(s), and check step " + checkStep + " is not one of them", "NO_SUCH_CHECK");
        }
        ProjectRecord.Answer answer = record.findingBuilt(sprintName, findingId, passed.get(checkStep - 1));
        if (!answer.applied()) {
            return ToolResponse.preconditionNotMet(answer.reason(), "FINDING_REFUSED");
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("sprint", sprintName);
        data.put("finding", findingId);
        data.put("state", org.jawata.mcp.learn.SprintFinding.State.BUILT.name());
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
        ProjectRecord.Answer held = sprint.get().holdDeliverables(deliverables);
        if (!held.applied()) {
            return ToolResponse.preconditionNotMet(held.reason(), "DELIVERABLE_STILL_SERVED");
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("sprint", sprintName);
        data.put("deliverables", deliverables);
        data.put("stageCount", sprint.get().stages().size());
        return ToolResponse.success(data);
    }

    /**
     * sprint_found: enters a sprint that stands in the plans folder as FOUND, with its stages, unsigned audits and held sign-off files, once and whole.
     * The outcome of an audit is read from its file by the record; this tool takes no outcome from the call. An audits item may name a {@code phase}:
     * with the gate SPEC_PLAN it is that phase's own plan audit (the checkpoint text of {@code AuditStep.plan(phase)}), with another gate the call is refused.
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
                text(node, "checkpoint"), "yes".equals(advice), text(node, "releaseReason"), repositories, text(node, "phase")));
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
            String checkpoint = text(node, "checkpoint");
            String phaseOfTheAudit = text(node, "phase");
            if (!phaseOfTheAudit.isEmpty()) {
                if (gate != org.jawata.mcp.learn.Audit.Gate.SPEC_PLAN) {
                    return ToolResponse.invalidParameter("audits", ProjectRecord.AuditStep.phaseWithOtherGateRefusal("sprint_found", phaseOfTheAudit, gate));
                }
                checkpoint = ProjectRecord.AuditStep.plan(phaseOfTheAudit).checkpoint();
            }
            audits.add(new ProjectRecord.FoundAudit(gate, checkpoint, text(node, "file"), node.path("round").asInt(0)));
        }
        List<ProjectRecord.FoundSignOff> signOffs = new ArrayList<>();
        for (JsonNode node : arguments.path("signOffs")) {
            ProjectRecord.DocumentStep phase;
            try {
                phase = ProjectRecord.DocumentStep.valueOf(text(node, "documentStep"));
            } catch (IllegalArgumentException unknown) {
                return ToolResponse.invalidParameter("signOffs", "Unknown documentStep '" + text(node, "documentStep") + "'. One of "
                    + java.util.Arrays.toString(ProjectRecord.DocumentStep.values()));
            }
            if (text(node, "file").isEmpty()) {
                return ToolResponse.invalidParameter("signOffs", "file is required for each sign-off of sprint_found");
            }
            signOffs.add(new ProjectRecord.FoundSignOff(phase, text(node, "file"), text(node, "date"), text(node, "words")));
        }
        JsonNode findings = arguments.path("findings");
        if (arguments.has("findings")) {
            for (String named : new String[] {"ledger", "stages"}) {
                boolean absolute;
                try {
                    absolute = !text(findings, named).isEmpty() && Path.of(text(findings, named)).isAbsolute();
                } catch (java.nio.file.InvalidPathException notAPath) {
                    absolute = false;
                }
                if (!absolute) {
                    return ToolResponse.invalidParameter("findings", "findings." + named + " must be the absolute path of a file");
                }
            }
        }
        List<String> unread = new ArrayList<>();
        for (JsonNode node : arguments.path("unread")) {
            unread.add(node.asText());
        }
        List<ProjectRecord.FoundPhase> phases = new ArrayList<>();
        for (JsonNode node : arguments.path("phases")) {
            phases.add(new ProjectRecord.FoundPhase(text(node, "name"), text(node, "plan")));
        }
        List<String> deliverables = new ArrayList<>();
        for (JsonNode node : arguments.path("deliverables")) {
            deliverables.add(node.asText());
        }
        List<String> unplaced = new ArrayList<>();
        for (JsonNode node : arguments.path("unplaced")) {
            unplaced.add(node.asText());
        }
        Map<String, String> stageDeliverables = new LinkedHashMap<>();
        int otherHeadings = 0;
        boolean deliverablesFromPlan = false;
        String planText = text(docs, "plan").isEmpty() ? null : readableText(text(docs, "plan"));
        if (planText != null) {
            if (!arguments.has("phases")) {
                org.jawata.mcp.learn.OldPlanReader.Read read = org.jawata.mcp.learn.OldPlanReader.read(planText, text(docs, "plan"));
                java.util.Set<String> taken = new java.util.HashSet<>();
                List<String> notPlaced = new ArrayList<>();
                for (org.jawata.mcp.learn.OldPlanReader.Phase phase : read.phases()) {
                    if (taken.add(phase.name())) {
                        phases.add(new ProjectRecord.FoundPhase(phase.name(), phase.plan()));
                    } else {
                        notPlaced.add(phase.heading() + " — phase name already taken, not placed");
                    }
                }
                if (!arguments.has("unplaced")) {
                    unplaced = notPlaced;
                }
            }
            org.jawata.mcp.learn.OldPlanReader.PlanRead reading = org.jawata.mcp.learn.OldPlanReader.readPlan(planText);
            otherHeadings = reading.otherHeadings();
            if (!arguments.has("stages")) {
                String previous = "";
                for (org.jawata.mcp.learn.OldPlanReader.PlanStage planStage : reading.stages()) {
                    stages.add(new ProjectRecord.FoundStage(planStage.id(), previous, planStage.title(), "from the plan",
                        "checkpoint".equals(planStage.kind()) ? planStage.id() : "", "release".equals(planStage.kind()), "", List.of(), ""));
                    if (!planStage.deliverable().isEmpty()) {
                        stageDeliverables.put(planStage.id(), planStage.deliverable());
                    }
                    previous = planStage.id();
                }
            }
            if (!arguments.has("deliverables") && !reading.deliverables().isEmpty()) {
                deliverables = new ArrayList<>(reading.deliverables());
                deliverablesFromPlan = true;
            }
        }
        if (!deliverablesFromPlan && !arguments.has("deliverables") && !text(docs, "spec").isEmpty()) {
            String specText = readableText(text(docs, "spec"));
            if (specText != null) {
                deliverables = new ArrayList<>(org.jawata.mcp.learn.OldPlanReader.deliverablesOf(specText));
            }
        }
        List<String> heldDeliverables = deliverables;
        stageDeliverables.values().removeIf(deliverable -> !heldDeliverables.contains(deliverable));
        ProjectRecord.Answer answer = record.found(name, documents, stages, audits, signOffs, unread, phases, deliverables, unplaced,
            otherHeadings, stageDeliverables);
        if (!answer.applied()) {
            return ToolResponse.preconditionNotMet(answer.reason(), "FOUND_REFUSED");
        }
        if (arguments.has("findings")) {
            ProjectRecord.Answer held = record.holdFindingsOf(name, text(findings, "ledger"), text(findings, "stages"));
            if (!held.applied()) {
                return ToolResponse.preconditionNotMet(held.reason(), "FINDINGS_REFUSED");
            }
        }
        // while his Import order is in work the found sprint is taken open in this one call; with no such order it stays found, as before
        if (record.orders().stream().anyMatch(order -> order.kind() == org.jawata.mcp.learn.Order.Kind.IMPORT && order.inWork())) {
            ProjectRecord.Answer imported = record.importedByOrder(name);
            if (!imported.applied()) {
                return ToolResponse.preconditionNotMet(imported.reason(), "IMPORT_BY_ORDER_REFUSED");
            }
        }
        ProjectRecord.Sprint held = record.sprint(name).orElseThrow();
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("sprint", name);
        data.put("standing", held.standing().name().toLowerCase());
        data.put("stageCount", held.stages().size());
        data.put("auditCount", held.audits().size());
        data.put("signOffCount", held.importedSignOffs().size());
        data.put("unread", held.unread());
        List<Object> phaseRows = new ArrayList<>();
        for (ProjectRecord.Phase phase : held.phases()) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("name", phase.name());
            row.put("plan", phase.planDocument());
            row.put("stages", held.stages().stream().filter(stage -> stage.phase().equals(phase.name())).map(ProjectRecord.Stage::id).toList());
            phaseRows.add(row);
        }
        data.put("phases", phaseRows);
        data.put("deliverables", held.deliverables());
        data.put("unplaced", held.unplaced());
        data.put("otherHeadings", held.otherHeadings());
        return ToolResponse.success(data);
    }

    /** The text of a file, or null when the path names no file that can be read; a missing or unreadable file is no error here. */
    private static String readableText(String path) {
        try {
            return java.nio.file.Files.readString(Path.of(path));
        } catch (java.io.IOException | RuntimeException unreadable) {
            return null;
        }
    }

    /** status: a read of the record: sprints with their stages, the plans under each stage and the plans not attached, the file and push state. */
    private ToolResponse status() {
        List<Object> sprints = new ArrayList<>();
        for (ProjectRecord.Sprint sprint : record.sprints()) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("name", sprint.name());
            Map<String, Object> documentSteps = new LinkedHashMap<>();
            for (ProjectRecord.DocumentStep step : ProjectRecord.DocumentStep.values()) {
                ProjectRecord.DocumentStepEntry entry = sprint.documentStep(step);
                documentSteps.put(step.name(), Map.of("document", entry.document(), "state", entry.state().name()));
            }
            row.put("documentSteps", documentSteps);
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
            ObjectNode counted = JsonNodeFactory.instance.objectNode();
            ProjectSnapshot.progressOfSprint(counted, record, sprint);
            row.put("progress", counted.get("progress"));
            row.put("whole", counted.get("whole"));
            sprints.add(row);
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("sprints", sprints);
        data.put("notAttached", record.notAttached().stream().map(Object::toString).toList());
        ObjectNode loose = JsonNodeFactory.instance.objectNode();
        ProjectSnapshot.notAttachedPlansOf(loose, record);
        data.put("notAttachedPlans", loose.get("notAttachedPlans"));
        data.put("fileState", record.fileState());
        data.put("fileNote", record.fileNote());
        data.put("pushState", record.pushState());
        return ToolResponse.success(data);
    }
}
