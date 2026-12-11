package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.jawata.mcp.step.PlanId;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/** 28i 1.3 part A: a sprint plan is entered under a stage, the ledger keeps the stage, saves it and restores it. */
class PlanLedgerStageTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static List<PlannedStep> oneStep() {
        return List.of(new PlannedStep("A", "compile_workspace", JSON.createObjectNode(), null, false, false));
    }

    @Test
    @DisplayName("a sprint plan entered under a stage answers that stage, and one entered with an empty stage answers the empty string (not attached)")
    void theLedgerKeepsTheStageOfAPlan() {
        PlanLedger ledger = new PlanLedger();

        PlanId attached = ledger.openSprint("attached", "2b_1", oneStep());
        PlanId loose = ledger.openSprint("loose", "", oneStep());

        assertEquals("2b_1", ledger.stageOf(attached));
        assertEquals("", ledger.stageOf(loose));
        assertEquals("", ledger.stageOf(new PlanId("plan-unknown")));
    }

    @Test
    @DisplayName("a stage is saved with the plan and a second ledger built from the same file answers the same stage")
    void theStageIsRestoredFromTheFile(@TempDir Path directory) {
        Path file = directory.resolve("plans.json");
        PlanLedger first = new PlanLedger(file);
        PlanId attached = first.openSprint("attached", "2b_1", oneStep());
        PlanId loose = first.openSprint("loose", "", oneStep());

        PlanLedger second = new PlanLedger(file);

        assertEquals("2b_1", second.stageOf(attached));
        assertEquals("", second.stageOf(loose));
    }

    @Test
    @DisplayName("a plan file written without a stage restores as not attached")
    void anOldFileWithoutAStageRestoresAsNotAttached(@TempDir Path directory) throws IOException {
        Path file = directory.resolve("plans.json");
        PlanLedger first = new PlanLedger(file);
        PlanId id = first.openSprint("old", "2b_1", oneStep());
        ObjectNode root = (ObjectNode) JSON.readTree(Files.readAllBytes(file));
        for (var stored : (ArrayNode) root.get("plans")) {
            ((ObjectNode) stored).remove("stage");
        }
        assertFalse(JSON.writeValueAsString(root).contains("\"stage\""), "the fixture still carries a stage");
        Files.write(file, JSON.writeValueAsBytes(root));

        PlanLedger second = new PlanLedger(file);

        assertEquals(1, second.planCount());
        assertEquals("", second.stageOf(id));
    }
}
