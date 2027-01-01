package org.jawata.mcp.java.dap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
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
 * Proves the editor's Pause on a real program through the debug adapter server (28l S10c, window run 9d: Pause left every thread running and
 * the call stack empty). The same wiring as DapServerLiveTest: the real debug tool, a real JVM running the debug fixture, which loops forever,
 * so there is a running program to pause. Only the pause conversation is played here; DapServerLiveTest is not changed.
 */
class DapServerLivePauseTest {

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
        DebugTool tool = new DebugTool(() -> service, sessions, new RuntimeArtifactStore(Files.createTempDirectory("jawata-dap-pause-")), null, turn);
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
        server = new DapServer(calls, CallerIdentity.editor("dap-pause"), message -> said.add(message.getParams()), turn, className -> java.util.Optional.empty());
        Path source = service.getProjectRoot().resolve("src/main/java/com/example/debug/DebugTarget.java");
        classes = Files.createTempDirectory("jawata-dap-pause-classes-");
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

    /** Launches the debug fixture and lets it run: launch, then configurationDone, as the editor sends them. */
    private void startProgram() {
        send("initialize", JSON.createObjectNode().put("adapterID", "jawata"));
        ObjectNode launch = JSON.createObjectNode().put("mainClass", "com.example.debug.DebugTarget").put("classpath", classes.toString());
        assertTrue(answerTo(send("launch", launch)).path("success").asBoolean(), said.toString());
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

    /** (a) Pause with no thread id: the answer is a success, a stopped event with reason pause arrives, and its thread has a frame. */
    @Test
    void pauseWithNoThreadIdStopsTheProgramAndItsThreadHasFrames() throws Exception {
        startProgram();
        // a pause right after configurationDone can stop main before its first Java frame, in the JVM's own start-up (seen on
        // Windows CI 53160478839: "the stack is 0 deep"); as in (b), such a stop is continued and the pause tried again, up to 100
        // times 50 ms apart, and the test passes on the first stop whose thread has a frame
        long thread = -1;
        JsonNode stackAnswer = null;
        int tries = 0;
        while (tries < 100 && (stackAnswer == null || stackAnswer.path("body").path("stackFrames").size() < 1)) {
            tries++;
            final int before = (int) stops();
            assertTrue(answerTo(send("pause", null)).path("success").asBoolean(), "try " + tries + ": " + said);
            assertTrue(waitUntil(() -> stops() > before), "try " + tries + ": pause sent no stopped event: " + said);
            JsonNode stopped = stop(before);
            assertEquals("pause", stopped.path("body").path("reason").asText(), "try " + tries);
            thread = stopped.path("body").path("threadId").asLong();
            stackAnswer = answerTo(send("stackTrace", threadArgs(thread)));
            if (stackAnswer.path("body").path("stackFrames").size() < 1) {
                assertTrue(answerTo(send("continue", threadArgs(thread))).path("success").asBoolean(), "try " + tries + ": " + said);
                Thread.sleep(50);
            }
        }
        final long pausedThread = thread;
        final JsonNode lastAnswer = stackAnswer;
        final int triesMade = tries;
        assertTrue(lastAnswer.path("body").path("stackFrames").size() >= 1, () -> "after " + triesMade
            + " tries the paused thread has no frame: " + said + frameDiagnosis(pausedThread, lastAnswer));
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

    /**
     * (b) Pause with the thread named main (what the editor sends): a stopped event with reason pause and that thread arrives, and its stack
     * reaches main or sleep. The thread main first runs the JVM's own flight-recorder start-up, so an early pause, right after configurationDone,
     * stops it there. The test pauses main, reads its stack, and when no frame ends in main or sleep, continues main and tries again: up to 100
     * tries, 50 ms apart. It passes on the first try whose stack reaches the program's own code.
     */
    @Test
    void pauseOfTheThreadMainStopsThatThreadInMainOrSleep() throws Exception {
        startProgram();
        long main = idOfThread("main");
        JsonNode frames = null;
        boolean reachesMain = false;
        int tries = 0;
        while (!reachesMain && tries < 100) {
            tries++;
            final int before = (int) stops();
            assertTrue(answerTo(send("pause", threadArgs(main))).path("success").asBoolean(), "try " + tries + ": " + said);
            assertTrue(waitUntil(() -> stops() > before), "try " + tries + ": pause of main sent no stopped event: " + said);
            JsonNode stopped = stop(before);
            assertEquals("pause", stopped.path("body").path("reason").asText(), "try " + tries);
            assertEquals(main, stopped.path("body").path("threadId").asLong(), "try " + tries);
            frames = answerTo(send("stackTrace", threadArgs(main))).path("body").path("stackFrames");
            // the paused thread may stop in a library frame at the top (here AbstractStringBuilder.<init>); the stack must reach main or sleep
            for (JsonNode frame : frames) {
                String name = frame.path("name").asText();
                reachesMain = reachesMain || name.endsWith("main") || name.endsWith("sleep");
            }
            boolean continued = true;
            if (!reachesMain) {
                continued = answerTo(send("continue", threadArgs(main))).path("success").asBoolean();
                Thread.sleep(50);
            }
            assertTrue(continued, "try " + tries + ": " + said);
        }
        System.out.println("pauseOfTheThreadMainStopsThatThreadInMainOrSleep: frame of main found on try " + tries + " of 100");
        assertTrue(reachesMain, "after " + tries + " tries no frame of the paused main ends in main or sleep, last frames: " + frames);
    }

    /** (c) After a pause of main, continue it and pause it again: a second stopped event arrives. */
    @Test
    void pauseAgainAfterContinueGivesASecondStoppedEvent() throws Exception {
        startProgram();
        long main = idOfThread("main");
        assertTrue(answerTo(send("pause", threadArgs(main))).path("success").asBoolean(), said.toString());
        assertTrue(waitUntil(() -> stops() >= 1), "the first pause sent no stopped event: " + said);
        assertTrue(answerTo(send("continue", threadArgs(main))).path("success").asBoolean(), said.toString());
        assertTrue(answerTo(send("pause", threadArgs(main))).path("success").asBoolean(), said.toString());
        assertTrue(waitUntil(() -> stops() >= 2), "the second pause sent no stopped event: " + said);
        assertEquals("pause", stop(1).path("body").path("reason").asText());
    }

    /** (d) After the pause of (a), the answer of threads still lists the thread main. */
    @Test
    void threadsStillListsMainAfterThePause() throws Exception {
        startProgram();
        assertTrue(answerTo(send("pause", null)).path("success").asBoolean(), said.toString());
        assertTrue(waitUntil(() -> stops() >= 1), "pause sent no stopped event: " + said);
        assertTrue(idOfThread("main") > 0, "main is still listed after the pause");
    }
}
