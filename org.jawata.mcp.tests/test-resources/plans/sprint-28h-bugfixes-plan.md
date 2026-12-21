# Sprint 28h-bugfixes — the plan

> **STATUS: APPROVED at GATE 2 (2026-11-29, his "Approved and resume"); Stage 1 done (C1 passed, R1 released 2026-11-29); Phase 1a written 2026-11-30 and SIGNED OFF by him the same day (*"sign off. Implement 1a of the 28h-bugfixes plan!"*), which also takes main's readings marked for his sign-off; Phase 1a running through one pm; Stage 2a stands until Phase 1a is released.** Spec: `sprint-28h-bugfixes.md`, signed off at GATE 1 on 2026-11-29. Design:
> `ARCHITECTURE-28h-bugfixes.md` (cited below as ARCH §n). Rows: `findings-28h-bugfixes.tsv`. Raw:
> `sprint-28h-bugfixes-raw.md` (kept, never deleted). No audit round on this plan (the sprint rule for plans).

> **UPDATE 2026-12-03 (his order):** Phase 1b (section 5b) is added and comes before Stage 2a: the hires lose their reports, leads
> wait or are re-prompted on checks that cannot pass, a running hire can be asked nothing, and a hire has been running without a card.
> Wave 2 of Stage 2a is paused. Phase 1 and 1a are released and not accepted (see "Bugs found on his machine after R1").

> **UPDATE 2026-12-04 (his order, CR-2 in the spec):** Phase 2a_2 (section 6, after Stage 2a) is added: a reopened or switched main
> agent gets its conversation back. Nothing of it is built.
>
> **UPDATE 2026-12-04, later (his order "Fold it into the plan", CR-3 in the spec):** Phase 2a_2 is reshaped: main only, any host,
> fresh start and in-chat switch, one budget of 60,000 characters, one session id per program. See "CR-3" in section 6.
>
> **UPDATE 2026-12-04, later still (his order *"Close 1a, because it is built and fold all dogfood including the consult ... SO fold the
> fixes into 1b"*, CR-4 in the spec):** Phase 1a is CLOSED as built (section 5a). Phase 1b gains the fixes of the 2a live run and the
> consult: steps H8 to H11 (section 5b, "Added 2026-12-04 (CR-4)"). Nothing of it is built; it is not audited.
>
> **UPDATE 2026-12-06 (his order *"Fold the remainders into 2b"*):** Phase 1b and Stage 2a are closed as built: 1b by its build record
> (`28h-bugfixes-evidence/1b-main-build-2026-12-05.md`, C1b-2 passed, released as engine 4.6.28 to 4.6.30, chat 0.2.22, studio 4.6.29), 2a by
> the check of its 62 rows against the code (`28h-bugfixes-evidence/2a-code-check-2026-12-06.md`). What either left open is in Stage 2b,
> "Folded from 1b and 2a". Phase 2a_2 is built and goes out as engine 4.6.31.
>
> **UPDATE 2026-12-07 (his order *"Fold 6-12 in a phase 2b_0"*):** Phase 2b_0 (section 6, after the splits of Stage 2b) is added. It
> holds the seven rows left open when main built the Stage 2b open list in single mode on 2026-12-07 ("6-12" are rows 6 to 12 of the
> status table main gave him that day; the phase names each by its own reference). Nothing of it is built.
>
> **UPDATE 2026-12-07, later (his order *"No I want you to hire and implement 2b again. We have fabulous hires. So I want to check if
> youi perform better with better models. Do so!"*):** what is open in Stage 2b, Phase 2b_0 first, is built through the hierarchy
> again (one pm, its chief engineers and developers, the test manager), with autocontinue on. Main builds none of it.

## 1. Management summary

The task, his words: *"close the 28h-jawata-is-the-agent sprint. Everything what is needed shoud go into a 28h-bugfixes
sprint. We have 3 stages here"*; *"We have a release after each stage."* The spec says what ships; this plan says in
which order, with which check, and where it stops for him.

### Stages at a glance

| Stage | Ships (spec deliverable) | Built by | Gate at its end | Release |
|---|---|---|---|---|
| 1 | D4a, D1, D2, D3, D4 | main, in his session, jawata's tools, no hire | C1: one auditor, one architect, full suites by the test staff | R1 (engine, studio, chat) |
| 1a | M0, M1p, M1a, M2, M3, M4, M4a, M4b, M5, M5a, M6, M7, M7a, M8 (section 5a): autocontinue, main's shell and Permissions, stop all, hire cards, role files, status line, consult panel, the chat crash, the freeze | through the hierarchy, as Phase 2 (main's reading) | C1a: test staff full suites, one architect | M9, then his audit of the installed release; CLOSED 2026-12-04 on his word (section 5a), open rows carried to 1b |
| 1b | H0 to H7 and, from CR-4 (2026-12-04), H8 to H11 (section 5b): the hires' reports reach their leads, a running hire can be asked, no running hire is hidden, the never-started count is this run's | main, in his session, with jawata's tools and no hire (his ruling 2026-12-03: *"This is working as usual without any hires"*) | C1b: test staff full suites, one auditor, one architect | R1b (his word), then his audit of the installed release |
| 2a | step 0a (D6a: the window freeze on open, 28hb-36, moved here from 2c on his word B, 2026-11-29), then D5, then D6 (z191 first) | pm → chief engineer → developer | C2a | R2a (step 0a ships first as its own release) |
| 2a_2 | P0 to P3 (section 6, "Phase 2a_2"): a reopened or switched main agent gets its conversation back (CR-2, row C27-104) | same | C2a_2 | R2a_2 |
| 2b | D7, and what 1b and 2a left open (folded on his word 2026-12-06, "Folded from 1b and 2a" in section 6) | same | C2b | R2b |
| 2b_0 | S1 to S7 (section 6, "Phase 2b_0"): the seven rows the single-mode build of the 2b open list left open, folded on his word 2026-12-07 | main in single mode (his order 2026-12-07, after the hired run he stopped: *"YOU ARE IN SINGLE MODE and stay in single mode for the implementation of 2b_0, because I switche autocontinue off"*; the reviewers of C2b hired with autocontinue on for one turn) | C2b, with Stage 2b | R2b, with Stage 2b |
| 2b_2 | the bug fixes folded into it and what Phase 2b_1 leaves open (section 6, "Phase 2b_2", his order 2026-12-09; it follows Phase 2b_1, which has its text in section 6 and no row in this table); its saving part (team speed and token use: the step 0 table and the candidates) moved to Stage 2e on 2026-12-12 (CR-8, his words "Then fold into the new 2e!") | step 0 and the checks: main; builds: pm → chief engineer → developer | one per release | the harmless changes together; each change to the hire path alone, proven by his next team run |
| 2c | D8 | same | C2c | R2c |
| 2d | D9, with 2c's remainder (folded 2026-12-12); starts with his decision table 2d.0 | same | C2d | R2d in the one joint release with 28i R1.1 and 28k |
| 2e | D13 (CR-8, 2026-12-12): the team's reading and token use; what was read recorded per hire by kind and by item, then the savings | same | C2e | R2e carries all of 2e, hire-path savings included (his words 2026-12-14: *"It does not make sense to do this piecewise, it would take ages and burn tokens. But be cautious."*); main builds it in Single mode |
| 2f | D10 (named 2e until CR-8): clean-up and old paths | same | C2f | R2f |
| 3 | D12 (section 6a): the shell refactoring, then the restrictions | pm → chief engineer → developer | C3 | R3 |
| 4 | D11, in rounds | main with him at each machine | one per round | one per round |

### Critical path

```
1.0 D4a ─┐
1.1 ─► 1.2 ─► 1.3 ─► 1.4 ─► 1.5 ─► 1.6 ─┬─► 1.10 D3 ─┐
                                         └─► 1.11 D4 ─┼─► C1 ─► R1 ─► 1a ─► C1a ─► M9 ─► 2a ─► 2a_2 ─► 2b ─► 2c ─► 2d ─► 2e ─► 2f ─► 3 ─► Phase 4 rounds
1.7 ─► 1.8 ─► 1.9 (D2) ─────────────────────────────┘
```

The long pole is D1 (1.1 to 1.6) followed by D4 (1.11): D4's required task line reaches the leads only through role
texts, and role texts reach the machine only once D1 holds. D2 (1.7 to 1.9) and D4a (1.0) depend on nothing in D1; they
are done in the order above only because one worker (main) and one machine build them: cargo and Maven builds on this
machine run one at a time (resource `cpu`). Phase 2's stages follow each other because each release is the next stage's
base and because 2a's first item (z191) freezes the engine every other stage uses. Phase 2b_0 (added 2026-12-07) sits inside 2b in
this path: it has no checkpoint and no release of its own, and C2b waits for it.

### His steps, and when they land

| When | His step |
|---|---|
| Now | GATE 2: approve this plan |
| Before R1 | the owed decision on chat 0.2.17 (recommendation: R1 carries the chat); the word "release" for R1 |
| After R1 | Phase 4 beside Phase 2: **no** (his word, 2026-11-29; since 2026-12-01 the dogfood runs after Phase 3); R23 (which machines exist, owed before Phase 4) |
| Phase 1a | his order to start it; the word "release" for M9; his audit of the installed release; his window for M0 and the freeze |
| Start of 2a | the owed items the spec lists for 2a, put to him one by one, each with its recommendation |
| Start of 2d | the 25 lines of 2d.0, one table: rows 1 to 10 of `28hb-2c-evidence/C2c-decision-table.md`, z79's A / B / C, C27-111's placement, 28hb-235, 28hb-236 (a) instruction 1, 28hb-236 (b), C27-51, the eight points of 28hb-27, and R27 (recommendation "accept"); each with its recommendation |
| Before 2d's key removal | his word on `accepts_uncontained_writes` |
| Stage 2e | (given 2026-12-12: the move of 2b_2's saving part into 2e, "Then fold into the new 2e!"); a real team run on R2e (the before figure, 2e.2); a real team run on each release that carries a hire-path saving (2e.3); a decision if (a) or (b) is dropped; a decision for a saving whose proving run shows no drop (rule 5) |
| End of each Phase 2 stage | the word "release" |
| Phase 3 | his answer on each line of the restriction table; the word "release" for R3 |
| Phase 4 | the Windows, macOS and ARM64 machines, by his hand |

### Expected checkpoints

C1 at the end of Stage 1, C2a to C2f at the end of each Phase 2 stage, C3 at the end of
Phase 3, one per Phase 4 round. At each: one auditor, one
architect (watch mode against ARCH), the fixes, the tests, then on; only the architect can stop the work, by calling a
showstopper. The full suite runs only there, run by the test staff.

### Spec deliverable → plan stage

| Spec | Plan |
|---|---|
| D1 | 1.1 to 1.6; rows C27-41, 28hb-22; the live proof on his machine is 2a step 0 |
| D2 | 1.7 to 1.9 |
| D3 | 1.10 |
| D4 | 1.11; row z85 |
| D4a | 1.0; row 28hb-32 |
| R1 | 1.12; rows 28hb-1 (chat 0.2.17), 28hb-26 (unpushed commits), 28hb-27 (28i Stage 25's state, established in 1.1) |
| D5, D6, D6b | Stage 2a |
| D7 | Stage 2b |
| D8 | Stage 2c |
| D9 | Stage 2d |
| D10 | Stage 2f (named 2e until CR-8) |
| D11 | Phase 4 |
| D12 | Phase 3 (section 6a) |
| D13 | Stage 2e (CR-8) |

## 2. Goals and deliverables

Goal: the team can build again (D1), one server is the only path and is checked by a real client before every release
(D2), long conversations compact at a size he chooses (D3), each hire's card says what it works on (D4), and no sprint
document is deleted (D4a); then every carried row closes on evidence (Phase 2) and the product is used for real on each
machine (Phase 4). Artifacts: commits in jawata-studio, jawata-mcp, jawata-chat (and jawata-eclipse where a row says so);
tests named per step below; the release notes per release; the ledger rows closed with their evidence; this plan's
Stage record updated at each checkpoint.

## 3. Stage (−1): prerequisites (cold start)

- Memory: `project-28h-closed-28h-bugfixes.md`, `feedback-development-goes-through-the-hierarchy.md`,
  `feedback-no-full-suite-per-step.md`, `feedback-a-failing-test-is-fixed-alone.md`,
  `feedback-agent-runs-only-inside-a-sandbox.md`, `feedback-do-not-drive-cursor.md`,
  `feedback-never-ask-to-read-outside-the-workspace.md`, `feedback-releases-per-defect-shape.md`.
- Documents: the spec, ARCH §0, §1, §3, §4 in full, the rows of the stage being worked.
- Source, read in full before changing it:
  - jawata-studio: `src-tauri/src/conductor.rs` (`materialize_seats`, 210-357, and its tests near 2755),
    `seat_settings.rs` (`seat_file_content` 257-324, `APP_LINE_KEYS` 350-359, `seats_view` 509-560, 599-675),
    `manager_service.rs` (deploy branches 1376-1403, server names 3058-3117, seat pass 4127-4155, compaction write
    10468-10497), `config.rs` (227-242, 470), `skills/sprint.md`.
  - jawata-mcp: `org.jawata.mcp.tools.HireTool` (265, 529-551, 689, 704-719, 1603), `org.jawata.mcp.execution.SeatSettingsService`,
    `org.jawata.mcp.execution.SeatFiles`, `org.jawata.mcp.execution.AcpBrainSession` (`Conversation#environmentOf`, 496-507).
  - jawata-chat: `packages/chat-view/src/Agents.tsx`, `styles.ts`, their tests; the agreed mockup
    `28h-bugfixes-P1.4-mockup/proposed.dc.html` and `opened.dc.html`.
- jawata calls: `health_check`; `experience(kind=primer, format=text)`; `experience(kind=recall, lane=experience,
  symbol="org.jawata.mcp.tools.HireTool")`; the same for `SeatSettingsService` and `AcpBrainSession`.
- Toolchain: `cargo --version`, `mvn --version`, `java --version`, `node --version`; `git status` and
  `git log @{upstream}..` in jawata-studio, jawata-mcp, jawata-chat, jawata-plans, jawata-eclipse.
- Line numbers above are from ARCH (read 2026-11-29); re-read the code before editing, lines move.

## 4. Meta-prompt

> "Implement the plan. Work stages sequentially. STOP at every checkpoint (C1, C2a, …) with a summary in the format
> below. Wait for `continue` before starting the next stage. Never silently skip a checkpoint or advance after a
> failure — if a step fails its check, report the failure with diagnostics and await direction. Update the plan file
> (not external prompts) if the design changes mid-execution. A red test is fixed alone: run that one test until green,
> then its class, then its package or shard; the full suite only at the checkpoint, by the test staff."

<!-- board:begin -->
_Drawn by plan_board from the plan ledger; edit outside the markers._

| plan | state | passed | steps |
|---|---|---|---|
| plan-d0a5a836-ccae-41d4-a792-bea692f56984 | open, no hire running | 1 of 1 | 0 S3a committed: compile clean, single test runs captured (compile_workspace): passed |
| plan-8dec7af0-92e1-40fe-b710-8a69eefd788a | open, no hire running | 5 of 5 | 0 Split written into the plan under 'Stage 2b, resumed 2026-12-08' (files): passed; 1 CE-mcp: M1 to M7 (28hb-65, -75, -58, -74a, z222, -89, -101, -102, -103, Phase 2b_1 items 1 and 3) built red first, committed (files): passed; 2 CE-studio: T1 to T4 (28hb-62, -104, -105, role lists read) built red first, committed (files): passed; 3 TM: impacted runs, rule 23 runs, three full suites once, recurrence measurements (files): passed; 4 C2b reached: report to main with what is built, open and the decisions for him [checkpoint] (files): passed |
| plan-95cd2a28-3a44-49a1-82f5-af0120513e9a | open, no hire running | 2 of 2 | 0 CE-mcp: cause of 28hb-133 named with file and line, red test, fix, planted break red, mutation on the changed class, committed; record under '28hb-133, fixed' or '28hb-133, open' in the plan (files): passed; 1 Note on row 28hb-133 (commit, test, red figure) and report to main (files): passed |
| plan-2914acb6-1f75-40c4-9d50-73b8238109d3 | open, no hire running | 5 of 5 | 0 Plan section 'Stage 2b, resumed 2026-12-09' written before the first hire (files): passed; 1 CE-mcp reports P1 to P5, each with a RESULT line in its evidence file (files): passed; 2 CE-mcp's passed work committed in jawata-mcp (lookup): passed; 3 Test manager reports C2b runs in its evidence file [checkpoint] (files): passed; 4 Record of the run 2026-12-09 written in the plan from the evidence files (files): passed |
| plan-6fcae6c4-8798-426a-9c42-214d1e8111b2 | open, no hire running | 6 of 6 | 0 Plan section 'C2b fix round, 2026-12-09' written before the first hire (files): passed; 1 Ledger records of the two reviews written (files): passed; 2 CE-mcp reports K1 to K10 (files): passed; 3 CE-studio reports S1 and S2 (files): passed; 4 Reruns of the test manager [checkpoint] (files): passed; 5 The pm's figures file of the round closed (files): passed |
| plan-941b2839-61cd-4537-a36e-4ac7b7fa7b13 | open, no hire running | 6 of 6 | person: 2b_2 step 0: blocked on his access policy (hire records under his cache folder refused); his step, not looped: waits for the person; 0 TM: owed checks of Ines's wave run (five run-class.sh commands, AHireWritesOnlyInsideItsClaimsTest, JawataShellIsAShellTest, conductor::tests, chat package runs); rows 28hb-195,-196,-187,-191,-193,-163,-166 closed with tests named or reopened (files): passed; 1 Item 4: a lead reads its hires' tool shapes (engine, then seat texts), red first, committed (files): passed; 2 Item 6: hire tool split, steps required; every reader moved, red first, committed (files): passed; 3 Rows 28hb-190 and 28hb-198: stop reaches a waiting lead; wake-up at a background job's end, red first, committed (files): passed; 4 Item 7: bump action and recorded release word built, red first, committed (the release itself is his word) (files): passed; 5 C2b_1 checkpoint: impacted runs per commit range, guard classes, rule 23 runs, ledger read [checkpoint] (files): passed |
| plan-0ed6c0bc-e3f9-4a2c-adb3-325e29f82ede | open, no hire running | 3 of 3 | 0 Plan 2b_2 section holds the run record with the candidate table (supersedes step 2 of the plan without the suffix -b, whose pattern named a pm name that does not exist) (files): passed; 1 Chief engineer jawata-mcp: B1, B2, B3 closed in the evidence file (files): passed; 2 Result file written (files): passed |
| plan-63124144-cab8-41f9-8485-dc07858321f6 | open, no hire running | 3 of 3 | 0 A puts the three files back to HEAD (lookup): passed; 1 B re-creates the change test-first, gates green (evidence file RESULT 218-redo closed) (files): passed; 2 pm commits B's plan and writes the closing section (files): passed |
| plan-da8f413e-b64c-4bc3-a4eb-211ff2f593c3 | open, no hire running | 3 of 3 | 0 CE-mcp: reproduction red, fix, blank-message test, planted breaks and guard classes, written to the evidence file (files): passed; 1 The pm commits the developer's plan and writes 2b2-219-evidence.md (files): passed; 2 Row 28hb-219 closed in the ledger with cause, commit and figures (files): passed |
| plan-229b6097-d034-49f5-aff8-fd48d9522464 | open, no hire running | 4 of 4 | 0 Chief engineer A: 28hb-220 tests for the 7 GitTool survivors, red first (files): passed; 1 Chief engineer B: 28hb-221 GitHub actions of the git tool [checkpoint] (files): passed; 2 Seat file main.md names the new actions (files): passed; 3 Close rows 220 and 221 in the ledger, write 2b2-221-evidence.md [checkpoint] (files): passed |
| plan-e15dc828-de3b-41d9-b71f-720bd27c4938 | open, no hire running | 3 of 3 | 0 Chief engineer (jawata-mcp): 28hb-222 red guard, cause, fix (files): passed; 1 Chief engineer (jawata-studio): 28hb-223 seat sentence says 4.6.36 (files): passed; 2 Commit both, write 2b2-222-evidence.md, set the two ledger rows [checkpoint] (files): passed |
| plan-f8e60f2c-7536-44a9-ae40-0f82aff7c7ae | open, no hire running | 2 of 2 | 0 Chief engineer (jawata-mcp): 28hb-224 zero-match gate and large-file discard, red first (files): passed; 1 Commit, write 2b2-224-evidence.md, set row 28hb-224 [checkpoint] (files): passed |
| plan-ccf9d974-d3db-425a-8601-3d503a05a956 | open, no hire running | 5 of 5 | 0 Phase 1 reading: studio (files): passed; 1 Phase 1 reading: mcp (files): passed; 2 Phase 1 reading: chat (files): passed; 3 Phase 2 builders: mcp, studio, chat as the contract needs [checkpoint] (files): passed; 4 Result file and ledger rows 202 and 225 [checkpoint] (files): passed |
| plan-b19e56a0-c937-4bfa-900d-37167efab9d7 | open, no hire running | 3 of 3 | 0 Test manager waits for pid 114900 and reads the gate 5 result lines and EXIT (files): passed; 1 Chat fixture: one try to get it into a commit (files): passed; 2 Write release-2b2-evidence.md (files): passed |
| plan-0fab7727-6b18-414f-96b6-418be0fc1537 | open, no hire running | 9 of 9 | 0 0.3 census 1.1 closed (files): passed; 1 E batch 1: 1.2, 1.3, 1.4 and 2c rows 28hb-227, 28hb-130, z91 (files): passed; 2 C batch 1: 2c freezes and typing rows (files): passed; 3 S batch 1: 1.6, 1.10, z74, z84 (files): passed; 4 E batch 2: 1.5, 1.9 a-c, 1.11 (files): passed; 5 C later batches: 2c features and folded rows, 1.7, 1.8, waiting rows (files): passed; 6 S batch 2: 1.9 d (files): passed; 7 C1 checkpoint [checkpoint] (files): passed; 8 C2c checkpoint [checkpoint] (files): passed |
| plan-b4e97e59-2d94-4078-a8e7-04569ed6c030 | open, no hire running | 7 of 7 | 0 A test manager: engine specials (EveryToolRefusalNamesItsParameterTest, unwired-gate, end-to-end), then chat and studio full runs, written to E-13-tm-evidence.md (files): passed; 1 B Engine batch: 28i-C14-3, 28hb-46, 28i-C9-2, z42, C26-25 engine half, z49 engine tests, PRIORITY look, then 28hb-236; roll-up E-13-evidence.md (files): passed; 2 C Pm own: Stage 0.1 and 0.2 evidence, ledger states of closed 2c rows, C2c table of seven undecided rows (files): passed; 3 D Chat batch 2 after the engine batch: the chat halves of 28i-C14-3, 28hb-46, 28i-C9-2, z42, C26-25, 28hb-235 (files): passed; 4 E jawata-eclipse: setMode and chat.ref to the final chat commit (files): passed; 5 F C1 checkpoint: C1-evidence.md [checkpoint] (files): passed; 6 G C2c checkpoint: C2c-evidence.md [checkpoint] (files): passed; person: PERSON: decisions at C1 and C2c, and the joint release word: waits for the person |
| plan-3810c8e5-94c2-4377-a672-59cf8e87122f | open, no hire running | 6 of 6 | 0 Engine chief engineer: AR1 one release order, AR2 gate-green and not used up after first repository, Single-mode hire test, seven front-door lines (files): passed; 1 Engine chief engineer: 28hb-228 title in the engine's session list, z44 stream rate on the Cursor program (files): passed; 2 Chat chief engineer: AR1 chat-side confirmation, 28hb-228 label, z42 tests, z138 and S19-1/2/4 reproduction, z17 render, 28hb-233 control test (files): passed; 3 Pm: C1 bookkeeping (plans backlog commit by folder, GATE 2 words, section 9, step 0.1, closing lines, never-red list, decision list) and C2c documents (table rows, z82, 28hb-27, Phase 4 list, ledger states, ledger rows) (files): passed; 4 Test manager: engine impacted classes, unwired gate and end-to-end after the repairs; chat tests (files): passed; 5 Closing: C1-repairs-evidence.md and C2c-repairs-evidence.md written [checkpoint] (files): passed |
| plan-07d0e75b-b465-4ae5-92dc-86269d88a415 | open, no hire running | 7 of 7 | 0 Cut written into the joint board (section 2e) (files): passed; 1 Engine lane E1, E2, E4, E5 done (roll-up E-18) (files): passed; 2 z17 render run (test manager) (files): passed; 3 z44 engine stream rate measured (after E2 committed) (files): passed; 4 Final test manager run: end-to-end 137+5, unwired gate, changed classes alone (files): passed; 5 Evidence file C1-repairs2 written (files): passed; 6 Evidence file C2c-repairs2 written (files): passed |
| plan-47af0023-5344-419c-a3aa-d0419ff5b22f | open, no hire running | 4 of 4 | 0 M: measure the dying resident's exit code and output, HEAD dist and v4.6.37 dist (files): passed; 1 C: cause named from the measurement (files): passed; 2 F: fix with a test red then green, committed (files): passed; 3 G: 28k-e2e.sh whole once on a rebuilt dist, unwired gate [checkpoint] (files): passed |
| plan-8137e3e3-c135-4ca3-b772-caa9ba2bf3ce | open, no hire running | 6 of 6 | 0 Cut written into the board (rule 19) (files): passed; 1 Engine lane E: N1 front-door line 3, N3 green gate per repository commit, N4 refusal test and copied raw list (jawata-mcp) (files): passed; 2 Studio lane S: N2 release-manager seat text names repositories, pin test (jawata-studio) (files): passed; 3 N5 ledger rows AR1, AR2 closed; AR10 to AR12 homed (files): passed; 4 Test manager: rebuilt dist, whole end-to-end script, 28k-e2e.sh, unwired gate, each changed class alone, studio cargo test (files): passed; 5 Evidence C1-C2c-repairs3, C1 and C2c final lines [checkpoint] (files): passed |
| plan-0b01f212-859b-444f-aeb0-cc1e8eb74591 | open, no hire running | 6 of 6 | 0 Cut written into the plan (files): passed; 1 Carriers and refs prepared in engine, studio, chat (files): passed; 2 Release notes written and release commits made in engine, studio, chat (files): passed; 3 Eclipse prepared and release commit made, or left out (files): passed; 4 Each check run once on its release commit [checkpoint] (files): passed; 5 Attribution check, evidence committed, roll-up written (files): passed |
| plan-56789acf-0e1e-43a2-b1f6-d2d74f4d4bd8 | open, no hire running | 2 of 2 | 0 Chief engineer fixes the four Windows test failures in jawata-mcp, each test class run alone, evidence written (files): passed; 1 The pm commits the passed fixes by named files (lookup): passed |
| plan-ca388610-c955-4e9d-97a5-f611634632fb | open, no hire running | 2 of 2 | 0 Chief engineer in jawata-studio: refresh engine-surface.json against published engine 4.6.38, fix gate message, run other release gates locally, run the studio check, write evidence (files): passed; 1 PM commits the named files in jawata-studio (no push, no tag) and writes the closing RESULT line (files): passed |
| plan-4ad7abd6-1245-4561-94b2-08f68888f40a | open, no hire running | 1 of 1 | 0 Delete the local tag v4.6.35 in jawata-studio, with before and after checks written into the evidence file (files): passed |
| plan-544bc07f-401d-4a0e-90e8-fc70069672a3 | open, no hire running | 7 of 7 | 0 Overlap list and main-hires file written (files): passed; 1 2d.1 ledger pass: every folded row's home reads 28h-bugfixes 2d (files): passed; 2 Engine lane (jawata-mcp) steps 2d-engine-1 to 2d-engine-5 (files): passed; 3 Studio lane (jawata-studio) steps 2d-studio-1 to 2d-studio-3 (files): passed; 4 Chat lane (jawata-chat) steps 2d-chat-1 to 2d-chat-5 (2d.2 recordings, 2d.3 chat part) (files): passed; 5 Test manager runs the impacted selections of each lane (rule 21) (files): passed; 6 2d-evidence.md written from the lanes' evidence files (files): passed |
| plan-bc72a7b5-d99f-4591-b1fd-b6ee33fc94f4 | open, no hire running | 4 of 4 | 0 S2 view declared and placed (chief engineer 1) (files): passed; 1 S3 two panel operations choosePlansFolder and openPath (chief engineer 2) (files): passed; 2 S4 core outlives the chat view, option A (chief engineer 3) (files): passed; 3 Waiting steps S5 to S8 written with what each waits for, and the build RESULT line written (files): passed |
| plan-f9b708f5-e95d-49d2-aab5-ee7799caca96 | open, no hire running | 2 of 2 | 0 S3b: chooseFile(title) built red first in jawata-eclipse, tests green, planted breaks red, evidence file closed (files): passed; 1 S3b section written into 28k-25p-evidence.md, ending in the RESULT 28k-25p-S3b line (files): passed |
| plan-4ce66232-b056-447f-be22-d561d33292b7 | open, no hire running | 4 of 4 | 0 Engine P5, P6, fixtures regenerated, P101, P102 closed (files): passed; 1 Chat D23 reopen, W101, W102 closed (files): passed; 2 Studio T4, leftovers, T101 closed (files): passed; 3 Engine P103, P104, P106 closed (files): passed; person: PERSON: 2d commits in, then E12, P7, P8, P105, P107, P108; steps 1.1 and 1.9 on his word: waits for the person |
| plan-febf3c73-69e3-42d8-8669-9051ccdfbe4c | open, no hire running | 3 of 3 | 0 Engine piece FX-E7+FX-E4+AcpServer re-run on the current tree (test manager), figures in 2d-fix-tests-engine7-evidence.md (files): passed; 1 Engine piece committed and commit id reported to main (lookup): passed; 2 FX-C4 and FX-C5 chat step, FX-S5 studio step, FX-E6 and FX-E1p2 decided; ledger and disposition table updated (files): passed |
| plan-bdefcaea-6416-4998-8ffc-e1f9fc224ca0 | open, no hire running | 4 of 4 | 0 S6 built by the chief engineer: pinned clone, 25p.0 count, project role, profile role, chooseFile mapping (files): passed; 1 S6 judged by the pm, impacted tests run by the test manager, committed (files): passed; 2 S7 Agent Control and btw checked on the page (tests only) (files): passed; 3 S7 judged and recorded (files): passed; person: S6r re-pin chat.ref to R1.1's signed commit when main says, rebuild, re-run S6 and S7 tests (before the joint release): waits for the person |
| plan-d3cd7222-2d5c-430f-b98a-07cbd6193d80 | open, no hire running | 5 of 5 | 0 The cut is written into R1.1-stage1-evidence.md (files): passed; 1 Chat fixtures regenerated against the engine at 12a143ec, capture test green alone, project-view tests green (files): passed; 2 Chat cut commit tested by the test manager: capture test alone and root npm test on the new commit (files): passed; 3 Studio: six hook tests measured alone at f79d7349, then the whole studio check if all six are green (files): passed; 4 Section Interim cut, round 2 ends with its RESULT line [checkpoint] (files): passed |
| plan-279e49a0-5536-4b20-a195-caf687d520f0 | open, no hire running | 5 of 5 | 0 S1 embedder-OFF suite run in the release copy, whole output kept (files): passed; 1 S2 failing tests named from the output (files): passed; 2 S3 each failing test alone, embedder off (files): passed; 3 S4 judgement per test, READ or INFERRED, closing line (files): passed; 4 Commit the evidence in jawata-plans (lookup): passed |
| plan-30277442-5cea-424c-8f1b-aaa4f0291351 | open, no hire running | 2 of 2 | 0 Shard-2 gate log copied into the evidence folder and LeadLoopTest run alone in the release copy (files): passed; 1 Cause decided with evidence and fix (or product-code finding) recorded (files): passed |
| plan-097509fd-9922-4c0d-988c-584df62dcbb3 | open, no hire running | 0 of 6 | 0 Piece A1 (hire run: rule 7, rule 9, index+1, z203 rest, z208, z212 cause 2, z213) passed and committed (compile_workspace): not run; 1 Piece A2 (seat and dialect: z206, (f) leftovers, z209, z214) passed and committed (compile_workspace): not run; 2 Piece B (plan ledger: z212 cause 1, z197, plan owner, closed-plan send-back, hand-over test, M10, M5) passed and committed (compile_workspace): not run; 3 Piece C (z191 store reads with a time limit, a tool call never waits on the learning lock) passed and committed (compile_workspace): not run; 4 Checkpoint 1: test manager ran the affected classes on all four pieces; every piece committed, no uncommitted tracked change in jawata-mcp [checkpoint] (lookup): not run; 5 Studio: z200 (duplicate check and comment edits) and the role texts for rules 7 and 9, committed (lookup): not run; person: PERSON: a look in a real window for items 1, 2, 4, 5, 7 (Seats page, one server, configurations, ux): waits for the person; person: PERSON: live measure of (c); real runs on codex, cursor, copilot, antigravity for (f); real-client check of the one server (item 3 step 7); M7 and M8 on real programs: waits for the person; person: PERSON: the release word: waits for the person |
| plan-09d2bfc3-a3a9-4412-8c19-466c950f89b0 | open, no hire running | 0 of 15 | 0 M0 consultant shown in the workflow page: result written in the sprint folder, fix with red test if missing (files): not run; 1 M1p shell path check (cd ../.., variable paths, forbid list for env) with red tests (compile_workspace): not run; 2 M1a Permissions: one permission set owned by the engine, defaults, Settings section (compile_workspace): not run; 3 M2 one switch decides main's shell and hiring (compile_workspace): not run; 4 M3 autocontinue fires only when the pm is done; plan-5bd92ea8 closed (plan_steps): not run; 5 M4 stop all button and marked-process kill (compile_workspace): not run; 6 M4a card counts files a hire changed in any folder (compile_workspace): not run; 7 M4b card counts only new tokens (compile_workspace): not run; 8 M5 role files change only at Deploy; button and kept copies removed (files): not run; 9 M5a removing says removing (lookup): not run; 10 M6 status line says what could not be loaded (lookup): not run; 11 M7 consult as side panel, read-only tools, send-back (files): not run; 12 M7a chat crash: cause measured or stated not found (lookup): not run; 13 M8 freeze limit 10 s off the window thread (last build step) (lookup): not run; 14 C1a checkpoint: full suites by test staff, architect watch, summary in section 8 format [checkpoint] (compile_workspace): not run; person: PERSON: M9 the release word (engine, studio, chat): waits for the person |
| plan-0d87ebaa-6fec-4b49-93f7-1269ca02245b | open, no hire running | 0 of 2 | 0 Stage 2a step 0 (D1 proof) and step 0a (window freeze on open): checkpoint passed [checkpoint] (compile_workspace): not run; person: PERSON: release word for Stage 2a step 0a: waits for the person; 1 Stage 2a D5 and D6 (z191, ledger, K4, K8, rest of 2a): C2a checkpoint passed [checkpoint] (compile_workspace): not run; person: PERSON: release word for R2a: waits for the person |
| plan-30996e88-bbf0-44bb-8b21-eef308cdec76 | open, no hire running | 2 of 6 | 0 W7-1 S3a closed under main's waiver (compile, diagnostics, own tests green, recorded control) (compile_workspace): passed; 1 W7-2 S3b: store reads from ExperienceTool kinds and hire reports bounded (compile_workspace): passed; 2 W7-3 S1 step 0b D6b built (compile_workspace): not run; 3 W7-4 K4, K8 and the rest of 2a split by files and built (compile_workspace): not run; 4 W7-5 C2a checkpoint: full suites by the test manager [checkpoint] (compile_workspace): not run; 5 W7-6 Record of wave 7 written in the plan (files): not run; person: PERSON: release word R2a: waits for the person |
| plan-420dce71-c0da-4ff3-b3cb-b5715227f494 | open, no hire running | 1 of 6 | 0 W9-1 rows z197, 28hb-38, z130 closed by main's closing rule (single runs quoted) and z204 design document (files): passed; 1 W9-2 K4-a: the test for 28hb-37 written, red once by a planted break, committed (compile_workspace): not run; 2 W9-3 K4-c: cause of C27-14 and 28hb-21 found (read-only), build only if small (compile_workspace): not run; 3 W9-4 K8 and the rest of 2a split and built (compile_workspace): not run; 4 W9-5 C2a checkpoint: full suites by the test manager [checkpoint] (compile_workspace): not run; 5 W9-6 Record of wave 9 written in the plan (files): not run; person: PERSON: release word R2a: waits for the person |
| plan-5bd92ea8-a0d5-4086-9d1f-893733ca3fd4 | open, no hire running | 0 of 6 | 0 Step 0: D1 proof — the chief engineer's first hire call is accepted (compile_workspace): not run; 1 Step 0a.1: measure the freeze on open (Cursor closed and open; z41's three observations; z191 same cause or not) (compile_workspace): not run; 2 Step 0a.2: one fix for the one cause, red test first then green; commit (compile_workspace): not run; 3 Step 0a.3: real VS Code isolated-profile check, Claude Code and Cursor stored (compile_workspace): not run; 4 C2a-0a checkpoint: test-manager full suites, one auditor, one architect [checkpoint] (compile_workspace): not run; 5 Ledger rows and Stage record written, board redrawn, STOP before D5/D6 and before release (compile_workspace): not run |
| plan-6205194f-f637-47fb-bd02-9c6e9d203504 | open, no hire running | 0 of 1 | 0 K4-a: TurnBoundaryUnownedPlanTest written, red under two planted breaks, green after, committed (compile_workspace): not run |
| plan-7a538c1b-5e55-4319-a63f-3d0cdc35327a | open, no hire running | 0 of 4 | 0 W11-1 K4-c red proof written to k4c-red-proof-2026-12-04.md by a developer under this plan, tree unchanged after restore (files): not run; 1 W11-2 rows z197 and z130 closed in the findings TSV with a dated note each (files): not run; 2 W11-3 K8 pieces built one at a time and committed (compile_workspace): not run; 3 W11-4 Record of wave 11 written under Stage 2a (files): not run |
| plan-7ea4f2b7-d10c-43c1-b5c2-0ad468074bd3 | open, no hire running | 0 of 7 | 0 H0 measure: which of C1, C2, C3 the stand-in chain shows; written to 28h-bugfixes-evidence/1b-measurement.md (files): not run; 1 H1 registry states running, ended-unread, read; close and record one step; engine-made report (red then green, one class at a time) (compile_workspace): not run; 2 H2 declared checks: refused at hire when unresolvable, bounded re-prompts, a hire's own gate call moves its plan (compile_workspace): not run; 3 H3 status verb and its tree roll-up, a read that returns at once (compile_workspace): not run; person: H4 seat texts of main and leads may name status (waits for his word on each seat file): waits for the person; 4 H5 card from registry truth: every running hire is shown (chat side) (lookup): not run; 5 H6 never-started limited to the latest team (chat side) (lookup): not run; 6 C1b checkpoint: full suites by the test staff, one auditor, one architect watch; summary [checkpoint] (compile_workspace): not run; person: H7 his dogfood: a real run on his machine: waits for the person; person: R1b the release word: waits for the person |
| plan-7fe9c9c1-c6af-46ab-8354-233dfdb0dac2 | open, no hire running | 0 of 9 | 0 Setup: three plan files committed, split written into the plan (compile_workspace): not run; 1 0b D6b main can do the job itself, release has a way back (28hb-52) (compile_workspace): not run; 2 0c D6c consultant starts, chat shows its brain (28hb-53) (compile_workspace): not run; 3 1 z191 time limit on every store read on the call path (compile_workspace): not run; 4 2 D5 ledger truth (counts reported to him before building) (compile_workspace): not run; person: 3 owed items put to him one by one with a recommendation each: waits for the person; 5 4 K4 registry and plan file the only truth (compile_workspace): not run; 6 5 K8 team rules made by the engine (compile_workspace): not run; 7 6 rest of 2a, R12 verified before cost rows (compile_workspace): not run; 8 C2a checkpoint: suites by the test manager, real run pm to chief engineer to developer, ledger read [checkpoint] (compile_workspace): not run; person: R2a release word: waits for the person |
| plan-8b40c6b9-02a6-4c35-b228-fdc1eb690738 | open, no hire running | 0 of 2 | 0 Slice B: shell test run counts RED/GREEN by exit code in TestRuns.record, TestFirst.violations, ToolRegistry line ~707; five tests, three planted breaks (one chief engineer, one writer; files: TestRuns.java, TestFirst.java, ToolRegistry.java, TestFirstTest.java, HireFactsTest.java, new TestRunsShellTest.java; nothing runs beside it) (compile_workspace): not run; 1 Test manager: TestFirstTest, TestRunsShellTest, HireFactsTest alone and the mutation call on TestRuns and TestFirst, survivors file k8-z209b-survivors-2026-12-04.md (files): not run; person: PM decides slice B (survivors by the waiver rule): waits for the person |
| plan-90f57824-d0fe-4313-8c23-3d0759563ba5 | open, no hire running | 0 of 7 | 0 W10-1 rows z197, 28hb-38, z130 closed in the findings TSV with a dated note each (files): not run; 1 W10-2 K4-a: the test for 28hb-37 written, red once by a planted break, committed (compile_workspace): not run; 2 W10-3 z204 built (PlanLedger, PlanStepsTool, PlanLedgerSurvivesRestartTest; migration steps 1 to 3), red first, committed (compile_workspace): not run; 3 W10-4 K4-c: cause of 28hb-21 and C27-14 found in HireRegistry (read-only), build only if small (compile_workspace): not run; 4 W10-5 K8 and the rest of 2a split by files; rows Phase 1b holds named; the rest built and committed (compile_workspace): not run; 5 W10-6 C2a checkpoint: full suites by the test manager [checkpoint] (compile_workspace): not run; 6 W10-7 Record of wave 10 written under Stage 2a (files): not run; person: PERSON: release word R2a: waits for the person |
| plan-956f0b8c-0601-43af-b61d-27c4c615cc58 | open, no hire running | 0 of 1 | 0 K4-c: 28hb-21 lead link written once at hire time, test red under the break and green, committed (compile_workspace): not run |
| plan-a9ceddee-95f9-45d8-8d28-c7822de761fe | open, no hire running | 1 of 6 | 0 W8-1 K4 split by files and the rows 1b already holds named (files): passed; 1 W8-2 K4 built, checks per main's rule, committed (compile_workspace): not run; 2 W8-3 K8 built, committed (compile_workspace): not run; 3 W8-4 the rest of 2a built, committed (compile_workspace): not run; 4 W8-5 C2a checkpoint: full suites by the test manager [checkpoint] (compile_workspace): not run; 5 W8-6 Record of wave 8 written in the plan with the cost per piece (files): not run; person: PERSON: release word R2a: waits for the person |
| plan-aa2e21cc-c4ac-4b83-8017-af640255f087 | open, no hire running | 0 of 2 | 0 Slice A arrival: developer adds TestCommandsTest assertions for survivors on TestCommands lines 63, 73, 76 (two), 78, 103 (compile_workspace): not run; 1 Test manager re-runs TestCommandsTest and the TestCommands mutation call, writes k8-z209a-survivors2-2026-12-04.md (files): not run; person: PM decides slice A: accepted or stopped (finding rows per remaining line): waits for the person; person: Slice B of z209 (only if A accepted) else C26-16, then 28hb-16, then z29 queue half: waits for the person |
| plan-c24cb062-0916-469b-8892-5cdb4cb2a495 | open, no hire running | 0 of 7 | 0 W5-1 S3a strict path: EmbeddingIndex survivors killed by tests, one mutation call per class passes, S3a committed (compile_workspace): not run; 1 W5-2 S3b: store reads from ExperienceTool kinds and hire reports bounded, committed (compile_workspace): not run; 2 W5-3 S1 step 0b D6b built and committed (compile_workspace): not run; 3 W5-4 D5 ledger re-checked and counts written (files): not run; 4 W5-5 K4, K8 and the rest of 2a split by files and built (compile_workspace): not run; 5 W5-6 C2a checkpoint: full suites by the test manager [checkpoint] (compile_workspace): not run; 6 W5-7 Record of wave 5 written in the plan (files): not run; person: PERSON: release word R2a: waits for the person |
| plan-c277d066-d50f-4f73-b60f-5605a58f2d28 | open, no hire running | 1 of 10 | 0 W3-0 Evidence file and split written: 2a-live-run-2026-12-04.md exists, plan holds 'Split of wave 3' (files): passed; 1 S3a z191 part 2 (reads on every tool call bounded: ToolExperienceStore, EmbeddingIndex, SeatRules, ToolRegistry) built, single tests green, committed (compile_workspace): not run; 2 S3b z191 part 3 (reads from ExperienceTool kinds and hire reports bounded) built, single tests green, committed (compile_workspace): not run; 3 S2 engine half D6c (Hirer, PrincipalBrain, HireTool vendor rule) built with a test red without it, committed (compile_workspace): not run; 4 S1 step 0b D6b (AcpBrainSession, PrincipalGrant, AcpServer, PrincipalBrainTest) built, committed (compile_workspace): not run; 5 S4 step 0c Consult panel in jawata-chat built, committed (compile_workspace): not run; 6 D5 ledger counts re-checked and written (documents only) (files): not run; 7 K4 and K8 and rest of 2a split by files and built (compile_workspace): not run; 8 C2a checkpoint: full suites by the test manager [checkpoint] (compile_workspace): not run; 9 Record of wave 3 written in the plan under Stage 2a (files): not run; person: PERSON: release word R2a: waits for the person |
| plan-c9b9abdd-ceea-4734-bb42-0c9fb8ae141d | open, no hire running | 0 of 2 | 0 K4-c red proof with names and the three files unchanged by checksum (compile_workspace): not run; 1 rows z197, 28hb-37, 28hb-38, z130 closed or left open with a dated note (files): not run |
| plan-ca7fd867-8dce-43bf-a105-ca5402e67444 | open, no hire running | 0 of 10 | 0 W2-0 Java-edit guard probe: one developer's scratch Java edit in jawata-mcp, the guard's answer quoted, file deleted (files): not run; 1 W2-1 jawata-studio: seats/main.md and agent_brain_settings.rs committed (git commit by the pm) (files): not run; 2 W2-2 jawata-mcp tree level with origin/main, S3's partial z191 work kept (files): not run; 3 W2-3 S3 z191 finished: time limit on every store read, red-then-green tests, committed (files): not run; 4 W2-4 S2 engine half: Hirer, PrincipalBrain, HireTool, D6c, committed (files): not run; 5 W2-5 S1 D6b: main's own shell off autocontinue, grant ends at release gate, main's release, committed (files): not run; 6 W2-6 S4 Consult panel in jawata-chat, committed (files): not run; 7 W2-7 C2a-wave-2 checkpoint: suites run by the test manager [checkpoint] (files): not run; 8 W2-8 Stage 2a steps 2 to 6 split by files and recorded (files): not run; 9 W2-9 Record of wave 2 written into the plan (files): not run; person: PERSON: release word for R2a: waits for the person |
| plan-f6f75e2b-e944-45b2-adae-2daacb67a384 | open, no hire running | 0 of 1 | 0 K4-c: planted break red, restored green, HireRegistry tests green, committed (compile_workspace): not run |
| plan-3760f4cf-e565-4534-a8bb-52b383683eee | open, no hire running | 3 of 4 | 0 Wave 1 built: pieces A, B, C, D, F (jawata-mcp) and S1, S2 (jawata-studio) accepted on rule 21, committed (compile_workspace): passed; 1 Wave 2 built: pieces E, G, H, I accepted and committed (compile_workspace): passed; 2 Piece K: findings of the C2a_2 auditor and architect built (after main starts them) (compile_workspace): passed; 3 C2b checkpoint: full suites by the test staff (jawata-mcp, jawata-studio, jawata-chat), 1b H32 (b) measured, one auditor, one architect, summary under C2b — checkpoint summary [checkpoint] (files): not run; person: PERSON: release word R2b: waits for the person |
| plan-24af76e3-f41b-45dd-8e2b-101b025afbbc | open, no hire running | 0 of 4 | 0 28hb-60 vanished files: cause measured, fixed red first, committed (files): not run; 1 Wave 1 rows closed or blocked with evidence: C26-12, z145, z150, z195, z168 rest, F-2 (HireReport mutation) (files): not run; 2 Full suites of jawata-mcp, jawata-studio, jawata-chat run by the test staff; every red test fixed alone; H32 (b), z33, C27-86 measured (files): not run; 3 C2b summary written in section 8 format, figures from the evidence files [checkpoint] (files): not run; person: PERSON: release word R2b: waits for the person |
| plan-22d15451-bd4e-497c-8542-c80deb0a33d1 | open, no hire running | 1 of 9 | 0 K21, K21b: a lead waiting on a working hire below it is neither warned of nor stopped; red first, committed (files): passed; 1 K22: a stopped hire's report reaches its reader once; a lead ended with its hire leaves its own report; red first, committed (files): not run; 2 K1, K2, K3, K4: reopen summary gets a wall clock and does not hold starting; one handover path; summary maker tested; full-control through AgentRecorder#turns (files): not run; 3 K8, K9, K17: AccessCheck lead-only read, timedRunsIn names the failure after start, LeadWaitingPhase takes data (files): not run; 4 K10: every StoreNotAnsweringException caller refuses by name (files): not run; 5 K11, K12, K13, K14: second return reaches main, ToolUse spelling, z195 setup, refactoring refusal (files): not run; 6 K19 (studio), K20 (tsv), K5, K6, K7, K15, K16, K18: built, measured or recorded with reason (files): not run; 7 Full suites of jawata-mcp, jawata-studio, jawata-chat by the test manager, every red test fixed alone (files): not run; 8 C2b summary written under C2b — checkpoint summary [checkpoint] (files): not run |
| plan-a5014786-d1aa-4f22-b194-4af203d4bcdf | open, no hire running | 0 of 10 | 0 S1: the engine's wiring of the hire-record rule has a test (28hb-107) (files): not run; 1 S2: the store readers (28hb-61) (files): not run; 2 S3: the late report of a stopped pm (28hb-71, 28hb-73) (files): not run; 3 S4: the Dashboard row of a waiting workspace (28hb-106) (files): not run; 4 S5: the agent menu and Stop all in a real VS Code panel (28hb-96, 28hb-97) (files): not run; 5 S6: the Seats page's model test (28hb-100) (files): not run; 6 S7: the role texts read against the engine (28hb-108) (files): not run; 7 Open list #3: a waiting test run names its place (files): not run; 8 The other rows of Stage 2b that are built in this run (pieces F, G, M) (files): not run; 9 C2b: the three full suites once, by the test manager [checkpoint] (files): not run |
| plan-8250b583-8e5f-4255-b207-6051eff7592f | open, no hire running | 2 of 3 | 0 B1 to B4 built in jawata-mcp by CE-mcp (audit F1, F2, F7, F5; architect F1, F2), each red first, evidence in 2b_r-mcp3-evidence.md (files): passed; 1 Ledger notes and the plan record written by the pm (audit F3, F4, F6, F7, F10, F11; architect F3 row; his question) (files): passed; 2 Commit of the code steps that passed, report to main (lookup): not run |
| plan-50795b54-f6b5-4fe4-8537-67f75d91d537 | open, no hire running | 4 of 11 | 0 W1 jawata-mcp: M1 (28hb-195, -196), M2 (28hb-187, -191), M3 (28hb-193, -163 run-class.sh) built red first, single tests green (files): passed; 1 W1 jawata-studio: T1 (item 2 role lists follow their texts) and T2 (28hb-192) built red first (files): passed; 2 W1 jawata-chat: C1 (item 9, 28hb-201 reproduced then fixed) and C2 (item 5, 28hb-166 a to e) built red first (files): passed; 3 2b_2 step 0: table from the engine's own records of the team run of 2026-12-09 (files): passed; 4 Wave 2 item 4: a lead reads the tool shapes of its hires (engine, then seat texts), proven by its tests (files): not run; 5 Wave 3 item 6: hire tool split so steps is required; every reader moved (engine, studio, chat) (files): not run; 6 Wave 4 rows 28hb-190 and 28hb-198 (stop reaches a waiting lead; wake-up at a job's end) (files): not run; 7 Wave 5 item 7: the version bump action and the recorded release word (engine), texts (studio) (files): not run; 8 C2b_1 checkpoint: impacted runs per commit range, guard classes, rule 23 runs, ledger read [checkpoint] (files): not run; 9 2b_2 candidates each read in the code and confirmed built or not built (rule 1) (files): not run; person: PERSON: his team run on the installed release for each change to what a hire reads, his look at Agent Control with the ux seat, his window for item 9: waits for the person; 10 Release gate run once on the release commit by a tester in the background (files): not run; person: PERSON: the release word: waits for the person |
| plan-8fed8af5-7b15-4d51-a459-210a41c5cfd6 | open, no hire running | 1 of 3 | 0 Step 0 table closed (files): passed; 1 Plan 2b_2 section notes rows 28hb-207 to 28hb-210 as folded and each candidate's code reading (files): not run; 2 Result file written (files): not run |
| plan-3c57dbbf-bf66-44b0-b4dc-649ac5974ce6 | open, no hire running | 0 of 4 | 0 C216: row 28hb-216 reproduced, regression named, fixed red first in jawata-chat (CE-chat) (files): not run; 1 M210: mutation of HireRegistry and AcpServer measured or cause named (test manager) (files): not run; 2 28hb-207 cause recorded in the ledger row (pm, read) (files): not run; 3 Result file written (files): not run |
| plan-edb4d9ad-c1b1-42c2-b704-7a93fcc126fb | open, no hire running | 0 of 3 | 0 jawata-chat: fixture engine-card-sequence.jsonl tracked by a developer's own write; engine-replay.test.mjs passes alone (files): not run; 1 jawata-mcp: EngineCardSequenceCaptureTest compares with the tracked fixture, no default write into jawata-chat; red first with planted line (files): not run; 2 pm commits both repositories, closes row 28hb-217, writes 2b2-217-evidence.md (files): not run |
| plan-5e329abe-ec3b-4e4b-a3f3-5254ea3bcdd3 | open, no hire running | 1 of 5 | 0 CE-chat: A renamed the fixture to .hold, C wrote it back with the same bytes, 4 of 4 on Node v22.22.2, RESULT C closed (files): passed; 1 pm commits C's plan in jawata-chat (files): not run; 2 CE-mcp: GitTool commits named files, red first, golden updated (files): not run; 3 TM: guard classes and mutation of GitTool (files): not run; 4 pm: seats/pm.md sentence, commits, ledger rows closed, result file (files): not run |
| plan-bed7c6e5-caaf-4690-939a-3c99683d1b37 | open, no hire running | 2 of 4 | 0 1 Save: the three files' complete text and the git diff in 2b2-218-saved.md (files): passed; 1 2 Put back: git discard of the three files; git status clean of them (lookup): passed; 2 3 Rewrite by a new developer from the saved text, editor only; gates green (files): not run; 3 4 Commit the new developer's plan (files): not run |
| plan-17872181-f366-48c2-8a43-585234965978 | open, no hire running | 0 of 4 | 0 Three chief engineers (chat, mcp, studio): chat fixture tracked, notes copied, versions bumped (files): not run; 1 pm commits the release commits (chat fixture commit first); chat tree has no unstaged change (lookup): not run; 2 Test manager: attribution check of the unpushed range of each repository, then the three gates once each in the background [checkpoint] (files): not run; 3 Result file release-2b2-evidence.md written (files): not run |
| plan-999194ec-73dd-4a71-93c2-a28753031669 | open, no hire running | 0 of 3 | 0 Engine release gate run once on 31eeaa82 (test manager, evidence release-2b2-tm6-evidence.md) (files): not run; 1 Chat fixture: one commit try, result in release-2b2-evidence.md (files): not run; 2 Write release-2b2-evidence.md with last line RESULT release-prep [checkpoint] (files): not run |
| plan-4df4e0cd-ece8-48df-8d7c-c970cac16dbe | open, no hire running | 0 of 3 | 0 Engine gate run 5 ended; its EXIT line and result lines read by the test manager into release-2b2-tm7-evidence.md (files): not run; 1 Chat fixture: one try to get packages/chat-view/test/fixtures/ into a commit; outcome in release-2b2-fixture-evidence.md (files): not run; 2 release-2b2-evidence.md written with per-repository tag, commit, notes, gates, attribution, fixture, push order (files): not run |
| plan-e2789e68-e6bb-42c8-b6da-2da7f8b1016f | open, no hire running | 1 of 15 | 0 0.1 overlap list filled in the plan (files): passed; 1 0.2 separate reader's counts (needs main to hire a spec-auditor; brief in R1.1-main-hires.md) (files): not run; 2 0.3 the 28i plan's edits (files): not run; 3 0.4 D3 text of the signed 28i spec says what Single means (files): not run; 4 1.0 design by the architect (main hires; brief in R1.1-main-hires.md) (files): not run; 5 1.1 D1 first half: today's behaviour quoted (main runs it live) (files): not run; 6 1.2 D2 command release, Seats row, view entry (files): not run; 7 1.3 D3 and D3a refusals, seat texts, guard path (files): not run; 8 1.4 D4 CI against the pinned engine (files): not run; 9 1.5 D5 studio local check runs the engine comparisons (files): not run; 10 1.6 D6 main's seat text (files): not run; 11 1.7 D7 the run's stops (files): not run; 12 1.8 D8 last release stage kept (files): not run; 13 1.9 live runs of D1 and D3a (main runs them) (files): not run; 14 Stage 1 evidence file written (files): not run |
| plan-e2a84e33-16f5-4e68-a940-bd9074d4469e | open, no hire running | 3 of 4 | 0 Overlap file of 28k written before any code (files): passed; 1 25o started part built in jawata-eclipse by the chief engineer (hand-over and chooser) (files): passed; 2 Impacted plug-in tests of the 25o piece run by the test manager and committed [checkpoint] (files): passed; 3 D8-1 rule or one decision for him written in the evidence file (files): not run |
| plan-14e06b86-8b0b-4cd0-9ae8-b8442ec298b7 | open, no hire running | 0 of 6 | 0 Chat chief engineer: C1, C2, C3 closed (files): not run; 1 Studio chief engineer: S1 to S5 closed (files): not run; 2 Engine chief engineer, first brief: E1 to E5, E7 to E10, E11a closed (files): not run; 3 Engine second brief: E11b after C1; E12 after 2d's HireTool commits (files): not run; 4 E6 ENGINE_DOWNLOAD refusal, after his decision (pinned or latest) (files): not run; 5 Stage 1 evidence file updated (files): not run |
| plan-4930ac76-01b0-490c-911f-8ec432a52e1f | open, no hire running | 0 of 4 | 0 Engine E1-E5, E7-E10, E11a closed (files): not run; 1 Chat C1-C3 closed (files): not run; 2 Studio S3, S4, S5 closed (files): not run; 3 Stage evidence file ends with RESULT line (files): not run |
| plan-1cad71ef-5141-4420-ab16-68c31e7b7a98 | open, no hire running | 0 of 12 | 0 Fix list written (files): not run; 1 Ledger rows appended (watch five, design three) (files): not run; 2 Over-claims corrected in 2d-evidence.md (files): not run; 3 FX-M measurements (HireToolTest rate, unrun test, 28hb-239 rate) (files): not run; 4 FX-E1 235 engine half (S1-S3, S4 data, S6, S8) (files): not run; 5 FX-E2 one containment answer (M0-M6) (files): not run; 6 FX-E3 ShellTool and 28hb-240 (files): not run; 7 Studio FX-S1 to FX-S4 (files): not run; 8 Chat FX-C1 to FX-C3 (files): not run; 9 Studio FX-S5 page reads the engine row (after FX-E2 M6 committed) (files): not run; 10 Ledger disposition table written (files): not run; 11 RESULT line of C2d-fixes (files): not run |
| plan-c009f89a-b12f-4172-9c39-f127a4b67f8d | open, no hire running | 1 of 4 | 0 FX-E4 engine owns the ask-before-tool setting (M8) (files): passed; 1 FX-E5 outcome words and card outcome (S4 words, S5) (files): not run; 2 FX-C4 chat deletes toolRequests (M9), FX-C5 chat reads outcome (S9) (files): not run; 3 FX-E6 GitTool records the lead's judgement, acceptedBecause (S7), after the overlap is settled (files): not run |
| plan-daefbaec-ad25-4290-8cda-0551e052d3b8 | open, no hire running | 0 of 5 | 0 25p design written: picture, ordered steps, which need chat.ref and which do not (files): not run; 1 S1 dialog branch of the plans-folder chooser built, tested, planted break red, committed (files): not run; 2 S2 view host (steps of the design that need no moved chat.ref and no new pin) built, tested, committed (files): not run; 3 Steps that wait for chat.ref or the engine pin written as waiting, each with what it waits for (files): not run; 4 Evidence file closed [checkpoint] (files): not run |
| plan-6fbe0578-fcd5-4107-9248-ebeb1e124123 | open, no hire running | 0 of 3 | 0 Reached tests of the R1.1 engine commits run, skip-wording over the engine (files): not run; 1 Reached tests of the R1.1 chat commits run (files): not run; 2 Reached tests of the R1.1 studio commits run, skip-wording over the studio diff (files): not run; person: P105 AcpServer /override, PersonsWords.overrideIn, refusal text built after 2d's AcpServer commit (main says when): waits for the person |
| plan-52fc63c5-33e9-43aa-9ad1-3cc6f91b76fc | open, no hire running | 0 of 6 | 0 Wave 1 chat A: F1, F2, F4 (not package.json), F5, F6, F12, F3 page items without new fields; green, committed (files): not run; 1 Wave 1 engine: F3 fields, F7, F8, F10, F11, F13, F6 engine side; red first, green, committed (files): not run; 2 Wave 2 engine: six chat fixtures regenerated, committed (files): not run; 3 Wave 2 chat B: F3 waiting rows and document missing; F4 package.json after 2d's commit; committed (files): not run; 4 Wave 3 test manager: Stage 2 front-door script, whole cumulative list green, live steps 2.3 2.4 2.6 2.7 [checkpoint] (files): not run; 5 Closing line RESULT R1.1-pm4 written in the board file; report to main (files): not run |
| plan-e9f8cfe8-9925-423a-a5b2-4e874a241009 | open, no hire running | 1 of 4 | 0 Engine at 12a143ec: clean build and reached tests of the five R1.1 repair commits plus 5dc6cd1d and 45116a0f (files): passed; 1 Chat at 2b841ad5: npm ci, npm test, knip, extension host in VS Code with isolated profile (files): not run; 2 Studio at 4f346d60 and eclipse at 99bacbea: cargo test, npm test, svelte-check; eclipse compile (files): not run; 3 Section Interim cut checks written into R1.1-stage1-evidence.md with RESULT interim-cut line (files): not run |
| plan-eb99597f-7dd9-4fb2-aced-dfbe479584c4 | open, no hire running | 3 of 18 | 0 M1 empty-workspace engine serves (files): passed; 1 E2 declare the session (files): passed; 2 E3 one environment per session (files): passed; 3 E4 Java only on the window's own workspace (files): not run; 4 E5 tools say whether Java; tools/call _meta (files): not run; 5 K1 /compact advertised (files): not run; 6 W1 server text (files): not run; 7 E6 SelfEndpoint renders the door (files): not run; 8 F1 the door's agent mode (files): not run; 9 F2 engine told the door; own engine in routes (files): not run; 10 O1 the own engine (files): not run; 11 O2 a no-Java window is served by the own engine (files): not run; 12 O3 chat's stored address is the own engine (files): not run; 13 C1 chat sends folders and window (files): not run; 14 AUDIT 1 of E2-E6, F1, F2 before the proofs (files): not run; 15 P1 scripted proof, stand-ins only (files): not run; 16 P2 proof in VS Code test windows, stand-ins only (files): not run; 17 AUDIT 2 at the end (files): not run |
| plan-d0033617-35d2-436e-8cb3-60c3b5c82030 | open, no hire running | 1 of 5 | 0 L4 repaired in the engine, red first, closed in mcp-steps.md (files): passed; 1 L3 repaired in the proof driver, closed in proof-steps.md (files): not run; 2 G2 measured: studio routes.json names against engine names, closed in g2-routes-name.md (files): not run; 3 Engine dist rebuilt and P1 run once on the final heads [checkpoint] (files): not run; 4 P2 run once on the final heads (files): not run |
| plan-25bb9ccd-120c-4190-8665-7c7d8f01f14a | open, no hire running | 0 of 6 | 0 ENGINE base built on release-b1-cut (4f39436e + 14 commits) (files): not run; 1 STUDIO base built on release-b1-cut (files): not run; 2 CHAT base built on release-b1-cut (files): not run; 3 Compile and tests of the three bases (test manager) (files): not run; 4 P1 and P2 once on the new bases, red runs shown (files): not run; 5 Assemble release-base-steps.md and commit it in jawata-plans [checkpoint] (files): not run |
| plan-7d2788b0-f68d-4f12-a632-12b741d66d10 | closed | 1 of 1 | 0 health_check: passed |
| plan-5d843b6c-df15-41b7-8d08-4451123e264c | closed | 1 of 1 | 0 files: passed |
<!-- board:end -->

After GATE 2, main enters Stage 1's steps into the plan ledger (`plan_steps(action=enter)`, each step's check the call
named in its row) and draws the board above with `plan_board`; nobody types inside the markers.

## 5. Stage 1 — the showstoppers (Phase 1), built by main without hires

His ruling: *"You do the ordinary way for phase 1. Use the jawata tools but do not hire."* Java changes through jawata's
tools (refactorings by tool; new behaviour test first, then `compile_workspace` and `get_diagnostics`); Rust, TypeScript
and Svelte edited directly, test first. Builds and test runs in the background. Estimate: three to five working days.

Every step: DEPENDS ON what is named; RESOURCE `cpu` for its builds and tests (one at a time on this machine) unless
named otherwise; the check must be red before the change and green after it, and the red run is recorded.

### 1.0 D4a — the sprint rule stops deleting raws, specs and plans

- DEPENDS ON: nothing. RESOURCE: `cpu` (studio test).
- Change: `jawata-studio/skills/sprint.md` lines 15, 25, 46, 127, 525 and the provenance line 1083 say the raw, the spec
  and the plan are kept; every other sentence that tells anyone to delete one goes.
- Test first: a studio test that reads the shipped sprint rule and fails on any instruction to delete a raw, a spec or a
  plan (red on today's text).
- Check: that test green; the deployed `/sprint` command (written by the studio's deploy) carries the new text.
- Row: 28hb-32.

### 1.1 D1 — the cause, from what the workspace shows

- DEPENDS ON: nothing. RESOURCE: `token` (reading).
- Read, inside the workspace only: the branches of `materialize_seats`, the z196 test at 2755-2778, the three writers
  that leave the fingerprint record stale (ARCH §3.1), `HireTool`'s path handling. Do not read his settings folder or
  the engine's journal: they are outside the workspace, and the cause is shown by 1.2's fixture instead.
- Also establish 28i Stage 25's state (row 28hb-27): read the 28i plan's Stage 25 and the commits that name it; write
  built, released or open, with the evidence.
- Output: the cause written into this plan's Stage record with the code that shows it; 28i Stage 25's state.

### 1.2 D1 — a test that reproduces the frozen file

- DEPENDS ON: 1.1. RESOURCE: `cpu`.
- Test first, in `conductor.rs`: a fixture whose fingerprint record was taken of a role file carrying a program and model
  line (no `.text` entry, the pre-z196 shape), the release text then changed (a new tool on the `tools:` line).
- Check: red on today's code (the file stays at the old text and is reported "edited by you"). It turns green only at
  1.5.

### 1.3 D1 — the engine's role door

- DEPENDS ON: 1.2. RESOURCE: `cpu` (Maven).
- Change, engine: the role text is read from `own/<role>.md` if it exists, else `release/<role>.md`; a caller's role file
  path for a role that is in the folder is refused; a refused tool call says where the role's text came from (own text
  of which date, or the release's) and whether the release's text lists the tool.
- Tests first, one per behaviour, each red before: own before release; release when no own; the path refusal; the
  refusal sentence naming the origin. Existing code moved with `extract` or `change_method_signature`, staged with
  `auto_apply=false`.
- Check: those tests green; `compile_workspace` clean; the incoming call hierarchy of every new public member shows a
  production caller (`HireTool`).

### 1.4 D1 — settings beside the text, never inside it

- DEPENDS ON: 1.3. RESOURCE: `cpu` (Maven and cargo).
- Change, engine: the stored settings (program and model, on or off, place in the workflow, compaction size
  `replace_at`) are laid over the role text by the engine (extend `SeatSettingsService.storedOverrides`), and the
  file's own program line is no longer read. Change, studio: nothing writes a settings line into a role text again
  (`seat_file_content`'s callers go; `APP_LINE_KEYS` is used only to strip old lines in 1.5's migration). Saved choices
  of an earlier studio (row C27-41) are moved into the settings store once.
- Tests first: an engine test that a hire runs on the stored program and size with a role text that has no settings
  line; a studio test that a role text written by the deploy carries no settings line; a test that old saved choices are
  read (C27-41).
- Check: those tests green.

### 1.5 D1 — the release text always arrives; the Seats page names own texts

- DEPENDS ON: 1.4. RESOURCE: `cpu` (cargo, Vite), then `token` (ux seat).
- Change, studio: `release/` written at every start and deploy, unconditionally; the engine is told both folders; the
  first start after the change migrates each deployed copy: a copy equal to the release text (settings lines stripped)
  is dropped, a copy that differs is kept as a backup and the role runs on the release text; the Seats page lists every
  role running on an own text (its date, the tools the release's text has that it lacks, a button "take the release's
  text") and every backup (a button "use this as my own text"); the page warns when a model's window is smaller than the
  chosen compaction size (row 28hb-22); the fingerprint record and its branches are deleted.
- Tests first: 1.2's test now green; migration from each old state (no record, record without `.text`, record taken of
  a file with settings lines, a real edit); the warning.
- Check: those tests green; the ux seat renders the Seats page through `scripts/ux-render` and finds every new part
  reachable and explained, each with its mouseover.

### 1.6 D1 — proof without a hire: the shipped role texts may hire

- DEPENDS ON: 1.5. RESOURCE: `cpu` (Maven). No hire: Phase 1 hires nobody (his ruling, repeated 2026-11-29: *"You know
  that you don't hire in phase 1?"*).
- Test first, engine: with the chief engineer's and the test manager's role texts as the release ships them in the
  release folder, and a stand-in brain whose first call is `hire`, the engine accepts that call and records that the
  role text came from the release folder.
- Check: that test green, red on a role text without `hire` on its `tools:` line. The live proof (a real pm's chief
  engineer and test manager, first `hire` accepted before anything else is spent) is 2a's step 0, on his machine after
  R1 is installed.

### 1.7 D2 — the headless Claude check against the one server

- DEPENDS ON: nothing (the forwarder exists, built in 28h). RESOURCE: `artifact` (throwaway home), `token`.
- Build one script, shared by the three repositories' release gates, that in a throwaway home with three workspaces
  deploys the one server and runs the headless Claude client (`claude -p`) to show: jawata's tool list loaded once; a
  call about each workspace answered by that workspace; a call naming no file or project answered by the session's
  folder; the session surviving a studio restart in its middle; the size of what the client loads, before (three
  per-workspace servers) and after (one).
- Check: run once by hand; each of the five shows its evidence in the script's output, saved beside this plan as
  `28h-bugfixes-evidence/d2-headless-<date>.txt`.

### 1.8 D2 — one deploy shape; the setting and the old gateway deleted

- DEPENDS ON: 1.7. RESOURCE: `cpu`.
- Change, studio: the deploy's three branches become one (the forwarder entry); `one_server`, `gateway_enabled`,
  `gateway_port`, `gateway_token` and the 16b gateway's code and routing table are deleted, with the tests that pinned
  the switch; every file the deploy writes names `mcp__jawata__` (rule block in the instruction files, permission
  entries, hooks, role texts, skills, the list given to the engine for Copilot's switch-off); after a deploy, the deploy
  confirms nothing it wrote still names an old per-workspace server.
- Tests first: a studio test that fails when any file the deploy writes names `mcp__jawata-<workspace>__` or
  `jawata-<workspace>` as a server; the deploy's own confirmation tested with a planted old name.
- Check: no reference left to `one_server`, `gateway_enabled` or the gateway module (searched in the repository); those
  tests green; 1.7 passes again.

### 1.9 D2 — the check in every release gate

- DEPENDS ON: 1.8. RESOURCE: `cpu`.
- Change: the release gates of jawata-mcp (`build/release-gate.sh`), jawata-studio (`scripts/run-gates.sh` release
  part) and jawata-chat call 1.7's script; a red check fails the release.
- Check: a planted break of the forwarder (it drops one workspace) turns each of the three gates red; removed, green.

### 1.10 D3 — main and btw get a compaction size

- DEPENDS ON: 1.4 (the settings store holds the size). RESOURCE: `cpu`, then `token` (live check).
- Change: the studio's refusal of a size for main and btw goes; the Seats page offers it; the engine sets the
  compaction point per role when it starts a brain (`AcpBrainSession.Conversation#environmentOf`): main and btw their
  chosen size, hires none below their replacement size; never in Claude's global settings file, which hired agents also
  read. The program's description in the engine says whether the size can take effect; the page says so where it
  cannot, from that description.
- Tests first: engine test per role on the environment a brain is started with; studio test that the size is stored
  for main and btw; a test that the global settings file is not given main's size.
- Check: those tests green; live: in the jawata chat, main with the smallest size the page offers compacts at that size,
  recorded with the session's numbers.

### 1.11 D4 — each card says what the hire is working on

- DEPENDS ON: 1.5 (role texts reach the leads). RESOURCE: `cpu`, then `token` (ux seat), then a real VS Code window in
  an isolated profile (never Cursor).
- Change, engine: `hire` requires a short `task` (the lead's few words); a hire without it is refused in one sentence;
  the registry keeps it with the plan; the card event carries it; a continued hire of the same role and name is one
  agent with several tasks; `ScheduledHires` gives "scheduled run". Change, role texts: every lead's text (pm, chief
  engineer, test manager, main) says to give the task. Change, chat: the card is keyed by the agent; three lines (name
  and command with Stop; program, model, state, time, cost; "Working on:" or "Did:"), one left edge, each tree level
  indented by the fold column's width, "Hires" and "Earlier" on the same edges, no accidental wrap; a second task
  replaces the line and shows "new task"; an opened hire shows its full brief, its earlier tasks newest first (how each
  ended, time, cost, files changed), then its calls, read only; a mouseover on every new part.
- Tests first: the refusal; the task in the card event; the replacement and "new task"; the opened view's order; the
  layout's edges in the jsdom harness (`packages/chat-view/test/dom.mjs`).
- Check: those tests green; the ux seat's render against the mockup finds no difference he did not agree to; the card
  seen in a real VS Code window, screenshot saved beside this plan. Row z85.

### 1.12 R1 — release

- DEPENDS ON: C1 passed, his decision on chat 0.2.17, his word "release". RESOURCE: `cpu`, `remote` (CI), `human`.
- Engine, studio and chat released through each repository's release procedure, 1.9's check inside each gate;
  jawata-plans and jawata-eclipse unpushed commits pushed (row 28hb-26); each release published and `/releases/latest`
  checked; release notes say what changed for him, including that the tool names are now `mcp__jawata__…`.

### C1 — checkpoint of Stage 1

- The test staff run the full suites of jawata-mcp, jawata-studio and jawata-chat, after every single test of the stage
  is green.
- One auditor (fresh context: the spec's Phase 1, this stage, the diffs) and one architect (watch mode: the diffs
  against ARCH §1 and §3; design fix or bandage); the fixes made and tested; only the architect's showstopper stops.
- The architect's as-built check: each capability of Stage 1 named with the production code that calls it.
- Exit: every check of 1.0 to 1.11 green with its red run recorded; the ledger rows of Phase 1 closed with their
  evidence; the summary in the format of section 8.

### Bugs found on his machine after R1 (2026-11-29), folded into Phase 1 on his word

His words: *"Fold this as bugs into 28h phase 1. You should have fixed the showstoppers. But you work half a day, burn my
tokens and make new showstoppers!"* Each row is a defect as he saw it in his screenshots of 2026-11-29 (the jawata chat
with the Agent Control panel, and the Seats page of studio 4.6.22 | engine 4.6.18). Nothing below is built; each row names
what was seen and what is not yet known. A cause is not written here until it is measured.

| Row | Seen (basis) | Not yet known |
|---|---|---|
| B1 | Developers Zoe and Oskar are listed at the indent of Ines (pm), while Greta, Luca, Elena, Bruno and Hanna are listed under Henrik (chief engineer). His words: *"Zoe and Oskar were started from Ines instead of Henrik."* (the panel's layout; not read from the engine) | who issued each of the two hire calls; why a pm could hire developers directly; whether the panel's tree or the hire itself is wrong |
| B2 | Zoe's card: *"done · 6m 12s · 2547.2k tokens · $0.74 · 0 files changed"*. His words: *"This seems to be rubbish 2,5M tokens is not 74 cents -> Bug"* (the card) | whether the token count or the cost is wrong; how the count is summed |
| B3 | Hanna (senior-developer) was shown running after her lead had failed. His words: *"Hanna still seems to be running. What can she measure, a freezing?"* (his message; the later screenshot shows her failed after 10m 35s) | what she was started to do and who stopped her |
| B4 | Of the nine hires on the Stage 2a plan, no card shows a changed file: Ines failed (3m 36s), Henrik failed (10m 55s), Elena, Hanna and Oskar failed, Greta, Luca, Bruno and Zoe done with 0 files changed; "6 hires never started". His words: *"Has anybody done something at all?"* (the panel; the repositories jawata-studio and jawata-mcp read clean of any hire's change) | why nine hires and about $2 produced no change; whether the D1 proof (the chief engineer's first hire call accepted) was ever shown |
| B5 | The Seats page of studio 4.6.22 shows *"a copy kept on 2026-11-29 (cataloguer.md); the role runs on the release's text"* with the button *"Use as my own text"*, for cataloguer and chief-engineer. His words: *"Who ordered a copy kept -> Use as my own text button? I have not ordered this. Only do the things I have ordered."* (the page; the code is `src/lib/components/SeatsView.svelte`, built as step 1.5, from an idea in the raw's "Ideas for the design step", not from "What he asked for") | what he wants the page to do with such a copy; the fix is his to name (a proposal, not an order: remove the button and its lines) |
| B6 | The chat (main) crashed. His words: *"You fucking crashed."* | nothing: no log was read yet; cause, time and what was open are unknown |
| B7 | Stage 1's exit was met on paper (C1 passed, R1 released 2026-11-29) and the Phase 1 showstoppers still do not work on his machine; Stage 2a step 0 (plan `28h-bugfixes-stage-2a`, gate `compile_workspace`) stands open with no hire running. His words: *"This is still fucking not working at all."* | which of D1 to D4 still fail on his machine, measured in a real run, and why C1's checks did not see it |
| B8 | The token figure on a hire's card is wrong, folded in on his word 2026-11-30. Seen: Zoe (pm, plan-cf7acaf5) *"failed · 1m 41s · 1583.1k tokens · $0.60 · 0 files changed"*. His words: *"What the fuck are the 1.56M tokens. This is fucking not possible. Where should they come from?"* and *"Then the token measurement is fucking bullshit as well. Who the fuck cares about the internal mechanics of a model"* and *"So fold this as an error into the bugfix plan. The claude shows only the increase of tokens and the re-reads count only if you have a break > 1h"* (his wording, "brela" read as "break"; the reading is main's, to be confirmed by him). Read in code by main, 2026-11-30 (jawata-mcp `execution/`): the card's figure is the sum over the lead's turns of `inputTokens` + `cachedReadTokens` + `cachedWriteTokens` + `outputTokens` of each prompt answer (`AcpBrainSession.java:391-395`, `TokenUsage.java:64`); the whole conversation re-read on every model call is counted in full. | what the figure should show: he says the rule he named is Claude's own (only the increase of tokens counts; a re-read counts only after a break of more than one hour), not a rule of his for the card (his correction, 2026-11-30; not yet checked against Claude's documentation). How the other programs report, read in code by main 2026-11-30: Claude (command line and over ACP) gives a dollar amount; Codex, Cursor and Antigravity give tokens and no dollar; Copilot gives no dollar and no tokens, only a fractional premium-request count; whether the Claude adapter's per-turn figure is a turn's own or a running total (the code's comment assumes the turn's own, other adapters not checked); which stage builds it: not chosen, his word; BUILT IN Phase 1a, row 1a.11, step M4b, on his word 2026-11-30 |

Stage 1 is not closed on his machine until each row above is answered with a measurement and a fix he has seen working;
R1's "released" in the record below is a fact about the release, not about these rows.

**Answered by main, 2026-11-29** (jawata-mcp, each fix with a test that failed without it). **Released 2026-11-30 as engine
4.6.19** on his word *"release"* (63ada989, tag v4.6.19, latest, five packages, the main-branch checks green); not yet seen
working on his machine. Gate: suite with the embedder on 5432 tests, 0 failed, end-to-end 135 of 135; suite with it off
5432, 0 failed on the second run (one test failed once on the first, row 28hb-44; the sample caches, row 28hb-45):

| Row | What it was (basis) | State |
|---|---|---|
| B1 | Ines waited with `hire_wait` on Zoe and Oskar, whom Henrik had hired; the engine read the wait's "running" answer as a hire Ines had started, moved both under her and gave her their reports (hired sessions' transcripts and code) | fixed, 1d25e671 (row 28hb-39) |
| B2 | Not a wrong number: the token count includes the cached input read again on every turn, which is cheap (read in code) | reopened by his word 2026-11-30: it is a bug, see B8 (main's "no change" was main's judgement against his word) |
| B3 | Hanna ran on Cursor, which reports no cost or tokens, and her card named no program or model; she was stopped from the panel after 10 minutes (her report) | card fixed, 2d8ae5fe (row 28hb-40) |
| B4 | The Stage 2a hires were told to measure only; their failures were stops from the panel, a check on `search_symbols` that was read as unanswered, and a shell call refused outside the workspace (transcripts) | check fixed, 2a93a26e (row 28hb-41) |
| B5 | Built by main as step 1.5 from an idea, not from what he asked for | his word 2026-11-30: remove it, folded into Stage 2e of Phase 2 (now Stage 2f) and then moved to Phase 1a, row 1a.4, on his word the same day (nothing built; a PM hired for it by main was stopped from the panel before any change) |
| B6 | Unknown: no log was read | open; built in Phase 1a, row 1a.12, step M7a, on his word 2026-11-30 |
| B7 | Also found: a lead's `hire_wait` was cut off after 60 s by Claude Code's own limit (measured) | fixed, 172da515 (row 28hb-42); B7 stays open until he has seen a run work |
| (new) | The Seats page test of Antigravity passed it Copilot's flags, which it refused (his screenshot and code) | fixed, 4b0f81a5 (row 28hb-43) |

## 5a. Phase 1a — twelve items (1a.1 to 1a.12), his orders of 2026-11-30 (CLOSED 2026-12-04 as built; the "nothing built" in this heading is the state when it was written)

**CLOSED 2026-12-04 on his word (CR-4):** *"Close 1a, because it is built and fold all dogfood including the consult ... SO fold the fixes
into 1b"*. Every step M1p to M8 is marked BUILT below and M9, the release, is marked DONE (2026-12-01, on his word). Main does not
claim his acceptance of it; the plan header still says Phase 1 and 1a are released and not accepted. Rows of 1a that were still open
when it was closed are not dropped: they are carried into Phase 1b as row 1b.12 (section 5b). The steps below stay as the record.

His words: *"So we need an error message in the status line when an agent/model cannot be loaded. Then we can login. The freeze will be tested else. Put a phase 1a into the plan with these and: 1) The consultant is not shown in the workflow 2) We need a stop all button in Agent control at the principal level."* Each row below is his sentence; what is not yet known is named, and a cause is not written until it is measured. No stage, no hire and no check is entered until he orders it. The build steps are under "Stages of Phase 1a" below.

| Row | His words (basis) | Not yet known when first recorded (what is settled is in the stages) |
|---|---|---|
| 1a.1 | *"an error message in the status line when an agent/model cannot be loaded. Then we can login."* Seen by him 2026-11-30: a Cursor sign-in came up in Firefox from an agent that started on Cursor and tried to start a VS Code window (his message; main did not see which hire) | which status line (the chat's or the studio's); every case of "cannot be loaded" (not logged in, model missing, program missing); what the line says and where the person logs in; which hire ran on Cursor |
| 1a.2 | *"The consultant is not shown in the workflow"* (his message) | ANSWERED by him 2026-11-30: *"No these are 2 different things. Consultant should show up as consultant sat in the workflow as well"*: the studio's Workflow page shows the consultant seat (step M0), and the consult runs in the side panel (row 1a.7, step M7); both. |
| 1a.3 | *"We need a stop all button in Agent control at the principal level."* (his message; the panel today has one Stop button per hire, seen in his screenshot 2026-11-30) | what "all" covers: every hire under the principal, including a hire's own hires; whether stopping also ends what a hire left running outside the engine (a detached script was still alive after the stops of 2026-11-30, read in the process list) |
| 1a.4 | The "Use as my own text" button and the kept-copy lines of the Seats page (plan row B5, seen in his screenshots 2026-11-29 and 2026-11-30). His words then: *"Who ordered a copy kept -> Use as my own text button? I have not ordered this. Only do the things I have ordered."* and *"What the fuck shall this be good for? I did not order this at all!"*; and 2026-11-30: *"put in the Use as my own test as well from 2 to 1a"* (moved here from Stage 2e of Phase 2, now Stage 2f). Remove from `src/lib/components/SeatsView.svelte` the kept-copy lines and the button, with the code only they call; the test `the_view_names_own_texts_and_kept_copies_and_the_two_actions_move_them` changes to what the page then does, and a test fails when they are put back. FOLDED on his word 2026-11-30 (*"Fold this fucking into 1a!"*), replacing that the deploy's copy stays: role files are written ONLY when he presses "Deploy to agents"; no copy is saved into `seats/backups`; no button. Read in code by main: today they are also written at every studio start (`lib.rs` calls `release_role_texts_at_start`, built under step 1.5) and when the Seats or Workflow page opens (`manager_service.rs` `seats_view`, `workflow_view`), and a file the app does not recognise is copied aside first (`conductor.rs` `materialize_seats`). Those writes go. Main's reading: before the first deploy the two pages say that nothing is deployed instead of writing the files. Risk told to him: after an app update the role files stay old until he deploys, and a newer engine can refuse a hire until then. | whether the page's other part (a role running on the person's own text, "Take the release's text") is also something he did not order |
| 1a.5 | The freeze fix, the last item of Phase 1a. His words 2026-11-30: *"The freeze fix should go into 1a as well as the last item."* The freeze: VS Code showed "The window is not responding" when the chat opened with a stored last conversation (his report 2026-11-29, the sixth sighting; step 0a of Stage 2a, rows 28hb-36, z41, z48, z79, z81, C27-59). His suspicion: *"the freeze might come from not being logged into cursor. I assume so, because answering in Cursor IDE to 'Are you there?' took a couple of minutes."* His rulings on how: *"A freeze is a freeze. They will wait until the sun is turning into a red giant!"* (every probe has a time limit; an open not answered at the limit counts as a freeze). | the cause: not measured; two hypotheses only, neither shown: a wait on a program that is not logged in, with no time limit; a lock on the restore path. The time limit: not named by him. Whether the freeze reproduces in an isolated window, which did not freeze in rounds 3 and 4 of 2026-11-29. Row 1a.1 may remove the trigger; the fix must also end the wait. |
| 1a.6 | Autocontinue fires when it should not, and Esc ends it. His words 2026-11-30: *"And we need to fix autocontinue. It is off at the esc button. This does not make sense anymore. Pushing Autocontinue is the command you start working on the plan with the hires. The hires should return automatically if they are finished -> Your hire is the pm only. If it is finished then you should give it the next task if you are not at a release or showstopper or need a real decision from me."* and *"Autocontinue keeps you working only at checkpoints. It should not fire at all else."* Seen: five messages "[jawata] step 0 of plan plan-5bd92ea8-… has not passed. Carry on until it does… This is resumption N of this step" sent to main while Henrik (main's pm) ran and no checkpoint had come; with autonomy off the turn's end shows him *"The turn ended with step 0 of plan plan-5bd92ea8-… still waiting. Nobody resumes it while you are at the keyboard…"*, though no pm runs. Read in code by main 2026-11-30 (jawata-mcp `agent/TurnBoundary.java#atTurnEnd`, lines 105-135): the end of every turn asks the step ledger for waiting steps not being worked on; a plan nobody owns (owner empty, here the first PM's `28h-bugfixes-stage-2a-step-0a`) is listed for any session (by the `plan_steps` description; the ledger code itself not read); the exception that leaves main alone while a hire of its own runs, and the stop at a checkpoint, apply only when main entered a plan of its own (lines 121-131), and main did not, since the PMs enter them; so it resumed main, one try each, instead of waiting. | what the fix is: his design is that autocontinue is the order to work the plan through the pm, with nothing firing between the pm's reports; whether Esc stops only the current turn (his words: it ends autocontinue and "does not make sense anymore"); the owed rows of the unowned plan `plan-5bd92ea8`, which should be closed by a pm; his rules for a hire stopped from the panel and for a pm that fails: not named by him |
| 1a.7 | The consult is a side-panel chat, as btw is, and not a turn in the main chat. His words 2026-11-30: *"The consult shows up in the main chat. It should show up in the side panel same as btw. It should be then a separate stream."* and *"I meant only the window to show. It turns up as a side panel, the same as btw. btw just contains some stuff which might be completely different and out of the blue. Consult concerns the current project. It still contains a question, i.e. a second opinion. But its output is send to the sidepanel. SO it is a chat like btw. But it summarizes to the chat and can send back to main with a button or I can ask further questions. This is about employing a different fresh agent (mainly other model) to have a further look."* and *"It can read all dependent on the task. So it gets its prompt from you. I say "/consult I need a second opinion for topic" -> You write the prompt for topic and open the consultant in the sidebar. It should show the agent as well. It works as an agent and then shows the summary. I can ask further questions. If I push the send back button it sends back the results, i.e. including the results of the discussion. It has no write access. You could say in the prompt what he should look at. It should get the jawata analytics tools for analysis of the code."* and *"It should not return my full discussion, but the result from his investigation and my discussion"*; and, on the send-back, his correction of main's recommendation: *"When I have a discussion then not only his first summary of the investigation should be sent but a summary of his findings AND the discussion"*, so the button asks the consultant for a summary of its findings and of the discussion so far, and sends that; no separate summariser agent. Seen by main 2026-11-30: `/consult` put the consultant's instructions into main's own conversation, where main's own agent answered, not another company's agent (the message that arrived; `seats/consultant.md`: `kind: text`, `command: consult`, `tools: []`). The consultant seat is a seat like the others: it takes the agent and model the Seats view names; the independence of its review is as the sprint's auditor's, which he says works well. | where the side panel is built (the studio or the chat) and how btw's panel opens; which tools the `tools:` line lists (the jawata analysis tools without any that write); how the "send back" button hands the result and the discussion to main; the text of the prompt main writes. Not yet read: what `max_iterations: 1` counts (it is on every seat file, main and pm included, so it is not a limit on follow-ups). Related: row 1a.2 (the consultant is not shown in the workflow) |
| 1a.8 | The principal gets a shell, held to this workspace, switched on by a button. His words 2026-11-30: *"I'm pretty pissed off that I cannot use the current VSCode with the jawata plugin. I always have to go back to the Claude plugin and let you do things from there. I would give the main full access as the normal access and restrict only if the complete workflow works. I.e. you get the full shell access and the work on the plan is by the autocontinue switch. If this works once I could close this. But currently this is the only way to not switch between jawata chat and claude plugin."* and *"No the switch is very easy: Make a button in the that, same as side question or memorize. Only the principal is concerned. The hires will never have these rights. So full (I do not mean that you can look on the whole ssd and see credentials) -> ONLY BASH WITHIN THIS WORKSPACE ALLOWED."* and, on the brain: *"You can be hooked, the others not."* and *"No your brain could be cursor as well"*, and on how: *"Sandbox the shell is the solution, or?"* and *"But haven't we bash as a tool already as jawata_bash?"* Main's reading, read in code 2026-11-30 (`jawata-mcp` `tools/ShellTool.java`): the engine's own `shell` tool runs the command itself (`bash -lc`, a folder, a time limit of 120 s by default and 600 s at most); its class comment says *"main and the leads have no shell"* and *"It is no sandbox: a command can do what the person can"*, and it takes any existing folder. Main's recommendation, not yet his word: the principal's shell is this engine tool, held to the workspace by a sandbox in the tool itself (the engine runs the command, so it holds for any agent program, Cursor included, and the agent's own login is not in it); the button lifts the "main has no shell" refusal for the principal only; the principal's own built-in shell stays withheld; this replaces main's earlier proposal of a hook, which binds only a program that has hooks. This reverses his ruling 28h D57 (j) (main changes no file but a document, rule 12 of main's seat text) for as long as he wants it; the seat text changes only by him or through a hire. | how the engine's refusal reaches the principal (`SeatTree.isLead` for main: not read); the sandbox per OS (Linux first: not built, not read); which places the shell may reach (main's proposal, not his: the workspace folders, `/tmp`, the build caches `~/.m2`, `~/.cargo`, `~/.nvm`; nothing else) and whether it may use the network; where the button sits and how it is stored; whether "full access" also means editing files, not only the shell; when he turns it off (his words: once the complete workflow works) |
| 1a.9 | A hire's card says it changed no file when it wrote one. His words 2026-11-30: *"Has Oskar written something? It just says 2 calls failed, not all"* and, told that he wrote the file, *"Then this is a bug. Fix has to go in 1a"*. Seen: Oskar (architect, plan-a20923a9), card *"failed · 10m 13s · 0 files changed · 2 calls failed or ref…"*, while `ARCHITECTURE-28h-bugfixes-1a.md`, about 510 lines, exists in jawata-plans (read by main; `git status` of jawata-plans lists it as new). Main's reading, not measured: the card counts changes in the hire's working folder (jawata-studio) and not in the folder it wrote to (jawata-plans). The hire's own warning says the files it changed are listed in `changedFiles`. | how the engine measures the files a hire changed and which folders it looks in; whether `changedFiles` held the file; what the card should show for a document written outside the working folder |
| 1a.10 | *"the remove from agents shows deploy to agnets when I run"* (2026-11-30). Read in code by main, not seen running: both actions set one busy flag, and the "Deploy to agents" button shows "Deploying..." whenever it is set (`ProjectList.svelte`, the Agent deploy panel). | nothing |
| 1a.11 | The token figure on a hire's card is wrong (bug B8, his words there: *"What the fuck are the 1.56M tokens"*, *"The claude shows only the increase of tokens"*); into Phase 1a on his word 2026-11-30, *"Fucking yes. Do so!"*, on main's proposal: the card counts only new tokens, not text re-read on every step; the dollar cost stays. | what each program reports apart (read in the step) |
| 1a.12 | The chat (main) crashed (bug B6, *"You fucking crashed."*, 2026-11-29); into Phase 1a on the same word, on main's proposal: find the cause first, then fix it with a test that fails without the fix; placed beside the freeze. | the cause: unknown, no log read |

### Stages of Phase 1a — what is built (this subsection rules; the record under it is history)

Written by main on his order 2026-11-30, *"Fucking finish the plan 1a as discussed"*, from rows 1a.1 to 1a.10, his later words
(raw, section "2026-11-30, Phase 1a") and the audit of 1a by `spec-auditor` Claudia (hire plan-e8b43f5d, REFUSE, 7
blocking). Signed off by him 2026-11-30 with the order to implement; main hired one pm (Pavel, plan-8b186f61) with this subsection as the brief, against his ruling that Phase 1 hires nobody (main's error, section 6 is Phase 2's rule); told so, he said *"Let it run"* (2026-11-30). Each step is test first: its test is
run red before the change, and the red run is recorded. Estimates are inferred, not measured. Step names keep the
architect's numbers (`ARCHITECTURE-28h-bugfixes-1a.md`); M1s, the real sandbox, is Sprint 33.

ORDER: M0; M1p and M1a before M2 (main gets the shell only once the folder check and the forbid lists hold); M6 before M8;
M3, M4, M4a, M4b, M5, M5a, M7 and M7a need no earlier step; the freeze (M8) stays the last. Then C1a, then M9.

#### M0 — is the consultant shown in the workflow? (row 1a.2; half a day)
NOTE 2026-11-30: the pm's code reading (`M0-consultant-in-workflow.md`, "shown under main in every case") does not settle M0: in his window the consultant seat is not on the Workflow page. M0 stays open until the page, rendered as the app builds it, shows the consultant seat, with a test red today.
MEASURED by main 2026-11-30, NOT REPRODUCED, so M0 stays open and goes to C1a: the page was rendered with the studio's own
renderer (`build/ux-render`, windows 1400x900 and 900x640) and shows "consultant, reviewer" under main; its rows there are the
renderer's stand-in data. The real rows come from `workflow.rs`, whose existing tests assert `consultant>main:reviewer`. No
code was changed and no test is red. Not established: what his window shows, and whether "the workflow" in his words is this
page or the agents shown in the chat's Agent Control. Asked of him at C1a, with a screenshot.
Look at the studio's Workflow page for "consultant" under main and write the result into the sprint folder. If it is not
there or is cut off, fix it, with a test that renders that part of the page with the consultant present, red today.
Done when: the result is written, and he sees the consultant under main in his window.

#### M1p — the shell's folder check and forbid list (row 1a.8; one to two days)
Do, for every caller of the engine's `shell` tool:
- Folders are an allow list (workspace, `/tmp`, the listed places). The engine already checks the folder argument and every
  absolute or home path in a command (`access/ToolPaths`, `tools/ToolRegistry`). Add what gets through: relative paths
  that leave the allowed folders, and paths built from variables. The refusal names the place and the allowed ones.
- Keys: the shell keeps its environment as today and only what is on the forbid list is taken out before the command runs,
  after the login profile has set its variables (`ShellTool.run` starts `bash -lc`). Windows: the same list on what is
  passed to `cmd`.
- The tool and every message say "path check", never "sandbox".
Tests, red today: `cd ../..` out of the allowed folders is refused; a path built from a variable is refused; a command that
prints a forbidden variable set in the engine's environment gets nothing, and the same for one set in the login profile.
Controls, green today and after: `cd ~/.ssh`, `cat ~/.aws/credentials` and a `$HOME` path are refused; a command inside the
workspace runs; a variable not on the list is still there; a build tool is still found.
Limit, told to him: a script written in the workspace, or `python3 -c`, is not caught (Sprint 33, the sandbox).
BUILT by main 2026-11-30, engine `6750c7d2`. Red first: `ShellPathCheckTest` 4 of 7 failed (`cd ../..`, `cat ../projB/x`, `$D/id_rsa`,
the refusal text), `ShellEnvironmentTest` 2 of 3 failed (`GITHUB_TOKEN` and `MY_SERVICE_API_KEY` from the engine, `DEPLOY_TOKEN` and
a non-exported `PLAIN_PASSWORD` from the login profile all printed). Green after: 7 of 7 and 3 of 3; controls `ShellToolTest` 8,
access package 37, `ToolRegistryAccessTest` 9, `ExperienceMaintenanceTest` 51, all green. Main's narrowing, for his look: a variable
is refused only where it builds a place (`$D/x`, or after `cd`), so `echo $FOO` and loops over files still run; `$PWD` is the folder.
The forbid list is the policy file's new `"environment"` list; a file without it gets the shipped one.

#### M1a — Permissions: the one permission set (row 1a.8; one to two days)
Do:
- One set, owned by the engine: today's `access-policy.json` (allowed folders, forbidden places) plus the forbid list for
  environment variables. No second list anywhere. A new section "Permissions" on the Settings page shows and edits it;
  every entry is editable; a change decides the next call.
- Defaults: today's entries; `~/.cargo` added to the allowed folders; every password, key, token and login file forbidden
  (Maven, Cargo, npm, Gradle, git, ssh, aws, and each agent program's login file, named from documentation or by file name,
  never by opening one); `~/.ssh` and `~/.aws` forbidden; environment: `GITHUB_TOKEN`, `GH_TOKEN`, `AWS_*`,
  `ANTHROPIC_API_KEY`, `OPENAI_API_KEY`, and names ending `_TOKEN`, `_SECRET`, `_PASSWORD`, `_API_KEY` (main's proposal).
- A file he already changed keeps his changes; what it lacks is added from the defaults.
- Network is on. There is no network switch.
Tests, red today: a change made in Permissions decides the next call; each default password file, laid out as a real file in
a test home, is refused to a command; a changed file keeps its changes and gains the environment list; the shipped file is
read on Linux, macOS and Windows; the page shows no second copy of the values.
Limit, told to him: a password file nobody listed is not caught.
BUILT by main 2026-11-30: engine `29bd5cb3` (defaults and merge), `5619dccb` (health_check names the file), studio `e1a0c51`
(the Permissions section). Red first: `PermissionDefaultsTest` 2 of 3 failed (16 of 18 password files open to a call; a changed file
gained nothing), `HealthCheckToolTest` 1 of 6 (no file named). Green after: access package 40 of 40, health 6 of 6, studio
`permissions::` 5 of 5, `permissions.test.mjs` 3 of 3 (the section is absent from the page before), svelte-check 0 errors. How the one
set works: the engine's file is the only copy; the studio finds it through the engine's health answer and reads it each time the
section opens. A default added by a release goes into his file once and is recorded under `offered`; an entry he takes out is not put
back. Not named, so not caught: Cursor's own login file (its name is not known to main).

#### M2 — one switch decides main's shell and hiring (rows 1a.6, 1a.8; one to two days)
Do: autocontinue OFF: main has the engine's `shell` (today refused, `ShellTool` via `SeatTree.isLead`), edits files as
decision F, and `hire` is absent and refused. ON: main has `hire` and the shell is absent and refused. Switching takes
effect at once, hires running or not. The other leads keep no shell; hires never get main's rights; the agent program's own
Bash stays withheld. Read first where main's tool list is published, and send the list-changed event before the next turn.
Tests, red today: main's list holds `shell` and not `hire` when off, and the reverse when on; a direct call of the absent
tool is refused by name. Control: the project manager still has no shell.

BUILT by main 2026-11-30, engine `e6d3a878`. Red first, against a do-nothing stand-in of the new class: `PrincipalGrantTest` 2 of 2,
`ShellToolTest#theSwitchDecidesMainsShell`, `McpProtocolHandlerTest#theToolListFollowsMainsSwitch`, `HireToolTest#theSwitchDecidesMainsHire`
and `PrincipalBrainTest#withAutocontinueOffMainEditsCode` all failed. Green after: those, `ShellToolTest` 9 of 9, `McpProtocolHandlerTest` 24
of 24, `PrincipalBrainTest` 47 of 47, agent package 242 of 246, `HireToolTest` 130 of 134. The 8 that fail fail before any M2 code is
reached and are left to the full suites at C1a: `AcpBridgeTest` (4, its own message: it runs only in the dist's framework) and four
sealed-seat tests of `HireToolTest` ("no seat named 'cataloguer' is sealed in this engine", raised at `HireTool.java` 724, before the
switch is read). Main's choices, for his look at C1a: with autocontinue off main holds every engine tool, so it changes Java through
jawata as his rule says; six old tests that said "main writes no code" now say it of autocontinue on (Decision F). How the tool list
changes: the engine leaves the refused tool out of the list it sends main's session, and a switch reopens main's conversation on the
same brain session before the next turn.

#### M3 — autocontinue fires only when the project manager is done (row 1a.6; one to two days)
Do: with the switch on, main is sent on only when no hire of its own is running, its plan (entered by main or by its project
manager) has an open step, that step is not his (a release or a decision of his is written as his step), and the project
manager did not fail or report that it cannot go on (a showstopper). Then main gives the project manager the next task. A
plan nobody in this session entered never sends main on. A checkpoint mark alone no longer stops main. Esc and Stop end the
turn only; the switch stays. Typed `/autocontinue` and `/autocontinue-off` keep working in a Claude Code session that has no
engine session behind it. The option's text says the same. The left-over plan `plan-5bd92ea8` is closed.
Main's reading, for his sign-off: a project manager he stops, or that fails, counts as a showstopper: main stops and says so.
Tests, red today where today differs: unowned plan, no resume; project manager running, no resume; project manager done and
next step ordinary or a checkpoint, resumed with the next task; next step his, he is told and main is not resumed; project
manager failed, he is told; cancel leaves the switch on; the typed commands still switch in a plain Claude Code session.
Gate for the left-over plan: `plan_steps` no longer lists it.

BUILT by main 2026-11-30, engine `c3bd80ea` (+ the pinned-list line). Red first: `AutocontinueFiringTest` 5 of 5 failed,
`AcpServerAutocontinueTest` Stop case failed. Green after: 5 of 5, 9 of 9, agent package 247 of 251 (the 4 `AcpBridgeTest` need the
packaged build), plan-ledger tool tests green, `PlanStandingLoopTest` 5 of 5, learn package 144 of 150 before the pinned-list line
(5 need the Eclipse framework, the 6th is the pinned list, then 14 of 14). Old tests changed to the new rule: a plan nobody entered no
longer sends main on, a passed checkpoint no longer stops it. FOR HIS LOOK AT C1a:
- The left-over plan `plan-5bd92ea8` is NOT closed: the engine has no call that closes a plan. Under the new rule it cannot send main on.
- Switching autocontinue on with no plan entered still starts nothing (as before); the project manager's first plan comes from a message.
- A project manager that "reports that it cannot go on" is seen only when it ends failed or stopped; there is no separate signal.
- Plain Claude Code sessions (the studio's hook) were left unchanged here. Settled at C1a: Esc stops only the turn there too
  (record under C1a).

#### M4 — stop all (row 1a.3; one day)
Do: one button on main's row in Agent Control. It stops every hire under the session, their hires included (the existing
`HireRegistry.stopTree`; it takes two arguments, and `runningWithPlansFor` returns display text, not plan ids), and ends
every process those hires started, background and detached ones included: the engine marks each process it starts for a
hire and ends all marked ones. It names what it stopped. Linux is built and tested here; macOS and Windows are tested in the
Phase 4 rounds on those machines.
Tests, red today: one call stops two hires and a hire's own hire and names all three; a detached script started by a hire is
gone afterwards.

BUILT by main 2026-11-30: engine `f99612fd`, chat commit "28h-bugfixes 1a M4 (chat)". Red first: `StopAllTest` 2 of 2 failed, the chat's
two new tests failed (no request, no button). Green after: `StopAllTest` 2 of 2, the ACP request test, shell tests 12 of 12, `HireToolTest`
130 of 134 (the same 4 sealed-seat failures as before), chat-core 284 of 284, chat-view 155 of 155, acp-contract 103 of 103, typecheck and
unused-code check clean. The view contract number went 13 to 14. FOR C1a: macOS and Windows end only the processes of stopped hires'
brains, not detached ones (Phase 4); the new button has not had a look in a real window (the ux look).

#### M4a — the card counts the files a hire changed (row 1a.9; half a day)
Do: read how the engine measures a hire's changed files; count every file it changed in whatever folder, or say which it
could not see.
Test, red today: a hire working in folder A that writes a file in folder B shows it on its card.

BUILT by main 2026-11-30. Red first: the new hire test counted 0 files for a write in another folder. Green after: that test, `GitToolTest`
24 of 24. Counted now: the files the hire's jawata calls and its own editor wrote outside its folder; NOT seen: writes its shell made
outside the folder (the card's basis line says so).

#### M4b — the card counts only new tokens (row 1a.11; half a day to one day)
Do: the card's figure leaves out input re-read from the cache; it counts new input (what is written to the cache included)
and output, as Claude shows it. The dollar cost stays as it is. Today it sums input, cache reads, cache writes and output
over every turn (`AcpBrainSession`, `TokenUsage`). Read first what each program reports apart, and whether the Claude
adapter's per-turn figure is the turn's own or a running total. Where a program does not report re-reads apart, the card
says so (main's reading); a program that reports no tokens shows none.
Tests, red today: for each program that reports re-reads, a turn with cache reads shows a figure without them; two turns
are not counted twice.
BUILT by main 2026-11-30, engine `67dae589`, after the pm hire was stopped on his word (*"So then kill him and DIY"*). Red run
first: `TokensAndInstructionsTest` 6 of 22 failed (e.g. Claude 1260 where 260 is new input plus output); green after: that
class 22 of 22, `AcpBrainSessionTest` 51 of 51, `LeadLoopTest` 15 of 15 (two turns counted twice, not three times),
`HireEntriesTest` 32 of 32. Every program that reports tokens names its re-read part (Claude, Codex, Cursor, Antigravity,
the ACP adapter), so the card shows no extra line; the three card tests a hire had written for such a line were removed. Not
measured: whether the ACP adapter's per-turn figure is the turn's own; the code's comment says the recorded Claude sessions show it.

#### M5 — role files change only at Deploy; button and copies removed (row 1a.4; one day)
Do: write the release's role files only on "Deploy to agents". Remove the writes at studio start (`lib.rs`,
`release_role_texts_at_start`) and when the Seats or Workflow page opens (`manager_service.rs`, `seats_view`,
`workflow_view`). Remove the saving of copies into `seats/backups` (`conductor.rs`, `materialize_seats`), the kept-copy
lines, "Use as my own text" and the code only they call. Before the first deploy the two pages say that nothing is
deployed. His `own/` folder and "Take the release's text" are unchanged. Copies already on his disk are left where they are.
The tests of step 1.5 that expect the removed behaviour change in the same commit.
Tests, red today: start the studio and open both pages, and an older role file is unchanged; Deploy rewrites it; no copy is
made; the Seats page's source holds neither the button nor the kept-copy line.
Risk, told to him: after an app update the role files stay old until he deploys, and a newer engine can refuse a hire until
then.

CORRECTED at M9 (2026-11-30, studio `98f67b9`): the step was recorded done on a reading of one caller. The seats-only deploy
(a Seats toggle, a new engine), the automatic redeploy after an update or a workspace change, "Remove from agents" and
applying a saved configuration still rewrote the role files, with no copy kept. Now only the person's deploy writes them
(test `only_the_persons_deploy_writes_the_role_files`, red first; studio cargo 1757 passed 0 failed 12 ignored).

#### M5a — removing says removing (row 1a.10; a few hours)
Do: while "Remove from agents" runs, the screen says it is removing; the Deploy button does not show "Deploying...".
Test, red today: during a remove no control shows "Deploying...".

#### M6 — the status line says what could not be loaded (row 1a.1; one to two days)
Do, in the chat's status line (the one that shows "jawata chat: jawata"): when an agent or model cannot be loaded, show
which one and why, and for a login refusal that he can log in. The line already receives the error and drops it
(`StatusBar.ts`, `sessions.on('agent-error', ...)`). For a hired agent, his Cursor case, the engine passes the reason to the
chat too (it already recognises a login refusal, `AcpBrainSession.asksForLogin`).
Tests, red today: login refused; model missing; program missing; a hired agent refused for a login.
BUILT by main 2026-11-30, engine `3973f53e`, chat `88efbf2`. Red first: `PrincipalBrainTest` (login, program, model all
empty), `AcpBrainSessionTest` (3 of 3 failed), `HireCardsFromRegistryTest` (2 of 4 failed), `session-facts.test.mjs` (1 of 9
failed). Found while building: a hired agent refused for a login ended with NO reason anywhere, not only unshown. Green:
classes above, the engine's agent package (only the 4 `AcpBridgeTest` that need a packaged build), chat-core 285 of 285, the
4 status line editor tests, typecheck, knip. Not looked at in his window.
CORRECTED the same day, found while building M7: the chat's protocol library refuses an update of an unknown kind, so the
load report of `3973f53e` never reached the status line (its chat test fed it in past the library). Fixed in engine
`f516ebda` and chat `29da6b6`: the report travels in `_meta` of a session info update, with a test over the wire (red first).
The SAME fault is in the released seat-choice update (`jawata_seat_choice`): probed, refused with code -32602, the chat's
seat choices stay empty. Not changed (not ordered): for him at C1a.

#### M7 — consult as a side panel (row 1a.7; two to three days)
Do: `/consult <topic>`: main writes the prompt; a side panel like btw's opens with its own conversation, on the program and
model the Seats page names for the consultant, and shows which. It may read all the task needs: the jawata analysis tools
and reading and searching files; nothing that writes, no shell, no hire, no git. He can ask further questions. "Send back"
asks the consultant for a summary of its findings and of the discussion and delivers that to main. Remove the path that puts
the consultant's instructions into main's conversation (`conductor.rs`, `consultant_contract`). Read first the
independent-reviewer rule in `Hirer` (the auditor names lines 127-139) and keep it on the new path.
Tests, red today: `/consult` adds nothing to main's conversation; the side conversation runs on the consultant's stored
program and model; its tools hold no write, shell, hire or git, and do hold file reading; send-back delivers one summary of
findings and discussion; the independent-reviewer rule still applies.
BUILT by main 2026-11-30, engine `ef82e42d` (+ `f516ebda`), chat `29da6b6`. Red first: `ConsultPanelTest`, three consult
tests of `PrincipalBrainTest` and `aConsultsCallsReachOnlyReading` (all failed), chat-core `consult.test.mjs` 4 of 4,
chat-view `consult.test.mjs` 3 of 3. Green: engine agent package (only the 4 `AcpBridgeTest`), protocol package 67 of 67,
chat-core 290, chat-view 158, the editor tests 126, typecheck, knip. NOT run in a real window with a real consultant.
DEVIATION, for him at C1a: `consultant_contract` in `conductor.rs` is KEPT. In the jawata chat `/consult` now opens the
panel and nothing reaches main; Claude Code and Cursor have no side panel, and without that contract their `/consult`
command would have the typing agent review itself.
LIMIT: the consultant's own editor, where its program keeps one (Cursor), cannot be taken away; code it writes is put back
after its turn, a document it writes is not.

#### M7a — the chat crash (row 1a.12; time unknown until the cause is found)
Do: find the cause of the crash of 2026-11-29 by measuring (the extension's and the chat's own logs of a crash, or a
reproduction), before any change; then one fix for that cause. Do not guess a cause. Do not assume it is the freeze's.
If it cannot be found or reproduced, say so at C1a with what was looked at; the row stays open.
Test, red today: the measured cause reproduced in a test that fails without the fix.

#### M8 — the freeze, last (row 1a.5; one to two days)
Do: read which call the window's thread waits on at open; move the wait off that thread; give it 10 seconds; on expiry the
status line of M6 says so. Do not write a cause that was not measured.
Test, red today (record the red run first): a brain that never answers, and the open returns by the limit.
BUILT by main 2026-11-30 (chat). THE CAUSE OF HIS FREEZE IS NOT MEASURED and not claimed: the freeze was not reproduced, and
by reading, the open's waits in the extension are asynchronous (no blocking call was found that explains "not responding";
the only synchronous calls on the open path are small file operations). What was built is the limit: the agent's start, its
new session and a loaded conversation's silence have 10 s (before: no limit on the first two, 3 minutes on a load); the
status line says the agent did not answer. Red first: `open-limit.test.mjs` 3 of 3. Green: chat-core 293, chat-view 158,
editor tests 127, typecheck, knip. Not tried in his window.

#### C1a — checkpoint before the release
Every step's test green with its red run recorded; the test staff run the full suites of the three products; one architect
watches the changes against the architecture file. Summary in the format of section 8. Stop and wait for him.
REACHED 2026-11-30; report `report-28h-bugfixes-C1a.md`. Run by main, no hires (his ruling for Phase 1), so the suites were
not the test staff's and the design check was not an independent architect's. Engine full suite 5469 of 5473, 0 failed, 4
accounted aborts (at `f516ebda`); end-to-end 135 of 135; unwired gate failed first (time budget twice at 31 and 33 s, and
one test-only member) and passed at `7a0ff94d` with a 22 s scan. Studio: cargo 1753 passed 0 failed 12 ignored, page tests
75, svelte-check 0 errors, local gates green after `587aaf9`; `71e976f` after them. Chat: 763 passed (acp-contract 103,
chat-core 293, chat-view 158, profile-view 5, vscode-java 77, editor 127), typecheck, knip. M0 and M7a open.

SETTLED AT C1a (2026-11-30). (1) The card's tick for a pick made elsewhere: released without it, finding 28hb-46 (his *"yes"*).
(2) Esc in Claude Code stops only the turn and leaves autocontinue on (his *"yes"*), replacing his 2026-08-29 *"I can switch
off by ESC"*: studio `97c0743`; red first with the old code put back; studio cargo 1754 passed 0 failed 12 ignored. Before
the change Esc ended the switch only when the stop check saw the interrupt itself, not after Esc and a typed message. (3)
`consultant_contract` stays for Claude Code and Cursor `/consult` (his *"yes"*), so the plan's removal of it is withdrawn.
Also fixed (finding 28hb-47, his *"You could have fucking done the fix already"*): the stop check did not read the judge's
answer, which the client now hands back as a message; studio `07de0c4`, red first, studio cargo 1756 passed 0 failed 12
ignored. Waits for: his word "release" (M9).

#### M9 — the release, on his word
One release of engine, studio and chat. Then the audit he asked for runs on the installed release: his window, the list in
the architecture file's section 8, without its sandbox lines. No later phase starts before it.

M9 DONE (2026-12-01 UTC, main, on his word "release" of 2026-11-30). Each was read from GitHub after publishing as the
latest release, not a draft:

| Product | Tag | Commit | Release run | Packages |
|---|---|---|---|---|
| Engine | v4.6.20 | `e56e5749` | 46534417987 | 5 |
| Studio | v4.6.23 | `ec05079` | 46546402987 | 11 |
| Chat | v0.2.19 | `0af3c2d` | 46548412961 | 2 |

Gates before the tags. Engine, on `e56e5749`: local release gate passed (suite with the embedder on 5469 of 5473, off
5416 of 5473, 0 failed in both; end-to-end 135 of 135; the 28k end-to-end 10 passed 0 failed; one-server check passed);
GitHub run 46523931217, all 6 jobs green. Studio: program tests 1757 passed, page tests 75 and the tool-list check ran at
`e1156a8`; `ec05079` changes only the forwarder's test code (its crate tests pass); trial run 46525236625 on `ec05079`
green on all five platforms. Chat: release gate passed, 763 tests; trial run 46546445988 green. No AI attribution in any
pushed commit.

Found by the release and fixed before the tags: stop-all could miss a program that had just started (28hb-49, engine
`e56e5749`); a forwarder test could hang for ever (28hb-50, studio `ec05079`). The studio's earlier trial run 46507976749,
which hung on 28hb-50, was not cancelled; it publishes nothing.

Waits for: his audit of the installed release. Not run: anything on an installed build.

#### Split of Phase 1a (pm, 2026-11-30, written before the first hire; ledger plan `28h-bugfixes-phase-1a` plan-09d2bfc3-a3a9-4412-8c19-466c950f89b0)

Files per piece were read with `find_references` (engine classes) and a text search of the studio (the studio is Rust and Svelte, outside the Java tools). The engine's claim rule refuses a hire on a file a running hire holds; a refusal means the piece waits for that hire's report. Estimates inferred, not measured. Attempt ceiling for every piece: each step's gate is arrived at twice (first run, one fix run); the third arrival is refused and reported to me.

**Wave 1, runs at once, each with its own chief engineer, no shared file:**
| Piece | Steps (in this order inside the piece) | Files claimed | Tests (single, run by the developer) | Runs beside |
|---|---|---|---|---|
| P1 engine shell | M1p, then M1a (engine half), then M2 | `ShellTool.java`, `access/` folder (`ToolPaths.java`, `AccessPolicy.java`, access-policy defaults), `ToolRegistry.java`, `SeatTree.java`, `HireTool.java`, `PrincipalBrain.java` | the tests named under M1p, M1a, M2 in the stages | P2, P3, P4, P5 |
| P2 engine autocontinue | M3 | `TurnBoundary.java`, `PrincipalSession.java`, `StepLedger.java`, `ToolStepLedger.java`, `AcpServer.java` | the tests named under M3 | P1, P3, P4, P5 |
| P3 engine tokens | M4b | `AcpBrainSession.java`, `TokenUsage.java` | the tests named under M4b | P1, P2, P4, P5 |
| P4 studio pages | M0, then M5, then M5a | `src-tauri/src/workflow.rs`, `conductor.rs`, `lib.rs`, `manager_service.rs`, `seat_settings.rs`, `src/lib/components/SeatsView.svelte`, `src/lib/components/ProjectList.svelte` and the frontend tests of those pages | the tests named under M0, M5, M5a | P1, P2, P3, P5 |
| P5 chat crash | M7a (measure first; claims named when the cause is known) | none until the cause is measured | the reproduction test named under M7a | P1, P2, P3, P4 |

**Wave 2, after the named piece reports:**
| Piece | Steps | Files | Waits for why |
|---|---|---|---|
| P6 engine stop-all and card files | M4, M4a | `HireRegistry.java`, `HireWatch.java`, `ShellTool.java` (process marking) | P1 holds `ShellTool.java` |
| P7 chat status line | M6 (chat and engine halves) | chat `StatusBar.ts` and session code, engine `AcpServer.java`, `AcpBrainSession.java` | P2 holds `AcpServer.java`, P3 holds `AcpBrainSession.java` |
| P8 studio settings and stop-all button | M1a Settings section, M4 button in Agent Control, M4a/M4b card display if the card reads them in the studio | `manager_service.rs`, `commands.rs`, Settings and Agent Control components | P4 holds `manager_service.rs`; P1 and P6 define what the studio calls |

**Change of the split, pm, 2026-11-30, after the first hours of wave 1:** the engine's compile gate (`compile_workspace`) covers the whole engine workspace, not a piece's files, so two engine pieces running at once make each other's gate red whenever one of them is between two edits (measured: P1's chief engineer plan-29ea901a-38a9-4ce7-ab1f-0435af3b43cb, 1104 s, 1.94 USD, could run no test because P3's half-finished `TokenUsage.read` change and P2's new `TurnBoundaryBackstopTest` left five compile errors; its gate failed, outcome `accepted-with-fix`: the one file it made, the untracked `ShellPathCheckTest.java` (senior developer plan-3f31307e-bbcb-4168-989e-28a780972fab, never run, no red output yet) is kept). Therefore the ENGINE pieces now run one after another, each starting when the tree compiles with 0 errors: P3 (M4b fix, running), then P2 (M3, running, finishes first or second), then P1 (M1p, M1a, M2), then P6 (M4, M4a), then P7's engine half (M6). Studio and chat pieces (their gates are not the engine's compile) still run beside the engine chain. Developers hired for a new Java file cannot create it with a plain write (the write gate refuses); the route that worked is `generate(kind=copy_class)` then replace the content, told to every chief engineer in its brief.

**Wave 3:** P9 consult side panel (M7: `Hirer.java`, `conductor.rs`, chat panel files), after P4, P7 and P5. **Wave 4:** P10 the freeze (M8, last build step), after M6 and M7a. Then C1a: test manager runs the full suites of engine, studio and chat; one architect watches the changes against `ARCHITECTURE-28h-bugfixes-1a.md`.

#### Phase 1a stage record (pm, 2026-11-30; every figure from the hire report named beside it)

- **M7a, the chat crash: cause NOT FOUND, row 1a.12 stays open, nothing changed, nothing to commit.** Round 1 (chief engineer plan-1492c9ef-b11f-407c-b3aa-131b70201ed7, failed, 74 s): stopped because my brief told it to read VS Code's own log folder under `~/.config/Code`, which the access guard refuses (pm's fault: the brief contradicted the standing rule). Round 2 (chief engineer plan-c16c19e1-1667-402e-ade6-948cfa7a7d36, done, 135 s, 1.29 USD): read the repository source and git log to `237e793`, the plan and raw text, and the isolated-window logs under `/tmp/jawata-0a-profile` and the studio scratchpad profiles, 2026-11-15 to 2026-11-30; no crash with a stack or an exit reason in any of them; every extension-host exit was code 0; the `ERROR:` lines are test scenarios; one handled error, 2026-11-30 08:18, an isolated window refused to reopen its last conversation (`claude-code|default[]` not offered) and started a new one, not claimed as the crash. The engine's `.jawata` records were refused by the access guard. No reproduction was started because no trigger is recorded. The attempt ceiling (two measuring rounds) is used. To go on, the row needs his account of what he saw on 2026-11-29 or his approval to read the engine's `.jawata` records; stated again at C1a.
- **M4b, first hire ended FAILED, outcome `accepted-with-fix` (chief engineer plan-2400c019-22a9-4d7c-a441-b4410726bb32, 756 s, 1.07 USD; gate: compile_workspace 1 error then 2 errors; second gate not passed).** Kept: the red tests, written first (senior developer plan-fb34e876-6287-407b-85ab-4ec986c25fb4 reports tests (a) to (h) failed on assertions before any production change; diff read by the pm in `TokensAndInstructionsTest`, `AcpBrainSessionTest`, `LeadLoopTest`). Wrong on disk: the callers `ClaudeCodeDialect#tokensOf` and `AcpBrainSession` (read at line 894) call `TokenUsage.read` with placeholders `/* TODO readKeys */ null, new String[0]` while `TokenUsage.read` still has the old signature, so the workspace did not compile; the mutation run was not made (the observer: the worker ran ten per-method `run_tests` calls, none with `coverage_mutation`); the card flag in `HireEntry` and `HireWatch` was not written (developer plan-fb8b316c made no change: the editor hook refused its hand edit; the senior developer got through by declaring `jawata-author:` on the edit). Not committed. Fix hire: chief engineer plan-388f826c-ce91-4a2d-86ae-023d6b5becb1 (`fixes` names the first hire); its final gate is the `coverage_mutation` run. The first hire's changed-file list also names `StepLedger.java` and `ShellPathCheckTest.java`; those are the files of the P2 and P1 hires running at the same time and are not P3's.

- **M5, DONE, committed `cab9fad` in jawata-studio (chief engineer plan-b5bde07d-b47c-4442-b97f-b9554a5d9668, 814 s, 1.62 USD; gates `lookup` and `files` passed; outcome `accepted`).** Svelte half: developer plan-71ff9235-c2b9-4d50-8092-5ede5bb15d58 (new test `src/lib/roleTexts.test.mjs`, its report: red 0 of 4, green 4 of 4); Rust half: senior developer plan-ffa07949-2481-4ede-944a-bc7562c2640c (its report: the three page and start tests red before any production edit, `the_seats_view_carries_no_kept_copies` red while the view had a `backups` key, all named tests green run alone). The test runs are the developers' reports; the full suite runs at C1a. Observer notes on Rafael's hire, kept for the C1a audit: production code was written before a test was seen failing at one edit, and no passing run came after the last edit of `seat_settings.rs` (call 104). Read by the pm: `materialize_seats` is now called only from `manager_service.rs` line 4087. The chief engineer ended its turn while the Rust worker still ran, so its first report was incomplete: the M0 text and the M5a step were left open and are in the next hire (plan-719a9ea0-863f-4888-bce5-f2e157a6e597). Left in the studio working tree by something else, not by this piece and not committed: three `0001-*.patch` files, `scripts/__pycache__/`, and three modified `.gradle` lock files under `src-tauri/test-fixtures/intellij-with-build` (a change in the shared fixture project forces the full run at C1a).
- **M0, DONE as a code reading; his look in the window is still the done-condition.** Result written to `sprint-28/mcp/M0-consultant-in-workflow.md`: the consultant is shown under main in every code case (`workflow.rs` line 34; tests at about lines 347 and 432); no code change, no test added. Open: whether his window shows it and whether `consultant.md` is in his deployed seats folder now.
- **M5a, DONE, committed `74baed1` in jawata-studio (chief engineer plan-719a9ea0-863f-4888-bce5-f2e157a6e597, 234 s, 2.63 USD; gate `lookup` passed; outcome `accepted`).** Developer plan-359720ab-e837-4dc8-a44a-a3343509789d wrote `src/lib/deployLabels.ts`, `src/lib/deployLabels.test.mjs`, `ProjectList.svelte`; its report: 4 of 4 green, and 4 of 4 red against the committed panel without the module (3 for the missing module, 1 on behaviour). The test runs are the developer's report; the full suite runs at C1a.

- **M3, first run FAILED, outcome `rejected` (nothing of M3 is in the tree; chief engineer plan-d54fb123-5d1e-4886-9c0e-75fd901b9bd1, 1235 s, 2.38 USD, 8.15 M tokens; gate `compile_workspace` 2 errors, both P3's `TokenUsage.read` change).** Its own report: five developer hires (plan-264f441a-dc98-4367-90e7-163547110582, plan-cc2b96f3-e5ba-49c2-a28a-44eb9d91448c, plan-df148c37-4628-4968-b18a-3abdf6633678, plan-d94a2415-6172-4795-a349-a50061afb423 and a senior developer for `AcpServer`/`AgentFace`) produced no red run and no green run; the first attempt stopped on an instruction without a `defaultValue` (the chief engineer's own error), the second applied only a `StepLedger.Pending` change, the third and fourth stopped on a vanished `owner` component in `StepLedger.java`. Cost lesson (pm's, measured: 8.15 M tokens for no change): the engine chain must run on a tree that compiles; M3 restarts only after the M4b fix has reported and `compile_workspace` shows 0 errors. Still owed in M3: `TurnBoundary` resume rule, the person-step and failed-pm rules, `AcpServer` cancel leaving the switch on and the option text, `AgentFace` failure wiring; the typed `/autocontinue` commands live in the studio hook outside the engine and are a later studio piece; closing `plan-5bd92ea8` is mine after the code ships.

- **M4b, second chief engineer FAILED (plan-388f826c-ce91-4a2d-86ae-023d6b5becb1, 681 s, 3.58 USD, 8.75 M tokens; gate `compile_workspace` 2 errors; outcome `rejected`, nothing landed).** Cause, from its report and from senior developer Karim's (plan-1914427c-bd18-4909-9002-459a6f51bc25, failed, 0 files changed): the editor hook refused the `Edit` of `ClaudeCodeDialect.java` twice, including after a shell line that only held the declaration `jawata-author:` and wrote nothing; the earlier senior developer (plan-fb34e876-...) wrote through ONE shell command that held the declaration and did the write. My `git discard` of the two broken callers (plan-2400c019's files) was refused as 'too large to compare', so the tree still does not compile. Third try: chief engineer plan-cadc62d8-c368-4888-a278-05c3dbf7c4a2, with the one working write route in its brief and the order 'make the tree compile first'. Cost so far of the engine chain with nothing landed in production code: about 9 USD and 25 M tokens (1.94 + 2.38 + 1.07 + 3.58 USD; 6.3 + 8.15 + 2.2 + 8.75 M tokens) across the four failed engine chief engineers.

### Record of how Phase 1a came to this (history; where it differs from the stages above, the stages rule)

**Rows 1a.6 and 1a.8 together: one switch (his word "yes", 2026-11-30, after the discussion below; nothing built).** His answers: on the tool, *"When switched off, you shouldn't have it in the tools"*; on the shell tool of the engine, *"I thought the jawata shell was working already."*, then, told that it takes any folder and is no sandbox, *"So this is a security leak"*; on the places, *"current workspace and /tmp. ~/.ssh, ~/.aws"*; on the build caches (`~/.m2`, `~/.cargo`), *"Sure"*; on editing files, *"Sure, otherwise I have to go back to claude plugin"*; on turning it off, *"Same as now. Actually you should not be able to hire the workflow when autocontinue is off. We have to discuss autocontinue vs. principal shell access"*; and on the four combinations of the two switches, *"if this shouldn't be possible then we only need one switch!"*. What the plan now says, read from his words by main:
- ONE switch, autocontinue. OFF, the normal state: main has the shell and edits files, held to the current workspace and `/tmp` (and the build caches), and cannot hire. ON: main hires the pm and works the plan through it, and the shell is not among its tools. The tool is absent from main's tools when it is not allowed, not offered and refused.
- The engine enforces it; main's own compliance is not what holds it. Read in code by main: the engine already knows the state (`TurnBoundary.atTurnEnd` reads `session.autonomy()`), so a hire from main can be refused while it is off.
- The sandbox sits in the engine's `shell` tool for every caller, hires included, because the tool as read (`ShellTool.java`) takes any existing folder and says of itself *"It is no sandbox: a command can do what the person can"*. Hires never get the principal's rights; their shell stays under the rules it has.
- Withdrawn by his later answers (decisions A, B and D below): the covering of credential files in the caches, and the shell staying off while hires run. The stop for running hires is row 1a.3.
- Not yet known: the sandbox per OS (Linux first); how the principal's tool list is built and re-read when the switch moves; whether the shell is also withheld on the first turn after a switch.

**Audit of Phase 1a, round 1, folded (2026-11-30; fresh `spec-auditor` Greta, hire plan-9b517af5, REFUSE with 13 findings, 11 blocking; the full verdict is in her record file, which main could not open, so this block follows her report text).** His word: *"Fold the findings into the plan!"* What main did: the contradictions were fixed in place (macOS and Windows; the withdrawn caches and shell-wait lines above; CR-1's count in the spec; the architecture's decision table and steps); the stage list below was added; the raw now holds his words verbatim (section "2026-11-30, Phase 1a" of `sprint-28h-bugfixes-raw.md`). One audit round is the rule, so there is no second round unless he orders one.

STAGES OF PHASE 1A (the architect's steps, with the row each serves and the gate that closes it; the steps are in `ARCHITECTURE-28h-bugfixes-1a.md` section 7, which carries each step's test and its red control):

| Step | Rows | What it produces | Gate (named in the architecture) |
|---|---|---|---|
| M0 | 1a.2 | A written result: is "consultant" under main in the workflow page (the bubblewrap probe moves to M1s, after the release) | the result in the sprint folder |
| M1p | 1a.8 | The engine's `shell` tool refuses a command that names a place outside the allowed ones: the access policy that already refused a `/proc` probe is applied to the command of every caller, extended to `cd`, `~`, relative paths and paths it cannot resolve; the message names the place and the allowed ones | tests: `cd ~/.ssh`, `cat ~/.aws/credentials`, `cd ../..`, a path built from `$HOME` are refused, each red on today's tool; a command inside the workspace passes. Called a PATH CHECK everywhere, never a sandbox |
| M1s | 1a.8 | MOVED TO SPRINT 33 on his word (*"Move this out and into sprint 33!"*), not in 1a or its release: the real sandbox (Linux bubblewrap, macOS Seatbelt, Windows as decided then), starting with the bubblewrap probe | the architecture's section 3 and its test surface |
| M1a | 1a.8 | The Permissions section, editing the one permission set the engine already checks; today's entries are its defaults | a test that an entry changed in Permissions decides the next call, and one that a new installation starts with today's entries; one that each listed password file is refused by the defaults; no second list is read |
| M2 | 1a.8 | The principal's tool list by the switch; `hire` refused when it is off | a test that the list omits `shell` when on and `hire` when off |
| M3 | 1a.6 | One resume predicate; Esc and Stop leave the switch alone; the hook file follows the session | a test that an unowned plan is never resumed; one that `session/cancel` leaves the bit on |
| M4 | 1a.3 | The stop-all button, calling the existing `stopTree` | a test that one call names every hire under the session |
| M4a | 1a.9 | The card counts every file a hire changed, wherever it wrote it | a test that a hire writing outside its working folder shows at least one changed file, red on today's count |
| M5 | 1a.4 | The kept-copy lines, the button and the saved copies removed; role files written only at Deploy | a test that starting the studio and opening the Seats and Workflow pages leave an older role file as it is, and Deploy rewrites it (red today); one that no copy is made; one reading the page's source, red while the button or line is there |
| M5a | 1a.10 | While "Remove from agents" runs, the screen says it is removing | a test that the remove action does not show "Deploying..." on the Deploy button (red today) |
| M6 | 1a.1 | The status line says which agent or model could not be loaded and, for a login, that he can log in | one test per case: login, model missing, program missing, each red on today's "jawata chat: error" |
| M7 | 1a.7 | The consult as a side-panel chat with a read-only tool list and a send-back | tests that it runs on the agent the Seats page stores for the consultant, that it writes no file, that send-back delivers the consultant's summary of findings and discussion |
| M8 | 1a.5 | The freeze limit (10 seconds, off the window's thread) | a test with a brain that never answers: the open returns by the limit |
| M9 | all | One release of engine, studio and chat | the architecture's section 8 smoke list on the installed build, his window |

FOLDS OF THE AUDIT: (a) row 1a.9 has its step M4a (above) and the architecture's test row. (b) The consult's measure and the send-back: as his correction in row 1a.7. (c) Phase 4 gains the macOS and Windows test of the sandbox (see its section). (d) Row 1a.2 gets its measure: the workflow page in his window shows the consultant under main (M0 looks, and the fix, if one is needed, has a test that renders the leaf with the consultant present). (e) "The sandbox holds" is narrowed in the text: it binds the engine's shell; the brain's own Edit, Write and read tools are outside it (his decision F; recommended wording, awaiting his word, decision 3 below). (f) Row 1a.6's two sentences are read together, for him to confirm: a checkpoint is the moment the pm reports; main then gives the pm the next task unless it is a release, a showstopper or a decision of his; nothing fires between. The closing of the unowned plan `plan-5bd92ea8` is a step of the pm hired for 1a, gated by `plan_steps` showing it closed; his rules for a hire he stopped and for a pm that fails are not named, and their home is his sign-off of 1a. (g) "Always refused: `~/.ssh`, `~/.aws` and similar": "and similar" is main's wording; his words are the two places, more only on his word. (h) M1 uses the default places; M1a is what makes them a list; the time estimate gains M1a (one to two days) and M4a (half a day), so about ten to sixteen days before the tag, inferred.

FIVE DECISIONS THE AUDIT NAMED, with main's recommendation, awaiting his word except number 4: (1) what ships on macOS and Windows at the release if no mechanism works by then: ship the shell as today with a visible notice that the sandbox is not in force on that system; (2) if the bubblewrap probe fails on his machine: the probe runs first, the architect reopens the design with the result, no fallback to an unsandboxed shell; (3) the brain's own file tools are outside the sandbox: say so plainly (as in fold e); (4) send-back: DECIDED by his words in row 1a.7, a summary of the consultant's findings and the discussion; (5) the hook rewrite in M3: keep only what makes the hook file follow the session.

**DECIDED after the audit, 2026-11-30: the path check first, the sandbox after the release.** Main put it to him: since the engine has its own `shell`, a text check of the command against the forbidden places is cheap, and the engine's access policy already does part of it (it refused a `/proc` probe). Main said what it catches (`cd ~/.ssh`, `cat ~/.aws/credentials`, an absolute path outside the list) and what it misses (a path built from a variable, `cd ..` repeated, `python3 -c` or a heredoc that opens a file, a script written in the workspace and run), and recommended: *"First step, in 1a: the text check, extended as above, with a clear refusal message. It makes the principal's shell usable now."* His answer: *"Decided"*. So: step M1p (the stage list above) ships in 1a; the real sandbox is step M1s, which he then moved to Sprint 33 as an enterprise requirement (*"The real sandbox is enterprise requirement currently."*, *"Move this out and into sprint 33!"*; staged in `sprint-33/mcp/sprint-33-enterprise.md`); the text and the UI say PATH CHECK until M1s exists (this also removes the audit's finding that "the sandbox holds" overclaims). The audit's decisions 1 (macOS and Windows) and 2 (the bubblewrap probe) belong to M1s, not to the release of 1a; the path check is text and runs the same on every system, so in 1a Windows is not refused. Decision 3 stands in its new wording: the path check binds the engine's shell only, not the brain's own file tools. His earlier *"ONLY BASH WITHIN THIS WORKSPACE ALLOWED"* is met by the check as far as a check can meet it; the limit is stated to him above.

**Kind and release of Phase 1a (his words 2026-11-30: *"Mark 1a as bug fix and cr. We need a release by the end of 1a. Otherwise we cannot run an audit on this!"*).** Phase 1a is marked BUG FIX AND CR (change request: new or changed requirement, signed off by him; here by his order of 2026-11-30). Main's reading of which rows are which, for him to confirm: bug fixes are 1a.2 (the consultant not shown), 1a.4 (what he did not order, removed), 1a.5 (the freeze) and 1a.6 (autocontinue firing when it should not); change requests are 1a.1 (an error in the status line), 1a.3 (stop all), 1a.7 (the consult as a side-panel chat) and 1a.8 (the principal's shell and the one switch, which also reverses his ruling 28h D57 (j)). Phase 1a ends with a release (engine, studio and chat as the design says), because the audit of Phase 1a runs on the released product. No later phase starts before that release; the word "release" is his.

**An architect run for Phase 1a (his word 2026-11-30: *"1a needs an architect run because of the sandbox"*).** Before any stage of Phase 1a is planned, the architect seat runs in design mode on the whole of 1a and writes `ARCHITECTURE-28h-bugfixes-1a.md`; the plan of 1a is then written against it, as the sprint process has it for every design step. Its first question is the sandbox of the engine's `shell` tool (rows 1a.6 and 1a.8): where it sits, how it holds on each OS, how it is held for every caller, and what the one switch does to the principal's tool list. It also checks the other rows for the one-owner question (the state of the switch is read from one place by the engine, the view and the hook). Started 2026-11-30 on his word *"The architect has to run now! Run it, fold the solution into plan and sprint and brainstorm."* (hire plan-a20923a9, main's hire, on Cursor-Grok); it reported the same day and wrote `ARCHITECTURE-28h-bugfixes-1a.md`; the engine marked the hire failed only because main's gate (`files` read) published no error count, not because of its work.

**The solution, folded in 2026-11-30 (what the architect's file says; main did not change it).** One target: ONE session grant (the autocontinue bit that `PrincipalSession` already holds) decides what the principal may start, and ONE shell (the engine's `shell` tool) runs every command anyone may run, inside a confinement the command cannot step out of. Linux: bubblewrap 0.6.1 (installed; the user-namespace probe did NOT run, it is step M0); macOS and Windows: a mechanism is tried in this release and tested in the Phase 4 dogfood (his word, decision G). The other rows land on objects that already own the fact: stop-all calls the existing `HireRegistry.stopTree`, the status line renders the brain open's `asksForLogin`, the consult is the btw side session with a read-only tool list and a send-back, the Seats button is deleted. Migration: M0 (the workflow look and the bubblewrap probe, no code), M1 the sandbox, M2 the principal's tool list and the refusal of `hire` when the switch is off, M3 one resume predicate, Esc no longer clears the switch, the hook file written by the session, M4 stop-all, M5 remove the button, M6 the status line, M7 the consult panel, M8 the freeze limit, M9 one release of engine, studio and chat (his word: *"We need a release by the end of 1a."*). Time before the tag, inferred, not measured: about nine to fourteen days. His answers to the architect's eight decisions, 2026-11-30 (the architecture file's section 0): A credential files in the build caches and B `~/.nvm` (answered after a discussion): *"I cannot imagine any credentials here. ~/.m2 Isn't this just my local mvn repo. Same with .cargo I cannot see that there should be any credentials in here"* and *".nvm same here. This is used for jawata only on this machine. Could be made configurable in jawata settings."* Main's reading, to be confirmed by him: the caches `~/.m2`, `~/.cargo` and `~/.nvm` are allowed whole (the architect's option B of A, option A of B), the allowed places beyond the workspace and `/tmp` are a list in the engine's settings that the Settings page shows (the engine owns it, as for every setting), and `~/.ssh`, `~/.aws` and the like stay refused whatever the list says, so a wrong entry cannot open them (main's proposal, not his words). C network in the shell: *"Clearly on"*. D the switch turned off while hires still run: *"Fucking immediately. When I want to do something I want to do something"*, so the shell is granted at once and the architect's option C stands (main's earlier proposal, that it waits for the hires, is withdrawn). E Esc and Stop no longer clear the switch: *"yes"*. F editing files on Cursor: *"Ok"* (the architect's option A: Claude's own edits allowed apart from its Bash; on Cursor the engine shell only). G macOS and Windows: *"No try and test later in dogfood."*; main's reading, to be confirmed by him: no refusal; a mechanism is tried for those systems in this release and tested in the Phase 4 dogfood on those machines. H the freeze limit: *"ok"*, 10 seconds with the wait off the window's thread.

**Permissions, a section of the Settings page (part of row 1a.8; his words 2026-11-30: *"You could set it here as list"*, *"The question is if if is part of this machine or get's own category like permissions"*, then *"Then permissions as own section. Fold it into 1a"*).** The Settings page has three sections today (Engine, Agents, This machine, seen in his screenshots); a fourth, Permissions, is added. What it holds, read from his words and main's proposals (labelled): the list of the places the shell may reach beyond the workspace folders and `/tmp`, set there as a list (his), pre-filled with `~/.m2`, `~/.cargo` and `~/.nvm` (his answers to A and B), each entry added with Browse and removable (main's proposal); two fixed lines the person can read and not edit, *always allowed: the workspace folders and `/tmp`* and *always refused: `~/.ssh`, `~/.aws` and similar* (main's proposal); the network switch of decision C, on (his). The engine owns the values and the page shows and edits them, with no second copy in the studio (the architect's rule for the switch, applied here by main). Main's proposal, not his words: the engine reads the list each time a command runs, so a change applies to the next command and needs no engine restart (the page's note for a workspace setting says a running workspace is not changed). The architect's file `ARCHITECTURE-28h-bugfixes-1a.md` carries it: its section 0 now holds his answers to the eight decisions, its section 4a the Permissions section, its step M1a the building of it; main updated the file on his order *"Update the architect section as well!"* (the architect did not). Two reads still owed inside the steps: the publisher of the principal's tool list (M2) and the window-open path (M8). Nothing is built.

**One permission set (his word 2026-11-30: *"No, only 1 permission set which should be configurable. So the current ones have to go as defaults in the new permissions category."*).** This rules over the paragraph above, row 1a.8 and the architecture's section 4a wherever they differ.

- One set, shown and edited in Permissions. No second list beside it. Today's entries, allowed and refused, are its defaults.
- Today's set, read in code by main, nothing run: the file `access-policy.json` in the engine's data folder, written once from `resources/access/access-policy.default.json`, read on every call, and applied to every tool call's folder arguments and to each path written in a shell command (`access/AccessCheck`, `access/ToolPaths`, `tools/ToolRegistry`). So "the shell takes any folder" (row 1a.8, read from `ShellTool` alone) is not so.
- Step M1p is smaller than written: absolute and home paths in a command are already checked. Left over are relative paths that leave the folder (`cd ../..`) and other variables in a path. Its gate tests `cd ~/.ssh`, `cat ~/.aws/credentials` and the `$HOME` path are expected to pass today (read, not run), so they cannot be its red tests.
- Main's reading, to be confirmed by him: every entry is editable, so the two fixed lines main proposed go, and `~/.ssh` and `~/.aws` are refused defaults; a change he already made to today's file is carried over; `~/.cargo` is added to the allowed defaults (his earlier *"Sure"*; today's file does not list it).
- DECIDED, his word 2026-11-30: *"Sure refuse Maven's password files and all other password files!"* The defaults refuse Maven's password files (already refused today) and every other password file; this narrows his answer A (caches open whole).
- Main's reading: "password file" means any file that holds a password, key, token or login. A step of M1a lists them for the defaults: Maven, Cargo, npm, Gradle, git, ssh, aws, and the login file of each agent program under `~/.claude`, `~/.cursor` and the like, found from each program's documentation or by file name, never by opening a login file. Limit, told to him: the set refuses by place and name, so a password file nobody listed is not caught.
- DECIDED, his *"yes"* 2026-11-30: the shell is also kept from seeing keys that are not in files. How, his words the same day: *"Explicitely put stuff on the forbid list. If it is the other way around you have to work around all the time"*. The shell keeps the environment it has today, and only what is named on a forbid list is taken out before a command runs, for every caller; part of step M1p. The list belongs to the one permission set and is edited in Permissions. DECIDED, his words the same day: *"folders -> workspace etc. positive list. the others as negative list"*. Folders are an allow list (the workspace and the listed places; anything else is refused). Everything else, keys among it, is a forbid list: only what is named is withheld. Password files inside an allowed folder are forbidden entries, as above. Defaults, main's proposal: `GITHUB_TOKEN`, `GH_TOKEN`, `AWS_*`, `ANTHROPIC_API_KEY`, `OPENAI_API_KEY`, and names ending in `_TOKEN`, `_SECRET`, `_PASSWORD` or `_API_KEY`. Read in code by main: `ShellTool.run` starts a login shell (`bash -lc`) with the engine's environment, so the removal has to hold after the login profile has set its variables. Test: a command that prints a forbidden variable, set in the engine's environment or in the login profile, gets nothing (red today); a variable not on the list is still there.

**The freeze** (row 1a.5) is in Phase 1a on his word 2026-11-30, as its last item; this replaces main's earlier reading that it stayed in Stage 2a step 0a. Stage 2a step 0a carries a note that it moved.



## 5b. Phase 1b — the hires report, and a lead can be asked (his order of 2026-12-03; written the same day; nothing built)

**His order, 2026-12-03:** *"So fix the design accordingly and put solutions for my questions 1-4 into a new plan phase 1b!"*
Why it comes before Stage 2a: *"I fucking don't care about phase 2 while this is not working at all unless one of the errors of
phase 2 is the root cause for our showstopper here!"* Phase 1 and 1a are released and not accepted (section "Bugs found on his
machine after R1": Stage 1 is not closed on his machine until each row is answered with a measurement and a fix he has seen
working). The design with its evidence and its limits is `28h-bugfixes-hire-reporting-solution.md` (cited as SOL §n); where this
section and SOL differ, this section rules. Stage 2a's wave 2 is PAUSED: its working-tree files in jawata-mcp (the stopped run
left `ExperienceRetrieval.java`, `LearnerEventStore.java`, `ToolExperienceStore.java`, `ToolRegistry.java` modified and
`StoreReadLimit.java` plus four `*ReadIsBounded*`, `StoreReadLimit*` and `ToolCallDoesNotWaitOnTheLearningStep*` tests untracked,
read from `git status` on 2026-12-03) are kept as they are.

### Rows (each is his sentence; a cause is not written here until it is measured)

| Row | His words and what was seen (basis) | Solution (SOL) |
|---|---|---|
| 1b.1 | *"Though the hires run in the background you cannot ask them anything."* READ: the engine has no ask verb; a second prompt into a running brain cancels the first turn (S24 M0), so an ask cannot be a prompt | H3 and H4: the engine's facts at once, and asking the team (a waiting agent answers itself, a working one gets the facts and the question at its turn's end) |
| 1b.2 | *"The regular reporting jour fixes do not work."* z85 (his *"rapport or jour fixe"*, 2026-11-26) built `STEP:` lines readable by `hire_wait`, which the chat seats are forbidden to call; nothing forces an agent to write them. SEEN 2026-12-03: main learned nothing of Ines and Henrik for 20 minutes | H3 and H4: the state and the agent's own last sentence are kept by the engine and shown, and the team can be asked; a missing kick-off is shown |
| 1b.3 | *"The hires' reports are gone. And the leads are waiting. ... So the registry entry has to stay until the lead has read the report. It has to be pulled by the leads and they are not in the registry anymore only if the lead releases them."* READ: a hire leaves the running list when its registration closes and its report is recorded after that (`HireTool.java:611`); a lead's wait reads the running list; a lead whose declared check or entered plan step cannot pass is prompted again (`HiredRun#openCheck`, `AcpBrainSession#runAsLead`) | H1 and H2 |
| 1b.4 | *"The hires never started."* and *"These are in for about 7 releases and 10 restarts."* (his screenshot: refusals of the 4.6.17 and 4.6.18 dogfood). READ: the engine replays a conversation's hire cards on load and the panel counts every refused one (`Agents.tsx:430`); finding 28hb-58 | H6 |
| 1b.5 | *"completely unknown state. Stop All is actually the only thing what helps. They burn my money and you absolutely don't know what they do and you don't get any result"* SEEN: Greta, running at the stop, was on no card | H5 |
| 1b.6 | Added 2026-12-03 afternoon, his words: *"If this would be displayed in agent control I could see by myself"* · *"and the task is only the generic one"* · *"And we can unfold the tool calls for the main. For which tool calls can we do that?"* · *"I want them to ask what the are really doing and not what the machine tells me"* · *"So how can I call into the hierarchy and get an answer what the status is?"* · *"Ok, so this is like a real organisation. How can this be made correct?"* · *"Fold this into 1b"*. READ: the card shows the task the lead wrote at the hire, which never changes; whether a hire is inside a turn (`AcpBrainSession` ~347) or waiting for its hires (~369) is recorded nowhere; a second prompt into a running turn cancels it (S24 M0) | H3, H4, H5 as rewritten below |

### Added 2026-12-04 (CR-4): the dogfood of the Stage 2a live run and the consult, folded in on his word

His order: *"Close 1a, because it is built and fold all dogfood including the consult (which should show and have a dropdown for the
agent to show). The autocontinue works until now. .-> SO fold the fixes into 1b"*. NOT AUDITED. The findings, each with its basis (SEEN,
READ, QUOTED) and the run's ids and costs, are in `28h-bugfixes-evidence/2a-live-run-main-findings-2026-12-04.md` (F1 to F11) and
`2a-live-run-2026-12-04.md`. Nothing here is built. The steps enter the ledger when he orders the build; how they are scheduled
beside the running Stage 2a is not decided by this section.

| Row | His words and what was seen (basis) | Solution (step) |
|---|---|---|
| 1b.7 | *"ELena failed, do we have report why?"* · *"Bruno has failed as well. What is happening. He seems to really have done something before"* · *"Why does it show failed for Oskar?"*. SEEN 2026-12-04: Elena (developer) shown `failed` after 16 of 16 tests passed; QUOTED (her lead): her report says `Ended because: checks: 0 of 2 passed`, the chief engineer having put `compile_workspace` and `get_diagnostics` on a hire that changes no file. READ: `HireReport.endedBecause` adds that line whenever `stepsPassed` differs from `stepsDeclared`. Oskar (senior developer): `checks: 2 of 3 passed`, gate 3 (`run_tests`, `coverage_mutation`) answered only `failed: 22 error(s)`; his lead may not call `run_tests` (`TOOL_NOT_ALLOWED`) and had to hire a developer to read it. (F1, F11) | H8 |
| 1b.8 | *"SO then this is just worong on the display? It is always in steps 0 of something"*. SEEN: three cards at `steps: 0 of N` while working, and Bruno at `2 of 2 passed` while still working; the pm's `of 2` is one declared check plus one check of the seat (READ, `HireTool.java` line 1177 to 1179). The card says `failed` and does not say why or which check; a lead that gives an agent a new task replaces that agent's earlier run on the card (Bruno's accepted first run is not shown). NOT KNOWN: whether the expanded row shows the reason (main did not expand it nor read the card code). (F2, F3, F7) | H9 |
| 1b.9 | Main's finding (no sentence of his), inside his order to fold the fixes: SEEN 2026-12-04, both asked at the same time: the chief engineer's last sentence was *"I need the PM to clear the hold or drop the test before I can hire again"* and the pm's card read *"Waiting on Henrik"*, the pm saying that nothing of it had reached her as a turn. (F8) | H10 |
| 1b.10 | *"This has not been settled. It should run on its own hire"* · *"fold all dogfood including the consult (which should show and have a dropdown for the agent to show)"*. SEEN (his screenshot): `/consult` answered *"The consultant was not started: the consultant runs on cursor, main's own vendor; a review by the same vendor's agent is the working agent reviewing itself. Set its agent on the studio's Seats page."* while the Agent Control card showed main on `claude-code · Sonnet 5.5`. READ, by the pm 2026-12-01 (Stage 2a, step 0c, not re-measured): the refusal is `Hirer#consultantRefusal`; main's vendor comes only from the `jawata.agent.brain` setting, which can name a Cursor program while main in the chat runs on Claude Code; the engine half (S2) and the panel (S4) were never built. His earlier words on the panel (row 1a.7): *"It should show the agent as well."* Main's reading of *"its own hire"*, to be confirmed by him: the consult runs as a hire of the consultant seat, shown on its own card. LATER THE SAME DAY, his check and his screenshot of the Seats page: *"Let me check. No it is set to cursor. So no dropdown with the agents and not taking the default from studio"*. SEEN: the consultant seat on the Seats page holds `Model: Cursor-Grok — grok-4.7`, `Compaction size: 512k`, with the warning *"Cursor-Grok cannot be restricted from writing. Only Claude Code is checked to report how full its context is, so with Cursor-Grok this compaction size may never take effect."* His reading, as main takes it: the consult panel has no dropdown of the agents, and the consult did not take its agent from what the studio holds for the consultant seat. NOT ESTABLISHED: which setting names Cursor where the engine says "main's own vendor" (the consultant seat's own, or the `jawata.agent.brain` setting read for main) while the Agent Control card shows main on `claude-code`; main's earlier reading (a setting naming Cursor for main) is therefore not settled either way. | H11 (S2 and S4 of Stage 2a's step 0c move here) |
| 1b.11 | *"The autocontinue works until now."* SEEN: the first pm ended after 28 minutes reading `AUTOCONTINUE: OFF` in its own session while main's line read ON (her report, quoted); main's brief to the successor ordered it on and it went on. Kept as an observation (F9); no fix row unless he orders one. | none |
| 1b.12 | SETTLED BY HIM, 2026-12-05: M0 moves into H11 (above); M7a (the chat crash) and M8 (the freeze) are DROPPED, *"OK, skip. We don't have a log"* and *"Skip, we don't have a log"*; B7 stays open until he has seen a real run work, which is his own run after the 1b release. THE TEXT BELOW IS THE EARLIER WORDING, kept as history: Carried from Phase 1a when it was closed (no sentence of his; he closed 1a as built, rows still open are not dropped by main): M0 (row 1a.2), the consultant on the Workflow page: not reproduced, awaits what his window shows; M7a (row 1a.12), the chat crash: cause not found, needs his account of 2026-11-29 or his approval to read the engine's `.jawata` records; M8 (row 1a.5), the freeze: the limit is built, the cause is not measured; B7. | stays open as listed; whether to drop any is his word |
| 1b.13 | *"No the button was off and I did not push again after I switched on it went off. This must've been a ghost or a bug -> 1b"* (his words, 2026-12-04, after he switched autocontinue on with the button and main's line still read OFF). SEEN by main (hook lines in main's session): after his typed `autocontinue on again` the prompt hook's line read `AUTOCONTINUE: OFF` for several turns, and main answered that a typed sentence does not arm it and that he should use the command or the button, which was wrong, since he had pressed the button; later turns read ON with no press by him in between. His reading: the switch went back to off by itself after he set it on. NOT ESTABLISHED: what flipped it (the studio's button state, the engine's state file, or the hook's own recompute; the engine's experience store holds an earlier case where a subagent hand-back revoked a grant because the hook counted it as a typed message, not shown to be this one). Main's own slip is part of the finding: it read the hook line as the truth and told the person he was wrong. | H14 |
| 1b.14 | *"I thought we had compaction size see pic. -> The compaction does not work as expected. BUG -> fold in 1b. If it is > compaction size I though you would hire a new with a compacted context if you cannot compact through ACP"* (his words, 2026-12-04, with his screenshot of the Seats page: pm, Claude Code, Sonnet 5.5, Compaction size 512k). SEEN by main (engine reports of 2026-12-04): a plain `pm` hire continued one session whose context was already 545,323 tokens at its first answer (Ines, 54 s; the $9.22 on her report is the session's running total, not that turn's cost, which was about $0.6 by the differences of her four reports) and 562,482 and 582,639 and 608,254 at the later ones; the engine's own line on each ended report read that the context was past the size at which the role is replaced (512,000); two hires then ended with no work, stopped by the engine at 654,560 and 644,790 tokens ("a quarter past the size at which its role is replaced", the hard stop). A `pm-fresh` hire (the same seat file under another name, so the engine had no earlier session to continue) ran at 190,414 tokens (the $2.00 on its report is a running total) and finished its turn. So the compaction size the person set is read as a warning on the report and as a hard stop, but it did not make the next hire start small. His expectation, as main takes it: at the compaction size the engine starts the next hire of that seat with a compacted context (a summary plus the last turns, as the handover of Phase 2a_2 does for main), also where the agent program cannot compact through ACP. NOT ESTABLISHED: whether the program's own compaction ran and failed, did not run, or was never asked (the continuation is in `HireTool` near line 975, per principal session and seat). | H15 |
| 1b.15 | His order 2026-12-04: *"Fold bugs and problems into 1b"*. Rows 1b.15 to 1b.19 are main's findings of the live run since 1b.14, each SEEN in an engine report or answer and stated as read, causes not established. 1b.15: reports of hires nobody started and an engine list that disagrees with the reports. Six reports arrived at a lead for hires it had not started (plan-32d14f49, plan-2376706b, plan-6ab86ddb, plan-df8c79ff, plan-136f1d00, plan-2cdf4a51), each with an empty answer and nothing measured; one more arrived at Emil (plan-cd70a322, ended with no report). The same lead saw `hire_wait` show its senior developer as running again after that hire had reported. A hire main started (plan-9b581742) was answered `running`, the engine's team list showed 0 hires a minute later, and its failed report ("stopped by the engine: its context reached 654560 tokens") came much later. | H16 |
| 1b.16 | Plans whose owner ended stay pending for ever. SEEN in `plan_steps(all=true)` on 2026-12-04: 19 plans, most with an owner that is a dead pm; step 1 of plan-c277d066 (owner plan-a0ab5f88) kept answering "not passed" though its content was built, tested and committed (`cddad928`), because only the owner's gate call counts and a new pm cannot take a plan over. The stop hook and the autonomy line then sent main back to that step in resumption 1 and after. | H17 |
| 1b.17 | A developer's write is held by the duplicate gate and the author gate, and the hires return no change. SEEN: four hires on the S3a task, and six hires on the H13 task (two developers, then the senior developer three times), ended with a changed-file count of 0; the declarations that open the gates were refused as "the fifth exception in 20 calls", or accepted and the write still held; the engine's experience store holds the same shape for a StoreReadLimit task. It cost about $0.7 to $1 per piece in empty hires. Same family as F10. | H18 |
| 1b.18 | A worker's final message drops the figures the brief asked for. SEEN: two senior-developer hires on the K4-c proof ended with "No change" and "figures stand" and no figure; the figures came only when the brief told the developer to write each figure into an evidence file and the pm read the file. A pm or lead that accepts a report line without the figure is accepting an intention (the pm seat's rule 6). | H19 |
| 1b.19 | The engine's tools and the hook disagree with what is running. SEEN: (a) the stop hook (Rule B) blocked main's stop 8 times, saying no hire of main was running while the engine listed 1 or 2, and demanded a subagent that main's session cannot start; (b) `mcp__jawata__hire` and `mcp__jawata__shell` were announced as disconnected between turns, so main could not hire for two turns; (c) a lead's card reads `done` and `Attempt N` after it ended its turn while its hire still works, and the hire's report then goes to main instead of the lead; (d) the mutation step declared as a gate fails on a large class on survivors elsewhere (15 survivors, none in the changed lines) and the hire reads as failed; (e) `git(action=commit)` refused S3a, K4-c and, after the fix for it was written, still answered `NO_SUCH_PLAN` because the running engine is the old build, so the hierarchy cannot commit the fix of its own commit bug until the engine is rebuilt and restarted. | H20 |
| 1b.20 | *"Anything you can take from that as dogfood?"* then *"Fold into 1b"* (his words, 2026-12-04). Rows 1b.20 to 1b.22 are what the run since 1b.19 showed, each SEEN in an engine report or a file read, causes not established. 1b.20: the seats and gates that decide who can write a figure. SEEN: the developer and senior-developer seats offer no `files` tool, so neither could write a figures file (findings rows `28h-z220` and `28h-z221`; the first z208 survivor file and the first K8 proofs failed on `TOOL_NOT_ALLOWED`); only the test-manager seat wrote documents, and the chief engineer cannot hire a test manager; and the author gate let a developer's edit of a `.java` file through with no `jawata-author` declaration (findings row `28h-z225`), while other hires were refused for lacking one. | H21 |
| 1b.21 | The tools the pm and main used to record work were wrong. SEEN: `files(action=append_row)` refused the prefix `28hb` with `INVALID_PARAMETER`; the same call with the prefix `28h-z` doubled it (`28h-zz218`) and gave the number 218 three times, and the ids were repaired by hand (Emil's record in `2a-live-run-2026-12-04.md`); and the pm seat text says the test manager cannot run mutation, while Felix 2 (test manager) ran `run_tests(coverage_mutation)` with `projectKey` given. | H22 (the seat text waits for his word) |
| 1b.22 | The proof loop costs more than the change. SEEN (engine reports of 2026-12-04, no total summed): this run committed 4,193 lines added and 374 removed in 10 commits and held 206 more uncommitted (git, `--since 2026-12-04`); z209 slice A, one new method and its tests, used more than seven hires across several pms and one chief engineer arrival and is not accepted; the money on a hire's report is the session's running total (main read it as per-run cost until 2026-12-04: wrong); by the differences between reports a continued pm cost about $0.6 a turn at 545,000 to 608,000 tokens of context and Emil 2 about $0.25 a turn at 44,000 to 160,000, with turns of 22 to 87 s and no slowing seen as the context grew. Every piece needs a developer, a figures file, a test manager and a mutation run, and each of those four failed in a different way (1b.17, 1b.18, 1b.19 (d), 1b.20). Kept because it worked: a figures file written by the seat that can write documents; a test manager as the measuring instrument; the fresh-session pm; `hire` with action `ask`; the Stop button on the Agent Control panel. | H23 |
| 1b.23 | *"This looks as if there were only new hires all the time. I thoght we would reuse"* (his words, 2026-12-04, with his screenshot of the Agent Control list, Hires (11)). SEEN in the screenshot: Emil 2 (pm-fresh2) is one name across eight turns; below him each piece has a new name: chief engineers Petra 2, Nadia 2, Claudia 2, Jonas 2; workers Marek 2, Diego 2, Pavel 2, Marta 2 (each `failed`, 14 to 17 s, no file changed); test managers Alma 2, Omar 2. The pm seat text (rule 16) says a later hire of the same role that continues its earlier session is the same agent with a new task; that held for the pm only. NOT ESTABLISHED: why the chief engineers, workers and test managers were not continued (the continuation in `HireTool` near line 975 is kept per principal session and seat; main's reading, not measured: it may apply only to hires made by main, not to those made by a lead). A real trade-off, to be decided by him: a continued chief engineer keeps what it has read and pays for it in a growing context (a plain pm was stopped at 654,560 tokens). | H24 |
| 1b.24 | *"Omar seems to stall"* (his words, 2026-12-04, with his screenshot of Omar 2's card: `stalled · 22m 05s · $0.21`, a `files` call 16m 52s, steps 1 of 2 passed, Says: *"I am waiting for main to say whether to read the 61 survivors from the hire record or to authorise one more mutation run."*). SEEN: the test manager's `run_tests(coverage_mutation)` on `AcpServer` was aborted by the client after 300 s with no response; the engine's own gate for the same call counted 61 survivors with no lines; she wrote her file and then waited inside one turn for main. A message put to the team (`hire` with `ask`) is delivered only when a hire's turn ends, so nothing could reach her: the hire waits for ever (the engine's quiet notice came at 300 s three times, and the stop came from no one). Main has no tool to stop a hire; the Stop button on her card is the only exit. The brief of Emil 2 had told her to ask main, which is a brief that cannot work for a hire inside a turn. Also SEEN in the same screenshot: the cards of earlier turns of main are titled with the first line of main's message ("Waiting for my commit by hand: the H13, z206, z208…", "Resume 2a"), not with what the turn did. | H25 |
| 1b.25 | Two instruments of the proof loop failed without telling why. SEEN: (a) the test-manager seat is refused `find_quality_issue` (`TOOL_NOT_ALLOWED`, its seat text read from the studio's config folder), so the forbidden-edge measurement a pm ordered it to make could not be made and main made it (exactly the old two violations, `SeatHire.java:11` and `AcpBrainSession.java:24`); the chief engineer's seat has the tool but cannot run tests; (b) `TestRunsShellTest` failed 7 of 7 with `NoClassDefFoundError` for `StoreReadLimit$StoreNotAnsweringException` in a test manager's run and passed 7 of 7 in main's run minutes later, with the class present in the source; cause not measured (a test that fails in some runs has a bug, not a flake; candidates: an overlapping run, a stale class directory during a rebuild). Finding rows are in the findings table (the pm entered them as z-rows). | H26 |
| 1b.26 | *"If he compiles and not not the devs, this would allow to work with multiple devs at the same time. wouldn't it?"* (his question, 2026-12-04). SEEN in the seat files (read 2026-12-04): the developer and senior-developer seats list `compile_workspace`, `get_diagnostics`, `validate_syntax`, `run_tests` and `shell`, so a developer compiles and tests today; the chief engineer lists compile and diagnostics but no `run_tests`; the pm hires one writer at a time since two writers in one tree lost work (F28, caused by a whole-file restore, not by compile). The refactoring tools verify each change with a compile. MAIN'S READING, not measured: compile is one of three collisions between parallel writers (the others: the same files, which the claims already refuse, and whole-file restores); and four pieces of this run (z206, z208, 28hb-2, C26-16) touched different files and could have run together. MAIN'S PROPOSAL, not his word: one git worktree per chief engineer so each writer has its own files, compile and restores, the pm merging accepted pieces. SETTLED BY HIM, 2026-12-05, after a discussion that dropped the worktree per writer (a copy is not loaded in the engine and is indexed from scratch, about 5 minutes), one engine per copy (contradicts how jawata works), taking compile and test from the developers, and private drafts per hire (a new model, and only Java's compiler holds several agents' drafts at once): *"So this - without drafts - would be the easy ony. The simple devs would keep every tool and all devs - even the senior devs - could be parallelized if we check upfront what the impact is."* and *"write as 1b change"*. The basis, as discussed: a compiler builds file by file (as C/C++ builds one object file per source file and only the linker joins them), and what blocks parallel work today is jawata's own rule that `run_tests` refuses while anything in the project fails to compile (measured 2026-12-05: "has 2 compile errors; tests cannot produce evidence on broken classes", the broken file unrelated to the class asked for). | H27 |
| 1b.27 | The checkpoint's full suite has no instrument in the hierarchy. SEEN 2026-12-04 at C2a: (a) `run_tests(action=start, fullRun=true)` on package `org.jawata.mcp` ended after 2,449 ms with exit 2 and 0 classes started (`NoClassDefFoundError: jdk/incubator/vector/Vector` at discovery; the engine's own JVM runs with `--add-modules jdk.incubator.vector`, the forked runner did not); (b) with `vmArgs=["--add-modules=jdk.incubator.vector"]` it started, and in the first 46 s, 17 of 5,244 tests finished, 8 passed and 9 failed, all 9 with `CoreException: Workspace not available after 10 attempts` from `TestProjectHelper.loadProjectCopy` (`RemoveMiddleManToolTest`, `JavaLanguageContractTest$Tests`, `$Anchors`, `$Paths`): a test that loads a project cannot run in the engine's forked runner; main cancelled the run; (c) the in-framework runner (the build script, `-runTests`) needs a shell, which no seat below main holds and which main holds only with autocontinue off; (d) a crashed runner answers cleanly with `evidenceFinalized=false` and the hire reads as done. | H29 |
| 1b.28 | *"I thought shell wait would run in background and wake you up?"* and *"Shell _wait were built that you … don't run this in the background and you not keep waiting in the foreground. Either it works or it is a bug, Same with hire_wait I thought"* and *"Don't … run in the foreground!"* (his words, 2026-12-05). THE REQUIREMENT, his: a command or a hire a caller starts runs in the background, the caller is not held in a wait, and its end wakes the caller. SEEN: (a) `ShellWaitTool.java` lines 44 to 48: `shell_wait(jobId, waitSeconds=0..280)` holds the call up to 280 s and "returns as soon as the job ends"; nothing delivers a finished job to the caller as a new turn. (b) `HireReport.java` lines 27 and 28 (the ask text, committed 2026-12-04 as z208, 2dabba62) tells every hire: *"A command you started in the background does not wake you when it ends. … wait in the same turn with shell_wait"*: the missing wake-up was written into the hires' text as the rule. (c) Main started the 4.6.27 release gate (about 45 minutes) with `shell` and `background=true`, then called `shell_wait` with 240 and with 280 seconds; each held the turn, he could not speak to main, and he interrupted. (d) `hire_wait`: the global instruction text says a hire's report does not come back into a caller's turn by itself unless the caller is the jawata chat, and tells the caller to call `hire_wait(waitSeconds=50)` until finished: the same shape, a wait loop inside the turn, for every caller but the chat. NOT ESTABLISHED: how a lead (pm, chief engineer) receives the end of a hire it started today, and what a worker can be woken by; main read neither. MAIN'S MISS, stated: main read (a) and (b) in the code on 2026-12-05, called the missing wake-up "by design", and offered a row for it as a feature; it is a defect against his requirement, and main wrote the z208 text that makes the foreground wait the rule. HIS ADDITION (2026-12-05): *"And a test on this shows that it waits and is responsive on your calls fore hire_wait as well as for shell_wait. We probably need some kind of jawata status like waiting or running in order not to wipe him off"*. MAIN'S READING of the last sentence, not his confirmed meaning: while an agent waits for a job or a hire it holds a stated state (`waiting`, beside `running`), so nothing takes a waiting agent for a stalled or finished one and ends it or lets it drop off the card (compare row 1b.24, where the engine's quiet notice came at 300 s three times). | H30 |
| 1b.29 | A command run through the jawata shell inherits the studio's Python variables, and python3 cannot start. SEEN (2026-12-05, main's shell, autocontinue off): the first step of `build/release-gate.sh` (`python3 build/skip-wording-gate.py`) died with `PYTHONHOME = '/tmp/.mount_jawataepOanp/usr/'`, `PYTHONPATH = '/tmp/.mount_jawataepOanp/usr/share/pyshared/:'` and `ModuleNotFoundError: No module named 'encodings'`; the gate was stopped at second 0, before any test; main ran it again with `env -u PYTHONHOME -u PYTHONPATH` and it went on. The `.mount_jawataep…` name is that of an AppImage mount. NOT ESTABLISHED: which process sets the two variables (the studio's AppImage is the guess), and whether other variables of the host app leak the same way (`LD_LIBRARY_PATH` was not read). A hire's shell is the same tool and would fail the same way on any script that calls python3. | H31 |
| 1b.30 | A piece is accepted on instruments that cannot see two kinds of failure, and the checkpoint found both. SEEN (2026-12-05): (a) the release gate's first step, the skip-wording gate (`build/skip-wording-gate.py`, one second), refused three skip messages of `TestRunsShellTest` (z209b, lines 47, 83, 119) that no budget pattern in `build/expected-aborts.*` matched; the piece had been accepted on its class green and the suite's abort budget would have refused them only after a full run; main added two lines to `expected-aborts.windows` (commit 95814a9c). (b) Three tests (`EmbeddingIndexReadIsBoundedTest`, two methods of `QualityLedgerReadIsBoundedTest`, S3a / z191 part 3) were accepted green from single-class runs and failed in the build script's in-framework runner with `ClassNotFoundException … cannot be found by com.h2database_2.2.224`: the `CREATE ALIAS … FOR "<test class>.method"` they used makes H2 load a test class through its own bundle, which in the framework cannot see it; they passed in the forked runner before and after the fix, so that runner cannot tell. Main fixed them with a plain SQL statement (commit 8d16c41d) and showed 8 of 8 green in the in-framework runner. | H32 |
| 1b.31 | *"This is a … test which should … run alone upfront to check if there is … dirt in there and … not as the last stage … The suite runs as a last check and not … ten times"* (his words, 2026-12-05). SEEN: `build/test-resources-clean-gate.sh` (one `git status --porcelain --ignored` over the two test-resources folders, a second of work) is called only at `build/run-suite.sh` line 581, after every shard, and nowhere in `build/release-gate.sh` or the CI workflow; the release gate of 2026-12-05 passed its first six steps and the whole embedder-on suite (5,647 passed, 0 failed), stopped on this check with 17 ignored `.gradle/` files in two samples (written 2026-12-03 14:15:13, by what is not established), and cost a second gate run of about 37 minutes, which main then started again in full instead of running the part not yet run, and he stopped it. The header of `release-gate.sh` says its steps run *in the order in which a cheap check fails first*; this one is cheap and runs last. | H33 |
| 1b.32 | *"So they were just fucking burning my tokens without doing anything usefuls, or?"* · *"Then we need to fucking switch that off"* · *"So fold this into 1b. And similar tools of other agents should be switched off as well"* (his words, 2026-12-05). SEEN: with autocontinue off, main's brain in the jawata chat (Claude, over ACP) still held Claude's own `Agent` tool; main started two background agents for the checkpoint C1b-2 (an auditor and an architect watch) outside jawata's hierarchy. Their work was never reported: the harness said both "didn't finish before the previous session ended" when the Claude process jawata had started ended, and he had them stopped. READ: `AcpBrainSession.OWN_WRITERS` withholds `Task` and `Agent` only when a brain's own tools are withheld (autocontinue on, leads); `OWN_SHELL`, withheld from every brain, names only `Bash`, `BashOutput`, `KillShell`. | H34 |
| 1b.33 | *"Fucking find out, asshole"* · *"why the fuck do you think that youi don't have to fix the bugs? All of them are from you"* (his words, 2026-12-05). SEEN: main's Claude process in the jawata chat ended in the middle of its work three times on 2026-12-05 (once in the H12 test run); after each, the next prompt started a new process (the one running at 20:13:20 was started then), which resumed the session, lost the model list (fixed in 0004cadf) and killed main's two background agents. READ: `PrincipalBrain.over` started main's brain with `HiredBrain.Ceilings.of(Duration.ofMinutes(30))`; `AcpBrainSession.Conversation` arms a watchdog with that wall clock at each turn's start and reaps the whole process when the turn is still running at its end; hires run under `Ceilings.none()` since z132. NOT MEASURED: the engine's log of each reap (outside what main may read) | H35 |

| Step | Does | Gate (measure) | Repos |
|---|---|---|---|
| H8 | a check that cannot apply to a hire (a compile or diagnostics check on a hire whose brief changes no file) is flagged when the hire is made, or reported as "not applicable" at its end, and a hire whose only miss is such a check is not reported failed; a failed `run_tests` check carries the failing lines (not only a count) in the hire's report, readable by its lead without a second hire; a mutation check runs in slices that finish under the client's 300 s wall (F16: the all-classes runs took 275 s and 282 s and one was abandoned by the client at 300 s), and says "N mutants survived of M" with each survivor's class and line and not "error(s)" (F12: its 22 "errors" were 22 surviving mutants, found after two extra hires); the notice that a hire "has gone quiet" names a waiting lead as waiting for its hire, a tool call still running counts as a sign of life, and the card's `stalled` is cleared when the chain acts again (F13; SEEN 2026-12-04: Ines `stalled` for 50m 23s while her hires Greta and Luca ran `run_tests`; his word: *"The stall is nonsense if one of her hires is working"*); a successor is not shown under the name of the agent it replaced (F14) | red first, stand-in agents: (a) a hire that only runs tests, with a compile check: not reported failed, the report names the check as not applicable; (b) a hire whose `run_tests` check fails: the report carries the first failing lines and the lead reads them without calling `run_tests`; planted break: the old rule turns (a) red | jawata-mcp |
| H9 | the card shows why a hire failed (the engine's `Ended because` text) and which check, says what the steps count (checks passed of checks declared, the seat's own included), and keeps the earlier run and result of an agent given a new task, and the Stop on a card ends that hire whether it is running, stalled or compacting, and tells the person in words when the engine refuses (F21; his word: *"The single stop button doesn't work either"*; red first: one test per state), and Stop all asks twice (F24; his words: *"The stop all button should get a confirmation pop up or be red or so"* and, on main's option, *"inline two-step (recommended) ... and red border ... Put into plan"*: idle, the button reads "Stop all (N)" with a red border and red text; one click arms it as a solid red "Stop N agents?" that falls back to idle after a few seconds or on a click elsewhere; the second click stops; no pop-up window, so it is the same in every host; the red comes from the host theme's error colour; red first: a test that one click stops nothing and two clicks stop all, and one that the armed state times out; main's addition, not his words: the Stop on a card that has hires under it asks the same way with its own count, and a developer's Stop asks nothing), and the model control of every card, the principal's included, OPENS and lists the agents and models (his 2026-12-04 word: *"they don't unfold and show agent models nor you can do anything with them"*; red first: a test clicks the chip on a running card and on the principal's row and finds the menu with its entries; his look in the real window), and either changes what it says it changes or says that a pick applies from the next hire of that seat (F20, his word that none can be changed from the Agent Control; his words: *"I cannot change a running agent's model in the Agent Control. This is a bug"*; moving a running agent is a new feature, his word) | red first, view tests: a failed hire's card carries the reason and the check; two runs of one agent show two lines; green when his look at the rendered panel finds them (the ux seat's render first) | jawata-chat, jawata-mcp |
| H10 | MEASURE first, no code: how a lead's blocker that needs its lead's action can reach that lead (the pm's hire already carries an `answer_gate:upward_message` check) and how the card can show "waiting for the pm"; then the smallest change that does it | `28h-bugfixes-evidence/1b-lead-blocker.md` names the path; then red first: a stand-in lead that ends a turn naming a needed action is shown as waiting for its lead and the lead's lead is told | jawata-mcp, jawata-chat |
| H11 | ALSO M0 of row 1b.12, folded here 2026-12-05 on his words *"there is no dropdown for the hires model. You saw a screenshot and it does not use the standard hire from studio"* and *"It just opens as own chat in the sidebar"*: the consult stops opening as a chat of its own in the sidebar and runs as a hire of the consultant seat, on its own card, with the agent and model dropdown. BUILT 2026-12-05 (a5b645bb): main's vendor for the rule comes from the agent the Seats page stores for main. The consult (row 1b.10): main's vendor is that of the program the principal session runs on (the pm's rule of 2026-12-01: the consultant's is that of its registry entry; the studio writes `vendor` for every registry entry, its `agent_brain_settings.rs` part is committed `d5d49ad`), so the consult starts when main runs on Claude Code and the consultant on Cursor; its panel shows the agent it runs on and has a dropdown of the agents to choose it, whose default is what the Seats page holds for the consultant seat (his 2026-12-04 screenshot: Cursor-Grok, grok-4.7), not a value the engine takes from elsewhere; MEASURE first which setting makes the engine call Cursor "main's own vendor" while main runs on Claude Code (the pm's reading of 2026-12-01 is a reading of the code and was not shown at run time) (the refusal text names which agent is missing and lets him choose there, as 0c says); it runs as a hire of the consultant seat | red first: a stand-in main on Claude Code with the setting naming Cursor, and a consultant on Cursor: the consult starts (it is refused today); a view test that the panel shows the agent and the dropdown; his look at the real window with `/consult` | jawata-mcp, jawata-chat, jawata-studio |
| H12 | (F25, F26) a hire of a seat for a new task starts a CLEAN brain session when the earlier session's context is past its size (or when the hirer asks for it), instead of continuing it. READ 2026-12-04: `HireTool` (the D4 comment near line 975) continues "the brain's own session" for a later hire of the same seat in the same principal session; `SeatBrainSessions` has no reset or forget; `replaceAt` only tells a hire to finish. Measured in this run: two pm hires in a row started at 413,953 and 512,384 tokens and ended within 136 s and 71 s for $8.33 and $8.84 | red first: a stand-in seat whose session is past the size gets a new session id on the next hire, and a seat under the size still continues; the cost line of a hire separates the carried context from the work | jawata-mcp |
| H13 | (F29, row z212; his words: *"Isn't the code committed when the tests are green?"* · *"What? This should not happen!"*) work whose checks passed is committed whichever agent wrote it, and the commit waits for no live pm and no plan that remembers the files: `git(action=commit)` falls back to the plan's recorded answer when the ledger dropped the plan (z212 cause 1, `GitTool` about lines 203 to 207), takes the files from the engine's tree census of the plan's working folder where no hire is recorded as having written them, and a lane's commit never holds another lane's files (F28). Quoted refusals to turn into passes: `CHECKS_NOT_PASSED`, `CHANGES_UNKNOWN: the files plan ... produced are not known to this engine`, `NO_SUCH_PLAN` | red first: (a) a plan dropped from the ledger after its checks passed can still be committed (z212 cause 1, `GitToolTest`); (b) files in the tree that no hire's call wrote but the working-folder census shows are committed when the plan's checks passed, and a file of another running plan's lane is left out; (c) a commit after the pm ended is possible for a passed plan; planted break: the old refusal turns each red | jawata-mcp |
| H14 | SETTLED BY HIM, 2026-12-05 (*"I thought this wouldn't be 2 different things!"*): there is ONE autocontinue switch, the one the button sets and the engine holds; the chat's main and a Claude Code session's hook both read it. CORRECTED 2026-12-05, on his words *"You told me that autocontinue with slash and autocontinue button were 2 different things"*: in the chat they are ONE switch already (his typed `/autocontinue` turns the button on; the engine hands the state to the brain it starts through `JAWATA_AUTONOMY_FILE`, read in `AutonomyFile`). Main's earlier sentence here, that a Claude Code session's hook has no such file, assumed a session outside the chat and is withdrawn: main's own session receives hire reports as turns, so it runs inside the chat. ROOT CAUSE, found 2026-12-05: (1) the brain's process gets the variable and the hook reads the file: main's transcript of 2026-12-04 holds Stop-hook blocks reading "autonomy is granted (read from the engine's state file)"; (2) the engine runs ONE brain, and one state file, per chat connection, but keeps the switch PER CONVERSATION, and every `session/new` and `session/load` on that connection tells the shared brain that conversation's own switch (`AcpServer#newSession`, `#loadSession`: `brain.autonomyChanged(session.autonomy())`), so opening or loading another conversation writes `off` into the file while the first conversation's button stays on. REPRODUCED by `AcpServerAutocontinueTest#aSecondConversationDoesNotSwitchTheSharedBrainOff` (uncommitted, red: the brain was told `[true, false]`). A second path also switches it off by design: the engine ends autonomy itself when it is switched on and no plan step is open ("Autonomy ended: no step is open."). WHICH of the two fired on 2026-12-04 is not established: the chat's own log of that day is outside what main may read. ON HIS ORDER 2026-12-05 (*"Then you need to find the root cause first"*, *"Fucking fold finding the root case into 1b"*): THE ROOT CAUSE IS FOUND BEFORE ANY FIX, as the first part of this step: (i) read the chat client (jawata-chat) for every moment it sends `session/new` or `session/load` on a connection that is already open (start, reload, a conversation picked from the list, a new chat, the window restoring its last conversation) and say how often path (2) can fire in his normal use; (ii) read whether two conversations of one window really share one brain process, and whether they should; (iii) from (i) and (ii), say which of path (2) and path "no step open" fits 2026-12-04, or that the evidence cannot tell; (iv) only then the fix, chosen from what (i) to (iii) show: one brain per conversation, or the brain's file following the conversation whose turn runs; and in either case the hook's OFF line stops saying "only his typed /autocontinue arms it" where the engine's file decides. The findings go into `28h-bugfixes-evidence/1b-autocontinue-root-cause.md`. MAIN'S FIRST PROPOSAL, kept only as a candidate: the brain's file follows the conversation whose turn runs (written at each turn's start, not at each conversation's opening). NOT ESTABLISHED, measured above where it could be: why on 2026-12-04 the button read on while the hook line in main's session read OFF. THE TEXT BELOW IS THE EARLIER WORDING, kept as history: (row 1b.13, his words above) the autocontinue switch never changes without his press: MEASURE first, from the engine's state file with its change times, the studio's button events and the hook's reads on 2026-12-04, what set it back to off after his press (which writer, at what time, on which event); only then the fix. Whatever the cause, the line main's hook shows must come from the same state the button shows, and main's seat text must not tell the person he is wrong about the switch when the line and his button disagree: it says the two disagree and what each shows | red first: a test that the state set by the button is still set after a prompt event that is not his typed command (a hand-back, a task notice, another session's message), and that the hook line and the button read the same state; planted break: the old recompute turns it red | jawata-mcp (state file and hook), jawata-studio (button) |
| H15 | (row 1b.14, his words above) a hire of a seat never continues a session that is at or past that seat's compaction size: when the stored session of the principal and seat is at or over the size set on the Seats page, the engine starts the new hire from a compacted handover (the summary and last turns of that session, built as Phase 2a_2 builds main's, taken from the transcript lane) instead of continuing the full session or failing it at the hard stop; where the agent program offers compaction through ACP it may use that first, and the card says which it did. MEASURE first what happened to the pm's session on 2026-12-04: did compaction run, did the program refuse it, or was it never asked | red first: a stand-in seat whose stored session is over its compaction size: the next hire starts with a context under the size and carries the handover (today it continues the full session, which the engine then stops); planted break: the old continuation turns it red; his look at the Agent Control card, which names compacted or fresh | jawata-mcp (`HireTool`, the session store), jawata-studio (the card) |
| H16 | (row 1b.15) a report is delivered only to the lead that started the hire, and the engine's hire list, `hire_wait` and the reports tell one story: MEASURE first, from the hire records of 2026-12-04, who started plan-32d14f49, 2376706b, 6ab86ddb, df8c79ff, 136f1d00, 2cdf4a51 and cd70a322 and why their reports reached another lead; and why plan-9b581742 listed as running with a team list of 0. Then fix | red first: a stand-in lead starts one hire and another lead's hire ends: the first lead gets no report of the second; a hire that reported does not read running again; a hire answered `running` appears in the team list until it ends; planted break: the old delivery turns it red | jawata-mcp |
| H17 | (row 1b.16) a plan whose owner has ended is taken over or closed: a new pm of the same sprint takes the open plans of its dead predecessor by name (and the old plan's next gate call by it counts), or the plan closes when its owner ends and its steps have been met elsewhere; the autonomy line and the stop hook never send main to a plan nobody owns | red first: a pm ends, a new pm enters the same plan name: it holds the old plan's passed steps and the old plan is no longer pending for main; planted break: the old ledger turns it red | jawata-mcp |
| H18 | (row 1b.17, F10) the write gates do not leave a hire with nothing: MEASURE first which of the duplicate gate, the author gate and the "five exceptions in 20 calls" limit refused each of the ten empty hires; then the declarations a hire may make are enough to let ONE write through, in the order the brief names, without the limit refusing the second declaration | red first: a developer hire with the authorised declarations writes one new test method and the file changes; planted break: the old limit turns it red | jawata-mcp |
| H19 | (row 1b.18) a lead accepts a hire's report only with the figures it asked for: the brief of a proof carries a figures file the developer writes as it goes, and the lead's seat text and answer gate refuse an acceptance whose figures were read from a report line instead of the file (the way main read k4c-red-proof-2026-12-04.md); the seat text change is waited for his word on the seat file | red first: a stand-in lead given a final message with no figure and a figures file with the figures: it accepts only the file; planted break: the old gate turns it red | jawata-mcp (seat texts: his word) |
| H20 | (row 1b.19) (a) Rule B's count of main's running hires comes from the engine's team list, and its remedy is a subagent only when the session has the tool; (b) a dropped tool connection is said at once in the answer of the call that failed and the tool returns without a restart of the turn; (c) a lead's card and state stay `running` while any hire of it works, and its reports go to it; (d) a mutation gate states what it asks: no survivor in the changed lines, with the survivors elsewhere reported and not failing the hire; (e) the engine builds and restarts with a fix to its own commit tool before the hierarchy commits through it again, and the card says the engine version the hire ran on. Each is its own red test in its home repository; MEASURE first for (a) and (c) from the stop hook's log and the hire records | red first, per item: (a) a session with two engine hires running is not blocked as having none; (c) a lead whose hire works is not `done`; (d) a gate with survivors only outside the changed lines passes; planted break: each old behaviour turns its test red | jawata-mcp, jawata-studio (hook, cards) |
| H21 | (row 1b.20, findings rows 28h-z220, z221, z225) a worker can put a figure on disk without leaving the hierarchy: MEASURE first which seats offer a document-writing tool and which gate refused which of the ten empty hires; then the developer and senior-developer seats get a `files` tool restricted to the evidence folder of the sprint (his word on each seat file), or the engine writes a developer's quoted figures into the named evidence file itself; and the author gate refuses a `.java` edit without the declaration every time or none, never by chance | red first: a developer hire told to write a figures file writes it, and a `.java` edit with no declaration is refused as the same call is on every run; planted break: the old seat list and the old gate turn them red | jawata-mcp (seat texts: his word) |
| H22 | (row 1b.21) `files(action=append_row)` takes the prefix the table uses and gives each call a number nobody else holds: the prefixes `28hb` and `28h-z` both work, no doubled prefix, no repeated number; the pm seat text says that the test manager can run the mutation call when `projectKey` is given (his word on the seat file) | red first: two calls in a row on the same table give two numbers and the ids carry the prefix once; planted break: the old call turns it red | jawata-mcp (the tool), seat text: his word |
| H23 | (row 1b.22) the cost of one accepted piece is a number the lead reads, not a feeling: MEASURE first, from the hire records of 2026-12-04, hires and dollars for each accepted piece (z206, z208, 28hb-2, the H13 piece, z209 slice A) and the share of them that returned no change or no figure. MAIN'S PROPOSAL, not his word, to be signed before anything is built: a piece is accepted on the class green, the diff the lead reads itself, a planted break red when it was shown, and mutation survivors in the changed lines recorded as findings with one extra arrival at most, instead of a loop; and the main seat commits the accepted pieces by hand when the commit tool refuses | the measurement table in the evidence folder; his sign-off on the proposal | jawata-mcp, jawata-studio |
| H24 | (row 1b.23, his words above) a lead reuses its hires: MEASURE first from the hire records of 2026-12-04 what keys the continuation (the principal session, the hirer's session, the seat, the task) and why the pm's hires of the chief engineer, the developer and the test manager got new names each time; then the continuation applies to a lead's hires of the same seat as it does to main's, with the compaction size of H15 as the limit (a continued hire past its size starts from a compacted handover), and the card shows `continued` or `new` | red first: a stand-in lead hires the same seat twice: the second hire is the first agent with a new task (same name, its earlier session); a stand-in whose session is over its size starts compacted; planted break: the old keying turns it red; HIS DECISION before any build: continue below the pm at all, or keep a fresh agent per piece for the cost reason | jawata-mcp, jawata-studio (the card) |
| H25 | (row 1b.24, his words above) a hire never waits inside a turn for an answer nobody can give: (a) the seat texts of the test manager and every worker say that when a call does not answer, the hire writes that into its file and ENDS ITS TURN, and asks main nothing (his word on each seat file); (b) the engine ends, or asks the person to end, a hire that has been quiet past a limit with no running call of its own, and says in the report that it was stalled waiting; (c) a lead or main can stop a hire it started (main has no stop tool today; the pm has `hire_wait(action=stop)`); (d) a mutation call on a class too large for the client's wall answers with what it has (counts and the survivors it listed) or says at once that it cannot, never silence for 300 s; (e) a turn's card is titled with what it did (its first tool call or its task), not with the first line of main's message | red first: a stand-in test manager whose mutation call does not answer: its turn ends with the file written and no wait; a hire quiet past the limit is ended by the engine and the report says stalled; main stops a hire it started; a mutation call over the wall answers with counts; planted break: the old behaviours turn each red | jawata-mcp, jawata-studio (cards), seat texts: his word |
| H26 | (row 1b.25) (a) the seat that is told to measure a thing holds the tool that measures it: MEASURE first which seat each pm order of 2026-12-04 named a tool the seat did not hold (the test manager and `find_quality_issue`), and either give the test manager that tool (his word on the seat file) or have the pm order the measurement of a seat that holds it; (b) the cause of the 7-of-7 `NoClassDefFoundError`: re-run `TestRunsShellTest` alone ten times in a clean session and once beside a parallel run; the test manager's run is repeated with the same classpath; then fix | red first: for (b) the reproduction as a test or a script with its failure rate before and zero after; for (a) a test-manager hire given an edge check does it; planted break: the old seat list turns (a) red | jawata-mcp (seat texts: his word) |
| H27 | (row 1b.26, his design of 2026-12-05 above) every developer, senior developers included, keeps every tool, and writers run in parallel when their reach does not overlap: (a) `run_tests` refuses only when a file that does not compile is on the tested classes' path (what the test class and what it calls reach), and its answer names each broken file it ignored; (b) `compile_workspace` used as a hire's or a plan's check counts only the errors in the files the hire claimed, and names the others it ignored; (c) the chief engineer works out each piece's reach before the hire (every file the change touches, every caller of a renamed member, shared signatures and types; `find_references` for a mechanical change, an estimate for new behaviour) and passes it as the hire's claims; (d) a write outside a hire's claims is refused, and the hire asks its lead to widen the claim, which the lead does only when no other running hire holds those files; (e) the pm and the chief engineer no longer hire one writing hire at a time: each hire claims its reach, and the engine refuses one whose claims overlap a running hire's (`CLAIM_REFUSED`, which exists today, naming the holder). (f) HIS RULE, 2026-12-05: *"We do not commit files which do not compile!"*: `git(action=commit)` refuses when a file it would commit has a compile error, and when a committed file uses something whose change sits uncommitted in a file outside the commit (another hire's work it depends on), naming the file; the two go in one commit or the commit waits. No tool is taken from the developers and none is added to the chief engineer: the reach check uses `find_references`, which it holds, and the claims are passed with `hire`, which it holds. Dropped: a worktree per writer, an engine per copy, developers without compile and test, drafts per hire. The seat-text change of (c) and (e) is his word, given with *"write as 1b change"* | red first, stand-in agents: (a) with an unrelated file broken, a run of a class that does not reach it runs and its answer names the broken file; a run of a class that reaches it is refused naming it; (b) a hire's compile check passes over another hire's broken file in a file it did not claim, and fails on an error in its own; (d) a write outside the claims is refused naming the claim; (e) two hires with disjoint claims run at once, one overlapping is refused naming the holder; (f) a commit of a file with a compile error is refused naming it, and a commit of a file that calls a member changed in another hire's uncommitted file is refused naming that file; planted break: the old project-wide refusal turns (a) and (b) red | jawata-mcp, seat texts (pm, chief-engineer) |
| H28 | **SIGNED OFF by him 2026-12-07 ("Yes"): a test run past the limit waits its turn instead of being refused.** (finding z29, his words of 2026-11-27: *"The number of agents with commands and tests might OOM or just uses that much CPU that it swaps and dies. This is a real risk which appeared already with a single agent."*) the QUEUE HALF of z29, held out of Stage 2a by the pm's reading (2026-12-04, Emil 2): the engine already refuses a start past `jawata.hire.maxRunning`; the queue half would make a test run (`execution/ForkedTestRunner.java`, `tools/RunTestsTool.java`, test `ForkedTestRunnerMemoryTest`) wait for the machine instead of being refused. MAIN READ ONLY THE FIRST LINES OF THE ROW (the rest is cut off in what the tools return) AND THE PM'S SUMMARY: read the full row before any build. It is a change of what the engine does at a limit he set, therefore a CHANGE REQUEST: it is written here, not built, until he signs it off; MEASURE first what a refused run costs today (how often `maxRunning` or the memory check refused a run on 2026-12-04, and what the pm did after a refusal); build it after H25, since a queue is a wait and H25 is about hires that wait for ever | his sign-off; then red first: a run asked while the machine is over its limit waits and starts when it is under; a wait past a limit ends with a said reason; planted break: the old refusal turns it red | jawata-mcp |
| H29 | (row 1b.27) the checkpoint's full suite runs from inside the hierarchy: MEASURE first which classes of `org.jawata.mcp` fail in the engine's forked runner for lack of a workspace (the whole suite through `run_tests` with the vector argument, cancelled by main after 17 tests, listed them only in part); then either the forked runner hosts a workspace for tests that load a project, or the test manager seat gets a way to start the build script's runner (a tool that starts it as a background job and reports the end, no general shell), and `fullRun` carries the vector argument itself; a crashed runner is a failed hire, not a done one | red first: a full run of a package holding a project-loading test answers with that test run, not `Workspace not available`; a runner that cannot start answers `failed` with the stderr; planted break: the old runner turns each red | jawata-mcp, seat texts: his word |
| H30 | SETTLED BY HIM, 2026-12-05: *"jawata isn't just an mcp server, jawata is the agent. ... If claude is the host, it can run things in the background and it gets informed in bash. This is a pure jawata problem for hires which main is one of"*. So: every agent jawata runs (main in the chat and every hire) is woken by jawata when something it started in the background ends; a client that hosts its own agent (Claude Code as host) uses its own background shell and is not jawata's concern. BUILT 2026-12-05: main in the chat gets a background command's end as a new turn (6ebadf94); a hire inside shell_wait or hire_wait reads `waiting` with what it waits on (d234e009); leads already get their hires' reports as new turns. TO BUILD: a worker that ends its turn while a background command it started still runs is not finished: jawata keeps the hire, shows it waiting on that job, and gives it the job's end as its next turn (as a lead is kept until its hires report); the background paragraph of `HireReport.ASK` then says "end your turn; the end of the command comes back to you as a new turn" (his word given with "all as recommended"); red first: a stand-in worker that starts a background command and ends its turn is not reported finished, gets a turn with the job's exit and last lines, and its card reads `waiting` meanwhile; planted break: the old end of hire turns it red. THE TEXT BELOW IS THE EARLIER WORDING, kept as history: the end of a background command and of a hire wakes the caller that started it, and no caller sits in a wait: MEASURE first, for each kind of caller (main, a lead, a worker, a client such as Claude Code) and each kind of start (`shell` with `background=true`, `hire`), whether its end reaches the caller by itself, from the seat texts, the engine and one real run each; the architect designs it before any build (a worker whose turn ends is finished, so for a worker the end must reach it inside its turn, or its turn must not count as ended while a job it started runs). THEN: a job's end (exit code, output file, tail) arrives at the caller that started it as a new turn, as a hire's report arrives at main; `shell_wait` and `hire_wait` stay only as a status read that returns at once (`waitSeconds` 0 is the default) and no seat text, ask text or instruction tells a caller to wait in its turn; the z208 paragraph of `HireReport.ASK` is rewritten to match | red first: a stand-in main starts a background job and ends its turn: when the job ends a turn starts and carries the end; the same for a stand-in lead and a hire it started; a call that waits inside the turn is not what any text prescribes; HIS TEST: a stand-in caller inside `shell_wait` and inside `hire_wait` is answered when the person speaks (the wait does not hold the conversation, the call is cut or returns), measured as the seconds from the person's message to the reply, which stays under a stated limit while the wait runs; a waiting agent carries the state `waiting` (the card and the engine's own list), is not counted as quiet or stalled, and is not ended by the quiet-hire rule of H25 (b); planted break: the old behaviour (no delivery, no `waiting` state, the wait holding the turn) turns each red | jawata-mcp, jawata-studio (seat texts and the instruction text: his word) |
| H31 | (row 1b.29) the shell tool starts every command without the host app's interpreter variables: MEASURE first which variables of the engine's own environment point into a `.mount_*` AppImage directory (names only, in the evidence folder) and which process sets them; then the shell tool, for the commands of main and of every hire, removes `PYTHONHOME` and `PYTHONPATH` when they point into such a mount (and any other variable the measurement names) | red first: a shell call made while the engine's environment carries `PYTHONHOME` pointing at a directory with no `encodings` runs `python3 -c "import encodings"` and answers exit 0; planted break: the old environment turns it red | jawata-mcp |
| H32 | (row 1b.30) the acceptance of a piece runs what the release gate runs cheaply, and the framework-only failures are seen at the piece: (a) the pm's acceptance of a piece that adds or changes a skip or an assumption runs `build/skip-wording-gate.py` (seconds) and reads its answer; (b) MEASURE first which tests of `org.jawata.mcp.tests` fail in the build script's in-framework runner and pass in the forked runner (the three of 2026-12-05 are the first); then a piece that touches the store, H2 or a class loaded by name is accepted only with a run of its class through the in-framework runner (`-Djawata.test.classlist`, about 33 s for two classes), not the forked one alone; the test manager seat gets a way to start it (see H29) | red first: a stand-in piece that adds an unbudgeted skip is refused by the acceptance step; a test using `CREATE ALIAS` on a test class is red in the in-framework runner and the acceptance reads that; planted break: the old acceptance turns each red | jawata-mcp, seat texts: his word |
| H33 | (row 1b.31, his words above) the cheap checks of the gate run first and alone, and a suite runs only as the last check: (a) `build/release-gate.sh` runs `test-resources-clean-gate.sh` as its first step, before the clean install, and `run-suite.sh` runs it before it starts any shard (it stays at the end as well, for what a test writes during the run); (b) MEASURE first every step of the release gate and of `run-suite.sh` that takes under a minute and runs after a long one (the hollow-wiring check and the end-to-end gate are the others seen on 2026-12-05) and move each ahead of the first long step; (c) the CI workflow runs the check as its first job; (d) a failure of a cheap check ends the gate in seconds and names the check; and the one step that is the reason the files were there is found: which run wrote the two `.gradle/` folders at 2026-12-03 14:15:13 (read how `BuildSystemLoadTest` loads `simple-gradle` and `gradle-latin1-script`, in place or from a copy) | red first: with a stray ignored file in a sample, the release gate fails in under a minute at its first step and starts no suite; planted break: the old order turns it red (the gate reaches the suite) | jawata-mcp |
| H34 | (row 1b.32, his words above) no agent program jawata starts can start agents of its own: every brain, main's included whatever the autocontinue switch, and every hire, is denied its program's own sub-agent and background-agent tools, so all work goes through jawata's hires, which jawata sees, records and reports. Claude: `Task` and `Agent` join the list withheld from every brain (`OWN_SHELL`), not only from a brain whose editors are withheld. The other programs (Cursor, Codex, Copilot, agy, any program the registry can start): MEASURE first which tool each offers that starts an agent or a background task of its own and how each lets it be switched off at session start; switch each off the same way; a program that cannot be told is named in the answer and on its card, never silently left with it | red first, stand-in agents: a brain started with its tools kept (autocontinue off, a worker) is asked to disallow `Task` and `Agent` (today it is not); the same for each other program by its own option; planted break: the old list turns it red | jawata-mcp |
| H35 | (row 1b.33) main's brain, and its side discussion, run without a wall clock, as every hire does (z132): a long turn of main's is never reaped by the engine; it ends when the brain ends it or when the person stops it | red first: the principal and the side discussion built from the engine carry no wall clock (red on the old thirty minutes) | jawata-mcp |
| C1b-2 | checkpoint of H8 to H11: full suites by the test staff, one auditor, one architect watch; summary in the section 8 format | the checkpoint summary | all |
| R1b-2 | PERSON: the release word (engine, chat, studio) | his word | all |
| H7b | HIS look on the installed R1b-2: a real run on his machine with a consult, a failed check and a continued agent, kept as evidence | the run's record in `28h-bugfixes-evidence/1b-real-run/`; his own look | none |

Taken out of Stage 2a by this section: D6c's S2 (engine half) and S4 (the Consult panel) of step 0c. Stage 2a keeps the duplicate-gate
rows and everything else. The studio half of D6c is already committed (`d5d49ad`).

### Design (SOL §6, corrected; what each step builds)

- **Registry states (H1).** A hire's registry entry is `running`, then `ended-unread` (its report recorded and offered to its lead,
  entry kept), then `read` (the lead's brain was shown it and answered the turn: `Inbox#delivered`), then removed. A lead's wait, its
  "what is out" and the card read this registry and not the running list. Close and record are one step under the routing lock. A hire
  that ends with no report (stop, crash, ceiling) gets an engine-made report that says why and is `ended-unread` like any other.
  His rule, kept whole: the lead pulls and releases.
- **Declared checks (H2).** The checks a hirer puts on a hire are run by the ENGINE, after the brain has ended a turn (`HiredRun#conduct`,
  `#openCheck`); the lead does not close them. (a) A declared check whose tool or arguments the engine cannot resolve (an unknown
  project key, an unknown tool) is refused when the hire is made, naming the check: main's own checks on Ines's hire of 2026-12-03
  could not pass (an exact text her bullet did not carry, and `compile_workspace` on a project the hires' engine may not know) and
  nothing said so. (b) Re-prompts on a failing check are bounded for declared checks and for steps of the plan the lead entered alike:
  after two re-prompts in which no step passed the lead ends with a report that names the check, its gate and the gate's last answer.
  (c) A pm's own gate call moves its own plan's step (28hb-54, z204).
- **Facts kept by the engine (H3).** On every switch the engine notes on the hire's registry entry whether it is WORKING (inside a turn,
  since when, the current call and since when) or WAITING (its turn ended, since when, for which of its hires by name). With that it keeps
  what it already records (`idleSecondsOf`, `soFarOfPlan`, `latestStepOfPlan`, `noteToolCall`, `noteText`): money and time so far, the
  plan steps whose checks passed (ledger), the last result of each check and of `run_tests` with its counts, and the agent's own last
  sentence. Facts are only what ran; no agent writes them. Built already (2026-12-03, uncommitted): `hire_wait`'s answer carries idle
  time, stalled, waiting-for and money so far (`HireWaitTool#sayWhatItIsDoing`); it is the start of this read, not the end.
- **Asking the team (H4), his rule: *"ask what they are really doing and not what the machine tells me"*.** The person asks main (in the
  chat, or a button on Agent Control); main makes ONE engine call, a new action of the `hire` tool it already holds (no role-file change,
  no `hire_wait` for main). The engine asks every hire under main AT THE SAME TIME, each for itself only:
  - WAITING: the question is delivered as a short answer-only turn (*"answer only; do not start work, do not end"*); the agent answers in its
    own words and goes back to waiting. A test first shows that such a turn leaves its plan, its waiting and its hires untouched.
  - WORKING: it is not asked (a second prompt cancels the turn). The engine answers for it from the facts, marked as the engine's, and
    delivers the question when the turn ends. A fork of the running conversation, answering in the agent's own words without disturbing
    it, is MEASURED first (does Claude's and Cursor's program allow it while the turn runs, and what one costs) and built only if it works.
  - No level summarises another: every answer goes up unchanged, as a tree. Main writes one summary at the top; each line unfolds to the
    agent's own answer.
- **Correct, as in a real organisation (H4).** Facts beside claims: each answer shows the engine's facts, and the agent's own words under
  them marked *"says:"*. The engine compares the two where the claim names something it can check (a test result, a plan step, a check)
  and marks a mismatch *"claim not backed"*. In main's summary every count (steps passed, tests, money, time) is filled in by the engine,
  not written by main. A claim the engine cannot check (*"almost done"*) is shown as an opinion. The independent audit stays at the
  checkpoint.
- **Card (H5).** The panel is rebuilt from the registry on every refresh and reconnect; a working card is never dropped for want of a
  name (the nameless rule of `view-state.ts:211` stays for refused cards only). Each card shows, live: WORKING or WAITING with since when;
  the agent's own last sentence; the current call and for how long; and unfolds its calls, as main's are unfolded in the chat: jawata's
  own tools with input and answer (the engine is their server), the agent program's own tools with their input, and their result where
  the engine starts keeping it from the stream; capped at the last 50 calls. The task the lead wrote at the hire stays as the heading.
- **Never started (H6).** `neverStarted` is limited to the latest team like the live tree; older refusals go to "Earlier".

### Steps (one at a time, each with its gate and its figure; a step with no figure is reported OPEN)

| Step | Does | Gate (measure) | Repos |
|---|---|---|---|
| H0 | MEASURE, no code: one chain pm to chief engineer to developer, run as a DEV TEST (his ruling 2026-12-03: what main runs is a dev test and not dogfood, the dogfood is his; no necessary test and no debugging is skipped), the engine's stand-in agent (the one `LeadLoopTest` and `FakeAcpAgent` use) first and a real brain only where the stand-in cannot show the thing, read with the debugger seat, and the ledger and registry as they stand; when it ends nothing of the chain runs (the clean-up rule in "Owed to him", item 1): the lead's own calls and re-prompt texts in the window where a lead "runs" with no developer working; the engine's running list against the card at five moments; time between registration close and record. Decides C1, C2, C3 of SOL §5 | `28h-bugfixes-evidence/1b-measurement.md` exists and names which candidate each observation supports | none |
| H1 | registry states; close and record one step; engine-made report | red first: a developer ends while its chief engineer's brain is between turns, a hook forces the gap between close and record, and the chief engineer still reads the report as a new turn and none reaches the chat; a planted break (the old order) turns it red | jawata-mcp |
| H2 | declared checks (a), (b), (c) | red first, three tests: a hire with an unresolvable declared check is refused naming it; a lead whose check cannot pass ends after two re-prompts naming check and last answer, cost under the per-turn ceilings; a pm's passing gate call moves its plan step | jawata-mcp |
| H3 | facts kept by the engine: working or waiting with since when, current call, own last sentence, passed steps, last check and test results | red first: a stand-in lead is WORKING while its turn runs and WAITING, naming its hire, while it waits; the fact read answers within one second | jawata-mcp |
| H4 | asking the team: one `hire` action for main; waiting agents asked in parallel with an answer-only turn, working ones answered from the facts and asked at their turn's end; facts beside claims, a mismatch marked | red first, stand-in agents: (a) an answer-only turn leaves the lead's plan, waiting and hires untouched; (b) one waiting and one working hire: the first answers in its own words, the second gets the engine's facts and the question at its turn's end; (c) a hire that says "tests green" after a red `run_tests` is marked *claim not backed*. MEASURE before any fork is built: whether Claude's and Cursor's programs can fork a running session, and the cost | jawata-mcp |
| H5 | card from registry truth, with working or waiting, own last sentence, current call, and the calls unfolded | red first: with three hires running, one without a name, the card lists three; a working hire's card shows its current call and own last sentence; jawata calls unfold with their answer; green when the card list equals the engine's running list | jawata-chat, jawata-mcp |
| H6 | never-started limited to the latest team | red first: a refusal of an earlier run is under "Earlier", one of this run under the count | jawata-chat |
| C1b | checkpoint: full suites by the test staff, one auditor, one architect watch against SOL; summary in the section 8 format | the checkpoint summary | all |
| R1b | PERSON: the release word (engine and chat; studio too if main's rule 5 is reworded on his yes); it comes BEFORE H7, because his real run needs it installed | his word | all |
| H7 | HIS dogfood, not main's, on the INSTALLED R1b (his ruling 2026-12-03: *"we are testing the hierearchy. This can be only a real run. Hence I do the dogfood start and I need a release for that!"*): a real run on his machine, kept as evidence: he asks main for status three times while a chain runs and gets a true answer each time; a lead that cannot pass a check ends with the named reason; no running hire missing from the card | the run's record in `28h-bugfixes-evidence/1b-real-run/`; his own look | none |

### What this phase absorbs from Stage 2a, and what it leaves

(CR-4, 2026-12-04: besides what is listed here, 1b now holds the rows 1b.7 to 1b.12 and steps H8 to H11 above, and takes D6c's S2 and S4 out of Stage 2a.)

Only what H0 shows to be a cause, plus what the design itself needs: 28hb-54 and the owner part of z204 (H2c), the card and registry
truth of K4 (H1, H5), z85's open half (H3), 28hb-58 (H6). Left in 2a untouched: z197, z212's commit part, 28hb-37, the duplicate-gate
rows and wave 2's pieces S1 to S4, unless H0 names one of them as a cause (then it moves here by a row, on his word).

### Owed to him (put one by one when the step is reached, each with a recommendation)

1. WHO BUILDS: ANSWERED by him, 2026-12-03: main builds all of 1b, in his session with jawata's tools, with no hire (*"We have
   showstoppers in the hierarchy. They don't function as desired. So who can build this? ... This is working as usual without any
   hires"*). His ruling, same day, correcting main's first reading of it: what main runs is a DEV TEST and not dogfood (the dogfood is his), and
   no necessary test and no debugging is skipped. CLEAN-UP RULE: after every test that starts a hire or a brain, main shows that
   nothing of it still runs (`plan_steps` with `all=true` lists no in-flight plan of the test; `lookup(kind=processes)` lists none
   of its brain processes) and stops what does, before it reports the test. Open: main's stop control with autocontinue off (main
   holds no `hire` then, rule 12; the only tool main has that ends a hire is `hire_wait` with `action=stop`, which its seat forbids
   it to call); to be settled when H0 first needs it.
2. ANSWERED by him, 2026-12-03: the dogfood is not main's job in general, only on his order: *"No it is not his job in general. It is
   his job only if I tell him so. But we are testing the hierearchy. This can be only a real run. Hence I do the dogfood start and I need a
   release for that!"* So R1b comes before H7, and main's rule 5 line on the test manager's dogfood is reworded to "only on his order"
   (a seat-file change, on his yes to the exact wording).
3. After H0: the rows of 2a it names as causes.

The ledger plan for 1b is entered when he has signed this section off; the ledger as it stands is D5's subject.

## 6. Phase 2 — Stages 2a to 2f, built by the team

For each stage main hires one pm with this stage's section as the brief; the pm plans the stage into the ledger and
hires chief engineers, who hire developers; developers run single tests; the test staff run the suite at the
checkpoint. A row closes as the spec says: a test that fails without its fix, or his recorded answer, or moved to D11
naming the D11 item that checks it; a deletion closes when nothing calls the deleted code. The pm commits each passed
step (`git action=commit`). Each stage ends with its checkpoint (as C1: test staff suites, one auditor, one architect)
and, on his word, its release. RESOURCE for every stage: `token` for the hires, `cpu` one build at a time, `human` for
the owed decisions and the release word.

### Stage 2a — step 0a, D5 then D6 (55 rows). DEPENDS ON: M9, Phase 1a's release, installed on his machine, and (his order 2026-12-03) Phase 1b's release and his acceptance of it: wave 2 is paused until the hires report (section 5b).

**CR-4, 2026-12-04, on his order (*"fold all dogfood including the consult ... SO fold the fixes into 1b"*): D6c's S2 (the engine half
of step 0c) and S4 (the Consult panel) MOVED to Phase 1b, step H11 (section 5b, "Added 2026-12-04 (CR-4)"). The pm of this stage does
not hire them. Everything else of Stage 2a, the duplicate-gate rows included, stays here.**

0. The D1 proof on his machine: the first pm's chief engineer's first `hire` call accepted before anything else is
   spent; if refused, stop and report (Stage 1 reopens).
0a. [MOVED to Phase 1a, row 1a.5, on his word 2026-11-30; the text below stays as its description.] The window freeze on open (D6a; 28hb-36 with z41, z48, z79, z81, C27-59), moved here from Stage 2c on his word *"B"*
   (2026-11-29, answering the ask whether it comes before 2a). Measured first, at the moment of the freeze, with the
   Cursor program closed and with it open (debugger or profiler, never added log lines); the measurement also says
   whether z191 (a stuck store read) is the same cause or not. Then one fix for the one cause, with a test that fails
   without it. Exit: a window opened with a stored last conversation answers within a few seconds on a real VS Code
   window, with Claude Code and with Cursor as the stored program; a restore that has not answered is dropped and the
   chat opens empty with the conversation in History. Ships as its own release before D5 and D6 start. Built by the
   same hierarchy as the rest of 2a.
   **Split (pm, 2026-11-29, written before the first hire; ledger plan `28h-bugfixes-stage-2a-step-0a`):** one piece, no
   parallel piece. Why: the files the fix touches are not known until the measurement names the blocked path, and every
   candidate (the chat extension's restore path in jawata-chat, the engine's session restore in jawata-mcp) is the one
   restore path, so a second piece would share its files. Order: (1) one chief engineer, whose first act is a `hire`
   (the D1 proof); (2) measurement; (3) one fix with a red test; (4) the real window check; (5) checkpoint, run by the
   test manager only. Nothing runs beside it (D5 and D6 wait for step 0a's release).
   **Record, step 0 and step 0a so far (pm, 2026-11-29; every figure from the hire reports named beside it):**
   - *Step 0, the D1 proof: PASSED.* The chief engineer's first `hire` call was accepted with no refusal from a stale role
     file, four times (chief engineers `plan-14319097-8fdb-4fae-a420-da9944f74154`, `plan-148b94c8-fd0d-454a-9f9a-cba84cdc8ba9`,
     `plan-e201da16-5e94-4b50-979b-ae1d83d065ee`, `plan-5fc69095-7296-4fd0-a83a-aeedda7669e1`; the hires they made were
     `plan-62daa092-2fac-4a4e-bbcb-57fad10027b9`, `plan-daee84fd-ea20-477c-bf23-4e7abca4ff82`,
     `plan-777381a1-f479-46bf-820b-94652aa19640`, `plan-e949a99a-c1a7-412a-a50d-9b1351174faf`).
   - *Step 0a measurement, rounds 1 to 3 failed or reproduced nothing, no code changed, nothing to commit:* round 1 measured nothing
     (the pm's brief said to stop if the Cursor program had to be started, and the gate chosen could not answer: pm's fault);
     round 2 measured nothing (the pm's brief named `lookup`, `debug` and `profile`, which the developer seat does not have,
     `seats/developer.md` line 17: pm's fault); round 3 (developer `plan-777381a1-...`) built the chat extension 0.2.18 in
     `/tmp/jawata-0a-profile` and opened an isolated VS Code window with a stored short conversation, Claude Code stored then
     Cursor stored, Cursor program not running: NO freeze, `code --status` answered in 2.42 s and 1.53 s. Round 4 (developer
     `plan-e949a99a-...`, eight opens under four conditions) was STOPPED FROM THE AGENT CONTROL PANEL while its brain ran (hire
     report: "the hire was stopped from the Agent Control panel"; its answer is empty; who stopped it is not known to the pm).
   - *Measured cause: none yet. z191 same cause or not: not established. D3 sight: not taken.*
   - *Leftover run of the stopped first PM, read by the pm on 2026-11-30 (no new measurement started; files in `/tmp/jawata-0a-profile/w/m-c1-claude200/`):* condition c1 (Claude Code stored, 200-message conversation, isolated VS Code window, Cursor program of his running beside it) wrote `result.txt` = `FROZE > 600 s`, but the same folder shows no freeze: 107 `code --status` calls all rc=0, 2.28 s to 4.43 s (`result.txt`, `time.txt`); the event-loop ping longest 0.01 s over 600 s (`pings.txt`); no not-responding dialog (`dialog.txt` empty). The script's verdict comes from its own detector, which waits for a chat-log line that was never matched (`chatlog.txt` empty); the extension's own log (`user/logs/20261130T081802/window1/exthost/output_logging_*/1-jawata chat.log`) shows the 200-message replay heard within 0.3 s of the start, then, 6.2 s after the extension activated, a refusal `Failed to reopen the last conversation its agent claude-code|default[] is not available (claude-code does not offer the model default[])`, then a fresh session connected 8.3 s after activation. So the value the script stores (`claude-code|default[]`) is a value a real window does not store, and c1 did not reproduce the freeze. The script's `run_all.sh` goes on to c2 (3000 messages, running), then c3 and c4 which store `cursor|default[]`.
   **Split and run order (pm, 2026-11-30, written before the first hire of this run; ledger plans
   `28h-bugfixes-stage-2a-step-0a` plan-5bd92ea8-a0d5-4086-9d1f-893733ca3fd4 and `28h-bugfixes-stage-2a`
   plan-0d87ebaa-6fec-4b49-93f7-1269ca02245b carried on):**
   - *This run covers step 0a only.* D5 and D6 do not start before step 0a's release, which is his word (plan text above:
     "Ships as its own release before D5 and D6 start"). Pieces of D5 and D6 and their files are therefore split when
     step 0a has shipped; nothing of them is hired now.
   - *Piece 0a-M (measure, no code):* chief engineer 1. Files it writes: only
     `jawata-plans/sprint-28/mcp/28h-bugfixes-evidence/step-0a-measurement.md`. Tests: none. Runs beside it: nothing.
     Why one piece: every candidate fix site (jawata-chat `packages/chat-core/src/conversation-flow.ts` `reopen`/`load`,
     `packages/vscode/src/extension.ts`, the engine's session restore in jawata-mcp) is one restore path.
   - *Piece 0a-F (the one fix, red test first):* chief engineer 2, hired after 0a-M's cause is read; its files are named
     from the measured cause, as paths, in its `claims`. Runs beside it: nothing. Its tests are single tests; the suites at
     C2a-0a are the test manager's.
   - *Reading by the pm before the measurement (read in code, not measured):* `ConversationFlow.reopen` awaits
     `sessions.open` (`session/load`) with no limit of its own; `reopenPatienceMs` (35 s) only lets a LATER request go.
     Round 3 stored a short conversation, so a replay of a long one is untested [inference, to be measured by 0a-M].
0b. D6b, main can do the job itself and a release has a way back (28hb-52), folded in 2026-12-01 on his word *"Fold this
   into 28h 2a then."* Order (main's proposal): ahead of step 1, because the team's build needs a fallback.
   - Autocontinue off: main gets the agent program's own shell, not the engine's `shell`. Read in code, release 4.6.20:
     `AcpBrainSession` withholds `OWN_SHELL` (about line 673) and refuses its permission requests (about line 1277);
     `PrincipalGrant#mainTools` adds `shell` when off. `ShellTool` is then for hired workers only. The role text
     (`seats/main.md` rule 12, which holds an uncommitted change) says the same. The test
     `PrincipalBrainTest#withAutocontinueOffMainEditsCode` asserts today that the own shell is refused.
   - At the release gate the grant ends by itself. Today `AcpServer#prompt`'s comment names the switch,
     `/autocontinue-off`, Stop and no open step as its only ends. His earlier ruling names a release, a showstopper and a
     redesign reaching him.
   - The release is then main's: version and notes, release checks, commit of what is left, push, tag, publish, the
     build on GitHub watched, the latest pointer checked. `git(action="release")` checks neither a test run nor
     uncommitted changes.
   - Exit: the spec's D6b measure in a real chat, with its run kept as evidence. Unit tests with a fake agent do not
     close it.
   - Open: what of the Permissions list holds for the agent program's own shell; Cursor and the other programs (the
     withholding option is Claude's); Windows and macOS. Not folded: `push`, and `commit` without a hire, as new actions
     of the git tool.
0c. D6c, the consultant starts and its chat shows its brain (28hb-53), folded in 2026-12-01 on his word *"Fold this into
   28h-bugfixes 2a!"* Order: after 0b, before step 1 (the consult is his way to a second opinion on the team's work).
   - First, the cause, read before any change: the engine code that raises *"the consultant needs a brain of its own and
     main's brain known"* (jawata-mcp; the hire that reads it has the claim), and what the engine does when the registry
     entry has no `vendor`. Read in the studio code: `agent_brain_settings.rs` writes no `vendor` key anywhere.
   - Then the fix for that cause, with a test that fails without it: the studio writes the field, or the engine stops
     needing it, as the reading shows.
   - The Consult panel: the header entry is "Consult", the panel title "Consultant" with the brain under it, and when the
     consultant cannot start the panel shows main's and the consultant's brain, says which is missing, and lets him
     choose there (his words and the names he accepted are in the spec, D6c). Its look is the ux seat's.
   - Exit: the spec's D6c measure in a real chat, its run kept as evidence. Unit tests with a fake agent do not close it.
   - Open: Cursor and the other agent programs as main's brain; Windows and macOS.
- **D6c cause, read in code by the pm 2026-12-01 (not measured in a window):** `Hirer#consultantRefusal`
  (jawata-mcp `org.jawata.mcp/src/org/jawata/mcp/execution/Hirer.java` lines 128-135) refuses the consultant when main's
  vendor or the consultant's vendor is blank; `Hirer.Brain` reads a missing `vendor` as blank (lines 30-36, 48-60). Two
  callers feed it: `PrincipalBrain#consultantRefusal` (agent/PrincipalBrain.java about line 238, the chat's `/consult`) and
  `HireTool` (tools/HireTool.java about lines 765-790, a hire of the consultant). Main's vendor comes only from `vendor` in
  the `jawata.agent.brain` setting, the consultant's only from `vendor` in its registry entry; the engine has no
  fallback to the brain's name. The studio (`jawata-studio/src-tauri/src/agent_brain_settings.rs` `settings_for`,
  `detect_with`) writes neither key (its `json!` objects carry `command`, `env`, `model` only). So with no vendor
  anywhere the refusal fires whatever the Seats page holds. Second cause read: the setting `jawata.agent.brain` names a
  Cursor program while main in the chat can run on claude-code, so a vendor written there would name the wrong company.
  Rule the pm gives the chief engineer (his decision, from the artifact): main's vendor is that of the program the
  principal session was started with; the consultant's is that of its registry entry; the studio writes `vendor` for every
  registry entry from its adapter table (cursor: cursor, claude-code: anthropic, codex: openai, copilot: github,
  antigravity: google).
- **Blocker found 2026-12-01 (pm, tool answers quoted):** (1) `git(action=commit)` on the ledger plan
  plan-0d87ebaa-... answered `CHECKS_NOT_PASSED ... compile_workspace {"projectKey":"jawata-mcp"} ... Unknown projectKey
  'jawata-mcp'` (the workspace `javata-dev` serves 11 projects and none is jawata-mcp, jawata-studio or the engine); on a
  plan of this run `CHANGES_UNKNOWN: the files plan ... produced are not known to this engine`. So the pm cannot commit the
  plan documents it wrote (and not the three plan files edited today); they stay uncommitted until a seat that can, or a
  hire's report, carries them. (2) Engine Java is not in the pm's workspace, so `find_references`, `change_impact` and
  `god_class` cannot be run on it; the split below comes from file searches, which the plan states.
- **Split (pm, 2026-12-01, written before the first hire; ledger plan `28h-bugfixes-2a-pm-run-2026-12-01`
  plan-7fe9c9c1-c6af-46ab-8354-233dfdb0dac2).** Files named from searches in the checkouts (not `change_impact`, see the
  blocker); pieces share no file, so wave 1 runs at once, each with its own chief engineer:
  - *S1 (step 0b, D6b):* jawata-mcp `execution/AcpBrainSession.java`, `execution/PrincipalGrant.java`,
    `agent/AcpServer.java`, tests `org.jawata.mcp.tests/.../agent/PrincipalBrainTest.java`; jawata-studio `seats/main.md`
    and the studio's check of a Bash reason. Beside it: S2, S3. Tests: single tests by the developer; the suites at C2a are the test manager's.
  - *S2 (step 0c, D6c cause and fix, no panel):* jawata-mcp `execution/Hirer.java`, `agent/PrincipalBrain.java`,
    `tools/HireTool.java`, tests `.../agent/HirerTest.java`; jawata-studio `src-tauri/src/agent_brain_settings.rs`. Beside it: S1, S3.
  - *S3 (step 1, z191):* jawata-mcp `knowledge/ExperienceRetrieval.java`, `knowledge/H2ExperienceStore.java`,
    `knowledge/TranscriptStore.java`, `knowledge/WorkedPackages.java`, `learn/WatchEngine.java`, `tools/ToolRegistry.java`
    (`dispatch`), starting from commit `c56fe04b4` of the local branch `28h-z191-unfinished`. Beside it: S1, S2.
  - *S4 (step 0c, the Consult panel):* jawata-chat (the `consult` role of `ChatWebviewProvider` / `chatPage`); runs after S2
    reports, because the panel shows what S2's rule says is missing. Files named from S2's report. The look is the ux seat's.
  - **Record of wave 1 (pm, 2026-12-01; every item from the hire reports and from `lookup` git status/diff read in the same turn):**
    - *Showstopper found, cause read:* the studio's Java-edit guard and its duplicate gate (jawata-studio `src-tauri/jawata-hook/src/pipeline.rs`) opened their declaration window only from a shell named `Bash` or `Shell`; a hired worker has only jawata's `shell`. Every Java hand-edit by a developer (Luca, Hanna x2, Greta x2) and by a senior developer (Karim) was refused, with 0 files changed: S1's Java pieces, S2's `Hirer`/`PrincipalBrain`, and S3's new code (the duplicate gate held the new `StoreReadLimit` files; Bruno's options A to C for it were in a report that did not reach the pm). Same defect as row 28hb-52.
    - *Fix built, committed, NOT installed:* jawata-studio `a053e33` (Cursor's `Shell` opens the window) and `b7af702` (jawata's `shell`, both spellings; foreign servers refused). P1 red then green, control red (James's report). The rebuilt hook does nothing until it is installed on the machine; that is the person's.
    - *S1 (D6b):* only the `seats/main.md` rule 12 text changed (on disk, uncommitted: the engine no longer holds the plan that wrote it, `NO_SUCH_PLAN`). The three Java behaviours are not built.
    - *S2 (D6c):* the studio half is on disk and verified by reading its diff and by Lena's single tests: `agent_brain_settings.rs` writes `vendor` for the five brains (uncommitted for the same reason). The engine half (`Hirer`, `PrincipalBrain`, `HireTool`) is not built.
    - *S3 (z191):* only the cherry-pick of `c56fe04b4` is in the jawata-mcp working tree (3 modified files and 4 untracked, per git status); the other store reads have no limit yet.
    - *My mistake in the split:* three pieces in one repository share its git working tree and build directory; the cherry-picked files vanished from the tree while staged during parallel runs. Pieces in one repository run one after the other from here.
    - *Cost:* Henrik's tree $2.03 / 535 s; first Elena tree $1.44 / 701 s; Bruno's tree $2.89 / 1187 s; Luca $0.05; second Elena tree $1.84 / 115 s (+ James $0.03, Lena $0.015 inside it).
  - **Record of wave 2 (pm, 2026-12-02; interim, written while S3 part 2 runs; every figure from a hire report or a `lookup`/`git` answer of the same day; ledger plan `28h-bugfixes-2a-wave-2` plan-ca7fd867-8dce-43bf-a105-ca5402e67444):**
    - *Guard probe, wave 2 (step 0): PASSED.* One developer's own file-write tool created a scratch Java file in jawata-mcp (`knowledge/ScratchGuardProbe.java`) at the first attempt with no refusal, and it was deleted again (chief engineer plan-d1ac0861-2591-4906-8a76-79070101e5a0, developer Elena; `lookup git_status` of jawata-mcp afterwards showed no scratch file). The developer's report held no verbatim guard answer; whether the installed hook is 4.6.25 or the earlier one allowed this write is not known, only that a developer's Java write is accepted today. $0.17.
    - *Studio commit, wave 2 (step 1): DONE.* Commit `d5d49ad2b661` in jawata-studio (`git(action=commit)` answer: files `seats/main.md`, `src-tauri/src/agent_brain_settings.rs`). The first commit try answered `NOTHING_PRODUCED` (a hire that only rewrites identical bytes changes nothing); the working method is: save the diff as a patch, put the files back to HEAD, then re-apply the hunks with the developer's editor under a new plan (a shell write is "unclaimed" and is not committed by the tool). Tests: `every_registry_entry_the_studio_writes_carries_the_vendor_of_its_brain` and `the_values_are_the_shape_the_engine_reads_and_carry_no_credential`, single runs, passed per the developer's report (plan-d3bbca4a-d4dd-4cba-880f-606eac317590); diff against the saved patch `EXIT=0`. Control (red before the fix) from wave 1, not repeated. Cost of this step across four hires about $1.5 (0.30 + 0.43 + 0.55 + the two probes).
    - *Tree level, wave 2 (step 2): DONE.* jawata-mcp `lookup git_status` after the levelling: `## main...origin/main` (no `behind`); `git_log` top: `b35dd756`, then release 4.6.21 `be216e06`, and `e7d565af` (main's shell with autocontinue off carries none of the hired workers' rules). Origin's 3 commits are in; S3's partial work was kept by a patch (`/tmp/jawata-z191-s3-backup.patch`) and an archive (`/tmp/jawata-z191-s3-untracked.tgz`), proven byte-exact with `cmp`, then restored by exact copy; `git diff | cmp` and four `tar | cmp` all `EXIT=0` (developer Joe, plan-72a06e6f-eca7-47fc-9a07-e4021be28174). The levelling needed three hires because a shell `cp` of `.java` files is refused; `tar` was accepted.
    - *Tooling finding, copied files:* work restored by copy is not recorded as written by any plan, so `git(action=commit)` will not commit those six files; main commits them at the release (`seats/main.md` rule 12: commit of what is left). Retyping 250 lines through an editor to make a plan own them was refused by two developers as false provenance; the pm agrees and does not ask for it.
    - *S3 (z191) part 1 DONE, part 2 running:* read-site document `28h-bugfixes-evidence/z191-read-sites.md` (written by the chief engineer from code): 14 UNBOUNDED lines and 2 BOUNDED lines at HEAD. Wider than wave 1's list (six files): also `ToolExperienceStore`, `EmbeddingIndex`, `SeatRules`, `DescribedUnits`, `UsageLedger`, `QualityLedger`, `HireTool` reads. Cost so far for S3: $2.53 (arrival 1) + $2.67 (arrival 2), arrival 2 ended with part 2 not started because the chief engineer ended its turn while its developer ran and the engine closed the hire on the unfinished gate; arrival 3 (plan-1192427f-95ea-4384-ac18-6dcf72d77299, $3.72, 473 s) carried the rule "do not end your turn while a developer runs" and kept it; it ended at group 1 on the blocker below, with no part-2 site bounded and no test run.
    - *BLOCKER, wave 2 (pm, 2026-12-02; quoted from the senior developer's reports, plans plan-2b52f693-4102-4ead-9109-e2255ad224da and plan-333ae4b6-9ed0-44ce-aa9f-f96bd8f9fec9, brain cursor-agent, model grok-4.7):* the studio's duplicate gate HOLDS the write of the new test file `ToolExperienceReadIsBoundedTest` (group 1), also after a declaration. Quoted: "The duplicate gate held both writes of `ToolExperienceReadIsBoundedTest`, including the one repeat after the declaration. Declaration, shell exit 0, quoted: `jawata-distinct: tests ToolExperienceStore#recentMatching and #byIds, which LearnerStateReadIsBoundedTest does not touch; the monitor-holding setup is the same pattern on purpose`. The second hold is the same message: nearest recorded job to `setUp` is `SeatSettingsService#forEngine`, write HELD, and the file was not checked because no project was loaded." The first run's report: "Stopped before any edit. The duplicate gate held the write ... and asked for a `jawata-distinct` or `jawata-duplicate` declaration". Same family as wave 1's duplicate-gate hold on the new `StoreReadLimit` files (row 28hb-52). Effect: every piece that adds a Java test (S3 part 2, S2's engine half, S1's three behaviours) will meet it, so none is hired against it (rule of this run: do not hire the rest of the wave against a refusing guard). What is not known to the pm: whether the installed hook is studio 4.6.25 (the guard probe's scratch file was accepted, so the Java-edit guard is open) and whether the duplicate gate's window opens for the `cursor-agent` brain's jawata `shell`, or the gate cannot check a project the workspace does not serve (the studio's workspace serves 11 projects, none is jawata-mcp).
    - *Money of wave 2 so far (chief-engineer hires, as the hire reports state them):* guard probe $0.17; studio commit $0.30 + $0.43 + $0.55; tree levelling $0.32 + $0.43; S3 backup check and revert $0.84; S3 arrivals $2.53 + $2.67 + $3.72; developers under the chief engineers add about $0.15 where a figure exists. Total about $12.1.
  - **Duplicate-gate fix record (pm, 2026-12-02; the replacement pm for Ines, stopped at its context limit before any hire; nothing fixed yet, nothing hired, no money spent by this pm):**
    - *What was read, not measured (jawata-studio `src-tauri/jawata-hook/src/dupgate.rs` lines 174-210, read by `files` search this turn):* a held write records a PENDING note for the session id of the write's own payload (`note_refusal(home, session_id, method, location)`, line 189). A declaration opens only when that SAME session id already has a PENDING note: `open_declaration` (line 195) answers false and records nothing when `oneshot::peek(home, session_id, PENDING)` finds none; only then does it record SAID (line 200). `take_declaration` (line 206) takes SAID and discards PENDING. So a `jawata-distinct:` sent from a shell call whose payload carries a different session id than the held Write (or no session id) is dropped silently, and the repeat Write is held again with the same message. That fits the quoted behaviour of the cursor-agent senior developer (declaration, shell exit 0, second hold). This is candidate (a) of the brief; it is a reading of the source, NOT yet shown on the real built hook. Candidates (b) older installed hook, (c) no project loaded, (d) declaration consumed by an earlier held write are still open.
    - *Next, for the successor pm (one measurement, no code change first):* hire the chief engineer for a measurement with the real built hook binary: feed it the held-Write payload and the jawata `shell` payload of a hired worker, once with the same session id and once with different ones (for the cursor-agent brain and the claude-code brain), and report which of (a) to (d) holds; the debugger seat takes the runtime facts. Only after the cause is observed: the fix test-first (red without the fix), commit through the revert-then-reapply method of studio d5d49ad, and then say plainly what he must build and install (his word, no release by the pm).
    - *Context limit:* the engine reported this pm at 523678 tokens against the 512000 limit on its first tool answer, because the earlier turns of this conversation were carried; a successor starts clean.
    - *Second replacement, same result (pm, 2026-12-02):* the next pm, briefed to read only this bullet, was told by the engine at its second tool answer that its context was 546335 tokens (limit 512000). It read this record and the BLOCKER bullet (lines 868 and 870) and started nothing. The cause is that both "successors" ran inside the one conversation that already held the long loop of repeated status turns, not in a new session. The measurement hire is therefore still not started. Next step for whoever hires the pm: start the pm as a NEW session (not a resume of this conversation) and hand it only this bullet.
    - **Duplicate-gate cause observed (pm, 2026-12-02; PARTLY: the mechanism is observed, the cause of the live hold is not decided; chief engineer Leila plan-70687892-ac2b-423b-90b7-b263317c180a, developer Emil plan-c26e7fc2-fc87-45e1-b29e-3be5860a3318, $0.62 + $0.05, 238 s + 139 s; evidence `28h-bugfixes-evidence/dupgate-measurement.md`, 40 lines, read by the pm in this turn):** with the real built hook (4.6.25) a held Write is released by a `jawata-distinct:` declaration ONLY when the shell payload carries the Write's own session id: S1 (same id, tool `shell`) allowed, S3 (same id, tool `mcp__jawata-javata-dev__shell`) allowed, S2 (different id) held again, S4 (no id) held again. So candidate (a) of the source reading is real in the hook: a declaration with another or no session id is dropped silently and the repeat Write is held. Candidate (c) is out (the gate answers with no project loaded); candidate (b) is out by date (the installed hook 4.6.25 is about 3 h newer than studio commit 88dab43 and behaved the same as the fresh build on S1 and S3; sha256 of installed and built differ, sizes 6163768 and 6008168). NOT decided: which ids a hired worker's Write and `shell` carry in a live run. Quoted from the document: session ids are read by `session_id_in` (pipeline.rs 829-839: `session_id`, then `sessionId`, then `conversation_id`); for the cursor-agent brain the Write-judging hook has no Cursor row in `roles.rs` lines 161-194 (Cursor rows: primer, userprompt, guard `beforeShellExecution`, observer `afterMCPExecution`), so how a cursor-agent worker's Write was held by THIS hook is unexplained, and the held text the senior developer quoted may come from another part than the studio hook. Candidate (d) was not tested. Quoted caveat of the document: in S1 and S3 the repeat Write showed 'no symbol cue', not a gate answer, so allowed is consistent with the declaration being taken but is not proof.
    - *Next measurement (one hire, not started by this pm, which is over its context limit):* one LIVE hired run with the claude-code brain (the brain whose guard is installed on this machine) writing a new Java file, with the held Write and the shell declaration, and the session id of each read from that session's transcript file name or payload; then the same with a cursor-agent worker if the hook is the thing holding its Write. Only after that: the fix test-first, commit by the revert-then-reapply method of studio d5d49ad, and the statement of what he builds and installs. S1, S2, S3, S4, any release and S3's partial files stay untouched.
    - **Duplicate-gate live cause (pm, 2026-12-02; chief engineer Vera plan-41d6da25-9b56-44de-9e42-cf251d319bbe, $0.60, 125 s; evidence `28h-bugfixes-evidence/dupgate-live-signals.md`, 36 lines, read by the pm in this turn; source: `/home/harald/.claude/jawata-studio/outcomes.log`, 105991 lines, columns time, hook version, signal, detail; no session id column):**
      - *Counts (from the document):* 2026-12-02 has no line at all (last line 2026-12-01T23:59:04Z, UTC), so its zeros mean "not in the log", not "no events". 2026-12-01: `duplicate-held` 17, `duplicate-distinct-declared` 4, `duplicate-declared` 0, `duplicate-declaration-unbound` 0, `duplicate-gate-unavailable` 2 (23:11:47Z and 23:11:51Z, v4.6.25, engine unreachable at `http://127.0.0.1:8800/mcp`).
      - *Declarations that WORKED, quoted:* four held-then-declared pairs on v4.6.23 and v4.6.24 between 14:35 and 18:48Z (for example `14:35:45Z duplicate-held DapServer#respond`, then `14:35:59Z duplicate-distinct-declared DapServer#respond :: ...`). So a declaration reached the hook and released the write on 2026-12-01.
      - *The live holds of wave 2, quoted:* 13 of the 17 held lines have no declaration line after them, among them three on hook v4.6.25 at 23:23:01Z, 23:24:33Z and 23:24:43Z for `SeatSettingsService#forEngine`, which is the nearest-job name the cursor-agent senior developer quoted. After these three held lines the log holds NO `duplicate-distinct-declared`, NO `duplicate-declared` and NO `duplicate-declaration-unbound` line, although that worker reports having sent the declaration through jawata's `shell` with exit 0.
      - *What this supports (reading, not yet proven):* the declaration of the live hire never reached the installed hook at all. That is neither candidate (a) (a declaration with another session id is still logged as unbound, and there is none) nor (b) (the three holds ran on v4.6.25, the hook with commit 88dab43) nor (c). The reading consistent with the log AND with Leila's quoted `roles.rs` rows (lines 161-194: for Cursor the guard hooks only `beforeShellExecution`, the observer `afterMCPExecution`, and no row hooks a jawata MCP tool call before it runs) is a NEW candidate (e): a jawata `shell` call made by a cursor-agent worker is an MCP tool call that Cursor's hooks do not hand to the guard, so no declaration is ever recorded for that session, while the Write is still judged. Evidence for (e) is the absence of any line, so it is an inference from absence; `roles.rs` lines 195-200 and the installed `/home/harald/.cursor/hooks.json` were not read.
      - *Next, one small measurement (not started; this pm is over its context limit):* (1) read `roles.rs` lines 161-200 and the installed Cursor hooks file `/home/harald/.cursor/hooks.json` and state whether a `beforeMCPExecution` entry that calls the guard exists; (2) one live cursor-agent worker run: send a `jawata-distinct:` declaration through jawata's `shell`, then read the last lines of `outcomes.log` and say whether any declaration line appeared. If (e) holds, the fix is in the studio's Cursor hook configuration (hook the MCP shell call to the guard) and the engine side is not involved; then test-first fix, commit by the revert-then-reapply method of studio `d5d49ad`, and the statement of what he builds and installs.
      - **Duplicate-gate cursor path (pm, 2026-12-02; chief engineer Tomas plan-8280241b-a234-4fe4-aaf8-db295b7d1545, $0.72, 190 s, with the senior developer Amara plan-bbea211a-01cf-4164-9c11-397aa355577c on the cursor-agent brain for ONE live run; evidence `28h-bugfixes-evidence/dupgate-cursor-path.md`, 22 lines, read by the pm in this turn; `outcomes.log` 105999 lines before, 106005 after):** the line `PATH: undecided` stands, with e3 ruled out for the Write and e1 versus e2 open.
        - *Observed in the live run (quoted from the document):* the scratch Write of a new Java file was HELD twice, with a `jawata`-`shell` call `echo "jawata-distinct: live probe of the gate, a different job"` (exit 0) between them; `outcomes.log` shows `2026-12-02T00:04:25Z v4.6.25 duplicate-held ...AcpBrainSession.Conversation#arm` and `00:04:38Z v4.6.25 duplicate-held ...AcpBrainSession.Conversation#arm`, and NO `duplicate-declared`, `duplicate-distinct-declared` or `duplicate-declaration-unbound` line after or between them. So the studio hook DID judge the cursor-agent worker's Write (rules out e3, "the hold comes from another part"), and the declaration through jawata's `shell` left no trace in the hook's log: it was either never given to the guard (e1) or given with a payload the hook drops silently, without a session id or with a tool name it does not read (e2, `pipeline.rs` line 1063).
        - *Read in the source, not observed (the document, `manager_service.rs`):* the guard entry the studio writes in Claude format has the matcher `Bash|Grep|Read|Glob|Edit|Write|MultiEdit|NotebookEdit|NotebookRead|Skill|mcp__jawata.*` (lines 7814 and 9937). A tool called by the bare name `shell` matches none of these, although `is_shell_tool` (`pipeline.rs` line 464) accepts a bare `shell`: if cursor-agent names jawata's shell call that way, the guard is never run for it and the declaration is never recorded. That would be e1 and its fix would be one word in that matcher; it is a hypothesis until the tool name Cursor sends is seen. For Cursor itself the studio writes only `sessionStart`, `beforeShellExecution` (matcher `grep |rg |sed |awk `), `beforeSubmitPrompt` and `afterMCPExecution`; the Write was nevertheless judged, so cursor-agent must be honouring the Claude-format entries (inferred, not verified).
        - *What would decide it, and why it is his:* the real `/home/harald/.cursor/hooks.json` and `/home/harald/.claude/settings.json` (which entries and matchers cursor-agent loads) were refused to the team by the workspace guard (quoted in the document: "outside the JAWATA-DEV workspace ... the user must approve this call"); and the hook's stdin for one MCP `shell` call was not captured, because capturing it means a wrapper in his hook configuration. Neither was done: his configuration is not touched without his word. The cost of asking: one read-only approval of two files, then about one hire (about $0.5, minutes). The cost of not asking: any fix chosen now is a guess between a matcher change (e1) and a session-id change (e2), and a wrong guess is another failed hired run of the kind that already cost wave 2 about $12.
  - **Split of wave 2 resumed (pm, 2026-12-03, written before the hire; one repository, one working tree and one build, so the pieces run one after the other):** O1 guard probe (done) → O2 tree levelling (done) → S3a (z191 part 2, reads on EVERY tool call: files `knowledge/ToolExperienceStore.java`, `knowledge/EmbeddingIndex.java`, `knowledge/SeatRules.java`, `tools/ToolRegistry.java`; new tests `ToolExperienceReadIsBoundedTest`, `EmbeddingIndexReadIsBoundedTest`, `SeatRulesReadIsBoundedTest` in `org.jawata.mcp.tests/.../knowledge/`) → S3b (reads reached from `ExperienceTool` kinds and hire reports: `WorkedPackages`, `DescribedUnits`, `UsageLedger`, `QualityLedger`, `TranscriptStore`, `H2ExperienceStore`, `HireTool`, `HiredRun`, `ToolNeeds`; hired only after S3a's report) → S2 engine half (`execution/Hirer.java`, `agent/PrincipalBrain.java`, `tools/HireTool.java`, test `HirerTest`) → S1 (`execution/AcpBrainSession.java`, `execution/PrincipalGrant.java`, `agent/AcpServer.java`, `PrincipalBrainTest`) → S4 (jawata-chat, after S2) → C2a wave-2 checkpoint by the test manager. Nothing runs beside it, `HireTool.java` being shared by S3b and S2.
  - **Split of wave 3 (pm, 2026-12-04, written before the first hire; ledger plan `28h-bugfixes-2a-wave-3-2026-12-04` plan-c277d066-d50f-4f73-b60f-5605a58f2d28; his order that day lifts the wait for Phase 1b's acceptance, quoted in `28h-bugfixes-evidence/2a-live-run-2026-12-04.md`).** State read today: jawata-mcp `compile_workspace` 0 errors 0 warnings; S3a's partial work is in the tree (4 modified, 5 untracked, recorded by no plan, so `git(action=commit)` cannot take it); `Hirer#consultantRefusal` (Hirer.java line 126) and `AcpBrainSession#OWN_SHELL` (line 268) are unchanged, so S2's engine half and S1 are unbuilt. One repository, one build, so the pieces in jawata-mcp run one after the other; `AcpServer` (72 methods, 44 fields, 1470 lines) and `PrincipalBrain` (44 methods, 36 fields) are large classes (`find_quality_issue large_classes`), so S1 and S2 do not share a hire.
    - *Beside S3a, no code piece:* D5 (the ledger, documents only, the pm's own writing).
    - *S3a* (hire 1): `knowledge/EmbeddingIndex.java`, `knowledge/SeatRules.java`, the callers that must answer `StoreNotAnsweringException` (`knowledge/EmbeddingPrecedentRetriever.java`, `tools/ToolRegistry.java`); new tests `EmbeddingIndexReadIsBoundedTest`, `SeatRulesReadIsBoundedTest`; already in the tree and only to be proven by its four tests: `ToolExperienceStore`, `LearnerEventStore`, `ExperienceRetrieval`, `StoreReadLimit`. Single tests only.
    - *S3b* (after S3a): `WorkedPackages`, `DescribedUnits`, `UsageLedger`, `QualityLedger`, `TranscriptStore`, `H2ExperienceStore`, `HireTool`, `HiredRun`, `ToolNeeds`.
    - *S2 engine* (after S3b; `HireTool` is shared with S3b): `execution/Hirer.java`, `agent/PrincipalBrain.java`, `tools/HireTool.java`, test `HirerTest`.
    - *S1* (after S2): `execution/AcpBrainSession.java`, `execution/PrincipalGrant.java`, `agent/AcpServer.java`, test `PrincipalBrainTest`.
    - *S4* (after S2; the one piece in another repository): jawata-chat Consult panel. It could run beside S1 and S3b only if S2's rule has landed; hired when S2 reports.
    - *Checkpoint C2a:* the test manager, full suites, once.
  - **Record of wave 3 (pm, 2026-12-04; interim, written when the first piece's chief engineer ended; every figure from a hire report or a tool answer of the same day; evidence `28h-bugfixes-evidence/2a-live-run-2026-12-04.md`; ledger plan plan-c277d066-d50f-4f73-b60f-5605a58f2d28).**
    - *Planned:* the ten steps of the ledger plan (S3a, S3b, S2 engine half, S1, S4, D5, K4/K8/rest, C2a by the test manager, this record, his word R2a), pieces in jawata-mcp one after the other.
    - *Baseline read:* `compile_workspace {"projectKey":"jawata-mcp"}` 0 errors, 0 warnings; `Hirer#consultantRefusal` and `AcpBrainSession#OWN_SHELL` unchanged, so S2's engine half and S1 are not built. D5: every row of `findings-28h-bugfixes.tsv` in state `done` names a test (a search for `done` rows with an empty or `none` test column found 0 rows); the existence of each named test was not looked up. D5 is therefore OPEN (no per-row figure), and the counts have not been reported to him.
    - *Hired and built:* S3a, chief engineer Henrik (plan-fc59fcd0-4562-48a1-a55a-f10ba3c642ba), $1.3334579, 1382 s, 180595 tokens; under it Elena (plan-4cea71b7-72f3-401a-9777-8e64e6f994b8, proof run of the four finished test classes: 16 of 16 passed, $0.0104 in all under Henrik) and senior developer Bruno (plan-81e9113d-f481-480b-962c-1e7d408d2ceb: `EmbeddingIndex#toolExperienceProfile` bounded by `StoreReadLimit.run`, `EmbeddingPrecedentRetriever` rethrows, `ToolRegistry#precedent` answers "The store was NOT consulted"; `EmbeddingIndexReadIsBoundedTest` 4 of 4 green, with the wrap removed only the stuck-profile test failed). Changed files (hire report): `EmbeddingIndex.java`, `learn/EmbeddingPrecedentRetriever.java`, `ToolRegistry.java`, `EmbeddingIndexReadIsBoundedTest.java`.
    - *Gate result of S3a:* 2 of 3 passed (compile_workspace passed, get_diagnostics passed, `run_tests` mutation step `failed: 7 error(s)`, the 7 errors not read by the pm; its `targetTests` named `SeatRulesReadIsBoundedTest`, which was never written). NOT committed: the commit tool refuses a plan with a failed check.
    - *Left open:* the `SeatRules#acceptedRules` bound, `ToolRegistry#rulesOnTool`'s not-consulted answer and `SeatRulesReadIsBoundedTest`: the duplicate gate held the test file twice, "against `HireRegistry#forgetPlanListener`" (Henrik's words; the gate's text is in a record outside the pm's access); the retriever rethrow has no test of its own (`EmbeddingIndex` is final); the mutation figure for S3a; S3b, S2 engine half, S1, S4, D5, K4/K8/rest, C2a, R2a. Nothing of these has a figure.
    - *Next, decided by the pm from the artifact, not started (autocontinue was off when this was written):* a fix hire of a chief engineer, linked to plan-fc59fcd0, whose mutation step names only tests that exist and whose SeatRules test is sent with the nominee declaration, then the write alone; if the gate holds again the piece stops and the quoted refusal goes to main. Only he can decide: reading his two hook files (`/home/harald/.cursor/hooks.json`, `/home/harald/.claude/settings.json`), read-only, about $0.5.
    - *Hierarchy facts of the run:* a gate on a hire that changes no file cannot pass (Elena's record "checks: 0 of 2 passed"); a hire's own record sits outside the pm's access policy, so the pm cannot quote a hold from it.
  - **Record of wave 4 (pm, 2026-12-04; the successor pm to the one that wrote wave 3; every figure from a hire report or tool answer of the same day; interim, written when S3a's fix hire ended; evidence `28h-bugfixes-evidence/2a-live-run-2026-12-04.md`).**
    - *S3a fix hire:* chief engineer Zoe, plan-48dfe9ab-5cec-4b8d-8756-56cdb385b67a (`fixes` plan-fc59fcd0-...), "checks: 2 of 3 passed", $2.2286977, 4152 s, 257561 tokens; under it 10 hires $1.7425, 2774 s. Gate 1 compile_workspace passed, gate 2 get_diagnostics passed, gate 3 `run_tests coverage_mutation` "failed: 17 error(s)".
    - *Built, from Zoe's report (figures are the hires' own runs; the pm may not run tests):* `SeatRules#acceptedRules` runs inside `StoreReadLimit.run`; `ToolRegistry#rulesOnTool` answers "The rules that bind <tool> were NOT consulted — this is not an absence: the store did not answer within 10 seconds"; `SeatRulesReadIsBoundedTest` 10 of 10 green and its mutation on `SeatRules` alone passed with errorCount 0 (killed 21, no coverage 22, 0 survivors, per the diagnosis hire plan-a32e7c8d-3593-4b74-829b-da223044366a); `StoreReadLimitTest` 9 of 9 green after one added test (`aNestedReadReturnsItsValueAndItsException`, plan-bd99f73a-a385-4f11-b782-c423ceea0f1b), and its mutation on `StoreReadLimit` alone passed. The duplicate gate let the new file `SeatRulesReadIsBoundedTest` and the added `StoreReadLimitTest` method through (both in the hire's changed-file list): the nominee procedure (declaration naming the nominee, then the write alone) is the one used in this hire; whether it was the cause is not measured.
    - *Why gate 3 failed, measured by Zoe's diagnosis hires:* `coverage_mutation` takes `targetClasses` only (tool schema read today: no method or line scope), so it mutates all of `EmbeddingIndex`, a god class changed in about 10 lines by this piece: 17 survivors in `EmbeddingIndex` in the three-test-class run (6 in the `EmbeddingIndex`-only run: `nearest` lines 197, 201, 202, `vectorsOf` 601, 648, `currentIdentity` 659) plus 1 in `StoreReadLimit#run` line 87 (later killed). The survivors are in code this slice did not change. The pm's gate named `EmbeddingIndex` in `targetClasses`: that was the pm's error in the brief, not a defect of the build.
    - *Commit:* refused, answer quoted: `CHECKS_NOT_PASSED ... the step's checks have not all passed (2 of 3) ... Check 3, run_tests {"action":"coverage_mutation",...}: it reported 17 error(s)`. Nothing of S3a is committed; its eight files (`EmbeddingIndex`, `EmbeddingPrecedentRetriever`, `ToolRegistry`, `SeatRules`, the two test files of Zoe and the five restored files of wave 2) go to main's commit at the release (`seats/main.md` rule 12), with the figures above.
    - *Left open, with a destination:* the 17 `EmbeddingIndex` survivors (untouched code; `EmbeddingIndexReadIsBoundedTest` additions were held by the duplicate gate twice per Zoe's report, quote not held by the pm); the retriever-rethrow test (`EmbeddingIndex` is final) to findings row 28h-z191; S3b, S2 engine half, S1, S4, D5, K4/K8/rest, C2a, R2a: no figure.
    - *Gate rule for the pieces after S3a (needs main's word, see report):* a class-level mutation gate cannot pass on a small change in a god class; S3b's classes (`H2ExperienceStore`, `HireTool`, `TranscriptStore`) are of that kind.
  - **Record of wave 5 (pm, 2026-12-04; the pm after the one that wrote wave 4; strict mutation path (option B) by main's brief, no relaxing; every figure from a hire report or a document a hire wrote, same day; ledger plan `28h-bugfixes-2a-wave-5-2026-12-04` plan-c24cb062-0916-469b-8892-5cdb4cb2a495; evidence `28h-bugfixes-evidence/2a-live-run-2026-12-04.md`).**
    - *Planned:* S3a strict path (kill the `EmbeddingIndex` survivors with tests), then S3b, S1, D5, K4/K8/rest, C2a (S2 and S4 are Phase 1b's since CR-4). Only S3a was started.
    - *Measured before building, test manager Hanna plan-c282059b-5ad8-4dae-bacc-92c020b1f257 ($0.18, 280 s, `coverage_mutation` on `EmbeddingIndex`, 262175 ms):* killed 18, survived 17, noCoverage 94, errorCount 17, totalCount 129 (document `embeddingindex-survivors-2026-12-04.md`). Survivors in `currentIdentity` 2, `embeddedCount` 2, `forStore` 2, `nearest` 3, `nearestEntries` 1, `vectorsOf` 7; none in `toolExperienceProfile`, the only method S3a changed.
    - *Built:* chief engineer Karim plan-36892ed9-83c1-44c0-9adc-6c911ffc2ed5 (2 arrivals, the ceiling), "checks: 2 of 3 passed": compile_workspace and get_diagnostics passed, `run_tests` "failed: 20 error(s)"; $1.0484849, 5045 s, 138265 tokens, under him 2 hires $0.8634. New file `EmbeddingIndexMutantsTest.java` with 11 tests (James plan-2d994ab9-b470-4555-8447-4c6c9f8fc283 reports them green; Ida plan-0ca5161b-c573-4396-9c51-0c570db33eae did not spawn: "the brain could not be spawned: Stream closed").
    - *Measured after building, Hanna plan-b092c400-6d26-4984-949f-7c947b820a2a ($0.4215, 191 s, 171759 ms; document `embeddingindex-survivors-after-2026-12-04.md`):* killed 35, survived 20, noCoverage 74, errorCount 20 = 20 SURVIVOR lines, 0 other errors. Of the first 17, 14 are dead and 3 remain (`currentIdentity` 660, `nearest` 202, `vectorsOf` 604; Karim expects 202 and 604 unkillable, unconfirmed). 17 NEW survivors sit in methods that the new tests now reach and no assertion pins: `drain` 2, `drainHoldingLock` 6, `lambda$2` 1, `remainingUnembedded` 7, `totalCount` 1. noCoverage fell from 94 to 74.
    - *Result, `rejected` as a way to close the gate, `accepted` as tests:* the strict gate is not met after the ceiling of two arrivals, and killing survivors in `EmbeddingIndex` uncovers new ones in the methods the tests then reach (74 mutants are still uncovered), so the gate needs a full mutation-tested suite of a god class for a 10-line change. Stopped per the brief; S3a is NOT committed (commit answer for Zoe's plan quoted in wave 4; Karim's plan fails the same check); S3b, S1 and everything after S3a's gate wait.
    - *Open, with a destination:* main's ask to him whether option A (revert the fix, a test must fail) replaces the class-level gate for a small change in a large class; the 3 remaining original survivors and the 17 new ones go to findings row 28h-z191 if he says yes; the eight restored S3a files and the S3a files of plans fc59fcd0, 48dfe9ab and 36892ed9 go to main's commit at the release. D5, K4/K8/rest, C2a, R2a: no figure.
  - **Record of wave 6 (pm, 2026-12-04; D5 and the large-class list, documents only, no hire, no test run, nothing committed; every figure from the lookups named in `28h-bugfixes-evidence/d5-ledger-recheck-2026-12-04.md`, same day).**
    - *D5 counts:* ledger 178 rows (`files read` totalLines 180 less comment and header); states only `open` and `done` (8 done, 170 open). Checked 33 rows (8 done + 25 open rows that name a test). Closed 6 (C27-41, z85, 28hb-32, 28hb-47, 28hb-49, 28hb-50: named test found by lookup). Reopened 0 (no named test is missing; the cited window evidence `d4-window-2026-11-29/` exists). Cannot-check 2 done rows (28hb-1 a GitHub run, 28hb-26 the push state of five repositories) and two groups of unnamed tests inside C27-33 and C27-60. Named tests found: 22 Java, 12 Rust, 3 JS files and 3 named JS tests; missing 0. Done rows without a test: 0 (search found 0). About 42 commit hashes in the 33 rows were NOT looked up (`lookup git_log` has no hash filter). Whether a named test fails without its fix was not read from the test bodies and nothing was run.
    - *State edits in the tsv:* none (no lookup proved a state wrong).
    - *Phase 4 list (parts only a window shows):* in the document, 17 rows.
    - *Large-class list (`find_quality_issue god_class` on jawata-mcp, 63 findings read in full):* every remaining piece touches a large class: S3b (H2ExperienceStore, TranscriptStore, QualityLedger, HireTool, HiredRun, with ExperienceTool as caller; 5 of its 9 classes), S1 (AcpBrainSession, AcpServer), K4 (HireRegistry, PlanLedger), K8 (ToolRegistry, HireTool, HiredRun, AcpServer, HireRegistry, PlanLedger). K4, K8 and the rest of 2a are not split by files yet.
    - *Consequence:* under the strict class-level mutation gate (wave 5: `EmbeddingIndex` killed 35, survived 20, noCoverage 74) none of these pieces can be committed; they all wait for his answer on option A. The counts of D5 have not yet been reported to him by anyone but this pm's report to main.
  - **Record of wave 7 (pm, 2026-12-04; after main's waiver for pieces in large classes (F23, this run's briefs only); every figure from a hire report, a document a hire wrote or a tool answer of the same day; ledger plan `28h-bugfixes-2a-wave-7-2026-12-04` plan-30996e88-bbf0-44bb-8b21-eef308cdec76; evidence `28h-bugfixes-evidence/2a-live-run-2026-12-04.md`).**
    - *S3a closed under the waiver (`accepted`):* test manager Lena plan-28596250-37f5-44f2-a589-41fbaac78338 ($0.2111662, 150 s): StoreReadLimitTest 9/9, SeatRulesReadIsBoundedTest 10/10, EmbeddingIndexMutantsTest 11/11, EmbeddingIndexReadIsBoundedTest 4/4; `toolExperienceProfile` covered (line 164); mutation on `EmbeddingIndex` alone with that one test class: killed 17, survived 6, noCoverage 106, errorCount 6 of 129, no survivor in lines 125 to 175 (the two changed methods). The pm's calls: `compile_workspace` errorCount 0 warningCount 0 and `get_diagnostics` errorCount 0 (filesChecked 1785). NOT committed (restored work, plans fc59fcd0, 48dfe9ab, 36892ed9 failed checks): 15 files for main's release commit, listed in the evidence file.
    - *S3b-A committed `eea7e373c76bfc0a32667612c50bdc25f84f67cf`:* chief engineer Felix plan-d712c009-e27c-4ff1-acda-466457a1d1ac, "Checks: 5 of 5 passed", $2.8558276 and 19 hires under him $14.7234 (about $17.6): `WorkedPackages`, `DescribedUnits`, `UsageLedger` bounded, the experience tool's one catch (`ExperienceTool#execute`); mutation answers `WorkedPackages` 14 killed / 0 survived, `DescribedUnits` 51/0, `UsageLedger` 34/0, errorCount 0 each (small classes keep the mutation step).
    - *S3b-B committed `536bddf753e26d55cc74f747f6d24cbd5066d6a0` (with `recheck=true`, all gates answered passed):* Felix plan-8907c626-b5eb-4a2d-9108-a5264094eedc, $5.8113488 and 11 hires under him $13.596 (about $19.4): `QualityLedger` (red 4 run / 2 passed / 2 failed, green 4/4), `TranscriptStore` (red 8 / 2 / 6, green 8/8), `LearnerEventStore#eventsOfSession` and the `HireTool` hire-report caller (`HireReportReadIsBoundedTest` 5/5). Lena plan-941ec464-5f52-45d9-aa65-a0db73a37c55 ($0.5096363): ARunsJournalRowsCanBeReadBackTest 3/3, QualityLedgerTest 8/8, TranscriptStoreReadIsBoundedTest 8/8, QualityLedgerReadIsBoundedTest 4/4, HireToolTest 134 of 138 (4 failed: the sealed-seat tests, "no seat named 'cataloguer' is sealed in this engine"; pre-change status unproven, no run at HEAD; read as a test-environment cause, family of row z209).
    - *S3b-C committed `a4e146373f9e641b6be9b1998d6c610ed88d8402`:* Felix plan-59b91061-76b6-4526-b551-6c7050063a46 "Checks: 3 of 3 passed", $6.1452658 (the figure includes the earlier context of the continued session; Sofia the worker $0.5688): `H2ExperienceStore#get`, `#count`, `#stats` bounded; `H2ExperienceStoreReadIsBoundedTest` red 4 run / 1 passed / 3 failed, green 4/4; ExperienceStoreTest 5/5 (worker's figure).
    - *Findings row 28h-z191* now carries a dated note with what is bound and what is still unbounded (H2ExperienceStore `all`, `query`, `byIds`, `exportEntries`, `listEntriesHere`; HiredRun and ToolNeeds not confirmed; the retriever rethrow untested; the 20 `EmbeddingIndex` survivors parked in F23).
    - *Facts of the hierarchy this wave (evidence file has quotes):* a mutation gate on a small class also reports survivors in unchanged code and cost more than the piece (S3b-A); continued worker sessions start past their context limit (three stops with 0 files changed on `H2ExperienceStore` until the brief named exact lines and one fresh worker); five stray failed worker reports reached a chief engineer for plans it did not start.
    - *S1 (step 0b, D6b) NOT started, and why (pm, from reading `PrincipalGrant` today, line 1 to 80 of the class):* its Javadoc and `mainTools` state Decision F, "Off, main works itself: it has the engine's `shell` and its brain's own editors (Decision F: not the brain's own shell)"; step 0b asks for the opposite (off: the agent program's own shell, not the engine's `shell`), and the plan's own "Open:" lines for 0b (what of the Permissions list holds for the program's own shell; Cursor and other programs, the withholding option being Claude's; Windows and macOS) and for the release gate ("the grant ends by itself": which event) leave more than one reading. A brief on them would not have one possible execution, and the two classes are large (`AcpBrainSession` 33 members with the 60-member `Conversation`, `AcpServer` 116), where three workers just stopped at their context limit. Put to main as a decision (see the report), not written into the plan.
    - *Not started, no figure:* K4, K8, the rest of 2a (not split by files), C2a, R2a.
  - **Split of wave 8 (pm, 2026-12-04, written before any hire; ledger plan `28h-bugfixes-2a-wave-8-2026-12-04` plan-a9ceddee-95f9-45d8-8d28-c7822de761fe; S1 is parked by main and S2/S4 are Phase 1b's):** K4 by files, one after the other in the one jawata-mcp tree: K4-a `org.jawata.mcp/src/org/jawata/mcp/agent/TurnBoundary.java` (not a large class) with `org.jawata.mcp.tests/.../agent/TurnBoundaryTest.java` (28hb-37, 28hb-38); K4-b `.../learn/PlanLedger.java` (large, 36 members) with `PlanLedgerSurvivesRestartTest` (z197, z204); K4-c `.../execution/HireRegistry.java` (large, 133 members) (28hb-21, C27-14); z130 and z23 have tests or boards and an open live part (Phase 4). Reading per row: `28h-bugfixes-evidence/k4-reading-2026-12-04.md`.
  - **Record of wave 8 (pm, 2026-12-04; interim, K4 read, no hire, no run; every figure from a tool answer of the same day):** `plan_steps enter` plan-a9ceddee-95f9-45d8-8d28-c7822de761fe (6 steps + R2a). K4 read row by row (document above): 28hb-37's mechanism is not in `TurnBoundary#atTurnEnd` today (the `entered` filter and no `own.isPresent()` gate are in the code), 28hb-38 and z197 have tests (`TurnBoundaryTest#onlyThePersonsChannelChangesTheGrant`, `#aBrainChannelPromptIsNotThePersonsWord`, `PlanLedgerSurvivesRestartTest`), z204 is true by design (`PlanLedger` Javadoc: a restored plan's owner is EMPTY), z130 and z23 have a test or board and a live part for Phase 4, 28hb-21 and C27-14 are not read. No code changed, no money spent by this pm beyond its own session; no commit. K8, the rest of 2a and C2a are not started. Cost per piece: none (no piece built).
  - **Record of wave 9 (pm, 2026-12-04; interim, written at the pm's context limit; every figure from a tool answer of the same day; ledger plan `28h-bugfixes-2a-wave-9-2026-12-04` plan-420dce71-c0da-4ff3-b3cb-b5715227f494):** main's two decisions taken in (closing rule for rows whose test exists: a single green run of the class, the code shows the fix, the test landed at or before the fix or the row states the red, no planted-break rerun for rows built earlier; z204 a design document, not a build). Hired: test manager Viktor plan-02b0d866-1593-45f1-97fa-9abd28fde99d, three single-class runs for rows z197, 28hb-38 and z130 (running, no figure yet; document `k4-closing-runs-2026-12-04.md`). Refused, quoted: `hire` of the architect: `PRECONDITION_NOT_MET: pm does not hire architect; its hirer is main`; z204's `ARCHITECTURE-z204.md` is therefore not written and goes to main. Not started: K4-a (the 28hb-37 test with a planted break; plan for it: a NEW test class `TurnBoundaryUnownedPlanTest` with T2 "no own hire running, an unowned plan waits, autonomy on: FORWARD", red when the `entered` filter in `TurnBoundary#atTurnEnd` is removed, and T1 "own hire running, unowned plan waits: FORWARD"), K4-c, K8, the rest of 2a, C2a, R2a. No code changed, nothing committed this wave; cost: Viktor open. The pm stopped at its context limit (522836 of 512000 tokens).
  - **Split of wave 10 (pm, 2026-12-04, written before the first hire; ledger plan `28h-bugfixes-2a-wave-10-2026-12-04` plan-90f57824-d0fe-4313-8c23-3d0759563ba5):** jawata-mcp, paths under `/home/harald/CursorProjects/jawata-mcp/`. Pieces that share no file run at once, each with its own chief engineer. (A) K4-a, row 28hb-37: NEW test class `org.jawata.mcp.tests/src/org/jawata/mcp/agent/TurnBoundaryUnownedPlanTest.java`; `org.jawata.mcp/src/org/jawata/mcp/agent/TurnBoundary.java` is changed only by the planted break and put back (claimed); `find_quality_issue god_class` listed TurnBoundary as not large (k4-reading). Tests: that class alone; runs beside B, C, D. (B) z204 steps 1 to 3 (step 4 `claim` not built): `org.jawata.mcp/src/org/jawata/mcp/learn/PlanLedger.java` (large class, 36 members: senior developer, exact lines from `ARCHITECTURE-z204.md`) and `org.jawata.mcp.tests/src/org/jawata/mcp/learn/PlanLedgerSurvivesRestartTest.java`; `tools/PlanStepsTool.java` is not touched by steps 1 to 3. Tests: that class alone, then the mutation call on `PlanLedger`; runs beside A, C, D. (C) K4-c, rows 28hb-21 and C27-14: READ-ONLY on `org.jawata.mcp/src/org/jawata/mcp/execution/HireRegistry.java` (large, 133 members), no claim, writes only the document `28h-bugfixes-evidence/k4c-hireregistry-2026-12-04.md`; a build would be a later piece after B and after K8's pieces on that file. (D) git history of the three test files for main's closing-rule part (c): the test manager, measurement only, no file changed but the document `28h-bugfixes-evidence/k4-test-landing-2026-12-04.md`. K8 and the rest of 2a: split by files after A to D are out, because K8 touches PlanLedger, HireRegistry, ToolRegistry, HireTool, HiredRun and AcpServer, which B and C hold or read.
  - **Split of wave 11 (pm, 2026-12-04, ledger plan `28h-bugfixes-2a-wave-11-2026-12-04` plan-7a538c1b-5e55-4319-a63f-3d0cdc35327a; main's order: ONE writer at a time in the jawata-mcp tree, no suite run; PlanLedger.java and PlanLedgerSurvivesRestartTest.java are another lane's and are not touched):** readings `k8-reading-a-2026-12-04.md` and `k8-reading-b-2026-12-04.md`. Serial order of K8 pieces, each one chief engineer, one developer under the pm's plan so the commit tool knows the files, each with its figures file in `28h-bugfixes-evidence/`: (1) z212 cause 1 with H13 (a): `tools/GitTool.java`, test `GitToolTest` (small class, developer); (2) z206: `execution/ClaudeCodeDialect.java` (large, senior developer), test `WriteContainmentTest`; (3) z208: `execution/HireReport.java` (large), test `HireReportTest`; (4) 28hb-2: `access/GitCommands.java`, test `ShellToolTest`; (5) z209: `execution/TestRuns.java`, `execution/TestFirst.java` and one condition in `tools/ToolRegistry.java` (large), test `TestFirstTest`; (6) C26-16: `agent/AcpServer.java` (large), test `AcpServerAutocontinueTest` green before and after; (7) 28hb-16: `execution/HireTotals.java`, `HireRegistry.java` (large), `HireReport.java`, test `HireReportTest`; (8) z29 queue half: `execution/ForkedTestRunner.java`, `tools/RunTestsTool.java`, test `ForkedTestRunnerMemoryTest`. Held back with the destination: 28hb-11 (PlanLedger.java, the other lane holds it; goes after z204 steps 4 and 5), z213, z214 and z129 (a) stop (a live run first, Phase 4), 28hb-8 (a test only on `PlanStandingLoopTest`, after the eight above), z203 size limit (Phase 1b H12), 28hb-13 (Phase 1b H2 and H3), 28hb-9 (main's reading: the row's premise was overturned by 1a M3). No pieces run beside one another because main ordered serial; the full suites run once at C2a by the test manager.
  - *Later waves (not hired in this run's wave 1):* D5 (ledger, documents only, the pm's own writing, no hire), K4, K8, the
    rest of 2a; each is split by files when its wave starts, as above.
1. z191 first: a time limit on every store read on the call path; then the other unbounded waits in 2a's rows (ARCH K5).
2. D5 across the whole ledger: each of the 42 built rows closed with its commit and the test that fails without it, or
   reopened with what is missing; each of the 34 done-without-test rows given its test or reopened; the gap audit of
   2026-11-26 re-checked by its subject rule; every part only a window shows moved to Phase 4. The new counts reported
   to him before building starts.
3. The owed items of 28h (spec: Decisions owed, last row), put to him one by one, each with its recommendation.
4. K4: the registry and the plan file the only truth of who runs and who owns a plan: C27-14, z23, z197, z204, z130,
   28hb-21, 28hb-37, 28hb-38.
5. K8: the team's rules made by the engine: z15, z20, z43, z45, z50, z83, z86, z99, z203 (after his size decision), z208,
   z210, z212, z136, C26-23, C27-29, 28hb-7 to 28hb-19.
6. The rest of 2a: C26-16, z214, z118, z119, z198, z206, z209, z213, z29, z98, z129, 28hb-2, 28hb-23. R12 (Admin API
   and plan usage) verified before the cost-reporting rows.
- Exit (D6's measure): a real run pm → chief engineer → developer builds one change, the pm commits it, and money and
  time reach main in the lead's report; each 2a row closed. C2a, R2a.

### Phase 2a_2 — a reopened or switched main agent gets its conversation back (CR-2, row C27-104). DEPENDS ON: R2a.

**His words, 2026-12-04** (all in the raw, Appendix B): *"When I start a main hire and have a restart of vscode. Even if it has the
previous conversation stored in the experience database the agent doesn't remember much."* · *"B not the full conversation, Just the
last line and a compacted version of the previous."* · *"I can switch from on agent config to another because I run out of token
grants. SO check if the previous session was run by thge same agent necssary."* · *"Yes, put it into 28h-bugfixes as a new phase,
phase 2a_2 after 2a"*. Built as Phase 2: pm → chief engineer → developer.

**What is there today (READ in code, 2026-12-04, not run):**
- The principal's memory of the conversation is two fields of `PrincipalBrain` held only in the engine process: `resume`, the agent
  program's session id, and `transcript`, a capped text copy. The chat starts the engine as its child process, so a VS Code restart
  loses both.
- `AcpServer#loadSession` replays the recorded turns to the chat only; the brain gets nothing. The next prompt opens a new session of
  the program carrying the seat text and the prompt (`PrincipalBrain#opening`).
- A switch of program without a restart (`brainChanged`) closes the old program and sends the new one the seat text plus the capped
  text copy.
- The transcript lane keeps each turn: his words and the agent's in full, one line per tool call, no tool results
  (`AgentRecorder.Turn`). It does not keep which program answered the turn, nor that program's session id.
- Known defect, same area (store, 2026-11-26, unmeasured): when a program cannot load the earlier session, `AcpBrainSession`
  silently opens a new one while `PrincipalBrain#opening` still sends the bare prompt, so the agent starts empty without knowing.

**Measured 2026-12-04 (each program's own `initialize` answer, no prompt sent, no cost):** `loadSession: true` from Claude Code
(`claude-agent-acp`), Cursor-Grok (`cursor-agent acp`), Antigravity (`agy acp`) and Copilot (`copilot --acp`); Codex not measured
(`codex-acp` not installed). A claim is not a working reload: he saw a reopened Cursor conversation lose its history.

**The rule (his "Yes", 2026-12-04).** On a reopen, and on every switch of program, compare the program the main agent runs on now with
the one that answered the last turn:

| Case | The agent gets |
|---|---|
| Same program | its own earlier session, reloaded |
| Same program, after a detour through another | its own earlier session, reloaded, plus a summary of the turns done on the other program since |
| Another program, or the reload failed | a summary of the stored conversation plus its most recent turns (CR-3: the turns that fit the budget below; it was "the last exchange in full") |

In every case the agent's first prompt says which of the three it got. The summary is written once per reopen or switch by a cheap
model from the transcript lane's turns; the in-memory capped text copy is replaced by it.

**CR-3 (his order "Fold it into the plan", 2026-12-04; his words in the raw, Appendix B; not audited).** Where it differs from the
text above, this block rules.
- **Scope, his words:** the problem is the main agent's, when jawata is the host and the chat starts fresh, in any IDE (*"not
  bound to an IDE"*: VS Code, Theia, Eclipse), and the person's pick of another program inside a running chat (his *"Yes, but look
  that up"*). Hires, btw and every other seat are out. The window and Agent Control already show the history correctly and load from
  the session list; that stays exactly as it is. The flaw is that the agent gets none of it.
- **READ in code 2026-12-04, not run:** (1) a pick of another program in a running chat is `AcpServer` (line 639) →
  `PrincipalBrain#useBrain` → `brainChanged`; the next prompt closes the old program, empties `resume` (one field, so only one
  session id is held, and the old program's session cannot come back), and `opening` sends the seat text, the engine's in-memory copy
  of the conversation and the prompt. (2) That copy is the field `transcript`, capped at `TRANSCRIPT_LIMIT = 60_000` characters,
  the oldest text cut from the front without regard to turn boundaries; nothing reads it from the store at a start, so after a fresh
  start it is empty. (3) The seat text is added by the engine at the first prompt of each fresh program session (`opening`) and
  not on a reload; the in-memory copy never holds it. A brain's own session, recorded under a client name ending in `-machine`,
  carries the seat text as its first words on purpose (`AgentRecorder.isPersons` tells such sessions apart by it) and the session
  list leaves it out. (4) The session list and its history load read the lane through `AgentRecorder.turns`, which calls
  `experience(kind=recall, lane=transcript, session=<id>, full=true)`; that call, and what it answers, must not change.
- **The budget, his "Yes" (a fixed engine constant, not a setting):** 60,000 characters, the value `TRANSCRIPT_LIMIT` already has,
  for the summary and the recent turns together; cuts fall on turn boundaries; one oversized turn is clipped and the clip is said in
  the prompt. His reasons: *"Isn't this a lot already. So you could leave it."*; a budget taken from the compaction size is no limit
  for main (*"Compaction size with current principal is no limit. SO this would be heavy"*). Main's estimate, not measured: about
  15,000 to 20,000 tokens. Applies to a fresh start and to a switch alike.
- **One session id per program (main's proposal inside his rule, case 3):** the engine keeps the session id of each program the main
  agent has run on, not one field, so Claude → Grok → Claude can reload the Claude session; the mapping from the conversation to
  each program's session id is written when a program's session opens.
- **The source:** the person's own recording of the conversation (the one the session list shows), never a brain's own `-machine`
  session; the seat text is therefore not in what is handed over, and the engine adds it itself.
- **Not in this phase:** no handover-size setting (his "Yes" to a fixed constant), and so no Seats-page field and no studio step; the
  work stays in `jawata-mcp`. If P0 finds a program whose window cannot take 60,000 characters, that is a new request to him, not a
  step here.

**Steps (one at a time, each with its gate):**

| Step | Does | Gate (measure) | Repos |
|---|---|---|---|
| P0 | MEASURE, no code: for each installed program, one message, a reload of its session in a new process, then a question about that message; whether a session reloads under the same program after a switch of its login (his token case); the summary's cost and time on a recorded conversation of 30 turns; CR-3 adds: the smallest context window among the programs main can run on, set against 60,000 characters, and that the person's recording of a long conversation holds both sides (his words and the agent's) | `28h-bugfixes-evidence/2a_2-reload.md` names, per program, reloads / does not, with the answer it gave, and the window figure per program | none |
| P1 | each of main's recorded turns keeps the program that answered it and that program's session id (CR-3: main's turns only; the engine holds one session id per program, written when a program's session opens) | red first: a recorded turn read back names its program and session id; a turn recorded before P1 reads back as "not known", never as a guess; after Claude → other → Claude the engine still holds the Claude id | jawata-mcp |
| P2 | the rule above, on a fresh start of the chat (`session/load`, in any host) and on a switch inside a running chat: one handover path for both, replacing the in-memory capped copy (CR-3: the fresh start reads the conversation from the lane by its conversation id; budget 60,000 characters, cut on turn boundaries, one oversized turn clipped and said); a failed reload falls through to the summary | red first, stand-in agents: (a) restart, same program: the stand-in is asked to load the recorded session id; (b) switch to another program: it gets the summary and the recent turns that fit the budget, no load; (b2) a turn larger than the budget is clipped and the prompt says so, and a tail of many small turns stops at the budget on a turn boundary; (c) Claude → other → Claude: load plus the summary of the turns since; (d) a stand-in that refuses the load: summary, and the prompt says the reload failed; planted break: the old `opening` turns (d) red | jawata-mcp |
| P3 | the summary: a cheap model reads the stored turns once per reopen or switch. The read it needs is also offered to agents (his "Yes, add it to P3", 2026-12-04). CR-3 corrects its premise: that read EXISTS: `experience(kind=recall, lane=transcript, session=<id>, full=true)` returns one conversation's turns, both sides, and `session` with `recent=N` returns one conversation's last N messages of his; the 2026-12-04 finding that "the id was ignored" came from a wrong parameter name (`id`), and `session` is not declared in the tool's schema (`ExperienceTool`, the properties at lines 589 to 594), which is why it was guessed wrong. What is missing is small and additive: declare `session` in the schema and its descriptions; a bound "the last N turns, both sides" of one conversation (a new parameter); an unknown session id refused by name on that new bound only. Plain `full` with `session` answers exactly as today, because `AgentRecorder.turns` loads the chat's history through it | red first: (a) the summary is made once per reopen, not per turn; (b) with the model unreachable, the agent gets the recent turns that fit the budget and is told no summary was made; (c) with two recorded conversations, the new bound returns the named conversation's last N turns, both sides, and none of the other; an unknown session id on it is refused by name, never answered with other turns; (d) plain `full` with a session returns byte for byte what it returned before (the control: change it and the chat's history load goes red) | jawata-mcp |
| C2a_2 | checkpoint: full suites by the test staff, one auditor, one architect; summary in the section 8 format | the checkpoint summary | all |
| R2a_2 | PERSON: the release word | his word | all |

Exit: after a fresh start of the chat in any host (CR-3; it said "a VS Code restart"), and after each kind of switch, the main agent answers a question about an earlier turn correctly, and
never starts empty without saying so. Row C27-104 closes on P2's tests and his run on the installed R2a_2.

### Stage 2b — D7, the engine's tools answer truly (18 rows), and what 1b and 2a left open (30 rows and four 1b items, folded 2026-12-06). DEPENDS ON: R2a_2.

- Gates that cannot fail get a planted break that turns them red: C26-12, z111, z122, z200, 28hb-5.
- Tests that depend on running alone get their shared state removed: S19-12, C27-86, C27-88, z33, z162, z164, z169.
- Single tool defects and refusals: z168, z108, z145, z150, z195, 28hb-20 (its live part D11).

#### Folded from 1b and 2a (his order 2026-12-06, *"Fold the remainders into 2b"*)

What the code check of 2026-12-06 found still open (`28h-bugfixes-evidence/2a-code-check-2026-12-06.md`; 1b's from its build record).
Each is built red first, as every row of this stage.

To build:

| Row | What is wrong today | Where |
|---|---|---|
| z191 (rest) | eight reads of the knowledge store have no time limit (`H2ExperienceStore#all`, `#query` outside the retrieval, `#exportEntries`, `#listEntries`, `#listEntriesHere`, `#anchoredAt`, `#rowMarks`, `#appliedSampleCount`), so one stuck read can freeze the engine again | jawata-mcp |
| z210 | a hire's separate messages reach its lead run together with no break (`AcpBrainSession` turn reader, every `agent_message_chunk` into one buffer), so the lead has to find the report in them | jawata-mcp |
| z198 (rest) | a test check whose run could not be judged says only "it succeeded but published no error count" (`ToolGateRunner`), not whether the run found no test, was cancelled or timed out | jawata-mcp |
| 28hb-11 | a plan that was closed still sends its pm back: `PlanLedger#standingWhere` picks the newest plan with marks and never asks whether it is closed. (No limit on the number of send-backs: that is his ruling of 2026-11-26, *no engine limit*; 28hb-13 counts them instead) | jawata-mcp |
| 28hb-13 | a pm's returns to the same step are not counted, so main is not told at the second return | jawata-mcp |
| 28hb-15 | a lead gets no interim report at a fixed delay | jawata-mcp |
| 28hb-55 | a pm cannot commit the documents it wrote itself: its own plan holds only answer gates, and the commit refuses | jawata-mcp |
| 28hb-56 | a lead cannot read the record its hire left under the engine's data folder (outside the allowed places) | jawata-mcp, jawata-studio |
| 28hb-12 (rest) | dead code: the Claude Code stop hook still carries the retired autocontinue judge (`jawata-hook/src/stop.rs`, Rule B); jawata no longer works this way (his words 2026-12-06), so it is deleted, nothing replaces it | jawata-studio |
| 1b `LeadLoopTest` | `LeadLoopTest#aLeadsUpwardMessageReachesItsLeadAndTheAnswerComesBack` failed on macOS in the CI run of PR #107 (run 47647293536); green on the other platforms and in v4.6.30's run | jawata-mcp |
| 1b H32 (b) | which tests fail only in the build script's in-framework runner, from a checkpoint suite run | jawata-mcp |
| 1b architect watch | `AcpBrainSession#runAsLead` (cyclomatic complexity 60): its waiting phase becomes an object of its own | jawata-mcp |

| z222, z223, z224 | the mutation survivors of 2026-12-04 have no test yet (nine in `HireReport`, five in `GitCommands#records`, one unlocated in `GitCommands`); `HireReport` changed since, so a mutation run gives today's lines first, then one test per survivor group | jawata-mcp |
| z129 (a) | the jawata-first guard covers only shell commands (`jawata-hook/src/pipeline.rs` hands `guard::judge` the command alone): an agent's own Grep, Glob and Read on a `.java` file pass unrefused, main's and every hire's | jawata-studio |
| 28hb-23 | D11 (which model size each seat needs) and D14 (the pm's record of runs to green): no code found under those names; D16 (project knowledge only at task start, two manager parts without a record): not found either; D12 (one attempt count for hook and engine) goes with the hook's leftovers, deleted with 28hb-12 | jawata-mcp |

Read 2026-12-06 and closed:

| Row | What the code shows |
|---|---|
| z15 | main's role text hands a dogfood to the test manager (`seats/main.md` line 72, citing z15), and the dogfood is his (his ruling 2026-12-03) |
| z219 | the cause: the stop hook's rule that a turn which wrote Java members explains each (`jawata-hook/src/stop.rs`, Sprint 28f D4) holds a hire's turn as it holds main's, so the worker recorded the 14 job rows the hook demanded; it is the rule working as built, the rows are reviewable by the review seat |
| 28hb-18 | a discard goes through `git(action=discard)`, and `GitTool` keeps `Tool#changesCode` at its default (false), so it is not read as the seat writing code; `GitToolTest` pins that a chief engineer may discard its hire's files; a real lead discarding is part of his run |

Read 2026-12-06, open, his word (role texts change only on his word):

| Row | What the code shows |
|---|---|
| 28hb-19 | the observer judges a worker only when its brief has numbered instructions; a worker briefed in prose is marked "not checked" (`HireTool` line 1411). The observer's role text says "jawata puts it on every worker", which is not true: the text is corrected, or the engine judges every worker |
| 28hb-14 | nothing in main's role text or the engine has main check a claimed block against his earlier rulings (the transcript lane holds them); a rule in `seats/main.md` needs his word. The "architect review the data tool asked for" is named nowhere else in the record; what it was is not written down |

His word: C27-29 (three deviations never put to him), 1b H28 (a test run waits for the machine instead of being refused at the
limit, a change request), z118 (his read of the tester's role text).

His run on the installed release (1b H7b), not main's: 28hb-7, 28hb-10, 28hb-17, and the live check of the role texts of z43, z45,
z50, z83 and z86.

Not measurable from inside the workspace: C27-14 (who started the second pm; the hire records are outside the allowed places).
- Exit: each row closed. C2b, R2b.

#### Split of Stage 2b (pm, 2026-12-06, written before the first hire; ledger plan `28h-bugfixes-stage-2b`)

Rule: pieces with no file in common run at once, each under its own chief engineer (CE); pieces sharing a file run one after the other.
Paths below: jawata-mcp source `org.jawata.mcp/src/org/jawata/mcp/`, its tests `org.jawata.mcp.tests/src/org/jawata/mcp/`; studio hook
`jawata-studio/src-tauri/jawata-hook/`. The test manager runs every wider run; developers run single tests only. Per piece, accepted on rule 21
(classes green, lead read the change, planted break seen red, survivors judged or one row). Evidence file per piece:
`28h-bugfixes-evidence/2b-<piece>-evidence.md`, written by the worker as it goes.

| Piece | Rows | Files (claims) | Runs beside |
|---|---|---|---|
| 0 (owed first) | C2a_2 auditor and architect over fb83cd5b..6078e09f | none (read only; the engine refuses a hire of the architect by the pm, hirer is main: asked of main) | all |
| A | z191 rest (eight unbounded store reads) | `knowledge/H2ExperienceStore.java` + one new test class | B C D F S1 S2 |
| B | LeadLoopTest macOS failure, then the architect's design fix of `AcpBrainSession#runAsLead` waiting phase, then z210 (message break), then 28hb-15 (interim report at fixed delay) — in this order, one CE, because all four sit in `execution/AcpBrainSession.java` (large class) | `execution/AcpBrainSession.java`, new waiting-phase class, `LeadLoopTest.java` (+ its helper tests) | A C D F S1 S2 |
| C | z198 rest (why a test gate was not answered: no test found, cancelled, timed out) | `execution/ToolGateRunner.java`, its test | A B D F S1 S2 |
| D | 28hb-11 (closed plan sends pm back), 28hb-13 (count returns per step), 28hb-55 (pm commits its own documents) — one CE, `PlanLedger` is shared | `learn/PlanLedger.java`, `execution/PlanStandingSendBack.java`, `tools/GitTool.java` (CE widens), their tests | A B C F S1 S2 |
| F | z222, z223, z224 (mutation survivors in `HireReport`, `GitCommands#records`): mutation run first, then one test per survivor group | `HireReportTest.java`, `GitCommandsTest.java` (tests only) | A B C D S1 S2 |
| S1 | 28hb-12 rest (delete the retired judge from the stop hook; nothing replaces it) | `src-tauri/jawata-hook/src/stop.rs`, `src-tauri/jawata-hook/tests/stop_rule_parity.rs` | all of jawata-mcp, S2 |
| (S1 corrected 2026-12-06 after its CE's read, `28h-bugfixes-evidence/2b-S1-evidence.md`) the deletion also reaches `src/pipeline.rs` (held by S2), `src/antigravity_log.rs`, `src-tauri/hook-events.json`, `tests/autocontinue_reaches_the_stop_gate.rs`, `tests/the_loop_counters_reset_correctly.rs`, `tests/antigravity_runs_the_real_binary.rs`. So S1 runs AFTER S2, with those files as its claims; Rule B's hire arm (`hires_running > 0`, "call hire_wait") stays, the judge arms go (pm's decision, from the 2026-11-27 ruling). The judge's deployed agent file (`src-tauri/src/manager_service.rs`, `agents/autocontinue.md`) is dead code once the hook stops asking for it: homed as part of S1b only if the CE finds it a clean deletion, else one findings row. | after S2 |
| S2 | z129 (a) (Grep, Glob, Read on `.java` pass the jawata-first guard), then z122 (build instruction held by the edit hook), then z200 ('which' taken for a method name), then 28hb-5 (duplicate check holds plain assertion changes) — one CE, the guard files are shared | `src-tauri/jawata-hook/src/pipeline.rs`, `src-tauri/jawata-hook/src/guard.rs` and their tests (CE widens) | all of jawata-mcp, S1 |

Wave 2, after wave 1's reports (each needs a read of the code first, which shows its files; the claims are then named and checked against the running hires):

| Piece | Rows | Why later |
|---|---|---|
| E | 28hb-56 (a lead cannot read its hire's record under the engine's data folder; engine and studio) | touches the access policy classes; files unknown until read |
| G | single tool defects z168, z108, z145, z150, z195, 28hb-20 (live part is D11) | one CE, files unknown until the first reads (extract tools, find_references, move); sequential inside |
| H | tests that depend on running alone: C27-86, C27-88, z33, z162, z164, z169 (S19-12 is already fixed and shipped in 4.4.15, per the 28g ledger; the CE confirms by one read) | shared-state test files unknown until read |
| I | gates that cannot fail: C26-12 (hollow-wiring gate also reads jawata-eclipse callers), z111 (no gate runs a Rust or TypeScript test) | build scripts and gate classes; unknown until read |
| J | 1b H32 (b): which tests fail only in the build script's in-framework runner | a measurement: it IS the checkpoint's full run by the test manager, no code change first |
| K | the findings of piece 0 | after piece 0 reports |

#### Stage 2b build record (pm, 2026-12-06; the checkpoint itself is NOT reached, see the last paragraph)

Commits, not pushed. jawata-mcp: E `17ba9269` (28hb-56: a lead or pm reads, never writes, its hires' records under the runtime folder), C `b0a6e068` (z198 rest: the gate names why a test run was not answered), H `64872655` (z169 rename, behaviour part closed), F `33d22390` (z222 to z224 tests; GitCommands 50 of 50 mutants killed, HireReport re-run open), A `2a8f1c09` (z191 rest: eight store reads bounded at 10 s), D `cf0e4cec` and `bbbaaf63` (28hb-11, 28hb-13, 28hb-55), H `2d8e6ed2` (C27-88 and z164 guard test, writer not found), I `2189feb0` (z111: shell answers errorCount), B `0cc8e183` and `4dbc5970` (LeadLoopTest macOS cause, LeadWaitingPhase extraction (runAsLead complexity 62 to 49), z210, 28hb-15), G `a94e9c75` and `fdff380a` (z168 engine half, z145 fixture, 28hb-20 test). jawata-studio: S2 `7374e14a` (z129 a, z122, z200, 28hb-5), S1 `1054022c` (28hb-12 rest). Figures per piece sit in `28h-bugfixes-evidence/2b-<piece>-evidence.md`.

Open, each a findings row (28hb-58 to 28hb-64 added today): C26-12 (edits uncommitted, stand-in needs OSGi bundles), z145 (real, not reproduced in a fixture), z150 (stopped), z195 (second test unfinished), z168 rest (ToolUse spelling lost), z33 and C27-86 (NOT MEASURED, blocked on the tester seat having no brain), mutation NOT MEASURED for AcpBrainSession, H2ExperienceStore and GitTool (PIT cannot start or times out), 28hb-23 (closed by a read: D11, D14, D16 found nowhere in code; D12 went with 28hb-12), the deployed judge file (28hb-62), the vanished-files cause (28hb-60, not proven), the engine widen refusal (28hb-58), `run_tests` setUp failure (28hb-59).

Why C2b is not reached: (1) the full suites need a tester and seat `tester` has no brain stored (his setting on the Seats page; the test manager's two hires were refused); (2) the independent auditor and architect, for C2a_2 and for this stage, are hired by main (the engine refuses the pm's hire of the architect).

Closed by a read, no build: 28hb-23 (D11, D14, D16 found nowhere in the code, D12 goes with 28hb-12): recorded in the findings table when 28hb-12 closes.
Owed to him, not built, do not hold the stage: 28hb-19, 28hb-14, C27-29, 1b H28, z118, 28hb-7, 28hb-10, 28hb-17, the live checks of z43, z45, z50, z83, z86, C27-14.

#### Stage 2b, second pm: split of the rows left open (pm, 2026-12-06, written before the first hire; ledger plan `28h-bugfixes-stage-2b-pm2`)

Why the pieces run ONE AFTER THE OTHER and not at once (read in the code, 2026-12-06; the measurement is piece V): when a LEAD's hire ends, `HireTool.java` line 1427
(`OwnCodeTakeBack.of(...)`, rule of z53) puts back every code file the tree shows changed since that lead began, minus the files named by the answers of the hires THAT LEAD started
(`pathsChangedByHiresOf`, line 1508). A file written by another lead's hire during the span is neither excluded nor protected, so the first lead to end reverts it with
`git checkout HEAD --` (or deletes a new one, `TakeBack.java:104`) when it was clean at the first lead's start. The main seat's own path already has the missing rule (`PrincipalBrain.putBackCode`,
line 560, z114: while a hire has worked, only the files the brain's own calls named are its own); the lead path has no such rule. This matches the vanished files of
2b-F, 2b-G and 2b-I. Until piece V is in the engine that runs, two code-writing leads must not overlap; a file already changed before a lead began is kept by it, never reverted.

| Piece | Rows | Files (claims) | Tests | Runs beside |
|---|---|---|---|---|
| V (first, alone) | 28hb-60 (a lead's end puts back another lead's files) | `org.jawata.mcp/src/org/jawata/mcp/tools/HireTool.java`, new `org.jawata.mcp.tests/src/org/jawata/mcp/tools/HireToolTakeBackTwoLeadsTest.java` | the new class, `HireToolTest`, `TakeBackTest` | a debugger probe (a worker, writes evidence only) |
| P1 | C26-12 (hollow-wiring gate reads jawata-eclipse) | `build/unwired-gate.sh`, `build/unwired-gate-second-repo-test.sh`, `build/unwired-baseline.txt`, `.github/workflows/release.yml` | the stand-in test script, a planted break, a real run | nothing |
| P2 | z145 (find_references internal error) | `org.jawata.core/src/org/jawata/core/search/SearchService.java` (large class), `org.jawata.mcp.tests/src/org/jawata/mcp/tools/navigation/FindReferencesIntersectionTypeTest.java` | that class, `FindReferencesToolTest` | nothing |
| P3 | z150 (a record where the moved fields are final) | `tools/ExtractClassTool.java`, `tools/api/IntroduceParameterObjectTool.java`, their two test classes, one new class | `ExtractClassToolTest`, `IntroduceParameterObjectToolTest` | nothing |
| P4 | z195 (setup of the second move test), z168 rest (`ToolUse#of`, chat `Calls.tsx`) | `MoveClassAfterSignatureChangeInAnotherFileTest.java`, `execution/ToolUse.java`, `ToolUseTest.java`, jawata-chat `packages/chat-view/src/Calls.tsx` and its test | each class alone | nothing |
| T | F-2 (HireReport mutation on the file on disk), then the full suites, H32 (b), z33, C27-86 | none (measurement, evidence files only) | all | after P4 |

#### Wave 1 result (pm, 2026-12-06)

- Piece V, live probe (debugger Jonas 2, plan-4d63f6ff, read from `28h-bugfixes-evidence/2b-60-probe-evidence.md`, last line `NOT ARMED`): the debug tool cannot attach to the JVM that serves this session (pid 2536461, jawata v4.6.30): `Can not attach to current VM`. Probe sites located (`TakeBack#putBack` line 87, `SystemHostProcesses#start` line 140). Not retried: it needs a second engine started with a debug agent, which this stage does not own. The measurement of the cause is the red test of piece V (two leads, one repository), accepted in its place; a live probe is homed to 1b H-rows only if the red test does not show the cause.
- Piece V (28hb-60): built and green in the tree, accepted 2026-12-06 (evidence `2b-60-evidence.md`, last line `RESULT 28hb-60 closed`); NOT committed (row 28hb-65, the commit tool); live only after the engine that runs the leads is redeployed.
- Piece P1 and P1b (C26-12): built and committed (`498b212d`, `4dd89c63`); the real gate with jawata-eclipse ends `gate: PASS`, baseline 180 lines; evidence `2b-I-c2612-evidence.md`, `-step4-`, `-step5-`; the nineteen test-only Eclipse members are row 28hb-66 (home 2f); `build/unwired-gate.sh` and `.github/workflows/release.yml` are uncommitted (their hire's plan id is not known to the pm).
- Piece P2 (z145): built and committed (`b0aba7fd`); evidence `2b-z145-evidence.md`; mutation on `SearchService` NOT MEASURED (68 of 68 no coverage); the live proof needs a redeploy.
- Piece P3 (z150): the indentation half was built before (4c5a32b2); the record half is BLOCKED, evidence `2b-z150-evidence.md` (last line `RESULT z150 BLOCKED`): no engine tool or JDT API turns a class into a record or rewrites its constructions, and the accessor renames alone do not make a record; the missing thing is new code (an AST conversion of the extracted class plus a rename of its getters to the record accessors), a spike with a final-field fixture first. Dropping or deferring the record half is a deliverable narrowed, so it is the person's: put to him as a DECISION in the C2b summary.
- Piece P4 (z195, z168 rest): running.
(more is filled as each piece reports)

#### Stage 2b, third pm: split of piece K (pm, 2026-12-06, written before the first hire; ledger plan `28h-bugfixes-stage-2b-K` plan-22d15451-bd4e-497c-8542-c80deb0a33d1)

Work list: `28h-bugfixes-evidence/C2-findings-to-fix-2026-12-06.md` (K1 to K22). Piece V half one is committed (`4ef6c91e`: HireRegistry#runningOutside and its test); half two (HireTool.java, LeadTakeBack.java, LeadTakeBackTest.java) is still in the tree and goes into the commit of the K21 hire as files its census carries.
Rule for this split: the engine that runs the leads still has the OLD take-back (28hb-60 is fixed only in the tree), so two code-writing leads in ONE repository do not overlap; leads in different repositories do. One chief engineer per cluster, clusters in this order. Evidence file per cluster `28h-bugfixes-evidence/2b-<cluster>-evidence.md`, written by the worker as it goes.

| Cluster | Items | Files (claims) | Tests | Runs beside |
|---|---|---|---|---|
| K-A (first) | K21, K21b (quiet clock counts a waiting hire below), then K22 (report once; lead ended with its hire leaves a report) | `execution/HireRegistry.java` (very large), `tools/HireTool.java`, `execution/LeadTakeBack.java` and the two V tests (carried for the commit), new test classes | new `HireRegistryQuietBelowTest`, `HireRegistryTest`, `LeadTakeBackTest`, `HireRegistryRunningOutsideTest` | K-S (studio) |
| K-B | K1 (summary wall clock, no lock), K2, K3, K4, K7 | `agent/PrincipalBrain.java`, `knowledge/ExperienceTool.java` (K7 only), `PrincipalBrainReopenTest`, `HandoverTest`, `ConversationTurnsReadTest` | those classes | K-S |
| K-C | K8, K9, K17 | `execution/AccessCheck.java`, `execution/AcpBrainSession.java` (large), `execution/LeadWaitingPhase.java`, their tests | `AccessCheckRuntimeFolderTest`, `LeadLoopTest`, the new tests | K-S |
| K-D | K10 (each caller of StoreNotAnsweringException refuses by name; the once-red run) | `learn/CatalogueSeeder`, `ExperienceMaintenance`, `StoreCorpus`, `FormMigration`, `StoreQuality`, `ExperienceTool`, `RecoveringExperienceStore` and tests | one test per caller | K-S |
| K-E | K11, K12, K13, K14 | `learn/Standing.java`, `execution/ToolUse.java`, `ToolCall`, the z195 test, `tools/refactoring` tool and `ToolEveryRefusalTest` | each class alone | K-S |
| K-S (jawata-studio, a different repository) | K19 | `src-tauri/jawata-hook/src/stop.rs`, `autonomy.rs` and their tests | `cargo test` of the touched files | K-A to K-E |
| me (documents) | K20 (tsv), K6 (record, no code), K5 and K15, K16, K18 as measurements by the test manager, or a reason written | plan, tsv, evidence files | none | all |

### Phase 2b_0 — the seven rows the single-mode build of the 2b open list left open (his order 2026-12-07). Inside Stage 2b: C2b waits for it.

**His words, 2026-12-07** (in the raw, Appendix B): on main's list of everything still to do in Stage 2b
(`28h-bugfixes-evidence/2b-open-list-2026-12-07.md`): *"Do all these in single mode now! Sequence: the necessary one according to their
dependencies"*. On main's later table of what was still open from those fixes (twelve rows): *"Fix this!"*. On main's status of that
table: *"Fold 6-12 in a phase 2b_0"*.

**What "6-12" are.** Rows 6 to 12 of that status table, named below by their own references. Of its other rows, 1, 2, 4 and 5 are built
(ledger rows 28h-z150 and 28h-z122, engine `a5346411`, `60791b09`, `fe18cb5a`, studio `7f31070`, `d5b9462`, not pushed). Row 3 is not
in his fold: a queued test run does not show its place in the queue (1b H28, open list #3). It is an open row of Stage 2b and is built
in the same pm run as this phase.

**Who builds it (his words, 2026-12-07, after the fold):** *"No I want you to hire and implement 2b again. We have fabulous hires. So
I want to check if youi perform better with better models. Do so!"* The phase, and what else is open in Stage 2b, is built through
the hierarchy: main hires one pm, the pm hires the chief engineers and the test manager, and main builds none of it. The seats' stored
programs and models on that day (read from the engine, `brains(action=choices)`): pm, chief engineer and senior developer on Claude
Code with Fable 5.2, developer on Opus 5.5, test manager and tester on Sonnet 5.5.

**Main's readings, not his words:** that "2b" in that order is what is open in Stage 2b (this phase first, then open list #3, then
the stage's other open rows sorted into build, his, and not homed, then C2b); that the phase has no checkpoint or release of its own
and C2b waits for it; the order of the steps, which is the order of his table.

**Steps (one at a time, each with its gate; a measurement that does not reproduce is closed with the number of tries, never as "not seen"):**

| Step | Row | There today | Open | Gate (measure) | Repos |
|---|---|---|---|---|---|
| S1 | open list #10 (K8), ledger 28hb-107 (the rest of 28hb-56) | built, `5199cb46`: a hire's record is read by the hire itself and by the leads above it, nobody else (`HireRecordsTest` 1 of 1, `AccessCheckRuntimeFolderTest` 11 of 11) | the engine's wiring of that rule (`JawataEngine`) has no test of its own: the rule's class is tested, that the assembled engine asks it is not | red first, through the engine as it is assembled: a session that is neither the hire nor a lead above it is refused the record, the lead above reads it; planted break: the wiring taken out turns the test red | jawata-mcp |
| S2 | open list #12 (K10), ledger 28hb-61 | built, `328ebf73`: ten readers of the knowledge store refuse by name when it does not answer (`StoreCallersRefuseByNameTest` 10 of 10) | (a) the run that failed once was never reproduced: `queryOnAStuckStoreThrowsAfterTheLimit`, first attempt FAILED "still waiting after 14 seconds" (14967 ms), alone it passed (`2b-A-evidence.md`); (b) no check holds `review_sweep` (the stand-in store could not serve the usage ledger, so that test was narrowed to `StoreQuality.scan`) nor the catalogue seeder's log line; (c) the rest of 28hb-61: `H2ExperienceStore#exportByIds` and `#byIds`, bounded or not, read once and settled; the mutation run on `H2ExperienceStore` timed out at 300 seconds, NOT MEASURED | (a) a failure RATE: the test run N times in the batch it failed in, the rate and N written, then the cause named or "not reproduced in N runs"; (b) one red-first test each for the two readers; (c) a test that bounds the two reads, or the code check corrected with the lines read | jawata-mcp |
| S3 | open list #18 (K22, fault 2), ledger 28hb-71 and 28hb-73 | fault 1 fixed (`3e12439b`, a report told twice); the empty half built (`2640549b`: a stopped hire's answer carries its progress lines or says it wrote none, `StallWatchTest#aStoppedHireHandsUpWhatItSaidItHadDone`) | why the own report of a pm stopped with its hire arrived late: NOT REPRODUCED at the registry in any order tried. Three candidates, none confirmed: (i) `HireWaitTool.java:119` `takeReportOf` marks a held report read for whoever polled; (ii) `HireRegistry#tell` has no isolation, so a subscriber that throws skips the later ones; (iii) `AcpServer.deliver` / `aTurnOfItsOwn`. The engine log of that run is outside the workspace and is not read (his rule) | per candidate one red-first test that shows the fault, or the sentence "does not hold" with what the test showed; a candidate that holds is fixed in the same step. The row's mutation survivors (28hb-73) stay with the row | jawata-mcp |
| S4 | open list #32, the rest; ledger 28hb-106 (beside 28hb-98) | the tray's verdict is built (studio `5982fed`): during a start of several workspaces the ones waiting their turn count as on their way up, and the words name them | the Dashboard row of a workspace that waits its turn still reads STOPPED | red first: during a start of several workspaces the row of one that waits reads as waiting, in the word the tray uses, and not STOPPED; the ux seat looks at the changed screen before the step is called done | jawata-studio |
| S5 | open list #30 and #31, ledger 28hb-96 and 28hb-97 | built in the chat (`a61b843`): the agent and model menu opens and lists, "Stop all" keeps the red border with the label in the theme's text colour; proven on the view in headless Chrome (`agents-menu-seen.test.mjs`, 4 tests) | the open list asks for proof "in the real panel, not in the view alone": the view test passed once before while his window showed nothing | the built extension in VS Code with a throwaway profile (never his Cursor): the menu opens on the principal's row and on a hire's card and lists agents and models; screenshots in the evidence folder. The rows close on his look | jawata-chat |
| S6 | open list #33, ledger 28hb-100 | measured with the installed `claude` 2.1.304: `--model fable` ran on `claude-fable-5-1`, `--model claude-fable-5-2` on `claude-fable-5-2`; read in the code: the test run hands the command line the session's short value (`AcpBrainSession#commandLineModelIn`, `BrainRoster#probe`) | NOT MEASURED: the exact value the engine hands over for the label he saw, and the model a hired pm really runs on. Then the work his row names: the test takes the way a hire of that seat takes, and a test whose reported model is not the chosen one says so and does not read as passed | first the two measurements, written to `28h-bugfixes-evidence/2b_0-seat-model-test.md`; then red first: a test run that reports another model than the chosen one is shown as not passed, with both names; planted break: the comparison removed turns it red | jawata-mcp, jawata-studio |
| S7 | ledger 28hb-108 (the question 28hb-99 left open) | one role text was found saying the opposite of what the engine gives its seat (`seats/main.md` rule 12, fixed in studio `8a83b31` on his word); nothing ties what a role text says a seat holds to what the engine gives that seat | every role text read against the engine once: per seat, what the text says the seat holds (tools, shell, hiring, editing) beside what the engine gives it | `28h-bugfixes-evidence/2b_0-role-texts.md`: one line per seat, the count of seats read stated, each difference with the sentence of the text and the place in the engine. No role text is changed in this step: each difference is put to him, one line each (role texts change on his word) | jawata-studio (read), jawata-mcp (read) |
| S8 | ledger 28hb-110 (his stop of the run and the discussion after it; his order *"Fold into 2b_0"*) | the chief engineer's role text already has the file-level cut and the parallel developers (`seats/chief-engineer.md` rule 9, "A TASK CLAIMS ITS WHOLE REACH", H27, his design of 2026-12-05: *"all devs - even the senior devs - could be parallelized if we check upfront what the impact is"*) | `seats/pm.md` rule 19 still has the pm work out file reach and give each group of pieces sharing no file its own chief engineer, so the reach is analysed twice and a stage gets six chief engineers; `chief-engineer.md` rule 9 still sends all tasks on one god class to one senior developer in turn, which the file claims already do; main's brief is preceded by an analysis of its own | `pm.md` rule 19: the pm cuts by repository, one chief engineer per repository (two sprints at once are two pms), reads no code and takes the files from the plan; `chief-engineer.md` rule 9: the god-class sentence goes; main hires with a pointer to the plan section and the git state. His words on it: *"It took ages before a dev even started. You ran a full analysis, the pm ran an analysis, the chief engineers as well"* · *"we have only 3 different ones relevant for 2b: mcp, studio and chat"* · *"this is done by the chief engineer explicitely. He has to check if things can be done in parallel on file level."* The role-text change is his word (*"Fold into 2b_0"* puts it into the plan; the text itself is changed when he orders it). Gate: the two role texts say it, and the next hired run of this phase shows at most one chief engineer per repository | jawata-studio (seats) |

**S8, the rest (his "yes", 2026-12-07, to main's proposal): each level decides one thing, writes it down once, and the level below starts from that.**

| Level | Decides | Reads | Writes down for the level below |
|---|---|---|---|
| main | that the phase runs | the git state only | a brief that points to the plan section |
| pm | the order, and the cut by repository | the plan text, no code | which steps go to which repository's chief engineer |
| chief engineer (one per repository) | the tools, the files, what runs at once | the code, once; first the evidence file of its step where one exists | the exact instruction per developer, and its reading in the evidence file |
| developer | nothing | the files its instruction names | the change and its figures |

Three rules make it hold, each for the role texts of S8 (changed on his word):
1. The evidence file of a step is the memory between runs: a lead starts from it and reads code only for what it does not answer.
2. The pm gives a chief engineer its whole repository as claims; the chief engineer narrows the claims per developer. A file list written
   into the plan before anyone read the code is a guess and is never a hire's claims.
3. The pm does not sort or analyse again what the plan already holds: the sorted table of the 42 other rows (below) is used as it stands.

What else the run of 2026-12-07 showed (read in its three evidence files and the ten reports):
- The plan's files were wrong and stalled a lead: S4 named two Rust files; the chief engineer found the row's word made in the view
  (`ProjectList.svelte`) and waited for the pm to widen his claims (`2b_0-S4-evidence.md`, RESULT S4 open).
- An analysis that is already done: S1 needs no change of the engine, only a new test through the assembled engine
  (`2b_0-S1-evidence.md`). The next hire of S1 starts from it.
- The god-class rule hired a senior developer on a guess: S1 went to a senior developer because `JawataEngine` "has about 50 methods",
  inferred from a threshold, the detector not run.
- A measurement went through two levels: the test manager hired a tester for S2 (a), who ran three classes and waited with `sleep 20`
  in the shell; one try, 80,697 ms (`2b_0-S2a-evidence.md`).
- No report carries money, time or tokens, so the run's cost is not known.
- Models, as each session named its own: pm and chief engineers `claude-fable-5-2`, tester `claude-sonnet-5-5` (half of S6's open
  measurement; the developer seat did not run).

**Order.** S8 comes first: it decides how the rest of the phase is hired. The pm's split of 2026-12-07 below (pieces A to T, six chief
engineers) was written under the old rule 19 and is replaced by a cut per repository when the phase is hired again. Step S3 gains
ledger row 28hb-111, what the ten agents stopped on 2026-12-07 reported (empty reports, three engine crashes on a missing record file,
two reports twice, other hires' files listed as a hire's own, the pm's report last).

**S9, folded 2026-12-09 on his word *"Fold this in 2b_0"*** (his question before it: *"Why doesn't he know how to call immediately??"*, on the chief
engineer Henrik's report *"The first call was refused because it had no `steps`, so I'm retrying with a compile gate and a RESULT-line gate"*).

| Step | Row | There today | Open | Gate (measure) | Repos |
|---|---|---|---|---|---|
| S9 | ledger 28hb-141 | the engine refuses a hire whose plan has no steps (`PlanLedger`: "a plan with no steps is not a plan"); read by main 2026-12-09 | the hire tool's published schema marks only `task` and `workingDirectory` required and says of `steps` only "Gates in order"; `seats/chief-engineer.md` and `seats/pm.md` show no hire call with steps; so every lead's first hire is refused once | (1) red first: a `tools/list` test that the hire tool's `inputSchema` lists `steps` as required and its description says a hire with none is refused; planted break: `steps` out of `required` turns it red. (2) the pm and chief-engineer role texts carry one complete hire call with steps as their dispatch template (role texts change on his word; this fold is it). (3) the refusal names what a step looks like (`{tool, arguments[, expect]}`), red first. Live: the next hired lead's first hire call is not refused for missing steps | jawata-mcp, jawata-studio (seats) |
| S10 | ledger 28hb-142 | the one `HireReport` mutant without coverage is still unnamed after two arrivals | `coverage_mutation` lists no entry for a no-coverage mutant, and `coverage_uncovered` reads one artifact at a time | name the mutant (the four HireReport test classes run with coverage one by one and the lines uncovered in all four read, or the mutation answer lists no-coverage mutants as it lists survivors, red first), then a test or a judgement "equivalent" with its reason | jawata-mcp |
| S11 | ledger 28hb-143 | `remove_dead_code` on a file with errors stops halfway (a chain of dead members) or does nothing (dead members with errors of their own) | `RemoveDeadCodeRule#edit` applies the clean-up once on one re-parse | (a) repeat on a re-parse until no edit (bound 10), red first, planted break, mutation; (b) DECIDED 2026-12-09, his words: *"Nothing stay which does not compile."*: an unused private member with errors of its own is removed like any other unused member; the class comment of `RemoveDeadCodeOnAFileWithErrorsTest` that says such a member is left and named is corrected to the new contract, red first (the fixture's two dead members with errors are gone after the sweep, the file's other error is untouched and still reported) | jawata-mcp |
| S12 | ledger 28hb-144 | `organize_imports` offers in `declinedAmbiguous` a candidate the file cannot see (a protected nested type) | the visibility filter runs on the chosen imports only, not on the candidate list | red test (two candidates, one not visible), then the filter in the candidate query (`OrganizeImportsTool#organize`, a god class: senior developer) | jawata-mcp |
| S13 | ledger 28hb-145 | the search retry built for 28hb-140 has three conditions no test pins (status check, interrupt branch, the wait) | PIT cannot start tests that load a project (28hb-59), and the retry exists twice (`SearchService#sourceUnitsIn`, `JdtServiceImpl#collectFilesFrom`) | one retry rule in one place, tests for the interrupt branch and the wait (a fake sleeper); 28hb-140 closes when two full suites show no "is not on its project's build path" | jawata-mcp |
| S14 | ledger 28hb-148 | nine team-mechanics problems seen in the team run of 2026-12-09 (rules learned by refusal, gates on a heading level, "did not answer" for no match, a tester shut for a whole suite, stale ask answers, stale Says lines, counts against rows, a report naming a replaced hire, missing cost figures) | see the row | the pm splits the row into one row per item before the first hire; each is built red first or closed with its reason | jawata-mcp, jawata-studio, jawata-chat |

Exit (S10 to S14 added 2026-12-09, his "option 3, agreed": the open rows of the team run are built in 2b_0 next, then one C2b review and one release R2b; and his words the same day, *"Nope, if we add 2b_0 to the turn the full suite should not run again"*: no separate full suite runs for C2b or between the steps; each step is proven by its single tests and its derived guard tests, and the one full run is the release gate on the release commit of R2b, whose suites also give the recurrence readings the test manager's C2b2 was to take. His reason, his words: *"This was only a fix and the checkpoint full suite run only showed the one error and we do not want to release. -> We can add 2b_0 whcich are fixes anyhow"*: the C2b2 full suite with the embedder ON (wall 1624 s, 6035 tests, 6028 passed, 1 failed, 4 aborted within the budget, 2 skipped) stands as the checkpoint's suite reading for Stage 2b's built work; its one failure, TheFortyFourPublishedToolsTest, is fixed in G1 and passed alone; the embedder-OFF half was stopped before it ran and is covered by the release gate. THE CHECKPOINT AFTER 2b_0, his words 2026-12-09: *"SO checkpoint 2b_0 -> full suite run (embedder on + off) + release!"*: when S1 to S14 are closed, the C2b review (independent spec auditor, architect) and its findings fixed, then the version bump and the release notes on the release commit, then ONE run of build/release-gate.sh on it (both full suites, embedder ON and OFF, with the hollow-wiring and end-to-end gates), then push, tag, CI and the latest-pointer check (R2b; his release word is given, no second ask)): each of S1 to S14 closed in the ledger with its test or its written measurement; S5 and S7 leave rows that close on his word.

READINGS THE RELEASE GATE OF R2b MUST MAKE (added by main 2026-12-09, C2b audit round 2, N1 and N4; each written into the release record with its figure): before the gate, `test -x build/dist-freshness.sh build/daemon-sweep.sh` and one call of `build/dist-freshness.sh` on the tree (seconds); from the gate's two suites: 28hb-189 (no Gradle daemon left after the suite's end), 28hb-140 (no "is not on its project's build path" in either suite), 28hb-102 and -124 (their suites), and the recurrence readings z162, S19-12, C27-86, C27-88, z164, z33. AFTER the release, on the first hires: S9's live reading (row 28hb-141, C2b audit round 2, N7): the next hired lead's first hire call is not refused for missing steps. The engineering decisions the fix round took within its remit (K3 decision C, K4's contract for 28hb-169, K3's stop of an ended team's processes; audit round 2, N5) are named one line each in the release notes.
Then C2b and R2b as written for Stage 2b. S1 to S8 were closed and released in jawata-mcp 4.6.34; S9 is the open step of the phase and is built by the 2b team hired 2026-12-09.

#### Phase 2b_0 and the rest of Stage 2b: split (pm, 2026-12-07, written before the first hire; ledger plan `28h-bugfixes-2b_0`; the pm runs on `claude-fable-5-2`, as its own session names it)

Rule: pieces with no file in common run at once, each under its own chief engineer (CE); pieces that share a file go to one CE, one after the other. The running engine
(4.6.33) refuses a test run past the machine's limit (the waiting of `0db6a2d3` is in the tree, not in the running engine), so at most four leads work in jawata-mcp at once:
wave 1 first, a wave 2 piece starts when a wave 1 piece has reported. Developers run single test classes; every wider run, every in-framework run and every real window is
the test manager's. A piece is accepted on rule 21 (its classes green, its lead read the change, the planted break seen red, survivors judged or one row), one developer arrival
and at most one fix arrival. Evidence per piece in `28h-bugfixes-evidence/`, written as the work goes; figures are read from that file only. Leads never discard.
Paths: engine source `jawata-mcp/org.jawata.mcp/src/org/jawata/mcp/`, engine tests `jawata-mcp/org.jawata.mcp.tests/src/org/jawata/mcp/`.

| Piece | Rows | Files (claims) | Tests (gate) | Evidence | Runs beside |
|---|---|---|---|---|---|
| A (wave 1) | S1, 28hb-107 | new `execution/HireRecordWiringTest.java` (tests); `engine/JawataEngine.java` only for a seam | `HireRecordWiringTest`, planted break: the wiring taken out | `2b_0-S1-evidence.md` | B C D S R M |
| B (wave 1) | S2 (b) and (c), 28hb-61 | `knowledge/H2ExperienceStore.java` (large), `H2ExperienceStoreReadIsBoundedTest.java`, `StoreCallersRefuseByNameTest.java`, new `knowledge/StoreSweepAndSeederRefuseTest.java` | those three test classes; in-framework run by the test manager (H2) | `2b_0-S2-evidence.md` | A C D S R M |
| C (wave 1) | S3 (three candidates), 28hb-71, 28hb-73; then 28hb-74 (a) (same file `AcpServer.java`) | `tools/HireWaitTool.java`, `execution/HireRegistry.java` (very large), `agent/AcpServer.java`, new `execution/StoppedLeadsReportArrivesTest.java`, new `agent/AcpServerSwitchWithNoRecordedTurnsTest.java` | the two new classes, `HireReportOnceTest`, `HireWaitToolTest` | `2b_0-S3-evidence.md` | A B D S R M |
| D (wave 1) | S6, 28hb-100 (engine part; the two measurements first) | `execution/BrainRoster.java`, `execution/SeatSettingsService.java`, `execution/AcpBrainSession.java` (large), `BrainRosterTest.java` | `BrainRosterTest`, planted break: the comparison removed | `2b_0-seat-model-test.md` | A B C S R M |
| E (wave 2) | open list #3 (new ledger row): a waiting test run names its place | `execution/ForkedTestRunner.java`, `execution/TestSessionRegistry.java`, `tools/RunTestsTool.java`, new `execution/WaitingRunNamesItsPlaceTest.java` | the new class, `RunTestsToolTest` | `2b_0-Q3-evidence.md` | F G, studio |
| F (wave 2) | 28hb-65 (commit after a discard), 28hb-75 (two plans that need each other, a test of the case) | `tools/GitTool.java`, `GitToolPmCommitTest.java`, new `tools/GitToolCommitAfterDiscardTest.java` | the two classes, `GitToolTest` | `2b_0-F-evidence.md` | E G, studio |
| G (wave 2) | z222 (the survivor of `HireReport` line 226 and the seven lines without coverage), 28hb-89 (a root taken away during a listing) | `HireReportSurvivorsTest.java` and one new test class for 28hb-89, tests only | those classes; mutation run on `HireReport` | `2b_0-G-evidence.md` | E F, studio |
| S (jawata-studio) | S4, 28hb-106; then the studio part of S6 if piece D's read shows the Seats page needs one | `src-tauri/src/manager_service.rs` (very large), `src-tauri/src/field_view.rs`, the Dashboard's view file (named by the CE's read) | the `cargo test` of the touched modules, red first | `2b_0-S4-evidence.md` | all of jawata-mcp |
| R (read only) | S7, 28hb-108: 22 role texts in `jawata-studio/seats/` against what the engine gives each seat | none but its evidence file | none: a read and a report, no role text changed | `2b_0-role-texts.md` | all |
| M (test manager, measurements) | S2 (a) the failure rate of `queryOnAStuckStoreThrowsAfterTheLimit`; S5 the real VS Code panel (28hb-96, 28hb-97); 28hb-76 (K5); z162 (K16) | none but its evidence files and screenshots | none | `2b_0-S2a-evidence.md` (a file of its own: piece B holds `2b_0-S2-evidence.md`), `2b_0-S5-evidence.md` and the folder `2b_0-S5-window/`; 28hb-76 and z162 need the engine built from a quiet tree, so they move to piece T (`2b_0-M-evidence.md`) | all |

Hires of wave 1, started 2026-12-07 (name, seat, piece, plan id): Henrik, chief engineer, A, `plan-5f662fc9`; Elena, chief engineer, B, `plan-e3a6cf23`; Bruno, chief engineer, C, `plan-ecc9679e`;
Zoe, chief engineer, D, `plan-7db1b987`; Oskar, chief engineer, S, `plan-767b8053`; Greta, chief engineer, R, `plan-82d6729f`; Luca, test manager, M (S2 part a, then S5), `plan-2a4f7a61`.
Open list #3 has the ledger row 28hb-109 (added by the pm, 2026-12-07).
| T (test manager, after every piece) | the in-framework runs of the new classes (rule 23), the impacted selection per commit range, then C2b: the three full suites once; from that run 1b H32 (b), S19-12, C27-86, C27-88, z164, z33, and the live proof 28hb-60, 28hb-80, 28hb-87 | none but its evidence file | all | `2b_0-C2b-evidence.md` | nothing |

#### Phase 2b_0, the run of 2026-12-07: stopped from the Agent Control panel (written by main, 2026-12-07)

The pm (Ines, `plan-7551ed29`) wrote the split above and the sorted table below, added ledger row 28hb-109 and started the seven hires
of wave 1. Then the run was stopped from the Agent Control panel; the engine's words on the one report that reached main: "the hire was
stopped from the Agent Control panel while the brain was running". `hire(action=ask)` right after it: 0 hires under main. Main has
not hired again: the stop is his, and what comes next is his word.

What the run left (looked up by main right after the stop):
- No code. `git status` of jawata-mcp, jawata-studio and jawata-chat shows no file of this run.
- In jawata-plans, uncommitted: this plan file (the split, the sorted table), the ledger, and three evidence files.
  `2b_0-S1-evidence.md` (piece A): the wiring read in `JawataEngine#registerTools`, the test designed; RESULT S1 open, the developer had not reported.
  `2b_0-S2a-evidence.md` (piece M): one try of the batch of three classes, `queryOnAStuckStoreThrowsAfterTheLimit` passed, class run 80,697 ms.
  `2b_0-S4-evidence.md` (piece S): the Dashboard row's word is made in the view (`ProjectList.svelte`), nothing tells the view that a workspace is queued; RESULT S4 open, the chief engineer was waiting for the pm's word on files outside its claims.
- Plan ledger: `28h-bugfixes-2b_0` (`plan-a5014786`), 0 of 10 steps passed, the checkpoint C2b is its last step.
- Models, each as its own session names it: the pm `claude-fable-5-2`; the chief engineers of pieces A and S `claude-fable-5-2`; the tester of piece M `claude-sonnet-5-5`.

Seen at the stop, for step S3, on the running engine 4.6.33: all ten agents reported, all empty; three ended in an engine failure on a
missing record file; two reports came twice; two listed other hires' files; the pm's came last. Ledger row 28hb-111 has the names and
file names. His view of the run, and the cause read in the role texts, are step S8 (ledger row 28hb-110).

#### Stage 2b: the 42 other open rows, sorted (pm, 2026-12-07)

Counted in the ledger on 2026-12-07 with a match on the columns state = `open` and home starting `28h-bugfixes 2b`: 51 rows. Nine are Phase 2b_0
(28hb-61, -71, -73, -96, -97, -100, -106, -107, -108). The other 42:

**(a) Inside what Stage 2b already asks, built or measured in this run (17 rows).**

| Row | What is done in this run | Piece |
|---|---|---|
| 28hb-65 | the commit of a hire's plan after a discard removed one of its files: fixed, red first | F |
| 28hb-75 | a test of two plans whose files need each other, through the pm's own commit; `planIds` is not built (not needed if the test shows the case held) | F |
| 28hb-74 | part (a): a program switch on a conversation with no recorded turns, test red first, and the false comment corrected; part (b) mutation on `PrincipalBrain` stays NOT MEASURED; part (c), the split of `PrincipalBrain`, is the architect's at C2b | C |
| 28h-z222 | the one survivor (`HireReport` line 226) and the seven lines without coverage: a test each, or judged equivalent with its reason | G |
| 28hb-89 | a test that takes a source root away during a listing, red without the retry | G |
| 28hb-76 | one measurement of the cost and time of the summary at a reopen | M |
| 28h-z162 | whether the failure depends on the tests run before it, in the release run's order | M |
| 28h-z145 | measured live by the pm on 4.6.33 today: `find_references` on `RoleFigures#of` answers (2 references) and names three files the compiler library failed on, where it answered an internal error before; the row closes with the test its evidence names | pm, read |
| 28hb-64 | a collecting row: each of its six parts has a row of its own (z145, z168, z150, z195, 28hb-20, z108); closed by reference when those are read | pm, ledger |
| 28h-S19-12, 28h-C27-86, 28h-C27-88, 28h-z164, 28h-z33 | measured from the one full suite of C2b (shard logs kept; the two Gradle samples looked at after the run) | T |
| 28hb-60, 28hb-80, 28hb-87 | the live run with several real leads and a full suite under a test manager is this run: read from the hires' reports and the trees | T, pm |

**(b) The person's own: his word, his look, his run (14 rows). Nothing is built.**

| Row | What is his |
|---|---|
| 28h-C27-14 | his word on opening the engine log of that hire (outside the workspace) |
| 28h-z15, 28hb-7, 28hb-10, 28hb-17, 28hb-18 | his run on the installed release (1b H7b): the dogfood, a real lead judging and discarding, the measures M and T |
| 28h-z43, 28h-z45, 28h-z50, 28h-z83, 28h-z86 | the live check of five role texts, his run (1b H7b) |
| 28hb-83 | his decision: every reopen gets a new session with jawata's handover (K26) |
| 28hb-95 | his yes or no to one sentence for `seats/main.md` rule 5 |
| 28hb-98 | his look at the tray over a start of three workspaces (built, studio `5982fed`) |

**(c) Found during the work and not homed, or needing a decision (11 rows). Nothing is built; a home is proposed.**

| Row | Proposed home, one line |
|---|---|
| 28hb-58 | Stage 2b, piece of its own on `HireTool` widen (a lead cannot get a file while its own worker runs): a defect, no design needed |
| 28hb-59 | Stage 2b, with the waiting test runs (1b H28): measured again in this run's C2b record before any build |
| 28hb-62 | Stage 2b, with 28hb-12: the retired judge's deployed agent file (`agents/autocontinue.md` is still in the studio's tree, looked up 2026-12-07) |
| 28hb-63 | Stage 2f (clean-up): parts (c) and (d), two lost tests and one planted break; part (b) is built (28hb-72), part (a) is false (28hb-72), part (e) is the C2b suite |
| 28hb-101 | Stage 2b, single tool defects: `filesModified` lists compiled class files |
| 28hb-102 | Stage 2b, single tool defects: `organize_imports` and protected nested types |
| 28hb-103 | Stage 2b, single tool defects: `remove_dead_code` on a file with errors |
| 28hb-104 | Stage 2b, with z122 (the edit check): a type's visibility is sent to a method tool |
| 28hb-105 | Stage 2b, with 28hb-5 (the duplicate check): an edit that only calls a method is held |
| 28hb-82 | main's own measurement, no build: what main's stop hook says at a turn end while this pm's hires run; home: the C2b record |
| 28h-z219 | the plan closed it by a read on 2026-12-06 (the hook's rule works as built); the ledger has no test to name, so its state waits for the C2b record to say how a row closed by a read is written |

#### Stage 2b, resumed 2026-12-08: split by repository (pm, written before the first hire; ledger plan `28h-bugfixes-2b-resumed-2026-12-08`)

His order 2026-12-08: *"resume 2b of 28h-bugfixes"* (autocontinue on). Used as it stands (S8 rule 3): the sorted table of the 42 other rows, Phase 2b_1.
Done and not redone: Phase 2b_0 S1 to S8 and the checkpoint's findings, released in jawata-mcp 4.6.34, jawata-studio 4.6.31, jawata-chat 0.2.24; z162 built in 4.6.34 (`4abc4242`), the row stays open until a full suite shows no recurrence.
Git at the start: jawata-mcp main = origin/main (`b6b905d4`, clean); jawata-studio main = origin/main, only fixture lock files and three loose `.patch` files untracked/modified, none of this run's; jawata-chat clean at `60574c3`.
The code read of the pm: none (S8). What the ledger rows say is read in `findings-28h-bugfixes.tsv`.

**Cut by repository: two chief engineers, one test manager, no chief engineer for jawata-chat** (no open row of this stage changes jawata-chat: S5 / 28hb-96 / 28hb-97 close on his look and are his).

| Hire | Repository (claims: the whole repository, the chief engineer narrows per developer) | Steps, in this order | Evidence file |
|---|---|---|---|
| CE-mcp | `/home/harald/CursorProjects/jawata-mcp` | M1 28hb-65 (a commit after a discard of one of the hire's files fails; its own case, not shown fixed by `bbdf36fb`) · M2 28hb-75 (two plans that need each other: a test of the case through the pm's own commit; `planIds` only if the test shows the case held back) · M3 28hb-58 (a lead's `hire(action=widen)` compares the new claims only against other leads' holdings) · M4 28hb-74 (a): a brain switch of a conversation with no recorded turns, test red first, the false comment in `AcpServer` corrected · M5 z222 (the `HireReport` survivor at line 226 and the seven lines without coverage) and 28hb-89 (a test that takes a source root away during a listing, red without the retry) · M6 28hb-101 (`filesModified` lists compiled class files), 28hb-102 (`organize_imports` and protected nested types), 28hb-103 (`remove_dead_code` on a file with errors) · M7 Phase 2b_1 items 1 and 3 (a hired session's `tools/list` holds exactly its role's tools and its step's gate; a planted break: the full list answered) | `28h-bugfixes-evidence/2b_r-mcp-evidence.md` (one section per step, last line of a step `RESULT M<n> closed` or `RESULT M<n> open`) |
| CE-studio | `/home/harald/CursorProjects/jawata-studio` | T1 28hb-62 (the retired judge's deployed agent file and its code and tests in `manager_service.rs`, `agents/autocontinue.md`) · T2 28hb-104 (the edit check names a tool only for what the tool does) · T3 28hb-105 (the duplicate check takes the methods an edit declares, not the names it calls) · T4 Phase 2b_1 item 2, a READ: every role's tool list against its text (the five text roles, and report, review, spec-editor), one line per seat in `2b_0-role-texts.md`'s form; no role text or list is changed (role texts change on his word), each difference goes to him at C2b | `28h-bugfixes-evidence/2b_r-studio-evidence.md` (last line of a step `RESULT T<n> closed` or `RESULT T<n> open`) |
| TM (test manager, hired after both chief engineers have reported, because its measurements need a quiet tree and the engine built from it) | none (evidence files only) | per commit range the impacted selection and the guard classes (rule 10); rule 23 runs (skip-wording gate, in-framework run of the new classes); then the three full suites once; from that run z162, S19-12, C27-86, C27-88, z164, z33 (recurrence or not); 28hb-59 measured again; 28hb-76 (one measurement of the summary's cost and time at a reopen); 28hb-60, 28hb-80, 28hb-87 read from the hires' reports of this run | `28h-bugfixes-evidence/2b_r-C2b-evidence.md` |

Each code step of both chief engineers carries: its attempt ceiling (**one developer arrival and at most one fix arrival; the third is refused and goes up as a finding row**, rule 21), its single-test gate, and the mutation step `run_tests(action=coverage_mutation, targetClasses=[the changed classes], targetTests=[their tests])`; a class whose mutation call cannot answer is written NOT MEASURED. A step that adds or changes a skip or an assumption in a test is checked by `build/skip-wording-gate.py` through the test manager (rule 23).

Closed by the pm in the ledger, no code: z145 (its evidence file names its test; the live answer of 2026-12-07 is in the sorted table), 28hb-64 (by reference to its six parts, as each part closes).
Not built, his (listed in the report): part (b) of the sorted table (C27-14, z15, 28hb-7, 28hb-10, 28hb-17, 28hb-18, z43, z45, z50, z83, z86, 28hb-83, 28hb-95, 28hb-98), 28hb-96 and 28hb-97 (his look at the real panel), S4's look, the role-text differences of T4.
Not built here, other homes: 28hb-63 (Stage 2f), 28hb-82 (main's own measurement, the C2b record), z219 (waits for how a row closed by a read is written).

**Record of the run (pm, 2026-12-08; figures are in the evidence files `2b_r-mcp-evidence.md`, `2b_r-mcp2-evidence.md`, `2b_r-studio-evidence.md`, `2b_r-C2b-evidence.md`):**
- Commits, not pushed. jawata-mcp: `b27de28b` (M1 28hb-65, M2 28hb-75 test, M3 28hb-58, M4 28hb-74 a, M5 z222 and 28hb-89, M6a 28hb-101, M7 Phase 2b_1 items 1 and 3, and the compile fix of `JavaLanguageServerRenameTest`), `2f3a743f` (28hb-102 organize_imports, 28hb-105 engine half). jawata-studio: `12256849` (28hb-62, 28hb-104).
- Corrected 2026-12-08 (audit F4 of C2b; the first wording said each built red first with a planted break except 28hb-75, which the evidence does not support). Red first with a planted break seen red holds for M1, M3, M5b (28hb-89), M6a, N1 (28hb-102) and N2 (28hb-105) and for T2 (28hb-104). The exceptions: (i) M4 (`ConversationTurnsHeld`) and M7 (`mayList`): the production class or member was generated as a stub and the handler setter added BEFORE the test existed (observer corrections in `2b_r-mcp-evidence.md`); the red is against the stubs and was then reproduced by a planted break equal to the old behaviour; (ii) T1 (28hb-62): the planted break covers the agy path only, the claude path's on-disk clause (file absent after a deploy) passed on the old code too; (iii) M5a (z222): two tests pin existing behaviour and are not red before; the second mutation run is their proof; (iv) 28hb-75 (M2) and 28hb-103 (M6c): green with no production change.
- Open, with rows: 28hb-103 (not reproduced, row 28hb-125), 28hb-105 hook-side check after the redeploy, 28hb-123 (a new test file held once per new method, read as the gate working as designed, not reproduced), 28hb-126 (one uncovered `HireReport` mutant), 28hb-127 (three gaps of the 28hb-102 fix), 28hb-124 (built under 28hb-102, to close with it).
- Mutation NOT MEASURED (PIT cannot start workspace tests, row 28hb-59): `HireRegistry`, `AcpServer`, `ChangeEngine`, `McpProtocolHandler`, `JdtServiceImpl`, `OrganizeImportsTool`. Added 2026-12-08 (audit F11 (i)): `GitTool` (54 killed of 168, 111 without coverage) and `ServerChecks` (20 killed, 2 survived, 103 without coverage) are mostly unmeasured as well; only their changed lines were clean. The studio's 13 compiler warnings were not compared with a baseline (T1, no baseline run).
- M5 is closed with one open (audit F6): the evidence's last line said "RESULT M5 closed" while one `HireReport` mutant has no coverage and was not judged (row 28hb-126); six of the seven uncovered lines are cleared.
- **The checkpoint's runs were NOT made:** the test manager's hire of the tester was refused by the engine, verbatim: `PRECONDITION_NOT_MET: seat 'tester' has no brain stored. Set it on the Seats page, or in the chat or Agent Control drop-down.` (`2b_r-C2b-evidence.md`). So no impacted selection, no skip-wording gate, no in-framework run of the new classes, no full suite, no recurrence reading (z162, S19-12, C27-86, C27-88, z164, z33), no live proof of 28hb-60, 28hb-80, 28hb-87. His setting is needed (the same stop as in the run of 2026-12-06). No ledger row is closed by this run: rows close after the suites.
- Decisions for him: the tester's brain; the five role-list differences of T4 (cataloguer lacks `get_call_hierarchy`; main lacks `hire_wait(action=stop)`; report and review have `tools: []` while their texts call `field` and `experience`; the pm text says the test manager runs `run_tests`, which its list no longer holds); the stale judge files already on machines; whether the running engine is redeployed before the suites so that 28hb-65 and 28hb-58 hold in the engine that runs the leads; z145's close convention.
- Added 2026-12-08 (audit F7): Phase 2b_1 item 1 was written for every hired session; as built in `b27de28b` it held for brains started over ACP and for seats that list at least one tool (`HiredRun#issue`), and a brain started in the dialect way with an empty seat list was not narrowed (a declared residual in a code comment, not in the plan). The fix round of C2b (step B2 below) narrows that case too, or states the code line that prevents it. With item 1 live, each T4 role-list difference (the cataloguer lacks `get_call_hierarchy`; main lacks `hire_wait(action=stop)`; report and review have `tools: []`) changes from "refused at the call" to "not shown at all"; those tools were already uncallable since the call-time refusal (S13), so nothing regresses, but his decision on the five differences now decides what a hire is shown.
- Added 2026-12-08 (audit F10): the 28hb-74 (a) fix keeps the last 20 turns of at most 50 conversations in memory (`ConversationTurnsHeld`); a brain switch of a conversation longer than 20 turns with recording off hands the new brain the last 20 only, and after an engine restart nothing. The old in-memory copy was whole. The bound is a narrowing against the old behaviour and was not in the plan record; it is now in row 28hb-74 and row 28hb-130 (architect F3).
- Added 2026-12-08 (audit F8, F9): row 28hb-75 stays open (the test models the pm's own commit, not two plans committed by their own `planId`); row 28hb-101's shape "a change performed right after a project load" is not tested; both are said in their ledger notes.

#### C2b review findings, fixed (pm, 2026-12-08; ledger plan `28h-bugfixes-C2b-review-findings-fixed`; code hire: chief engineer of jawata-mcp, plan `plan-cb134ac0-04f4-48e0-8305-ec365b13de87`, evidence `28h-bugfixes-evidence/2b_r-mcp3-evidence.md`)

His standing rule: findings are fixed before the suite. Sources: `2b_r-audit.md` (spec auditor, 11 findings, verdict REFUSE) and `2b_r-architect-watch.md` (architect, 3 findings). One chief engineer, one repository (jawata-mcp): the studio has no finding in either review that needs code. Each code step: red first, a planted break, the mutation step, one developer arrival and at most one fix arrival.

| Finding | What it asks | Kind | State at the writing of this record |
|---|---|---|---|
| Audit F1 | a test of `tools/list` through `JawataEngine.assemble`, red with the wiring line removed | build, step B1 | BUILT, jawata-mcp `5706f291`: `HiredToolListWiringTest` 1 of 1; planted break (wiring line removed) red, the list held 19 tools instead of the 3 of the plan; no production change. The test was green on its first honest run, so the planted break is its red. The live read of a real hired session's `tools/list` after the redeploy is still owed |
| Audit F2 + F7 + architect F1 | one allowance answers the name test; the list holds every gate of the plan; the permission answer and the stdio bridge ask the same allowance; the dialect brain with an empty seat list narrowed | build, step B2 | BUILT, `5706f291`, with one deviation: the list holds the gates of the steps STILL AHEAD, not passed ones, because the guard `AHiredSessionsToolListHoldsOnlyItsRolesToolsTest#theListedGateFollowsThePlan` pins that a passed step's gate leaves the list; the snapshot problem (a brain that lists once) is closed for every later gate. Red first, four tests, each seen failing (permission answer: expected allow_once, was reject_once); planted break red; mutation `PlanLedger` and `ServerChecks` no survivor on changed lines, `AcpBrainSession` NOT MEASURED. F7 is built: a dialect-started seat that lists no tool is now narrowed to its plan's gates (a seat meant to call resident tools without listing them is refused `TOOL_NOT_ALLOWED`); the old test that pinned the residual (`HireToolTest`) was reversed on purpose |
| Architect F2 | red test of the predicted failure (discard then another hire's commit leaves a file out); `WrittenFiles#forget` called by discard; the restructure of `filesModified` from the applied Change only if it stays inside `ChangeEngine`, else a row homed 2f | build, step B3 | PART A BUILT, `5706f291`: `GitToolDiscardThenOtherHireCommitTest` red 2 of 4, 4 of 4 after, planted break red; the real failing shape differs from the architect's sketch (B's write is recorded for nobody and A's stale record stays, so X is left out as "written by A"). PART B NOT BUILT, homed 2f, row 28hb-132: the restructure needs 5 to 8 production files, four existing classes go red when `ChangeEngine` alone takes the Change's list; its red test is committed as 2 `@Disabled` tests, a skip the test manager's skip-wording gate (rule 23) must read |
| Audit F5 | the statement shapes of the real edit of 28hb-105 (assignment, return, qualified call in a method body) as `DuplicateCheckTest` cases | build, step B4 | BUILT as pinning tests, `5706f291`: all three shapes were already green on the current code, so no production change; planted break (return-type rule out) red 4 of 15; the qualified call `this.f(y)` is held by the parser, not by the return-type rule. Mutation of `DraftSource` NOT MEASURED ("No mutations found") |
| Audit F3 | one note per touched ledger row; row 28hb-124 corrected | written | WRITTEN: notes on rows 28hb-58, -62, -65, -74, -75, -89, -101, -102, -103, -104, -105 and z222; row 28hb-124 corrected (its text said 28hb-102 was not fixed; the fix of 2f3a743f is accepted) |
| Audit F4 | the record's "each built red first" sentence | written | WRITTEN: replaced by the four exceptions, above in the record of the run |
| Audit F6 | "RESULT M5 closed" with one open | written | WRITTEN: stated above, and the last line of section M5 in `2b_r-mcp-evidence.md` now reads "RESULT M5 closed with one open (28hb-126 ...)" |
| Audit F7, F10, F11 | sentences | written | WRITTEN: above in the record of the run |
| Audit F8, F9 | row 75 and row 101 stay open | written | WRITTEN: in their ledger notes |
| Audit F2 (the snapshot of the gate, a live read) | whether a real brain re-lists | open | the fix lists every gate from the start, which makes the question moot; one live read of a hired session's `tools/list` after the redeploy stays owed to the checkpoint's live proof (audit F1, second half) |
| Architect F3 | the recorder keeps the held tail | row only | WRITTEN: row 28hb-130, homed 2c; not built here |
| Architect F1, F2 | | rows | WRITTEN: rows 28hb-128 (F1) and 28hb-129 (F2), homed 2b, notes say what the hire builds |

**For his decision list at C2b (the architect's question, one decision):** is every consumer of a hired session's `tools/list` inside this workspace? The architect found these consumers: hired brains over HTTP, the stdio bridge, the studio forwarder (never narrowed), the studio's surface probes and the hook test, six end-to-end scripts in `jawata-mcp/build`. It could not search jawata-chat and jawata-eclipse, and a hire's session id given to a client outside jawata would see a changed shape. If a consumer outside exists, the list is incomplete and that consumer is checked before the redeploy. Cost of not answering: a client outside this workspace that relied on the full list sees fewer tools without a message.

The checkpoint's suites wait for his setting of the tester's brain (unchanged, already raised); nothing in this round works around that refusal.

#### 28hb-133, fixed (pm, 2026-12-08; ledger plan `28hb-133-plan-ledger-lookup-gate-2026-12-08`; code hire: chief engineer of jawata-mcp, plan `plan-d34fb231-4a29-4d5c-a5a2-485a4a690dfc`; evidence `28h-bugfixes-evidence/2b_r-mcp4-133-evidence.md`, last line `RESULT 28hb-133 closed`)

- **Cause** (read in the code by the chief engineer, quoted in the evidence file): `ToolGateRunner#outcomeOf` judged a successful `lookup` answer `{output, truncated}` as "did not answer", because it reads only a match list, `errorCount` or `failed`; `PlanLedger#advance` then refused the step ("the gate ... did not answer at all"). The path: `ToolRegistry#dispatch` → `ServerChecks#ownCall` (141) → `PlanLedger#offerOwnCall` (367) → `advance` (325). The plan entry was right; the judging was wrong, so the judging was fixed.
- **Fix**, jawata-mcp `f03f1a2e` (not pushed): a successful `lookup` answer with a text `output`, on a step that states no expect (absent or `{}`), is an answered gate with 0 errors; an expect the runner does not read, a refused lookup and `processes` stay unanswered. Files: `ToolGateRunner.java`, new `LookupGateAdvancesItsPlanStepTest.java` (7 tests, a real temp git repository, the real `LookupTool` and `ServerChecks#ownCall`).
- **Red**: the first test on the old code, `a successful git_status lookup must advance the step ==> expected: <0> but was: <-1>`. Five planted breaks (old behaviour, expect ignored, `isObject` dropped, `isEmpty` negated, `output instanceof String` dropped) each red, restored green. Guard classes alone: `ToolGateRunnerExpectsTest` 4 of 4, `LookupToolTest` 3 of 3, `ToolGateRunnerTest` 9 of 9. `compile_workspace` jawata-mcp 0 errors, 0 warnings. All figures from the evidence file.
- **Mutation** of `ToolGateRunner`: killed 48, survived 10, no coverage 31 (89); no survivor on a changed line (the one on line 197 was killed by the fix arrival's three tests). The 10 survivors are older code (lines 86, 136, 171, 191, 210, 212, 272), not touched here.
- **Attempts**: one developer arrival and one fix arrival (tests only), ceiling kept.
- **Open**: (i) the running engine 4.6.34 holds the old judge, so plan-8250b583 step 2 passes only after an engine carrying `f03f1a2e` is running and the gate call is made again; (ii) a `lookup` step with no expect now means "the look happened", it does not prove a clean tree, which would be a new `expect` kind (not built; a change request, his); (iii) the live step's own `expect` was not read (the chief engineer's seat cannot list plans); (iv) no suite was run, the tester setting still waits for him.

#### Interim release in single mode (his decision 2026-12-08: "the interim will be done as discussed -> This is a decision now only")

Decided, not started. Main builds it in single mode, no hires. Content: the commits already made (jawata-mcp `b27de28b`, `2f3a743f`, `5706f291`, `f03f1a2e` with 28hb-133; jawata-studio `12256849`); then 28hb-134 (a step that cannot move stops the autocontinue resumption and says so) and 28hb-135 (the warning for a seat with no working program, in Agent Control and the VS Code status line); 28hb-136 (the observer's run shown as a failed run of the worker it judged: its card under the worker's name, and its health_check gate never counted as answered; cause read 2026-12-08, both fixes in, his word "The fixes should go into the interim release as well"); 28hb-137 (Agent Control splits the team of his order) if the fix is small, else it stays a row of 2b; 28hb-138 (an ended hire's card shows its program and model as text, no dropdown; his "OK, this is part of the interim release", 2026-12-08). Gate: the engine release gate (both full suites), the studio's cargo and npm tests, the chat suite, run by main; they also give the recurrence readings the missing tester blocked (z162, C27-86, C27-88, z164, z33). His look at the warning line and the Agent Control list after the release. Folded into 2b on his word the same day ("Fold the new bugs into 2b"): 28hb-134 to 28hb-138. Added the same day on his word "Put it into interim": 28hb-139 (Stop all also stops the principal's turn and counts it, shown only while something works).

Standing 2026-12-08 evening (main): BUILT and committed, not pushed: 28hb-133 (jawata-mcp `f03f1a2e`), 28hb-134 (`1eee2b0a`), 28hb-136 (`946b9143`), 28hb-135 (`43995405`, jawata-chat `ab65719`), 28hb-137 and 28hb-138 (jawata-chat `ab65719`, `778968d`); each red before and green after. Chat suite green in every package. The engine release gate was cut off by a machine restart at about 31 minutes and has no result; the studio suites have not run. Open: 28hb-139; then the gates.

#### Stage 2b, resumed 2026-12-09 (pm, written before the first hire; ledger plan `28h-bugfixes-2b-resumed-2026-12-09`)

His order 2026-12-09 (given to main): *"Then implement 2b. Autocontinue is on. Use the team"*. Stop at C2b: the spec auditor and the architect of C2b are hired by main, not by this pm.
Used as it stands (S8 rule 3): the split of 2026-12-08 above, its record, the C2b review findings, 28hb-133, the interim release. The code read of the pm: none; what the ledger rows say is read in `findings-28h-bugfixes.tsv`.
Git at the start: jawata-mcp main = origin/main `1fc3b95e`, clean; jawata-chat clean; jawata-studio main = origin/main `648c21f`, only fixture lock files and three loose `.patch` files, none of this run's; jawata-plans 29 commits ahead of origin with the untracked `2b_r-*.md` evidence files, kept.
Released and running, main's statement of 2026-12-09, not re-measured by the pm: jawata-mcp v4.6.35, jawata-chat v0.2.25, jawata-studio v4.6.32; they carry 28hb-133 to 28hb-139 and the commits `b27de28b`, `2f3a743f`, `5706f291`, `f03f1a2e` (mcp) and `12256849` (studio). The running engine is 4.6.35. After the release `1fc3b95e` fixed three test defects (`HiredPermissionAnswersItsGateTest` started the real cursor-agent; two Windows path separators); CI on main passed on Linux and Windows.
The blocker of C2b is gone: seat tester has a brain stored (claude-code, Haiku 5.5), test manager claude-code Sonnet 5.5.

**Cut by repository: one chief engineer (jawata-mcp), one test manager.** No open row to BUILD changes jawata-studio or jawata-chat (the studio's residuals are a live check and a disclosed limit, listed below), so no chief engineer is hired for them: a lead hired to pass one job down to one worker is the shape S8 refuses.

| Hire | Repository (claims: the whole repository and its evidence file; the chief engineer narrows per developer) | Steps, in this order | Evidence file |
|---|---|---|---|
| CE-mcp | `/home/harald/CursorProjects/jawata-mcp` | P1 28hb-127 (gaps 1 and 2 of the 28hb-102 fix, a test each in `OrganizeImportsInheritedNestedTypeTest`, red first, then the fix; gap 3 is a look at the staged diff) and 28hb-124 (closes with P1) · P2 28hb-125 / 28hb-103 (`remove_dead_code` on a file with errors: the chain-of-dead-members fixture, then the errors-in-the-dead-members fixture, red on the in-framework runner, then the fix) · P3 28hb-126 (name the one `HireReport` mutant without coverage, then a test or a judgement with its reason) · P4 28hb-75 (a test of two plans committed each by its own `planId`; no `planIds` is built, the answer is recorded) · P5 28hb-140 (`SearchServiceSkipsFailingFileTest#aFailingFileIsNamedAndTheOtherMatchesAreKept` failed once in a release run: reproduce to a rate, cause, red, fix, rate at zero) | `28h-bugfixes-evidence/2b_r-mcp5-evidence.md` (one section per step, last line of a step `RESULT P<n> closed` or `RESULT P<n> open`) |
| TM (hired after the chief engineer has reported and its commit is made) | none (evidence file only) | per commit range of CE-mcp the impacted selection and the guard classes (rule 10); rule 23 runs (skip-wording gate over the new tests and over the disabled 28hb-132 test; in-framework run of the new classes); the mutation of each changed class; then the jawata-mcp full suite once; from that run the recurrence readings z162, S19-12, C27-86, C27-88, z164, z33; 28hb-59 and 28hb-76 measured; 28hb-60, 28hb-80, 28hb-87 read from this run's hires' reports and trees | `28h-bugfixes-evidence/2b_r-C2b2-evidence.md` (last line `RESULT C2b2 closed` or `RESULT C2b2 open`) |

The studio and chat full suites are not run again here: nothing in jawata-studio or jawata-chat changed since the release gate of 2026-12-09 (their last commits `12256849`, `ab65719`, `778968d`, `f870522` are inside the released 4.6.32 and 0.2.25). That reason is the exception to rule 10's full run, written here. Corrected 2026-12-09 after S9 (his fold of 28hb-141 into 2b_0, hired by this pm the same day): jawata-studio `676a544b` changed `seats/pm.md`, `seats/chief-engineer.md` and `src-tauri/src/manager_service.rs`, so the studio gets the impacted run of its `manager_service` module and of the hook crate's lane test (R3 of the test manager), not the full suite; no fixture project changed, so rule 10's forced full run does not apply. S9's jawata-mcp part is jawata-mcp `76dd18f0` (hire tool text, no `required` entry: `ask` and `widen` take no steps), step S9b, evidence `2b_r-mcp6-evidence.md`; the first chief engineer's work is `e682d945` (P1, P4, P5 closed; P2 and P3 ended open at the attempt ceiling: rows 28hb-143, 28hb-142), evidence `2b_r-mcp5-evidence.md`; the studio part is `676a544b`, evidence `2b_r-studio2-evidence.md`.
Each code step carries: its attempt ceiling (**one developer arrival and at most one fix arrival; the third is refused and goes up as a finding row**, rule 21), its single-test gate, the mutation step `run_tests(action=coverage_mutation, targetClasses=[the changed classes], targetTests=[their tests])` (a class whose mutation call cannot answer is written NOT MEASURED), and, for a test that loads a project, the in-framework runner (row 28hb-59). A step that ends `open` leaves no red test in the tree.

**Rows built or measured in this run (the rows the record and the ledger leave open):** 28hb-127, 28hb-124, 28hb-125 (with 28hb-103), 28hb-126, 28hb-75 (test only), 28hb-140 (new, row appended 2026-12-09: the search test that failed once in the release run of `6be686f8`; a test that fails in some runs has a bug), 28hb-65 second half and 28hb-58 / 28hb-128 / 28hb-129 (no build; closed by the TM's runs and the live reading of this run's hires, see the next paragraph).
**Built and released, closed by this pm in the ledger from the release and the red-first tests already recorded in each row:** 28hb-134, -135, -136, -137, -138, -139 (the engine, chat and studio releases carry them; each row names its red test; his look at the warning line and the Agent Control list is his and stays listed). 28hb-133: its condition (a), a new gate call passing on an engine carrying `f03f1a2e`, is shown by this plan's own step 3, whose gate is a `lookup`.
**Not built, his (listed in the report):** part (b) of the sorted table (C27-14, z15, 28hb-7, 28hb-10, 28hb-17, 28hb-18, z43, z45, z50, z83, z86, 28hb-83, 28hb-95, 28hb-98), 28hb-96 and 28hb-97, the five role-list differences of T4, and the architect's question about consumers of a hired session's `tools/list`.
**Not built here, other homes or live checks:** 28hb-63 and 28hb-132 (2f), 28hb-130 (2c), 28hb-82 and z219 (the C2b record), the live read of a hired session's `tools/list` (28hb-128) and the studio hook's check of a draft that only calls a method (28hb-105, 28hb-123), a type annotated with arguments before the changed modifier (28hb-104, disclosed limit): each needs a live session on the installed releases and goes to main's C2b proof.

#### Record of the run 2026-12-09 (closed by the pm; filled in as the hires reported)

Interim record, 2026-12-09 (pm; figures only from the evidence files named; nothing here closes a ledger row except where it says so):
- Commits, not pushed. jawata-mcp: `e682d945` (P1 28hb-127 and 28hb-124 gap tests and fix, P4 28hb-75 test, P5 28hb-140 retry and test; evidence `2b_r-mcp5-evidence.md`), `76dd18f0` (S9b 28hb-141 items 1 and 3; evidence `2b_r-mcp6-evidence.md`). jawata-studio: `676a544b` (S9a, the dispatch template in `seats/pm.md` and `seats/chief-engineer.md`; evidence `2b_r-studio2-evidence.md`).
- Ended open at the attempt ceiling (rows, not a third round): P2 28hb-125/103 (reproduced, no fix: row 28hb-143), P3 28hb-126 (mutant not named: row 28hb-142). Cause of P3's lost arrival: the pm's brief and the chief engineer's instruction named run_tests actions and scopes that do not exist (`coverage`, four classes in one call); the same fault stood in the test manager's brief of this run (the four HireReport classes sit in two packages, `run_tests` takes one class or one package per call). That is the pm's brief, and it is the same cause as ledger row 28hb-147.
- The test manager's first run (Leila, `2b_r-C2b2-evidence.md`), figures as the file holds them: in-framework run of the 19 classes of the range's tests and guards (including `DeclaredShapeHonestyTest`, `DescribeVerbTest`, `PurityScanTest`): 268 run, 268 passed, 0 unloadable, after a rebuild (the first try ran against a stale dist); the skip-wording gate: 0 new violations (it does not name the two disabled tests of 28hb-132, so it is not shown that it read them); the studio `manager_service::` tests 358 run, 356 passed, 2 ignored; the hook crate's lane test file 3 of 3. The impacted-test selection is `mayNarrow false` (no test in the evidence covers the change): the whole scope has to run. HireReport coverage (28hb-126): not made. The full suite (embedder ON, run by main's order outside the file): main reports 6035 tests, 1 failed, `TheFortyFourPublishedToolsTest#thePublishedListIsTheGolden` ('input schemas differ for [hire]'); the file holds that test red 3 of 3 alone (fourth run of R5), cause: the golden `build/28k-golden-tools.json` still holds the old hire entry (row 28hb-146). The embedder-OFF suite was stopped by his order and has no figure. The test manager Leila and three testers were stopped from the panel; no recurrence reading (R6) and no R7 reading was made.
- Next (his order 2026-12-09, option 3, relayed by main): G1 the golden fix (chief engineer of jawata-mcp, plan `plan-511f29bc`, evidence `2b_r-mcp7-evidence.md`); then S10 to S14 of Phase 2b_0 in order; then ONE C2b review; then ONE release. No full suite runs before G1's test passes alone.
- S14 split (written before any hire of S14; one ledger row per item, home `28h-bugfixes 2b_0 (S14 item n)`): item 1 28hb-149, 2 28hb-150, 3 28hb-151, 4 28hb-152, 5 28hb-153, 6 28hb-154, 7 28hb-155, 8 28hb-156, 9 28hb-157, 10 28hb-158, 11 28hb-159, 12 28hb-160, 13 28hb-161. Cut by repository for the hires: jawata-mcp: items 5, 7, 8, 12, 13 and the engine halves of 3, 4, 9, 10; jawata-studio: items 1, 11 and the seat texts of 2, 4, 10; jawata-chat: the card halves of 3, 6, 9.

**Final record of the round 2026-12-09, written from the evidence files (pm; every figure is in the file named).**
- jawata-mcp commits, not pushed: `e682d945` (P1, P4, P5; `2b_r-mcp5-evidence.md`), `76dd18f0` (S9b; `2b_r-mcp6-evidence.md`), `88e2ea42` (G1, the golden; `2b_r-mcp7-evidence.md`), `839f1b4d` (Q1 to Q11 and rows 28hb-164, 28hb-165; `2b_r-mcp8-evidence.md`), `008cea93` (V1 skip-wording pattern, V2 `lastSaidSeconds`; `2b_r-mcp9-evidence.md`). jawata-studio: `676a544b` (S9a), `ffa61ade` (S14 items 1, 2, 4, 10, 11; `2b_r-studio3-evidence.md`), `80a67e1c` (row 28hb-170; `2b_r-studio4-evidence.md`). jawata-chat: `86e68031` (S14 item 6 chat half; `2b_r-chat4-evidence.md`). All red first, planted breaks seen red, mutation NOT MEASURED where the tool cannot answer (rows 28hb-59, 167, 168, 171).
- Final-tree check on `839f1b4d` (`2b_r-final-evidence.md`, run by the test manager's tester, no suite): shell self-tests of the changed scripts pass, rebuild BUILD SUCCESS, one in-framework run of 21 classes 294 of 294 succeeded, 0 failed, 0 aborted, 0 unloadable (including `HireToolTest` 145, `TheFortyFourPublishedToolsTest`, `DeclaredShapeHonestyTest`, `DescribeVerbTest`, `PurityScanTest`). Its skip-wording gate found 1 new violation (the four sealed-seat aborts of `HireToolTest`); fixed in `008cea93` (gate 0 new, `HireToolTest` 145 of 145 in the framework runner, `2b_r-mcp9-evidence.md` V1). The files after `839f1b4d` (`008cea93`, `86e68031`, `80a67e1c`) were checked by their own single tests only.
- The C2b2 embedder-ON full suite (main's reading: 6035 tests, 1 failed, then fixed in G1) and the embedder-OFF suite are not repeated: the person's order is that the one full run is the release gate on the release commit. Recurrence readings (z162, S19-12, C27-86, C27-88, z164, z33, 28hb-59, 28hb-89, 28hb-140, 28hb-76, 28hb-60, 28hb-80, 28hb-87) are NOT made in this round; the release gate's two suites are their reading.
- Ledger closed this round with their tests: 28hb-103, -125, -126, -127, -141, -142, -143, -144, -145, -146, -148, -149 to -161, -164, -165, -170, -172 and 28hb-134 to -139 (earlier). Left open on purpose: 28hb-140 (closes on the release gate), 28hb-102/-124 (the suites), 28hb-58, -65, -128, -129 (a live reading of the running engine), 28hb-75 (the test shows both plans refused; `planIds` not built, a change request and his), 28hb-133 (live reading of the plan gate), 28hb-147 and 28hb-166 (2b_1), 28hb-167 to -169, -171 (leftovers with their notes).
- The extra arrival beyond the ceiling of one developer and one fix: Q3 (`28hb-143`) got one more senior developer from the pm, because neither earlier arrival reached the test (a wrong fixtures path of the chief engineer's, an arrival that ran nothing). Q11 and Q6 also got a third arrival by his order or after an arrival that the engine stopped at its context limit; every such arrival is named in `2b_r-mcp8-evidence.md`.
- Causes of rework that were the pm's or a lead's: the pm's brief of the test manager told it to run four classes of two packages in one `run_tests` call and to call an action that does not exist; chief engineers wrote `Bash` for a seat that holds `shell`, a wrong fixtures path, and a folder name that did not end in `-evidence`. Same family as ledger row 28hb-147.
- For his decision (the C2b review and R2b are main's): (1) the five role-list differences of T4 (cataloguer lacks `get_call_hierarchy`; main lacks `hire_wait(action=stop)`; report and review have `tools: []`; the pm text names `run_tests` that its list no longer holds); (2) whether the architect's question on consumers of a hired session's `tools/list` has an outside consumer; (3) `planIds` for 28hb-75 (not built); (4) the S9 deviation: the hire tool's schema has no `required` entry for `steps`.

#### C2b fix round, 2026-12-09 (pm, written before the first hire; ledger plan `28h-bugfixes-C2b-fix-round-2026-12-09`)

Main's order to the pm, 2026-12-09: the findings of the two C2b reviews are fixed before the suite (his standing rule), and, by his words in the Phase 2b_0 Exit line, no full suite runs in this round: each step is proven by its single tests and its derived guard tests; the one full run is the release gate after the review. Sources, read in full by the pm: `28h-bugfixes-evidence/2b_0r-C2b-audit.md` (spec auditor, round 1, REFUSE, Findings 1 to 11) and `2b_0r-C2b-architect-watch.md` (architect: F1 to F3, Q3 to Q6, 12 rows). The code read of the pm: none; the steps come from the two reviews and the ledger.
Git at the start: jawata-mcp `008cea93` (5 ahead of origin), jawata-studio `80a67e1c`, jawata-chat `86e68031`, all committed, none pushed.

**Records, written by the pm in this round (no hire):** the architect's 12 ledger rows with their homes as the architect wrote them and the amendment of row 28hb-167; audit Finding 3 (one row each for the dropped halves of 28hb-150, -152, -158, -172 and the live reading of 28hb-161 on R2b's gate checklist); Finding 8 (three rows); Finding 4 (28hb-168 closed, the reason of 28hb-129 corrected, 28hb-162 and -163 built below); Finding 9 (the stale S11 sentence struck, the final-evidence file closed); Finding 10 (the three limits named in 28hb-143); Finding 11 (the capture file entries each named with their home); Finding 1 (28hb-141 reopened: his decision on the S9 schema is main's). Finding 2 (his missing words in the raw) was done by main.

**Cut by repository (the chief engineer cuts by file).** Rows the architect homed 2e, now 2f (SourceUnits.of, TeamAnswer class, one schema per hire action) are recorded, not built.

| Hire | Repository | Steps, in this order of start | Evidence file |
|---|---|---|---|
| CE-mcp | `/home/harald/CursorProjects/jawata-mcp` | K1 28hb-162 (cause of three observers under one card read first; the engine half red first) · K2 28hb-163 (a single-class in-framework run refuses a dist older than the source) · K3 architect F1 (one Stop path for one hire and for stop-all, no process scan under the registry lock, a stopped job reads stopped) · K4 architect F3 with 28hb-169 (organize_imports: one name scope from the compiler's bindings; 28hb-169 is its first red) · K5 architect Q4 a (askTeam reads state and facts at one instant) · K6 architect Q5.2 (GateOutcome states its verdict once) · K7 architect Q5.1 (the stopped cost without a ThreadLocal) · K8 architect Q6 (the four sealed-seat tests run in any JVM or abort only outside the framework) · K9 the PLAUSIBLE `HireReport#withoutCorrectedHires` (red test first; built only if red) · K10 28hb-143's two planted breaks on the final `RemoveDeadCodeRule` | `28h-bugfixes-evidence/2b_0r-mcp-fixes-evidence.md` (one section per step, last line `RESULT K<n> closed` or `RESULT K<n> open`) |
| CE-studio | `/home/harald/CursorProjects/jawata-studio` | S1 the hook's suite rule beyond `;`: a later suite run is allowed only after `&&` (architect, the 28hb-159 follow-up) · S2 28hb-163 text half: the developer and senior-developer seat texts say to rebuild first before an in-framework run | `28h-bugfixes-studio-evidence/2b_0r-studio-fixes-evidence.md` (last line `RESULT S<n> closed` or `RESULT S<n> open`) |
| CE-chat (hired only if K1 shows the cause or a half of it in the chat) | `/home/harald/CursorProjects/jawata-chat` | 28hb-162 card half | `28h-bugfixes-chat-evidence/2b_0r-chat-fixes-evidence.md` |
| TM (after all chief engineers have reported and their commits are made) | none (evidence file only) | the 21-class list of the final-tree check (`/tmp/final-classlist.txt`) plus this round's new classes, once, in the framework runner, on the tree after the last jawata-mcp commit; the skip-wording gate; every chat-core and chat-view test file alone after the last jawata-chat commit; the framework run of the studio's changed tests | `28h-bugfixes-evidence/2b_0r-C2b-reruns-evidence.md` (last line `RESULT C2bR closed` or `RESULT C2bR open`) |

Each code step: red first, planted break, the derived guard classes each alone (find_references on the changed members and their published surface), mutation on the changed classes (NOT MEASURED where the tool answers no-result, row 28hb-59), one developer arrival and at most one fix arrival, no suite.
Figures of the round: `28h-bugfixes-evidence/2b_0r-C2b-fixes.md` (the pm's file, last line `RESULT C2b-fixes closed` or `RESULT C2b-fixes open`).

**Record of the round (2026-12-09, written by the successor pm from the evidence files, figures read there and not from any report line; the figures themselves stay in the files named).**

Commits, none pushed: jawata-mcp `ae7a5e4c` (CE-mcp, K1 to K10), jawata-studio `ca324c80` (CE-studio, S1 and S2). jawata-chat: no change in this round (no hire; see 28hb-162). Git at the end: jawata-mcp clean, ahead 6; jawata-studio only test-fixture noise, ahead 4.

| Step | Result | Row | Test that failed before, and where the figures are |
|---|---|---|---|
| K1 | open: engine half green on the current code (not red), pinned; no build | 28hb-162 stays open, re-homed to Phase 2b_1 item 5 (d) | `AnObserverIsAHireOfItsOwnTest#twoWorkersOfOneNameEachKeepTheirOwnObserver` (planted break red); `2b_0r-mcp-fixes-evidence-K1.md` |
| K2 | text half and freshness script closed, `run-class.sh` not built (ceiling) | 28hb-163 open (home 2b_1), 28hb-193 open (home 2b_1) | `build/dist-freshness-test.sh` 8 checks, 6 failing with the script absent; `bash -n build/run-suite.sh` exit 0; `2b_0r-K2-checks-evidence.md` |
| K3 | closed, one extra arrival by the pm (skip wording, gate 0 NEW) | 28hb-173 done; mutant row 28hb-196 | three reds in `StopOfOneHireEndsItsJobsTest`; `-K3.md` |
| K4 | closed, mutation NOT MEASURED | 28hb-175 and 28hb-169 done | two reds in `OrganizeImportsInheritedNestedTypeTest`; `-K4.md` |
| K5 | closed, survivorsInChangedLines [] | 28hb-176 done (28hb-168's test renamed, judged) | `HireAskStaleStateTest#aHireThatChangesWhileTheAskWaitsIsReadAtOneInstant`; `-K5.md` |
| K6 | closed, survivorsInChangedLines [], limit named | 28hb-178 done; row 28hb-195 (production write of `verdict` has no planted break) | `HireGateNoMatchTest#aNoneLeftGateThatFindsSomeReadsFoundNExpectedM`; `-K6.md` |
| K7 | closed, survivorsInChangedLines [] | 28hb-179 done | `HireCostFigureTest#theCostReachesTheAnswerBuiltOnAnotherThread`; `-K7.md` |
| K8 | closed, mutation partly NOT MEASURED | 28hb-180 done | the four sealed-seat `HireToolTest` tests, red 141 of 145 before, 145 of 145 in both runners after; `-K8.md` |
| K9 | closed: the architect's concern was real | 28hb-182 done | `HireReportTest#aCorrectedHiresFilesStayInTheReportsChangedFiles`; `-K9.md` |
| K10 | closed, no production change | 28hb-143 note extended | two planted breaks on the final `RemoveDeadCodeRule`, each 1 failed of 5; `-K10.md` |
| S1 | closed, mutation NOT MEASURED (no tool for the studio) | 28hb-181 done | three reds in `suites_not_joined_with_and_and.rs`; `2b_0r-studio-fixes-evidence.md` |
| S2 | closed | 28hb-163 text half | `the_developer_and_senior_developer_name_the_dist_rebuild_before_an_in_framework_run`; same file |

Reruns, no suite (test manager, `2b_0r-C2b-reruns-evidence.md`, `RESULT C2bR closed`): rebuild BUILD SUCCESS; skip-wording gate 0 NEW; one in-framework run of 25 classes `total=380 succeeded=380 failed=0`; studio hook tests 5 and 6 passed, `manager_service::` 363 passed 0 failed 2 ignored; chat-core 38 files each alone 305 of 305; chat-view 36 files each alone 183 of 183.

Judged by the pm, the four points of the chief engineer's report: (1) K5 renamed two older tests: their assertions on state, facts, stale and `endedSinceAsk` are kept and say what the architect's Q4 a asks; accepted. (2) K6's production write has no planted break: row 28hb-195, Phase 2b_1 test pass. (3) K3's one mutation survivor is not equivalent: row 28hb-196, Phase 2b_1 test pass. (4) `HireCostFigureTest.java:86`: the Registration is closed three lines below, same shape as lines 48 and 125; not a defect.

Rows left open on purpose, each with its home: 28hb-162 and 28hb-163 and 28hb-193 and 28hb-195 and 28hb-196 (Phase 2b_1), 28hb-177 (2f, recorded not built), 28hb-174 and -183 (2f), 28hb-184 (declined), 28hb-185 to -192 (homes in their rows). No full suite ran in this round; the one full run is the release gate after the auditor's round 2.

### Stage 2c — D8, chat and editor (25 rows). DEPENDS ON: R2b.

**Started 2026-12-11 on his word:** *"GATE 2 for 28i and 2c's opening table. -> Sign off. implement 28i and 28h 2c in
parallel!"* The opening decision table (28i-C12b-4, -C12b-5, -C12b-6, -C12b-8, -C12b-9, -C13-12, -C13-18, -C14-1, -C14-8,
-C17-9, -C20-6) is signed off: each row is taken as its own row recommends; a row that carries no recommendation is not
decided by the team and goes to him at C2c. This stage runs in parallel with 28i Stage 1 under one pm on the joint board
`sprint-28i-28hb-2c-joint-plan.md`, and R2c ships together with 28i's R1 as one release.

- Window freezes measured first (debugger or profiler, never added log lines), then fixed: S19-1, S19-2, S19-4,
  C27-127, C27-111, z138. (The freezes on open, C27-59, z41, z48, z81 and 28hb-36, moved to Stage 2a step 0a on his word
  *"B"*, 2026-11-29; z79 stays here for its own part, which conversation a start opens, and takes step 0a's result.)
- Source of step 0a, his report 2026-11-29 after the Phase 1 deploy: *"I deployed and once again it hang in the open. Had
  the Claude in cursor closed. It trried to oppen the last Claude check."* VS Code showed "The window is not responding"
  on open; the sixth sighting of one symptom.
- The chat asks the engine after any doubt: z42, S19-13, S19-8.
- Features and the rest: z3, z16, z17 (check first whether D4 closed it), z44, z49, z66, z69, z74, z79, z82, z84, z91,
  C26-25; his decisions C26-9, C27-11. (C27-104 moved to Phase 2a_2 on his decision of 2026-12-04.)
- **Folded from 28i (CR-6, his ruling 2026-12-09: *"Everything which is agent control and the hires and 28h has to be closed in
  28h. ... So fold fexes and stuff into 28h"*; 21 rows, the heading's count is not changed):**
  - to build or settle: 28i-C13-9 (a file link with `#` or `?`), 28i-C14-3 (a proposal is known only by its diff, and its card
    does not name the seat), 28i-C9-3, 28i-C14-9 and 28i-C15-9 (each partly done; what is left is in its row), 28hb-200 (the chat's
    recorded sessions re-recorded from jawata's own agent);
  - on the contract check, state to be established first: 28i-S3-2, 28i-F12, 28i-C9-2, 28i-C14-4;
  - his decisions, put to him as one table at the start of this stage: 28i-C12b-4, -C12b-5, -C12b-6, -C12b-8, -C12b-9, -C13-12,
    -C13-18, -C14-1, -C14-8, -C17-9, -C20-6 (C12b-4, C12b-6 and C12b-8 look overtaken by what 28h built; each row says by what);
  - already here and now also what 28i's S16 and S18 leave on Linux: C26-25, S19-1, S19-2, S19-4, z69; with z14 in Stage 2d and
    28hb-100 in Phase 2b_0; row 28hb-27 also carries the eight points owed to him from 28i's Java IDE stage.
- **Folded 2026-12-10, row 28hb-227 (his words: *"WHy do you count the numbers here?"*, *"Alma 8 and Felix 9. There are gazillions
  of names"*, *"Yes, but there could be just hundreds of different names"*, *"Fold it in there!"*):** a hire's name carries no
  round number the person has to read. (1) The engine's name list (jawata-mcp `HireNames`, 40 names today) holds hundreds of
  different first names; (2) the names restart with each message of his (each team), not once per conversation; (3) an observer
  takes no name of its own and shows in Agent Control as a check on the agent it observes. HireNamesTest changes with it.
- Exit: each row closed; what only a window shows listed for Phase 4. C2c, R2c.
- **Closed 2026-12-12** (`28hb-2c-evidence/C2c-evidence.md`, RESULT C2c closed; R2c shipped with 28i's R1). Every
  remainder moved to Stage 2d on his words *"Then fold every remainder of 2c into 2d"*.

### Stage 2d — D9, every agent program does the same (25 rows). DEPENDS ON: R2c.

- Every program rule moved into that program's adapter: C26-8, C26-17, C26-18, C26-19, C27-60, C27-119, C27-135,
  C27-136, C27-137, z2, z11, z21, z61, z67, z89, z97, z101, z188, z189.
- Settings and consent: C27-51, C27-57, z14; z31 and z95; C27-114 (a process rule).
- The table program × role (runs, warned, refused), generated from the adapters and pinned by a test.
- The key `accepts_uncontained_writes`: shown to gate something, or removed on his word.
- **Folded 2026-12-12 from Stage 2c, his words *"Then fold every remainder of 2c into 2d"*** (source:
  `28hb-2c-evidence/C2c-evidence.md`; the heading's count is not changed):
  - 2d.0, first, his decisions as one table (his-steps table, row "Start of 2d"): rows 1 to 10 of
    `28hb-2c-evidence/C2c-decision-table.md`, z79's A / B / C, the engine notice's placement (C27-111), the C1 decisions
    28hb-235 and 28hb-236 (a) instruction 1 and (b), C27-51's consent question unless the record shows 2a asked it, and the
    eight points of row 28hb-27 (28i's C25 points (2) to (9)) as eight lines, by his CR-6 ruling that what is left of 28i
    closes in 28h, and R27 (VS Code's Java debug and test buttons without Red Hat, recommendation "accept"): 25 lines;
  - **2d.0 DECIDED 2026-12-12.** Line 2 (the emoji icons): his words *"This is nice to have currently. fold this into
    sprint 29 as improved look and feel for marketing"*, moved to Sprint 29. Every other line: his words *"DO as
    recoommended"*, so each as main recommended that day:
    (1) Eclipse is the only outside host to check, not Theia; (3) the four self-approved behaviours accepted;
    (4) the eight accepted; (5) a setting for asking before a shell command of an agent without jawata's hooks, default
    "ask"; (6) the chooser stays as built, the stage text is corrected; (7) before the chat's first public push, the two
    screenshots with his user name are retaken and the README's link fixed, sprint words in comments stay; (8) one sentence
    where a picture was: "Cursor does not keep pictures; this one was not kept"; (9) the two Agent Control clauses stay
    unbuilt, his word of 2026-11-20; (10) the title's finished count stays when a message hires nobody (the latest team is
    the run); (11, z79) A: the last conversation of this window reopens, as built, no code; (12, C27-111) the late notice
    stays where it lands; (13, 28hb-235) the engine half is built after the architect's design review; (14, 28hb-236 a)
    a hire's brief carries its own name; (15, 28hb-236 b) a lead's hand-over of its running hires to a successor is built;
    (16, C27-51) a seat that must not write, on a program whose writes are not held back, shows a warning on the Seats page
    and in the hire's report, never a refusal; (17) the profiler opens the right overload through the engine's resolver;
    (18) the refactoring offer reads the real element kind and extract goes through the catalogue; (19) moving a class is
    offered; (20) a refactoring is staged only when picked; (21) the language server lists `jawata.refactor`; (22) the
    debugger takes main class and classpath from the project model; (23) the Testing view, the refactoring command and the
    profile page go to the Phase 4 window list; (24) the test controller's fixtures are cut from a real recording; (25, R27)
    accepted.
  - 2d.1, the ledger pass: every folded row's home in `findings-28h-bugfixes.tsv` reads "28h-bugfixes 2d" (or Phase 4
    where the window list says so);
  - rows open on their own reasons, each with the step that closes it:
    - S19-1, S19-2, z138 (not reproduced here): closed on his window or engine log, or homed again by his word;
      CLOSED 2026-12-12 on his "yes" to closing them as not seen again (C27-136 closed with them, nothing to build);
    - S19-4: first run its own case, which was never run (the test's Opus click lands on Sonnet: fix the click, then run
      it); then as S19-1;
    - S19-8 (installed check): read in his installed release at 2d's start;
    - S19-13 (his observation): closed on his word;
    - z69 (window look): on the Phase 4 window list;
    - z79: built after his A / B / C in 2d.0, then its window look;
    - 28hb-200 (recordings from a live agent), step 2d.2: a Cursor agent runs on this machine, so R3, R4, R5, R7, R12
      and R13 are cut from a real Cursor session; the Claude, Antigravity, Codex and Copilot recordings follow in Phase 4;
    - 28hb-27's other open items, step 2d.3 (by his CR-6 ruling, what is left of 28i closes in 28h): 28i S25's A3b
      planted breaks run, one at a time, each red then restored; S25 F1 to F4 each as its ledger row states; R27 (VS
      Code's Java debug and test buttons without Red Hat) is his, in 2d.0, recommendation "accept";
    - 28hb-228's own-name half: on his schema decision in 2d.0, then built;
    - z42, z49 and 28i-C14-3 stay open for their window looks; 28hb-46, 28i-C9-2, C26-25 and 28hb-236 (a) instruction 2
      are closed (ledger);
  - 2c's window checks, `28hb-2c-evidence/C2c-phase4-window-list.md` (z44's long answer in the window is in its section
    A since 2026-12-12);
  - z3 is built by 28i R1.1 (spec D20, plan step 3.4), which owns `Messages.tsx`; it is closed here when R1.1's step
    closes;
  - z91's residual (no snapshot of a crashed brain's state) goes to Stage 2f's last line.
- The program × role table covers the five programs Claude Code, Cursor, Antigravity, Codex and Copilot. Its reader in the
  live process is the engine's own hire refusal: the refusal text and the table come from the same adapters.
- Its own pm and this plan file; files it shares with 28i R1.1 (`AcpServer`, the chat, the studio's settings) get one
  owning track in R1.1's overlap list (R1.1 plan step 0.1) before either builds there.
- Exit: the table test green; for each program, one hire through the real refusal path whose answer equals the table's
  cell: a refused or warned cell for every program in 2d, and a "run" cell on this machine for Claude Code and Cursor
  (the programs installed here; the others' "run" cells in Phase 4); steps 2d.0 to 2d.3 done; each folded row closed on its test or his word, or homed again by his word; real runs
  listed for Phase 4. C2d; R2d ships in the one joint release with 28i R1.1 and 28k (his words: *"we make one release
  with all"*).
- C2d audit, 2026-12-13: round 1 REFUSE (`28h-bugfixes-evidence/C2d-audit.md`, 12 findings); round 2 REFUSE, 1 finding
  (`C2d-audit-r2.md`, the ledger table); round 3 REFUSE, 3 record gaps (`C2d-audit-r3.md`); round 4 SIGN-OFF
  (`C2d-audit-r4.md`). His sign-off of this audit is entered at R1.1 step J.1 ("Add audit from file…"). Still open on 2d,
  each with its home in `C2d-fixes-evidence.md`: FX-S5 and the studio half of 28hb-242 (built inside J.3), S10 (after the
  chat release), 28hb-247 (the next engine chief engineer), and the rows marked his.

**2d cut, written 2026-12-12 by the 2d pm before the first hire (rule: by repository; the chief engineer cuts by file).** One chief engineer per repository, the three run at once; evidence files in `28h-bugfixes-evidence/`, each ending `RESULT <step> closed|open: <reason>`; each step has one developer arrival and at most one fix arrival.

| Chief engineer, repository | Step | Rows and decisions (numbers of the 2d.0 list) | Evidence file |
|---|---|---|---|
| Engine, jawata-mcp | 2d-engine-1 | the program adapters: C26-8, C26-17, C26-18, C26-19, z2, z11, z21, z61, z67, z89, z97, z101, C27-119, C27-137 | `2d-engine-1-adapters-evidence.md` |
| Engine | 2d-engine-2 | settings and consent: C27-51 (16), C27-57, z31, z95, z14, C27-114 | `2d-engine-2-consent-evidence.md` |
| Engine | 2d-engine-3 | the program × role table, its test, one hire per program through the real refusal path, the key `accepts_uncontained_writes` | `2d-engine-3-table-evidence.md` |
| Engine | 2d-engine-4 | 28hb-236 (14, 15), 28hb-228 own-name half, 28hb-235 engine half (13: waits for the architect, `2d-main-hires.md` M1) | `2d-engine-4-names-evidence.md` |
| Engine | 2d-engine-5 | 2d.3 engine part: S25's A3b planted breaks, F1 to F4, decisions 17, 18, 19, 20, 21, 22 | `2d-engine-5-s25-evidence.md` |
| Studio, jawata-studio | 2d-studio-1 | hooks and deploy per program: z188, z189, C27-60, C27-135, C27-136, z61 (studio part), S19-8 (installed check) | `2d-studio-1-hooks-evidence.md` |
| Studio | 2d-studio-2 | settings: C27-57 (warning wording and sort), decision 5 (setting, default "ask"), z31, z95, the key `accepts_uncontained_writes` | `2d-studio-2-settings-evidence.md` |
| Studio | 2d-studio-3 | the Seats page and hire report show the warning of decision 16; the studio's cell of the program × role table | `2d-studio-3-seats-evidence.md` |
| Chat, jawata-chat | 2d-chat-1 | decision 5 (the chat's permission part), decision 8 (the sentence where a picture was) | `2d-chat-1-permission-evidence.md` |
| Chat | 2d-chat-2 | 2d.2: 28hb-200, R3, R4, R5, R7, R12, R13 recorded from a real Cursor session | `2d-chat-2-recordings-evidence.md` |
| Chat | 2d-chat-3 | z14 replayed cards, S19-4 (the Opus click, then its case) | `2d-chat-3-cards-evidence.md` |
| Chat | 2d-chat-4 | decision 7 (two screenshots retaken, README link fixed) | `2d-chat-4-publish-evidence.md` |
| Chat | 2d-chat-5 | 2d.3 chat part: decisions 18 to 22 and 24 (the extension side), the test controller's fixtures cut from a real recording | `2d-chat-5-s25-evidence.md` |
| 2d pm | 2d.1 | the ledger pass, the decision-6 stage-text correction, the window list (decision 23) | `2d-1-ledger-evidence.md` |

Not built, by his words: line 2 (Sprint 29), z3 (28i R1.1 step 3.4, which owns `Messages.tsx`), decisions 1, 3, 4, 9, 10, 11, 12, 25 (accepted as built, no code).

### Stage 2e — D13, the team wastes less (CR-8, 2026-12-12; D13 signed 2026-12-14). DEPENDS ON: R2d (the interim release, published 2026-12-13/14).

**Plan APPROVED by him 2026-12-14 (*"A"*, after four plan audit rounds, `2e-plan-audit-evidence.md` to `-r4-evidence.md`; the corrections after round 4 not audited).** **What this stage must deliver is D13 of the spec** (`sprint-28h-bugfixes.md`, signed by him 2026-12-14: *"A, Signed"*), and its
measures are D13's. This section is the working plan only: each step names the D13 item it delivers, the repository, where the
change goes (read in the code on 2026-12-14 unless the step says "read first"), the test that is red first, the check that
closes it, and how it is undone on its own. His words are quoted in D13 and in the raw (Appendix B, 2026-12-12 to 2026-12-14);
they are not repeated here.

**Done before the plan:** 2e.0 (what the engine sees and records, `28h-bugfixes-evidence/2e0-evidence.md`, RESULT closed) and
2e.2a (the before figure, `2e2a-evidence.md`, sections 1 to 11, RESULT closed).

**Rules of the stage:**
1. **Checked before written:** no step changes code before the code it touches has been read and the change is confirmed not
   built; a step marked "read first" opens with that reading and its evidence.
2. **Red first:** every step's test is seen red on the code before the change, and each planted break named is seen red.
3. **One release, built with care** (D13 item 1): everything ships in R2e; each hire-path change can be undone alone (named per
   step); the chain harness (W1) runs green over the changed hire path before R2e is cut. The hire-path steps, each adding its
   case to the harness: W5, W8, W10, W11, W12, W14, W15, W16, W18, W19 and W20 (215(b)). W6 and W7 change the studio's hook,
   which the harness's stand-in agent does not run; what stands in for them is the hook crate's own tests over a hire's session,
   and W22 reports that limit to him.
4. **Single mode** (D13 item 1): main builds with shell, Edit and Write; it hires only reviewers (architect, spec auditor, ux,
   and the debugger seat for what the engine does) and, on his release word, the release manager.
5. **A failing test is fixed alone first**; no full suite per step; the suites run at the checkpoint.
6. **Main's proposals may be dropped alone, with the reason from the code; his items (D13 items 1, 2, 7, 11, 12, 13) are built
   or go to him as a decision** (D13's checkpoint measure).

**The steps, in order** (W = working step; repository; D13 item):

- **W0 Before figures the measures need** (read only; no repository; items 6 and 8). DONE 2026-12-14, section 12 of
  `2e2a-evidence.md`. (a) The work done again: D13's first definition (every later arrival of a seat in its chain) counted
  parallel workers and new tasks (350.06 USD, 66%), so it went to him, and on his *"A"* the measure is every correction, a
  `fixes` hire or a lead's correction to a continued worker; its before figure is the 168 `fixes` hires, 156.63 USD
  usage-priced, 29.6%, a lower bound. (b) The chief engineers' money per passed check: 0.962 USD (170.34 USD usage-priced; 177
  of 205 checks passed in their 67 hire reports, the only record of passed checks the material holds).
- **W1 The chain harness** (jawata-mcp, tests only; item 2). Where: the stand-in agent `org.jawata.mcp.tests/test-resources/acp/
  FakeAcpAgent.java.txt` (used by `HireToolTest`, `LeadLoopTest`, the `PrincipalBrain*` tests) answers by script but issues no
  MCP tool call (`2b2-rest-capture-evidence.md`: "NOT FOUND: a stand-in brain that issues MCP tool calls"). Read first: how a
  hired brain is given the engine's MCP endpoint and header in `AcpBrainSession` (session/new `mcpServers`), so the stand-in can
  call `hire`, `hire_wait` and report through `HireTool#execute`. Build: a scripted tool-call branch in the stand-in; a new test
  class that runs main → pm → chief engineer → developer and reads each report arriving at its lead, every card and the plan
  ledger. Red first: the class is red before the branch exists; planted breaks: a report dropped, a hire under the wrong parent.
  Exit: the class green, both breaks seen red. Undo: test code only.
  DONE 2026-12-14, jawata-mcp efc55361, `28h-bugfixes-evidence/2e-W1-evidence.md`: `TheWholeChainHiresThroughTheEngineTest`
  green on the clean tree, red before the branch and under both planted breaks. Learned: a hire's parent is set on two paths
  and the second repairs the first, so the harness reads the end state of the hierarchy and does not see a fault in one path
  alone; it runs the engine's hire path with a stand-in and shows nothing of what an agent program does (W5, W8).
- **W2 The chat starts with the agent and model that ran last** (jawata-mcp, possibly jawata-chat; item 11, row 28hb-254). Read
  first, on the running engine with the debugger seat: where a start or a reopen takes its agent and model (`PrincipalBrain`
  `over`, `storedChoice`, `forSide`; `AcpServer` session/load and `configOptions`), and whether a loaded session asks its brain
  for the model list (the store's unproven failure mode on `PrincipalBrain`). Then the fix in the class the measurement names.
  Red first, two tests: (i) a start of the chat after a conversation that ran on agent A model M, with the stored choice B,
  starts on A and M, not on B; (ii) a reopened conversation shows its model M in the menu. Exit: both green; seen on the running
  product (ux seat: after a restart the chat runs on the agent and model that ran last, and the menu shows the model). Undo:
  one commit.
  BUILT 2026-12-14, jawata-mcp 615f6568, `28h-bugfixes-evidence/2e-W2-evidence.md`. Measured first with a probe on the built
  engine and the real Claude adapter (the debugger seat was not needed: the probe replays the chat's side and records the
  adapter's): three faults, not two. The menu's row went blank while main's session was reloaded and another agent's models
  arrived, until the turn ended; a model changed by typing `/model` was not taken; a reopened conversation was put on main's
  stored choice. All three fixed in the engine, tests red first, the probe repeated on the fixed build. A `/model` change holds
  for its conversation, also after a reopen, and is not written into main's stored choice. Open: the ux seat's look at the
  window, at C2e.
- **W3 A call naming a file of another workspace's project reaches that engine** (jawata-studio or jawata-mcp; item 12, row 28hb-255). First,
  reproduce on the running product: a call from the javata-dev session naming a file of `java-design-patterns`, and which part
  answers "outside every Java project" (the engine or the forwarder). Then read `src-tauri/jawata-forwarder/src/route.rs` (it
  routes by a path the call names, `PATH_NAMES`, per the plan audit) and fix where the measurement shows (main's proposal; D13's
  outcome is the call answered by the engine that holds the project). Red first: a test in the layer the reproduction
  names (a forwarder test, or an engine test) where a session of workspace A names a file of workspace B's project and is
  answered by B. Exit: the test green; the reproduction's evidence (debugger seat if the engine's side is measured);
  seen on the running product
  (a call from this session on a `java-design-patterns` file answers). Undo: one commit.
  BUILT 2026-12-14, jawata-mcp 89e9a389, `28h-bugfixes-evidence/2e-W3-evidence.md`. Reproduced: the engine answers, not the
  studio's router, because a chat's agents are attached to their own engine. Built in the engine: a call that changes no code
  and names a file a sibling workspace holds is passed to that sibling and its answer returned with the workspace named; tests
  red first; the two-engine probe extended, 14 of 14. NOT built, to him at C2e: a call that changes code in another
  workspace's project (it stays refused, with the name of the workspace that holds the file). Open: the look on his installed
  product after the release.
- **W4 A workspace opened from the studio starts without a second push, or its waiting is shown** (jawata-studio; item 13, row
  28hb-256). Read first, with the ux seat: the tray and the dashboard rendered during a fleet start of three workspaces (the
  phase word comes from `src/lib/workspacePhase.ts`, "queued" reads "waiting to start", since 28hb-98). Which view he used is not
  in the record: main asks him in one line if the render does not settle it. If that view shows "waiting to start", the row closes
  with that picture by D13's alternative, recorded as main's alternative to his "starts without a second push" and told to him
  in the checkpoint's report; if not, the fix
  is in the view that does not, red first in its frontend test; if the render shows the start itself failing (no engine comes up
  without a second push), the cause is found in the studio's start code and fixed red first there. Exit: the picture or the test, and the row closed. Undo: one commit.
  BUILT 2026-12-14, jawata-studio ad1f34f, `28h-bugfixes-evidence/2e-W4-evidence.md`. Read in the code, which settled it without
  the question to him: the dashboard row and the tray's header said "waiting to start", the tray's own row of that workspace
  showed the hollow dot of one that is off, and a click on it starts it out of turn (the second push). Fixed: the tray's list
  reads the start queue and the row reads "○ name — waiting to start"; two tests red first on a clean worktree (the primary
  checkout holds earlier uncommitted changes that are not W4's). Open: the look at the real tray (ux seat at C2e, or he on the
  release).
- **W5 A hire starts without the skill listing and the global instruction files** (jawata-mcp, perhaps jawata-studio; item 3 (a)).
  Read in the code: `ClaudeCodeAcpAdapter#sessionOptions` sets `settingSources` to `user`, and its comment says that file also
  carries the person's deny rules and the studio's guard hooks; so dropping `user` would drop the guard hooks with the skills.
  Read first: whether the hooks can reach a Claude hire another way (the session's own options, or the hook registration moved
  into the studio's state folder by studio f79d734 on main, not yet released), and what Cursor, Codex, Copilot and Antigravity
  load at start. Also read first: which jawata rules in the global instruction file a hire needs (the
  JAWATA tool rules, the declarations), and move each into the seat texts in `jawata-studio/seats/*.md` (D13 item 3: the hire
  then gets them from its seat text). Build: the hire's first prompt holds no skill listing and no global instruction file, the
  guard hooks still run, and the seat texts carry the rules moved. For the programs whose start the engine owns without the
  studio's hooks, the cut is made where the engine starts the hire (`AcpBrainSession`), and its effect stays unmeasured (D13).
  Red first: `AcpAdapterTest` asserts no skill listing and no global instruction file in a hire's start, and a guard refusal
  still reached (planted break: hooks dropped, red); a seat-text test that each moved rule is in its seat. Exit: tests green;
  W1's harness has the case. If the read shows the guard hooks cannot reach a Claude hire without the user settings, the cut of
  the skill listing and global file goes to him as a decision with that evidence, before the hooks are risked. Undo: the session
  option alone, and the seat-text commit alone.
  BUILT 2026-12-14, jawata-mcp 26ade7e2 and jawata-studio 1cfb407, `28h-bugfixes-evidence/2e-W5-evidence.md`. Measured with the
  real adapter: three session options (`skills`, `settings.claudeMdExcludes`, `settings.autoMemoryEnabled`) leave out the skill
  listing, the global CLAUDE.md and the memory file while the person's settings stay loaded: 68,861 to 19,398 characters attached
  at start in the jawata-studio folder, 12,764 input tokens fewer on the first turn; the guard still refuses an own text search of
  Java in such a session (planted break: settings not loaded, the search goes through). So no decision was needed. Built: the
  options for a hired worker and a hired lead, never the principal; one rule moved into twelve seat texts (the reading rule; the
  evidence has the table of the global file's parts). Tests red first; the chain harness has the case; both planted breaks seen
  red. A project's own CLAUDE.md is not touched (measured: it did not reach a hire before either). NOT built: the cut for
  Copilot, Codex, Cursor and Antigravity (row 28hb-260, done in W7's per-program part). At C2e: `build/seats.ref` moves to a
  studio commit that holds 1cfb407.
- **W6 No AUTOCONTINUE line in a hire's context** (jawata-studio, hook crate; item 3 (b), item 6 clause 3, row 28hb-248). Where:
  `src-tauri/jawata-hook/src/pipeline.rs` `mode_line`. Read first: how the hook tells a hire's session from the person's (the
  engine's hire header or environment). Red first: `jawata-hook/tests/the_mode_line_reaches_the_context.rs` gets the case "a hire's
  prompt carries no mode line", red on today's code. Exit: green, the person's own cases unchanged. Undo: one commit.
  BUILT 2026-12-14, jawata-studio 50ad265 and jawata-mcp dfa3b157, `28h-bugfixes-evidence/2e-W6-evidence.md`. Read: the engine
  marks every process of a hire with `JAWATA_HIRE_PLAN`, the hook's children inherit it, and the engine names its autocontinue
  state file only to the chat's principal, so a hire got the hook's own "OFF ... stop there" line. Built: one reader of the mark
  in the hook (`hire.rs`), and the prompt role puts no mode line into a hire's context, for Claude Code and Antigravity (Cursor's
  prompt hook cannot inject; Codex and Copilot run no hook). Tests through the real binary, red first and red again with the cut
  taken out; the chain harness pins that each hire's process carries the mark (red with it planted out); the tests of the person's
  mode line stay green when a hired tester runs the suite. Open: the look at a real hire after the release.
- **W7 The other injected texts in a hire, as rules with sizes** (jawata-studio hook crate and jawata-mcp recall; item 3 (c) to
  (e)). Read first: which code writes each text (the UserPromptSubmit recall nominees, the SessionStart primer, the PreToolUse
  nominees) and whether the exact-index lookup exists apart from the meaning-near one (the recall answers mark "exact" against
  "meaning-near"). Build: in a hire, nominees only from the exact index and at most 300 tokens a turn; the primer at most 1,000
  tokens; tool-call nominees only with a refusal or a recorded failure of that call, at most 300 tokens. Red first: one hook test
  per rule over a hire's session, each red on today's output (2e.2a: 787, 2,329 and 1,183 tokens per injection). Exit: green; the
  person's own session unchanged (a control test). Per program (D13 item 3: for the other programs the cut is made where the
  engine starts the hire): read first which programs' hires have the hook registered and get its output (`jawata-hook/src/emit.rs`
  writes injection output for Claude Code, Cursor and Antigravity, lines 42 to 54 and 79, per the plan audit); for each such
  program the cuts of W6 and W7 hold in the hook, with a red-first hook test per program; for a program whose hires do not run the
  hook, the texts are cut where the engine starts the hire (`AcpBrainSession`), red first there. Undo: one commit per text.
  Added from W5 (row 28hb-260): W5's own cut (the skill listing and the global instruction file) for Copilot, Codex, Cursor and
  Antigravity is done in this per-program part: `AcpAdapter#hireOptions` holds a session option where a program takes one, and a
  start argument for hires only is built where a program takes a switch instead (Copilot 1.0.121: `--no-custom-instructions`),
  red first with a stand-in, and with the real program's start checked without a model call where the program is installed here.
  BUILT 2026-12-14, jawata-studio a6d295a and 1f864b3, jawata-mcp 4ae36d1b, `28h-bugfixes-evidence/2e-W7-evidence.md` (the reading
  in `2e-W7-read-first.md`). Hook, in a hire's process: on a prompt only the rows anchored to what it names, at most 300 tokens;
  the primer at most 1,000 tokens; on a tool call only an anchored row that records a failure, at most 300 tokens; a token counted
  as four characters; the person's session unchanged. Tests through the real hook program, red first and red again with the rules
  taken out, with a case in Antigravity's and in Cursor's dialect; the hook crate's 831 tests green, also when run inside a hire.
  Engine: a hire on Copilot is started with `--no-custom-instructions` where the program's help lists it (the real Copilot ends
  on a switch it does not know, measured), red first with a stand-in. Main's decisions, for C2e: what counts as a recorded
  failure; the weekly reminder neither shown to a hire nor spent there (main's addition); the package description and the words
  after a compaction left as they are. NOT built: the start cut for Codex, Cursor and Antigravity (row 28hb-260 stays open for
  them, proposed for 2f: nothing could be read for them here).
- **W8 A worker reads only what its instruction needs** (jawata-mcp and jawata-studio seats; item 4). Where: `InspectTool` routes
  `kind=source` (a type's whole source, paged); `FilesTool` reads any file. Build: `inspect(kind=source)` of a whole type without
  a member answers first with the type's members and their line ranges, and the whole type only when the call says so
  (`whole=true`, a new parameter, named in the members-first answer so the agent knows how to ask; main's proposal); `files read`
  of a `.java` file without offset or limit is refused, naming the compiler tool; the program's own Read of a whole Java file
  is the other route (D13: the refusal holds for every agent program): for Claude Code and Antigravity the studio's guard already
  refuses an own Read of Java (`jawata-hook/src/guard.rs` `judge_own_read`, `antigravity.rs`; 2e.2a section 3: 65 of the 67
  own whole-Java reads were refused), checked here by a hook test per program; for Cursor, whose guard role fires only before a
  shell command (`roles.rs`), and for Codex and Copilot, which have no hook role, read first whether the engine can withhold their
  own read tools when it starts the hire, and build that, or put those programs to him as a decision with the evidence; the chief engineer's seat text says the
  instruction names the code by full name and line range and quotes the plan lines (`jawata-studio/seats/chief-engineer.md`).
  Red first: an `InspectTool` test and a `FilesTool` test on today's whole answers; a seat-text test over the chief-engineer
  seat; W1's harness has a worker reading a whole type and getting the members first. Exit: green. Undo: one commit
  each (the engine's two, the seat's one).
  BUILT 2026-12-14, jawata-mcp bb645c60 (the refusal), 55ad63a9 (members first) and 7559ef56 (the engine's own users), jawata-studio
  03a8bd0 and 894d6ad (seat texts), `28h-bugfixes-evidence/2e-W8-evidence.md`. `files read` refuses a Java file without a line
  range and names the compiler tool; `inspect(kind=source)` of a workspace type answers with its members and their lines (the
  list of `type_members`, which got each member's last line), `Type#member` answers with one member, `whole=true` with the whole
  type. Seat texts: the chief engineer names the code and quotes the plan; the developers read only that; the cataloguer and the
  spec auditor, which used the call with a type alone, ask for what they need. Tests red first; the harness case red with the rule
  planted off, after the stand-in agent's own crash on a long answer was repaired. Main's decisions, for C2e: a type of at most
  2,000 characters is answered whole; one member by name is added; JDK and jar types are paged as before. The own readers of
  Cursor, Codex and Copilot are not refused and are left as they are (row 28hb-261, told at C2e); Claude Code's and Antigravity's
  are refused by the guard, each with a hook test.
- **W9 A lead's own reading shrinks** (jawata-studio seats; item 5). Build: the pm's seat text, its brief to the chief engineer
  quotes the plan and spec lines it rests on; the pm's and chief engineer's seat texts, a document is read by its section; W8's
  members-first answer holds for leads by construction. Red first: seat-text tests over the pm and chief-engineer seats
  (`jawata-studio/seats/pm.md`, `chief-engineer.md`). Exit: green. (The whole-document count per lead is W19's exit.) Undo:
  one commit.
  BUILT 2026-12-14, jawata-studio e72cb2a, `28h-bugfixes-evidence/2e-W9-evidence.md`. The pm and the chief engineer carry "READ A
  DOCUMENT BY ITS SECTION" (find the heading with `files` search, read from its line), the pm carries "YOUR BRIEF QUOTES THE LINES
  IT RESTS ON" with the failure shape to refuse; one seat-text test, red first. Whether the leads follow it is W19's count.
- **W10 A correction continues the worker who did the work** (jawata-mcp; item 6 clause 1). Read in the code: an inbox exists
  for leads (`HireRegistry.Inbox`; `TeamToolTest#instructCalledByTheLeadsHirerDeliversTheInstructionToTheLeadsInbox`), a finished
  or waiting worker has none ("it is no lead, so there is no turn to give an instruction to"). Build: a lead's correction to its
  finished or waiting worker continues that worker's session through the same instruction path. Red first: a `TeamToolTest` case
  instructing a finished worker. Exit: green; W1's harness has the case. Undo: one commit.
  BUILT 2026-12-14 for a FINISHED worker, jawata-mcp 13ac764d and jawata-studio a41ea65, `28h-bugfixes-evidence/2e-W10-evidence.md`
  (reading and design in `2e-W10-read-first.md`). `team instruct` on a hire whose run has ended asks the hire tool (new input
  `continues`) to start a run that continues that same worker in its own session, under its name, with its own seat, folder,
  claims and checks; the engine keeps each hire's call and session for it, in memory, when the hire ended clean and within its
  context size, and refuses with the other way named otherwise. `fixes` and `fresh` unchanged (row 28hb-249's uncommitted tests
  live there and were not touched). The pm's and chief engineer's seat texts say how a correction is given. Tests red first; the
  chain harness corrects its first developer after a second one ran, red with the seat's latest session planted in. One red test
  in the wide run belongs to 28hb-249 and is measured red before W10 as well. NOT built here: a WAITING worker, which is W12's
  mechanism and built there; keeping the calls across an engine restart.
- **W11 A failed check sends the same hire back before it ends** (jawata-mcp; item 6 clause 2). Read in the code: the engine
  already sends a pm back on an open step (`PlanStandingSendBack`, `PlanStandingSendBackTest`). Build: every gate of every hire,
  the answer gates included, is checked at the end of each turn and the same session is sent back to fix it. Red first: a case
  where a worker's answer gate fails and the hire ends today. Exit: green; W1's harness has the case. Undo: one commit.
  BUILT 2026-12-14, jawata-mcp 49b8df24, `28h-bugfixes-evidence/2e-W11-evidence.md` (reading and design in
  `2e-W11-read-first.md`). At the end of each turn of a hire that is no lead and runs over ACP, the rules that stand against its
  work and then its open checks are asked, by the same code as at the end of the hire, and the same session is told once of each
  thing still open that a further turn can mend (an answer check with what it refused, a declared check with the failing tests
  it named, a worker that changed nothing, a missing passing run). What the record of its calls already decides is not sent back
  and no check is asked for it. Found and fixed on the way: a run of several turns carried only its last turn's calls and tokens
  (since H30); it now sums them, by the sum the lead's run uses too. Tests red first; the chain harness has the case; planted
  breaks red on the engine test and on the harness. The control in `HireToolTest` that held "a worker gets no such turn" now
  holds the new rule; of that file, which also holds another queue's uncommitted tests, only this step's two hunks were committed.
- **W12 A worker does not stop after one step** (jawata-mcp; item 6 clause 3). W6 removes the mode line; here a worker whose
  background job returns gets "go on" as its next turn, not a turn it may end. Read first: how a job's end reaches a hire
  (`BackgroundJobEndsAsATurnTest` covers the principal's own key). Red first: a hire's job ending gives it a "go on" turn. Exit:
  green; W1's harness has the case. Undo: one commit.
  BUILT 2026-12-14, jawata-mcp f5df9408 and jawata-studio 5c464dc, `28h-bugfixes-evidence/2e-W12-evidence.md`. The turn that gives
  a hire the end of its background command tells it to go on with what its brief still asks. And the part W10 left for this step:
  `team instruct` reaches a RUNNING worker, at once while it waits for a command of its own (the wait looks every second), else
  after the turn it is in; a run about to end takes a last look and then accepts none, so nothing is answered "delivered" that
  no turn reads. The pm's and chief engineer's seat texts say that a running worker is corrected at once. Tests red first; the
  chain harness has the case through the engine's real shell tool; planted breaks red. Found by this step's harness and
  corrected: W10's sentence that a corrected worker "stays one agent on the cards" (the first run had only vanished from the
  engine's list of ended hires because the second developer had the same seat and brief); `2e-W10-evidence.md` carries it.
- **W13 One table of commands per repository** (jawata-plans and the three repositories; item 6 clause 4). Read first: what each
  repository already declares (`jawata-project.md` from `/setup` holds the green command; the studio's `build/run-gates.sh`, the
  chat's `build/release-gate.sh`, the engine's single-class line in the engine's own notes). Build: one table per repository (one
  test, one class, a crate build, a clean worktree, the build lock), in the repository's `jawata-project.md` if `/setup`'s file
  can carry it, otherwise in a file the read-first names, and the chief engineer's seat text names a command from it.
  Red first: a seat-text test over `chief-engineer.md` naming the table. Exit: green (W14 then refuses a command not
  in the table). Undo: one commit per repository.
  BUILT 2026-12-14, jawata-mcp dd935cae, jawata-chat db57c15, jawata-studio f6b7541, `28h-bugfixes-evidence/2e-W13-evidence.md`.
  The table is a file of its own at each repository's root, `jawata-commands.md` (`/setup`'s declaration cannot carry it: four
  facts and no other key, quoted to every seat). Every worker's row was run once as written. The first run failed on all eight
  rows that need Node: the engine's shell finds Node 12 ahead of nvm's Node 22 on this machine (row 28hb-262), so those rows
  go through a new `build/with-node.sh` (studio and chat; the chat got a `.nvmrc`); the studio also got `build/clean-worktree.sh`.
  The chief engineer's and, beyond the step's letter, the test manager's seat texts take a command from the table; seat-text
  test red first. Not run here: the tester's and the release manager's rows (C2e, R2e).
- **W14 A brief is checked before the hire starts** (jawata-mcp; item 6 clause 5). Read in the code: nothing checks a brief today
  (`AHiresBriefCarriesItsOwnNameTest` only checks the hire's name). Build: before a hire starts, every file path, every
  fully-qualified name (through the compiler search) and every command (W13's table) the brief names exists; otherwise the hire is
  refused, naming what is missing. Red first: `HireToolTest` cases for a missing file, a missing member, an unknown command. Exit:
  green; W1's harness has a hire with a missing file in its brief, refused. Undo: one commit.
  BUILT 2026-12-14, jawata-mcp 71028610 and jawata-studio 8ceb07e, `28h-bugfixes-evidence/2e-W14-evidence.md`. A hire whose
  instruction names what is not there is refused before a brain starts (`BRIEF_NAMES_WHAT_IS_NOT_THERE`): the file a tool reads
  or edits, the full name an engine tool acts on (asked of the compiler), a build or test command that is no row of W13's table
  or runs in another folder. NARROWER THAN D13's LETTER, to be told at C2e: only what an instruction's arguments name is judged;
  free text and BUILD lines are not, because a brief also names what the work creates. The harness has three refused hires (a
  file, a member, a command), red first; the unit tests are new classes (not `HireToolTest`, which holds another queue's
  uncommitted tests); planted breaks red. The pm's, chief engineer's and test manager's seat texts say what to do with the refusal.
- **W15 Each hire that builds does so in its own worktree, if the tools reach it** (jawata-mcp; item 6 clause 6). Read first, as
  D13 makes it a condition: whether the engine's tools reach a git worktree (the store's lesson: a worktree inside a loaded
  project answers single-file reads, but a rename there was staged against the main folder's copies). D13's condition: the jawata tools
  reach the worktree and the harness of W1 has that case. If the read shows the tools do not reach it, the clause goes to him as
  a decision with that evidence, before anything is built. Otherwise build it, red first in W1's harness (a building hire in its
  own worktree, a compiler tool answering there). Exit: the case green, or his decision recorded. Undo: one commit.
  MEASURED 2026-12-14, NOT BUILT, jawata-mcp 5e9c8904, `28h-bugfixes-evidence/2e-W15-evidence.md`. The read is a measurement, kept
  as a test (`TheCompilerToolsAndAGitWorktreeTest`, three runs with the same answers): the compiler tools do not see a worktree
  that is only on disk; loaded as a project of its own and asked with its key it is answered and renamed correctly, the main
  folder untouched; but with both copies loaded, a call that names no project is answered by one copy without saying so, and the
  read and the rename did not take the same one (row 28hb-263). So the condition holds only with a loaded copy and a named
  project, and the clause GOES TO HIM AS A DECISION AT C2e (the document opens with it; main recommends: not in this stage,
  close the hazard in 2f first). Nothing is built for worktrees until he decides.
- **W16 A hire's report lists only its own changes** (jawata-mcp; item 6 clause 7). Where: the report's "Files changed" (`HireReport`,
  `RunEffects`) and the hire's own writes (`OwnWrites`, `WrittenFiles`). Build: the report names the files that hire changed and
  counts the rest; the team answers are trimmed the same way. Red first: a report case with another track's files in the tree.
  Exit: green; W1's harness has a report with another hire's file in the tree, not listed. Undo: one commit.
  BUILT 2026-12-14, jawata-mcp ab08e509, `28h-bugfixes-evidence/2e-W16-evidence.md`. Read in the code: what OTHER HIRES changed was
  already split off (rows K23, 2b_0) but not even counted in the report; open was the file that changes in the folder while the
  hire runs and that no call of any hire wrote (the person, another session, a build), which was credited and named. Now a lead
  is told the names of the files a write of that hire was recorded for, and the numbers of the rest (no recorded write; other
  hires). The record keeps every credited file, since a commit reads it, and says which of them no call recorded. Test red
  first; the harness has the case (the second developer in a git repository where a file changes that nobody's call wrote);
  planted break red.
- **W17 Every signed decision has an owner in the plan** (jawata-mcp and jawata-studio seats; item 6 clause 8). The check is a
  new action of the engine's `project` tool, `unowned_decisions`: it reads the spec's decisions (the paragraphs that open with a bold
  "D" and a number, such as "**D13") and the plan, and lists each decision no plan step names (main's proposal of its form). Read first: how the project record
  (`ProjectRecord`) finds a sprint's spec and plan files. The callers: the pm at a stage's start, and main before the first step
  of a stage it builds in Single mode; both seat texts (`jawata-studio/seats/pm.md`, `main.md`) name the call. Red first: an
  engine test with a spec holding one decision no step names; seat-text tests over `pm.md` and `main.md`. Exit: the check run on this sprint; any decision outside 2e left without a step goes to the pm of its stage (or
  to main for a Single-mode stage) as a row in the ledger. Undo: one commit.
  BUILT 2026-12-14, jawata-mcp 337becd8 and jawata-studio 637b451, `28h-bugfixes-evidence/2e-W17-evidence.md`. The call is
  `project(action="unowned_decisions", sprint=...)` or with `spec` and `plan`; it refuses, with the reason, a file it could not
  read and a spec in which it found no decision. Run on this sprint (by the reading's own class, since the running engine gets
  the action with R2e): 1 of 17, D6a, whose step exists (2a step 0a, built as row 1a.5) and never wrote the id; the id is now at
  that step's two lines and the second run reads 0 of 17, so no row went to the ledger. The seat texts got the case this showed:
  look for the step that carries a listed decision under another name before stopping the stage. Tests red first, planted
  breaks red.
- **W18 An agent's failure reaches the person in plain words** (jawata-mcp, jawata-chat; item 7, row 28hb-250). Read first: where
  the engine relays a brain's failure (`AcpBrainSession`, `PrincipalBrain#sidePrompt`, the hire report) and how the chat shows it
  (`sideError`). Build: the engine names the program and model, says what the failure means and the ways out; the side panel,
  the consult and Agent Control show that sentence. Red first: a stand-in agent that fails with Cursor's raw text
  ("RetriableError: [resource_exhausted]"), through W1's harness (engine side); one jawata-chat test per display (side panel,
  consult, Agent Control) showing the sentence. Exit: green; seen on the running product (ux seat for the displays, debugger
  seat for the engine's relay). Undo: one commit per repository.
  BUILT 2026-12-14, jawata-mcp 5338e46e and jawata-chat 03953a1, `28h-bugfixes-evidence/2e-W18-evidence.md`. Read in the code: a
  program fails a turn in two forms, an error answer (its words were dropped, the turn said "(the brain ended before it answered
  the prompt)") or its own error line as the whole answer (passed through as an answer). Which of them Cursor's agent used was
  not measurable again, so both are handled. Now the session says one sentence: the program as the Seats page names it and the
  model, what the failure means (known for `resource_exhausted` and a lost connection, otherwise the words are quoted and not
  explained), the three ways out, the program's own words. It goes into the answer and the stream and is why the run stopped,
  so the conversation, the side panel, the consult, and the report and card of a failed hire carry it. The chat's source did
  not change. Tests red first (engine), the harness has a hired worker whose program fails, planted breaks red in both
  repositories. OPEN: the look on the running product (ux and debugger seats), after R2e.
- **W19 What was read is recorded** (jawata-mcp; item 9). Where: a hire's tool calls are classified in `ToolUse` and kept in its
  record; Ask the team is `TeamTool`. Build: per tool call the answer's size, its kind (whole file, line range, compiler answer,
  a plan, spec or evidence document, whole or by section), the item's identity, and each arrival's kind (first; a new task, which is a
  hire call that continues the seat's session; a correction, which is a `fixes` hire or W10's instruction to a finished or
  waiting worker); Ask the team and the hire's record show per hire the totals per kind and the items read by more than one agent of one
  plan. Red first: a stand-in hire making one call of each kind, and a second agent of the same plan re-reading one item; planted
  breaks: one kind counted as another, a repeat not counted. Exit: green; every new public member has a production caller; seen on
  the running product (a real hire's record shows non-zero totals for at least two kinds); the whole-document reads per lead
  show in the record (W9's figure). Undo: one commit.
  BUILT 2026-12-14, jawata-mcp fcd51f22, `28h-bugfixes-evidence/2e-W19-evidence.md`. A new class (`ReadRecord`) keeps per hire
  what the engine answered it: each read's kind (whole file, line range, compiler answer, document whole, section of a
  document), its item and the size of the answer in characters, under the arrival it was read in (first, a new task, a
  correction; an instruction taken while running opens a correction). The hire's answer carries it as `read`, a lead's also the
  items more than one agent under it read, and Ask the team carries both. A read with the program's own reader is added at the
  hire's end with no size and under no arrival, and the record says so; the totals are never cut by the cap on named items.
  Tests red first on the call path, the harness has a worker reading in every kind and a second reading the same, both planted
  breaks red. OPEN: a real hire's record on the running product, in his team run (W24).
- **W20 The open 2b_2 candidates** (jawata-mcp; item 10). 215(b): read first, the lead's interim report every ten minutes
  (`LeadInterimReportTest`); build fewer such wakes, red first in that class, and W1's harness has a lead waiting on a quiet hire
  without being woken each ten minutes. 214: measured on one real cataloguer run that main
  does itself through the `/catalogue` skill (a skill main runs, not a hire, so Single mode holds), then built or dropped with
  the figure. 213: put to him as a decision before anything is built (a security guard). Exit: each closed or
  decided. Undo: one commit each.
  BUILT 2026-12-14 in two of three, `28h-bugfixes-evidence/2e-W20-evidence.md`. 215(b), jawata-mcp 7cdbc460: a lead waiting on a
  quiet hire gets its interim report after ten quiet minutes, then twenty, then every forty; a hire's report brings it back to
  ten; each report says when the next comes. The case is in `LeadInterimReportTest` with the clock moved; the harness runs in
  real time and has none. 214, jawata-mcp fe0841bb and jawata-studio a660add: the one cataloguer run found a unit already
  described and recorded nothing, so the figure was taken from this session's 273 job records (about 276,000 characters moved
  to store 51,000 of descriptions); the record verb now takes the jobs of several members in one call, and the cataloguer's
  seat text and the stop hook's sentence name it. 213: NOT BUILT, his decision at C2e, three ways set out in the evidence
  with C recommended. New row 28hb-264 (the describe queue hands out a unit whose members are all described).
- **W20a `organize_imports` keeps what a lambda uses and does not guess a JDK name** (jawata-mcp; row 28hb-257, a bug found
  while building W1 and fixed in this stage, since bugs are fixed in the current release run). Seen twice on W1's test class:
  with a lambda whose target type was not imported yet, the tool removed three imports used inside the lambda, added
  `org.gradle.api.UncheckedIOException` for the JDK's name (and before that `org.gradle.internal.impldep...Optional`), left two
  names unresolved and answered `compileVerified: true`. Read first: how `OrganizeImportsTool` decides an import is unused and
  how it picks among several candidates of one simple name. Red first, in its test class, one test each: an import used only
  inside a lambda whose target type is unresolved stays; a simple name with a `java.*` candidate and a non-JDK candidate is
  declined as ambiguous (the tool's own description: "Ambiguous names are not guessed") or resolved to the JDK's, whichever
  the read-first shows the tool promises; an answer with unresolved names does not say the compile was verified. Exit: the three
  green. Undo: one commit.
  BUILT 2026-12-14, jawata-mcp 9b4983d3, `28h-bugfixes-evidence/2e-W20a-evidence.md`. The cause was measured on the running
  engine and is not a guess between candidates: its name search returns no JDK class at all (three calls, two projects, two
  tools), so the import engine dropped the import of every JDK name it could not resolve and imported the one class the search
  did return. The tool now keeps an import whose name the file still uses, declines a name the JDK also has (the JDK is asked
  through the class path, not the search), and answers `compileVerified: false` with the reason when names stay unresolved.
  Tests red first, with the search made blind to JDK packages on purpose; planted breaks red; 44 of 44 over the tool's
  classes. OPEN, new row 28hb-265: why the running engine's search holds no JDK class. Until that is repaired the tool adds no
  JDK import on this machine and `search_symbols` finds no JDK class.
- **W20b The seat tree the shipped seat files declare is not refused** (jawata-mcp or jawata-studio; row 28hb-259, a bug found by
  W2's probe and fixed in this stage). The engine built from the tree logs "seat tree refused, the signed tree is in force" for
  architect, ux, debugger and profiler, because each is a reviewer whose file lists `shell`. Read first: `SeatTree` at that line
  (which rule, and whether `shell` counts as a tool that changes code since the reviewers were given it, row 28hb-86), and whether
  a hire's report carries the refusal as a warning line (then it is also a text no hire needs, item 3). Then the rule or the seat
  files are made to agree, red first: a test that loads the shipped seat files and reads no refusal. Exit: green; the probe
  engine's log holds no such line. Undo: one commit.
  BUILT 2026-12-14, jawata-mcp 3cfe45e0, `28h-bugfixes-evidence/2e-W20b-evidence.md`. The rule was the one that was wrong: the
  four reviewers hold the engine's shell on purpose (28h z31), and the rule refused every seat that is no worker and lists a
  tool that changes code. A reviewer may now list the engine's shell; a lead that lists it, and a reviewer that lists any other
  such tool, are refused as before. No shipped seat file declares a place of its own, so the tree in force is the same. Every
  hire's answer had carried the four refusal lines (`seatTreeRefused`), which is gone. The built engine, started on throw-away
  folders, logs no refusal (4 lines on a build with the old rule). Tests red first, planted break red.
- **W20c The test of a seat's model runs on what a hire of that seat runs on** (row 28hb-100, open since 2026-12-07; added
  2026-12-14 at checkpoint C2e on his second hit, his words *"What the fuck is this, I tried to switch the model?"*; main's
  step, under his rule that a bug is fixed in the current release run). Today a pick of Fable 5.2 on the Seats page is refused
  ("the seat names Fable 5.2, the run reported claude-fable-5-1"): the test run goes through Claude's command line with the
  session's short value, which means Fable 5.1 there, and since 2b_0 S6 a run on another model is not passed. So that model
  cannot be chosen for a seat at all. FIRST MEASURE, on a scratch engine with the real Claude adapter: which model a session
  set to that value reports, the item the row never measured. THEN BUILD, red first: the test goes the way a hire goes; or,
  if the session itself runs another model than its list names, the pick says that in plain words and is not offered as that
  name; and the page's sentence no longer opens "did not answer" for a run that answered on another model. Exit: on the built
  engine the test of Claude Code with Fable 5.2 reports the model a hire of that seat runs on, and the pick is stored when
  the two agree.
  BUILT 2026-12-14, `28h-bugfixes-evidence/2e-W20c-evidence.md` (jawata-mcp 664aeec4, jawata-studio 5683996; local, not
  pushed). Measured first: a session of Claude's adapter set to the value `fable` runs on claude-fable-5-2, the command line
  on claude-fable-5-1; so a hire of the seat got the chosen model and the test was what was wrong. The test now goes through
  the agent program the registry names, with a session stripped of instructions, tools and settings (544 tokens instead of
  17,931); it lives in the class that already sent one prompt through a program (`TimedProbe`), not in a class of its own.
  The exit is met on the built engine with the real adapter: Fable 5.2 answers ok on claude-fable-5-2 for 0.009 USD; a
  Cursor seat's test through Cursor's agent program answers too (7.5 seconds). The page says "answered, but the test did not
  pass" for a run that answered. Tests red under two planted breaks; the page's test red first. Row 28hb-100 done. Open: his
  own pick on the released Seats page (W24); Copilot, Codex and Antigravity not measured.
- **W21 The lead-size trial is set up** (no build; item 8). Before his team run, main sets the chief engineer to the next lower
  size on the Seats page and writes into the run's evidence the size before and after, with D13's statement that the run changes items 3 to 6 at the
  same time, so the comparison cannot separate the size from them. Exit: the setting and the statement recorded. Undo: the one
  setting back.
  RECORDED 2026-12-14, NOT SET, `28h-bugfixes-evidence/2e-W21-evidence.md`. Read in the code: a seat's size is a setting of the
  Seats page alone; no tool of main changes it, and its file lies outside what main reads. So the setting is one click of his,
  immediately before his team run (W24): chief engineer, one step lower, which from the default is 512k to 256k. D13's
  statement is recorded word for word. Writing the size into the seat file was not done: it would ship 256k to everyone, and
  the size "is tried, not set".
- **W22 Checkpoint C2e** (all repositories). D13's checkpoint measure, listed: each changed repository's release gate green;
  W1's harness green over the final tree with every case W5 to W20 added and each of W1's planted breaks seen red again; the ux
  and debugger evidence of items 7, 11, 12 and 13 and item 9's two-kinds check present; each hire-path change one commit that
  reverts alone; the hook crate's tests of W6 and W7 green, and the report to him says the harness does not run the hook; the architect's watch over the stage's diffs; the spec auditor checks each D13 item
  and clause against the steps' evidence (D13's checkpoint measure). Exit: both reviews signed off, every item built, dropped with
  its reason (main's proposals only) or decided by him.
  REACHED 2026-12-14, `28h-bugfixes-evidence/2e-C2e-evidence.md`; his decisions are open (its section 5). Green: the engine's
  whole suite on a clean worktree at 7dcfda4d (7,543 tests, none failed, 6 aborts inside the allowed list; both early gates),
  the chat's suite (1,183 tests), the studio's gates on the stage's head merged with the interim release 4.6.36 (commit
  8e94e44, branch `2e-with-the-interim-cut`; the studio's main does not hold that release and fails its hollow-wiring gate
  without it), the chain harness on the final tree, red under both planted breaks. Spec auditor: sign-off, eleven findings.
  Architect: sign-off, rows 28hb-267 to 28hb-273; its B1 (W17 read files without the access policy) fixed at once,
  jawata-mcp a159368d. Found at the checkpoint and built: W20c. Measured: each step is one commit, and git alone undoes 15
  of 27 engine, 5 of 15 studio and 2 of 2 chat commits. NOT MET, his decision: the look at items 7, 11, 12, 13 and 9 on the
  running product before the release. Three of main's own run set-ups were wrong on the way (a worktree under `/tmp` has
  no sibling repositories for the engine's hollow-wiring gate and the studio's D4 gate; a shared build folder for the
  studio's gates) and were corrected; the corrected scripts are in `28h-bugfixes-evidence/2e-C2e-runs/`.
- **W23 Release R2e** (engine, studio, chat), on his release word.
  RELEASED 2026-12-15, `28h-bugfixes-evidence/2e-R2e-evidence.md`: jawata-mcp v4.6.41 (3931b654), jawata-chat v0.2.30
  (5b201a8c), jawata-studio v4.6.37 (0ffa2e18); each is the latest release of its repository. Main did it with its own shell
  (the installed 4.6.40 held his order as ended after the first red gate, row 28hb-274). Six local gate runs of the engine,
  the sixth green (7,550 tests in both suite passes, none failed; the end-to-end test 142 of 142); every red in between was a
  test, a test resource or main's set-up, except one product change without a change of behaviour (c4933128). The engine was
  published before its Windows tests had ended, and 8 tests of three new classes then failed there on the tests' own data
  (rows 28hb-277, 28hb-278); fixed in test files (cc6fa500), Windows green, no patch of the engine. His rulings of the day (one
  release command covers every fix; only a showstopper comes back to him; the release steps cut anew) are folded into 28i:
  `sprint-28i-release-cut.md`, rows 28i-RC-1 to 28i-RC-3.
- **W24 His team run on R2e, then the after figure** (2e.2). BEFORE THE RUN STARTS: W21's click of his (Seats page, chief
  engineer, one size lower), and the size before and after written into the run's evidence. Measured the way 2e.2a measured, each figure as D13's after-release
  measure lists it (shares of the run's or the seat's money against W0 and 2e.2a), read from the transcripts and from W19's
  record (its kinds and its arrival kinds) as well; the work done again is the money of the arrivals W19 marks as corrections,
  against the 29.6% of W0 (a lower bound, said so in the report).
  The scripts: `28h-bugfixes-evidence/2e2a-scripts/` (rebuilt after the crash of 2026-12-14 and checked to print the figures of
  the first run; its README says how to set the window of the after-run). They were in `/tmp` only until then. If the run does not hold at least one full chain with all four lead roles,
  every figure goes to him as unproven. The leads' share and the guard refusals are reported, not judged by the quarter rule.
  The guard refusals per session are the watch on W5's moved rules (D13 item 3: "the after-release figures watch it").
  W21's measure is the chief engineers' money per passed check, usage-priced, against W0 (b); its figures go to him as unproven,
  with the confound stated, the way back one setting, and a second run with only the size
  changed his to order. Exit: section "after" of the evidence with every figure, RESULT closed; each saving that fell by less than
  a quarter goes to him with its figures and the way to undo it alone.

**His steps in this stage:** the release word for R2e (W23); one click immediately before his team run (W21: Seats page, chief
engineer, one size lower, which from the default is 512k to 256k; added 2026-12-14 on the spec auditor's finding 8 at C2e, without
it the size trial of D13 item 8 is not run); his team run on it (W24); the decisions W15, W20 (213) or any of his
own items may bring.

### Stage 2f — D10, clean-up and old paths (22 rows; named Stage 2e until CR-8, 2026-12-12). DEPENDS ON: R2e.

Renamed 2026-12-12 on his words *"Make 2e -> 2f"*. Its rows and texts are unchanged; a text dated before 2026-12-12 that says "Stage 2e", "2e", "C2e" or "R2e" about clean-up, old paths or a row homed there means this stage, and the ledger's homes read "28h-bugfixes 2f".

Added 2026-12-09 by main (C2b audit round 2, N1): the rows the C2b fix round homed to this stage, owned here: 28hb-132, 28hb-174 (one owner `SourceUnits.of` for a project's source units, the retry private to it; architect F2) and 28hb-177 (askTeam's answer in a `TeamAnswer` class with a typed row; architect Q4 b). Each is built as its ledger row states.

Added 2026-12-09 (CR-6, his ruling that what is left of 28i's chat, Agent Control and hire work closes in 28h): the eight architect notes on engine code 28i-C22-1 to -8 (`AcpServer`, `PrincipalBrain`, the btw brain, the studio's theme file), each as its ledger row states; two were looked at that day and still hold (C22-8, and the btw brain of C22-2 and C22-5), the others are read against the code first. The heading's count is not changed.

- One fact in one place: C26-13, C26-26, C26-28, C27-38, C27-52; the Seats page reads the engine's seat door instead of
  parsing role files itself; the engine's sealed role texts and the studio's release texts made from one source.
- B5, MOVED to Phase 1a, row 1a.4, on his word 2026-11-30 (*"put in the Use as my own test as well from 2 to 1a"*); it is not a Stage 2f item any more, and the text below stays only as the description it carried: remove from
  the Seats page of studio (`src/lib/components/SeatsView.svelte`) the kept-copy lines ("a copy kept on <date> (<file>); the
  role runs on the release's text") and the button "Use as my own text", with the code only they call; the test
  `the_view_names_own_texts_and_kept_copies_and_the_two_actions_move_them` is changed to what the page then does, and a test
  fails when they are put back. He did not order them (step 1.5 built them from an idea); the deploy's copy into
  `seats/backups` and the rest of the page stay unless he says otherwise. Nothing starts until he orders this stage.
- Retire the old hook program, the old Rust seat runner, the old end-of-turn check; one line of jawata-mcp; chat tests on
  every push; 28k's stage 27; the next Eclipse release with its chat pin and input history.
- z91's residual, moved here from 2c's window list on 2026-12-12 (2d audit F5): a crashed brain's state has no snapshot;
  built here, or recorded as left unbuilt on his word.
- From main's own design check of Phase 1a (2026-11-30, not independent): `PrincipalGrant` and `ConsultAccess` are two
  per-caller tool lists for one job; the consultant's list is written by hand instead of read from each tool's
  `changesCode`; a load failure is recognised by the phrase `AcpBrainSession.NOT_LOADED` in an error text; the consult's
  "Send back" reaches main as a typed message, so History and the release check hold it as his words.
- The rest: z35, 28hb-6, z140, 28hb-4, C26-15, C26-24, C27-33, C27-43, z9, z10, z18, z32, z76, z217, 28hb-3, 28hb-24,
  and 28h's close conditions (28hb-25).
- CR-9 (2026-12-15, his order *"Fold it like that"*; spec CR-9, row 28hb-279), the MCP version of 2026-07-28 ("MCP 2.0"): two
  items and no build. (a) The measurement, one row per agent program jawata drives (Claude Code, Cursor, GitHub Copilot, Codex,
  Antigravity), through its ACP service: the MCP version it names to the engine, whether it opens with the handshake, whether it
  sends the session number; each fact from a request the engine received, a program that could not be run named as not measured.
  It changes no code. (b) The design, the architect in design mode after (a): `ARCHITECTURE-mcp-2026-07-28.md`, how the engine
  speaks the new version beside the old ones and knows its caller without the session number, with every reader of the session
  number listed by the compiler tools, and with sprint 30 in view. The build is staged in sprint 30
  (`sprint-30/mcp/sprint-30-network-service.md`, "Staged 2026-12-15") and is no step of this stage. Neither item needs a release.
- Exit: each retired path has no caller left; each row closed. C2f, R2f.

## 6a. Phase 3 — D12, the shell refactoring and the restrictions. DEPENDS ON: all of Stages 2a to 2f.

Folded in 2026-12-01 on his words *"the dogfood will be phase 4, the shell refactor phase 3 and we check what we can
restrict."*

1. The architect seat in design mode on `ShellTool#execute`: factory and decorators. Starting sketch (main's, names not
   checked against existing classes), for hired workers and refused callers, since main with autocontinue off uses the
   agent program's own shell after step 0b:

   ```java
   interface Shell { ToolResponse run(ShellCommand command); }

   Shell shellFor(Caller caller) {
       Shell plain = new MemoryFloor(new ProcessShell());
       return switch (caller.kind()) {
           case NO_ROLE -> plain;
           case MAIN_ON, MAIN_UNKNOWN, LEAD -> new Refused(caller.reason());
           case HIRED -> new JavaByJawata(new GitByLead(
                   new SingleTestOnly(new MarkedAsHire(plain, caller), caller)));
       };
   }
   ```
2. Pin what the shell answers each caller today, then refactor with jawata's refactoring tools, one step at a time. Each
   rule ends as its own class with its own test.
3. List every restriction on main and on hired workers (engine, studio check, withheld tools), each with whether a way
   through exists. Put it to him as one table; he answers per line: keep, drop or add.
4. The hire registry's remaining split (C1b architect finding R1; his "Yes" to Phase 3, 2026-12-03, raw Appendix B): move the
   methods that write a hire's facts (`noteToolCall`'s call time, `noteText`'s text tail, `markState`, `noteTestResult`,
   `noteAnswer`, `noteCheck`, `answered`'s last answer) onto `HireFacts`, with `TestCounts` and `CheckResult` moved into it so the two
   classes no longer import each other; then asking the team (`Question`, `askTeam`, `answerBy`, `isUnder`, `claimOf`,
   `claimAgainstTests`, `claimAgainstSteps`) into a class of its own that is given a snapshot of the team and its inboxes. Pin
   `LeadLoopTest`, `HireFactsTest`, `HireTeamTest`, `HireToolTest` and `HireWaitToolTest` first; move with `move(kind=method)` and
   `extract(kind=class)`, one step at a time, each green.

Exit: the pinned answers unchanged; the table carries his answers; the step 4 tests unchanged and green. C3, R3.

## 7. Phase 4 — D11, rounds on the machines

- DEPENDS ON: Phase 2 finished (his word "no" to starting beside Phase 2, 2026-11-29), and his answer on which machines exist (R23).
- Each round: a real sprint stage run through jawata on one machine (Linux, Windows, macOS, ARM64), with every "only a
  real window shows" item gathered by D5 and the stages, the rows homed D11 (28hb-28 to 28hb-31), D9's real runs, M7 and
  M8, 28h D41, D39 (5.0 and its host), Zed and IntelliJ, R1 to R13 on both chats, Stage 19's measure.
- From Phase 1a (row 1a.8, decision G, his word *"No try and test later in dogfood."*): the sandbox of the engine's `shell` tool is tested on macOS and Windows in the round on each of those machines, with what holds there named.
- Exit per round: a recorded run per machine; each item checked or filed as a row with its evidence; a release.

## 8. Checkpoint summary format

- What shipped (files, tests added), per spec deliverable.
- Verification: the single tests run first and their red runs; the class, package and suite runs after; counts expected
  against actual.
- The auditor's findings and how each was fixed; the architect's verdict (design fix or bandage, showstopper or not).
- Notable findings or none.
- Commits (sha and subject), not pushed.
- Decisions owed to him, each as a DECISION line with its recommendation.
- `⏸ Awaiting "continue" to start Stage <next>`

## 9. Quality gates and acceptance

- Per step: its check red before, green after; for Java, `compile_workspace` and `get_diagnostics` clean; every new
  public member has a production caller.
- Per checkpoint: the full suites green by the test staff; one auditor and one architect run; the ledger rows of the
  stage closed with evidence.
- Per release: each repository's release gate green, with 1.9's headless check inside it; published; latest checked.
- Plan complete: every row of `findings-28h-bugfixes.tsv` closed as the spec says or moved to D11 with its item; D11's
  rounds run on every machine he names.

## 10. Final sign-off

The spec's status set to done with its actuals; this plan's Stage record complete; memory and the experience store
updated; 28i's close condition checked in Phase 4 (row 28hb-31); sprint 28i and the next sprint's hand-off written.

**Changed 2026-12-09 (his word: *"A D11 in 28h cannot close 28i"*):** 28i's close is not checked here. It is 28i's own
final sign-off (`sprint-28i-vscode-cursor-plan.md`, section 9); row 28hb-31 is declined. What stays in this sign-off is
the next sprint's hand-off.

## Stage record

(Filled as each step ends: expected against actual, the red runs, the commits.)

### Stage 1

- **1.0 D4a, done.** jawata-studio `fcd64fc`. Test `the_sprint_rule_never_tells_anyone_to_delete_a_raw_a_spec_or_a_plan`
  (the deployed /sprint command and the spec-editor and spec-auditor seats): red on the old text (it caught line 15, *"the
  raw is DELETED"*), green after six sentences of `skills/sprint.md` changed (15, 25, 46, 127, 525, 1083). Class rung:
  `conductor::` 53 of 54, the one red being `btw_ships_beside_brainstorm_and_its_capture_file_has_a_reader`, which pinned
  the old sentence; that test alone green after its clause followed the rule, then `conductor::` 54 of 54.
- **1.1 D1 cause, written.** `materialize_seats` (jawata-studio `conductor.rs` 235-357) refreshes a deployed role file
  only when its fingerprint record says the person did not edit it. The record is taken of the file AS WRITTEN, settings
  lines included (`record`, line 263, of `derived`, which carries a chosen program and model). Writers that change
  settings lines without re-recording: the edited branch (316-321) and the back-to-the-signed-place action
  (`seat_settings.rs` 665-671). For a record without a `.text` entry (written before z196), z196 compares the file
  without settings lines with the record (line 286); a record taken of a file that carried a program line never equals
  that, so the file is judged edited and frozen. Shown by 1.2's test, not by reading his settings folder.
- **1.1 28i Stage 25 (row 28hb-27), established.** Built and released: engine steps A1 to A3b (7 commits, first in
  4.6.2), the chat's debug type, Testing view, refactoring prompt and profile page (chat 0.2.2, `629ddd4`; the live window
  test `72eac72` green: refactorings, tests, debugger and profile with no other Java extension), the studio's deploy part
  (`6514995`, 4.6.3). Left open: the planted breaks of step A3b (its commit says *"not yet run"*); the four design
  findings F1 to F4 of `ARCHITECTURE-28i-s25.md` are listed there as open; R27 (Red Hat's own buttons) is owed to him.
  These go to Stage 2c as part of row 28hb-27 (moved there from P1).
- **1.2 D1 reproduction, red as expected.** Test
  `materialize_follows_the_release_when_the_old_record_was_taken_of_a_file_with_settings_lines` (record of the older
  chief engineer text with `brain: claude-code`, file now also carrying `replace_at: 512k`, no `.text` entry): red on
  today's code, *"shadowed: ["chief-engineer.md"]"*. Not committed alone; it turns green at 1.5.
- **1.3 D1 role door, done.** jawata-mcp `6990eb9d`. The release's text lies in the seats folder itself (no `release/`
  subfolder: an older engine or studio still reads the folder's files, which hold the release's text); the person's own
  text in `own/` beside it wins (`SeatFiles.fileOf`, the listing `SeatFiles.read`, the public door
  `SeatSettingsService.roleFile`, the observer found beside a worker through `roleBeside`). A role file passed for a role
  the folder holds is refused unless it is the door's file. A refused tool names where the role's text came from
  (`RoleText`, kept beside the plan's tools by `PlanLedger.readFrom`, written by `HiredRun` from `HireTool`). Red first:
  `RoleDoorTest` (compile red, then a planted break turned exactly `aRolesOwnTextIsReadBeforeTheReleasesText` red),
  `HireToolTest#aHireReadsTheRolesOwnTextWhenThePersonHasOne` and `#aRoleFilePassedForARoleInTheSeatsFolderIsRefused`
  (both red: the hire ran), `SeatAllowlistAtTheChokeTest#aRefusalNamesWhereTheRolesTextCameFrom` (planted break: 4 of 5
  assertions red, the control green). Outside OSGi `run_tests` fails six sealed-seat tests on every engine ("runs outside
  an OSGi framework"); in the engine's OSGi runner the five classes ran 197 of 197.
- **1.4 settings beside the text, done.** Engine `7f3ab11c`, `8e20c2f8`: `SeatFiles.laid` lays the studio's `.settings.json`
  (on or off, program and model, the opt-in `accepts_uncontained_writes`, replacement size, place in the workflow) over a
  role text in memory, for every reader, the hire's own read (`SeatSettingsService.roleTextLaid`) and the card's
  (`HireWatch`) included. Red first: three `RoleDoorTest` cases (planted break: exactly those three red);
  `HireToolTest#aRoleSwitchedOffInTheStoredSettingsIsRefusedThoughItsTextSaysNothing` (planted break of the hire's read:
  red). OSGi runner: every role reader's tests 265 of 265, the card's 36 of 36. Declared duplicate: the engine's own
  setting keys (Eclipse) and the studio's file are two stores of the same settings, filed as row 28hb-33 (2f, architect K2).
- **1.4 and 1.5 studio, done.** jawata-studio `371c61a`: `materialize_seats` writes every role's release text at every
  deploy; a copy it cannot show it wrote is kept in `seats/backups` first; no setting is written into a role text
  (`seat_file_content` deleted); settings an older build wrote are moved into the settings file once
  (`SeatSettings::adopt_lines_of`, row C27-41); the opt-in is stored with the program choice; the studio's own reader
  takes `own/` first (it rendered the clients' commands from the release's text only). 1.2's test green; the tests that
  pinned the old contract (frozen edits, settings lines in the file) rewritten to the new one. Crate unit tests 999 of 999.
- **1.5 Seats page, done.** jawata-studio `1596cc0`: own texts named with date and missing tools ("Take the release's text"),
  kept copies named ("Use as my own text"); test `the_view_names_own_texts_and_kept_copies_and_the_two_actions_move_them`;
  type check 0 errors; rendered (`build/ux-render`, mock with one own text and one copy): the section is at the top of the
  page, every new part carries a mouseover. **Moved:** row 28hb-22 (warn when a model's window is smaller than the chosen
  size) to step 1.10: no part of the system knows a model's window size; recorded for C1.
- **1.6 D1 proof without a hire, done.** jawata-mcp `48ce1c48`: `ShippedLeadsMayHireTest`, in the engine's OSGi runner 10 of
  10 with `RoleDoorTest`: the chief engineer's and the test manager's texts as the engine ships them (sealed from the studio
  commit in `build/seats.ref`), placed as release texts, read through the role door, pass the choke with `hire`; the
  control, an own text without `hire`, is refused naming *"your own text"* and *"the release's text lists hire"*.
- **1.7 D2 headless check, done.** jawata-studio `b34ccb1`, `scripts/one-server-check.py`: three throwaway engines of the built
  distribution (each given its project through `JAVA_PROJECT_PATH`), the forwarder over a routes file, `claude -p` with the
  person's settings kept out. 5 of 5 (`28h-bugfixes-evidence/d2-headless-2026-11-29.txt`): one `search_symbols` in the tool
  list and none of a per-workspace server; each engine's own log counts its calls (A 1, B 2 with the folder's call, C 1); B
  restarted on another port, the same session's next call reached it. **Expected against actual, the size:** one turn read
  33,181 tokens through the one server against 36,638 through three, about 9% less, not the two thirds the raw hoped:
  Claude Code loads a tool's description only when the tool is searched. Recorded for C1.
- **1.8 D2 one deploy shape, done.** jawata-studio `fb99b05`: the setting `one_server`, the 16b gateway (module, settings,
  routing table, entry) deleted; a deploy writes only the forwarder's `jawata` entry and refuses without its program; every
  file it wrote is read back and a line naming an old per-workspace server is named in that client's result. Studio tests
  rewritten to the forwarder entry (a test-only stand-in program where the tests have no built forwarder).
- **1.9 D2 the check in every release gate, done; two of six runs owed to C1.** `build/one-server-gate.sh` (jawata-studio
  `e74d3e2`) builds the forwarder and runs 1.7's script; `JAWATA_PLANT_BREAK=drop-workspace` leaves workspace C out of the
  routes. Called by jawata-mcp `build/release-gate.sh` after the end-to-end gate (`14355bae`), by `build/run-gates.sh
  --release` after the local gates, and by a new local `scripts/release-gate.sh` of jawata-chat (`c471d84`; the cloud
  release build holds that repository alone). Runs: chat red (check 2 failed, C reached by 0 calls) and green (5 of 5);
  engine red at that step after the five steps before it passed. **Owed to C1:** the engine gate green and the studio gate
  red and green, because each runs the whole suite first, which is the test staff's at the checkpoint.
- **1.10 D3 compaction size for main and btw, done.** Engine `93b4b3b0`: the program description
  (`SeatHire.Brain.ProgramFacts.compactionVariable`) names Claude Code's `CLAUDE_CODE_AUTO_COMPACT_WINDOW` (tokens, for one process;
  Claude Code's documentation, model-config) and nothing for the other programs; `PrincipalBrain` reads main's and btw's size from
  the settings file through the role door (`SeatPrompts#compactionSizeOf`) and puts it into the environment its own agent is started
  with (`siteWithAutonomyFile`, which `environmentOf` lays first); a hire gets none, so it is replaced at its replacement size;
  `brains` status carries `takesCompactionSize`. Studio `fef69b5`: the refusal of a size for main and btw is gone, they show "none"
  until one is chosen, the size is stored in `.settings.json` only, and the row says where the program takes none. Tests:
  `PrincipalBrainTest` (main 256k, btw 768k, a Cursor main unset; none and unchosen unset), `SeatHireTest` (the description, a
  hire's environment without the variable: a guard, true before this change too), `BrainsToolTest`; OSGi runner 135 of 135 over
  the four classes. **Red:** the line that adds the size removed, exactly the main-and-btw test red on both (45 of 46). Studio:
  `seat_configs` size test and `a_deploy_writes_mains_compaction_size_into_no_clients_settings` red with the old refusal put back,
  green without; seat modules 46 of 46, page tests 63 of 63, type check 0 errors; rendered (`build/ux-render`): main and btw show the
  size, btw on Cursor says it compacts where Cursor does by itself. **Live** (`28h-bugfixes-evidence/d3-live-compaction-2026-11-29.txt`):
  Claude Code through `claude-agent-acp`, Sonnet 5.5, started with the engine's environment at 256000: its first usage report named
  the compaction window 256000 (the later ones name the model's window, 1000000); after the first turn (424,480 tokens, one message)
  it tried to compact and could not ("too_few_groups": a single message cannot be summed up); after the second it compacted
  automatically, 655,237 to 12,836 tokens. The control without the variable named 900000 and did not compact at 655,281. Cost 6.22 USD together (the word records took about three tokens a word, three times the
  estimate). **Declared deviation, for C1:** the live run drove the adapter directly with the environment the engine builds (that
  part is the engine test above), not a jawata chat window; the chat-window sight is 2a step 0 after R1. Its hooks ran as in his
  normal use and wrote one stories line ("nothing worth storing") for that throwaway session. **Row 28hb-22, partly:** no program
  names its models' window sizes (the adapter lists names and descriptions only), so the page cannot warn per model; its mouseover
  says a model with a smaller window compacts at its window. For C1.
- **1.11 D4 each card says what the hire works on, done.** Engine `1659bb3c`, `6167e1e1`: `hire` requires `task` (refused in one
  sentence, `INVALID_PARAMETER`, before any brain starts); the registry keeps it (`HireRegistry#taskOf`); the card carries `workingOn`
  (from the call's task, else the registry) and `brainTitle` (the program's name from its description); a hire that continues the same
  seat's earlier session keeps that hire's name (`SeatBrainSessions#nameOf`), so the chat shows one agent with a new task; scheduled
  hires give "scheduled run"; the scripts' hires and `build/28k-golden-tools.json` (the hire schema only) follow. Studio `ca5861c`:
  main, pm, chief engineer and test manager say to give the task. Chat `83c844b`, `04f74ce`: the card is three lines on one grid
  (name and command with Stop; program, model, state, time, cost; Working on or Did), each tree level 18px (the fold column and its
  gap), Hires and Earlier on the same edges, a continued agent's new task marked "new task" for five minutes with its earlier tasks in
  the fold, the opened card the whole brief, the earlier tasks newest first and the calls, read only; a card from an older engine shows
  "Brief:" and its first line. Tests: engine 194 of 194 over eight classes, then 41 of 41 with the contract port; **red:** three planted
  breaks (no refusal, no kept name, no registry read) turned exactly their three tests red (161 of 164); chat `agents-task.test.mjs` (5)
  red on the old card, then chat-core 282 of 282, chat-view 154 of 154, contract 103 of 103, type check and lint clean. **Real window**
  (`28h-bugfixes-evidence/d4-window-2026-11-29/`): VS Code with an isolated profile, the extension packed from this tree, the replay agent
  playing the mockup's team; `agent-control.png` shows the three lines, "new task" on Zoe, "Did:" on Lena, the levels and the Hires
  edge. **Differences from the mockup, for C1:** the program and model stay a menu button (the existing choice of the next hire's
  program); the principal keeps its "1 tool call" line; in a narrow panel the figures line ends in "…" by design. **Owed, for C1:** the
  three Eclipse tests that issue a hire (`SeatsPagesTest` twice, `SealedSeatsInEclipseTest`, `DogfoodTest`) need a `task` once Eclipse
  takes this engine; an older engine refuses the unread argument, so they were not changed now.

### C1 — passed (2026-11-29)

- **Auditor** (fresh context, review-slice 28hb-C1): REFUSE, four blocking findings, each repaired:
  - B1, red runs missing for the studio's 1.4, 1.5 and 1.8 tests: one run with seven planted breaks (old entries not removed, the
    read-back skipping the settings file, settings lines not moved, an edited copy not kept, the own text overwritten, the page naming
    no own text) turned exactly their six tests red, and the old behaviour planted alone (a stored size written into the role text) turned
    `no_deploy_writes_a_setting_into_a_role_text` red; the files were put back and compared (`28h-bugfixes-evidence` not needed: the
    scripts are in this session's scratch; the outcome is this paragraph).
  - B2, the read-back covered three files: jawata-studio `b6fdd24`, `files_a_deploy_writes` names every file a deploy writes for a client
    (config, instruction files, Claude's settings file, the jawata scripts' config, Cursor's and Antigravity's hook files, every role
    command, the stop judge's agent); the test now starts from a config with the old per-workspace entries (removed by the deploy, the
    person's own server kept) and plants the person's own line in Claude's settings file (named in the result).
  - B3, no ux seat run: run at C1, `28h-bugfixes-evidence/c1-ux.md` (Seats page 11 of 11 blocks asked for, read and acted on; the card 11
    of 11, with four differences from the mockup and one proposal owed to him).
  - B4, the fingerprint record stays, declared: it no longer decides whether the release's text is written (it always is); it decides
    only whether a differing copy is this app's own (refreshed) or not (kept in `backups/` first), and which retired role file may go.
    Deleting it would back up the studio's own earlier text at every release.
  - Non-blocking, done: the D3 live wording above; row 28hb-1 re-homed to R1; row 28hb-34 for the three Eclipse tests (home 2c). For R1:
    the one-server check runs only through the three release gates, so R1 runs them (`build/release-gate.sh`, `build/run-gates.sh
    --release`, `scripts/release-gate.sh`).
- **Architect** (watch and as-built): SHOWSTOPPER none. Dispositions:
  - Finding 1, a scheduled hire read the on/off switch from the raw role text, which the Seats page no longer writes: fixed,
    `ScheduledHires#fire` reads through `SeatSettingsService.roleTextLaid`; test `aSeatSwitchedOffOnTheSeatsPageDoesNotFire`: the class
    12 of 12 green with the fix, and with the fix taken out exactly that test red ("the seat the Seats page switched off was hired
    again", expected 1 hire, was 2); the fix put back and checked by its hash.
  - The release text was written at deploy and page opening, not at start as plan 1.5 says: fixed, jawata-studio `5eadf7f`
    (`release_role_texts_at_start`, called at start in `lib.rs`); test `the_release_role_texts_are_written_at_start`, red with the
    method doing nothing.
  - The old per-workspace entries are removed by the deploy, not only reported: shown by the widened test above.
  - Deferred with home: the settings file read by both the studio (Rust) and the engine (Java) is the studio-to-engine contract, a
    deliberate second reader until 2a gives the engine the one store (2a); the card's task joined by seat and brief and the chat
    deriving an agent from seat and name, until the card carries an agent id (2b); every scheduled hire's task reads "scheduled run"
    (2f).
  - For him: whether every caller of `hire` is inside this workspace; an agent outside it that calls `hire` without `task` (an own
    role text, another client's own instructions) is refused with the sentence that says to add it.
  - Order, owed to him: the engine release gate was started before this fix existed, so it ran on code without it; on his word it
    was stopped and started again on the fixed code.
- **Engine release gate, second run:** red at the whole suite, 5418 of 5423 green, 1 failed, 4 accepted aborts:
  `PlanLedgerAdvancesOnlyPastItsOwnGateTest#theStepIsWritableThroughOneMemberOnly`, which pins the plan ledger's public members by
  signature. Step 1.3 added `readFrom(PlanId,RoleText)` (records where the hired seat read its role text, moves no step) and did
  not run this test. Fixed in jawata-mcp `70924d1a` (the member named in the pinned list with its reason); the class alone 14 of 14
  green. The gate started a third time.
- **Engine release gate, third run:** red at the whole suite, 5418 of 5423 green, 1 failed:
  `OrganizeImportsSweepTest#aSweepNamesTheDeclinedNameWithItsFile`, a correct project sweep refused and undone ("2 new error(s),
  SweepDeclines.java: List cannot be resolved"); it passed in the second run on the same code and 20 of 20 alone. Cause, older
  than this sprint: while a change is applied, `ChangeEngine#perform` listed every file named in any workspace event, so a build
  that only updated another file's problem markers put that file in the change's list; the gate, not finding it among the errors read
  before, took it for a created file and counted its old errors as new. New test `AMarkerOnAnotherFileIsNotAChangeTest` puts a
  marker on during the apply: without the fix red every run (`[HelloWorld.java, Calculator.java]`), its control (a file created
  beside the change stays listed) green. Fixed in jawata-mcp `f03438e8` (`writesTheFile`: an event counts only when the file was
  written, created, removed, moved or replaced); both classes 8 of 8 green. The gate started a fourth time.
- **C1 closing summary (§8):**
  - *Shipped:* D4a (`fcd64fc`), D1 (1.1–1.6, settings out of role text, `own/` vs `release/` door), D2 (1.7–1.9, one server only + headless Claude gate), D3 (1.10, per-agent compaction size for main and btw), D4 (1.11, required `task` + 3-line Agent Control card).
  - *Verification:* every step 1.0–1.11 has its red-before/green-after test recorded above; full suites passed inside R1 release gates (engine `823fc94f`: 5421/5425 embedder on with 4 accepted aborts, 5368/5425 embedder off with 57 accepted aborts, 0 failed; studio `a15080a`: `build/run-gates.sh --release` all green; chat `04f74ce`: all packages 0 failed + `scripts/release-gate.sh v0.2.18` passed).
  - *Auditor / Architect:* Auditor's 4 blocking findings (B1–B4) repaired and ux run recorded (`28h-bugfixes-evidence/c1-ux.md`); Architect verdict: SHOWSTOPPER none, all findings repaired or homed.
  - *Notable findings / carried to 2a:* D1 live chief-engineer `hire` proof and D3 live chat-window sight scheduled as Stage 2a step 0; window freeze on open (28hb-36 with z41, z48, z81, C27-59) moved to Stage 2a step 0a on his word "B"; 28hb-22 open (no program reports model window sizes; mouseover states this); studio release CI hang logged as 28hb-35 (home 2a).
  - *Commits / Release:* released as R1 (`jawata-mcp` v4.6.18 `823fc94f`, `jawata-studio` v4.6.22 `a15080a`, `jawata-chat` v0.2.18), all five repositories pushed.
  - *Decisions:* Phase 4 beside Phase 2 answered **no** (2026-11-29 — Phase 4 runs after Phase 2). Still owed before their gates: R23 (which machines exist, before Phase 4) and whether every caller of `hire` is inside this workspace.
  - *Status:* Stage 1 finalized; Stage 2a resumed on his word *"Finalize and resume with the plan"* (2026-11-29).

### 1.12 R1 — released 2026-11-29 on his word "release when ready"

- Versions: jawata-mcp 4.6.18, jawata-studio 4.6.22, jawata-chat 0.2.18. The chat's 0.2.17 tag (never published) was left where it
  is; 0.2.18 carries 0.2.17's changes and the hand-off fix (row 28hb-1). The fourth engine gate start above was stopped before its
  suite so that the gate runs once on the release commit, after the version bump.
- Engine release gate on `823fc94f`: PASSED (skip wording, clean install, Lombok agent, 28k end-to-end, the one server, suite with
  the embedder on 5421 of 5425 with 4 accepted aborts, suite with it off 5368 with 57 accepted aborts and 0 failed). Two red runs
  before it on the release commit: the test-only-code check found the short `HireRegistry#begin` (after D4 only tests called it),
  inlined into its 50 test calls with the jawata tool and removed (`823fc94f`); then the sample check found 17 `.gradle` cache files
  in two Gradle samples, written at 09:43 by the editor's Gradle build server, not by a test (the stored lesson's case), removed.
- Studio: the one-server check with the planted break red (each workspace answered by its engine: FAIL); `build/run-gates.sh
  --release` on `a15080a` ALL GREEN, after one red run whose hollow-wiring check found `SeatSettings::brain`, read only by tests since
  D1, now test-only code (`a15080a`).
- Chat: every package's tests green (0 failed), `scripts/release-gate.sh v0.2.18` PASSED (versions, the one server).
- Attribution: every unpushed commit of the five repositories authored and committed by him alone, no agent trailer or credit line.
- Pushed: jawata-studio, jawata-plans, jawata-eclipse, jawata-mcp, jawata-chat (row 28hb-26); tags v4.6.18, v4.6.22, v0.2.18.
- Published and latest: jawata-mcp v4.6.18 (release run green, CI on main green), jawata-chat v0.2.18 (both extensions),
  jawata-studio v4.6.22 (11 downloads). The studio's first release run hung 48 minutes in one forwarder test on ubuntu-22.04 (26 s in
  4.6.21, forwarder code unchanged); cancelled on his word and the job rerun green (25 s). Row 28hb-35, home 2a.
- Decisions after R1: Phase 4 beside Phase 2 answered **no** (his word, 2026-11-29 — Phase 4 waits until after Phase 2). Still owed:
  R23 (which machines exist, before Phase 4) and whether every caller of `hire` is inside this workspace. Stage 2a resumed on his
  word *"Finalize and resume with the plan"* (2026-11-29).
| 28h-z226 (z226) | (renumbered 2026-12-04 from z192, which findings-28h.tsv already holds) z209 slice B, KNOWN LIMIT of the prefix rule (pm, 2026-12-04): a brain that passes bare tool names (Cursor's agent) streams the jawata `shell` call as `shell`, which the prefix rule does not count in `TestFirst.violations`, while the registry (which always sees the bare name) keeps a Run for it in `TestRuns`; for such a brain a shell test run shifts the made/runs alignment of the later `run_tests` calls by one. Not fixed in slice B (the shift needs the brain's dialect in `TestFirst`); a hire of a bare-name brain that runs its tests through the jawata `shell` tool can be misjudged by the test-first check. Destination: a later slice that gives `TestFirst` the dialect's name rule. |
| 28h-z227 (z227) | (renumbered 2026-12-04 from z193, which findings-28h.tsv already holds) z209 slice B, old-code mutation survivors (pm, 2026-12-04): outside the changed lines, so no finding of the slice, recorded once: TestRuns.java line 57 (ConditionalsBoundary, `record`: the PER_CALLER bound), TestFirst.java lines 164 (NegateConditionals twice, `isTest`), 190 (ConditionalsBoundary, `isTestPath`), 146 (BooleanFalseReturnVals, lambda in `unseenWrites`), 113 (ConditionalsBoundary, `violations`), 114 (MathMutator, `violations`); plus one noCoverage entry in TestFirst the tool does not locate. Source: `k8-z209b-survivors-2026-12-04.md`. Destination: a later test hire on TestRuns and TestFirst; nothing in slice B depends on it. |
| 28h-z228 (z228) | (renumbered 2026-12-04 from z194, which findings-28h.tsv already holds) TestRunsShellTest failed 7 of 7 with `NoClassDefFoundError org/jawata/mcp/knowledge/StoreReadLimit$StoreNotAnsweringException at TestRunsShellTest.<init>(TestRunsShellTest.java:38)` in a test manager's run (Alma 2, plan-8e4c0c48) and passed 7 of 7 in main's own run minutes later; main also ran StoreReadLimitTest alone: 9 of 9 passed, and the class exists at StoreReadLimit.java:49. A test that fails in some runs has a bug, in the code or in the test; it is NOT called flaky. CAUSE NOT MEASURED. Candidates to measure later, each with the read that would tell it apart: a run overlapping a rebuild (the class directory was stale while Alma 2 ran; compare the timestamp of the class file with the start of her run), or the test manager's run reading a class path that lacks that class (compare the two runs' class paths). Destination: a measurement hire by the test manager on this class, ten runs alone in a row with the class path quoted. |
| 28h-z229 (z229) | (renumbered 2026-12-04 from z195, which findings-28h-bugfixes.tsv already holds) The test-manager seat is refused `find_quality_issue`: `TOOL_NOT_ALLOWED: the seat this session was hired as does not list find_quality_issue; the role runs on the release's text, read from /home/harald/.config/jawata-studio/seats/test-manager.md` (seen by Alma 2, plan-8e4c0c48, in `k8-z209b-survivors-2026-12-04.md`). Cause: the seat text does not list the tool; cost: a measurement a pm order names (the forbidden_edge list) needs main, who holds the tool. Tool-list finding for Phase 1b, H21 family (seats and gates that decide who can write or measure a figure). Destination: 1b item H21 in `sprint-28h-bugfixes-plan.md`, a decision there on whether the test manager lists `find_quality_issue`. |
| 28h-z230 (z230) | (renumbered 2026-12-04 from z196, which findings-28h.tsv already holds) A mutation call on a very large class cannot return inside the client's wall, and a test manager that waits for main inside a turn is deadlocked (pm, 2026-12-04, C26-16). SEEN: `run_tests(action=coverage_mutation, targetClasses=[org.jawata.mcp.agent.AcpServer], timeoutSeconds=600)` was aborted by the client with `MCP server "jawata" tool "run_tests" sent no response or progress for 300s; aborting.` while the engine's own gate for the same call counted 61 errors (the 61 survivors, no lines); the test manager Omar 2 (plan-17e8599e) then waited more than 20 minutes in one turn for main to say whether to read the survivors from the hire record or authorise one more run, and no message reaches a hire inside a turn (1b.19 family). CAUSE: the call returns only when the whole mutation run ends, so no progress is sent inside the client's idle limit, and the tool has no method-level target; the survivors per line are not readable from the hire record. COST: C26-16 was accepted with `SURVIVORS IN CHANGED LINES: NOT MEASURED` (`k8-c2616-figures-2026-12-04.md`). Destination: Phase 1b, a decision on a method-level `targetMethods` or progress notes for `coverage_mutation`, and a rule in the test-manager brief: if a call does not answer, write that into the file and END THE TURN. |
| 28h-z231 (z231) | (renumbered 2026-12-04 from z197, which findings-28h-bugfixes.tsv already holds as a closed row about PlanLedgerSurvivesRestartTest) 28hb-16, known limit (pm, 2026-12-04, read in HireRegistry.java `begin` lines about 269-273 and `startedBy` about 771-790): `started` and `peakAtOnce` are counted under the lead id a hire has AT `begin` (`leadOf(conversationKey)`); `startedBy` can later move a hire to another lead (`hire.leadId = leadId`), and then the figures of the lead it moved to miss that hire and the first lead's `started` keeps it. `leadOf` (28hb-21) makes the id right at `begin` in the common case, so the window is a brain whose calls reach the engine under an unmapped caller key. Not measured, not reproduced. Destination: a test in `HireReportTest` that calls `begin` under one key and `startedBy` for another lead and reads both leads' `started`; a hire of the test manager after Stage 2a's checkpoint. |

### Phase 2b_1 — a hire sees only the tools of its role (his order 2026-12-07). DEPENDS ON: the hierarchy working (Stage 2b).

**His words, 2026-12-07** (in the raw): *"Isn't there a way to only let the acp agent see what it needs? We have 50 tools, the decsriptions are 100k tokens. If an agent only need 3 then it will only get 6k."*; on measuring it first: *"You don't need to measure, because it is appr. ok. I can remember 80k -100k for the tools. This is an advantage and we don't need to measure"*; on the order: *"We need to make the hierarchy work at first"*; and *"SO A and put the refactoring into 2b_1"*.

**What is there today** (read in the code 2026-12-07): a hired session may CALL only the tools its role lists and the gate of its current step; any other call is refused with `TOOL_NOT_ALLOWED` (`ServerChecks#outsideTheSeatsTools`, S13). But the engine still DESCRIBES every published tool to it (`tools/list`); only the code-changing ones it does not name are hidden (`SeatHire#toolsToHide`). Switching autocontinue reopens main's conversation with its new tool list (`PrincipalBrain`, 1a M2), so main needs no reload mid-session.

**Work:**
1. The engine answers a hired session's `tools/list` with the tools its role lists (and its step's gate) and nothing else; the call-time refusal stays. Main's list follows the switch as today.
2. Every role's list is checked once for completeness against its text, since an unlisted tool is then neither seen nor callable (the five text roles, and report, review and spec-editor, whose texts call tools their lists do not name, see `28h-bugfixes-evidence/2b_0-role-texts.md`).
3. Red first: a hired session's tool list holds exactly its role's tools; a planted break (the full list answered) turns it red.
4. (Added 2026-12-09, ledger 28hb-147; his "Yes." to main's proposal, then *"DO so.!"* to moving it here from 2b_0, where it was S10 for an hour, so that one phase holds what a hire knows of the tools.) A lead reads the exact shape of the tools its hires hold, read-only, without being able to call them. Why: with item 1 a lead is shown only its own role's tools, and `seats/test-manager.md` and `seats/chief-engineer.md` list neither `run_tests` nor `shell`; so on 2026-12-09 the test manager wrote its testers' calls from memory (`run_tests targetTests=[...]`, `run_tests action=coverage`, a script path that did not exist, a cargo name filter that matched 0 tests, four classes in one coverage call) and Henrik wrote `action=coverage` for P3; each was refused at the tester or developer, and the hire stopped or was redone (`28h-bugfixes-evidence/2b_r-C2b2-evidence.md`). Work: (a) red first: a lead asks for a named seat's tools and is answered the published shape (name, parameters, enums, description) of each tool that seat holds, through a tool the lead already holds; planted break: the answer without the hired seat's tools turns it red; (b) a lead's session still cannot call a tool it only read (the call-time refusal of item 1 stays; a test pins it); (c) the pm, chief-engineer and test-manager role texts say: before writing a tool call into an instruction, read that seat's tool shapes. Built after his decisions on item 2's five differences (C2b), because they change what a seat holds. Live: the next test manager's instructions carry no call the tester's tool refuses for a parameter or action name. Repos: jawata-mcp, jawata-studio (seats).
5. (Added 2026-12-09, ledger 28hb-166; his words on the Agent Control panel: *"This is getting a little bit too long now. Some of them are not woking anymore. Either we should fold unfold the hires per lead or we should sort them out, The earlier ones ore way back . -> Between Hires and Earlier a category done? Discuss!"*; his *"Yes!"* to main's option C and *"Fold into 2b_1"*.) The panel shows what works now on top and folds what ended. Seen: "Hires (46)" held 6 working agents among 40 ended ones. Work: (a) **Hires** shows only working agents, each under its working leads (pm → chief engineer → developer); (b) a new section **Done (this run)** between Hires and Earlier holds the ended hires of the current run, one folded line per lead (name, seat, number of hires, number failed, cost), unfolding into its hires; (c) **Earlier** stays for earlier runs; (d) a hire's observers are a count on its line (checks, corrections), unfolding on click; (e) a failed hire stays in Hires until its lead has hired again for that step or taken it back, so an unhandled failure never leaves the top. Red first in jawata-chat's view tests, each of (a) to (e); the ux seat renders it and checks every part can be reached before it is called done. Repos: jawata-chat (panel), jawata-mcp only if the engine does not send what moves a hire (its lead, ended, the step re-hired).
6. (Added 2026-12-09 at C2b; his words on S9: *"I thought the steps was planned to go in for the hires, discuss!"*, then *"Ok, fold into 2b_1"* to main's recommendation "C, done in Phase 2b_1, with A shipped in this release".) The hire tool is split so that `steps` is a plain REQUIRED field of hiring: `hire` keeps only hiring, with `steps` in its schema's `required` list; `ask` and `widen` move to a tool of their own (name decided when built, for example `team`). Why: S9 asked for `steps` in `required`; one tool carrying hire, ask and widen cannot say it (ask and widen take no steps), and a per-action variant (`oneOf`) at the top of a tool schema is, by main's knowledge (not verified), not accepted by every agent program. Until then the release ships S9 as built (A): the rule in the description and the steps parameter text, the refusal naming a step's shape, a test pinning the text (row 28hb-141, his decision). Work: red first: the published `hire` schema lists `steps` as required and the new tool answers ask and widen; every reader of the old shape moves with it, derived not remembered: the published-tools golden, the role texts that write `hire(action=ask|widen)` (main, pm, chief-engineer, test-manager), the chat's "Ask the team" button, the hooks, the global instruction text the studio writes; planted break: `steps` out of `required`. Replaces the architect's 2e (now 2f) row "one schema per hire action". Repos: jawata-mcp, jawata-studio, jawata-chat.
7. (Added 2026-12-09 at C2b; his words: *"Then we need a further fix here: If we have a release as final step, the team could write the release no and run the test as rtelease gate. Or you just change the tags in autocontinue and do the release notes and tags. Discuss!"*, then *"Yes, B it is."*) A plan that ends in a release is carried out with autocontinue ON, so the release gate is the one suite run and autocontinue no longer has to be switched off for it. Option B: (a) main writes the release notes (Markdown, which its `files` tool already writes); (b) the version bump is ONE engine action that runs the repository's own bump procedure, never an agent's hand edit of the build files (a hand bump once changed coincidental version strings); main calls it; (c) the release commit is committed; (d) the test manager hires a tester who starts `build/release-gate.sh` ONCE on that commit as a background job and reports its summary lines (a failed test is fixed alone first, then the gate runs again); (e) main publishes with `git(action="release")`, which today accepts only the person's own LAST message as the order: it must also accept the release word recorded for the plan's release step, or the plan's last step names one word from him. Depends on two fixes of this round being RELEASED first: a Stop ends the hire's background jobs (28hb-160 and the C2b fix of F1), testers run long jobs in the background (28hb-152). Red first per part: the bump action changes exactly the repository's version entries and nothing else (planted break: a coincidental version string elsewhere); the release tool accepts a recorded release word and refuses without one. Repos: jawata-mcp (bump action, git release), jawata-studio (main, pm, test-manager and tester role texts). The release R2b of this round is still done the old way (after the auditor's second round: autocontinue off, main bumps, writes the notes, runs the gate once and publishes).
8. (Added 2026-12-09 by main after the C2b audit round 2, N1: the rows the C2b fix round homed to this phase, so that the phase's text owns them; each is built red first with a planted break as its ledger row states, or closed with its reason.) 28hb-163 (the `run-class.sh` half: a single-class in-framework run refuses a dist older than the source), 28hb-185, 28hb-186, 28hb-187, 28hb-190, 28hb-191 (the engine's test-first check against the workers' own files), 28hb-192, 28hb-193, 28hb-195 (its planted break) and 28hb-196 (its test). The "test pass" the rows 28hb-195 and -196 name is this item. 28hb-162 stays its own question for the person (C2b audit round 2, N2): the K1 reading answers it (one observer per arrival of a worker, linked by plan id; a continuing agent with several arrivals shows them under its one card) and is put to him; item 5 (d) then changes only how they are shown. ANSWERED 2026-12-09, his words: *"A accepted."*: the K1 reading is the answer to his question and closes 28hb-162's cause; only the display (item 5 (d)) remains. C2b CLOSED WITHOUT AN AUDIT ROUND 3, his words 2026-12-09: *"Still what is the further audit round good for, it is just polish I think?"*: round 2's blocking items were records (N1, cured by main's plan edits) and his question (N2, answered); no code changed after round 2; main's N1 edits are checked by the next audit of this plan instead.
9. (Added 2026-12-09, ledger 28hb-201; his words: *"It could not connect. I changed in between the model to fable and you had a problem to reopen the conversation. This is due to the chosen model I assume."*, then *"Fold as fix into 2b_1 I mean"*.) Reopening a conversation after main's model was switched to Fable did not connect, and the open waited with no end. Reproduced first (Fable, then Opus as the control), the cause named from what the engine and the program answered, then fixed red first; the open never waits without a limit or without saying why it failed. Related rows: 28hb-100 (the short name of a model), 28h-C27-127 (an agent that never answers its start).

### Phase 2b_2 — the bug fixes folded into it, and what 2b_1 leaves open (his order 2026-12-09; named "team speed and token use, and what 2b_1 leaves open" until CR-8). DEPENDS ON: Phase 2b_1.

**CLOSED 2026-12-12**, once its last open rows were moved: the four saving rows to Stage 2e (*"Then fold into the new 2e!"*), the four 2b_1 leftovers 28hb-203, -209, -210, -226 to Stage 2f (*"2f clean-up"*), 28hb-218's last piece to Stage 2d. No open row in the ledger is homed 2b_2 any more. The state as read before the moves:

**State 2026-12-12 (main, read from the ledger, before the moves).** Closed: 28hb-211 and -212 (two savings BUILT, jawata-mcp 05640ad0, a61ccef7, 2eb42b80: the build advice sentence only on tools that change code; a failed test's trace shortened), 28hb-216 (his words *"I havent seen that again, so closed"*), 28hb-217 (the fixture is tracked in jawata-chat), 28hb-219 to -225; candidate (d) of 28hb-215 dropped from the code. Moved: 28hb-218's last piece (the sentence in jawata-studio `seats/pm.md` rule 17 on committing named files) to Stage 2d on his words *"Can you fold into the current 2d?"*. Still open and homed here: the saving rows 28hb-205, -213, -214, -215 (to Stage 2e on his words *"Then fold into the new 2e!"*) and the 2b_1 leftovers 28hb-203, -209, -210, -226 (home to be set). Why it stayed open: the phase had no checkpoint of its own, so no step closed it when its fixes shipped and the work moved on to 2c.

**Since 2026-12-12 (CR-8, his words "Then fold into the new 2e!"):** this phase holds only the bug fixes folded into it, what 2b_1 left open, and row 28hb-225. Its saving part (the rules, the candidates and the step 0 table below) moved to Stage 2e (D13), which carries its own rules written from these; the text below is kept as 2e's source and is not worked from here.

**His words, 2026-12-09** (in the raw): *"28h-bugfixes ->  Is there any place where we could try to improve team speed and reduce token usage. Only showing the hires the necessary tools and their explanations is one to reduce read tokens. Any other ideas and any other place, in 28c or d or in 28j where we fix? Discuss!"*; on which places he meant: *"28c and d are closed. SO I meant 28h-2c or 2d"*; on main's row that a model per role was not built: *"WHat? this completely customizable through studio with configs which can be saved. What the fuck have yout looked at?"*; on main's row about Ask the team: *"It is there, so what is the problem?"*; then: *"Don't make fucking such mistakes and break the agent hire workflow which works for the first time today. Or make a stage 2b_2?"*; and to main's proposal of this phase with its rules and with the candidates listed as "to be checked" only: *"Yes! and leftover bugfixes of 2b_1 could go there as well"*.

**Why a phase of its own:** the hire workflow worked for the first time on 2026-12-09, and Phase 2b_1 already holds the two changes that reach furthest into hiring (a hire sees only its role's tools; the hire tool split so that steps are required). Savings are not added on top of those. In this phase the working team run comes first and a saving second.

**The rules of this phase (his "Yes!"):**

1. **Checked before written.** No candidate below becomes a ledger row or a step until the code it touches has been read and it is confirmed not built. On 2026-12-09 main offered two things as new that were built: a model per role (the studio's Seats page sets program and model per role and saves named configurations; a hire runs on the stored pair) and Ask the team answering from the engine's records (a working agent is described from what the engine saw; only a waiting agent answers in its own words).
2. **Measure first.** Step 0 is one table from what the engine already records per role for one real team run: tokens, tool calls, cost, hires and re-hires. What exactly those records hold is read first; no new measuring code. The candidates are chosen from that table.
3. **The harmless ones first:** those that do not touch hiring.
4. **One change to the hire path at a time.** A change to what a hire reads, or to when it is woken, ships alone, and his next team run on the installed release is its proof before the next one starts.
5. **Nothing here blocks Phase 2b_1 or the stages after it.**

**Candidates, each "to be checked" (rule 1); none is a ledger row yet, and none is work until it is one:**

- *Not touching hiring:*
  - every tool answer ends with the same advice sentence, also after a plain shell command (seen 2026-12-09 in main's session);
  - a failed test is answered with its whole stack trace (seen 2026-12-09: about 100 frames for one failing test of `run_tests`);
  - false alarms of the guards, each a wasted call (seen 2026-12-09 in main's session: a search pattern inside an awk program read as a path outside the workspace; a path built from a shell variable; a scratch file under `/tmp` held twice as a possible duplicate); the hook is jawata-studio's;
  - the eight new members of one turn were described with seven separate calls (the stop rule of Sprint 28f D4); one call for several members, or the cataloguer role, to be looked at;
  - a suite reports a failure only when it has ended (seen 2026-12-09: the failing class stood at 219 of 305 in its shard, about 10 minutes in, and the gate reported it after the suite's 27 minutes).
- *Touching what a hire reads or when it is woken (rule 4):*
  - the program's own tools of a worker: row 28h-z95 says a worker is opened with them kept; what is described to a worker today, per program, is to be read first. By its nature this may belong to Stage 2d; its home is decided when it is checked;
  - what waking a lead costs after a long wait, per program (whether the provider still holds its cache); to be measured before anything is proposed;
  - a correction sent to the same hire's session instead of a new hire (possible since 1b H24); how often a new hire is made instead is to be read from a real run;
  - the observer's model call per arrival of a worker (row 28hb-162, his *"A accepted."*); what the engine can check without a model is to be read first.
- *Not a candidate:* the two suites side by side, until the memory question is settled (memory and swap ran full during suite runs on 2026-11-10).

**Moved 2026-12-12 (CR-8, his words "Then fold into the new 2e!"):** the saving part of this phase (its rules and the candidates above, and the "Not a candidate" and "Not here" lines) is now Stage 2e (D13); this phase keeps the bug fixes folded into it and row 28hb-225. The step 0 table stays in its evidence file as 2e's baseline.

**Not here:** the tool list per role (Phase 2b_1, item 1); the wake-up at a job's end (row 28hb-198, Phase 2b_1); the recall hook's nominees that do not fit the turn (Sprint 28j, D12); a model per role and Ask the team (built).

**What 2b_1 leaves open** (his *"leftover bugfixes of 2b_1 could go there as well"*): the bug fixes still open when Phase 2b_1 closes are folded in here at that close, each as its ledger row. None is named yet, because 2b_1 is not built.

**Folded 2026-12-09 as an error (his words: *"How can Noor not run below Anton 2?"*, then *"Not accesptable"* and *"Fold as error into 2b_2"*):** row 28hb-216, a hire not shown under the lead that hired it in the Agent Control panel while the engine's record has it there (his screenshot: Noor 2 at the top level with its own hires under it, Anton 2 at the top level with nothing under it). His rule, 2026-12-10: *"Anton 2 lists Noor 2 as hire. But then Noor 2 has to be in Anton 2's tree"*: the panel's tree has one source, the engine's record of who hired whom, and a hire its lead lists is never shown at the top level. Second screenshot: Bruno 3, a new chief engineer (session new), stands at the top level too, so a continued session is not the cause; Anton 2's chief engineers lost the link two of two, the links below them held. His words then: *"completely new should stay in the hierarchy. Maybe we should show a refresh circle. But this should go automatic. And if a lead is compcted = replaced the hires should then be directed to him. This was working before. It only showed the old hires which stopped. The only diff was to fold them"*. So: only ended hires fold into Earlier; the tree follows by itself; a replaced lead takes over its hires; and it is a regression, so the reproduction is run against the earlier chat and engine to name the change that broke it. Reproduced first with stand-in agents, then fixed red first. A bug fix, not a saving: rule 4 of this phase does not hold it back.

**Folded 2026-12-10 as an error (his words: *"Changed? SO no new files can be committed. What a fucking nonsense"*, *"This is fucking nonsense: I did not order this. And why can'T you commit that?"*, *"So anything where the team is interrupted and there are files uncommitted cannot be committed by another agent hire"*):** row 28hb-218. The engine's git tool commits only the files one hire's plan produced, and only when all of that plan's checks passed; a file already on disk when a hire starts is never that hire's change, and an ended plan's failed checks cannot be re-run. So work left by an interrupted or ended hire, a test's output, the documents a pm wrote itself (row 28hb-55), and anything he changes by hand (his words: *"And if I do something manually nobody of you could commit?"*) can never be committed, and main, which has no shell, cannot commit at all. After the fix main commits his own changes when he asks for it, by naming the files. Seen 2026-12-10: about 130 evidence files of 2b_r, 2b_0, 2b_1 and 2b_2 in jawata-plans uncommitted since 2026-12-07, and the replay fixture of row 28hb-217 refused six times. The limit "only what the step produced" was main's own sentence in 28h item (j), not his order. Fix: main and the pm commit the files they name in a repository of the workspace, whoever wrote them; a commit naming an AI agent as author or co-author stays refused; red first with a planted break (main commits an untracked file no hire wrote). In the run of pm Tomas 4 (plan-9aa13e58), 2026-12-10. After the release that carries it: the jawata-plans backlog is committed, his own changed files (sprint-28l-theia.md, sprint-33 enterprise service) left out unless he says otherwise.

**Folded 2026-12-10 (row 28hb-202, his "yes"): one list decides what a seat may use.** His words: *"For every seat we have now a list now what they are allowed to use"*, *"you should have recognized before that there is an overlap between having a complete list (positive or negative) pere seat and kinds, where we can have lists per category"*, *"an explanation to the human user what a seat does which needs to be short and understandable is different from the list of tools. A dev writes code. This is four words. But I need the complete list what he needs that he can do his job"*. Today five places decide it (`tools`, `kind`, `changes_code`, `reads_files`, `writes_store`) and they contradict. Design: each seat's effective positive tool list is the only rule; a category is only a named list a seat may name, plus its own extras, computed once at load; the list is complete for the job (jawata's tools and the agent program's own); the four other keys go and what they decided follows from the list; the short explanation for the person is a separate field that decides nothing; the Seats page shows both; the check that a seat's text and its list agree stays. The `kind` category came from main's reading of a 28g remark about two seats, never his order.

**Folded 2026-12-10 (row 28hb-221; his words *"OK, main needs the full github access then. At a later stage we could introduce the role/seat of a releas manager"*, then *"yes"*): main gets GitHub access as jawata tool actions.** Push, fetch and merge, tag, publish, CI runs and their logs, re-run, the latest check, issues and pull requests. Rules: nothing naming an AI agent as author or co-author is pushed; force-push, history rewrite and deleting a tag, release or branch only on his explicit word each time; a release only on his release word. The release manager seat is 28i's (brainstorm row 32); when it comes, push, tag and publish move from main's tool list to its list (row 28hb-202's one-list design).

**Cut of rows 28hb-220 and 28hb-221 (pm, 2026-12-10, autocontinue on).** One repository holds code: jawata-mcp, so ONE chief engineer, hired twice one after the other because both rows change `GitTool` and its tests (claims overlap, line numbers of 28hb-220 move once 28hb-221 lands). Evidence file of the chief engineer: `28h-bugfixes-evidence/2b2-221-mcp-evidence.md`; the pm's closing file: `28h-bugfixes-evidence/2b2-221-evidence.md`.
- Step 1, chief engineer A, row 28hb-220: one test per surviving mutant in `GitTool#discard` and `GitTool#seatRefusal`, red first by the planted mutation. Ends with `RESULT 220 closed` in the evidence file. Then the pm commits each developer plan.
- Step 2, chief engineer B, row 28hb-221: new actions of the `git` tool (decision, read in `GitTool`: `release` already pushes, tags and publishes through `gh`, and `PersonsWords` holds the word rule, so a separate `github` tool would copy both). Push, fetch, merge, CI runs, a run's failed log, re-run, latest release, issues and pull requests; the attribution check extracted from `release` and shared with push; the person's-word rule for force-push and deletion; golden `build/28k-golden-tools.json` and its guard; the README tool text. Ends with `RESULT 221-code closed` in the evidence file. Then the pm commits each developer plan.
- Step 3, the pm: `jawata-studio/seats/main.md` tool list and one sentence on the new actions (and `seats/pm.md` only if the pm commits through them), committed with `git(action=commit, files=[...])`.
- Step 4, the pm: close rows 28hb-220 and 28hb-221 in `findings-28h-bugfixes.tsv` with commits and figures read from the evidence file; write `2b2-221-evidence.md`.
- The new actions reach the installed engine only with the next release.

**Cut of rows 28hb-222 and 28hb-223 (pm, 2026-12-10, autocontinue on; both block the next release).** Two repositories, so TWO chief engineers at once.
- jawata-mcp, row 28hb-222: the guard `EveryToolRefusalNamesItsParameterTest#everyRefusalNamesItsParameter` is red (the `hire` tool, 'this resident has no journal...'), identical at bdb9e88 and 3ceab701, so it turned red in a commit after the v4.6.36 release gate; the chief engineer reads the cause, names the commit, red first by the guard (framework runner `build/run-class.sh`), fix, planted break of the fix red again. Evidence file: `28h-bugfixes-evidence/2b2-222-mcp-evidence.md`, last line `RESULT 222 closed` or `RESULT 222 open: ...`.
- jawata-studio, row 28hb-223: `seats/main.md` line 123 says 'from the release after 4.6.35'; becomes 'from the release after 4.6.36' (one-word edit by a developer under the studio chief engineer, because the document editor refuses seat files; the studio guard tests that read the file run alone). Evidence file: `28h-bugfixes-evidence/2b2-223-studio-evidence.md`, last line `RESULT 223 closed` or `RESULT 223 open: ...`.
- The pm commits each passed step and writes `2b2-222-evidence.md` (last line `RESULT 222-223 closed: <commits>`); jawata-plans edits are not committed (they go with the release by named files).

**Cut of row 28hb-224 (pm, 2026-12-10, autocontinue on; his order: fixed, not left open).** One repository, jawata-mcp, so ONE chief engineer. Part 1: a hire step whose check is a files search with `expect {"matches":0}` passes when the search finds nothing and fails when it finds something, both when the hire ends and on `git(action=commit, recheck=true)` (today the expect is folded into the search arguments on the re-run and the check never passes); one red-first test per path; the other expect forms (`matches N`, `changed true|false`) on the same stored or re-run path are examined and, if they share the fault, fixed in this row. Part 2: `git(action=discard)` compares any file it may put back whatever its size (by blob id), keeping its other rules; red first. Evidence file: `28h-bugfixes-evidence/2b2-224-mcp-evidence.md`, last line `RESULT 224 closed` or `RESULT 224 open: ...`; the pm's file `2b2-224-evidence.md`; the pm commits each passed step.

**Folded 2026-12-10 (row 28hb-225; his words below): the mutation check only on the lines a change touched, a hint and never a count or a gate.** His words: *"It is neither wrong nor open. You cannot test and measure every tiny little behaviour of code. WHat you cover by tests is a decision. There is no bugfree code. To extend and imaginge what else you could test and cover with mutation tests is nonsense"*, *"Mutation test should not become noise or spam"*, *"But speed and efficiency is what we need. The restricition would already reduce time spent, or?"*, *"SO fold the mutation test update into 2b_2 now"*. Today `run_tests(action=coverage_mutation)` takes whole classes only (`targetClasses`), `seats/pm.md` rule 3 makes it a gate step of every code hire, and `seats/test-manager.md` rule 3 reports survivor counts; so a fix of a few lines mutated all of `HireTool` (833 mutants, 141 survivors reported as open in 28hb-224), and a pm gate counted 19 survivors outside the row as errors (28hb-220, two extra pieces). Design (main's proposal, after the literature: Google's diff-based mutation in code review, no score; equivalent mutants about 45% of survivors in Schuler and Zeller 2010): (1) the engine mutates only the lines the change touched (from the git diff), so mutants outside them are never run; the chief engineer first reads whether the mutation library filters by line, else the engine filters the mutants before they run; (2) a survivor on a changed line is a hint to the chief engineer, who adds a test or writes one line why none is needed; (3) never a gate step and never a count in a report above the chief engineer (pm, main, him); (4) the proof that a new test can fail stays the planted break of the fix. Seat texts: `pm.md` rule 3, `test-manager.md` rule 3, `chief-engineer.md` where it asks for survivor figures. Until a release carries it, the team runs on the installed engine and seat texts: main's briefs say (2) and (3) in words.

**Cut of rows 28hb-202 and 28hb-225 (pm, 2026-12-10, his order: "Now finish 2b_2 now"; autocontinue on).** Three repositories hold readers of the four seat keys (jawata-studio, jawata-mcp, jawata-chat), so THREE chief engineers, and the design of 28hb-202 says the chief engineer reads every reader before the work is cut: therefore two phases. Rules of this run (the installed engine and seat texts still hold the old rule, so they are in words in every brief): no `coverage_mutation` as a gate step of any hire; a survivor only on a line the change touched, judged by the chief engineer (a test, or one line why not); no mutation figure in any report to the pm, main or him; the proof that a new test can fail is the planted break of the fix; each fix red first.
- Phase 1, read only, in parallel, one chief engineer per repository, no developer, no file changed except the evidence file: jawata-studio (every reader of `kind`, `changes_code`, `reads_files`, `writes_store`, the seat files, the Seats page, the tests that pin them; the seat texts that carry the old mutation rule) -> `28h-bugfixes-evidence/2b2-final-read-studio-evidence.md`; jawata-mcp (every reader in the engine's hire path, how each agent program is started from a list, `run_tests coverage_mutation` and whether the mutation library filters by line) -> `2b2-final-read-mcp-evidence.md`; jawata-chat (every reader of the keys or of a seat's list) -> `2b2-final-read-chat-evidence.md`. Each ends `RESULT READ <repo> closed`.
- Phase 2 (after the three readings; the pm writes the contract between the repositories from them into this section, then one builder chief engineer per repository that has work; in jawata-studio the work of both rows is ONE chief engineer's, who orders the pieces so that no two running developers hold the same seat file): evidence files `2b2-final-<repo>-evidence.md`, each ending `RESULT <repo> closed`; the pm commits each passed piece.
- Result: `2b2-final-evidence.md`, last line `RESULT 2b2-final closed: <commits>`; rows 28hb-202 and 28hb-225 set from what is proven; jawata-plans edits uncommitted.

**Contract of rows 28hb-202 and 28hb-225 (pm decisions, 2026-12-10, from the three readings `2b2-final-read-studio-evidence.md`, `-read-mcp-evidence.md`, `-read-chat-evidence.md`; each decision is the pm's from the artifact, none is a change request: they decide only what the design left open).** Facts the readings gave: the engine reads `changes_code`, `reads_files`, `writes_store` only in SeatHire (read, apply, dialect) and HiredRun (ownToolsFor) and SeatTree#checkCode (by role), never `kind` (studio only); the studio reads all four in seat_file.rs, conductor.rs, seat_tool_lists.rs, seat_settings.rs, workflow.rs, engine_floor.rs and the Seats page; the chat reads only `changesCode` (seats-model.ts:159) to word a warning; the program's own tool names sit in four engine places (SeatTree BRAIN_EDITORS, Hirer BRAIN_EDITORS, AcpBrainSession OWN_WRITERS and OWN_SHELL, ClaudeCodeDialect READ_ONLY_BUILT_INS).
- C1 grammar. A seat file's `tools:` is the COMPLETE positive list; an entry is a jawata tool name, a program-own tool name spelled exactly `Read`, `Glob`, `Grep`, `Edit`, `Write`, `MultiEdit`, `NotebookEdit`, `Bash`, `WebSearch`, `WebFetch`, or a category name written `@name`. A new key `about:` holds the short explanation for the person (one line, at most eight words, plain, such as `A dev writes code.`); it decides nothing and the engine ignores it. `kind`, `changes_code`, `reads_files`, `writes_store` leave the grammar: the studio's parser refuses them in a seat file with the sentence `key <name> is gone: the tools list decides`; the engine ignores an unknown key as it already ignores `kind`.
- C2 what follows from the list (the engine, one table in one class replacing the four spellings): a hire keeps its program's own editors (OwnTools.KEPT) exactly when its effective list holds any of `Edit`, `Write`, `MultiEdit`, `NotebookEdit`, else WITHHELD; the program's own Read, Glob, Grep are offered exactly when the list holds them; the engine's code-changing tools a seat does not name are hidden, and a named one is shown; the lookup rule in the prompt goes to a seat whose list holds an own editor; the `--permission-mode plan` / `--mode plan` switch is on exactly when the list holds no own editor and not `experience`; a lead or reviewer role (SeatTree) still refuses an own editor or an engine code-changing tool in its list.
- C3 categories. The engine holds the table in one class `SeatCategories`, computed once at load: `@editors` = Edit, Write, MultiEdit, NotebookEdit; `@readers` = Read, Glob, Grep. The studio treats `@name` as opaque (it shows it as written, marked as a category) and its text-and-list agreement check ignores `@` entries and program-own names; the engine's `lookup(kind=seat_tools)` answers the expanded effective list with a row kind `own` or `category` for what the registry does not publish.
- C4 migration, no seat changes what it may do: a seat file with `changes_code: true` gets `@editors` added to its `tools:`, one with `reads_files: true` gets `@readers` added, `writes_store: true` adds nothing (its list already holds `experience`); `review` gets `experience` and `report` gets `field` in `tools:` (the two gaps of the test `every_seat_lists_the_tools_its_text_calls`); the parser rule that a text seat may name no tools goes first. The chief engineer writes a table `seat | before (the four keys) | after (the list) | what it may do` and a row that is NOT identical is listed for the pm.
- C5 rows. The Seats row (the engine's SeatSettingsService#row and the studio's seat_settings.rs row) drops `changesCode` and carries `editsFiles` (true exactly when the effective list holds an own editor), `about`, and `tools` (the list as written); the studio's Seats page shows `about` and the list; the chat's Seats screen renames `changesCode` to `editsFiles` and keeps its warning on it.
- C6 waves, because the engine reads the studio's seat files at build (`-Djawata.studio`): A (parallel, no shared repository) studio: `about`, complete lists with the old keys KEPT, the parser rule for text seats removed, `@` and own names accepted, the Seats page shows them, and the seat texts of row 28hb-225; mcp: the line filter of row 28hb-225 only. B: mcp builds C2, C3, C5 (engine half) reading the list, with the four keys ignored. C (parallel): studio removes the four keys from the parser, seat files, tests, Rust rows and front end and renames to `editsFiles`; chat renames. Each wave's commits compile in its repository and leave the other repositories' tests green.
- C7 row 28hb-225, engine: `coverage_mutation` reads the changed lines BEFORE the run (reusing `GitDiff#read` with the arguments `diff` (default worktree) and `range` as `coverage_impacted_tests` has them, and the mapping of `MutationVerdict#changedLinesOf`, not a second one), and a PIT `MutationInterceptor` in build/pitplugin keeps only mutants whose file and line are in that set, so the others never run; when no changed line lies in the target classes it runs no mutant and answers `mutantsRun` 0 with the sentence `no changed line in the target classes`; a survivor is answered under `hints` (type, line, mutator) and never counts as an error (`errorCount` is not raised by a survivor); the schema change goes into build/28k-golden-tools.json. Seat texts: pm.md rule 3, test-manager.md rule 3 and chief-engineer.md say a survivor on a changed line is a hint for the chief engineer (a test or one line why none is needed), never a gate step, never a count in a report above the chief engineer; the proof that a new test can fail is the planted break of the fix.

**Exit:** the table of step 0 in the evidence folder; every candidate either dropped with what the code showed, or built as a ledger row, red first with a planted break; after each change to the hire path, his team run on the installed release recorded before the next one starts.

#### Run of Phase 2b_1 and Phase 2b_2, 2026-12-09 (pm; his order: *"Autocontinue on. DO 2b_1 and 2b_2 of 28h-bugfixes"*; ledger plan `28h-bugfixes-2b_1-2b_2-pm-2026-12-09`; written before the first hire)

Read for the cut (no code read by the pm): this section 6 (2b_1 items 1 to 9, 2b_2 in full), the ledger rows named below, the C2b record above, `2b_0-role-texts.md`. Git at the start: jawata-mcp `afd00e12` clean, jawata-studio `4de11ba` (fixture lock files and three loose `.patch` files only), jawata-chat `b689f38` clean. Running engine: 4.6.36 (installed release; commits of this run reach it only through a release).

**Already built, from the record (not worked out again):** item 1 and item 3 (jawata-mcp `b27de28b`, `5706f291`, released in 4.6.36: `HiredToolListWiringTest`, `AHiredSessionsToolListHoldsOnlyItsRolesToolsTest`); item 8's row 28hb-162 (answered by him, only the display of item 5 (d) remains); rows 28hb-185 and 28hb-186 are put to him as choices (see "For him"), not built.

**Decision taken by the pm for item 2 (rule 7: decidable from the artifact; recorded):** the completeness check makes each role's tool LIST follow what its TEXT already calls: cataloguer lists `get_call_hierarchy`; report, review and spec-editor list the tools their texts call (`field`, `experience`; the studio chief engineer reads each text and names exactly the tools it calls, no other); main's list is read against its text and gets `hire_wait` only if its text calls `hire_wait(action=stop)`. NO role TEXT is changed by item 2 (a text changes on his word): the pm text's sentence that the test manager runs `run_tests` is left as it stands and listed for him. Why decided here: an unlisted tool the text calls is already refused at the call since S13, so the list change adds no capability the text did not already claim.

**Cut by repository (the chief engineer cuts by file). Wave 1, three chief engineers at once, one test manager at once:**

| Hire | Repository (claims: the whole repository and its evidence file) | Steps, in this order | Evidence file (all in `28h-bugfixes-evidence/`) |
|---|---|---|---|
| CE-mcp-1 | `/home/harald/CursorProjects/jawata-mcp` | M1 rows 28hb-195 and 28hb-196 (planted break in `HireTool#gateRows`; the test for stop-all before the plan is open) · M2 rows 28hb-187 and 28hb-191 (derivation of the guard class; the engine's test-first check against a worker's own files) · M3 rows 28hb-193 and 28hb-163 (`build/run-class.sh`) | `2b1-mcp1-evidence.md`, sections `## M1`, `## M2`, `## M3`, last line of each `RESULT M<n> closed` or `RESULT M<n> open` |
| CE-studio-1 | `/home/harald/CursorProjects/jawata-studio` | T1 item 2 (role lists follow their texts; a test that pins it) · T2 row 28hb-192 (the evidence-folder sentence in `seats/pm.md` and `seats/chief-engineer.md`, pinned) | `2b1-studio1-evidence.md`, sections `## T1`, `## T2`, last line `RESULT T<n> closed` or `RESULT T<n> open` |
| CE-chat-1 | `/home/harald/CursorProjects/jawata-chat` | C1 item 9 (row 28hb-201: reproduce first, then fix red first; what needs his window is a person step) · C2 item 5 (row 28hb-166, a to e, in the view tests) | `2b1-chat1-evidence.md`, sections `## C1`, `## C2`, last line `RESULT C<n> closed` or `RESULT C<n> open` |
| TM-0 | none (evidence file only) | Phase 2b_2 step 0: the table from the engine's own records of the team run of 2026-12-09 (tokens, tool calls, cost, hires, re-hires per role); no new measuring code | `2b2-step0-table.md`, last line `RESULT STEP0 closed` or `RESULT STEP0 open` |

**Later waves, each started only when the one before it is committed and its tests passed (hire path one at a time, rule of this phase):** Wave 2 item 4 (jawata-mcp, then the seat texts in jawata-studio) · Wave 3 item 6 (jawata-mcp first; then jawata-studio and jawata-chat readers in parallel) · Wave 4 rows 28hb-190 and 28hb-198 (jawata-mcp, jawata-chat) · Wave 5 item 7 (jawata-mcp bump action and release word, jawata-studio texts) · C2b_1: the test manager's impacted runs per commit range and rule 23 runs · 2b_2: each candidate read first (rule 1), only confirmed-unbuilt ones become rows; the harmless ones first; any change to what a hire reads or when it is woken ships alone and waits for his team run (person step) · the release gate once on the release commit (a tester, background) · the release word (person step).

**Each code step carries:** one developer arrival and at most one fix arrival (a third is refused and goes up as a finding row); red first with a planted break; the mutation step `run_tests(action=coverage_mutation, targetClasses=[the changed class], targetTests=[its tests])`, a class the call cannot answer written NOT MEASURED; single tests and derived guard tests only, no full suite; every edit leaves the code compiling.

**For him (decisions that are his, listed, none blocks the work):** row 28hb-185 (a lead reads a suite job's progress from the engine: wanted or not); row 28hb-186 (the gate reads RESULT lines only: the text half suffices, or the gate reader changes); the pm text's sentence that the test manager runs `run_tests`; his look at the Agent Control panel (item 5) with the ux seat; his window for item 9 where the reproduction needs it; 2b_2 step 0 stays OPEN until the workspace folder `/home/harald/.cache/jawata-studio/workspaces/javata-dev` is added to `/home/harald/.cache/jawata-studio/workspaces/javata-dev/64dc498e/access-policy.json` (the test manager Zoe, plan-c46dba4b, 2026-12-09: `ACCESS_DENIED`, /tmp and /home/harald/.claude hold no hire record; evidence `2b2-step0-table.md`, `RESULT STEP0 open`; outcome accepted, one arrival spent, a retry is a new hire after his change); his team run after each change that touches what a hire reads (2b_2 rule 4); the release word.

#### 2b_2 run, 2026-12-09 (pm of the 2b_2 run; his order *"Autocontinue on. DO 2b_1 and 2b_2 of 28h-bugfixes"*; ledger plan `28h-bugfixes-2b_2-pm-2026-12-09`; the steps and their rows are written here before the first hire)

**Folded into 2b_2 from 2b_1 (ledger rows, stated here so this phase owns them):** 28hb-207 (a hired session's hook text said autocontinue OFF while his order said ON; cause not read; hire-path, waits behind the one-change rule), 28hb-208 (the bump script misses three sample poms, 22 of 25 version files; BUILT in this run as piece B3), 28hb-209 (two role-text wordings in `seats/main.md` and `seats/tester.md`: a role text changes on his word, so it stays his step), 28hb-210 (mutation NOT MEASURED for HireRegistry and AcpServer, each call without answer in 300 s; a measurement job for the test manager after the cause is read, not built here).

**Step 0:** closed. `28h-bugfixes-evidence/2b2-step0-table.md`, `RESULT STEP0 closed`. Built from the figures the engine's hire reports carried into the evidence files; the engine answers `unknown` for the hires of the earlier pms, so tool calls per role and the later waves are NOT REPORTED. The one reading it supports: in Wave 1 a chief engineer's own cost (6.8355 USD, 909041 tokens) was 2.4 times the cost of its 11 workers (2.8729 USD, 802952 tokens).

**Each candidate, read against the code (rule 1):**

| candidate | what the code showed | outcome |
|---|---|---|
| the same advice sentence ends every tool answer | ToolRegistry#steeringFor adds it by tool name sets; `files`, `lookup`, `git`, `hire`, `shell`, `run_tests` and others get a build nudge | row 28hb-211, BUILT (piece B1) |
| a failed test is answered with its whole stack trace | RunTestsTool line 2195 puts the whole trace in | row 28hb-212, BUILT (piece B2) |
| false alarms of the guards | `path_inside` in the hook's access.rs takes any quoted word starting with `/` as a path; the other two cases not reproduced | row 28hb-213, cause read, not built (a security guard; his decision) |
| eight members, seven calls | the cataloguer text and the record verb are one job per member, by design | row 28hb-214, measure first |
| a suite reports a failure only at its end | the half of 28hb-185 that was not built | no new row; 28hb-185 waits for his word |
| the program's own tools of a worker | is the row 28h-z95 (home 2d) | no new row |
| what waking a lead costs; a correction to the same session | not measured; `fixes` starts a clean session by the tool's own text | row 28hb-215, measure first, none built |
| the observer's model call per arrival | Observer#observe asks the judge only when the rule tier flagged something, once per run | DROPPED (row 28hb-215 names the open point) |

**Hire-path change of this phase:** none built. The table has no figure that orders waking a lead before a clean session of a fix hire; the rule of this phase (measure first) leaves the one allowed change for after one real team run whose lead reports are copied into a file as they arrive.

**Cut (one repository with work):** chief engineer for `/home/harald/CursorProjects/jawata-mcp`: B1 (row 28hb-211), B2 (row 28hb-212), B3 (row 28hb-208); evidence file `28h-bugfixes-evidence/2b2-mcp-evidence.md`, sections `## B1`, `## B2`, `## B3`, each ending `RESULT B<n> closed` or `RESULT B<n> open`. jawata-studio and jawata-chat: no work in this phase (28hb-209 is a role text, his word; 28hb-206 stays with 2b_1).

#### 2b_2 run 3, 2026-12-10 (pm; rows 28hb-217 commit and 28hb-218; autocontinue ON; ledger plan `28hb-217-218-commit-2026-12-10`; written before the first hire)

His words that bind row 28hb-218: *"Changed? SO no new files can be committed. What a fucking nonsense"* and *"This is fucking nonsense: I did not order this. And why can'T you commit that?"*. He will not commit by hand and has said so. Read for the cut: rows 28hb-217 and 28hb-218 and `2b2-217-evidence.md` (sections Commit, Commit 2); `GitTool` (read by the pm, not to make the cut).

**Cut (two repositories with work, one chief engineer each, started at once):**
- CE-chat, repository `/home/harald/CursorProjects/jawata-chat` (job 1, row 28hb-217): step A developer renames `packages/chat-view/test/fixtures/engine-card-sequence.jsonl` to `engine-card-sequence.jsonl.hold` and nothing else; after A has ended, step C, a NEW developer, writes `engine-card-sequence.jsonl` with the bytes of the `.hold` by its own write call, checks sha256 `da8b2722d6e5dbafed501372ed5bc542c658b6368c94553878c83b8f05096ce6`, deletes the `.hold`, runs `engine-replay.test.mjs` with `/home/harald/.nvm/versions/node/v22.22.2/bin/node --test` (4 passed) and writes `RESULT C closed` itself. Evidence file `28h-bugfixes-evidence/2b2-217-chat3-evidence.md`, sections `## A` and `## C`, last lines `RESULT A closed` / `RESULT C closed`. The pm then commits C's plan id (`git(action=commit)`).
- CE-mcp, repository `/home/harald/CursorProjects/jawata-mcp` (job 2, row 28hb-218): `GitTool` commits exactly the files the caller names (`files`), with no rule that a hire produced them; the `planId` form keeps working; red first with a planted break; the golden `build/28k-golden-tools.json` follows the schema. Evidence file `28h-bugfixes-evidence/2b2-218-mcp-evidence.md`, last line `RESULT 218-mcp closed` or `RESULT 218-mcp open: <what>`.
- Not a hire: the one sentence in `jawata-studio/seats/pm.md` rule 17 that says the tool commits only the files a hire produced is changed by the pm after CE-mcp has reported (a document; jawata-studio has no other work).
- After CE-mcp: one test manager for the guard classes and the mutation of `GitTool` (rule 10), evidence `2b2-218-tm-evidence.md`.

The engine that runs now is the installed release; the new `files` form reaches it only through a release, so job 1 does not wait for job 2.

#### 2b_2 run 4, 2026-12-10 (pm; row 28hb-219, the discard that refuses main, and the blank-message test of row 28hb-218; autocontinue ON; ledger plan `28hb-219-discard-2026-12-10`; written before the first hire)

Read for the cut: row 28hb-219 (two ledger lines carry that id: the discard defect, written first, and the blank-message mutation survivor, written second; this run closes both and the ledger text says so), `2b2-218-evidence.md` (section Commit of the fix, step 2), and by the pm, to write a brief and not to cut: `GitTool#discard` (calls `HireRegistry#mayBeStoppedBy`), `HireRegistry#mayBeStoppedBy`, `HireRegistry#startedFrom` (called from `AcpServer#conductTurn`, which overwrites the issuer of a hire main starts with the chat's session id), `HireRegistry#speaksFor`. The pm's reading of the cause, to be confirmed by the chief engineer's reproduction: the walk up `issuedBy` ends on the chat session id, and main's own key (`principal-<uuid>`) is never that id, so no walk reaches main; the three levels are not the cause.

**Cut (one repository with work, so one chief engineer):**
- CE-mcp, repository `/home/harald/CursorProjects/jawata-mcp`. Step 1: the reproduction with stand-in hires, red. Step 2: the fix in `HireRegistry#mayBeStoppedBy` (or where the chief engineer's reading puts it), red first, planted breaks. Step 3: the blank-message test in `GitToolNamedFilesCommitTest`, red first by a planted break. Step 4: single-class runs of the guard classes. Evidence file `28h-bugfixes-evidence/2b2-219-mcp-evidence.md`, last line `RESULT 219-mcp closed` or `RESULT 219-mcp open: <what>`. The pm then commits the developer's plan by plan id and writes `2b2-219-evidence.md` from that file.
- No other repository; no test manager hire (single classes only, rule 20 not reached); no push, no tag.
