package org.jawata.mcp.execution;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.jawata.core.host.HostCommand;
import org.jawata.core.host.HostProcesses;
import org.jawata.mcp.knowledge.H2ExperienceStore;
import org.jawata.mcp.knowledge.LearnerEventStore;
import org.jawata.mcp.learn.GatedStep;
import org.jawata.mcp.learn.PlanLedger;
import org.jawata.mcp.runtime.RuntimeArtifactStore;
import org.jawata.mcp.step.GateOutcome;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 28h-bugfixes 2e W11 (D13 item 6, clause 2): a failed check sends the same hire back before it ends.
 *
 * <p>The hire is the stand-in ACP agent asked to be half done: its first answer is an upward message that names no cost, after one edit. When
 * the engine sends it back it keeps what it was told (one line per turn, opened by its session id), and mends unless a marker says not to.
 * Every claim below is read from what the hire was told and from the hire's own record, not from a flag the run keeps about itself.</p>
 */
class AFailedCheckSendsTheSameHireBackTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String SEAT = "---\nname: cataloguer\nbrain: cursor\naccepts_uncontained_writes: true\nttl_secs: 60\nmax_tool_steps: 8\ntools: [inspect]\n---\n\nbody\n";
    private static final String CHECKS_ITS_ANSWER = SEAT.replace("tools: [inspect]\n", "tools: [inspect]\nanswer_gates: [upward_message]\n");
    private static final String BUILD = "HALFDONE\n\nINSTRUCTION 1\nBUILD: org.x.Foo gets a method that greets\nTESTS: it greets by name\n";

    private final HostProcesses host = HostProcesses.system();
    private H2ExperienceStore store;
    private Path dir;
    private PlanLedger plans;
    private AcpBrainSession.Program agent;
    private final List<String> asked = new ArrayList<>();

    @BeforeEach
    void startTheStandIn() throws Exception {
        dir = Files.createTempDirectory("jawata-sent-back-");
        store = H2ExperienceStore.openMemory();
        plans = new PlanLedger();
        try (InputStream in = AFailedCheckSendsTheSameHireBackTest.class.getResourceAsStream("/test-resources/acp/FakeAcpAgent.java.txt")) {
            assertNotNull(in, "the stand-in agent is not among the test resources");
            Files.write(dir.resolve("FakeAcpAgent.java"), in.readAllBytes());
        }
        Path java = Path.of(System.getProperty("java.home"), "bin", "java");
        agent = new AcpBrainSession.Program(List.of(java.toString(), dir.resolve("FakeAcpAgent.java").toString()),
            Map.of("FAKE_ACP_STATE", dir.toString()));
    }

    @AfterEach
    void removeWhatTheTestMade() throws Exception {
        store.close();
        try (var walk = Files.walk(dir)) {
            walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
        }
    }

    /** The checks a hirer declares here: the compile, which passes, and the tests, which pass once the hire has mended; each asking is kept. */
    private GateOutcome check(GatedStep step) {
        asked.add(step.tool());
        boolean red = "run_tests".equals(step.tool()) && !Files.exists(dir.resolve("mended.marker"));
        return new GateOutcome(step.tool(), step.gateArguments(), red ? 1 : 0, true);
    }

    private HiredRun.Proposal hire(HiredRun run, String seat, Path folder, String brief, String... checks) throws Exception {
        List<GatedStep> steps = new ArrayList<>();
        for (String tool : checks) {
            steps.add(new GatedStep(steps.size(), tool, JSON.createObjectNode()));
        }
        return run.issue(SeatHire.read(seat), HireSite.in(folder), brief, steps, this::check, List.of(), Optional.of(agent));
    }

    private HiredRun aRun() {
        return new HiredRun(host, new RuntimeArtifactStore(dir.resolve("artifacts")), plans, new LearnerEventStore(store));
    }

    /** What the hire was told each time the engine sent it back: its session id, a bar, and the text. */
    private List<String> toldWhenSentBack() throws Exception {
        Path kept = dir.resolve("sent-back.txt");
        return Files.exists(kept) ? Files.readAllLines(kept) : List.of();
    }

    /** A git working tree with one committed production file, which is what lets a run see whether its worker changed anything. */
    private Path aTreeWithFoo() throws Exception {
        Path repo = Files.createDirectory(dir.resolve("repo"));
        host.run(HostCommand.of(List.of("git", "init", "-q")).in(repo));
        Files.createDirectories(repo.resolve("org/x"));
        Files.writeString(repo.resolve("org/x/Foo.java"), "class Foo {}\n");
        host.run(HostCommand.of(List.of("git", "add", "org/x/Foo.java")).in(repo));
        host.run(HostCommand.of(List.of("git", "-c", "user.email=p@p", "-c", "user.name=probe", "commit", "-qm", "base")).in(repo));
        return repo;
    }

    @Test
    @DisplayName("2e W11: a hire whose answer fails its seat's answer check is sent back once, in its own session, told what the check refused; it mends, and the hire passes with the calls of both turns in its record")
    void aHireWhoseAnswerCheckFailsIsSentBackAndPasses() throws Exception {
        HiredRun.Proposal proposal = hire(aRun(), CHECKS_ITS_ANSWER, dir, "HALFDONE", "compile_workspace");
        List<String> told = toldWhenSentBack();
        String all = String.join("\n", told);

        assertAll(
            () -> assertEquals(1, told.size(), "the hire whose answer check failed was not sent back once; it was told: " + told
                + "; its answer: " + proposal.outcome().text()),
            () -> assertTrue(all.contains("omits the COST"), "the hire was not told what the check refused in its answer: " + all),
            () -> assertTrue(all.startsWith(proposal.outcome().brainSessionId().orElse("no session") + "|"),
                "the hire was sent back in another session than the one it worked in: " + all),
            () -> assertTrue(proposal.complete(), "the hire that mended its answer did not pass: " + Files.readString(proposal.record())),
            () -> assertEquals(2, proposal.stepsPassed()),
            () -> assertTrue(proposal.outcome().text().contains("**Cost:**"), "the run's answer is not the mended one: " + proposal.outcome().text()),
            () -> assertEquals(2, proposal.outcome().toolCalls().size(),
                "the run's record does not hold the calls of both its turns: " + proposal.outcome().toolCalls()));
    }

    @Test
    @DisplayName("2e W11: a hire that does not mend is told once about the check and not again; it ends with the check open, as it did before")
    void aHireThatDoesNotMendIsToldOnceAndEndsWithItsCheckOpen() throws Exception {
        Files.writeString(dir.resolve("unmended.marker"), "stays as it is");

        HiredRun.Proposal proposal = hire(aRun(), CHECKS_ITS_ANSWER, dir, "HALFDONE", "compile_workspace");

        assertAll(
            () -> assertEquals(1, toldWhenSentBack().size(), "a hire that does not mend is told once, no more and no less: " + toldWhenSentBack()),
            () -> assertFalse(proposal.complete(), "a hire whose answer check stays failed reads as complete"),
            () -> assertEquals(0, proposal.stepsPassed()),
            () -> assertTrue(Files.readString(proposal.record()).contains("omits the COST"),
                "the record does not say what the check refused: " + Files.readString(proposal.record())));
    }

    @Test
    @DisplayName("2e W11: a hire whose declared check fails at the end of its turn is sent back naming that check, and passes once it has mended; the check is asked twice, not a third time at the end")
    void aHireWhoseDeclaredCheckFailsIsSentBackAndPasses() throws Exception {
        HiredRun.Proposal proposal = hire(aRun(), SEAT, dir, "HALFDONE", "compile_workspace", "run_tests");
        String all = String.join("\n", toldWhenSentBack());

        assertAll(
            () -> assertEquals(1, toldWhenSentBack().size(), "the hire whose declared check failed was not sent back once: " + all),
            () -> assertTrue(all.contains("check 2 of 2 (run_tests)"), "the hire was not told which of its checks did not pass: " + all),
            () -> assertTrue(proposal.complete(), "the hire that mended did not pass: " + Files.readString(proposal.record())),
            () -> assertEquals(2, proposal.stepsPassed()),
            () -> assertEquals(2, asked.stream().filter("run_tests"::equals).count(),
                "the tests are asked when the first turn ends and once after the hire mended: " + asked));
    }

    @Test
    @DisplayName("2e W11: a worker that ends its turn with nothing changed although files were claimed for it is told so, does the change in its second turn, and passes")
    void aWorkerThatChangedNothingIsSentBackAndDoesTheChange() throws Exception {
        Path repo = aTreeWithFoo();
        Files.writeString(dir.resolve("mend-writes"), repo.resolve("org/x/Foo.java").toString());
        HiredRun worker = aRun().changing(true).readingClaimsFrom(plan -> Set.of("org/x/Foo.java")).readingWritesFrom(plan -> Set.of());

        HiredRun.Proposal proposal = hire(worker, SEAT, repo, "HALFDONE", "compile_workspace", "run_tests");
        String all = String.join("\n", toldWhenSentBack());

        assertAll(
            () -> assertEquals(1, toldWhenSentBack().size(), "the worker that changed nothing was not sent back once: " + all),
            () -> assertTrue(all.contains("changed nothing"), "the worker was not told that it changed nothing: " + all),
            () -> assertTrue(proposal.complete(), "the worker that then made its change did not pass: " + Files.readString(proposal.record())),
            () -> assertTrue(Files.readString(repo.resolve("org/x/Foo.java")).contains("changed by the brain"), "CONTROL: the stand-in did not write"));
    }

    @Test
    @DisplayName("2e W11: a worker whose record already shows production code written before any test is not sent back, since no turn can mend that; no check is asked at the end of its turn, and its hire fails as before")
    void aWorkerWhoseRecordBreaksTheTestFirstRuleIsNotSentBack() throws Exception {
        Path repo = aTreeWithFoo();
        Files.writeString(dir.resolve("first-writes"), repo.resolve("org/x/Foo.java").toString());
        HiredRun worker = aRun().changing(true);

        HiredRun.Proposal proposal = hire(worker, SEAT, repo, BUILD, "compile_workspace", "run_tests");

        assertAll(
            () -> assertEquals(List.of(), toldWhenSentBack(), "a worker was sent back for what no further turn can mend"),
            () -> assertFalse(asked.contains("run_tests"), "a check was asked although the record already fails the hire: " + asked),
            () -> assertFalse(proposal.complete(), "a worker that wrote production code before any test reads as complete"),
            () -> assertTrue(Files.readString(proposal.record()).contains("test first"),
                "the record does not say the work was not built test first: " + Files.readString(proposal.record())));
    }
}
