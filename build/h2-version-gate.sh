#!/usr/bin/env bash
# jawata-gate: H2 version
# THE DISTRIBUTION CARRIES H2 2.6.260 (audit F7): the dist's bundles/ folder must hold exactly one
# h2-*.jar and its version, read from the file name, must be 2.6.260. The source pom says the wanted
# version (build/pom.xml v.h2); this reads the dist, because the dist is what ships.
#
# Usage: build/h2-version-gate.sh <dist folder>
# Exit 0 = passed; otherwise a line naming the wanted and the found versions, exit 1.
set -uo pipefail

WANT="2.6.260"
DIST="${1:-}"

if [ -z "$DIST" ] || [ ! -d "$DIST/bundles" ]; then
    echo "H2 CHECK FAILED: no bundles folder under '${DIST:-<none>}' (wanted h2 $WANT)"
    exit 1
fi

shopt -s nullglob
JARS=( "$DIST"/bundles/h2-*.jar )
if [ "${#JARS[@]}" -ne 1 ]; then
    echo "H2 CHECK FAILED: wanted exactly one h2-*.jar in $DIST/bundles, found ${#JARS[@]} (wanted h2 $WANT)"
    exit 1
fi

NAME="$(basename "${JARS[0]}")"
FOUND="${NAME#h2-}"
FOUND="${FOUND%.jar}"
if [ "$FOUND" != "$WANT" ]; then
    echo "H2 CHECK FAILED: wanted h2 $WANT, found h2 $FOUND ($NAME)"
    exit 1
fi

echo "H2 CHECK PASSED: h2 $WANT ($NAME)"
exit 0
