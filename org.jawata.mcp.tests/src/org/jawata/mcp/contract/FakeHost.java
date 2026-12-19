package org.jawata.mcp.contract;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;

import org.eclipse.core.resources.IFile;
import org.eclipse.core.runtime.CoreException;
import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.ltk.core.refactoring.Change;
import org.eclipse.ltk.core.refactoring.RefactoringStatus;
import org.jawata.spi.host.BuildKind;
import org.jawata.spi.host.BuildScope;
import org.jawata.spi.host.DebugTurn;
import org.jawata.spi.host.EndpointPolicy;
import org.jawata.spi.host.EngineDirectories;
import org.jawata.spi.host.EngineHost;
import org.jawata.spi.host.EngineLifecycle;
import org.jawata.spi.host.EngineSettings;
import org.jawata.spi.host.HostCapabilities;
import org.jawata.spi.host.HostRuns;
import org.jawata.spi.host.HostWorkspace;
import org.jawata.spi.host.Instruments;
import org.jawata.spi.host.LanguageBinding;
import org.jawata.spi.host.Notice;
import org.jawata.spi.host.PersonChannel;
import org.jawata.spi.host.Reconciler;
import org.jawata.spi.host.SyncReport;
import org.jawata.spi.host.WorkspaceWrites;

/**
 * A host that is nothing but memory (Sprint 28k, Stage 8; contract §18 ring 1): its workspace is a list it is told about, its reconciler
 * counts the calls it gets, its writes apply a change and hand back the undo, its folders are inside one scratch folder and its settings
 * are a map. It serves no language, so it has no Java binding, and listens nowhere.
 *
 * <p>The engine assembles through the same door as any host ({@code JawataEngine.assemble(host)}); what this host proves is that the door
 * asks nothing the Eclipse host or the headless one alone could answer. The contract tests run the same assertions against it and against
 * the real hosts' ports, so a port behaves the same wherever it comes from.</p>
 */
public final class FakeHost implements EngineHost {

    private final Workspace workspace = new Workspace();
    private final Counting reconciler = new Counting();
    private final Applying writes = new Applying();
    private final Events lifecycle = new Events();
    private final Map<String, String> settings;
    private final Folders directories;
    private final Recording person = new Recording();
    private final Turn debugTurn = new Turn();
    private volatile List<String> languages = List.of();
    private volatile HostRuns runs;

    /**
     * @param scratch  the one folder everything the host keeps is under
     * @param settings the settings the engine can read, by name
     */
    public FakeHost(Path scratch, Map<String, String> settings) {
        this.directories = new Folders(scratch);
        Map<String, String> all = new HashMap<>();
        all.put(AGENT_BRAIN, STAND_IN_BRAIN);
        all.put(AGENT_HIRE_BRAINS, STAND_IN_HIRE_BRAINS);
        all.putAll(settings);
        this.settings = Map.copyOf(all);
    }

    /** The agent brain every engine of this host reads unless the caller gives its own: a command that is no real agent program. */
    static final String AGENT_BRAIN = "jawata.agent.brain";
    static final String STAND_IN_BRAIN = "{\"command\":[\"true\"],\"env\":{}}";

    /** The hire registry every engine of this host reads unless the caller gives its own: claude-code with no command, so no hire starts an agent. */
    static final String AGENT_HIRE_BRAINS = "jawata.agent.hireBrains";
    static final String STAND_IN_HIRE_BRAINS = "{\"claude-code\":{\"vendor\":\"anthropic\",\"model\":\"Haiku 5.5\"}}";

    /** The in-memory workspace, so a test can open and close projects in it. */
    public Workspace fakeWorkspace() {
        return workspace;
    }

    /** The reconciler, so a test can read how often it was asked. */
    public Counting fakeReconciler() {
        return reconciler;
    }

    /** What the listener told the host, in order. */
    public List<String> lifecycleEvents() {
        return lifecycle.events;
    }

    @Override
    public HostWorkspace workspace() {
        return workspace;
    }

    @Override
    public EngineLifecycle lifecycle() {
        return lifecycle;
    }

    @Override
    public EndpointPolicy endpoint() {
        // Listens nowhere: the same answer a host on stdio gives.
        return null;
    }

    @Override
    public EngineSettings settings() {
        return key -> Optional.ofNullable(settings.get(key));
    }

    @Override
    public EngineDirectories directories() {
        return directories;
    }

    @Override
    public Reconciler reconciler() {
        return reconciler;
    }

    @Override
    public WorkspaceWrites writes() {
        return writes;
    }

    @Override
    public <B extends LanguageBinding> Optional<B> binding(Class<B> kind) {
        return Optional.empty();
    }

    @Override
    public PersonChannel person() {
        return person;
    }

    @Override
    public Instruments instruments() {
        return new Instruments() {
            @Override
            public DebugTurn debugTurn() {
                return debugTurn;
            }

            @Override
            public Optional<HostRuns> runs() {
                return Optional.ofNullable(runs);
            }
        };
    }

    /**
     * Gives this host a way to run programs for the engine, as the Eclipse host has; set it before the engine is assembled over the host,
     * because the engine reads it once, when it wires the tools.
     *
     * @param runs the host's runs
     */
    public void runs(HostRuns runs) {
        this.runs = runs;
    }

    @Override
    public HostCapabilities capabilities() {
        return new HostCapabilities("fake", workspace.ownsWorkspace(), false, false, languages);
    }

    /** The person's channel, so a test can read what the engine told them and which work it showed. */
    public Recording fakePerson() {
        return person;
    }

    /** The debug turn, so a test can say the person has started debugging. */
    public Turn fakeDebugTurn() {
        return debugTurn;
    }

    /**
     * Says which languages this host serves, which the engine then waits for.
     *
     * @param names the languages, by the name each language provider answers to
     */
    public void serves(String... names) {
        languages = List.of(names);
    }

    /**
     * Says the workspace was started with one more project folder, which the engine reads afresh from {@code directories().declared()}
     * at each call (step 5.5: a project added while the engine runs).
     *
     * @param folder the project folder
     */
    public void declaresProject(Path folder) {
        directories.declare(folder);
    }

    /** A person's channel that writes down what it is told. */
    public static final class Recording implements PersonChannel {
        private final List<Notice> notices = new CopyOnWriteArrayList<>();
        private final List<String> activities = new CopyOnWriteArrayList<>();

        @Override
        public void tell(Notice notice) {
            notices.add(notice);
        }

        @Override
        public Activity begin(String label) {
            activities.add("begin:" + label);
            return new Activity() {
                @Override
                public void step(String what) {
                    activities.add("step:" + what);
                }

                @Override
                public void close() {
                    activities.add("end:" + label);
                }
            };
        }

        /** @return what the engine told the person, in order */
        public List<Notice> notices() {
            return List.copyOf(notices);
        }

        /** @return the activities the engine began, their steps and their ends, in order */
        public List<String> activities() {
            return List.copyOf(activities);
        }
    }

    /** A debug turn the test hands to the person. */
    public static final class Turn implements DebugTurn {
        private volatile boolean personDebugging;
        private volatile int registrations;
        private volatile Runnable endAgentSessions = () -> { };

        @Override
        public boolean personIsDebugging() {
            return personDebugging;
        }

        @Override
        public void onPersonStartsDebugging(Runnable endAgentSessions) {
            this.endAgentSessions = endAgentSessions;
            registrations++;
        }

        /** @return how many times the engine asked to be told when the person starts debugging */
        public int registrations() {
            return registrations;
        }

        /** The person starts a debug launch of their own: the engine is told, and the agent's sessions end. */
        public void personStartsDebugging() {
            personDebugging = true;
            endAgentSessions.run();
        }
    }

    /** A workspace that holds what it has been told to hold. */
    public static final class Workspace implements HostWorkspace {
        private final List<ProjectFolder> folders = new CopyOnWriteArrayList<>();
        private volatile boolean owns = true;

        /**
         * Opens a project in the workspace.
         *
         * @param name the project's name
         * @param path the project's folder
         */
        public void open(String name, Path path) {
            folders.add(new ProjectFolder(name, path, true));
        }

        /**
         * Says whether the engine may change this workspace.
         *
         * @param owns true when the engine may
         */
        public void owns(boolean owns) {
            this.owns = owns;
        }

        @Override
        public List<ProjectFolder> folders() {
            return List.copyOf(folders);
        }

        @Override
        public boolean ownsWorkspace() {
            return owns;
        }
    }

    /** A reconciler that finds nothing to reconcile and counts that it was asked. */
    public static final class Counting implements Reconciler {
        private int syncs;
        private int rebuilds;
        private final List<Set<String>> extensionSets = new ArrayList<>();

        @Override
        public synchronized SyncReport syncBeforeCall() {
            syncs++;
            return new SyncReport(true, 0, 0, 0, 0L, 0L, false);
        }

        @Override
        public synchronized SyncReport syncBeforeCall(Set<String> sourceExtensions) {
            extensionSets.add(Set.copyOf(sourceExtensions));
            return syncBeforeCall();
        }

        /** @return the source suffixes the engine named at each sync, in order: what the languages declared at that moment (28h D15) */
        public synchronized List<Set<String>> extensionSets() {
            return List.copyOf(extensionSets);
        }

        @Override
        public synchronized Set<String> rebuild(BuildScope scope, BuildKind kind, IProgressMonitor monitor) {
            rebuilds++;
            return Set.of();
        }

        /** @return how many times a call asked the workspace to catch up with the disk */
        public synchronized int syncs() {
            return syncs;
        }

        /** @return how many times a build was asked for */
        public synchronized int rebuilds() {
            return rebuilds;
        }
    }

    /** Writes that apply a change as it is and hand back its undo. */
    public static final class Applying implements WorkspaceWrites {
        private final List<String> kept = new CopyOnWriteArrayList<>();

        /** @return the names of the changes the engine asked this host to keep, in order */
        public List<String> kept() {
            return List.copyOf(kept);
        }

        @Override
        public boolean keep(Applied applied, String name) {
            kept.add(name);
            return true;
        }

        @Override
        public Applied perform(Change change, IProgressMonitor monitor) throws CoreException {
            change.initializeValidationData(monitor);
            RefactoringStatus validation = change.isValid(monitor);
            Change undo = validation.hasFatalError() ? null : change.perform(monitor);
            return new Applied(undo, validation);
        }

        @Override
        public Optional<String> refusal(Collection<IFile> targets) {
            return Optional.empty();
        }
    }

    /** A lifecycle that remembers what happened to the listener. */
    public static final class Events implements EngineLifecycle {
        private final List<String> events = new CopyOnWriteArrayList<>();

        @Override
        public void listenerDeaf() {
            events.add("listenerDeaf");
        }

        @Override
        public void cannotListen(int port, Exception cause) {
            events.add("cannotListen:" + port);
        }
    }

    /** Folders that are all inside the scratch folder; no workspace file, so nothing is declared. */
    public static final class Folders implements EngineDirectories {
        private final Path root;

        private final List<Path> declaredProjects = new CopyOnWriteArrayList<>();

        Folders(Path root) {
            this.root = root;
        }

        void declare(Path folder) {
            declaredProjects.add(folder);
        }

        /** Nothing until a project folder is declared; then the declaration holds the folders declared so far. */
        @Override
        public Optional<org.jawata.spi.host.DeclaredWorkspace> declared() {
            return declaredProjects.isEmpty() ? Optional.empty()
                : Optional.of(new org.jawata.spi.host.DeclaredWorkspace(null, declaredProjects));
        }

        @Override
        public Path runtimeDir() {
            return root.resolve("runtime");
        }

        @Override
        public Path coverageDir() {
            return root.resolve("coverage");
        }

        @Override
        public Path toolsDir() {
            throw new IllegalStateException("this host has no tools folder: it runs no forked tests");
        }

        @Override
        public Path sharedStoreDir() {
            return root.resolve("store");
        }

        @Override
        public Optional<Path> dataDir() {
            return Optional.empty();
        }

        @Override
        public Optional<Path> workspaceRoot() {
            return Optional.of(root);
        }

        @Override
        public Path fieldDir() {
            return root.resolve("field");
        }

        @Override
        public List<Path> memoryRoots() {
            return new ArrayList<>();
        }
    }
}
