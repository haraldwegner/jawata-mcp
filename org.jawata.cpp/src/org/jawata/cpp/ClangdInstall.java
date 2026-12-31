package org.jawata.cpp;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The clangd jawata uses for C++: found on the PATH, its version read from {@code --version}.
 * Sprint 35a M8 slice A.
 */
public final class ClangdInstall {

    private static final int MINIMUM_MAJOR = 20;
    private static final long ANSWER_SECONDS = 10;
    private static final Pattern VERSION = Pattern.compile("clangd version (\\d+)\\.(\\d+)\\.(\\d+)");
    // On Windows the program files carry ".exe" (clangd.exe, clangd-20.exe); a lookup of the bare name alone found none there.
    private static final Pattern NUMBERED = Pattern.compile("clangd-(\\d+)(\\.exe)?");
    private static final List<String> PLAIN_NAMES = List.of("clangd", "clangd.exe");
    // Windows also takes a clangd.cmd launcher (a fake clangd can only be started through one from Java).
    private static final Pattern NUMBERED_WINDOWS = Pattern.compile("clangd-(\\d+)(\\.exe|\\.cmd)?");
    private static final List<String> PLAIN_NAMES_WINDOWS = List.of("clangd", "clangd.exe", "clangd.cmd");

    private final Path executable;
    private final String version;

    ClangdInstall(Path executable, String version) {
        this.executable = executable;
        this.version = version;
    }

    /** The clangd program found on the PATH. */
    public Path executable() {
        return executable;
    }

    /** The version read from the program, like "23.1.8". */
    String version() {
        return version;
    }

    /** The major version number of {@link #version()}. */
    int major() {
        return Integer.parseInt(version.substring(0, version.indexOf('.')));
    }

    /** Either the install found, or the sentence refusing it; exactly one of the two is non-null. */
    public record Outcome(ClangdInstall install, String refusal) {
    }

    /** Finds clangd on the PATH value given, or refuses with the sentence that says why. */
    public static Outcome find(String pathValue) {
        return find(pathValue, System.getProperty("os.name"));
    }

    /** Finds clangd on the PATH value given for the named operating system; Windows also takes clangd.cmd and clangd-NN.cmd. */
    public static Outcome find(String pathValue, String osName) {
        boolean windows = osName.toLowerCase(java.util.Locale.ROOT).contains("win");
        List<String> plainNames = windows ? PLAIN_NAMES_WINDOWS : PLAIN_NAMES;
        Pattern numbered = windows ? NUMBERED_WINDOWS : NUMBERED;
        List<Path> folders = new ArrayList<>();
        for (String folder : pathValue.split(File.pathSeparator)) {
            if (!folder.isEmpty()) {
                folders.add(Path.of(folder));
            }
        }
        Path candidate = null;
        search:
        for (Path folder : folders) {
            for (String name : plainNames) {
                Path plain = folder.resolve(name);
                if (isExecutableFile(plain)) {
                    candidate = plain;
                    break search;
                }
            }
        }
        if (candidate == null) {
            long best = -1;
            int bestRank = -1;
            for (Path folder : folders) {
                for (Path file : listFiles(folder)) {
                    String fileName = file.getFileName().toString();
                    Matcher m = numbered.matcher(fileName);
                    if (m.matches() && isExecutableFile(file)) {
                        long number = Long.parseLong(m.group(1));
                        int rank = fileName.endsWith(".cmd") ? 0 : 1;
                        if (number > best || (number == best && rank > bestRank)) {
                            best = number;
                            bestRank = rank;
                            candidate = file;
                        }
                    }
                }
            }
        }
        if (candidate == null) {
            return new Outcome(null, "No clangd is installed; jawata needs clangd 20 or newer for C++.");
        }
        return versionIn(candidate);
    }

    private static Outcome versionIn(Path candidate) {
        String path = candidate.toAbsolutePath().toString();
        String unanswered = "The program at " + path + " did not answer --version; jawata needs clangd 20 or newer.";
        List<String> lines;
        try {
            Process process = new ProcessBuilder(path, "--version").redirectErrorStream(true).start();
            CompletableFuture<byte[]> output = CompletableFuture.supplyAsync(() -> readAll(process));
            if (!process.waitFor(ANSWER_SECONDS, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                return new Outcome(null, unanswered);
            }
            lines = List.of(new String(output.get(), StandardCharsets.UTF_8).split("\\R"));
        } catch (IOException | ExecutionException e) {
            return new Outcome(null, unanswered);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new Outcome(null, unanswered);
        }
        for (String line : lines) {
            if (line.startsWith("Apple") && line.contains("clangd version")) {
                return new Outcome(null, "The installed clangd at " + path
                    + " is Apple's, which carries Apple's own version number; install LLVM's clangd 20 or newer.");
            }
        }
        for (String line : lines) {
            Matcher m = VERSION.matcher(line);
            if (m.find()) {
                String version = m.group(1) + "." + m.group(2) + "." + m.group(3);
                int major = Integer.parseInt(m.group(1));
                // MINIMUM_MAJOR = 20: the smallest major version jawata accepts for C++.
                if (major < MINIMUM_MAJOR) {
                    return new Outcome(null, "The installed clangd is version " + version + " at " + path
                        + "; jawata needs 20 or newer.");
                }
                return new Outcome(new ClangdInstall(candidate, version), null);
            }
        }
        return new Outcome(null, "The program at " + path + " printed no clangd version; jawata needs clangd 20 or newer.");
    }

    private static byte[] readAll(Process process) {
        try {
            return process.getInputStream().readAllBytes();
        } catch (IOException e) {
            return new byte[0];
        }
    }

    private static boolean isExecutableFile(Path file) {
        return Files.isRegularFile(file) && Files.isExecutable(file);
    }

    private static List<Path> listFiles(Path folder) {
        List<Path> files = new ArrayList<>();
        try (var stream = Files.list(folder)) {
            stream.forEach(files::add);
        } catch (IOException e) {
            return List.of();
        }
        return files;
    }
}
