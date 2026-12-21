package org.jawata.mcp.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;

import javax.tools.JavaCompiler;
import javax.tools.ToolProvider;

import org.eclipse.jdt.core.IJavaProject;
import org.eclipse.jdt.core.IType;
import org.jawata.mcp.fixtures.TestProjectHelper;
import org.jawata.resident.workspace.JdtServiceImpl;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

/**
 * P3 Step 2 (row 28i-R11main-7): {@code JdtServiceImpl#findType} prefers the type of the ONE loaded project that declares it
 * in its own sources over the first project that merely resolves the name (the 28h-C27-16 shape).
 *
 * <p>Project C is loaded FIRST, so it is the default project; it holds {@code com.example.SharedHelper} only as a compiled
 * class in a jar on its classpath. Project A (a copy of {@code simple-maven}) declares it in source and is loaded second.</p>
 */
class FindTypePrefersTheOnlyHolderTest {

    private static final String TYPE = "com.example.SharedHelper";
    private static final String FILE = "src/main/java/com/example/SharedHelper.java";

    @RegisterExtension
    TestProjectHelper fixtures = new TestProjectHelper();

    /** Compiles A's SharedHelper.java and packs the class into {@code jar}; no source of it stays anywhere in C. */
    private static void jarOfSharedHelper(Path source, Path workDir, Path jar) throws IOException {
        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        assertNotNull(compiler, "the test runtime has no system Java compiler");
        Path classes = Files.createDirectories(workDir.resolve("classes"));
        int exit = compiler.run(null, null, null, "-d", classes.toString(), source.toString());
        assertEquals(0, exit, "javac could not compile " + source);
        try (OutputStream out = Files.newOutputStream(jar); JarOutputStream jos = new JarOutputStream(out)) {
            jos.putNextEntry(new JarEntry("com/example/SharedHelper.class"));
            jos.write(Files.readAllBytes(classes.resolve("com/example/SharedHelper.class")));
            jos.closeEntry();
        }
    }

    @Test
    @DisplayName("1: C is the default project and holds SharedHelper only as a jar class; A holds the source: findType answers A's source type")
    void findTypeAnswersTheSourceTypeOfTheOnlyHolderNotTheBinaryOfTheDefaultProject() throws Exception {
        Path aDir = fixtures.copyFixture("simple-maven");
        Path cDir = fixtures.copyFixtureAs("xref-consumer", "stub-consumer");
        Path workDir = Files.createDirectories(fixtures.getTempDirectory().resolve("stub-work"));
        Path jar = workDir.resolve("shared-helper.jar");
        jarOfSharedHelper(aDir.resolve(FILE), workDir, jar);
        // The fixture's /xref-declarer project reference points at a project that is not loaded here; C gets the jar instead.
        Files.writeString(cDir.resolve(".classpath"), """
            <?xml version="1.0" encoding="UTF-8"?>
            <classpath>
                <classpathentry kind="src" path="src/main/java"/>
                <classpathentry kind="lib" path="%s"/>
                <classpathentry kind="con" path="org.eclipse.jdt.launching.JRE_CONTAINER"/>
                <classpathentry kind="output" path="bin"/>
            </classpath>
            """.formatted(jar.toString()));

        JdtServiceImpl service = fixtures.disposeAfter(new JdtServiceImpl());
        service.loadProject(cDir);
        String cKey = service.projectKeys().iterator().next();
        String aKey = service.addProject(aDir).projectKey();

        IJavaProject cProject = service.allProjects().stream()
            .filter(p -> cKey.equals(p.projectKey())).findFirst().orElseThrow().javaProject();
        IType inC = cProject.findType(TYPE);
        assertNotNull(inC, "C does not resolve " + TYPE + " from the jar, so the stub project was not built");
        assertTrue(inC.isBinary(), "C resolves " + TYPE + " but not as a binary type: " + inC);
        assertEquals(List.of(aKey), service.projectsHoldingType(TYPE), "A is the only holder of " + TYPE);

        IType answered = service.findType(TYPE);

        assertNotNull(answered, "findType answered nothing for " + TYPE);
        assertFalse(answered.isBinary(), "findType answered the binary type of the default project C: " + answered);
        assertEquals(aDir.resolve(FILE).toRealPath(),
            answered.getResource().getLocation().toFile().toPath().toRealPath(),
            "findType did not answer A's file");
    }

    @Test
    @DisplayName("2: with one project loaded findType is JavaCore's own answer, and a JDK type is a binary type")
    void withOneProjectLoadedFindTypeIsTheProjectsOwnAnswer() throws Exception {
        JdtServiceImpl service = fixtures.loadProjectCopy("simple-maven");
        IJavaProject project = service.allProjects().iterator().next().javaProject();

        IType own = project.findType(TYPE);
        IType answered = service.findType(TYPE);
        IType string = service.findType("java.lang.String");

        assertNotNull(own, "the project does not resolve " + TYPE);
        assertEquals(own, answered, "findType differs from the project's own findType");
        assertFalse(answered.isBinary(), "the project's own type is a source type");
        assertNotNull(string, "java.lang.String not found");
        assertTrue(string.isBinary(), "java.lang.String is a binary type");
    }
}
