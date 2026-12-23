package org.jawata.mcp.tools;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import org.jawata.mcp.ShippedTools;
import org.jawata.mcp.engine.ProviderPorts;
import org.jawata.mcp.fixtures.InertShippedTools;
import org.jawata.mcp.learn.GatedStep;
import org.jawata.mcp.learn.PlannedStep;
import org.jawata.mcp.learn.ProjectRecord;
import org.jawata.mcp.learn.ProjectRecord.Sprint;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.mcp.step.GateOutcome;
import org.jawata.mcp.step.PlanId;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Which tools ship can be ASKED (Sprint 28g C9a-1).
 *
 * <p>It could not before: the list lived inside a private method of the application, so every
 * statement about it was a hand-kept copy, and the copies drifted. {@link ShippedTools#build} is the
 * one producer, and these tests build the real set with inert wiring and ask it.</p>
 */
class ShippedToolsTest {

    @Test
    @DisplayName("the real set builds with inert wiring, and every tool has its own name")
    void theRealSetBuildsAndEveryNameIsDistinct() {
        List<String> all = new ArrayList<>();
        for (Tool tool : InertShippedTools.tools()) {
            all.add(tool.getName());
        }

        assertAll(
            () -> assertEquals(new HashSet<>(all).size(), all.size(),
                "two tools answer to one name: " + all),
            () -> assertTrue(all.containsAll(List.of("health_check", "experience", "hire",
                    "rename_symbol", "inspect", "refactoring", "debug", "profile", "run_tests", "git", "publish")),
                "the anchors a real set must hold: " + all),
            () -> assertTrue(all.size() > 30, "a real set, not a stub: " + all.size()));
    }

    @Test
    @DisplayName("building the set registers nothing, so asking which tools ship does not publish them")
    void buildingTheSetRegistersNothing() {
        ToolRegistry registry = new ToolRegistry();

        ShippedTools.neutral(InertShippedTools.wiring(registry), org.jawata.mcp.fixtures.PortsForTests.of(() -> null, () -> null, java.util.List::of, () -> org.jawata.spi.lang.LoadedWorkspace.NONE, () -> null, () -> null, () -> null, files -> null, java.util.List::of, java.util.List::of));

        assertEquals(0, registry.getToolCount(),
            "the producer builds; only the application registers what it returns");
    }

    /** The plan_board tool exactly as {@link ShippedTools} builds it over {@code record}, called on a fresh plan file; answers the file's text. */
    private static String shippedBoardDrawnFrom(ProjectRecord record, Path directory) throws IOException {
        ShippedTools.Wiring wiring = InertShippedTools.wiring(new ToolRegistry(), record);
        ShippedTools.Built built = ShippedTools.neutral(wiring, org.jawata.mcp.fixtures.PortsForTests.of(() -> null, () -> null, java.util.List::of,
            () -> org.jawata.spi.lang.LoadedWorkspace.NONE, () -> null, () -> null, () -> null, files -> null, java.util.List::of, java.util.List::of));
        Tool board = built.tools().stream().filter(tool -> "plan_board".equals(tool.getName())).findFirst().orElseThrow();
        Path file = directory.resolve("shipped-plan.md");
        Files.writeString(file, "# Plan\n\n" + PlanBoardTool.BEGIN + "\n" + PlanBoardTool.END + "\n");

        ToolResponse response = board.execute(new ObjectMapper().createObjectNode().put("file", file.toString()));

        assertTrue(response.isSuccess(), String.valueOf(response));
        return Files.readString(file);
    }

    @Test
    @DisplayName("the shipped plan_board draws the stage of the project record, with its name and its check bar")
    void theShippedPlanBoardDrawsTheStageOfTheRecord(@TempDir Path scratch) throws IOException {
        ProjectRecord record = ProjectRecord.keptInFile(scratch.resolve("project-control.json"), null);
        Sprint sprint = record.addSprint("28j");
        sprint.addStage("1", "", "First", "from the plan", "", false, "");
        PlanId work = record.ledger().openSprint("work one", "", List.of(
            new PlannedStep("step 0", "compile_workspace", new ObjectMapper().createObjectNode(), null, false, false),
            new PlannedStep("step 1", "compile_workspace", new ObjectMapper().createObjectNode(), null, false, false)));
        record.attach(work, "28j", "1");
        record.ledger().advanceIfGatePassed(work, new GateOutcome("compile_workspace", new ObjectMapper().createObjectNode(), 0, true));

        String text = shippedBoardDrawnFrom(record, scratch);

        assertTrue(text.contains("- 28j stage 1 First: checks 1 of 2\n"), text);
    }

    @Test
    @DisplayName("the shipped plan_board over a record with no stage draws the old block, without a stage line")
    void theShippedPlanBoardOverARecordWithNoStageDrawsTheOldBlock(@TempDir Path scratch) throws IOException {
        ProjectRecord record = ProjectRecord.keptInFile(scratch.resolve("project-control.json"), null);
        record.ledger().open(List.of(new GatedStep(0, "compile_workspace", new ObjectMapper().createObjectNode())));

        String text = shippedBoardDrawnFrom(record, scratch);

        assertAll(
            () -> assertTrue(text.contains("| plan | state | passed | steps |"), text),
            () -> assertFalse(text.contains(" stage "), text));
    }

    @Test
    @DisplayName("every name the registry's policy sets mention is a tool that ships")
    void theRegistrysNameKeyedPolicyNamesOnlyShippedTools() {
        Set<String> stale = new TreeSet<>(ToolRegistry.namesFixedByPolicy());
        stale.removeAll(InertShippedTools.names());

        assertEquals(Set.of(), stale,
            "READ_ONLY_NAMES and NO_STEER hold names of tools that no longer ship. A policy keyed"
                + " by name fails open when a tool is renamed, because no reference-updating"
                + " refactoring touches a string; this is the check that does");
    }

    /** The production source folder org.jawata.mcp/src, found by walking up from the working folder. */
    private static Path productionSourceFolder() {
        Path folder = Path.of("").toAbsolutePath();
        while (folder != null && !folder.resolve("org.jawata.mcp/src").toFile().isDirectory()) {
            folder = folder.getParent();
        }
        assertTrue(folder != null, "org.jawata.mcp/src not found above the working folder");
        return folder.resolve("org.jawata.mcp/src");
    }

    @Test
    @DisplayName("each navigation tool has one production constructor, and ShippedTools is the one place that builds it")
    void eachNavigationToolHasOneProductionConstructor() throws IOException {
        Path source = productionSourceFolder();
        for (Class<?> type : List.of(SearchSymbolsTool.class, FindRefsTool.class)) {
            String name = type.getSimpleName();
            assertEquals(1, type.getConstructors().length, name + " has more than one public constructor");
            java.util.regex.Pattern construction =
                java.util.regex.Pattern.compile("new\\s+(org\\.jawata\\.mcp\\.tools\\.)?" + name + "\\s*\\(");
            List<String> sites = new ArrayList<>();
            try (java.util.stream.Stream<Path> walk = Files.walk(source)) {
                for (Path file : walk.filter(p -> p.toString().endsWith(".java")).toList()) {
                    java.util.regex.Matcher matcher = construction.matcher(Files.readString(file));
                    while (matcher.find()) {
                        sites.add(file.getFileName().toString());
                    }
                }
            }
            assertEquals(List.of("ShippedTools.java"), sites,
                name + " is constructed in production code at: " + sites);
        }
    }

    @Test
    @DisplayName("the neutral navigation tools name no JDT type, no IJdtService and nothing of org.jawata.mcp.java")
    void theNeutralNavigationToolsNameNoJdtType() throws IOException {
        Path tools = productionSourceFolder().resolve("org/jawata/mcp/tools");
        for (String file : List.of("SearchSymbolsTool.java", "FindRefsTool.java")) {
            String text = Files.readString(tools.resolve(file));
            assertAll(
                () -> assertFalse(text.contains("IJdtService"), file + " names IJdtService"),
                () -> assertFalse(text.contains("org.eclipse.jdt"), file + " names org.eclipse.jdt"),
                () -> assertFalse(text.contains("org.jawata.mcp.java"), file + " names org.jawata.mcp.java"));
        }
    }
}
