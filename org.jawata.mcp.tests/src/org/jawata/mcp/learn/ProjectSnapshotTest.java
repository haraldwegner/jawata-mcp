package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.jawata.mcp.agent.Channel;
import org.jawata.mcp.learn.ProjectRecord.DocumentStep;
import org.jawata.mcp.learn.ProjectRecord.DocumentStepState;
import org.jawata.mcp.learn.ProjectRecord.Sprint;
import org.jawata.mcp.step.GateOutcome;
import org.jawata.mcp.step.PlanId;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/** 1.4c-1 instruction 2: the snapshot of the record, format 1, counted from the record and the ledger and never written. */
class ProjectSnapshotTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @TempDir
    Path scratch;

    /** A plan of {@code steps} checked steps entered into the ledger of the record, with {@code passed} of them passed. */
    private PlanId planOf(ProjectRecord record, String name, int steps, int passed) {
        List<PlannedStep> chain = new ArrayList<>();
        for (int step = 0; step < steps; step++) {
            chain.add(new PlannedStep("step " + step, "compile_workspace", JSON.createObjectNode(), null, false, false));
        }
        PlanId plan = record.ledger().openSprint(name, "", chain);
        for (int step = 0; step < passed; step++) {
            record.ledger().advanceIfGatePassed(plan, new GateOutcome("compile_workspace", JSON.createObjectNode(), 0, true));
        }
        return plan;
    }

    /** Sprint 28j: stage 1 marked and advised no release; stage 2 advised yes, a plan of 4 checks with 2 passed; stage 3 chosen yes, all passed. */
    private ProjectRecord scenario() {
        ProjectRecord record = ProjectRecord.keptInFile(scratch.resolve("project-control.json"), null);
        Sprint sprint = record.addSprint("28j");
        sprint.setDocumentStep(DocumentStep.BRAINSTORM, scratch.resolve("brainstorm.md").toString(), DocumentStepState.DONE);
        sprint.addStage("1", "", "One", "from the plan", "", false, "");
        sprint.addStage("2", "1", "Two", "from the plan", "", true, "the person sees the page");
        sprint.addStage("3", "2", "Three", "from the plan", "", false, "");
        sprint.mark(Channel.HOST, "1");
        record.attach(planOf(record, "work two", 4, 2), "28j", "2");
        record.attach(planOf(record, "work three", 2, 2), "28j", "3");
        sprint.chooseRelease(Channel.HOST, "3", true);
        return record;
    }

    private static JsonNode stage(JsonNode snapshot, String id) {
        for (JsonNode stage : snapshot.path("sprints").get(0).path("stages")) {
            if (stage.path("id").asText().equals(id)) {
                return stage;
            }
        }
        throw new AssertionError("no stage " + id + " in " + snapshot);
    }

    @Test
    @DisplayName("the empty record gives format 2 with empty sprints, the file and push states, and the empty blocks")
    void theEmptyRecordGivesFormatOne() {
        JsonNode snapshot = ProjectSnapshot.of(ProjectRecord.inMemory());

        assertEquals(2, snapshot.path("format").asInt());
        assertTrue(snapshot.path("sprints").isArray() && snapshot.path("sprints").isEmpty());
        assertEquals("in memory: no file", snapshot.path("fileState").asText());
        assertEquals("not published", snapshot.path("pushState").path("state").asText());
        assertEquals("no plans repository handed over", snapshot.path("pushState").path("reason").asText());
        assertTrue(snapshot.path("plansFolder").isNull());
        assertTrue(snapshot.path("releases").isEmpty() && snapshot.path("waitingForYou").isEmpty() && snapshot.path("closed").isEmpty());
        assertEquals(0, snapshot.path("notInTheRecordYet").path("count").asInt());
        assertTrue(snapshot.path("history").isEmpty());
        JsonNode run = snapshot.path("run");
        assertTrue(run.has("chat") && run.path("chat").isNull());
        assertFalse(run.path("paused").asBoolean(true));
        assertEquals("team", run.path("mode").asText());
    }

    @Test
    @DisplayName("a run block of chat chat-1, paused, mode single is written into run as given")
    void theRunBlockIsWrittenAsGiven() {
        JsonNode run = ProjectSnapshot.of(ProjectRecord.inMemory(), new ProjectSnapshot.RunBlock("chat-1", true, "single")).path("run");

        assertEquals("chat-1", run.path("chat").asText());
        assertTrue(run.path("paused").asBoolean());
        assertEquals("single", run.path("mode").asText());
    }

    @Test
    @DisplayName("a run block without a chat writes the json null for chat, and the whole text equals the one-argument form")
    void aRunBlockWithoutAChatIsThePlaceholder() {
        ProjectRecord record = scenario();

        JsonNode run = ProjectSnapshot.of(record, new ProjectSnapshot.RunBlock(null, false, "team")).path("run");

        assertTrue(run.has("chat") && run.path("chat").isNull());
        assertEquals("{\"chat\":null,\"paused\":false,\"mode\":\"team\"}", run.toString());
        assertEquals(ProjectSnapshot.of(record).toString(), ProjectSnapshot.of(record, new ProjectSnapshot.RunBlock(null, false, "team")).toString());
    }

    @Test
    @DisplayName("apart from run, a snapshot with a run block equals the one-argument snapshot of a record that has stages")
    void apartFromRunTheSnapshotIsTheSame() {
        ProjectRecord record = scenario();

        ObjectNode plain = ProjectSnapshot.of(record);
        ObjectNode given = ProjectSnapshot.of(record, new ProjectSnapshot.RunBlock("chat-1", true, "single"));

        assertEquals("chat-1", given.path("run").path("chat").asText());
        assertEquals(1, given.path("sprints").size());
        assertEquals(3, given.path("sprints").get(0).path("stages").size());
        plain.remove("run");
        given.remove("run");
        assertEquals(plain.toString(), given.toString());
    }

    @Test
    @DisplayName("a record placed in a plans folder names the folder and its file state")
    void thePlansFolderIsNamed() throws IOException {
        Path plans = Files.createDirectories(scratch.resolve("plans"));

        JsonNode snapshot = ProjectSnapshot.of(ProjectRecord.placed(scratch.resolve("engine"), plans.toString()));

        assertEquals(plans.toString(), snapshot.path("plansFolder").asText());
        assertEquals("plans folder", snapshot.path("fileState").asText());
    }

    @Test
    @DisplayName("a sprint of three stages gives the marks, the bar 2 of 4, running only for the second, a ready release row that waits for him, and the third closed")
    void aSprintOfThreeStages() {
        JsonNode snapshot = ProjectSnapshot.of(scenario());

        JsonNode sprint = snapshot.path("sprints").get(0);
        assertEquals("28j", sprint.path("name").asText());
        assertEquals(3, sprint.path("stages").size());
        assertEquals("1", sprint.path("stages").get(0).path("id").asText());
        assertEquals("2", sprint.path("stages").get(1).path("id").asText());
        assertEquals("3", sprint.path("stages").get(2).path("id").asText());
        assertEquals(2, sprint.path("stages").get(2).path("order").asInt());
        assertEquals(6, sprint.path("documentSteps").size());
        assertEquals("BRAINSTORM", sprint.path("documentSteps").get(0).path("documentStep").asText());
        assertTrue(stage(snapshot, "1").path("mark").asBoolean());
        assertFalse(stage(snapshot, "2").path("mark").asBoolean());
        assertEquals(2, stage(snapshot, "2").path("bar").path("passed").asInt());
        assertEquals(4, stage(snapshot, "2").path("bar").path("entered").asInt());
        assertTrue(stage(snapshot, "2").path("running").asBoolean());
        assertFalse(stage(snapshot, "1").path("running").asBoolean());
        assertFalse(stage(snapshot, "3").path("running").asBoolean());
        JsonNode plan = stage(snapshot, "2").path("plans").get(0);
        assertEquals("work two", plan.path("name").asText());
        assertEquals(2, plan.path("passed").asInt());
        assertEquals(4, plan.path("entered").asInt());
        assertEquals("the person sees the page", stage(snapshot, "2").path("release").path("reason").asText());
        assertTrue(stage(snapshot, "2").path("release").path("advice").asBoolean());
        assertEquals("yes", stage(snapshot, "3").path("release").path("choice").asText());
        assertTrue(stage(snapshot, "2").path("release").path("choice").isNull());

        JsonNode releases = snapshot.path("releases");
        assertEquals(List.of("2", "3"), releases.findValuesAsText("stage"));
        assertEquals(List.of("waiting", "ready"), releases.findValuesAsText("state"));
        assertEquals(List.of("3"), snapshot.path("waitingForYou").findValuesAsText("stage"));
        assertEquals("ready", snapshot.path("waitingForYou").get(0).path("state").asText());
        assertEquals(List.of("3"), snapshot.path("closed").findValuesAsText("stage"));
    }

    @Test
    @DisplayName("after his release order the row reads ordered and leaves waitingForYou, and the stage stays closed")
    void anOrderedRowLeavesWaitingForYou() {
        ProjectRecord record = scenario();
        record.sprint("28j").orElseThrow().chooseRelease(Channel.HOST, "2", false);
        assertTrue(record.openReleaseOrder(Channel.HOST, "", org.jawata.mcp.learn.ReleaseOrder.How.TYPED_WORD, java.time.Instant.now()).applied());

        JsonNode snapshot = ProjectSnapshot.of(record);

        assertEquals(List.of("ordered"), snapshot.path("releases").findValuesAsText("state"));
        assertEquals(List.of("3"), snapshot.path("releases").findValuesAsText("stage"));
        assertTrue(snapshot.path("waitingForYou").isEmpty());
        assertEquals(List.of("3"), snapshot.path("closed").findValuesAsText("stage"));
    }

    @Test
    @DisplayName("a stage that gets no release has no release row, whether the plan advised no or he chose no")
    void aNoReleaseStageHasNoRow() {
        ProjectRecord record = scenario();
        record.sprint("28j").orElseThrow().chooseRelease(Channel.HOST, "2", false);

        JsonNode snapshot = ProjectSnapshot.of(record);

        assertEquals(List.of("3"), snapshot.path("releases").findValuesAsText("stage"));
        assertFalse(stage(snapshot, "1").path("release").path("row").asBoolean(true));
        assertFalse(stage(snapshot, "2").path("release").path("row").asBoolean(true));
        assertEquals("no", stage(snapshot, "2").path("release").path("choice").asText());
        assertTrue(stage(snapshot, "3").path("release").path("row").asBoolean());
    }

    @Test
    @DisplayName("P6: two plans that hang under no stage give notInTheRecordYet a count of 0 (no found sprint) and no plan rows")
    void twoPlansNotAttached() {
        ProjectRecord record = ProjectRecord.inMemory();
        planOf(record, "one", 1, 0);
        planOf(record, "two", 1, 0);

        JsonNode snapshot = ProjectSnapshot.of(record);

        assertEquals(0, snapshot.path("notInTheRecordYet").path("count").asInt());
        assertTrue(snapshot.path("notInTheRecordYet").path("plans").isArray() && snapshot.path("notInTheRecordYet").path("plans").isEmpty());
    }

    private static final java.time.Instant AT = java.time.Instant.parse("2026-12-10T09:00:00Z");

    /** A record whose clock stands at {@link #AT}, so that the time of a sign-off is known. */
    private static ProjectRecord clockedRecord() {
        PlanLedger ledger = new PlanLedger();
        return new ProjectRecord(ledger, ledger.getPlanRecordFile(), java.time.Clock.fixed(AT, java.time.ZoneOffset.UTC));
    }

    private String writtenFile(String name, String text) throws IOException {
        Path path = scratch.resolve(name);
        Files.writeString(path, text);
        return path.toString();
    }

    private static ProjectRecord.FoundStage foundStage(String id, boolean releaseAdvice) {
        return new ProjectRecord.FoundStage(id, "", "title " + id, "found", "", releaseAdvice, releaseAdvice ? "the person sees it" : "", List.of());
    }

    private static JsonNode sprintNamed(JsonNode snapshot, String name) {
        for (JsonNode sprint : snapshot.path("sprints")) {
            if (sprint.path("name").asText().equals(name)) {
                return sprint;
            }
        }
        throw new AssertionError("no sprint " + name + " in " + snapshot.path("sprints"));
    }

    @Test
    @DisplayName("P6 D12: 58 plans of the ledger that hang under no stage give notInTheRecordYet.plans as an empty array and a count of 0")
    void theLoosePlansOfTheLedgerAreNoLongerDrawn() {
        ProjectRecord record = ProjectRecord.inMemory();
        for (int plan = 0; plan < 58; plan++) {
            planOf(record, "loose " + plan, 1, 0);
        }
        assertEquals(58, record.notAttached().size());

        JsonNode notYet = ProjectSnapshot.of(record).path("notInTheRecordYet");

        assertEquals(0, notYet.path("count").asInt());
        assertTrue(notYet.path("plans").isArray() && notYet.path("plans").isEmpty(), notYet.toString());
        assertTrue(notYet.path("sprints").isArray() && notYet.path("sprints").isEmpty(), notYet.toString());
    }

    @Test
    @DisplayName("P6: an open sprint made with addSprint shows standing open, cutFrom empty and unread []; one cut from a start-up document shows its path")
    void anOpenSprintShowsItsStandingItsCutFromAndItsUnread() throws IOException {
        ProjectRecord record = ProjectRecord.inMemory();
        Path plans = Files.createDirectory(scratch.resolve("plans"));
        record.addSprint("28k");
        record.addSprint("28m", plans, "/plans/startup-28m.md");

        JsonNode snapshot = ProjectSnapshot.of(record);

        JsonNode plain = sprintNamed(snapshot, "28k");
        assertEquals("open", plain.path("standing").asText());
        assertTrue(plain.has("cutFrom") && plain.path("cutFrom").isTextual() && plain.path("cutFrom").asText().isEmpty(), plain.toString());
        assertTrue(plain.path("unread").isArray() && plain.path("unread").isEmpty(), plain.toString());
        JsonNode cut = sprintNamed(snapshot, "28m");
        assertEquals("open", cut.path("standing").asText());
        assertEquals("/plans/startup-28m.md", cut.path("cutFrom").asText());
    }

    @Test
    @DisplayName("P6: a found sprint is not in sprints[]; it is under notInTheRecordYet.sprints with its documents, stage count, progress and unread, and holds no release row")
    void aFoundSprintIsOnlyUnderNotInTheRecordYet() throws IOException {
        ProjectRecord record = clockedRecord();
        String audit = writtenFile("a1.md", "VERDICT: REFUSE");
        ProjectRecord.Documents documents = new ProjectRecord.Documents("raw.md", "brainstorm.md", "spec.md", "plan.md", "design.md");
        assertTrue(record.found("28k", documents, List.of(foundStage("1.1", true), foundStage("1.2", true)),
            List.of(new ProjectRecord.FoundAudit(Audit.Gate.RAW_SPEC, "", audit, 0)), List.of(), List.of("notes.txt", "x.bin"), null, null, null).applied());

        JsonNode snapshot = ProjectSnapshot.of(record);

        assertTrue(snapshot.path("sprints").isArray() && snapshot.path("sprints").isEmpty(), snapshot.path("sprints").toString());
        JsonNode notYet = snapshot.path("notInTheRecordYet");
        assertEquals(1, notYet.path("count").asInt());
        assertTrue(notYet.path("plans").isArray() && notYet.path("plans").isEmpty());
        assertEquals(1, notYet.path("sprints").size());
        JsonNode found = notYet.path("sprints").get(0);
        assertEquals("28k", found.path("name").asText());
        assertEquals("raw.md", found.path("documents").path("raw").asText());
        assertEquals("brainstorm.md", found.path("documents").path("brainstorm").asText());
        assertEquals("spec.md", found.path("documents").path("spec").asText());
        assertEquals("plan.md", found.path("documents").path("plan").asText());
        assertEquals("design.md", found.path("documents").path("design").asText());
        assertEquals(2, found.path("stageCount").asInt());
        assertEquals(2, found.path("progress").path("entered").asInt());
        assertEquals(0, found.path("progress").path("passed").asInt());
        assertEquals(2, found.path("unread").size());
        assertEquals("notes.txt", found.path("unread").get(0).asText());
        assertEquals("x.bin", found.path("unread").get(1).asText());
        assertTrue(snapshot.path("releases").isEmpty() && snapshot.path("waitingForYou").isEmpty() && snapshot.path("closed").isEmpty(), snapshot.toString());
    }

    @Test
    @DisplayName("P6: the progress of a found sprint is the sum over its stages of the checks entered and passed of the plans under them")
    void aFoundSprintCountsTheProgressOfItsPlans() {
        ProjectRecord record = clockedRecord();
        assertTrue(record.found("28k", ProjectRecord.Documents.none(), List.of(foundStage("1.1", false), foundStage("1.2", false)), List.of(), List.of(),
            List.of(), null, null, null).applied());
        assertTrue(record.attach(planOf(record, "first", 4, 2), "28k", "1.1"));
        assertTrue(record.attach(planOf(record, "second", 3, 3), "28k", "1.2"));

        JsonNode progress = ProjectSnapshot.of(record).path("notInTheRecordYet").path("sprints").get(0).path("progress");

        assertEquals(7, progress.path("entered").asInt());
        assertEquals(5, progress.path("passed").asInt());
    }

    @Test
    @DisplayName("P6: import_sprint moves the sprint into sprints[] as imported with an unsigned imported audit row")
    void anImportedSprintShowsItsImportedAuditUntilItIsSigned() throws IOException {
        ProjectRecord record = clockedRecord();
        String audit = writtenFile("a1.md", "VERDICT: SIGN-OFF");
        assertTrue(record.found("28k", ProjectRecord.Documents.none(), List.of(foundStage("1.1", false)),
            List.of(new ProjectRecord.FoundAudit(Audit.Gate.RAW_SPEC, "", audit, 0)), List.of(), List.of(), null, null, null).applied());
        assertTrue(record.importSprint(Channel.HOST, "28k").applied());

        JsonNode imported = ProjectSnapshot.of(record);

        assertEquals(0, imported.path("notInTheRecordYet").path("count").asInt());
        assertTrue(imported.path("notInTheRecordYet").path("sprints").isEmpty());
        JsonNode sprint = sprintNamed(imported, "28k");
        assertEquals("imported", sprint.path("standing").asText());
        JsonNode row = sprint.path("audits").get(0);
        assertEquals("imported", row.path("kind").asText());
        assertEquals(audit, row.path("file").asText());
        assertTrue(row.has("hireId") && row.path("hireId").isNull(), row.toString());
        assertTrue(row.has("counts") && !row.path("counts").asBoolean(true), row.toString());
        assertTrue(row.has("signedAt") && row.path("signedAt").isNull(), row.toString());
    }

    @Test
    @DisplayName("P6: the import by order opens a found sprint in one step and signs its imported audit row")
    void anImportByOrderOpensTheSprintAndSignsTheRow() throws IOException {
        ProjectRecord record = clockedRecord();
        ImportOrderInWork.importOrderInWork(record);
        String audit = writtenFile("a1.md", "VERDICT: SIGN-OFF");
        assertTrue(record.found("28k", ProjectRecord.Documents.none(), List.of(foundStage("1.1", false)),
            List.of(new ProjectRecord.FoundAudit(Audit.Gate.RAW_SPEC, "", audit, 0)), List.of(), List.of(), null, null, null).applied());

        assertTrue(record.importedByOrder("28k").applied());
        JsonNode signed = sprintNamed(ProjectSnapshot.of(record), "28k");

        assertEquals("open", signed.path("standing").asText());
        JsonNode signedRow = signed.path("audits").get(0);
        assertEquals("SIGN_OFF", signedRow.path("verdict").asText());
        assertTrue(signedRow.path("counts").asBoolean(), signedRow.toString());
        assertEquals(AT.toString(), signedRow.path("signedAt").asText());
    }

    @Test
    @DisplayName("P6: a hired audit row shows kind hire, the hire id, file null, signedAt null, counts true and the fields the record holds")
    void aHiredAuditShowsItsHire() throws IOException {
        ProjectRecord record = ProjectRecord.inMemory();
        Path plans = Files.createDirectory(scratch.resolve("plans"));
        ProjectRecord.Sprint sprint = record.addSprint("28k", plans, null);
        Files.writeString(Path.of(sprint.documents().brainstorm()), "the brainstorm of 28k");
        Files.writeString(Path.of(sprint.documents().spec()), "the spec of 28k");
        assertTrue(record.auditHireEnded("hire-7", "spec-auditor", new AuditOrder("28k", Audit.Gate.RAW_SPEC, ""), "The spec holds.\nVERDICT: REFUSE\n").applied());
        Audit held = sprint.audits().get(0);

        JsonNode row = sprintNamed(ProjectSnapshot.of(record), "28k").path("audits").get(0);

        assertEquals("hire", row.path("kind").asText());
        assertEquals("hire-7", row.path("hireId").asText());
        assertTrue(row.has("file") && row.path("file").isNull(), row.toString());
        assertTrue(row.has("signedAt") && row.path("signedAt").isNull(), row.toString());
        assertTrue(row.path("counts").asBoolean(), row.toString());
        assertEquals(held.id(), row.path("id").asText());
        assertEquals("RAW_SPEC", row.path("gate").asText());
        assertEquals(held.checkpoint(), row.path("checkpoint").asText());
        assertEquals(held.round(), row.path("round").asInt());
        assertEquals("REFUSE", row.path("verdict").asText());
        assertEquals(held.baselineSha(), row.path("baseline").asText());
        assertEquals(held.auditedSha(), row.path("audited").asText());
    }

    @Test
    @DisplayName("P6: a closed sprint shows standing closed and its unread names but no audits key; another sprint's audits are unaffected")
    void aClosedSprintHasNoAuditsKey() throws IOException {
        ProjectRecord record = clockedRecord();
        String audit = writtenFile("a1.md", "VERDICT: SIGN-OFF");
        assertTrue(record.found("28m", ProjectRecord.Documents.none(), List.of(), List.of(new ProjectRecord.FoundAudit(Audit.Gate.RAW_SPEC, "", audit, 0)),
            List.of(), List.of("notes.txt"), null, null, null).applied());
        assertTrue(record.found("28n", ProjectRecord.Documents.none(), List.of(), List.of(new ProjectRecord.FoundAudit(Audit.Gate.RAW_SPEC, "", audit, 0)),
            List.of(), List.of(), null, null, null).applied());
        assertTrue(record.importSprint(Channel.HOST, "28m").applied());
        assertTrue(record.importSprint(Channel.HOST, "28n").applied());
        assertTrue(record.closeSprint(Channel.HOST, "28m").applied());
        assertEquals(1, record.sprint("28m").orElseThrow().audits().size());

        JsonNode snapshot = ProjectSnapshot.of(record);

        JsonNode closed = sprintNamed(snapshot, "28m");
        assertEquals("closed", closed.path("standing").asText());
        assertFalse(closed.has("audits"), closed.toString());
        assertEquals("notes.txt", closed.path("unread").get(0).asText());
        JsonNode other = sprintNamed(snapshot, "28n");
        assertEquals(1, other.path("audits").size());
        assertEquals("imported", other.path("standing").asText());
    }

    @Test
    @DisplayName("P6: the phases of a shown sprint still carry the worked-out state and document of sprint.phase(phase)")
    void theDocumentStepsCarryTheWorkedOutState() throws IOException {
        ProjectRecord record = ProjectRecord.inMemory();
        Path plans = Files.createDirectory(scratch.resolve("plans"));
        ProjectRecord.Sprint sprint = record.addSprint("28k", plans, null);
        Files.writeString(Path.of(sprint.documents().spec()), "the spec of 28k, written by now");

        JsonNode phases = sprintNamed(ProjectSnapshot.of(record), "28k").path("documentSteps");

        assertEquals(ProjectRecord.DocumentStep.values().length, phases.size());
        for (int at = 0; at < phases.size(); at++) {
            ProjectRecord.DocumentStepEntry entry = sprint.documentStep(ProjectRecord.DocumentStep.values()[at]);
            assertEquals(ProjectRecord.DocumentStep.values()[at].name(), phases.get(at).path("documentStep").asText());
            assertEquals(entry.state().name(), phases.get(at).path("state").asText());
            assertEquals(entry.document(), phases.get(at).path("document").asText());
        }
        assertEquals("IN_PROGRESS", phases.get(ProjectRecord.DocumentStep.SPEC.ordinal()).path("state").asText());
    }

    @Test
    @DisplayName("the history block holds the last 20 commands, newest last")
    void theHistoryHoldsTheLastTwenty() {
        ProjectRecord record = scenario();
        for (int round = 0; round < 12; round++) {
            record.sprint("28j").orElseThrow().unmark(Channel.HOST, "1");
            record.sprint("28j").orElseThrow().mark(Channel.HOST, "1");
        }

        JsonNode history = ProjectSnapshot.of(record).path("history");

        assertEquals(20, history.size());
        assertEquals("mark", history.get(19).path("name").asText());
        assertEquals("HOST", history.get(19).path("channel").asText());
        assertEquals("1", history.get(19).path("arguments").path("stage").asText());
        assertEquals(record.history().get(record.history().size() - 1).hash(), history.get(19).path("hash").asText());
    }

    @Test
    @DisplayName("a snapshot of one state is the same text every time, and of the record restored from its file too")
    void theSnapshotIsByteStable() {
        ProjectRecord record = scenario();
        String first = ProjectSnapshot.of(record).toString();

        assertEquals(first, ProjectSnapshot.of(record).toString());
        assertEquals(first, ProjectSnapshot.of(ProjectRecord.keptInFile(scratch.resolve("project-control.json"), null)).toString());
    }

    @Test
    @DisplayName("building a snapshot changes nothing in the record or its file")
    void theRecordIsUnchangedAfterASnapshot() throws IOException {
        ProjectRecord record = scenario();
        Path file = scratch.resolve("project-control.json");
        String before = Files.readString(file);
        int history = record.history().size();
        long modified = Files.getLastModifiedTime(file).toMillis();
        record.onChanged(() -> {
            throw new AssertionError("a snapshot must not change the record");
        });

        ProjectSnapshot.of(record);

        assertEquals(before, Files.readString(file));
        assertEquals(modified, Files.getLastModifiedTime(file).toMillis());
        assertEquals(history, record.history().size());
    }

    /** A kept record with one sprint "29a" whose stages are given as id and whether the plan advises a release; nothing is chosen. */
    private ProjectRecord recordWithStages(Object... idAndAdvice) {
        ProjectRecord record = ProjectRecord.keptInFile(scratch.resolve("project-control.json"), null);
        Sprint sprint = record.addSprint("29a");
        String previous = "";
        for (int at = 0; at < idAndAdvice.length; at += 2) {
            String id = (String) idAndAdvice[at];
            sprint.addStage(id, previous, "Stage " + id, "from the plan", "", (Boolean) idAndAdvice[at + 1], "");
            previous = id;
        }
        return record;
    }

    @Test
    @DisplayName("a sprint with one release stage and no order: releaseWordBindsTo is the sprint and the stage of that stage")
    void theReleaseWordBindsToTheOneReleaseStage() {
        JsonNode bound = ProjectSnapshot.of(recordWithStages("1", false, "2", true)).path("releaseWordBindsTo");

        assertEquals("29a", bound.path("sprint").asText());
        assertEquals("2", bound.path("stage").asText());
    }

    @Test
    @DisplayName("a sprint with two release stages and no order: the word binds to the first in order, not the second")
    void theReleaseWordBindsToTheFirstReleaseStage() {
        JsonNode snapshot = ProjectSnapshot.of(scenario());

        assertEquals(List.of("waiting", "ready"), snapshot.path("releases").findValuesAsText("state"));
        assertEquals("28j", snapshot.path("releaseWordBindsTo").path("sprint").asText());
        assertEquals("2", snapshot.path("releaseWordBindsTo").path("stage").asText());
    }

    @Test
    @DisplayName("after the order for the first release stage the word binds to the second release stage")
    void theReleaseWordMovesOnAfterAnOrder() {
        ProjectRecord record = scenario();
        assertTrue(record.openReleaseOrder(Channel.HOST, "", org.jawata.mcp.learn.ReleaseOrder.How.TYPED_WORD, java.time.Instant.now()).applied());

        JsonNode bound = ProjectSnapshot.of(record).path("releaseWordBindsTo");

        assertEquals("28j", bound.path("sprint").asText());
        assertEquals("3", bound.path("stage").asText());
    }

    @Test
    @DisplayName("a record with no release stage anywhere writes releaseWordBindsTo as a present json null")
    void noReleaseStageGivesAPresentNull() {
        JsonNode empty = ProjectSnapshot.of(ProjectRecord.inMemory());
        JsonNode noRelease = ProjectSnapshot.of(recordWithStages("1", false, "2", false));

        assertTrue(empty.has("releaseWordBindsTo") && empty.path("releaseWordBindsTo").isNull());
        assertTrue(noRelease.has("releaseWordBindsTo") && noRelease.path("releaseWordBindsTo").isNull());
    }

    @Test
    @DisplayName("format is 2 and the keys the page reads before it are all still there")
    void theFormatAndTheEarlierKeysStay() {
        JsonNode snapshot = ProjectSnapshot.of(scenario());

        assertEquals(2, snapshot.path("format").asInt());
        for (String key : List.of("sprints", "releases", "waitingForYou", "closed", "notInTheRecordYet", "run", "pushState")) {
            assertTrue(snapshot.has(key), "the key " + key + " is missing");
        }
    }
}
