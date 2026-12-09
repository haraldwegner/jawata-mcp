#!/usr/bin/env bash
# Self-test for build/dist-freshness.sh. Drives the REAL script over a scratch source root and a
# scratch dist, with timestamps set by touch -d, so each rule of the staleness check is pinned:
# no copy of the rule lives here, or this would test the copy and not the guard.
#
# It exists because run-suite.sh refuses a stale dist on this check alone, and run-class.sh
# (the single-class runner) refuses on it too. A guard that stopped matching would pass a dist
# older than the code without a word, which is the blindness the check exists to end.
#
# Usage: dist-freshness-test.sh [--quiet]
set -uo pipefail
HERE="$(cd "$(dirname "$0")" && pwd)"
FRESH="$HERE/dist-freshness.sh"
QUIET=0; [ "${1:-}" = "--quiet" ] && QUIET=1
FAILURES=0
say() { [ "$QUIET" -eq 1 ] || echo "$@"; }
check() {   # check <name> <condition-result: 0 = holds>
    if [ "$2" = "0" ]; then say "  ok   $1"
    else echo "  FAIL $1"; FAILURES=$((FAILURES + 1)); fi
}

R="$(mktemp -d)"
trap 'rm -rf "$R"' EXIT
say "dist-freshness self-test:"

# scenario <name> <dist-jar-date> : a fresh scratch source root and dist folder.
# The dist holds one of OUR artifacts, dated as given; the sources are created by the caller.
scenario() {
    mkdir -p "$R/$1/src" "$R/$1/dist/bundles"
    : > "$R/$1/dist/bundles/org.jawata.fake-1.0.jar"
    touch -d "$2" "$R/$1/dist/bundles/org.jawata.fake-1.0.jar"
}

# (a) a source file newer than the dist is refused, exit 2, with the FATAL text.
scenario a '2020-01-01 00:00:00'
: > "$R/a/src/Changed.java"
OUT_A=$("$FRESH" "$R/a/src" "$R/a/dist" 2>&1); RC_A=$?
[ "$RC_A" -eq 2 ]; check "(a) a source newer than the dist exits 2" "$?"
printf '%s\n' "$OUT_A" | grep -qF 'FATAL: the dist is OLDER than the source'; check "(a) its output carries the FATAL text" "$?"

# (b) a dist newer than every source passes: exit 0, no FATAL.
scenario b '2030-01-01 00:00:00'
: > "$R/b/src/Old.java"; touch -d '2020-01-01 00:00:00' "$R/b/src/Old.java"
OUT_B=$("$FRESH" "$R/b/src" "$R/b/dist" 2>&1); RC_B=$?
[ "$RC_B" -eq 0 ]; check "(b) a dist newer than every source exits 0" "$?"
printf '%s\n' "$OUT_B" | grep -qF 'FATAL'; [ "$?" -ne 0 ]; check "(b) it prints no FATAL" "$?"

# (c) a newer file under test-resources or target does NOT stale the dist.
scenario c '2020-01-01 00:00:00'
mkdir -p "$R/c/src/fixtures/test-resources" "$R/c/src/module/target"
: > "$R/c/src/fixtures/test-resources/Sample.java"
: > "$R/c/src/module/target/Generated.java"
OUT_C=$("$FRESH" "$R/c/src" "$R/c/dist" 2>&1); RC_C=$?
[ "$RC_C" -eq 0 ]; check "(c) a newer file under test-resources or target exits 0" "$?"
printf '%s\n' "$OUT_C" | grep -qF 'FATAL'; [ "$?" -ne 0 ]; check "(c) it prints no FATAL" "$?"

# (d) a newer resource file under a folder named resources DOES stale the dist.
scenario d '2020-01-01 00:00:00'
mkdir -p "$R/d/src/module/src/main/resources"
: > "$R/d/src/module/src/main/resources/patterns.json"
OUT_D=$("$FRESH" "$R/d/src" "$R/d/dist" 2>&1); RC_D=$?
[ "$RC_D" -eq 2 ]; check "(d) a newer resource file under a resources folder exits 2" "$?"
printf '%s\n' "$OUT_D" | grep -qF 'FATAL: the dist is OLDER than the source'; check "(d) its output carries the FATAL text" "$?"

if [ "$FAILURES" -ne 0 ]; then
    echo "dist-freshness self-test: $FAILURES case(s) FAILED — the freshness check is not safe to run."
    exit 1
fi
say "dist-freshness self-test: all cases pass"
exit 0
