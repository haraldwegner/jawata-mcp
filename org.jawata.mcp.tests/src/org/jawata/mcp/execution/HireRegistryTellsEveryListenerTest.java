package org.jawata.mcp.execution;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 28h-bugfixes 2b_0 S3, candidate (ii) of open list #18 (ledger 28hb-71): the registry tells each hire's events to every listener in turn
 * (the chat that draws the cards and takes the reports, the stall watch, the run journal). A listener that throws must not keep the event
 * from the listeners after it, nor fail the hire whose event it was: a report of a pm that one listener dropped would reach the chat late or
 * never.
 */
class HireRegistryTellsEveryListenerTest {

    @Test
    @DisplayName("a listener that throws: the listeners after it still hear the event, and the hire's own call does not fail")
    void aListenerThatThrowsDoesNotKeepTheEventFromTheOthers() {
        HireRegistry hires = HireRegistry.shared();
        List<String> heard = new CopyOnWriteArrayList<>();
        Runnable failing = hires.subscribe(event -> {
            throw new IllegalStateException("a listener that fails");
        });
        Runnable listening = hires.subscribe(event -> heard.add(event.kind() + ":" + event.planId()));
        try (HireRegistry.Registration running = hires.begin("developer", "tell isolation", "", "tell-isolation-lead", Optional.empty())) {
            assertDoesNotThrow(() -> hires.planOpened("tell-isolation-plan"), "a listener's failure failed the hire whose event it was");
        } finally {
            failing.run();
            listening.run();
        }
        assertTrue(heard.contains("started:tell-isolation-plan"),
            "the listener after the failing one did not hear the hire start; it heard " + heard);
    }

    @Test
    @DisplayName("28hb-122: the chat a hire traces back to answers for that hire's plan once it has ended; not while it runs, and no other chat ever")
    void theChatAnswersForThePlanOfItsHireOnceItHasEnded() throws Exception {
        HireRegistry hires = HireRegistry.shared();
        // each chat's brain key speaks for its chat session, as the chat registers it when its brain starts
        hires.speaksFor("principal-122-chat", "session-122-chat");
        hires.speaksFor("principal-122-other", "session-122-other");
        java.util.concurrent.CountDownLatch end = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.CountDownLatch registered = new java.util.concurrent.CountDownLatch(1);
        Thread pm = new Thread(() -> {
            try (HireRegistry.Registration running = hires.begin("pm", "ended owner", "", "principal-122-chat", Optional.empty())) {
                hires.planOpened("plan-122-pm");
                registered.countDown();
                end.await(10, java.util.concurrent.TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        pm.start();
        assertTrue(registered.await(10, java.util.concurrent.TimeUnit.SECONDS), "the pm did not register");
        boolean whileItRuns = hires.answersForEndedHire("principal-122-chat", "plan-122-pm");
        end.countDown();
        pm.join(10_000);

        assertAll(
            () -> assertFalse(whileItRuns, "the chat answered for a plan whose pm still runs"),
            () -> assertTrue(hires.answersForEndedHire("principal-122-chat", "plan-122-pm"), "the chat does not answer for its ended pm's plan"),
            () -> assertFalse(hires.answersForEndedHire("principal-122-other", "plan-122-pm"), "CONTROL: another chat answers for it"));
    }
}
