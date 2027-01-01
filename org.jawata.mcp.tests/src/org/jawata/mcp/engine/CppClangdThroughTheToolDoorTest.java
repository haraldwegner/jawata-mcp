package org.jawata.mcp.engine;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.lang.reflect.Constructor;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.Enumeration;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Supplier;
import java.util.stream.Stream;

import org.jawata.cpp.CppProvider;
import org.jawata.mcp.ResidentDegradationTestHooks;
import org.jawata.mcp.contract.FakeHost;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.osgi.framework.Bundle;
import org.osgi.framework.FrameworkUtil;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * Proves the clangd lifecycle through the project tool: the clangd of an added project is a child of this JVM and ends with the project (D1).
 * Loading a sample with no clangd, or with one older than 20, is refused with the sentence that names the case (D7).
 */
class CppClangdThroughTheToolDoorTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static final String NO_CLANGD = "No clangd is installed; jawata needs clangd 20 or newer for C++.";

    @TempDir
    Path scratch;

    private FakeHost host;
    private JawataEngine engine;

    @BeforeEach
    void assembleOverAHostThatServesNoJava() {
        host = new FakeHost(scratch.resolve("engine"), Map.of(
            SettingKeys.EXPERIENCE_STORE.name(), "memory",
            SettingKeys.EMBED_DISABLED.name(), "true"));
        engine = JawataEngine.assemble(host);
    }

    @AfterEach
    void stopTheEngine() {
        engine.stop();
        EngineEnvironment.hostedBy(null, null);
        EngineState.current().reset();
        ResidentDegradationTestHooks.clear();
        org.jawata.mcp.knowledge.EmbeddingServiceTestHooks.forgetTheSharedService();
    }

    @Test
    void theClangdOfAnAddedProjectIsAChildOfTheEnginesPidAndEndsWithTheProject() throws Exception {
        Path root = copySample();
        CppProvider provider = new CppProvider();
        engine.whiteboard().bindProvider(provider);
        String needle = root.toString();
        String key = null;
        try {
            key = addProjectKey(root);
            List<String> alive = pollChildren(needle, true);
            assertFalse(alive.isEmpty(), () -> "no clangd child of this JVM names the sample root after the add; children: " + childrenListing());
            removeProject(key);
            key = null;
            List<String> left = pollChildren(needle, false);
            assertTrue(left.isEmpty(), "a clangd child of this JVM remains after the remove: " + left);
        } finally {
            if (key != null) {
                removeProject(key);
            }
            engine.whiteboard().unbindProvider(provider);
            assertTrue(pollChildren(needle, false).isEmpty(), "a clangd of the copied sample is still alive");
            deleteTree(root);
        }
    }

    @Test
    void loadingTheSampleWithNoClangdAnswersTheNoClangdSentence() throws Exception {
        Path root = copySample();
        Path empty = Files.createDirectories(scratch.resolve("empty-path"));
        CppProvider provider = providerWithPath(empty.toString());
        engine.whiteboard().bindProvider(provider);
        try {
            var answer = engine.api().tools().callTool("project",
                JSON.createObjectNode().put("action", "add").put("projectPath", root.toString()));
            assertFalse(answer.isSuccess(), "the add of the sample is not a success when no clangd is installed");
            String error = String.valueOf(answer.getError());
            assertTrue(error.contains(NO_CLANGD), "the error holds the sentence; got: " + error);
            assertTrue(pollChildren(root.toString(), false).isEmpty(), "a clangd child names the sample root");
        } finally {
            engine.whiteboard().unbindProvider(provider);
            deleteTree(root);
        }
    }

    @Test
    void loadingTheSampleWithAClangdOlderThan20AnswersTheVersionSentence() throws Exception {
        Path root = copySample();
        Path bin = Files.createDirectories(scratch.resolve("old-path"));
        // A launcher the host can spawn: a clangd.cmd on Windows (CRLF lines, as the stand-in launchers of the C++ tests),
        // an extensionless script elsewhere. It answers --version only, so no Java program stands behind it.
        boolean windows = System.getProperty("os.name", "").startsWith("Windows");
        Path stub = bin.resolve(windows ? "clangd.cmd" : "clangd");
        Files.writeString(stub, windows
            ? "@echo off\r\nif \"%~1\"==\"--version\" (\r\n  echo clangd version 19.1.0\r\n  exit /b 0\r\n)\r\nexit /b 1\r\n"
            : "#!/bin/sh\n"
                + "if [ \"$1\" = \"--version\" ]; then echo \"clangd version 19.1.0\"; exit 0; fi\n"
                + "exit 1\n");
        assertTrue(stub.toFile().setExecutable(true), "the stand-in clangd is executable");
        CppProvider provider = providerWithPath(bin.toString());
        engine.whiteboard().bindProvider(provider);
        try {
            var answer = engine.api().tools().callTool("project",
                JSON.createObjectNode().put("action", "add").put("projectPath", root.toString()));
            assertFalse(answer.isSuccess(), "the add of the sample is not a success with a clangd older than 20");
            String error = String.valueOf(answer.getError());
            assertTrue(error.contains("The installed clangd is version 19.1.0 at "), "the error names the version; got: " + error);
            assertTrue(error.contains("; jawata needs 20 or newer."), "the error names the minimum; got: " + error);
            assertTrue(error.contains(stub.toString()), "the error names the stub path; got: " + error);
            assertTrue(pollChildren(root.toString(), false).isEmpty(), "a clangd child names the sample root");
        } finally {
            engine.whiteboard().unbindProvider(provider);
            deleteTree(root);
        }
    }

    /** The package-private CppProvider(Supplier) constructor, reached by reflection so that CppProvider stays unchanged. */
    private static CppProvider providerWithPath(String path) throws Exception {
        Constructor<CppProvider> constructor = CppProvider.class.getDeclaredConstructor(Supplier.class);
        constructor.setAccessible(true);
        Supplier<String> supplier = () -> path;
        return constructor.newInstance(supplier);
    }

    private String addProjectKey(Path root) throws Exception {
        var answer = engine.api().tools().callTool("project",
            JSON.createObjectNode().put("action", "add").put("projectPath", root.toString()));
        assertTrue(answer.isSuccess(), "the project tool loads the copied sample; got: " + answer.getError());
        return String.valueOf(((Map<?, ?>) answer.getData()).get("projectKey"));
    }

    private void removeProject(String key) throws Exception {
        ObjectNode arguments = JSON.createObjectNode().put("action", "remove").put("projectKey", key);
        var removed = engine.api().tools().callTool("project", arguments);
        assertTrue(removed.isSuccess(), "the project tool removes the copied sample; got: " + removed.getError());
    }

    /**
     * The clangd descendants of this JVM whose command line names the root and the word clangd. Descendants, not children:
     * on Windows a clangd.cmd launcher (cmd.exe) can sit between this JVM and clangd, and the root is named in the
     * compile-commands-dir argument, which clangd's command line holds in the form production gave it.
     */
    private static List<String> clangdChildren(String needle) {
        return ProcessHandle.current().descendants()
            .filter(process -> process.info().command().orElse("").contains("clangd")
                || process.info().commandLine().orElse("").contains("clangd"))
            .map(process -> process.pid() + " " + commandLineOf(process))
            .filter(line -> line.contains("clangd") && commandLineNamesRoot(line, needle))
            .toList();
    }

    /**
     * The process's command line. The JDK gives it on Linux and macOS; on Windows it gives only the program path, so
     * there the command line is asked of Windows itself (Win32_Process through PowerShell), which holds the arguments.
     */
    private static String commandLineOf(ProcessHandle process) {
        String line = process.info().commandLine().orElse("");
        if (!line.isEmpty() || !System.getProperty("os.name").toLowerCase().contains("win")) {
            return line;
        }
        // PowerShell by its full path: the search path a test run carries need not hold System32\WindowsPowerShell
        String systemRoot = System.getenv().getOrDefault("SystemRoot", "C:\\Windows");
        Path powershell = Path.of(systemRoot, "System32", "WindowsPowerShell", "v1.0", "powershell.exe");
        try {
            Process query = new ProcessBuilder(Files.isRegularFile(powershell) ? powershell.toString() : "powershell", "-NoProfile",
                "-NonInteractive", "-Command", "(Get-CimInstance Win32_Process -Filter 'ProcessId=" + process.pid() + "').CommandLine")
                .redirectErrorStream(true).start();
            query.getOutputStream().close();
            String text = new String(query.getInputStream().readAllBytes()).strip();
            query.waitFor();
            return text;
        } catch (IOException e) {
            return "the query of Windows failed: " + e.getMessage();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return "";
        }
    }

    /** Every child process of this JVM, with its command, command line and arguments, or the word absent for each. */
    private static String childrenListing() {
        return ProcessHandle.current().descendants()
            .map(process -> "pid " + process.pid()
                + " command " + process.info().command().orElse("absent")
                + " commandLine " + process.info().commandLine().orElse("absent")
                + " arguments " + process.info().arguments().map(args -> String.join(" | ", args)).orElse("absent")
                + " asked of the system " + commandLineOf(process))
            .toList()
            .toString();
    }

    /** Polls up to ten seconds until the clangd children are present (wantSome) or gone (not wantSome); returns what it saw last. */
    private static List<String> pollChildren(String needle, boolean wantSome) throws InterruptedException {
        long deadline = System.currentTimeMillis() + 10_000;
        List<String> found;
        while (true) {
            found = clangdChildren(needle);
            if (found.isEmpty() != wantSome || System.currentTimeMillis() > deadline) {
                return found;
            }
            Thread.sleep(200);
        }
    }

    /** The copied sample, its compile database written by hand as CppRenameToolTest does. */
    private static Path copySample() throws IOException {
        Bundle bundle = FrameworkUtil.getBundle(CppProvider.class);
        if (bundle == null) {
            throw new IllegalStateException("the sample is read only inside the framework: CppProvider has no bundle");
        }
        Enumeration<URL> entries = bundle.findEntries("/sample", "*", true);
        if (entries == null) {
            throw new IllegalStateException("the bundle holds no /sample folder");
        }
        Path root = Files.createTempDirectory("jawata-clangd-door-").toRealPath();
        String marker = "/sample/";
        while (entries.hasMoreElements()) {
            URL url = entries.nextElement();
            String path = url.getPath();
            int at = path.indexOf(marker);
            if (at < 0) {
                continue;
            }
            String relative = path.substring(at + marker.length());
            if (relative.isEmpty() || relative.endsWith("/")) {
                continue;
            }
            Path target = root.resolve(relative);
            Files.createDirectories(target.getParent());
            try (InputStream in = url.openStream()) {
                Files.copy(in, target);
            }
        }
        writeCompileDatabase(root);
        return root;
    }

    private static void writeCompileDatabase(Path root) throws IOException {
        SampleCompileDatabase.write(root);
    }

    private static void deleteTree(Path root) throws IOException {
        if (!Files.exists(root)) {
            return;
        }
        try (Stream<Path> walk = Files.walk(root)) {
            walk.sorted(Comparator.reverseOrder()).forEach(path -> {
                try {
                    Files.delete(path);
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            });
        }
    }

    /**
     * True when the command line names the root, after both are written with forward slashes (clangd is started with the
     * Windows form of a path on Windows, and a test may hold the same path with slashes) and, on Windows only, folded to
     * lower case. The root must end where a path segment or an argument ends, so a folder "sample2" does not name "sample".
     */
    static boolean commandLineNamesRoot(String commandLine, String root) {
        String line = normaliseForMatch(commandLine);
        String wanted = normaliseForMatch(root);
        if (wanted.isEmpty()) {
            return false;
        }
        int from = 0;
        while (true) {
            int at = line.indexOf(wanted, from);
            if (at < 0) {
                return false;
            }
            int end = at + wanted.length();
            if (end == line.length() || "/ \"'".indexOf(line.charAt(end)) >= 0) {
                return true;
            }
            from = at + 1;
        }
    }

    private static String normaliseForMatch(String text) {
        String slashed = text.replace('\\', '/');
        return "\\".equals(System.getProperty("file.separator")) ? slashed.toLowerCase(Locale.ROOT) : slashed;
    }

    @Test
    void aWindowsCommandLineWithBackslashesNamesTheRootWrittenWithBackslashes() {
        String commandLine = "C:\\Program Files\\LLVM\\bin\\clangd.exe --compile-commands-dir=C:\\Users\\r\\sample\\build";
        assertTrue(commandLineNamesRoot(commandLine, "C:\\Users\\r\\sample"),
            "a command line with backslashes names the root written with backslashes");
    }

    @Test
    void aWindowsCommandLineWithBackslashesNamesTheRootWrittenWithForwardSlashes() {
        String commandLine = "C:\\Program Files\\LLVM\\bin\\clangd.exe --compile-commands-dir=C:\\Users\\r\\sample\\build";
        assertTrue(commandLineNamesRoot(commandLine, "C:/Users/r/sample"),
            "a command line with backslashes names the root written with forward slashes");
    }

    @Test
    void aCommandLineNamingAnotherFolderDoesNotNameTheRoot() {
        String commandLine = "C:\\Program Files\\LLVM\\bin\\clangd.exe --compile-commands-dir=C:\\Users\\r\\other\\build";
        assertFalse(commandLineNamesRoot(commandLine, "C:\\Users\\r\\sample"),
            "a command line that names another folder does not name the root");
    }
}
