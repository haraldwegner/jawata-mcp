package org.jawata.mcp.engine;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * The sample's compile database as text: five entries, one per source, each with directory, file and command.
 * json is built with Jackson, so every backslash and quote in a path is escaped.
 */
final class SampleCompileDatabase {

    private SampleCompileDatabase() {
    }

    static String json(Path root) {
        Path build = root.resolve("build");
        List<String> sources = List.of("src/circle.cpp", "src/report.cpp", "src/square.cpp", "src/standalone.cpp",
            "tests/sample_tests.cpp");
        ObjectMapper mapper = new ObjectMapper();
        ArrayNode units = mapper.createArrayNode();
        for (String source : sources) {
            String file = root.resolve(source).toString();
            ObjectNode unit = units.addObject();
            unit.put("directory", build.toString());
            unit.put("file", file);
            unit.put("command", "c++ -std=c++20 -I" + root.resolve("include") + " -c " + file);
        }
        try {
            return mapper.writerWithDefaultPrettyPrinter().writeValueAsString(units) + "\n";
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    static void write(Path root) throws IOException {
        Path build = root.resolve("build");
        Files.createDirectories(build);
        Files.writeString(build.resolve("compile_commands.json"), json(root));
    }
}
