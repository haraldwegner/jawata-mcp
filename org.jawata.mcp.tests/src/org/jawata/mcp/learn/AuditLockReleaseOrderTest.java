package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.jawata.mcp.agent.Channel;
import org.jawata.mcp.learn.Audit.Gate;
import org.jawata.mcp.learn.Audit.Verdict;
import org.jawata.mcp.learn.ProjectRecord.Answer;
import org.jawata.mcp.learn.ProjectRecord.Documents;
import org.jawata.mcp.learn.ProjectRecord.Sprint;
import org.jawata.mcp.learn.ReleaseOrder.How;
import org.jawata.mcp.learn.ReleaseOrder.State;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 28i R1.1 P104: a release order is refused while a checkpoint audit of a stage it ships is locked. The stages it ships are, in each sprint that is
 * open or imported, those after the last released release stage up to and including the first release stage that is not released.
 */
class AuditLockReleaseOrderTest {

    private static final Instant AT = Instant.parse("2026-12-13T10:00:00Z");
    private static final Audit.Source HIRED = new Audit.Hired("hire-1");

    private final ProjectRecord record = ProjectRecord.inMemory();

    private static String refused(String sprint, String stage, String checkpoint, String state) {
        return "the release order is refused: " + sprint + " " + stage + " checkpoint " + checkpoint + " is " + state + "; nothing was ordered";
    }

    private Answer order() {
        return record.openReleaseOrder(Channel.HOST, "", How.TYPED_WORD, AT);
    }

    /** Sprint {@code name} with one stage S1 of checkpoint C1 that gets a release. */
    private Sprint oneReleaseStage(String name) {
        Sprint sprint = record.addSprint(name);
        sprint.addStage("S1", "", "first", "from the plan", "C1", true, "advised");
        return sprint;
    }

    /** A given order that was used, bound to that sprint and stage: the stage counts as released. */
    private void released(String sprint, String stage) {
        record.restoreGivenOrders(List.of(new ReleaseOrder(sprint, stage, "", AT, How.TYPED_WORD, State.USED)));
    }

    /**
     * Sprint 28p of four stages: S1 releases and was released, S2 does not release, S3 and S4 release. Each stage has the checkpoint C1 to C4, and
     * the checkpoints named in {@code audited} hold a counting SIGN_OFF.
     */
    private Sprint fourStages(String... audited) {
        Sprint sprint = record.addSprint("28p");
        sprint.addStage("S1", "", "first", "from the plan", "C1", true, "advised");
        sprint.addStage("S2", "S1", "second", "from the plan", "C2", false, "");
        sprint.addStage("S3", "S2", "third", "from the plan", "C3", true, "advised");
        sprint.addStage("S4", "S3", "fourth", "from the plan", "C4", true, "advised");
        for (String checkpoint : audited) {
            AuditFixtures.signOffCheckpoint(sprint, checkpoint);
        }
        released("28p", "S1");
        return sprint;
    }

    @Test
    @DisplayName("P104 R1: a release stage with an unaudited checkpoint refuses the order with the exact sentence and changes nothing")
    void anUnauditedCheckpointRefusesTheOrder() {
        oneReleaseStage("28p");
        int history = record.history().size();

        Answer answer = order();

        assertAll(
            () -> assertFalse(answer.applied()),
            () -> assertEquals(refused("28p", "S1", "C1", "not audited"), answer.reason()),
            () -> assertTrue(record.releaseOrders().isEmpty(), "no order given"),
            () -> assertEquals(history, record.history().size(), "no history entry"),
            () -> assertEquals(Optional.empty(), record.releaseOrder()));
    }

    @Test
    @DisplayName("P104 R2: with a second sprint whose checkpoint is unaudited the sentence names the second sprint, not the audited first")
    void theSecondSprintIsNamed() {
        AuditFixtures.signOffCheckpoint(oneReleaseStage("28a"), "C1");
        oneReleaseStage("28b");

        Answer answer = order();

        assertAll(
            () -> assertFalse(answer.applied()),
            () -> assertEquals(refused("28b", "S1", "C1", "not audited"), answer.reason()));
    }

    @Test
    @DisplayName("P104 R3a: a checkpoint whose latest audit is a REFUSE of round 2 is named with REFUSE in round 2")
    void aRefuseIsNamedWithItsRound() {
        Sprint sprint = oneReleaseStage("28p");
        AuditFixtures.record(sprint, Gate.CHECKPOINT, "C1", Verdict.REFUSE, "", HIRED);
        AuditFixtures.record(sprint, Gate.CHECKPOINT, "C1", Verdict.REFUSE, "", HIRED);

        assertEquals(refused("28p", "S1", "C1", "REFUSE in round 2"), order().reason());
    }

    @Test
    @DisplayName("P104 R3b: a checkpoint audited on another version is named with both short versions")
    void anAuditOnAnotherVersionIsNamed() {
        Sprint sprint = oneReleaseStage("28p");
        AuditFixtures.record(sprint, Gate.CHECKPOINT, "C1", Verdict.SIGN_OFF, "abcdef0123456789abcdef", HIRED);

        assertEquals(refused("28p", "S1", "C1", "audited on another version (abcdef012345), the document is now none"), order().reason());
    }

    @Test
    @DisplayName("P104 R3c: a checkpoint whose audit is an imported file he has not signed is named with the file")
    void anUnsignedImportIsNamed() {
        Sprint sprint = oneReleaseStage("28p");
        AuditFixtures.record(sprint, Gate.CHECKPOINT, "C1", Verdict.SIGN_OFF, "", new Audit.Imported("audit.md", "filesha", null));

        assertEquals(refused("28p", "S1", "C1", "imported from audit.md, not yet signed by you"), order().reason());
    }

    @Test
    @DisplayName("P104 R4a: S2 lies after the released S1 and up to the first unreleased release stage S3, so S2's unaudited checkpoint refuses the order")
    void aStageBeforeTheFirstUnreleasedReleaseStageIsShipped() {
        fourStages("C1", "C3", "C4");

        Answer answer = order();

        assertAll(
            () -> assertFalse(answer.applied()),
            () -> assertEquals(refused("28p", "S2", "C2", "not audited"), answer.reason()));
    }

    @Test
    @DisplayName("P104 R4b: with S2 and S3 audited the order applies although S4's checkpoint, after the first unreleased release stage, is unaudited")
    void aStageAfterTheFirstUnreleasedReleaseStageIsNotShipped() {
        fourStages("C1", "C2", "C3");

        Answer answer = order();

        assertTrue(answer.applied(), answer.reason());
    }

    @Test
    @DisplayName("P104 R4c: with S1's own checkpoint unaudited the order applies, because S1 is released already and is not shipped")
    void aReleasedStageIsNotShipped() {
        fourStages("C2", "C3", "C4");

        Answer answer = order();

        assertTrue(answer.applied(), answer.reason());
    }

    @Test
    @DisplayName("P104 R5: with every shipped checkpoint audited the order applies: one more order given and one more history entry")
    void everyShippedCheckpointAuditedAppliesTheOrder() {
        AuditFixtures.signOffCheckpoint(oneReleaseStage("28p"), "C1");
        int history = record.history().size();

        Answer answer = order();

        assertAll(
            () -> assertTrue(answer.applied(), answer.reason()),
            () -> assertEquals(1, record.releaseOrders().size()),
            () -> assertEquals(history + 1, record.history().size()));
    }

    @Test
    @DisplayName("P104 R6: a stage with an empty checkpoint never refuses the order")
    void aStageWithNoCheckpointNeverRefuses() {
        record.addSprint("28p").addStage("S1", "", "first", "from the plan", "", true, "advised");

        Answer answer = order();

        assertTrue(answer.applied(), answer.reason());
    }

    @Test
    @DisplayName("P104 R7a: a closed sprint is skipped even with an unaudited checkpoint on a release stage")
    void aClosedSprintIsSkipped() {
        oneReleaseStage("28p").restoreStanding(Sprint.Standing.CLOSED, Documents.none(), "");

        Answer answer = order();

        assertTrue(answer.applied(), answer.reason());
    }

    @Test
    @DisplayName("P104 R7b: a found sprint is skipped even with an unaudited checkpoint on a release stage")
    void aFoundSprintIsSkipped() {
        oneReleaseStage("28p").restoreStanding(Sprint.Standing.FOUND, Documents.none(), "");

        Answer answer = order();

        assertTrue(answer.applied(), answer.reason());
    }

    @Test
    @DisplayName("P104 R7c: an imported sprint is not skipped: its unaudited checkpoint refuses the order")
    void anImportedSprintIsNotSkipped() {
        oneReleaseStage("28p").restoreStanding(Sprint.Standing.IMPORTED, Documents.none(), "");

        assertEquals(refused("28p", "S1", "C1", "not audited"), order().reason());
    }

    @Test
    @DisplayName("P104 R8: when two shipped stages are locked the first in the record's order is named")
    void theFirstLockedStageIsNamed() {
        Sprint sprint = record.addSprint("28p");
        sprint.addStage("S1", "", "first", "from the plan", "C1", false, "");
        sprint.addStage("S2", "S1", "second", "from the plan", "C2", true, "advised");

        assertEquals(refused("28p", "S1", "C1", "not audited"), order().reason());
    }

    @Test
    @DisplayName("P104 R9a: a word that is not his still gets the HOST refusal first, with an unaudited checkpoint behind it")
    void aWordNotHisGetsTheHostRefusalFirst() {
        oneReleaseStage("28p");

        Answer answer = record.openReleaseOrder(Channel.BRAIN, "", How.TYPED_WORD, AT);

        assertAll(
            () -> assertFalse(answer.applied()),
            () -> assertEquals("release order is his command, given on his channel; the BRAIN channel changes nothing", answer.reason()));
    }

    @Test
    @DisplayName("P104 R9b: a second word while an order is open still answers that one is already open, though a shipped checkpoint is unaudited")
    void aSecondWordWhileAnOrderIsOpenAnswersAlreadyOpen() {
        record.addSprint("28a").addStage("S1", "", "first", "from the plan", "", true, "advised");
        assertTrue(order().applied());
        oneReleaseStage("28b");

        Answer answer = order();

        assertAll(
            () -> assertFalse(answer.applied()),
            () -> assertEquals("a release order is already open", answer.reason()),
            () -> assertEquals(1, record.releaseOrders().size()));
    }

    @Test
    @DisplayName("P104 R10: when every release stage is already released nothing is shipped, so no unaudited checkpoint refuses the order")
    void nothingIsShippedWhenEveryReleaseStageIsReleased() {
        oneReleaseStage("28p");
        released("28p", "S1");

        Answer answer = order();

        assertTrue(answer.applied(), answer.reason());
    }
}
