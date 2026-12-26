#!/usr/bin/env bash
# Class-list run on the in-framework runner: the dist's jawata.jar with -runTests, for the test classes
# named in ONE list file, run in one JVM in the order the file gives them. It is run-class.sh for a list.
# It refuses a stale dist by the same rule as the full suite: build/dist-freshness.sh, called before
# java starts, so the FATAL text is printed unchanged.
# The list file is read, never rewritten or deleted; nothing else is written.
#
# Usage: run-classlist.sh <class list file: one fully qualified test class per line>
#   e.g. run-classlist.sh /tmp/r11-La-tooling-list.txt
# Optional env: RUN_CLASS_ROOT, RUN_CLASS_DIST, RUN_CLASS_FIXTURES (defaults below), JVM_OPTS (default -Xmx3g).
# Exit: 64 and the usage line when the argument is not exactly one existing file; 2 and the FATAL lines when
# the dist is older than the source; otherwise java's exit status.
#
# Changed (the test JVM's search path): the JVM no longer inherits the developer's PATH, so a test cannot
# find ~/.local/bin or the nvm folders. It runs as env PATH="$TEST_PATH" "$JAVA_BIN" with a stand-in folder
# under /tmp plus /usr/bin and /bin, made by build/test-path.sh (main's order: "The engine's suite launcher
# runs every test with a search path of a stand-in folder under /tmp plus the system folders, never the
# user's local bin folders"). The stand-in folder is removed when this script ends; the list file never is.
set -uo pipefail
if [ "$#" -ne 1 ] || [ ! -f "$1" ]; then
    echo "usage: run-classlist.sh <class list file: one fully qualified test class per line>" >&2
    exit 64
fi
HERE="$(cd "$(dirname "$0")" && pwd)"
ROOT="${RUN_CLASS_ROOT:-$(cd "$HERE/.." && pwd)}"
DIST="${RUN_CLASS_DIST:-$ROOT/build/dist/target/dist}"
FIXTURES="${RUN_CLASS_FIXTURES:-$ROOT/org.jawata.core.tests/test-resources/sample-projects}"
source "$HERE/test-path.sh"
JAVA_BIN="$(command -v java)"
[ -n "$JAVA_BIN" ] || { echo "run-classlist.sh: no java on PATH" >&2; exit 2; }

bash "$HERE/dist-freshness.sh" "$ROOT" "$DIST" || exit 2

jawata_test_path /tmp
trap 'rm -rf "$TEST_BIN"' EXIT
env PATH="$TEST_PATH" "$JAVA_BIN" $TEST_JVM_FLAGS ${JVM_OPTS:--Xmx3g} -Djawata.test.fixtures="$FIXTURES" -Djawata.bundle.pools.machine=off -Djawata.test.classlist="$1" -jar "$DIST/jawata.jar" -runTests
exit $?
