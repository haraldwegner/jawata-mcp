package org.jawata.mcp.execution;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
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
}
