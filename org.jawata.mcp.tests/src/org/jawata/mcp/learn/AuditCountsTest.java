package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;

import org.jawata.mcp.learn.Audit.Gate;
import org.jawata.mcp.learn.Audit.Hired;
import org.jawata.mcp.learn.Audit.Imported;
import org.jawata.mcp.learn.Audit.Source;
import org.jawata.mcp.learn.Audit.Verdict;
import org.junit.jupiter.api.Test;

/** Pins which audits count: a NONE verdict never, a hired audit always, an imported audit only once he has signed it. */
class AuditCountsTest {

    private static final Instant AT = Instant.parse("2026-12-01T10:00:00Z");

    private static Audit audit(Verdict verdict, Source source) {
        return new Audit("RAW_SPEC#1", Gate.RAW_SPEC, "", 1, verdict, "base", "audited", AT, source);
    }

    @Test
    void aHiredSignOffCounts() {
        assertTrue(audit(Verdict.SIGN_OFF, new Hired("h1")).counts());
    }

    @Test
    void aHiredRefuseCounts() {
        assertTrue(audit(Verdict.REFUSE, new Hired("h1")).counts());
    }

    @Test
    void aHiredNoneDoesNotCount() {
        assertFalse(audit(Verdict.NONE, new Hired("h1")).counts());
    }

    @Test
    void anImportedSignOffNotYetSignedDoesNotCount() {
        assertFalse(audit(Verdict.SIGN_OFF, new Imported("a.md", "sha", null)).counts());
    }

    @Test
    void anImportedSignOffSignedCounts() {
        assertTrue(audit(Verdict.SIGN_OFF, new Imported("a.md", "sha", AT)).counts());
    }

    @Test
    void anImportedRefuseSignedCounts() {
        assertTrue(audit(Verdict.REFUSE, new Imported("a.md", "sha", AT)).counts());
    }

    @Test
    void anImportedNoneSignedDoesNotCount() {
        assertFalse(audit(Verdict.NONE, new Imported("a.md", "sha", AT)).counts());
    }

    @Test
    void theRecordKeepsItsFieldsAsGiven() {
        Hired source = new Hired("h9");
        Audit held = new Audit("CHECKPOINT:C1#2", Gate.CHECKPOINT, "C1", 2, Verdict.REFUSE, "b", "a", AT, source);

        assertEquals("CHECKPOINT:C1#2", held.id());
        assertEquals(Gate.CHECKPOINT, held.gate());
        assertEquals("C1", held.checkpoint());
        assertEquals(2, held.round());
        assertEquals(Verdict.REFUSE, held.verdict());
        assertEquals("b", held.baselineSha());
        assertEquals("a", held.auditedSha());
        assertEquals(AT, held.at());
        assertEquals(source, held.source());
    }
}
