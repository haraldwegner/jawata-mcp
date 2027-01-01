package org.jawata.cpp;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * A folder in the system's temp folder holding a launcher named clangd (clangd.cmd on Windows) that is a recording
 * proxy of the real clangd. With --version it passes the real clangd's output and exit code through; otherwise it
 * starts the real clangd with the same arguments and copies the exchange through byte for byte, appending every
 * complete LSP message to a log file as one JSON line {"dir":"c2s"|"s2c","msg":...}. The proxy is the single-file Java
 * program {@link #PROGRAM}, run by the java launcher (JEP 330), so it needs no python3 and runs on Windows too.
 * Sprint 35a M9 slice A1.
 */
final class ClangdTapFolder {

    /** The proxy program. It holds no backslash, so the text block hands it over unchanged. */
    static final String PROGRAM = """
        import java.io.ByteArrayOutputStream;
        import java.io.IOException;
        import java.io.InputStream;
        import java.io.OutputStream;
        import java.nio.charset.StandardCharsets;
        import java.nio.file.Files;
        import java.nio.file.Path;
        import java.nio.file.StandardOpenOption;
        import java.util.ArrayList;
        import java.util.Arrays;
        import java.util.List;
        import java.util.concurrent.TimeUnit;

        /** The recording proxy: the real clangd and the log file come as the properties jawata.tap.real and jawata.tap.log. */
        public class ClangdTap {

            private static final char QUOTE = (char) 34;
            private static final char LF = (char) 10;
            private static final char CR = (char) 13;
            private static Path log;

            public static void main(String[] args) throws Exception {
                log = Path.of(System.getProperty("jawata.tap.log"));
                List<String> command = new ArrayList<>();
                command.add(System.getProperty("jawata.tap.real"));
                command.addAll(Arrays.asList(args));
                ProcessBuilder builder = new ProcessBuilder(command);
                builder.redirectError(ProcessBuilder.Redirect.INHERIT);
                Process child = builder.start();
                if (command.contains("--version")) {
                    child.getOutputStream().close();
                    child.getInputStream().transferTo(System.out);
                    System.out.flush();
                    System.exit(child.waitFor());
                }
                Thread reader = new Thread(() -> pump(child.getInputStream(), System.out, "s2c"));
                reader.setDaemon(true);
                reader.start();
                pump(System.in, child.getOutputStream(), "c2s");
                try {
                    child.getOutputStream().close();
                } catch (IOException e) {
                    // the child has already gone
                }
                if (!child.waitFor(20, TimeUnit.SECONDS)) {
                    child.destroyForcibly();
                    child.waitFor();
                }
                reader.join(10000);
                System.exit(child.exitValue());
            }

            /** Copies framed messages from in to out, recording each body; ends at the end of the input or a broken pipe. */
            private static void pump(InputStream in, OutputStream out, String direction) {
                try {
                    while (true) {
                        ByteArrayOutputStream raw = new ByteArrayOutputStream();
                        Integer length = null;
                        while (true) {
                            String line = readLine(in, raw);
                            if (line == null) {
                                return;
                            }
                            String text = line.strip();
                            if (text.isEmpty()) {
                                break;
                            }
                            int colon = text.indexOf(':');
                            if (colon > 0 && text.substring(0, colon).strip().equalsIgnoreCase("content-length")) {
                                length = Integer.parseInt(text.substring(colon + 1).strip());
                            }
                        }
                        if (length != null) {
                            byte[] body = in.readNBytes(length);
                            raw.write(body);
                            record(direction, body);
                        }
                        out.write(raw.toByteArray());
                        out.flush();
                    }
                } catch (IOException e) {
                    // the other side went away: the exchange is over
                }
            }

            /** One header line up to its newline, also appended to raw; null at the end of the input when nothing was read. */
            private static String readLine(InputStream in, ByteArrayOutputStream raw) throws IOException {
                ByteArrayOutputStream line = new ByteArrayOutputStream();
                int b;
                while ((b = in.read()) != -1) {
                    line.write(b);
                    raw.write(b);
                    if (b == LF) {
                        break;
                    }
                }
                if (line.size() == 0) {
                    return null;
                }
                return line.toString(StandardCharsets.US_ASCII);
            }

            /** Appends one JSON line: the body is JSON already, so it is embedded as it came, its line breaks made spaces. */
            private static synchronized void record(String direction, byte[] body) throws IOException {
                String message = new String(body, StandardCharsets.UTF_8).replace(CR, ' ').replace(LF, ' ');
                String line = "{" + QUOTE + "dir" + QUOTE + ":" + QUOTE + direction + QUOTE + ","
                    + QUOTE + "msg" + QUOTE + ":" + message + "}" + LF;
                Files.writeString(log, line, StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            }
        }
        """;

    private final Path folder;
    private final Path log;

    private ClangdTapFolder(Path folder, Path log) {
        this.folder = folder;
        this.log = log;
    }

    /** Makes the folder with the proxy named clangd (clangd.cmd on Windows), which runs the real clangd at the path given. */
    static ClangdTapFolder make(Path realClangd) {
        Path folder;
        try {
            folder = Files.createTempDirectory("jawata-clangdtap-").toRealPath();
        } catch (IOException e) {
            throw new IllegalStateException("cannot make a folder in the temp folder: " + e.getMessage(), e);
        }
        Path log = folder.resolve("exchange.log");
        Path program = folder.resolve("ClangdTap.java");
        boolean windows = File.separatorChar == '\\';
        String java = Paths.get(System.getProperty("java.home"), "bin", windows ? "java.exe" : "java").toString();
        String line = "\"" + java + "\" -Djawata.tap.real=\"" + realClangd.toAbsolutePath() + "\" -Djawata.tap.log=\""
            + log.toAbsolutePath() + "\" \"" + program.toAbsolutePath() + "\"";
        Path launcher = folder.resolve(windows ? "clangd.cmd" : "clangd");
        String text = windows ? "@echo off\r\n" + line + " %*\r\n" : "#!/bin/sh\nexec " + line + " \"$@\"\n";
        try {
            Files.writeString(program, PROGRAM);
            Files.writeString(launcher, text);
        } catch (IOException e) {
            throw new IllegalStateException("cannot write the proxy: " + e.getMessage(), e);
        }
        if (!windows && !launcher.toFile().setExecutable(true)) {
            throw new IllegalStateException("cannot make the proxy executable: " + launcher);
        }
        return new ClangdTapFolder(folder, log);
    }

    /** The PATH value with the proxy's folder first, so a search for clangd finds the proxy. */
    String pathValue() {
        return folder.toString() + File.pathSeparator + System.getenv("PATH");
    }

    /** The log file the proxy appends the exchange to. */
    Path log() {
        return log;
    }

    /** Removes the folder. */
    void delete() {
        if (!Files.exists(folder)) {
            return;
        }
        try (Stream<Path> walk = Files.walk(folder)) {
            List<Path> all = walk.sorted(Comparator.reverseOrder()).collect(Collectors.toList());
            for (Path p : all) {
                Files.deleteIfExists(p);
            }
        } catch (IOException e) {
            throw new IllegalStateException("cannot remove " + folder + ": " + e.getMessage(), e);
        }
    }
}
