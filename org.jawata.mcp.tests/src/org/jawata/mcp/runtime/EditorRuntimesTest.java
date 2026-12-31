package org.jawata.mcp.runtime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import org.eclipse.core.resources.IProject;
import org.eclipse.jdt.core.IJavaProject;
import org.eclipse.jdt.core.JavaCore;
import org.jawata.core.IJdtService;
import org.jawata.core.JavaRuntimes;
import org.jawata.core.LoadedProject;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Sprint 28l, S10c fix round 2, instruction 2: the Java runtimes an editor declares for the child JVMs. {@link EditorRuntimes} keeps the
 * usable entries, answers a project's runtime by its compiler compliance or the default entry, and puts the editor's runtime ahead of
 * the host's.
 */
class EditorRuntimesTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @TempDir
    Path temp;

    @AfterEach
    void emptyTheEditorsRuntimes() {
        EditorRuntimes.apply(null);
        ChildJvm.hostedBy(null, null);
    }

    /** The editor's runtimes, answering as a runtimes object with no host behind it. */
    private static JavaRuntimes editor() {
        return EditorRuntimes.over(null);
    }

    /** A runtime home holding bin/java (or the binary named). */
    private Path home(String name, String binary) throws Exception {
        Path home = temp.resolve(name);
        Files.createDirectories(home.resolve("bin"));
        Files.createFile(home.resolve("bin").resolve(binary));
        return home;
    }

    private static JsonNode entry(String name, Path path, boolean isDefault) {
        return entry(name, path.toString(), isDefault);
    }

    /** An entry whose path is the text given, as it stands in the settings. */
    private static JsonNode entry(String name, String pathText, boolean isDefault) {
        return JSON.createObjectNode().put("name", name).put("path", pathText).put("default", isDefault);
    }

    /** Settings holding the entries under the nested key jawataJava.runtimes. */
    private static JsonNode nestedRuntimes(JsonNode... entries) {
        var runtimes = JSON.createArrayNode();
        for (JsonNode entry : entries) {
            runtimes.add(entry);
        }
        var java = JSON.createObjectNode();
        java.set("runtimes", runtimes);
        var settings = JSON.createObjectNode();
        settings.set("jawataJava", java);
        return settings;
    }

    /** Settings holding the entries under the flat key jawataJava.runtimes. */
    private static JsonNode flatRuntimes(JsonNode... entries) {
        var runtimes = JSON.createArrayNode();
        for (JsonNode entry : entries) {
            runtimes.add(entry);
        }
        var settings = JSON.createObjectNode();
        settings.set("jawataJava.runtimes", runtimes);
        return settings;
    }

    /** A project whose compiler compliance option reads the given value. */
    private static IJavaProject projectWithCompliance(String compliance) {
        return projectNamed("project", compliance);
    }

    private static IJavaProject projectNamed(String name, String compliance) {
        IProject project = (IProject) Proxy.newProxyInstance(EditorRuntimesTest.class.getClassLoader(), new Class<?>[] {IProject.class},
            (proxy, method, args) -> "getName".equals(method.getName()) ? name : objectMethod(proxy, method.getName(), args));
        return (IJavaProject) Proxy.newProxyInstance(EditorRuntimesTest.class.getClassLoader(), new Class<?>[] {IJavaProject.class},
            (proxy, method, args) -> switch (method.getName()) {
                case "getOption" -> JavaCore.COMPILER_COMPLIANCE.equals(args[0]) ? compliance : null;
                case "getProject" -> project;
                default -> objectMethod(proxy, method.getName(), args);
            });
    }

    private static Object objectMethod(Object proxy, String name, Object[] args) {
        return switch (name) {
            case "hashCode" -> System.identityHashCode(proxy);
            case "equals" -> proxy == args[0];
            case "toString" -> "proxy";
            default -> throw new UnsupportedOperationException(name);
        };
    }

    /** A model holding the given projects, as far as the child-JVM resolver looks: its {@code allProjects()}. */
    private static IJdtService modelHolding(IJavaProject... projects) {
        return (IJdtService) Proxy.newProxyInstance(EditorRuntimesTest.class.getClassLoader(), new Class<?>[] {IJdtService.class},
            (proxy, method, args) -> {
                if ("allProjects".equals(method.getName())) {
                    List<LoadedProject> loaded = new ArrayList<>();
                    for (IJavaProject project : projects) {
                        loaded.add(new LoadedProject(project.getProject().getName(), Path.of("/p"), project, null, null, Instant.EPOCH,
                            0, 0, List.of(), null, List.of()));
                    }
                    return loaded;
                }
                return objectMethod(proxy, method.getName(), args);
            });
    }

    /** The nested shape fills the list, and so does the flat one. */
    @Test
    @DisplayName("the nested shape and the flat shape both fill the list")
    void nestedAndFlatShapesFillTheList() throws Exception {
        Path home = home("jdk21", "java");

        EditorRuntimes.apply(nestedRuntimes(entry("JavaSE-21", home, false)));
        assertEquals(home, editor().jreFor(projectWithCompliance("21")));

        EditorRuntimes.apply(flatRuntimes(entry("JavaSE-21", home, false)));
        assertEquals(home, editor().jreFor(projectWithCompliance("21")));
    }

    /** A blank name, a blank path or a path without bin/java is dropped, and bin/java.exe alone is kept. */
    @Test
    @DisplayName("an entry with a blank name, a blank path or no bin/java is dropped, and bin/java.exe alone is kept")
    void unusableEntriesAreDropped() throws Exception {
        Path empty = Files.createDirectories(temp.resolve("empty"));
        Path good = home("good", "java");
        Path exe = home("windows", "java.exe");

        EditorRuntimes.apply(nestedRuntimes(entry("", good, true)));
        assertNull(editor().jreFor(projectWithCompliance("17")), "a blank name is dropped, default included");

        EditorRuntimes.apply(nestedRuntimes(entry("JavaSE-17", " ", false)));
        assertNull(editor().jreFor(projectWithCompliance("17")), "a blank path is dropped");

        EditorRuntimes.apply(nestedRuntimes(entry("JavaSE-17", empty, false)));
        assertNull(editor().jreFor(projectWithCompliance("17")), "a path without bin/java is dropped");

        EditorRuntimes.apply(nestedRuntimes(entry("JavaSE-17", exe, false)));
        assertEquals(exe, editor().jreFor(projectWithCompliance("17")), "bin/java.exe alone is kept");
    }

    /** An absent node empties the list. */
    @Test
    @DisplayName("an absent node empties the list")
    void absentNodeEmptiesTheList() throws Exception {
        Path home = home("jdk21", "java");
        EditorRuntimes.apply(nestedRuntimes(entry("JavaSE-21", home, false)));

        EditorRuntimes.apply(JSON.readTree("{}"));

        assertNull(editor().jreFor(projectWithCompliance("21")));
    }

    /** The runtime named after the compliance, else the default entry, else none. */
    @Test
    @DisplayName("jreFor answers the runtime named by compliance, else the default, else null")
    void jreForMatchesNameThenDefault() throws Exception {
        Path jdk21 = home("jdk21", "java");
        Path jdk17 = home("jdk17", "java");
        EditorRuntimes.apply(nestedRuntimes(entry("JavaSE-21", jdk21, false), entry("JavaSE-17", jdk17, true)));

        assertEquals(jdk21, editor().jreFor(projectWithCompliance("21")));
        assertEquals(jdk17, editor().jreFor(projectWithCompliance("8")), "no name matches: the default entry");

        EditorRuntimes.apply(nestedRuntimes(entry("JavaSE-21", jdk21, false)));
        assertNull(editor().jreFor(projectWithCompliance("8")), "no name matches and no default: none");
    }

    /** The editor's runtime is answered first, then the fallback's, then none. */
    @Test
    @DisplayName("over answers the editor's runtime first, the fallback's when the editor has none, and null when both have none")
    void overPrefersTheEditor() throws Exception {
        Path editorHome = home("editor21", "java");
        Path host = home("host", "java");
        EditorRuntimes.apply(nestedRuntimes(entry("JavaSE-21", editorHome, false)));
        JavaRuntimes fallback = project -> host;

        assertEquals(editorHome, EditorRuntimes.over(fallback).jreFor(projectWithCompliance("21")));
        assertEquals(host, EditorRuntimes.over(fallback).jreFor(projectWithCompliance("8")), "the editor has none for 8");
        assertNull(EditorRuntimes.over(null).jreFor(projectWithCompliance("8")), "neither has one");
    }

    /** After apply, the child-JVM resolver answers the editor's runtime for the project of that name. */
    @Test
    @DisplayName("after apply the child JVM home of the named project is the editor's runtime")
    void childJvmHomeIsTheEditorsRuntime() throws Exception {
        Path home = home("alpha-jdk", "java");
        EditorRuntimes.apply(nestedRuntimes(entry("JavaSE-21", home, false)));
        IJdtService model = modelHolding(projectNamed("alpha", "21"));

        ChildJvm.hostedBy(EditorRuntimes.over(null), () -> model);

        assertEquals(home, ChildJvm.home("alpha"));
    }

    /**
     * The folder name for the awkward-path test: on Windows a double quote is not legal in a path name, so there the name holds a
     * backslash (as a separator), a blank and a non-ASCII letter; on every other system it holds a backslash and a double quote.
     */
    private static String awkwardRuntimeName() {
        String os = System.getProperty("os.name").toLowerCase(java.util.Locale.ROOT);
        return os.contains("win") ? "jdk 21\\\u00fc 21" : "jdk\\\"21";
    }

    /** A folder whose name holds a backslash and a double quote is read back as the same path. */
    @Test
    @DisplayName("a runtime whose folder name holds a backslash and a double quote is read back as the same path")
    void pathWithBackslashAndQuoteIsReadBack() throws Exception {
        Path home = home(awkwardRuntimeName(), "java");

        EditorRuntimes.apply(nestedRuntimes(entry("JavaSE-21", home, false)));

        assertEquals(home, editor().jreFor(projectWithCompliance("21")));
    }

    /** The awkward folder name is legal on the system it is chosen for. */
    @Test
    @DisplayName("the awkward runtime folder name is a legal path on the system it is chosen for")
    void theAwkwardRuntimeNameIsLegalOnTheSystemItIsChosenFor() throws Exception {
        String name = awkwardRuntimeName();

        Path legal = Path.of(temp.resolve(name).toString());

        if (legal == null) {
            throw new AssertionError("the awkward runtime folder name must give a path");
        }
        if (!System.getProperty("os.name").toLowerCase(java.util.Locale.ROOT).contains("win")
                && !(name.contains("\"") && name.contains("\\"))) {
            throw new AssertionError("off Windows the name holds a double quote and a backslash: " + name);
        }
    }
}
