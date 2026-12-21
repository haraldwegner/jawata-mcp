package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.jawata.mcp.learn.OldPlanReader.Phase;
import org.jawata.mcp.learn.OldPlanReader.Read;
import org.jawata.mcp.learn.OldPlanReader.Step;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The import shows an old plan in his terms (28i R1.1 step E11, the design's table under its question 9): a phase with its own plan, its steps as
 * stages, a container that is no node, a spec's deliverables, and every heading that fits nowhere listed by name. One case per row of the table,
 * then the golden over a frozen copy of the plan of sprint 28h-bugfixes.
 */
class OldPlanReaderTest {

    private static final String DOCUMENT = "plans/old-plan.md";
    private static final String FROZEN_PATH = "/test-resources/plans/sprint-28h-bugfixes-plan.md";
    private static final String CONTAINER_NOTE = " — container, children placed";

    /** The regression golden over the frozen copy (seen once, written into the evidence file E11-senior.md): phases, stages, not placed. */
    private static final int GOLDEN_PHASES = 16;
    private static final int GOLDEN_STAGES = 59;
    private static final int GOLDEN_UNPLACED = 61;

    private static List<String> phaseNames(Read read) {
        return read.phases().stream().map(Phase::name).toList();
    }

    private static Phase phase(Read read, String name) {
        return read.phases().stream().filter(one -> one.name().equals(name)).findFirst().orElse(null);
    }

    private static List<String> ids(Phase phase) {
        return phase.stages().stream().map(Step::id).toList();
    }

    @Test
    @DisplayName("a Stage heading that holds numbered steps is a phase named by its id, with its plan, and the steps are its stages")
    void aStageHeadingWithStepsIsAPhase() {
        Read read = OldPlanReader.read("# Plan title\n\n### Stage 2e — x\n\n- **W1 first** does a thing\n- **W2 second** does another\n", DOCUMENT);
        assertAll(
            () -> assertEquals(List.of("2e"), phaseNames(read), "the phases"),
            () -> assertEquals(DOCUMENT, phase(read, "2e").plan(), "the plan of the phase"),
            () -> assertEquals(List.of("W1", "W2"), ids(phase(read, "2e")), "the stages"),
            () -> assertEquals("first", phase(read, "2e").stages().get(0).title(), "the title is the rest of the bold text"),
            () -> assertEquals(List.of(), read.unplaced(), "nothing is left over: the title is no node"));
    }

    @Test
    @DisplayName("a numbered Phase heading that holds a row is a phase named by its id")
    void aNumberedPhaseHeadingWithARowIsAPhase() {
        Read read = OldPlanReader.read("# Plan title\n\n## 6a. Phase 3 — x\n\n- a row that is no numbered step\n", DOCUMENT);
        assertAll(
            () -> assertEquals(List.of("3"), phaseNames(read)),
            () -> assertEquals(DOCUMENT, phase(read, "3").plan()),
            () -> assertEquals(List.of(), read.unplaced()));
    }

    @Test
    @DisplayName("a level-2 Phase heading that holds Stage headings is no node: it is listed as container, children placed, and its children are phases")
    void aContainerIsNoNode() {
        Read read = OldPlanReader.read("# Plan title\n\n## 6. Phase 2 — x\n\n### Stage 2a — y\n\n- **W1 a**\n\n### Stage 2b — z\n\n- **W1 b**\n", DOCUMENT);
        assertAll(
            () -> assertEquals(List.of("2a", "2b"), phaseNames(read), "the children are phases, the container is none"),
            () -> assertEquals(List.of("6. Phase 2 — x" + CONTAINER_NOTE), read.unplaced()));
    }

    @Test
    @DisplayName("a step named C1 is a stage with the checkpoint C1; a step named W2 names no checkpoint")
    void aCheckpointStepNamesItsCheckpoint() {
        Read read = OldPlanReader.read("# Plan title\n\n### Stage 2e — x\n\n- **C1 checkpoint**\n- **W2 second**\n", DOCUMENT);
        List<Step> stages = phase(read, "2e").stages();
        assertAll(
            () -> assertEquals(List.of("C1", "W2"), stages.stream().map(Step::id).toList()),
            () -> assertEquals("C1", stages.get(0).checkpoint()),
            () -> assertEquals("", stages.get(1).checkpoint()));
    }

    @Test
    @DisplayName("a sub-heading of a level-2 phase that starts with a step id is a stage, and it is not listed as not placed")
    void aSubHeadingWithAStepIdIsAStage() {
        Read read = OldPlanReader.read("# Plan title\n\n## 5. Stage 1 — x\n\n### 1.0 D4a — z\n\ntext\n\n### C1 — checkpoint of Stage 1\n\ntext\n", DOCUMENT);
        Phase one = phase(read, "1");
        assertAll(
            () -> assertNotNull(one, "the phases: " + phaseNames(read)),
            () -> assertEquals(List.of("1.0", "C1"), ids(one)),
            () -> assertEquals("D4a — z", one.stages().get(0).title()),
            () -> assertEquals("C1", one.stages().get(1).checkpoint()),
            () -> assertEquals(List.of(), read.unplaced()));
    }

    @Test
    @DisplayName("a sub-heading of a phase that names no step is listed by name as not placed")
    void aSubHeadingThatIsNoStepIsListed() {
        Read read = OldPlanReader.read("# Plan title\n\n### Stage 2b — x\n\n- **W1 a**\n\n#### Split of Stage 2b (pm)\n\ntext\n", DOCUMENT);
        assertAll(
            () -> assertEquals(List.of("2b"), phaseNames(read)),
            () -> assertEquals(List.of("Split of Stage 2b (pm)"), read.unplaced()));
    }

    @Test
    @DisplayName("a spec's Deliverables heading with A. and B. headings gives two deliverables; a spec without it gives none")
    void aSpecsDeliverablesAreRead() {
        String spec = "# Spec\n\n## Context\n\n### A. not a deliverable\n\n## Deliverables\n\n### A. One\n\ntext\n\n### B. Two\n\ntext\n\n## Measures\n\n### C. not either\n";
        assertAll(
            () -> assertEquals(List.of("A. One", "B. Two"), OldPlanReader.deliverablesOf(spec)),
            () -> assertEquals(List.of(), OldPlanReader.deliverablesOf("# Spec\n\n## Context\n\n### A. one\n")),
            () -> assertEquals(List.of("A. Numbered"), OldPlanReader.deliverablesOf("# Spec\n\n## 4. Deliverables\n\n### A. Numbered\n")));
    }

    @Test
    @DisplayName("any other heading is listed by name as not placed, in document order")
    void anyOtherHeadingIsListed() {
        Read read = OldPlanReader.read("# Plan title\n\n## Traceability\n\ntext\n\n### Stage 2e — x\n\n- **W1 a**\n\n## Risks\n\ntext\n", DOCUMENT);
        assertAll(
            () -> assertEquals(List.of("2e"), phaseNames(read)),
            () -> assertEquals(List.of("Traceability", "Risks"), read.unplaced()));
    }

    @Test
    @DisplayName("a phase heading with an empty section is listed as not placed and is no phase")
    void anEmptyPhaseHeadingIsListed() {
        Read read = OldPlanReader.read("# Plan title\n\n### Stage 9 — empty\n\n### Stage 2e — x\n\n- **W1 a**\n", DOCUMENT);
        assertAll(
            () -> assertEquals(List.of("2e"), phaseNames(read)),
            () -> assertEquals(List.of("Stage 9 — empty"), read.unplaced()));
    }

    @Test
    @DisplayName("text in a fenced block is no heading and no row")
    void aFencedBlockAddsNothing() {
        Read read = OldPlanReader.read("# Plan title\n\n### Stage 2e — x\n\n- **W1 a**\n\n```\n## not a heading\n- **W9 not a row**\n```\n", DOCUMENT);
        assertAll(
            () -> assertEquals(List.of("W1"), ids(phase(read, "2e"))),
            () -> assertEquals(List.of(), read.unplaced()));
    }

    @Test
    @DisplayName("the document's first level-1 heading is its title: no node and not listed")
    void theTitleAddsNothing() {
        Read read = OldPlanReader.read("# Sprint plan\n\ntext only\n\n## 5. Stage 1 — x\n\n- **W1 a**\n", DOCUMENT);
        assertAll(
            () -> assertEquals(List.of("1"), phaseNames(read), "the title is no phase"),
            () -> assertEquals(List.of(), read.unplaced(), "the title is not listed"));
    }

    // ---- the golden over the frozen copy -------------------------------------------------------------------------------------------------------

    private static String frozen() throws IOException {
        try (InputStream in = OldPlanReaderTest.class.getResourceAsStream(FROZEN_PATH)) {
            assertNotNull(in, "the frozen copy of the plan is on the test classpath: " + FROZEN_PATH);
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    /** The test's own simple scan: the heading texts outside fences, the first level-1 heading (the title) left out. */
    private static List<String> headingsOf(String text) {
        List<String> headings = new ArrayList<>();
        Pattern heading = Pattern.compile("^(#{1,6}) +(.+?) *$");
        boolean fenced = false;
        boolean titleSeen = false;
        for (String line : text.split("\n", -1)) {
            if (line.stripLeading().startsWith("```")) {
                fenced = !fenced;
                continue;
            }
            if (fenced) {
                continue;
            }
            Matcher found = heading.matcher(line);
            if (!found.matches()) {
                continue;
            }
            if (!titleSeen && found.group(1).length() == 1) {
                titleSeen = true;
                continue;
            }
            headings.add(found.group(2));
        }
        return headings;
    }

    @Test
    @DisplayName("the frozen plan of 28h-bugfixes: 2e and 2f are phases, each with its plan; the container heading is no node")
    void theFrozenPlanHasItsPhases() throws IOException {
        Read read = OldPlanReader.read(frozen(), FROZEN_PATH);
        Phase twoE = phase(read, "2e");
        Phase twoF = phase(read, "2f");
        assertAll(
            () -> assertNotNull(twoE, "2e is a phase: " + phaseNames(read)),
            () -> assertNotNull(twoF, "2f is a phase: " + phaseNames(read)),
            () -> assertEquals(FROZEN_PATH, twoE.plan()),
            () -> assertEquals(FROZEN_PATH, twoF.plan()),
            () -> assertTrue(ids(twoE).containsAll(List.of("W0", "W1", "W2")), "the 2e stages: " + ids(twoE)),
            () -> assertFalse(phaseNames(read).contains("2"), "no phase named 2: " + phaseNames(read)),
            () -> assertTrue(read.unplaced().contains("6. Phase 2 — Stages 2a to 2f, built by the team" + CONTAINER_NOTE),
                "the container is listed: " + read.unplaced()));
    }

    @Test
    @DisplayName("the frozen plan: every heading is exactly one of a phase heading, a stage heading, a container or a not-placed entry (the partition)")
    void theFrozenPlanIsPartitioned() throws IOException {
        String text = frozen();
        Read read = OldPlanReader.read(text, FROZEN_PATH);
        List<String> headings = headingsOf(text);
        List<String> phaseHeadings = read.phases().stream().map(Phase::heading).toList();
        List<String> containers = read.unplaced().stream().filter(entry -> entry.endsWith(CONTAINER_NOTE))
            .map(entry -> entry.substring(0, entry.length() - CONTAINER_NOTE.length())).toList();
        List<String> notPlaced = read.unplaced().stream().filter(entry -> !entry.endsWith(CONTAINER_NOTE)).toList();
        List<Step> steps = read.phases().stream().flatMap(one -> one.stages().stream()).toList();
        List<String> inTwo = new ArrayList<>();
        int inNone = 0;
        int stageHeadings = 0;
        for (String one : headings) {
            boolean phaseHeading = phaseHeadings.contains(one);
            boolean stageHeading = steps.stream().anyMatch(step -> one.startsWith(step.id() + " ") && one.endsWith(step.title()));
            boolean container = containers.contains(one);
            boolean unplaced = notPlaced.contains(one);
            int groups = (phaseHeading ? 1 : 0) + (stageHeading ? 1 : 0) + (container ? 1 : 0) + (unplaced ? 1 : 0);
            if (groups == 0) {
                inNone++;
            } else if (groups > 1) {
                inTwo.add(one);
            }
            if (stageHeading) {
                stageHeadings++;
            }
        }
        int phaseCount = phaseHeadings.size();
        int containerCount = containers.size();
        int notPlacedCount = notPlaced.size();
        int stageHeadingCount = stageHeadings;
        int noneCount = inNone;
        assertAll(
            () -> assertEquals(0, noneCount, "headings that are in none of the four groups"),
            () -> assertEquals(List.of(), inTwo, "headings that are in two of the groups"),
            () -> assertEquals(headings.size(), phaseCount + stageHeadingCount + containerCount + notPlacedCount,
                "the four groups together count the headings (phase " + phaseCount + ", stage " + stageHeadingCount + ", container " + containerCount
                    + ", not placed " + notPlacedCount + ")"));
    }

    @Test
    @DisplayName("REGRESSION GOLDEN: the frozen plan reads as this many phases, stages and not-placed entries")
    void theFrozenPlanGolden() throws IOException {
        Read read = OldPlanReader.read(frozen(), FROZEN_PATH);
        int stages = read.phases().stream().mapToInt(one -> one.stages().size()).sum();
        assertAll(
            () -> assertEquals(GOLDEN_PHASES, read.phases().size(), "phases " + phaseNames(read)),
            () -> assertEquals(GOLDEN_STAGES, stages, "stages"),
            () -> assertEquals(GOLDEN_UNPLACED, read.unplaced().size(), "not placed"));
    }
}
