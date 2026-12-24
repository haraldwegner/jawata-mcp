package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;

/** The plan reader's deliverable rule over the committed copy of sprint 28k: its 18 deliverables and the stages each one serves. */
class PlanReader28kDeliverablesTest {

    private static final String PLAN_28K = "/test-resources/plans/sprint-28k-eclipse-plan.md";

    private static String resource(String path) throws IOException {
        try (InputStream in = PlanReader28kDeliverablesTest.class.getResourceAsStream(path)) {
            assertNotNull(in, "the copy of the plan is on the test classpath: " + path);
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static String servedBy(OldPlanReader.PlanRead read, String id) {
        return read.stages().stream().filter(s -> s.id().equals(id)).findFirst().orElseThrow().deliverable();
    }

    @Test
    void theCommittedTableGivesItsEighteenDeliverablesAndTheStagesEachServes() throws IOException {
        OldPlanReader.PlanRead read = OldPlanReader.readPlan(resource(PLAN_28K));
        List<String> deliverables = read.deliverables();
        assertEquals(18, deliverables.size());
        assertEquals("D1 the engine split, released headless", deliverables.get(0));
        assertEquals("D12 the fifteen 28i rows", deliverables.get(deliverables.size() - 1));
        assertTrue(deliverables.stream().anyMatch(d -> d.startsWith("D17 to D22")));
        assertTrue(servedBy(read, "0").startsWith("D1 "));
        assertTrue(servedBy(read, "2b").startsWith("D1 "));
        assertTrue(servedBy(read, "12").startsWith("D3 "));
        assertTrue(servedBy(read, "13").startsWith("D6 "));
        assertTrue(servedBy(read, "13b").startsWith("D14 "));
        assertTrue(servedBy(read, "25b").startsWith("D15 "));
        assertTrue(servedBy(read, "25c").startsWith("D17 "));
        assertEquals("", servedBy(read, "-1"));
    }
}
