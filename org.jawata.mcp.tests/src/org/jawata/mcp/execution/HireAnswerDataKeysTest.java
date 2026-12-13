package org.jawata.mcp.execution;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalLong;

import org.jawata.core.host.HostOS;
import org.jawata.core.host.HostProcesses;
import org.jawata.mcp.engine.SettingKeys;
import org.jawata.mcp.knowledge.H2ExperienceStore;
import org.jawata.mcp.knowledge.LearnerEventStore;
import org.jawata.mcp.learn.PlanLedger;
import org.jawata.mcp.models.NextStep;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.mcp.runtime.RuntimeArtifactStore;
import org.jawata.mcp.tools.HireTool;
import org.jawata.mcp.tools.Tool;
import org.jawata.mcp.tools.ToolRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 2d fix engine E1b (step S4, data keys only): what a hire's answer carries as DATA beside its sentences. A hire that reached its role's context
 * limit carries {@code limitReachedAt} (and {@code cutAt} when it was cut) as numbers beside {@code replacement}, and the HIRE_AT_LIMIT answer
 * carries both in its data; every answer where the engine looked, or where nothing started, carries {@code changedFileCount}, and an ended hire
 * with no census leaves it out. Full hires run through {@link HireTool#execute} with a stand-in ACP agent as the brain, and are read from the
 * answer the registry kept for them.
 */
class HireAnswerDataKeysTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static final String SEAT = """
        ---
        name: cataloguer
        brain: claude-code
        model: claude-sonnet-5
        kind: code
        effort: medium
        tools: [inspect, search_symbols, analyze, experience]
        gates: []
        replace_at: 256k
        ---
        You are the cataloguer seat.
        """;

    private Path dir;
    private H2ExperienceStore store;
    private LearnerEventStore events;
    private RuntimeArtifactStore artifacts;
    private PlanLedger plans;
    private HostProcesses host;
    private Path seat;

    @BeforeEach
    void setUp() throws Exception {
        dir = Files.createTempDirectory("jawata-hire-data-keys-");
        store = H2ExperienceStore.openMemory();
        events = new LearnerEventStore(store);
        artifacts = new RuntimeArtifactStore(dir.resolve("artifacts"));
        plans = new PlanLedger();
        host = HostProcesses.system();
        seat = dir.resolve("cataloguer.md");
        Files.writeString(seat, SEAT);
    }

    @AfterEach
    void tearDown() throws Exception {
        if (store != null) {
            store.close();
        }
        if (dir != null) {
            try (var walk = Files.walk(dir)) {
                walk.sorted(Comparator.reverseOrder()).forEach(p -> {
                    try {
                        Files.deleteIfExists(p);
                    } catch (Exception ignored) {
                        // best effort; the temp dir is the OS's problem after this
                    }
                });
            }
        }
    }

    // ---------------------------------------------------------------- limitReachedAt and cutAt

    @Test
    @DisplayName("a hire that ended at its limit carries replacement AND the number limitReachedAt, and no cutAt because it was not cut")
    void aHireThatEndedAtItsLimitCarriesTheNumberBesideTheSentence() throws Exception {
        assumeTrue(!HostOS.current().isWindows(), "the stand-in brain is a Java program started through the host's java");
        JsonNode kept = keptAnswerOf(hireTool(300_000).execute(hireArgs("DATAKEYS limit " + System.nanoTime(), dir)));

        assertAll(
            () -> assertTrue(kept.path("replacement").isTextual(), "no replacement sentence: " + keys(kept) + " " + kept.path("error")),
            () -> assertTrue(kept.path("limitReachedAt").isNumber(), "limitReachedAt is not a number: " + keys(kept)),
            () -> assertFalse(kept.has("cutAt"), "cutAt on a hire that was not cut: " + kept.path("cutAt")));
    }

    @Test
    @DisplayName("a hire the engine cut past its limit is kept as a failure that carries changedFileCount as a number")
    void aCutHiresKeptFailureCarriesTheCount() throws Exception {
        assumeTrue(!HostOS.current().isWindows(), "the stand-in brain is a Java program started through the host's java");
        JsonNode kept = keptAnswerOf(hireTool(330_000).execute(hireArgs("DATAKEYS cut " + System.nanoTime(), dir)));

        assertAll(
            () -> assertFalse(kept.path("cleanExit").asBoolean(true), "the cut hire is not kept as a failure: " + keys(kept)),
            () -> assertTrue(kept.path("error").asText("").contains("a quarter past"), "the failure is not the cut: " + kept.path("error") + " WHOLE KEPT ANSWER: " + kept + " JOURNAL: " + journalOf(kept)),
            () -> assertTrue(kept.path("changedFileCount").isNumber(), "the kept cut answer carries no changedFileCount: " + keys(kept)));
    }

    @Test
    @DisplayName("CONTROL: a hire that reached no limit carries neither limitReachedAt nor cutAt, and no replacement")
    void aHireThatReachedNoLimitCarriesNeitherKey() throws Exception {
        assumeTrue(!HostOS.current().isWindows(), "the stand-in brain is a Java program started through the host's java");
        JsonNode kept = keptAnswerOf(hireTool(100).execute(hireArgs("DATAKEYS nolimit " + System.nanoTime(), dir)));

        assertAll(
            () -> assertTrue(kept.has("plan"), "the hire was not accounted: " + keys(kept)),
            () -> assertFalse(kept.has("limitReachedAt"), "limitReachedAt on a hire that reached no limit: " + kept.path("limitReachedAt")),
            () -> assertFalse(kept.has("cutAt"), "cutAt on a hire that reached no limit: " + kept.path("cutAt")),
            () -> assertFalse(kept.has("replacement"), "replacement on a hire that reached no limit"));
    }

    @Test
    @DisplayName("HireTool.stoppedAnswer on a registration cut past its limit carries numeric limitReachedAt and cutAt in its data")
    void theCutAnswerCarriesTheNumbersAsData() throws Exception {
        ToolResponse[] answered = new ToolResponse[1];
        Thread hire = new Thread(() -> {
            HireRegistry hires = HireRegistry.shared();
            try (HireRegistry.Registration running = hires.begin("developer", "datakeys cut answer", "", "", Optional.empty())) {
                hires.planOpened("plan-datakeys-cut-answer");
                running.replaceAt(1_000);
                hires.noteUsage(OptionalLong.of(1_300), OptionalDouble.empty());
                answered[0] = HireTool.stoppedAnswer(running);
            }
        });
        hire.start();
        hire.join(10_000);

        JsonNode data = JSON.valueToTree(answered[0].getData());
        assertAll(
            () -> assertEquals("HIRE_AT_LIMIT", answered[0].getError().getCode()),
            () -> assertTrue(data.path("limitReachedAt").isNumber(), "limitReachedAt is not a number in the data: " + data),
            () -> assertTrue(data.path("cutAt").isNumber(), "cutAt is not a number in the data: " + data),
            () -> assertTrue(data.path("changedFileCount").isNumber(), "the cut answer carries no changedFileCount: " + data));
    }

    @Test
    @DisplayName("the private two-argument stoppedAnswer keeps limitReachedAt and cutAt when a census names files, with changedFileCount their number")
    void theTwoArgumentOverloadKeepsTheNumbers() throws Exception {
        java.lang.reflect.Method named = HireTool.class.getDeclaredMethod("stoppedAnswer", HireRegistry.Registration.class, List.class);
        named.setAccessible(true);
        ToolResponse[] answered = new ToolResponse[1];
        Throwable[] failed = new Throwable[1];
        Thread hire = new Thread(() -> {
            HireRegistry hires = HireRegistry.shared();
            try (HireRegistry.Registration running = hires.begin("developer", "datakeys cut census", "", "", Optional.empty())) {
                hires.planOpened("plan-datakeys-cut-census");
                running.replaceAt(1_000);
                hires.noteUsage(OptionalLong.of(1_300), OptionalDouble.empty());
                answered[0] = (ToolResponse) named.invoke(null, running, List.of("a/One.java", "b/Two.java"));
            } catch (ReflectiveOperationException broken) {
                failed[0] = broken;
            }
        });
        hire.start();
        hire.join(10_000);
        assertEquals(null, failed[0], "the overload could not be called");

        JsonNode data = JSON.valueToTree(answered[0].getData());
        assertAll(
            () -> assertEquals("HIRE_AT_LIMIT", answered[0].getError().getCode()),
            () -> assertTrue(answered[0].getError().getMessage().contains("a/One.java, b/Two.java"), answered[0].getError().getMessage()),
            () -> assertTrue(data.path("limitReachedAt").isNumber(), "limitReachedAt is lost with a census: " + data),
            () -> assertTrue(data.path("cutAt").isNumber(), "cutAt is lost with a census: " + data),
            () -> assertEquals(2, data.path("changedFileCount").asInt(-1), "changedFileCount is not the number of files left: " + data));
    }

    // ---------------------------------------------------------------- changedFileCount

    @Test
    @DisplayName("withData returns an error equal to the first except its data: the code, message, hint, reason and nextStep stay")
    void withDataKeepsTheErrorAndTakesTheData() {
        NextStep step = new NextStep("rename_symbol", null, null);
        ToolResponse refused = ToolResponse.invalidParameter("steps", "a step names no tool", "STEP_NAMES_NO_TOOL").withNextStep(step);

        ToolResponse with = refused.withData(Map.of("changedFileCount", 0));

        assertAll(
            () -> assertFalse(with.isSuccess()),
            () -> assertEquals(Map.of("changedFileCount", 0), with.getData()),
            () -> assertEquals(refused.getError().getCode(), with.getError().getCode()),
            () -> assertEquals(refused.getError().getMessage(), with.getError().getMessage()),
            () -> assertEquals(refused.getError().getHint(), with.getError().getHint()),
            () -> assertEquals("STEP_NAMES_NO_TOOL", with.getError().getReason(), "the reason was dropped"),
            () -> assertSame(step, with.getError().getNextStep(), "the nextStep was dropped"),
            () -> assertEquals(null, refused.getData(), "the first response was changed"));
    }

    @Test
    @DisplayName("a hire the engine refused (the 3-argument error of hire()) answers with changedFileCount 0, and its kept answer carries it too")
    void aRefusedHireCarriesChangedFileCountZero() throws Exception {
        String brief = "DATAKEYS refused " + System.nanoTime();
        com.fasterxml.jackson.databind.node.ObjectNode args = (com.fasterxml.jackson.databind.node.ObjectNode) hireArgs(brief, dir);
        args.remove("task");

        ToolResponse refused = hireTool(100).execute(args);

        JsonNode answered = JSON.valueToTree(refused.getData());
        JsonNode kept = HireRegistry.shared().answerOf("cataloguer", brief).orElseThrow(() -> new AssertionError("no answer was kept for the refused hire"));
        assertAll(
            () -> assertFalse(refused.isSuccess(), "the hire was not refused"),
            () -> assertEquals("INVALID_PARAMETER", refused.getError().getCode()),
            () -> assertTrue(answered.path("changedFileCount").isNumber(), "the refusal carries no changedFileCount: " + answered),
            () -> assertEquals(0, answered.path("changedFileCount").asInt(-1)),
            () -> assertFalse(kept.path("cleanExit").asBoolean(true), "the kept answer is not a failure: " + kept),
            () -> assertEquals(0, kept.path("changedFileCount").asInt(-1), "the kept failure carries no changedFileCount 0: " + kept));
    }

    @Test
    @DisplayName("an invalid-parameter refusal of execute answers with changedFileCount 0 and keeps its code, message and hint")
    void anInvalidParameterRefusalCarriesChangedFileCountZeroAndStaysWhole() throws Exception {
        ToolResponse refused = hireTool(100).execute(JSON.createObjectNode().put("action", "ask"));

        JsonNode answered = JSON.valueToTree(refused.getData());
        assertAll(
            () -> assertFalse(refused.isSuccess()),
            () -> assertEquals("INVALID_PARAMETER", refused.getError().getCode()),
            () -> assertTrue(refused.getError().getMessage().contains("this tool only hires"), refused.getError().getMessage()),
            () -> assertNotNull(refused.getError().getHint(), "the hint was dropped"),
            () -> assertEquals(0, answered.path("changedFileCount").asInt(-1), "the refusal carries no changedFileCount 0: " + answered));
    }

    @Test
    @DisplayName("the answer of a hire that changed 2 files carries changedFileCount 2, the size of changedFiles")
    void aHireThatChangedTwoFilesCountsThem() throws Exception {
        assumeTrue(!HostOS.current().isWindows(), "the stand-in brain is a Java program started through the host's java");
        Path work = Files.createDirectories(dir.resolve("work"));
        assertEquals(0, new ProcessBuilder("git", "init", "-q").directory(work.toFile()).start().waitFor(), "git init");

        JsonNode kept = keptAnswerOf(hireTool(100, work).execute(hireArgs("DATAKEYS two files EDITS:1 " + System.nanoTime(), work)));

        assertAll(
            () -> assertEquals(2, kept.path("changedFiles").size(), "changedFiles: " + kept.path("changedFiles") + ", basis: " + kept.path("changedFilesBasis")),
            () -> assertEquals(kept.path("changedFiles").size(), kept.path("changedFileCount").asInt(-1), "changedFileCount: " + keys(kept)));
    }

    @Test
    @DisplayName("CONTROL: an ended hire with no census carries no changedFileCount, and its changedFilesBasis says nobody looked")
    void anEndedHireWithNoCensusCarriesNoCount() throws Exception {
        assumeTrue(!HostOS.current().isWindows(), "the stand-in brain is a Java program started through the host's java");
        JsonNode kept = keptAnswerOf(hireTool(100).execute(hireArgs("DATAKEYS nocensus " + System.nanoTime(), dir)));

        assertAll(
            () -> assertTrue(kept.has("changedFilesBasis"), "the hire was not accounted: " + keys(kept)),
            () -> assertFalse(kept.has("changedFiles"), "a census was taken: " + kept.path("changedFilesBasis")),
            () -> assertFalse(kept.has("changedFileCount"), "a count without a census: " + kept.path("changedFileCount")));
    }

    // ---------------------------------------------------------------- judgement

    @Test
    @DisplayName("FX-E1d: the answer of a hire issued with fixes carries the object judgement (accepted-with-fix, by the lead) and no verdict key")
    void aFixHiresAnswerCarriesTheLeadsJudgement() throws Exception {
        assumeTrue(!HostOS.current().isWindows(), "the stand-in brain is a Java program started through the host's java");
        com.fasterxml.jackson.databind.node.ObjectNode args = (com.fasterxml.jackson.databind.node.ObjectNode) hireArgs("DATAKEYS fixes " + System.nanoTime(), dir);
        args.put("fixes", "plan-datakeys-corrected-" + System.nanoTime());

        JsonNode kept = keptAnswerOf(hireTool(100).execute(args));

        JsonNode judged = kept.path("judgement");
        assertAll(
            () -> assertTrue(judged.isObject(), "the answer carries no judgement object: " + keys(kept)),
            () -> assertEquals("accepted-with-fix", judged.path("word").asText(""), "judgement: " + judged),
            () -> assertEquals("LEAD", judged.path("by").asText(""), "judgement: " + judged),
            () -> assertFalse(kept.has("verdict"), "the audit's verdict key is not the judgement: " + kept.path("verdict")));
    }

    @Test
    @DisplayName("CONTROL: the answer of a hire issued without fixes carries no judgement")
    void aHireWithoutFixesCarriesNoJudgement() throws Exception {
        assumeTrue(!HostOS.current().isWindows(), "the stand-in brain is a Java program started through the host's java");
        JsonNode kept = keptAnswerOf(hireTool(100).execute(hireArgs("DATAKEYS nofixes " + System.nanoTime(), dir)));

        assertAll(
            () -> assertTrue(kept.has("plan"), "the hire was not accounted: " + keys(kept)),
            () -> assertFalse(kept.has("judgement"), "a judgement on a hire that corrects nothing: " + kept.path("judgement")));
    }

    // ---------------------------------------------------------------- the full hire

    /** What the journal holds for the plan the kept answer names, and what the stand-in left in its state folder, for an assertion message. */
    private String journalOf(JsonNode kept) {
        String plan = kept.path("plan").asText("");
        String rows = plan.isEmpty() ? "no plan in the kept answer" : String.valueOf(events.eventsOfSession(plan));
        String state;
        try (var listing = Files.list(dir)) {
            state = listing.map(p -> p.getFileName().toString()).sorted().toList().toString();
        } catch (java.io.IOException unreadable) {
            state = "state folder unreadable: " + unreadable;
        }
        return rows + " STATE FOLDER: " + state;
    }

    private static String keys(JsonNode answer) {
        List<String> names = new java.util.ArrayList<>();
        answer.fieldNames().forEachRemaining(names::add);
        return names.toString();
    }

    /** A hire tool whose cataloguer brain is the stand-in ACP agent, reporting {@code usedTokens} as its context size. */
    private HireTool hireTool(long usedTokens) throws Exception {
        return hireTool(usedTokens, dir);
    }

    private HireTool hireTool(long usedTokens, Path work) throws Exception {
        String brains = JSON.writeValueAsString(Map.of("claude-code", standInAcpProgram(usedTokens, work)));
        return new HireTool(host, artifacts, plans, () -> events, HireAnswerDataKeysTest::registry,
            () -> new SelfEndpoint("http://127.0.0.1:1/mcp", "test-token"), null,
            () -> settings(brains), null, () -> null);
    }

    private static org.jawata.spi.host.EngineSettings settings(String brains) {
        return key -> {
            if (HireTool.BRAINS_SETTING.equals(key)) {
                return Optional.of(brains);
            }
            if (SettingKeys.SEATS_BRAINS.name().equals(key)) {
                return Optional.of("cataloguer=claude-code/claude-sonnet-5");
            }
            if (HireTool.MIN_FREE_MEMORY_SETTING.equals(key) || HireTool.STALL_STOP_SETTING.equals(key)) {
                return Optional.of("0");
            }
            return Optional.empty();
        };
    }

    /**
     * The stand-in ACP agent, with the context size its usage update reports set to {@code usedTokens} and, when a brief says EDITS, two files
     * written into {@code work}. The usage update is sent once a file named cost is in its state folder.
     */
    private Map<String, Object> standInAcpProgram(long usedTokens, Path work) throws Exception {
        String text;
        try (InputStream in = HireAnswerDataKeysTest.class.getResourceAsStream("/test-resources/acp/FakeAcpAgent.java.txt")) {
            assertNotNull(in, "the stand-in ACP agent is not among the test resources");
            text = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        }
        String used = "\\\"used\\\":100,";
        assertTrue(text.contains(used), "the stand-in's usage update changed shape");
        text = text.replace(used, "\\\"used\\\":" + usedTokens + ",");
        String edits = "int edits = Integer.parseInt(text.substring(text.indexOf(\"EDITS:\")";
        assertEquals(1, text.split(java.util.regex.Pattern.quote(edits), -1).length - 1, "the stand-in's edits branch changed shape");
        text = text.replace(edits, "Files.writeString(Path.of(System.getenv(\"FAKE_WORK\")).resolve(\"One.txt\"), \"1\");\n"
            + "            Files.writeString(Path.of(System.getenv(\"FAKE_WORK\")).resolve(\"Two.txt\"), \"2\");\n            " + edits);
        Path source = dir.resolve("FakeAcpAgent.java");
        Files.writeString(source, text);
        Files.writeString(dir.resolve("cost"), "0.1");
        String java = Path.of(System.getProperty("java.home"), "bin", "java").toString();
        return Map.of("command", List.of(java, source.toString()), "env", Map.of("FAKE_ACP_STATE", dir.toString(), "FAKE_WORK", work.toString()));
    }

    private JsonNode hireArgs(String brief, Path work) {
        return JSON.createObjectNode()
            .put("hirer", "chief-engineer")
            .put("seat", "cataloguer")
            .put("seatFile", seat.toString())
            .put("brief", brief)
            .put("task", "describing the execution package")
            .put("workingDirectory", work.toString())
            .set("steps", JSON.createArrayNode().add(
                JSON.createObjectNode().put("tool", "compile_workspace")
                    .set("arguments", JSON.createObjectNode())));
    }

    /** The answer the registry kept for the hire this call started: the call answers when the plan is open, and the answer lands when the hire ends. */
    @SuppressWarnings("unchecked")
    private static JsonNode keptAnswerOf(ToolResponse started) throws Exception {
        assertTrue(started.isSuccess(), "the hire was refused: " + (started.getError() == null ? "no error given" : started.getError().getMessage()));
        String plan = String.valueOf(((Map<String, Object>) started.getData()).get("hireId"));
        long until = System.currentTimeMillis() + 120_000;
        while (System.currentTimeMillis() < until) {
            Optional<JsonNode> kept = HireRegistry.shared().answerOfPlan(plan);
            if (kept.isPresent()) {
                return kept.get();
            }
            Thread.sleep(200);
        }
        return fail("no answer was kept for plan " + plan + " within 120 seconds");
    }

    private static ToolRegistry registry() {
        ToolRegistry registry = new ToolRegistry();
        registry.register(cleanGate("compile_workspace"));
        registry.register(cleanGate("run_tests"));
        return registry;
    }

    private static Tool cleanGate(String name) {
        return new Tool() {
            @Override
            public String getName() {
                return name;
            }

            @Override
            public String getDescription() {
                return "a gate fixture";
            }

            @Override
            public Map<String, Object> getInputSchema() {
                return Map.of("type", "object", "properties", Map.of());
            }

            @Override
            public ToolResponse execute(JsonNode arguments) {
                return ToolResponse.success(Map.of("errorCount", 0));
            }
        };
    }
}
