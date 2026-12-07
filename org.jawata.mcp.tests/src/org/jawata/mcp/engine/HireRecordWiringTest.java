package org.jawata.mcp.engine;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.jawata.mcp.ResidentDegradationTestHooks;
import org.jawata.mcp.contract.FakeHost;
import org.jawata.mcp.execution.HireRegistry;
import org.jawata.mcp.models.CallerIdentity;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.spi.host.DeclaredWorkspace;
import org.jawata.spi.host.EngineDirectories;
import org.jawata.spi.host.EngineHost;
import org.jawata.spi.host.EngineLifecycle;
import org.jawata.spi.host.EndpointPolicy;
import org.jawata.spi.host.EngineSettings;
import org.jawata.spi.host.HostCapabilities;
import org.jawata.spi.host.HostWorkspace;
import org.jawata.spi.host.Instruments;
import org.jawata.spi.host.LanguageBinding;
import org.jawata.spi.host.PersonChannel;
import org.jawata.spi.host.Reconciler;
import org.jawata.spi.host.WorkspaceWrites;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 28h-bugfixes 2b_0 S1 (ledger row 28hb-107): the engine, as it is assembled, asks the hire-record rule before a record of its runtime folder is read.
 *
 * <p>The rule itself is held by {@code HireRecordsTest} (a hire's record is read by the hire and the leads above it, by no other hire) and by
 * {@code AccessCheckRuntimeFolderTest}. Neither saw whether {@code JawataEngine} hands the rule to the access check it builds: with the wiring
 * replaced by "everyone may read", both stay green. This test goes through the engine as it is assembled, with a policy file that allows nothing,
 * so the runtime-folder rule is the only thing that can let a record through.</p>
 */
class HireRecordWiringTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @TempDir
    Path scratch;

    private JawataEngine engine;

    @AfterEach
    void stopTheEngine() {
        if (engine != null) {
            engine.stop();
        }
        EngineEnvironment.hostedBy(null, null);
        EngineState.current().reset();
        ResidentDegradationTestHooks.clear();
        org.jawata.mcp.knowledge.EmbeddingServiceTestHooks.forgetTheSharedService();
    }

    @Test
    @DisplayName("through the assembled engine: a worker and its lead read the worker's record, a hire of another lead is refused, and a caller that is no hire reads it")
    void theAssembledEngineAsksTheHireRecordRule() throws Exception {
        Path data = Files.createDirectories(scratch.resolve("data"));
        FakeHost fake = new FakeHost(scratch.resolve("engine"), Map.of(
            SettingKeys.EXPERIENCE_STORE.name(), "memory",
            SettingKeys.EMBED_DISABLED.name(), "true"));
        engine = JawataEngine.assemble(new WithDataFolder(fake, data));

        // The engine wrote the shipped policy at assembly; this one allows nothing, so only the runtime-folder rule can allow a record.
        Path policy = data.resolve("access-policy.json");
        assertTrue(Files.isRegularFile(policy), "PROOF OF LIFE: the engine did not install its access check over a host with a data folder");
        Files.writeString(policy, "{\"allow\":[],\"deny\":[],\"environment\":[]}\n");

        Path record = Files.createDirectories(fake.directories().runtimeDir().resolve("proposal-1-wire")).resolve("proposal.md");
        Files.writeString(record, "the record of the worker");
        Files.writeString(record.resolveSibling("manifest.json"), "{\"kind\":\"proposal\",\"plan\":\"wire-worker\"}");

        HireRegistry hires = HireRegistry.shared();
        CountDownLatch release = new CountDownLatch(1);
        List<Thread> threads = new ArrayList<>();
        for (String[] hire : new String[][] {{"chief-engineer", "wire-lead", "wire-main"}, {"developer", "wire-worker", "wire-lead"},
            {"developer", "wire-sibling", "wire-other-lead"}}) {
            CountDownLatch registered = new CountDownLatch(1);
            Thread thread = new Thread(() -> {
                try (HireRegistry.Registration running = hires.begin(hire[0], "wiring " + hire[1], "", hire[2], Optional.empty())) {
                    hires.planOpened(hire[1]);
                    registered.countDown();
                    release.await(30, TimeUnit.SECONDS);
                } catch (InterruptedException ended) {
                    Thread.currentThread().interrupt();
                }
            }, hire[1]);
            thread.start();
            threads.add(thread);
            assertTrue(registered.await(10, TimeUnit.SECONDS), hire[1] + " did not register");
        }
        try {
            ToolResponse worker = read(record, "wire-worker");
            ToolResponse lead = read(record, "wire-lead");
            ToolResponse sibling = read(record, "wire-sibling");
            ToolResponse person = read(record, "a-persons-client");
            assertAll(
                () -> assertNotEquals("ACCESS_DENIED", codeOf(worker), "the worker was refused its own record: " + worker.getError()),
                () -> assertNotEquals("ACCESS_DENIED", codeOf(lead), "the lead was refused the record of its hire: " + lead.getError()),
                () -> assertEquals("ACCESS_DENIED", codeOf(sibling),
                    "THE CLAIM: a hire of another lead read the record through the engine, so the engine does not ask the rule: " + sibling.getData()),
                () -> assertNotEquals("ACCESS_DENIED", codeOf(person), "CONTROL: a caller that is no hire was refused: " + person.getError()));
        } finally {
            release.countDown();
            for (Thread thread : threads) {
                thread.join(10_000);
            }
        }
    }

    private ToolResponse read(Path file, String caller) throws Exception {
        return engine.getToolRegistry().callTool("files",
            JSON.createObjectNode().put("action", "read").put("path", file.toString()), CallerIdentity.supplied(caller));
    }

    private static String codeOf(ToolResponse response) {
        return response.getError() == null ? null : response.getError().getCode();
    }

    /** The fake host with a data folder, which is where the engine keeps its access policy and the condition for it to build its check. */
    private record WithDataFolder(FakeHost fake, Path data) implements EngineHost {

        @Override
        public HostWorkspace workspace() {
            return fake.workspace();
        }

        @Override
        public EngineLifecycle lifecycle() {
            return fake.lifecycle();
        }

        @Override
        public EndpointPolicy endpoint() {
            return fake.endpoint();
        }

        @Override
        public EngineSettings settings() {
            return fake.settings();
        }

        @Override
        public EngineDirectories directories() {
            EngineDirectories folders = fake.directories();
            return new EngineDirectories() {
                @Override
                public Path runtimeDir() {
                    return folders.runtimeDir();
                }

                @Override
                public Path coverageDir() {
                    return folders.coverageDir();
                }

                @Override
                public Path toolsDir() {
                    return folders.toolsDir();
                }

                @Override
                public Path sharedStoreDir() {
                    return folders.sharedStoreDir();
                }

                @Override
                public Optional<Path> dataDir() {
                    return Optional.of(data);
                }

                @Override
                public Optional<Path> workspaceRoot() {
                    return folders.workspaceRoot();
                }

                @Override
                public Optional<DeclaredWorkspace> declared() {
                    return folders.declared();
                }

                @Override
                public Path fieldDir() {
                    return folders.fieldDir();
                }

                @Override
                public List<Path> memoryRoots() {
                    return folders.memoryRoots();
                }
            };
        }

        @Override
        public Reconciler reconciler() {
            return fake.reconciler();
        }

        @Override
        public WorkspaceWrites writes() {
            return fake.writes();
        }

        @Override
        public PersonChannel person() {
            return fake.person();
        }

        @Override
        public Instruments instruments() {
            return fake.instruments();
        }

        @Override
        public HostCapabilities capabilities() {
            return fake.capabilities();
        }

        @Override
        public <B extends LanguageBinding> Optional<B> binding(Class<B> kind) {
            return fake.binding(kind);
        }
    }
}
