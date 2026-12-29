package org.jawata.mcp.java;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.jawata.mcp.engine.EditorSettings;
import org.jawata.mcp.engine.LanguageAwareReconciler;
import org.jawata.mcp.fixtures.TestProjectHelper;
import org.jawata.mcp.java.JavaBuildVerdict;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.mcp.tools.CompileWorkspaceTool;
import org.jawata.resident.workspace.JdtServiceImpl;
import org.jawata.resident.workspace.OwnedReconciler;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import javax.tools.ToolProvider;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The annotation-processing pass of the engine's compile (Sprint 28l, S10c fix mcp 3). A fixture project holds
 * {@code src/Hello.java}, which uses a class {@code GeneratedHello} that only a processor on the project's classpath generates.
 * With the setting on the compile resolves it; with the setting off the compile still reports it unresolved.
 */
class AnnotationProcessingPassTest {

    private static final String SETTING = "jawata.annotation.processing";
    private static final String UNRESOLVED = "GeneratedHello cannot be resolved";

    @RegisterExtension
    TestProjectHelper helper = new TestProjectHelper();

    @RegisterExtension
    org.jawata.mcp.fixtures.AnnotationProcessingStateGuard guard = new org.jawata.mcp.fixtures.AnnotationProcessingStateGuard();

    private Path project;

    @BeforeEach
    void setUp() throws Exception {
        project = helper.copyFixtureAs("compile-clean", "apt-proj");
        Files.createDirectories(project.resolve("src"));
        Files.writeString(project.resolve("src/Hello.java"),
            "public class Hello {\n    GeneratedHello generated = new GeneratedHello();\n}\n");
        Path processorJar = buildProcessorJar();
        Files.writeString(project.resolve(".classpath"),
            "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n"
            + "<classpath>\n"
            + "    <classpathentry kind=\"src\" path=\"src\"/>\n"
            + "    <classpathentry kind=\"lib\" path=\"" + processorJar.toAbsolutePath() + "\"/>\n"
            + "    <classpathentry kind=\"output\" path=\"bin\"/>\n"
            + "</classpath>\n");
    }

    @Test
    void withTheSettingOnGeneratedHelloResolves() throws Exception {
        EditorSettings.set(SETTING, "true");

        String diagnostics = compileDiagnostics();

        assertFalse(diagnostics.contains(UNRESOLVED),
            "with the setting on the processor must generate GeneratedHello; diagnostics=" + diagnostics);
    }

    @Test
    void withTheSettingOffGeneratedHelloStaysUnresolved() throws Exception {
        EditorSettings.set(SETTING, "false");

        String diagnostics = compileDiagnostics();

        assertTrue(diagnostics.contains(UNRESOLVED + " to a type"),
            "with the setting off GeneratedHello must stay unresolved in src/Hello.java; diagnostics=" + diagnostics);
    }

    /** Loads the fixture project and runs {@code compile_workspace}; answers the diagnostics the compile reports. */
    private String compileDiagnostics() throws Exception {
        JdtServiceImpl service = helper.disposeAfter(new JdtServiceImpl());
        service.loadProject(project);
        CompileWorkspaceTool tool = new CompileWorkspaceTool(() -> service,
            () -> new JavaBuildVerdict(service),
            () -> new LanguageAwareReconciler(new OwnedReconciler(() -> service), () -> java.util.List.of(new JavaProvider(() -> service))));
        ToolResponse response = tool.execute(new ObjectMapper().createObjectNode());
        assertTrue(response.isSuccess(), "compile_workspace must answer; got: " + response.getError());
        @SuppressWarnings("unchecked")
        Map<String, Object> data = (Map<String, Object>) response.getData();
        return String.valueOf(data.get("diagnostics"));
    }

    /** Compiles a processor that generates {@code GeneratedHello} and packs it, with its service entry, into a jar. */
    private Path buildProcessorJar() throws Exception {
        Path dir = helper.getTempDirectory().resolve("processor");
        Path src = dir.resolve("src/gen");
        Path classes = dir.resolve("classes");
        Files.createDirectories(src);
        Files.createDirectories(classes);
        Files.writeString(src.resolve("GenProcessor.java"),
            "package gen;\n"
            + "import java.io.Writer;\n"
            + "import java.util.Set;\n"
            + "import javax.annotation.processing.*;\n"
            + "import javax.lang.model.SourceVersion;\n"
            + "import javax.lang.model.element.TypeElement;\n"
            + "@SupportedAnnotationTypes(\"*\")\n"
            + "public class GenProcessor extends AbstractProcessor {\n"
            + "    private boolean done;\n"
            + "    @Override public SourceVersion getSupportedSourceVersion() { return SourceVersion.latestSupported(); }\n"
            + "    @Override public boolean process(Set<? extends TypeElement> annotations, RoundEnvironment round) {\n"
            + "        if (done) { return false; }\n"
            + "        done = true;\n"
            + "        try (Writer w = processingEnv.getFiler().createSourceFile(\"GeneratedHello\").openWriter()) {\n"
            + "            w.write(\"public class GeneratedHello {}\");\n"
            + "        } catch (java.io.IOException e) {\n"
            + "            throw new RuntimeException(e);\n"
            + "        }\n"
            + "        return false;\n"
            + "    }\n"
            + "}\n");
        int status = ToolProvider.getSystemJavaCompiler().run(null, null, null,
            "-d", classes.toString(), src.resolve("GenProcessor.java").toString());
        assertTrue(status == 0, "the test processor must compile");

        Path jar = dir.resolve("processor.jar");
        try (OutputStream out = Files.newOutputStream(jar); JarOutputStream jos = new JarOutputStream(out)) {
            jos.putNextEntry(new JarEntry("META-INF/services/javax.annotation.processing.Processor"));
            jos.write("gen.GenProcessor\n".getBytes(StandardCharsets.UTF_8));
            jos.closeEntry();
            jos.putNextEntry(new JarEntry("gen/GenProcessor.class"));
            jos.write(Files.readAllBytes(classes.resolve("gen/GenProcessor.class")));
            jos.closeEntry();
        }
        return jar;
    }
}
