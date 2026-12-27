package org.jawata.mcp.java.dap;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.function.Function;

import org.jawata.mcp.engine.ToolCalls;
import org.jawata.mcp.engine.ToolNotFoundException;
import org.jawata.mcp.models.CallerIdentity;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.mcp.protocol.JsonRpcMessage;
import org.jawata.spi.host.PersonDebugTurn;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * The person's debugger as a face of the engine (Sprint 28i, Stage 25, step A2; ARCHITECTURE-28i-s25.md): one editor connection speaks the
 * debug adapter protocol, and each request becomes a call of the engine's {@code debug} tool made as an editor caller, so recording, the
 * workspace rules and the session registry are the ones the agent's debugging already goes through. While a launch is running it is the
 * person's turn to debug ({@link PersonDebugTurn}), which keeps the agent's own debugging out of the program.
 *
 * <p>A message arrives as the {@code params} of a JSON-RPC message (the launcher's envelope, see {@code Bridge.DAP}) and is answered the same
 * way. A request the server does not serve yet is answered as unsupported and never ignored.</p>
 */
public final class DapServer {

    private static final ObjectMapper JSON = new ObjectMapper();

    private final ToolCalls tools;
    private final CallerIdentity caller;
    private final Consumer<JsonRpcMessage> out;
    private final PersonDebugTurn turn;
    private final AtomicInteger seq = new AtomicInteger();
    private PersonDebugTurn.Launch launch;
    /** The arguments of the last launch, which a restart launches again with; null until something was launched. */
    private JsonNode lastLaunch;
    /** Whether the running session was attached rather than launched; an attached program cannot be restarted. */
    private boolean attached;
    /** The exception breakpoints armed for the editor, cleared before the editor's next list is armed. */
    private final ArrayList<String> exceptionBreakpoints = new ArrayList<>();
    /** The function breakpoints armed for the editor, cleared before the editor's next list is armed. */
    private final ArrayList<String> functionBreakpoints = new ArrayList<>();
    private volatile String sessionId;
    /** The breakpoints this server armed, by the source file they were set for, so a new list for a file replaces the old one. */
    private final Map<String, ArrayList<String>> breakpointsBySource = new HashMap<>();
    /** The threads a step was asked for and that have not stopped since: their next stop is a step, not a breakpoint. */
    private final ConcurrentHashMap<Long, Boolean> stepping = new ConcurrentHashMap<>();
    /** What each frame id the editor was given stands for: the thread and the frame's place in its stack. */
    private final Map<Integer, long[]> frames = new ConcurrentHashMap<>();
    private final AtomicInteger frameIds = new AtomicInteger();
    /** What each variables reference the editor was given opens: names and the debug tool's value for each, in order; valid while the program stays stopped. */
    private final Map<Integer, JsonNode> listings = new ConcurrentHashMap<>();
    private final AtomicInteger listingIds = new AtomicInteger();
    private final AtomicBoolean terminatedTold = new AtomicBoolean();
    private volatile boolean ending;
    private volatile Thread stopLoop;
    /** The arguments of a pause the editor sent before configurationDone; carried out once the program starts. Null when none waits. */
    private volatile JsonNode deferredPause;
    /** Whether the program has been started: by configurationDone for a launch, at once for an attach. */
    private volatile boolean programStarted;
    private final Function<String, Optional<Path>> sources;
    private final DapProjectModel model;
    /** The text of a class by its name, for a source the editor asks for by reference; empty when none is known. */
    private final Function<String, Optional<String>> sourceText;
    /** The source reference given per class name with no known file, and the class name each reference stands for; kept for the server's life. */
    private final AtomicInteger sourceReferences = new AtomicInteger();
    private final Map<String, Integer> referenceByClass = new HashMap<>();
    private final Map<Integer, String> classByReference = new HashMap<>();

    /** How long one wait for the program's next stop lasts; the loop asks again when nothing stopped. */
    private static final long WAIT_MILLIS = 60_000;

    /**
     * @param tools  the engine's tools, through which every request is made
     * @param caller the editor connection this server answers
     * @param out    where what the server says goes, one JSON-RPC message per debug message
     * @param turn   whose turn it is to debug, which a launch takes for the person
     * @param sources the source file of a class by its name as the running program reports it, from the engine's Java model; empty for a class
     *                that is not in source of a loaded project, whose frame then shows no file
     */
    public DapServer(ToolCalls tools, CallerIdentity caller, Consumer<JsonRpcMessage> out, PersonDebugTurn turn, Function<String, Optional<Path>> sources) {
        this(tools, caller, out, turn, sources, DapProjectModel.NONE);
    }

    /**
     * @param model the project model a launch takes its classpath and main class from when it names neither
     */
    public DapServer(ToolCalls tools, CallerIdentity caller, Consumer<JsonRpcMessage> out, PersonDebugTurn turn, Function<String, Optional<Path>> sources,
                     DapProjectModel model) {
        this(tools, caller, out, turn, sources, model, className -> Optional.empty());
    }

    /**
     * @param sourceText the text of a class by its name, which a source request for a frame's reference answers; empty for a class
     *                   whose text is not known
     */
    public DapServer(ToolCalls tools, CallerIdentity caller, Consumer<JsonRpcMessage> out, PersonDebugTurn turn, Function<String, Optional<Path>> sources,
                     DapProjectModel model, Function<String, Optional<String>> sourceText) {
        this.tools = tools;
        this.caller = caller;
        this.out = out;
        this.turn = turn;
        this.sources = sources;
        this.model = model;
        this.sourceText = sourceText;
    }

    /** One message from the editor: a request is served, and anything else a debug client sends is not a request and is left alone. */
    public synchronized void receive(JsonRpcMessage message) {
        JsonNode request = message.getParams();
        if (request == null || !"request".equals(request.path("type").asText())) {
            return;
        }
        int requestSeq = request.path("seq").asInt();
        String command = request.path("command").asText();
        JsonNode arguments = request.path("arguments");
        try {
            switch (command) {
                case "initialize" -> initialize(requestSeq);
                case "launch" -> launch(requestSeq, arguments);
                case "configurationDone" -> configurationDone(requestSeq);
                case "disconnect" -> disconnect(requestSeq);
                case "setBreakpoints" -> setBreakpoints(requestSeq, arguments);
                case "threads" -> threads(requestSeq);
                case "stackTrace" -> stackTrace(requestSeq, arguments);
                case "scopes" -> scopes(requestSeq, arguments);
                case "variables" -> variables(requestSeq, arguments);
                case "evaluate" -> evaluate(requestSeq, arguments);
                case "continue" -> resume(requestSeq, arguments);
                case "next" -> step(requestSeq, "next", "over", arguments);
                case "stepIn" -> step(requestSeq, "stepIn", "in", arguments);
                case "stepOut" -> step(requestSeq, "stepOut", "out", arguments);
                case "pause" -> pause(requestSeq, arguments);
                case "attach" -> attach(requestSeq, arguments);
                case "terminate" -> terminate(requestSeq);
                case "restart" -> restart(requestSeq);
                case "setExceptionBreakpoints" -> setExceptionBreakpoints(requestSeq, arguments);
                case "setFunctionBreakpoints" -> setFunctionBreakpoints(requestSeq, arguments);
                case "source" -> source(requestSeq, arguments);
                default -> refuse(requestSeq, command, "the request " + command + " is not served yet");
            }
        } catch (RuntimeException e) {
            refuse(requestSeq, command, "the request " + command + " failed: " + e.getMessage());
        }
    }

    /** The editor's connection ended: whatever the person was debugging is let go and the turn is the agent's again. */
    public synchronized void closed() {
        end();
    }

    private void initialize(int requestSeq) {
        ArrayNode filters = JSON.createArrayNode();
        filters.addObject().put("filter", "caught").put("label", "Caught Exceptions").put("default", false);
        filters.addObject().put("filter", "uncaught").put("label", "Uncaught Exceptions").put("default", false);
        ObjectNode body = JSON.createObjectNode().put("supportsConfigurationDoneRequest", true)
            .put("supportsTerminateRequest", true).put("supportsRestartRequest", true).put("supportsFunctionBreakpoints", true);
        body.set("exceptionBreakpointFilters", filters);
        respond(requestSeq, "initialize", body);
        say(event("initialized", null));
    }

    private void launch(int requestSeq, JsonNode arguments) {
        startLaunch(requestSeq, "launch", arguments);
    }

    /**
     * Launches the program the arguments name, answering to {@code command}: refuses while a program already runs, works out the main
     * class and classpath from the project model when the arguments leave them out, and then has the debug tool launch it. A restart is
     * answered as a restart, not as a launch.
     */
    private void startLaunch(int requestSeq, String command, JsonNode arguments) {
        if (launch != null) {
            refuse(requestSeq, command, "a program is already running under this debugger");
            return;
        }
        ObjectNode call = JSON.createObjectNode().put("action", "launch");
        copy(arguments, "mainClass", call, "mainClass");
        copy(arguments, "classpath", call, "classpath");
        if (!call.has("mainClass") || !call.has("classpath")) {
            String refusal = takeFromProjectModel(arguments, call);
            if (refusal != null) {
                refuse(requestSeq, command, refusal);
                return;
            }
        }
        copy(arguments, "cwd", call, "workingDirectory");
        copy(arguments, "args", call, "args");
        copy(arguments, "jvmArgs", call, "jvmArgs");
        callAndStart(requestSeq, command, call, arguments.deepCopy(), false);
    }

    /**
     * What launch and attach share: the person's turn begins, the debug tool is asked with the call, and a refusal gives the turn back and
     * is answered with the tool's message. On success the turn is kept, the fields of the session are reset, and the session is answered
     * to {@code command} and said to the editor.
     *
     * @param remembered the arguments a restart launches again with, or null for an attach
     * @param attachedNow whether the session is an attach
     */
    private void callAndStart(int requestSeq, String command, ObjectNode call, JsonNode remembered, boolean attachedNow) {
        PersonDebugTurn.Launch begun = turn.begin();
        ToolResponse answer;
        try {
            answer = callDebug(call);
        } catch (RuntimeException e) {
            begun.end();
            throw e;
        }
        if (!answer.isSuccess()) {
            begun.end();
            refuse(requestSeq, command, answer.getError().getMessage());
            return;
        }
        launch = begun;
        ending = false;
        terminatedTold.set(false);
        stopLoop = null;
        deferredPause = null;
        programStarted = attachedNow;
        stepping.clear();
        frames.clear();
        breakpointsBySource.clear();
        exceptionBreakpoints.clear();
        functionBreakpoints.clear();
        lastLaunch = remembered;
        attached = attachedNow;
        sessionId = JSON.valueToTree(answer.getData()).path("sessionId").asText();
        respond(requestSeq, command, null);
        say(event("jawata/session", JSON.createObjectNode().put("sessionId", sessionId)));
        // A restarted program is held before its first instruction until the editor sends configurationDone, and the editor sends that only
        // after the event initialized: so a restart that launched says initialized again (the first one came from initialize).
        if ("restart".equals(command)) {
            say(event("initialized", null));
        }
    }

    /**
     * Attaches the debugger to a JVM already running on this machine, named by its process id. Refused while a program runs under this
     * debugger, and when the process id is missing or not a positive whole number. The person's turn begins as for a launch.
     */
    private void attach(int requestSeq, JsonNode arguments) {
        if (launch != null) {
            refuse(requestSeq, "attach", "a program is already running under this debugger");
            return;
        }
        JsonNode processId = arguments.path("processId");
        if (!processId.isInt() || processId.asInt() <= 0) {
            refuse(requestSeq, "attach", "attach needs processId, the positive process id of a running JVM");
            return;
        }
        callAndStart(requestSeq, "attach", JSON.createObjectNode().put("action", "attach").put("pid", processId.asInt()), null, true);
    }

    /**
     * Lets the running session go and tells the editor the program ended, once. With nothing running it answers success and asks the
     * engine nothing.
     */
    private void terminate(int requestSeq) {
        if (sessionId != null || launch != null) {
            end();
            endedBecause(null);
        }
        respond(requestSeq, "terminate", null);
    }

    /**
     * Ends the running session and launches again with the arguments of the last launch, answered as a restart. Refused when nothing was
     * launched, and when the running program was attached, since an attached program is attached again rather than restarted.
     */
    private void restart(int requestSeq) {
        if (attached) {
            refuse(requestSeq, "restart", "an attached program cannot be restarted: attach it again");
            return;
        }
        if (lastLaunch == null) {
            refuse(requestSeq, "restart", "nothing was launched, so there is nothing to restart");
            return;
        }
        end();
        startLaunch(requestSeq, "restart", lastLaunch);
    }

    /**
     * Arms the exception breakpoints the editor asks for. The engine has one exception kind, so either filter {@code caught} or
     * {@code uncaught} arms one breakpoint on {@code java.lang.Throwable}. The editor sends its whole list each time, so the breakpoints
     * armed before are cleared first, and an empty list only clears. Refused with no program launched.
     */
    private void setExceptionBreakpoints(int requestSeq, JsonNode arguments) {
        if (sessionId == null) {
            refuse(requestSeq, "setExceptionBreakpoints", "no program has been launched");
            return;
        }
        clearArmed(exceptionBreakpoints);
        boolean wanted = false;
        for (JsonNode filter : arguments.path("filters")) {
            wanted = wanted || "caught".equals(filter.asText()) || "uncaught".equals(filter.asText());
        }
        ArrayNode results = JSON.createArrayNode();
        if (wanted) {
            ToolResponse answer = callDebug(JSON.createObjectNode().put("action", "breakpoint_set").put("sessionId", sessionId)
                .put("kind", "exception").put("className", "java.lang.Throwable"));
            recordArmed(results.addObject(), answer, exceptionBreakpoints);
        }
        respond(requestSeq, "setExceptionBreakpoints", JSON.createObjectNode().set("breakpoints", results));
    }

    /**
     * Arms the function breakpoints the editor names: each {@code package.Class.method} becomes a method breakpoint on that class and
     * method. The ones armed before are cleared first. A name without a dot is answered unverified, with no engine call for it. Refused
     * with no program launched.
     */
    private void setFunctionBreakpoints(int requestSeq, JsonNode arguments) {
        if (sessionId == null) {
            refuse(requestSeq, "setFunctionBreakpoints", "no program has been launched");
            return;
        }
        clearArmed(functionBreakpoints);
        ArrayNode results = JSON.createArrayNode();
        for (JsonNode wanted : arguments.path("breakpoints")) {
            String name = wanted.path("name").asText();
            ObjectNode result = results.addObject().put("name", name);
            int dot = name.lastIndexOf('.');
            if (dot <= 0 || dot == name.length() - 1) {
                result.put("verified", false).put("message", "a function breakpoint name must be package.Class.method");
                continue;
            }
            ToolResponse answer = callDebug(JSON.createObjectNode().put("action", "breakpoint_set").put("sessionId", sessionId)
                .put("kind", "method").put("className", name.substring(0, dot)).put("method", name.substring(dot + 1)));
            recordArmed(result, answer, functionBreakpoints);
        }
        respond(requestSeq, "setFunctionBreakpoints", JSON.createObjectNode().set("breakpoints", results));
    }

    /** Clears each breakpoint the list holds in the engine, and empties the list. */
    private void clearArmed(ArrayList<String> armed) {
        for (String id : armed) {
            callDebug(JSON.createObjectNode().put("action", "breakpoint_clear").put("sessionId", sessionId).put("breakpointId", id));
        }
        armed.clear();
    }

    /** Fills in one breakpoint's answer: verified from the engine's bound when it armed, or false with the engine's message when it refused. */
    private static void recordArmed(ObjectNode result, ToolResponse answer, ArrayList<String> armed) {
        if (answer.isSuccess()) {
            JsonNode data = JSON.valueToTree(answer.getData());
            armed.add(data.path("breakpointId").asText());
            result.put("verified", data.path("bound").asBoolean());
        } else {
            result.put("verified", false).put("message", answer.getError().getMessage());
        }
    }

    /**
     * Fills the half of the launch that the call lacks, its main class or its classpath or both, from the loaded project that the model
     * holds for its program, or for its folder when it names no program; a half the person typed is kept as typed (28hb-240). A missing
     * main class is taken only when exactly one class qualifies: the program's own class, or with no program the one class of that project
     * that declares main.
     *
     * @return the refusal, or null when the call now carries both
     */
    private String takeFromProjectModel(JsonNode arguments, ObjectNode call) {
        String program = arguments.path("program").asText("");
        String folder = arguments.path("cwd").asText("");
        String key = program.isEmpty() ? folder : program;
        if (key.isEmpty()) {
            return "the launch names neither a program nor a folder, so no loaded project can be named for it: give the classpath and the main class.";
        }
        Optional<DapProjectModel.ProjectLaunch> held = model.holding(Path.of(key));
        if (held.isEmpty()) {
            return "no loaded project holds " + key + ": give the classpath and the main class, or load the project.";
        }
        if (!call.has("mainClass")) {
            Path wanted = program.isEmpty() ? null : Path.of(program).toAbsolutePath().normalize();
            java.util.List<String> qualifying = held.get().mainClasses().stream()
                .filter(m -> wanted == null || m.source().toAbsolutePath().normalize().equals(wanted))
                .map(DapProjectModel.MainClass::className).toList();
            if (qualifying.isEmpty()) {
                return "no class of the project declares main(String[]) in " + key + ": give the main class as mainClass.";
            }
            if (qualifying.size() > 1) {
                return "several classes declare main(String[]): " + String.join(", ", qualifying) + "; name one of them as mainClass.";
            }
            call.put("mainClass", qualifying.get(0));
        }
        if (!call.has("classpath")) {
            call.put("classpath", held.get().classpath());
        }
        return null;
    }

    private void configurationDone(int requestSeq) {
        if (sessionId == null) {
            refuse(requestSeq, "configurationDone", "no program has been launched");
            return;
        }
        ToolResponse answer = callDebug(JSON.createObjectNode().put("action", "resume").put("sessionId", sessionId));
        if (!answer.isSuccess()) {
            refuse(requestSeq, "configurationDone", answer.getError().getMessage());
            return;
        }
        programStarted = true;
        respond(requestSeq, "configurationDone", null);
        watchForStops();
        JsonNode waiting = deferredPause;
        if (waiting != null) {
            deferredPause = null;
            PauseDone done = carryOutPause(waiting);
            if (done.problem != null) {
                say(event("output", JSON.createObjectNode().put("category", "stderr").put("output", done.problem + "\n")));
            } else {
                saysPauseStop(done.threadId, waiting);
            }
        }
    }

    private void disconnect(int requestSeq) {
        end();
        respond(requestSeq, "disconnect", null);
    }

    /** Lets the running session go, kills it when it was launched here, and gives the turn back; does nothing when nothing is running. */
    private void end() {
        ending = true;
        try {
            if (sessionId != null) {
                callDebug(JSON.createObjectNode().put("action", "detach").put("sessionId", sessionId));
            }
        } finally {
            sessionId = null;
            deferredPause = null;
            if (launch != null) {
                launch.end();
                launch = null;
            }
        }
    }

    /** One call of the engine's debug tool as this editor connection; a registry without the tool is a failure of this request. */
    private ToolResponse callDebug(ObjectNode call) {
        try {
            return tools.callTool("debug", call, caller);
        } catch (ToolNotFoundException e) {
            throw new IllegalStateException("the debug tool is not available: " + e.getMessage(), e);
        }
    }

    /**
     * Arms the lines the editor asks for in one source file, as line breakpoints in the file's class, after clearing the ones this server
     * armed for that file before: the editor sends the whole list of a file each time.
     */
    private void setBreakpoints(int requestSeq, JsonNode arguments) {
        if (sessionId == null) {
            refuse(requestSeq, "setBreakpoints", "no program has been launched");
            return;
        }
        String path = arguments.path("source").path("path").asText();
        String className;
        try {
            className = classNameOf(path);
        } catch (java.io.IOException | RuntimeException e) {
            refuse(requestSeq, "setBreakpoints", "the class of " + path + " could not be worked out: " + e.getMessage());
            return;
        }
        for (String armed : breakpointsBySource.getOrDefault(path, new ArrayList<>())) {
            callDebug(JSON.createObjectNode().put("action", "breakpoint_clear").put("sessionId", sessionId).put("breakpointId", armed));
        }
        ArrayList<String> armedNow = new ArrayList<>();
        ArrayNode results = JSON.createArrayNode();
        for (JsonNode wanted : arguments.path("breakpoints")) {
            int line = wanted.path("line").asInt();
            ToolResponse answer = callDebug(JSON.createObjectNode().put("action", "breakpoint_set").put("sessionId", sessionId)
                .put("kind", "line").put("className", className).put("line", line));
            ObjectNode result = results.addObject().put("line", line);
            if (answer.isSuccess()) {
                JsonNode data = JSON.valueToTree(answer.getData());
                armedNow.add(data.path("breakpointId").asText());
                result.put("verified", data.path("bound").asBoolean());
            } else {
                result.put("verified", false).put("message", answer.getError().getMessage());
            }
        }
        breakpointsBySource.put(path, armedNow);
        respond(requestSeq, "setBreakpoints", JSON.createObjectNode().set("breakpoints", results));
    }

    /** The class a source file declares, from its package line and its name; the top-level class of the file. */
    private static String classNameOf(String file) throws java.io.IOException {
        java.nio.file.Path source = java.nio.file.Path.of(file);
        String text = java.nio.file.Files.readString(source);
        java.util.regex.Matcher declared = java.util.regex.Pattern.compile("(?m)^\\s*package\\s+([\\w.]+)\\s*;").matcher(text);
        String simple = source.getFileName().toString().replaceFirst("\\.java$", "");
        return declared.find() ? declared.group(1) + "." + simple : simple;
    }

    /** Answers the editor's threads request from the debug tool's thread list. */
    private void threads(int requestSeq) {
        ToolResponse answer = callDebug(JSON.createObjectNode().put("action", "threads").put("sessionId", sessionId));
        if (!answer.isSuccess()) {
            refuse(requestSeq, "threads", answer.getError().getMessage());
            return;
        }
        ArrayNode threads = JSON.createArrayNode();
        for (JsonNode thread : JSON.valueToTree(answer.getData()).path("threads")) {
            threads.addObject().put("id", thread.path("threadId").asLong()).put("name", thread.path("name").asText());
        }
        respond(requestSeq, "threads", JSON.createObjectNode().set("threads", threads));
    }

    /** Answers the editor's stack of one stopped thread from the debug tool's snapshot, giving each frame an id the editor can hand back. */
    private void stackTrace(int requestSeq, JsonNode arguments) {
        long threadId = arguments.path("threadId").asLong();
        ToolResponse answer = callDebug(JSON.createObjectNode().put("action", "snapshot").put("sessionId", sessionId).put("threadId", threadId));
        if (!answer.isSuccess()) {
            refuse(requestSeq, "stackTrace", answer.getError().getMessage());
            return;
        }
        JsonNode snapshot = JSON.valueToTree(answer.getData());
        ArrayNode stackFrames = JSON.createArrayNode();
        for (JsonNode frame : snapshot.path("stack")) {
            int id = frameIds.incrementAndGet();
            frames.put(id, new long[] {threadId, frame.path("frameIndex").asLong()});
            ObjectNode described = stackFrames.addObject().put("id", id)
                .put("name", frame.path("class").asText() + "." + frame.path("method").asText())
                .put("line", frame.path("line").asInt()).put("column", 1);
            String className = frame.path("class").asText();
            ObjectNode where = described.putObject("source").put("name", frame.path("source").asText());
            Optional<Path> file = sources.apply(className);
            if (file.isPresent()) {
                where.put("path", file.get().toString());
            } else {
                where.put("sourceReference", referenceOf(className));
            }
        }
        ObjectNode body = JSON.createObjectNode().put("totalFrames", snapshot.path("stackDepth").asInt(stackFrames.size()));
        body.set("stackFrames", stackFrames);
        respond(requestSeq, "stackTrace", body);
    }

    /** The source reference of a class with no known file: the same class always gets the same one for this server's life, starting at 1. */
    private int referenceOf(String className) {
        return referenceByClass.computeIfAbsent(className, name -> {
            int reference = sourceReferences.incrementAndGet();
            classByReference.put(reference, name);
            return reference;
        });
    }

    /** A source request for a reference this server gave: the class's text, or the one line that says none is known. */
    private void source(int requestSeq, JsonNode arguments) {
        int reference = arguments.path("sourceReference").asInt(0);
        if (reference == 0) {
            reference = arguments.path("source").path("sourceReference").asInt(0);
        }
        String className = classByReference.get(reference);
        if (className == null) {
            refuse(requestSeq, "source", "the source reference is not one this debugger gave the editor");
            return;
        }
        String text = sourceText.apply(className).orElse("// No source is available for " + className);
        respond(requestSeq, "source", JSON.createObjectNode().put("content", text).put("mimeType", "text/x-java"));
    }

    /** The frame ids and variable references the editor holds stop standing for anything the moment the program runs on. */
    private void forgetWhatTheStopShowed() {
        frames.clear();
        listings.clear();
    }

    /** Opens the frame the editor names as its scopes: the arguments, the locals and, for an instance method, the receiver. */
    private void scopes(int requestSeq, JsonNode arguments) {
        long[] where = frames.get(arguments.path("frameId").asInt());
        if (where == null) {
            refuse(requestSeq, "scopes", "the frame is not one this debugger gave the editor, or the program has run on since");
            return;
        }
        ToolResponse answer = callDebug(JSON.createObjectNode().put("action", "snapshot").put("sessionId", sessionId)
            .put("threadId", where[0]).put("frameIndex", where[1]));
        if (!answer.isSuccess()) {
            refuse(requestSeq, "scopes", answer.getError().getMessage());
            return;
        }
        JsonNode frame = JSON.valueToTree(answer.getData()).path("frame");
        ObjectNode passed = JSON.createObjectNode();
        for (JsonNode argument : frame.path("arguments")) {
            passed.set(argument.path("name").asText(), argument.path("value"));
        }
        ArrayNode scopes = JSON.createArrayNode();
        scopes.addObject().put("name", "Arguments").put("variablesReference", listing(passed)).put("expensive", false);
        scopes.addObject().put("name", "Locals").put("variablesReference", listing(frame.path("locals"))).put("expensive", false);
        JsonNode receiver = frame.path("this");
        if (receiver.has("fields")) {
            scopes.addObject().put("name", "This").put("variablesReference", listing(receiver.get("fields"))).put("expensive", false);
        }
        respond(requestSeq, "scopes", JSON.createObjectNode().set("scopes", scopes));
    }

    /** Lists what one variables reference opens, each with its value as a debugger shows it and a reference of its own when it can be opened. */
    private void variables(int requestSeq, JsonNode arguments) {
        JsonNode named = listings.get(arguments.path("variablesReference").asInt());
        if (named == null) {
            refuse(requestSeq, "variables", "the reference is not one this debugger gave the editor, or the program has run on since");
            return;
        }
        ArrayNode variables = JSON.createArrayNode();
        for (String name : (Iterable<String>) named::fieldNames) {
            JsonNode value = named.get(name);
            variables.addObject().put("name", name).put("value", display(value)).put("type", value.path("type").asText())
                .put("variablesReference", openable(value));
        }
        respond(requestSeq, "variables", JSON.createObjectNode().set("variables", variables));
    }

    /** Evaluates an expression in the frame the editor names, in the program, and answers with the value and its type. */
    private void evaluate(int requestSeq, JsonNode arguments) {
        long[] where = frames.get(arguments.path("frameId").asInt());
        if (where == null) {
            refuse(requestSeq, "evaluate", "an expression is evaluated in a frame the debugger gave the editor, and none was named");
            return;
        }
        ToolResponse answer = callDebug(JSON.createObjectNode().put("action", "evaluate").put("sessionId", sessionId)
            .put("threadId", where[0]).put("frameIndex", where[1]).put("expression", arguments.path("expression").asText()));
        if (!answer.isSuccess()) {
            refuse(requestSeq, "evaluate", answer.getError().getMessage());
            return;
        }
        JsonNode value = JSON.valueToTree(answer.getData()).path("value");
        respond(requestSeq, "evaluate", JSON.createObjectNode().put("result", display(value)).put("type", value.path("type").asText())
            .put("variablesReference", openable(value)));
    }

    private int listing(JsonNode named) {
        int id = listingIds.incrementAndGet();
        listings.put(id, named);
        return id;
    }

    /** A reference that opens an object's fields or an array's elements, or zero for a value with nothing inside. */
    private int openable(JsonNode value) {
        if (value.has("fields")) {
            return listing(value.get("fields"));
        }
        if (value.has("items")) {
            ObjectNode elements = JSON.createObjectNode();
            int index = 0;
            for (JsonNode item : value.get("items")) {
                elements.set(String.valueOf(index++), item);
            }
            return listing(elements);
        }
        return 0;
    }

    /** One value of the debug tool as the text a debugger shows: a string quoted, an array by its length, an object by its type and id. */
    private static String display(JsonNode value) {
        if (value.has("items")) {
            return value.path("type").asText() + "[" + value.path("length").asInt() + "]";
        }
        if (value.has("fields")) {
            return value.path("type").asText() + "@" + value.path("id").asText();
        }
        if (value.has("summary")) {
            return value.path("summary").asText();
        }
        JsonNode plain = value.path("value");
        if (plain.isMissingNode() || plain.isNull()) {
            return "null";
        }
        return "java.lang.String".equals(value.path("type").asText()) ? "\"" + plain.asText() + "\"" : plain.asText();
    }

    /**
     * Pauses the program the launch started, as the debug tool's action pause on the session: the thread the editor names, or every
     * thread when it names none. The engine's answer names the threads it stopped; the first is told as a stopped event with reason pause.
     */
    private void pause(int requestSeq, JsonNode arguments) {
        if (sessionId == null) {
            refuse(requestSeq, "pause", "no program has been launched");
            return;
        }
        if (!programStarted) {
            // The program is still held before its first instruction: the pause waits for configurationDone, which starts the stop poller.
            deferredPause = arguments;
            respond(requestSeq, "pause", JSON.createObjectNode());
            return;
        }
        PauseDone done = carryOutPause(arguments);
        if (done.problem != null) {
            refuse(requestSeq, "pause", done.problem);
            return;
        }
        respond(requestSeq, "pause", JSON.createObjectNode());
        saysPauseStop(done.threadId, arguments);
    }

    /**
     * Makes one engine pause call for the arguments of a pause request. The thread the stopped event names is the first the engine
     * stopped; when it stopped none, the named thread, or else the first suspended thread of the engine's thread list.
     */
    private PauseDone carryOutPause(JsonNode arguments) {
        forgetWhatTheStopShowed();
        boolean named = arguments.has("threadId");
        ObjectNode call = JSON.createObjectNode().put("action", "pause").put("sessionId", sessionId);
        if (named) {
            call.put("threadId", arguments.path("threadId").asLong());
        }
        ToolResponse answer = callDebug(call);
        if (!answer.isSuccess()) {
            return PauseDone.refused(answer.getError().getMessage());
        }
        JsonNode stopped = JSON.valueToTree(answer.getData()).path("threadIds");
        if (stopped.size() > 0) {
            return PauseDone.stopped(stopped.path(0).asLong());
        }
        if (named) {
            return PauseDone.stopped(arguments.path("threadId").asLong());
        }
        ToolResponse listed = callDebug(JSON.createObjectNode().put("action", "threads").put("sessionId", sessionId));
        if (!listed.isSuccess()) {
            return PauseDone.refused(listed.getError().getMessage());
        }
        for (JsonNode thread : JSON.valueToTree(listed.getData()).path("threads")) {
            if (thread.path("suspended").asBoolean()) {
                return PauseDone.stopped(thread.path("threadId").asLong());
            }
        }
        return PauseDone.refused("no thread could be paused");
    }

    /** Says the stopped event of a pause: reason pause, the thread it stopped, and all threads only when the editor named none. */
    private void saysPauseStop(long threadId, JsonNode arguments) {
        say(event("stopped", JSON.createObjectNode().put("reason", "pause").put("threadId", threadId)
            .put("allThreadsStopped", !arguments.has("threadId"))));
    }

    /** What one pause came to: the thread it stopped, or the message the engine or the server refused it with. */
    private static final class PauseDone {
        final String problem;
        final long threadId;

        private PauseDone(String problem, long threadId) {
            this.problem = problem;
            this.threadId = threadId;
        }

        static PauseDone stopped(long threadId) {
            return new PauseDone(null, threadId);
        }

        static PauseDone refused(String message) {
            return new PauseDone(message, 0);
        }
    }

    /** Resumes the one thread the editor names. */
    private void resume(int requestSeq, JsonNode arguments) {
        forgetWhatTheStopShowed();
        long threadId = arguments.path("threadId").asLong();
        ToolResponse answer = callDebug(JSON.createObjectNode().put("action", "resume").put("sessionId", sessionId).put("threadId", threadId));
        if (!answer.isSuccess()) {
            refuse(requestSeq, "continue", answer.getError().getMessage());
            return;
        }
        respond(requestSeq, "continue", JSON.createObjectNode().put("allThreadsContinued", false));
    }

    /** Steps the thread the editor names; its next stop is told to the editor as a step. */
    private void step(int requestSeq, String command, String mode, JsonNode arguments) {
        forgetWhatTheStopShowed();
        long threadId = arguments.path("threadId").asLong();
        stepping.put(threadId, Boolean.TRUE);
        ToolResponse answer = callDebug(JSON.createObjectNode().put("action", "step").put("sessionId", sessionId).put("threadId", threadId).put("mode", mode));
        if (!answer.isSuccess()) {
            stepping.remove(threadId);
            refuse(requestSeq, command, answer.getError().getMessage());
            return;
        }
        respond(requestSeq, command, null);
    }

    /** Starts the thread that waits for the program's stops and tells each to the editor, once, until the program ends or the debugging does. */
    private synchronized void watchForStops() {
        if (stopLoop != null) {
            return;
        }
        String mine = sessionId;
        stopLoop = new Thread(() -> tellStops(mine), "dap-stops-" + caller.id());
        stopLoop.setDaemon(true);
        stopLoop.start();
    }

    /** Tells the editor each stop of the program one launch started; a loop whose launch has been replaced ends, so two never run side by side. */
    private void tellStops(String mine) {
        while (!ending && mine != null && mine.equals(sessionId)) {
            ToolResponse answer;
            try {
                answer = callDebug(JSON.createObjectNode().put("action", "wait").put("sessionId", mine).put("timeoutMillis", WAIT_MILLIS));
            } catch (RuntimeException e) {
                if (!ending && mine.equals(sessionId)) {
                    endedBecause("the debugger lost its link to the engine: " + e.getMessage());
                }
                return;
            }
            if (ending || !mine.equals(sessionId)) {
                return;
            }
            JsonNode data = JSON.valueToTree(answer.getData());
            if (!answer.isSuccess()) {
                endedBecause("the engine could not follow the program: " + (answer.getError() == null ? "no reason given" : answer.getError().getMessage()));
                return;
            }
            // The engine's wait always says both; an answer saying neither returned without waiting, and asking
            // again at once would spin this thread forever (CI, 2026-11-12: a test's loop ran until the heap was gone).
            if (!data.has("hit") && !data.has("targetAlive")) {
                endedBecause("the engine's wait answered without saying whether the program stopped or still runs");
                return;
            }
            if (!data.path("targetAlive").asBoolean(true) && !data.path("hit").asBoolean()) {
                endedBecause(null);
                return;
            }
            if (data.path("hit").asBoolean()) {
                long threadId = data.path("threadId").asLong();
                String reason = stepping.remove(threadId) != null ? "step" : "exception".equals(data.path("kind").asText()) ? "exception" : "breakpoint";
                say(event("stopped", JSON.createObjectNode().put("reason", reason).put("threadId", threadId).put("allThreadsStopped", false)));
            }
        }
    }

    /** Ends the editor's debugging once: says why first when the end is not the program finishing, so a lost engine is not read as a program that ended. */
    private void endedBecause(String problem) {
        if (!terminatedTold.compareAndSet(false, true)) {
            return;
        }
        if (problem != null) {
            say(event("output", JSON.createObjectNode().put("category", "stderr").put("output", problem + "\n")));
        }
        say(event("terminated", null));
    }

    private static void copy(JsonNode from, String name, ObjectNode to, String as) {
        if (from.has(name)) {
            to.set(as, from.get(name));
        }
    }

    private void respond(int requestSeq, String command, JsonNode body) {
        ObjectNode response = JSON.createObjectNode().put("seq", seq.incrementAndGet()).put("type", "response")
            .put("request_seq", requestSeq).put("success", true).put("command", command);
        if (body != null) {
            response.set("body", body);
        }
        say(response);
    }

    private void refuse(int requestSeq, String command, String message) {
        say(JSON.createObjectNode().put("seq", seq.incrementAndGet()).put("type", "response").put("request_seq", requestSeq)
            .put("success", false).put("command", command).put("message", message));
    }

    private ObjectNode event(String name, JsonNode body) {
        ObjectNode event = JSON.createObjectNode().put("seq", seq.incrementAndGet()).put("type", "event").put("event", name);
        if (body != null) {
            event.set("body", body);
        }
        return event;
    }

    private void say(ObjectNode debugMessage) {
        out.accept(JsonRpcMessage.notification("dap", debugMessage));
    }
}
