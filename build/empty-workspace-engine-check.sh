#!/usr/bin/env bash
# build/empty-workspace-engine-check.sh — sprint 28i step M1: proves on a REAL launch of the built jar that an engine whose
# workspace.json holds {"projects": []} reaches READY and does not report its load as pending. Case B records (informational, never
# a failure) what an engine reports when it has no workspace.json at all.
#
# Usage: build/empty-workspace-engine-check.sh [dist-folder]     (default build/dist/target/dist)
#        M1_SABOTAGE=nofile  leaves Case A's workspace.json out, so Case A's "load is not pending" assertion must FAIL (the red proof).
#
# No agent is ever hired by it. Both stand-in variables are set anyway, so no engine it starts can reach a real brain.
# Output: one line per assertion (ok / FAIL), then EMPTY-WORKSPACE-ENGINE passed=<n> failed=<n>; exit 0 only when failed=0.

set -uo pipefail

DIST="${1:-build/dist/target/dist}"
JAR="$DIST/jawata.jar"
PORT="${JAWATA_GATE_PORT:-8897}"
TOKEN="empty-workspace-check-$$"
PASSED=0
FAILED=0
RESIDENT_PID=""

ROOT="$(mktemp -d)"
STORE="$ROOT/store"
mkdir -p "$STORE"

cleanup() {
    [ -n "$RESIDENT_PID" ] && kill "$RESIDENT_PID" 2>/dev/null
    [ -n "$RESIDENT_PID" ] && wait "$RESIDENT_PID" 2>/dev/null
    rm -rf "$ROOT"
}
trap cleanup EXIT INT TERM HUP

# The stand-in brain (never asked: no hire happens here) and a hire registry with NO command for claude-code.
export JAWATA_AGENT_BRAIN='{"command":["true"],"env":{}}'
export JAWATA_AGENT_HIRE_BRAINS='{"claude-code":{"vendor":"anthropic","model":"Haiku 5.5"}}'

VECTOR=""
java --add-modules jdk.incubator.vector -version >/dev/null 2>&1 && VECTOR="--add-modules jdk.incubator.vector"

assert() {   # assert <name> <exit status of the check: 0 = holds>
    if [ "$2" -eq 0 ]; then
        PASSED=$((PASSED + 1))
        echo "ok   $1"
    else
        FAILED=$((FAILED + 1))
        echo "FAIL $1"
    fi
}

start_engine() {   # start_engine <data-folder> <log-file>: waits up to 120 s for the READY line
    # shellcheck disable=SC2086
    java $VECTOR -Djawata.experience.shared.dir="$STORE" -jar "$JAR" -data "$1" -port "$PORT" -token "$TOKEN" > "$2" 2>&1 &
    RESIDENT_PID=$!
    for _ in $(seq 1 120); do
        grep -q '^READY url=' "$2" 2>/dev/null && return 0
        kill -0 "$RESIDENT_PID" 2>/dev/null || return 1
        sleep 1
    done
    return 1
}

stop_engine() {
    [ -n "$RESIDENT_PID" ] && kill "$RESIDENT_PID" 2>/dev/null
    [ -n "$RESIDENT_PID" ] && wait "$RESIDENT_PID" 2>/dev/null
    RESIDENT_PID=""
}

call() {   # call <tool> <json-args>: the tool's answer with its quotes unescaped, as the end-to-end script reads it
    curl -s --max-time 180 -X POST "http://127.0.0.1:$PORT/mcp" \
        -H "Authorization: Bearer $TOKEN" -H "Mcp-Session-Id: empty-check-$$" \
        -H 'Content-Type: application/json' \
        -d "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\",\"params\":{\"name\":\"$1\",\"arguments\":$2}}" \
        | sed 's/\\"/"/g'
}

# ---- Case A: a workspace.json holding an empty project list must reach READY and must not be pending.
WS_A="$ROOT/ws-a"
mkdir -p "$WS_A"
if [ "${M1_SABOTAGE:-}" != "nofile" ]; then
    printf '{"projects": []}\n' > "$WS_A/workspace.json"
fi
start_engine "$WS_A" "$ROOT/case-a.log"
assert "Case A: READY line seen in the engine's log" $?

HEALTH_A="$(call health_check '{}')"
echo "info Case A health_check: $HEALTH_A"
echo "$HEALTH_A" | grep -q '"status"'
assert "Case A: health_check answers with a status" $?

PENDING_A=0
echo "$HEALTH_A" | grep -Eq '"project":[[:space:]]*\{[[:space:]]*"status":[[:space:]]*"(not_loaded|loading)"' && PENDING_A=1
echo "$HEALTH_A" | grep -Eq '"project":[[:space:]]*\{[[:space:]]*"status":[[:space:]]*"loaded"' || PENDING_A=1
[ "$PENDING_A" -eq 0 ]
assert "Case A: the load is not pending (project.status is loaded)" $?
stop_engine

# ---- Case B (informational only): no workspace.json at all. Recorded, never asserted.
WS_B="$ROOT/ws-b"
mkdir -p "$WS_B"
if start_engine "$WS_B" "$ROOT/case-b.log"; then
    HEALTH_B="$(call health_check '{}')"
    echo "info Case B (no workspace.json) health_check: $HEALTH_B"
else
    echo "info Case B (no workspace.json): the engine did not reach READY within 120 s"
fi
stop_engine

echo "EMPTY-WORKSPACE-ENGINE passed=$PASSED failed=$FAILED"
[ "$FAILED" -eq 0 ]
