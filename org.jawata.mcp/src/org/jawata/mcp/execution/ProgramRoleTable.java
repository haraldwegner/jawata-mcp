package org.jawata.mcp.execution;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The table program x role (28h-bugfixes Stage 2d, step 3): for each of the five programs and each role of a seat, whether a hire runs, is
 * warned or is refused, with the sentence of the engine's own refusal or warning.
 */
public final class ProgramRoleTable {

    /** What happens to a hire of a program in a role. */
    public enum State {
        /** The hire runs. */
        RUN,
        /** The hire runs and its report carries a warning. */
        WARNED,
        /** The hire is refused before it starts. */
        REFUSED
    }

    /** The kinds of seat the engine tells apart. */
    public enum Role {
        /** A seat that lists an own file editor. */
        WRITER("writer", List.of("inspect", "Edit")),
        /** A seat that lists an own file reader and no editor. */
        READER("reader", List.of("inspect", "Read")),
        /** A seat that lists neither: it must not write. */
        MUST_NOT_WRITE("must-not-write", List.of("inspect"));

        private final String word;
        private final List<String> tools;

        Role(String word, List<String> tools) {
            this.word = word;
            this.tools = tools;
        }

        /** The word the table prints, which is also the name of the seat the table builds for the role. */
        public String word() {
            return word;
        }

        /** The tool list of the seat the table builds for the role. */
        public List<String> tools() {
            return tools;
        }
    }

    /** One cell: what happens, and the sentence that says so. */
    public record Cell(State state, String sentence) {
    }

    private final Map<SeatHire.Brain, Map<Role, Cell>> cells;

    private ProgramRoleTable(Map<SeatHire.Brain, Map<Role, Cell>> cells) {
        this.cells = cells;
    }

    /** The table, generated from the adapters and from what each program can carry. */
    public static ProgramRoleTable build() {
        Map<SeatHire.Brain, Map<Role, Cell>> cells = new LinkedHashMap<>();
        for (SeatHire.Brain program : SeatHire.Brain.programs()) {
            Map<Role, Cell> row = new EnumMap<>(Role.class);
            for (Role role : Role.values()) {
                row.put(role, cellOf(program, role));
            }
            cells.put(program, row);
        }
        return new ProgramRoleTable(cells);
    }

    /**
     * The first tool of a seat's list that the brain's dialect cannot carry, as the sentence that refuses it: an own editor on a brain that
     * cannot change code, or an own reader on a brain that offers no built-in reader.
     *
     * @return the sentence, or none when the brain carries every name
     */
    static Optional<String> refusalOf(List<String> names, SeatHire.Brain brain) {
        for (String name : names) {
            boolean cannot = ProgramOwnTools.isEditor(name) && !brain.can(SeatHire.Brain.Can.CHANGE_CODE)
                || ProgramOwnTools.isReader(name) && !brain.can(SeatHire.Brain.Can.READ_FILES);
            if (cannot) {
                return Optional.of("seat lists " + name + " on brain " + brain.label() + ", whose dialect cannot carry it");
            }
        }
        return Optional.empty();
    }

    /** The warning of a seat that must not write, on a brain whose writes nothing but an instruction holds back; the one place of its words. */
    static String warningSentence(String seat, String brainLabel, WriteContainment containment) {
        return "seat " + seat + " must not write, and on the brain " + brainLabel + " " + containment.report()
            + "; the hire runs all the same, and the files it changed are listed in changedFiles";
    }

    private static Cell cellOf(SeatHire.Brain program, Role role) {
        Optional<String> refusal = refusalOf(role.tools(), program);
        if (refusal.isPresent()) {
            return new Cell(State.REFUSED, refusal.get());
        }
        SeatHire seat = new SeatHire(role.word(), program, null, role.tools(), HiredBrain.Ceilings.none(), "");
        WriteContainment containment = seat.dialect(new SelfEndpoint("http://localhost/mcp", "table", null), List.of()).writeContainment();
        return SeatWriteWarning.of(role.word(), seat.editsFiles(), program.label(), containment)
            .map(warning -> new Cell(State.WARNED, warning))
            .orElseGet(() -> new Cell(State.RUN, "the hire runs: " + containment.report()));
    }

    /** The programs, in the order the engine lists them. */
    public List<SeatHire.Brain> programs() {
        return List.copyOf(cells.keySet());
    }

    /** The roles, in table order. */
    public List<Role> roles() {
        return List.of(Role.values());
    }

    /** The cell of a program in a role. */
    public Cell cell(SeatHire.Brain program, Role role) {
        return cells.get(program).get(role);
    }

    /** The table as plain text, one line per program and role: {@code program | role | state | sentence}. */
    public String render() {
        List<String> lines = new ArrayList<>();
        for (SeatHire.Brain program : programs()) {
            for (Role role : roles()) {
                Cell cell = cell(program, role);
                lines.add(program.label() + " | " + role.word() + " | " + cell.state().name() + " | " + cell.sentence());
            }
        }
        return String.join("\n", lines);
    }
}
