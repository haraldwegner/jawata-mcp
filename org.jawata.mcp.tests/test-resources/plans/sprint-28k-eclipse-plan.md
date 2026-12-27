# Sprint 28k — jawata in Eclipse — actionable plan


> **AMENDMENT 1, 2026-10-28 — SIGNED by him the same day ("Amendment 1 -> Sign off"). Stages 13b, 13c and 22b may start; the order is the agent's ("as makes sense"). His ruling on D7: Eclipse's own Terminal is not accepted (he cannot type into it; the Eclipse terminal plug-in is ugly); he wants a terminal like VS Code's. Stage 13c is therefore a design-and-build of a terminal of ours, not a look at Eclipse's.** Before the signature it read: written, NOT signed. Stages 13b (D14 comment callouts), 13c (D7 rendering
> look) and 22b (D13 commit drafts) carry his three additional requirements, from the spec's Amendment 1.
> None of them starts before he signs that amendment. Nothing else in this plan changes.
> **His answers to the amendment's open points, 2026-10-28 (not a signature):** the terminal: Eclipse's own Terminal is not enough, he cannot write in it, it is output only (Risks row 7 applies: the terminal of D7 must be one he can type into; he has not yet named one); the commit-draft prompt: asked back what the question means; the order of the stages: as makes sense (the agent's call); what "nicely rendered" means: not answered.

> **His rulings, 2026-10-28 (typed in the chat):** (1) the release ask of Stage 25 (studio S20 release, `jawata-chat` push, engine patch if needed) was delegated back to 28k and is not on the critical path yet. (2) Stage 27: when 28k has nothing left to do because it depends on 28h, 28k hands over; the line in the 28h spec is that hand-over. (3) 21.13 / decision A (a debug note in the chat): delegated to 28i, shown in the chat itself there; 28k adds no note kind to `jawata-chat`. (4) 21.15 / decision C (the live turn): confirmed by him ("Yes"): one run is allowed, it costs nothing under his subscription. (6) Decisions 28k-A16-9, 28k-A16-10 and 28k-A17-3, all as recommended ("OK, all as recommended", 2026-10-28): contract tests fetched from the engine's release tag; the engine's tools folder shipped so `run_tests` works in Eclipse; the preference page hides the launcher-set and experiment settings (`jawata.dist.root`, `jawata.workspace.root`, `jawata.embed.symptoms`), which is a change to spec D5's "every setting" wording and a code change still to be made; machine-wide settings stay per-workspace. (5a) D13, the commit draft: short first line, a few lines of detail, not endless detail of everything (his words: "Short first line. Some details. But not endless detailing everything"). (5b) D7, the terminal: he asks for nice graphical rendering, not a bare VT100 look. (5) D10 detail: the question comes at the first chat open, as built; this is a plug-in, a question at Eclipse start is not wanted.

> **AMENDMENT 3, 2026-11-09 — SIGNED by him 2026-11-09 (GATE 1: his prompt starting the second agent on Stages 25c to 25h is his signature) (spec: Amendment 3; designs: `ARCHITECTURE-28k-studio-in-eclipse.md`, `28k-CR3-ux-report.md`).** The studio's functions in Eclipse: Stages 25c to 25n and a rewritten 25b. **New branch:** the 28k branch is merged, so this work goes on `sprint-28k-cr3` (Stage 25c). **A second agent can run it beside 28h:** Stages 25c to 25h build only from committed code and touch none of 28h's files. **28k changes nothing in `jawata-studio`** (his word, 2026-11-09: *"WHat changes to studio in 28k? this is Eclipse only"*). **His rulings of 2026-11-09: the screens are React (D17), seats are sealed in the plug-in with on, off and brain as Eclipse preferences (D15), no top-level menu.** **28h's updates are merged in once 28h has been released (Stage 25i), and nothing that needs them starts before that.** About 14 days by estimate; about 7.5 of them (25c to 25h) can start at once.

## 1. Management summary

**The task, his words (2026-09-11):** *"Make an eclipse plugin with full integration here. Use Eclipse
built-in jdt, own chat (webview test was fine) and use the instruments from eclipse."* And 2026-10-21:
*"28k can be done in parallel. We can there add the chat client for acp agents as Eclipse RCP plugin …
jawata can - the other way round plug into the Eclipse jdt and language server and even use the tools in
Eclipse (profiler debugger as well) … How to use that archtitecture wise and what project / module
structure do we need?"*

**Context.** The signed spec is `jawata-enterprise/docs/sprints/jawata-mcp/sprint-28k-eclipse.md`
(GATE 1, 2026-10-23), and the signed design this plan is written against is
`ARCHITECTURE-engine-hosting-contract.md` (revision 2a) in the same folder. First the engine in
`jawata-mcp` is cut along that contract in 22 small reversible steps and released headless, unchanged
for every client; then a new repository `jawata-eclipse` gives the same engine a second home inside
Eclipse, with the 28i chat as its window, and studio learns to show Eclipse workspaces and to read
IntelliJ projects.

**Words used here, defined once.** JDT = Eclipse's Java Development Tools (its Java compiler and model).
MCP = Model Context Protocol, how an agent calls jawata's tools. ACP = Agent Client Protocol, how the chat
talks to a coding agent. SPI = service provider interface, the interfaces a host or a language provider
implements. OSGi = the module system Eclipse and jawata run on; a bundle is one module. DS = OSGi
Declarative Services (how a bundle starts a component). Tycho = the Maven plug-in that builds Eclipse
plug-ins. p2 = Eclipse's install and update mechanism; an update site is a p2 repository. EPP = Eclipse's
downloadable packages (here the "Java" and "RCP" downloads of Eclipse 4.41). PDE = Eclipse's plug-in
development tooling; a PDE test runs inside a real Eclipse. RCP = Rich Client Platform. JDWP / JDI = the
Java debug wire protocol and the debugger interface jawata's own debugger uses; JFR = Java Flight Recorder,
which jawata's profiler reads. Xvfb = a virtual screen in memory: Eclipse windows in tests open there,
never on his desktop. WikiText = Mylyn WikiText, Eclipse's Markdown viewer. EGit = Eclipse's git client; its Staging view holds the
commit box. CriticMarkup = plain-text marks for comments and edits inside a Markdown file. **Auditor** = a fresh-context
agent that checks a checkpoint against the exact governing text. **Architect** = the jawata architect seat
(`/refactor`), which asks at each checkpoint whether the change is a design fix or a bandage. **ux seat**
(`/ux`) = the seat that looks at a changed screen as its user. **E2E gate** = this sprint's end-to-end
check list, run through the product's own front door against the built artifact; every stage adds one
promise to it and every later checkpoint re-runs all of them. **Ladder** = one test, then its class,
then its package or shard, then the whole suite. E1–E22, W1–W7, S1–S4 and R1–R13 are the contract's step
and rule numbers (contract §17 and §9).

### Stages at a glance (days are the editor's estimates, not measurements)

| Stage | Ships | Gate that can fail | Est. days |
|---|---|---|---|
| 0 | baseline of `jawata-mcp`, `jawata-chat`, `jawata-studio`; the E2E gate with its first promise | full suite of `jawata-mcp` not green, or `toolCount` ≠ 44 on the built dist | 0.5 |
| 1 | E1–E6: bundle `org.jawata.spi`; the reconciler as a neutral port | R10 ≠ 0; the engine still reaches workspace-building code through the sync; suite red | 1 |
| 2 | E7–E8: the change lifecycle takes a neutral `ChangeContext`; the provider SPI and `JavaProvider` | refactoring suites or parity goldens not byte-identical | 1 |
| 3 | E9–E10: memory's anchors and the test runner's classpath come from the Java provider | R11 / R12 for memory and the runner not 0 | 1 |
| 4 | E11–E12: the lifecycle in its own Java-free package; one tool producer asking the provider | the 44 published names or schemas change | 1 |
| 5 | E13–E17: load state, Java binding, JDT setup, transport lifecycle, settings and directories | READY line or exit codes 13 / 70 change; `System.exit` still in the engine | 1.5 |
| 6 | E18–E20: `JawataEngine`, the one entry `ToolCalls`, the plug-in slot for faces and languages, `ModelLookup` | a fake face cannot attach and call a tool; engine not "loading" until the Java provider binds | 1.5 |
| 7 | E21–E22: the headless host in bundle `org.jawata.resident`; the engine API exported | any of R1–R5, R10–R12 ≠ 0; boot smoke fails | 1 |
| 8 | the contract tests, the stand-in provider with no Java, the purity scan, Eclipse notes read by the sibling mechanism | the stand-in provider does not start the engine without Java; a stale note is connected to | 1 |
| 9 | D1 release gate: front door on the built dist, as-built architect run for D1, **release ask** | any D1 clause without a front-door result; a new member called only by tests | 0.5 |
| 10 | the headless release (**his word**) | his release rule's gates | 0.25 |
| 11 | dogfood the release in anger; patch on his word; implementation audit | the implementation audit refuses a D1 body clause | 0.5 |
| 12 | the fifteen 28i rows in `jawata-chat` (runs beside 1–9) | a row neither closed by a test nor re-homed by his word | 2 |
| 13 | `jawata-eclipse`: repository, licence, Tycho build, update site; WikiText; the terminal on Linux (beside 1–9) | WikiText does not render the specs' tables (**his decision**); no terminal in a download | 1 |
| 13b | D14 (Amendment 1): comment callouts in the Markdown reader, written with two commands (beside 1–9) | a comment, an addition or a removal missing as a callout; accept, reject or resolve changing more than the touched mark; WikiText cannot carry the callouts (**his decision**) | 1.5 |
| 13c | D7 (Amendment 1): the terminal's rendering, shown beside his own (beside 1–9) | his judgement of the rendering (**his look**); no code of ours before it | 0.25 |
| 14 | studio reads IntelliJ projects (S4) (beside 1–9) | an IntelliJ fixture loads without its modules | 1 |
| 15 | W1: the released engine inside the plug-in's build | the p2 repository ships a forbidden bundle (R8); an engine bundle does not resolve on Eclipse 4.41 | 1 |
| 16 | W2 + W5: the Eclipse host's read side, the Java binding, and the note for studio | a setting file changes during a read-only full tool run; `toolCount` ≠ 44 in Eclipse | 2.5 |
| 17 | D5: settings in Eclipse's preferences; no key | a setting the engine reads is missing from the preference pages; a key is asked | 0.5 |
| 18 | W3: writes, Edit › Undo, refusal over unsaved text | an accepted refactoring needs more than one Undo; an unsaved edit is overwritten | 1.5 |
| 19 | W4: tests, debugger, profiler in the background; "Run for jawata" | a window takes focus; two debuggers attach; the person's run configuration changes on disk | 2 |
| 20 | S1–S3: studio and the tray show Eclipse workspaces, no switch | a switch on an Eclipse row; studio deletes a note | 1.5 |
| 21 | W6: the chat in Eclipse | a recorded session plays differently; Claude does not reach a jawata tool | 2.5 |
| 22 | W7: Import VS Code workspace | imported projects differ from importing the folders by hand | 0.5 |
| 22b | D13 (Amendment 1): asked in the chat, the agent's commit draft lands in EGit, nothing is committed or pushed (after Stage 21) | a commit or push made; a draft with an AI trailer accepted; the tool count changes from 44; a route that needs EGit internals (**his decision**) | 1 |
| 23 | D10: the chat as ONE view that opens in the middle or in a side panel by preference, asks once at first opening, and continues the last conversation (**his pick, 2026-10-28**) | the view does not open where chosen, or the last conversation is not reopened | 0.5 |
| 24 | D11: every OS (**his Windows and macOS sessions**) | an install or the chat turn fails on any OS | 0.5 + his sessions |
| 25 | sprint-wide E2E, the as-built architect run, **release ask** | a deliverable unproven at the front door; a capability with only test callers | 1 |
| 26 | releases on his word; dogfood (develop jawata-mcp inside Eclipse); patch; implementation audit | the implementation audit refuses a body clause | 1.5 |
| 25c | CR3: the branch and worktrees; a web page measured inside the real Preferences dialog; the first checks | a page inside Preferences misbehaves, or the engine in Eclipse writes no failure recording (**his decision** in either case) | 0.75 |
| 25d | CR3: the engine's seat door over sealed seats | a seat read from anywhere but the sealed set; a refused change without the engine's reason; the published tool count changes | 1.25 |
| 25e | CR3: the engine's brain roster | a brain's status or one-word test is wrong on a fake program | 1 |
| 25f | CR3: the text door, the screens bundle and the React package with its port | an engine type reaches the screens bundle; a port call neither at-once nor promise | 0.75 |
| 25g | D17, D20: the React page build and Reporting | a page call neither answered nor declared unsupported; anything from `jawata-studio` in the shipped page; an open view adds unbounded rows to its own recording | 2 |
| 25h | D19: the Memory view in React | a verb fails from the view, or a destructive one does not ask | 1.75 |
| 25i | **28h's updates merged in**; the engine release carrying 25d, 25e and the seat files (**his word**) | a merge conflict left unresolved; the suites on the merged branch not green | 0.5 |
| 25b | **D15: the plug-in without the studio**: seats sealed in the plug-in, a hire names a sealed seat, on, off and brain are preferences | in a clean Eclipse with no studio ever installed, an agent hires a seat; a seat switched off is refused; a hire of anything outside the sealed set is refused | 1 |
| 25l | D21 and the screens against the views 28h released: compared item by item, the colours | an item the ux report keeps differs from 28h's view with no reason written; a theme not followed | 0.75 |
| 25j | D15 amended: the Seats and Workflow pages in React | a change written before Apply; a refused tree without the engine's reason | 2.25 |
| 25k | D18, D19 (page), D22: the logo's arrow, the views in Show View, the Memory page, Help, the two corrections | an entry that does not open what it names; a new word in the menu bar | 1 |
| 25n | CR3 end to end, the ux look at each screen, the as-built architect, the audit; the branch merged to `main` on his word | a D15, D17 to D22 measure unproven at the front door | 1 |
| 25o (part) | the plans folder of an Eclipse workspace handed to its engine, and the chooser (started 2026-12-12 on his fold; the rest of 25o stays held) | in a clean Eclipse with a plans folder chosen, the page's header names it and a record change is committed and pushed there | 0.5 (main's guess) |
| 25p | **D23: the Jawata Project Manager and Agent Control in Eclipse** (after 28i R1.1 Stage 2) | spec D23's measure, item by item, in `scripts/28k-e2e.sh` | about 2 (main's guess) |
| 26c | **D16: the Eclipse Marketplace** (his word first: it ends stealth; the final step) | the plug-in installs and updates from the Marketplace in a clean Eclipse; the jawata.org address still works | 0.5 + his accounts |
| 27 | close-out: spec ✅ with actuals, ledger rows closed, the 28h link, memory | a deliverable without tool evidence | 0.25 |

### The critical path

**0 → 1 → 2 → 3 → 4 → 5 → 6 → 7 → 8 → 9 → 10 (his release word) → 15 → 16 → 21 → 23 (his pick) →
24 (his OS sessions) → 25 → 26 (his words) → 27.** About 20 working days by estimate (20.5 with Amendment 1, below), plus the time his
four decisions take.

- **The long pole is the engine split (Stages 1–7, about 8.5 days by estimate):** 22 steps on one source
  tree and one built dist, in the contract's fixed order, each gated on the tree the previous step left.
  They cannot overlap: two steps would rewrite the same files and the same dist (the "artifact" resource
  below).
- **Then his release word (Stage 10):** the contract builds Phase W on the released engine. Until he
  gives it, only Stages 11–14 and the other repositories' work move.
- **Off the path, run beside the split:** Stage 12 (`jawata-chat`), Stage 13 (the new repository,
  WikiText, the terminal) and Stage 14 (IntelliJ in studio) depend on nothing in the split. Stages 17, 18,
  19, 20 and 22 run beside Stage 21 after Stage 16, each in its own git worktree, authored by worker
  subagents while the main loop drives Stage 21; their builds and PDE test runs take turns on the
  machine. If one loop does them one after another instead, the stretch after Stage 16 grows from about
  3 to about 7.5 days by estimate.
- **Amendment 1 adds about 2.75 days by estimate, 0.5 of them on the path:** Stages 13b and 13c depend on
  Stage 13 only and run beside the split, off the path. Stage 22b depends on Stages 16 and 21 and runs
  beside Stages 22 and 23, but it takes 1 day against Stage 23's 0.5, and Stage 24 now waits for it, so
  the path 21 → 22b → 24 is 0.5 day longer than 21 → 23 → 24: about 20.5 days by estimate.

### His steps, and when they land

1. **Before Stage 13:** approve adding the folder `jawata-eclipse` to the JAWATA-DEV workspace file
   (`/home/harald/CursorProjects/jawata-dev.code-workspace`; the workspace guard blocks every path
   outside it) and to the jawata-dev workspace in studio, so the jawata server can read its Java. The
   agent proposes both one-line changes; he approves.
2. **Before Stage 13:** install the virtual screen (`sudo apt install xvfb`). Stage −1 found no
   `xvfb-run` on this machine. Without it no Eclipse window can be tested off his desktop.
3. **Before Stage 12's rows C13-8 and C12b-12:** both ledger rows name his decision (C13-8: should the
   chat page send its contract version when it says ready, so the core can refuse a mismatched page;
   C12b-12: how new view intents and messages are versioned for a relay). The agent asks once, with a
   recommendation, at Stage 12's start; the other thirteen rows do not wait.
4. **Stage 13, only if it fails:** if WikiText does not render the specs' tables, he decides: accept the
   gap, or name another viewer (spec, Risks).
5. **Stage 9 → 10:** his release word for the headless engine (his release word covers notes, version
   bump, gates, push, tag, CI and the latest check). **Stage 11:** his word for a patch release if the
   dogfood finds something.
6. **Stage 23:** he picks one chat placement from the two ux reports.
7. **Stage 24:** he runs the prepared OS check on Windows and macOS (install, one chat turn, a terminal),
   and looks at it on his Linux desktop (the result under Wayland and under X11 is recorded per desktop).
8. **Stage 25 → 26:** his words for the studio release, the `jawata-chat` push, and an engine patch if
   Phase W needed one. `jawata-eclipse` stays local: its public repository, update-site publication and
   Marketplace listing are his decision and his timing (spec, Deferred).
9. **Any time:** if Eclipse 4.42 is published before the close, the agent stops and asks (spec, Risks:
   "decide at the first 4.42 update").
10. **Amendment 1:** he signs the spec's amendment before Stages 13b, 13c and 22b start. At Stage 13c he
    looks at the terminal beside his own. If a first check fails he decides (spec, Risks rows 7 to 9):
    WikiText cannot carry the callouts (13b), the terminal falls short (13c), EGit cannot be filled (22b).
    The order is set by the dependencies: 13b and 13c beside the engine split, 22b after the chat (Stage
    21); he may reorder. The open points of the spec's Amendment 1 section are his to answer at signing.

### Expected checkpoints

C0 to C27, one per stage, plus C13b, C13c and C22b (Amendment 1). Every one posts the summary in §6. Without autocontinue every one waits for
`continue`. Asks to him sit only at C9 (release), C11 (patch, if any), C13 (only if tables fail), C23
(placement), C24 (his OS sessions), C25 (releases); with Amendment 1, C13c (his look at the terminal) and
C13b and C22b (only if their first check fails). Any failed gate stops at any checkpoint.

### Measurable expectations (the contract; every checkpoint annotates expected against actual)

| Measure | Expected | Source | Actual |
|---|---|---|---|
| Tools published by the headless engine, before and after the split | 44, same names, order and schemas | spec D1; contract R7 | |
| Tools published by the Eclipse engine | 44 | spec D2; contract R7 | |
| Compile errors after every Phase E step | 0 | contract §17 | |
| Phase E steps / studio steps / Eclipse steps | 22 (E1–E22, after the E0 baseline) / 4 (S1–S4) / 7 (W1–W7) | contract §17 | |
| `jawata-mcp` full suite | the Stage 0 count, plus the tests the sprint adds, 0 failed, no assertion loosened | spec D1; contract §18 | |
| R1 engine → `equinox.app` / `ui` / `swt`, production rows | 0 / 0 / 0 (today 2 / 0 / 0) | contract §9 | |
| R2 `System.exit` under `org.jawata.mcp/src` | 0 (today 1) | contract §9 | |
| R3 `org.jawata.core` → `org.jawata.mcp` | 0 (today 0) | contract §9 | |
| R4 engine → `org.jawata.core.workspace` production rows; `JdtServiceImpl` references under `org.jawata.mcp/src` | 0 (today 2); 0 (today 3 classes) | contract §9 | |
| R5 production references to `JawataApplication` outside its bundle | 0 (today 8) | contract §9 | |
| R6 `ToolRegistry` references under `.protocol`, `.transport`, `.execution` | 0 (first reading at E19) | contract §9 | |
| R10 `org.jawata.spi` → JDT / → `org.jawata` | 0 / 0 | contract §9 | |
| R11 neutral packages → `org.eclipse.jdt`, production rows | 0 each (today knowledge 9, execution 3, others 0) | contract §9 | |
| R12 neutral packages → `org.jawata.core` except `org.jawata.core.host`, production | 0 (today knowledge 5 files) | contract §9 | |
| R8 forbidden bundles in the plug-in's p2 repository (JDT, LTK, SWT, JFace, slf4j provider, `org.jawata.jdtpatch`, `org.jawata.resident`) | 0 | contract §9 | |
| R13 note fixture sets | 1, passed by the note writer, studio's reader and the engine's sibling registry | contract §9, §14.1 | |
| Byte differences in what a headless client observes (READY line, exit codes 13 and 70, token file, `workspace.json`, `residents.json`, MCP wire) | 0 | contract §14 | |
| Project or workspace setting files changed during a full tool run in Eclipse | 0 | spec D2 | |
| Edit › Undo presses to undo one accepted refactoring | 1 | spec D2 | |
| Agent edits accepted over unsaved editor text | 0 | spec D2 | |
| Perspective switches or windows taking focus during agent runs | 0 | spec D4 | |
| Debuggers attached to one program at once | never 2; the person's Debug ends the agent's session with a note in the chat | spec D4; contract A3-2 | |
| Keys on the Eclipse connection | 0 | spec D5; contract A3-1 | |
| jawata settings in Eclipse that are not on a preference page | 0 | spec D5 | |
| Eclipse rows with a switch in studio or the tray | 0 | spec D9 | |
| His workspaces case: 3 opened once, 2 open | 2 running, 1 not running, none switchable | spec D9 | |
| Notes deleted by studio | 0 | contract §14.1 | |
| IntelliJ fixtures loading with their modules | 2 (with and without a build tool) | spec D9; contract S4 | |
| 28i ledger rows homed to 28k | 15, each closed with its test or re-homed by his word | spec D12 | |
| Clean installs that work, with the chat turn | 6 (Windows, macOS, Linux × Java and RCP downloads of 4.41) | spec D11 | |
| Chat placements tried / ux reports / picked | 2 / 2 / 1 | spec D10 | |
| Callouts shown for the fixture (a comment and a suggested change made with the commands, an addition and a removal typed by hand) | 5 | spec D14 (Amendment 1) | |
| Bytes of the `.md` file changed by accept or resolve beyond the accepted or removed mark | 0 | spec D14 (Amendment 1) | |
| Commits or pushes made by the plug-in or by the agent through it; references to commit or push operations in `org.jawata.eclipse` (the engine's own commits of the project record in the plans repository are outside this count, spec "Settled 2026-12-12") | 0; 0 | spec D13 (Amendment 1) | |
| Commit drafts with an attribution line accepted | 0 | spec D13 (Amendment 1) | |
| Terminal renderings put beside his own and judged by him | 1 | spec D7 (Amendment 1) | |
| New public members whose callers are all tests | 0 | skill, rule 2 | |

### Spec deliverables → stages

| Spec | Stages |
|---|---|
| D1 the engine split, released headless | 0, 1–7 (E1–E22), 8 (stand-in provider, purity), 9 (front door), 10 (release), 11 (dogfood, audit) |
| D2 jawata inside Eclipse | 15 (W1), 16 (W2: live workspace, 44 tools, `HOST_OWNS_WORKSPACE`), 18 (W3: Undo, unsaved refusal), 21 (an agent in the Eclipse chat analyses, searches, refactors) |
| D3 the chat in Eclipse | 12 (`jawata-chat` rows), 21 (W6), 24 (each OS) |
| D4 instruments in the background | 19 (W4, ux on the status-bar jobs), 21 (ux on the chat's reports) |
| D5 settings in preferences, no key | 16 (endpoint without key), 17 |
| D6 Markdown specs | 13 |
| D13 commit messages in Eclipse's git (Amendment 1) | 22b, 24 (each OS) |
| D14 comments and changes in the Markdown reader (Amendment 1) | 13b, 24 (each OS) |
| D15 the plug-in without the studio (Amendment 2) | 25b, 25n |
| D16 the Eclipse Marketplace | 26c |
| D17 to D22 the screens (Amendment 3) | 25c to 25h, 25j to 25m, 25n |
| D23 the Jawata Project Manager and Agent Control in Eclipse (2026-12-12) | 25o's plans-folder part, 25p |
| D7 a terminal | 13 (Linux), 13c (his look at the rendering; Amendment 1), 24 (every OS) |
| D8 Eclipse's workspace, VS Code imports | 16 (follow and rebind, own workspace handling off), 22 (W7) |
| D9 one workspace list in studio | 8 (sibling registry reads notes), 14 (S4 IntelliJ), 16 (W5 note), 20 (S1–S3), 25 (his workspaces smoke) |
| D10 where the chat sits | 23 |
| D11 the plug-in on every OS | 13 (repository, local update site), 15 (installs), 24 (every OS) |
| D12 the fifteen 28i rows | 12 (every row's `jawata-chat` part; ten rows close there entirely), 21 (the Eclipse halves of C56-3, F11, C11-5, C13-10, C19-6), 27 (ledger closed) |
| Signed risk responses (spec, Risks) | 16 (memory notice), 13 (tables decision), 22 (import fallback), 24 (Wayland recorded per desktop), every Phase E step (a refused tool becomes a declared hand edit), his step 9 (4.42) |

### Audit trail

- **No plan audit round**, by the 2026-10-04 rule: the baseline is the signed spec. The editor's pre-flight
  was run over the four blocking classes: every deliverable D1–D12, and with Amendment 1 D13 and D14, is placed in a stage (table above);
  every DEPENDS ON names what it consumes; every exit clause names its evidence; every number comes from
  the spec or the contract (estimates are marked as estimates).
- **Where the spec and the contract disagree, and how this plan resolves it, by their own words only:**
  1. *A key on the Eclipse connection.* The contract's run-time picture (§2.2 "key in memory"), its §14.1
     item 4 and step S3 ("endpoint and key file") and §19 ("the key never leaves the JVM") still speak of a
     key; the spec's D5 ("There is no password or key on the connection inside Eclipse (contract A3-1,
     ruled)") and the contract's own A3-1 and note schema ("no key") do not. **Resolved by D5 and A3-1:** no
     key anywhere in Eclipse; the Eclipse endpoint policy answers "no key"; S3 offers the endpoint only.
  2. *The engine's sibling registry must read the notes.* The contract's §14.1 names `SiblingRegistry` as a
     consumer of the note and §18 ring 1 lists "the note fixtures on the Java side", but no step in §17
     builds it; S3's sibling half is engine code, not studio code. **Resolved by §14.1:** Stage 8 adds it
     in `jawata-mcp` before the headless release, so a released engine can reach a live Eclipse engine
     (spec D9: "reachable by outside agents and sibling engines").
  3. *"Claude Code and Cursor see 44 tools"* (contract §18 ring 3) against the binding ruling never to
     start or drive Cursor. **Resolved:** Cursor is not launched; its deployed MCP entry is read and the
     same endpoint is asked over MCP; the result is reported as "Cursor: by configuration, not launched".
  4. *Studio steps:* the contract's A.1 says 3 studio steps; its §17 (revision 2a) lists S1–S4. The plan
     follows §17 (4).
- **For his word (listed, not decided by the editor):**
  1. *The full suite per Phase E step.* The contract's §17 gates every step on "the full test suite
     green"; his ruling of 2026-09-08 (*"Full suite runs at the checkpoints and when we release only."*)
     and this plan's brief put the full suite at checkpoints. The plan follows his ruling: every step is
     gated on 0 compile errors, 44 tools on the built dist, the step's own check from §17 and its tests'
     ladder; the full suite runs at each of the seven Phase E checkpoints. If he wants the contract's
     reading instead, each step closes with a full suite (22 runs of about 9 minutes each, by the memory
     of earlier runs).
  2. *C13-8 and C12b-12* name his decision in the ledger (his step 3).
  3. *The person's Debug ends the agent's session "with a note in the chat"* (D4) while D3 allows "the
     `jawata-chat` changes the D12 rows name and nothing else". The plan carries the note through the
     agent's tool answer and the agent's own chat message; if that cannot meet the measure without a
     chat change outside the D12 rows, Stage 19 stops for his decision.
  4. *The 28h spec still calls the contract "status PROPOSAL until he signs it"*
     (`sprint-28h-jawata-is-the-agent.md`, line 2661). Stage 27 proposes the one-line update; he approves it.
- **Declared deviations from the spec:** none.
- **Amendment 1 (2026-10-28):** the spec gained D13, D14 and one added measure on D7, with Risks rows 7 to
  9; this plan gained Stages 13b, 13c and 22b to carry them. Both are unsigned until he signs the
  amendment. Two signed texts bound the design, and the stages keep to them: D3 allows `jawata-chat`
  changes only for the D12 rows, so the commit draft uses no chat button; D1 and D2 pin 44 tools, so it
  adds no tool. **Fresh-context audit of the amendment (2026-10-28): REFUSE, two blocking findings and seven
  notes, all folded.** Blocking: D14 could not write a comment (two authoring commands added, rejecting
  measured); D13 named no trigger and no place for the attribution check (the person asks in the chat;
  the check runs when the draft is picked up; Stage 22b now depends on Stage 21). Notes folded: Stage 24
  checks D13 and D14 on each OS; the order is stated; the deliverable count and risk lead-in are corrected.
  No second round, by the 2026-10-04 cap.
- **Risks** live in the spec and were decided at GATE 1. Any deviation or failure is a stop, a report and
  his decision.

---

## 2. Goals and deliverables

**Outcome:** one engine with two homes — the headless resident, released and unchanged for every client,
and the user's own Eclipse on its live workspace and built-in JDT — split along a contract that 28h starts
from and Sprint 35 adds C++ to without cutting it again; the 28i chat inside Eclipse; studio showing
Eclipse workspaces and reading IntelliJ projects.

**Artifacts, per repository:**

- **`jawata-mcp` (D1):** new bundle `org.jawata.spi` (packages `org.jawata.spi.host`, `org.jawata.spi.lang`,
  exported 1.0.0) with Maven module `build/spi`; new packages `org.jawata.mcp.engine` (exported 1.0.0),
  `org.jawata.mcp.change`, `org.jawata.mcp.java`; new types `ModelSource`, `JavaRuntimes`, `JavaBinding`,
  `ModelLookup` in `org.jawata.core`; new bundle `org.jawata.resident` with module `build/resident`
  (`JawataApplication`, `ResidentHost`, `ResidentJavaBinding`, `ResidentLifecycle`, the workspace-building
  code, `OwnedReconciler`); `org.jawata.mcp.models.SiblingRegistry` reading Eclipse notes; ring-1 tests
  (contract tests per port, `FakeHost`, `FakeLanguageProvider`, `FakeEngineFace`, the 44-names test, the
  purity scan, the note fixtures); `build/28k-e2e.sh`; one headless release; one commit per step, local
  until his release word.
- **`jawata-chat` (D3, D12):** the changes the thirteen chat-side rows name, each with its test; nothing
  else.
- **`jawata-eclipse` (D2–D8, D10, D11), new, local:** `bundles/org.jawata.eclipse` (`EclipseHost`,
  `EclipseJavaBinding`, `EclipseJdtService`, `EclipseReconciler`, `EclipseWrites`, the DS component, the
  preference pages, the background jobs, the note writer, "Run for jawata", "Import VS Code workspace");
  `bundles/org.jawata.eclipse.chat` (the Java relay, the page with an in-page host adapter built from
  `jawata-chat`'s packages); test bundles (PDE); features including Mylyn WikiText; a local update site;
  `LICENSE` (AGPL-3.0), `NOTICE` with the section 7 permission; the commit hook; `scripts/28k-e2e.sh`;
  `scripts/os-check.sh` and `scripts/os-check.ps1`; `docs/os-check-<os>.md` per OS. Amendment 1 adds, in
  `org.jawata.eclipse`: the CriticMarkup parser, its step in front of WikiText, the callout commands (D14);
  the commit-draft route (D13); and, if his look at the terminal says so, nothing until he decides (D7).
- **`jawata-studio` (D9):** the note reader beside `runtime_manager.rs`; Eclipse rows in
  `build_dashboard`, `WorkspaceList.svelte` and the tray, with no switch; remembered Eclipse workspaces;
  IntelliJ projects as a third workspace definition; their tests.
- **`jawata-enterprise`:** the spec flipped to ✅ with actuals at close; the 28h link line (his approval).

---

## 3. Stage −1 — cold start (0.25 d, est.)

1. **Read in full:** the signed spec; the contract (all of Part B, and A.3, A.4, A.6); this plan.
   Background only where a stage names it: `28k-investigation/FACTS.md` §1.3 (edits and undo), §1.6
   (instruments), §1.7 (the chat), §1.8 (SWT Browser, preferences, Tycho).
2. **Memory files (jawata-studio project memory, `~/.claude/projects/-home-harald-CursorProjects-jawata-studio/memory/`):**
   `feedback-a-failing-test-is-fixed-alone.md`, `feedback-no-ai-attribution-in-commits.md`,
   `feedback-jawata-session-mechanics.md` (the in-framework test runner, `build/run-suite.sh`, the three
   guards), `feedback-capture-gate-output-on-the-first-run.md`, `project-parallel-work-during-the-suite.md`,
   `feedback-do-not-drive-cursor.md`, `feedback-tests-never-take-the-dev-path.md`,
   `feedback-release-word-includes-push-and-tag.md`, `feedback-release-word-runs-the-streak-gate-first.md`,
   `feedback-dogfood-after-every-release.md`, `project-slf4j-osgi-boot-classpath-binding.md`,
   `project-28i-closed.md`.
3. **Source files to read in full before Stage 1:** `jawata-mcp/org.jawata.mcp/META-INF/MANIFEST.MF`,
   `org.jawata.core/META-INF/MANIFEST.MF`, `org.jawata.mcp/plugin.xml`, `build/pom.xml`,
   `build/dist/pom.xml`, `build/run-suite.sh`, `build/published-tool-names.txt`,
   `build/c5-m15-published-surface.sh` (read with the Read tool: the gate-output guard fires on any command
   naming a `build/` script).
4. **jawata calls (server `jawata-javata-dev`; never `load_project` or `project add`):**
   - `health_check` — expect healthy, `toolCount: 44`. This is the INSTALLED engine; it says nothing about
     the tree under edit.
   - `experience(kind=primer, format=text)`; then before each step
     `experience(kind=recall, lane=experience, symbol=<the step's target>)`.
   - `inspect(kind=project_structure)`; `compile_workspace(projectKey=jawata-mcp, summary=true)`.
   - On the seams: `find_references` for `org.jawata.core.JdtServiceImpl`,
     `org.jawata.core.workspace.StrictDiskSync`, `org.jawata.mcp.JawataApplication`,
     `org.jawata.mcp.knowledge.SymbolAnchorResolver`, `org.jawata.mcp.models.SiblingRegistry`;
     `get_call_hierarchy(direction=incoming)` for `ToolRegistry#setDiskSync`, `ChangeEngine#perform`,
     `GatedApply#perform`, `ParityGate#compile`, `RunnerClasspath#assemble`, `RunnerClasspath#buildAndCheck`,
     `ExperienceRetrieval#resolvePointer`; `inspect(kind=type_members)` for `IJdtService`, `ShippedTools`,
     `ToolRegistry`, `HttpTransport`.
5. **Toolchain:** `java --version` (21), `mvn --version` (Tycho 5.0.4 needs Java 21 and Maven above
   3.9.9), `node --version`, `cargo --version`, `git status` in each of `jawata-mcp`, `jawata-chat`,
   `jawata-studio`, `jawata-enterprise`. `which xvfb-run` (missing today: his step 2).
6. **Working directory and guards:** before any build or `build/` script, `cd <repo root>` on its OWN line,
   then the command on the next line, with output redirected to a file and read with grep (gate-output
   guard). A `.java` edit by hand needs a declared `jawata-author: <tool>: <what it did>` and is allowed only
   where a jawata tool refused or no tool performs the edit (contract "[authoring]" rows).
7. **Desktop rule (binding):** never start, drive or screenshot Cursor; never run `xdotool`,
   `host-smoke.sh` or `theia-smoke.sh`; every Eclipse window the agent opens lives in an Xvfb display of its
   own. His desktop is his.

## 4. Meta-prompt

> "Implement the plan. Work stages in the order their DEPENDS ON allows, running independent stages in
> parallel as each stage says. STOP at every checkpoint (C0, C1, …) with a summary in the format of §6 and
> wait for `continue` before starting work that depends on it — unless he has granted autocontinue, in
> which case every checkpoint still runs its gates and posts its summary but does not wait. A failed gate
> always stops, with or without autocontinue: report the failure with diagnostics and await direction.
> Never silently skip a checkpoint or advance after a failure. A failing test is fixed alone: the one
> test, then its class, then its package or shard, then the suite — never a wider run to see whether a fix
> worked; the full suite runs at checkpoints and releases only. Update this plan file (not external
> prompts) when a change he approved lands. Releases, pushes and tags happen only on his word; no commit
> carries AI attribution."

---

## 5. Stages

### 5.0 The procedures every stage uses

**Rulings that bind every stage** (spec, Recorded decisions; contract): no key on the Eclipse connection;
JATS out; nothing taken from Maxmart; Java only (no LSP4E, no CDT); agent work shows only as background
jobs and chat messages, never takes the screen; never two debuggers, the person wins; jawata's own
debugger and profiler; Eclipse workspaces are shown, never switched; `jawata-eclipse` is a separate
repository, built locally, released and pushed only on his word; no AI attribution in any commit; the
plug-in never creates, deletes or re-configures a project and writes nothing into the workspace
configuration; nothing a headless client observes changes.

**Machine memory rule (Harald, 2026-10-23: *"coordinate with him not to OOM and crash the machine"*; agreed with the 28g session `jawata-studio-d4`, binding until he lifts it):** only ONE heavy run on the machine at a time, across all sessions — a full suite, a release gate, a dist build, a `cargo test` or `npm test` sweep; start one only with at least 12 GB available (`free -g`); message the other session at the start and at the end of every heavy run.

**P-STEP — the gate of every Phase E step (Stages 1–7):**
1. Recall what the store knows about the step's target (`experience recall lane=experience symbol=…`).
2. Run the step's jawata tool exactly as the contract's §17 row names it, with `auto_apply=false`; read the
   diff; apply. Coupled changes (E7, E9, E10) go through the direct apply (store lesson quoted in §17). A
   tool that refuses: report the refusal once, declare `jawata-author: <tool>: <what it did>`, make that one
   edit, gate it the same way, revert it with `git revert` if red.
3. `compile_workspace(projectKey=jawata-mcp)` 0 errors and `get_diagnostics` on the touched files.
4. The step's own check, quoted from contract §17 (each stage below repeats it).
5. The touched tests, up the ladder: the single test, its class, its package, with the in-framework
   runner (`-Djawata.test.filter=<substring>` on the built dist). Never the suite here.
6. Build the dist (`mvn -B -f build/pom.xml install`) and run the E2E gate's P0 against it: the built
   dist boots, prints its READY line, and `health_check` over MCP answers `toolCount: 44`.
7. One local commit per step. Red at any point → `refactoring(action=undo, undoChangeId=…)` (or
   `git revert` for an authoring step) and rethink.

**P-CHECK — the checkpoint of every stage:**
1. The ladder is complete; then the repository's widest rung, run from a FRESH CLONE of the checkpoint
   commit: `jawata-mcp` `build/run-suite.sh 4` (about 9 minutes, by memory of earlier runs; while it runs,
   only reading and planning, never `mvn` or `.java` writes); `jawata-chat` root `npm test`;
   `jawata-eclipse` `xvfb-run mvn -B verify`; `jawata-studio` its Rust and front-end tests. Output goes to a
   file. Full-suite runs never overlap each other (machine resource).
2. The cumulative E2E gate: every promise P0…Pn added so far, against the BUILT artifacts.
3. Production callers: for every public member the stage added, `get_call_hierarchy(direction=incoming)`;
   callers > 0 and every caller in a test source root (by the project's source roots, not by path) is a
   blocking finding.
4. ONE fresh-context auditor (a general-purpose subagent given only the task sentence and the texts below):
   its brief REPRODUCES verbatim the spec deliverable body or bodies the stage serves and this stage's full
   text from this plan (the plan lives under `~/.claude`, so it is pasted, never linked); its verdict maps
   every exit clause to named evidence (a test, a commit, an output file). A clause with no evidence is not
   done.
5. ONE architect watch run (`/refactor`, watch mode) over the stage's diff against the contract: design
   fix or bandage? Fix the findings, test, move on — unless the architect calls a showstopper, then stop
   for him. No second audit round.
6. Every fix carries a control: revert it, a test goes red.
7. Record each seat outcome (`experience(kind=record, operation="seat:<command>", …)`); commit; post the
   §6 summary. Under autocontinue: start the next unit of work in the background first, then post.

**The E2E gate.** `jawata-mcp/build/28k-e2e.sh` (engine promises, through MCP against the built dist) and,
from Stage 13, `jawata-eclipse/scripts/28k-e2e.sh` (plug-in promises, against an Eclipse 4.41 download with
the built update site installed, in Xvfb; it runs the engine script first). Each stage names the promise
it adds. A promise once added is never removed.

---

### Stage 0 — the baseline (E0) (0.5 d, est.)

DEPENDS ON: nothing. PARALLEL WITH: nothing (it saturates the machine). RESOURCE: cpu.

**Deliverables:**
- `jawata-mcp` at HEAD: `compile_workspace` 0 errors; the dist built; `build/run-suite.sh 4` run and its
  total / succeeded / failed recorded as the baseline count N (contract §17 E0: *"full suite not green
  (**still not run** — owed before E1)"*). Under load, a named timing flake is re-run alone, per the ladder;
  any other red stops the sprint before E1.
- The contract's baselines re-measured on today's tree (it was measured at 4.4.13; HEAD is past 4.4.14):
  R1–R5 and R10–R12 with `find_quality_issue(kind=forbidden_edge, …)` and `find_references`, written next
  to the contract's numbers.
- Goldens of what a headless client observes, captured from the built dist: the READY line's exact text;
  exit code 13 with the port taken; exit code 70 with the listener deaf (from the existing READY-line and
  deafness tests); the token file's name and mode; the `tools/list` answer (44 names, order, schemas) as
  `build/28k-golden-tools.json`.
- `build/28k-e2e.sh` with promise **P0**: the built dist boots on a scratch workspace, prints READY in the
  captured shape, and answers `health_check` with `toolCount: 44` and `tools/list` equal to the golden.
- `jawata-chat` root `npm test` and `jawata-studio`'s test commands run once, counts recorded (run after the
  `jawata-mcp` suite, never beside it).

**Exit criteria:** compile 0; suite green with count N; P0 green; the three counts recorded; differences
between today's R-baselines and the contract's written down (a difference is a finding, not a stop, unless
it removes a step's target). Ladder: not applicable (no change).

**C0 — P-CHECK** (auditor brief: spec D1 body and Measure verbatim; contract §17 E0 row; this stage).
Architect: none needed (no change); the auditor still runs.

### Stage 1 — E1–E6: the SPI bundle and the reconciler port (1 d, est.)

DEPENDS ON: Stage 0 (green tree, baselines, P0). PARALLEL WITH: Stages 12, 13, 14. RESOURCE: cpu,
artifact (the `jawata-mcp` tree and dist).

**Deliverables (contract §17, verbatim targets):**
- **E1** `organize_imports(SearchSymbolsTool.java)`. Check: `find_references JdtServiceImpl` no longer
  lists `SearchSymbolsTool`.
- **E2** [build] bundle `org.jawata.spi` + `build/spi` (resources in their own root), packages
  `org.jawata.spi.host`, `org.jawata.spi.lang` exported 1.0.0; `org.jawata.core` and `org.jawata.mcp` import
  them; one `artifactItem` in `build/dist/pom.xml`. Check: R10 = 0; boot smoke (P0).
- **E3** `move(kind=class, typeName=org.jawata.core.workspace.StrictDiskSync$SyncReport,
  targetPackage=org.jawata.spi.host)`. Check: compile 0.
- **E4** `extract(kind=interface, typeName=…StrictDiskSync, interfaceName=Reconciler,
  methodNames=[syncBeforeCall])`, `move` to `org.jawata.spi.host`. Check: `StrictDiskSync*Test` green.
- **E5** `change_method_signature(symbol=…ToolRegistry#setDiskSync, newName=setReconciler,
  newParameters=[{reconciler, org.jawata.spi.host.Reconciler}])`; [authoring] the field's type. Check:
  `forbidden_edge(org.jawata.mcp → org.jawata.core.workspace)` production rows fall from 2 to 1.
- **E6** [authoring] `Reconciler#settle` / `#rebuild` and the build callers (`ParityGate`,
  `CompileWorkspaceTool`, `RefreshWorkspaceTool`). Check: `find_references IProject#build` production rows
  outside `StrictDiskSync` and `RunnerClasspath` = 0.
- **DECLARED DEVIATION (E6, sequencing only):** `Reconciler#settle` and `ParityGate`'s build move to E7. Contract §4.4 makes `ParityGate.compile(ChangeContext)` with the reconciler inside `ChangeContext`, and `settle` is consumed by `GatedApply`'s resettle there; plumbing a bare reconciler through `RefactoringTool`'s 34 constructions now would be rewritten at E7, and a `settle` with no caller is a member nothing calls. E6's check therefore reads 1 row (`ParityGate`) at C1 and 0 after E7.

**Design (interface level only):** `Reconciler` as contract §4.2 (`syncBeforeCall`, `settle`, `rebuild`);
`SyncReport` moved unchanged. The SPI bundle imports nothing of jawata and no JDT (R10).

**Tests:** the existing `StrictDiskSync*`, compile-workspace and refresh-workspace suites, unchanged; no
assertion loosened.

**Exit criteria:** every step passed P-STEP; R10 = 0; R4's production rows at 1; `IProject#build` rows
outside the two named classes 0; full suite at the checkpoint = N, 0 failed; P0 green.

**C1 — P-CHECK** (auditor: spec D1 body; contract §17 rows E1–E6; this stage). Architect watch against
contract §2.1, §4.2, §9. Production callers: `Reconciler`, `setReconciler`. E2E promise **P1**: after a
source file of a sample project changes on disk, `compile_workspace` over MCP on the built dist reports the
new error and, after the change is undone, 0 (the reconciler path, front door).

### Stage 2 — E7–E8: the change context and the provider SPI (1 d, est.)

DEPENDS ON: Stage 1 (the `Reconciler` port that `ChangeContext` carries). PARALLEL WITH: 12, 13, 14.
RESOURCE: cpu, artifact.

**Deliverables:**
- **E7** [additive] `WorkspaceWrites` + `DIRECT` in `org.jawata.spi.host`; `BuildVerdict` in
  `org.jawata.spi.lang`; `ChangeContext`; `JavaBuildVerdict` (today's `ParityGate` marker reading); then
  `change_method_signature` on `ChangeEngine#perform`, `#previewDiff`, `#affectedFilePaths`,
  `GatedApply#perform`, `ParityGate#compile`: `IJdtService` → `ChangeContext` (coupled change, direct
  apply), every caller building its context from one helper on the Java provider (contract K6: 8 + 4 + 1
  production + 3 test callers). Check: refactoring suites and parity goldens byte-identical;
  `forbidden_edge(org.jawata.mcp.refactoring → org.jawata.core)` production rows for `ChangeEngine`,
  `GatedApply`, `ParityGate` = 0.
- **E8** [additive] `LanguageProvider`, `SymbolAnchors`, `TestRuntime`, `ProviderContext` in
  `org.jawata.spi.lang`; `JavaProvider` in `org.jawata.mcp.java`, assembled directly by
  `JawataApplication` until E19. Check: compile 0; 44.

**Design:** `ChangeContext(WorkspaceWrites writes, Reconciler reconciler, BuildVerdict verdict, Path
displayRoot)` and the provider SPI exactly as contract §4.4–§4.5. `WorkspaceWrites` carries the LTK
`Change` (A3-5).

**Tests:** write first a test that a `GatedApply` run through `ChangeContext` with a fake verdict reports
the introduced error and undoes (it fails until E7 lands); the refactoring and parity suites unchanged.

**Exit criteria:** both checks; the new test green and red with the E7 wiring reverted (control); full
suite at the checkpoint, 0 failed.

**C2 — P-CHECK** (auditor: spec D1 body; contract §17 E7–E8 rows, §4.4, §4.5; this stage). Architect
against §4.4, §10 (`ChangeContext` as parameter object), §12 refusal 9 (one compile check). Production
callers: `ChangeContext`, `JavaBuildVerdict`, `JavaProvider`, the context helper. E2E **P2**: a
`rename_symbol` over MCP on a sample applies, the compile check runs, `refactoring(action=undo)` restores
the files byte-identically.

### Stage 2b — E7c: build only what a change touches (0.5 d, est.; his option A, ledger 28k-C2-1)

His words (2026-10-23): "The point is that you should only compile what is touched, otherwise it takes too long, e.g.
one file changed, class internally, not a problem; Interface -> all implementations and users." And: "1->A" — in 28k,
its own step after Stage 2.

DEPENDS ON: Stage 2 (`ParityGate` reads the build through `Reconciler#rebuild`, E7). RESOURCE: cpu.

**Deliverables:**
- **Measure first, and let the result decide the rest.** On a loaded sample, add a file that has a compile error and
  run an incremental build through `Reconciler#rebuild`; read the problems. Sprint 21d found the incremental builder
  produced no marker for an added file in this headless runtime; say whether that still holds and record the result in
  the ledger either way.
- `BuildKind` gains `INCREMENTAL`. `ParityGate` builds only the projects the step touched (the projects that own the
  files the step changed) and the projects that reference them, incrementally, so the compiler itself decides which
  files an interface change reaches; `FULL` stays for `compile_workspace`, a config-file change (`pom.xml`,
  `.classpath`, `MANIFEST.MF`, …) and, if the measurement says the incremental builder still misses an added or
  deleted file, for a step that adds or deletes one.
- `StrictDiskSync#syncBeforeCall` keeps its escalation rules as the measurement leaves them.

**Tests:** write first (a) a `ParityGate` test with a fake reconciler that counts rebuild calls: a step touching one
project of three rebuilds that project and its referencing ones only (red on today's every-project loop); (b) a test
that an error in an added file of a touched project still fails the gate (control: red if incremental is used where
the measurement says it misses).

**Exit criteria:** both tests, the measurement in the ledger, the refactoring and plan suites byte-identical, the full
suite at the checkpoint, 0 failed. **C2b — P-CHECK** (auditor: his words above; ledger C2-1; this stage).

### Stage 3 — E9–E10: memory and the test runner ask the Java provider (1 d, est.)

DEPENDS ON: Stage 2 (`SymbolAnchors`, `TestRuntime`, `JavaProvider` from E8). PARALLEL WITH: 12, 13, 14.
RESOURCE: cpu, artifact.

**Deliverables:**
- **E9** `move(kind=class, typeName=org.jawata.mcp.knowledge.SymbolAnchorResolver,
  targetPackage=org.jawata.mcp.java)` as `JavaSymbolAnchors`'s implementation; `move(kind=method,
  symbol=…ExperienceRetrieval#locate, targetType=org.jawata.mcp.java.JavaSymbolAnchors)` (static);
  `change_method_signature` on the `Supplier<IJdtService>` constructors of `ExperienceRetrieval` (both),
  `ExperienceMaintenance`, `ExperienceAnalogies`, `ExperienceAdvisor` → `Supplier<SymbolAnchors>` (K10;
  the five test files that build a `JdtServiceImpl` for anchors build the provider's `SymbolAnchors`).
  Check: R11 for `.knowledge` = 0 (today 9); R12 for `.knowledge` = 0 (today 5 files); the knowledge suites
  green (132 test files).
- **E10** `move(kind=class, typeName=org.jawata.mcp.execution.RunnerClasspath,
  targetPackage=org.jawata.mcp.java)` behind `JavaTestRuntime`; `RunTestsTool` asks `TestRuntime` (K11:
  `assemble` 1 caller, `buildAndCheck` 6). Check: R11 for `.execution` = 0 (today 3); run-tests and coverage
  suites green.
- **E10b** [additive; added at C2 from the architect watch and the auditor, ledger 28k-C2-12 and -13] the
  compile check exists once (contract §12 refusal 9, §3): `Diagnostic` and `BuildVerdict` gain severity,
  project and test-scope; `CompileWorkspaceTool`, `RefreshWorkspaceTool` and `GetDiagnosticsTool` read the
  verdict and their own marker sweeps are deleted; `WorkspaceWrites` gains `WriteMode` and `refusal(targets)`
  as default members, so the SPI ships 1.0.0 at Stage 10 without a later major bump (W3 overrides them).
  Check: the marker reads (`IMarker.PROBLEM`) in those three tools = 0 production rows; the three tools'
  suites and goldens byte-identical; `tools/list` golden unchanged; 44.

**Design:** `SymbolAnchors` and `TestRuntime` as contract §4.5; the classes move whole, never rewritten
(contract §12 refusal 8).

**Tests:** unchanged suites; the knowledge suites are the step's widest rung below the full suite.

**Exit criteria:** R11 and R12 for `.knowledge` and `.execution` at 0; full suite at the checkpoint, 0
failed.

**C3 — P-CHECK** (auditor: spec D1 body, its clause "the core imports no Java-compiler code"; contract §3.1,
§17 E9–E10; this stage). Architect against §3.1, §12. Production callers: `JavaSymbolAnchors`,
`JavaTestRuntime`. E2E **P3**: `experience(kind=record)` with a symbol anchor and `experience(kind=recall,
symbol=…)` resolve the anchor to its current file and line on a sample; `run_tests` on a sample test class
runs and reports its count.

### Stage 4 — E11–E12: the neutral change lifecycle and the one tool producer (1 d, est.)

DEPENDS ON: Stage 3 (E11 moves only classes that compile with zero JDT imports, which E7, E9 and E10 make
possible; E12 asks `JavaProvider`). PARALLEL WITH: 12, 13, 14. RESOURCE: cpu, artifact.

**Deliverables:**
- **E11** `move(kind=class)` of the lifecycle into `org.jawata.mcp.change`: `ChangeEngine`, `GatedApply`,
  `ParityGate`, `RefactoringChangeCache`, `CheckedChange`, `CreateFileChange`, `DiffView`, `Plan`, and every
  further class of `.refactoring` that then compiles with zero JDT imports (`CompileVerify` has 0 JDT and 0
  `org.jawata.core` rows since E7 and is on this list, ledger 28k-C2-14); the Java pieces listed in §17
  stay. Check: R11 and R12 for `.change` = 0; plan / apply / undo suites green.
- **E12** `extract(kind=method)` in `ShippedTools.build`: the neutral list (`experience`, `hire`, `field`,
  `health_check`, `refactoring`, …) and `JavaProvider.tools(context)`; the one producer concatenates.
  Check: a new test — the 44 published names, before and after, identical in order and schema. [added at C3, ledger
  28k-C3-8, architect watch] The ports the tools hold come from the provider, not from a second construction: `ExperienceTool`
  and `ShippedTools` take memory's `SymbolAnchors` from `JavaProvider#anchors(context)` and `RunTestsTool` its `TestRuntime`
  from `JavaProvider#tests(context)`. Measure: production callers of `JavaSymbolAnchors.over` = 1 and of `new JavaTestRuntime`
  = 1, both inside `JavaProvider` (at C3 they are 4 and 3).

**Tests:** write the 44-names test first, against `build/28k-golden-tools.json` and
`build/published-tool-names.txt`; it must go red on a reordered list (control).

**Exit criteria:** both checks; full suite at the checkpoint, 0 failed.

**C4 — P-CHECK** (auditor: spec D1 body; contract §3, §12 refusal 7, §14 first two bullets, §17 E11–E12;
this stage). Architect against §2.1 and §14 ("the 44 tools' bodies" untouched). E2E **P4**: `tools/list`
equals the golden byte for byte; `refactoring` plan → `apply_plan` → `undo_plan` on a sample leaves the
files byte-identical.

### Stage 5 — E13–E17: state, the Java binding, JDT setup, the transport lifecycle, settings (1.5 d, est.)

DEPENDS ON: Stage 4 (contract step order on one tree). PARALLEL WITH: 12, 13, 14. RESOURCE: cpu, artifact.

**Deliverables:**
- **E13** `EngineState` (revision 1's E7). Check: R5 rows; `DegradationStampTest`, `LoadFailureSeamTest`,
  `JawataApplicationAutoLoadTest` green.
- **E14** [additive] `HostWorkspace` (neutral) and `ModelSource`, `JavaRuntimes`, `JavaBinding`
  (`org.jawata.core`); [authoring] `Wiring` takes the binding; `LoadProjectTool` calls `ModelSource#open`;
  `HOST_OWNS_WORKSPACE` decided from `HostWorkspace.ownsWorkspace()`. Check: no `JdtServiceImpl` row under
  `org.jawata.mcp/src` except `JawataApplication`.
- **E15** [authoring] `HeadlessJdtConfig.ensureInitialized` stands down when
  `JavaBinding.providesJdtUiSetup()`. Check: codegen suites and the manipulation-node test green.
- **E16** [authoring] `HttpTransport` takes `EngineLifecycle` and `EndpointPolicy.listening`. Check: R2 = 0;
  READY-line and deafness tests green. **First, before moving the exit (C0 audit finding 2):** add a test
  that asserts the deaf listener ends the headless process with code 70 (today no test asserts the code;
  `HttpTransportNoticesItsOwnDeafnessTest` asserts only that deafness is declared), red with the code
  changed; that test is what proves the exit code is unchanged after E16.
- **E17** [additive + authoring, one reader class per step] `EngineSettings`, `EngineDirectories`. Check:
  `System#getProperty` rows fall by each step's count. `EngineSettings` keeps the registry of every key it
  reads (Stage 17 compares the preference pages with it).

**Tests:** a new test that `load_project` answers `HOST_OWNS_WORKSPACE` when the host says it does not own
the workspace (written first; red before E14); the named suites.

**Exit criteria:** each step's check; R2 = 0; the READY line and exit codes 13 and 70 equal the Stage 0
goldens byte for byte; full suite at the checkpoint, 0 failed.

**C5 — P-CHECK** (auditor: spec D1 body; contract §4.1, §4.2, §14 headless bullet, §17 E13–E17; this
stage). Architect against §4.1–§4.2, §16. Production callers: `ModelSource#open`, `EngineSettings`,
`EngineDirectories`, `EngineLifecycle`. E2E **P5**: `load_project` over MCP loads a sample; a `-Djawata.*`
setting passed at start takes effect (one named key whose effect is visible in a tool answer); a second
start on a taken port exits 13 with the golden text.

### Stage 6 — E18–E20: the composition root, the one entry, one lookup (1.5 d, est.)

DEPENDS ON: Stage 5. PARALLEL WITH: 12, 13, 14. RESOURCE: cpu, artifact.

**Deliverables:**
- **E18** `extract(kind=class, typeName=org.jawata.mcp.JawataApplication, newTypeName=JawataEngine,
  fields=[…])`, `move(kind=method …)`, `move` to `.engine` (revision 1's field and method lists);
  [additive] `EngineHost`, `ResidentHost` (`ResidentJavaBinding` exists since E14; `McpEndpoint` is in `org.jawata.spi.host`). Check: `oldOwnerAccess=refuse` naming a
  back-reference is the gate; 44.
- **E19** `extract(kind=interface, typeName=…ToolRegistry, interfaceName=ToolCalls, …)`, `move` to
  `.engine`; constructors of `McpProtocolHandler`, `ToolGateRunner` take `ToolCalls`; [additive] one
  whiteboard tracker for `EngineFace` and `LanguageProvider`; `JavaProvider` registered by a DS component.
  Check: R6 = 0; new tests: a fake `EngineFace` attaches, calls one tool, detaches; the engine reports
  "loading" until the Java provider is bound and then 44.
  [added at C4, ledger 28k-C4-4 and 28k-C4-6] `LanguageProvider` gains `tools(ProviderContext)`: the engine's `Tool` type gets a
  neutral home that `org.jawata.spi` may import (R10), `JavaProvider#tools(ToolNeeds)` becomes that member with the context as its
  parameter, and `ShippedTools` asks the interface, not `JavaProvider`. The older constructors of `ExperienceTool` (two to five
  arguments, 154 test constructions) and the one-argument `RunTestsTool` constructor (26), which build a `JavaProvider` of their
  own, go when no tool builds a provider itself. Check: `LanguageProvider` declares `tools(...)`; `ShippedTools` names no
  `JavaProvider`; no tool class constructs a `JavaProvider`.
  [proposed at C4, ledger 28k-C4-5, awaits his word] where the 33 Java tool classes live: `.java` reaches `.tools` in 23 rows and
  `.tools` reaches `.java` in 6 (tests excluded), so the two packages depend on each other until the Java tool classes move to
  the Java side of the engine.
  [added at C5, ledger 28k-C5-5, -8, -11, -12, -14] what E18 also pays, each with its check: (a) the composition root takes the
  directories and settings from `EngineHost` and sets `EngineEnvironment` from it in `assemble` only, once (not also in
  `JawataApplication#start`); `CoverageStore` and `RuntimeArtifactStore` lose their no-argument constructors; `EngineDirectories`
  gains `dataDir`, `fieldDir`, `memoryRoots`, and the five hand-read workspace-layout rows (`osgi.instance.area`,
  `jawata.workspace.root` in `JawataApplication.resolveWorkspaceRoot`, `user.home`, the shared store folder of `H2ExperienceStore`)
  go through them; check: `System#getProperty` rows under `org.jawata.mcp/src` = 15 or fewer, all of them the JVM's own facts.
  (b) `SettingKey` reads itself (default and parse in the key); the readers of `StoreBackups`, `SeatRules`, `StoryWriter`,
  `TranscriptStore`, `SchemaMigrations` hold a `SettingKey`, not a string; the `getenv`, `Boolean.getBoolean`, `Integer.getInteger`
  host-owned reads move to keys; check: a scan over those four call forms finds none outside `ResidentSettings`.
  (c) `EndpointPolicy#key` becomes `Optional<String>`; the transport authenticates only when a key is present and refuses a keyless
  endpoint on any address but loopback at bind time (his ruling A3-1: no key in Eclipse); `kind()` is dropped from contract §4.2.
  Check: a keyless loopback transport answers a request with no `Authorization` header; a keyless non-loopback transport does not
  construct. (d) one owner for "may this change the workspace": `WorkspaceFileWatcher` and `AddProjectTool`/`RemoveProjectTool`
  ask `HostWorkspace`; a test that every mutating door refuses on a non-owning host.
- **E20** `move(kind=method, symbol=org.jawata.core.JdtServiceImpl#lookupCompilationUnit,
  targetType=org.jawata.core.ModelLookup)`. Check: `ScopedJdtService` no longer references
  `JdtServiceImpl`; their suites green.

**Design:** `JawataEngine`, `ToolCalls`, `EngineApi`, `EngineFace`, `EngineState`, `McpEndpoint` as
contract §4.3; one tracker for both plug-in kinds (§7); `EngineHost` as §4.2.

**Tests:** the face test and the loading-then-44 test written first (red before E19).

**Exit criteria:** each check; full suite at the checkpoint, 0 failed.

**C6 — P-CHECK** (auditor: spec D1 body; contract §4.3, §7, §8, §17 E18–E20; this stage). Architect against
§1, §7, §10 (Service Layer, Whiteboard). Production callers: `JawataEngine#assemble`, `ToolCalls`, the
tracker, `ModelLookup`. E2E **P6**: during start the engine answers "loading" through `health_check`, then
44 once ready; one Java tool and one neutral tool answer through the same entry.

### Stage 7 — E21–E22: the headless host bundle and the exported API (1 d, est.)

DEPENDS ON: Stage 6. PARALLEL WITH: 12, 13, 14. RESOURCE: cpu, artifact.

**Deliverables:**
- **E21** [build] `org.jawata.resident` + `build/resident`; the class and package moves of revision 1's
  E15 (contract §5: `JawataApplication` and its extension moved from `org.jawata.mcp/plugin.xml` lines 4–8,
  `ResidentHost`, `ResidentJavaBinding`, `ResidentLifecycle`, `.workspace` and `.resolve` as listed).
  Check: R1, R3, R4, R5, R10–R12 = 0; boot smoke; full suite.
- **E22** [manifest] export `.engine` 1.0.0; optional `Import-Package` for `com.sun.net.httpserver`,
  `com.sun.jdi*`, `com.sun.tools.attach`. Check: resident boot smoke; debug suites green.

**Design:** contract §5; "Stays in `org.jawata.core`" list unchanged; the start id
`org.jawata.mcp.application` keeps working for `JawataBoot` (contract K7, Q1).

**Exit criteria:** every R rule of the measurable-expectations table that applies to the engine at its
target; the READY line, exit codes, token file, `workspace.json` and `residents.json` handling equal the
Stage 0 goldens; full suite, 0 failed.

**C7 — P-CHECK** (auditor: spec D1 body; contract §5, §9, §14, §17 E21–E22; this stage). Architect against
§2.1 (who may know whom) and §14. Production callers: `ResidentHost`, `ResidentLifecycle`. E2E **P7**: the
resident starts from the new bundle layout, loads `workspace.json`, writes its token file in the golden
shape, and a sibling listed in `residents.json` is reached as before.

### Stage 8 — the ring-1 surface, the stand-in provider, and Eclipse notes in the sibling registry (1 d, est.)

DEPENDS ON: Stage 7 (the final package layout the purity scan reads; the whiteboard from Stage 6).
PARALLEL WITH: 12, 13, 14. RESOURCE: cpu, artifact.

**Deliverables:**
- Abstract contract tests per port (`HostWorkspaceContract`, `ReconcilerContract`,
  `WorkspaceWritesContract`, `PersonChannelContract` *(CORRECTED 2026-10-26 on his ruling: the port and its headless implementation are Stage 9 work and the contract is finished at Stage 10; only the Eclipse implementation waits for Stages 16 to 19. The earlier C8 note, "EngineHost defers person() to Stages 19-21", was the agent's, not the contract's, and is withdrawn; ledger 28k-C8-9, 28k-C9-6)*, `SymbolAnchorsContract`, `BuildVerdictContract`,
  `TestRuntimeContract`, …) run against the headless implementations, the Java provider and a `FakeHost`
  (contract §18 ring 1). Jawata-eclipse reuses them in Stage 16.
- `FakeLanguageProvider`, importing no Java tooling: the engine assembles with it alone, and the neutral
  tools (`experience`, `hire`, `field`, `health_check`, `refactoring` apply / undo of a plain text file
  change gated by the fake verdict) work with no Java at all (the C++ slot, spec D1 "the stand-in provider
  plugs in without Java").
- The purity scan: the class files of `org.jawata.spi` and the neutral packages reference no
  `org.eclipse.jdt`, `org.jawata.core` (except `.host`), `org.eclipse.ui`, `swt`, `equinox.app`,
  `System.exit` (constant-pool scan with a positive control: a planted reference turns it red).
- **The engine reads a member's declared source roots (added at C14, the engine half of contract S4).**
  Studio's Stage 14 writes `workspace.json` with an additive `"sourceRoots": { "<project path>": { "main":
  [...], "test": [...] } }` for an IntelliJ module that has no build file (from its `.iml`). The reconciler
  (moved behind its port at Stage 1) passes them to the Java provider, which mounts exactly those folders
  as the member's source roots, the test ones marked test, instead of discovering roots; a member without
  an entry loads as before. Tests first: a member with an entry mounts `core/java` (main) and `core/test`
  (test) and not `core/src`; a member without one is unchanged. E2E promise **P8-S4**: the dist loads
  studio's fixtures `src-tauri/test-fixtures/intellij-without-build` and `intellij-root-plain` (a module
  that names `src` with a merged `core/java`, and a nested Maven module listed beside it) through a
  `workspace.json` carrying their `sourceRoots`, and `inspect(kind=project_structure)` shows those roots
  and the nested Maven module as its own project. Until this step lands the
  field is written and read by nothing (declared at C14, not hidden).
- The canonical note fixture set (R13), from contract §14.1 schema 1: live, stale pid, reused pid (start
  time differs), malformed, newer major, absent folder — under
  `org.jawata.mcp.tests/test-resources/engine-notes/`. Studio (Stage 20) and the plug-in (Stage 16) test
  against byte-identical copies, checked by digest against this set.
- `org.jawata.mcp.models.SiblingRegistry` also reads `<OS cache folder>/jawata-studio/engines/*.json`
  (contract §14.1: consumer); a live note joins the sibling list with its endpoint and no key; a stale one
  never does; `residents.json` handling unchanged.
- **A host needs only the exported `.engine` API (from C7, ledger 28k-C7-4).** `JawataApplication` now builds
  the engine's collaborators itself (`RefactoringChangeCache`, `RuntimeSessionRegistry`), closes the engine by
  reaching into its fields (embedding backfill thread, scheduled backup thread, `ExperienceStore`) and carries
  about 70 lines of `WorkspaceIdentity` wiring, which is why the engine exports `change`, `knowledge` and
  `runtime` unversioned beside `engine` 1.0.0. An engine-side factory builds those collaborators,
  `engine.stop()` owns the shutdown of backfill, backup, store and transport, and the identity wiring moves
  into the engine, fed from `host.directories()` and `host.workspace().folders()` (`extract kind=method`, then
  `move kind=method`). The `FakeHost` above assembles the engine through that one door; the Eclipse host
  (Stage 16) then needs no more. Check: `find_quality_issue(kind=forbidden_edge, from=org.jawata.resident,
  forbidden=org.jawata.mcp.change)` and the same for `.knowledge` and `.runtime` are 0, and the engine's
  `Export-Package` no longer lists those three.
- **The headless readers leave the engine's directories (from C7, ledger 28k-C7-5).**
  `DefaultEngineDirectories` still carries `findWorkspaceJson`, `readProvenance` and `readProjects`, which only
  the resident's application and `JawataEngine#openRealStore` call; contract line 651 says the Eclipse host has no
  `workspace.json`. Provenance goes behind `EngineDirectories` and the three readers move into
  `org.jawata.resident`. **As built (ledger 28k-C7-5, commit ca70f3ba): two readers moved, `readProvenance` and `readProjects` (now `org.jawata.resident.workspace.WorkspaceJson`); `findWorkspaceJson` stayed in the engine because `resolveWorkspaceRoot` uses it.** Check: the `FakeHost` assembles the engine with no `workspace.json` anywhere (this proves the host works, and passed before the move too, so it does not prove the readers left); **the check that can fail:** `search_symbols` for `readProvenance` and `readProjects` finds them only under `org.jawata.resident` and in no `org.jawata.mcp.engine` type (read 2026-10-28 in the loaded workspace: `readProvenance` one hit, `WorkspaceJson`; `readProjects` hits in `WorkspaceJson` and in the Eclipse plug-in's own unrelated `EclipseJdtService#readProjects`; `findWorkspaceJson` one hit, `DefaultEngineDirectories`); before ca70f3ba the engine class carried them, so the same search was red. It is re-run at the Stage 25 front-door gate.
- **Contract §5 records the Stage 7 layout (from C7, ledger 28k-C7-6).** The importer classes
  (`ProjectImporter`, `ClasspathApplier`, `ClasspathCache`, `ExternalBundlePool`, `ImportResult`,
  `DependencyResolutionException`) are in `org.jawata.resident.project`, not `.workspace`, and `BuildSystem` is a
  top-level type that stays in `org.jawata.core.project` with `SourceRootClassifier`; amend §5 and the
  "Stays in `org.jawata.core`" list to say so. Check: the contract's §5 table names those packages.

**Tests:** write the sibling tests first (red before the change): `SiblingPeek` reaches a live note fixture
and refuses a stale one; the newer-major note is reported, not guessed.

**Exit criteria:** the fake provider assembles the engine with no Java bundle and the five neutral tools
pass; the purity scan green with its control; the sibling tests green and red with the change reverted;
the three forbidden-edge counts above are 0 and the contract §5 table is amended; the symbol search above finds the two headless readers only under `org.jawata.resident`; full suite, 0 failed.

**C8 — P-CHECK** (auditor: spec D1 body, spec D9 body; contract §4.5 last paragraph, §14.1, §18 ring 1;
this stage). Architect against §4.5, §11 (Self-Registration), §12 duplicate on the two engine lists.
Production callers: the note-reading member of `SiblingRegistry` (its production caller is `SiblingPeek` /
`WorkspaceIdentity` — name the file and line). E2E **P8**: the stand-in provider, dropped as a bundle into
a copy of the built dist, makes `health_check` list its language beside `java` and its tool beside the 44;
a note fixture placed in a scratch `engines` folder of a live dummy process is reached by the sibling path
over MCP, and the same note with a dead pid is not.

### Stage 9 — the D1 release gate (0.5 d, est.)

DEPENDS ON: Stage 8 (all D1 code). PARALLEL WITH: 12, 13, 14. RESOURCE: cpu; human (the ask).

**Deliverables:**
- The E2E gate P0–P8 from a fresh clone, against the built dist.
- Studio starts the built dist on a scratch workspace (studio's own start path, not a dev build); Claude
  Code connected to it lists 44 tools; Cursor: its deployed MCP entry read and the endpoint asked over MCP
  (not launched).
- The as-built architect run over D1 (`/refactor`): for each D1 capability (the SPI ports, the Java
  provider and its three ports, `ChangeContext`, `JawataEngine`, `ToolCalls`, the tracker, `ResidentHost`,
  the sibling note reader), the production code that calls it, file and line, by the incoming call
  hierarchy; a capability whose callers are all tests is not delivered.
- **The contract finished for the headless host** (his ruling, 2026-10-26: *"The contract has to be finished
  at stage 10!"*; ledger 28k-C9-6). Everything the contract names for the engine and the headless host
  exists before the release, so 28h starts on all of what contract §8 lets it rely on: `PersonChannel` (the
  port in `org.jawata.spi`, the headless implementation, `EngineApi.person()`, `PersonChannelContract`),
  `HostCapabilities` with `languages` (the engine awaits the set the host declares, `LoadProjectTool` is
  built inside the Java provider, `Wiring` drops `JavaBinding`), and the neutral refactoring tools re-based on
  the provider port so the five `JawataEngine` Java references (28k-C9-4, his ruling: fix) go to zero and the
  provider's verdict and paths with `ProviderContext` are what production uses. The Eclipse implementations
  of these ports stay Stages 16 to 19; the ports and the headless side do not.
- **The re-basing, in steps** (design from the 2026-10-26 read of the ten neutral tools; each step ends compiled, its
  tests green, committed). The neutral tools hold `Supplier<IJdtService>`; they come to hold ports a language answers.
  New port `org.jawata.spi.lang.LoadedWorkspace` (plain types only: `projects()`, `project(key)`, `defaultProjectKey()`,
  `wasRecentlyDropped(key)`, `addProjectAt(path)`, `removeProject(key)`, `reresolveWorkspace()`, `display(path)`,
  `resolvePath(raw)`, `problems()`, `scoped(key)`), answered by `LanguageProvider.workspace(context)` and read through
  `ProviderPorts`. Java's answer is its own service: `IJdtService` implements the port as a role (default methods; the
  workspace health probe moves into `org.jawata.core` to let it), so every existing `() -> service` call site in the
  tests still compiles and the neutral tools take `Supplier<? extends LoadedWorkspace>`; the stand-in answers none. A
  neutral base `WorkspaceTool` does the gate and the `projectKey` scoping over it, as `AbstractTool` does for Java's
  tools. Contract §4.1 said nothing is added to `IJdtService`'s 24 members; it still has those 24, and gains a role
  supertype, recorded as revision 2.6.
  9.1 the port, Java's answer, the stand-in's, `LoadedWorkspaceContract` · 9.2 `health_check`, `project` and its three
  delegates, `field`, `hire` (the last two hold the type only by signature) · 9.3 `compile_workspace`,
  `refresh_workspace` (the rebuild already goes through `BuildVerdict`; they stop building `JavaBuildVerdict` by hand) ·
  9.4 `get_diagnostics` · 9.5 `run_tests` (scope resolution and framework detection behind `TestRuntime`) · 9.6
  `experience` (describe and duplicate_check over source units behind a port) · 9.7 the refactoring lifecycle (apply,
  undo, inspect, plan over the provider's `ChangeContext`) · 9.8 `Wiring` loses `JavaBinding`, `load_project` is built
  inside `JavaProvider.tools`, `JawataEngine` names no Java type, the purity scan's named list is empty, the cumulative
  gates and the fresh-clone suite are re-run.
- The release ask to him: what the release proves (each D1 Measure clause with its front-door result),
  version proposed (the contract's note example names `engineVersion` 4.5.0; the number is his).

**Exit criteria:** every D1 Measure clause has a front-door result (44 tools for studio and today's clients;
suite green; the stand-in provider without Java; the core importing no Java-compiler code by R11, R12 and
the purity scan with an empty named list); every port in contract §2.3 and §8 exists with a production
caller; zero capabilities with only test callers **except the two he ruled kept as preparation** (his ruling,
2026-10-26, 28k-C9-3: the write mode and refusal on `WorkspaceWrites` for Stage 18, and `EngineFace` for 28h);
the ask sent.

**C9 — P-CHECK** (auditor: spec D1 body and Measure; this stage; the as-built list). Architect: the as-built
run above is this checkpoint's architect run.

### Stage 10 — the headless release (0.25 d, est.; on his word)

DEPENDS ON: Stage 9 (the contract finished for the headless host) and his word. PARALLEL WITH: 12, 13, 14. RESOURCE: human, then cpu and remote.

**Deliverables:** on his release word, one go: release notes, version bump (map every version occurrence
before bumping), gates, push, tag, CI, the latest check. No streak gate on an ordinary release (his ruling
2026-10-16).

**Exit criteria:** the tagged release is the latest; its dist passes P0–P8 when downloaded; studio picks it
up.

**C10** — summary only; the release's own gates are the checks.

### Stage 11 — dogfood the headless release, patch, implementation audit (0.5 d, est.)

DEPENDS ON: Stage 10. PARALLEL WITH: 12, 13, 14, 15, 16 (reading and probing; its builds take turns with
theirs). RESOURCE: token, cpu.

**Deliverables:**
- Work the released engine in anger on real targets (this repository's own workspace, the jawata-dev
  workspace through studio): every D1 claim enumerated, not the one component last touched — all 44 tools
  answer, memory's anchors resolve, a refactoring plan applies and undoes, `run_tests` runs, siblings are
  reached.
- Findings → fixes → a patch release on his word; or a recorded "clean, no patch" with the probes that
  prove it.
- A fresh-context implementation audit of the released code against the spec's D1 BODY and Stages 0–9 of
  this plan, checking bodies, never the Measure line alone.

**Exit criteria:** patch shipped or clean recorded with probes; the implementation audit's verdict maps
every D1 body clause to evidence.

**C11 — P-CHECK** (auditor = the implementation audit). Architect watch over the patch, if any.

### Stage 12 — the fifteen 28i rows in `jawata-chat` (2 d, est.)

DEPENDS ON: nothing (his decisions for C13-8 and C12b-12 before those two rows). PARALLEL WITH: Stages 1–11,
13, 14. RESOURCE: token; cpu for `npm test` (never beside a `jawata-mcp` suite run).

**Deliverables** (one commit per row, each with its test; ledger `findings-28i.tsv` updated to `done` with
`closed_by_test`, or re-homed by his word; first read each row's current state — some may be partly done):
- **C13-6** the controller reports the turn change itself, so a relay never folds the reducer.
- **C13-8** (his decision) the ready intent carries the page's contract version and the core refuses a
  mismatched page.
- **C12b-12** (his decision) the versioning of the two intents and the message for a relay; the session
  ends through `ChatSessions`, not a host action.
- **C17-5** a root build (composite projects and a root `tsc -b`, or a root build script) so one package
  builds on a fresh clone, and a stated way another repository consumes the packages (`jawata-eclipse`
  uses it in Stage 21).
- **C20-3** a field-level pin of the view messages (a `VIEW_MESSAGE_FIELDS` record over the message union)
  replacing the name regex.
- **C20-4** the wiring findings named in the row, each fixed or named as kept with a reason.
- **C20-7** a test that pins the extension's binding of `attachPage`.
- **C21-7** the pending show request cleared when the page goes away; a page whose first seat is refused
  still registers its show listener.
- **C19-3** the two loose guards tightened (the meter matched by role, the dots checked as an animation).
- **C19-6** the theme test pins which editor variable each input maps to (the Eclipse map follows in
  Stage 21).
- **C13-10** (leftovers) the error boundary for a crash after ready (the chooser's confirm is Stage 21).
- **C7-4** the shared smoke text: re-read the scripts as they are now; if the duplication still stands,
  move it into one library with a static test that no script uses a fixed-position click. **Never run the
  smoke scripts** (desktop rule). Eclipse adds no smoke script of this kind.
- The chat-side half of **F11**, **C11-5**, **C56-3**: the view stream's contract pinned for outside
  consumers; the host-port reads an in-page core with a Java host must preload, named in the port
  contract; every chat command a harness needs takes its arguments.

**Exit criteria:** each row's new test is red with its fix reverted (control); knip clean; root `npm test`
green; the 28i view goldens unchanged except where a row names the change.

**C12 — P-CHECK** (auditor: spec D3 and D12 bodies verbatim, each row's ledger text verbatim; this stage).
Architect watch against `ARCHITECTURE-acp-host-contract.md` and this contract's §2.1 rule "the chat → the
engine API" (must not). E2E: `jawata-chat`'s own replay of R1–R3 in its editor test stays green (its
existing front door); no new promise in the 28k scripts until Stage 21.

### Stage 13 — `jawata-eclipse`: the repository, the build, WikiText, the terminal (1 d, est.)

DEPENDS ON: nothing in the split (his steps 1 and 2). PARALLEL WITH: Stages 1–12, 14. RESOURCE: token; cpu for
Tycho runs (never beside a `jawata-mcp` suite run).

**Deliverables:**
- `/home/harald/CursorProjects/jawata-eclipse`: `git init`; the commit-msg hook copied from `jawata-chat`
  (`scripts/commit-msg`, installed the same way) with its test; `LICENSE` AGPL-3.0; `NOTICE` carrying the
  section 7 permission for Eclipse components copied from `jawata-mcp/NOTICE` (commit `6f01dc52`); a README
  of a few lines; `.gitignore` with `.work/` (downloads live there, each in its own folder).
- A Tycho 5.0.4 build: a target platform on the Eclipse 4.41 release repository plus Mylyn WikiText;
  `bundles/org.jawata.eclipse`, `bundles/org.jawata.eclipse.chat` (empty shells), a test bundle, a feature,
  a local update site; `xvfb-run mvn -B verify` builds it.
- R9 recorded: `jawata-mcp` depends on nothing in `jawata-eclipse`; `jawata-eclipse` consumes only released
  engine bundles (from Stage 15).
- **D6 — DONE 2026-10-23 (817bbca), his option B:** `.md` opens in jawata's editor (WikiText's editor with a pipe-table block, commonmark reading the table shape), the preview shows every table of the signed 28k spec; in both real downloads (`scripts/28k-e2e.sh` 12 of 12, clean log). Original text: the feature brings in Mylyn WikiText; in a clean 4.41 Java download with the update site
  installed (p2 director, headless), a PDE test in Xvfb opens a copy of a spec `.md` file and shows source
  and preview; the preview's HTML contains the spec's tables. **If the tables do not render: stop for his
  decision** (his step 4).
- **D7 (Linux):** in the 4.41 Java and RCP downloads with the update site installed, a PDE test in Xvfb
  opens Eclipse's own Terminal on a local shell and reads that it runs bash. If a download carries no
  terminal, the D7 premise ("which the Eclipse Java and RCP downloads ship") fails: stop for his decision.
- `scripts/28k-e2e.sh` with promise **P13**: the built update site installs into clean 4.41 Java and RCP
  downloads (Linux, director) and Eclipse starts in Xvfb with the plug-in present.

**Exit criteria:** the build green; the hook refuses an AI trailer and passes a plain message; D6 and D7
(Linux) shown by their tests or stopped for him; P13 green.

**RESOLVED 2026-10-23 (a4ee9b7): the deviation below is withdrawn** — D6 and D7 now run inside both real downloads (`scripts/28k-e2e.sh`, Tycho's p2Installed mode on the installed copy; 10 of 10, control red). Kept for the record: **DECLARED DEVIATION (C13 audit finding 3, ledger 28k-C13-3; raised to him in the C13 summary):** D6 and D7
are proven in Tycho's PDE test runtime, not inside the downloads with the update site installed, as worded
above. What closes the gap: the test runtime and both downloads carry the same versions
(`org.eclipse.terminal.connector.local` 1.1.200.v20260812-1204, `org.eclipse.mylyn.wikitext.markdown`
4.12.0.v20260708-1502, measured by the auditor), and P13 shows WikiText's Markdown editor and the
Terminal's local shell resolved in both started downloads with the site installed (P13 checks WikiText's Markdown support, `org.eclipse.mylyn.wikitext.markdown.ui`, not the editor bundle itself). **A relaxation of the plan's wording: needs his word** (asked in the C13 summary). D6's table half runs
only with `-Pd6-tables` until his decision; the default build is green and builds the site.

**C13 — P-CHECK** (auditor: spec D6, D7, D11 bodies; contract §6, §13 rows for `jawata-eclipse`; this
stage). Architect against §2.1 (the plug-in repository's place) and §16 first row.

### Stage 13b — D14: comment callouts in the Markdown reader (1.5 d, est.; Amendment 1, unsigned)

DEPENDS ON: Stage 13 (the reader `SpecMarkdownEditor`, done in 817bbca) and his signature of the spec's
Amendment 1. PARALLEL WITH: Stages 1–12, 14. RESOURCE: token; cpu for Tycho and PDE runs (never beside a
`jawata-mcp` suite run).

**First check, before any code:** whether WikiText's preview shows callouts when CriticMarkup is rewritten
to HTML before WikiText renders it, with no renderer of ours. If it cannot: stop for his decision (spec,
Risks row 9).

**Deliverables** (in `jawata-eclipse`, `bundles/org.jawata.eclipse`, package `org.jawata.eclipse.specs`): a
parser of the three marks (comment, addition, removal); the rewrite step in front of WikiText; the callouts
in the preview; two authoring commands on the selected text ("Comment" inserts a comment mark after the
selection; "Suggest change" marks the selection as removed and opens an addition after it); commands to
accept, reject and resolve, each editing the file and nothing else.

**Tests:** unit — each mark parses; a mark inside a code block, and an unclosed mark, stay text; "Comment"
and "Suggest change" produce the expected text for a selection. PDE in Xvfb — a fixture `.md` holding one
comment made with the command, one suggested change made with the command, and one addition and one
removal typed by hand shows five callouts in the preview; accepting an addition writes its text and its
callout is gone; rejecting it removes the mark and leaves the text as it was; resolving the comment removes
it; the file's bytes outside the touched mark are unchanged. Control: with the rewrite step switched off
the callouts are absent and the test is red.

**Exit criteria:** D14's measure shown; the ux seat's render check done; P13b green.

**C13b — P-CHECK** (auditor: spec D14 body and Measure, Risks row 9; this stage). Architect against §2.1. The
ux seat on the callouts and the five commands, rendered in Xvfb. E2E **P13b**: in the Xvfb Eclipse of the
built update site, the fixture shows five callouts.

**Step 21.15, the one live turn he allowed (2026-10-29; jawata-eclipse 5d64a90, local, not pushed):** `scripts/28k-live-turn.sh` runs `LiveTurnTest` in a fresh Java download (Haiku, three prompts, `claude-agent-acp@0.93.0`); every ordinary build leaves it out. Run 1 PASSED the written criterion ("a completed tool call with a jawata title"): all 3 prompts ended, but the completed calls were `mcp__jawata-javata-dev__health_check`, `...search_symbols`, `mcp__jawata-orb-strategy__search_symbols`, `mcp__jawata-patterns__search_symbols`, `...rename_symbol`, i.e. HIS OWN jawata servers, which the agent found in his Claude settings; none was the engine inside Eclipse (`mcp__jawata__*`). So run 1 does NOT prove D3. His repositories were not changed by it. The check is now tightened to `mcp__jawata__*` and the agent gets a config folder holding only the login; a dry run with a recorded agent compiles and goes red. Whether the engine inside Eclipse is reached by a real agent is therefore still UNPROVEN: it needs a second run, which is beyond his "one run": asked at C21.

**C13b follow-up (2026-10-29):** ledger row 28k-A13b-4 (blank-line stop with Windows line endings) fixed in jawata-eclipse 04278d7; full Linux check 63 passed, 0 failed.

**His answers of 2026-10-29 (typed in the chat, with four screenshots):** (1) a second real agent run: **Yes** (cheapest model, three prompts; run after the current Linux check ends). (2) Why Eclipse's own Terminal could not be used: Eclipse has only the Console, which shows output and takes no input; then the CDT terminal is a view that shows no terminal until one is opened in it, which is inconvenient and ugly. This is the reason for the jawata terminal; recorded as the answer to the open question of C13c. (3) The jawata terminal: **"Show"** (he wants to see it: a picture of the view is produced by a test in the Xvfb Eclipse and sent to him). (4) The three small UX fixes (Show View description, fixed colours and font, copy/paste and dragging the edge): **Yes, build them.** (5) Push of jawata-eclipse: **Yes**; done 2026-10-29, 69 local commits to ffaeb31 (author check: all Harald Wegner, no credit line). (6) Commit of the jawata-enterprise ledger, spec and terminal architecture note: **Yes**; committed b48f945, not pushed. (7) Asked to be explained: what the S20 studio release is, why `git pull --rebase` is needed, and why Stages 25-27 depend on Stage 24; answered in the chat the same day, his decision on each is open. (8) Decisions owed at later checkpoints: **OK**, raised at each checkpoint.

**Step 21.15, second live run (2026-10-29 13:48, his "Yes"; jawata-eclipse d1932e6; engine 4.4.20):** `scripts/28k-live-turn.sh` PASSED (1 test, 0 failures). The agent (claude-haiku-5-5, a Claude configuration folder holding only the login) was started by the chat in Eclipse, was offered the engine inside Eclipse, and made these tool calls, each completed: `mcp__jawata__health_check`, `mcp__jawata__search_symbols`, `mcp__jawata__rename_symbol` (plus its own ToolSearch calls); all 3 prompts ended. The tool names carry the server name the chat offers (`jawata`), not the person's own servers, so this is the engine inside Eclipse. D3 (a real agent reaches the engine through the Eclipse chat) is shown. Not shown by this run: the contents of the rename's result (the test requires completion, not the changed files), the live half of P22b (asking Claude in the chat for a commit draft), and any claim for a model other than haiku. Two runs have now been spent; a third (the draft ask) waits for his word at C22b.

**C13b status (2026-10-28; jawata-eclipse commits d9705fb and the fold after it, local, not pushed):** shipped: `CriticMarkup` (reads the three marks, skips code and unclosed marks, writes them as inline HTML), the rewrite in `GfmTablesMarkdownLanguage.processContent` in front of WikiText, `CalloutCommandHandler` and five commands in the editor's context menu (Comment, Suggest change, Accept, Reject, Resolve). First check passed: WikiText's Markdown passes inline `span`, `ins`, `del` and `div` HTML through to the preview, so no renderer of ours. Tests: 14 unit tests and `CalloutsTest` in the real editor with the real commands (five callouts on the fixture; each command edits only its own mark; the saved file read back from disk is plain text and holds the marks that are left). Controls: with the rewrite step switched off `CalloutsTest` is red; the two newest unit tests are red without their change. Render check by the agent in Xvfb (comment bubble, red struck-through removals, green underlined additions, a mark in a code block stays text, the context menu carries "Comments and changes"); this is not a run of the ux seat. **Audit, fresh context, round 1: REFUSE on one finding** ("the file stays plain text" and "an agent sees the same marks" had no test that could fail): folded by the saved-file test; the repairs are checked by running them, not by a second round. Notes kept: the menu contribution itself has no test (the commands are tested through the handler service); Accept and Reject also remove a comment, as Resolve does; **C13b closed 2026-10-28:** audit round 2 (the same auditor, continued with only the findings and the repairs) SIGN-OFF, all three findings closed, no new blocking-class instance. Architect watch run (seat loop; against §2.1): the rewrite step in front of WikiText is a design fix (no renderer of ours, the specs package depends on WikiText and Eclipse UI only, nothing on `jawata-mcp`); three rows kept, none blocking: 28k-A13b-1 (a five-action enum instead of the handler's switch), -2 (DELIBERATE DUPLICATE: the input dialog across the chat-bundle boundary), -3 (`Edit.applyTo` has only test callers). Limit stated: the catalogue holds jobs only for the members this stage wrote, so D-SIX was not checked against the older `SpecMarkdownEditor` and `PipeTableBlock`. ux (agent self-run of the seat's census, not a hosted seat run): 7 blocks rendered (three callout looks, the five-item submenu, the comment dialog, the command descriptions, the menu mouseovers); mouseovers were missing and are added; 28k-A13b-5 proposes dropping Accept and Reject from comments (Resolve is their verb); 28k-A13b-4: CRLF files let a stray opener run across a paragraph. **P13b in a download, run 2026-10-28 (jawata-eclipse commits after e35e8fa; `docs/os-check-linux.md`): 57 promises passed, 0 failed, P13b green in the Java and the RCP download, after two defects the run found and I fixed:** (1) the rewrite of the marks into HTML also fed WikiText's source colouring, whose positions are in the original text, so the longer text sent its partitioner outside the document and an exception landed in Eclipse's log (found by the existing D6 log check in both downloads); the rewrite now applies only when the parser builds HTML for the preview; (2) the callout test's preview waits were satisfied by an empty page and the preview was not rebuilt from the edited document in the RCP download; the waits now expect exact counts and the helper shows the Source tab before the Preview tab. A defect lesson: a rewrite that changes the text's length must never reach a reader that maps positions back to the file.

### Stage 13c — D7: the terminal's rendering, beside his own (0.25 d, est.; his look; Amendment 1, unsigned)

DEPENDS ON: Stage 13 (the Linux terminal of D7, done) and his signature of Amendment 1. PARALLEL WITH:
Stages 1–12, 14. RESOURCE: token; human.

**Deliverables:** a scripted fixture (colour bars, box-drawing lines, a window resize) shown in Eclipse's
own Terminal inside the Xvfb Eclipse of the built update site and captured as a screenshot, next to the
same fixture in a terminal on this machine at the same size; and his own look on his desktop, in the
installed Eclipse, with a real Claude Code session next to his terminal. His verdict is recorded here. If
it falls short, stop for his decision (spec, Risks row 7). (Superseded 2026-10-28: Amendment 1 turned this into building the terminal of ours; see the status below.)

**Exit criteria:** both captures delivered; his verdict recorded in this plan.

**C13c — P-CHECK** (auditor: spec D7 body and added measure, Risks row 7; this stage). No architect run:
nothing is built. No E2E promise: a human look is not a promise a script can fail.

**C13c first measurement (2026-10-28, jawata-eclipse 4bcab9d, `docs/terminal-render/`):** Eclipse's own Terminal in a virtual X11 screen: typing works (a typed command ran and printed), 256 and true colours and bold, italic, underline, reverse are drawn, but the horizontal bars of box-drawing characters are missing and frames break, block characters are partly drawn and emoji show as `??`; changing the terminal font to DejaVu Sans Mono changed nothing. So his ruling (a terminal like VS Code's) stands on the rendering evidence; the claim that one cannot type into it is NOT reproduced here and is asked back to him (which Eclipse, which desktop session). Same output in a terminal beside it at the same size is not yet captured. **Built since (jawata-eclipse 2599246 to 12c9ad2, local, not pushed):** the terminal of ours: bundle `org.jawata.eclipse.terminal` (xterm.js in the SWT Browser, the person's own shell on a pseudo-terminal through Eclipse's own native terminal library; design in jawata-enterprise `ARCHITECTURE-terminal.md`). Tests in the real Eclipse: `TerminalViewTest`, `TerminalPageTest` (6: the size at the start, a typed entry, real key events, a change of the terminal's area, the shell's output with box lines, the close), `PtyShellTest` (3), `TerminalRealShellTest` (a typed command is run by the real shell and the frame characters arrive in the page as text; that they are DRAWN is shown by the picture, not by a test). Picture beside Eclipse's Terminal: `docs/terminal-render/jawata-terminal.png`: typing works, colours and styles drawn, the box is one closed frame, block characters and the emoji are drawn (Eclipse's Terminal: broken frame, partial blocks, `??`). NOT captured: the same output in a native terminal (gnome-terminal gave a blank screen in the virtual display). P13c is in `scripts/28k-e2e.sh`. **Measured 2026-10-29:** the full Linux check, both downloads, run after the update site was rebuilt from the tree (`fetch-engine.sh`, `build-chat-page.sh`, `xvfb-run -a mvn -B verify`): 59 promises passed, 0 failed (`docs/os-check-linux.md`); the installed terminal bundle in both downloads holds the new reader and page (checked in the installed jar). Two things found on the way, both fixed and measured: (1) the callout test (P13b) failed in about half of the full runs in the RCP download (2 of 5, 5 of 8, 4 of 8, 5 of 10): Eclipse's own pages (Sponsor the Eclipse IDE, Install Java 27 Support) load from eclipse.org a few seconds after start, take the window's activation, and the Markdown preview's browser leaves the window; the test now reads the Preview tab's own browser and takes the editor's activation back: 0 failures in 10 full runs (commit c8e1553). (2) The in-download run tests the INSTALLED copy of every jawata bundle, taken from the built update site (`repository/target/repository`, made by a full `xvfb-run -a mvn -B verify`), and rebuilds only the test bundle. `os-check.sh` does not rebuild the site: my first 59/0 of 2026-10-29 ran against a site built the evening before, so it tested new tests against the OLD terminal bundle; the 13 green terminal-class runs and the mutation runs were the same. Found by a mutation that stayed green. Rule: rebuild the site before a run that is meant to test a bundle change, and check the installed jar. Audit repairs (commits 3d5c240, 291e6eb): the shell's first output is no longer lost (the reader starts at the first listener; `PtyShellTest` has a test that goes red, and only it, with the old reader installed in the RCP download), a real key-event test and a resize test, wording fixed, and a skipped terminal test now fails the promise (Skipped: 0). Discrimination, measured on the installed page: without the page's key handler exactly the two key tests go red; without its resize listener exactly the resize test goes red. NOT tested: that the browser raises its resize event when the widget is resized (the test raises the event itself, because Eclipse's own pages rearrange the layout at random times in the RCP download). **Scoped re-audit (round 2, fresh context, artifact handed over):** 6 of 8 findings closed; two open were repaired (the start-size comment no longer claims the shell has the size before it draws; the Skipped count is gated); its notes N1 (the browser raising its resize event for a resized widget is not tested; it is part of his look at C13c, dragging the panel edge, and of Stage 24), N2 (the resize test waits for a settled size, 0 failures in 23 runs; known sensitivity to Eclipse's late layout changes) and N3 (the mutations ran on the installed copy of the page; the jar was restored and compared byte for byte) are recorded here. **Round 3 (same reviewer, repairs only):** 6 of 7 items closed; the stale-site check it examined was widened (poms, engine.version, chat.ref, repository and releng modules, bundle resources) and its comment now names what it cannot see (a deleted file, a file saved during the build, a tampered copy); shown by a touched pom.xml and engine.version stopping the run, an unchanged tree passing; the same reviewer then re-checked that one item and answered VERDICT: SIGN-OFF (2026-10-29), so C13c's audit stands signed off. Architect and UX rows: jawata-enterprise `findings-28k.tsv`, 28k-A13c-1 to 7 (uncommitted, as ruled). Last commit 12c9ad2, local. Waiting on: his look on his own desktop (type in it, drag the panel edge, copy and paste, run Claude Code in it).

### Stage 14 — studio reads IntelliJ projects (S4) (1 d, est.)

DEPENDS ON: nothing (contract: S4 depends on neither D1 nor Phase W; spec Approach). PARALLEL WITH:
Stages 1–13. RESOURCE: token; cpu for studio tests (never beside a `jawata-mcp` suite run).

**Deliverables:** studio reads the module list (`.idea/modules.xml`) and each module's folder into the
workspace definition; source folders of modules without a build file come from the `.iml` files
(contract S4); IntelliJ is a third workspace kind next to VS Code and jawata's own; two fixtures (with a
build tool, without one).

**Tests:** fixture tests over both projects, written first; the existing `.code-workspace` reader tests
unchanged.

**Exit criteria:** both fixtures load in studio with their modules; the ux seat on the changed list
(rendered through studio's render path, never his running studio), its findings folded; studio's tests
green.

**C14 — P-CHECK** (auditor: spec D9 body, the IntelliJ clause verbatim; contract S4; this stage). Architect
against §14 (studio's only changes). E2E: studio's own front door — the workspace definition built from a
fixture through studio's command, not a unit — added to studio's test run as promise **P14**.

### Stage 15 — W1: the released engine inside the plug-in's build (1 d, est.)

DEPENDS ON: Stage 10 (the released engine bundles), Stage 13 (the build). PARALLEL WITH: Stage 11.
RESOURCE: cpu, artifact (the update site).

**Deliverables:** the target platform carries the released engine bundles (`org.jawata.spi`,
`org.jawata.core`, `org.jawata.mcp`, `org.jawata.catalogue`) and their third-party jars from the released
dist; the feature includes them and never `org.jawata.jdtpatch` or `org.jawata.resident`; R8 checked by
listing the built p2 repository. **Design (C13 architect, ledger 28k-A13-3):** the engine bundles get their
own feature, `org.jawata.engine.feature`, holding only released engine bundles and reached through a third
target location (the released dist); `org.jawata.eclipse.feature` includes it, so R8 and R9 each have one
place where they are visible. R8's listing is already a promise in `scripts/28k-e2e.sh` from C13.

**Tests:** a PDE test that every included bundle resolves on Eclipse 4.41's own JDT (jawata pins 4.40
headless; Eclipse brings its own) and reaches RESOLVED or ACTIVE.

**Exit criteria:** R8 = 0; every bundle resolves on 4.41; P13 still green.

**AS BUILT (2026-10-28), jawata-eclipse `7888844`, local.** `features/org.jawata.engine.feature` holds eight
plug-ins: the four released engine bundles, Jackson (three bundles) and H2; `org.jawata.eclipse.feature`
includes it. The target's third location is a `Directory`, `.work/engine`, filled by `scripts/fetch-engine.sh`
from the release named in `engine.version` (4.4.17) after the archive's sha256 matches the digest GitHub
publishes (a corrupted archive is refused: exit 1, tried by hand). **Differences from the stage text, declared:**
(a) *"and their third-party jars from the released dist"*: only Jackson and H2 are taken from it. Of the dist's
65 bundles, 52 have a same-named bundle in Eclipse's own Java download; the other 13 are the five engine
bundles (the resident stays out by R8), Jackson ×3, H2 and four SWT fragments for other systems.
(b) JaCoCo: `org.jawata.mcp` requires `org.jacoco.core` and `.report`; the Java download carries them (through
EclEmma), the RCP download does not, and its director run fetched them from the release repository. They are
named in the target's first location and required, not shipped. (c) Tycho 5.0.4 resolves `${project_loc}` in a
`Directory` path one directory above what the name suggests (`<repo>/releng`), so the path is
`${project_loc}/../.work/engine`; a missing folder fails the build at the engine feature, it is not silent.
**Measures:** the default build runs 12 PDE tests, 0 failed (2 skipped as before); `scripts/28k-e2e.sh` 13 of 13
on the final run: R8 shows 10 bundles and none forbidden; P15/R9 shows the 8 shipped engine files byte-identical
to the release; the engine bundles are RESOLVED in the started Java and RCP downloads; the 12 PDE tests pass
inside both downloads, among them `EngineBundlesResolveTest` (the eight bundles resolve; `org.jawata.core` is
wired to Eclipse's own `org.eclipse.jdt.core`). **Controls, each red:** a tampered jar makes P15/R9 name it; a
planted `org.jawata.resident` file makes R8 name it; the engine feature left out of the test runtime fails
both PDE tests, naming `org.jawata.spi`. **Found on the way:** the engine feature, rebuilt for the in-download
test run with a newer qualifier, clashed with the installed one; the test module's engine requirement is now a
profile (`engine-in-runtime`) that does not apply to in-download runs. One run of the engine's promises (P3)
failed because another session was rebuilding the shared `jawata-mcp` dist at that moment; the rerun passed.

**C15 — P-CHECK** (auditor: spec D2 and D11 bodies; contract §9 R8, §13; this stage). Architect against
§2.1 and §16 first row. E2E **P15**: in the clean 4.41 Java download (Xvfb), the engine bundles are
resolved after install.

### Stage 16 — W2 + W5: the Eclipse host's read side, the Java binding, and the note (2.5 d, est.)

**Working breakdown (the editor's, 2026-10-28, before the stage starts; each step ends built, its tests green, committed locally in
`jawata-eclipse`).** The model is the headless host `org.jawata.resident.ResidentHost` (nine ports, `ResidentHost(workspace,
lifecycle, endpoint, settings, directories, javaBinding, reconciler, writes, person)`) and the entry `JawataEngine.assemble(EngineHost)`
then `start()`, `serve(transport)`, `stop()`. 16.1 the plug-in imports the engine's packages (`org.jawata.spi.host`, `.lang`,
`org.jawata.core`, `org.jawata.mcp.engine`; ranges `[1.0,2.0)`) and the ports that need no Java model: `EclipseEndpointPolicy`
(127.0.0.1, any port, no key), `EclipseEngineLifecycle` (stop without process exit), `EclipseDirectories` (the plug-in's state area),
`EclipseHostCapabilities` ("eclipse", languages `java`), `EclipsePersonChannel` (a background job), `EclipseSettings` over the
preference store; PDE tests per port. 16.2 `EclipseWorkspace` (the open projects; `ownsWorkspace` false; `onFoldersChanged`) and
`EclipseReconciler` (`refreshLocal`, join the build; names it built), `EclipseWrites` refusing by name until Stage 18. 16.3
`EclipseJavaBinding` and `EclipseJdtService` over the live Java model, the biggest step: first read `JdtServiceImpl` and
`ModelLookup` in `org.jawata.core` to see how much of the 24 members the live model already answers. 16.4 `EclipseHost` and the DS
component that assembles and starts the engine off the UI thread and stops it at shutdown. 16.5 the note writer (contract §14.1) and
the memory notice. 16.6 the fixture tests (m2e, Buildship, PDE projects; the setting-file snapshot), the contract tests, and
**P16** in `scripts/28k-e2e.sh`.

**An open design question for C16, found at the start:** the Stage 8 contract tests are source in `jawata-mcp`'s test tree
(`org.jawata.mcp.contract`), shared there by a source include (ledger 28k-C8-14); no released bundle carries them, and R9 says
`jawata-eclipse` consumes only released engine bundles. Proposed: `scripts/fetch-engine.sh` also fetches the contract test sources from
the tag `v<engine.version>` of `jawata-mcp` (GitHub's source archive) into `.work/`, so the Eclipse tests run the very contracts of the
released engine; the alternative is a test-support bundle in the engine release (a change in `jawata-mcp`, which the 28h session now
leads). Raised at C16 with this recommendation.

DEPENDS ON: Stage 15 (the engine in the build); Stage 8 (the contract tests and the note fixtures); Stage 6 (E18 item (c): the
keyless endpoint, ledger 28k-C5-14; the C16 e2e needs a client with no key to get 44 tools).
PARALLEL WITH: Stage 11. RESOURCE: cpu, artifact.

**Deliverables:**
- `EclipseHost` with every neutral port from contract §2.3's Eclipse column: `HostWorkspace` over the open
  workspace's projects (`ownsWorkspace` false; `load_project` and `project add|remove` answer
  `HOST_OWNS_WORKSPACE`; `workspace.json` not read); `EclipseReconciler` (the change scan, `refreshLocal`,
  join Eclipse's build); `EngineLifecycle` without process exit; `EndpointPolicy` on 127.0.0.1, any port,
  **no key**; `EngineDirectories` in the plug-in's state area; `EngineSettings` over the preference store
  (pages in Stage 17); `PersonChannel` as status-bar background jobs; `HostCapabilities` ("eclipse",
  languages `java`). Writes refuse with a named reason until Stage 18.
- `EclipseJavaBinding`: `ModelSource` over the live Java model through `EclipseJdtService` (the 24
  `IJdtService` members, lookups through `ModelLookup`; `open` refuses), `JavaRuntimes` from the project's
  JRE (`jdt.launching`), `providesJdtUiSetup` true.
- The DS component that assembles and starts the engine off the UI thread at workbench start and stops it
  at shutdown; Switch Workspace restarts Eclipse and the new engine binds the new workspace.
- The note writer (W5): contract §14.1 — atomic write when ready, rewrite on `onFoldersChanged`, delete at
  a clean stop, file name `eclipse-<16 hex of SHA-256 of the canonical path>.json`, schema 1 with endpoint
  and no key, in `<OS cache folder>/jawata-studio/engines/`.
- The signed memory response: when the engine runs short of memory, the person is told (once, in the
  background) to raise Eclipse's memory.

**Tests (ring 2, PDE in Xvfb):** the Stage 8 contract tests run against `EclipseHost` and the Java binding;
a full read-only tool run over a fixture workspace (an m2e Maven project, a Buildship Gradle project, a
PDE plug-in project in the RCP download) with a snapshot of every `.project`, `.classpath`, `.settings/**`
and workspace preference file before and after — identical; the note appears when ready, changes when a
project is added, disappears at a clean stop; a killed Eclipse leaves a note the fixtures classify as
stale; the note's copy of the fixture set matches Stage 8's digest.

**Exit criteria:** `health_check` in Eclipse answers 44 with the same names as headless (R7); the project
tools answer that Eclipse owns the workspace; the snapshot is unchanged; the note tests green; after a
restart on a second workspace the engine answers for the new one only.

**C16 — P-CHECK** (auditor: spec D2, D8, D9 bodies; contract §2.3, §4.6, §6, §6.2, §14.1; this stage).
Architect against §2.2, §4.6 rules 3 and 4, §12 duplicates on `IJdtService` and `Reconciler`. Production
callers: `EclipseHost`, `EclipseJavaBinding`, the DS component, the note writer. E2E **P16**: Eclipse with
the plug-in on a fixture workspace (Xvfb); its note appears; an MCP client at the note's endpoint, with no
key, gets `toolCount: 44` and `HOST_OWNS_WORKSPACE` from `load_project`; after relaunching on a second
workspace the note moves and the engine answers for that one only.

### Stage 17 — D5: settings in Eclipse's preferences, no key (0.5 d, est.)

DEPENDS ON: Stage 16 (`EngineSettings` over the preference store). PARALLEL WITH: 18, 19, 20, 21, 22
(own worktree; different package). RESOURCE: token; cpu turns.

**Deliverables:** preference pages for every key the engine's settings registry reads (Stage 5), with
defaults from a preference initializer; nothing read from `-Djawata.*` inside Eclipse unless it is also a
preference.

**Tests:** a test comparing the registry's keys with the keys on the pages (red when one is missing); a
connection test with no key.

**Exit criteria:** zero settings off the pages; an agent connects without a key.

**C17 — P-CHECK** (auditor: spec D5 body; contract A3-1, A3-3; this stage). Architect against A3-3 and §12
refusal 5 (one settings store). The ux seat on the preference pages (a changed screen). E2E **P17**: a
preference changed on its page changes the engine's behaviour visibly in a tool answer; the MCP connection
needs no key.

### Stage 18 — W3: writes, Edit › Undo, refusal over unsaved text (1.5 d, est.)

DEPENDS ON: Stage 16. PARALLEL WITH: 17, 19, 20, 21, 22. RESOURCE: token; cpu turns.

**Deliverables:** `EclipseWrites` — accepted changes as a workspace job that lands on Edit › Undo; trials
(`WriteMode.TRIAL`) never on Undo; `refusal(targets)` answers `UNSAVED_IN_EDITOR` and `CHARSET_NOT_UTF8`;
the acceptance step asks it before a tool runs (contract §16); edits go through the open editor's buffer
(FACTS §1.3 U3), never around it.

**Tests (PDE in Xvfb):** a rename accepted, undone by one execution of Eclipse's Undo command; an edit over
an editor with unsaved text refused and the text untouched; a refused trial absent from the undo history;
a full tool run over the fixture workspace (every tool once, write tools included) with the configuration
snapshot of Stage 16 unchanged.

**Exit criteria:** all four tests green, each red with its guard removed (control).

**C18 — P-CHECK** (auditor: spec D2 body and Measure; contract §2.3 `WorkspaceWrites`, A3-5, §16 rows 2–3;
this stage). Architect against A3-5 and §4.6 rule 4. E2E **P18**: through MCP at the note's endpoint, a
rename applies in the Xvfb Eclipse and one Undo command restores the files; a second request over a dirty
editor is refused by name.

### Stage 19 — W4: instruments in the background, "Run for jawata" (2 d, est.)

DEPENDS ON: Stage 16. PARALLEL WITH: 17, 18, 20, 21, 22. RESOURCE: token; cpu turns.

**Deliverables:** `DebugTurn` (the person wins: starting Eclipse's Debug ends jawata's sessions; attaching
to a program Eclipse's Debug started is refused); `JavaRuntimes` for the debugger, profiler and runner
(the four call sites that build a child JVM's `<java.home>/bin/java` — `MutationService`, `ForkedTestRunner`, `JvmTargets`,
`ProfileTool` — ask `JavaRuntimes#jreFor`; check: no `java.home` read left in them, ledger 28k-C5-15);
`HostRuns` — run configurations and PDE plug-in tests through Eclipse's launches, always background jobs,
results in the tool answer; **"Run for jawata"** paths A and B (contract §6.1: a never-saved working copy
of the person's run configuration, the debug agent option with `suspend=n` for path B, the profiler's
recording option, RUN mode); `debug(action=discover)` lists a path-B program as "started by the person for
jawata, configuration X"; tests run through jawata's runner for gates and through Eclipse's launches where
only Eclipse can.

**Tests (ring 2, PDE in Xvfb):** the launched working copy carries the agent option with `suspend=n`; the
saved configuration is byte-identical before and after; the launch mode is RUN; Eclipse's debugger is not
attached; discover lists the process as debuggable and started by the person; an Eclipse Debug launch ends
jawata's session; no perspective switch and no shell activation during an agent launch.

**Exit criteria:** every test green; the ux seat on the status-bar jobs (spec D4), findings folded. The
note in the chat when the person starts debugging: carried by the agent's tool answer (session ended, the
person started debugging) so the agent says it in the chat; if that cannot meet D4's measure without a
`jawata-chat` change outside the D12 rows, stop for his decision.

**C19 — P-CHECK** (auditor: spec D4 body and Measure; contract §6.1, §16 rows 4–7, A3-2; this stage).
Architect against §6.1, §12 refusal 4 (no second debugger). E2E **P19**: an agent at the note's endpoint
starts a fixture application by "Run for jawata" path A, attaches, reads a variable at a breakpoint and
profiles it, all as background jobs; a program started by path B is discovered and attached.

### Stage 20 — S1–S3: studio and the tray show Eclipse workspaces (1.5 d, est.)

DEPENDS ON: Stage 16 (W5's notes: contract "after W5 exists"); Stage 14 (the same studio list component;
artifact). PARALLEL WITH: 17, 18, 19, 21, 22. RESOURCE: token; cpu turns.

**Deliverables:**
- **S1** the note reader, a new module beside `runtime_manager.rs`: schema 1, live or stale by pid and
  process start time, a higher major reported as "Eclipse workspace (newer jawata)" without its projects.
- **S2** `build_dashboard` merges Eclipse workspaces; `WorkspaceList.svelte` and the tray menu show
  "Eclipse" rows running or not running; studio remembers every Eclipse workspace it has seen.
- **S3** Eclipse rows carry no switch and no start action; studio never opens, imports or writes the
  Eclipse workspace folder and never deletes a note. (The sibling reach is engine code, Stage 8.)

**Tests:** Rust tests over a byte-identical copy of the Stage 8 fixture set (live, stale pid, reused pid,
malformed, newer major, absent folder); a test that an Eclipse row has no start action; a test that the
list and the tray build from the same rows.

**Exit criteria:** all green; the ux seat on the changed list and tray (rendered through studio's render
path), findings folded; `residents.json`, `SiblingRow` and `write_sibling_registry` untouched (diff).

**C20 — P-CHECK** (auditor: spec D9 body and Measure; contract §14, §14.1, S1–S3; this stage). Architect
against §14.1 and §12 duplicate on the two engine lists. E2E **P20**: two Xvfb Eclipse instances on two
fixture workspaces with the plug-in, a third workspace opened once and closed: studio's dashboard command
(built studio, not a dev run) answers 2 running, 1 not running, no switch on any, and the tray rows match.

### Stage 21 — W6: the chat in Eclipse (2.5 d, est.)

DEPENDS ON: Stage 16 (the engine's endpoint, in memory); Stage 12 (the chat rows, C17-5's consumption).
PARALLEL WITH: 17, 18, 19, 20, 22. RESOURCE: token; cpu; remote (one live Claude turn).

**Deliverables:**
- `org.jawata.eclipse.chat`: the page built from `jawata-chat`'s `chat-core` and `chat-view` packages
  (consumed the C17-5 way) with an in-page host adapter implementing the chat's host ports over the SWT
  Browser's bridge; a small Java relay that spawns the ACP agent and relays whole messages both ways; the
  synchronous reads (settings, working directory, sinks) preloaded from Java before the core starts
  (C11-5); the agent offered jawata's tools over MCP at the in-memory endpoint (no discovery file, no key).
- The Eclipse halves of the D12 rows: **C56-3** every chat command a harness needs is an Eclipse command
  taking its arguments and bindable to a key; **F11** a test pinning the relay against the view contract;
  **C13-10** the chooser's confirm driven in this UI; **C19-6** Eclipse's theme map pinned variable by
  variable.
- The chat shows instrument results (D4), and the person keeps chatting while the agent works.
- **The note when the person starts debugging (D4 Measure; ledger 28k-A19-9 part b):** `EclipseDebugTurn` already tells
  the engine the moment a debug launch is added; the chat registers a second listener there and writes a note into
  its stream ("you started debugging; the agent's debug session ended"). Plug-in code of this page, no change to
  `jawata-chat`. Test (PDE in Xvfb): starting a debug launch puts that note in the chat's view stream, once.

**Tests (PDE in Xvfb):** every recorded 28i session the replay agent ships plays in the Eclipse page and its
view stream equals the 28i goldens; the host-port conformance suite of `chat-core` passes against the
Eclipse adapter; the page refuses a mismatched core if C13-8 was ruled that way.

**Exit criteria:** the sessions play identically; one live turn in which Claude, in the Eclipse chat, calls
a jawata tool (D3 Measure) and analyses, searches and refactors a live project (D2 Measure); the ux seat on
the chat's reports of instrument runs (D4), findings folded.

**C21 — P-CHECK** (auditor: spec D2, D3, D4, D12 bodies; the five rows' ledger text; contract §12 refusal 2,
§2.1 rule "the chat → the engine API"; this stage). Architect against `ARCHITECTURE-acp-host-contract.md`
and this contract. E2E **P21**: in the Xvfb Eclipse with the built update site, the chat plays R1 and the
replay agent's tool call reaches a jawata tool.

**Working breakdown (2026-10-28, from a read-only planning pass; hours are build hours, the stage estimate of 2.5 d is re-baselined to about 46 h plus 4 h of P-CHECK).**
Facts found: no frontend tooling in either repo (node 22 and npm 10 via nvm, no esbuild); `org.jawata.eclipse.chat` is an empty placeholder already in the feature and the e2e bundle list;
`chat-core` hard-codes `mcpServers: []`; `ViewMessage` has no note kind; `claude` is the CLI, the ACP adapter is `npx -y @agentclientprotocol/claude-agent-acp@0.93.0` (not installed); the deterministic
agent is the replay agent and only replays; the SWT Browser works in Xvfb (WebKitGTK 4.0 and 4.1 are installed); `EclipseEngine.debugTurn` is private; the endpoint is loopback http, no key, up asynchronously.

| Step | Ships | Test | Needs | Risk | h |
|---|---|---|---|---|---|
| 21.1 | `scripts/build-chat-page.sh`: packs the three tarballs from the sibling `jawata-chat`, bundles the page into gitignored `bundles/org.jawata.eclipse.chat/page/` (html, js, licence, `view-contract.json`) | the built jar holds a non-empty page carrying contract number 6 and the licence | Stage 12 | ESM and tarball resolution, node on PATH | 4 |
| 21.2 | a `ChatPage` composite in a view part, loads the page by file URL | in Xvfb the page's ready intent arrives with contract 6 | 21.1 | Browser engine differences | 2 |
| 21.3 | `AgentRelay` (Java): spawns the ACP agent, one JSON line is one message both ways, stderr to the log, exit reported | unit test against the replay agent | 21.2 | PATH and npx on Windows and macOS | 3 |
| 21.4 | the TS host adapter: spawn and kill over the Browser bridge, preloaded settings, client info and sinks (C11-5), in-process link | chat-core's host-port conformance suites run in the page | 21.3 | a synchronous Browser call on the UI thread | 5 |
| 21.5 | REPLAY PROOF: R1 plays in the Eclipse page and the view stream equals `view-R1.json` | equality | 21.4 | golden normalisation in WebKit | 3 |
| 21.6 | R2, R3, R6, R7 equal their goldens; R4, R5, R9, R10 (no golden) play to the end | equality, end reached | 21.5 | recorded answers for proposals | 2 |
| 21.7 | one Eclipse command per chat command (C56-3), with parameters and key bindings | a command with an argument gives the same stream as the page's own intent | 21.4 | command parameter plumbing | 3 |
| 21.8 | a preference page for the agent JSON and the working folder, pushed to the page on change | set preference, replay plays; none set gives the agent-setup message | 21.4 | a stale preload | 2 |
| 21.9 | chooser, notifier and log (C13-10): an asynchronous message dialog through the Browser bridge | drive the real dialog, yes and cancel | 21.4 | a modal dialog inside a page callback | 3 |
| 21.10 | the Eclipse theme map (C19-6): 17 inputs mapped, pushed as CSS, re-pushed on theme change | pins each input variable by variable with a control | 21.2 | dark theme colours | 3 |
| 21.11 | F11: the Java side's intents, messages and contract number checked against `view-contract.json` | a wrong number is red | 21.1 | the Eclipse half is thin | 2 |
| 21.12 | the MCP offer: the relay adds an http `mcpServers` entry to session new, load and resume once the endpoint is reached; the chat bundle imports a small exported accessor only, no `org.jawata.mcp` or `org.jawata.spi` (section 2.1) | a manifest test, plus a stub node agent that reads `mcpServers`, calls `health_check` and answers with the result (the P21 tool call) | 21.4, 21.5 | endpoint race, MCP session handshake | 4 |
| 21.13 | the debug note: an accessor for `EclipseDebugTurn`, a second listener, a note into the stream (ledger 28k-A19-9 part b) | a debug launch gives the note once, a plain Run none | 21.4 and decision A | no note kind in the view | 3 (+2 if contract 7) |
| 21.14 | instrument results and chatting: a stub agent emits a long tool call | the second prompt is queued, the UI thread stays responsive, no focus steal; then the ux seat | 21.12 | | 2 |
| 21.15 | opt-in `scripts/28k-live-turn.sh`, never in the default verify: Xvfb Eclipse, the agent preference at claude-agent-acp, three prompts (health_check, a search, a rename on a fixture) | a completed tool call with a jawata title in the page's stream | 21.8, 21.12, decision C | tokens, network, credentials | 3 + the run |
| 21.16 | P21 in `scripts/28k-e2e.sh`: chat bundle and tests in the build, a grep of the class summaries, a node check | green | 21.6, 21.12, 21.13 | | 2 |

Critical path: 21.1, 21.2, 21.3, 21.4, 21.5, 21.6, 21.12, 21.15, 21.16, C21. In parallel after 21.4: 21.7, 21.8, 21.9, 21.10, 21.11, and 21.13 once decision A is made. 21.14 follows 21.12.

**Decisions (raised at C21; the defaults are the recommendations, and A and C are his):**
A. The debug note needs a minimal `note` message and entry kind in `jawata-chat` (contract 7), which is a change outside the D12 rows: this plan's Stage 19 rule says stop for his decision. Recommended: yes, contract 7. Step 21.13 waits; the other steps do not.
B. The chat tarballs are pinned by a `chat.ref` file and a sibling checkout (`JAWATA_CHAT`), as `engine.version` and `JAWATA_MCP` pin the engine. Default adopted.
C. The live turn costs tokens and needs his `claude` login: one run, `claude-agent-acp@0.93.0`, the cheapest model, at most three prompts, on his word. Step 21.15 waits for it.
D. The MCP offer is made by relay injection, not a change of chat-core's settings. Default adopted.
E. P21's "the replay agent's tool call" cannot happen (the replay agent only replays): the stub MCP agent of 21.12 is the tool call. Default adopted, declared.

**C21 audit, round 1 (2026-10-28, fresh auditor): REFUSE on five findings, all folded in the same action.** (1) nothing kept the chat browser on the chat page: a link in an agent's answer would have loaded a web page into the chat view with the bridge that can start programs; fixed by a location lock (web links go to the system browser, everything else is refused, windows are refused), pinned by `ChatPageGuardsTest`. (2) a command sent before the page finished loading was lost; fixed by holding messages until the load completes, pinned by the same class. (3) the MCP offer's wiring in the host had no test that could fail; `ChatPageGuardsTest` now writes a session request through the real host and reads what the agent received. (4) 21.10 pinned 12 of the 17 inputs; the other five are now pinned against the widgets and the colour registry. (5) R5 was not played; `ChatReplayTest` plays it. Red controls run for 1 to 3. **Named and kept (lesser, with homes):** the replay and command-stream tests run on the test page, not the shipped entry page: 21.15 covers that; no test runs under a real dark theme and a theme switch may not raise the system settings event (the view also restyles when it gets the focus): Stage 24 on his machines; 21.11 checks the contract number only (the intents and messages are checked by the replays); the sink list is empty, so no traffic log: the Eclipse Error Log carries the log; the preference page checks the agent's JSON shape, not that the program exists; the engine address not yet up at the first session means no jawata tools for that session and no notice: decision for C21; the ux seat on the instrument-result reports is run at C21.
**C21 round 2 (2026-10-28): the same auditor, continued with only the findings and the repairs, SIGN-OFF** — all five repairs close their findings; lesser points kept: a `..` in an address is not normalised before the lock compares it (WebKit normalises first; hardening is cheap and goes in the next ChatPage change), the web-link launch has no test, and `ChatView` passing `EngineAddress::url` is pinned by no test. The author's own re-check before that: claims read: the lock compares against the page folder ending in a slash, so a sibling folder with the same prefix is refused; `javascript:`, `data:` and `blob:` navigations are not under the folder and are refused; the held messages are touched on the interface thread only and an empty list is flushed harmlessly if the load completes twice. Gates: mutations run for findings 1, 2, 3 (each test red) and 4 (mapping the field input to the wrong colour fails `ChatThemePageTest`); finding 5 (R5) is the same shape check as R4 and R9 and has no mutation of its own. **Named residual:** the lock listens to the main frame only; a sub-frame the page itself created could load another address, and the chat view renders no frames because its sanitiser drops them; a test of that waits for the live turn (21.15). The architect's view is in the C21 ask to Harald. The ux seat: the instrument-result screens are chat-view's own, reviewed in Stage 12; this stage only hosts them, so the new surface is reachability of the page inside the Eclipse view, which the page tests exercise; not run as a separate seat run.

### Stage 22 — W7: Import VS Code workspace (0.5 d, est.)

DEPENDS ON: Stage 16. PARALLEL WITH: 17, 18, 19, 20, 21. RESOURCE: token; cpu turns.

**Deliverables:** the command reads `folders[].path` of a `.code-workspace` file (relative paths against
the file's folder) and hands each folder to Eclipse's own Smart Import; jawata creates no project and
writes no project file. If the per-folder import is internal API, the signed fallback: Eclipse's import
wizard opened pre-filled, the person confirming each.

**Tests (PDE in Xvfb):** on a fixture `.code-workspace`, the projects equal those from importing its
folders by hand; the fixture is byte-identical to the one studio's reader tests use (contract §12 duplicate).

**Exit criteria:** equal project sets; the path taken (public API or fallback) recorded.

**C22 — P-CHECK** (auditor: spec D8 body and Measure; contract §6.2 last bullet, §12; this stage). Architect
against §6.2. The ux seat on the command and any wizard it opens. E2E **P22**: the command run in the Xvfb
Eclipse on the fixture yields the expected projects.

### Stage 22b — D13: commit drafts in Eclipse's git (1 d, est.; Amendment 1, signed 2026-10-28)

DEPENDS ON: Stage 16 (the Eclipse host, a project open in Eclipse), Stage 21 (the chat, where the person
asks the agent to draft) and his signature of the spec's Amendment 1. PARALLEL WITH: Stages 22, 23.
RESOURCE: token; cpu turns.

**First check, before any code:** what EGit's Staging view does with a commit template and with the
repository's commit-message files, measured in the Xvfb Eclipse on a fixture repository. The result picks
the route: EGit fills its box from a place the agent can write with its ordinary file tools → the draft
goes there; it does not → D13's fallback (a jawata view showing the draft, with a Copy button). A route
that needs EGit's internal classes: stop for his decision (spec, Risks row 8).

A second first check: whether the hosting contract lets the Eclipse host add a line of instruction text for
agents without changing what headless clients see (spec D1; contract R7). If it does, he decides whether to
use it (spec, Amendment 1, open points); the default is that the person asks the agent in the chat.

**Deliverables** (in `jawata-eclipse`): the chosen route; the draft check, which runs when the plug-in picks
the draft up (not when the agent writes it), refuses a draft carrying an attribution line and says why,
and refuses the same cases `scripts/commit-msg` refuses — read from one pattern list the hook and the
check share, so the two cannot drift; no commit or push code anywhere in `org.jawata.eclipse`; no new
tool, no `jawata-chat` change.

**Tests (PDE in Xvfb):** a draft file written the way the agent writes it shows in the commit box (or the
fallback view), and the repository's HEAD is the same commit as before; a draft with a `Co-Authored-By:
Claude` trailer is refused with its reason, and every case in the hook's own test is refused the same way
by the check; a bytecode scan of `org.jawata.eclipse` finds 0 references to commit or push operations
(control: a stub class that calls one makes the scan red); the Eclipse engine still publishes 44 tools
(P16 re-run). The end-to-end half runs once Stage 21's chat exists: asking Claude in the Eclipse chat to
draft the commit message ends with the draft in the box (P22b).

**Exit criteria:** D13's measure shown; the scan 0; the ux seat's render check on the box or view done.

**First check, read from the installed EGit 7.8 (2026-10-28), not yet measured on screen:** EGit's Staging view has no public way to set its commit box (its `loadInitialState` and `resetCommitMessageComponent` are internal). It fills the box at start from what git itself reads: the commit template (`commit.template` in the git config) and `.git/MERGE_MSG`. Both are outside "a place the agent writes with its ordinary file tools" without touching the person's git config or faking a merge state, and calling EGit's internal classes is the case Risks row 8 sends to him. Working route: D13's fallback, a jawata view that shows the draft with a Copy button, which the spec's measure allows. **Measured on screen, 2026-10-29 (Eclipse Java and RCP downloads, EGit 7.8, a fixture repository, Xvfb; a test that opens the Git Staging view and reads its commit box):** with the repository's `commit.template` set before the view loads it, the commit box shows the template's text (both downloads). A pending-merge-message file (`.git/MERGE_MSG`) was not measured (the run showed nothing at all). Whether an already-open Staging view picks up a template set later could not be measured reliably: the first opening of the view in a run did not populate, and a second showing displayed an empty box, so the view's filling depends on timing and selection. **Route decided by the agent (Risks row 8 asks it at this first check): the fallback of D13, a jawata view with a Copy button.** Reasons: the only channel EGit offers is the template, which means writing `commit.template` into the person's repository settings, after which every later commit starts with the draft, and the box's filling is not dependable enough to promise; the fallback needs no change to the person's repository and behaves the same on every OS. The measuring test is removed after this record.

**Built, 2026-10-29 (jawata-eclipse c6a4225, eb423b1, local, not pushed):** the fallback route. The agent writes `jawata-commit-draft.txt` inside the repository's `.git` folder with its ordinary file tools; the view `jawata commit draft` (package `org.jawata.eclipse.commit` in the host bundle) shows it with a Copy button and, when there is none, the sentence to say to the agent and the file it will write; the person pastes it into EGit's commit box and commits there. `CommitDraftCheck` refuses a draft with AI attribution and says why, from the one list `bundles/org.jawata.eclipse/resources/commit-attribution-patterns.txt` that `scripts/commit-msg` also reads (the hook's own test now covers every case of the list). No commit or push code: a scan of the host bundle's 45 classes finds none, and the scan goes red on a synthetic reference. `CommitDraftTest` (6 tests, none skipped) and promise P22b in `scripts/28k-e2e.sh`; with the refused-cases list emptied in the installed bundle exactly the two refusal tests go red. The ux look found that Window > Show View listed three groups named jawata (chat, terminal, commit draft); one shared category now (`ViewCategoriesTest`, red with 3 before, green after; promise UX). Full Linux check: 63 passed, 0 failed. **NOT done:** P22b's live half, asking Claude in the Eclipse chat for the draft, which needs the live agent turn his "Yes" allows once (21.15); the part of the exit criteria "ux seat's render check on the view" is the census below, not a picture.
**ux census of the commit draft view (4 blocks, 4 judged):** title (which repository the draft is for; needed with several), the draft in a read-only area (the person reads it before copying), the Copy button with its explanation as a mouseover (the one action), and the view's description in Show View (says what it is). Nothing asked for by nothing. Open for him: the empty state asks the person to type a sentence to the agent that carries a file path; a command that sends it would remove the typing and is not built (no chat dependency from the host bundle).

**C22b — P-CHECK** (auditor: spec D13 body and Measure, Risks row 8; this stage). Architect against §6. The
ux seat on the commit box use or the fallback view. E2E **P22b**: in the Xvfb Eclipse, asking the agent in
the chat for a commit message puts a draft in the box and HEAD does not move.

### Stage 23 — D10: where the chat sits (0.5 d, est.; his pick)

DEPENDS ON: Stage 21. PARALLEL WITH: 17, 18, 19, 20, 22 if still running. RESOURCE: token; human.

**Deliverables:** the chat as an Eclipse view and as a large page in the editor area (both from the same
page and relay); the ux seat reports on each (rendered in Xvfb); he picks one; the plug-in keeps the
picked placement. **As picked (2026-10-28):** one chat view that opens in the editor area or in a side panel by
preference, asks once at first opening, and reopens the last conversation; the editor-area page is deleted.

**Exit criteria:** both run; two ux reports delivered; his pick recorded in this plan; the other placement
removed or kept as he says. **As picked:** placement tests (middle, side panel, first-run question, closed
chat opens again as chosen, open chat stays, saved layout carries the mark) and last-conversation tests
(reopened when wanted, not when off or none kept or no agent, kept on prompt/load/resume only, preference
page saves both choices) green; P23 reads both test classes. **Open gates, each with a home:** a REAL RESTART of Eclipse keeps the chat where it was and reopens the last conversation (his build order 3, "restart-restore measured") is NOT met by the saved-layout test, which shows only that the layout holds the chat view and its mark; **MET on Linux 2026-10-28 by P24 (see Stage 24 status); the last-conversation half stays with 21.15** — its home was Stage 24's Linux run (the checklist there gained the line "restart Eclipse: the chat is where it was and the last conversation reopens", run by the agent in Xvfb; Windows and macOS by him); R1 and a tool-calling turn on the view and whether the real agent and the real page reopen a session by the host's `openSession` (the tests use JSON written in the test and a page that only records) are 21.15's.

**C23 — P-CHECK** (auditor: spec D10 body; this stage). Architect against contract §6. E2E **P23**: the
chat view opens where the person chose (middle or side panel), asks once, reopens the last conversation when wanted
(the tests named under Exit criteria); R1 on the view is 21.15's and not part of P23.

**Built as picked (2026-10-28, after his pick; test results are in the board row):** `ChatPlacementChoice` (the stored choice "editor" / "side" under the chat preference node key `placement`, the first-run question through a replaceable asker, answer kept; a question closed without an answer opens the chat in the middle and asks again next time), `EditorAreaMove` (moves the view's placeholder into the first stack of the shared editor area through the workbench's public model services; the area is found by following the placeholder that the id names to the area it refers to, which a probe showed: the id lookup returns the placeholder, not the area), `ChatView` (places a newly opened chat once, marks the view in the saved layout so a restored chat is not moved, clears the mark when the person closes it), `ChatHost` (keeps the session a prompt, load or resume belongs to; when the page says it has started, asks it to reopen that session if the person wants that, an agent is set and a session was kept), `PreferencesChatSettings` keys `placement`, `continueLastConversation` (on when absent), `lastSession`, `ChatPreferencePage` (the two choices with mouseovers). Deleted: `ChatEditor`, `ChatEditorInput`, command `openChatInEditor`, its menu entry, the editor extension. Not built: anything for 28i's agent control view; a restart run of a real Eclipse (the saved layout is shown to hold the mark and the chat view; the next-start behaviour itself is not run); R1 and a tool-calling turn on the view (21.15).

**Superseded by the pick (kept for the record):** `ChatPlacement` (page + host, shared), `ChatView` and `ChatEditor` (+ `ChatEditorInput`, every instance equal, so a second opening shows the one page), command `openChatInEditor` (menu `menu:window`, label and mouseover), `ChatCommandHandler.show` routes a chat command to the editor's host when the chat is open there. P23 as built checks both placements run (6 tests, including one that finds the entry in the running workbench's real Window menu and runs it; red control: the entry placed in a menu group that does not exist turned that test red while the registry-reading test stayed green). **R1 has run on neither real placement.** P21's R1 replay tests run on the test page, not on a placement, and 21.15 (decision C: a live turn in the real entry page) is open. **Open gate, owner the agent, after his pick:** R1 and one tool-calling turn run on the picked placement, folded into 21.15; C23 and the Stage 23 row stay open until his pick is recorded and the other placement is removed or kept as he says. `ChatEditor.page()` is a test seam of the same kind as `ChatView.page()` (Stage 21): its callers are the placement tests.

**C23 audit status (2026-10-28): round 1 REFUSE (four findings), round 2 REFUSE (wording of the one-chat claim), round 3 REFUSE (two stale sentences: closing a tab ends the agent's session, and a test count); every finding in rounds 2 and 3 was plan text or a one-line code order, all repaired; round 4 (scoped, past the cap) REFUSE on one stale sentence in the board row, repaired; the repairs of rounds 3 and 4 are checked by reading only. Declared to him with the pick.** **C23 fresh auditor, round 1: REFUSE on four findings, all folded** — (1) the Window menu entry was never exercised: closed by the real-menu test above, red control as stated; (2) `ChatEditor.page()` had no production caller: recorded as a test seam; (3) the Built text overstated "the chat exists once" and R1: corrected here, and the view-plus-editor case is closed by the architect fold below (opening the editor hides an open view); (4) the ux reports are self-run, as in C19, C20 and C22, now stated on the board row and in the ask.

**C23 architect watch (2026-10-28), folded:** ChatPlacement extraction DESIGN FIX; ChatEditorInput equality DESIGN FIX; ChatView/ChatEditor duplication acceptable (the platform's two part types share no base). Finding 1 (BANDAGE until closed): with the view open, opening the editor ran a second chat, two hosts, two relays, two agent sessions, and commands reached only the editor's. Closed for the menu-entry order only: opening the editor from its menu entry hides an open view (opened first, hidden after, so a failure leaves the view), which ends that view's conversation display and its agent session; the reverse order, Eclipse's own Window > Show View with the editor open, does not pass through the handler and still makes a second chat (C23 round 2 finding 3; wording corrected here, the code is unchanged); test `openingTheEditorWhileTheViewIsOpenReplacesTheViewSoOneChatRuns`, red control (the hide disabled) turned it red; P23 now 6 tests (5 at this fold, 6 with the real-menu test). Lessers, home = the pick (the losing placement is deleted, which removes both): the placement rule sits in the handler and `new ChatEditorInput()` is built in two places (smallest design: two statics on `ChatPlacement`); no test of the editor following a theme change; the editor has no tab icon and no restart restore (the latter is in the decision above).

**ux report 1 — the view** (read by the author in the seat's terms; the seat has no gate, so these are counts the reader checks). Reachability, measured in Xvfb at 1200x800: the view opens in the bottom panel beside Tasks; the page's empty-state buttons (Connect, Configure, History) are cut off by the panel's height (about 90 px of conversation area), so the person must enlarge or maximise the panel to use the chat. Census 4 blocks, judged 4: (1) Window > Show View > jawata chat and the key Ctrl+Alt+J (Stage 21; asked for by spec D3 "a view the person opens from Window > Show View"); (2) the view tab; (3) the chat page (judged in Stage 12 and 21); (4) the status line message. Facts, not verdicts: the view is restored with the workbench layout after a restart; it can be dragged next to the code or maximised; it competes for height with Tasks and Console; closing the view ends the agent's session, as closing the editor tab does.

**ux report 2 — the editor-area page.** Reachability, measured: opens in the main area, the full empty state, conversation area, message box and Send are visible (about 270 px of conversation area beside Project Explorer, Tasks below). Census 4 blocks, judged 4: (1) the Window menu entry "Open jawata chat in the editor area" with its mouseover (asked for by plan Stage 23 "as a large page in the editor area"); (2) the tab "jawata chat" with a close button; (3) the chat page; (4) the status line message. Added by this build and asked for by nothing: no key for the editor (the key stays with the view; add one only if he picks the editor). Facts, not verdicts: the editor is never dirty and has no persisted input, so Eclipse does not reopen it after a restart (inference from Eclipse's documented behaviour for an input without a persistable element, not measured here); it sits among the person's files and closes with its tab, and closing the tab ends the agent's session too (`ChatEditor.dispose` closes the host, which ends every agent; the view does the same when it is closed), so one click on either tab ends the conversation.

**Decision owed to him (D10):** keep the view, keep the editor-area page, or keep both. For "both": the editor's menu entry replaces an open view and ends its agent session; Eclipse's own Show View with the editor open still makes a second chat. Recommendation: the view, because it survives a restart and has the key; the editor page's one advantage is room, which a maximised view also gives. Removing the other placement after his pick is a delete of `ChatEditor`, `ChatEditorInput`, one command, one menu entry, one test class and one handler branch.

**D10 — HIS PICK (2026-10-28, his words):** "So chat in the middle in the editor pane and the agent control in the right or left side panel. Make this a preference (changeable) and ask for the preference at the first startup." Earlier the same day: "if I open and have the histories I should be able to move on where I left." and, on 28i's second view: "in 28i I need a further agent control view. This could stay in the side panel." **Ruling:** the chat stays ONE VIEW (id unchanged); the editor-area page (`ChatEditor`, `ChatEditorInput`, command `openChatInEditor`, its menu entry, editor extension, `ChatPlacementsTest` editor tests) is deleted. A preference "Where the chat opens: editor area / side panel" decides where a newly opened chat view goes; the first time the chat opens with the preference unset, the person is asked once; a view already open, restored after a restart, or dragged by the person stays where it is. A second preference "Continue my last conversation when the chat opens" (default on) resumes the last session through the page's existing openSession. Nothing is built for 28i's agent control view now; the chat's view id stays stable for it. **Build order:** (1) placement preference and ask; (2) continue-last-conversation; (3) tests for both, restart-restore measured; (4) R1 and a tool-calling turn run on the view (folded into 21.15). C23 closes when 1-3 are green and the Stage 23 row says so.

**C23 audit status, post-pick scope (2026-10-28): round 1 REFUSE on eight findings, all folded below; the repairs are checked by running them, not by a second round (the audit is past the per-checkpoint cap of the earlier four rounds).** (1) "No gate for a restored or dragged chat stays where it is": new test `aChatThatAlreadyCarriesTheMarkIsNotPlacedWhenItIsCreated` puts the mark on the closed chat's retained model entry and opens the view normally; mutation with the guard removed turned it red (and the real-dialog test, which was mutated in the same run, red; nothing else). A first version created the part with the part service, which puts it in the editor area by default, so it could not discriminate; it was replaced. (2) `forgetPlacement` and `moveOut` had no mutation evidence: new test `aChatClosedFromTheMiddleOpensInASidePanelWhenThePreferenceIsNowTheSidePanel`; not clearing the mark on close turned it red (and five others, because a leftover mark carries into later tests), and making the move out a no-op turned it red (and four others). (3) The restart item: made an open gate with a home, in Exit criteria above and in Stage 24's checklist; the isClosing claim stays unrun. (4) "Ask for the preference at the first startup" became "the first time the chat opens": **a decision owed to him, below.** (5) The question dialog is now driven for real by `theFirstQuestionHasTwoButtonsAndEachOneChoosesItsPlace` (two buttons each choose their place; closing it opens the chat in the middle and keeps nothing); swapping the buttons turned it red. (6) `ChatPlacementChoice.askAgain` now has a production caller: the preference page writes the placement only through `ChatPlacementChoice`, which is also the architect's "one owner of the key" fix; `ChatPlacementChoice.askWith` is a test seam of the same kind as `ChatView.page()`, its callers are the placement tests. (7) Not exercised: the real page's `write` messages and its `openSession` handling (the tests use JSON written in the test and a page that only records); home 21.15. (8) The C23 P-CHECK line is reworded above.

**C23 architect watch, post-pick (2026-10-28), advisory.** Design fix: `EditorAreaMove` (stateless, public model services, leaves the view alone when the model is unexpected). Fixed now: the placement key had three writers (`ChatPlacementChoice`, the preference page, tests); it now has one owner. Bandages, each named with its smallest design alternative and a home, none changed now: (a) the placed mark in the part's persisted state, alternative `ViewPart.init(site, IMemento)` plus `saveState` (the architect did not verify it on the E4 compatibility layer; the check to make before adopting is a real restart, Stage 24); (c) `ChatHost` parses agent messages to learn the session, alternative: the page's core reports "session started or continued" over the bridge (a change in the jawata-chat repository and its view contract, so it waits for 21.15's live turn; if the live turn shows the memory misbehaving it is reworked then) or a small `SessionWatcher` class (the detector `god_class` flags `ChatHost`, 29 members against 20); (d) `ChatSettings` gained three default methods, alternative a separate small interface taken beside it (interface segregation); home: the same pass as (c). Stale rows for the deleted editor classes in the code lane were flagged stale by the store's refresh. Open question the architect could not answer and neither can I: is every consumer of `ChatSettings` and of the three preference keys inside this workspace (the Java consumers found are all in jawata-eclipse; non-Java consumers such as scripts and the page were not searched).

**Decision made 2026-10-30 (D10 detail): "At first chat open for Eclipse is fine"; the build stays as built. His added ask, Theia's tutorial intro page and guided tours, went into the raw of Sprint 28l.** (Earlier text:) He said "ask for the preference at the first startup". The build asks the first time the chat opens, because a question at Eclipse start comes before anyone has asked for the chat and appears for people who never use it. Recommendation: keep it at first chat open. If he wants it at the first Eclipse start, the question moves to a startup hook and is a half-day change.

**ux report 3 — the picked placement (read by the author from the pictures the tests write, `target/ux/chat-in-the-middle.png` and `chat-in-a-side-panel.png`, Xvfb 1200x800; the seat has no gate, so these are counts the reader checks).** Reachability, measured: in the middle the chat is a tab "jawata chat" in the editor area, about 880 px wide, with the empty state (Connect, Configure, History), the attached-file chip, the message box and Send all visible; in a side panel it sits in the left panel beside Project Explorer, about 300 px wide, with the same parts all visible. Census 5 blocks, judged 5: (1) the tab; (2) the chat page (judged in Stages 12 and 21); (3) the first-run question, two buttons "In the middle" and "In a side panel" and the text "You can change this later on the jawata chat preference page" (asked for by his "ask for the preference at the first startup"; the question itself was not rendered in this run, since the tests replace it); (4) the preference "Where the chat opens" with three entries and a mouseover (asked for by his "Make this a preference (changeable)"); (5) the preference "Continue my last conversation when the chat opens" with a mouseover (asked for by his "I should be able to move on where I left"). Added by this build and asked for by nothing: the third entry "Ask me the next time the chat opens", which is how a person gets the question again. Fact, not verdict: the side-panel choice now puts the chat in the first panel of views the perspective has (left, beside Project Explorer), where it opened in the bottom panel beside Tasks before; report 1 measured the bottom panel at about 90 px of conversation height, so the left panel is taller.

### Stage 24 — D11: the plug-in on every OS (0.5 d, est. + his sessions)

**Amendment 3, once signed and Stage 25n is reached:** this stage's check also covers the Memory and Reporting views and the Seats and Workflow pages on each OS, because the browser engine differs.

DEPENDS ON: Stages 17, 18, 19, 21, 22, 22b, 23 (the plug-in complete, with its placement) and 13b (the
callouts, Amendment 1). PARALLEL WITH: 20. RESOURCE: human (Windows, macOS); cpu (Linux).

**Deliverables:** `scripts/os-check.sh` (Linux, macOS) and `scripts/os-check.ps1` (Windows): install the
local update site into clean Eclipse 4.41 Java and RCP downloads, start Eclipse, and a checklist: play R1
in the chat, one chat turn calling a jawata tool, restart Eclipse and see the chat where it was and the last
conversation reopened (Stage 23's open gate, his build order 3), open a terminal (bash on Linux and macOS; on Windows bash
where Git Bash or WSL is installed, else the Windows shell), and, with Amendment 1, the callouts shown for
D14's fixture and a commit draft appearing with HEAD unchanged (D13); results in `docs/os-check-<os>.md`. The agent
runs Linux in Xvfb; he runs Windows and macOS and looks on his Linux desktop, the result under Wayland and
under X11 recorded per desktop (signed risk response).

**Exit criteria:** six installs work and D3's chat turn works on each; D7's terminal on each; D14's callouts
and D13's draft on each; any failure stops.

**Stage 24 is ON HOLD (his word, 2026-10-28):** it closes only when 28h runs and the integration is here; nothing more is built for it until then. **Stage 24 status (2026-10-28):** `scripts/os-check.sh` is written and committed locally (jawata-eclipse 9041d22), not yet run. On Linux it runs `scripts/28k-e2e.sh`, which already installs the update site into clean Eclipse 4.41 Java and RCP downloads, starts each in Xvfb and runs the PDE tests inside them, so there is one install path, not two; it records the result, the machine and the desktop session type in `docs/os-check-linux.md`. On macOS and on Windows it stops with exit 3 and says those runs are his and not built (the existing script downloads the Linux archives); `scripts/os-check.ps1` does not exist yet, because a script for a system I cannot run would be a guess. **The Linux run, 2026-10-28 (jawata-eclipse 8bfb1b2, `docs/os-check-linux.md`): green on the third run, 51 promises passed, 0 failed, 132 PDE tests with 0 failures and 0 errors in each of the two downloads (Java, RCP); the machine had been released by the 28g session.** Run 1: 20 red, because my own script left the chat bundle out of its module list, so the PDE tests never started (fixed in the script). Run 2: one error in `ImportCodeWorkspaceTest` on the Java download only (`jawata-vsc-core` already existed: Smart Import finishes on a job of its own, and the test before it left the project behind after its cleanup); fixed in the test by waiting for non-system jobs before the cleanup. That cause is inferred from the job design and the order of the tests, not observed; the fix was checked by one green run, not by a failure rate. **Restart, measured on Linux (P24, 2026-10-28, jawata-eclipse commit after 8bfb1b2; `scripts/restart-check.sh`, run inside `scripts/28k-e2e.sh` for the Java and the RCP download; the os-check run: 53 promises passed, 0 failed):** Eclipse starts on a fresh workspace with the preference "in the middle", the chat is opened by Quick Access (Ctrl+3), Eclipse is closed through File > Exit, the layout file it wrote holds the chat view in the editor area with the placed mark (so `isClosing` does keep the mark on a real exit), and a second start shows the chat page on screen without anyone opening it (read from the screen by the colour of the page's Connect button; 10 s after the start in both). Red control: the same run with the preference "side panel" fails on the layout check. **What I got wrong on the way and what it cost:** I took a screenshot taken 40 s after the second start, saw no chat, wrote a fix (open a folded editor area) and tested it; the fix passed only with a 15 s delay and the timeline of screenshots showed the cause: Eclipse opens its own Sponsor and Install-Java pages in a maximized editor about 13 s after every start, which hides all views; the unmodified code shows the chat at 10 to 15 s. The fix was reverted (no source change from it; saved diff only in the scratchpad). Not covered by P24: the last conversation reopening after a restart (needs a real agent, 21.15), and the first-run question rendered on screen. The pixel colour check fails red if the page's theme changes the Connect button colour; the control shows the layout check can fail, not the screen check (it read 0 in every picture where the chat was hidden). Still owed by other stages, written into the doc's "not covered" list: the last conversation after a restart, callouts and commit draft (13b and 22b, Amendment 1), R1 and a tool-calling chat turn (21.15).

**C24 — P-CHECK** (auditor: spec D3, D7, D11 bodies and Measures; this stage). Architect: watch over any
OS fix. E2E **P24**: the Linux os-check in Xvfb.

### Stage 25 — the sprint end-to-end and the as-built architect run; release ask (1 d, est.)

DEPENDS ON: Stages 11, 20, 24 (everything built). PARALLEL WITH: nothing. RESOURCE: cpu; token; human.

**Deliverables:**
- The full E2E gate P0–P24 from fresh clones, against the built artifacts of every repository.
- The cross-repository note gate (one test driving the real artifacts together, failing when either side
  moves): the built plug-in writes a note in an Xvfb Eclipse, the built studio reads it, and the released
  engine's sibling path reaches it; then the note's schema changed in a copy makes studio's read refuse.
- His workspaces smoke (contract §18 ring 3): three Eclipse workspaces opened once with the plug-in, two
  open → studio shows two running and one not running with no switch; close one → not running; relaunch
  one on another workspace → its note moves. The hand-over smoke: a bug reproduced in an app started by
  "Run for jawata" while the agent attaches and reports a variable's value in the chat.
- The as-built architect run over the complete deliverable set: for each capability (D1–D12), the
  production code that calls it, file and line; zero capabilities with only test callers.
- The release ask: studio release, `jawata-chat` push, an engine patch if Phase W needed one; each with
  what it proves.

**Exit criteria:** every deliverable D1–D12 has a front-door result in the ask, or is reported unproven;
zero test-only capabilities.

**C25 — P-CHECK** (auditor: every spec deliverable body and Measure verbatim; this stage). Architect: the
as-built run above.

**C25 result (2026-10-30).** Gate from a FRESH clone of all four repositories (jawata-eclipse at 5fe7cb0; jawata-mcp at tag v4.4.20 and its dist built in the clone; jawata-chat at its pinned commit f748688; jawata-studio at ab4012a, built cold): **108 promises passed, 0 failed**, default build 177 tests run, 0 failed, 2 skipped by design (`jawata-eclipse/docs/os-check-linux.md`, commit 2554e54). The cross-repository note case is promise P25 in both downloads: a copy of the note a real Eclipse wrote, with its schema major raised, is refused by studio's reader. As-built run: `jawata-eclipse/docs/as-built-28k.md`. C25 audit round 1 (fresh auditor, 2026-10-30): REFUSE on five findings, all folded above in the board row 25; a scoped round 2 follows.

**The release ask (Stage 25's last deliverable), what each item proves and what stays unproven.**

| Item | State | What it proves | His word needed |
|---|---|---|---|
| Studio release | DONE, v4.4.19 (2026-10-30, his "go") | studio lists the Eclipse workspaces, read-only; 1,288 tests, all gates green, five platform builds green | none |
| Studio test commit `ab4012a` (a copy of a real note with a raised schema is refused) | local, not pushed | the P25 promise runs against it | push of studio `main` |
| jawata-eclipse: 6 commits after the pushed `304f3cc` | local, not pushed | the third live run's fix, the as-built run, the P25 promise, the os-check fixes | push |
| jawata-chat: 17 commits ahead of origin | local, not pushed | the chat the plug-in pins at f748688 | push |
| jawata-enterprise: the 28l raw gained his Theia ask | uncommitted | the capture | commit and push |
| Engine patch | none needed by anything built in 28k | | none |
| Fourth live run of the Ask button with the fixed request | not made | would show the agent now leaves out the Co-Authored-By line (the unit test pins the text) | a live run |

Unproven at the front door, each with its home: **D1** the engine split: the engine suite is not re-run in this gate (Stage 11 audited it; C11-10, the purity scan skipping four packages, is open); **D3** the chat on Windows and macOS (28h); **D4** path A (the agent asking for a run) has no engine tool (28h), the chat note when the person debugs, profiling evidence; the hand-over smoke is not run (28h); **D7** off Linux (28h), and the spec's D7 body still says "no terminal of ours" while its header says ours; **D9** an IntelliJ project loading in studio is shown by studio's own P14, not in this gate; **D11** every OS beyond Linux (28h); **D12** the fifteen 28i rows are not read in this gate (28i); **D13** the live re-run with the fixed request.

**C26 result (2026-10-30).** Dogfood: `scripts/28k-dogfood.sh` (test `DogfoodTest`, opt-in) clones jawata-mcp at v4.4.20, makes eight of its bundles Java projects of a clean Eclipse 4.41 Java download with the plug-in installed (0 compile errors), and asks the engine inside Eclipse all 44 tools: 36 answered, `load_project` answered `HOST_OWNS_WORKSPACE` by design, seven declined my question (reasons in `jawata-eclipse/docs/dogfood-28k.md`); a rename applied and undone byte for byte with 0 compile errors before and after; a fingerprint of every project and settings file equal before and after the whole run; jawata-mcp's own tests run (4/4, 12/12, 6/6); a debug session hit a breakpoint in `ErrorInfo#getCode` and read `this.code`; `profile threads`/`gc` of the stopped JVM; a fact recorded against `LoadProjectTool` recalled by the class. **Finding F1 (ledger 28k-A16-10, predicted at C16 and marked decided but never built): `run_tests` was refused inside Eclipse for want of the runner jars.** Fixed in jawata-eclipse: `fetch-engine.sh` copies the release's `tools/` into the plug-in, `EnginePreferenceInitializer` puts them in the state area (`BundledTools`) and answers `jawata.tools.dir`; `EngineToolsTest` and `RunTestsInEclipseTest` (default build, both downloads) red with the folder empty, green with it. The engine is unchanged: **no engine patch**. F2 (an unbuilt project's rename refusal says "potential matches") and the not-shown items are ledger rows 28k-S26-2 and -S26-3. Gate from a fresh clone of all four repositories at 1e1efc7: **108 promises passed, 0 failed; default build 180 tests, 0 failed, 2 skipped** (`docs/os-check-linux.md`, commit 31977e7). Architect watch of the patch: a design fix (the host answers a setting the engine already reads, as for the runtime and coverage folders); two remarks: the copy runs in the preference initializer on first read (smaller alternative: an `EngineStartup` job) and the jars exist twice on disk (bundle and state area). **Implementation audit round 1 (fresh auditor): REFUSE on ten findings, all folded:** (1) D2 "full tool run": the settings fingerprint now covers all 44 tools; (2) A18-2 and C11-10 second half given proposed homes in the ledger; (3) as-built over-claim corrected (A18-1); (4) C11-10 homed (proposed); (5) the spec's D7 body still says "no terminal of ours": a Stage 27 deliverable; (6) dogfood record: dependency counted as declined, F1 provenance, the pre-fix refusal kept in `docs/dogfood-evidence/`; (7) profile `sample` not asked: proposed home 28h hand-over smoke; (8) chat and studio not used on jawata-mcp: named as a substitution, the fourth live run goes into the release ask; (9) F1/F2 ledger rows; (10) gate re-run on the fix commit. Commits (jawata-eclipse, local, NOT pushed): d3b23ff, 1e1efc7, 31977e7, fb3021d; jawata-enterprise: ledger and the 28l capture uncommitted.

### Stage 25a — Integration phase with 28h (the common part D42), before the dogfood stages (new, 2026-10-30, his instruction)

His words (relayed by the 28h session, verbatim): *"Talk with the other jawata agent to add an integration phase and resort the dogfood stuff an 16,19,26"* and *"We need an integration stage 28h and 28k in both sprints before dogfood stages ... 16 A16-9 ... This is one blocked, beacuse it is part of integration. The following as well: 19 A19-6 ... And 24 on hold, Windows and macOS with 28h is based on the integration as well."* Confirmed in this window by his "do so", 2026-10-30.

DEPENDS ON: 28h's agent running (its D42 integration part: the command that is jawata's agent, its registration and the recorded sessions) and 28i's autocontinue-button change request. PARALLEL WITH: nothing. RESOURCE: human, cpu, token.

**Deliverables (Linux first):**
- **25a.1 A16-9** (moved from Stage 16): the Stage 8 contract tests run against EclipseHost and the Java binding, fetched from the engine's release tag; the note-digest test.
- **25a.2 A19-6** (moved from Stage 19): quit Eclipse with a program started by Run for jawata running; the program is gone.
- **25a.3 Path A and the hand-over smoke**: the agent asks for a run through the HostRuns port (28h supplies the engine tool), a bug is reproduced in the program, the agent attaches and reports a variable's value in the chat.
- **25a.4 The agent in the Eclipse chat**: the recorded sessions of D42 play against 28h's agent in the Eclipse chat, neither with a start or connection step of its own.
- **25a.5 The autocontinue button** (28i's change request, signed spec): the button's command id is bound in the Eclipse relay (`ChatCommandHandler` lists the chat commands) with one test. **Superseded 2026-12-12:** 28i replaced the autocontinue button with the Team / Single switch, bound in Eclipse as `setTeamSingle` (jawata-eclipse `8765fc14`); R1.1 D21 changes the switch's order and colour, so 28k-R1-1's run checks the Eclipse chat test `JawataAgentInChatTest` r11 against it and changes the test with it.
- **25a.6** The items 28h's engine release carries that become testable once it does (list 9a B): trial mode and the pre-run refusal, JavaRuntimes at the four child-JVM sites, per-host settings wording.

**Exit criteria:** each deliverable shown by a test or a promise in the cumulative gate; the gate re-run from fresh clones; Windows and macOS follow in Stage 24.

**C25a** - summary to him. A prerequisite of Stages 24, 26b and 27.

### Stage 26 — releases, dogfood in anger, patch, implementation audit (1.5 d, est.)

DEPENDS ON: Stage 25 and his words. PARALLEL WITH: nothing. RESOURCE: human, cpu, remote, token.

**Deliverables:** on his words, the studio release and the `jawata-chat` push (and the engine patch if
asked). Dogfood: develop `jawata-mcp` inside Eclipse with the plug-in (contract §18 ring 3) — the 44 tools,
a refactoring with Undo, a test run, a debug session, a profile, the chat, the note in studio — every
claim enumerated. Findings → fixes → a patch on his word, or "clean, no patch" with its probes. A
fresh-context implementation audit of everything released against the spec's bodies and this plan.

**Exit criteria:** releases done on his word; patch or clean record; the implementation audit maps every
body clause to evidence.

**C26 — P-CHECK** (auditor = the implementation audit). Architect watch over the patch, if any.

### Stage 26b - dogfood with the integrated agent (new, 2026-10-30)

DEPENDS ON: Stage 25a. RESOURCE: human, cpu, token. After the integration, the dogfood of Stage 26 is repeated with jawata's own agent in the chat: the chat turn on the jawata-mcp workspace (the fourth live run, his word), `profile sample` and hotspots, coverage and mutation through `run_tests`, a positive case of the seven tools that declined (docs/dogfood-28k.md), the chat and the note in studio on that workspace. **Exit:** `docs/dogfood-28k.md` extended; a fresh-context audit of it.

### Amendment 3 (CR3): the branch, the second agent, the merge with 28h

**Read first:** the spec's Amendment 3; `ARCHITECTURE-28k-studio-in-eclipse.md` for how each piece is built (step names M0 to M10 below are its; M11 has left 28k; where it says the screens are the studio's Svelte or the seat settings sit beside seat files, the spec's D15 and D17 overrule it); `28k-CR3-ux-report.md` section 5 for every visible label and mouseover. All in `jawata-enterprise/docs/sprints/jawata-mcp/`.

**The branch.** The 28k branch is merged: `git branch --merged main` in `jawata-eclipse` lists `25a-needs-engine-after-4.5.0`, and neither repository has another 28k branch (read 2026-11-09). This work is on a new branch `sprint-28k-cr3` in `jawata-mcp`, `jawata-eclipse` and `jawata-chat`, in a worktree of each, cut from the COMMITTED `main` (`f676d1b2`, `dd7d457` and `9720ad9` when this was written). 28h's changes are uncommitted in the main checkouts and must not be carried over. Nothing is pushed without his word.

**What the second agent may touch.** Only the three worktrees and the sprint documents. **`jawata-studio` is never edited in 28k, before or after 28h;** it is read, built in a throwaway clone, or pinned. Until Stage 25i these are 28h's and are off limits: everything under `jawata-studio/src` and `jawata-studio/src-tauri`, `jawata-studio/seats`, all of `jawata-chat` except the new package `packages/screens`; in `jawata-mcp` the `agent` package, `SeatPrompts.java`, `DefaultEngineSettings.java`, `AcpBrainSession.java`, `RunningHires.java`, `HireTool.java`, `MessageRoute.java`, `java/lsp`; in `jawata-eclipse` `ChatHost.java`, `ChatPage.java`, the chat bundle's `plugin.xml` and `build.properties`, `scripts/chat-page/entry.js`, `host-adapter.js`, `JawataAgentInChatTest.java`. Also, in `jawata-mcp`: `execution/SeatBrainPicks.java` (deleted by 28h), `TheHirePathHasOneArgvSourceTest`, `RunningHiresReplaceTest`, `MessageRouteTest`, `HireToolTest`, `test-resources/acp/FakeAcpAgent.java.txt`. **The list that binds is `git status --short` in each main checkout when 25c starts, written into C25c; a file in that list is off limits whether named here or not.** Not in `HEAD`, so not to be relied on until 25i: `ChatPanelView.java` (the design's model for `ScreenView`: write `ScreenView` without it), the studio's `editorPalette.ts` and `editorTheme.ts`. `ChatPage`'s public constructor, `setHandler` and `deliver` are in `HEAD` and may be used.

**Order.** Stages 25c to 25h need nothing from 28h and can start at once, one after another (25d and 25e share one engine build). Stage 25i waits for 28h's C22b. After it: 25b, 25l, 25j, 25k, 25n. **Any later commit of 28h on `main` before 25n is merged in again before 25n's gate runs.**

### Stage 25c — CR3: the branch, and the measurement that decides the Preferences route (0.75 d, est.)

DEPENDS ON: his signature of Amendment 3. RESOURCE: cpu, local.

**Deliverables:** (25c.1) in `jawata-mcp`, `jawata-eclipse` and `jawata-chat`: `git worktree add .worktrees/sprint-28k-cr3 -b sprint-28k-cr3 main`, with `.worktrees/` in `.git/info/exclude`; a jawata workspace holding the two Java worktrees, so the compiler-accurate tools answer on them (if there is none, ask him; do not edit Java blind). (25c.2) M0: a `ChatPage` with a stub page inside a real preference page and inside a view on Linux: size, focus, closing the dialog while a call is out, the dialog's default width. (25c.3) The two first checks, each said with the call that shows it: whether memory folders add to discovery or replace it (the studio and the engine say opposite), whether the engine inside Eclipse writes the failure recording, and whether it opens the same memory store as the studio (the code says yes; run it).

**Tests:** a PDE test for each of 25c.2's four behaviours. **Exit:** the three worktrees build; the four behaviours and the three first checks written down with their measurement. **If a page inside Preferences misbehaves, stop and report: the two pages becoming views is his decision. If the engine inside Eclipse writes no failure recording, stop and report: Reporting has nothing to show until it does, and D20 is his decision.** The memory-folders answer sets the page's mouseover in 25k.

**Measured at C25c (2026-11-09, `28k-CR3-evidence/`, report `28k-CR3-C25c-report.md`), each binding the stage named:** the dialog opens 749 wide and does not grow for a page it opens on: a page asking for 791 gets 791 in a scroller and the person sees 542 with a sideways scrollbar, so **25j: the Workflow page widens its dialog when shown, and a test says so.** A late `ChatPage.deliver` after the page closed throws `SWTException: Widget is disposed` on the calling thread, so **25f and 25g: `ScreensHost` catches it when a ticket's answer arrives after close.** Memory folders replace discovery, so **25k: the field's mouseover says so.** A poll through `field` writes a row, so **25g: the Reporting page does not poll through the tool** (the architecture's rule 2, confirmed). Page size and keyboard are fine in dialog and view. **No new workspace, and the main folders stay on `main`:** a planted compile error in each worktree made its build fail (`25c-planted-compile-error*.txt`), so a whole-branch `mvn -B -DskipTests verify` from the worktree, under the machine lock, is the compile gate of every stage until 25i and stands in for `compile_workspace` where a stage's exit names it. Read through the loaded workspace; test with `mvn -B verify -Dtest=<class>` from the worktree (`-pl` with the scripts' module list leaves out the engine feature), and set `JAWATA_CHAT` to the chat worktree for any run of the chat tests (without it their expected values come from the main folder, which moves with 28h); never a refactoring tool on a worktree file (a rename there is staged against the main folder).

**C25c.**

### Stage 25d — CR3: the engine's seat door over sealed seats (M1) (1.25 d, est.)

DEPENDS ON: 25c. RESOURCE: cpu, artifact (the engine build).

**Deliverables:** `org.jawata.mcp.engine.SeatSettings` (interface), `org.jawata.mcp.execution.SeatSettingsService` over `SeatTree` and a reader of the sealed seats (the `*.md` files read from inside the installed jar and never extracted; `SeatFiles.read` already takes a `Path`, so a jar file-system path is the first thing to try), a default method `EngineApi.seats()`: each seat's name, command, purpose, on or off, brain and place in the workflow, and a check of a proposed change that answers the engine's refusal text or nothing. On, off, brain and workflow are settings read through `EngineSettings`, their keys registered in `SettingKeys`. **The door never writes a seat file.** Not a published tool. An engine where `jawata.agent.seatsDir` is set, as the studio's are, keeps reading that folder, unchanged. `seat_settings.rs` at `HEAD` is read only for which changes the studio refuses.

**Tests:** JUnit with fixture seats: a planted bad tree refused with the engine's text; a seat switched off reported off; a setting's brain reported; `getToolCount` unchanged; each test red with its code removed. **Exit:** the whole-branch compile in the worktree clean (the gate C25c proved; `compile_workspace` cannot see the worktree); those tests green. **C25d.**

**Done 2026-11-09, report `28k-CR3-C25d-report.md`.** Carried to later stages by that report: 25b makes a hire honour the three settings; 25j must not offer `codex` or `copilot` for a seat a hire would refuse, must not poll the door, and hands structured changes to one function. The engine's full suite is owed before 25i (held for the 28h release).

### Stage 25e — CR3: the engine's brain roster (M2) (1 d, est.)

DEPENDS ON: 25d. RESOURCE: cpu, artifact.

**Deliverables:** `org.jawata.mcp.execution.BrainRoster`: each brain's status, the one-word test, what this machine has for `jawata.agent.brain`, `.hireBrains` and `.reviewer`.

**Tests:** JUnit with fake programs on a test path: a program that reports signed in, one that does not, one that is missing, one that answers the test word and one that does not. The studio's behaviour for each is read from `brains.rs` at `HEAD`. **Exit:** those tests green and red with the code removed. **C25e.**

### Stage 25f — CR3: the text door, the screens bundle and the React package (M4) (0.75 d, est.)

DEPENDS ON: 25c. RESOURCE: cpu, local.

**Deliverables:** `org.jawata.eclipse.access.EngineCalls` (JSON text in and out); the friend-export lines on the two manifests; bundle `org.jawata.eclipse.screens` with `ScreensHost` and `ScreenView`; the bundle in the feature and the update site. In the `jawata-chat` worktree, new package `packages/screens` (React and TypeScript, the versions `chat-view` uses) with one port: the 11 calls of the architecture's section B.2, the two file dialogs, the version and the theme, each classified `at-once` or `promise` the way chat-core's `HOST_CALLS` is, so the compiler holds it. The screens know no host.

**Tests:** a PDE test that a tool call returns text; a manifest test that the screens bundle sees no engine type, the chat bundle's rule; a node test that the package builds and imports nothing from a host. **Exit:** those green; the site lists the bundle. **C25f.**

### Stage 25g — D17, D20: the React page build and Reporting (M6) (2 d, est.)

DEPENDS ON: 25f. RESOURCE: cpu, local.

**Deliverables:** `scripts/build-screens-page.sh`, `scripts/screens-page/`, a `screens.ref` pinned to a committed `jawata-chat` commit of the branch; the Eclipse adapter answering the port; the Reporting screen in `packages/screens`, in view `jawata Reporting`, with exactly what the ux report section 5 keeps, its text and mouseovers. Nothing is taken from `jawata-studio`; `FieldView.svelte` is read for behaviour only.

**Design:** the four rules of the architecture's section B.6, each a test: every call is a ticket answered off the interface thread (only the theme read answers at once); polls are answered from the host's last reading and re-read on focus or refresh; the page stays locked to its folder and the host keeps the allow-list of verbs; tests load the SHIPPED page.

**Tests:** a node test that every port call is answered or declared unsupported; a test that the shipped page contains no `@tauri-apps` reference and nothing from `jawata-studio`; PDE on the shipped page: renders a NON-EMPTY pile from `field` (the test writes a failure row first), a poll-count test showing an open page adds a bounded number of rows. **Exit:** those green. **C25g.**

### Stage 25h — D19: the Memory view in React (M7) (1.75 d, est.)

DEPENDS ON: 25g. RESOURCE: cpu, local.

**Deliverables:** the Memory screen in `packages/screens`, in view `jawata Memory`, with what the ux report section 5 keeps, its text and mouseovers, and two Java file dialogs behind the port. The settings block is not written: those fields are the native Memory page of 25k. `MemoryView.svelte` is read for behaviour only.

**Tests:** PDE on the shipped page: a verb round trip, a destructive verb still asks, the chat answers while a Load runs. **Exit:** those green. **C25h.**

**Written down at C25g for this stage (architect):** first split `ScreenCalls` into the ticket, executor and refusal of unknown names, and one set of named calls per screen, each with its own deadline (a reading 30 seconds, a Load or a Restore minutes), so Memory adds its calls without editing Reporting's. A question to the person (Wipe, Restore, Clean up, Retire) is an Eclipse dialog the host asks before the deadline starts, never inside it. The host keeps the list of store verbs the page may send. The test Eclipse already runs on an in-memory store (`jawata.experience.store=memory` in the test pom), so a Load, Wipe or Restore in a test never reaches the real one.

**As built (25h, after the C25h review):** `ScreenCall` carries a question and a deadline, each a function of the arguments; `ScreenCalls` asks first (through `ScreenDialogs`, Eclipse's own `MessageDialog`) and starts the deadline after the yes; a no answers `{cancelled: true}`. `MemoryCalls` keeps the action list (load, backup, export, import, restore, list, promote, promote_rule, retire_rule, wipe, and the host's own `cleanUp` = prune 30 days, dedup, compact); each action carries its own deadline, question and work and builds the engine's arguments itself, so only the host ever sends `confirm: true` (Restore), and export and import take only a path the host's own dialog returned. Listing the versions is a reading (30 s); putting one back, Load, Back up now, Export, Import, Wipe and Clean up have ten minutes. The file dialogs are their own type, `ScreenFiles`. The store's word in the summary: "held in memory only" when the store itself says it is in memory, else the store setting as it stood when the engine started (`EclipseEngine.storeSetting()`, read through `EngineCalls.storeSetting()`), so a change in Preferences is not reported as the store in use before Eclipse restarts; the 25k Memory page says that the change takes effect then. The view sends `{kind: 'focused'}` to the page on focus and every screen re-reads then, Reporting included (it re-read on its next poll before). Words that differ from the studio's because they are untrue in Eclipse, where there is one store and nothing to select: Reload status loses "from every workspace (unreachable workspaces are retried automatically)"; Wipe's mouseover says "this store", not "the selected store"; the Clean up question says "this store", not "the selected store", and loses "(running workspaces reconnect)". The summary's words for the workspace store are the studio's ("one store per workspace"); for an in-memory store and a folder store, which the studio never showed, they are new. Actions are shown as "clean up", "promote to rule", "retire" and "curation" while they run.

**After the ux seat and the 25l comparison (C25h):** a failed reading is said and asked again on its own, backing off from 5 seconds to a minute (28h's 436b7a0, in Eclipse's words "Asking again automatically…"); Reporting says a failed re-read instead of leaving old figures saying all is well, carries the store caveat (the host gives why and the 1200 ms threshold; inside Eclipse it names no workspace) and "(currently off by your choice)"; Wipe and a version's Restore are in the danger colour (28h's 14163c0); the More menu closes on a click outside and on Escape; Reload status says Loading… while it reads. Kept as the ux report rules, though the seat questioned them: the Status block below the lists, the counts repeated in Status, the 200 cap, "cures". Open, homed to 25k with its §7 questions: whether a failure reminder appears anywhere in Eclipse (the switch's effect there) and whether extra memory roots add to the discovered files or replace them (Load's mouseover).

**Left for 25j (architect, C25h), where the third screen arrives:** a registry of screens in place of `ScreenView.screenOf`'s switch; one page-probe helper for the PDE screen tests (MemoryScreenTest copies ReportingScreenTest's); a table of summaries keyed by action in `memory-model.ts`. **Done at C25j:** the registry (`ScreenMount.forView`, with one mount for views and pages) and the one probe helper (`ScreenPageProbe`, used by the Memory, Reporting and Seats tests). **Moved to 25l:** the table of summaries in `memory-model.ts`, because 25l's comparison of the Memory screen with 28h's view is the next change to that file; its exit gains "the summaries are one table keyed by action".

### Stage 25i — 28h's updates merged in; the engine release (0.5 d, est., plus his word)

**2026-12-12:** 25i.3's engine release and the pin of 28k-R1-1 are one act: the engine of the one joint release (28i R1.1, 28h-bugfixes 2d and 28k's next stages; his words *"we make one release with all"*) carries 25d, 25e and the seat files, and `engine.version` moves once, to it. 25n's fresh-clone gate runs against that engine.

**Changed 2026-11-15 (his word: "Merge now!", then "You could do this all without my involvement. What about doing things in parallel?"):** the merge half is done (C25h report). The release half moves to just before 25n, because nothing before 25n needs a published engine: 25b, 25l, 25j and 25k build Eclipse on the engine built from this branch (`JAWATA_ENGINE_DIST`). 25b and 25l depend only on the merge, so they run side by side: 25b (engine and plug-in Java) in the main loop, 25l (the screens package, the adapter, the read-only comparison with the studio) by a helper that writes no Java; Eclipse test runs stay one at a time under `/tmp/jawata-heavy.lock`. The ux seat looks at each view a stage changes before its checkpoint, starting with Memory and Reporting at C25h.

DEPENDS ON: **28h's C22b: its complete update released and published as latest**; 25d to 25h. RESOURCE: human for the release word, cpu.

**Deliverables:** (25i.1) in each worktree `git merge main`, which brings 28h's commits, conflicts resolved by hand with each one named in the checkpoint; (25i.2) the seat `.md` files added to the engine jar and release so one artifact carries them, sealed (M10); (25i.3) the engine release carrying 25d, 25e and the seat files, on his word (M3), and `engine.version` moved to it on the branch. **Written down at C25k:** the plug-in now calls engine API that only this release carries (`SeatSettings.edit` from 25j, `SettingKeys.labelOf`, `isOnOff` and the `MEMORY_SCREEN` audience from 25k), so the pin cannot move before it; and until the pin moves, the jawata workspace reads jawata-eclipse as unhealthy (its build path names the 4.6.1 jars `engine.version` pins while `.work/engine` holds the branch's engine), which refuses every refactoring tool there. Exit addition: after the pin moves and the engine is fetched, `health_check` on the javata-dev workspace reports jawata-eclipse healthy. **Then, with the refactoring tools back (architect, C25l rows 1 and 3):** `WidgetTheme` exports one reader of Eclipse's theme values (a `Function<ChatTheme.Value, String>` for a surface, probe widgets made only when a value needs them); `ScreenTheme` becomes a map of its five names to `ChatTheme.Value`s (background, foreground, accent to SELECTION_BACKGROUND, font, font size) and keeps only the light-or-dark decision, so one place says what Eclipse's accent is; `ScreenTheme#hex` is inlined and `WidgetTheme#hex` goes back to package-private.

**Exit:** `compile_workspace` clean; the engine's full suite and the Eclipse PDE run green on the merged branch; the release gate on the engine; and, for the theme fold (C25l audit row 4): `ScreenTheme` reads no Eclipse value itself (`find_references` on `WidgetTheme`'s reader shows ScreenTheme and the chat as its only callers, and ScreenTheme holds no `Display` or `Color`), and `WidgetTheme#hex` is package-private (`get_at_position kind=method` shows no `public`). **C25i — his word for the release.**

**Written down at C25e to C25g for this stage:** the root files of `jawata-chat` were off limits on the branch, so the merge must add `@jawata/screens` to its `package-lock.json`, its `knip` configuration and its `typecheck` list; until then a fresh `npm ci` in that checkout refuses. `.github/workflows/release.yml` builds the chat page and must build this one too (`scripts/build-screens-page.sh`, then `screens.ref`, which can name the same commit as `chat.ref` once the branch is merged).

### Stage 25b — D15: the plug-in without the studio (M5) (1 d, est.; new 2026-11-07, rewritten 2026-11-09 for Amendment 3)

His words: see the spec, Amendment 2 and Amendment 3.

DEPENDS ON: 25i; Stage 25a (the agent in the Eclipse chat); 28h S18a (the seat keys). RESOURCE: cpu, local.

**Deliverables:** the seats sealed in the plug-in come from the engine jar, and nothing extracts them; `jawata.agent.seatsDir` stays unset in Eclipse; **a hire in Eclipse resolves its seat by name from the sealed set, and a `seatFile` outside that set is refused** (`HireTool` reads a path today and takes the workflow from that path's folder: this stage changes that for engines with sealed seats, and leaves a `seatsDir` engine as it is; `HireTool` is 28h's until 25i, which is why this is here); the engine honours on, off, brain and workflow from the preferences; the three `jawata.agent.*` brain settings default from the roster. The studio's note of Eclipse workspaces is unchanged.

**Exit criteria:** in a clean Eclipse download with no studio ever installed, an agent hires a seat; no seat file exists outside the plug-in; a seat switched off is refused; a hire naming a file outside the sealed set is refused; a brain chosen is the one that runs; planted breaks turn each test red; the gate re-run from a fresh clone.

**Written down at C25e for this stage (architect):** `BrainRoster.agentSettings()` writes an absolute program path, so the default is worked out when the setting is read, not once at start-up. `onThisMachine()` uses the process's own PATH, and an Eclipse started from the desktop often lacks `~/.local/bin` and nvm's folders; a hire fails the same way, so the page says so instead of "not installed".

**Steps as designed at the start of 25b (2026-11-15), in order, each with its test before its code:**
1. (25i.2, M10) The 20 seat files of jawata-studio's commit in `build/seats.ref` (`69e5ed1`) are in `org.jawata.mcp/resources/seats/`, so they land at `/seats` in the engine jar (the bundle's resources go to the jar root). `build/check-seats-match-studio.sh` compares them with the studio's commit and says when the studio has moved on; an engine test checks the jar holds them. The studio keeps its own copy until it reads them from the engine (not this sprint's work; the drift check is the bridge).
2. `SeatSettingsService.forEngine`: no `jawata.agent.seatsDir` → the seats sealed in the engine's own jar (its code source; a folder in a development run reads `seats/` under it). This gives `sealedIn` its production caller.
3. `HireTool` on a sealed engine: the seat is resolved by `seat` name from the sealed set, its text read from the jar; `seatFile` is not needed, and one that names anything but a sealed seat is refused; the tree is the sealed seats with the stored workflow (the door's own `SeatTree`), on, off, brain and model are the door's row for that seat. A `seatsDir` engine is unchanged.
4. The three `jawata.agent.*` brain settings default from the roster when read (`BrainRoster.agentSettings()` at read time, not once at start), which gives it its production caller.
5. Eclipse: nothing extracts seats and `jawata.agent.seatsDir` stays unset; PDE in the test Eclipse: a hire by name runs, a switched-off seat and a foreign `seatFile` are refused, the chosen brain is the one that runs (a stand-in brain).

**C25b** — summary to him. A prerequisite of Stages 25j, 26c and 27.

### Stage 25j — D15 amended: the Seats and Workflow pages in React (M8) (2.25 d, est.)

DEPENDS ON: 25b, 25l. RESOURCE: cpu, local.

**Deliverables:** the Seats and Workflow screens in `packages/screens`, shown on preference pages `Seats` and `Workflow` under jawata over the engine's door, with what the ux report section 5 keeps, its text and mouseovers. **A change is held until Apply and taken back by Cancel**; Apply writes Eclipse preferences of the workspace and writes no file of ours. The door checks a change before Apply accepts it. Each page says when a change holds: a seat or brain from the next hire, the workflow from the next connection. `SeatsView.svelte` and `WorkflowView.svelte` are read for behaviour only, at the version 28h released.

**Written down at C25e for this stage (architect):** the roster is not on any door yet, so this stage adds it to `SeatSettings` (the package version rises again) and decides who turns its records into JSON text; no page parses anything. `statuses()` starts about ten programs and `probe()` blocks up to two minutes and costs real money: both are tickets, off the interface thread, and the status is kept and re-read on focus or refresh as Reporting's reading is. A probe's refusals are `IllegalArgumentException`s, and the door gives their text to the page.

**Tests:** PDE on the shipped page: Apply reaches the preferences and the engine uses them, Cancel leaves them alone; a refused tree shows the engine's text; Reset takes a seat's preferences back. **Exit:** those green. **C25j.**

### Stage 25k — D18, D19 (page), D22: where everything is (1 d, est.)

DEPENDS ON: 25i (the chat bundle's `plugin.xml` holds the logo and is 28h's until then), 25j (two of the entries open its pages). RESOURCE: cpu, local.

**Deliverables:** the logo's arrow with its six entries (`Memory`, `Reporting`, `Seats...`, `Workflow...`, `Preferences...`, `Help`), the logo's click unchanged; both views in Window > Show View > jawata; the native `Memory` preference page (six fields in the ux report's order); a jawata book in Help Contents, newly written (the studio's help describes the Dashboard); `jawata chat` renamed `Chat`; the chat page's sentence corrected to what an empty field does; the root page's labels in words with the key in the mouseover, checkboxes for on and off, the three settings that are not the person's leaving by the engine's audience tag. Text as in the ux report section 5.

**Tests:** PDE: each entry opens what it names; no new menu-bar word; no label is a dotted key. **Exit:** those green; ux seat's look at the arrow and the three pages. **C25k.**

**Written down at C25h for this stage:** the Memory page's `Store` field says, in its mouseover, that a change takes effect when Eclipse restarts; the Memory view names the store the running engine opened (`EclipseEngine.storeSetting()`), so it shows the change after the restart.

### Stage 25l — D21 and the screens against the views 28h released (M9) (0.75 d, est.)

DEPENDS ON: 25g, 25h, 25i. RESOURCE: cpu, local. In `jawata-chat`'s new package and `jawata-eclipse` only.

**Deliverables:** (25l.1) each React screen compared item by item with the studio's view as 28h released it, read only: what 28h changed in an item the ux report keeps is carried over, and any difference left is written down with its reason. (25l.2) D21: the adapter feeds the screens Eclipse's light or dark theme, the way the chat's is fed.

**Written down at C25g:** the adapter already feeds the theme (colours and font from the widget, and a change while the view is open). This stage adds the light and dark test. `ScreenTheme` repeats the chat's reading of the same two colours because the chat keeps its own package-private and its files were 28h's; once 25i has merged them, fold the two into one helper the chat bundle exports.

**Tests:** PDE: the 21 removed items absent, the theme on light and dark. **Exit:** those green; the summaries of `memory-model.ts` are one table keyed by action (moved here at C25j); the comparison saved in `28k-CR3-evidence/`; `jawata-studio` unchanged (`git status` there shows nothing from this stage). **C25l.**

### Stage 25m — what 28h added to the Seats and Workflow screens that needs new data (0.75 d, est.; added at C25l)

DEPENDS ON: 25l (the comparison names these). RESOURCE: cpu, local. In `jawata-mcp` (an engine call), `jawata-eclipse` (the door) and `jawata-chat`'s screens package.

**Why:** 25l.1's comparison (`28k-CR3-evidence/25l-comparison.md`) found three things 28h changed in items the ux report keeps that the screens cannot carry over without data no door gives them today (two, after the C25l audit showed the screen already had the third, W16); the plan's rule is to carry them over.

**Design (architect, C25l watch, rows 6 to 8):** one engine-owned catalogue of the models a brain offers, not a second reader built for the Seats screen: taken from the live session when one runs (`AgentBrain#models`, which the chat's model picker reads already), otherwise opened on demand when the dropdown asks, cached, and answered as a promise call (architecture rule 1); reached through the existing `EngineApi.seats()` door, so the chat's picker and the Seats page read one source. Nothing is started from the page as it is merely read (rule 2): the dropdown asks when opened.

**Deliverables:** (25m.1) the main and btw Brain dropdowns list each conversation brain with "its default model" and each model that brain's own session offers (28h b2e4abd and c280a83, D56 (f)), from that catalogue; the Brain mouseover then carries the rest of 28h's sentence ("The models listed are the ones that brain's own session offers"). (25m.2) a conversation brain whose chat adapter is missing says so with its install command (28h ec8d474, D54 (g)): the install hint is a field of the engine's brain entry, next to the adapter command it installs, passed through the seats view; no copy of the studio's table in the screens or the plug-in. **Removed at the C25l audit:** 25m.0 and 25m.3 (W16, failure targets from the engine's `places`) rested on a wrong premise: the studio computes `places` itself (`workflow.rs` :213-215, :293-296), and the screen's list is already the same set; 25l carries it over with a test instead. **Residue from the same watch, done here as the screens are touched:** the memory actions described in one `ACTIONS` table (words, title, whether it changes the store, its summary; architect row 5) with the key typed by the host's allowed actions, so a missing row is a compile error and backup's own sentence lives in its row (row 4); the screens package declares the `--screen-*` names a host sets and the adapter test holds `applyTheme` to exactly that list (row 9).

**Tests:** engine: the call reads a fake adapter's offered models; screens: the dropdown and the notice from a fake host; PDE: the Seats page shows a conversation brain's models from a stand-in adapter. **Exit:** those green, with a planted break each; the ux seat's look at the Seats page. **C25m.**

### Stage 25n — CR3 end to end, and the branch back to main (1 d, est.)

DEPENDS ON: 25b, 25j, 25k, 25l, 25m; any later 28h commit merged in first; **25i.3 (the engine release, his word) for the exit's fresh-clone gate**, because the plug-in calls engine API only that release carries (`SeatSettings.edit` from 25j; `SettingKeys.labelOf`, `isOnOff` and `MEMORY_SCREEN` from 25k), so a fresh clone against the pinned 4.6.1 does not compile (corrected 2026-11-16). The measures in a clean Eclipse, the ux and architect looks can run before it on the branch's engine (`JAWATA_ENGINE_DIST`). RESOURCE: human, cpu, token.

**Written down at C25m, for this stage's run in a real Eclipse:** (a) Copilot as the chat's brain on a machine whose Copilot configuration holds servers the studio deployed (the studio switches them off with `--disable-mcp-server`; the plug-in deploys none, so it names none: C25m deviation 5); (b) the Seats page widens Preferences to 1280 points: check the missing-adapter notice and every row are reachable on a person's screen; (c) the screens' `StoreAction` list against the verbs `MemoryCalls` allows, checked across the two repositories (C25m audit N4); (d) btw's own description says "the btw panel on the right" (from the engine's sealed seat file), untrue in Eclipse.

**Written down at C25j for this stage:** the Seats page shows each seat's "when" in the seat file's own words, shared with the studio; btw's says it starts "with /btw, the Side question button or Ctrl+Alt+S". In the real Eclipse, check each of those three ways opens btw, and where one does not, the words are corrected in the seat file (the studio's too) or the Eclipse door says what holds there.

DEPENDS ON also (2026-12-12): row 28k-D8-1 (the rule for one folder in an Eclipse and a studio workspace) settled before the fresh-clone gate; a rule that needs a change in `jawata-studio` is homed to 28h-bugfixes or 28i R1.1 with his word, because 28k changes nothing in the studio.

**Deliverables:** every measure of D15 and D17 to D22 shown in a clean Eclipse with no studio installed; the ux seat's look at each screen against its census; the as-built architect run; a fresh-context audit; on his word the branch merged to `main` with `git merge --no-ff sprint-28k-cr3` in each repository that carries it (`jawata-eclipse`, `jawata-mcp`, `jawata-chat`; 2026-12-12, audit F11) and the worktrees removed; the D8-1 test (one folder open in both: which engine serves it, and which engine writes `project-control.json` of a shared plans folder, as the rule says). Windows and macOS: the screens are added to Stage 24's check (see that stage), because the browser engine differs; if Stage 24 has already finished, that part of its check runs on its own here, in his sessions.

**Exit:** each measure mapped to saved evidence (a file per measure in `28k-CR3-evidence/`, kept as it is produced); the gate re-run from a fresh clone. **C25n** — summary to him. A prerequisite of Stages 26c and 27.

### Stage 25o — the planning folder of an Eclipse workspace (1 d, est.; folded 2026-11-20, not started)

His words, 2026-11-20: *"fold this and the other decisions as tasks into 28h plan and into 28k-> Eclipse needs a treatment for this as well. Don't start!"* · *"It is not per host. You don't have just one for multiple workspaces either. It must be for the workspace, Because this is where you hold the stuff for an initiative with multipe projects together"*.

The rule is 28h's Stage 27 (z13): one planning folder per workspace; it is a git repository and part of the workspace; adopting the workspace (a workspace-level `/setup`) is the workflow's first step; the engine refuses every later planning step until that is done. In Eclipse, the workspace is the Eclipse workspace.

DEPENDS ON: 28h Stage 27 (z13), which provides the engine's check and the workspace-level `/setup`; Stage 25b, the plug-in without the studio. RESOURCE: cpu, local.

**Deliverables:**
- In an Eclipse workspace, the planning folder is a project of that workspace whose folder is a git repository, so Eclipse's own git support shows its state.
- The plug-in offers the adopt step the first time jawata is used in an Eclipse workspace that has none. This applies to an existing workspace and a fresh one alike.
- The person chooses an existing project or creates one. The choice is stored where the engine serving that Eclipse workspace reads it.
- The plug-in does not check the rule itself: the engine refuses, and the plug-in shows the refusal with the step to run.
- A hire started from Eclipse can read the planning project. 28h's (z11) applies to it unchanged.

**Exit criteria:**
- In a clean Eclipse download with no studio, a `/sprint` step before adoption is refused and names the adopt step.
- Choosing a project that is not a git repository is refused.
- After adoption, a plan is written into the planning project and a hire reads it.
- An existing Eclipse workspace with projects is adopted without moving them.
- Planted breaks turn each test red.

**C25o**: summary to him. A prerequisite of Stage 27.

**Started in part, 2026-12-12** (his words *"yes, fold them in 28k"* to 28i R1.1's consequences; spec "Settled 2026-12-12"): the plans-folder part only. It depends on 25b only, not on 28h's z13 (which the 28h plan marks superseded). The Eclipse host hands the plans folder to its engine as `jawata.plans.folder` and offers the folder chooser that R1.1's page button ("Choose plans folder…", R1.1 D13) calls; this stage owns both the chooser and the hand-over in Eclipse. *Exit for this part:* in a clean Eclipse with a plans folder chosen, the project page's header names it and a change of the record is committed and pushed there. The rest of 25o stays held by his "Don't start!".

### Stage 25p — D23: the Jawata Project Manager and Agent Control in Eclipse (about 2 d, main's guess, not measured; new 2026-12-12)

DEPENDS ON: 28i R1.1's spec signed, R1.1 Stage 2 built, and `chat.ref` moved to that `jawata-chat` commit; 28k-R1-1 (the pin on the joint release's engine); the plans-folder part of 25o. RESOURCE: cpu, token; human (his look).

**First step, 25p.0:** count "all we have" (his words *"Use all we have"*): list every page package of `jawata-chat` at that `chat.ref` and give each one state: in 25p, deferred with a home and his word, or struck by his word (named today: the project page, Agent Control, the profile page, the side-question thread). Read whether 28h's D53 already built an Eclipse Agent Control view: if it did, 25p only checks it shows R1.1's page and D53 stays its owner; if not, 25p builds it and D53's row says so.

**Deliverables:** one Eclipse view per page in 25p, each hosting the built page in the browser widget and answering its port as the chat view does (the project page's `_jawata/project/*` over the plug-in's ACP connection; its prompts sent into the chat view by the chat's command id, as Stage 22b does, so the host bundle depends on no chat class); placement as his D10 pick (*"So chat in the middle in the editor pane and the agent control in the right or left side panel"*), the project page in a side panel too (main's design); the page rebuild from `chat.ref`; the ux seat's look at each view.

**Exit criteria** (each a line in `scripts/28k-e2e.sh`, in a clean Eclipse with the plug-in): spec D23's measure, item by item (the name; the import wizard on a fixture plans folder; no plan id and scrolling; the header texts and the empty page; an audit row and his override from the view, an agent's refused; a mark set in Eclipse reaching the engine as his channel; the same sprints, bars and marks as VS Code over one plans folder, a mark set in one showing in the other, under 28k-D8-1's rule (until that rule is settled, this line runs with the studio's engine for that folder stopped); Agent Control showing a running hire under its lead; the connection up while the chat view is closed); planted breaks turn each red. **C25p**: a fresh auditor against spec D23 and R1.1 D9 to D19, code read; the architect's watch; summary to him. A prerequisite of Stages 26c and 27.

**25p preparation cut (pm, 2026-12-12, his words "Hire the pms for 28h-bugfixes 2d, 28i R1.1 and 28k and implement in parallel!" and "Then run in parallel!"; plan `28k-25p-prep`; evidence `28k-CR3-evidence/28k-25p-evidence.md`).** Only repository `jawata-eclipse` changes, so ONE chief engineer. `jawata-chat`, `jawata-mcp`, `jawata-studio` are not changed here; a change there goes to main as a sentence. Steps, in order:
1. Architect (design mode, reads R1.1 Stage 2's design file as written, step 2.0 of `sprint-28i-r1.1-plan.md`, and the committed plans-folder part of 25o, jawata-eclipse 1a407d0) writes `ARCHITECTURE-28k-25p.md`: picture, ordered steps, each marked "needs moved chat.ref", "needs the new engine pin" or "needs neither".
2. S1, chief engineer: the Eclipse side of the dialog branch left open in 25o (the folder dialog of `ChoosePlansFolderHandler`, its error and information boxes), tested. Needs neither chat.ref nor the pin.
3. S2, chief engineer, after step 1 reports: the steps the design marks "needs neither" (the view host that will carry the page).
4. WAITING for the pin (28k-R1-1): the key-pair test `PlansFolderSetting.KEY.equals(SettingKeys.PLANS_FOLDER.name())` (the pinned engine 4.6.10 has no `SettingKeys.PLANS_FOLDER`); the record check on the plans folder.
5. WAITING for chat.ref (R1.1's pm writes the `jawata-chat` commit at C1.1-2): every step the design marks "needs moved chat.ref", each with what it waits for, written into the evidence file.
Gates per step: the single test classes the step touches, a planted break seen red, no full suite and no release check without asking main first, no push. Attempt ceiling per step: one developer arrival and at most one fix arrival.

**25p build cut (pm, 2026-12-12, plan `28k-25p-build`; design `ARCHITECTURE-28k-25p.md`; main's answers Q1 option A, Q2 R1.1 step 2.5 moves `createProjectSource` and the bridge/proxy pair into `@jawata/project-view`, Q3 a prompt is a call inside the core, Q4 stack with Agent Control on the right, Q5 no outside consumers (his earlier answer \"Of course not!\" applied by main), Q6 \"all we have\" counted at the moved chat.ref in step 25p.0; his words \"implement in parallel!\").** Main's instruction cuts S2, S3, S4 as three chief engineers on disjoint exact files of `jawata-eclipse`; this replaces the one-chief-engineer cut above for the build. Evidence folder `28k-CR3-evidence/`.

| Chief engineer | Step | Claims (jawata-eclipse) | Evidence file | Waits for |
|---|---|---|---|---|
| 1 | S2 view declared and placed | `bundles/org.jawata.eclipse.chat/plugin.xml`, `tests/org.jawata.eclipse.tests/src/org/jawata/eclipse/tests/ProjectManagerViewTest.java` | `28k-25p-s2-evidence.md` | nothing |
| 2 | S3 panel operations `choosePlansFolder`, `openPath` | `bundles/org.jawata.eclipse.chat/src/org/jawata/eclipse/chat/ChatPanelView.java`, `bundles/org.jawata.eclipse.chat/META-INF/MANIFEST.MF`, `tests/org.jawata.eclipse.tests/src/org/jawata/eclipse/tests/ChatPanelOpsTest.java` | `28k-25p-s3-evidence.md` | nothing (the design's \"after S2\" is not a file dependency; main said run disjoint files in parallel) |
| 3 | S4 core outlives the chat view | `ChatPlacement.java`, `ChatView.java`, `ChatHost.java`, new `ChatCore.java` (all in `bundles/org.jawata.eclipse.chat/src/org/jawata/eclipse/chat/`), `scripts/chat-page/entry.js`, new `scripts/chat-page/core-lifetime.test.mjs`, new `tests/org.jawata.eclipse.tests/src/org/jawata/eclipse/tests/ChatCoreLifetimeTest.java` | `28k-25p-s4-evidence.md` | nothing |
| (none yet) | S5 engine pin + key-pair test | `engine.version`, `PlansFolderSettingTest.java` | — | WAITING for 28k-R1-1 (the joint release's engine) |
| (none yet) | S6 page rebuild with the project role | `chat.ref`, `scripts/build-chat-page.sh`, `entry.js`, `project-panel.test.mjs`, built `page/` | — | WAITING for the chat.ref commit R1.1's pm hands over at C1.1-2, which must export `createProjectSource` and the bridge/proxy pair from `@jawata/project-view` (R1.1 step 2.5); also 25p.0's count of pages; also S4 (both rewrite `entry.js`) |
| (none yet) | S7 Agent Control and btw on R1.1's page | tests only | — | WAITING for S6 |

**S6 and S7 started (pm, 2026-12-13, on his word to main: "May 28k start now on the current chat commit (3d3785a), before Stage 2's repairs pass their audit?" — "Yes").** `chat.ref` for S6 is jawata-chat `3d3785a4`, PROVISIONAL. That commit holds the move of `createProjectSource` and the bridge/proxy pair into `@jawata/project-view` (bb79c26c, exported from `packages/project-view/src/index.ts`; confirmed in `28i-evidence/C1.1-2-audit.md` section 5), so the wait condition on the move is met. The page is built from a pinned clone `/tmp/jawata-chat-pin-s6` at `3d3785a4`, never from `/home/harald/CursorProjects/jawata-chat`, which R1.1 is editing. One chief engineer for `jawata-eclipse` (the only repository with code changes), steps in order: S6.0 clone and pin, S6.1 count of pages (25p.0, his words "all we have": every page `jawata-chat` has, profile-view included), S6.2 the project role, S6.3 the profile role, S6.4 `chooseFile` mapping, then S7. Evidence files in `28k-CR3-evidence/`: `28k-25p-s6-evidence.md`, `28k-25p-s7-evidence.md`. Ceiling: S6 one developer arrival and one fix arrival; S7 one arrival.

**S6r — RE-PIN, a step that runs BEFORE the joint release and may not be forgotten (pm, 2026-12-13).** When R1.1's signed commit exists (after its round-2 audit), main tells the pm; the pm then (1) sets `chat.ref` to that commit, (2) rebuilds the page from a pinned clone at that commit (never the working tree), (3) re-runs S6's and S7's tests alone, (4) writes the figures into `28k-25p-evidence.md` as section `## S6r` ending `RESULT 28k-25p-S6r closed` or `open`. The chat tests that read goldens at `chat.ref` refuse a checkout at another commit, so the clone's commit is the one `chat.ref` names. Until S6r has closed, S6 and S7 are accepted PROVISIONALLY.
| (none yet) | S8 D23 front-door lines | `scripts/28k-e2e.sh` | — | WAITING for S4, S5, S6, S7 |

Shared rules for the three: the Tycho tree allows one maven run at a time (S1 evidence); the three chief engineers run their single test classes one after the other and a refused run is repeated once no maven process runs (`lookup processes`), which is not an attempt. If a step needs a file outside its claims it stops and reports, and the pm hires a successor with the wider claim. `ChatPanelView.java` belongs to S3 alone; S4 does not edit it.

### Stage 26c — D16: the Eclipse Marketplace (0.5 d plus his accounts; new 2026-11-07, Amendment 2)

DEPENDS ON: Stages 25b, 25n and 26b green, and (2026-12-12) 25o's plans-folder part, 25p, 28k-R1-1 and 28k-D8-1; it is the final step (his words: *"Installation through the Eclipse marketplace. But this will be the final step"*), and **his word first**: listing takes the plug-in out of stealth (his words: *"Going through the marketplaces would mean going from stealth to open mode"*). RESOURCE: human.

**Deliverables:** the plug-in's update site listed on the Eclipse Marketplace; the jawata.org address kept. **Exit criteria:** in a clean Eclipse the plug-in installs from the Marketplace and updates from it; the jawata.org update-site address still installs and updates it (spec D16). **C26c.**

### Stage 27 — close-out (0.25 d, est.)

DEPENDS ON: Stage 26 and, since 2026-10-30, Stages 25a and 26b, and, since 2026-11-07, Stages 25b and 26c, and, once Amendment 3 is signed, Stage 25n, and, since 2026-11-20, Stage 25o, and, since 2026-12-12, Stage 25p, 28k-R1-1 and 28k-D8-1; it closes only with 28h (his earlier word). RESOURCE: token; human (approval of the 28h line).

**Added 2026-12-12 (audit F13):** D1's wording fix in the spec; the measurable-expectations table gets rows for D15 to D23 (it stops at D14 today).

**Deliverables:** the spec flipped to ✅ with the actuals of the measurable-expectations table; each of the
fifteen ledger rows `done` with `closed_by_test` or re-homed with his word; the 28h spec's line 2661
proposed as "signed, revision 2a" for his approval; the spec's D7 body (it still says "no terminal of ours" under a header that rules a terminal of ours) corrected; memory and the experience store updated (lessons of
the sprint, recorded and reviewed); a "no narrowing" verdict produced by a context that did not write the
stages.

**Exit criteria:** every deliverable ticked against tool evidence; the cascade row updated.

**C27** — summary to him.

---

## 6. Checkpoint summary format

- **What shipped:** files, classes, tests added (counts), commits (sha and subject; local unless he said
  otherwise).
- **Verification, as what it proves:** e.g. "the engine still publishes the same 44 tools", "the core no
  longer names a Java type in memory" — then, folded below, the commands and their numbers; the single
  tests run first and the ladder's rungs in order; full-suite count against the Stage 0 baseline; E2E
  promises P0…Pn green.
- **Expected against actual:** each row of §1's measurable expectations this stage touches.
- **Auditor:** verdict and each finding with its fold. **Architect:** design fix or bandage, findings and
  their fold, showstopper yes or no.
- **Findings or surprises** (or "none").
- **Open items for him** (a ledger, never a disguised decision ask).
- `⏸ Awaiting "continue" to start Stage <N+1>` (or, under autocontinue, the next unit already running).

## 7. Quality gates and acceptance criteria

**Per checkpoint:** P-CHECK (§5.0) complete; the stage's exit criteria each mapped to evidence by the
auditor; the E2E gate green through promise Pn; zero new public members with only test callers; no
assertion loosened; no commit with AI attribution.

**Per Phase E step:** P-STEP (§5.0) complete; 0 compile errors; 44 tools on the built dist; the step's own
check from contract §17.

**For the whole plan:**
- Every spec Measure D1–D12 met with a front-door result, or stopped for his decision; and D13 to D23 likewise (2026-12-12: D23 by Stage 25p's exit lines in `scripts/28k-e2e.sh`).
- Contract rules R1–R13 at their targets (§1 table).
- Headless clients observe nothing new (byte-identical goldens from Stage 0).
- Every release followed by its dogfood stage and its implementation audit (Stages 11 and 26).
- The as-built architect run names a production caller for every capability.

## 8. Final sign-off

The sprint is complete when: Stage 27's exit criteria hold; the spec reads ✅ with actuals; the ledger's
fifteen rows are closed or re-homed by his word; the headless release is the latest and 28h can start from
it; the studio release and the `jawata-chat` push happened on his word; `jawata-eclipse` builds its update
site locally from a fresh clone and installs on the three OSes; memory and the experience store hold the
sprint's lessons; and he has said the closing word.

## 9a. Reconciliation of 2026-10-30 (after his challenge: the board had not been kept current)

The rule of section 9 says the board is updated in the same action that changes a stage's state. It was not: after his rulings of 2026-10-28 and after the later stages ran, the rows of Stages 7 to 22b still carried the "decision owed" text of their own checkpoint day, and 34 ledger rows still read "open". This section is the checked state. Each claim was read from the ledger (`findings-28k.tsv`), the plug-in repository or the engine's v4.4.20 checkout on 2026-10-30; where I did not check, it says so.

**A. Ours, open.** (1) A16-9: the contract tests against EclipseHost and the note-digest test, from the engine's release tag (his "as recommended", never built). (2) A19-6: quit Eclipse with a program started by Run for jawata running, check it is gone. (3) Stage 27: the spec's D1 wording (C11-9: one headless host, the Eclipse host is D2), its D7 body ("no terminal of ours" under a header that rules one), the flip to done with the measured actuals, the 28h line. (4) Ledger housekeeping: set the rows verified closed to done (A17-3, A13-3, C13-8, C2-3: no engine source imports org.jawata.core.workspace, C6-5: no inline Java names left in JawataEngine).

**B. Handed to 28h through the contract (the hand-over line, his ruling 2 of 2026-10-28).** The 28h engine release carries: trial mode and the pre-run refusal (A18-1, A18-6); the double-undo routing (A18-2, proposed); JavaRuntimes asked at the four child-JVM sites (A19-1); the HostRuns port, its caller in DebugTool and the discover label, with Instruments.runs() (A19-2, A19-5, A19-8); the two debug flags exported (A19-3); path A of Run for jawata and the hand-over smoke; per-host wording of the settings registry, typed settings and the audience tag (A17-1, A17-2); the stand-in's project-level parity gate (C11-10, second half, proposed); the rename refusal wording for a never-built project (S26-2, proposed); profile sampling in the hand-over smoke (proposed); Windows and macOS (his word, 2026-10-30). **Gap found while reconciling:** the clean 28h spec names only D3 (contract with 28k) and D42/D43; none of these items is a deliverable there, so the hand-over line is not complete until 28h carries this list. Also 28h's text says the OS round is 28j and 28k, while his word of 2026-10-30 is "with 28h".

**C. Waiting for his word.** Push the four unpushed jawata-eclipse commits; one live chat run on the jawata-mcp workspace and the Ask-button run with the fixed request; JaCoCo (C15-2: DECIDED by his word 2026-10-30, "In Eclipse 28k we use the Eclipse, else our own"); deleting the two leftover studio drafts: DONE 2026-10-30 on his word (ids 429138801 and 429122738; the published v4.4.19 is still latest); the four jawata-eclipse commits: PUSHED 2026-10-30 on his word (2554e54..fb3021d); the proposed homes of A18-2, C11-10 (second half), S26-2, S26-3 and profile sampling; the merge of the two jawata-mcp branches (28h D43): to be agreed with the 28h session and folded into its integration phase.

**D. To re-home (his word): engine-internal design rows, not checked one by one.** C1-5, C1-11, C1-12, C3-3, C3-9 are defects of the jawata tools themselves (jawata-mcp issues #87 and #88 are still OPEN on GitHub; the others carry no issue number). C1-7, C1-8, C1-9, C1-A2, C5-7, C5-16 (ResidentLifecycle still arms the 15 s halt, line 39), C5-20, C6-3, C6-4 (JawataEngine still has 10 setters), C6-6 (ShippedTools has 12 components, was 20), C6-7 (DebugTool and RunTestsTool keep their older constructors), C6-8, C6-10, C8-8, C8-11 to C8-16, C9-2 are design observations whose home stage has run without closing them. None blocks a 28k deliverable. Proposal: one engine backlog owned by the 28h engine release, each row kept with its text.

## 9b. Reconciliation of 2026-12-23 (pm; main's order after his "yes" to a pm on the 28k reconciliation with building in parallel)

Full text, sources and the facts read from git: `28k-CR3-evidence/28k-reconcile-2026-12-23.md` and `28k-CR3-evidence/28k-reconcile-facts.md`. This section is the checked state; where a board row below disagrees with it, this section is right and the row begins "RECONCILED 2026-12-23".

**Where jawata-eclipse stands.** `main` equals `origin/main`, head `99bacbe`, no uncommitted file, no unpushed commit. `engine.version` 4.6.10, `chat.ref` `3d3785a4` (provisional). Latest published: engine v4.6.45 (2026-12-22), chat v0.2.31, Eclipse v0.1.0. Eclipse 0.1.1 is a commit (`8e8afbf`), not a tag.

**Built and committed since the last board entry:** 25o plans-folder part (`1a407d0`; its dialog branch `db00889`); 25p S2 (`683c280`), S3 and S4 (`fd379ca`), S3b `chooseFile` (`201a32e`), S6 the project role at `chat.ref` 3d3785a4 (`99bacbe`; 11 Java classes 53 of 53, node tests 12 and 10, AgentRelayTest 6, ChatReplayTest 9), S7 (no change needed to Agent Control or btw, read in the diff). Evidence: `28k-25p-evidence.md` and its `28k-25p-s*-evidence.md` files, each ending `RESULT ... closed`.

**Open, and what each waits for today:**
- **S5 engine pin and the key-pair test** (row 28k-R1-1): waits for the engine named by main (4.6.46, his release word). Built meanwhile against a local dist; `engine.version` is not changed in a commit before the release. Its closing tests: `PlansFolderSettingTest` with the new key-pair test, and `JawataAgentInChatTest#r11TheTeamSingleSwitchIsSetAndEchoedAsTheRecordingShowsIt` (red on 4.6.10, class B).
- **S6r re-pin:** `chat.ref` to `efec9e1` (the head of jawata-chat `origin/main`, the chat's release commit for engine 4.6.45), page rebuilt from a pinned clone under `/tmp`; S6 and S7 stay PROVISIONAL until main says R1.1's commit is signed.
- **S6.3 profile page:** blocked (source only in `packages/vscode-java` at 3d3785a4); re-read at the new `chat.ref`.
- **S8 D23 front-door lines** (`scripts/28k-e2e.sh`): waits for S5 and S6r; includes the check that a chosen plans folder reaches the engine's record (`project-control.json` in it) in a clean Eclipse (28k-R1-1, added 2026-12-12).
- **25i:** its wait on "28h's C22b" is stale (C22b ran 2026-11-10 on the published 4.6.1, C23 reached the same day); what remains is 25i.3 (one act with the pin) and the theme fold of C25l.
- **25n** fresh-clone gate, as-built architect run, audit; **26b**; **26c** (his word, last); **27**: open as written.
- **Eclipse 0.1.1 and every later Eclipse tag**: only on a released engine and on his word. The joint release 4.6.41 to 4.6.45 shipped without Eclipse (28k-R11-1 is TRUE); Eclipse ships last in the next joint release.

**What the other sprints built that Eclipse must host (each read in that sprint's plan, none invented):** Team / Single (S5's closing test); 28i R1.1 Stage 2's page repairs (come with S6r's rebuild); 28h-bugfixes 2f's slash popup W7 (S6r reads whether it is in the page; no Eclipse code unless the popup needs a host operation, then the chief engineer reports before building); 28i Stage 3 word completion (not on `origin/main` yet; the next `chat.ref` move brings it); the 7d window rules (the studio's routing does not reach Eclipse's own engine; the chat's `_meta` folders and window id do: S6r reads whether the Eclipse host supplies them and a test pins it). The 28i Workspaces list is VS Code only and is not hosted in Eclipse (his words, `sprint-28i-brainstorm.md` row 45).

**Build cut (pm, 2026-12-23).** One repository changes: `jawata-eclipse` (a change needed in jawata-chat, jawata-mcp or jawata-studio goes to main as one sentence). One chief engineer; the test manager builds the engine dist first and runs the step tests after. Evidence folder `28k-CR3-evidence/`.

| Step | Who | Evidence file | Last line | Ceiling |
|---|---|---|---|---|
| B0 engine dist for `JAWATA_ENGINE_DIST` from a clone of jawata-mcp under `/tmp` at a recorded commit of `origin/main` | test manager | `28k-reconcile-b0-evidence.md` | `RESULT 28k-B0 closed` | one build and one repeat |
| B1.1 S5: key-pair test and the Team / Single closing test against the local dist | chief engineer, jawata-eclipse | `28k-25p-s5-evidence.md` | `RESULT 28k-25p-S5 closed` | one developer arrival, one fix arrival |
| B1.2 S6r: `chat.ref` to `efec9e1`, page rebuilt from `/tmp/28k-chat-pin`, S6 and S7 classes alone again, `JawataAgentInChatTest` r11, the W7 and `_meta` reads, S6.3 re-read | chief engineer, jawata-eclipse | `28k-25p-evidence.md`, section `## S6r` | `RESULT 28k-25p-S6r closed` or `open` | one developer arrival, one fix arrival |
| B1.3 step tests of B1.1 and B1.2, the test manager's selection, no full suite | test manager | `28k-reconcile-b1-tm-evidence.md` | `RESULT 28k-B1-tm closed` | the test manager's |
| B2 S8: D23 front-door lines in `scripts/28k-e2e.sh`, run in a clean Eclipse download under `/tmp` with its own workspace | chief engineer, then test manager | `28k-25p-s8-evidence.md` | `RESULT 28k-25p-S8 closed` or `open` | one developer arrival, one fix arrival |

**Plan `28k-reconcile` in the engine's plan ledger** holds these steps; the order is B0, B1.1, B1.2, B1.3, B2.

**State of B (pm, 2026-12-23, from the evidence files):** B0 closed (dist at `/tmp/28k-mcp-pin2/build/dist/target/dist`, jawata-mcp `2dc31cb0`). B1.1 S5 closed, jawata-eclipse commit `616abc44` (key-pair test; `r11` green on a chat clone at `chat.ref`). B1.2 S6r OPEN: at `efec9e1` five classes are red (ChatReplayTest 9, ChatCommandsTest 1, ChatSetupTest 1, ChatCoreLifetimeTest 2, AgentRelayTest 1) because no session opens; inferred cause: jawata-chat now sends the window's folders and id in `_meta` and its recordings carry them, and the Eclipse host declares neither (`scripts/chat-page/host-adapter.js` lines 77-82). `chat.ref` stays `3d3785a4` in the commit. B1.3 closed (nothing to select, S5 changed one test file). B2 S8 open, waits for S6r. Needs main: the read of the replay agent's matching, and his sign-off for the host's window-folders-and-id operation (new scope, not written by the pm without his word). Full account: `28k-CR3-evidence/28k-reconcile-2026-12-23.md` section 6. **Update (2026-12-23, S6r2, `28k-25p-s6r2-evidence.md`): S6r CLOSED.** The five red classes ran with `/usr/bin/node` v12.22.9 first on the PATH; the chat's replay player needs Node 14 or newer (optional chaining in `recording.js`). With Node 22 first all fourteen classes are green at `efec9e1`; `chat.ref` committed in jawata-eclipse as `5db1fa84`; the window `_meta` was NOT the cause (the replay matches by method name, `session/new` carries no `_meta` and is answered). Eclipse tests must run with Node 22 first on the PATH; S6 and S7 stay PROVISIONAL until main confirms R1.1's signed commit. The Eclipse window declaration (7d rule) is a separate matter, not built, for main's word. **S8 (2026-12-23, `28k-25p-s8-evidence.md`): OPEN at its ceiling.** D23 items 1 and 10 have report lines with a shell test (jawata-eclipse `3ede81eb`); item 9's script used the host-only `start_sprint` (the fitting route is `project` action `status`, then `sprint_add`); items 2 to 6 and 8 need a project-page harness in an Eclipse window that does not exist; item 7 is off by his word. The update-site build fails in Eclipse's own tests against the new engine dist (384 tests, 7 failures): the engine's `hire` now requires `task` (SeatsPagesTest 2, SealedSeatsInEclipseTest 2), the settings list changed (JawataPreferencePageTest 1), two waits of 60 s not measured (ChatCoreLifetimeTest, ChatCommandsTest). That is the pin move's fallout in jawata-eclipse and has no step yet: it needs a stage S5b ("Eclipse's tests green on the new engine") before S8 can run in a real Eclipse; a new stage is main's word.

### 9c. Main's decisions of 2026-12-23 on the open points of 28k-reconcile (his word, recorded by the pm)

1. **The window `_meta` change request is DROPPED.** S6r2 measured the cause: `/usr/bin/node` v12 first on the test PATH, not the window. Node 22 first on the PATH is written into every row of `jawata-commands.md` in jawata-eclipse (created 2026-12-23, commit `2233848d`).
2. **`chat.ref` `efec9e1` stands** (jawata-chat `origin/main`, the 0.3.0 release commit, which holds R1.1). S6r is closed on it; S6 and S7 are no longer provisional.
3. **Stage 25q — the engine pin's fallout (NEW, approved).** The tests of jawata-eclipse that fail against the new engine dist (S8's update-site build, `/tmp/28k-s8-site-build.log`: 384 tests, 7 failures in five classes: SeatsPagesTest 2 and SealedSeatsInEclipseTest 2 (the engine's `hire` now requires `task`), JawataPreferencePageTest 1 (the list of settings), ChatCoreLifetimeTest 1 and ChatCommandsTest 1 (a 60 s wait; cause not measured, and the Node 12 PATH was not excluded)) are fixed in jawata-eclipse: each red test run alone first, then fixed, then the update site builds. One chief engineer, repository jawata-eclipse; evidence `28k-CR3-evidence/28k-25q-evidence.md`, last line `## RESULT 28k-25q closed` or `## RESULT 28k-25q open: <what>`; ceiling one developer arrival and one fix arrival.
4. **Stage 25r — the project-page harness (NEW, approved).** A PDE harness that loads the project role's page in an Eclipse window against jawata's own agent, the way `JawataAgentInChatTest` starts it, so D23 items 2 to 6 and 8 get their lines in `scripts/28k-e2e.sh`. Evidence `28k-CR3-evidence/28k-25r-evidence.md`, last line `## RESULT 28k-25r closed` or `## RESULT 28k-25r open: <what>`; ceiling one developer arrival and one fix arrival. Item 7 stays off by his word.
   **25r state, 2026-12-24 (pm Isabel, from `28k-25r-evidence.md` and its dev evidence files):** BUILT AND COMMITTED in jawata-eclipse as `2abd21fc`: `ProjectPageHarness` and the tests for D23 items 2 (import), 3 (list, no plan id; the 58-plan scroll NOT COVERED: needs the engine's plan-ledger format), 4 (empty-page header; the no-plans-folder and record-changed headers NOT COVERED, measured causes in `28k-25r-p1-dev-evidence.md`), 5 (audit row only) and 6 (mark reaches the engine), each green with its planted break seen red and restored. OPEN at the ceiling: item 5's override from the view (`ProjectPageOverrideTest`, red: the page reads no snapshot when a second page opens in one JVM) and item 8 (`AgentControlHireTest`, red: the page does not draw the delivered hire; cause not measured). Both files stay uncommitted and out of the build until green. Stage ends `RESULT 28k-25r open`.
   **S8 state, 2026-12-24 (pm Isabel):** CLOSED. Real clean-Eclipse run `passed=81 failed=1` (`28k-25p-s8-tm-evidence.md`, `## S8 real run 3`): D23 items 1, 2, 3, 4 (empty page), 5 (audit row), 6, 9, 10 ok in the java and rcp downloads; items 5 override, 8, 4's three header states, 7 and S6.3 print NOT RUN with their reason. The one red is the jawata-mcp engine promises script (P0 `project` schema, P4 tools/list bytes against the golden, P6, two-resident probe), handed to main. The run used `JAWATA_CHAT_ALLOW_DRIFT=1`: `screens.ref` (165a7d9) differs from `chat.ref` (efec9e1); main's ruling on the pin is open. jawata-eclipse commits `03f3114a`, `139ef06e`, `35a39904`. Eclipse ships only on the released engine (4.6.46) and chat 0.3.0, on his release word.
   **S9 state, 2026-12-24 (pm Isabel; main's decisions as ledger rows 28k-M24-1 to -5 in `findings-28k.tsv`):** CLOSED. `screens.ref` equals `chat.ref` (`ca66c495`); item 5's override (`ProjectPageOverrideTest`, phase plan's showstopper) and item 8 (`AgentControlHireTest`, `53de145e`, `66206ca5`) are green with planted breaks; D23 lines for them are real lines (`c9cf2236`). Last real run (`28k-25p-s8-tm-evidence.md`, `## S9 real run 2`): whole site build 397 tests, 0 failures, 2 skipped, BUILD SUCCESS, `content.jar` present; end-to-end `passed=85 failed=1`, the one red is the jawata-mcp engine promises script (row 28k-M24-1: re-run against engine 4.6.46 at the pin step). NOT RUN with reason: item 4's three header states, item 7, S6.3. OPEN for main: row 28k-M24-5 (a showstopper outside a phase's plan blanks the project page: jawata-mcp writes `phase` null, jawata-chat's guard rejects it). Waits for the release: the pin to engine 4.6.46 and chat 0.3.0 (screens.ref follows chat.ref); Eclipse ships last, on his release word.
5. **S8 re-cut:** item 9 (a chosen plans folder reaches the engine's record) uses `project` action `status` and `sprint_add`, not `start_sprint` (host-only). S8 runs after 25q and 25r, ceiling reset: one developer arrival and one fix arrival. Evidence `28k-25p-s8-evidence.md`.
6. **S6.3 (profile page) DEFERRED** to ledger row `28k-D23-2` in `findings-28k.tsv`, homed to "the next jawata-chat slice, owner: main" (28k does not change jawata-chat).
7. **Pin and release:** Eclipse ships on the next released engine (4.6.46, gathered on branch `release-4.6.46`) and chat 0.3.0, Eclipse last, on his release word. Until then build and test against the B0 dist (`/tmp/28k-mcp-pin2/build/dist/target/dist`).
Order: 25q, then 25r, then S8. Plan `28k-s8-run` in the engine's plan ledger holds these three steps.

## 9. Status board (updated in the same action that changes a stage's state)

| | Stage | Open |
|---|---|---|
| ✅ | −1 Cold start | his steps 1 and 2 before Stage 13 (`xvfb-run` confirmed missing 2026-10-23) |
| ✅ | 0 Baseline | **C0 P-CHECK PASS** (2026-10-23; round 1 REFUSE on two write-up findings — R table incomplete, exit-70 provenance overclaimed — both folded: full R rows in `c0-baselines.md`, 70 labelled read-from-source, E16 now adds an exit-code test first; scoped re-audit PASS). **done:** fresh clone of `7711f931`; compile 0; dist built (45 s); full suite **3,815 total, 3,811 passed, 0 failed, 4 accepted aborts** (1,516 s, e2e part 105/105); R1–R5, R11, R12 re-measured = the contract's (`scratchpad/c0/c0-baselines.md`); `build/28k-e2e.sh` P0 green on 6 of 6 starts, red on an altered golden, goldens captured. **Found:** `FindModernizationTool:52` and `ApplyNullAnnotationsTool:62,109` publish `Set.of` enums whose order Java randomises per start (4 of 6 starts differed) — P0 compares enums as sets; the engine fix (ordered lists) is the first commit of Stage 1. **Counts:** `jawata-chat` `npm test` exit 0, 112 s, 0 failed (root 3, contract 88, chat-core 152, chat-view 55, editor 67, window 5); `jawata-studio` `cargo test --workspace` 1,221 passed, 0 failed, 9 ignored (29 s); studio front end has no test script, `svelte-check` 0 errors, 3 warnings. **Boot goldens:** READY with `-token` and with `-token-file`, token file mode 600, exit 13 measured on the dist, exit 70 pinned by `HttpTransportNoticesItsOwnDeafnessTest` (`build/28k-golden-boot.txt`). R10 first measurable at Stage 1 (bundle created at E2). **Held:** the script and goldens live in the scratch clone until the `jawata-mcp` tree is free (28g's release check, push on his word, CI, tag 4.4.15). **Raise at C0:** Stage 1 cannot start until 28g has finished in `jawata-mcp`. |
| ✅ | 1 E1–E6 | **all six steps committed** (2026-10-23): `61b31973` ordered enums + e2e, `fb0f5e3c` E1, `a04f5207` E2, `2caccbb0` E3, `dabbf016` E4, `664b8f63` E5, `db35b72d` E6, `23b73ace` C1 fix (@Override; the hollow-wiring gate had counted StrictDiskSync#syncBeforeCall test-only) + P1. Gates: compile 0; R10 0 over 1,306 files; R4 production rows 1; build calls outside StrictDiskSync/RunnerClasspath 5 → 1 (ParityGate, a DECLARED sequencing deviation to E7, Stage 1 text); full suite on db35b72d 3,815 / 0 failed / 4 accepted aborts, its post-suite hollow-wiring gate FAIL → fixed, re-run PASS; e2e P0 + P1 4/4, P1 control red. Hand edits declared where a tool failed (move nested type, organize_imports ambiguity, rename collision, authoring of new types and bodies). C1 P-CHECK: fresh-clone suite at `23b73ace` 3,815 / 0 failed / 4 accepted aborts, hollow-wiring PASS, engine e2e 105/105, 28k e2e P0+P1 4/4. **Audit REFUSE on 1 (the E6 sequencing deviation is a relaxation — his word asked) and 2 (get_diagnostics on touched files never ran — needs the server)**; non-blocking 3–10 in `findings-28k.tsv` rows 28k-C1-1..10, finding 6 folded (`1b5f081c`). **C1 closed (2026-10-23):** after his server restart get_diagnostics on the 11 touched files 0 errors (finding 2 done); production callers of every new public member confirmed (BuildScope#of through its type: jawata crashes on that member, ledger C1-11); architect 6 design fixes, 2 bandages, no showstopper — F1 fixed in `38eecb38` (rebuild answers what it built; test red before, green after; 89/89; e2e 4/4), F2 homed E18, F3 (contract §4.2 amendment) owed his word before E7; the E6 deviation put to him, answered "move on", closed by E7. |
| ✅ | 2 E7–E8 | **C2 P-CHECK PASS** (2026-10-23; three auditor arrivals: round 1 REFUSE - full suite unevidenced and an undeclared loss of plan rollback on a build that throws an unchecked exception; scoped round 2 REFUSE - the watcher's poll baseline recorded after the project load; scoped round 3 SIGN-OFF). jawata-mcp `a615e8f9` E7 step 1, `aac8a929` E7 steps 2-6, `98c3971c` E8, `4f77ce78` ParityGate catches RuntimeException + the watcher follows workspace.json by its modification-time poll when the OS refuses a watch service, `a588990a` the poll baseline is recorded before the read; local, unpushed. Full suite from a fresh clone of `a588990a`: 3821 of 3825 passed, 0 failed, 4 accepted aborts, end-to-end 105 of 105; cumulative engine e2e 5 of 5 (P0-P2). Architect watch: 6 design fixes, bandages declared (C2-3, C2-11). Ledger C2-1 to C2-18; C2-18 (a plan step's own unchecked failure is not rolled back, older than E7) waits for his word on its home. New in the plan: E10b (Stage 3). |
| ✅ | 2b E7c: build only what a change touches | **C2b P-CHECK done** (2026-10-23, his option A "1->A"). The plan gate rebuilds the projects a step touches plus those that require them, incrementally; a build file means a full build; no file to go by means every project in full (`BuildVerdict#rebuildAfter`, Java answer in `JavaBuildVerdict`). Measured first: an incremental rebuild reports an added file, a modified file and the user of a deleted class. jawata-mcp `b70cb452`, `dae2c65f`, `5f6938ae`, `6af41837`, `b5f081b9`, `f5e276c9`; local, unpushed. Final fresh clone of `f5e276c9` (2026-10-24): full suite 3856 run, 0 failed, 4 accepted aborts, engine end-to-end 105 of 105, 28k end-to-end 5 of 5 (`b5f081b9` before it: 3851 run, 0 failed). Audit: round 1 REFUSE (no control that INCREMENTAL is incremental; requirer edge assumed), round 2 REFUSE (Import-Package test could not fail, stale doc, two untested behaviours), round 3 REFUSE on one ledger item (two C2-18 residuals without a home) → recorded as asks C2b-18/19; no class A/B/D finding left. Controls red: untouched class file rewritten; library-entry branch; first-owner-only; three build-file names dropped; Import-Package header dropped; catch removed. Architect: D-SIX bandage repaired (one owner lookup `LoadedProject.owning`, one name list `ProjectImporter.BUILD_CONFIGURATION_FILES`). C2-18 fixed on his yes. His words: C2b-3 accepted, C2b-15 no outside implementers; the compile-scope question folded into 28h and 35. **Round 4 (the cap)** refused `b5f081b9` on three small items plus a claim-width remark, all repaired in `f5e276c9` as C2b-20 (a refused undo is said in the throw), C2b-21 (the full-build order is pinned), C2b-22 (the compile gate is total; two-project loop test; C2b-12 and -18 reworded); five mutation controls each red with exactly one failing test. No fifth audit round was run - it needs his word; an architect watch of the round-4 diff was run by me, not by a fresh-context seat (design fix both, one preference nit left: the three log-and-diagnostic blocks of ParityGate compile could share a helper). **Open, his:** nothing owed - the ledger rows C2b-11, -12, -13, -16, -18, -19 and -20 to -22 are fixed and pinned; C2b-16's real gap (the per-call sync scan sees Java files only) stays in 28h answer E and the compile-scope question in 28h and 35. Contract text is now revision 2.2. |
| ✅ | 3 E9–E10b | **C3 P-CHECK PASS** (2026-10-24; round 1 REFUSE - two open ledger rows with no named home, plus a suite-evidence note, an "exists once" claim wider than the code, and an uncontrolled moved body; scoped round 2 SIGN-OFF). jawata-mcp `89067c0b` E9 + E10, `5384cb5b` E10b, `3bda3fd7` end-to-end P3, `867c94eb` the unwired gate follows the main-vs-test consumer into the build verdict + its baseline re-keys two members E9 retyped, `57a0f54d` the runner's pre-flight reads the verdict's rows; local, unpushed. Full suite from a fresh clone of `57a0f54d`: 3885 run, 0 failed, 4 accepted aborts, unwired gate PASS; cumulative engine e2e 7 of 7 (P0-P3). R11 and R12 for `.knowledge` and `.execution`: 0 and 0 (the 8 `.execution` rows to org.jawata.core are all `org.jawata.core.host`, the permitted leaf); marker reads in the three tools 0; 44 tools, `tools/list` golden identical. Mutation controls, all red: E9 5, E10b 11, P3 3, pre-flight 3. Architect watch: design fixes; one declared bandage (the ports are built twice, in the provider and in the tools) homed to E12 with a measure (28k-C3-8). Ledger C3-1 to C3-12; C3-3 and C3-9 are tool defects filed as jawata-mcp#87 and #88. |
| ✅ | 4 E11–E12 | **C4 P-CHECK PASS** (2026-10-24; five auditor arrivals: round 1 REFUSE - the unwired baseline not re-keyed after `OperationRegistry` moved, `RecipeStep` left behind on a ground the plan does not contain, a store lesson claimed in the ledger but absent, two holes in the ports test, a javadoc claim the code contradicted; round 2 REFUSE - the replacement lesson stated an inferred cause as fact; round 3 REFUSE - one ledger sentence over-claimed; round 4 SIGN-OFF on `3459fa60`; round 5 on the follow-on `185599f7` REFUSE on three wrong sentences, folded, code and gates held). jawata-mcp `5cafd706` E11, `b0efe924` E12, `c615d125` e2e P4, `4ead7f09` javadoc-only edges, `3459fa60` the round-1 repairs, `185599f7` the follow-on (`RefactoringChangeCache` moved by one exact rewrite of its name, kept on Harald's word "Done is done if it works"; the port constructors and `JavaSymbolAnchors.over` package-private so the compiler holds "built in one place" and the text-scan test is deleted; one shared `StubTool` replaces four private copies); local, unpushed. Full suite from a fresh clone of `185599f7`: 3892 run, 0 failed, 4 accepted aborts, unwired gate PASS, end-to-end 105 of 105; cumulative engine e2e 9 of 9 (P0-P4). `.change` holds 16 moved classes beside `ChangeContext`; R11 and R12 for `.change`: 0 and 0, import edges into `.refactoring`, `.tools`, `.java`: 0, 0, 0. `ShippedTools.build` = 11 neutral tools + `JavaProvider.tools` (33), arranged by `PublishedOrder`; `tools/list` equals the golden byte for byte (44). Ports: production callers of `JavaSymbolAnchors.over` 1 and of `new JavaTestRuntime` 1, both in `JavaProvider`. Mutation controls, all as expected: E12 nine, ports test six (then superseded), P4 three, follow-on six. Architect watch: design fixes; its two proposals (C4-8, C4-9) applied. Ledger C4-1 to C4-16; the tool defect behind C4-1 and C4-2 is jawata-mcp#89, whose cause was read and whose fix is Sprint 28j D10 (risk R4 = the default). Still open: the home of the `.java` / `.tools` coupling (C4-5, E19 proposed). |
| ✅ | 5 E13–E17 | **C5 P-CHECK PASS** (2026-10-24; round 1 REFUSE on two blockers - R5 claim false in the reviewed range, the endpoint key against ruling A3-1 unrecorded - both closed in `b5bf2ac8` and plan Stage 6 item (c); scoped round 2 SIGN-OFF; architect: no stop, rows 28k-C5-11..17 homed). Full suite on `c4209896`: 3917 tests, 0 failed, 4 aborts all within the budget; at `b5bf2ac8`: build, 27 targeted tests 0 failed, unwired gate PASS. Stage notes: (2026-10-24, before the review). jawata-mcp `a15368e2` E13, `b5a32a2b` E14+E15, `c4209896` E16+E17. Measures: R2 = 0 `System#exit` in the engine; R5 production references to `JawataApplication` 8 → 0; `System#getProperty` rows 35 → 18; exit 13 and 70 measured on the built dist (70 after 85 s via jdb), READY line and goldens unchanged (P0); `build/28k-e2e.sh` P0–P5 green; unwired gate PASS (160 baselined). Ledger 28k-C5-1..10; contract rev 2.5. Full suite and the two reviews: pending. |
| ✅ | 6 E18–E20 | **C6 P-CHECK DONE, his rulings owed** (2026-10-25). jawata-mcp `a1b74fa3` E18 closes, `521ba7d6` E18(b), `157d7466` architect fixes, `77d556fb` auditor fixes, `969c02ef`, `f387839e` unwired gate; earlier Stage 6: `ebd46545`, `4740f89b`, `ef7c5ce2`, `2545c0f8` (P6). Gates on `f387839e`: full suite from a fresh clone 3,935 tests, 0 failed, 4 aborts within the budget; `build/28k-e2e.sh` P0–P6 10 of 10; unwired gate PASS (165 baselined). Measures: R6 = 0 (protocol, transport, execution); `EngineEnvironment.hostedBy` 1 production caller; `System#getProperty` rows 14 (9 JVM facts in the engine + 5 host-side that leave at E21); `ShippedTools` names no `JavaProvider`, 1 production construction (`JavaChange`, Java side). Auditor round 1 REFUSE on 4 blockers, all folded (watcher asks `HostWorkspace`, dead members removed, ledger rows updated, E18(b) narrowing declared); architect: 2 fixes now (`register` through `publish`, the engine back to loading when its language leaves), 7 findings homed (ledger 28k-C6-4..10: Stage 7, 12, 18). Defect found on the way: 13 `run_tests` tests answered "loading" since E19 (28k-C6-1, fixed); issue #90 (store timestamps in the repeated clock-change hour). **Owed to Harald (one table at C6):** keep `ToolSource` instead of `LanguageProvider.tools(...)` (28k-C6-2); the property-row count 14 and the `ForkedTestRunner` environment allow-list as declared narrowings of two written checks (28k-C5-5, -11); re-home 28k-C4-5 to Stage 12 (28k-C2-3 is NOT re-homed: it is the first step of Stage 7, because E21's check R4 = 0 needs it); the older `ExperienceTool` constructors (test-only, about 150 sites) stay until Stage 12 (28k-C4-6); five environment reads in `org.jawata.core` stay until Stage 17 (28k-C5-11). Auditor round 2 (scoped to the repairs): B1 and B4 closed; B2 and B3 reopened on those two declarations, folded here and not audited a third time (the findings were declarations, not code). |
| ✅ | 7 E21–E22 | **RECONCILED 2026-10-30: green; no ledger row of Stage 7 is open.** **Done and gated on `bdbdc4b7`; the scoped C7 re-review ran 2026-10-28: the homes of 28k-C7-4..6 closed; REFUSE on one check that could not fail (the FakeHost check for -5 passed before the move too), folded: Stage 8 now carries a symbol search that was red before ca70f3ba and reads clean now, and says two readers moved, not three; checked by that read only, no further round** (2026-10-25). Update: the tests were ported (new `org.jawata.resident.tests`, ledger 28k-C7-8), both baseline exceptions are gone, the test runner loads a test through the bundle that holds it. Gates on `bdbdc4b7`: full suite from a fresh clone 3,935 tests, 0 failed, 0 unloadable, 4 aborts within the budget; unwired gate pass (165 entries, unchanged); the suite's own end-to-end gate 105 of 105; `build/28k-e2e.sh` P0–P7 on `a267e356` all ok. Earlier text of this row, kept for the record: (2026-10-25). jawata-mcp `71904c80` seams, `ae1c9cb9` the move into `org.jawata.resident`, `7df668f5` two tests re-packaged, `172ef421` equinox.app dropped from the engine, two forwarding test hooks inlined. Gates: IDE compile 0/0; full Maven build green; boot prints READY and finds `org.jawata.mcp.application` (extension id written dotted in the resident's plugin.xml); `build/28k-e2e.sh` P0–P7 all ok (P7 added: layout of the three jars, `-token-file` golden READY + mode 600, two-resident probe 9/9); R1, R3, R4, R5, R10–R12 = 0 (auditor re-derived them); full suite from a fresh clone of `7df668f5`: 3,935 tests, 0 failed, 0 unloadable, 4 aborts within the budget (the run on `ae1c9cb9` had 2 unloadable classes, fixed). **C7 P-CHECK**: auditor REFUSE on three points — suite not evidenced (now is), ledger not matching (rows 28k-C7-3..7 written), the unwired baseline relaxed for two test seams (open: row 28k-C7-3); architect STOP on the same relaxation, findings 1, 4, 5, 6 homed (28k-C7-4..6). The decision that text asked Harald for (delete two installed jars, or keep two baseline exceptions) is moot: a POM change removed the cause and the tests moved (28k-C7-8). Auditor round 2 (scoped, the same auditor): F1 to F3 CLOSED; two blocking points on the homes of rows 28k-C7-4 to 28k-C7-6 (Stage 12 was the wrong stage, Stage 8 did not name them), fixed in the plan text of Stage 8 and in the ledger. |
| ✅ | 8 | **RECONCILED 2026-10-30: green; its C8 questions were carried by his ruling of 2026-10-26 (the contract is finished at Stage 10) and Stages 9 and 10; the engine-internal rows C8-8 and C8-11..16, C9-2 are engine hygiene, listed in section 9a under D.** **Done and gated on `5c689117`; the C8 ask to Harald is the last step** (2026-10-26). jawata-mcp `ca70f3ba` (a host needs only the exported `.engine` API; headless readers leave the engine's directories), `853fe257` (contract tests per port, the stand-in language `org.jawata.standin`, the purity scan with its control, S4 source roots, Eclipse notes in the sibling registry, `health_check` lists the bound languages, E2E P8-S4 and P8), `5c689117` (two guards the first fresh-clone suite caught: the note folder asks `HostOS`, the symbol-anchors contract always runs one assertion). Gates on `5c689117`: full suite from a fresh clone **4,007 tests, 0 failed, 0 unloadable, 4 aborts within the budget**, its end-to-end gate 105 of 105 (the first fresh-clone run had 2 failures, both fixed and re-run); `build/28k-e2e.sh` P0–P8 all ok (34 promise checks, plus the 9-check two-resident probe it runs); unwired gate pass (167 entries, one added with its reason: 28k-C8-7); two-resident probe 9/9; the stage's test classes plus the two guards, 88/88 (run output s8-t14, not kept with the others). **The purity scan is green only with a named list**: by bytecode, 20 reference rows in 6 classes in `.domain`, `.catalogue`, `.models` and `.engine` still reach Java types (ledger 28k-C8-1, contract revision 2.5). **C8 P-CHECK**: auditor REFUSE on two points, both folded (the missing `PersonChannelContract` had no home: 28k-C8-9 and the plan list then said the port arrives in Stages 19-21, which his ruling of 2026-10-26 withdrew: the port is Stage 9 work; the count was 18, it is 20); its non-blocking points are in the ledger or noted (N2 weak error checks for `hire`/`refactoring`, N5 mutation outputs not kept). Architect: 5 design fixes, 5 bandages; 28k-C8-10 to 28k-C8-16 record them (the engine names `JavaBinding` and the literal "java"; the contracts are shared by a source include instead of a test-support bundle; the scan skips the root package; `declared()` belongs on `HostWorkspace`; the tool side channel; the unpinned note path; the empty-token encoding). **Decisions owed to Harald at C8:** 28k-C8-1 and 28k-C8-10 (fix the neutral-package references before the D1 release, or accept them as named deviations until Stage 16), 28k-C8-9 (write the four lifecycle, endpoint, ChangePaths and syntax contracts in Stage 9 or at Stage 16). |
| ✅ | 9 D1 release gate | **Built, re-audited and gated on jawata-mcp `b216b377`; the C9 ask to Harald is the last step** (2026-10-27). His ruling of 2026-10-26 ("The contract has to be finished at stage 10") is carried out in steps 9.1 to 9.9: `PersonChannel`, `HostCapabilities.languages` and `DebugTurn` (`8c882b8d`); the neutral tools re-based on the language's ports (`50646792`, `520a1890`, `60fa6385`, `1b801759`, `df7148e7`, `91866179`); the engine asks each bound language to check its own declarations (`a162f3eb`); the fresh-context re-audit of 9.1 to 9.9 refused on two points, both folded in `b216b377` (ledger 28k-C9-11). `JawataEngine` names no Java type and no language; the purity scan's named list is empty (ledger 28k-C9-4, C9-6, C9-7, C9-10). Gates on `b216b377`: full suite 4,061 tests, 0 failed, 0 unloadable, 4 aborts within the budget; end-to-end 105 of 105; `build/28k-e2e.sh` P0–P8 ok; unwired gate pass (166, unchanged); two-resident probe 9/9; test-resources gate clean. Front doors: Claude Code sees 44 tools; the studio start-path test starts the dist and counts 44 (working trees, not a fresh clone: ledger 28k-C9-5(c), Stage 11); Cursor answers on all three servers against the RELEASED 4.4.15, not the head build (ledger 28k-C9-8). Not shown: Codex, Copilot CLI, VS Code Copilot, IntelliJ assistants, Grok, Antigravity. Kept as preparation by his ruling: the write mode and refusal of `WorkspaceWrites` (Stage 18) and `EngineFace` (28h). Open from the architect watch: the embedding service as a static cache (28k-C9-9 item 2, knowledge package). Owed by him: the version number and the release word, and three decisions listed in 28k-C9-11 (the four behaviour changes; coverage and mutation still import the Java provider's jar locator; a fresh-clone run before or after the release). **Closed 2026-10-28:** his release word was given and Stage 10 ran. |
| ✅ | 10 Headless release | **Released on his word, 2026-10-27/28:** 4.4.16 (`538a1bff`), then 4.4.17 (`97ae014b`, tag `v4.4.17`, the latest release as read back from GitHub on 2026-10-28). The 4.4.17 release gate passed on `97ae014b` (embedder-on suite 4,063 passed, 0 failed; embedder-off 4,012 passed, 0 failed; hollow-wiring gate and end-to-end check passed) and CI was green on all six jobs. The streak gate was not run (his ruling 2026-10-16). Attribution audit: clean. |
| ✅ | 11 Dogfood, patch, implementation audit | **Patch shipped as 4.4.17** (ledger 28k-C11-1 to -3, -6, -7 fixed, -8 the release gate now runs the dist end-to-end check; two defects of the patch itself, found by the release gate and fixed before the tag: the artifact listing sorted by kind name instead of age, and `describeAll` left with only test callers). Implementation audit (fresh context, 2026-10-27): **D1 PARTLY MET**; gaps in `findings-28k.tsv`: C11-9 decided (his ruling: the Eclipse host is not needed for 28h; the D1 sentence is proposed for change in the spec's Amendment 1), C11-10 open (purity scan skips four packages; the stand-in proof), C11-11, C11-12 open (his decisions: `load_project` on a studio-managed resident; reading the resident's log), C11-5 partly done (his call), C11-4 declared. |
| ✅ | 12 `jawata-chat` rows | **RECONCILED 2026-10-30: green; 15 rows worked, the Theia halves are Sprint 28l/32's, nothing in 28k is open.** all 15 rows worked (13 closed; F11 and C56-3 chat halves done, Theia halves homed 32; C13-10's chooser confirm homed Stage 21); C13-8 and C12b-12 decided by the editor under his standing rule, recorded in the ledger; root `npm test` green (8/88/169/57/71/5, 0 failed). C12: architect 10 design fixes, 2 bandages (C13-6, C11-5) + 1 wrong kept reason — all folded (023dd9e); audit REFUSE on F1 (C11-5 text) + open npm test — folded; scoped re-check PASS |
| ✅ | 13 `jawata-eclipse`, WikiText, terminal | **RECONCILED 2026-10-30: green; the 'open, his: D6 tables' line below is closed, tables are built (GfmTablesMarkdownLanguageTest, WikiTextShowsSpecsTest in both downloads); ledger A13-3 and C13-8 close with this pass.** **C13 P-CHECK done** (2026-10-23): architect 6 design fixes, 1 bandage (WikiText included → required), no showstopper; audit REFUSE on 1 (empty spec property arrived as "null"), 2 (with D6 red the build made no site), 3 (D6/D7 not run inside the downloads) — all folded in 9f7d134: default `xvfb-run -a mvn -B clean verify` green (3 tests) and builds the site (2 bundles); D6 table half `-Pd6-tables` red on the signed spec, 0 of 2; `scripts/28k-e2e.sh` 8/8 (engine P0 first, R8, R9, the hook, P13 ×2 with WikiText Markdown + Terminal local resolved); controls red for D7, P13 start, R8, R9, hook; finding 3 a declared deviation (Stage 13 text) — a relaxation, **needs his word**; **round 2 (scoped, same auditor) PASS**; its non-blocking points folded: real-spec tests SKIP without a spec (620bf99, default 3 tests / 1 skipped), ledger C13-9 lifts the D6 exclusion at his decision, deviation text says Markdown support; e2e re-run 8/8 on the 620bf99 site; ledger `findings-28k.tsv` rows A13-1..3, C13-1..9. Commits 237dd8f, 57d6f27, 5d24b17, 9f7d134, 620bf99. **Open, his: D6 tables** (A accept / B tables in our plug-in, recommended — both downloads already ship `org.commonmark` + gfm-tables 0.30.0 / C other viewer). jawata-eclipse shows 0 source files in the jawata server: the reload asked for Stage 1 covers it too |
| ✅ | 13b D14 comment callouts (Amendment 1 signed) | built, audited (round 1 REFUSE, round 2 SIGN-OFF), ledger 28k-A13b-1..4 closed; the Windows line-break defect fixed in jawata-eclipse 04278d7; full Linux check 63 passed, 0 failed (2026-10-29) |
| ✅ | 13c D7 terminal of ours (Amendment 1 signed) | built; audit signed off after three rounds; ledger rows 28k-A13c-1..7 done. **2026-10-30 (jawata-eclipse `304f3cc`, local, not pushed):** the terminal takes Eclipse's editor font and surface colours and follows a font change; paste and copy work; a real resize (maximise, restore) reaches the shell; every jawata view has a Show View sentence. Each has a test that goes red when its code is removed (checked). The first build of the font code failed all 10 terminal page tests (a script run inside the page's own call timed out in WebKit); fixed by queueing it after the call. Linux check 63 passed, 0 failed (106 promises in the two downloads); full PDE run 182 run, 0 failed, 2 skipped by design. Two pictures of the terminal sent to him (in the bottom panel, maximised). **2026-10-30: he looked at the picture (box lines drawn whole, blocks drawn) and signed it off: "Sign off for that" — C13c look approved.** His pushes, the third live run, S20 and Stage 24 are not covered by that word and stay his |
| ✅ | 14 IntelliJ in studio | **RECONCILED 2026-10-30: green; round 3 PASS, ux render done, nothing open.** 5a2a710, d68c2e6, e37e7c2: reader, four fixtures, P14 (discover + import, reads back `workspace.json` with the `.iml` source folders; engine half = Stage 8 P8-S4); studio 1,231 passed / 0 failed. C14: architect DESIGN FIX (folded), audit round 1 REFUSE → folded, round 2 REFUSE (N1, own fold) → fixed, round 3 PASS. ux render DONE 2026-10-23 (studio 20519ae): harness restored and committed, it now fails on an error page (control: without mock.js 13 of 13 shots fail); the IntelliJ import section renders and the left column scrolls to its Discover button |
| ✅ | 15 W1 | **C15 P-CHECK PASS** (2026-10-28; round 1 REFUSE on one blocking finding, P15 not visible in the output, plus four notes, all folded; scoped round 2 SIGN-OFF, conditional on the JaCoCo choice staying his). jawata-eclipse `86c73f0` (amended; first commit `7888844`), local. Final run on it: default build 12 PDE tests, 0 failed (2 skipped: the real-spec tests, which skip without `-Djawata.spec.md`; D6 untouched, the real-spec half last ran at `817bbca`); `scripts/28k-e2e.sh` **15 of 15**: R8 (10 bundles, none forbidden), P15/R9 (the 8 shipped engine files byte-identical to the same-named file of release 4.4.17, floor of the four engine bundles), `P15 java` and `P15 rcp` (the eight bundles resolved in the started clean 4.41 downloads), the 12 PDE tests pass inside both. Controls red on the final script: tampered jar, a jar swapped for the resident's bytes, an engine feature naming nothing (P15/R9); a planted `org.jawata.resident` file (R8); the engine feature out of the test runtime (the PDE test). Ledger 28k-C15-1 to -4, 28k-A15-1 to -3. **Owed to Harald (28k-C15-2):** JaCoCo is required from Eclipse's release repository, not shipped from the dist as the stage text says: keep (recommended: a second JaCoCo beside EclEmma's would put two on Eclipse's classpath), or ship the dist's 0.8.15; either way installing needs that repository reachable. The architect read of the diff was run by me, not by a fresh-context seat: design fix for the separate engine feature and the single list in `feature.xml`; two bandages declared (the `${project_loc}` path, the test's repeated list). |
| 🟨 | 16 W2 + W5 | **RECONCILED 2026-10-30: ONE item is ours and open: A16-9 (decided by him 2026-10-28, never built): the Stage 8 contract tests do not run against EclipseHost and the note-digest test is missing. A16-10 (the tools folder) was built 2026-10-30.** **C16 P-CHECK DONE, two decisions owed to Harald** (2026-10-28; jawata-eclipse commits 163e6d2..8239dbe, local, not pushed). Shipped: the nine host ports, the Java binding over Eclipse's live Java model, the engine started by the workbench (an `org.eclipse.ui.startup` extension, a declared deviation from the plan's DS component, 28k-A16-7), the note (contract 14.1), the memory notice. Gates: full PDE run 38 tests, 0 failed, 2 skipped; `scripts/28k-e2e.sh` 31 of 31 including **P16** in both downloads (note written, no key, 44 tools equal to the golden of engine 4.4.17, `HOST_OWNS_WORKSPACE` from `load_project` and `project add`, clean stop deletes the note, relaunch on a second workspace moves the note); the read-only snapshot unchanged with the REAL m2e and Buildship natures (Java download) and PDE as well (RCP download). Auditor round 1 REFUSE (10 findings), round 2 SIGN-OFF on the repairs. Architect: found a real defect, the engine's folders landed in the person's workspace, fixed and controlled (red with the defaults removed). **Owed:** 28k-A16-9 (the Stage 8 contract tests and the note-digest test need the engine's test sources: fetch from the tag, or a test-support bundle) and 28k-A16-10 (`run_tests` has no tools folder in Eclipse and would fail though 44 tools are listed). Ledger rows 28k-A16-1..12. |
| ✅ | 17 D5 preferences | **RECONCILED 2026-10-30: green; A17-3 is closed by JawataPreferencePageTest and promise P17; A17-1 and A17-2 are handed to 28h (list 9a B).** **C17 P-CHECK, round 2 REFUSE on one blocking finding, folded; one decision owed** (2026-10-28; jawata-eclipse commits 14ce24a, b66763c, 28ebabe and the round-2 fold, local, not pushed). **Round 2 (scoped, fresh auditor; the round-1 auditor was no longer addressable):** A17-4 closed, A17-1 and A17-2 closed as declarations, A17-3 declared faithfully; blocking: the P17 check could not fail if the proving test went away (a deleted or disabled test still left a green count) — folded: P17 now requires the two proving tests to be in the surefire report and passed, and the check was run on a skipped and on a deleted copy of the report, each red. Lessers folded: the page description no longer says the default always applies; ledger trace of the five 28ebabe folds against the round-1 findings: launch property named = A17-1, two-setting readback = A17-4, live field per setting and picture in the build folder and P17 no longer counts tests = the auditor's weak-observable and no-op-gate points (no separate row); `JawataPreferencePage.shownKeys()` and `fieldFor()` are test seams like `ChatView.page()`. The audience tag is the architect's recommendation, awaiting his decision (28k-A17-3). The round-2 repairs are checked by reading and by the page tests (4 of 4) only; the e2e script was not re-run in a download. Shipped: one Eclipse preference page built from the engine's own list of 27 settings (a new setting appears on it by itself), defaults from a preference initializer (the engine's folders in the plug-in's state area), a launch property beats the default and is named on the page. Gates: full PDE run 42 tests, 0 failed, 2 skipped, in both real downloads; `scripts/28k-e2e.sh` 33 of 33 with P17 (two settings changed on the page show in `health_check`'s configuration, read by a client with no key); controls: one setting skipped on the page turns the key test red. UX seat: page rendered at dialog size, scrolls, picture in the build folder. Auditor round 1 REFUSE (3 findings), folded; architect: design fix on defaults, typed fields and audience tag homed to the engine release. **Owed:** 28k-A17-3 (the page lists launcher-set and experiment settings and machine-wide settings per workspace; spec D5 says every setting is on the page). Ledger 28k-A17-1..4. **2026-10-30 (`304f3cc`):** the machine-wide half of A17-3 is done: the shared store folder, data home, schema upgrade and engine notes folder are saved to and read from the installation's configuration scope (one value for every workspace of the installation), a value an earlier version kept per workspace still answers until the page is saved, and the page says so beside each. Two tests, both red when the new code is switched off. Still open: the audience tag in the engine's registry (the engine, 28h); the host names the four itself until then. |
| ✅ | 18 W3 writes | **RECONCILED 2026-10-30: green; A18-1, A18-2 (proposed), A18-6 are handed to 28h (list 9a B).** **C18 P-CHECK, auditor SIGN-OFF in round 2, two engine gaps and one decision owed** (2026-10-28; jawata-eclipse commits 57d7254, 47a8b63, e4f7865, local, not pushed). Shipped: `EclipseWrites` performs changes through LTK and the open buffer, an accepted change is one step on Edit > Undo and a trial never is, unsaved editor text and non-UTF-8 files with non-ASCII text are refused by name before anything is written; `providesJdtUiSetup` now reads the real JDT setup state (organize_imports failed inside Eclipse before). Tests: `EclipseWritesTest` 6 tests; controls red: undo manager and refusal removed (3 of 4 red), trials recorded (the trial test red), charset condition removed (the charset test red). **Open, engine side (ledger 28k-A18-1, -2, -6):** the engine never asks `refusal` before a tool runs and never passes TRIAL, so in the shipped Eclipse host a compile-gate rollback still lands on Edit > Undo, and the engine's own undo and the person's Undo can both hold the same undo change. Ledger 28k-A18-1..6. |
| 🟨 | 19 W4 instruments, Run for jawata | **RECONCILED 2026-10-30: ONE small item is ours: A19-6 (quit Eclipse with a program started by Run for jawata running and check it is gone); A19-1, -2, -3, -5, -8 and path A are handed to 28h (list 9a B); A19-7 is a Windows row (28h).** **C19 P-CHECK, auditor SIGN-OFF in round 2 (two conditions folded), D4's chat note open until Stage 21, engine side owed to 28h** (2026-10-28; jawata-eclipse commits df20b96, e42ab95, fecd9d7, local, not pushed). Shipped: `EclipseDebugTurn` (the person wins: Eclipse's Debug ends the agent's session, the agent's next attach is refused; a plain Run and a program run for jawata never count), `HostRuns` (the person's run configuration started in Run mode on an unsaved copy with the debug agent and the recording, as a background job in the status bar the person can cancel; the saved file is byte for byte unchanged; a debug agent of the person's own is replaced so the program never waits; a process id that cannot be found fails the run), the Run > Run for jawata menu (path B, proven to be in the workbench Run menu, an explained empty state). Tests: `HostRunsTest` 10 tests in the Xvfb Eclipse; full suite 57 tests, 0 failures, 2 skipped by design; `scripts/28k-e2e.sh` 37 of 37 in the real Java and RCP downloads including P19. Controls red: person's debug launch ignored (debug-turn tests red), working copy saved (saved-file test red), the Console opening (the focus test red, found by the full suite when `WikiTextShowsSpecsTest` failed after it; fixed by not registering the launch). **Found:** a program run for jawata made Eclipse create a Console and open and focus the Console view even with the debug UI's Console switch off; only an unregistered launch avoids it (ledger 28k-A19-6, consequences named). **Open for D4:** the note in the chat when the person starts debugging is not carried yet: part (b) is now a Stage 21 deliverable with a test, part (a) (the engine names the reason on a person-ended session) is a 28h engine edit (28k-A19-9); D4 is not called done before (b) is measured. **Engine side, 28h (ledger 28k-A19-1, -2, -3, -5, -8):** the four `java.home` call sites, the host-run port and its caller, the shared flag constants, the port-name hand-off, test-run launches. The ux seat ran as a self-run (28k-A19-10), not a fresh-context seat. Ledger 28k-A19-1..11. |
| ✅ | 20 S1–S3 studio (**RELEASED 2026-10-30 as studio v4.4.19, his "go": the two S20 commits rebased onto 4.4.17 (one conflict, an import of the deleted `workspaceLive.ts`, dropped), gates green (1,288 passed, 0 failed), attribution audit clean, release build green on all five platforms, `/releases/latest` = v4.4.19 with 11 assets. 4.4.18 was tagged and never published: its Linux build failed at the AppImage repack (the unpinned packing tool now refuses owner-only files); fixed in `release.yml`. A draft v4.4.18 and a second draft v4.4.19 remain on GitHub, not deleted.**) | **S20 is 28k's own deliverable, and its studio release is a 28k step whose go is Harald's (**go given 2026-10-30: "go"**) (2026-10-28, folded back on his instruction as relayed by the 28g session, not typed to this one):** studio 4.4.16 went out without S20 on purpose, released from a clean worktree at `ea69939`; the 28g session withdrew its "studio 4.4.17" question and will not release S20. Both commits are on this clone's studio `main` (2 ahead, 1 behind origin: the 4.4.16 release commit, checked); `git pull --rebase` before any push, a conflict is possible only on the version lines; the 28g session reported both commits cherry-pick cleanly onto `ea69939`. Nothing is pushed or released. **C20 P-CHECK, auditor SIGN-OFF in round 2 (round 1 REFUSE, narrow, folded)** (2026-10-28; jawata-studio commits 6209cb8 and f46247c, jawata-eclipse commit 60efc13, local, not pushed; studio gates 1,285 passed 0 failed). Shipped: studio reads the engine notes (`src-tauri/src/eclipse_notes.rs`: live, stale, reused pid, malformed, newer major, absent folder, as the Java `EngineNotes` does), lists each Eclipse workspace beside the headless ones as "Eclipse", running or not running, remembers every one it has seen, and the tray shows the same rows greyed; an Eclipse row has no switch, no start and no click; studio deletes no note and writes nothing into an Eclipse workspace. `residents.json`, `SiblingRow` and `write_sibling_registry` are untouched (diff). Tests: 36 new in studio plus the lost-update test (red 160 of 300 on the old code, green 300 of 300); studio gates 1,284 passed 0 failed; fixtures byte-identical to the engine's set; `scripts/28k-e2e.sh` 43 of 43 with P20 in the real Java and RCP downloads (real Eclipse instances write real notes: 1 running; that one closed, 0 running and 1 not running; two open and one closed, 2 running and 1 not running, studio deleted no note). **Declared narrowing (ledger 28k-A20-6):** studio has no command-line door to its dashboard, so P20 runs studio's compiled production functions through an ignored integration test, not the built app and not the Tauri command; the notes folder is overridden on both sides; his own look at the built studio with two real Eclipse windows is homed to Stage 24. **Engine side and platform (28k-A20-1, -2, -3):** the Java reader treats a port above 65535 as live (28h), only Linux start-time is verified (Windows and macOS: his sessions, Stage 24), the remembered list only grows. The ux seat ran as a self-run (28k-A20-5); the header count that ignores Eclipse workspaces is declared, not changed. Ledger 28k-A20-1..6. |
| ✅ | 21 W6 chat | **RECONCILED 2026-10-30: green; 21.13 is 28i's by his ruling, 21.15 was run (three live runs), Windows and macOS are 28h's by his word.** **C21 reached, two decisions owed to Harald** (2026-10-28; jawata-eclipse commits 0ad7018..b9e8d55, local, not pushed; suite 109 run, 0 failed, 2 skipped). Done: 21.1-21.12, 21.14, 21.16, and the five blocking findings of the fresh audit. Open: 21.13 (decision A) and 21.15 (decision C); the ux seat on the instrument-result reports; the architect's checkpoint view is recorded in the C21 ask. |
| ✅ | 22 W7 import | **C22 P-CHECK: fresh auditor SIGN-OFF, architect watch done** (2026-10-28; jawata-eclipse commit 103ca41 and the fold after it, local, not pushed; suite 113 run, 0 failed). File > Import a VS Code workspace reads `folders[].path` (comments and trailing commas accepted, as VS Code writes them) and opens Eclipse's Smart Import for each folder, the person confirming each; jawata creates no project. **Path taken: the signed fallback** (Smart Import's classes are internal; the wizard is reached by its registry id `org.eclipse.e4.ui.importer.wizard` and pre-filled by method name). Equal to an import by hand on the fixture; three red controls. **Declared deviation:** the plan asks for a fixture byte-identical to studio's reader tests, but studio's test (`a_code_workspace_file_is_still_read_as_one`) writes the same JSON shape inline with an absolute path, so no shared file exists; owed to him as a one-line decision whether studio's test should read the Eclipse fixture. **ux seat on the command, run by the author in the seat's terms (2026-10-28; the seat has no gate, so this is a count the reader checks): census 7 blocks, judged 7.** (1) the File menu entry "Import a VS Code workspace..." with its mouseover: reader the person who has a VS Code workspace and sits in Eclipse, action to start the import; asked for by plan Stage 22 "the command reads folders[].path". (2) the file chooser (title, filter "*.code-workspace"): reader the same person, action to pick the file; asked for by the same sentence. (3) Eclipse's own Smart Import wizard, once per folder: not ours, kept (the plan's "the person confirming each"). (4) the unreadable-file error: reader the person whose file is not JSON, action to fix the file. (5) the missing-folders notice at the end: reader the person whose workspace names folders that moved, action to import them by hand. (6) NEW, from the architect and the auditor: the notice when this Eclipse cannot pre-fill the wizard, so the person knows which folder to choose. (7) NEW: after a cancelled wizard, the question whether to skip the remaining folders, so a 40-folder workspace does not mean 40 cancels. Nothing was added that nobody asked for; (6) and (7) answer two findings and are pinned (7 by two tests with a red control; 6 by reading only, since no test Eclipse lacks the method). Removed: nothing. Deviation to him: none. **Lesser, kept with homes:** a folder without a `.project` is not in the fixture (the next change in this package); a stub-wizard test of the degraded pre-fill path and a shared temp-folder helper for the tests are cleanups for the same change. |
| ✅ | 22b D13 commit drafts (Amendment 1 signed) (**2026-10-30, third live run, his "Yes" (jawata-eclipse 21f68d0, local): a real agent (Haiku 5.5) given the Ask button's request in a fixture repository wrote the draft at `.git/jawata-commit-draft.txt` (a write inside `.git` was allowed) but added `Co-Authored-By: Claude Haiku 5.5`, which the view's check refused with its reason. Fixed: the request now says not to add that line or any mention of an AI; `CommitDraftTest` pins the text and goes red without it (checked). The live re-run with the fixed request is NOT made: it needs the update site rebuilt and his word for a fourth run.**) built and checked on Linux (63 passed, 0 failed); route = the fallback view (measured, decided by the agent); live half (asking Claude in the Eclipse chat) waits for the live agent turn of 21.15; C22b raised with the route decision. **2026-10-30 (`304f3cc`):** the "Ask the agent" button is built: it runs the chat's `sendPrompt` command by its id with the sentence that names the draft file, so the host bundle depends on no chat class; a failure is shown under the draft. Tested with a stand-in handler for the command (2 tests, both red when the request text or the failure message is removed); the host's no-commit-no-push scan still passes. Not run: a real agent writing a draft through the button (needs a third live run, his word) | | **RECONCILED 2026-10-30: green; built and pinned by unit tests and the third live run; a fourth live run with the fixed request is in the release ask (his word), not a build item.** 
| ✅ | 23 D10 placement | **C23 reached 2026-10-28: the post-pick audit round 2 (scoped to the eight repairs, same auditor) SIGNED OFF; one detail is his, first Eclipse start or first chat open (Stage 23, 'Decision owed to him (D10 detail)'). Built as he picked (2026-10-28); local commits cc87eaa and the C23 fold after it in jawata-eclipse, not pushed; C23 audit (post-pick round 1 REFUSE on eight findings, all folded; round 2 scoped to the repairs SIGN-OFF) and architect watch are in Stage 23 above; R1 and a tool-calling turn on the view still owed (21.15); a real restart is Stage 24's.** His pick: the chat stays one view that opens in the middle (editor area) or in a side panel by preference, asks once at first opening, and reopens the last conversation; the editor-area page is deleted. Full suite on the committed code: 132 tests, 0 failures, 2 skipped (the same two as before). New: `ChatPlacementsTest` 10 tests (middle, side panel, first-run question asked once and kept, question closed without an answer, closed chat opens again as chosen, open chat stays, saved layout holds the chat view and its mark, a chat carrying the mark is not moved, a chat closed from the middle opens in a side panel when that is now chosen, the real question's two buttons) and `ChatLastConversationTest` 5 tests (reopened when wanted; not when off, none kept or no agent; kept on prompt, load or resume only; stored form; preference page saves both choices). Red controls (four runs, each reverted and the suite re-run green): with the move into the middle, the reopen on start and the session memory disabled, exactly seven tests went red; with the restore guard removed and the question's buttons swapped, exactly the restore-guard test and the real-question test went red; with the mark not cleared on close, the close test went red (with five others); with the move out of the middle disabled, the close test went red (with four others). Earlier: with the three behaviours disabled (the five that need the move, the reopen test, the memory test) and the side-panel, stay-open, not-reopened, preference and preference-page tests stayed green; the mutations were reverted and the suite re-run green. Found on the way: looking up the shared editor area by id returns a placeholder, not the area (a probe showed it), which the move now follows; Eclipse reopens a view where it last was, so a chat the person chose to keep in a side panel is sent out of the middle on opening. In the test workbench a closed chat left commands unhandled until another part was activated; this is a test-workbench effect and the placement tests activate the Project Explorer first. **Not measured:** a real restart of Eclipse (the saved layout is shown to hold the chat view and its placed mark, and a restored chat is told from a new one by that mark; what a restarted Eclipse then does has not been run); whether the real agent can reopen a session (needs 21.15); the picture of the chat in the middle was written by the test but not yet read by the ux seat. P23 script lines updated (7 and 5 tests) and syntax-checked, not run against a downloaded Eclipse. Decision still owed to him: none for D10; 21.13 and 21.15 stay with him. |
| ⏸ | 24 D11 every OS (**2026-10-30 night, his instruction: based on the integration phase, Stage 25a; the Windows and macOS dogfood is with 28i as well**) (**2026-10-30, his word: same as Stage 27: tested on all platforms with 28h, and 28h closes after that**) | **ON HOLD, his word 2026-10-28: "we cannot close this until we have 28h running and the integration here"; Windows and macOS are covered by his own use of the integrated Eclipse.** **Linux half done 2026-10-28** (jawata-eclipse 8bfb1b2, fb64338, 8577699, local): the Linux os-check is green in both downloads: 55 promises passed, 0 failed, with the real restart and the first-run question shown in each (`docs/os-check-linux.md`), with P24 = a real restart keeps the chat in the middle, and the first-run question is on screen once. Waits for: his Windows and macOS sessions, Amendment 1 (13b, 22b) for the callouts and the commit draft, 21.15 for the last conversation after a restart. See the Stage 24 status. |
| ✅ | 25 Sprint E2E, as-built architect, release ask (**2026-10-30: gate from a fresh clone of jawata-eclipse at ff0aeb7 = 108 passed, 0 failed, with the new P25 promise (a copy of a real note with its schema major raised is refused by studio's reader) on both downloads; as-built run `jawata-eclipse/docs/as-built-28k.md`: 136 public members, 19 test-only, 18 seams or view ids and ONE capability group with no production caller, path A of Run for jawata (home 28h). C25 audit round 1 (fresh auditor): REFUSE on five findings: (1) hand-over smoke neither run nor declared (now declared unproven, home 28h); (2) "fresh clones" wider than the evidence (engine from the working checkout, chat from local tarballs): re-run from a fresh clone of all four repositories in progress; (3) os-check's "not covered" text contradicted its own P13b/P22b lines (fixed 5fe7cb0); (4) 177 tests against the board's 182: the 182 counted five tests of four classes (CalloutFirstCheckTest, EGitCommitBoxMeasureTest, ProbeMoveTest, ProbeReopenTest) whose compiled files are still in the working tree's `tests/.../target/classes` while no source for them exists or is tracked (measured 2026-10-30); the true default count is 177 (fixed in the record). **C25 round 2 (scoped, same auditor): SIGN-OFF. Pushed 2026-10-30 on his "yes" (attribution audit clean first): jawata-eclipse `304f3cc..2554e54` (6 commits), jawata-studio `8001bd5..ab4012a` (1), jawata-chat `2db5397..f748688` (17); jawata-enterprise `7dba13f..b5efa02` earlier the same day.**; (5) the release ask must list the unproven items (below).**) his words. **2026-10-30, his word ("decouple and move on"): Stage 25 depends on the Linux half of Stage 24 only (done: 63 passed, 0 failed); Windows and macOS stay open and are reported as unproven in the release ask; Stage 24 itself stays on hold.** Stage 25 still depends on Stages 11 (done) and 20 (built; its studio release is a go of his, asked in Stage 25's release ask) | | **RECONCILED 2026-10-30: green; gate 108/0 from fresh clones (re-run on 1e1efc7), the unproven items are named with homes in section 9a.** 
| ⬜ | 25a Integration phase with 28h (common part D42) | **new, 2026-10-30, his instruction**: A16-9 (from Stage 16), A19-6 (from Stage 19), path A and the hand-over smoke, the agent in the Eclipse chat, the autocontinue button (28i's change request), the items 28h's engine release carries; depends on 28h's agent; Stages 16 and 19 turn green when their item is done here |
| ✅ | 26 Releases, dogfood, audit | **RECONCILED 2026-10-30: green; exit criteria met (releases on his words, no engine patch, audit signed off in round 2); the four unpushed jawata-eclipse commits are a push awaiting his word, not a build item.** **2026-10-30: releases done on his words (studio v4.4.19; the three pushes); dogfood done and its fix built (see the C26 result block above); no engine patch; implementation audit round 1 REFUSE (10 findings folded), scoped round 2 (same auditor) SIGN-OFF, two non-blocking notes (A18-3 home re-proposed; the PROPOSED homes await his word).** Open for his word: push the four local commits, the fourth live run (chat turn on the jawata-mcp workspace and the Ask button with the fixed request), the proposed homes in the ledger |
| ⬜ | 26b Dogfood with the integrated agent | **new, 2026-10-30**: chat turn on the jawata-mcp workspace (his word), profile sample, coverage and mutation, positive cases of the seven declined tools; depends on 25a |
| 🔄 | 25c to 25h CR3, parallel-safe (Amendment 3) | built: every measure of D17 to D22 passed in two clean Eclipse downloads, 343 tests 0 failed in each (`28k-CR3-evidence/25n-measures.md`); closes with 25n's fresh-clone gate, as-built architect run and audit (reconciled 2026-12-12, audit F14) |
| ⬜ | 25i 28h's updates merged in, engine release | **RECONCILED 2026-12-23 (section 9b): the wait on 28h's C22b is stale (C22b ran 2026-11-10, C23 reached the same day); what remains is 25i.3, one act with the pin (S5), and the theme fold of C25l; the engine release is main's word (4.6.46).** Earlier text: waits for 28h's C22b and his word |
| 🔄 | 25b D15 the plug-in without the studio (rewritten 2026-11-09) | built: D15 and D15 amended passed in two clean Eclipse downloads (`28k-CR3-evidence/25n-measures.md`, `SealedSeatsInEclipseTest`, `SeatsPagesTest`); closes with 25n's gate (reconciled 2026-12-12, audit F14); the update site on jawata.org is 28h's S21 (e) |
| 🔄 | 25l, 25j, 25k, 25m, 25n CR3 after the merge (25j to 25m done; 25n's release half open) | 25j done (C25j signed off), 25k done (C25k signed off 2026-11-15, report `28k-CR3-C25k-report.md`), 25l done (C25l signed off in audit round 3, 2026-11-16, report `28k-CR3-C25l-report.md`); 25m done (C25m signed off in audit round 3, 2026-11-16, report `28k-CR3-C25m-report.md`); 25n before the release done 2026-11-16 (every measure of D15, D17 to D22 passed in clean Java and RCP downloads, `28k-CR3-evidence/25n-measures.md`; ux look `25n-ux.md`; e2e P17 fixed); open: the release half of 25i (his word, with the theme fold), then 25n's fresh-clone gate, as-built architect run and audit |
| 🔄 | 25o the planning folder of an Eclipse workspace (folded 2026-11-20) | **RECONCILED 2026-12-23 (section 9b): the plans-folder part is built and committed (1a407d0, dialog branch db00889); its key-pair test and the record check wait for S5 and S8.** Earlier text: the plans-folder part started 2026-12-12 on his fold (depends on 25b only; section "Stage 25o"); the rest held by his "Don't start!", after 28h Stage 27 (z13) and 25b |
| 🔄 | 25p the project page and Agent Control in Eclipse (new 2026-12-12, his word) | **RECONCILED 2026-12-23 (section 9b): S1, S2, S3, S3b, S4, S6 (provisional, at chat.ref 3d3785a4) and S7 are built and committed, head 99bacbe; open: S5 (the pin), S6r (re-pin to efec9e1), S6.3 (blocked), S8.** Earlier text: not started; his word 2026-12-12 to main's ask "should the Eclipse plug-in get the full chat set, the project page and Agent Control, and not only the chat?": **"Use all we have"**. 28i built both pages as host-free packages of jawata-chat (`packages/project-view`, Agent Control in `chat-view`), and 28i's design says "Project Control in Eclipse is 28k" (ARCHITECTURE-28i.md); no 28k stage held it. Deliverables, placement, dependencies and exit: section "Stage 25p" (spec D23), which this row does not repeat. Size: main's guess, about 2 d, not measured. Ledger 28k-D23-1 |
| ⬜ | 26c D16 the Eclipse Marketplace (new 2026-11-07, Amendment 2) | open; after 25b and 26b, and only on his word (it ends stealth). **2026-12-12, his words: "Installation through the Eclipse marketplace. But this will be the final step"**: it stays the last stage before the close-out |
| ⬜ | 28k-R11-1 the three consequences of 28i R1.1 (new 2026-12-12, his words "yes, fold them in 28k") | **RECONCILED 2026-12-23 (section 9b): (1) the joint release shipped without Eclipse (engine v4.6.45, chat 0.2.31 published; Eclipse latest is v0.1.0); the pin follows main's word (4.6.46) and is built against a local dist until then; (2) 25p's project page is built at chat.ref 3d3785a4 provisionally, S6r re-pins to efec9e1; (3) the plans-folder hand-over is built (1a407d0).** Earlier text: (1) the pin of 28k-R1-1 moves from 4.6.38 to the engine of the one joint release (R1.1 with 28h-bugfixes 2d and 28k's next stages; his words "we make one release with all"), because Eclipse ships in that release; (2) 25p hosts R1.1's Project Manager page (R1.1 D9 to D19), so 25p waits for the `chat.ref` that carries it (section "Stage 25p"); (3) the Eclipse host hands the plans folder to the engine as `jawata.plans.folder` (section "Stage 25o", started part: a clean Eclipse with a plans folder chosen, the page's header names it and a record change is committed and pushed there). Spec: sprint-28k-eclipse.md, "Folded 2026-12-12 from 28i R1.1" and D23 |
| ⬜ | 28k-R1-1 Eclipse 0.1.1 on the joint release's engine (new 2026-12-12; the pin changed by 28k-R11-1 (1)); DEPENDS ON: the joint release's engine built and released (28i R1.1 Stages 1 to 3, 28h-bugfixes 2d, his release word), one act with 25i.3 | **RECONCILED 2026-12-23 (section 9b): still open; the joint release is engine v4.6.45 (published 2026-12-22) and main names 4.6.46 as the pin once released; steps B1.1 and B1.2 of 9b run against a local dist; `engine.version` stays 4.6.10 in every commit until main's word.** Earlier text: left out of R1: `engine.version` names 4.6.10, which has no Team / Single option, so `JawataAgentInChatTest` r11 fails; move the pin to the joint release's engine (not 4.6.38: Eclipse ships in the joint release, 28k-R11-1), page rebuild, `mvn verify` (r11 checked against R1.1 D21's switch), `scripts/28k-e2e.sh`, then 0.1.1 (local release commit 8e8afbf, its version to be set again) ships in the joint release, Eclipse last; 25i's release half and 25p depend on it. **Added 2026-12-12 (pm, from the 25o part's first round):** the pin 4.6.10 has no `SettingKeys.PLANS_FOLDER` (first in v4.6.38), so the plug-in's plans-folder store holds the key as its own constant `PlansFolderSetting.KEY` = `jawata.plans.folder`; the step that moves the pin ALSO adds the test `PlansFolderSetting.KEY.equals(SettingKeys.PLANS_FOLDER.name())` (red if the names ever differ) and the check that a chosen folder reaches the engine's record (`project-control.json` in it) in a clean Eclipse; the 25o part is not called closed for its end-to-end exit until that test has run green |
| ✅ | D8 under his decision A (new 2026-12-12, ledger 28k-D8-1); CLOSED 2026-12-12 by his answer "SO this is fucking per workspcae": each workspace has its own plans folder and its own engine writes it, so no shared-folder rule is built (`28k-CR3-evidence/28k-25o-D8-evidence.md` section 4) | his word "A for sure": Eclipse's own engine serves Eclipse's one workspace, Eclipse starts it, the studio keeps running his other workspaces; open: one folder in both an Eclipse and a studio workspace (two engines on the same files): read the studio's handling of the Eclipse note, then a rule with a test or a question to him; the rule also names which engine writes `project-control.json` when both read one plans folder, the other only reading it (spec D23); before 25n's fresh-clone gate. **Read 2026-12-12 (pm):** the studio only lists Eclipse workspaces and stops nothing; both engines write the whole `project-control.json` and none re-reads it, so the rule needs engine and studio changes 28k does not make; written as one decision for him (options A, B, C, recommendation A) in `28k-CR3-evidence/28k-25o-D8-evidence.md`, awaiting his word |
| ⬜ | 27 Close-out | his approval of the 28h line. **2026-10-30, his word: this is finalized with 28h (jawata is the agent) only.** |
