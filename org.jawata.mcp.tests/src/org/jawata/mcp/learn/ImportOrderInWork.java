package org.jawata.mcp.learn;

import org.jawata.mcp.agent.Channel;

/**
 * Test helper: puts an order of the kind IMPORT in work on a project record, the state in which
 * {@link ProjectRecord#importedByOrder(String)} takes a found sprint straight to open. It is the
 * shared form of the private helper {@code ImportByOrderAloneTest#anImportOrderInWork}.
 */
final class ImportOrderInWork {

    private ImportOrderInWork() {
    }

    /**
     * Gives the order IMPORT from the host and hands it on, so it stands in work on the record.
     *
     * @param record the record that gets the order
     */
    static void importOrderInWork(ProjectRecord record) {
        record.giveOrder(Channel.HOST, "IMPORT", "/plans");
        record.handOnTheNextOrder();
    }
}
