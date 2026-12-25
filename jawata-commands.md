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
| classlist | . | `bash build/run-classlist.sh <class list file>` | tester | The classes of a class list file (one fully qualified test class per line), in the order given, as ONE JVM, the way a shard of the suite is run; to repeat a shard or a prefix of it. It refuses a dist that is older than the source: build first. |
| impacted | . | `bash build/run-suite.sh` | tester | The classes the coverage record says the change reaches. |
| suite | . | `bash build/run-suite.sh 4 --full` | tester | Every class, in four parts side by side. At a checkpoint or a release, not per step. |
| suite-logged-nodoor | . | `env -u JAWATA_DOOR_PROGRAM -u JAWATA_DOOR_ROUTES bash build/run-suite.sh 4 --full > /tmp/c3c-suite.log 2>&1; echo EXIT=$? >> /tmp/c3c-suite.log # checkpoint: C3 # gate-output-ok: output kept in /tmp/c3c-suite.log, exit status on its last line` | tester | The row `suite-logged` with the developer's door variables removed from the environment, because the end-to-end check `stage1-no-resumption-without-a-mark` fails when a shell holds JAWATA_DOOR_PROGRAM and JAWATA_DOOR_ROUTES (28i evidence R1.1-b2-2-engine-evidence.md, section `End-to-end door fix`: the stand-in brains then read an empty URL). Output in /tmp/c3c-suite.log. Row added to this worktree by the pm on 2026-12-25; not committed. |
| suite-logged | . | `bash build/run-suite.sh 4 --full > /tmp/c3b-suite.log 2>&1; echo EXIT=$? >> /tmp/c3b-suite.log # checkpoint: C3 # gate-output-ok: output kept in /tmp/c3b-suite.log, exit status on its last line` | tester | The row `suite` for checkpoint C3 of sprint 28l with its output kept in /tmp/c3b-suite.log and its exit status on the log's last line, because the shell hook refuses a long run whose output is not kept (the bracket form it offers runs a program under ~/.local, which main's binding 5 forbids). Started with background=true and waited for with shell_wait. Row added to this worktree by the pm on 2026-12-25; not committed. |
| clean-worktree | . | `git worktree add --detach <folder> main` | worker | A clean checkout of main beside this one. Remove it with `git worktree remove --force <folder>`. |
| worktree-build | `<folder>` | `./mvnw -q -f build/pom.xml clean package -DskipTests -Djawata.studio=<the jawata-studio checkout>` | worker | The build in a worktree. The build reads the seat files from the jawata-studio checkout beside the repository; a worktree has none beside it, so it is named. |
| worktree-build-locked | `<folder>` | `flock /tmp/jawata-mcp-build.lock ./mvnw -q -f build/pom.xml clean package -DskipTests -Djawata.studio=/home/harald/CursorProjects/jawata-studio` | worker | The `worktree-build` row under the `build` row's lock and with the jawata-studio checkout of this machine named, as the pm ordered for sprint 28l S6 (the shell guard refuses a long run that is not under the lock and in the background). Started with background=true and waited for with shell_wait. |
| e2e | . | `bash build/end-to-end-test.sh` | tester | The end-to-end checks alone (the gate `build/run-suite.sh` runs before its shards, usage `build/end-to-end-test.sh [path/to/dist]`), against the dist the `build` or `worktree-build` row made; to see a failed end-to-end check again without the whole suite. Its output goes into a file under /tmp. |
| release-gate | . | `bash build/release-gate.sh` | release manager | The whole local gate before a release: the version being released installed clean, the end-to-end gate, the whole suite twice. |

Not in the table on purpose: `mvn test` and `./mvnw test`. The tests run inside the built product (`-runTests`), not in
Maven's test phase.
