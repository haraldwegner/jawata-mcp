package org.jawata.cpp;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * A folder under the host's temp folder holding a stand-in named clangd, written by {@link FakeClangdLauncher}: a
 * clangd.cmd on Windows, a clangd script elsewhere, both starting the Java stand-in in its stub mode. With --version
 * it prints the given line; otherwise it logs its launch and its argv and speaks minimal JSON-RPC on stdin and stdout.
 * Sprint 35a M8 slice C1.
 */
final class ClangdStubFolder {

    private final Path folder;

    private ClangdStubFolder(Path folder) {
        this.folder = folder;
    }

    static ClangdStubFolder make(String versionLine) {
        try {
            Path dir = Files.createTempDirectory("jawata-clangd-stub-").toRealPath();
            FakeClangdLauncher.write(dir, "stub", versionLine);
            return new ClangdStubFolder(dir);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** A stub that publishes its diagnostics the way the measured clangd does: the stand-in's stubpub mode. */
    static ClangdStubFolder publishing(String versionLine) {
        try {
            Path dir = Files.createTempDirectory("jawata-clangd-stub-").toRealPath();
            FakeClangdLauncher.write(dir, "stubpub", versionLine);
            return new ClangdStubFolder(dir);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    Path folder() {
        return folder;
    }

    String pathValue() {
        return folder.toString();
    }

    int launches() {
        try {
            Path log = folder.resolve("launches.log");
            return Files.exists(log) ? Files.readAllLines(log).size() : 0;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Every line the stub logged for the messages it received, in order. */
    private List<String> logLines() {
        try {
            Path log = folder.resolve("received.log");
            return Files.exists(log) ? Files.readAllLines(log) : List.of();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** The method of every message received, in order. */
    List<String> received() {
        return logLines().stream().map(line -> line.split("\t", -1)[0]).toList();
    }

    /** The textDocument.uri of every didOpen received, in order. */
    List<String> receivedUris() {
        return logLines().stream().filter(line -> line.startsWith("textDocument/didOpen\t"))
            .map(line -> line.split("\t", -1)[1]).toList();
    }

    /** The length of the text of every didOpen received, in order. */
    List<Integer> receivedTextLengths() {
        return logLines().stream().filter(line -> line.startsWith("textDocument/didOpen\t"))
            .map(line -> Integer.parseInt(line.split("\t", -1)[2])).toList();
    }

    /** The version of every didOpen received, in order, as the text the stub logged it with. */
    List<String> receivedVersions() {
        return logLines().stream().filter(line -> line.startsWith("textDocument/didOpen\t"))
            .map(line -> line.split("\t", -1)[3]).toList();
    }

    List<String> argv() {
        try {
            Path argv = folder.resolve("argv.txt");
            return Files.exists(argv) ? Files.readAllLines(argv) : List.of();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
