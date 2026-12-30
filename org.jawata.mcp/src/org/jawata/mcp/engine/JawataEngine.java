package org.jawata.mcp.engine;

import java.nio.file.Path;

import org.jawata.mcp.ShippedTools;
import org.jawata.mcp.ShippedTools.Built;
import org.jawata.mcp.ShippedTools.Wiring;
import org.jawata.mcp.change.RefactoringChangeCache;
import org.jawata.mcp.execution.SelfEndpoint;
import org.jawata.mcp.knowledge.CatalogueOrigin;
import org.jawata.mcp.knowledge.CatalogueSeeder;
import org.jawata.mcp.knowledge.CatalogueSources;
import org.jawata.mcp.knowledge.EmbeddingIndex;
import org.jawata.mcp.knowledge.ExperienceAdvisor;
import org.jawata.mcp.knowledge.ExperienceStore;
import org.jawata.mcp.knowledge.H2ExperienceStore;
import org.jawata.mcp.knowledge.LearnerEventStore;
import org.jawata.mcp.protocol.McpProtocolHandler;
import org.jawata.mcp.runtime.RuntimeSessionRegistry;
import org.jawata.mcp.tools.ExperienceTool;
import org.jawata.mcp.tools.FindQualityIssueTool;
import org.jawata.mcp.tools.ToolRegistry;
import org.jawata.mcp.transport.Transport;
import org.jawata.spi.host.EngineHost;
import org.jawata.spi.lang.ProviderContext;

public class JawataEngine {
	private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(JawataEngine.class);

	private RefactoringChangeCache refactoringChangeCache;
	/**
	 * Sprint 24 (D5): the live debug sessions. One registry for the server, so a
	 * session outlives the tool call that made it but never the server itself — a
	 * launched JVM with nobody left to reap it is an orphan.
	 */
	private RuntimeSessionRegistry runtimeSessions;

	/** The one plan ledger: the hire path opens plans in it and the server checks read a hired seat's tool list from it (Sprint 28h, S12, D18), so both hold the same state. */
	private final org.jawata.mcp.learn.PlanLedger planLedger;
	/** The project record of this engine's workspace: the ledger above is its ledger, and plan_steps enters its plans into it. */
	private final org.jawata.mcp.learn.ProjectRecord projectRecord;

	/** Finds the window of a chat session over the same access reader the access check uses; none while the engine keeps no access check (no data folder). */
	private volatile org.jawata.mcp.access.WindowWorkspace windows;
	/** The roots of the projects loaded in this engine, read at the moment of the ask; set when the tools are registered (L4), none before. */
	private volatile java.util.function.Supplier<java.util.List<java.nio.file.Path>> loadedProjectRoots = java.util.List::of;
	private ToolRegistry toolRegistry;
	private ExperienceStore experienceStore;
	/**
	 * The learner-event journal, or NULL on the degraded path (Sprint 28g S16).
	 *
	 * <p>
	 * It rides the experience store's H2 file, so a non-H2 store has none — which
	 * is a state this class already branches on and already logs. It is a field
	 * because {@code hire} needs the same journal a hired run's record lands in and
	 * is registered in another method; a second instance over the same database
	 * would write the same rows and would be a second answer to "where does a
	 * record go".
	 * </p>
	 */
	private LearnerEventStore learnerEvents;
	/** Sprint 26: kept for the watch engine's detector binding. */
	private FindQualityIssueTool findQualityIssueTool;
	/** Sprint 21b (item D): held for the automatic post-project-load refresh. */
	private ExperienceTool experienceTool;
	/** Sprint 27a D2: held so the quality ledger reaches the pre-advice surface. */
	private ExperienceAdvisor experienceAdvisor;
	private McpProtocolHandler protocolHandler;
	private volatile Transport activeTransport;
	/**
	 * Sprint 27a Stage 3b: interrupted at shutdown so the reconciliation loop
	 * exits.
	 */
	private volatile Thread embeddingBackfillThread;
	/**
	 * Sprint 28g S13-9: the daily store copy's schedule; interrupted at shutdown.
	 */
	private volatile Thread scheduledBackupThread;

	/**
	 * Everything only the host knows: its workspace, folders, settings, and the
	 * language bindings it supplies.
	 */
	private final EngineHost host;

	/** The faces and the language providers that plug into this engine (E19). */
	private final EngineWhiteboard whiteboard = new EngineWhiteboard();

	/**
	 * How often the schedule looks at the clock. The copy itself is due once a day.
	 */
	static final java.time.Duration BACKUP_CHECK_EVERY = java.time.Duration.ofHours(1);

	/** The one plan ledger of an engine: kept in the workspace's own folder when the host gives one, else in memory only. */
	static org.jawata.mcp.learn.PlanLedger planLedgerFor(EngineHost host) {
		return projectRecordFor(host).ledger();
	}

	/** The records of the workspaces this process serves, one for each workspace folder. */
	private static final java.util.concurrent.ConcurrentMap<java.nio.file.Path, org.jawata.mcp.learn.ProjectRecord> RECORDS = new java.util.concurrent.ConcurrentHashMap<>();

	/**
	 * The one project record of a workspace: kept in the workspace's own folder when the host gives one, and then the same record at every
	 * call for that folder; a host with no workspace folder gets a record in memory only.
	 */
	public static org.jawata.mcp.learn.ProjectRecord projectRecordFor(EngineHost host) {
		return host.directories().workspaceRoot()
			.map(root -> RECORDS.computeIfAbsent(root.toAbsolutePath().normalize(),
				folder -> placedRecord(root, host.settings().get(SettingKeys.PLANS_FOLDER.name()).orElse(null))))
			.orElseGet(org.jawata.mcp.learn.ProjectRecord::inMemory);
	}

	/**
	 * A record kept in the workspace's folders; when its file is in the plans folder the host handed over and that folder is inside a git work
	 * tree, the record gets the git publisher, so each change it saves is committed and pushed. With no plans folder, or a folder that is no git
	 * repository, it gets none. The record is handed the way to the publisher and not the publisher alone, so that it asks again for the folder
	 * his command {@code use_plans_folder} moves it to (28i R1.1 E7). It is also handed the way to tell a plan's owner that still runs from one that
	 * does not: the plan of an owner that no running hire holds is a leftover and does not stop his Import.
	 */
	private static org.jawata.mcp.learn.ProjectRecord placedRecord(Path engineFolder, String plansFolder) {
		org.jawata.mcp.learn.ProjectRecord record = org.jawata.mcp.learn.ProjectRecord.placed(engineFolder, plansFolder);
		record.publishBy(folder -> org.jawata.mcp.tools.GitRecordPublisher.over(folder, record.ledger()));
		record.ownersLiveBy(owner -> !org.jawata.mcp.execution.HireRegistry.shared().ownerHasEnded(owner));
		return record;
	}

	public JawataEngine(EngineHost host, RefactoringChangeCache refactoringChangeCache,
			RuntimeSessionRegistry runtimeSessions) {
		this.host = host;
		this.projectRecord = projectRecordFor(host);
		this.planLedger = projectRecord.ledger();
		this.refactoringChangeCache = refactoringChangeCache;
		this.runtimeSessions = runtimeSessions;
	}

	public RefactoringChangeCache getRefactoringChangeCache() {
		return refactoringChangeCache;
	}

	public RuntimeSessionRegistry getRuntimeSessions() {
		return runtimeSessions;
	}

	public ToolRegistry getToolRegistry() {
		return toolRegistry;
	}

	public void setToolRegistry(ToolRegistry toolRegistry) {
		this.toolRegistry = toolRegistry;
	}

	public ExperienceStore getExperienceStore() {
		return experienceStore;
	}

	public void setExperienceStore(ExperienceStore experienceStore) {
		this.experienceStore = experienceStore;
	}

	public LearnerEventStore getLearnerEvents() {
		return learnerEvents;
	}

	public void setLearnerEvents(LearnerEventStore learnerEvents) {
		this.learnerEvents = learnerEvents;
	}

	public FindQualityIssueTool getFindQualityIssueTool() {
		return findQualityIssueTool;
	}

	public void setFindQualityIssueTool(FindQualityIssueTool findQualityIssueTool) {
		this.findQualityIssueTool = findQualityIssueTool;
	}

	public ExperienceTool getExperienceTool() {
		return experienceTool;
	}

	public void setExperienceTool(ExperienceTool experienceTool) {
		this.experienceTool = experienceTool;
	}

	public ExperienceAdvisor getExperienceAdvisor() {
		return experienceAdvisor;
	}

	public void setExperienceAdvisor(ExperienceAdvisor experienceAdvisor) {
		this.experienceAdvisor = experienceAdvisor;
	}

	public McpProtocolHandler getProtocolHandler() {
		return protocolHandler;
	}

	public void setProtocolHandler(McpProtocolHandler protocolHandler) {
		this.protocolHandler = protocolHandler;
	}

	public Transport getActiveTransport() {
		return activeTransport;
	}

	public void setActiveTransport(Transport activeTransport) {
		this.activeTransport = activeTransport;
	}

	public Thread getEmbeddingBackfillThread() {
		return embeddingBackfillThread;
	}

	public void setEmbeddingBackfillThread(Thread embeddingBackfillThread) {
		this.embeddingBackfillThread = embeddingBackfillThread;
	}

	public Thread getScheduledBackupThread() {
		return scheduledBackupThread;
	}

	public void setScheduledBackupThread(Thread scheduledBackupThread) {
		this.scheduledBackupThread = scheduledBackupThread;
	}

	/**
	 * This resident's own endpoint, for a hired brain to be given as its one MCP
	 * server — or null when there is none a second process could reach: a stdio
	 * resident, or an HTTP one whose listener is not bound yet.
	 */
	SelfEndpoint selfEndpoint() {
		if (getActiveTransport() instanceof org.jawata.mcp.transport.HttpTransport http) {
			String url = http.localMcpUrl();
			return url == null ? null
					: http.bearerToken().map(token -> endpointAt(url, token))
							.orElse(null);
		}
		return null;
	}

	/** The endpoint at {@code url} as every agent of this engine is given it: asked for a session, it carries that session's door where the engine has one. */
	org.jawata.mcp.execution.SelfEndpoint endpointAt(String url, String token) {
		return new org.jawata.mcp.execution.SelfEndpoint(url, token).withDoors(doorSource());
	}

	/** The function that answers the door of one session (step E6b), or null for a session where the engine was started without a door. */
	java.util.function.Function<String, org.jawata.mcp.execution.SelfEndpoint.Door> doorSource() {
		// built at each ask: the settings are read per call, and the declared chats are those of the registry the engine holds then
		return session -> DoorSource.over(this.host().settings(), this.getToolRegistry().sessionFolders(),
				org.jawata.mcp.execution.HireRegistry.shared()::rootOf, org.jawata.mcp.models.WorkspaceIdentity::name).apply(session);
	}

	/**
	 * Sprint 21b (item D): the store-open refresh would be useless — projects load
	 * asynchronously AFTER the store opens, so every pointer would judge as
	 * "unknown". Run the automatic staleness pass here instead, once projects are
	 * in. Already on the async auto-load thread (zero startup cost); autoRefresh
	 * never throws.
	 *
	 * <p>
	 * Sprint 21d (item C, declared boundary): this path runs OUTSIDE the dispatch
	 * disk-sync guard on purpose — it fires immediately after project load, when
	 * the JDT model was just read from this same disk state (fresh by
	 * construction). Every OTHER refresh/recall runs under
	 * {@code ToolRegistry.callTool}'s guard.
	 * </p>
	 *
	 * <p>
	 * Sprint 21e (item A): the same pass now also BACKFILLS symbol auto-anchors
	 * (memory loads before projects — resolution needs the loaded model), and it
	 * fires on BOTH post-load paths: this startup auto-load AND, via
	 * {@code ToolRegistry.setProjectsMutatedHook}, every successful tool-initiated
	 * {@code load_project} / {@code project(action=add|remove)} — add makes new
	 * types anchorable, remove lets refresh CLEAR their auto-anchors. Same
	 * fresh-by-construction footing: it runs immediately after the mutation, inside
	 * the guarded call.
	 * </p>
	 */
	public void refreshExperienceAfterProjectLoad() {
		if (getExperienceTool() != null) {
			log.info("Experience auto-refresh after project load: {}", getExperienceTool().autoRefresh());
		}
	}

	/**
	 * The embedding index over the experience store, or {@code null} when the store
	 * is not an H2 one (the meaning path needs the H2 vector column).
	 *
	 * <p>
	 * One place that builds it, so every surface that runs meaning recall — the
	 * front door, the pre-advice, dispatch — is wired the same way and none
	 * silently gets the keyword-only retriever.
	 * </p>
	 */
	EmbeddingIndex experienceEmbeddingIndex() {
		if (getExperienceStore() instanceof org.jawata.mcp.knowledge.H2ExperienceStore h2) {
			return new org.jawata.mcp.knowledge.EmbeddingIndex(h2, org.jawata.mcp.knowledge.EmbeddingService.shared());
		}
		return null;
	}

	/**
	 * Sprint 28c D5 — put the pattern catalogue into the store this start opened.
	 *
	 * <p>
	 * Deliberately inside {@code openRealStore}, after the store is known good. A
	 * failed open falls back to a recovering store, and seeding that would write
	 * 187 rows into a temporary in-memory store that is discarded when the real one
	 * reconnects — work thrown away, and a row count that jumps and then drops for
	 * no reason a reader could explain.
	 * </p>
	 *
	 * <p>
	 * A seeding failure must not take the resident down with it: the store is open
	 * and every other tool works, so refusing to start would trade a missing
	 * convenience for a dead knowledge layer. It is logged as a WARNING rather than
	 * swallowed, because a catalogue that silently never arrives is exactly the
	 * failure this sprint exists to stop.
	 * </p>
	 * 
	 * @param store the store the catalogue is seeded into
	 */
	void seedCatalogue(H2ExperienceStore store) {
		// ONE LIST, iterated — not one hardcoded loader (Sprint 28d). A source
		// that fails is named and SKIPPED rather than taking the others down
		// with it: one unreadable snapshot must not cost a healthy namespace.
		for (CatalogueOrigin origin : CatalogueSources.all()) {
			try {
				CatalogueSeeder.seed(store, origin);
			} catch (RuntimeException e) {
				log.warn("Catalogue namespace '{}' NOT seeded: {} — design recall will " + "answer without it",
						origin.namespace(), e.toString());
			}
		}
	}

	/**
	 * The real (persistent) open — shared by first attempt and background recovery.
	 *
	 * @param mode          {@code shared}, {@code workspace}, {@code memory}, or a
	 *                      store directory
	 * @param dataDir       the host's data folder, where {@code workspace.json} is
	 *                      looked for when the root has none; may be null
	 * @param workspaceRoot the stable workspace folder; may be null
	 * @return the opened store
	 */
	H2ExperienceStore openRealStore(String mode, Path dataDir, Path workspaceRoot) {
		H2ExperienceStore store = switch (mode) {
		case "memory" -> H2ExperienceStore.openMemory();
		case "workspace" -> H2ExperienceStore.open(workspaceRoot);
		case "", "shared" -> H2ExperienceStore.openShared(H2ExperienceStore.storeDirOf(mode, host().directories().sharedStoreDir(), workspaceRoot).orElseThrow());
		default -> H2ExperienceStore.openAt(H2ExperienceStore.storeDirOf(mode, null, workspaceRoot).orElseThrow());
		};
		// Stage 8: who the workspace is comes from what the host declares, not from a file this engine knows how to find.
		host().directories().declared().ifPresent(declared -> store.setProvenance(declared.name(),
				declared.firstProject().map(Path::toString).orElse(null)));
		// One-time sweep: pre-21a stores stranded in session-isolation dirs (item A).
		store.recoverOrphans(workspaceRoot);
		seedCatalogue(store);
		return store;
	}

	public EngineHost host() {
		return this.host;
	}

	/**
	 * Sprint 21a (items A+B+H): open the experience store, stamp provenance,
	 * recover orphaned session stores, and degrade instead of dying — a store that
	 * refuses to open (e.g. schema written by a NEWER resident) falls back to
	 * in-memory with a loud log, so the server still starts and recall answers with
	 * absence rather than errors.
	 *
	 * <p>
	 * Mode ({@code -Djawata.experience.store}): {@code shared} (DEFAULT — the
	 * user-level store, knowledge spans workspaces) · {@code workspace}
	 * (per-workspace file at the STABLE workspace root — never the launcher's
	 * session dir, which is deleted on clean shutdown) · {@code memory} · any other
	 * value = an explicit store directory.
	 * </p>
	 */
	ExperienceStore openExperienceStore() {
		Path dataDir = host().directories().dataDir().orElse(null);
		Path workspaceRoot = host().directories().workspaceRoot().orElse(null);
		String mode = host().settings().get(SettingKeys.EXPERIENCE_STORE.name()).orElse("shared").trim();
		try {
			return openRealStore(mode, dataDir, workspaceRoot);
		} catch (Exception e) {
			// v3.2.1 (dogfood #1): the old path handed back a BARE in-memory
			// store — a silent, sticky degrade the user had to NOTICE (the
			// 2026-07-19 fleet flip served 367 seed entries as if they were
			// the DB). Now the fallback announces itself on every answer,
			// retries the real open in the background, and replays the
			// degraded window on recovery.
			log.error("Experience store unavailable ({}); continuing with a NON-PERSISTENT "
					+ "in-memory store — recovery retries in the background", e.getMessage());
			host().person().tell(org.jawata.spi.host.Notice.warning("The knowledge store could not be opened ("
					+ e.getMessage() + "); the engine carries on with a temporary store and keeps trying to open the real one."));
			return new org.jawata.mcp.knowledge.RecoveringExperienceStore(String.valueOf(e.getMessage()),
					() -> openRealStore(mode, dataDir, workspaceRoot), 30_000);
		}
	}

	/**
	 * Warms recall on a daemon thread. It keys on the SAME store object recall is
	 * handed ({@code experienceStore}, the recovering wrapper in production): the
	 * corpus snapshot is held per store instance, so warming the concrete store
	 * behind it would warm a cache nobody asks.
	 */
	void startRecallWarmUp() {
		final org.jawata.mcp.knowledge.ExperienceStore warmed = getExperienceStore();
		Thread t = new Thread(() -> org.jawata.mcp.knowledge.RecallWarmUp.run(warmed), "jawata-recall-warmup");
		t.setDaemon(true);
		t.setPriority(Thread.MIN_PRIORITY);
		recallWarmUpThread = t;
		t.start();
	}

	/**
	 * The warm-up thread of this engine, kept so that {@link #stop()} can end it (S19-69): left running, it loaded the embedder after
	 * its engine was gone and cached it, switched on, for the next engine in the same JVM.
	 */
	private volatile Thread recallWarmUpThread;

	/**
	 * Take the daily store copy when it is due: once at start, then on every hourly
	 * check.
	 *
	 * <p>
	 * Every resident runs this against the one shared file, and each starts by
	 * asking whether the newest scheduled copy is already less than a day old, so
	 * three engines starting together produce one copy, not three, bar a start
	 * inside the same second. A low-priority daemon thread, for the reason the
	 * embedding backfill is one: start-up must not wait for a 90 MB copy.
	 * </p>
	 * 
	 * @param h2 the store whose copy is taken
	 */
	void startScheduledBackups(H2ExperienceStore h2) {
		Thread t = new Thread(() -> {
			org.jawata.mcp.knowledge.StoreBackups backups = new org.jawata.mcp.knowledge.StoreBackups(() -> h2);
			while (!Thread.currentThread().isInterrupted()) {
				try {
					java.nio.file.Path copy = backups.takeIfDue(java.time.Instant.now());
					if (copy != null) {
						log.info("Scheduled experience-store backup taken: {}", copy.getFileName());
					}
				} catch (RuntimeException e) {
					// Never fatal, and never silent: the next hourly check tries again.
					log.warn("Scheduled experience-store backup failed ({}); retrying at the next" + " hourly check",
							e.toString());
				}
				try {
					Thread.sleep(JawataEngine.BACKUP_CHECK_EVERY.toMillis());
				} catch (InterruptedException ie) {
					Thread.currentThread().interrupt();
				}
			}
		}, "jawata-store-backup");
		t.setDaemon(true);
		t.setPriority(Thread.MIN_PRIORITY);
		setScheduledBackupThread(t);
		t.start();
	}

	void startEmbeddingBackfill(H2ExperienceStore h2) {
		final int batch = 1000;
		Thread t = new Thread(() -> {
			// The person sees this long job in the way their host shows work: a log line headless, a background job in Eclipse.
			try (org.jawata.spi.host.PersonChannel.Activity work = host().person()
					.begin("Preparing the knowledge store for recall by meaning")) {
				if (Thread.currentThread().isInterrupted()) {
					return; // the engine stopped before this ran: do not load the embedder for the next engine (S19-69)
				}
				org.jawata.mcp.knowledge.EmbeddingIndex index = new org.jawata.mcp.knowledge.EmbeddingIndex(h2,
						org.jawata.mcp.knowledge.EmbeddingService.shared());
				if (!index.available()) {
					log.info("Embedding backfill skipped — no embedder; recall stays" + " keyword-only for this run");
					return;
				}
				work.step("embedding the entries that have no vector yet");
				long start = System.currentTimeMillis();
				int total = JawataEngine.reconcileEmbeddings(index, batch,
						() -> Thread.currentThread().isInterrupted());
				// MEASURED, not assumed, and across BOTH reconciled tables. The
				// loop exits when a pass embeds nothing — which means no WRITABLE
				// row remains, NOT that zero rows remain: a row whose text embeds
				// to null (blank, or an embedder failure already logged) stays
				// selected and is skipped every pass. remainingUnembedded()
				// reads experience_entry AND tool_experience, and returns -1
				// ("could not look") rather than a misleading 0 on a read
				// failure — so CONVERGED is claimed only on a measured zero.
				long remaining = index.remainingUnembedded();
				if (Thread.currentThread().isInterrupted()) {
					log.info("Embedding backfill interrupted at shutdown after {} row(s);"
							+ " {} remaining, resumed from the smaller delta next start", total, remaining);
				} else if (remaining == 0) {
					// Stage 6: completion states COVERAGE (total/total), not
					// just this run's row count. The -1 "could not look"
					// sentinel renders as "unknown", matching the stats block
					// (C6 F3).
					log.info(
							"Embedding backfill CONVERGED: {} row(s) in {} ms; 0 remaining"
									+ " — coverage {}/{} entries, {}/{} tool rows",
							total, System.currentTimeMillis() - start,
							JawataEngine.coverageFigure(index.embeddedCount("experience_entry")),
							JawataEngine.coverageFigure(index.totalCount("experience_entry")),
							JawataEngine.coverageFigure(index.embeddedCount("tool_experience")),
							JawataEngine.coverageFigure(index.totalCount("tool_experience")));
				} else if (remaining < 0) {
					log.warn("Embedding backfill: {} row(s) embedded, but the remaining"
							+ " count could not be read — NOT asserting convergence", total);
				} else if (total > 0) {
					log.info(
							"Embedding backfill: {} row(s) in {} ms; {} still unembedded"
									+ " (their text embeds to null — not retried by looping)",
							total, System.currentTimeMillis() - start, remaining);
				} else {
					log.info("Embedding backfill: nothing embeddable — every row either has"
							+ " a current vector or embeds to null");
				}
			} catch (Exception e) {
				// Never fatal: a store without vectors still answers by keyword.
				log.warn("Embedding backfill FAILED ({}); stored entries keep their"
						+ " keyword reachability and the next start retries", e.toString());
			}
		}, "jawata-embedding-backfill");
		t.setDaemon(true);
		t.setPriority(Thread.MIN_PRIORITY);
		setEmbeddingBackfillThread(t);
		t.start();
	}

	void registerTools() {
		// Sprint 21d: strict disk sync — every tool call reconciles external edits
		// before executing; the unchanged-tree fast path is the only skip.
		// Sprint 28h S14 (D15): the scan's source suffixes are asked of the bound languages on every call, not written in the scan.
		// 35a M4: the reconciler is built before the context the languages are asked under exists, so it reads that context from a holder set below.
		java.util.concurrent.atomic.AtomicReference<ProviderContext> contextHolder = new java.util.concurrent.atomic.AtomicReference<>();
		org.jawata.spi.host.Reconciler reconciler = new LanguageAwareReconciler(this.host().reconciler(), whiteboard::providers, contextHolder::get);
		this.getToolRegistry().setReconciler(reconciler);

		// Sprint 21e (item A): tool-initiated project mutations refresh + backfill the
		// store's symbol anchors too (the startup auto-load path calls this directly).
		this.getToolRegistry().setProjectsMutatedHook(() -> this.refreshExperienceAfterProjectLoad());

		// C9a-1: THE SHIPPED SET IS BUILT BY ONE PRODUCER, not written out here. This
		// method used to
		// construct every tool inline (230 lines, 46 callees), so nothing could ask
		// which tools
		// ship and every answer was a hand-kept copy that drifted. What the tools take
		// from this
		// application is the wiring below; everything else about them lives in
		// ShippedTools.
		//
		// The suppliers are read at call time wherever this application's state changes
		// after boot
		// (the workspace service, and the store, which is assigned before this runs but
		// replaced on
		// a degraded reopen).
		// E19: the languages arrive through the whiteboard. What the tools that name no language hold of a language is a port read
		// at call time, and what a language adds is published when it binds, so the engine is built before any language exists.
		ProviderContext languageContext = new ProviderContext() {
			@Override
			public org.jawata.spi.host.Reconciler reconciler() {
				return reconciler;
			}

			@Override
			public org.jawata.spi.host.WorkspaceWrites writes() {
				return host().writes();
			}
		};
		contextHolder.set(languageContext);
		// What the tools that name no language hold of the languages, read at call time from whichever has bound.
		ProviderPorts ports = ProviderPorts.over(whiteboard, languageContext);
		this.getToolRegistry().setLanguages(() -> BoundLanguages.over(whiteboard, languageContext));
		this.loadedProjectRoots = () -> ports.projects().get().projects().stream().map(project -> project.root()).toList();
		Built neutral = ShippedTools.neutral(new Wiring(this.host().workspace(),
				() -> !ports.projects().get().projects().isEmpty(), () -> this.getToolRegistry().getToolCount(),
				() -> EngineState.current().loading(), () -> EngineState.current().loadingError(),
				() -> this.host().directories().fieldDir(), () -> this.getToolRegistry().inFlight(),
				this.getRefactoringChangeCache(), this.getExperienceStore(), () -> this.getExperienceStore(),
				() -> this.experienceEmbeddingIndex(), this.getRuntimeSessions(), () -> this.getLearnerEvents(),
				() -> this.getToolRegistry(), () -> this.selfEndpoint(), () -> this.host().directories().memoryRoots(),
				() -> reconciler, new org.jawata.mcp.runtime.RuntimeArtifactStore(this.host().directories().runtimeDir()),
				new org.jawata.mcp.coverage.CoverageService(
						new org.jawata.mcp.coverage.CoverageStore(this.host().directories().coverageDir())),
						this.host().instruments().debugTurn(), () -> this.host().settings(), this.planLedger, this.host().instruments().runs(), this.projectRecord),
				ports);

		// Kept for what reads them later: the quality ledger's reach to the pre-advice surface (wired in assemble()), and the
		// automatic refresh after a project load. The watch engine's detector binding is kept when a language contributes it.
		this.setExperienceAdvisor(neutral.advisor());
		this.setExperienceTool(neutral.experience());
		// Sprint 28g (D42): the SAME advisor is also asked on every tool response rather than by one tool of forty-odd. Nothing new
		// is constructed here, which is what keeps D-SIX satisfied.
		this.getToolRegistry().setExperienceAdvisor(neutral.advisor());
		// Sprint 28h S13 (D20): the access policy. One file in the host's data folder, written once from the one that ships and never
		// again, read on every call, applied where every client's call passes. A host with no data folder keeps no policy and installs
		// no check; one whose file cannot be written still installs the check, which then refuses what it names (the file is missing).
		this.host().directories().dataDir().ifPresent(data -> {
			java.nio.file.Path policy = data.resolve("access-policy.json");
			try {
				org.jawata.mcp.access.AccessCheck.installDefault(policy);
			} catch (java.io.IOException e) {
				log.error("The default access policy could not be written to {}: calls naming a place are refused until it exists", policy, e);
			}
			// His word 2026-11-20: every editor window's folders are covered, whichever started first. The studio keeps one list per window in
			// the folder it names to this engine (jawata.editor.foldersDir), writes a window's list every time it starts or its folders change
			// and removes it when it closes; the lists are read on every call. Without the setting, the workspace's own folder holds them.
			java.nio.file.Path editorLists = this.host().settings().get("jawata.editor.foldersDir").map(java.nio.file.Path::of)
					.or(() -> this.host().directories().workspaceRoot().map(root -> root.resolve("editor-folders"))).orElse(null);
			// each reading's projects' folders are handed to the brains' file as well, so a brain's guard follows a project loaded or unloaded
			// while it runs (second audit 2026-11-20, finding 1)
			org.jawata.mcp.access.AccessFolders onDisk = new org.jawata.mcp.access.AccessFolders(editorLists, org.jawata.mcp.access.BrainAccess::refresh);
			// 28hb-292 (step E2): a hire of a chat's main is allowed what its chat declared, so the lineage of a caller is the hire registry's
			this.windows = new org.jawata.mcp.access.WindowWorkspace(onDisk);
			this.getToolRegistry().sessionFolders().useLineage(org.jawata.mcp.execution.HireRegistry.shared()::rootOf);
			java.util.function.Function<String, java.util.List<java.nio.file.Path>> workspaceOf = session -> {
						java.util.List<java.nio.file.Path> loaded = ports.projects().get().projects().stream().map(project -> project.root()).toList();
						// Stage 27 (z4): access is the workspace as it stands now, whoever started first: the repositories that enclose the loaded Java
						// projects, the editor windows' folders and the folders of the VS Code workspace file they belong to. No list fixed at the
						// engine's start is added: one would keep a folder a window has closed (audit 2026-11-20, bug B).
						java.util.List<java.nio.file.Path> configured = this.host().directories().declared()
								.map(org.jawata.spi.host.DeclaredWorkspace::projects).orElse(java.util.List.of());
						return this.getToolRegistry().sessionFolders().workspaceOf(session, loaded, configured, onDisk.of(loaded));
					};
			this.getToolRegistry().setAccessCheck(new org.jawata.mcp.access.AccessCheck(policy, workspaceOf,
					java.nio.file.Path.of(System.getProperty("user.home")), java.nio.file.Path.of(System.getProperty("java.io.tmpdir")),
					// 28h z70: a hire names the seat's file, which lies in the seats folder the host set
					() -> this.host().settings().get(org.jawata.mcp.execution.ScheduledHires.SEATS_SETTING).filter(folder -> !folder.isBlank())
							.map(java.nio.file.Path::of),
						// 28hb-56: a hire's record is kept in the engine's runtime folder, which the host set; a lead may read it there
						() -> java.util.Optional.of(this.host().directories().runtimeDir()),
						// 28hb-56 (K8): and only its own lead: a running hire reads its own record and those of the hires under it
						(caller, place) -> org.jawata.mcp.execution.HireRecords.readableBy(org.jawata.mcp.execution.HireRegistry.shared(),
								java.util.Optional.of(this.host().directories().runtimeDir()), caller, place)));
			// 28h-C27-31: every brain the engine starts is told where to read what this check allows, so the guard in its own client allows the
			// same; it reads the windows' folders from their lists, never from a picture taken at its start (second audit 2026-11-20, finding 1)
			org.jawata.mcp.access.BrainAccess.publish(
					() -> onDisk.withoutEditorWindows(ports.projects().get().projects().stream().map(project -> project.root()).toList()), editorLists);
			// 28hb-292 (step E3a): the brains of a declared chat are told that chat's workspace, which is the one decision workspaceOf makes,
			// and none for a chat nobody declared, whose brains keep the engine's file and the windows' lists
			org.jawata.mcp.access.BrainAccess.registerSessionWorkspaces(chat -> this.getToolRegistry().sessionFolders().isDeclared(chat)
					? java.util.Optional.of(workspaceOf.apply(chat)) : java.util.Optional.empty());
		});

		// The neutral set is published now, and each language's tools when it arrives. The engine is loading only while a language its
		// workspace's projects need has not bound: a workspace that holds no project needs none, and a project added while the engine
		// runs (a folder the host declares, or a project a bound language has loaded) is asked about at each call. The languages the
		// host serves still decide when the published-surface check runs.
		new LanguagePublisher(whiteboard, neutral, published -> {
			getToolRegistry().publish(published.tools());
			setFindQualityIssueTool(published.quality());
		}, java.util.Set.copyOf(this.host().capabilities().languages()), () -> {
			boolean declared = this.host().directories().declared().map(workspace -> !workspace.projects().isEmpty()).orElse(false);
			boolean loaded = !ports.projects().get().projects().isEmpty();
			return declared || loaded ? java.util.Set.copyOf(this.host().capabilities().languages()) : java.util.Set.of();
		}, EngineState.current(), this::verifyPublishedSurface);
	}

	/**
	 * Sprint 28d-rescue (P1). Every tool has now fed its operations into the registry, so this is the first moment the question
	 * "does anything back this cure step?" has a true answer. It used to run at the end of assemble, before any language could bind
	 * (E19 moved it here, to the moment the awaited language has published its tools). A disagreement fails the load, and health_check
	 * says so, rather than serving a cure that would refuse at the front door.
	 *
	 * <p>Sprint 28g D39 / the architecture's P2 step 3, the same moment and the same reason: the engine's coverage declaration is
	 * checked against what it actually publishes.</p>
	 */
	private void verifyPublishedSurface() {
		// What a language declares about its tools is checked by that language, so a language that is not bound is not asked and the
		// engine names none.
		try {
			for (org.jawata.spi.lang.LanguageProvider provider : whiteboard.providers()) {
				provider.verifyPublishedSurface();
			}
		} catch (RuntimeException e) {
			log.error("The published tool surface disagrees with what the engine declares", e);
			EngineState.current().loadFailed("the published tool surface is inconsistent: " + e.getMessage());
			host().person().tell(org.jawata.spi.host.Notice.error("The engine's tool list is inconsistent and it will not serve ("
					+ e.getMessage() + ")."));
		}
	}

	/** The one place the engine learns of the faces and the language providers that plug into it. */
	public EngineWhiteboard whiteboard() {
		return whiteboard;
	}

	/**
	 * A chat session declares its editor window (28hb-292, step E2). W is the named window, else the list that holds the working folder; the
	 * chat is declared with W's folders and, where W's list lies in another workspace's folder, with what the engine of that workspace publishes.
	 * With no window found, none named and no folder given, nothing is declared and the chat keeps the engine's union (his decision
	 * 2026-12-16), a declaration made earlier for this session being taken back. What the declared folders allow, this engine's own
	 * workspace included (only where it shares a folder with them, 28hb-304), is decided in {@code SessionFolders}.
	 */
	private void declareWindowOf(String chatSession, String window, java.nio.file.Path cwd, java.util.List<java.nio.file.Path> extra) {
		org.jawata.mcp.access.WindowWorkspace reader = this.windows;
		if (reader == null) {
			return;
		}
		org.jawata.mcp.access.WindowWorkspace.Resolved found = reader.resolve(window, cwd, extra);
		boolean named = window != null && !window.isBlank();
		if (found.window().isEmpty() && !named && extra.isEmpty()) {
			this.getToolRegistry().sessionFolders().forget(chatSession);
			return;
		}
		java.util.List<java.nio.file.Path> folders = new java.util.ArrayList<>(found.folders());
		folders.addAll(found.published());
		// the studio names a workspace folder after its workspace (INFERRED from the folder name, step E4), so the last segment says where the Java is
		// The folder reached us in the form access compares places in, which is lower case where the file system ignores case (Windows, macOS): the name is
		// read from the place as the file system spells it, or workspace B would be named b in the door and in the refusal (CI run 50101437714, Windows)
		java.util.Optional<String> javaWorkspace = found.workspaceFolder().map(org.jawata.mcp.access.PlaceNames::realOf)
			.map(java.nio.file.Path::getFileName).map(java.nio.file.Path::toString);
		String windowName = found.window().orElse(named ? window.strip() : "");
		this.getToolRegistry().sessionFolders().declare(chatSession, folders, javaWorkspace, windowName, cwd == null ? "" : cwd.toString());
	}

	/**
	 * A tools/call carried the window of its caller in its {@code _meta} (28hb-292, step E5b): the caller is declared under its own id, the id
	 * the access question will carry, by the same {@link #declareWindowOf} the chat's session/new uses. A caller that traces back to a chat
	 * through the hire registry, and one that session/new or session/load declared, are left as they are; one declared by an earlier call is
	 * declared anew, so that a window list changed on disk is followed. The chat id the door named is not used: the caller's own id is what
	 * the engine sees in the session header.
	 */
	private void declareTheCallersWindow(String callerId, String root, String window, String cwd) {
		org.jawata.mcp.access.SessionFolders sessions = this.getToolRegistry().sessionFolders();
		if (!callerId.equals(org.jawata.mcp.execution.HireRegistry.shared().rootOf(callerId))
				|| (sessions.isDeclared(callerId) && !sessions.isDeclaredByCall(callerId))) {
			return;
		}
		declareWindowOf(callerId, window, cwd == null ? null : java.nio.file.Path.of(cwd), java.util.List.of());
		sessions.noteDeclaredByCall(callerId);
	}

	/** What a face may hold of this engine: the one entry into the tools, its state and settings, and where its MCP face listens. */
	public EngineApi api() {
		return new EngineApi() {
			@Override
			public ToolCalls tools() {
				return getToolRegistry();
			}

			@Override
			public SeatSettings seats() {
				return org.jawata.mcp.execution.SeatSettingsService.forEngine(settings(), tools());
			}

			@Override
			public org.jawata.mcp.learn.ProjectRecord projectRecord() {
				return JawataEngine.this.projectRecord;
			}

			@Override
			public void declareWindow(String chatSession, String window, java.nio.file.Path cwd, java.util.List<java.nio.file.Path> extra) {
				JawataEngine.this.declareWindowOf(chatSession, window, cwd, extra);
			}

			@Override
			public void forgetWindow(String chatSession) {
				JawataEngine.this.getToolRegistry().sessionFolders().forget(chatSession);
			}

			@Override
			public EngineState state() {
				return EngineState.current();
			}

			@Override
			public org.jawata.spi.host.PersonChannel person() {
				return JawataEngine.this.host().person();
			}

			@Override
			public org.jawata.spi.host.EngineSettings settings() {
				return JawataEngine.this.host().settings();
			}

			@Override
			public org.jawata.spi.host.HostCapabilities host() {
				return JawataEngine.this.host().capabilities();
			}

			@Override
			public java.util.function.Function<String, org.jawata.mcp.execution.SelfEndpoint.Door> doorSource() {
				return JawataEngine.this.doorSource();
			}

			@Override
			public java.util.Optional<org.jawata.spi.host.McpEndpoint> mcp() {
				org.jawata.mcp.execution.SelfEndpoint self = selfEndpoint();
				return self == null ? java.util.Optional.empty()
						: java.util.Optional.of(new org.jawata.spi.host.McpEndpoint(java.net.URI.create(self.url()),
								java.util.Optional.ofNullable(self.token())));
			}
		};
	}

	/**
	 * Builds the engine for a host and assembles it: the one door a host needs (Sprint 28k, Stage 8; ledger 28k-C7-4). The engine
	 * makes its own change cache and its own registry of debug sessions, which no host has a say in.
	 *
	 * @param host everything only the host knows
	 * @return the assembled engine, not yet started
	 */
	public static JawataEngine assemble(EngineHost host) {
		JawataEngine engine = new JawataEngine(host, new RefactoringChangeCache(), new RuntimeSessionRegistry());
		engine.assemble();
		return engine;
	}

	/**
	 * Starts the engine: it says who it is to the other residents on the machine, then tells the faces that plugged into it that it
	 * runs. The identity goes first, because the first message a client sends must not race the workspace load it describes.
	 */
	public void start() {
		installWorkspaceIdentity();
		whiteboard.started(api());
		startSeatScheduler();
	}

	/**
	 * The seat scheduler of this engine, kept so that {@link #stop()} can end it. Sprint 28h S12 (D29 category C): the schedules the studio's
	 * runner kept in Rust run here, each firing a hire through the engine's own tool door.
	 */
	private volatile org.jawata.mcp.execution.SeatScheduler seatScheduler;

	/**
	 * The folder of seat files {@code jawata.agent.seatsDir} names, asked of the settings at each call so a setting changed since is seen.
	 * The scheduler and the prompt list read the same folder through this one question.
	 */
	java.util.Optional<Path> seatsFolder() {
		return host().settings().get(org.jawata.mcp.execution.ScheduledHires.SEATS_SETTING).map(String::trim)
			.filter(folder -> !folder.isEmpty()).map(Path::of);
	}

	/**
	 * Starts the schedules of the seat files in the folder {@code jawata.agent.seatsDir} names. With no folder set, or no workspace folder to
	 * run a hire in, nothing is scheduled and the log says which, so a silence is never mistaken for a schedule that ran.
	 */
	void startSeatScheduler() {
		java.util.Optional<Path> folder = seatsFolder();
		if (folder.isEmpty()) {
			log.info("No seats folder is set ({}), so no seat is scheduled", org.jawata.mcp.execution.ScheduledHires.SEATS_SETTING);
			return;
		}
		// A folder that does not exist needs no guard here: ScheduledHires reports a folder it cannot list, by name, and starts nothing.
		Path seats = folder.get();
		java.util.Optional<Path> workingDirectory = host().directories().workspaceRoot();
		if (workingDirectory.isEmpty()) {
			log.warn("The host gave the engine no workspace folder to run a hire in, so no seat is scheduled");
			return;
		}
		seatScheduler = org.jawata.mcp.execution.ScheduledHires.start(seats, workingDirectory.get(), getToolRegistry()).orElse(null);
	}

	/**
	 * Serves the engine's protocol on a transport until the transport is closed, and keeps the transport as the engine's active one
	 * meanwhile so {@link #stop()} can end it. The host opens and closes the transport; the engine owns what is said over it, which is
	 * why no host needs the protocol package.
	 *
	 * @param transport the listener to run
	 * @throws Exception when the transport fails to run
	 */
	public void serve(Transport transport) throws Exception {
		setActiveTransport(transport);
		if (transport instanceof org.jawata.mcp.transport.HttpTransport http) {
			// Heard of every face attached now and of each that attaches later, so the order of the listener and the face does not matter.
			whiteboard.whenFaceAttaches(face -> {
				if (face instanceof RoutedFace routed) {
					http.mount(routed.path(), routed.handler());
					log.info("Face '{}' answers on {}", face.name(), routed.path());
				}
			});
		}
		try {
			transport.run(getProtocolHandler()::processMessage);
		} finally {
			setActiveTransport(null);
		}
	}

	/**
	 * Ends what the engine started and no host holds: the reconciliation of embeddings, the daily copy of the store, the listener and
	 * the store itself. What the host started (its workspace watcher, the services it registered) is the host's to end.
	 *
	 * <p>The reconciliation loop observes its interrupt between passes, so a bounded join gives a pass in flight a moment to
	 * notice; if it does not, the store closes under it and that pass's last write fails with a caught exception. That is safe
	 * rather than clean: every row committed before the close persists, so the next start resumes from a smaller delta. The
	 * schedule is interrupted and not joined: a copy in progress is the store's own, which finishes or fails on its own, and a
	 * partial copy fails its read-back at the next start and is removed.</p>
	 */
	public void stop() {
		// a process-wide supplier left behind answers for a workspace that is gone (the stored lesson on JawataEngine#stop)
		org.jawata.mcp.access.BrainAccess.publish(null, null);
		org.jawata.mcp.access.BrainAccess.registerSessionWorkspaces(null);
		Thread backfill = getEmbeddingBackfillThread();
		if (backfill != null) {
			backfill.interrupt();
			try {
				backfill.join(2000); // a moment, not the whole pass
			} catch (InterruptedException ie) {
				Thread.currentThread().interrupt();
			}
			setEmbeddingBackfillThread(null);
		}
		Thread warmUp = recallWarmUpThread;
		if (warmUp != null) {
			warmUp.interrupt();
			try {
				warmUp.join(2000); // a load in flight finishes in about half a second; a moment, not the whole warm-up
			} catch (InterruptedException ie) {
				Thread.currentThread().interrupt();
			}
			recallWarmUpThread = null;
		}
		Thread backupSchedule = getScheduledBackupThread();
		if (backupSchedule != null) {
			backupSchedule.interrupt();
			setScheduledBackupThread(null);
		}
		org.jawata.mcp.execution.SeatScheduler seats = seatScheduler;
		if (seats != null) {
			seats.close(); // interrupts the loop and does not wait for a hire in flight
			seatScheduler = null;
		}
		removeWorkspaceIdentity();
		Transport transport = getActiveTransport();
		if (transport != null) {
			transport.close();
		}
		ExperienceStore store = getExperienceStore();
		if (store != null) {
			store.close();
			setExperienceStore(null);
		}
	}

	/**
	 * Sprint 28a (D11): who this server is, readable before anything loads. What the host declares about its workspace names the
	 * server and the roots it was configured with; the live supplier reads the host's open projects once there are any, and while the
	 * load runs it returns empty so the declared list keeps answering. A failure here never stops the engine: identity is a courtesy
	 * layer.
	 */
	private void installWorkspaceIdentity() {
		try {
			org.jawata.spi.host.EngineDirectories directories = host.directories();
			directories.declared().ifPresent(declared -> org.jawata.mcp.models.WorkspaceIdentity.install(declared.name(),
					declared.projects()));
			// mcp#27 stage 1: the other residents on this machine, read from the registry studio publishes beside the workspace
			// directories. A SUPPLIER rather than a snapshot, because residents start and stop while this one runs.
			final Path identityDataDir = directories.dataDir().orElse(null);
			// Stage 8 (contract §14.1): the engines running inside an IDE leave a note where studio's default data folder is, which the
			// settings can move for a test or for a machine whose cache folder is elsewhere.
			final Path engineNotesDir = host.settings().get(SettingKeys.ENGINE_NOTES_DIR.name()).filter(dir -> !dir.isBlank())
					.map(Path::of).orElseGet(org.jawata.mcp.models.EngineNotes::defaultDir);
			org.jawata.mcp.models.WorkspaceIdentity.installSiblings(() -> org.jawata.mcp.models.SiblingRegistry
					.around(identityDataDir, engineNotesDir, org.jawata.mcp.models.WorkspaceIdentity.name()));
			// mcp#27 stage 1: and ASK them. One HttpClient for the process: building one per miss would create a connection pool and
			// two threads each time, on the path that is already the slow one.
			final java.net.http.HttpClient peekClient = java.net.http.HttpClient.newBuilder()
					.connectTimeout(java.time.Duration.ofMillis(500)).build();
			org.jawata.mcp.models.WorkspaceIdentity.installPeek(fqn -> org.jawata.mcp.models.SiblingPeek.sweep(fqn,
					org.jawata.mcp.models.SiblingRegistry.around(identityDataDir, engineNotesDir,
							org.jawata.mcp.models.WorkspaceIdentity.name()),
					peekClient));
			// Row 28hb-255: and a call that changes no code is passed on to the sibling whose project holds the file it names
			org.jawata.mcp.models.SiblingPassOn.install(() -> org.jawata.mcp.models.SiblingRegistry.around(identityDataDir, engineNotesDir,
					org.jawata.mcp.models.WorkspaceIdentity.name()), peekClient);
			org.jawata.mcp.models.WorkspaceIdentity.installLiveKeys(() -> host.workspace().folders().stream()
					.map(org.jawata.spi.host.HostWorkspace.ProjectFolder::name).toList());
			// mcp#32: the declared list covers the LOADING window only. Once the load has terminally failed, the identity says so
			// instead of naming projects this server does not have.
			org.jawata.mcp.models.WorkspaceIdentity.installLoadFailure(() -> EngineState.current()
					.loading() == ProjectLoadingState.FAILED ? EngineState.current().loadingError() : null);
			// mcp#65: and the other end of the same window. The question is "has the load FINISHED", not "is it running": the
			// handshake window, the first message every client sends, runs with the state still NOT_LOADED.
			org.jawata.mcp.models.WorkspaceIdentity
					.installLoadPending(() -> EngineState.current().loading().loadPending());
		} catch (RuntimeException e) {
			log.warn("Workspace identity not installed: {}", e.getMessage());
		}
	}

	/**
	 * Takes back what {@link #installWorkspaceIdentity()} put on the process-wide identity: the name, the roots and the five checks. They
	 * read this engine's host and state, so one left behind after the engine stops answers for an engine that is gone (a later engine,
	 * or a test in the same JVM, would be told "STILL LOADING" by a check about a workspace that no longer exists).
	 */
	private void removeWorkspaceIdentity() {
		org.jawata.mcp.models.WorkspaceIdentity.install(null, java.util.List.of());
		org.jawata.mcp.models.WorkspaceIdentity.installLiveKeys(null);
		org.jawata.mcp.models.WorkspaceIdentity.installLoadFailure(null);
		org.jawata.mcp.models.WorkspaceIdentity.installLoadPending(null);
		org.jawata.mcp.models.WorkspaceIdentity.installSiblings(null);
		org.jawata.mcp.models.WorkspaceIdentity.installPeek(null);
		org.jawata.mcp.models.SiblingPassOn.install(null, null);
	}

	public void assemble() {
		// E18: the engine's readers ask the host, and this is the one place that tells
		// them which host that is.
		org.jawata.mcp.engine.EngineEnvironment.hostedBy(host().settings(), host().directories());
		// The JDT-manipulation config is Java's: the Java provider sets it up when it is handed its host (JavaProvider#bindHost).
		setToolRegistry(new ToolRegistry());
		// Sprint 21 (v2.0): open the workspace-scoped experience store before
		// registering
		// tools, so store-backed tools + the ExperienceAdvisor can be wired with it.
		// Sprint 21a (item B): a store that cannot open read-write (e.g. written by a
		// NEWER
		// resident) must not kill the server — degrade to in-memory and say so.
		setExperienceStore(openExperienceStore());
		registerTools();
		// The person wins the debugger: when they start a debug launch of their own, every session the agent holds ends.
		host().instruments().debugTurn().onPersonStartsDebugging(getRuntimeSessions()::closeAll);

		// v3.2.1 (dogfood #1): while the store is degraded, EVERY answer says so.
		if (getExperienceStore() instanceof org.jawata.mcp.knowledge.RecoveringExperienceStore r) {
			getToolRegistry().setStoreNotice(r::degradedNotice);
		}
		// Sprint 28h S14 (D23): the dispatch reads the rules lane. An accepted rule labelled tool:<name> rides every answer of that tool.
		getToolRegistry().setRuleStore(this::getExperienceStore);

		// Sprint 28b D1: the sanitized field recording — file-based (append-only
		// JSONL under <workspace>/field/), independent of the store, so it works
		// in the degraded branch too. Shapes, never content: every value crosses
		// the Token whitelist. Studio reads the same file and folds it itself.
		org.jawata.mcp.field.ClientDirectory clientDirectory = new org.jawata.mcp.field.ClientDirectory();
		String bundleVersion = null;
		org.osgi.framework.Bundle bundle = org.osgi.framework.FrameworkUtil.getBundle(JawataEngine.class);
		if (bundle != null) {
			bundleVersion = bundle.getVersion().toString();
		}
		org.jawata.mcp.field.FieldRecorder fieldRecorder = new org.jawata.mcp.field.FieldRecorder(
				new org.jawata.mcp.field.FieldPile(this.host().directories().fieldDir()), clientDirectory,
				bundleVersion);

		// Sprint 26: the event tap — every tool outcome becomes a learner
		// label as a side effect of the call (D7: training is a side effect
		// of use). Rides the store's H2 file; a non-H2 (degraded) store means
		// ledger-only tapping, stated in the log.
		org.jawata.mcp.learn.ServerChecks listChecks = null;
		if (getExperienceStore() instanceof org.jawata.mcp.knowledge.H2ExperienceStore h2) {
			// Sprint 28g S16: a FIELD rather than a local, because `hire` needs the same
			// journal
			// and is registered in another method. It stays NULL on the degraded path,
			// which is
			// the condition this `if` already expresses — and `hire` reports that absence
			// rather
			// than disappearing from the published tool list, where no client could see it.
			setLearnerEvents(new org.jawata.mcp.knowledge.LearnerEventStore(h2));
			org.jawata.mcp.learn.SessionLedger sessionLedger = new org.jawata.mcp.learn.SessionLedger();
			org.jawata.mcp.learn.EventTap eventTap = new org.jawata.mcp.learn.EventTap(sessionLedger,
					getLearnerEvents());
			// Sprint 26a D2: the experience loop's selective capture lane —
			// outcome-bearing events (a mutate's compile result, a tool error) →
			// tool_experience, read back by the baseline retriever (Stage 2).
			org.jawata.mcp.knowledge.ToolExperienceStore toolExperienceStore = new org.jawata.mcp.knowledge.ToolExperienceStore(
					h2);
			org.jawata.mcp.learn.ToolExperienceRecorder toolExperienceRecorder = new org.jawata.mcp.learn.ToolExperienceRecorder(
					toolExperienceStore);
			eventTap.setToolExperienceRecorder(toolExperienceRecorder);
			// Sprint 28b D1: the field recording rides the same tap.
			eventTap.setFieldRecorder(fieldRecorder);
			// Sprint 28c D14 (v13): the origin stamp rides it too — the tap is
			// the one place that has the session id, and the directory is the
			// one place that knows what client that session declared. The store
			// receives the closed-vocabulary token's value, never a raw name.
			final org.jawata.mcp.knowledge.ExperienceStore stampTarget = getExperienceStore();
			eventTap.setOriginStamper((sessionId, entryId) -> stampTarget.setOriginClient(entryId,
					clientDirectory.clientOf(sessionId).value()));
			// Sprint 27 D6: the quality ledger — every counter advances as a side
			// effect of normal use, which is the only way Sprint 33 gets evidence
			// nobody had to remember to collect. Installed on all four producers
			// here, in one place, so no surface can be shipped uncounted.
			org.jawata.mcp.knowledge.QualityLedger qualityLedger = new org.jawata.mcp.knowledge.QualityLedger(h2);
			getToolRegistry().setQualityLedger(qualityLedger);
			toolExperienceRecorder.setQualityLedger(qualityLedger, getToolRegistry().precedentLedger());
			if (getExperienceAdvisor() != null) {
				// Sprint 27a D2: the fourth producer. Without this the pre-advice
				// surface reaches the agent uncounted — built, wired, and
				// invisible to the honesty surface, which is the shape this
				// ledger exists to prevent.
				getExperienceAdvisor().setQualityLedger(qualityLedger);
			}
			if (getExperienceTool() != null) {
				getExperienceTool().setQualityLedger(qualityLedger);
				// Sprint 28h S14 (D23): a rule labelled tool:<name> is asked for by that tool, so the sweep of dead labels needs the names.
				getExperienceTool().setToolNames(getToolRegistry()::getToolNames);
				// Sprint 28c D9: the lane a declared shell-fallback goes to. Wired
				// in the SAME block as the ledger and for the same reason — an
				// unwired collaborator here would make the fallback verb refuse
				// every declaration, which the hook would see as an outage.
				getExperienceTool().setToolExperienceStore(toolExperienceStore);
				// Sprint 28g S21: the transcript lane, installed here for the same reason as
				// the
				// tool lane above. A resident without it answers every call that names the lane
				// with "not installed" and refuses to store a turn: said, never silent.
				org.jawata.mcp.knowledge.TranscriptStore transcripts = new org.jawata.mcp.knowledge.TranscriptStore(h2);
				getExperienceTool().setTranscriptStore(transcripts);
				// Sprint 28i 3.1b: the same store gives the completion door the words he typed.
				org.jawata.mcp.agent.CompletionDoor.installStore(() -> transcripts);
				org.jawata.mcp.agent.CompletionDoor.installModelLoader();
			} else {
				// registerTools() runs above, so this cannot happen today — and if
				// a reordering ever makes it happen, the symptom would be a quality
				// block that stays empty and reads like "nothing has happened yet".
				// Say it instead.
				log.error("Quality ledger NOT wired to the experience tool — the recall"
						+ " surfaces will not be counted and stats will show no quality block");
			}
			// Sprint 27 D3: the seam swap this interface was built for — the
			// semantic retriever gathers keyword ∪ meaning-near captures. The
			// identity/advisory split lives at the choke (IdentityMatch); a
			// broken embedder degrades this to exactly the keyword baseline.
			getToolRegistry().setPrecedentRetriever(new org.jawata.mcp.learn.EmbeddingPrecedentRetriever(
					toolExperienceStore, new org.jawata.mcp.knowledge.EmbeddingIndex(h2,
							org.jawata.mcp.knowledge.EmbeddingService.shared())));
			// v3.4.1: EMBED WHAT IS ALREADY THERE. Entries written from now on are
			// embedded as they are stored, but a store that predates this build —
			// which is every real one — holds thousands of rows with no vector, and
			// meaning-based recall simply cannot see them. v3.4.0 shipped with this
			// call existing, tested, and made by nobody: recall by meaning was
			// therefore inert on every corpus that mattered.
			//
			// Bounded and on a daemon thread: embedding ~2000 entries takes minutes,
			// and start-up must not wait for it. Each pass takes a batch and the
			// next start takes the next, so a large store converges over a few
			// restarts while staying keyword-reachable throughout.
			startEmbeddingBackfill(h2);
			// REL44-8 (cold start): the first recall after a restart built the corpus, read
			// the
			// vectors and loaded the embedder while the hook waited — ~710 ms on a
			// 10,189-row
			// store, against a 200 ms budget. Build them here, off the serving path.
			startRecallWarmUp();
			// Sprint 28g S13-9: the daily copy. Harald, 2026-10-14: "it should make backups
			// every day" — on that day the newest copy was a month old, because copies were
			// only ever taken before a destructive verb.
			startScheduledBackups(h2);
			// Sprint 26a D3b: the deterministic architect-involvement gate — the
			// rule that replaces the retired edit-switch model.
			getToolRegistry().setArchitectGate(
					new org.jawata.mcp.learn.ArchitectGate(org.jawata.mcp.learn.ArchitectGate.DEFAULT_LOC_THRESHOLD));
			getToolRegistry().setEventTap(eventTap);
			// D4/D5/D3: the server-side lane — defects file into the store.
			org.jawata.mcp.learn.ServerChecks serverChecks = new org.jawata.mcp.learn.ServerChecks(getLearnerEvents(),
					(summary, details) -> {
						try {
							this.getExperienceStore().put(org.jawata.mcp.knowledge.SymbolFact
									.of("defect", summary + " — " + details, org.jawata.mcp.knowledge.Confidence.HIGH)
									.build());
						} catch (Exception e) {
							log.error("DEFECT FILING FAILED — the relax label is now" + " unaccompanied: {}", summary,
									e);
						}
					}, org.jawata.mcp.change.OperationRegistry.theRegistry(), this.planLedger);
			getToolRegistry().setServerChecks(serverChecks);
			listChecks = serverChecks;
			sessionLedger.setEvictionListener(serverChecks::onSessionEvicted);
			// Sprint 26a D4 / v3.3.1: the edit-switch model is RETIRED and its
			// reporting kinds (train|learner_status|observe_edit) are GONE with the
			// /train command, so the experience tool no longer needs the capture
			// lane. The deterministic architect gate + the experience loop replace
			// the model; the loop's own capture wiring is below, unaffected.
			// D1: the automatic architect — detectors bound to the quality
			// tool's own single-file path (no second detector surface).
			getToolRegistry().setWatchEngine(new org.jawata.mcp.learn.WatchEngine((kind, filePath) -> {
				com.fasterxml.jackson.databind.node.ObjectNode args = new com.fasterxml.jackson.databind.ObjectMapper()
						.createObjectNode();
				args.put("kind", kind);
				args.put("filePath", filePath);
				return this.getFindQualityIssueTool().execute(args);
			}, getLearnerEvents()));
			log.info("Learner event tap + watch engine wired");
		} else {
			org.jawata.mcp.learn.EventTap degradedTap = new org.jawata.mcp.learn.EventTap(
					new org.jawata.mcp.learn.SessionLedger(), null);
			// Sprint 28b D1: the field recording is file-based and survives a
			// degraded store — the utilization signal must not vanish with H2.
			degradedTap.setFieldRecorder(fieldRecorder);
			getToolRegistry().setEventTap(degradedTap);
			log.warn("Learner event tap running LEDGER-ONLY — no persistent store"
					+ " (degraded experience store); the label stream is not persisted");
		}

		// Initialize protocol handler
		setProtocolHandler(new McpProtocolHandler(getToolRegistry()));
		// Sprint 28b D1: session → client attribution for the field recording.
		getProtocolHandler().setClientDirectory(clientDirectory);
		// 28h-bugfixes 2b_1 M7: a hired session's tools/list holds only its role's tools and its step's gate; null on a degraded store, where the checks of the call are not built either
		getProtocolHandler().setToolListChecks(listChecks);
		// Sprint 28h S14 (D21): the seats of the folder the scheduler reads are offered as MCP prompts. The folder is asked for on every call.
		getProtocolHandler().setPromptSource(new org.jawata.mcp.execution.SeatPrompts(this::seatsFolder));
		// 28hb-292, step E5b: a tools/call that carries its caller's window in _meta declares that caller's session, as session/new declares a chat's
		getProtocolHandler().setCallWindowDeclaration(this::declareTheCallersWindow);

		log.info("Registered {} tools; the rest arrive with the languages", getToolRegistry().getToolCount());

		// The check that every tool has fed its operations into the registry (the cure table, the coverage declaration) runs when the
		// language the host serves has bound and published its tools: verifyPublishedSurface().
	}

	/**
	 * Sprint 27a D5 (Stage 3b) — the STARTUP RECONCILIATION.
	 *
	 * <p>
	 * It embeds a batch, then the next, then the next, until the delta is ZERO —
	 * every row that lacks a current-identity vector has one. It does not embed one
	 * batch and stop: that left a store larger than the batch permanently
	 * part-embedded (the live store sat at 1,037 of 2,080 all day, with three
	 * frozen calibration entries in the unreachable half), and it is a prerequisite
	 * for Stage 4, where bumping the embedder identity invalidates every vector — a
	 * one-batch cap would leave the store WORSE than before the bump.
	 * </p>
	 *
	 * <p>
	 * Resumable by construction: each row is written as it is embedded (Harald's
	 * design), so an interrupted run leaves a smaller delta for the next start
	 * rather than losing work. Scale was never the constraint — one user's store —
	 * so the batch is a unit of work, not a stopping condition.
	 * </p>
	 *
	 * <p>
	 * Two ways it ends, both clean: {@code backfill} returns 0 (the delta is closed
	 * — it does NOT then spin re-checking an empty delta), or the thread is
	 * interrupted at shutdown. It stays a MIN_PRIORITY daemon off the start-up
	 * path, so the resident answers {@code initialize} immediately while this runs.
	 * </p>
	 */
	/**
	 * The reconciliation loop itself, extracted so it can be DRIVEN by a test
	 * rather than only reasoned about inside a daemon thread.
	 *
	 * <p>
	 * Embeds batch after batch until {@code backfill} returns 0 — the delta is
	 * closed — or {@code interrupted} becomes true. It never spins on an empty
	 * delta: {@code backfill} returning 0 IS the loop's exit, not a condition it
	 * re-polls. Returns the total embedded.
	 * </p>
	 *
	 * @param interrupted checked before each pass; {@code true} ends the loop with
	 *                    a clean partial (shutdown), by construction resumable
	 *                    since each row was persisted as it embedded
	 */
	public static int reconcileEmbeddings(org.jawata.mcp.knowledge.EmbeddingIndex index, int batch,
			java.util.function.BooleanSupplier interrupted) {
		// Sprint 28f Stage 3: the loop MOVED to EmbeddingIndex.drain and this forwards.
		// It is not a tidy-up. The stage has to drain at four WRITE paths inside the
		// knowledge layer, and they cannot reach a static on the application without
		// depending upward — so the choice was one loop on the index, or a second copy
		// beside this one. The second copy is the shape that has already cost this
		// repository five duplicate type lookups and six duplicate nested-type
		// searches,
		// each fixed only where somebody happened to look.
		//
		// This signature is kept because tests drive it by name; what changes is that
		// there is now one implementation under it. drain() ALSO checks
		// remainingUnembedded(), so it can tell "converged" from "the backfill is
		// skipping rows it cannot embed" — a distinction this loop could not make,
		// because both looked like backfill returning 0.
		return index.drain(batch, interrupted);
	}

	/**
	 * Stage 6 (C6 F3): the -1 "could not look" sentinel renders as "unknown" in the
	 * coverage log, matching the stats block.
	 */
	static String coverageFigure(long count) {
		return count < 0 ? "unknown" : String.valueOf(count);
	}
}