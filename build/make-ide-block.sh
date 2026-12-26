#!/usr/bin/env bash
# Writes the `ide` key of a version file (28l S13): the jawata-ide version, its source tag, and for
# each platform the file address and sha256. The other keys stay as they are, and an existing `ide`
# key is replaced. Usage: make-ide-block.sh <version file> <jawata-ide version> <source tag address>
# <platform>=<file address>=<sha256> [...]. Refuses, writing nothing, when an argument is wrong.
# Uses only bash, sed, grep, printf and tr. The output is written beside the target and moved over it.
set -uo pipefail

die() {
    echo "make-ide-block: $*" >&2
    exit 1
}

if [ "$#" -lt 4 ]; then
    die "usage: make-ide-block.sh <version file> <jawata-ide version> <source tag address> <platform>=<file address>=<sha256> [...]"
fi
TARGET="$1"
VERSION="$2"
TAG="$3"
shift 3

[ -f "$TARGET" ] || die "version file not found: $TARGET"
case "$TAG" in
    https://*) ;;
    *) die "source tag address must start with https://: $TAG" ;;
esac

platforms=()
urls=()
shas=()
for arg in "$@"; do
    p="${arg%%=*}"
    rest="${arg#*=}"
    sha="${rest##*=}"
    url="${rest%=*}"
    case "$p" in
        linux-x64 | macos-arm64 | macos-x64 | windows-x64) ;;
        *) die "platform not one of linux-x64, macos-arm64, macos-x64, windows-x64: $p" ;;
    esac
    case "$url" in
        https://*) ;;
        *) die "file address must start with https://: $url" ;;
    esac
    printf '%s' "$sha" | grep -Eq '^[0-9a-fA-F]{64}$' || die "sha256 must be exactly 64 hex characters, for $p"
    platforms+=("$p")
    urls+=("$url")
    shas+=("$sha")
done

# The lines of the file before its `ide` key, or before its closing brace when it has none.
head=()
cut=0
while IFS= read -r line || [ -n "$line" ]; do
    if [ "$line" = '  "ide": {' ]; then
        cut=1
        break
    fi
    head+=("$line")
done < "$TARGET"
if [ "$cut" -eq 0 ]; then
    n=${#head[@]}
    if [ "$n" -gt 0 ] && [ "${head[n - 1]}" = "}" ]; then
        head=("${head[@]:0:n-1}")
    fi
fi
n=${#head[@]}
if [ "$n" -gt 0 ]; then
    case "${head[n - 1]}" in
        *,) ;;
        *) head[n - 1]="${head[n - 1]}," ;;
    esac
fi

TMP="$TARGET.tmp.$$"
last=$((${#platforms[@]} - 1))
{
    for l in "${head[@]}"; do
        printf '%s\n' "$l"
    done
    printf '  "ide": {\n'
    printf '    "version": "%s",\n' "$VERSION"
    printf '    "sourceTag": "%s",\n' "$TAG"
    printf '    "files": {\n'
    for i in "${!platforms[@]}"; do
        sep=","
        [ "$i" -eq "$last" ] && sep=""
        printf '      "%s": {\n        "url": "%s",\n        "sha256": "%s"\n      }%s\n' \
            "${platforms[i]}" "${urls[i]}" "${shas[i]}" "$sep"
    done
    printf '    }\n  }\n}\n'
} > "$TMP" || {
    rm -f "$TMP"
    die "could not write $TMP"
}
mv -f "$TMP" "$TARGET"
