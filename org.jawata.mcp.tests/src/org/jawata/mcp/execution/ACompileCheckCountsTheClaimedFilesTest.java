package org.jawata.mcp.execution;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import java.util.Set;

import org.jawata.mcp.learn.GatedStep;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.mcp.step.GateOutcome;
import org.jawata.mcp.tools.Tool;
import org.jawata.mcp.tools.ToolRegistry;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 28h-bugfixes H27 (b), his design of 2026-12-05: writers run side by side, so a hire's compile check counts only the errors in the files it
 * claimed. Another hire's broken file does not fail it, an error in its own file does, and the file it passed over is named.
 */
class ACompileCheckCountsTheClaimedFilesTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static final String MINE = "/ws/app/src/a/Mine.java";
    private static final String THEIRS = "/ws/app/src/b/Theirs.java";

    /** A compile check that answers the build's errors by file, as compile_workspace does. */
    private record StandInCompile(Map<String, Object> answer) implements Tool {

        @Override
        public String getName() {
            return "compile_workspace";
        }

        @Override
        public String getDescription() {
            return "a stand-in compile check";
        }

        @Override
        public Map<String, Object> getInputSchema() {
            return Map.of("type", "object", "properties", Map.of());
        }

        @Override
        public ToolResponse execute(JsonNode arguments) {
            return ToolResponse.success(answer);
        }
    }

    private static GateOutcome gate(Map<String, Object> answer, Set<String> claims) {
        ToolRegistry registry = new ToolRegistry();
        registry.register(new StandInCompile(answer));
        return new ToolGateRunner(registry, () -> claims).run(new GatedStep(0, "compile_workspace", JSON.createObjectNode()));
    }

    @Test
    void anotherHiresBrokenFileDoesNotFailTheCheck() {
        GateOutcome outcome = gate(Map.of("errorCount", 2, "errorsByFile", Map.of(THEIRS, 2)), Set.of(MINE));

        assertTrue(outcome.succeeded(), "the check answered");
        assertEquals(0, outcome.errorCount(), "an error in a file this hire did not claim failed its check");
    }

    @Test
    void anErrorInItsOwnFileFailsTheCheck() {
        GateOutcome outcome = gate(Map.of("errorCount", 3, "errorsByFile", Map.of(MINE, 1, THEIRS, 2)), Set.of(MINE));

        assertEquals(1, outcome.errorCount(), "only the claimed file's error counts");
    }

    @Test
    void aClaimedFolderHoldsTheFilesUnderIt() {
        GateOutcome outcome = gate(Map.of("errorCount", 3, "errorsByFile", Map.of(MINE, 1, THEIRS, 2)), Set.of("/ws/app/src/b"));

        assertEquals(2, outcome.errorCount(), "the errors under the claimed folder count");
    }

    @Test
    void anErrorThatNamesNoFileAlwaysCounts() {
        // a project that could not be built at all is counted with no file: no claim can pass over it
        GateOutcome outcome = gate(Map.of("errorCount", 3, "errorsByFile", Map.of(THEIRS, 2)), Set.of(MINE));

        assertEquals(1, outcome.errorCount(), "the project-wide error was passed over");
    }

    @Test
    void aHireWithNoClaimCountsEveryError() {
        GateOutcome outcome = gate(Map.of("errorCount", 2, "errorsByFile", Map.of(THEIRS, 2)), Set.of());

        assertEquals(2, outcome.errorCount(), "a check of no hire counts what it always counted");
    }

    @Test
    void theFileItPassedOverIsNamed() {
        ClaimedErrors read = ClaimedErrors.of(ToolResponse.success(Map.of("errorCount", 2, "errorsByFile", Map.of(THEIRS, 2))), Set.of(MINE))
            .orElseThrow();

        assertEquals(java.util.List.of(THEIRS), read.ignoredFiles());
    }
}
