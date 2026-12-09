package org.jawata.mcp.agent;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.jawata.mcp.engine.ToolCalls;
import org.jawata.mcp.execution.HireReport;
import org.jawata.mcp.execution.HireRegistry;
import org.jawata.mcp.execution.ToolGateRunner;
import org.jawata.mcp.learn.GatedStep;
import org.jawata.mcp.models.CallerIdentity;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.mcp.step.GateOutcome;
import org.jawata.mcp.tools.FilesTool;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * Q11b (row 28hb-165): the Agent Control card of a failed hire says 'check files did not answer' for a files search gate that found no match.
 * A search that answered with no match must read as found no match; a search that was refused (a folder that does not exist) and a
 * tool that answered with errors keep their words. Each case goes the real path: ToolGateRunner over the real FilesTool, then the gate
 * entry the hire answer carries, then HireWatch's card and HireReport's gate line.
 */
class HireGateNoMatchTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    /** The registry the gate runs over: the real files tool answers a files call. */
    private static ToolCalls realFiles() {
        return new ToolCalls() {
            @Override
            public ToolResponse callTool(String name, JsonNode arguments, CallerIdentity caller) {
                return new FilesTool().execute(arguments);
            }

            @Override
            public List<Map<String, Object>> getToolDefinitions() {
                return List.of();
            }
        };
    }

    /** A registry that answers every call with the given data. */
    private static ToolCalls answering(Map<String, Object> data) {
        return new ToolCalls() {
            @Override
            public ToolResponse callTool(String name, JsonNode arguments, CallerIdentity caller) {
                return ToolResponse.success(data);
            }

            @Override
            public List<Map<String, Object>> getToolDefinitions() {
                return List.of();
            }
        };
    }

    private static ObjectNode searchArguments(String folder) {
        return JSON.createObjectNode().put("action", "search").put("folder", folder).put("glob", "x.md")
            .put("pattern", "^RESULT X (closed|open)");
    }

    /** The gate entry as the hire answer carries it: tool, answered, errorCount and, when it did not answer, why. */
    private static ObjectNode entryOf(GateOutcome gate) {
        ObjectNode entry = JSON.createObjectNode().put("tool", gate.tool()).put("answered", gate.succeeded())
            .put("errorCount", gate.errorCount());
        if (gate.notAnsweredBecause() != null) {
            entry.put("notAnsweredBecause", gate.notAnsweredBecause());
        }
        if (gate.found() != null) {
            entry.put("found", gate.found());
        }
        entry.put("verdict", gate.verdict());
        return entry;
    }

    /** The card's ended text of a failed hire whose answer carries the given gate entry. */
    private static String cardEndedFor(ObjectNode gateEntry) throws Exception {
        ObjectNode answer = JSON.createObjectNode().put("cleanExit", "false").put("answer", "stopped");
        answer.putArray("gates").add(gateEntry);
        ObjectNode update = JSON.createObjectNode().put("sessionUpdate", "tool_call").put("toolCallId", "q11b-1").put("status", "pending")
            .put("title", "mcp__jawata-javata-dev__hire");
        update.putObject("rawInput").put("hirer", "chief-engineer").put("seat", "developer").put("brief", "measure the gate");
        update.put("status", "completed");
        update.put("rawOutput", JSON.writeValueAsString(answer));
        HireWatch watch = new HireWatch(() -> 1_000L);
        Optional<HireEntry> card = watch.observe(update);
        return card.flatMap(entry -> entry.ended()).orElse("(no ended text on the card)");
    }

    /** The Gate 1 line of HireReport for the given gate entry, from a hire that ended without a clean exit. */
    private static String reportLineFor(ObjectNode gateEntry) throws Exception {
        ObjectNode answer = JSON.createObjectNode().put("cleanExit", false).put("answer", "stopped")
            .put("stepsPassed", 0).put("stepsDeclared", 1);
        answer.putArray("gates").add(gateEntry);
        HireRegistry.Event event = new HireRegistry.Event("finished", "plan-1", "Dora", "developer", "brief", "plan-ce", answer);
        String report = HireReport.ofAll(List.of(event), List.of());
        return report.lines().filter(line -> line.startsWith("Gate 1:")).findFirst().orElse("(no Gate 1 line in the report)");
    }

    @Test
    @DisplayName("Q11b: a files search of an existing folder that matches nothing reads 'found no match' on the card and in the report")
    void aNoMatchSearchReadsFoundNoMatch(@TempDir Path folder) throws Exception {
        Files.writeString(folder.resolve("x.md"), "nothing of the kind here\n");
        GateOutcome gate = new ToolGateRunner(realFiles()).run(
            new GatedStep(0, "files", searchArguments(folder.toString()), null));
        ObjectNode entry = entryOf(gate);
        String card = cardEndedFor(entry);
        String line = reportLineFor(entry);
        assertAll(
            () -> assertTrue(card.contains("check files found no match"),
                "WANTED card 'check files found no match'. GATE ENTRY: " + entry + " | CARD ENDED: " + card + " | REPORT LINE: " + line),
            () -> assertTrue(line.equals("Gate 1: files: found no match"),
                "WANTED report 'Gate 1: files: found no match'. GATE ENTRY: " + entry + " | CARD ENDED: " + card + " | REPORT LINE: " + line));
    }

    @Test
    @DisplayName("Q11b: a files search of a folder that does not exist is refused, so the card and report say did not answer, as today")
    void aMissingFolderDoesNotAnswer(@TempDir Path folder) throws Exception {
        GateOutcome gate = new ToolGateRunner(realFiles()).run(
            new GatedStep(0, "files", searchArguments(folder.resolve("nope").toString()), null));
        ObjectNode entry = entryOf(gate);
        String card = cardEndedFor(entry);
        String line = reportLineFor(entry);
        assertAll(
            () -> assertTrue(card.contains("check files did not answer"),
                "WANTED card 'check files did not answer'. GATE ENTRY: " + entry + " | CARD ENDED: " + card + " | REPORT LINE: " + line),
            () -> assertTrue(line.startsWith("Gate 1: files: did not answer: it refused"),
                "WANTED report 'Gate 1: files: did not answer: it refused: ...'. GATE ENTRY: " + entry + " | CARD ENDED: " + card
                    + " | REPORT LINE: " + line));
    }

    @Test
    @DisplayName("Q11b (165): a search gate that answered, found no match and had no error reads 'passed' in the report")
    void aSearchThatFoundNothingAndHadNoErrorPasses() throws Exception {
        ObjectNode entry = JSON.createObjectNode().put("tool", "files").put("answered", true).put("errorCount", 0).put("found", 0);
        String line = reportLineFor(entry);
        assertTrue(line.equals("Gate 1: files: passed"), "WANTED 'Gate 1: files: passed'. GATE ENTRY: " + entry + " | REPORT LINE: " + line);
    }

    @Test
    @DisplayName("Q11b (165): a refused search gate says why on the card, after 'did not answer: ', and the report keeps its line")
    void aRefusedSearchGateGivesItsReasonOnTheCard() throws Exception {
        String reason = "it refused: FILE_NOT_FOUND — the folder does not exist";
        ObjectNode entry = JSON.createObjectNode().put("tool", "files").put("answered", false).put("errorCount", 0)
            .put("notAnsweredBecause", reason);
        String card = cardEndedFor(entry);
        String line = reportLineFor(entry);
        assertAll(
            () -> assertTrue(card.contains("check files did not answer: " + reason),
                "WANTED card 'check files did not answer: " + reason + "'. GATE ENTRY: " + entry + " | CARD ENDED: " + card),
            () -> assertTrue(line.startsWith("Gate 1: files: did not answer: " + reason),
                "WANTED report 'Gate 1: files: did not answer: " + reason + "'. GATE ENTRY: " + entry + " | REPORT LINE: " + line));
    }

    @Test
    @DisplayName("Q11b (165): a gate that did not answer and gave no reason reads exactly 'check <tool> did not answer' on the card")
    void aGateWithoutAReasonReadsDidNotAnswerAlone() throws Exception {
        ObjectNode entry = JSON.createObjectNode().put("tool", "files").put("answered", false).put("errorCount", 0);
        String card = cardEndedFor(entry);
        assertTrue(card.endsWith("check files did not answer"), "WANTED a card ending 'check files did not answer'. CARD ENDED: " + card);
    }

    @Test
    @DisplayName("K6 (Q5.2): a 'no references left' gate (expect matches 0) that finds 3 reads 'found 3, expected 0' on the card and in the report")
    void aNoneLeftGateThatFindsSomeReadsFoundNExpectedM() throws Exception {
        GateOutcome gate = new ToolGateRunner(answering(Map.of("totalMatches", 3))).run(
            new GatedStep(0, "files", searchArguments("/anywhere"), JSON.createObjectNode().put("matches", 0)));
        ObjectNode entry = entryOf(gate);
        String card = cardEndedFor(entry);
        String line = reportLineFor(entry);
        assertAll(
            () -> assertTrue(card.contains("check files found 3, expected 0"),
                "WANTED card 'check files found 3, expected 0'. GATE ENTRY: " + entry + " | CARD ENDED: " + card + " | REPORT LINE: " + line),
            () -> assertTrue(line.equals("Gate 1: files: found 3, expected 0"),
                "WANTED report 'Gate 1: files: found 3, expected 0'. GATE ENTRY: " + entry + " | CARD ENDED: " + card + " | REPORT LINE: " + line));
    }

    @Test
    @DisplayName("Q11b control: a compile gate that answered with two errors reads 'reported 2 error(s)' and 'failed: 2 error(s)', as today")
    void aCompileGateWithErrorsKeepsItsWords() throws Exception {
        GateOutcome gate = new ToolGateRunner(answering(Map.of("errorCount", 2))).run(
            new GatedStep(0, "compile_workspace", JSON.createObjectNode(), null));
        ObjectNode entry = entryOf(gate);
        String card = cardEndedFor(entry);
        String line = reportLineFor(entry);
        assertAll(
            () -> assertTrue(card.contains("check compile_workspace reported 2 error(s)"),
                "CONTROL card. GATE ENTRY: " + entry + " | CARD ENDED: " + card + " | REPORT LINE: " + line),
            () -> assertTrue(line.equals("Gate 1: compile_workspace: failed: 2 error(s)"),
                "CONTROL report. GATE ENTRY: " + entry + " | CARD ENDED: " + card + " | REPORT LINE: " + line));
    }
}
