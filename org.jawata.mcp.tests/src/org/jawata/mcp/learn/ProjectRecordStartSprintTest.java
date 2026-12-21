package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;

import org.jawata.mcp.agent.Channel;
import org.jawata.mcp.learn.ProjectRecord.Answer;
import org.jawata.mcp.learn.ProjectRecord.Documents;
import org.jawata.mcp.learn.ProjectRecord.Sprint;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.mcp.tools.ProjectTool;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * His command {@code start_sprint} (28i R1.1 B2 cut, step E9; the engine's half of PM4): a brainstorm document, or a folder, inside the plans folder
 * becomes a sprint, entered OPEN through the one member that makes a sprint, with the documents that lie beside it. An empty folder gets its documents
 * from the template. A name the record already holds, a path outside the plans folder, a path that is not there, and a folder that holds other files
 * are refused, each with its sentence and nothing changed. The record's file holds the sprint afterwards.
 */
class ProjectRecordStartSprintTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @TempDir
    Path scratch;

    private Path plans() throws IOException {
        return Files.createDirectories(scratch.resolve("plans")).toRealPath();
    }

    private ProjectRecord recordOn(Path plans) {
        return ProjectRecord.placed(scratch.resolve("engine"), plans.toString());
    }

    private static Path written(Path file) throws IOException {
        Files.createDirectories(file.getParent());
        return Files.writeString(file, "# " + file.getFileName() + "\n");
    }

    private static ObjectNode start(ProjectRecord record, Path document) {
        return record.command(Channel.HOST, "start_sprint", JSON.createObjectNode().put("document", document.toString()));
    }

    private static Sprint sprintOf(ProjectRecord record, String name) {
        return record.sprint(name).orElseThrow(() -> new AssertionError("the record holds no sprint " + name + ": " + record.sprints().stream().map(Sprint::name).toList()));
    }

    private static List<String> filesUnder(Path folder) throws IOException {
        try (Stream<Path> walked = Files.walk(folder)) {
            return walked.map(Path::toString).sorted().toList();
        }
    }

    @Test
    @DisplayName("(1) a brainstorm file with its spec, plan and design beside it starts the sprint named after it, OPEN, holding those four documents")
    void aBrainstormFileStartsTheSprintWithTheDocumentsBesideIt() throws IOException {
        Path plans = plans();
        Path brainstorm = written(plans.resolve("s1").resolve("alpha-brainstorm.md"));
        Path spec = written(plans.resolve("s1").resolve("alpha-spec.md"));
        Path plan = written(plans.resolve("s1").resolve("alpha-plan.md"));
        Path design = written(plans.resolve("s1").resolve("alpha-design.md"));
        ProjectRecord record = recordOn(plans);

        ObjectNode answer = start(record, brainstorm);

        assertAll(
            () -> assertTrue(answer.path("ok").asBoolean(), answer.toString()),
            () -> assertEquals(Sprint.Standing.OPEN, sprintOf(record, "alpha").standing()),
            () -> assertEquals(new Documents("", brainstorm.toString(), spec.toString(), plan.toString(), design.toString()), sprintOf(record, "alpha").documents()));
    }

    @Test
    @DisplayName("(2) a file named beta.md starts the sprint beta with that file as its brainstorm and no spec, plan or design when none lies beside it")
    void aPlainFileStartsTheSprintNamedAfterIt() throws IOException {
        Path plans = plans();
        Path file = written(plans.resolve("s1").resolve("beta.md"));
        ProjectRecord record = recordOn(plans);

        ObjectNode answer = start(record, file);

        assertAll(
            () -> assertTrue(answer.path("ok").asBoolean(), answer.toString()),
            () -> assertEquals(new Documents("", file.toString(), "", "", ""), sprintOf(record, "beta").documents()));
    }

    @Test
    @DisplayName("(3) a folder holding brainstorm.md and spec.md starts the sprint named after the folder with those two documents; a click on its brainstorm.md gives the same, and a second start is refused for the held name")
    void aFolderWithABrainstormStartsTheSprintNamedAfterTheFolder() throws IOException {
        Path plans = plans();
        Path folder = plans.resolve("gamma");
        Path brainstorm = written(folder.resolve("brainstorm.md"));
        Path spec = written(folder.resolve("spec.md"));
        Documents expected = new Documents("", brainstorm.toString(), spec.toString(), "", "");
        ProjectRecord byFolder = recordOn(plans);
        ObjectNode folderAnswer = start(byFolder, folder);
        // the same folder in a second plans folder, with its own record file, for the click on brainstorm.md
        Path otherPlans = Files.createDirectories(scratch.resolve("plans-2")).toRealPath();
        Path otherFolder = otherPlans.resolve("gamma");
        Path otherBrainstorm = written(otherFolder.resolve("brainstorm.md"));
        Path otherSpec = written(otherFolder.resolve("spec.md"));
        ProjectRecord byFile = ProjectRecord.placed(scratch.resolve("engine-2"), otherPlans.toString());
        ObjectNode fileAnswer = start(byFile, otherBrainstorm);
        ObjectNode again = start(byFile, otherFolder);

        assertAll(
            () -> assertTrue(folderAnswer.path("ok").asBoolean(), folderAnswer.toString()),
            () -> assertEquals(expected, sprintOf(byFolder, "gamma").documents()),
            () -> assertTrue(fileAnswer.path("ok").asBoolean(), fileAnswer.toString()),
            () -> assertEquals(new Documents("", otherBrainstorm.toString(), otherSpec.toString(), "", ""), sprintOf(byFile, "gamma").documents()),
            () -> assertFalse(again.path("ok").asBoolean(), "a second start of the same sprint was taken: " + again),
            () -> assertTrue(again.path("refused").asText().contains("already holds a sprint named gamma"), again.toString()));
    }

    @Test
    @DisplayName("(4) an empty folder starts the sprint named after it and now holds brainstorm.md, spec.md and plan.md made from the template, and the sprint holds those paths")
    void anEmptyFolderGetsItsDocumentsFromTheTemplate() throws IOException {
        Path plans = plans();
        Path folder = Files.createDirectories(plans.resolve("delta"));
        ProjectRecord record = recordOn(plans);

        ObjectNode answer = start(record, folder);

        Path brainstorm = folder.resolve("brainstorm.md");
        Path spec = folder.resolve("spec.md");
        Path plan = folder.resolve("plan.md");
        assertAll(
            () -> assertTrue(answer.path("ok").asBoolean(), answer.toString()),
            () -> assertTrue(SprintFolders.untouched(brainstorm), "brainstorm.md is not the template"),
            () -> assertTrue(SprintFolders.untouched(spec), "spec.md is not the template"),
            () -> assertTrue(SprintFolders.untouched(plan), "plan.md is not the template"),
            () -> assertEquals(new Documents("", brainstorm.toString(), spec.toString(), plan.toString(), ""), sprintOf(record, "delta").documents()),
            () -> assertEquals(Sprint.Standing.OPEN, sprintOf(record, "delta").standing()));
    }

    @Test
    @DisplayName("(5) a name the record already holds is refused with the sentence naming it, no file is written and the record's sprints are unchanged")
    void aHeldNameIsRefusedBeforeAnythingIsMade() throws IOException {
        Path plans = plans();
        Path brainstorm = written(plans.resolve("s1").resolve("alpha-brainstorm.md"));
        ProjectRecord record = recordOn(plans);
        assertTrue(start(record, brainstorm).path("ok").asBoolean(), "CONTROL: the first start");
        Path emptyFolderOfTheHeldName = Files.createDirectories(plans.resolve("alpha"));
        List<String> filesBefore = filesUnder(plans);
        List<String> sprintsBefore = record.sprints().stream().map(Sprint::name).toList();
        int historyBefore = record.history().size();

        ObjectNode answer = start(record, emptyFolderOfTheHeldName);
        ObjectNode sameFile = start(record, brainstorm);

        assertAll(
            () -> assertFalse(answer.path("ok").asBoolean(), answer.toString()),
            () -> assertTrue(answer.path("refused").asText().contains("already holds a sprint named alpha"), answer.toString()),
            () -> assertFalse(sameFile.path("ok").asBoolean(), sameFile.toString()),
            () -> assertTrue(sameFile.path("refused").asText().contains("already holds a sprint named alpha"), sameFile.toString()),
            () -> assertEquals(filesBefore, filesUnder(plans), "a file was written or made"),
            () -> assertEquals(sprintsBefore, record.sprints().stream().map(Sprint::name).toList()),
            () -> assertEquals(historyBefore, record.history().size(), "a history entry was made by a refused start"));
    }

    @Test
    @DisplayName("(6) a path outside the plans folder, the plans folder itself, a path that is not there, a record with no plans folder and a folder with a stray file and no brainstorm.md are each refused with their sentence, and nothing is made")
    void aRefusedStartChangesNothing() throws IOException {
        Path plans = plans();
        Path elsewhere = written(Files.createTempDirectory(scratch, "second").resolve("outside.md"));
        Path stray = written(plans.resolve("stray").resolve("other.txt"));
        Path missing = plans.resolve("nothing-here.md");
        ProjectRecord record = recordOn(plans);
        List<String> filesBefore = filesUnder(plans);

        ObjectNode outside = start(record, elsewhere);
        ObjectNode theFolderItself = start(record, plans);
        ObjectNode notThere = start(record, missing);
        ObjectNode strayFolder = start(record, stray.getParent());
        ObjectNode noFolder = start(ProjectRecord.inMemory(), plans.resolve("stray"));

        assertAll(
            () -> assertFalse(outside.path("ok").asBoolean(), outside.toString()),
            () -> assertTrue(outside.path("refused").asText().contains("Use as plans folder"), outside.toString()),
            () -> assertTrue(outside.path("refused").asText().contains(elsewhere.toString()), "the sentence names the path: " + outside),
            () -> assertFalse(theFolderItself.path("ok").asBoolean(), theFolderItself.toString()),
            () -> assertFalse(notThere.path("ok").asBoolean(), notThere.toString()),
            () -> assertTrue(notThere.path("refused").asText().contains("does not exist"), notThere.toString()),
            () -> assertFalse(strayFolder.path("ok").asBoolean(), strayFolder.toString()),
            () -> assertFalse(noFolder.path("ok").asBoolean(), noFolder.toString()),
            () -> assertTrue(noFolder.path("refused").asText().contains("no plans folder is named"), noFolder.toString()),
            () -> assertTrue(record.sprints().isEmpty(), "a sprint was added by a refused start: " + record.sprints()),
            () -> assertEquals(filesBefore, filesUnder(plans), "a file was made by a refused start"));
    }

    @Test
    @DisplayName("(7) after a start the record's file holds the sprint: a second record read from the same file lists it with its documents")
    void theRecordFileHoldsTheSprintAfterwards() throws IOException {
        Path plans = plans();
        Path brainstorm = written(plans.resolve("s1").resolve("alpha-brainstorm.md"));
        Path spec = written(plans.resolve("s1").resolve("alpha-spec.md"));
        ProjectRecord record = recordOn(plans);
        assertTrue(start(record, brainstorm).path("ok").asBoolean(), "CONTROL: the start");

        ProjectRecord reread = ProjectRecord.keptInFile(plans.resolve("project-control.json"), null);

        assertAll(
            () -> assertTrue(Files.readString(plans.resolve("project-control.json")).contains("alpha"), "the file does not name the sprint"),
            () -> assertEquals(new Documents("", brainstorm.toString(), spec.toString(), "", ""), sprintOf(reread, "alpha").documents()),
            () -> assertEquals(Sprint.Standing.OPEN, sprintOf(reread, "alpha").standing()));
    }

    @Test
    @DisplayName("(8) start_sprint is one of his commands: an agent's call through the project tool is refused and changes nothing, and a start by a channel that is not HOST is refused")
    void onlyHeStartsASprint() throws IOException {
        Path plans = plans();
        Path brainstorm = written(plans.resolve("s1").resolve("alpha-brainstorm.md"));
        ProjectRecord record = recordOn(plans);
        List<String> filesBefore = filesUnder(plans);
        ObjectNode call = JSON.createObjectNode().put("action", "start_sprint").put("document", brainstorm.toString());

        ToolResponse byAgent = new ProjectTool(() -> null, null, record).execute(call);
        Channel notHost = Arrays.stream(Channel.values()).filter(channel -> channel != Channel.HOST).findFirst().orElseThrow();
        Answer byOther = record.startSprint(notHost, brainstorm.toString());

        assertAll(
            () -> assertTrue(ProjectRecord.HIS_COMMANDS.contains("start_sprint"), "start_sprint is not in HIS_COMMANDS"),
            () -> assertFalse(byAgent.isSuccess(), "an agent started a sprint"),
            () -> assertTrue(byAgent.getError().getMessage().contains("start_sprint") && byAgent.getError().getMessage().contains("his command"), byAgent.getError().getMessage()),
            () -> assertFalse(byOther.applied(), "a channel that is not HOST started a sprint"),
            () -> assertTrue(record.sprints().isEmpty(), "a sprint was added: " + record.sprints()),
            () -> assertEquals(filesBefore, filesUnder(plans)));
    }
}
