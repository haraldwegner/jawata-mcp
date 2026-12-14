package org.jawata.mcp.agent;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;

import org.jawata.mcp.protocol.JsonRpcMessage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/** 28h-bugfixes Phase 2a_2 P1: each of main's turns keeps the program that answered it and that program's session id, one id per program. */
class MainSessionsTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @AfterEach
    void dropTheFiles() {
        MainSessions.uninstall();
    }

    @Test
    @DisplayName("2a_2 P1: a kept turn reads back its program and session; a turn never kept reads as not known; after Claude, another program and "
        + "Claude again, the Claude session is still held, and a new engine reads it from the file")
    void eachTurnKeepsItsProgramAndOneSessionPerProgram(@TempDir Path folder) {
        MainSessions sessions = MainSessions.install(folder);
        sessions.answered("conv-1", "t1", "claude-code", "claude-sid");
        sessions.answered("conv-1", "t2", "cursor", "cursor-sid");
        sessions.answered("conv-1", "t3", "claude-code", "claude-sid");
        sessions.answered("conv-1", "t4", "claude-code", "");

        MainSessions afterARestart = MainSessions.install(folder);
        assertAll(
            () -> assertEquals(List.of(new MainSessions.Answered("claude-code", "claude-sid"), new MainSessions.Answered("cursor", "cursor-sid"),
                new MainSessions.Answered("claude-code", "claude-sid")), afterARestart.turns("conv-1"),
                "the three kept turns in order, and the turn without a session (t4) not kept, never a guess"),
            () -> assertEquals(Optional.of("claude-sid"), afterARestart.sessionOf("conv-1", "claude-code"), "the Claude session is held after the detour"),
            () -> assertEquals(Optional.of("cursor-sid"), afterARestart.sessionOf("conv-1", "cursor")),
            () -> assertEquals(Optional.empty(), afterARestart.sessionOf("conv-1", "gemini"), "a program that never answered has no session"),
            () -> assertEquals(Optional.empty(), afterARestart.sessionOf("conv-2", "claude-code"), "another conversation shares nothing"));
    }

    @Test
    @DisplayName("28hb-254: the model a program's session of a conversation was last on is kept per program and read by a new engine; a turn that "
        + "names no model leaves the one kept, and a conversation kept before models were kept reads as none")
    void theModelAProgramWasLastOnIsKept(@TempDir Path folder) {
        MainSessions sessions = MainSessions.install(folder);
        sessions.answered("conv-1", "t1", "claude-code", "claude-sid");
        sessions.ranOn("conv-1", "claude-code", "sonnet");
        sessions.ranOn("conv-1", "claude-code", "haiku");
        sessions.ranOn("conv-1", "claude-code", "");
        sessions.ranOn("conv-1", "cursor", "grok");
        sessions.answered("conv-old", "t1", "claude-code", "claude-sid-old");

        MainSessions afterARestart = MainSessions.install(folder);
        assertAll(
            () -> assertEquals(Optional.of("haiku"), afterARestart.modelOf("conv-1", "claude-code"), "the last model named, not an earlier one and not the blank"),
            () -> assertEquals(Optional.of("grok"), afterARestart.modelOf("conv-1", "cursor"), "each program has its own"),
            () -> assertEquals(Optional.of("claude-sid"), afterARestart.sessionOf("conv-1", "claude-code"), "keeping the model left the session as it was"),
            () -> assertEquals(Optional.empty(), afterARestart.modelOf("conv-old", "claude-code"), "a conversation with no model kept names none"),
            () -> assertEquals(Optional.empty(), afterARestart.modelOf("conv-none", "claude-code"), "a conversation never kept names none"));
    }

    @Test
    @DisplayName("2a_2 P1: a conversation id that is no plain name is kept inside the folder")
    void anIdNeverReachesOutsideTheFolder(@TempDir Path folder) throws Exception {
        MainSessions.install(folder.resolve("kept")).answered("../../outside", "t1", "claude-code", "sid");
        try (var walk = java.nio.file.Files.walk(folder)) {
            assertTrue(walk.filter(java.nio.file.Files::isRegularFile).allMatch(file -> file.startsWith(folder.resolve("kept"))),
                "a file was written outside the folder");
        }
    }

    @Test
    @DisplayName("2a_2 P1: a principal turn through the agent keeps which program answered it and that program's session id")
    void aPrincipalTurnKeepsItsProgram(@TempDir Path folder) {
        MainSessions sessions = MainSessions.install(folder);
        List<JsonNode> said = new ArrayList<>();
        AgentBrain onClaude = new AgentBrain() {
            @Override
            public void answer(String prompt, Consumer<String> chunks) {
                chunks.accept("noted");
            }

            @Override
            public Optional<String> currentBrain() {
                return Optional.of("claude-code");
            }

            @Override
            public Optional<String> programSession() {
                return Optional.of("claude-sid-7");
            }
        };
        AcpServer server = new AcpServer(onClaude, List::of, message -> said.add(JSON.valueToTree(message)), TurnBoundary.open(), AgentRecorder.off(), null);
        try {
            server.receive(JsonRpcMessage.request(1, "session/new", JSON.createObjectNode().put("cwd", folder.toString())));
            String conversation = said.stream().filter(m -> m.path("id").asInt() == 1).findFirst().orElseThrow().path("result").path("sessionId").asText();
            ObjectNode prompt = JSON.createObjectNode().put("sessionId", conversation);
            prompt.putArray("prompt").addObject().put("type", "text").put("text", "remember bluebird");
            server.receive(JsonRpcMessage.request(2, "session/prompt", prompt));

            assertAll(
                () -> assertEquals(Optional.of("claude-sid-7"), sessions.sessionOf(conversation, "claude-code"), "THE CLAIM: the turn's program session was not kept"),
                () -> assertEquals(List.of(new MainSessions.Answered("claude-code", "claude-sid-7")), sessions.turns(conversation)));
        } finally {
            server.closed();
        }
    }
}
