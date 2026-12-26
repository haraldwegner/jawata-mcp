package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.jawata.mcp.agent.Channel;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;

import org.jawata.mcp.learn.ProjectRecord.DocumentStep;
import org.jawata.mcp.learn.ProjectRecord.Sprint;
import org.jawata.mcp.learn.ProjectSnapshot.RunBlock;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * Task 2 (R1.2, ruling 7): the record counts the raw-document additions after the spec's sign-off, and the snapshot carries the count as
 * {@code sprints[].additions}. An addition is a dated heading {@code ### yyyy-mm-dd, title} after the first {@code ## Appendix B} heading, outside
 * a fenced code block, dated later than the day the spec was signed.
 */
class ProjectSnapshotRawAdditionsTest {

    private static final RunBlock NO_CHAT = new RunBlock(null, false, "team");
    private static final Instant SIGNED_AT = Instant.parse("2026-12-10T09:00:00Z");
    private static final String SPEC = "spec.md";

    @TempDir
    Path folder;

    private final ProjectRecord record = recordAt(SIGNED_AT);

    private static ProjectRecord recordAt(Instant now) {
        PlanLedger ledger = new PlanLedger();
        return new ProjectRecord(ledger, ledger.getPlanRecordFile(), Clock.fixed(now, ZoneOffset.UTC));
    }

    /** A sprint whose documents hold the raw path given, and whose spec is signed when {@code signed} is true. */
    private Sprint sprintWith(String name, String rawPath, boolean signed) {
        Sprint sprint = record.addSprint(name);
        sprint.restoreStanding(sprint.standing(), new ProjectRecord.Documents(rawPath, "", "", "", ""), "");
        if (signed) {
            sprint.signOff(DocumentStep.SPEC, SPEC, "abc");
        }
        record.giveOrder(Channel.HOST, "REFRESH", "");
        return sprint;
    }

    private String rawFile(String text) throws IOException {
        Path file = folder.resolve("raw.md");
        Files.writeString(file, text);
        return file.toString();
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

    private static final String BEFORE_AND_ON_SIGN_OFF_DAY = """
        # Raw
        ## Appendix B — dated entries after /sprint started
        ### 2026-12-09, a
        ### 2026-12-10, b
        ### 2026-12-08, c
        """;

    @Test
    void aSprintWithNoRawPathHasZeroAdditions() {
        Sprint sprint = sprintWith("none", "", true);
        assertEquals(0, sprintRow("none").path("additions").asInt(-1), "additions in the row");
        assertEquals(0, record.rawAdditions(sprint), "rawAdditions");
    }

    @Test
    void entriesOnOrBeforeTheSignOffDayAreNotAdditions() throws IOException {
        Sprint sprint = sprintWith("before", rawFile(BEFORE_AND_ON_SIGN_OFF_DAY), true);
        assertEquals(0, sprintRow("before").path("additions").asInt(-1), "additions in the row");
        assertEquals(0, record.rawAdditions(sprint), "rawAdditions");
    }

    @Test
    void entriesDatedAfterTheSignOffDayAreCountedInTheSnapshotRow() throws IOException {
        sprintWith("after", rawFile(BEFORE_AND_ON_SIGN_OFF_DAY + "### 2026-12-11, d\n### 2026-12-12, e\n"), true);
        assertEquals(2, sprintRow("after").path("additions").asInt(-1), "additions in the row");
    }

    @Test
    void aHeadingBeforeAppendixBIsNotCounted() throws IOException {
        sprintWith("heading", rawFile("### 2030-01-01, x\n## Appendix B\n### 2026-12-11, a\n"), true);
        assertEquals(1, sprintRow("heading").path("additions").asInt(-1), "additions in the row");
    }

    @Test
    void aHeadingInsideAFencedCodeBlockIsNotCounted() throws IOException {
        sprintWith("fenced", rawFile("## Appendix B\n```\n### 2030-01-01, x\n```\n"), true);
        assertEquals(0, sprintRow("fenced").path("additions").asInt(-1), "additions in the row");
    }

    @Test
    void aSpecThatWasNeverSignedGivesZeroWhateverTheRawHolds() throws IOException {
        Sprint sprint = sprintWith("unsigned", rawFile("## Appendix B\n### 2030-01-01, a\n### 2030-01-02, b\n"), false);
        assertEquals(0, record.rawAdditions(sprint), "rawAdditions");
    }

    @Test
    void aRawPathThatNamesNoFileGivesZeroWithoutAnException() {
        Sprint sprint = sprintWith("missing", folder.resolve("no-such-file.md").toString(), true);
        assertEquals(0, record.rawAdditions(sprint), "rawAdditions");
    }

    // ===== Task 2b: the record holds no sign-off time, so the day comes from the status line of the spec document =====

    /**
     * A sprint found in the plans folder (nine-argument {@code found}) whose documents name a raw and a spec file; the record's SPEC step is signed
     * only when {@code signed} is true. The record counts the additions once, here, with {@code refreshRawAdditions()}.
     */
    private Sprint sprintWithSpec(String name, String rawPath, String specPath, boolean signed) {
        Sprint sprint = foundSprintWithSpec(name, rawPath, specPath);
        if (signed) {
            sprint.signOff(DocumentStep.SPEC, SPEC, "abc");
        }
        record.giveOrder(Channel.HOST, "REFRESH", "");
        return sprint;
    }

    /** A sprint entered through the nine-argument {@code found}, so that the record reads the spec's status line once, when it enters it. */
    private Sprint foundSprintWithSpec(String name, String rawPath, String specPath) {
        ProjectRecord.Answer entered = record.found(name, new ProjectRecord.Documents(rawPath, "", specPath, "", ""), List.of(), List.of(), List.of(),
            List.of(), List.of(), List.of(), List.of());
        assertTrue(entered.applied(), "found: " + entered);
        return record.sprint(name).orElseThrow();
    }

    private String specFile(String text) throws IOException {
        Path file = folder.resolve("spec-under-test.md");
        Files.writeString(file, text);
        return file.toString();
    }

    private static String appendixDated(String... days) {
        StringBuilder text = new StringBuilder("# Raw\n## Appendix B\n");
        for (String day : days) {
            text.append("### ").append(day).append(", entry\n");
        }
        return text.toString();
    }

    @Test
    void aSpecStatusLineThatSaysSignedOffGivesTheSignOffDayWhenTheRecordHoldsNoSignedTime() throws IOException {
        String spec = "> **STATUS: SIGNED OFF at GATE 1 (2026-11-29, his word \"Sign-off\").**\nline two\n";
        Sprint sprint = sprintWithSpec("status-a", rawFile(appendixDated("2026-11-29", "2026-11-30", "2026-12-01")), specFile(spec), false);
        assertEquals(2, record.rawAdditions(sprint), "rawAdditions");
    }

    @Test
    void aSpecStatusLineInTheStateStyleGivesItsDay() throws IOException {
        String spec = "# Title\n\n**State:** signed off by him on 2026-12-10 (GATE 1), after one audit round. Next: the design\n";
        Sprint sprint = sprintWithSpec("status-b", rawFile(appendixDated("2026-12-10", "2026-12-11")), specFile(spec), false);
        assertEquals(1, record.rawAdditions(sprint), "rawAdditions");
    }

    @Test
    void aSpecThatSaysNotSignedGivesNoSignOffDay() throws IOException {
        String spec = "# Title\n\nSpec (clean), derived on 2026-12-24 from x. Not signed. Mechanics (file names) of 2026-12-24.\n";
        Sprint sprint = sprintWithSpec("status-c", rawFile(appendixDated("2030-01-01", "2030-01-02")), specFile(spec), false);
        assertEquals(0, record.rawAdditions(sprint), "rawAdditions");
    }

    @Test
    void theWordSignedAfterTheFifthLineIsNoStatusLine() throws IOException {
        String spec = "one\ntwo\nthree\nfour\nfive\nsigned off on 2026-11-29\n";
        Sprint sprint = sprintWithSpec("status-d", rawFile(appendixDated("2030-01-01", "2030-01-02")), specFile(spec), false);
        assertEquals(0, record.rawAdditions(sprint), "rawAdditions");
    }

    @Test
    void theRecordsSignedTimeRulesOverTheSpecStatusLine() throws IOException {
        String spec = "> **STATUS: SIGNED OFF at GATE 1 (2026-11-29, his word \"Sign-off\").**\n";
        Sprint sprint = sprintWithSpec("status-e", rawFile(appendixDated("2026-11-30", "2026-12-10", "2026-12-11")), specFile(spec), true);
        assertEquals(1, record.rawAdditions(sprint), "the day of the record's Signed time (2026-12-10), not 2026-11-29");
    }

    @Test
    void aSpecPathThatIsEmptyOrNamesNoFileGivesZeroWithoutAnException() throws IOException {
        String raw = rawFile(appendixDated("2030-01-01", "2030-01-02"));
        Sprint empty = sprintWithSpec("status-f1", raw, "", false);
        Sprint missing = sprintWithSpec("status-f2", raw, folder.resolve("no-such-spec.md").toString(), false);
        assertEquals(0, record.rawAdditions(empty), "empty spec path");
        assertEquals(0, record.rawAdditions(missing), "spec path without a file");
    }

    // ===== arch-2 (architect F2): the snapshot reads the record's data and opens no document =====

    @Test
    void aFoundSprintAnswersItsAdditionsFromTheRecordAfterOneRefreshAndTheSpecChangedLaterDoesNotChangeThem() throws IOException {
        Path spec = Path.of(specFile("> **STATUS: signed 2026-12-10 at GATE 1.**\nline two\n"));
        Sprint sprint = foundSprintWithSpec("held", rawFile(appendixDated("2026-12-09", "2026-12-11", "2026-12-12")), spec.toString());
        assertEquals(LocalDate.parse("2026-12-10"), sprint.specSignedOn().orElseThrow(), "the day the record entered from the status line");
        record.giveOrder(Channel.HOST, "REFRESH", "");
        assertEquals(2, record.rawAdditions(sprint), "rawAdditions after one refresh");
        assertEquals(2, sprint.additions(), "the count the record holds");
        // a found sprint has no row among the sprints of the snapshot: once imported it has one, and the row carries the count the record holds
        ProjectRecord.Answer imported = record.importSprint(org.jawata.mcp.agent.Channel.HOST, "held");
        assertTrue(imported.applied(), "import: " + imported.reason());
        assertEquals(2, sprintRow("held").path("additions").asInt(-1), "additions in the row");

        Files.writeString(spec, "> **STATUS: Not signed.**\n");
        assertEquals(2, record.rawAdditions(sprint), "rawAdditions after the spec changed, without a refresh");
        assertEquals(2, sprintRow("held").path("additions").asInt(-1), "additions in the row after the spec changed, without a refresh");
    }

    @Test
    void theRawDocumentChangedAfterTheRefreshDoesNotChangeTheCountUntilTheNextRefresh() throws IOException {
        Sprint sprint = sprintWith("raw-held", rawFile("## Appendix B\n### 2026-12-11, a\n"), true);
        assertEquals(1, record.rawAdditions(sprint), "after the first refresh");
        rawFile("## Appendix B\n### 2026-12-11, a\n### 2026-12-12, b\n");
        assertEquals(1, record.rawAdditions(sprint), "the raw document grew, no refresh yet");
        record.giveOrder(Channel.HOST, "REFRESH", "");
        assertEquals(2, record.rawAdditions(sprint), "after the next refresh");
    }

    @Test
    void anEntryOnTheSignOffDayIsNotCountedAndTheNextDayIs() throws IOException {
        Sprint sprint = sprintWith("edge", rawFile("## Appendix B\n### 2026-12-10, same day\n### 2026-12-11, next day\n"), true);
        assertEquals(1, record.rawAdditions(sprint), "rawAdditions");
    }
}
