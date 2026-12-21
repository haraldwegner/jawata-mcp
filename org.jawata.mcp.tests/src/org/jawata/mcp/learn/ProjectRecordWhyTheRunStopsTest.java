package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.jawata.mcp.agent.Channel;
import org.jawata.mcp.learn.ProjectRecord.DocumentStep;
import org.jawata.mcp.learn.ProjectRecord.DocumentStepState;
import org.jawata.mcp.learn.ProjectRecord.Sprint;
import org.jawata.mcp.learn.ReleaseOrder.How;
import org.jawata.mcp.learn.ReleaseOrder.State;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 28i R1.1 E9 (D7): the run stops at every step that is his, and the record says which: a release that is not let past, a sign-off, an
 * approval; a release that was published after the run began holds it until his Run or "go on".
 */
class ProjectRecordWhyTheRunStopsTest {

    private static final Instant START = Instant.parse("2026-12-12T09:00:00Z");

    private static final String RELEASE = "28j S waits for your release";

    private static final String PUBLISHED = "28j S is published; it waits for your Run or go on";

    @TempDir
    Path scratch;

    /** A clock the test sets, so a release can be used after the run began. */
    private static final class SetClock extends Clock {

        private Instant now;

        SetClock(Instant now) {
            this.now = now;
        }

        void at(Instant instant) {
            now = instant;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    private static ProjectRecord recordOn(Clock clock) {
        PlanLedger ledger = new PlanLedger();
        return new ProjectRecord(ledger, ledger.getPlanRecordFile(), clock);
    }

    /** Sprint 28j: stage S gets a release and is not marked; stage T comes after it, is marked and has no plans, so it has work. */
    private static Sprint aReleaseBeforeMarkedWork(ProjectRecord record) {
        Sprint sprint = record.addSprint("28j");
        sprint.addStage("S", "", "S", "from the plan", "", true, "the person sees the page");
        sprint.addStage("T", "S", "T", "from the plan", "", false, "");
        sprint.mark(Channel.HOST, "T");
        return sprint;
    }

    private String document(String name) throws IOException {
        Path file = scratch.resolve(name);
        Files.writeString(file, "the text of " + name);
        return file.toString();
    }

    @Test
    @DisplayName("an open release order on a release stage before a marked stage with work stops the run at that release")
    void anOpenOrderStopsTheRun() {
        SetClock clock = new SetClock(START);
        ProjectRecord record = recordOn(clock);
        ApprovedPlan.heldBy(aReleaseBeforeMarkedWork(record), scratch);
        record.openReleaseOrder(Channel.HOST, "", How.TYPED_WORD, clock.instant());

        assertEquals(Optional.of(RELEASE), record.whyTheRunStops(new Run(clock)));
    }

    @Test
    @DisplayName("a release stage with no order at all stops the run at that release")
    void noOrderStopsTheRun() {
        SetClock clock = new SetClock(START);
        ProjectRecord record = recordOn(clock);
        ApprovedPlan.heldBy(aReleaseBeforeMarkedWork(record), scratch);

        assertEquals(Optional.of(RELEASE), record.whyTheRunStops(new Run(clock)));
    }

    @Test
    @DisplayName("an ended release order stops the run at that release")
    void anEndedOrderStopsTheRun() {
        SetClock clock = new SetClock(START);
        ProjectRecord record = recordOn(clock);
        ApprovedPlan.heldBy(aReleaseBeforeMarkedWork(record), scratch);
        record.openReleaseOrder(Channel.HOST, "", How.TYPED_WORD, clock.instant());
        record.endReleaseOrder("a gate was red");

        assertEquals(Optional.of(RELEASE), record.whyTheRunStops(new Run(clock)));
    }

    @Test
    @DisplayName("a release used after the run began stops it until the person's Run or go on")
    void aReleaseUsedAfterTheRunBeganStopsIt() {
        SetClock clock = new SetClock(START);
        ProjectRecord record = recordOn(clock);
        ApprovedPlan.heldBy(aReleaseBeforeMarkedWork(record), scratch);
        Run run = new Run(clock);
        clock.at(START.plusSeconds(60));
        record.openReleaseOrder(Channel.HOST, "", How.TYPED_WORD, clock.instant());
        record.useReleaseOrder();

        assertEquals(Optional.of(PUBLISHED), record.whyTheRunStops(run));
    }

    @Test
    @DisplayName("the same run resumed after the release was used goes on")
    void theRunResumedAfterTheUseGoesOn() {
        SetClock clock = new SetClock(START);
        ProjectRecord record = recordOn(clock);
        ApprovedPlan.heldBy(aReleaseBeforeMarkedWork(record), scratch);
        Run run = new Run(clock);
        clock.at(START.plusSeconds(60));
        record.openReleaseOrder(Channel.HOST, "", How.TYPED_WORD, clock.instant());
        record.useReleaseOrder();
        clock.at(START.plusSeconds(120));

        run.resume();

        assertEquals(Optional.empty(), record.whyTheRunStops(run));
    }

    @Test
    @DisplayName("a used release order with no use instant, as a record saved before the instant was kept holds it, lets the run past")
    void aUsedOrderWithNoUseInstantLetsTheRunPast() {
        SetClock clock = new SetClock(START);
        ProjectRecord record = recordOn(clock);
        ApprovedPlan.heldBy(aReleaseBeforeMarkedWork(record), scratch);
        record.restoreGivenOrders(List.of(new ReleaseOrder("28j", "S", "4.6.40", START.minusSeconds(3600), How.TYPED_WORD, State.USED, "",
            List.of(), Map.of(), null)));

        assertEquals(Optional.empty(), record.whyTheRunStops(new Run(clock)));
    }

    @Test
    @DisplayName("a marked stage with work in a sprint whose spec waits for his sign-off stops the run with that sentence")
    void aPendingSignOffStopsTheRun() throws IOException {
        SetClock clock = new SetClock(START);
        ProjectRecord record = recordOn(clock);
        Sprint sprint = record.addSprint("28j");
        sprint.addStage("T", "", "T", "from the plan", "", false, "");
        sprint.mark(Channel.HOST, "T");
        sprint.setDocumentStep(DocumentStep.SPEC, document("spec.md"), DocumentStepState.NOT_STARTED);
        sprint.setDocumentStep(DocumentStep.PLAN, document("plan.md"), DocumentStepState.NOT_STARTED);
        AuditFixtures.signOffRawSpec(sprint);

        assertEquals(Optional.of("the spec of 28j waits for your sign-off"), record.whyTheRunStops(new Run(clock)));
    }

    @Test
    @DisplayName("a marked stage with work in a sprint whose spec is signed and whose plan waits for his approval stops the run with that sentence")
    void aPendingApprovalStopsTheRun() throws IOException {
        SetClock clock = new SetClock(START);
        ProjectRecord record = recordOn(clock);
        Sprint sprint = record.addSprint("28j");
        sprint.addStage("T", "", "T", "from the plan", "", false, "");
        sprint.mark(Channel.HOST, "T");
        sprint.setDocumentStep(DocumentStep.SPEC, document("spec.md"), DocumentStepState.NOT_STARTED);
        sprint.setDocumentStep(DocumentStep.PLAN, document("plan.md"), DocumentStepState.NOT_STARTED);
        AuditFixtures.signOffRawSpec(sprint);
        record.signOff(Channel.HOST, "28j", DocumentStep.SPEC);
        AuditFixtures.signOffSpecPlan(sprint);

        assertEquals(Optional.of("the plan of 28j waits for your approval"), record.whyTheRunStops(new Run(clock)));
    }

    @Test
    @DisplayName("after his sign-off of the spec and his approval of the plan the run goes on")
    void afterTheSignOffAndTheApprovalTheRunGoesOn() throws IOException {
        SetClock clock = new SetClock(START);
        ProjectRecord record = recordOn(clock);
        Sprint sprint = record.addSprint("28j");
        sprint.addStage("T", "", "T", "from the plan", "", false, "");
        sprint.mark(Channel.HOST, "T");
        sprint.setDocumentStep(DocumentStep.SPEC, document("spec.md"), DocumentStepState.NOT_STARTED);
        sprint.setDocumentStep(DocumentStep.PLAN, document("plan.md"), DocumentStepState.NOT_STARTED);
        AuditFixtures.signOffRawSpec(sprint);
        record.signOff(Channel.HOST, "28j", DocumentStep.SPEC);
        AuditFixtures.signOffSpecPlan(sprint);
        record.approvePlan(Channel.HOST, "28j", "");

        assertEquals(Optional.empty(), record.whyTheRunStops(new Run(clock)));
    }

    @Test
    @DisplayName("P3 (8), and 28i R1.1 E3: a sprint made with its folder whose documents are still the template waits for nothing of his; the run stops because no plan holds the stage yet")
    void aTemplateSpecAsksNothingOfHimAndATemplatePlanStopsTheRun() {
        SetClock clock = new SetClock(START);
        ProjectRecord record = recordOn(clock);
        Sprint sprint = record.addSprint("28j", scratch, null);
        sprint.addStage("T", "", "T", "from the plan", "", false, "");
        sprint.mark(Channel.HOST, "T");

        assertEquals(List.of(Optional.empty(), Optional.of("28j T has no plan yet")), List.of(sprint.waitsForHim(), record.whyTheRunStops(new Run(clock))));
    }

    @Test
    @DisplayName("P3 (9), and 28i R1.1 E3: after his sign-off of the edited spec the spec step reads DONE, and the run then stops because the plan is still the template")
    void afterTheSignOffOfTheEditedSpecTheRunStopsForThePlan() throws IOException {
        SetClock clock = new SetClock(START);
        ProjectRecord record = recordOn(clock);
        Sprint sprint = record.addSprint("28j", scratch, null);
        sprint.addStage("T", "", "T", "from the plan", "", false, "");
        sprint.mark(Channel.HOST, "T");
        Files.writeString(Path.of(sprint.documents().spec()), "# Sprint 28j - spec\nwhat the sprint builds\n");
        AuditFixtures.signOffRawSpec(sprint);
        Optional<String> before = record.whyTheRunStops(new Run(clock));

        AuditFixtures.signOffRawSpec(sprint);
        boolean applied = record.signOff(Channel.HOST, "28j", DocumentStep.SPEC).applied();

        assertEquals(List.of(Optional.of("the spec of 28j waits for your sign-off"), true, DocumentStepState.DONE, Optional.of("28j T has no plan yet")),
            List.of(before, applied, sprint.documentStep(DocumentStep.SPEC).state(), record.whyTheRunStops(new Run(clock))));
    }

    @Test
    @DisplayName("a paused run answers that the run is paused")
    void aPausedRunSaysSo() {
        SetClock clock = new SetClock(START);
        ProjectRecord record = recordOn(clock);
        Sprint sprint = record.addSprint("28j");
        sprint.addStage("T", "", "T", "from the plan", "", false, "");
        sprint.mark(Channel.HOST, "T");
        Run run = new Run(clock);
        run.pause();

        assertEquals(Optional.of("the run is paused"), record.whyTheRunStops(run));
    }

    @Test
    @DisplayName("no run at all answers that no run is started")
    void noRunSaysSo() {
        ProjectRecord record = recordOn(new SetClock(START));
        Sprint sprint = record.addSprint("28j");
        sprint.addStage("T", "", "T", "from the plan", "", false, "");
        sprint.mark(Channel.HOST, "T");

        assertEquals(Optional.of("no run is started"), record.whyTheRunStops(null));
    }

    @Test
    @DisplayName("a record with no marked stage that has work gives a reason, and one with a marked stage with work and nothing in its way gives none")
    void theReasonWhenNoMarkedWorkIsLeftAndNoneWhenWorkWaits() {
        SetClock clock = new SetClock(START);
        ProjectRecord unmarked = recordOn(clock);
        unmarked.addSprint("28j").addStage("T", "", "T", "from the plan", "", false, "");
        ProjectRecord marked = recordOn(clock);
        Sprint sprint = marked.addSprint("28j");
        sprint.addStage("T", "", "T", "from the plan", "", false, "");
        sprint.mark(Channel.HOST, "T");
        ApprovedPlan.heldBy(sprint, scratch);

        assertEquals(List.of(Optional.of("no marked stage has work left"), Optional.empty()),
            List.of(unmarked.whyTheRunStops(new Run(clock)), marked.whyTheRunStops(new Run(clock))));
    }
}
