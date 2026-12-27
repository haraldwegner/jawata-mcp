package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import org.jawata.mcp.learn.ProjectRecord.DocumentStep;
import org.jawata.mcp.learn.ProjectRecord.Sprint;
import org.jawata.mcp.learn.ProjectSnapshot.RunBlock;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.mcp.tools.ProjectTool;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * The findings ledger in the snapshot: a sprint's {@code findings} is the count of data rows of its ledger file
 * {@code findings-<sprint>.tsv} and the file's absolute path; a stage's {@code findings} counts the rows homed in the
 * stage (the stage id is one whole token of the row's seventh column). A key is absent where there is no ledger file,
 * and a found sprint carries none.
 */
class ProjectSnapshotFindingsTest {

    private static final RunBlock NO_CHAT = new RunBlock(null, false, "team");
    private static final Instant SIGNED_AT = Instant.parse("2026-12-10T09:00:00Z");
    private static final ObjectMapper JSON = new ObjectMapper();

    @TempDir
    Path folder;

    private final ProjectRecord record = recordAt(SIGNED_AT);

    private static ProjectRecord recordAt(Instant now) {
        PlanLedger ledger = new PlanLedger();
        return new ProjectRecord(ledger, ledger.getPlanRecordFile(), Clock.fixed(now, ZoneOffset.UTC));
    }

    /** A sprint whose SPEC document is the file {@code <name>-spec.md} in the test folder, with a stage list given. */
    private Sprint sprintWithSpec(String name) throws IOException {
        Path spec = folder.resolve(name + "-spec.md");
        Files.writeString(spec, "# spec\n");
        Sprint sprint = record.addSprint(name);
        sprint.restoreStanding(sprint.standing(), new ProjectRecord.Documents(spec.toString(), "", "", "", ""), "");
        sprint.signOff(DocumentStep.SPEC, spec.toString(), "abc");
        return sprint;
    }

    /** Writes the ledger {@code findings-<name>.tsv} with a {@code #} line, the header, and the given homes, one row each. */
    private Path ledger(String name, String... homes) throws IOException {
        StringBuilder text = new StringBuilder("# findings\n");
        text.append("id\tseverity\tsummary\tstatus\towner\tsource\thome\n");
        int n = 0;
        for (String home : homes) {
            text.append("F").append(++n).append("\tmedium\tsome finding\topen\tdana\tround\t").append(home).append('\n');
        }
        Path file = folder.resolve("findings-" + name + ".tsv");
        Files.writeString(file, text.toString());
        return file;
    }

    private JsonNode sprintRow(String name) {
        JsonNode snapshot = ProjectSnapshot.of(record, NO_CHAT);
        for (JsonNode row : snapshot.path("sprints")) {
            if (row.path("name").asText().equals(name)) {
                return row;
            }
        }
        throw new AssertionError("no sprint row named " + name + " in " + snapshot.path("sprints"));
    }

    private static JsonNode stageRow(JsonNode sprintRow, String id) {
        for (JsonNode stage : sprintRow.path("stages")) {
            if (stage.path("id").asText().equals(id)) {
                return stage;
            }
        }
        throw new AssertionError("no stage " + id + " in " + sprintRow);
    }

    @Test
    void aLedgerFileCountsItsDataRowsAndCarriesItsAbsolutePath() throws IOException {
        sprintWithSpec("28a").addStage("1", "", "One", "from the plan", "", false, "");
        Path file = ledger("28a", "1", "1", "2", "", "1");

        JsonNode findings = sprintRow("28a").path("findings");

        assertEquals(5, findings.path("count").asInt(-1), "data rows, not the # line or the header");
        assertEquals(file.toAbsolutePath().toString(), findings.path("file").asText(), "the absolute path of the ledger");
    }

    @Test
    void aSprintWithNoLedgerFileHasNoFindingsKeyOnItselfOrOnItsStages() throws IOException {
        sprintWithSpec("28b").addStage("1", "", "One", "from the plan", "", false, "");

        JsonNode row = sprintRow("28b");
        assertFalse(row.has("findings"), "no findings key on the sprint");
        assertFalse(stageRow(row, "1").has("findings"), "no findings key on the stage");
    }

    @Test
    void aStageNamedByThreeRowsCountsThemAndAStageNamedByNoneHasNoKey() throws IOException {
        Sprint sprint = sprintWithSpec("28c");
        sprint.addStage("1", "", "One", "from the plan", "", false, "");
        sprint.addStage("2", "1", "Two", "from the plan", "", false, "");
        Path file = ledger("28c", "1", "1", "1");

        JsonNode row = sprintRow("28c");
        JsonNode one = stageRow(row, "1").path("findings");
        assertEquals(3, one.path("count").asInt(-1), "rows homed in stage 1");
        assertEquals(file.toAbsolutePath().toString(), one.path("file").asText(), "the same ledger file as the sprint's");
        assertFalse(stageRow(row, "2").has("findings"), "no row names stage 2");
    }

    @Test
    void homeTokensMatchOneWholeTokenOnly() throws IOException {
        Sprint sprint = sprintWithSpec("28d");
        sprint.addStage("2", "", "Two", "from the plan", "", false, "");
        sprint.addStage("2d", "2", "Two d", "from the plan", "", false, "");
        sprint.addStage("13", "2d", "Thirteen", "from the plan", "", false, "");
        sprint.addStage("2b_0", "13", "Underscore", "from the plan", "", false, "");
        ledger("28d", "28h-bugfixes 2d", "Stage 13 (folded at C13)", "2b_0");

        JsonNode row = sprintRow("28d");
        assertEquals(1, stageRow(row, "2d").path("findings").path("count").asInt(-1), "2d is a whole token of the first row");
        assertFalse(stageRow(row, "2").has("findings"), "2 is not a whole token of 28h-bugfixes 2d");
        assertEquals(1, stageRow(row, "13").path("findings").path("count").asInt(-1), "13 is a whole token of Stage 13 (folded at C13)");
        assertEquals(1, stageRow(row, "2b_0").path("findings").path("count").asInt(-1), "2b_0 matches the whole token 2b_0");
    }

    @Test
    void aSprintWithNoSpecFallsBackToItsPlanFolder() throws IOException {
        Path plan = folder.resolve("28e-plan.md");
        Files.writeString(plan, "# plan\n");
        Sprint sprint = record.addSprint("28e");
        sprint.setDocumentStep(ProjectRecord.DocumentStep.PLAN, plan.toString(), ProjectRecord.DocumentStepState.NOT_STARTED);
        sprint.addStage("1", "", "One", "from the plan", "", false, "");
        Path file = ledger("28e", "1");

        JsonNode row = sprintRow("28e");
        assertEquals(1, row.path("findings").path("count").asInt(-1), "the ledger in the plan's folder counts");
        assertEquals(file.toAbsolutePath().toString(), row.path("findings").path("file").asText(), "its absolute path");
    }

    @Test
    void aFoundSprintCarriesNoFindingsEvenWithItsLedgerPresent() throws IOException {
        Path plan = folder.resolve("28f-plan.md");
        Files.writeString(plan, "# plan\n");
        ledger("28f", "1");
        ObjectNode call = JSON.createObjectNode().put("action", "sprint_found").put("name", "28f");
        call.putObject("documents").put("plan", plan.toAbsolutePath().toString());
        ToolResponse answer = new ProjectTool(() -> null, null, record).execute(call);
        assertTrue(answer.isSuccess(), String.valueOf(answer.getError()));

        JsonNode row = null;
        for (JsonNode each : ProjectSnapshot.of(record, NO_CHAT).path("notInTheRecordYet").path("sprints")) {
            if (each.path("name").asText().equals("28f")) {
                row = each;
            }
        }
        assertTrue(row != null, "the found sprint 28f is listed under notInTheRecordYet.sprints[]");
        assertFalse(row.has("findings"), "a found sprint carries no findings key");
    }

    @Test
    void aSpecTextThatIsNoPathIsSkippedAndThePlanFolderCounts() throws IOException {
        Path plan = folder.resolve("28g-plan.md");
        Files.writeString(plan, "# plan\n");
        ledger("28g", "1", "1");
        Sprint sprint = record.addSprint("28g");
        sprint.setDocumentStep(DocumentStep.SPEC, "bad\u0000spec.md", ProjectRecord.DocumentStepState.NOT_STARTED);
        sprint.setDocumentStep(DocumentStep.PLAN, plan.toString(), ProjectRecord.DocumentStepState.NOT_STARTED);
        sprint.addStage("1", "", "One", "from the plan", "", false, "");

        assertEquals(2, sprintRow("28g").path("findings").path("count").asInt(-1), "the invalid SPEC text is skipped and the ledger in the plan's folder counts");
    }
}
