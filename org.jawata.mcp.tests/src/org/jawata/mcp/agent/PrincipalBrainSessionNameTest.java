package org.jawata.mcp.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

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
 * 28hb-228: the principal's brain answers the name its program gave the conversation itself. The program is the stand-in agent started as
 * Claude Code's, which sends a {@code session_info_update} with a title when it is prompted {@code SESSIONNAME:<title>}.
 */
class PrincipalBrainSessionNameTest {

    private Path dir;
    private Path agentSource;

    @BeforeEach
    void putTheStandInAgentOnDisk() throws IOException {
        dir = Files.createTempDirectory("jawata-session-name-");
        try (InputStream in = PrincipalBrainSessionNameTest.class.getResourceAsStream("/test-resources/acp/FakeAcpAgent.java.txt")) {
            assertNotNull(in, "the stand-in agent is not among the test resources");
            agentSource = dir.resolve("FakeAcpAgent.java");
            Files.write(agentSource, in.readAllBytes());
        }
    }

    @AfterEach
    void removeWhatWasCreated() throws IOException {
        try (var walk = Files.walk(dir)) {
            walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
        }
    }

    private PrincipalBrain brainOf(String program) {
        AcpBrainSession.Program started = new AcpBrainSession.Program(
            List.of(Path.of(System.getProperty("java.home"), "bin", "java").toString(), agentSource.toString()), Map.of("FAKE_ACP_STATE", dir.toString()))
            .named(program);
        return new PrincipalBrain(HostProcesses.system(), Optional.of(started), HireSite.in(dir), null, List.of("inspect"),
            new Hirer(SeatTree.standard(), Map.of(), java.util.Set.of()), HiredBrain.Ceilings.of(Duration.ofSeconds(60)));
    }

    @Test
    @DisplayName("the principal's brain answers the latest name its program gave the conversation, none before it has one, and none for a program that sends none")
    void theBrainAnswersTheNameItsProgramGave() {
        PrincipalBrain claude = brainOf("claude-code");
        try {
            assertEquals(Optional.empty(), claude.sessionName(), "a brain that has opened no conversation has no name");
            claude.answer("SESSIONNAME:Analyze latency", piece -> { });
            assertEquals(Optional.of("Analyze latency"), claude.sessionName());
            claude.answer("SESSIONNAME:Plan the release", piece -> { });
            assertEquals(Optional.of("Plan the release"), claude.sessionName());
        } finally {
            claude.close();
        }
        PrincipalBrain cursor = brainOf("cursor");
        try {
            cursor.answer("SESSIONNAME:Analyze latency", piece -> { });
            assertEquals(Optional.empty(), cursor.sessionName(), "CONTROL: a program whose adapter reads no name was given one");
        } finally {
            cursor.close();
        }
    }
}
