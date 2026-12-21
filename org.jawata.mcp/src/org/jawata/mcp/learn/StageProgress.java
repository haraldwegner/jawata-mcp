package org.jawata.mcp.learn;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.jawata.mcp.step.PlanId;

/**
 * How far one stage of the project record is, counted from the plans attached under it: the one place that says what "finished" means
 * (sprint 28i, 1.5 (b1)). The project page's bars and rows ({@link ProjectSnapshot}) and the run's question whether a stage still has work
 * ({@link ProjectRecord#whyTheRunStops}) read it, so the two never count differently.
 *
 * <p>A stage is finished when plans are attached under it and every check entered by them has passed; a stage with no plans yet is not
 * finished, so it has work.</p>
 */
final class StageProgress {

    private final int passed;
    private final int entered;
    private final boolean running;
    private final boolean allPassed;

    private StageProgress(int passed, int entered, boolean running, boolean allPassed) {
        this.passed = passed;
        this.entered = entered;
        this.running = running;
        this.allPassed = allPassed;
    }

    /**
     * The plans of the ledger by id, as they are now; a plan the ledger does not hold is not in it.
     *
     * @param record the record whose ledger is read
     * @return a fresh map, not shared
     */
    static Map<PlanId, PlanLedger.PlanView> held(ProjectRecord record) {
        Map<PlanId, PlanLedger.PlanView> held = new HashMap<>();
        record.ledger().view().forEach(plan -> held.put(plan.id(), plan));
        return held;
    }

    /**
     * Counts the plans under one stage.
     *
     * @param under the ids attached under the stage, in the record's order
     * @param held  the plans the ledger holds, by id; an id not in it adds nothing to the counts
     * @return the counts
     */
    static StageProgress of(List<PlanId> under, Map<PlanId, PlanLedger.PlanView> held) {
        int passed = 0;
        int entered = 0;
        boolean running = false;
        for (PlanId id : under) {
            PlanLedger.PlanView plan = held.get(id);
            if (plan == null) {
                continue;
            }
            passed += plan.passedStep() + 1;
            entered += plan.steps().size();
            running |= !plan.closed() && plan.passedStep() + 1 < plan.steps().size();
        }
        boolean allPassed = !under.isEmpty() && passed == entered;
        return new StageProgress(passed, entered, running, allPassed);
    }

    /**
     * Counts the plans under one stage and the stage's checkpoint as one step more: the one place that says what "closed" means. The plans come
     * first; the checkpoint's audit lock is asked only when the plans have all passed, so counting a stage whose plans have not all passed reads no git.
     *
     * @param record the record the sprint belongs to, which names the stage's checkpoint version and the plans under it
     * @param held   the plans the ledger holds, by id
     * @param sprint the sprint the stage is in
     * @param stage  the stage asked about
     * @return the counts, with the checkpoint as one more entered check when the stage has one, passed when the plans have all passed and the lock
     *         is open; {@link #allPassed} then says the stage is closed
     */
    static StageProgress ofStage(ProjectRecord record, Map<PlanId, PlanLedger.PlanView> held, ProjectRecord.Sprint sprint, ProjectRecord.Stage stage) {
        StageProgress plans = of(record.plansUnder(sprint.name(), stage.id()), held);
        String checkpoint = stage.checkpoint();
        if (checkpoint == null || checkpoint.isEmpty()) {
            return plans;
        }
        boolean open = plans.allPassed && sprint.lockOn(ProjectRecord.AuditStep.checkpoint(checkpoint), record.checkpointVersion(stage)).isEmpty();
        return new StageProgress(plans.passed + (open ? 1 : 0), plans.entered + 1, plans.running, open);
    }

    /**
     * How many checks the stage enters: those of the plans under it and the checkpoint as one more when the stage has one. It asks no audit lock,
     * so it reads no git, whatever the plans have passed.
     */
    static int enteredOf(ProjectRecord record, Map<PlanId, PlanLedger.PlanView> held, ProjectRecord.Sprint sprint, ProjectRecord.Stage stage) {
        int plans = of(record.plansUnder(sprint.name(), stage.id()), held).entered;
        String checkpoint = stage.checkpoint();
        return checkpoint == null || checkpoint.isEmpty() ? plans : plans + 1;
    }

    /** How many checks passed, over all the plans under the stage. */
    int passed() {
        return passed;
    }

    /** How many checks the plans under the stage entered. */
    int entered() {
        return entered;
    }

    /** Whether a plan under the stage is open and has a check still to pass. */
    boolean running() {
        return running;
    }

    /**
     * Whether the stage is finished: plans are attached under it and every check they entered has passed; of {@link #ofStage}, also the checkpoint's
     * audit lock is open when the stage has a checkpoint.
     */
    boolean allPassed() {
        return allPassed;
    }
}
