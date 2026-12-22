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
 * S2 W10 (F11, F12, F13): the mode of a chat is read for a hire whose caller is a hire. A pm's call carries no mode of its own; the mode is
 * the one of the brain the chat that led to the pm speaks through. The hire goes through HireTool as in TypedHireWordInSingleTest, with a
 * brain that is a stand-in starting nothing real; the pm's chain is pm key, then its plan, then the chat session.
 */
class SingleSwitchRefusesAPmsHireTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private final List<String> keys = new ArrayList<>();

    /** The key a chat's brain presents, registered as speaking for the chat session, with its mode set when one is given. */
    private String brainOf(String chat, Mode mode) {
        String key = "w10-brain-key-" + System.nanoTime();
        HireRegistry.shared().speaksFor(key, chat);
        if (mode != null) {
            PrincipalGrant.set(key, mode);
        }
        keys.add(key);
        return key;
    }

    /** The key of a pm hired by the chat's brain: its chain is its key, its plan, then the chat session. */
    private String pmOf(String chat) {
        long stamp = System.nanoTime();
        String pmKey = "w10-pm-key-" + stamp;
        String plan = "plan-w10-pm-" + stamp;
        HireRegistry.shared().speaksFor(pmKey, plan);
        HireRegistry.shared().startedFrom(plan, chat);
        return pmKey;
    }

    private void forget() {
        keys.forEach(PrincipalGrant::remove);
        keys.clear();
    }

    /** The hire of the developer by the hirer {@code pm}, called with the caller key given; the answer is what the engine said. */
    private ToolResponse hired(String callerKey) throws Exception {
        Path dir = Files.createTempDirectory("jawata-w10-single-switch-");
        H2ExperienceStore store = H2ExperienceStore.openMemory();
        try {
            ToolRegistry gates = new ToolRegistry();
            gates.register(new FilesTool());
            EngineSettings held = name -> SettingKeys.SEATS_BRAINS.name().equals(name) ? Optional.of("developer=claude-code/claude-sonnet-5")
                : HireTool.BRAINS_SETTING.equals(name) ? Optional.of("{\"claude-code\":{\"vendor\":\"anthropic\",\"model\":\"claude-sonnet-5\"}}") : Optional.empty();
            LearnerEventStore events = new LearnerEventStore(store);
            HireTool tool = new HireTool(new StandsIn(dir), new RuntimeArtifactStore(dir.resolve("artifacts")), new PlanLedger(), () -> events,
                () -> gates, () -> new SelfEndpoint("http://127.0.0.1:1/mcp", "test-token"), () -> null, () -> held, null, () -> null);
            Path seatFile = dir.resolve("developer.md");
            Files.writeString(seatFile, "---\nname: developer\nbrain: claude-code\nmodel: claude-sonnet-5\nkind: code\neffort: medium\ntools: [inspect]\ngates: []\n"
                + "ttl_secs: 900\nmax_iterations: 1\ncost_budget_usd: 2.0\nmax_tool_steps: 80\n---\nYou are the developer seat.\n");
            ObjectNode arguments = JSON.createObjectNode().put("hirer", "pm").put("seat", "developer").put("seatFile", seatFile.toString())
                .put("brief", "Fix the fault.\n").put("task", "fixing").put("workingDirectory", dir.toString());
            arguments.set("steps", JSON.createArrayNode().add(JSON.createObjectNode().put("tool", "files")
                .set("arguments", JSON.createObjectNode().put("action", "search").put("folder", dir.toString()).put("glob", "developer.md").put("pattern", "developer"))));

            return CallerIdentity.supplied(callerKey).speaking(() -> tool.execute(arguments));
        } finally {
            store.close();
        }
    }

    private static String said(ToolResponse response) {
        return response.isSuccess() ? "(success)" : response.getError().getCode() + ": " + response.getError().getMessage();
    }

    private static boolean refusedForTheMode(ToolResponse response) {
        return !response.isSuccess() && "HIRE_NOT_ALLOWED".equals(response.getError().getCode());
    }

    @Test
    @DisplayName("W10 F11: a pm's hire, issued while its chat's brain is set to Single, is refused with the Single sentence")
    void aPmsHireInSingleIsRefused() throws Exception {
        try {
            String chat = "w10-chat-" + System.nanoTime();
            brainOf(chat, Mode.SINGLE);
            String pm = pmOf(chat);

            ToolResponse answered = hired(pm);

            assertFalse(answered.isSuccess(), "the pm hired the developer while its chat was in Single");
            assertEquals("HIRE_NOT_ALLOWED", answered.getError().getCode(), said(answered));
            assertTrue(answered.getError().getMessage().contains("the mode is Single"), said(answered));
        } finally {
            forget();
        }
    }

    @Test
    @DisplayName("W10 F12: the switch to Single reaches the next hire of the same pm, and the time from the switch to the refusal is measured")
    void theSwitchToSingleIsMetByTheNextHireOfTheSamePm() throws Exception {
        try {
            String chat = "w10-chat-" + System.nanoTime();
            String brain = brainOf(chat, Mode.TEAM);
            String pm = pmOf(chat);

            ToolResponse inTeam = hired(pm);
            assertFalse(refusedForTheMode(inTeam), "refused for the mode while the chat was in Team: " + said(inTeam));

            PrincipalGrant.set(brain, Mode.SINGLE);
            long switched = System.nanoTime();
            ToolResponse inSingle = hired(pm);
            long millis = (System.nanoTime() - switched) / 1_000_000;

            assertTrue(refusedForTheMode(inSingle), "the next hire of the same pm after the switch: " + said(inSingle));
            assertTrue(inSingle.getError().getMessage().contains("the mode is Single"), said(inSingle));
            System.out.println("W10-SWITCH-TO-REFUSAL-MILLIS=" + millis);
        } finally {
            forget();
        }
    }

    @Test
    @DisplayName("W10: the mode of one chat does not reach the pm of another chat")
    void aPmOfAnotherChatInTeamIsNotRefusedWhileTheFirstChatIsInSingle() throws Exception {
        try {
            String first = "w10-chat-first-" + System.nanoTime();
            String other = "w10-chat-other-" + System.nanoTime();
            brainOf(first, Mode.SINGLE);
            brainOf(other, Mode.TEAM);
            String pmOfOther = pmOf(other);

            ToolResponse answered = hired(pmOfOther);

            assertFalse(refusedForTheMode(answered), "the other chat's pm was refused for the first chat's mode: " + said(answered));
        } finally {
            forget();
        }
    }

    @Test
    @DisplayName("W10: main's own call with its brain key in Single is refused as before")
    void mainsOwnHireInSingleIsStillRefused() throws Exception {
        try {
            String chat = "w10-chat-" + System.nanoTime();
            String brain = brainOf(chat, Mode.SINGLE);

            ToolResponse answered = hired(brain);

            assertTrue(refusedForTheMode(answered), "main's own hire in Single: " + said(answered));
            assertTrue(answered.getError().getMessage().contains("the mode is Single"), said(answered));
        } finally {
            forget();
        }
    }

    @Test
    @DisplayName("W10: a chain whose root has no brain key and no mode refuses nothing")
    void aChainWithNoBrainAndNoModeRefusesNothing() throws Exception {
        try {
            String pm = pmOf("w10-chat-without-a-brain-" + System.nanoTime());

            ToolResponse answered = hired(pm);

            assertFalse(refusedForTheMode(answered), "refused for a mode no chat has set: " + said(answered));
        } finally {
            forget();
        }
    }

    @Test
    @DisplayName("W10: two keys registered for one chat in turn, a pm of that chat is judged by the newer key's mode")
    void aPmIsJudgedByTheNewestKeyOfItsChat() throws Exception {
        try {
            String chat = "w10-chat-turned-" + System.nanoTime();
            brainOf(chat, Mode.TEAM);
            brainOf(chat, Mode.SINGLE);
            ToolResponse refused = hired(pmOf(chat));
            assertTrue(refusedForTheMode(refused), "the newer key is in Single, the older in Team: " + said(refused));

            String other = "w10-chat-turned-back-" + System.nanoTime();
            brainOf(other, Mode.SINGLE);
            brainOf(other, Mode.TEAM);
            ToolResponse let = hired(pmOf(other));
            assertFalse(refusedForTheMode(let), "the newer key is in Team, the older in Single: " + said(let));
        } finally {
            forget();
        }
    }

    /** Starts nothing but a harmless stand-in for the brain, which says one line and ends. */
    private static final class StandsIn implements HostProcesses {

        private final Path dir;

        StandsIn(Path dir) {
            this.dir = dir;
        }

        @Override
        public Process start(HostCommand command) throws IOException {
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
