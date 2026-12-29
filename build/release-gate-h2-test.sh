#!/usr/bin/env bash
# Self-test for build/h2-version-gate.sh and its step in build/release-gate.sh (audit F7).
# Drives the REAL gate script on stand-in dists (folders with bundles/<jar> as empty files).
# Usage: build/release-gate-h2-test.sh [--quiet]
set -uo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
GATE="$ROOT/build/h2-version-gate.sh"
RELEASE="$ROOT/build/release-gate.sh"
QUIET=0; [ "${1:-}" = "--quiet" ] && QUIET=1
FAILURES=0
PASSES=0
WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT

# make_dist <name> <jar name>... : a stand-in dist whose bundles/ holds the given jars
make_dist() {
    local name="$1"; shift
    local d="$WORK/$name"
    mkdir -p "$d/bundles"
    local j
    for j in "$@"; do : > "$d/bundles/$j"; done
    echo "$d"
}

# expect <name> <wanted-exit> <wanted-substring-or--> <dist folder>
expect() {
    local name="$1" want="$2" needle="$3"; shift 3
    local out rc
    out="$("$GATE" "$@" 2>&1)"; rc=$?
    if [ "$rc" -ne "$want" ]; then
        echo "  FAIL $name: exit $rc, wanted $want"; echo "    output: $out"
        FAILURES=$((FAILURES + 1)); return
    fi
    if [ "$needle" != "-" ] && [[ "$out" != *"$needle"* ]]; then
        echo "  FAIL $name: output does not contain '$needle'"; echo "    output: $out"
        FAILURES=$((FAILURES + 1)); return
    fi
    PASSES=$((PASSES + 1))
    [ "$QUIET" -eq 1 ] || echo "  ok   $name"
}

[ "$QUIET" -eq 1 ] || echo "H2 version gate self-test:"

expect "the wanted H2 2.6.260 passes" 0 - "$(make_dist good h2-2.6.260.jar)"
expect "H2 2.2.224 fails and names both versions" 1 "wanted h2 2.6.260, found h2 2.2.224" \
    "$(make_dist old h2-2.2.224.jar)"
expect "a dist with no h2 jar fails" 1 "found 0" "$(make_dist none other-1.0.jar)"
expect "a dist with two h2 jars fails" 1 "found 2" \
    "$(make_dist two h2-2.6.260.jar h2-2.2.224.jar)"
expect "a dist with no bundles folder fails" 1 "no bundles folder" "$WORK/absent"

# The step is in the release gate, after the clean install, and it reads the built dist.
if grep -qF 'build/h2-version-gate.sh "$DIST"' "$RELEASE"; then
    PASSES=$((PASSES + 1))
    [ "$QUIET" -eq 1 ] || echo "  ok   release-gate.sh calls the check with \"\$DIST\""
else
    echo "  FAIL release-gate.sh does not call build/h2-version-gate.sh with \"\$DIST\""
    FAILURES=$((FAILURES + 1))
fi

echo "$PASSES ok, $FAILURES failed"
[ "$FAILURES" -eq 0 ]
