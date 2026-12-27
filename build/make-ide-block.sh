#!/usr/bin/env bash
# Writes the jawata-ide block (28l S13) as its own file: the `ide` object alone, with the jawata-ide
# version, its source tag, and for each platform the file address and sha256. The file is written
# whole, so an existing one is replaced, and no other file is read or written: build/make-version-file.sh
# is the only writer of docs/version.json. Usage: make-ide-block.sh <ide file> <jawata-ide version>
# <source tag address> <platform>=<file address>=<sha256> [...]. Refuses, writing nothing, when an
# argument is wrong or the folder of the ide file does not exist.
# Uses only bash, grep and printf. The output is written beside the ide file and moved over it.
set -uo pipefail

die() {
    echo "make-ide-block: $*" >&2
    exit 1
}

if [ "$#" -lt 4 ]; then
    die "usage: make-ide-block.sh <ide file> <jawata-ide version> <source tag address> <platform>=<file address>=<sha256> [...]"
fi
TARGET="$1"
VERSION="$2"
TAG="$3"
shift 3

[ -d "$(dirname "$TARGET")" ] || die "folder of the ide file does not exist: $(dirname "$TARGET")"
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

TMP="$TARGET.tmp.$$"
last=$((${#platforms[@]} - 1))
{
    printf '{\n'
    printf '  "version": "%s",\n' "$VERSION"
    printf '  "sourceTag": "%s",\n' "$TAG"
    printf '  "files": {\n'
    for i in "${!platforms[@]}"; do
        sep=","
        [ "$i" -eq "$last" ] && sep=""
        printf '    "%s": {\n      "url": "%s",\n      "sha256": "%s"\n    }%s\n' \
            "${platforms[i]}" "${urls[i]}" "${shas[i]}" "$sep"
    done
    printf '  }\n}\n'
} > "$TMP" || {
    rm -f "$TMP"
    die "could not write $TMP"
}
mv -f "$TMP" "$TARGET"
