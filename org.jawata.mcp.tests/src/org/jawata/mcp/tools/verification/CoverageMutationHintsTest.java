package org.jawata.mcp.tools.verification;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.jawata.mcp.fixtures.TestProjectHelper;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.mcp.tools.RunTestsTool;
import org.jawata.resident.workspace.JdtServiceImpl;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Row 28hb-225, piece 2: a surviving mutant is a hint for the author, never an error. The fixture {@code coverage-lines-target} holds
 * {@code Lines} with one mutable line each in plus, minus and times, and {@code LinesTest}, which runs all three and asserts nothing, so
 * every mutant that is run survives. The repository set-up is the one of {@link CoverageMutationChangedLinesTest}.
 */
class CoverageMutationHintsTest {

    private static final int MINUS_LINE = 11;

    @RegisterExtension
    TestProjectHelper helper = new TestProjectHelper();

    private RunTestsTool tool;
    private ObjectMapper om;
    private String covDirBefore;
    private Path project;

    @BeforeEach
    void setUp() throws Exception {
        covDirBefore = System.getProperty("jawata.coverage.dir");
        System.setProperty("jawata.coverage.dir", Files.createTempDirectory("jawata-cov-store-").toString());
        JdtServiceImpl service = helper.loadProjectCopy("coverage-lines-target");
        tool = new RunTestsTool(() -> service, new org.jawata.mcp.java.JavaProvider(() -> service)::testRuntime);
        om = new ObjectMapper();
        project = helper.getTempDirectory().resolve("coverage-lines-target");
    }

    @AfterEach
    void restore() {
        if (covDirBefore == null) {
            System.clearProperty("jawata.coverage.dir");
        } else {
            System.setProperty("jawata.coverage.dir", covDirBefore);
        }
    }

    @Test
    @DisplayName("R-3: the survivors of the one changed line are hints; errorCount stays 0 and there is no survivorsInChangedLines")
    void r3ASurvivorIsAHintAndNeverAnError() throws Exception {
        CoverageMutationChangedLinesTest.initRepository(project);
        CoverageMutationChangedLinesTest.changeMinus(project);

        Map<String, Object> data = mutation();

        assertEquals(null, data.get("state"), "PIT must produce a result; got: " + data.get("note") + " stderr: " + data.get("stderrTail"));
        List<Map<String, Object>> hints = rows(data.get("hints"));
        assertFalse(hints.isEmpty(), "the test asserts nothing, so the changed line has survivors, and they are hints; got: " + data);
        for (Map<String, Object> hint : hints) {
            assertTrue(String.valueOf(hint.get("symbol")).startsWith("com.example.cov.Lines#"), "a hint names its symbol; got: " + hint);
            assertEquals(MINUS_LINE, ((Number) hint.get("line")).intValue(), "a hint sits on the changed line; got: " + hint);
            assertFalse(String.valueOf(hint.get("mutator")).isBlank(), "a hint names its mutator; got: " + hint);
        }
        assertEquals(0, ((Number) data.get("errorCount")).intValue(), "a survivor was counted as an error; got: " + data);
        assertEquals(rows(data.get("survivors")), hints, "survivors lists the same rows as hints; got: " + data);
        assertFalse(data.containsKey("survivorsInChangedLines"), "the old key is gone; got: " + data);
    }

    @Test
    @DisplayName("R-3b: a folder that is not a git repository runs every mutant, judged as the whole class; all survivors are hints and none is counted")
    void r3bWithoutAGitRepositoryEveryMutantIsAHint() {
        Map<String, Object> data = mutation();

        assertEquals(null, data.get("state"), "PIT must produce a result; got: " + data.get("note") + " stderr: " + data.get("stderrTail"));
        assertTrue(String.valueOf(data.get("judged")).startsWith("whole class (the changed lines could not be read"), "got: " + data);
        List<Map<String, Object>> hints = rows(data.get("hints"));
        assertFalse(hints.isEmpty(), "every mutant ran and survived, so there are hints; got: " + data);
        assertTrue(hints.stream().map(hint -> ((Number) hint.get("line")).intValue()).anyMatch(line -> line != MINUS_LINE),
            "with no readable diff the hints are not limited to one line; got: " + hints);
        assertEquals(0, ((Number) data.get("errorCount")).intValue(), "a survivor was counted as an error; got: " + data);
        assertEquals(rows(data.get("survivors")), hints, "got: " + data);
    }

    private Map<String, Object> mutation() {
        ObjectNode args = om.createObjectNode();
        args.put("action", "coverage_mutation");
        args.putArray("targetClasses").add("com.example.cov.Lines");
        args.putArray("targetTests").add("com.example.cov.LinesTest");
        args.put("timeoutSeconds", 300);
        args.put("diff", "worktree");
        ToolResponse r = tool.execute(args);
        assertTrue(r.isSuccess(), "mutation run failed: " + r.getError());
        return map(r.getData());
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> rows(Object o) {
        return o == null ? List.of() : (List<Map<String, Object>>) o;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> map(Object o) {
        return (Map<String, Object>) o;
    }
}
