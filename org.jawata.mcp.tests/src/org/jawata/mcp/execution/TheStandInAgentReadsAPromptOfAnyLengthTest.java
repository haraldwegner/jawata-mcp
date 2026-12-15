package org.jawata.mcp.execution;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.jawata.core.host.HostProcesses;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The stand-in agent of the tests ({@code FakeAcpAgent.java.txt}) must read a prompt of any length. On 2026-12-15 the release gate of
 * 4.6.41 went red in the chain harness: the stand-in that played the developer ended with a {@code StackOverflowError} inside
 * {@code java.util.regex} while it read its prompt, so the hire did not end clean and the correction that follows had no worker to continue.
 * It read the prompt's text with a pattern that recurses once per character; whether a brief of some thousand characters overflows the
 * stack depends on how much of the program is compiled yet, so the same test passed in every run before. A stand-in that dies on some
 * runs makes every test that uses it a test of the stand-in.
 */
class TheStandInAgentReadsAPromptOfAnyLengthTest {

    @Test
    void aPromptFarLongerThanABriefIsAnswered(@TempDir Path dir) throws IOException {
        try (InputStream in = TheStandInAgentReadsAPromptOfAnyLengthTest.class.getResourceAsStream("/test-resources/acp/FakeAcpAgent.java.txt")) {
            Files.write(dir.resolve("FakeAcpAgent.java"), in.readAllBytes());
        }
        AcpBrainSession.Program agent = new AcpBrainSession.Program(
            List.of(Path.of(System.getProperty("java.home"), "bin", "java").toString(), dir.resolve("FakeAcpAgent.java").toString()),
            Map.of("FAKE_ACP_STATE", dir.toString()));
        // about 350,000 characters, with the quotes and backslashes a brief carries: far past where the pattern overflowed
        String prompt = "Reply with the single word OK. " + "A brief names its files, \"quoted\" words and back\\slashes. ".repeat(6000);

        AcpBrainSession.Conversation session = AcpBrainSession.Conversation.start(HostProcesses.system(), agent, HireSite.in(dir), null, List.of(),
            Optional.empty(), HiredBrain.Ceilings.of(Duration.ofSeconds(90)), AcpBrainSession.OwnTools.WITHHELD);
        try {
            HiredBrain.Outcome outcome = session.prompt(prompt, List.of(), HiredBrain.Ceilings.of(Duration.ofSeconds(90)), text -> { }, update -> { },
                update -> { });
            String ended = outcome.stderrTail() == null ? "" : outcome.stderrTail().lines().findFirst().orElse("");

            assertAll(
                () -> assertFalse(session.endedUnanswered(), "the stand-in agent ended under a long prompt; it last wrote: " + ended),
                () -> assertEquals("OK", outcome.text() == null ? "" : outcome.text().strip(), "the long prompt was not answered; the stand-in last wrote: " + ended));
        } finally {
            session.close();
        }
    }
}
