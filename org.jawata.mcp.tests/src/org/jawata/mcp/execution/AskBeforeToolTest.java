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
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;

import org.jawata.core.host.HostProcesses;
import org.jawata.mcp.access.AccessPolicy;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * 28h-bugfixes, 2d fix round, FX-E4: a program with no jawata hook guard is asked before the resident's shell runs a command, unless the
 * access policy file says {@code "shellWithoutHooks": "allow"}. "Ask" only turns an allow into a question: a request already rejected is
 * never put to the person. The session is run against the stand-in agent of {@link AcpBrainSessionTest}; the asker is a recording stand-in.
 */
class AskBeforeToolTest {

    private final HostProcesses host = HostProcesses.system();
    private Path dir;
    private AcpBrainSession.Program agent;
    private Supplier<Optional<Path>> policyBefore;

    /** The tool calls the installed asker was asked about, in order. */
    private final List<JsonNode> asked = new ArrayList<>();

    @BeforeEach
    void startAgentSource() throws IOException {
        dir = Files.createTempDirectory("jawata-ask-before-tool-");
        try (InputStream in = AskBeforeToolTest.class.getResourceAsStream("/test-resources/acp/FakeAcpAgent.java.txt")) {
            assertNotNull(in, "the stand-in agent is not among the test resources");
            Files.write(dir.resolve("FakeAcpAgent.java"), in.readAllBytes());
        }
        Path java = Path.of(System.getProperty("java.home"), "bin", "java");
        agent = new AcpBrainSession.Program(List.of(java.toString(), dir.resolve("FakeAcpAgent.java").toString()),
            Map.of("FAKE_ACP_STATE", dir.toString()));
        policyBefore = AcpBrainSession.policyFile;
    }

    @AfterEach
    void putBackWhatWasChanged() throws IOException {
        AcpBrainSession.askThePersonWith(null);
        AcpBrainSession.policyFile = policyBefore;
        if (dir != null) {
            try (var walk = Files.walk(dir)) {
                walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
            }
        }
    }

    /** Points the session at a policy file holding exactly this text. */
    private void policyIs(String text) throws IOException {
        Path file = dir.resolve("access-policy.json");
        Files.writeString(file, text);
        AcpBrainSession.policyFile = () -> Optional.of(file);
    }

    /** Installs an asker that records each call it is asked about and answers as given. */
    private void personAnswers(Optional<Boolean> answer) {
        AcpBrainSession.askThePersonWith(toolCall -> {
            asked.add(toolCall);
            return answer;
        });
    }

    /** What the brain was answered when it asked to run one tool, titled as given, under a seat that lists the given tools. */
    private String answerTo(String program, String title, List<String> listed) throws Exception {
        agent = agent.named(program);
        return AcpBrainSession.run(host, agent, HireSite.in(dir), "CALL:" + title, null, listed, Optional.empty(),
            HiredBrain.Ceilings.of(Duration.ofSeconds(60)), null, null, update -> { }, null, null, AcpBrainSession.OwnTools.KEPT).text();
    }

    private static final String CURSOR_SHELL = "jawata-shell: shell";
    private static final String AGY_SHELL = "Run mcp_jawata_shell";

    // ---- instruction 2: the policy key ----

    @Test
    @DisplayName("FX-E4: the policy key shellWithoutHooks holding \"ask\" asks")
    void theKeyAskAsks() throws Exception {
        policyIs("{\"shellWithoutHooks\":\"ask\"}");
        assertTrue(AccessPolicy.asksBeforeShell(dir.resolve("access-policy.json")));
    }

    @Test
    @DisplayName("FX-E4: the policy key shellWithoutHooks holding \"allow\" does not ask")
    void theKeyAllowDoesNotAsk() throws Exception {
        policyIs("{\"shellWithoutHooks\":\"allow\"}");
        assertFalse(AccessPolicy.asksBeforeShell(dir.resolve("access-policy.json")));
    }

    @Test
    @DisplayName("FX-E4: a policy file without the key asks")
    void anAbsentKeyAsks() throws Exception {
        policyIs("{\"allow\":[],\"deny\":[]}");
        assertTrue(AccessPolicy.asksBeforeShell(dir.resolve("access-policy.json")));
    }

    @Test
    @DisplayName("FX-E4: a policy file that is missing, is not JSON or is not an object asks")
    void aMissingOrBrokenFileAsks() throws Exception {
        assertTrue(AccessPolicy.asksBeforeShell(dir.resolve("there-is-none.json")), "a missing file");
        policyIs("this is not json {");
        assertTrue(AccessPolicy.asksBeforeShell(dir.resolve("access-policy.json")), "a file that is not JSON");
        policyIs("[\"allow\"]");
        assertTrue(AccessPolicy.asksBeforeShell(dir.resolve("access-policy.json")), "a JSON value that is not an object");
        assertTrue(AccessPolicy.asksBeforeShell(dir), "a folder, which cannot be read as a file");
    }

    @Test
    @DisplayName("FX-E4: the key holding \"deny\", another text or a value that is not text asks")
    void anyOtherValueAsks() throws Exception {
        for (String value : List.of("\"deny\"", "\"ALLOW\"", "\"\"", "true", "5", "null", "[\"allow\"]", "{\"allow\":true}")) {
            policyIs("{\"shellWithoutHooks\":" + value + "}");
            assertTrue(AccessPolicy.asksBeforeShell(dir.resolve("access-policy.json")), "the value " + value);
        }
    }

    // ---- instruction 3: the rule in the session ----

    @Test
    @DisplayName("FX-E4 (a): key \"ask\", a program without the hook guard: the person is asked once about the call, and the brain gets what the person answers")
    void aShellCallOfAProgramWithoutTheGuardIsPutToThePerson() throws Exception {
        policyIs("{\"shellWithoutHooks\":\"ask\"}");
        personAnswers(Optional.of(true));
        assertEquals("permission:allow_once", answerTo("cursor", CURSOR_SHELL, List.of("shell")), "the person said yes");
        assertEquals(1, asked.size(), "the person was asked once");
        assertEquals(CURSOR_SHELL, asked.get(0).path("title").asText(), "the asker was given the toolCall of the request");

        asked.clear();
        personAnswers(Optional.of(false));
        assertEquals("permission:reject_once", answerTo("cursor", CURSOR_SHELL, List.of("shell")), "the person said no");
        assertEquals(1, asked.size());
    }

    @Test
    @DisplayName("FX-E4 (b): key \"allow\": the person is never asked and the brain is allowed")
    void theKeyAllowForwardsNothing() throws Exception {
        policyIs("{\"shellWithoutHooks\":\"allow\"}");
        personAnswers(Optional.of(false));
        assertEquals("permission:allow_once", answerTo("cursor", CURSOR_SHELL, List.of("shell")));
        assertEquals(0, asked.size(), "the person was asked although the policy allows");
    }

    @Test
    @DisplayName("FX-E4 (c): key absent: asked exactly as with \"ask\"")
    void anAbsentKeyIsAskedLikeAsk() throws Exception {
        policyIs("{\"allow\":[],\"deny\":[]}");
        personAnswers(Optional.of(true));
        assertEquals("permission:allow_once", answerTo("cursor", CURSOR_SHELL, List.of("shell")));
        assertEquals(1, asked.size(), "an absent key was not asked about");

        asked.clear();
        personAnswers(Optional.of(false));
        assertEquals("permission:reject_once", answerTo("cursor", CURSOR_SHELL, List.of("shell")));
        assertEquals(1, asked.size());
    }

    @Test
    @DisplayName("FX-E4 (c2): no policy file known: asked exactly as with \"ask\"")
    void noKnownPolicyFileIsAskedLikeAsk() throws Exception {
        AcpBrainSession.policyFile = Optional::empty;
        personAnswers(Optional.of(true));
        assertEquals("permission:allow_once", answerTo("cursor", CURSOR_SHELL, List.of("shell")));
        assertEquals(1, asked.size(), "no known file was not asked about");
    }

    @Test
    @DisplayName("FX-E4 (d): a program that carries the hook guard is not asked, whatever the key says")
    void aProgramWithTheGuardIsNotAsked() throws Exception {
        policyIs("{\"shellWithoutHooks\":\"ask\"}");
        personAnswers(Optional.of(false));
        assertEquals("permission:allow_once", answerTo("antigravity", AGY_SHELL, List.of("shell")));
        assertEquals(0, asked.size(), "a guarded program was asked about");
    }

    @Test
    @DisplayName("FX-E4 (e): key \"ask\" and no asker installed: the call is refused")
    void withNoAskerTheCallIsRefused() throws Exception {
        policyIs("{\"shellWithoutHooks\":\"ask\"}");
        assertEquals("permission:reject_once", answerTo("cursor", CURSOR_SHELL, List.of("shell")));
    }

    @Test
    @DisplayName("FX-E4 (e2): key \"ask\" and the asker answers nothing: the call is refused")
    void anAskerThatAnswersNothingRefuses() throws Exception {
        policyIs("{\"shellWithoutHooks\":\"ask\"}");
        personAnswers(Optional.empty());
        assertEquals("permission:reject_once", answerTo("cursor", CURSOR_SHELL, List.of("shell")));
        assertEquals(1, asked.size());
    }

    @Test
    @DisplayName("FX-E4 (f): key \"ask\", a tool the seat does not list: refused and never put to the person")
    void aRefusedCallIsNeverPutToThePerson() throws Exception {
        policyIs("{\"shellWithoutHooks\":\"ask\"}");
        personAnswers(Optional.of(true));
        assertEquals("permission:reject_once", answerTo("cursor", CURSOR_SHELL, List.of("inspect")), "an unlisted shell");
        assertEquals(0, asked.size(), "a refused request was put to the person, who could have overridden the seat's list");
    }

    @Test
    @DisplayName("FX-E4 (g): key \"ask\", a listed tool of the resident that is not the shell: allowed and never asked")
    void aToolThatIsNotTheShellIsNotAsked() throws Exception {
        policyIs("{\"shellWithoutHooks\":\"ask\"}");
        personAnswers(Optional.of(false));
        assertEquals("permission:allow_once", answerTo("cursor", "jawata-inspect: inspect", List.of("inspect", "shell")));
        assertEquals(0, asked.size(), "a tool that is not the shell was asked about");
    }

    // ---- the scope hole: a Claude-form title in a program that does not read it as the resident's tool ----

    private static final String CLAUDE_FORM_SHELL = "mcp__jawata__shell";

    /** The program's answer to the Claude-form shell title under the key "ask": the person is asked once, and the brain gets what the person says. */
    private void aClaudeFormShellIsPutToThePerson(String program) throws Exception {
        policyIs("{\"shellWithoutHooks\":\"ask\"}");
        personAnswers(Optional.of(true));
        assertEquals("permission:allow_once", answerTo(program, CLAUDE_FORM_SHELL, List.of("shell")), "the person said yes");
        assertEquals(1, asked.size(), "the person was asked once");
        assertEquals(CLAUDE_FORM_SHELL, asked.get(0).path("title").asText(), "the asker was given the toolCall of the request");

        asked.clear();
        personAnswers(Optional.of(false));
        assertEquals("permission:reject_once", answerTo(program, CLAUDE_FORM_SHELL, List.of("shell")), "the person said no");
        assertEquals(1, asked.size());
    }

    @Test
    @DisplayName("FX-E4 (a1): codex, key \"ask\", the title mcp__jawata__shell, the seat lists shell: the person is asked once and the brain gets the answer")
    void aClaudeFormShellOnCodexIsPutToThePerson() throws Exception {
        aClaudeFormShellIsPutToThePerson("codex");
    }

    @Test
    @DisplayName("FX-E4 (a2): copilot, key \"ask\", the title mcp__jawata__shell, the seat lists shell: the person is asked once and the brain gets the answer")
    void aClaudeFormShellOnCopilotIsPutToThePerson() throws Exception {
        aClaudeFormShellIsPutToThePerson("copilot");
    }

    @Test
    @DisplayName("FX-E4 (a3): codex, key \"allow\", the title mcp__jawata__shell: the person is never asked and the brain is allowed")
    void aClaudeFormShellOnCodexWithTheKeyAllowIsNotAsked() throws Exception {
        policyIs("{\"shellWithoutHooks\":\"allow\"}");
        personAnswers(Optional.of(false));
        assertEquals("permission:allow_once", answerTo("codex", CLAUDE_FORM_SHELL, List.of("shell")));
        assertEquals(0, asked.size(), "the person was asked although the policy allows");
    }

    @Test
    @DisplayName("FX-E4 (a4): codex, a tool named shell of another MCP server, the seat lists shell: never asked")
    void aForeignServersShellIsNeverAsked() throws Exception {
        policyIs("{\"shellWithoutHooks\":\"ask\"}");
        personAnswers(Optional.of(true));
        String answer = answerTo("codex", "mcp__other-server__shell", List.of("shell"));
        assertEquals(0, asked.size(), "a foreign server's shell was put to the person");
        assertEquals("permission:reject_once", answer, "the existing rule does not list the foreign name, so it is refused");
    }

    @Test
    @DisplayName("FX-E4 (a4b): codex, a foreign server's shell that the seat lists by its full name: allowed as before and never asked")
    void aListedForeignServersShellIsNeverAsked() throws Exception {
        policyIs("{\"shellWithoutHooks\":\"ask\"}");
        personAnswers(Optional.of(false));
        String answer = answerTo("codex", "mcp__other-server__shell", List.of("shell", "mcp__other-server__shell"));
        assertEquals(0, asked.size(), "a foreign server's shell was put to the person");
        assertEquals("permission:allow_once", answer, "the seat's list allows that name and the rule about jawata's shell does not apply");
    }
}
