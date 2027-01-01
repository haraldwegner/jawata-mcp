package org.jawata.mcp.execution;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import org.jawata.core.host.HostCommand;
import org.jawata.core.host.HostOS;
import org.jawata.core.host.HostProcessOutcome;
import org.jawata.core.host.HostProcesses;
import org.jawata.mcp.engine.ToolCalls;
import org.jawata.mcp.knowledge.H2ExperienceStore;
import org.jawata.mcp.knowledge.LearnerEventStore;
import org.jawata.mcp.learn.GatedStep;
import org.jawata.mcp.learn.PlanLedger;
import org.jawata.mcp.models.CallerIdentity;
import org.jawata.mcp.models.ToolResponse;
import org.jawata.mcp.runtime.RuntimeArtifactStore;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * S2-1 (28hb-343): a hire whose one declared step is the files tool, searching for a line its own brain wrote into
 * a file, passes that step and completes, although more than 128 plans were opened in the ledger after its own plan.
 * Pattern: HiredRunProposesTest, the worker that edits a file.
 */
class AHireOwnFilesStepPassesOnItsOwnWrittenFileTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static final String CODE_SEAT = "---\nname: worker\nbrain: claude-code\nchanges_code: true\naccepts_uncontained_writes: true\n"
        + "tools: [Edit]\nttl_secs: 30\n---\n\nYou are the worker.\n";

    /** The brain waits for the marker for at most this many polls of 0.2 s (60 s), so it can never hang. */
    private static final int BRAIN_POLLS = 300;

    private final HostProcesses host = HostProcesses.system();
    private Path dir;
    private H2ExperienceStore store;
    private LearnerEventStore events;
    private RuntimeArtifactStore artifacts;
    private PlanLedger plans;

    @BeforeEach
    void setUp() throws Exception {
        assumeTrue(!HostOS.current().isWindows(), "the brain fixture is a POSIX shell script");
        dir = Files.createTempDirectory("jawata-own-files-step-");
        store = H2ExperienceStore.openMemory();
        events = new LearnerEventStore(store);
        artifacts = new RuntimeArtifactStore(dir.resolve("artifacts"));
        plans = new PlanLedger();
    }

    @AfterEach
    void tearDown() throws Exception {
        if (store != null) {
            store.close();
        }
        if (dir == null) {
            return;
        }
        try (Stream<Path> walk = Files.walk(dir)) {
            walk.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
        }
    }

    @Test
    void tearDownWithoutAFolderDoesNothing() throws Exception {
        AHireOwnFilesStepPassesOnItsOwnWrittenFileTest unset = new AHireOwnFilesStepPassesOnItsOwnWrittenFileTest();
        unset.tearDown();
    }

    /**
     * The declared files step finds the line the brain writes only after the hire's plan has been listed in the ledger
     * and 200 more plans were opened after it: the step still counts as passed and the hire completes.
     */
    @Test
    void aHiresOwnFilesStepPassesOnItsOwnWrittenFile() throws Exception {
        Path repo = aTreeHolding("org/x/Foo.java");
        Path marker = dir.resolve("brain-may-write");
        HostCommand edits = brain("i=0\n"
            + "while [ ! -e '" + marker + "' ] && [ $i -lt " + BRAIN_POLLS + " ]; do sleep 0.2; i=$((i+1)); done\n"
            + "echo 'edited' >> '" + repo.resolve("org/x/Foo.java") + "'\n"
            + "echo '{\"type\":\"result\",\"result\":\"done\"}'").in(repo);
        ToolCalls runner0 = searchingFiles();
        ToolGateRunner runner = new ToolGateRunner(runner0, () -> Set.of("org/x/Foo.java"), () -> "caller");
        List<GatedStep> steps = List.of(new GatedStep(0, "files", JSON.createObjectNode()
            .put("action", "search")
            .put("folder", repo.toString())
            .put("glob", "Foo.java")
            .put("pattern", "edited")));

        Thread crowd = new Thread(() -> {
            try {
                long deadline = System.currentTimeMillis() + 30_000;
                while (plans.planCount() < 1 && System.currentTimeMillis() < deadline) {
                    Thread.sleep(50);
                }
                for (int i = 0; i < 200; i++) {
                    plans.open(List.of(new GatedStep(0, "files", JSON.createObjectNode())));
                }
                Files.createFile(marker);
            } catch (IOException | InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        crowd.start();

        HiredRun.Proposal proposal;
        try {
            proposal = new HiredRun(new RecordsTheArgv(host, edits), artifacts, plans, events, null, () -> store)
                .changing(true)
                .readingClaimsFrom(planId -> Set.of("org/x/Foo.java"))
                .readingWritesFrom(planId -> Set.of())
                .issue(SeatHire.read(CODE_SEAT), site(edits), "Write the word edited into the file.\n", steps, runner::run, List.of());
        } finally {
            crowd.join(60_000);
        }

        assertAll(
            () -> assertEquals(1, proposal.stepsPassed(),
                "the files step did not pass on the file its brain wrote: PlanLedger#dropEndedPlansPastTheLimit "
                    + "dropped the plan of the running hire when more than 128 plans were opened after it"),
            () -> assertTrue(proposal.complete(), "the hire did not complete"),
            () -> assertFalse(Files.readString(proposal.record()).contains("no plan is open under that identity"),
                "the record says no plan is open: " + Files.readString(proposal.record())));
    }

    /** A ToolCalls that answers a files search by a real java.nio search of the folder: the fallback the brief allows. */
    private static ToolCalls searchingFiles() {
        return new ToolCalls() {
            @Override
            public ToolResponse callTool(String name, JsonNode arguments, CallerIdentity caller) {
                Path folder = Path.of(arguments.get("folder").asText());
                String glob = arguments.get("glob").asText();
                String pattern = arguments.get("pattern").asText();
                List<Map<String, Object>> matches = new ArrayList<>();
                try (Stream<Path> walk = Files.walk(folder)) {
                    for (Path file : walk.filter(p -> p.getFileName() != null && p.getFileName().toString().equals(glob)).toList()) {
                        List<String> lines = Files.readAllLines(file);
                        for (int i = 0; i < lines.size(); i++) {
                            if (lines.get(i).contains(pattern)) {
                                matches.add(Map.of("file", folder.relativize(file).toString(), "line", i + 1));
                            }
                        }
                    }
                } catch (IOException e) {
                    return ToolResponse.internalError(e);
                }
                return ToolResponse.success(Map.of("matches", matches));
            }

            @Override
            public List<Map<String, Object>> getToolDefinitions() {
                return List.of();
            }
        };
    }

    /** A git working tree holding these committed source files, which is the instrument that sees what a brain wrote. */
    private Path aTreeHolding(String... sources) throws Exception {
        Path repo = Files.createDirectory(dir.resolve("repo-" + System.nanoTime()));
        host.run(HostCommand.of(List.of("git", "init", "-q")).in(repo));
        for (String source : sources) {
            Files.createDirectories(repo.resolve(source).getParent());
            Files.writeString(repo.resolve(source), "class X {}\n");
            host.run(HostCommand.of(List.of("git", "add", source)).in(repo));
        }
        host.run(HostCommand.of(List.of("git", "-c", "user.email=p@p", "-c", "user.name=probe", "commit", "-qm", "base")).in(repo));
        return repo;
    }

    private HostCommand brain(String body) throws Exception {
        Path file = Files.createTempFile(dir, "brain-", ".sh");
        Files.writeString(file, "#!/bin/sh\n" + body + "\n");
        Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rwxr-xr-x"));
        return HostCommand.of(file.toString());
    }

    private static HireSite site(HostCommand command) {
        return new HireSite(command.workingDirectory(), command.environment(), command.cleanEnvironment());
    }

    /** A process boundary that remembers the command line it was asked to start, and starts the stand-in instead. */
    private static final class RecordsTheArgv implements HostProcesses {

        private final HostProcesses real;
        private final HostCommand standIn;

        RecordsTheArgv(HostProcesses real, HostCommand standIn) {
            this.real = real;
            this.standIn = standIn;
        }

        @Override
        public Process start(HostCommand command) throws IOException {
            return real.start(standIn);
        }

        @Override
        public HostProcessOutcome run(HostCommand command) throws InterruptedException {
            return real.run(command);
        }

        @Override
        public List<String> executableCandidates(String base) {
            return real.executableCandidates(base);
        }

        @Override
        public List<String> wrapperNames(String base) {
            return real.wrapperNames(base);
        }
    }
}
