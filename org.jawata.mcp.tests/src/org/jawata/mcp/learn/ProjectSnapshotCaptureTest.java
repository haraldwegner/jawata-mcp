package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.jawata.mcp.step.GateOutcome;
import org.jawata.mcp.step.PlanId;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.json.JsonMapper;

/**
 * Sprint 28i, step 1.4c-3: records the project snapshots of scenarios built with the real record and its own commands, so the page of the
 * project control in jawata-chat can be tested against real engine output (the fixtures are cut from real traffic, not written by hand).
 * The fixtures are held in this repository, in org.jawata.mcp.tests/test-resources/project-snapshot-fixtures; by default what the record
 * produces is compared with them, and a fixture file missing there is a failure; the property jawata.capture.fixtures names another folder
 * to write into, and the files are written only when the property
 * jawata.capture.regenerate is true. Each file is pretty, key-sorted JSON; the values that change from run to run (plan ids, the instants of
 * the commands, the hashes of the saved file, the temporary plans folder) are replaced by fixed text, so two runs write the same bytes.
 */
class ProjectSnapshotCaptureTest {

    private static final String[] FILES = {"empty.json", "stages-28h-bugfixes.json", "marked-two.json", "marked-three.json", "release-waiting.json", "single-paused.json", "import-found.json", "deliverables-fixes-additions.json", "closed-startup-missing.json", "findings-ledger.json", "release-states.json", "dogfood-row.json", "cut-again.json", "waiting-sign-off.json", "waiting-approval.json", "waiting-showstopper.json", "checkpoint-summary.json", "findings.json"};

    /** The phases, deliverables and not-placed headings of the found sprint 28k in import-found.json. */
    private static final List<ProjectRecord.FoundPhase> FOUND_PHASES = List.of(new ProjectRecord.FoundPhase("2e", "plans/2e-plan.md"),
        new ProjectRecord.FoundPhase("2f", "plans/2f-plan.md"));
    private static final List<String> FOUND_DELIVERABLES = List.of("A. One", "B. Two");
    private static final List<String> FOUND_UNPLACED = List.of("Traceability", "6. Phase 2 — x — container, children placed");

    private static final ObjectMapper JSON = JsonMapper.builder().enable(SerializationFeature.INDENT_OUTPUT)
        .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS).build();

    @TempDir
    Path scratch;

    /** The scenarios built under {@code folder}, each as the text of its file, by file name. */
    private static Map<String, String> built(Path folder) throws Exception {
        Map<String, String> texts = new java.util.LinkedHashMap<>();
        texts.put("empty.json", fileText(placed(folder, "empty"), folder));
        texts.put("stages-28h-bugfixes.json", fileText(bugfixesRecord(folder), folder));
        ProjectRecord marking = sprintOfFiveStages(placed(folder, "marked"));
        hisCommand(marking, "mark", "28j", "1");
        hisCommand(marking, "mark", "28j", "4");
        texts.put("marked-two.json", fileText(marking, folder));
        hisCommand(marking, "mark", "28j", "3");
        texts.put("marked-three.json", fileText(marking, folder));
        texts.put("release-waiting.json", fileText(releaseRecord(folder), folder));
        // 28i 1.9 I8a: the run of the marked stages, started by his run command in the chat chat-1, then paused, in Single. The record keeps only
        // his command (the run command in its history); the run and its pause are the Run's, and the mode is the chat's, so the run block is handed in.
        ProjectRecord started = sprintOfFiveStages(placed(folder, "single-paused"));
        hisCommand(started, "mark", "28j", "1");
        hisCommand(started, "mark", "28j", "4");
        assertTrue(started.run(org.jawata.mcp.agent.Channel.HOST).applied(), "his run command was refused");
        Run run = new Run();
        run.pause();
        texts.put("single-paused.json", fileText(started, folder, new ProjectSnapshot.RunBlock("chat-1", run.paused(), "single")));
        ProjectRecord found = placed(folder, "import-found");
        found.found("28k", ProjectRecord.Documents.none(),
            List.of(new ProjectRecord.FoundStage("W1", "", "title W1", "found", "", false, "", List.of(), "2e"),
                new ProjectRecord.FoundStage("W2", "", "title W2", "found", "", false, "", List.of(), "2f")),
            List.of(), List.of(), List.of("odd.txt"), FOUND_PHASES, FOUND_DELIVERABLES, FOUND_UNPLACED);
        texts.put("import-found.json", fileText(found, folder));
        // R1.2 round 2: two deliverables with bars that differ, a fix, and three raw additions after the spec's sign-off day (2026-12-10).
        ProjectRecord additions = placed(folder, "deliverables-fixes-additions");
        Path additionsDir = folder.resolve("deliverables-fixes-additions");
        Path raw = Files.writeString(additionsDir.resolve("raw-28m.md"), "# Raw 28m\n## Appendix B\n### 2026-12-09, before the sign-off day\n### 2026-12-11, a\n### 2026-12-12, b\n### 2026-12-13, c\n### 2026-12-10, on the sign-off day\n");
        Path spec = Files.writeString(additionsDir.resolve("spec-28m.md"), "# Spec 28m\nStatus: signed 2026-12-10\n");
        ProjectRecord.Documents documents28m = new ProjectRecord.Documents(raw.toString(), "", spec.toString(), "", "");
        additions.found("28m", documents28m,
            List.of(new ProjectRecord.FoundStage("1", "", "stage one", "from the plan", "", false, "", List.of(), ""),
                new ProjectRecord.FoundStage("2", "", "stage two", "from the plan", "", false, "", List.of(), ""),
                new ProjectRecord.FoundStage("3", "", "stage three", "from the plan", "", false, "", List.of(), ""),
                new ProjectRecord.FoundStage("4", "", "stage four", "from the plan", "", false, "", List.of(), "")),
            List.of(), List.of(), List.of(), List.of(), List.of("alpha", "beta"), List.of());
        ProjectRecord.Sprint sprint28m = additions.sprint("28m").get();
        sprint28m.restoreStanding(ProjectRecord.Sprint.Standing.OPEN, documents28m, "");
        sprint28m.setDocumentStep(ProjectRecord.DocumentStep.SPEC, "", ProjectRecord.DocumentStepState.NOT_STARTED);
        sprint28m.placeStage("1", null, "alpha", null);
        sprint28m.placeStage("2", null, "alpha", null);
        sprint28m.placeStage("3", null, "beta", null);
        sprint28m.placeStage("4", null, "", true);
        additions.attach(entered(additions, "alpha one", 4, 4), "28m", "1");
        additions.attach(entered(additions, "alpha two", 4, 1), "28m", "2");
        additions.attach(entered(additions, "beta one", 6, 2), "28m", "3");
        additions.attach(entered(additions, "fix one", 4, 3), "28m", "4");
        texts.put("deliverables-fixes-additions.json", fileText(additions, folder));
        // R1.2 round 2: a closed sprint 28c, a sprint 28n cut from a start-up document whose spec is missing and whose plan is on disk, with a release row.
        ProjectRecord closed = placed(folder, "closed-startup-missing");
        Path closedDir = folder.resolve("closed-startup-missing");
        Path plans = closedDir.resolve("plans");
        Path planDoc = Files.writeString(closedDir.resolve("plan-28n.md"), "# Plan 28n\n");
        ProjectRecord.Sprint closed28c = closed.addSprint("28c");
        closed28c.addStage("1", "", "stage one", "from the plan", "", false, "");
        closed.attach(entered(closed, "closed one", 2, 2), "28c", "1");
        hisCommand(closed, "close_sprint", "28c", "1");
        ProjectRecord.Sprint cut = closed.addSprint("28n", plans, "/plans/startup-28n.md");
        cut.restoreStanding(cut.standing(), new ProjectRecord.Documents("", "", closedDir.resolve("missing-spec.md").toString(), planDoc.toString(), ""), "/plans/startup-28n.md");
        cut.setDocumentStep(ProjectRecord.DocumentStep.SPEC, closedDir.resolve("missing-spec.md").toString(), ProjectRecord.DocumentStepState.NOT_STARTED);
        cut.setDocumentStep(ProjectRecord.DocumentStep.PLAN, planDoc.toString(), ProjectRecord.DocumentStepState.NOT_STARTED);
        cut.addStage("1", "", "stage one", "from the plan", "", true, "the person releases it");
        closed.attach(entered(closed, "release one", 2, 2), "28n", "1");
        texts.put("closed-startup-missing.json", fileText(closed, folder));
        // R1.2 round 3: sprint 28s with a findings ledger of six rows beside its spec: four homed in stage 1, two in stage 2, none in stage 3.
        ProjectRecord ledgerRecord = placed(folder, "findings-ledger");
        Path ledgerDir = folder.resolve("findings-ledger");
        Path ledgerSpec = Files.writeString(ledgerDir.resolve("spec-28s.md"), "# Spec 28s\nStatus: signed 2026-12-10\n");
        ProjectRecord.Sprint sprint28s = ledgerRecord.addSprint("28s");
        sprint28s.setDocumentStep(ProjectRecord.DocumentStep.SPEC, ledgerSpec.toString(), ProjectRecord.DocumentStepState.NOT_STARTED);
        sprint28s.addStage("1", "", "The first stage", "from the plan", "", false, "");
        sprint28s.addStage("2", "", "The second stage", "from the plan", "", false, "");
        sprint28s.addStage("3", "", "The third stage", "from the plan", "", false, "");
        Files.writeString(ledgerDir.resolve("findings-28s.tsv"), "# findings of sprint 28s\nid\traised_at\tsource\tstate\treason\tclosed_by_test\thome\tfinding\n"
            + "F1\t2026-12-11\tround\topen\t\t\t1\tone\n" + "F2\t2026-12-11\tround\topen\t\t\t1\ttwo\n" + "F3\t2026-12-11\tround\topen\t\t\t1\tthree\n"
            + "F4\t2026-12-11\tround\topen\t\t\t28s stage 1\tfour\n" + "F5\t2026-12-11\tround\topen\t\t\t2\tfive\n" + "F6\t2026-12-11\tround\topen\t\t\t2\tsix\n");
        texts.put("findings-ledger.json", fileText(ledgerRecord, folder));
        // R1.2-3 round 3, task B: 28t released (its release stage closed and published), 28v after 2a (its release stage not closed), 28u waits
        // for you (its release stage closed, not published). A release order publishes the first unpublished release stage, so 28t comes first;
        // 28t's release order is USED (published), so 28t reads released; 28v has no order and reads after 2a.
        ProjectRecord states = placed(folder, "release-states");
        ProjectRecord.Sprint sprint28t = states.addSprint("28t");
        sprint28t.addStage("2a", "", "title of 2a", "from the plan", "", true, "");
        states.attach(entered(states, "work of 28t", 1, 1), "28t", "2a");
        states.restoreGivenOrders(java.util.List.of(new org.jawata.mcp.learn.ReleaseOrder("28t", "2a", "",
            java.time.Instant.parse("2026-12-24T10:00:00Z"), org.jawata.mcp.learn.ReleaseOrder.How.TYPED_WORD,
            org.jawata.mcp.learn.ReleaseOrder.State.USED)));
        ProjectRecord.Sprint sprint28v = states.addSprint("28v");
        sprint28v.addStage("2a", "", "title of 2a", "from the plan", "", true, "");
        states.attach(entered(states, "work of 28v", 1, 0), "28v", "2a");
        ProjectRecord.Sprint sprint28u = states.addSprint("28u");
        sprint28u.addStage("2a", "", "title of 2a", "from the plan", "", true, "");
        states.attach(entered(states, "work of 28u", 1, 1), "28u", "2a");
        texts.put("release-states.json", fileText(states, folder));
        // R1.2-3 round 4, mock-up v2 M17: sprint 28w with one deliverable, Dogfood, whose bar reads 5 of 14 passed on stage 1.
        ProjectRecord dogfood = placed(folder, "dogfood-row");
        ProjectRecord.Sprint sprint28w = dogfood.addSprint("28w");
        sprint28w.holdDeliverables(List.of("Dogfood"));
        sprint28w.addStage("1", "", "Phase 4: real use on each machine", "from the plan", "", false, "");
        sprint28w.placeStage("1", null, "Dogfood", null);
        dogfood.attach(entered(dogfood, "dogfood run", 14, 5), "28w", "1");
        texts.put("dogfood-row.json", fileText(dogfood, folder));
        // Round 5 (R1.2-3): sprints 28p and 28q both cut from one start-up document, no order given: the state shows the cut-again words.
        ProjectRecord cutAgain = placed(folder, "cut-again");
        Path cutDir = folder.resolve("cut-again");
        cutAgain.addSprint("28p", cutDir.resolve("plans"), "/plans/startup-28p.md");
        cutAgain.addSprint("28q", cutDir.resolve("plans"), "/plans/startup-28p.md");
        texts.put("cut-again.json", fileText(cutAgain, folder));
        // 28i R1.2 round 7, F5 and F6: the states of mock-up v2 frame 5 (his decisions, his sign-off, his approval, a showstopper) and a checkpoint summary.
        texts.put("waiting-sign-off.json", fileText(waitingSignOffRecord(folder), folder));
        texts.put("waiting-approval.json", fileText(waitingApprovalRecord(folder), folder));
        texts.put("waiting-showstopper.json", fileText(waitingShowstopperRecord(folder), folder));
        texts.put("checkpoint-summary.json", fileText(checkpointSummaryRecord(folder), folder));
        texts.put("findings.json", fileText(findingsRecord(folder), folder));
        return texts;
    }

    /** Gives the sprint the document step with a document of its own in {@code home}, written with a heading, in the given state. */
    private static void documented(ProjectRecord.Sprint sprint, Path home, ProjectRecord.DocumentStep step, ProjectRecord.DocumentStepState state) throws Exception {
        String name = step.name().toLowerCase() + "-" + sprint.name() + ".md";
        sprint.setDocumentStep(step, Files.writeString(home.resolve(name), "# " + step + " " + sprint.name() + "\n").toString(), state);
    }

    /** 28i F5, mock-up v2 frame 5: sprint 28i back at its brainstorm (a decisions row) and sprint 28j whose spec waits for his sign-off (a signOff row). */
    private static ProjectRecord waitingSignOffRecord(Path folder) throws Exception {
        ProjectRecord record = placed(folder, "waiting-sign-off");
        Path home = folder.resolve("waiting-sign-off");
        record.addSprint("28i");
        ProjectRecord.Sprint sprint28j = record.addSprint("28j");
        documented(sprint28j, home, ProjectRecord.DocumentStep.BRAINSTORM, ProjectRecord.DocumentStepState.DONE);
        // The sign-off waits for him only while the SPEC step is in progress (a written spec, not stored DONE), and then the first step that is not DONE is the
        // spec itself, so the sprint's phrase reads "writing its spec"; "spec not signed off" needs the spec stored DONE, and then no signOff row is drawn.
        documented(sprint28j, home, ProjectRecord.DocumentStep.SPEC, ProjectRecord.DocumentStepState.NOT_STARTED);
        AuditFixtures.signOffRawSpec(sprint28j);
        return record;
    }

    /** 28i F5: sprint 28k whose plan waits for his approval and, in it, phase 2f whose own plan waits for his approval (two approvePlan rows). */
    private static ProjectRecord waitingApprovalRecord(Path folder) throws Exception {
        ProjectRecord record = placed(folder, "waiting-approval");
        Path home = folder.resolve("waiting-approval");
        ProjectRecord.Sprint sprint = record.addSprint("28k");
        documented(sprint, home, ProjectRecord.DocumentStep.BRAINSTORM, ProjectRecord.DocumentStepState.DONE);
        documented(sprint, home, ProjectRecord.DocumentStep.SPEC, ProjectRecord.DocumentStepState.DONE);
        documented(sprint, home, ProjectRecord.DocumentStep.PLAN, ProjectRecord.DocumentStepState.NOT_STARTED);
        AuditFixtures.signOffSpecPlan(sprint);
        Path phasePlan = Files.writeString(home.resolve("plan-2f.md"), "# Plan of phase 2f\n");
        sprint.addPhase("2f", phasePlan.toString());
        AuditFixtures.record(sprint, Audit.Gate.SPEC_PLAN, "phase:2f", Audit.Verdict.SIGN_OFF, AuditFixtures.shaOf(phasePlan.toString()), new Audit.Hired("fixture"));
        return record;
    }

    /** Refuses the gate twice and raises a showstopper on it with an ORDER choice and an OVERRIDE choice; the raise must be applied. */
    private static void raised(ProjectRecord record, ProjectRecord.Sprint sprint, String gate, String checkpoint, String requirement, Path watch) {
        ShowstopperFixtures.refused(sprint, Audit.Gate.valueOf(gate), checkpoint, 2);
        List<ProjectRecord.ChoiceAsked> choices = List.of(new ProjectRecord.ChoiceAsked("Fix it", "the pm orders the fix", "ORDER"),
            new ProjectRecord.ChoiceAsked("Go on", "override the step", "OVERRIDE"));
        assertTrue(record.raiseShowstopper(org.jawata.mcp.agent.Channel.BRAIN,
            new ProjectRecord.ShowstopperRequest(sprint.name(), gate, checkpoint, "", requirement, watch.toString(), false, choices)).applied(), "the showstopper of " + gate + " was refused");
    }

    /** 28i F5: sprint 28p with two open showstoppers, one at its spec step and one at its checkpoint C1. */
    private static ProjectRecord waitingShowstopperRecord(Path folder) throws Exception {
        ProjectRecord record = placed(folder, "waiting-showstopper");
        Path home = folder.resolve("waiting-showstopper");
        ProjectRecord.Sprint sprint = record.addSprint("28p");
        documented(sprint, home, ProjectRecord.DocumentStep.BRAINSTORM, ProjectRecord.DocumentStepState.DONE);
        documented(sprint, home, ProjectRecord.DocumentStep.SPEC, ProjectRecord.DocumentStepState.NOT_STARTED);
        documented(sprint, home, ProjectRecord.DocumentStep.PLAN, ProjectRecord.DocumentStepState.NOT_STARTED);
        sprint.addStage("S1", "", "first", "from the plan", "C1", true, "advised");
        sprint.addStage("S2", "S1", "second", "from the plan", "C2", false, "");
        hisCommand(record, "mark", "28p", "S1");
        Path watch = Files.writeString(home.resolve("watch.txt"), "the lines the rounds changed");
        raised(record, sprint, "RAW_SPEC", "", "decide whether the spec goes on", watch);
        raised(record, sprint, "CHECKPOINT", "C1", "decide the checkpoint", watch);
        return record;
    }

    /** 28i F6: sprint 28f whose stage S1 is closed on checkpoint C1b2 with its summary file in 28f-evidence beside the spec, and whose stage S2 has no checkpoint. */
    private static ProjectRecord checkpointSummaryRecord(Path folder) throws Exception {
        ProjectRecord record = placed(folder, "checkpoint-summary");
        Path plans = folder.resolve("checkpoint-summary").resolve("plans");
        ProjectRecord.Sprint sprint = record.addSprint("28f");
        documented(sprint, plans, ProjectRecord.DocumentStep.SPEC, ProjectRecord.DocumentStepState.NOT_STARTED);
        Files.writeString(Files.createDirectories(plans.resolve("28f-evidence")).resolve("c1b2-checkpoint-summary.md"), "# Summary of C1b2\n");
        sprint.addStage("S1", "", "the first stage", "from the plan", "C1b2", false, "");
        record.attach(entered(record, "work of S1", 1, 1), "28f", "S1");
        AuditFixtures.signOffCheckpoint(sprint, "C1b2");
        assertTrue(record.stageClosed("28f", "S1"), "the stage S1 is closed");
        sprint.addStage("S2", "", "the second stage", "from the plan", "", false, "");
        record.attach(entered(record, "work of S2", 2, 1), "28f", "S2");
        return record;
    }

    /**
     * 28i S2 2.2: sprint 28j with one stage that holds three findings entered through the record: f1 stays OPEN, f2 is BUILT on a check the
     * engine saw pass (it waits for him to see it live) and f3 is BUILT and then SEEN_LIVE on his word.
     */
    private static ProjectRecord findingsRecord(Path folder) throws Exception {
        ProjectRecord record = placed(folder, "findings");
        ProjectRecord.Sprint sprint = record.addSprint("28j");
        sprint.addStage("1", "", "The button works", "from the plan", "", false, "");
        for (String text : new String[] {"the button does nothing", "the label is wrong", "the page is slow"}) {
            assertTrue(record.enterFinding(org.jawata.mcp.agent.Channel.BRAIN, "28j", "1", "tester", "audit", text).applied(), text);
        }
        GateOutcome check = new GateOutcome("compile_workspace", JSON.createObjectNode(), 0, true);
        assertTrue(record.findingBuilt("28j", "f2", check).applied(), "f2 was not built");
        assertTrue(record.findingBuilt("28j", "f3", check).applied(), "f3 was not built");
        assertTrue(record.findingSeenLive(org.jawata.mcp.agent.Channel.HOST, "28j", "f3", "I saw it work").applied(), "f3 was not seen live");
        return record;
    }

    /** Sprint 28j of five stages, none marked: the one record the two marked snapshots are taken from, one after the other. */
    private static ProjectRecord sprintOfFiveStages(ProjectRecord record) {
        ProjectRecord.Sprint sprint = record.addSprint("28j");
        sprint.addStage("1", "", "The record of the stages", "from the plan", "", false, "");
        sprint.addStage("2", "", "The page shows the bar", "his words: \"I see how far each stage is\"", "", false, "");
        sprint.addStage("3", "", "The mark of a stage", "from the plan", "checkpoint 1", true, "the person marks stages on the page");
        sprint.addStage("4", "", "The to-do list of the sprint", "finding 28j-007", "", false, "");
        sprint.addStage("5", "", "The release of the sprint", "from the plan", "checkpoint 2", true, "the person releases it");
        record.attach(entered(record, "the record of the stages", 4, 4), "28j", "1");
        record.attach(entered(record, "the page shows the bar", 6, 2), "28j", "2");
        return record;
    }

    /**
     * Sprint 28j where stage 1 carries his release choice yes, all its checks passed and no order yet (the row reads ready and waits for
     * him), stage 2 has the plan's advice yes but a check left (the row reads waiting) and stage 3 gets no release.
     */
    private static ProjectRecord releaseRecord(Path folder) throws Exception {
        ProjectRecord record = placed(folder, "release-waiting");
        ProjectRecord.Sprint sprint = record.addSprint("28j");
        sprint.addStage("1", "", "The release of the page", "from the plan", "", true, "the person sees the page");
        sprint.addStage("2", "", "The bar of the page", "from the plan", "", true, "the person sees the bar");
        sprint.addStage("3", "", "The notes of the page", "finding 28j-012", "", false, "");
        record.attach(entered(record, "the release of the page", 3, 3), "28j", "1");
        record.attach(entered(record, "the bar of the page", 4, 1), "28j", "2");
        hisCommand(record, "release_yes", "28j", "1");
        return record;
    }

    /** One plan of {@code steps} checked steps entered into the record's ledger, with the first {@code passed} of them passed. */
    private static PlanId entered(ProjectRecord record, String name, int steps, int passed) {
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

    /** One command of his, as the page sends it, applied through the record on his channel. */
    private static void hisCommand(ProjectRecord record, String name, String sprint, String stage) {
        com.fasterxml.jackson.databind.node.ObjectNode arguments = JSON.createObjectNode().put("sprint", sprint).put("stage", stage);
        assertTrue(record.command(org.jawata.mcp.agent.Channel.HOST, name, arguments).path("ok").asBoolean(), name + " " + stage + " was refused");
    }

    /**
     * The sprint 28h-bugfixes as it stands for "as read in" until the import of the plan exists (Stage 2): the fourteen stage ids entered
     * through addStage with their origins, checkpoints and the plan's advice about a release, some with plans and passed checks, one marked.
     */
    private static ProjectRecord bugfixesRecord(Path folder) throws Exception {
        ProjectRecord record = placed(folder, "stages-28h-bugfixes");
        ProjectRecord.Sprint sprint = record.addSprint("28h-bugfixes");
        String[][] stages = {
            {"1", "Hires report back to their lead", "from the plan", "", ""},
            {"1a", "The card names the hire that works", "his words: \"the card must say who is working\"", "", ""},
            {"1b", "A stopped hire leaves no card behind", "finding 28hb-041", "checkpoint 1", ""},
            {"2a", "Stop ends the hire and its tree", "from the plan", "", "the person sees the stop at once"},
            {"2a_2", "Stop answers each stopped agent by name", "finding 28hb-058", "", ""},
            {"2b", "The principal chooses its brain", "his words: \"I choose who answers me\"", "", "the person sees the choice"},
            {"2b_0", "The choice survives a restart", "finding 28hb-072", "", ""},
            {"2b_1", "The choice shows in the list of brains", "from the plan", "", ""},
            {"2b_2", "A brain that is gone is named", "finding 28hb-079", "checkpoint 2", ""},
            {"2c", "The models of a brain are listed", "from the plan", "", ""},
            {"2d", "A model pick is held to the seat's rule", "finding 28hb-091", "", ""},
            {"2e", "The consult panel keeps its own rule", "from the plan", "checkpoint 3", ""},
            {"3", "The record of the project", "his words: \"one place where I see the whole sprint\"", "", "the person sees the page"},
            {"4", "The release of the sprint", "from the plan", "checkpoint 4", "the person releases it"}};
        for (String[] stage : stages) {
            assertTrue(sprint.addStage(stage[0], "", stage[1], stage[2], stage[3], !stage[4].isEmpty(), stage[4]), "stage " + stage[0] + " was not added");
        }
        record.attach(entered(record, "hires report back", 3, 3), "28h-bugfixes", "1");
        record.attach(entered(record, "the card names the hire", 4, 2), "28h-bugfixes", "1a");
        record.attach(entered(record, "stop ends the tree", 5, 5), "28h-bugfixes", "2a");
        record.attach(entered(record, "the choice survives", 5, 3), "28h-bugfixes", "2b_0");
        record.attach(entered(record, "a brain that is gone", 2, 0), "28h-bugfixes", "2b_2");
        hisCommand(record, "mark", "28h-bugfixes", "2b");
        return record;
    }

    /** A record kept in a plans folder of its own under {@code folder}, as the engine places one. */
    private static ProjectRecord placed(Path folder, String scenario) throws Exception {
        Path plans = Files.createDirectories(folder.resolve(scenario).resolve("plans"));
        return ProjectRecord.placed(folder.resolve(scenario).resolve("engine"), plans.toString());
    }

    /** The text of a fixture file: the record's snapshot, its volatile values fixed, written pretty with the keys of every object sorted. */
    private static String fileText(ProjectRecord record, Path folder) throws Exception {
        return fileText(record, folder, new ProjectSnapshot.RunBlock(null, false, "team"));
    }

    /** The same, with the given run block in the snapshot's {@code run}. */
    private static String fileText(ProjectRecord record, Path folder, ProjectSnapshot.RunBlock run) throws Exception {
        com.fasterxml.jackson.databind.node.ObjectNode snapshot = ProjectSnapshot.of(record, run);
        fixVolatile(snapshot, folder.toString(), new java.util.HashMap<>(), new int[1]);
        com.fasterxml.jackson.core.util.DefaultIndenter indent = new com.fasterxml.jackson.core.util.DefaultIndenter("  ", "\n");
        com.fasterxml.jackson.core.util.DefaultPrettyPrinter printer = new com.fasterxml.jackson.core.util.DefaultPrettyPrinter()
            .withObjectIndenter(indent).withArrayIndenter(indent);
        return JSON.writer(printer).writeValueAsString(JSON.convertValue(snapshot, Object.class)) + "\n";
    }

    /**
     * Replaces what changes from run to run by fixed text: the temporary folder by a fixed one, each plan id by its number in order of
     * appearance, the instant of each command by a fixed instant and the hash of the saved file by a fixed hash of the command's number.
     */
    private static void fixVolatile(JsonNode node, String folder, Map<String, String> planIds, int[] commands) throws Exception {
        if (node.isObject()) {
            com.fasterxml.jackson.databind.node.ObjectNode object = (com.fasterxml.jackson.databind.node.ObjectNode) node;
            List<String> names = new ArrayList<>();
            object.fieldNames().forEachRemaining(names::add);
            for (String name : names) {
                JsonNode value = object.get(name);
                if (!value.isTextual()) {
                    fixVolatile(value, folder, planIds, commands);
                } else if ("at".equals(name)) {
                    object.put(name, String.format("2026-12-11T09:%02d:00Z", ++commands[0]));
                } else if ("changedAt".equals(name)) {
                    // G6: the instant the sprint's total last changed is the record's own clock, so it is fixed like the instant of a command
                    object.put(name, "2026-12-11T09:30:00Z");
                } else if ("enteredAt".equals(name)) {
                    // 28i S2 2.2: the instant a finding was entered is the record's own clock, so it is fixed like the instant of a command
                    object.put(name, "2026-12-11T09:30:00Z");
                } else if ("hash".equals(name)) {
                    object.put(name, HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                        .digest(("fixture command " + commands[0]).getBytes(StandardCharsets.UTF_8))));
                } else {
                    String text = replaceRoot(value.asText(), folder)
                        .replaceAll("(added|taken away) on \\d{4}-\\d{2}-\\d{2}", "$1 on 2026-12-11");
                    object.put(name, java.util.regex.Pattern.compile("plan-[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}").matcher(text)
                        .replaceAll(found -> planIds.computeIfAbsent(found.group(), id -> String.format("plan-fixture-%02d", planIds.size() + 1))));
                }
            }
        } else {
            for (JsonNode child : node) {
                fixVolatile(child, folder, planIds, commands);
            }
        }
    }

    /** Replaces the root in each form a record may write it: as given, with forward slashes, and with backslashes, longest form first. */
    private static String replaceRoot(String text, String folder) {
        List<String> forms = new ArrayList<>(List.of(folder, folder.replace('\\', '/'), folder.replace('/', '\\')));
        java.nio.file.Path root = java.nio.file.Paths.get(folder);
        if (java.nio.file.Files.exists(root)) {
            try {
                String real = root.toRealPath().toString();
                forms.add(real);
                forms.add(real.replace('/', '\\'));
                // the engine's one path form (CallPlaces.comparable) is the resolved root with forward slashes: C:/Users/runneradmin/... on
                // Windows, /private/var/.../C:/Users/... for the backslash-named root on macOS
                forms.add(real.replace('\\', '/'));
            } catch (java.io.IOException unreachable) {
                // the given forms stand alone
            }
        }
        forms.sort((a, b) -> b.length() - a.length());
        String out = text;
        for (String form : forms) {
            out = out.replace(form, "/home/me/fixture");
        }
        return posixTails(out);
    }

    /** The held fixtures are one POSIX text: a path tail right after the replaced root, written with backslashes on Windows, gets slashes. */
    private static String posixTails(String text) {
        Matcher tails = Pattern.compile(Pattern.quote("/home/me/fixture") + "(?:[/\\\\][A-Za-z0-9._~-]+)+").matcher(text);
        StringBuilder out = new StringBuilder();
        while (tails.find()) {
            tails.appendReplacement(out, Matcher.quoteReplacement(tails.group().replace('\\', '/')));
        }
        tails.appendTail(out);
        return out.toString();
    }

    private static final String WINDOWS_ROOT = "C:\\Users\\RUNNER~1\\AppData\\Local\\Temp\\fix8";

    @Test
    @DisplayName("replaceRoot gives a backslash root with a backslash tail the POSIX fixture text")
    void replaceRootTurnsABackslashTailIntoSlashes() {
        assertEquals("/home/me/fixture/empty/plans", replaceRoot(WINDOWS_ROOT + "\\empty\\plans", WINDOWS_ROOT));
    }

    @Test
    @DisplayName("replaceRoot turns a long backslash tail with a file name into slashes")
    void replaceRootTurnsALongBackslashTailIntoSlashes() {
        assertEquals("/home/me/fixture/checkpoint-summary/plans/28f-evidence/c1b2-checkpoint-summary.md",
                replaceRoot(WINDOWS_ROOT + "\\checkpoint-summary\\plans\\28f-evidence\\c1b2-checkpoint-summary.md", WINDOWS_ROOT));
    }

    @Test
    @DisplayName("replaceRoot changes only the tail right after the root inside a sentence")
    void replaceRootChangesOnlyTheTailInASentence() {
        assertEquals("order: refresh /home/me/fixture/empty/plans now, keep a\\b as it is",
                replaceRoot("order: refresh " + WINDOWS_ROOT + "\\empty\\plans now, keep a\\b as it is", WINDOWS_ROOT));
    }

    @Test
    @DisplayName("replaceRoot takes a root reached through a link to its real path, as the record writes it")
    void replaceRootTakesALinkedRootToItsRealPath() throws java.io.IOException {
        java.nio.file.Path base = java.nio.file.Files.createTempDirectory("fix-windows-4-n");
        java.nio.file.Path target = java.nio.file.Files.createDirectories(base.resolve("real"));
        java.nio.file.Path link = base.resolve("link");
        try {
            java.nio.file.Files.createSymbolicLink(link, target);
        } catch (UnsupportedOperationException | java.io.IOException refused) {
            link = target;
        }
        String realText = target.toRealPath().toString() + "/closed-startup-missing/plans/28n";
        assertEquals("/home/me/fixture/closed-startup-missing/plans/28n", replaceRoot(realText, link.toString()));
        assertEquals("/home/me/fixture/closed-startup-missing/plans/28n",
                replaceRoot(link.toString() + "/closed-startup-missing/plans/28n", link.toString()));
    }

    @Test
    @DisplayName("replaceRoot still works for a root that does not exist")
    void replaceRootAcceptsAMissingRoot() {
        assertEquals("/home/me/fixture/empty/plans",
                replaceRoot("/nonexistent-fix-windows-4/empty/plans", "/nonexistent-fix-windows-4"));
    }

    @Test
    @DisplayName("replaceRoot leaves a forward-slash root with a forward-slash tail as it was")
    void replaceRootKeepsAForwardSlashForm() {
        assertEquals("/home/me/fixture/empty/plans", replaceRoot("/tmp/jawata-x/fix/empty/plans", "/tmp/jawata-x/fix"));
    }

    private static JsonNode parsed(Map<String, String> texts, String file) throws Exception {
        String text = texts.get(file);
        assertNotNull(text, "no scenario was built for " + file);
        return JSON.readTree(text);
    }

    private static List<String> stageIds(JsonNode sprint) {
        List<String> ids = new ArrayList<>();
        sprint.path("stages").forEach(stage -> ids.add(stage.path("id").asText()));
        return ids;
    }

    private static List<String> markedStages(JsonNode snapshot) {
        List<String> ids = new ArrayList<>();
        snapshot.path("sprints").get(0).path("stages").forEach(stage -> {
            if (stage.path("mark").asBoolean()) {
                ids.add(stage.path("id").asText());
            }
        });
        return ids;
    }

    /** The first object of the tree whose keys are not in ascending order, as text, or null when every object's keys are sorted. */
    private static String unsortedObject(JsonNode node) {
        if (node.isObject()) {
            List<String> names = new ArrayList<>();
            node.fieldNames().forEachRemaining(names::add);
            if (!names.equals(names.stream().sorted().toList())) {
                return names.toString();
            }
        }
        for (JsonNode child : node) {
            String found = unsortedObject(child);
            if (found != null) {
                return found;
            }
        }
        return null;
    }

    @Test
    @DisplayName("empty.json: an empty record gives format 2 and no sprints")
    void theEmptyRecordHasNoSprints() throws Exception {
        JsonNode snapshot = parsed(built(scratch), "empty.json");

        assertEquals(2, snapshot.path("format").asInt());
        assertTrue(snapshot.path("sprints").isArray() && snapshot.path("sprints").isEmpty(), snapshot.toString());
    }

    @Test
    @DisplayName("stages-28h-bugfixes.json: the sprint holds the fourteen stages in the entered order, one of them marked, some with plans and passed checks")
    void theBugfixesSprintHasFourteenStagesAndOneMarked() throws Exception {
        JsonNode snapshot = parsed(built(scratch), "stages-28h-bugfixes.json");

        assertEquals(2, snapshot.path("format").asInt());
        JsonNode sprint = snapshot.path("sprints").get(0);
        assertEquals("28h-bugfixes", sprint.path("name").asText());
        assertEquals(List.of("1", "1a", "1b", "2a", "2a_2", "2b", "2b_0", "2b_1", "2b_2", "2c", "2d", "2e", "3", "4"), stageIds(sprint));
        assertEquals(1, markedStages(snapshot).size(), markedStages(snapshot).toString());
        boolean aPlan = false;
        boolean aPassedCheck = false;
        boolean anAdvice = false;
        for (JsonNode stage : sprint.path("stages")) {
            assertTrue(!stage.path("origin").asText().isBlank(), "stage " + stage.path("id").asText() + " has no origin");
            aPlan |= !stage.path("plans").isEmpty();
            aPassedCheck |= stage.path("bar").path("passed").asInt() > 0;
            anAdvice |= stage.path("release").path("advice").asBoolean();
        }
        assertTrue(aPlan && aPassedCheck && anAdvice, "plans " + aPlan + ", passed checks " + aPassedCheck + ", release advice " + anAdvice);
    }

    @Test
    @DisplayName("marked-two.json and marked-three.json: one sequence, two stages marked, then a third joined them")
    void theMarkedSnapshotsAreOneSequence() throws Exception {
        Map<String, String> texts = built(scratch);
        JsonNode two = parsed(texts, "marked-two.json");
        JsonNode three = parsed(texts, "marked-three.json");

        assertEquals(2, two.path("format").asInt());
        assertEquals(2, three.path("format").asInt());
        assertEquals(2, markedStages(two).size(), markedStages(two).toString());
        assertEquals(3, markedStages(three).size(), markedStages(three).toString());
        assertTrue(markedStages(three).containsAll(markedStages(two)), markedStages(two) + " not inside " + markedStages(three));
        assertEquals(stageIds(two.path("sprints").get(0)), stageIds(three.path("sprints").get(0)));
    }

    @Test
    @DisplayName("release-waiting.json: a stage with his release choice yes and all its checks passed, with no order, reads ready and sits under waitingForYou")
    void theReleaseRowWaitsForHim() throws Exception {
        JsonNode snapshot = parsed(built(scratch), "release-waiting.json");

        assertEquals(2, snapshot.path("format").asInt());
        // 28i F5: the sprint has no brainstorm, so waitingForYou also holds its decisions row; the release rows are the ones this test counts
        List<JsonNode> waiting = new ArrayList<>();
        snapshot.path("waitingForYou").forEach(row -> {
            if (row.path("kind").asText().equals("release")) {
                waiting.add(row);
            }
        });
        assertEquals(1, waiting.size(), snapshot.toString());
        assertEquals("ready", waiting.get(0).path("state").asText());
        assertTrue(snapshot.path("releases").toString().contains(waiting.get(0).toString()), snapshot.path("releases").toString());
        JsonNode stage = snapshot.path("sprints").get(0).path("stages").get(0);
        assertEquals(waiting.get(0).path("stage").asText(), stage.path("id").asText());
        assertEquals("yes", stage.path("release").path("choice").asText());
        assertTrue(snapshot.path("releases").size() >= 1 && snapshot.path("history").size() >= 1);
    }

    @Test
    @DisplayName("findings.json: one stage holds three findings, one OPEN, one BUILT and one SEEN_LIVE, with findingsBar done 1 of homed 3, and one waitingForYou row of kind seeLive")
    void theFindingsFixtureHoldsThreeFindings() throws Exception {
        JsonNode snapshot = parsed(built(scratch), "findings.json");

        assertEquals(2, snapshot.path("format").asInt());
        JsonNode stage = snapshot.path("sprints").get(0).path("stages").get(0);
        // the stage's own list is recordFindings; its key findings is R1.2's ledger count and file
        JsonNode findings = stage.path("recordFindings");
        assertEquals(3, findings.size(), stage.toString());
        assertEquals("OPEN", findings.get(0).path("state").asText());
        assertEquals("BUILT", findings.get(1).path("state").asText());
        assertEquals("SEEN_LIVE", findings.get(2).path("state").asText());
        assertEquals(1, stage.path("findingsBar").path("done").asInt());
        assertEquals(3, stage.path("findingsBar").path("homed").asInt());
        // one seeLive row; R1.2 also lists the sprint's brainstorm as a decisions row, which this fixture does not record
        List<JsonNode> seeLive = new ArrayList<>();
        snapshot.path("waitingForYou").forEach(w -> { if ("seeLive".equals(w.path("kind").asText())) { seeLive.add(w); } });
        assertEquals(1, seeLive.size(), snapshot.path("waitingForYou").toString());
        assertEquals(findings.get(1).path("id").asText(), seeLive.get(0).path("finding").asText());
    }

    @Test
    @DisplayName("single-paused.json: a started run, paused, in Single: the run block names the chat, paused true and mode single, and the record shows the run command")
    void aPausedSingleRunShowsInTheRunBlock() throws Exception {
        JsonNode snapshot = parsed(built(scratch), "single-paused.json");

        assertEquals(2, snapshot.path("format").asInt());
        JsonNode run = snapshot.path("run");
        assertEquals("chat-1", run.path("chat").asText(), run.toString());
        assertTrue(run.path("paused").isBoolean() && run.path("paused").asBoolean(), run.toString());
        assertEquals("single", run.path("mode").asText(), run.toString());
        List<String> commands = new ArrayList<>();
        snapshot.path("history").forEach(entry -> commands.add(entry.path("name").asText()));
        assertTrue(commands.contains("run"), "the record shows no started run: " + commands);
        assertTrue(!markedStages(snapshot).isEmpty(), "the run has no marked stage to work: " + markedStages(snapshot));
    }

    @Test
    @DisplayName("a second run writes byte-identical files: the six scenarios built twice in two temporary folders give the same text and the same md5")
    void aSecondRunWritesTheSameBytes() throws Exception {
        Map<String, String> first = built(scratch.resolve("first"));
        Map<String, String> second = built(scratch.resolve("second"));

        for (String file : FILES) {
            assertNotNull(first.get(file), "no scenario was built for " + file);
            byte[] bytes = first.get(file).getBytes(StandardCharsets.UTF_8);
            assertEquals(first.get(file), second.get(file), file + " differs between two runs");
            String md5 = HexFormat.of().formatHex(MessageDigest.getInstance("MD5").digest(bytes));
            assertEquals(md5, HexFormat.of().formatHex(MessageDigest.getInstance("MD5").digest(second.get(file).getBytes(StandardCharsets.UTF_8))));
            System.out.println("md5 " + md5 + " " + bytes.length + " bytes " + file);
        }
    }

    @Test
    @DisplayName("every file parses, holds format 2 and keeps the keys of each object in ascending order, with the volatile values fixed")
    void theFilesAreKeySortedAndFixed() throws Exception {
        Map<String, String> texts = built(scratch);

        for (String file : FILES) {
            JsonNode snapshot = parsed(texts, file);
            assertEquals(2, snapshot.path("format").asInt(), file);
            assertNull(unsortedObject(snapshot), file + " has an object whose keys are not sorted");
            assertTrue(!texts.get(file).contains(scratch.toString()), file + " holds the temporary folder");
            assertTrue(!texts.get(file).matches("(?s).*plan-[0-9a-f]{8}-[0-9a-f]{4}-.*"), file + " holds a plan id of this run");
        }
    }

    @Test
    @DisplayName("the deliverables, fixes and additions state holds two deliverables with bars that differ, a fixes row with a bar, and three additions")
    void theDeliverablesFixesAndAdditionsStateHoldsItsData() throws Exception {
        JsonNode sprint = sprintNamed(parsed(built(scratch), "deliverables-fixes-additions.json"), "28m");

        assertEquals(2, sprint.path("deliverables").size(), "the sprint holds two deliverables");
        // Collect the rows of each kind first, then assert on the collected lists, so that no assertion sits inside an if.
        List<JsonNode> deliverableRows = new ArrayList<>();
        List<JsonNode> fixesRows = new ArrayList<>();
        for (JsonNode row : sprint.path("progress")) {
            String kind = row.path("row").asText();
            if (kind.equals("deliverable")) {
                deliverableRows.add(row);
            }
            if (kind.equals("fixes")) {
                fixesRows.add(row);
            }
        }
        assertEquals(2, deliverableRows.size(), "two deliverable rows");
        for (JsonNode row : deliverableRows) {
            assertTrue(row.path("total").asInt() > 0, "a deliverable row has a total above 0");
            assertTrue(row.path("percent").isNumber(), "a deliverable row has a percent");
        }
        assertTrue(deliverableRows.get(0).path("percent").asInt() != deliverableRows.get(1).path("percent").asInt(),
            "the two deliverable rows have different percents");
        assertEquals(1, fixesRows.size(), "exactly one fixes row");
        assertTrue(fixesRows.get(0).path("total").asInt() > 0, "the fixes row has a total above 0");
        assertTrue(fixesRows.get(0).path("percent").isNumber(), "the fixes row has a percent");
        assertEquals(3, sprint.path("additions").asInt(), "three additions");
    }

    @Test
    @DisplayName("the dogfood row state holds sprint 28w with one deliverable named Dogfood, whose deliverable row has a bar of 5 of 14 passed on stage 1")
    void theDogfoodRowStateHoldsItsData() throws Exception {
        JsonNode sprint = sprintNamed(parsed(built(scratch), "dogfood-row.json"), "28w");

        JsonNode deliverables = sprint.path("deliverables");
        assertEquals(1, deliverables.size(), "the sprint holds one deliverable");
        JsonNode only = deliverables.get(0);
        String deliverableName = only.isTextual() ? only.asText() : only.path("name").asText();
        assertEquals("Dogfood", deliverableName, deliverables.toString());

        int deliverableRows = 0;
        JsonNode dogfoodRow = null;
        for (JsonNode row : sprint.path("progress")) {
            if (row.path("row").asText().equals("deliverable")) {
                deliverableRows++;
                if (row.path("name").asText().equals("Dogfood")) {
                    dogfoodRow = row;
                }
            }
        }
        assertEquals(1, deliverableRows, "the sprint has no other deliverable row");
        assertNotNull(dogfoodRow, "a deliverable row named Dogfood exists");
        assertEquals(5, dogfoodRow.path("passed").asInt(), dogfoodRow.toString());
        assertEquals(14, dogfoodRow.path("total").asInt(), dogfoodRow.toString());
        assertTrue(dogfoodRow.path("percent").isNumber(), "the row has a percent");
        assertTrue(dogfoodRow.path("percent").asDouble() > 0 && dogfoodRow.path("percent").asDouble() < 100,
            "the percent is above 0 and below 100: " + dogfoodRow);
        List<String> stages = new ArrayList<>();
        for (JsonNode stage : dogfoodRow.path("stages")) {
            stages.add(stage.asText());
        }
        assertEquals(List.of("1"), stages, dogfoodRow.toString());
    }

    /** The rows of {@code waitingForYou} of the given kind for the given sprint. */
    private static List<JsonNode> waitingRowsOf(JsonNode snapshot, String kind, String sprint) {
        List<JsonNode> rows = new ArrayList<>();
        for (JsonNode row : snapshot.path("waitingForYou")) {
            if (row.path("kind").asText().equals(kind) && row.path("sprint").asText().equals(sprint)) {
                rows.add(row);
            }
        }
        return rows;
    }

    private static void assertWordsOf(JsonNode row, String gateWord, String needWord) {
        assertEquals(gateWord, row.path("gateWord").asText("<absent>"), row.toString());
        assertEquals(needWord, row.path("needWord").asText("<absent>"), row.toString());
    }

    @Test
    @DisplayName("the waiting sign-off state holds sprint 28i back at its brainstorm with a decisions row and sprint 28j with its spec not signed off and a signOff row, each row with its words")
    void theWaitingSignOffStateHoldsItsData() throws Exception {
        JsonNode snapshot = parsed(built(scratch), "waiting-sign-off.json");

        assertEquals("back at its brainstorm", sprintNamed(snapshot, "28i").path("statePhrase").asText("<absent>"));
        // the phrase follows the open sign-off wait of the sprint
        assertEquals("spec not signed off", sprintNamed(snapshot, "28j").path("statePhrase").asText("<absent>"));
        List<JsonNode> decisions = waitingRowsOf(snapshot, "decisions", "28i");
        assertEquals(1, decisions.size(), snapshot.path("waitingForYou").toString());
        assertEquals("BRAINSTORM", decisions.get(0).path("documentStep").asText(), decisions.get(0).toString());
        assertWordsOf(decisions.get(0), "Brainstorm", "decisions");
        List<JsonNode> signOff = waitingRowsOf(snapshot, "signOff", "28j");
        assertEquals(1, signOff.size(), snapshot.path("waitingForYou").toString());
        assertWordsOf(signOff.get(0), "Spec", "sign-off");
    }

    @Test
    @DisplayName("the waiting approval state holds an approvePlan row of the sprint's plan and one of a phase's own plan with its phase and reason, each with Plan and plan approval")
    void theWaitingApprovalStateHoldsItsData() throws Exception {
        JsonNode snapshot = parsed(built(scratch), "waiting-approval.json");

        List<JsonNode> rows = new ArrayList<>();
        snapshot.path("waitingForYou").forEach(row -> {
            if (row.path("kind").asText().equals("approvePlan")) {
                rows.add(row);
            }
        });
        JsonNode ofSprint = rows.stream().filter(row -> !row.has("phase")).findFirst().orElseThrow(() -> new AssertionError("no sprint plan row in " + rows));
        JsonNode ofPhase = rows.stream().filter(row -> row.has("phase")).findFirst().orElseThrow(() -> new AssertionError("no phase plan row in " + rows));
        assertWordsOf(ofSprint, "Plan", "plan approval");
        assertWordsOf(ofPhase, "Plan of phase 2f", "plan approval");
        assertFalse(ofPhase.path("phase").asText().isEmpty(), ofPhase.toString());
        assertFalse(ofPhase.path("reason").asText().isEmpty(), ofPhase.toString());
    }

    @Test
    @DisplayName("the waiting showstopper state holds a showstopper at a spec step (Spec, stopped) and one at a checkpoint (Checkpoint <name>, stopped), each with said and requirement not empty")
    void theWaitingShowstopperStateHoldsItsData() throws Exception {
        JsonNode snapshot = parsed(built(scratch), "waiting-showstopper.json");

        List<JsonNode> rows = new ArrayList<>();
        snapshot.path("waitingForYou").forEach(row -> {
            if (row.path("kind").asText().equals("showstopper")) {
                rows.add(row);
            }
        });
        assertEquals(2, rows.size(), snapshot.path("waitingForYou").toString());
        JsonNode atSpec = rows.stream().filter(row -> row.path("documentStep").asText().equals("SPEC")).findFirst().orElseThrow(() -> new AssertionError("no spec showstopper in " + rows));
        JsonNode atCheckpoint = rows.stream().filter(row -> row.path("documentStep").isNull()).findFirst().orElseThrow(() -> new AssertionError("no checkpoint showstopper in " + rows));
        assertWordsOf(atSpec, "Spec", "stopped");
        assertTrue(atCheckpoint.path("gateWord").asText().startsWith("Checkpoint "), atCheckpoint.toString());
        assertWordsOf(atCheckpoint, "Checkpoint " + atCheckpoint.path("step").path("checkpoint").asText(), "stopped");
        for (JsonNode row : rows) {
            assertFalse(row.path("said").asText().isEmpty(), row.toString());
            assertFalse(row.path("requirement").asText().isEmpty(), row.toString());
        }
    }

    @Test
    @DisplayName("the checkpoint summary state holds a closed stage whose checkpoint has its summary file, shown as a path, and a stage with no checkpoint whose checkpointSummary is null")
    void theCheckpointSummaryStateHoldsItsData() throws Exception {
        JsonNode sprint = sprintNamed(parsed(built(scratch), "checkpoint-summary.json"), "28f");

        JsonNode closed = stageNamed(sprint, "S1");
        assertTrue(closed.path("checkpointSummary").isTextual(), closed.toString());
        assertTrue(closed.path("checkpointSummary").asText().endsWith("-evidence/c1b2-checkpoint-summary.md"), closed.toString());
        JsonNode other = stageNamed(sprint, "S2");
        assertTrue(other.has("checkpointSummary") && other.get("checkpointSummary").isNull(), other.toString());
    }

    @Test
    @DisplayName("the closed, start-up and missing-document state holds a closed sprint, a sprint cut from a start-up document with a missing spec, and a release row with a plan path")
    void theClosedStartupMissingStateHoldsItsData() throws Exception {
        JsonNode snapshot = parsed(built(scratch), "closed-startup-missing.json");

        assertEquals("closed", sprintNamed(snapshot, "28c").path("standing").asText(), "28c is closed");
        JsonNode cut = sprintNamed(snapshot, "28n");
        assertTrue(!cut.path("cutFrom").asText().isEmpty(), "28n is cut from a start-up document");
        JsonNode spec = documentStepNamed(cut, "SPEC");
        assertTrue(spec.path("documentMissing").asBoolean(), "the spec's document is missing");
        JsonNode plan = documentStepNamed(cut, "PLAN");
        assertTrue(!plan.path("document").asText().isEmpty(), "the plan names a document");
        assertTrue(!plan.path("documentMissing").asBoolean(), "the plan's document is on disk");
        boolean releaseRow = false;
        for (JsonNode row : cut.path("progress")) {
            releaseRow |= row.path("row").asText().equals("release");
        }
        assertTrue(releaseRow, "a release row exists");
    }

    @Test
    @DisplayName("the cut-again state holds two sprints cut from the same start-up document, and the words of the CUT_AGAIN order")
    void theCutAgainStateHoldsItsData() throws Exception {
        JsonNode snapshot = parsed(built(scratch), "cut-again.json");

        assertEquals("/plans/startup-28p.md", sprintNamed(snapshot, "28p").path("cutFrom").asText(), "28p is cut from the document");
        assertEquals("/plans/startup-28p.md", sprintNamed(snapshot, "28q").path("cutFrom").asText(), "28q is cut from the same document");
        assertTrue(!snapshot.path("orderWords").path("CUT_AGAIN").asText().isEmpty(), "orderWords names the CUT_AGAIN words");
    }

    @Test
    @DisplayName("the findings ledger state holds sprint 28s with a ledger of six rows: the sprint counts six, stage 1 four, stage 2 two, and stage 3 carries no findings key")
    void theFindingsLedgerStateHoldsItsData() throws Exception {
        JsonNode sprint = sprintNamed(parsed(built(scratch), "findings-ledger.json"), "28s");

        assertEquals(6, sprint.path("findings").path("count").asInt(-1), "the ledger holds six data rows");
        assertTrue(sprint.path("findings").path("file").asText().endsWith("findings-28s.tsv"), "the ledger file is findings-28s.tsv");
        assertEquals(4, stageNamed(sprint, "1").path("findings").path("count").asInt(-1), "four rows are homed in stage 1");
        assertEquals(2, stageNamed(sprint, "2").path("findings").path("count").asInt(-1), "two rows are homed in stage 2");
        assertTrue(!stageNamed(sprint, "3").has("findings"), "no row is homed in stage 3, so no findings key");
    }

    @Test
    @DisplayName("the release states state holds three sprints: 28t released, 28u waits for you, 28v after stage 2a")
    void theReleaseStatesStateHoldsItsData() throws Exception {
        JsonNode snapshot = parsed(built(scratch), "release-states.json");

        assertEquals("released", releaseRowOf(sprintNamed(snapshot, "28t")).path("releaseState").asText(), "28t is released");
        assertEquals("waits for you", releaseRowOf(sprintNamed(snapshot, "28u")).path("releaseState").asText(), "28u waits for you");
        assertEquals("after 2a", releaseRowOf(sprintNamed(snapshot, "28v")).path("releaseState").asText(), "28v is after stage 2a");
    }

    private static JsonNode releaseRowOf(JsonNode sprint) {
        for (JsonNode row : sprint.path("progress")) {
            if (row.path("row").asText().equals("release")) {
                return row;
            }
        }
        throw new AssertionError("no release row in " + sprint.path("progress"));
    }

    private static JsonNode stageNamed(JsonNode sprint, String id) {
        for (JsonNode stage : sprint.path("stages")) {
            if (stage.path("id").asText().equals(id)) {
                return stage;
            }
        }
        throw new AssertionError("no stage " + id);
    }

    private static JsonNode sprintNamed(JsonNode snapshot, String name) {
        for (JsonNode sprint : snapshot.path("sprints")) {
            if (sprint.path("name").asText().equals(name)) {
                return sprint;
            }
        }
        throw new AssertionError("no sprint named " + name);
    }

    private static JsonNode documentStepNamed(JsonNode sprint, String step) {
        for (JsonNode entry : sprint.path("documentSteps")) {
            if (entry.path("documentStep").asText().equals(step)) {
                return entry;
            }
        }
        throw new AssertionError("no document step " + step);
    }

    @Test
    @DisplayName("28i 1.4c-3: the scenarios are compared with the fixtures held in this repository, and written to the fixtures folder only when jawata.capture.regenerate is true")
    void recordsTheProjectSnapshotFixtures() throws Exception {
        Map<String, String> texts = built(scratch);
        Path folder = fixturesFolder();
        // Always runs, whatever the regenerate switch says: the scenarios built are exactly the files of FILES.
        for (String file : FILES) {
            assertNotNull(texts.get(file), "no scenario was built for " + file);
        }
        if ("true".equals(System.getProperty("jawata.capture.regenerate"))) {
            Files.createDirectories(folder);
            for (String file : FILES) {
                assertNotNull(texts.get(file), "no scenario was built for " + file);
                Files.writeString(folder.resolve(file), texts.get(file), StandardCharsets.UTF_8);
            }
        }
        compareFixtures(folder, texts);
    }

    private Path fixturesFolder() {
        Path folder;
        String override = System.getProperty("jawata.capture.fixtures");
        if (override != null && !override.isBlank()) {
            folder = Path.of(override);
        } else {
            folder = checkoutRoot().resolve("org.jawata.mcp.tests/test-resources/project-snapshot-fixtures");
        }
        return folder;
    }

    /** The engine checkout's root: the folder, found by walking up from the working folder, that holds org.jawata.mcp.tests. */
    private static Path checkoutRoot() {
        Path root = Path.of(System.getProperty("user.dir")).toAbsolutePath();
        Path checkout = root;
        while (checkout != null && !Files.isDirectory(checkout.resolve("org.jawata.mcp.tests"))) {
            checkout = checkout.getParent();
        }
        return checkout == null ? root : checkout;
    }

    /** Runs {@code body} with the system property set to {@code value}, or cleared when {@code value} is null, and restores the old value. */
    private static void withProperty(String key, String value, Executable body) throws Throwable {
        String old = System.getProperty(key);
        try {
            if (value == null) {
                System.clearProperty(key);
            } else {
                System.setProperty(key, value);
            }
            body.execute();
        } finally {
            if (old == null) {
                System.clearProperty(key);
            } else {
                System.setProperty(key, old);
            }
        }
    }

    /** With no property the fixtures folder is the checkout's own, inside the engine checkout, and ends with its tracked test-resources folder. */
    @Test
    @DisplayName("the fixtures folder with no property is the engine checkout's test-resources folder")
    void fixturesFolderWithNoPropertyIsTheCheckoutsOwn() throws Throwable {
        withProperty("jawata.capture.fixtures", null, () -> {
            Path folder = fixturesFolder();
            assertTrue(folder.endsWith("org.jawata.mcp.tests/test-resources/project-snapshot-fixtures"), folder.toString());
            assertTrue(Files.isDirectory(folder.getParent().getParent().getParent().resolve("org.jawata.mcp.tests")), folder.toString());
        });
    }

    /** With the property set, the fixtures folder is exactly the folder the property names. */
    @Test
    @DisplayName("the fixtures folder with the property set is the folder the property names")
    void fixturesFolderWithThePropertyIsThePropertysFolder() throws Throwable {
        withProperty("jawata.capture.fixtures", "/tmp/28i-fixtures-property-probe", () ->
            assertEquals(Path.of("/tmp/28i-fixtures-property-probe"), fixturesFolder()));
    }

    /** The checkout's fixtures folder holds exactly the 17 names of FILES, no more and no fewer, and the message names what differs. */
    @Test
    @DisplayName("the checkout's fixtures folder holds exactly the 17 fixture files")
    void theCheckoutHoldsTheSeventeenFixtureFiles() throws Throwable {
        withProperty("jawata.capture.fixtures", null, () -> {
            Path folder = checkoutRoot().resolve("org.jawata.mcp.tests/test-resources/project-snapshot-fixtures");
            assertTrue(Files.isDirectory(folder), "no fixtures folder " + folder);
            List<String> names;
            try (var stream = Files.list(folder)) {
                names = stream.map(p -> p.getFileName().toString()).sorted().toList();
            }
            List<String> want = Arrays.stream(FILES).sorted().toList();
            List<String> missing = want.stream().filter(n -> !names.contains(n)).toList();
            List<String> extra = names.stream().filter(n -> !want.contains(n)).toList();
            assertEquals(List.of(), missing, "missing from " + folder + ": " + missing);
            assertEquals(List.of(), extra, "extra in " + folder + ": " + extra);
        });
    }

    /** When a held fixture file is missing, the comparison fails and names the file. */
    @Test
    @DisplayName("a missing held fixture fails the comparison and names the file")
    void aMissingHeldFixtureFailsAndIsNamed(@TempDir Path held) throws Throwable {
        Map<String, String> texts = built(scratch);
        for (String file : FILES) {
            if (!"waiting-sign-off.json".equals(file)) {
                Files.writeString(held.resolve(file), texts.get(file), StandardCharsets.UTF_8);
            }
        }
        AssertionError error = assertThrows(AssertionError.class, () -> compareFixtures(held, texts));
        assertTrue(error.getMessage().contains("waiting-sign-off.json"), error.getMessage());
    }

    @Test
    @DisplayName("import-found.json: the seventh fixture is built; the found sprint 28k holds its two phases with their plans, two stages, two deliverables and the two unplaced headings; no imported sprint")
    void theFoundSprintFixtureHoldsItsPhasesAndHeadings() throws Exception {
        Map<String, String> texts = built(scratch);

        assertNotNull(texts.get("import-found.json"), "no scenario was built for import-found.json");
        assertEquals(18, FILES.length);
        assertEquals("import-found.json", FILES[6]);
        JsonNode snapshot = parsed(texts, "import-found.json");
        JsonNode row = snapshot.path("notInTheRecordYet").path("sprints").get(0);
        assertEquals("28k", row.path("name").asText(), row.toString());
        JsonNode phases = row.path("phases");
        assertEquals(2, phases.size(), phases.toString());
        assertEquals("2e", phases.get(0).path("name").asText());
        assertEquals("plans/2e-plan.md", phases.get(0).path("plan").asText());
        assertEquals("2f", phases.get(1).path("name").asText());
        assertEquals("plans/2f-plan.md", phases.get(1).path("plan").asText());
        assertEquals(2, row.path("stageCount").asInt(), row.toString());
        assertEquals(2, row.path("deliverables").size(), row.path("deliverables").toString());
        List<String> unplaced = new ArrayList<>();
        row.path("unplaced").forEach(one -> unplaced.add(one.asText()));
        assertEquals(List.of("Traceability", "6. Phase 2 — x — container, children placed"), unplaced);
        List<String> keys = new ArrayList<>();
        row.path("documents").fieldNames().forEachRemaining(keys::add);
        assertEquals(List.of("brainstorm", "design", "plan", "raw", "spec"), keys.stream().sorted().toList());
        assertEquals(0, snapshot.path("sprints").size(), snapshot.path("sprints").toString());
    }

    /** A root that is not the /tmp form, and a root written with backslashes as on Windows, both produce the stored text. */
    @Test
    @DisplayName("a capture under a root that is not /tmp and a capture under a backslash root both match the stored fixtures")
    void aRootOtherThanTmpAndABackslashRootMatchTheStoredText() throws Exception {
        for (Path root : List.of(scratch.resolve("other-root"), backslashStyleRoot())) {
            Files.createDirectories(root);
            compareFixtures(fixturesFolder(), built(root));
        }
    }

    /** The root written with backslashes as on Windows; on Windows itself the text with a colon in a name is no legal path, so it is the same folders below the scratch folder. */
    private Path backslashStyleRoot() {
        if (System.getProperty("os.name").toLowerCase().contains("win")) {
            return scratch.resolve("RUNNER~1").resolve("fix8");
        }
        return scratch.resolve(WINDOWS_ROOT);
    }

    /** Compares each of the 17 fixture files held in {@code folder} with the text the record produces for it: a missing file fails and is named; each held file must hold format 2 and equal its text. */
    public void compareFixtures(Path folder, Map<String, String> texts) throws Exception {
        for (String file : FILES) {
            assertTrue(Files.isRegularFile(folder.resolve(file)), "fixture file missing: " + folder.resolve(file));
            String held = Files.readString(folder.resolve(file), StandardCharsets.UTF_8);
            assertEquals(2, JSON.readTree(held).path("format").asInt(), file + " does not hold format 2");
            assertEquals(texts.get(file), held, file + " differs from what the record produces now");
        }
    }
}
