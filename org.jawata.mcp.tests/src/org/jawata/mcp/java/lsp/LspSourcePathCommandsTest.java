package org.jawata.mcp.java.lsp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;

import org.eclipse.core.resources.IContainer;
import org.eclipse.core.resources.IFile;
import org.eclipse.core.resources.IProject;
import org.eclipse.core.runtime.NullProgressMonitor;
import org.eclipse.core.runtime.IPath;
import org.eclipse.jdt.core.IClasspathEntry;
import org.eclipse.jdt.core.IJavaProject;
import org.eclipse.jdt.core.JavaCore;
import org.jawata.mcp.fixtures.TestProjectHelper;
import org.jawata.resident.workspace.JdtServiceImpl;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * S10c row 2: the four source-path commands (updateSourceAttachment, addToSourcePath, removeFromSourcePath,
 * listSourcePaths) served as editor commands. Each test copies the fixture, loads the copy into the workspace and asks
 * the table for the answer; the source folders and the libraries are read back with listSourcePaths.
 */
class LspSourcePathCommandsTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @RegisterExtension
    TestProjectHelper helper = new TestProjectHelper();

    /** The table names the four ids in the order the editor lists them, serves each of them and no other. */
    @Test
    @DisplayName("names lists the four source path command ids in order and serves exactly those")
    void namesListsTheFourIdsInOrderAndServesThem() {
        LspSourcePathCommands table = new LspSourcePathCommands(() -> service);

        assertEquals(List.of("jawata.project.updateSourceAttachment", "jawata.project.addToSourcePath",
            "jawata.project.removeFromSourcePath", "jawata.project.listSourcePaths"), table.names());
        for (String name : table.names()) {
            assertTrue(table.serves(name), name);
        }
        assertFalse(table.serves("jawata.refactor"));
    }

    /** listSourcePaths answers the fixture's source folder with an output folder, and a library with no attachment. */
    @Test
    @DisplayName("listSourcePaths answers a source folder with its output folder and a library with no attachment")
    void listSourcePathsAnswersSourceFolderAndLibrary() throws Exception {
        service = helper.loadProjectCopy("compile-clean");
        Path root = writtenFolder(service);
        Path library = writeJar(root, "lib/plain.jar");
        addLibrary(root, library, null);

        JsonNode result = run("jawata.project.listSourcePaths", root);

        assertTrue(result.path("ok").asBoolean(), result.toString());
        JsonNode source = result.path("sourcePaths").path(0);
        assertFalse(source.isMissingNode(), result.toString());
        for (JsonNode entry : result.path("sourcePaths")) {
            assertFalse(entry.path("output").isNull(), result.toString());
        }
        JsonNode lib = find(result.path("libraries"), "path", library);
        assertFalse(lib.isMissingNode(), result.toString());
        assertTrue(lib.path("sourceAttachment").isNull(), result.toString());
    }

    /** A new existing folder added as a source entry shows in the next listing and the answer is ok. */
    @Test
    @DisplayName("addToSourcePath of an existing new folder answers ok and the next listing shows it")
    void addToSourcePathAddsTheFolder() throws Exception {
        service = helper.loadProjectCopy("compile-clean");
        Path root = writtenFolder(service);
        Path extra = Files.createDirectories(projectRootOf(root).resolve("extra"));

        JsonNode added = run("jawata.project.addToSourcePath", root, "folderPath", extra.toString());

        assertTrue(added.path("ok").asBoolean(), added.toString());
        JsonNode listed = run("jawata.project.listSourcePaths", root);
        assertFalse(find(listed.path("sourcePaths"), "path", extra).isMissingNode(), listed.toString());
        JsonNode twice = run("jawata.project.addToSourcePath", root, "folderPath", extra.toString());
        assertFalse(twice.path("ok").asBoolean(), twice.toString());
        assertTrue(twice.path("message").asText().contains(extra.toString()), twice.toString());
    }

    /** Adding a folder that is already a source entry, a missing folder, or a folder outside the project is refused naming it. */
    @Test
    @DisplayName("addToSourcePath refuses a folder already a source entry, a missing folder and one outside the project, naming each")
    void addToSourcePathRefusesBadFolders() throws Exception {
        service = helper.loadProjectCopy("compile-clean");
        Path root = writtenFolder(service);
        Path existing = Path.of(run("jawata.project.listSourcePaths", root).path("sourcePaths").path(0).path("path").asText());
        Path missing = root.resolve("src/nowhere");
        Path outside = Files.createDirectories(Files.createTempDirectory("outside-source").resolve("elsewhere"));

        for (Path folder : List.of(existing, missing, outside)) {
            JsonNode result = run("jawata.project.addToSourcePath", root, "folderPath", folder.toString());
            assertFalse(result.path("ok").asBoolean(), result.toString());
            assertTrue(result.path("message").asText().contains(folder.toString()), result.toString());
        }
    }

    /** removeFromSourcePath removes an added folder again, and refuses a folder that is no source entry, naming it. */
    @Test
    @DisplayName("removeFromSourcePath removes an added folder and refuses a folder that is no source entry, naming it")
    void removeFromSourcePathRemovesAndRefuses() throws Exception {
        service = helper.loadProjectCopy("compile-clean");
        Path root = writtenFolder(service);
        Path extra = Files.createDirectories(projectRootOf(root).resolve("extra"));
        run("jawata.project.addToSourcePath", root, "folderPath", extra.toString());

        JsonNode removed = run("jawata.project.removeFromSourcePath", root, "folderPath", extra.toString());

        assertTrue(removed.path("ok").asBoolean(), removed.toString());
        JsonNode listed = run("jawata.project.listSourcePaths", root);
        assertTrue(find(listed.path("sourcePaths"), "path", extra).isMissingNode(), listed.toString());
        JsonNode again = run("jawata.project.removeFromSourcePath", root, "folderPath", extra.toString());
        assertFalse(again.path("ok").asBoolean(), again.toString());
        assertTrue(again.path("message").asText().contains(extra.toString()), again.toString());
        Path notSource = root.resolve("src/notsource");
        JsonNode refused = run("jawata.project.removeFromSourcePath", root, "folderPath", notSource.toString());
        assertFalse(refused.path("ok").asBoolean(), refused.toString());
        assertTrue(refused.path("message").asText().contains(notSource.toString()), refused.toString());
    }

    /** A folder given through a symbolic link is the source entry of its real path: a second add of the link form is refused, naming it. */
    @Test
    @DisplayName("addToSourcePath answers the link form of a folder already added by its real path as already a source entry")
    void addToSourcePathRecognisesAFolderThroughALink() throws Exception {
        service = helper.loadProjectCopy("compile-clean");
        Path root = writtenFolder(service);
        Path projectRoot = projectRootOf(root);
        Path extra = Files.createDirectories(projectRoot.resolve("extra"));
        JsonNode added = run("jawata.project.addToSourcePath", root, "folderPath", extra.toString());
        assertTrue(added.path("ok").asBoolean(), added.toString());
        Path link = linkOrSelf(projectRoot.resolve("extralink"), extra);

        JsonNode twice = run("jawata.project.addToSourcePath", root, "folderPath", link.toString());

        assertFalse(twice.path("ok").asBoolean(), twice.toString());
        assertTrue(twice.path("message").asText().contains(link.toString()), twice.toString());
        assertFalse(twice.path("message").asText().contains("duplicate"), twice.toString());
    }

    /** removeFromSourcePath takes the link form of a folder added by its real path, and removes that one entry. */
    @Test
    @DisplayName("removeFromSourcePath removes the entry of a folder named by a symbolic link to its real path")
    void removeFromSourcePathRemovesAFolderNamedThroughALink() throws Exception {
        service = helper.loadProjectCopy("compile-clean");
        Path root = writtenFolder(service);
        Path projectRoot = projectRootOf(root);
        Path extra = Files.createDirectories(projectRoot.resolve("extra"));
        JsonNode added = run("jawata.project.addToSourcePath", root, "folderPath", extra.toString());
        assertTrue(added.path("ok").asBoolean(), added.toString());
        Path link = linkOrSelf(projectRoot.resolve("extralink"), extra);

        JsonNode removed = run("jawata.project.removeFromSourcePath", root, "folderPath", link.toString());

        assertTrue(removed.path("ok").asBoolean(), removed.toString());
        JsonNode listed = run("jawata.project.listSourcePaths", root);
        assertTrue(find(listed.path("sourcePaths"), "path", extra).isMissingNode(), listed.toString());
    }

    /** A symbolic link at link to the target folder; where the platform refuses the link, the target itself. */
    private static Path linkOrSelf(Path link, Path target) {
        try {
            return Files.createSymbolicLink(link, target);
        } catch (IOException | UnsupportedOperationException e) {
            return target;
        }
    }

    /** A folder reached through a symbolic link and the same folder resolved name one entry: find holds for both. */
    @Test
    @DisplayName("find takes a path through a symbolic link and the real path of the same folder as one folder")
    void findComparesRealPathsThroughALink() throws Exception {
        Path base = Files.createTempDirectory("jawata-fix7-");
        Path real = Files.createDirectories(base.resolve("real"));
        Path link = Files.createSymbolicLink(base.resolve("link"), real);
        Files.createDirectories(real.resolve("sources"));
        JsonNode answered = MAPPER.valueToTree(List.of(Map.of("path", real.resolve("sources").toString())));

        JsonNode found = find(answered, "path", link.resolve("sources"));

        assertFalse(found.isMissingNode(), found.toString());
    }

    /** A source folder given as the attachment of a library on the classpath shows in the next listing; null removes it. */
    @Test
    @DisplayName("updateSourceAttachment sets a library's source attachment, and null removes it")
    void updateSourceAttachmentSetsAndRemoves() throws Exception {
        service = helper.loadProjectCopy("compile-clean");
        Path root = writtenFolder(service);
        Path library = writeJar(root, "lib/plain.jar");
        addLibrary(root, library, null);
        Path sources = Files.createDirectories(root.resolve("lib/sources"));

        JsonNode set = run("jawata.project.updateSourceAttachment", root,
            "libraryPath", library.toString(), "sourcePath", sources.toString());

        assertTrue(set.path("ok").asBoolean(), set.toString());
        JsonNode listed = run("jawata.project.listSourcePaths", root);
        JsonNode lib = find(listed.path("libraries"), "path", library);
        assertEquals(realPath(sources), realPath(Path.of(lib.path("sourceAttachment").asText())), listed.toString());

        JsonNode cleared = run("jawata.project.updateSourceAttachment", root, "libraryPath", library.toString());
        assertTrue(cleared.path("ok").asBoolean(), cleared.toString());
        JsonNode after = find(run("jawata.project.listSourcePaths", root).path("libraries"), "path", library);
        assertTrue(after.path("sourceAttachment").isNull(), after.toString());
    }

    /** updateSourceAttachment refuses a library not on the classpath and a sourcePath that does not exist, naming each. */
    @Test
    @DisplayName("updateSourceAttachment refuses a library not on the classpath and a missing source path, naming each")
    void updateSourceAttachmentRefusesBadArguments() throws Exception {
        service = helper.loadProjectCopy("compile-clean");
        Path root = writtenFolder(service);
        Path notOnClasspath = root.resolve("lib/notthere.jar");
        JsonNode notOn = run("jawata.project.updateSourceAttachment", root,
            "libraryPath", notOnClasspath.toString(), "sourcePath", root.resolve("src/main/java").toString());
        assertFalse(notOn.path("ok").asBoolean(), notOn.toString());
        assertTrue(notOn.path("message").asText().contains(notOnClasspath.toString()), notOn.toString());

        Path library = writeJar(root, "lib/plain.jar");
        addLibrary(root, library, null);
        Path missingSource = root.resolve("lib/missing-sources.zip");
        JsonNode missing = run("jawata.project.updateSourceAttachment", root,
            "libraryPath", library.toString(), "sourcePath", missingSource.toString());
        assertFalse(missing.path("ok").asBoolean(), missing.toString());
        assertTrue(missing.path("message").asText().contains(missingSource.toString()), missing.toString());
    }

    /** Every command refuses a projectPath that no loaded project contains, and the message names that path. */
    @Test
    @DisplayName("every command refuses a projectPath no loaded project contains, naming the path")
    void everyCommandRefusesAnUnknownProject() throws Exception {
        service = helper.loadProjectCopy("compile-clean");
        Path root = writtenFolder(service);
        Path unknown = Files.createTempDirectory("not-loaded").resolve("Nowhere");
        LspSourcePathCommands table = new LspSourcePathCommands(() -> service);

        for (String name : table.names()) {
            Map<String, Object> argument = new HashMap<>();
            argument.put("projectPath", unknown.toString());
            argument.put("folderPath", unknown.toString());
            argument.put("libraryPath", unknown.toString());
            JsonNode result = MAPPER.valueToTree(table.run(name, MAPPER.valueToTree(argument)));
            assertFalse(result.path("ok").asBoolean(), name + " " + result);
            assertTrue(result.path("message").asText().contains(unknown.toString()), name + " " + result);
        }
    }

    /** The loaded copy of the fixture, the one the commands of the table read; the helper releases it after the test. */
    private JdtServiceImpl service;

    /** Runs one command of the table on the project at root, with the named string arguments, and answers its map as a tree. */
    private JsonNode run(String command, Path root, String... keyValues) {
        Map<String, Object> argument = new HashMap<>();
        argument.put("projectPath", root.toString());
        for (int i = 0; i < keyValues.length; i += 2) {
            argument.put(keyValues[i], keyValues[i + 1]);
        }
        Map<String, Object> result = new LspSourcePathCommands(() -> service).run(command, MAPPER.valueToTree(argument));
        return MAPPER.valueToTree(result);
    }

    /** The first object of the array whose field equals the path, or a missing node. */
    private static JsonNode find(JsonNode array, String field, Path path) {
        for (JsonNode node : array) {
            String answered = node.path(field).asText();
            if (!answered.isEmpty() && realPath(path).equals(realPath(Path.of(answered)))) {
                return node;
            }
        }
        return MAPPER.missingNode();
    }

    /** The real path of a folder that exists (links resolved), or its absolute normal path when it does not. */
    private static Path realPath(Path path) {
        try {
            return path.toRealPath();
        } catch (IOException e) {
            return path.toAbsolutePath().normalize();
        }
    }

    /** The project root of the loaded project that owns the folder, found the way the commands find it. */
    private Path projectRootOf(Path folder) {
        return org.jawata.core.LoadedProject.owning(service.allProjects(), folder).projectRoot();
    }

    /** The folder of a class written through the service beside Clean.java in the loaded copy; it lies inside the project. */
    private static Path writtenFolder(JdtServiceImpl service) throws Exception {
        return writeBeside(service, "Marker").getLocation().toFile().toPath().getParent();
    }

    /** A class named {@code typeName} written in package com.example next to Clean.java, through the workspace. */
    private static IFile writeBeside(JdtServiceImpl service, String typeName) throws Exception {
        IProject project = service.getJavaProject().getProject();
        AtomicReference<IFile> anchor = new AtomicReference<>();
        project.accept(resource -> {
            if (resource instanceof IFile f && "Clean.java".equals(f.getName())) {
                anchor.compareAndSet(null, f);
            }
            return true;
        });
        IContainer folder = anchor.get().getParent();
        IFile file = folder.getFile(new org.eclipse.core.runtime.Path(typeName + ".java"));
        String source = "package com.example;\npublic class " + typeName + " {\n}\n";
        file.create(new ByteArrayInputStream(source.getBytes(StandardCharsets.UTF_8)), true, new NullProgressMonitor());
        return file;
    }

    /** Writes a small jar with one entry under the copy, creating its folder, and answers its path. */
    private static Path writeJar(Path root, String relative) throws Exception {
        Path jar = root.resolve(relative);
        Files.createDirectories(jar.getParent());
        try (OutputStream out = Files.newOutputStream(jar); JarOutputStream jos = new JarOutputStream(out)) {
            jos.putNextEntry(new JarEntry("sample/Sample.class"));
            jos.write(new byte[] {1, 2, 3});
            jos.closeEntry();
        }
        return jar;
    }

    /** Adds the jar as a library entry of the project's raw classpath, with the given source attachment (or none). */
    private void addLibrary(Path root, Path library, Path source) throws Exception {
        IJavaProject project = service.getJavaProject();
        List<IClasspathEntry> entries = new ArrayList<>(List.of(project.getRawClasspath()));
        IPath sourcePath = source == null ? null : IPath.fromOSString(source.toString());
        entries.add(JavaCore.newLibraryEntry(IPath.fromOSString(library.toString()), sourcePath, null));
        project.setRawClasspath(entries.toArray(new IClasspathEntry[0]), null);
    }

}
