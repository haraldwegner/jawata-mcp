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

/**
 * M2 (ledger 28hb-75): a running pm has two hires under it whose Java files use each other. The pm's own commit takes both hires' files in
 * one commit, so neither file is outside the commit and the check of CommitCompiles#refusal does not fire. The control commits only one of
 * the two files while the other stays in the tree, and that one must be refused DEPENDS_ON_UNCOMMITTED. The fake engine answers each file's
 * reference search with the other file, so each file uses a member changed in the other.
 */
class GitToolMutualPlansCommitTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    /** Planted break switch: false makes the fake's reference search answer no references at all. */
    private static final boolean REFERENCES_ANSWERED = true;

    /** B's outline: class B with member helper on line 1, the line the test changes. */
    private static final String OUTLINE_OF_B = "{\"symbols\":[{\"name\":\"B\",\"line\":0,\"endLine\":2,\"nameRange\":{\"line\":0,\"column\":6},"
        + "\"children\":[{\"name\":\"helper\",\"line\":1,\"endLine\":1,\"nameRange\":{\"line\":1,\"column\":6}}]}]}";

    /** A's outline: class A with member use on line 0, the file the hires' use sits in. */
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

    /** A running pm: a plan of one passed step and no answer recorded for it, as in GitToolPmCommitTest. */
    private String runningPm() {
        PlanId plan = ledger.open(List.of(new GatedStep(0, "compile_workspace", JSON.createObjectNode())));
        ledger.advanceIfGatePassed(plan, new GateOutcome("compile_workspace", JSON.createObjectNode(), 0, true));
        return plan.toString();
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

    /**
     * The engine of the mutual pair: each file's outline is its own, and the reference search of B's member names A's file, and the
     * reference search of A's name B's file, so each file uses the other.
     */
    private static ToolRegistry mutualEngine() {
        ToolRegistry tools = new ToolRegistry();
        tools.register(new Answering("compile_workspace", arguments -> ToolResponse.success(java.util.Map.of("errorCount", 0))));
        tools.register(new Answering("inspect", arguments -> answer(
            arguments.path("filePath").asText().endsWith("B.java") ? OUTLINE_OF_B : OUTLINE_OF_A)));
        tools.register(new Answering("find_references", arguments -> answer(!REFERENCES_ANSWERED ? "{\"references\":[]}"
            : arguments.path("filePath").asText().endsWith("B.java") ? "{\"references\":[{\"filePath\":\"src/A.java\",\"line\":0}]}"
            : "{\"references\":[{\"filePath\":\"src/B.java\",\"line\":1}]}")));
        return tools;
    }

    private void writeTheMutualPair() throws IOException {
        Files.createDirectories(repo.resolve("src"));
        Files.writeString(repo.resolve("src/B.java"), "class B {\n  int helper() { return 1; }\n}\n");
        gitIn("add", "src/B.java");
        gitIn("commit", "-q", "-m", "B");
        Files.writeString(repo.resolve("src/B.java"), "class B {\n  int helper() { return 2; }\n}\n");
        Files.writeString(repo.resolve("src/A.java"), "class A { int x = new B().helper(); }\n");
    }

    @Test
    @DisplayName("M2 (a): the pm's own commit of two hires' mutually dependent Java files succeeds as one commit holding both files")
    void aMutuallyDependentPairCommitsAsOneCommit() throws Exception {
        String pm = runningPm();
        String hireA = "plan-m2-a-" + System.nanoTime();
        String hireB = "plan-m2-b-" + System.nanoTime();
        HireRegistry.shared().startedBy(hireA, pm);
        HireRegistry.shared().startedBy(hireB, pm);
        writeTheMutualPair();
        WrittenFiles.shared().record(hireA, List.of(repo.resolve("src/A.java").toString()));
        WrittenFiles.shared().record(hireB, List.of(repo.resolve("src/B.java").toString()));

        GitTool tool = new GitTool(ledger, () -> mutualEngine());
        ToolResponse answer = tool.execute(JSON.createObjectNode().put("action", "commit").put("folder", repo.toString())
            .put("planId", pm).put("message", "the pm's note"));

        assertTrue(answer.isSuccess(), String.valueOf(answer.getError()));
        assertEquals("src/A.java\nsrc/B.java", gitIn("show", "--name-only", "--format=", "HEAD"), "the commit did not hold both files");
    }

    @Test
    @DisplayName("M2 (b) CONTROL: a commit of only one of the mutual pair is refused DEPENDS_ON_UNCOMMITTED, naming the file left out")
    void aFileUsingTheOtherUncommittedChangeIsRefusedAlone() throws Exception {
        String pm = runningPm();
        String hireA = "plan-m2-a-" + System.nanoTime();
        String otherLead = "plan-m2-other-lead-" + System.nanoTime();
        HireRegistry.shared().startedBy(hireA, pm);
        HireRegistry.shared().startedBy(otherLead, "plan-m2-another-lead-" + System.nanoTime());
        writeTheMutualPair();
        WrittenFiles.shared().record(hireA, List.of(repo.resolve("src/A.java").toString()));
        WrittenFiles.shared().record(otherLead, List.of(repo.resolve("src/B.java").toString()));

        GitTool tool = new GitTool(ledger, () -> mutualEngine());
        ToolResponse refused = tool.execute(JSON.createObjectNode().put("action", "commit").put("folder", repo.toString())
            .put("planId", pm).put("message", "the pm's note"));

        assertFalse(refused.isSuccess(), "a file that uses an uncommitted change was committed");
        assertEquals("DEPENDS_ON_UNCOMMITTED", refused.getError().getCode());
        assertTrue(refused.getError().getMessage().contains("src/B.java") && refused.getError().getMessage().contains("helper"),
            refused.getError().getMessage());
        assertEquals("B", gitIn("log", "-1", "--format=%s"), "a commit was made");
    }
}
