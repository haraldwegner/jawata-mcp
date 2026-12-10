package org.jawata.mcp.execution;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The one table of the agent program's own tool names (Sprint 28hb-202, piece P1): what each group holds and what the checks answer.
 */
class ProgramOwnToolsTest {

    @Test
    @DisplayName("EDITORS holds exactly the four file editors, and holdsEditor finds one beside jawata tool names")
    void editorsAreTheFourWriters() {
        assertAll(
            () -> assertEquals(Set.of("Edit", "Write", "MultiEdit", "NotebookEdit"), ProgramOwnTools.EDITORS),
            () -> assertTrue(ProgramOwnTools.holdsEditor(List.of("rename_symbol", "Write", "find_references"))),
            () -> assertFalse(ProgramOwnTools.holdsEditor(List.of("Read", "Glob", "Grep", "rename_symbol"))));
    }

    @Test
    @DisplayName("READERS is exactly Read, Glob, Grep in that order, and isReader refuses an editor and the shell")
    void readersAreThreeInOrder() {
        assertAll(
            () -> assertEquals(List.of("Read", "Glob", "Grep"), ProgramOwnTools.READERS),
            () -> assertFalse(ProgramOwnTools.isReader("Edit")),
            () -> assertFalse(ProgramOwnTools.isReader("Bash")));
    }

    @Test
    @DisplayName("SHELL is exactly the five shell and agent names, and WEB is exactly the two web tools")
    void shellAndWebAreTheirFive() {
        assertAll(
            () -> assertEquals(Set.of("Bash", "BashOutput", "KillShell", "Task", "Agent"), ProgramOwnTools.SHELL),
            () -> assertEquals(Set.of("WebSearch", "WebFetch"), ProgramOwnTools.WEB));
    }

    @Test
    @DisplayName("ALL holds the ten named names and fourteen in all, isOwn is false for rename_symbol, an empty name and null")
    void allHoldsFourteen() {
        assertAll(
            () -> assertTrue(ProgramOwnTools.ALL.containsAll(Arrays.asList("Read", "Glob", "Grep", "Edit", "Write",
                "MultiEdit", "NotebookEdit", "Bash", "WebSearch", "WebFetch"))),
            () -> assertEquals(14, ProgramOwnTools.ALL.size()),
            () -> assertFalse(ProgramOwnTools.isOwn("rename_symbol")),
            () -> assertFalse(ProgramOwnTools.isOwn("")),
            () -> assertFalse(ProgramOwnTools.isOwn(null)));
    }

    @Test
    @DisplayName("the four spellings in AcpBrainSession and ClaudeCodeDialect read the table: OWN_SHELL is SHELL, OWN_WRITERS is EDITORS plus SHELL, READ_ONLY_BUILT_INS is READERS")
    void theFourSpellingsReadTheTable() {
        Set<String> editorsAndShell = new HashSet<>(ProgramOwnTools.EDITORS);
        editorsAndShell.addAll(ProgramOwnTools.SHELL);
        assertAll(
            () -> assertEquals(ProgramOwnTools.SHELL, new HashSet<>(AcpBrainSession.OWN_SHELL)),
            () -> assertEquals(ProgramOwnTools.SHELL.size(), AcpBrainSession.OWN_SHELL.size()),
            () -> assertEquals(editorsAndShell, new HashSet<>(AcpBrainSession.OWN_WRITERS)),
            () -> assertEquals(editorsAndShell.size(), AcpBrainSession.OWN_WRITERS.size()),
            () -> assertEquals(ProgramOwnTools.READERS, ClaudeCodeDialect.READ_ONLY_BUILT_INS));
    }

    @Test
    @DisplayName("the four groups are disjoint, and the table cannot be changed")
    void groupsAreDisjointAndImmutable() {
        Set<String> union = new HashSet<>();
        union.addAll(ProgramOwnTools.EDITORS);
        union.addAll(ProgramOwnTools.READERS);
        union.addAll(ProgramOwnTools.SHELL);
        union.addAll(ProgramOwnTools.WEB);
        assertAll(
            () -> assertEquals(14, union.size()),
            () -> assertThrows(UnsupportedOperationException.class, () -> ProgramOwnTools.EDITORS.add("Extra")));
    }
}
