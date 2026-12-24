package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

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

    @Test
    void anEntryOnTheSignOffDayIsNotCountedAndTheNextDayIs() throws IOException {
        Sprint sprint = sprintWith("edge", rawFile("## Appendix B\n### 2026-12-10, same day\n### 2026-12-11, next day\n"), true);
        assertEquals(1, record.rawAdditions(sprint), "rawAdditions");
    }
}
