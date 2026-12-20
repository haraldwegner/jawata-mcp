package org.jawata.mcp.tools.verification;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.jawata.mcp.fixtures.TestProjectHelper;
import org.jawata.mcp.java.JavaBuildVerdict;
import org.jawata.mcp.java.JavaProvider;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.mcp.tools.CompileWorkspaceTool;
import org.jawata.resident.workspace.JdtServiceImpl;
import org.jawata.resident.workspace.OwnedReconciler;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * E2 of the engine repair of checkpoint C1.1-6 (audit F4): the deleted-file loop of {@code OwnedReconciler#syncBeforeCall} has its own
 * effects. The first test pins the end behaviour: a file deleted outside the engine leaves its dependent unresolved, that is, before the
 * delete the dependent has no ERROR row, and after it the NEXT compile_workspace call reports an ERROR row for the dependent that names the
 * deleted type. It makes no assertion on the deleted file's handle (that assertion could not be made in the headless workspace, repair
 * evidence F4). The second test guards the loop itself: after a source file was deleted outside the engine, the reconciler's sync reports
 * that it refreshed a file, built a project and ran a FULL build.
 */
class ADeletedFileLeavesItsDependentUnresolvedTest {

    @RegisterExtension
    TestProjectHelper helper = new TestProjectHelper();

    private final ObjectMapper mapper = new ObjectMapper();
    private JdtServiceImpl service;
    private CompileWorkspaceTool compile;

    private void wire() throws Exception {
        service = helper.loadProjectCopy("simple-maven");
        compile = new CompileWorkspaceTool(() -> service, () -> new JavaBuildVerdict(service), () -> new OwnedReconciler(() -> service));
    }

    private Path root() {
        return service.allProjects().iterator().next().projectRoot();
    }

    private Map<String, Object> compileNow() throws Exception {
        ToolResponse r = compile.execute(mapper.createObjectNode());
        assertTrue(r.isSuccess(), "compile_workspace must answer; got: " + r.getError());
        @SuppressWarnings("unchecked")
        Map<String, Object> data = (Map<String, Object>) r.getData();
        return data;
    }

    /** True iff some ERROR row names a file ending with {@code fileName} and, in its text, {@code text} (empty matches any row). */
    @SuppressWarnings("unchecked")
    private static boolean errorIn(Map<String, Object> data, String fileName, String text) {
        List<Map<String, Object>> diagnostics = (List<Map<String, Object>>) data.get("diagnostics");
        if (diagnostics == null) {
            return false;
        }
        return diagnostics.stream().anyMatch(d ->
            "ERROR".equals(d.get("severity"))
                && String.valueOf(d.get("filePath")).endsWith(fileName)
                && String.valueOf(d).contains(text));
    }

    @Test
    @DisplayName("E2 (audit F4): a file deleted outside the engine leaves its dependent unresolved: the next compile reports an error for the dependent that names the deleted type")
    void aDeletedFileLeavesItsDependentUnresolved() throws Exception {
        wire();
        Path a = root().resolve("src/main/java/com/example/ZzDepA.java");
        Path b = root().resolve("src/main/java/com/example/ZzDepB.java");
        compileNow(); // the baseline call

        Files.writeString(a, "package com.example;\npublic class ZzDepA {\n}\n");
        Files.writeString(b, "package com.example;\npublic class ZzDepB {\n    ZzDepA a;\n}\n");
        Map<String, Object> before = compileNow();
        assertFalse(errorIn(before, "ZzDepB.java", ""),
            "CONTROL: with ZzDepA on disk, the dependent ZzDepB.java has no error; diagnostics=" + before.get("diagnostics"));

        Files.delete(a);

        Map<String, Object> after = compileNow();
        assertTrue(errorIn(after, "ZzDepB.java", "ZzDepA"),
            "after ZzDepA.java was deleted outside the engine, the next compile_workspace reports ZzDepB.java's unresolved ZzDepA as an error; diagnostics="
                + after.get("diagnostics"));
    }

    @Test
    @DisplayName("E2 (audit F4): the reconciler's sync after a source file was deleted outside the engine refreshes a file, builds a project, and runs a FULL build")
    void aDeletedSourceFileIsRefreshedAndBuiltFully() throws Exception {
        wire();
        Path a = root().resolve("src/main/java/com/example/ZzDepA.java");
        Path b = root().resolve("src/main/java/com/example/ZzDepB.java");
        OwnedReconciler sync = new OwnedReconciler(() -> service);
        sync.syncBeforeCall(new JavaProvider().sourceExtensions()); // the baseline

        Files.createDirectories(a.getParent());
        Files.writeString(a, "package com.example;\npublic class ZzDepA {\n}\n");
        Files.writeString(b, "package com.example;\npublic class ZzDepB {\n    ZzDepA a;\n}\n");
        org.jawata.spi.host.SyncReport added = sync.syncBeforeCall(new JavaProvider().sourceExtensions());
        assertTrue(added.reconciled(), "CONTROL: the sync that sees the two added files reconciles them; report=" + added);

        Files.delete(a);

        org.jawata.spi.host.SyncReport report = sync.syncBeforeCall(new JavaProvider().sourceExtensions());
        assertTrue(report.refreshedFiles() >= 1, "the deleted ZzDepA.java is refreshed by the loop; report=" + report);
        assertTrue(report.builtProjects() >= 1, "the project of the deleted file is built; report=" + report);
        assertTrue(report.fullBuild(), "a deleted source file makes the pass a FULL build; report=" + report);
    }
}
