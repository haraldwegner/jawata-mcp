package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import org.jawata.mcp.agent.Channel;
import org.jawata.mcp.learn.ProjectRecord.DocumentStep;
import org.jawata.mcp.learn.ProjectRecord.DocumentStepEntry;
import org.jawata.mcp.learn.ProjectRecord.DocumentStepState;
import org.jawata.mcp.learn.ProjectRecord.Sprint;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * The format of the record's file, {@code project-control.json}, from 28i R1.1 B2 cut step E2 on. "Phase" is the person's word for a slice of
 * several stages, so the six document steps of a sprint lie under {@code documentSteps} and an imported sign-off and a sign-off's history entry
 * name their step as {@code documentStep}. The file says its format. A file of the shape engine 4.6.41 wrote is still read, and a file a newer
 * engine wrote is left as it is.
 */
class ProjectRecordFileFormatTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static final String SIGNED_SHA = "04e1713f647d3af1eaabe60cda7114562cbb8238acdc0995e74a89fce91e2dd5";
    private static final String SIGN_OFF_FILE_SHA = "8c3aa435bb394b4834926eeb4b622cc7ad8371006a461a1f704d685f057bc678";

    /**
     * A record file as the writer of engine 4.6.41 wrote it on 2026-12-15: made by that writer and frozen here, not written by hand. Sprint 28x
     * has a signed spec, a marked stage and an audit; sprint 28y was found with one sign-off file. The paths it names no longer exist.
     */
    private static final String WRITTEN_BY_4_6_41 = """
        {
          "history" : [ {
            "arguments" : {
              "contentSha256" : "04e1713f647d3af1eaabe60cda7114562cbb8238acdc0995e74a89fce91e2dd5",
              "document" : "/tmp/e2-fixture/plans/28x/spec.md",
              "phase" : "SPEC",
              "sprint" : "28x"
            },
            "at" : "2026-12-15T22:13:08.554362704Z",
            "channel" : "HOST",
            "hash" : "eccc5550d1ed66161e2e6d0f2a69a7d968af5ba550ca1e501e36ac9c94ad2fd3",
            "name" : "sign_off"
          }, {
            "arguments" : {
              "sprint" : "28x",
              "stage" : "1.1"
            },
            "at" : "2026-12-15T22:13:08.562259624Z",
            "channel" : "HOST",
            "hash" : "5f2d93c24efa5c657677f938d8abbc7b45eaea0943170892d9affe19c0b2a552",
            "name" : "mark"
          } ],
          "plans" : [ ],
          "sprints" : [ {
            "audits" : [ {
              "at" : "2026-12-13T09:00:00Z",
              "auditedSha" : "04e1713f647d3af1eaabe60cda7114562cbb8238acdc0995e74a89fce91e2dd5",
              "baselineSha" : "",
              "checkpoint" : "",
              "gate" : "RAW_SPEC",
              "id" : "RAW_SPEC:#1",
              "round" : 1,
              "source" : {
                "hireId" : "fixture",
                "kind" : "hired"
              },
              "verdict" : "SIGN_OFF"
            } ],
            "cutFrom" : "",
            "documents" : {
              "brainstorm" : "/tmp/e2-fixture/plans/28x/brainstorm.md",
              "design" : "",
              "plan" : "/tmp/e2-fixture/plans/28x/plan.md",
              "raw" : "",
              "spec" : "/tmp/e2-fixture/plans/28x/spec.md"
            },
            "importedSignOffs" : [ ],
            "name" : "28x",
            "phases" : {
              "AUDIT" : {
                "document" : "",
                "state" : "DONE"
              },
              "BRAINSTORM" : {
                "document" : "/tmp/e2-fixture/plans/28x/brainstorm.md",
                "state" : "NOT_STARTED"
              },
              "DESIGN" : {
                "document" : "",
                "state" : "NOT_STARTED"
              },
              "PLAN" : {
                "document" : "/tmp/e2-fixture/plans/28x/plan.md",
                "state" : "NOT_STARTED"
              },
              "SIGN_OFF" : {
                "document" : "",
                "state" : "NOT_STARTED"
              },
              "SPEC" : {
                "document" : "/tmp/e2-fixture/plans/28x/spec.md",
                "signed" : {
                  "at" : "2026-12-15T22:13:08.529806413Z",
                  "sha256" : "04e1713f647d3af1eaabe60cda7114562cbb8238acdc0995e74a89fce91e2dd5"
                },
                "state" : "DONE"
              }
            },
            "releaseStages" : [ "1.1" ],
            "removed" : [ ],
            "stages" : [ {
              "checkpoint" : "C1",
              "id" : "1.1",
              "order" : 0,
              "origin" : "from the plan",
              "plans" : [ ],
              "releaseAdvice" : true,
              "title" : "First",
              "toDo" : {
                "at" : "2026-12-15T22:13:08.560155990Z",
                "marked" : true
              }
            } ],
            "standing" : "OPEN",
            "unread" : [ ]
          }, {
            "audits" : [ ],
            "cutFrom" : "",
            "documents" : {
              "brainstorm" : "",
              "design" : "",
              "plan" : "",
              "raw" : "",
              "spec" : ""
            },
            "importedSignOffs" : [ {
              "file" : "/tmp/e2-fixture/found/spec-signoff.md",
              "fileSha" : "8c3aa435bb394b4834926eeb4b622cc7ad8371006a461a1f704d685f057bc678",
              "phase" : "SPEC"
            } ],
            "name" : "28y",
            "phases" : {
              "AUDIT" : {
                "document" : "",
                "state" : "NOT_STARTED"
              },
              "BRAINSTORM" : {
                "document" : "",
                "state" : "NOT_STARTED"
              },
              "DESIGN" : {
                "document" : "",
                "state" : "NOT_STARTED"
              },
              "PLAN" : {
                "document" : "",
                "state" : "NOT_STARTED"
              },
              "SIGN_OFF" : {
                "document" : "",
                "state" : "NOT_STARTED"
              },
              "SPEC" : {
                "document" : "",
                "state" : "NOT_STARTED"
              }
            },
            "releaseStages" : [ ],
            "removed" : [ ],
            "stages" : [ ],
            "standing" : "FOUND",
            "unread" : [ ]
          } ]
        }
        """;

    @TempDir
    Path folder;

    /** A record kept in {@code file}: sprint 28x with a signed spec and a marked stage, and sprint 28y found with one sign-off file. */
    private ProjectRecord aSignedSpecAndAFoundSprintKeptIn(Path file) throws IOException {
        ProjectRecord record = ProjectRecord.keptInFile(file, null);
        Sprint sprint = record.addSprint("28x", Files.createDirectories(folder.resolve("plans")), null);
        Files.writeString(Path.of(sprint.documents().spec()), "the spec of 28x, as signed");
        AuditFixtures.signOffRawSpec(sprint);
        assertTrue(record.signOff(Channel.HOST, "28x", DocumentStep.SPEC).applied(), "the spec is signed");
        sprint.addStage("1.1", "", "First", "from the plan", "C1", true, "");
        sprint.mark(Channel.HOST, "1.1");
        Path signOff = Files.createDirectories(folder.resolve("found")).resolve("spec-signoff.md");
        Files.writeString(signOff, "signed by him");
        assertTrue(record.found("28y", ProjectRecord.Documents.none(), List.of(), List.of(),
            List.of(new ProjectRecord.FoundSignOff(DocumentStep.SPEC, signOff.toString())), List.of(), null, null, null).applied(), "the sprint is found");
        return record;
    }

    /** Every key of the json tree under {@code node}, at every depth. */
    private static void keysUnder(JsonNode node, List<String> into) {
        node.fieldNames().forEachRemaining(into::add);
        node.forEach(child -> keysUnder(child, into));
    }

    @Test
    @DisplayName("a file written by engine 4.6.41 is read: the signed step with its signature, the other steps, the mark, the imported sign-off and the history as it was sent")
    void aFileOfTheOldShapeIsRead() throws IOException {
        Path file = folder.resolve("project-control.json");
        Files.writeString(file, WRITTEN_BY_4_6_41);

        ProjectRecord record = ProjectRecord.keptInFile(file, null);

        Sprint signed = record.sprint("28x").orElseThrow();
        Sprint found = record.sprint("28y").orElseThrow();
        DocumentStepEntry spec = signed.documentStep(DocumentStep.SPEC);
        assertAll(
            () -> assertFalse(Files.exists(folder.resolve("project-control.json.corrupt")), "the file was not moved aside"),
            () -> assertEquals(DocumentStepState.DONE, spec.state()),
            () -> assertEquals(SIGNED_SHA, spec.signed().sha256()),
            () -> assertEquals(Instant.parse("2026-12-15T22:13:08.529806413Z"), spec.signed().at()),
            () -> assertEquals(1, spec.entries().size(), "the old signed version reads as one entry"),
            () -> assertEquals(ProjectRecord.SignOffEntry.Way.VIEW, spec.entries().get(0).way()),
            () -> assertEquals(SIGNED_SHA, spec.entries().get(0).sha256()),
            () -> assertEquals(Instant.parse("2026-12-15T22:13:08.529806413Z"), spec.entries().get(0).at()),
            () -> assertEquals("/tmp/e2-fixture/plans/28x/plan.md", signed.documentStep(DocumentStep.PLAN).document()),
            () -> assertEquals(DocumentStepState.NOT_STARTED, signed.documentStep(DocumentStep.PLAN).state()),
            () -> assertTrue(signed.stage("1.1").orElseThrow().toDo().marked(), "the stage is still marked"),
            () -> assertEquals(Sprint.Standing.FOUND, found.standing()),
            () -> assertEquals(List.of(new ProjectRecord.ImportedSignOff(DocumentStep.SPEC, "/tmp/e2-fixture/found/spec-signoff.md", SIGN_OFF_FILE_SHA)),
                found.importedSignOffs()),
            () -> assertEquals(List.of("sign_off", "mark"), record.history().stream().map(ProjectRecord.CommandEntry::name).toList()),
            () -> assertEquals("SPEC", record.history().get(0).arguments().path("phase").asText(), "an entry of the history stays as it was sent"));
    }

    @Test
    @DisplayName("the file the engine writes says format 2, holds the six steps under documentSteps, names a step as documentStep, and has no key phase or phases")
    void theFileIsWrittenInTheNewShape() throws IOException {
        Path file = folder.resolve("project-control.json");
        aSignedSpecAndAFoundSprintKeptIn(file);

        JsonNode root = JSON.readTree(Files.readAllBytes(file));
        JsonNode signed = root.path("sprints").get(0);
        List<String> keys = new ArrayList<>();
        keysUnder(root, keys);
        assertAll(
            () -> assertEquals(2, root.path("format").asInt(), "the file says its format"),
            () -> assertEquals(6, signed.path("documentSteps").size(), "the six document steps"),
            () -> assertEquals("DONE", signed.path("documentSteps").path("SPEC").path("state").asText()),
            () -> assertEquals(64, signed.path("documentSteps").path("SPEC").path("signed").path("sha256").asText().length(), "the signature of the spec"),
            () -> assertEquals("SPEC", root.path("sprints").get(1).path("importedSignOffs").get(0).path("documentStep").asText()),
            () -> assertEquals("SPEC", root.path("history").get(0).path("arguments").path("documentStep").asText(), "the sign-off's entry in the history"),
            () -> assertFalse(keys.contains("phases"), "no key phases among " + keys),
            () -> assertFalse(keys.contains("phase"), "no key phase among " + keys));
    }

    @Test
    @DisplayName("a file of the new shape, read back, holds every document step and the imported sign-off as they were written")
    void theNewShapeReadsBack() throws IOException {
        Path file = folder.resolve("project-control.json");
        ProjectRecord first = aSignedSpecAndAFoundSprintKeptIn(file);

        ProjectRecord back = ProjectRecord.keptInFile(file, null);

        for (DocumentStep step : DocumentStep.values()) {
            assertEquals(first.sprint("28x").orElseThrow().documentStep(step), back.sprint("28x").orElseThrow().documentStep(step), "step " + step);
        }
        assertAll(
            () -> assertEquals(DocumentStepState.DONE, back.sprint("28x").orElseThrow().documentStep(DocumentStep.SPEC).state()),
            () -> assertEquals(1, back.sprint("28y").orElseThrow().importedSignOffs().size()),
            () -> assertEquals(first.sprint("28y").orElseThrow().importedSignOffs(), back.sprint("28y").orElseThrow().importedSignOffs()),
            () -> assertFalse(Files.exists(folder.resolve("project-control.json.corrupt")), "the file was not moved aside"));
    }

    @Test
    @DisplayName("a file a newer jawata wrote is left byte for byte, also after a command and a change, and the command is refused with the reason")
    void aFileOfANewerFormatIsLeftAsItIs() throws IOException {
        Path file = folder.resolve("project-control.json");
        String newer = "{\"format\":3,\"sprints\":[{\"name\":\"28z\",\"somethingNewer\":true,\"stages\":[{\"id\":\"1.1\",\"title\":\"First\","
            + "\"origin\":\"from the plan\",\"checkpoint\":\"\",\"order\":0,\"releaseAdvice\":false,\"toDo\":{\"marked\":false},\"plans\":[]}]}]}";
        Files.writeString(file, newer);

        ProjectRecord record = ProjectRecord.keptInFile(file, null);
        ObjectNode answer = record.command(Channel.HOST, "mark", JSON.createObjectNode().put("sprint", "28z").put("stage", "1.1"));
        record.addSprint("28-added-by-an-agent");

        assertAll(
            () -> assertEquals(newer, Files.readString(file), "the file is as the newer jawata wrote it"),
            () -> assertFalse(Files.exists(folder.resolve("project-control.json.corrupt")), "it was not moved aside"),
            () -> assertFalse(answer.path("ok").asBoolean(), answer.toString()),
            () -> assertTrue(answer.path("refused").asText().contains("newer jawata"), answer.toString()),
            () -> assertTrue(record.fileState().contains("newer jawata"), record.fileState()));
    }
}
