package org.jawata.mcp.engine;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Enumeration;
import java.util.List;
import java.util.stream.Stream;

import org.jawata.cpp.CppProvider;
import org.jawata.mcp.change.ChangeContext;
import org.jawata.mcp.change.ChangeEngine;
import org.jawata.mcp.change.GatedApply;
import org.jawata.mcp.contract.FakeHost;
import org.jawata.spi.host.Reconciler;
import org.jawata.spi.host.WorkspaceWrites;
import org.jawata.spi.lang.LoadedWorkspace;
import org.jawata.spi.lang.ProviderContext;
import org.jawata.spi.lang.Renaming;
import org.jawata.spi.lang.SymbolAddress;
import org.junit.jupiter.api.Test;
import org.osgi.framework.Bundle;
import org.osgi.framework.FrameworkUtil;

/**
 * The C++ rename through the engine's gate: a rename that declares a member twice is refused and taken back, and a rename that
 * compiles is kept. The sample is copied from the org.jawata.cpp bundle's /sample folder, and the real clangd of the machine answers.
 */
class CppRenameGateTest {

    private static final String SHAPE = "include/geometry/shape.hpp";

    /** The four files the rename of Shape::area touches. */
    private static final String[] FOUR = {
        "include/geometry/shape.hpp", "src/circle.cpp", "src/report.cpp", "src/square.cpp"
    };

    /** A provider with its project loaded beside a copy of the sample, and the context the gate applies changes in. */
    private record Gate(CppProvider provider, ProviderContext ports, ChangeContext context, LoadedWorkspace workspace,
                        LoadedWorkspace.ProjectInfo project, Path root) {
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
        Path root = Files.createTempDirectory(Paths.get("/tmp"), "jawata-gate-");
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
        Path build = root.resolve("build");
        List<String> sources = List.of("src/circle.cpp", "src/report.cpp", "src/square.cpp", "src/standalone.cpp",
            "tests/sample_tests.cpp");
        StringBuilder json = new StringBuilder("[\n");
        for (int i = 0; i < sources.size(); i++) {
            String file = root.resolve(sources.get(i)).toString();
            json.append("  {\"directory\": \"").append(build).append("\", \"file\": \"").append(file)
                .append("\", \"command\": \"c++ -std=c++20 -I").append(root.resolve("include")).append(" -c ")
                .append(file).append("\"}");
            json.append(i < sources.size() - 1 ? ",\n" : "\n");
        }
        json.append("]\n");
        Files.createDirectories(build);
        Files.writeString(build.resolve("compile_commands.json"), json.toString());
    }

    private static Gate gateOf(Path root) throws Exception {
        CppProvider provider = new CppProvider();
        Reconciler reconciler = new FakeHost.Counting();
        ProviderContext ports = new ProviderContext() {
            @Override
            public Reconciler reconciler() {
                return reconciler;
            }

            @Override
            public WorkspaceWrites writes() {
                return WorkspaceWrites.DIRECT;
            }
        };
        LoadedWorkspace workspace = provider.workspace(ports).orElseThrow();
        LoadedWorkspace.ProjectInfo project = workspace.addProjectAt(root);
        ChangeContext context = new ChangeContext(WorkspaceWrites.DIRECT, reconciler, provider.verdict(ports), provider.paths(ports));
        return new Gate(provider, ports, context, workspace, project, root);
    }

    private static void closeGate(Gate gate) throws IOException {
        gate.workspace().removeProject(gate.project().key());
        deleteTree(gate.root());
    }

    private static void deleteTree(Path root) throws IOException {
        try (Stream<Path> walk = Files.walk(root)) {
            for (Path path : walk.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(path);
            }
        }
    }

    private static Path fileOf(Path root, String relative) {
        return root.resolve(relative).toAbsolutePath().normalize();
    }

    private static List<byte[]> bytesOf(Path root) throws IOException {
        List<byte[]> bytes = new ArrayList<>();
        for (String relative : FOUR) {
            bytes.add(Files.readAllBytes(fileOf(root, relative)));
        }
        return bytes;
    }

    private static void assertIdentical(List<byte[]> before, List<byte[]> after) {
        assertEquals(before.size(), after.size(), "the number of files");
        for (int i = 0; i < before.size(); i++) {
            assertTrue(Arrays.equals(before.get(i), after.get(i)), "not byte-identical: " + FOUR[i]);
        }
    }

    /** The rename of Shape::area at shape.hpp line 10, character 19 (0-based), prepared by the provider's own renaming. */
    private static Renaming.Prepared renameShapeArea(Gate gate, String newName) {
        Renaming renaming = gate.provider().renaming(gate.ports()).orElseThrow();
        return renaming.rename(new SymbolAddress.At(fileOf(gate.root(), SHAPE).toString(), 10, 19), newName);
    }

    @Test
    void aRenameThatBreaksTheCompileIsRefusedAndTheFilesAreByteIdentical() throws Exception {
        Path root = copySample();
        Gate gate = gateOf(root);
        try {
            List<byte[]> before = bytesOf(root);
            GatedApply.Result result = GatedApply.perform(renameShapeArea(gate, "extent").change(), gate.context(),
                GatedApply.Mode.UNDO);
            assertAll(
                () -> assertTrue(result.refused(), "a rename that declares extent twice was not refused"),
                () -> assertTrue(result.undone(), "the refused rename was not undone"),
                () -> assertTrue(result.introduced().stream().anyMatch(m -> m.contains("cannot be redeclared")),
                    "introduced: " + result.introduced()),
                () -> assertIdentical(before, bytesOf(root)));
        } finally {
            closeGate(gate);
        }
    }

    @Test
    void aRenameThatCompilesIsKept() throws Exception {
        Path root = copySample();
        Gate gate = gateOf(root);
        try {
            List<byte[]> before = bytesOf(root);
            GatedApply.Result result = GatedApply.perform(renameShapeArea(gate, "diameter").change(), gate.context(),
                GatedApply.Mode.UNDO);
            assertFalse(result.refused(), "got: " + result.failure());
            assertTrue(result.introduced().isEmpty(), "introduced: " + result.introduced());
            String report = Files.readString(fileOf(root, "src/report.cpp"));
            assertTrue(report.contains("first.diameter()") && !report.contains(".area()"), "report.cpp: " + report);
            String shape = Files.readString(fileOf(root, SHAPE));
            assertTrue(shape.contains("virtual double diameter() const = 0;"), "shape.hpp: " + shape);
            ChangeEngine.perform(result.outcome().undoChange(), gate.context());
            assertIdentical(before, bytesOf(root));
        } finally {
            closeGate(gate);
        }
    }

    @Test
    void theBrokenRenameNamesTheIncluderInItsRefusal() throws Exception {
        Path root = copySample();
        Gate gate = gateOf(root);
        try {
            GatedApply.Result result = GatedApply.perform(renameShapeArea(gate, "extent").change(), gate.context(),
                GatedApply.Mode.UNDO);
            String failure = result.failure();
            assertTrue(failure != null && failure.contains("cannot be redeclared"), "refusal: " + failure);
        } finally {
            closeGate(gate);
        }
    }
}
