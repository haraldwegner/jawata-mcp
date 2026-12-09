package org.jawata.mcp.tools;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.jawata.mcp.fixtures.StubTool;
import org.jawata.mcp.models.CallerIdentity;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Sprint 28h-bugfixes, Phase 2b_2 B1: the "verify with the build" nudge is for a tool that can change Java source, which the tool itself
 * says through {@link Tool#changesCode()}. A tool that is not read-only and changes no code ({@code files}, {@code hire_wait}, {@code shell}
 * and the like) answers without the nudge; the navigate nudge of a read-only tool and the silence of the session and build tools stay as they were.
 */
class ToolSteeringFollowsWhatTheToolChangesTest {

    private static final String VERIFY = "Grounded next step: verify with compile_workspace";
    private static final String NAVIGATE = "change what you found with a JAWATA refactor tool";

    /** What a call of a stub named {@code name} that answers {@code changesCode} carries as steering; null when it carries none. */
    private static String steeringOfACallTo(String name, boolean changesCode) throws Exception {
        ToolRegistry registry = new ToolRegistry();
        registry.register(StubTool.named(name, changesCode));
        var response = registry.callTool(name, new ObjectMapper().readTree("{}"), CallerIdentity.supplied("s"));
        return response.getMeta() == null ? null : response.getMeta().getSteering();
    }

    @Test
    @DisplayName("B1: a tool that changes code and is not read-only gets the verify-with-the-build sentence")
    void aToolThatChangesCodeGetsTheVerifySentence() throws Exception {
        assertFalse(ToolRegistry.isReadOnly("rename_symbol"), "the premise: rename_symbol is not a read-only name");
        String steering = steeringOfACallTo("rename_symbol", true);
        assertNotNull(steering, "a tool that changes code got no steering at all");
        assertTrue(steering.contains(VERIFY), "a tool that changes code did not get the verify sentence: " + steering);
    }

    @Test
    @DisplayName("B1: a tool that is not read-only and changes no code gets no verify sentence")
    void aToolThatChangesNoCodeGetsNoVerifySentence() throws Exception {
        assertFalse(ToolRegistry.isReadOnly("hire_wait"), "the premise: hire_wait is not a read-only name");
        assertFalse(ToolRegistry.isReadOnly("shell"), "the premise: shell is not a read-only name");
        String waiting = steeringOfACallTo("hire_wait", false);
        String shelling = steeringOfACallTo("shell", false);
        assertTrue(waiting == null || !waiting.contains("Grounded next step"), "hire_wait carries a next-step nudge though it changes no code: " + waiting);
        assertTrue(shelling == null || !shelling.contains("Grounded next step"), "shell carries a next-step nudge though it changes no code: " + shelling);
    }

    @Test
    @DisplayName("B1: a read-only name keeps the refactor-tool nudge, whatever its stub answers for changesCode")
    void aReadOnlyNameKeepsTheNavigateNudge() throws Exception {
        assertTrue(ToolRegistry.isReadOnly("find_references"), "the premise: find_references is a read-only name");
        String steering = steeringOfACallTo("find_references", false);
        assertNotNull(steering, "a read-only tool got no steering at all");
        assertTrue(steering.contains(NAVIGATE), "a read-only tool lost the refactor nudge: " + steering);
        assertFalse(steering.contains("verify with compile_workspace"), "a read-only tool got the verify sentence: " + steering);
    }

    @Test
    @DisplayName("B1: a session or build tool of the no-steering set gets no steering sentence, whatever changesCode says")
    void aNoSteerNameGetsNoSteeringSentence() throws Exception {
        for (boolean changesCode : new boolean[] {true, false}) {
            String steering = steeringOfACallTo("compile_workspace", changesCode);
            assertTrue(steering == null || !steering.contains("Grounded next step"),
                "compile_workspace (changesCode " + changesCode + ") carries a next-step nudge: " + steering);
        }
    }

    @Test
    @DisplayName("B1: steeringFor itself answers null, not an empty string, for a tool that changes no code or is in the no-steering set")
    void steeringForAnswersNullWhereItCarriesNoSentence() {
        org.junit.jupiter.api.Assertions.assertNull(ToolRegistry.steeringFor("hire_wait", false),
            "a not-read-only tool that changes no code must get null, not an empty sentence");
        org.junit.jupiter.api.Assertions.assertNull(ToolRegistry.steeringFor("compile_workspace", true),
            "a no-steering name stays null whatever changesCode says");
        String verify = ToolRegistry.steeringFor("hire_wait", true);
        assertNotNull(verify, "a tool that changes code got no steering from steeringFor");
        assertTrue(verify.contains(VERIFY), "steeringFor(hire_wait, true) is not the verify sentence: " + verify);
    }
}
