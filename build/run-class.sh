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
set -uo pipefail
if [ "$#" -ne 1 ]; then
    echo "usage: run-class.sh <fully qualified test class>" >&2
    exit 64
fi
HERE="$(cd "$(dirname "$0")" && pwd)"
ROOT="${RUN_CLASS_ROOT:-$(cd "$HERE/.." && pwd)}"
DIST="${RUN_CLASS_DIST:-$ROOT/build/dist/target/dist}"
FIXTURES="${RUN_CLASS_FIXTURES:-$ROOT/org.jawata.core.tests/test-resources/sample-projects}"

bash "$HERE/dist-freshness.sh" "$ROOT" "$DIST" || exit 2

CLASSLIST="$(mktemp)"
trap 'rm -f "$CLASSLIST"' EXIT
printf '%s\n' "$1" > "$CLASSLIST"
java ${JVM_OPTS:--Xmx3g} -Djawata.test.fixtures="$FIXTURES" -Djawata.bundle.pools.machine=off -Djawata.test.classlist="$CLASSLIST" -jar "$DIST/jawata.jar" -runTests
exit $?
