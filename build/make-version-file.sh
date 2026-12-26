#!/usr/bin/env bash
# make-version-file.sh <manifest path> <output path>
#
# 28l S11. Reads from the manifest of org.jawata.resident (META-INF/MANIFEST.MF):
#   Bundle-Version: <x.y.z>                        -> "version"
#   Bundle-RequiredExecutionEnvironment: JavaSE-<n> -> "minimumJava" (the integer n)
# and writes the output as exactly four lines, each ended by a line feed:
#   {
#     "version": "<x.y.z>",
#     "minimumJava": <n>
#   }
# The output is written to a temporary file beside it and moved over it. Nothing is written here by hand:
# both values come from the manifest. An ide key that the output file already holds is kept after
# minimumJava, as it was (the block is copied from that file; no ide key in it means none is added).
# Called by build/bump-version.sh; self-test: build/make-version-file-test.sh.
set -uo pipefail

if [ "$#" -ne 2 ]; then
    echo "make-version-file: usage: make-version-file.sh <manifest path> <output path>" >&2
    exit 2
fi
MANIFEST="$1"
OUTPUT="$2"

if [ ! -f "$MANIFEST" ]; then
    echo "make-version-file: manifest not found: $MANIFEST" >&2
    exit 2
fi

# Read the manifest with carriage returns removed, so CRLF and LF manifests read the same.
version_line=$(tr -d '\r' < "$MANIFEST" | grep -m1 '^Bundle-Version:')
if [ -z "$version_line" ]; then
    echo "make-version-file: $MANIFEST has no Bundle-Version line" >&2
    exit 2
fi
version=$(printf '%s\n' "$version_line" | sed -n 's/^Bundle-Version:[[:space:]]*//p')
if ! printf '%s\n' "$version" | grep -qE '^[0-9]+\.[0-9]+\.[0-9]+$'; then
    echo "make-version-file: Bundle-Version in $MANIFEST is not three dot-separated numbers: $version" >&2
    exit 2
fi

env_line=$(tr -d '\r' < "$MANIFEST" | grep -m1 '^Bundle-RequiredExecutionEnvironment:')
if [ -z "$env_line" ]; then
    echo "make-version-file: $MANIFEST has no Bundle-RequiredExecutionEnvironment line" >&2
    exit 2
fi
minimum=$(printf '%s\n' "$env_line" | sed -n 's/^Bundle-RequiredExecutionEnvironment:[[:space:]]*JavaSE-\([0-9][0-9]*\)$/\1/p')
if [ -z "$minimum" ]; then
    echo "make-version-file: Bundle-RequiredExecutionEnvironment in $MANIFEST is not JavaSE-<integer>: $env_line" >&2
    exit 2
fi

# An ide key that the output file already holds is kept: its block is taken from that file. The block
# starts at the line of exactly two spaces and "ide":; when that line opens an object, it runs to the
# first line of exactly two spaces and a closing brace. A trailing comma is removed from its last line.
ide_block=""
if [ -f "$OUTPUT" ] && [ -r "$OUTPUT" ]; then
    ide_block=$(awk '
        /^  "ide":/ { print; if ($0 ~ /\{$/) { inblock = 1; next } exit }
        inblock { print; if ($0 ~ /^  }/) exit }
    ' "$OUTPUT" | sed '$ s/,$//')
fi

mkdir -p "$(dirname "$OUTPUT")" || exit 2
tmp="$OUTPUT.tmp.$$"
{
    printf '{\n'
    printf '  "version": "%s",\n' "$version"
    if [ -n "$ide_block" ]; then
        printf '  "minimumJava": %s,\n' "$minimum"
        printf '%s\n' "$ide_block"
    else
        printf '  "minimumJava": %s\n' "$minimum"
    fi
    printf '}\n'
} > "$tmp" || { rm -f "$tmp"; exit 2; }
mv "$tmp" "$OUTPUT" || { rm -f "$tmp"; exit 2; }
exit 0
