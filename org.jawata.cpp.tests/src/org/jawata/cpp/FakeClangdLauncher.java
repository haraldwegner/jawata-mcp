package org.jawata.cpp;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Writes the launcher that starts the Java stand-in clangd: a clangd.cmd on Windows, an extensionless
 * clangd script elsewhere. The stand-in is the single-file Java program {@link #PROGRAM}, written beside the
 * launcher as FakeClangd.java and run by the java launcher (JEP 330): no compilation step and no classpath.
 * The mode is the program's first argument; the folder the launcher sits in is handed over as the property
 * jawata.fake.here, where the stand-in writes its argv.txt and received.log.
 */
final class FakeClangdLauncher {

    private FakeClangdLauncher() {
    }

    /** The stand-in program: the four modes of the python3 script it replaces, plus publish and openpublish. */
    static final String PROGRAM = """
        import java.io.ByteArrayOutputStream;
        import java.io.IOException;
        import java.io.InputStream;
        import java.io.PrintStream;
        import java.nio.charset.StandardCharsets;
        import java.nio.file.Files;
        import java.nio.file.Path;
        import java.nio.file.StandardOpenOption;
        import java.util.ArrayList;
        import java.util.LinkedHashMap;
        import java.util.List;
        import java.util.Map;
        import java.util.Objects;

        /**
         * The stand-in clangd of the C++ tests: LSP framing on stdin and stdout, argv.txt and received.log written into
         * the folder named by jawata.fake.here. The first argument is the mode; the rest are the arguments clangd
         * would have been given. JDK classes only.
         */
        public class FakeClangd {

            private static final char QUOTE = (char) 34;
            private static final char BACKSLASH = (char) 92;
            private static final String LF = "" + (char) 10;
            private static final String CRLF = "" + (char) 13 + (char) 10;
            private static final String TAB = "" + (char) 9;

            private record Held(Object id, String method) {
            }

            private final String mode;
            private final Path here;
            private final InputStream stdin = System.in;
            private final PrintStream stdout = System.out;
            private final List<Held> held = new ArrayList<>();
            private boolean s1Answered;
            private int opens;
            private final java.util.Set<String> open = new java.util.HashSet<>();
            private String root = "";

            private FakeClangd(String mode, Path here) {
                this.mode = mode;
                this.here = here;
            }

            public static void main(String[] args) throws Exception {
                String mode = args[0];
                FakeClangd fake = new FakeClangd(mode, Path.of(System.getProperty("jawata.fake.here")));
                boolean version = false;
                for (int i = 1; i < args.length; i++) {
                    version |= "--version".equals(args[i]);
                }
                boolean scripted = mode.indexOf(':') > 0;
                if (version && (fake.usesStubLog() || "replay".equals(mode) || scripted)) {
                    System.out.println(fake.versionLine());
                    return;
                }
                if (scripted) {
                    fake.runScripted();
                    return;
                }
                if ("replay".equals(mode)) {
                    fake.runReplay();
                    return;
                }
                StringBuilder argv = new StringBuilder();
                for (int i = 1; i < args.length; i++) {
                    argv.append(args[i]).append(LF);
                }
                fake.append("argv.txt", argv.toString());
                fake.append("launches.log", "launch" + LF);
                if ("deaf".equals(mode)) {
                    ignoreSigterm();
                }
                fake.run();
            }

            private boolean usesStubLog() {
                return "stub".equals(mode) || "stubpub".equals(mode);
            }

            private String versionLine() throws IOException {
                if ("replay".equals(mode)) {
                    Map<String, Object> answer = answerOf(loadRecording());
                    return String.valueOf(map(map(answer.get("result")).get("serverInfo")).get("version"));
                }
                return System.getProperty("jawata.fake.version", "stub");
            }

            private List<Map<String, Object>> loadRecording() throws IOException {
                List<Map<String, Object>> entries = new ArrayList<>();
                for (String line : Files.readAllLines(here.resolve("recording.jsonl"), StandardCharsets.UTF_8)) {
                    if (!line.isBlank()) {
                        entries.add(map(new Json(line).value()));
                    }
                }
                return entries;
            }

            /** The value with every string replaced in its text: the JSON writer escapes the new text, not this code. */
            private static Object replaceInStrings(Object value, String from, String to) {
                if (value instanceof String s) {
                    return s.replace(from, to);
                }
                if (value instanceof Map<?, ?> m) {
                    Map<String, Object> out = new LinkedHashMap<>();
                    for (Map.Entry<?, ?> e : m.entrySet()) {
                        out.put(String.valueOf(e.getKey()), replaceInStrings(e.getValue(), from, to));
                    }
                    return out;
                }
                if (value instanceof List<?> l) {
                    List<Object> out = new ArrayList<>();
                    for (Object item : l) {
                        out.add(replaceInStrings(item, from, to));
                    }
                    return out;
                }
                return value;
            }

            private static Map<String, Object> msgAt(List<Map<String, Object>> entries, int i) {
                return map(entries.get(i).get("msg"));
            }

            private static boolean isResponse(Map<String, Object> msg) {
                return msg.containsKey("id") && (msg.containsKey("result") || msg.containsKey("error"));
            }

            private static boolean isClientRequest(Map<String, Object> entry) {
                Map<String, Object> msg = map(entry.get("msg"));
                return "c2s".equals(entry.get("dir")) && msg.containsKey("method") && msg.containsKey("id");
            }

            /** The first server answer with id 1 that carries a result: the initialize answer. */
            private static Map<String, Object> answerOf(List<Map<String, Object>> entries) {
                for (Map<String, Object> entry : entries) {
                    Map<String, Object> msg = map(entry.get("msg"));
                    if ("s2c".equals(entry.get("dir")) && Long.valueOf(1).equals(msg.get("id")) && msg.containsKey("result")) {
                        return msg;
                    }
                }
                return null;
            }

            /** The first server response to the request at index, after it in the recording; null when none. */
            private static Map<String, Object> answerTo(List<Map<String, Object>> entries, int index) {
                Object rid = msgAt(entries, index).get("id");
                for (int i = index + 1; i < entries.size(); i++) {
                    Map<String, Object> msg = msgAt(entries, i);
                    if ("s2c".equals(entries.get(i).get("dir")) && Objects.equals(msg.get("id"), rid) && isResponse(msg)) {
                        return msg;
                    }
                }
                return null;
            }

            /** Replay mode: answers from the recording in its folder, as the python replay did. */
            private void runReplay() throws IOException {
                List<Map<String, Object>> entries = loadRecording();
                Map<String, Object> answer = answerOf(entries);
                int init = -1;
                for (int i = 0; i < entries.size() && init < 0; i++) {
                    if ("c2s".equals(entries.get(i).get("dir")) && "initialized".equals(msgAt(entries, i).get("method"))) {
                        init = i;
                    }
                }
                int stop = entries.size();
                for (int i = init + 1; i < entries.size(); i++) {
                    if (isClientRequest(entries.get(i)) && !Objects.equals(msgAt(entries, i).get("id"), answer.get("id"))) {
                        stop = i;
                        break;
                    }
                }
                List<Map<String, Object>> pending = new ArrayList<>();
                for (int i = init + 1; i < stop; i++) {
                    if ("s2c".equals(entries.get(i).get("dir")) && !isResponse(msgAt(entries, i))) {
                        pending.add(msgAt(entries, i));
                    }
                }
                List<Req> requests = new ArrayList<>();
                for (int i = 0; i < entries.size(); i++) {
                    if (isClientRequest(entries.get(i))) {
                        Map<String, Object> msg = msgAt(entries, i);
                        requests.add(new Req((String) msg.get("method"), msg.get("params"), answerTo(entries, i)));
                    }
                }
                while (true) {
                    Map<String, Object> message = readMessage(stdin);
                    if (message == null) {
                        return;
                    }
                    String method = (String) message.get("method");
                    if ("initialize".equals(method)) {
                        String rootUri = (String) map(message.get("params")).get("rootUri");
                        root = rootUri.substring("file://".length()).replaceAll("/+$", "");
                        Map<String, Object> reply = new LinkedHashMap<>(answer);
                        reply.put("id", message.get("id"));
                        send(reply);
                    } else if ("initialized".equals(method)) {
                        for (Map<String, Object> p : pending) {
                            send(p);
                        }
                    } else if ("exit".equals(method)) {
                        return;
                    } else if (method != null && message.containsKey("id")) {
                        Object params = root.isEmpty() ? message.get("params")
                            : replaceInStrings(message.get("params"), root, "${ROOT}");
                        Map<String, Object> found = null;
                        for (Req r : requests) {
                            if (r.method().equals(method) && Objects.equals(r.params(), params) && r.answer() != null) {
                                found = r.answer();
                                break;
                            }
                        }
                        if (found != null) {
                            Map<String, Object> reply = new LinkedHashMap<>(found);
                            reply.put("id", message.get("id"));
                            send(reply);
                        } else if ("shutdown".equals(method)) {
                            send(response(message.get("id"), null));
                        } else {
                            send(obj("jsonrpc", "2.0", "id", message.get("id"),
                                "error", obj("code", -32001, "message", "unrecorded request: " + method)));
                        }
                    }
                }
            }

            /** The stub's own log lines, as the python stand-in wrote them: a didOpen as method, uri, length and version. */
            private void logStub(Map<String, Object> msg) throws IOException {
                String method = (String) msg.get("method");
                if (method == null) {
                    return;
                }
                if ("textDocument/didOpen".equals(method)) {
                    Map<String, Object> doc = map(map(msg.get("params")).get("textDocument"));
                    String text = String.valueOf(doc.getOrDefault("text", ""));
                    append("received.log", method + TAB + doc.get("uri") + TAB + text.length() + TAB
                        + doc.get("version") + LF);
                } else {
                    append("received.log", method + LF);
                }
            }

            private static Map<String, Object> emptyPublish(String uri, Object version) {
                return obj("jsonrpc", "2.0", "method", "textDocument/publishDiagnostics",
                    "params", obj("uri", uri, "version", version, "diagnostics", new ArrayList<Object>()));
            }

            private record Req(String method, Object params, Map<String, Object> answer) {
            }

            /**
             * The families of the navigation, renaming and readiness tests, as the mode family:sub. ready answers every
             * request with an empty list; nav and rename log each message into received.log (a didOpen or didClose as
             * method, tab, uri) and answer references, implementation and the rename requests; indexing (ready, rename)
             * reports 3 of 10 files after initialized; indexing-late sends the begin at once and the 3 of 10 report 600 ms later; ending sends the begin and the 3 of 10 report, then the end 500 ms later; refuse (nav, rename) answers the named request with an error.
             */
            private void runScripted() throws IOException {
                int colon = mode.indexOf(':');
                String family = mode.substring(0, colon);
                String sub = mode.substring(colon + 1);
                boolean ready = "ready".equals(family);
                while (true) {
                    Map<String, Object> msg = readMessage(stdin);
                    if (msg == null) {
                        return;
                    }
                    String method = (String) msg.get("method");
                    if ("exit".equals(method)) {
                        return;
                    }
                    if (!ready && ("textDocument/didOpen".equals(method) || "textDocument/didClose".equals(method))) {
                        Map<String, Object> doc = map(map(msg.get("params")).get("textDocument"));
                        append("received.log", method + TAB + doc.get("uri") + LF);
                        continue;
                    }
                    if (method == null) {
                        continue;
                    }
                    if (!ready && !method.startsWith("test/")) {
                        append("received.log", method + LF);
                    }
                    if ("initialized".equals(method)
                        && ("indexing".equals(sub) || "indexing-late".equals(sub) || "ending".equals(sub))
                        && !"nav".equals(family)) {
                        send(obj("jsonrpc", "2.0", "method", "$/progress", "params",
                            obj("token", "backgroundIndexProgress", "value", obj("kind", "begin"))));
                        if ("indexing-late".equals(sub)) {
                            try {
                                Thread.sleep(600);
                            } catch (InterruptedException e) {
                                Thread.currentThread().interrupt();
                            }
                        }
                        send(obj("jsonrpc", "2.0", "method", "$/progress", "params",
                            obj("token", "backgroundIndexProgress", "value", obj("kind", "report", "message", "3/10"))));
                        if ("ending".equals(sub)) {
                            try {
                                Thread.sleep(500);
                            } catch (InterruptedException e) {
                                Thread.currentThread().interrupt();
                            }
                            send(obj("jsonrpc", "2.0", "method", "$/progress", "params",
                                obj("token", "backgroundIndexProgress", "value", obj("kind", "end"))));
                        }
                        continue;
                    }
                    if (!msg.containsKey("id")) {
                        continue;
                    }
                    Object rid = msg.get("id");
                    boolean refuse = "refuse".equals(sub);
                    if ("initialize".equals(method)) {
                        send(response(rid, obj("capabilities", obj())));
                    } else if ("shutdown".equals(method)) {
                        send(response(rid, null));
                    } else if ("rename".equals(family) && "textDocument/prepareRename".equals(method) && refuse) {
                        send(obj("jsonrpc", "2.0", "id", rid, "error",
                            obj("code", -32600, "message", "stub refuses the name")));
                    } else if ("rename".equals(family) && "textDocument/prepareRename".equals(method)) {
                        send(response(rid, obj("range", obj("start", obj("line", 10, "character", 19),
                            "end", obj("line", 10, "character", 23)), "placeholder", "area")));
                    } else if ("rename".equals(family) && "textDocument/rename".equals(method)) {
                        send(response(rid, obj("changes", obj())));
                    } else if ("nav".equals(family) && refuse
                        && ("textDocument/references".equals(method) || "textDocument/implementation".equals(method))) {
                        send(obj("jsonrpc", "2.0", "id", rid, "error",
                            obj("code", -32600, "message", "stub refuses the request")));
                    } else if ("nav".equals(family)
                        && ("textDocument/references".equals(method) || "textDocument/implementation".equals(method))) {
                        String uri = (String) map(map(msg.get("params")).get("textDocument")).get("uri");
                        List<Object> found = new ArrayList<>();
                        found.add(obj("uri", uri, "range", obj("start", obj("line", 1, "character", 4),
                            "end", obj("line", 1, "character", 8))));
                        send(response(rid, found));
                    } else if (ready) {
                        send(response(rid, new ArrayList<Object>()));
                    } else {
                        send(echo(rid, method));
                    }
                }
            }

            private void run() throws Exception {
                while (true) {
                    Map<String, Object> msg = readMessage(stdin);
                    if (msg == null) {
                        if ("deaf".equals(mode)) {
                            while (true) {
                                Thread.sleep(1000);
                            }
                        }
                        break;
                    }
                    if (usesStubLog()) {
                        logStub(msg);
                    } else {
                        append("received.log", json(msg, ",", ":") + LF);
                    }
                    String method = (String) msg.get("method");
                    if (method == null && isS1(msg.get("id"))) {
                        s1Answered = true;
                    }
                    if ("exit".equals(method)) {
                        if ("deaf".equals(mode)) {
                            continue;
                        }
                        break;
                    }
                    if (method == null) {
                        continue;
                    }
                    if ("held".equals(mode) && ("textDocument/didOpen".equals(method) || "textDocument/didChange".equals(method))) {
                        Map<String, Object> doc = map(map(msg.get("params")).get("textDocument"));
                        send(emptyPublish((String) doc.get("uri"), doc.get("version")));
                        continue;
                    }
                    if ("stubpub".equals(mode) && "textDocument/didOpen".equals(method)) {
                        Map<String, Object> doc = map(map(msg.get("params")).get("textDocument"));
                        if (open.add((String) doc.get("uri"))) {
                            send(emptyPublish((String) doc.get("uri"), doc.get("version")));
                        }
                        continue;
                    }
                    if ("stubpub".equals(mode) && "textDocument/didClose".equals(method)) {
                        open.remove((String) map(map(msg.get("params")).get("textDocument")).get("uri"));
                        continue;
                    }
                    if ("openpublish".equals(mode) && "textDocument/didOpen".equals(method)) {
                        opens++;
                        Map<String, Object> doc = map(map(msg.get("params")).get("textDocument"));
                        send(publish((String) doc.get("uri"), doc.get("version"), "open number " + opens));
                        continue;
                    }
                    if ("initialized".equals(method) && "chatty".equals(mode)) {
                        send(obj("jsonrpc", "2.0", "id", "s1", "method", "window/workDoneProgress/create",
                            "params", obj("token", "backgroundIndexProgress")));
                        continue;
                    }
                    if (!msg.containsKey("id")) {
                        continue;
                    }
                    Object rid = msg.get("id");
                    if ("initialize".equals(method)) {
                        if ("noisy".equals(mode)) {
                            noisyExit();
                        }
                        send(response(rid, obj("capabilities", obj(),
                            "serverInfo", obj("name", "clangd", "version", "stub"))));
                        continue;
                    }
                    if ("shutdown".equals(method)) {
                        if ("deaf".equals(mode)) {
                            continue;
                        }
                        send(response(rid, null));
                        continue;
                    }
                    if ("held".equals(mode) && "textDocument/documentLink".equals(method)) {
                        String uri = (String) map(map(msg.get("params")).get("textDocument")).get("uri");
                        List<Object> links = new ArrayList<>();
                        if (uri.endsWith("src/report.cpp")) {
                            links.add(obj("target", uri.replace("src/report.cpp", "include/geometry/util.hpp")));
                        }
                        send(response(rid, links));
                        continue;
                    }
                    if ("stubpub".equals(mode) && "textDocument/documentLink".equals(method)) {
                        send(response(rid, new ArrayList<Object>()));
                        continue;
                    }
                    if ("chatty".equals(mode) && "test/after".equals(method)) {
                        chattyTail(rid, method);
                        continue;
                    }
                    if ("reverse".equals(mode) && ("test/a".equals(method) || "test/b".equals(method))) {
                        if (held.isEmpty()) {
                            held.add(new Held(rid, method));
                            continue;
                        }
                        Held first = held.remove(held.size() - 1);
                        send(echo(rid, method));
                        send(echo(first.id(), first.method()));
                        continue;
                    }
                    if ("silent".equals(mode) && "test/silent".equals(method)) {
                        continue;
                    }
                    if ("publish".equals(mode) && "test/publish".equals(method)) {
                        String uri = (String) map(msg.get("params")).get("uri");
                        send(publish(uri, 3, "kept"));
                        send(publish(uri, 2, "dropped"));
                        send(echo(rid, method));
                        continue;
                    }
                    send(echo(rid, method));
                }
            }

            /** Chatty mode: waits for the answer to the workDoneProgress request, then sends a progress note and the reply. */
            private void chattyTail(Object rid, String method) throws IOException {
                while (!s1Answered) {
                    Map<String, Object> more = readMessage(stdin);
                    if (more == null) {
                        break;
                    }
                    append("received.log", json(more, ",", ":") + LF);
                    if (more.get("method") == null && isS1(more.get("id"))) {
                        s1Answered = true;
                    }
                }
                Map<String, Object> value = obj("kind", "begin", "title", "indexing");
                send(obj("jsonrpc", "2.0", "method", "$/progress",
                    "params", obj("token", "backgroundIndexProgress", "value", value)));
                send(echo(rid, method));
            }

            /** Noisy mode: floods stderr with about 100000 bytes, names the last line, and exits with code 3. */
            private static void noisyExit() {
                int total = 0;
                int n = 0;
                while (total < 100000) {
                    String line = "noise line " + n + LF;
                    System.err.print(line);
                    total += line.length();
                    n++;
                }
                System.err.print("STUB-LAST-LINE" + LF);
                System.err.flush();
                System.exit(3);
            }

            private static boolean isS1(Object id) {
                return "s1".equals(id);
            }

            /** A textDocument/publishDiagnostics notification for the uri at the version, with one diagnostic. */
            private static Map<String, Object> publish(String uri, Object version, String message) {
                List<Object> diagnostics = new ArrayList<>();
                diagnostics.add(obj("message", message));
                return obj("jsonrpc", "2.0", "method", "textDocument/publishDiagnostics",
                    "params", obj("uri", uri, "version", version, "diagnostics", diagnostics));
            }

            private static Map<String, Object> response(Object rid, Object result) {
                return obj("jsonrpc", "2.0", "id", rid, "result", result);
            }

            private static Map<String, Object> echo(Object rid, String method) {
                return response(rid, obj("echo", method));
            }

            private static Map<String, Object> obj(Object... keysAndValues) {
                Map<String, Object> out = new LinkedHashMap<>();
                for (int i = 0; i < keysAndValues.length; i += 2) {
                    out.put((String) keysAndValues[i], keysAndValues[i + 1]);
                }
                return out;
            }

            @SuppressWarnings("unchecked")
            private static Map<String, Object> map(Object value) {
                return (Map<String, Object>) value;
            }

            private void send(Object message) throws IOException {
                String text = json(root.isEmpty() ? message : replaceInStrings(message, "${ROOT}", root), ", ", ": ");
                byte[] body = text.getBytes(StandardCharsets.UTF_8);
                stdout.write(("Content-Length: " + body.length + CRLF + CRLF).getBytes(StandardCharsets.US_ASCII));
                stdout.write(body);
                stdout.flush();
            }

            /** Reads one framed message; null at the end of the input. */
            @SuppressWarnings("unchecked")
            private static Map<String, Object> readMessage(InputStream in) throws IOException {
                Integer length = null;
                while (true) {
                    String line = readLine(in);
                    if (line == null) {
                        return null;
                    }
                    String text = line.strip();
                    if (text.isEmpty()) {
                        break;
                    }
                    int colon = text.indexOf(':');
                    if (text.substring(0, colon).strip().equalsIgnoreCase("content-length")) {
                        length = Integer.parseInt(text.substring(colon + 1).strip());
                    }
                }
                byte[] body = length == null ? in.readAllBytes() : in.readNBytes(length);
                return (Map<String, Object>) new Json(new String(body, StandardCharsets.UTF_8)).value();
            }

            /** One line of bytes up to a newline; null at the end of the input when nothing was read. */
            private static String readLine(InputStream in) throws IOException {
                ByteArrayOutputStream buffer = new ByteArrayOutputStream();
                int b;
                while ((b = in.read()) != -1) {
                    buffer.write(b);
                    if (b == 10) {
                        break;
                    }
                }
                if (buffer.size() == 0) {
                    return null;
                }
                return buffer.toString(StandardCharsets.UTF_8);
            }

            private void append(String name, String text) throws IOException {
                Files.writeString(here.resolve(name), text, StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            }

            /** JSON with the separators given; python's json.dumps default is ", " and ": ". */
            private static String json(Object node, String itemSeparator, String keySeparator) {
                StringBuilder out = new StringBuilder();
                write(node, itemSeparator, keySeparator, out);
                return out.toString();
            }

            private static void write(Object node, String itemSeparator, String keySeparator, StringBuilder out) {
                if (node == null) {
                    out.append("null");
                } else if (node instanceof Map<?, ?> entries) {
                    out.append('{');
                    boolean first = true;
                    for (Map.Entry<?, ?> entry : entries.entrySet()) {
                        if (!first) {
                            out.append(itemSeparator);
                        }
                        first = false;
                        quote(String.valueOf(entry.getKey()), out);
                        out.append(keySeparator);
                        write(entry.getValue(), itemSeparator, keySeparator, out);
                    }
                    out.append('}');
                } else if (node instanceof List<?> items) {
                    out.append('[');
                    for (int i = 0; i < items.size(); i++) {
                        if (i > 0) {
                            out.append(itemSeparator);
                        }
                        write(items.get(i), itemSeparator, keySeparator, out);
                    }
                    out.append(']');
                } else if (node instanceof String text) {
                    quote(text, out);
                } else {
                    out.append(node);
                }
            }

            /** A string as python's json.dumps escapes it: quotes, backslashes, control characters and non-ASCII. */
            private static void quote(String text, StringBuilder out) {
                out.append(QUOTE);
                for (char c : text.toCharArray()) {
                    if (c == QUOTE) {
                        out.append(BACKSLASH).append(QUOTE);
                    } else if (c == BACKSLASH) {
                        out.append(BACKSLASH).append(BACKSLASH);
                    } else if (c == 10) {
                        out.append(BACKSLASH).append('n');
                    } else if (c == 13) {
                        out.append(BACKSLASH).append('r');
                    } else if (c == 9) {
                        out.append(BACKSLASH).append('t');
                    } else if (c == 8) {
                        out.append(BACKSLASH).append('b');
                    } else if (c == 12) {
                        out.append(BACKSLASH).append('f');
                    } else if (c < 0x20 || c > 0x7e) {
                        out.append(String.format("%cu%04x", BACKSLASH, (int) c));
                    } else {
                        out.append(c);
                    }
                }
                out.append(QUOTE);
            }

            /** Minimal JSON reader: objects as LinkedHashMap, arrays as List, numbers as Long, the rest as themselves. */
            private static final class Json {

                private final String text;
                private int at;

                Json(String text) {
                    this.text = text;
                }

                Object value() {
                    skipSpace();
                    char c = text.charAt(at);
                    if (c == '{') {
                        return object();
                    }
                    if (c == '[') {
                        return array();
                    }
                    if (c == QUOTE) {
                        return string();
                    }
                    if (text.startsWith("true", at)) {
                        at += 4;
                        return Boolean.TRUE;
                    }
                    if (text.startsWith("false", at)) {
                        at += 5;
                        return Boolean.FALSE;
                    }
                    if (text.startsWith("null", at)) {
                        at += 4;
                        return null;
                    }
                    return number();
                }

                private Map<String, Object> object() {
                    Map<String, Object> out = new LinkedHashMap<>();
                    at++;
                    skipSpace();
                    if (text.charAt(at) == '}') {
                        at++;
                        return out;
                    }
                    while (true) {
                        skipSpace();
                        String key = string();
                        skipSpace();
                        at++;
                        out.put(key, value());
                        skipSpace();
                        if (text.charAt(at++) == '}') {
                            return out;
                        }
                    }
                }

                private List<Object> array() {
                    List<Object> out = new ArrayList<>();
                    at++;
                    skipSpace();
                    if (text.charAt(at) == ']') {
                        at++;
                        return out;
                    }
                    while (true) {
                        out.add(value());
                        skipSpace();
                        if (text.charAt(at++) == ']') {
                            return out;
                        }
                    }
                }

                private String string() {
                    StringBuilder out = new StringBuilder();
                    at++;
                    while (true) {
                        char c = text.charAt(at++);
                        if (c == QUOTE) {
                            return out.toString();
                        }
                        if (c != BACKSLASH) {
                            out.append(c);
                            continue;
                        }
                        char e = text.charAt(at++);
                        switch (e) {
                            case 'n' -> out.append((char) 10);
                            case 'r' -> out.append((char) 13);
                            case 't' -> out.append((char) 9);
                            case 'b' -> out.append((char) 8);
                            case 'f' -> out.append((char) 12);
                            case 'u' -> {
                                out.append((char) Integer.parseInt(text.substring(at, at + 4), 16));
                                at += 4;
                            }
                            default -> out.append(e);
                        }
                    }
                }

                private Object number() {
                    int start = at;
                    while (at < text.length() && "+-0123456789.eE".indexOf(text.charAt(at)) >= 0) {
                        at++;
                    }
                    String digits = text.substring(start, at);
                    if (digits.indexOf('.') >= 0 || digits.indexOf('e') >= 0 || digits.indexOf('E') >= 0) {
                        return Double.valueOf(digits);
                    }
                    return Long.valueOf(digits);
                }

                private void skipSpace() {
                    while (at < text.length() && Character.isWhitespace(text.charAt(at))) {
                        at++;
                    }
                }
            }

            /** Deaf mode: SIGTERM is ignored, as signal.SIG_IGN did in the python stand-in; where the host has no TERM signal nothing is done. */
            @SuppressWarnings("restriction")
            private static void ignoreSigterm() {
                try {
                    sun.misc.Signal.handle(new sun.misc.Signal("TERM"), sun.misc.SignalHandler.SIG_IGN);
                } catch (IllegalArgumentException e) {
                    // Windows has no TERM signal to ignore.
                }
            }
        }
        """;

    /** Writes the launcher for {@code mode} into {@code folder}, makes it executable and returns its path. */
    static Path write(Path folder, String mode) throws IOException {
        return write(folder, mode, null);
    }

    /** As write(folder, mode); a version line, when given, is what the stub answers to --version. */
    static Path write(Path folder, String mode, String version) throws IOException {
        return writeNamed(folder, "clangd", mode, version);
    }

    /** As write(folder, mode, version) for a launcher of another base name, such as clangd-20; Windows adds the .cmd. */
    static Path writeNamed(Path folder, String baseName, String mode, String version) throws IOException {
        Files.createDirectories(folder);
        Path program = folder.resolve("FakeClangd.java");
        Files.writeString(program, PROGRAM, StandardCharsets.UTF_8);
        String java = Path.of(System.getProperty("java.home"), "bin", isWindows() ? "java.exe" : "java").toString();
        String here = folder.toAbsolutePath().toString();
        String source = program.toAbsolutePath().toString();
        if (isWindows()) {
            Path launcher = folder.resolve(baseName.endsWith(".cmd") ? baseName : baseName + ".cmd");
            Files.writeString(launcher, windowsText(java, source, here, mode, version), StandardCharsets.UTF_8);
            return launcher;
        }
        Path launcher = folder.resolve(baseName);
        Files.writeString(launcher, posixText(java, source, here, mode, version), StandardCharsets.UTF_8);
        if (!launcher.toFile().setExecutable(true)) {
            throw new IOException("the launcher could not be made executable: " + launcher);
        }
        return launcher;
    }

    /** The .cmd text: %* forwards the caller's arguments verbatim; the lines end CRLF as TestHost's do. */
    static String windowsText(String java, String program, String here, String mode) {
        return windowsText(java, program, here, mode, null);
    }

    static String windowsText(String java, String program, String here, String mode, String version) {
        return "@echo off\r\n"
            + "\"" + java + "\" " + properties(here, version) + " \"" + program + "\""
            + " " + mode + " %*\r\n";
    }

    /** The POSIX script text: "$@" forwards the caller's arguments verbatim. */
    static String posixText(String java, String program, String here, String mode) {
        return posixText(java, program, here, mode, null);
    }

    static String posixText(String java, String program, String here, String mode, String version) {
        return "#!/bin/sh\n"
            + "exec \"" + java + "\" " + properties(here, version) + " \"" + program + "\""
            + " " + mode + " \"$@\"\n";
    }

    /** The -D properties the launcher hands the stand-in: the folder, and the version line when there is one. */
    private static String properties(String here, String version) {
        String text = "-Djawata.fake.here=\"" + here + "\"";
        return version == null ? text : text + " -Djawata.fake.version=\"" + version + "\"";
    }

    private static boolean isWindows() {
        return File.separatorChar == '\\';
    }
}
