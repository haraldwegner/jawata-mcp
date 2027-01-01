package org.jawata.mcp.java.dap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BooleanSupplier;

import org.jawata.mcp.engine.ToolCalls;
import org.jawata.mcp.engine.ToolNotFoundException;
import org.jawata.mcp.fixtures.TestProjectHelper;
import org.jawata.mcp.models.CallerIdentity;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.mcp.protocol.JsonRpcMessage;
import org.jawata.mcp.runtime.RuntimeArtifactStore;
import org.jawata.mcp.runtime.RuntimeSessionRegistry;
import org.jawata.mcp.tools.DebugTool;
import org.jawata.resident.workspace.JdtServiceImpl;
import org.jawata.spi.host.PersonDebugTurn;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * The order of the pause conversation through the debug adapter server (28l S10c, window run 9h): a pause before configurationDone is
 * answered at once and carried out after the program starts; a pause that stops no new thread still names a real thread in its stopped
 * event. The same wiring as DapServerLivePauseTest: the real debug tool, a real JVM running the debug fixture, which loops forever.
 */
class DapServerPauseOrderTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @RegisterExtension
    TestProjectHelper helper = new TestProjectHelper();

    private final PersonDebugTurn turn = new PersonDebugTurn();
    private final List<JsonNode> said = new CopyOnWriteArrayList<>();
    private RuntimeSessionRegistry sessions;
    private DapServer server;
    private Path classes;
    private int seq;

    @BeforeEach
    void setUp() throws Exception {
        JdtServiceImpl service = helper.loadProjectCopy("debug-target");
        sessions = new RuntimeSessionRegistry();
        DebugTool tool = new DebugTool(() -> service, sessions, new RuntimeArtifactStore(Files.createTempDirectory("jawata-dap-order-")), null, turn);
        ToolCalls calls = new ToolCalls() {
            @Override
            public ToolResponse callTool(String name, JsonNode arguments, CallerIdentity caller) throws ToolNotFoundException {
                return caller.speaking(() -> tool.execute(arguments));
            }

            @Override
            public List<Map<String, Object>> getToolDefinitions() {
                return List.of();
            }
        };
        server = new DapServer(calls, CallerIdentity.editor("dap-order"), message -> said.add(message.getParams()), turn, className -> java.util.Optional.empty());
        Path source = service.getProjectRoot().resolve("src/main/java/com/example/debug/DebugTarget.java");
        classes = Files.createTempDirectory("jawata-dap-order-classes-");
        assertEquals(0, javax.tools.ToolProvider.getSystemJavaCompiler().run(null, null, null, "-g", "-d", classes.toString(), source.toString()),
            "the debug fixture must compile");
    }

    @AfterEach
    void tearDown() {
        server.closed();
        sessions.closeAll();
    }

    private int send(String command, ObjectNode arguments) {
        ObjectNode request = JSON.createObjectNode().put("seq", ++seq).put("type", "request").put("command", command);
        request.set("arguments", arguments == null ? JSON.createObjectNode() : arguments);
        server.receive(JsonRpcMessage.notification("dap", request));
        return seq;
    }

    private JsonNode answerTo(int requestSeq) {
        return said.stream().filter(m -> "response".equals(m.path("type").asText()) && m.path("request_seq").asInt() == requestSeq).findFirst()
            .orElseThrow(() -> new AssertionError("no answer to request " + requestSeq + " in " + said));
    }

    private long stops() {
        return said.stream().filter(m -> "stopped".equals(m.path("event").asText())).count();
    }

    private JsonNode stop(int index) {
        return said.stream().filter(m -> "stopped".equals(m.path("event").asText())).skip(index).findFirst()
            .orElseThrow(() -> new AssertionError("no stopped event " + index + " in " + said));
    }

    private boolean waitUntil(BooleanSupplier condition) throws InterruptedException {
        for (int i = 0; i < 1500 && !condition.getAsBoolean(); i++) {
            Thread.sleep(20);
        }
        return condition.getAsBoolean();
    }

    private static ObjectNode threadArgs(long threadId) {
        return JSON.createObjectNode().put("threadId", threadId);
    }

    /** Initialize and launch, as the editor sends them; the program is held until configurationDone. */
    private void launchOnly() {
        send("initialize", JSON.createObjectNode().put("adapterID", "jawata"));
        ObjectNode launch = JSON.createObjectNode().put("mainClass", "com.example.debug.DebugTarget").put("classpath", classes.toString());
        assertTrue(answerTo(send("launch", launch)).path("success").asBoolean(), said.toString());
    }

    /** Launches the debug fixture and lets it run: launch, then configurationDone. */
    private void startProgram() {
        launchOnly();
        send("configurationDone", null);
    }

    /** The id of the thread with this name, as the answer of threads gives it. */
    private long idOfThread(String name) {
        JsonNode threads = answerTo(send("threads", null)).path("body").path("threads");
        for (JsonNode thread : threads) {
            if (name.equals(thread.path("name").asText())) {
                return thread.path("id").asLong();
            }
        }
        throw new AssertionError("no thread " + name + " in " + threads);
    }

    /** The ids of all threads, as the answer of threads gives them. */
    private Set<Long> threadIds() {
        JsonNode threads = answerTo(send("threads", null)).path("body").path("threads");
        Set<Long> ids = new HashSet<>();
        for (JsonNode thread : threads) {
            ids.add(thread.path("id").asLong());
        }
        return ids;
    }

    /** (1) Poll first, then pause: the stop poller runs, a pause of main gives one stopped event for main, and main keeps its frames. */
    @Test
    void pauseAfterTheStopPollerStartsStopsMainWithFrames() throws Exception {
        startProgram();
        assertTrue(waitUntil(() -> Thread.getAllStackTraces().keySet().stream().anyMatch(t -> t.isAlive() && t.getName().startsWith("dap-stops-"))),
            "the stop poller must be running after configurationDone");
        long main = idOfThread("main");
        assertTrue(answerTo(send("pause", threadArgs(main))).path("success").asBoolean(), said.toString());
        assertTrue(waitUntil(() -> stops() == 1), "pause sent no stopped event: " + said);
        assertEquals(1, stops(), "exactly one stopped event: " + said);
        JsonNode stopped = stop(0);
        assertEquals("pause", stopped.path("body").path("reason").asText());
        assertEquals(main, stopped.path("body").path("threadId").asLong(), "the stopped event names main: " + said);
        JsonNode frames = answerTo(send("stackTrace", threadArgs(main))).path("body").path("stackFrames");
        assertTrue(frames.size() >= 1, "main has at least one frame: " + said);
        assertTrue(threadIds().contains(main), "threads still lists main");
    }

    /** (2) Pause first, then poll: a pause before configurationDone is answered success at once, and its stop comes after configurationDone. */
    @Test
    void pauseBeforeConfigurationDoneIsAnsweredAndStopsAfterIt() throws Exception {
        launchOnly();
        int pause = send("pause", null);
        assertTrue(answerTo(pause).path("success").asBoolean(), "a pause before configurationDone is answered success: " + said);
        assertEquals(0, stops(), "no stopped event before configurationDone: " + said);
        send("configurationDone", null);
        assertTrue(waitUntil(() -> stops() == 1), "the deferred pause sent no stopped event: " + said);
        assertEquals(1, stops(), "exactly one stopped event: " + said);
        JsonNode stopped = stop(0);
        assertEquals("pause", stopped.path("body").path("reason").asText());
        long thread = stopped.path("body").path("threadId").asLong();
        assertNotEquals(0L, thread, "the stopped event names a real thread: " + said);
        JsonNode stackAnswer = answerTo(send("stackTrace", threadArgs(thread)));
        JsonNode frames = stackAnswer.path("body").path("stackFrames");
        assertTrue(frames.size() >= 1, () -> "the paused thread has at least one frame: " + said + frameDiagnosis(thread, stackAnswer));
    }

    /** Built only when the frame assertion fails: the stopped thread as the threads request names it, and the stackTrace answer body. */
    private String frameDiagnosis(long thread, JsonNode stackAnswer) {
        JsonNode named = null;
        for (JsonNode listed : answerTo(send("threads", null)).path("body").path("threads")) {
            if (listed.path("id").asLong() == thread) {
                named = listed;
            }
        }
        String name = named == null ? "not listed" : named.path("name").asText();
        String state = named == null ? "not listed" : named.path("state").asText("no state field");
        return " | stopped event named threadId " + thread + "; threads request: name=" + name + ", state=" + state
                + "; stackTrace body: " + stackAnswer.path("body") + "; stack depth: " + stackAnswer.path("body").path("stackFrames").size();
    }

    /** (3) A second pause of a thread already held: success, and its stopped event names main, not thread 0. */
    @Test
    void secondPauseOfAHeldThreadNamesThatThread() throws Exception {
        startProgram();
        long main = idOfThread("main");
        assertTrue(answerTo(send("pause", threadArgs(main))).path("success").asBoolean(), said.toString());
        assertTrue(waitUntil(() -> stops() == 1), "the first pause sent no stopped event: " + said);
        assertTrue(answerTo(send("pause", threadArgs(main))).path("success").asBoolean(), said.toString());
        assertTrue(waitUntil(() -> stops() == 2), "the second pause sent no stopped event: " + said);
        assertEquals(main, stop(1).path("body").path("threadId").asLong(), "the second stopped event names main: " + said);
    }

    /** (4) A pause with no thread id when every non-system thread is already held: success, and its stopped event names a held thread. */
    @Test
    void secondPauseWithNoIdWhenAllHeldNamesAHeldThread() throws Exception {
        startProgram();
        assertTrue(answerTo(send("pause", null)).path("success").asBoolean(), said.toString());
        assertTrue(waitUntil(() -> stops() == 1), "the first pause sent no stopped event: " + said);
        assertTrue(answerTo(send("pause", null)).path("success").asBoolean(), said.toString());
        assertTrue(waitUntil(() -> stops() == 2), "the second pause sent no stopped event: " + said);
        long thread = stop(1).path("body").path("threadId").asLong();
        assertNotEquals(0L, thread, "the second stopped event names a real thread: " + said);
        assertTrue(threadIds().contains(thread), "the named thread is one the program has: " + said);
    }
}
