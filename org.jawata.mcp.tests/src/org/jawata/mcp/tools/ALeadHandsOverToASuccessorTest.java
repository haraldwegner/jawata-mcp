package org.jawata.mcp.tools;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.jawata.mcp.execution.HireRegistry;
import org.jawata.mcp.models.CallerIdentity;
import org.jawata.mcp.models.ToolResponse;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * 28hb-236 (b), decision 15: a lead at its context limit hands its running hires, their reports and its plan to a successor with
 * {@code team(action=handover)}. Each test builds the team the way the hire path does (registered hires on threads of their own, the leads'
 * inboxes open) and calls the tool as the lead's hirer.
 */
class ALeadHandsOverToASuccessorTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    /** A hire of this seat under this key, its plan open, held until {@code end}; a background hire reports into its lead's inbox. */
    private static Thread holdAHire(String seat, String key, String plan, boolean background, CountDownLatch end) throws InterruptedException {
        CountDownLatch registered = new CountDownLatch(1);
        Thread thread = new Thread(() -> {
            if (background) {
                HireRegistry.shared().nextHireIsBackground();
            }
            try (HireRegistry.Registration hire = HireRegistry.shared().begin(seat, "a236b " + plan, "", key, Optional.empty())) {
                HireRegistry.shared().planOpened(plan);
                registered.countDown();
                end.await();
            } catch (InterruptedException ended) {
                Thread.currentThread().interrupt();
            }
        });
        thread.setDaemon(true);
        thread.start();
        assertTrue(registered.await(5, TimeUnit.SECONDS), plan + " did not register");
        return thread;
    }

    private static ObjectNode finishedAnswer(String plan) {
        return JSON.createObjectNode().put("plan", plan).put("cleanExit", true).put("answer", "done " + plan);
    }

    private static ToolResponse handOver(String caller, String lead, String successor) {
        ObjectNode call = JSON.createObjectNode().put("action", "handover");
        if (lead != null) {
            call.put("hireId", lead);
        }
        if (successor != null) {
            call.put("successorHireId", successor);
        }
        return CallerIdentity.supplied(caller).speaking(() -> new TeamTool().execute(call));
    }

    @Test
    @DisplayName("28hb-236 (b): after the hand-over the lead's running hires are the successor's, a report waiting in the lead's inbox moves once, a report sent later arrives at the successor, and the answer names them")
    @SuppressWarnings("unchecked")
    void theRunningHiresTheirReportsAndThePlanGoToTheSuccessor() throws Exception {
        HireRegistry hires = HireRegistry.shared();
        CountDownLatch end = new CountDownLatch(1);
        CountDownLatch endsFirst = new CountDownLatch(1);
        java.util.List<Thread> threads = new java.util.ArrayList<>();
        try {
            threads.add(holdAHire("pm", "b236-main", "b236-lead", false, end));
            threads.add(holdAHire("pm", "b236-main", "b236-succ", false, end));
            try (HireRegistry.Inbox oldInbox = hires.inboxFor("b236-lead"); HireRegistry.Inbox newInbox = hires.inboxFor("b236-succ")) {
                Thread ending = holdAHire("developer", "b236-lead", "b236-h0", true, endsFirst);
                threads.add(holdAHire("developer", "b236-lead", "b236-h1", true, end));
                threads.add(holdAHire("developer", "b236-lead", "b236-h2", true, end));
                endsFirst.countDown();
                ending.join(5_000);
                hires.record("developer", "a236b b236-h0", finishedAnswer("b236-h0"));
                String h1 = hires.labelOf("b236-h1");
                String h2 = hires.labelOf("b236-h2");

                ToolResponse handed = handOver("b236-main", "b236-lead", "b236-succ");
                Map<String, Object> data = handed.isSuccess() ? (Map<String, Object>) handed.getData() : Map.of();
                List<String> leadNamesAfter = hires.runningNamesFor("b236-lead");
                List<String> successorNamesAfter = hires.runningNamesFor("b236-succ");
                List<HireRegistry.Event> inSuccessorsInbox = newInbox.await(100);
                boolean oldHeldAReport = !oldInbox.isEmpty();
                // the report H1 sends afterwards arrives in the successor's inbox and not in the old lead's
                hires.record("developer", "a236b b236-h1", finishedAnswer("b236-h1"));
                List<HireRegistry.Event> afterTheLaterReport = newInbox.await(1_000);
                boolean oldInboxGotAReport = oldHeldAReport || !oldInbox.isEmpty();
                List<String> heldBySuccessor = hires.plansHeldBy("b236-succ");
                String shown = String.valueOf(data);
                assertAll(
                    () -> assertTrue(handed.isSuccess(), "the hand-over was refused: " + handed.getError()),
                    () -> assertEquals(List.of(h1, h2), successorNamesAfter, "the successor does not run H1 and H2: " + successorNamesAfter),
                    () -> assertEquals(List.of(), leadNamesAfter, "the old lead still runs hires: " + leadNamesAfter),
                    () -> assertEquals(List.of("b236-h0"), inSuccessorsInbox.stream().map(HireRegistry.Event::planId).toList(),
                        "H0's report is not in the successor's inbox, once: " + inSuccessorsInbox),
                    () -> assertEquals(List.of("b236-h1"), afterTheLaterReport.stream().map(HireRegistry.Event::planId).toList(),
                        "H1's later report did not arrive at the successor: " + afterTheLaterReport),
                    () -> assertFalse(oldInboxGotAReport, "a report stayed with or came to the old lead's inbox"),
                    () -> assertEquals(List.of("b236-lead"), heldBySuccessor, "the successor does not hold the old lead's plan"),
                    () -> assertTrue(shown.contains("b236-h1") && shown.contains("b236-h2") && shown.contains("b236-h0"),
                        "the answer does not name H1, H2 and H0's report: " + shown),
                    () -> assertTrue(shown.contains(h1) && shown.contains(h2), "the answer does not name the hires: " + shown));
            }
        } finally {
            end.countDown();
            endsFirst.countDown();
            for (Thread thread : threads) {
                thread.join(5_000);
            }
            // a background hire stays registered as running until its report is recorded, even after its thread ended: H2 never reports in the
            // test above, so it is recorded here, or it stays in the shared registry and every later test that counts running hires fails
            hires.record("developer", "a236b b236-h2", finishedAnswer("b236-h2"));
        }
    }

    @Test
    @DisplayName("28hb-236 (b): a hand-over to a successor that has ended is refused with the cause, and the lead keeps its hires")
    void aHandOverToAnEndedSuccessorIsRefusedAndMovesNothing() throws Exception {
        HireRegistry hires = HireRegistry.shared();
        CountDownLatch end = new CountDownLatch(1);
        CountDownLatch succEnds = new CountDownLatch(1);
        java.util.List<Thread> threads = new java.util.ArrayList<>();
        try {
            threads.add(holdAHire("pm", "b236e-main", "b236e-lead", false, end));
            Thread succ = holdAHire("pm", "b236e-main", "b236e-succ", false, succEnds);
            threads.add(holdAHire("developer", "b236e-lead", "b236e-h1", false, end));
            try (HireRegistry.Inbox oldInbox = hires.inboxFor("b236e-lead")) {
                succEnds.countDown();
                succ.join(5_000);
                ToolResponse refused = handOver("b236e-main", "b236e-lead", "b236e-succ");
                List<String> kept = hires.runningWithPlansFor("b236e-lead");
                assertAll(
                    () -> assertFalse(refused.isSuccess(), "a hand-over to an ended successor was answered"),
                    () -> assertTrue(String.valueOf(refused.getError()).contains("b236e-succ") && String.valueOf(refused.getError()).contains("ended"),
                        "the refusal does not name the cause: " + refused.getError()),
                    () -> assertEquals(1, kept.size(), "the lead lost its hire: " + kept));
            }
        } finally {
            end.countDown();
            succEnds.countDown();
            for (Thread thread : threads) {
                thread.join(5_000);
            }
        }
    }

    @Test
    @DisplayName("28hb-236 (b): a hand-over that names one lead twice is refused with the cause; a successor of another seat, and a lead that is not the caller's, are refused too")
    void aLeadNamedTwiceAnotherSeatAndAStrangersLeadAreRefused() throws Exception {
        HireRegistry hires = HireRegistry.shared();
        CountDownLatch end = new CountDownLatch(1);
        java.util.List<Thread> threads = new java.util.ArrayList<>();
        try {
            threads.add(holdAHire("pm", "b236r-main", "b236r-lead", false, end));
            threads.add(holdAHire("chief-engineer", "b236r-main", "b236r-other", false, end));
            threads.add(holdAHire("pm", "b236r-main", "b236r-succ", false, end));
            threads.add(holdAHire("developer", "b236r-lead", "b236r-h1", false, end));
            try (HireRegistry.Inbox a = hires.inboxFor("b236r-lead"); HireRegistry.Inbox b = hires.inboxFor("b236r-other");
                HireRegistry.Inbox c = hires.inboxFor("b236r-succ")) {
                ToolResponse twice = handOver("b236r-main", "b236r-lead", "b236r-lead");
                ToolResponse otherSeat = handOver("b236r-main", "b236r-lead", "b236r-other");
                ToolResponse stranger = handOver("b236r-stranger", "b236r-lead", "b236r-succ");
                ToolResponse noSuccessor = handOver("b236r-main", "b236r-lead", null);
                List<String> kept = hires.runningNamesFor("b236r-lead");
                assertAll(
                    () -> assertFalse(twice.isSuccess(), "one lead named twice was answered"),
                    () -> assertTrue(String.valueOf(twice.getError()).contains("same"), "no cause: " + twice.getError()),
                    () -> assertFalse(otherSeat.isSuccess(), "a successor of another seat was accepted"),
                    () -> assertTrue(String.valueOf(otherSeat.getError()).contains("seat"), "no cause: " + otherSeat.getError()),
                    () -> assertFalse(stranger.isSuccess(), "a caller that is not above the lead handed it over"),
                    () -> assertTrue(String.valueOf(stranger.getError()).contains("b236r-lead"), "no cause: " + stranger.getError()),
                    () -> assertFalse(noSuccessor.isSuccess(), "a hand-over with no successor was answered"),
                    () -> assertTrue(String.valueOf(noSuccessor.getError()).contains("successorHireId"), "no cause: " + noSuccessor.getError()),
                    () -> assertEquals(1, kept.size(), "a refusal moved the lead's hire: " + kept));
            }
        } finally {
            end.countDown();
            for (Thread thread : threads) {
                thread.join(5_000);
            }
        }
    }
}
