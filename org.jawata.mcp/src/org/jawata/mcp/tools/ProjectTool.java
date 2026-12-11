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
        List.of("list", "add", "remove", "sprint_add", "stage_add", "status").stream(), HIS_COMMANDS.stream()).toList();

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

    @Override
    public String getDescription() {
        return """
            Manage projects in the loaded workspace.

            USAGE: project(action="<action>", ...)

            - list   — list loaded projects (projectKey, path, counts). (no params)
            - add    — add a project to the workspace. Needs: projectPath.
            - remove — drop a project from the workspace. Needs: projectKey.
            - sprint_add — make a sprint's folder in the plans folder (brainstorm.md, spec.md, plan.md, evidence/) and enter the sprint in
                           the project record. Needs: name. Optional: startupDocument (path of the start-up document the sprint was cut from).
            - stage_add  — enter a stage UNMARKED into a sprint. Needs: sprint, id, title, origin (his quoted words, finding ids, or
                           'from the plan'), releaseAdvice (yes or no). Optional: after (stage id to enter it after), releaseReason.
            - status     — read the sprints with their stages (mark, release advice and choice, plans under each), the plans not
                           attached, the file state and the push state. (no params)
            - mark, unmark, release_yes, release_no, approve_plan, sign_off, close_plan, remove_stage, release_order, run — his commands, given by
                           the person on his channel in the view. Refused for agents: a call of one changes nothing.

            (Use load_project to (re)install the workspace.) Requires a loaded workspace.
            """;
    }

    @Override
    public Map<String, Object> getInputSchema() {
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        Map<String, Object> properties = new LinkedHashMap<>();
        Map<String, Object> action = new LinkedHashMap<>();
        action.put("type", "string");
        action.put("enum", ACTIONS);
        action.put("description", "Which workspace-membership action to run. mark, unmark, release_yes, release_no, approve_plan, sign_off, close_plan, remove_stage, release_order and run are his commands: refused for agents, they change nothing.");
        properties.put("action", action);
        properties.put("projectPath", Map.of("type", "string", "description", "add: absolute path of the project to add."));
        properties.put("projectKey", Map.of("type", "string", "description", "remove: key of the project to drop."));
        properties.put("name", Map.of("type", "string", "description", "sprint_add: the sprint's name."));
        properties.put("startupDocument", Map.of("type", "string", "description", "sprint_add: path of the start-up document the sprint was cut from."));
        properties.put("sprint", Map.of("type", "string", "description", "stage_add: the sprint the stage enters."));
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
        // Reading the workspace is always allowed; add and remove each ask the host whether they may change it.
        return switch (action) {
            case "list"   -> list.execute(arguments);
            case "add"    -> add.execute(arguments);
            case "remove" -> remove.execute(arguments);
            case "sprint_add" -> sprintAdd(arguments);
            case "stage_add"  -> stageAdd(arguments);
            case "status"     -> status();
            default -> ToolResponse.invalidParameter("action",
                "Unknown action '" + action + "'. Allowed: " + ACTIONS);
        };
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
        if (!sprint.get().addStage(id, after, title, origin, "", "yes".equals(advice), text(arguments, "releaseReason"), repositories)) {
            return ToolResponse.invalidParameter("after", "Sprint " + sprintName + " holds no stage '" + after + "' to enter stage '" + id + "' after");
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("sprint", sprintName);
        data.put("stage", id);
        data.put("marked", false);
        data.put("releaseAdvice", advice);
        data.put("releaseReason", text(arguments, "releaseReason"));
        return ToolResponse.success(data);
    }

    /** status: a read of the record: sprints with their stages, the plans under each stage and the plans not attached, the file and push state. */
    private ToolResponse status() {
        List<Object> sprints = new ArrayList<>();
        for (ProjectRecord.Sprint sprint : record.sprints()) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("name", sprint.name());
            Map<String, Object> phases = new LinkedHashMap<>();
            for (ProjectRecord.Phase phase : ProjectRecord.Phase.values()) {
                ProjectRecord.PhaseEntry entry = sprint.phase(phase);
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
