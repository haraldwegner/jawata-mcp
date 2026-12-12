package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import org.jawata.mcp.agent.Channel;
import org.jawata.mcp.learn.ProjectRecord.Answer;
import org.jawata.mcp.learn.ProjectRecord.CommandEntry;
import org.jawata.mcp.learn.ReleaseOrder.How;
import org.jawata.mcp.learn.ReleaseOrder.State;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 28i 1.9 (a), I1: the person's one order to release, held by the project record. Given on his channel only, refused while one is open, saved
 * with the record, used once and ended once.
 */
class ReleaseOrderTest {

    private static final Instant GIVEN = Instant.parse("2026-12-11T10:15:30Z");

    @TempDir
    Path scratch;

    private ProjectRecord freshRecord() {
        return ProjectRecord.keptInFile(scratch.resolve("project-control.json"), null);
    }

    private static List<String> namesOf(ProjectRecord record) {
        List<String> names = new ArrayList<>();
        for (CommandEntry entry : record.history()) {
            names.add(entry.name());
        }
        return names;
    }

    @Test
    @DisplayName("the host opens an order and the record holds it open with the stage, the time and how it was given")
    void theHostOpensAnOrder() {
        ProjectRecord record = freshRecord();

        Answer answer = record.openReleaseOrder(Channel.HOST, "4.6.36", How.VIEW, GIVEN);

        assertTrue(answer.applied(), answer.reason());
        assertEquals(new ReleaseOrder("4.6.36", GIVEN, How.VIEW, State.OPEN), record.releaseOrder().orElseThrow());
        assertEquals(List.of("release order given"), namesOf(record));
        assertEquals("HOST", record.history().get(0).channel());
    }

    @Test
    @DisplayName("the brain channel is refused in his words and the record holds no order and no history")
    void theBrainChannelIsRefused() {
        ProjectRecord record = freshRecord();

        Answer answer = record.openReleaseOrder(Channel.BRAIN, "4.6.36", How.TYPED_WORD, GIVEN);

        assertFalse(answer.applied());
        assertEquals("release order is his command, given on his channel; the BRAIN channel changes nothing", answer.reason());
        assertTrue(record.releaseOrder().isEmpty());
        assertTrue(record.history().isEmpty());
    }

    @Test
    @DisplayName("a second open while one is open is refused and the first order stays as it was")
    void aSecondOpenIsRefused() {
        ProjectRecord record = freshRecord();
        record.openReleaseOrder(Channel.HOST, "4.6.36", How.VIEW, GIVEN);

        Answer second = record.openReleaseOrder(Channel.HOST, "4.6.37", How.TYPED_WORD, GIVEN.plusSeconds(60));

        assertFalse(second.applied());
        assertTrue(second.reason().contains("already open"), second.reason());
        assertEquals(new ReleaseOrder("4.6.36", GIVEN, How.VIEW, State.OPEN), record.releaseOrder().orElseThrow());
        assertEquals(1, record.history().size());
    }

    @Test
    @DisplayName("the order is saved with the record: a record loaded from the same file holds the same order, in every state")
    void theOrderIsSavedAndLoaded() {
        ProjectRecord record = freshRecord();
        record.openReleaseOrder(Channel.HOST, "4.6.36", How.TYPED_WORD, GIVEN);

        assertEquals(new ReleaseOrder("4.6.36", GIVEN, How.TYPED_WORD, State.OPEN), freshRecord().releaseOrder().orElseThrow());

        record.useReleaseOrder();
        assertEquals(record.releaseOrder().orElseThrow(), freshRecord().releaseOrder().orElseThrow());
        assertEquals(State.USED, freshRecord().releaseOrder().orElseThrow().state());

        record.openReleaseOrder(Channel.HOST, "4.6.37", How.VIEW, GIVEN.plusSeconds(5));
        record.endReleaseOrder("a gate was red");
        assertEquals(new ReleaseOrder("4.6.37", GIVEN.plusSeconds(5), How.VIEW, State.ENDED), freshRecord().releaseOrder().orElseThrow());
    }

    @Test
    @DisplayName("a record file with no order loads with no order, and saving it writes no order")
    void aFileWithoutAnOrderLoadsWithNoOrder() throws Exception {
        ProjectRecord record = freshRecord();
        record.addSprint("28i");

        assertTrue(freshRecord().releaseOrder().isEmpty());
        assertFalse(Files.readString(scratch.resolve("project-control.json")).contains("\"releaseOrder\""));
    }

    @Test
    @DisplayName("using the order turns it used and a second use answers false")
    void useTurnsTheOrderUsed() {
        ProjectRecord record = freshRecord();
        record.openReleaseOrder(Channel.HOST, "4.6.36", How.VIEW, GIVEN);

        assertTrue(record.useReleaseOrder());
        assertEquals(State.USED, record.releaseOrder().orElseThrow().state());
        assertFalse(record.useReleaseOrder());
        assertEquals(State.USED, record.releaseOrder().orElseThrow().state());
    }

    @Test
    @DisplayName("with no order held, using and ending both answer false")
    void withNoOrderBothAnswerFalse() {
        ProjectRecord record = freshRecord();

        assertFalse(record.useReleaseOrder());
        assertFalse(record.endReleaseOrder("nothing to end"));
        assertTrue(record.releaseOrder().isEmpty());
        assertTrue(record.history().isEmpty());
    }

    @Test
    @DisplayName("ending the order turns it ended; a used order cannot be ended and an ended one cannot be used")
    void endTurnsTheOrderEnded() {
        ProjectRecord used = freshRecord();
        used.openReleaseOrder(Channel.HOST, "4.6.36", How.VIEW, GIVEN);
        used.useReleaseOrder();
        assertFalse(used.endReleaseOrder("too late"));
        assertEquals(State.USED, used.releaseOrder().orElseThrow().state());

        ProjectRecord ended = ProjectRecord.keptInFile(scratch.resolve("other-control.json"), null);
        ended.openReleaseOrder(Channel.HOST, "4.6.38", How.VIEW, GIVEN.plusSeconds(1));
        assertTrue(ended.endReleaseOrder("a gate was red"));
        assertEquals(State.ENDED, ended.releaseOrder().orElseThrow().state());
        assertFalse(ended.useReleaseOrder());
        assertFalse(ended.endReleaseOrder("again"));
        assertEquals(State.ENDED, ended.releaseOrder().orElseThrow().state());
    }

    @Test
    @DisplayName("after the order was used or ended a new order may be opened")
    void afterUsedOrEndedANewOrderMayBeOpened() {
        ProjectRecord record = freshRecord();
        record.openReleaseOrder(Channel.HOST, "4.6.36", How.VIEW, GIVEN);
        record.useReleaseOrder();

        assertTrue(record.openReleaseOrder(Channel.HOST, "4.6.37", How.TYPED_WORD, GIVEN.plusSeconds(10)).applied());
        assertEquals(new ReleaseOrder("4.6.37", GIVEN.plusSeconds(10), How.TYPED_WORD, State.OPEN), record.releaseOrder().orElseThrow());

        record.endReleaseOrder("a gate was red");
        assertTrue(record.openReleaseOrder(Channel.HOST, "4.6.38", How.VIEW, GIVEN.plusSeconds(20)).applied());
        assertEquals(State.OPEN, record.releaseOrder().orElseThrow().state());
        assertEquals("4.6.38", record.releaseOrder().orElseThrow().releaseStage());
    }

    @Test
    @DisplayName("marking a stage afterwards leaves the order open with the same time, also after a reload")
    void theOrderIsUnchangedByAMark() {
        ProjectRecord record = freshRecord();
        ProjectRecord.Sprint sprint = record.addSprint("28i");
        sprint.addStage("1.9", "", "release", "from the plan", "", true, "the person sees it");
        record.openReleaseOrder(Channel.HOST, "4.6.36", How.VIEW, GIVEN);

        assertTrue(sprint.mark(Channel.HOST, "1.9"));

        ReleaseOrder bound = new ReleaseOrder("28i", "1.9", "4.6.36", GIVEN, How.VIEW, State.OPEN);
        assertEquals(bound, record.releaseOrder().orElseThrow());
        assertEquals(bound, freshRecord().releaseOrder().orElseThrow());
    }

    @Test
    @DisplayName("an order for no stage holds the empty stage, not null")
    void anOrderWithNoStageHoldsTheEmptyStage() {
        ProjectRecord record = freshRecord();

        record.openReleaseOrder(Channel.HOST, null, How.TYPED_WORD, GIVEN);

        assertEquals("", record.releaseOrder().orElseThrow().releaseStage());
        assertEquals("", freshRecord().releaseOrder().orElseThrow().releaseStage());
    }

    @Test
    @DisplayName("each change publishes once with its own message and a refused open publishes nothing")
    void eachChangePublishesOnce() {
        ProjectRecord record = freshRecord();
        List<String> messages = new ArrayList<>();
        record.publishTo((recordFile, message) -> {
            messages.add(message);
            return new RecordPublisher.PushState(RecordPublisher.PUSHED, "", "c1");
        });
        messages.clear();

        record.openReleaseOrder(Channel.BRAIN, "4.6.36", How.VIEW, GIVEN);
        assertEquals(List.of(), messages);
        record.openReleaseOrder(Channel.HOST, "4.6.36", How.VIEW, GIVEN);
        record.openReleaseOrder(Channel.HOST, "4.6.37", How.VIEW, GIVEN);
        record.useReleaseOrder();
        record.useReleaseOrder();
        record.openReleaseOrder(Channel.HOST, "4.6.38", How.VIEW, GIVEN);
        record.endReleaseOrder("a gate was red");

        assertEquals(List.of("release order given", "release order used", "release order given", "release order ended"), messages);
    }

    @Test
    @DisplayName("using and ending are recorded in the history, the end with its reason")
    void useAndEndAreRecorded() {
        ProjectRecord record = freshRecord();
        record.openReleaseOrder(Channel.HOST, "4.6.36", How.VIEW, GIVEN);
        record.useReleaseOrder();
        record.openReleaseOrder(Channel.HOST, "4.6.37", How.VIEW, GIVEN);
        record.endReleaseOrder("a gate was red");

        assertEquals(List.of("release order given", "release order used", "release order given", "release order ended"), namesOf(record));
        assertEquals("a gate was red", record.history().get(3).arguments().path("reason").asText());
        assertEquals("4.6.36", record.history().get(0).arguments().path("releaseStage").asText());
    }

    @Test
    @DisplayName("a typed release word lifts the barrier of the stage it is bound to and of no other: the first release stage with no open or used order")
    void aTypedReleaseWordLiftsTheBarrierOfTheStageItIsBoundToAndOfNoOther() {
        ProjectRecord record = freshRecord();
        ProjectRecord.Sprint sprint = record.addSprint("28i");
        sprint.addStage("1", "", "One", "from the plan", "", true, "the person sees it");
        sprint.addStage("2", "1", "Two", "from the plan", "", true, "the person sees it");

        boolean first = record.openReleaseOrder(Channel.HOST, "", How.TYPED_WORD, GIVEN).applied();
        boolean oneAfterTheFirst = record.released("28i", "1");
        boolean twoAfterTheFirst = record.released("28i", "2");
        boolean used = record.useReleaseOrder();
        boolean second = record.openReleaseOrder(Channel.HOST, "", How.TYPED_WORD, GIVEN.plusSeconds(1)).applied();
        boolean oneAfterTheSecond = record.released("28i", "1");
        boolean twoAfterTheSecond = record.released("28i", "2");

        org.junit.jupiter.api.Assertions.assertAll(
            () -> assertTrue(first, "the first typed word was refused"),
            () -> assertTrue(oneAfterTheFirst, "the first word is bound to stage 1, the barrier: stage 1 is released"),
            () -> assertFalse(twoAfterTheFirst, "the order bound to stage 1 does not release stage 2"),
            () -> assertTrue(used, "the first order was not used"),
            () -> assertTrue(second, "the second typed word was refused"),
            () -> assertTrue(oneAfterTheSecond, "a used order for stage 1 still releases stage 1"),
            () -> assertTrue(twoAfterTheSecond, "stage 1 holds a used order, so the second word is bound to stage 2"));
    }
}
