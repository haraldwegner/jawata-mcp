package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;

/** The plan reader's serves-column rule over the committed copy of sprint 28l: its 14 deliverables in table order and the stages each serves. */
class PlanReader28lDeliverablesTest {

    private static final String PLAN_28L = "/test-resources/plans/sprint-28l-theia-plan.md";

    private static String resource(String path) throws IOException {
        try (InputStream in = PlanReader28lDeliverablesTest.class.getResourceAsStream(path)) {
            assertNotNull(in, "the copy of the plan is on the test classpath: " + path);
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static String servedBy(OldPlanReader.PlanRead read, String id) {
        return read.stages().stream().filter(s -> s.id().equals(id)).findFirst().orElseThrow().deliverable();
    }

    @Test
    void theCommittedTableGivesItsFourteenDeliverablesInOrderAndTheStagesEachServes() throws IOException {
        OldPlanReader.PlanRead read = OldPlanReader.readPlan(resource(PLAN_28L));
        assertEquals(List.of("D12", "D2", "D7", "D8", "D10", "D13", "D14", "D3", "D1", "D4", "D5", "D6", "D15", "D9"),
                read.deliverables());
        assertEquals("D12", servedBy(read, "S0"));
        assertEquals("D3", servedBy(read, "S1"));
        assertEquals("D3", servedBy(read, "S6"));
        assertEquals("D4", servedBy(read, "S9b"));
        assertEquals("D3", servedBy(read, "S10p"));
        assertEquals("D10", servedBy(read, "S12b"));
        assertEquals("D1", servedBy(read, "REL-A"));
        assertEquals("D15", servedBy(read, "REL-B"));
        assertEquals("D1", servedBy(read, "AUD"));
        assertEquals("", servedBy(read, "CLOSE"));
    }
}
