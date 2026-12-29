#!/usr/bin/env bash
# Self-test of build/skipped-names.sh (C2f F12): the suite log names the skipped tests.
# Stand-in shard logs under a temp folder, removed at the end. Last line: "<n> ok, <m> failed";
# exit 0 when none failed.
set -u

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
SCRIPT="$ROOT/build/skipped-names.sh"
TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT

ok=0
failed=0
check() {
    if [ "$2" = "yes" ]; then
        ok=$((ok + 1)); echo "ok   $1"
    else
        failed=$((failed + 1)); echo "FAIL $1"
    fi
}

mkdir -p "$TMP/one" "$TMP/two" "$TMP/none"
printf '[  1/1     0s] SomeTest\n        ~~ SKIPPED org.x.FooTest#bar(): needs a tools folder\n' > "$TMP/one/shard-1.log"
printf '        ~~ SKIPPED org.x.FooTest#a(): r1\n' > "$TMP/two/shard-1.log"
printf '        ~~ SKIPPED org.x.BarTest#b(): r2\n' > "$TMP/two/shard-2.log"
printf 'nothing skipped here\n' > "$TMP/none/shard-1.log"

# clause 1: one stand-in log with one skipped line prints its name and counts 1
out="$(bash "$SCRIPT" "$TMP/one/shard-*.log" 2>&1)"; code=$?
case "$out" in *"~~ SKIPPED org.x.FooTest#bar(): needs a tools folder"*) c=yes ;; *) c=no ;; esac
check "one skipped line prints its name" "$c"
case "$out" in *"SKIPPED-TESTS 1"*) c=yes ;; *) c=no ;; esac
check "one skipped line counts 1" "$c"
check "the script exits 0" "$([ "$code" -eq 0 ] && echo yes || echo no)"

# clause 2: two logs with one skipped line each print both names and count 2
out="$(bash "$SCRIPT" "$TMP/two/shard-*.log" 2>&1)"
case "$out" in *"org.x.FooTest#a(): r1"*) c=yes ;; *) c=no ;; esac
check "two logs: first name printed" "$c"
case "$out" in *"org.x.BarTest#b(): r2"*) c=yes ;; *) c=no ;; esac
check "two logs: second name printed" "$c"
case "$out" in *"SKIPPED-TESTS 2"*) c=yes ;; *) c=no ;; esac
check "two logs count 2" "$c"

# clause 3: a log with no skipped line prints SKIPPED-TESTS 0
out="$(bash "$SCRIPT" "$TMP/none/shard-*.log" 2>&1)"; code=$?
case "$out" in *"SKIPPED-TESTS 0"*) c=yes ;; *) c=no ;; esac
check "no skipped line counts 0" "$c"
check "no skipped line exits 0" "$([ "$code" -eq 0 ] && echo yes || echo no)"

# clause 4: run-suite.sh calls the script on the shard logs on a line after the SHARDED-SUITE echo
RS="$ROOT/build/run-suite.sh"
sline="$(grep -n '^echo "SHARDED-SUITE ' "$RS" | head -1 | cut -d: -f1)"
cline="$(grep -n 'skipped-names.sh' "$RS" | grep -v ':#' | head -1 | cut -d: -f1)"
check "run-suite.sh calls skipped-names.sh after the SHARDED-SUITE line" \
    "$([ -n "$sline" ] && [ -n "$cline" ] && [ "$cline" -gt "$sline" ] && echo yes || echo no)"

# clause 5: the SHARDED-SUITE echo line is unchanged from a0194840
old="$(git -C "$ROOT" show a0194840:build/run-suite.sh 2>/dev/null | grep '^echo "SHARDED-SUITE ' | head -1)"
new="$(grep '^echo "SHARDED-SUITE ' "$RS" | head -1)"
check "the SHARDED-SUITE echo line is unchanged from a0194840" \
    "$([ -n "$old" ] && [ "$old" = "$new" ] && echo yes || echo no)"

echo "$ok ok, $failed failed"
[ "$failed" -eq 0 ]
