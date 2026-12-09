package org.jawata.mcp.execution;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 28h-bugfixes row 28hb-156 (Q8): a lead's report named the first hire of a step after a re-hire had replaced it. A re-hire is a hire whose answer
 * carries {@code fixes}, the plan id of the hire it corrects; the hire list of a report names the hire that held the step at its end.
 */
class HireReportRehiredStepTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static HireRegistry.Event hired(String name, String planId, String answerJson) throws Exception {
        return new HireRegistry.Event("finished", planId, name, "developer", "brief", "plan-ce", JSON.readTree(answerJson));
    }

    private static final String FAILED = "{\"cleanExit\":false,\"answer\":\"gave up\",\"stoppedBy\":\"the user\"}";
    private static final String DONE_FIXING_JAMES = "{\"cleanExit\":true,\"answer\":\"done\",\"fixes\":\"plan-james\"}";
    private static final String DONE_FIXING_VIKTOR = "{\"cleanExit\":true,\"answer\":\"done\",\"fixes\":\"plan-viktor\"}";

    @Test
    @DisplayName("28hb-156 (1): a step re-hired once is named by the re-hire, not by the first hire")
    void aReHireIsTheHireOfTheStep() throws Exception {
        String report = HireReport.ofAll(List.of(hired("James", "plan-james", FAILED), hired("Viktor", "plan-viktor", DONE_FIXING_JAMES)), List.of());

        assertAll(
            () -> assertTrue(report.contains("Hire: Viktor · developer (plan-viktor)"), report),
            () -> assertFalse(report.contains("James"), "the first hire is named as the hire of the step: " + report));
    }

    @Test
    @DisplayName("28hb-156 (2): a step with one hire, never re-hired, is named as before")
    void aStepNeverReHiredIsNamedByItsHire() throws Exception {
        String report = HireReport.ofAll(List.of(hired("James", "plan-james", FAILED)), List.of());

        assertTrue(report.contains("Hire: James · developer (plan-james)"), report);
    }

    @Test
    @DisplayName("28hb-156 (3): a step re-hired twice is named by the third hire")
    void aStepReHiredTwiceIsNamedByTheThirdHire() throws Exception {
        String report = HireReport.ofAll(List.of(hired("James", "plan-james", FAILED), hired("Viktor", "plan-viktor", DONE_FIXING_JAMES),
            hired("Marta", "plan-marta", DONE_FIXING_VIKTOR)), List.of());

        assertAll(
            () -> assertTrue(report.contains("Hire: Marta · developer (plan-marta)"), report),
            () -> assertFalse(report.contains("Viktor"), "the second hire is named as the hire of the step: " + report),
            () -> assertFalse(report.contains("James"), "the first hire is named as the hire of the step: " + report));
    }
}
