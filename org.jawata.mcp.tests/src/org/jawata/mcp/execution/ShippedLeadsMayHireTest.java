package org.jawata.mcp.execution;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.jawata.mcp.knowledge.H2ExperienceStore;
import org.jawata.mcp.knowledge.LearnerEventStore;
import org.jawata.mcp.learn.GatedStep;
import org.jawata.mcp.learn.PlanLedger;
import org.jawata.mcp.learn.ServerChecks;
import org.jawata.mcp.learn.SessionLedger;
import org.jawata.mcp.models.CallerIdentity;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.mcp.step.PlanId;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Sprint 28h-bugfixes D1, step 1.6, the proof without a hire (Phase 1 hires nobody, his ruling): the chief engineer's and the test manager's
 * role texts as the release ships them, laid in a seats folder the way the studio writes it, are read through the engine's role door, and the
 * first call either makes, {@code hire}, passes the engine's choke. The four chief engineers of 2026-11-29 were refused exactly that call.
 * The live proof on his machine, a real pm's leads, is Stage 2a's step 0.
 */
class ShippedLeadsMayHireTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @TempDir
    Path folder;

    private H2ExperienceStore store;
    private PlanLedger plans;
    private ServerChecks checks;

    @BeforeEach
    void setUp() {
        store = H2ExperienceStore.openMemory();
        plans = new PlanLedger();
        checks = new ServerChecks(new LearnerEventStore(store), (summary, details) -> { }, org.jawata.mcp.fixtures.ShippedGates.registry(), plans);
    }

    @AfterEach
    void tearDown() throws Exception {
        store.close();
    }

    /** The release's text of a role, as the engine ships it sealed, written into the seats folder as the studio writes it. */
    private void releaseText(String role) throws IOException {
        SeatFiles.SeatFile shipped = SeatFiles.sealed(SeatFiles.class).seats().stream().filter(seat -> seat.name().equals(role)).findFirst()
            .orElseThrow(() -> new AssertionError("the engine ships no " + role));
        Files.writeString(folder.resolve(role + ".md"), shipped.text());
    }

    /** What the engine does with a hire of {@code role}: its role file through the door, its tools at the choke, its first {@code hire} call. */
    private ToolResponse firstHireCallOf(String role) throws IOException {
        Path file = SeatSettingsService.roleFile(folder, role);
        SeatHire seat = SeatHire.read(SeatSettingsService.roleTextLaid(file));
        PlanId plan = plans.open(List.of(new GatedStep(0, "compile_workspace", JSON.createObjectNode())));
        plans.allowTools(plan, HiredRun.listForTheChoke(seat.tools()));
        plans.readFrom(plan, SeatSettingsService.roleTextOf(file));
        return checks.acceptance(CallerIdentity.supplied(plan.value()), "hire", JSON.createObjectNode(), new SessionLedger());
    }

    @Test
    void theReleasesChiefEngineerAndTestManagerMayMakeTheirFirstHire() throws IOException {
        releaseText("chief-engineer");
        releaseText("test-manager");

        ToolResponse chiefEngineer = firstHireCallOf("chief-engineer");
        ToolResponse testManager = firstHireCallOf("test-manager");

        assertAll(
            () -> assertEquals(folder.resolve("chief-engineer.md"), SeatSettingsService.roleFile(folder, "chief-engineer"), "read from the release's text"),
            () -> assertNull(chiefEngineer, "the chief engineer's first hire call was refused: " + (chiefEngineer == null ? "" : chiefEngineer.getError())),
            () -> assertNull(testManager, "the test manager's first hire call was refused: " + (testManager == null ? "" : testManager.getError())));
    }

    /** The control: an own text from before {@code hire}, which the role door takes first, is refused the call, and says so. */
    @Test
    void anOwnTextFromBeforeHireIsRefusedAndTheRefusalNamesIt() throws IOException {
        releaseText("chief-engineer");
        String release = Files.readString(folder.resolve("chief-engineer.md"));
        String older = release.lines().map(line -> line.startsWith("tools:") ? "tools: [lookup, files]" : line)
            .collect(java.util.stream.Collectors.joining("\n", "", "\n"));
        Files.writeString(Files.createDirectories(folder.resolve(SeatFiles.OWN_FOLDER)).resolve("chief-engineer.md"), older);

        ToolResponse refused = firstHireCallOf("chief-engineer");

        assertNotNull(refused, "an own text without hire was let through the choke");
        assertTrue(refused.getError().getMessage().contains("your own text") && refused.getError().getMessage().contains("the release's text lists hire"),
            refused.getError().getMessage());
    }
}
