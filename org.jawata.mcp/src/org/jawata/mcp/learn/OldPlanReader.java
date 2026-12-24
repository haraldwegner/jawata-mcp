package org.jawata.mcp.learn;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads an old plan document (a markdown plan written before the record existed) in the record's terms: its phases, each with its plan and its
 * stages, and the headings that fit nowhere, listed by name. A spec's deliverables are read by {@link #deliverablesOf}. The heading rules are a
 * heuristic; the list of what was not placed is the safety, for him to settle.
 */
public final class OldPlanReader {

    /** A step of a phase: its id, its title, and the checkpoint it names ("" when it names none). */
    public record Step(String id, String title, String checkpoint) {
    }

    /** A phase of his: its name, the heading it came from, the plan document it lives in, and its stages. */
    public record Phase(String name, String heading, String plan, List<Step> stages) {
    }

    /** What the reader found: the phases, and the headings it could not place (a container is listed with its note). */
    public record Read(List<Phase> phases, List<String> unplaced) {
    }

    /** A stage read from a plan: its id, its title, its kind (stage, checkpoint or release), and the deliverable it serves (\"\" when none). */
    public record PlanStage(String id, String title, String kind, String deliverable) {
    }

    /** What the plan reader found: the stages in document order, the deliverables, and the count of headings it did not list. */
    public record PlanRead(List<PlanStage> stages, List<String> deliverables, int otherHeadings) {
    }

    /** Reads a plan's stages, checkpoints, releases and deliverables; every other heading is counted in otherHeadings. */
    public static PlanRead readPlan(String planText) {
        String[] lines = planText.split("\n", -1);
        boolean[] code = codeLines(lines);
        List<PlanStage> stages = new ArrayList<>();
        List<String> ids = new ArrayList<>();
        int other = 0;
        for (Heading heading : headingsOf(lines, code, true)) {
            PlanStage stage = heading.level() == 2 || heading.level() == 3 ? stageOf(heading.text()) : null;
            if (stage == null || ids.contains(stage.id())) {
                other++;
            } else {
                ids.add(stage.id());
                stages.add(stage);
            }
        }
        List<Table> tables = tablesOf(lines, code);
        Table spec = null;
        for (Heading heading : headingsOf(lines, code, true)) {
            if (spec == null && SPEC_DELIVERABLES.matcher(heading.text()).matches()) {
                final int at = heading.line();
                spec = tables.stream().filter(t -> t.line() > at).findFirst().orElse(null);
            }
        }
        List<String> deliverables = new ArrayList<>();
        java.util.Map<String, String> served = new java.util.HashMap<>();
        if (spec != null) {
            for (List<String> row : spec.rows()) {
                String name = row.get(0);
                if (DELIVERABLE_ROW.matcher(name).matches()) {
                    deliverables.add(name);
                    String cell = row.size() > 1 ? row.get(1) : "";
                    for (String id : namedBy(cell, ids)) {
                        served.putIfAbsent(id, name);
                    }
                }
            }
        } else {
            for (Table table : tables) {
                int serves = table.header().indexOf("Serves");
                if (serves < 0) {
                    continue;
                }
                for (List<String> row : table.rows()) {
                    if (row.size() <= serves) {
                        continue;
                    }
                    Matcher d = DELIVERABLE_IN_CELL.matcher(row.get(serves));
                    String first = null;
                    while (d.find()) {
                        String name = "D" + d.group(1);
                        if (first == null) {
                            first = name;
                        }
                        if (!deliverables.contains(name)) {
                            deliverables.add(name);
                        }
                    }
                    if (first != null && ids.contains(row.get(0))) {
                        served.putIfAbsent(row.get(0), first);
                    }
                }
            }
        }
        List<PlanStage> placed = new ArrayList<>();
        for (PlanStage stage : stages) {
            placed.add(new PlanStage(stage.id(), stage.title(), stage.kind(), served.getOrDefault(stage.id(), "")));
        }
        return new PlanRead(placed, deliverables, other);
    }

    private static final Pattern SPEC_DELIVERABLES = Pattern.compile("^(?:\\d+\\. +)?Spec deliverables.*");
    private static final Pattern DELIVERABLE_ROW = Pattern.compile("^D\\d.*");
    private static final Pattern SEPARATOR_ROW = Pattern.compile("[ :|-]*-[ :|-]*");
    private static final Pattern NUMBER_OF_STAGE = Pattern.compile("(\\d+)([a-z]*)");
    private static final Pattern NUMBER_RANGE = Pattern.compile("(?<![\\w-])(\\d+) *[\u2013-] *(\\d+)(?!\\w)");
    private static final Pattern LETTER_RANGE = Pattern.compile("(?<![\\w-])(\\d+)([a-z]) +to +(\\d+)([a-z])(?!\\w)");
    private static final Pattern TOKEN = Pattern.compile("(?<![\\w-])(-?\\d+[a-z]*)(?!\\w)");
    private static final Pattern DELIVERABLE_IN_CELL = Pattern.compile("D(\\d+)");

    /** A markdown table: the line it starts at, its header cells, and its data rows. */
    private record Table(int line, List<String> header, List<List<String>> rows) {
    }

    private static List<Table> tablesOf(String[] lines, boolean[] code) {
        List<Table> tables = new ArrayList<>();
        int start = -1;
        List<String> block = new ArrayList<>();
        for (int i = 0; i <= lines.length; i++) {
            boolean row = i < lines.length && !code[i] && lines[i].strip().startsWith("|");
            if (row) {
                if (start < 0) {
                    start = i;
                }
                block.add(lines[i]);
            } else if (start >= 0) {
                tables.add(tableOf(start, block));
                start = -1;
                block = new ArrayList<>();
            }
        }
        return tables;
    }

    private static Table tableOf(int line, List<String> block) {
        List<String> header = cellsOf(block.get(0));
        List<List<String>> rows = new ArrayList<>();
        for (int k = 1; k < block.size(); k++) {
            if (!SEPARATOR_ROW.matcher(block.get(k).strip()).matches()) {
                rows.add(cellsOf(block.get(k)));
            }
        }
        return new Table(line, header, rows);
    }

    private static List<String> cellsOf(String line) {
        String s = line.strip();
        if (s.startsWith("|")) {
            s = s.substring(1);
        }
        if (s.endsWith("|")) {
            s = s.substring(0, s.length() - 1);
        }
        List<String> cells = new ArrayList<>();
        for (String cell : s.split("\\|", -1)) {
            cells.add(cell.strip());
        }
        return cells;
    }

    /** The stage ids a spec table's stage cell names: single ids, ranges such as 1–7, and letter ranges such as 25a to 25c. */
    private static List<String> namedBy(String cell, List<String> ids) {
        String text = cell.replaceAll("\\([^)]*\\)", " ");
        List<String> named = new ArrayList<>();
        Matcher range = NUMBER_RANGE.matcher(text);
        while (range.find()) {
            int from = Integer.parseInt(range.group(1));
            int to = Integer.parseInt(range.group(2));
            for (String id : ids) {
                Matcher n = NUMBER_OF_STAGE.matcher(id);
                if (n.matches() && Integer.parseInt(n.group(1)) >= from && Integer.parseInt(n.group(1)) <= to
                        && !named.contains(id)) {
                    named.add(id);
                }
            }
        }
        Matcher letters = LETTER_RANGE.matcher(text);
        while (letters.find()) {
            if (!letters.group(1).equals(letters.group(3))) {
                continue;
            }
            for (String id : ids) {
                Matcher n = NUMBER_OF_STAGE.matcher(id);
                if (n.matches() && n.group(1).equals(letters.group(1)) && n.group(2).length() == 1
                        && n.group(2).compareTo(letters.group(2)) >= 0 && n.group(2).compareTo(letters.group(4)) <= 0
                        && !named.contains(id)) {
                    named.add(id);
                }
            }
        }
        Matcher token = TOKEN.matcher(text);
        while (token.find()) {
            if (ids.contains(token.group(1)) && !named.contains(token.group(1))) {
                named.add(token.group(1));
            }
        }
        return named;
    }

    private static final Pattern STAGE_FORM_A = Pattern.compile("^(?:\\d+[a-z]?\\. +)?Stage +([\\-\u2212]?\\d+[a-z]*) +[\u2014\u2013\\-] +(.+)$");
    private static final Pattern STAGE_FORM_B = Pattern.compile("^(?:\\d+[a-z]?\\. +)?([A-Z]+(?:-[A-Z]+[0-9]*)?[0-9]*[a-z]*) +[\u2014\u2013\\-] +(.+)$");

    /** The stage a heading names in one of the two forms, or null when it names none. */
    private static PlanStage stageOf(String text) {
        Matcher formA = STAGE_FORM_A.matcher(text);
        if (formA.matches()) {
            return new PlanStage(formA.group(1).replace('\u2212', '-'), formA.group(2).trim(), "stage", "");
        }
        Matcher formB = STAGE_FORM_B.matcher(text);
        if (formB.matches()) {
            String id = formB.group(1);
            String kind = id.matches("C\\d+") ? "checkpoint" : id.startsWith("REL") ? "release" : "stage";
            return new PlanStage(id, formB.group(2).trim(), kind, "");
        }
        return null;
    }

    /** The note after a container heading in the list of what was not placed. */
    public static final String CONTAINER_NOTE = " — container, children placed";

    private static final Pattern HEADING = Pattern.compile("^(#{1,6}) +(.+?) *$");
    private static final Pattern PHASE_HEADING = Pattern.compile("^(?:\\d+[a-z]?\\. +)?(?:Stage|Phase) +([0-9A-Za-z_]+)");
    private static final Pattern ROW = Pattern.compile("^\\s*(?:[-*]|\\d+\\.) +\\S|^\\s*\\|");
    private static final Pattern BOLD_STEP_ITEM = Pattern.compile("^(?:[-*]|\\d+\\.) +\\*\\*(.+?)\\*\\*");
    private static final Pattern STEP_ID = Pattern.compile("^([A-Z]+\\d+[a-z_0-9]*|\\d+(?:\\.\\d+)*[a-z]?)(?=\\s|$|[—–:])");
    private static final Pattern CHECKPOINT_ID = Pattern.compile("C\\d+[a-z]*");
    private static final Pattern DELIVERABLES_HEADING = Pattern.compile("^(?:\\d+\\. +)?Deliverables\\b.*");
    private static final Pattern DELIVERABLE = Pattern.compile("^[A-Z]\\. +.*");

    private enum Kind { PHASE, CONTAINER, STAGE, UNPLACED }

    private record Heading(int line, int level, String text) {
    }

    private OldPlanReader() {
    }

    /**
     * The phases of an old plan and the headings that fit nowhere.
     *
     * @param planText the plan document's text
     * @param planDocument the plan document, held as the plan of each phase read from it
     * @return the phases, and the not-placed headings in document order
     */
    public static Read read(String planText, String planDocument) {
        String[] lines = planText.split("\\R", -1);
        boolean[] code = codeLines(lines);
        List<Heading> headings = headingsOf(lines, code, true);
        int count = headings.size();
        int[] end = new int[count];
        int[] parent = new int[count];
        boolean[] phaseLike = new boolean[count];
        for (int i = 0; i < count; i++) {
            Heading heading = headings.get(i);
            end[i] = count;
            for (int j = i + 1; j < count; j++) {
                if (headings.get(j).level() <= heading.level()) {
                    end[i] = j;
                    break;
                }
            }
            parent[i] = -1;
            for (int j = i - 1; j >= 0; j--) {
                if (headings.get(j).level() < heading.level()) {
                    parent[i] = j;
                    break;
                }
            }
            phaseLike[i] = (heading.level() == 2 || heading.level() == 3) && PHASE_HEADING.matcher(heading.text()).find();
        }
        Kind[] kind = new Kind[count];
        for (int i = 0; i < count; i++) {
            if (!phaseLike[i]) {
                continue;
            }
            Heading heading = headings.get(i);
            boolean container = false;
            if (heading.level() == 2) {
                for (int j = i + 1; j < end[i]; j++) {
                    if (headings.get(j).level() == 3 && phaseLike[j]) {
                        container = true;
                        break;
                    }
                }
            }
            if (container) {
                kind[i] = Kind.CONTAINER;
            } else {
                kind[i] = holdsSomething(lines, code, headings, i, end[i]) ? Kind.PHASE : Kind.UNPLACED;
            }
        }
        for (int i = 0; i < count; i++) {
            if (kind[i] != null) {
                continue;
            }
            Heading heading = headings.get(i);
            int up = parent[i];
            boolean stage = up >= 0 && kind[up] == Kind.PHASE && heading.level() == headings.get(up).level() + 1 && stepOf(heading.text()) != null;
            kind[i] = stage ? Kind.STAGE : Kind.UNPLACED;
        }
        List<Phase> phases = new ArrayList<>();
        List<String> unplaced = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            Heading heading = headings.get(i);
            switch (kind[i]) {
                case CONTAINER -> unplaced.add(heading.text() + CONTAINER_NOTE);
                case UNPLACED -> unplaced.add(heading.text());
                case PHASE -> phases.add(phaseOf(lines, code, headings, kind, parent, i, planDocument));
                case STAGE -> {
                }
            }
        }
        return new Read(List.copyOf(phases), List.copyOf(unplaced));
    }

    /**
     * The deliverables of a spec: under a level-2 Deliverables heading, each level-3 heading that starts with a letter and a point.
     *
     * @param specText the spec's text
     * @return the deliverables by their full heading text, in order; empty when the spec has no such heading
     */
    public static List<String> deliverablesOf(String specText) {
        String[] lines = specText.split("\\R", -1);
        List<Heading> headings = headingsOf(lines, codeLines(lines), false);
        List<String> deliverables = new ArrayList<>();
        boolean under = false;
        for (Heading heading : headings) {
            if (heading.level() <= 2) {
                under = heading.level() == 2 && DELIVERABLES_HEADING.matcher(heading.text()).matches();
            } else if (under && heading.level() == 3 && DELIVERABLE.matcher(heading.text()).matches()) {
                deliverables.add(heading.text());
            }
        }
        return List.copyOf(deliverables);
    }

    private static boolean[] codeLines(String[] lines) {
        boolean[] code = new boolean[lines.length];
        boolean fenced = false;
        for (int i = 0; i < lines.length; i++) {
            if (lines[i].stripLeading().startsWith("```")) {
                fenced = !fenced;
                code[i] = true;
            } else {
                code[i] = fenced;
            }
        }
        return code;
    }

    private static List<Heading> headingsOf(String[] lines, boolean[] code, boolean withoutTitle) {
        List<Heading> headings = new ArrayList<>();
        boolean titleSeen = !withoutTitle;
        for (int i = 0; i < lines.length; i++) {
            if (code[i]) {
                continue;
            }
            Matcher found = HEADING.matcher(lines[i]);
            if (!found.matches()) {
                continue;
            }
            int level = found.group(1).length();
            if (!titleSeen && level == 1) {
                titleSeen = true;
                continue;
            }
            headings.add(new Heading(i, level, found.group(2)));
        }
        return headings;
    }

    private static boolean holdsSomething(String[] lines, boolean[] code, List<Heading> headings, int at, int endHeading) {
        if (endHeading > at + 1) {
            return true;
        }
        int from = headings.get(at).line() + 1;
        int to = endHeading < headings.size() ? headings.get(endHeading).line() : lines.length;
        for (int i = from; i < to; i++) {
            if (!code[i] && ROW.matcher(lines[i]).find()) {
                return true;
            }
        }
        return false;
    }

    private static Phase phaseOf(String[] lines, boolean[] code, List<Heading> headings, Kind[] kind, int[] parent, int at, String planDocument) {
        Heading heading = headings.get(at);
        Matcher named = PHASE_HEADING.matcher(heading.text());
        named.find();
        List<Step> stages = new ArrayList<>();
        int from = heading.line() + 1;
        int to = at + 1 < headings.size() ? headings.get(at + 1).line() : lines.length;
        for (int i = from; i < to; i++) {
            if (code[i]) {
                continue;
            }
            Matcher item = BOLD_STEP_ITEM.matcher(lines[i]);
            if (item.find()) {
                Step step = stepOf(item.group(1));
                if (step != null) {
                    stages.add(step);
                }
            }
        }
        for (int j = at + 1; j < headings.size(); j++) {
            if (kind[j] == Kind.STAGE && parent[j] == at) {
                stages.add(stepOf(headings.get(j).text()));
            }
        }
        return new Phase(named.group(1), heading.text(), planDocument, List.copyOf(stages));
    }

    private static Step stepOf(String text) {
        Matcher id = STEP_ID.matcher(text.strip());
        if (!id.find()) {
            return null;
        }
        String name = id.group(1);
        String title = text.strip().substring(id.end()).replaceFirst("^[\\s—–:.-]+", "").strip();
        return new Step(name, title, CHECKPOINT_ID.matcher(name).matches() ? name : "");
    }
}
