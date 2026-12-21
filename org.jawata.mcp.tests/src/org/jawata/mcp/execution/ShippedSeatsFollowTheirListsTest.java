package org.jawata.mcp.execution;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.jawata.mcp.execution.SeatFiles.SeatFile;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 28hb-202 P4b2: the migration proof over the SHIPPED seat files. A seat's effective {@code tools:} list (categories expanded by
 * {@link SeatCategories}) is the one rule; the four old keys are still in the shipped files and decide nothing.
 */
class ShippedSeatsFollowTheirListsTest {

    private static final Set<String> OWN_EDITORS = Set.of("Edit", "Write", "MultiEdit", "NotebookEdit");

    /** The shipped seat files, read the way {@link ShippedLeadsMayHireTest} reads them, sorted by name. */
    private static List<SeatFile> shipped() {
        return SeatFiles.sealed(SeatFiles.class).seats().stream()
            .sorted(Comparator.comparing(SeatFile::name)).toList();
    }

    /** The seat as a hire holds it: the brain comes from the stored choice, here claude-code, as a real hire gets it. */
    private static SeatHire hired(String seatMarkdown) {
        return SeatHire.read(seatMarkdown).apply(SeatHire.Brain.CLAUDE_CODE, "m", "m");
    }

    /** The value after {@code --tools} in the argv a claude seat's hire starts with, given an endpoint. */
    private static String builtInsOf(String seatMarkdown) {
        List<String> argv = hired(seatMarkdown)
            .dialect(new SelfEndpoint("http://127.0.0.1:1/mcp", "t"), List.of()).command("b", List.of());
        return argv.get(argv.indexOf("--tools") + 1);
    }

    /** The value after {@code --permission-mode} in the argv a seat's claude hire would start with. */
    private static String permissionModeOf(String seatMarkdown) {
        List<String> argv = hired(seatMarkdown).dialect(null, List.of()).command("b", List.of());
        return argv.get(argv.indexOf("--permission-mode") + 1);
    }

    /** The plan mode the old engine gave a seat, from its own flags. */
    private static String planModeBefore(String seatMarkdown) {
        Map<String, String> front = Frontmatter.frontmatter(seatMarkdown);
        boolean changesCode = Frontmatter.readSwitch("changes_code", front.get("changes_code"), false);
        boolean writesStore = Frontmatter.readSwitch("writes_store", front.get("writes_store"), false);
        return changesCode || writesStore ? "manual" : "plan";
    }

    /** The plan mode the list now gives: manual exactly when the list holds an own editor or the experience tool. */
    private static String expectedPlanModeAfter(SeatHire seat) {
        boolean editor = seat.tools().stream().anyMatch(OWN_EDITORS::contains);
        boolean experience = seat.tools().contains("experience");
        return editor || experience ? "manual" : "plan";
    }

    private static String textOf(String name) {
        return shipped().stream().filter(seat -> seat.name().equals(name)).findFirst()
            .orElseThrow(() -> new AssertionError("the studio ships no " + name)).text();
    }

    @Test
    @DisplayName("28hb-202 P4b2 (1): the shipped seats that edit files are exactly developer and senior-developer")
    void exactlyDeveloperAndSeniorDeveloperEditFiles() {
        List<String> editing = shipped().stream()
            .filter(seat -> SeatHire.read(seat.text()).editsFiles())
            .map(SeatFile::name)
            .toList();

        assertEquals(List.of("developer", "senior-developer"), editing,
            "the seats whose list holds Edit, Write, MultiEdit or NotebookEdit");
    }

    @Test
    @DisplayName("28hb-202 P4b2 (2): ux is offered exactly Read,Glob,Grep as built-ins, and every other shipped seat none")
    void onlyUxIsOfferedTheReadOnlyBuiltIns() {
        List<String> mismatches = shipped().stream()
            .filter(seat -> !builtInsOf(seat.text()).equals(seat.name().equals("ux") ? "Read,Glob,Grep" : ""))
            .map(seat -> seat.name() + "=" + builtInsOf(seat.text()))
            .toList();

        assertEquals(List.of(), mismatches, "seats whose built-ins are not the expected ones");
    }

    @Test
    @DisplayName("28hb-202 P4b2 (3): review's allowance lists experience and report's lists field, through the shipped lists")
    void reviewListsExperienceAndReportListsField() {
        SeatHire review = SeatHire.read(textOf("review"));
        SeatHire report = SeatHire.read(textOf("report"));

        assertAll(
            () -> assertTrue(HiredRun.listForTheChoke(review.tools()).contains("experience"),
                "review's allowance: " + HiredRun.listForTheChoke(review.tools())),
            () -> assertTrue(HiredRun.listForTheChoke(report.tools()).contains("field"),
                "report's allowance: " + HiredRun.listForTheChoke(report.tools())));
    }

    @Test
    @DisplayName("28hb-202 P4b2 (4): plan mode is manual exactly for the shipped seats whose list holds an own editor or experience, and plan for every other")
    void planModeFollowsTheListAcrossTheShippedSeats() {
        List<String> mismatches = shipped().stream()
            .filter(seat -> !permissionModeOf(seat.text()).equals(expectedPlanModeAfter(SeatHire.read(seat.text()))))
            .map(SeatFile::name)
            .toList();

        assertEquals(List.of(), mismatches, "seats whose plan mode is not the list's");
    }

    @Test
    @DisplayName("28hb-202 P4b2 (5): every shipped seat file loads with its old keys still in it, and a file with no kind line and no flags loads too")
    void everyShippedSeatLoadsWithOrWithoutTheOldKeys() {
        for (SeatFile seat : shipped()) {
            SeatHire.read(seat.text());
        }
        SeatHire bare = SeatHire.read("---\nname: x\ntools: [inspect]\n---\nbody\n");

        assertEquals(List.of("inspect"), bare.tools());
        assertEquals("x", bare.seat());
    }

    @Test
    @DisplayName("28hb-202 P4b2 (6): the table of shipped seats, before and after, is printed one row per seat")
    void theTableOfShippedSeatsIsPrinted() {
        List<String> differs = new ArrayList<>();
        System.out.println("TABLE seat | editsFiles | built-ins | plan mode before | plan mode after");
        for (SeatFile seat : shipped()) {
            SeatHire loaded = SeatHire.read(seat.text());
            String before = planModeBefore(seat.text());
            String after = permissionModeOf(seat.text());
            String builtIns = builtInsOf(seat.text());
            System.out.println("TABLE " + seat.name() + " | " + loaded.editsFiles() + " | "
                + (builtIns.isEmpty() ? "(none)" : builtIns) + " | " + before + " | " + after);
            if (!before.equals(after)) {
                differs.add(seat.name());
            }
        }
        System.out.println("DIFFERS before/after: " + differs);
        assertFalse(shipped().isEmpty(), "the studio ships seats");
    }

    @Test
    @DisplayName("P7: the shipped ux seat's allowance holds files, the documents tool every other seat holds")
    void theShippedUxAllowanceHoldsFiles() {
        String allowance = HiredRun.listForTheChoke(SeatHire.read(textOf("ux")).tools()).toString();

        assertTrue(allowance.contains("files"), "ux's allowance: " + allowance);
    }

    @Test
    @DisplayName("P7: a ux hire writes its report as a document with files, which refuses code, and ux edits no file by its own editors")
    void aUxHireWritesDocumentsOnlyWithFiles(@org.junit.jupiter.api.io.TempDir java.nio.file.Path folder) throws Exception {
        com.fasterxml.jackson.databind.ObjectMapper json = new com.fasterxml.jackson.databind.ObjectMapper();
        org.jawata.mcp.tools.FilesTool files = new org.jawata.mcp.tools.FilesTool();
        java.nio.file.Path report = folder.resolve("report.md");
        org.jawata.mcp.models.ToolResponse wrote = files.execute(json.createObjectNode()
            .put("action", "write").put("path", report.toString()).put("content", "x"));

        assertTrue(wrote.isSuccess(), "report.md was refused");
        assertEquals("x", java.nio.file.Files.readString(report));

        java.nio.file.Path source = folder.resolve("Foo.java");
        org.jawata.mcp.models.ToolResponse refused = files.execute(json.createObjectNode()
            .put("action", "write").put("path", source.toString()).put("content", "x"));

        assertFalse(refused.isSuccess(), "Foo.java was written");
        assertFalse(java.nio.file.Files.exists(source), "Foo.java exists after the refusal");
        assertFalse(SeatHire.read(textOf("ux")).editsFiles(), "ux edits files by its own editors, so files is not its only way to write");
    }
}
