package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;

import org.jawata.mcp.learn.ReleaseOrder.How;
import org.junit.jupiter.api.Test;

/** The words the seat is told for each kind of order name the Jawata Sprint Dashboard, and never the Project Manager or the Sprint Manager. */
class SeatTextNamesTheDashboardTest {

    private static final Instant GIVEN = Instant.parse("2026-12-10T10:00:00Z");

    /** One order of each kind: the release built as a release order, every other kind as a waiting order. */
    private static Order orderOf(Order.Kind kind) {
        if (kind == Order.Kind.RELEASE) {
            return Order.ofRelease("o-" + kind, new ReleaseOrder("4.6.36", GIVEN, How.VIEW, ReleaseOrder.State.OPEN));
        }
        return Order.waiting("o-" + kind, kind, "", How.VIEW, GIVEN);
    }

    @Test
    void theHandOnTextOfEveryKindNamesTheJawataSprintDashboardAndNoOtherName() {
        for (Order.Kind kind : Order.Kind.values()) {
            String text = orderOf(kind).handOnText();
            assertTrue(text.contains("Jawata Sprint Dashboard"), kind + " names the Jawata Sprint Dashboard: " + text);
            assertFalse(text.contains("Project Manager"), kind + " does not say Project Manager: " + text);
            assertFalse(text.contains("Sprint Manager"), kind + " does not say Sprint Manager: " + text);
        }
    }

    @Test
    void aReleaseOrderIsGivenWithReleaseInTheDashboardAndEveryOtherKindInTheDashboard() {
        String release = orderOf(Order.Kind.RELEASE).handOnText();
        assertTrue(release.contains(", given by him with Release… in the Jawata Sprint Dashboard:\n"), release);
        for (Order.Kind kind : Order.Kind.values()) {
            if (kind == Order.Kind.RELEASE) {
                continue;
            }
            String text = orderOf(kind).handOnText();
            assertTrue(text.contains(", given by him in the Jawata Sprint Dashboard:\n"), kind + " is given in the Jawata Sprint Dashboard: " + text);
        }
    }

    @Test
    void theWordsOfEveryKindNameNeitherTheProjectManagerNorTheSprintManager() {
        for (Order.Kind kind : Order.Kind.values()) {
            String words = kind.words("");
            assertFalse(words.contains("Project Manager"), kind + " words do not say Project Manager: " + words);
            assertFalse(words.contains("Sprint Manager"), kind + " words do not say Sprint Manager: " + words);
        }
    }
}
