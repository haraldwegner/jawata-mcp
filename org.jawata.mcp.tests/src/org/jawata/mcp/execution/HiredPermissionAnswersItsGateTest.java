package org.jawata.mcp.execution;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import org.jawata.core.host.HostCommand;
import org.jawata.core.host.HostOS;
import org.jawata.core.host.HostProcesses;
import org.jawata.mcp.knowledge.H2ExperienceStore;
import org.jawata.mcp.knowledge.LearnerEventStore;
import org.jawata.mcp.learn.GatedStep;
import org.jawata.mcp.learn.PlanLedger;
import org.jawata.mcp.runtime.RuntimeArtifactStore;
import org.jawata.mcp.step.GateOutcome;
import org.jawata.mcp.step.PlanId;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 28h-bugfixes 2b_r B2 (architect F1 and audit F2 and F7 of checkpoint C2b): the permission answer of a hired brain asks the same allowance as the tool
 * list and the call check, so the gate of the step the brain is working is allowed although its seat does not list it; and a brain started by its
 * dialect, whose seat lists no tool, is narrowed by the same rule as every other.
 */
class HiredPermissionAnswersItsGateTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private final HostProcesses host = HostProcesses.system();
    private Path dir;
    private AcpBrainSession.Program agent;

    @BeforeEach
    void startAgentSource() throws IOException {
        dir = Files.createTempDirectory("jawata-hired-gate-");
        try (InputStream in = HiredPermissionAnswersItsGateTest.class.getResourceAsStream("/test-resources/acp/FakeAcpAgent.java.txt")) {
            assertNotNull(in, "the stand-in agent is not among the test resources");
            Files.write(dir.resolve("FakeAcpAgent.java"), in.readAllBytes());
        }
        Path java = Path.of(System.getProperty("java.home"), "bin", "java");
        agent = new AcpBrainSession.Program(List.of(java.toString(), dir.resolve("FakeAcpAgent.java").toString()),
            Map.of("FAKE_ACP_STATE", dir.toString()));
    }

    @AfterEach
    void removeWhatWasCreated() throws IOException {
        if (dir != null) {
            try (var walk = Files.walk(dir)) {
                walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
            }
        }
    }

    @Test
    @DisplayName("(i) a hired brain's permission request for the tool that is its step's gate is allowed although its seat lists only another tool, and a tool that is neither is still rejected")
    void theGateOfTheStepIsAllowedAtThePermissionRequest() throws Exception {
        HiredBrain.Ceilings ceilings = HiredBrain.Ceilings.of(Duration.ofSeconds(60));
        PlanLedger plans = new PlanLedger();
        PlanId plan = plans.open(List.of(new GatedStep(0, "compile_workspace", JSON.createObjectNode())));
        plans.allowTools(plan, List.of("files"));
        // the permission answer asks the plan's allowance, built by the hire's run itself: the one answer to which tools this session may use
        java.util.function.Predicate<String> theAllowanceListsIt = HiredRun.answeredByTheAllowanceOf(plans, plan.value());

        HiredBrain.Outcome gate = AcpBrainSession.run(host, agent, HireSite.in(dir), "CALL:mcp__jawata__compile_workspace", null, theAllowanceListsIt,
            Optional.empty(), ceilings, null, null, update -> { }, null, null, AcpBrainSession.OwnTools.KEPT);
        HiredBrain.Outcome neither = AcpBrainSession.run(host, agent, HireSite.in(dir), "CALL:mcp__jawata__rename_symbol", null, theAllowanceListsIt,
            Optional.empty(), ceilings, null, null, update -> { }, null, null, AcpBrainSession.OwnTools.KEPT);

        assertEquals("permission:reject_once", neither.text(), "CONTROL: a tool that is neither the seat's nor the gate was allowed");
        assertEquals("permission:allow_once", gate.text(),
            "THE CLAIM: the gate of the step the brain is working was refused at the permission request, whatever the tool list and the call check say");
    }

    @Test
    @DisplayName("(iv) a plan opened for a dialect-started brain whose seat lists no tool has an allowance, which lists its gate and nothing else")
    void aDialectStartedBrainWithNoListedToolIsNarrowedToo() throws Exception {
        assumeTrue(!HostOS.current().isWindows(), "the brain fixture is a POSIX shell script");
        try (H2ExperienceStore store = H2ExperienceStore.openMemory()) {
            PlanLedger plans = new PlanLedger();
            Path script = Files.createTempFile(dir, "brain-", ".sh");
            Files.writeString(script, "#!/bin/sh\necho '{\"type\":\"result\",\"result\":\"done\"}'\n");
            Files.setPosixFilePermissions(script, PosixFilePermissions.fromString("rwxr-xr-x"));
            HostCommand standIn = HostCommand.of(script.toString());
            HiredRun run = new HiredRun(host, new RuntimeArtifactStore(dir.resolve("artifacts")), plans, new LearnerEventStore(store));
            // the stand-in script IS the brain: a seat on a real program's brain started that program from the machine's PATH, which passed
            // where cursor-agent is installed and failed the 4.6.35 release run, where it is not
            SeatHire seat = SeatHire.read("---\nname: pm\nbrain: script\nscript: " + script + "\naccepts_uncontained_writes: true\nttl_secs: 30\n---\n\nbody\n");
            assertTrue(seat.tools().isEmpty(), "the seat of this test lists a tool");
            AtomicReference<Optional<PlanLedger.ToolAllowance>> seen = new AtomicReference<>(Optional.empty());

            run.issue(seat, new HireSite(standIn.workingDirectory(), standIn.environment(), standIn.cleanEnvironment()), "Do it.",
                List.of(new GatedStep(0, "compile_workspace", JSON.createObjectNode())), step -> {
                    PlanId plan = plans.view().get(0).id();
                    seen.set(plans.allowance(plan.value()));
                    return new GateOutcome(step.tool(), step.gateArguments(), 0, true);
                }, List.of());

            assertTrue(seen.get().isPresent(), "THE CLAIM: no allowance was recorded for a plan whose seat lists no tool, so its session is not narrowed");
            assertTrue(seen.get().get().lists("compile_workspace"), "the allowance does not list the plan's gate");
            assertFalse(seen.get().get().lists("hire"), "CONTROL: the allowance lists a tool that is neither the seat's nor a gate");
        }
    }
}
