package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.jawata.mcp.learn.Audit.Verdict;
import org.junit.jupiter.api.Test;

/** Pins how {@link Verdict#readFrom} reads an auditor's verdict line, in both forms, and the last-readable-wins rule. */
class AuditVerdictTest {

    @Test
    void plainSignOffLineGivesSignOff() {
        assertEquals(Verdict.SIGN_OFF, Verdict.readFrom("VERDICT: SIGN-OFF"));
    }

    @Test
    void plainRefuseLineGivesRefuseWithLeadingBlanksAndNotes() {
        assertEquals(Verdict.REFUSE, Verdict.readFrom("Notes on the spec.\nkept short\n   VERDICT: REFUSE"));
    }

    @Test
    void boldRefuseLineGivesRefuse() {
        assertEquals(Verdict.REFUSE, Verdict.readFrom("**Verdict: REFUSE.** 26 clauses are only part built"));
    }

    @Test
    void boldSignOffLineGivesSignOff() {
        assertEquals(Verdict.SIGN_OFF, Verdict.readFrom("**Verdict: SIGN-OFF.**"));
    }

    @Test
    void lastVerdictAcrossFormsWinsSignOffAfterRefuse() {
        assertEquals(Verdict.SIGN_OFF, Verdict.readFrom("VERDICT: REFUSE\nmore notes\n**Verdict: SIGN-OFF.**"));
    }

    @Test
    void lastVerdictAcrossFormsWinsRefuseAfterSignOff() {
        assertEquals(Verdict.REFUSE, Verdict.readFrom("**Verdict: SIGN-OFF.**\nmore notes\nVERDICT: REFUSE"));
    }

    @Test
    void laterLineOfSameFormWins() {
        assertEquals(Verdict.SIGN_OFF, Verdict.readFrom("VERDICT: REFUSE\nVERDICT: SIGN-OFF"));
    }

    @Test
    void noVerdictLineNullAndBlankTextGiveNone() {
        assertEquals(Verdict.NONE, Verdict.readFrom("no verdict anywhere in these notes"));
        assertEquals(Verdict.NONE, Verdict.readFrom(null));
        assertEquals(Verdict.NONE, Verdict.readFrom(""));
        assertEquals(Verdict.NONE, Verdict.readFrom("   \n  "));
    }

    @Test
    void boldLabelWithColonInsideBoldGivesNone() {
        assertEquals(Verdict.NONE, Verdict.readFrom("**Verdict:** bandage on the right road"));
        assertEquals(Verdict.NONE, Verdict.readFrom("**Verdict: bandage.**"));
    }

    @Test
    void unreadableWordGivesNone() {
        assertEquals(Verdict.NONE, Verdict.readFrom("VERDICT: MAYBE"));
    }

    @Test
    void verdictNotAtLineStartGivesNone() {
        assertEquals(Verdict.NONE, Verdict.readFrom("see VERDICT: REFUSE above"));
        assertEquals(Verdict.NONE, Verdict.readFrom("the **Verdict: REFUSE.** was right"));
    }

    @Test
    void unreadableLineAfterRefuseKeepsRefuse() {
        assertEquals(Verdict.REFUSE, Verdict.readFrom("VERDICT: REFUSE\nVERDICT: MAYBE"));
    }
}
