package org.jawata.mcp.execution;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;

import org.jawata.core.host.HostProcesses;
import org.jawata.mcp.knowledge.H2ExperienceStore;
import org.jawata.mcp.knowledge.LearnerEventStore;
import org.jawata.mcp.learn.GatedStep;
import org.jawata.mcp.learn.PlanLedger;
import org.jawata.mcp.runtime.RuntimeArtifactStore;
import org.jawata.mcp.step.GateOutcome;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * S2-2 (28hb-343): a hire whose check is refused by the ledger (its plan has been dropped while it ran) returns within a
 * minute, is sent back at most once, and its record says the check could not run. Pattern: AFailedCheckSendsTheSameHireBackTest.
 */
class AHireWhoseCheckIsRefusedEndsWithinAMinuteTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String SEAT = "---\nname: cataloguer\nbrain: cursor\naccepts_uncontained_writes: true\nttl_secs: 60\nmax_tool_steps: 8\ntools: [inspect]\n---\n\nbody\n";
    private static final String BUILD = "HALFDONE\n\nINSTRUCTION 1\nBUILD: org.x.Foo gets a method that greets\nTESTS: it greets by name\n";

    private final HostProcesses host = HostProcesses.system();
    private H2ExperienceStore store;
    private Path dir;
    private PlanLedger plans;
    private AcpBrainSession.Program agent;
    private boolean forgotten;

    @BeforeEach
    void startTheStandIn() throws Exception {
        dir = Files.createTempDirectory("jawata-refused-check-");
        store = H2ExperienceStore.openMemory();
        plans = new PlanLedger();
        try (InputStream in = AHireWhoseCheckIsRefusedEndsWithinAMinuteTest.class.getResourceAsStream("/test-resources/acp/FakeAcpAgent.java.txt")) {
            assertTrue(in != null, "the stand-in agent is not among the test resources");
            Files.write(dir.resolve("FakeAcpAgent.java"), in.readAllBytes());
        }
        Path java = Path.of(System.getProperty("java.home"), "bin", "java");
        agent = new AcpBrainSession.Program(List.of(java.toString(), dir.resolve("FakeAcpAgent.java").toString()),
            Map.of("FAKE_ACP_STATE", dir.toString()));
    }

    @AfterEach
    void removeWhatTheTestMade() throws Exception {
        store.close();
        try (Stream<Path> walk = Files.walk(dir)) {
            walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
        }
    }

    /** The first asking makes the hire's plan unknown to the ledger, by opening 130 other plans: the ledger drops its oldest. */
    private GateOutcome check(GatedStep step) {
        if (!forgotten) {
            forgotten = true;
            for (int i = 0; i < 130; i++) {
                plans.open(List.of(new GatedStep(0, "x", JSON.createObjectNode())));
            }
        }
        return new GateOutcome(step.tool(), step.gateArguments(), 0, true);
    }

    private List<String> toldWhenSentBack() throws Exception {
        Path kept = dir.resolve("sent-back.txt");
        return Files.exists(kept) ? Files.readAllLines(kept) : new ArrayList<>();
    }

    @Test
    void aHireWhoseCheckIsRefusedEndsWithinAMinute() throws Exception {
        HiredRun run = new HiredRun(host, new RuntimeArtifactStore(dir.resolve("artifacts")), plans, new LearnerEventStore(store));
        List<GatedStep> steps = List.of(new GatedStep(0, "compile_workspace", JSON.createObjectNode()));

        HiredRun.Proposal proposal = assertTimeoutPreemptively(Duration.ofSeconds(60), () ->
            run.issue(SeatHire.read(SEAT), HireSite.in(dir), BUILD, steps, this::check, List.of(), Optional.of(agent)));

        List<String> told = toldWhenSentBack();
        String record = Files.readString(proposal.record());
        assertAll(
            () -> assertTrue(told.size() <= 1, "the refused hire was sent back " + told.size() + " times: " + told),
            () -> assertTrue(record.contains("could not run"), "the record does not say the check could not run: " + record));
    }
}
