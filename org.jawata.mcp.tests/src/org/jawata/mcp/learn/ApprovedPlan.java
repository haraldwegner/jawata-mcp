package org.jawata.mcp.learn;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.jawata.mcp.learn.ProjectRecord.DocumentStep;
import org.jawata.mcp.learn.ProjectRecord.DocumentStepState;
import org.jawata.mcp.learn.ProjectRecord.Sprint;

/**
 * Test support: the approved plan a run asks for before it builds a marked stage. Since 28i R1.1 (B2 cut, step E3) nothing is implemented
 * without a plan, so a test whose subject is the run, a pause or the turn boundary gives its sprint a plan with this, in one line.
 */
public final class ApprovedPlan {

    private ApprovedPlan() {
    }

    /**
     * Writes a plan document for {@code sprint} into {@code folder} and holds it as approved, so that the sprint's plan holds its stages. It goes
     * past the plan's audit lock on purpose: the tests that call it are not about the approval, which has tests of its own.
     *
     * @param sprint the sprint that gets the plan
     * @param folder the test's own folder, which the test removes
     */
    public static void heldBy(Sprint sprint, Path folder) {
        try {
            Path plan = Files.createDirectories(folder).resolve(sprint.name() + "-plan.md");
            Files.writeString(plan, "the plan of " + sprint.name());
            sprint.setDocumentStep(DocumentStep.PLAN, plan.toString(), DocumentStepState.DONE);
        } catch (IOException unwritable) {
            throw new UncheckedIOException(unwritable);
        }
    }
}
