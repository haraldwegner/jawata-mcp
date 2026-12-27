# The commands of jawata-mcp

One table: the build and test commands of this repository. An instruction that has someone build or run a test here names
a row's command word for word, with the text in `<angle brackets>` filled in, and the folder it runs in. A command that is
not in the table is not this repository's way of doing it.

`where` is the folder the command runs in, from the repository's root. `who` is who runs it: a worker runs the small
ones; a run of more than one class is the tester's; the release gate is the release manager's.

| name | where | command | who | what it is for |
|---|---|---|---|---|
| build | . | `flock /tmp/jawata-mcp-build.lock ./mvnw -q -f build/pom.xml clean package -DskipTests` | worker | Builds the dist every test run uses, about a minute. Under the build lock, so a second build in this checkout waits and two never write the same dist. Do not change source files while it runs. |
| one-class | . | `bash build/run-class.sh <fully qualified test class>` | worker | One test class on the built dist. It refuses a dist that is older than the source: build first. The smallest run here is one class; there is no run of one method. |
| capture-fixtures | . | `JVM_OPTS="-Djawata.capture.regenerate=true -Djawata.capture.fixtures=<folder>" bash build/run-class.sh org.jawata.mcp.learn.ProjectSnapshotCaptureTest` | tester | Writes the page's recorded states (the engine's real report, one JSON file per state) into `<folder>`; without the two properties the test writes nothing. `<folder>` for the chat's page is `<the chat worktree>/packages/project-view/test/fixtures`. Needs the dist built first (row worktree-build). |
| classlist | . | `bash build/run-classlist.sh <class list file>` | tester | The classes of a class list file (one fully qualified test class per line), in the order given, as ONE JVM, the way a shard of the suite is run; to repeat a shard or a prefix of it. It refuses a dist that is older than the source: build first. |
| impacted | . | `bash build/run-suite.sh` | tester | The classes the coverage record says the change reaches. |
| suite | . | `bash build/run-suite.sh 4 --full` | tester | Every class, in four parts side by side. At a checkpoint or a release, not per step. |
| suite-skip-unwired | . | `JAWATA_SKIP_UNWIRED=1 bash build/run-suite.sh 4 --full` | tester | The suite row with the hollow-wiring gate's own documented opt-out (run-suite.sh says so itself), for a checkpoint whose gate is red for known members; the opt-out is named in the suite's own log. Row added to this scratch worktree by the pm for checkpoint C1.1-6, not committed. |
| suite-skip-both | . | `JAWATA_SKIP_UNWIRED=1 JAWATA_SKIP_E2E=1 bash build/run-suite.sh 4 --full` | tester | The suite row with both gates' documented opt-outs, for a checkpoint whose end-to-end gate is red too; both notes are in the suite's own log. Row added to this scratch worktree by the pm for checkpoint C1.1-6, not committed. |
| suite-checkpoint | . | `bash build/run-suite.sh 4 --full # checkpoint: <the checkpoint's name>` | tester | The row `suite` with the declaration the shell hook asks for: the hook refuses the whole suite outside a checkpoint or a release unless the command line itself carries `# checkpoint: <name>` (for example `# checkpoint: C-B2-2`). Use it at a checkpoint only. |
| golden-capture | . | `bash build/28k-e2e.sh --capture <the dist folder, build/dist/target/dist of this checkout, absolute>` | tester | Takes the stored copy of the published tool list `build/28k-golden-tools.json` again from the built dist, after a change of a tool's schema or of an action's list. Needs the dist built first (row worktree-build); afterwards read `git diff` of that one file and run `bash build/run-class.sh org.jawata.mcp.TheFortyFourPublishedToolsTest` (row one-class). |
| clean-worktree | . | `git worktree add --detach <folder> main` | worker | A clean checkout of main beside this one. Remove it with `git worktree remove --force <folder>`. |
| worktree-build | `<folder>` | `./mvnw -q -f build/pom.xml clean package -DskipTests -Djawata.studio=<the jawata-studio checkout>` | worker | The build in a worktree. The build reads the seat files from the jawata-studio checkout beside the repository; a worktree has none beside it, so it is named. |
| e2e | . | `bash build/end-to-end-test.sh` | tester | The end-to-end checks alone (the gate `build/run-suite.sh` runs before its shards, usage `build/end-to-end-test.sh [path/to/dist]`), against the dist the `build` or `worktree-build` row made; to see a failed end-to-end check again without the whole suite. Its output goes into a file under /tmp. |
| release-gate | . | `bash build/release-gate.sh` | release manager | The whole local gate before a release: the version being released installed clean, the end-to-end gate, the whole suite twice. |
| jar-offline | . | `bash /home/harald/CursorProjects/jawata-plans/sprint-28/mcp/28i-evidence/stage3-evidence/3.6r-W1b-offline-probe.sh [<dist folder>]` | tester | Starts the built engine from a copy of its dist with no network (`unshare -rn`, loopback only) and asks it "This is " with the letters "ac"; exits non-zero unless the answer offers "actually", which only the bundled weights give once the English words are in the list, so nothing was fetched. Prints two more requests for information (an empty-prefix phrase, a streaming request). The dist folder defaults to `build/dist/target/dist` of this checkout; build first (row build). Takes under 5 minutes. |

Not in the table on purpose: `mvn test` and `./mvnw test`. The tests run inside the built product (`-runTests`), not in
Maven's test phase.

