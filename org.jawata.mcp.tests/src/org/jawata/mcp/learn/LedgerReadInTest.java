package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 28i S2 2.3: the read-in of one findings ledger's text, counted and imported, the irregular rows named by id. */
class LedgerReadInTest {

    private static final String COMMENT = "# findings-28i.tsv\n";
    private static final String HEADER = "id\traised_at\tsource\tstate\treason\tclosed_by_test\thome\tfinding\n";
    private static final Map<String, String> STAGES = Map.of("homeA", "S1", "homeB", "S2", "homeC", "S3");

    private static String row(String id, String state, String home, String finding) {
        return String.join("\t", id, "2026-12-01", "src", state, "reason", "test", home, finding) + "\n";
    }

    private static String ledger(String... rows) {
        return COMMENT + HEADER + String.join("", rows);
    }

    @Test
    @DisplayName("a ledger of regular rows counts per state and per home and imports the four rows in file order")
    void regularRowsAreCountedAndImportedInFileOrder() {
        String text = ledger(row("F-1", "open", "homeA", "one"), row("F-2", "done", "homeB", "two"),
                row("F-3", "closed", "homeA", "three"), row("F-4", "open", "homeC", "four"));
        LedgerReadIn.Result result = LedgerReadIn.read(text, STAGES, stage -> true);
        assertEquals(4, result.rows());
        assertEquals(Map.of("closed", 1, "done", 1, "open", 2), result.perState());
        assertEquals(Map.of("homeA", 2, "homeB", 1, "homeC", 1), result.perHome());
        assertEquals(List.of("F-1", "F-2", "F-3", "F-4"),
                result.imports().stream().map(i -> i.row().id()).toList());
        assertEquals(List.of("S1", "S2", "S1", "S3"), result.imports().stream().map(LedgerReadIn.Import::stage).toList());
        assertEquals(List.of(SprintFinding.State.OPEN, SprintFinding.State.SEEN_LIVE, SprintFinding.State.SEEN_LIVE,
                SprintFinding.State.OPEN), result.imports().stream().map(LedgerReadIn.Import::state).toList());
        assertTrue(result.irregular().isEmpty());
    }

    @Test
    @DisplayName("the comment line, the header line and blank lines are skipped and counted nowhere")
    void commentHeaderAndBlankLinesAreSkipped() {
        String text = COMMENT + HEADER + "\n" + row("F-1", "open", "homeA", "one") + "\n# trailing comment\n";
        LedgerReadIn.Result result = LedgerReadIn.read(text, STAGES, stage -> true);
        assertEquals(1, result.rows());
        assertEquals(Map.of("open", 1), result.perState());
        assertEquals(Map.of("homeA", 1), result.perHome());
        assertEquals(1, result.imports().size());
        assertTrue(result.irregular().isEmpty());
    }

    @Test
    @DisplayName("rows with the state words superseded, partly done with narrowing declared and folded-into-C9-6 are irregular and not imported")
    void unknownStateWordsAreIrregularAndNotImported() {
        String text = ledger(row("F-5", "superseded", "homeA", "x"),
                row("F-6", "partly done, narrowing declared", "homeA", "y"),
                row("F-7", "folded-into-C9-6", "homeA", "z"));
        LedgerReadIn.Result result = LedgerReadIn.read(text, STAGES, stage -> true);
        assertEquals(3, result.rows());
        assertEquals(List.of(new LedgerReadIn.Irregular("F-5", "state word superseded"),
                new LedgerReadIn.Irregular("F-6", "state word partly done, narrowing declared"),
                new LedgerReadIn.Irregular("F-7", "state word folded-into-C9-6")), result.irregular());
        assertEquals(Map.of("superseded", 1, "partly", 1, "folded-into-C9-6", 1),
                result.perState());
        assertTrue(result.imports().isEmpty());
    }

    @Test
    @DisplayName("the second row of an id used twice is irregular, the first is imported, and both are counted")
    void secondRowOfADuplicateIdIsIrregular() {
        String text = ledger(row("F-1", "open", "homeA", "first"), row("F-1", "done", "homeA", "second"));
        LedgerReadIn.Result result = LedgerReadIn.read(text, STAGES, stage -> true);
        assertEquals(2, result.rows());
        assertEquals(1, result.imports().size());
        assertEquals("first", result.imports().get(0).row().finding());
        assertEquals(List.of(new LedgerReadIn.Irregular("F-1", "id used twice")), result.irregular());
        assertEquals(Map.of("open", 1, "done", 1), result.perState());
        assertEquals(Map.of("homeA", 2), result.perHome());
    }

    @Test
    @DisplayName("a home with no stage in the map and a home whose stage the sprint refuses are each irregular and not imported")
    void homeWithoutAStageOrARefusedStageIsIrregular() {
        String text = ledger(row("F-1", "open", "homeX", "a"), row("F-2", "open", "homeB", "b"),
                row("F-3", "open", "homeA", "c"));
        LedgerReadIn.Result result = LedgerReadIn.read(text, STAGES, stage -> !stage.equals("S2"));
        assertEquals(List.of(new LedgerReadIn.Irregular("F-1", "no stage for home homeX"),
                new LedgerReadIn.Irregular("F-2", "no stage for home homeB")), result.irregular());
        assertEquals(1, result.imports().size());
        assertEquals("F-3", result.imports().get(0).row().id());
        assertEquals("S1", result.imports().get(0).stage());
    }

    @Test
    @DisplayName("a row with seven columns is irregular and named by its id, and a blank id is named by its line number")
    void sevenColumnRowsAreIrregularAndNamed() {
        String sevenNamed = "F-8\t2026-12-01\tsrc\topen\treason\ttest\thomeA\n";
        String sevenBlank = "\t2026-12-01\tsrc\topen\treason\ttest\thomeA\n";
        String text = COMMENT + HEADER + sevenNamed + sevenBlank;
        LedgerReadIn.Result result = LedgerReadIn.read(text, STAGES, stage -> true);
        assertEquals(0, result.rows());
        assertEquals(List.of(new LedgerReadIn.Irregular("F-8", "fewer than eight columns"),
                new LedgerReadIn.Irregular("line 4", "fewer than eight columns")), result.irregular());
        assertTrue(result.perState().isEmpty());
        assertTrue(result.perHome().isEmpty());
        assertTrue(result.imports().isEmpty());
    }

    @Test
    @DisplayName("a row with nine columns keeps columns eight and nine joined by a tab as its finding")
    void nineColumnRowKeepsItsFindingJoined() {
        String nine = String.join("\t", "F-9", "2026-12-01", "src", "open", "reason", "test", "homeA", "finding one",
                "finding two") + "\n";
        LedgerReadIn.Result result = LedgerReadIn.read(ledger(nine), STAGES, stage -> true);
        assertEquals(1, result.imports().size());
        assertEquals("finding one\tfinding two", result.imports().get(0).row().finding());
        assertTrue(result.irregular().isEmpty());
    }

    @Test
    @DisplayName("stagesFrom reads two columns, skips comments, blank lines and lines without a tab, trims, and the later line wins")
    void stagesFromReadsTheStageMap() {
        String text = "# stage map\n\nhomeA\tS1\n  homeB \t S2 \nno tab here\nhomeA\tS3\n";
        assertEquals(Map.of("homeA", "S3", "homeB", "S2"), LedgerReadIn.stagesFrom(text));
    }

    @Test
    @DisplayName("the report of a result with one irregular row is exactly the four lines")
    void reportNamesTheIrregularRow() {
        String text = ledger(row("F-1", "open", "homeA", "one"), row("F-2", "superseded", "homeA", "two"));
        LedgerReadIn.Result result = LedgerReadIn.read(text, Map.of("homeA", "S1"), stage -> true);
        assertEquals("read in: 2 rows, 1 imported, 1 irregular\n"
                + "per state: open 1, superseded 1\n"
                + "per home: homeA 2\n"
                + "irregular: F-2 (state word superseded)", result.report());
    }

    @Test
    @DisplayName("a state column of a closed word and a note is imported as SEEN_LIVE and counted under the closed word")
    void closedWithANoteIsImportedAsSeenLive() {
        String text = ledger(row("F-10", "closed 2026-12-20 (C1.1-4 repair 27131cef)", "homeA", "x"));
        LedgerReadIn.Result result = LedgerReadIn.read(text, STAGES, stage -> true);
        assertEquals(1, result.imports().size());
        assertEquals(SprintFinding.State.SEEN_LIVE, result.imports().get(0).state());
        assertEquals(Map.of("closed", 1), result.perState());
        assertTrue(result.irregular().isEmpty());
    }

    @Test
    @DisplayName("a state column of open and a note is imported as OPEN and counted under open")
    void openWithANoteIsImportedAsOpen() {
        String text = ledger(row("F-11", "open (cause read, not built)", "homeA", "y"));
        LedgerReadIn.Result result = LedgerReadIn.read(text, STAGES, stage -> true);
        assertEquals(1, result.imports().size());
        assertEquals(SprintFinding.State.OPEN, result.imports().get(0).state());
        assertEquals(Map.of("open", 1), result.perState());
        assertTrue(result.irregular().isEmpty());
    }

    @Test
    @DisplayName("a state column of done with a dated note and a colon is imported as SEEN_LIVE and counted under done")
    void doneWithANoteIsImportedAsSeenLive() {
        String text = ledger(row("F-12", "done 2026-12-20 (C1.1-6 watch): closed_by_test X", "homeA", "z"));
        LedgerReadIn.Result result = LedgerReadIn.read(text, STAGES, stage -> true);
        assertEquals(1, result.imports().size());
        assertEquals(SprintFinding.State.SEEN_LIVE, result.imports().get(0).state());
        assertEquals(Map.of("done", 1), result.perState());
        assertTrue(result.irregular().isEmpty());
    }

    @Test
    @DisplayName("a state column of partly done, narrowing declared is irregular and counted under partly")
    void partlyDoneIsIrregularAndCountedUnderPartly() {
        String text = ledger(row("F-13", "partly done, narrowing declared", "homeA", "w"));
        LedgerReadIn.Result result = LedgerReadIn.read(text, STAGES, stage -> true);
        assertEquals(List.of(new LedgerReadIn.Irregular("F-13", "state word partly done, narrowing declared")),
                result.irregular());
        assertEquals(Map.of("partly", 1), result.perState());
        assertTrue(result.imports().isEmpty());
    }

    @Test
    @DisplayName("the state of a row with an empty state column is the empty string")
    void stateOfAnEmptyColumnIsEmpty() {
        LedgerReadIn.Row row = new LedgerReadIn.Row("F-14", "", "", "", "", "", "homeA", "");
        assertEquals("", row.state());
    }
}
