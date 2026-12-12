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
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;

import org.jawata.core.host.HostCommand;
import org.jawata.core.host.HostOS;
import org.jawata.core.host.HostProcessOutcome;
import org.jawata.core.host.HostProcesses;
import org.jawata.mcp.agent.Channel;
import org.jawata.mcp.engine.SettingKeys;
import org.jawata.mcp.execution.HireRegistry;
import org.jawata.mcp.execution.Mode;
import org.jawata.mcp.execution.PrincipalGrant;
import org.jawata.mcp.execution.SelfEndpoint;
import org.jawata.mcp.knowledge.H2ExperienceStore;
import org.jawata.mcp.knowledge.LearnerEventStore;
import org.jawata.mcp.learn.PlanLedger;
import org.jawata.mcp.learn.ProjectRecord;
import org.jawata.mcp.learn.ReleaseOrder;
import org.jawata.mcp.models.CallerIdentity;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.mcp.runtime.RuntimeArtifactStore;
import org.jawata.spi.host.EngineSettings;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * 28i 1.9 (a), I6a2: the hire tool judges a hire of the release manager by the chat's release order alone, whatever the autonomy mode, and judges
 * every other seat as before. The order is read from the project record the tool was given for the chat; a tool built without one holds no order.
 * Each hire goes through {@link HireTool#runAndKeep} as main, with a stand-in host that counts the brains it was asked to start, so a refused hire
 * is told by a brain that never started and an allowed one by a brain that did.
 */
class ReleaseManagerHireTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static final String BRIEF = "INSTRUCTION 1\nTOOL: organize_imports\nARGUMENTS: {\"filePath\":\"src/A.java\"}\n";

    private static final String CHOICES = "release-manager=claude-code/claude-sonnet-5;developer=claude-code/claude-sonnet-5";
    private static final String REGISTRY = "{\"claude-code\":{\"vendor\":\"anthropic\",\"model\":\"claude-sonnet-5\"}}";

    private Path dir;
    private H2ExperienceStore store;
    private LearnerEventStore events;
    private RuntimeArtifactStore artifacts;
    private PlanLedger plans;
    private String key;

    /** What one hire came to: the tool's answer and how many brains the stand-in host was asked to start. */
    private record Hired(ToolResponse answer, int brainsStarted) {
    }

    @BeforeEach
    void setUp() throws Exception {
        assumeTrue(!HostOS.current().isWindows(), "the brain fixture is a POSIX shell script");
        dir = Files.createTempDirectory("jawata-release-manager-hire-");
        store = H2ExperienceStore.openMemory();
        events = new LearnerEventStore(store);
        artifacts = new RuntimeArtifactStore(dir.resolve("artifacts"));
        plans = new PlanLedger();
        key = "principal-i6a2-" + System.nanoTime();
        HireRegistry.shared().speaksFor(key, "i6a2-chat-" + System.nanoTime());
    }

    @AfterEach
    void tearDown() throws Exception {
        PrincipalGrant.remove(key);
        for (String seat : List.of("release-manager", "developer")) {
            long until = System.nanoTime() + 8_000_000_000L;
            while (System.nanoTime() < until && HireRegistry.shared().nameOf(seat, BRIEF).isPresent()) {
                Thread.sleep(20);
            }
            if (HireRegistry.shared().nameOf(seat, BRIEF).isPresent()) {
                HireRegistry.shared().stopNaming(seat, BRIEF);
            }
        }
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

    /** A project record holding no order, or one in the state named: OPEN, or OPEN and then USED, or OPEN and then ENDED. */
    private static ProjectRecord recordHolding(ReleaseOrder.State state) {
        ProjectRecord record = ProjectRecord.inMemory();
        if (state != null) {
            assertTrue(record.openReleaseOrder(Channel.HOST, "", ReleaseOrder.How.TYPED_WORD, Instant.now()).applied(), "CONTROL: the order was not opened");
            if (state == ReleaseOrder.State.USED) {
                assertTrue(record.useReleaseOrder(), "CONTROL: the order was not used");
            } else if (state == ReleaseOrder.State.ENDED) {
                assertTrue(record.endReleaseOrder("a red gate"), "CONTROL: the order was not ended");
            }
            assertEquals(state, record.releaseOrder().orElseThrow().state(), "CONTROL: the record holds another state");
        }
        return record;
    }

    private Path seatFileOf(String seat, String placement) throws IOException {
        Path seats = Files.createDirectories(dir.resolve("seats"));
        Path file = seats.resolve(seat + ".md");
        Files.writeString(file, "---\nname: " + seat + "\n" + placement + "brain: claude-code\nmodel: claude-sonnet-5\nkind: code\neffort: medium\n"
            + "tools: [inspect, search_symbols, analyze, experience]\ngates: []\nttl_secs: 900\nmax_iterations: 1\ncost_budget_usd: 2.0\nmax_tool_steps: 80\n---\nYou are the "
            + seat + " seat.\n");
        return file;
    }

    private JsonNode hireOfSeat(String seat) throws IOException {
        Path note = Files.createDirectories(dir.resolve("search")).resolve("note.md");
        Files.writeString(note, "alpha\n");
        ObjectNode gate = JSON.createObjectNode().put("tool", "files");
        gate.set("arguments", JSON.createObjectNode().put("action", "search").put("folder", note.getParent().toString()).put("glob", "note.md").put("pattern", "alpha"));
        return JSON.createObjectNode()
            .put("hirer", "main")
            .put("seat", seat)
            .put("seatFile", seatFileOf(seat, "release-manager".equals(seat) ? "parent: main\nrole: worker\n" : "").toString())
            .put("brief", BRIEF)
            .put("task", "publishing the release")
            .put("workingDirectory", dir.toString())
            .set("steps", JSON.createArrayNode().add(gate));
    }

    /** One hire of the seat by main in the given mode, by a tool that was given {@code records} (the 11-argument constructor) or none (the 10-argument one). */
    private Hired hireBy(Function<String, ProjectRecord> records, Mode mode, String seat) throws Exception {
        return hireWhere(true, records, mode, seat);
    }

    /** As {@link #hireBy}, and when {@code aCallerServes} is false the call is made on no session at all, such as the person's own script. */
    private Hired hireWhere(boolean aCallerServes, Function<String, ProjectRecord> records, Mode mode, String seat) throws Exception {
        if (mode != null) {
            PrincipalGrant.set(key, mode);
        }
        List<HostCommand> started = new ArrayList<>();
        HostProcesses processes = new StandsIn(started);
        ToolRegistry gates = new ToolRegistry();
        gates.register(new FilesTool());
        EngineSettings held = name -> SettingKeys.SEATS_BRAINS.name().equals(name) ? Optional.of(CHOICES)
            : HireTool.BRAINS_SETTING.equals(name) ? Optional.of(REGISTRY) : Optional.empty();
        SelfEndpoint endpoint = new SelfEndpoint("http://127.0.0.1:1/mcp", "test-token");
        HireTool tool = records == null
            ? new HireTool(processes, artifacts, plans, () -> events, () -> gates, () -> endpoint, () -> null, () -> held, null, () -> null)
            : new HireTool(processes, artifacts, plans, () -> events, () -> gates, () -> endpoint, () -> null, () -> held, null, () -> null, records);
        JsonNode arguments = hireOfSeat(seat);
        ToolResponse answer = aCallerServes
            ? CallerIdentity.supplied(key).speaking(() -> tool.runAndKeep(arguments, new HireTool.HireCall(arguments, CallerIdentity.serving())))
            : tool.runAndKeep(arguments, new HireTool.HireCall(arguments, Optional.empty()));
        return new Hired(answer, started.size());
    }

    private static String saidBy(Hired hired) {
        return hired.answer().isSuccess() ? "(success)" : hired.answer().getError().getCode() + ": " + hired.answer().getError().getMessage();
    }

    private void waitUntilTheHireHasLeft(String seat) throws InterruptedException {
        long until = System.nanoTime() + 8_000_000_000L;
        while (System.nanoTime() < until && HireRegistry.shared().nameOf(seat, BRIEF).isPresent()) {
            Thread.sleep(20);
        }
    }

    private void assertRefusedByTheOrder(Hired hired, String stateWords) {
        String said = saidBy(hired);
        assertAll(said,
            () -> assertFalse(hired.answer().isSuccess(), "the release manager was hired"),
            () -> assertEquals("HIRE_NOT_ALLOWED", hired.answer().isSuccess() ? "" : hired.answer().getError().getCode()),
            () -> assertTrue(said.contains("a release order is needed"), said),
            () -> assertTrue(said.contains(stateWords), said),
            () -> assertEquals(0, hired.brainsStarted(), "a brain was started for a refused hire"));
    }

    @Test
    @DisplayName("with a record that holds no order, the hire of release-manager by main is refused and says a release order is needed and none is held")
    void noOrderRefusesTheReleaseManager() throws Exception {
        assertRefusedByTheOrder(hireBy(chat -> recordHolding(null), Mode.TEAM, "release-manager"), "none is held");
    }

    @Test
    @DisplayName("with a USED order and with an ENDED order the hire is refused and the refusal names the state")
    void aUsedOrAnEndedOrderRefusesAndNamesTheState() throws Exception {
        assertRefusedByTheOrder(hireBy(chat -> recordHolding(ReleaseOrder.State.USED), Mode.TEAM, "release-manager"), "USED");
        assertRefusedByTheOrder(hireBy(chat -> recordHolding(ReleaseOrder.State.ENDED), Mode.TEAM, "release-manager"), "ENDED");
    }

    @Test
    @DisplayName("with an OPEN order the hire is not refused by the hire rules: the hire goes on and starts its brain")
    void anOpenOrderLetsTheHireGoOn() throws Exception {
        Hired hired = hireBy(chat -> recordHolding(ReleaseOrder.State.OPEN), Mode.TEAM, "release-manager");

        assertAll(saidBy(hired),
            () -> assertFalse(saidBy(hired).contains("a release order is needed"), saidBy(hired)),
            () -> assertFalse(saidBy(hired).startsWith("HIRE_NOT_ALLOWED"), saidBy(hired)),
            () -> assertEquals(1, hired.brainsStarted(), "the hire did not go on to start its brain"));
    }

    @Test
    @DisplayName("his typed release word opens the one order, and an agent's project call of release_order opens none: before it main's hire of release-manager is refused, after it the hire goes on")
    void hisTypedReleaseWordLetsMainHireTheReleaseManager() throws Exception {
        ProjectRecord record = ProjectRecord.inMemory();
        record.addSprint("28i").addStage("1.9", "", "release", "from the plan", "", true, "the person sees it");

        Hired before = hireBy(chat -> record, Mode.TEAM, "release-manager");
        ObjectNode asked = JSON.createObjectNode().put("action", "release_order").put("sprint", "28i").put("stage", "1.9");
        boolean agentOpened = new ProjectTool(() -> null, null, record).execute(asked).isSuccess() || record.releaseOrder().isPresent();
        boolean ordered = record.openReleaseOrder(Channel.HOST, "", ReleaseOrder.How.TYPED_WORD, java.time.Instant.now()).applied();
        Hired after = hireBy(chat -> record, Mode.TEAM, "release-manager");

        assertAll(saidBy(after),
            () -> assertRefusedByTheOrder(before, "none is held"),
            () -> assertFalse(agentOpened, "an agent's call of the project tool with the action release_order opened an order"),
            () -> assertTrue(ordered, "CONTROL: his typed release word was refused"),
            () -> assertFalse(saidBy(after).contains("a release order is needed"), saidBy(after)),
            () -> assertFalse(saidBy(after).startsWith("HIRE_NOT_ALLOWED"), saidBy(after)),
            () -> assertEquals(1, after.brainsStarted(), "the hire did not go on to start its brain"));
    }

    @Test
    @DisplayName("the autonomy mode does not decide: no order refuses and an OPEN order goes on, the same in Single and in Team")
    void theModeDoesNotDecideTheReleaseManagersHire() throws Exception {
        for (Mode mode : Mode.values()) {
            assertRefusedByTheOrder(hireBy(chat -> recordHolding(null), mode, "release-manager"), "none is held");
            Hired open = hireBy(chat -> recordHolding(ReleaseOrder.State.OPEN), mode, "release-manager");
            waitUntilTheHireHasLeft("release-manager");
            assertAll(mode + ": " + saidBy(open),
                () -> assertFalse(saidBy(open).contains("the mode is Single"), saidBy(open)),
                () -> assertFalse(saidBy(open).startsWith("HIRE_NOT_ALLOWED"), saidBy(open)),
                () -> assertEquals(1, open.brainsStarted(), "the hire did not go on to start its brain"));
        }
    }

    @Test
    @DisplayName("another worker seat is judged as before: refused in Single with the existing refusal, and in Team not refused for the mode or the order")
    void anotherWorkerSeatIsJudgedAsBefore() throws Exception {
        String existing = PrincipalGrant.refuseHire(Mode.SINGLE, Optional.of(org.jawata.mcp.execution.SeatTree.Role.WORKER)).orElseThrow();

        Hired single = hireBy(chat -> recordHolding(ReleaseOrder.State.OPEN), Mode.SINGLE, "developer");
        Hired team = hireBy(chat -> recordHolding(null), Mode.TEAM, "developer");

        assertAll(
            () -> assertFalse(single.answer().isSuccess(), saidBy(single)),
            () -> assertEquals("HIRE_NOT_ALLOWED", single.answer().isSuccess() ? "" : single.answer().getError().getCode()),
            () -> assertEquals(existing, single.answer().isSuccess() ? "" : single.answer().getError().getMessage(), "the refusal is not the existing one"),
            () -> assertFalse(saidBy(team).contains("a release order is needed"), "the order rule judged another seat: " + saidBy(team)),
            () -> assertFalse(saidBy(team).contains("the mode is Single"), "the mode refused in Team: " + saidBy(team)));
    }

    @Test
    @DisplayName("a tool built by the 10-argument constructor holds no record, so it refuses release-manager as no order, and judges another seat as before")
    void aToolWithoutARecordHoldsNoOrder() throws Exception {
        Hired releaseManager = hireBy(null, Mode.TEAM, "release-manager");
        Hired developer = hireBy(null, Mode.SINGLE, "developer");

        assertRefusedByTheOrder(releaseManager, "none is held");
        assertAll(saidBy(developer),
            () -> assertFalse(developer.answer().isSuccess(), saidBy(developer)),
            () -> assertTrue(saidBy(developer).contains("the mode is Single"), saidBy(developer)),
            () -> assertEquals(0, developer.brainsStarted()));
    }

    @Test
    @DisplayName("a call that no session made is judged by the order too: no order refuses release-manager, an OPEN order lets it go on")
    void aCallOfNoSessionIsJudgedByTheOrderToo() throws Exception {
        assertRefusedByTheOrder(hireWhere(false, chat -> recordHolding(null), null, "release-manager"), "none is held");
        assertRefusedByTheOrder(hireWhere(false, null, null, "release-manager"), "none is held");
        Hired open = hireWhere(false, chat -> recordHolding(ReleaseOrder.State.OPEN), null, "release-manager");

        assertAll(saidBy(open),
            () -> assertFalse(saidBy(open).contains("a release order is needed"), saidBy(open)),
            () -> assertEquals(1, open.brainsStarted(), "the hire did not go on to start its brain"));
    }

    /** Starts nothing but a harmless stand-in for the brain, and counts what it was asked to start. */
    private final class StandsIn implements HostProcesses {

        private final List<HostCommand> started;

        StandsIn(List<HostCommand> started) {
            this.started = started;
        }

        @Override
        public Process start(HostCommand command) throws IOException {
            started.add(command);
            Path file = Files.createTempFile(dir, "brain-", ".sh");
            Files.writeString(file, """
                #!/bin/sh
                echo '{"type":"assistant","message":{"role":"assistant","content":[{"type":"text","text":"done"}]}}'
                echo '{"type":"result","result":"done","total_cost_usd":0.01}'
                """);
            Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rwxr-xr-x"));
            return HostProcesses.system().start(HostCommand.of(file.toString()));
        }

        @Override
        public HostProcessOutcome run(HostCommand command) throws InterruptedException {
            return HostProcesses.system().run(command);
        }

        @Override
        public List<String> executableCandidates(String base) {
            return HostProcesses.system().executableCandidates(base);
        }

        @Override
        public List<String> wrapperNames(String base) {
            return HostProcesses.system().wrapperNames(base);
        }
    }
}
