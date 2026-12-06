package org.jawata.mcp.execution;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * Sprint 28h-bugfixes, row 28hb-60: a lead's take-back must not touch files written by hires of another lead. This pins that
 * {@link HireRegistry#runningOutside} lists the running hires with a plan id that are not in the given lead's tree.
 */
class HireRegistryRunningOutsideTest {

    private final List<HireRegistry.Registration> opened = new ArrayList<>();

    /** Begins a hire under the lead and opens its plan on the same thread, as a hire does; the thread then ends. */
    private String hireUnder(String lead, String planId) throws Exception {
        CompletableFuture<HireRegistry.Registration> done = new CompletableFuture<>();
        Thread thread = new Thread(() -> {
            try {
                HireRegistry.Registration registration = HireRegistry.shared()
                    .begin("developer", "brief-" + lead, "testing", lead, Optional.empty());
                HireRegistry.shared().planOpened(planId);
                done.complete(registration);
            } catch (Throwable failure) {
                done.completeExceptionally(failure);
            }
        });
        thread.start();
        opened.add(done.get(10, TimeUnit.SECONDS));
        return planId;
    }

    @AfterEach
    void closeEveryHire() {
        for (HireRegistry.Registration registration : opened) {
            registration.close();
        }
        opened.clear();
    }

    @Test
    void aHireOfAnotherLeadIsListed() throws Exception {
        hireUnder("z60-L1", "z60-H1");
        hireUnder("z60-L2", "z60-H2");

        List<String> outside = HireRegistry.shared().runningOutside("z60-L1");

        assertTrue(outside.contains("z60-H2"), "a hire of another lead is not listed: " + outside);
        assertFalse(outside.contains("z60-H1"), "a hire of the lead itself is listed: " + outside);
    }

    @Test
    void theLeadsOwnHireIsNotListed() throws Exception {
        hireUnder("z60-L1", "z60-H1");

        List<String> outside = HireRegistry.shared().runningOutside("z60-L1");

        assertFalse(outside.contains("z60-H1"), "the lead's own hire is listed: " + outside);
        assertFalse(outside.contains("z60-L1"), "the lead itself is listed: " + outside);
        assertFalse(outside.stream().anyMatch(id -> id.startsWith("z60-")), "a z60 hire is listed: " + outside);
    }

    @Test
    void aHireThatEndedIsNoLongerListed() throws Exception {
        hireUnder("z60-L1", "z60-H1");
        hireUnder("z60-L2", "z60-H2");
        HireRegistry.Registration ended = opened.get(1);

        ended.close();
        List<String> outside = HireRegistry.shared().runningOutside("z60-L1");

        assertFalse(outside.contains("z60-H2"), "a hire that ended is still listed: " + outside);
    }
}
