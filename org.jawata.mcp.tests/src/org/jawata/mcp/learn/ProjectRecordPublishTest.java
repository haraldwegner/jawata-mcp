package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.jawata.mcp.agent.Channel;
import org.jawata.mcp.learn.ProjectRecord.Sprint;
import org.jawata.mcp.step.GateOutcome;
import org.jawata.mcp.step.PlanId;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 1.3 part B2a: after each meaningful change the record has just saved (a sprint or a stage added, a mark set or taken off, a release chosen,
 * a stage removed) it hands the file to its publisher once, and what the publisher answers is the record's push state; a plan opened or attached
 * publishes nothing; the advance that closes a stage publishes its closing once, and a publisher that fails never undoes the change.
 */
class ProjectRecordPublishTest {

    @TempDir
    Path folder;

    /** A stand-in publisher that records each call with what the file held at the moment of the call. */
    private static final class Recording implements RecordPublisher {
        final List<String> messages = new java.util.concurrent.CopyOnWriteArrayList<>();
        final List<String> fileTexts = new ArrayList<>();
        PushState answer = new PushState(PUSHED, "", "c1");
        RuntimeException failure;

        @Override
        public PushState publish(Path recordFile, String message) {
            messages.add(message);
            try {
                fileTexts.add(Files.readString(recordFile));
            } catch (IOException e) {
                fileTexts.add("unreadable: " + e);
            }
            if (failure != null) {
                throw failure;
            }
            return answer;
        }
    }

    private static PlannedStep checked(String title) {
        return new PlannedStep(title, "compile_workspace", new ObjectMapper().createObjectNode(), null, false, false);
    }

    private Path controlFile() {
        return folder.resolve("plans").resolve("project-control.json");
    }

    @Test
    @DisplayName("adding a sprint publishes once, after the file is saved, with a message naming the sprint")
    void addSprintPublishesOnce() throws IOException {
        ProjectRecord record = ProjectRecord.keptInFile(controlFile(), null);
        Recording publisher = new Recording();
        record.publishTo(publisher);
        String before = Files.exists(controlFile()) ? Files.readString(controlFile()) : "";

        record.addSprint("28i");

        assertEquals(List.of("sprint 28i added"), publisher.messages);
        assertEquals(Files.readString(controlFile()), publisher.fileTexts.get(0), "the file was saved before the publisher was called");
        assertNotEquals(before, publisher.fileTexts.get(0));
    }

    @Test
    @DisplayName("adding a stage publishes once, after the file is saved, with a message naming the stage")
    void addStagePublishesOnce() throws IOException {
        ProjectRecord record = ProjectRecord.keptInFile(controlFile(), null);
        Sprint sprint = record.addSprint("28i");
        Recording publisher = new Recording();
        record.publishTo(publisher);
        String before = Files.readString(controlFile());

        sprint.addStage("1.4", "", "Zeta title", "from the plan", "", false, "");

        assertEquals(List.of("stage 1.4 added to sprint 28i"), publisher.messages);
        assertEquals(Files.readString(controlFile()), publisher.fileTexts.get(0), "the file was saved before the publisher was called");
        assertNotEquals(before, publisher.fileTexts.get(0));
        assertTrue(publisher.fileTexts.get(0).contains("Zeta title"));
    }

    @Test
    @DisplayName("marking a stage publishes once, after the file is saved, with a message naming the stage and the mark")
    void markPublishesOnce() throws IOException {
        ProjectRecord record = ProjectRecord.keptInFile(controlFile(), null);
        Sprint sprint = record.addSprint("28i");
        sprint.addStage("1.4", "", "Zeta title", "from the plan", "", false, "");
        Recording publisher = new Recording();
        record.publishTo(publisher);
        String before = Files.readString(controlFile());

        assertTrue(sprint.mark(Channel.HOST, "1.4"));

        assertEquals(List.of("stage 1.4 marked"), publisher.messages);
        assertEquals(Files.readString(controlFile()), publisher.fileTexts.get(0), "the file was saved before the publisher was called");
        assertNotEquals(before, publisher.fileTexts.get(0));
    }

    @Test
    @DisplayName("taking a mark off publishes once, after the file is saved, with a message naming the stage and that the mark is off")
    void unmarkPublishesOnce() throws IOException {
        ProjectRecord record = ProjectRecord.keptInFile(controlFile(), null);
        Sprint sprint = record.addSprint("28i");
        sprint.addStage("1.4", "", "Zeta title", "from the plan", "", false, "");
        sprint.mark(Channel.HOST, "1.4");
        Recording publisher = new Recording();
        record.publishTo(publisher);
        String before = Files.readString(controlFile());

        assertTrue(sprint.unmark(Channel.HOST, "1.4"));

        assertEquals(List.of("stage 1.4 unmarked"), publisher.messages);
        assertEquals(Files.readString(controlFile()), publisher.fileTexts.get(0), "the file was saved before the publisher was called");
        assertNotEquals(before, publisher.fileTexts.get(0));
    }

    @Test
    @DisplayName("choosing a release publishes once, after the file is saved, with a message naming the stage and the choice")
    void chooseReleasePublishesOnce() throws IOException {
        ProjectRecord record = ProjectRecord.keptInFile(controlFile(), null);
        Sprint sprint = record.addSprint("28i");
        sprint.addStage("1.4", "", "Zeta title", "from the plan", "", false, "");
        Recording publisher = new Recording();
        record.publishTo(publisher);
        String before = Files.readString(controlFile());

        assertTrue(sprint.chooseRelease(Channel.HOST, "1.4", true).applied());

        assertEquals(List.of("stage 1.4 release chosen: yes"), publisher.messages);
        assertEquals(Files.readString(controlFile()), publisher.fileTexts.get(0), "the file was saved before the publisher was called");
        assertNotEquals(before, publisher.fileTexts.get(0));
    }

    @Test
    @DisplayName("removing a stage publishes once, after the file is saved, with a message naming the stage")
    void removeStagePublishesOnce() throws IOException {
        ProjectRecord record = ProjectRecord.keptInFile(controlFile(), null);
        Sprint sprint = record.addSprint("28i");
        sprint.addStage("1.4", "", "Zeta title", "from the plan", "", false, "");
        Recording publisher = new Recording();
        record.publishTo(publisher);
        String before = Files.readString(controlFile());

        assertTrue(sprint.removeStage(Channel.HOST, "1.4").applied());

        assertEquals(List.of("stage 1.4 removed"), publisher.messages);
        assertEquals(Files.readString(controlFile()), publisher.fileTexts.get(0), "the file was saved before the publisher was called");
        assertNotEquals(before, publisher.fileTexts.get(0));
        assertTrue(before.contains("Zeta title") && !publisher.fileTexts.get(0).contains("Zeta title"), "the stage is gone from the file the publisher saw");
    }

    @Test
    @DisplayName("a plan opened and a plan attached publish nothing; the advance that passes the stage's last check publishes the closing once")
    void planWorkPublishesOnlyTheClosing() throws InterruptedException {
        ProjectRecord record = ProjectRecord.keptInFile(controlFile(), null);
        Sprint sprint = record.addSprint("28i");
        sprint.addStage("1.4", "", "Zeta title", "from the plan", "", false, "");
        Recording publisher = new Recording();
        record.publishTo(publisher);

        PlanId opened = record.ledger().openSprint("a plan", "1.4", List.of(checked("A")));
        assertTrue(publisher.messages.isEmpty(), "opened: " + publisher.messages);

        assertTrue(record.attach(opened, "28i", "1.4"));
        assertTrue(publisher.messages.isEmpty(), "attached: " + publisher.messages);

        assertTrue(record.ledger().advanceIfGatePassed(opened, new GateOutcome("compile_workspace", new ObjectMapper().createObjectNode(), 0, true)).advanced());
        // the closing is published on a task chained behind the ledger's save: wait for it by its effect, up to 5 seconds
        long deadline = System.nanoTime() + 5_000_000_000L;
        while (publisher.messages.isEmpty() && System.nanoTime() < deadline) {
            Thread.sleep(10);
        }
        List<String> closing = List.of("stage 1.4 closed in sprint 28i");
        assertEquals(closing, publisher.messages, "the advance that passes the last check publishes the closing, and only it");

        Thread.sleep(300);
        assertEquals(closing, publisher.messages, "the closing is published once, not again");
    }

    @Test
    @DisplayName("with no publisher the push state says no plans repository was handed over")
    void noPublisherSaysSo() {
        ProjectRecord record = ProjectRecord.keptInFile(controlFile(), null);

        record.addSprint("28i");

        assertEquals("not published: no plans repository handed over", record.pushState());
    }

    @Test
    @DisplayName("the push state is what the publisher answered: pushed, or the refusal with its reason")
    void pushStateIsTheAnswer() {
        ProjectRecord record = ProjectRecord.keptInFile(controlFile(), null);
        Recording publisher = new Recording();
        record.publishTo(publisher);

        record.addSprint("28i");
        assertEquals("pushed", record.pushState());

        publisher.answer = new RecordPublisher.PushState(RecordPublisher.PUSH_REFUSED, "rejected: not a fast-forward", "c2");
        record.addSprint("28j");
        assertEquals("committed, push refused: rejected: not a fast-forward", record.pushState());
    }

    @Test
    @DisplayName("a publisher that throws leaves the change applied and saved, and the push state says the push was refused with the message")
    void aThrowingPublisherNeverUndoesTheChange() throws IOException {
        ProjectRecord record = ProjectRecord.keptInFile(controlFile(), null);
        Recording publisher = new Recording();
        publisher.failure = new IllegalStateException("repository locked");
        record.publishTo(publisher);

        Sprint sprint = assertDoesNotThrow(() -> record.addSprint("28i"));

        assertEquals("28i", sprint.name());
        assertTrue(record.sprint("28i").isPresent(), "the change stays applied");
        assertTrue(Files.readString(controlFile()).contains("28i"), "the change stays saved");
        assertEquals("committed, push refused: repository locked", record.pushState());
    }
}
