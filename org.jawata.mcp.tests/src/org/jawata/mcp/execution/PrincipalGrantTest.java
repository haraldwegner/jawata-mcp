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
    @DisplayName("switch off: main's tools hold the shell, its own editors and hire; switch on: hire and neither the shell nor the editors")
    void theSwitchDecidesMainsTools() {
        List<String> off = PrincipalGrant.mainTools(List.of("inspect", "hire", "hire_wait", "WebSearch"), false);
        List<String> on = PrincipalGrant.mainTools(List.of("inspect", "hire", "shell", "Edit"), true);
        assertAll(
            () -> assertTrue(off.containsAll(List.of("inspect", "shell", "Edit", "Write", "MultiEdit", "hire_wait", "WebSearch")), "off: " + off),
            () -> assertTrue(off.contains("hire"), "off does not hold hire, so main can start no reviewer: " + off),
            () -> assertTrue(on.containsAll(List.of("inspect", "hire")), "on: " + on),
            () -> assertFalse(on.contains("shell") || on.contains("Edit"), "on still holds the shell or an editor: " + on));
    }

    @Test
    @DisplayName("switch off: a reviewer is hired, a lead, a worker and a seat of no known role are refused by name; switch on: the shell is refused; a key no chat registered is refused nothing")
    void offRefusesWhoChangesCodeAndOnRefusesTheShell() {
        String key = "principal-m2-grant-test";
        try {
            assertAll(
                () -> assertTrue(PrincipalGrant.refuseHire(key, Optional.of(SeatTree.Role.LEAD)).isEmpty() && PrincipalGrant.refuseShell(key).isEmpty(),
                    "an unknown key was refused"),
                () -> assertEquals(Set.of(), PrincipalGrant.hidden(key)));
            PrincipalGrant.set(key, false);
            assertAll(
                () -> assertTrue(PrincipalGrant.refuseHire(key, Optional.of(SeatTree.Role.REVIEWER)).isEmpty(), "off refused a reviewer, which changes no code"),
                () -> assertTrue(PrincipalGrant.refuseHire(key, Optional.of(SeatTree.Role.LEAD)).orElse("").contains("autocontinue is off"),
                    "off did not refuse a lead by name"),
                () -> assertTrue(PrincipalGrant.refuseHire(key, Optional.of(SeatTree.Role.WORKER)).isPresent(), "off did not refuse a worker"),
                () -> assertTrue(PrincipalGrant.refuseHire(key, Optional.empty()).isPresent(), "off did not refuse a seat of no known role"),
                () -> assertTrue(PrincipalGrant.refuseShell(key).isEmpty(), "off refused the shell"),
                () -> assertEquals(Set.of(), PrincipalGrant.hidden(key), "off hides hire from main's tool list"));
            PrincipalGrant.set(key, true);
            assertAll(
                () -> assertTrue(PrincipalGrant.refuseShell(key).orElse("").contains("autocontinue is on"), "on did not refuse the shell by name"),
                () -> assertTrue(PrincipalGrant.refuseHire(key, Optional.of(SeatTree.Role.LEAD)).isEmpty(), "on refused the hire of a lead"),
                () -> assertEquals(Set.of("shell"), PrincipalGrant.hidden(key)));
        } finally {
            PrincipalGrant.remove(key);
        }
        assertTrue(PrincipalGrant.of(key).isEmpty(), "a removed key is still known");
    }

    @Test
    @DisplayName("1.5 a2: main's tools by mode: Team gives what autonomy on gives today, Single what autonomy off gives")
    void mainToolsByModeAnswerWhatTheBooleanAnswers() {
        List<String> allowlist = List.of("inspect", "hire", "shell", "Edit", "WebSearch");

        List<String> team = PrincipalGrant.mainTools(allowlist, Mode.TEAM);
        List<String> single = PrincipalGrant.mainTools(allowlist, Mode.SINGLE);

        assertAll(
            () -> assertEquals(PrincipalGrant.mainTools(allowlist, true), team, "Team is not what autonomy on gives"),
            () -> assertEquals(PrincipalGrant.mainTools(allowlist, false), single, "Single is not what autonomy off gives"),
            () -> assertEquals(List.of("inspect", "hire", "WebSearch"), team, "Team holds the shell or an editor, or lost a tool"),
            () -> assertEquals(List.of("inspect", "hire", "shell", "Edit", "WebSearch", "Write", "MultiEdit"), single,
                "Single lacks the shell or an editor"));
    }

    @Test
    @DisplayName("1.5 a2: the refusal of the shell by mode: Team refuses it by name, Single refuses nothing, as autonomy on and off do")
    void refuseShellByModeAnswersWhatTheBooleanAnswers() {
        String key = "principal-a2-refuse-shell";
        try {
            PrincipalGrant.set(key, true);
            Optional<String> on = PrincipalGrant.refuseShell(key);
            PrincipalGrant.set(key, false);
            Optional<String> off = PrincipalGrant.refuseShell(key);

            assertAll(
                () -> assertEquals(on, PrincipalGrant.refuseShell(Mode.TEAM), "Team is not what autonomy on gives"),
                () -> assertEquals(off, PrincipalGrant.refuseShell(Mode.SINGLE), "Single is not what autonomy off gives"),
                () -> assertTrue(PrincipalGrant.refuseShell(Mode.TEAM).orElse("").contains("autocontinue is on"), "Team did not refuse the shell by name"),
                () -> assertTrue(PrincipalGrant.refuseShell(Mode.SINGLE).isEmpty(), "Single refused the shell"));
        } finally {
            PrincipalGrant.remove(key);
        }
    }

    @Test
    @DisplayName("1.5 a2: the refusal of a hire by mode: Single refuses all but a reviewer, Team refuses none, as autonomy off and on do")
    void refuseHireByModeAnswersWhatTheBooleanAnswers() {
        String key = "principal-a2-refuse-hire";
        List<Optional<SeatTree.Role>> hired = List.of(Optional.of(SeatTree.Role.REVIEWER), Optional.of(SeatTree.Role.LEAD),
            Optional.of(SeatTree.Role.WORKER), Optional.empty());
        try {
            for (Optional<SeatTree.Role> role : hired) {
                PrincipalGrant.set(key, true);
                Optional<String> on = PrincipalGrant.refuseHire(key, role);
                PrincipalGrant.set(key, false);
                Optional<String> off = PrincipalGrant.refuseHire(key, role);

                assertAll(String.valueOf(role),
                    () -> assertEquals(on, PrincipalGrant.refuseHire(Mode.TEAM, role), "Team is not what autonomy on gives"),
                    () -> assertEquals(off, PrincipalGrant.refuseHire(Mode.SINGLE, role), "Single is not what autonomy off gives"),
                    () -> assertTrue(PrincipalGrant.refuseHire(Mode.TEAM, role).isEmpty(), "Team refused a hire"));
            }
            assertAll(
                () -> assertTrue(PrincipalGrant.refuseHire(Mode.SINGLE, Optional.of(SeatTree.Role.REVIEWER)).isEmpty(), "Single refused a reviewer"),
                () -> assertTrue(PrincipalGrant.refuseHire(Mode.SINGLE, Optional.of(SeatTree.Role.LEAD)).orElse("").contains("autocontinue is off"),
                    "Single did not refuse a lead by name"));
        } finally {
            PrincipalGrant.remove(key);
        }
    }

    @Test
    @DisplayName("1.5 a2: the tools hidden by mode: Team hides the shell, Single hides none, as autonomy on and off do")
    void hiddenByModeAnswersWhatTheBooleanAnswers() {
        String key = "principal-a2-hidden";
        try {
            PrincipalGrant.set(key, true);
            Set<String> on = PrincipalGrant.hidden(key);
            PrincipalGrant.set(key, false);
            Set<String> off = PrincipalGrant.hidden(key);

            assertAll(
                () -> assertEquals(on, PrincipalGrant.hidden(Mode.TEAM), "Team is not what autonomy on gives"),
                () -> assertEquals(off, PrincipalGrant.hidden(Mode.SINGLE), "Single is not what autonomy off gives"),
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
                        () -> assertEquals(PrincipalGrant.mainTools(allowlist, mode == Mode.TEAM), tools));
                }
            }
        } finally {
            PrincipalGrant.remove(key);
        }
    }

    @Test
    @DisplayName("1.5 a2: setting by mode and reading the boolean agree (Team true, Single false), and setting the boolean and reading the mode do")
    void theModeAndTheBooleanReaderAgree() {
        String key = "principal-a2-agree";
        try {
            PrincipalGrant.set(key, Mode.TEAM);
            Optional<Boolean> afterTeam = PrincipalGrant.of(key);
            PrincipalGrant.set(key, Mode.SINGLE);
            Optional<Boolean> afterSingle = PrincipalGrant.of(key);
            PrincipalGrant.set(key, true);
            Optional<Mode> afterTrue = PrincipalGrant.modeOf(key);
            PrincipalGrant.set(key, false);
            Optional<Mode> afterFalse = PrincipalGrant.modeOf(key);

            assertAll(
                () -> assertEquals(Optional.of(true), afterTeam, "Team did not read as true"),
                () -> assertEquals(Optional.of(false), afterSingle, "Single did not read as false"),
                () -> assertEquals(Optional.of(Mode.TEAM), afterTrue, "true did not read as Team"),
                () -> assertEquals(Optional.of(Mode.SINGLE), afterFalse, "false did not read as Single"));
        } finally {
            PrincipalGrant.remove(key);
        }
    }

    @Test
    @DisplayName("1.5 a2: a caller with no grant answers empty from the mode reader, as the boolean reader does; so does a null key")
    void aCallerWithNoGrantHasNoMode() {
        String key = "principal-a2-none";

        assertAll(
            () -> assertTrue(PrincipalGrant.modeOf(key).isEmpty(), "an unknown key has a mode"),
            () -> assertTrue(PrincipalGrant.of(key).isEmpty(), "CONTROL: the boolean reader knows the key"),
            () -> assertTrue(PrincipalGrant.modeOf(null).isEmpty(), "a null key has a mode"));
    }
}
