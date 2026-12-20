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
set -uo pipefail
if [ "$#" -ne 1 ] || [ ! -f "$1" ]; then
    echo "usage: run-classlist.sh <class list file: one fully qualified test class per line>" >&2
    exit 64
fi
HERE="$(cd "$(dirname "$0")" && pwd)"
ROOT="${RUN_CLASS_ROOT:-$(cd "$HERE/.." && pwd)}"
DIST="${RUN_CLASS_DIST:-$ROOT/build/dist/target/dist}"
FIXTURES="${RUN_CLASS_FIXTURES:-$ROOT/org.jawata.core.tests/test-resources/sample-projects}"

bash "$HERE/dist-freshness.sh" "$ROOT" "$DIST" || exit 2

java ${JVM_OPTS:--Xmx3g} -Djawata.test.fixtures="$FIXTURES" -Djawata.bundle.pools.machine=off -Djawata.test.classlist="$1" -jar "$DIST/jawata.jar" -runTests
exit $?
