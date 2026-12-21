package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;

import org.jawata.mcp.learn.Audit.Gate;
import org.jawata.mcp.learn.Audit.Hired;
import org.jawata.mcp.learn.Audit.Imported;
import org.jawata.mcp.learn.Audit.Source;
import org.jawata.mcp.learn.Audit.Verdict;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 28i R1.1 R-A1: an audit says by itself whether it awaits his signature, and gives its signed self: an imported audit not yet signed awaits,
 * whatever its verdict; a hired audit and a signed imported audit do not.
 */
class AuditAwaitsSignatureTest {

    private static final Instant AT = Instant.parse("2026-12-01T10:00:00Z");
    private static final Instant SIGNED = Instant.parse("2026-12-02T11:30:00Z");

    private static Audit audit(Verdict verdict, Source source) {
        return new Audit("RAW_SPEC#1", Gate.RAW_SPEC, "", 1, verdict, "base", "audited", AT, source);
    }

    @Test
    @DisplayName("(1) an imported audit with a null signedAt awaits, with verdict SIGN_OFF and with verdict REFUSE alike")
    void anUnsignedImportedAuditAwaitsWhateverItsVerdict() {
        assertTrue(audit(Verdict.SIGN_OFF, new Imported("a.md", "sha", null)).awaitsSignature(), "SIGN_OFF");
        assertTrue(audit(Verdict.REFUSE, new Imported("a.md", "sha", null)).awaitsSignature(), "REFUSE");
    }

    @Test
    @DisplayName("(2) an imported audit with a signedAt does not await")
    void aSignedImportedAuditDoesNotAwait() {
        assertFalse(audit(Verdict.SIGN_OFF, new Imported("a.md", "sha", SIGNED)).awaitsSignature());
        assertFalse(audit(Verdict.REFUSE, new Imported("a.md", "sha", SIGNED)).awaitsSignature());
    }

    @Test
    @DisplayName("(3) a hired audit does not await, refused or not")
    void aHiredAuditDoesNotAwait() {
        assertFalse(audit(Verdict.SIGN_OFF, new Hired("h1")).awaitsSignature(), "SIGN_OFF");
        assertFalse(audit(Verdict.REFUSE, new Hired("h1")).awaitsSignature(), "REFUSE");
    }

    @Test
    @DisplayName("(4) signedAt(at) of an unsigned imported audit gives an audit that does not await and counts, with the same file and file sha; of a signed imported audit and of a hired audit it is the same object")
    void signedAtSignsAnUnsignedImportedAuditAndLeavesTheOthersAlone() {
        Audit unsigned = audit(Verdict.SIGN_OFF, new Imported("a.md", "filesha", null));

        Audit signed = unsigned.signedAt(SIGNED);

        assertNotNull(signed, "signedAt answered nothing");
        assertFalse(signed.awaitsSignature());
        assertTrue(signed.counts());
        Imported source = (Imported) signed.source();
        assertEquals("a.md", source.file());
        assertEquals("filesha", source.fileSha());
        assertEquals(SIGNED, source.signedAt());
        assertEquals(unsigned.id(), signed.id());
        assertEquals(unsigned.verdict(), signed.verdict());
        assertEquals(unsigned.auditedSha(), signed.auditedSha());

        Audit alreadySigned = audit(Verdict.SIGN_OFF, new Imported("a.md", "filesha", AT));
        assertSame(alreadySigned, alreadySigned.signedAt(SIGNED));
        Audit hired = audit(Verdict.REFUSE, new Hired("h1"));
        assertSame(hired, hired.signedAt(SIGNED));
    }
}
