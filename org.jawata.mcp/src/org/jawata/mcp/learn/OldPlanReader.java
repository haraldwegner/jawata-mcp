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
