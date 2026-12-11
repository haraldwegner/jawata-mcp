package org.jawata.mcp.learn;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.jawata.mcp.learn.ProjectRecord.Phase;
import org.jawata.mcp.learn.ProjectRecord.PhaseEntry;
import org.jawata.mcp.learn.ProjectRecord.Sprint;
import org.jawata.mcp.learn.ProjectRecord.Stage;
import org.jawata.mcp.step.PlanId;

import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * The read-only json projection of a {@link ProjectRecord}, format 1: what the project page draws, counted here and nowhere else. The page
 * counts nothing itself; the schema is documented in the evidence of 28i step 1.4 part 1.4c-1 under "Snapshot format 1".
 */
public final class ProjectSnapshot {

    /** The wire format of the snapshot: the page and the engine ship separately and each checks this number. */
    public static final int FORMAT = 1;

    /** How many of the last commands the snapshot carries. */
    private static final int HISTORY_SHOWN = 20;

    private ProjectSnapshot() {
    }

    /**
     * The snapshot of the record, as it is now. The record is read under its own lock, so the snapshot shows one state; nothing is written and no
     * listener is told.
     *
     * @param record the record to project; it is only read
     * @return the snapshot, with {@code "format": 1}
     */
    public static ObjectNode of(ProjectRecord record) {
        synchronized (record) {
            Map<PlanId, PlanLedger.PlanView> held = new HashMap<>();
            record.ledger().view().forEach(plan -> held.put(plan.id(), plan));
            ObjectNode snapshot = PlanLedger.JSON.createObjectNode();
            snapshot.put("format", FORMAT);
            snapshot.put("fileState", record.fileState());
            RecordPublisher.PushState pushed = record.pushedState();
            snapshot.putObject("pushState").put("state", pushed.state()).put("reason", pushed.reason()).put("commit", pushed.commit());
            snapshot.put("plansFolder", record.plansFolder().map(Object::toString).orElse(null));
            ArrayNode sprints = snapshot.putArray("sprints");
            ArrayNode releases = snapshot.putArray("releases");
            ArrayNode waiting = snapshot.putArray("waitingForYou");
            ArrayNode closed = snapshot.putArray("closed");
            for (Sprint sprint : record.sprints()) {
                ObjectNode shown = sprints.addObject();
                shown.put("name", sprint.name());
                ArrayNode phases = shown.putArray("phases");
                for (Phase phase : Phase.values()) {
                    PhaseEntry entry = sprint.phase(phase);
                    phases.addObject().put("phase", phase.name()).put("state", entry.state().name()).put("document", entry.document());
                }
                ArrayNode stages = shown.putArray("stages");
                for (Stage stage : sprint.stages()) {
                    ObjectNode counted = stageOf(record, held, sprint.name(), stage);
                    stages.add(counted);
                    boolean allPassed = counted.path("allPassed").asBoolean();
                    counted.remove("allPassed");
                    if (stage.getsRelease()) {
                        ObjectNode row = releases.addObject().put("sprint", sprint.name()).put("stage", stage.id());
                        boolean ordered = record.releaseOrders().stream()
                            .anyMatch(order -> order.sprint().equals(sprint.name()) && order.stage().equals(stage.id()));
                        row.put("state", ordered ? "ordered" : allPassed ? "ready" : "waiting");
                        if (!ordered && allPassed) {
                            waiting.add(row.deepCopy());
                        }
                    }
                    if (allPassed) {
                        closed.addObject().put("sprint", sprint.name()).put("stage", stage.id());
                    }
                }
            }
            List<PlanId> loose = record.notAttached();
            ObjectNode notYet = snapshot.putObject("notInTheRecordYet");
            notYet.put("count", loose.size());
            ArrayNode looseRows = notYet.putArray("plans");
            loose.forEach(id -> planRow(looseRows.addObject(), record, held, id));
            // The run is filled by 1.5 (the chat that runs, paused or not, Team or Single); until then it says no chat, not paused, team.
            snapshot.putObject("run").putNull("chat").put("paused", false).put("mode", "team");
            ArrayNode history = snapshot.putArray("history");
            List<ProjectRecord.CommandEntry> commands = record.history();
            for (ProjectRecord.CommandEntry entry : commands.subList(Math.max(0, commands.size() - HISTORY_SHOWN), commands.size())) {
                ObjectNode shown = history.addObject();
                shown.put("name", entry.name());
                shown.set("arguments", entry.arguments().deepCopy());
                shown.put("channel", entry.channel()).put("at", entry.at().toString()).put("hash", entry.hash());
            }
            return snapshot;
        }
    }

    /** One stage with its marks, its release block, its bar counted from the plans under it, and a private {@code allPassed} the caller removes. */
    private static ObjectNode stageOf(ProjectRecord record, Map<PlanId, PlanLedger.PlanView> held, String sprint, Stage stage) {
        ObjectNode shown = PlanLedger.JSON.createObjectNode();
        shown.put("id", stage.id()).put("order", stage.order()).put("title", stage.title()).put("origin", stage.origin());
        shown.put("checkpoint", stage.checkpoint()).put("mark", stage.toDo().marked());
        ObjectNode release = shown.putObject("release");
        release.put("advice", stage.releaseAdvice()).put("reason", stage.releaseReason());
        Optional<ProjectRecord.ReleaseChoice> choice = stage.releaseChoice();
        release.put("choice", choice.map(chosen -> chosen.release() ? "yes" : "no").orElse(null));
        release.put("row", stage.getsRelease());
        int passed = 0;
        int entered = 0;
        boolean running = false;
        ArrayNode plans = PlanLedger.JSON.createArrayNode();
        List<PlanId> under = record.plansUnder(sprint, stage.id());
        for (PlanId id : under) {
            PlanLedger.PlanView plan = held.get(id);
            if (plan == null) {
                continue;
            }
            planRow(plans.addObject(), record, held, id);
            passed += plan.passedStep() + 1;
            entered += plan.steps().size();
            running |= !plan.closed() && plan.passedStep() + 1 < plan.steps().size();
        }
        shown.putObject("bar").put("passed", passed).put("entered", entered);
        shown.put("running", running);
        shown.set("plans", plans);
        shown.put("allPassed", !under.isEmpty() && passed == entered);
        return shown;
    }

    /** One plan: its id, its name, how many of its checks passed of those entered. */
    private static void planRow(ObjectNode row, ProjectRecord record, Map<PlanId, PlanLedger.PlanView> held, PlanId id) {
        PlanLedger.PlanView plan = held.get(id);
        row.put("id", id.value());
        row.put("name", record.ledger().marks(id).map(PlanMarks::name).orElse(""));
        row.put("passed", plan == null ? 0 : plan.passedStep() + 1);
        row.put("entered", plan == null ? 0 : plan.steps().size());
    }
}
