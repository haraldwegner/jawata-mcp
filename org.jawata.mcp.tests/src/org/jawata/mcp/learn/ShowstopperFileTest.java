package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

import org.jawata.mcp.agent.Channel;
import org.jawata.mcp.learn.Audit.Verdict;
import org.jawata.mcp.learn.ProjectRecord.Answer;
import org.jawata.mcp.learn.ProjectRecord.AuditStep;
import org.jawata.mcp.learn.ProjectRecord.Choice;
import org.jawata.mcp.learn.ProjectRecord.ChoiceAsked;
import org.jawata.mcp.learn.ProjectRecord.Decided;
import org.jawata.mcp.learn.ProjectRecord.DocumentStep;
import org.jawata.mcp.learn.ProjectRecord.DocumentStepState;
import org.jawata.mcp.learn.ProjectRecord.Showstopper;
import org.jawata.mcp.learn.ProjectRecord.ShowstopperRequest;
import org.jawata.mcp.learn.ProjectRecord.Sprint;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/** 28i R1.1 C2c H2: what a sprint holds of its showstoppers is written in the record's file under the sprint key {@code showstoppers} and read back. */
class ShowstopperFileTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Instant T0 = Instant.parse("2026-12-20T10:15:30Z");
    private static final Instant T1 = Instant.parse("2026-12-22T09:00:00Z");

    @TempDir
    Path folder;

    private Path controlFile() {
        return folder.resolve("project-control.json");
    }

    /** A record kept in the control file whose clock stands at {@code at}; it restores whatever the file already holds. */
    private static ProjectRecord kept(Path file, Instant at) {
        PlanLedger ledger = new PlanLedger();
        ProjectRecord record = new ProjectRecord(ledger, ledger.getPlanRecordFile(), Clock.fixed(at, ZoneOffset.UTC));
        ledger.getPlanRecordFile().keepRecord(record, file);
        return record;
    }

    /** Sprint 28p with a spec and a plan document, whose spec audit refused twice. */
    private Sprint sprintWithRefusedSpec(ProjectRecord record) throws IOException {
        Sprint sprint = record.addSprint("28p");
        for (DocumentStep phase : new DocumentStep[] {DocumentStep.SPEC, DocumentStep.PLAN}) {
            Path document = folder.resolve(phase.name().toLowerCase() + ".md");
            Files.writeString(document, "the " + phase);
            sprint.setDocumentStep(phase, document.toString(), DocumentStepState.NOT_STARTED);
        }
        for (int round = 0; round < 2; round++) {
            AuditFixtures.record(sprint, Audit.Gate.RAW_SPEC, "", Verdict.REFUSE, "", new Audit.Hired("hire-1"));
        }
        return sprint;
    }

    /** Raises a showstopper with the Analyse choice and an OVERRIDE choice on the refused spec. */
    private Answer raiseOnTheSpec(ProjectRecord record) throws IOException {
        Path watch = Files.writeString(folder.resolve("watch.txt"), "the lines the rounds changed");
        return record.raiseShowstopper(Channel.BRAIN, new ShowstopperRequest("28p", "RAW_SPEC", "", "", "decide whether the spec goes on", watch.toString(), true,
            List.of(new ChoiceAsked("Go on", "override the step", "OVERRIDE"), new ChoiceAsked("Fix it", "the pm orders the fix", "ORDER"))));
    }

    private JsonNode stored() throws IOException {
        return JSON.readTree(Files.readAllBytes(controlFile()));
    }

    @Test
    @DisplayName("(1) a record with an open showstopper, Analyse and an OVERRIDE choice in it, is restored from its file with the equal showstopper and the same rounds")
    void anOpenShowstopperSurvivesARestart() throws IOException {
        ProjectRecord record = kept(controlFile(), T0);
        Sprint sprint = sprintWithRefusedSpec(record);
        Answer raised = raiseOnTheSpec(record);

        ProjectRecord restored = kept(controlFile(), T1);

        Sprint back = restored.sprint("28p").orElseThrow();
        assertAll(
            () -> assertTrue(raised.applied(), raised.reason()),
            () -> assertEquals(1, back.showstoppers().size()),
            () -> assertEquals(sprint.showstoppers(), back.showstoppers()),
            () -> assertEquals(Choice.Kind.ORDER, back.showstoppers().get(0).choices().get(0).kind()),
            () -> assertEquals("Analyse", back.showstoppers().get(0).choices().get(0).label()),
            () -> assertEquals(Choice.Kind.OVERRIDE, back.showstoppers().get(0).choices().get(1).kind()),
            () -> assertEquals(AuditStep.spec(), back.showstoppers().get(0).step()),
            () -> assertEquals(T0, back.showstoppers().get(0).raisedAt()),
            () -> assertNull(back.showstoppers().get(0).decided()),
            () -> assertEquals(2, back.roundsOf(back.showstoppers().get(0))));
    }

    @Test
    @DisplayName("(2) a file with no showstoppers key restores without error and the sprint holds no showstopper")
    void aFileWithNoShowstoppersKeyRestoresEmpty() throws IOException {
        ProjectRecord record = kept(controlFile(), T0);
        sprintWithRefusedSpec(record);
        assertTrue(raiseOnTheSpec(record).applied());
        JsonNode root = stored();
        for (JsonNode sprint : root.path("sprints")) {
            ((ObjectNode) sprint).remove("showstoppers");
        }
        Files.write(controlFile(), JSON.writeValueAsBytes(root));

        ProjectRecord restored = kept(controlFile(), T1);

        assertAll(
            () -> assertNotNull(restored.sprint("28p").orElse(null), "the sprint is restored"),
            () -> assertEquals(List.of(), restored.sprint("28p").orElseThrow().showstoppers()));
    }

    @Test
    @DisplayName("(3) the file holds the sprint key showstoppers only when the list is not empty, and then with id, gate, checkpoint, requirement, watch, noErrorFound, choices, raisedAt, raisedBy and decided")
    void theFileHoldsTheKeys() throws IOException {
        ProjectRecord record = kept(controlFile(), T0);
        sprintWithRefusedSpec(record);
        record.run(Channel.HOST);
        boolean savedWithoutAny = Files.exists(controlFile());
        boolean keyWithoutAny = savedWithoutAny && stored().path("sprints").get(0).has("showstoppers");

        assertTrue(raiseOnTheSpec(record).applied());

        JsonNode row = stored().path("sprints").get(0).path("showstoppers");
        List<String> keys = new ArrayList<>();
        row.get(0).fieldNames().forEachRemaining(keys::add);
        JsonNode choices = row.get(0).path("choices");
        assertAll(
            () -> assertTrue(savedWithoutAny, "the CONTROL: the record was saved before the raise"),
            () -> assertFalse(keyWithoutAny, "a sprint with no showstopper wrote the key"),
            () -> assertTrue(row.isArray() && row.size() == 1, String.valueOf(row)),
            () -> assertEquals(java.util.Set.of("id", "gate", "checkpoint", "requirement", "watch", "noErrorFound", "choices", "raisedAt", "raisedBy", "decided"),
                java.util.Set.copyOf(keys), "the file writer sorts the keys of a row, so their order is not asserted"),
            () -> assertEquals("x1", row.get(0).path("id").asText()),
            () -> assertEquals("RAW_SPEC", row.get(0).path("gate").asText()),
            () -> assertEquals("", row.get(0).path("checkpoint").asText("none")),
            () -> assertEquals("decide whether the spec goes on", row.get(0).path("requirement").asText()),
            () -> assertTrue(row.get(0).path("noErrorFound").asBoolean()),
            () -> assertEquals(T0.toString(), row.get(0).path("raisedAt").asText()),
            () -> assertEquals("agent", row.get(0).path("raisedBy").asText()),
            () -> assertTrue(row.get(0).has("decided") && row.get(0).get("decided").isNull(), "decided is written as null while open: " + row.get(0)),
            () -> assertEquals(3, choices.size()),
            () -> assertEquals("ORDER", choices.get(0).path("kind").asText()),
            () -> assertEquals("Analyse", choices.get(0).path("label").asText()),
            () -> assertEquals(Showstopper.ANALYSE_MEANS, choices.get(0).path("means").asText()),
            () -> assertEquals("OVERRIDE", choices.get(1).path("kind").asText()));
    }

    @Test
    @DisplayName("(4) a stored showstopper with a decided row, choice, at and orderId, is restored with the equal Decided")
    void aDecidedRowIsRead() throws IOException {
        ProjectRecord record = kept(controlFile(), T0);
        sprintWithRefusedSpec(record);
        assertTrue(raiseOnTheSpec(record).applied());
        JsonNode root = stored();
        ((ObjectNode) root.path("sprints").get(0).path("showstoppers").get(0)).putObject("decided").put("choice", 1).put("at", T1.toString()).put("orderId", "o7");
        Files.write(controlFile(), JSON.writeValueAsBytes(root));

        ProjectRecord restored = kept(controlFile(), T1);

        Showstopper back = restored.sprint("28p").orElseThrow().showstoppers().get(0);
        assertEquals(new Decided(1, T1, "o7"), back.decided());
    }
}
