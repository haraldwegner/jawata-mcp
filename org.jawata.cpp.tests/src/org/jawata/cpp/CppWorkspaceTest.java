package org.jawata.cpp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

import org.jawata.spi.lang.LoadedWorkspace.ProjectInfo;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * Sprint 35a M8 slice C1: CppWorkspace holds C++ projects, each one a compile database and one clangd session.
 * The stand-in clangd is a folder under /tmp; the real PATH is never read or changed.
 */
class CppWorkspaceTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static Path handMadeProject(boolean withCmake) throws IOException {
        Path root = Files.createTempDirectory("jawata-cpp-proj-").toRealPath();
        if (withCmake) {
            Files.writeString(root.resolve("CMakeLists.txt"), "cmake_minimum_required(VERSION 3.20)\n");
        }
        return root;
    }

    private static void writeDatabase(Path folder, int entries) throws IOException {
        String[] names = new String[entries];
        for (int i = 0; i < entries; i++) {
            names[i] = "unit" + i + ".cpp";
        }
        Files.writeString(folder.resolve("compile_commands.json"), databaseText(folder, names));
    }

    /** The compile database text for the given names, as writeDatabase and writeEntries write it: directory, file and command per name. */
    static String databaseText(Path folder, String... names) {
        ArrayNode entries = MAPPER.createArrayNode();
        for (String name : names) {
            String file = folder.resolve(name).toString();
            ObjectNode entry = MAPPER.createObjectNode();
            entry.put("directory", folder.toString());
            entry.put("file", file);
            entry.put("command", "c++ -c " + file);
            entries.add(entry);
        }
        return entries.toString();
    }

    @Test
    void aDatabaseTextForAWindowsFolderParsesAsAListOfUnits() throws IOException {
        Path folder = Path.of("C:\\Users\\runneradmin\\AppData\\Local\\Temp\\jawata-empty-path-1");
        com.fasterxml.jackson.databind.JsonNode entries =
            new com.fasterxml.jackson.databind.ObjectMapper().readTree(databaseText(folder, "a.cpp", "b.cpp"));
        assertTrue(entries.isArray());
        assertEquals(2, entries.size());
        assertEquals(folder.toString(), entries.get(0).get("directory").asText());
        assertEquals(folder.resolve("a.cpp").toString(), entries.get(0).get("file").asText());
        assertEquals(folder.resolve("b.cpp").toString(), entries.get(1).get("file").asText());
    }

    private static String emptyFolderPath() throws IOException {
        return Files.createTempDirectory("jawata-empty-path-").toRealPath().toString();
    }

    private static void killIfAlive(long pid) {
        if (pid < 0) {
            return;
        }
        ProcessHandle.of(pid).ifPresent(h -> {
            if (h.isAlive()) {
                h.destroyForcibly();
            }
        });
    }

    private static boolean alive(long pid) {
        return ProcessHandle.of(pid).map(ProcessHandle::isAlive).orElse(false);
    }

    @Test
    void theSampleLoadsWithAStubOfTwentyAndAnswersItsInfo() {
        SampleCopy copy = SampleCopy.fresh();
        CppWorkspace workspace = null;
        try {
            copy.configure();
            ClangdStubFolder stub = ClangdStubFolder.make("Ubuntu clangd version 23.1.8 (stub)");
            workspace = new CppWorkspace(stub::pathValue);
            ProjectInfo info = workspace.addProjectAt(copy.root());
            String key = copy.root().getFileName().toString();
            assertEquals(key, info.key());
            assertEquals(copy.root(), info.root());
            assertEquals("cmake", info.buildSystem());
            assertEquals(5, info.sourceFileCount());
            assertEquals(0, info.packageCount());
            assertEquals(0, info.classpathEntryCount());
            assertEquals(0, info.unresolvedCount());
            assertEquals(key, info.buildName());
            assertEquals(List.of(info), workspace.projects());
            assertTrue(workspace.project(key).isPresent(), "the project is held by key");
            assertEquals(Optional.of(key), workspace.defaultProjectKey());
            assertEquals(5, workspace.unitCount(key));
            Optional<ClangdSession> session = workspace.session(key);
            assertTrue(session.isPresent(), "the project has a clangd session");
            assertTrue(session.get().alive(), "its clangd is alive");
            assertTrue(stub.argv().contains("--compile-commands-dir=" + copy.root().resolve("build")),
                "clangd is started on the build folder: " + stub.argv());
        } finally {
            if (workspace != null) {
                workspace.close();
            }
            copy.delete();
        }
    }

    private static void writeEntries(Path folder, String... names) throws IOException {
        Files.writeString(folder.resolve("compile_commands.json"), databaseText(folder, names));
    }

    @Test
    void theFirstUnitIsOpenedOnceAfterInitialized() throws IOException {
        Path root = handMadeProject(false);
        Files.writeString(root.resolve("a.cpp"), "int a() { return 1; }\n");
        Files.writeString(root.resolve("b.cpp"), "int b() { return 2; }\n");
        writeEntries(root, "a.cpp", "b.cpp");
        ClangdStubFolder stub = ClangdStubFolder.make("Ubuntu clangd version 23.1.8 (stub)");
        CppWorkspace workspace = new CppWorkspace(stub::pathValue);
        try {
            workspace.addProjectAt(root);
        } finally {
            workspace.close();
        }
        assertEquals(List.of("initialize", "initialized", "textDocument/didOpen", "shutdown", "exit"), stub.received());
        assertEquals(List.of(root.resolve("a.cpp").toUri().toString()), stub.receivedUris());
    }

    @Test
    void theFirstExistingUnitIsOpenedWhenAnEarlierEntryMissesItsFile() throws IOException {
        Path root = handMadeProject(false);
        Files.writeString(root.resolve("b.cpp"), "int b() { return 2; }\n");
        writeEntries(root, "missing.cpp", "b.cpp");
        ClangdStubFolder stub = ClangdStubFolder.make("Ubuntu clangd version 23.1.8 (stub)");
        CppWorkspace workspace = new CppWorkspace(stub::pathValue);
        try {
            workspace.addProjectAt(root);
        } finally {
            workspace.close();
        }
        assertEquals(List.of(root.resolve("b.cpp").toUri().toString()), stub.receivedUris());
    }

    @Test
    void aDatabaseWithNoExistingFileOpensNothingAndStillAnswersItsInfo() throws IOException {
        Path root = handMadeProject(false);
        writeEntries(root, "missing.cpp");
        ClangdStubFolder stub = ClangdStubFolder.make("Ubuntu clangd version 23.1.8 (stub)");
        CppWorkspace workspace = new CppWorkspace(stub::pathValue);
        ProjectInfo info;
        try {
            info = workspace.addProjectAt(root);
        } finally {
            workspace.close();
        }
        assertEquals(root.toAbsolutePath().normalize(), info.root());
        assertEquals(List.of(), stub.receivedUris());
    }

    @Test
    void theOpenedDocumentCarriesTheFilesText() throws IOException {
        Path root = handMadeProject(false);
        Path a = root.resolve("a.cpp");
        Files.writeString(a, "int a() { return 1; }\n");
        writeEntries(root, "a.cpp");
        ClangdStubFolder stub = ClangdStubFolder.make("Ubuntu clangd version 23.1.8 (stub)");
        CppWorkspace workspace = new CppWorkspace(stub::pathValue);
        try {
            workspace.addProjectAt(root);
        } finally {
            workspace.close();
        }
        assertEquals(List.of((int) Files.readString(a).length()), stub.receivedTextLengths());
    }

    @Test
    void noClangdRefusesInOneSentence() throws IOException {
        Path root = handMadeProject(false);
        writeDatabase(root, 1);
        CppWorkspace workspace = new CppWorkspace(() -> {
            try {
                return emptyFolderPath();
            } catch (IOException e) {
                throw new IllegalStateException(e);
            }
        });
        try {
            IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> workspace.addProjectAt(root));
            assertEquals("No clangd is installed; jawata needs clangd 20 or newer for C++.", e.getMessage());
            assertTrue(workspace.projects().isEmpty(), "nothing is held after the refusal");
        } finally {
            workspace.close();
        }
    }

    /** The launcher the stub folder really holds: clangd.cmd on Windows, clangd elsewhere (FakeClangdLauncher.writeNamed). */
    private static Path launcherIn(Path folder) throws IOException {
        try (java.util.stream.Stream<Path> files = Files.list(folder)) {
            return files.filter(p -> p.getFileName().toString().equals("clangd")
                    || p.getFileName().toString().equals("clangd.cmd"))
                .findFirst().orElseThrow(() -> new IOException("no clangd launcher in " + folder));
        }
    }

    @Test
    void aClangdBelowTwentyRefusesNamingItsVersion() throws IOException {
        Path root = handMadeProject(false);
        writeDatabase(root, 1);
        ClangdStubFolder stub = ClangdStubFolder.make("clangd version 19.1.0");
        CppWorkspace workspace = new CppWorkspace(stub::pathValue);
        try {
            IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> workspace.addProjectAt(root));
            assertEquals("The installed clangd is version 19.1.0 at "
                + launcherIn(stub.folder()).toAbsolutePath() + "; jawata needs 20 or newer.", e.getMessage());
            assertEquals(0, stub.launches(), "a clangd below 20 is never started");
        } finally {
            workspace.close();
        }
    }

    @Test
    void noCompileDatabaseRefusesNamingBothPlacesBeforeAskingClangd() throws IOException {
        Path root = handMadeProject(true);
        CppWorkspace workspace = new CppWorkspace(() -> {
            try {
                return emptyFolderPath();
            } catch (IOException e) {
                throw new IllegalStateException(e);
            }
        });
        try {
            IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> workspace.addProjectAt(root));
            Path abs = root.toAbsolutePath().normalize();
            assertEquals("No compile_commands.json was found in " + abs + " or in " + abs + "/build; a C++ project"
                + " needs one (CMake writes it with -DCMAKE_EXPORT_COMPILE_COMMANDS=ON).", e.getMessage());
        } finally {
            workspace.close();
        }
    }

    @Test
    void aDatabaseInTheRootIsUsedAndAnswersTheCompileCommandsBuildSystem() throws IOException {
        Path root = handMadeProject(false);
        writeDatabase(root, 2);
        ClangdStubFolder stub = ClangdStubFolder.make("clangd version 20.0.0");
        CppWorkspace workspace = new CppWorkspace(stub::pathValue);
        long pid = -1;
        try {
            ProjectInfo info = workspace.addProjectAt(root);
            assertEquals("compile_commands", info.buildSystem());
            assertEquals(2, info.sourceFileCount());
            pid = workspace.session(info.key()).get().pid();
            Path abs = root.toAbsolutePath().normalize();
            assertTrue(stub.argv().contains("--compile-commands-dir=" + abs),
                "clangd is started on the root folder: " + stub.argv());
        } finally {
            workspace.close();
            killIfAlive(pid);
        }
    }

    @Test
    void addingTheSameRootTwiceKeepsOneSession() throws IOException {
        Path root = handMadeProject(false);
        writeDatabase(root, 1);
        ClangdStubFolder stub = ClangdStubFolder.make("clangd version 20.0.0");
        CppWorkspace workspace = new CppWorkspace(stub::pathValue);
        try {
            ProjectInfo first = workspace.addProjectAt(root);
            ProjectInfo second = workspace.addProjectAt(root);
            assertEquals(first, second, "the second add answers the same project");
            assertEquals(1, workspace.projects().size(), "one project is held");
            assertEquals(1, stub.launches(), "one clangd was started");
        } finally {
            workspace.close();
        }
    }

    @Test
    void removingAProjectClosesItsClangdAndForgetsIt() throws IOException {
        Path root = handMadeProject(false);
        writeDatabase(root, 1);
        ClangdStubFolder stub = ClangdStubFolder.make("clangd version 20.0.0");
        CppWorkspace workspace = new CppWorkspace(stub::pathValue);
        long pid = -1;
        try {
            ProjectInfo info = workspace.addProjectAt(root);
            String key = info.key();
            pid = workspace.session(key).get().pid();
            assertTrue(workspace.removeProject(key), "the project was held");
            assertFalse(alive(pid), "the clangd of the removed project is no longer alive");
            assertTrue(workspace.projects().isEmpty(), "no project is held after the removal");
            assertTrue(workspace.wasRecentlyDropped(key).isPresent(), "the removed key is remembered as dropped");
            assertFalse(workspace.removeProject(key), "a second removal finds nothing");
        } finally {
            workspace.close();
            killIfAlive(pid);
        }
    }

    @Test
    void closingTheWorkspaceEndsEverySession() throws IOException {
        Path first = handMadeProject(false);
        writeDatabase(first, 1);
        Path second = handMadeProject(false);
        writeDatabase(second, 1);
        ClangdStubFolder stub = ClangdStubFolder.make("clangd version 20.0.0");
        CppWorkspace workspace = new CppWorkspace(stub::pathValue);
        long pidOne = -1;
        long pidTwo = -1;
        try {
            ProjectInfo one = workspace.addProjectAt(first);
            ProjectInfo two = workspace.addProjectAt(second);
            pidOne = workspace.session(one.key()).get().pid();
            pidTwo = workspace.session(two.key()).get().pid();
            workspace.close();
            assertFalse(alive(pidOne), "the first clangd is ended by close");
            assertFalse(alive(pidTwo), "the second clangd is ended by close");
        } finally {
            workspace.close();
            killIfAlive(pidOne);
            killIfAlive(pidTwo);
        }
    }

    @Test
    void noProblemIsReportedWhileEveryClangdLives() throws IOException {
        Path root = handMadeProject(false);
        writeDatabase(root, 1);
        ClangdStubFolder stub = ClangdStubFolder.make("clangd version 20.0.0");
        CppWorkspace workspace = new CppWorkspace(stub::pathValue);
        try {
            workspace.addProjectAt(root);
            assertTrue(workspace.problems().isEmpty(), "no problem while the clangd lives");
        } finally {
            workspace.close();
        }
    }
}
