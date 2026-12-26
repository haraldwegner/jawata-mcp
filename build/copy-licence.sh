#!/usr/bin/env bash
# copy-licence.sh <source path> <output path>
#
# 28l S13. Copies the licence text byte for byte, for the download page (docs/LICENSE.txt is made
# from the repository LICENSE by this script). The copy goes to a temporary file beside the output
# and is moved over it, so a failed copy leaves no partial output. A missing source, or a wrong
# argument count, exits 2 with a message on stderr and writes nothing.
set -uo pipefail

if [ "$#" -ne 2 ]; then
    echo "copy-licence: usage: copy-licence.sh <source path> <output path>" >&2
    exit 2
fi
SOURCE="$1"
OUTPUT="$2"

if [ ! -f "$SOURCE" ]; then
    echo "copy-licence: source not found: $SOURCE" >&2
    exit 2
fi

TMP="${OUTPUT}.tmp.$$"
if ! cp "$SOURCE" "$TMP"; then
    rm -f "$TMP"
    echo "copy-licence: copy failed: $SOURCE" >&2
    exit 2
fi
if ! mv "$TMP" "$OUTPUT"; then
    rm -f "$TMP"
    echo "copy-licence: could not write $OUTPUT" >&2
    exit 2
fi
