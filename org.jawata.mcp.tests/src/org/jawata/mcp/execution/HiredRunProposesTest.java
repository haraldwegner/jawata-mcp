package org.jawata.mcp.execution;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.util.List;
import java.util.Map;

import org.jawata.core.host.HostCommand;
import org.jawata.core.host.HostOS;
import org.jawata.core.host.HostProcessOutcome;
import org.jawata.core.host.HostProcesses;
import org.jawata.mcp.knowledge.H2ExperienceStore;
import org.jawata.mcp.knowledge.LearnerEventStore;
import org.jawata.mcp.learn.GatedStep;
import org.jawata.mcp.learn.LearnerEvent;
import org.jawata.mcp.learn.PlanLedger;
import org.jawata.mcp.runtime.RuntimeArtifactStore;
import org.jawata.mcp.step.GateOutcome;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Sprint 28g S9a M5a — one hired run end to end, against the step's own gate
 * clause verbatim: <em>brief issued, gates run, journalled, a proposal record on
 * disk</em>. Each of the four is a separate assertion, because three of them can
 * hold while the fourth silently does not.
 *
 * <p>Driven by a shell script, so no model, API key or network is involved. The
 * script dialect exists for exactly this: a plain-text brain DECLARES its cost
 * and tool steps, so a fixture can produce any shape a real one could.</p>
 */
class HiredRunProposesTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private final HostProcesses host = HostProcesses.system();
    private Path dir;
    private H2ExperienceStore store;
    private LearnerEventStore events;
    private RuntimeArtifactStore artifacts;
    private PlanLedger plans;

    @BeforeEach
    void setUp() throws Exception {
        assumeTrue(!HostOS.current().isWindows(), "the brain fixture is a POSIX shell script");
        dir = Files.createTempDirectory("jawata-hired-run-");
        store = H2ExperienceStore.openMemory();
        events = new LearnerEventStore(store);
        artifacts = new RuntimeArtifactStore(dir.resolve("artifacts"));
        plans = new PlanLedger();
    }

    @AfterEach
    void tearDown() throws Exception {
        if (store != null) {
            store.close();
        }
        if (dir != null) {
            try (var walk = Files.walk(dir)) {
                walk.sorted(java.util.Comparator.reverseOrder()).forEach(p -> {
                    try {
                        Files.deleteIfExists(p);
                    } catch (Exception ignored) {
                        // best effort; the temp dir is the OS's problem after this
                    }
                });
            }
        }
    }

    private HostCommand brain(String body) throws Exception {
        Path file = Files.createTempFile(dir, "brain-", ".sh");
        Files.writeString(file, "#!/bin/sh\n" + body + "\n");
        Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rwxr-xr-x"));
        return HostCommand.of(file.toString());
    }

    /** Where the stand-in runs; its argv is the dialect's to pass on, never the hire's to take. */
    private static HireSite site(HostCommand command) {
        return new HireSite(command.workingDirectory(), command.environment(),
            command.cleanEnvironment());
    }

    private static JsonNode json(String text) {
        try {
            return JSON.readTree(text);
        } catch (Exception e) {
            throw new IllegalStateException("fixture json is not json: " + text, e);
        }
    }

    private static List<GatedStep> twoSteps() {
        return List.of(
            new GatedStep(0, "compile_workspace", json("{\"scope\":\"main\"}")),
            new GatedStep(1, "run_tests", json("{}")));
    }

    /** A gate that answered and found nothing. */
    private static GateOutcome passed(GatedStep step) {
        return new GateOutcome(step.tool(), step.gateArguments(), 0, true);
    }

    /**
     * A process boundary that REMEMBERS the command line it was asked to start, and then starts a
     * harmless stand-in instead.
     *
     * <p>Why it exists: every brain a {@link SeatHire} can construct is a real vendor CLI, so
     * driving the seat form for real would spawn {@code claude} from a unit test. Recording the
     * argv is what makes the seat's own declaration observable without that — the flags under test
     * are the ones this product produced, and the process that actually runs is a shell script.</p>
     */
    private static final class RecordsTheArgv implements HostProcesses {

        private final HostProcesses real;
        private final HostCommand standIn;
        private List<String> asked;

        RecordsTheArgv(HostProcesses real, HostCommand standIn) {
            this.real = real;
            this.standIn = standIn;
        }

        List<String> asked() {
            return asked == null ? List.of() : asked;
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

    @Test
    @DisplayName("28h Stage 28 (f): the HIRE runs a seat whose brain is not contained by a mechanism, without the seat's opt-in, and its manifest carries the one warning; a contained brain's manifest carries none")
    void theHireItselfRunsAnUncontainedBrainAndItsManifestWarns() throws Exception {
        // Whichever caller hands HiredRun a SeatHire (the tool, the scheduler) reaches this one place, so
        // the warning is made here and lands in the run's manifest, which every caller can read.
        HostCommand standIn = brain("echo '{\"type\":\"result\",\"result\":\"done\"}'");
        RecordsTheArgv spy = new RecordsTheArgv(host, standIn);
        HiredRun run = new HiredRun(spy, artifacts, plans, events);
        SeatHire cursor = SeatHire.read("---\nname: pm\nbrain: cursor\nttl_secs: 30\n---\n\nbody\n");
        BrainDialect dialect = cursor.dialect(null, List.of());
        String expected = "writes are not refused by a mechanism on " + dialect.name() + ": " + dialect.writeContainment().report()
            + "; the hire runs and the files it changed are listed in changedFiles";

        String seatSentence = SeatWriteWarning.of(cursor.seat(), cursor.editsFiles(), cursor.brain().label(), dialect.writeContainment()).orElseThrow();

        HiredRun.Proposal proposal = run.issue(cursor, site(standIn), "Do it.", twoSteps(), HiredRunProposesTest::passed, List.of());
        Map<String, Object> manifest = artifacts.readManifest(proposal.artifactId()).orElseThrow();

        SeatHire contained = SeatHire.read("---\nname: pm\nbrain: claude-code\naccepts_uncontained_writes: true\nttl_secs: 30\n---\n\nbody\n");
        HostCommand sends = brain("echo '{\"type\":\"result\",\"result\":\"done\",\"total_cost_usd\":0.03}'");
        HiredRun.Proposal ran = new HiredRun(new RecordsTheArgv(host, sends), artifacts, plans, events, new SelfEndpoint("http://127.0.0.1:41234/mcp", "tok-123"))
            .issue(contained, site(sends), "Do it.", twoSteps(), HiredRunProposesTest::passed, List.of());
        Map<String, Object> containedManifest = artifacts.readManifest(ran.artifactId()).orElseThrow();

        assertAll(
            () -> assertFalse(spy.asked().isEmpty(), "the stand-in was not started"),
            () -> assertEquals(List.of(expected, seatSentence), manifest.get("warnings"), "the manifest: " + manifest),
            () -> assertEquals(Map.of("seat", "pm", "brain", cursor.brain().label(), "basis", dialect.writeContainment().basis().name(), "text", seatSentence),
                manifest.get("seatWriteWarning"), "the manifest: " + manifest),
            () -> assertFalse(containedManifest.containsKey("warnings"), "a contained brain was warned about: " + containedManifest),
            () -> assertFalse(containedManifest.containsKey("seatWriteWarning"), "a contained brain was warned about: " + containedManifest));
    }

    @Test
    @DisplayName("C27-51: a seat that may write (its tools hold an own editor) on a brain nothing contains has the brain's warning in its manifest and no seatWriteWarning")
    void aSeatThatMayWriteHasNoSeatWriteWarningInItsManifest() throws Exception {
        HostCommand standIn = brain("echo '{\"type\":\"result\",\"result\":\"done\"}'");
        SeatHire cursor = SeatHire.read("---\nname: developer\nbrain: cursor\ntools: [inspect, Edit]\nttl_secs: 30\n---\n\nbody\n");

        HiredRun.Proposal proposal = new HiredRun(new RecordsTheArgv(host, standIn), artifacts, plans, events)
            .issue(cursor, site(standIn), "Do it.", twoSteps(), HiredRunProposesTest::passed, List.of());
        Map<String, Object> manifest = artifacts.readManifest(proposal.artifactId()).orElseThrow();

        assertAll(
            () -> assertFalse(manifest.containsKey("seatWriteWarning"), "a seat that may write was warned about: " + manifest),
            () -> assertEquals(1, ((List<?>) manifest.get("warnings")).size(), "only the brain's own warning is owed: " + manifest));
    }

    @Test
    @DisplayName("S16-38: the same seat WITH its opt-in is hired by the same call")
    void theSameSeatWithItsOptInIsHired() throws Exception {
        HostCommand standIn = brain("echo '{\"type\":\"result\",\"result\":\"done\",\"total_cost_usd\":0.01}'");
        HiredRun run = new HiredRun(new RecordsTheArgv(host, standIn), artifacts, plans, events);
        SeatHire cursor = SeatHire.read(
            "---\nname: pm\nbrain: cursor\naccepts_uncontained_writes: true\nttl_secs: 30\n---\n\nbody\n");

        HiredRun.Proposal proposal = run.issue(cursor, site(standIn), "Do it.", twoSteps(),
            HiredRunProposesTest::passed, List.of());

        assertTrue(Files.exists(proposal.record()), "the hire ran and wrote its record");
    }

    @Test
    @DisplayName("28h item (c): the journal row names the seat and its hirer, how long the brain ran and the cost the brain sent, and carries no cost when the brain sent none")
    void theJournalRowCarriesWhatACostViewReads() throws Exception {
        SeatHire seat = SeatHire.read("---\nname: pm\nbrain: claude-code\naccepts_uncontained_writes: true\nttl_secs: 30\n---\n\nbody\n");
        HostCommand sends = brain("echo '{\"type\":\"result\",\"result\":\"done\",\"total_cost_usd\":0.03}'");
        HostCommand silent = brain("echo '{\"type\":\"result\",\"result\":\"done\"}'");

        HiredRun.Proposal paid = new HiredRun(new RecordsTheArgv(host, sends), artifacts, plans, events).labelled("pm", "main", "")
            .issue(seat, site(sends), "Do it.", twoSteps(), HiredRunProposesTest::passed, List.of());
        HiredRun.Proposal free = new HiredRun(new RecordsTheArgv(host, silent), artifacts, plans, events).labelled("pm", "main", "")
            .issue(seat, site(silent), "Do it again.", twoSteps(), HiredRunProposesTest::passed, List.of());

        JsonNode withCost = JSON.readTree(events.eventsOfSession(paid.plan().value()).orElseThrow().get(0).detailJson());
        JsonNode withoutCost = JSON.readTree(events.eventsOfSession(free.plan().value()).orElseThrow().get(0).detailJson());
        assertAll(
            () -> assertEquals("pm", withCost.path("seat").asText(), "which seat ran: " + withCost),
            () -> assertEquals("main", withCost.path("hirer").asText(), "who hired it: " + withCost),
            () -> assertTrue(withCost.path("elapsedMs").isNumber() && withCost.path("elapsedMs").asLong() >= 0, "how long the brain ran: " + withCost),
            () -> assertEquals(0.03, withCost.path("costUsd").asDouble(), 1e-9, "the cost the brain sent: " + withCost),
            () -> assertFalse(withoutCost.hasNonNull("costUsd"), "a brain that sent no cost was given one in the row: " + withoutCost));
    }

    @Test
    @DisplayName("D37: a seat's own declared brain, tools and model reach the command line that is started")
    void aSeatsDeclarationReachesTheRunItHires() throws Exception {
        // THE STAND-IN SPEAKS THE SEAT'S OWN BRAIN, not the script dialect's declarations. The spy
        // replaces the PROCESS and not the DIALECT — which is the point, since the dialect is what
        // the seat chose — so a stand-in emitting `TOOL-STEPS: 3` would be unreadable to claude's
        // reader and the step count would come back zero. These two lines are claude's measured
        // shape: three tool_use BLOCKS in one turn, then the terminal event with its cost.
        HostCommand standIn = brain("""
            echo '{"type":"assistant","message":{"role":"assistant","content":[{"type":"text","text":"I would catalogue the execution package."},{"type":"tool_use"},{"type":"tool_use"},{"type":"tool_use"}]}}'
            echo '{"type":"result","result":"catalogued","total_cost_usd":0.11}'
            """);
        RecordsTheArgv spy = new RecordsTheArgv(host, standIn);
        HiredRun run = new HiredRun(spy, artifacts, plans, events);

        // A seat of the shape jawata-studio ships, plus the brain field D37 adds.
        SeatHire seat = SeatHire.read("""
            ---
            name: cataloguer
            brain: claude-code
            accepts_uncontained_writes: true
            model: claude-sonnet-5
            tools: [search_symbols, inspect, experience]
            ttl_secs: 30
            max_tool_steps: 25
            cost_budget_usd: 1.5
            ---

            You are the cataloguer seat.
            """);

        HiredRun.Proposal proposal = run.issue(seat, site(standIn), "Catalogue the execution package.",
            twoSteps(), HiredRunProposesTest::passed, List.of());
        List<String> argv = spy.asked();
        int allowlist = argv.indexOf("--allowedTools");

        assertAll(
            // THE WIRING D37 IS FOR. Before it, this method passed an empty list with a comment
            // saying nothing held a seat's tool set; the seat held it all along and nothing read it.
            () -> assertTrue(allowlist >= 0, "the seat's tools reached the command line: " + argv),
            () -> assertEquals(List.of("search_symbols", "inspect", "experience"),
                argv.subList(allowlist + 1, argv.size()),
                "in the seat's own order, each its own argument: " + argv),
            // The brain the seat NAMED, not one derived from a model that happens to say "claude".
            () -> assertEquals("claude", argv.get(0), argv.toString()),
            () -> assertTrue(argv.contains("claude-sonnet-5"),
                "and the model it asked that brain for: " + argv),
            // 28h z132: the calls and the cost are counted from what came back, and no limit of the seat file travels to the brain.
            () -> assertEquals(3, proposal.outcome().toolSteps()),
            () -> assertEquals(0.11, proposal.outcome().costUsd().orElseThrow(), 1e-9),
            () -> assertTrue(proposal.outcome().stoppedBy().isEmpty(), "nothing stopped the run"),
            () -> assertFalse(argv.contains("--max-turns"), argv.toString()),
            // And the record a human reads names the attachment, which is the clause the seat
            // form inherits from step 1 rather than re-stating.
            () -> assertTrue(Files.readString(proposal.record()).contains("--allowedTools"),
                "the proposal says how this brain was told which tools to use"),
            // 4.4.1: THE SEAT'S RULES REACH THE BRAIN. Until then the prompt was the brief alone and
            // the stance below the frontmatter was read by nothing — a hired cataloguer ran as a
            // generic agent holding someone else's brief.
            () -> assertTrue(argv.get(2).contains("You are the cataloguer seat."),
                "the stance is in what the brain is asked: " + argv.get(2)),
            () -> assertTrue(argv.get(2).indexOf("You are the cataloguer seat.")
                    < argv.get(2).indexOf("Catalogue the execution package."),
                "the rules come before the brief: " + argv.get(2)),
            () -> assertFalse(argv.get(2).contains("cost_budget_usd"),
                "and the frontmatter is not: " + argv.get(2)),
            () -> assertTrue(Files.readString(proposal.record()).contains(
                "You are the cataloguer seat."),
                "the record shows what the brain was actually asked, not half of it"));
    }

    @Test
    @DisplayName("4.4.1: a hire given the resident's endpoint starts the brain with ONLY that server, and an allowlist in the names it sees")
    void aHireGivenTheResidentsEndpointTalksToThatResidentAlone() throws Exception {
        HostCommand standIn = brain("""
            echo '{"type":"result","result":"done","total_cost_usd":0.01}'
            """);
        RecordsTheArgv spy = new RecordsTheArgv(host, standIn);
        SelfEndpoint self = new SelfEndpoint("http://127.0.0.1:41234/mcp", "tok-123");
        HiredRun run = new HiredRun(spy, artifacts, plans, events, self);

        SeatHire seat = SeatHire.read("""
            ---
            name: cataloguer
            brain: claude-code
            tools: [search_symbols, inspect]
            ttl_secs: 30
            ---

            You are the cataloguer seat.
            """);

        run.issue(seat, site(standIn), "Catalogue it.", twoSteps(), HiredRunProposesTest::passed,
            List.of());
        List<String> argv = spy.asked();
        int config = argv.indexOf("--mcp-config");
        int allowlist = argv.indexOf("--allowedTools");

        assertAll(
            // MEASURED in Sprint 28g: without these the brain loaded the user's every MCP server,
            // setting and hook — $2.26 for a one-word answer — and its allowlist of bare jawata
            // names matched nothing it could see.
            () -> assertTrue(argv.contains("--strict-mcp-config"), argv.toString()),
            () -> assertTrue(config >= 0, "the resident is handed over as the server: " + argv),
            () -> assertTrue(argv.get(config + 1).contains("http://127.0.0.1:41234/mcp")
                    && argv.get(config + 1).contains("Bearer tok-123"),
                "with its own URL and token: " + argv.get(config + 1)),
            () -> assertEquals("project", argv.get(argv.indexOf("--setting-sources") + 1),
                "and none of the user's settings or hooks: " + argv),
            // The CLI's own tools (Bash, Write, Agent, …) are not the seat's to hold: measured on
            // a real PM hire, they were used although the seat's list named none of them.
            () -> assertEquals("", argv.get(argv.indexOf("--tools") + 1),
                "and none of the CLI's built-in tools: " + argv),
            () -> assertEquals(List.of("mcp__jawata__search_symbols", "mcp__jawata__inspect"),
                argv.subList(allowlist + 1, argv.size()),
                "the allowlist says the names the brain actually sees: " + argv));
    }

    @Test
    @DisplayName("S3, D30: a hire gives its brain the resident under the hire's own session id, which is its plan's identity, so the resident keeps that brain's calls apart from every other caller's")
    void aHiresBrainCarriesTheHiresOwnSessionId() throws Exception {
        HostCommand standIn = brain("""
            echo '{"type":"result","result":"done","total_cost_usd":0.01}'
            """);
        RecordsTheArgv spy = new RecordsTheArgv(host, standIn);
        SelfEndpoint self = new SelfEndpoint("http://127.0.0.1:41234/mcp", "tok-123");
        HiredRun run = new HiredRun(spy, artifacts, plans, events, self);
        SeatHire seat = SeatHire.read("""
            ---
            name: cataloguer
            brain: claude-code
            tools: [inspect]
            ttl_secs: 30
            ---

            You are the cataloguer seat.
            """);

        HiredRun.Proposal proposal = run.issue(seat, site(standIn), "Catalogue it.", twoSteps(), HiredRunProposesTest::passed, List.of());
        List<String> argv = spy.asked();
        String config = argv.get(argv.indexOf("--mcp-config") + 1);

        assertTrue(config.contains("\"Mcp-Session-Id\":\"" + proposal.plan().value() + "\""),
            "the brain was not told which session it is: " + config);
        assertFalse(self.claudeMcpConfig().contains("Mcp-Session-Id"), "CONTROL: an endpoint bound to no session sent a session id anyway");
    }

    @Test
    @DisplayName("...and a hire with no endpoint (stdio) keeps the user's own setup and the bare names")
    void aHireWithNoEndpointLeavesTheBrainsSetupAlone() throws Exception {
        HostCommand standIn = brain("""
            echo '{"type":"result","result":"done","total_cost_usd":0.01}'
            """);
        RecordsTheArgv spy = new RecordsTheArgv(host, standIn);
        HiredRun run = new HiredRun(spy, artifacts, plans, events);

        // The opt-in is the seat's word that it may run on a brain no mechanism contains (claude
        // without an endpoint is held only by an instruction): this case is about the ARGV the
        // dialect builds with none, not about whether the hire is allowed.
        run.issue(SeatHire.read(
                "---\nname: c\nbrain: claude-code\naccepts_uncontained_writes: true\ntools: [inspect]\nttl_secs: 30\n---\n"),
            site(standIn), "Catalogue it.", twoSteps(), HiredRunProposesTest::passed, List.of());
        List<String> argv = spy.asked();

        assertAll(
            () -> assertFalse(argv.contains("--strict-mcp-config"), argv.toString()),
            () -> assertFalse(argv.contains("--mcp-config"), argv.toString()),
            () -> assertFalse(argv.contains("--tools"), argv.toString()),
            () -> assertEquals("inspect", argv.get(argv.indexOf("--allowedTools") + 1),
                argv.toString()));
    }

    @Test
    @DisplayName("D57 (l): a run its cost ceiling stopped does not move its plan, though every check would pass over what it left")
    void aRunStoppedByItsCeilingDoesNotMoveItsPlan() throws Exception {
        // Seen live 2026-11-16: a pm hire stopped at $3.70 over a $2.00 ceiling, having hired no one and changed nothing, was closed
        // "3 of 3 passed", because its checks ran over the unchanged tree.
        HostCommand command = brain("""
            echo "I read the code and was about to hire the chief engineer."
            echo "TOOL-STEPS: 47"
            echo "COST-USD: 3.70"
            """);
        HiredRun run = new HiredRun(host, artifacts, plans, events);

        HiredRun.Proposal proposal = run.issue(
            new ScriptDialect(command.executable(), List.of()), site(command),
            "Stage 26 step 1.", new HiredBrain.Ceilings(Duration.ofSeconds(20), 0, 2.0),
            twoSteps(), HiredRunProposesTest::passed);

        assertAll(
            () -> assertTrue(proposal.outcome().stoppedBy().isPresent(), "the ceiling did not stop the run: " + proposal.outcome()),
            () -> assertEquals(0, proposal.stepsPassed(), "a stopped run moved its plan"),
            () -> assertFalse(proposal.complete(), "a stopped run reads as complete"),
            () -> assertTrue(Files.readString(proposal.record()).contains("stopped before it finished"),
                "the record does not say the run was stopped before its checks: " + Files.readString(proposal.record())),
            () -> assertTrue(Files.readString(proposal.record()).contains("DID NOT ANSWER"),
                "a check that never ran is recorded as an answer: " + Files.readString(proposal.record())));
    }

    @Test
    @DisplayName("28h Stage 27 (l), FX-E1c: a worker whose hirer claimed files and that finishes with its tree unchanged and no write recorded does not move its plan, and the same brief with a brain that edits does")
    void aWorkerThatChangedNothingDespiteItsInstructionsDoesNotMoveItsPlan() throws Exception {
        String brief = "Change the colour.\n\nINSTRUCTION 1\nTOOL: Edit\nARGUMENTS: {\"file_path\": \"/x\", \"old_string\": \"a\", \"new_string\": \"b\"}\n";

        Path idleRepo = aTreeHolding("org/x/Foo.java");
        HostCommand idle = brain("echo '{\"type\":\"result\",\"result\":\"done\"}'").in(idleRepo);
        HiredRun.Proposal nothing = new HiredRun(new RecordsTheArgv(host, idle), artifacts, plans, events, null, () -> store).changing(true)
            .readingClaimsFrom(planId -> java.util.Set.of("org/x/Foo.java"))
            .readingWritesFrom(planId -> java.util.Set.of())
            .issue(SeatHire.read(CODE_SEAT), site(idle), brief, twoSteps(), HiredRunProposesTest::passed, List.of());

        Path editedRepo = aTreeHolding("org/x/Foo.java");
        HostCommand edits = brain("echo 'edited' >> '" + editedRepo.resolve("org/x/Foo.java") + "'\n"
            + "echo '{\"type\":\"result\",\"result\":\"done\"}'").in(editedRepo);
        HiredRun.Proposal changed = new HiredRun(new RecordsTheArgv(host, edits), artifacts, plans, events, null, () -> store).changing(true)
            .readingClaimsFrom(planId -> java.util.Set.of("org/x/Foo.java"))
            .readingWritesFrom(planId -> java.util.Set.of())
            .issue(SeatHire.read(CODE_SEAT), site(edits), brief, twoSteps(), HiredRunProposesTest::passed, List.of());

        assertAll(
            () -> assertEquals(0, nothing.stepsPassed(), "a worker that changed nothing moved its plan"),
            () -> assertFalse(nothing.complete(), "a worker that changed nothing reads as complete"),
            () -> assertTrue(Files.readString(nothing.record()).contains("changed nothing"),
                "the record does not say the worker changed nothing: " + Files.readString(nothing.record())),
            () -> assertEquals(2, changed.stepsPassed(), "CONTROL: the same brief with a change did not move its plan"),
            () -> assertTrue(changed.complete(), "CONTROL: the same brief with a change does not read as complete"));
    }

    @Test
    @DisplayName("28h-bugfixes H8 (a), FX-E1c: a worker whose instructions only run tests changes nothing and its checks still count; so does one with no claims and no BUILD instruction whose tool kind is unknown: its gates decide")
    void aWorkerWhoseInstructionsChangeNoCodeIsNotFailedForAnUnchangedTree() throws Exception {
        String runsTests = "Run the tests.\n\nINSTRUCTION 1\nTOOL: run_tests\nARGUMENTS: {\"scope\": {\"kind\": \"class\", \"typeName\": \"org.x.FooTest\"}}\n";
        String edits = "Change the colour.\n\nINSTRUCTION 1\nTOOL: rename_symbol\nARGUMENTS: {\"symbol\": \"org.x.Foo#a\", \"newName\": \"b\"}\n";
        java.util.function.Function<String, java.util.Optional<Boolean>> registry = tool -> java.util.Optional.of(!"run_tests".equals(tool));

        Path testedRepo = aTreeHolding("org/x/Foo.java");
        HostCommand tests = brain("echo '{\"type\":\"result\",\"result\":\"16 of 16 passed\"}'").in(testedRepo);
        HiredRun.Proposal tested = new HiredRun(new RecordsTheArgv(host, tests), artifacts, plans, events, null, () -> store).changing(true)
            .classifyingToolsBy(registry)
            .issue(SeatHire.read(CODE_SEAT), site(tests), runsTests, twoSteps(), HiredRunProposesTest::passed, List.of());

        Path idleRepo = aTreeHolding("org/x/Foo.java");
        HostCommand idle = brain("echo '{\"type\":\"result\",\"result\":\"done\"}'").in(idleRepo);
        HiredRun.Proposal nothing = new HiredRun(new RecordsTheArgv(host, idle), artifacts, plans, events, null, () -> store).changing(true)
            .issue(SeatHire.read(CODE_SEAT), site(idle), edits, twoSteps(), HiredRunProposesTest::passed, List.of());

        assertAll(
            () -> assertEquals(2, tested.stepsPassed(), "a worker that only ran tests was failed for an unchanged tree: "
                + Files.readString(tested.record())),
            () -> assertTrue(tested.complete(), "a worker that only ran tests reads as incomplete"),
            () -> assertEquals(2, nothing.stepsPassed(), "a worker with no claims, no BUILD instruction and a tool of unknown kind was failed for an unchanged tree: "
                + Files.readString(nothing.record())));
    }

    /**
     * A stand-in worker's script: one assistant message carrying these calls in order ({@code Write:rel}, {@code Edit:rel} for the brain's own
     * editor on a file of the tree, {@code run_tests} for a test run), and the production file edited on disk so the tree shows a change.
     */
    private HostCommand workerCalling(Path repo, String... calls) throws Exception {
        StringBuilder blocks = new StringBuilder();
        for (String call : calls) {
            if (blocks.length() > 0) {
                blocks.append(',');
            }
            if (call.equals("run_tests")) {
                blocks.append("{\"type\":\"tool_use\",\"name\":\"mcp__jawata-x__run_tests\",\"input\":{\"action\":\"run\"}}");
            } else {
                String[] editor = call.split(":", 2);
                blocks.append("{\"type\":\"tool_use\",\"name\":\"").append(editor[0]).append("\",\"input\":{\"file_path\":\"")
                    .append(repo.resolve(editor[1])).append("\"}}");
            }
        }
        return brain("echo 'edited' >> '" + repo.resolve("org/x/Foo.java") + "'\n"
            + "echo '{\"type\":\"assistant\",\"message\":{\"content\":[" + blocks + "]}}'\n"
            + "echo '{\"type\":\"result\",\"result\":\"done\"}'").in(repo);
    }

    @Test
    @DisplayName("28h Stage 27 (z5): a worker briefed to build new behaviour moves its plan only when it worked test first, and the same order under a structural brief is not judged")
    void aWorkerBuildingNewBehaviourMovesItsPlanOnlyWhenItWorkedTestFirst() throws Exception {
        String build = "INSTRUCTION 1\nBUILD: org.x.Foo gets a method that greets\nTESTS: it greets by name\n";
        String structural = "INSTRUCTION 1\nTOOL: Edit\nARGUMENTS: {\"file_path\": \"/x\", \"old_string\": \"a\", \"new_string\": \"b\"}\n";
        List<TestFirst.Run> redThenGreen = List.of(TestFirst.Run.RED, TestFirst.Run.GREEN);

        Path wrongRepo = aTreeHolding("org/x/Foo.java", "org/x/FooTest.java");
        HostCommand productionFirst = workerCalling(wrongRepo, "Edit:org/x/Foo.java", "Write:org/x/FooTest.java", "run_tests", "run_tests");
        HiredRun.Proposal wrong = new HiredRun(new RecordsTheArgv(host, productionFirst), artifacts, plans, events, null, () -> store).changing(true)
            .readingTestRunsFrom(plan -> redThenGreen)
            .issue(SeatHire.read(CODE_SEAT), site(productionFirst), build, twoSteps(), HiredRunProposesTest::passed, List.of());

        Path rightRepo = aTreeHolding("org/x/Foo.java", "org/x/FooTest.java");
        HostCommand testFirst = workerCalling(rightRepo, "Write:org/x/FooTest.java", "run_tests", "Edit:org/x/Foo.java", "run_tests");
        HiredRun.Proposal right = new HiredRun(new RecordsTheArgv(host, testFirst), artifacts, plans, events, null, () -> store).changing(true)
            .readingTestRunsFrom(plan -> redThenGreen)
            .issue(SeatHire.read(CODE_SEAT), site(testFirst), build, twoSteps(), HiredRunProposesTest::passed, List.of());

        Path otherRepo = aTreeHolding("org/x/Foo.java", "org/x/FooTest.java");
        HostCommand sameOrder = workerCalling(otherRepo, "Edit:org/x/Foo.java", "Write:org/x/FooTest.java", "run_tests", "run_tests");
        HiredRun.Proposal notBuilding = new HiredRun(new RecordsTheArgv(host, sameOrder), artifacts, plans, events, null, () -> store).changing(true)
            .readingTestRunsFrom(plan -> redThenGreen)
            .issue(SeatHire.read(CODE_SEAT), site(sameOrder), structural, twoSteps(), HiredRunProposesTest::passed, List.of());

        assertAll(
            () -> assertEquals(0, wrong.stepsPassed(), "production code written before a test was seen failing moved the plan"),
            () -> assertFalse(wrong.complete(), "a worker that wrote production code first reads as complete"),
            () -> assertTrue(Files.readString(wrong.record()).contains("before a test was seen failing"),
                "the record does not say why: " + Files.readString(wrong.record())),
            () -> assertEquals(1, wrong.notTestFirst().size(), "the proposal does not carry the order the worker broke: " + wrong.notTestFirst()),
            () -> assertTrue(right.notTestFirst().isEmpty(), "CONTROL: the red, green order carries a violation: " + right.notTestFirst()),
            () -> assertEquals(2, right.stepsPassed(), "CONTROL: the red, green order did not move the plan"),
            () -> assertTrue(right.complete(), "CONTROL: the red, green order does not read as complete"),
            () -> assertEquals(2, notBuilding.stepsPassed(), "CONTROL: a structural brief was judged by the test-first rule"));
    }

    @Test
    @DisplayName("28h-C27-24: a worker's test written into a root only the loaded model calls test code is read as a test when the run is handed the model, and as production code when it is not")
    void aTestRootOnlyTheModelKnowsIsReadAsATestWhenTheRunHoldsTheModel() throws Exception {
        String build = "INSTRUCTION 1\nBUILD: org.x.Foo gets a method that greets\nTESTS: it greets by name\n";
        List<TestFirst.Run> redThenGreen = List.of(TestFirst.Run.RED, TestFirst.Run.GREEN);
        String[] calls = {"Write:org/x/checks/FooChecks.java", "run_tests", "Edit:org/x/Foo.java", "run_tests"};

        Path withModelRepo = aTreeHolding("org/x/Foo.java", "org/x/checks/FooChecks.java");
        HostCommand withModelBrain = workerCalling(withModelRepo, calls);
        HiredRun.Proposal withModel = new HiredRun(new RecordsTheArgv(host, withModelBrain), artifacts, plans, events, null, () -> store).changing(true)
            .readingTestRunsFrom(plan -> redThenGreen)
            .judgingTestFilesBy(path -> path.endsWith("FooChecks.java") ? java.util.Optional.of(true) : java.util.Optional.empty())
            .issue(SeatHire.read(CODE_SEAT), site(withModelBrain), build, twoSteps(), HiredRunProposesTest::passed, List.of());

        Path withoutModelRepo = aTreeHolding("org/x/Foo.java", "org/x/checks/FooChecks.java");
        HostCommand withoutModelBrain = workerCalling(withoutModelRepo, calls);
        HiredRun.Proposal withoutModel = new HiredRun(new RecordsTheArgv(host, withoutModelBrain), artifacts, plans, events, null, () -> store).changing(true)
            .readingTestRunsFrom(plan -> redThenGreen)
            .issue(SeatHire.read(CODE_SEAT), site(withoutModelBrain), build, twoSteps(), HiredRunProposesTest::passed, List.of());

        assertAll(
            () -> assertTrue(withModel.notTestFirst().isEmpty(), "a test the model marks was read as production code: " + withModel.notTestFirst()),
            () -> assertEquals(2, withModel.stepsPassed(), "the plan did not move although the worker wrote its test first"),
            () -> assertFalse(withoutModel.notTestFirst().isEmpty(), "CONTROL: with no model the same worker is held to a path rule that does not know the root"));
    }

    @Test
    @DisplayName("M5a's gate clause, all four: the brief is issued, the gates run, the run is journalled, and the record is on disk")
    void oneHiredRunEndToEnd() throws Exception {
        HostCommand command = brain("""
            echo "I would rename the field and add a test."
            echo "TOOL-STEPS: 4"
            echo "COST-USD: 0.23"
            """);
        HiredRun run = new HiredRun(host, artifacts, plans, events);

        HiredRun.Proposal proposal = run.issue(
            new ScriptDialect(command.executable(), List.of()), site(command),
            "Tidy the ledger's naming.", HiredBrain.Ceilings.of(Duration.ofSeconds(20)),
            twoSteps(), HiredRunProposesTest::passed);

        String record = Files.readString(proposal.record());
        assertAll(
            // 1. THE BRIEF WAS ISSUED — and the record carries it, so a reader can
            // tell what the brain was actually asked.
            () -> assertTrue(record.contains("Tidy the ledger's naming."),
                "the record must carry the brief it was issued"),
            () -> assertTrue(record.contains("I would rename the field"),
                "and what came back"),

            // 2. THE GATES RAN, both of them, and the LEDGER ruled.
            () -> assertEquals(2, proposal.gates().size(), "both steps' gates ran"),
            () -> assertEquals(2, proposal.stepsPassed(),
                "and the ledger advanced the plan past both"),
            () -> assertTrue(proposal.complete()),

            // 3. JOURNALLED. Nobody watched this happen, so the row is the only
            // thing that makes it answerable afterwards.
            () -> assertEquals(1L, events.countByKind()
                .getOrDefault(LearnerEvent.KIND_HIRED_RUN, 0L),
                "one row for one run"),

            // 4. A PROPOSAL RECORD ON DISK, listed as an artifact like any other.
            () -> assertTrue(Files.exists(proposal.record()), "the record is a file"),
            () -> assertTrue(artifacts.list().contains(proposal.artifactId()),
                "and it is an artifact the existing tooling lists"),
            // THE HEADLINE, now READ from the census instead of asserted. This run's working
            // directory is not a git tree, so no census could be taken, and the honest answer is
            // that nothing is established — never "applied: false". The three states are pinned in
            // HiredRunStatesWhatItAppliedTest.
            () -> assertNull(
                artifacts.readManifest(proposal.artifactId()).orElseThrow().get("applied"),
                "no census, so the manifest does not claim nothing was applied"),
            () -> assertTrue(record.contains("NOT ESTABLISHED"),
                "and the record says it in words too: " + record),
            () -> assertTrue(record.contains("- writes: "),
                "and the record states what stops this brain writing: " + record),
            () -> assertEquals("NONE", ((java.util.Map<?, ?>) artifacts
                    .readManifest(proposal.artifactId()).orElseThrow().get("writeContainment"))
                    .get("basis"),
                "a script has no containment of the hire's making, and the manifest says so"),

            // S16-21: WHAT THE CENSUS COVERS, in the manifest beside `applied` and in the record a
            // human reads, the two the headline test cannot see. Deleting either leaves the
            // headline passing, which is how the audit found them uncovered.
            () -> assertEquals(HiredRun.OFF_TREE_SCOPE,
                artifacts.readManifest(proposal.artifactId()).orElseThrow().get("appliedScope"),
                "the manifest says what applied and changedFiles are about"),
            () -> assertTrue(record.contains("- changes counted in: " + HiredRun.OFF_TREE_SCOPE),
                "and the record carries the same sentence: " + record),

            // THE CONTROL for the crashed-brain case: this run exited cleanly, so the
            // record must NOT carry the did-not-exit-cleanly line. Without this, emitting
            // that line unconditionally would pass every assertion over there.
            () -> assertFalse(record.contains("IT DID NOT EXIT CLEANLY"),
                "a clean run's record must not claim it died"),
            () -> assertFalse(record.contains("THE PLAN STOPPED HERE"),
                "nor that the plan stopped, when every step got through"));
    }

    @Test
    @DisplayName("a FAILING gate stops the proposal short, and the record says which step and why")
    void aFailingGateStopsItShort() throws Exception {
        HostCommand command = brain("echo \"done\"");
        HiredRun run = new HiredRun(host, artifacts, plans, events);

        // Step 0's gate passes; step 1's answers and finds two errors.
        HiredRun.Proposal proposal = run.issue(
            new ScriptDialect(command.executable(), List.of()), site(command),
            "A change that does not compile.", HiredBrain.Ceilings.of(Duration.ofSeconds(20)),
            twoSteps(),
            step -> step.index() == 0 ? passed(step)
                : new GateOutcome(step.tool(), step.gateArguments(), 2, true));

        assertAll(
            () -> assertEquals(1, proposal.stepsPassed(), "only the first step got through"),
            () -> assertFalse(proposal.complete()),
            () -> assertEquals(2, proposal.gates().size(),
                "both gates ran — it is the LEDGER that refused the second, not a skipped call"),
            () -> assertTrue(Files.readString(proposal.record()).contains("2 error(s)"),
                "and the record names what the failing gate found"),
            () -> assertTrue(Files.readString(proposal.record()).contains("THE PLAN STOPPED HERE"),
                "and the LEDGER's own reason for stopping, which the per-gate lines cannot"
                    + " give: a gate can report cleanly and the ledger still refuse"),
            // THE REASON'S CONTENT, not just its header. Matching the header alone would
            // stay green against a hardcoded or wrong reason, and the ledger's distinct
            // wordings are the whole payload — this one only it emits.
            () -> assertTrue(Files.readString(proposal.record()).contains("so it did not pass"),
                "the ledger's own words for an answering gate that found errors"));
    }

    @Test
    @DisplayName("a gate that did NOT ANSWER stops it too, and the record does not read its zero as a pass")
    void aRefusedGateStopsItAndSaysSo() throws Exception {
        // The defect this whole chain is shaped around: a refused gate reports
        // ZERO errors, so a record that printed "passed" here would be lying with
        // a true number.
        HostCommand command = brain("echo \"done\"");
        HiredRun run = new HiredRun(host, artifacts, plans, events);

        HiredRun.Proposal proposal = run.issue(
            new ScriptDialect(command.executable(), List.of()), site(command),
            "A change whose gate could not run.", HiredBrain.Ceilings.of(Duration.ofSeconds(20)),
            twoSteps(),
            step -> new GateOutcome(step.tool(), step.gateArguments(), 0, false));

        String record = Files.readString(proposal.record());
        assertAll(
            () -> assertEquals(0, proposal.stepsPassed(), "nothing got through"),
            () -> assertTrue(record.contains("DID NOT ANSWER"),
                "the record says which case this is: " + record),
            () -> assertFalse(record.contains("step 0 (compile_workspace): passed"),
                "and it must NOT read a refused gate's zero as a pass"),
            () -> assertTrue(record.contains("THE PLAN STOPPED HERE"),
                "and the ledger's reason is in the record: " + record),
            () -> assertTrue(record.contains("zero error count says nothing about the tree"),
                "and it is the NON-ANSWER reason rather than the error-count one — the two"
                    + " send a reader to different places, which is why they are separate"));
    }

    /** Whether the ledger's view shows the proposal's plan as closed. */
    private boolean closed(HiredRun.Proposal proposal) {
        return plans.view().stream().anyMatch(view -> view.id().equals(proposal.plan()) && view.closed());
    }

    @Test
    @DisplayName("a finished hire's plan is closed whatever way the hire ended, so it no longer counts as pending")
    void aFinishedHiresPlanIsClosedWhateverHowItEnded() throws Exception {
        HostCommand command = brain("echo \"done\"");
        HiredRun run = new HiredRun(host, artifacts, plans, events);

        HiredRun.Proposal passedAll = run.issue(
            new ScriptDialect(command.executable(), List.of()), site(command),
            "A change that gets through.", HiredBrain.Ceilings.of(Duration.ofSeconds(20)), twoSteps(), HiredRunProposesTest::passed);
        HiredRun.Proposal stoppedShort = run.issue(
            new ScriptDialect(command.executable(), List.of()), site(command),
            "A change whose gate could not run.", HiredBrain.Ceilings.of(Duration.ofSeconds(20)), twoSteps(),
            step -> new GateOutcome(step.tool(), step.gateArguments(), 0, false));

        assertAll(
            () -> assertTrue(closed(passedAll), "a hire that got through left its plan open"),
            () -> assertTrue(closed(stoppedShort), "a hire that stopped at a refused gate left its plan open"),
            () -> assertEquals(List.of(), plans.pending(), "a finished hire's plan is still reported pending"));
    }

    @Test
    @DisplayName("a run with no journal still proposes, and the record is unchanged by its absence")
    void aRunWithoutAJournalStillProposes() throws Exception {
        HostCommand command = brain("echo \"done\"");
        HiredRun run = new HiredRun(host, artifacts, plans, null);

        HiredRun.Proposal proposal = run.issue(
            new ScriptDialect(command.executable(), List.of()), site(command),
            "No journal wired.", HiredBrain.Ceilings.of(Duration.ofSeconds(20)),
            twoSteps(), HiredRunProposesTest::passed);

        assertAll(
            () -> assertTrue(Files.exists(proposal.record()),
                "the proposal is the deliverable; the journal is bookkeeping"),
            () -> assertEquals(2, proposal.stepsPassed()),
            () -> assertEquals(0L, events.countByKind()
                .getOrDefault(LearnerEvent.KIND_HIRED_RUN, 0L),
                "and the CONTROL for the journal assertion above: with no store wired, no row"
                    + " — so that assertion is about the journal and not about the run"));
    }

    @Test
    @DisplayName("a crashed brain's record names the EXIT STATUS — not the manifest")
    void aCrashedBrainsRecordNamesTheExitStatus() throws Exception {
        // The record used to point at the manifest for this, so a brain that SPOKE and
        // then died rendered exactly like one that answered: saidNothing() can only speak
        // for a run that produced no text at all. Separating a crash from silence is the
        // whole point of the outcome's shape, and it has to be legible in the file a
        // human reads.
        HostCommand command = brain("""
            echo "I got half way through."
            echo "Traceback: the adapter died" >&2
            exit 9
            """);
        HiredRun run = new HiredRun(host, artifacts, plans, events);

        HiredRun.Proposal proposal = run.issue(
            new ScriptDialect(command.executable(), List.of()), site(command),
            "A brief whose brain dies.", HiredBrain.Ceilings.of(Duration.ofSeconds(20)),
            twoSteps(), HiredRunProposesTest::passed);

        String record = Files.readString(proposal.record());
        Map<String, Object> manifest =
            artifacts.readManifest(proposal.artifactId()).orElseThrow();
        assertAll(
            () -> assertTrue(record.contains("I got half way through."),
                "PROOF OF LIFE: it really did speak before dying. Without this the case"
                    + " would be the silent one, which saidNothing() already covers"),
            () -> assertTrue(record.contains("IT DID NOT EXIT CLEANLY"),
                "and the RECORD says so, rather than pointing elsewhere: " + record),
            () -> assertTrue(record.contains("exit code 9"),
                "naming the status, which used to live only in the manifest"),
            () -> assertEquals(9, ((Number) manifest.get("exitCode")).intValue(),
                "the manifest still carries it — the record does not replace it"));
    }

    /** An accepted rule, anchored to {@code label} (null binds every seat), written straight into the store. */
    private void acceptedRule(String instruction, String label) {
        store.put(org.jawata.mcp.knowledge.ExperienceEntry.of(
                org.jawata.mcp.knowledge.SymbolFact.of(org.jawata.mcp.knowledge.KnowledgeLane.RULE_TYPE,
                    instruction, org.jawata.mcp.knowledge.Confidence.HIGH).build())
            .status(org.jawata.mcp.knowledge.ExperienceEntry.ACCEPTED)
            .operation(label)
            .situation("when the matter comes up")
            .build());
    }

    @Test
    @DisplayName("D45: the accepted rules that bind a hired seat are in what its brain is asked, one recorded after the build included")
    void theRulesThatBindASeatAreInWhatItsBrainIsAsked() throws Exception {
        HostCommand standIn = brain("echo '{\"type\":\"result\",\"result\":\"done\"}'");
        RecordsTheArgv spy = new RecordsTheArgv(host, standIn);
        HiredRun run = new HiredRun(spy, artifacts, plans, events, null, () -> store);
        SeatHire pm = SeatHire.read("---\nname: pm\nbrain: claude-code\naccepts_uncontained_writes: true\n"
            + "activities: [release]\nttl_secs: 30\n---\n\nYou are the pm.\n");
        SeatHire worker = SeatHire.read("---\nname: worker\nbrain: claude-code\naccepts_uncontained_writes: true\n"
            + "ttl_secs: 30\n---\n\nYou are the worker.\n");
        acceptedRule("never ask a second time before a release push", "release");
        acceptedRule("keep every message short", null);

        run.issue(pm, site(standIn), "Judge the stage.", twoSteps(), HiredRunProposesTest::passed, List.of());
        String pmAsked = String.join(" ", spy.asked());
        run.issue(worker, site(standIn), "Do the stage.", twoSteps(), HiredRunProposesTest::passed, List.of());
        String workerAsked = String.join(" ", spy.asked());
        acceptedRule("answer with the number first", "seat:worker");
        run.issue(worker, site(standIn), "Do the next stage.", twoSteps(), HiredRunProposesTest::passed, List.of());
        String workerAskedAgain = String.join(" ", spy.asked());

        assertAll(
            () -> assertTrue(pmAsked.contains("never ask a second time before a release push"),
                "the PM carries the release activity, so the release rule is in its text: " + pmAsked),
            () -> assertTrue(pmAsked.contains("keep every message short"), "and the rule bound to no seat"),
            // 28h z52: every hired brain is asked for the summary its lead will be told.
            () -> assertTrue(pmAsked.contains("End your answer with a line that reads REPORT:"),
                "the brain was not asked for its report section: " + pmAsked),
            () -> assertFalse(workerAsked.contains("release push"),
                "a worker answers for no release, so the release rule is not in its text: " + workerAsked),
            () -> assertTrue(workerAsked.contains("keep every message short"), "but it carries the general rule"),
            () -> assertFalse(workerAsked.contains("answer with the number first"), "the rule not yet written is not there"),
            () -> assertTrue(workerAskedAgain.contains("answer with the number first"),
                "a rule recorded AFTER the build is in the next hire, with no code change: " + workerAskedAgain));
    }

    private static final String GROUND_MEMBER = "org.jawata.mcp.tools.HireTool#escalate";

    private static final org.jawata.mcp.knowledge.ExperienceRetrieval.AreaMap GROUND = new org.jawata.mcp.knowledge.ExperienceRetrieval.AreaMap(
        "JAWATA MAP — what this area is for\n- the execution area: hires one seat and records the run\n"
            + "- " + GROUND_MEMBER + " (org.jawata.mcp/src/org/jawata/mcp/tools/HireTool.java:431) — hires the next rung for a failed hire",
        List.of(GROUND_MEMBER));

    private static final String CODE_SEAT = "---\nname: worker\nbrain: claude-code\nchanges_code: true\naccepts_uncontained_writes: true\n"
        + "tools: [Edit]\nttl_secs: 30\n---\n\nYou are the worker.\n";

    private static final String READING_SEAT = "---\nname: pm\nbrain: claude-code\naccepts_uncontained_writes: true\n"
        + "ttl_secs: 30\n---\n\nYou are the pm.\n";

    private String hiredRow(HiredRun.Proposal proposal) {
        return events.eventsOfSession(proposal.plan().value()).orElseThrow().stream()
            .filter(e -> LearnerEvent.KIND_HIRED_RUN.equals(e.kind())).findFirst().orElseThrow().detailJson();
    }

    @Test
    @DisplayName("S14 D16: the area's jobs are burned into a code-changing seat's prompt, asked with its brief, and the row says shown and chosen")
    void theAreasJobsAreBurnedIntoACodeChangingSeatsPrompt() throws Exception {
        HostCommand standIn = brain("echo '{\"type\":\"result\",\"result\":\"done\"}'");
        RecordsTheArgv spy = new RecordsTheArgv(host, standIn);
        List<String> asked = new java.util.ArrayList<>();
        HiredRun run = new HiredRun(spy, artifacts, plans, events, null, () -> store, brief -> {
            asked.add(brief);
            return GROUND;
        });

        HiredRun.Proposal proposal = run.issue(SeatHire.read(CODE_SEAT), site(standIn), "Make the hire tool escalate a failed hire.",
            twoSteps(), HiredRunProposesTest::passed, List.of());
        String prompt = String.join(" ", spy.asked());
        JsonNode ground = json(hiredRow(proposal)).path("areaGround");

        assertAll(
            () -> assertEquals(List.of("Make the hire tool escalate a failed hire."), asked, "the catalogue was asked with the hirer's own words"),
            () -> assertTrue(prompt.contains("## The ground you work on"), "the prompt has the section: " + prompt),
            () -> assertTrue(prompt.contains("HireTool.java:431"), "with the member's live location: " + prompt),
            () -> assertTrue(prompt.indexOf("The ground you work on") < prompt.indexOf("Your brief"), "before the brief it is asked to do"),
            () -> assertEquals(1, ground.path("shown").size(), "one job shown: " + ground),
            () -> assertEquals(GROUND_MEMBER, ground.path("shown").path(0).asText(), "the row names what was shown: " + ground),
            () -> assertTrue(ground.path("chosen").isArray() && ground.path("chosen").isEmpty(),
                "no change could be attributed in this tree, so none is counted as chosen: " + ground));
    }

    @Test
    @DisplayName("S14 D16: a seat that only reads is not given the ground, and the catalogue is not asked for it")
    void aSeatThatOnlyReadsIsNotGivenTheGround() throws Exception {
        HostCommand standIn = brain("echo '{\"type\":\"result\",\"result\":\"done\"}'");
        RecordsTheArgv spy = new RecordsTheArgv(host, standIn);
        List<String> asked = new java.util.ArrayList<>();
        HiredRun run = new HiredRun(spy, artifacts, plans, events, null, () -> store, brief -> {
            asked.add(brief);
            return GROUND;
        });

        HiredRun.Proposal proposal = run.issue(SeatHire.read(READING_SEAT), site(standIn), "Judge the stage.", twoSteps(),
            HiredRunProposesTest::passed, List.of());

        assertAll(
            () -> assertFalse(String.join(" ", spy.asked()).contains("The ground you work on"), "no ground in a reading seat's prompt"),
            () -> assertEquals(List.of(), asked, "and the catalogue was never asked"),
            () -> assertTrue(json(hiredRow(proposal)).path("areaGround").isMissingNode(), "and the row claims no ground it did not have"));
    }

    @Test
    @DisplayName("S14 D16: a lookup that throws puts a failed-lookup line in the prompt and does not stop the hire")
    void aLookupThatFailsIsSaidAndDoesNotStopTheHire() throws Exception {
        HostCommand standIn = brain("echo '{\"type\":\"result\",\"result\":\"done\"}'");
        RecordsTheArgv spy = new RecordsTheArgv(host, standIn);
        HiredRun run = new HiredRun(spy, artifacts, plans, events, null, () -> store, brief -> {
            throw new IllegalStateException("the store is closed");
        });

        HiredRun.Proposal proposal = run.issue(SeatHire.read(CODE_SEAT), site(standIn), "Do the stage.", twoSteps(),
            HiredRunProposesTest::passed, List.of());
        String prompt = String.join(" ", spy.asked());

        assertAll(
            () -> assertTrue(Files.exists(proposal.record()), "the hire still ran"),
            () -> assertTrue(prompt.contains("a failed lookup, not an absence"), "and the prompt says the lookup failed: " + prompt),
            () -> assertTrue(json(hiredRow(proposal)).path("areaGround").isMissingNode(), "with nothing shown, the row claims no ground"));
    }

    @Test
    @DisplayName("S14 D16: a hire made without the area function carries no ground, exactly as before")
    void aHireWithoutTheAreaFunctionCarriesNoGround() throws Exception {
        HostCommand standIn = brain("echo '{\"type\":\"result\",\"result\":\"done\"}'");
        RecordsTheArgv spy = new RecordsTheArgv(host, standIn);
        HiredRun run = new HiredRun(spy, artifacts, plans, events, null, () -> store);

        run.issue(SeatHire.read(CODE_SEAT), site(standIn), "Do the stage.", twoSteps(), HiredRunProposesTest::passed, List.of());

        assertFalse(String.join(" ", spy.asked()).contains("The ground you work on"));
    }

    /** A git working tree holding these committed source files, which is the instrument that sees what a brain wrote. */
    private Path aTreeHolding(String... sources) throws Exception {
        Path repo = Files.createDirectory(dir.resolve("repo-" + System.nanoTime()));
        host.run(HostCommand.of(List.of("git", "init", "-q")).in(repo));
        for (String source : sources) {
            Files.createDirectories(repo.resolve(source).getParent());
            Files.writeString(repo.resolve(source), "class X {}\n");
            host.run(HostCommand.of(List.of("git", "add", source)).in(repo));
        }
        host.run(HostCommand.of(List.of("git", "-c", "user.email=p@p", "-c", "user.name=probe", "commit", "-qm", "base")).in(repo));
        return repo;
    }

    private static final org.jawata.mcp.knowledge.ExperienceRetrieval.AreaMap TWO_MEMBERS = new org.jawata.mcp.knowledge.ExperienceRetrieval.AreaMap(
        "JAWATA MAP — what this area is for\n- org.x.Foo#go (org/x/Foo.java:1) — goes\n- org.x.Bar#stay (org/x/Bar.java:1) — stays",
        List.of("org.x.Foo#go", "org.x.Bar#stay"));

    @Test
    @DisplayName("S14 D16: the journal row lists as chosen the shown member whose file the brain edited, and not the one it left alone")
    void theRowNamesTheShownMemberWhoseFileTheBrainEdited() throws Exception {
        Path repo = aTreeHolding("org/x/Foo.java", "org/x/Bar.java");
        HostCommand standIn = brain("echo 'edited' >> '" + repo.resolve("org/x/Foo.java") + "'\n"
            + "echo '{\"type\":\"result\",\"result\":\"done\"}'").in(repo);
        HiredRun run = new HiredRun(new RecordsTheArgv(host, standIn), artifacts, plans, events, null, () -> store, brief -> TWO_MEMBERS);

        HiredRun.Proposal proposal = run.issue(SeatHire.read(CODE_SEAT), site(standIn), "Make Foo go faster.", twoSteps(),
            HiredRunProposesTest::passed, List.of());
        JsonNode ground = json(hiredRow(proposal)).path("areaGround");

        assertAll(
            () -> assertEquals(2, ground.path("shown").size(), "both jobs were shown: " + ground),
            () -> assertEquals(1, ground.path("chosen").size(), "one was worked in: " + ground),
            () -> assertEquals("org.x.Foo#go", ground.path("chosen").path(0).asText(), "the one whose file the brain edited: " + ground));
    }

    @Test
    @DisplayName("S14 D16 control: a brain that edits some other file leaves chosen empty, though both jobs were shown")
    void aBrainThatEditsAnotherFileChoosesNothing() throws Exception {
        Path repo = aTreeHolding("org/x/Foo.java", "org/x/Bar.java", "org/x/Elsewhere.java");
        HostCommand standIn = brain("echo 'edited' >> '" + repo.resolve("org/x/Elsewhere.java") + "'\n"
            + "echo '{\"type\":\"result\",\"result\":\"done\"}'").in(repo);
        HiredRun run = new HiredRun(new RecordsTheArgv(host, standIn), artifacts, plans, events, null, () -> store, brief -> TWO_MEMBERS);

        HiredRun.Proposal proposal = run.issue(SeatHire.read(CODE_SEAT), site(standIn), "Make Foo go faster.", twoSteps(),
            HiredRunProposesTest::passed, List.of());
        JsonNode ground = json(hiredRow(proposal)).path("areaGround");

        assertAll(
            () -> assertEquals(2, ground.path("shown").size(), "both jobs were shown: " + ground),
            () -> assertTrue(ground.path("chosen").isArray() && ground.path("chosen").isEmpty(), "and none was worked in: " + ground));
    }

    @Test
    @DisplayName("S14 D16: chosen is the shown members whose source file the run changed, nested types included")
    void chosenIsTheShownMembersWhoseFileTheRunChanged() {
        List<String> shown = List.of("org.jawata.mcp.tools.HireTool#escalate", "org.jawata.mcp.tools.HireTool$Inner#go",
            "org.jawata.mcp.knowledge.ExperienceStore#put");
        TreeAttribution.Attribution changed = new TreeAttribution.Attribution(
            java.util.Optional.of(List.of("org.jawata.mcp/src/org/jawata/mcp/tools/HireTool.java", "docs/readme.md")), "git status");
        TreeAttribution.Attribution unknown = new TreeAttribution.Attribution(java.util.Optional.empty(), "NOT ATTRIBUTABLE");

        assertAll(
            () -> assertEquals(List.of("org.jawata.mcp.tools.HireTool#escalate", "org.jawata.mcp.tools.HireTool$Inner#go"),
                HiredRun.chosenGround(shown, changed), "both members of the changed file, the nested type with its outer"),
            () -> assertEquals(List.of(), HiredRun.chosenGround(shown, unknown), "no census means none named, not all"),
            () -> assertEquals(List.of(), HiredRun.chosenGround(List.of("org.jawata.mcp.tools.HireToolFoo#x"), changed),
                "a type that merely begins with the changed file's name is not it"));
    }

    @Test
    @DisplayName("a reaped run's record reports NO cost rather than zero")
    void aReapedRunsRecordDoesNotInventACost() throws Exception {
        // Rust defect 2, carried through to the thing a human reads: cost arrives
        // on the terminal event, so a run killed on its clock never reports one.
        HostCommand command = brain("""
            echo "starting"
            sleep 60
            echo "COST-USD: 99.99"
            """);
        HiredRun run = new HiredRun(host, artifacts, plans, events);

        HiredRun.Proposal proposal = run.issue(
            new ScriptDialect(command.executable(), List.of()), site(command),
            "A run that will be reaped.", HiredBrain.Ceilings.of(Duration.ofSeconds(2)),
            twoSteps(), HiredRunProposesTest::passed);

        Map<String, Object> manifest =
            artifacts.readManifest(proposal.artifactId()).orElseThrow();
        assertAll(
            () -> assertTrue(proposal.outcome().timedOut(), "the wall clock reaped it"),
            () -> assertEquals(null, manifest.get("costUsd"),
                "ABSENT in the manifest, which a caller must not round to zero"),
            () -> assertEquals(Boolean.FALSE, manifest.get("sawTerminalCost"),
                "and the flag says which case it is"),
            () -> assertTrue(Files.readString(proposal.record())
                    .contains("NOT REPORTED (absent, which is not zero)"),
                "the record says it in words, because a human reads that and not the manifest"));
    }
}
