package org.jawata.mcp.knowledge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Timestamp;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 4.6.31 CI on Windows (SeatRulesReadIsBoundedTest#aRetiredRuleIsNotReturned_andALessonIsNever): a retire written in the same clock tick as
 * the write before it left {@code updated_at} where it was, so the change stamp did not move and the cached rules kept the retired one.
 * The clock is taken out of it here: the retire's {@code updated_at} is put back to what it was before, which is what one clock tick does.
 */
class ChangeStampMovesOnRetireTest {

    private H2ExperienceStore store;

    @BeforeEach
    void setUp() {
        store = H2ExperienceStore.openMemory();
    }

    @AfterEach
    void tearDown() {
        store.close();
    }

    @Test
    @DisplayName("a retire moves the change stamp even when updated_at did not move")
    void aRetireInTheSameTickMovesTheStamp() throws Exception {
        String id = store.put(ExperienceEntry.candidate(
            SymbolFact.of("domain_fact", "an entry that is retired in the tick it was written", Confidence.MEDIUM)
                .symbol("org.jawata.mcp.knowledge.H2ExperienceStore")
                .build()));
        Timestamp written = updatedAt(id);
        String before = store.changeStamp();

        assertTrue(store.retire(id), "the entry was retired");
        try (PreparedStatement ps = store.sharedConnection().prepareStatement(
                "UPDATE experience_entry SET updated_at = ? WHERE id = ?")) {
            ps.setTimestamp(1, written);
            ps.setString(2, id);
            assertEquals(1, ps.executeUpdate(), "updated_at was put back to the write's tick");
        }

        assertNotEquals(before, store.changeStamp(),
            "a retire in the same clock tick as the write before it must still move the stamp, or a cache keeps the retired entry");
    }

    @Test
    @DisplayName("an unchanged store keeps its stamp")
    void anUnchangedStoreKeepsItsStamp() {
        store.put(ExperienceEntry.candidate(
            SymbolFact.of("domain_fact", "an entry nobody touches", Confidence.MEDIUM)
                .symbol("org.jawata.mcp.knowledge.H2ExperienceStore")
                .build()));

        assertEquals(store.changeStamp(), store.changeStamp(), "two reads of an unchanged store give one stamp");
    }

    private Timestamp updatedAt(String id) throws Exception {
        try (PreparedStatement ps = store.sharedConnection().prepareStatement(
                "SELECT updated_at FROM experience_entry WHERE id = ?")) {
            ps.setString(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                assertTrue(rs.next(), "the entry is stored");
                return rs.getTimestamp(1);
            }
        }
    }
}
