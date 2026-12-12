package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

import org.jawata.mcp.agent.Channel;
import org.jawata.mcp.learn.ProjectRecord.Answer;
import org.jawata.mcp.learn.ProjectRecord.Sprint;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * 28i R1.1 E10 (design D8): a sprint keeps its last release stage. The rule lives in {@link Sprint}: the stage that is the last one, in the
 * stages' order, that gets a release cannot be removed and cannot be chosen to get no release; a refused change leaves the record, its
 * history and its file as they were.
 */
class ProjectRecordLastReleaseStageTest {

    @TempDir
    Path scratch;

    private ProjectRecord record;
    private Sprint sprint;

    private static String reason(String stage, String sprint) {
        return "stage " + stage + " is the last release stage of sprint " + sprint
            + "; every sprint ends with a release stage (signed D4); a sprint is removed whole, not by its release stage";
    }

    private Sprint sprintWith(String name, boolean... advices) throws IOException {
        if (record == null) {
            record = ProjectRecord.keptInFile(scratch.resolve("project-control.json"), null);
        }
        Sprint made = record.addSprint(name);
        String after = "";
        for (int place = 0; place < advices.length; place++) {
            String id = "s" + (place + 1);
            made.addStage(id, after, "stage " + id, "from the plan", "", advices[place], "");
            after = id;
        }
        return made;
    }

    private byte[] savedFile() throws IOException {
        return Files.readAllBytes(scratch.resolve("project-control.json"));
    }

    private ObjectNode on(String sprintName, String stage) {
        return PlanLedger.JSON.createObjectNode().put("sprint", sprintName).put("stage", stage);
    }

    @Test
    @DisplayName("removing the last release stage of a sprint with two stages is refused with the reason, the stage stays and nothing is recorded")
    void removingTheLastReleaseStageIsRefused() throws IOException {
        sprint = sprintWith("28i", true, false);
        byte[] before = savedFile();
        int historyBefore = record.history().size();

        Answer answer = sprint.removeStage(Channel.HOST, "s1");

        assertFalse(answer.applied());
        assertEquals(reason("s1", "28i"), answer.reason());
        assertTrue(sprint.stage("s1").isPresent(), "the stage is still there");
        assertEquals(List.of(), sprint.removed());
        assertEquals(historyBefore, record.history().size());
        assertArrayEquals(before, savedFile(), "a refused change saves nothing");
    }

    @Test
    @DisplayName("choosing no release for the last release stage is refused with the reason and the stage's choice is unchanged")
    void choosingNoReleaseForTheLastReleaseStageIsRefused() throws IOException {
        sprint = sprintWith("28i", true, false);
        byte[] before = savedFile();
        int historyBefore = record.history().size();

        Answer answer = sprint.chooseRelease(Channel.HOST, "s1", false);

        assertFalse(answer.applied());
        assertEquals(reason("s1", "28i"), answer.reason());
        assertEquals(Optional.empty(), sprint.stage("s1").orElseThrow().releaseChoice());
        assertTrue(sprint.stage("s1").orElseThrow().getsRelease());
        assertEquals(historyBefore, record.history().size());
        assertArrayEquals(before, savedFile());
    }

    @Test
    @DisplayName("with two release stages the earlier one can be given no release or removed; the remaining one is then the last and cannot")
    void theEarlierReleaseStageCanGoAndThenTheRemainingOneIsTheLast() throws IOException {
        Sprint unchosen = sprintWith("first", true, true);
        Sprint removing = sprintWith("second", true, true);

        assertTrue(unchosen.chooseRelease(Channel.HOST, "s1", false).applied());
        assertEquals(Optional.of("s2"), unchosen.lastReleaseStage());
        Answer chooseLast = unchosen.chooseRelease(Channel.HOST, "s2", false);
        assertFalse(chooseLast.applied());
        assertEquals(reason("s2", "first"), chooseLast.reason());

        assertTrue(removing.removeStage(Channel.HOST, "s1").applied());
        assertEquals(Optional.of("s2"), removing.lastReleaseStage());
        Answer removeLast = removing.removeStage(Channel.HOST, "s2");
        assertFalse(removeLast.applied());
        assertEquals(reason("s2", "second"), removeLast.reason());
        assertTrue(removing.stage("s2").isPresent());
    }

    @Test
    @DisplayName("remove_stage and release_no on the last release stage answer ok false with the reason on the wire")
    void theReasonReachesTheWire() throws IOException {
        sprint = sprintWith("28i", true, false);

        ObjectNode removed = record.command(Channel.HOST, "remove_stage", on("28i", "s1"));
        ObjectNode unchosen = record.command(Channel.HOST, "release_no", on("28i", "s1"));

        assertFalse(removed.path("ok").asBoolean());
        assertEquals(reason("s1", "28i"), removed.path("refused").asText());
        assertFalse(unchosen.path("ok").asBoolean());
        assertEquals(reason("s1", "28i"), unchosen.path("refused").asText());
        assertTrue(sprint.stage("s1").isPresent());
    }

    @Test
    @DisplayName("a stage that gets no release can be removed even when it is the last stage of the sprint")
    void aStageWithNoReleaseCanBeRemovedEvenWhenItIsTheLastStage() throws IOException {
        sprint = sprintWith("28i", true, false);

        Answer answer = sprint.removeStage(Channel.HOST, "s2");

        assertTrue(answer.applied(), answer.reason());
        assertTrue(sprint.stage("s2").isEmpty());
        assertEquals(Optional.of("s1"), sprint.lastReleaseStage());
    }

    @Test
    @DisplayName("choosing a release for the last release stage is applied")
    void choosingAReleaseForTheLastReleaseStageIsApplied() throws IOException {
        sprint = sprintWith("28i", true, false);

        Answer answer = sprint.chooseRelease(Channel.HOST, "s1", true);

        assertTrue(answer.applied(), answer.reason());
        assertTrue(sprint.stage("s1").orElseThrow().releaseChoice().orElseThrow().release());
    }

    @Test
    @DisplayName("lastReleaseStage answers the last stage in order that gets a release, and empty when none does")
    void lastReleaseStageIsTheLastInOrderOrEmpty() throws IOException {
        Sprint three = sprintWith("three", true, false, true);
        Sprint none = sprintWith("none", false, false);

        assertEquals(Optional.of("s3"), three.lastReleaseStage());
        assertEquals(Optional.empty(), none.lastReleaseStage());
    }

    @Test
    @DisplayName("a stage that is not there and a caller that is not HOST are refused with the words they had before")
    void aMissingStageAndAForeignChannelAreRefusedAsBefore() throws IOException {
        sprint = sprintWith("28i", true, false);

        Answer missing = sprint.removeStage(Channel.HOST, "zz");
        Answer foreign = sprint.removeStage(Channel.BRAIN, "s1");

        assertFalse(missing.applied());
        assertEquals("no stage zz in sprint 28i", missing.reason());
        assertFalse(foreign.applied());
        assertEquals("remove_stage is his command, given on his channel; the BRAIN channel changes nothing", foreign.reason());
        assertTrue(sprint.stage("s1").isPresent());
    }
}
