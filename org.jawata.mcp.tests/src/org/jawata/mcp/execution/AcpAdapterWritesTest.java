package org.jawata.mcp.execution;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 28h-bugfixes Stage 2d (C26-17), the second half: how a program's writes are bounded is said in one place, the program's adapter. Each
 * dialect's {@code writeContainment()} is what its adapter answers, with no second copy of the sentence, and the adapter says whether the
 * program's own editors can be withheld by a session option.
 */
class AcpAdapterWritesTest {

    private static final SelfEndpoint SELF = new SelfEndpoint("http://127.0.0.1:1/mcp", "token");

    @Test
    @DisplayName("Claude's dialect answers what Claude's adapter answers, for a read-only and a writing hire, with and without the resident and with a read-only built-in")
    void claudesDialectAnswersWhatItsAdapterAnswers() {
        AcpAdapter claude = SeatHire.Brain.CLAUDE_CODE.adapter();
        List<String> readers = ClaudeCodeDialect.READ_ONLY_BUILT_INS;
        assertEquals(claude.writeContainment(new AcpAdapter.Writes(true, true, List.of(), "")),
            new ClaudeCodeDialect("claude", 0, null, true, SELF).writeContainment());
        assertEquals(claude.writeContainment(new AcpAdapter.Writes(true, true, readers, "")),
            new ClaudeCodeDialect("claude", 0, null, true, SELF, List.of(), readers).writeContainment());
        assertEquals(claude.writeContainment(new AcpAdapter.Writes(false, true, List.of(), "")),
            new ClaudeCodeDialect("claude", 0, null, false, SELF).writeContainment());
        assertEquals(claude.writeContainment(new AcpAdapter.Writes(true, false, List.of(), "")),
            new ClaudeCodeDialect("claude", 0, null, true).writeContainment());
        assertEquals(claude.writeContainment(new AcpAdapter.Writes(false, false, List.of(), "")),
            new ClaudeCodeDialect("claude", 0, null, false).writeContainment());
    }

    @Test
    @DisplayName("Cursor's, Copilot's, Codex's and Antigravity's dialects answer what their adapters answer")
    void theOtherDialectsAnswerWhatTheirAdaptersAnswer() {
        for (boolean readOnly : List.of(true, false)) {
            assertEquals(SeatHire.Brain.CURSOR.adapter().writeContainment(new AcpAdapter.Writes(readOnly, false, List.of(), "")),
                new CursorDialect("cursor", readOnly, null).writeContainment(), "cursor " + readOnly);
            assertEquals(SeatHire.Brain.COPILOT.adapter().writeContainment(new AcpAdapter.Writes(readOnly, false, List.of(), "")),
                new CopilotDialect("copilot", true, List.of(), readOnly).writeContainment(), "copilot " + readOnly);
        }
        for (String sandbox : List.of("read-only", "workspace-write")) {
            assertEquals(SeatHire.Brain.CODEX.adapter().writeContainment(new AcpAdapter.Writes(false, false, List.of(), sandbox)),
                new CodexDialect("codex", sandbox).writeContainment(), "codex " + sandbox);
        }
        assertEquals(SeatHire.Brain.ANTIGRAVITY.adapter().writeContainment(new AcpAdapter.Writes(true, false, List.of(), "")),
            new AntigravityDialect(null, null).writeContainment());
    }

    @Test
    @DisplayName("the answers are the programs' own: Claude's read-only hire with the resident is bounded by a mechanism, Antigravity's writing hire is held by the hook guard its adapter claims, a seat that must not write is not bounded, and no answer is empty")
    void theAnswersAreEachProgramsOwn() {
        assertEquals(WriteContainment.Basis.MECHANISM,
            SeatHire.Brain.CLAUDE_CODE.adapter().writeContainment(new AcpAdapter.Writes(true, true, List.of(), "")).basis());
        assertEquals(WriteContainment.Basis.MECHANISM,
            SeatHire.Brain.ANTIGRAVITY.adapter().writeContainment(new AcpAdapter.Writes(false, false, List.of(), "")).basis());
        assertEquals(WriteContainment.Basis.NONE,
            SeatHire.Brain.ANTIGRAVITY.adapter().writeContainment(new AcpAdapter.Writes(true, false, List.of(), "")).basis());
        assertEquals(WriteContainment.Basis.MECHANISM,
            SeatHire.Brain.CODEX.adapter().writeContainment(new AcpAdapter.Writes(false, false, List.of(), "read-only")).basis());
        assertEquals(WriteContainment.Basis.INSTRUCTION,
            SeatHire.Brain.CURSOR.adapter().writeContainment(new AcpAdapter.Writes(true, false, List.of(), "")).basis());
    }

    @Test
    @DisplayName("Claude Code: the writes of a seat that may not write are read-only with the resident attached and carry the readers the seat lists; a seat that may write is not read-only")
    void claudeCodeTakesReadOnlyFromWhetherTheSeatMayWrite() {
        AcpAdapter claude = SeatHire.Brain.CLAUDE_CODE.adapter();
        assertEquals(new AcpAdapter.Writes(true, true, List.of("Read"), ""), claude.writesOf(false, true, List.of("Read")));
        assertEquals(new AcpAdapter.Writes(true, true, List.of(), ""), claude.writesOf(false, false, List.of()), "plan mode is not what makes it read-only");
        assertEquals(new AcpAdapter.Writes(false, true, List.of(), ""), claude.writesOf(true, false, List.of()));
    }

    @Test
    @DisplayName("Codex: the writes of any seat are not read-only and run in the sandbox read-only")
    void codexRunsInItsReadOnlySandbox() {
        assertEquals(new AcpAdapter.Writes(false, false, List.of(), "read-only"), SeatHire.Brain.CODEX.adapter().writesOf(false, true, List.of()));
        assertEquals(new AcpAdapter.Writes(false, false, List.of(), "read-only"), SeatHire.Brain.CODEX.adapter().writesOf(true, false, List.of("Read")));
    }

    @Test
    @DisplayName("Copilot: the writes of any seat are read-only")
    void copilotIsReadOnly() {
        assertEquals(new AcpAdapter.Writes(true, false, List.of(), ""), SeatHire.Brain.COPILOT.adapter().writesOf(false, true, List.of()));
        assertEquals(new AcpAdapter.Writes(true, false, List.of(), ""), SeatHire.Brain.COPILOT.adapter().writesOf(true, false, List.of("Read")));
    }

    @Test
    @DisplayName("Cursor: the writes are the neutral default, read-only when the hire is in plan mode, no resident, no built-ins, no sandbox")
    void cursorTakesTheNeutralDefault() {
        SeatHire.Brain brain = SeatHire.Brain.CURSOR;
        assertEquals(new AcpAdapter.Writes(true, false, List.of(), ""), brain.adapter().writesOf(false, true, List.of("Read")), brain + " plan mode");
        assertEquals(new AcpAdapter.Writes(false, false, List.of(), ""), brain.adapter().writesOf(false, false, List.of()), brain + " no plan mode");
    }

    @Test
    @DisplayName("Antigravity: the writes follow the seat, read-only when the seat does not edit files and not read-only when it does, whatever the plan mode; no resident, no built-ins, no sandbox")
    void antigravityWritesFollowTheSeat() {
        SeatHire.Brain brain = SeatHire.Brain.ANTIGRAVITY;
        assertEquals(new AcpAdapter.Writes(true, false, List.of(), ""), brain.adapter().writesOf(false, false, List.of()), "a seat that does not edit files, no plan mode");
        assertEquals(new AcpAdapter.Writes(true, false, List.of(), ""), brain.adapter().writesOf(false, true, List.of("Read")), "a seat that does not edit files, plan mode");
        assertEquals(new AcpAdapter.Writes(false, false, List.of(), ""), brain.adapter().writesOf(true, false, List.of()), "a seat that edits files, no plan mode");
        assertEquals(new AcpAdapter.Writes(false, false, List.of(), ""), brain.adapter().writesOf(true, true, List.of("Read")), "a seat that edits files, plan mode");
    }

    @Test
    @DisplayName("the five adapters answer who can have their own editors withheld by a session option: claude-code yes, the others no")
    void whoCanWithholdOwnEditors() {
        assertTrue(SeatHire.Brain.CLAUDE_CODE.adapter().canWithholdOwnEditors());
        for (String brain : List.of("cursor", "antigravity", "codex", "copilot", "some-unknown-brain")) {
            assertFalse(SeatHire.Brain.named(brain).map(SeatHire.Brain::adapter).orElse(AcpAdapter.NEUTRAL).canWithholdOwnEditors(), brain);
        }
    }

    @Test
    @DisplayName("no dialect of a program holds the sentence of its write bound any more: each reads it from its adapter")
    void noDialectHoldsASecondCopy() throws Exception {
        Path root = null;
        for (Path candidate = Path.of("").toAbsolutePath(); candidate != null; candidate = candidate.getParent()) {
            if (Files.isDirectory(candidate.resolve("org.jawata.mcp/src"))) {
                root = candidate;
                break;
            }
        }
        assumeTrue(root != null, "sources are not present in this run: the rule that a write bound is said once is UNPROVEN here, not passing");
        for (String dialect : List.of("ClaudeCodeDialect", "CursorDialect", "AntigravityDialect", "CodexDialect", "CopilotDialect")) {
            String source = Files.readString(root.resolve("org.jawata.mcp/src/org/jawata/mcp/execution/" + dialect + ".java"), StandardCharsets.UTF_8);
            for (String factory : List.of("WriteContainment.none(", "WriteContainment.mechanism(", "WriteContainment.instruction(")) {
                assertFalse(source.contains(factory), dialect + " still builds its own write bound with " + factory);
            }
        }
    }
}
