package org.jawata.mcp.execution;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** The one switch decides main's shell and hiring (sprint 28h-bugfixes, 1a, M2). */
class PrincipalGrantTest {

    @Test
    @DisplayName("switch off: main's tools hold the shell and its own editors and not hire; switch on: hire and neither the shell nor the editors")
    void theSwitchDecidesMainsTools() {
        List<String> off = PrincipalGrant.mainTools(List.of("inspect", "hire", "hire_wait", "WebSearch"), false);
        List<String> on = PrincipalGrant.mainTools(List.of("inspect", "hire", "shell", "Edit"), true);
        assertAll(
            () -> assertTrue(off.containsAll(List.of("inspect", "shell", "Edit", "Write", "MultiEdit", "hire_wait", "WebSearch")), "off: " + off),
            () -> assertFalse(off.contains("hire"), "off still holds hire: " + off),
            () -> assertTrue(on.containsAll(List.of("inspect", "hire")), "on: " + on),
            () -> assertFalse(on.contains("shell") || on.contains("Edit"), "on still holds the shell or an editor: " + on));
    }

    @Test
    @DisplayName("each switch position refuses the other tool by name, a key no chat registered is refused nothing, and the list hides what is refused")
    void eachPositionRefusesTheOtherToolByName() {
        String key = "principal-m2-grant-test";
        try {
            assertAll(
                () -> assertTrue(PrincipalGrant.refuseHire(key).isEmpty() && PrincipalGrant.refuseShell(key).isEmpty(), "an unknown key was refused"),
                () -> assertEquals(Set.of(), PrincipalGrant.hidden(key)));
            PrincipalGrant.set(key, false);
            assertAll(
                () -> assertTrue(PrincipalGrant.refuseHire(key).orElse("").contains("autocontinue is off"), "off did not refuse hire by name"),
                () -> assertTrue(PrincipalGrant.refuseShell(key).isEmpty(), "off refused the shell"),
                () -> assertEquals(Set.of("hire"), PrincipalGrant.hidden(key)));
            PrincipalGrant.set(key, true);
            assertAll(
                () -> assertTrue(PrincipalGrant.refuseShell(key).orElse("").contains("autocontinue is on"), "on did not refuse the shell by name"),
                () -> assertTrue(PrincipalGrant.refuseHire(key).isEmpty(), "on refused hire"),
                () -> assertEquals(Set.of("shell"), PrincipalGrant.hidden(key)));
        } finally {
            PrincipalGrant.remove(key);
        }
        assertTrue(PrincipalGrant.of(key).isEmpty(), "a removed key is still known");
    }
}
