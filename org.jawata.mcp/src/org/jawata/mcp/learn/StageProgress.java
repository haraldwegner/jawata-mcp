package org.jawata.mcp.learn;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.jawata.mcp.step.PlanId;

/**
 * How far one stage of the project record is, counted from the plans attached under it: the one place that says what "finished" means
 * (sprint 28i, 1.5 (b1)). The project page's bars and rows ({@link ProjectSnapshot}) and the run's question whether a stage still has work
 * ({@link ProjectRecord#resumable}) read it, so the two never count differently.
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
        return new StageProgress(passed, entered, running, !under.isEmpty() && passed == entered);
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

    /** Whether the stage is finished: plans are attached under it and every check they entered has passed. */
    boolean allPassed() {
        return allPassed;
    }
}
