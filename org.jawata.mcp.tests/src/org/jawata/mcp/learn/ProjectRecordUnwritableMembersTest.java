package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;

import org.jawata.mcp.agent.Channel;
import org.jawata.mcp.learn.ReleaseOrder.How;
import org.jawata.mcp.learn.ReleaseOrder.State;
import org.jawata.mcp.step.PlanId;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * The members that act on what a record holds are refused on a record whose file cannot be read (28i R1.1 B2 cut, step E8b; ledger row
 * 28i-R11pm-6): the gate's notes, a published repository, a plan hung under a stage and the hand-on of an order. Each starts from a record that
 * WAS readable and holds what the member acts on, then the file is overwritten with content that cannot be read as a record; the member
 * answers what it answers for "nothing changed", and neither the record in memory, its history nor the file is touched.
 */
class ProjectRecordUnwritableMembersTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static final String A_GIT_CONFLICT = "<<<<<<< HEAD\n{\"sprints\":[]}\n=======\n{\"sprints\":[{\"name\":\"28z\"}]}\n>>>>>>> other\n";

    private static final String BROKEN_CONTENT = "this is not json {{{ at all";

    private static final String FIRST = "/work/engine";
    private static final String SECOND = "/work/plans";

    @TempDir
    Path folder;

    /** A record kept in a file, with one sprint whose stage ships two repositories and one open release order for it. */
    private ProjectRecord recordWithAnOpenOrder(Path file) {
        ProjectRecord record = ProjectRecord.keptInFile(file, null);
        assertTrue(record.addSprint("s1").addStage("st1", "", "title", "origin", "", true, "", List.of(FIRST, SECOND)), "CONTROL: the stage was not added");
        assertTrue(record.openReleaseOrder(Channel.HOST, "", How.TYPED_WORD, Instant.parse("2026-12-12T10:00:00Z")).applied(), "CONTROL: the order was not opened");
        return record;
    }

    /** Overwrites the file of a readable record with content that cannot be read; the bytes written are returned. */
    private static byte[] unreadable(Path file, String content) throws IOException {
        Files.writeString(file, content);
        return Files.readAllBytes(file);
    }

    @Test
    @DisplayName("(1) gateWentGreen and gateWentRed on a record whose file cannot be read answer false, the order keeps its gate notes and the history is as before, and the file is as written")
    void theGateIsNotNotedOnAnUnreadableRecord() throws IOException {
        Path file = folder.resolve("project-control.json");
        ProjectRecord record = recordWithAnOpenOrder(file);
        assertTrue(record.gateWentGreen(FIRST, "c1"), "CONTROL: a readable record takes the green gate");
        ReleaseOrder gatesBefore = record.releaseOrder().orElseThrow();
        List<ProjectRecord.CommandEntry> historyBefore = record.history();
        byte[] written = unreadable(file, A_GIT_CONFLICT);

        boolean green = record.gateWentGreen(SECOND, "c2");
        boolean red = record.gateWentRed(FIRST, "c1", "a test failed");

        assertAll(
            () -> assertFalse(green, "a green gate was noted on a record that cannot be written"),
            () -> assertFalse(red, "a red gate was noted on a record that cannot be written"),
            () -> assertEquals(gatesBefore, record.releaseOrder().orElseThrow(), "the order's gate notes changed in memory"),
            () -> assertEquals(historyBefore, record.history(), "a history entry was made"),
            () -> assertArrayEquals(written, Files.readAllBytes(file), "the file is not as the test wrote it"));
    }

    @Test
    @DisplayName("(2) repositoryPublished on a record whose file cannot be read answers false, the order's published list and state are as before, and the file is as written")
    void aPublishedRepositoryIsNotNotedOnAnUnreadableRecord() throws IOException {
        Path file = folder.resolve("project-control.json");
        ProjectRecord record = recordWithAnOpenOrder(file);
        ReleaseOrder before = record.releaseOrder().orElseThrow();
        List<ProjectRecord.CommandEntry> historyBefore = record.history();
        byte[] written = unreadable(file, BROKEN_CONTENT);

        boolean published = record.repositoryPublished(FIRST);

        assertAll(
            () -> assertFalse(published, "a repository was noted as published on a record that cannot be written"),
            () -> assertEquals(List.of(), record.releaseOrder().orElseThrow().published(), "the order's published list changed in memory"),
            () -> assertEquals(State.OPEN, record.releaseOrder().orElseThrow().state(), "the order's state changed in memory"),
            () -> assertEquals(before, record.releaseOrder().orElseThrow(), "the order changed in memory"),
            () -> assertEquals(historyBefore, record.history(), "a history entry was made"),
            () -> assertArrayEquals(written, Files.readAllBytes(file), "the file is not as the test wrote it"));
    }

    @Test
    @DisplayName("(3) attach on a record whose file cannot be read answers false, the plan hangs under no stage, and the file is as written")
    void aPlanIsNotHungUnderAStageOnAnUnreadableRecord() throws IOException {
        Path file = folder.resolve("project-control.json");
        ProjectRecord record = ProjectRecord.keptInFile(file, null);
        record.addSprint("28i").addStage("1.4", "", "the stage", "from the plan", "", false, "");
        PlanId plan = record.ledger().openSprint("a plan", "1.4",
            List.of(new PlannedStep("A", "compile_workspace", JSON.createObjectNode(), null, false, false)));
        List<ProjectRecord.CommandEntry> historyBefore = record.history();
        byte[] written = unreadable(file, A_GIT_CONFLICT);

        boolean attached = record.attach(plan, "28i", "1.4");

        assertAll(
            () -> assertFalse(attached, "a plan was hung under a stage on a record that cannot be written"),
            () -> assertEquals(List.of(), record.plansUnder("28i", "1.4"), "the plan hangs under the stage in memory"),
            () -> assertEquals(List.of(plan), record.notAttached(), "the plan is no longer among those hung under no stage"),
            () -> assertEquals(historyBefore, record.history(), "a history entry was made"),
            () -> assertArrayEquals(written, Files.readAllBytes(file), "the file is not as the test wrote it"));
    }

    @Test
    @DisplayName("(4) handOnTheNextOrder on a record whose file cannot be read answers empty, the order that needs a hand-on still needs it, and the file is as written")
    void anOrderIsNotHandedOnOnAnUnreadableRecord() throws IOException {
        Path file = folder.resolve("project-control.json");
        ProjectRecord record = ProjectRecord.keptInFile(file, null);
        assertTrue(record.command(Channel.HOST, "give_order", JSON.createObjectNode().put("kind", "IMPORT").put("subject", "/plans")).path("ok").asBoolean(),
            "CONTROL: the order was not given");
        List<Order> ordersBefore = record.orders();
        List<ProjectRecord.CommandEntry> historyBefore = record.history();
        assertTrue(record.orderToHandOn().isPresent(), "CONTROL: the order waits for its hand-on");
        byte[] written = unreadable(file, A_GIT_CONFLICT);

        var handed = record.handOnTheNextOrder();

        assertAll(
            () -> assertTrue(handed.isEmpty(), "an order was handed on by a record that cannot be written: " + handed),
            () -> assertEquals(ordersBefore, record.orders(), "the orders changed in memory"),
            () -> assertTrue(record.orderToHandOn().isPresent(), "the order no longer needs its hand-on"),
            () -> assertEquals(historyBefore, record.history(), "a history entry was made"),
            () -> assertArrayEquals(written, Files.readAllBytes(file), "the file is not as the test wrote it"));
    }
}
