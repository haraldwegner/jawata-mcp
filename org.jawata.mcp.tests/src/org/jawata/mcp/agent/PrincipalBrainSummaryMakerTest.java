package org.jawata.mcp.agent;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.InvocationTargetException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.jawata.core.host.HostProcesses;
import org.jawata.mcp.execution.AcpBrainSession;
import org.jawata.mcp.execution.HireSite;
import org.jawata.mcp.execution.HiredBrain;
import org.jawata.mcp.execution.Hirer;
import org.jawata.mcp.execution.SeatTree;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 28h-bugfixes K3: the summary of the turns a handover leaves out is written by the brain's own program, and no other test reaches that maker:
 * the tests of {@link PrincipalBrainReopenTest} and {@link PrincipalBrainSummaryClockTest} replace it. Here the maker is left as it is, and the
 * stand-in agent answers the summary prompt, so a maker that returned no summary would show in the note the first prompt owes.
 */
class PrincipalBrainSummaryMakerTest {

    private Path dir;
    private Path agentSource;
    private PrincipalBrain brain;

    @BeforeEach
    void putTheStandInAgentOnDisk() throws IOException {
        dir = Files.createTempDirectory("jawata-summary-maker-");
        try (InputStream in = PrincipalBrainSummaryMakerTest.class.getResourceAsStream("/test-resources/acp/FakeAcpAgent.java.txt")) {
            assertNotNull(in, "the stand-in agent is not among the test resources");
            agentSource = dir.resolve("FakeAcpAgent.java");
            Files.write(agentSource, in.readAllBytes());
        }
        MainSessions.install(dir.resolve("main-sessions"));
    }

    @AfterEach
    void removeWhatWasCreated() throws IOException {
        if (brain != null) {
            brain.close();
        }
        MainSessions.uninstall();
        try (var walk = Files.walk(dir)) {
            walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
        }
    }

    @Test
    @DisplayName("K3: the real summary maker asks the program for the summary of the left-out turns, and the first prompt carries what it answered")
    void theRealMakerGivesTheProgramsSummaryToTheFirstPrompt() throws Exception {
        Map<String, String> environment = new HashMap<>();
        environment.put("FAKE_ACP_STATE", dir.toString());
        AcpBrainSession.Program started = new AcpBrainSession.Program(List.of(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
            "-Xss256m", agentSource.toString(), "cursor"), environment);
        brain = new PrincipalBrain(HostProcesses.system(), Optional.of(started), HireSite.in(dir), null, List.of("inspect"),
            new Hirer(SeatTree.standard(), Map.of(), java.util.Set.of()), HiredBrain.Ceilings.of(Duration.ofSeconds(60)));
        List<AgentRecorder.Turn> turns = new ArrayList<>();
        turns.add(new AgentRecorder.Turn(List.of("remember EARLIERWORD"), List.of("noted"), List.of()));
        for (int i = 0; i < 300; i++) {
            turns.add(new AgentRecorder.Turn(List.of("question " + i + " " + "x".repeat(150)), List.of("answer " + i + " " + "y".repeat(150)), List.of()));
        }
        brain.reopen("conv-maker", turns);

        // the call that opens the conversation, with a hard guard, so a maker that hangs fails the test and does not hold the run
        FutureTask<String> opening = new FutureTask<>(() -> {
            var start = PrincipalBrain.class.getDeclaredMethod("conversation");
            start.setAccessible(true);
            try {
                start.invoke(brain);
            } catch (InvocationTargetException failed) {
                throw failed.getCause() instanceof Exception cause ? cause : failed;
            }
            var owed = PrincipalBrain.class.getDeclaredField("owedNote");
            owed.setAccessible(true);
            return (String) owed.get(brain);
        });
        Thread thread = new Thread(opening, "summary-maker-test");
        thread.setDaemon(true);
        thread.start();
        String note = null;
        try {
            note = opening.get(30, TimeUnit.SECONDS);
        } catch (TimeoutException hung) {
            opening.cancel(true);
            fail("the call that opens the conversation did not answer within 30 seconds");
        } catch (ExecutionException failed) {
            throw failed.getCause() instanceof Exception cause ? cause : failed;
        }

        String owed = note;
        assertAll(
            () -> assertTrue(owed.contains("A summary of the conversation before these turns:"), "the summary is not introduced: " + head(owed)),
            () -> assertTrue(owed.contains("THE REAL SUMMARY K3"), "the program's summary is not in the first prompt: " + head(owed)),
            () -> assertFalse(owed.contains("no summary of them was made"), "the prompt says no summary was made though the program wrote one: " + head(owed)));
    }

    private static String head(String text) {
        return text.length() > 300 ? text.substring(0, 300) + "..." : text;
    }
}
