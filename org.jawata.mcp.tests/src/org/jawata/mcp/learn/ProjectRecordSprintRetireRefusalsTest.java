package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.jawata.mcp.agent.Channel;
import org.jawata.mcp.learn.ProjectRecord.DocumentStep;
import org.jawata.mcp.learn.ProjectRecord.Documents;
import org.jawata.mcp.learn.ProjectRecord.FoundSignOff;
import org.jawata.mcp.learn.ProjectRecord.FoundStage;
import org.jawata.mcp.step.PlanId;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 28i R1.2-2, the record's side: {@code retireSprint} refuses, changing nothing, an unknown sprint, blank evidence, a sprint with a marked stage, with
 * a plan open under a stage, named by an order that waits, or holding an imported sign-off.
 */
class ProjectRecordSprintRetireRefusalsTest {

    @TempDir
    Path folder;

    private static void found(ProjectRecord record, String name, List<FoundSignOff> signOffs) {
        ProjectRecord.Answer answer = record.found(name, Documents.none(), List.of(new FoundStage("1.1", "", "First", "found", "", false, "", List.of())),
            List.of(), signOffs, List.of(), null, null, null);
        assertTrue(answer.applied(), answer.reason());
    }

    @Test
    @DisplayName("an unknown sprint, blank evidence, a marked stage, an open plan, a waiting order and an imported sign-off each refuse the retire, with the sprint kept and the history unchanged")
    void eachCauseRefusesAndChangesNothing() throws IOException {
        ProjectRecord record = ProjectRecord.inMemory();
        found(record, "blank", List.of());
        found(record, "marked", List.of());
        record.sprint("marked").orElseThrow().mark(Channel.HOST, "1.1");
        found(record, "planned", List.of());
        PlanId plan = record.ledger().openSprint("work", "1.1", List.of(
            new PlannedStep("A", "compile_workspace", new ObjectMapper().createObjectNode(), null, false, false)));
        assertTrue(record.attach(plan, "planned", "1.1"), "the open plan hangs under the stage");
        found(record, "ordered", List.of());
        assertTrue(record.giveOrder(Channel.HOST, "PHASES", "ordered").applied(), "an order of the kind PHASES waits");
        Path signOff = Files.writeString(folder.resolve("spec-signoff.md"), "signed by him");
        found(record, "signed", List.of(new FoundSignOff(DocumentStep.SPEC, signOff.toString())));
        int historyBefore = record.history().size();
        int sprintsBefore = record.sprints().size();

        ProjectRecord.Answer unknown = record.retireSprint("nope", "closed");
        ProjectRecord.Answer noEvidence = record.retireSprint("blank", "   ");
        ProjectRecord.Answer isMarked = record.retireSprint("marked", "closed");
        ProjectRecord.Answer hasOpenPlan = record.retireSprint("planned", "closed");
        ProjectRecord.Answer isOrdered = record.retireSprint("ordered", "closed");
        ProjectRecord.Answer hasSignOff = record.retireSprint("signed", "closed");

        assertAll(
            () -> assertFalse(unknown.applied(), "unknown sprint"),
            () -> assertTrue(unknown.reason().contains("nope"), unknown.reason()),
            () -> assertFalse(noEvidence.applied(), "blank evidence"),
            () -> assertTrue(noEvidence.reason().contains("evidence"), noEvidence.reason()),
            () -> assertFalse(isMarked.applied(), "marked stage"),
            () -> assertTrue(isMarked.reason().contains("marked"), isMarked.reason()),
            () -> assertFalse(hasOpenPlan.applied(), "open plan"),
            () -> assertTrue(hasOpenPlan.reason().contains("plan"), hasOpenPlan.reason()),
            () -> assertFalse(isOrdered.applied(), "waiting order"),
            () -> assertTrue(isOrdered.reason().contains("order"), isOrdered.reason()),
            () -> assertFalse(hasSignOff.applied(), "imported sign-off"),
            () -> assertTrue(hasSignOff.reason().contains("sign-off"), hasSignOff.reason()),
            () -> assertEquals(sprintsBefore, record.sprints().size(), "every sprint is still in the record"),
            () -> assertTrue(record.sprint("blank").isPresent() && record.sprint("marked").isPresent() && record.sprint("planned").isPresent()
                && record.sprint("ordered").isPresent() && record.sprint("signed").isPresent(), "the five sprints are kept"),
            () -> assertEquals(historyBefore, record.history().size(), "the history is unchanged"));
    }
}
