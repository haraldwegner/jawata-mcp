package org.jawata.mcp.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.BooleanSupplier;

import org.jawata.core.host.HostProcesses;
import org.jawata.mcp.execution.AcpBrainSession;
import org.jawata.mcp.execution.HireRegistry;
import org.jawata.mcp.execution.HireSite;
import org.jawata.mcp.execution.HiredBrain;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 28hb-231, W3: the end of a call is read from the brain's stream. A lead whose brain says its call completed or failed shows no current call
 * in the team answer's facts, one whose call is only in progress, or whose end names a call nothing opened, still shows it. Run against the
 * stand-in agent's ENDCALL markers, with the lead's turn held open to the end of each test.
 */
class ToolCallEndTest {

    private final HostProcesses host = HostProcesses.system();
    private Path dir;
    private AcpBrainSession.Program agent;
    private Thread lead;

    @BeforeEach
    void startAgentSource() throws IOException {
        dir = Files.createTempDirectory("jawata-tool-call-end-");
        try (InputStream in = ToolCallEndTest.class.getResourceAsStream("/test-resources/acp/FakeAcpAgent.java.txt")) {
            assertNotNull(in, "the stand-in agent is not among the test resources");
            Files.write(dir.resolve("FakeAcpAgent.java"), in.readAllBytes());
        }
        Path java = Path.of(System.getProperty("java.home"), "bin", "java");
        agent = new AcpBrainSession.Program(List.of(java.toString(), dir.resolve("FakeAcpAgent.java").toString()), Map.of("FAKE_ACP_STATE", dir.toString()));
    }

    @AfterEach
    void releaseAndRemoveWhatWasCreated() throws IOException, InterruptedException {
        Files.deleteIfExists(dir.resolve("hold-update"));
        Files.deleteIfExists(dir.resolve("hold-answer"));
        if (lead != null) {
            lead.join(30_000);
        }
        if (dir != null) {
            try (var walk = Files.walk(dir)) {
                walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
            }
        }
        assertEquals(0, HireRegistry.shared().runningCount(), "a hire of this test is still registered as running after the test ended");
    }

    /** Starts a lead whose brain gets the prompt; its update and its answer are both held until the test lets them go. */
    private void aLeadRuns(String planId, String prompt) throws IOException {
        Files.writeString(dir.resolve("hold-update"), "held");
        Files.writeString(dir.resolve("hold-answer"), "held");
        lead = new Thread(() -> {
            try (HireRegistry.Registration ignored = HireRegistry.shared().begin("pm", "w3 " + planId, "", planId + "-key", Optional.empty())) {
                HireRegistry.shared().planOpened(planId);
                HireRegistry.Inbox inbox = HireRegistry.shared().inboxFor(planId);
                AcpBrainSession.runAsLead(host, agent, HireSite.in(dir), prompt, null, List.of(), Optional.empty(), HiredBrain.Ceilings.of(Duration.ofSeconds(60)),
                    text -> { }, null, update -> { }, inbox, planId, null, text -> Optional.empty(), null);
            } catch (Exception ended) {
                System.err.println("the stand-in lead ended with " + ended);
            }
        });
        lead.setDaemon(true);
        lead.start();
    }

    private static boolean eventually(long seconds, BooleanSupplier condition) throws InterruptedException {
        for (long waited = 0; waited < seconds * 20; waited++) {
            if (condition.getAsBoolean()) {
                return true;
            }
            Thread.sleep(50);
        }
        return condition.getAsBoolean();
    }

    private Map<String, Object> factsOf(String planId) {
        return HireRegistry.shared().factsOf(planId).orElse(Map.of());
    }

    /** The lead's call x1 is shown, then the brain's update is let go and has been sent. */
    private void callShownThenUpdateSent(String planId) throws IOException, InterruptedException {
        assertTrue(eventually(20, () -> factsOf(planId).containsKey("currentCall")), "CONTROL: the call was never shown before its update: " + factsOf(planId));
        assertTrue(String.valueOf(factsOf(planId).get("currentCall")).startsWith("run_tests"), "CONTROL: the call shown: " + factsOf(planId));
        Files.deleteIfExists(dir.resolve("hold-update"));
        assertTrue(eventually(20, () -> Files.exists(dir.resolve("update-sent.marker"))), "the stand-in did not send its update");
    }

    private void theCallEnds(String planId, String prompt, String how) throws IOException, InterruptedException {
        aLeadRuns(planId, prompt);
        callShownThenUpdateSent(planId);
        boolean gone = eventually(10, () -> !factsOf(planId).containsKey("currentCall") && !factsOf(planId).containsKey("currentCallSeconds"));
        assertTrue(gone, "THE CLAIM: a call the brain's stream closed as " + how + " is still shown: " + factsOf(planId));
    }

    private void theCallStaysShown(String planId, String prompt) throws IOException, InterruptedException {
        aLeadRuns(planId, prompt);
        callShownThenUpdateSent(planId);
        // the end is read as the update arrives; a call that is going to be closed is gone well within this time
        Thread.sleep(1_500);
        Map<String, Object> facts = factsOf(planId);
        assertTrue(String.valueOf(facts.get("currentCall")).startsWith("run_tests"), "the call is no longer shown: " + facts);
    }

    @Test
    @DisplayName("28hb-231 W3 (1): a lead whose brain's stream says its call completed shows no current call and no seconds while its turn still runs; the call was shown before")
    void aCompletedCallIsNotShownAfterItsEnd() throws Exception {
        theCallEnds("w3-completed", "ENDCALL:completed", "completed");
    }

    @Test
    @DisplayName("28hb-231 W3 (2): a lead whose brain's stream says its call failed shows no current call and no seconds while its turn still runs")
    void aFailedCallIsNotShownAfterItsEnd() throws Exception {
        theCallEnds("w3-failed", "ENDCALL:failed", "failed");
    }

    @Test
    @DisplayName("28hb-231 W3 (3): a call the stream only says is in progress stays shown")
    void anInProgressCallStaysShown() throws Exception {
        theCallStaysShown("w3-progress", "ENDCALL:in_progress");
    }

    @Test
    @DisplayName("28hb-231 W3 (4): an end that names a call nothing opened leaves the open call shown")
    void anEndOfAnotherCallLeavesTheOpenCallShown() throws Exception {
        theCallStaysShown("w3-otherid", "ENDCALL:otherid");
    }
}
