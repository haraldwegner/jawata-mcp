package org.jawata.mcp.tools.verification;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.jawata.mcp.fixtures.TestProjectHelper;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.mcp.runtime.RuntimeSessionRegistry;
import org.jawata.mcp.tools.DebugTool;
import org.jawata.resident.workspace.JdtServiceImpl;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The debug tool's {@code pause} action, against a LIVE target JVM that loops without
 * stopping: a main thread that counts, and a second thread that spins. Nothing is mocked.
 */
class DebugPauseTest {

    private static final String TARGET = "com.example.debug.PauseTarget";

    private static final String SOURCE = """
        package com.example.debug;

        public class PauseTarget {
            static volatile long ticks;

            public static void main(String[] args) throws Exception {
                Thread side = new Thread(() -> {
                    while (true) { Thread.onSpinWait(); }
                }, "side");
                side.setDaemon(true);
                side.start();
                while (true) { ticks++; }
            }
        }
        """;

    @RegisterExtension
    TestProjectHelper helper = new TestProjectHelper();

    private RuntimeSessionRegistry sessions;
    private DebugTool tool;
    private ObjectMapper om;
    private String sessionId;

    @BeforeEach
    void setUp() throws Exception {
        JdtServiceImpl service = helper.loadProjectCopy("debug-target");
        sessions = new RuntimeSessionRegistry();
        tool = new DebugTool(() -> service, sessions);
        om = new ObjectMapper();

        Path root = Files.createTempDirectory("jawata-debug-pause-");
        Path file = root.resolve("src/com/example/debug/PauseTarget.java");
        Files.createDirectories(file.getParent());
        Files.writeString(file, SOURCE);
        Path classes = root.resolve("classes");
        Files.createDirectories(classes);
        int rc = javax.tools.ToolProvider.getSystemJavaCompiler().run(
            null, null, null, "-g", "-d", classes.toString(), file.toString());
        assertEquals(0, rc, "the pause fixture must compile");

        ObjectNode launch = action("launch");
        launch.put("mainClass", TARGET);
        launch.put("classpath", classes.toString());
        ToolResponse launched = tool.execute(launch);
        assertTrue(launched.isSuccess(), "got: " + launched.getError());
        sessionId = (String) data(launched).get("sessionId");
        assertEquals(Boolean.TRUE, data(launched).get("awaitingStart"),
            "a launched target is held before its first instruction: " + data(launched));
    }

    @AfterEach
    void tearDown() {
        sessions.closeAll();
    }

    // ------------------------------------------------------------------ tests

    @Test
    void pauseWithNoThreadIdStopsTheMainThread() throws Exception {
        start();
        ToolResponse paused = tool.execute(onSession("pause"));
        assertTrue(paused.isSuccess(), "pause refused: " + paused.getError());
        long main = threadIdNamed("main");
        assertTrue(threadIds(paused).contains(main),
            "main must be among the paused threads: " + data(paused));
        assertTrue(isSuspended(main), "the threads action must show main suspended");
    }

    @Test
    void snapshotOfAPausedThreadAnswersFrames() throws Exception {
        start();
        long main = threadIdNamed("main");
        assertTrue(tool.execute(onSession("pause")).isSuccess());
        ObjectNode snap = onSession("snapshot");
        snap.put("threadId", main);
        ToolResponse frames = tool.execute(snap);
        assertTrue(frames.isSuccess(), "snapshot refused: " + frames.getError());
        Object stack = data(frames).get("stack");
        assertTrue(stack instanceof List<?> frameList && !frameList.isEmpty(),
            "the snapshot of a paused thread must answer its frames: " + frames.getData());
    }

    @Test
    void resumeAfterPauseReleasesAndASecondPauseStopsAgain() throws Exception {
        start();
        long main = threadIdNamed("main");
        assertTrue(tool.execute(onSession("pause")).isSuccess());
        assertTrue(isSuspended(main), "the first pause must stop main");

        ToolResponse released = tool.execute(onSession("resume"));
        assertTrue(released.isSuccess(), "resume refused: " + released.getError());
        assertFalse(isSuspended(main), "resume must release the paused thread");

        ToolResponse again = tool.execute(onSession("pause"));
        assertTrue(again.isSuccess(), "second pause refused: " + again.getError());
        assertTrue(isSuspended(main), "a second pause must stop main again");
    }

    @Test
    void pauseWithAThreadIdPausesOnlyThatThread() throws Exception {
        start();
        long side = threadIdNamed("side");
        long main = threadIdNamed("main");

        ObjectNode args = onSession("pause");
        args.put("threadId", side);
        ToolResponse paused = tool.execute(args);
        assertTrue(paused.isSuccess(), "pause of one thread refused: " + paused.getError());
        assertEquals(1, data(paused).get("paused"), "exactly one thread: " + data(paused));
        assertTrue(isSuspended(side), "the named thread must be suspended");
        assertFalse(isSuspended(main), "the other thread must keep running");

        long before = ticks(side);
        Thread.sleep(300);
        long after = ticks(side);
        assertTrue(after > before,
            "the target's main thread must still count while side is paused: " + before + " then " + after);
    }

    @Test
    void pauseWithAnUnknownThreadIdIsRefusedNamingTheId() throws Exception {
        start();
        ObjectNode args = onSession("pause");
        args.put("threadId", 999999999L);
        ToolResponse r = tool.execute(args);
        assertFalse(r.isSuccess(), "a thread the target does not have must be refused");
        assertTrue(String.valueOf(r.getError()).contains("999999999"),
            "the refusal must name the id: " + r.getError());
    }

    @Test
    void pauseBeforeTheProgramStartsIsRefused() {
        ToolResponse r = tool.execute(onSession("pause"));
        assertFalse(r.isSuccess(), "a target still held at start must not be paused");
        assertTrue(String.valueOf(r.getError()).contains("not started"),
            "the refusal must say the program has not started: " + r.getError());
    }

    @Test
    void theActionAndItsDescriptionNamePause() {
        Map<String, Object> schema = tool.getInputSchema();
        @SuppressWarnings("unchecked")
        Map<String, Object> properties = (Map<String, Object>) schema.get("properties");
        @SuppressWarnings("unchecked")
        Map<String, Object> action = (Map<String, Object>) properties.get("action");
        assertTrue(((List<?>) action.get("enum")).contains("pause"),
            "the action enum must offer pause");
        assertTrue(tool.getDescription().contains("pause"),
            "the tool description must name pause");
    }

    // --------------------------------------------------------------- plumbing

    @SuppressWarnings("unchecked")
    private static Map<String, Object> data(ToolResponse r) {
        return (Map<String, Object>) r.getData();
    }

    private ObjectNode action(String name) {
        ObjectNode args = om.createObjectNode();
        args.put("action", name);
        return args;
    }

    private ObjectNode onSession(String name) {
        ObjectNode args = action(name);
        args.put("sessionId", sessionId);
        return args;
    }

    private void start() {
        ToolResponse started = tool.execute(onSession("resume"));
        assertTrue(started.isSuccess(), "starting the target failed: " + started.getError());
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> threadRows() {
        ToolResponse r = tool.execute(onSession("threads"));
        assertTrue(r.isSuccess(), "threads failed: " + r.getError());
        return (List<Map<String, Object>>) data(r).get("threads");
    }

    private long threadIdNamed(String name) throws InterruptedException {
        for (int i = 0; i < 200; i++) {
            for (Map<String, Object> row : threadRows()) {
                if (name.equals(row.get("name"))) {
                    return ((Number) row.get("threadId")).longValue();
                }
            }
            Thread.sleep(50);
        }
        throw new AssertionError("no thread named " + name + " in the target");
    }

    private boolean isSuspended(long threadId) {
        for (Map<String, Object> row : threadRows()) {
            if (((Number) row.get("threadId")).longValue() == threadId) {
                return Boolean.TRUE.equals(row.get("suspended"));
            }
        }
        return false;
    }

    @SuppressWarnings("unchecked")
    private static List<Long> threadIds(ToolResponse paused) {
        return (List<Long>) data(paused).get("threadIds");
    }

    private long ticks(long threadId) {
        ObjectNode args = onSession("evaluate");
        args.put("threadId", threadId);
        args.put("frameIndex", 0);
        args.put("expression", "PauseTarget.ticks");
        ToolResponse r = tool.execute(args);
        assertTrue(r.isSuccess(), "evaluate of the counter failed: " + r.getError());
        return Long.parseLong(String.valueOf(data(r).get("summary")).replaceAll("[^0-9]", ""));
    }
}
