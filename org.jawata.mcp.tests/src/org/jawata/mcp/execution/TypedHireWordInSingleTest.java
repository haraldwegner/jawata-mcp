package org.jawata.mcp.execution;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.jawata.core.host.HostCommand;
import org.jawata.core.host.HostProcessOutcome;
import org.jawata.core.host.HostProcesses;
import org.jawata.mcp.engine.SettingKeys;
import org.jawata.mcp.knowledge.H2ExperienceStore;
import org.jawata.mcp.knowledge.LearnerEventStore;
import org.jawata.mcp.learn.PlanLedger;
import org.jawata.mcp.models.CallerIdentity;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.mcp.runtime.RuntimeArtifactStore;
import org.jawata.mcp.tools.FilesTool;
import org.jawata.mcp.tools.HireTool;
import org.jawata.mcp.tools.ToolRegistry;
import org.jawata.spi.host.EngineSettings;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * S2 W6: in Single his typed hire word is his permission for that one hire, the same shape as the release order. The hire goes through
 * HireTool with the mode Single, after the pattern of ModeWordsInTextsTest; a brain that would start is a stand-in that starts nothing real.
 */
class TypedHireWordInSingleTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private final List<HostCommand> started = new ArrayList<>();

    /** The hire of {@code seat} by main in Single, called by the caller key after his message recorded {@code named}; the answer is what the engine said. */
    private ToolResponse hired(String seat, Set<String> named) throws Exception {
        String key = "typed-hire-word-" + System.nanoTime();
        HireRegistry.shared().speaksFor(key, "typed-hire-word-chat-" + System.nanoTime());
        PrincipalGrant.set(key, Mode.SINGLE);
        if (named != null) {
            PersonsWords.said(key, "fix it " + named, named);
        }
        Path dir = Files.createTempDirectory("jawata-w6-typed-hire-");
        H2ExperienceStore store = H2ExperienceStore.openMemory();
        try {
            ToolRegistry gates = new ToolRegistry();
            gates.register(new FilesTool());
            EngineSettings held = name -> SettingKeys.SEATS_BRAINS.name().equals(name) ? Optional.of(seat + "=claude-code/claude-sonnet-5")
                : HireTool.BRAINS_SETTING.equals(name) ? Optional.of("{\"claude-code\":{\"vendor\":\"anthropic\",\"model\":\"claude-sonnet-5\"}}") : Optional.empty();
            LearnerEventStore events = new LearnerEventStore(store);
            HireTool tool = new HireTool(new StandsIn(dir), new RuntimeArtifactStore(dir.resolve("artifacts")), new PlanLedger(), () -> events,
                () -> gates, () -> new SelfEndpoint("http://127.0.0.1:1/mcp", "test-token"), () -> null, () -> held, null, () -> null);
            Path seatFile = dir.resolve(seat + ".md");
            Files.writeString(seatFile, "---\nname: " + seat + "\nbrain: claude-code\nmodel: claude-sonnet-5\nkind: code\neffort: medium\ntools: [inspect]\ngates: []\n"
                + "ttl_secs: 900\nmax_iterations: 1\ncost_budget_usd: 2.0\nmax_tool_steps: 80\n---\nYou are the " + seat + " seat.\n");
            ObjectNode arguments = JSON.createObjectNode().put("hirer", "main").put("seat", seat).put("seatFile", seatFile.toString())
                .put("brief", "Fix the fault the person typed.\n").put("task", "fixing").put("workingDirectory", dir.toString());
            arguments.set("steps", JSON.createArrayNode().add(JSON.createObjectNode().put("tool", "files")
                .set("arguments", JSON.createObjectNode().put("action", "search").put("folder", dir.toString()).put("glob", seat + ".md").put("pattern", seat))));

            return CallerIdentity.supplied(key).speaking(() -> tool.execute(arguments));
        } finally {
            PrincipalGrant.remove(key);
            store.close();
        }
    }

    private static String said(ToolResponse response) {
        return response.isSuccess() ? "(success)" : response.getError().getCode() + ": " + response.getError().getMessage();
    }

    @Test
    @DisplayName("W6: in Single a hire of a worker seat is refused with HIRE_NOT_ALLOWED when his message named no hire word")
    void aHireNoWordNamedIsRefusedInSingle() throws Exception {
        ToolResponse refused = hired("developer", null);

        assertFalse(refused.isSuccess(), "the developer was hired in Single with no word typed");
        assertEquals("HIRE_NOT_ALLOWED", refused.getError().getCode(), said(refused));
        assertTrue(refused.getError().getMessage().contains("the mode is Single"), said(refused));
    }

    @Test
    @DisplayName("W6: in Single the same hire is not refused with HIRE_NOT_ALLOWED when his message named the seat by its hire word")
    void aHireHisWordNamedIsNotRefusedInSingle() throws Exception {
        ToolResponse answered = hired("developer", Set.of("developer"));

        assertFalse(!answered.isSuccess() && "HIRE_NOT_ALLOWED".equals(answered.getError().getCode()), "refused in spite of his typed word: " + said(answered));
    }

    @Test
    @DisplayName("W6: his word for one seat does not let another seat through")
    void aDifferentSeatIsStillRefused() throws Exception {
        ToolResponse refused = hired("developer", Set.of("debugger"));

        assertFalse(refused.isSuccess(), "the developer was hired on a word that named the debugger");
        assertEquals("HIRE_NOT_ALLOWED", refused.getError().getCode(), said(refused));
    }

    @Test
    @DisplayName("W6: the release manager is judged by the release order alone, whatever his word named")
    void theReleaseManagerIsJudgedByTheReleaseOrderAlone() throws Exception {
        ToolResponse refused = hired(ReleaseManagerSeat.NAME, Set.of(ReleaseManagerSeat.NAME));

        assertFalse(refused.isSuccess(), "the release manager was hired with no release order open");
        assertEquals("HIRE_NOT_ALLOWED", refused.getError().getCode(), said(refused));
        assertTrue(refused.getError().getHint().contains("release order"), refused.getError().getHint());
    }

    /** Starts nothing but a harmless stand-in for the brain, which says one line and ends, and keeps the command it was asked to start. */
    private final class StandsIn implements HostProcesses {

        private final Path dir;

        StandsIn(Path dir) {
            this.dir = dir;
        }

        @Override
        public Process start(HostCommand command) throws IOException {
            started.add(command);
            Path file = Files.createTempFile(dir, "brain-", ".sh");
            String event = JSON.writeValueAsString(Map.of("type", "assistant", "message",
                Map.of("role", "assistant", "content", List.of(Map.of("type", "text", "text", "done")))));
            Files.writeString(file, "#!/bin/sh\ncat <<'JAWATA_EVENT'\n" + event + "\nJAWATA_EVENT\n"
                + "echo '{\"type\":\"result\",\"result\":\"done\",\"total_cost_usd\":0.01}'\n");
            Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rwxr-xr-x"));
            return HostProcesses.system().start(HostCommand.of(file.toString()));
        }

        @Override
        public HostProcessOutcome run(HostCommand command) throws InterruptedException {
            return HostProcesses.system().run(command);
        }

        @Override
        public List<String> executableCandidates(String base) {
            return HostProcesses.system().executableCandidates(base);
        }

        @Override
        public List<String> wrapperNames(String base) {
            return HostProcesses.system().wrapperNames(base);
        }
    }
}
