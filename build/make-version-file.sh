#!/usr/bin/env bash
# make-version-file.sh <manifest path> <output path>
#
# 28l S11, rewritten to the one-writer rule (28l-arch-17). Reads from the manifest of org.jawata.resident
# (META-INF/MANIFEST.MF):
#   Bundle-Version: <x.y.z>                        -> "version"
#   Bundle-RequiredExecutionEnvironment: JavaSE-<n> -> "minimumJava" (the integer n)
# and writes the output as these lines, each ended by a line feed:
#   {
#     "version": "<x.y.z>",
#     "minimumJava": <n>
#   }
# When the file version-ide.json lies beside the output (<dirname of OUTPUT>/version-ide.json), its lines
# follow minimumJava as the value of an "ide" key: carriage returns are removed, trailing blank lines are
# dropped, the first line gets the prefix '  "ide": ' and every later line the prefix of two spaces. The
# old output file is never read for an ide key. When version-ide.json is absent the output has the four
# lines only. When it is present but empty, or its first non-blank character is not '{', or its last
# non-blank character is not '}', nothing is written and the script exits 2 naming version-ide.json.
# The output is written to a temporary file beside it and moved over it. Nothing is written here by hand:
# both values come from the manifest; build/make-ide-block.sh writes version-ide.json, not this script.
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

# The ide block comes only from version-ide.json beside the output; the old output is never read for it.
# Its lines are taken as the header comment says; an unusable file refuses the whole run (exit 2, nothing written).
ide_file="$(dirname "$OUTPUT")/version-ide.json"
have_ide=0
ide_block=""
if [ -e "$ide_file" ]; then
    if ! ide_block=$(tr -d '\r' < "$ide_file" | awk '
        { lines[++n] = $0 }
        END {
            while (n > 0 && lines[n] ~ /^[ \t]*$/) n--
            f = 1
            while (f <= n && lines[f] ~ /^[ \t]*$/) f++
            if (f > n) exit 3
            first = lines[f]; sub(/^[ \t]+/, "", first)
            if (substr(first, 1, 1) != "{") exit 3
            last = lines[n]; sub(/[ \t]+$/, "", last)
            if (substr(last, length(last), 1) != "}") exit 3
            for (i = f; i <= n; i++) {
                if (i == f) print "  \"ide\": " first
                else print "  " lines[i]
            }
        }
    '); then
        echo "make-version-file: $ide_file is not usable: it must hold a JSON object (first character '{', last '}')" >&2
        exit 2
    fi
    have_ide=1
fi

mkdir -p "$(dirname "$OUTPUT")" || exit 2
tmp="$OUTPUT.tmp.$$"
{
    printf '{\n'
    printf '  "version": "%s",\n' "$version"
    if [ "$have_ide" -eq 1 ]; then
        printf '  "minimumJava": %s,\n' "$minimum"
        printf '%s\n' "$ide_block"
    else
        printf '  "minimumJava": %s\n' "$minimum"
    fi
    printf '}\n'
} > "$tmp" || { rm -f "$tmp"; exit 2; }
mv "$tmp" "$OUTPUT" || { rm -f "$tmp"; exit 2; }
exit 0
