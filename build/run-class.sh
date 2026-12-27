#!/usr/bin/env bash
# Single-class run on the in-framework runner: the dist's jawata.jar with -runTests, for ONE test class.
# It refuses a stale dist by the same rule as the full suite: build/dist-freshness.sh, called before
# java starts, so the FATAL text is printed unchanged. That check covers the WHOLE source tree against
# the oldest org.jawata.* jar of the dist, not only the source of the class given.
#
# Usage: run-class.sh <fully qualified test class>
#   e.g. run-class.sh org.jawata.mcp.tools.HireToolPublishesItsStepsRuleTest
# Optional env: RUN_CLASS_ROOT, RUN_CLASS_DIST, RUN_CLASS_FIXTURES (defaults below), JVM_OPTS (default -Xmx3g).
# Exit: 2 and the FATAL lines when the dist is older than the source; otherwise java's exit status.
#
# Changed (the test JVM's search path): the JVM no longer inherits the developer's PATH, so a test cannot
# find ~/.local/bin or the nvm folders. It runs as env PATH="$TEST_PATH" "$JAVA_BIN" with a stand-in folder
# under /tmp plus /usr/bin and /bin, made by build/test-path.sh (main's order: "The engine's suite launcher
# runs every test with a search path of a stand-in folder under /tmp plus the system folders, never the
# user's local bin folders"). The stand-in folder is removed when this script ends.
set -uo pipefail
if [ "$#" -ne 1 ]; then
    echo "usage: run-class.sh <fully qualified test class>" >&2
    exit 64
fi
HERE="$(cd "$(dirname "$0")" && pwd)"
ROOT="${RUN_CLASS_ROOT:-$(cd "$HERE/.." && pwd)}"
DIST="${RUN_CLASS_DIST:-$ROOT/build/dist/target/dist}"
FIXTURES="${RUN_CLASS_FIXTURES:-$ROOT/org.jawata.core.tests/test-resources/sample-projects}"
source "$HERE/test-path.sh"
JAVA_BIN="$(command -v java)"
[ -n "$JAVA_BIN" ] || { echo "run-class.sh: no java on PATH" >&2; exit 2; }

bash "$HERE/dist-freshness.sh" "$ROOT" "$DIST" || exit 2

CLASSLIST="$(mktemp)"
jawata_test_path /tmp
trap 'rm -f "$CLASSLIST"; rm -rf "$TEST_BIN"' EXIT
printf '%s\n' "$1" > "$CLASSLIST"
env PATH="$TEST_PATH" "$JAVA_BIN" $TEST_JVM_FLAGS ${JVM_OPTS:--Xmx3g} -Djawata.test.fixtures="$FIXTURES" -Djawata.bundle.pools.machine=off -Djawata.test.classlist="$CLASSLIST" -jar "$DIST/jawata.jar" -runTests
exit $?
