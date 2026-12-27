package org.jawata.mcp.learn;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Predicate;

/** 28i S2 2.3: the pure reader of one findings ledger's text: no I/O, no clock, no record access. */
public final class LedgerReadIn {

    private LedgerReadIn() {
    }

    /** One row of a ledger, its eight columns, the finding rejoined from column 8 on. */
    public record Row(String id, String raisedAt, String source, String stateWord, String reason, String closedByTest,
            String home, String finding) {

        public String state() {
            return stateWord().trim().split("\\s+")[0];
        }
    }

    /** A row that passed: its stage and the state it enters the record with. */
    public record Import(Row row, String stage, SprintFinding.State state) {
    }

    /** A row that did not pass, named by its id (or {@code line <n>}) with the rule it broke. */
    public record Irregular(String id, String why) {
    }

    /** What one ledger's read-in counted and imported, with the report of it. */
    public record Result(int rows, List<Import> imports, List<Irregular> irregular, Map<String, Integer> perState,
            Map<String, Integer> perHome) {

        public String report() {
            List<String> lines = new ArrayList<>();
            lines.add("read in: " + rows + " rows, " + imports.size() + " imported, " + irregular.size() + " irregular");
            List<String> states = new ArrayList<>();
            perState.forEach((word, n) -> states.add(word + " " + n));
            lines.add("per state: " + String.join(", ", states));
            List<String> homes = new ArrayList<>();
            perHome.forEach((home, n) -> homes.add(home + " " + n));
            lines.add("per home: " + String.join("; ", homes));
            if (!irregular.isEmpty()) {
                List<String> named = new ArrayList<>();
                for (Irregular bad : irregular) {
                    named.add(bad.id() + " (" + bad.why() + ")");
                }
                lines.add("irregular: " + String.join("; ", named));
            }
            return String.join("\n", lines);
        }
    }

    /** Reads {@code <home text><TAB><stage id>} lines into a map from home text to stage id. */
    public static Map<String, String> stagesFrom(String stagesText) {
        Map<String, String> stages = new HashMap<>();
        for (String line : stagesText.split("\n", -1)) {
            if (line.isBlank() || line.startsWith("#")) {
                continue;
            }
            int tab = line.indexOf('\t');
            if (tab < 0) {
                continue;
            }
            stages.put(line.substring(0, tab).trim(), line.substring(tab + 1).trim());
        }
        return stages;
    }

    /** Reads one ledger's text against the stage of each home text and the sprint's refusal of a stage. */
    public static Result read(String ledgerText, Map<String, String> stageOfHome,
            Predicate<String> sprintHoldsStage) {
        int rows = 0;
        List<Import> imports = new ArrayList<>();
        List<Irregular> irregular = new ArrayList<>();
        TreeMap<String, Integer> perState = new TreeMap<>();
        TreeMap<String, Integer> perHome = new TreeMap<>();
        Set<String> seenIds = new HashSet<>();
        String[] lines = ledgerText.split("\n", -1);
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            if (line.isBlank() || line.startsWith("#") || line.startsWith("id\t")) {
                continue;
            }
            String[] cols = line.split("\t", -1);
            if (cols.length < 8) {
                String id = cols[0].isBlank() ? "line " + (i + 1) : cols[0];
                irregular.add(new Irregular(id, "fewer than eight columns"));
                continue;
            }
            rows++;
            String finding = String.join("\t", Arrays.copyOfRange(cols, 7, cols.length));
            Row row = new Row(cols[0], cols[1], cols[2], cols[3], cols[4], cols[5], cols[6], finding);
            perState.merge(row.state(), 1, Integer::sum);
            perHome.merge(cols[6], 1, Integer::sum);
            if (!seenIds.add(row.id())) {
                irregular.add(new Irregular(row.id(), "id used twice"));
                continue;
            }
            String state = row.state();
            if (!state.equals("open") && !state.equals("done") && !state.equals("closed")) {
                irregular.add(new Irregular(row.id(), "state word " + row.stateWord()));
                continue;
            }
            String stage = stageOfHome.get(row.home());
            if (stage == null || !sprintHoldsStage.test(stage)) {
                irregular.add(new Irregular(row.id(), "no stage for home " + row.home()));
                continue;
            }
            SprintFinding.State entered = state.equals("open") ? SprintFinding.State.OPEN : SprintFinding.State.SEEN_LIVE;
            imports.add(new Import(row, stage, entered));
        }
        return new Result(rows, imports, irregular, perState, perHome);
    }
}
