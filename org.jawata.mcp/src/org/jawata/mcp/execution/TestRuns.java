package org.jawata.mcp.execution;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.jawata.mcp.models.ToolResponse;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * What the {@code run_tests} calls of a running hire showed, in order (Sprint 28h Stage 27 (z5)). The stream a hire's brain sends records a
 * call and never its result, so the engine, which answers every call, keeps what each test run showed under the caller's id, which for a hire
 * is its plan id.
 *
 * <p>Only the latest {@link #PER_CALLER} runs of one caller are kept, so a run that never ends cannot make the store grow with it.</p>
 */
public final class TestRuns {

    /** How many runs of one caller are kept; the latest ones. */
    static final int PER_CALLER = 200;

    private static final TestRuns SHARED = new TestRuns();
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final Map<String, Deque<TestFirst.Run>> byCaller = new ConcurrentHashMap<>();

    /** The store the registry records into and a hire's run takes from. */
    public static TestRuns shared() {
        return SHARED;
    }

    /**
     * Keeps what this call showed under its caller when the tool is {@code run_tests}, or {@code shell} and the command it carried runs a test
     * (28h z209b); any other tool, and a shell call that ran no test, is not kept.
     * @param runsATest whether the caller recognised the command of a shell call as a test run; it is read only when the tool is shell
     */
    public void record(String callerId, String tool, ToolResponse response, boolean runsATest) {
        boolean shell = "shell".equals(tool) && runsATest;
        if (!shell && !"run_tests".equals(tool)) {
            return;
        }
        // Phase 1b H3: the counts of the run go on the hire's facts too, where its claims about its tests are held to them
        if (!shell && response != null && response.isSuccess() && response.getData() != null) {
            JsonNode summary = MAPPER.valueToTree(response.getData()).path("summary");
            if (summary.path("total").isNumber()) {
                HireRegistry.shared().noteTestResult(callerId, summary.path("total").asInt(), summary.path("passed").asInt(), summary.path("failed").asInt());
            }
        }
        Deque<TestFirst.Run> kept = byCaller.computeIfAbsent(callerId, id -> new ArrayDeque<>());
        synchronized (kept) {
            kept.addLast(shell ? classifyShell(response) : classify(response));
            while (kept.size() > PER_CALLER) {
                kept.removeFirst();
            }
        }
    }

    /** What this caller's test runs showed, oldest first, handed over once: a second take of the same caller is empty. */
    public List<TestFirst.Run> take(String callerId) {
        Deque<TestFirst.Run> kept = byCaller.remove(callerId);
        if (kept == null) {
            return List.of();
        }
        synchronized (kept) {
            return new ArrayList<>(kept);
        }
    }

    /** What one answer of the {@code shell} tool showed of a test command: red for a non-zero exit code, green for zero, otherwise no run. */
    static TestFirst.Run classifyShell(ToolResponse response) {
        if (response == null || !response.isSuccess() || response.getData() == null) {
            return TestFirst.Run.NOT_RUN;
        }
        JsonNode exitCode = MAPPER.valueToTree(response.getData()).path("exitCode");
        if (!exitCode.isNumber()) {
            return TestFirst.Run.NOT_RUN;
        }
        return exitCode.asInt() == 0 ? TestFirst.Run.GREEN : TestFirst.Run.RED;
    }

    /** What one answer of {@code run_tests} showed: red when a test failed, green when tests ran and none did, otherwise no run. */
    static TestFirst.Run classify(ToolResponse response) {
        if (response == null || !response.isSuccess() || response.getData() == null) {
            return TestFirst.Run.NOT_RUN;
        }
        JsonNode summary = MAPPER.valueToTree(response.getData()).path("summary");
        if (!summary.path("total").isNumber() || summary.path("total").asInt() <= 0) {
            return TestFirst.Run.NOT_RUN;
        }
        if (summary.path("failed").asInt() > 0) {
            return TestFirst.Run.RED;
        }
        return summary.path("evidenceFinalized").asBoolean(true) ? TestFirst.Run.GREEN : TestFirst.Run.NOT_RUN;
    }
}
