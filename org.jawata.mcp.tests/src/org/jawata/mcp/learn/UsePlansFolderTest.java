package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

import org.jawata.mcp.agent.Channel;
import org.jawata.mcp.learn.ProjectRecord.Answer;
import org.jawata.mcp.learn.ProjectRecord.CommandEntry;
import org.jawata.mcp.learn.ProjectRecord.Sprint;
import org.jawata.mcp.learn.ReleaseOrder.How;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.mcp.tools.ProjectTool;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * His command {@code use_plans_folder} (28i R1.1 B2 cut, step E7; PM3 and Decision 3): a plans folder he names is used at once. A folder
 * with a record file brings its own record, and the answer says how many sprints stay behind in the old place; a folder without one gets
 * the record as it stands. The move is refused, with the reason and nothing changed, while an order is in work, and for a folder whose
 * record file this engine cannot take.
 */
class UsePlansFolderTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @TempDir
    Path scratch;

    @Test
    @DisplayName("a folder without a record file gets the record as it stands; from then on every change is saved there and the old file is left as it was; the command is once in the history")
    void aFolderWithoutARecordFileGetsTheRecord() throws IOException {
        Path old = Files.createDirectories(scratch.resolve("old"));
        Path named = Files.createDirectories(scratch.resolve("named"));
        ProjectRecord record = ProjectRecord.placed(scratch.resolve("engine"), old.toString());
        record.addSprint("28i").addStage("1", "", "One", "from the plan", "", false, "");
        String oldFileBefore = Files.readString(old.resolve("project-control.json"));

        JsonNode answer = record.command(Channel.HOST, "use_plans_folder", JSON.createObjectNode().put("path", named.toString()));
        record.addSprint("28j");
        List<CommandEntry> moves = record.history().stream().filter(entry -> entry.name().equals("use_plans_folder")).toList();

        assertAll(
            () -> assertTrue(answer.path("ok").asBoolean(), answer.toString()),
            () -> assertEquals(0, answer.path("sprintsLeftBehind").asInt(-1), answer.toString()),
            () -> assertTrue(answer.path("said").asText().contains(named.toString()), "the answer names the folder: " + answer),
            () -> assertEquals(Optional.of(named), record.plansFolder()),
            () -> assertEquals("plans folder", record.fileState()),
            () -> assertEquals(List.of("28i", "28j"), record.sprints().stream().map(Sprint::name).toList()),
            () -> assertTrue(Files.readString(named.resolve("project-control.json")).contains("28j"), "a change after the move is saved in the named folder"),
            () -> assertTrue(Files.readString(named.resolve("project-control.json")).contains("\"One\""), "the stage moved with the record"),
            () -> assertEquals(oldFileBefore, Files.readString(old.resolve("project-control.json")), "the old file is as it was before the move"),
            () -> assertEquals(1, moves.size(), "the command is once in the history"),
            () -> assertEquals(Channel.HOST.name(), moves.get(0).channel()),
            () -> assertEquals(named.toString(), moves.get(0).arguments().path("path").asText()));
    }

    @Test
    @DisplayName("a folder with a record file: that file is the record from then on, the answer counts the sprints that stay behind and names their file, and that file keeps them")
    void aFolderWithARecordFileWins() throws IOException {
        Path old = Files.createDirectories(scratch.resolve("old"));
        Path named = Files.createDirectories(scratch.resolve("named"));
        ProjectRecord.placed(scratch.resolve("engine-of-another"), named.toString()).addSprint("b1");
        ProjectRecord record = ProjectRecord.placed(scratch.resolve("engine"), old.toString());
        record.addSprint("a1");
        record.addSprint("a2");
        record.command(Channel.HOST, "give_order", JSON.createObjectNode().put("kind", "IMPORT").put("subject", "/plans"));
        String oldFileBefore = Files.readString(old.resolve("project-control.json"));

        JsonNode answer = record.command(Channel.HOST, "use_plans_folder", JSON.createObjectNode().put("path", named.toString()));
        List<CommandEntry> history = record.history();

        assertAll(
            () -> assertTrue(answer.path("ok").asBoolean(), answer.toString()),
            () -> assertEquals(2, answer.path("sprintsLeftBehind").asInt(-1), answer.toString()),
            () -> assertTrue(answer.path("said").asText().contains("2 sprints stay behind"), answer.toString()),
            () -> assertTrue(answer.path("said").asText().contains("1 order that waited stays behind"), "the answer says that his waiting order is not taken along: " + answer),
            () -> assertTrue(record.orders().isEmpty(), "the named folder's record holds no order"),
            () -> assertTrue(answer.path("said").asText().contains(old.resolve("project-control.json").toString()), "the answer names the file that keeps them: " + answer),
            () -> assertEquals(List.of("b1"), record.sprints().stream().map(Sprint::name).toList(), "the named folder's record is the record now"),
            () -> assertEquals(Optional.of(named), record.plansFolder()),
            () -> assertEquals(oldFileBefore, Files.readString(old.resolve("project-control.json")), "the old file keeps what stayed behind"),
            () -> assertFalse(history.isEmpty(), "the command is in the history"),
            () -> assertEquals("use_plans_folder", history.isEmpty() ? "" : history.get(history.size() - 1).name()),
            () -> assertEquals(2, history.isEmpty() ? -1 : history.get(history.size() - 1).arguments().path("sprintsLeftBehind").asInt(-1)),
            () -> assertTrue(Files.readString(named.resolve("project-control.json")).contains("use_plans_folder"), "the named folder's file holds the command in its history"));
    }

    @Test
    @DisplayName("with no plans folder named before, the record held in memory is written into the named folder; into a folder with a record file its sprints are gone, and the answer says that no file held them")
    void fromARecordHeldInMemoryOnly() throws IOException {
        Path named = Files.createDirectories(scratch.resolve("named"));
        Path taken = Files.createDirectories(scratch.resolve("taken"));
        ProjectRecord.placed(scratch.resolve("engine-of-another"), taken.toString()).addSprint("b1");
        ProjectRecord first = ProjectRecord.placed(scratch.resolve("engine-1"), null);
        first.addSprint("m1");
        ProjectRecord second = ProjectRecord.placed(scratch.resolve("engine-2"), null);
        second.addSprint("m2");

        JsonNode written = first.command(Channel.HOST, "use_plans_folder", JSON.createObjectNode().put("path", named.toString()));
        JsonNode replaced = second.command(Channel.HOST, "use_plans_folder", JSON.createObjectNode().put("path", taken.toString()));

        assertAll(
            () -> assertTrue(written.path("ok").asBoolean(), written.toString()),
            () -> assertEquals(0, written.path("sprintsLeftBehind").asInt(-1), written.toString()),
            () -> assertEquals("plans folder", first.fileState()),
            () -> assertEquals(Optional.of(named), first.plansFolder()),
            () -> assertTrue(Files.isRegularFile(named.resolve("project-control.json")) && Files.readString(named.resolve("project-control.json")).contains("m1"),
                "the sprint that was in memory only is in the named folder's file"),
            () -> assertTrue(replaced.path("ok").asBoolean(), replaced.toString()),
            () -> assertEquals(1, replaced.path("sprintsLeftBehind").asInt(-1), replaced.toString()),
            () -> assertTrue(replaced.path("said").asText().contains("memory"), "the answer says that no file held the sprint: " + replaced),
            () -> assertEquals(List.of("b1"), second.sprints().stream().map(Sprint::name).toList()));
    }

    @Test
    @DisplayName("refused, with the reason and nothing changed: from an agent's channel and through the agents' tool, a path that is no folder, the folder the record is kept in already, a folder whose record file cannot be read or was written by a newer jawata; each such file is byte for byte as it was")
    void whatIsRefused() throws IOException {
        Path old = Files.createDirectories(scratch.resolve("old"));
        Path fine = Files.createDirectories(scratch.resolve("fine"));
        Path missing = scratch.resolve("missing");
        Path broken = Files.createDirectories(scratch.resolve("broken"));
        Path newer = Files.createDirectories(scratch.resolve("newer"));
        String conflict = "{\n<<<<<<< HEAD\n  \"sprints\" : [ ]\n=======\n  \"sprints\" : [ { \"name\" : \"x\" } ]\n>>>>>>> theirs\n}\n";
        String ofANewerJawata = "{\"format\":99,\"sprints\":[{\"name\":\"n1\",\"somethingNewer\":true}]}";
        Files.writeString(broken.resolve("project-control.json"), conflict);
        Files.writeString(newer.resolve("project-control.json"), ofANewerJawata);
        ProjectRecord record = ProjectRecord.placed(scratch.resolve("engine"), old.toString());
        record.addSprint("a1");

        JsonNode fromAnAgent = record.command(Channel.BRAIN, "use_plans_folder", JSON.createObjectNode().put("path", fine.toString()));
        ToolResponse throughTheAgentsTool = new ProjectTool(() -> null, null, record)
            .execute(JSON.createObjectNode().put("action", "use_plans_folder").put("path", fine.toString()));
        JsonNode noFolder = record.command(Channel.HOST, "use_plans_folder", JSON.createObjectNode().put("path", missing.toString()));
        JsonNode noPath = record.command(Channel.HOST, "use_plans_folder", JSON.createObjectNode());
        JsonNode already = record.command(Channel.HOST, "use_plans_folder", JSON.createObjectNode().put("path", old.toString()));
        JsonNode unreadable = record.command(Channel.HOST, "use_plans_folder", JSON.createObjectNode().put("path", broken.toString()));
        JsonNode tooNew = record.command(Channel.HOST, "use_plans_folder", JSON.createObjectNode().put("path", newer.toString()));
        List<String> inTheBrokenFolder;
        try (Stream<Path> files = Files.list(broken)) {
            inTheBrokenFolder = files.map(file -> file.getFileName().toString()).toList();
        }

        assertAll(
            () -> assertFalse(fromAnAgent.path("ok").asBoolean(true), fromAnAgent.toString()),
            () -> assertTrue(fromAnAgent.path("refused").asText().contains("his command"), fromAnAgent.toString()),
            () -> assertFalse(throughTheAgentsTool.isSuccess(), "the agents' tool moved the record"),
            () -> assertTrue(throughTheAgentsTool.isSuccess() || throughTheAgentsTool.getError().getMessage().contains("his command"), "the agents' tool did not name it as his command"),
            () -> assertFalse(noFolder.path("ok").asBoolean(true), noFolder.toString()),
            () -> assertTrue(noFolder.path("refused").asText().contains("no folder " + missing), noFolder.toString()),
            () -> assertFalse(noPath.path("ok").asBoolean(true), noPath.toString()),
            () -> assertTrue(noPath.path("refused").asText().contains("no folder"), noPath.toString()),
            () -> assertFalse(already.path("ok").asBoolean(true), already.toString()),
            () -> assertTrue(already.path("refused").asText().contains("already"), already.toString()),
            () -> assertFalse(unreadable.path("ok").asBoolean(true), unreadable.toString()),
            () -> assertTrue(unreadable.path("refused").asText().contains("cannot be read"), unreadable.toString()),
            () -> assertFalse(tooNew.path("ok").asBoolean(true), tooNew.toString()),
            () -> assertTrue(tooNew.path("refused").asText().contains("newer jawata"), tooNew.toString()),
            () -> assertEquals(conflict, Files.readString(broken.resolve("project-control.json")), "the file that cannot be read is byte for byte as it was"),
            () -> assertEquals(List.of("project-control.json"), inTheBrokenFolder, "nothing was put beside it"),
            () -> assertEquals(ofANewerJawata, Files.readString(newer.resolve("project-control.json")), "the newer jawata's file is byte for byte as it was"),
            () -> assertFalse(Files.exists(fine.resolve("project-control.json")), "a refused move wrote into the folder"),
            () -> assertFalse(Files.exists(missing), "the missing folder was made"),
            () -> assertEquals(Optional.of(old), record.plansFolder(), "the record is where it was"),
            () -> assertEquals(List.of("a1"), record.sprints().stream().map(Sprint::name).toList()),
            () -> assertTrue(record.history().stream().noneMatch(entry -> entry.name().equals("use_plans_folder")), "a refused command is not in the history"));
    }

    @Test
    @DisplayName("refused while one who holds runs over the record holds a run, a going one and a paused one; applied once that holder is gone")
    void whileARunExists() throws IOException {
        Path old = Files.createDirectories(scratch.resolve("old"));
        Path named = Files.createDirectories(scratch.resolve("named"));
        ProjectRecord record = ProjectRecord.placed(scratch.resolve("engine"), old.toString());
        record.addSprint("a1");
        Run run = new Run();
        record.runHeldBy(() -> null);
        Runnable gone = record.runHeldBy(() -> run);

        JsonNode whileItGoes = record.command(Channel.HOST, "use_plans_folder", JSON.createObjectNode().put("path", named.toString()));
        run.pause();
        JsonNode whileItIsPaused = record.command(Channel.HOST, "use_plans_folder", JSON.createObjectNode().put("path", named.toString()));
        Optional<Path> stayed = record.plansFolder();
        boolean nothingWritten = !Files.exists(named.resolve("project-control.json"));
        gone.run();
        JsonNode withNoRun = record.command(Channel.HOST, "use_plans_folder", JSON.createObjectNode().put("path", named.toString()));

        assertAll(
            () -> assertFalse(whileItGoes.path("ok").asBoolean(true), whileItGoes.toString()),
            () -> assertTrue(whileItGoes.path("refused").asText().contains("while a run exists"), whileItGoes.toString()),
            () -> assertFalse(whileItIsPaused.path("ok").asBoolean(true), whileItIsPaused.toString()),
            () -> assertTrue(whileItIsPaused.path("refused").asText().contains("paused"), "the refusal says that the run is paused: " + whileItIsPaused),
            () -> assertEquals(Optional.of(old), stayed, "the record stayed where it was"),
            () -> assertTrue(nothingWritten, "a refused move wrote into the named folder"),
            () -> assertTrue(withNoRun.path("ok").asBoolean(), "the CONTROL: with no run held the record moves: " + withNoRun),
            () -> assertEquals(Optional.of(named), record.plansFolder()));
    }

    @Test
    @DisplayName("refused while an order is in work, an order to release too, and the answer names the order; an order that only waits moves with the record")
    void whileAnOrderIsInWork() throws IOException {
        Path named = Files.createDirectories(scratch.resolve("named"));
        ProjectRecord working = ProjectRecord.placed(scratch.resolve("engine-1"), Files.createDirectories(scratch.resolve("old-1")).toString());
        working.command(Channel.HOST, "give_order", JSON.createObjectNode().put("kind", "IMPORT").put("subject", "/plans"));
        working.handOnTheNextOrder();

        JsonNode whileInWork = working.command(Channel.HOST, "use_plans_folder", JSON.createObjectNode().put("path", named.toString()));
        Optional<Path> stayed = working.plansFolder();
        Answer done = working.orderDone("o1");
        JsonNode afterItIsDone = working.command(Channel.HOST, "use_plans_folder", JSON.createObjectNode().put("path", named.toString()));

        Path forTheWaiting = Files.createDirectories(scratch.resolve("named-2"));
        ProjectRecord waiting = ProjectRecord.placed(scratch.resolve("engine-2"), Files.createDirectories(scratch.resolve("old-2")).toString());
        waiting.command(Channel.HOST, "give_order", JSON.createObjectNode().put("kind", "IMPORT").put("subject", "/plans"));
        JsonNode withOneWaiting = waiting.command(Channel.HOST, "use_plans_folder", JSON.createObjectNode().put("path", forTheWaiting.toString()));

        Path forTheRelease = Files.createDirectories(scratch.resolve("named-3"));
        ProjectRecord releasing = ProjectRecord.placed(scratch.resolve("engine-3"), Files.createDirectories(scratch.resolve("old-3")).toString());
        releasing.addSprint("28j").addStage("1.4", "", "T", "from the plan", "", true, "");
        releasing.command(Channel.HOST, "mark", JSON.createObjectNode().put("sprint", "28j").put("stage", "1.4"));
        releasing.command(Channel.HOST, "release_yes", JSON.createObjectNode().put("sprint", "28j").put("stage", "1.4"));
        Answer ordered = releasing.openReleaseOrder(Channel.HOST, "", How.TYPED_WORD, Instant.parse("2026-12-16T08:00:00Z"));
        JsonNode whileReleasing = releasing.command(Channel.HOST, "use_plans_folder", JSON.createObjectNode().put("path", forTheRelease.toString()));

        assertAll(
            () -> assertFalse(whileInWork.path("ok").asBoolean(true), whileInWork.toString()),
            () -> assertTrue(whileInWork.path("refused").asText().contains("order o1"), "the refusal names the order: " + whileInWork),
            () -> assertEquals(Optional.of(scratch.resolve("old-1")), stayed, "the record stayed where it was"),
            () -> assertTrue(done.applied(), "the CONTROL: the order's agent said it is done"),
            () -> assertTrue(afterItIsDone.path("ok").asBoolean(), afterItIsDone.toString()),
            () -> assertTrue(withOneWaiting.path("ok").asBoolean(), withOneWaiting.toString()),
            () -> assertEquals(List.of(Order.State.WAITING), waiting.orders().stream().map(Order::state).toList(), "the waiting order moved with the record"),
            () -> assertTrue(ordered.applied(), "the CONTROL: an order to release is open: " + ordered.reason()),
            () -> assertFalse(whileReleasing.path("ok").asBoolean(true), whileReleasing.toString()),
            () -> assertTrue(whileReleasing.path("refused").asText().contains("order"), whileReleasing.toString()),
            () -> assertEquals(Optional.of(scratch.resolve("old-3")), releasing.plansFolder(), "the record with the open order to release stayed where it was"));
    }
}
