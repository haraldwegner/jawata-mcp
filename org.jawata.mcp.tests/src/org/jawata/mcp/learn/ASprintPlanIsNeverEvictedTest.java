package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.OptionalInt;

import org.jawata.mcp.step.PlanId;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Sprint 28i step 1.2, instruction 4: the ledger drops past {@code MAX_PLANS} only the ended plans a hire opened with {@code open}; a sprint
 * plan entered with {@code openSprint} is never dropped, however many ended plans the ledger holds.
 */
class ASprintPlanIsNeverEvictedTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @TempDir
    Path directory;

    @Test
    @DisplayName("sixteen ended sprint plans plus one more opened with openSprint: none is dropped")
    void sixteenEndedSprintPlansAndOneMoreAreAllKept() {
        PlanLedger ledger = new PlanLedger();
        List<PlanId> ids = new ArrayList<>();
        for (int i = 0; i < 16; i++) {
            PlanId id = ledger.openSprint("sprint " + i, "", List.of(new PlannedStep("A", "compile_workspace", JSON.createObjectNode(), null, false, false)));
            ledger.close(id);
            ids.add(id);
        }

        ids.add(ledger.openSprint("sprint 16", "", List.of(new PlannedStep("A", "compile_workspace", JSON.createObjectNode(), null, false, false))));

        assertEquals(17, ledger.planCount(), "a sprint plan was dropped");
        for (PlanId id : ids) {
            assertTrue(ledger.currentStep(id).isPresent(), "the sprint plan " + id + " is gone");
        }
    }

    @Test
    @DisplayName("seventeen ended plans opened by open(...) still drop the oldest ended one")
    void seventeenEndedHirePlansStillDropTheOldest() {
        PlanLedger ledger = new PlanLedger();
        List<PlanId> ids = new ArrayList<>();
        for (int i = 0; i < 17; i++) {
            PlanId id = ledger.open(List.of(new GatedStep(0, "compile_workspace", JSON.createObjectNode())));
            ledger.close(id);
            ids.add(id);
        }

        assertEquals(16, ledger.planCount());
        assertEquals(OptionalInt.empty(), ledger.currentStep(ids.get(0)), "the oldest ended hire plan was kept");
        assertTrue(ledger.currentStep(ids.get(1)).isPresent(), "the second oldest ended hire plan was dropped too");
    }

    @Test
    @DisplayName("a hire's ended plans go before a sprint plan: sixteen ended sprint plans plus a hire's ended plan drop the hire's plan only")
    void aHiresEndedPlanGoesWhereASprintPlanStays() {
        PlanLedger ledger = new PlanLedger();
        List<PlanId> sprints = new ArrayList<>();
        for (int i = 0; i < 16; i++) {
            PlanId id = ledger.openSprint("sprint " + i, "", List.of(new PlannedStep("A", "compile_workspace", JSON.createObjectNode(), null, false, false)));
            ledger.close(id);
            sprints.add(id);
        }

        PlanId hire = ledger.open(List.of(new GatedStep(0, "compile_workspace", JSON.createObjectNode())));
        ledger.close(hire);
        PlanId another = ledger.open(List.of(new GatedStep(0, "compile_workspace", JSON.createObjectNode())));

        assertEquals(OptionalInt.empty(), ledger.currentStep(hire), "the hire's ended plan was kept past the limit");
        assertTrue(ledger.currentStep(another).isPresent());
        for (PlanId id : sprints) {
            assertTrue(ledger.currentStep(id).isPresent(), "the sprint plan " + id + " is gone");
        }
    }

    @Test
    @DisplayName("the sprint plans that were kept are also restored by a second ledger on the same file")
    void theKeptSprintPlansAreRestoredBySecondLedger() {
        Path file = directory.resolve("plans.json");
        PlanLedger first = new PlanLedger(file);
        List<PlanId> ids = new ArrayList<>();
        for (int i = 0; i < 16; i++) {
            PlanId id = first.openSprint("sprint " + i, "", List.of(new PlannedStep("A", "compile_workspace", JSON.createObjectNode(), null, false, false)));
            first.close(id);
            ids.add(id);
        }
        ids.add(first.openSprint("sprint 16", "", List.of(new PlannedStep("A", "compile_workspace", JSON.createObjectNode(), null, false, false))));

        PlanLedger second = new PlanLedger(file);

        assertEquals(17, second.planCount(), "the second ledger did not restore every kept sprint plan");
        for (PlanId id : ids) {
            assertTrue(second.currentStep(id).isPresent(), "the sprint plan " + id + " was not restored");
        }
    }
}
