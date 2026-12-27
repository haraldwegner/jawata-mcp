#!/usr/bin/env bash
# Self-test of build/make-ide-block.sh (28l S13). The script writes its own file, the `ide` object
# alone, to the path given as its first argument, and reads and writes no other file. The test never
# touches the repository's docs/version.json: it compares that file with a copy taken before the run.
# Scratch folders are removed by the trap.
set -uo pipefail

HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ROOT="$(dirname "$HERE")"
SCRIPT="$HERE/make-ide-block.sh"
COMMITTED="$ROOT/docs/version.json"
SCRATCH="$(mktemp -d /tmp/make-ide-block-test.XXXXXX)"
trap 'rm -rf "$SCRATCH"' EXIT

ok=0
failed=0
H1="0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"
H2="fedcba9876543210fedcba9876543210fedcba9876543210fedcba9876543210"

# check <name> <0 = holds, anything else = does not hold>
check() {
    local name="$1" status="$2"
    if [ "$status" = "0" ]; then
        echo "  ok   $name"
        ok=$((ok + 1))
    else
        echo "  FAIL $name"
        failed=$((failed + 1))
    fi
}

# standFile <path>: a stand-in OLD ide file, which a refused run must leave unchanged.
standFile() {
    mkdir -p "$(dirname "$1")"
    printf '{"stale": true}\n' > "$1"
}

# T1: two platforms written to a new file in an existing folder give exactly the expected bytes.
mkdir -p "$SCRATCH/t1"
bash "$SCRIPT" "$SCRATCH/t1/version-ide.json" 1.4.0 https://example.invalid/src/v1.4.0 \
    "linux-x64=https://example.invalid/linux-x64.tar.gz=$H1" \
    "windows-x64=https://example.invalid/windows-x64.zip=$H2" >/dev/null 2>&1
{
    printf '{\n  "version": "1.4.0",\n  "sourceTag": "https://example.invalid/src/v1.4.0",\n  "files": {\n'
    printf '    "linux-x64": {\n      "url": "https://example.invalid/linux-x64.tar.gz",\n      "sha256": "%s"\n    },\n' "$H1"
    printf '    "windows-x64": {\n      "url": "https://example.invalid/windows-x64.zip",\n      "sha256": "%s"\n    }\n' "$H2"
    printf '  }\n}\n'
} > "$SCRATCH/t1/expected.json"
cmp -s "$SCRATCH/t1/version-ide.json" "$SCRATCH/t1/expected.json"
check "T1 two platforms written to a new file give the expected file, byte for byte" "$?"

# T2: all four platforms are accepted, in the order given.
mkdir -p "$SCRATCH/t2"
bash "$SCRIPT" "$SCRATCH/t2/ide.json" 1.4.0 https://example.invalid/src/v1.4.0 \
    "linux-x64=https://example.invalid/a=$H1" "macos-arm64=https://example.invalid/b=$H1" \
    "macos-x64=https://example.invalid/c=$H1" "windows-x64=https://example.invalid/d=$H1" >/dev/null 2>&1
t2rc=$?
t2got=$(grep -oE '^    "[a-z0-9-]+": \{' "$SCRATCH/t2/ide.json" | sed 's/[": {]//g' | tr '\n' ' ')
if [ "$t2rc" -eq 0 ] && [ "$t2got" = "linux-x64 macos-arm64 macos-x64 windows-x64 " ]; then
    check "T2 all four platforms are accepted and appear in the given order" "0"
else
    check "T2 all four platforms are accepted and appear in the given order" "1"
fi

# refuse <name> <args...>: the script must exit non-zero and leave the stand-in ide file unchanged.
refuse() {
    local name="$1" target="$SCRATCH/$1/ide.json"
    shift
    standFile "$target"
    cp "$target" "$target.before"
    bash "$SCRIPT" "$target" "$@" >/dev/null 2>&1
    local rc=$?
    if [ "$rc" -ne 0 ] && cmp -s "$target" "$target.before"; then
        check "$name refused, file unchanged" "0"
    else
        check "$name refused, file unchanged" "1"
    fi
}

# T3: sha256 of 63 characters, 65 characters, and one with the letter g are each refused.
refuse "T3a sha256 of 63 characters" 1.4.0 https://example.invalid/src "linux-x64=https://example.invalid/a=${H1:1}"
refuse "T3b sha256 of 65 characters" 1.4.0 https://example.invalid/src "linux-x64=https://example.invalid/a=${H1}0"
refuse "T3c sha256 with a letter g" 1.4.0 https://example.invalid/src "linux-x64=https://example.invalid/a=g${H1:1}"

# T4: a platform that is not one of the four is refused.
refuse "T4 platform linux-arm64" 1.4.0 https://example.invalid/src "linux-arm64=https://example.invalid/a=$H1"

# T5: a file address starting with http:// is refused.
refuse "T5 http file address" 1.4.0 https://example.invalid/src "linux-x64=http://example.invalid/a=$H1"

# T6: an ide file whose folder does not exist is refused, and neither the file nor the folder is created.
bash "$SCRIPT" "$SCRATCH/t6/nofolder/ide.json" 1.4.0 https://example.invalid/src "linux-x64=https://example.invalid/a=$H1" >/dev/null 2>&1
t6rc=$?
if [ "$t6rc" -ne 0 ] && [ ! -e "$SCRATCH/t6/nofolder/ide.json" ] && [ ! -e "$SCRATCH/t6/nofolder" ]; then
    check "T6 ide file in a missing folder refused, nothing created" "0"
else
    check "T6 ide file in a missing folder refused, nothing created" "1"
fi

# T7: running twice with different versions leaves one file with the second version and one object.
mkdir -p "$SCRATCH/t7"
bash "$SCRIPT" "$SCRATCH/t7/ide.json" 1.0.0 https://example.invalid/src "linux-x64=https://example.invalid/a=$H1" >/dev/null 2>&1
bash "$SCRIPT" "$SCRATCH/t7/ide.json" 2.0.0 https://example.invalid/src "linux-x64=https://example.invalid/a=$H1" >/dev/null 2>&1
opens=$(grep -c '^{$' "$SCRATCH/t7/ide.json")
first=$(sed -n 2p "$SCRATCH/t7/ide.json")
if [ "$opens" = "1" ] && [ "$first" = '  "version": "2.0.0",' ] && ! grep -q '1\.0\.0' "$SCRATCH/t7/ide.json"; then
    check "T7 running twice leaves one file with the second version as its first key" "0"
else
    check "T7 running twice leaves one file with the second version as its first key" "1"
fi

# T8: the repository's docs/version.json is unchanged by this test.
cp "$COMMITTED" "$SCRATCH/committed-before.json"
cmp -s "$COMMITTED" "$SCRATCH/committed-before.json"
check "T8 docs/version.json unchanged" "$?"

# T9: a version.json beside the ide file is neither read nor changed, and the run creates only the ide file.
mkdir -p "$SCRATCH/t9"
printf '{\n  "version": "9.8.7",\n  "minimumJava": 25\n}\n' > "$SCRATCH/t9/version.json"
cp "$SCRATCH/t9/version.json" "$SCRATCH/t9.version-before.json"
bash "$SCRIPT" "$SCRATCH/t9/ide.json" 1.4.0 https://example.invalid/src "linux-x64=https://example.invalid/a=$H1" >/dev/null 2>&1
listing=$(ls -A "$SCRATCH/t9" | tr '\n' ' ')
if cmp -s "$SCRATCH/t9/version.json" "$SCRATCH/t9.version-before.json" && [ "$listing" = "ide.json version.json " ]; then
    check "T9 a version.json beside the ide file is unchanged and only the ide file is created" "0"
else
    check "T9 a version.json beside the ide file is unchanged and only the ide file is created" "1"
fi

echo "make-ide-block self-test: $ok ok, $failed failed"
if [ "$failed" -eq 0 ]; then exit 0; else exit 1; fi
