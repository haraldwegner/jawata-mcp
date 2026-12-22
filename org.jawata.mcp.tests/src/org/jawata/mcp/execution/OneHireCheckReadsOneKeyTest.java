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
 * 2f-arch-7: one hire check reads one key. The mode and his typed hire words are both held under the key of the chain's root (the key the
 * chat's brain presents), so a hired lead, whose caller id is a plan id, is judged by the mode and the words of that one key. The chain here
 * is a brain key K that speaks for a chat C, and a lead's plan id P started from C; the hire is called as P, after the pattern of
 * TypedHireWordInSingleTest, which calls with the key itself and so cannot see the two keys apart.
 */
class OneHireCheckReadsOneKeyTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private final List<HostCommand> started = new ArrayList<>();

    /**
     * The hire of the developer seat in Single, called as the plan id of a lead of a chain whose root key is K.
     *
     * @param namedUnderChainKey the hire seats his message named, recorded under K; null when no word is recorded for K
     * @param namedUnderOtherKey the hire seats a message named, recorded under a key K2 that is in no chain; null when none
     */
    private ToolResponse hiredByLead(Set<String> namedUnderChainKey, Set<String> namedUnderOtherKey) throws Exception {
        String seat = "developer";
        String stamp = String.valueOf(System.nanoTime());
        String key = "one-key-brain-" + stamp;
        String chat = "one-key-chat-" + stamp;
        String lead = "one-key-lead-plan-" + stamp;
        HireRegistry.shared().speaksFor(key, chat);
        HireRegistry.shared().startedFrom(lead, chat);
        PrincipalGrant.set(key, Mode.SINGLE);
        if (namedUnderChainKey != null) {
            PersonsWords.said(key, "fix it " + namedUnderChainKey, namedUnderChainKey);
        }
        if (namedUnderOtherKey != null) {
            PersonsWords.said("one-key-other-" + stamp, "fix it " + namedUnderOtherKey, namedUnderOtherKey);
        }
        Path dir = Files.createTempDirectory("jawata-2f-one-key-");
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

            return CallerIdentity.supplied(lead).speaking(() -> tool.execute(arguments));
        } finally {
            PrincipalGrant.remove(key);
            store.close();
        }
    }

    private static String said(ToolResponse response) {
        return response.isSuccess() ? "(success)" : response.getError().getCode() + ": " + response.getError().getMessage();
    }

    @Test
    @DisplayName("2f-arch-7: a lead of the chain is judged by the words recorded under the chain's key, not under its own plan id")
    void aLeadOfTheChainIsJudgedByTheWordsOfTheChainsKey() throws Exception {
        ToolResponse answered = hiredByLead(Set.of("developer"), null);

        assertFalse(!answered.isSuccess() && "HIRE_NOT_ALLOWED".equals(answered.getError().getCode()),
            "the lead was refused in spite of his word under the chain's key: " + said(answered));
    }

    @Test
    @DisplayName("2f-arch-7: with no word under the chain's key the lead is refused in Single, the mode read under that same key")
    void aLeadOfTheChainWithNoWordIsRefusedInSingle() throws Exception {
        ToolResponse refused = hiredByLead(null, null);

        assertFalse(refused.isSuccess(), "the developer was hired by a lead in Single with no word typed");
        assertEquals("HIRE_NOT_ALLOWED", refused.getError().getCode(), said(refused));
        assertTrue(refused.getError().getMessage().contains("the mode is Single"), said(refused));
    }

    @Test
    @DisplayName("2f-arch-7: a word recorded under a key of no chain of this lead does not let it through")
    void aWordOfAnotherKeyDoesNotLetTheChainThrough() throws Exception {
        ToolResponse refused = hiredByLead(null, Set.of("developer"));

        assertFalse(refused.isSuccess(), "the developer was hired by a lead on a word recorded under another key");
        assertEquals("HIRE_NOT_ALLOWED", refused.getError().getCode(), said(refused));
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
