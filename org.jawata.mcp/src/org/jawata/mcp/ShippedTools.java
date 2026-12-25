package org.jawata.mcp;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

import org.jawata.core.host.HostProcesses;
import org.jawata.mcp.change.RefactoringChangeCache;
import org.jawata.mcp.engine.ProjectLoadingState;
import org.jawata.mcp.engine.ProviderPorts;
import org.jawata.mcp.engine.ToolNeeds;
import org.jawata.mcp.engine.ToolSource;
import org.jawata.mcp.execution.SeatToolShapes;
import org.jawata.mcp.execution.SelfEndpoint;
import org.jawata.mcp.field.InFlightCalls;
import org.jawata.mcp.knowledge.EmbeddingIndex;
import org.jawata.mcp.knowledge.ExperienceAdvisor;
import org.jawata.mcp.knowledge.ExperienceStore;
import org.jawata.mcp.knowledge.LearnerEventStore;
import org.jawata.mcp.learn.PlanLedger;
import org.jawata.mcp.runtime.RuntimeSessionRegistry;
import org.jawata.mcp.tools.BrainsTool;
import org.jawata.mcp.tools.CompileWorkspaceTool;
import org.jawata.mcp.tools.ExperienceTool;
import org.jawata.mcp.tools.FieldTool;
import org.jawata.mcp.tools.FilesTool;
import org.jawata.mcp.tools.FindQualityIssueTool;
import org.jawata.mcp.tools.GetDiagnosticsTool;
import org.jawata.mcp.tools.GitTool;
import org.jawata.mcp.tools.RenameRouting;
import org.jawata.mcp.tools.RenameSymbolRouter;
import org.jawata.mcp.tools.HealthCheckTool;
import org.jawata.mcp.tools.HireTool;
import org.jawata.mcp.tools.HireWaitTool;
import org.jawata.mcp.tools.LookupTool;
import org.jawata.mcp.tools.PlanBoardTool;
import org.jawata.mcp.tools.PlanStepsTool;
import org.jawata.mcp.tools.ProjectTool;
import org.jawata.mcp.tools.RefactoringTool;
import org.jawata.mcp.tools.RefreshWorkspaceTool;
import org.jawata.mcp.tools.RunTestsTool;
import org.jawata.mcp.tools.Tool;
import org.jawata.mcp.tools.ToolRegistry;
import org.jawata.spi.host.HostWorkspace;

/**
 * THE ONE PRODUCER OF THE TOOLS THIS PRODUCT SHIPS (Sprint 28g C9a-1).
 *
 * <p>The list used to be written inside {@code JawataApplication.registerTools}, a private method
 * with one caller and 46 callees, so nothing could ask which tools ship. Every question about the
 * shipped set was answered by a hand-kept copy of it: a count in a script, a count in the studio's
 * help, a name set in the registry. Those copies drifted (a probe said 43 while the product shipped
 * 44, the studio's help said 45, a manifest said 63) because the only honest source was a running
 * jar. The refactoring doors had the same disease and the same cure: {@code RefactoringDoors.all}.
 * This is that cure for the whole set.</p>
 *
 * <p>It builds the tools and registers NOTHING. {@code ToolRegistry.register} publishes into the
 * process-wide operation registry, so a caller that only wants the names must not register; the
 * application registers what this returns, in the order it returns it.</p>
 *
 * <p>Since Sprint 28k (E12, E19) the list has two sources. The tools that name no language, and the verbs
 * whose language answer comes through a provider port, are built here over {@link ProviderPorts}. The tools that exist only
 * over one language's model come from the {@link ToolSource}s the engine hands in, and the ports themselves (memory's anchors, the
 * test runtime) from the language providers behind {@link ProviderPorts}; this producer names no provider and builds no port, and
 * the one language-specific tool class it still names is {@code FindQualityIssueTool}, the type of {@code Built.quality}, which
 * the application keeps for the watch engine's detector binding. {@link PublishedOrder} puts the two sources in the order the
 * product publishes.</p>
 *
 * <p>What the tools need from the running application is {@link Wiring}: suppliers read at call time
 * wherever the application's state changes after boot (the workspace service, the store), and the
 * few objects that are built once. An application that has booted passes the real ones; a test
 * passes inert ones and gets the same tools.</p>
 */
public final class ShippedTools {

    private ShippedTools() {
    }

    /**
     * Everything the tools take from the application.
     *
     * @param workspace          whether the engine owns the workspace, which {@code project} asks
     * @param projectLoaded     whether a workspace is loaded
     * @param toolCount          how many tools are registered, for {@code health_check}
     * @param loadingState       the workspace's load state
     * @param loadingError       the reason a load failed, or null
     * @param fieldDir           where the field recording lives
     * @param inFlight           the registry's own record of calls still running
     * @param changeCache        the staged refactoring changes and their undo handles
     * @param experienceStore    the store as it is NOW (the debugger and the advisor take it directly)
     * @param storeSupplier      the store, read at call time (the rename and the detectors take this)
     * @param embeddingIndex     the semantic index the advisor is given, read when the tools are built
     * @param runtimeSessions    the live debug and profile sessions
     * @param learnerEvents      the learner-event journal, which may answer null on a degraded resident
     * @param registry           the registry the tools are registered in, for the tool that gates through it
     * @param selfEndpoint       this resident's own endpoint, null on stdio and before it listens
     * @param defaultMemoryRoots where the experience tool loads memory files from by default
     * @param hostRuns           how the host runs a program from the person's run configurations, or empty when it runs none
     * @param record             the project record of the workspace, whose ledger is {@code plans}; {@code plan_steps} enters its plans into it
     */
    public record Wiring(
            HostWorkspace workspace,
            Supplier<Boolean> projectLoaded,
            Supplier<Integer> toolCount,
            Supplier<ProjectLoadingState> loadingState,
            Supplier<String> loadingError,
            Supplier<Path> fieldDir,
            Supplier<InFlightCalls> inFlight,
            RefactoringChangeCache changeCache,
            ExperienceStore experienceStore,
            Supplier<ExperienceStore> storeSupplier,
            Supplier<EmbeddingIndex> embeddingIndex,
            RuntimeSessionRegistry runtimeSessions,
            Supplier<LearnerEventStore> learnerEvents,
            Supplier<ToolRegistry> registry,
            Supplier<SelfEndpoint> selfEndpoint,
            Supplier<List<Path>> defaultMemoryRoots, Supplier<org.jawata.spi.host.Reconciler> reconciler, org.jawata.mcp.runtime.RuntimeArtifactStore runtimeArtifacts, org.jawata.mcp.coverage.CoverageService coverage, org.jawata.spi.host.DebugTurn debugTurn, Supplier<org.jawata.spi.host.EngineSettings> settings, org.jawata.mcp.learn.PlanLedger plans, java.util.Optional<org.jawata.spi.host.HostRuns> hostRuns, org.jawata.mcp.learn.ProjectRecord record) {

        /** The wiring of a host whose project record is the one around {@code plans}: it holds no sprint and no stage. */
        public Wiring(HostWorkspace workspace, Supplier<Boolean> projectLoaded, Supplier<Integer> toolCount, Supplier<ProjectLoadingState> loadingState, Supplier<String> loadingError, Supplier<Path> fieldDir, Supplier<InFlightCalls> inFlight, RefactoringChangeCache changeCache, ExperienceStore experienceStore, Supplier<ExperienceStore> storeSupplier, Supplier<EmbeddingIndex> embeddingIndex, RuntimeSessionRegistry runtimeSessions, Supplier<LearnerEventStore> learnerEvents, Supplier<ToolRegistry> registry, Supplier<SelfEndpoint> selfEndpoint, Supplier<List<Path>> defaultMemoryRoots, Supplier<org.jawata.spi.host.Reconciler> reconciler, org.jawata.mcp.runtime.RuntimeArtifactStore runtimeArtifacts, org.jawata.mcp.coverage.CoverageService coverage, org.jawata.spi.host.DebugTurn debugTurn, Supplier<org.jawata.spi.host.EngineSettings> settings, org.jawata.mcp.learn.PlanLedger plans, java.util.Optional<org.jawata.spi.host.HostRuns> hostRuns) {
            this(workspace, projectLoaded, toolCount, loadingState, loadingError, fieldDir, inFlight, changeCache, experienceStore, storeSupplier, embeddingIndex, runtimeSessions, learnerEvents, registry, selfEndpoint, defaultMemoryRoots, reconciler, runtimeArtifacts, coverage, debugTurn, settings, plans, hostRuns, new org.jawata.mcp.learn.ProjectRecord(plans, plans.getPlanRecordFile()));
        }

        /** The wiring of a host that runs no programs for the engine: the debugger starts programs itself. */
        public Wiring(HostWorkspace workspace, Supplier<Boolean> projectLoaded, Supplier<Integer> toolCount, Supplier<ProjectLoadingState> loadingState, Supplier<String> loadingError, Supplier<Path> fieldDir, Supplier<InFlightCalls> inFlight, RefactoringChangeCache changeCache, ExperienceStore experienceStore, Supplier<ExperienceStore> storeSupplier, Supplier<EmbeddingIndex> embeddingIndex, RuntimeSessionRegistry runtimeSessions, Supplier<LearnerEventStore> learnerEvents, Supplier<ToolRegistry> registry, Supplier<SelfEndpoint> selfEndpoint, Supplier<List<Path>> defaultMemoryRoots, Supplier<org.jawata.spi.host.Reconciler> reconciler, org.jawata.mcp.runtime.RuntimeArtifactStore runtimeArtifacts, org.jawata.mcp.coverage.CoverageService coverage, org.jawata.spi.host.DebugTurn debugTurn, Supplier<org.jawata.spi.host.EngineSettings> settings, org.jawata.mcp.learn.PlanLedger plans) {
            this(workspace, projectLoaded, toolCount, loadingState, loadingError, fieldDir, inFlight, changeCache, experienceStore, storeSupplier, embeddingIndex, runtimeSessions, learnerEvents, registry, selfEndpoint, defaultMemoryRoots, reconciler, runtimeArtifacts, coverage, debugTurn, settings, plans, java.util.Optional.empty());
        }

        public Wiring(HostWorkspace workspace, Supplier<Boolean> projectLoaded, Supplier<Integer> toolCount, Supplier<ProjectLoadingState> loadingState, Supplier<String> loadingError, Supplier<Path> fieldDir, Supplier<InFlightCalls> inFlight, RefactoringChangeCache changeCache, ExperienceStore experienceStore, Supplier<ExperienceStore> storeSupplier, Supplier<EmbeddingIndex> embeddingIndex, RuntimeSessionRegistry runtimeSessions, Supplier<LearnerEventStore> learnerEvents, Supplier<ToolRegistry> registry, Supplier<SelfEndpoint> selfEndpoint, Supplier<List<Path>> defaultMemoryRoots, Supplier<org.jawata.spi.host.Reconciler> reconciler, org.jawata.mcp.runtime.RuntimeArtifactStore runtimeArtifacts, org.jawata.mcp.coverage.CoverageService coverage, org.jawata.spi.host.DebugTurn debugTurn) {
            this(workspace, projectLoaded, toolCount, loadingState, loadingError, fieldDir, inFlight, changeCache, experienceStore, storeSupplier, embeddingIndex, runtimeSessions, learnerEvents, registry, selfEndpoint, defaultMemoryRoots, reconciler, runtimeArtifacts, coverage, debugTurn, () -> key -> java.util.Optional.empty());
        }

        public Wiring(HostWorkspace workspace, Supplier<Boolean> projectLoaded, Supplier<Integer> toolCount, Supplier<ProjectLoadingState> loadingState, Supplier<String> loadingError, Supplier<Path> fieldDir, Supplier<InFlightCalls> inFlight, RefactoringChangeCache changeCache, ExperienceStore experienceStore, Supplier<ExperienceStore> storeSupplier, Supplier<EmbeddingIndex> embeddingIndex, RuntimeSessionRegistry runtimeSessions, Supplier<LearnerEventStore> learnerEvents, Supplier<ToolRegistry> registry, Supplier<SelfEndpoint> selfEndpoint, Supplier<List<Path>> defaultMemoryRoots, Supplier<org.jawata.spi.host.Reconciler> reconciler, org.jawata.mcp.runtime.RuntimeArtifactStore runtimeArtifacts, org.jawata.mcp.coverage.CoverageService coverage, org.jawata.spi.host.DebugTurn debugTurn, Supplier<org.jawata.spi.host.EngineSettings> settings) {
            this(workspace, projectLoaded, toolCount, loadingState, loadingError, fieldDir, inFlight, changeCache, experienceStore, storeSupplier, embeddingIndex, runtimeSessions, learnerEvents, registry, selfEndpoint, defaultMemoryRoots, reconciler, runtimeArtifacts, coverage, debugTurn, settings, new org.jawata.mcp.learn.PlanLedger());
        }
    }

    /**
     * The tools, in registration order, and the three the application keeps hold of.
     *
     * @param tools      every tool built so far, unregistered
     * @param quality    kept for the watch engine's detector binding; null until a language contributes it
     * @param advisor    kept so the quality ledger reaches the pre-advice surface
     * @param experience kept for the automatic refresh after a project load
     * @param needs      what the languages' tools are handed beyond their own model
     */
    public record Built(
            List<Tool> tools,
            FindQualityIssueTool quality,
            ExperienceAdvisor advisor,
            ExperienceTool experience,
            ToolNeeds needs,
            RenameRouting renames) {
    }

    /**
     * The tools that name no language, over the ports the languages offer. Built once, when the engine assembles: the engine keeps
     * the advisor and the experience tool, which it wires further, so these objects must not be built again when a language arrives.
     */
    public static Built neutral(Wiring w, ProviderPorts ports) {
        RunTestsTool runTests = new RunTestsTool(ports.projects(),ports.tests(), w.coverage(), ports.testLanguages());

        // The plan lifecycle consults and records against the knowledge store through the SAME advisor the pre-advice surface uses,
        // so it is given the embedding index, not left keyword-only.
        ExperienceAdvisor advisor = new ExperienceAdvisor(w.experienceStore(), ports.anchors(), w.embeddingIndex().get());

        // The local experience/knowledge store's front door.
        ExperienceTool experience = ExperienceTool.withAnchors(ports.sourceUnits(), w.experienceStore(), w.defaultMemoryRoots(), ports.anchors());

        // Where a language offers the plan actions of the refactoring door, which is built now and reads the slot at each call.
        org.jawata.mcp.change.PlanSlot plans = new org.jawata.mcp.change.PlanSlot();
        ToolNeeds needs = new ToolNeeds(
            w.changeCache(), w.storeSupplier(), w.experienceStore(), w.runtimeSessions(), runTests::impactedTests,
            w.runtimeArtifacts(), w.debugTurn(), plans, advisor, w.hostRuns());
        // The rename routing: the owner's route, the change context and the renaming languages, over the same ports (no Java type).
        RenameRouting renames = new RenameRouting(ports.renameRoute(), ports.changes(), ports.renamingLanguages());
        return new Built(List.copyOf(neutralTools(w, runTests, experience, ports, plans)), null, advisor, experience, needs, renames);
    }

    /**
     * Publishes the tools once the languages are loaded: a language's own rename_symbol is wrapped in the router when a language offers a renaming, and the tools are arranged in their published order.
     *
     * @param neutral the neutral wiring built before any language bound
     * @param tools the tools the languages offer
     * @return the built tools, sharing the neutral advisor, experience tool, needs and renames
     */
    public static Built published(Built neutral, List<Tool> tools) {
        FindQualityIssueTool quality = tools.stream()
            .filter(FindQualityIssueTool.class::isInstance).map(FindQualityIssueTool.class::cast).findFirst().orElse(null);
        // rename_symbol: a language's own tool stays as it is unless a language also offers a renaming; then the router wraps it, and
        // with no language's tool the router stands alone. Nothing is published for a renaming when no language offers one.
        List<Tool> routed = new ArrayList<>(tools);
        Tool languageRename = tools.stream().filter(t -> "rename_symbol".equals(t.getName())).findFirst().orElse(null);
        if (!neutral.renames().renamingLanguages().get().isEmpty()) {
            routed.remove(languageRename);
            routed.add(new RenameSymbolRouter(languageRename, neutral.renames(), neutral.needs().changeCache()));
        }
        return new Built(List.copyOf(PublishedOrder.arrange(routed)), quality, neutral.advisor(), neutral.experience(), neutral.needs(),
            neutral.renames());
    }

    /**
     * The tools that name no language, and the verbs whose language answer comes through a provider port: health, the workspace
     * verbs, the field lane, the build and test verbs, the hire path, the refactoring lifecycle and memory.
     *
     * @param ports what the tools hold of the languages: {@code health_check} lists the bound ones through it
     */
    private static List<Tool> neutralTools(Wiring w, RunTestsTool runTests, ExperienceTool experience, ProviderPorts ports, org.jawata.mcp.change.PlanSlot plans) {
        List<Tool> tools = new ArrayList<>();

        // health_check answers with the registry's own count and the application's load state.
        tools.add(new HealthCheckTool(w.projectLoaded(), w.toolCount(), w.loadingState(),
            w.loadingError(), ports.projects(), ports.languages(), ports.editingRules()));

        // project(action) collapses list/add/remove_project; load_project stays separate because it
        // installs the workspace service, and it is Java's: the Java provider builds it with its tools.
        tools.add(new ProjectTool(ports.projects(), w.workspace(), w.record()));

        // The field lane's one front door. Needs no loaded project: it answers about jawata's own
        // use. The registry's in-flight record lets `pile` report calls that never came back.
        tools.add(new FieldTool(w.fieldDir(), w.inFlight()));

        tools.add(new GetDiagnosticsTool(ports.projects(),ports.diagnostics(), ports.diagnosticLanguages()));
        // search_symbols is neutral: it answers through the navigations the languages offer.
        tools.add(new org.jawata.mcp.tools.SearchSymbolsTool(ports.workspace(), ports.navigationsAt()));
        // find_references is neutral too: it answers through the navigations that answer a reference kind.
        tools.add(new org.jawata.mcp.tools.FindRefsTool(ports.workspace(), ports.navigationsAt()));
        tools.add(new CompileWorkspaceTool(ports.projects(),ports.verdict(), w.reconciler(), ports.buildLanguages()));
        tools.add(runTests);

        // The hire path. The REGISTRY supplier breaks a real cycle (the tool sits in the registry its
        // own gates run through, so the gate runner is built per call); the JOURNAL supplier may
        // answer null, because a degraded resident has no journal, and the tool is still published
        // and refuses with that reason; the third is this resident's own endpoint.
        // The hire path opens plans and only a passing gate moves them; plan_steps reads the SAME ledger, so "is a step pending?" has one
        // answer, held in one place (S8, D18).
        PlanLedger planLedger = w.plans();
        tools.add(new HireTool(HostProcesses.system(),
            w.runtimeArtifacts(),
            planLedger,
            w.learnerEvents(), w.registry(), w.selfEndpoint(), w::experienceStore, w.settings(), experience::areaMapFor, ports.sourceUnits(),
            chat -> w.record()));
        tools.add(new PlanStepsTool(w.record()));
        // hire_wait is how a client that runs this server without the jawata chat collects a hire's report: nothing can push it into that client's
        // turn, since there jawata is not the principal (28h Stage 27, z30).
        tools.add(new HireWaitTool(org.jawata.mcp.execution.HireRegistry.shared()));
        // team is what a lead says to the hires under it: ask what they do, widen a claim (Phase 2b_1 item 6; it was two actions of hire).
        // 2e W10: it is given the registry, so an instruction for a worker whose run has ended asks the hire tool to continue that worker
        tools.add(new org.jawata.mcp.tools.TeamTool(w.registry()));
        // plan_board draws the same ledger into the sprint's plan file, so the file a person reads is the ledger's word (S10, D18).
        tools.add(new PlanBoardTool(planLedger, w.record()));
        // files reads and searches any file and writes a document: what the principal, whose brain's own editors and shell are withheld,
        // still needs (28h D57 (j)).
        tools.add(new FilesTool());
        // lookup answers git status, history and diff and the running processes, read-only; git commits a passed step (the pm) and releases
        // on the person's word (main), reading the same plan ledger the hire path opens (28h D57 (j)).
        tools.add(new LookupTool(SeatToolShapes.forEngine(w.registry(), w.settings())));
        tools.add(new GitTool(planLedger, w.registry()));
        // publish carries the actions that reach the remote and publish a release (28i 1.9 I3): push, release, delete_ref, ci_rerun
        tools.add(new org.jawata.mcp.tools.PublishTool("gh", chat -> w.record()));
        // a hired worker has no shell of its own: it hands the command to this one, so jawata sees who runs what (28h z31)
        tools.add(new org.jawata.mcp.tools.ShellTool());
        // shell_wait asks for the end of a command started there with background=true, the way hire_wait asks for a hire's: a client that is not
        // the jawata chat gets no turn the end comes back in, so it asks (the person ordered the background shell, 2026-12-02).
        tools.add(new org.jawata.mcp.tools.ShellWaitTool());
        // brains answers a host outside this process, the studio, about the agent programs: each chat brain's models from the one catalogue,
        // which programs this machine has, and the one-word test run, so the studio checks no program itself (28h D57 (c), the C26 review).
        tools.add(new BrainsTool(() -> org.jawata.mcp.execution.SeatSettingsService.forEngine(w.settings().get(), w.registry().get())));

        tools.add(new RefreshWorkspaceTool(ports.workspace(), ports.verdict(), w.reconciler()));
        tools.add(new RefactoringTool(ports.workspace(), w.changeCache(), ports.changes(), plans::current, ports.renamingLanguages()));
        tools.add(experience);

        return tools;
    }
}
