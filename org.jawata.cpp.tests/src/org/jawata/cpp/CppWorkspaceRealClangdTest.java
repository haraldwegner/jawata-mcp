package org.jawata.cpp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import org.jawata.spi.lang.LoadedWorkspace.ProjectInfo;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Sprint 35a M8 slice E1: the plan check of design 5.2 against the REAL clangd on this machine.
 * The engine's PATH is the machine's own; the editor clangd and the positive control are started
 * by the test itself and stopped only through their own Process handles.
 */
class CppWorkspaceRealClangdTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static ClangdInstall realInstall() {
        ClangdInstall install = ClangdInstall.find(System.getenv("PATH")).install();
        if (install == null || install.major() < 20) {
            fail("no clangd >= 20 on the machine");
        }
        return install;
    }

    private static Process editorProcess(ClangdInstall install, SampleCopy copy) throws IOException {
        Path compileDir = copy.root().resolve("build");
        return new ProcessBuilder(install.executable().toString(), "--compile-commands-dir=" + compileDir)
            .redirectError(ProcessBuilder.Redirect.DISCARD)
            .start();
    }

    private static int readOne(Process editor) {
        try {
            return editor.getInputStream().read();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    void aRealClangdOfTwentyOrNewerLoadsTheSampleAndAnswersItsInfo() throws Exception {
        realInstall();
        SampleCopy copy = SampleCopy.fresh();
        CppWorkspace workspace = null;
        try {
            copy.configure();
            workspace = new CppWorkspace(() -> System.getenv("PATH"));
            ProjectInfo info = workspace.addProjectAt(copy.root());
            assertEquals("cmake", info.buildSystem());
            assertTrue(info.sourceFileCount() > 0, "the sample holds source files");
            ClangdSession session = workspace.session(info.key()).orElseThrow();
            assertTrue(session.alive(), "the project's clangd is alive");
        } finally {
            if (workspace != null) {
                workspace.close();
            }
            copy.delete();
        }
    }

    @Test
    void theClangdOfTheWorkspaceIsAChildOfThisJvmAndEndsWithTheWorkspace() throws Exception {
        realInstall();
        SampleCopy copy = SampleCopy.fresh();
        CppWorkspace workspace = null;
        ProcessHandle clangd = null;
        try {
            copy.configure();
            workspace = new CppWorkspace(() -> System.getenv("PATH"));
            ProjectInfo info = workspace.addProjectAt(copy.root());
            ClangdSession session = workspace.session(info.key()).orElseThrow();
            clangd = ProcessHandle.of(session.pid()).orElseThrow();
            assertEquals(ProcessHandle.current().pid(), clangd.parent().orElseThrow().pid(),
                "the clangd is a child of this JVM");
            workspace.close();
            clangd.onExit().get(10, TimeUnit.SECONDS);
            assertFalse(clangd.isAlive(), "the clangd ended with the workspace");
        } finally {
            if (workspace != null) {
                workspace.close();
            }
            if (clangd != null && clangd.isAlive()) {
                clangd.destroyForcibly();
            }
            copy.delete();
        }
    }

    @Test
    void aSecondEditorClangdOnTheSampleReceivesNothingFromTheEngine() throws Exception {
        ClangdInstall install = realInstall();
        SampleCopy copy = SampleCopy.fresh();
        CppWorkspace workspace = null;
        Process editor = null;
        try {
            copy.configure();
            workspace = new CppWorkspace(() -> System.getenv("PATH"));
            ProjectInfo info = workspace.addProjectAt(copy.root());
            ClangdSession session = workspace.session(info.key()).orElseThrow();
            editor = editorProcess(install, copy);
            JsonNode params = JSON.createObjectNode().put("query", "area");
            session.request("workspace/symbol", params, Duration.ofSeconds(30));
            assertEquals(0, editor.getInputStream().available(), "the editor clangd produced no output");
            assertTrue(editor.isAlive(), "the editor clangd is still alive");
            assertNotEquals(session.pid(), editor.pid(), "the editor is not the engine's clangd");
        } finally {
            if (editor != null) {
                editor.destroyForcibly();
            }
            if (workspace != null) {
                workspace.close();
            }
            copy.delete();
        }
    }

    @Test
    void aSecondEditorClangdAnswersAnInitializeFrameSoTheMeasureCanFail() throws Exception {
        ClangdInstall install = realInstall();
        SampleCopy copy = SampleCopy.fresh();
        Process editor = null;
        try {
            copy.configure();
            editor = editorProcess(install, copy);
            byte[] body = ("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\","
                + "\"params\":{\"processId\":null,\"rootUri\":null,\"capabilities\":{}}}").getBytes(StandardCharsets.UTF_8);
            OutputStream stdin = editor.getOutputStream();
            stdin.write(("Content-Length: " + body.length + "\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
            stdin.write(body);
            stdin.flush();
            Process probe = editor;
            int first = CompletableFuture.supplyAsync(() -> readOne(probe)).get(20, TimeUnit.SECONDS);
            assertNotEquals(-1, first, "the editor clangd answered the initialize frame with bytes");
        } finally {
            if (editor != null) {
                editor.destroyForcibly();
            }
            copy.delete();
        }
    }
}
