package org.jawata.mcp.contract;

import java.nio.file.Path;
import java.util.Map;
import java.util.Set;

import org.jawata.mcp.engine.JawataEngine;
import org.jawata.mcp.engine.SettingKeys;
import org.jawata.spi.host.HostWorkspace;
import org.jawata.spi.host.Reconciler;
import org.jawata.spi.host.WorkspaceWrites;
import org.junit.jupiter.api.Nested;

/**
 * The host-side contracts (Sprint 28k, Stage 8; contract §18 ring 1) run against the ports of a host that is nothing but memory. The
 * headless host's ports run the same contracts in {@code org.jawata.resident}, and the real workspace writes run them below.
 */
class FakeHostPortsContractTest {

    private static FakeHost host(Path scratch) {
        return new FakeHost(scratch, Map.of());
    }

    @Nested
    class Workspace extends HostWorkspaceContract {
        @org.junit.jupiter.api.io.TempDir
        Path scratch;

        @Override
        protected HostWorkspace workspace() {
            FakeHost host = host(scratch);
            host.fakeWorkspace().open("alpha", scratch.resolve("alpha"));
            host.fakeWorkspace().open("beta", scratch.resolve("beta"));
            return host.workspace();
        }

        @Override
        protected Set<String> expectedFolders() {
            return Set.of("alpha", "beta");
        }
    }

    @Nested
    class EmptyWorkspace extends HostWorkspaceContract {
        @org.junit.jupiter.api.io.TempDir
        Path scratch;

        @Override
        protected HostWorkspace workspace() {
            return host(scratch).workspace();
        }

        @Override
        protected Set<String> expectedFolders() {
            return Set.of();
        }
    }

    @Nested
    class Reconciliation extends ReconcilerContract {
        @org.junit.jupiter.api.io.TempDir
        Path scratch;

        @Override
        protected Reconciler reconciler() {
            return host(scratch).reconciler();
        }
    }

    @Nested
    class Writes extends WorkspaceWritesContract {
        @org.junit.jupiter.api.io.TempDir
        Path scratch;

        @Override
        protected WorkspaceWrites writes() {
            return host(scratch).writes();
        }
    }

    @Nested
    class Lifecycle extends EngineLifecycleContract {
        @org.junit.jupiter.api.io.TempDir
        Path scratch;

        private FakeHost host;

        @Override
        protected org.jawata.spi.host.EngineLifecycle lifecycle() {
            host = host(scratch);
            return host.lifecycle();
        }

        @Override
        protected java.util.List<String> reportsSeen() {
            return host.lifecycleEvents();
        }
    }

    @Nested
    class Person extends PersonChannelContract {
        @Override
        protected org.jawata.spi.host.PersonChannel channel() {
            return host(java.nio.file.Path.of(".")).person();
        }

        @org.junit.jupiter.api.Test
        void theFakeWritesDownWhatItWasTold() {
            FakeHost host = host(java.nio.file.Path.of("."));

            host.person().tell(org.jawata.spi.host.Notice.warning("degraded"));
            try (org.jawata.spi.host.PersonChannel.Activity work = host.person().begin("a job")) {
                work.step("halfway");
            }

            org.junit.jupiter.api.Assertions.assertEquals(
                java.util.List.of(org.jawata.spi.host.Notice.warning("degraded")), host.fakePerson().notices());
            org.junit.jupiter.api.Assertions.assertEquals(
                java.util.List.of("begin:a job", "step:halfway", "end:a job"), host.fakePerson().activities());
        }
    }

    @Nested
    class Capabilities extends HostCapabilitiesContract {
        private final FakeHost host = host(java.nio.file.Path.of("."));

        @Override
        protected org.jawata.spi.host.HostCapabilities capabilities() {
            host.serves("fake");
            return host.capabilities();
        }

        @Override
        protected HostWorkspace workspaceOfTheSameHost() {
            return host.workspace();
        }
    }

    @Nested
    class Turn extends DebugTurnContract {
        private FakeHost host;

        @Override
        protected org.jawata.spi.host.DebugTurn turn() {
            host = host(java.nio.file.Path.of("."));
            return host.instruments().debugTurn();
        }

        @Override
        protected boolean personStartsDebugging() {
            host.fakeDebugTurn().personStartsDebugging();
            return true;
        }
    }

    /** A workspace with no language loaded: no projects, and every question answered with an empty list or nothing. */
    @Nested
    class NoLanguageLoaded extends LoadedWorkspaceContract {
        @Override
        protected org.jawata.spi.lang.LoadedWorkspace workspace() {
            return org.jawata.spi.lang.LoadedWorkspace.NONE;
        }

        @Override
        protected Set<String> expectedKeys() {
            return Set.of();
        }
    }

    /** The real writes every host without its own uses, over the platform's own change machinery. */
    @Nested
    class DirectWrites extends WorkspaceWritesContract {
        @Override
        protected WorkspaceWrites writes() {
            return WorkspaceWrites.DIRECT;
        }
    }

    /**
     * The agent settings every host gives the engines it builds: a stand-in brain, and a hire registry whose claude-code entry names no
     * command, so no test engine can start the real agent program. A value the caller gives for a key wins over the default.
     */
    @Nested
    class AgentStandIns {
        private static final com.fasterxml.jackson.databind.ObjectMapper JSON = new com.fasterxml.jackson.databind.ObjectMapper();

        @org.junit.jupiter.api.io.TempDir
        Path scratch;

        @org.junit.jupiter.api.Test
        void aHostWithNoAgentSettingsGivesAStandInBrainAndAHireRegistryWithNoClaudeCodeCommand() throws Exception {
            FakeHost host = host(scratch);
            String brain = host.settings().get("jawata.agent.brain").orElse(null);
            String hire = host.settings().get("jawata.agent.hireBrains").orElse(null);
            org.junit.jupiter.api.Assertions.assertNotNull(brain, "the default brain is not set");
            org.junit.jupiter.api.Assertions.assertNotNull(hire, "the default hire registry is not set");
            com.fasterxml.jackson.databind.JsonNode brainNode = JSON.readTree(brain);
            com.fasterxml.jackson.databind.JsonNode hireNode = JSON.readTree(hire);
            org.junit.jupiter.api.Assertions.assertEquals("true", brainNode.get("command").get(0).asText(),
                "the default brain is not the stand-in command");
            org.junit.jupiter.api.Assertions.assertTrue(hireNode.has("claude-code"), "the default hire registry has no claude-code entry");
            org.junit.jupiter.api.Assertions.assertFalse(hireNode.get("claude-code").has("command"),
                "the default claude-code hire entry names a real agent command");
        }

        @org.junit.jupiter.api.Test
        void aValueTheCallerGivesForAKeyWinsOverTheDefault() {
            String own = "{\"command\":[\"own-brain\"],\"env\":{}}";
            FakeHost host = new FakeHost(scratch, Map.of("jawata.agent.brain", own));
            org.junit.jupiter.api.Assertions.assertEquals(own, host.settings().get("jawata.agent.brain").orElse(null),
                "a brain the caller gave was replaced by the default");
        }

        @org.junit.jupiter.api.Test
        void anEngineAssembledOverTheDefaultHostReadsTheStandIns() throws Exception {
            FakeHost host = new FakeHost(scratch.resolve("engine"), Map.of(
                SettingKeys.EXPERIENCE_STORE.name(), "memory",
                SettingKeys.EMBED_DISABLED.name(), "true"));
            JawataEngine engine = JawataEngine.assemble(host);
            String brain = engine.host().settings().get("jawata.agent.brain").orElse(null);
            String hire = engine.host().settings().get("jawata.agent.hireBrains").orElse(null);
            org.junit.jupiter.api.Assertions.assertNotNull(brain, "the assembled engine reads no brain: a hire could start a real agent");
            org.junit.jupiter.api.Assertions.assertNotNull(hire, "the assembled engine reads no hire registry: a hire could start a real agent");
            org.junit.jupiter.api.Assertions.assertEquals("true", JSON.readTree(brain).get("command").get(0).asText(),
                "the assembled engine's brain is not the stand-in");
            org.junit.jupiter.api.Assertions.assertFalse(JSON.readTree(hire).get("claude-code").has("command"),
                "the assembled engine's claude-code hire entry names a real agent command");
        }
    }
}
