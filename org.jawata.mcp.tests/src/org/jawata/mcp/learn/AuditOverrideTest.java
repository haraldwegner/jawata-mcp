package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.jawata.mcp.agent.Channel;
import org.jawata.mcp.learn.ProjectRecord.Answer;
import org.jawata.mcp.learn.ProjectRecord.AuditStep;
import org.jawata.mcp.learn.ProjectRecord.Override;
import org.jawata.mcp.learn.ProjectRecord.DocumentStep;
import org.jawata.mcp.learn.ProjectRecord.DocumentStepState;
import org.jawata.mcp.learn.ProjectRecord.Sprint;
import org.jawata.mcp.step.GateOutcome;
import org.jawata.mcp.step.PlanId;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * 28i R1.1 P105 (record side): his override of an audit lock. It opens the step it was given on, for the version it was given on and for no other
 * step, it is refused to every channel but his, it is kept with his words and the time on the sprint and in the file, and the display reads it first.
 */
class AuditOverrideTest {

    private static final Instant NOW = Instant.parse("2026-12-13T10:00:00Z");
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final ReleaseOrder.How VIEW = ReleaseOrder.How.VIEW;
    private static final ReleaseOrder.How TYPED = ReleaseOrder.How.TYPED_WORD;
    private static final String WORDS = "he said so";

    @TempDir
    Path folder;

    private ProjectRecord record;

    @BeforeEach
    void aRecordWithAFixedClock() {
        PlanLedger ledger = new PlanLedger();
        record = new ProjectRecord(ledger, ledger.getPlanRecordFile(), Clock.fixed(NOW, ZoneOffset.UTC));
    }

    /** Enters sprint {@code name} into {@code into} with a brainstorm, a spec and a plan document, and stages S1 and S2 of checkpoint C1 and C2 and S3 of none. */
    private Sprint sprintIn(ProjectRecord into, String name) throws IOException {
        Path home = Files.createDirectories(folder.resolve(name));
        Sprint sprint = into.addSprint(name);
        for (DocumentStep phase : new DocumentStep[] {DocumentStep.BRAINSTORM, DocumentStep.SPEC, DocumentStep.PLAN}) {
            Path document = home.resolve(phase.name().toLowerCase() + ".md");
            Files.writeString(document, "the " + phase + " of " + name);
            sprint.setDocumentStep(phase, document.toString(), DocumentStepState.NOT_STARTED);
        }
        sprint.addStage("S1", "", "first", "from the plan", "C1", true, "advised");
        sprint.addStage("S2", "S1", "second", "from the plan", "C2", false, "");
        sprint.addStage("S3", "S2", "third", "from the plan", "", false, "");
        return sprint;
    }

    private Sprint sprintNamed(String name) throws IOException {
        return sprintIn(record, name);
    }

    private static String shaOf(Sprint sprint, DocumentStep phase) {
        return AuditFixtures.shaOf(sprint.documentStep(phase).document());
    }

    private static String specSentence(String name) {
        return "the spec of " + name + " cannot be signed: its raw → spec audit is not audited; hire the spec-auditor with audit="
            + "{\"sprint\":\"" + name + "\",\"gate\":\"RAW_SPEC\"}, or /override " + name + " spec";
    }

    private static String reasonOfCommand(JsonNode answer) {
        return answer.path("refused").asText();
    }

    private ObjectNode commandArguments(String sprint, String step) {
        return JSON.createObjectNode().put("sprint", sprint).put("step", step);
    }

    private boolean historyHas(String command) {
        return record.history().stream().anyMatch(entry -> entry.name().equals(command));
    }

    /** The history without the rows the engine itself notes at a save (steps_changed, channel engine): what the commands wrote. */
    private List<ProjectRecord.CommandEntry> commandRows() {
        return record.history().stream().filter(entry -> !entry.name().equals("steps_changed")).toList();
    }

    private Answer overrideSpec(String sprint) {
        return record.override(Channel.HOST, sprint, AuditStep.spec(), WORDS, VIEW);
    }

    /** A plan of two checked steps under stage S1 of that sprint, with both of them passed. */
    private void passedPlanUnderS1(String sprint) {
        List<PlannedStep> chain = new ArrayList<>();
        for (int step = 0; step < 2; step++) {
            chain.add(new PlannedStep("step " + step, "compile_workspace", JSON.createObjectNode(), null, false, false));
        }
        PlanId plan = record.ledger().openSprint("work", "", chain);
        for (int step = 0; step < 2; step++) {
            record.ledger().advanceIfGatePassed(plan, new GateOutcome("compile_workspace", JSON.createObjectNode(), 0, true));
        }
        record.attach(plan, sprint, "S1");
    }

    @Test
    @DisplayName("P105 T1: an override of the SPEC step from HOST is applied, opens the spec lock and lets the spec sign-off through where it was refused")
    void anOverrideOfTheSpecOpensTheSignOff() throws IOException {
        Sprint sprint = sprintNamed("s");
        Answer before = record.signOff(Channel.HOST, "s", DocumentStep.SPEC);

        Answer overridden = overrideSpec("s");
        Optional<String> lock = sprint.lockOn(AuditStep.spec(), shaOf(sprint, DocumentStep.SPEC));
        Answer after = record.signOff(Channel.HOST, "s", DocumentStep.SPEC);

        assertAll(
            () -> assertFalse(before.applied(), "refused before"),
            () -> assertTrue(overridden.applied(), overridden.reason()),
            () -> assertEquals(Optional.empty(), lock),
            () -> assertTrue(after.applied(), after.reason()),
            () -> assertEquals(DocumentStepState.DONE, sprint.documentStep(DocumentStep.SPEC).state()));
    }

    @Test
    @DisplayName("P105 T2: an override of the PLAN step lets the plan approval through, and an override of a CHECKPOINT closes a stage whose plans have all passed")
    void anOverrideOfThePlanAndOfACheckpointOpensThem() throws IOException {
        Sprint sprint = sprintNamed("s");
        passedPlanUnderS1("s");
        Answer approvalBefore = record.approvePlan(Channel.HOST, "s", "");
        boolean closedBefore = record.stageClosed("s", "S1");

        Answer planOverridden = record.override(Channel.HOST, "s", AuditStep.plan(), WORDS, VIEW);
        Answer approvalAfter = record.approvePlan(Channel.HOST, "s", "");
        Answer checkpointOverridden = record.override(Channel.HOST, "s", AuditStep.checkpoint("C1"), WORDS, VIEW);
        boolean closedAfter = record.stageClosed("s", "S1");

        assertAll(
            () -> assertFalse(approvalBefore.applied(), "approval refused before"),
            () -> assertFalse(closedBefore, "stage not closed before"),
            () -> assertTrue(planOverridden.applied(), planOverridden.reason()),
            () -> assertTrue(approvalAfter.applied(), approvalAfter.reason()),
            () -> assertEquals(DocumentStepState.DONE, sprint.documentStep(DocumentStep.PLAN).state()),
            () -> assertTrue(checkpointOverridden.applied(), checkpointOverridden.reason()),
            () -> assertTrue(closedAfter, "stage closed after"));
    }

    @Test
    @DisplayName("P105 T3: from every channel but HOST an override is refused naming the command as his, and the overrides, the lock and the history are as they were")
    void anOverrideFromAnotherChannelIsRefused() throws IOException {
        Sprint sprint = sprintNamed("s");
        String version = shaOf(sprint, DocumentStep.SPEC);
        Optional<String> lockBefore = sprint.lockOn(AuditStep.spec(), version);
        int historyBefore = record.history().size();

        for (Channel channel : Channel.values()) {
            if (channel == Channel.HOST) {
                continue;
            }
            Answer answer = record.override(channel, "s", AuditStep.spec(), WORDS, VIEW);
            assertAll(channel.name(),
                () -> assertFalse(answer.applied()),
                () -> assertEquals("override is his command, given on his channel; the " + channel + " channel changes nothing", answer.reason()),
                () -> assertEquals(List.of(), sprint.overrides()),
                () -> assertEquals(lockBefore, sprint.lockOn(AuditStep.spec(), version)),
                () -> assertEquals(historyBefore, record.history().size()));
        }
    }

    @Test
    @DisplayName("P105 T4: the command override routes spec, plan and checkpoint with its stage from HOST, refuses an agent channel, and answers each route refusal in its words, changing nothing")
    void theCommandRoutesOverride() throws IOException {
        sprintNamed("s");
        sprintNamed("t");
        ObjectNode asBrain = record.command(Channel.BRAIN, "override", commandArguments("s", "spec"));
        ObjectNode spec = record.command(Channel.HOST, "override", commandArguments("s", "spec"));
        ObjectNode plan = record.command(Channel.HOST, "override", commandArguments("s", "plan"));
        ObjectNode checkpoint = record.command(Channel.HOST, "override", commandArguments("s", "checkpoint").put("stage", "S1"));
        List<AuditStep> held = record.sprint("s").orElseThrow().overrides().stream().map(Override::step).toList();
        int historyBefore = record.history().size();

        ObjectNode unknownStep = record.command(Channel.HOST, "override", commandArguments("t", "nonsense"));
        ObjectNode noStage = record.command(Channel.HOST, "override", commandArguments("t", "checkpoint"));
        ObjectNode unknownStage = record.command(Channel.HOST, "override", commandArguments("t", "checkpoint").put("stage", "S9"));
        ObjectNode noCheckpoint = record.command(Channel.HOST, "override", commandArguments("t", "checkpoint").put("stage", "S3"));
        ObjectNode unknownSprint = record.command(Channel.HOST, "override", commandArguments("nobody", "spec"));

        assertAll(
            () -> assertFalse(asBrain.path("ok").asBoolean()),
            () -> assertEquals("override is his command, given on his channel; the BRAIN channel changes nothing", reasonOfCommand(asBrain)),
            () -> assertTrue(spec.path("ok").asBoolean(), spec.toString()),
            () -> assertTrue(plan.path("ok").asBoolean(), plan.toString()),
            () -> assertTrue(checkpoint.path("ok").asBoolean(), checkpoint.toString()),
            () -> assertEquals(List.of(AuditStep.spec(), AuditStep.plan(), AuditStep.checkpoint("C1")), held),
            () -> assertEquals("no step nonsense; the steps are spec, plan, checkpoint", reasonOfCommand(unknownStep)),
            () -> assertEquals("no stage  in sprint t", reasonOfCommand(noStage)),
            () -> assertEquals("no stage S9 in sprint t", reasonOfCommand(unknownStage)),
            () -> assertEquals("stage S3 of sprint t has no checkpoint audit", reasonOfCommand(noCheckpoint)),
            () -> assertEquals("no sprint nobody", reasonOfCommand(unknownSprint)),
            () -> assertFalse(unknownStep.path("ok").asBoolean()),
            () -> assertEquals(List.of(), record.sprint("t").orElseThrow().overrides()),
            () -> assertEquals(historyBefore, record.history().size()));
    }

    @Test
    @DisplayName("P105 T5: the override keeps his step, the version now, the clock's instant, how and his words; routed with no words it keeps the confirmed question and VIEW, with words and TYPED_WORD as given")
    void theOverrideStandsWithHisWordsAndTheTime() throws IOException {
        Sprint direct = sprintNamed("d");
        Sprint routed = sprintNamed("r");
        Sprint typed = sprintNamed("w");

        record.override(Channel.HOST, "d", AuditStep.spec(), WORDS, TYPED);
        record.command(Channel.HOST, "override", commandArguments("r", "spec"));
        record.command(Channel.HOST, "override", commandArguments("r", "plan"));
        record.command(Channel.HOST, "override", commandArguments("r", "checkpoint").put("stage", "S2"));
        record.command(Channel.HOST, "override", commandArguments("w", "spec").put("words", "typed by him").put("how", "TYPED_WORD"));

        assertAll(
            () -> assertEquals(List.of(new Override(AuditStep.spec(), shaOf(direct, DocumentStep.SPEC), NOW, TYPED, WORDS)), direct.overrides()),
            () -> assertEquals(List.of(
                new Override(AuditStep.spec(), shaOf(routed, DocumentStep.SPEC), NOW, VIEW,
                    "Override the spec audit of r? It will let the spec sign-off through."),
                new Override(AuditStep.plan(), shaOf(routed, DocumentStep.PLAN), NOW, VIEW,
                    "Override the plan audit of r? It will let the plan approval through."),
                new Override(AuditStep.checkpoint("C2"), "", NOW, VIEW,
                    "Override the checkpoint audit of r? It will let checkpoint C2 through.")), routed.overrides()),
            () -> assertEquals(List.of(new Override(AuditStep.spec(), shaOf(typed, DocumentStep.SPEC), NOW, TYPED, "typed by him")), typed.overrides()));
    }

    @Test
    @DisplayName("P105 T6: the override holds for the version it was given on: after the spec's bytes change the lock is back, a second override is applied and both are held")
    void theOverrideIsBoundToItsVersion() throws IOException {
        Sprint sprint = sprintNamed("s");
        String first = shaOf(sprint, DocumentStep.SPEC);
        overrideSpec("s");
        Override kept = sprint.overrides().get(0);

        Files.writeString(Path.of(sprint.documentStep(DocumentStep.SPEC).document()), "the spec, edited after the override");
        String second = shaOf(sprint, DocumentStep.SPEC);
        Optional<String> lockAfterEdit = sprint.lockOn(AuditStep.spec(), second);
        Answer again = record.override(Channel.HOST, "s", AuditStep.spec(), "again", VIEW);

        assertAll(
            () -> assertTrue(!first.equals(second), "the bytes changed"),
            () -> assertEquals(Optional.of(specSentence("s")), lockAfterEdit),
            () -> assertTrue(again.applied(), again.reason()),
            () -> assertEquals(2, sprint.overrides().size()),
            () -> assertEquals(kept, sprint.overrides().get(0)),
            () -> assertEquals(second, sprint.overrides().get(1).version()),
            () -> assertEquals(Optional.empty(), sprint.lockOn(AuditStep.spec(), second)));
    }

    @Test
    @DisplayName("P105 T7: an override is refused and nothing changes for a step whose lock is open, a second one on the same version, blank words, a closed sprint, a found sprint and a checkpoint no stage carries")
    void anOverrideThatIsNotNeededOrNotAllowedIsRefused() throws IOException {
        Sprint open = sprintNamed("open");
        AuditFixtures.signOffRawSpec(open);
        Sprint twice = sprintNamed("twice");
        overrideSpec("twice");
        Sprint blank = sprintNamed("blank");
        Sprint closed = sprintNamed("closed");
        closed.restoreStanding(Sprint.Standing.CLOSED, closed.documents(), closed.cutFrom());
        assertTrue(record.found("found", ProjectRecord.Documents.none(), List.of(), List.of(), List.of(), List.of(), null, null, null).applied());
        Sprint nameless = sprintNamed("nameless");
        int historyBefore = record.history().size();

        Answer lockOpen = overrideSpec("open");
        Answer second = overrideSpec("twice");
        Answer noWords = record.override(Channel.HOST, "blank", AuditStep.spec(), "  ", VIEW);
        Answer nullWords = record.override(Channel.HOST, "blank", AuditStep.spec(), null, VIEW);
        Answer onClosed = overrideSpec("closed");
        Answer onFound = overrideSpec("found");
        Answer noSuchCheckpoint = record.override(Channel.HOST, "nameless", AuditStep.checkpoint("C9"), WORDS, VIEW);
        Answer noSprint = overrideSpec("nobody");

        assertAll(
            () -> assertFalse(lockOpen.applied()),
            () -> assertEquals("nothing to override: the spec audit of open does not lock its step", lockOpen.reason()),
            () -> assertEquals(List.of(), open.overrides()),
            () -> assertFalse(second.applied()),
            () -> assertEquals("nothing to override: the spec audit of twice does not lock its step", second.reason()),
            () -> assertEquals(1, twice.overrides().size()),
            () -> assertFalse(noWords.applied()),
            () -> assertTrue(noWords.reason().contains("words"), noWords.reason()),
            () -> assertFalse(nullWords.applied()),
            () -> assertEquals(List.of(), blank.overrides()),
            () -> assertFalse(onClosed.applied()),
            () -> assertTrue(onClosed.reason().startsWith("override: sprint closed is closed"), onClosed.reason()),
            () -> assertEquals(List.of(), closed.overrides()),
            () -> assertFalse(onFound.applied()),
            () -> assertTrue(onFound.reason().startsWith("override: sprint found is found"), onFound.reason()),
            () -> assertEquals(List.of(), record.sprint("found").orElseThrow().overrides()),
            () -> assertFalse(noSuchCheckpoint.applied()),
            () -> assertTrue(noSuchCheckpoint.reason().contains("C9"), noSuchCheckpoint.reason()),
            () -> assertEquals(List.of(), nameless.overrides()),
            () -> assertFalse(noSprint.applied()),
            () -> assertEquals("no sprint nobody", noSprint.reason()),
            () -> assertEquals(historyBefore, record.history().size(), "no refusal wrote a history entry"));
    }

    @Test
    @DisplayName("P105 T8: an override of the SPEC step opens no other step: the plan lock and a checkpoint lock are still held")
    void anOverrideOfOneStepOpensNoOtherStep() throws IOException {
        Sprint sprint = sprintNamed("s");
        overrideSpec("s");
        Sprint other = sprintNamed("t");
        record.override(Channel.HOST, "t", AuditStep.checkpoint("C1"), WORDS, VIEW);

        assertAll(
            () -> assertEquals(Optional.empty(), other.lockOn(AuditStep.checkpoint("C1"), "")),
            () -> assertTrue(other.lockOn(AuditStep.checkpoint("C2"), "").isPresent(), "checkpoint C2 lock held though C1, of the same version, was overridden"),
            () -> assertTrue(other.lockOn(AuditStep.spec(), shaOf(other, DocumentStep.SPEC)).isPresent(), "spec lock held though a checkpoint was overridden"),
            () -> assertEquals(Optional.empty(), sprint.lockOn(AuditStep.spec(), shaOf(sprint, DocumentStep.SPEC))),
            () -> assertTrue(sprint.lockOn(AuditStep.plan(), shaOf(sprint, DocumentStep.PLAN)).isPresent(), "plan lock held"),
            () -> assertTrue(sprint.lockOn(AuditStep.checkpoint("C1"), "").isPresent(), "checkpoint C1 lock held"),
            () -> assertTrue(sprint.lockOn(AuditStep.checkpoint("C2"), "").isPresent(), "checkpoint C2 lock held"));
    }

    @Test
    @DisplayName("P105 T9: the history gets an entry override on HOST with sprint, step, words and how (and the stage for a checkpoint), and the override stands after 201 further commands")
    void theHistoryHoldsTheOverrideAndTheSprintKeepsItPastTheTrim() throws IOException {
        Sprint sprint = sprintNamed("s");
        overrideSpec("s");
        record.override(Channel.HOST, "s", AuditStep.checkpoint("C2"), "for the checkpoint", TYPED);
        ProjectRecord.CommandEntry specEntry = commandRows().get(0);
        ProjectRecord.CommandEntry checkpointEntry = commandRows().get(1);

        for (int more = 0; more < 201; more++) {
            assertTrue(record.run(Channel.HOST).applied());
        }

        assertAll(
            () -> assertEquals("override", specEntry.name()),
            () -> assertEquals("HOST", specEntry.channel()),
            () -> assertEquals(JSON.createObjectNode().put("sprint", "s").put("step", "spec").put("words", WORDS).put("how", "VIEW"), specEntry.arguments()),
            () -> assertEquals("override", checkpointEntry.name()),
            () -> assertEquals(JSON.createObjectNode().put("sprint", "s").put("step", "checkpoint").put("stage", "S2")
                .put("words", "for the checkpoint").put("how", "TYPED_WORD"), checkpointEntry.arguments()),
            () -> assertFalse(historyHas("override"), "the history trimmed to 200 no longer holds it"),
            () -> assertEquals(2, sprint.overrides().size()),
            () -> assertEquals(Optional.empty(), sprint.lockOn(AuditStep.spec(), shaOf(sprint, DocumentStep.SPEC))));
    }

    @Test
    @DisplayName("P105 T10: a hired SIGN_OFF on the same version that arrives after the override leaves the lock open and the display state overridden")
    void anAuditAfterTheOverrideDoesNotTakeItBack() throws IOException {
        Sprint sprint = sprintNamed("s");
        overrideSpec("s");

        AuditFixtures.signOffRawSpec(sprint);

        assertAll(
            () -> assertEquals(Optional.empty(), sprint.lockOn(AuditStep.spec(), shaOf(sprint, DocumentStep.SPEC))),
            () -> assertEquals(AuditDisplay.State.overridden, record.documentStepAudit("s", DocumentStep.SPEC).orElseThrow().state()));
    }

    @Test
    @DisplayName("P105 T11: the display of an overridden step reads overridden by you with the instant, not overridable, no lock; stageAudit and the snapshot agree")
    void theDisplayReadsOverridden() throws IOException {
        sprintNamed("s");
        overrideSpec("s");
        record.override(Channel.HOST, "s", AuditStep.checkpoint("C1"), WORDS, VIEW);

        AuditDisplay spec = record.documentStepAudit("s", DocumentStep.SPEC).orElseThrow();
        AuditDisplay stage = record.stageAudit("s", "S1").orElseThrow();
        JsonNode snapshot = ProjectSnapshot.of(record);
        JsonNode specRow = null;
        for (JsonNode sprintRow : snapshot.path("sprints")) {
            if (sprintRow.path("name").asText().equals("s")) {
                for (JsonNode row : sprintRow.path("documentSteps")) {
                    if (row.path("documentStep").asText().equals("SPEC")) {
                        specRow = row;
                    }
                }
            }
        }
        JsonNode shown = specRow;
        assertNotNull(shown, "the snapshot has the SPEC row");

        assertAll(
            () -> assertEquals(AuditDisplay.State.overridden, spec.state()),
            () -> assertEquals("overridden by you, " + NOW, spec.text()),
            () -> assertFalse(spec.overridable()),
            () -> assertEquals(Optional.empty(), record.documentStepLock("s", DocumentStep.SPEC)),
            () -> assertEquals(AuditDisplay.State.overridden, stage.state()),
            () -> assertEquals("overridden by you, " + NOW, stage.text()),
            () -> assertFalse(stage.overridable()),
            () -> assertEquals("overridden", shown.path("audit").path("state").asText()),
            () -> assertTrue(shown.path("lock").isNull(), "lock is JSON null: " + shown.path("lock")));
    }

    @Test
    @DisplayName("P105 T12: HIS_COMMANDS holds override as its fourteenth entry; since 28i R1.1 E5b the two commands of the orders follow it, and since E7 use_plans_folder, 17 in all")
    void overrideIsHisFourteenthCommand() {
        assertAll(
            () -> assertEquals(20, ProjectRecord.HIS_COMMANDS.size()),
            () -> assertEquals("override", ProjectRecord.HIS_COMMANDS.get(13)),
            () -> assertEquals(List.of("give_order", "withdraw_order", "use_plans_folder"), ProjectRecord.HIS_COMMANDS.subList(14, 17)));
    }

    // ---- the file

    private static JsonNode readJson(Path file) throws IOException {
        return JSON.readTree(Files.readAllBytes(file));
    }

    @Test
    @DisplayName("P105 T13: an override given on a record kept in a file is held by a second record over the same file, equal, with the lock open there and the sign-off and approval applied")
    void anOverrideSurvivesTheFile() throws IOException {
        Path file = folder.resolve("plans").resolve("project-control.json");
        ProjectRecord first = ProjectRecord.keptInFile(file, null);
        Sprint sprint = sprintIn(first, "s");
        assertTrue(first.override(Channel.HOST, "s", AuditStep.spec(), WORDS, TYPED).applied());
        assertTrue(first.override(Channel.HOST, "s", AuditStep.plan(), "plan words", VIEW).applied());
        assertTrue(first.override(Channel.HOST, "s", AuditStep.checkpoint("C1"), "cp words", VIEW).applied());

        ProjectRecord second = ProjectRecord.keptInFile(file, null);
        Sprint back = second.sprint("s").orElseThrow();
        Answer signed = second.signOff(Channel.HOST, "s", DocumentStep.SPEC);
        Answer approved = second.approvePlan(Channel.HOST, "s", "");

        assertAll(
            () -> assertEquals(3, sprint.overrides().size()),
            () -> assertEquals(sprint.overrides(), back.overrides()),
            () -> assertEquals(Optional.empty(), back.lockOn(AuditStep.checkpoint("C1"), "")),
            () -> assertTrue(signed.applied(), signed.reason()),
            () -> assertTrue(approved.applied(), approved.reason()));
    }

    @Test
    @DisplayName("P105 T14: a file saved with no override holds no overrides key at all, and a file with no overrides key reads as none")
    void aFileWithNoOverrideHasNoKey() throws IOException {
        Path file = folder.resolve("project-control.json");
        ProjectRecord first = ProjectRecord.keptInFile(file, null);
        sprintIn(first, "s");
        String text = Files.readString(file);
        Path old = folder.resolve("old").resolve("project-control.json");
        Files.createDirectories(old.getParent());
        Files.writeString(old, """
            {"sprints":[{"name":"old","standing":"OPEN","phases":{},"stages":[]}]}
            """);

        ProjectRecord restored = ProjectRecord.keptInFile(old, null);
        assertTrue(first.override(Channel.HOST, "s", AuditStep.spec(), WORDS, VIEW).applied());
        JsonNode row = readJson(file).path("sprints").get(0).path("overrides").path(0);
        List<String> keys = new ArrayList<>();
        row.fieldNames().forEachRemaining(keys::add);

        assertAll(
            () -> assertFalse(text.contains("overrides"), "no key in the saved file"),
            () -> assertEquals(List.of("at", "checkpoint", "gate", "how", "version", "words"), keys.stream().sorted().toList(),
                "once he overrides, the key holds the six fields"),
            () -> assertEquals(List.of(), restored.sprint("old").orElseThrow().overrides()),
            () -> assertFalse(Files.exists(old.resolveSibling("project-control.json.corrupt")), "not moved aside"));
    }

    /** A file with one override of sprint s, then the stored override's field set to that value; the record read from it. */
    private ProjectRecord readWithStoredField(String field, String value) throws IOException {
        Path file = folder.resolve("bad-" + field).resolve("project-control.json");
        ProjectRecord first = ProjectRecord.keptInFile(file, null);
        sprintIn(first, "s");
        assertTrue(first.override(Channel.HOST, "s", AuditStep.spec(), WORDS, VIEW).applied());
        ObjectNode root = (ObjectNode) readJson(file);
        JsonNode rows = root.path("sprints").get(0).path("overrides");
        assertEquals(1, rows.size(), "the writer wrote the override");
        ((ObjectNode) rows.get(0)).put(field, value);
        Files.write(file, JSON.writeValueAsBytes(root));
        ProjectRecord restored = ProjectRecord.keptInFile(file, null);
        assertTrue(Files.exists(file.resolveSibling("project-control.json.corrupt")), "the file was moved aside");
        return restored;
    }

    @Test
    @DisplayName("P105 T15a: a stored override with an unknown gate moves the file aside as .corrupt and the record starts without it")
    void anOverrideWithAnUnknownGateMovesTheFileAside() throws IOException {
        ProjectRecord restored = readWithStoredField("gate", "NO_SUCH_GATE");

        assertTrue(restored.sprint("s").map(held -> held.overrides().isEmpty()).orElse(true));
    }

    @Test
    @DisplayName("P105 T15b: a stored override with an unknown how moves the file aside as .corrupt and the record starts without it")
    void anOverrideWithAnUnknownHowMovesTheFileAside() throws IOException {
        ProjectRecord restored = readWithStoredField("how", "BY_SHOUTING");

        assertTrue(restored.sprint("s").map(held -> held.overrides().isEmpty()).orElse(true));
    }

    @Test
    @DisplayName("P105 T15c: a stored override with a time that cannot be parsed moves the file aside as .corrupt and the record starts without it")
    void anOverrideWithAnUnparseableTimeMovesTheFileAside() throws IOException {
        ProjectRecord restored = readWithStoredField("at", "yesterday");

        assertTrue(restored.sprint("s").map(held -> held.overrides().isEmpty()).orElse(true));
    }
}
