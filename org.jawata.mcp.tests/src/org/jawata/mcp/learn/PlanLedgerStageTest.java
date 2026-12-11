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
        ProjectRecord record = ProjectRecord.inMemory();
        record.addSprint("28i").addStage("2b_1", "", "the stage", "from the plan", "", false, "");
        record.sprint("28i").orElseThrow().addStage("9z", "", "another stage", "from the plan", "", false, "");

        PlanId attached = record.ledger().openSprint("attached", "2b_1", oneStep());
        record.attach(attached, "28i", "2b_1");
        PlanId loose = record.ledger().openSprint("loose", "", oneStep());

        assertEquals(List.of(attached), record.plansUnder("28i", "2b_1"));
        assertEquals(List.of(loose), record.notAttached());
        assertFalse(record.attach(new PlanId("plan-unknown"), "28i", "2b_1"), "an unknown plan is attached under no stage");
        assertEquals(List.of(attached), record.plansUnder("28i", "2b_1"));
    }

    @Test
    @DisplayName("a stage is saved with the plan and a second ledger built from the same file answers the same stage")
    void theStageIsRestoredFromTheFile(@TempDir Path directory) {
        Path file = directory.resolve("project-control.json");
        ProjectRecord first = ProjectRecord.keptInFile(file, null);
        first.addSprint("28i").addStage("2b_1", "", "the stage", "from the plan", "", false, "");
        first.sprint("28i").orElseThrow().addStage("9z", "", "another stage", "from the plan", "", false, "");
        PlanId attached = first.ledger().openSprint("attached", "2b_1", oneStep());
        first.attach(attached, "28i", "2b_1");
        PlanId loose = first.ledger().openSprint("loose", "", oneStep());

        ProjectRecord second = ProjectRecord.keptInFile(file, null);

        assertEquals(List.of(attached), second.plansUnder("28i", "2b_1"));
        assertEquals(List.of(loose), second.notAttached());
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

        ProjectRecord second = ProjectRecord.keptInFile(directory.resolve("project-control.json"), file);
        second.addSprint("28i").addStage("2b_1", "", "the stage", "from the plan", "", false, "");

        assertEquals(1, second.ledger().planCount());
        assertEquals(List.of(), second.plansUnder("28i", "2b_1"));
        assertEquals(List.of(id), second.notAttached());
    }
}
