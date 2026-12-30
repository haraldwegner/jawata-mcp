#!/usr/bin/env bash
# jawata-gate: release
# THE WHOLE LOCAL RELEASE GATE, in the order in which a cheap check fails first.
#
# WHY IT IS ONE SCRIPT. 4.4.9 went red on CI after a green local run, twice: the suite with the
# embedder switched off failed a test no local run had ever run that way, and the Windows abort
# budget refused a skip worded differently from the budget file. Both were test-side, both are
# things a push cannot afford to discover. This runs, before the push, what CI runs that a plain
# `run-suite.sh --full` does not:
#
#   0. the samples hold only what git tracks         a second  (build/test-resources-clean-gate.sh: any ignored
#                                                              leftover, such as a sample's .gradle/, fails it; it ran
#                                                              last of the suite until 2026-12-05 and cost a second
#                                                              gate run of 37 minutes)
#   1. the skip-wording gate and its own test        seconds   (CI: static-gates)
#   2. a clean install of the version being released minutes   (a version bump needs it: the
#                                                              hollow-wiring gate loads the project
#                                                              through Maven and fails otherwise)
#   2b. the engine end-to-end gate on the built dist  minutes  (28k-e2e.sh: P0 to P8, tools/list byte for byte;
#                                                              nothing in CI runs it)
#   3. the whole suite, embedder ON, with the        ~16 min   (CI: build, ubuntu)
#      hollow-wiring gate and the end-to-end gate
#   4. the whole suite, embedder OFF, judged against ~16 min   (CI: embedder-off)
#      the linux AND embedder-off budgets
#
# WHAT IT CANNOT REPLACE: a real Windows or macOS run. A skip that fires only there, in wording
# some budget file accepts, passes here and is decided by CI.
#
# Run it through the bracket, from anywhere:
#   jawata-hook-guard bracket --cd <repo> --out /tmp/release-gate.txt -- build/release-gate.sh
# Exit 0 = every step passed; otherwise the name of the step that stopped it is the last line.
set -uo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$ROOT" || exit 2
DIST="$ROOT/build/dist/target/dist"

step() {
    local name="$1"; shift
    echo
    echo "=== release gate: $name"
    "$@"
    local rc=$?
    if [ "$rc" -ne 0 ]; then
        echo "RELEASE GATE FAILED at: $name (exit $rc)"
        exit "$rc"
    fi
    echo "--- passed: $name"
}

# THE RELEASE COMMIT COMES FIRST (Harald, 2026-12-08). This gate runs once, on the commit that is released: the version already bumped
# past the last tag and its release notes committed. On 2026-12-08 a green run was followed by a version bump and a third full run of
# 75 minutes that tested the same code under a new number. So the bump and the notes are made before the gate, and a gate on a version
# that is already tagged, or that has no committed notes, is refused before any suite starts.
release_commit_is_ready() {
    local version
    version="$(sed -n 's#^    <version>\(.*\)</version>$#\1#p' "$ROOT/pom.xml" | head -1)"
    if [ -z "$version" ]; then
        echo "the version could not be read from pom.xml"; return 1
    fi
    if git -C "$ROOT" rev-parse -q --verify "refs/tags/v$version" >/dev/null; then
        echo "v$version is already tagged: bump the version first, then run the gate once on the release commit"; return 1
    fi
    if ! git -C "$ROOT" ls-files --error-unmatch "docs/release-notes/v$version.md" >/dev/null 2>&1; then
        echo "docs/release-notes/v$version.md is not committed: write and commit the notes with the bump first"; return 1
    fi
    if [ -n "$(git -C "$ROOT" status --porcelain --untracked-files=no -- "docs/release-notes/v$version.md" pom.xml build/pom.xml)" ]; then
        echo "the bump or the notes have changes not committed: the gate runs on the release commit as it will be tagged"; return 1
    fi
    echo "release commit for v$version: version bumped, notes committed"
}
step "the release commit carries its version and its notes" release_commit_is_ready
step "the samples hold only what git tracks" build/test-resources-clean-gate.sh
step "skip wording" python3 build/skip-wording-gate.py
step "skip wording, its own test" bash build/skip-wording-gate-test.sh
# THE SUITE'S ENVIRONMENT (R1.3 gate 2): the test JVM gets only a stand-in folder plus /usr/bin:/bin as its search path (build/test-path.sh), so the C++ tests
# find ninja only in the folder JAWATA_TEST_TOOLS names, and the studio tests need the property jawata.studio, which JAWATA_STUDIO gives. The first gate-2 run
# set neither and failed 36 tests after 37 minutes; the gate now names both, or refuses here in a second.
source "$ROOT/build/suite-env.sh"
step "the suite's tools and studio folder are named (suite-env.sh)" jawata_suite_env "$ROOT"
# the folder jawata_suite_env made for tools found only on the PATH of this shell is removed whatever way the gate ends
trap 'rm -rf "${JAWATA_SUITE_ENV_MADE:-}"' EXIT
step "clean install of this version" mvn -B -q -f build/pom.xml clean install -DskipTests
# THE DISTRIBUTION CARRIES H2 2.6.260 (audit F7): read from the built dist, not from the source pom.
step "the distribution carries H2 2.6.260 (h2-version-gate.sh)" build/h2-version-gate.sh "$DIST"
step "the distribution ships the Lombok agent, and it works" build/lombok-agent-probe.sh
# THE PUBLISHED SURFACE OF THE BUILT DISTRIBUTION, through MCP: tools/list against the golden byte for byte, the front door's
# promises P0 to P8. Stage 11's audit found it run by hand at the checkpoint and by nothing at the release, so a release carried
# no recorded result for it.
step "the engine end-to-end gate on the built dist (28k-e2e.sh)" build/28k-e2e.sh
# THE ONE SERVER (28h-bugfixes D2): every client reaches every workspace through the studio's forwarder. jawata-studio owns the
# check (a headless Claude session over three throwaway engines of THIS dist); a red check refuses an engine release too.
step "the one server reaches every workspace (jawata-studio/build/one-server-gate.sh)" \
    "${JAWATA_STUDIO:-$ROOT/../jawata-studio}/build/one-server-gate.sh"
# 2026-12-05 (28h-bugfixes H33): the two gates the suite script used to run only after its last shard run here, alone and before it, so a
# hollow member or a broken front door costs minutes and not a whole suite; the suite is told to skip them and says so.
step "the hollow-wiring gate, alone (unwired-gate.sh)" build/unwired-gate.sh
step "the end-to-end test, alone (end-to-end-test.sh)" build/end-to-end-test.sh
step "whole suite, embedder ON" env JAWATA_SKIP_UNWIRED=1 JAWATA_SKIP_E2E=1 build/run-suite.sh 4 --full

# The same suite with the embedder switched off, as the CI job runs it. The end-to-end gate ran
# above with the embedder on and is skipped here: it drives the product's front door and is not
# about the degrade path. JAVA_TOOL_OPTIONS reaches every shard JVM without replacing the
# runner's own JVM options.
step "whole suite, embedder OFF" env JAVA_TOOL_OPTIONS=-Djawata.embed.disabled=true \
    JAWATA_SKIP_E2E=1 ABORT_BUDGET=linux,embedder-off build/run-suite.sh 4 --full

# PROOF THE SWITCH TOOK, as the CI job does: a run in which nothing skipped for want of an embedder
# did not run with it off, and would have proved nothing while reporting green.
echo
echo "=== release gate: the embedder switch took"
if ! grep -lE '~~ ABORTED .*(no embedder|embedder unavailable)' "$DIST"/suite-shards/shard-*.log >/dev/null 2>&1; then
    echo "RELEASE GATE FAILED at: the embedder switch took (no test skipped for want of an embedder)"
    exit 1
fi
echo "--- passed: the embedder switch took"

echo
echo "RELEASE GATE PASSED: skip wording, clean install, the one server, suite with the embedder on, suite with it off"
