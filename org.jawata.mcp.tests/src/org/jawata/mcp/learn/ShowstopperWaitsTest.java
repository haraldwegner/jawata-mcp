package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.jawata.mcp.agent.Channel;
import org.jawata.mcp.learn.ProjectRecord.Answer;
import org.jawata.mcp.learn.ProjectRecord.ChoiceAsked;
import org.jawata.mcp.learn.ProjectRecord.DocumentStep;
import org.jawata.mcp.learn.ProjectRecord.DocumentStepState;
import org.jawata.mcp.learn.ProjectRecord.ShowstopperRequest;
import org.jawata.mcp.learn.ProjectRecord.Sprint;
import org.jawata.mcp.learn.ProjectRecord.Wait;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * 28i R1.1 C2c H3: an open showstopper waits for him. The sprint holds it among its waits, the snapshot draws it as a {@code waitingForYou} row of
 * kind showstopper, and the run stops at its stage with "waits for your decision"; a lapsed showstopper (its lock opened later) and a closed sprint
 * give none.
 */
class ShowstopperWaitsTest {

    private static final Instant NOW = Instant.parse("2026-12-20T10:00:00Z");
    private static final String REQUIREMENT = "decide whether the spec goes on";

    @TempDir
    Path folder;

    private ProjectRecord record;
    private Path watch;
    private Clock clock;

    @BeforeEach
    void aRecordKeptInAFileWithAFixedClock() throws IOException {
        PlanLedger ledger = new PlanLedger();
        clock = Clock.fixed(NOW, ZoneOffset.UTC);
        record = new ProjectRecord(ledger, ledger.getPlanRecordFile(), clock);
        ledger.getPlanRecordFile().keepRecord(record, folder.resolve("project-control.json"));
        watch = Files.writeString(folder.resolve("watch.txt"), "the lines the rounds changed");
    }

    /** Sprint {@code name} with a brainstorm, a spec and a plan document, and stages S1 (checkpoint C1, gets a release), S2 (C2) and S3 (none). */
    private Sprint sprintNamed(String name) throws IOException {
        Path home = Files.createDirectories(folder.resolve(name));
        Sprint sprint = record.addSprint(name);
        for (DocumentStep phase : new DocumentStep[] {DocumentStep.BRAINSTORM, DocumentStep.SPEC, DocumentStep.PLAN}) {
            Path document = home.resolve(phase.name().toLowerCase() + ".md");
            Files.writeString(document, "the " + phase + " of " + name);
            sprint.setDocumentStep(phase, document.toString(), DocumentStepState.NOT_STARTED);
        }
        sprint.addStage("S1", "", "first", "from the plan", "C1", true, "advised");
        sprint.addStage("S2", "S1", "second", "from the plan", "C2", false, "");
        sprint.addStage("S3", "S2", "third", "from the plan", "", false, "");
        return sprint;
    }

    private static List<ChoiceAsked> twoChoices() {
        return List.of(new ChoiceAsked("Fix it", "the pm orders the fix", "ORDER"), new ChoiceAsked("Go on", "override the step", "OVERRIDE"));
    }

    /** Refuses the gate {@code times} times and raises a showstopper on it; the raise must be applied. */
    private void raised(Sprint sprint, String gate, String checkpoint, String phase, int times, String requirement, boolean noErrorFound) {
        Audit.Gate parsed = Audit.Gate.valueOf(gate);
        String stored = "SPEC_PLAN".equals(gate) && !phase.isEmpty() ? "phase:" + phase : checkpoint;
        ShowstopperFixtures.refused(sprint, parsed, stored, times);
        Answer answer = record.raiseShowstopper(Channel.BRAIN,
            new ShowstopperRequest(sprint.name(), gate, checkpoint, phase, requirement, watch.toString(), noErrorFound, twoChoices()));
        assertTrue(answer.applied(), answer.reason());
    }

    private List<JsonNode> showstopperRows() {
        List<JsonNode> rows = new ArrayList<>();
        for (JsonNode row : ProjectSnapshot.of(record).path("waitingForYou")) {
            if ("showstopper".equals(row.path("kind").asText())) {
                rows.add(row);
            }
        }
        return rows;
    }

    private Optional<String> whyTheRunStops() {
        return record.whyTheRunStops(new Run(clock));
    }

    @Test
    @DisplayName("a refused spec with a showstopper gives one showstopper row: stage null, documentStep SPEC, the step, the rounds, the words and the choices as raised")
    void aSpecShowstopperGivesItsRow() throws IOException {
        Sprint sprint = sprintNamed("28p");
        raised(sprint, "RAW_SPEC", "", "", 2, REQUIREMENT, false);

        List<JsonNode> rows = showstopperRows();
        JsonNode row = rows.get(0);
        assertAll(
            () -> assertEquals(1, rows.size()),
            () -> assertEquals("28p", row.path("sprint").asText()),
            () -> assertEquals("x1", row.path("id").asText()),
            () -> assertTrue(row.path("stage").isNull()),
            () -> assertEquals("SPEC", row.path("documentStep").asText()),
            () -> assertEquals("RAW_SPEC", row.path("step").path("gate").asText()),
            () -> assertEquals("", row.path("step").path("checkpoint").asText()),
            () -> assertTrue(row.path("step").path("phase").isNull()),
            () -> assertEquals(2, row.path("rounds").asInt()),
            () -> assertEquals(watch.toString(), row.path("watch").asText()),
            () -> assertEquals(REQUIREMENT, row.path("requirement").asText()),
            () -> assertEquals(false, row.path("noErrorFound").asBoolean(true)),
            () -> assertEquals(REQUIREMENT, row.path("said").asText()),
            () -> assertEquals(2, row.path("choices").size()),
            () -> assertEquals(0, row.path("choices").get(0).path("index").asInt(-1)),
            () -> assertEquals("Fix it", row.path("choices").get(0).path("label").asText()),
            () -> assertEquals("the pm orders the fix", row.path("choices").get(0).path("means").asText()),
            () -> assertEquals("ORDER", row.path("choices").get(0).path("kind").asText()),
            () -> assertEquals(1, row.path("choices").get(1).path("index").asInt(-1)),
            () -> assertEquals("Go on", row.path("choices").get(1).path("label").asText()),
            () -> assertEquals("OVERRIDE", row.path("choices").get(1).path("kind").asText()));
    }

    @Test
    @DisplayName("with noErrorFound the first choice is the engine's Analyse (ORDER), the caller's choices follow with the next indexes, and said is that no error was found")
    void noErrorFoundPutsAnalyseFirst() throws IOException {
        Sprint sprint = sprintNamed("28p");
        raised(sprint, "RAW_SPEC", "", "", 2, REQUIREMENT, true);

        JsonNode row = showstopperRows().get(0);
        assertAll(
            () -> assertTrue(row.path("noErrorFound").asBoolean()),
            () -> assertEquals("no error found that explains the refusal", row.path("said").asText()),
            () -> assertEquals(3, row.path("choices").size()),
            () -> assertEquals("Analyse", row.path("choices").get(0).path("label").asText()),
            () -> assertEquals("ORDER", row.path("choices").get(0).path("kind").asText()),
            () -> assertEquals(0, row.path("choices").get(0).path("index").asInt(-1)),
            () -> assertEquals("Fix it", row.path("choices").get(1).path("label").asText()),
            () -> assertEquals(1, row.path("choices").get(1).path("index").asInt(-1)),
            () -> assertEquals("Go on", row.path("choices").get(2).path("label").asText()),
            () -> assertEquals(2, row.path("choices").get(2).path("index").asInt(-1)));
    }

    @Test
    @DisplayName("a checkpoint showstopper gives a row with the stage and the checkpoint and no documentStep, and the run stops at its stage: <sprint> <stage> waits for your decision: <requirement>")
    void aCheckpointShowstopperStopsTheRunAtItsStage() throws IOException {
        Sprint sprint = sprintNamed("28p");
        sprint.mark(Channel.HOST, "S1");
        raised(sprint, "CHECKPOINT", "C1", "", 1, "decide the checkpoint", false);

        JsonNode row = showstopperRows().get(0);
        assertAll(
            () -> assertEquals("S1", row.path("stage").asText()),
            () -> assertTrue(row.path("documentStep").isNull()),
            () -> assertEquals("CHECKPOINT", row.path("step").path("gate").asText()),
            () -> assertEquals("C1", row.path("step").path("checkpoint").asText()),
            () -> assertEquals(Optional.of("28p S1 waits for your decision: decide the checkpoint"), whyTheRunStops()));
    }

    @Test
    @DisplayName("a showstopper on the spec at a marked stage makes the run say: <sprint> spec waits for your decision: <requirement>, and not that the spec is in its audit")
    void aSpecShowstopperStopsTheRun() throws IOException {
        Sprint sprint = sprintNamed("28p");
        sprint.mark(Channel.HOST, "S1");
        raised(sprint, "RAW_SPEC", "", "", 1, "spec question", false);

        assertEquals(Optional.of("28p spec waits for your decision: spec question"), whyTheRunStops());
    }

    @Test
    @DisplayName("a showstopper on the plan at a marked stage makes the run say: <sprint> plan waits for your decision: <requirement>; its row is of documentStep PLAN")
    void aPlanShowstopperStopsTheRun() throws IOException {
        Sprint sprint = sprintNamed("28p");
        sprint.mark(Channel.HOST, "S1");
        raised(sprint, "SPEC_PLAN", "", "", 1, "plan question", false);

        assertAll(
            () -> assertEquals(Optional.of("28p plan waits for your decision: plan question"), whyTheRunStops()),
            () -> assertEquals("PLAN", showstopperRows().get(0).path("documentStep").asText()),
            () -> assertTrue(showstopperRows().get(0).path("step").path("phase").isNull()));
    }

    @Test
    @DisplayName("a showstopper on the plan of a phase makes the run say: <sprint> plan of phase <phase> waits for your decision: <requirement>; its row carries the phase")
    void aPhasePlanShowstopperStopsTheRun() throws IOException {
        Sprint sprint = sprintNamed("28p");
        sprint.mark(Channel.HOST, "S1");
        Path phasePlan = Files.writeString(folder.resolve("28p").resolve("plan-2e.md"), "the plan of 2e");
        assertTrue(sprint.addPhase("2e", phasePlan.toString()));
        raised(sprint, "SPEC_PLAN", "", "2e", 1, "phase question", false);

        JsonNode row = showstopperRows().get(0);
        assertAll(
            () -> assertEquals(Optional.of("28p plan of phase 2e waits for your decision: phase question"), whyTheRunStops()),
            () -> assertEquals("2e", row.path("step").path("phase").asText()),
            () -> assertEquals("SPEC_PLAN", row.path("step").path("gate").asText()),
            () -> assertEquals("PLAN", row.path("documentStep").asText()));
    }

    @Test
    @DisplayName("the sprint's waits hold the showstopper's wait, and waitsForHim is empty when only a showstopper waits: no signOff or approvePlan row for it")
    void onlyAShowstopperWaits() throws IOException {
        Sprint sprint = sprintNamed("28c");
        raised(sprint, "RAW_SPEC", "", "", 1, "only me", false);

        long documentRows = 0;
        for (JsonNode row : ProjectSnapshot.of(record).path("waitingForYou")) {
            String kind = row.path("kind").asText();
            documentRows += kind.equals("signOff") || kind.equals("approvePlan") ? 1 : 0;
        }
        long shown = documentRows;
        assertAll(
            () -> assertEquals(List.of(Wait.Kind.SHOWSTOPPER), sprint.waits().stream().map(Wait::kind).toList()),
            () -> assertEquals("28c spec waits for your decision: only me", sprint.waits().get(0).sentence()),
            () -> assertEquals(Optional.empty(), sprint.waitsForHim()),
            () -> assertEquals(0L, shown));
    }

    @Test
    @DisplayName("the sprint's waits hold the showstopper's wait after the document wait; waitsForHim reads the document wait only")
    void theShowstopperComesAfterTheDocumentWait() throws IOException {
        Sprint sprint = sprintNamed("28d");
        AuditFixtures.signOffRawSpec(sprint);
        raised(sprint, "SPEC_PLAN", "", "", 2, "the plan question", false);

        assertAll(
            () -> assertEquals(List.of(Wait.Kind.SIGN_OFF, Wait.Kind.SHOWSTOPPER), sprint.waits().stream().map(Wait::kind).toList()),
            () -> assertEquals("28d plan waits for your decision: the plan question", sprint.waits().get(1).sentence()),
            () -> assertEquals(Optional.of("the spec of 28d waits for your sign-off"), sprint.waitsForHim()));
    }

    @Test
    @DisplayName("a lapsed showstopper, whose lock opened by a signing audit, gives no row, is not open, and the run no longer says it waits for his decision")
    void aLapsedShowstopperGivesNothing() throws IOException {
        Sprint sprint = sprintNamed("28p");
        sprint.mark(Channel.HOST, "S1");
        raised(sprint, "RAW_SPEC", "", "", 2, REQUIREMENT, false);
        assertEquals(1, sprint.openShowstoppers().size());

        AuditFixtures.signOffRawSpec(sprint);

        assertAll(
            () -> assertEquals(0, showstopperRows().size()),
            () -> assertEquals(List.of(), sprint.openShowstoppers()),
            () -> assertEquals(1, sprint.showstoppers().size()),
            () -> assertTrue(whyTheRunStops().map(why -> !why.contains("waits for your decision")).orElse(true), "the run says: " + whyTheRunStops()));
    }

    @Test
    @DisplayName("a closed sprint gives no showstopper row and no open showstopper")
    void aClosedSprintGivesNone() throws IOException {
        Sprint sprint = sprintNamed("28p");
        raised(sprint, "RAW_SPEC", "", "", 2, REQUIREMENT, false);
        assertEquals(1, showstopperRows().size());

        sprint.restoreStanding(Sprint.Standing.CLOSED, sprint.documents(), sprint.cutFrom());

        assertAll(
            () -> assertEquals(0, showstopperRows().size()),
            () -> assertEquals(List.of(), sprint.openShowstoppers()));
    }

    @Test
    @DisplayName("two open showstoppers, on the spec and on a checkpoint, give two rows in the order held: x1 then x2")
    void twoOpenShowstoppersGiveTwoRows() throws IOException {
        Sprint sprint = sprintNamed("28p");
        raised(sprint, "RAW_SPEC", "", "", 1, "first", false);
        raised(sprint, "CHECKPOINT", "C2", "", 1, "second", false);

        List<JsonNode> rows = showstopperRows();
        assertAll(
            () -> assertEquals(2, rows.size()),
            () -> assertEquals("x1", rows.get(0).path("id").asText()),
            () -> assertEquals("SPEC", rows.get(0).path("documentStep").asText()),
            () -> assertEquals("x2", rows.get(1).path("id").asText()),
            () -> assertEquals("S2", rows.get(1).path("stage").asText()));
    }
}
