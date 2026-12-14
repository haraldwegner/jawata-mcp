package org.jawata.mcp.execution;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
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

import org.jawata.core.host.HostProcesses;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 28h-bugfixes Stage 2e, W7, row 28hb-260 (D13 item 3: for the programs other than Claude the cut of the instruction files is made
 * where the engine starts the hire). Copilot's program takes no session option for it and has a switch of its own start instead. A
 * switch an older version of a program does not know would stop every hire on it, so the engine asks the program for its help once and
 * starts a hire with the switch only where that help lists it. The principal's own session is never started with it. Run against the
 * stand-in agent, which answers {@code --help} with what the test gives it and says which arguments it was started with.
 */
class AHireIsStartedWithTheSwitchesItsProgramKnowsTest {

    private static final String SWITCH = "--no-custom-instructions";

    private static final String HELP_THAT_LISTS_IT = "      --no-color\n          Disable all color output\n      " + SWITCH
        + "\n          Disable loading of custom instructions from AGENTS.md and\n          related files";

    private final HostProcesses host = HostProcesses.system();
    private final HiredBrain.Ceilings ceilings = HiredBrain.Ceilings.of(Duration.ofSeconds(60));
    private Path dir;

    @BeforeEach
    void startAgentSource() throws IOException {
        dir = Files.createTempDirectory("jawata-hire-switches-");
        try (InputStream in = AHireIsStartedWithTheSwitchesItsProgramKnowsTest.class.getResourceAsStream("/test-resources/acp/FakeAcpAgent.java.txt")) {
            assertNotNull(in, "the stand-in agent is not among the test resources");
            Files.write(dir.resolve("FakeAcpAgent.java"), in.readAllBytes());
        }
    }

    @AfterEach
    void removeWhatWasCreated() throws IOException {
        if (dir != null) {
            try (var walk = Files.walk(dir)) {
                walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
            }
        }
    }

    /** The stand-in as the program of {@code brain}, whose help prints {@code help}. */
    private AcpBrainSession.Program standIn(String brain, String help) {
        Path java = Path.of(System.getProperty("java.home"), "bin", "java");
        return new AcpBrainSession.Program(List.of(java.toString(), dir.resolve("FakeAcpAgent.java").toString()),
            Map.of("FAKE_ACP_STATE", dir.toString(), "FAKE_ACP_HELP", help)).named(brain);
    }

    /** The arguments a hired worker's program was started with, as the stand-in says them. */
    private String workerStartedWith(AcpBrainSession.Program program) throws Exception {
        return AcpBrainSession.run(host, program, HireSite.in(dir), "WHICHARGS", null, List.of(), Optional.empty(), ceilings, null, null, update -> { },
            null, null, AcpBrainSession.OwnTools.KEPT).text();
    }

    @Test
    @DisplayName("a hire on Copilot, worker or lead, is started with Copilot's switch against instruction files where the program's help lists it; "
        + "the help is asked once; the principal's own session is started without it")
    void aHireIsStartedWithTheSwitchItsProgramsHelpLists() throws Exception {
        AcpBrainSession.Program copilot = standIn("copilot", HELP_THAT_LISTS_IT);

        String worker = workerStartedWith(copilot);
        assertEquals(SWITCH, worker, "THE CLAIM: a hired worker on Copilot was not started with the switch its program's help lists");
        assertTrue(Files.exists(dir.resolve("help-asked")), "the program was not asked for its help");

        // asked once for the engine's run: with the note of the first ask removed, a second hire does not write it again
        Files.delete(dir.resolve("help-asked"));
        String lead = AcpBrainSession.runAsLead(host, copilot, HireSite.in(dir), "WHICHARGS", null, List.of(), Optional.empty(), ceilings, null, null,
            update -> { }, HireRegistry.shared().inboxFor("w7-lead-" + System.nanoTime()), "w7-lead", null, text -> Optional.empty(), null).text();
        assertEquals(SWITCH, lead, "a hired lead on Copilot was not started with the switch");
        assertFalse(Files.exists(dir.resolve("help-asked")), "the program was asked for its help a second time");

        String principal;
        try (AcpBrainSession.Conversation chat = AcpBrainSession.Conversation.start(host, copilot, HireSite.in(dir), null, List.of(), Optional.empty(),
                ceilings, AcpBrainSession.OwnTools.KEPT)) {
            principal = chat.prompt("WHICHARGS", List.of(), ceilings, piece -> { }, null, null).text();
        }
        assertEquals("none", principal, "CONTROL: the principal's own session was started with a hire's switch");
    }

    @Test
    @DisplayName("a Copilot whose help does not list the switch, or lists only a longer one that begins like it, is started without it")
    void aProgramThatDoesNotKnowTheSwitchIsStartedWithoutIt() throws Exception {
        AcpBrainSession.Program older = standIn("copilot", "      --no-color\n          Disable all color output\n      " + SWITCH + "-file <path>\n          Another switch");

        assertEquals("none", workerStartedWith(older), "a hire was started with a switch its program's help does not list, which stops the start");
        assertTrue(Files.exists(dir.resolve("help-asked")), "the program was not asked for its help");
    }

    @Test
    @DisplayName("a program whose adapter names no switch for a hire is not asked for its help and is started as before")
    void aProgramWithNoSwitchForAHireIsNotAsked() throws Exception {
        AcpBrainSession.Program claude = standIn("claude-code", HELP_THAT_LISTS_IT);

        assertEquals("none", workerStartedWith(claude), "a program whose adapter names no switch was started with one");
        assertFalse(Files.exists(dir.resolve("help-asked")), "a program whose adapter names no switch was asked for its help");
    }
}
