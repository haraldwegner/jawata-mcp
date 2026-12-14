package org.jawata.mcp.knowledge;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.Connection;
import java.sql.SQLException;

import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 28hb-252: an in-memory experience store is opened with DB_CLOSE_DELAY=-1, so before this fix closing it kept its whole database for
 * the life of the JVM, and a test run that opened hundreds of them ran out of a macOS runner's heap. Its database is asked directly:
 * with IFEXISTS=TRUE a connection to a database that no longer exists is refused instead of creating an empty one.
 */
class AClosedInMemoryStoreFreesItsDatabaseTest {

    @Test
    @DisplayName("28hb-252: an open in-memory store's database exists; after close() it is gone")
    void closingAnInMemoryStoreDropsItsDatabase() throws Exception {
        H2ExperienceStore store = H2ExperienceStore.openMemory();
        JdbcDataSource ifItExists = new JdbcDataSource();
        ifItExists.setURL(store.url() + ";IFEXISTS=TRUE");
        try (Connection open = ifItExists.getConnection()) {
            assertTrue(open.isValid(1), "the open store's database is not there to begin with: " + ifItExists.getURL());
        }
        store.close();
        assertThrows(SQLException.class, () -> ifItExists.getConnection().close(),
            "the closed store's database still exists: " + ifItExists.getURL());
    }
}
