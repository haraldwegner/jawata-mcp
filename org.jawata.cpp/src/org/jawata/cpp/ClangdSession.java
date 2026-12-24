package org.jawata.cpp;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.NullNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * One clangd process owned through its stdin and stdout, speaking JSON-RPC with Content-Length framing.
 * Sprint 35a M8 slice B1: the transport and start and close; server-sent requests come in slice B2.
 */
public final class ClangdSession {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final int STDERR_TAIL = 4096;
    private static final Duration INITIALIZE_BOUND = Duration.ofSeconds(60);
    private static final Duration SHUTDOWN_BOUND = Duration.ofSeconds(5);

    /** A refusal or a failure of the session, with the sentence that says why. */
    public static final class Failure extends RuntimeException {
        private static final long serialVersionUID = 1L;

        public Failure(String message) {
            super(message);
        }
    }

    private final Process process;
    private final OutputStream stdin;
    private final AtomicLong ids = new AtomicLong();
    private final Map<Long, CompletableFuture<JsonNode>> pending = new ConcurrentHashMap<>();
    private final StringBuilder stderrTail = new StringBuilder();
    private final AtomicBoolean closed = new AtomicBoolean();
    private final Thread stderrReader;
    private final java.util.concurrent.CopyOnWriteArrayList<java.util.function.Consumer<JsonNode>> listeners =
        new java.util.concurrent.CopyOnWriteArrayList<>();

    private ClangdSession(Process process) {
        this.process = process;
        this.stdin = process.getOutputStream();
        Thread stdoutReader = new Thread(this::readStdout, "clangd-stdout");
        stdoutReader.setDaemon(true);
        stdoutReader.start();
        this.stderrReader = new Thread(this::readStderr, "clangd-stderr");
        stderrReader.setDaemon(true);
        stderrReader.start();
    }

    /** The index progress clangd reports on its background-indexing token; indexing false means ready. */
    record IndexProgress(Phase phase, int done, int total) {
        /** NOT_SEEN: no progress message has come yet; INDEXING: clangd is indexing; READY: indexing has ended. */
        enum Phase { NOT_SEEN, INDEXING, READY }

        static final IndexProgress NOT_SEEN = new IndexProgress(Phase.NOT_SEEN, -1, -1);
        static final IndexProgress READY = new IndexProgress(Phase.READY, -1, -1);

        boolean indexing() {
            return phase == Phase.INDEXING;
        }
    }

    private static final java.util.regex.Pattern PROGRESS_COUNT = java.util.regex.Pattern.compile("(\\d+)/(\\d+)");
    private IndexProgress progress = IndexProgress.NOT_SEEN;

    /** The index progress as the reader thread last saw it. */
    synchronized IndexProgress indexProgress() {
        return progress;
    }

    /** Waits until the index progress satisfies the condition, at most the bound: a monitor wait, no polling. */
    synchronized IndexProgress awaitProgress(java.util.function.Predicate<IndexProgress> condition, Duration bound) {
        long deadline = System.nanoTime() + bound.toNanos();
        while (!condition.test(progress)) {
            long left = deadline - System.nanoTime();
            if (left <= 0) {
                throw new Failure("index progress did not reach the awaited state within " + bound);
            }
            try {
                wait(Math.max(1L, java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(left)));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new Failure("the wait for index progress was interrupted");
            }
        }
        return progress;
    }

    /** Takes the index progress from a $/progress message on the background-indexing token; other messages are ignored. */
    synchronized void observeProgress(JsonNode message) {
        if (!"$/progress".equals(message.path("method").asText())) {
            return;
        }
        JsonNode params = message.path("params");
        if (!"backgroundIndexProgress".equals(params.path("token").asText())) {
            return;
        }
        JsonNode value = params.path("value");
        String kind = value.path("kind").asText();
        if ("begin".equals(kind)) {
            progress = new IndexProgress(IndexProgress.Phase.INDEXING, 0, -1);
        } else if ("report".equals(kind)) {
            java.util.regex.Matcher count = PROGRESS_COUNT.matcher(value.path("message").asText(""));
            progress = count.matches()
                ? new IndexProgress(IndexProgress.Phase.INDEXING, Integer.parseInt(count.group(1)), Integer.parseInt(count.group(2)))
                : new IndexProgress(IndexProgress.Phase.INDEXING, progress.done(), progress.total());
        } else if ("end".equals(kind)) {
            progress = IndexProgress.READY;
        }
        notifyAll();
    }

    /** Starts clangd for the install and root, initializes it, and returns the session. */
    static ClangdSession start(ClangdInstall install, Path root, Path compileCommandsDir) {
        ProcessBuilder builder = new ProcessBuilder(install.executable().toAbsolutePath().toString(),
            "--compile-commands-dir=" + compileCommandsDir, "--background-index", "--log=error",
            "--limit-results=0", "--limit-references=0").directory(root.toFile());
        Process process;
        try {
            process = builder.start();
        } catch (IOException e) {
            throw new Failure("could not start clangd: " + e.getMessage());
        }
        ClangdSession session = new ClangdSession(process);
        ObjectNode window = MAPPER.createObjectNode();
        window.put("workDoneProgress", true);
        ObjectNode capabilities = MAPPER.createObjectNode();
        capabilities.set("window", window);
        ObjectNode params = MAPPER.createObjectNode();
        params.put("rootUri", root.toUri().toString());
        params.set("capabilities", capabilities);
        try {
            session.request("initialize", params, INITIALIZE_BOUND);
        } catch (Failure e) {
            String tail = session.stderrAfterEnd();
            process.destroyForcibly();
            throw new Failure("clangd ended before it answered initialize. Its last output: " + tail);
        }
        session.notify("initialized", MAPPER.createObjectNode());
        return session;
    }

    /** Sends a request and waits at most the bound for its answer; returns the answer's result. */
    public JsonNode request(String method, JsonNode params, Duration bound) {
        long id = ids.incrementAndGet();
        CompletableFuture<JsonNode> answer = new CompletableFuture<>();
        pending.put(id, answer);
        ObjectNode message = envelope(method, params);
        message.put("id", id);
        try {
            send(message);
        } catch (IOException e) {
            pending.remove(id);
            throw new Failure("could not send " + method + ": " + e.getMessage());
        }
        JsonNode reply;
        try {
            reply = answer.get(bound.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            pending.remove(id);
            throw new Failure("clangd did not answer " + method + " within " + bound.toMillis() + " ms");
        } catch (ExecutionException e) {
            throw new Failure(e.getCause().getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            pending.remove(id);
            throw new Failure("interrupted while waiting for " + method);
        }
        JsonNode error = reply.get("error");
        if (error != null) {
            JsonNode text = error.get("message");
            throw new Failure("clangd answered " + method + " with an error: "
                + (text == null ? error.toString() : text.asText()));
        }
        JsonNode result = reply.get("result");
        return result == null ? NullNode.getInstance() : result;
    }

    /** Sends a notification with no answer expected. */
    public void notify(String method, JsonNode params) {
        try {
            send(envelope(method, params));
        } catch (IOException e) {
            throw new Failure("could not send " + method + ": " + e.getMessage());
        }
    }

    /** The process id of the clangd child. */
    long pid() {
        return process.pid();
    }

    /** Whether the clangd child is still running. */
    public boolean alive() {
        return process.isAlive();
    }

    /** Registers a listener for the server's notifications; the reader calls it for each one, in order. */
    void addNotificationListener(java.util.function.Consumer<JsonNode> listener) {
        listeners.add(listener);
    }

    /** Shuts the session down with the given wait per step: shutdown, exit, then destroy; idempotent. */
    void close(Duration step) {
        if (!closed.compareAndSet(false, true)) {
            return;
        }
        try {
            request("shutdown", null, step);
        } catch (RuntimeException ignored) {
            // the child may be gone already; the exit below still runs
        }
        try {
            notify("exit", null);
        } catch (RuntimeException ignored) {
            // the child may be gone already
        }
        try {
            stdin.close();
        } catch (IOException ignored) {
            // nothing more to send
        }
        try {
            if (!process.waitFor(step.toMillis(), TimeUnit.MILLISECONDS)) {
                process.destroy();
                if (!process.waitFor(step.toMillis(), TimeUnit.MILLISECONDS)) {
                    process.destroyForcibly();
                    // the forcible end is not seen as ended until the process is reaped
                    process.waitFor(step.toMillis(), TimeUnit.MILLISECONDS);
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            process.destroyForcibly();
        }
    }

    /** Shuts the session down with five seconds per step; idempotent. */
    public void close() {
        close(Duration.ofSeconds(5));
    }

    /** Answers a request of the server with a null result, the same id as it came. */
    private void answerServerRequest(JsonNode id) {
        ObjectNode answer = MAPPER.createObjectNode();
        answer.put("jsonrpc", "2.0");
        answer.set("id", id.deepCopy());
        answer.putNull("result");
        try {
            send(answer);
        } catch (IOException e) {
            // the child is ending; there is nobody left to answer
        }
    }

    private static ObjectNode envelope(String method, JsonNode params) {
        ObjectNode message = MAPPER.createObjectNode();
        message.put("jsonrpc", "2.0");
        message.put("method", method);
        if (params != null) {
            message.set("params", params);
        }
        return message;
    }

    private void send(ObjectNode message) throws IOException {
        byte[] body = MAPPER.writeValueAsBytes(message);
        byte[] header = ("Content-Length: " + body.length + "\r\n\r\n").getBytes(StandardCharsets.US_ASCII);
        synchronized (stdin) {
            stdin.write(header);
            stdin.write(body);
            stdin.flush();
        }
    }

    private void readStdout() {
        InputStream in = process.getInputStream();
        try {
            while (true) {
                int length = readLength(in);
                if (length < 0) {
                    break;
                }
                JsonNode message = MAPPER.readTree(in.readNBytes(length));
                JsonNode id = message.get("id");
                JsonNode method = message.get("method");
                if (method != null && id != null) {
                    answerServerRequest(id);
                } else if (method != null) {
                    observeProgress(message);
                    for (java.util.function.Consumer<JsonNode> listener : listeners) {
                        try {
                            listener.accept(message);
                        } catch (RuntimeException e) {
                            // a listener's failure must not end the reader
                        }
                    }
                } else if (id != null && (message.has("result") || message.has("error"))) {
                    CompletableFuture<JsonNode> waiting = pending.remove(id.asLong());
                    if (waiting != null) {
                        waiting.complete(message);
                    }
                }
            }
        } catch (IOException e) {
            // the stream ended; the requests still pending are failed below
        }
        for (Long id : pending.keySet()) {
            CompletableFuture<JsonNode> waiting = pending.remove(id);
            if (waiting != null) {
                waiting.completeExceptionally(new Failure("clangd ended before it answered request " + id));
            }
        }
    }

    /** The Content-Length of the next message; -1 at the end of the stream. */
    private static int readLength(InputStream in) throws IOException {
        int length = -1;
        StringBuilder line = new StringBuilder();
        while (true) {
            int b = in.read();
            if (b < 0) {
                return -1;
            }
            if (b == '\n') {
                String text = line.toString().trim();
                line.setLength(0);
                if (text.isEmpty()) {
                    return length;
                }
                int colon = text.indexOf(':');
                if (colon > 0 && text.substring(0, colon).trim().equalsIgnoreCase("Content-Length")) {
                    length = Integer.parseInt(text.substring(colon + 1).trim());
                }
            } else {
                line.append((char) b);
            }
        }
    }

    private void readStderr() {
        try (Reader reader = new InputStreamReader(process.getErrorStream(), StandardCharsets.UTF_8)) {
            char[] buffer = new char[1024];
            int n;
            while ((n = reader.read(buffer)) >= 0) {
                appendTail(buffer, n);
            }
        } catch (IOException e) {
            // the child's stderr is closed
        }
    }

    private synchronized void appendTail(char[] buffer, int n) {
        stderrTail.append(buffer, 0, n);
        if (stderrTail.length() > STDERR_TAIL) {
            stderrTail.delete(0, stderrTail.length() - STDERR_TAIL);
        }
    }

    private synchronized String tail() {
        return stderrTail.toString();
    }

    private String stderrAfterEnd() {
        try {
            process.waitFor(2, TimeUnit.SECONDS);
            stderrReader.join(1000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return tail();
    }
}
