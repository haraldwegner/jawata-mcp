package org.jawata.mcp.execution;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.util.List;
import java.util.Optional;

import org.jawata.core.host.HostCommand;
import org.jawata.core.host.HostOS;
import org.jawata.core.host.HostProcesses;
import org.jawata.mcp.knowledge.H2ExperienceStore;
import org.jawata.mcp.knowledge.LearnerEventStore;
import org.jawata.mcp.learn.ApprovedPlan;
import org.jawata.mcp.learn.GatedStep;
import org.jawata.mcp.learn.PlannedStep;
import org.jawata.mcp.learn.ProjectRecord;
import org.jawata.mcp.learn.ProjectSnapshot;
import org.jawata.mcp.runtime.RuntimeArtifactStore;
import org.jawata.mcp.step.GateOutcome;
import org.jawata.mcp.step.PlanId;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 28i R1.3 S2 clause (c) (D4): a hire's plan hangs under the sprint and the stage of the plan its lead entered with plan_steps, when that is one
 * pair and no other; with none or with two or more pairs it is opened as before and hangs under no stage. A hire has no argument that names its
 * own stage, so the lead's is the only one there is.
 */
class HiredRunPlanTakesLeadsStageTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String LEAD = "lead-caller-1";

    @TempDir
    Path planFolder;

    private final HostProcesses host = HostProcesses.system();
    private Path dir;
    private H2ExperienceStore store;
    private LearnerEventStore events;
    private RuntimeArtifactStore artifacts;
    private ProjectRecord record;

    @BeforeEach
    void setUp() throws Exception {
        assumeTrue(!HostOS.current().isWindows(), "the brain fixture is a POSIX shell script");
        dir = Files.createTempDirectory("jawata-hired-run-stage-");
        store = H2ExperienceStore.openMemory();
        events = new LearnerEventStore(store);
        artifacts = new RuntimeArtifactStore(dir.resolve("artifacts"));
        record = ProjectRecord.inMemory();
        ProjectRecord.Sprint sprint = record.addSprint("S");
        sprint.addStage("X", "", "first", "from the plan", "", false, "");
        sprint.addStage("Y", "", "second", "from the plan", "", false, "");
        ApprovedPlan.heldBy(sprint, planFolder);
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

    private static JsonNode json(String text) {
        try {
            return JSON.readTree(text);
        } catch (Exception e) {
            throw new IllegalStateException("fixture json is not json: " + text, e);
        }
    }

    /** A plan the lead entered under the given stage of sprint S, owned by the lead's caller id. */
    private PlanId leadPlan(String name, String stage) {
        PlanId plan = record.ledger().openSprint(name, "", List.of(new PlannedStep("check", "compile_workspace", json("{}"), null, false, false)));
        record.ledger().ownedBy(plan, LEAD);
        assertTrue(record.attach(plan, "S", stage), "the lead's plan " + name + " hangs under stage " + stage);
        return plan;
    }

    private static List<GatedStep> twoSteps() {
        return List.of(
            new GatedStep(0, "compile_workspace", json("{\"scope\":\"main\"}")),
            new GatedStep(1, "run_tests", json("{}")));
    }

    private static GateOutcome passed(GatedStep step) {
        return new GateOutcome(step.tool(), step.gateArguments(), 0, true);
    }

    private HostCommand standIn() throws Exception {
        Path file = Files.createTempFile(dir, "brain-", ".sh");
        Files.writeString(file, "#!/bin/sh\necho done\n");
        Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rwxr-xr-x"));
        return HostCommand.of(file.toString());
    }

    private HiredRun.Proposal hire(HiredRun run) throws Exception {
        HostCommand command = standIn();
        HireSite site = new HireSite(command.workingDirectory(), command.environment(), command.cleanEnvironment());
        return run.issue(new ScriptDialect(command.executable(), List.of()), site, "Do it.", HiredBrain.Ceilings.of(Duration.ofSeconds(20)), twoSteps(),
            HiredRunPlanTakesLeadsStageTest::passed);
    }

    /**
     * A hire of a seat, the form HireTool issues: the seat's brain is a vendor CLI, so the process boundary starts a stand-in script instead of it.
     * Its plan is opened by the seat form's own path, which is not the one the dialect form above takes.
     */
    private HiredRun.Proposal hireBySeat() throws Exception {
        HostCommand command = standIn();
        HostProcesses redirected = new HostProcesses() {
            @Override
            public Process start(HostCommand asked) throws java.io.IOException {
                return host.start(command);
            }

            @Override
            public org.jawata.core.host.HostProcessOutcome run(HostCommand asked) throws InterruptedException {
                return host.run(asked);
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
        SeatHire seat = SeatHire.read("---\nname: cataloguer\nbrain: claude-code\ntools: [inspect]\nttl_secs: 30\n---\n\nYou are the cataloguer seat.\n");
        HiredRun run = new HiredRun(redirected, artifacts, record.ledger(), events).ownedBy(Optional.of(LEAD)).attachingUnder(record);
        return run.issue(seat, new HireSite(command.workingDirectory(), command.environment(), command.cleanEnvironment()), "Do it.", twoSteps(),
            HiredRunPlanTakesLeadsStageTest::passed, List.of());
    }

    private HiredRun runOfTheLead() {
        return new HiredRun(host, artifacts, record.ledger(), events).ownedBy(Optional.of(LEAD)).attachingUnder(record);
    }

    private JsonNode barOfStageX() {
        for (JsonNode sprint : ProjectSnapshot.of(record).get("sprints")) {
            if ("S".equals(sprint.get("name").asText())) {
                return sprint.get("stages").get(0).get("bar");
            }
        }
        throw new AssertionError("sprint S is not in the snapshot");
    }

    @Test
    @DisplayName("a lead that entered one plan under sprint S and stage X issues a hire: the hire's plan hangs under S and X")
    void theHiresPlanHangsUnderTheLeadsStage() throws Exception {
        leadPlan("lead plan", "X");

        PlanId hired = hire(runOfTheLead()).plan();
        PlanId bySeat = hireBySeat().plan();

        assertEquals(Optional.of(new ProjectRecord.Attachment("S", "X")), record.attachmentOf(hired), "a hire by the brain dialect");
        assertEquals(Optional.of(new ProjectRecord.Attachment("S", "X")), record.attachmentOf(bySeat), "a hire by the seat form");
    }

    @Test
    @DisplayName("the hire's plan has marks, is among the plans under S and X, and its two passed steps count in the stage's bar")
    void theHiresStepsCountInTheStageProgress() throws Exception {
        PlanId lead = leadPlan("lead plan", "X");

        PlanId hired = hire(runOfTheLead()).plan();

        assertTrue(record.ledger().marks(hired).isPresent(), "the hire's plan has marks");
        assertEquals(List.of(lead, hired), record.plansUnder("S", "X"));
        JsonNode bar = barOfStageX();
        assertEquals(2, bar.get("passed").asInt(), bar.toString());
        assertEquals(3, bar.get("entered").asInt(), bar.toString());
    }

    @Test
    @DisplayName("a lead with plans under two different stages issues a hire: the hire's plan hangs under none")
    void twoStagesOfTheLeadAttachNothing() throws Exception {
        leadPlan("lead plan one", "X");
        leadPlan("lead plan two", "Y");

        PlanId hired = hire(runOfTheLead()).plan();

        assertEquals(Optional.empty(), record.attachmentOf(hired));
    }

    @Test
    @DisplayName("a lead that entered no plan issues a hire: the hire's plan hangs under none and is not among the record's sprint plans")
    void aLeadWithNoPlanAttachesNothing() throws Exception {
        PlanId hired = hire(runOfTheLead()).plan();

        assertEquals(Optional.empty(), record.attachmentOf(hired));
        assertEquals(List.of(), record.notAttached());
    }

    @Test
    @DisplayName("a lead with two plans under the same stage counts as one pair: the hire's plan hangs under it")
    void twoPlansUnderOneStageAreOnePair() throws Exception {
        leadPlan("lead plan one", "X");
        leadPlan("lead plan two", "X");

        PlanId hired = hire(runOfTheLead()).plan();

        assertEquals(Optional.of(new ProjectRecord.Attachment("S", "X")), record.attachmentOf(hired));
    }

    @Test
    @DisplayName("two hires of the same lead get two plans of different names")
    void twoHiresOfOneLeadHaveDifferentPlanNames() throws Exception {
        leadPlan("lead plan", "X");

        PlanId first = hire(runOfTheLead()).plan();
        PlanId second = hire(runOfTheLead()).plan();

        assertNotEquals(first, second);
        assertNotEquals(record.ledger().marks(first).orElseThrow().name(), record.ledger().marks(second).orElseThrow().name());
    }

    @Test
    @DisplayName("a run on which attachingUnder was never called leaves the hire's plan unattached, as before")
    void aRunWithNoRecordAttachesNothing() throws Exception {
        leadPlan("lead plan", "X");

        PlanId hired = hire(new HiredRun(host, artifacts, record.ledger(), events).ownedBy(Optional.of(LEAD))).plan();

        assertEquals(Optional.empty(), record.attachmentOf(hired));
    }
}
