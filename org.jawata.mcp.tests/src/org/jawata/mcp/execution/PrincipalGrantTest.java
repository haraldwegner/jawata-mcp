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
}
