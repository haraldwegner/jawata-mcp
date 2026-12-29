#!/usr/bin/env bash
# Prints the skipped tests of the suite's shard logs (C2f F12): every line that carries
# "~~ SKIPPED " (written by the in-framework runner, see TestRunLines.skipped), once, in order,
# under the header "SKIPPED-TESTS <n>". Exit 0.
#
# usage: build/skipped-names.sh '<glob of shard logs>'   (the glob is quoted by the caller)
set -u

if [ "$#" -lt 1 ]; then
    echo "usage: skipped-names.sh '<glob of shard logs>'" >&2
    exit 64
fi

shopt -s nullglob
files=( $1 )
shopt -u nullglob

lines=""
if [ "${#files[@]}" -gt 0 ]; then
    lines="$(grep -h '~~ SKIPPED ' "${files[@]}" || true)"
fi

count=0
if [ -n "$lines" ]; then
    count="$(printf '%s\n' "$lines" | wc -l)"
    count="${count//[[:space:]]/}"
fi

echo "SKIPPED-TESTS $count"
if [ -n "$lines" ]; then
    printf '%s\n' "$lines"
fi
exit 0
