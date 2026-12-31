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
 * A folder under /tmp holding an executable named clangd that is a recording proxy of the real clangd. With --version it
 * passes the real clangd's output and exit code through; otherwise it starts the real clangd with the same arguments and
 * copies the exchange through byte for byte, appending every complete LSP message to a log file as one JSON line
 * {"dir":"c2s"|"s2c","msg":...}. Sprint 35a M9 slice A1.
 */
final class ClangdTapFolder {

    private static final String SCRIPT = """
#!/usr/bin/env python3
import json, subprocess, sys, threading

REAL = "%REAL%"
LOG = "%LOG%"
ARGS = sys.argv[1:]

if "--version" in ARGS:
    done = subprocess.run([REAL] + ARGS, capture_output=True)
    sys.stdout.buffer.write(done.stdout)
    sys.stdout.buffer.flush()
    sys.stderr.buffer.write(done.stderr)
    sys.exit(done.returncode)

child = subprocess.Popen([REAL] + ARGS, stdin=subprocess.PIPE, stdout=subprocess.PIPE)
lock = threading.Lock()

def record(direction, body):
    line = json.dumps({"dir": direction, "msg": json.loads(body.decode("utf-8"))}, ensure_ascii=False)
    with lock:
        with open(LOG, "a", encoding="utf-8") as f:
            f.write(line + "\\n")

def read_message(stream):
    raw = b""
    length = None
    while True:
        line = stream.readline()
        if not line:
            return None
        raw += line
        text = line.decode("ascii", "replace").strip()
        if text == "":
            break
        key, _, value = text.partition(":")
        if key.strip().lower() == "content-length":
            length = int(value.strip())
    if length is None:
        return raw, None
    body = stream.read(length)
    return raw + body, body

def pump_to_child():
    source = sys.stdin.buffer
    while True:
        message = read_message(source)
        if message is None:
            break
        raw, body = message
        if body is not None:
            record("c2s", body)
        try:
            child.stdin.write(raw)
            child.stdin.flush()
        except OSError:
            break
    try:
        child.stdin.close()
    except OSError:
        pass

def pump_to_editor():
    out = sys.stdout.buffer
    while True:
        message = read_message(child.stdout)
        if message is None:
            break
        raw, body = message
        if body is not None:
            record("s2c", body)
        out.write(raw)
        out.flush()

reader = threading.Thread(target=pump_to_editor, daemon=True)
reader.start()
pump_to_child()
try:
    child.wait(timeout=20)
except subprocess.TimeoutExpired:
    child.kill()
    child.wait()
reader.join(10)
sys.exit(child.returncode if child.returncode is not None else 0)
""";

    private final Path folder;
    private final Path log;

    private ClangdTapFolder(Path folder, Path log) {
        this.folder = folder;
        this.log = log;
    }

    /** Makes the folder with the proxy named clangd, which runs the real clangd at the path given. */
    static ClangdTapFolder make(Path realClangd) {
        Path folder;
        try {
            folder = Files.createTempDirectory("jawata-clangdtap-").toRealPath();
        } catch (IOException e) {
            throw new IllegalStateException("cannot make a folder in the temp folder: " + e.getMessage(), e);
        }
        Path log = folder.resolve("exchange.log");
        String text = SCRIPT.replace("%REAL%", realClangd.toAbsolutePath().toString())
            .replace("%LOG%", log.toAbsolutePath().toString());
        Path exe = folder.resolve("clangd");
        try {
            Files.writeString(exe, text);
        } catch (IOException e) {
            throw new IllegalStateException("cannot write the proxy: " + e.getMessage(), e);
        }
        if (!exe.toFile().setExecutable(true)) {
            throw new IllegalStateException("cannot make the proxy executable: " + exe);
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
