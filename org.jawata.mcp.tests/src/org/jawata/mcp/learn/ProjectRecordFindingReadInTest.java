package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import org.jawata.mcp.agent.Channel;
import org.jawata.mcp.learn.ProjectRecord.Answer;
import org.jawata.mcp.learn.ProjectRecord.Sprint;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/** 28i S2 2.3: his command finding_read_in reads a findings ledger into a sprint, once; the read-in's findings are never waiting to be seen live. */
class ProjectRecordFindingReadInTest {

    private static final Instant NOW = Instant.parse("2026-12-22T10:00:00Z");

    /** Eight tab-separated columns: id, raised at, source, state, reason, closed by test, home, finding. */
    private static final String THREE_ROWS = String.join("\n",
        "id\traisedAt\tsource\tstate\treason\tclosed_by_test\thome\tfinding",
        "L1\t2026-12-01\tauditor\topen\t\t\thome A\tthe button does nothing",
        "L2\t2026-12-02\ttester\tdone\tfixed in 4.6.1\tButtonTest\thome B\tthe label is wrong",
        "L3\t2026-12-03\t\tclosed\t\t\thome A\tthe page is slow",
        "");

    private static final String STAGES = "home A\tS1\nhome B\tS2\n";

    @TempDir
    Path folder;

    private ProjectRecord record;
    private Sprint sprint;

    @BeforeEach
    void aRecordWithASprintOfTwoStages() throws IOException {
        record = kept(folder.resolve("project-control.json"));
        sprint = record.addSprint("28i");
        sprint.addStage("S1", "", "first", "from the plan", "C1", false, "");
        sprint.addStage("S2", "S1", "second", "from the plan", "C2", false, "");
    }

    private static ProjectRecord kept(Path file) {
        PlanLedger ledger = new PlanLedger();
        ProjectRecord made = new ProjectRecord(ledger, ledger.getPlanRecordFile(), Clock.fixed(NOW, ZoneOffset.UTC));
        ledger.getPlanRecordFile().keepRecord(made, file);
        return made;
    }

    private LedgerReadIn.Result read(String ledgerText, Sprint of) {
        return LedgerReadIn.read(ledgerText, LedgerReadIn.stagesFrom(STAGES), stage -> of.stage(stage).isPresent());
    }

    private Path written(String name, String text) throws IOException {
        return Files.writeString(folder.resolve(name), text, StandardCharsets.UTF_8);
    }

    private ObjectNode arguments(String ledger, String stages) {
        return PlanLedger.JSON.createObjectNode().put("sprint", "28i").put("ledger", ledger).put("stages", stages);
    }

    private static List<String> states(Sprint of) {
        return of.findings().stream().map(finding -> finding.state().name()).toList();
    }

    @Test
    @DisplayName("a read of one open, one done and one closed row from HOST imports f1, f2, f3 in file order with their states, homes, kind ledger and one imported history row with the words")
    void threeRowsAreImported() {
        Answer answer = record.readInFindings(Channel.HOST, "28i", read(THREE_ROWS, sprint));

        List<SprintFinding> findings = sprint.findings();
        assertAll(
            () -> assertTrue(answer.applied(), answer.reason()),
            () -> assertEquals(List.of("f1", "f2", "f3"), findings.stream().map(SprintFinding::id).toList()),
            () -> assertEquals(List.of("OPEN", "SEEN_LIVE", "SEEN_LIVE"), states(sprint)),
            () -> assertEquals(List.of("S1", "S2", "S1"), findings.stream().map(SprintFinding::home).toList()),
            () -> assertEquals(List.of("auditor", "tester", "ledger"), findings.stream().map(SprintFinding::sourceSeat).toList()),
            () -> assertEquals(List.of("ledger", "ledger", "ledger"), findings.stream().map(SprintFinding::sourceKind).toList()),
            () -> assertEquals("the button does nothing", findings.get(0).text()),
            () -> assertEquals(NOW, findings.get(0).enteredAt()),
            () -> assertEquals(1, findings.get(0).history().size()),
            () -> assertEquals(new SprintFinding.Row(NOW, "HOST", "imported", "ledger row L1, open: imported"), findings.get(0).history().get(0)),
            () -> assertEquals(1, findings.get(1).history().size()),
            () -> assertEquals(new SprintFinding.Row(NOW, "HOST", "imported",
                "ledger row L2, done: imported, not seen run; reason: fixed in 4.6.1; closed by: ButtonTest"), findings.get(1).history().get(0)),
            () -> assertEquals("ledger row L3, closed: imported, not seen run", findings.get(2).history().get(0).words()));
    }

    @Test
    @DisplayName("a read-in makes no SEE_LIVE wait: the sprint's waits hold no row of kind SEE_LIVE afterwards")
    void aReadInWaitsForNothing() {
        record.readInFindings(Channel.HOST, "28i", read(THREE_ROWS, sprint));

        assertAll(
            () -> assertEquals(3, sprint.findings().size()),
            () -> assertTrue(sprint.waits().stream().noneMatch(wait -> wait.kind() == ProjectRecord.Wait.Kind.SEE_LIVE), sprint.waits().toString()));
    }

    @Test
    @DisplayName("a second read-in of the same sprint is refused with its reason and the findings stay as they were")
    void aSecondReadInIsRefused() {
        record.readInFindings(Channel.HOST, "28i", read(THREE_ROWS, sprint));

        Answer second = record.readInFindings(Channel.HOST, "28i", read(THREE_ROWS, sprint));

        assertAll(
            () -> assertFalse(second.applied()),
            () -> assertEquals("findings of sprint 28i were already read in; a second read-in is refused", second.reason()),
            () -> assertEquals(3, sprint.findings().size()),
            () -> assertEquals(List.of("OPEN", "SEEN_LIVE", "SEEN_LIVE"), states(sprint)));
    }

    @Test
    @DisplayName("a record restored from its file after a read-in holds the three findings with the same states and history and refuses a second read-in too")
    void theRefusalSurvivesARestart() {
        record.readInFindings(Channel.HOST, "28i", read(THREE_ROWS, sprint));

        ProjectRecord restored = kept(folder.resolve("project-control.json"));

        Sprint back = restored.sprint("28i").orElseThrow();
        Answer second = restored.readInFindings(Channel.HOST, "28i", read(THREE_ROWS, back));
        assertAll(
            () -> assertEquals(sprint.findings(), back.findings()),
            () -> assertEquals(List.of("OPEN", "SEEN_LIVE", "SEEN_LIVE"), states(back)),
            () -> assertEquals("imported", back.findings().get(1).history().get(0).what()),
            () -> assertFalse(second.applied()),
            () -> assertTrue(second.reason().contains("second read-in is refused"), second.reason()),
            () -> assertEquals(3, back.findings().size()));
    }

    @Test
    @DisplayName("a read from a hired agent is refused naming that it is his command and imports nothing; an unknown sprint is refused no sprint <name>")
    void aHireAndAnUnknownSprintAreRefused() {
        Answer hired = record.readInFindings(Channel.BRAIN, "28i", read(THREE_ROWS, sprint));
        Answer unknown = record.readInFindings(Channel.HOST, "nope", read(THREE_ROWS, sprint));

        assertAll(
            () -> assertFalse(hired.applied()),
            () -> assertTrue(hired.reason().contains("his command"), hired.reason()),
            () -> assertFalse(unknown.applied()),
            () -> assertEquals("no sprint nope", unknown.reason()),
            () -> assertTrue(sprint.findings().isEmpty()));
    }

    @Test
    @DisplayName("a read with no imports answers applied and leaves the sprint with no finding, so a later real read-in is not refused")
    void aReadOfIrregularRowsOnlyChangesNothing() {
        String onlySuperseded = "L9\t2026-12-01\tauditor\tsuperseded\t\t\thome A\tgone\n";
        LedgerReadIn.Result nothing = read(onlySuperseded, sprint);

        Answer empty = record.readInFindings(Channel.HOST, "28i", nothing);
        boolean noneYet = sprint.findings().isEmpty();
        Answer real = record.readInFindings(Channel.HOST, "28i", read(THREE_ROWS, sprint));

        assertAll(
            () -> assertTrue(nothing.imports().isEmpty()),
            () -> assertTrue(empty.applied(), empty.reason()),
            () -> assertTrue(noneYet),
            () -> assertTrue(real.applied(), real.reason()),
            () -> assertEquals(3, sprint.findings().size()));
    }

    @Test
    @DisplayName("the command finding_read_in from HOST over a ledger file and a stage file answers ok with imported, rows, irregular, perState and perHome, and the sprint holds the imported findings")
    void theCommandReadsTwoFiles() throws IOException {
        String ledger = String.join("\n",
            "id\traisedAt\tsource\tstate\treason\tclosed_by_test\thome\tfinding",
            "L1\t2026-12-01\tauditor\topen\t\t\thome A\tthe button does nothing",
            "L2\t2026-12-02\ttester\tdone\tfixed in 4.6.1\tButtonTest\thome B\tthe label is wrong",
            "L3\t2026-12-03\ttester\tsuperseded\t\t\thome A\tthe page is slow",
            "");
        Path ledgerFile = written("findings.tsv", ledger);
        Path stagesFile = written("stages.txt", STAGES);

        JsonNode answer = record.command(Channel.HOST, "finding_read_in", arguments(ledgerFile.toString(), stagesFile.toString()));

        assertAll(
            () -> assertTrue(answer.path("ok").asBoolean(), answer.toString()),
            () -> assertEquals(2, answer.path("imported").asInt()),
            () -> assertEquals(3, answer.path("rows").asInt()),
            () -> assertEquals(1, answer.path("irregular").size()),
            () -> assertEquals("L3", answer.path("irregular").get(0).path("id").asText()),
            () -> assertEquals("state word superseded", answer.path("irregular").get(0).path("why").asText()),
            () -> assertEquals(1, answer.path("perState").path("open").asInt()),
            () -> assertEquals(1, answer.path("perState").path("done").asInt()),
            () -> assertEquals(1, answer.path("perState").path("superseded").asInt()),
            () -> assertEquals(3, answer.path("perState").size()),
            () -> assertEquals(2, answer.path("perHome").path("home A").asInt()),
            () -> assertEquals(1, answer.path("perHome").path("home B").asInt()),
            () -> assertEquals(2, answer.path("perHome").size()),
            () -> assertTrue(answer.path("report").asText().startsWith("read in: 3 rows, 2 imported, 1 irregular"), answer.path("report").asText()),
            () -> assertEquals(2, sprint.findings().size()),
            () -> assertEquals(1, record.history().stream().filter(entry -> entry.name().equals("finding_read_in")).count()));
    }

    @Test
    @DisplayName("the same command a second time answers not ok, refused naming a second read-in; from the BRAIN channel it is refused naming his command")
    void aSecondCommandAndAHireAreRefused() throws IOException {
        Path ledgerFile = written("findings.tsv", THREE_ROWS);
        Path stagesFile = written("stages.txt", STAGES);
        ObjectNode arguments = arguments(ledgerFile.toString(), stagesFile.toString());
        JsonNode hired = record.command(Channel.BRAIN, "finding_read_in", arguments);
        int afterHire = sprint.findings().size();
        JsonNode first = record.command(Channel.HOST, "finding_read_in", arguments);

        JsonNode second = record.command(Channel.HOST, "finding_read_in", arguments);

        assertAll(
            () -> assertFalse(hired.path("ok").asBoolean()),
            () -> assertTrue(hired.path("refused").asText().contains("his command"), hired.toString()),
            () -> assertEquals(0, afterHire),
            () -> assertTrue(first.path("ok").asBoolean(), first.toString()),
            () -> assertFalse(second.path("ok").asBoolean()),
            () -> assertTrue(second.path("refused").asText().contains("second read-in is refused"), second.toString()),
            () -> assertEquals(3, sprint.findings().size()));
    }

    @Test
    @DisplayName("a relative ledger path, a relative stages path and a missing ledger file are each refused with their text and import nothing")
    void badPathsAreRefused() throws IOException {
        Path stagesFile = written("stages.txt", STAGES);
        Path missing = folder.resolve("nothing-here.tsv");
        Path ledgerFile = written("findings.tsv", THREE_ROWS);

        JsonNode relativeLedger = record.command(Channel.HOST, "finding_read_in", arguments("findings.tsv", stagesFile.toString()));
        JsonNode relativeStages = record.command(Channel.HOST, "finding_read_in", arguments(ledgerFile.toString(), "stages.txt"));
        JsonNode noLedger = record.command(Channel.HOST, "finding_read_in", arguments(missing.toString(), stagesFile.toString()));

        assertAll(
            () -> assertFalse(relativeLedger.path("ok").asBoolean()),
            () -> assertEquals("finding_read_in: ledger must be the absolute path of a file", relativeLedger.path("refused").asText()),
            () -> assertEquals("finding_read_in: stages must be the absolute path of a file", relativeStages.path("refused").asText()),
            () -> assertFalse(noLedger.path("ok").asBoolean()),
            () -> assertEquals("finding_read_in: cannot read " + missing, noLedger.path("refused").asText()),
            () -> assertTrue(sprint.findings().isEmpty()));
    }

    @Test
    @DisplayName("HIS_COMMANDS holds 22 names and the last is finding_read_in")
    void theCommandIsHis() {
        List<String> names = ProjectRecord.HIS_COMMANDS;

        assertAll(
            () -> assertEquals(22, names.size()),
            () -> assertEquals("finding_read_in", names.get(names.size() - 1)));
    }
}
