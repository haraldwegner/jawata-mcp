package org.jawata.mcp.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.jawata.cpp.CppProvider;
import org.jawata.mcp.ResidentDegradationTestHooks;
import org.jawata.mcp.contract.FakeHost;
import org.jawata.mcp.fixtures.TestProjectHelper;
import org.jawata.mcp.java.JavaProvider;
import org.jawata.resident.workspace.JdtServiceImpl;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;
import org.osgi.framework.Bundle;
import org.osgi.framework.FrameworkUtil;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * The Java provider and the C++ provider bound in one engine: rename_symbol called by name renames a Java place and a C++
 * place, each kept as its own language answers it, and a C++ rename that breaks the compile is refused with Java bound too.
 */
class CppRenameBesideJavaToolTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    /** The four files the rename of Shape::area touches. */
    private static final String[] FOUR = {
        "include/geometry/shape.hpp", "src/circle.cpp", "src/report.cpp", "src/square.cpp"
    };

    private static final String SHAPE = "include/geometry/shape.hpp";

    @TempDir
    Path scratch;

    @RegisterExtension
    TestProjectHelper helper = new TestProjectHelper();

    private JawataEngine engine;
    private JdtServiceImpl service;
    private Path helloWorldFile;
    private Path cppRoot;
    private String cppKey;
    private CppProvider cppProvider;

    @BeforeEach
    void assembleWithBothLanguagesBound() throws Exception {
        FakeHost host = new FakeHost(scratch.resolve("engine"), Map.of(
            SettingKeys.EXPERIENCE_STORE.name(), "memory",
            SettingKeys.EMBED_DISABLED.name(), "true"));
        engine = JawataEngine.assemble(host);
        service = helper.loadProject("simple-maven");
        helloWorldFile = helper.getFixturePath("simple-maven").resolve("src/main/java/com/example/HelloWorld.java");
        engine.whiteboard().bindProvider(new JavaProvider(() -> service));
        cppProvider = new CppProvider();
        engine.whiteboard().bindProvider(cppProvider);
        cppRoot = copySample();
        var answer = engine.api().tools().callTool("project",
            JSON.createObjectNode().put("action", "add").put("projectPath", cppRoot.toString()));
        assertTrue(answer.isSuccess(), "the project tool loads the copied sample; got: " + answer.getError());
        cppKey = String.valueOf(((Map<?, ?>) answer.getData()).get("projectKey"));
    }

    @AfterEach
    void stopTheEngine() throws Exception {
        if (cppKey != null) {
            engine.api().tools().callTool("project", JSON.createObjectNode().put("action", "remove").put("projectKey", cppKey));
        }
        if (cppProvider != null) {
            engine.whiteboard().unbindProvider(cppProvider);
        }
        if (cppRoot != null) {
            deleteTree(cppRoot);
        }
        engine.stop();
        EngineEnvironment.hostedBy(null, null);
        EngineState.current().reset();
        ResidentDegradationTestHooks.clear();
        org.jawata.mcp.knowledge.EmbeddingServiceTestHooks.forgetTheSharedService();
    }

    @Test
    void theJavaRenameIsAppliedAndItsAnswerHasNoFilesEntry() throws Exception {
        var answer = engine.api().tools().callTool("rename_symbol", javaRename("Greeting"));
        assertTrue(answer.isSuccess(), "the Java rename is kept; got: " + answer.getError());
        Map<?, ?> data = (Map<?, ?>) answer.getData();
        assertEquals(Boolean.TRUE, data.get("applied"), "applied");
        assertFalse(data.containsKey("files"), "the Java answer has no top-level files entry");
        assertTrue(Files.notExists(helloWorldFile), "the type's file HelloWorld.java is gone");
        Path greeting = helloWorldFile.resolveSibling("Greeting.java");
        assertTrue(Files.readString(greeting).contains("class Greeting"), "Greeting.java holds the renamed class");
    }

    @Test
    void theCppRenameOfShapeAreaIsKeptWithTheFourFilesChanged() throws Exception {
        var answer = engine.api().tools().callTool("rename_symbol", cppRename("diameter"));
        assertTrue(answer.isSuccess(), "the C++ rename is kept; got: " + answer.getError());
        for (String relative : FOUR) {
            assertTrue(Files.readString(cppRoot.resolve(relative)).contains("diameter"), relative + " holds the new name");
        }
    }

    @Test
    void theJavaAndTheCppRenameAnswerTheSameAppliedTrue() throws Exception {
        var javaAnswer = engine.api().tools().callTool("rename_symbol", javaRename("Greeting"));
        var cppAnswer = engine.api().tools().callTool("rename_symbol", cppRename("diameter"));
        assertTrue(javaAnswer.isSuccess(), "the Java rename is kept; got: " + javaAnswer.getError());
        assertTrue(cppAnswer.isSuccess(), "the C++ rename is kept; got: " + cppAnswer.getError());
        Map<?, ?> javaData = (Map<?, ?>) javaAnswer.getData();
        Map<?, ?> cppData = (Map<?, ?>) cppAnswer.getData();
        assertEquals(Boolean.TRUE, javaData.get("applied"), "the Java answer's applied");
        assertEquals(Boolean.TRUE, cppData.get("applied"), "the C++ answer's applied");
        assertEquals(javaData.get("applied"), cppData.get("applied"), "the Java and the C++ applied agree");
    }

    @Test
    void bothRenamesChangeTheirOwnFilesAndNoOtherFileOfEitherProject() throws Exception {
        Path javaRoot = helper.getFixturePath("simple-maven");
        Map<String, byte[]> javaBefore = snapshot(javaRoot);
        Map<String, byte[]> cppBefore = snapshot(cppRoot);
        assertTrue(engine.api().tools().callTool("rename_symbol", javaRename("Greeting")).isSuccess(), "the Java rename");
        assertTrue(engine.api().tools().callTool("rename_symbol", cppRename("diameter")).isSuccess(), "the C++ rename");
        Map<String, byte[]> javaAfter = snapshot(javaRoot);
        String relHello = key(javaRoot, helloWorldFile);
        String relGreeting = key(javaRoot, helloWorldFile.resolveSibling("Greeting.java"));
        assertFalse(javaAfter.containsKey(relHello), "the old name's file HelloWorld.java is gone");
        assertTrue(javaAfter.containsKey(relGreeting), "the type's file is now Greeting.java");
        List<String> javaChanged = changedKeys(javaBefore, javaAfter);
        List<String> cppChanged = changedKeys(cppBefore, snapshot(cppRoot));
        assertEquals(List.of(key(javaRoot, helloWorldFile)), javaChanged,
            "only the old name's key HelloWorld.java differs; Greeting.java is the new file");
        List<String> four = new ArrayList<>(List.of(FOUR));
        assertEquals(four.stream().sorted().toList(), cppChanged.stream().sorted().toList(),
            "only the four C++ files change");
    }

    @Test
    void aCppRenameThatBreaksTheCompileIsRefusedWithJavaBoundAndTheFilesAreIdentical() throws Exception {
        Map<String, byte[]> before = bytesOf(cppRoot);
        var answer = engine.api().tools().callTool("rename_symbol", cppRename("extent"));
        assertFalse(answer.isSuccess(), "a rename that declares extent twice is refused");
        assertTrue(String.valueOf(answer.getError()).contains("REFACTORING_BROKE_COMPILE"),
            "the refusal names the compile break: " + answer.getError());
        assertTrue(changedKeys(before, bytesOf(cppRoot)).isEmpty(), "the four files are byte-identical");
    }

    @Test
    void keyJoinsTheNamesOfARelativePathWithASlash() {
        Path root = Path.of("sample");
        assertEquals("src/circle.cpp", key(root, root.resolve("src").resolve("circle.cpp")));
    }

    private ObjectNode javaRename(String newName) {
        return JSON.createObjectNode().put("filePath", helloWorldFile.toString()).put("line", 5).put("column", 13)
            .put("newName", newName);
    }

    private ObjectNode cppRename(String newName) {
        return JSON.createObjectNode().put("filePath", cppRoot.resolve(SHAPE).toAbsolutePath().normalize().toString())
            .put("line", 10).put("column", 19).put("newName", newName);
    }

    /** The key of a file under root: its names joined with "/" whatever the host separator is. */
    private static String key(Path root, Path file) {
        List<String> names = new ArrayList<>();
        for (Path name : root.relativize(file)) {
            names.add(name.toString());
        }
        return String.join("/", names);
    }

    private static Map<String, byte[]> bytesOf(Path root) throws IOException {
        Map<String, byte[]> bytes = new HashMap<>();
        for (String relative : FOUR) {
            bytes.put(relative, Files.readAllBytes(root.resolve(relative)));
        }
        return bytes;
    }

    private static Map<String, byte[]> snapshot(Path root) throws IOException {
        Map<String, byte[]> bytes = new HashMap<>();
        // clangd writes and renames its index files under build/.cache while the walk runs, so the walk never enters
        // that folder: a file that vanishes mid-walk (macOS) or is held open (Windows) is not a file of either project
        Path cache = root.resolve("build").resolve(".cache");
        Files.walkFileTree(root, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
                return dir.equals(cache) ? FileVisitResult.SKIP_SUBTREE : FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                if (attrs.isRegularFile()) {
                    bytes.put(key(root, file), Files.readAllBytes(file));
                }
                return FileVisitResult.CONTINUE;
            }
        });
        return bytes;
    }

    private static List<String> changedKeys(Map<String, byte[]> before, Map<String, byte[]> after) {
        List<String> changed = new ArrayList<>();
        for (Map.Entry<String, byte[]> entry : before.entrySet()) {
            byte[] now = after.get(entry.getKey());
            if (now == null || !Arrays.equals(entry.getValue(), now)) {
                changed.add(entry.getKey());
            }
        }
        return changed;
    }

    private static Path copySample() throws IOException {
        Bundle bundle = FrameworkUtil.getBundle(CppProvider.class);
        if (bundle == null) {
            throw new IllegalStateException("the sample is read only inside the framework: CppProvider has no bundle");
        }
        Enumeration<URL> entries = bundle.findEntries("/sample", "*", true);
        if (entries == null) {
            throw new IllegalStateException("the bundle holds no /sample folder");
        }
        Path root = Files.createTempDirectory("jawata-rename-beside-").toRealPath();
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

    /** The compile database, written by hand as SampleCopy#writeCompileDatabase does: no cmake, no ninja. */
    private static void writeCompileDatabase(Path root) throws IOException {
        SampleCompileDatabase.write(root);
    }

    /** Retried, because on Windows clangd may still hold its index files in the tree for a moment after the stop. */
    private static void deleteTree(Path root) throws IOException {
        TreeDelete.delete(root);
    }
}
