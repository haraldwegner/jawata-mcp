package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import org.junit.jupiter.api.Test;

/** The plan reader's fence and level rules: a stage heading in a fenced block is neither read nor counted; a deeper or repeated one is counted. */
class PlanReaderFencedAndLevelTest {

    @Test
    void aFencedStageHeadingIsIgnoredAndADeepOrRepeatedOneIsCountedAndTheFirstLevelTwoOrThreeOneIsTheStage() {
        String text = "# Title\n\n```\n### Stage 1 \u2014 in code\n```\n\n### Stage 2 \u2014 first\n\n#### Stage 9 \u2014 deep\n\n### Stage 2 \u2014 again\n";
        OldPlanReader.PlanRead read = OldPlanReader.readPlan(text);
        List<String> ids = read.stages().stream().map(OldPlanReader.PlanStage::id).toList();
        assertEquals(List.of("2"), ids);
        assertEquals("first", read.stages().get(0).title());
        assertEquals("stage", read.stages().get(0).kind());
        assertEquals(2, read.otherHeadings());
    }
}
