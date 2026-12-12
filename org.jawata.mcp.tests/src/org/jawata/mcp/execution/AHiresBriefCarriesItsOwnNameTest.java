package org.jawata.mcp.execution;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.List;
import java.util.Optional;

import org.jawata.core.host.HostCommand;
import org.jawata.core.host.HostOS;
import org.jawata.core.host.HostProcessOutcome;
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
 * 28hb-236 (a), decision 14: the text a hired brain is asked starts with the sentence that names the hire the way the engine shows it,
 * "You are Diego 6." A hire was asked by name by its lead ("Diego 6: ...") and answered that it was not Diego 6, because the name was drawn
 * for the card and the team answer and never put in the brief.
 *
 * <p>Each test registers a hire on the test thread as the hire tool does, runs the real {@link HiredRun#issue} with a stand-in brain, and
 * reads the prompt from the command line that was started.</p>
 */
class AHiresBriefCarriesItsOwnNameTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static final String SEAT = "---\nname: pm\nbrain: claude-code\naccepts_uncontained_writes: true\nttl_secs: 30\n---\n\nYou are the pm seat.\n";

    private final HostProcesses host = HostProcesses.system();
    private Path dir;
    private H2ExperienceStore store;
    private LearnerEventStore events;
    private RuntimeArtifactStore artifacts;
    private PlanLedger plans;

    @BeforeEach
    void setUp() throws Exception {
        assumeTrue(!HostOS.current().isWindows(), "the brain fixture is a POSIX shell script");
        dir = Files.createTempDirectory("jawata-own-name-");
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
    }

    private HostCommand brain() throws Exception {
        Path file = Files.createTempFile(dir, "brain-", ".sh");
        Files.writeString(file, "#!/bin/sh\necho '{\"type\":\"result\",\"result\":\"done\"}'\n");
        Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rwxr-xr-x"));
        return HostCommand.of(file.toString());
    }

    /** A process boundary that remembers the command line it was asked to start and starts the stand-in instead. */
    private static final class RecordsTheArgv implements HostProcesses {

        private final HostProcesses real;
        private final HostCommand standIn;
        private List<String> asked = List.of();

        RecordsTheArgv(HostProcesses real, HostCommand standIn) {
            this.real = real;
            this.standIn = standIn;
        }

        /** The one argument of the command line that holds the brief, which is the prompt the brain was asked. */
        String promptAskedFor(String brief) {
            return asked.stream().filter(argument -> argument.contains(brief)).findFirst().orElse("(no argument held the brief: " + asked + ")");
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

    private static List<GatedStep> oneStep() throws Exception {
        return List.of(new GatedStep(0, "compile_workspace", JSON.readTree("{\"scope\":\"main\"}")));
    }

    private static GateOutcome passed(GatedStep step) {
        return new GateOutcome(step.tool(), step.gateArguments(), 0, true);
    }

    /** Runs one registered hire of the pm seat through the real hire path and answers what it was asked and the name it was shown under. */
    private String[] hire(String chat, String brief) throws Exception {
        HostCommand standIn = brain();
        RecordsTheArgv spy = new RecordsTheArgv(host, standIn);
        HiredRun run = new HiredRun(spy, artifacts, plans, events);
        try (HireRegistry.Registration registered = HireRegistry.shared().begin("pm", brief, "", chat, Optional.empty())) {
            HiredRun.Proposal proposal = run.issue(SeatHire.read(SEAT), new HireSite(standIn.workingDirectory(), standIn.environment(),
                standIn.cleanEnvironment()), brief, oneStep(), AHiresBriefCarriesItsOwnNameTest::passed, List.of());
            String card = HireRegistry.shared().nameOf("pm", brief).orElse("(no card)");
            String team = HireRegistry.shared().labelOf(proposal.plan().value());
            return new String[] {spy.promptAskedFor(brief), registered.name(), card, team};
        }
    }

    @Test
    @DisplayName("28hb-236 (a): the prompt begins 'You are <name>.' with the very name the card and the team answer show, and the seat's own stance follows as its own paragraph")
    void thePromptBeginsWithTheNameTheCardShows() throws Exception {
        String[] seen = hire("own-name-chat-one", "own-name brief one");
        String prompt = seen[0];

        assertAll(
            () -> assertFalse(seen[1].isEmpty(), "the hire was drawn no name"),
            () -> assertEquals(seen[1], seen[2], "the card shows another name than the hire was registered under"),
            () -> assertTrue(seen[3].startsWith(seen[1]), "the team answer shows another name: " + seen[3]),
            () -> assertTrue(prompt.startsWith("You are " + seen[1] + ".\n\nYou are the pm seat."),
                "the prompt did not begin with the hire's own name and then its stance: " + prompt));
    }

    @Test
    @DisplayName("28hb-236 (a): two hires of one seat are told two different names, each the one its own card shows")
    void twoHiresOfOneSeatAreToldTheirOwnNames() throws Exception {
        String[] first = hire("own-name-chat-two", "own-name brief two-a");
        String[] second = hire("own-name-chat-two", "own-name brief two-b");

        assertAll(
            () -> assertNotEquals(first[1], second[1], "two hires of one chat drew the same name"),
            () -> assertTrue(first[0].startsWith("You are " + first[1] + "."), "the first was told another name: " + first[0]),
            () -> assertTrue(second[0].startsWith("You are " + second[1] + "."), "the second was told another name: " + second[0]),
            () -> assertEquals(first[1], first[2], "the first card shows another name"),
            () -> assertEquals(second[1], second[2], "the second card shows another name"));
    }

    @Test
    @DisplayName("28hb-236 (a): a hire that drew no name (a hire outside any registration) is asked exactly what it was asked before, with no such sentence")
    void aHireWithNoNameIsAskedAsBefore() throws Exception {
        HostCommand standIn = brain();
        RecordsTheArgv spy = new RecordsTheArgv(host, standIn);
        HiredRun run = new HiredRun(spy, artifacts, plans, events);

        run.issue(SeatHire.read(SEAT), new HireSite(standIn.workingDirectory(), standIn.environment(), standIn.cleanEnvironment()),
            "own-name brief none", oneStep(), AHiresBriefCarriesItsOwnNameTest::passed, List.of());
        String prompt = spy.promptAskedFor("own-name brief none");

        assertTrue(prompt.startsWith("You are the pm seat."), "a hire with no name was given a sentence it was not given before: " + prompt);
    }
}
