package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;

/** The plan reader over the committed copy of sprint 28k: its 51 stages in document order, and the 20 headings it counts. */
class PlanReader28kStagesTest {

    private static final String PLAN_28K = "/test-resources/plans/sprint-28k-eclipse-plan.md";

    private static String plan(String path) throws IOException {
        try (InputStream in = PlanReader28kStagesTest.class.getResourceAsStream(path)) {
            assertNotNull(in, "the copy of the plan is on the test classpath: " + path);
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    @Test
    void theCommittedPlanGivesItsFiftyOneStagesAllOfKindStageAndTwentyCountedHeadings() throws IOException {
        OldPlanReader.PlanRead read = OldPlanReader.readPlan(plan(PLAN_28K));
        List<OldPlanReader.PlanStage> stages = read.stages();
        assertEquals(51, stages.size());
        assertTrue(stages.stream().allMatch(s -> s.kind().equals("stage")));
        List<String> ids = stages.stream().map(OldPlanReader.PlanStage::id).toList();
        assertEquals(List.of("-1", "0", "1", "2", "2b", "3"), ids.subList(0, 6));
        assertEquals(List.of("26c", "27"), ids.subList(ids.size() - 2, ids.size()));
        assertTrue(ids.contains("26b"));
        assertTrue(ids.contains("25b"));
        assertEquals(20, read.otherHeadings());
    }
}
