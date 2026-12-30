package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;

import org.jawata.mcp.learn.ReleaseOrder.How;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * R1.2-4 (F2): the Import order asks for every sprint not marked finished, not for every sprint that has a working document, and says the stage
 * table is read from the plan it is given as documents.plan; the agent is handed that same sentence.
 */
class ImportOrderWordsTest {

    @Test
    @DisplayName("the Import words name the sprints not marked finished, the stage table read from documents.plan, no longer the sprint folder, and the agent is handed those words")
    void theImportOrderAsksForTheSprintsNotMarkedFinished() {
        String words = Order.Kind.IMPORT.words("/plans");
        Order order = Order.waiting("o3", Order.Kind.IMPORT, "/plans", How.VIEW, Instant.parse("2026-12-10T10:00:00Z"));

        assertAll(
            () -> assertTrue(words.startsWith("Import starts the record fresh: every sprint, plan and order in it is replaced by what the plans folder holds,"
                + " and a backup copy of the record is kept beside it. "), words),
            () -> assertTrue(words.contains("Import the existing sprints of this project: list every sprint not marked finished in the plans folder /plans"), words),
            () -> assertTrue(words.contains("its stage table is read from it"), words),
            () -> assertTrue(words.contains("documents.plan"), words),
            () -> assertFalse(words.contains("sprint folder in the plans folder"), words),
            () -> assertTrue(order.handOnText().startsWith("[jawata] order o3, given by him in the Jawata Sprint Dashboard:\n" + words), order.handOnText()));
    }
}
