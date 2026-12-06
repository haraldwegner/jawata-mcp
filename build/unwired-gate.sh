#!/usr/bin/env bash
# jawata-gate: long
# Sprint 28 (D-UNWIRED) — the release gate for hollow wiring.
#
# Runs the called_only_by_tests detector through the product's OWN FRONT DOOR,
# against the BUILT DIST, over jawata's own repository, and fails on any
# finding not in the committed baseline.
#
# Why the front door and not a unit test: a unit test constructs the detector
# and hands it its own wiring, so it cannot tell a registered detector from an
# unregistered one, and it runs against a build tree rather than the artifact
# being published. mcp#9 was CLOSED by a green unit test while the defect was
# live for two sprints. This gate calls the shipped jar over HTTP.
#
# Usage:  build/unwired-gate.sh [--update-baseline]
# Exit:   0 = no new findings · 1 = new findings (or a broken invariant)
#         2 = DID NOT RUN (no dist, resident died, empty scan) — not a pass
set -uo pipefail

SCRIPT_ROOT="$(cd "$(dirname "$0")/.." && pwd)"
# C26-12: the tree scanned and its baseline can be named by the environment (the test of this gate names stand-in ones); unset, they are this repository and its own baseline.
ROOT="${UNWIRED_ROOT:-$SCRIPT_ROOT}"
JAR="$SCRIPT_ROOT/build/dist/target/dist/jawata.jar"
BASELINE="${UNWIRED_BASELINE:-$SCRIPT_ROOT/build/unwired-baseline.txt}"
UPDATE=0
[ "${1:-}" = "--update-baseline" ] && UPDATE=1

WORK="$(mktemp -d -t jawata-unwired-XXXXXX)"
PORT="${UNWIRED_PORT:-18749}"
TOKEN="unwired-gate-$$"
RESIDENT_PID=""
cleanup() { [ -n "$RESIDENT_PID" ] && kill "$RESIDENT_PID" 2>/dev/null; rm -rf "$WORK"; }
# EXIT alone is not enough: a shell killed by a signal can exit without running
# it, and the resident it started outlives the run. One leaked for two days and
# was found only because it still held the port a later probe wanted.
trap cleanup EXIT INT TERM HUP

if [ ! -f "$JAR" ]; then
    echo "gate: RESULT=not-built — no artifact at $JAR."
    echo "gate: a gate that cannot run is UNPROVEN, not passing. exit 2"
    exit 2
fi

# A throwaway workspace and store: the gate must never touch the developer's.
mkdir -p "$WORK/ws" "$WORK/store"
java -Djawata.experience.shared.dir="$WORK/store" \
     -jar "$JAR" -data "$WORK/ws" -port "$PORT" -token "$TOKEN" \
     > "$WORK/resident.log" 2>&1 &
RESIDENT_PID=$!
for _ in $(seq 1 120); do
    grep -q "READY" "$WORK/resident.log" 2>/dev/null && break
    kill -0 "$RESIDENT_PID" 2>/dev/null || { echo "gate: RESULT=resident-died on startup"
                                             tail -20 "$WORK/resident.log"; exit 2; }
    sleep 1
done
grep -q "READY" "$WORK/resident.log" || { echo "gate: RESULT=resident-never-ready"; exit 2; }

call() {   # call <tool> <json-args>
    curl -s --max-time 900 -X POST "http://127.0.0.1:$PORT/mcp" \
        -H "Authorization: Bearer $TOKEN" -H "Mcp-Session-Id: unwired-gate-$$" \
        -H 'Content-Type: application/json' \
        -d "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\",
             \"params\":{\"name\":\"$1\",\"arguments\":$2}}"
}

# CHECK THE LOAD. It used to be fired and forgotten: the reply went to a file
# nothing read, and the cleanup trap deleted that file on exit. So when the load
# failed, the gate walked on and the NEXT call reported "no project loaded" —
# the consequence, two steps downstream, with the cause already deleted.
#
# Measured 2026-08-29, and it cost a diagnosis: a version bump to 3.17.1 meant
# org.jawata.mcp depended on an org.jawata.core:3.17.1 that `mvn package` had
# built but never installed, so the importer's Maven resolve failed. The engine
# said exactly that, in one precise sentence, and this gate threw the sentence
# away. A gate that discards the one answer explaining its own failure makes
# every future failure a fresh investigation.
# S13 (D20): a fresh resident refuses a place nobody listed, and loading this repository is naming one. Add it to the resident's access
# policy the way a person would; the resident reads the file again on the next call.
# C26-12: the other repositories scanned beside this one. UNWIRED_EXTRA_REPOS (colon-separated, empty = none) names them; unset, the default is the sibling jawata-eclipse, and its absence is said.
EXTRA_LIST=()
if [ "${UNWIRED_EXTRA_REPOS+set}" = "set" ]; then
    IFS=':' read -r -a EXTRA_LIST <<< "$UNWIRED_EXTRA_REPOS"
elif [ -d "$ROOT/../jawata-eclipse" ]; then
    EXTRA_LIST=("$(cd "$ROOT/../jawata-eclipse" && pwd)")
else
    echo "gate: jawata-eclipse not checked out next to jawata-mcp — NOT scanned"
fi
SCANNED="$(basename "$ROOT")"
for p in ${EXTRA_LIST[@]+"${EXTRA_LIST[@]}"}; do SCANNED="$SCANNED $(basename "$p")"; done
echo "gate: repositories scanned: $SCANNED"
python3 "$SCRIPT_ROOT/build/seed-access-policy.py" "$WORK/ws" "$ROOT" ${EXTRA_LIST[@]+"${EXTRA_LIST[@]}"} || { echo "gate: RESULT=policy-not-seeded"; exit 2; }
call load_project "{\"projectPath\":\"$ROOT\"}" > "$WORK/load.json"
python3 "$SCRIPT_ROOT/build/unwired-gate-load-check.py" "$WORK/load.json"
rc=$?
[ $rc -ne 0 ] && exit $rc
# C26-12: each other repository is added to the workspace and its reply checked; a refused add is a gate that did not run (exit 2), never a pass over less code.
N=0
for p in ${EXTRA_LIST[@]+"${EXTRA_LIST[@]}"}; do
    N=$((N+1))
    call project "{\"action\":\"add\",\"projectPath\":\"$p\"}" > "$WORK/add-$N.json"
    python3 - "$WORK/add-$N.json" "$p" <<'PY'
import json, sys
try:
    payload = json.loads(json.load(open(sys.argv[1]))["result"]["content"][0]["text"])
except Exception as e:
    print("gate: RESULT=extra-repo-not-added —", sys.argv[2], "— the reply could not be read:", e); sys.exit(2)
if not payload.get("success"):
    print("gate: RESULT=extra-repo-not-added —", sys.argv[2], "—", json.dumps(payload.get("error"))[:400]); sys.exit(2)
PY
    rc=$?
    [ $rc -ne 0 ] && exit $rc
done
# family="quality", NOT kind="called_only_by_tests". Naming the kind would keep
# this gate green even if the detector were dropped from the standard sweep —
# the gate would be reaching it by a route no ordinary user takes. Sweeping the
# family means the gate ALSO proves the detector fires unprompted.
# jawata-mcp#10: a whole-family sweep is ASYNC-ONLY — it timed out on any real
# project, so the synchronous form now refuses. The gate takes the same path a
# caller takes: start, then poll until the sweep is finished. The shaping
# (`limit`) rides the STATUS call, because that is where shaping is applied.
call find_quality_issue '{"action":"start","family":"quality"}' > "$WORK/start.json"
SWEEP_ID=$(python3 -c '
import json, sys
raw = json.load(open(sys.argv[1]))
text = raw["result"]["content"][0]["text"]
print(json.loads(text).get("data", {}).get("sweepId", ""))
' "$WORK/start.json")
[ -n "$SWEEP_ID" ] || { echo "gate: RESULT=sweep-never-started"; cat "$WORK/start.json"; exit 2; }

for _ in $(seq 1 900); do
    call find_quality_issue \
        "{\"action\":\"status\",\"sweepId\":\"$SWEEP_ID\",\"limit\":10000}" \
        > "$WORK/findings.json"
    STATE=$(python3 -c '
import json, sys
raw = json.load(open(sys.argv[1]))
text = raw["result"]["content"][0]["text"]
print(json.loads(text).get("data", {}).get("state", ""))
' "$WORK/findings.json")
    [ "$STATE" = "running" ] || break
    sleep 1
done
[ "$STATE" != "running" ] || { echo "gate: RESULT=sweep-never-finished"; exit 2; }

# Parse, and REFUSE a scan that examined nothing or admits partiality — an
# empty result from a failed scan reported as "clean" is the lie this whole
# sprint exists to stop.
python3 - "$WORK/findings.json" "$WORK/current.txt" <<'PY'
import json, sys
raw = json.load(open(sys.argv[1]))
if "result" not in raw:
    print("gate: RESULT=tool-error —", json.dumps(raw)[:400]); sys.exit(2)
payload = json.loads(raw["result"]["content"][0]["text"])
if not payload.get("success"):
    print("gate: RESULT=tool-refused —", json.dumps(payload.get("error"))[:400]); sys.exit(2)
d = payload["data"]
findings = d.get("findings") or []
if d.get("truncated"):
    print("gate: RESULT=truncated-sweep — the findings list was capped, so absent"
          " symbols cannot be told from dropped ones.")
    sys.exit(2)
ours = [f for f in findings if f.get("kind") == "called_only_by_tests"]
kinds = sorted({f.get("kind") for f in findings})
print("gate: family sweep returned %d finding(s) across %d kind(s); %d of kind"
      " called_only_by_tests" % (len(findings), len(kinds), len(ours)))
# The detector must be REACHED by the family sweep. Nothing in the request names
# it; if the standard sweep no longer carries it, the gate must not read that as
# "no hollow members".
if "called_only_by_tests" not in kinds:
    print("gate: RESULT=detector-not-in-sweep — find_quality_issue(family='quality')"
          " returned no called_only_by_tests findings AT ALL. Either the detector was"
          " dropped from the standard sweep, or it refused. Kinds seen:", kinds)
    sys.exit(2)
open(sys.argv[2], "w").write("\n".join(sorted(f["symbol"] for f in ours)) + "\n")
PY
rc=$?
[ $rc -ne 0 ] && exit $rc

# THE TIME BUDGET. A whole-workspace AST pass that quietly grows into minutes
# stops being run, and a gate nobody runs is not a gate. Measured on this
# 660-file workspace: 6.8s / 8.7s / 10.3s idle, 11.6s / 13.2s with the full test
# suite running in parallel on the same machine. Budget 30s — ~2.3x the worst
# observed, so machine load never trips it and a regression in the pass itself
# does. This call names the kind DELIBERATELY: it measures the
# detector, while the findings above come from the unprompted family sweep.
#
# RE-DERIVED 2026-12-02 on the workspace as it is now: 1,764 files, not 660. The 30s no longer held: the same scan on the tag's release
# workflow took 29.0s (v4.6.20), 18.6s (v4.6.21) and 31.9s (v4.6.22, which FAILED this gate and published nothing), and 25.5s on an idle
# developer machine. A budget that sits inside the spread of healthy runs fails one of them sooner or later. 90s is ~2.8x the worst of
# those: a run on a slow runner never trips it, and a pass that has grown into minutes still does.
call find_quality_issue '{"kind":"called_only_by_tests"}' > "$WORK/timed.json"
python3 - "$WORK/timed.json" "${UNWIRED_BUDGET_MS:-90000}" <<'PY'
import json, sys
payload = json.loads(json.load(open(sys.argv[1]))["result"]["content"][0]["text"])
d = payload["data"]
ms, budget = d.get("elapsedMs"), int(sys.argv[2])
print("gate: scan listed=%s examined=%s tracked=%s elapsedMs=%s (budget %sms)"
      % (d.get("filesListed"), d.get("filesExamined"), d.get("publicMainMembersTracked"), ms, budget))
if d.get("filesExamined", 0) == 0:
    print("gate: RESULT=examined-nothing — 'no findings' would be a claim about code never opened.")
    sys.exit(2)
if d.get("scanIncomplete"):
    print("gate: RESULT=partial-scan — some files were unreadable; a baseline diff over a"
          " partial scan silently reads missing findings as fixed.")
    sys.exit(2)
if ms is None:
    print("gate: RESULT=no-timing — the scan stopped reporting its own cost.")
    sys.exit(2)
if ms > budget:
    print("gate: RESULT=over-budget — %sms > %sms." % (ms, budget))
    sys.exit(1)
PY
rc=$?
[ $rc -ne 0 ] && exit $rc

if [ -z "${UNWIRED_ROOT:-}" ]; then   # C26-12: the invariant is about this repository's own classifier; a tree named by UNWIRED_ROOT has none
# THE ONE-CLASSIFIER INVARIANT. Both consumers of main-vs-test must go through
# SourceRootClassifier; a second place to know test-ness is how mcp#9 was born.
call get_call_hierarchy \
  '{"direction":"incoming","symbol":"org.jawata.core.project.SourceRootClassifier#classify"}' \
  > "$WORK/hierarchy.json"
python3 - "$WORK/hierarchy.json" <<'PY'
import json, sys
raw = json.load(open(sys.argv[1]))
payload = json.loads(raw["result"]["content"][0]["text"])
callers = payload["data"]["callers"]
# NO path convention here. This check exists because deriving test-ness from a
# path is the defect; doing it inside the check would be the same mistake one
# level up (C4 audit, finding 9) — a future test caller in a flat-src bundle
# would read as production and FAIL the gate spuriously, and a production
# caller under a *.tests/ path would be dropped silently. Instead BOTH sets are
# enumerated by name: anything not listed is a new consumer, and a new consumer
# is classified deliberately here, not guessed at runtime.
# Sprint 28k E10b: compile_workspace no longer sweeps markers itself, so it no longer asks the classifier itself; the
# build verdict classifies each problem row as main, test or neither (JavaBuildVerdict#scopeOf) and the tool filters by
# the row's scope. The consumer of main-vs-test that goes through SourceRootClassifier is therefore JavaBuildVerdict.
# What pins the tool side is CompileWorkspaceToolTest's scope tests and JavaBuildVerdictRowsTest (controls M1 and M8).
expected_production = {"org.jawata.mcp.java.JavaBuildVerdict",
                       "org.jawata.mcp.tools.AnalyzeNamingTool",
                       "org.jawata.mcp.tools.smell.AbstractAstDetector",
                       "org.jawata.mcp.tools.smell.TestOnlyCallerDetector"}
known_test = {"org.jawata.mcp.tools.ScopeClassificationTest",
              "org.jawata.mcp.tools.smell.TestOnlyCallerDetectorTest"}
seen = {c["callerClass"] for c in callers}
print("gate: SourceRootClassifier callers:", sorted(seen))
missing = sorted(expected_production - seen)
unknown = sorted(seen - expected_production - known_test)
if missing:
    print("gate: RESULT=classifier-invariant-broken — these stopped calling it:", missing)
    print("gate: a consumer that walked away grew its own test-ness heuristic.")
    sys.exit(1)
if unknown:
    print("gate: RESULT=classifier-invariant-broken — unclassified new caller(s):", unknown)
    print("gate: add it to expected_production or known_test in this script, deliberately.")
    sys.exit(1)
PY
rc=$?
[ $rc -ne 0 ] && exit $rc
fi

if [ "$UPDATE" = "1" ]; then
    # Carry the WHY across. The gate tells the caller to re-baseline "with the
    # reason", and the file had nowhere to put one — so a deliberate deferral
    # was indistinguishable from silence. A comment block attaches to the entry
    # that follows it; a reason whose finding is now FIXED is dropped with it.
    if [ -f "$BASELINE" ]; then
        LC_ALL=C sort "$WORK/current.txt" > "$WORK/current.forbase"
        awk 'NR==FNR {
                 if ($0 ~ /^[[:space:]]*#/) { pend = pend $0 "\n"; next }
                 if ($0 ~ /^[[:space:]]*$/) { next }
                 r[$0] = pend; pend = ""; next
             }
             { if ($0 !~ /^[[:space:]]*$/) { printf "%s", r[$0]; print } }' \
            "$BASELINE" "$WORK/current.forbase" > "$WORK/baseline.new"
        mv "$WORK/baseline.new" "$BASELINE"
    else
        cp "$WORK/current.txt" "$BASELINE"
    fi
    echo "gate: baseline UPDATED — $(wc -l < "$BASELINE") finding(s). Commit it with the change that justifies it."
    exit 0
fi

[ -f "$BASELINE" ] || { echo "gate: RESULT=no-baseline at $BASELINE"; exit 2; }
# LC_ALL=C on BOTH the sort and the comm. The symbols are sorted by codepoint
# when written; a comm running under a locale whose collation disagrees warns
# "file is not in sorted order" and its output is then unreliable — a diff gate
# that can silently mis-pair lines is worse than no gate.
# Comments and blank lines are documentation, not symbols — strip them before
# comm, or a "# deferred to C8" line becomes a finding the gate calls fixed.
grep -v '^[[:space:]]*#' "$BASELINE" | grep -v '^[[:space:]]*$' \
    | LC_ALL=C sort > "$WORK/baseline.sorted"
LC_ALL=C sort "$WORK/current.txt" > "$WORK/current.sorted"
NEW=$(LC_ALL=C comm -13 "$WORK/baseline.sorted" "$WORK/current.sorted")
FIXED=$(LC_ALL=C comm -23 "$WORK/baseline.sorted" "$WORK/current.sorted")

if [ -n "$FIXED" ]; then
    echo "gate: $(printf '%s\n' "$FIXED" | wc -l) baseline finding(s) FIXED — re-baseline to keep the ratchet tight:"
    printf '  - %s\n' $FIXED
fi

if [ -n "$NEW" ]; then
    echo "gate: FAIL — $(printf '%s\n' "$NEW" | wc -l) NEW hollow member(s); every caller is test code:"
    printf '  + %s\n' $NEW
    echo "gate: wire it from production, delete it, or run --update-baseline with the reason."
    exit 1
fi

echo "gate: PASS — no new test-only-called members ($(wc -l < "$BASELINE") in baseline, unchanged)."
exit 0
