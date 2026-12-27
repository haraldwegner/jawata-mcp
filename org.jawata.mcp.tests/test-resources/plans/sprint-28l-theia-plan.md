# Sprint 28l — plan: jawata-ide, Theia customised, jawata as its extensions

Written 2026-12-24 by the spec editor. Spec: `sprint-28l-theia.md` (GATE 1 signed; RD30, RD31 folded). Design: `ARCHITECTURE-28l.md` (architect, 2026-12-24; its Q1 answered by him, Q2 by main); this plan follows its migration steps M0 to M12 and M7a. Raw: `sprint-28l-theia-raw.md`. Ledger: `findings-28l.tsv`. **GATE 2 not given.** Round 1 of the plan audit (`28l-plan-audit.md`) refused this plan; its seven blocking cures (B1 to B7) and its non-blocking cures (N1 to N5) are folded below, each marked with its finding id.

Every stage's evidence climbs the ladder **single test · its class · its package or shard · the whole suite**, a rung only after the one below is green; a red test is fixed alone and run alone. The full suites run at checkpoints and at releases only. **The test manager decides which tests each step runs, how many planted breaks, and what reach is left to the checkpoint suites**; the "Step tests" and "Exit" lines below are the minimum the design and the spec demand, and no pm, chief engineer or main picks tests from them. Java steps (S6, and S11's engine part) use jawata's own tools, not grep. Every scratch copy, worktree, downloaded file and script is under `/tmp` (a downloaded file in its own new empty folder). A plan has no risk section: where the spec's risks bite, the plan stops and asks (listed in section 3).

## 1. Management summary

**Task, his words (2026-12-23):** *"28l is about the customization of Theia and jawata is integrated."* The sprint builds **jawata-ide**: Eclipse Theia, customised in a new repository `jawata-ide` (EPL 2.0), with jawata reaching it as two finished VS Code extensions, `jawata-chat` and `jawata-java` (AGPL 3.0), pinned by hash. The sprint **ends shipped**: jawata-ide published on jawata.org with the plugin built in (Release B), then the dogfood-and-patch stage, then the implementation audit.

**Repositories.** `jawata-ide` (new, EPL 2.0). `jawata-chat`, `jawata-studio`, `jawata-mcp` (AGPL 3.0). `jawata-eclipse` is only a consumer: its tests run against the moved port (S2, S3) and its pin is not moved unless a gate demands it; it ships nothing here.

**Critical path.** S0 (measure Theia) → C1 → S2 (port moved) → S3 (the 57 calls on one port) → S4 (manager methods without Tauri types) → S5 (the door) → S7 (screens into jawata-chat, extension-host adapter) → S7a (React copy of the four duplicates) → S8 (setting) → C4 → **Release A** → S10 (Java) → S10p (screens and carried pages in jawata-ide) → C5 → S11 (wizard) → S11b (the studio manager on a jawata-ide machine) → S12 (welcome) → S13 (delivery) → **Release A2** (B1) → C6 → lawyer → **Release B** → dogfood-and-patch → implementation audit.
**Beside it:** S1 and S6 (S6 after S3's count) feed S7; S9a to S9d (jawata-ide skeleton, look, theme) run beside S2 to S8 once C1 is reported (departure P16, audit N1); S9b to S9d wait for his word on C1's gaps (R2: "decide the patches right after D12, before any branding").

**Pins while packages still change (audit B1).** After Release A the plan still changes `jawata-chat`, `jawata-java` and `jawata-mcp` in S10b, S11, S11b, S12, S12b and S13. Until Release A2, jawata-ide's tests in those stages pin a local build of the two VSIX (its hash recorded in /tmp, not committed); the hash check of S9a is proved by its planted tests only until then (audit N1). Release A2 publishes the final packages, and jawata-ide's hash file is set to the published hashes before C6.

**Releases.** **Release A** ships `jawata-mcp`, `jawata-studio` and `jawata-chat` (its two VSIX packages). **Release A2** (audit B1) ships `jawata-chat` (both VSIX) and `jawata-mcp` again, and `jawata-studio` only if S11b changed it: the packages that carry the wizard, the Maven views, the tour and the comment marks. **Release B** ships `jawata-ide` and the jawata.org download page and version file (the site is the GitHub Pages of `jawata-mcp`, read in `sprint-28h-jawata-is-the-agent-plan.md` line 355; a site-only change there, no engine change). Each release is on his word.

**Checkpoints.** C1 after S0 and S0b (Theia table). C2 after S3 (one port). C3 after S6 (both transports, engine answers). C4 after S8 (screens in VS Code), before Release A. C5 after S10p (Java and screens in jawata-ide). C6 after Release A2 (all smokes), before Release B. C7 at the implementation audit.
**Every checkpoint, C1 to C7, carries the checkpoint audit** (main, 2026-12-24): a fresh-context spec-auditor hired by main reads the stage's exit criteria and evidence against the governing text, beside the architect's watch. Green suites are never the checkpoint. This answers the plan audit's remark (`28l-plan-audit.md`, N3): *"C1 has no reader other than the seat that wrote S0 ...; C2, C3 and C5 have no auditor."* The audit's verdict is written into the checkpoint's evidence file; a REFUSE stops the next stage until its findings are built or answered by him.

### Stages at a glance

| Stage | Design step | Repository | Serves | Gate that can fail |
|---|---|---|---|---|
| S0 | M0 | none changed; /tmp | D12, D2, D7(2), D8, D10b, D13 reads; R2, R4, R10 | no table row for an item |
| S0b | (D14) | jawata-plans | D14 | no written answer |
| S1 | M1 | jawata-chat | D3 | copies of the studio-start module not 1 |
| S2 | M2 | jawata-chat (+ jawata-eclipse run) | D3 | screens port needs react; Eclipse test red |
| S3 | M3 | jawata-chat, jawata-studio | D3 | a call without owner; a stray `@tauri-apps` import |
| S4 | M4 | jawata-studio | D3 | a Tauri type in a manager method; command count not 58 |
| S5 | M5 | jawata-studio | D3 | the two transports answer differently; door open without key |
| S6 | M6 | jawata-mcp | D3, D10d | an engine-owned call answers differently than in Eclipse or in the studio, or not at all (B3) |
| S7 | M7 | jawata-chat, jawata-studio | D3, D10d | a screen answers differently in studio app and VS Code |
| S7a | M7a | jawata-chat | D3 | call sets of a pair unequal before the switch |
| S8 | M8 | jawata-chat | D3, R8 | default shows the view, or true does not |
| REL-A | (added) | jawata-mcp, jawata-studio, jawata-chat | D1 | a release gate red |
| S9a | M9 | jawata-ide | D1, D2, D8 | build passes with a wrong hash, an `@jawata` import or an AGPL dependency (the running-product clauses of D8 are S10p's) |
| S9b | M9 | jawata-ide | D4 a | an activity bar not on top |
| S9c | M9 | jawata-ide | D4 b to d | a default missing; the OS menu on Linux; square or flush panels (B6) |
| S9d | M9 | jawata-ide | D5 | no notice; the theme in the extension list |
| S10 | M10 | jawata-ide, jawata-chat | D7, D10a | redhat.java installs; a second Java server |
| S10b | (added) | jawata-chat (jawata-java), jawata-mcp | D7 | no Maven view; "Create Java Project" creates nothing |
| S10c | (D7 work 1) | jawata-plans | D7, R3 | no request table for the language server, none for the debugger (B7) |
| S10p | (D3, D10 re-measure) | jawata-ide | D3, D8, D10a, c, d | a screen empty where the studio shows content; a Theia AI view or setting in the running product (B4) |
| S11 | M11 | jawata-chat, jawata-ide, jawata-mcp | D6 | the starter runs the engine on a too-old Java; no wizard entry in jawata-ide, or one in VS Code (B5) |
| S11b | (added, audit B2) | jawata-ide, jawata-studio | D3, D15 | on a clean machine a manager-owned call is not answered |
| S12 | M12 | jawata-ide, jawata-chat, jawata-java | D13 | no walkthrough on first start |
| S12b | (D10b) | jawata-chat | D10b | the fixture shows other callouts than VS Code |
| S13 | (added) | jawata-ide, jawata-mcp (site) | D9 | no update offer; a file without licence and source link |
| REL-A2 | (added, audit B1) | jawata-chat, jawata-mcp (jawata-studio if changed) | D1, D6, D7, D10b, D13 | a release gate red; jawata-ide's hash differs from a published package |
| REL-B | (D15) | jawata-ide, jawata.org | D15, R1 | no lawyer confirmation; a clean-machine install fails |
| DOG | (D15) | any | D15 | an open finding at its end |
| AUD | (D15) | none | D1 to D15 | the audit refuses a body clause |
| CLOSE | | jawata-plans | all | a deliverable without evidence |

## 2. Where this plan departs from the spec or the design

Each quotes the sentence and gives the reason. Nothing is dropped.

| # | Sentence | What the plan does, and why |
|---|---|---|
| P1 | Spec D2: *"in jawata-ide the extension list holds our one VSCode extension"*; D1: *"the jawata plugin"* | Two extensions, each pinned (design §2, read in both manifests). The measures read "the extension list holds `jawata-chat` and `jawata-java` and no Theia-only jawata plugin". |
| P2 | Spec D3: *"The four places that use the studio window directly"* | Seven files, not four (design §2, read; ledger row 28l-arch-2). S3 counts seven. |
| P3 | Spec D3 work (2): *"the three screens that exist twice (Seats, Memory, Reporting ...)"* | Four, Workflow too. The architect's choice (the React copy, after a parity check, design §4.2) is carried out in S7a. |
| P4 | Spec D3: *"that file becomes a port with one adapter per host"* | `tauri.ts` becomes the Tauri adapter of the `ScreensPort` that already exists (ledger row 28l-arch-3), not a second port. |
| P5 | Spec D3: *"The Svelte screens get only the port, no new features"* | Kept for the Svelte copies. The React copy of Seats gets the three calls it lacks (`brainConnect`, `seatConfigApply`, `seatConfigSave`) in S7a, as the design orders. |
| P6 | Spec D10d: *"Delivers: a route from jawata-ide to the engine's seat door"* | The design finds no new route is needed: the extensions reach the engine at the address and key `studio-start` hands over (design §7 D10d). The plan builds none and measures the Seats screen (S6, S7, S10p). |
| P7 | Spec D12: *"then Sprint 32's spike on top of it: the minimal white-label product ... with the real assembly cost measured"* | S0 delivers the table before any branding (spec D12's own measure). The spike's cost is read out at C5, from the real build S9a to S10p with one ACP agent hosted and Agent Control visible. The design has no step for it; placing it before branding would contradict "before any branding". |
| P8 | Spec D7: *"project and Maven views, a project-creation flow"* | The design has no migration step for it (it finds none in `jawata-java`'s manifest, §6). S10b is added. |
| P9 | Spec D9 (delivery) | The design has no step for it. S13 is added; S11 adds the minimum Java version to the engine's published version file (design §4.4). |
| P10 | (no spec sentence) | **Release A** is added: spec D1's measure compares the pin with *"the published one"*, so the packages must be published before Release B. **Release A2** is added (audit B1): packages change after Release A (wizard, Maven views, tour, comment marks), so jawata-ide's final pin needs a second publication. **S11b** is added (audit B2): spec D3 says the studio *"runs in jawata-ide without a window and keeps its tray (RD31)"*, and no stage installed it. |
| P11 | Design M7 gate (VS Code only) | The spec's D3 measure is in jawata-ide: S10p repeats it there. |
| P12 | Design §4.1 puts the pinned reference at M7 | The studio's Svelte screens import the port at S3, three steps earlier, so the pin (the mechanism `jawata-eclipse` uses for `chat.ref`) is introduced at S3. |
| P13 | Spec D5: *"may be bundled under its own name"* (JetBrains Mono) | Permission, not requirement: not built. If main wants it, one added step in S9d. |
| P14 | Spec R9 (a browser-possible build) | No stage builds browser support; S0 reads Theia's constraints, and C1 asks him (section 3). |
| P15 | Spec D14 and the design (Che *not read*) | S0b assigns the read to the architect. |
| P16 (audit N1) | Design: ordered steps M0 to M12 | S9a to S9d run beside S2 to S8, not after them: jawata-ide is a new repository that none of the code steps S1 to S8 touches. Its hash pins are provisional until Release A2 (the hash check is proved by planted tests only until then); the product name is settled by RD6, so S9a does not wait for his word on C1; S9b to S9d (branding) do. |
| P17 (audit B5) | Spec D6 and RD8: *"not offered in VSCode"* | The design has no mechanism. The plan uses the design's own §4.3 mechanism: the wizard's menu entry is shown only `when: config.jawataChat.wizard`, a setting default `false` in VS Code and set `true` by jawata-ide's product defaults (S9c); no code asks which editor it runs in. **Confirmed by main 2026-12-24, from RD8** (*"No full integration into VSCode"*). |
| P18 (audit B1) | Spec D1 measure: *"the build fails when the plugin package's fingerprint differs from the published one"* | Until Release A2 the pin is a local build (P16); the published-hash check is measured at A2 and again at REL-B. |

## 3. Traces and stops

**Deliverables to stages.** D1: S9a, S10, and REL-A2 for the published hashes it pins. D2: verdict final at C1; checked in S9a (extension list). D3: S3 to S8, repeated in jawata-ide at S10p; the manager's installation on a jawata-ide machine in S11b. D4: S9b (a), S9c (b, c, d). D5: S9d. D6: S11. D7: S10, S10b, S10c (and S0 item 6). D8: S9a (S0 item 7 first) and, in the running product, S10p. D9: S13. D10a: S10 and S10p. D10b: S0 (check), S12b. D10c: S10p. D10d: S6, S7, S10p. D11: its Sprint 32 pointers are already in place (audit round 1); its three answers are D8, D3 and S0. D12: S0, and C5 for the spike. D13: S0 (read), S12. D14: S0b. D15: S11b, REL-B, DOG, AUD.

**Spec risks to stages; where the plan stops and asks.**

| Risk | Stage that carries it | Stop |
|---|---|---|
| R1 licence reading | S9a done → lawyer asked (his step); REL-B | no Release B without the lawyer's written confirmation. Asked when D1 is built unless he says later; if the lawyer finds the split does not hold: stop, his decision. |
| R2 extension in Theia | S0, C1 | any gap that needs jawata's own logic and Theia-only API: stop, his decision (reopens D2). |
| R3 engine faces vs Red Hat | S10c, C5 | gaps found: stop, his decision (accept, close before release, or allow a second server). |
| R4 `redhat.java` by hand | S0 item 6, S10 | no install point found: S10 builds the small EPL block extension of design §6; the rival notice stays. |
| R5 top bars are our code | S9a (Theia version pinned), S9b | the update rehearsal is part of every later Theia bump; none is inside this sprint. |
| R6 macOS menu | S9c, C6 | his look on macOS; if the system menu stays, stop: his decision (accept or own code). |
| R7 other sprints | C1, C4, C6 | at each: state of 28i (page, comment marks, profiler), 28k seat door, 35a, 35c read; a missing piece: stop, "carry what exists" or pull it in is his word. |
| R8 screens in VS Code | S8 | default `false` as decided (RD31); the flip is 28m's. |
| R9 browser-possible build | C1 | no stage builds it; he is asked whether desktop only. |
| R10 intro page and tours | S0, S12 | if Theia cannot carry jawata's content: stop, his choice (plain page, own tour, other). |

**Other stops.** Any need for a new published tool (S6, S11); a Java language server other than the engine; a change inside Theia's own packages (design: compose, never edit; if ever needed it stays EPL in jawata-ide); a failed exit criterion that a deviation would "fix". Deviation means stop and ask main.

## 3a. The cut of the resume run, 2026-12-24 (pm, rule 19; main's order of the same day: S0 first, S1 to S8 in order, S9a to S9d beside)

One chief engineer per repository; the chief engineers of different repositories run at once, each held back only by the DEPENDS ON lines of section 4. Evidence files are `sprint-28/mcp/28l-evidence/<stage>-evidence.md`.

| Lead | Repository | Steps in order | Evidence file of each step |
|---|---|---|---|
| architect (S0, S0b) | none changed (/tmp/28l-m0), jawata-plans | S0; S0b | S0-evidence.md (table in S0-theia-table.md); S0b-che-evidence.md |
| chief engineer chat | jawata-chat | S1; S2; S3 chat part (port grown); S7 chat part; S7a; S8 | S1-evidence.md; S2-evidence.md; S3-evidence.md (chat part); S7-evidence.md (chat part); S7a-evidence.md; S8-evidence.md |
| chief engineer studio | jawata-studio | S3 studio part (after chat's S3 part); S4; S5; S7 studio part (after S1, S3, S5, S6) | S3-evidence.md (studio part); S4-evidence.md; S5-evidence.md; S7-evidence.md (studio part) |
| chief engineer mcp | jawata-mcp | S6 (after S3's count) | S6-evidence.md |
| chief engineer ide | jawata-ide (a /tmp worktree with its own git until main creates the GitHub repository) | S9a; S9b (after his word on C1); S9c; S9d | S9a-evidence.md; S9b-evidence.md; S9c-evidence.md; S9d-evidence.md |

Checkpoints C1 to C4 are run by the test manager (whole suites) and audited by main's hires; the pm writes the checkpoint evidence files C1 to C4 from their results.

## 4. Stages

Evidence of every stage is a file `sprint-28/mcp/28l-evidence/<stage>-evidence.md` ending in a line `RESULT <stage> closed` or `RESULT <stage> open: <what>`. The pm commits per repository, by named files. Ledger rows (`findings-28l.tsv`) are closed with the test that proved them.

### S0 — Measure Theia (design M0; D12) — before any branding, no code of ours

REPO none changed. WORKTREE `/tmp/28l-m0/`: stock Theia (the pinned version the table names) and `jawata-chat`'s two packages built into `.vsix` from local heads (`88a7a47`), each in its own folder. DEPENDS ON nothing. Seat: architect with a developer.

**Contract.** One written table, `S0-theia-table.md`, one row per item, each row names the Theia file read or the run seen:
1. Theia's version and the "VS Code API Version" it reports (his screenshot: 1.108.0), against the extensions' `engines.vscode ^1.101.0`.
2. One row per contribution point and API family of both manifests: view containers in the activity bar, `secondarySidebar` and `panel`; the five webview views and the explorer webview "Jawata Project Manager"; `debuggers`, `breakpoints`, `viewsWelcome`, the tree view; the language client over stdio; the Testing API; commands, menus, keybindings, configuration. Each is *works / degraded (how) / missing*. Files read: `packages/plugin-ext/src/main/browser/view/plugin-view-registry.ts` for the secondary sidebar.
3. The language client starts the launcher with `--lsp`; one Java file shows hover, definition, semantic colours and a code action from the engine.
4. The debugger starts through the `debuggers` contribution.
5. One studio screen through a throwaway extension-host adapter (in /tmp, never committed) shows the same answer as the studio app on the same workspace.
6. `redhat.java`: offered in the gallery? installable? does it start next to ours? Where Theia lets the product refuse an install: `packages/vsx-registry/src/browser/vsx-extensions-model.ts` and `packages/plugin-ext/src/main/node/plugin-deployer-impl.ts` read. The extension itself is downloaded into its own empty folder under /tmp.
7. Theia's own AI packages: do they still appear when `@theia/ai-*` is left out (D8)?
8. Added for the spec's reads: whether Theia runs the Markdown preview contribution and the comments API (`packages/plugin-ext/src/main/browser/comments/comments-main.ts`) (D10b); what Theia's intro page (`packages/getting-started/src/browser/getting-started-widget.tsx`) and tours contain, and whether `walkthroughs` run (`packages/plugin-ext/src/hosted/node/scanners/scanner-theia.ts`) (D13, R10); the extension points for both activity bars, left and right (D4 a); whether the custom title bar setting is offered on macOS (R6).
9. State read of 28i (project page, comment marks, profiler), 28k's seat door, 35a, 35c (R7).

**Exit.** The table has a row for every item above, none empty; each point the design marked *not read* names its file. A gap is a ledger row (`28l-m0-<n>`, home = the stage that closes it), not a plan change. D2's verdict is written as final or as reopened. Without a run, the table does not exist: a no-op fails.

### S0b — Eclipse Che, one read (D14)

REPO jawata-plans. Seat: architect. DEPENDS ON nothing. **Contract.** One read of what Eclipse Che offers (its public documentation, downloaded into a new empty folder under /tmp), written as `S0b-che-evidence.md`: *"a model for X"* in jawata-ide's workspace handling, or *"nothing"*. Hosted workspaces stay Sprint 33's. **Exit.** The file exists, names its sources and one of the two answers; where it names a model, S11's workspace step takes it.

### C1 — checkpoint after S0 and S0b

The pm reports to main: the table, D2's verdict, the gaps, R2, R4, R9 and R10, the state of other sprints (R7). **His word is needed before S9b, S9c and S9d** (branding). S1 to S8 and S9a may start once the table exists. The architect's watch at this checkpoint is a seat other than the one that wrote S0, and it reads the table row by row (audit N3). **Checkpoint audit:** a fresh-context spec-auditor, hired by main, checks the table against S0's exit (a row for every item, none empty, each *not read* point naming its file) and D2's verdict.

### S1 — One studio-start module (design M1) — closes row 28l-arch-1

REPO jawata-chat. WORKTREE `/tmp/28l-chat-s1/`. DEPENDS ON C1 reported. RESOURCE cpu, local.

**Contract.** `packages/vscode/src/studio.ts` moves to a new `packages/studio-start`; `plansFolder` and the setting name become parameters; `packages/vscode-java/src/studio.ts` is deleted; both extensions import and bundle the one module. **Step tests.** Both extensions' existing studio tests green against the one module; one unit suite (formerly two) with a case for `plansFolder` given and for it absent (the drift). **Exit.** A search of both packages finds one definition of the studio-start module; restoring the second copy makes that count 2 and the test fail.

### S2 — Move the port into its own package (design M2)

REPO jawata-chat; consumer run in jawata-eclipse (`/tmp/28l-eclipse-s2/`, `chat.ref` pointed at the S2 commit locally, not committed). DEPENDS ON C1.

**Contract.** `packages/screens/src/port.ts` moves to a new framework-free `@jawata/screens-port` (types, `PORT_CALLS`, `PORT_EVENTS`); `@jawata/screens` re-exports it. **Step tests.** Screens tests green; `PORT_CALLS` still compile-checked; Eclipse's `ScreenCallsTest` green. **Exit.** `@jawata/screens-port`'s package manifest lists neither `react` nor `react-dom`; removing a `PORT_CALLS` row fails the build.

### S3 — Put the 57 calls on the one port (design M3) — closes rows 28l-arch-2, 28l-arch-3

REPOS jawata-chat (port grown), jawata-studio (adapter and screens). WORKTREES `/tmp/28l-chat-s3/`, `/tmp/28l-studio-s3/`. DEPENDS ON S2.

**Contract.**
0. **Read first (spec D3 work 1, lesson of 28k C25l):** each of the 16 screens' source is read before its calls move; a table in the evidence: screen → calls → owner, marking any list computed in the studio instead of the engine.
1. The pinned-reference mechanism (P12): `jawata-studio` takes `@jawata/screens-port` from a pinned `jawata-chat` commit, the way `jawata-eclipse` takes `chat.ref`.
2. All 57 `tauri.ts` calls are named on `ScreensPort`, each with `kind` (at-once or promise) and `owner` (engine, manager or host) in `PORT_CALLS`; the count per owner is written into the evidence, and the engine-owned calls are split in two counts: those Eclipse's `ScreenCalls` answers today and those it does not (audit B3; first counted here, the raw says it was never counted). The second count is what S6 builds.
3. `PORT_EVENTS` names the four events (`jawata://settings-changed`, `editor-prompts-changed`, `quit-requested`, `brain-login-failed`) with the owner that fires each.
4. `tauri.ts` becomes `TauriAdapter implements ScreensPort`; the Svelte screens import the port; the seven direct Tauri imports (`listen` in `App.svelte`, `stores/app.ts`, `EditorUpdatePrompt.svelte`; `getVersion` in `appVersion.ts`; the dialog plug-in in `ProjectForm.svelte`, `RuntimeSettings.svelte`, `MemoryView.svelte`) go through the adapter (dialogs to the existing `openDialog` and `saveDialog`).
5. For each added call, each host's adapter answers it or declares it unsupported; Eclipse's refusal of an unnamed call is unchanged.

**Step tests.** The studio's own suite and its screen smoke unchanged; a node test that every port call is at-once or promise and has an owner; a test that each added call is answered or declared unsupported per host; a search that no `.svelte` or screen `.ts` file other than the adapter imports `@tauri-apps`. **Exit.** All of those green; seven direct imports counted and gone; the 57 calls each have an owner. Rows 28l-arch-2 (counts seven and four) and 28l-arch-3 are closed with those tests.

### C2 — checkpoint after S3

Whole suites of jawata-chat and jawata-studio once, by the test manager; architect watch: one port, no second. **Checkpoint audit** (plan audit: *"C2 ... [has] no auditor"*): a fresh-context spec-auditor, hired by main, checks S3's exit: every one of the 57 calls has an owner, the seven direct imports are gone, the two counts of engine-owned calls are in the evidence, rows 28l-arch-2 and 28l-arch-3 are closed with their tests.

### S4 — Manager methods without Tauri types (design M4)

REPO jawata-studio. WORKTREE `/tmp/28l-studio-s4/`. DEPENDS ON S3.

**Contract.** Each of the 58 `#[tauri::command]` bodies (56 in `commands.rs`, one in `lib.rs`, one in `startup_problem.rs`) becomes a method on the manager object with no `State` or `AppHandle` in its signature; each command is a one-line delegation. Commits by command group; each keeps the count and the tests green. **Step tests.** Rust tests green; new plain Rust tests of the manager's methods without Tauri. **Exit.** A search of the manager's method signatures finds no `State<` and no `AppHandle`; the command count is 58.

### S5 — The door: one table, two transports (design M5)

REPO jawata-studio. WORKTREE `/tmp/28l-studio-s5/`. DEPENDS ON S4.

**Contract.** One table from call name to manager method, served by Tauri's `invoke` and by the door: a listener on 127.0.0.1 only, with a key written into the existing handoff folder that `studio-start` already reads. Events go out on one stream; `quit-requested` is not on it (it is the tray's). **Step tests.** A contract test calls each manager-owned call through both transports and compares the answers; the door refuses a call without the key and refuses a non-loopback address. **Exit.** Both transports answer equal for every manager-owned call; with the key removed, every call is refused.

### S6 — The engine answers the screen calls over its service (design M6) — Java

REPO jawata-mcp. WORKTREE `/tmp/28l-mcp-s6/`. DEPENDS ON S3 (the count). RESOURCE cpu, artifact.

**Contract.** First a read, through jawata's tools: whether the engine's service carries the screen calls today (the design marks it *not read*), written in the evidence. Then (audit B3) **every** `owner: engine` call is answered by the engine's service, in two groups counted in S3's evidence: (1) the calls Eclipse's `ScreenCalls` answers in process: one engine implementation, two transports; (2) the calls Eclipse does not answer (at least 40 of the 57 are new to the port, which has 17 members today, read in `port.ts`): the engine's answer is built here, with the studio's own command body at its present head as the baseline. If a call needs a new published tool: stop and ask. **Step tests.** Group 1: per call, the same answer in Eclipse and through the service on the same workspace (a comparison test; `ScreenCallsTest` unchanged). Group 2: per call, the engine's answer equals the studio's own answer on the same workspace (a comparison test against the studio's command body); the engine tests of the touched classes. **Exit.** Every `owner: engine` call has a passing comparison, against Eclipse or against the studio; the number built in group 2 is in the evidence next to the S3 count and the two agree; removing one answer fails its test.

### C3 — checkpoint after S6

Whole suites of jawata-mcp, jawata-studio, jawata-chat once; S5's both-transports test and S6's comparisons green; architect watch: the engine knows no screen and no host; the manager knows the engine only as a process and an address. **Checkpoint audit** (plan audit: *"C3 ... [has] no auditor"*): a fresh-context spec-auditor, hired by main, checks S5's and S6's exits: the two transports answer equal, the door refuses without the key, every `owner: engine` call has a passing comparison and the group 2 count in the evidence agrees with S3's.

### S7 — Screens into jawata-chat, extension-host adapter (design M7)

REPOS jawata-chat, jawata-studio. WORKTREES `/tmp/28l-chat-s7/`, `/tmp/28l-studio-s7/`. DEPENDS ON S1, S3, S5, S6.

**Contract.** The Svelte sources move from `jawata-studio/src` into `jawata-chat` as `packages/studio-screens`; the studio app consumes the built package by its pinned reference and loses the sources. In `jawata-chat`: the extension-host adapter of `ScreensPort` (webview, extension host, then engine, door or host APIs; `quit-requested` left out, not stubbed) and a screens view. **Step tests.** The extension-host adapter has one suite run in VS Code now and in jawata-ide at S10p; per call the adapter routes to its owner and holds no logic of its own. **Exit.** Each of the 16 screens shows the same answers in the studio app and in VS Code on the same workspace; moving the studio's pin back restores the old state.

### S7a — The four duplicated screens: parity, then switch (design M7a)

REPO jawata-chat. WORKTREE `/tmp/28l-chat-s7a/`. DEPENDS ON S7. Closes the Workflow part of row 28l-arch-2.

**Contract.** For Seats, Memory, Reporting and Workflow: diff the Svelte and the React copy by the calls each makes; every missing feature is added to the React copy, never the Svelte one (for Seats: `brainConnect`, `seatConfigApply`, `seatConfigSave`, each with an owner read from `seat_settings.rs`); then the extension's view mounts the React copy. The studio app keeps its Svelte copies until 28m. **Exit.** Per pair, the call sets are equal before the switch; a call the Svelte copy makes and the React copy does not fails the test.

### S8 — The switch (design M8; R8)

REPO jawata-chat. DEPENDS ON S7a. **Contract.** `jawataChat.screens` (boolean, default `false`); the screens view shows only `when: config.jawataChat.screens`, the mechanism the chat placement already uses; no code asks which editor it is in. **Exit.** VS Code with the default shows no screens view; with `true` it shows them.

### C4 — checkpoint after S8, before Release A

Whole suites of jawata-chat, jawata-studio, jawata-mcp, and `jawata-eclipse`'s `ScreenCallsTest` and screens tests once, by the test manager; smoke 3 (a screen's answer the same in the studio app and in VS Code); architect watch ("must not exist": an `@jawata/*` import in jawata-ide, a Theia-only API call in an extension, a branch on `vscode.env.appName`, and anything registered in a Theia or AI registry, RD1: audit N5); **checkpoint audit:** a fresh-context spec-auditor, hired by main, reads the exit criteria of S1 to S8 against the evidence. State of other sprints read again (R7).

### REL-A — Release A (his word)

Ships **jawata-mcp** (engine), **jawata-studio**, **jawata-chat** (both VSIX: `jawata-chat` and `jawata-java`). Not shipped: jawata-eclipse. Each repository's release gate once on its release commit by a tester in the background. **Exit.** Tags exist; the two VSIX are published with their sha-256; those hashes are what S9a pins.

### S9a — jawata-ide: skeleton, composition, pins, guards (design M9; D1, D2, D8)

REPO **jawata-ide** (new, EPL 2.0; the empty repository with its licence file is created by main, his word, outward-facing). WORKTREE `/tmp/28l-ide-s9a/`. DEPENDS ON S0 (not C1's word). Its hash file holds a local build's hashes first (P16); it is re-pinned to Release A's hashes when REL-A is done, and to Release A2's hashes (the final ones, audit B1) before C6.

**Contract.** Theia composed from the packages kept (core, monaco, editor, plugin-ext, plugin-ext-vscode, terminal, debug, navigator, vsx-registry, and the others S0 shows needed), `@theia/ai-*` left out; Theia's version pinned (R5); Theia's notices kept; the product named jawata-ide. A hash file for both VSIX (sha-256); the build resolves them as inputs and fails when a hash differs from the published one. The install block list is generated at build from the pinned `jawata-java` manifest's `jawataJava.rivalExtensions` default (data, not code, one copy). A licence check: the resolved dependency tree holds no `@jawata/*` and no AGPL licence. **Step tests.** Planted: a wrong hash; a `@jawata/*` dependency; an AGPL dependency; each makes the build fail. **Exit.** In the built app the extension list shows `jawata-chat` and `jawata-java` as built in and no Theia-only jawata plugin (P1); no `@theia/ai-*` in the tree (a guard only; the running-product clauses of D8 are S10p's, audit B4); About shows the name jawata-ide with Theia's notices; a search of jawata-ide's sources finds no import from the plugin and no jawata source folder.

**His step (R1):** the lawyer is asked to read the licence seam now (spec's recommended mitigation), unless he says later; the answer must be in hand before REL-B.

### S9b — Both activity bars on top (design M9; D4 a; RD30)

REPO jawata-ide. DEPENDS ON S9a and his word on C1. **Contract.** Our own Theia extension in jawata-ide (EPL 2.0, apart from the jawata integration) puts the vertical activity bar on top of the left side bar and the right activity bar on top of the right side bar, through the extension points S0 found, with no edit inside Theia's packages. **Step tests.** A UI test in the built app, red on stock Theia's layout. **Exit.** On first start (Linux) the icons of the left and of the right side bar each sit in a row on top of their side bar.

### S9c — Panels, branding, product defaults (design M9; D4 b, c, d)

REPO jawata-ide. DEPENDS ON S9b. **Contract.** Rounded and inset panels (own styles); the branding (name, icons, the jawata mark, About, the welcome page's frame); product defaults `window.titleBarStyle: custom`, `workbench.tab.maximize: true`, `jawataChat.screens: true`, `jawataChat.wizard: true` (S11, P17); the Command Center dropped. **Step tests.** The default values are read back from the built product's settings; a UI test reads the computed corner radius and the inset (margin) of the editor, side-bar and panel areas, red on stock Theia (audit B6). **Exit.** First start on Linux: **panels have rounded corners and are inset, which the ux seat judges against a named reference, the screenshot of RD14, and the UI test confirms (audit B6)**; the menu is the application's own; a double-click on a tab maximizes it and a second restores it; no Command Center; name and mark show on the window, About and the welcome frame. The days from the first S9a commit to the first start of this white-label product with one ACP agent hired from the chat are written into the evidence (audit N2: the spike's cost without Java, wizard or screens). macOS: his look at C6 (R6).

### S9d — The theme jawata-ultra (design M9; D5)

REPO jawata-ide. DEPENDS ON S9a. **Contract.** First a read: whether the theme (Open VSX `mobalic/jetbrains-new-dark`, version 0.0.1, downloaded into its own empty folder under /tmp) copied a file from JetBrains' IntelliJ Community sources or only colour values, written as `S9d-intellij-read.md`; a copied file carries its Apache notice too. Then the copy renamed jawata-ultra, built in as the default, not a plugin, version 0.0.1 pinned; a licence file beside it and one line in the third-party notices (author "Arby", MIT text); nothing on screen. **Exit.** First start: dark, the theme picker shows jawata-ultra selected; the extension list shows no theme extension; the notices page carries the author line and the MIT text; the read file exists.

### S10 — Java in jawata-ide (design M10; D7, D10a; R4)

REPOS jawata-ide (pins, block list active), jawata-chat if the S0 gap needs it. DEPENDS ON REL-A, S9a. **Contract.** `jawata-java` pinned and loaded; the generated block list active; the rival notice unchanged as the second line for a side-loaded VSIX. If S0 found no point where Theia refuses an install, the block is jawata-ide's own small EPL extension at the install command (design §6). **Step tests.** Installing `redhat.java` through the gallery and through the install command is refused; with its entry removed from the list the test fails. **Exit.** Opening a Java folder shows the Java Projects view; exactly one Java language server process per workspace, the engine's, and no jdtls (Red Hat's server); `redhat.java` refused at install. Project Control (the explorer webview "Jawata Project Manager") shows the same sprints, bars and marks in jawata-ide and in VS Code on one workspace, and a mark set in one shows in the other (D10a; audit N4), where 28i has landed it.

### S10b — Maven views and project creation (added; D7)

REPOS jawata-chat (package `vscode-java`), jawata-mcp if the engine lacks the answer. WORKTREES `/tmp/28l-chat-s10b/`, `/tmp/28l-mcp-s10b/`. DEPENDS ON S10. **Contract.** First a read, through jawata's tools: what the engine already answers about Maven and project creation (the design found no Maven panel or creation flow in the `jawata-java` manifest). Then build in `jawata-java`: the Maven view, the "Create Java Project" flow, and the welcome content for Java (as walkthrough steps, S12). A needed engine answer is built in jawata-mcp; a new published tool: stop and ask. **Exit.** In jawata-ide with no Red Hat extension, a Java Maven folder opens with a project view and a Maven view; "Create Java Project" creates a project that then loads; the welcome page offers both. With the extension code removed, none of it shows.

### S10c — Completeness against Red Hat (D7 work 1; R3)

REPO jawata-plans. DEPENDS ON S10. **Contract.** A request table: the engine's 27 registrations (`JavaLanguageServer.java` lines 251 to 306, read by the architect) against the requests and commands Red Hat's extension offers, read from its manifest (the VSIX downloaded into an empty folder under /tmp). **A second table (audit B7): the debugger face.** The engine's debugger requests and launch features (`DapFace`, `DapServer` in `org.jawata.mcp.java.dap`, read through jawata's tools) against Red Hat's debug contributions (the `debuggers`, `breakpoints` and launch-configuration attributes of the same manifest). Gaps in either table become ledger rows with a home. **Exit.** Both tables exist, each with a row per Red Hat contribution of its kind; R3's decision, which names both faces, goes to him at C5 covering both.

### S10p — The screens, the chat and the carried pages in jawata-ide (D3, D8, D10a, c, d)

REPO jawata-ide. DEPENDS ON REL-A, S9a, S10. **Contract.** The extension-host adapter's suite is run in jawata-ide (second host). **Exit (spec D8, in the running product, audit B4).** jawata-ide, running, shows no Theia AI chat view (looked for in the view menus and the side bars), no Theia agent settings (a search of its Settings editor for agent and AI settings finds none), and no Theia agent in any menu; the only chat is jawata's, as the extension's own view, and it lists seats and skills as in VS Code. **Exit (spec D3, D10).** All 16 screens open from jawata-ide's window; each shows the same content as the studio app on the same workspace and none shows an error or empty state where the studio shows content; the profiler page names the hottest methods (D10c); the Seats screen lists the seats the engine holds and a seat change the engine refuses shows the engine's reason (D10d, through the address and key `studio-start` hands over).

### C5 — checkpoint after S10p

Whole suites of jawata-ide, jawata-chat, jawata-studio, jawata-mcp once; smokes 2 (a Java folder: one server, colours, debug) and 3 in jawata-ide, and a fourth (audit B4): the chat view in the running jawata-ide lists seats and skills; the spike's cost read out (P7): days from the first S9a commit to S10p, with one ACP agent hired from the chat and Agent Control visible, written down next to S9c's earlier figure (audit N2); his adopt-or-reject word on the spike is asked here, as Sprint 32's ending requires, and a reject stops the sprint and goes to him; S10c's two tables and R3 put to him; architect watch. **Checkpoint audit** (plan audit: *"C5 ... [has] no auditor"*): a fresh-context spec-auditor, hired by main, checks the exits of S9a to S10p, S10c's two tables, and the spike's figures and the adopt-or-reject word against the evidence.

### S11 — The installation wizard, first version (design M11; D6)

REPOS jawata-chat (the wizard, React, in `@jawata/screens`), jawata-ide (the starter), jawata-mcp (the engine's version file gains the minimum Java version, generated from `Bundle-RequiredExecutionEnvironment: JavaSE-21` in `org.jawata.resident/META-INF/MANIFEST.MF`, no second copy). DEPENDS ON S7a, S9a. Worktrees under `/tmp/28l-*-s11/`.

**Contract.**
0. A read: whether 35c has built the wizard's clangd download when S11 starts (the signed `sprint-35a.md`, Deferred): if not, this stage builds it (reading `ClangdInstall` from 35a first, one copy); if so, it records that 35c carries it and builds none.
1. A read: what the manager and the engine offer today for installing and updating agent programs' ACP adapters (the port has `brainsStatus` and `brainProbe`); missing calls are added to the port with an owner.
2. The screen, reachable from the menu ("Agents and languages…"): (a) jawata itself, install and update of the IDE and the engine; (b) Java at the minimum version, checked by the starter, which carries no jawata code and reads the minimum from the engine's published version file; (c) agent programs: found or missing, install or update their adapters, show each login command, run the one-word probe; (d) licensing; (e) two checkbox groups (language verticals with prerequisites, among them clangd 20 or newer for C++; and other languages with only the horizontal part, `architect/ARCHITECTURE-principal-and-verticals.md`); (f) defaults: theme, plans folder, workspace (S0b's answer applied).
3. Not offered in VS Code (P17, audit B5): the menu entry and the screen's view are shown only `when: config.jawataChat.wizard`, a setting default `false`, set `true` by jawata-ide's product defaults (S9c); no code asks which editor it runs in. Not the way Eclipse users get jawata.

**Step tests.** Model tests of the screen; each added port call routed to its owner; the entry is absent with the setting at its default and present with `true`; the starter with a stand-in `java` below the minimum refuses to start the engine and names the minimum; a stand-in adapter installed or updated and then probed; a stand-in version file making the engine update and report the new version. **Exit (spec D6; audit B5).** All of those, and in the built jawata-ide the menu entry "Agents and languages…" opens the wizard with all six parts showing: jawata itself, the Java check, each agent program found or missing with its login command and probe result, licensing, both checkbox groups with prerequisites, and the defaults; the wizard's C++ box shows unmet for a missing or too-old clangd; where this sprint builds the download, ticking C++ installs clangd 20 or newer and the box then shows met; VS Code with default settings shows no wizard entry; the workspace step shows S0b's model where S0b named one (and where it answered "nothing", the evidence says so and the step shows the plain default).

### S11b — The studio manager on a jawata-ide machine (added; audit B2; D3, D15)

REPOS jawata-ide (the starter and the installed setting), jawata-studio (only if its published build needs a change for this; read first). DEPENDS ON S11, S5, REL-A. Read first (audit B2): `packages/vscode/src/studio.ts` starts the studio only from the setting `jawataChat.studio` (command and arguments, also written by the studio's deploy), and with that setting empty answers `no-studio-setting`; the studio starts without a window with `--background` and shows only its tray icon (`lib.rs`, read by the architect).

**Contract.** The starter downloads the studio's published build for the platform from jawata.org, as it does the engine (the starter carries no jawata code or binary of its own, RD9), and writes `jawataChat.studio` (command, arguments with `--background`) into the user's settings; the wizard's step (a) installs and updates it the same way. The tray stays (RD31). **Step tests.** With a stand-in studio build, the starter writes the setting and the extension's studio-start module finds it (not `no-studio-setting`); with the setting removed the answer is `no-studio-setting` again (control). **Exit.** On a clean machine (C6 smoke 1), after the starter has run, jawata-ide shows the tray icon of the studio manager and a screen with a manager-owned call (for example the workspace list) answers in jawata-ide; with the setting deleted that screen shows the refusal and nothing else answers it.

### S12 — The welcome page and the tour (design M12; D13)

REPOS jawata-ide (the frame), jawata-chat and jawata-java (walkthrough steps that call their own commands: open the chat, run the wizard, open a Java project). DEPENDS ON S9c, S10b, S11, S0 item 8. **Contract.** The frame is jawata-ide's; jawata's content is the extensions'. If S0 found that Theia does not run walkthroughs, the frame draws the content through the extensions' command names (names only, nothing copied). The Eclipse plug-in's first-chat question is not touched. **Exit.** First start in jawata-ide opens the welcome page with an intro and a guided tour through the jawata views; the same walkthrough content shows in VS Code.

### S12b — Comment marks in jawata-ide (D10b), conditional on S0

REPO jawata-chat (jawata-ide gets it through the extension). DEPENDS ON S0 item 8 and 28i's VS Code work (R7). **Contract.** If Theia supports both pieces VS Code uses, jawata-ide uses the same extension and this stage only measures. If not, one web reader of the marks (plain CriticMarkup) is built as a React screen on `ScreensPort`, for jawata-ide only. **Exit.** The fixture of 28k D14 shows the same five callouts in jawata-ide and in VS Code, and accepting, rejecting and resolving behave as they do in Eclipse; the S0 check is in writing.

### S13 — Delivery through jawata.org (added; D9)

REPOS jawata-ide (update check), jawata-mcp (the jawata.org pages, served by its GitHub Pages). DEPENDS ON S9a, S11. **Contract.** First a read: the site's folder and the host's limits (is static hosting enough, spec D9 work). Then: the download page for jawata-ide; a version file (version, per-platform files, hashes); the update check in jawata-ide (EPL code reading that file); every downloadable file carries the licence text and a link to its source tag (AGPL 3.0); jawata-ide is not published on Open VSX. **Exit.** The download page offers jawata-ide; publishing a newer version file makes an installed jawata-ide offer the update; each downloadable file shows its licence text and a working source-tag link; a search of Open VSX finds no jawata-ide.

### REL-A2 — Release A2 (his word; audit B1)

Ships **jawata-chat** (both VSIX: `jawata-chat` and `jawata-java`, now carrying the wizard, the Maven views, the walkthrough steps and, where S12b needed it, the comment-mark reader) and **jawata-mcp** (the engine, now carrying S6's answers and the version file with the minimum Java version, and S10b's answers); **jawata-studio** only if S11b changed it. Not shipped: jawata-ide, jawata-eclipse. Each repository's release gate once on its release commit by a tester in the background. DEPENDS ON S10b, S11, S11b, S12, S12b, S13. **Exit.** Tags exist; the two VSIX are published with their sha-256; jawata-ide's hash file is set to those published hashes (one jawata-ide commit), its build passes with them and fails with a planted wrong hash (D1's measure against the published package); the release record names the pinned hashes.

### C6 — checkpoint after REL-A2, before Release B

Whole suites of all repositories once. The six smokes: (1) a clean machine, the starter with Java missing, then present; after it, the studio manager's tray icon and a manager-owned screen call answer (S11b, audit B2), the menu entry "Agents and languages…" opens the wizard with all six parts, the workspace step shows S0b's model where there is one, and VS Code with default settings shows no wizard (audit B5); (2) a Java folder in jawata-ide, one server, colours, debug; (3) a screen's answer the same in the studio app and jawata-ide; (4) welcome page and walkthrough; (5) macOS title bar and menu (his look, R6); (6) `redhat.java` refused at install. The licence check; third-party notices complete; as-built architect run; **checkpoint audit:** a fresh-context spec-auditor, hired by main, against D1 to D14 and the six smokes' evidence; R7 read once more.

### REL-B — Release B (his word; D15)

Ships **jawata-ide** (tag and installers) and the **jawata.org** download page and version file (in jawata-mcp's Pages). Before it: the lawyer's written confirmation of the licence split (R1) and his release word. **Exit.** jawata-ide's release names the sha-256 of the two published VSIX it pins (those of Release A2, audit B1) and its build refuses any other; on a machine with no earlier install, a person downloads jawata-ide from jawata.org, runs the starter, gets jawata-ide with the plugin built in, opens a Java project and sees the screens.

### DOG — Dogfood and patch (after REL-B)

Seat: main with chief engineers per repository. jawata-ide is used for real work; each finding is a ledger row; patches are patch releases of the repository concerned. Ends on his word. **Exit.** No open finding without a home he accepted.

### AUD — Implementation audit (checkpoint C7)

A fresh-context auditor, hired by main, reads the code and the evidence against every measure of D1 to D15; this is C7's checkpoint audit, beside the architect's watch. **Exit.** SIGN, or findings built and re-audited.

### CLOSE — Close-out

Ledger rows closed with their tests; the spec's deliverables marked with actuals; `28l-editor-notes.md` and this plan's departures reconciled; memory written. **Exit.** Every deliverable names the evidence file that proves it.

<!-- board:begin -->
_Drawn by plan_board from the plan ledger; edit outside the markers._
<!-- board:end -->

## RESULT PLAN-28l closed: round-1 cures B1-B7 folded
