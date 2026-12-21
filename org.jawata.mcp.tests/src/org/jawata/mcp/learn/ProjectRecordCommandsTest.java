package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.function.BooleanSupplier;

import org.jawata.mcp.agent.Channel;
import org.jawata.mcp.learn.Audit.Gate;
import org.jawata.mcp.learn.Audit.Verdict;
import org.jawata.mcp.learn.ProjectRecord.Answer;
import org.jawata.mcp.learn.ProjectRecord.AuditStep;
import org.jawata.mcp.learn.ProjectRecord.CommandEntry;
import org.jawata.mcp.learn.ProjectRecord.DocumentStep;
import org.jawata.mcp.learn.ProjectRecord.DocumentStepState;
import org.jawata.mcp.learn.ProjectRecord.Sprint;
import org.jawata.mcp.step.PlanId;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * 1.4b instruction 2: his commands on the project record. Each is refused from any channel but HOST with nothing changed, and applied from HOST
 * with one entry in the command history that carries the time and the SHA-256 of the saved project-control.json (without its history, which
 * cannot hold the hash of the file it is part of).
 */
class ProjectRecordCommandsTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @TempDir
    Path scratch;

    private Path file;
    private Path spec;
    private ProjectRecord record;
    private Sprint sprint;
    private PlanId plan;

    @BeforeEach
    void aRecordWithASprintTwoStagesADocumentAndAPlan() throws IOException {
        file = scratch.resolve("project-control.json");
        spec = scratch.resolve("spec.md");
        Files.writeString(spec, "# the spec\n");
        record = ProjectRecord.keptInFile(file, null);
        sprint = record.addSprint("28i");
        sprint.addStage("1.4", "", "advised", "from the plan", "", true, "the person sees it");
        sprint.addStage("1.5", "1.4", "not advised", "from the plan", "", false, "");
        sprint.setDocumentStep(DocumentStep.SPEC, spec.toString(), DocumentStepState.DONE);
        Path planDocument = scratch.resolve("plan.md");
        Files.writeString(planDocument, "# the plan\n");
        sprint.setDocumentStep(DocumentStep.PLAN, planDocument.toString(), sprint.documentStep(DocumentStep.PLAN).state());
        plan = record.ledger().openSprint("a plan", "", List.of(new PlannedStep("A", "compile_workspace", JSON.createObjectNode(), null, false, false)));
    }

    /** The history without the rows the engine itself notes at a save (steps_changed, channel engine): what the commands wrote. */
    private static List<CommandEntry> commandRows(ProjectRecord from) {
        return from.history().stream().filter(entry -> !entry.name().equals("steps_changed")).toList();
    }

    private static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
    }

    /** The SHA-256 of the saved file without its history, as the compact JSON of what the file holds. */
    private String hashOfTheSavedFile() throws IOException {
        JsonNode root = JSON.readTree(Files.readAllBytes(file));
        ((ObjectNode) root).remove("history");
        return sha256(JSON.writeValueAsBytes(root));
    }

    private void refusedFromBrain(BooleanSupplier command) throws IOException {
        byte[] before = Files.readAllBytes(file);
        List<CommandEntry> historyBefore = commandRows(record);

        assertFalse(command.getAsBoolean(), "a command that arrived on the BRAIN channel must be refused");

        assertArrayEquals(before, Files.readAllBytes(file), "a refused command changes nothing in the saved file");
        assertEquals(historyBefore, commandRows(record), "a refused command adds no history entry");
    }

    private CommandEntry appliedFromHost(String name, BooleanSupplier command) throws IOException {
        int before = commandRows(record).size();

        assertTrue(command.getAsBoolean(), "a command of HOST is applied");

        List<CommandEntry> after = commandRows(record);
        assertEquals(before + 1, after.size(), "an applied command adds one history entry");
        CommandEntry entry = after.get(after.size() - 1);
        assertEquals(name, entry.name());
        assertEquals("HOST", entry.channel());
        assertNotNull(entry.at());
        assertEquals(hashOfTheSavedFile(), entry.hash(), "the entry holds the SHA-256 of the saved file");
        return entry;
    }

    @Test
    @DisplayName("mark: refused from BRAIN with nothing changed; from HOST applied and one history entry with the time and the file's hash")
    void markIsHostOnlyAndRecorded() throws IOException {
        refusedFromBrain(() -> sprint.mark(Channel.BRAIN, "1.4"));
        CommandEntry entry = appliedFromHost("mark", () -> sprint.mark(Channel.HOST, "1.4"));
        assertEquals("1.4", entry.arguments().path("stage").asText());
        assertEquals("28i", entry.arguments().path("sprint").asText());
        assertTrue(sprint.stage("1.4").orElseThrow().toDo().marked());
    }

    @Test
    @DisplayName("unmark: refused from BRAIN with nothing changed; from HOST applied and recorded")
    void unmarkIsHostOnlyAndRecorded() throws IOException {
        sprint.mark(Channel.HOST, "1.4");
        refusedFromBrain(() -> sprint.unmark(Channel.BRAIN, "1.4"));
        appliedFromHost("unmark", () -> sprint.unmark(Channel.HOST, "1.4"));
    }

    @Test
    @DisplayName("release yes: refused from BRAIN with nothing changed; from HOST applied and recorded")
    void releaseYesIsHostOnlyAndRecorded() throws IOException {
        refusedFromBrain(() -> sprint.chooseRelease(Channel.BRAIN, "1.5", true).applied());
        appliedFromHost("release_yes", () -> sprint.chooseRelease(Channel.HOST, "1.5", true).applied());
    }

    @Test
    @DisplayName("release no: refused from BRAIN with nothing changed; from HOST applied and recorded")
    void releaseNoIsHostOnlyAndRecorded() throws IOException {
        refusedFromBrain(() -> sprint.chooseRelease(Channel.BRAIN, "1.5", false).applied());
        appliedFromHost("release_no", () -> sprint.chooseRelease(Channel.HOST, "1.5", false).applied());
    }

    @Test
    @DisplayName("remove stage: refused from BRAIN with nothing changed; from HOST applied and recorded")
    void removeStageIsHostOnlyAndRecorded() throws IOException {
        refusedFromBrain(() -> sprint.removeStage(Channel.BRAIN, "1.5").applied());
        appliedFromHost("remove_stage", () -> sprint.removeStage(Channel.HOST, "1.5").applied());
        assertTrue(sprint.stage("1.5").isEmpty());
    }

    @Test
    @DisplayName("approve plan: refused from BRAIN with nothing changed; from HOST applied and recorded")
    void approvePlanIsHostOnlyAndRecorded() throws IOException {
        refusedFromBrain(() -> record.approvePlan(Channel.BRAIN, "28i", "").applied());
        AuditFixtures.signOffSpecPlan(sprint);
        appliedFromHost("approve_plan", () -> record.approvePlan(Channel.HOST, "28i", "").applied());
    }

    @Test
    @DisplayName("sign off: refused from BRAIN with nothing changed; from HOST applied and recorded")
    void signOffIsHostOnlyAndRecorded() throws IOException {
        refusedFromBrain(() -> record.signOff(Channel.BRAIN, "28i", DocumentStep.SPEC).applied());
        AuditFixtures.signOffRawSpec(sprint);
        appliedFromHost("sign_off", () -> record.signOff(Channel.HOST, "28i", DocumentStep.SPEC).applied());
    }

    @Test
    @DisplayName("close plan: refused from BRAIN with nothing changed; from HOST applied and recorded")
    void closePlanIsHostOnlyAndRecorded() throws IOException {
        refusedFromBrain(() -> record.closePlan(Channel.BRAIN, plan).applied());
        appliedFromHost("close_plan", () -> record.closePlan(Channel.HOST, plan).applied());
    }

    @Test
    @DisplayName("open release order: refused from BRAIN with nothing changed; from HOST applied, recorded as \"release order given\", and the order is kept OPEN")
    void releaseOrderIsHostOnlyAndRecorded() throws IOException {
        Instant at = Instant.parse("2026-12-12T10:00:00Z");
        refusedFromBrain(() -> record.openReleaseOrder(Channel.BRAIN, "", org.jawata.mcp.learn.ReleaseOrder.How.TYPED_WORD, at).applied());
        assertTrue(record.releaseOrder().isEmpty());
        appliedFromHost("release order given", () -> record.openReleaseOrder(Channel.HOST, "", org.jawata.mcp.learn.ReleaseOrder.How.TYPED_WORD, at).applied());
        assertEquals(1, record.releaseOrders().size());
        assertTrue(record.released("28i", "1.4"));
        assertFalse(record.released("28i", "1.5"));
        assertEquals(org.jawata.mcp.learn.ReleaseOrder.How.TYPED_WORD, record.releaseOrder().orElseThrow().how());
        assertEquals(org.jawata.mcp.learn.ReleaseOrder.State.OPEN, record.releaseOrder().orElseThrow().state());
    }

    @Test
    @DisplayName("approve plan sets the choice to the plan's advice only where he had not chosen; his own choice stays")
    void approvePlanSetsTheChoiceOnlyWhereHeHadNotChosen() {
        sprint.chooseRelease(Channel.HOST, "1.5", true);
        AuditFixtures.signOffSpecPlan(sprint);

        Answer answer = record.approvePlan(Channel.HOST, "28i", "");

        assertTrue(answer.applied());
        assertTrue(sprint.stage("1.4").orElseThrow().releaseChoice().orElseThrow().release(), "advice yes became his choice yes");
        assertTrue(sprint.stage("1.5").orElseThrow().releaseChoice().orElseThrow().release(), "his earlier choice yes stays, the advice was no");
    }

    @Test
    @DisplayName("sign off records the SHA-256 of the document's content, and a changed document gives another hash at the next sign-off")
    void signOffRecordsTheContentHashAndAChangedDocumentGivesAnotherOne() throws IOException {
        AuditFixtures.signOffRawSpec(sprint);
        assertTrue(record.signOff(Channel.HOST, "28i", DocumentStep.SPEC).applied());
        Files.writeString(spec, "# the spec, changed\n");
        AuditFixtures.signOffRawSpec(sprint);
        assertTrue(record.signOff(Channel.HOST, "28i", DocumentStep.SPEC).applied());

        List<CommandEntry> history = commandRows(record);
        CommandEntry first = history.get(0);
        CommandEntry second = history.get(1);
        assertEquals(sha256("# the spec\n".getBytes(StandardCharsets.UTF_8)), first.arguments().path("contentSha256").asText());
        assertEquals(sha256(Files.readAllBytes(spec)), second.arguments().path("contentSha256").asText());
        assertNotEquals(first.arguments().path("contentSha256").asText(), second.arguments().path("contentSha256").asText());
        assertEquals(spec.toString(), first.arguments().path("document").asText());
        assertEquals("SPEC", first.arguments().path("documentStep").asText());
    }

    @Test
    @DisplayName("sign off is refused for a phase that has no document and for a document whose file does not exist, and records nothing")
    void signOffNeedsADocumentThatExists() {
        Answer noDocument = record.signOff(Channel.HOST, "28i", DocumentStep.AUDIT);
        sprint.setDocumentStep(DocumentStep.DESIGN, scratch.resolve("missing.md").toString(), DocumentStepState.DONE);
        Answer noFile = record.signOff(Channel.HOST, "28i", DocumentStep.DESIGN);

        assertFalse(noDocument.applied());
        assertFalse(noFile.applied());
        assertTrue(noDocument.reason().contains("document"), noDocument.reason());
        assertTrue(noFile.reason().contains("missing.md"), noFile.reason());
        assertTrue(commandRows(record).isEmpty());
    }

    @Test
    @DisplayName("with no release stage in the record, the order opens bound to no sprint and no stage, and releases none")
    void anOrderWithNoReleaseStageLeftOpensBoundToNone() {
        ProjectRecord memory = ProjectRecord.inMemory();
        Sprint held = memory.addSprint("28i");
        held.addStage("1.4", "", "not advised", "from the plan", "", false, "");

        Answer answer = memory.openReleaseOrder(Channel.HOST, "", org.jawata.mcp.learn.ReleaseOrder.How.TYPED_WORD, Instant.parse("2026-12-12T10:00:00Z"));

        assertTrue(answer.applied(), answer.reason());
        org.jawata.mcp.learn.ReleaseOrder order = memory.releaseOrder().orElseThrow();
        assertEquals("", order.sprint());
        assertEquals("", order.stage());
        assertEquals(org.jawata.mcp.learn.ReleaseOrder.State.OPEN, order.state());
        assertFalse(memory.released("28i", "1.4"));
    }

    @Test
    @DisplayName("the command release_order is gone: HOST sending it is refused as an unknown command, naming it, it is none of his commands, and it opens no order")
    void theCommandReleaseOrderIsRefusedAsUnknown() throws IOException {
        ObjectNode answer = record.command(Channel.HOST, "release_order", JSON.readTree("{\"sprint\":\"28i\",\"stage\":\"1.4\"}"));

        assertFalse(answer.path("ok").asBoolean(), answer.toString());
        assertTrue(answer.path("refused").asText().contains("no command named release_order"), answer.toString());
        assertFalse(ProjectRecord.HIS_COMMANDS.contains("release_order"), ProjectRecord.HIS_COMMANDS.toString());
        assertTrue(record.releaseOrder().isEmpty());
        assertTrue(commandRows(record).isEmpty());
    }

    @Test
    @DisplayName("close plan twice: the second answers as already closed and adds no history entry")
    void closePlanTwiceAnswersAlreadyClosed() {
        assertTrue(record.closePlan(Channel.HOST, plan).applied());
        int historyAfterFirst = commandRows(record).size();

        Answer second = record.closePlan(Channel.HOST, plan);

        assertFalse(second.applied());
        assertTrue(second.reason().contains("already closed"), second.reason());
        assertEquals(historyAfterFirst, commandRows(record).size());
    }

    @Test
    @DisplayName("the history keeps only the last 200 entries")
    void theHistoryKeepsOnlyTheLastTwoHundredEntries() {
        sprint.chooseRelease(Channel.HOST, "1.5", true);
        for (int command = 0; command < 205; command++) {
            sprint.chooseRelease(Channel.HOST, "1.4", command % 2 == 0);
        }

        List<CommandEntry> history = record.history();
        List<CommandEntry> commands = commandRows(record);

        assertEquals(200, history.size(), "the last 200 entries are kept, the engine's steps_changed rows among them");
        assertTrue(commands.size() < 206, "the oldest commands fell out: " + commands.size() + " of 206 are left");
        assertEquals("release_yes", commands.get(commands.size() - 1).name(), "command 204 is the newest");
        for (int at = 1; at < commands.size(); at++) {
            assertNotEquals(commands.get(at - 1).name(), commands.get(at).name(), "the commands left are in the order they were sent (yes and no alternate)");
        }
    }

    @Test
    @DisplayName("the history survives a save and a restore")
    void theHistorySurvivesASaveAndARestore() {
        sprint.mark(Channel.HOST, "1.4");
        AuditFixtures.signOffRawSpec(sprint);
        record.signOff(Channel.HOST, "28i", DocumentStep.SPEC);
        AuditFixtures.signOffSpecPlan(sprint);
        record.approvePlan(Channel.HOST, "28i", "");

        ProjectRecord restored = ProjectRecord.keptInFile(file, null);

        assertEquals(3, commandRows(restored).size());
        assertEquals(commandRows(record), commandRows(restored));
    }

    @Test
    @DisplayName("the approve_plan history entry holds the SHA-256 of the approved plan document, for the sprint's plan and for a phase's plan, and the restored entry holds the same")
    void theApprovePlanHistoryEntryHoldsThePlansSha() throws IOException {
        Path phasePlan = Files.writeString(scratch.resolve("plan-2e.md"), "# the plan of phase 2e\n");
        sprint.addPhase("2e", phasePlan.toString());
        AuditFixtures.signOffSpecPlan(sprint);
        AuditFixtures.record(sprint, Gate.SPEC_PLAN, AuditStep.plan("2e").checkpoint(), Verdict.SIGN_OFF, AuditFixtures.shaOf(phasePlan.toString()),
            new Audit.Hired("fixture"));

        assertTrue(record.approvePlan(Channel.HOST, "28i", "").applied());
        assertTrue(record.approvePlan(Channel.HOST, "28i", "2e").applied());

        String sprintsSha = sha256("# the plan\n".getBytes(StandardCharsets.UTF_8));
        String phasesSha = sha256("# the plan of phase 2e\n".getBytes(StandardCharsets.UTF_8));
        assertNotEquals(sprintsSha, phasesSha);
        for (ProjectRecord held : List.of(record, ProjectRecord.keptInFile(file, null))) {
            List<CommandEntry> approvals = held.history().stream().filter(entry -> entry.name().equals("approve_plan")).toList();
            assertEquals(2, approvals.size());
            assertFalse(approvals.get(0).arguments().has("phase"));
            assertEquals(sprintsSha, approvals.get(0).arguments().path("contentSha256").asText(), "the sprint's plan");
            assertEquals("2e", approvals.get(1).arguments().path("phase").asText());
            assertEquals(phasesSha, approvals.get(1).arguments().path("contentSha256").asText(), "the phase's plan");
        }
    }

    @Test
    @DisplayName("two saves of one state, with a history in it, are byte-equal")
    void twoSavesOfOneStateWithAHistoryAreByteEqual() throws IOException {
        sprint.mark(Channel.HOST, "1.4");
        AuditFixtures.signOffSpecPlan(sprint);
        record.approvePlan(Channel.HOST, "28i", "");
        byte[] first = Files.readAllBytes(file);

        ProjectRecord again = ProjectRecord.keptInFile(file, null);

        assertEquals(2, commandRows(again).size());
        assertArrayEquals(first, Files.readAllBytes(file));
    }

    @Test
    @DisplayName("a file without a history restores with an empty history")
    void aFileWithoutAHistoryRestoresEmpty() throws IOException {
        sprint.mark(Channel.HOST, "1.4");
        JsonNode root = JSON.readTree(Files.readAllBytes(file));
        ((ObjectNode) root).remove("history");
        Files.write(file, JSON.writeValueAsBytes(root));

        ProjectRecord restored = ProjectRecord.keptInFile(file, null);

        assertTrue(commandRows(restored).isEmpty());
        assertTrue(restored.sprint("28i").orElseThrow().stage("1.4").orElseThrow().toDo().marked());
    }

    @Test
    @DisplayName("an in-memory record has no file, so its history entries hold an empty hash")
    void anInMemoryRecordsEntriesHaveAnEmptyHash() {
        ProjectRecord memory = ProjectRecord.inMemory();
        Sprint held = memory.addSprint("28i");
        held.addStage("1.4", "", "advised", "from the plan", "", true, "");

        assertTrue(held.mark(Channel.HOST, "1.4"));

        assertEquals(1, commandRows(memory).size());
        assertEquals("", commandRows(memory).get(0).hash());
        assertEquals("mark", commandRows(memory).get(0).name());
    }

    @Test
    @DisplayName("the dispatcher routes all eight names from HOST, and answers ok")
    void theDispatcherRoutesTheEightNames() throws IOException {
        String[][] calls = {
            {"mark", "{\"sprint\":\"28i\",\"stage\":\"1.4\"}"},
            {"unmark", "{\"sprint\":\"28i\",\"stage\":\"1.4\"}"},
            {"release_no", "{\"sprint\":\"28i\",\"stage\":\"1.5\"}"},
            {"release_yes", "{\"sprint\":\"28i\",\"stage\":\"1.4\"}"},
            {"approve_plan", "{\"sprint\":\"28i\"}"},
            {"sign_off", "{\"sprint\":\"28i\",\"documentStep\":\"SPEC\"}"},
            {"close_plan", "{\"plan\":\"" + plan + "\"}"},
            {"remove_stage", "{\"sprint\":\"28i\",\"stage\":\"1.5\"}"},
        };
        AuditFixtures.signOffRawSpec(sprint);
        AuditFixtures.signOffSpecPlan(sprint);
        for (String[] call : calls) {
            ObjectNode answer = record.command(Channel.HOST, call[0], JSON.readTree(call[1]));
            assertTrue(answer.path("ok").asBoolean(), call[0] + " answered " + answer);
        }
        assertEquals(8, commandRows(record).size());
    }

    @Test
    @DisplayName("the dispatcher refuses a command from BRAIN, and an unknown name, naming it")
    void theDispatcherRefusesAnUnknownNameAndAnyChannelButHost() throws IOException {
        ObjectNode fromBrain = record.command(Channel.BRAIN, "mark", JSON.readTree("{\"sprint\":\"28i\",\"stage\":\"1.4\"}"));
        ObjectNode unknown = record.command(Channel.HOST, "fly", JSON.createObjectNode());

        assertFalse(fromBrain.path("ok").asBoolean());
        assertFalse(sprint.stage("1.4").orElseThrow().toDo().marked());
        assertFalse(unknown.path("ok").asBoolean());
        assertTrue(unknown.path("refused").asText().contains("fly"), unknown.toString());
        assertTrue(commandRows(record).isEmpty());
    }

    @Test
    @DisplayName("each of the eight names is refused from BRAIN, naming itself, with the saved file as it was and no history entry")
    void everyNameIsRefusedFromBrainAndChangesNothing() throws IOException {
        String[] names = {"mark", "unmark", "release_yes", "release_no", "approve_plan", "sign_off", "close_plan", "remove_stage"};
        byte[] before = Files.readAllBytes(file);
        JsonNode arguments = JSON.readTree("{\"sprint\":\"28i\",\"stage\":\"1.4\",\"documentStep\":\"SPEC\",\"plan\":\"" + plan + "\"}");

        for (String name : names) {
            ObjectNode answer = record.command(Channel.BRAIN, name, arguments);

            assertFalse(answer.path("ok").asBoolean(), name + " answered " + answer);
            assertTrue(answer.path("refused").asText().contains(name), answer.toString());
        }

        assertArrayEquals(before, Files.readAllBytes(file));
        assertTrue(commandRows(record).isEmpty());
        assertTrue(record.releaseOrder().isEmpty());
    }

    @Test
    @DisplayName("release_order sent from BRAIN is refused naming itself, and opens no order")
    void theReleaseOrderNameFromBrainOpensNothing() throws IOException {
        ObjectNode answer = record.command(Channel.BRAIN, "release_order", JSON.readTree("{\"sprint\":\"28i\",\"stage\":\"1.4\"}"));

        assertFalse(answer.path("ok").asBoolean(), answer.toString());
        assertTrue(answer.path("refused").asText().contains("release_order"), answer.toString());
        assertTrue(record.releaseOrder().isEmpty());
    }

    @Test
    @DisplayName("the order binds to the barrier stage: the first release stage with no open or used order, so the second order binds to the next release stage")
    void theOrderBindsToTheBarrierStage() {
        sprint.chooseRelease(Channel.HOST, "1.5", true);
        Instant at = Instant.parse("2026-12-12T10:00:00Z");

        assertTrue(record.openReleaseOrder(Channel.HOST, "", org.jawata.mcp.learn.ReleaseOrder.How.TYPED_WORD, at).applied());

        assertEquals("1.4", record.releaseOrder().orElseThrow().stage());
        assertTrue(record.released("28i", "1.4"));
        assertFalse(record.released("28i", "1.5"));

        assertTrue(record.useReleaseOrder());
        assertTrue(record.openReleaseOrder(Channel.HOST, "", org.jawata.mcp.learn.ReleaseOrder.How.TYPED_WORD, at).applied());

        assertEquals("1.5", record.releaseOrder().orElseThrow().stage());
        assertTrue(record.released("28i", "1.5"));
    }

    @Test
    @DisplayName("a second order while the first order is open is refused and keeps the first order")
    void aSecondOrderIsRefusedWhileTheFirstIsOpen() {
        sprint.chooseRelease(Channel.HOST, "1.5", true);
        Instant at = Instant.parse("2026-12-12T10:00:00Z");
        record.openReleaseOrder(Channel.HOST, "", org.jawata.mcp.learn.ReleaseOrder.How.TYPED_WORD, at);

        Answer second = record.openReleaseOrder(Channel.HOST, "", org.jawata.mcp.learn.ReleaseOrder.How.TYPED_WORD, at);

        assertFalse(second.applied());
        assertTrue(second.reason().contains("a release order is already open"), second.reason());
        assertEquals(1, record.releaseOrders().size());
        assertTrue(record.released("28i", "1.4"));
        assertFalse(record.released("28i", "1.5"));
    }

    @Test
    @DisplayName("the command release_open is gone: it is refused as an unknown command, naming it, and opens no order")
    void theCommandReleaseOpenIsRefusedAsUnknown() throws IOException {
        ObjectNode answer = record.command(Channel.HOST, "release_open", JSON.readTree("{\"stage\":\"1.4\"}"));

        assertFalse(answer.path("ok").asBoolean(), answer.toString());
        assertTrue(answer.path("refused").asText().contains("no command named release_open"), answer.toString());
        assertFalse(ProjectRecord.HIS_COMMANDS.contains("release_open"), ProjectRecord.HIS_COMMANDS.toString());
        assertTrue(record.releaseOrder().isEmpty());
    }
}
