package org.jawata.mcp.java.dap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Optional;
import java.util.stream.Stream;

import org.jawata.mcp.fixtures.TestProjectHelper;
import org.jawata.resident.workspace.JdtServiceImpl;
import org.jawata.spi.host.PersonDebugTurn;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

/**
 * P3 Step 6 (row 28i-R11main-7): the debugger's source lookup resolves a type name through the engine's view. With two loaded copies
 * that both declare the type, the answer is empty, not one copy's file.
 */
class DapFaceSourceOfTest {

    private static final String TYPE = "com.example.SharedHelper";
    private static final String FILE = "src/main/java/com/example/SharedHelper.java";

    @RegisterExtension
    TestProjectHelper fixtures = new TestProjectHelper();

    private Path twoCopiesOfTheFixture(JdtServiceImpl service) throws Exception {
        Path aDir = fixtures.getTempDirectory().resolve("simple-maven");
        Path bDir = fixtures.getTempDirectory().resolve("simple-maven-b");
        copyTree(aDir, bDir);
        service.addProject(bDir);
        return bDir;
    }

    private static void copyTree(Path from, Path to) throws IOException {
        try (Stream<Path> walk = Files.walk(from)) {
            for (Path source : walk.toList()) {
                Path target = to.resolve(from.relativize(source).toString());
                if (Files.isDirectory(source)) {
                    Files.createDirectories(target);
                } else {
                    Files.copy(source, target, StandardCopyOption.REPLACE_EXISTING);
                }
            }
        }
    }

    @Test
    @DisplayName("with two loaded copies that both declare the type, sourceOf answers empty and not one copy's file")
    void twoCopiesOfTheTypeAnswerNoSource() throws Exception {
        JdtServiceImpl service = fixtures.loadProjectCopy("simple-maven");
        twoCopiesOfTheFixture(service);
        PersonDebugTurn turn = new PersonDebugTurn();
        DapFace face = new DapFace(() -> () -> turn, () -> service);

        Optional<Path> source = face.sourceOf(TYPE);

        assertEquals(Optional.empty(), source, "two copies declare " + TYPE + " and the answer must be empty");
    }

    @Test
    @DisplayName("with one loaded copy, sourceOf answers that copy's SharedHelper.java")
    void oneCopyAnswersItsFile() throws Exception {
        JdtServiceImpl service = fixtures.loadProjectCopy("simple-maven");
        PersonDebugTurn turn = new PersonDebugTurn();
        DapFace face = new DapFace(() -> () -> turn, () -> service);
        Path expected = fixtures.getTempDirectory().resolve("simple-maven").resolve(FILE);

        Optional<Path> source = face.sourceOf(TYPE);

        assertTrue(source.isPresent(), "one copy declares " + TYPE + " and its source must be answered");
        assertEquals(expected.toRealPath(), source.get().toRealPath());
    }

    @Test
    @DisplayName("with two loaded copies, a type no project declares answers empty")
    void aTypeNoProjectDeclaresAnswersEmpty() throws Exception {
        JdtServiceImpl service = fixtures.loadProjectCopy("simple-maven");
        twoCopiesOfTheFixture(service);
        PersonDebugTurn turn = new PersonDebugTurn();
        DapFace face = new DapFace(() -> () -> turn, () -> service);

        Optional<Path> source = face.sourceOf("com.no.such.Type");

        assertEquals(Optional.empty(), source);
    }
}
