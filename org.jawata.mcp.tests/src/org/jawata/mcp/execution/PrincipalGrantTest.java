package org.jawata.mcp.execution;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The one switch decides who changes code (sprint 28h-bugfixes, 1a, M2; his change request of 2026-12-07, row 28hb-86): off, main works itself,
 * with the shell and its editors; on, the team does, through the project manager. A reviewer changes no code, so main hires one in both positions.
 */
class PrincipalGrantTest {

    @Test
    @DisplayName("Single: main's tools hold the shell, its own editors and hire; Team: hire and neither the shell nor the editors")
    void theModeDecidesMainsTools() {
        List<String> off = PrincipalGrant.mainTools(List.of("inspect", "hire", "hire_wait", "WebSearch"), Mode.SINGLE);
        List<String> on = PrincipalGrant.mainTools(List.of("inspect", "hire", "shell", "Edit"), Mode.TEAM);
        assertAll(
            () -> assertTrue(off.containsAll(List.of("inspect", "shell", "Edit", "Write", "MultiEdit", "hire_wait", "WebSearch")), "off: " + off),
            () -> assertTrue(off.contains("hire"), "off does not hold hire, so main can start no reviewer: " + off),
            () -> assertTrue(on.containsAll(List.of("inspect", "hire")), "on: " + on),
            () -> assertFalse(on.contains("shell") || on.contains("Edit"), "on still holds the shell or an editor: " + on));
    }

    @Test
    @DisplayName("Single: a reviewer is hired, a lead, a worker and a seat of no known role are refused by name; Team: the shell is refused; a key no chat registered is refused nothing")
    void singleRefusesWhoChangesCodeAndTeamRefusesTheShell() {
        String key = "principal-m2-grant-test";
        try {
            assertAll(
                () -> assertTrue(PrincipalGrant.refuseHire(key, Optional.of(SeatTree.Role.LEAD)).isEmpty() && PrincipalGrant.refuseShell(key).isEmpty(),
                    "an unknown key was refused"),
                () -> assertEquals(Set.of(), PrincipalGrant.hidden(key)));
            PrincipalGrant.set(key, Mode.SINGLE);
            assertAll(
                () -> assertTrue(PrincipalGrant.refuseHire(key, Optional.of(SeatTree.Role.REVIEWER)).isEmpty(), "off refused a reviewer, which changes no code"),
                () -> assertTrue(PrincipalGrant.refuseHire(key, Optional.of(SeatTree.Role.LEAD)).orElse("").contains("the mode is Single"),
                    "off did not refuse a lead by name"),
                () -> assertTrue(PrincipalGrant.refuseHire(key, Optional.of(SeatTree.Role.WORKER)).isPresent(), "off did not refuse a worker"),
                () -> assertTrue(PrincipalGrant.refuseHire(key, Optional.empty()).isPresent(), "off did not refuse a seat of no known role"),
                () -> assertTrue(PrincipalGrant.refuseShell(key).isEmpty(), "off refused the shell"),
                () -> assertEquals(Set.of(), PrincipalGrant.hidden(key), "off hides hire from main's tool list"));
            PrincipalGrant.set(key, Mode.TEAM);
            assertAll(
                () -> assertTrue(PrincipalGrant.refuseShell(key).orElse("").contains("the mode is Team"), "on did not refuse the shell by name"),
                () -> assertTrue(PrincipalGrant.refuseHire(key, Optional.of(SeatTree.Role.LEAD)).isEmpty(), "on refused the hire of a lead"),
                () -> assertEquals(Set.of("shell"), PrincipalGrant.hidden(key)));
        } finally {
            PrincipalGrant.remove(key);
        }
        assertTrue(PrincipalGrant.modeOf(key).isEmpty(), "a removed key is still known");
    }

    @Test
    @DisplayName("main's tools by mode: Team drops the shell and the editors and keeps hire, Single adds the shell and the editors")
    void mainToolsByModeAnswerTheTeamAndSingleLists() {
        List<String> allowlist = List.of("inspect", "hire", "shell", "Edit", "WebSearch");

        List<String> team = PrincipalGrant.mainTools(allowlist, Mode.TEAM);
        List<String> single = PrincipalGrant.mainTools(allowlist, Mode.SINGLE);

        assertAll(
            () -> assertEquals(List.of("inspect", "hire", "WebSearch"), team, "Team holds the shell or an editor, or lost a tool"),
            () -> assertEquals(List.of("inspect", "hire", "shell", "Edit", "WebSearch", "Write", "MultiEdit"), single,
                "Single lacks the shell or an editor"));
    }

    @Test
    @DisplayName("the refusal of the shell by mode: Team refuses it by name, Single refuses nothing, and the key's answer is the mode's")
    void refuseShellByModeAnswersTheTeamAndSingleRefusals() {
        String key = "principal-a2-refuse-shell";
        try {
            PrincipalGrant.set(key, Mode.TEAM);
            Optional<String> on = PrincipalGrant.refuseShell(key);
            PrincipalGrant.set(key, Mode.SINGLE);
            Optional<String> off = PrincipalGrant.refuseShell(key);

            assertAll(
                () -> assertEquals(on, PrincipalGrant.refuseShell(Mode.TEAM), "the key set to Team does not answer what Team gives"),
                () -> assertEquals(off, PrincipalGrant.refuseShell(Mode.SINGLE), "the key set to Single does not answer what Single gives"),
                () -> assertTrue(PrincipalGrant.refuseShell(Mode.TEAM).orElse("").contains("the mode is Team"), "Team did not refuse the shell by name"),
                () -> assertTrue(PrincipalGrant.refuseShell(Mode.SINGLE).isEmpty(), "Single refused the shell"));
        } finally {
            PrincipalGrant.remove(key);
        }
    }

    @Test
    @DisplayName("the refusal of a hire by mode: Single refuses all but a reviewer, Team refuses none, and the key's answer is the mode's")
    void refuseHireByModeAnswersTheTeamAndSingleRefusals() {
        String key = "principal-a2-refuse-hire";
        List<Optional<SeatTree.Role>> hired = List.of(Optional.of(SeatTree.Role.REVIEWER), Optional.of(SeatTree.Role.LEAD),
            Optional.of(SeatTree.Role.WORKER), Optional.empty());
        try {
            for (Optional<SeatTree.Role> role : hired) {
                PrincipalGrant.set(key, Mode.TEAM);
                Optional<String> on = PrincipalGrant.refuseHire(key, role);
                PrincipalGrant.set(key, Mode.SINGLE);
                Optional<String> off = PrincipalGrant.refuseHire(key, role);

                assertAll(String.valueOf(role),
                    () -> assertEquals(on, PrincipalGrant.refuseHire(Mode.TEAM, role), "the key set to Team does not answer what Team gives"),
                    () -> assertEquals(off, PrincipalGrant.refuseHire(Mode.SINGLE, role), "the key set to Single does not answer what Single gives"),
                    () -> assertTrue(PrincipalGrant.refuseHire(Mode.TEAM, role).isEmpty(), "Team refused a hire"));
            }
            assertAll(
                () -> assertTrue(PrincipalGrant.refuseHire(Mode.SINGLE, Optional.of(SeatTree.Role.REVIEWER)).isEmpty(), "Single refused a reviewer"),
                () -> assertTrue(PrincipalGrant.refuseHire(Mode.SINGLE, Optional.of(SeatTree.Role.LEAD)).orElse("").contains("the mode is Single"),
                    "Single did not refuse a lead by name"));
        } finally {
            PrincipalGrant.remove(key);
        }
    }

    /** P108: the refusal of Single, whole, as the spec D22, the chat's tooltip and main's seat text word the rule. */
    private static final String SINGLE_HIRE_REFUSAL = "the mode is Single: in Single, main works alone and hires only reviewers and, on his release word, the release manager; "
        + "switch the mode to Team to work the plan through a project manager";

    @Test
    @DisplayName("P108 (1): the refusal of Single for a lead, the project manager's role, is exactly the sentence that names the release manager")
    void singleRefusesALeadWithTheWholeRuleSentence() {
        assertEquals(Optional.of(SINGLE_HIRE_REFUSAL), PrincipalGrant.refuseHire(Mode.SINGLE, Optional.of(SeatTree.Role.LEAD)));
    }

    @Test
    @DisplayName("P108 (2): the refusal of Single for a worker and for a seat of no known role is the same sentence")
    void singleRefusesAWorkerAndASeatOfNoRoleWithTheSameSentence() {
        assertAll(
            () -> assertEquals(Optional.of(SINGLE_HIRE_REFUSAL), PrincipalGrant.refuseHire(Mode.SINGLE, Optional.of(SeatTree.Role.WORKER)), "a worker"),
            () -> assertEquals(Optional.of(SINGLE_HIRE_REFUSAL), PrincipalGrant.refuseHire(Mode.SINGLE, Optional.empty()), "a seat of no known role"));
    }

    @Test
    @DisplayName("P108 (3): controls, Single does not refuse a reviewer and Team refuses no role at all")
    void singleLetsAReviewerThroughAndTeamRefusesNothing() {
        assertAll(
            () -> assertEquals(Optional.empty(), PrincipalGrant.refuseHire(Mode.SINGLE, Optional.of(SeatTree.Role.REVIEWER)), "Single refused a reviewer"),
            () -> assertEquals(Optional.empty(), PrincipalGrant.refuseHire(Mode.TEAM, Optional.of(SeatTree.Role.REVIEWER)), "Team refused a reviewer"),
            () -> assertEquals(Optional.empty(), PrincipalGrant.refuseHire(Mode.TEAM, Optional.of(SeatTree.Role.LEAD)), "Team refused a lead"),
            () -> assertEquals(Optional.empty(), PrincipalGrant.refuseHire(Mode.TEAM, Optional.of(SeatTree.Role.WORKER)), "Team refused a worker"),
            () -> assertEquals(Optional.empty(), PrincipalGrant.refuseHire(Mode.TEAM, Optional.empty()), "Team refused a seat of no known role"));
    }

    @Test
    @DisplayName("P108 (5): through the key set to Single the refusal of a lead is the same sentence, so the dispatcher's two entry points agree")
    void theKeyRefusesALeadWithTheSameSentenceAsTheMode() {
        String key = "principal-p108-refuse-hire";
        try {
            PrincipalGrant.set(key, Mode.SINGLE);

            assertAll(
                () -> assertEquals(Optional.of(SINGLE_HIRE_REFUSAL), PrincipalGrant.refuseHire(key, Optional.of(SeatTree.Role.LEAD))),
                () -> assertEquals(PrincipalGrant.refuseHire(Mode.SINGLE, Optional.of(SeatTree.Role.LEAD)), PrincipalGrant.refuseHire(key, Optional.of(SeatTree.Role.LEAD))));
        } finally {
            PrincipalGrant.remove(key);
        }
    }

    @Test
    @DisplayName("the tools hidden by mode: Team hides the shell, Single hides none, and the key's answer is the mode's")
    void hiddenByModeAnswersTheTeamAndSingleSets() {
        String key = "principal-a2-hidden";
        try {
            PrincipalGrant.set(key, Mode.TEAM);
            Set<String> on = PrincipalGrant.hidden(key);
            PrincipalGrant.set(key, Mode.SINGLE);
            Set<String> off = PrincipalGrant.hidden(key);

            assertAll(
                () -> assertEquals(on, PrincipalGrant.hidden(Mode.TEAM), "the key set to Team does not answer what Team gives"),
                () -> assertEquals(off, PrincipalGrant.hidden(Mode.SINGLE), "the key set to Single does not answer what Single gives"),
                () -> assertEquals(Set.of("shell"), PrincipalGrant.hidden(Mode.TEAM)),
                () -> assertEquals(Set.of(), PrincipalGrant.hidden(Mode.SINGLE)));
        } finally {
            PrincipalGrant.remove(key);
        }
    }

    @Test
    @DisplayName("1.5 a2: a grant set by mode for a caller key still answers that mode, and gives the same tools, on three successive reads")
    void aGrantByModeHoldsAcrossReads() {
        String key = "principal-a2-holds";
        List<String> allowlist = List.of("inspect", "hire", "shell", "Edit");
        try {
            for (Mode mode : Mode.values()) {
                PrincipalGrant.set(key, mode);
                List<String> firstTools = PrincipalGrant.mainTools(allowlist, PrincipalGrant.modeOf(key).orElseThrow());
                for (int read = 0; read < 3; read++) {
                    Optional<Mode> answered = PrincipalGrant.modeOf(key);
                    List<String> tools = PrincipalGrant.mainTools(allowlist, answered.orElseThrow());
                    assertAll(mode + " read " + read,
                        () -> assertEquals(Optional.of(mode), answered),
                        () -> assertEquals(firstTools, tools),
                        () -> assertEquals(PrincipalGrant.mainTools(allowlist, mode), tools));
                }
            }
        } finally {
            PrincipalGrant.remove(key);
        }
    }

    @Test
    @DisplayName("S2 W6: in Single a seat he named by its hire word is not refused, one he did not name is, the release manager stays with the release order, Team refuses nothing")
    void aHireWordHeTypedIsHisPermissionForThatHireInSingle() {
        String key = "principal-w6-typed-hire";
        Optional<SeatTree.Role> worker = Optional.of(SeatTree.Role.WORKER);
        Optional<org.jawata.mcp.learn.ReleaseOrder> noOrder = Optional.empty();
        try {
            PrincipalGrant.set(key, Mode.SINGLE);
            Optional<String> single = PrincipalGrant.refuseHire(key, "developer", worker, noOrder, Set.of());
            assertAll(
                () -> assertTrue(PrincipalGrant.refuseHire(key, "debugger", worker, noOrder, Set.of("debugger")).isEmpty(),
                    "a worker-role seat he named was refused"),
                () -> assertTrue(single.orElse("").contains("the mode is Single"), "a seat he did not name was not refused with the Single sentence: " + single),
                () -> assertTrue(PrincipalGrant.refuseHire(key, "developer", worker, noOrder, Set.of("debugger")).isPresent(),
                    "naming the debugger let the developer through"),
                () -> assertEquals(single, PrincipalGrant.refuseHire(key, "developer", worker, noOrder), "the four-argument overload answers as with no seat named"),
                () -> assertEquals(org.jawata.mcp.learn.ReleaseOrder.refusesHire(noOrder),
                    PrincipalGrant.refuseHire(key, ReleaseManagerSeat.NAME, worker, noOrder, Set.of(ReleaseManagerSeat.NAME)),
                    "the release manager is judged by the release order alone, even when his word named it"));
            PrincipalGrant.set(key, Mode.TEAM);
            assertAll(
                () -> assertTrue(PrincipalGrant.refuseHire(key, "developer", worker, noOrder, Set.of()).isEmpty(), "Team refused a hire"),
                () -> assertTrue(PrincipalGrant.refuseHire(key, "debugger", worker, noOrder, Set.of("debugger")).isEmpty(), "Team refused a named hire"));
        } finally {
            PrincipalGrant.remove(key);
        }
    }

    @Test
    @DisplayName("F21 guard: in Team main's tools still hold files, and the shell and the editors are dropped; no engine rule stops main writing a plan")
    void mainInTeamStillHoldsFilesToWriteAPlan() {
        List<String> team = PrincipalGrant.mainTools(List.of("files", "shell", "Edit"), Mode.TEAM);

        assertAll(
            () -> assertTrue(team.contains("files"), "Team took files from main: " + team),
            () -> assertFalse(team.contains("shell"), "Team left the shell: " + team),
            () -> assertFalse(team.contains("Edit"), "Team left an editor: " + team));
    }

    @Test
    @DisplayName("1.5 a2: a caller with no grant answers empty from the mode reader; so does a null key")
    void aCallerWithNoGrantHasNoMode() {
        String key = "principal-a2-none";

        assertAll(
            () -> assertTrue(PrincipalGrant.modeOf(key).isEmpty(), "an unknown key has a mode"),
            () -> assertTrue(PrincipalGrant.modeOf(null).isEmpty(), "a null key has a mode"));
    }
}
