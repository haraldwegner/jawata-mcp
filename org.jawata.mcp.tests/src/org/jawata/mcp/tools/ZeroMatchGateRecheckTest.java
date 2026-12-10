package org.jawata.mcp.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.jawata.mcp.execution.HireRegistry;
import org.jawata.mcp.execution.WrittenFiles;
import org.jawata.mcp.learn.GatedStep;
import org.jawata.mcp.learn.PlanLedger;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.mcp.step.PlanId;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * A zero-match files check, re-run by a git commit with recheck=true, in the two shapes its expected
 * count can take: as the step's own field, and inside the step's arguments object. The check is the
 * real FilesTool over a folder holding one line, alpha.
 */
class ZeroMatchGateRecheckTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @TempDir
    Path work;

    private Path repo;
    private Path searched;
    private PlanLedger ledger;

    private static String git(Path dir, String... command) throws IOException, InterruptedException {
        List<String> line = new ArrayList<>(List.of("git", "-C", dir.toString()));
        line.addAll(List.of(command));
        Process process = new ProcessBuilder(line).redirectErrorStream(true).start();
        String out = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertEquals(0, process.waitFor(), String.join(" ", line) + ": " + out);
        return out.strip();
    }

    @BeforeEach
    void arrangeRepository() throws Exception {
        repo = Files.createDirectories(work.resolve("repo"));
        git(repo, "init", "-q", "-b", "main");
        git(repo, "config", "user.name", "Person");
        git(repo, "config", "user.email", "person@example.invalid");
        git(repo, "config", "core.autocrlf", "false");
        Files.writeString(repo.resolve("a.txt"), "one\n");
        git(repo, "add", "a.txt");
        git(repo, "commit", "-q", "-m", "start");
        searched = Files.createDirectories(work.resolve("searched"));
        Files.writeString(searched.resolve("note.md"), "alpha\n");
        ledger = new PlanLedger();
    }

    /** The engine tools the recheck runs: the real files search, and a compile check that answers no errors. */
    private static ToolRegistry engineWithRealFiles() {
        ToolRegistry tools = new ToolRegistry();
        tools.register(new FilesTool());
        tools.register(new Answer("compile_workspace", Map.of("errorCount", 0)));
        return tools;
    }

    /** A tool that answers one fixed payload. */
    private record Answer(String name, Map<String, Object> payload) implements Tool {
        @Override
        public String getName() {
            return name;
        }

        @Override
        public String getDescription() {
            return "a stand-in for " + name;
        }

        @Override
        public Map<String, Object> getInputSchema() {
            return Map.of();
        }

        @Override
        public ToolResponse execute(JsonNode arguments) {
            return ToolResponse.success(payload);
        }
    }

    /** A hire whose one step is the given check, not passed, which reported the given files changed and wrote them. */
    private String hireWithOpenCheck(GatedStep step, String... files) {
        PlanId plan = ledger.open(List.of(step));
        ObjectNode answer = JSON.createObjectNode().put("plan", plan.toString()).put("cleanExit", true);
        var changed = answer.putArray("changedFiles");
        for (String file : files) {
            changed.add(file);
        }
        HireRegistry.shared().record("developer", "brief for " + plan, answer);
        WrittenFiles.shared().record(plan.toString(), java.util.Arrays.stream(files).map(file -> repo.resolve(file).toString()).toList());
        return plan.toString();
    }

    /** The search check's arguments over the one-line folder, with the given pattern. */
    private ObjectNode searchArguments(String pattern) {
        return JSON.createObjectNode()
            .put("action", "search")
            .put("folder", searched.toString())
            .put("glob", "note.md")
            .put("pattern", pattern);
    }

    /** The check with its expected count as the step's own field, beside its arguments. */
    private GatedStep fieldShape(String pattern) {
        JsonNode expect = JSON.createObjectNode().put("matches", 0);
        return new GatedStep(0, "files", searchArguments(pattern), expect);
    }

    /** The check with its expected count inside its arguments object, and no field beside them. */
    private GatedStep insideShape(String pattern) {
        ObjectNode arguments = searchArguments(pattern);
        arguments.set("expect", JSON.createObjectNode().put("matches", 0));
        return new GatedStep(0, "files", arguments, (JsonNode) null);
    }

    /** Writes a.txt, hires one open check, and commits the plan with recheck=true through the engine tools. */
    private ToolResponse commitWithRecheck(GatedStep step) throws Exception {
        Files.writeString(repo.resolve("a.txt"), "two\n");
        String plan = hireWithOpenCheck(step, "a.txt");
        GitTool git = new GitTool(ledger, () -> engineWithRealFiles());
        return git.execute(JSON.createObjectNode().put("action", "commit").put("folder", repo.toString())
            .put("planId", plan).put("message", "Step 1").put("recheck", true));
    }

    @Test
    @DisplayName("ZR-1: a field-shaped expect matches 0 over a check that finds nothing lets the recheck commit the plan")
    void zr1FieldShapeFindingNothingCommits() throws Exception {
        ToolResponse answer = commitWithRecheck(fieldShape("zzz"));

        assertTrue(answer.isSuccess(), String.valueOf(answer.getError()));
    }

    @Test
    @DisplayName("ZR-2: a field-shaped expect matches 0 over a check that finds one line refuses the recheck, naming Check 1, files with no expect in its arguments")
    void zr2FieldShapeFindingOneIsRefused() throws Exception {
        ToolResponse answer = commitWithRecheck(fieldShape("alpha"));

        assertFalse(answer.isSuccess(), "the recheck committed a plan whose check finds a line");
        String message = answer.getError().getMessage();
        assertTrue(message.contains("Check 1, files"), message);
        assertFalse(message.contains("\"expect\""), "the printed arguments carry an expect key: " + message);
    }

    @Test
    @DisplayName("ZR-3: an expect matches 0 inside the arguments of a check that finds nothing lets the recheck commit the plan")
    void zr3InsideShapeFindingNothingCommits() throws Exception {
        ToolResponse answer = commitWithRecheck(insideShape("zzz"));

        assertTrue(answer.isSuccess(), String.valueOf(answer.getError()));
    }

    @Test
    @DisplayName("ZR-4: an expect matches 0 inside the arguments of a check that finds one line refuses the recheck, naming Check 1, files with no expect in its arguments")
    void zr4InsideShapeFindingOneIsRefused() throws Exception {
        ToolResponse answer = commitWithRecheck(insideShape("alpha"));

        assertFalse(answer.isSuccess(), "the recheck committed a plan whose check finds a line");
        String message = answer.getError().getMessage();
        assertTrue(message.contains("Check 1, files"), message);
        assertFalse(message.contains("\"expect\""), "the printed arguments carry an expect key: " + message);
    }
}
