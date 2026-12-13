package org.jawata.mcp.execution;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 28h-bugfixes FX-E1c (design 2d-235 S8, DC5): a worker is failed for changing nothing only when its hirer asked for a change, by a BUILD
 * instruction or by claiming files, and the hire recorded no write while the tree is unchanged. Everything else is left to its gates.
 */
class HiredRunNothingDoneTest {

    private static final String UNKNOWN_KIND = "Do the thing.\n\nINSTRUCTION 1\nTOOL: some_tool_of_unknown_kind\nARGUMENTS: {\"x\": 1}\n";
    private static final String BUILD = "INSTRUCTION 1\nBUILD: org.x.Foo gets a method that greets\nTESTS: it greets by name\n";

    private static TreeAttribution.Attribution aTreeSeenUnchanged() {
        return new TreeAttribution.Attribution(Optional.of(List.of()), "census");
    }

    private static TreeAttribution.Attribution aTreeNotSeen() {
        return new TreeAttribution.Attribution(Optional.empty(), "no repository");
    }

    @Test
    @DisplayName("FX-E1c: a worker with no claims and no BUILD instruction, an instruction of unknown kind, an unchanged tree and no writes is not failed: its gates decide")
    void aTesterWithNoClaimsAndNoBuildIsLeftToItsGates() {
        assertFalse(HiredRun.nothingDoneAlthoughAsked(aTreeSeenUnchanged(), Set.of(), Set.of(), UNKNOWN_KIND));
    }

    @Test
    @DisplayName("FX-E1c: a hire that claimed files and recorded writes, whose tree is clean again (planted and restored), is not failed: its gates decide")
    void aPlantedAndRestoredTreeWithRecordedWritesIsLeftToItsGates() {
        assertFalse(HiredRun.nothingDoneAlthoughAsked(aTreeSeenUnchanged(), Set.of("org/x/Foo.java"), Set.of("org/x/Foo.java"), UNKNOWN_KIND));
    }

    @Test
    @DisplayName("FX-E1c (Stage 27 (l) kept): claims and no writes with an unchanged tree is nothing done, so is a BUILD instruction with no claims; a tree the census could not see is neither")
    void claimsOrABuildWithNoWritesAndAnUnchangedTreeIsNothingDone() {
        assertTrue(HiredRun.nothingDoneAlthoughAsked(aTreeSeenUnchanged(), Set.of(), Set.of("org/x/Foo.java"), UNKNOWN_KIND), "claims, no writes, unchanged tree");
        assertTrue(HiredRun.nothingDoneAlthoughAsked(aTreeSeenUnchanged(), Set.of(), Set.of(), BUILD), "BUILD, no claims, no writes, unchanged tree");
        assertFalse(HiredRun.nothingDoneAlthoughAsked(aTreeNotSeen(), Set.of(), Set.of("org/x/Foo.java"), BUILD), "a census that could not see the tree");
    }
}
