package org.jawata.mcp.learn;

import java.util.List;

/**
 * The sprint's progress counted from the record: its rows and the whole it adds up to.
 *
 * @param rows  the rows of the progress, one after another
 * @param whole the sum over all the stages of the sprint
 */
record SprintProgress(List<Row> rows, Row whole) {

    /**
     * What a sprint keeps of one row's total of steps: the total it last had, when it last changed and by how many (negative when steps were
     * taken away).
     *
     * @param total     the total of the row the last time it was noted
     * @param changedAt when the total last changed
     * @param by        by how many steps it changed then
     */
    record Kept(int total, java.time.Instant changedAt, int by) {
    }

    /**
     * One row of the progress.
     *
     * @param key    what the row is keyed by
     * @param name   what the row is called
     * @param passed how many of the plan steps passed
     * @param total  how many plan steps were entered
     * @param stages the stages the row counts
     * @param kept   what the sprint kept of the row's total when it last changed; null when it kept nothing
     * @param zone   the zone of the record's clock, in which the date of the change is told
     */
    record Row(String key, String name, int passed, int total, List<String> stages, Kept kept, java.time.ZoneId zone) {

        /** A row with nothing kept of its changes. */
        Row(String key, String name, int passed, int total, List<String> stages) {
            this(key, name, passed, total, stages, null, java.time.ZoneOffset.UTC);
        }

        /** This row with what the sprint kept of it and the zone its date is told in. */
        Row withKept(Kept held, java.time.ZoneId inZone) {
            return new Row(key, name, passed, total, stages, held, inZone);
        }

        /** When the row's total last changed; null when it never changed since it was first seen with no steps. */
        public java.time.Instant changedAt() {
            return kept == null || kept.by() == 0 ? null : kept.changedAt();
        }

        /** By how many steps the total last changed, negative when steps were taken away; null when it never changed. */
        public Integer changedBy() {
            return kept == null || kept.by() == 0 ? null : Integer.valueOf(kept.by());
        }

        /** The row said in words as {@link #said()} says it, then the last change: "; 3 added on 2026-12-20" or "; 2 taken away on 2026-12-20". */
        public String saidWithChange() {
            if (changedAt() == null) {
                return said();
            }
            java.time.LocalDate date = java.time.LocalDate.ofInstant(kept.changedAt(), zone);
            int by = kept.by();
            return said() + "; " + (by > 0 ? by + " added" : -by + " taken away") + " on " + date;
        }

        /** The share of the steps that passed, rounded down; null when the row has no steps (total 0). */
        public Integer percent() {
            if (total == 0) {
                return null;
            }
            return passed * 100 / total;
        }

        /** What kind of row this is: the key up to its first colon ({@code deliverable}, {@code fixes}, {@code unplaced}, {@code release}, {@code whole}). */
        public String kind() {
            int colon = key.indexOf(':');
            return colon < 0 ? key : key.substring(0, colon);
        }

        /** The row said in words: "passed of total steps", or "no steps yet" when it has none. */
        public String said() {
            return total == 0 ? "no steps yet" : passed + " of " + total + " steps";
        }
    }
}
