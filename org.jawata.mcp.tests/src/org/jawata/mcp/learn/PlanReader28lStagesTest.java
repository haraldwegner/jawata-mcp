package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;

/** The plan reader over the committed copy of sprint 28l: its 36 stages, checkpoints and releases, and the 7 headings it counts. */
class PlanReader28lStagesTest {

    private static final String PLAN_28L = "/test-resources/plans/sprint-28l-theia-plan.md";

    private static String plan(String path) throws IOException {
        try (InputStream in = PlanReader28lStagesTest.class.getResourceAsStream(path)) {
            assertNotNull(in, "the copy of the plan is on the test classpath: " + path);
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    @Test
    void theCommittedPlanGivesItsThirtySixStagesInOrderWithTheirKindsAndSevenCountedHeadings() throws IOException {
        OldPlanReader.PlanRead read = OldPlanReader.readPlan(plan(PLAN_28L));
        List<String> expected = List.of(
                "S0:stage", "S0b:stage", "C1:checkpoint", "S1:stage", "S2:stage", "S3:stage", "C2:checkpoint",
                "S4:stage", "S5:stage", "S6:stage", "C3:checkpoint", "S7:stage", "S7a:stage", "S8:stage", "C4:checkpoint",
                "REL-A:release", "S9a:stage", "S9b:stage", "S9c:stage", "S9d:stage", "S10:stage", "S10b:stage", "S10c:stage",
                "S10p:stage", "C5:checkpoint", "S11:stage", "S11b:stage", "S12:stage", "S12b:stage", "S13:stage",
                "REL-A2:release", "C6:checkpoint", "REL-B:release", "DOG:stage", "AUD:stage", "CLOSE:stage");
        List<String> actual = read.stages().stream().map(s -> s.id() + ":" + s.kind()).toList();
        assertEquals(expected, actual);
        assertEquals(7, read.otherHeadings());
    }
}
