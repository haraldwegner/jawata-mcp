package org.jawata.cpp;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.URL;
import java.nio.file.FileSystemException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Enumeration;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import org.osgi.framework.Bundle;
import org.osgi.framework.FrameworkUtil;

/**
 * A fresh copy of the C++ sample under /tmp. The sample rides in this test bundle under /sample; the copy is configured,
 * built and tested only in its own folder, never in the checkout.
 */
final class SampleCopy {

    /** The time limit of every process the fixture starts. */
    private static final long LIMIT_SECONDS = 120;

    /** The exit code and the captured output of one process. */
    static final class Result {
        final int exit;
        final String output;

        Result(int exit, String output) {
            this.exit = exit;
            this.output = output;
        }
    }

    /** One walk-and-delete pass over the copy's folder. */
    @FunctionalInterface
    interface Pass {
        void run(Path root) throws IOException;
    }

    private final Path root;

    private SampleCopy(Path root) {
        this.root = root;
    }

    /** Copies every entry of the bundle's /sample folder into a new folder under /tmp, keeping the relative paths. */
    static SampleCopy fresh() {
        Bundle bundle = FrameworkUtil.getBundle(SampleCopy.class);
        if (bundle == null) {
            throw new IllegalStateException("the sample is read only inside the framework: this class has no bundle");
        }
        Enumeration<URL> entries = bundle.findEntries("/sample", "*", true);
        if (entries == null) {
            throw new IllegalStateException("the bundle holds no /sample folder");
        }
        Path root;
        try {
            root = Files.createTempDirectory("jawata-cppsample-").toRealPath();
        } catch (IOException e) {
            throw new IllegalStateException("cannot make a folder in the temp folder: " + e.getMessage(), e);
        }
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
            try {
                Files.createDirectories(target.getParent());
                try (InputStream in = url.openStream()) {
                    Files.copy(in, target);
                }
            } catch (IOException e) {
                throw new IllegalStateException("cannot copy " + relative + ": " + e.getMessage(), e);
            }
        }
        if (!Files.isRegularFile(root.resolve("CMakeLists.txt"))) {
            throw new IllegalStateException("the bundle holds no /sample/CMakeLists.txt");
        }
        return new SampleCopy(root);
    }

    /** A copy whose folder is the given one, for a test that needs a root of its own name; no sample is copied. */
    static SampleCopy at(Path root) {
        return new SampleCopy(root);
    }

    Path root() {
        return root;
    }

    /** Writes the copy's compile database by hand into its build folder, for the five units of the sample. */
    void writeCompileDatabase() {
        Path build = root.resolve("build");
        List<String> sources = List.of("src/circle.cpp", "src/report.cpp", "src/square.cpp", "src/standalone.cpp",
            "tests/sample_tests.cpp");
        com.fasterxml.jackson.databind.ObjectMapper mapper = new com.fasterxml.jackson.databind.ObjectMapper();
        com.fasterxml.jackson.databind.node.ArrayNode entries = mapper.createArrayNode();
        for (String source : sources) {
            String file = root.resolve(source).toString();
            com.fasterxml.jackson.databind.node.ObjectNode entry = mapper.createObjectNode();
            entry.put("directory", build.toString());
            entry.put("file", file);
            entry.put("command", "c++ -std=c++20 -I" + root.resolve("include") + " -c " + file);
            entries.add(entry);
        }
        try {
            Files.createDirectories(build);
            Files.writeString(build.resolve("compile_commands.json"), mapper.writerWithDefaultPrettyPrinter().writeValueAsString(entries) + "\n");
        } catch (IOException e) {
            throw new IllegalStateException("cannot write the compile database: " + e.getMessage(), e);
        }
    }

    /** Configures the copy with the Ninja generator, in the copy's own build folder. */
    void configure() {
        configure(true);
    }

    /**
     * Configures the copy with the Ninja generator, in the copy's own build folder; the compile database is exported
     * only when the argument asks for it.
     */
    void configure(boolean exportCompileDatabase) {
        List<String> command = new ArrayList<>(List.of("cmake", "-S", root.toString(), "-B",
            root.resolve("build").toString(), "-G", "Ninja"));
        if (exportCompileDatabase) {
            command.add("-DCMAKE_EXPORT_COMPILE_COMMANDS=ON");
        }
        Result r = exec(command);
        if (r.exit != 0) {
            throw new IllegalStateException("cmake configure failed with exit " + r.exit + ":\n" + r.output);
        }
    }

    /** Builds the configured copy. */
    void build() {
        Result r = exec(List.of("cmake", "--build", root.resolve("build").toString()));
        if (r.exit != 0) {
            throw new IllegalStateException("cmake build failed with exit " + r.exit + ":\n" + r.output);
        }
    }

    /** Runs every test case of the copy and answers the exit code and the output. */
    Result ctest() {
        return exec(List.of("ctest", "--test-dir", root.resolve("build").toString(), "--output-on-failure"));
    }

    /** Runs the one test case named, and answers the exit code and the output. */
    Result ctestCase(String name) {
        return exec(List.of("ctest", "--test-dir", root.resolve("build").toString(), "--output-on-failure",
            "-R", "^" + name + "$"));
    }

    /** Removes the copy's folder. */
    void delete() {
        delete(r -> {
            try (Stream<Path> walk = Files.walk(r)) {
                List<Path> all = new ArrayList<>();
                walk.forEach(all::add);
                all.sort(Comparator.reverseOrder());
                for (Path p : all) {
                    Files.deleteIfExists(p);
                }
            }
        }, 10_000);
    }

    /**
     * The folder on the given PATH that holds ninja; on Windows also ninja.exe, as ClangdInstall finds clangd.exe.
     * Throws when there is none, with a sentence that names the build tool.
     */
    static String ninjaOnPath(String osName, String pathValue) {
        boolean windows = osName != null && osName.startsWith("Windows");
        List<String> names = windows ? List.of("ninja", "ninja.exe") : List.of("ninja");
        if (pathValue != null) {
            for (String entry : pathValue.split(File.pathSeparator)) {
                if (entry.isEmpty()) {
                    continue;
                }
                for (String name : names) {
                    Path candidate = Paths.get(entry, name);
                    if (Files.isRegularFile(candidate) && Files.isExecutable(candidate)) {
                        return entry;
                    }
                }
            }
        }
        throw new IllegalStateException("the build tool ninja is not on the PATH given; the sample needs it for its Ninja generator");
    }

    /**
     * The folder on the given PATH that holds an executable file named ninja. Throws when there is none, with a
     * sentence that names the build tool.
     */
    static String ninjaOnPath(String pathValue) {
        return ninjaOnPath(System.getProperty("os.name"), pathValue);
    }

    /** Runs one process in the copy's folder with the ninja folder first on its PATH, waiting at most the limit. */
    private Result exec(List<String> command) {
        String ninjaDir = ninjaOnPath(System.getenv("PATH"));
        Path output;
        try {
            output = Files.createTempFile("jawata-cppsample-out-", ".log");
        } catch (IOException e) {
            throw new IllegalStateException("cannot make an output file: " + e.getMessage(), e);
        }
        try {
            ProcessBuilder pb = new ProcessBuilder(command).directory(root.toFile())
                .redirectErrorStream(true).redirectOutput(output.toFile());
            pb.environment().put("PATH", ninjaDir + File.pathSeparator + System.getenv("PATH"));
            Process p = pb.start();
            boolean done;
            try {
                done = p.waitFor(LIMIT_SECONDS, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                p.destroyForcibly();
                Thread.currentThread().interrupt();
                throw new IllegalStateException("interrupted while waiting for " + command.get(0), e);
            }
            if (!done) {
                p.destroyForcibly();
                throw new IllegalStateException(command.get(0) + " did not finish within " + LIMIT_SECONDS + " seconds");
            }
            return new Result(p.exitValue(), Files.readString(output));
        } catch (IOException e) {
            throw new IllegalStateException("cannot run " + command.get(0) + ": " + e.getMessage(), e);
        } finally {
            try {
                Files.deleteIfExists(output);
            } catch (IOException ignored) {
                // the output file is ours under the temporary folder; a leftover file is harmless
            }
        }
    }

    void delete(Pass pass, long boundMillis) {
        if (!Files.exists(root)) {
            return;
        }
        long deadline = System.currentTimeMillis() + boundMillis;
        while (true) {
            try {
                pass.run(root);
                return;
            } catch (FileSystemException | UncheckedIOException e) {
                if (!Files.exists(root)) {
                    return;
                }
                if (System.currentTimeMillis() >= deadline) {
                    throw cannotRemove(e);
                }
                pauseBeforeAnotherPass();
            } catch (IOException e) {
                throw cannotRemove(e);
            }
        }
    }

    private IllegalStateException cannotRemove(Exception e) {
        return new IllegalStateException("cannot remove " + root + ": " + e.getMessage(), e);
    }

    private static void pauseBeforeAnotherPass() {
        try {
            Thread.sleep(50);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted while waiting to remove a copy", e);
        }
    }
}
