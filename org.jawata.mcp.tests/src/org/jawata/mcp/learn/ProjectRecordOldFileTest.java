package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.jawata.mcp.step.PlanId;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.ObjectMapper;

/** 1.3 part B1b: the engine folder's old plan-ledger.json is read once, its plans come in not attached, and project-control.json wins afterwards. */
class ProjectRecordOldFileTest {

    @TempDir
    Path scratch;

    @Test
    @DisplayName("an old-format plan-ledger.json restores its plans into the new record as not attached, and its bytes are untouched")
    void theOldFileIsReadOnceAndLeftAlone() throws IOException {
        Path engine = Files.createDirectory(scratch.resolve("engine"));
        Path plans = Files.createDirectory(scratch.resolve("plans"));
        Path old = engine.resolve("plan-ledger.json");
        PlanLedger written = new PlanLedger(old);
        PlanId first = written.openSprint("one", "", List.of(new PlannedStep("A", "compile_workspace", new ObjectMapper().createObjectNode(), null, false, false)));
        PlanId second = written.openSprint("two", "", List.of(new PlannedStep("B", "compile_workspace", new ObjectMapper().createObjectNode(), null, false, false)));
        byte[] before = Files.readAllBytes(old);

        ProjectRecord record = ProjectRecord.placed(engine, plans.toString());
        record.addSprint("28i");

        assertEquals(List.of(first, second), record.notAttached());
        assertArrayEquals(before, Files.readAllBytes(old), "the old file is as it was");
        assertTrue(Files.isRegularFile(plans.resolve("project-control.json")));
    }

    @Test
    @DisplayName("when project-control.json exists it wins: plans of the old file that it does not hold do not appear")
    void theControlFileWinsOverTheOldFile() throws IOException {
        Path engine = Files.createDirectory(scratch.resolve("engine"));
        Path plans = Files.createDirectory(scratch.resolve("plans"));
        Path old = engine.resolve("plan-ledger.json");
        PlanId first = new PlanLedger(old).openSprint("one", "", List.of(new PlannedStep("A", "compile_workspace", new ObjectMapper().createObjectNode(), null, false, false)));
        ProjectRecord.placed(engine, plans.toString());
        PlanLedger later = new PlanLedger(old);
        PlanId added = later.openSprint("later", "", List.of(new PlannedStep("C", "compile_workspace", new ObjectMapper().createObjectNode(), null, false, false)));

        ProjectRecord record = ProjectRecord.placed(engine, plans.toString());

        assertEquals(List.of(first), record.notAttached(), "the plan added to the old file after the control file was made is not in the record");
        assertTrue(record.ledger().marks(added).isEmpty());
    }

    @Test
    @DisplayName("a second start reads project-control.json, and the plans are still not attached and not duplicated")
    void aSecondStartKeepsThePlansOnceAndNotAttached() throws IOException {
        Path engine = Files.createDirectory(scratch.resolve("engine"));
        Path plans = Files.createDirectory(scratch.resolve("plans"));
        PlanId only = new PlanLedger(engine.resolve("plan-ledger.json")).openSprint("one", "",
            List.of(new PlannedStep("A", "compile_workspace", new ObjectMapper().createObjectNode(), null, false, false)));
        ProjectRecord.placed(engine, plans.toString());

        ProjectRecord second = ProjectRecord.placed(engine, plans.toString());

        assertEquals(List.of(only), second.notAttached());
        assertEquals(1, second.ledger().planCount());
    }
}
