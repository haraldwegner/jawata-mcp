package org.jawata.mcp.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

import org.jawata.core.host.HostCommand;
import org.jawata.core.host.HostProcessOutcome;
import org.jawata.core.host.HostProcesses;
import org.jawata.mcp.execution.HireRegistry;
import org.jawata.mcp.execution.WrittenFiles;
import org.jawata.mcp.learn.GatedStep;
import org.jawata.mcp.learn.PlanLedger;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.mcp.step.GateOutcome;
import org.jawata.mcp.step.PlanId;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * 28hb-75 (P4): two hires, each with its own plan, whose Java files use each other. Each plan is committed by its own plan id, one after
 * the other. Plan A's file uses a member whose change sits uncommitted in plan B's file, and the other way round, so each commit must be
 * refused DEPENDS_ON_UNCOMMITTED and leave HEAD where it was. The fake engine is the one of GitToolMutualPlansCommitTest.
 */
class GitToolTwoPlansEachCommittedByItsOwnIdTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    /** B's outline: class B with member helper on line 1, the line the test changes. */
    private static final String OUTLINE_OF_B = "{\"symbols\":[{\"name\":\"B\",\"line\":0,\"endLine\":2,\"nameRange\":{\"line\":0,\"column\":6},"
        + "\"children\":[{\"name\":\"helper\",\"line\":1,\"endLine\":1,\"nameRange\":{\"line\":1,\"column\":6}}]}]}";

    /** A's outline: class A with member use on line 0, the file the hire's use sits in. */
    private static final String OUTLINE_OF_A = "{\"symbols\":[{\"name\":\"A\",\"line\":0,\"endLine\":0,\"nameRange\":{\"line\":0,\"column\":6},"
        + "\"children\":[{\"name\":\"use\",\"line\":0,\"endLine\":0,\"nameRange\":{\"line\":0,\"column\":6}}]}]}";

    @TempDir
    Path work;

    private Path repo;
    private PlanLedger ledger;

    @BeforeEach
    void aRepositoryWithOneCommit() throws Exception {
        repo = Files.createDirectories(work.resolve("repo"));
        for (List<String> step : List.of(List.of("init", "-q", "-b", "main"), List.of("config", "user.name", "Person"),
            List.of("config", "user.email", "person@example.invalid"), List.of("config", "core.autocrlf", "false"))) {
            gitIn(step.toArray(String[]::new));
        }
        Files.writeString(repo.resolve("a.txt"), "one\n");
        gitIn("add", "a.txt");
        gitIn("commit", "-q", "-m", "start");
        ledger = new PlanLedger();
    }

    private String gitIn(String... command) {
        List<String> line = new ArrayList<>(List.of("git", "-C", repo.toString()));
        line.addAll(List.of(command));
        HostProcessOutcome ran;
        try {
            ran = HostProcesses.system().run(HostCommand.of(line).in(repo).waitingAtMost(Duration.ofSeconds(60)));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
        assertTrue(ran.succeeded(), String.join(" ", line) + ": " + ran.output());
        return ran.output().strip();
    }

    private static ToolResponse answer(String json) {
        try {
            return ToolResponse.success(JSON.readValue(json, java.util.Map.class));
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    /** A tool that answers from the call's arguments, standing in for one engine tool. */
    private record Answering(String name, Function<JsonNode, ToolResponse> answer) implements Tool {
        @Override public String getName() {
            return name;
        }
        @Override public String getDescription() {
            return "a stand-in for " + name;
        }
        @Override public java.util.Map<String, Object> getInputSchema() {
            return java.util.Map.of();
        }
        @Override public ToolResponse execute(JsonNode arguments) {
            return answer.apply(arguments);
        }
    }

    /** The engine of the mutual pair: each file's outline is its own, B's member is named by A's file and A's name by B's file. */
    private static ToolRegistry mutualEngine() {
        ToolRegistry tools = new ToolRegistry();
        tools.register(new Answering("compile_workspace", arguments -> ToolResponse.success(java.util.Map.of("errorCount", 0))));
        tools.register(new Answering("inspect", arguments -> answer(
            arguments.path("filePath").asText().endsWith("B.java") ? OUTLINE_OF_B : OUTLINE_OF_A)));
        tools.register(new Answering("find_references", arguments -> answer(
            arguments.path("filePath").asText().endsWith("B.java") ? "{\"references\":[{\"filePath\":\"src/A.java\",\"line\":0}]}"
                : "{\"references\":[{\"filePath\":\"src/B.java\",\"line\":1}]}")));
        return tools;
    }

    /** The two files: B committed, then B changed in its member and A written beside it, uncommitted. */
    private void writeTheMutualPair() throws IOException {
        Files.createDirectories(repo.resolve("src"));
        Files.writeString(repo.resolve("src/B.java"), "class B {\n  int helper() { return 1; }\n}\n");
        gitIn("add", "src/B.java");
        gitIn("commit", "-q", "-m", "B");
        Files.writeString(repo.resolve("src/B.java"), "class B {\n  int helper() { return 2; }\n}\n");
        Files.writeString(repo.resolve("src/A.java"), "class A { int x = new B().helper(); }\n");
    }

    /** A hire whose plan has one passed step and whose recorded answer names one file as changed and written by it. */
    private String hireThatChanged(String file) {
        PlanId plan = ledger.open(List.of(new GatedStep(0, "compile_workspace", JSON.createObjectNode())));
        ledger.advanceIfGatePassed(plan, new GateOutcome("compile_workspace", JSON.createObjectNode(), 0, true));
        ObjectNode answer = JSON.createObjectNode().put("plan", plan.toString()).put("cleanExit", true);
        answer.putArray("changedFiles").add(file);
        HireRegistry.shared().record("developer", "brief for " + plan, answer);
        WrittenFiles.shared().record(plan.toString(), List.of(repo.resolve(file).toString()));
        return plan.toString();
    }

    /** The commit of one plan by its own plan id, against the given engine. */
    private ToolResponse commitByOwnId(String plan, ToolRegistry engine) {
        GitTool tool = new GitTool(ledger, () -> engine);
        return tool.execute(JSON.createObjectNode().put("action", "commit").put("folder", repo.toString())
            .put("planId", plan).put("message", "the step of " + plan));
    }

    @Test
    @DisplayName("28hb-75: the commit of plan A by its own id is refused DEPENDS_ON_UNCOMMITTED, naming plan B's file, and no commit is made")
    void aCommitOfPlanAByItsOwnIdIsRefusedWhileBIsUncommitted() throws Exception {
        writeTheMutualPair();
        String planA = hireThatChanged("src/A.java");
        String planB = hireThatChanged("src/B.java");

        ToolResponse refused = commitByOwnId(planA, mutualEngine());

        assertFalse(refused.isSuccess(), "plan A's file was committed while it uses B's uncommitted change");
        assertEquals("DEPENDS_ON_UNCOMMITTED", refused.getError().getCode());
        assertTrue(refused.getError().getMessage().contains("src/B.java") && refused.getError().getMessage().contains("helper"),
            refused.getError().getMessage());
        assertEquals("B", gitIn("log", "-1", "--format=%s"), "a commit was made");
    }

    @Test
    @DisplayName("28hb-75: the commit of plan B by its own id is refused DEPENDS_ON_UNCOMMITTED, naming plan A's file, and no commit is made")
    void aCommitOfPlanBByItsOwnIdIsRefusedWhileAIsUncommitted() throws Exception {
        writeTheMutualPair();
        String planA = hireThatChanged("src/A.java");
        String planB = hireThatChanged("src/B.java");

        ToolResponse refused = commitByOwnId(planB, mutualEngine());

        assertFalse(refused.isSuccess(), "plan B's file was committed while it uses A's uncommitted change");
        assertEquals("DEPENDS_ON_UNCOMMITTED", refused.getError().getCode());
        assertTrue(refused.getError().getMessage().contains("src/A.java"), refused.getError().getMessage());
        assertEquals("B", gitIn("log", "-1", "--format=%s"), "a commit was made");
    }
}
