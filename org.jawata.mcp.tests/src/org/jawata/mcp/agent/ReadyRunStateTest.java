package org.jawata.mcp.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import java.util.function.Supplier;

import org.jawata.mcp.engine.ToolCalls;
import org.jawata.mcp.learn.ProjectRecord;
import org.jawata.mcp.learn.ProjectRecord.Sprint;
import org.jawata.mcp.models.CallerIdentity;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.mcp.protocol.JsonRpcMessage;
import org.jawata.mcp.tools.PlanStepsTool;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * Tests of {@link ReadyRunState}, the program that writes the ready state the F9 window test starts an engine from. The first three tests
 * read what the program writes and how it refuses; the last one is the gate: a real engine over that state starts a run for the marked
 * stage once the chat has entered its plan with the engine's own tool.
 */
class ReadyRunStateTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    /** The folder the program is given: a fresh empty folder for each test. */
    @TempDir
    Path tmp;

    /** Runs the program on {@code folder} with its output kept in {@code bytes}, and answers its exit code. */
    private static int runOn(Path folder, ByteArrayOutputStream bytes) {
        return ReadyRunState.run(new String[] {folder.toString()}, new PrintStream(bytes, true, StandardCharsets.UTF_8));
    }

    /** The lines the program printed. */
    private static List<String> linesOf(ByteArrayOutputStream bytes) {
        String text = bytes.toString(StandardCharsets.UTF_8).strip();
        return text.isEmpty() ? List.of() : List.of(text.split("\\R"));
    }

    @Test
    void theProgramPrintsOneReadyLineAndExitsZeroOnAFreshFolder() {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        assertEquals(0, runOn(tmp, out));
        assertEquals(List.of("READY " + tmp), linesOf(out));
    }

    @Test
    void theRecordReadBackHoldsTheSprintTheStageTheApprovedPlanAndNoPlan() {
        assertEquals(0, runOn(tmp, new ByteArrayOutputStream()));
        ProjectRecord record = ProjectRecord.placed(tmp, tmp.toString());
        Sprint sprint = record.sprint("28j").orElseThrow(() -> new AssertionError("the sprint 28j is not in the record"));
        assertTrue(sprint.stage("1").isPresent(), "the stage 1 is not in the sprint 28j");
        assertEquals(List.of("28j"), record.sprintsHoldingStage("1"));
        assertTrue(sprint.stage("1").orElseThrow().toDo().marked(), "the stage 1 is not marked by the person");
        assertTrue(Files.exists(tmp.resolve("28j-plan.md")), "the sprint's approved plan document is not in the folder");
        assertEquals(0, record.ledger().planCount(), "the program wrote a plan; the chat must enter it itself");
        assertTrue(record.plansUnder("28j", "1").isEmpty(), "a plan is attached to the stage 1 before the chat enters one");
    }

    @Test
    void aMissingFolderIsRefusedWithOneLineAndNothingIsCreated() {
        Path missing = tmp.resolve("missing");
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        assertEquals(2, runOn(missing, out));
        List<String> lines = linesOf(out);
        assertEquals(1, lines.size(), "more than one line: " + lines);
        assertTrue(lines.get(0).startsWith("REFUSED "), lines.get(0));
        assertFalse(Files.exists(missing), "the program created the missing folder");
    }

    @Test
    void aNotEmptyFolderIsRefusedWithOneLineAndKeepsItsOneFile() throws Exception {
        Path folder = Files.createDirectory(tmp.resolve("full"));
        Files.writeString(folder.resolve("one.txt"), "kept");
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        assertEquals(2, runOn(folder, out));
        List<String> lines = linesOf(out);
        assertEquals(1, lines.size(), "more than one line: " + lines);
        assertTrue(lines.get(0).startsWith("REFUSED "), lines.get(0));
        try (var files = Files.list(folder)) {
            assertEquals(List.of(folder.resolve("one.txt")), files.toList());
        }
    }

    /** What answers: it records each prompt it is given, so the test can read whether a run started. */
    private static final class Brain implements AgentBrain {
        final List<String> prompts = new CopyOnWriteArrayList<>();

        @Override
        public void answer(String prompt, Consumer<String> chunks) {
            prompts.add(prompt);
            chunks.accept("ok");
        }
    }

    /** The engine's tool surface with only the plan tool, which the chat's brain calls to enter its plan. */
    private static ToolCalls callsOver(ProjectRecord record) {
        PlanStepsTool steps = new PlanStepsTool(record);
        return new ToolCalls() {
            @Override
            public ToolResponse callTool(String name, JsonNode arguments, CallerIdentity caller) {
                return "plan_steps".equals(name) ? caller.speaking(() -> steps.execute(arguments))
                    : ToolResponse.error("NO_SUCH_TOOL", name, "none");
            }

            @Override
            public List<Map<String, Object>> getToolDefinitions() {
                return List.of();
            }
        };
    }

    /** The answer the server sent for request {@code id}. */
    private static JsonNode answerTo(List<JsonNode> said, int id) {
        return said.stream().filter(m -> m.has("id") && m.get("id").asInt() == id).findFirst()
            .orElseThrow(() -> new AssertionError("no answer to request " + id + ": " + said));
    }

    @Test
    void theEngineStartedOnTheReadyStateStartsARunForTheMarkedStage() throws Exception {
        assertEquals(0, runOn(tmp, new ByteArrayOutputStream()));
        ProjectRecord record = ProjectRecord.placed(tmp, tmp.toString());
        Supplier<ProjectRecord> supplier = ResumableRunFixture.supplying(record);
        Brain brain = new Brain();
        List<JsonNode> said = new CopyOnWriteArrayList<>();
        TurnBoundary boundary = new TurnBoundary(new ToolStepLedger(callsOver(record)), new AttemptLedger(), s -> false,
            s -> Optional.empty(), supplier);
        AcpServer server = new AcpServer(brain, List::of, message -> said.add(JSON.valueToTree(message)), boundary, AgentRecorder.off(), null);
        try {
            ServerRunFixture.offer(server, supplier);

            server.receive(JsonRpcMessage.request(101, "session/new", JSON.createObjectNode().put("cwd", "/w")));
            String chat = answerTo(said, 101).path("result").path("sessionId").asText();

            // the chat's own brain enters its plan: one open step with a check, attached to the marked stage
            ObjectNode enter = JSON.createObjectNode().put("action", "enter").put("name", "ready plan").put("stage", "1");
            enter.putArray("steps").addObject().put("title", "Compile the workspace").putObject("check").put("tool", "compile_workspace");
            ToolResponse entered = new CallerIdentity(chat, CallerIdentity.Origin.CLIENT_SUPPLIED)
                .speaking(() -> new PlanStepsTool(record).execute(enter));
            assertEquals(1, record.ledger().planCount(), "the chat's plan was not entered; plan_steps answered success=" + entered.isSuccess()
                + " error=" + entered.getError() + " data=" + entered.getData());

            // the person's command on the host channel
            server.receive(JsonRpcMessage.request(102, "_jawata/project/command",
                JSON.createObjectNode().put("name", "run").put("sessionId", chat)), Channel.HOST);

            long end = System.currentTimeMillis() + 5_000;
            while (brain.prompts.stream().noneMatch(p -> p.startsWith("[jawata] run: started")) && System.currentTimeMillis() < end) {
                Thread.sleep(25);
            }
            assertTrue(brain.prompts.stream().anyMatch(p -> p.startsWith("[jawata] run: started")),
                "no run started for the marked stage; the stand-in brain was given: " + brain.prompts);
        } finally {
            server.closed();
        }
    }
}
