package org.jawata.mcp.tools;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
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

import org.jawata.core.host.HostOS;
import org.jawata.core.host.HostProcesses;
import org.jawata.mcp.engine.SettingKeys;
import org.jawata.mcp.execution.HireRegistry;
import org.jawata.mcp.execution.SelfEndpoint;
import org.jawata.mcp.knowledge.H2ExperienceStore;
import org.jawata.mcp.knowledge.LearnerEventStore;
import org.jawata.mcp.learn.PlanLedger;
import org.jawata.mcp.models.CallerIdentity;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.mcp.runtime.RuntimeArtifactStore;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * 2f S6 (c), the hire continuation rule (spec D14 item 23), seen through the plain {@code hire} tool with the stand-in ACP agent as the brain:
 * a hire continues no session unless its hirer names {@code continues}; a continuation of a worker that ended above 80 % of its seat's size
 * starts a new session filled from the engine's record of the worker; and a worker that reached its size hands its report to the successor
 * hired with {@code fixes} and to nobody else, once. The stand-in's source is given three lines of its own: every {@code session/load} (the
 * resume id the engine sent) goes to {@code loads.log} in its state folder, every {@code session/prompt} goes to {@code prompts.log} beside
 * the session it was sent to, and its "edited" answer ends with a REPORT line.
 */
class HireContinuationRuleTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    /** The word the stand-in's report line carries, so a test can find the last report of a worker in a later prompt. */
    private static final String LAST_REPORT = "Q2LASTREPORT";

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

    /** A folder of its own, an in-memory store and the seat file, for each test. */
    @BeforeEach
    void setUp() throws Exception {
        dir = Files.createTempDirectory("jawata-hire-continuation-");
        store = H2ExperienceStore.openMemory();
        events = new LearnerEventStore(store);
        artifacts = new RuntimeArtifactStore(dir.resolve("artifacts"));
        plans = new PlanLedger();
        host = HostProcesses.system();
        seat = dir.resolve("cataloguer.md");
        Files.writeString(seat, SEAT);
    }

    /** Closes the store and removes the folder. */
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

    @Test
    @DisplayName("S1: a seat's second hire without continues starts a new session: no resume id is sent and its session is not the first's")
    void aSecondHireWithoutContinuesStartsANewSession() throws Exception {
        assumeTrue(!HostOS.current().isWindows(), "the stand-in brain is a Java program started through the host's java");
        String lead = "principal-q2-s1-" + System.nanoTime();

        JsonNode first = keptAnswerOf(hireAs(lead, 100, dir, hireArgs("Q2S1FIRST " + System.nanoTime(), dir)));
        JsonNode second = keptAnswerOf(hireAs(lead, 100, dir, hireArgs("Q2S1SECOND " + System.nanoTime(), dir)));

        String firstSession = first.path("brainSessionId").asText("");
        String secondSession = second.path("brainSessionId").asText("");
        assertAll(
            () -> assertFalse(firstSession.isEmpty(), "CONTROL: the first hire has no session: " + first),
            () -> assertFalse(secondSession.isEmpty(), "CONTROL: the second hire has no session: " + second),
            () -> assertNotEquals(firstSession, secondSession, "the second hire went on in the first one's session"),
            () -> assertEquals(List.of(), resumeIdsSent(), "a resume id was sent for a hire that named no continues"));
    }

    @Test
    @DisplayName("S2: a continues of a worker that ended at 220,000 of 256,000 context tokens starts a new session whose first prompt carries the record: the task and the last report")
    void aContinuesPastEightyPercentStartsANewSessionCarryingTheRecord() throws Exception {
        assumeTrue(!HostOS.current().isWindows(), "the stand-in brain is a Java program started through the host's java");
        Path work = Files.createDirectories(dir.resolve("work"));
        assertEquals(0, new ProcessBuilder("git", "init", "-q").directory(work.toFile()).start().waitFor(), "git init");
        String lead = "principal-q2-s2-" + System.nanoTime();
        JsonNode first = keptAnswerOf(hireAs(lead, 220_000, work, hireArgs("Q2S2TASK EDITS:1 " + System.nanoTime(), work)));
        String plan = first.path("plan").asText("");

        ObjectNode correction = JSON.createObjectNode().put("continues", plan).put("brief", "Q2S2CORRECTION put the second file right");
        JsonNode second = keptAnswerOf(hireAs(lead, 100, work, correction));

        String firstSession = first.path("brainSessionId").asText("");
        String secondSession = second.path("brainSessionId").asText("");
        String firstPrompt = firstPromptOf(secondSession);
        assertAll(
            () -> assertFalse(plan.isEmpty(), "CONTROL: the first hire kept no plan: " + first),
            () -> assertEquals(2, first.path("changedFiles").size(), "CONTROL: the first hire did not change two files: " + first.path("changedFiles")),
            () -> assertFalse(secondSession.isEmpty(), "the continuing hire has no session: " + second),
            () -> assertNotEquals(firstSession, secondSession, "the correction went on in the session of a worker past 80 % of its size"),
            () -> assertFalse(resumeIdsSent().contains(firstSession), "the worker's session was resumed: " + resumeIdsSent()),
            () -> assertTrue(firstPrompt.contains("Q2S2TASK"), "the first prompt of the new session does not carry the task: " + firstPrompt),
            () -> assertTrue(firstPrompt.contains(LAST_REPORT), "the first prompt of the new session does not carry the last report: " + firstPrompt),
            () -> assertTrue(firstPrompt.contains("Q2S2CORRECTION"), "the first prompt of the new session does not carry the correction: " + firstPrompt));
    }

    @Test
    @DisplayName("S3: a successor with fixes of a worker that reached its size gets the handover in its brief; another hire of the seat does not, and the handover is given once")
    void theHandoverGoesOnceToTheSuccessorWithFixes() throws Exception {
        assumeTrue(!HostOS.current().isWindows(), "the stand-in brain is a Java program started through the host's java");
        String lead = "principal-q2-s3-" + System.nanoTime();
        JsonNode worker = keptAnswerOf(hireAs(lead, 300_000, dir, hireArgs("Q2S3TASK EDITS:1 " + System.nanoTime(), dir)));
        String plan = worker.path("plan").asText("");

        JsonNode other = keptAnswerOf(hireAs(lead, 100, dir, hireArgs("Q2S3OTHER EDITS:1 " + System.nanoTime(), dir)));
        JsonNode successor = keptAnswerOf(hireAs(lead, 100, dir, fixing(plan, "Q2S3SUCCESSOR EDITS:1 " + System.nanoTime())));
        JsonNode again = keptAnswerOf(hireAs(lead, 100, dir, fixing(plan, "Q2S3AGAIN EDITS:1 " + System.nanoTime())));

        String otherPrompt = firstPromptOf(other.path("brainSessionId").asText(""));
        String successorPrompt = firstPromptOf(successor.path("brainSessionId").asText(""));
        String againPrompt = firstPromptOf(again.path("brainSessionId").asText(""));
        assertAll(
            () -> assertTrue(worker.has("replacement"), "CONTROL: the first worker did not reach its size: " + worker.path("limitReachedAt")),
            () -> assertTrue(otherPrompt.contains("Q2S3OTHER"), "CONTROL: the log holds no first prompt of the other hire: " + otherPrompt),
            () -> assertFalse(otherPrompt.contains("HANDOVER") || otherPrompt.contains(LAST_REPORT), "a hire with no fixes was given the handover: " + otherPrompt),
            () -> assertTrue(successorPrompt.contains("HANDOVER") && successorPrompt.contains(LAST_REPORT),
                "the successor with fixes was not given the handover: " + successorPrompt),
            () -> assertTrue(againPrompt.contains("Q2S3AGAIN"), "CONTROL: the log holds no first prompt of the second successor: " + againPrompt),
            () -> assertFalse(againPrompt.contains("HANDOVER") || againPrompt.contains(LAST_REPORT), "the handover was given a second time: " + againPrompt));
    }

    @Test
    @DisplayName("S4: a continues of a worker that ended at 150,000 of 256,000 context tokens goes on in the worker's own session: its brain session is resumed and the first prompt carries the correction and no record")
    void aContinuesAtOrBelowEightyPercentGoesOnInItsOwnSession() throws Exception {
        assumeTrue(!HostOS.current().isWindows(), "the stand-in brain is a Java program started through the host's java");
        Path work = Files.createDirectories(dir.resolve("work-s4"));
        assertEquals(0, new ProcessBuilder("git", "init", "-q").directory(work.toFile()).start().waitFor(), "git init");
        String lead = "principal-q2-s4-" + System.nanoTime();
        JsonNode worker = keptAnswerOf(hireAs(lead, 150_000, work, hireArgs("Q2S4TASK EDITS:1 " + System.nanoTime(), work)));
        String plan = worker.path("plan").asText("");

        ObjectNode correction = JSON.createObjectNode().put("continues", plan).put("brief", "Q2S4CORRECTION put the second file right");
        JsonNode second = keptAnswerOf(hireAs(lead, 100, work, correction));

        String workerSession = worker.path("brainSessionId").asText("");
        String secondSession = second.path("brainSessionId").asText("");
        String firstPrompt = promptsOf(secondSession);
        assertAll(
            () -> assertFalse(plan.isEmpty(), "CONTROL: the worker kept no plan: " + worker),
            () -> assertFalse(workerSession.isEmpty(), "CONTROL: the worker has no brain session: " + worker),
            () -> assertEquals(workerSession, secondSession, "the correction did not go on in the worker's own session"),
            () -> assertEquals(List.of(workerSession), resumeIdsSent(), "the resume id sent is not the worker's own session"),
            () -> assertTrue(firstPrompt.contains("Q2S4CORRECTION"), "the first prompt does not carry the correction: " + firstPrompt),
            () -> assertFalse(firstPrompt.contains(LAST_REPORT) || firstPrompt.contains("HANDOVER"), "the first prompt carries a record: " + firstPrompt));
    }

    // ---------------------------------------------------------------- the stand-in and the calls

    /** What the log of the stand-in holds as resume ids: one entry for each {@code session/load} it was sent, in order. */
    private List<String> resumeIdsSent() throws Exception {
        Path log = dir.resolve("loads.log");
        return Files.exists(log) ? Files.readAllLines(log).stream().filter(line -> !line.isBlank()).toList() : List.of();
    }

    /** The first {@code session/prompt} line the stand-in was sent for this session; empty when it was sent none. */
    private String firstPromptOf(String session) throws Exception {
        Path log = dir.resolve("prompts.log");
        if (session.isEmpty() || !Files.exists(log)) {
            return "";
        }
        return Files.readAllLines(log).stream().filter(line -> line.startsWith(session + "\t")).findFirst().orElse("");
    }

    /** Every {@code session/prompt} line the stand-in was sent for this session, joined with newlines; empty when it was sent none. */
    private String promptsOf(String session) throws Exception {
        Path log = dir.resolve("prompts.log");
        if (session.isEmpty() || !Files.exists(log)) {
            return "";
        }
        return Files.readAllLines(log).stream().filter(line -> line.startsWith(session + "\t")).collect(java.util.stream.Collectors.joining("\n"));
    }

    /** A hire of the cataloguer with the brief and a single clean gate, in the folder {@code work}. */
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

    /** The same hire as {@link #hireArgs}, naming the hire it corrects through {@code fixes}. */
    private JsonNode fixing(String plan, String brief) {
        return ((ObjectNode) hireArgs(brief, dir)).put("fixes", plan);
    }

    /**
     * Runs one call as the session of a chief engineer's own hire, as in production: the caller's id is registered as the plan id of a running
     * chief-engineer hire for as long as the call lasts, and is the client-supplied id a later hire of the same session is found by.
     */
    private static <T> T asLead(String id, java.util.function.Supplier<T> call) {
        CallerIdentity who = CallerIdentity.supplied(id);
        try (HireRegistry.Registration chief = HireRegistry.shared().begin("chief-engineer", "q2 session " + id, "", "", Optional.empty())) {
            HireRegistry.shared().planOpened(id);
            return who.speaking(call);
        }
    }

    /** Runs one call of the hire tool, whose stand-in brain reports {@code usedTokens} as its context size, as the session of {@code lead}. */
    private ToolResponse hireAs(String lead, long usedTokens, Path work, JsonNode arguments) throws Exception {
        HireTool tool = hireTool(usedTokens, work);
        return asLead(lead, () -> tool.execute(arguments));
    }

    /** A hire tool whose cataloguer brain is the stand-in ACP agent, reporting {@code usedTokens} as its context size. */
    private HireTool hireTool(long usedTokens, Path work) throws Exception {
        String brains = JSON.writeValueAsString(Map.of("claude-code", standInAcpProgram(usedTokens, work)));
        return new HireTool(host, artifacts, plans, () -> events, HireContinuationRuleTest::registry,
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

    /** One replacement in the stand-in's source, which must find its text exactly once so a change of the stand-in is seen. */
    private static String replaced(String text, String from, String to) {
        assertEquals(1, text.split(java.util.regex.Pattern.quote(from), -1).length - 1, "the stand-in's source changed shape at: " + from);
        return text.replace(from, to);
    }

    /**
     * The stand-in ACP agent with the context size its usage update reports set to {@code usedTokens}, two files written into {@code work} when a
     * brief says EDITS, a REPORT line ending its "edited" answer, and the two logs this test reads: {@code loads.log} and {@code prompts.log}.
     */
    private Map<String, Object> standInAcpProgram(long usedTokens, Path work) throws Exception {
        String text;
        try (InputStream in = HireContinuationRuleTest.class.getResourceAsStream("/test-resources/acp/FakeAcpAgent.java.txt")) {
            assertNotNull(in, "the stand-in ACP agent is not among the test resources");
            text = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        }
        text = replaced(text, "\\\"used\\\":100,", "\\\"used\\\":" + usedTokens + ",");
        String edits = "int edits = Integer.parseInt(text.substring(text.indexOf(\"EDITS:\")";
        text = replaced(text, edits, "Files.writeString(Path.of(System.getenv(\"FAKE_WORK\")).resolve(\"One.txt\"), \"1\");\n"
            + "            Files.writeString(Path.of(System.getenv(\"FAKE_WORK\")).resolve(\"Two.txt\"), \"2\");\n            " + edits);
        text = replaced(text, "Files.writeString(state.resolve(\"answered.marker\"), \"answered\");\n            chunk(session, \"edited\");",
            "Files.writeString(state.resolve(\"answered.marker\"), \"answered\");\n            chunk(session, \"edited\\nREPORT: " + LAST_REPORT + " the slice is done\");");
        String append = "java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.APPEND";
        text = replaced(text, "case \"session/load\" -> {", "case \"session/load\" -> {\n"
            + "                    Files.writeString(state.resolve(\"loads.log\"), field(line, \"sessionId\") + \"\\n\", " + append + ");");
        text = replaced(text, "static void prompt(String line, String id, Path state) throws Exception {",
            "static void prompt(String line, String id, Path state) throws Exception {\n"
            + "        Files.writeString(state.resolve(\"prompts.log\"), field(line, \"sessionId\") + \"\\t\" + line + \"\\n\", " + append + ");");
        Path source = dir.resolve("FakeAcpAgent.java");
        Files.writeString(source, text);
        Files.writeString(dir.resolve("cost"), "0.1");
        String java = Path.of(System.getProperty("java.home"), "bin", "java").toString();
        return Map.of("command", List.of(java, source.toString()), "env", Map.of("FAKE_ACP_STATE", dir.toString(), "FAKE_WORK", work.toString()));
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
