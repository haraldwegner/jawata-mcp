package org.jawata.resident.project;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class JavaVersionPropertyLevelTest {

    private static String pom(String properties) {
        return """
            <?xml version="1.0" encoding="UTF-8"?>
            <project xmlns="http://maven.apache.org/POM/4.0.0">
                <modelVersion>4.0.0</modelVersion>
                <parent>
                    <groupId>org.springframework.boot</groupId>
                    <artifactId>spring-boot-starter-parent</artifactId>
                    <version>3.5.0</version>
                </parent>
                <groupId>org.example</groupId>
                <artifactId>petclinic-like</artifactId>
                <version>1.0.0</version>
                <properties>
            %s
                </properties>
            </project>
            """.formatted(properties);
    }

    private static Path projectWith(Path root, String properties) throws Exception {
        Files.writeString(root.resolve("pom.xml"), pom(properties));
        return root;
    }

    @Test
    @DisplayName("mcp#99: a pom whose only declaration is the java.version property gives that level")
    void javaVersionPropertyIsTheDeclaredLevel(@TempDir Path root) throws Exception {
        Path project = projectWith(root, "<java.version>17</java.version>");

        assertEquals(Optional.of("17"), ProjectImporter.readComplianceLevel(project));
    }

    @Test
    @DisplayName("mcp#99: an explicit maven.compiler.release still wins over java.version")
    void explicitCompilerReleaseStillWins(@TempDir Path root) throws Exception {
        Path project = projectWith(root,
            "<java.version>17</java.version><maven.compiler.release>21</maven.compiler.release>");

        assertEquals(Optional.of("21"), ProjectImporter.readComplianceLevel(project));
    }

    @Test
    @DisplayName("mcp#99: a pom declaring no level at all still declares none")
    void noDeclarationStaysUndeclared(@TempDir Path root) throws Exception {
        Path project = projectWith(root, "<project.build.sourceEncoding>UTF-8</project.build.sourceEncoding>");

        assertEquals(Optional.empty(), ProjectImporter.readComplianceLevel(project));
    }
}
