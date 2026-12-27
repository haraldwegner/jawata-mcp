package org.jawata.mcp.tools.verification;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.jawata.mcp.engine.LanguageAwareReconciler;
import org.jawata.mcp.fixtures.TestProjectHelper;
import org.jawata.mcp.java.JavaBuildVerdict;
import org.jawata.mcp.java.JavaProvider;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.mcp.tools.RefreshWorkspaceTool;
import org.jawata.mcp.tools.SearchSymbolsTool;
import org.jawata.mcp.tools.ToolRegistry;
import org.jawata.resident.workspace.JdtServiceImpl;
import org.jawata.resident.workspace.OwnedReconciler;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * Sprint 28h S14, item d: when a build file ({@code pom.xml}, {@code build.gradle}, {@code .classpath}, {@code MANIFEST.MF}) changed on disk,
 * a project that holds no unsaved buffer is re-imported before the next tool call is answered, so that call sees the changed build
 * file; a project that holds an unsaved buffer is not re-imported (a re-import discards open buffers): the answer of the next tool call
 * NAMES the changed file and says {@code refresh_workspace} is the next step, and the caller decides.
 */
class ABuildFileChangedOnDiskIsNamedTest {

    @RegisterExtension
    TestProjectHelper helper = new TestProjectHelper();

    private final ObjectMapper mapper = new ObjectMapper();
    private JdtServiceImpl service;
    private ToolRegistry registry;

    private void wire() throws Exception {
        service = helper.loadProjectCopy("simple-maven");
        registry = new ToolRegistry();
        registry.register(org.jawata.mcp.tools.JavaNavigationTools.search(() -> service));
        OwnedReconciler host = new OwnedReconciler(() -> service);
        registry.register(new RefreshWorkspaceTool(() -> service, () -> new JavaBuildVerdict(service), () -> host));
        registry.setReconciler(new LanguageAwareReconciler(host, () -> List.of(new JavaProvider())));
    }

    /** The root of the default project (the only project unless a test added another one). */
    private Path root() {
        return service.getProject(service.defaultProjectKey().orElseThrow()).orElseThrow().projectRoot();
    }

    private ToolResponse call(String tool) throws Exception {
        ObjectNode args = mapper.createObjectNode();
        if (tool.equals("search_symbols")) {
            args.put("query", "App");
        }
        ToolResponse answer = registry.callTool(tool, args);
        assertTrue(answer.isSuccess(), tool + " must succeed; got: " + answer.getError());
        return answer;
    }

    /** The answer of a {@code search_symbols} for exactly this name. */
    private ToolResponse find(String name) throws Exception {
        ObjectNode args = mapper.createObjectNode();
        args.put("query", name);
        ToolResponse answer = registry.callTool("search_symbols", args);
        assertTrue(answer.isSuccess(), "search_symbols must succeed; got: " + answer.getError());
        return answer;
    }

    /** Whether the answer's results hold a symbol of that name (the echoed query is not looked at). */
    private boolean found(ToolResponse answer, String name) {
        return mapper.valueToTree(answer).path("data").path("results").toString().contains("\"" + name + "\"");
    }

    /** Opens a Java file of the project in the workspace's buffer store with text that differs from the file on disk: an unsaved buffer. */
    private void openAnUnsavedBuffer() throws Exception {
        org.eclipse.jdt.core.ICompilationUnit unit = service.allProjects().iterator().next().javaProject()
            .findType("com.example.Calculator").getCompilationUnit();
        service.buffers().orElseThrow().open(unit, unit.getSource() + "\n// unsaved\n");
    }

    /** The pom gains a source folder (the importer reads {@code <build><sourceDirectory>} and {@code <testSourceDirectory>}) holding a type. */
    private void addASourceFolderToThePom() throws Exception {
        Path pom = root().resolve("pom.xml");
        Files.writeString(pom, Files.readString(pom).replace("</project>",
            "    <build>\n        <sourceDirectory>src/main/java</sourceDirectory>\n        <testSourceDirectory>extra/java</testSourceDirectory>\n    </build>\n</project>"));
        Path type = root().resolve("extra/java/com/example/AddedByBuildFile.java");
        Files.createDirectories(type.getParent());
        Files.writeString(type, "package com.example;\npublic class AddedByBuildFile {\n}\n");
    }

    /** The pom gains a build-helper-maven-plugin {@code add-source} folder ({@code extra/helper}) holding a type; the default folders stay. */
    private void addABuildHelperSourceFolderToThePom() throws Exception {
        Path pom = root().resolve("pom.xml");
        Files.writeString(pom, Files.readString(pom).replace("</project>",
            "    <build>\n        <plugins>\n            <plugin>\n                <groupId>org.codehaus.mojo</groupId>\n"
                + "                <artifactId>build-helper-maven-plugin</artifactId>\n                <executions>\n"
                + "                    <execution>\n                        <id>add-source</id>\n                        <phase>generate-sources</phase>\n"
                + "                        <goals><goal>add-source</goal></goals>\n                        <configuration>\n"
                + "                            <sources><source>extra/helper</source></sources>\n                        </configuration>\n"
                + "                    </execution>\n                </executions>\n            </plugin>\n        </plugins>\n    </build>\n</project>"));
        Path type = root().resolve("extra/helper/com/example/AddedByBuildHelper.java");
        Files.createDirectories(type.getParent());
        Files.writeString(type, "package com.example;\npublic class AddedByBuildHelper {\n}\n");
    }

    private static String said(ToolResponse answer) {
        return answer.getMeta() == null || answer.getMeta().getSteering() == null ? "" : answer.getMeta().getSteering();
    }

    private static void edit(Path file) throws Exception {
        Files.writeString(file, Files.readString(file) + "\n<!-- edited on disk -->\n");
    }

    /** Write the file (when the fixture does not hold it), let the first call take its baseline, change it, and return the next answer's words. */
    private String sayingAfterAChangeTo(String relative) throws Exception {
        wire();
        openAnUnsavedBuffer();
        Path file = root().resolve(relative);
        if (!Files.exists(file)) {
            Files.createDirectories(file.getParent());
            Files.writeString(file, "first\n");
        }
        String quiet = said(call("search_symbols"));
        assertFalse(quiet.contains("refresh_workspace"), "CONTROL: nothing has changed since the baseline, so nothing is said: " + quiet);
        edit(file);
        return said(call("search_symbols"));
    }

    private void assertNamedWithTheNextStep(String relative) throws Exception {
        String said = sayingAfterAChangeTo(relative);
        Path file = root().resolve(relative).toAbsolutePath().normalize();
        assertTrue(said.contains(file.toString()), "the answer names the changed file " + file + ": " + said);
        assertTrue(said.contains("refresh_workspace"), "and names refresh_workspace as the next step: " + said);
    }

    @Test
    @DisplayName("a changed pom.xml is named in the next answer, with refresh_workspace as the next step")
    void aChangedPomIsNamed() throws Exception {
        assertNamedWithTheNextStep("pom.xml");
    }

    @Test
    @DisplayName("a changed build.gradle is named in the next answer, with refresh_workspace as the next step")
    void aChangedBuildGradleIsNamed() throws Exception {
        assertNamedWithTheNextStep("build.gradle");
    }

    @Test
    @DisplayName("a changed .classpath is named in the next answer, with refresh_workspace as the next step")
    void aChangedClasspathIsNamed() throws Exception {
        assertNamedWithTheNextStep(".classpath");
    }

    @Test
    @DisplayName("a changed MANIFEST.MF is named in the next answer, with refresh_workspace as the next step")
    void aChangedManifestIsNamed() throws Exception {
        assertNamedWithTheNextStep("META-INF/MANIFEST.MF");
    }

    @Test
    @DisplayName("a build file that appears after the first look is named too")
    void aBuildFileThatAppearsIsNamed() throws Exception {
        wire();
        openAnUnsavedBuffer();
        call("search_symbols");
        Path appeared = root().resolve("build.gradle");
        Files.writeString(appeared, "plugins { id 'java' }\n");

        String said = said(call("search_symbols"));

        assertTrue(said.contains(appeared.toAbsolutePath().normalize().toString()) && said.contains("refresh_workspace"), said);
    }

    @Test
    @DisplayName("a changed source file and a file that is no build file say nothing about a build file, and the call after a named change says nothing either")
    void anUnrelatedChangeIsNotNamed() throws Exception {
        wire();
        openAnUnsavedBuffer();
        Path source = root().resolve("src/main/java/com/example/Unrelated.java");
        Files.createDirectories(source.getParent());
        Files.writeString(source, "package com.example;\npublic class Unrelated {\n}\n");
        Path settings = root().resolve("settings.gradle");
        Files.writeString(settings, "rootProject.name = 'x'\n");
        Path notes = root().resolve("notes.txt");
        Files.writeString(notes, "notes\n");
        call("search_symbols");

        Files.writeString(source, "package com.example;\npublic class Unrelated {\n    int v() { return 1; }\n}\n");
        edit(settings);
        edit(notes);
        String said = said(call("search_symbols"));

        assertFalse(said.contains("refresh_workspace"), "a source edit, an undeclared gradle file and a text file are not a changed build file: " + said);

        edit(root().resolve("pom.xml"));
        assertTrue(said(call("search_symbols")).contains("refresh_workspace"), "CONTROL: the same call names a changed pom.xml");
        assertFalse(said(call("search_symbols")).contains("refresh_workspace"), "and it is said once: the change is not repeated on the call after it");
    }

    @Test
    @DisplayName("a project with an unsaved buffer is not re-imported: the sync after a changed pom.xml names it, builds and refreshes nothing")
    void aChangedBuildFileIsNotReimportedOrBuilt() throws Exception {
        wire();
        openAnUnsavedBuffer();
        OwnedReconciler sync = new OwnedReconciler(() -> service);
        sync.syncBeforeCall(new JavaProvider().sourceExtensions());   // the baseline
        edit(root().resolve("pom.xml"));

        org.jawata.spi.host.SyncReport report = sync.syncBeforeCall(new JavaProvider().sourceExtensions());

        assertEquals(List.of(root().resolve("pom.xml").toAbsolutePath().normalize().toString()), report.changedBuildFiles(),
            "the report names the changed build file");
        assertEquals(0, report.refreshedFiles(), "and refreshes no file of the model");
        assertEquals(0, report.builtProjects(), "and builds no project: a build over the old classpath would only report the stale answer more slowly");
    }

    @Test
    @DisplayName("a pom.xml that gains a source folder, in a project with no open buffer, is re-imported: the next search finds the type of the new folder")
    void aSourceFolderAddedInThePomIsFoundOnTheNextCall() throws Exception {
        wire();
        assertFalse(found(find("AddedByBuildFile"), "AddedByBuildFile"), "CONTROL: the type does not exist before the change");

        addASourceFolderToThePom();

        assertTrue(found(find("AddedByBuildFile"), "AddedByBuildFile"), "the next search finds the type of the source folder the pom gained");
    }

    @Test
    @DisplayName("the same change with an unsaved buffer of the project open is named, and nothing is re-imported: the new type is not found")
    void anUnsavedBufferKeepsTheProjectFromBeingReimported() throws Exception {
        wire();
        openAnUnsavedBuffer();
        assertFalse(found(find("AddedByBuildFile"), "AddedByBuildFile"), "CONTROL: the type does not exist before the change");

        addASourceFolderToThePom();
        ToolResponse answer = find("AddedByBuildFile");

        Path pom = root().resolve("pom.xml").toAbsolutePath().normalize();
        assertTrue(said(answer).contains(pom.toString()) && said(answer).contains("refresh_workspace"),
            "the answer names the changed pom.xml and refresh_workspace: " + said(answer));
        assertFalse(found(answer, "AddedByBuildFile"), "and nothing was re-imported, so the type of the new folder is not found");
    }

    @Test
    @DisplayName("after a re-import the changed pom.xml is not named, the project key is the same and the type of the original source folder is still found")
    void aReimportNamesNothingAndKeepsTheKeyAndTheOldTypes() throws Exception {
        wire();
        String keyBefore = service.allProjects().iterator().next().projectKey();
        assertTrue(found(find("Calculator"), "Calculator"), "CONTROL: the type of the original source folder is found before the change");

        addASourceFolderToThePom();
        ToolResponse answer = find("AddedByBuildFile");

        assertFalse(said(answer).contains("refresh_workspace"), "a re-imported project leaves the caller nothing to decide: " + said(answer));
        assertFalse(said(answer).contains(root().resolve("pom.xml").toAbsolutePath().normalize().toString()), "and the pom.xml is not named: " + said(answer));
        assertEquals(1, service.allProjects().size(), "the project is still the only one loaded");
        assertEquals(keyBefore, service.allProjects().iterator().next().projectKey(), "under the same key");
        assertTrue(found(find("Calculator"), "Calculator"), "and the type of the original source folder is still found");
    }

    @Test
    @DisplayName("re-importing the default project of several loaded projects keeps it the default, and both projects stay loaded")
    void aReimportOfTheDefaultProjectKeepsItTheDefault() throws Exception {
        wire();
        service.addProject(helper.copyFixture("simple-maven-b"));
        String defaultBefore = service.defaultProjectKey().orElseThrow();
        assertEquals(2, service.allProjects().size(), "CONTROL: two projects are loaded");
        assertFalse(found(find("AddedByBuildFile"), "AddedByBuildFile"), "CONTROL: the type does not exist before the change");

        addASourceFolderToThePom();

        assertTrue(found(find("AddedByBuildFile"), "AddedByBuildFile"), "the next search finds the type of the source folder the default project's pom gained");
        assertEquals(defaultBefore, service.defaultProjectKey().orElse(null),"the re-imported project is still the default");
        assertEquals(2, service.allProjects().size(), "and both projects are still loaded");
    }

    @Test
    @DisplayName("a pom.xml that gains a build-helper add-source folder, in a project with no open buffer, is re-imported: the next search finds the type of that folder and the pom.xml is not named")
    void aBuildHelperSourceFolderAddedInThePomIsFoundOnTheNextCall() throws Exception {
        wire();
        assertFalse(found(find("AddedByBuildHelper"), "AddedByBuildHelper"), "CONTROL: the type does not exist before the change");

        addABuildHelperSourceFolderToThePom();
        ToolResponse answer = find("AddedByBuildHelper");

        assertTrue(found(answer, "AddedByBuildHelper"), "the next search finds the type of the build-helper source folder the pom gained");
        assertFalse(said(answer).contains(root().resolve("pom.xml").toAbsolutePath().normalize().toString()),
            "and the pom.xml is not named: the project was re-imported: " + said(answer));
        assertTrue(found(find("Calculator"), "Calculator"), "while the type of the default source folder is still found");
    }

    /** The unit of Calculator in the project as it is loaded now (after a re-import: the new project's unit, not the removed one's). */
    private org.eclipse.jdt.core.ICompilationUnit calculatorUnit() throws Exception {
        return service.allProjects().iterator().next().javaProject().findType("com.example.Calculator").getCompilationUnit();
    }

    @Test
    @DisplayName("a clean open buffer survives the re-import: a change of that file through the buffer store is accepted and its new text is what the model then holds")
    void aCleanOpenBufferSurvivesTheReimportAndTakesAChange() throws Exception {
        wire();
        org.eclipse.jdt.core.ICompilationUnit before = calculatorUnit();
        service.buffers().orElseThrow().open(before, before.getSource());
        assertFalse(service.buffers().orElseThrow().holdsUnsavedBuffer(before.getJavaProject()), "CONTROL: the buffer is clean, the text equals the file");
        assertFalse(found(find("AddedByBuildFile"), "AddedByBuildFile"), "CONTROL: the type does not exist before the change");

        addASourceFolderToThePom();
        assertTrue(found(find("AddedByBuildFile"), "AddedByBuildFile"), "the re-import has run: the type of the new folder is found");

        org.eclipse.jdt.core.ICompilationUnit after = calculatorUnit();
        String text = after.getSource() + "\nclass AddedThroughTheBuffer {\n}\n";
        service.buffers().orElseThrow().change(after, text);

        assertEquals(text, service.buffers().orElseThrow().view(after).orElseThrow().getSource(), "the buffer holds the new text");
        assertTrue(found(find("AddedThroughTheBuffer"), "AddedThroughTheBuffer"), "and the model holds it: the type only the new text declares is found");
    }

    @Test
    @DisplayName("after the re-import no buffer entry points into the removed project: the open file's working copy belongs to the project as it is loaded now")
    void noBufferEntryPointsIntoTheRemovedProject() throws Exception {
        wire();
        org.eclipse.jdt.core.ICompilationUnit before = calculatorUnit();
        service.buffers().orElseThrow().open(before, before.getSource());
        assertFalse(found(find("AddedByBuildFile"), "AddedByBuildFile"), "CONTROL: the type does not exist before the change");

        addASourceFolderToThePom();
        assertTrue(found(find("AddedByBuildFile"), "AddedByBuildFile"), "the re-import has run");

        org.eclipse.jdt.core.ICompilationUnit after = calculatorUnit();
        org.eclipse.jdt.core.IJavaProject current = after.getJavaProject();
        org.eclipse.jdt.core.ICompilationUnit held = service.buffers().orElseThrow().view(after).orElse(null);
        assertTrue(held == null || (held.exists() && held.isWorkingCopy() && held.getJavaProject().isOpen()),
            "the entry for the open file, if there is one, is a live working copy, not what the removed project left: " + held);
        assertTrue(held == null || held.getSource().equals(after.getSource()),
            "and an entry that is there holds the file's text: " + held);
        assertFalse(service.buffers().orElseThrow().holdsUnsavedBuffer(current), "the re-import left no dirty buffer behind");
    }

    @Test
    @DisplayName("a build.gradle that gains a sourceSets srcDir, in a project with no open buffer, is re-imported: the next search finds the type of that folder")
    void aSourceFolderAddedInTheBuildGradleIsFoundOnTheNextCall() throws Exception {
        wire();
        Path gradle = helper.getTempDirectory().resolve("gradle-stand-in");
        Files.createDirectories(gradle.resolve("src/main/java/com/example"));
        Files.writeString(gradle.resolve("build.gradle"), "plugins {\n    id 'java'\n}\n");
        Files.writeString(gradle.resolve("src/main/java/com/example/GradleBase.java"), "package com.example;\npublic class GradleBase {\n}\n");
        service.addProject(gradle);
        assertTrue(found(find("GradleBase"), "GradleBase"), "CONTROL: the type of the default folder is found");
        assertFalse(found(find("AddedByGradleSourceSet"), "AddedByGradleSourceSet"), "CONTROL: the type does not exist before the change");

        Files.writeString(gradle.resolve("build.gradle"), "plugins {\n    id 'java'\n}\nsourceSets {\n    main {\n        java {\n            srcDir 'extra/gradle'\n        }\n    }\n}\n");
        Path type = gradle.resolve("extra/gradle/com/example/AddedByGradleSourceSet.java");
        Files.createDirectories(type.getParent());
        Files.writeString(type, "package com.example;\npublic class AddedByGradleSourceSet {\n}\n");

        assertTrue(found(find("AddedByGradleSourceSet"), "AddedByGradleSourceSet"), "the next search finds the type of the sourceSets folder the build.gradle gained");
        assertTrue(found(find("GradleBase"), "GradleBase"), "while the type of the default folder is still found");
    }

    @Test
    @DisplayName("refresh_workspace's own answer does not tell the caller to run refresh_workspace")
    void theRefreshAnswerDoesNotAskForARefresh() throws Exception {
        wire();
        call("search_symbols");
        edit(root().resolve("pom.xml"));

        String said = said(call("refresh_workspace"));

        assertFalse(said.contains("Build file changed on disk"), "the remedy is not told to run itself: " + said);
    }
}
