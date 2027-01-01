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
    /**
     * The document table: for each uri, the version counter and whether the editor holds the document. A request on an
     * unheld file opens it at the next version and closes it after; a held file keeps the editor's version and is never
     * closed by a request. Each uri's state is locked for the whole call, so calls on one uri do not interleave.
     */
    private final Map<String, DocumentState> documents = new ConcurrentHashMap<>();
    /** The kept publish params per uri, guarded by this session's monitor; see observeDiagnostics. */
    private final Map<String, JsonNode> published = new java.util.HashMap<>();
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

    /**
     * What a caller may be told about the index: READY, INDEXING with the count clangd last reported,
     * or NOT_BEGUN for a session that has not yet reported progress and is younger than its bound.
     */
    record Readiness(Phase phase, int done, int total) {
        /** The three phases a caller can be told about. */
        enum Phase { READY, INDEXING, NOT_BEGUN }

        /** The sentence a refusal shows for this phase; empty when ready. */
        String sentence() {
            return switch (phase) {
                case INDEXING -> total >= 0
                    ? "C++ project is indexing, " + done + " of " + total + " files; ask again when it is done."
                    : "C++ project is indexing; ask again when it is done.";
                case NOT_BEGUN -> "C++ project has not begun indexing yet; ask again in a moment.";
                case READY -> "";
            };
        }
    }

    private static final java.util.regex.Pattern PROGRESS_COUNT = java.util.regex.Pattern.compile("(\\d+)/(\\d+)");
    private IndexProgress progress = IndexProgress.NOT_SEEN;

    /** The moment the session sent initialized, and how long a session that has reported no progress counts as not begun. */
    private long initializedAt;
    private Duration notBegunBound = Duration.ofSeconds(30);

    /** The not-begun bound: thirty seconds, or the milliseconds in the system property jawata.cpp.notBegunBoundMillis. */
    private static Duration notBegunBound() {
        String millis = System.getProperty("jawata.cpp.notBegunBoundMillis");
        return millis == null ? Duration.ofSeconds(30) : Duration.ofMillis(Long.parseLong(millis));
    }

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

    /** The readiness of the index now: READY, INDEXING with its count, or NOT_BEGUN inside the bound from initialized. */
    synchronized Readiness readiness() {
        IndexProgress now = progress;
        return switch (now.phase()) {
            case INDEXING -> new Readiness(Readiness.Phase.INDEXING, now.done(), now.total());
            case READY -> new Readiness(Readiness.Phase.READY, -1, -1);
            case NOT_SEEN -> System.nanoTime() - initializedAt < notBegunBound.toNanos()
                ? new Readiness(Readiness.Phase.NOT_BEGUN, -1, -1)
                : new Readiness(Readiness.Phase.READY, -1, -1);
        };
    }

    /** Waits at most the bound until the index is READY, and answers the readiness it last saw. */
    synchronized Readiness awaitReady(Duration bound) {
        long deadline = System.nanoTime() + bound.toNanos();
        Readiness now = readiness();
        while (now.phase() != Readiness.Phase.READY) {
            long left = deadline - System.nanoTime();
            if (left <= 0) {
                return now;
            }
            long wait = left;
            if (now.phase() == Readiness.Phase.NOT_BEGUN) {
                wait = Math.min(left, Math.max(1L, initializedAt + notBegunBound.toNanos() - System.nanoTime()));
            }
            try {
                wait(Math.max(1L, java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(wait)));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new Failure("the wait for the index readiness was interrupted");
            }
            now = readiness();
        }
        return now;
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
        session.initializedAt = System.nanoTime();
        session.notBegunBound = notBegunBound();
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
    private void notify(String method, JsonNode params) {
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
                    observeDiagnostics(message);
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

    /** The document a request was given: its uri and the version the session holds. */
    record Held(String uri, int version) {
    }

    /**
     * Runs one request against a file's document as clangd must see it. When the editor holds the file, the request
     * gets the held version and no open or close is sent. Otherwise the file is opened with textIfNotHeld at its next
     * version, the request runs, and the file is closed after it, even when the request fails.
     *
     * @return what the request returns
     */
    <T> T withDocument(Path file, String textIfNotHeld, java.util.function.Function<Held, T> request) {
        String uri = file.toUri().toString();
        DocumentState state = documents.computeIfAbsent(uri, key -> new DocumentState());
        synchronized (state) {
            if (state.held) {
                return request.apply(new Held(uri, state.heldVersion));
            }
            if (state.primed) {
                notify("textDocument/didClose", identify(uri));
                state.primed = false;
            }
            state.nextVersion++;
            int version = state.nextVersion;
            forgetPublish(uri);
            notify("textDocument/didOpen", openParams(uri, version, textIfNotHeld));
            try {
                return request.apply(new Held(uri, version));
            } finally {
                notify("textDocument/didClose", identify(uri));
            }
        }
    }

    /**
     * Records that the editor holds the file's buffer at the given version and sends the open to clangd. A later
     * request on the file uses the held document.
     *
     * @return true when the file was opened; false when the editor already holds it, in which case nothing is sent
     */
    boolean editorOpen(Path file, String text, int editorVersion) {
        String uri = file.toUri().toString();
        DocumentState state = documents.computeIfAbsent(uri, key -> new DocumentState());
        synchronized (state) {
            if (state.held) {
                return false;
            }
            if (state.primed) {
                notify("textDocument/didClose", identify(uri));
                state.primed = false;
            }
            state.held = true;
            state.heldVersion = editorVersion;
            state.nextVersion = Math.max(state.nextVersion, editorVersion);
            forgetPublish(uri);
            notify("textDocument/didOpen", openParams(uri, editorVersion, text));
            return true;
        }
    }

    /**
     * Sends the editor's contentChanges of a held file to clangd unchanged, at the editor's version: the edits keep their ranges,
     * so a ranged edit reaches clangd as the editor sent it.
     *
     * @return true when the change was sent; false, with nothing sent, when the editor does not hold the file
     */
    boolean editorChange(Path file, JsonNode contentChanges, int editorVersion) {
        DocumentState state = documents.get(file.toUri().toString());
        if (state == null) {
            return false;
        }
        synchronized (state) {
            if (!state.held) {
                return false;
            }
            state.heldVersion = editorVersion;
            ObjectNode params = identify(file.toUri().toString(), editorVersion);
            params.set("contentChanges", contentChanges);
            notify("textDocument/didChange", params);
            return true;
        }
    }

    /**
     * Ends the editor's hold on a file and closes it in clangd. A file the editor does not hold is left alone.
     */
    void editorClose(Path file) {
        String uri = file.toUri().toString();
        DocumentState state = documents.get(uri);
        if (state == null) {
            return;
        }
        synchronized (state) {
            if (!state.held) {
                return;
            }
            state.held = false;
            notify("textDocument/didClose", identify(uri));
        }
    }

    /** One document of the table: its version counter, whether the editor holds it, and the version held. */
    private static final class DocumentState {
        int nextVersion;
        boolean held;
        int heldVersion;
        boolean primed;
    }

    private static ObjectNode identify(String uri) {
        ObjectNode params = MAPPER.createObjectNode();
        params.putObject("textDocument").put("uri", uri);
        return params;
    }

    private static ObjectNode identify(String uri, int version) {
        ObjectNode params = MAPPER.createObjectNode();
        ObjectNode document = params.putObject("textDocument");
        document.put("uri", uri);
        document.put("version", version);
        return params;
    }

    private static ObjectNode openParams(String uri, int version, String text) {
        ObjectNode params = MAPPER.createObjectNode();
        ObjectNode document = params.putObject("textDocument");
        document.put("uri", uri);
        document.put("languageId", "cpp");
        document.put("version", version);
        document.put("text", text);
        return params;
    }

    /**
     * Opens a file for one request, unless the editor holds it. A held file answers its held version and sends
     * nothing; an unheld file is closed first, to clear a document someone else left open, then opened with
     * textIfNotHeld at its next version. The caller closes it with release.
     */
    private Held acquire(Path file, String textIfNotHeld) {
        String uri = file.toUri().toString();
        DocumentState state = documents.computeIfAbsent(uri, key -> new DocumentState());
        synchronized (state) {
            if (state.held) {
                return new Held(uri, state.heldVersion);
            }
            if (state.primed) {
                notify("textDocument/didClose", identify(uri));
                state.primed = false;
            }
            state.nextVersion = Math.max(state.nextVersion + 1, 2);
            int version = state.nextVersion;
            forgetPublish(uri);
            notify("textDocument/didOpen", openParams(uri, version, textIfNotHeld));
            return new Held(uri, version);
        }
    }

    /**
     * Closes a file acquired with acquire. A file the editor holds is left open and nothing is sent.
     */
    private void release(Path file) {
        String uri = file.toUri().toString();
        DocumentState state = documents.computeIfAbsent(uri, key -> new DocumentState());
        synchronized (state) {
            if (state.held) {
                return;
            }
            notify("textDocument/didClose", identify(uri));
        }
    }

    /**
     * Runs one request against several files' documents as clangd must see them, the batch form of withDocument. Each
     * file of the map, in the map's order, is taken the way acquire takes it: a held file gives its held version and
     * sends nothing; an unheld file is opened with its text at the next version. The request runs with the held
     * documents by file, and one finally closes, the way release does, exactly the files this call opened; a file the
     * editor holds stays open. The closing also happens when the request throws, and when opening a later file throws,
     * in which case the files opened so far are closed.
     *
     * @param textsIfNotHeld the files to take, each with the text to open it with when the editor does not hold it
     * @param request what to run against the documents, given each file's held document
     * @param <T> what the request returns
     * @return what the request returns
     */
    <T> T withDocuments(java.util.Map<Path, String> textsIfNotHeld, java.util.function.Function<java.util.Map<Path, Held>, T> request) {
        java.util.Map<Path, Held> documentsOf = new java.util.LinkedHashMap<>();
        java.util.List<Path> taken = new java.util.ArrayList<>();
        try {
            for (java.util.Map.Entry<Path, String> entry : textsIfNotHeld.entrySet()) {
                documentsOf.put(entry.getKey(), acquire(entry.getKey(), entry.getValue()));
                taken.add(entry.getKey());
            }
            return request.apply(documentsOf);
        } finally {
            RuntimeException failure = null;
            for (Path file : taken) {
                try {
                    release(file);
                } catch (RuntimeException e) {
                    if (failure == null) {
                        failure = e;
                    } else {
                        failure.addSuppressed(e);
                    }
                }
            }
            if (failure != null) {
                throw failure;
            }
        }
    }

    /**
     * The document the editor holds for a file, asked without sending anything to clangd and without opening the file.
     * It reads the document table under the file's own lock, as editorOpen, editorChange and editorClose do.
     *
     * @param file the file asked about
     * @return the held document with the version the editor holds, or empty when the editor does not hold the file
     */
    java.util.Optional<Held> heldDocument(Path file) {
        String uri = file.toUri().toString();
        DocumentState state = documents.get(uri);
        if (state == null) {
            return java.util.Optional.empty();
        }
        synchronized (state) {
            return state.held ? java.util.Optional.of(new Held(uri, state.heldVersion)) : java.util.Optional.empty();
        }
    }

    /**
     * The diagnostics clangd published for the held document's version: waits at most the bound for them, a monitor
     * wait with no polling.
     *
     * @return the publish's params, or null when none of that version came in time
     */
    JsonNode diagnosticsOf(Held document, Duration bound) {
        long deadline = System.nanoTime() + bound.toNanos();
        synchronized (this) {
            while (true) {
                JsonNode kept = published.get(document.uri());
                if (kept != null && kept.path("version").asInt() == document.version()) {
                    return kept;
                }
                long left = deadline - System.nanoTime();
                if (left <= 0) {
                    return null;
                }
                try {
                    wait(Math.max(1L, TimeUnit.NANOSECONDS.toMillis(left)));
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return null;
                }
            }
        }
    }

    /** Forgets the publish kept for a uri, so the first publish after a new didOpen of it is the one kept. */
    private synchronized void forgetPublish(String uri) {
        published.remove(uri);
    }

    /**
     * Keeps, for each uri, the latest publish of the highest version seen; a lower version is dropped. A second publish
     * of the same version replaces the first, as the protocol has it: clangd publishes a version again once it has
     * rebuilt what the version includes (a header the editor opened first, on macOS CI), and a kept first publish that
     * was still empty then answered no problems for good.
     */
    synchronized void observeDiagnostics(JsonNode message) {
        if (!"textDocument/publishDiagnostics".equals(message.path("method").asText())) {
            return;
        }
        JsonNode params = message.path("params");
        JsonNode version = params.get("version");
        String uri = params.path("uri").asText("");
        if (version == null || !version.isInt() || uri.isEmpty()) {
            return;
        }
        JsonNode kept = published.get(uri);
        if (kept == null || version.asInt() >= kept.path("version").asInt()) {
            published.put(uri, params);
            notifyAll();
        }
    }

    /**
     * Opens a file in clangd at the table's next version, for a unit the session itself keeps open (the first unit
     * of the compile database). The file is not held by the editor; the next request on it closes it first.
     */
    void prime(Path file, String text) {
        String uri = file.toUri().toString();
        DocumentState state = documents.computeIfAbsent(uri, key -> new DocumentState());
        synchronized (state) {
            state.nextVersion++;
            forgetPublish(uri);
            notify("textDocument/didOpen", openParams(uri, state.nextVersion, text));
            state.primed = true;
        }
    }
}
