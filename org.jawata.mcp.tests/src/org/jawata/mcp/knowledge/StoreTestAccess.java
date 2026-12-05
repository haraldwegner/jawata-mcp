package org.jawata.mcp.knowledge;

/**
 * Test support: lets a test outside this package run one statement on a store's shared connection, which is package-private. It has no
 * other job.
 */
public final class StoreTestAccess {

    private StoreTestAccess() {
    }

    /** Runs {@code sql} on the store's shared connection. */
    public static void execute(H2ExperienceStore store, String sql) throws java.sql.SQLException {
        try (java.sql.Statement statement = store.sharedConnection().createStatement()) {
            statement.execute(sql);
        }
    }
}
