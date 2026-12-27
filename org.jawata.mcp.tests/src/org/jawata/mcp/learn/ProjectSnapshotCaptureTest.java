package org.jawata.mcp.learn;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

import org.jawata.mcp.step.GateOutcome;
import org.jawata.mcp.step.PlanId;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.json.JsonMapper;

/**
 * Sprint 28i, step 1.4c-3: records the project snapshots of scenarios built with the real record and its own commands, so the page of the
 * project control in jawata-chat can be tested against real engine output (the fixtures are cut from real traffic, not written by hand).
 * The convention is that of EngineCardSequenceCaptureTest: the folder is located by the property jawata.capture.fixtures (that test's
 * property names a file), else ../jawata-chat/packages/project-view/test/fixtures relative to the checkout root; by default what the record
 * produces is compared with the tracked fixtures and the test is skipped when they are absent; the files are written only when the property
 * jawata.capture.regenerate is true. Each file is pretty, key-sorted JSON; the values that change from run to run (plan ids, the instants of
 * the commands, the hashes of the saved file, the temporary plans folder) are replaced by fixed text, so two runs write the same bytes.
 */
class ProjectSnapshotCaptureTest {

    private static final String[] FILES = {"empty.json", "stages-28h-bugfixes.json", "marked-two.json", "marked-three.json", "release-waiting.json", "single-paused.json", "import-found.json", "findings.json"};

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
        texts.put("findings.json", fileText(findingsRecord(folder), folder));
        return texts;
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
                    String text = value.asText().replace(folder, "/home/me/fixture")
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
        JsonNode waiting = snapshot.path("waitingForYou");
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
        JsonNode findings = stage.path("findings");
        assertEquals(3, findings.size(), stage.toString());
        assertEquals("OPEN", findings.get(0).path("state").asText());
        assertEquals("BUILT", findings.get(1).path("state").asText());
        assertEquals("SEEN_LIVE", findings.get(2).path("state").asText());
        assertEquals(1, stage.path("findingsBar").path("done").asInt());
        assertEquals(3, stage.path("findingsBar").path("homed").asInt());
        JsonNode waiting = snapshot.path("waitingForYou");
        assertEquals(1, waiting.size(), waiting.toString());
        assertEquals("seeLive", waiting.get(0).path("kind").asText());
        assertEquals(findings.get(1).path("id").asText(), waiting.get(0).path("finding").asText());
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
    @DisplayName("28i 1.4c-3: the scenarios are compared with the tracked fixtures of the chat repository, and written there only when jawata.capture.regenerate is true")
    void recordsTheProjectSnapshotFixtures() throws Exception {
        Map<String, String> texts = built(scratch);
        Path folder;
        String override = System.getProperty("jawata.capture.fixtures");
        if (override != null && !override.isBlank()) {
            folder = Path.of(override);
        } else {
            Path root = Path.of(System.getProperty("user.dir")).toAbsolutePath();
            Path checkout = root;
            while (checkout != null && !Files.isDirectory(checkout.resolve("org.jawata.mcp.tests"))) {
                checkout = checkout.getParent();
            }
            folder = (checkout == null ? root : checkout).resolve("../jawata-chat/packages/project-view/test/fixtures").normalize();
        }
        if ("true".equals(System.getProperty("jawata.capture.regenerate"))) {
            Files.createDirectories(folder);
            for (String file : FILES) {
                assertNotNull(texts.get(file), "no scenario was built for " + file);
                Files.writeString(folder.resolve(file), texts.get(file), StandardCharsets.UTF_8);
            }
        }
        // 28i 1.9 I8a: single-paused.json joins the five; until the chat repository holds it (the capture of I8b) it alone may be absent, and its
        // comparison is skipped, while the five stay compared and are skipped as a whole only when one of them is missing.
        for (String file : FILES) {
            assumeTrue(Files.isRegularFile(folder.resolve(file)) || "single-paused.json".equals(file) || "import-found.json".equals(file) || "findings.json".equals(file), "fixture not found at " + folder.resolve(file));
        }
        for (String file : FILES) {
            if (!Files.isRegularFile(folder.resolve(file))) {
                continue;
            }
            String held =Files.readString(folder.resolve(file), StandardCharsets.UTF_8);
            assertEquals(2, JSON.readTree(held).path("format").asInt(), file + " does not hold format 2");
            assertEquals(texts.get(file), held, file + " differs from what the record produces now");
        }
    }

    @Test
    @DisplayName("import-found.json: the seventh fixture is built; the found sprint 28k holds its two phases with their plans, two stages, two deliverables and the two unplaced headings; no imported sprint")
    void theFoundSprintFixtureHoldsItsPhasesAndHeadings() throws Exception {
        Map<String, String> texts = built(scratch);

        assertNotNull(texts.get("import-found.json"), "no scenario was built for import-found.json");
        assertEquals(8, FILES.length);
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
}
