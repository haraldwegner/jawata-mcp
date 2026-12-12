#!/usr/bin/env bash
# Pins the argument resolution of build/28k-e2e.sh (C1rep-4): a relative dist argument must become
# an absolute path, a dist argument that is not a folder must stay as typed.
# Reads the real lines of the script (DIST= through JAR=), starts no resident and no java.
# Usage:  bash build/28k-e2e-relative-dist-test.sh     exit 0 = ok, exit 1 = FAIL <what>

set -uo pipefail

REPO="$(cd "$(dirname "$0")/.." && pwd)"
SCRIPT="$REPO/build/28k-e2e.sh"

fail() { echo "FAIL $*"; exit 1; }

[ -f "$SCRIPT" ] || fail "no script at $SCRIPT"

# (a) the block under test is the real one, and it is not empty
BLOCK="$(sed -n '/^DIST=/,/^JAR=/p' "$SCRIPT")"
[ -n "$BLOCK" ] || fail "(a) the extracted block is empty: no DIST= ... JAR= lines in $SCRIPT"

SCRATCH="$(mktemp -d)"
trap 'rm -rf "$SCRATCH"' EXIT
mkdir -p "$SCRATCH/dist" || fail "could not make the scratch dist folder"
: > "$SCRATCH/dist/jawata.jar" || fail "could not make the scratch jawata.jar"

# Runs the extracted lines with the given dist argument, in a subshell; prints DIST= and JAR=.
resolve() {
    (
        set -- "$1"
        ROOT="$REPO"
        eval "$BLOCK"
        printf 'DIST=%s\nJAR=%s\n' "$DIST" "$JAR"
    )
}

# The relative path of the scratch dist folder, from its parent; the test runs from that parent.
cd "$SCRATCH" || fail "could not cd to the scratch folder"
out="$(resolve dist)"
got_dist="$(printf '%s\n' "$out" | sed -n 's/^DIST=//p')"
got_jar="$(printf '%s\n' "$out" | sed -n 's/^JAR=//p')"

# (b) an existing dist folder given relatively becomes an absolute path, and JAR names an existing file
case "$got_dist" in
    /*) ;;
    *) fail "(b) DIST is not absolute: '$got_dist' (relative argument 'dist' was used as given)" ;;
esac
[ -f "$got_jar" ] || fail "(b) JAR does not name an existing file: '$got_jar'"

# (c) a dist argument that is not a folder stays as typed, so the 'no artifact' message names it
missing="no-such-folder-xyz"
out2="$(resolve "$missing")"
got_dist2="$(printf '%s\n' "$out2" | sed -n 's/^DIST=//p')"
[ "$got_dist2" = "$missing" ] || fail "(c) DIST for a missing folder is '$got_dist2', expected '$missing'"

echo "ok"
exit 0
