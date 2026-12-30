#!/usr/bin/env bash
# Self-test of start_resident's retry (R1.3 gate fix, defect 2). It cuts start_resident and stop_resident out of
# build/end-to-end-test.sh, so no copy of them lives here, and drives them with a stand-in java that is silent,
# answers, or exits, as each case's modes list says. Prints ok/FAIL per case; the last line is "<n> ok, <m> failed".
set -u
HERE="$(cd "$(dirname "$0")" && pwd)"
SCRIPT="${E2E_SCRIPT:-$HERE/end-to-end-test.sh}"
TMP="$(mktemp -d /tmp/start-retry-test.XXXXXX)"
BIN="$TMP/bin"
export BIN
mkdir -p "$BIN"
PASSES=0
FAILS=0

# The stand-in java: start number N reads line N of $BIN/modes ("silent", "answer" or "exit"; absent means silent).
# A silent start writes nothing and sleeps on; kill -3 prints a dump line into its log without killing it.
cat > "$BIN/java" <<'STANDIN'
#!/usr/bin/env bash
n=$(( $(cat "$BIN/count" 2>/dev/null || echo 0) + 1 ))
echo "$n" > "$BIN/count"
mode=$(sed -n "${n}p" "$BIN/modes" 2>/dev/null)
mode=${mode:-silent}
case "$mode" in
    exit) echo "stand-in exits at once" >&2; exit 1 ;;
    answer) echo READY ;;
esac
echo "$$" >> "$BIN/pids"
trap 'echo STAND-IN-THREAD-DUMP' QUIT
while true; do sleep 1; done
STANDIN
chmod +x "$BIN/java"

# The stand-in jcmd: answers "<pid> Thread.print" with the dump line the cases count.
cat > "$BIN/jcmd" <<'STANDJCMD'
#!/usr/bin/env bash
[ "${2:-}" = "Thread.print" ] && echo STAND-IN-THREAD-DUMP
exit 0
STANDJCMD
chmod +x "$BIN/jcmd"

# reap: kills every stand-in recorded in $BIN/pids, with its children (the sleep loop). The pids file stays, because
# the first case reads it after the case ends.
reap() {
    if [ -f "$BIN/pids" ]; then
        while read -r p; do pkill -P "$p" 2>/dev/null; kill "$p" 2>/dev/null; done < "$BIN/pids"
    fi
}

cleanup() {
    reap
    rm -rf "$TMP"
}
trap cleanup EXIT

expect() { # expect <name> <command...>
    local name="$1"; shift
    if "$@"; then echo "ok $name"; PASSES=$((PASSES + 1)); else echo "FAIL $name"; FAILS=$((FAILS + 1)); fi
}

# run_case <case> <mode lines...>: sources the two functions in a subshell and runs start_resident there.
# Sets RC (its exit status) and OUT (its output).
run_case() {
    local case_name="$1"; shift
    rm -rf "$BIN/count" "$BIN/pids"
    printf '%s\n' "$@" > "$BIN/modes"
    OUT="$TMP/out-$case_name.txt"
    (
        export PATH="$BIN:$PATH"
        WS="$TMP/ws-$case_name"; STORE="$TMP/store"; JAR="$TMP/jar"; PORT=1; TOKEN=t
        VECTOR=""; RESIDENT_PID=""; PASSED=0; FAILED=0; SEATS_BRAINS_FILE=""; START_WAIT_SECONDS=3
        mkdir -p "$WS" "$STORE"; : > "$JAR"
        call() { if grep -q READY "${LOG:-/dev/null}" 2>/dev/null; then echo '{"status":"ok"}'; fi; }
        eval "$(sed -n '/^start_resident() {/,/^}/p;/^stop_resident() {/,/^}/p' "$SCRIPT")"
        start_resident -Djawata.test.stand=in
    ) > "$OUT" 2>&1
    RC=$?
    reap
}

starts() { [ "$(cat "$BIN/count" 2>/dev/null)" = "$1" ]; }
dumps_at_least() { [ "$(grep -c STAND-IN-THREAD-DUMP "$OUT")" -ge "$1" ]; }
no_dump() { ! grep -q STAND-IN-THREAD-DUMP "$OUT"; }
has() { grep -q -- "$1" "$OUT"; }
returns() { [ "$RC" = "$1" ]; }
first_pid_listed() { local p; p="$(sed -n 1p "$BIN/pids")"; [ -n "$p" ] && grep -q "^ *$p " "$OUT"; }

# (1) silent on the first start, answering on the second: returns 0, two starts, the first start's dump and its ps line.
run_case one silent answer
expect "(1) silent then answering: returns 0" returns 0
expect "(1) silent then answering: started exactly twice" starts 2
expect "(1) silent then answering: the first start's thread dump is printed" dumps_at_least 1
expect "(1) silent then answering: the silent process's ps line is printed" first_pid_listed

# (2) silent on both starts: exits 2, two starts, a dump for each start.
run_case two silent silent
expect "(2) silent twice: exits 2" returns 2
expect "(2) silent twice: started exactly twice" starts 2
expect "(2) silent twice: a dump for each start is printed" dumps_at_least 2
expect "(2) silent twice: the failure names the silence" has "resident never answered tools/call:"

# (3) answering at once: returns 0, one start, no dump.
run_case three answer
expect "(3) answering at once: returns 0" returns 0
expect "(3) answering at once: started exactly once" starts 1
expect "(3) answering at once: no dump" no_dump

# (4) exiting at once: the existing message, exit 2, not retried.
run_case four exit
expect "(4) exiting at once: exits 2" returns 2
expect "(4) exiting at once: names the death" has "resident died on startup:"
expect "(4) exiting at once: started exactly once" starts 1

echo "$PASSES ok, $FAILS failed"
[ "$FAILS" -eq 0 ]
