package org.jawata.mcp.agent;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

import org.jawata.mcp.learn.PlannedStep;
import org.jawata.mcp.learn.ProjectRecord;
import org.jawata.mcp.learn.ProjectRecord.Sprint;
import org.jawata.mcp.step.PlanId;

import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * What a test of the turn boundary arranges so that a pending step is resumed under the run rule (sprint 28i, 1.5 (b2)): a project record
 * kept in a temporary folder whose sprint "28j" has the stage "1" with unfinished work and the person's mark, a supplier that hands that
 * record to a {@link TurnBoundary}, and a session with a run started on it. One copy for every test class that needs it.
 */
public final class ResumableRunFixture {

    private static final ObjectMapper JSON = new ObjectMapper();

    private ResumableRunFixture() {
    }

    /** An empty project record kept in a file inside {@code folder}. */
    public static ProjectRecord emptyRecord(Path folder) {
        return ProjectRecord.keptInFile(folder.resolve("project-control.json"), null);
    }

    /** A plan of {@code steps} unpassed compile steps in the ledger of {@code record}, so that a stage attached to it has work. */
    public static PlanId planOf(ProjectRecord record, String name, int steps) {
        List<PlannedStep> chain = new ArrayList<>();
        for (int step = 0; step < steps; step++) {
            chain.add(new PlannedStep("step " + step, "compile_workspace", JSON.createObjectNode(), null, false, false));
        }
        return record.ledger().openSprint(name, "", chain);
    }

    /** A record with the sprint "28j" and its stage "1" holding a plan of two unpassed steps; the stage is marked by the person when {@code marked}. */
    public static ProjectRecord oneStage(Path folder, boolean marked) {
        ProjectRecord record = emptyRecord(folder);
        Sprint sprint = record.addSprint("28j");
        sprint.addStage("1", "", "One", "from the plan", "", false, "");
        // nothing is implemented without a plan: the sprint's approved plan holds its stage, so a run may build it
        org.jawata.mcp.learn.ApprovedPlan.heldBy(sprint, folder);
        record.attach(planOf(record, "work one", 2), "28j", "1");
        if (marked) {
            sprint.mark(Channel.HOST, "1");
        }
        return record;
    }

    /** A record with a marked stage that has work: a run started on a session finds something to go on with. */
    public static ProjectRecord markedStageWithWork(Path folder) {
        return oneStage(folder, true);
    }

    /** The supplier a {@link TurnBoundary} is built with, answering {@code record} every time. */
    public static Supplier<ProjectRecord> supplying(ProjectRecord record) {
        return () -> record;
    }

    /** Starts the run on {@code session} and answers the session, so that a test can start a run where it builds the session. */
    public static PrincipalSession startRun(PrincipalSession session) {
        session.startRun();
        return session;
    }
}
