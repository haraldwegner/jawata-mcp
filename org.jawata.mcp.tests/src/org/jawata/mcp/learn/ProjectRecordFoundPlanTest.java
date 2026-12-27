package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

/**
 * R1.2-1 instruction 1 (a): {@code ProjectRecord#found} with the otherHeadings count and the stage-to-deliverable map holds the count, places each
 * stage of the map, and refuses with nothing entered a map that names a deliverable the sprint does not hold.
 */
class ProjectRecordFoundPlanTest {

    @Test
    void foundWithTheOverloadHoldsOtherHeadingsPlacesStagesAndRefusesAnUnknownDeliverable() {
        ProjectRecord record = ProjectRecord.inMemory();
        List<ProjectRecord.FoundStage> stages = List.of(
            new ProjectRecord.FoundStage("S1", "", "stage S1", "from the plan", "", false, "", List.of()));

        ProjectRecord.Answer held = record.found("28z", ProjectRecord.Documents.none(), stages, null, null, null, null,
            List.of("D1"), null, 7, Map.of("S1", "D1"));
        assertTrue(held.applied(), held.reason());
        ProjectRecord.Sprint sprint = record.sprint("28z").orElseThrow();
        assertEquals(7, sprint.otherHeadings(), "otherHeadings held by the sprint");
        assertEquals("D1", sprint.stage("S1").orElseThrow().serves().deliverable(), "stage S1 serves D1");

        ProjectRecord.Answer refused = record.found("28y", ProjectRecord.Documents.none(), stages, null, null, null, null,
            List.of("D1"), null, 0, Map.of("S1", "D9"));
        assertFalse(refused.applied(), "a map naming a deliverable the sprint does not hold is refused");
        assertTrue(record.sprint("28y").isEmpty(), "a refused found enters nothing");
    }
}
