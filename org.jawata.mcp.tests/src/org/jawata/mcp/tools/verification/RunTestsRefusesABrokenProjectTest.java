package org.jawata.mcp.tools.verification;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.eclipse.core.resources.IResource;
import org.eclipse.core.runtime.CoreException;
import org.eclipse.core.runtime.NullProgressMonitor;
import org.jawata.resident.workspace.JdtServiceImpl;
import org.jawata.mcp.fixtures.TestProjectHelper;
import org.jawata.mcp.models.ErrorInfo;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.mcp.tools.RunTestsTool;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * S19 dogfood, 2026-10-21: {@code run_tests} on a project that does not compile answered
 * {@code INVALID_PARAMETER} with the hint "Check the tool's inputSchema", although every argument
 * was valid. The project's own state is what declined, so the refusal is a precondition, named.
 */
class RunTestsRefusesABrokenProjectTest {

    @RegisterExtension
    TestProjectHelper helper = new TestProjectHelper();

    @Test
    void aProjectThatDoesNotCompileIsAPreconditionNotABadArgument() throws Exception {
        JdtServiceImpl service = brokenCoverageTarget();

        ObjectNode args = new ObjectMapper().createObjectNode();
        ObjectNode scope = args.putObject("scope");
        scope.put("kind", "class");
        scope.put("typeName", "com.example.cov.CoveredTest");
        ToolResponse response = new RunTestsTool(() -> service, new org.jawata.mcp.java.JavaProvider(() -> service)::testRuntime).execute(args);

        assertRefusedAsNotCompiling(response);
    }

    /**
     * 28h-bugfixes H27 (a), his design of 2026-12-05: a file that does not compile blocks only the tests that reach it. A run of a class
     * that never touches the broken file runs, and its answer names the file it ignored; the run above, whose class reaches the broken
     * file, stays refused.
     */
    @Test
    @SuppressWarnings("unchecked")
    void aBrokenFileTheTestsDoNotReachDoesNotBlockTheRun() throws Exception {
        JdtServiceImpl service = helper.loadProjectCopy("coverage-target");
        Path unrelated = service.getProjectRoot().resolve("src/main/java/com/example/cov/NeverLoaded.java");
        Files.writeString(unrelated, Files.readString(unrelated) + "\nclass BrokenByAnotherWriterH27 { int y = undefinedName; }\n");
        service.getJavaProject().getProject().refreshLocal(IResource.DEPTH_INFINITE, new NullProgressMonitor());

        ObjectNode args = new ObjectMapper().createObjectNode();
        ObjectNode scope = args.putObject("scope");
        scope.put("kind", "class");
        scope.put("typeName", "com.example.cov.CoveredTest");
        ToolResponse response = new RunTestsTool(() -> service, new org.jawata.mcp.java.JavaProvider(() -> service)::testRuntime).execute(args);

        assertTrue(response.isSuccess(), "an unrelated broken file blocked the run: " + response.getError());
        java.util.Map<String, Object> data = (java.util.Map<String, Object>) response.getData();
        assertTrue(String.valueOf(data.get("filesThatDoNotCompileIgnored")).contains("NeverLoaded.java"),
            "the answer does not name the broken file it ignored: " + data.keySet());
        assertTrue(((Number) ((java.util.Map<String, Object>) data.get("summary")).get("passed")).intValue() > 0,
            "the run ran nothing: " + data.get("summary"));
    }

    /** The mutation path runs the same build check before PIT starts, and refused the same wrong way. */
    @Test
    void mutationOnAProjectThatDoesNotCompileIsAPreconditionToo() throws Exception {
        JdtServiceImpl service = brokenCoverageTarget();

        ObjectNode args = new ObjectMapper().createObjectNode();
        args.put("action", "coverage_mutation");
        args.putArray("targetClasses").add("com.example.cov.Covered");
        args.putArray("targetTests").add("com.example.cov.CoveredTest");
        ToolResponse response = new RunTestsTool(() -> service, new org.jawata.mcp.java.JavaProvider(() -> service)::testRuntime).execute(args);

        assertRefusedAsNotCompiling(response);
    }

    private JdtServiceImpl brokenCoverageTarget() throws CoreException, IOException {
        JdtServiceImpl service = helper.loadProjectCopy("coverage-target");
        Path src = service.getProjectRoot().resolve("src/main/java/com/example/cov/Covered.java");
        Files.writeString(src, Files.readString(src).replace("return x + 1;", "return undefinedName + 1;"));
        service.getJavaProject().getProject().refreshLocal(IResource.DEPTH_INFINITE, new NullProgressMonitor());
        return service;
    }

    private void assertRefusedAsNotCompiling(ToolResponse response) {
        assertFalse(response.isSuccess(), "a project that does not compile cannot be tested");
        ErrorInfo error = response.getError();
        assertEquals(ErrorInfo.PRECONDITION_NOT_MET, error.getCode(),
            "every argument was valid, so the refusal must not be INVALID_PARAMETER: " + error.getMessage());
        assertEquals("PROJECT_DOES_NOT_COMPILE", error.getReason(), "the reason is named for a caller");
        assertTrue(error.getMessage().contains("compile error"), "the message still says what failed: " + error.getMessage());
    }
}
