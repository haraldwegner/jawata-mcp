package org.jawata.cpp;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

import org.jawata.spi.lang.LoadedWorkspace;
import org.junit.jupiter.api.Test;

/**
 * Sprint 35a M8 slice C2a: CppProvider answers its workspace, and deactivating it ends every clangd it started.
 * The stand-in clangd is a folder under /tmp; the real PATH is never read or changed.
 */
class CppProviderWorkspaceTest {

    @Test
    void theWorkspaceAnswersWhileNoProjectIsLoaded() {
        CppProvider provider = new CppProvider(() -> "");
        Optional<LoadedWorkspace> workspace = provider.workspace(null);
        assertTrue(workspace.isPresent(), "the C++ provider answers a workspace before any project is loaded");
        assertTrue(workspace.get().projects().isEmpty(), "no project is held yet");
    }

    @Test
    void theSameWorkspaceAnswersEachAsk() {
        CppProvider provider = new CppProvider(() -> "");
        assertSame(provider.workspace(null).get(), provider.workspace(null).get());
    }

    @Test
    void deactivatingEndsEveryClangdItStarted() throws Exception {
        ClangdStubFolder stub = ClangdStubFolder.make("clangd version 20.1.0");
        Path root = Files.createTempDirectory(Path.of("/tmp"), "jawata-cpp-proj-");
        Files.writeString(root.resolve("compile_commands.json"),
            "[{\"directory\":\"" + root + "\",\"file\":\"" + root.resolve("a.cpp") + "\",\"command\":\"c++ -c a.cpp\"}]");
        CppProvider provider = new CppProvider(stub::pathValue);
        long pid = -1;
        try {
            Optional<LoadedWorkspace> workspace = provider.workspace(null);
            assertTrue(workspace.isPresent(), "the C++ provider answers a workspace");
            CppWorkspace held = (CppWorkspace) workspace.get();
            String key = held.addProjectAt(root).key();
            pid = held.session(key).get().pid();
            provider.deactivate();
            assertFalse(ProcessHandle.of(pid).map(ProcessHandle::isAlive).orElse(false),
                "the clangd the provider started is no longer alive after deactivation");
        } finally {
            long recorded = pid;
            if (recorded >= 0) {
                ProcessHandle.of(recorded).ifPresent(h -> {
                    if (h.isAlive()) {
                        h.destroyForcibly();
                    }
                });
            }
        }
    }
}
