#!/usr/bin/env bash
# Self-test of build/make-version-file.sh (28l S11). It writes docs/version.json from the manifest of
# org.jawata.resident; build/bump-version.sh calls it. Scratch folders are removed by the trap.
set -uo pipefail

HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ROOT="$(dirname "$HERE")"
SCRIPT="$HERE/make-version-file.sh"
BUMP="$HERE/bump-version.sh"
MANIFEST="$ROOT/org.jawata.resident/META-INF/MANIFEST.MF"
COMMITTED="$ROOT/docs/version.json"
SCRATCH="$(mktemp -d /tmp/make-version-file-test.XXXXXX)"
trap 'rm -rf "$SCRATCH"' EXIT

ok=0
failed=0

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

# T1: the output for the repository's manifest is byte for byte the committed docs/version.json.
bash "$SCRIPT" "$MANIFEST" "$SCRATCH/gen.json" >/dev/null 2>&1
cmp -s "$SCRATCH/gen.json" "$COMMITTED"
check "T1 output for the repository manifest equals the committed docs/version.json" "$?"

# T2: the version of that output equals the Bundle-Version read from the manifest by grep and sed here.
want=$(grep -m1 '^Bundle-Version:' "$MANIFEST" | sed 's/^Bundle-Version:[[:space:]]*//; s/\r$//')
got=$(sed -n 's/^  "version": "\([^"]*\)",$/\1/p' "$SCRATCH/gen.json" 2>/dev/null | head -1)
[ -n "$want" ] && [ "$want" = "$got" ]
check "T2 version of the output equals the manifest's Bundle-Version ($want)" "$?"

# T3: a stand-in manifest with 9.8.7 and JavaSE-25 gives exactly the four lines of the format.
mkdir -p "$SCRATCH/t3"
printf 'Bundle-Version: 9.8.7\nBundle-RequiredExecutionEnvironment: JavaSE-25\n' > "$SCRATCH/t3/MANIFEST.MF"
bash "$SCRIPT" "$SCRATCH/t3/MANIFEST.MF" "$SCRATCH/t3/out.json" >/dev/null 2>&1
printf '{\n  "version": "9.8.7",\n  "minimumJava": 25\n}\n' > "$SCRATCH/t3/expected.json"
cmp -s "$SCRATCH/t3/out.json" "$SCRATCH/t3/expected.json"
check "T3 stand-in 9.8.7 and JavaSE-25 gives the four lines and no other field" "$?"

# T4: a manifest without the execution environment line exits non-zero, writes no output and names the line.
mkdir -p "$SCRATCH/t4"
printf 'Bundle-Version: 9.8.7\n' > "$SCRATCH/t4/MANIFEST.MF"
err=$(bash "$SCRIPT" "$SCRATCH/t4/MANIFEST.MF" "$SCRATCH/t4/out.json" 2>&1 >/dev/null)
rc=$?
if [ "$rc" -ne 0 ] && [ ! -e "$SCRATCH/t4/out.json" ] && [[ "$err" == *Bundle-RequiredExecutionEnvironment* ]]; then
    check "T4 missing environment line: non-zero exit, no output file, stderr names the line" "0"
else
    check "T4 missing environment line: non-zero exit, no output file, stderr names the line" "1"
fi

# T5: the script holds no standalone 21 (the number comes from the manifest only).
if [ -f "$SCRIPT" ] && ! grep -qE '(^|[^0-9])21([^0-9]|$)' "$SCRIPT"; then
    check "T5 make-version-file.sh contains no standalone 21" "0"
else
    check "T5 make-version-file.sh contains no standalone 21" "1"
fi

# T6: bump-version.sh run in a scratch repository with a root pom and a resident manifest rewrites
# docs/version.json to the new version, minimumJava 21 read from the manifest, and exits 0.
R="$SCRATCH/t6"
mkdir -p "$R/org.jawata.resident/META-INF" "$R/docs"
cat > "$R/pom.xml" <<'EOF'
<project>
  <version>1.2.3</version>
</project>
EOF
printf 'Bundle-Version: 1.2.3\nBundle-RequiredExecutionEnvironment: JavaSE-21\n' > "$R/org.jawata.resident/META-INF/MANIFEST.MF"
bash "$SCRIPT" "$R/org.jawata.resident/META-INF/MANIFEST.MF" "$R/docs/version.json" >/dev/null 2>&1
(
    cd "$R" && git init -q && git add -A && git -c user.name=test -c user.email=test@example.invalid commit -qm init
) >/dev/null 2>&1
(cd "$R" && bash "$BUMP" 1.2.4 >/dev/null 2>&1)
t6rc=$?
t6ok=1
if [ "$t6rc" -eq 0 ] && grep -qx '  "version": "1.2.4",' "$R/docs/version.json" 2>/dev/null && grep -qx '  "minimumJava": 21' "$R/docs/version.json" 2>/dev/null; then
    t6ok=0
fi
check "T6 bump to 1.2.4 rewrites docs/version.json with version 1.2.4 and minimumJava 21, exit 0" "$t6ok"

# T7: a manifest with carriage return and line feed gives the same output as one with line feeds only.
mkdir -p "$SCRATCH/t7"
printf 'Bundle-Version: 9.8.7\r\nBundle-RequiredExecutionEnvironment: JavaSE-25\r\n' > "$SCRATCH/t7/crlf.MF"
printf 'Bundle-Version: 9.8.7\nBundle-RequiredExecutionEnvironment: JavaSE-25\n' > "$SCRATCH/t7/lf.MF"
bash "$SCRIPT" "$SCRATCH/t7/crlf.MF" "$SCRATCH/t7/crlf.json" >/dev/null 2>&1
bash "$SCRIPT" "$SCRATCH/t7/lf.MF" "$SCRATCH/t7/lf.json" >/dev/null 2>&1
cmp -s "$SCRATCH/t7/crlf.json" "$SCRATCH/t7/lf.json" && [ -s "$SCRATCH/t7/lf.json" ]
check "T7 CRLF manifest gives the same output as the LF manifest" "$?"

# T8: rewritten to the one-writer rule (28l-arch-17). The ide block now comes from the file version-ide.json
# beside the output, not from an ide key the output file already holds. Same stand-in manifest (9.8.7 and
# JavaSE-25), same ide block text (version 0.1.0, one linux-x64 file, a sha256 of 64 letters c); the block is
# delivered as a pretty object in version-ide.json, and the output file does not exist before the run.
mkdir -p "$SCRATCH/t8"
printf 'Bundle-Version: 9.8.7\nBundle-RequiredExecutionEnvironment: JavaSE-25\n' > "$SCRATCH/t8/MANIFEST.MF"
SHA8=$(printf 'c%.0s' $(seq 1 64))
cat > "$SCRATCH/t8/ide-block.txt" <<EOF
  "ide": {
    "version": "0.1.0",
    "files": {
      "linux-x64": {
        "url": "https://example.invalid/ide-linux-x64.tar.gz",
        "sha256": "$SHA8"
      }
    }
  }
EOF
cat > "$SCRATCH/t8/version-ide.json" <<EOF
{
  "version": "0.1.0",
  "files": {
    "linux-x64": {
      "url": "https://example.invalid/ide-linux-x64.tar.gz",
      "sha256": "$SHA8"
    }
  }
}
EOF
bash "$SCRIPT" "$SCRATCH/t8/MANIFEST.MF" "$SCRATCH/t8/out.json" >/dev/null 2>&1
{
    printf '{\n  "version": "9.8.7",\n  "minimumJava": 25,\n'
    cat "$SCRATCH/t8/ide-block.txt"
    printf '}\n'
} > "$SCRATCH/t8/expected.json"
cmp -s "$SCRATCH/t8/out.json" "$SCRATCH/t8/expected.json"
check "T8 ide block comes from version-ide.json beside the output; version 9.8.7 and minimumJava 25 from the manifest" "$?"

# T9: a version-ide.json holding one line gives that line as the ide value, after minimumJava.
mkdir -p "$SCRATCH/t9"
printf 'Bundle-Version: 9.8.7\nBundle-RequiredExecutionEnvironment: JavaSE-25\n' > "$SCRATCH/t9/MANIFEST.MF"
printf '%s\n' '{"version": "1.0.0", "sourceTag": "https://example.invalid/t"}' > "$SCRATCH/t9/version-ide.json"
bash "$SCRIPT" "$SCRATCH/t9/MANIFEST.MF" "$SCRATCH/t9/out.json" >/dev/null 2>&1
printf '{\n  "version": "9.8.7",\n  "minimumJava": 25,\n  "ide": {"version": "1.0.0", "sourceTag": "https://example.invalid/t"}\n}\n' > "$SCRATCH/t9/expected.json"
cmp -s "$SCRATCH/t9/out.json" "$SCRATCH/t9/expected.json"
check "T9 one-line version-ide.json gives the ide line after minimumJava, prefixed with two spaces and \"ide\": " "$?"

# T10: an old output file on one line with an ide key, and no version-ide.json: the output is the plain four lines.
mkdir -p "$SCRATCH/t10"
printf 'Bundle-Version: 9.8.7\nBundle-RequiredExecutionEnvironment: JavaSE-25\n' > "$SCRATCH/t10/MANIFEST.MF"
printf '%s\n' '{"version":"1.0.0","minimumJava":17,"ide":{"version":"0.1.0"}}' > "$SCRATCH/t10/out.json"
bash "$SCRIPT" "$SCRATCH/t10/MANIFEST.MF" "$SCRATCH/t10/out.json" >/dev/null 2>&1
printf '{\n  "version": "9.8.7",\n  "minimumJava": 25\n}\n' > "$SCRATCH/t10/expected.json"
cmp -s "$SCRATCH/t10/out.json" "$SCRATCH/t10/expected.json"
check "T10 old one-line output with an ide key and no version-ide.json: plain four lines, no ide key" "$?"

# T11: an old output whose ide key is not last, and a version-ide.json on one line: the output has the new ide
# value as its last key, exactly one ide key, and the old 0.1.0 nowhere.
mkdir -p "$SCRATCH/t11"
printf 'Bundle-Version: 9.8.7\nBundle-RequiredExecutionEnvironment: JavaSE-25\n' > "$SCRATCH/t11/MANIFEST.MF"
printf '{\n  "version": "1.0.0",\n  "ide": {\n    "version": "0.1.0"\n  },\n  "minimumJava": 17\n}\n' > "$SCRATCH/t11/out.json"
printf '%s\n' '{"version": "2.0.0"}' > "$SCRATCH/t11/version-ide.json"
bash "$SCRIPT" "$SCRATCH/t11/MANIFEST.MF" "$SCRATCH/t11/out.json" >/dev/null 2>&1
printf '{\n  "version": "9.8.7",\n  "minimumJava": 25,\n  "ide": {"version": "2.0.0"}\n}\n' > "$SCRATCH/t11/expected.json"
cmp -s "$SCRATCH/t11/out.json" "$SCRATCH/t11/expected.json"
check "T11 ide key not last in the old output: one ide key from version-ide.json, last, and no 0.1.0" "$?"

# T12: a version-ide.json that is not an object: exit non-zero, no output file, no temp file, stderr names it.
mkdir -p "$SCRATCH/t12"
printf 'Bundle-Version: 9.8.7\nBundle-RequiredExecutionEnvironment: JavaSE-25\n' > "$SCRATCH/t12/MANIFEST.MF"
printf '%s\n' '[1]' > "$SCRATCH/t12/version-ide.json"
err=$(bash "$SCRIPT" "$SCRATCH/t12/MANIFEST.MF" "$SCRATCH/t12/out.json" 2>&1 >/dev/null)
rc=$?
leftover=$(ls -A "$SCRATCH/t12" | grep -c '\.tmp')
if [ "$rc" -ne 0 ] && [ ! -e "$SCRATCH/t12/out.json" ] && [ "$leftover" -eq 0 ] && [[ "$err" == *version-ide.json* ]]; then
    check "T12 unusable version-ide.json: non-zero exit, no output or temp file, stderr names version-ide.json" "0"
else
    check "T12 unusable version-ide.json: non-zero exit, no output or temp file, stderr names version-ide.json" "1"
fi

echo "make-version-file self-test: $ok ok, $failed failed"
if [ "$failed" -eq 0 ]; then exit 0; else exit 1; fi
