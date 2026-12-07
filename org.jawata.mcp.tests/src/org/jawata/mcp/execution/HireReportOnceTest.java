package org.jawata.mcp.execution;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * 28h-bugfixes K22: measured 2026-12-06, the stop report of a test manager reached the chat above its lead twice, and the own report of the lead,
 * ended together with it, never did. The stand-in hires run on threads of their own and end the way the engine ends a stopped background hire:
 * the lead closes its inbox, a registration closes, the hire tool takes the end and records the answer, and the registry lets go of what no answer
 * was kept for. The reader is the one decision {@code AcpServer#registryEvent} makes for a background hire's finished event: it takes the report
 * when its lead is the chat or no lead at or above it runs, and says it took it.
 */
class HireReportOnceTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private final List<Thread> threads = new ArrayList<>();
    private final List<Runnable> unsubscribes = new ArrayList<>();
    private final List<String> taken = new CopyOnWriteArrayList<>();

    @AfterEach
    void endTheHires() throws InterruptedException {
        unsubscribes.forEach(Runnable::run);
        for (Thread thread : threads) {
            thread.interrupt();
            thread.join(5_000);
        }
        // taken as the hire itself, whose chain ends at the chat its report is kept for
        taken.forEach(plan -> HireRegistry.shared().takeReportOf(plan, plan));
    }

    /** One stand-in background hire: it runs until it is stopped, then ends when the test lets it. */
    private final class Stand {
        final String seat;
        final String plan;
        final CountDownLatch opened = new CountDownLatch(1);
        final CountDownLatch go = new CountDownLatch(1);
        final CountDownLatch done = new CountDownLatch(1);
        final AtomicBoolean closed = new AtomicBoolean();
        volatile HireRegistry.Registration registration;
        volatile HireRegistry.Inbox inbox;
        final Thread thread;

        Stand(String seat, String plan, String leadKey, boolean lead) throws InterruptedException {
            this.seat = seat;
            this.plan = plan;
            this.thread = new Thread(() -> {
                HireRegistry.shared().nextHireIsBackground();
                registration = HireRegistry.shared().begin(seat, "k22 " + plan, "", leadKey, Optional.empty());
                HireRegistry.shared().planOpened(plan);
                if (lead) {
                    inbox = HireRegistry.shared().inboxFor(plan);
                }
                opened.countDown();
                try {
                    Thread.sleep(120_000);
                } catch (InterruptedException stopped) {
                    // stopped: the end follows when the test says so
                }
                try {
                    go.await(30, TimeUnit.SECONDS);
                    closeTheRun();
                    recordTheEnd();
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                } finally {
                    done.countDown();
                }
            }, "k22-" + plan);
            this.thread.setDaemon(true);
            threads.add(thread);
            thread.start();
            assertTrue(opened.await(10, TimeUnit.SECONDS), plan + " did not open its plan");
        }

        /** The end of the run: a lead's inbox closes, then the registration, once. */
        void closeTheRun() {
            if (closed.compareAndSet(false, true)) {
                if (inbox != null) {
                    inbox.close();
                }
                registration.close();
            }
        }

        /** What the hire tool does after the run: takes the end, records the answer the stop gave, and the registry lets go of what has none. */
        void recordTheEnd() {
            Optional<HireRegistry.Ended> end = HireRegistry.shared().takeEnded();
            ObjectNode answer = JSON.createObjectNode().put("cleanExit", false).put("error", "the hire was stopped by the engine");
            end.ifPresent(ended -> answer.put("plan", ended.planId()).put("name", ended.name()));
            HireRegistry.shared().record(seat, "k22 " + plan, answer);
            HireRegistry.shared().releaseUnrecorded("the hire's run ended before its report was kept");
        }

        void endsNow() throws InterruptedException {
            go.countDown();
            assertTrue(done.await(10, TimeUnit.SECONDS), plan + " did not end");
        }
    }

    /** Takes the reports of this chat as {@code AcpServer#registryEvent} does, and says each is taken. */
    private void aReaderOf(String chat) {
        unsubscribes.add(HireRegistry.shared().subscribe(event -> {
            if (!"finished".equals(event.kind()) || !event.background() || !chat.equals(HireRegistry.shared().rootOf(event.leadId()))) {
                return;
            }
            boolean own = chat.equals(event.leadId());
            if (own || HireRegistry.shared().runningLeadAtOrAbove(event.leadId()).isEmpty()) {
                taken.add(event.planId());
                HireRegistry.shared().markDelivered(event);
            }
        }));
    }

    @Test
    @DisplayName("K22 (a): the report of a stopped hire whose lead ends while the report is being told reaches the chat above the lead once")
    void aStoppedHiresReportIsTakenOnce() throws Exception {
        String chat = "k22a-chat";
        Stand alma = new Stand("pm", "k22a-alma", chat, true);
        Stand pavel = new Stand("test-manager", "k22a-pavel", "k22a-alma", false);
        // The lead's end falls between the report being held for it and the finish being told: its first telling is the hook, before the reader.
        AtomicBoolean ended = new AtomicBoolean();
        unsubscribes.add(HireRegistry.shared().subscribe(event -> {
            if ("finished".equals(event.kind()) && "k22a-pavel".equals(event.planId()) && ended.compareAndSet(false, true)) {
                alma.closeTheRun();
            }
        }));
        aReaderOf(chat);

        HireRegistry.shared().stopTree("k22a-alma", null);
        pavel.endsNow();
        alma.endsNow();

        assertEquals(1, Collections.frequency(taken, "k22a-pavel"),
            "the report of the stopped hire was taken " + Collections.frequency(taken, "k22a-pavel") + " times by the chat above its lead: " + taken);
    }

    @Test
    @DisplayName("K22 (b): a lead ended together with its hire leaves a report of its own that its chat takes once")
    void aLeadEndedWithItsHireLeavesItsOwnReport() throws Exception {
        String chat = "k22b-chat";
        Stand alma = new Stand("pm", "k22b-alma", chat, true);
        Stand pavel = new Stand("test-manager", "k22b-pavel", "k22b-alma", false);
        aReaderOf(chat);

        Thread.sleep(1_300);
        List<String> stopped = HireRegistry.shared().stopStalled(1);
        pavel.endsNow();
        alma.endsNow();

        assertAll(
            () -> assertTrue(stopped.stream().anyMatch(name -> name.endsWith("pm")) && stopped.stream().anyMatch(name -> name.endsWith("test-manager")),
                "CONTROL: the watchdog did not stop the lead and its hire: " + stopped),
            () -> assertEquals(1, Collections.frequency(taken, "k22b-alma"),
                "the report of the lead ended with its hire was taken " + Collections.frequency(taken, "k22b-alma") + " times: " + taken),
            () -> assertEquals(1, Collections.frequency(taken, "k22b-pavel"),
                "the report of the hire was taken " + Collections.frequency(taken, "k22b-pavel") + " times: " + taken));
    }
}
