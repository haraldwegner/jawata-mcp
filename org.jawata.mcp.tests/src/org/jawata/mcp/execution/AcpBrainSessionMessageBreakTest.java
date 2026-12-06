package org.jawata.mcp.execution;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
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
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Sprint 28h, 2b-B row 3 (z210): a blank line goes between two separate messages of one hire, and nothing goes between the chunks of
 * one message. The stand-in agent ({@code FakeAcpAgent.java.txt}) speaks the protocol over stdio, one turn per test.
 */
class AcpBrainSessionMessageBreakTest {

    private final HostProcesses host = HostProcesses.system();
    private Path dir;
    private AcpBrainSession.Program agent;

    @BeforeEach
    void startAgentSource() throws IOException {
        dir = Files.createTempDirectory("jawata-acp-messages-");
        try (InputStream in = AcpBrainSessionMessageBreakTest.class.getResourceAsStream("/test-resources/acp/FakeAcpAgent.java.txt")) {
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

    /** One prompt to a fresh conversation with the brain's own tools withheld, the conversation closed after; answers the turn's text. */
    private String turn(String prompt) throws Exception {
        HiredBrain.Ceilings ceilings = HiredBrain.Ceilings.of(Duration.ofSeconds(60));
        try (AcpBrainSession.Conversation chat = AcpBrainSession.Conversation.start(host, agent, HireSite.in(dir), null, List.of(),
                Optional.empty(), ceilings, AcpBrainSession.OwnTools.WITHHELD)) {
            return chat.prompt(prompt, List.of(), ceilings, piece -> { }, null, null).text();
        }
    }

    @Test
    @DisplayName("z210: two messages of a hire separated by a tool call get one blank line between them")
    void twoMessagesSeparatedByAToolCallAreKeptApart() throws Exception {
        assertEquals("first message\n\nsecond message", turn("TWOMESSAGES"),
            "two separate messages of one hire were joined with no break between them");
    }

    @Test
    @DisplayName("z210: the chunks of one message are joined with nothing between them")
    void theChunksOfOneMessageAreJoinedWithNothingBetweenThem() throws Exception {
        assertEquals("STEP: I will look at the class\nlooking now\nSTEP: looked\nREPORT: nothing to change", turn("SAYSTEPS"),
            "the chunks of one message gained a break between them");
    }

    @Test
    @DisplayName("z210: one message whose first chunk is empty is unchanged, and an empty first chunk adds no leading break")
    void aTurnOfOneMessageIsUnchangedAndAnEmptyFirstChunkAddsNoBreak() throws Exception {
        assertEquals("only message", turn("EMPTYFIRST"), "an empty first chunk added a break or changed the message");
        String plain = turn("REMEMBER:bluebird");
        assertEquals("noted", plain, "CONTROL: a plain reply was changed");
        assertFalse(plain.startsWith("\n"), "a leading line break was added to a plain reply: " + plain);
    }
}
