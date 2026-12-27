package org.jawata.mcp.tools;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.jawata.core.host.HostCommand;
import org.jawata.core.host.HostOS;
import org.jawata.core.host.HostProcessOutcome;
import org.jawata.core.host.HostProcesses;
import org.jawata.mcp.engine.SettingKeys;
import org.jawata.mcp.execution.HireRegistry;
import org.jawata.mcp.execution.Hirer;
import org.jawata.mcp.execution.SelfEndpoint;
import org.jawata.mcp.knowledge.ExperienceRetrieval.AreaMap;
import org.jawata.mcp.knowledge.H2ExperienceStore;
import org.jawata.mcp.knowledge.LearnerEventStore;
import org.jawata.mcp.learn.LearnerEvent;
import org.jawata.mcp.learn.PlanLedger;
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
 * One seat hires another, through the published tool (Sprint 28g S16, C16).
 *
 * <p>C16's first clause asks that the PM seat hires the cataloguer — <i>named hirer, named hired,
 * not a script</i> — and that the run goes end to end. What makes it meetable is that
 * {@code HiredRun.issue} finally has a production caller; until this tool existed it had seven and
 * every one was a test, filed as S16-5. These cases drive that caller.</p>
 *
 * <p><b>Not a script</b> is asserted the only way a unit test can assert it: the seat's OWN
 * frontmatter decides the brain, so the dialect under test is claude's and the stand-in must speak
 * claude's shape. A stand-in emitting the script dialect's declarations would read as zero tool
 * steps, which is how the sibling test in {@code org.jawata.mcp.execution} discovered that the spy
 * replaces the PROCESS and not the DIALECT.</p>
 */
class HireToolTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    /**
     * The cataloguer seat's real frontmatter, verbatim from {@code jawata-studio/seats/cataloguer.md}.
     *
     * <p>Verbatim on purpose: the clause is that a seat's own file IS the hire, so a fixture
     * paraphrasing it would prove the reader works on text shaped the way its author expected
     * rather than on what the product ships. The body is cut because {@code SeatHire} reads the
     * frontmatter and nothing else.</p>
     */
    private static final String CATALOGUER_SEAT = """
        ---
        name: cataloguer
        brain: claude-code
        model: claude-sonnet-5
        kind: code
        # tier justification (the product is a JUDGEMENT repeated many times — "what is this
        # member FOR" is the whole content, and a summary that restates the signature is
        # refused by the store's own gate, so a cheaper tier spends the run on rejections)
        effort: medium
        tools: [inspect, search_symbols, analyze, experience]
        gates: []
        ttl_secs: 900
        max_iterations: 1
        cost_budget_usd: 2.0
        max_tool_steps: 80
        ---
        You are the cataloguer seat.
        """;

    /** The same seat, switched to the brain that CANNOT be told which tools to attach. */
    /** A brain whose writes are held only by an instruction: the hire runs and its answer carries a warning. */
    private static final String CURSOR_SEAT_WITHOUT_OPT_IN = CATALOGUER_SEAT
        .replace("brain: claude-code", "brain: cursor")
        .replace("tools: [inspect, search_symbols, analyze, experience]",
            "tools: [inspect, search_symbols, analyze]");

    private static final String CURSOR_SEAT = CURSOR_SEAT_WITHOUT_OPT_IN
        .replace("brain: cursor", "brain: cursor\naccepts_uncontained_writes: true");

    private Path dir;
    private H2ExperienceStore store;
    private LearnerEventStore events;
    private RuntimeArtifactStore artifacts;
    private PlanLedger plans;
    private HostProcesses host;

    @BeforeEach
    void setUp() throws Exception {
        // Every case here hires a brain that is a shell script made executable with POSIX bits,
        // the same fixture as the sibling HiredRunProposesTest, and with the same reason in the
        // same words so one budget line in build/expected-aborts.windows covers both classes.
        assumeTrue(!HostOS.current().isWindows(), "the brain fixture is a POSIX shell script");
        dir = Files.createTempDirectory("jawata-hire-tool-");
        store = H2ExperienceStore.openMemory();
        events = new LearnerEventStore(store);
        artifacts = new RuntimeArtifactStore(dir.resolve("artifacts"));
        plans = new PlanLedger();
        host = new StandInOnlyHost(HostProcesses.system());
    }

    /** The brief every plain cataloguer hire in this class is given. */
    private static final String PANEL_BRIEF = "Describe every member of org.jawata.mcp.execution.";

    /**
     * A plain hire returns while it is still registered and finishes on the engine's thread. Wait for that cataloguer
     * hire to leave before the store is closed: closing it under the hire makes the journal retry for seconds, and the
     * hire stays registered for a later stop of the same seat and brief to count.
     */
    private static void untilThatHireHasLeft() throws InterruptedException {
        long until = System.nanoTime() + 8_000_000_000L;
        while (System.nanoTime() < until && HireRegistry.shared().nameOf("cataloguer", PANEL_BRIEF).isPresent()) {
            Thread.sleep(20);
        }
        if (HireRegistry.shared().nameOf("cataloguer", PANEL_BRIEF).isPresent()) {
            HireRegistry.shared().stopNaming("cataloguer", PANEL_BRIEF);
            until = System.nanoTime() + 3_000_000_000L;
            while (System.nanoTime() < until && HireRegistry.shared().nameOf("cataloguer", PANEL_BRIEF).isPresent()) {
                Thread.sleep(20);
            }
        }
    }

    @AfterEach
    void tearDown() throws Exception {
        untilThatHireHasLeft();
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

    /**
     * Starts a harmless stand-in instead of a real vendor CLI.
     *
     * <p>jawata-duplicate: the sibling of this class in {@code org.jawata.mcp.execution} holds the
     * same idea as a package-private nested class, and Java package access is not hierarchical, so
     * it cannot be reached from here. Promoting it to a shared test helper would edit a class whose
     * every assertion is already mutation-proved, to save fifteen lines — so the duplication is
     * declared rather than taken. A THIRD instance is when the shared helper pays for itself.</p>
     */
    private static final class StandsIn implements HostProcesses {

        private final HostProcesses real;
        private final HostCommand standIn;
        /** The argv the product ASKED to start, which the stand-in replaces. */
        private volatile List<String> asked = List.of();

        StandsIn(HostProcesses real, HostCommand standIn) {
            this.real = real;
            this.standIn = standIn;
        }

        List<String> asked() {
            return asked;
        }

        @Override
        public Process start(HostCommand command) throws IOException {
            this.asked = command.argv();
            return real.start(standIn);
        }

        @Override
        public HostProcessOutcome run(HostCommand command) throws InterruptedException {
            return real.run(command);
        }

        @Override
        public List<String> executableCandidates(String base) {
            return real.executableCandidates(base);
        }

        @Override
        public List<String> wrapperNames(String base) {
            return real.wrapperNames(base);
        }
    }

    /** Claude's own measured event shape: one turn with two tool uses, then the terminal cost. */
    private HostCommand aBrainThatAnswers() throws Exception {
        Path file = Files.createTempFile(dir, "brain-", ".sh");
        Files.writeString(file, """
            #!/bin/sh
            echo '{"type":"assistant","message":{"role":"assistant","content":[{"type":"text","text":"I catalogued the execution package."},{"type":"tool_use"},{"type":"tool_use"}]}}'
            echo '{"type":"result","result":"done","total_cost_usd":0.07}'
            """);
        Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rwxr-xr-x"));
        return HostCommand.of(file.toString());
    }

    private HireTool toolWith(HostProcesses processes, LearnerEventStore journal,
            ToolRegistry gates) {
        // WITH the resident's endpoint, as a resident serving HTTP has. A claude hire without one
        // is refused (S16-36); the case that pins that builds its tool without one on purpose.
        return new Finishing(processes, artifacts, plans, () -> journal, () -> gates,
            () -> new SelfEndpoint("http://127.0.0.1:1/mcp", "test-token"));
    }

    /** A host that fails the test if anything is spawned through it. */
    private HostProcesses aHostThatMustNotSpawn() {
        return new HostProcesses() {
            @Override
            public Process start(HostCommand command) {
                throw new AssertionError("a refused hire must not spawn a process: " + command);
            }

            @Override
            public HostProcessOutcome run(HostCommand command) throws InterruptedException {
                return host.run(command);
            }

            @Override
            public List<String> executableCandidates(String base) {
                return host.executableCandidates(base);
            }

            @Override
            public List<String> wrapperNames(String base) {
                return host.wrapperNames(base);
            }
        };
    }

    /**
     * A registry holding the gates the tests declare, each answering clean: a compile, and a test run. Phase 1b H2 (a) refuses a hire whose
     * declared check names a tool the engine does not have, so a test that declares a {@code run_tests} check needs one here.
     */
    private static ToolRegistry aRegistryWithACleanGate() {
        ToolRegistry registry = new ToolRegistry();
        registry.register(aCleanGate("compile_workspace"));
        registry.register(aCleanGate("run_tests"));
        return registry;
    }

    /** A gate fixture with this name, answering no errors. */
    private static Tool aCleanGate(String name) {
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

    private Path seatFile(String markdown) throws Exception {
        Path file = Files.createTempFile(dir, "seat-", ".md");
        Files.writeString(file, markdown);
        return file;
    }

    private JsonNode hireArgs(Path seat) {
        return hireArgs(seat, "cataloguer");
    }

    /** The worker seats of the signed tree: the engine refuses a worker's brief that carries no numbered instruction (28hb-19). */
    private static final java.util.Set<String> WORKER_SEATS = java.util.Set.of("developer", "senior-developer", "javadoc-writer", "test-writer", "tester");

    private JsonNode hireArgs(Path seat, String seatName) {
        return JSON.createObjectNode()
            .put("hirer", "chief-engineer")
            .put("seat", seatName)
            .put("seatFile", seat.toString())
            .put("brief", "Describe every member of org.jawata.mcp.execution." + (WORKER_SEATS.contains(seatName)
                ? "\n\nINSTRUCTION 1\nBUILD: a description of every member of org.jawata.mcp.execution\nTESTS: none; the stand-in writes nothing\n" : ""))
            .put("task", "describing the execution package")
            .put("workingDirectory", dir.toString())
            .set("steps", JSON.createArrayNode().add(
                JSON.createObjectNode().put("tool", "compile_workspace")
                    .set("arguments", JSON.createObjectNode())));
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> dataOf(ToolResponse response) {
        return (Map<String, Object>) response.getData();
    }

    /** The seat as filed, plus the one declaration under test: a check over its own answer. */
    private static final String SEAT_WITH_UPWARD_GATE = CATALOGUER_SEAT
        .replace("gates: []", "gates: []\nanswer_gates: [upward_message]");

    private static final String WHOLE_UPWARD_MESSAGE = """
        The brief is above.

        **Upward message**

        - **Fact.** The edit is not done.
        - **Cause.** This seat has no code-changing operation, which enforces the no-writing rule.
        - **Cost.** One hand-off of a three-call brief.
        """;

    /** A brain whose one answer is the given text, delivered the way claude's stream delivers it. */
    private HostCommand aBrainSaying(String text) throws Exception {
        Path file = Files.createTempFile(dir, "brain-", ".sh");
        String event = JSON.writeValueAsString(Map.of("type", "assistant", "message",
            Map.of("role", "assistant", "content", List.of(Map.of("type", "text", "text", text)))));
        Files.writeString(file, "#!/bin/sh\ncat <<'JAWATA_EVENT'\n" + event + "\nJAWATA_EVENT\n"
            + "echo '{\"type\":\"result\",\"result\":\"done\",\"total_cost_usd\":0.01}'\n");
        Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rwxr-xr-x"));
        return HostCommand.of(file.toString());
    }

    @Test
    @DisplayName("D13: an upward message missing its cost is refused by the seat's own gate, and the plan stops there")
    @SuppressWarnings("unchecked")
    void anUpwardMessageMissingItsCostIsRefusedByTheSeatsOwnGate() throws Exception {
        String noCost = WHOLE_UPWARD_MESSAGE.replaceAll("(?s)- \\*\\*Cost\\.\\*\\*.*", "");
        HireTool hire = toolWith(new StandsIn(host, aBrainSaying(noCost).withSeparateStderr()),
            events, aRegistryWithACleanGate());
        Map<String, Object> data = dataOf(hire.execute(hireArgs(seatFile(SEAT_WITH_UPWARD_GATE))));

        List<Map<String, Object>> gates = (List<Map<String, Object>>) data.get("gates");
        assertAll(
            () -> assertEquals(Boolean.FALSE, data.get("complete"), String.valueOf(data)),
            () -> assertEquals(2, data.get("stepsDeclared"),
                "the seat's check is a step of the plan, ahead of the hirer's compile gate"),
            () -> assertEquals(List.of("answer_gate:upward_message"),
                gates.stream().map(g -> g.get("tool")).toList(),
                "the plan stopped at the refused message: the compile gate never ran"),
            () -> assertTrue(String.valueOf(data.get("answerGateRefusals")).contains("COST"),
                String.valueOf(data.get("answerGateRefusals"))));
    }

    @Test
    @DisplayName("D13, the control: the same message made whole passes its gate and the hirer's gate runs")
    @SuppressWarnings("unchecked")
    void aWholeUpwardMessagePassesTheSeatsOwnGate() throws Exception {
        HireTool hire = toolWith(
            new StandsIn(host, aBrainSaying(WHOLE_UPWARD_MESSAGE).withSeparateStderr()),
            events, aRegistryWithACleanGate());
        Map<String, Object> data = dataOf(hire.execute(hireArgs(seatFile(SEAT_WITH_UPWARD_GATE))));

        List<Map<String, Object>> gates = (List<Map<String, Object>>) data.get("gates");
        assertAll(
            () -> assertEquals(Boolean.TRUE, data.get("complete"), String.valueOf(data)),
            () -> assertEquals(List.of("answer_gate:upward_message", "compile_workspace"),
                gates.stream().map(g -> g.get("tool")).toList()),
            () -> assertEquals(List.of(), data.get("answerGateRefusals")));
    }

    @Test
    @DisplayName("Stage 27 (s): a hirer's step keeps the count it states when the seat adds its own answer gate ahead of it, so a search that must find nothing is held to it")
    @SuppressWarnings("unchecked")
    void aStepKeepsItsStatedCountBesideTheSeatsAnswerGate() throws Exception {
        ToolRegistry registry = new ToolRegistry();
        registry.register(new Tool() {
            @Override
            public String getName() {
                return "files";
            }

            @Override
            public String getDescription() {
                return "a search fixture that always finds one match";
            }

            @Override
            public Map<String, Object> getInputSchema() {
                return Map.of("type", "object", "properties", Map.of());
            }

            @Override
            public ToolResponse execute(JsonNode arguments) {
                return ToolResponse.success(Map.of("matches", List.of(Map.of("path", "plan.md", "line", 1, "text", "x"))));
            }
        });
        com.fasterxml.jackson.databind.node.ObjectNode args = (com.fasterxml.jackson.databind.node.ObjectNode) hireArgs(seatFile(SEAT_WITH_UPWARD_GATE));
        args.set("steps", JSON.createArrayNode().add(JSON.createObjectNode().put("tool", "files")
            .set("arguments", JSON.createObjectNode().put("action", "search"))));
        ((com.fasterxml.jackson.databind.node.ObjectNode) args.get("steps").get(0)).set("expect", JSON.createObjectNode().put("matches", 0));
        HireTool hire = toolWith(new StandsIn(host, aBrainSaying(WHOLE_UPWARD_MESSAGE).withSeparateStderr()), events, registry);
        Map<String, Object> data = dataOf(hire.execute(args));

        List<Map<String, Object>> gates = (List<Map<String, Object>>) data.get("gates");
        assertAll(
            () -> assertEquals(Boolean.FALSE, data.get("complete"), "THE CLAIM: a step that stated it must find nothing passed over a match: " + data),
            () -> assertEquals(List.of("answer_gate:upward_message", "files"), gates.stream().map(g -> g.get("tool")).toList(), String.valueOf(data)));
    }

    @Test
    @DisplayName("Stage 27 (o): a run's toolUse says how many of its declared steps ended with no passed gate, and says nothing when every gate passed")
    @SuppressWarnings("unchecked")
    void theToolUseCountsTheStepsWhoseGateDidNotPass() throws Exception {
        ToolRegistry failing = new ToolRegistry();
        failing.register(new Tool() {
            @Override
            public String getName() {
                return "compile_workspace";
            }

            @Override
            public String getDescription() {
                return "a gate fixture that answers two errors";
            }

            @Override
            public Map<String, Object> getInputSchema() {
                return Map.of("type", "object", "properties", Map.of());
            }

            @Override
            public ToolResponse execute(JsonNode arguments) {
                return ToolResponse.success(Map.of("errorCount", 2));
            }
        });
        Map<String, Object> open = dataOf(toolWith(new StandsIn(host, aBrainSaying(WHOLE_UPWARD_MESSAGE)), events, failing)
            .execute(hireArgs(seatFile(CATALOGUER_SEAT))));
        Map<String, Object> clean = dataOf(toolWith(new StandsIn(host, aBrainSaying(WHOLE_UPWARD_MESSAGE)), events, aRegistryWithACleanGate())
            .execute(hireArgs(seatFile(CATALOGUER_SEAT))));

        assertAll(
            () -> assertEquals(1, ((Map<String, Object>) open.get("toolUse")).get("stepsOpen"), "THE CLAIM: a step whose gate found errors was not counted as open: " + open.get("toolUse")),
            () -> assertFalse(((Map<String, Object>) clean.get("toolUse")).containsKey("stepsOpen"), "CONTROL: a run whose gate passed was shown a step with no passed gate: " + clean.get("toolUse")));
    }

    @Test
    @DisplayName("a seat that declares no answer gate is hired exactly as before: no extra step, no extra field")
    void aSeatWithNoAnswerGateIsUnchanged() throws Exception {
        HireTool hire = toolWith(new StandsIn(host, aBrainSaying(WHOLE_UPWARD_MESSAGE)),
            events, aRegistryWithACleanGate());
        Map<String, Object> data = dataOf(hire.execute(hireArgs(seatFile(CATALOGUER_SEAT))));

        assertAll(
            () -> assertEquals(1, data.get("stepsDeclared")),
            () -> assertFalse(data.containsKey("answerGateRefusals")));
    }

    /** A brain that makes exactly the named calls in one turn, then ends. */
    private HostCommand aBrainCalling(String... names) throws Exception {
        return aBrainOfferedThenCalling(null, names);
    }

    /**
     * As above, but the CLI first announces what it offers (claude's init event) — {@code offered}
     * is the JSON array text of tool names, or null to announce nothing.
     */
    private HostCommand aBrainOfferedThenCalling(String offered, String... names) throws Exception {
        StringBuilder blocks = new StringBuilder("{\"type\":\"text\",\"text\":\"working\"}");
        for (String name : names) {
            blocks.append(",{\"type\":\"tool_use\",\"name\":\"").append(name).append("\"}");
        }
        Path file = Files.createTempFile(dir, "brain-", ".sh");
        Files.writeString(file, "#!/bin/sh\n"
            + (offered == null ? "" : "echo '{\"type\":\"system\",\"subtype\":\"init\",\"tools\":"
                + offered + "}'\n")
            + "echo '{\"type\":\"assistant\",\"message\":{\"role\":"
            + "\"assistant\",\"content\":[" + blocks + "]}}'\n"
            + "echo '{\"type\":\"result\",\"result\":\"done\",\"total_cost_usd\":0.01}'\n");
        Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rwxr-xr-x"));
        return HostCommand.of(file.toString());
    }

    /** The clean-gate registry plus an operation the ENGINE flags as changing code. */
    private static ToolRegistry aRegistryWithAChangingOperation() {
        ToolRegistry registry = aRegistryWithACleanGate();
        registry.register(new Tool() {
            @Override
            public String getName() {
                return "extract";
            }

            @Override
            public String getDescription() {
                return "a code-changing fixture";
            }

            @Override
            public Map<String, Object> getInputSchema() {
                return Map.of("type", "object", "properties", Map.of());
            }

            @Override
            public ToolResponse execute(JsonNode arguments) {
                return ToolResponse.success(Map.of());
            }

            @Override
            public boolean isRevertible() {
                return true;
            }
        });
        return registry;
    }

    @Test
    @DisplayName("M11: a hire classifies the run's calls by the ENGINE's flag, and a zero that hides a shell or an unnamed call says it is incomplete")
    void aRunIsClassifiedByWhatTheEngineSays() throws Exception {
        // The brain calls a revertible engine operation (through the mcp__ prefix a vendor adds),
        // a registered read, a shell, and a name nothing classifies.
        HireTool hire = toolWith(new StandsIn(host,
                aBrainCalling("mcp__jawata-javata-dev__extract", "compile_workspace", "Bash",
                    "some_vendor_tool")),
            events, aRegistryWithAChangingOperation());
        Map<String, Object> dirty = dataOf(hire.execute(hireArgs(seatFile(CATALOGUER_SEAT))));

        // The CONTROL: the same seat, a brain that only reads.
        HireTool reader = toolWith(new StandsIn(host, aBrainCalling("compile_workspace")),
            events, aRegistryWithAChangingOperation());
        Map<String, Object> clean = dataOf(reader.execute(hireArgs(seatFile(CATALOGUER_SEAT))));

        assertAll(
            () -> assertEquals(List.of("mcp__jawata-javata-dev__extract"), dirty.get("codeChangingCalls")),
            () -> assertEquals(List.of("Bash"), dirty.get("shellCalls")),
            () -> assertEquals(List.of("some_vendor_tool"), dirty.get("unclassifiedCalls")),
            () -> assertEquals(Boolean.FALSE, dirty.get("performedNoCodeChangingOperation")),
            () -> assertEquals(Boolean.FALSE, dirty.get("noCodeChangeIsComplete")),
            () -> assertEquals(4, ((List<?>) dirty.get("toolsCalled")).size()),
            () -> assertEquals(Boolean.TRUE, clean.get("performedNoCodeChangingOperation")),
            () -> assertEquals(Boolean.TRUE, clean.get("noCodeChangeIsComplete"),
                "only the registered, non-revertible read: nothing hides behind the zero"),
            () -> assertEquals(List.of(), clean.get("codeChangingCalls")));
    }

    @Test
    @DisplayName("28h z129 (c): a hire's answer lists each call with the file or pattern its input named")
    void theAnswerNamesWhatEachCallLookedAt() throws Exception {
        // The text spliced in after a name gives that call an input, as the stream of a CLI brain carries it.
        HireTool hire = toolWith(new StandsIn(host,
                aBrainCalling("Read\",\"input\":{\"file_path\":\"/w/src/A.java\"},\"also\":\"",
                    "Grep\",\"input\":{\"pattern\":\"roundUp\",\"path\":\"/w/src\"},\"also\":\"", "compile_workspace")),
            events, aRegistryWithAChangingOperation());

        Map<String, Object> data = dataOf(hire.execute(hireArgs(seatFile(CATALOGUER_SEAT))));

        assertEquals(List.of("Read /w/src/A.java", "Grep roundUp /w/src", "compile_workspace"), data.get("callLines"), data.toString());
    }

    @Test
    @DisplayName("a brain whose CLI offered no built-in tools but which NAMED Write and Bash made attempts, not calls, and the zero is complete")
    void anAttemptAtAnUnofferedToolIsReportedAsAnAttemptNotACall() throws Exception {
        // MEASURED 2026-10-13: --tools "" gave init tools [] and the PM still named Write; the CLI
        // refused it, no file was written, and the record read "1 code-changing call(s)".
        HireTool refused = toolWith(new StandsIn(host,
                aBrainOfferedThenCalling("[\"compile_workspace\"]", "compile_workspace", "Write", "Bash")),
            events, aRegistryWithAChangingOperation());
        Map<String, Object> data = dataOf(refused.execute(hireArgs(seatFile(CATALOGUER_SEAT))));

        // THE CONTROL: the same three names with NO offer announced keep the old reading.
        HireTool silent = toolWith(new StandsIn(host,
                aBrainCalling("compile_workspace", "Write", "Bash")),
            events, aRegistryWithAChangingOperation());
        Map<String, Object> noOffer = dataOf(silent.execute(hireArgs(seatFile(CATALOGUER_SEAT))));

        assertAll(
            () -> assertEquals(List.of("compile_workspace"), data.get("toolsOffered")),
            () -> assertEquals(List.of("Write", "Bash"), data.get("attemptedButNotOffered")),
            () -> assertEquals(List.of(), data.get("codeChangingCalls")),
            () -> assertEquals(List.of(), data.get("shellCalls")),
            () -> assertEquals(Boolean.TRUE, data.get("performedNoCodeChangingOperation")),
            () -> assertEquals(Boolean.TRUE, data.get("noCodeChangeIsComplete"),
                String.valueOf(data.get("noCodeChangeIncompleteBecause"))),
            // The control: nothing announced, so a Write is a code change and a Bash is a shell.
            () -> assertEquals(List.of("Write"), noOffer.get("codeChangingCalls")),
            () -> assertEquals(List.of("Bash"), noOffer.get("shellCalls")),
            () -> assertEquals(List.of(), noOffer.get("attemptedButNotOffered")),
            () -> assertFalse(noOffer.containsKey("toolsOffered")));
    }

    /** A tool that WRITES with no undo: not revertible, but it changes code. */
    private static ToolRegistry aRegistryWithAWriterThatHasNoUndo() {
        ToolRegistry registry = aRegistryWithACleanGate();
        registry.register(new Tool() {
            @Override
            public String getName() {
                return "format";
            }

            @Override
            public String getDescription() {
                return "a writer with no undo";
            }

            @Override
            public Map<String, Object> getInputSchema() {
                return Map.of("type", "object", "properties", Map.of());
            }

            @Override
            public ToolResponse execute(JsonNode arguments) {
                return ToolResponse.success(Map.of());
            }

            @Override
            public boolean changesCode() {
                return true;
            }
        });
        return registry;
    }

    @Test
    @DisplayName("M11: a tool that writes with NO undo is code-changing, which the revertible flag cannot say")
    void aWriterWithNoUndoIsStillCodeChanging() throws Exception {
        HireTool hire = toolWith(new StandsIn(host,
                aBrainCalling("mcp__jawata-javata-dev__format")),
            events, aRegistryWithAWriterThatHasNoUndo());
        Map<String, Object> data = dataOf(hire.execute(hireArgs(seatFile(CATALOGUER_SEAT))));

        assertAll(
            () -> assertEquals(List.of("mcp__jawata-javata-dev__format"), data.get("codeChangingCalls"),
                "format is not revertible; reading that flag as 'changes code' classed it read-only"),
            () -> assertEquals(Boolean.FALSE, data.get("performedNoCodeChangingOperation")),
            () -> assertEquals(Boolean.FALSE, data.get("noCodeChangeIsComplete")));
    }

    @Test
    @DisplayName("M11: a brain whose dialect does not show every call is never reported as a complete zero")
    void aDialectThatDoesNotShowEveryCallIsNeverComplete() throws Exception {
        HireTool hire = toolWith(new StandsIn(host, aBrainCalling("compile_workspace")),
            events, aRegistryWithACleanGate());
        Map<String, Object> cursor = dataOf(hire.execute(hireArgs(seatFile(CURSOR_SEAT))));
        Map<String, Object> claude = dataOf(hire.execute(hireArgs(seatFile(CATALOGUER_SEAT))));

        assertAll(
            () -> assertEquals(List.of(), cursor.get("codeChangingCalls")),
            () -> assertEquals(Boolean.FALSE, cursor.get("noCodeChangeIsComplete"),
                "cursor's stream was never measured on a run that uses tools"),
            () -> assertTrue(String.valueOf(cursor.get("noCodeChangeIncompleteBecause"))
                .contains("does not show every call"), String.valueOf(cursor)),
            () -> assertEquals(Boolean.TRUE, claude.get("noCodeChangeIsComplete"),
                "the control: the same run through the dialect that was measured"),
            () -> assertEquals(List.of(), claude.get("noCodeChangeIncompleteBecause")));
    }

    @Test
    @DisplayName("M11: a run that did not end on its own is not a complete zero, whatever its calls were")
    void aRunThatFailedIsNotAComplete() throws Exception {
        Path file = Files.createTempFile(dir, "brain-", ".sh");
        Files.writeString(file, "#!/bin/sh\necho '{\"type\":\"assistant\",\"message\":{\"role\":"
            + "\"assistant\",\"content\":[{\"type\":\"tool_use\",\"name\":\"compile_workspace\"}]}}'\n"
            + "echo 'the brain fell over here' >&2\n"
            + "exit 3\n");
        Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rwxr-xr-x"));
        // Stderr kept APART, as a real hire starts it: the stand-in replaces the whole command, so
        // without this the line below is merged into stdout and never reaches the stderr reader.
        HireTool hire = toolWith(
            new StandsIn(host, HostCommand.of(file.toString()).withSeparateStderr()),
            events, aRegistryWithACleanGate());
        Map<String, Object> data = dataOf(hire.execute(hireArgs(seatFile(CATALOGUER_SEAT))));

        assertAll(
            () -> assertEquals(Boolean.FALSE, data.get("cleanExit")),
            () -> assertEquals(3, data.get("exitCode"),
                "a cleanExit of false must say WHY: the exit status is in the answer, not only in"
                    + " a record file a cleanup can remove"),
            () -> assertTrue(String.valueOf(data.get("stderrTail")).contains("the brain fell over here"),
                "and the last of what it said on stderr"),
            () -> assertEquals(List.of(), data.get("codeChangingCalls")),
            () -> assertEquals(Boolean.FALSE, data.get("noCodeChangeIsComplete"),
                "the calls seen were all reads, but the run did not end cleanly"),
            () -> assertTrue(String.valueOf(data.get("noCodeChangeIncompleteBecause"))
                .contains("did not end on its own"), String.valueOf(data)));
    }

    @Test
    @DisplayName("M11: a line the reader could not parse may have held a call, so the zero is not complete")
    void anUnreadableLineMakesTheZeroIncomplete() throws Exception {
        Path file = Files.createTempFile(dir, "brain-", ".sh");
        Files.writeString(file, "#!/bin/sh\necho 'this is not json at all'\n"
            + "echo '{\"type\":\"assistant\",\"message\":{\"role\":\"assistant\",\"content\":"
            + "[{\"type\":\"tool_use\",\"name\":\"compile_workspace\"}]}}'\n"
            + "echo '{\"type\":\"result\",\"result\":\"done\",\"total_cost_usd\":0.01}'\n");
        Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rwxr-xr-x"));
        HireTool hire = toolWith(new StandsIn(host, HostCommand.of(file.toString())),
            events, aRegistryWithACleanGate());
        Map<String, Object> data = dataOf(hire.execute(hireArgs(seatFile(CATALOGUER_SEAT))));

        assertAll(
            () -> assertEquals(Boolean.TRUE, data.get("cleanExit"), "premise: the run ended on its own"),
            () -> assertEquals(List.of(), data.get("codeChangingCalls")),
            () -> assertEquals(Boolean.FALSE, data.get("noCodeChangeIsComplete")),
            () -> assertTrue(String.valueOf(data.get("noCodeChangeIncompleteBecause"))
                .contains("could not be read"), String.valueOf(data)));
    }

    @Test
    @DisplayName("S12 (D9): a seat hired by someone other than its parent in the signed tree is refused before any brain starts")
    void aSeatIsHiredByItsParentOnly() throws Exception {
        StandsIn processes = new StandsIn(host, aBrainThatAnswers());
        HireTool hire = toolWith(processes, events, aRegistryWithACleanGate());
        ObjectNode args = (ObjectNode) hireArgs(seatFile(CATALOGUER_SEAT));
        args.put("hirer", "pm");

        ToolResponse response = hire.execute(args);

        assertAll(
            () -> assertFalse(response.isSuccess(), "the pm is not the cataloguer's parent"),
            () -> assertEquals("PRECONDITION_NOT_MET", response.getError().getCode()),
            () -> assertTrue(response.getError().getMessage().contains("chief-engineer"),
                "the refusal names the seat that does hire it: " + response.getError().getMessage()),
            () -> assertTrue(processes.asked().isEmpty(), "nothing was started: " + processes.asked()));
    }

    @Test
    @DisplayName("28h z25: a hire made from a running developer's own session that names the chief engineer as its hirer is refused before any brain starts; the same call from a caller nobody registered is judged as before")
    void aHirerThatIsNotTheCallerIsRefused() throws Exception {
        HireRegistry hires = HireRegistry.shared();
        try (HireRegistry.Registration developer = hires.begin("developer", "z25-tool-brief", "", "", Optional.empty())) {
            hires.planOpened("plan-z25-tool");
            StandsIn asTheDeveloper = new StandsIn(host, aBrainThatAnswers());
            ObjectNode claimed = (ObjectNode) hireArgs(seatFile(CATALOGUER_SEAT));
            claimed.put("hirer", "chief-engineer");

            HireTool developersTool = toolWith(asTheDeveloper, events, aRegistryWithACleanGate());
            HireTool strangersTool = toolWith(new StandsIn(host, aBrainThatAnswers()), events, aRegistryWithACleanGate());

            ToolResponse refused = org.jawata.mcp.models.CallerIdentity.supplied("plan-z25-tool").speaking(() -> developersTool.execute(claimed));
            ToolResponse guest = org.jawata.mcp.models.CallerIdentity.supplied("z25-nobody-registered").speaking(() -> strangersTool.execute(claimed));
            ObjectNode asMain = (ObjectNode) hireArgs(seatFile(CATALOGUER_SEAT.replace("name: cataloguer", "name: pm")), "pm");
            asMain.put("hirer", "main").put("boardFile", dir.resolve("z25-guest-sprint-plan.md").toString());
            HireTool mainTool = hireOnABrainThatTakesTurns(host);
            ToolResponse guestAsMain = org.jawata.mcp.models.CallerIdentity.supplied("z25-nobody-registered").speaking(() -> mainTool.execute(asMain));
            ToolResponse noIdentity = toolWith(new StandsIn(host, aBrainThatAnswers()), events, aRegistryWithACleanGate()).execute(claimed);

            assertAll(
                () -> assertFalse(refused.isSuccess(), "a developer's session was let hire as the chief engineer"),
                () -> assertEquals("PRECONDITION_NOT_MET", refused.getError().getCode()),
                () -> assertTrue(refused.getError().getMessage().contains("developer") && refused.getError().getMessage().contains("chief-engineer"),
                    "the refusal names both seats: " + refused.getError().getMessage()),
                () -> assertTrue(asTheDeveloper.asked().isEmpty(), "nothing was started: " + asTheDeveloper.asked()),
                () -> assertFalse(guest.isSuccess(), "a session nobody registered was let hire as the chief engineer"),
                () -> assertEquals("PRECONDITION_NOT_MET", codeOf(guest)),
                () -> assertTrue(guestAsMain.isSuccess(), "CONTROL: a session nobody registered, saying it is main, was refused: " + guestAsMain.getError()),
                () -> assertTrue(noIdentity.isSuccess(), "CONTROL: a call with no session at all, such as the person's own script, was refused: " + noIdentity.getError()));
        }
    }

    @Test
    @DisplayName("28h z26: a second pm for a sprint plan file a running pm already holds is refused naming the running one; a pm for another plan file, a pm with no plan file and another seat for the same file are not")
    void aSecondPmForTheSameSprintIsRefused() throws Exception {
        HireRegistry hires = HireRegistry.shared();
        String sprint = dir.resolve("z26-sprint-plan.md").toString();
        String otherSprint = dir.resolve("z26-other-sprint-plan.md").toString();
        String pmSeat = CATALOGUER_SEAT.replace("name: cataloguer", "name: pm");
        try (HireRegistry.Registration firstPm = hires.begin("pm", "z26 the first pm", "", "", Optional.empty())) {
            hires.planOpened("plan-z26-first-pm");
            assertTrue(firstPm.claim(List.of(hires.sprintClaim(sprint))).isEmpty(), "the running pm could not take its own sprint");

            ObjectNode same = (ObjectNode) hireArgs(seatFile(pmSeat), "pm");
            same.put("hirer", "main").put("boardFile", sprint);
            List<List<String>> startedForTheSecond = new java.util.ArrayList<>();
            ToolResponse refused = hireOnABrainThatTakesTurns(aHostRecording(startedForTheSecond, false)).execute(same);

            ObjectNode other = (ObjectNode) hireArgs(seatFile(pmSeat), "pm");
            other.put("hirer", "main").put("boardFile", otherSprint);
            ToolResponse anotherSprint = hireOnABrainThatTakesTurns(host).execute(other);

            ObjectNode none = (ObjectNode) hireArgs(seatFile(pmSeat), "pm");
            none.put("hirer", "main");
            ToolResponse noPlanFile = hireOnABrainThatTakesTurns(host).execute(none);

            ObjectNode developer = (ObjectNode) hireArgs(seatFile(CATALOGUER_SEAT.replace("name: cataloguer", "name: developer")), "developer");
            developer.put("boardFile", sprint);
            ToolResponse notAPm = toolWith(new StandsIn(host, aBrainThatAnswers()), events, aRegistryWithACleanGate()).execute(developer);

            assertAll(
                () -> assertFalse(refused.isSuccess(), "a second pm was let run the same sprint"),
                () -> assertEquals("CLAIM_REFUSED", refused.getError().getCode()),
                () -> assertTrue(refused.getError().getMessage().contains("pm"), "the refusal names the running pm: " + refused.getError().getMessage()),
                () -> assertTrue(startedForTheSecond.isEmpty(), "nothing was started: " + startedForTheSecond),
                () -> assertFalse("CLAIM_REFUSED".equals(codeOf(anotherSprint)), "CONTROL: a pm for another sprint was refused by the sprint claim"),
                () -> assertFalse("CLAIM_REFUSED".equals(codeOf(noPlanFile)), "CONTROL: a pm with no plan file was refused by the sprint claim"),
                () -> assertFalse("CLAIM_REFUSED".equals(codeOf(notAPm)), "CONTROL: a seat that is not a pm was refused by the sprint claim"));
        }
    }

    @Test
    @DisplayName("28h z26: a pm hired with no plan file is refused saying to name one, so no pm starts for a few fixes outside a sprint plan; a pm that names one and a developer that does not are not refused for it")
    void aPmWithNoPlanFileIsRefused() throws Exception {
        String pmSeat = CATALOGUER_SEAT.replace("name: cataloguer", "name: pm");
        ObjectNode none = (ObjectNode) hireArgs(seatFile(pmSeat), "pm");
        none.put("hirer", "main");
        List<List<String>> started = new java.util.ArrayList<>();
        ToolResponse refused = hireOnABrainThatTakesTurns(aHostRecording(started, false)).execute(none);

        ObjectNode named = (ObjectNode) hireArgs(seatFile(pmSeat), "pm");
        named.put("hirer", "main").put("boardFile", dir.resolve("z26-named-sprint-plan.md").toString());
        ToolResponse withPlanFile = hireOnABrainThatTakesTurns(host).execute(named);

        ObjectNode developer = (ObjectNode) hireArgs(seatFile(CATALOGUER_SEAT.replace("name: cataloguer", "name: developer")), "developer");
        ToolResponse notAPm = toolWith(new StandsIn(host, aBrainThatAnswers()), events, aRegistryWithACleanGate()).execute(developer);

        assertAll(
            () -> assertFalse(refused.isSuccess(), "a pm with no plan file was let start"),
            () -> assertEquals("PRECONDITION_NOT_MET", codeOf(refused)),
            () -> assertTrue(String.valueOf(refused.getError().getMessage()).contains("boardFile"), "the refusal says what to name: " + refused.getError().getMessage()),
            () -> assertTrue(started.isEmpty(), "nothing was started: " + started),
            () -> assertFalse("PRECONDITION_NOT_MET".equals(codeOf(withPlanFile)), "CONTROL: a pm that names its plan file was refused for it"),
            () -> assertFalse("PRECONDITION_NOT_MET".equals(codeOf(notAPm)), "CONTROL: a developer with no plan file was refused for it"));
    }

    private static String codeOf(ToolResponse response) {
        return response.isSuccess() ? "" : response.getError().getCode();
    }

    @Test
    @DisplayName("S18a (D51): a seat file that declares another parent moves the seat in the tree: the new parent hires it and the signed parent no longer does")
    void aSeatFileThatDeclaresAnotherParentMovesTheSeat() throws Exception {
        String moved = CATALOGUER_SEAT.replaceFirst("---\n", "---\nparent: pm\nrole: reviewer\n");
        java.nio.file.Path file = seatFile(moved);

        StandsIn byTheOldParent = new StandsIn(host, aBrainThatAnswers());
        ObjectNode old = (ObjectNode) hireArgs(file);
        old.put("hirer", "chief-engineer");
        ToolResponse refused = toolWith(byTheOldParent, events, aRegistryWithACleanGate()).execute(old);

        ObjectNode fresh = (ObjectNode) hireArgs(file);
        fresh.put("hirer", "pm");
        ToolResponse allowed = toolWith(new StandsIn(host, aBrainThatAnswers()), events, aRegistryWithACleanGate()).execute(fresh);

        assertAll(
            () -> assertFalse(refused.isSuccess(), "the signed parent no longer hires the cataloguer"),
            () -> assertTrue(refused.getError().getMessage().contains("its hirer is pm"), refused.getError().getMessage()),
            () -> assertTrue(byTheOldParent.asked().isEmpty(), "nothing was started: " + byTheOldParent.asked()),
            () -> assertTrue(allowed.isSuccess(), String.valueOf(allowed.getError())));
    }

    @Test
    @DisplayName("S18a (D51): a seat tree that breaks a rule is refused as a whole: the hire goes by the signed tree and its answer names the broken rule")
    void aRefusedTreeIsNamedInTheHireAnswer() throws Exception {
        // The fixture's own tools line is replaced (with two such lines the file's last one wins). The registry here publishes no
        // code-changing tool, so the broken rule is the brain's own editor Write in a lead's list, which needs none.
        String lead = CATALOGUER_SEAT.replaceFirst("(?m)^tools:.*$", "tools: [Write]").replaceFirst("---\n", "---\nparent: pm\nrole: lead\n");
        assertTrue(lead.contains("tools: [Write]"), "premise: the fixture has a tools line to replace");
        ObjectNode args = (ObjectNode) hireArgs(seatFile(lead));
        args.put("hirer", "chief-engineer");

        ToolResponse response = toolWith(new StandsIn(host, aBrainThatAnswers()), events, aRegistryWithACleanGate()).execute(args);

        assertTrue(response.isSuccess(), "the signed tree is in force, and by it the chief engineer hires the cataloguer: " + response.getError());
        assertTrue(String.valueOf(dataOf(response).get("seatTreeRefused")).contains("'Write', a tool that changes code"), String.valueOf(dataOf(response)));
    }

    @Test
    @DisplayName("S18a (D51): a lead that lists a tool the engine publishes as changing code is refused on the hire path itself, and the answer names it")
    void aLeadListingTheEnginesCodeChangingToolIsRefused() throws Exception {
        ToolRegistry registry = aRegistryWithACleanGate();
        registry.register(new Tool() {
            @Override
            public String getName() {
                return "rename_symbol";
            }

            @Override
            public String getDescription() {
                return "a code-changing tool fixture";
            }

            @Override
            public Map<String, Object> getInputSchema() {
                return Map.of("type", "object", "properties", Map.of());
            }

            @Override
            public boolean changesCode() {
                return true;
            }

            @Override
            public ToolResponse execute(JsonNode arguments) {
                return ToolResponse.success(Map.of());
            }
        });
        // The fixture's own tools line is replaced: with two such lines the file's last one would win and this would test nothing.
        String lead = CATALOGUER_SEAT.replaceFirst("(?m)^tools:.*$", "tools: [rename_symbol]").replaceFirst("---\n", "---\nparent: pm\nrole: lead\n");
        assertTrue(lead.contains("tools: [rename_symbol]"), "premise: the fixture has a tools line to replace");
        ObjectNode args = (ObjectNode) hireArgs(seatFile(lead));
        args.put("hirer", "chief-engineer");

        ToolResponse response = toolWith(new StandsIn(host, aBrainThatAnswers()), events, registry).execute(args);

        assertTrue(response.isSuccess(), String.valueOf(response.getError()));
        String refused = String.valueOf(dataOf(response).get("seatTreeRefused"));
        assertTrue(refused.contains("'rename_symbol', a tool that changes code"), refused);
    }

    @Test
    @DisplayName("S12 (D9), the control: a name the signed tree does not know is neither refused nor vouched for by it")
    void aHirerOutsideTheTreeIsNotRefusedByIt() throws Exception {
        HireTool hire = toolWith(new StandsIn(host, aBrainThatAnswers()), events, aRegistryWithACleanGate());
        ObjectNode args = (ObjectNode) hireArgs(seatFile(CATALOGUER_SEAT));
        args.put("hirer", "a-person-at-the-keyboard");

        ToolResponse response = hire.execute(args);

        assertTrue(response.isSuccess(), String.valueOf(response.getError()));
    }

    /** The failing twin of the clean gate: it answers, and finds one error, so a hire that declares it cannot be complete. */
    private static ToolRegistry aRegistryWithAFailingGate() {
        ToolRegistry registry = new ToolRegistry();
        registry.register(new Tool() {
            @Override
            public String getName() {
                return "compile_workspace";
            }

            @Override
            public String getDescription() {
                return "a gate fixture that finds one error";
            }

            @Override
            public Map<String, Object> getInputSchema() {
                return Map.of("type", "object", "properties", Map.of());
            }

            @Override
            public ToolResponse execute(JsonNode arguments) {
                return ToolResponse.success(Map.of("errorCount", 1));
            }
        });
        return registry;
    }

    /** A folder holding one seat file per name, each named for its seat, as the studio keeps them side by side. */
    private Path seatsBeside(String... names) throws Exception {
        Path folder = Files.createTempDirectory(dir, "seats-");
        for (String name : names) {
            Files.writeString(folder.resolve(name + ".md"), CATALOGUER_SEAT);
        }
        return folder;
    }

    private ObjectNode hiringAs(String seatName, Path seatFile) {
        // through the helper that knows the seat, so a worker's brief carries its numbered instruction (28hb-19)
        return (ObjectNode) hireArgs(seatFile, seatName);
    }

    @Test
    @DisplayName("28h z137: a developer hire that fails its gate hires nobody; its answer says where the work goes, for the lead to judge")
    void aFailedDeveloperHireHiresNobodyAndSaysWhereItsWorkGoes() throws Exception {
        Path seats = seatsBeside("developer", "senior-developer");
        HireTool hire = toolWith(new StandsIn(host, aBrainThatAnswers()), events, aRegistryWithAFailingGate());
        List<HireRegistry.Event> ended = new java.util.concurrent.CopyOnWriteArrayList<>();
        Runnable unsubscribe = HireRegistry.shared().subscribe(event -> {
            if ("finished".equals(event.kind())) {
                ended.add(event);
            }
        });
        Map<String, Object> first;
        try {
            first = dataOf(hire.execute(hiringAs("developer", seats.resolve("developer.md"))));
        } finally {
            unsubscribe.run();
        }

        assertAll(
            () -> assertEquals(Boolean.FALSE, first.get("complete"), "the hire failed its gate"),
            () -> assertTrue(ended.stream().noneMatch(event -> "senior-developer".equals(event.seat())),
                "the engine hired the senior developer by itself: " + ended),
            () -> assertTrue(!first.containsKey("escalation"), "the answer still carries a hire of the engine's own: " + first.get("escalation")),
            () -> assertEquals("senior-developer", first.get("escalatesTo"), "the lead is not told where this seat's work goes: " + first.keySet()));
    }

    @Test
    @DisplayName("28h z137: a developer hire that passes its gate still says where the work goes, because the lead judges the return; a seat that goes nowhere says nothing")
    void onlyASeatThatGoesSomewhereSaysWhere() throws Exception {
        Path developers = seatsBeside("developer", "senior-developer");
        Path others = seatsBeside("cataloguer", "senior-developer");
        HireTool passing = toolWith(new StandsIn(host, aBrainThatAnswers()), events, aRegistryWithACleanGate());
        HireTool failing = toolWith(new StandsIn(host, aBrainThatAnswers()), events, aRegistryWithAFailingGate());

        Map<String, Object> developer = dataOf(passing.execute(hiringAs("developer", developers.resolve("developer.md"))));
        Map<String, Object> cataloguer = dataOf(failing.execute(hiringAs("cataloguer", others.resolve("cataloguer.md"))));

        assertAll(
            () -> assertEquals("senior-developer", developer.get("escalatesTo"), String.valueOf(developer.keySet())),
            () -> assertTrue(!cataloguer.containsKey("escalatesTo"), "CONTROL: a seat whose work goes nowhere names a seat: " + cataloguer.get("escalatesTo")));
    }

    @Test
    @DisplayName("28h z137: a hire that corrects an earlier one is counted as the next attempt at the same task, so the lead can see the second useless return")
    void aHireThatCorrectsAnEarlierOneIsTheNextAttempt() throws Exception {
        Path seats = seatsBeside("developer", "senior-developer");
        HireTool hire = toolWith(new StandsIn(host, aBrainThatAnswers()), events, aRegistryWithACleanGate());
        Path developer = seats.resolve("developer.md");

        Map<String, Object> first = dataOf(hire.execute(hiringAs("developer", developer)));
        Map<String, Object> second = dataOf(hire.execute(hiringAs("developer", developer).put("fixes", String.valueOf(first.get("plan")))));
        Map<String, Object> third = dataOf(hire.execute(hiringAs("developer", developer).put("fixes", String.valueOf(second.get("plan")))));

        assertAll(
            () -> assertTrue(!first.containsKey("attempt"), "CONTROL: a hire that corrects nothing is numbered: " + first.get("attempt")),
            () -> assertEquals(2, second.get("attempt"), String.valueOf(second.keySet())),
            () -> assertEquals(3, third.get("attempt"), String.valueOf(third.keySet())));
    }

    @Test
    @DisplayName("C16: the PM seat hires the cataloguer end to end, and the record names both")
    void thePmSeatHiresTheCataloguer() throws Exception {
        HireTool hire = toolWith(new StandsIn(host, aBrainThatAnswers()), events,
            aRegistryWithACleanGate());

        ToolResponse response = hire.execute(hireArgs(seatFile(CATALOGUER_SEAT)));

        assertTrue(response.isSuccess(), String.valueOf(response.getError()));
        Map<String, Object> data = dataOf(response);
        assertAll(
            // NAMED HIRER, NAMED HIRED — C16's own words, and the two a record without them
            // cannot attribute a run to anyone.
            () -> assertEquals("chief-engineer", data.get("hirer")),
            () -> assertEquals("cataloguer", data.get("hired")),
            // NOT A SCRIPT: the stand-in spoke claude's shape and claude's reader counted it, which
            // only happens if the dialect came from the seat's own frontmatter.
            () -> assertEquals(2, data.get("toolSteps"),
                "two tool_use blocks, read by the brain the SEAT chose"),
            () -> assertEquals(0.07, data.get("costUsd"),
                "claude is the one brain of four that publishes a dollar cost"),
            // THE GATES RAN, and each row says whether it ANSWERED as well as what it counted.
            () -> assertEquals(1, ((List<?>) data.get("gates")).size()),
            () -> assertEquals(Boolean.TRUE,
                ((Map<?, ?>) ((List<?>) data.get("gates")).get(0)).get("answered")),
            () -> assertEquals(0L,
                ((Map<?, ?>) ((List<?>) data.get("gates")).get(0)).get("errorCount")),
            () -> assertEquals(1, data.get("stepsPassed")),
            () -> assertEquals(Boolean.TRUE, data.get("complete")),
            // THE RESULT IS JOURNALLED, and the record is a file a human opens rather than a blob
            // in this answer — so what a reader reads and what the journal points at cannot drift.
            () -> assertTrue(Files.exists(Path.of((String) data.get("record"))),
                "the record a human reads is on disk at the path the response gives"),
            () -> assertTrue(data.get("artifactId") instanceof String id && !id.isBlank()),
            () -> assertTrue(data.get("plan") instanceof String plan && !plan.isBlank()),
            // AND THE SEAT'S BRAIN CAN BE TOLD WHICH TOOLS, which is the other half of the clause
            // the cursor case below exercises.
            () -> assertEquals(Boolean.TRUE, data.get("toolsSettableByTheHirer")));
    }

    @Test
    @DisplayName("S10 (D18): a hire given the plan file draws the board itself once its gates have run, so the file says what the ledger says without anyone calling plan_board; a hire given none touches no file")
    void aHireDrawsTheBoardIntoThePlanFileItWasGiven() throws Exception {
        HireTool hire = toolWith(new StandsIn(host, aBrainThatAnswers()), events, aRegistryWithACleanGate());
        Path plan = dir.resolve("s-plan.md");
        String frame = "# Plan\n\n<!-- board:begin -->\nhand written\n<!-- board:end -->\n\nAfter.\n";
        Files.writeString(plan, frame);

        dataOf(hire.execute(hireArgs(seatFile(CATALOGUER_SEAT))));
        assertEquals(frame, Files.readString(plan), "a hire given no plan file wrote one");

        com.fasterxml.jackson.databind.node.ObjectNode args =
            ((com.fasterxml.jackson.databind.node.ObjectNode) hireArgs(seatFile(CATALOGUER_SEAT))).put("boardFile", plan.toString());
        Map<String, Object> data = dataOf(hire.execute(args));

        String text = Files.readString(plan);
        assertTrue(text.contains("| " + data.get("plan") + " | closed | 1 of 1 | 0 compile_workspace: passed |"), text);
        assertTrue(text.startsWith("# Plan\n\n<!-- board:begin -->\n") && text.endsWith("<!-- board:end -->\n\nAfter.\n"), text);
        org.junit.jupiter.api.Assertions.assertFalse(text.contains("hand written"), "the old text between the markers stayed");
    }

    @Test
    @DisplayName("C16: the result is JOURNALLED — a row is read back, not a record file inspected")
    void theRunLandsInTheJournal() throws Exception {
        // THE CLAUSE THIS CLASS COULD NOT PREVIOUSLY FAIL ON. The evidence the C16 record CITED
        // for "result journalled" was a probe asserting proposal.md exists on disk — which is the
        // ARTIFACT, a different thing — a counter in another script literally named `journalled`
        // that incremented on the tool's own success flag, and a javadoc. None of the three reads
        // a journal row, and `HiredRun` appends inside a try whose catch swallows, so a journal
        // that threw still returned a successful proposal.
        //
        // AN EARLIER VERSION OF THIS COMMENT WENT ON TO CLAIM "nothing in the repository reddened
        // if the append stopped happening", AND THAT WAS FALSE WHEN WRITTEN. A C16 audit found it:
        // `HiredRunProposesTest.oneHiredRunEndToEnd` has asserted the same row delta against a
        // real store since before this class existed — confirmed at revision 7d791453, where it
        // reads `countByKind().getOrDefault(KIND_HIRED_RUN, 0L)` under the message "one row for
        // one run". The repository did redden; the record's evidence could not.
        //
        // So what this case adds is narrower and still worth having: that assertion drives
        // `HiredRun.issue` DIRECTLY, and this one drives the published `hire` tool — the
        // production caller, which nothing covered.
        HireTool hire = toolWith(new StandsIn(host, aBrainThatAnswers()), events,
            aRegistryWithACleanGate());

        // BEFORE, so the assertion is about THIS run and not about a store that happened to hold
        // a row already.
        long hiredRunsBefore = events.countByKind().getOrDefault(LearnerEvent.KIND_HIRED_RUN, 0L);
        long totalBefore = events.totalEvents();

        ToolResponse response = hire.execute(hireArgs(seatFile(CATALOGUER_SEAT)));
        assertTrue(response.isSuccess(), String.valueOf(response.getError()));

        assertAll(
            () -> assertEquals(hiredRunsBefore + 1,
                events.countByKind().getOrDefault(LearnerEvent.KIND_HIRED_RUN, 0L),
                "one hired-run row landed in the journal, counted from the store itself"),
            () -> assertEquals(totalBefore + 1, events.totalEvents()),
            // AND THE WRITE REALLY SUCCEEDED. The store counts its own failures, so a row that
            // threw on the way in would leave the count above unchanged AND this non-zero — two
            // different failures that must not be read as one.
            () -> assertEquals(0, events.failedWrites(),
                "and no journal write failed, which the store counts for itself"));

        // What the row SAYS is the next case's: this one counts, and a count cannot tell a row
        // carrying the wrong artifact from the right one (S16-27).
    }

    @Test
    @DisplayName("S16-27: the run's journal row is READ BACK and says which brain, which artifact and how far the plan got")
    void theRunsOwnRowSaysWhatTheRunWas() throws Exception {
        // The journal used to publish `append` and three counters and NO ROW-LEVEL READ, so the
        // case above could assert "a row of this kind landed" and never "the row says which brain,
        // which artifact and how far it got" — which `HiredRun` writes and nobody could read back.
        HireTool hire = toolWith(new StandsIn(host, aBrainThatAnswers()), events,
            aRegistryWithACleanGate());

        Map<String, Object> data = dataOf(hire.execute(hireArgs(seatFile(CATALOGUER_SEAT))));
        String plan = (String) data.get("plan");

        // FROM THE STORE, by the identity the run was written under: the reading a human or a
        // later tool has, knowing nothing about how this run went.
        List<LearnerEvent> rows = events.eventsOfSession(plan).orElseThrow(
            () -> new AssertionError("the journal could not be read back at all"));
        assertEquals(1, rows.size(), "one row for one run: " + rows);
        LearnerEvent row = rows.get(0);
        JsonNode detail = JSON.readTree(row.detailJson());
        assertAll(
            () -> assertEquals(LearnerEvent.KIND_HIRED_RUN, row.kind()),
            () -> assertEquals("claude-code", row.tool(),
                "the brain the seat's own file chose, which defaults to Claude Code"),
            () -> assertEquals(data.get("artifactId"), detail.path("artifactId").asText(),
                "the artifact the run wrote, which the answer names too"),
            () -> assertEquals(data.get("stepsPassed"), detail.path("stepsPassed").asInt(),
                "how far the plan got"),
            () -> assertEquals(data.get("stepsDeclared"), detail.path("ofSteps").asInt(),
                "out of how many steps"),
            // D48: a review's row says which vendor's agent (the brain column above) and which model gave it.
            () -> assertEquals("claude-sonnet-5", detail.path("model").asText(), "the model the seat's own file asked for"),
            // 28h item (c): what a cost view or a choice of model reads from the row, besides the model and the tokens above.
            () -> assertEquals(data.get("hired"), detail.path("seat").asText(), "which seat ran, so a cost can be read per seat"),
            () -> assertEquals(data.get("hirer"), detail.path("hirer").asText(), "who hired it, so the hires of one issuer can be summed"),
            // Stage 24 (D55): the first name the hire was given is in the answer and in the row, the same one.
            () -> org.junit.jupiter.api.Assertions.assertTrue(data.get("name") instanceof String name && !name.isBlank(), "the answer carries no first name: " + data),
            () -> assertEquals(data.get("name"), detail.path("name").asText(), "the row names the hire differently from the answer"),
            () -> org.junit.jupiter.api.Assertions.assertTrue(detail.path("elapsedMs").isNumber() && detail.path("elapsedMs").asLong() >= 0,
                "how long the brain ran: " + detail),
            // The stand-in brain always reports a cost, so the answer shows one and the row carries the same figure;
            // the case of a brain that sends none (absent, never 0) is HiredRunProposesTest's.
            () -> org.junit.jupiter.api.Assertions.assertTrue(data.containsKey("costUsd"), "the answer shows the cost the brain sent: " + data),
            () -> org.junit.jupiter.api.Assertions.assertTrue(detail.hasNonNull("costUsd"), "the row carries it: " + detail),
            () -> assertEquals(((Number) data.get("costUsd")).doubleValue(), detail.path("costUsd").asDouble(), 1e-9, "the cost the answer shows"));

        // AND THE HIRER IS TOLD, in the answer it already reads, what the journal holds — so
        // "journalled" is something the run's answer shows rather than something a caller assumes.
        @SuppressWarnings("unchecked")
        Map<String, Object> shown = (Map<String, Object>) data.get("journalRow");
        assertAll(
            () -> assertEquals("landed", data.get("journal"), String.valueOf(data.get("journalBasis"))),
            () -> assertEquals(row.tool(), shown.get("brain")),
            () -> assertEquals(data.get("artifactId"),
                ((Map<?, ?>) shown.get("detail")).get("artifactId")));
    }

    @Test
    @DisplayName("28h item (b): a hire made with fixes names the hire it corrects in its answer and its journal row, and a hire without it names none")
    void aFixHireNamesTheHireItCorrects() throws Exception {
        HireTool hire = toolWith(new StandsIn(host, aBrainThatAnswers()), events, aRegistryWithACleanGate());
        com.fasterxml.jackson.databind.node.ObjectNode withFix = (com.fasterxml.jackson.databind.node.ObjectNode) hireArgs(seatFile(CATALOGUER_SEAT));
        withFix.put("fixes", "plan-earlier");

        Map<String, Object> fixData = dataOf(hire.execute(withFix));
        Map<String, Object> plainData = dataOf(hire.execute(hireArgs(seatFile(CATALOGUER_SEAT))));
        JsonNode fixRow = JSON.readTree(events.eventsOfSession((String) fixData.get("plan")).orElseThrow().get(0).detailJson());
        JsonNode plainRow = JSON.readTree(events.eventsOfSession((String) plainData.get("plan")).orElseThrow().get(0).detailJson());

        assertAll(
            () -> assertEquals("plan-earlier", fixData.get("fixes"), "the answer names the hire it corrects"),
            () -> assertEquals("plan-earlier", fixRow.path("fixes").asText(), "and so does the journal row: " + fixRow),
            () -> org.junit.jupiter.api.Assertions.assertFalse(plainData.containsKey("fixes"), "a hire that corrects nothing names nothing"),
            () -> org.junit.jupiter.api.Assertions.assertFalse(plainRow.hasNonNull("fixes"), "and its row carries none: " + plainRow));
    }

    @Test
    @DisplayName("FX-E1d: a hire issued with fixes leaves the lead's accepted-with-fix on the plan it corrects")
    void aFixHireLeavesTheLeadsJudgementOnThePlanItCorrects() throws Exception {
        HireTool hire = toolWith(new StandsIn(host, aBrainThatAnswers()), events, aRegistryWithACleanGate());
        com.fasterxml.jackson.databind.node.ObjectNode withFix = (com.fasterxml.jackson.databind.node.ObjectNode) hireArgs(seatFile(CATALOGUER_SEAT));
        withFix.put("fixes", "plan-fxe1d-lead");

        dataOf(hire.execute(withFix));

        java.util.Optional<org.jawata.mcp.execution.Judgement> kept = HireRegistry.shared().judgementOf("plan-fxe1d-lead");
        assertAll(
            () -> assertTrue(kept.isPresent(), "the plan the hire corrects was not judged"),
            () -> assertEquals(org.jawata.mcp.execution.Judgement.By.LEAD, kept.orElseThrow().by()),
            () -> assertEquals("accepted-with-fix", kept.orElseThrow().word()));
    }

    @Test
    @DisplayName("FX-E1d: a second hire with the same fixes leaves the judgement as it was and tells no second event")
    void aSecondFixHireJudgesNothingMore() throws Exception {
        HireTool hire = toolWith(new StandsIn(host, aBrainThatAnswers()), events, aRegistryWithACleanGate());
        java.util.List<String> heard = new java.util.concurrent.CopyOnWriteArrayList<>();
        Runnable listening = HireRegistry.shared().subscribe(event -> {
            if ("judged".equals(event.kind())) {
                heard.add(event.planId());
            }
        });
        try {
            for (int times = 0; times < 2; times++) {
                com.fasterxml.jackson.databind.node.ObjectNode withFix = (com.fasterxml.jackson.databind.node.ObjectNode) hireArgs(seatFile(CATALOGUER_SEAT));
                withFix.put("fixes", "plan-fxe1d-twice");
                dataOf(hire.execute(withFix));
            }
        } finally {
            listening.run();
        }
        assertAll(
            () -> assertEquals(java.util.List.of("plan-fxe1d-twice"), heard, "the judgement was told more or less than once"),
            () -> assertEquals("accepted-with-fix", HireRegistry.shared().judgementOf("plan-fxe1d-twice").orElseThrow().word()));
    }

    @Test
    @DisplayName("FX-E1d: a hire issued without fixes judges nothing")
    void aHireWithoutFixesJudgesNothing() throws Exception {
        HireTool hire = toolWith(new StandsIn(host, aBrainThatAnswers()), events, aRegistryWithACleanGate());
        java.util.List<String> heard = new java.util.concurrent.CopyOnWriteArrayList<>();
        Runnable listening = HireRegistry.shared().subscribe(event -> {
            if ("judged".equals(event.kind())) {
                heard.add(event.planId());
            }
        });
        // the plan named "null" is judged by the tests above that pass String.valueOf of a plan their earlier hire did not answer, so it is compared before and after
        java.util.Optional<org.jawata.mcp.execution.Judgement> nullPlanBefore = HireRegistry.shared().judgementOf("null");
        try {
            dataOf(hire.execute(hireArgs(seatFile(CATALOGUER_SEAT))));
        } finally {
            listening.run();
        }
        // a hire already judged is not judged again, so what a hire without fixes judged (under the blank or the text of a missing id) is looked for too
        assertAll(
            () -> assertTrue(heard.isEmpty(), "a hire that corrects nothing judged " + heard),
            () -> assertTrue(HireRegistry.shared().judgementOf("").isEmpty(), "a hire that corrects nothing judged the blank plan"),
            () -> assertEquals(nullPlanBefore, HireRegistry.shared().judgementOf("null"), "a hire that corrects nothing changed the judgement of the plan named null"));
    }

    @Test
    @DisplayName("28h item (c): a hire that carries out another hire's instructions names that hire as its parent in its journal row, and a hire that carries out none names none")
    void aHireIssuedFromAnotherNamesItsParentInItsRow() throws Exception {
        HireTool hire = toolWith(new StandsIn(host, aBrainThatAnswers()), events, aRegistryWithACleanGate());
        com.fasterxml.jackson.databind.node.ObjectNode issued = (com.fasterxml.jackson.databind.node.ObjectNode) hireArgs(seatFile(CATALOGUER_SEAT));
        issued.put("instructionsFrom", "plan-issuer");

        Map<String, Object> issuedData = dataOf(hire.execute(issued));
        Map<String, Object> plainData = dataOf(hire.execute(hireArgs(seatFile(CATALOGUER_SEAT))));
        JsonNode issuedRow = JSON.readTree(events.eventsOfSession((String) issuedData.get("plan")).orElseThrow().get(0).detailJson());
        JsonNode plainRow = JSON.readTree(events.eventsOfSession((String) plainData.get("plan")).orElseThrow().get(0).detailJson());

        assertAll(
            () -> assertEquals("plan-issuer", issuedRow.path("parent").asText(), "the row names the hire whose instructions it carried out: " + issuedRow),
            () -> assertFalse(plainRow.hasNonNull("parent"), "a hire that carries out no instructions names no parent: " + plainRow));
    }

    @Test
    @DisplayName("S16-36: a claude hire with no resident endpoint is refused BEFORE anything is spawned")
    void aClaudeHireWithNoEndpointIsRefusedBeforeItSpawns() throws Exception {
        // The stdio resident has no endpoint to hand the brain, and without one the claude CLI
        // keeps the machine's own MCP servers, settings and hooks: measured $2.26 for a one-word
        // answer, and --tools "" (the editors-absent containment) is only sent WITH an endpoint.
        // An unbounded hire is refused rather than run and reported.
        HireTool hire = new Finishing(aHostThatMustNotSpawn(), artifacts, plans,
            () -> events, () -> aRegistryWithACleanGate());

        ToolResponse response = hire.execute(hireArgs(seatFile(CATALOGUER_SEAT)));

        assertAll(
            () -> assertFalse(response.isSuccess()),
            () -> assertEquals("PRECONDITION_NOT_MET", response.getError().getCode()),
            () -> assertTrue(response.getError().getMessage().contains("endpoint"),
                response.getError().getMessage()),
            () -> assertEquals(0L, events.countByKind().getOrDefault(LearnerEvent.KIND_HIRED_RUN, 0L),
                "and nothing was journalled, because nothing ran"));
    }

    @Test
    @DisplayName("S17: what the hire tool answers is kept for the agent face, a refusal included, because a brain may echo back nothing but success")
    void theAnswerOfEveryHireIsKeptForTheAgentFace() throws Exception {
        HireTool hire = new Finishing(aHostThatMustNotSpawn(), artifacts, plans,
            () -> events, () -> aRegistryWithACleanGate());
        JsonNode args = hireArgs(seatFile(CATALOGUER_SEAT));

        ToolResponse response = hire.execute(args);

        JsonNode kept = org.jawata.mcp.execution.HireRegistry.shared().answerOf(args.path("seat").asText(), args.path("brief").asText()).orElse(null);
        assertFalse(response.isSuccess());
        assertTrue(kept != null, "the refused hire's answer was not kept");
        assertFalse(kept.path("cleanExit").asBoolean(true), kept.toString());
        assertEquals(response.getError().getMessage(), kept.path("error").asText(), kept.toString());
    }

    @Test
    @DisplayName("28h z39: a hire the signed tree refuses is kept as refused by the engine and names the seat to hire through, beside the cleanExit and error it always carried")
    void aHireRefusedByTheTreeIsKeptAsRefusedByTheEngineNamingItsParent() throws Exception {
        HireTool hire = new Finishing(aHostThatMustNotSpawn(), artifacts, plans, () -> events, () -> aRegistryWithACleanGate());
        ObjectNode args = (ObjectNode) hireArgs(seatFile(CATALOGUER_SEAT.replace("name: cataloguer", "name: test-manager")), "test-manager");
        args.put("hirer", "main").put("brief", "z39 (a) main hires the test manager");

        ToolResponse response = hire.execute(args);

        JsonNode kept = HireRegistry.shared().answerOf("test-manager", args.path("brief").asText()).orElse(null);
        assertFalse(response.isSuccess());
        assertTrue(response.getError().getMessage().contains("its hirer is pm"), response.getError().getMessage());
        assertTrue(kept != null, "the refused hire's answer was not kept");
        assertAll(
            () -> assertTrue(kept.path("refusedByEngine").asBoolean(false), kept.toString()),
            () -> assertEquals("pm", kept.path("hireThrough").asText(""), kept.toString()),
            () -> assertFalse(kept.path("cleanExit").asBoolean(true), kept.toString()),
            () -> assertEquals(response.getError().getMessage(), kept.path("error").asText(), kept.toString()));
    }

    @Test
    @DisplayName("28h z39: a hire refused for another reason before any brain started is kept as refused by the engine and names no parent")
    void aHireRefusedForAnotherReasonBeforeABrainIsKeptAsRefusedWithNoParent() throws Exception {
        HireTool hire = new Finishing(aHostThatMustNotSpawn(), artifacts, plans, () -> events, () -> aRegistryWithACleanGate());
        ObjectNode args = (ObjectNode) hireArgs(seatFile(CATALOGUER_SEAT));
        args.put("brief", "z39 (b) a claude hire with no endpoint");

        ToolResponse response = hire.execute(args);

        JsonNode kept = HireRegistry.shared().answerOf("cataloguer", args.path("brief").asText()).orElse(null);
        assertFalse(response.isSuccess());
        assertTrue(response.getError().getMessage().contains("endpoint"), response.getError().getMessage());
        assertTrue(kept != null, "the refused hire's answer was not kept");
        assertAll(
            () -> assertTrue(kept.path("refusedByEngine").asBoolean(false), kept.toString()),
            () -> assertFalse(kept.has("hireThrough"), "a refusal that is not the tree's names no parent: " + kept),
            () -> assertFalse(kept.path("cleanExit").asBoolean(true), kept.toString()));
    }

    @Test
    @DisplayName("28h z39, the control: a hire whose brain started and then ended in an error is kept as failed and is not marked refused by the engine")
    void aHireWhoseBrainStartedAndFailedIsKeptWithoutBeingMarkedRefused() throws Exception {
        String brief = "z39 (c) a brain that started and was stopped";
        Path started = dir.resolve("brain-started-z39");
        HireTool background = plainToolWithSettings(new StandsIn(host, aBrainThatBlocks(started)), Map.of());
        Map<String, Object> opened = dataOf(background.execute(hireWithBrief(seatFile(CATALOGUER_SEAT), brief)));
        for (int i = 0; i < 200 && !Files.exists(started); i++) {
            Thread.sleep(50);
        }
        assertTrue(Files.exists(started), "the brain never started");

        HireRegistry.shared().stopTree(String.valueOf(opened.get("hireId")), null);

        JsonNode kept = null;
        for (int i = 0; i < 200 && kept == null; i++) {
            kept = HireRegistry.shared().answerOf("cataloguer", brief).orElse(null);
            if (kept == null) {
                Thread.sleep(100);
            }
        }
        JsonNode answer = kept;
        assertTrue(answer != null, "the stopped hire's answer was not kept");
        assertAll(
            () -> assertFalse(answer.path("cleanExit").asBoolean(true), answer.toString()),
            () -> assertFalse(answer.has("refusedByEngine"), "a hire whose brain started was marked refused: " + answer));
    }

    @Test
    @DisplayName("28h z56: a seat with no opt-in line, stored on a brain whose writes are held only by an INSTRUCTION, is hired: the person's stored choice is the consent")
    void aStoredChoiceOfAnInstructionOnlyBrainIsTheConsent() throws Exception {
        HireTool hire = toolWith(new StandsIn(host, aBrainThatAnswers()), events, aRegistryWithACleanGate());

        ToolResponse response = hire.execute(hireArgs(seatFile(CURSOR_SEAT_WITHOUT_OPT_IN)));
        Map<String, Object> data = dataOf(response);

        assertAll(
            () -> assertTrue(response.isSuccess(), "a stored choice of Cursor was refused for a missing opt-in line: " + response.getError()),
            () -> assertEquals("INSTRUCTION", data.get("writeContainmentBasis"),
                "the answer still says the writes were held only by an instruction, so the record does not claim a bound that is not there"),
            () -> assertEquals(1L, events.countByKind().getOrDefault(LearnerEvent.KIND_HIRED_RUN, 0L), "and the hire ran and was journalled"));
    }

    @Test
    @DisplayName("architect F1: with the seat's opt-in the same hire runs, and its answer states the basis it ran on")
    void theOptInRunsAndTheAnswerStatesTheBasis() throws Exception {
        HireTool hire = toolWith(new StandsIn(host, aBrainThatAnswers()), events,
            aRegistryWithACleanGate());

        Map<String, Object> data = dataOf(hire.execute(hireArgs(seatFile(CURSOR_SEAT))));

        assertAll(
            () -> assertEquals("INSTRUCTION", data.get("writeContainmentBasis")),
            () -> assertTrue(String.valueOf(data.get("writeContainment")).contains("INSTRUCTION"),
                String.valueOf(data.get("writeContainment"))));
    }

    @Test
    @DisplayName("R7: a hire whose brain wrote a file in a git working directory answers with the change as text, beside the file names")
    void theAnswerCarriesTheChangeAsText() throws Exception {
        host.run(HostCommand.of(List.of("git", "init", "-q")).in(dir));
        Path brain = Files.createTempFile(dir, "brain-", ".sh");
        Files.writeString(brain, "#!/bin/sh\necho written > '" + dir.resolve("proposed.txt") + "'\n"
            + "echo '{\"type\":\"result\",\"result\":\"done\",\"total_cost_usd\":0.01}'\n");
        Files.setPosixFilePermissions(brain, PosixFilePermissions.fromString("rwxr-xr-x"));
        HireTool hire = toolWith(new StandsIn(host, HostCommand.of(brain.toString())), events, aRegistryWithACleanGate());

        Map<String, Object> data = dataOf(hire.execute(hireArgs(seatFile(CURSOR_SEAT))));

        assertAll(
            () -> assertTrue(String.valueOf(data.get("changedFiles")).contains("proposed.txt"), String.valueOf(data.get("changedFiles"))),
            () -> assertTrue(String.valueOf(data.get("changes")).contains("path=proposed.txt")
                && String.valueOf(data.get("changes")).contains("newText=written"), String.valueOf(data.get("changes"))),
            // a file the census had no entry for was clean when the run began: the answer says so, because a rejected proposal puts back only
            // such a file (a link of the take-back the agent's own tests cannot see, since they hand it the answer as written text)
            () -> assertTrue(String.valueOf(data.get("changes")).contains("cleanBefore=true"), String.valueOf(data.get("changes"))));
    }

    @Test
    @DisplayName("REL44-6: the hire hides the engine's code-changing tools from claude, except the ones a seat that changes code names")
    void aHiredClaudeIsNotOfferedTheEnginesCodeChangingToolsTheSeatDidNotAskFor() throws Exception {
        StandsIn spy = new StandsIn(host, aBrainThatAnswers());
        HireTool hire = toolWith(spy, events, aRegistryWithAChangingOperation());

        hire.execute(hireArgs(seatFile(CATALOGUER_SEAT)));
        List<String> argv = spy.asked();
        int hidden = argv.indexOf("--disallowedTools");

        // THE CONTROL: a seat that says it changes code and names the changing tool itself keeps it.
        StandsIn spy2 = new StandsIn(host, aBrainThatAnswers());
        toolWith(spy2, events, aRegistryWithAChangingOperation()).execute(hireArgs(seatFile(
            CATALOGUER_SEAT.replace("tools: [inspect,", "tools: [extract, inspect, Edit,"))));

        // ... and one that does NOT say so loses it even though its list names it (architect watch, C10:
        // the seat answers for what it may change, so a tool list cannot grant it).
        StandsIn spy3 = new StandsIn(host, aBrainThatAnswers());
        toolWith(spy3, events, aRegistryWithAChangingOperation()).execute(hireArgs(seatFile(
            CATALOGUER_SEAT.replace("tools: [inspect,", "tools: [extract, inspect,"))));

        assertAll(
            // a seat that names a changing tool is shown it, whether or not it edits: the list is the only input (the changes_code flag is gone)
            () -> assertFalse(spy3.asked().indexOf("--disallowedTools") >= 0
                    && spy3.asked().lastIndexOf("mcp__jawata__extract") > spy3.asked().indexOf("--disallowedTools"),
                "a seat that names a changing tool hides it: " + spy3.asked()),
            () -> assertTrue(spy3.asked().contains("mcp__jawata__extract"),
                "a seat that names a changing tool is shown it: " + spy3.asked()),
            () -> assertTrue(hidden >= 0, "the changing fixture 'extract' is hidden: " + argv),
            () -> assertEquals("mcp__jawata__extract", argv.get(hidden + 1), argv.toString()),
            () -> assertFalse(argv.contains("mcp__jawata__compile_workspace")
                    && argv.indexOf("mcp__jawata__compile_workspace") > hidden,
                "a read-only tool is not hidden: " + argv),
            () -> assertFalse(spy2.asked().contains("--disallowedTools"),
                "a seat declared as changing code keeps the tool it names: " + spy2.asked()));
    }

    @Test
    @DisplayName("architect F1: a brain contained by a mechanism needs no opt-in")
    void aMechanismContainedBrainNeedsNoOptIn() throws Exception {
        HireTool hire = toolWith(new StandsIn(host, aBrainThatAnswers()), events,
            aRegistryWithACleanGate());

        Map<String, Object> data = dataOf(hire.execute(hireArgs(seatFile(
            CATALOGUER_SEAT.replace("brain: claude-code", "brain: codex")))));

        assertEquals("MECHANISM", data.get("writeContainmentBasis"));
    }

    /** The one warning a hire of this seat's brain must carry when its writes are not refused by a mechanism, built from the brain's real dialect. */
    private static String theWarningFor(String seatText) {
        org.jawata.mcp.execution.BrainDialect dialect = org.jawata.mcp.execution.SeatHire.read(seatText).dialect(null, List.of());
        return "writes are not refused by a mechanism on " + dialect.name() + ": " + dialect.writeContainment().report()
            + "; the hire runs and the files it changed are listed in changedFiles";
    }

    /**
     * The sentence a hire of a seat that must not write carries after the brain's own warning (28h-bugfixes 2d, C27-51), made from the
     * seat file and the brain's real dialect, the way the hire makes it.
     */
    private static String theSeatWarningFor(String seatText) {
        org.jawata.mcp.execution.SeatHire seat = org.jawata.mcp.execution.SeatHire.read(seatText);
        return org.jawata.mcp.execution.SeatWriteWarning.of(seat.seat(), seat.editsFiles(), seat.brain().label(),
            seat.dialect(null, List.of()).writeContainment()).orElseThrow(() -> new AssertionError("the seat is not one that must not write: " + seatText));
    }

    @Test
    @DisplayName("28h Stage 28 (f) and C27-51: a hire on Cursor of a seat that must not write answers with the warning that its writes are not refused by a mechanism and the seat's own; a hire on a contained brain answers with none")
    void aHireOnCursorAnswersWithTheBrainsWarningAndTheSeatsOwn() throws Exception {
        Map<String, Object> cursor = dataOf(toolWith(new StandsIn(host, aBrainThatAnswers()), events, aRegistryWithACleanGate())
            .execute(hireArgs(seatFile(CURSOR_SEAT))));
        Map<String, Object> contained = dataOf(toolWith(new StandsIn(host, aBrainThatAnswers()), events, aRegistryWithACleanGate())
            .execute(hireArgs(seatFile(CATALOGUER_SEAT.replace("brain: claude-code", "brain: codex")))));

        assertAll(
            () -> assertEquals(List.of(theWarningFor(CURSOR_SEAT), theSeatWarningFor(CURSOR_SEAT)), cursor.get("warnings"), "the answer: " + cursor),
            () -> assertFalse(contained.containsKey("warnings"), "a contained brain was warned about: " + contained));
    }

    @Test
    @DisplayName("C27-51: a seat that must not write, hired on a brain whose writes only an instruction holds back, has the warning in its warnings and in seatWriteWarning, and the hire still runs")
    void aSeatThatMustNotWriteOnAnInstructionBrainIsWarnedAndStillRuns() throws Exception {
        StandsIn spy = new StandsIn(host, aBrainThatAnswers());

        Map<String, Object> data = dataOf(toolWith(spy, events, aRegistryWithACleanGate()).execute(hireArgs(seatFile(CURSOR_SEAT))));

        org.jawata.mcp.execution.SeatHire seat = org.jawata.mcp.execution.SeatHire.read(CURSOR_SEAT);
        Object warned = data.get("seatWriteWarning");
        assertAll(
            () -> assertFalse(spy.asked().isEmpty(), "the stand-in brain was not started: the warning stopped the hire"),
            () -> assertEquals("I catalogued the execution package.", data.get("answer"), "the hire did not run to its answer: " + data),
            () -> assertTrue(warned instanceof Map, "seatWriteWarning is not an object: " + data),
            () -> assertEquals("cataloguer", ((Map<?, ?>) warned).get("seat")),
            () -> assertEquals(seat.brain().label(), ((Map<?, ?>) warned).get("brain")),
            () -> assertEquals(seat.dialect(null, List.of()).writeContainment().basis().name(), ((Map<?, ?>) warned).get("basis")),
            () -> assertEquals(theSeatWarningFor(CURSOR_SEAT), ((Map<?, ?>) warned).get("text")),
            () -> assertTrue(((List<?>) data.get("warnings")).contains(((Map<?, ?>) warned).get("text")),
                "the sentence is not in the warnings list: " + data.get("warnings")));
    }

    @Test
    @DisplayName("C27-51: the same seat on a brain a mechanism contains has neither the sentence nor seatWriteWarning")
    void theSameSeatOnAMechanismBrainHasNeitherTheSentenceNorTheMember() throws Exception {
        Map<String, Object> data = dataOf(toolWith(new StandsIn(host, aBrainThatAnswers()), events, aRegistryWithACleanGate())
            .execute(hireArgs(seatFile(CATALOGUER_SEAT.replace("brain: claude-code", "brain: codex")))));

        assertAll(
            () -> assertFalse(data.containsKey("seatWriteWarning"), "a contained brain was warned about: " + data),
            () -> assertFalse(data.containsKey("warnings"), "a contained brain has warnings: " + data));
    }

    @Test
    @DisplayName("C27-51: a seat that may write (its tools hold an own editor) has no seatWriteWarning, whatever holds the brain back")
    void aSeatThatMayWriteHasNoSeatWriteWarning() throws Exception {
        String mayWrite = CURSOR_SEAT.replace("tools: [inspect, search_symbols, analyze]", "tools: [inspect, search_symbols, analyze, Edit]");

        Map<String, Object> data = dataOf(toolWith(new StandsIn(host, aBrainThatAnswers()), events, aRegistryWithACleanGate())
            .execute(hireArgs(seatFile(mayWrite))));

        assertAll(
            () -> assertFalse(data.containsKey("seatWriteWarning"), "a seat that may write was warned about: " + data),
            () -> assertEquals(List.of(theWarningFor(mayWrite)), data.get("warnings"), "only the brain's own warning is owed: " + data));
    }

    @Test
    @DisplayName("28h Stage 28 (f): a hire on Antigravity answers with exactly one warning; a hire of the unmodified cataloguer seat on Claude Code answers with none, on a MECHANISM, and is the program x role table's RUN cell for a seat that must not write")
    void aHireOnAntigravityAnswersWithOneWarningAndAHireOnClaudeCodeAnswersWithNone() throws Exception {
        String agy = CATALOGUER_SEAT.replace("brain: claude-code", "brain: antigravity");
        ToolResponse refusedOrRan = toolWith(new StandsIn(host, aBrainThatAnswers()), events, aRegistryWithACleanGate())
            .execute(hireArgs(seatFile(agy)));
        Map<String, Object> antigravity = refusedOrRan.isSuccess() ? dataOf(refusedOrRan) : Map.of();
        // the hire answers the program x role table's cell for Claude Code and a seat that must not write: the cataloguer seat, unmodified
        Map<String, Object> claude = dataOf(toolWith(new StandsIn(host, aBrainThatAnswers()), events, aRegistryWithACleanGate())
            .execute(hireArgs(seatFile(CATALOGUER_SEAT))));
        org.jawata.mcp.execution.ProgramRoleTable.Cell cell = org.jawata.mcp.execution.ProgramRoleTable.build()
            .cell(org.jawata.mcp.execution.SeatHire.Brain.CLAUDE_CODE, org.jawata.mcp.execution.ProgramRoleTable.Role.MUST_NOT_WRITE);

        assertAll(
            () -> assertTrue(refusedOrRan.isSuccess(), "the hire on antigravity was refused: " + refusedOrRan.getError()),
            () -> assertEquals(List.of(theWarningFor(agy), theSeatWarningFor(agy)), antigravity.get("warnings"), "the answer: " + antigravity),
            () -> assertFalse(claude.containsKey("warnings"), "a contained brain was warned about: " + claude),
            () -> assertEquals("MECHANISM", claude.get("writeContainmentBasis"), "the answer: " + claude),
            () -> assertFalse(claude.containsKey("seatWriteWarning"), "a contained brain has a seat write warning: " + claude),
            () -> assertEquals(org.jawata.mcp.execution.ProgramRoleTable.State.RUN, cell.state(), "the table's cell: " + cell),
            () -> assertTrue(cell.sentence().contains(String.valueOf(claude.get("writeContainment"))),
                "the table's sentence '" + cell.sentence() + "' does not contain the answer's writeContainment: " + claude.get("writeContainment")));
    }

    @Test
    @DisplayName("S16-36: the refusal is claude's alone — a brain that does not attach the resident still hires without an endpoint")
    void aBrainThatDoesNotUseTheEndpointStillHiresWithoutOne() throws Exception {
        HireTool hire = new Finishing(new StandsIn(host, aBrainThatAnswers()), artifacts,
            plans, () -> events, () -> aRegistryWithACleanGate());

        ToolResponse response = hire.execute(hireArgs(seatFile(CURSOR_SEAT)));

        assertTrue(response.isSuccess(), String.valueOf(response.getError()));
    }

    @Test
    @DisplayName("S16-10: a gate that did not answer says WHY, in the answer and in the record a human opens")
    void aGateThatDidNotAnswerSaysWhyInTheAnswer() throws Exception {
        // A gate that runs and cannot be read: compile_workspace asked whether a file changed, which only a git_diff lookup can say.
        // (A gate naming a tool the engine does not have no longer gets this far: Phase 1b H2 (a) refuses that hire before it starts.)
        HireTool hire = toolWith(new StandsIn(host, aBrainThatAnswers()), events, aRegistryWithACleanGate());
        ObjectNode args = (ObjectNode) hireArgs(seatFile(CATALOGUER_SEAT));
        args.set("steps", JSON.createArrayNode().add(JSON.createObjectNode().put("tool", "compile_workspace")
            .<ObjectNode>set("arguments", JSON.createObjectNode()).set("expect", JSON.createObjectNode().put("changed", true))));

        Map<String, Object> data = dataOf(hire.execute(args));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> gates = (List<Map<String, Object>>) data.get("gates");
        Map<String, Object> compile = gates.stream()
            .filter(row -> "compile_workspace".equals(row.get("tool")))
            .findFirst().orElseThrow(() -> new AssertionError("no compile gate row: " + gates));
        String record = Files.readString(Path.of((String) data.get("record")));

        assertAll(
            () -> assertEquals(Boolean.FALSE, compile.get("answered")),
            () -> assertTrue(String.valueOf(compile.get("notAnsweredBecause"))
                .contains("a lookup of kind git_diff"), String.valueOf(compile)),
            () -> assertTrue(record.contains("a lookup of kind git_diff"),
                "the record says which of the four it was, not only DID NOT ANSWER: " + record));
    }

    @Test
    @DisplayName("K6: a search gate that states expect matches 0 and finds 3 answers a gate row whose verdict is found 3, expected 0")
    void aSearchGateThatFindsWhatItStatedNoneGivesTheFoundAndExpectedVerdict() throws Exception {
        ToolRegistry registry = new ToolRegistry();
        registry.register(new Tool() {
            @Override
            public String getName() {
                return "files";
            }

            @Override
            public String getDescription() {
                return "a search fixture with three matches";
            }

            @Override
            public Map<String, Object> getInputSchema() {
                return Map.of("type", "object", "properties", Map.of());
            }

            @Override
            public ToolResponse execute(JsonNode arguments) {
                return ToolResponse.success(Map.of("matches",
                    java.util.Collections.nCopies(3, Map.of("path", "plan.md", "line", 1, "text", "x")), "truncated", false));
            }
        });
        HireTool hire = toolWith(new StandsIn(host, aBrainThatAnswers()), events, registry);
        ObjectNode args = (ObjectNode) hireArgs(seatFile(CATALOGUER_SEAT));
        args.set("steps", JSON.createArrayNode().add(JSON.createObjectNode().put("tool", "files")
            .<ObjectNode>set("arguments", JSON.createObjectNode().put("action", "search"))
            .set("expect", JSON.createObjectNode().put("matches", 0))));

        Map<String, Object> data = dataOf(hire.execute(args));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> gates = (List<Map<String, Object>>) data.get("gates");
        Map<String, Object> search = gates.stream()
            .filter(row -> "files".equals(row.get("tool")))
            .findFirst().orElseThrow(() -> new AssertionError("no files gate row: " + gates));

        assertEquals("found 3, expected 0", search.get("verdict"), String.valueOf(search));
    }

    @Test
    @DisplayName("K6: a hire whose gate passes answers a gate row whose verdict is exactly passed")
    void aPassingGateGivesThePassedVerdict() throws Exception {
        HireTool hire = toolWith(new StandsIn(host, aBrainThatAnswers()), events, aRegistryWithACleanGate());
        ObjectNode args = (ObjectNode) hireArgs(seatFile(CATALOGUER_SEAT));
        args.set("steps", JSON.createArrayNode().add(JSON.createObjectNode().put("tool", "compile_workspace")
            .<ObjectNode>set("arguments", JSON.createObjectNode())));

        Map<String, Object> data = dataOf(hire.execute(args));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> gates = (List<Map<String, Object>>) data.get("gates");
        Map<String, Object> compile = gates.stream()
            .filter(row -> "compile_workspace".equals(row.get("tool")))
            .findFirst().orElseThrow(() -> new AssertionError("no compile gate row: " + gates));

        assertEquals("passed", compile.get("verdict"), String.valueOf(compile));
    }

    @Test
    @DisplayName("28h-bugfixes 1b H2 (a): a hire whose declared check names a tool the engine does not have is refused naming that check, before any brain starts")
    void aDeclaredCheckNamingNoToolIsRefusedBeforeAnyBrainStarts() throws Exception {
        ObjectNode args = (ObjectNode) hireArgs(seatFile(CATALOGUER_SEAT));
        args.set("steps", JSON.createArrayNode().add(JSON.createObjectNode().put("tool", "compile_wrokspace")));
        HireTool hire = toolWith(new StandsIn(host, aBrainThatAnswers()), events, aRegistryWithACleanGate());

        ToolResponse refused = hire.execute(args);

        assertAll(
            () -> assertFalse(refused.isSuccess(), "a hire whose only check could never pass ran"),
            () -> assertTrue(refused.getError().getMessage().contains("compile_wrokspace"), "the refusal does not name the tool: " + refused.getError().getMessage()),
            () -> assertTrue(refused.getError().getMessage().contains("declared check 1"), "the refusal does not name which check: " + refused.getError().getMessage()),
            () -> assertEquals("INVALID_PARAMETER", refused.getError().getCode()));
    }

    /** The clean gates and a project tool whose list holds these project keys. */
    private static ToolRegistry aRegistryWithProjects(String... keys) {
        ToolRegistry registry = aRegistryWithACleanGate();
        registry.register(new Tool() {
            @Override
            public String getName() {
                return "project";
            }

            @Override
            public String getDescription() {
                return "a project list fixture";
            }

            @Override
            public Map<String, Object> getInputSchema() {
                return Map.of("type", "object", "properties", Map.of());
            }

            @Override
            public ToolResponse execute(JsonNode arguments) {
                return ToolResponse.success(Map.of("projects", java.util.Arrays.stream(keys).map(key -> Map.of("projectKey", key)).toList()));
            }
        });
        return registry;
    }

    @Test
    @DisplayName("28h-bugfixes 1b H2(a), C1b A3: a declared check naming a project the engine has not loaded is refused before any brain starts, naming it; a loaded one is not")
    void aDeclaredCheckNamingAnUnknownProjectIsRefused() throws Exception {
        ObjectNode unknown = (ObjectNode) hireArgs(seatFile(CATALOGUER_SEAT));
        unknown.set("steps", JSON.createArrayNode().add(JSON.createObjectNode().put("tool", "compile_workspace")
            .set("arguments", JSON.createObjectNode().put("projectKey", "jawata-orb"))));
        ObjectNode loaded = (ObjectNode) hireArgs(seatFile(CATALOGUER_SEAT));
        loaded.set("steps", JSON.createArrayNode().add(JSON.createObjectNode().put("tool", "compile_workspace")
            .set("arguments", JSON.createObjectNode().put("projectKey", "jawata-mcp"))));
        HireTool hire = toolWith(new StandsIn(host, aBrainThatAnswers()), events, aRegistryWithProjects("jawata-mcp", "jawata-chat"));

        ToolResponse refused = hire.execute(unknown);
        ToolResponse admitted = hire.execute(loaded);

        assertAll(
            () -> assertFalse(refused.isSuccess(), "a hire whose only check names a project the engine does not have ran"),
            () -> assertTrue(refused.getError().getMessage().contains("names the project 'jawata-orb'"), "the refusal does not name the project: " + refused.getError().getMessage()),
            () -> assertTrue(refused.getError().getMessage().contains("jawata-chat"), "the refusal does not say which projects the engine has: " + refused.getError().getMessage()),
            () -> assertTrue(admitted.isSuccess() || !String.valueOf(admitted.getError()).contains("names the project"),
                "CONTROL: a check naming a loaded project was refused: " + admitted.getError()));
    }

    @Test
    @DisplayName("S16-27: the journal part of the answer has three states, and 'could not read it' is not 'not there'")
    void theJournalPartOfTheAnswerHasThreeStates() {
        LearnerEvent run = new LearnerEvent("plan-1", LearnerEvent.KIND_HIRED_RUN, "codex",
            "{\"artifactId\":\"proposal-9\",\"stepsPassed\":1,\"ofSteps\":2}");
        LearnerEvent unrelated = new LearnerEvent("plan-1", LearnerEvent.KIND_GATE_CALL,
            "compile_workspace", "{}");

        Map<String, Object> landed = HireTool.journalReport(
            java.util.Optional.of(List.of(unrelated, run)), 0);
        Map<String, Object> missing = HireTool.journalReport(
            java.util.Optional.of(List.of(unrelated)), 3);
        Map<String, Object> unread = HireTool.journalReport(java.util.Optional.empty(), 0);

        assertAll(
            () -> assertEquals("landed", landed.get("journal")),
            () -> assertEquals(Map.of("kind", LearnerEvent.KIND_HIRED_RUN, "brain", "codex",
                    "detail", Map.of("artifactId", "proposal-9", "stepsPassed", 1, "ofSteps", 2)),
                landed.get("journalRow"), "the run's row, not the gate call beside it"),
            () -> assertEquals("not landed", missing.get("journal")),
            () -> assertFalse(missing.containsKey("journalRow")),
            () -> assertTrue(String.valueOf(missing.get("journalBasis")).contains("3 dropped"),
                "and the store's own count of dropped writes is named: "
                    + missing.get("journalBasis")),
            () -> assertEquals("unknown", unread.get("journal"),
                "a journal that could not be read has not said the row is missing"),
            () -> assertFalse(unread.containsKey("journalRow")),
            () -> assertTrue(String.valueOf(unread.get("journalBasis")).contains("could not be read"),
                String.valueOf(unread.get("journalBasis"))));
    }

    @Test
    @DisplayName("C16: a brain that cannot be told which tools is REPORTED, not left out")
    void aBrainThatCannotBeToldIsReported() throws Exception {
        HireTool hire = toolWith(new StandsIn(host, aBrainThatAnswers()), events,
            aRegistryWithACleanGate());

        ToolResponse response = hire.execute(hireArgs(seatFile(CURSOR_SEAT)));

        // IT STILL RAN. That is the clause: a brain that cannot be told is not a brain that is
        // dropped from the count, so the hire succeeds and the limitation is in the answer.
        assertTrue(response.isSuccess(), String.valueOf(response.getError()));
        Map<String, Object> data = dataOf(response);
        assertAll(
            () -> assertEquals(Boolean.FALSE, data.get("toolsSettableByTheHirer")),
            () -> assertTrue(String.valueOf(data.get("toolAttachment")).toLowerCase()
                .contains("cannot"), "the report says so in words: " + data.get("toolAttachment")),
            // And the honest report is NARROWER than "cannot be contained" — measured, cursor
            // takes --mode plan, so read-only containment was applied and is named.
            () -> assertTrue(String.valueOf(data.get("toolAttachment")).contains("plan"),
                "the containment that WAS applied is named: " + data.get("toolAttachment")));
    }

    @Test
    @DisplayName("a resident with no journal refuses the hire and says why, rather than vanishing")
    void aResidentWithNoJournalRefuses() throws Exception {
        // The degraded path: the journal rides the experience store's H2 file, so a non-H2 store
        // has none. Registering the tool only where a journal exists was the alternative, and it
        // hides the degradation on the one channel a client cannot inspect.
        HireTool hire = toolWith(new StandsIn(host, aBrainThatAnswers()), null,
            aRegistryWithACleanGate());

        ToolResponse response = hire.execute(hireArgs(seatFile(CATALOGUER_SEAT)));

        assertAll(
            () -> assertFalse(response.isSuccess()),
            () -> assertTrue(String.valueOf(response.getError()).contains("journal"),
                String.valueOf(response.getError())));
    }

    @Test
    @DisplayName("the refusals: no seat file, no gates, and a step naming no tool")
    void itRefusesTheThingsItCannotRunOn() throws Exception {
        HireTool hire = toolWith(new StandsIn(host, aBrainThatAnswers()), events,
            aRegistryWithACleanGate());
        Path seat = seatFile(CATALOGUER_SEAT);

        JsonNode missingFile = hireArgs(seat).deepCopy();
        ((com.fasterxml.jackson.databind.node.ObjectNode) missingFile)
            .put("seatFile", dir.resolve("no-such-seat.md").toString());

        JsonNode noGates = hireArgs(seat).deepCopy();
        ((com.fasterxml.jackson.databind.node.ObjectNode) noGates)
            .set("steps", JSON.createArrayNode());

        JsonNode namelessStep = hireArgs(seat).deepCopy();
        ((com.fasterxml.jackson.databind.node.ObjectNode) namelessStep)
            .set("steps", JSON.createArrayNode().add(JSON.createObjectNode()));

        // THE CONTROL FOR A FIX THAT COST REAL MONEY. workingDirectory used to default to the
        // resident's own directory, so a hire ran a brain wherever the server happened to sit —
        // which is how a probe spawned the real claude in the developer's repository. A hire that
        // does not state its blast radius is refused.
        JsonNode nowhere = hireArgs(seat).deepCopy();
        ((com.fasterxml.jackson.databind.node.ObjectNode) nowhere).remove("workingDirectory");

        assertAll(
            () -> assertFalse(hire.execute(nowhere).isSuccess(),
                "a hire that names no working directory must not pick one"),
            () -> assertTrue(String.valueOf(hire.execute(nowhere).getError())
                .contains("workingDirectory"), "and it names the input it is missing"),
            () -> assertFalse(hire.execute(missingFile).isSuccess(),
                "a seat file that is not there cannot be the hire"),
            // A hire with no gates would report a run nobody checked — and PlanLedger.open refuses
            // an empty list one layer down, with a message about a plan rather than about gates.
            () -> assertFalse(hire.execute(noGates).isSuccess()),
            () -> assertTrue(String.valueOf(hire.execute(noGates).getError()).contains("gate"),
                "and it says what is missing in the caller's own vocabulary"),
            () -> assertFalse(hire.execute(namelessStep).isSuccess(),
                "a step that names no tool names no gate"));
    }

    /** 28hb-141 (3): what a lead who sent a hire without gates is told a step is, with an example it can copy. */
    private static final String WHAT_A_STEP_IS =
        "A step is {tool, arguments[, expect]}: the gate call that closes it, for example {\"tool\": \"compile_workspace\", \"arguments\": {}}.";

    @Test
    @DisplayName("28hb-141 (3a): a hire with an empty steps array is refused and told what a step is")
    void aHireWithAnEmptyStepsArrayIsToldWhatAStepIs() throws Exception {
        HireTool hire = toolWith(new StandsIn(host, aBrainThatAnswers()), events,
            aRegistryWithACleanGate());
        JsonNode emptySteps = hireArgs(seatFile(CATALOGUER_SEAT)).deepCopy();
        ((com.fasterxml.jackson.databind.node.ObjectNode) emptySteps).set("steps", JSON.createArrayNode());

        ToolResponse response = hire.execute(emptySteps);
        String error = String.valueOf(response.getError());

        assertAll(
            () -> assertFalse(response.isSuccess(), "a hire without gates is refused"),
            () -> assertTrue(error.contains("{tool, arguments[, expect]}"), "it says what a step looks like: " + error),
            () -> assertTrue(error.endsWith(WHAT_A_STEP_IS), "it ends with the sentence that gives an example: " + error));
    }

    @Test
    @DisplayName("28hb-141 (3b): a hire with no steps key is refused and told what a step is")
    void aHireWithNoStepsKeyIsToldWhatAStepIs() throws Exception {
        HireTool hire = toolWith(new StandsIn(host, aBrainThatAnswers()), events,
            aRegistryWithACleanGate());
        JsonNode noSteps = hireArgs(seatFile(CATALOGUER_SEAT)).deepCopy();
        ((com.fasterxml.jackson.databind.node.ObjectNode) noSteps).remove("steps");

        ToolResponse response = hire.execute(noSteps);
        String error = String.valueOf(response.getError());

        assertAll(
            () -> assertFalse(response.isSuccess(), "a hire without a steps key is refused"),
            () -> assertTrue(error.contains("{tool, arguments[, expect]}"), "it says what a step looks like: " + error),
            () -> assertTrue(error.contains(WHAT_A_STEP_IS), "it gives the example sentence: " + error));
    }

    @Test
    @DisplayName("C11-6: a seat its owner switched OFF is refused before any brain starts")
    void aSwitchedOffSeatIsRefusedBeforeAnyBrainStarts() throws Exception {
        HostCommand brain = aBrainThatAnswers();
        java.util.concurrent.atomic.AtomicInteger starts = new java.util.concurrent.atomic.AtomicInteger();
        HostProcesses counting = new HostProcesses() {
            @Override
            public Process start(HostCommand command) throws IOException {
                starts.incrementAndGet();
                return host.start(brain);
            }

            @Override
            public HostProcessOutcome run(HostCommand command) throws InterruptedException {
                return host.run(command);
            }

            @Override
            public List<String> executableCandidates(String base) {
                return host.executableCandidates(base);
            }

            @Override
            public List<String> wrapperNames(String base) {
                return host.wrapperNames(base);
            }
        };
        HireTool hire = toolWith(counting, events, aRegistryWithACleanGate());

        ToolResponse off = hire.execute(hireArgs(seatFile(
            CATALOGUER_SEAT.replace("name: cataloguer\n", "name: cataloguer\nenabled: false\n"))));
        assertAll(
            () -> assertFalse(off.isSuccess(), "an off seat is not hired"),
            () -> assertTrue(String.valueOf(off.getError()).contains("switched off"),
                "and the refusal says why, in the user's own terms: " + off.getError()),
            () -> assertEquals(0, starts.get(), "no brain was started for it — a hire is a paid run"));

        // The control: the same seat switched on is hired, through the same counting host.
        ToolResponse on = hire.execute(hireArgs(seatFile(
            CATALOGUER_SEAT.replace("name: cataloguer\n", "name: cataloguer\nenabled: true\n"))));
        assertAll(
            () -> assertTrue(on.isSuccess(), "an on seat is hired: " + on.getError()),
            () -> assertEquals(1, starts.get(), "and its brain started once"));
    }

    @Test
    @DisplayName("S16-12: an argument the hire does not read is refused before any brain starts")
    void anArgumentTheHireDoesNotReadIsRefusedBeforeAnyBrainStarts() throws Exception {
        // The incident: the first hire tool published a `binary` input and then ignored it, so a
        // probe that pointed it at a shell stand-in ran the REAL claude in the developer's
        // repository. Deleting the input from the schema does not stop a caller that still sends
        // it — an ignored argument is the same inert input. Which executable a brain is comes
        // from the seat file and from nothing a caller passes.
        HostCommand brain = aBrainThatAnswers();
        java.util.concurrent.atomic.AtomicInteger starts = new java.util.concurrent.atomic.AtomicInteger();
        HostProcesses counting = new HostProcesses() {
            @Override
            public Process start(HostCommand command) throws IOException {
                starts.incrementAndGet();
                return host.start(brain);
            }

            @Override
            public HostProcessOutcome run(HostCommand command) throws InterruptedException {
                return host.run(command);
            }

            @Override
            public List<String> executableCandidates(String base) {
                return host.executableCandidates(base);
            }

            @Override
            public List<String> wrapperNames(String base) {
                return host.wrapperNames(base);
            }
        };
        HireTool hire = toolWith(counting, events, aRegistryWithACleanGate());
        JsonNode withBinary = hireArgs(seatFile(CATALOGUER_SEAT)).deepCopy();
        ((com.fasterxml.jackson.databind.node.ObjectNode) withBinary).put("binary", "/bin/sh");

        ToolResponse refused = hire.execute(withBinary);

        assertAll(
            () -> assertFalse(refused.isSuccess(),
                "an argument the hire ignores lets a caller believe it chose what runs"),
            () -> assertTrue(String.valueOf(refused.getError()).contains("binary"),
                "and the refusal names it: " + refused.getError()),
            () -> assertEquals(0, starts.get(), "no brain was started — a hire is a paid run"));

        // The control: the same hire without the extra argument runs, through the same host.
        ToolResponse ran = hire.execute(hireArgs(seatFile(CATALOGUER_SEAT)));
        assertAll(
            () -> assertTrue(ran.isSuccess(), "the plain hire runs: " + ran.getError()),
            () -> assertEquals(1, starts.get(), "and its brain started once"));
    }

    @Test
    @DisplayName("a hire does not require a loaded project, so its gates answer for themselves")
    void aHireDoesNotRequireALoadedProject() throws Exception {
        // The service supplier answers null throughout this class, which is a resident with no
        // project. Requiring one would refuse the whole hire before the brain ran and tell a
        // reader nothing about the brief or the gates — one refusal standing in for a run.
        HireTool hire = toolWith(new StandsIn(host, aBrainThatAnswers()), events,
            aRegistryWithACleanGate());

        assertTrue(hire.execute(hireArgs(seatFile(CATALOGUER_SEAT))).isSuccess(),
            "a hire ran with no project loaded");
    }

    // ---- S10-8: the PM's measure, read from two hire records ---------------------------------------------

    /** A brain that says the given text and then reports the given tokens in its final event. */
    private HostCommand aBrainSayingWithTokens(String text, int in, int out) throws Exception {
        Path file = Files.createTempFile(dir, "brain-", ".sh");
        String event = JSON.writeValueAsString(Map.of("type", "assistant", "message",
            Map.of("role", "assistant", "content", List.of(Map.of("type", "text", "text", text)))));
        Files.writeString(file, "#!/bin/sh\ncat <<'JAWATA_EVENT'\n" + event + "\nJAWATA_EVENT\n"
            + "echo '{\"type\":\"result\",\"result\":\"done\",\"total_cost_usd\":0.01,\"usage\":{\"input_tokens\":"
            + in + ",\"output_tokens\":" + out + "}}'\n");
        Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rwxr-xr-x"));
        return HostCommand.of(file.toString());
    }

    /** A worker brain: makes one call to {@code rename_symbol} with the given arguments, then reports tokens. */
    private HostCommand aWorkerThatCalls(String argumentsJson) throws Exception {
        Path file = Files.createTempFile(dir, "brain-", ".sh");
        String event = "{\"type\":\"assistant\",\"message\":{\"role\":\"assistant\",\"content\":[{\"type\":\"tool_use\","
            + "\"name\":\"rename_symbol\",\"input\":" + argumentsJson + "}]}}";
        Files.writeString(file, "#!/bin/sh\ncat <<'JAWATA_EVENT'\n" + event + "\nJAWATA_EVENT\n"
            + "echo '{\"type\":\"result\",\"result\":\"done\",\"total_cost_usd\":0.01,\"usage\":{\"input_tokens\":50,\"output_tokens\":10}}'\n");
        Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rwxr-xr-x"));
        return HostCommand.of(file.toString());
    }

    private static final String PM_ANSWER = "Reading Foo.java, the change is one rename.\n\n"
        + "INSTRUCTION 1\nTOOL: rename_symbol\nARGUMENTS: {\"symbol\":\"a.B#c\",\"newName\":\"d\"}\n";

    @SuppressWarnings("unchecked")
    private Map<String, Object> workerHiredAgainst(String issuerPlan, String workerCallArguments) throws Exception {
        HireTool hire = toolWith(new StandsIn(host, aWorkerThatCalls(workerCallArguments).withSeparateStderr()),
            events, aRegistryWithACleanGate());
        com.fasterxml.jackson.databind.node.ObjectNode args =
            (com.fasterxml.jackson.databind.node.ObjectNode) hireArgs(seatFile(CATALOGUER_SEAT));
        args.put("instructionsFrom", issuerPlan);
        return dataOf(hire.execute(args));
    }

    @Test
    @DisplayName("S10-8: the issuer's tokens per instruction that ran as written are read from the two hire records")
    @SuppressWarnings("unchecked")
    void theIssuersTokensPerInstructionAreReadFromTheTwoRecords() throws Exception {
        // The PM: its answer carries one INSTRUCTION block and its brain reports 1000 in, 500 out.
        HireTool pm = toolWith(new StandsIn(host, aBrainSayingWithTokens(PM_ANSWER, 1000, 500).withSeparateStderr()),
            events, aRegistryWithACleanGate());
        Map<String, Object> issued = dataOf(pm.execute(hireArgs(seatFile(CATALOGUER_SEAT))));
        String issuerPlan = (String) issued.get("plan");
        Map<String, Object> worker = workerHiredAgainst(issuerPlan, "{\"symbol\":\"a.B#c\",\"newName\":\"d\"}");

        Map<String, Object> score = (Map<String, Object>) worker.get("instructionScore");
        assertAll(
            () -> assertEquals(Boolean.TRUE, issued.get("tokensReported"), String.valueOf(issued)),
            () -> assertEquals(1, ((List<?>) issued.get("instructionsIssued")).size(), "the PM's answer is parsed into its record"),
            () -> assertEquals(Boolean.TRUE, score.get("computable"), String.valueOf(score)),
            () -> assertEquals(1, score.get("ranAsWritten")),
            () -> assertEquals(1500L, ((Number) score.get("issuerTokensSpent")).longValue(),
                "the issuer's tokens come from ITS final event, read back from the journal row"),
            () -> assertEquals(1500.0, ((Number) score.get("issuerTokensPerInstruction")).doubleValue(), 1e-9),
            () -> assertEquals(Boolean.TRUE, worker.get("tokensReported"), "the worker's own tokens are on its record too"));
    }

    @Test
    @DisplayName("S10-8, the control: a worker that passed other arguments ran nothing as written, and the figure says it is not computable rather than zero")
    @SuppressWarnings("unchecked")
    void aWorkerThatPassedOtherArgumentsRanNothingAsWritten() throws Exception {
        HireTool pm = toolWith(new StandsIn(host, aBrainSayingWithTokens(PM_ANSWER, 1000, 500).withSeparateStderr()),
            events, aRegistryWithACleanGate());
        String issuerPlan = (String) dataOf(pm.execute(hireArgs(seatFile(CATALOGUER_SEAT)))).get("plan");
        Map<String, Object> worker = workerHiredAgainst(issuerPlan, "{\"symbol\":\"a.B#c\",\"newName\":\"SOMETHING ELSE\"}");

        Map<String, Object> score = (Map<String, Object>) worker.get("instructionScore");
        assertAll(
            () -> assertEquals(0, score.get("ranAsWritten"), String.valueOf(score)),
            () -> assertTrue(String.valueOf(score.get("notAsWritten")).contains("not with the arguments written")),
            () -> assertTrue(String.valueOf(score.get("issuerTokensPerInstruction")).startsWith("NOT COMPUTABLE"),
                "no instruction ran as written, so there is no per-instruction figure and no zero stands in for it"));
    }

    @Test
    @DisplayName("S14 (D8): a lead's block that is not a whole instruction is named in the hire answer; a whole one leaves no such row")
    void aLeadsBrokenInstructionBlockIsNamedInTheHireAnswer() throws Exception {
        String broken = PM_ANSWER + "\nINSTRUCTION 2\nARGUMENTS: {\"symbol\":\"a.B#c\"}\n";

        Map<String, Object> whole = dataOf(toolWith(new StandsIn(host, aBrainSayingWithTokens(PM_ANSWER, 10, 5).withSeparateStderr()),
            events, aRegistryWithACleanGate()).execute(hireArgs(seatFile(CATALOGUER_SEAT))));
        Map<String, Object> faulty = dataOf(toolWith(new StandsIn(host, aBrainSayingWithTokens(broken, 10, 5).withSeparateStderr()),
            events, aRegistryWithACleanGate()).execute(hireArgs(seatFile(CATALOGUER_SEAT))));

        // The journal row the hire wrote is where a later hire is scored from, so it names the fault too (HiredRun).
        String faultyRow = hiredRunRow((String) faulty.get("plan"));
        String wholeRow = hiredRunRow((String) whole.get("plan"));

        assertAll(
            () -> assertEquals(null, whole.get("instructionFaults"), "THE CONTROL: a whole block leaves no fault row: " + whole.get("instructionFaults")),
            () -> assertEquals(1, ((List<?>) faulty.get("instructionsIssued")).size(), "the whole block is still issued"),
            () -> assertTrue(String.valueOf(faulty.get("instructionFaults")).contains("instruction 2"),
                "the block with no TOOL: line is named, not lost: " + faulty.get("instructionFaults")),
            () -> assertTrue(faultyRow.contains("\"instructionFaults\":[\"instruction 2"),
                "the journal row names the fault: " + faultyRow),
            () -> assertTrue(wholeRow.contains("\"instructionFaults\":[]"),
                "THE CONTROL: a whole block leaves the journal's fault list empty, present and empty: " + wholeRow));
    }

    /** The detail of the newest hired-run row the journal holds for a plan. */
    private String hiredRunRow(String plan) {
        return events.eventsOfSession(plan).orElseThrow().stream()
            .filter(e -> org.jawata.mcp.learn.LearnerEvent.KIND_HIRED_RUN.equals(e.kind()))
            .reduce((earlier, later) -> later)
            .orElseThrow(() -> new AssertionError("the journal holds no hired-run row for " + plan))
            .detailJson();
    }

    private Map<String, Object> hiredAs(String seatName, String answer) throws Exception {
        HireTool hire = toolWith(new StandsIn(host, aBrainSayingWithTokens(answer, 10, 5).withSeparateStderr()), events, aRegistryWithACleanGate());
        com.fasterxml.jackson.databind.node.ObjectNode args = (com.fasterxml.jackson.databind.node.ObjectNode) hireArgs(seatFile(CATALOGUER_SEAT));
        args.put("seat", seatName);
        // The signed tree: the spec-auditor is hired by main, the cataloguer by the chief engineer.
        args.put("hirer", "spec-auditor".equals(seatName) ? "main" : "chief-engineer");
        return dataOf(hire.execute(args));
    }

    @Test
    @DisplayName("S11, D50b: a review routed to the spec-auditor seat comes back with its verdict read out: SIGN-OFF, REFUSE, or NO VERDICT when the answer holds neither")
    void aReviewRoutedToTheSpecAuditorComesBackWithItsVerdict() throws Exception {
        assertEquals("REFUSE", hiredAs("spec-auditor", "The spec drops a requirement of the raw.\nVERDICT: REFUSE").get("verdict"));
        assertEquals("SIGN-OFF", hiredAs("spec-auditor", "Every raw item is disposed.\nVERDICT: SIGN-OFF").get("verdict"));
        assertEquals("NO VERDICT", hiredAs("spec-auditor", "I read it and it looks fine.").get("verdict"),
            "an answer with no verdict line was taken for a sign-off");
    }

    @Test
    @DisplayName("S11, the control: a seat that is not the spec-auditor gets no verdict field, whatever its answer says")
    void anotherSeatGetsNoVerdictField() throws Exception {
        org.junit.jupiter.api.Assertions.assertFalse(hiredAs("cataloguer", "Described.\nVERDICT: SIGN-OFF").containsKey("verdict"));
    }

    /**
     * A brain with two lives, told apart by a file in the scratch folder. The first time it is started it is a worker that makes one
     * jawata rename with the given arguments; every later start is the observer seat answering with a halt that names the instruction.
     */
    private HostCommand aWorkerThenAnObserverWhoHalts(String argumentsJson) throws Exception {
        return aBrainCallingThenAnObserverWhoHalts("mcp__jawata__rename_symbol", argumentsJson);
    }

    /** The same two lives, the first being one call of the named tool, which may be an editor of the brain's own. */
    private HostCommand aBrainCallingThenAnObserverWhoHalts(String tool, String argumentsJson) throws Exception {
        return aBrainWritingThenCallingThenAnObserverWhoHalts("", tool, argumentsJson);
    }

    /**
     * The same, its first life running the shell lines first: files written where its stream shows nothing (a shell, a patch). More calls follow
     * the first as pairs of a tool and its arguments, made in the same turn.
     */
    private HostCommand aBrainWritingThenCallingThenAnObserverWhoHalts(String shellFirst, String tool, String argumentsJson, String... moreCalls) throws Exception {
        Path file = Files.createTempFile(dir, "brain-", ".sh");
        Path phase = dir.resolve("phase-" + file.getFileName());
        StringBuilder tools = new StringBuilder("\"" + tool + "\"");
        StringBuilder uses = new StringBuilder("{\"type\":\"tool_use\",\"name\":\"" + tool + "\",\"input\":" + argumentsJson + "}");
        for (int i = 0; i + 1 < moreCalls.length; i += 2) {
            tools.append(",\"").append(moreCalls[i]).append('"');
            uses.append(",{\"type\":\"tool_use\",\"name\":\"").append(moreCalls[i]).append("\",\"input\":").append(moreCalls[i + 1]).append('}');
        }
        String init = "{\"type\":\"system\",\"subtype\":\"init\",\"tools\":[" + tools + "]}";
        String call = "{\"type\":\"assistant\",\"message\":{\"role\":\"assistant\",\"content\":[" + uses + "]}}";
        String usage = "\"total_cost_usd\":0.01,\"usage\":{\"input_tokens\":50,\"output_tokens\":10}";
        Files.writeString(file, "#!/bin/sh\nif [ ! -f '" + phase + "' ]; then\n  touch '" + phase + "'\n" + shellFirst
            + "  cat <<'JAWATA_EVENT'\n" + init + "\n" + call + "\nJAWATA_EVENT\n"
            + "  echo '{\"type\":\"result\",\"result\":\"done\"," + usage + "}'\nelse\n"
            + "  echo '{\"type\":\"result\",\"result\":\"VERDICT: HALT 1: you renamed to the wrong name at call #1\"," + usage + "}'\nfi\n");
        Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rwxr-xr-x"));
        return HostCommand.of(file.toString());
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> observedWorker(String argumentsJson) throws Exception {
        HireTool pm = toolWith(new StandsIn(host, aBrainSayingWithTokens(PM_ANSWER, 1000, 500).withSeparateStderr()),
            events, aRegistryWithACleanGate());
        String issuerPlan = (String) dataOf(pm.execute(hireArgs(seatFile(CATALOGUER_SEAT)))).get("plan");
        HireTool hire = toolWith(new StandsIn(host, aWorkerThenAnObserverWhoHalts(argumentsJson).withSeparateStderr()),
            events, aRegistryWithACleanGate());
        com.fasterxml.jackson.databind.node.ObjectNode args =
            (com.fasterxml.jackson.databind.node.ObjectNode) hireArgs(seatFile(CATALOGUER_SEAT));
        args.put("instructionsFrom", issuerPlan);
        args.put("observerSeatFile", seatFile(CATALOGUER_SEAT).toString());
        Map<String, Object> score = (Map<String, Object>) dataOf(hire.execute(args)).get("instructionScore");
        return (Map<String, Object>) score.get("observer");
    }

    @Test
    @DisplayName("S11, D13: a worker that deviated from the issuer's instruction is shown to the observer seat, and the correction it halts with reaches the issuer carrying the instruction's number")
    @SuppressWarnings("unchecked")
    void aDeviatingWorkersCorrectionReachesTheIssuerWithTheInstructionNumber() throws Exception {
        Map<String, Object> observed = observedWorker("{\"symbol\":\"a.B#c\",\"newName\":\"SOMETHING ELSE\"}");

        List<Map<String, Object>> corrections = (List<Map<String, Object>>) observed.get("corrections");
        assertEquals(1, corrections.size(), String.valueOf(observed));
        assertEquals(1, corrections.get(0).get("instruction"), "the correction does not carry the instruction's number");
        assertTrue(String.valueOf(corrections.get(0).get("text")).contains("wrong name"), String.valueOf(corrections));
        assertTrue(((List<?>) observed.get("unjudged")).isEmpty(), "the flag was reported as unjudged although the seat answered");
    }

    @Test
    @DisplayName("S11, the control: a worker that ran the instruction as written raises no flag, so the observer seat is never hired and no correction is given")
    void aWorkerThatRanAsWrittenGetsNoCorrection() throws Exception {
        Map<String, Object> observed = observedWorker("{\"symbol\":\"a.B#c\",\"newName\":\"d\"}");

        assertTrue(((List<?>) observed.get("flagged")).isEmpty(), String.valueOf(observed));
        assertTrue(((List<?>) observed.get("corrections")).isEmpty(), String.valueOf(observed));
    }

    /**
     * A worker hired with the INSTRUCTION block in its own brief, the way a chief engineer hands one over, and with neither
     * {@code instructionsFrom} nor {@code observerSeatFile} passed; the observer seat file lies beside the worker's, as in a seats folder.
     */
    @SuppressWarnings("unchecked")
    private Map<String, Object> workerBriefedWith(String seatName, String workerCallArguments, String observerSeat) throws Exception {
        if (observerSeat != null) {
            Files.writeString(dir.resolve("observer.md"), observerSeat);
        }
        HireTool hire = toolWith(new StandsIn(host, aWorkerThenAnObserverWhoHalts(workerCallArguments).withSeparateStderr()),
            events, aRegistryWithACleanGate());
        com.fasterxml.jackson.databind.node.ObjectNode args =
            (com.fasterxml.jackson.databind.node.ObjectNode) hireArgs(seatFile(CATALOGUER_SEAT), seatName);
        args.put("brief", PM_ANSWER);
        return dataOf(hire.execute(args));
    }

    @Test
    @DisplayName("D57 (d): a worker whose brief carries an instruction is scored against it and its deviating step corrected by the observer seat beside it, without the hirer naming either")
    @SuppressWarnings("unchecked")
    void aBriefedWorkerIsScoredAndObservedWithoutTheHirerAsking() throws Exception {
        Map<String, Object> worker = workerBriefedWith("developer", "{\"symbol\":\"a.B#c\",\"newName\":\"SOMETHING ELSE\"}", CATALOGUER_SEAT);

        Map<String, Object> score = (Map<String, Object>) worker.get("instructionScore");
        org.junit.jupiter.api.Assertions.assertNotNull(score, "the engine did not score the worker against the instruction in its brief: " + worker.keySet());
        Map<String, Object> observed = (Map<String, Object>) score.get("observer");
        List<Map<String, Object>> corrections = (List<Map<String, Object>>) observed.get("corrections");
        assertAll(
            () -> assertEquals(Boolean.TRUE, score.get("computable"), String.valueOf(score)),
            () -> assertEquals(0, score.get("ranAsWritten"), String.valueOf(score)),
            () -> assertEquals(1, corrections.size(), "the engine did not hand the deviating step to the observer seat: " + observed),
            () -> assertEquals(1, corrections.get(0).get("instruction"), "the correction does not carry the instruction's number"));
    }

    @Test
    @DisplayName("D57 (d), the control: a briefed worker that ran its instruction as written is scored, and no observer is started")
    @SuppressWarnings("unchecked")
    void aBriefedWorkerThatRanAsWrittenStartsNoObserver() throws Exception {
        Map<String, Object> worker = workerBriefedWith("developer", "{\"symbol\":\"a.B#c\",\"newName\":\"d\"}", CATALOGUER_SEAT);

        Map<String, Object> score = (Map<String, Object>) worker.get("instructionScore");
        org.junit.jupiter.api.Assertions.assertNotNull(score, "the engine did not score the worker: " + worker.keySet());
        Map<String, Object> observed = (Map<String, Object>) score.get("observer");
        assertAll(
            () -> assertEquals(1, score.get("ranAsWritten"), String.valueOf(score)),
            () -> assertTrue(((List<?>) observed.get("flagged")).isEmpty(), String.valueOf(observed)),
            () -> assertTrue(((List<?>) observed.get("corrections")).isEmpty(), String.valueOf(observed)));
    }

    @Test
    @DisplayName("D57 (d), the control: a seat that is not a worker is not scored, whatever its brief carries")
    void aSeatThatIsNotAWorkerIsNotScored() throws Exception {
        Map<String, Object> reviewer = workerBriefedWith("cataloguer", "{\"symbol\":\"a.B#c\",\"newName\":\"SOMETHING ELSE\"}", CATALOGUER_SEAT);

        org.junit.jupiter.api.Assertions.assertFalse(reviewer.containsKey("instructionScore"), String.valueOf(reviewer.get("instructionScore")));
    }

    @Test
    @DisplayName("D57 (d): with the observer seat switched off, a deviating step is listed as unjudged and no observer is hired")
    @SuppressWarnings("unchecked")
    void aSwitchedOffObserverLeavesTheStepUnjudged() throws Exception {
        Map<String, Object> worker = workerBriefedWith("developer", "{\"symbol\":\"a.B#c\",\"newName\":\"SOMETHING ELSE\"}",
            CATALOGUER_SEAT.replace("name: cataloguer", "name: observer\nenabled: false"));

        Map<String, Object> observed = (Map<String, Object>) ((Map<String, Object>) worker.get("instructionScore")).get("observer");
        assertAll(
            () -> assertTrue(((List<?>) observed.get("corrections")).isEmpty(), "an observer switched off was hired: " + observed),
            () -> assertEquals(1, ((List<?>) observed.get("unjudged")).size(), "the deviating step was dropped instead of listed as unjudged: " + observed));
    }

    private static final String BUILD_BRIEF = "INSTRUCTION 1\nBUILD: Foo gets a method bar\nTESTS: bar returns one\n";
    private static final String EDIT_OF_PRODUCTION = "{\"file_path\":\"/w/src/Foo.java\",\"old_string\":\"a\",\"new_string\":\"b\"}";

    @Test
    @DisplayName("C27 audit (z5): a worker briefed with a BUILD instruction that wrote production code before any test is handed to the observer seat, with the instruction's number")
    @SuppressWarnings("unchecked")
    void aBuildWorkerThatWroteProductionFirstIsHandedToTheObserver() throws Exception {
        Files.writeString(dir.resolve("observer.md"), CATALOGUER_SEAT);
        HireTool hire = toolWith(new StandsIn(host, aBrainCallingThenAnObserverWhoHalts("Edit", EDIT_OF_PRODUCTION).withSeparateStderr()),
            events, aRegistryWithACleanGate());
        com.fasterxml.jackson.databind.node.ObjectNode args =
            (com.fasterxml.jackson.databind.node.ObjectNode) hireArgs(seatFile(CATALOGUER_SEAT), "developer");
        args.put("brief", BUILD_BRIEF);

        Map<String, Object> worker = dataOf(hire.execute(args));

        Map<String, Object> score = (Map<String, Object>) worker.get("instructionScore");
        org.junit.jupiter.api.Assertions.assertNotNull(score, "a BUILD worker was not scored: " + worker.keySet());
        Map<String, Object> observed = (Map<String, Object>) score.get("observer");
        org.junit.jupiter.api.Assertions.assertNotNull(observed, "the test-first breach was not shown to the observer: " + score);
        List<Map<String, Object>> corrections = (List<Map<String, Object>>) observed.get("corrections");
        assertEquals(1, corrections.size(), "the breach did not reach the observer's correction: " + observed);
        assertEquals(1, corrections.get(0).get("instruction"), String.valueOf(corrections));
    }

    @Test
    @DisplayName("C27 audit (z5): the same breach is handed to the observer when the worker is hired against an issuer whose answer carried only BUILD instructions")
    @SuppressWarnings("unchecked")
    void aBuildWorkerHiredAgainstABuildOnlyIssuerIsStillObserved() throws Exception {
        HireTool pm = toolWith(new StandsIn(host, aBrainSayingWithTokens(BUILD_BRIEF, 1000, 500).withSeparateStderr()), events, aRegistryWithACleanGate());
        String issuerPlan = (String) dataOf(pm.execute(hireArgs(seatFile(CATALOGUER_SEAT)))).get("plan");
        HireTool hire = toolWith(new StandsIn(host, aBrainCallingThenAnObserverWhoHalts("Edit", EDIT_OF_PRODUCTION).withSeparateStderr()),
            events, aRegistryWithACleanGate());
        com.fasterxml.jackson.databind.node.ObjectNode args =
            (com.fasterxml.jackson.databind.node.ObjectNode) hireArgs(seatFile(CATALOGUER_SEAT), "developer");
        args.put("brief", BUILD_BRIEF);
        args.put("instructionsFrom", issuerPlan);
        args.put("observerSeatFile", seatFile(CATALOGUER_SEAT).toString());

        Map<String, Object> score = (Map<String, Object>) dataOf(hire.execute(args)).get("instructionScore");

        org.junit.jupiter.api.Assertions.assertNotNull(score, "the worker was not scored");
        Map<String, Object> observed = (Map<String, Object>) score.get("observer");
        org.junit.jupiter.api.Assertions.assertNotNull(observed, "an issuer with only BUILD instructions dropped the test-first breach: " + score);
        assertEquals(1, ((List<?>) observed.get("corrections")).size(), String.valueOf(observed));
    }

    @Test
    @DisplayName("C27 audit (row 23), at the hire: a worker briefed with a tool instruction and a BUILD instruction that ran the tool as written and edited a test file is flagged for nothing, and the same worker without the BUILD instruction is flagged for the edit")
    @SuppressWarnings("unchecked")
    void aMixedBriefsEditorWriteIsTheBuildsWorkAtTheHire() throws Exception {
        Files.writeString(dir.resolve("observer.md"), CATALOGUER_SEAT);
        String tool = "INSTRUCTION 1\nTOOL: rename_symbol\nARGUMENTS: {\"symbol\":\"a.B#c\",\"newName\":\"d\"}\n\n";
        String build = "INSTRUCTION 2\nBUILD: Foo gets a method bar\nTESTS: bar returns one\n";
        String rename = "{\"symbol\":\"a.B#c\",\"newName\":\"d\"}";
        String editOfATest = "{\"file_path\":\"/w/src/FooTest.java\",\"old_string\":\"a\",\"new_string\":\"b\"}";
        List<List<?>> flagged = new java.util.ArrayList<>();
        for (String brief : List.of(tool + build, tool)) {
            HireTool hire = toolWith(new StandsIn(host, aBrainWritingThenCallingThenAnObserverWhoHalts("", "mcp__jawata__rename_symbol", rename,
                "Edit", editOfATest).withSeparateStderr()), events, aRegistryWithACleanGate());
            com.fasterxml.jackson.databind.node.ObjectNode args =
                (com.fasterxml.jackson.databind.node.ObjectNode) hireArgs(seatFile(CATALOGUER_SEAT), "developer");
            args.put("brief", brief);
            Map<String, Object> score = (Map<String, Object>) dataOf(hire.execute(args)).get("instructionScore");
            org.junit.jupiter.api.Assertions.assertNotNull(score, "the worker was not scored for the brief: " + brief);
            flagged.add((List<?>) ((Map<String, Object>) score.get("observer")).get("flagged"));
        }

        assertAll(
            () -> assertTrue(flagged.get(0).isEmpty(), "the editor write was flagged although the brief has a BUILD instruction: " + flagged.get(0)),
            () -> assertEquals(1, flagged.get(1).size(), "CONTROL: with no BUILD instruction the edit was not flagged: " + flagged.get(1)));
    }

    /** A loaded model that marks every file it is asked about as test code. */
    private static final class ModelMarkingEveryFileAsTest implements org.jawata.spi.lang.SourceUnits {
        @Override
        public List<Path> files() {
            return List.of();
        }

        @Override
        public java.util.Optional<SourceFacts> facts(Path file) {
            return java.util.Optional.empty();
        }

        @Override
        public java.util.Optional<List<MemberAt>> methods(Path file, boolean withLines) {
            return java.util.Optional.empty();
        }

        @Override
        public java.util.Optional<Boolean> isTest(Path file) {
            return java.util.Optional.of(true);
        }
    }

    @Test
    @DisplayName("28h-C27-24, at the hire: a worker's edit of a file the loaded model calls test code is not production written first, so the observer is not handed it; with no model the same edit is")
    @SuppressWarnings("unchecked")
    void aFileTheLoadedModelCallsTestCodeIsNotProductionAtTheHire() throws Exception {
        Files.writeString(dir.resolve("observer.md"), CATALOGUER_SEAT);
        List<Integer> corrections = new java.util.ArrayList<>();
        for (java.util.function.Supplier<org.jawata.spi.lang.SourceUnits> model : List.<java.util.function.Supplier<org.jawata.spi.lang.SourceUnits>>of(
                ModelMarkingEveryFileAsTest::new, () -> null)) {
            HireTool hire = new Finishing(new StandsIn(host, aBrainCallingThenAnObserverWhoHalts("Edit", EDIT_OF_PRODUCTION).withSeparateStderr()),
                artifacts, plans, () -> events, () -> aRegistryWithACleanGate(), () -> new SelfEndpoint("http://127.0.0.1:1/mcp", "test-token"), model);
            com.fasterxml.jackson.databind.node.ObjectNode args =
                (com.fasterxml.jackson.databind.node.ObjectNode) hireArgs(seatFile(CATALOGUER_SEAT), "developer");
            args.put("brief", BUILD_BRIEF);

            Map<String, Object> score = (Map<String, Object>) dataOf(hire.execute(args)).get("instructionScore");
            Map<String, Object> observed = score == null ? null : (Map<String, Object>) score.get("observer");
            corrections.add(observed == null ? 0 : ((List<?>) observed.get("corrections")).size());
        }

        assertEquals(List.of(0, 1), corrections, "[with the model, without it]: the loaded model's word did not reach the hire's test-first check");
    }

    @Test
    @DisplayName("C27 audit (z2): a lead that edits a code file with its own editor has it in the answer's ownWrites, and one that edits no file has none")
    @SuppressWarnings("unchecked")
    void aLeadsOwnCodeEditIsInItsAnswer() throws Exception {
        Files.writeString(dir.resolve("observer.md"), CATALOGUER_SEAT);
        HireTool hire = hireOnABrainThatTakesTurns(host);
        com.fasterxml.jackson.databind.node.ObjectNode args =
            (com.fasterxml.jackson.databind.node.ObjectNode) hireArgs(seatFile(CATALOGUER_SEAT), "chief-engineer");
        args.put("hirer", "pm");
        args.put("brief", "Plan the change and hire a developer.");

        Files.writeString(dir.resolve("lead-edit"), EDIT_OF_PRODUCTION);
        Map<String, Object> lead = dataOf(hire.execute(args));

        Map<String, Object> own = (Map<String, Object>) lead.get("ownWrites");
        org.junit.jupiter.api.Assertions.assertNotNull(own, "a lead's edit of a code file was not in its answer: " + lead.keySet());
        assertEquals(1, ((List<?>) own.get("flagged")).size(), String.valueOf(own));
        Files.writeString(dir.resolve("lead-edit"), "{\"file_path\":\"/w/docs/plan.md\",\"old_string\":\"a\",\"new_string\":\"b\"}");
        Map<String, Object> clean = dataOf(hire.execute(args));
        org.junit.jupiter.api.Assertions.assertFalse(clean.containsKey("ownWrites"), "CONTROL: an edit of a document was reported as an own write: " + clean.get("ownWrites"));
    }

    private static void gitIn(Path folder, String... args) throws Exception {
        List<String> command = new java.util.ArrayList<>(List.of("git", "-c", "user.name=probe", "-c", "user.email=probe@invalid"));
        command.addAll(List.of(args));
        Process process = new ProcessBuilder(command).directory(folder.toFile()).redirectErrorStream(true).start();
        process.getInputStream().readAllBytes();
        assertEquals(0, process.waitFor(), "git " + String.join(" ", args));
    }

    @Test
    @DisplayName("C27-22: code a lead wrote to disk by a way its stream does not show is put back, a file that was clean before the run only, the document it wrote is left, and its answer says so")
    @SuppressWarnings("unchecked")
    void aLeadsCodeIsPutBackWhateverWayItWroteIt() throws Exception {
        Files.writeString(dir.resolve("observer.md"), CATALOGUER_SEAT);
        Path work = Files.createDirectories(dir.resolve("work"));
        Path tracked = work.resolve("Foo.java");
        Files.writeString(tracked, "class Foo {}\n");
        gitIn(work, "init", "-q");
        gitIn(work, "add", "Foo.java");
        gitIn(work, "commit", "-q", "-m", "base");
        Path made = work.resolve("Made.java");
        Path plan = work.resolve("plan.md");
        Files.writeString(dir.resolve("lead-writes"), tracked + "|class Foo { int x; }\n" + made + "|class Made {}\n" + plan + "|# plan\n");
        Files.writeString(dir.resolve("lead-edit"), "{\"file_path\":\"/w/docs/plan.md\",\"old_string\":\"a\",\"new_string\":\"b\"}");
        HireTool hire = hireOnABrainThatTakesTurns(host);
        com.fasterxml.jackson.databind.node.ObjectNode args =
            (com.fasterxml.jackson.databind.node.ObjectNode) hireArgs(seatFile(CATALOGUER_SEAT), "chief-engineer");
        args.put("hirer", "pm");
        args.put("brief", "Plan the change and hire a developer.");
        args.put("workingDirectory", work.toString());

        Map<String, Object> lead = dataOf(hire.execute(args));

        String said = String.valueOf(lead.get("ownCodePutBack"));
        org.junit.jupiter.api.Assertions.assertAll(
            () -> assertEquals("class Foo {}\n", Files.readString(tracked), "the lead's change of a tracked code file was left on disk"),
            () -> org.junit.jupiter.api.Assertions.assertFalse(Files.exists(made), "the code file the lead made was left on disk"),
            () -> assertTrue(Files.exists(plan), "the document the lead wrote was taken away"),
            () -> assertTrue(said.contains("Foo.java") && said.contains("Made.java") && !said.contains("plan.md"), "the answer does not say what was put back: " + said));
    }

    @Test
    @DisplayName("28h-bugfixes K24: code a reviewer (the architect) wrote is put back at its end like a lead's, and the document it wrote is left")
    @SuppressWarnings("unchecked")
    void aReviewersCodeIsPutBackLikeALeads() throws Exception {
        Files.writeString(dir.resolve("observer.md"), CATALOGUER_SEAT);
        Path work = Files.createDirectories(dir.resolve("work"));
        Path tracked = work.resolve("Foo.java");
        Files.writeString(tracked, "class Foo {}\n");
        gitIn(work, "init", "-q");
        gitIn(work, "add", "Foo.java");
        gitIn(work, "commit", "-q", "-m", "base");
        Path report = work.resolve("review.md");
        Files.writeString(dir.resolve("lead-writes"), tracked + "|class Foo { int reviewed; }\n" + report + "|# review\n");
        Files.writeString(dir.resolve("lead-edit"), "{\"file_path\":\"/w/docs/review.md\",\"old_string\":\"a\",\"new_string\":\"b\"}");
        HireTool hire = hireOnABrainThatTakesTurns(host);
        com.fasterxml.jackson.databind.node.ObjectNode args =
            (com.fasterxml.jackson.databind.node.ObjectNode) hireArgs(seatFile(CATALOGUER_SEAT), "architect");
        args.put("hirer", "main");
        args.put("brief", "Review the change; write your findings to review.md and change no code.");
        args.put("workingDirectory", work.toString());

        Map<String, Object> reviewer = dataOf(hire.execute(args));

        String said = String.valueOf(reviewer.get("ownCodePutBack"));
        org.junit.jupiter.api.Assertions.assertAll(
            () -> assertEquals("class Foo {}\n", Files.readString(tracked), "the reviewer's change of a code file was left on disk"),
            () -> assertTrue(Files.exists(report), "the review the reviewer wrote was taken away"),
            () -> assertTrue(said.contains("Foo.java") && !said.contains("review.md"), "the answer does not say what was put back: " + said));
    }

    /** A lead whose brain writes one code file by shell while a hire it started, if the test stands one in, names that file as changed (28h z53). */
    private Map<String, Object> aLeadWhoWrote(String codeFile, boolean developerNamesIt) throws Exception {
        Files.writeString(dir.resolve("observer.md"), CATALOGUER_SEAT);
        Path work = Files.createDirectories(dir.resolve("work"));
        Files.writeString(work.resolve("Foo.java"), "class Foo {}\n");
        gitIn(work, "init", "-q");
        gitIn(work, "add", "Foo.java");
        gitIn(work, "commit", "-q", "-m", "base");
        Files.writeString(dir.resolve("lead-writes"), work.resolve(codeFile) + "|class " + codeFile.replace(".java", "") + " {}\n");
        Files.writeString(dir.resolve("lead-edit"), "{\"file_path\":\"/w/docs/plan.md\",\"old_string\":\"a\",\"new_string\":\"b\"}");
        HireTool hire = hireOnABrainThatTakesTurns(host);
        com.fasterxml.jackson.databind.node.ObjectNode args =
            (com.fasterxml.jackson.databind.node.ObjectNode) hireArgs(seatFile(CATALOGUER_SEAT), "chief-engineer");
        args.put("hirer", "pm");
        args.put("brief", "Plan the change and hire a developer.");
        args.put("workingDirectory", work.toString());
        String childPlan = "plan-z53-developer";
        Runnable unsubscribe = HireRegistry.shared().subscribe(event -> {
            if (developerNamesIt && "started".equals(event.kind()) && "chief-engineer".equals(event.seat())) {
                HireRegistry.shared().startedBy(childPlan, event.planId());
                com.fasterxml.jackson.databind.node.ObjectNode answer = com.fasterxml.jackson.databind.node.JsonNodeFactory.instance.objectNode();
                answer.put("plan", childPlan);
                answer.put("name", "Dev z53");
                answer.putArray("changedFiles").add(codeFile);
                HireRegistry.shared().record("developer", "z53 the developer's brief", answer);
            }
        });
        try {
            return dataOf(hire.execute(args));
        } finally {
            unsubscribe.run();
        }
    }

    @Test
    @DisplayName("28h z53: a code file a hire the lead started changed is not put back at the lead's end, and the lead's answer holds no ownCodePutBack")
    void aDevelopersCodeSurvivesTheEndOfItsLead() throws Exception {
        Map<String, Object> lead = aLeadWhoWrote("Dev.java", true);

        Path dev = dir.resolve("work").resolve("Dev.java");
        org.junit.jupiter.api.Assertions.assertAll(
            () -> assertTrue(Files.exists(dev), "the developer's code file was taken away at the end of its lead"),
            () -> assertEquals("class Dev {}\n", Files.exists(dev) ? Files.readString(dev) : "", "the developer's code file does not hold what it was written with"),
            () -> org.junit.jupiter.api.Assertions.assertFalse(lead.containsKey("ownCodePutBack"), "the lead's answer says it put back code: " + lead.get("ownCodePutBack")));
    }

    @Test
    @DisplayName("28h z53: a code file only the lead wrote, that no hire of its own names, is still put back at its end and named")
    void aLeadsOwnCodeIsStillPutBack() throws Exception {
        Map<String, Object> lead = aLeadWhoWrote("Own.java", false);

        Path own = dir.resolve("work").resolve("Own.java");
        String said = String.valueOf(lead.get("ownCodePutBack"));
        org.junit.jupiter.api.Assertions.assertAll(
            () -> org.junit.jupiter.api.Assertions.assertFalse(Files.exists(own), "the code file the lead wrote was left on disk"),
            () -> assertTrue(said.contains("Own.java"), "the answer does not name what was put back: " + said));
    }

    @Test
    @DisplayName("S10 (F7): the plan of the observer-judge hire belongs to the caller that issued the worker, so no other caller's turn waits on it")
    void aJudgesHirePlanBelongsToTheCallerThatIssuedTheWorker() throws Exception {
        // The judge's gate is health_check; read the ledger from inside it, while the judge's plan is open.
        java.util.List<Integer> issuerSees = new java.util.ArrayList<>();
        java.util.List<Integer> otherSees = new java.util.ArrayList<>();
        ToolRegistry registry = aRegistryWithACleanGate();
        registry.register(new Tool() {
            @Override public String getName() {
                return "health_check";
            }
            @Override public String getDescription() {
                return "a gate fixture that notes who the ledger says its plan is waiting for";
            }
            @Override public Map<String, Object> getInputSchema() {
                return Map.of("type", "object", "properties", Map.of());
            }
            @Override public ToolResponse execute(JsonNode arguments) {
                issuerSees.add(plans.pendingWhere("principal-f7-judge-issuer"::equals).size());
                otherSees.add(plans.pendingWhere("principal-f7-someone-else"::equals).size());
                return ToolResponse.success(Map.of("errorCount", 0));
            }
        });
        HireTool pm = toolWith(new StandsIn(host, aBrainSayingWithTokens(PM_ANSWER, 1000, 500).withSeparateStderr()), events, aRegistryWithACleanGate());
        String issuerPlan = (String) dataOf(pm.execute(hireArgs(seatFile(CATALOGUER_SEAT)))).get("plan");
        HireTool hire = toolWith(new StandsIn(host, aWorkerThenAnObserverWhoHalts("{\"symbol\":\"a.B#c\",\"newName\":\"SOMETHING ELSE\"}").withSeparateStderr()),
            events, registry);
        com.fasterxml.jackson.databind.node.ObjectNode args = (com.fasterxml.jackson.databind.node.ObjectNode) hireArgs(seatFile(CATALOGUER_SEAT));
        args.put("instructionsFrom", issuerPlan);
        args.put("observerSeatFile", seatFile(CATALOGUER_SEAT).toString());

        // The issuer is a chief engineer's own session, as in production (28h z25: a session that is no seat's may not hire as one).
        try (HireRegistry.Registration chief = HireRegistry.shared().begin("chief-engineer", "f7 judge issuer", "", "", Optional.empty())) {
            HireRegistry.shared().planOpened("principal-f7-judge-issuer");
            org.jawata.mcp.models.CallerIdentity.supplied("principal-f7-judge-issuer").speaking(() -> hire.execute(args));
        }

        assertAll(
            () -> assertTrue(!issuerSees.isEmpty(), "the judge's gate never ran, so nothing was observed"),
            () -> assertEquals(1, issuerSees.get(issuerSees.size() - 1), "the issuer is not told the judge's step is pending"),
            () -> assertEquals(0, otherSees.get(otherSees.size() - 1),
                "another caller was told about the judge's plan, which nobody owned, and would hold its turn on it"));
    }

    /**
     * A worker brain whose CLI offered only the jawata rename (the init event says so): it makes the right
     * call, then ATTEMPTS the CLI's own Write, which was never offered and so cannot have run.
     */
    private HostCommand aWorkerThatAlsoAttemptsAWriteItWasNeverOffered(String argumentsJson) throws Exception {
        Path file = Files.createTempFile(dir, "brain-", ".sh");
        String init = "{\"type\":\"system\",\"subtype\":\"init\",\"tools\":[\"mcp__jawata__rename_symbol\"]}";
        String calls = "{\"type\":\"assistant\",\"message\":{\"role\":\"assistant\",\"content\":["
            + "{\"type\":\"tool_use\",\"name\":\"mcp__jawata__rename_symbol\",\"input\":" + argumentsJson + "},"
            + "{\"type\":\"tool_use\",\"name\":\"Write\",\"input\":{\"file_path\":\"/x\",\"content\":\"y\"}}]}}";
        Files.writeString(file, "#!/bin/sh\ncat <<'JAWATA_EVENT'\n" + init + "\n" + calls + "\nJAWATA_EVENT\n"
            + "echo '{\"type\":\"result\",\"result\":\"done\",\"total_cost_usd\":0.01,\"usage\":{\"input_tokens\":50,\"output_tokens\":10}}'\n");
        Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rwxr-xr-x"));
        return HostCommand.of(file.toString());
    }

    @Test
    @DisplayName("S10-8: a call to a tool the CLI never offered is a refused attempt, so it is neither rework nor an extra code change")
    @SuppressWarnings("unchecked")
    void aRefusedAttemptIsNotAnExtraCodeChange() throws Exception {
        HireTool pm = toolWith(new StandsIn(host, aBrainSayingWithTokens(PM_ANSWER, 1000, 500).withSeparateStderr()),
            events, aRegistryWithACleanGate());
        String issuerPlan = (String) dataOf(pm.execute(hireArgs(seatFile(CATALOGUER_SEAT)))).get("plan");
        HireTool hire = toolWith(new StandsIn(host,
            aWorkerThatAlsoAttemptsAWriteItWasNeverOffered("{\"symbol\":\"a.B#c\",\"newName\":\"d\"}").withSeparateStderr()),
            events, aRegistryWithACleanGate());
        com.fasterxml.jackson.databind.node.ObjectNode args =
            (com.fasterxml.jackson.databind.node.ObjectNode) hireArgs(seatFile(CATALOGUER_SEAT));
        args.put("instructionsFrom", issuerPlan);
        Map<String, Object> worker = dataOf(hire.execute(args));

        Map<String, Object> score = (Map<String, Object>) worker.get("instructionScore");
        assertAll(
            () -> assertEquals(List.of("Write"), worker.get("attemptedButNotOffered"), String.valueOf(worker)),
            () -> assertEquals(1, score.get("ranAsWritten"), String.valueOf(score)),
            () -> assertEquals(List.of(), score.get("extraCodeChangingCalls"),
                "the share-through-tools measure sets the refused Write aside; the instruction score must agree with it: " + score));
    }

    @Test
    @DisplayName("S10-8: a score against a plan the journal does not hold says so instead of inventing one")
    @SuppressWarnings("unchecked")
    void aScoreAgainstAnUnknownPlanIsNotComputable() throws Exception {
        Map<String, Object> worker = workerHiredAgainst("no-such-plan", "{\"symbol\":\"a.B#c\",\"newName\":\"d\"}");
        Map<String, Object> score = (Map<String, Object>) worker.get("instructionScore");
        assertAll(
            () -> assertEquals(Boolean.FALSE, score.get("computable"), String.valueOf(score)),
            () -> assertTrue(String.valueOf(score.get("because")).contains("holds no hired-run row")));
    }

    /** The stand-in ACP agent the engine's own client tests use, copied into this test's folder; the program that starts it. */
    private Map<String, Object> theStandInAcpProgram() throws Exception {
        Path source = dir.resolve("FakeAcpAgent.java");
        try (java.io.InputStream in = HireToolTest.class.getResourceAsStream("/test-resources/acp/FakeAcpAgent.java.txt")) {
            org.junit.jupiter.api.Assertions.assertNotNull(in, "the stand-in ACP agent is not among the test resources");
            Files.write(source, in.readAllBytes());
        }
        String java = Path.of(System.getProperty("java.home"), "bin", "java").toString();
        return Map.of("command", List.of(java, source.toString()), "env", Map.of("FAKE_ACP_STATE", dir.toString()));
    }

    /** A host that records every command it is asked to start and runs the real one, or refuses it when told to. */
    private HostProcesses aHostRecording(List<List<String>> started, boolean refuse) {
        return new HostProcesses() {
            @Override
            public Process start(HostCommand command) throws IOException {
                started.add(command.argv());
                if (refuse) {
                    throw new IOException("no such brain on this machine");
                }
                return host.start(command);
            }

            @Override
            public HostProcessOutcome run(HostCommand command) throws InterruptedException {
                return host.run(command);
            }

            @Override
            public List<String> executableCandidates(String base) {
                return host.executableCandidates(base);
            }

            @Override
            public List<String> wrapperNames(String base) {
                return host.wrapperNames(base);
            }
        };
    }

    @Test
    @DisplayName("28h z85: the STEP lines a hired brain writes while it works are in its hire's answer, whole though streamed in pieces")
    void aHiresAnswerCarriesTheLinesItWroteForItsLead() throws Exception {
        com.fasterxml.jackson.databind.node.ObjectNode args = (com.fasterxml.jackson.databind.node.ObjectNode) hireArgs(seatFile(CATALOGUER_SEAT));
        args.put("brief", "SAYSTEPS");

        Map<String, Object> hired = dataOf(hireOnABrainThatTakesTurns(host).execute(args));

        assertEquals(List.of("I will look at the class", "looked"), hired.get("progressLines"), String.valueOf(hired));
    }

    /** A hire tool whose brain is the stand-in ACP agent, which takes further turns: the only kind a seat that hires is run on (28h design step 9). */
    private HireTool hireOnABrainThatTakesTurns(HostProcesses processes) throws Exception {
        return toolWithBrainsSetting(processes, JSON.writeValueAsString(Map.of("claude-code", theStandInAcpProgram())));
    }

    private HireTool toolWithBrainsSetting(HostProcesses processes, String registryJson) {
        return new Finishing(processes, artifacts, plans, () -> events, () -> aRegistryWithACleanGate(),
            () -> new SelfEndpoint("http://127.0.0.1:1/mcp", "test-token"), null,
            () -> held(registryJson == null ? java.util.Map.of() : java.util.Map.of(HireTool.BRAINS_SETTING, registryJson)),
            null);
    }

    @Test
    @DisplayName("28h design step 9: a lead whose declared check fails gets another turn and the check is asked again before the hire ends; 2e W11: a hire that is no lead is sent back for it in the same way")
    void aLeadHireWithAFailingCheckGetsAnotherTurn() throws Exception {
        String brains = JSON.writeValueAsString(Map.of("claude-code", theStandInAcpProgram()));
        int[] asked = {0};
        ToolRegistry registry = new ToolRegistry();
        registry.register(new Tool() {
            @Override public String getName() {
                return "compile_workspace";
            }
            @Override public String getDescription() {
                return "a gate fixture that fails the first time it is asked and passes after that";
            }
            @Override public Map<String, Object> getInputSchema() {
                return Map.of("type", "object", "properties", Map.of());
            }
            @Override public ToolResponse execute(JsonNode arguments) {
                asked[0]++;
                return ToolResponse.success(Map.of("errorCount", asked[0] == 1 ? 1 : 0));
            }
        });
        HireTool hire = new Finishing(host, artifacts, plans, () -> events, () -> registry,
            () -> new SelfEndpoint("http://127.0.0.1:1/mcp", "test-token"), null,
            () -> held(java.util.Map.of(HireTool.BRAINS_SETTING, brains)), null);
        ObjectNode lead = hiringAs("chief-engineer", seatFile(CATALOGUER_SEAT));
        lead.put("hirer", "pm");

        Map<String, Object> led = dataOf(hire.execute(lead));
        int askedForTheLead = asked[0];
        asked[0] = 0;
        Map<String, Object> worked = dataOf(hire.execute(hireArgs(seatFile(CATALOGUER_SEAT))));

        assertAll(
            () -> assertEquals(Boolean.TRUE, led.get("complete"), "the lead was not asked to finish what its check left open: " + led.get("gates")),
            () -> assertEquals(2, askedForTheLead, "asked once between its turns and once more after the second"),
            // 2e W11 (D13 item 6): until then a hire that is no lead got no such turn, and this line held that as the control
            () -> assertEquals(Boolean.TRUE, worked.get("complete"), "a hire that is no lead was not sent back for the check its turn left open: " + worked.get("gates")),
            () -> assertEquals(2, asked[0], "asked when its turn ended and once more after the turn it was sent back for"));
    }

    @Test
    @DisplayName("28h design step 5: a hire's journal row names the hired lead that issued it, so costs add up to the tree after a restart; a hire no lead issued names none")
    void aHiresJournalRowNamesTheLeadThatIssuedIt() throws Exception {
        HireTool hire = toolWith(new StandsIn(host, aBrainThatAnswers()), events, aRegistryWithACleanGate());
        org.jawata.mcp.models.CallerIdentity lead = org.jawata.mcp.models.CallerIdentity.supplied("plan-d5-lead");
        Path seat = seatFile(CATALOGUER_SEAT);

        Map<String, Object> issued = dataOf(asAChiefEngineersSession(lead, () -> hire.execute(hireArgs(seat))));
        Map<String, Object> alone = dataOf(hire.execute(hireArgs(seat)));

        assertAll(
            () -> assertEquals("plan-d5-lead", JSON.valueToTree(issued).path("journalRow").path("detail").path("lead").asText(),
                "the row does not name the lead: " + issued.get("journalRow")),
            () -> assertTrue(JSON.valueToTree(alone).path("journalRow").path("detail").path("lead").isMissingNode(),
                "CONTROL: a hire no lead issued names one: " + alone.get("journalRow")));
    }

    @Test
    @DisplayName("28h design step 9: a seat that hires is refused on a brain that can take only one turn, before anything starts, saying how to give it one that can; a worker runs on it")
    void aLeadOnABrainWithOneTurnIsRefused() throws Exception {
        StandsIn brain = new StandsIn(host, aBrainThatAnswers());
        HireTool hire = toolWith(brain, events, aRegistryWithACleanGate());
        ObjectNode lead = hiringAs("chief-engineer", seatFile(CATALOGUER_SEAT));
        lead.put("hirer", "pm");

        ToolResponse refused = hire.execute(lead);
        int startedForTheLead = brain.asked().size();
        ToolResponse worked = hire.execute(hireArgs(seatFile(CATALOGUER_SEAT)));

        assertAll(
            () -> assertFalse(refused.isSuccess(), "a lead was hired on a brain that cannot wait for its hires"),
            () -> assertTrue(!refused.isSuccess() && refused.getError().getMessage().contains("cannot take a second turn"),
                String.valueOf(refused.getError())),
            () -> assertEquals(0, startedForTheLead, "a brain was started for the refused lead"),
            () -> assertTrue(worked.isSuccess(), "CONTROL: a worker on the same brain was refused: " + worked.getError()));
    }

    @Test
    @DisplayName("S12: a brain the host setting gives an ACP program is started through the engine's ACP client, and its own command line is never run")
    void aBrainWithAnAcpProgramIsStartedOverAcp() throws Exception {
        Map<String, Object> program = theStandInAcpProgram();
        List<List<String>> started = new java.util.ArrayList<>();
        HireTool hire = toolWithBrainsSetting(aHostRecording(started, false), JSON.writeValueAsString(Map.of("claude-code", program)));

        Map<String, Object> data = dataOf(hire.execute(hireArgs(seatFile(CATALOGUER_SEAT))));

        assertAll(
            () -> assertEquals(Boolean.TRUE, data.get("complete"), String.valueOf(data)),
            () -> assertEquals(1, started.size(), "one brain was started: " + started),
            () -> assertEquals(program.get("command"), started.get(0), "the brain started was not the ACP program: " + started),
            () -> assertTrue(data.get("brainSessionId") instanceof String id && !id.isBlank(),
                "the brain's own session id is not in the hire's answer: " + data));
    }

    @Test
    @DisplayName("a stored Haiku 5.5 moves the ACP session to haiku, and the answer and the journal record Haiku 5.5")
    void aStoredHaikuIsWhatTheAcpSessionStartsOn() throws Exception {
        Map<String, Object> program = new java.util.LinkedHashMap<>(theStandInAcpProgram());
        Map<String, String> env = new java.util.LinkedHashMap<>((Map<String, String>) program.get("env"));
        env.put("FAKE_ACP_MODELS", "default=Default,haiku=Haiku 5.5");
        program.put("env", env);
        String registry = JSON.writeValueAsString(Map.of("claude-code", program));
        com.fasterxml.jackson.databind.node.ObjectNode args = (com.fasterxml.jackson.databind.node.ObjectNode) hireArgs(seatFile(CATALOGUER_SEAT));
        args.put("brief", "WHICHMODEL");
        Map<String, Object> data = dataOf(toolWithSettings(host, Map.of(
            SettingKeys.SEATS_BRAINS.name(), "cataloguer=claude-code/Haiku 5.5",
            HireTool.BRAINS_SETTING, registry)).execute(args));
        String plan = (String) data.get("plan");
        JsonNode detail = JSON.readTree(events.eventsOfSession(plan).orElseThrow().get(0).detailJson());

        assertAll(
            () -> assertEquals("haiku", String.valueOf(data.get("answer")).strip(), "the session was not moved to the value Haiku 5.5 is offered as: " + data.get("answer")),
            () -> assertEquals("claude-code", brainFieldOf(data, "brain"), String.valueOf(data)),
            () -> assertEquals("Haiku 5.5", brainFieldOf(data, "model"), String.valueOf(data)),
            () -> assertEquals("Haiku 5.5", detail.path("model").asText(), "the journal recorded another model: " + detail));
    }

    @Test
    @DisplayName("S13 (F2): a hire has its seat's tool list on its plan while it runs, where the choke reads it, whether started over ACP or by its dialect; a dialect hire whose seat lists no tools has an allowance of its plan's gates only")
    void anAcpHiresSeatListIsKeptWhereTheChokeReads() throws Exception {
        // Read from inside the gate, which the hire runs before its plan closes.
        java.util.List<java.util.Optional<PlanLedger.ToolAllowance>> seen = new java.util.ArrayList<>();
        ToolRegistry registry = new ToolRegistry();
        registry.register(new Tool() {
            @Override public String getName() {
                return "compile_workspace";
            }
            @Override public String getDescription() {
                return "a gate fixture that notes what the ledger says the hire's session may call";
            }
            @Override public Map<String, Object> getInputSchema() {
                return Map.of("type", "object", "properties", Map.of());
            }
            @Override public ToolResponse execute(JsonNode arguments) {
                for (PlanLedger.Pending open : plans.pending()) {
                    seen.add(plans.allowance(open.id().value()));
                }
                return ToolResponse.success(Map.of("errorCount", 0));
            }
        });
        String brains = JSON.writeValueAsString(Map.of("claude-code", theStandInAcpProgram()));
        HireTool overAcp = new Finishing(host, artifacts, plans, () -> events, () -> registry,
            () -> new SelfEndpoint("http://127.0.0.1:1/mcp", "test-token"), null,
            () -> held(java.util.Map.of(HireTool.BRAINS_SETTING, brains)), null);
        dataOf(overAcp.execute(hireArgs(seatFile(CATALOGUER_SEAT))));
        int afterTheAcpHire = seen.size();
        HireTool byDialect = toolWith(new StandsIn(host, aBrainThatAnswers()), events, registry);
        dataOf(byDialect.execute(hireArgs(seatFile(CATALOGUER_SEAT))));
        int afterTheDialectHire = seen.size();
        dataOf(byDialect.execute(hireArgs(seatFile(CATALOGUER_SEAT.replace("tools: [inspect, search_symbols, analyze, experience]", "tools: []")))));

        assertAll(
            () -> assertTrue(afterTheAcpHire > 0, "the gate never ran in the ACP hire, so nothing was observed"),
            () -> assertEquals(java.util.Set.of("inspect", "search_symbols", "analyze", "experience"), seen.get(0).orElseThrow().tools(),
                "the seat's list was not on the ACP hire's plan"),
            () -> assertEquals(java.util.Optional.of("compile_workspace"), seen.get(0).orElseThrow().gate()),
            () -> assertTrue(seen.size() > afterTheAcpHire && seen.get(afterTheAcpHire).isPresent()
                    && seen.get(afterTheAcpHire).get().tools().equals(java.util.Set.of("inspect", "search_symbols", "analyze", "experience")),
                "a hire started by its dialect, whose seat lists tools, was left unbounded at the choke"),
            // 28hb B2 (audit F7): an empty list narrows a dialect-started session too, to the gates of its plan; what the dialect hands the brain is unchanged
            () -> assertTrue(seen.size() > afterTheDialectHire && seen.get(afterTheDialectHire).isPresent()
                    && seen.get(afterTheDialectHire).get().tools().isEmpty() && seen.get(afterTheDialectHire).get().lists("compile_workspace"),
                "a dialect hire whose seat lists no tools was left unbounded at the choke, or its allowance does not list the plan's gate"));
    }

    @Test
    @DisplayName("S12: a Cursor seat whose registry entry is keyed by the product name, as the panel and the vendor rule key it, is started through the engine's ACP client and not by its print-mode dialect")
    void aCursorBrainRegisteredUnderItsProductNameIsStartedOverAcp() throws Exception {
        Map<String, Object> program = theStandInAcpProgram();
        List<List<String>> started = new java.util.ArrayList<>();
        HireTool hire = toolWithBrainsSetting(aHostRecording(started, false), JSON.writeValueAsString(Map.of("cursor", program)));

        hire.execute(hireArgs(seatFile(CURSOR_SEAT)));

        assertAll(
            () -> assertEquals(1, started.size(), "one brain was started: " + started),
            () -> assertEquals(program.get("command"), started.get(0),
                "the registry entry for \"cursor\" was not used, so the dialect's own command line ran: " + started));
    }

    /**
     * Runs one call as the session of a chief engineer's own hire, as in production (28h z25: a session that is no seat's may not hire as one):
     * the caller's id is registered as the plan id of a running chief-engineer hire for as long as the call lasts.
     */
    private static <T> T asAChiefEngineersSession(org.jawata.mcp.models.CallerIdentity who, java.util.function.Supplier<T> call) {
        try (HireRegistry.Registration chief = HireRegistry.shared().begin("chief-engineer", "d4 session " + who.id(), "", "", Optional.empty())) {
            HireRegistry.shared().planOpened(who.id());
            return who.speaking(call);
        }
    }

    /** The same hire as {@link #hireArgs(Path)} with the brief the test needs. */
    private JsonNode hireWithBrief(Path seat, String brief) {
        return ((com.fasterxml.jackson.databind.node.ObjectNode) hireArgs(seat)).put("brief", brief);
    }

    @Test
    @DisplayName("28h z136: the answer of a lead's hire carries the one total of what the hires under it used; a hire with none under it has no such field")
    void aLeadsAnswerCarriesTheTotalOfWhatWasUsedUnderIt() throws Exception {
        boolean[] aWorkerEnds = {true};
        ToolRegistry registry = new ToolRegistry();
        registry.register(new Tool() {
            @Override public String getName() {
                return "compile_workspace";
            }
            @Override public String getDescription() {
                return "a gate fixture that, while the lead's hire still runs, ends one worker hired under its plan when the test asks it to";
            }
            @Override public Map<String, Object> getInputSchema() {
                return Map.of("type", "object", "properties", Map.of());
            }
            @Override public ToolResponse execute(JsonNode arguments) {
                if (aWorkerEnds[0]) {
                    for (PlanLedger.Pending open : plans.pending()) {
                        endAWorkerUnder(open.id().value());
                    }
                }
                return ToolResponse.success(Map.of("errorCount", 0));
            }
        });
        HireTool hire = toolWith(new StandsIn(host, aBrainThatAnswers()), events, registry);
        Map<String, Object> led = dataOf(hire.execute(hireArgs(seatFile(CATALOGUER_SEAT))));
        aWorkerEnds[0] = false;
        Map<String, Object> alone = dataOf(hire.execute(hireArgs(seatFile(CATALOGUER_SEAT))));

        assertAll(
            () -> assertEquals(Map.of("hires", 1, "costUsd", 0.25, "withoutCost", 0, "elapsedMs", 4000L, "tokens", 700L, "withoutTokens", 0, "started", 1, "peakAtOnce", 1),
                led.get("below"), "the lead's answer does not carry what its worker used: " + led.keySet()),
            () -> assertTrue(!alone.containsKey("below"), "CONTROL: a hire with none under it has the field: " + alone.get("below")));
    }

    /** One worker hired under a lead's plan that ends having used money, time and tokens, on a thread of its own as the engine runs one. */
    private static void endAWorkerUnder(String leadPlan) {
        Thread worker = new Thread(() -> {
            String plan = "z136-worker-of-" + leadPlan;
            com.fasterxml.jackson.databind.node.ObjectNode kept = JSON.createObjectNode().put("plan", plan).put("costUsd", 0.25);
            kept.putObject("tokens").put("spent", 700);
            kept.putObject("journalRow").putObject("detail").put("elapsedMs", 4000);
            try (HireRegistry.Registration ignored = HireRegistry.shared().begin("developer", plan, "", leadPlan, Optional.empty())) {
                HireRegistry.shared().planOpened(plan);
            }
            HireRegistry.shared().record("developer", plan, kept);
        });
        worker.start();
        try {
            worker.join(5_000);
        } catch (InterruptedException ended) {
            Thread.currentThread().interrupt();
        }
    }

    @Test
    @DisplayName("28h z27: the answer of a hire carries the reasons it gave for full test runs, for the pm that reads it; a hire that gave none has no such field")
    void aHiresAnswerCarriesTheReasonsItGaveForFullRuns() throws Exception {
        boolean[] orderTheRun = {true};
        ToolRegistry registry = new ToolRegistry();
        registry.register(new Tool() {
            @Override public String getName() {
                return "compile_workspace";
            }
            @Override public String getDescription() {
                return "a gate fixture that, on the hire's own thread, orders a full test run with a reason when the test asks it to";
            }
            @Override public Map<String, Object> getInputSchema() {
                return Map.of("type", "object", "properties", Map.of());
            }
            @Override public ToolResponse execute(JsonNode arguments) {
                if (orderTheRun[0]) {
                    for (PlanLedger.Pending open : plans.pending()) {
                        HireRegistry.shared().noteFullRunReason(open.id().value(), "the checkpoint C27 gate");
                    }
                }
                return ToolResponse.success(Map.of("errorCount", 0));
            }
        });
        HireTool hire = toolWith(new StandsIn(host, aBrainThatAnswers()), events, registry);
        Map<String, Object> reasoned = dataOf(hire.execute(hireArgs(seatFile(CATALOGUER_SEAT))));
        orderTheRun[0] = false;
        Map<String, Object> plain = dataOf(hire.execute(hireArgs(seatFile(CATALOGUER_SEAT))));

        assertAll(
            () -> assertEquals(List.of("the checkpoint C27 gate"), reasoned.get("fullRunReasons"), "the reason is not in the hire's answer: " + reasoned.keySet()),
            () -> assertTrue(!plain.containsKey("fullRunReasons"), "CONTROL: a hire that gave no reason has the field: " + plain.get("fullRunReasons")));
    }

    @Test
    @DisplayName("28h z27: the reason of a full run declared as a hire's check is on the hire's answer, though the engine runs the check under no caller")
    void theReasonOfADeclaredFullRunIsOnTheHiresAnswer() throws Exception {
        ObjectNode args = (ObjectNode) hireArgs(seatFile(CATALOGUER_SEAT));
        args.set("steps", JSON.createArrayNode().add(JSON.createObjectNode().put("tool", "run_tests")
            .set("arguments", JSON.createObjectNode().put("fullRun", true).put("reason", "the checkpoint C5 gate"))));
        HireTool hire = toolWith(new StandsIn(host, aBrainThatAnswers()), events, aRegistryWithACleanGate());

        Map<String, Object> answered = dataOf(hire.execute(args));

        assertEquals(List.of("the checkpoint C5 gate"), answered.get("fullRunReasons"), "the reason is not in the hire's answer: " + answered.keySet());
    }

    @Test
    @DisplayName("D4: a later hire of the same seat in the same principal session continues the brain's own session and answers what only the first hire saw")
    void aLaterHireOfTheSameSeatContinuesTheBrainsSession() throws Exception {
        Map<String, Object> program = theStandInAcpProgram();
        HireTool hire = toolWithBrainsSetting(host, JSON.writeValueAsString(Map.of("claude-code", program)));
        org.jawata.mcp.models.CallerIdentity principal = org.jawata.mcp.models.CallerIdentity.supplied("principal-d4-same");
        Path seat = seatFile(CATALOGUER_SEAT);

        Map<String, Object> first = dataOf(asAChiefEngineersSession(principal, () -> hire.execute(hireWithBrief(seat, "HIREREMEMBER:bluebird"))));
        Map<String, Object> second = dataOf(asAChiefEngineersSession(principal, () -> hire.execute(hireWithBrief(seat, "HIRERECALL"))));

        assertAll(
            () -> assertEquals("noted", first.get("answer"), String.valueOf(first)),
            () -> assertEquals(first.get("brainSessionId"), second.get("brainSessionId"), "the second hire did not continue the first's session"),
            () -> assertEquals("bluebird", second.get("answer"), "the second hire did not answer what only the first saw: " + second));
    }

    @Test
    @DisplayName("28h-bugfixes H20 (e): a hire's answer names the engine version it ran on, the one health_check reports, so the card can say it")
    void aHiresAnswerNamesTheEngineVersion() throws Exception {
        HireTool hire = toolWith(new StandsIn(host, aBrainThatAnswers()), events, aRegistryWithACleanGate());

        Map<String, Object> answered = dataOf(hire.execute(hireArgs(seatFile(CATALOGUER_SEAT))));

        assertEquals(org.jawata.mcp.protocol.McpProtocolHandler.serverVersion(), answered.get("engineVersion"),
            "the answer does not name the engine version: " + answered.keySet());
        // 28h-bugfixes H34, CONTROL: a Claude hire's agents are withheld, so its tool use names no program that can start agents of its own
        assertFalse(String.valueOf(answered.get("toolUse")).contains("ownAgentsUnheld"), "a Claude hire is named as one that starts agents of its own: " + answered.get("toolUse"));
    }

    @Test
    @DisplayName("28h-bugfixes H15: the next hire of a seat whose earlier agent reached its compaction size starts from that agent's report, once, and its answer says so")
    void aHireAfterOnePastItsSizeStartsFromItsReport() throws Exception {
        Map<String, Object> program = theStandInAcpProgram();
        HireTool hire = toolWithBrainsSetting(host, JSON.writeValueAsString(Map.of("claude-code", program)));
        Path seat = seatFile(CATALOGUER_SEAT);
        Map<String, Object> without = dataOf(asAChiefEngineersSession(org.jawata.mcp.models.CallerIdentity.supplied("principal-h15-none"),
            () -> hire.execute(hireWithBrief(seat, "ASKTRANSCRIPT"))));
        String key = "principal-h15-handed";
        org.jawata.mcp.execution.SeatBrainSessions.shared().handOver(key, String.valueOf(without.get("hired")), "EARLIERWORD: the slice is half done");

        Map<String, Object> handed = dataOf(asAChiefEngineersSession(org.jawata.mcp.models.CallerIdentity.supplied(key),
            () -> hire.execute(hireWithBrief(seat, "ASKTRANSCRIPT"))));
        Map<String, Object> after = dataOf(asAChiefEngineersSession(org.jawata.mcp.models.CallerIdentity.supplied(key),
            () -> hire.execute(hireWithBrief(seat, "ASKTRANSCRIPT"))));

        assertAll(
            () -> assertEquals("does not know", without.get("answer"), "CONTROL: a hire with no handover was told the earlier report: " + without),
            () -> assertEquals("knows", handed.get("answer"), "the hire after one past its size was not given that one's report: " + handed),
            () -> assertTrue(String.valueOf(handed.get("startedFrom")).contains("reached its compaction size"), "the answer does not say it started from a handover: " + handed),
            () -> assertEquals("does not know", after.get("answer"), "the handover was given a second time: " + after),
            () -> assertFalse(after.containsKey("startedFrom"), "a hire with no handover says it started from one: " + after));
    }

    @Test
    @DisplayName("28h-bugfixes H12: a hire that asks for fresh starts a clean session under a new name; a plain later hire continues that one")
    void aFreshHireStartsACleanSession() throws Exception {
        Map<String, Object> program = theStandInAcpProgram();
        HireTool hire = toolWithBrainsSetting(host, JSON.writeValueAsString(Map.of("claude-code", program)));
        org.jawata.mcp.models.CallerIdentity principal = org.jawata.mcp.models.CallerIdentity.supplied("principal-h12-fresh");
        Path seat = seatFile(CATALOGUER_SEAT);

        Map<String, Object> first = dataOf(asAChiefEngineersSession(principal, () -> hire.execute(hireWithBrief(seat, "HIREREMEMBER:bluebird"))));
        ObjectNode freshArgs = (ObjectNode) hireWithBrief(seat, "HIRERECALL");
        freshArgs.put("fresh", true);
        Map<String, Object> fresh = dataOf(asAChiefEngineersSession(principal, () -> hire.execute(freshArgs)));
        Map<String, Object> later = dataOf(asAChiefEngineersSession(principal, () -> hire.execute(hireWithBrief(seat, "HIRERECALL"))));

        assertAll(
            () -> assertFalse(java.util.Objects.equals(first.get("brainSessionId"), fresh.get("brainSessionId")), "THE CLAIM: the fresh hire continued the earlier session"),
            () -> assertFalse("bluebird".equals(fresh.get("answer")), "the fresh hire knew what only the earlier session saw: " + fresh),
            () -> assertEquals(fresh.get("brainSessionId"), later.get("brainSessionId"), "CONTROL: a plain later hire did not continue the fresh one"));
    }

    @Test
    @DisplayName("28hb-249 (b): a hire issued with fresh and no fixes is not handed the handover kept for its seat: its brief has no handover paragraph and its answer does not say it started from one")
    void aFreshHireIsNotHandedTheHandoverOfItsSeat() throws Exception {
        Map<String, Object> program = theStandInAcpProgram();
        HireTool hire = toolWithBrainsSetting(host, JSON.writeValueAsString(Map.of("claude-code", program)));
        Path seat = seatFile(CATALOGUER_SEAT);
        Map<String, Object> probe = dataOf(asAChiefEngineersSession(org.jawata.mcp.models.CallerIdentity.supplied("principal-249-probe"),
            () -> hire.execute(hireWithBrief(seat, "ASKTRANSCRIPT"))));
        String key = "principal-249-fresh";
        org.jawata.mcp.execution.SeatBrainSessions.shared().handOver(key, String.valueOf(probe.get("hired")), "EARLIERWORD: the slice is half done");
        ObjectNode freshArgs = (ObjectNode) hireWithBrief(seat, "ASKTRANSCRIPT");
        freshArgs.put("fresh", true);

        Map<String, Object> fresh = dataOf(asAChiefEngineersSession(org.jawata.mcp.models.CallerIdentity.supplied(key), () -> hire.execute(freshArgs)));

        assertAll(
            () -> assertEquals("does not know", probe.get("answer"), "CONTROL: a hire with no handover was told an earlier report: " + probe),
            () -> assertEquals("does not know", fresh.get("answer"), "the brief of a fresh hire carried the handover of the earlier agent of its seat: " + fresh),
            () -> assertFalse(fresh.containsKey("startedFrom"), "a fresh hire says it started from a handover: " + fresh));
    }

    @Test
    @DisplayName("28hb-249 (c): a hire that names fixes still starts from the handover kept for its seat: its brief carries the paragraph and its answer says where it started")
    void aHireThatFixesAnotherStillGetsTheHandover() throws Exception {
        Map<String, Object> program = theStandInAcpProgram();
        HireTool hire = toolWithBrainsSetting(host, JSON.writeValueAsString(Map.of("claude-code", program)));
        Path seat = seatFile(CATALOGUER_SEAT);
        String key = "principal-249-fixes";
        Map<String, Object> first = dataOf(asAChiefEngineersSession(org.jawata.mcp.models.CallerIdentity.supplied(key),
            () -> hire.execute(hireWithBrief(seat, "ASKTRANSCRIPT"))));
        org.jawata.mcp.execution.SeatBrainSessions.shared().handOver(key, String.valueOf(first.get("hired")), "EARLIERWORD: the slice is half done");
        ObjectNode successor = (ObjectNode) hireWithBrief(seat, "ASKTRANSCRIPT");
        successor.put("fixes", String.valueOf(first.get("hireId")));

        Map<String, Object> second = dataOf(asAChiefEngineersSession(org.jawata.mcp.models.CallerIdentity.supplied(key), () -> hire.execute(successor)));

        assertAll(
            () -> assertEquals("does not know", first.get("answer"), "CONTROL: the first hire was told an earlier report: " + first),
            () -> assertEquals("knows", second.get("answer"), "the hire that fixes another was not given the handover: " + second),
            () -> assertTrue(String.valueOf(second.get("startedFrom")).contains("reached its compaction size"), "the answer does not say it started from a handover: " + second));
    }

    @Test
    @DisplayName("28hb-249 (c): a hire that continues the seat's session keeps its name and its session and is given no handover paragraph")
    void aContinuingHireKeepsItsNameAndIsGivenNoHandover() throws Exception {
        Map<String, Object> program = theStandInAcpProgram();
        HireTool hire = toolWithBrainsSetting(host, JSON.writeValueAsString(Map.of("claude-code", program)));
        Path seat = seatFile(CATALOGUER_SEAT);
        String key = "principal-249-continues";
        Map<String, Object> first = dataOf(asAChiefEngineersSession(org.jawata.mcp.models.CallerIdentity.supplied(key),
            () -> hire.execute(hireWithBrief(seat, "HIREREMEMBER:bluebird"))));
        org.jawata.mcp.execution.SeatBrainSessions.shared().handOver(key, String.valueOf(first.get("hired")), "EARLIERWORD: the slice is half done");

        Map<String, Object> second = dataOf(asAChiefEngineersSession(org.jawata.mcp.models.CallerIdentity.supplied(key),
            () -> hire.execute(hireWithBrief(seat, "HIRERECALL"))));

        assertAll(
            () -> assertEquals("bluebird", second.get("answer"), "the continuing hire did not carry on the session: " + second),
            () -> assertEquals(first.get("name"), second.get("name"), "the continuing hire is not the same agent on its card"),
            () -> assertFalse(second.containsKey("startedFrom"), "a continuing hire says it started from a handover: " + second));
    }

    @Test
    @DisplayName("28h-bugfixes H8 (e), F14: a hire that names fixes is a new agent: it continues neither the session nor the name of the hire it corrects, and a plain later hire continues the successor")
    void aHireThatFixesAnotherIsANewAgent() throws Exception {
        Map<String, Object> program = theStandInAcpProgram();
        HireTool hire = toolWithBrainsSetting(host, JSON.writeValueAsString(Map.of("claude-code", program)));
        org.jawata.mcp.models.CallerIdentity principal = org.jawata.mcp.models.CallerIdentity.supplied("principal-h8e-fixes");
        Path seat = seatFile(CATALOGUER_SEAT);

        Map<String, Object> first = dataOf(asAChiefEngineersSession(principal, () -> hire.execute(hireWithBrief(seat, "HIREREMEMBER:bluebird"))));
        ObjectNode successor = (ObjectNode) hireWithBrief(seat, "HIRERECALL");
        successor.put("fixes", String.valueOf(first.get("hireId")));
        Map<String, Object> second = dataOf(asAChiefEngineersSession(principal, () -> hire.execute(successor)));
        Map<String, Object> third = dataOf(asAChiefEngineersSession(principal, () -> hire.execute(hireWithBrief(seat, "HIRERECALL"))));

        assertAll(
            () -> assertFalse(java.util.Objects.equals(first.get("name"), second.get("name")),
                "the successor carries the name of the agent it replaced: " + first.get("name")),
            () -> assertFalse(java.util.Objects.equals(first.get("brainSessionId"), second.get("brainSessionId")),
                "the successor continued the replaced agent's session"),
            () -> assertEquals(second.get("brainSessionId"), third.get("brainSessionId"), "CONTROL: a plain later hire does not continue the successor's session"),
            () -> assertEquals(second.get("name"), third.get("name"), "CONTROL: a plain later hire is not the successor agent"));
    }

    @Test
    @DisplayName("28h Stage 27 (d): the observer seat the engine hires for a flagged step is started over the agent protocol and continues one session for one issuer across its workers' flagged steps")
    void theObserverContinuesOneSessionForOneIssuer() throws Exception {
        Map<String, Object> program = theStandInAcpProgram();
        HireTool hire = toolWithBrainsSetting(host, JSON.writeValueAsString(Map.of("claude-code", program)));
        String issuer = "principal-c27-observer";
        org.jawata.mcp.models.CallerIdentity principal = org.jawata.mcp.models.CallerIdentity.supplied(issuer);
        com.fasterxml.jackson.databind.node.ObjectNode worker =
            (com.fasterxml.jackson.databind.node.ObjectNode) hireArgs(seatFile(CATALOGUER_SEAT), "developer");
        worker.put("brief", PM_ANSWER);
        worker.put("observerSeatFile", seatFile(CATALOGUER_SEAT).toString());

        asAChiefEngineersSession(principal, () -> hire.execute(worker));
        java.util.Optional<String> afterTheFirst = org.jawata.mcp.execution.SeatBrainSessions.shared().recall(issuer, "observer");
        asAChiefEngineersSession(principal, () -> hire.execute(worker));
        java.util.Optional<String> afterTheSecond = org.jawata.mcp.execution.SeatBrainSessions.shared().recall(issuer, "observer");

        assertAll(
            () -> assertTrue(afterTheFirst.isPresent(), "no observer session was kept for the issuer after its worker's flagged step"),
            () -> assertEquals(afterTheFirst, afterTheSecond, "the second flagged step was judged in a new observer session, not the first's"));
    }

    @Test
    @DisplayName("28h-bugfixes D4: a hire without a task is refused in one sentence, before any brain starts")
    void aHireWithoutATaskIsRefusedInOneSentence() throws Exception {
        ObjectNode args = (ObjectNode) hireArgs(seatFile(CATALOGUER_SEAT));
        args.remove("task");
        ObjectNode blank = (ObjectNode) hireArgs(seatFile(CATALOGUER_SEAT));
        blank.put("task", "  ");
        HireTool hire = toolWith(new StandsIn(host, aBrainThatAnswers()), events, aRegistryWithACleanGate());

        ToolResponse missing = hire.execute(args);
        ToolResponse empty = hire.execute(blank);

        assertAll(
            () -> assertFalse(missing.isSuccess(), "a hire without a task ran"),
            () -> assertTrue(missing.getError().getMessage().contains("task"), missing.getError().getMessage()),
            () -> assertEquals(1, missing.getError().getMessage().split("\\. ").length, "more than one sentence: " + missing.getError().getMessage()),
            () -> assertFalse(empty.isSuccess(), "a hire with a blank task ran"),
            () -> assertEquals("INVALID_PARAMETER", missing.getError().getCode(), "refused as a wrong argument, before any brain starts"));
    }

    @Test
    @DisplayName("28h-bugfixes D4: the task a hire is given is what the registry keeps for its card while it runs")
    void theTaskIsKeptForTheCardWhileTheHireRuns() throws Exception {
        ObjectNode args = (ObjectNode) hireArgs(seatFile(CATALOGUER_SEAT));
        args.put("task", "implementing compaction size");
        List<java.util.Optional<String>> seen = new java.util.ArrayList<>();
        Runnable unsubscribe = HireRegistry.shared().subscribe(event -> {
            if ("started".equals(event.kind()) && "cataloguer".equals(event.seat())) {
                seen.add(HireRegistry.shared().taskOf(event.seat(), event.brief()));
            }
        });
        try {
            toolWith(new StandsIn(host, aBrainThatAnswers()), events, aRegistryWithACleanGate()).execute(args);
        } finally {
            unsubscribe.run();
        }

        assertEquals(List.of(java.util.Optional.of("implementing compaction size")), seen, "the running hire's task was not kept for its card");
    }

    @Test
    @DisplayName("28h-bugfixes D4: a hire that continues the same seat's earlier session keeps that hire's name, so its card is one agent with a new task")
    void aContinuedHireKeepsTheEarlierHiresName() throws Exception {
        Map<String, Object> program = theStandInAcpProgram();
        HireTool hire = toolWithBrainsSetting(host, JSON.writeValueAsString(Map.of("claude-code", program)));
        Path seat = seatFile(CATALOGUER_SEAT);
        org.jawata.mcp.models.CallerIdentity principal = org.jawata.mcp.models.CallerIdentity.supplied("principal-d4-name");

        Map<String, Object> first = dataOf(asAChiefEngineersSession(principal, () -> hire.execute(hireWithBrief(seat, "HIREREMEMBER:bluebird"))));
        Map<String, Object> second = dataOf(asAChiefEngineersSession(principal, () -> hire.execute(hireWithBrief(seat, "HIRERECALL"))));
        Map<String, Object> elsewhere = dataOf(asAChiefEngineersSession(org.jawata.mcp.models.CallerIdentity.supplied("principal-d4-name-other"),
            () -> hire.execute(hireWithBrief(seat, "HIRERECALL"))));

        assertAll(
            () -> assertEquals(first.get("brainSessionId"), second.get("brainSessionId"), "CONTROL: the second hire did not continue the first"),
            () -> assertEquals(first.get("name"), second.get("name"), "the continued hire was given a new name, so its card shows a new agent"),
            () -> assertFalse(first.get("name").equals(elsewhere.get("name")), "a hire that continues nothing took another hire's name"));
    }

    @Test
    @DisplayName("D4, control: a hire of the same seat from ANOTHER principal session starts a session of its own and recalls nothing")
    void aHireFromAnotherPrincipalSessionContinuesNothing() throws Exception {
        Map<String, Object> program = theStandInAcpProgram();
        HireTool hire = toolWithBrainsSetting(host, JSON.writeValueAsString(Map.of("claude-code", program)));
        Path seat = seatFile(CATALOGUER_SEAT);

        asAChiefEngineersSession(org.jawata.mcp.models.CallerIdentity.supplied("principal-d4-one"), () -> hire.execute(hireWithBrief(seat, "HIREREMEMBER:bluebird")));
        Map<String, Object> other = dataOf(asAChiefEngineersSession(org.jawata.mcp.models.CallerIdentity.supplied("principal-d4-two"),
            () -> hire.execute(hireWithBrief(seat, "HIRERECALL"))));

        assertEquals("nothing", other.get("answer"), "another principal session's hire was handed the first one's conversation: " + other);
    }

    @Test
    @DisplayName("D4, control: a caller that sent no session id of its own has nothing remembered for it and nothing recalled")
    void aCallerWithNoSessionOfItsOwnContinuesNothing() throws Exception {
        Map<String, Object> program = theStandInAcpProgram();
        HireTool hire = toolWithBrainsSetting(host, JSON.writeValueAsString(Map.of("claude-code", program)));
        org.jawata.mcp.models.CallerIdentity anonymous = org.jawata.mcp.models.CallerIdentity.minted("http");
        Path seat = seatFile(CATALOGUER_SEAT);

        asAChiefEngineersSession(anonymous, () -> hire.execute(hireWithBrief(seat, "HIREREMEMBER:bluebird")));
        Map<String, Object> later = dataOf(asAChiefEngineersSession(anonymous, () -> hire.execute(hireWithBrief(seat, "HIRERECALL"))));

        assertEquals("nothing", later.get("answer"), "an anonymous caller's hire continued an earlier one: " + later);
    }

    @Test
    @DisplayName("S10 (F7): while a hire runs, its plan's waiting step is the issuing caller's to answer for and no other caller's")
    void aHiresPendingPlanBelongsToTheCallerThatIssuedIt() throws Exception {
        // A plan ends with its hire, so ownership is read while the hire is still running: from inside its own gate, which the hire calls
        // after the brain has answered and before the plan closes.
        java.util.List<Integer> issuerSees = new java.util.ArrayList<>();
        java.util.List<Integer> otherSees = new java.util.ArrayList<>();
        ToolRegistry registry = new ToolRegistry();
        registry.register(new Tool() {
            @Override public String getName() {
                return "compile_workspace";
            }
            @Override public String getDescription() {
                return "a gate fixture that notes who the ledger says its plan is waiting for";
            }
            @Override public Map<String, Object> getInputSchema() {
                return Map.of("type", "object", "properties", Map.of());
            }
            @Override public ToolResponse execute(JsonNode arguments) {
                issuerSees.add(plans.pendingWhere("principal-f7-issuer"::equals).size());
                otherSees.add(plans.pendingWhere("principal-f7-someone-else"::equals).size());
                return ToolResponse.success(Map.of("errorCount", 0));
            }
        });
        HireTool hire = toolWith(new StandsIn(host, aBrainThatAnswers()), events, registry);
        org.jawata.mcp.models.CallerIdentity issuer = org.jawata.mcp.models.CallerIdentity.supplied("principal-f7-issuer");
        JsonNode arguments = hireArgs(seatFile(CATALOGUER_SEAT));

        // The issuer is a chief engineer's own session, as in production (28h z25: a session that is no seat's may not hire as one).
        try (HireRegistry.Registration chief = HireRegistry.shared().begin("chief-engineer", "f7 issuer", "", "", Optional.empty())) {
            HireRegistry.shared().planOpened("principal-f7-issuer");
            dataOf(issuer.speaking(() -> hire.execute(arguments)));
        }

        assertAll(
            () -> assertTrue(!issuerSees.isEmpty(), "the gate never ran, so nothing was observed"),
            () -> assertEquals(1, issuerSees.get(0), "the issuer is told its own hire's step is pending"),
            () -> assertEquals(0, otherSees.get(0), "another caller was told about a hire it did not issue, and would hold its turn on it"));
    }

    @Test
    @DisplayName("S24 (M3): the caller a hire serves is the one captured when the call was made, even when another thread carries the call out")
    void theCallerIsTheOneCapturedWhenTheCallWasMadeNotTheOneOnTheThreadThatRunsIt() throws Exception {
        java.util.List<Integer> issuerSees = new java.util.ArrayList<>();
        java.util.List<Integer> otherSees = new java.util.ArrayList<>();
        ToolRegistry registry = new ToolRegistry();
        registry.register(new Tool() {
            @Override public String getName() {
                return "compile_workspace";
            }
            @Override public String getDescription() {
                return "a gate fixture that notes whether the ledger says its plan is waiting for the captured caller or for another one";
            }
            @Override public Map<String, Object> getInputSchema() {
                return Map.of("type", "object", "properties", Map.of());
            }
            @Override public ToolResponse execute(JsonNode arguments) {
                issuerSees.add(plans.pendingWhere("principal-m3-captured"::equals).size());
                otherSees.add(plans.pendingWhere("principal-m3-someone-else"::equals).size());
                return ToolResponse.success(Map.of("errorCount", 0));
            }
        });
        HireTool hire = toolWith(new StandsIn(host, aBrainThatAnswers()), events, registry);
        HireTool.HireCall call = new HireTool.HireCall(hireArgs(seatFile(CATALOGUER_SEAT)),
            java.util.Optional.of(org.jawata.mcp.models.CallerIdentity.supplied("principal-m3-captured")));

        // The thread that runs the call has no caller of its own: whatever the hire knows of who asked it, it was given in the call.
        java.util.concurrent.ExecutorService engineThread = java.util.concurrent.Executors.newSingleThreadExecutor();
        // 28h z156: the captured caller is a chief engineer the engine knows, because the hirer it names is now checked against it here.
        try (HireRegistry.Registration issuer = HireRegistry.shared().begin("chief-engineer", "m3-brief", "", "", Optional.empty())) {
            HireRegistry.shared().planOpened("principal-m3-captured");
            dataOf(engineThread.submit(() -> hire.hire(call)).get(60, java.util.concurrent.TimeUnit.SECONDS));
        } finally {
            engineThread.shutdownNow();
        }

        assertAll(
            () -> assertTrue(!issuerSees.isEmpty(), "the gate never ran, so nothing was observed"),
            () -> assertEquals(1, issuerSees.get(0), "the captured caller was not told its own hire's step is pending"),
            // A plan nobody owns is listed to every caller, so the issuer seeing it proves nothing: the other caller seeing none does.
            () -> assertEquals(0, otherSees.get(0), "the plan was listed to another caller: the hire read who asked from the thread running it, which had none"));
    }

    /** A brain that takes this many seconds to answer, so a hire of it outlasts a caller that gives up sooner. */
    private HostCommand aBrainThatTakes(int seconds) throws Exception {
        Path file = Files.createTempFile(dir, "brain-", ".sh");
        Files.writeString(file, """
            #!/bin/sh
            sleep %d
            echo '{"type":"assistant","message":{"role":"assistant","content":[{"type":"text","text":"I catalogued the execution package."}]}}'
            echo '{"type":"result","result":"done","total_cost_usd":0.07}'
            """.formatted(seconds));
        Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rwxr-xr-x"));
        return HostCommand.of(file.toString());
    }

    @Test
    @DisplayName("S24 (M7, T1 and T11): with the background setting on a long hire answers its caller at once with its identity and still ends done after the caller gave up; with it off the same call is still waiting when the caller gives up")
    void aBackgroundHireAnswersAtOnceAndEndsDoneWhateverTheCallerDid() throws Exception {
        String brief = "S24 background brief";
        java.util.concurrent.ExecutorService caller = java.util.concurrent.Executors.newCachedThreadPool(task -> {
            Thread thread = new Thread(task);
            thread.setDaemon(true);
            return thread;
        });
        try {
            // THE CONTROL: a tool that waits for the hire, the brain takes four seconds, and the caller's own request gives up after one. The call
            // is still waiting then: this is the failure the long hire showed under Cursor's agent, a call that outlives its caller's patience.
            HireTool foreground = new Finishing(new StandsIn(host, aBrainThatTakes(4)), artifacts, plans, () -> events, () -> aRegistryWithACleanGate(),
                () -> new SelfEndpoint("http://127.0.0.1:1/mcp", "test-token"), null, () -> held(java.util.Map.of()), null);
            java.util.concurrent.Future<ToolResponse> waiting = caller.submit(() -> foreground.execute(hireArgs(seatFile(CATALOGUER_SEAT))));
            org.junit.jupiter.api.Assertions.assertThrows(java.util.concurrent.TimeoutException.class, () -> waiting.get(1, java.util.concurrent.TimeUnit.SECONDS),
                "a call that waits for the hire was expected to still be running after a second");
            waiting.get(30, java.util.concurrent.TimeUnit.SECONDS);

            // THE PLAIN TOOL: the same hire runs on the engine's own thread and answers inside the caller's second with who it is and no result.
            HireTool background = plainToolWithSettings(new StandsIn(host, aBrainThatTakes(4)), Map.of());
            java.util.concurrent.Future<ToolResponse> answering = caller.submit(() -> background.execute(hireWithBrief(seatFile(CATALOGUER_SEAT), brief)));
            Map<String, Object> started = dataOf(answering.get(1, java.util.concurrent.TimeUnit.SECONDS));

            // AND IT ENDS DONE, not failed, although the caller has long since stopped waiting: its answer lands in the registry, under its brief.
            com.fasterxml.jackson.databind.JsonNode ended = null;
            for (int i = 0; i < 300 && ended == null; i++) {
                java.util.Optional<com.fasterxml.jackson.databind.JsonNode> answer = org.jawata.mcp.execution.HireRegistry.shared().answerOf("cataloguer", brief);
                if (answer.isPresent() && answer.get().has("plan")) {
                    ended = answer.get();
                } else {
                    Thread.sleep(100);
                }
            }
            com.fasterxml.jackson.databind.JsonNode recorded = ended;
            assertAll(
                () -> assertTrue(started.get("hireId") instanceof String id && !id.isBlank(), "the at-once answer has no plan id: " + started),
                () -> assertTrue(started.get("name") instanceof String name && !name.isBlank(), "the at-once answer has no name: " + started),
                () -> assertEquals("running", started.get("state"), "the at-once answer does not say the hire is running"),
                () -> assertEquals("cataloguer", started.get("hired")),
                () -> org.junit.jupiter.api.Assertions.assertNotNull(recorded, "the hire never recorded its answer after the caller stopped waiting"),
                () -> assertEquals(started.get("hireId"), recorded == null ? null : recorded.path("plan").asText(), "the answer the hire recorded is for another plan"),
                () -> assertTrue(recorded != null && recorded.path("cleanExit").asBoolean(true), "the long hire did not end done: " + recorded));
        } finally {
            caller.shutdownNow();
        }
    }

    @Test
    @DisplayName("S24 (M13, T5): a hire whose claim overlaps a running agent's is refused naming the holder before anything starts, and a hire whose claim overlaps nothing runs")
    void aClaimThatOverlapsIsRefusedBeforeAnythingStarts() throws Exception {
        java.util.concurrent.CountDownLatch held = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.CountDownLatch release = new java.util.concurrent.CountDownLatch(1);
        Thread holder = new Thread(() -> {
            try (org.jawata.mcp.execution.HireRegistry.Registration registration =
                     org.jawata.mcp.execution.HireRegistry.shared().begin("developer", "m13 tool holder", "", "m13-tool-chat", Optional.empty())) {
                registration.claim(List.of(dir.toAbsolutePath().normalize().resolve("src/Held.java").toString().replace('\\', '/')));
                org.jawata.mcp.execution.HireRegistry.shared().planOpened("m13-tool-holder-plan");
                held.countDown();
                release.await();
            } catch (InterruptedException ended) {
                Thread.currentThread().interrupt();
            }
        });
        holder.setDaemon(true);
        holder.start();
        try {
            assertTrue(held.await(5, java.util.concurrent.TimeUnit.SECONDS), "the holder did not start");
            ObjectNode overlapping = (ObjectNode) hireArgs(seatFile(CATALOGUER_SEAT));
            // 28h Stage 28 item 10 rule 5: a relative path is read from the hire's working directory
            overlapping.putArray("claims").add("src/Held.java");
            ObjectNode apart = (ObjectNode) hireArgs(seatFile(CATALOGUER_SEAT));
            apart.putArray("claims").add("src/Other.java");
            ObjectNode aPackageName = (ObjectNode) hireArgs(seatFile(CATALOGUER_SEAT));
            aPackageName.putArray("claims").add("org.m13.tool.held");

            ToolResponse notAPath = toolWith(aHostThatMustNotSpawn(), events, aRegistryWithACleanGate()).execute(aPackageName);
            assertFalse(notAPath.isSuccess(), "a package name was taken as a claim, which would hold nothing");
            assertTrue(String.valueOf(notAPath.getError()).contains("org.m13.tool.held") && String.valueOf(notAPath.getError()).contains("path"),
                "the refusal does not say that a claim is a path: " + notAPath.getError());
            ToolResponse refused = toolWith(aHostThatMustNotSpawn(), events, aRegistryWithACleanGate()).execute(overlapping);
            ToolResponse ran = toolWith(new StandsIn(host, aBrainThatAnswers()), events, aRegistryWithACleanGate()).execute(apart);

            assertAll(
                () -> assertFalse(refused.isSuccess(), "an overlapping claim was accepted"),
                () -> assertTrue(String.valueOf(refused.getError()).contains("developer") && String.valueOf(refused.getError()).contains("m13-tool-holder-plan"),
                    "the refusal does not name who holds the package: " + refused.getError()),
                () -> assertTrue(ran.isSuccess(), "the control: a claim that overlaps nothing was refused: " + ran.getError()));
        } finally {
            release.countDown();
            holder.join(5_000);
        }
    }

    @Test
    @DisplayName("28h z132: no number of running hires refuses another, even where a host still sets the old cap setting")
    void noNumberOfRunningHiresRefusesAnother() throws Exception {
        java.util.concurrent.CountDownLatch out = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.CountDownLatch release = new java.util.concurrent.CountDownLatch(1);
        Thread running = new Thread(() -> {
            try (org.jawata.mcp.execution.HireRegistry.Registration registration =
                     org.jawata.mcp.execution.HireRegistry.shared().begin("developer", "m14 cap holder", "", "m14-cap-chat", Optional.empty())) {
                org.jawata.mcp.execution.HireRegistry.shared().planOpened("m14-cap-holder-plan");
                out.countDown();
                release.await();
            } catch (InterruptedException ended) {
                Thread.currentThread().interrupt();
            }
        });
        running.setDaemon(true);
        running.start();
        try {
            assertTrue(out.await(5, java.util.concurrent.TimeUnit.SECONDS), "the running hire did not start");
            // One hire is running and the host still says it allows one: the next one starts all the same.
            HireTool tool = plainToolWithSettings(new StandsIn(host, aBrainThatAnswers()), Map.of("jawata.hire.maxRunning", "1"));
            ToolResponse started = tool.execute(hireArgs(seatFile(CATALOGUER_SEAT)));

            assertTrue(started.isSuccess(), "a hire was refused for the number already running: " + started.getError());
        } finally {
            release.countDown();
            running.join(5_000);
            untilThatHireHasLeft();
        }
    }

    /**
     * A hire tool that runs the hire on the calling thread and answers with its finished result, which is what {@code execute} did before a hire
     * answered at once. The cases that read gates, journals and brains in the answer use it; the at-once answer has its own cases, on the plain tool.
     */
    /** The choice the fixtures hire under. Production has no such fill-in; a test that sets the key itself is left alone. */
    private static final String FIXTURE_CHOICES = "cataloguer=claude-code/claude-sonnet-5;developer=claude-code/claude-sonnet-5;"
        + "pm=claude-code/claude-sonnet-5;consultant=claude-code/claude-sonnet-5;test-manager=claude-code/claude-sonnet-5;"
        + "observer=claude-code/claude-sonnet-5;chief-engineer=claude-code/claude-sonnet-5;senior-developer=claude-code/claude-sonnet-5";
    private static final String FIXTURE_REGISTRY = "{\"claude-code\":{\"vendor\":\"anthropic\",\"model\":\"claude-sonnet-5\"},"
        + "\"cursor\":{\"vendor\":\"cursor\",\"model\":\"Sonnet\"},\"codex\":{\"vendor\":\"openai\",\"model\":\"codex\"},"
        + "\"copilot\":{\"vendor\":\"github\",\"model\":\"copilot\"},\"antigravity\":{\"vendor\":\"google\",\"model\":\"gemini\"}}";

    /** The choice for the seat this thread is hiring, taken from the seat file the test named, so a cursor fixture is stored as cursor. */
    private static final ThreadLocal<String> FILE_CHOICE = new ThreadLocal<>();

    private static org.jawata.spi.host.EngineSettings held(java.util.Map<String, String> given) {
        return key -> {
            if (given != null && given.containsKey(key)) {
                return java.util.Optional.ofNullable(given.get(key));
            }
            if (SettingKeys.SEATS_BRAINS.name().equals(key)) {
                String fromFile = FILE_CHOICE.get();
                return java.util.Optional.of(fromFile != null ? fromFile : FIXTURE_CHOICES);
            }
            if (HireTool.BRAINS_SETTING.equals(key)) {
                return java.util.Optional.of(FIXTURE_REGISTRY);
            }
            return java.util.Optional.empty();
        };
    }

    @Test
    @DisplayName("28h Stage 28 (i) M4: a hire that entered a sprint plan while it ran answers with planStanding, passed and total as the ledger holds them")
    @SuppressWarnings("unchecked")
    void aHireThatEnteredASprintPlanAnswersWithItsStanding() throws Exception {
        // A pm enters its sprint plan while its hire runs, owned by the hire's plan id. The stand-in brain cannot call plan_steps, so the gate of
        // the hire's one step enters the plan in its place: it runs inside the hire, before the answer is accounted.
        java.util.concurrent.atomic.AtomicReference<String> owner = new java.util.concurrent.atomic.AtomicReference<>();
        ToolRegistry registry = new ToolRegistry();
        registry.register(new Tool() {
            @Override
            public String getName() {
                return "compile_workspace";
            }

            @Override
            public String getDescription() {
                return "a gate fixture that enters a sprint plan for the hire it gates";
            }

            @Override
            public Map<String, Object> getInputSchema() {
                return Map.of("type", "object", "properties", Map.of());
            }

            @Override
            public ToolResponse execute(JsonNode arguments) {
                String hirePlan = plans.view().stream().filter(plan -> plans.marks(plan.id()).isEmpty()).findFirst().orElseThrow().id().value();
                if (owner.compareAndSet(null, hirePlan)) {
                    org.jawata.mcp.step.PlanId entered = plans.openSprint("the sprint of " + hirePlan, "", List.of(
                        new org.jawata.mcp.learn.PlannedStep("Compile", "compile_workspace", JSON.createObjectNode(), null, false, false),
                        new org.jawata.mcp.learn.PlannedStep("Review", "get_diagnostics", JSON.createObjectNode(), null, true, false)));
                    plans.ownedBy(entered, hirePlan);
                }
                return ToolResponse.success(Map.of("errorCount", 0));
            }
        });
        HireTool hire = toolWith(new StandsIn(host, aBrainThatAnswers().withSeparateStderr()), events, registry);

        Map<String, Object> data = dataOf(hire.execute(hireArgs(seatFile(CATALOGUER_SEAT))));

        assertEquals(data.get("plan"), owner.get(), "the gate did not see the hire's own plan; the answer's keys: " + data.keySet());
        assertTrue(data.get("planStanding") instanceof Map, "no planStanding in the answer; its keys: " + data.keySet());
        Map<String, Object> standing = (Map<String, Object>) data.get("planStanding");
        assertAll(
            () -> assertEquals(0, standing.get("passed")),
            () -> assertEquals(2, standing.get("total")),
            () -> assertEquals(plans.standingOf(owner.get()).orElseThrow().asMap(), standing));
    }

    @Test
    @DisplayName("28h Stage 28 (i) M4, the control: a hire that entered no sprint plan answers with no planStanding key, never a null")
    void aHireThatEnteredNoSprintPlanAnswersWithNoStanding() throws Exception {
        HireTool hire = toolWith(new StandsIn(host, aBrainThatAnswers().withSeparateStderr()), events, aRegistryWithACleanGate());

        Map<String, Object> data = dataOf(hire.execute(hireArgs(seatFile(CATALOGUER_SEAT))));

        assertAll(
            () -> assertTrue(data.containsKey("plan"), "the hire was not accounted; its keys: " + data.keySet()),
            () -> assertFalse(data.containsKey("planStanding"), "a hire with no entered plan was given a planStanding: " + data.get("planStanding")));
    }

    private static final class Finishing extends HireTool {

        Finishing(HostProcesses host, RuntimeArtifactStore artifacts, PlanLedger plans, java.util.function.Supplier<LearnerEventStore> journal,
                  java.util.function.Supplier<ToolRegistry> registry) {
            this(host, artifacts, plans, journal, registry, () -> null);
        }

        Finishing(HostProcesses host, RuntimeArtifactStore artifacts, PlanLedger plans, java.util.function.Supplier<LearnerEventStore> journal,
                  java.util.function.Supplier<ToolRegistry> registry, java.util.function.Supplier<SelfEndpoint> self) {
            super(host, artifacts, plans, journal, registry, self, () -> null, () -> held(java.util.Map.of()), null, () -> null);
        }

        Finishing(HostProcesses host, RuntimeArtifactStore artifacts, PlanLedger plans, java.util.function.Supplier<LearnerEventStore> journal,
                  java.util.function.Supplier<ToolRegistry> registry, java.util.function.Supplier<SelfEndpoint> self,
                  java.util.function.Supplier<org.jawata.mcp.knowledge.ExperienceStore> rules,
                  java.util.function.Supplier<org.jawata.spi.host.EngineSettings> settings, java.util.function.Function<String, AreaMap> area) {
            super(host, artifacts, plans, journal, registry, self, rules, settings, area, () -> null);
        }

        Finishing(HostProcesses host, RuntimeArtifactStore artifacts, PlanLedger plans, java.util.function.Supplier<LearnerEventStore> journal,
                  java.util.function.Supplier<ToolRegistry> registry, java.util.function.Supplier<SelfEndpoint> self,
                  java.util.function.Supplier<org.jawata.spi.lang.SourceUnits> sourceUnits) {
            super(host, artifacts, plans, journal, registry, self, null, () -> held(java.util.Map.of()), null, sourceUnits);
        }

        @Override
        public ToolResponse execute(JsonNode arguments) {
            String seat = arguments.path("seat").asText("cataloguer");
            String brain = "claude-code";
            String model = null;
            String file = arguments.path("seatFile").asText("");
            if (!file.isBlank()) {
                try {
                    String body = java.nio.file.Files.readString(java.nio.file.Path.of(file));
                    java.util.regex.Matcher brains = java.util.regex.Pattern.compile("(?m)^brain:\\s*(\\S+)").matcher(body);
                    if (brains.find()) {
                        brain = brains.group(1);
                    }
                    java.util.regex.Matcher models = java.util.regex.Pattern.compile("(?m)^model:\\s*(.+)$").matcher(body);
                    if (models.find() && !models.group(1).isBlank()) {
                        model = models.group(1).strip();
                    }
                } catch (java.io.IOException ignored) {
                    // a missing file is the hire tool's own refusal
                }
            }
            FILE_CHOICE.set(seat + "=" + brain + (model == null ? "" : "/" + model));
            try {
                return runAndKeep(arguments, new HireCall(arguments, org.jawata.mcp.models.CallerIdentity.serving()));
            } finally {
                FILE_CHOICE.remove();
            }
        }
    }

    /** The arguments of a hire on an engine whose seats are sealed: the seat is named, and no file is. */
    private ObjectNode sealedHireArgs(String seatName) {
        ObjectNode args = (ObjectNode) hireArgs(dir, seatName);
        args.remove("seatFile");
        return args;
    }

    @Test
    @DisplayName("28k D15: an engine whose seats are sealed hires a seat by its name alone, from the seat sealed in it")
    void aSealedEngineHiresASeatByName() throws Exception {
        StandsIn processes = new StandsIn(host, aBrainThatAnswers());
        ToolResponse response = toolWithSealedSeats(processes, Map.of(SettingKeys.SEATS_SEALED.name(), "true",
            SettingKeys.SEATS_BRAINS.name(), "cataloguer=claude-code/claude-sonnet-5")).execute(sealedHireArgs("cataloguer"));

        assertAll(
            () -> assertTrue(response.isSuccess(), String.valueOf(response.getError())),
            () -> assertFalse(processes.asked().isEmpty(), "no brain was started for the sealed seat"),
            () -> assertTrue(String.valueOf(processes.asked()).contains("Describe every member of org.jawata.mcp.execution."),
                "the brain was not given the brief: " + processes.asked()));
    }

    @Test
    @DisplayName("28k D15: on a sealed engine a seat file named by path is refused and nothing is started; a seat no file seals is refused by name")
    void aSealedEngineRefusesASeatFileAndAnUnknownSeat() throws Exception {
        Map<String, String> sealed = Map.of(SettingKeys.SEATS_SEALED.name(), "true");
        ToolResponse byPath = toolWithSettings(aHostThatMustNotSpawn(), sealed).execute(hireArgs(seatFile(CATALOGUER_SEAT)));
        ToolResponse unknown = toolWithSettings(aHostThatMustNotSpawn(), sealed).execute(sealedHireArgs("nobody"));

        assertAll(
            () -> assertFalse(byPath.isSuccess(), "a seat file was hired on a sealed engine"),
            () -> assertTrue(String.valueOf(byPath.getError()).contains("refused"), String.valueOf(byPath.getError())),
            () -> assertFalse(unknown.isSuccess(), "a seat nothing seals was hired"),
            () -> assertTrue(String.valueOf(unknown.getError()).contains("no seat named 'nobody'"), String.valueOf(unknown.getError())));
    }

    @Test
    @DisplayName("28k D15: a sealed seat switched off in the seat settings is refused and no brain is started; the control is the same seat on")
    void aSealedSeatSwitchedOffIsRefused() throws Exception {
        ToolResponse off = toolWithSealedSeats(aHostThatMustNotSpawn(),
            Map.of(SettingKeys.SEATS_SEALED.name(), "true", SettingKeys.SEATS_OFF.name(), "cataloguer")).execute(sealedHireArgs("cataloguer"));
        StandsIn on = new StandsIn(host, aBrainThatAnswers());
        ToolResponse control = toolWithSealedSeats(on,
            Map.of(SettingKeys.SEATS_SEALED.name(), "true", SettingKeys.SEATS_OFF.name(), "pm",
                SettingKeys.SEATS_BRAINS.name(), "cataloguer=claude-code/claude-sonnet-5")).execute(sealedHireArgs("cataloguer"));

        assertAll(
            () -> assertFalse(off.isSuccess(), "a switched-off sealed seat was hired"),
            () -> assertTrue(String.valueOf(off.getError()).contains("switched off"), String.valueOf(off.getError())),
            () -> assertTrue(control.isSuccess(), String.valueOf(control.getError())),
            () -> assertFalse(on.asked().isEmpty(), "the seat that is on was not started"));
    }

    @Test
    @DisplayName("28k D15: on a sealed engine the brain and model stored for a seat in the seat settings are the ones the hire runs on")
    void aSealedSeatRunsOnTheModelItsSettingsStore() throws Exception {
        StandsIn stored = new StandsIn(host, aBrainThatAnswers());
        toolWithSealedSeats(stored, Map.of(SettingKeys.SEATS_SEALED.name(), "true", SettingKeys.SEATS_BRAINS.name(), "cataloguer=claude-code/stored-model"))
            .execute(sealedHireArgs("cataloguer"));
        StandsIn none = new StandsIn(host, aBrainThatAnswers());
        toolWithSealedSeats(none, Map.of(SettingKeys.SEATS_SEALED.name(), "true")).execute(sealedHireArgs("cataloguer"));

        assertAll(
            () -> assertEquals("stored-model", modelOf(stored.asked()), String.valueOf(stored.asked())),
            () -> assertFalse(String.valueOf(none.asked()).contains("stored-model"), "a model was stored where none was set: " + none.asked()));
    }

    @Test
    @DisplayName("28k D15: on a sealed engine a seat moved in the stored workflow is hired only by the parent it was moved under")
    void aSealedSeatIsHiredOnlyByTheParentItsStoredWorkflowGivesIt() throws Exception {
        Map<String, String> moved =Map.of(SettingKeys.SEATS_SEALED.name(), "true", SettingKeys.SEATS_WORKFLOW.name(), "cataloguer=pm,worker",
            SettingKeys.SEATS_BRAINS.name(), "cataloguer=claude-code/claude-sonnet-5");
        ToolResponse byOldParent = toolWithSealedSeats(aHostThatMustNotSpawn(), moved).execute(sealedHireArgs("cataloguer"));
        ObjectNode byNewParent = sealedHireArgs("cataloguer");
        byNewParent.put("hirer", "pm");
        // the stored workflow makes the cataloguer a worker here, and a worker's brief carries a numbered instruction (28hb-19)
        byNewParent.put("brief", byNewParent.path("brief").asText() + "\n\nINSTRUCTION 1\nBUILD: a description of every member of the package\nTESTS: none; the stand-in writes nothing\n");
        StandsIn processes = new StandsIn(host, aBrainThatAnswers());
        ToolResponse moves = toolWithSealedSeats(processes, moved).execute(byNewParent);

        assertAll(
            () -> assertFalse(byOldParent.isSuccess(), "the seat's old parent could still hire it after it moved"),
            () -> assertTrue(String.valueOf(byOldParent.getError()).contains("its hirer is pm"), String.valueOf(byOldParent.getError())),
            () -> assertTrue(moves.isSuccess(), "the parent it was moved under could not hire it: " + moves.getError()),
            () -> assertFalse(processes.asked().isEmpty(), "no brain was started for the hire its new parent made"));
    }

    @Test
    @DisplayName("28k D15, the control: an engine whose seats are not sealed still requires a seat file")
    void anUnsealedEngineStillNeedsASeatFile() throws Exception {
        ToolResponse response = toolWithSettings(aHostThatMustNotSpawn(), Map.of()).execute(sealedHireArgs("cataloguer"));
        assertAll(
            () -> assertFalse(response.isSuccess(), "an unsealed engine hired a seat it was given no file for"),
            () -> assertTrue(String.valueOf(response.getError()).contains("seatFile"), String.valueOf(response.getError())));
    }

    /** The seat of a developer whose file names no brain and no model: the shipped default under whatever the Seats page stores. */
    private static final String DEVELOPER_SEAT_WITHOUT_BRAIN_OR_MODEL = CATALOGUER_SEAT.replace("brain: claude-code\n", "").replace("model: claude-sonnet-5\n", "").replace("name: cataloguer", "name: developer");

    /** The same developer, whose file names the cursor brain (opted in to its writes) and the model Sonnet. */
    private static final String DEVELOPER_SEAT_ON_CURSOR = CATALOGUER_SEAT.replace("name: cataloguer", "name: developer").replace("brain: claude-code", "brain: cursor\naccepts_uncontained_writes: true")
        .replace("model: claude-sonnet-5", "model: Sonnet");

    private static Object brainFieldOf(Map<String, Object> answer, String field) {
        return ((Map<?, ?>) answer.get("brain")).get(field);
    }

    @Test
    @DisplayName("a stored display name is not what the command line is given: Haiku 5.5 starts as haiku, and the record keeps the display name")
    void aStoredDisplayNameIsNotTheCommandLineFlag() throws Exception {
        StandsIn started = new StandsIn(host, aBrainThatAnswers());
        Map<String, Object> answer = dataOf(toolWithSettings(started,
            Map.of(SettingKeys.SEATS_BRAINS.name(), "developer=claude-code/Haiku 5.5")).execute(hireArgs(seatFile(DEVELOPER_SEAT_WITHOUT_BRAIN_OR_MODEL), "developer")));
        int flag = started.asked().indexOf("--model");
        String launched = flag < 0 ? "" : started.asked().get(flag + 1);

        assertAll(
            () -> assertEquals("Haiku 5.5", brainFieldOf(answer, "model"), "the record must keep the display name: " + answer),
            () -> assertTrue(flag >= 0, "no --model was passed: " + started.asked()),
            () -> assertFalse(launched.contains(" "), "the program was given the display name, which it refuses: " + started.asked()),
            () -> assertTrue(launched.equals("haiku") || launched.startsWith("claude-haiku"), "the program value was not haiku: " + started.asked()));
    }

    @Test
    @DisplayName("z14 rule 1 (a): on an engine whose seats are not sealed, the brain and model the Seats page stores for a seat are the ones a hire of a seat file that names none runs on")
    void anUnsealedHireRunsOnTheBrainAndModelTheSeatSettingsStore() throws Exception {
        StandsIn started = new StandsIn(host, aBrainThatAnswers());
        Map<String, Object> answer = dataOf(toolWithSettings(started,
            Map.of(SettingKeys.SEATS_BRAINS.name(), "developer=claude-code/Haiku 5.5")).execute(hireArgs(seatFile(DEVELOPER_SEAT_WITHOUT_BRAIN_OR_MODEL), "developer")));
        int flag = started.asked().indexOf("--model");
        String plan = (String) answer.get("plan");
        JsonNode detail = JSON.readTree(events.eventsOfSession(plan).orElseThrow().get(0).detailJson());

        assertAll(
            () -> assertEquals("claude-code", brainFieldOf(answer, "brain"), String.valueOf(answer)),
            () -> assertEquals("Haiku 5.5", brainFieldOf(answer, "model"), String.valueOf(answer)),
            // Old assertion: the flag equalled "Haiku 5.5", the display name. Claude refuses that name. The flag is the program value; the record above keeps the display name.
            () -> assertTrue(flag >= 0 && "haiku".equals(started.asked().get(flag + 1)), "the dialect was not started on the program value: " + started.asked()),
            () -> assertEquals("Haiku 5.5", detail.path("model").asText(), "the journal recorded another model: " + detail));
    }

    @Test
    @DisplayName("z14 rule 1 (b): the stored brain and model are above the seat file's own: a file naming cursor and Sonnet still runs on what the settings store")
    void aStoredBrainAndModelAreAboveTheSeatFilesOwn() throws Exception {
        Map<String, Object> answer = dataOf(toolWithSettings(new StandsIn(host, aBrainThatAnswers()),
            Map.of(SettingKeys.SEATS_BRAINS.name(), "developer=claude-code/Haiku 5.5")).execute(hireArgs(seatFile(DEVELOPER_SEAT_ON_CURSOR), "developer")));

        assertAll(
            () -> assertEquals("claude-code", brainFieldOf(answer, "brain"), String.valueOf(answer)),
            () -> assertEquals("Haiku 5.5", brainFieldOf(answer, "model"), String.valueOf(answer)));
    }

    @Test
    @DisplayName("with nothing stored the hire is refused, names the seat and where to set it, and starts no process")
    void withNothingStoredTheHireIsRefused() throws Exception {
        // Old assertion: the file's cursor and Sonnet were the hire. The file is not a choice.
        ToolResponse refused = toolWithSettings(aHostThatMustNotSpawn(), Map.of(SettingKeys.SEATS_BRAINS.name(), ""))
            .execute(hireArgs(seatFile(DEVELOPER_SEAT_ON_CURSOR), "developer"));
        assertAll(
            () -> assertFalse(refused.isSuccess(), "a hire with nothing stored was started"),
            () -> assertTrue(String.valueOf(refused.getError()).contains("developer"), String.valueOf(refused.getError())),
            () -> assertTrue(String.valueOf(refused.getError()).contains("Seats page"), String.valueOf(refused.getError())));
    }

    @Test
    @DisplayName("28h Stage 27 (z21): the hire's answer names the PATH the engine, and so the brain it started, has, so a tool the hire could not find can be read against it")
    void theAnswerNamesThePathTheBrainWasStartedWith() throws Exception {
        Map<String, Object> answer = dataOf(toolWithSettings(new StandsIn(host, aBrainThatAnswers()), Map.of())
            .execute(hireArgs(seatFile(DEVELOPER_SEAT_ON_CURSOR), "developer")));

        // the runner's own environment may hold no PATH, so the answer says so in words and the check cannot pass on two nulls
        assertEquals(java.util.Optional.ofNullable(System.getenv("PATH")).orElse("NOT SET"), answer.get("brainPath"), String.valueOf(answer.keySet()));
    }

    @Test
    @DisplayName("z14 rule 1 (d): a brain stored for the seat that is not a brain a hire can start refuses the hire INVALID_PARAMETER and starts nothing")
    void aStoredBrainNoHireCanStartIsRefusedOnAnUnsealedEngine() throws Exception {
        ToolResponse refused = toolWithSettings(aHostThatMustNotSpawn(), Map.of(SettingKeys.SEATS_BRAINS.name(), "developer=nonsense"))
            .execute(hireArgs(seatFile(DEVELOPER_SEAT_WITHOUT_BRAIN_OR_MODEL), "developer"));

        assertAll(
            () -> assertFalse(refused.isSuccess(), "a hire ran on a brain the settings store that no hire can start"),
            () -> assertTrue(String.valueOf(refused.getError()).contains("PRECONDITION_NOT_MET"), String.valueOf(refused.getError())),
            () -> assertTrue(String.valueOf(refused.getError()).contains("nonsense"), String.valueOf(refused.getError())));
    }

    @Test
    @DisplayName("z132: no hire ends because of a number: a seat's ttl_secs, cost_budget_usd and max_tool_steps limit nothing, and the figures are still counted")
    void noHireEndsBecauseOfANumber() throws Exception {
        Path file = Files.createTempFile(dir, "brain-", ".sh");
        Files.writeString(file, """
            #!/bin/sh
            echo '{"type":"assistant","message":{"role":"assistant","content":[{"type":"tool_use"},{"type":"tool_use"},{"type":"tool_use"}]}}'
            sleep 3
            echo '{"type":"assistant","message":{"role":"assistant","content":[{"type":"text","text":"finished my work"}]}}'
            echo '{"type":"result","result":"done","total_cost_usd":5.0}'
            """);
        Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rwxr-xr-x"));
        String tight = CATALOGUER_SEAT.replace("ttl_secs: 900", "ttl_secs: 1")
            .replace("cost_budget_usd: 2.0", "cost_budget_usd: 0.01").replace("max_tool_steps: 80", "max_tool_steps: 1");
        StandsIn started = new StandsIn(host, HostCommand.of(file.toString()));

        Map<String, Object> answer = dataOf(toolWithSettings(started, Map.of()).execute(hireArgs(seatFile(tight))));

        assertAll(
            () -> assertEquals(false, answer.get("timedOut"), "the hire was ended by the clock: " + answer),
            () -> assertEquals(null, answer.get("stoppedBy"), "the hire was stopped for a number: " + answer),
            () -> assertTrue(String.valueOf(answer.get("answer")).contains("finished my work"), "the hire did not run to its end: " + answer),
            () -> assertEquals(5.0, ((Number) answer.get("costUsd")).doubleValue(), 1e-9, "its cost is no longer counted: " + answer),
            () -> assertFalse(started.asked().contains("--max-turns"), "the brain was given a turn limit: " + started.asked()));
    }

    @Test
    @DisplayName("28h z156: a hire runs on the engine's own thread, and the hirer is still checked against the caller's own seat there")
    void theHirerIsCheckedOnTheEnginesOwnThread() throws Exception {
        HireRegistry hires = HireRegistry.shared();
        try (HireRegistry.Registration developer = hires.begin("developer", "z156-brief", "", "", Optional.empty())) {
            hires.planOpened("plan-z156-developer");
            ObjectNode claimed = (ObjectNode) hireArgs(seatFile(CATALOGUER_SEAT));
            HireTool asTheEngineRunsIt = plainToolWithSettings(aHostThatMustNotSpawn(),
                Map.of(SettingKeys.SEATS_BRAINS.name(), "cataloguer=claude-code/claude-sonnet-5"));

            ToolResponse refused = org.jawata.mcp.models.CallerIdentity.supplied("plan-z156-developer").speaking(() -> asTheEngineRunsIt.execute(claimed));

            assertAll(
                () -> assertFalse(refused.isSuccess(), "a developer's session was let hire as the chief engineer"),
                () -> assertTrue(String.valueOf(refused.getError()).contains("developer"), "the refusal does not name the caller's seat: " + refused.getError()));
        }
    }

    @Test
    @DisplayName("28h z27: a full test run asked for as a hire's check is refused unless the hirer is the test manager, since the check itself runs under no caller")
    void aFullRunAsACheckIsJudgedAgainstTheHirer() throws Exception {
        HireRegistry hires = HireRegistry.shared();
        ObjectNode withAFullRun = (ObjectNode) hireArgs(seatFile(CATALOGUER_SEAT));
        withAFullRun.set("steps", JSON.createArrayNode().add(JSON.createObjectNode().put("tool", "run_tests")
            .set("arguments", JSON.createObjectNode().put("fullRun", true).put("reason", "all of it"))));
        HireTool tool = toolWith(aHostThatMustNotSpawn(), events, aRegistryWithACleanGate());
        ObjectNode withAPackageRun = (ObjectNode) hireArgs(seatFile(CATALOGUER_SEAT));
        ObjectNode packageRun = JSON.createObjectNode();
        packageRun.putObject("scope").put("kind", "package").put("packageName", "org.jawata.mcp.tools");
        withAPackageRun.set("steps", JSON.createArrayNode().add(JSON.createObjectNode().put("tool", "run_tests").set("arguments", packageRun)));
        ToolResponse refused;
        ToolResponse refusedPackage;
        try (HireRegistry.Registration lead = hires.begin("chief-engineer", "z27-gate-brief", "", "", Optional.empty())) {
            hires.planOpened("plan-z27-gate-lead");
            refused = org.jawata.mcp.models.CallerIdentity.supplied("plan-z27-gate-lead").speaking(() -> tool.execute(withAFullRun));
            refusedPackage = org.jawata.mcp.models.CallerIdentity.supplied("plan-z27-gate-lead").speaking(() -> tool.execute(withAPackageRun));
        }
        // CONTROL: the test manager cannot call run_tests itself, so the run it is hired for is declared as a check by whoever hires it.
        ObjectNode ofTheTestManager = (ObjectNode) hireArgs(seatFile(CATALOGUER_SEAT.replace("name: cataloguer", "name: test-manager")), "test-manager");
        ofTheTestManager.put("hirer", "pm");
        ofTheTestManager.set("steps", withAFullRun.get("steps"));
        HireTool leads = hireOnABrainThatTakesTurns(host);
        ToolResponse checkpoint;
        try (HireRegistry.Registration pm = hires.begin("pm", "z27-gate-pm-brief", "", "", Optional.empty())) {
            hires.planOpened("plan-z27-gate-pm");
            checkpoint = org.jawata.mcp.models.CallerIdentity.supplied("plan-z27-gate-pm").speaking(() -> leads.execute(ofTheTestManager));
        }

        assertAll(
            () -> assertFalse(refused.isSuccess(), "a chief engineer had a full run made as a check of its hire"),
            () -> assertTrue(String.valueOf(refused.getError()).contains("test-manager"), String.valueOf(refused.getError())),
            () -> assertFalse(refusedPackage.isSuccess(), "a chief engineer had a package-wide run made as a check of its hire"),
            () -> assertTrue(String.valueOf(refusedPackage.getError()).contains("package-wide"), String.valueOf(refusedPackage.getError())),
            () -> assertTrue(checkpoint.isSuccess(), "CONTROL: a hire of the test manager with its full run was refused: " + checkpoint.getError()));
    }

    /** A seats folder holding the cataloguer's file, as a studio-started engine is given one, and the settings that name it. */
    private Map<String, String> settingsWithASeatsFolder() throws Exception {
        Path seats = Files.createTempDirectory(dir, "seats-");
        Files.writeString(seats.resolve("cataloguer.md"), CATALOGUER_SEAT);
        return Map.of(org.jawata.mcp.execution.ScheduledHires.SEATS_SETTING, seats.toString(),
            SettingKeys.SEATS_BRAINS.name(), "cataloguer=claude-code/claude-sonnet-5");
    }

    @Test
    @DisplayName("28h z88: a hire names the seat and the engine reads its file from its own seats folder; a name no file carries is refused with the names")
    void aHireNamesTheSeatAndTheEngineFindsItsFile() throws Exception {
        StandsIn processes = new StandsIn(host, aBrainThatAnswers());
        Map<String, String> settings = settingsWithASeatsFolder();

        ToolResponse named = toolWithSettings(processes, settings).execute(sealedHireArgs("cataloguer"));
        ToolResponse unknown = toolWithSettings(aHostThatMustNotSpawn(), settings).execute(sealedHireArgs("nobody"));

        assertAll(
            () -> assertTrue(named.isSuccess(), String.valueOf(named.getError())),
            () -> assertFalse(processes.asked().isEmpty(), "no brain was started for the named seat"),
            () -> assertFalse(unknown.isSuccess(), "a seat no file carries was hired"),
            () -> assertTrue(String.valueOf(unknown.getError()).contains("no seat named 'nobody'") && String.valueOf(unknown.getError()).contains("cataloguer"),
                String.valueOf(unknown.getError())));
    }

    @Test
    @DisplayName("28h-bugfixes D1: a role the person gave an own text is hired on that text; without one, on the release's")
    void aHireReadsTheRolesOwnTextWhenThePersonHasOne() throws Exception {
        Map<String, String> settings = settingsWithASeatsFolder();
        Path folder = Path.of(settings.get(org.jawata.mcp.execution.ScheduledHires.SEATS_SETTING));
        ToolResponse onTheRelease = toolWithSettings(new StandsIn(host, aBrainThatAnswers()), settings).execute(sealedHireArgs("cataloguer"));
        // The own text names a brain no registry knows, so a hire that read it is refused, and one that read the release's text is not.
        Files.writeString(Files.createDirectories(folder.resolve("own")).resolve("cataloguer.md"),
            CATALOGUER_SEAT.replace("brain: claude-code", "brain: no-such-brain"));

        ToolResponse onTheOwnText = toolWithSettings(aHostThatMustNotSpawn(), settings).execute(sealedHireArgs("cataloguer"));

        assertAll(
            () -> assertTrue(onTheRelease.isSuccess(), "CONTROL: the release's text was not hired: " + onTheRelease.getError()),
            () -> assertFalse(onTheOwnText.isSuccess(), "the hire did not read the person's own text"),
            () -> assertTrue(String.valueOf(onTheOwnText.getError()).contains("no-such-brain"), String.valueOf(onTheOwnText.getError())));
    }

    @Test
    @DisplayName("28h-bugfixes D1 step 1.4: a role switched off in the studio's settings file, its text carrying no such line, is refused a hire")
    void aRoleSwitchedOffInTheStoredSettingsIsRefusedThoughItsTextSaysNothing() throws Exception {
        Map<String, String> settings = settingsWithASeatsFolder();
        Path folder = Path.of(settings.get(org.jawata.mcp.execution.ScheduledHires.SEATS_SETTING));
        assertFalse(CATALOGUER_SEAT.contains("enabled:"), "control: the role text says nothing of on or off");
        ToolResponse whileOn = toolWithSettings(new StandsIn(host, aBrainThatAnswers()), settings).execute(sealedHireArgs("cataloguer"));
        Files.writeString(folder.resolve(".settings.json"), "{\"seats\": {\"cataloguer\": {\"enabled\": false}}}");

        ToolResponse whileOff = toolWithSettings(aHostThatMustNotSpawn(), settings).execute(sealedHireArgs("cataloguer"));

        assertAll(
            () -> assertTrue(whileOn.isSuccess(), "CONTROL: the role was refused while on: " + whileOn.getError()),
            () -> assertFalse(whileOff.isSuccess(), "a role switched off in the stored settings was hired"),
            () -> assertEquals(CATALOGUER_SEAT, Files.readString(folder.resolve("cataloguer.md")), "the role text on disk is untouched"));
    }

    @Test
    @DisplayName("28h-bugfixes D1: a role file passed for a role the seats folder holds is refused, naming the file the engine reads; that file itself is taken")
    void aRoleFilePassedForARoleInTheSeatsFolderIsRefused() throws Exception {
        Map<String, String> settings = settingsWithASeatsFolder();
        Path folder = Path.of(settings.get(org.jawata.mcp.execution.ScheduledHires.SEATS_SETTING));
        Path elsewhere = Files.writeString(Files.createDirectories(dir.resolve("a-copy")).resolve("cataloguer.md"), CATALOGUER_SEAT);
        ObjectNode withACopy = sealedHireArgs("cataloguer");
        withACopy.put("seatFile", elsewhere.toString());
        ObjectNode withTheFoldersOwn = sealedHireArgs("cataloguer");
        withTheFoldersOwn.put("seatFile", folder.resolve("cataloguer.md").toString());

        ToolResponse refused = toolWithSettings(aHostThatMustNotSpawn(), settings).execute(withACopy);
        ToolResponse taken = toolWithSettings(new StandsIn(host, aBrainThatAnswers()), settings).execute(withTheFoldersOwn);

        assertAll(
            () -> assertFalse(refused.isSuccess(), "a copy of a role's file elsewhere was hired in place of the seats folder's"),
            () -> assertTrue(String.valueOf(refused.getError()).contains(folder.resolve("cataloguer.md").toString()),
                "the refusal names the file the engine reads: " + refused.getError()),
            () -> assertTrue(taken.isSuccess(), "CONTROL: the seats folder's own file was refused: " + taken.getError()));
    }

    @Test
    @DisplayName("28h z88: a hire that names no hirer is made by the caller's own seat; a caller the engine does not know must still name one")
    void theHirerIsTakenFromTheCallingSession() throws Exception {
        HireRegistry hires = HireRegistry.shared();
        try (HireRegistry.Registration lead = hires.begin("chief-engineer", "z88-brief", "", "", Optional.empty())) {
            hires.planOpened("plan-z88-lead");
            Map<String, String> settings = settingsWithASeatsFolder();
            ObjectNode noHirer = sealedHireArgs("cataloguer");
            noHirer.remove("hirer");
            StandsIn processes = new StandsIn(host, aBrainThatAnswers());
            HireTool known = toolWithSettings(processes, settings);
            HireTool unknownCaller = toolWithSettings(aHostThatMustNotSpawn(), settings);

            ToolResponse byTheLead = org.jawata.mcp.models.CallerIdentity.supplied("plan-z88-lead").speaking(() -> known.execute(noHirer));
            ToolResponse byNobody = unknownCaller.execute(noHirer);

            assertAll(
                () -> assertTrue(byTheLead.isSuccess(), String.valueOf(byTheLead.getError())),
                () -> assertFalse(processes.asked().isEmpty(), "no brain was started"),
                () -> assertFalse(byNobody.isSuccess(), "a hire with no hirer from an unknown caller ran"),
                () -> assertTrue(String.valueOf(byNobody.getError()).contains("hirer"), String.valueOf(byNobody.getError())));
        }
    }

    @Test
    @DisplayName("28h-bugfixes 1b H4: main asks its team through the hire tool it already holds (action ask): the answer is the engine's tree of the hires under it with the engine's counts, and no brain starts")
    void mainAsksItsTeamThroughTheHireTool() throws Exception {
        java.util.concurrent.CountDownLatch end = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.CountDownLatch registered = new java.util.concurrent.CountDownLatch(1);
        Thread developer = new Thread(() -> {
            try (HireRegistry.Registration hire = HireRegistry.shared().begin("developer", "h4 ask the team", "writing the ask test", "h4-ask-main",
                Optional.empty())) {
                HireRegistry.shared().planOpened("plan-h4-ask-dev");
                registered.countDown();
                end.await();
            } catch (InterruptedException ended) {
                Thread.currentThread().interrupt();
            }
        });
        developer.setDaemon(true);
        developer.start();
        try {
            assertTrue(registered.await(5, java.util.concurrent.TimeUnit.SECONDS), "the hire did not register");
            TeamTool tool = new TeamTool();
            ObjectNode ask = JSON.createObjectNode().put("action", "ask").put("question", "what are you doing?");
            ToolResponse answered = org.jawata.mcp.models.CallerIdentity.supplied("h4-ask-main").speaking(() -> tool.execute(ask));
            ToolResponse nobodys = org.jawata.mcp.models.CallerIdentity.supplied("h4-ask-nobody").speaking(() -> tool.execute(ask));
            ToolResponse unasked = org.jawata.mcp.models.CallerIdentity.supplied("h4-ask-main")
                .speaking(() -> tool.execute(JSON.createObjectNode().put("action", "ask")));
            Map<String, Object> data = dataOf(answered);
            JsonNode tree = JSON.valueToTree(data);
            assertAll(
                () -> assertEquals(1, tree.path("counts").path("hires").asInt(-1), "the hire under main was not counted: " + tree),
                () -> assertEquals("plan-h4-ask-dev", tree.path("team").path(0).path("planId").asText(), "the team: " + tree),
                () -> assertEquals("writing the ask test", tree.path("team").path(0).path("task").asText(), "the row lost the hire's task: " + tree),
                () -> assertEquals("the engine, from what ran", tree.path("team").path(0).path("answeredBy").asText(), "a hire that is not a lead: " + tree),
                () -> assertTrue(tree.path("next").asText().contains("one summary"), "main is not told to write one summary from the engine's counts: " + tree),
                () -> assertEquals(0, JSON.valueToTree(dataOf(nobodys)).path("counts").path("hires").asInt(-1), "CONTROL: a caller with no hires was shown someone's"),
                () -> assertFalse(unasked.isSuccess(), "an ask without a question was answered"));
        } finally {
            end.countDown();
            developer.join(5_000);
        }
    }

    /** A hire tool that runs the hire to its end, whose host settings are exactly these, by key. */
    private HireTool toolWithSettings(HostProcesses processes, Map<String, String> settings) {
        return new Finishing(processes, artifacts, plans, () -> events, () -> aRegistryWithACleanGate(),
            () -> new SelfEndpoint("http://127.0.0.1:1/mcp", "test-token"), null,
            () -> held(settings), null);
    }

    /**
     * A hire tool whose sealed seats are a folder the test writes, the cataloguer's seat from this class's own constant, read in place of the
     * engine bundle's sealed seats, so the sealed-engine cases run in a plain JVM as well as in the framework (K8).
     */
    private HireTool toolWithSealedSeats(HostProcesses processes, Map<String, String> settings) throws IOException {
        Path sealed = Files.createDirectories(dir.resolve("sealed-seats"));
        Files.writeString(sealed.resolve("cataloguer.md"), CATALOGUER_SEAT);
        HireTool tool = toolWithSettings(processes, settings);
        tool.sealedFrom(org.jawata.mcp.execution.SealedSource.folder(sealed));
        return tool;
    }

    /** The plain hire tool, which answers at once with who the hire is, whose host settings are exactly these, by key. */
    private HireTool plainToolWithSettings(HostProcesses processes, Map<String, String> settings) {
        return new HireTool(processes, artifacts, plans, () -> events, () -> aRegistryWithACleanGate(),
            () -> new SelfEndpoint("http://127.0.0.1:1/mcp", "test-token"), null,
            () -> held(settings), null, () -> null);
    }

    private static final String SEAT_WITHOUT_A_MODEL = CATALOGUER_SEAT.replace("model: claude-sonnet-5\n", "");

    private static String registryOf(String vendor, String model) throws Exception {
        Map<String, Object> entry = new java.util.LinkedHashMap<>();
        if (vendor != null) {
            entry.put("vendor", vendor);
        }
        if (model != null) {
            entry.put("model", model);
        }
        return JSON.writeValueAsString(Map.of("claude-code", entry));
    }

    private static String modelOf(List<String> argv) {
        int at = argv.indexOf("--model");
        return at < 0 || at + 1 >= argv.size() ? null : argv.get(at + 1);
    }

    @Test
    @DisplayName("28h z29: a hire is refused naming the free-memory figure when the machine has less free memory than the floor the setting names; a low floor and a floor of zero let it run")
    void aHireIsRefusedWhenTheMachineIsOutOfMemory() throws Exception {
        String floor = "jawata.hire.minFreeMemoryMb";
        StandsIn refusedProcesses = new StandsIn(host, aBrainThatAnswers());
        ToolResponse refused = plainToolWithSettings(refusedProcesses, Map.of(floor, "100000000")).execute(hireArgs(seatFile(CATALOGUER_SEAT)));
        ToolResponse lowFloor = plainToolWithSettings(new StandsIn(host, aBrainThatAnswers()), Map.of(floor, "1")).execute(hireArgs(seatFile(CATALOGUER_SEAT)));
        ToolResponse switchedOff = plainToolWithSettings(new StandsIn(host, aBrainThatAnswers()), Map.of(floor, "0")).execute(hireArgs(seatFile(CATALOGUER_SEAT)));

        // The figure is read from /proc/meminfo only (the release notes say so): a machine that cannot say how much it has free, such as macOS,
        // admits the hire, and that is what is asserted there; the refusal is asserted where the figure exists.
        boolean machineSaysHowMuchIsFree = org.jawata.mcp.execution.MachineMemory.availableMb().isPresent();

        assertAll(
            () -> assertEquals(machineSaysHowMuchIsFree, !refused.isSuccess() && "TOO_LITTLE_MEMORY".equals(refused.getError().getCode()),
                "a machine that reports its free memory must refuse a hire below the floor, and one that cannot must admit it: " + codeOf(refused)),
            () -> assertTrue(!machineSaysHowMuchIsFree || refused.getError().getMessage().contains("MB"), "the refusal names the memory figure: " + refused.getError()),
            () -> assertTrue(!machineSaysHowMuchIsFree || refusedProcesses.asked().isEmpty(), "nothing was started where the hire was refused: " + refusedProcesses.asked()),
            () -> assertFalse("TOO_LITTLE_MEMORY".equals(codeOf(lowFloor)), "CONTROL: a floor of 1 MB refused a hire on a machine that has more"),
            () -> assertFalse("TOO_LITTLE_MEMORY".equals(codeOf(switchedOff)), "CONTROL: a floor of zero, which switches the check off, refused a hire"));
        untilThatHireHasLeft();
    }

    @Test
    @DisplayName("28h z30: the answer a hire gives at once says to call hire_wait with its hireId next, so a client with no turn to receive the report knows how to collect it")
    void theAtOnceAnswerSaysToCallHireWait() throws Exception {
        ToolResponse response = plainToolWithSettings(new StandsIn(host, aBrainThatAnswers()), Map.of()).execute(hireArgs(seatFile(CATALOGUER_SEAT)));

        Map<String, Object> answer = dataOf(response);
        assertAll(
            () -> assertTrue(response.isSuccess(), String.valueOf(response.getError())),
            () -> assertTrue(String.valueOf(answer.get("next")).contains("hire_wait") && String.valueOf(answer.get("next")).contains(String.valueOf(answer.get("hireId"))),
                "the answer does not say to call hire_wait with the hireId: " + answer));
        untilThatHireHasLeft();
    }

    @Test
    @DisplayName("28h z28: a hire the tool starts in the background runs on a virtual thread of the engine, not on a platform thread of a pool, so many hires waiting on their agent processes cost no thread each")
    void aHireRunsOnAVirtualThread() throws Exception {
        java.util.concurrent.atomic.AtomicReference<Thread> hireThread = new java.util.concurrent.atomic.AtomicReference<>();
        java.util.concurrent.CountDownLatch started = new java.util.concurrent.CountDownLatch(1);
        Runnable unsubscribe = org.jawata.mcp.execution.HireRegistry.shared().subscribe(event -> {
            if ("started".equals(event.kind()) && "cataloguer".equals(event.seat()) && hireThread.compareAndSet(null, Thread.currentThread())) {
                started.countDown();
            }
        });
        try {
            ToolResponse response = plainToolWithSettings(new StandsIn(host, aBrainThatAnswers()), Map.of()).execute(hireArgs(seatFile(CATALOGUER_SEAT)));

            assertAll(
                () -> assertTrue(response.isSuccess(), String.valueOf(response.getError())),
                () -> assertTrue(started.await(10, java.util.concurrent.TimeUnit.SECONDS), "the hire never announced that it started"),
                () -> assertTrue(hireThread.get() != null && hireThread.get() != Thread.currentThread(), "the hire ran on the calling thread"),
                () -> assertTrue(hireThread.get() != null && hireThread.get().isVirtual(), "the hire ran on a platform thread: " + hireThread.get()));
        } finally {
            unsubscribe.run();
            untilThatHireHasLeft();
        }
    }

    private ObjectNode consultantHireArgs() throws Exception {
        ObjectNode args = (ObjectNode) hireArgs(seatFile(CATALOGUER_SEAT));
        args.put("hirer", "main");
        args.put("seat", "consultant");
        return args;
    }

    @Test
    @DisplayName("S12 (D11): the registry setting gives a seat that names no model its brain's model, and changing the registry changes the seat's next hire")
    void theRegistryModelIsUsedWhereTheSeatNamesNone() throws Exception {
        StandsIn first = new StandsIn(host, aBrainThatAnswers());
        Map<String, Object> one = dataOf(toolWithSettings(first, Map.of(HireTool.BRAINS_SETTING, registryOf("anthropic", "model-one")))
            .execute(hireArgs(seatFile(SEAT_WITHOUT_A_MODEL))));
        StandsIn second = new StandsIn(host, aBrainThatAnswers());
        dataOf(toolWithSettings(second, Map.of(HireTool.BRAINS_SETTING, registryOf("anthropic", "model-two")))
            .execute(hireArgs(seatFile(SEAT_WITHOUT_A_MODEL))));

        assertAll(
            () -> assertEquals("model-one", modelOf(first.asked()), String.valueOf(first.asked())),
            () -> assertEquals("model-two", modelOf(second.asked()), "the registry changed and the seat's next hire did not: " + second.asked()),
            () -> assertEquals("model-one", ((Map<?, ?>) one.get("brain")).get("model"), String.valueOf(one)),
            () -> assertEquals("the registry names this model; the stored entry named the brain and no model",
                ((Map<?, ?>) one.get("brain")).get("modelFromRegistry"), String.valueOf(one)));
    }

    @Test
    @DisplayName("S12 (D11), the control: a model the seat file writes is the seat's own word and the registry's does not replace it; with no registry the brain's own default stands")
    void aSeatsOwnModelWinsOverTheRegistry() throws Exception {
        StandsIn own = new StandsIn(host, aBrainThatAnswers());
        toolWithSettings(own, Map.of(HireTool.BRAINS_SETTING, registryOf("anthropic", "registry-model"))).execute(hireArgs(seatFile(CATALOGUER_SEAT)));
        ToolResponse none = toolWithSettings(aHostThatMustNotSpawn(),
            java.util.Map.of(SettingKeys.SEATS_BRAINS.name(), "cataloguer=claude-code", HireTool.BRAINS_SETTING, registryOf("anthropic", null)))
            .execute(hireArgs(seatFile(SEAT_WITHOUT_A_MODEL)));

        assertAll(
            () -> assertEquals("claude-sonnet-5", modelOf(own.asked()), String.valueOf(own.asked())),
            // Old assertion: null model and THE BRAIN'S OWN DEFAULT when the file and the registry named none.
            // A stored brain with no model and a registry that names none is a refusal.
            () -> assertFalse(none.isSuccess(), "a hire with no model started: " + none),
            () -> assertTrue(String.valueOf(none.getError()).contains("no model"), String.valueOf(none.getError())));
    }

    /** A brain that says one thing and then keeps running for a minute, so a hire of it is still going when something stops it. */
    private HostCommand aBrainThatBlocks(Path started) throws Exception {
        Path file = Files.createTempFile(dir, "brain-", ".sh");
        Files.writeString(file, """
            #!/bin/sh
            echo '{"type":"assistant","message":{"role":"assistant","content":[{"type":"text","text":"working"}]}}'
            touch '%s'
            sleep 60
            """.formatted(started));
        Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rwxr-xr-x"));
        return HostCommand.of(file.toString());
    }

    @Test
    @DisplayName("28h S19-2: a hire the person stops is announced as finished under its own plan id and name, so its card ends and its lead is told (it was announced with no plan, which nothing could match)")
    void aStoppedHireIsAnnouncedAsFinishedUnderItsOwnPlan() throws Exception {
        org.jawata.mcp.execution.HireRegistry registry = org.jawata.mcp.execution.HireRegistry.shared();
        String brief = "S19-2 a hire the person stops";
        Path started = dir.resolve("brain-started-s19-2");
        List<org.jawata.mcp.execution.HireRegistry.Event> told = new java.util.concurrent.CopyOnWriteArrayList<>();
        Runnable unsubscribe = registry.subscribe(told::add);
        try {
            HireTool background = plainToolWithSettings(new StandsIn(host, aBrainThatBlocks(started)), Map.of());
            Map<String, Object> opened = dataOf(background.execute(hireWithBrief(seatFile(CATALOGUER_SEAT), brief)));
            for (int i = 0; i < 200 && !Files.exists(started); i++) {
                Thread.sleep(50);
            }
            assertTrue(Files.exists(started), "the brain never started");
            String plan = String.valueOf(opened.get("hireId"));

            // what the chat's Stop on a hire's card asks the engine for
            registry.stopTree(plan, null);

            org.jawata.mcp.execution.HireRegistry.Event ended = null;
            for (int i = 0; i < 200 && ended == null; i++) {
                ended = told.stream().filter(event -> "finished".equals(event.kind()) && plan.equals(event.planId())).findFirst().orElse(null);
                if (ended == null) {
                    Thread.sleep(100);
                }
            }
            org.jawata.mcp.execution.HireRegistry.Event finished = ended;
            assertAll(
                () -> org.junit.jupiter.api.Assertions.assertNotNull(finished, "no finished event carries the stopped hire's plan id; the events told: " + told),
                () -> assertEquals(opened.get("name"), finished == null ? null : finished.name(), "the finished event does not carry the hire's name"),
                () -> assertTrue(finished != null && "false".equals(finished.answer().path("cleanExit").asText()), "the stopped hire did not end as not clean: " + (finished == null ? null : finished.answer())),
                () -> assertTrue(finished != null && finished.answer().path("error").asText().contains("stopped"), "its answer does not say it was stopped: " + (finished == null ? null : finished.answer())));
        } finally {
            unsubscribe.run();
        }
    }

    @Test
    @DisplayName("z130: a hire stopped from the panel names the files its run left changed, as uncommitted and unchecked")
    void aStoppedHireNamesWhatItLeftChanged() throws Exception {
        org.jawata.mcp.execution.HireRegistry registry = org.jawata.mcp.execution.HireRegistry.shared();
        for (String[] git : new String[][] {{"init", "-q"}, {"config", "user.name", "p"}, {"config", "user.email", "p@invalid"},
                {"commit", "-q", "--allow-empty", "-m", "base"}}) {
            List<String> command = new java.util.ArrayList<>(List.of("git", "-C", dir.toString()));
            command.addAll(List.of(git));
            assertEquals(0, new ProcessBuilder(command).inheritIO().start().waitFor(), String.join(" ", command));
        }
        Path started = dir.resolve("brain-started-z130");
        Path file = Files.createTempFile(dir, "brain-", ".sh");
        Files.writeString(file, """
            #!/bin/sh
            echo 'half done' > '%s'
            echo '{"type":"assistant","message":{"role":"assistant","content":[{"type":"text","text":"working"}]}}'
            touch '%s'
            sleep 60
            """.formatted(dir.resolve("left-behind.txt"), started));
        Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rwxr-xr-x"));
        List<org.jawata.mcp.execution.HireRegistry.Event> told = new java.util.concurrent.CopyOnWriteArrayList<>();
        Runnable unsubscribe = registry.subscribe(told::add);
        try {
            HireTool background = plainToolWithSettings(new StandsIn(host, HostCommand.of(file.toString())), Map.of());
            Map<String, Object> opened = dataOf(background.execute(hireWithBrief(seatFile(CATALOGUER_SEAT), "z130 stopped hire")));
            for (int i = 0; i < 200 && !Files.exists(started); i++) {
                Thread.sleep(50);
            }
            assertTrue(Files.exists(started), "the brain never started");
            String plan = String.valueOf(opened.get("hireId"));

            registry.stopTree(plan, null);

            org.jawata.mcp.execution.HireRegistry.Event ended = null;
            for (int i = 0; i < 200 && ended == null; i++) {
                ended = told.stream().filter(event -> "finished".equals(event.kind()) && plan.equals(event.planId())).findFirst().orElse(null);
                if (ended == null) {
                    Thread.sleep(100);
                }
            }
            String said = ended == null ? "(no finished event)" : ended.answer().path("error").asText();
            assertTrue(said.contains("left-behind.txt") && said.contains("unchecked"), said);
        } finally {
            unsubscribe.run();
        }
    }

    @Test
    @DisplayName("S9: a hire stopped from the Agent Control panel ends at once, its answer says the person stopped it, and it is no longer listed as running")
    void aHireStoppedFromThePanelEndsAtOnceAndSaysSo() throws Exception {
        org.jawata.mcp.execution.HireRegistry running = org.jawata.mcp.execution.HireRegistry.shared();
        Path started = dir.resolve("brain-started");
        HireTool hire = toolWithSettings(new StandsIn(host, aBrainThatBlocks(started)), Map.of());
        // A daemon thread, so a hire that does not end cannot keep the test run from ending.
        java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newSingleThreadExecutor(task -> {
            Thread thread = new Thread(task);
            thread.setDaemon(true);
            return thread;
        });
        try {
            // The thread's interrupt flag is read inside the same task: the pool clears it between tasks, so reading it afterwards would see nothing.
            boolean[] leftInterrupted = new boolean[1];
            java.util.concurrent.Future<ToolResponse> response = pool.submit(() -> {
                ToolResponse answer = hire.execute(hireArgs(seatFile(CATALOGUER_SEAT)));
                leftInterrupted[0] = Thread.currentThread().isInterrupted();
                return answer;
            });
            // The brain writes the marker once its process runs, which is after the hire has registered as running.
            for (int i = 0; i < 200 && !Files.exists(started); i++) {
                Thread.sleep(50);
            }
            assertTrue(Files.exists(started), "the brain never started");

            int stopped = running.stopNaming("cataloguer", "Describe every member of org.jawata.mcp.execution.").size();
            ToolResponse answer = response.get(20, java.util.concurrent.TimeUnit.SECONDS);

            assertAll(
                () -> assertEquals(1, stopped),
                () -> assertFalse(answer.isSuccess(), "a stopped hire was answered as a success"),
                () -> assertTrue(String.valueOf(answer.getError()).contains("stopped from the Agent Control panel"), String.valueOf(answer.getError())),
                () -> assertEquals(0, running.stopNaming("cataloguer", "Describe every member of org.jawata.mcp.execution.").size(),
                    "the stopped hire is still listed as running"),
                () -> assertFalse(leftInterrupted[0], "the thread that carried the stopped hire was left interrupted for the next request"));
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    @DisplayName("S12 (D48): the consultant is refused on main's own vendor, naming the rule, before any brain starts")
    void aConsultantOnMainsOwnVendorIsRefusedBeforeItStarts() throws Exception {
        Map<String, String> settings = Map.of(Hirer.MAIN_BRAIN_SETTING, "{\"command\":[\"main-brain\"],\"vendor\":\"Anthropic\"}",
            HireTool.BRAINS_SETTING, registryOf("anthropic", null));

        ToolResponse response = toolWithSettings(aHostThatMustNotSpawn(), settings).execute(consultantHireArgs());

        assertAll(
            () -> assertFalse(response.isSuccess(), "a consultant on main's own vendor was hired"),
            () -> assertEquals("PRECONDITION_NOT_MET", response.getError().getCode()),
            () -> assertTrue(response.getError().getMessage().contains("main's own vendor"), response.getError().getMessage()));
    }

    @Test
    @DisplayName("S12 (D48), audit C12 F1: the vendor rule holds for any hirer, so a name the signed tree does not know cannot hire the consultant on main's own vendor")
    void aHirerTheTreeDoesNotKnowCannotGetAroundTheVendorRule() throws Exception {
        Map<String, String> settings = Map.of(Hirer.MAIN_BRAIN_SETTING, "{\"command\":[\"main-brain\"],\"vendor\":\"Anthropic\"}",
            HireTool.BRAINS_SETTING, registryOf("anthropic", null));
        ObjectNode args = consultantHireArgs();
        args.put("hirer", "a-script-the-tree-has-never-heard-of");

        ToolResponse response = toolWithSettings(aHostThatMustNotSpawn(), settings).execute(args);

        assertAll(
            () -> assertFalse(response.isSuccess(), "an unknown hirer got the consultant on main's own vendor"),
            () -> assertTrue(response.getError().getMessage().contains("main's own vendor"), response.getError().getMessage()));
    }

    @Test
    @DisplayName("S12 (D48), the control: the consultant on another vendor is hired, and the answer names its vendor")
    void aConsultantOnAnotherVendorIsHired() throws Exception {
        Map<String, String> settings = Map.of(Hirer.MAIN_BRAIN_SETTING, "{\"command\":[\"main-brain\"],\"vendor\":\"anthropic\"}",
            HireTool.BRAINS_SETTING, registryOf("openai", "other-model"));

        ToolResponse response = toolWithSettings(new StandsIn(host, aBrainThatAnswers()), settings).execute(consultantHireArgs());

        assertTrue(response.isSuccess(), String.valueOf(response.getError()));
        assertEquals("openai", ((Map<?, ?>) dataOf(response).get("brain")).get("vendor"));
    }

    @Test
    @DisplayName("S11 exit, journal precedes relay: a consultant's answer comes back only with its journal row already in the store, naming the vendor that gave it and the model")
    void aConsultantsJournalRowExistsWhenItsAnswerIsRelayed() throws Exception {
        Map<String, String> settings = Map.of(Hirer.MAIN_BRAIN_SETTING, "{\"command\":[\"main-brain\"],\"vendor\":\"anthropic\"}",
            HireTool.BRAINS_SETTING, registryOf("openai", "other-model"));

        Map<String, Object> data = dataOf(toolWithSettings(new StandsIn(host, aBrainThatAnswers()), settings).execute(consultantHireArgs()));

        // The tool has returned, so the answer is what would be relayed; the row is read back from the store by the plan id in it.
        List<LearnerEvent> rows = events.eventsOfSession((String) data.get("plan")).orElseThrow(
            () -> new AssertionError("the journal could not be read back at all"));
        assertAll(
            () -> assertEquals(1, rows.size(), "the row was not in the store when the answer was given: " + rows),
            () -> assertEquals("landed", data.get("journal"), String.valueOf(data.get("journalBasis"))),
            () -> assertEquals("openai", ((Map<?, ?>) data.get("brain")).get("vendor")),
            () -> assertEquals(LearnerEvent.KIND_HIRED_RUN, rows.get(0).kind()));
    }

    @Test
    @DisplayName("S12 (D48): a consultant whose vendor, or main's, is not named is refused and not assumed to differ, and the refusal says where to name it")
    void aConsultantWithAnUnnamedVendorIsRefused() throws Exception {
        ToolResponse noRegistryVendor = toolWithSettings(aHostThatMustNotSpawn(),
            Map.of(Hirer.MAIN_BRAIN_SETTING, "{\"command\":[\"main-brain\"],\"vendor\":\"anthropic\"}", HireTool.BRAINS_SETTING, registryOf(null, "m")))
            .execute(consultantHireArgs());
        ToolResponse noMainVendor = toolWithSettings(aHostThatMustNotSpawn(),
            Map.of(Hirer.MAIN_BRAIN_SETTING, "{\"command\":[\"main-brain\"]}", HireTool.BRAINS_SETTING, registryOf("openai", null)))
            .execute(consultantHireArgs());

        assertAll(
            () -> assertFalse(noRegistryVendor.isSuccess()),
            () -> assertTrue(noRegistryVendor.getError().getMessage().contains(Hirer.MAIN_BRAIN_SETTING), noRegistryVendor.getError().getMessage()),
            () -> assertFalse(noMainVendor.isSuccess()),
            () -> assertTrue(noMainVendor.getError().getMessage().contains("hire-brains"), noMainVendor.getError().getMessage()));
    }

    @Test
    @DisplayName("S12 (D48), the control: the vendor rule is the consultant's alone, so a working seat on main's own vendor is hired")
    void aWorkingSeatOnMainsVendorIsNotHeldToTheConsultantRule() throws Exception {
        Map<String, String> settings = Map.of(Hirer.MAIN_BRAIN_SETTING, "{\"command\":[\"main-brain\"],\"vendor\":\"anthropic\"}",
            HireTool.BRAINS_SETTING, registryOf("anthropic", null));

        ToolResponse response = toolWithSettings(new StandsIn(host, aBrainThatAnswers()), settings).execute(hireArgs(seatFile(CATALOGUER_SEAT)));

        assertTrue(response.isSuccess(), String.valueOf(response.getError()));
    }

    @Test
    @DisplayName("S12, the control: the same hire with no program for its brain is started by the brain's own dialect, so the test above sees the setting and nothing else")
    void aBrainWithoutAnAcpProgramIsStartedByItsDialect() throws Exception {
        Map<String, Object> program = theStandInAcpProgram();
        List<List<String>> started = new java.util.ArrayList<>();
        HireTool hire = toolWithBrainsSetting(aHostRecording(started, true), null);

        ToolResponse response = hire.execute(hireArgs(seatFile(CATALOGUER_SEAT)));

        assertAll(
            () -> assertFalse(response.isSuccess(), "the brain's own command was refused by the host, so the hire must say it failed"),
            () -> assertEquals(1, started.size(), String.valueOf(started)),
            () -> assertFalse(started.get(0).equals(program.get("command")), "the ACP program was started with no setting naming it: " + started));
    }


    @Test
    @DisplayName("28hb-19: a worker's brief with no numbered instruction is refused by name; with one it is not refused for that; a reviewer briefed in prose is not refused for it either")
    void aWorkersBriefWithNoNumberedInstructionIsRefused() throws Exception {
        HireTool hire = hireOnABrainThatTakesTurns(host);
        ObjectNode prose = (ObjectNode) hireArgs(seatFile(CATALOGUER_SEAT.replace("name: cataloguer", "name: developer")), "developer");
        prose.put("brief", "Please rename c to d in B, and tell me when it is done.");
        ObjectNode numbered = prose.deepCopy();
        numbered.put("brief", "INSTRUCTION 1\nTOOL: organize_imports\nARGUMENTS: {\"filePath\":\"src/A.java\"}\n");
        try {
            ToolResponse refused = hire.execute(prose);
            ToolResponse notForThat = hire.execute(numbered);
            untilThatHireHasLeft();
            ToolResponse reviewer = hireOnABrainThatTakesTurns(host).execute(hireArgs(seatFile(CATALOGUER_SEAT)));
            assertAll(
                () -> assertEquals("BRIEF_NOT_NUMBERED", refused.isSuccess() ? "" : refused.getError().getCode(), "a worker briefed in prose was hired"),
                () -> assertTrue(notForThat.isSuccess() || !"BRIEF_NOT_NUMBERED".equals(notForThat.getError().getCode()),
                    "a brief with a numbered instruction was refused as not numbered"),
                () -> assertTrue(reviewer.isSuccess() || !"BRIEF_NOT_NUMBERED".equals(reviewer.getError().getCode()),
                    "CONTROL: a reviewer, which the observer does not judge, was refused for a prose brief"));
        } finally {
            untilThatHireHasLeft();
        }
    }

    @Test
    @DisplayName("28h-bugfixes 1a M2: main's hire is refused by name while autocontinue is off, and is not refused for the switch while it is on")
    void theSwitchDecidesMainsHire() throws Exception {
        String key = "principal-m2-hire";
        HireRegistry.shared().speaksFor(key, "m2-hire-chat");
        ObjectNode asMain = (ObjectNode) hireArgs(seatFile(CATALOGUER_SEAT.replace("name: cataloguer", "name: pm")), "pm");
        asMain.put("hirer", "main").put("boardFile", dir.resolve("m2-sprint-plan.md").toString());
        try {
            org.jawata.mcp.execution.PrincipalGrant.set(key, org.jawata.mcp.execution.Mode.SINGLE);
            HireTool off = hireOnABrainThatTakesTurns(host);
            ToolResponse refused = org.jawata.mcp.models.CallerIdentity.supplied(key).speaking(() -> off.execute(asMain));
            org.jawata.mcp.execution.PrincipalGrant.set(key, org.jawata.mcp.execution.Mode.TEAM);
            HireTool on = hireOnABrainThatTakesTurns(host);
            ToolResponse allowed = org.jawata.mcp.models.CallerIdentity.supplied(key).speaking(() -> on.execute(asMain));
            // 28hb-86: a reviewer changes no code, so main hires one with autocontinue off as well
            untilThatHireHasLeft();
            ObjectNode reviewer = (ObjectNode) hireArgs(seatFile(CATALOGUER_SEAT.replace("name: cataloguer", "name: architect")), "architect");
            reviewer.put("hirer", "main");
            org.jawata.mcp.execution.PrincipalGrant.set(key, org.jawata.mcp.execution.Mode.SINGLE);
            HireTool review = hireOnABrainThatTakesTurns(host);
            ToolResponse reviewerWhileOff = org.jawata.mcp.models.CallerIdentity.supplied(key).speaking(() -> review.execute(reviewer));
            assertAll(
                () -> assertFalse(refused.isSuccess(), "main hired the project manager with autocontinue off"),
                () -> assertEquals("HIRE_NOT_ALLOWED", refused.isSuccess() ? "" : refused.getError().getCode()),
                () -> assertTrue(refused.isSuccess() || refused.getError().getMessage().contains("the mode is Single"), "the refusal does not name the switch"),
                () -> assertTrue(allowed.isSuccess() || !"HIRE_NOT_ALLOWED".equals(allowed.getError().getCode()),
                    "main was refused hire with autocontinue on: " + (allowed.isSuccess() ? "" : allowed.getError().getMessage())),
                () -> assertTrue(reviewerWhileOff.isSuccess() || !"HIRE_NOT_ALLOWED".equals(reviewerWhileOff.getError().getCode()),
                    "main was refused the hire of a reviewer with autocontinue off: "
                        + (reviewerWhileOff.isSuccess() ? "" : reviewerWhileOff.getError().getMessage())));
        } finally {
            org.jawata.mcp.execution.PrincipalGrant.remove(key);
            untilThatHireHasLeft();
        }
    }

    @Test
    @DisplayName("28i D3: in Single mode no build seat can be hired by main: developer, senior-developer, test-writer, chief-engineer and pm are refused while autocontinue is off; the control in Team and the reviewer in Single are not refused")
    void inSingleModeNoBuildSeatCanBeHired() throws Exception {
        String key = "principal-t3-single";
        HireRegistry.shared().speaksFor(key, "t3-single-chat");
        try {
            org.jawata.mcp.execution.PrincipalGrant.set(key, org.jawata.mcp.execution.Mode.SINGLE);
            Map<String, ToolResponse> refused = new java.util.LinkedHashMap<>();
            for (String seat : List.of("developer", "senior-developer", "test-writer", "chief-engineer", "pm")) {
                ObjectNode args = (ObjectNode) hireArgs(seatFile(CATALOGUER_SEAT.replace("name: cataloguer", "name: " + seat)), seat);
                args.put("hirer", "main").put("boardFile", dir.resolve("t3-sprint-plan.md").toString());
                // a host that must not spawn: a refused hire starts no brain, and a brain started here fails the call
                HireTool noSpawn = hireOnABrainThatTakesTurns(aHostThatMustNotSpawn());
                refused.put(seat, org.jawata.mcp.models.CallerIdentity.supplied(key).speaking(() -> noSpawn.execute(args)));
            }
            org.jawata.mcp.execution.PrincipalGrant.set(key, org.jawata.mcp.execution.Mode.TEAM);
            ObjectNode developerInTeam = (ObjectNode) hireArgs(seatFile(CATALOGUER_SEAT.replace("name: cataloguer", "name: developer")), "developer");
            developerInTeam.put("hirer", "main").put("boardFile", dir.resolve("t3-sprint-plan.md").toString());
            HireTool teamHire = hireOnABrainThatTakesTurns(host);
            ToolResponse team = org.jawata.mcp.models.CallerIdentity.supplied(key).speaking(() -> teamHire.execute(developerInTeam));
            untilThatHireHasLeft();
            org.jawata.mcp.execution.PrincipalGrant.set(key, org.jawata.mcp.execution.Mode.SINGLE);
            ObjectNode architect = (ObjectNode) hireArgs(seatFile(CATALOGUER_SEAT.replace("name: cataloguer", "name: architect")), "architect");
            architect.put("hirer", "main");
            HireTool reviewHire = hireOnABrainThatTakesTurns(host);
            ToolResponse reviewer = org.jawata.mcp.models.CallerIdentity.supplied(key).speaking(() -> reviewHire.execute(architect));
            untilThatHireHasLeft();

            List<org.junit.jupiter.api.function.Executable> checks = new java.util.ArrayList<>();
            for (Map.Entry<String, ToolResponse> e : refused.entrySet()) {
                String seat = e.getKey();
                ToolResponse r = e.getValue();
                checks.add(() -> assertFalse(r.isSuccess(), seat + " was hired in Single mode"));
                checks.add(() -> assertEquals("HIRE_NOT_ALLOWED", r.isSuccess() ? "" : r.getError().getCode(), seat + " was not refused HIRE_NOT_ALLOWED: " + String.valueOf(r.getError())));
                checks.add(() -> assertTrue(!r.isSuccess() && String.valueOf(r.getError().getMessage()).contains("the mode is Single"),
                    seat + " was refused, but the message does not name autocontinue: " + String.valueOf(r.getError())));
            }
            checks.add(() -> assertFalse("HIRE_NOT_ALLOWED".equals(team.isSuccess() ? "" : team.getError().getCode()),
                "CONTROL: the developer hired in Team was refused HIRE_NOT_ALLOWED: " + String.valueOf(team.getError())));
            checks.add(() -> assertFalse("HIRE_NOT_ALLOWED".equals(reviewer.isSuccess() ? "" : reviewer.getError().getCode()),
                "CONTROL: the reviewer architect was refused HIRE_NOT_ALLOWED in Single: " + String.valueOf(reviewer.getError())));
            assertAll(checks.stream());
        } finally {
            org.jawata.mcp.execution.PrincipalGrant.remove(key);
            untilThatHireHasLeft();
        }
    }

    @Test
    @DisplayName("28h-bugfixes 1a M4a: a hire working in one folder that writes a file in another shows that file on its card and counts it")
    @SuppressWarnings("unchecked")
    void aFileWrittenOutsideTheWorkingFolderIsCounted() throws Exception {
        Path work = Files.createDirectories(dir.resolve("work"));
        assertEquals(0, new ProcessBuilder("git", "init", "-q").directory(work.toFile()).start().waitFor(), "git init");
        Path other = Files.createDirectories(dir.resolve("other")).resolve("notes.txt");
        Path file = Files.createTempFile(dir, "brain-", ".sh");
        Files.writeString(file, "#!/bin/sh\n"
            + "echo hello > '" + other + "'\n"
            + "echo '{\"type\":\"assistant\",\"message\":{\"role\":\"assistant\",\"content\":[{\"type\":\"tool_use\",\"name\":\"Write\","
            + "\"input\":{\"file_path\":\"" + other + "\",\"content\":\"hello\"}}]}}'\n"
            + "echo '{\"type\":\"result\",\"result\":\"done\",\"total_cost_usd\":0.01}'\n");
        Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rwxr-xr-x"));
        HireTool hire = toolWith(new StandsIn(host, HostCommand.of(file.toString()).withSeparateStderr()), events, aRegistryWithACleanGate());
        ObjectNode args = (ObjectNode) hireArgs(seatFile(CATALOGUER_SEAT));
        args.put("workingDirectory", work.toString());

        Map<String, Object> answer = dataOf(hire.execute(args));

        assertAll(
            () -> assertEquals(1, answer.get("changedFileCount"), "count: " + answer),
            () -> assertTrue(String.valueOf(answer.get("changedOutside")).contains("notes.txt"), "outside: " + answer));
    }
}
