package org.jawata.mcp.execution;

/**
 * The one place of the rule that a seat that must not write, hired on a brain whose writes nothing but an instruction holds back, is told
 * so in words (28h-bugfixes 2d, row C27-51, his decision 16 of 2026-12-12): a WARNING in the hire's report and in the Seats page's rows,
 * never a refusal. His ruling of 2026-11-23 stands: the engine does not prevent a brain he chose, so nothing here refuses, stops or changes
 * a hire or a stored brain.
 */
public final class SeatWriteWarning {

    private SeatWriteWarning() {
    }

    /**
     * The warning for one seat on one brain, or none.
     *
     * @param seat         the seat's name
     * @param seatMayWrite whether the seat may use its program's own file editors, as the engine already decides it ({@link SeatHire#editsFiles})
     * @param brainLabel   the brain's name as a person reads it
     * @param containment  what holds this brain's writes back, as its dialect reports it
     * @return the sentence when the seat must not write and nothing but an instruction holds the brain back; none otherwise
     */
    public static java.util.Optional<String> of(String seat, boolean seatMayWrite, String brainLabel, WriteContainment containment) {
        if (seatMayWrite || containment.isContained()) {
            return java.util.Optional.empty();
        }
        return java.util.Optional.of(ProgramRoleTable.warningSentence(seat, brainLabel, containment));
    }

    /**
     * The warning of {@link #of} with what a reader of the hire's answer or manifest needs to act on it: the seat, the brain, what holds the
     * brain's writes back and the sentence.
     *
     * @param seat  the seat's name
     * @param brain the brain's name as a person reads it
     * @param basis what holds the brain's writes back (a {@link WriteContainment.Basis} name)
     * @param text  the sentence of {@link #of}
     */
    public record Warning(String seat, String brain, String basis, String text) {

        /** The member a hire's answer and run manifest carry under the key {@code seatWriteWarning}. */
        public java.util.Map<String, Object> asMap() {
            java.util.Map<String, Object> map = new java.util.LinkedHashMap<>();
            map.put("seat", seat);
            map.put("brain", brain);
            map.put("basis", basis);
            map.put("text", text);
            return map;
        }

        /** The given warnings with this sentence after them, the list given left as it is. */
        public java.util.List<String> appendedTo(java.util.List<String> warnings) {
            java.util.List<String> all = new java.util.ArrayList<>(warnings);
            all.add(text);
            return java.util.List.copyOf(all);
        }
    }

    /**
     * The warning of a seat on its brain as the data a hire's answer and manifest carry, made from the one cell the seat has on its program
     * ({@link SeatHire#onItsProgram()}): the Seats row and the table say the same sentence.
     *
     * @param seat the seat as it is hired, with its brain
     * @return the warning when the seat's cell is a warning; none for any other state
     */
    public static java.util.Optional<Warning> about(SeatHire seat) {
        ProgramRoleTable.Cell cell = seat.onItsProgram();
        if (cell.state() != ProgramRoleTable.State.WARNED) {
            return java.util.Optional.empty();
        }
        String basis = seat.brain().adapter().writeContainment(seat.writes()).basis().name();
        return java.util.Optional.of(new Warning(seat.seat(), seat.brain().label(), basis, cell.sentence()));
    }
}
