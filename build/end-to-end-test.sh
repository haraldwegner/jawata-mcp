#!/usr/bin/env bash
# jawata-gate: long
# end-to-end-test.sh — the end-to-end test: prove each promise works in the
# PRODUCT, not in unit tests.
#
# WHY THIS EXISTS
# ---------------
# v3.4.0 was released with its central feature completely inert. The unit suite
# was 1591/1591 four different ways and coverage ROSE on all three ratchets,
# because every test constructed the recall engine and handed it the embedding
# index by hand. Production never did. No test could notice: they were each
# supplying the very wiring that was missing.
#
# This script cannot do that. It has one way in — the same JSON-RPC endpoint an
# editor uses — so it can only ask the product to do the thing it claims. It
# starts the BUILT ARTIFACT, on a THROWAWAY store, asserts one live claim per
# deliverable, and tears the resident down.
#
# Sprint 27a (Stage 7): the store is POPULATED from the committed fixture
# (build/e2e-fixture/entries.json — invented entries, hash-compared pristine
# after the run), and the resident is started THREE times against the same
# store: lifecycle 1 seeds and checks the write side; lifecycle 2 proves the
# startup reconciliation embeds the restored rows and checks the read side;
# lifecycle 3 runs with the embedder DISABLED and proves the degrade paths.
# Checks new in 27a are labelled "27a-..." — they are the audited reasons this
# script must be RED against a v3.4.1 dist and GREEN against this build.
#
# It runs BEFORE the release sign-off ask, and its output belongs IN that ask.
#
# Usage:  build/end-to-end-test.sh [path/to/dist]
# Exit:   0 = every claim held · 1 = a claim failed · 2 = could not run at all
#         ("could not run" is never reported as a pass)

set -uo pipefail
# a harness does not inherit the developer's door: the stand-in brains read the HTTP mcpServers entry
unset JAWATA_DOOR_PROGRAM JAWATA_DOOR_ROUTES


# A harness does not inherit the developer's door: the stand-in brains read the HTTP mcpServers entry, so no resident may start with a door.
unset JAWATA_DOOR_PROGRAM JAWATA_DOOR_ROUTES

DIST="${1:-build/dist/target/dist}"
JAR="$DIST/jawata.jar"
PORT="${JAWATA_GATE_PORT:-8899}"
TOKEN="end-to-end-test-$$"
WS="$(mktemp -d)"                 # throwaway workspace AND store: the gate must
STORE="$(mktemp -d)"              # never read or write the developer's real one
LOG="$WS/resident.log"
RESIDENT_PID=""
FIXTURE="$(cd "$(dirname "$0")" && pwd)/e2e-fixture/entries.json"

cleanup() {
    [ -n "$RESIDENT_PID" ] && kill "$RESIDENT_PID" 2>/dev/null
    [ -n "$RESIDENT_PID" ] && wait "$RESIDENT_PID" 2>/dev/null
    rm -rf "$WS" "$STORE"
}
# EXIT alone is not enough: a shell killed by a signal can exit without running
# it, and the resident it started outlives the run. One leaked for two days and
# was found only because it still held the port a later probe wanted.
trap cleanup EXIT INT TERM HUP

fail() { printf '  FAIL  %s\n' "$1"; FAILED=$((FAILED + 1)); }
pass() { printf '  ok    %s\n' "$1"; PASSED=$((PASSED + 1)); }

# mcp#55, CLOSED AS A CLASS — a NEGATIVE assertion needs a response to be negative about.
#
# "X is absent from the answer" is trivially true of an empty answer, a transport error, or
# any body that simply failed to contain X. Enumerated over this file, SEVEN catch-all arms
# end in `pass`; SIX of them are that shape, and one — the query_id check — is already
# written correctly, handling the empty case explicitly. The instance fixed under mcp#55 was
# the third sighting; `ingest-carries-the-form` was the second.
#
# So the emptiness check stops being something each arm has to remember. Call this FIRST and
# the absence check that follows can no longer be the only thing standing between an empty
# response and a green run: the run has already recorded a failure. It does not suppress the
# arm below — a spurious `ok` may still print — but the suite cannot report success.
answered() {   # answered <probe-name> <response>
    case "$2" in
        "") fail "$1 THE RESPONSE WAS EMPTY — the absence check below would pass having read nothing" ;;
        *'curl:'*|*'Connection refused'*|*'Failed to connect'*)
            fail "$1 the call did not reach the server, so the absence check below would pass on a"\
"transport error: $(printf '%s' "$2" | head -c 160)" ;;
        *) return 0 ;;
    esac
    return 1
}
FAILED=0
PASSED=0

# JAWATA_E2E_ONLY=<check name> runs that one check and nothing else. The name is validated here, before anything starts.
KNOWN_CHECKS="no-java-project-not-applicable empty-search-carries-searched hire-missing-folder-refused workspace-json-add-listed stage2-retry-push-front-door stage2-awaits-signature-front-door b2-plans-folder-front-door b2-start-sprint-front-door b2-order-front-door b2-record-outside-change-front-door b2-phases-front-door b2-box-marks-stages-front-door b2-phase-plan-approval-front-door b2-order-done-hands-on-front-door stage1-no-resumption-without-a-mark stage3-d17-spec-signoff-refused stage3-d17-plan-approval-refused stage3-d17-stage-close-refused stage3-d17-release-order-refused stage3-d18-override-lets-the-spec-through stage3-d19-audit-row-in-the-snapshot stage3-d21-mark-moves-on-the-engines-answer stage3-d22-single-refuses-a-project-manager-hire stage3-d23-mode-held-into-a-new-chat stage2-d10-finding-added-pushed stage2-d10-stage-closed-pushed stage2-d10-sprint-imported-or-closed-pushed stage2-d10-chooser-plans-folder stage2-d11-import-enters-the-sprint stage2-d13b-start-up-document-cut stage2-d14-waiting-for-you-with-a-sign-off stage2-d15-ask-twice stage2-d16-phases-move stage2-d17-verdict-only-from-an-auditor-hire stage2-d17-auditor-hire-end-writes-the-row anchorless-lane stage1-host-release-order-lets-the-release-manager-publish stage1-red-gate-pushes-nothing"
if [ -n "${JAWATA_E2E_ONLY:-}" ]; then
    case " $KNOWN_CHECKS " in
        *" $JAWATA_E2E_ONLY "*) ;;
        *) echo "unknown check '$JAWATA_E2E_ONLY'; known checks: $KNOWN_CHECKS" >&2; exit 3 ;;
    esac
fi
[ -f "$JAR" ] || { echo "no artifact at $JAR — build first" >&2; exit 2; }
[ -f "$FIXTURE" ] || { echo "no fixture at $FIXTURE" >&2; exit 2; }
FIXTURE_SHA_BEFORE="$(sha256sum "$FIXTURE" | cut -d' ' -f1)"

VECTOR=""
java --add-modules jdk.incubator.vector -version >/dev/null 2>&1 \
    && VECTOR="--add-modules jdk.incubator.vector"

start_resident() {   # start_resident [extra JVM args...]
    # One attempt launches the JVM into a log, waits for its first sign of life (READY, Server started or listening) and then
    # asks health_check. An attempt that stays silent, or whose health_check is not answered, is dumped, stopped and started
    # once more; a second such attempt exits 2. A JVM that dies on startup exits 2 at once, with no retry.
    local attempt sign first_log
    for attempt in 1 2; do
        if [ "$attempt" -eq 1 ]; then
            LOG="$WS/resident-$((PASSED + FAILED)).log"; first_log="$LOG"
        else
            LOG="$WS/resident-$((PASSED + FAILED))-retry.log"
        fi
        # shellcheck disable=SC2086
        env -u JAWATA_DOOR_PROGRAM -u JAWATA_DOOR_ROUTES java $VECTOR "$@" -Djawata.experience.shared.dir="$STORE" ${SEATS_BRAINS_FILE:+-Djawata.seats.brains.file="$SEATS_BRAINS_FILE"} \
             -jar "$JAR" -data "$WS/ws" -port "$PORT" -token "$TOKEN" > "$LOG" 2>&1 &
        RESIDENT_PID=$!
        sign=""
        for _ in $(seq 1 "${START_WAIT_SECONDS:-120}"); do
            grep -q "READY\|Server started\|listening" "$LOG" 2>/dev/null && { sign=yes; break; }
            kill -0 "$RESIDENT_PID" 2>/dev/null || { echo "resident died on startup:" >&2
                                                     tail -20 "$LOG" >&2; exit 2; }
            sleep 1
        done
        if [ -n "$sign" ] && call health_check '{}' | grep -q '"status"'; then
            return 0
        fi
        # silent or unanswered: the process, its thread dump (kill -3 prints it into the log, the process keeps running), then stop
        echo "resident attempt $attempt silent or not answering tools/call (log $LOG):" >&2
        ps -o pid,etime,stat,args -p "$RESIDENT_PID" >&2
        if command -v jcmd >/dev/null 2>&1; then
            echo "jcmd thread dump of attempt $attempt:" >&2
            jcmd "$RESIDENT_PID" Thread.print >&2 2>&1 || true
        fi
        kill -3 "$RESIDENT_PID" 2>/dev/null || true; sleep 2
        echo "thread dump of attempt $attempt:" >&2; tail -40 "$LOG" >&2
        stop_resident
    done
    echo "log of attempt 1: $first_log" >&2; tail -20 "$first_log" >&2
    echo "log of attempt 2: $LOG" >&2; tail -20 "$LOG" >&2
    echo "resident never answered tools/call:" >&2
    exit 2
}

stop_resident() {
    [ -n "$RESIDENT_PID" ] && kill "$RESIDENT_PID" 2>/dev/null
    [ -n "$RESIDENT_PID" ] && wait "$RESIDENT_PID" 2>/dev/null
    RESIDENT_PID=""
}

call() {   # call <tool> <json-args> -> the tool's answer, UNESCAPED
    # A tool result arrives as JSON nested inside a JSON string, so every quote
    # comes back backslash-escaped. Unescape before matching: a pattern written
    # in the readable form silently never matches the wire form — which would
    # make this gate fail everything, or worse, pass everything.
    curl -s --max-time 180 -X POST "http://127.0.0.1:$PORT/mcp" \
        -H "Authorization: Bearer $TOKEN" -H "Mcp-Session-Id: e2e-$$" \
        -H 'Content-Type: application/json' \
        -d "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\",
             \"params\":{\"name\":\"$1\",\"arguments\":$2}}" \
        | sed 's/\\"/"/g'
}

# R1.1 5.4 (M8): the three checks of the one applicability answer. Each is one function, so JAWATA_E2E_ONLY can run it alone.
# (a) a Java tool in an engine with NO Java project answers NOT_APPLICABLE and names the languages. Must run before any project is loaded.
check_no_java_project_not_applicable() {
    local r
    r="$(call search_symbols '{"query":"NoSuchThingAnywhere"}')"
    answered "no-java-project-not-applicable" "$r" || return 0
    if printf '%s' "$r" | grep -q 'NOT_APPLICABLE' \
        && printf '%s' "$r" | grep -Eq '"toolLanguages" *: *\[[^]]*"java"' \
        && printf '%s' "$r" | grep -Eq '"languagesHere" *: *\[ *\]'; then
        pass "no-java-project-not-applicable a Java tool with no Java project answers NOT_APPLICABLE naming java, languagesHere empty"
    else
        fail "no-java-project-not-applicable expected NOT_APPLICABLE with toolLanguages [java] and languagesHere []: $(printf '%s' "$r" | head -c 500)"
    fi
}

# (b) a successful search that finds nothing still says what it searched: meta.searched.java.projects is not empty.
# With an argument the caller says a Java project is already loaded; without, the check gives the resident its own.
check_empty_search_carries_searched() {
    local r lp
    if [ "${1:-}" != "loaded" ]; then
        cp -r "${REPO_ROOT:-$(cd "$(dirname "$0")/.." && pwd)}/org.jawata.core.tests/test-resources/sample-projects/compile-clean" "$WS/proj-searched"
        lp="$(call load_project "{\"projectPath\":\"$WS/proj-searched\"}")"
        case "$lp" in
            *'"success":true'*|*sourceFiles*|*packages*) ;;
            *) fail "empty-search-carries-searched the tiny project did not load: $(printf '%s' "$lp" | head -c 300)"; return 0 ;;
        esac
    fi
    r="$(call search_symbols '{"query":"NoSuchThingAnywhere"}')"
    answered "empty-search-carries-searched" "$r" || return 0
    if printf '%s' "$r" | grep -q '"success":true' \
        && printf '%s' "$r" | grep -Eq '"searched" *: *\{.*"java" *: *\{.*"projects" *: *\[ *"[^"]'; then
        pass "empty-search-carries-searched a successful empty search carries meta.searched.java.projects"
    else
        fail "empty-search-carries-searched expected success with meta.searched.java.projects not empty: $(printf '%s' "$r" | head -c 500)"
    fi
}

# (c) a hire whose working folder does not exist is refused, naming the folder by its full path; its program is never started.
check_hire_missing_folder_refused() {
    local missing="$WS/no-such-working-folder-e2e" hired hid waited text
    rm -rf "$missing"
    rm -f "$WS/ground-argv"
    printf -- '---\nname: e2e-ground-code\nabout: The e2e seat that changes code.\nbrain: claude-code\ntools: [@editors]\naccepts_uncontained_writes: true\nttl_secs: 30\n---\n\nYou are the e2e ground seat.\n' > "$WS/e2e-missing-folder-seat.md"
    hired="$(call hire "{\"hirer\":\"main\",\"seat\":\"e2e-ground-code\",\"seatFile\":\"$WS/e2e-missing-folder-seat.md\",\"task\":\"the end-to-end check\",\"brief\":\"Change nothing.\",\"steps\":[{\"tool\":\"health_check\",\"arguments\":{}}],\"workingDirectory\":\"$missing\"}")"
    answered "hire-missing-folder-refused" "$hired" || return 0
    text="$hired"
    hid="$(printf '%s' "$hired" | sed -n 's/.*"hireId":"\([^"]*\)".*/\1/p')"
    if [ -n "$hid" ]; then
        for _ in 1 2 3 4 5 6; do
            waited="$(call hire_wait "{\"hireId\":\"$hid\",\"waitSeconds\":50}")"
            case "$waited" in *'"state":"finished"'*) break ;; esac
        done
        text="$text $waited"
    fi
    if printf '%s' "$text" | grep -qF "$missing" && printf '%s' "$text" | grep -qF 'does not exist or is not a folder' \
        && [ ! -e "$WS/ground-argv" ]; then
        pass "hire-missing-folder-refused a hire with a missing working folder is refused naming the folder, and its program was not started"
    else
        fail "hire-missing-folder-refused expected the full path $missing and 'does not exist or is not a folder', no program started: $(printf '%s' "$text" | head -c 700)"
    fi
}

# E1 (R1.1 C1.1-6 repair; audit F3/F5): a dependency-free stand-in written into workspace.json after the engine started is listed
# by `project` and its type is found by `search_symbols`, both within 10 s of the write. The check is run by its own name through
# JAWATA_E2E_ONLY=workspace-json-add-listed (the dispatch names the function from the check name).
check_workspace_json_add_listed() {
    local root a b wj lr sr t0 deadline now pok="" sok="" last_p="" last_s="" i
    root="${REPO_ROOT:-$(cd "$(dirname "$0")/.." && pwd)}"
    a="$WS/proj-a"
    b="$WS/proj-b"
    wj="$WS/ws/workspace.json"
    mkdir -p "$WS/ws"
    cp -r "$root/org.jawata.core.tests/test-resources/sample-projects/compile-clean" "$a"
    # the window's workspace.json first lists A alone and exists before the engine starts, as a window's file does: the engine
    # arms its watcher only for a workspace.json present at start, so the resident is restarted over the file
    printf '{"name":"e2e-workspace-json","projects":["%s"]}\n' "$a" > "$wj.tmp" && mv -f "$wj.tmp" "$wj"
    stop_resident
    start_resident
    lr=""
    for i in $(seq 1 60); do
        lr="$(call project '{"action":"list"}')"
        printf '%s' "$lr" | grep -qF "$a" && break
        sleep 0.5
    done
    if ! printf '%s' "$lr" | grep -qF "$a"; then
        fail "workspace-json-add-listed the first stand-in A was never listed by project before the add: $(printf '%s' "$lr" | head -c 400)"
        return 0
    fi
    # the add: B is copied in and workspace.json lists A and B; the clock starts at the write
    cp -r "$root/org.jawata.core.tests/test-resources/sample-projects/compile-clean" "$b"
    printf '{"name":"e2e-workspace-json","projects":["%s","%s"]}\n' "$a" "$b" > "$wj.tmp" && mv -f "$wj.tmp" "$wj"
    t0="$(date +%s%N)"
    deadline=$((t0 + 10000000000))
    while :; do
        now="$(date +%s%N)"
        [ "$now" -ge "$deadline" ] && break
        if [ -z "$pok" ]; then
            last_p="$(call project '{"action":"list"}')"
            printf '%s' "$last_p" | grep -qF "$b" && pok="$(( ($(date +%s%N) - t0) / 1000000 ))"
        fi
        if [ -z "$sok" ]; then
            last_s="$(call search_symbols '{"query":"Clean"}')"
            printf '%s' "$last_s" | grep -Eq "\"filePath\" *: *\"[^\"]*proj-b[^\"]*Clean\\.java\"" && sok="$(( ($(date +%s%N) - t0) / 1000000 ))"
        fi
        [ -n "$pok" ] && [ -n "$sok" ] && break
        sleep 0.5
    done
    if [ -n "$pok" ] && [ -n "$sok" ]; then
        pass "workspace-json-add-listed the stand-in $b (a copy of compile-clean, no dependency, type Clean in src/main/java) is listed by project at ${pok} ms and its type Clean is found by search_symbols at ${sok} ms, both within 10 s of the write"
    else
        if [ -z "$pok" ]; then
            fail "workspace-json-add-listed $b NOT LISTED by project within 10 s of the write: $(printf '%s' "$last_p" | head -c 400)"
        fi
        if [ -z "$sok" ]; then
            fail "workspace-json-add-listed Clean in $b NOT FOUND by search_symbols within 10 s of the write: $(printf '%s' "$last_s" | head -c 400)"
        fi
    fi
}

# --- stage2-shared (R-A9, R-A1): helpers of the two stage2 front-door checks below (the text of s2_repo_at is the prej engine's) ---
s2_repo_at() {   # s2_repo_at <plans folder> <bare repository>: a git repository with origin the bare one, one first commit pushed, the branch main tracking origin/main
    rm -rf "$1" "$2"
    git init -q --bare "$2"
    git init -q -b main "$1"
    git -C "$1" config user.name "e2e plans"
    git -C "$1" config user.email "e2e-plans@example.invalid"
    git -C "$1" remote add origin "$2"
    printf 'the plans of an end-to-end check\n' > "$1/README.md"
    git -C "$1" add README.md
    git -C "$1" commit -q -m "e2e first commit"
    git -C "$1" push -q -u origin main
}
s2_drive() {   # s2_drive <json list of ops>: the person's client over the ACP door; prints the JSON list of the answers, one per op
               # an op is {"op":"snapshot"} or {"op":"command","name":<host command>,"arguments":{...}} (arguments optional)
    timeout 170 python3 -I - "$JAR" "$PORT" "$TOKEN" "$1" <<'PY'
import json, subprocess, sys
jar, port, token, ops = sys.argv[1:5]
p = subprocess.Popen(["java", "-jar", jar, "--acp", "--url", "http://127.0.0.1:%s" % port, "--key", token],
                     stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.DEVNULL, text=True, bufsize=1)
def send(o):
    p.stdin.write(json.dumps(o) + "\n"); p.stdin.flush()
def until(i):
    for line in p.stdout:
        m = json.loads(line)
        if m.get("id") == i:
            return m
    return None
send({"jsonrpc": "2.0", "id": 0, "method": "initialize", "params": {"protocolVersion": 1, "clientCapabilities": {}}}); until(0)
answers = []
for n, op in enumerate(json.loads(ops), start=1):
    if op["op"] == "snapshot":
        send({"jsonrpc": "2.0", "id": n, "method": "_jawata/project/snapshot", "params": {}})
    else:
        params = {"name": op["name"]}
        if "arguments" in op:
            params["arguments"] = op["arguments"]
        send({"jsonrpc": "2.0", "id": n, "method": "_jawata/project/command", "params": params})
    answers.append(until(n))
p.stdin.close()
print(json.dumps(answers, separators=(",", ":")))
PY
}
s2_py() {   # s2_py <answers file> <python expression over R (the list of answers) and A (the further arguments)>: prints the value
    python3 -I -c 'import json, sys
R = json.load(open(sys.argv[1])); A = sys.argv[3:]
print(eval(sys.argv[2]))' "$@" 2>/dev/null
}
s2_chat() {   # s2_chat <json list of ops>: like s2_drive, but through ONE chat session the client opens (initialize, session/new), so the engine has an idle chat to hand an order on to
              # an op is {"op":"snapshot"[,"until":[<the states of the first orders>]]} (polls up to 30 s until the orders show those states), {"op":"command","name":..,"arguments":{..}}
              # (sent with the chat's sessionId), {"op":"prompt","text":..} (a message of the person on the chat), {"op":"wait","seconds":n}, and {"op":"order_done","index":n}
              # (the brain's project call order_done for the order at that place of the last snapshot's orders, over the engine's own tool door)
    timeout 170 python3 -I - "$JAR" "$PORT" "$TOKEN" "$1" <<'PY'
import json, subprocess, sys, time, urllib.request
jar, port, token, ops = sys.argv[1:5]
p = subprocess.Popen(["java", "-jar", jar, "--acp", "--url", "http://127.0.0.1:%s" % port, "--key", token],
                     stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.DEVNULL, text=True, bufsize=1)
def send(o):
    p.stdin.write(json.dumps(o) + "\n"); p.stdin.flush()
def until(i):
    for line in p.stdout:
        m = json.loads(line)
        if m.get("id") == i and ("result" in m or "error" in m):
            return m
    return None
send({"jsonrpc": "2.0", "id": 0, "method": "initialize", "params": {"protocolVersion": 1, "clientCapabilities": {}}}); until(0)
send({"jsonrpc": "2.0", "id": 1, "method": "session/new", "params": {"cwd": "/tmp", "mcpServers": []}})
sid = until(1)["result"]["sessionId"]
n = 2
last = None
answers = []
for op in json.loads(ops):
    kind = op["op"]
    if kind == "snapshot":
        want = op.get("until")
        deadline = time.time() + 30
        while True:
            send({"jsonrpc": "2.0", "id": n, "method": "_jawata/project/snapshot", "params": {}})
            m = until(n); n += 1
            last = m
            states = [o["state"] for o in m["result"]["orders"]]
            if want is None or states[:len(want)] == want or time.time() > deadline:
                break
            time.sleep(0.5)
        answers.append(m)
    elif kind == "command":
        params = {"name": op["name"], "sessionId": sid}
        if "arguments" in op:
            params["arguments"] = op["arguments"]
        send({"jsonrpc": "2.0", "id": n, "method": "_jawata/project/command", "params": params})
        answers.append(until(n)); n += 1
    elif kind == "prompt":
        send({"jsonrpc": "2.0", "id": n, "method": "session/prompt", "params": {"sessionId": sid, "prompt": [{"type": "text", "text": op["text"]}]}})
        answers.append(until(n)); n += 1
    elif kind == "wait":
        time.sleep(op["seconds"])
        answers.append({"result": {"waited": op["seconds"]}})
    elif kind == "order_done":
        order = last["result"]["orders"][op["index"]]["id"]
        body = {"jsonrpc": "2.0", "id": 1, "method": "tools/call", "params": {"name": "project", "arguments": {"action": "order_done", "order": order}}}
        request = urllib.request.Request("http://127.0.0.1:%s/mcp" % port, data=json.dumps(body).encode(),
                                         headers={"Content-Type": "application/json", "Accept": "application/json, text/event-stream",
                                                  "Authorization": "Bearer " + token, "Mcp-Session-Id": "e2e-b2done"})
        raw = urllib.request.urlopen(request, timeout=60).read().decode()
        shown = {"order": order, "raw": raw[:600], "success": None}
        try:
            shown["success"] = json.loads(json.loads(raw)["result"]["content"][0]["text"]).get("success")
        except Exception:
            pass
        answers.append({"result": shown})
p.stdin.close()
print(json.dumps(answers, separators=(",", ":")))
PY
}

# R-A9: his host command retry_push through the person's client. A refused push (the remote gone) leaves the record committed and not pushed; with the remote
# back the command pushes the saved commit. FINAL CONSUMER: the bare repository's head, read with git.
check_stage2_retry_push_front_door() {
    local name="stage2-retry-push-front-door" plans="$WS/plans-s2push" bare="$WS/bare-s2push.git" gone="$WS/bare-s2push-gone.git"
    local bare_first plans_before added saved refused_head ans answered_ok bare_after plans_after
    s2_repo_at "$plans" "$bare"
    bare_first="$(git -C "$bare" rev-parse main 2>&1)"
    stop_resident
    start_resident "-Djawata.plans.folder=$plans"
    sleep 2
    plans_before="$(git -C "$plans" rev-parse HEAD 2>&1)"
    mv "$bare" "$gone"     # the remote is gone: the push after the change is refused
    added="$(call project '{"action":"sprint_add","name":"28e2e-s2push"}')"
    answered "$name" "$added" && true
    for _ in $(seq 1 40); do
        [ "$(git -C "$plans" rev-parse HEAD 2>&1)" != "$plans_before" ] && break
        sleep 1
    done
    sleep 3                # the refused push has ended by now
    saved="$(git -C "$plans" rev-parse HEAD 2>&1)"
    refused_head="$(git -C "$gone" rev-parse main 2>&1)"
    mv "$gone" "$bare"     # the remote is back
    s2_drive '[{"op":"command","name":"retry_push"}]' > "$WS/s2-push.json"
    ans="$(head -c 1200 "$WS/s2-push.json")"
    answered "$name" "$ans" && true
    answered_ok="$(s2_py "$WS/s2-push.json" 'R[0]["result"].get("ok")')"
    for _ in $(seq 1 20); do
        bare_after="$(git -C "$bare" rev-parse main 2>&1)"
        plans_after="$(git -C "$plans" rev-parse HEAD 2>&1)"
        [ "$bare_after" = "$plans_after" ] && break
        sleep 1
    done
    if [ "$answered_ok" = "True" ] && [ "$saved" != "$plans_before" ] && [ "$refused_head" != "$saved" ] \
        && [ "$bare_after" = "$plans_after" ] && [ "$bare_after" != "$refused_head" ] && [ "$bare_after" != "$bare_first" ]; then
        pass "$name with the remote gone the bare repository kept $refused_head; after the remote was back, retry_push answered ok and the bare repository's head is the saved commit $bare_after"
    else
        fail "$name wanted retry_push ok true and the bare head equal to the plans head, moved from $bare_first; got ok '$answered_ok' bare head '$bare_after' plans head '$plans_after' saved '$saved' head before '$plans_before' bare head while the remote was gone '$refused_head' answer: $ans"
    fi
    stop_resident
    start_resident
}

# R-A1 (R1.3 S4b): the audit row of an imported audit in the snapshot says awaitsSignature true while the sprint is only imported by his host command import_sprint
# (a FOUND sprint, no Import order in work: nothing is signed), and false when the sprint is found with an Import order in work (sprint two: the order is given and handed on
# to the chat, one sprint_found call enters the sprint OPEN, signs the audit and the sign-off line; the sign-off shows as an entry of way FILE at the SPEC step, standing open).
# sign_import is gone. FINAL CONSUMER: the snapshot read back through _jawata/project/snapshot (the rows the page draws).
check_stage2_awaits_signature_front_door() {
    local name="stage2-awaits-signature-front-door" plans="$WS/plans-s2awaits" sp="28e2e-s2awaits" sp2="28e2e-s2awaits-order" dir found found2 ans ans2 before_sign after_sign import_ok order_ok order_open standing2 ways2 entries2
    dir="$plans/$sp"
    rm -rf "$plans"
    mkdir -p "$dir/evidence"
    printf '# brainstorm\nthe sprint as it stood\n' > "$dir/brainstorm.md"
    printf '# spec\nthe spec as it was signed\n' > "$dir/spec.md"
    printf '# plan\nthe plan as it was approved\n' > "$dir/plan.md"
    printf 'the spec audit of the sprint\nVERDICT: SIGN-OFF\n' > "$dir/evidence/spec-audit.md"
    printf 'GATE 1: he signed the spec\n' > "$dir/evidence/gate1-signoff.md"
    stop_resident
    start_resident "-Djawata.plans.folder=$plans"
    found="$(call project '{"action":"sprint_found","name":"'"$sp"'","documents":{"brainstorm":"'"$dir"'/brainstorm.md","spec":"'"$dir"'/spec.md","plan":"'"$dir"'/plan.md"},"stages":[{"id":"s2aw-1","title":"first stage","origin":"from the plan","releaseAdvice":"no","releaseReason":"s2 harness"}],"audits":[{"gate":"RAW_SPEC","file":"'"$dir"'/evidence/spec-audit.md"}],"signOffs":[{"documentStep":"SPEC","file":"'"$dir"'/evidence/gate1-signoff.md"}]}')"
    answered "$name" "$found" && true
    s2_drive '[{"op":"snapshot"},{"op":"command","name":"import_sprint","arguments":{"sprint":"'"$sp"'"}},{"op":"snapshot"}]' > "$WS/s2-awaits.json"
    ans="$(head -c 1200 "$WS/s2-awaits.json")"
    answered "$name" "$ans" && true
    import_ok="$(s2_py "$WS/s2-awaits.json" 'R[1]["result"].get("ok")')"
    before_sign="$(s2_py "$WS/s2-awaits.json" '[a.get("awaitsSignature") for s in R[2]["result"]["sprints"] if s["name"] == A[0] for a in s["audits"]]' "$sp")"
    # sprint two: the same documents under another name, with an Import order given and handed on to the chat (it stays in work in the record when the chat ends)
    s2_chat '[{"op":"command","name":"give_order","arguments":{"kind":"IMPORT","subject":""}},{"op":"snapshot","until":["OPEN"]}]' > "$WS/s2-awaits-order.json"
    order_ok="$(s2_py "$WS/s2-awaits-order.json" 'R[0]["result"].get("ok")')"
    order_open="$(s2_py "$WS/s2-awaits-order.json" '[o["state"] for o in R[1]["result"]["orders"]]')"
    found2="$(call project '{"action":"sprint_found","name":"'"$sp2"'","documents":{"brainstorm":"'"$dir"'/brainstorm.md","spec":"'"$dir"'/spec.md","plan":"'"$dir"'/plan.md"},"stages":[{"id":"s2aw-2","title":"first stage","origin":"from the plan","releaseAdvice":"no","releaseReason":"s2 harness"}],"audits":[{"gate":"RAW_SPEC","file":"'"$dir"'/evidence/spec-audit.md"}],"signOffs":[{"documentStep":"SPEC","file":"'"$dir"'/evidence/gate1-signoff.md"}]}')"
    answered "$name" "$found2" && true
    s2_drive '[{"op":"snapshot"}]' > "$WS/s2-awaits2.json"
    ans2="$(head -c 1200 "$WS/s2-awaits2.json")"
    answered "$name" "$ans2" && true
    after_sign="$(s2_py "$WS/s2-awaits2.json" '[a.get("awaitsSignature") for s in R[0]["result"]["sprints"] if s["name"] == A[0] for a in s["audits"]]' "$sp2")"
    standing2="$(s2_py "$WS/s2-awaits2.json" '[s.get("standing") for s in R[0]["result"]["sprints"] if s["name"] == A[0]]' "$sp2")"
    entries2="$(s2_py "$WS/s2-awaits2.json" '[len(p["entries"]) for s in R[0]["result"]["sprints"] if s["name"] == A[0] for p in s["documentSteps"] if p["documentStep"] == "SPEC"]' "$sp2")"
    ways2="$(s2_py "$WS/s2-awaits2.json" '[e["way"] for s in R[0]["result"]["sprints"] if s["name"] == A[0] for p in s["documentSteps"] if p["documentStep"] == "SPEC" for e in p["entries"]]' "$sp2")"
    if [ "$before_sign" = "[True]" ] && [ "$import_ok" = "True" ] && [ "$order_ok" = "True" ] && [ "$order_open" = "['OPEN']" ] \
        && [ "$after_sign" = "[False]" ] && [ "$standing2" = "['open']" ] && [ "$entries2" = "[1]" ] && [ "$ways2" = "['FILE']" ]; then
        pass "$name the audit row of the imported audit of $sp (found, import_sprint, no Import order) says awaitsSignature true; with an Import order in work one sprint_found of $sp2 enters it $standing2 with the audit awaitsSignature false and the SPEC sign-off as one entry of way $ways2"
    else
        fail "$name wanted awaitsSignature [True] after import_sprint (ok true) and, for $sp2 found with an Import order given (ok true, ['OPEN']) in work, [False], standing ['open'], one SPEC entry of way ['FILE']; got '$before_sign', import ok '$import_ok', order ok '$order_ok' states '$order_open', then '$after_sign', standing '$standing2', entries '$entries2', ways '$ways2'; sprint_found two: $(printf '%s' "$found2" | head -c 400) answers: $ans2"
    fi
    stop_resident
    start_resident
}
# --- b2-front-doors (FX-E6, audit C-B2-3 F6): the front doors the B2 cut added, through the person's client (s2_drive / s2_py above) and the brain's project tool ---
# PM3: his host command use_plans_folder, the one engine call the button and the right click both make. A folder that exists is taken (twice, the second
# while nothing runs), a path that is no folder is refused with a reason and the earlier folder stays. FINAL CONSUMER: the snapshot's plansFolder, read back.
# Not driven here (L2's, home: the chat's plug-in tests): the button and the right click of the editor that send the command.
check_b2_plans_folder_front_door() {
    local name="b2-plans-folder-front-door" a="$WS/plans-b2pf-a" b="$WS/plans-b2pf-b" c="$WS/plans-b2pf-c" notfolder="$WS/b2pf-not-a-folder.txt"
    local ans at_start first_ok at_first second_ok at_second refused_ok refused_why at_refused file_in_c="no"
    rm -rf "$a" "$b" "$c" "$notfolder"
    mkdir -p "$a" "$b" "$c"
    printf 'a file, not a folder\n' > "$notfolder"
    stop_resident
    start_resident "-Djawata.plans.folder=$a"
    s2_drive '[{"op":"snapshot"},{"op":"command","name":"use_plans_folder","arguments":{"path":"'"$b"'"}},{"op":"snapshot"},{"op":"command","name":"use_plans_folder","arguments":{"path":"'"$c"'"}},{"op":"snapshot"},{"op":"command","name":"use_plans_folder","arguments":{"path":"'"$notfolder"'"}},{"op":"snapshot"}]' > "$WS/b2pf.json"
    ans="$(head -c 1500 "$WS/b2pf.json")"
    answered "$name" "$ans" && true
    at_start="$(s2_py "$WS/b2pf.json" 'R[0]["result"].get("plansFolder")')"
    first_ok="$(s2_py "$WS/b2pf.json" 'R[1]["result"].get("ok")')"
    at_first="$(s2_py "$WS/b2pf.json" 'R[2]["result"].get("plansFolder")')"
    second_ok="$(s2_py "$WS/b2pf.json" 'R[3]["result"].get("ok")')"
    at_second="$(s2_py "$WS/b2pf.json" 'R[4]["result"].get("plansFolder")')"
    refused_ok="$(s2_py "$WS/b2pf.json" 'R[5]["result"].get("ok")')"
    refused_why="$(s2_py "$WS/b2pf.json" 'R[5]["result"].get("refused")')"
    at_refused="$(s2_py "$WS/b2pf.json" 'R[6]["result"].get("plansFolder")')"
    [ -f "$c/project-control.json" ] && file_in_c="yes"
    if [ "$at_start" = "$a" ] && [ "$first_ok" = "True" ] && [ "$at_first" = "$b" ] && [ "$second_ok" = "True" ] && [ "$at_second" = "$c" ] \
        && [ "$refused_ok" = "False" ] && printf '%s' "$refused_why" | grep -qF 'a plans folder is a folder that exists' && [ "$at_refused" = "$c" ] && [ "$file_in_c" = "yes" ]; then
        pass "$name use_plans_folder ok for $b then $c (the snapshot's plansFolder named each), a path that is no folder was refused ('$refused_why') and the snapshot kept naming $c"
    else
        fail "$name wanted plansFolder $a at the start, then $b and $c after two ok commands, a refusal 'a plans folder is a folder that exists' for $notfolder and plansFolder still $c; got start '$at_start' first ok '$first_ok' '$at_first' second ok '$second_ok' '$at_second' refused ok '$refused_ok' why '$refused_why' folder then '$at_refused' record file in c '$file_in_c' answers: $ans"
    fi
    stop_resident
    start_resident
}

# PM4: his host command start_sprint with a brainstorm document inside the plans folder makes a sprint the record did not hold; a path that does not exist is
# refused with a reason that names it. FINAL CONSUMER: the snapshot's list of sprints, read back before and after. Not driven here (L2's, home: the chat's
# plug-in tests): the right click on the document in the editor that sends the command.
check_b2_start_sprint_front_door() {
    local name="b2-start-sprint-front-door" plans="$WS/plans-b2start" folder_name="b2start-sprint" doc missing ans started_ok new_sprints refused_ok refused_names
    doc="$plans/$folder_name/brainstorm.md"
    missing="$plans/b2start-nowhere/brainstorm.md"
    rm -rf "$plans"
    mkdir -p "$plans/$folder_name"
    printf '# brainstorm\nthe sprint as it stands\n' > "$doc"
    stop_resident
    start_resident "-Djawata.plans.folder=$plans"
    s2_drive '[{"op":"snapshot"},{"op":"command","name":"start_sprint","arguments":{"document":"'"$doc"'"}},{"op":"snapshot"},{"op":"command","name":"start_sprint","arguments":{"document":"'"$missing"'"}}]' > "$WS/b2start.json"
    ans="$(head -c 1500 "$WS/b2start.json")"
    answered "$name" "$ans" && true
    started_ok="$(s2_py "$WS/b2start.json" 'R[1]["result"].get("ok")')"
    new_sprints="$(s2_py "$WS/b2start.json" 'sorted(set(s["name"] for s in R[2]["result"]["sprints"]) - set(s["name"] for s in R[0]["result"]["sprints"]))')"
    refused_ok="$(s2_py "$WS/b2start.json" 'R[3]["result"].get("ok")')"
    refused_names="$(s2_py "$WS/b2start.json" 'A[0] in R[3]["result"].get("refused", "")' "$missing")"
    if [ "$started_ok" = "True" ] && [ "$new_sprints" = "['$folder_name']" ] && [ "$refused_ok" = "False" ] && [ "$refused_names" = "True" ]; then
        pass "$name start_sprint of $doc answered ok and the snapshot holds a sprint that was not there before: $new_sprints; the same command for $missing was refused with a reason that names the path"
    else
        fail "$name wanted start_sprint ok true and exactly one new sprint ['$folder_name'] in the snapshot, then a refusal naming $missing; got ok '$started_ok' new sprints '$new_sprints' refused ok '$refused_ok' names the path '$refused_names' answers: $ans"
    fi
    stop_resident
    start_resident
}

# PM5, D25: his host command give_order enters an order that waits (here a refresh, then an import: a second refresh while one waits writes nothing), and
# withdraw_order ends one that waits so that it is no longer waiting; the id of no order is refused. FINAL CONSUMER: the snapshot's orders, read back.
# Not driven here: the order handed on to main at the turn boundary of a chat session needs a brain; it is covered by the unit classes RefreshOrderHandOnTest
# and RefreshMovesAStepTest and is L2's (home: the chat's session tests, where a session ends a turn).
check_b2_order_front_door() {
    local name="b2-order-front-door" plans="$WS/plans-b2order" ans second ans2 refresh_ok refresh_states refresh_word import_ok import_id withdraw_ok after_states refresh_after nowhere_ok nowhere_why
    rm -rf "$plans"
    mkdir -p "$plans"
    stop_resident
    start_resident "-Djawata.plans.folder=$plans"
    s2_drive '[{"op":"snapshot"},{"op":"command","name":"give_order","arguments":{"kind":"REFRESH","subject":""}},{"op":"snapshot"},{"op":"command","name":"give_order","arguments":{"kind":"IMPORT","subject":""}},{"op":"snapshot"}]' > "$WS/b2order-1.json"
    ans="$(head -c 1500 "$WS/b2order-1.json")"
    answered "$name" "$ans" && true
    refresh_ok="$(s2_py "$WS/b2order-1.json" 'R[1]["result"].get("ok")')"
    refresh_states="$(s2_py "$WS/b2order-1.json" '[o["state"] for o in R[2]["result"]["orders"] if o["kind"] == "REFRESH"]')"
    refresh_word="$(s2_py "$WS/b2order-1.json" 'R[2]["result"]["refresh"]["state"]')"
    import_ok="$(s2_py "$WS/b2order-1.json" 'R[3]["result"].get("ok")')"
    import_id="$(s2_py "$WS/b2order-1.json" 'next(o["id"] for o in R[4]["result"]["orders"] if o["kind"] == "IMPORT" and o["state"] == "WAITING")')"
    s2_drive '[{"op":"command","name":"withdraw_order","arguments":{"order":"'"$import_id"'"}},{"op":"snapshot"},{"op":"command","name":"withdraw_order","arguments":{"order":"o9999"}}]' > "$WS/b2order-2.json"
    ans2="$(head -c 1500 "$WS/b2order-2.json")"
    answered "$name" "$ans2" && true
    withdraw_ok="$(s2_py "$WS/b2order-2.json" 'R[0]["result"].get("ok")')"
    after_states="$(s2_py "$WS/b2order-2.json" '[o["state"] for o in R[1]["result"]["orders"] if o["id"] == A[0]]' "$import_id")"
    refresh_after="$(s2_py "$WS/b2order-2.json" '[o["state"] for o in R[1]["result"]["orders"] if o["kind"] == "REFRESH"]')"
    nowhere_ok="$(s2_py "$WS/b2order-2.json" 'R[2]["result"].get("ok")')"
    nowhere_why="$(s2_py "$WS/b2order-2.json" 'R[2]["result"].get("refused")')"
    if [ "$refresh_ok" = "True" ] && [ "$refresh_states" = "['WAITING']" ] && [ "$refresh_word" = "waiting" ] && [ "$import_ok" = "True" ] && [ -n "$import_id" ] \
        && [ "$withdraw_ok" = "True" ] && [ "$after_states" = "['ENDED']" ] && [ "$refresh_after" = "['WAITING']" ] \
        && [ "$nowhere_ok" = "False" ] && printf '%s' "$nowhere_why" | grep -qF 'no order o9999'; then
        pass "$name give_order REFRESH ok and the snapshot shows it WAITING (refresh '$refresh_word'); a second order $import_id (IMPORT) waited, withdraw_order ok and the snapshot shows it $after_states while the refresh still waits; withdraw_order of o9999 was refused ('$nowhere_why')"
    else
        fail "$name wanted a REFRESH order WAITING, an IMPORT order waiting then withdrawn (ENDED) with the refresh still WAITING, and a refusal 'no order o9999'; got refresh ok '$refresh_ok' states '$refresh_states' word '$refresh_word' import ok '$import_ok' id '$import_id' withdraw ok '$withdraw_ok' after '$after_states' refresh after '$refresh_after' nowhere ok '$nowhere_ok' why '$nowhere_why' answers: $ans $ans2"
    fi
    stop_resident
    start_resident
}

# Decision 4: the record file of the plans folder (project-control.json) is changed from outside the engine. A change that stays readable is taken up (the
# history says "changed outside the engine"); a change that makes the file unreadable leaves the file as it is, the snapshot's fileState and a command answer with the
# engine's sentence ("<file> cannot be read as a project record (<why>). Nothing in the file is changed", PlanRecordFile#whyNotReadable) and nothing is written.
# FINAL CONSUMER: the snapshot read back through the person's client, and the file itself.
check_b2_record_outside_change_front_door() {
    local name="b2-record-outside-change-front-door" plans="$WS/plans-b2rec" sp="b2rec" file broken ans ans2 before_names after_names states history_word unreadable_state command_ok command_why names_kept file_kept="no"
    file="$plans/project-control.json"
    broken='{ "format": 2, "sprints": [ <<<<<<< broken by a hand outside the engine'
    rm -rf "$plans"
    mkdir -p "$plans"
    stop_resident
    start_resident "-Djawata.plans.folder=$plans"
    answered "$name" "$(call project '{"action":"sprint_add","name":"'"$sp"'"}')" && true
    for _ in $(seq 1 20); do [ -f "$file" ] && break; sleep 1; done
    sleep 2
    if [ ! -f "$file" ]; then
        fail "$name the record file $file was not written by the engine after sprint_add, so there is nothing to change from outside"
        stop_resident
        start_resident
        return
    fi
    python3 -I -c 'import json, sys
p = sys.argv[1]
d = json.load(open(p))
s = json.loads(json.dumps(d["sprints"][0]))
s["name"] = sys.argv[2]
d["sprints"].append(s)
json.dump(d, open(p, "w"), indent=1)' "$file" "$sp-outside"
    s2_drive '[{"op":"snapshot"}]' > "$WS/b2rec-1.json"
    ans="$(head -c 1500 "$WS/b2rec-1.json")"
    answered "$name" "$ans" && true
    after_names="$(s2_py "$WS/b2rec-1.json" 'sorted(s["name"] for s in R[0]["result"]["sprints"])')"
    states="$(s2_py "$WS/b2rec-1.json" 'R[0]["result"].get("fileState")')"
    history_word="$(s2_py "$WS/b2rec-1.json" '"changed outside the engine" in [h["name"] for h in R[0]["result"]["history"]]')"
    printf '%s' "$broken" > "$file"
    s2_drive '[{"op":"snapshot"},{"op":"command","name":"give_order","arguments":{"kind":"REFRESH","subject":""}}]' > "$WS/b2rec-2.json"
    ans2="$(head -c 1500 "$WS/b2rec-2.json")"
    answered "$name" "$ans2" && true
    unreadable_state="$(s2_py "$WS/b2rec-2.json" 'R[0]["result"].get("fileState")')"
    command_ok="$(s2_py "$WS/b2rec-2.json" 'R[1]["result"].get("ok")')"
    command_why="$(s2_py "$WS/b2rec-2.json" 'R[1]["result"].get("refused")')"
    names_kept="$(s2_py "$WS/b2rec-2.json" 'sorted(s["name"] for s in R[0]["result"]["sprints"])')"
    [ "$(cat "$file")" = "$broken" ] && file_kept="yes"
    if [ "$after_names" = "['$sp', '$sp-outside']" ] && [ "$history_word" = "True" ] && ! printf '%s' "$states" | grep -qF 'cannot be read as a project record' \
        && printf '%s' "$unreadable_state" | grep -qF 'project-control.json cannot be read as a project record (' && printf '%s' "$unreadable_state" | grep -qF 'Nothing in the file is changed' \
        && [ "$command_ok" = "False" ] && printf '%s' "$command_why" | grep -qF 'cannot be read as a project record (' && [ "$file_kept" = "yes" ] && [ "$names_kept" = "['$sp', '$sp-outside']" ]; then
        pass "$name a readable change of project-control.json from outside was taken up (sprints $after_names, history says changed outside the engine, fileState '$states'); a broken file made the snapshot's fileState and a command answer 'cannot be read as a project record (' and the file kept the broken text"
    else
        fail "$name wanted sprints ['$sp', '$sp-outside'] and the history word after a readable change and no unreadable sentence, then after broken content fileState '<file> cannot be read as a project record (' ... 'Nothing in the file is changed', a refused command with the same beginning and the file untouched; got sprints '$after_names' history word '$history_word' fileState '$states' | unreadable fileState '$unreadable_state' command ok '$command_ok' why '$command_why' sprints then '$names_kept' file kept '$file_kept' answers: $ans $ans2"
    fi
    stop_resident
    start_resident
}

# The phases: a sprint cut into two phases with the brain's project tool (phase_add), a stage placed in a phase (stage_place), the snapshot shows both phases and the
# stage in its phase; his approve_plan of a phase whose own plan has no passed audit is refused with the lock's sentence (ProjectRecord.Lock#sentence: "The plan of
# phase <p> of <sprint> waits for its audit: <state>. Type /override <sprint> plan <p> to let it through.") and the snapshot shows the phase not approved and no
# approval in the history. FINAL CONSUMER: the snapshot read back through the person's client.
check_b2_phases_front_door() {
    local name="b2-phases-front-door" plans="$WS/plans-b2phases" sp="b2phases" plan_b added phase_a phase_b stage_b ans phase_names stage_phase refused_ok refused_why approved_b approvals
    rm -rf "$plans"
    mkdir -p "$plans"
    plan_b="$plans/$sp/plan-b.md"
    stop_resident
    start_resident "-Djawata.plans.folder=$plans"
    added="$(call project '{"action":"sprint_add","name":"'"$sp"'"}')"
    answered "$name" "$added" && true
    printf '# the plan of phase B\nits own plan\n' > "$plan_b"
    phase_a="$(call project '{"action":"phase_add","sprint":"'"$sp"'","name":"A"}')"
    phase_b="$(call project '{"action":"phase_add","sprint":"'"$sp"'","name":"B","planDocument":"'"$plan_b"'"}')"
    stage_b="$(call project '{"action":"stage_add","sprint":"'"$sp"'","id":"b2p-1","title":"first stage","origin":"from the plan","releaseAdvice":"no"}')"
    call project '{"action":"stage_place","sprint":"'"$sp"'","stage":"b2p-1","phase":"A"}' > "$WS/b2phases-place.txt"
    s2_drive '[{"op":"snapshot"},{"op":"command","name":"approve_plan","arguments":{"sprint":"'"$sp"'","phase":"B"}},{"op":"snapshot"}]' > "$WS/b2phases.json"
    ans="$(head -c 1500 "$WS/b2phases.json")"
    answered "$name" "$ans" && true
    phase_names="$(s2_py "$WS/b2phases.json" '[p["name"] for s in R[0]["result"]["sprints"] if s["name"] == A[0] for p in s["phases"]]' "$sp")"
    stage_phase="$(s2_py "$WS/b2phases.json" '[st.get("phase") for s in R[0]["result"]["sprints"] if s["name"] == A[0] for st in s["stages"] if st["id"] == "b2p-1"]' "$sp")"
    refused_ok="$(s2_py "$WS/b2phases.json" 'R[1]["result"].get("ok")')"
    refused_why="$(s2_py "$WS/b2phases.json" 'R[1]["result"].get("refused")')"
    approved_b="$(s2_py "$WS/b2phases.json" '[p.get("approved") for s in R[2]["result"]["sprints"] if s["name"] == A[0] for p in s["phases"] if p["name"] == "B"]' "$sp")"
    approvals="$(s2_py "$WS/b2phases.json" '[h["name"] for h in R[2]["result"]["history"] if h["name"] == "approve_plan"]')"
    if [ "$phase_names" = "['A', 'B']" ] && [ "$stage_phase" = "['A']" ] && [ "$refused_ok" = "False" ] \
        && printf '%s' "$refused_why" | grep -qF "The plan of phase B of $sp waits for its audit: " && printf '%s' "$refused_why" | grep -qF "Type /override $sp plan B to let it through." \
        && [ "$approved_b" = "[False]" ] && [ "$approvals" = "[]" ]; then
        pass "$name the snapshot shows the phases $phase_names of $sp and stage b2p-1 in phase A; approve_plan of phase B was refused with the lock sentence ('$refused_why'), the snapshot shows phase B approved $approved_b and no approve_plan in the history"
    else
        fail "$name wanted phases ['A', 'B'], stage b2p-1 in ['A'], approve_plan of phase B refused 'The plan of phase B of $sp waits for its audit: ' ... 'Type /override $sp plan B to let it through.', phase B approved [False] and no approve_plan in the history; got phases '$phase_names' stage phase '$stage_phase' ok '$refused_ok' why '$refused_why' approved '$approved_b' approvals '$approvals' sprint_add: $(printf '%s' "$added" | head -c 200) phase_add B: $(printf '%s' "$phase_b" | head -c 200) stage_add: $(printf '%s' "$stage_b" | head -c 200) answers: $ans"
    fi
    stop_resident
    start_resident
}
# PM2: his box on a phase, and his box on the whole sprint, mark the stages they hold; unmark takes the marks off (his commands mark and unmark with a phase, or with the
# sprint alone). A sprint with phases A and B and three stages, one placed in A, one in B and one in no phase; the stages start unmarked. FINAL CONSUMER: the snapshot's
# stages (mark), read back through the person's client after each command.
check_b2_box_marks_stages_front_door() {
    local name="b2-box-marks-stages-front-door" plans="$WS/plans-b2box" sp="b2box" added ans total m0 m1 m2 m3 m4 ok1 ok3 ok5 ok7
    rm -rf "$plans"
    mkdir -p "$plans"
    stop_resident
    start_resident "-Djawata.plans.folder=$plans"
    added="$(call project '{"action":"sprint_add","name":"'"$sp"'"}')"
    answered "$name" "$added" && true
    call project '{"action":"phase_add","sprint":"'"$sp"'","name":"A"}' > "$WS/b2box-phase-a.txt"
    call project '{"action":"phase_add","sprint":"'"$sp"'","name":"B"}' > "$WS/b2box-phase-b.txt"
    local id
    for id in 1 2 3; do
        call project '{"action":"stage_add","sprint":"'"$sp"'","id":"b2x-'"$id"'","title":"stage '"$id"'","origin":"from the plan","releaseAdvice":"no"}' > "$WS/b2box-stage-$id.txt"
    done
    call project '{"action":"stage_place","sprint":"'"$sp"'","stage":"b2x-1","phase":"A"}' > "$WS/b2box-place-1.txt"
    call project '{"action":"stage_place","sprint":"'"$sp"'","stage":"b2x-2","phase":"B"}' > "$WS/b2box-place-2.txt"
    s2_drive '[{"op":"snapshot"},{"op":"command","name":"mark","arguments":{"sprint":"'"$sp"'","phase":"A"}},{"op":"snapshot"},{"op":"command","name":"mark","arguments":{"sprint":"'"$sp"'"}},{"op":"snapshot"},{"op":"command","name":"unmark","arguments":{"sprint":"'"$sp"'","phase":"B"}},{"op":"snapshot"},{"op":"command","name":"unmark","arguments":{"sprint":"'"$sp"'"}},{"op":"snapshot"}]' > "$WS/b2box.json"
    ans="$(head -c 1500 "$WS/b2box.json")"
    answered "$name" "$ans" && true
    total="$(s2_py "$WS/b2box.json" '[len(s["stages"]) for s in R[0]["result"]["sprints"] if s["name"] == A[0]]' "$sp")"
    m0="$(s2_py "$WS/b2box.json" 'sorted(st["id"] for s in R[0]["result"]["sprints"] if s["name"] == A[0] for st in s["stages"] if st["mark"])' "$sp")"
    m1="$(s2_py "$WS/b2box.json" 'sorted(st["id"] for s in R[2]["result"]["sprints"] if s["name"] == A[0] for st in s["stages"] if st["mark"])' "$sp")"
    m2="$(s2_py "$WS/b2box.json" 'sorted(st["id"] for s in R[4]["result"]["sprints"] if s["name"] == A[0] for st in s["stages"] if st["mark"])' "$sp")"
    m3="$(s2_py "$WS/b2box.json" 'sorted(st["id"] for s in R[6]["result"]["sprints"] if s["name"] == A[0] for st in s["stages"] if st["mark"])' "$sp")"
    m4="$(s2_py "$WS/b2box.json" 'sorted(st["id"] for s in R[8]["result"]["sprints"] if s["name"] == A[0] for st in s["stages"] if st["mark"])' "$sp")"
    ok1="$(s2_py "$WS/b2box.json" 'R[1]["result"].get("ok")')"
    ok3="$(s2_py "$WS/b2box.json" 'R[3]["result"].get("ok")')"
    ok5="$(s2_py "$WS/b2box.json" 'R[5]["result"].get("ok")')"
    ok7="$(s2_py "$WS/b2box.json" 'R[7]["result"].get("ok")')"
    if [ "$total" = "[3]" ] && [ "$m0" = "[]" ] && [ "$ok1" = "True" ] && [ "$m1" = "['b2x-1']" ] && [ "$ok3" = "True" ] && [ "$m2" = "['b2x-1', 'b2x-2', 'b2x-3']" ] \
        && [ "$ok5" = "True" ] && [ "$m3" = "['b2x-1', 'b2x-3']" ] && [ "$ok7" = "True" ] && [ "$m4" = "[]" ]; then
        pass "$name of $total stages none was marked at first; mark of phase A marked $m1; mark of the sprint marked $m2; unmark of phase B left $m3 marked; unmark of the sprint left $m4 marked (every command ok)"
    else
        fail "$name wanted 3 stages, marks [] then ['b2x-1'] (mark phase A) then all three (mark sprint) then ['b2x-1', 'b2x-3'] (unmark phase B) then [] (unmark sprint), every command ok; got stages '$total' marks '$m0' '$m1' '$m2' '$m3' '$m4' ok '$ok1' '$ok3' '$ok5' '$ok7' sprint_add: $(printf '%s' "$added" | head -c 200) answers: $ans"
    fi
    stop_resident
    start_resident
}

# E4a: the plan of a phase that has a plan document of its own is not shown as waiting for his approval, and his approve_plan of it is refused, until its spec to plan
# audit passed (R1.3 S4b: with his Import order in work, sprint_found of a sprint with phase B takes an audits item {gate SPEC_PLAN, phase B, file with VERDICT: SIGN-OFF}
# and the audit counts at once for phase B's own plan; sign_import is gone, and without the phase on the item the audit counts for the sprint's plan only). The before
# state is the sprint b2approve (phase B, no audit), the after state the sprint b2approve-audited (phase B with its audit): its snapshot's waitingForYou holds one approvePlan
# row of the phase with the engine's sentence, and his approve_plan is applied, the phase shows approved, the row is gone and the history holds the approval.
# FINAL CONSUMER: the snapshot read back through the person's client.
check_b2_phase_plan_approval_front_door() {
    local name="b2-phase-plan-approval-front-door" plans="$WS/plans-b2approve" sp="b2approve" sp2="b2approve-audited" plan_b audit_b plan_b2 added phase_b ans order_state
    local approve_why rows_a rows_a2 refused_ok refused_why audit_ok import_ok rows_b approved_b rows_c approved_c approvals approve_ok
    rm -rf "$plans"
    mkdir -p "$plans/$sp" "$plans/$sp2"
    plan_b="$plans/$sp/plan-b.md"
    plan_b2="$plans/$sp2/plan-b.md"
    audit_b="$plans/$sp2/audit-b.md"
    stop_resident
    start_resident "-Djawata.plans.folder=$plans"
    printf '# the plan of phase B\nits own plan\n' > "$plan_b"
    printf '# the plan of phase B\nits own plan\n' > "$plan_b2"
    printf '# the audit of the plan of phase B\nthe plan holds.\nVERDICT: SIGN-OFF\n' > "$audit_b"
    # R1.3 S4b: the Import order is given and handed on, then sprint_found makes each sprint OPEN in one call: $sp with phase B and no audit, $sp2 with phase B and its audit of the gate SPEC_PLAN named with "phase":"B", which counts at once for phase B's plan
    s2_chat '[{"op":"command","name":"give_order","arguments":{"kind":"IMPORT","subject":""}},{"op":"snapshot","until":["OPEN"]}]' > "$WS/b2approve-order.json"
    order_state="$(s2_py "$WS/b2approve-order.json" '(R[0]["result"].get("ok"), [o["state"] for o in R[1]["result"]["orders"]])')"
    added="$(call project '{"action":"sprint_found","name":"'"$sp"'","phases":[{"name":"B","plan":"'"$plan_b"'"}]}')"
    answered "$name" "$added" && true
    phase_b="$(call project '{"action":"sprint_found","name":"'"$sp2"'","phases":[{"name":"B","plan":"'"$plan_b2"'"}],"audits":[{"gate":"SPEC_PLAN","phase":"B","file":"'"$audit_b"'"}]}')"
    answered "$name" "$phase_b" && true
    s2_drive '[{"op":"snapshot"},{"op":"command","name":"approve_plan","arguments":{"sprint":"'"$sp"'","phase":"B"}},{"op":"snapshot"},{"op":"command","name":"approve_plan","arguments":{"sprint":"'"$sp2"'","phase":"B"}},{"op":"snapshot"}]' > "$WS/b2approve.json"
    ans="$(head -c 1500 "$WS/b2approve.json")"
    answered "$name" "$ans" && true
    rows_a="$(s2_py "$WS/b2approve.json" '[w for w in R[0]["result"]["waitingForYou"] if w["kind"] == "approvePlan" and w.get("phase") == "B" and w.get("sprint") == A[0]]' "$sp")"
    refused_ok="$(s2_py "$WS/b2approve.json" 'R[1]["result"].get("ok")')"
    refused_why="$(s2_py "$WS/b2approve.json" 'R[1]["result"].get("refused")')"
    rows_a2="$(s2_py "$WS/b2approve.json" '[w for w in R[2]["result"]["waitingForYou"] if w["kind"] == "approvePlan" and w.get("phase") == "B" and w.get("sprint") == A[0]]' "$sp")"
    audit_ok="$order_state"
    import_ok="True"
    rows_b="$(s2_py "$WS/b2approve.json" '[w["reason"] for w in R[0]["result"]["waitingForYou"] if w["kind"] == "approvePlan" and w.get("phase") == "B" and w.get("sprint") == A[0]]' "$sp2")"
    approved_b="$(s2_py "$WS/b2approve.json" '[p.get("approved") for s in R[2]["result"]["sprints"] if s["name"] == A[0] for p in s["phases"] if p["name"] == "B"]' "$sp2")"
    approve_ok="$(s2_py "$WS/b2approve.json" 'R[3]["result"].get("ok")')"
    approve_why="$(s2_py "$WS/b2approve.json" 'R[3]["result"].get("refused")')"
    rows_c="$(s2_py "$WS/b2approve.json" '[w for w in R[4]["result"]["waitingForYou"] if w["kind"] == "approvePlan" and w.get("phase") == "B" and w.get("sprint") == A[0]]' "$sp2")"
    approved_c="$(s2_py "$WS/b2approve.json" '[p.get("approved") for s in R[4]["result"]["sprints"] if s["name"] == A[0] for p in s["phases"] if p["name"] == "B"]' "$sp2")"
    approvals="$(s2_py "$WS/b2approve.json" '[h["name"] for h in R[4]["result"]["history"] if h["name"] == "approve_plan"]')"
    if [ "$rows_a" = "[]" ] && [ "$rows_a2" = "[]" ] && [ "$refused_ok" = "False" ] && printf '%s' "$refused_why" | grep -qF "The plan of phase B of $sp waits for its audit" \
        && [ "$audit_ok" = "(True, ['OPEN'])" ] && [ "$import_ok" = "True" ] && [ "$rows_b" = "['the plan of phase B waits for his approval']" ] && [ "$approved_b" = "[False]" ] \
        && [ "$approve_ok" = "True" ] && [ "$approved_c" = "[True]" ] && [ "$rows_c" = "[]" ] && [ "$approvals" = "['approve_plan']" ]; then
        pass "$name before any audit phase B's plan was not shown as waiting and approve_plan was refused ('$refused_why'); after sprint_found with the Import order in work ($audit_ok) and an audits item of phase B (SIGN-OFF) the snapshot showed one approvePlan row $rows_b with phase B approved $approved_b; approve_plan ok, phase B approved $approved_c, the row gone, the history holds $approvals"
    else
        fail "$name wanted no approvePlan row for phase B and a refused approve_plan before an audit, then, with the Import order in work and a SIGN-OFF audit of phase B given to sprint_found, one row 'the plan of phase B waits for his approval' with phase B approved [False], then approve_plan ok, phase B approved [True], no row and one approve_plan in the history; got rows before '$rows_a' '$rows_a2' refused ok '$refused_ok' why '$refused_why' audit ok '$audit_ok' import ok '$import_ok' rows after '$rows_b' approved '$approved_b' approve ok '$approve_ok' ('$approve_why') approved then '$approved_c' rows then '$rows_c' approvals '$approvals' sprint_found b2approve: $(printf '%s' "$added" | head -c 200) sprint_found b2approve-audited: $(printf '%s' "$phase_b" | head -c 200) answers: $ans"
    fi
    stop_resident
    start_resident
}

# PM5, D25: an order for work is handed to the person's chat when it is idle and the next one only when the first is done: his give_order IMPORT is handed on at once to the
# open chat (state OPEN, AcpServer#handOnAnOrderByItself), a second order (REFRESH) waits and a message of the person's, whose turn ends, hands on nothing while the first is in work;
# the brain's project call order_done makes the first order USED, and the end of the next turn of the chat hands on the second (OPEN). The stand-in brain of this script (JAWATA_AGENT_BRAIN)
# answers each turn. FINAL CONSUMER: the snapshot's orders, read back through the same chat session.
check_b2_order_done_hands_on_front_door() {
    local name="b2-order-done-hands-on-front-door" plans="$WS/plans-b2done" ans none given1 first_open given2 states_two states_after_turn done_ok done_success states_done states_end kinds_end
    rm -rf "$plans"
    mkdir -p "$plans"
    stop_resident
    start_resident "-Djawata.plans.folder=$plans"
    s2_chat '[{"op":"snapshot"},{"op":"command","name":"give_order","arguments":{"kind":"IMPORT","subject":""}},{"op":"snapshot","until":["OPEN"]},{"op":"command","name":"give_order","arguments":{"kind":"REFRESH","subject":""}},{"op":"snapshot","until":["OPEN","WAITING"]},{"op":"prompt","text":"a message of the person while the first order is in work"},{"op":"wait","seconds":3},{"op":"snapshot"},{"op":"order_done","index":0},{"op":"snapshot"},{"op":"prompt","text":"a message of the person after the first order is done"},{"op":"snapshot","until":["USED","OPEN"]}]' > "$WS/b2done.json"
    ans="$(head -c 2500 "$WS/b2done.json")"
    answered "$name" "$ans" && true
    none="$(s2_py "$WS/b2done.json" '[o["state"] for o in R[0]["result"]["orders"]]')"
    given1="$(s2_py "$WS/b2done.json" 'R[1]["result"].get("ok")')"
    first_open="$(s2_py "$WS/b2done.json" '[o["state"] for o in R[2]["result"]["orders"]]')"
    given2="$(s2_py "$WS/b2done.json" 'R[3]["result"].get("ok")')"
    states_two="$(s2_py "$WS/b2done.json" '[o["state"] for o in R[4]["result"]["orders"]]')"
    states_after_turn="$(s2_py "$WS/b2done.json" '[o["state"] for o in R[7]["result"]["orders"]]')"
    done_ok="$(s2_py "$WS/b2done.json" 'R[8]["result"].get("success")')"
    states_done="$(s2_py "$WS/b2done.json" '[o["state"] for o in R[9]["result"]["orders"]]')"
    states_end="$(s2_py "$WS/b2done.json" '[o["state"] for o in R[11]["result"]["orders"]]')"
    kinds_end="$(s2_py "$WS/b2done.json" '[o["kind"] for o in R[11]["result"]["orders"]]')"
    if [ "$none" = "[]" ] && [ "$given1" = "True" ] && [ "$first_open" = "['OPEN']" ] && [ "$given2" = "True" ] && [ "$states_two" = "['OPEN', 'WAITING']" ] \
        && [ "$states_after_turn" = "['OPEN', 'WAITING']" ] && [ "$done_ok" = "True" ] && [ "$states_done" = "['USED', 'WAITING']" ] \
        && [ "$states_end" = "['USED', 'OPEN']" ] && [ "$kinds_end" = "['IMPORT', 'REFRESH']" ]; then
        pass "$name the first order $kinds_end was handed on at once ($first_open), the second waited ($states_two) and stayed waiting through a turn of the chat ($states_after_turn); order_done made the first USED ($states_done) and the end of the next turn handed on the second ($states_end)"
    else
        fail "$name wanted orders [] at first, IMPORT given ok and ['OPEN'], REFRESH given ok and ['OPEN', 'WAITING'], still ['OPEN', 'WAITING'] after a turn, order_done success and ['USED', 'WAITING'], then ['USED', 'OPEN'] after the next turn; got first '$none' given '$given1' open '$first_open' given '$given2' two '$states_two' after turn '$states_after_turn' done '$done_ok' then '$states_done' end '$states_end' kinds '$kinds_end' answers: $ans"
    fi
    stop_resident
    start_resident
}
# --- end of b2-front-doors ---
# --- end of stage2-shared ---

call_file() {   # call_file <tool> <file-with-json-args> — for large payloads
    local body="$WS/body.json"
    python3 - "$1" "$2" > "$body" << 'PY'
import json, sys
tool, argfile = sys.argv[1], sys.argv[2]
print(json.dumps({"jsonrpc": "2.0", "id": 1, "method": "tools/call",
                  "params": {"name": tool, "arguments": json.load(open(argfile))}}))
PY
    curl -s --max-time 180 -X POST "http://127.0.0.1:$PORT/mcp" \
        -H "Authorization: Bearer $TOKEN" -H "Mcp-Session-Id: e2e-$$" \
        -H 'Content-Type: application/json' \
        -d @"$body" | sed 's/\\"/"/g'
}

tool_names() {   # every registered tool name, space-separated — so a count
                 # mismatch says WHICH tools are there, not only how many
    curl -s --max-time 60 -X POST "http://127.0.0.1:$PORT/mcp" \
        -H "Authorization: Bearer $TOKEN" -H "Mcp-Session-Id: e2e-$$" \
        -H 'Content-Type: application/json' \
        -d '{"jsonrpc":"2.0","id":1,"method":"tools/list","params":{}}' \
        | grep -oE '"name":"[a-z_]+"' | cut -d'"' -f4 | sort -u | tr '\n' ' '
}

rpc() {   # rpc <method> <json-params> -> the raw JSON-RPC answer, UNESCAPED like call (a method that is not a tool call)
    curl -s --max-time 60 -X POST "http://127.0.0.1:$PORT/mcp" \
        -H "Authorization: Bearer $TOKEN" -H "Mcp-Session-Id: e2e-$$" \
        -H 'Content-Type: application/json' \
        -d "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"$1\",\"params\":$2}" \
        | sed 's/\\"/"/g'
}

no_score() {   # 27a: no similarity number in any user-facing payload
    if printf '%s' "$2" | grep -qE '0\.[0-9]{2}'; then
        fail "no-similarity-number $1 leaked a similarity number"
    else
        pass "no-similarity-number $1 carries no similarity number"
    fi
}

echo "end-to-end test — against $JAR"

# Sprint 28h, S7a: the brain the agent hires for the principal seat is named by one setting. The gate names a stand-in ACP agent (a few
# lines of python that speak the protocol over stdio), so the production path from a host's prompt to a hired brain and back runs on the
# real listener without any vendor's brain; that a vendor's brain does the same is the stage's live exit, run separately.
cat > "$WS/e2e-brain.py" <<'PY'
import json, sys
for line in sys.stdin:
    m = json.loads(line)
    i, method = m.get("id"), m.get("method")
    def reply(result):
        print(json.dumps({"jsonrpc": "2.0", "id": i, "result": result}), flush=True)
    if method == "initialize":
        reply({"protocolVersion": 1, "agentCapabilities": {"loadSession": False, "mcpCapabilities": {"http": True}}})
    elif method == "session/new":
        reply({"sessionId": "e2e-brain-session"})
    elif method == "session/prompt":
        print(json.dumps({"jsonrpc": "2.0", "method": "session/update", "params": {"sessionId": "e2e-brain-session",
              "update": {"sessionUpdate": "agent_message_chunk", "content": {"type": "text", "text": "the e2e brain answered"}}}}), flush=True)
        reply({"stopReason": "end_turn"})
PY
export JAWATA_AGENT_BRAIN="{\"command\":[\"python3\",\"$WS/e2e-brain.py\"],\"env\":{}}"

# Sprint 28h, S12 (D29 category C): the folder of seat files whose schedules the engine fires. One seat declares a schedule that is due every
# minute and a brain that leaves a marker; the control has the same kind of brain and no schedule. The check further down waits for the
# marker, so a resident that never starts the scheduler, or never hires a due seat through the hire tool, fails there.
SCHED_DIR="$WS/e2e-sched-seats"
mkdir -p "$SCHED_DIR"
printf '#!/bin/sh\ntouch "%s/sched-fired"\necho "the scheduled e2e brain ran"\n' "$WS" > "$WS/e2e-sched-brain.sh"
printf '#!/bin/sh\ntouch "%s/adhoc-fired"\necho "the ad-hoc e2e brain ran"\n' "$WS" > "$WS/e2e-adhoc-brain.sh"
chmod +x "$WS/e2e-sched-brain.sh" "$WS/e2e-adhoc-brain.sh"
printf -- '---\nname: e2e-scheduled\nbrain: script\nscript: %s/e2e-sched-brain.sh\naccepts_uncontained_writes: true\nschedule: "* * * * *"\nttl_secs: 30\n---\n\nYou are the scheduled e2e seat.\n' "$WS" > "$SCHED_DIR/e2e-scheduled.md"
printf -- '---\nname: e2e-adhoc\nbrain: script\nscript: %s/e2e-adhoc-brain.sh\naccepts_uncontained_writes: true\nttl_secs: 30\n---\n\nYou are the ad-hoc e2e seat.\n' "$WS" > "$SCHED_DIR/e2e-adhoc.md"
export JAWATA_AGENT_SEATS_DIR="$SCHED_DIR"

# Sprint 28h, S14 (D16, E13): a stand-in for the `claude` program, first on the resident's PATH, so a seat declared as brain: claude-code is
# started as a few lines of shell that keep the command line it was started with and answer. The promise below reads that command line.
GROUND_BIN="$WS/e2e-ground-bin"
mkdir -p "$GROUND_BIN"
printf '#!/bin/sh\nprintf "%%s\\n" "$@" > "%s/ground-argv"\necho "{\\"type\\":\\"result\\",\\"result\\":\\"done\\"}"\n' "$WS" > "$GROUND_BIN/claude"
chmod +x "$GROUND_BIN/claude"
export PATH="$GROUND_BIN:$PATH"

# Sprint 28h, S13 (E11): a brain the engine starts over ACP. The stand-in ACP agent of the unit tests is copied here and registered under the
# brain name `cursor` (the name the seat below declares), so the hire is started through the engine's ACP client and its plan carries the
# seat's tool list; the seats of the checks above name `claude-code` and are unaffected. The marker HIREHANG keeps the hire open.
cp "$(cd "$(dirname "$0")/.." && pwd)/org.jawata.mcp.tests/test-resources/acp/FakeAcpAgent.java.txt" "$WS/FakeAcpAgent.java"
export JAWATA_AGENT_HIRE_BRAINS="{\"cursor\":{\"command\":[\"$(command -v java)\",\"$WS/FakeAcpAgent.java\"],\"env\":{\"FAKE_ACP_STATE\":\"$WS\"},\"vendor\":\"Standin\",\"model\":\"\"},\"claude-code\":{\"vendor\":\"anthropic\",\"model\":\"Haiku 5.5\"},\"script\":{\"vendor\":\"standin\",\"model\":\"script\"}}"

# Sprint 28h z53: a hire runs on the brain and model STORED for its seat and is refused when none is stored; a seat file is not a choice. The
# seats below that the checks hire each get their stored choice here, in the file the resident is told to keep it in.
printf '%s' 'e2e-ground-code=claude-code/Haiku 5.5;e2e-ground-read=claude-code/Haiku 5.5;e2e-allow=cursor/standin;e2e-scheduled=script/script;e2e-adhoc=script/script;worker=claude-code/Haiku 5.5' > "$WS/seats-brains"
export SEATS_BRAINS_FILE="$WS/seats-brains"

lane_free_port() {
    python3 -I -c 'import socket; s = socket.socket(); s.bind(("127.0.0.1", 0)); print(s.getsockname()[1]); s.close()'
}

check_anchorless_lane() {
LANE_PORT="${JAWATA_LANE_PROBE_PORT:-$(lane_free_port)}"
LANE_PROBE="$(cd "$(dirname "$0")" && pwd)/anchorless-frontdoor-probe.sh"
LANE_TRANSCRIPT="$DIST/anchorless-frontdoor-transcript.txt"
if [ -x "$LANE_PROBE" ]; then
    if JAWATA_PROBE_PORT="$LANE_PORT" \
       PROBE_TRANSCRIPT="$LANE_TRANSCRIPT" "$LANE_PROBE" "$DIST" > "$WS/lane-probe.log" 2>&1; then
        pass "anchorless-lane the nominate-decide contract answers all 12 frozen questions ($(grep -c '  ok' "$WS/lane-probe.log") claims; $(grep -c '=== REQUEST' "$LANE_TRANSCRIPT" 2>/dev/null || echo 0) front-door requests captured at $LANE_TRANSCRIPT)"
    else
        fail "anchorless-lane the anchorless contract failed over the front door:"
        sed 's/^/        /' "$WS/lane-probe.log" >&2
        if grep -q '401' "$WS/lane-probe.log"; then
            echo "anchorless-lane port $LANE_PORT is held by:" >&2
            ss -ltnp "sport = :$LANE_PORT" >&2
        fi
    fi
else
    fail "anchorless-lane the probe is missing or not executable at $LANE_PROBE"
fi
}

# JAWATA_E2E_ONLY (validated above): one resident, that one check, its ok/FAIL line, and the exit code of that check alone.
if [ -n "${JAWATA_E2E_ONLY:-}" ]; then
    start_resident
    if [ "$JAWATA_E2E_ONLY" = "stage1-no-resumption-without-a-mark" ]; then
        # this check is a block of the sequence below, not a function: the text between its two marker lines is run here, in this shell
        eval "$(sed -n '/^# --- stage1-no-resumption-without-a-mark (T4b/,/^# --- end of stage1-no-resumption-without-a-mark/p' "$0")"
    elif [ "$JAWATA_E2E_ONLY" = "stage1-host-release-order-lets-the-release-manager-publish" ] || [ "$JAWATA_E2E_ONLY" = "stage1-red-gate-pushes-nothing" ]; then
        # these two checks are top-level blocks of the sequence below that use the shared driver of the hired release manager: the driver, then the check's own block
        eval "$(sed -n '/^# --- shared driver (hired release manager)/,/^# --- end of shared driver (hired release manager) ---/p' "$0")"
        eval "$(sed -n "/^# --- $JAWATA_E2E_ONLY (T4b/,/^# --- end of $JAWATA_E2E_ONLY ---/p" "$0")"
    elif [[ "$JAWATA_E2E_ONLY" == stage3-* || "$JAWATA_E2E_ONLY" == stage2-* ]]; then
        # the stage3 checks (F5a) and the stage2 checks (R2-1a) are blocks too: the helpers they share are the blocks between the two stage3-shared markers and the two
        # stage2-shared markers, then the check's own block
        eval "$(sed -n '/^# --- stage3-shared (F5a) ---/,/^# --- end of stage3-shared ---/p' "$0")"
        eval "$(sed -n '/^# --- stage2-shared (R2-1a) ---/,/^# --- end of stage2-shared ---/p' "$0")"
        eval "$(sed -n "/^# --- $JAWATA_E2E_ONLY (\(F5[ab]\|R2-1[abc]\)) ---/,/^# --- end of $JAWATA_E2E_ONLY ---/p" "$0")"
        # a stage2 check that is a function of the stage2-shared block (such as stage2-awaits-signature-front-door) is defined by the eval above and run here
        if declare -F "check_$(printf '%s' "$JAWATA_E2E_ONLY" | tr - _)" > /dev/null; then
            "check_$(printf '%s' "$JAWATA_E2E_ONLY" | tr - _)"
        fi
    else
        "check_$(printf '%s' "$JAWATA_E2E_ONLY" | tr - _)"
    fi
    stop_resident
    printf '%s checks ok, %s failed (only %s)\n' "$PASSED" "$FAILED" "$JAWATA_E2E_ONLY"
    [ "$FAILED" -eq 0 ] && [ "$PASSED" -gt 0 ] && exit 0
    exit 1
fi

# ============================ lifecycle 1 ====================================
start_resident
check_no_java_project_not_applicable   # R1.1 5.4 (M8): before any project is loaded
check_hire_missing_folder_refused
check_stage2_retry_push_front_door
check_stage2_awaits_signature_front_door
check_b2_plans_folder_front_door
check_b2_start_sprint_front_door
check_b2_order_front_door
check_b2_record_outside_change_front_door
check_b2_phases_front_door
check_b2_box_marks_stages_front_door
check_b2_phase_plan_approval_front_door
check_b2_order_done_hands_on_front_door

# --- embedder-loaded: the embedder is loaded AND says which backend actually won ---------
H="$(call health_check '{}')"
case "$H" in
    *'"available":true'*) pass "embedder-loaded embedder available; backend reported" ;;
    *) fail "embedder-loaded embedder not available in the running product" ;;
esac

# --- agent-acp (Sprint 28h, S5): the agent answers on the running product's own listener, reached the way a host reaches it ----
# The program a host's agent setting names (`jawata.jar --acp`) is run against THIS resident under an editor's environment, and
# plays the opening of a recorded session: the handshake, a session, a prompt. Nothing here mounts the route by hand, so it is the
# production wiring (the engine putting the attached agent on its listener) that answers, and a wrong key is refused.
ACP_IN="$WS/acp-in.jsonl"
printf '%s\n' \
    '{"jsonrpc":"2.0","id":0,"method":"initialize","params":{"protocolVersion":1,"clientCapabilities":{}}}' \
    '{"jsonrpc":"2.0","id":1,"method":"session/new","params":{"cwd":"/tmp","mcpServers":[]}}' > "$ACP_IN"
ACP_OUT="$( { cat "$ACP_IN"; sleep 3; } | ELECTRON_RUN_AS_NODE=1 VSCODE_PID=1 timeout 60 java -jar "$JAR" --acp \
    --url "http://127.0.0.1:$PORT" --key "$TOKEN" 2>/dev/null )"
case "$ACP_OUT" in
    *'"agentInfo":{"name":"jawata"'*'"sessionId"'*) pass "agent-acp the resident's own listener answers the handshake and opens a session through jawata.jar --acp" ;;
    *) fail "agent-acp no handshake and session through the --acp program: $(printf '%s' "$ACP_OUT" | head -c 300)" ;;
esac
# S8 (D19), changed by 28i step 1.5 (d): the session offers no autonomy option; it offers the mode select option (team or single), single until the person sets it.
case "$ACP_OUT" in
    *'"id":"autonomy"'*) fail "agent-autonomy the new session still offers the autonomy option: $(printf '%s' "$ACP_OUT" | head -c 400)" ;;
    *'"configOptions":[{"id":"mode"'*'"type":"select","currentValue":"single","options":[{"value":"team"'*) pass "agent-autonomy a new session offers no autonomy option and the mode select option, single" ;;
    *) fail "agent-autonomy the new session does not offer the mode option set to single: $(printf '%s' "$ACP_OUT" | head -c 400)" ;;
esac
printf '%s\n' '{"jsonrpc":"2.0","id":0,"method":"initialize","params":{}}' \
    | timeout 60 java -jar "$JAR" --acp --url "http://127.0.0.1:$PORT" --key "not-the-key" >/dev/null 2>&1
ACP_REFUSED=$?
if [ "$ACP_REFUSED" = "3" ]; then
    pass "agent-acp a wrong key is refused with status 3"
else
    fail "agent-acp a wrong key ended with status $ACP_REFUSED, not 3"
fi

# --- agent-brain (Sprint 28h, S7a, E5): a prompt sent through the launcher is answered by the hired brain, not by the no-brain sentence ----
BRAIN_OUT="$(python3 - "$JAR" "$PORT" "$TOKEN" <<'PY'
import json, subprocess, sys
jar, port, token = sys.argv[1:4]
p = subprocess.Popen(["java", "-jar", jar, "--acp", "--url", "http://127.0.0.1:%s" % port, "--key", token],
                     stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.DEVNULL, text=True, bufsize=1)
def send(o):
    p.stdin.write(json.dumps(o) + "\n"); p.stdin.flush()
def until(pred):
    for line in p.stdout:
        m = json.loads(line)
        if pred(m):
            return m
send({"jsonrpc": "2.0", "id": 0, "method": "initialize", "params": {"protocolVersion": 1, "clientCapabilities": {}}})
until(lambda m: m.get("id") == 0)
send({"jsonrpc": "2.0", "id": 1, "method": "session/new", "params": {"cwd": "/tmp", "mcpServers": []}})
sid = until(lambda m: m.get("id") == 1)["result"]["sessionId"]
send({"jsonrpc": "2.0", "id": 2, "method": "session/prompt", "params": {"sessionId": sid, "prompt": [{"type": "text", "text": "hello"}]}})
text = []
def collect(m):
    if m.get("method") == "session/update":
        u = m["params"]["update"]
        if u.get("sessionUpdate") == "agent_message_chunk":
            text.append(u["content"]["text"])
    return m.get("id") == 2
until(collect)
send({"jsonrpc": "2.0", "id": 3, "method": "session/list", "params": {}})
listed = until(lambda m: m.get("id") == 3)["result"]["sessions"]
p.stdin.close()
print("".join(text))
print("RECORDED:" + str(sid in [x["sessionId"] for x in listed]))
PY
)"
case "$BRAIN_OUT" in
    *"the e2e brain answered"*) pass "agent-brain a prompt through the launcher is answered by the hired brain" ;;
    *) fail "agent-brain the prompt was not answered by the hired brain: $(printf '%s' "$BRAIN_OUT" | head -c 300)" ;;
esac
# D56 (a): the main seat's text reaches the host as the brain wrote it, once; no second session rewrites or holds it.
case "$(printf '%s' "$BRAIN_OUT" | grep -o 'the e2e brain answered' | wc -l)" in
    1) pass "agent-direct a prompt through the launcher reaches the host once, as the brain wrote it" ;;
    *) fail "agent-direct the brain's text did not reach the host exactly once: $(printf '%s' "$BRAIN_OUT" | head -c 300)" ;;
esac
# S9 (D31): the turn just answered was written to the transcript lane, and session/list returns that session.
case "$BRAIN_OUT" in
    *"RECORDED:True"*) pass "agent-history the answered prompt is in the recording and session/list returns its session" ;;
    *) fail "agent-history session/list does not return the session that was just answered: $(printf '%s' "$BRAIN_OUT" | tail -c 200)" ;;
esac

# --- access-policy (Sprint 28h, S13, E11): a place the policy does not allow is refused on the running product, for any client ----
# The resident wrote its default policy into its data folder when it started. A call naming a place no entry allows is refused
# before the tool acts, and the refusal is the same for a session that identifies itself as Cursor's as for one that does not.
# The control names a place under the scratch folder, which the default allows: it must reach the tool (which then says the file is
# not there), or a policy that refused everything would pass this check.
for who in "e2e-$$" "cursor-e2e-$$"; do
    DENIED="$(curl -s --max-time 60 -X POST "http://127.0.0.1:$PORT/mcp" -H "Authorization: Bearer $TOKEN" -H "Mcp-Session-Id: $who" \
        -H 'Content-Type: application/json' \
        -d '{"jsonrpc":"2.0","id":1,"method":"tools/call","params":{"name":"validate_syntax","arguments":{"filePath":"/root/e2e-forbidden.java"}}}' | sed 's/\\"/"/g')"
    case "$DENIED" in
        *ACCESS_DENIED*) pass "access-policy a place outside the policy is refused for session $who" ;;
        *) fail "access-policy a place outside the policy was not refused for session $who: $(printf '%s' "$DENIED" | head -c 300)" ;;
    esac
done
ALLOWED="$(call validate_syntax "{\"filePath\":\"$WS/no-such-file-e2e.java\"}")"
case "$ALLOWED" in
    *ACCESS_DENIED*) fail "access-policy CONTROL: a place under the scratch folder was refused: $(printf '%s' "$ALLOWED" | head -c 300)" ;;
    *) pass "access-policy CONTROL: a place under the scratch folder reaches the tool" ;;
esac

# --- tool-rules (Sprint 28h, S14, E12): a rule labelled tool:<name> rides that tool's answer on the running product ----
# The dispatch reads the rules lane (D23). A rule recorded through the front door reaches the NEXT call of its tool with no code change,
# amending it changes that answer, and a tool the rule does not name never carries it (the control), so a registry that attached every
# rule to every answer would fail here.
idof() { grep -oE '"id":"[^"]+"' | head -1 | cut -d'"' -f4; }
RULE_SRC="$(call experience '{"kind":"record","type":"lesson","summary":"a second permission question for a release he already ordered costs him a turn","situation":"when he has said release and I am about to ask whether to push","verdict":"failed_avoid"}' | idof)"
RULE_ID="$(call experience "{\"kind\":\"promote_rule\",\"summary\":\"E12 first wording of the tool rule\",\"situation\":\"when the gate calls health_check\",\"status\":\"accepted\",\"operation\":\"tool:health_check\",\"ids\":[\"$RULE_SRC\"]}" | idof)"
case "$(call health_check '{}')" in
    *"E12 first wording of the tool rule"*) pass "tool-rules a rule labelled for a tool rides that tool's next answer" ;;
    *) fail "tool-rules the rule recorded for health_check did not ride its answer (source '$RULE_SRC', rule '$RULE_ID')" ;;
esac
case "$(call project '{"action":"list"}')" in
    *"E12 first wording of the tool rule"*) fail "tool-rules CONTROL: a tool the rule does not name carried it" ;;
    *) pass "tool-rules CONTROL: a tool the rule does not name does not carry it" ;;
esac
call experience "{\"kind\":\"amend_rule\",\"id\":\"$RULE_ID\",\"summary\":\"E12 second wording of the tool rule\"}" > /dev/null
AFTER="$(call health_check '{}')"
case "$AFTER" in
    *"E12 second wording of the tool rule"*) pass "tool-rules amending the rule changes the next answer with no code change" ;;
    *) fail "tool-rules the amended wording did not ride the next answer: $(printf '%s' "$AFTER" | head -c 300)" ;;
esac
case "$AFTER" in
    *"E12 first wording of the tool rule"*) fail "tool-rules the superseded wording still rides the answer" ;;
    *) pass "tool-rules the superseded wording no longer rides the answer" ;;
esac
# A label naming a tool the resident publishes is asked for by that tool, so the review sweep must not list it as a dead label; a label
# naming no tool must be listed. The sweep is given a seat directory because it refuses to judge labels without one. This holds the
# engine's wiring of the published tool names into the sweep: with that wiring gone the real label below is listed too.
SEAT_DIR="$WS/e2e-seats"
mkdir -p "$SEAT_DIR"
printf -- '---\nname: worker\nbrain: claude-code\nttl_secs: 30\n---\n\nYou are the worker.\n' > "$SEAT_DIR/worker.md"
call experience "{\"kind\":\"promote_rule\",\"summary\":\"E12 rule naming a tool that does not exist\",\"situation\":\"when the gate sweeps the labels\",\"status\":\"accepted\",\"operation\":\"tool:health_chek\",\"ids\":[\"$RULE_SRC\"]}" > /dev/null
SWEEP="$(call experience "{\"kind\":\"review_sweep\",\"seats\":\"$SEAT_DIR\"}")"
case "$SWEEP" in
    *'"tool:health_chek"'*) pass "tool-rules a label naming no published tool is listed as unasked by the review sweep" ;;
    *) fail "tool-rules the sweep did not list the label of a tool that does not exist: $(printf '%s' "$SWEEP" | head -c 400)" ;;
esac
case "$SWEEP" in
    *'"tool:health_check"'*) fail "tool-rules the sweep lists the label of a PUBLISHED tool as unasked, so the tool names never reached it: $(printf '%s' "$SWEEP" | head -c 400)" ;;
    *) pass "tool-rules a label naming a published tool is not listed as unasked" ;;
esac

# --- seat-prompts (Sprint 28h, S14, E12): the seat files of the seats folder are served as MCP prompts on the running product ----
# The folder is the one the scheduler reads (JAWATA_AGENT_SEATS_DIR above). A seat with a command is offered under that command, a seat
# switched off is not (the control), the text is the seat's stance, and a seat written AFTER the engine started is offered on the next
# call with no restart, which is the host-needs-no-change property. The capability is advertised while seats exist.
INIT="$(rpc initialize '{}')"
answered "seat-prompts" "$INIT"
case "$INIT" in
    *'"prompts":{'*) pass "seat-prompts the handshake advertises the prompts capability while seats exist" ;;
    *) fail "seat-prompts the handshake does not advertise prompts although the seats folder holds seats: $(printf '%s' "$INIT" | head -c 300)" ;;
esac
printf -- '---\nname: e2e-prompt\ncommand: e2e-go\npurpose: The e2e seat served as a prompt.\n---\n\nYou are the e2e prompt seat, quokka-prompt-stance.\n' > "$SCHED_DIR/e2e-prompt.md"
printf -- '---\nname: e2e-off\ncommand: e2e-off\nenabled: false\n---\n\nYou are the switched-off e2e seat.\n' > "$SCHED_DIR/e2e-off.md"
PLIST="$(rpc prompts/list '{}')"
answered "seat-prompts" "$PLIST"
case "$PLIST" in
    *'"name":"e2e-go"'*'"title":"e2e-prompt (/e2e-go)"'*'The e2e seat served as a prompt.'*) pass "seat-prompts a seat written after the engine started is listed under its command, with its name in the title and its purpose" ;;
    *) fail "seat-prompts the seat is not listed under its command: $(printf '%s' "$PLIST" | head -c 500)" ;;
esac
case "$PLIST" in
    *'"name":"e2e-adhoc"'*'"name":"e2e-scheduled"'*) pass "seat-prompts the seats the folder already held are listed under their names" ;;
    *) fail "seat-prompts the folder's own seats are not listed: $(printf '%s' "$PLIST" | head -c 500)" ;;
esac
case "$PLIST" in
    *e2e-off*) fail "seat-prompts CONTROL: a seat switched off with enabled: false is listed" ;;
    *) pass "seat-prompts CONTROL: a seat switched off is not listed" ;;
esac
PGET="$(rpc prompts/get '{"name":"e2e-go"}')"
answered "seat-prompts" "$PGET"
case "$PGET" in
    *'"role":"user"'*'quokka-prompt-stance'*) pass "seat-prompts prompts/get returns the seat's stance as the user message" ;;
    *) fail "seat-prompts prompts/get did not return the stance: $(printf '%s' "$PGET" | head -c 400)" ;;
esac
case "$(rpc prompts/get '{"name":"e2e-off"}')" in
    *'"code":-32602'*) pass "seat-prompts CONTROL: prompts/get of a switched-off seat is an invalid-parameters error" ;;
    *) fail "seat-prompts CONTROL: the switched-off seat can be fetched" ;;
esac

# --- area-ground (Sprint 28h, S14, E13): the area's jobs are in the prompt of a seat that changes code, on the running product ----
# A job is recorded through the front door; a seat that changes code is hired through the hire tool with a brief about that job, and the
# command line the hired brain was started with is read back. The control is a seat that only reads, hired with the same brief: it must
# not carry the ground, or a hire that put the map in every seat's prompt would pass.
GROUND_JOB="$(call experience '{"kind":"record","type":"job","symbol":"com.e2e.Ground#carry","summary":"E13 the quokka ground carrier hands the settlement ledger its window"}')"
answered "area-ground" "$GROUND_JOB"
printf -- '---\nname: e2e-ground-code\nabout: The e2e seat that changes code.\nbrain: claude-code\ntools: [@editors]\naccepts_uncontained_writes: true\nttl_secs: 30\n---\n\nYou are the e2e ground seat.\n' > "$WS/e2e-ground-code.md"
printf -- '---\nname: e2e-ground-read\nabout: The e2e seat that only reads.\nbrain: claude-code\ntools: [@readers]\naccepts_uncontained_writes: true\nttl_secs: 30\n---\n\nYou are the e2e reading seat.\n' > "$WS/e2e-ground-read.md"
GROUND_BRIEF="Change how the quokka ground carrier hands the settlement ledger its window."
rm -f "$WS/ground-argv"
G_CODE="$(call hire "{\"hirer\":\"main\",\"seat\":\"e2e-ground-code\",\"seatFile\":\"$WS/e2e-ground-code.md\",\"task\":\"the end-to-end check\",\"brief\":\"$GROUND_BRIEF\",\"steps\":[{\"tool\":\"health_check\",\"arguments\":{}}],\"workingDirectory\":\"$WS\"}")"
# A hire answers at once and runs on the engine's own thread (Stage 24), so the brain's command line is waited for, not assumed.
for _ in $(seq 1 60); do [ -s "$WS/ground-argv" ] && break; sleep 1; done
G_CODE_ARGV="$(cat "$WS/ground-argv" 2>/dev/null)"
rm -f "$WS/ground-argv"
G_READ="$(call hire "{\"hirer\":\"main\",\"seat\":\"e2e-ground-read\",\"seatFile\":\"$WS/e2e-ground-read.md\",\"task\":\"the end-to-end check\",\"brief\":\"$GROUND_BRIEF\",\"steps\":[{\"tool\":\"health_check\",\"arguments\":{}}],\"workingDirectory\":\"$WS\"}")"
for _ in $(seq 1 60); do [ -s "$WS/ground-argv" ] && break; sleep 1; done
G_READ_ARGV="$(cat "$WS/ground-argv" 2>/dev/null)"
case "$G_CODE_ARGV" in
    *"The ground you work on"*"E13 the quokka ground carrier"*"Your brief"*) pass "area-ground the area's job is in the prompt of a seat that changes code, before its brief" ;;
    *) fail "area-ground the code-changing seat's prompt carries no ground: argv=$(printf '%s' "$G_CODE_ARGV" | head -c 400) answer=$(printf '%s' "$G_CODE" | head -c 400)" ;;
esac
answered "area-ground CONTROL" "$G_READ_ARGV"
case "$G_READ_ARGV" in
    *"The ground you work on"*) fail "area-ground CONTROL: a seat that only reads carried the ground" ;;
    *) pass "area-ground CONTROL: a seat that only reads is not given the ground" ;;
esac

# --- seat-schedule (Sprint 28h, S12, D29 category C): a seat whose schedule is due is hired on the running product, nobody calling it ----
# The resident reads the seat files of jawata.agent.seatsDir at its start and fires each due seat as a call of the hire tool. The brain
# of the due seat leaves a marker; the seat with no schedule (the control) must not have run, or a scheduler firing every seat would pass.
for _ in $(seq 1 130); do [ -e "$WS/sched-fired" ] && break; sleep 1; done
if [ -e "$WS/sched-fired" ]; then
    pass "seat-schedule the seat whose schedule is due was hired by the running resident with nobody calling it"
else
    fail "seat-schedule no hire fired within 130 seconds; scheduler log: $(grep -i -E -A2 'seat|schedul' "$LOG" | tail -9 | cut -c1-400)"
fi
if [ -e "$WS/adhoc-fired" ]; then
    fail "seat-schedule CONTROL: the seat with no schedule was hired"
else
    pass "seat-schedule CONTROL: the seat with no schedule was not hired"
fi

# --- seat-allowlist (Sprint 28h, S13, E11): the engine's choke turns away a hired session's call outside its seat's list --------------
# A hire is held open by the stand-in ACP agent; its plan id is the session id its brain would present to the resident, read here with
# plan_steps as the hire's issuer. Calls carrying that id as the session must be refused for a tool the seat does not list and allowed for
# a listed tool and for the gate of the step; a call of a person's own session is the control, or a check that refused every call of
# every session would pass.
call_as() {   # call_as <session> <tool> <json-args> -> the tool's answer, UNESCAPED, under that session id
    curl -s --max-time 60 -X POST "http://127.0.0.1:$PORT/mcp" \
        -H "Authorization: Bearer $TOKEN" -H "Mcp-Session-Id: $1" \
        -H 'Content-Type: application/json' \
        -d "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\",
             \"params\":{\"name\":\"$2\",\"arguments\":$3}}" \
        | sed 's/\\"/"/g'
}
printf -- '---\nname: e2e-allow\nbrain: cursor\naccepts_uncontained_writes: true\ntools: [experience]\nttl_secs: 600\n---\n\nYou are the e2e allowlist seat.\n' > "$WS/e2e-allow.md"
( call_as "e2e-allow-issuer" hire "{\"hirer\":\"main\",\"seat\":\"e2e-allow\",\"seatFile\":\"$WS/e2e-allow.md\",\"task\":\"the end-to-end check\",\"brief\":\"HIREHANG\",\"steps\":[{\"tool\":\"health_check\",\"arguments\":{}}],\"workingDirectory\":\"$WS\"}" > "$WS/allow-hire-answer" 2>&1 ) &
ALLOW_HIRE_PID=$!
ALLOW_PLAN=""
for _ in $(seq 1 40); do
    ALLOW_PLAN="$(call_as "e2e-allow-issuer" plan_steps '{}' | sed -n 's/.*"planId":"\([^"]*\)".*/\1/p' | head -1)"
    [ -n "$ALLOW_PLAN" ] && break
    sleep 1
done
if [ -z "$ALLOW_PLAN" ]; then
    fail "seat-allowlist no open hire plan was found for the issuer within 40 seconds: $(head -c 300 "$WS/allow-hire-answer")"
else
    A_OUT="$(call_as "$ALLOW_PLAN" inspect '{"kind":"project_structure"}')"
    case "$A_OUT" in
        *'"code":"TOOL_NOT_ALLOWED"'*) pass "seat-allowlist a hired session's call to a tool its seat does not list is refused at the choke" ;;
        *) fail "seat-allowlist the unlisted tool was not refused: $(printf '%s' "$A_OUT" | head -c 300)" ;;
    esac
    case "$A_OUT" in
        *'"hint":"the tools it may call: experience; and health_check, the gate of its current step"'*) pass "seat-allowlist the refusal names the seat's list and the gate of its current step" ;;
        *) fail "seat-allowlist the refusal does not name the list and the gate: $(printf '%s' "$A_OUT" | head -c 300)" ;;
    esac
    A_LISTED="$(call_as "$ALLOW_PLAN" experience '{"kind":"stats"}')"
    case "$A_LISTED" in
        *TOOL_NOT_ALLOWED*) fail "seat-allowlist CONTROL: a tool the seat lists was refused: $(printf '%s' "$A_LISTED" | head -c 300)" ;;
        *'"total"'*) pass "seat-allowlist CONTROL: a tool the seat lists runs for the hired session" ;;
        *) fail "seat-allowlist CONTROL: the listed tool did not answer: $(printf '%s' "$A_LISTED" | head -c 300)" ;;
    esac
    A_GATE="$(call_as "$ALLOW_PLAN" health_check '{}')"
    case "$A_GATE" in
        *TOOL_NOT_ALLOWED*) fail "seat-allowlist CONTROL: the gate of the session's current step was refused: $(printf '%s' "$A_GATE" | head -c 300)" ;;
        *'"status"'*) pass "seat-allowlist CONTROL: the gate of the current step runs although the seat does not list it" ;;
        *) fail "seat-allowlist CONTROL: the gate did not answer: $(printf '%s' "$A_GATE" | head -c 300)" ;;
    esac
    A_OTHER="$(call_as "e2e-persons-own-client" inspect '{"kind":"project_structure"}')"
    case "$A_OTHER" in
        *TOOL_NOT_ALLOWED*) fail "seat-allowlist CONTROL: a person's own session was narrowed: $(printf '%s' "$A_OTHER" | head -c 300)" ;;
        *'"success":'*) pass "seat-allowlist CONTROL: a session that is no hire's keeps every tool" ;;
        *) fail "seat-allowlist CONTROL: the person's own call did not answer: $(printf '%s' "$A_OTHER" | head -c 300)" ;;
    esac
fi
# The check made its own child process, so it removes it: the held-open hire's stand-in agent (named by this run's folder) and the call that waits on it.
pkill -f "$WS/FakeAcpAgent.java" 2>/dev/null
kill "$ALLOW_HIRE_PID" 2>/dev/null
wait "$ALLOW_HIRE_PID" 2>/dev/null


# --- stage1-front-door (T4b) -----------------------------------------------------------------------
stop_resident
mkdir -p "$WS/plans"
printf ';%s' 'release-manager=claude-code/Haiku 5.5' >> "$WS/seats-brains"
start_resident "-Djawata.plans.folder=$WS/plans"

echo "SPRINT_ADD: $(call project '{"action":"sprint_add","name":"28e2e"}')"
echo "STAGE_ADD: $(call project '{"action":"stage_add","sprint":"28e2e","id":"1","title":"e2e stage one","origin":"from the plan","releaseAdvice":"no","releaseReason":"e2e harness"}')"
echo "STAGE_ADD: $(call project '{"action":"stage_add","sprint":"28e2e","id":"2","title":"e2e stage two","origin":"from the plan","releaseAdvice":"no","releaseReason":"e2e harness"}')"

# 1. stage1-snapshot-after-a-host-mark
S1_OUT="$(python3 -I - "$JAR" "$PORT" "$TOKEN" <<'PY'
import json, subprocess, sys
jar, port, token = sys.argv[1:4]
def marked(o, sid):
    if isinstance(o, dict):
        if str(o.get("stage", o.get("id", ""))) == sid and (o.get("marked") is True or o.get("mark") is True):
            return True
        return any(marked(v, sid) for v in o.values())
    if isinstance(o, list):
        return any(marked(v, sid) for v in o)
    return False
p = subprocess.Popen(["java", "-jar", jar, "--acp", "--url", "http://127.0.0.1:%s" % port, "--key", token],
                     stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.DEVNULL, text=True, bufsize=1)
def send(o):
    p.stdin.write(json.dumps(o) + "\n"); p.stdin.flush()
def until(i):
    for line in p.stdout:
        m = json.loads(line)
        if m.get("id") == i:
            return m
send({"jsonrpc": "2.0", "id": 0, "method": "initialize", "params": {"protocolVersion": 1, "clientCapabilities": {}}}); until(0)
send({"jsonrpc": "2.0", "id": 1, "method": "_jawata/project/command",
      "params": {"name": "mark", "arguments": {"sprint": "28e2e", "stage": "1"}}})
mark = until(1)
send({"jsonrpc": "2.0", "id": 2, "method": "_jawata/project/snapshot", "params": {}})
snap = json.dumps(until(2), separators=(",", ":"))
p.stdin.close()
print("MARK-ANSWER:" + json.dumps(mark))
print("SNAP:" + snap)
print("STAGE1-MARKED:" + str(marked(json.loads(snap), "1")))
PY
)"
answered stage1-snapshot-after-a-host-mark "$S1_OUT" && true
case "$S1_OUT" in
    *"STAGE1-MARKED:True"*) pass "stage1-snapshot-after-a-host-mark a HOST mark is seen by the snapshot as a marked stage" ;;
    *) fail "stage1-snapshot-after-a-host-mark the snapshot does not show the host's mark: $(printf '%s' "$S1_OUT" | head -c 4000)" ;;
esac

# 2. stage1-mark-refused-for-a-hire: the MCP door's project action=mark is refused and stage 2 stays unmarked
S2_MCP="$(call project '{"action":"mark","sprint":"28e2e","stage":"2"}')"
answered stage1-mark-refused-for-a-hire "$S2_MCP" && true
S2_OUT="$(python3 -I - "$JAR" "$PORT" "$TOKEN" <<'PY'
import json, subprocess, sys
jar, port, token = sys.argv[1:4]
def marked(o, sid):
    if isinstance(o, dict):
        if str(o.get("stage", o.get("id", ""))) == sid and (o.get("marked") is True or o.get("mark") is True):
            return True
        return any(marked(v, sid) for v in o.values())
    if isinstance(o, list):
        return any(marked(v, sid) for v in o)
    return False
p = subprocess.Popen(["java", "-jar", jar, "--acp", "--url", "http://127.0.0.1:%s" % port, "--key", token],
                     stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.DEVNULL, text=True, bufsize=1)
def send(o):
    p.stdin.write(json.dumps(o) + "\n"); p.stdin.flush()
def until(i):
    for line in p.stdout:
        m = json.loads(line)
        if m.get("id") == i:
            return m
send({"jsonrpc": "2.0", "id": 0, "method": "initialize", "params": {"protocolVersion": 1, "clientCapabilities": {}}}); until(0)
send({"jsonrpc": "2.0", "id": 2, "method": "_jawata/project/snapshot", "params": {}})
snap = json.dumps(until(2), separators=(",", ":"))
p.stdin.close()
print("SNAP:" + snap)
print("STAGE2-MARKED:" + str(marked(json.loads(snap), "2")))
PY
)"
case "$S2_MCP" in
    *'"ok":true'*) MCP_REFUSED=0 ;;
    *) MCP_REFUSED=1 ;;
esac
case "$S2_OUT" in
    *"STAGE2-MARKED:False"*) S2_UNMARKED=1 ;;
    *) S2_UNMARKED=0 ;;
esac
if [ "$MCP_REFUSED" = "1" ] && [ "$S2_UNMARKED" = "1" ]; then
    pass "stage1-mark-refused-for-a-hire the MCP project action=mark is refused and stage 2 stays unmarked"
else
    fail "stage1-mark-refused-for-a-hire refused=$MCP_REFUSED stage2-unmarked=$S2_UNMARKED MCP-answer: $(printf '%s' "$S2_MCP" | head -c 4000) SNAP: $(printf '%s' "$S2_OUT" | head -c 4000)"
fi

# NEEDS: sprints 28e2e-l3u (stage l3u-1, never marked) and 28e2e-l3m (stage l3m-1, marked by the host command mark); a counting principal brain (prompts.log) that enters a plan of ONE open step through plan_steps action=enter, under the key its own calls carry; a run started by the host command run on each ACP chat; the block starts the resident on a project record of its own (-Djawata.plans.folder=$WS/plans3, no mark in it before the host's) and leaves one running with -Djawata.plans.folder=$WS/plans
# --- stage1-no-resumption-without-a-mark (T4b, line 3) ---------------------------------------------------------------
# The promise: with no mark, no resumption arrives at a turn's end. The engine's first guard at a turn's end is "no step waiting: forward" and its
# run rule needs a run started by the host command run, so a check that sends one prompt into a session with no open step and no run stays green
# with the rule deleted. This one gives the brain a plan with ONE open step and starts a run, then asks the same question twice against the same
# brain: a stage nobody marked must get exactly the one prompt the host sent; a stage the host marked must get a second one (the resumption).
stop_resident
mkdir -p "$WS/plans"
L3_OLD_BRAIN="$JAWATA_AGENT_BRAIN"
cat > "$WS/count-brain.py" <<'PY'
import json, sys, urllib.request
log, enter_file, answers = sys.argv[1:4]
mcp = None
entered = set()
def note(text):
    with open(answers, "a") as f:
        f.write(text + "\n")
def enter_over_stdio(name, stage):
    import os, subprocess
    env = dict(os.environ)
    for pair in mcp.get("env", []):
        env[pair.get("name")] = pair.get("value")
    proc = subprocess.Popen([mcp["command"]] + list(mcp.get("args", [])), stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.PIPE, env=env, text=True)
    def send(message):
        proc.stdin.write(json.dumps(message) + "\n")
        proc.stdin.flush()
    def answer(req_id):
        while True:
            line = proc.stdout.readline()
            if not line:
                code = proc.wait(timeout=5)
                err = (proc.stderr.read() or "")[:150]
                raise RuntimeError("the program ended before its answer (exit %s; stderr: %s; program: %s)" % (code, err, os.path.basename(mcp["command"])))
            if json.loads(line).get("id") == req_id:
                return line.rstrip("\n")
    try:
        send({"jsonrpc": "2.0", "id": 1, "method": "initialize", "params": {"protocolVersion": "2025-06-18", "capabilities": {}, "clientInfo": {"name": "e2e-brain", "version": "0"}}})
        answer(1)
        send({"jsonrpc": "2.0", "method": "notifications/initialized"})
        send({"jsonrpc": "2.0", "id": 2, "method": "tools/call", "params": {"name": "plan_steps", "arguments": {
            "action": "enter", "name": name, "stage": stage,
            "steps": [{"title": "the one open step", "check": {"tool": "compile_workspace", "arguments": {}}}]}}})
        note("entered " + name + ": " + answer(2)[:600])
    except Exception as e:
        note("enter-failed " + name + ": " + str(e)[:300])
    finally:
        try:
            proc.stdin.close()
            proc.terminate()
            proc.wait(timeout=10)
        except Exception:
            pass
def enter_plan(name, stage):
    if mcp is None:
        note("no-mcp-server " + name)
        return
    if not mcp.get("url", "") and mcp.get("command"):
        enter_over_stdio(name, stage)
        return
    url = mcp.get("url", "")
    headers = {"Content-Type": "application/json", "Accept": "application/json, text/event-stream"}
    given = mcp.get("headers", [])
    if isinstance(given, dict):
        headers.update(given)
    else:
        headers.update({h.get("name"): h.get("value") for h in given})
    body = {"jsonrpc": "2.0", "id": 1, "method": "tools/call", "params": {"name": "plan_steps", "arguments": {
        "action": "enter", "name": name, "stage": stage,
        "steps": [{"title": "the one open step", "check": {"tool": "compile_workspace", "arguments": {}}}]}}}
    try:
        request = urllib.request.Request(url, data=json.dumps(body).encode(), headers=headers)
        note("entered " + name + ": " + urllib.request.urlopen(request, timeout=60).read().decode()[:600])
    except Exception as e:
        note("enter-failed " + name + ": " + str(e)[:300])
for line in sys.stdin:
    m = json.loads(line)
    i, method = m.get("id"), m.get("method")
    def reply(result):
        print(json.dumps({"jsonrpc": "2.0", "id": i, "result": result}), flush=True)
    if method == "initialize":
        reply({"protocolVersion": 1, "agentCapabilities": {"loadSession": False, "mcpCapabilities": {"http": True}}})
    elif method == "session/new":
        servers = m.get("params", {}).get("mcpServers", [])
        mcp = servers[0] if servers else None
        reply({"sessionId": "e2e-brain-session"})
    elif method == "session/prompt":
        with open(log, "a") as f:
            f.write("prompt\n")
        try:
            wanted = json.load(open(enter_file))
        except Exception:
            wanted = []
        for plan in wanted:
            if plan["name"] not in entered:
                entered.add(plan["name"])
                enter_plan(plan["name"], plan["stage"])
        print(json.dumps({"jsonrpc": "2.0", "method": "session/update", "params": {"sessionId": "e2e-brain-session",
              "update": {"sessionUpdate": "agent_message_chunk", "content": {"type": "text", "text": "the counting brain answered"}}}}), flush=True)
        reply({"stopReason": "end_turn"})
PY
cat > "$WS/count-host.py" <<'PY'
import json, subprocess, sys, time
jar, port, token, sprint, stage, marked, log, mode = sys.argv[1:9]
def prompts():
    try:
        return sum(1 for line in open(log) if line.strip() == "prompt")
    except OSError:
        return 0
p = subprocess.Popen(["java", "-jar", jar, "--acp", "--url", "http://127.0.0.1:%s" % port, "--key", token],
                     stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.DEVNULL, text=True, bufsize=1)
def send(o):
    p.stdin.write(json.dumps(o) + "\n"); p.stdin.flush()
def until(i):
    for line in p.stdout:
        m = json.loads(line)
        if m.get("id") == i:
            return m
send({"jsonrpc": "2.0", "id": 0, "method": "initialize", "params": {"protocolVersion": 1, "clientCapabilities": {}}}); until(0)
send({"jsonrpc": "2.0", "id": 1, "method": "session/new", "params": {"cwd": "/tmp", "mcpServers": []}})
chat = until(1)["result"]["sessionId"]
# In Single a message the person types pauses the run once the brain has answered it, and a paused run is never resumed; the mode Team keeps it going.
send({"jsonrpc": "2.0", "id": 5, "method": "session/set_config_option", "params": {"sessionId": chat, "configId": "mode", "value": "team"}}); team = until(5)
# Since 28i R1.1 E3 nothing is run without a plan: the run stops at a marked stage whose sprint's plan the record does not hold as approved. The
# person approves the plan of BOTH sprints here (his override of the plan's audit, then his approval), so that the mark stays the one difference.
send({"jsonrpc": "2.0", "id": 6, "method": "_jawata/project/command",
      "params": {"name": "override", "arguments": {"sprint": sprint, "step": "plan"}}}); overridden = until(6)
send({"jsonrpc": "2.0", "id": 7, "method": "_jawata/project/command",
      "params": {"name": "approve_plan", "arguments": {"sprint": sprint}}}); approved = until(7)
mark = None
if marked == "yes":
    send({"jsonrpc": "2.0", "id": 2, "method": "_jawata/project/command",
          "params": {"name": "mark", "arguments": {"sprint": sprint, "stage": stage}}}); mark = until(2)
send({"jsonrpc": "2.0", "id": 3, "method": "_jawata/project/command", "params": {"name": "run", "sessionId": chat}}); run = until(3)
send({"jsonrpc": "2.0", "id": 4, "method": "session/prompt",
      "params": {"sessionId": chat, "prompt": [{"type": "text", "text": "go on with the stage"}]}}); answer = until(4)
if mode == "quiet":
    time.sleep(5)
else:
    deadline = time.time() + 20
    while prompts() < 2 and time.time() < deadline:
        time.sleep(0.5)
count = prompts()
p.stdin.close()
print("MODE-ANSWER:" + json.dumps(team))
print("PLAN-APPROVED:" + str(bool(overridden.get("result", {}).get("ok")) and bool(approved.get("result", {}).get("ok")))
      + " " + json.dumps([overridden.get("result"), approved.get("result")]))
print("MARK-ANSWER:" + json.dumps(mark))
print("RUN-ANSWER:" + json.dumps(run))
print("PROMPT-ANSWER:" + json.dumps(answer))
print("COUNT:" + str(count))
PY
export JAWATA_AGENT_BRAIN="{\"command\":[\"python3\",\"$WS/count-brain.py\",\"$WS/prompts.log\",\"$WS/l3-enter.json\",\"$WS/l3-enter-answers.log\"],\"env\":{}}"
# A record of its own: the run rule reads the marks of the whole record, and a stage with no plan yet has work, so the stage 1 the first check marked in
# $WS/plans would send any run on, and the unmarked case could not be told from a resumption outside the marks.
mkdir -p "$WS/plans3"
start_resident "-Djawata.plans.folder=$WS/plans3"

L3_SPRINT_U="$(call project '{"action":"sprint_add","name":"28e2e-l3u"}')"
L3_STAGE_U="$(call project '{"action":"stage_add","sprint":"28e2e-l3u","id":"l3u-1","title":"line 3 unmarked stage","origin":"from the plan","releaseAdvice":"no","releaseReason":"line 3 harness"}')"
L3_SPRINT_M="$(call project '{"action":"sprint_add","name":"28e2e-l3m"}')"
L3_STAGE_M="$(call project '{"action":"stage_add","sprint":"28e2e-l3m","id":"l3m-1","title":"line 3 marked stage","origin":"from the plan","releaseAdvice":"no","releaseReason":"line 3 harness"}')"
answered stage1-no-resumption-without-a-mark "$L3_STAGE_U$L3_STAGE_M" && true
# 28i R1.1 E3: a stage is run only under an approved plan, and a plan that is still the template is no plan. Each sprint's plan document is
# written here; the host approves it in l3_case, for the unmarked sprint too.
printf '# The plan of 28e2e-l3u\n\nOne stage, l3u-1, entered by the line 3 check.\n' > "$WS/plans3/28e2e-l3u/plan.md"
printf '# The plan of 28e2e-l3m\n\nOne stage, l3m-1, entered by the line 3 check.\n' > "$WS/plans3/28e2e-l3m/plan.md"

l3_case() {   # l3_case <sprint> <stage> <marked: yes|no> <mode: quiet|poll> -> the host's printed answers; the brain's plan entry is in l3-enter-answers.log
    rm -f "$WS/prompts.log" "$WS/l3-enter-answers.log"
    printf '[{"name":"%s plan","stage":"%s"}]' "$1" "$2" > "$WS/l3-enter.json"
    timeout 200 python3 -I "$WS/count-host.py" "$JAR" "$PORT" "$TOKEN" "$1" "$2" "$3" "$WS/prompts.log" "$4"
}

# (a) UNMARKED stage: the first prompt's turn ends with one step open and a run started; five seconds later the brain has had exactly ONE prompt.
L3U_OUT="$(l3_case 28e2e-l3u l3u-1 no quiet)"
L3U_ENTER="$(cat "$WS/l3-enter-answers.log" 2>/dev/null)"
L3U_N="$(printf '%s' "$L3U_OUT" | sed -n 's/^COUNT://p' | head -1)"
# (b) MARKED stage (host mark): the same brain, the same plan shape; within twenty seconds the brain has had AT LEAST two prompts (the resumption).
L3M_OUT="$(l3_case 28e2e-l3m l3m-1 yes poll)"
L3M_ENTER="$(cat "$WS/l3-enter-answers.log" 2>/dev/null)"
L3M_N="$(printf '%s' "$L3M_OUT" | sed -n 's/^COUNT://p' | head -1)"
answered stage1-no-resumption-without-a-mark "$L3U_OUT$L3M_OUT" && true
L3_PROBLEMS=""
case "$L3U_ENTER" in *planId*) ;; *) L3_PROBLEMS="$L3_PROBLEMS [unmarked case: the brain's plan with one open step was not entered]" ;; esac
case "$L3M_ENTER" in *planId*) ;; *) L3_PROBLEMS="$L3_PROBLEMS [marked case: the brain's plan with one open step was not entered]" ;; esac
case "$L3U_OUT" in *PLAN-APPROVED:True*) ;; *) L3_PROBLEMS="$L3_PROBLEMS [unmarked case: the sprint's plan was not approved, so no resumption proves nothing about the mark]" ;; esac
case "$L3M_OUT" in *PLAN-APPROVED:True*) ;; *) L3_PROBLEMS="$L3_PROBLEMS [marked case: the sprint's plan was not approved, and nothing is run without a plan]" ;; esac
[ "${L3U_N:-x}" = "1" ] || L3_PROBLEMS="$L3_PROBLEMS [unmarked case: the brain received ${L3U_N:-no count} prompts after the turn and five seconds, expected exactly 1 (a second one is a resumption outside the marks)]"
case "${L3M_N:-0}" in 0|1) L3_PROBLEMS="$L3_PROBLEMS [marked case: the brain received ${L3M_N:-no count} prompts within twenty seconds, expected at least 2 (the resumption of a marked stage with a started run and one open step)]" ;; esac
if [ -z "$L3_PROBLEMS" ]; then
    pass "stage1-no-resumption-without-a-mark a stage with no host mark got exactly the one prompt ($L3U_N) and the marked stage got $L3M_N (the resumption), both with one open step, a started run and the sprint's plan approved by the host"
else
    L3_FAIL="stage1-no-resumption-without-a-mark$L3_PROBLEMS unmarked-count=${L3U_N:-none} marked-count=${L3M_N:-none} context: sprint-u=$(printf '%s' "$L3_SPRINT_U" | head -c 90) stage-u=$(printf '%s' "$L3_STAGE_U" | head -c 90) sprint-m=$(printf '%s' "$L3_SPRINT_M" | head -c 90) stage-m=$(printf '%s' "$L3_STAGE_M" | head -c 90) enter-u=$(printf '%s' "$L3U_ENTER" | head -c 300) enter-m=$(printf '%s' "$L3M_ENTER" | head -c 300) host-u=$(printf '%s' "$L3U_OUT" | head -c 1000) host-m=$(printf '%s' "$L3M_OUT" | head -c 1000)"
    fail "$(printf '%s' "$L3_FAIL" | head -c 4000)"
fi

stop_resident
export JAWATA_AGENT_BRAIN="$L3_OLD_BRAIN"
start_resident "-Djawata.plans.folder=$WS/plans"
# --- end of stage1-no-resumption-without-a-mark ---

# --- stage3-shared (F5a) ---
# What the five stage3 checks (D17's four refusals, D18's override) share. Each check is its own block and starts its own resident on a plans folder
# of its own ($WS/plans-<check>) with an echoing stand-in brain, so that the chat's text can be read; the person's side is one ACP client
# (the front door his view uses: the project commands, the snapshot, the prompt) that runs a list of operations and prints every answer as JSON.
s3_setup() {
cat > "$WS/s3-host.py" <<'PY'
import json, subprocess, sys
jar, port, token, opsfile = sys.argv[1:5]
ops = json.load(open(opsfile))
p = subprocess.Popen(["java", "-jar", jar, "--acp", "--url", "http://127.0.0.1:%s" % port, "--key", token],
                     stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.DEVNULL, text=True, bufsize=1)
chunks = []
def send(o):
    p.stdin.write(json.dumps(o) + "\n"); p.stdin.flush()
def until(i):
    for line in p.stdout:
        m = json.loads(line)
        if m.get("id") == i:
            return m
        u = m.get("params", {}).get("update", {}) if m.get("method") == "session/update" else {}
        if u.get("sessionUpdate") == "agent_message_chunk":
            chunks.append(u.get("content", {}).get("text", ""))
    return {"error": "the client ended before it answered"}
send({"jsonrpc": "2.0", "id": 0, "method": "initialize", "params": {"protocolVersion": 1, "clientCapabilities": {}}}); until(0)
chat = None
out = []
n = 0
for op in ops:
    n += 1
    del chunks[:]
    if op["op"] == "command":
        send({"jsonrpc": "2.0", "id": n, "method": "_jawata/project/command", "params": {"name": op["name"], "arguments": op.get("arguments", {})}})
    elif op["op"] == "snapshot":
        send({"jsonrpc": "2.0", "id": n, "method": "_jawata/project/snapshot", "params": {}})
    elif op["op"] == "newchat":
        # F5b: the host opens one more chat (session/new) and goes on in it; the answer is the engine's own, with the options the new chat has
        send({"jsonrpc": "2.0", "id": n, "method": "session/new", "params": {"cwd": "/tmp", "mcpServers": []}})
    elif op["op"] == "setmode":
        # F5b: the host sets the chat's mode through the config option (session/set_config_option); the answer or the refusal is the engine's own
        if chat is None:
            send({"jsonrpc": "2.0", "id": 900, "method": "session/new", "params": {"cwd": "/tmp", "mcpServers": []}})
            chat = until(900)["result"]["sessionId"]
        send({"jsonrpc": "2.0", "id": n, "method": "session/set_config_option", "params": {"sessionId": chat, "configId": "mode", "value": op["value"]}})
    elif op["op"] == "mcp":
        # F5b: a tool call over the MCP door under the session id the main brain presents (the stand-in brain wrote what it was given at session/new
        # to s3-brain-new.json next to the ops file), so the engine judges it as a call of main's, in the mode the chat is in now
        import os, urllib.request
        key = op.get("as", "")
        if key == "brain":
            key = ""
            for server in json.load(open(os.path.join(os.path.dirname(opsfile), "s3-brain-new.json"))).get("mcpServers", []):
                for header in server.get("headers", []):
                    if header.get("name") == "Mcp-Session-Id":
                        key = header.get("value")
        request = urllib.request.Request("http://127.0.0.1:%s/mcp" % port, method="POST",
            data=json.dumps({"jsonrpc": "2.0", "id": 1, "method": "tools/call", "params": {"name": op["tool"], "arguments": op.get("arguments", {})}}).encode(),
            headers={"Authorization": "Bearer " + token, "Mcp-Session-Id": key, "Content-Type": "application/json"})
        out.append({"result": json.loads(urllib.request.urlopen(request, timeout=90).read().decode()), "error": None, "text": "", "key": key})
        continue
    else:
        if chat is None:
            send({"jsonrpc": "2.0", "id": 900, "method": "session/new", "params": {"cwd": "/tmp", "mcpServers": []}})
            chat = until(900)["result"]["sessionId"]
        send({"jsonrpc": "2.0", "id": n, "method": "session/prompt", "params": {"sessionId": chat, "prompt": [{"type": "text", "text": op["text"]}]}})
    m = until(n)
    result = m.get("result")
    if op["op"] == "newchat" and isinstance(result, dict) and result.get("sessionId"):
        chat = result["sessionId"]
    if op["op"] == "snapshot" and isinstance(result, dict) and "sprints" not in result and "snapshot" in result:
        result = result["snapshot"]
    out.append({"result": result, "error": m.get("error"), "text": "".join(chunks)})
p.stdin.close()
print(json.dumps(out))
PY
cat > "$WS/s3-echo-brain.py" <<'PY'
import json, sys
for line in sys.stdin:
    m = json.loads(line)
    i, method = m.get("id"), m.get("method")
    if method == "initialize":
        print(json.dumps({"jsonrpc": "2.0", "id": i, "result": {"protocolVersion": 1, "agentCapabilities": {"loadSession": False, "mcpCapabilities": {"http": True}}}}), flush=True)
    elif method == "session/new":
        # F5b: what the engine gave this brain at session/new (its tool server and the session id it presents) is kept for the checks that call as main
        open(__file__.replace("s3-echo-brain.py", "s3-brain-new.json"), "w").write(json.dumps(m.get("params", {})))
        print(json.dumps({"jsonrpc": "2.0", "id": i, "result": {"sessionId": "e2e-s3-echo"}}), flush=True)
    elif method == "session/prompt":
        text = "".join(b.get("text", "") for b in m.get("params", {}).get("prompt", []) if isinstance(b, dict))
        print(json.dumps({"jsonrpc": "2.0", "method": "session/update", "params": {"sessionId": "e2e-s3-echo",
              "update": {"sessionUpdate": "agent_message_chunk", "content": {"type": "text", "text": "ECHO " + text}}}}), flush=True)
        print(json.dumps({"jsonrpc": "2.0", "id": i, "result": {"stopReason": "end_turn"}}), flush=True)
PY
}

s3_begin() {   # s3_begin <check name>: a resident on a plans folder of its own, with the echoing brain
    S3_PLANS="$WS/plans-$1"
    s3_setup
    stop_resident
    mkdir -p "$S3_PLANS" "$WS/plans"
    S3_OLD_BRAIN="${JAWATA_AGENT_BRAIN:-}"
    export JAWATA_AGENT_BRAIN="{\"command\":[\"python3\",\"$WS/s3-echo-brain.py\"],\"env\":{}}"
    start_resident "-Djawata.plans.folder=$S3_PLANS"
}

s3_end() {   # puts the harness back as the sequence after the check expects it
    stop_resident
    if [ -n "$S3_OLD_BRAIN" ]; then export JAWATA_AGENT_BRAIN="$S3_OLD_BRAIN"; else unset JAWATA_AGENT_BRAIN; fi
    start_resident "-Djawata.plans.folder=$WS/plans"
}

s3_run() {   # s3_run <out file> <ops json>: the person's client runs the operations in order and every answer goes to the file as a JSON list
    printf '%s' "$2" > "$WS/s3-ops.json"
    timeout 200 python3 -I "$WS/s3-host.py" "$JAR" "$PORT" "$TOKEN" "$WS/s3-ops.json" > "$1" 2>&1
}

s3_py() {   # s3_py <out file> <python expression over R, the list of answers, and A, the arguments after it>: prints what the expression says
    PYTHONIOENCODING=utf-8 python3 -I -c 'import json, sys
R = json.load(open(sys.argv[1])); A = sys.argv[3:]
print(eval(sys.argv[2]))' "$@" 2>&1
}

s3_phase() {   # s3_phase <out file> <index of the snapshot answer> <sprint> <PHASE>: the state the snapshot gives that phase of that sprint
    s3_py "$1" '[p["state"] for s in R[int(A[0])]["result"]["sprints"] if s["name"] == A[1] for p in s["documentSteps"] if p["documentStep"] == A[2]][0]' "$2" "$3" "$4"
}
# --- end of stage3-shared ---

# --- stage3-d17-spec-signoff-refused (F5a) ---
# NEEDS: a scratch sprint made through the MCP door (project sprint_add) in a plans folder of its own, whose spec has no audit; the person's client
# gives the HOST command sign_off for the spec and reads the snapshot. FINAL CONSUMER: the command's answer and the snapshot's phase row.
s3_begin stage3-d17-spec-signoff-refused
S3A_SP="28e2e-s3d17a"
S3A_ADD="$(call project '{"action":"sprint_add","name":"'"$S3A_SP"'"}')"
answered stage3-d17-spec-signoff-refused "$S3A_ADD" && true
s3_run "$WS/s3-a.json" '[{"op":"command","name":"sign_off","arguments":{"sprint":"'"$S3A_SP"'","documentStep":"SPEC"}},{"op":"snapshot"}]'
S3A_GOT="$(s3_py "$WS/s3-a.json" 'R[0]["result"].get("refused")')"
S3A_WANT="The spec of $S3A_SP waits for its audit: not audited. Type /override $S3A_SP spec to let it through."
S3A_STATE="$(s3_phase "$WS/s3-a.json" 1 "$S3A_SP" SPEC)"
if [ "$S3A_GOT" = "$S3A_WANT" ] && [ -n "$S3A_STATE" ] && [ "$S3A_STATE" != "DONE" ]; then
    pass "stage3-d17-spec-signoff-refused his sign_off of the spec of a sprint with no spec audit was refused with: $S3A_GOT; the snapshot's SPEC phase reads $S3A_STATE"
else
    fail "stage3-d17-spec-signoff-refused wanted the refusal '$S3A_WANT' and an unsigned SPEC phase; got refusal '$(printf '%s' "$S3A_GOT" | head -c 600)' phase-state '$(printf '%s' "$S3A_STATE" | head -c 100)' sprint_add: $(printf '%s' "$S3A_ADD" | head -c 300) answers: $(head -c 1500 "$WS/s3-a.json")"
fi
s3_end
# --- end of stage3-d17-spec-signoff-refused ---

# --- stage3-d17-plan-approval-refused (F5a) ---
# NEEDS: a scratch sprint made through the MCP door in a plans folder of its own, whose plan has no spec -> plan audit; the person's client gives the
# HOST command approve_plan (the record's plan door is reached without a signed spec: the lock is asked before anything is approved) and reads the
# snapshot. FINAL CONSUMER: the command's answer and the snapshot's PLAN phase row.
s3_begin stage3-d17-plan-approval-refused
S3B_SP="28e2e-s3d17b"
S3B_ADD="$(call project '{"action":"sprint_add","name":"'"$S3B_SP"'"}')"
answered stage3-d17-plan-approval-refused "$S3B_ADD" && true
s3_run "$WS/s3-b.json" '[{"op":"command","name":"approve_plan","arguments":{"sprint":"'"$S3B_SP"'"}},{"op":"snapshot"}]'
S3B_GOT="$(s3_py "$WS/s3-b.json" 'R[0]["result"].get("refused")')"
S3B_WANT="The plan of $S3B_SP waits for its audit: not audited. Type /override $S3B_SP plan to let it through."
S3B_STATE="$(s3_phase "$WS/s3-b.json" 1 "$S3B_SP" PLAN)"
if [ "$S3B_GOT" = "$S3B_WANT" ] && [ -n "$S3B_STATE" ] && [ "$S3B_STATE" != "DONE" ]; then
    pass "stage3-d17-plan-approval-refused his approve_plan of a sprint with no plan audit was refused with: $S3B_GOT; the snapshot's PLAN phase reads $S3B_STATE"
else
    fail "stage3-d17-plan-approval-refused wanted the refusal '$S3B_WANT' and an unapproved PLAN phase; got refusal '$(printf '%s' "$S3B_GOT" | head -c 600)' phase-state '$(printf '%s' "$S3B_STATE" | head -c 100)' sprint_add: $(printf '%s' "$S3B_ADD" | head -c 300) answers: $(head -c 1500 "$WS/s3-b.json")"
fi
s3_end
# --- end of stage3-d17-plan-approval-refused ---

# --- stage3-d17-stage-close-refused (F5a) ---
# NEEDS: a scratch sprint with two stages, s3d17c-1 with the checkpoint C1 and no checkpoint audit and s3d17c-2 with none, each holding one plan of one
# step whose gate is health_check, entered through plan_steps and passed by the same MCP session's own health_check calls. The engine has no HOST
# command that closes a stage: a stage is closed when its plans have all passed and its checkpoint's audit lock is open (ProjectRecord#stageClosed),
# so the person's client reads the snapshot's closed list. FINAL CONSUMER: the snapshot's closed list; the stage with no checkpoint is the control.
s3_begin stage3-d17-stage-close-refused
S3C_SP="28e2e-s3d17c"
# the stage's checkpoint is entered by sprint_found (the stage field checkpoint) and the person's HOST command import_sprint makes the sprint
# IMPORTED: the MCP door's stage_add takes the argument checkpoint in its schema and passes the empty string to the record (ProjectTool line 365)
S3C_ADD="$(call project '{"action":"sprint_found","name":"'"$S3C_SP"'","stages":[{"id":"s3d17c-1","title":"stage with a checkpoint","origin":"from the plan","checkpoint":"C1","releaseAdvice":"no","releaseReason":"s3 harness"},{"id":"s3d17c-2","after":"s3d17c-1","title":"stage without a checkpoint","origin":"from the plan","releaseAdvice":"no","releaseReason":"s3 harness"}]}')"
answered stage3-d17-stage-close-refused "$S3C_ADD" && true
s3_run "$WS/s3-c0.json" '[{"op":"command","name":"import_sprint","arguments":{"sprint":"'"$S3C_SP"'"}}]'
S3C_IMPORTED="$(s3_py "$WS/s3-c0.json" 'R[0]["result"]')"
# the gate of each plan's one step is a lookup of a git status of a throwaway repository: a lookup that ran is a passed gate (ToolGateRunner#lookedAt),
# where health_check passes only when the engine reads Ready, which it does not with no Java project loaded
git init -q "$WS/s3-repo"
S3C_GATE='{"tool":"lookup","arguments":{"kind":"git_status","folder":"'"$WS"'/s3-repo"}}'
S3C_PLAN1="$(call plan_steps '{"action":"enter","name":"s3d17c plan one","stage":"s3d17c-1","steps":[{"title":"the one step","check":'"$S3C_GATE"'}]}')"
S3C_PLAN2="$(call plan_steps '{"action":"enter","name":"s3d17c plan two","stage":"s3d17c-2","steps":[{"title":"the one step","check":'"$S3C_GATE"'}]}')"
S3C_GATE1="$(call lookup '{"kind":"git_status","folder":"'"$WS"'/s3-repo"}')"
S3C_GATE2="$(call lookup '{"kind":"git_status","folder":"'"$WS"'/s3-repo"}')"
s3_run "$WS/s3-c.json" '[{"op":"snapshot"}]'
S3C_CLOSED="$(s3_py "$WS/s3-c.json" '[c["stage"] for c in R[0]["result"]["closed"] if c["sprint"] == A[0]]' "$S3C_SP")"
S3C_ENTERED="$(printf '%s%s' "$S3C_PLAN1" "$S3C_PLAN2" | grep -o planId | wc -l)"
S3C_PENDING="$(call plan_steps '{}' | head -c 700)"
S3C_STAGES="$(s3_py "$WS/s3-c.json" '[ {k: v for k, v in st.items() if k in ("id", "checkpoint", "plans", "passed", "entered", "closed")} for s in R[0]["result"]["sprints"] if s["name"] == A[0] for st in s["stages"] ]' "$S3C_SP" | head -c 900)"
if [ "$S3C_CLOSED" = "['s3d17c-2']" ]; then
    pass "stage3-d17-stage-close-refused with both plans passed the snapshot lists as closed only $S3C_CLOSED: stage s3d17c-1 (checkpoint C1, no checkpoint audit) stays open"
else
    fail "stage3-d17-stage-close-refused wanted the snapshot's closed list of $S3C_SP to be ['s3d17c-2'] (s3d17c-1 holds checkpoint C1 with no audit); got '$S3C_CLOSED'; sprint_found: $(printf '%s' "$S3C_ADD" | head -c 400) import_sprint: $S3C_IMPORTED plans entered: $S3C_ENTERED of 2 pending: $S3C_PENDING stages: $S3C_STAGES$(printf '%s' "$S3C_PLAN1" | head -c 300) $(printf '%s' "$S3C_PLAN2" | head -c 300) gates: $(printf '%s' "$S3C_GATE1" | head -c 200) $(printf '%s' "$S3C_GATE2" | head -c 200) snapshot: $(head -c 1500 "$WS/s3-c.json")"
fi
s3_end
# --- end of stage3-d17-stage-close-refused ---

# --- stage3-d17-release-order-refused (F5a) ---
# NEEDS: a scratch sprint with one stage s3d17r-1 of release advice yes and the checkpoint C1 with no audit; the person's client types his release
# word on the HOST's chat (the helper l_host_release_order's way: session/prompt "release") and reads the snapshot. FINAL CONSUMER: the snapshot's
# release row (not ordered) and its history (no order given). The sentence "the release order is refused: ..." is the record's answer, and the prompt
# door drops it (AcpServer#openTheReleaseOrder), so no client of the prompt can read it: the check says so in f5a.md and does not assert it.
s3_begin stage3-d17-release-order-refused
S3D_SP="28e2e-s3d17r"
# the checkpoint is entered by sprint_found (stage_add drops it, ProjectTool line 365), the HOST command import_sprint makes the sprint IMPORTED
S3D_ADD="$(call project '{"action":"sprint_found","name":"'"$S3D_SP"'","stages":[{"id":"s3d17r-1","title":"stage to release","origin":"from the plan","checkpoint":"C1","releaseAdvice":"yes","releaseReason":"s3 harness"}]}')"
answered stage3-d17-release-order-refused "$S3D_ADD" && true
s3_run "$WS/s3-d.json" '[{"op":"command","name":"import_sprint","arguments":{"sprint":"'"$S3D_SP"'"}},{"op":"prompt","text":"release"},{"op":"snapshot"}]'
S3D_STOP="$(s3_py "$WS/s3-d.json" 'R[1]["result"].get("stopReason") if R[1]["result"] else None')"
S3D_STATE="$(s3_py "$WS/s3-d.json" '[r["state"] for r in R[2]["result"]["releases"] if r["sprint"] == A[0] and r["stage"] == A[1]]' "$S3D_SP" s3d17r-1)"
S3D_ORDERS="$(s3_py "$WS/s3-d.json" '[h["name"] for h in R[2]["result"]["history"] if h["name"] in ("give_order", "release_order", "release")]')"
S3D_BINDS="$(s3_py "$WS/s3-d.json" 'R[2]["result"]["releaseWordBindsTo"]')"
if [ "$S3D_STOP" = "end_turn" ] && [ "$S3D_STATE" = "['waiting']" ] && [ "$S3D_ORDERS" = "[]" ]; then
    pass "stage3-d17-release-order-refused his typed release word was answered ($S3D_STOP) and opened NO order: the release row of s3d17r-1 reads $S3D_STATE, no order in the history, the word still binds to $S3D_BINDS"
else
    fail "stage3-d17-release-order-refused wanted the prompt answered end_turn, the release row waiting and no order in the history; got stop '$S3D_STOP' row '$S3D_STATE' orders '$S3D_ORDERS' binds '$S3D_BINDS' answers: $(head -c 2500 "$WS/s3-d.json")"
fi
s3_end
# --- end of stage3-d17-release-order-refused ---

# --- stage3-d18-override-lets-the-spec-through (F5a) ---
# NEEDS: a scratch sprint like the one of stage3-d17-spec-signoff-refused. The person's client gives sign_off (refused), types "/override <sprint> spec"
# on the HOST's chat (session/prompt, AcpServer#overrideTyped; the echoing brain gives back the text the engine sent it, which begins with the record's
# own answer), gives sign_off again and reads the snapshot. FINAL CONSUMER: the chat's text, the second command's answer and the snapshot's SPEC phase row.
s3_begin stage3-d18-override-lets-the-spec-through
S3E_SP="28e2e-s3d18"
S3E_ADD="$(call project '{"action":"sprint_add","name":"'"$S3E_SP"'"}')"
answered stage3-d18-override-lets-the-spec-through "$S3E_ADD" && true
s3_run "$WS/s3-e.json" '[{"op":"command","name":"sign_off","arguments":{"sprint":"'"$S3E_SP"'","documentStep":"SPEC"}},{"op":"prompt","text":"/override '"$S3E_SP"' spec"},{"op":"command","name":"sign_off","arguments":{"sprint":"'"$S3E_SP"'","documentStep":"SPEC"}},{"op":"snapshot"}]'
S3E_BEFORE="$(s3_py "$WS/s3-e.json" 'R[0]["result"].get("refused")')"
S3E_WANT="The spec of $S3E_SP waits for its audit: not audited. Type /override $S3E_SP spec to let it through."
S3E_TEXT="$(s3_py "$WS/s3-e.json" 'R[1]["text"]')"
S3E_AFTER="$(s3_py "$WS/s3-e.json" 'R[2]["result"].get("ok")')"
S3E_STATE="$(s3_phase "$WS/s3-e.json" 3 "$S3E_SP" SPEC)"
case "$S3E_TEXT" in *"The record's answer to your /override: applied."*) S3E_SAID=1 ;; *) S3E_SAID=0 ;; esac
if [ "$S3E_BEFORE" = "$S3E_WANT" ] && [ "$S3E_SAID" = "1" ] && [ "$S3E_AFTER" = "True" ] && [ "$S3E_STATE" = "DONE" ]; then
    pass "stage3-d18-override-lets-the-spec-through the spec sign-off was refused ('$S3E_BEFORE'), his typed /override was answered by the record ('The record's answer to your /override: applied.'), then sign_off was applied and the snapshot's SPEC phase reads $S3E_STATE"
else
    fail "stage3-d18-override-lets-the-spec-through wanted a refusal, 'The record's answer to your /override: applied.' in the chat, an applied sign_off and a DONE SPEC phase; got refusal '$(printf '%s' "$S3E_BEFORE" | head -c 400)' chat '$(printf '%s' "$S3E_TEXT" | head -c 600)' second-ok '$S3E_AFTER' phase '$S3E_STATE' answers: $(head -c 2500 "$WS/s3-e.json")"
fi
s3_end
# --- end of stage3-d18-override-lets-the-spec-through ---

# --- stage3-d19-audit-row-in-the-snapshot (F5b) ---
# NEEDS: two scratch sprints made through the MCP door (project sprint_add) in a plans folder of its own, and a small audit file under $WS. The person's
# client gives the HOST command add_audit_from_file (gate RAW_SPEC, that file, round 1) for the first sprint and reads the snapshot. FINAL CONSUMER: the
# snapshot's phases[].audit row of the SPEC phase, which the page draws (state, text, file, overridable, round); the control is the SPEC phase of the second
# sprint, which has no audit, and the PLAN phase of the first (another gate).
s3_begin stage3-d19-audit-row-in-the-snapshot
S3F_SP="28e2e-s3d19a"
S3F_NO="28e2e-s3d19b"
S3F_FILE="$WS/s3-d19-audit.md"
printf '# Audit of the raw to spec gate\n\nVerdict: SIGN-OFF\n' > "$S3F_FILE"
S3F_ADD="$(call project '{"action":"sprint_add","name":"'"$S3F_SP"'"}')$(call project '{"action":"sprint_add","name":"'"$S3F_NO"'"}')"
answered stage3-d19-audit-row-in-the-snapshot "$S3F_ADD" && true
s3_run "$WS/s3-f.json" '[{"op":"command","name":"add_audit_from_file","arguments":{"sprint":"'"$S3F_SP"'","gate":"RAW_SPEC","file":"'"$S3F_FILE"'","round":1}},{"op":"snapshot"}]'
s3_auditrow() {   # s3_auditrow <sprint> <PHASE> <key>: one key of the audit row the snapshot (answer 1) gives that phase of that sprint
    s3_py "$WS/s3-f.json" '[p["audit"][A[2]] for s in R[1]["result"]["sprints"] if s["name"] == A[0] for p in s["documentSteps"] if p["documentStep"] == A[1]][0]' "$1" "$2" "$3"
}
S3F_ADDED="$(s3_py "$WS/s3-f.json" 'R[0]["result"]')"
S3F_STATE="$(s3_auditrow "$S3F_SP" SPEC state)"
S3F_TEXT="$(s3_auditrow "$S3F_SP" SPEC text)"
S3F_FILEOF="$(s3_auditrow "$S3F_SP" SPEC file)"
S3F_OVR="$(s3_auditrow "$S3F_SP" SPEC overridable)"
S3F_ROUND="$(s3_auditrow "$S3F_SP" SPEC round)"
S3F_PLAN="$(s3_auditrow "$S3F_SP" PLAN state)"
S3F_NOSTATE="$(s3_auditrow "$S3F_NO" SPEC state)"
S3F_NOTEXT="$(s3_auditrow "$S3F_NO" SPEC text)"
S3F_NOFILE="$(s3_auditrow "$S3F_NO" SPEC file)"
if [ "$S3F_ADDED" = "{'ok': True}" ] && [ "$S3F_STATE" = "importedUnsigned" ] && [ "$S3F_TEXT" = "imported from $S3F_FILE, not yet signed" ] \
        && [ "$S3F_FILEOF" = "$S3F_FILE" ] && [ "$S3F_OVR" = "True" ] && [ "$S3F_ROUND" = "1" ] && [ "$S3F_PLAN" = "missing" ] \
        && [ "$S3F_NOSTATE" = "missing" ] && [ "$S3F_NOTEXT" = "not audited" ] && [ "$S3F_NOFILE" = "None" ]; then
    pass "stage3-d19-audit-row-in-the-snapshot the SPEC row of $S3F_SP reads state $S3F_STATE, '$S3F_TEXT', file $S3F_FILEOF, round $S3F_ROUND, overridable $S3F_OVR; its PLAN row reads $S3F_PLAN; the SPEC row of $S3F_NO (no audit) reads state $S3F_NOSTATE, '$S3F_NOTEXT', file $S3F_NOFILE"
else
    fail "stage3-d19-audit-row-in-the-snapshot wanted add_audit_from_file applied, the SPEC row of $S3F_SP importedUnsigned with 'imported from $S3F_FILE, not yet signed', that file, round 1, overridable True, its PLAN row missing, and the SPEC row of $S3F_NO missing 'not audited' with no file; got added '$S3F_ADDED' state '$S3F_STATE' text '$S3F_TEXT' file '$S3F_FILEOF' round '$S3F_ROUND' overridable '$S3F_OVR' plan '$S3F_PLAN' control state '$S3F_NOSTATE' text '$S3F_NOTEXT' file '$S3F_NOFILE' answers: $(head -c 2500 "$WS/s3-f.json")"
fi
s3_end
# --- end of stage3-d19-audit-row-in-the-snapshot ---

# --- stage3-d21-mark-moves-on-the-engines-answer (F5b) ---
# NEEDS: a chat of the person's client, whose mode is set through the config option mode (session/set_config_option). The client sets team, reads the
# snapshot's run.mode, sets a value the engine does not know ("both"), reads the snapshot again, then sets single and reads it. FINAL CONSUMER: the engine's
# answer to each set (the mode it carries as the current value, or its refusal) and the snapshot's run.mode, which the page's mark is drawn from.
s3_begin stage3-d21-mark-moves-on-the-engines-answer
s3_run "$WS/s3-g.json" '[{"op":"setmode","value":"team"},{"op":"snapshot"},{"op":"setmode","value":"both"},{"op":"snapshot"},{"op":"setmode","value":"single"},{"op":"snapshot"}]'
s3_modeof() {   # s3_modeof <index of a set answer>: the mode the engine's answer carries as its current value
    s3_py "$WS/s3-g.json" '[o["currentValue"] for o in R[int(A[0])]["result"]["configOptions"] if o["id"] == "mode"][0]' "$1"
}
S3G_TEAM="$(s3_modeof 0)"
S3G_TEAM_READ="$(s3_py "$WS/s3-g.json" 'R[1]["result"]["run"]["mode"]')"
S3G_BAD="$(s3_py "$WS/s3-g.json" 'R[2]["error"]["message"] if R[2]["error"] else None')"
S3G_BAD_READ="$(s3_py "$WS/s3-g.json" 'R[3]["result"]["run"]["mode"]')"
S3G_SINGLE="$(s3_modeof 4)"
S3G_SINGLE_READ="$(s3_py "$WS/s3-g.json" 'R[5]["result"]["run"]["mode"]')"
if [ "$S3G_TEAM" = "team" ] && [ "$S3G_TEAM_READ" = "team" ] && [ "$S3G_BAD" = "Mode is team or single, not: both" ] && [ "$S3G_BAD_READ" = "team" ] \
        && [ "$S3G_SINGLE" = "single" ] && [ "$S3G_SINGLE_READ" = "single" ]; then
    pass "stage3-d21-mark-moves-on-the-engines-answer the engine answered team and the snapshot read $S3G_TEAM_READ; it refused 'both' with '$S3G_BAD' and the snapshot still read $S3G_BAD_READ; it answered single and the snapshot read $S3G_SINGLE_READ"
else
    fail "stage3-d21-mark-moves-on-the-engines-answer wanted the answers team / refusal 'Mode is team or single, not: both' / single and the snapshot's run.mode team, team, single; got set team '$S3G_TEAM' read '$S3G_TEAM_READ'; set both '$S3G_BAD' read '$S3G_BAD_READ'; set single '$S3G_SINGLE' read '$S3G_SINGLE_READ' answers: $(head -c 2500 "$WS/s3-g.json")"
fi
s3_end
# --- end of stage3-d21-mark-moves-on-the-engines-answer ---

# --- stage3-d22-single-refuses-a-project-manager-hire (F5b) ---
# NEEDS: a chat whose main brain is the echoing stand-in, which keeps the session id the engine gave it (s3-brain-new.json); two seat files whose seats are
# switched off (enabled: false), so that a hire the mode lets through ends at that refusal and starts no brain. The client sets single, types one message (the
# brain starts and presents its session id), then calls hire over the MCP door under that session id, as main does: the project-manager seat and the spec-auditor
# (a reviewer); then sets team and hires the project manager again. FINAL CONSUMER: the hire tool's answer to main. D22: in Single, main works alone and hires only
# reviewers and, on his release word, the release manager; the refusal of a project manager names that rule; the same hire in Team is not refused for it.
s3_begin stage3-d22-single-refuses-a-project-manager-hire
# a hire is refused before anything else when no brain is stored for its seat (28h z53), so the two seats get one in a copy of the seats-brains file
S3H_OLD_BRAINS="$SEATS_BRAINS_FILE"
cp "$SEATS_BRAINS_FILE" "$WS/seats-brains-d22"
printf ';%s' 'project-manager=cursor/standin;spec-auditor=cursor/standin' >> "$WS/seats-brains-d22"
stop_resident
export SEATS_BRAINS_FILE="$WS/seats-brains-d22"
start_resident "-Djawata.plans.folder=$S3_PLANS"
export SEATS_BRAINS_FILE="$S3H_OLD_BRAINS"
rm -f "$WS/s3-brain-new.json"
mkdir -p "$WS/s3-seats"
for S3H_SEAT in project-manager spec-auditor; do
    printf -- '---\nname: %s\nbrain: cursor\nenabled: false\naccepts_uncontained_writes: true\ntools: [experience]\nttl_secs: 600\n---\n\nYou are the e2e mode seat.\n' "$S3H_SEAT" > "$WS/s3-seats/$S3H_SEAT.md"
done
s3_hire_args() {   # s3_hire_args <seat>: the hire of that seat by main
    printf '{"hirer":"main","seat":"%s","seatFile":"%s/s3-seats/%s.md","task":"the end-to-end check","brief":"d22","steps":[{"tool":"health_check","arguments":{}}],"workingDirectory":"%s"}' "$1" "$WS" "$1" "$WS"
}
s3_run "$WS/s3-h.json" '[{"op":"setmode","value":"single"},{"op":"prompt","text":"hello"},{"op":"mcp","as":"brain","tool":"hire","arguments":'"$(s3_hire_args project-manager)"'},{"op":"mcp","as":"brain","tool":"hire","arguments":'"$(s3_hire_args spec-auditor)"'},{"op":"setmode","value":"team"},{"op":"mcp","as":"brain","tool":"hire","arguments":'"$(s3_hire_args project-manager)"'}]'
s3_hired() {   # s3_hired <index of an mcp answer>: the text of the hire tool's answer
    s3_py "$WS/s3-h.json" 'R[int(A[0])]["result"]["result"]["content"][0]["text"]' "$1"
}
S3H_PM_SINGLE="$(s3_hired 2)"
S3H_AUD_SINGLE="$(s3_hired 3)"
S3H_PM_TEAM="$(s3_hired 5)"
S3H_RULE="the mode is Single: in Single, main works alone and hires only reviewers and, on his release word, the release manager; switch the mode to Team to work the plan through a project manager"
S3H_KEY="$(s3_py "$WS/s3-h.json" 'R[2].get("key")')"
S3H_REFUSAL="$(printf '%s' "$S3H_PM_SINGLE" | python3 -I -c 'import json, sys; print(json.load(sys.stdin)["error"]["message"])' 2>&1)"
case "$S3H_PM_SINGLE" in *HIRE_NOT_ALLOWED*) S3H_CODE=1 ;; *) S3H_CODE=0 ;; esac
case "$S3H_AUD_SINGLE$S3H_PM_TEAM" in *HIRE_NOT_ALLOWED*) S3H_OTHER=1 ;; *) S3H_OTHER=0 ;; esac
case "$S3H_PM_TEAM" in *"switched off"*) S3H_TEAM_WHY="its seat is switched off" ;; *) S3H_TEAM_WHY="" ;; esac
if [ "$S3H_CODE" = "1" ] && [ "$S3H_REFUSAL" = "$S3H_RULE" ] && [ "$S3H_OTHER" = "0" ] && [ -n "$S3H_TEAM_WHY" ]; then
    pass "stage3-d22-single-refuses-a-project-manager-hire in Single the engine refused main's hire of the project-manager seat with HIRE_NOT_ALLOWED: '$S3H_REFUSAL'; the spec-auditor (a reviewer) in Single and the project manager in Team were not refused for the mode (the project manager in Team ended at: $S3H_TEAM_WHY)"
else
    fail "stage3-d22-single-refuses-a-project-manager-hire wanted HIRE_NOT_ALLOWED with '$S3H_RULE' for the project manager in Single and no mode refusal for the spec-auditor in Single or the project manager in Team; got code-found '$S3H_CODE' refusal '$S3H_REFUSAL' other-refused '$S3H_OTHER' team-why '$S3H_TEAM_WHY' key '$S3H_KEY' pm-single: $(printf '%s' "$S3H_PM_SINGLE" | head -c 500) auditor-single: $(printf '%s' "$S3H_AUD_SINGLE" | head -c 500) pm-team: $(printf '%s' "$S3H_PM_TEAM" | head -c 500) brain-given: $(head -c 500 "$WS/s3-brain-new.json" 2>&1) answers: $(head -c 1500 "$WS/s3-h.json")"
fi
s3_end
# --- end of stage3-d22-single-refuses-a-project-manager-hire ---

# --- stage3-d23-mode-held-into-a-new-chat (F5b) ---
# NEEDS: the person's client, one chat set to team, then a NEW chat (session/new) on the same engine, then the same on a fresh engine. D23's sentence ("a new chat
# after he chose Team opens in Team") is kept by the chat's host, which applies his last choice to the new chat with the config option (jawata-chat, the D23
# reopen fix): the engine holds the mode per chat and opens every chat in Single (PrincipalSession), so this script cannot read a new chat "in Team" without that
# host (f5b.md, Not reached). What the engine does for it, and the check reads: a new chat opens in the default whatever the first chat is in; the host's apply
# (set team on the new chat) is answered team, and a fresh engine's new chat reads the default. FINAL CONSUMER: the options in the engine's answer to session/new
# and to the set, the same the host reads.
s3_begin stage3-d23-mode-held-into-a-new-chat
s3_run "$WS/s3-i.json" '[{"op":"setmode","value":"team"},{"op":"newchat"},{"op":"setmode","value":"team"}]'
stop_resident
start_resident "-Djawata.plans.folder=$S3_PLANS"
s3_run "$WS/s3-i2.json" '[{"op":"newchat"}]'
s3_newmode() {   # s3_newmode <file> <index>: the mode the engine's answer at that index carries as its current value
    s3_py "$1" '[o["currentValue"] for o in R[int(A[0])]["result"]["configOptions"] if o["id"] == "mode"][0]' "$2"
}
S3I_FIRST="$(s3_newmode "$WS/s3-i.json" 0)"
S3I_NEW="$(s3_newmode "$WS/s3-i.json" 1)"
S3I_APPLIED="$(s3_newmode "$WS/s3-i.json" 2)"
S3I_FRESH="$(s3_newmode "$WS/s3-i2.json" 0)"
if [ "$S3I_FIRST" = "team" ] && [ "$S3I_NEW" = "single" ] && [ "$S3I_APPLIED" = "team" ] && [ "$S3I_FRESH" = "single" ]; then
    pass "stage3-d23-mode-held-into-a-new-chat the first chat was set to $S3I_FIRST; a new chat on the same engine opened in $S3I_NEW (the engine keeps no mode across chats: the chat's host applies his last choice); the host's apply on the new chat was answered $S3I_APPLIED; a new chat on a fresh engine opened in $S3I_FRESH"
else
    fail "stage3-d23-mode-held-into-a-new-chat wanted first chat team, new chat single (the default), apply on the new chat team, fresh engine's new chat single; got first '$S3I_FIRST' new '$S3I_NEW' applied '$S3I_APPLIED' fresh '$S3I_FRESH' answers: $(head -c 1200 "$WS/s3-i.json") fresh: $(head -c 800 "$WS/s3-i2.json")"
fi
s3_end
# --- end of stage3-d23-mode-held-into-a-new-chat ---

# --- stage2-shared (R2-1a) ---
# What the stage2 checks of D10 share, besides the stage3 helpers above. The plans folder of each check is a git repository whose remote origin is a LOCAL bare
# repository under $WS (git init --bare; no network, never a real remote); the record's commits are read where the person's record ends up, the bare repository's log.
s2_repo_at() {   # s2_repo_at <plans folder> <bare repository>: a git repository with origin the bare one, one first commit pushed, the branch main tracking origin/main
    rm -rf "$1" "$2"
    git init -q --bare "$2"
    git init -q -b main "$1"
    git -C "$1" config user.name "e2e plans"
    git -C "$1" config user.email "e2e-plans@example.invalid"
    git -C "$1" remote add origin "$2"
    printf 'the plans of an end-to-end check\n' > "$1/README.md"
    git -C "$1" add README.md
    git -C "$1" commit -q -m "e2e first commit"
    git -C "$1" push -q -u origin main
}
s2_repo() {   # s2_repo <check name>: S2_PLANS is the plans folder s3_begin starts the resident on, S2_BARE its origin
    S2_PLANS="$WS/plans-$1"
    S2_BARE="$WS/bare-$1.git"
    s2_repo_at "$S2_PLANS" "$S2_BARE"
}
s2_subjects() {   # s2_subjects <bare repository>: the subjects of its commits on main, newest first
    git -C "$1" log --format=%s main 2>&1
}
s2_wait_subject() {   # s2_wait_subject <bare repository> <fixed text>: waits up to 40 s until a commit subject there holds the text
    for _ in $(seq 1 40); do
        s2_subjects "$1" | grep -qF -- "$2" && return 0
        sleep 1
    done
    return 1
}
# --- end of stage2-shared ---

# --- stage2-d10-finding-added-pushed (R2-1a) ---
# NEEDS: a plans folder that is a git repository with a local bare origin; a scratch sprint made through the MCP door and a stage added to it through the MCP door's
# stage_add, whose origin names a finding (the engine has no door that adds a finding as a row of its own: a finding enters the record as the origin of the stage it
# gives rise to; r21a.md, Not reached). FINAL CONSUMER: the bare repository's log (its newest commit carries the engine's message "stage <id> added to sprint <name>")
# and the record file in that commit.
s2_repo stage2-d10-finding-added-pushed
s3_begin stage2-d10-finding-added-pushed
S2A_SP="28e2e-s2d10a"
S2A_ADD="$(call project '{"action":"sprint_add","name":"'"$S2A_SP"'"}')"
answered stage2-d10-finding-added-pushed "$S2A_ADD" && true
s2_wait_subject "$S2_BARE" "sprint $S2A_SP added" && true
S2A_BEFORE="$(git -C "$S2_BARE" rev-parse main 2>&1)"
S2A_STAGE="$(call project '{"action":"stage_add","sprint":"'"$S2A_SP"'","id":"s2d10a-1","title":"the stage a finding gave rise to","origin":"finding F-s2d10a-1","releaseAdvice":"no","releaseReason":"s2 harness"}')"
answered stage2-d10-finding-added-pushed "$S2A_STAGE" && true
S2A_WORD="stage s2d10a-1 added to sprint $S2A_SP"
s2_wait_subject "$S2_BARE" "$S2A_WORD" && true
S2A_AFTER="$(git -C "$S2_BARE" rev-parse main 2>&1)"
S2A_TOP="$(git -C "$S2_BARE" log -1 --format=%s main 2>&1)"
S2A_FILE="$(git -C "$S2_BARE" show main:project-control.json 2>&1 | grep -c 'F-s2d10a-1')"
if [ "$S2A_BEFORE" != "$S2A_AFTER" ] && [ "$S2A_TOP" = "$S2A_WORD" ] && [ "$S2A_FILE" -ge 1 ]; then
    pass "stage2-d10-finding-added-pushed the stage added from a finding was committed in the plans folder and pushed: the local bare repository's newest commit moved ${S2A_BEFORE:0:12} -> ${S2A_AFTER:0:12} and reads '$S2A_TOP', and its project-control.json names the finding"
else
    fail "stage2-d10-finding-added-pushed wanted the bare repository's newest commit to move and read '$S2A_WORD' with the finding in project-control.json; before '$S2A_BEFORE' after '$S2A_AFTER' newest '$S2A_TOP' file lines with the finding $S2A_FILE; log: $(s2_subjects "$S2_BARE" | head -c 400) stage_add: $(printf '%s' "$S2A_STAGE" | head -c 400)"
fi
s3_end
# --- end of stage2-d10-finding-added-pushed ---

# --- stage2-d10-stage-closed-pushed (R2-1a) ---
# NEEDS: a plans folder that is a git repository with a local bare origin; a scratch sprint with one stage that has no checkpoint, made imported, holding one plan of
# one step whose gate is a lookup of a git status of a throwaway repository; the same MCP session's own lookup call passes the gate (the way stage3-d17-stage-close-refused
# reaches a closed stage: ProjectRecord#stageClosed). FINAL CONSUMER: the bare repository's log (no commit names the stage closed before the lookup, one does after) and
# the snapshot's closed list.
s2_repo stage2-d10-stage-closed-pushed
s3_begin stage2-d10-stage-closed-pushed
S2B_SP="28e2e-s2d10b"
S2B_ADD="$(call project '{"action":"sprint_found","name":"'"$S2B_SP"'","stages":[{"id":"s2d10b-1","title":"stage without a checkpoint","origin":"from the plan","releaseAdvice":"no","releaseReason":"s2 harness"}]}')"
answered stage2-d10-stage-closed-pushed "$S2B_ADD" && true
s3_run "$WS/s2-b0.json" '[{"op":"command","name":"import_sprint","arguments":{"sprint":"'"$S2B_SP"'"}}]'
git init -q "$WS/s2b-repo"
S2B_GATE='{"tool":"lookup","arguments":{"kind":"git_status","folder":"'"$WS"'/s2b-repo"}}'
S2B_PLAN="$(call plan_steps '{"action":"enter","name":"s2d10b plan one","stage":"s2d10b-1","steps":[{"title":"the one step","check":'"$S2B_GATE"'}]}')"
S2B_WORD="stage s2d10b-1 closed in sprint $S2B_SP"
s2_wait_subject "$S2_BARE" "sprint $S2B_SP imported" && true
S2B_COUNT_BEFORE="$(s2_subjects "$S2_BARE" | wc -l)"
S2B_NAMED_BEFORE="$(s2_subjects "$S2_BARE" | grep -cF -- "$S2B_WORD")"
S2B_LOOKED="$(call lookup '{"kind":"git_status","folder":"'"$WS"'/s2b-repo"}')"
s2_wait_subject "$S2_BARE" "$S2B_WORD" && true
S2B_COUNT_AFTER="$(s2_subjects "$S2_BARE" | wc -l)"
S2B_NAMED_AFTER="$(s2_subjects "$S2_BARE" | grep -cF -- "$S2B_WORD")"
s3_run "$WS/s2-b.json" '[{"op":"snapshot"}]'
S2B_CLOSED="$(s3_py "$WS/s2-b.json" '[c["stage"] for c in R[0]["result"]["closed"] if c["sprint"] == A[0]]' "$S2B_SP")"
if [ "$S2B_NAMED_BEFORE" = "0" ] && [ "$S2B_NAMED_AFTER" = "1" ] && [ "$S2B_COUNT_AFTER" -gt "$S2B_COUNT_BEFORE" ] && [ "$S2B_CLOSED" = "['s2d10b-1']" ]; then
    pass "stage2-d10-stage-closed-pushed the stage that became closed was committed and pushed once: the bare repository held $S2B_COUNT_BEFORE commits with none naming '$S2B_WORD' before the plan's gate passed and $S2B_COUNT_AFTER after, one naming it; the snapshot's closed list reads $S2B_CLOSED; newest: $(s2_subjects "$S2_BARE" | head -n 1)"
else
    fail "stage2-d10-stage-closed-pushed wanted no commit naming '$S2B_WORD' before the gate passed and exactly one after, more commits after than before, and the snapshot's closed list ['s2d10b-1']; got named before $S2B_NAMED_BEFORE after $S2B_NAMED_AFTER commits $S2B_COUNT_BEFORE -> $S2B_COUNT_AFTER closed '$S2B_CLOSED'; log: $(s2_subjects "$S2_BARE" | head -c 500) sprint_found: $(printf '%s' "$S2B_ADD" | head -c 300) plan: $(printf '%s' "$S2B_PLAN" | head -c 300) lookup: $(printf '%s' "$S2B_LOOKED" | head -c 200)"
fi
s3_end
# --- end of stage2-d10-stage-closed-pushed ---

# --- stage2-d10-sprint-imported-or-closed-pushed (R2-1a) ---
# NEEDS: a plans folder that is a git repository with a local bare origin; a FOUND sprint made through the MCP door's sprint_found; the person's client gives the HOST
# commands import_sprint and close_sprint in that order. FINAL CONSUMER: the bare repository's log, whose newest two commits are the engine's messages "sprint <name> closed"
# and, before it, "sprint <name> imported" (two commits, in order).
s2_repo stage2-d10-sprint-imported-or-closed-pushed
s3_begin stage2-d10-sprint-imported-or-closed-pushed
S2C_SP="28e2e-s2d10c"
S2C_ADD="$(call project '{"action":"sprint_found","name":"'"$S2C_SP"'","stages":[{"id":"s2d10c-1","title":"a stage","origin":"from the plan","releaseAdvice":"no","releaseReason":"s2 harness"}]}')"
answered stage2-d10-sprint-imported-or-closed-pushed "$S2C_ADD" && true
S2C_COUNT_BEFORE="$(s2_subjects "$S2_BARE" | wc -l)"
s3_run "$WS/s2-c.json" '[{"op":"command","name":"import_sprint","arguments":{"sprint":"'"$S2C_SP"'"}},{"op":"command","name":"close_sprint","arguments":{"sprint":"'"$S2C_SP"'"}}]'
s2_wait_subject "$S2_BARE" "sprint $S2C_SP closed" && true
S2C_COUNT_AFTER="$(s2_subjects "$S2_BARE" | wc -l)"
S2C_NEWEST="$(s2_subjects "$S2_BARE" | head -n 1)"
S2C_SECOND="$(s2_subjects "$S2_BARE" | sed -n 2p)"
if [ "$S2C_NEWEST" = "sprint $S2C_SP closed" ] && [ "$S2C_SECOND" = "sprint $S2C_SP imported" ] && [ "$S2C_COUNT_AFTER" -ge $((S2C_COUNT_BEFORE + 2)) ]; then
    pass "stage2-d10-sprint-imported-or-closed-pushed the HOST commands import_sprint and close_sprint each made a commit in the local bare repository, in order: '$S2C_SECOND' then '$S2C_NEWEST' ($S2C_COUNT_BEFORE -> $S2C_COUNT_AFTER commits)"
else
    fail "stage2-d10-sprint-imported-or-closed-pushed wanted the newest two commits 'sprint $S2C_SP closed' over 'sprint $S2C_SP imported' and two more commits than before; got newest '$S2C_NEWEST' second '$S2C_SECOND' commits $S2C_COUNT_BEFORE -> $S2C_COUNT_AFTER; log: $(s2_subjects "$S2_BARE" | head -c 500) answers: $(head -c 800 "$WS/s2-c.json") sprint_found: $(printf '%s' "$S2C_ADD" | head -c 300)"
fi
s3_end
# --- end of stage2-d10-sprint-imported-or-closed-pushed ---

# --- stage2-d10-chooser-plans-folder (R2-1a) ---
# NEEDS: two plans folders that are git repositories with local bare origins; the resident starts on the first, a sprint is made in it, and the person's client gives the HOST
# command use_plans_folder with the second (what the host's "Choose plans folder..." hands the engine after the chooser; the window part is the studio's own, r21a.md Not
# reached). Then the engine is started next the way the studio starts it, with -Djawata.plans.folder=<the chosen folder>, and again without the property. FINAL CONSUMER: the
# snapshot's plansFolder, the second bare repository's log and the record file in the chosen folder.
s2_repo stage2-d10-chooser-plans-folder
S2D_CHOSEN="$WS/chosen-stage2-d10-chooser-plans-folder"
S2D_CHOSEN_BARE="$WS/bare-chosen-stage2-d10-chooser-plans-folder.git"
s2_repo_at "$S2D_CHOSEN" "$S2D_CHOSEN_BARE"
s3_begin stage2-d10-chooser-plans-folder
S2D_SP="28e2e-s2d10d"
S2D_ADD="$(call project '{"action":"sprint_add","name":"'"$S2D_SP"'"}')"
answered stage2-d10-chooser-plans-folder "$S2D_ADD" && true
s3_run "$WS/s2-d.json" '[{"op":"command","name":"use_plans_folder","arguments":{"path":"'"$S2D_CHOSEN"'"}},{"op":"snapshot"}]'
S2D_ANSWER="$(s3_py "$WS/s2-d.json" 'R[0]["result"]')"
S2D_REFUSED="$(s3_py "$WS/s2-d.json" 'R[0]["result"].get("refused")')"
S2D_NOW="$(s3_py "$WS/s2-d.json" 'R[1]["result"].get("plansFolder")')"
s2_wait_subject "$S2D_CHOSEN_BARE" "plans folder $S2D_CHOSEN taken into use" && true
S2D_PUSHED="$(s2_subjects "$S2D_CHOSEN_BARE" | head -n 1)"
S2D_FILE="$(git -C "$S2D_CHOSEN_BARE" show main:project-control.json 2>&1 | grep -c "$S2D_SP")"
# the engine started next, the way the studio starts it: the property carries the chosen folder
stop_resident
start_resident "-Djawata.plans.folder=$S2D_CHOSEN"
s3_run "$WS/s2-d2.json" '[{"op":"snapshot"}]'
S2D_NEXT="$(s3_py "$WS/s2-d2.json" 'R[0]["result"].get("plansFolder")')"
S2D_NEXT_SPRINT="$(s3_py "$WS/s2-d2.json" '[s["name"] for s in R[0]["result"]["sprints"] if s["name"] == A[0]]' "$S2D_SP")"
# and started again with no property at all: what the engine alone reads back
stop_resident
start_resident
s3_run "$WS/s2-d3.json" '[{"op":"snapshot"}]'
S2D_BARE_ENGINE="$(s3_py "$WS/s2-d3.json" 'R[0]["result"].get("plansFolder")')"
if [ "$S2D_REFUSED" = "None" ]; then S2D_OK=1; else S2D_OK=0; fi
if [ "$S2D_OK" = 1 ] && [ "$S2D_NOW" = "$S2D_CHOSEN" ] && [ "$S2D_PUSHED" = "plans folder $S2D_CHOSEN taken into use" ] && [ "$S2D_FILE" -ge 1 ] \
    && [ "$S2D_NEXT" = "$S2D_CHOSEN" ] && [ "$S2D_NEXT_SPRINT" = "['$S2D_SP']" ]; then
    pass "stage2-d10-chooser-plans-folder use_plans_folder was answered $S2D_ANSWER; the snapshot's plansFolder reads $S2D_NOW; the chosen folder's bare repository's newest commit reads '$S2D_PUSHED' and its project-control.json holds the sprint; the engine started next with -Djawata.plans.folder=$S2D_CHOSEN reports plansFolder $S2D_NEXT and holds the sprint $S2D_NEXT_SPRINT; started with no property it reports plansFolder '$S2D_BARE_ENGINE' (the engine keeps no setting of its own: the studio passes the folder)"
else
    fail "stage2-d10-chooser-plans-folder wanted use_plans_folder answered without a refusal, snapshot plansFolder $S2D_CHOSEN, its bare repository's newest commit 'plans folder $S2D_CHOSEN taken into use' with the sprint in project-control.json, and the next engine (-Djawata.plans.folder=$S2D_CHOSEN) reporting that folder and the sprint; got refused '$S2D_REFUSED' answer '$S2D_ANSWER' snapshot plansFolder '$S2D_NOW' newest '$S2D_PUSHED' file lines $S2D_FILE next '$S2D_NEXT' next sprint '$S2D_NEXT_SPRINT' no-property engine '$S2D_BARE_ENGINE'; log: $(s2_subjects "$S2D_CHOSEN_BARE" | head -c 400) answers: $(head -c 600 "$WS/s2-d.json")"
fi
s3_end
# --- end of stage2-d10-chooser-plans-folder ---

# --- stage2-d11-import-enters-the-sprint (R2-1b) ---
# NEEDS: a plans folder of its own holding a sprint folder (brainstorm.md, spec.md, plan.md, evidence/ with an audit file whose verdict line reads SIGN-OFF and a
# sign-off file) and the folder of an old sprint; the principal's door (project sprint_found: the engine reads no folder by itself, the principal names the files)
# enters both; R1.3 S4b: the person's chat is given an Import order first (HOST command give_order, handed on to the chat, in work in the record), so ONE sprint_found
# turns the sprint into an OPEN one with its audit counted and its SPEC sign-off signed (an entry of way FILE); sign_import is gone. The person's client then gives the
# HOST command close_sprint for the old sprint and reads the snapshot. FINAL CONSUMER: the snapshot read back through _jawata/project/snapshot (the rows the page draws).
s3_begin stage2-d11-import-enters-the-sprint
S2E_SP="28e2e-s2d11"
S2E_OLD="28e2e-s2d11old"
S2E_DIR="$S3_PLANS/$S2E_SP"
mkdir -p "$S2E_DIR/evidence" "$S3_PLANS/$S2E_OLD"
printf '# brainstorm\nthe sprint as it stood\n' > "$S2E_DIR/brainstorm.md"
printf '# spec\nthe spec as it was signed\n' > "$S2E_DIR/spec.md"
printf '# plan\nthe plan as it was approved\n' > "$S2E_DIR/plan.md"
printf 'the spec audit of the sprint\nVERDICT: SIGN-OFF\n' > "$S2E_DIR/evidence/spec-audit.md"
printf 'GATE 1: he signed the spec\n' > "$S2E_DIR/evidence/gate1-signoff.md"
printf '# brainstorm of an old sprint\n' > "$S3_PLANS/$S2E_OLD/brainstorm.md"
s2_chat '[{"op":"command","name":"give_order","arguments":{"kind":"IMPORT","subject":""}},{"op":"snapshot","until":["OPEN"]}]' > "$WS/s2-e-order.json"
S2E_ORDER="$(s2_py "$WS/s2-e-order.json" '(R[0]["result"].get("ok"), [o["state"] for o in R[1]["result"]["orders"]])')"
S2E_ADD="$(call project '{"action":"sprint_found","name":"'"$S2E_SP"'","documents":{"brainstorm":"'"$S2E_DIR"'/brainstorm.md","spec":"'"$S2E_DIR"'/spec.md","plan":"'"$S2E_DIR"'/plan.md"},"stages":[{"id":"s2d11-1","title":"first stage","origin":"from the plan","releaseAdvice":"no","releaseReason":"s2 harness"},{"id":"s2d11-2","title":"second stage","origin":"from the plan","releaseAdvice":"no","releaseReason":"s2 harness"}],"audits":[{"gate":"RAW_SPEC","file":"'"$S2E_DIR"'/evidence/spec-audit.md"}],"signOffs":[{"documentStep":"SPEC","file":"'"$S2E_DIR"'/evidence/gate1-signoff.md"}]}')"
answered stage2-d11-import-enters-the-sprint "$S2E_ADD" && true
S2E_OLD_ADD="$(call project '{"action":"sprint_found","name":"'"$S2E_OLD"'","documents":{"brainstorm":"'"$S3_PLANS/$S2E_OLD"'/brainstorm.md"}}')"
answered stage2-d11-import-enters-the-sprint "$S2E_OLD_ADD" && true
S2E_AGAIN="$(call project '{"action":"sprint_found","name":"'"$S2E_SP"'"}')"
case "$S2E_AGAIN" in *"a second import of a sprint is refused"*) S2E_SECOND=refused ;; *) S2E_SECOND="not refused" ;; esac
s3_run "$WS/s2-e.json" '[{"op":"snapshot"},{"op":"command","name":"close_sprint","arguments":{"sprint":"'"$S2E_OLD"'"}},{"op":"snapshot"}]'
case "$S2E_ADD" in *standing*open*) S2E_G0=open ;; *) S2E_G0="not open" ;; esac
S2E_W0="(True, ['OPEN'])"
S2E_G2="$(s3_py "$WS/s2-e.json" '(lambda s: (s["standing"], len(s["stages"]), [(a["kind"], a["gate"], a["file"], a["signedAt"] is not None, a["verdict"], a["counts"]) for a in s["audits"]], [(p["documentStep"], p["state"], [e["way"] for e in p["entries"]]) for p in s["documentSteps"] if p["documentStep"] == "SPEC"], [(p["documentStep"], p["document"]) for p in s["documentSteps"] if p["documentStep"] in ("BRAINSTORM", "SPEC", "PLAN")]))([s for s in R[0]["result"]["sprints"] if s["name"] == A[0]][0])' "$S2E_SP")"
S2E_W2="('open', 2, [('imported', 'RAW_SPEC', '$S2E_DIR/evidence/spec-audit.md', True, 'SIGN_OFF', True)], [('SPEC', 'DONE', ['FILE'])], [('BRAINSTORM', '$S2E_DIR/brainstorm.md'), ('SPEC', '$S2E_DIR/spec.md'), ('PLAN', '$S2E_DIR/plan.md')])"
S2E_G1="$(s3_py "$WS/s2-e.json" 'R[1]["result"].get("ok")')"
S2E_G6="$(s3_py "$WS/s2-e.json" '[(s["standing"], "audits" in s) for s in R[2]["result"]["sprints"] if s["name"] == A[0]]' "$S2E_OLD")"
S2E_W6="[('closed', False)]"
if [ "$S2E_ORDER" = "$S2E_W0" ] && [ "$S2E_G0" = "open" ] && [ "$S2E_G2" = "$S2E_W2" ] && [ "$S2E_G1" = "True" ] && [ "$S2E_G6" = "$S2E_W6" ] && [ "$S2E_SECOND" = "refused" ]; then
    pass "stage2-d11-import-enters-the-sprint with the Import order in work ($S2E_ORDER) one sprint_found entered the sprint $S2E_G0 with its 2 stages, its documents, its audit read from $S2E_DIR/evidence/spec-audit.md counted and its SPEC sign-off signed as an entry of way FILE, shown '$S2E_G2'; close_sprint closed the old sprint: $S2E_G6; a second sprint_found of it was $S2E_SECOND"
else
    fail "stage2-d11-import-enters-the-sprint wanted the order given $S2E_W0, sprint_found answering standing open, then open $S2E_W2, close_sprint ok true then old $S2E_W6 and the second sprint_found refused; got order '$S2E_ORDER' answer '$S2E_G0' open '$(printf '%s' "$S2E_G2" | head -c 900)' close-ok '$S2E_G1' old '$S2E_G6' second '$S2E_SECOND' ($(printf '%s' "$S2E_AGAIN" | head -c 300)); sprint_found: $(printf '%s' "$S2E_ADD" | head -c 300) old: $(printf '%s' "$S2E_OLD_ADD" | head -c 200) answers: $(head -c 1200 "$WS/s2-e.json")"
fi
s3_end
# --- end of stage2-d11-import-enters-the-sprint ---

# --- stage2-d13b-start-up-document-cut (R2-1b) ---
# NEEDS: an EMPTY plans folder of its own and a start-up document (a file) naming two sprints; the cut is the principal's (it reads the document and names the
# sprints; the engine has no code that reads a start-up document: r21b.md, Not reached): the engine door it calls for each sprint is project sprint_add with
# startupDocument, which makes the sprint's folder and enters the sprint. The person's client reads the snapshot. FINAL CONSUMER: the plans folder on disk and the
# snapshot read back through _jawata/project/snapshot.
s3_begin stage2-d13b-start-up-document-cut
S2F_DOC="$WS/startup-stage2-d13b.md"
S2F_A="28e2e-s2d13b-a"
S2F_B="28e2e-s2d13b-b"
printf '# start-up document\n\n## %s\nthe first sprint\n\n## %s\nthe second sprint\n' "$S2F_A" "$S2F_B" > "$S2F_DOC"
S2F_EMPTY="$(find "$S3_PLANS" -mindepth 1 -maxdepth 1 -type d | wc -l)"   # no sprint folder yet (the record's own file may stand there)
S2F_ADD_A="$(call project '{"action":"sprint_add","name":"'"$S2F_A"'","startupDocument":"'"$S2F_DOC"'"}')"
answered stage2-d13b-start-up-document-cut "$S2F_ADD_A" && true
S2F_ADD_B="$(call project '{"action":"sprint_add","name":"'"$S2F_B"'","startupDocument":"'"$S2F_DOC"'"}')"
answered stage2-d13b-start-up-document-cut "$S2F_ADD_B" && true
S2F_DISK=""
for S2F_N in "$S2F_A" "$S2F_B"; do
    for S2F_F in brainstorm.md spec.md plan.md; do [ -s "$S3_PLANS/$S2F_N/$S2F_F" ] && S2F_DISK="$S2F_DISK $S2F_F"; done
    [ -d "$S3_PLANS/$S2F_N/evidence" ] && S2F_DISK="$S2F_DISK evidence/"
    grep -qF -- "$S2F_DOC" "$S3_PLANS/$S2F_N/brainstorm.md" && S2F_DISK="$S2F_DISK brainstorm-names-the-document"
done
S2F_DISK_WANT=" brainstorm.md spec.md plan.md evidence/ brainstorm-names-the-document brainstorm.md spec.md plan.md evidence/ brainstorm-names-the-document"
s3_run "$WS/s2-f.json" '[{"op":"snapshot"}]'
S2F_SNAP="$(s3_py "$WS/s2-f.json" 'sorted((s["name"], s["standing"], s["cutFrom"]) for s in R[0]["result"]["sprints"])')"
S2F_SNAP_WANT="[('$S2F_A', 'open', '$S2F_DOC'), ('$S2F_B', 'open', '$S2F_DOC')]"
if [ "$S2F_EMPTY" = "0" ] && [ "$S2F_DISK" = "$S2F_DISK_WANT" ] && [ "$S2F_SNAP" = "$S2F_SNAP_WANT" ]; then
    pass "stage2-d13b-start-up-document-cut on an empty plans folder the start-up document was cut into two sprints: each folder holds brainstorm.md, spec.md, plan.md and evidence/ on disk (the brainstorm names the document), and the snapshot lists $S2F_SNAP"
else
    fail "stage2-d13b-start-up-document-cut wanted a plans folder with no sprint folder (got $S2F_EMPTY folders), per sprint the files '$S2F_DISK_WANT' and the snapshot's sprints $S2F_SNAP_WANT; got files '$S2F_DISK' snapshot '$(printf '%s' "$S2F_SNAP" | head -c 600)'; sprint_add: $(printf '%s' "$S2F_ADD_A" | head -c 300) $(printf '%s' "$S2F_ADD_B" | head -c 300) answers: $(head -c 800 "$WS/s2-f.json")"
fi
s3_end
# --- end of stage2-d13b-start-up-document-cut ---

# --- stage2-d14-waiting-for-you-with-a-sign-off (R2-1b) ---
# NEEDS: a scratch sprint made through the MCP door in a plans folder of its own, whose spec.md is then written (no longer the template, so the spec phase is in
# progress and waits for his sign-off); the person's client reads the snapshot, types "/override <sprint> spec" on the HOST's chat (the way stage3-d18 lets the spec
# through), gives the HOST command sign_off and reads the snapshot again. FINAL CONSUMER: the snapshot's waitingForYou list.
# The sprint's brainstorm step is never done here, so Sprint#waitsAt answers BRAINSTORM at all three snapshots and the decisions row stands (round 7 F5 part A,
# kept by round 9b rule A: the decisions row only for BRAINSTORM); the sign-off row joins it while the spec waits.
s3_begin stage2-d14-waiting-for-you-with-a-sign-off
S2G_SP="28e2e-s2d14"
S2G_ADD="$(call project '{"action":"sprint_add","name":"'"$S2G_SP"'"}')"
answered stage2-d14-waiting-for-you-with-a-sign-off "$S2G_ADD" && true
printf '# spec\nthe spec, written and waiting for his sign-off\n' > "$S3_PLANS/$S2G_SP/spec.md"
s3_run "$WS/s2-g.json" '[{"op":"snapshot"},{"op":"prompt","text":"/override '"$S2G_SP"' spec"},{"op":"snapshot"},{"op":"command","name":"sign_off","arguments":{"sprint":"'"$S2G_SP"'","documentStep":"SPEC"}},{"op":"snapshot"}]'
S2G_BEFORE="$(s3_py "$WS/s2-g.json" '[(w["kind"], w["sprint"], w["documentStep"]) for w in R[0]["result"]["waitingForYou"]]')"
S2G_MID="$(s3_py "$WS/s2-g.json" '[(w["kind"], w["sprint"], w["documentStep"]) for w in R[2]["result"]["waitingForYou"]]')"
S2G_OK="$(s3_py "$WS/s2-g.json" 'R[3]["result"].get("ok")')"
S2G_AFTER="$(s3_py "$WS/s2-g.json" '([(w["kind"], w["sprint"]) for w in R[4]["result"]["waitingForYou"]], [p["state"] for s in R[4]["result"]["sprints"] if s["name"] == A[0] for p in s["documentSteps"] if p["documentStep"] == "SPEC"])' "$S2G_SP")"
if [ "$S2G_BEFORE" = "[('decisions', '$S2G_SP', 'BRAINSTORM')]" ] && [ "$S2G_MID" = "[('decisions', '$S2G_SP', 'BRAINSTORM'), ('signOff', '$S2G_SP', 'SPEC')]" ] && [ "$S2G_OK" = "True" ] && [ "$S2G_AFTER" = "([('decisions', '$S2G_SP')], ['DONE'])" ]; then
    pass "stage2-d14-waiting-for-you-with-a-sign-off the snapshot's waitingForYou listed $S2G_BEFORE before his /override (the sprint's brainstorm step is not done, so its decisions row stands; the spec's audit lock is closed) and $S2G_MID after it; after his sign_off (ok $S2G_OK) it reads $S2G_AFTER"
else
    fail "stage2-d14-waiting-for-you-with-a-sign-off wanted waitingForYou [('decisions', '$S2G_SP', 'BRAINSTORM')] before his /override, [('decisions', '$S2G_SP', 'BRAINSTORM'), ('signOff', '$S2G_SP', 'SPEC')] after it, an applied sign_off, and ([('decisions', '$S2G_SP')], ['DONE']) after; got before '$(printf '%s' "$S2G_BEFORE" | head -c 400)' mid '$(printf '%s' "$S2G_MID" | head -c 400)' ok '$S2G_OK' after '$(printf '%s' "$S2G_AFTER" | head -c 400)' sprint_add: $(printf '%s' "$S2G_ADD" | head -c 300) answers: $(head -c 1500 "$WS/s2-g.json")"
fi
s3_end
# --- end of stage2-d14-waiting-for-you-with-a-sign-off ---

# --- stage2-d15-ask-twice (R2-1b) ---
# NEEDS: the sprint of stage2-d14 (spec written, waiting). D15's double ask (Confirm and Cancel before a command is sent) is the PAGE's: the engine has no confirm
# argument and no two-step command (r21b.md, Not reached). What the engine owns of D15 is proved here: nothing changes until the command is given (the snapshot
# before it and after the typed override shows the spec unsigned and no sign_off in the history), the command applies on its first and only call, and the record
# keeps the time and the document's version (the history entry holds the channel, the time, the document and the SHA-256 of its bytes). FINAL CONSUMER: the snapshot's
# history and phase rows.
s3_begin stage2-d15-ask-twice
S2H_SP="28e2e-s2d15"
S2H_ADD="$(call project '{"action":"sprint_add","name":"'"$S2H_SP"'"}')"
answered stage2-d15-ask-twice "$S2H_ADD" && true
printf '# spec\nthe spec, written and waiting for his sign-off\n' > "$S3_PLANS/$S2H_SP/spec.md"
S2H_SHA="$(sha256sum "$S3_PLANS/$S2H_SP/spec.md" | cut -d' ' -f1)"
s3_run "$WS/s2-h.json" '[{"op":"snapshot"},{"op":"prompt","text":"/override '"$S2H_SP"' spec"},{"op":"snapshot"},{"op":"command","name":"sign_off","arguments":{"sprint":"'"$S2H_SP"'","documentStep":"SPEC"}},{"op":"snapshot"}]'
S2H_NOTHING="$(s3_py "$WS/s2-h.json" '[([h["name"] for h in R[i]["result"]["history"] if h["name"] == "sign_off"], [p["state"] for s in R[i]["result"]["sprints"] if s["name"] == A[0] for p in s["documentSteps"] if p["documentStep"] == "SPEC"]) for i in (0, 2)]' "$S2H_SP")"
S2H_OK="$(s3_py "$WS/s2-h.json" 'R[3]["result"].get("ok")')"
S2H_KEPT="$(s3_py "$WS/s2-h.json" '([(h["name"], h["channel"], h["arguments"].get("document"), h["arguments"].get("contentSha256"), bool(h["at"]), bool(h["hash"])) for h in R[4]["result"]["history"] if h["name"] == "sign_off"], [p["state"] for s in R[4]["result"]["sprints"] if s["name"] == A[0] for p in s["documentSteps"] if p["documentStep"] == "SPEC"])' "$S2H_SP")"
S2H_KEPT_WANT="([('sign_off', 'HOST', '$S3_PLANS/$S2H_SP/spec.md', '$S2H_SHA', True, True)], ['DONE'])"
if [ "$S2H_NOTHING" = "[([], ['IN_PROGRESS']), ([], ['IN_PROGRESS'])]" ] && [ "$S2H_OK" = "True" ] && [ "$S2H_KEPT" = "$S2H_KEPT_WANT" ]; then
    pass "stage2-d15-ask-twice before his command the snapshot showed no sign_off in the history and the spec in progress ($S2H_NOTHING); his one sign_off call applied (ok $S2H_OK) and the record kept it once with its time and the document's SHA-256: $S2H_KEPT. The page's Confirm/Cancel ask is the view's own (a page test): the engine has no confirm argument"
else
    fail "stage2-d15-ask-twice wanted nothing changed before the command ([([], ['IN_PROGRESS']), ([], ['IN_PROGRESS'])]), an applied sign_off, and one history entry $S2H_KEPT_WANT; got before '$(printf '%s' "$S2H_NOTHING" | head -c 400)' ok '$S2H_OK' kept '$(printf '%s' "$S2H_KEPT" | head -c 600)' sprint_add: $(printf '%s' "$S2H_ADD" | head -c 300) answers: $(head -c 1500 "$WS/s2-h.json")"
fi
s3_end
# --- end of stage2-d15-ask-twice ---

# --- stage2-d16-phases-move (R2-1c) ---
# NEEDS: a scratch sprint made through the MCP door in a plans folder of its own. The person's client reads the snapshot with the sprint's documents still the
# templates, the files spec.md and plan.md are then written (not signed), the client reads the snapshot again, types "/override <sprint> spec" and
# "/override <sprint> plan" on the HOST's chat (the way stage3-d18 lets the spec through), gives the HOST commands sign_off (SPEC) and approve_plan, and reads the
# snapshot a third time. FINAL CONSUMER: the snapshot's phases rows. D16: a phase whose document exists and is not signed reads in progress, his sign-off turns the
# phase done in the same command; the AUDIT phase is the audits' (D17) and neither of his commands moves it (control).
s3_begin stage2-d16-phases-move
S2I_SP="28e2e-s2d16"
S2I_ADD="$(call project '{"action":"sprint_add","name":"'"$S2I_SP"'"}')"
answered stage2-d16-phases-move "$S2I_ADD" && true
s2i_states() {   # s2i_states <out file> <index of the snapshot answer>: [(phase, state)] of SPEC, AUDIT and PLAN of the scratch sprint
    s3_py "$1" '[(p["documentStep"], p["state"]) for s in R[int(A[0])]["result"]["sprints"] if s["name"] == A[1] for p in s["documentSteps"] if p["documentStep"] in ("SPEC", "AUDIT", "PLAN")]' "$2" "$S2I_SP"
}
s3_run "$WS/s2-i0.json" '[{"op":"snapshot"}]'
S2I_TEMPLATE="$(s2i_states "$WS/s2-i0.json" 0)"
printf '# spec\nthe spec, written and not signed\n' > "$S3_PLANS/$S2I_SP/spec.md"
printf '# plan\nthe plan, written and not approved\n' > "$S3_PLANS/$S2I_SP/plan.md"
s3_run "$WS/s2-i1.json" '[{"op":"snapshot"},{"op":"prompt","text":"/override '"$S2I_SP"' spec"},{"op":"prompt","text":"/override '"$S2I_SP"' plan"},{"op":"command","name":"sign_off","arguments":{"sprint":"'"$S2I_SP"'","documentStep":"SPEC"}},{"op":"command","name":"approve_plan","arguments":{"sprint":"'"$S2I_SP"'"}},{"op":"snapshot"}]'
S2I_WRITTEN="$(s2i_states "$WS/s2-i1.json" 0)"
S2I_SIGNED="$(s2i_states "$WS/s2-i1.json" 5)"
S2I_OKS="$(s3_py "$WS/s2-i1.json" '(R[3]["result"].get("ok"), R[4]["result"].get("ok"))')"
S2I_T0_WANT="[('SPEC', 'NOT_STARTED'), ('AUDIT', 'NOT_STARTED'), ('PLAN', 'NOT_STARTED')]"
S2I_T1_WANT="[('SPEC', 'IN_PROGRESS'), ('AUDIT', 'NOT_STARTED'), ('PLAN', 'IN_PROGRESS')]"
S2I_T2_WANT="[('SPEC', 'DONE'), ('AUDIT', 'NOT_STARTED'), ('PLAN', 'DONE')]"
if [ "$S2I_TEMPLATE" = "$S2I_T0_WANT" ] && [ "$S2I_WRITTEN" = "$S2I_T1_WANT" ] && [ "$S2I_OKS" = "(True, True)" ] && [ "$S2I_SIGNED" = "$S2I_T2_WANT" ]; then
    pass "stage2-d16-phases-move the snapshot's phases read $S2I_TEMPLATE with the templates, $S2I_WRITTEN with spec.md and plan.md written and unsigned, and after his sign_off and approve_plan (ok $S2I_OKS) $S2I_SIGNED; the AUDIT phase did not move"
else
    fail "stage2-d16-phases-move wanted $S2I_T0_WANT, then $S2I_T1_WANT, then (True, True) and $S2I_T2_WANT; got '$(printf '%s' "$S2I_TEMPLATE" | head -c 300)' '$(printf '%s' "$S2I_WRITTEN" | head -c 300)' ok '$S2I_OKS' '$(printf '%s' "$S2I_SIGNED" | head -c 300)' sprint_add: $(printf '%s' "$S2I_ADD" | head -c 300) answers: $(head -c 1500 "$WS/s2-i1.json")"
fi
s3_end
# --- end of stage2-d16-phases-move ---

# --- stage2-d17-verdict-only-from-an-auditor-hire (R2-1c) ---
# NEEDS: a scratch sprint with a spec.md written and an audit file whose text is a SIGN-OFF verdict, in a plans folder of its own. A caller on the MCP door (an agent)
# gives the project tool the verdict as an argument: the action add_audit_from_file with the gate, the file and a verdict argument. FINAL CONSUMER: the tool's
# answer (his command, refused for an agent) and the snapshot's audits list and AUDIT phase of the sprint, read through the person's client. The control is the next
# check, where the same kind of sprint gets its row from the end of a real auditor hire.
s3_begin stage2-d17-verdict-only-from-an-auditor-hire
S2J_SP="28e2e-s2d17v"
S2J_ADD="$(call project '{"action":"sprint_add","name":"'"$S2J_SP"'"}')"
answered stage2-d17-verdict-only-from-an-auditor-hire "$S2J_ADD" && true
printf '# spec\nthe spec, written\n' > "$S3_PLANS/$S2J_SP/spec.md"
S2J_FILE="$WS/s2-d17-verdict.md"
printf '# Audit of the raw to spec gate\n\nVERDICT: SIGN-OFF\n' > "$S2J_FILE"
S2J_CALL="$(call project '{"action":"add_audit_from_file","sprint":"'"$S2J_SP"'","gate":"RAW_SPEC","file":"'"$S2J_FILE"'","round":1,"verdict":"SIGN-OFF"}')"
answered stage2-d17-verdict-only-from-an-auditor-hire "$S2J_CALL" && true
s3_run "$WS/s2-j.json" '[{"op":"snapshot"}]'
S2J_AUDITS="$(s3_py "$WS/s2-j.json" '[s["audits"] for s in R[0]["result"]["sprints"] if s["name"] == A[0]]' "$S2J_SP")"
S2J_AUDITPHASE="$(s3_phase "$WS/s2-j.json" 0 "$S2J_SP" AUDIT)"
case "$S2J_CALL" in *"is his command, given by the person on his channel in the view"*"HIS_COMMAND"*) S2J_REFUSED=1 ;; *) S2J_REFUSED=0 ;; esac
if [ "$S2J_REFUSED" = "1" ] && [ "$S2J_AUDITS" = "[[]]" ] && [ "$S2J_AUDITPHASE" = "NOT_STARTED" ]; then
    pass "stage2-d17-verdict-only-from-an-auditor-hire an agent's add_audit_from_file with a verdict was refused as his command ($(printf '%s' "$S2J_CALL" | head -c 260)); the snapshot's audits of $S2J_SP stay $S2J_AUDITS and its AUDIT phase reads $S2J_AUDITPHASE"
else
    fail "stage2-d17-verdict-only-from-an-auditor-hire wanted the refusal 'is his command ... HIS_COMMAND', audits [[]] and AUDIT NOT_STARTED; got refused '$S2J_REFUSED' audits '$S2J_AUDITS' audit-phase '$S2J_AUDITPHASE' call: $(printf '%s' "$S2J_CALL" | head -c 500) sprint_add: $(printf '%s' "$S2J_ADD" | head -c 300) answers: $(head -c 1500 "$WS/s2-j.json")"
fi
s3_end
# --- end of stage2-d17-verdict-only-from-an-auditor-hire ---

# --- stage2-d17-auditor-hire-end-writes-the-row (R2-1c) ---
# NEEDS: the engine restarted on a plans folder of its own with a COPY of the seats-brains file that stores spec-auditor=script/script; a scratch sprint with
# brainstorm.md and spec.md written; a seat file for spec-auditor whose brain is a stand-in script (brain: script, a few lines of shell that answer with a
# verdict line: the stand-in is the BRAIN, the engine's code is the product's own). A REAL hire of that seat through the MCP hire tool with audit {sprint, gate
# RAW_SPEC}, waited for with hire_wait; nobody calls anything else. FINAL CONSUMER: the hire's report and the snapshot's audits list and AUDIT phase of
# the sprint, read through the person's client.
s3_begin stage2-d17-auditor-hire-end-writes-the-row
S2K_OLD_BRAINS="$SEATS_BRAINS_FILE"
cp "$SEATS_BRAINS_FILE" "$WS/seats-brains-d17k"
printf ';%s' 'spec-auditor=script/script' >> "$WS/seats-brains-d17k"
stop_resident
export SEATS_BRAINS_FILE="$WS/seats-brains-d17k"
start_resident "-Djawata.plans.folder=$S3_PLANS"
export SEATS_BRAINS_FILE="$S2K_OLD_BRAINS"
S2K_SP="28e2e-s2d17k"
S2K_ADD="$(call project '{"action":"sprint_add","name":"'"$S2K_SP"'"}')"
answered stage2-d17-auditor-hire-end-writes-the-row "$S2K_ADD" && true
printf '# brainstorm\nthe brainstorm, the baseline of the audit\n' > "$S3_PLANS/$S2K_SP/brainstorm.md"
printf '# spec\nthe spec, the version audited\n' > "$S3_PLANS/$S2K_SP/spec.md"
S2K_BASE_SHA="$(sha256sum "$S3_PLANS/$S2K_SP/brainstorm.md" | cut -d' ' -f1)"
S2K_SPEC_SHA="$(sha256sum "$S3_PLANS/$S2K_SP/spec.md" | cut -d' ' -f1)"
printf '#!/bin/sh\necho "I read the spec against the brainstorm."\necho "VERDICT: SIGN-OFF"\n' > "$WS/s2k-auditor-brain.sh"
chmod +x "$WS/s2k-auditor-brain.sh"
mkdir -p "$WS/s3-seats"
printf -- '---\nname: spec-auditor\nbrain: script\nscript: %s/s2k-auditor-brain.sh\naccepts_uncontained_writes: true\ntools: [files]\nttl_secs: 300\n---\n\nYou are the e2e spec-auditor seat.\n' "$WS" > "$WS/s3-seats/spec-auditor.md"
S2K_HIRED="$(call hire '{"hirer":"main","seat":"spec-auditor","seatFile":"'"$WS"'/s3-seats/spec-auditor.md","task":"the end-to-end check","brief":"Audit the spec against the brainstorm.","audit":{"sprint":"'"$S2K_SP"'","gate":"RAW_SPEC"},"steps":[{"tool":"files","arguments":{"action":"search","folder":"'"$S3_PLANS"'/'"$S2K_SP"'","pattern":"spec","glob":"spec.md"}}],"workingDirectory":"'"$WS"'"}')"
S2K_HID="$(printf '%s' "$S2K_HIRED" | sed -n 's/.*"hireId":"\([^"]*\)".*/\1/p')"
S2K_WAITED=""
if [ -n "$S2K_HID" ]; then
    for _ in 1 2 3 4 5 6; do
        S2K_WAITED="$(call hire_wait "{\"hireId\":\"$S2K_HID\",\"waitSeconds\":50}")"
        case "$S2K_WAITED" in *'"state":"finished"'*) break ;; esac
    done
fi
s3_run "$WS/s2-k.json" '[{"op":"snapshot"}]'
S2K_ROWS="$(s3_py "$WS/s2-k.json" '[(a["gate"], a["verdict"], a["kind"], a["hireId"], a["baseline"], a["audited"], a["counts"]) for s in R[0]["result"]["sprints"] if s["name"] == A[0] for a in s["audits"]]' "$S2K_SP")"
S2K_ROWS_WANT="[('RAW_SPEC', 'SIGN_OFF', 'hire', '$S2K_HID', '$S2K_BASE_SHA', '$S2K_SPEC_SHA', True)]"
S2K_AUDITPHASE="$(s3_phase "$WS/s2-k.json" 0 "$S2K_SP" AUDIT)"
# the hire_wait report now carries auditRecorded {ok, refused} (HireReport.SENT_UP, step S2): the check reads it from the same answer as the verdict
case "$S2K_WAITED" in *'"state":"finished"'*'"verdict":"SIGN-OFF"'*) S2K_RECORDED=1 ;; *) S2K_RECORDED=0 ;; esac
S2K_AREC="$(printf '%s' "$S2K_WAITED" | python3 -c '
import re, sys
# the answer is not strict JSON (its text field nests unescaped JSON), so the object is read from the raw text
s = sys.stdin.read()
m = re.search(r"\"auditRecorded\"\s*:\s*\{([^{}]*)\}", s)
if not m:
    print("ABSENT")
else:
    body = m.group(1)
    ok = re.search(r"\"ok\"\s*:\s*(true|false)", body)
    ref = re.search(r"\"refused\"\s*:\s*(\"[^\"]*\"|null|[^,}]*)", body)
    if ok and ok.group(1) == "true":
        print("OK")
    else:
        print("NOT-OK ok=%s refused=%s" % (ok.group(1) if ok else "none", ref.group(1) if ref else "none"))
' 2>/dev/null)"
if [ -n "$S2K_HID" ] && [ "$S2K_RECORDED" = "1" ] && [ "$S2K_ROWS" = "$S2K_ROWS_WANT" ] && [ "$S2K_AUDITPHASE" = "DONE" ] && [ "$S2K_AREC" = "OK" ]; then
    pass "stage2-d17-auditor-hire-end-writes-the-row the end of the real spec-auditor hire $S2K_HID (a stand-in script brain answering VERDICT: SIGN-OFF, nobody calling anything else) wrote one audit row, $S2K_ROWS, its report read the verdict SIGN-OFF, the report says auditRecorded.ok true, and the AUDIT phase reads $S2K_AUDITPHASE"
else
    fail "stage2-d17-auditor-hire-end-writes-the-row wanted the hire finished with the verdict SIGN-OFF in its report, the rows $S2K_ROWS_WANT, auditRecorded.ok true and the AUDIT phase DONE; got auditRecorded '$S2K_AREC' finished-with-verdict '$S2K_RECORDED' rows '$(printf '%s' "$S2K_ROWS" | head -c 600)' audit-phase '$S2K_AUDITPHASE' hire: $(printf '%s' "$S2K_HIRED" | head -c 600) waited: $(printf '%s' "$S2K_WAITED" | head -c 1200) sprint_add: $(printf '%s' "$S2K_ADD" | head -c 300) answers: $(head -c 1500 "$WS/s2-k.json")"
fi
s3_end
# --- end of stage2-d17-auditor-hire-end-writes-the-row ---

# NEEDS: creates sprint 28e2e-l4 with stage 1 (marked by the host, no plans), starts a run by the host command run on an ACP chat in Single (the default mode); needs the resident with -Djawata.plans.folder=$WS/plans (this block starts it itself and leaves it running); port from JAWATA_GATE_PORT (harness: 7940)
stop_resident
mkdir -p "$WS/plans"
start_resident "-Djawata.plans.folder=$WS/plans"

echo "SPRINT_ADD: $(call project '{"action":"sprint_add","name":"28e2e-l4"}')"
echo "STAGE_ADD: $(call project '{"action":"stage_add","sprint":"28e2e-l4","id":"1","title":"e2e stage one","origin":"from the plan","releaseAdvice":"no","releaseReason":"e2e harness"}')"

# stage1-single-prompt-pauses: in Single a prompt sent during a run pauses the run; the snapshot's run block shows paused true
S_OUT="$(python3 -I - "$JAR" "$PORT" "$TOKEN" <<'PY'
import json, subprocess, sys
jar, port, token = sys.argv[1:4]
p = subprocess.Popen(["java", "-jar", jar, "--acp", "--url", "http://127.0.0.1:%s" % port, "--key", token],
                     stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.DEVNULL, text=True, bufsize=1)
def send(o):
    p.stdin.write(json.dumps(o) + "\n"); p.stdin.flush()
def until(i):
    for line in p.stdout:
        m = json.loads(line)
        if m.get("id") == i:
            return m
send({"jsonrpc": "2.0", "id": 0, "method": "initialize", "params": {"protocolVersion": 1, "clientCapabilities": {}}}); until(0)
send({"jsonrpc": "2.0", "id": 1, "method": "session/new", "params": {"cwd": "/tmp", "mcpServers": []}})
chat = until(1)["result"]["sessionId"]
send({"jsonrpc": "2.0", "id": 2, "method": "_jawata/project/command",
      "params": {"name": "mark", "arguments": {"sprint": "28e2e-l4", "stage": "1"}}}); mark = until(2)
send({"jsonrpc": "2.0", "id": 3, "method": "_jawata/project/command", "params": {"name": "run", "sessionId": chat}}); run = until(3)
send({"jsonrpc": "2.0", "id": 4, "method": "session/prompt",
      "params": {"sessionId": chat, "prompt": [{"type": "text", "text": "a message during the run"}]}}); prompt = until(4)
send({"jsonrpc": "2.0", "id": 5, "method": "_jawata/project/snapshot", "params": {}}); snap = until(5)
p.stdin.close()
print("MARK-ANSWER:" + json.dumps(mark))
print("RUN-ANSWER:" + json.dumps(run))
print("PROMPT-ANSWER:" + json.dumps(prompt))
print("SNAP:" + json.dumps(snap, separators=(",", ":")))
print("PAUSED:" + str(snap.get("result", {}).get("run", {}).get("paused")))
PY
)"
answered stage1-single-prompt-pauses "$S_OUT" && true
case "$S_OUT" in
    *"PAUSED:True"*) pass "stage1-single-prompt-pauses in Single a prompt sent during a run pauses the run (snapshot run block paused)" ;;
    *) fail "stage1-single-prompt-pauses the run is not paused after a prompt in Single: $(printf '%s' "$S_OUT" | head -c 4000)" ;;
esac

stop_resident
start_resident "-Djawata.plans.folder=$WS/plans"

# NEEDS: sprint 28e2e-l7 with stage 1 marked by a host mark; $WS/plans7 is a git repo whose origin is the bare $WS/remote7.git (branch main, one start commit pushed); the block restarts the resident with -Djawata.plans.folder=$WS/plans7 and leaves it running
# --- stage1-record-committed-and-pushed (T4b, line 7) ----------------------------------------------------------------
stop_resident
L7_PLANS="$WS/plans7"
L7_BARE="$WS/remote7.git"
rm -rf "$L7_PLANS" "$L7_BARE"
mkdir -p "$L7_PLANS"
git -c init.defaultBranch=main init --bare -q "$L7_BARE"
git -C "$L7_PLANS" -c init.defaultBranch=main init -q
git -C "$L7_PLANS" config user.name "Test Person"
git -C "$L7_PLANS" config user.email "person@example.com"
echo "plans" > "$L7_PLANS/README.md"
git -C "$L7_PLANS" add -- README.md
git -C "$L7_PLANS" commit -q -m start
git -C "$L7_PLANS" remote add origin "$L7_BARE"
git -C "$L7_PLANS" push -q -u origin HEAD:main
start_resident "-Djawata.plans.folder=$L7_PLANS"

L7_SPRINT="$(call project '{"action":"sprint_add","name":"28e2e-l7"}')"
L7_STAGE="$(call project '{"action":"stage_add","sprint":"28e2e-l7","id":"1","title":"line 7 stage one","origin":"from the plan","releaseAdvice":"no","releaseReason":"line 7 harness"}')"
answered stage1-record-committed-and-pushed "$L7_STAGE" && true

# The host mark, as an ACP request (the same driver shape as the checks above).
L7_MARK="$(python3 -I - "$JAR" "$PORT" "$TOKEN" <<'PY'
import json, subprocess, sys
jar, port, token = sys.argv[1:4]
p = subprocess.Popen(["java", "-jar", jar, "--acp", "--url", "http://127.0.0.1:%s" % port, "--key", token],
                     stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.DEVNULL, text=True, bufsize=1)
def send(o):
    p.stdin.write(json.dumps(o) + "\n"); p.stdin.flush()
def until(i):
    for line in p.stdout:
        m = json.loads(line)
        if m.get("id") == i:
            return m
send({"jsonrpc": "2.0", "id": 0, "method": "initialize", "params": {"protocolVersion": 1, "clientCapabilities": {}}}); until(0)
send({"jsonrpc": "2.0", "id": 1, "method": "_jawata/project/command",
      "params": {"name": "mark", "arguments": {"sprint": "28e2e-l7", "stage": "1"}}})
print("MARK-ANSWER:" + json.dumps(until(1)))
p.stdin.close()
PY
)"
answered stage1-record-committed-and-pushed "$L7_MARK" && true

# The bare remote's main: the record file of the commit it holds, parsed, and the stage's mark read from it.
L7_REMOTE="$(git -C "$L7_BARE" show main:project-control.json 2>&1)"
L7_COMMITS="$(git -C "$L7_BARE" rev-list --count main 2>&1)"
answered stage1-record-committed-and-pushed "$L7_REMOTE" && true
L7_VERDICT="$(printf '%s' "$L7_REMOTE" | python3 -I -c '
import json, sys
def marked_in(o):
    if isinstance(o, dict):
        if o.get("mark") is True or o.get("marked") is True:
            return True
        return any(marked_in(v) for v in o.values())
    if isinstance(o, list):
        return any(marked_in(v) for v in o)
    return False
def stage_marked(o, sid):
    if isinstance(o, dict):
        if str(o.get("id", "")) == sid and marked_in(o):
            return True
        return any(stage_marked(v, sid) for v in o.values())
    if isinstance(o, list):
        return any(stage_marked(v, sid) for v in o)
    return False
try:
    doc = json.load(sys.stdin)
    print("STAGE1-MARKED-ON-REMOTE:" + str(stage_marked(doc, "1")))
except Exception as e:
    print("STAGE1-MARKED-ON-REMOTE:unparsed " + str(e))
' 2>&1)"
echo "REMOTE commits: $L7_COMMITS  verdict: $L7_VERDICT"
case "$L7_VERDICT" in
    *"STAGE1-MARKED-ON-REMOTE:True"*)
        pass "stage1-record-committed-and-pushed after a host mark the bare remote holds a commit whose record file shows stage 1 marked" ;;
    *) fail "stage1-record-committed-and-pushed the bare remote does not show stage 1 marked: verdict=$L7_VERDICT commits=$L7_COMMITS mark=$(printf '%s' "$L7_MARK" | head -c 600) remote=$(printf '%s' "$L7_REMOTE" | head -c 1500)" ;;
esac

stop_resident
start_resident "-Djawata.plans.folder=$L7_PLANS"

# NEEDS: sprint 28e2e-l5 with stage 1 (releaseAdvice yes); a throwaway repository, bare remote and hire files under $WS/l5, $WS/rm-brain.sh, $WS/release-manager.md; restarts the resident once with a seats-brains copy ($WS/seats-brains-rm: release-manager=script/script) and -Djawata.plans.folder=$WS/plans, which stays running
# --- shared driver (hired release manager). Needs the harness helpers call, start_resident, stop_resident and the variables WS JAR PORT TOKEN. ---

# l_make_repo <dir> <gate-exit-code>: <dir>/remote.git (bare) and <dir>/repo (a clone tracking origin/main, one commit ahead of the remote,
# whose build/release-gate.sh exits with the code given). The commits are made with git plumbing, never `git commit`.
l_make_repo() {
    local d="$1" rc="$2" tree sha
    rm -rf "$d"; mkdir -p "$d"
    git init -q -b main "$d/seed"
    echo seed > "$d/seed/README"
    git -C "$d/seed" add README
    tree="$(git -C "$d/seed" write-tree)"
    sha="$(git -C "$d/seed" -c user.name=e2e -c user.email=e2e@example.invalid commit-tree "$tree" -m e2e-seed)"
    git -C "$d/seed" update-ref refs/heads/main "$sha"
    git clone -q --bare "$d/seed" "$d/remote.git"
    git clone -q "$d/remote.git" "$d/repo"
    git -C "$d/repo" config user.name e2e
    git -C "$d/repo" config user.email e2e@example.invalid
    mkdir -p "$d/repo/build"
    printf '#!/bin/bash\nexit %s\n' "$rc" > "$d/repo/build/release-gate.sh"
    git -C "$d/repo" add build/release-gate.sh
    tree="$(git -C "$d/repo" write-tree)"
    sha="$(git -C "$d/repo" commit-tree "$tree" -p HEAD -m e2e-release-commit)"
    git -C "$d/repo" update-ref refs/heads/main "$sha"
}

# l_host_release_order <sprint> <stage>: his release word typed on the HOST's channel over ACP (R1.1 E11b retired the command release_order: the
# order is opened only by his typed word, AcpServer#prompt -> openTheReleaseOrder); prints the prompt's answer as ORDER-ANSWER:<json>. The
# sprint and stage are not sent: the typed word binds to the stage the record names (releaseWordBindsTo).
l_host_release_order() {
    python3 -I - "$JAR" "$PORT" "$TOKEN" "$1" "$2" <<'PY'
import json, subprocess, sys
jar, port, token, sprint, stage = sys.argv[1:6]
p = subprocess.Popen(["java", "-jar", jar, "--acp", "--url", "http://127.0.0.1:%s" % port, "--key", token],
                     stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.DEVNULL, text=True, bufsize=1)
def send(o):
    p.stdin.write(json.dumps(o) + "\n"); p.stdin.flush()
def until(i):
    for line in p.stdout:
        m = json.loads(line)
        if m.get("id") == i:
            return m
send({"jsonrpc": "2.0", "id": 0, "method": "initialize", "params": {"protocolVersion": 1, "clientCapabilities": {}}}); until(0)
send({"jsonrpc": "2.0", "id": 1, "method": "session/new", "params": {"cwd": "/tmp", "mcpServers": []}})
sid = until(1)["result"]["sessionId"]
send({"jsonrpc": "2.0", "id": 2, "method": "session/prompt",
      "params": {"sessionId": sid, "prompt": [{"type": "text", "text": "release"}]}})
print("ORDER-ANSWER:" + json.dumps(until(2)))
p.stdin.close()
PY
}

# l_hire_release_manager <repo-folder> <tag> <log-file>: main hires the release-manager seat on the stand-in brain (brain: script). The brain is
# a shell script that makes the publish calls through the engine's own front door AS THE HIRE: its session id is its plan id, JAWATA_HIRE_PLAN,
# which the engine puts into the environment of the process it starts. It runs publish action=gate, waits for the gate's job with shell_wait,
# then runs publish action=release; every answer goes to <log-file>. Waits for the hire's end with hire_wait; prints HIRE-ID and the wait answer.
l_hire_release_manager() {
    local repo="$1" tag="$2" log="$3" hired hid waited=""
    cat > "$WS/rm-brain.sh" <<BRAIN
#!/bin/bash
plan="\$JAWATA_HIRE_PLAN"
echo "hire-plan=\$plan" >> "$log"
say() {   # say <tool> <json-args>: one tools/call under the hire's own session id
    curl -s --max-time 120 -X POST "http://127.0.0.1:$PORT/mcp" -H "Authorization: Bearer $TOKEN" -H "Mcp-Session-Id: \$plan" \\
        -H 'Content-Type: application/json' \\
        -d "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\",\"params\":{\"name\":\"\$1\",\"arguments\":\$2}}" | sed 's/\\\\"/"/g'
}
G="\$(say publish '{"action":"gate","folder":"$repo"}')"
echo "publish-gate-answer: \$G" >> "$log"
JOB="\$(printf '%s' "\$G" | sed -n 's/.*"jobId":"\([^"]*\)".*/\1/p')"
if [ -n "\$JOB" ]; then
    W="\$(say shell_wait "{\"jobId\":\"\$JOB\",\"waitSeconds\":60}")"
    echo "shell-wait-answer: \$W" >> "$log"
    sleep 1
fi
R="\$(say publish '{"action":"release","folder":"$repo","tag":"$tag","notes":"e2e","publish":false}')"
echo "publish-release-answer: \$R" >> "$log"
echo "the release manager ran publish gate and release"
BRAIN
    chmod +x "$WS/rm-brain.sh"
    printf -- '---\nname: release-manager\nparent: main\nrole: worker\nbrain: script\nscript: %s/rm-brain.sh\naccepts_uncontained_writes: true\ntools: [publish, shell_wait]\nttl_secs: 300\n---\n\nYou are the release manager seat.\n' "$WS" > "$WS/release-manager.md"
    hired="$(call hire "{\"hirer\":\"main\",\"seat\":\"release-manager\",\"seatFile\":\"$WS/release-manager.md\",\"task\":\"publishing the release\",\"brief\":\"INSTRUCTION 1\\nTOOL: publish\\nARGUMENTS: {\\\"action\\\":\\\"gate\\\",\\\"folder\\\":\\\"$repo\\\"}\\n\",\"workingDirectory\":\"$repo\",\"steps\":[{\"tool\":\"files\",\"arguments\":{\"action\":\"search\",\"folder\":\"$repo\",\"pattern\":\"seed\",\"glob\":\"README\"}}]}")"
    hid="$(printf '%s' "$hired" | sed -n 's/.*"hireId":"\([^"]*\)".*/\1/p')"
    if [ -z "$hid" ]; then
        printf 'HIRE-REFUSED: %s\n' "$hired"
        return 1
    fi
    for _ in 1 2 3 4 5 6; do
        waited="$(call hire_wait "{\"hireId\":\"$hid\",\"waitSeconds\":50}")"
        case "$waited" in *'"state":"finished"'*) break ;; esac
    done
    printf 'HIRE-ID:%s HIRE-WAIT: %s\n' "$hid" "$waited"
}

# l_start_with_release_manager: stops the resident and starts one with the plans folder and a COPY of the seats-brains file that stores
# release-manager=script/script (any earlier release-manager entry replaced); SEATS_BRAINS_FILE is put back afterwards for later checks.
l_start_with_release_manager() {
    local old="$SEATS_BRAINS_FILE"
    stop_resident
    mkdir -p "$WS/plans"
    sed 's/;release-manager=[^;]*//' "$old" > "$WS/seats-brains-rm"
    printf ';%s' 'release-manager=script/script' >> "$WS/seats-brains-rm"
    export SEATS_BRAINS_FILE="$WS/seats-brains-rm"
    start_resident "-Djawata.plans.folder=$WS/plans"
    export SEATS_BRAINS_FILE="$old"
}

# --- end of shared driver (hired release manager) ---

# --- stage1-host-release-order-lets-the-release-manager-publish (T4b, line 5) ---
l_start_with_release_manager
l_make_repo "$WS/l5" 0
L5_LOG="$WS/l5/hire-calls.log"
L5_SPRINT="$(call project '{"action":"sprint_add","name":"28e2e-l5"}')"
L5_STAGE="$(call project '{"action":"stage_add","sprint":"28e2e-l5","id":"1","title":"e2e l5 stage one","origin":"from the plan","releaseAdvice":"yes","releaseReason":"e2e harness"}')"
answered stage1-host-release-order-lets-the-release-manager-publish "$L5_STAGE" && true
# the host orders the release of stage 1 over ACP, then the hired release manager publishes through the engine
L5_ORDER="$(l_host_release_order 28e2e-l5 1)"
answered stage1-host-release-order-lets-the-release-manager-publish "$L5_ORDER" && true
L5_REMOTE_BEFORE="$(git -C "$WS/l5/remote.git" log --format=%H main 2>/dev/null)"
L5_HIRE="$(l_hire_release_manager "$WS/l5/repo" v9.9.9 "$L5_LOG")"
L5_HEAD="$(git -C "$WS/l5/repo" rev-parse HEAD)"
L5_REMOTE_AFTER="$(git -C "$WS/l5/remote.git" log --format=%H main 2>/dev/null)"
case "$L5_ORDER" in *'"stopReason"'*) case "$L5_HIRE" in *HIRE-ID:*) L5_ORDER_OK=1 ;; *) L5_ORDER_OK=0 ;; esac ;; *) L5_ORDER_OK=0 ;; esac   # the typed word was answered and the hire, allowed only while an order is open, started
case "$L5_REMOTE_AFTER" in *"$L5_HEAD"*) L5_PUBLISHED=1 ;; *) L5_PUBLISHED=0 ;; esac
case "$L5_REMOTE_BEFORE" in *"$L5_HEAD"*) L5_ALREADY=1 ;; *) L5_ALREADY=0 ;; esac
if grep -q 'publish-release-answer:.*"pushed":"' "$L5_LOG" 2>/dev/null; then L5_RAN=1; else L5_RAN=0; fi
if [ "$L5_ORDER_OK" = "1" ] && [ "$L5_PUBLISHED" = "1" ] && [ "$L5_ALREADY" = "0" ] && [ "$L5_RAN" = "1" ]; then
    pass "stage1-host-release-order-lets-the-release-manager-publish a host release order let the hired release manager publish: the bare remote holds the commit $L5_HEAD"
else
    fail "stage1-host-release-order-lets-the-release-manager-publish order-ok=$L5_ORDER_OK remote-has-head=$L5_PUBLISHED remote-had-it-before=$L5_ALREADY hire-ran-release=$L5_RAN order: $(printf '%s' "$L5_ORDER" | head -c 600) hire: $(printf '%s' "$L5_HIRE" | head -c 1500) calls: $(cut -c1-500 "$L5_LOG" 2>/dev/null | head -c 2000)"
fi

# --- end of stage1-host-release-order-lets-the-release-manager-publish ---

# NEEDS: sprint 28e2e-l6 with stage 1 (releaseAdvice yes); a throwaway repository with a red build/release-gate.sh, bare remote and hire files under $WS/l6, $WS/rm-brain.sh, $WS/release-manager.md; restarts the resident once with a seats-brains copy ($WS/seats-brains-rm: release-manager=script/script) and -Djawata.plans.folder=$WS/plans, which stays running
# --- stage1-red-gate-pushes-nothing (T4b, line 6). Uses the shared driver defined by the line-5 block above (not redefined here). ---
l_start_with_release_manager
l_make_repo "$WS/l6" 1
L6_LOG="$WS/l6/hire-calls.log"
L6_SPRINT="$(call project '{"action":"sprint_add","name":"28e2e-l6"}')"
L6_STAGE="$(call project '{"action":"stage_add","sprint":"28e2e-l6","id":"1","title":"e2e l6 stage one","origin":"from the plan","releaseAdvice":"yes","releaseReason":"e2e harness"}')"
answered stage1-red-gate-pushes-nothing "$L6_STAGE" && true
# the host orders the release of stage 1 over ACP; the hired release manager runs the gate (build/release-gate.sh exits 1), then asks for the release
L6_ORDER="$(l_host_release_order 28e2e-l6 1)"
answered stage1-red-gate-pushes-nothing "$L6_ORDER" && true
L6_REFS_BEFORE="$(git -C "$WS/l6/remote.git" for-each-ref)"
L6_HIRE="$(l_hire_release_manager "$WS/l6/repo" v9.9.9 "$L6_LOG")"
L6_REFS_AFTER="$(git -C "$WS/l6/remote.git" for-each-ref)"
case "$L6_ORDER" in *'"stopReason"'*) case "$L6_HIRE" in *HIRE-ID:*) L6_ORDER_OK=1 ;; *) L6_ORDER_OK=0 ;; esac ;; *) L6_ORDER_OK=0 ;; esac   # the typed word was answered and the hire, allowed only while an order is open, started
if grep -q 'publish-gate-answer:.*"jobId":"' "$L6_LOG" 2>/dev/null; then L6_GATE_STARTED=1; else L6_GATE_STARTED=0; fi
if grep -q 'shell-wait-answer:.*"exitCode":1' "$L6_LOG" 2>/dev/null; then L6_GATE_RED=1; else L6_GATE_RED=0; fi
# His ruling of 2026-12-15 (ledger row 28hb-274; until then this line asserted that the red gate ENDED the order, 28i R1.1 D1 measure (f)): a red
# release gate pushes nothing and LEAVES THE ORDER OPEN. The release after it is refused because no gate is green on the commit (NO_GATE_RUN),
# not because the order is gone. After the fix the release manager is hired again UNDER THE SAME ORDER, with no new word of his (the hire is
# allowed only while an order is open), and a green gate ends in the published release.
if grep 'publish-release-answer:' "$L6_LOG" 2>/dev/null | grep -q 'NO_GATE_RUN'; then L6_REFUSED_NO_GATE=1; else L6_REFUSED_NO_GATE=0; fi
if grep 'publish-release-answer:' "$L6_LOG" 2>/dev/null | grep -q 'ENDED'; then L6_ORDER_ENDED=1; else L6_ORDER_ENDED=0; fi
if [ -n "$L6_REFS_BEFORE" ] && [ "$L6_REFS_BEFORE" = "$L6_REFS_AFTER" ]; then L6_SAME=1; else L6_SAME=0; fi
# the fix: from a new commit on, the repository's gate is green; no release word is given again
printf '#!/bin/bash\nexit 0\n' > "$WS/l6/repo/build/release-gate.sh"
git -C "$WS/l6/repo" add build/release-gate.sh
L6_FIX_TREE="$(git -C "$WS/l6/repo" write-tree)"
L6_FIX="$(git -C "$WS/l6/repo" commit-tree "$L6_FIX_TREE" -p HEAD -m e2e-fix-of-the-red-gate)"
git -C "$WS/l6/repo" update-ref refs/heads/main "$L6_FIX"
L6_LOG_AFTER="$WS/l6/hire-calls-after-the-fix.log"
L6_HIRE_AFTER="$(l_hire_release_manager "$WS/l6/repo" v9.9.9 "$L6_LOG_AFTER")"
L6_REMOTE_AFTER_FIX="$(git -C "$WS/l6/remote.git" log --format=%H main 2>/dev/null)"
case "$L6_HIRE_AFTER" in *HIRE-ID:*) L6_HIRED_AGAIN=1 ;; *) L6_HIRED_AGAIN=0 ;; esac
if grep -q 'publish-release-answer:.*"pushed":"' "$L6_LOG_AFTER" 2>/dev/null; then L6_RELEASED=1; else L6_RELEASED=0; fi
case "$L6_REMOTE_AFTER_FIX" in *"$L6_FIX"*) L6_PUBLISHED=1 ;; *) L6_PUBLISHED=0 ;; esac
if [ "$L6_ORDER_OK" = "1" ] && [ "$L6_GATE_STARTED" = "1" ] && [ "$L6_GATE_RED" = "1" ] && [ "$L6_REFUSED_NO_GATE" = "1" ] && [ "$L6_ORDER_ENDED" = "0" ] \
        && [ "$L6_SAME" = "1" ] && [ "$L6_HIRED_AGAIN" = "1" ] && [ "$L6_RELEASED" = "1" ] && [ "$L6_PUBLISHED" = "1" ]; then
    pass "stage1-red-gate-pushes-nothing a red release gate pushed nothing and left the order open (the release after it was refused NO_GATE_RUN, the bare remote's ref list unchanged), and after the fix the release manager, hired again under the same order, published the commit $L6_FIX"
else
    fail "stage1-red-gate-pushes-nothing order-ok=$L6_ORDER_OK gate-started=$L6_GATE_STARTED gate-red=$L6_GATE_RED release-refused-NO_GATE_RUN=$L6_REFUSED_NO_GATE order-ended=$L6_ORDER_ENDED refs-same=$L6_SAME hired-again-under-the-same-order=$L6_HIRED_AGAIN released-after-the-fix=$L6_RELEASED remote-has-the-fix=$L6_PUBLISHED refs-before: $L6_REFS_BEFORE refs-after: $L6_REFS_AFTER hire: $(printf '%s' "$L6_HIRE" | head -c 1200) calls: $(cut -c1-500 "$L6_LOG" 2>/dev/null | head -c 2000) hire after the fix: $(printf '%s' "$L6_HIRE_AFTER" | head -c 1200) calls after the fix: $(cut -c1-500 "$L6_LOG_AFTER" 2>/dev/null | head -c 2000)"
fi

# --- end of stage1-red-gate-pushes-nothing ---

stop_resident
start_resident
# --- tool-count: no tool silently appeared or vanished -----------------------
# The release-note sentence "the tool count is still N" gets its live check
# (Sprint 28 outcome audit, F7 — the sentence had no check behind it).
#
# The number moves when a tool is added ON PURPOSE, and then this line is part
# of that change. It was not: 28b's `field` tool made it 46 and the assertion
# stayed at 45, so the gate failed on its own sprint's work and the failure
# said only "46" — a number, with nothing to tell you which tool it was (28b
# closing audit, F1). The failure now NAMES every registered tool, so the next
# addition is a one-line edit here rather than an investigation.
# Sprint 28d-rescue stage 1: 46 -> 42, ON PURPOSE and this line is part of that
# change, exactly as the note above prescribes. Four tools were folded into front
# doors that already did their job — move_method, convert_anonymous_to_lambda,
# replace_duplicates, optimize_imports_workspace — and two were renamed rather than
# removed, so the count falls by four and not by six.
# Sprint 28g D10: 42 -> 43, ON PURPOSE and this line is part of that change, exactly as the
# note above prescribes. `delete_anonymous_implementation` ships as a STANDALONE tool because
# the signed spec says "one new tool"; the architect report records the tension with 28d-rescue's
# 46 -> 42 consolidation and the alternative (`inline kind=anonymous_implementation`, which would
# return the count to 42), and the spec's wording stands until ruled otherwise.
# C9a-1: NOT A LITERAL ANY MORE. The line that stood here said 44 and had to be edited by hand in
# every change that added or removed a tool; its sibling in the C5 probe went stale for exactly
# that reason. The number is the size of the README's delimited inventory, the one committed list
# of the tools, which the readme-lists-every-tool check below holds to the live product in BOTH
# directions. So health_check's count is still met by a number that does not come from the map it
# reads, and a tool that vanishes or appears fails here or there in the same change as the README.
REPO_ROOT="$(cd "$(dirname "$0")/.." && pwd)"
EXPECTED_TOOLS="$(sed -n '/<!-- TOOLS:BEGIN/,/<!-- TOOLS:END/p' "$REPO_ROOT/README.md" \
    | grep -oE '`[a-z_]+`' | tr -d '`' | sort -u | grep -c .)"
TOOLS="$(printf '%s' "$H" | grep -oE '"toolCount"[[:space:]]*:[[:space:]]*[0-9]+' | grep -oE '[0-9]+')"
if [ "${TOOLS:-missing}" = "$EXPECTED_TOOLS" ]; then
    pass "tool-count-still-$EXPECTED_TOOLS health_check reports exactly $EXPECTED_TOOLS tools"
else
    fail "tool-count-still-$EXPECTED_TOOLS expected $EXPECTED_TOOLS tools, health_check reports:
          ${TOOLS:-no toolCount field at all}. Registered right now: $(tool_names)
          If a tool was added or removed on purpose, update the TOOLS:BEGIN/END block in
          README.md (which this count is read from) in that same change."
fi

# --- readme-lists-every-tool: the front page against the RUNNING product ------
# Stage 6a (M9). The count above catches a tool appearing or vanishing; it says
# nothing about the README, which is where a person looks first and which had
# drifted twice over — line 29 claimed 43 tools and the tools section claimed a
# loaded surface of 41, against a live 42.
#
# Prose could not be checked: the tools section groups names in sentences, mixed
# with kind names, parameters and examples in the same backticks. So the README
# now carries a DELIMITED inventory, and this compares it to tools/list in BOTH
# directions — a tool with no row, and a row naming a tool that no longer ships,
# each fail here.
#
# Against the running product on purpose: JawataApplication.registerTools() is private
# and its only caller is the application's own start(), so the artifact is the honest
# source for "which tools ship" until a unit-testable producer exists (C9a-1, step 2 of
# the architect's design in ARCHITECT-REPORT-C9a1-design.md).
# Set here because the script's other two REPO_ROOT assignments are both further
# down, so at this point the name is unset — and under `set -u` that is an error,
# while without it the sed would read /README.md and this check would compare the
# live list against nothing.
REPO_ROOT="$(cd "$(dirname "$0")/.." && pwd)"
README_TOOLS="$(sed -n '/<!-- TOOLS:BEGIN/,/<!-- TOOLS:END/p' "$REPO_ROOT/README.md" \
    | grep -oE '`[a-z_]+`' | tr -d '`' | sort -u | tr '\n' ' ')"
LIVE_TOOLS="$(tool_names)"
if [ -z "$README_TOOLS" ]; then
    fail "readme-lists-every-tool the README's TOOLS:BEGIN/END block is missing or empty,
          so this check would compare the live list against nothing and pass."
elif [ "$README_TOOLS" = "$LIVE_TOOLS" ]; then
    pass "readme-lists-every-tool the README names exactly the tools the product publishes"
else
    fail "readme-lists-every-tool the README and the running product disagree.
          only in the README: $(comm -23 <(printf '%s\n' $README_TOOLS) <(printf '%s\n' $LIVE_TOOLS) | tr '\n' ' ')
          only in the product: $(comm -13 <(printf '%s\n' $README_TOOLS) <(printf '%s\n' $LIVE_TOOLS) | tr '\n' ' ')
          Update the TOOLS:BEGIN/END block in README.md in the same change that
          added or removed the tool."
fi

# --- readme-prose-tool-count: the NUMBERS in the README's prose against the running product ---
# S16-23. The table above is held to the product by set comparison; the two counts written in
# prose beside it were held to nothing, and one stood wrong ("44 tools total" while 43 shipped)
# until a 44th tool made it true by accident. Counted from the live list, not EXPECTED_TOOLS, so
# a prose count cannot pass by agreeing with a constant that is itself stale.
LIVE_COUNT="$(printf '%s\n' $LIVE_TOOLS | grep -c .)"
if RTC="$("$REPO_ROOT/build/readme-tool-count.sh" "$REPO_ROOT/README.md" "$LIVE_COUNT" 2>&1)"; then
    pass "readme-prose-tool-count $RTC"
else
    fail "readme-prose-tool-count $RTC
          Update every count in README.md's prose in the same change that added or removed the tool."
fi

# --- server-json-states-no-tool-count (C9a-1) ---------------------------------------------------
# The registry manifest said "63 semantic Java analysis tools" while the product shipped 44. A count
# in prose that no code reads cannot be held to the product from here, so the manifest states none;
# this keeps it so. A digit directly before a phrase ending in "tools" is a count waiting to go stale.
SJ_COUNTS="$(grep -oE '[0-9]+ [A-Za-z ]*tools' "$REPO_ROOT/server.json" || true)"
if [ -z "$SJ_COUNTS" ]; then
    pass "server-json-states-no-tool-count the registry manifest keeps no hand-kept count of the tools"
else
    fail "server-json-states-no-tool-count server.json states a tool count, which goes stale: $SJ_COUNTS
          Describe the tools without a number; the live count is health_check's toolCount."
fi

# --- recall-by-meaning: recall by MEANING, the release's central claim ---------------------
call experience '{"kind":"record","type":"lesson",
  "summary":"the roof leaked because nobody swept the gutters in autumn",
  "situation":"when a season of leaf fall has passed without maintenance",
  "verdict":"failed_avoid",
  "operation":"end-to-end-test","language":"process"}' >/dev/null
R="$(call experience '{"kind":"recall","lane":"experience,patterns,domain,code,rules",
  "symptom":"water came through the ceiling after the drains clogged with leaves",
  "format":"text"}')"
case "$R" in
    *gutters*) pass "recall-by-meaning a paraphrase sharing no words with the entry found it" ;;
    *) fail "recall-by-meaning RECALL BY MEANING IS NOT RUNNING IN THE PRODUCT" ;;
esac

# --- entry-form: the store refuses what is not knowledge, and says how to fix it ------
# Sprint 28c S3/S4. The gate lives at the record verb in the SHIPPED dist, not in a
# test harness: an outcome-less lesson is refused, the refusal teaches, nothing is
# stored, and the well-formed twin of the same knowledge comes back on recall. The
# pair is the point — a refusal alone could mean the verb is broken.
BAD="$(call experience '{"kind":"record","type":"lesson",
  "summary":"the pump seized after the filter was left unchanged for a year",
  "operation":"end-to-end-test","language":"process"}')"
case "$BAD" in
    *REPHRASE:*)
        pass "entry-form an outcome-less lesson is refused with a rephrase" ;;
    *)
        fail "entry-form the form gate is NOT running in the product; got: $(printf '%s' "$BAD" | head -c 200)" ;;
esac

call experience '{"kind":"record","type":"lesson",
  "summary":"the pump seized after the filter was left unchanged for a year",
  "situation":"when a service interval has been skipped on a sealed pump",
  "verdict":"failed_avoid",
  "operation":"end-to-end-test","language":"process"}' >/dev/null
FR="$(call experience '{"kind":"recall","lane":"experience,patterns,domain,code,rules","symptom":"the pump seized","format":"text"}')"
case "$FR" in
    *"pump seized"*)
        pass "entry-form the well-formed twin is recalled back through the front door" ;;
    *)
        fail "entry-form a well-formed record did not come back on recall: $(printf '%s' "$FR" | head -c 200)" ;;
esac

# A domain fact owes NO outcome — the form binds where it means something, and this
# is the half a one-sided test cannot see (Harald, 2026-08-21: "you cannot just form
# everything upfront into lessons").
FACT="$(call experience '{"kind":"record","type":"domain_fact",
  "summary":"the resident writes its store as one file under the data directory",
  "operation":"end-to-end-test","language":"process"}')"
case "$FACT" in
    *REPHRASE:*)
        fail "entry-form a domain fact was held to the experience form: $(printf '%s' "$FACT" | head -c 200)" ;;
    *'"id"'*)
        pass "entry-form a domain fact is admitted without a verdict" ;;
    *)
        fail "entry-form a domain fact was rejected for some other reason: $(printf '%s' "$FACT" | head -c 200)" ;;
esac

# --- form-line: a recalled form-1 entry states its condition and its outcome ---------
# Sprint 28c S5. The line the deployed hooks pass through is the one asserted here:
# without the situation a reader can only judge an entry by resemblance, and
# without the outcome a practice that worked reads like one that cost a day.
call experience '{"kind":"record","type":"lesson",
  "summary":"the kiln cooled too fast and the glaze crazed across the shoulder",
  "situation":"when a load is drawn below 600C in under an hour",
  "verdict":"failed_avoid",
  "operation":"end-to-end-test","language":"process"}' >/dev/null
FL="$(call experience '{"kind":"recall","lane":"experience,patterns,domain,code,rules","symptom":"the glaze crazed","format":"text"}')"
case "$FL" in
    *"when a load is drawn below 600C in under an hour"*)
        pass "form-line the recalled line carries the condition it applies under" ;;
    *)
        fail "form-line no situation on the rendered line: $(printf '%s' "$FL" | head -c 200)" ;;
esac
case "$FL" in
    *failed_avoid*)
        pass "form-line and the outcome, so a costly practice does not read as a safe one" ;;
    *)
        fail "form-line no verdict on the rendered line: $(printf '%s' "$FL" | head -c 200)" ;;
esac
# One entry is ONE line: a stored newline must not split an entry and hand the
# second half to a reader as though it were an entry of its own.
# mcp#55 — THE PASSING ARM DEMANDS POSITIVE EVIDENCE, because a bare `*)` passed on an
# empty body, a transport error, or any response that simply failed to contain the string:
# an absence read as a success. It was safe only because the two assertions ABOVE already
# demand positive content from the same response — and a probe that is safe because of its
# neighbours stops being safe the moment somebody reorders them. Same cure as
# `ingest-carries-the-form` one screen down, which had the identical arm.
case "$FL" in
    *"when when"*)
        fail "form-line the line's own 'when' doubled the author's" ;;
    *"when a load is drawn below 600C in under an hour"*)
        pass "form-line the condition reads once, not twice" ;;
    *)
        fail "form-line nothing to judge — the recall returned no line carrying the condition,"\
"so 'not doubled' would have been true of an empty response: $(printf '%s' "$FL" | head -c 200)" ;;
esac

# --- write-dedup: recording a near-duplicate proposes a merge ------------------------
D="$(call experience '{"kind":"record","type":"lesson",
  "summary":"the roof leaked because nobody swept the gutters in autumn",
  "situation":"when a season of leaf fall has passed without maintenance",
  "verdict":"failed_avoid",
  "operation":"end-to-end-test","language":"process"}')"
case "$D" in
    *duplicate_of*) pass "write-dedup a re-recorded entry is flagged as a duplicate" ;;
    *) fail "write-dedup write-path dedup did not fire on an identical entry" ;;
esac
no_score "record(dedup-flag)" "$D"

# --- counters: the counters actually move, and say how to read themselves --------
S="$(call experience '{"kind":"stats"}')"
case "$S" in
    *unavailable*)      fail "counters the counter table is missing on this store" ;;
    *'"fired.'*|*question_hook*)
                        pass "counters counters advanced from the calls above" ;;
    *)                  fail "counters no counter moved despite live recalls" ;;
esac
case "$S" in
    *CORRELATION*) pass "counters the counts carry their how-to-read sentence" ;;
    *) fail "counters counts rendered without the correlation label" ;;
esac

# --- 27a: import the committed fixture through the front door ----------------
python3 - "$FIXTURE" > "$WS/import-args.json" << 'PY'
import json, sys
entries = json.load(open(sys.argv[1]))["data"]["entries"]
print(json.dumps({"kind": "import", "entries": entries}))
PY
IMP="$(call_file experience "$WS/import-args.json")"
case "$IMP" in
    *'"imported":48'*) pass "fixture-import the 48 committed entries imported" ;;
    *) fail "fixture-import import did not land 48 entries: $(printf '%s' "$IMP" | head -c 200)" ;;
esac

# --- backfill-pending-after-restore: a restored store is honestly PART-embedded ------------------
S1="$(call experience '{"kind":"stats"}')"
EMB="$(printf '%s' "$S1" | grep -o '"embedding".\{0,220\}')"
if [ -z "$EMB" ]; then
    fail "backfill-pending-after-restore stats carries no embedding block (v3.4.1 shape)"
else
    EMB_N="$(printf '%s' "$EMB" | grep -oE '"embedded":[0-9]+' | head -1 | cut -d: -f2)"
    TOT_N="$(printf '%s' "$EMB" | grep -oE '"total":[0-9]+' | head -1 | cut -d: -f2)"
    if [ -n "$EMB_N" ] && [ -n "$TOT_N" ] && [ "$EMB_N" -lt "$TOT_N" ]; then
        pass "backfill-pending-after-restore stats shows the restored rows honestly unembedded ($EMB_N/$TOT_N)"
    else
        fail "backfill-pending-after-restore expected n<total right after a restore, got ${EMB_N:-?}/${TOT_N:-?}"
    fi
fi

# --- admission-gate: a wrong-kind record is refused with the teaching redirect -----
# The situation and verdict are supplied so this probe can fail for exactly ONE
# reason — the misplaced SYMPTOM. Without them the form gate refuses first, on a
# different field, and the check passes while proving nothing about symptoms.
A="$(call experience '{"kind":"record","type":"lesson",
  "summary":"a lesson about the ordering notes",
  "situation":"when reading ordering notes alongside the code",
  "verdict":"worked",
  "symptoms":["client-app/docs/ordering-notes.md"]}')"
case "$A" in
    *"WHERE IT BELONGS"*) pass "admission-gate a path standing as a symptom is refused with the teaching message" ;;
    *'"stored":true'*) fail "admission-gate THE ADMISSION GATE IS NOT RUNNING (garbage stored)" ;;
    *) fail "admission-gate unexpected admission response: $(printf '%s' "$A" | head -c 200)" ;;
esac

# --- paraphrase-not-duplicate: a genuine paraphrase in different words is NOT flagged ---------
# (the corrected release-note claim, live: high-precision dedup only ever
# proposes, and only for near-identical wording)
P="$(call experience '{"kind":"record","type":"lesson",
  "summary":"crawling glaze at cone six traces back to dust left on the pots",
  "situation":"when pots are handled between bisque and glazing",
  "verdict":"failed_avoid",
  "operation":"end-to-end-test"}')"
case "$P" in
    *duplicate_of*) fail "paraphrase-not-duplicate a genuine paraphrase was flagged — the corrected claim is false" ;;
    *'"stored":true'*) pass "paraphrase-not-duplicate a paraphrase in different words is admitted unflagged" ;;
    *) fail "paraphrase-not-duplicate unexpected record response" ;;
esac

# --- ingest-route-report: the memory-file ingest reports its routing -------------------
printf -- "---\nname: e2e-load-probe\ndescription: a probe note for the load report\ntype: reference\n---\nThe \`WidgetRenderer.paint()\` call fails on scale change.\n\n## Root cause:\n\nThe **native buffer** is sized before the scale factor arrives.\n" > "$WS/mem.md"
L="$(call experience "{\"kind\":\"load\",\"path\":\"$WS/mem.md\"}")"
case "$L" in
    *keywords_suppressed*) pass "ingest-route-report the load report carries the route/skip count" ;;
    *) fail "ingest-route-report NO ROUTE/SKIP REPORT from the ingest (v3.4.1 shape)" ;;
esac

# --- ingest-carries-the-form: a memory file DECLARING the form arrives as form-1 -------
# The probe above deliberately declares `reference`, which owes no situation, so it
# routes AROUND the form gate rather than through it. That leaves the ingest half of
# the gate — the second write surface — unexercised at the front door, which is where
# the C0 audit found the hole. This probe declares a `lesson` WITH its two required
# fields and proves the whole path: gate admits it, the situation is stored, and it
# comes back on a recall of the built product.
printf -- "---\nname: e2e-form-ingest\ndescription: size the native buffer only once the scale factor is known\ntype: lesson\nsituation: when a scale change arrives after the buffer is sized\nverdict: failed_avoid\n---\nSizing it earlier leaves the buffer wrong for the whole frame.\n" > "$WS/form.md"
FI="$(call experience "{\"kind\":\"load\",\"path\":\"$WS/form.md\"}")"
# The catch-all arm below used to be a bare `*)`, which passed on a transport
# error, an empty body, or any response that simply failed to mention refusal —
# an absence read as a success. It now demands positive evidence that the load
# actually ran: the report names the source it ingested.
case "$FI" in
    *form_refused*) fail "ingest-carries-the-form a well-formed lesson was REFUSED by the ingest gate: $(printf '%s' "$FI" | head -c 300)" ;;
    *'"loaded":1'*) pass "ingest-carries-the-form the ingest admits a lesson that declares situation and verdict" ;;
    *) fail "ingest-carries-the-form the load reported neither a refusal nor a loaded file — the ingest did not run: $(printf '%s' "$FI" | head -c 300)" ;;
esac
# Reachability is asserted by the PRINCIPLE's words, not the situation's, and the
# distinction is the whole sprint. Written first the other way round, this probe FAILED:
# querying the situation the file itself declares returned the entry only as an
# "In a similar situation" nominee, never as an answer. That is the defect the rescue
# exists to fix, reproduced at the front door.
#
# It is NOT asserted here, and the reason is worth stating precisely rather than
# gesturing at another gate. build/acceptance/ FREEZES the questions and their expected
# answers — a digest pin, so they cannot be quietly relaxed once a reading is in hand —
# but no committed gate READS them against a running store yet. The "0 of 5" recorded in
# AcceptanceFixtureTest's javadoc is a measurement taken by hand against the abandoned
# build, not a number any gate produces today. The gate that produces it is C1 clause 2,
# and until that exists this defect has a frozen instrument and no automated reading.
# What THIS probe owns is the ingest write surface Stage 0 added, and nothing more.
FR="$(call experience '{"kind":"recall","lane":"experience,patterns,domain,code,rules","symptom":"size the native buffer once the scale factor is known","format":"text"}')"
case "$FR" in
    *"scale factor is known"*) pass "ingest-carries-the-form the ingested lesson round-trips to a recall of the built product" ;;
    *) fail "ingest-carries-the-form the ingested lesson did not come back: $(printf '%s' "$FR" | head -c 300)" ;;
esac

# The other half, and the one that makes the pair discriminating: an ingested lesson
# that declares NO situation must be refused, or the gate is not running on this
# surface at all and the admission above proves nothing.
printf -- "---\nname: e2e-form-ingest-bad\ndescription: an ingested lesson missing its form\ntype: lesson\n---\nThe buffer is sized before the scale factor arrives.\n" > "$WS/formbad.md"
FB="$(call experience "{\"kind\":\"load\",\"path\":\"$WS/formbad.md\"}")"
case "$FB" in
    *REPHRASE*) pass "ingest-carries-the-form an outcome-less lesson is refused AT THE INGEST too" ;;
    *) fail "ingest-carries-the-form THE FORM GATE IS NOT RUNNING ON THE INGEST: $(printf '%s' "$FB" | head -c 300)" ;;
esac

# ==================== 28b: the field lane, at the front door =================
# Sprint 28b's Stage-6 proof was run by hand and left NOTHING behind, so its
# claims would not exist at release time or in CI (28b closing audit, F9).
# These are that proof, as assertions. They belong here rather than in a unit
# test for the reason this whole script exists: the field lane's promise is
# about what LEAVES the product, and only the front door can see that.
FIELD_PILE="$WS/ws/field/pile.jsonl"    # the resident records under -data

# --- review-briefs-a-draft: the cold reader reaches the front door ----------
# Sprint 28c. The prompt existed for two sprints with NO production caller and sat
# in the unwired baseline saying so, while the template described the review as a
# working gate. This asserts the brief a real caller receives — because a unit test
# on an unwired component is exactly what let that stand.
RV="$(call experience '{"kind":"review","type":"lesson",
  "summary":"An amend always carries the TOTAL order size.",
  "situation":"I have a partial fill and want to move the limit - what goes in the quantity?",
  "verdict":"failed_avoid","symptoms":["fewer shares filled than intended"]}')"
case "$RV" in
    *'"formGate"'*'admitted'*) pass "review-briefs-a-draft the form gate reports on the draft" ;;
    *) fail "review-briefs-a-draft no form-gate verdict: $(printf '%s' "$RV" | head -c 200)" ;;
esac
# All four questions, the candidate, and an answer the caller can parse. Drop any
# one and the disagreement gate that keeps the human out of the loop cannot fire.
MISSING=""
for NEED in "WHICH KIND" "WHEN does this apply" "DO DIFFERENTLY" "RIGHT WIDTH" \
            "partial fill" "TOTAL order size" "failed_avoid" "VERDICT: keep"; do
    case "$RV" in *"$NEED"*) ;; *) MISSING="$MISSING [$NEED]" ;; esac
done
if [ -z "$MISSING" ]; then
    pass "review-briefs-a-draft the brief carries four questions, the candidate and a verdict line"
else
    fail "review-briefs-a-draft the brief is missing:$MISSING"
fi
# A SHAPE refusal is not a verdict on the story, so the brief is still produced and
# the caller decides. Withholding it would make the gate judge for the reader.
RB="$(call experience '{"kind":"review","type":"lesson","summary":"Test plan",
  "situation":"the build says success - did it run the tests?","verdict":"worked"}')"
case "$RB" in
    *'"formGate"'*'REFUSED'*'"prompt"'*)
        pass "review-briefs-a-draft a gate-refused draft is still briefed for the reader" ;;
    *) fail "review-briefs-a-draft a refused draft lost its brief: $(printf '%s' "$RB" | head -c 200)" ;;
esac

# --- WAIT FOR THE STORE TO SAY IT IS SEARCHABLE, before asking it anything ---
# Sprint 28f Stage 3. Every check below this line asserts RETRIEVAL QUALITY — it
# asks a question and judges the answer. That is only a fair question of a store
# whose rows are all indexed, and the catalogue's 187 take about three minutes.
#
# NOTHING USED TO WAIT, and it passed by ACCIDENT: some write path happened to run
# the backfill to whole-store convergence on its way past, so by the time these ran
# the index was closed. Stage 3 bounded those writes to their own rows — correctly,
# because a write inheriting the store's backlog times out — and the accident went
# with it. `catalogue-answers-design` then failed on a missing `strategy`, which is
# not a retrieval defect at all: the row simply had no vector yet.
#
# So the gate now ASKS THE PRODUCT whether it is ready, using the number the product
# publishes for exactly this (`embedding.unembedded`, Sprint 28f E5). A store that
# says "unknown" is not treated as ready — that sentinel means the count could not be
# read, and reading it as zero is how a gate reports a green it never measured.
await_indexed() {   # await_indexed <label> — block until the store is fully indexed
    local pending=""
    for _ in $(seq 1 150); do
        pending="$(call experience '{"kind":"stats"}' \
            | grep -oE '"unembedded":[0-9]+' | head -1 | cut -d: -f2)"
        [ "${pending:-x}" = "0" ] && { pass "$1 the store reports itself fully indexed"; return 0; }
        sleep 3
    done
    fail "$1 the store never reported itself fully indexed — last unembedded:"\
" ${pending:-absent or unknown}. Every retrieval-quality check below would be"\
" judging answers from a store that cannot yet give them."
    return 1
}
await_indexed "indexed-before-asking"

# --- catalogue-answers-design: D7's half that can fail silently -------------
# Sprint 28c D7. The seat text can say "consult the catalogue" and the store can
# still have nothing to give — that is the built-but-unreached shape, and only a
# real ask through the front door tells the two apart.
#
# The five questions are READ FROM the frozen fixture, never copied into this
# file: a hand-copied list of a live surface drifts, and the drift is invisible
# because both copies still look right. Frozen 2026-08-22, BEFORE the extractor
# existed, and none of them names its own pattern — a question naming its pattern
# would be answerable by string matching and would prove nothing.
#
# The assertion is D7's own wording: the fitting pattern is RETURNED. Where it
# ranked is printed rather than gated, because a rank threshold here would be a
# number I invented tonight rather than one anybody agreed.
CATQ="$(cd "$(dirname "$0")" && pwd)/acceptance/catalogue-questions.json"
if [ ! -f "$CATQ" ]; then
    fail "catalogue-answers-design the frozen question fixture is missing at $CATQ"
else
    CAT_OUT="$(python3 - "$CATQ" "http://127.0.0.1:$PORT/mcp" "$TOKEN" <<'EOF_CAT'
import json, subprocess, sys
fixture, url, token = sys.argv[1], sys.argv[2], sys.argv[3]
def call(args):
    body = json.dumps({"jsonrpc":"2.0","id":1,"method":"tools/call",
                       "params":{"name":"experience","arguments":args}})
    out = subprocess.run(["curl","-s","--max-time","120","-X","POST",url,
        "-H",f"Authorization: Bearer {token}","-H","Mcp-Session-Id: e2e-catalogue",
        "-H","Content-Type: application/json","-d",body], capture_output=True, text=True).stdout
    try:
        return json.loads(json.loads(out)["result"]["content"][0]["text"]).get("data", {})
    except Exception as e:
        return {"_broke": str(e)}
qs = json.load(open(fixture))["questions"]
missed, ranks = [], []
for q in qs:
    d = call({"kind":"nominate","lane":"experience,patterns,domain,code,rules","question":q["question"]})
    cands = d.get("candidates") or []
    at = None
    for i, c in enumerate(cands):
        if q["expect_slug"] in str(c.get("address") or ""):
            at = i + 1
            break
    if at is None:
        missed.append(q["expect_slug"])
    else:
        ranks.append(f'{q["expect_slug"]}@{at}')
print(f'{len(qs) - len(missed)}/{len(qs)}|{" ".join(ranks)}|{" ".join(missed)}')
EOF_CAT
)"
    CAT_SCORE="${CAT_OUT%%|*}"; CAT_REST="${CAT_OUT#*|}"
    CAT_RANKS="${CAT_REST%%|*}"; CAT_MISSED="${CAT_REST#*|}"
    case "$CAT_SCORE" in
        5/5) pass "catalogue-answers-design all 5 frozen design questions return their pattern (ranks: $CAT_RANKS)" ;;
        *)   fail "catalogue-answers-design only $CAT_SCORE frozen questions returned their pattern; missing: $CAT_MISSED" ;;
    esac
    # D7's report owes an address the reader can OPEN, and the seat is told to read
    # it off the entry rather than compose one. That is only possible if the entry
    # carries it — the candidate map used to carry id, situation, principle, outcome
    # and scores, and nothing that locates anything.
    CADDR="$(call experience '{"kind":"nominate","lane":"experience,patterns,domain,code,rules","question":"one of the services we depend on keeps going unresponsive and our retries are dragging the rest of the system down with it"}')"
    case "$CADDR" in
        *'"address":"catalogue:java-design-patterns/'*)
            pass "catalogue-answers-design a nominated pattern carries an openable canonical address" ;;
        *) fail "catalogue-answers-design no address on the nomination — the seat would have to invent one: $(printf '%s' "$CADDR" | head -c 300)" ;;
    esac
fi

# --- catalogue-namespaces: 28d Stage 2, through the front door ---------------
# Sprint 28d. A single global catalogue count cannot answer "WHICH catalogue is
# empty?" — and that is the question a degradation line has to answer the moment
# there is more than one source. The registry reports per namespace, and every
# REGISTERED namespace appears even when it holds nothing, because an absent key
# and a zero read identically to anyone parsing the answer.
NSTATS="$(call experience '{"kind":"stats"}')"
case "$NSTATS" in
    *'"byNamespace"'*)
        case "$NSTATS" in
            *'"java-design-patterns"'*)
                pass "catalogue-namespaces stats names each catalogue namespace, not one global total" ;;
            *) fail "catalogue-namespaces byNamespace is present but names no registered namespace: $(printf '%s' "$NSTATS" | head -c 300)" ;;
        esac ;;
    *) fail "catalogue-namespaces stats carries no per-namespace catalogue block — a reader cannot tell WHICH source is absent: $(printf '%s' "$NSTATS" | head -c 300)" ;;
esac

# --- own-samples-seeded: 28d Stage 3, the second source through the front door
# The fork covers the patterns it covers; cures it has no module for get their
# specimens in org.jawata.samples — built so the address cannot rot, absent from
# this dist, public so a reader can open it. This asserts the SECOND source
# reached the store on the same boot as the first, because a registry with one
# working source and one silently dead one looks identical from a total count.
# REGISTERED and SEEDED are different claims, and the count is what separates
# them: a source can be in the registry and have written nothing, which is
# exactly the silently-dead-second-source case this promise exists to catch.
case "$NSTATS" in
    *'"jawata-samples":0'*)
        fail "own-samples-seeded the specimen namespace is registered but EMPTY — the source is wired and wrote nothing, which a total count cannot distinguish from working: $(printf '%s' "$NSTATS" | head -c 300)" ;;
    *'"jawata-samples"'*)
        pass "own-samples-seeded the own-authored specimen source seeded its own namespace on a real boot" ;;
    *) fail "own-samples-seeded no jawata-samples namespace in stats — the second source did not reach the registry at all: $(printf '%s' "$NSTATS" | head -c 300)" ;;
esac

# --- samples-address-opens: 28d D10's last mile -----------------------------
# The promise above proves the specimen source WROTE rows. That is not D10's
# promise. D10 says a design question returns a samples-lane address AND that
# the address OPENS — two different failures, because a row can be seeded, be
# returned, carry a perfectly-formed address, and point at nothing.
#
# That exact shape was LIVE here on 2026-08-28: the samples module sat outside
# the analysis model, so "does the address open?" was VACUOUS rather than
# failing — 0 of 4 specimen types resolved and no check complained. A promise
# that cannot fail is the thing this whole script exists to refuse.
#
# "Opens" is checked against the CHECKOUT, not the dist, and that is deliberate
# rather than a shortcut: the samples module is excluded from the shipped
# artifact ON PURPOSE (D10's byte-identical clause), so the file is not in the
# dist to read. The product's job is to hand out an address that locates a real
# file in the repository a reader would open; this script runs FROM that
# repository, so it is the one place both halves are visible at once.
#
# The question below paraphrases the specimen's own "when to use" wording and
# names no pattern — but it was authored the same day as the specimen, by the
# same hand, so it proves the lane is REACHABLE and says nothing about
# retrieval quality. The frozen five-question fixture above is the instrument
# for that, and it predates the extractor for precisely this reason.
SAMPLE_Q="one method here validates the input, does the arithmetic and builds the output text in a single pass, and the shape of what it does cannot be seen without reading every mechanical detail"
SNOM="$(call experience "{\"kind\":\"nominate\",\"lane\":\"experience,patterns,domain,code,rules\",\"question\":\"$SAMPLE_Q\"}")"
SREF="$(printf '%s' "$SNOM" | grep -oE '"address":"catalogue:jawata-samples/[^"]+"' | head -1 | cut -d'"' -f4)"
if [ -z "$SREF" ]; then
    fail "samples-address-opens a design question returned no catalogue:jawata-samples/ address at all — the specimen lane is seeded but unreachable by asking: $(printf '%s' "$SNOM" | head -c 300)"
else
    pass "samples-address-opens a design question returns a specimen address ($SREF)"
    # The repository root, from the script's own location — never the caller's
    # working directory, which is not reliably this checkout.
    REPO_ROOT="$(cd "$(dirname "$0")/.." && pwd)"
    # The samples origin's workspace root, spelled once here. If CatalogueSources
    # ever renames it, THIS LINE is part of that change — the failure below says
    # which path it tried, so the fix is one edit rather than an investigation.
    SAMPLE_FILE="$REPO_ROOT/org.jawata.samples/${SREF#catalogue:jawata-samples/}"
    if [ -f "$SAMPLE_FILE" ]; then
        pass "samples-address-opens and the address OPENS: $SAMPLE_FILE"
    else
        fail "samples-address-opens THE ADDRESS DOES NOT OPEN. The product handed out
          $SREF
          which resolves to $SAMPLE_FILE — and there is no file there. A cure that
          resolves as a live row and points at nothing audits CLEAN while the reader
          who follows it finds nothing."
    fi
    # The control. Without it a green above is the same output whether the
    # resolution checked carefully or looked somewhere everything happens to
    # exist — and this project has shipped the second kind.
    if [ -f "$REPO_ROOT/org.jawata.samples/no-such-slug-exists/README.md" ]; then
        fail "samples-address-opens the resolution reports a MISSING file as present, so the check above could never fail"
    else
        pass "samples-address-opens the resolution can tell a missing file from a present one"
    fi
fi

# --- demand-and-delete: D14's ledger and the undo a delete owes -------------
# Sprint 28c D14. Two promises the review seat depends on, through the real front
# door. The FIRST is the one that carries the wiring: a question nobody could
# answer must still be recorded, because demand with no supply is the writing
# backlog — and "no candidates, nothing to count, skip it" is the optimisation
# that deletes exactly that signal.
DQ="a question about nothing this store has ever heard of, zylophantic breeb"
NOM="$(call experience "{\"kind\":\"nominate\",\"lane\":\"experience,patterns,domain,code,rules\",\"question\":\"$DQ\"}")"
case "$NOM" in
    *'"query_id"'*) pass "demand-and-delete a nomination returns a query id" ;;
    *) fail "demand-and-delete no query_id: $(printf '%s' "$NOM" | head -c 200)" ;;
esac
SWEEP="$(call experience '{"kind":"review_sweep","min_times":1,"min_shown":1}')"
case "$SWEEP" in
    *"zylophantic breeb"*)
        pass "demand-and-delete an unanswered question reaches the writing backlog" ;;
    *) fail "demand-and-delete the backlog lost the unanswered question: $(printf '%s' "$SWEEP" | head -c 300)" ;;
esac
# Sprint 28f S5 renamed these keys (`0f5921d1` — "the combined lists are gone"): the two
# lists are now GROUPED, `deletionListByLane` and `writingBacklogByTrigger`, because
# dropping a stale experience and dropping a domain fact nobody consulted are different
# acts and a mixed list is one nobody can rule on.
#
# The rename carries NO ALIAS, deliberately — ExperienceTool says where it builds the
# response that "a consumer reading `deletionList` now gets nothing and notices". This
# check was exactly that consumer, and it is what noticed. It went stale for a whole
# checkpoint only because no incremental build had shipped the rename into the dist for
# it to fail against; the first CLEAN build after S5 failed it at once.
case "$SWEEP" in
    *'"deletionListByLane"'*'"writingBacklogByTrigger"'*'"droppedWrites"'*)
        pass "demand-and-delete the sweep carries both grouped lists and its own dropped-write count" ;;
    *) fail "demand-and-delete the sweep is missing a list or the drop count: $(printf '%s' "$SWEEP" | head -c 300)" ;;
esac
# A count that is PRESENT and unreadable is refused, never defaulted: defaulting
# would return lists computed at thresholds nobody chose, which read as facts.
BADC="$(call experience '{"kind":"review_sweep","min_times":"not-a-number"}')"
case "$BADC" in
    *min_times*) pass "demand-and-delete an unreadable threshold is refused by name" ;;
    *) fail "demand-and-delete an unreadable threshold was silently defaulted: $(printf '%s' "$BADC" | head -c 200)" ;;
esac
# The SECOND promise: a delete takes its undo BEFORE it removes anything.
#
# Until Sprint 28f that undo was a JSON archive of the removed rows, and this
# asserted the archive CONTAINS the entry — the only form that can tell "written
# before" from "written after", since an archive written afterwards parses, is
# named correctly, sits where the response says, and is empty. D2 replaced it
# with a copy of the whole STORE, which cannot be grepped: the rows sit inside a
# compressed database file.
#
# So the equivalent assertion is the LOOP. Restore the copy and the row comes
# back — a copy taken after the delete would restore a store that never held it.
# That is strictly more than the grep proved, because it exercises the undo
# instead of inspecting it, and it drives the new restore verb over the real
# wire at the same time.
#
# THIS WAS THE SECOND PLACE THE REMOVED `archive` KEY WAS READ, and the one no
# search found. A C1 audit measured "no live consumer of the removed archive key
# exists in either workspace" — true of .java/.rs/.ts/.md/.json, false here,
# because this consumer is a shell gate. Only running the suite found it.
DID="$(call experience '{"kind":"record","type":"lesson",
  "summary":"A zylophantic breeb is filed under nothing at all.",
  "situation":"when a delete must prove it copied before it removed",
  "verdict":"worked"}' | sed -n 's/.*"id"[^"]*"\([^"]*\)".*/\1/p' | head -1)"
if [ -n "$DID" ]; then
    # PROOF OF LIFE FIRST. Without it every check below passes against a store
    # that never held the row, and "it is gone" reads exactly like "recall
    # cannot see it".
    LIVE="$(call experience '{"kind":"recall","lane":"experience,patterns,domain,code,rules","symptom":"zylophantic breeb","format":"text"}')"
    case "$LIVE" in
        *"zylophantic breeb is filed"*)
            pass "demand-and-delete the row is there before the delete" ;;
        *)  fail "demand-and-delete the row was never recallable, so nothing below measures anything" ;;
    esac

    DEL="$(call experience "{\"kind\":\"delete\",\"ids\":[\"$DID\"]}")"
    BK="$(printf '%s' "$DEL" | sed -n 's/.*"backup"[^"]*"\([^"]*\)".*/\1/p' | head -1)"
    if [ -n "$BK" ] && [ -f "$BK" ]; then
        pass "demand-and-delete the delete names the copy it took"
    else
        fail "demand-and-delete no usable copy at '$BK' — the delete has no undo"
    fi

    GONE="$(call experience '{"kind":"recall","lane":"experience,patterns,domain,code,rules","symptom":"zylophantic breeb","format":"text"}')"
    case "$GONE" in
        *"zylophantic breeb is filed"*)
            fail "demand-and-delete the control: the row survived its own delete" ;;
        *)  pass "demand-and-delete the control: the row really was removed" ;;
    esac

    # BY NAME, never by path: the engine resolves it against its own backup
    # directory, so a caller cannot point the store at an arbitrary file. And
    # confirm is the engine's own gate — one call replaces every row.
    RES="$(call experience "{\"kind\":\"restore\",\"name\":\"$(basename "$BK")\",\"confirm\":true}")"
    BACK="$(call experience '{"kind":"recall","lane":"experience,patterns,domain,code,rules","symptom":"zylophantic breeb","format":"text"}')"
    case "$BACK" in
        *"zylophantic breeb is filed"*)
            pass "demand-and-delete restore brings the deleted row back, by version name" ;;
        *)  fail "demand-and-delete the row did not come back: $(printf '%s' "$RES" | head -c 300)" ;;
    esac

    # Leave the store as the rest of this gate expects: the restore rolled the
    # whole store back to the instant before the delete, which put this row back.
    call experience "{\"kind\":\"delete\",\"ids\":[\"$DID\"]}" >/dev/null
else
    fail "demand-and-delete could not record the entry the delete promise needs"
fi

# --- repair-through-the-front-door: Stage 15's set_form, gated ---------------
# Sprint 28c Stage 15. The store could diagnose a badly-formed entry and not fix
# one: setForm had three references and no tool verb. These promises prove the
# repair verb IS the front door's — and that the gate stands at this door too,
# because a repair path that admits what record refuses is how the store filled
# with headings the first time.
RID_JSON="$(call experience '{"kind":"record","type":"lesson","summary":"the quokka ledger loses a fill when the amend races the cancel","situation":"when by construction","verdict":"failed_avoid"}')"
RID="$(printf '%s' "$RID_JSON" | sed -n 's/.*"id" *: *"\([0-9a-f-]*\)".*/\1/p' | head -1)"
if [ -n "$RID" ]; then
    pass "repair-front-door a poorly-formed lesson is in the store to repair"
else
    fail "repair-front-door could not seed the repair target: $(printf '%s' "$RID_JSON" | head -c 200)"
fi
FIX="$(call experience "{\"kind\":\"set_form\",\"id\":\"$RID\",\"situation\":\"when an amend and a cancel race on the same quokka ledger slot\"}")"
case "$FIX" in
    *'"seat_rewritten"'*) pass "repair-front-door set_form rewrites and stamps seat_rewritten" ;;
    *) fail "repair-front-door set_form did not rewrite: $(printf '%s' "$FIX" | head -c 300)" ;;
esac
FOUND="$(call experience '{"kind":"nominate","lane":"experience,patterns,domain,code,rules","question":"what happens when an amend races a cancel on a quokka ledger slot"}')"
case "$FOUND" in
    *"$RID"*) pass "repair-front-door the rewritten entry answers by its NEW situation" ;;
    *) fail "repair-front-door the new situation does not surface the entry: $(printf '%s' "$FOUND" | head -c 300)" ;;
esac
BADFIX="$(call experience "{\"kind\":\"set_form\",\"id\":\"$RID\",\"situation\":\"docs/sprints/sprint-28c.md\"}")"
case "$BADFIX" in
    *"WHEN an entry applies"*) pass "repair-front-door a location-shaped repair is refused with the teaching text" ;;
    *) fail "repair-front-door a location-shaped situation was admitted: $(printf '%s' "$BADFIX" | head -c 300)" ;;
esac
QSWEEP="$(call experience '{"kind":"review_sweep"}')"
case "$QSWEEP" in
    *'"quality"'*'"findingsTotal"'*) pass "repair-front-door the sweep carries the quality lane beside usage" ;;
    *) fail "repair-front-door the quality lane is missing from the sweep: $(printf '%s' "$QSWEEP" | head -c 300)" ;;
esac

# --- origin-attribution: v13's stamp rides the tap, proven by its READER -----
# Sprint 28c D14 (v13). The record above (repair-front-door) reached the store
# through the REAL application wiring — protocol handler, EventTap, stamper.
# This session never sent an initialize, so ClientDirectory knows nothing about
# it and the honest stamp is 'unknown'. That value is the discriminator: a
# stamper that never ran leaves NULL, and a NULL row appears in no group — so
# an 'unknown' bucket with a count IS the proof the wiring fired end to end.
OSTATS="$(call experience '{"kind":"stats"}')"
case "$OSTATS" in
    *'"by_origin_client"'*'"unknown"'*)
        pass "origin-attribution a front-door record is stamped and countable by its recording client" ;;
    *) fail "origin-attribution no unknown bucket after a front-door record — the stamper never ran: $(printf '%s' "$OSTATS" | head -c 300)" ;;
esac

# --- field-tool-answers: the /report seat's one front door replies -----------
FP="$(call field '{"action":"pile"}')"
case "$FP" in
    *'"shapes"'*'"shapeCount"'*) pass "field-tool-answers field(pile) answers with ranked shapes" ;;
    *) fail "field-tool-answers field(pile) did not answer: $(printf '%s' "$FP" | head -c 200)" ;;
esac
FS="$(call field '{"action":"silence"}')"
case "$FS" in
    *'"nudges"'*'"silenced"'*) pass "field-tool-answers field(silence) reports both switches" ;;
    *) fail "field-tool-answers field(silence) reported no switches: $(printf '%s' "$FS" | head -c 200)" ;;
esac

# --- field-answers-carry-no-path: the seat drafts a PUBLIC issue from these --
# (28b closing audit, F8: `pile` used to answer with the absolute pile path and
# `silence` with the state path, both carrying the user's account name.)
answered "field-answers-carry-no-path" "$FP$FS"
case "$FP$FS" in
    */home/*|*/Users/*|*"$WS"*)
        fail "field-answers-carry-no-path a field answer carries a filesystem path — the /report seat drafts a public issue body from exactly this" ;;
    *)  pass "field-answers-carry-no-path no field answer carries a filesystem path" ;;
esac

# --- field-records-failures: a failing call lands a shape WITH its error code -
# No project is loaded in this lifecycle, so the refusal is deterministic. The
# needle rides in the ARGUMENT: the failure must be recorded, the symbol must
# not be.
call analyze '{"kind":"type","typeName":"com.acme.SecretLedger"}' >/dev/null
if [ -f "$FIELD_PILE" ] \
        && grep -q '"tool":"analyze"[^}]*"ok":false[^}]*"code":"[A-Z_]\{2,\}"' "$FIELD_PILE"; then
    pass "field-records-failures the failed call is in the pile as a shape with an error CODE"
else
    fail "field-records-failures no failed-analyze shape with a code in the pile: $(tail -3 "$FIELD_PILE" 2>/dev/null | head -c 300)"
fi

# --- field-pile-carries-no-content: shapes, never content --------------------
# Four needles pushed in through four different inputs — a symbol argument, a
# path argument, free prose, and the bearer token this run authenticates with.
# The pile may carry that each call failed; it may carry none of these.
call load_project "{\"projectPath\":\"$WS/no-such-project-here\"}" >/dev/null
call experience '{"kind":"recall","lane":"experience,patterns,domain,code,rules","symptom":"marzipan-barometer-needle","format":"text"}' >/dev/null
LEAKED="$(grep -oE "com\.acme\.SecretLedger|no-such-project-here|marzipan-barometer-needle|$TOKEN" \
    "$FIELD_PILE" 2>/dev/null | sort -u | tr '\n' ' ')"
if [ -z "$LEAKED" ]; then
    pass "field-pile-carries-no-content none of the leak needles reached the pile"
else
    fail "field-pile-carries-no-content THE PILE CARRIES CONTENT, not shapes: $LEAKED"
fi

# --- field-contract-header: the seam version rides the response --------------
# The hook refuses to inject under an unverified seam by comparing its own
# contract against this echo (D7). No header, no refusal — it would inject
# blind, which is the failure mode the typed mismatch exists to prevent.
CH="$(curl -s -D - -o /dev/null --max-time 60 -X POST "http://127.0.0.1:$PORT/mcp" \
    -H "Authorization: Bearer $TOKEN" -H "Mcp-Session-Id: e2e-$$" \
    -H 'Content-Type: application/json' \
    -d '{"jsonrpc":"2.0","id":1,"method":"tools/call",
         "params":{"name":"field","arguments":{"action":"pile"}}}' \
    | grep -i '^x-jawata-contract:' | tr -d '\r')"
if printf '%s' "$CH" | grep -qiE '^x-jawata-contract:[[:space:]]*[0-9]+$'; then
    pass "field-contract-header the response carries the seam version ($CH)"
else
    fail "field-contract-header no X-Jawata-Contract header on the response — the hook cannot detect a seam mismatch and would inject under an unverified contract"
fi

stop_resident

# ============================ lifecycle 2 ====================================
# Same store, fresh resident: the STARTUP RECONCILIATION must embed the
# restored rows to convergence — D5's second half, proven on the artifact.
start_resident

# Scoped PER LANE (C7 audit F2): the store's own "total" comes first in the
# stats payload, so an unscoped grep compares the entry lane's embedded count
# against the store total — cross-block and only coincidentally equal. Both
# lanes must close: D5's amended body says "per lane".
lane_closed() {   # lane_closed <stats-payload> <lane-name> -> 0 when embedded==total
    local block
    block="$(printf '%s' "$1" | grep -o "\"$2\":{[^}]*}")"
    [ -n "$block" ] || return 1
    local e t
    e="$(printf '%s' "$block" | grep -oE '"embedded":[0-9]+' | cut -d: -f2)"
    t="$(printf '%s' "$block" | grep -oE '"total":[0-9]+' | cut -d: -f2)"
    [ -n "$e" ] && [ -n "$t" ] && [ "$e" -eq "$t" ]
}
# THE BUDGET TRACKS THE WORK, and the work changed. Sprint 28c (v11) embeds a
# row FOUR times — the composite plus three per-field lanes — so this store's
# ~244 rows now cost ~976 embeddings where they cost ~244. The old 180 s budget
# was set against the one-vector cost and this check began failing at the
# arithmetic, not at a defect. Widened to match, and made to report PROGRESS so
# that a stall and a slow run are different findings rather than one timeout.
# AND `embedded == total` IS NOT CONVERGENCE, because `total` is a MOVING
# DENOMINATOR. Measured 2026-09-12 over a controlled pair — same tree, same dist:
#
#   run alone            entry lane converged at 247/247   gate 102 passed, 0 failed
#   run after the suite  entry lane converged at 189/189   gate  99 passed, 3 failed
#
# 189 is the CATALOGUE, exactly: stats reports catalogue.entries 189 =
# {java-design-patterns 187, jawata-samples 2}. So in the failing run the lane held
# the catalogue and NOTHING ELSE — the 48 imported fixture rows had not been enqueued
# into it yet, `total` was still 189, `embedded` caught up to 189, and this loop
# declared "converged, BOTH lanes" over a lane 58 rows short. Every recall below then
# ran against a store holding only design patterns, which is why the three failures
# were all "a row I imported is invisible" and why they looked intermittent.
#
# A count compared against ITSELF cannot tell finished from not-started. The store
# publishes the number that can: the top-level `total`, which equals
# embedding.experience_entry.total in a healthy store. Comparing the lane to the STORE
# is drift-proof — it needs no hard-coded fixture or catalogue size, and it fails the
# moment a row exists that the meaning lane cannot see.
store_total() {   # store_total <stats-payload> -> the store's own row count
    printf '%s' "$1" | grep -oE '"data":\{"total":[0-9]+' | grep -oE '[0-9]+$'
}
ENTRY_LANE=""; CONVERGED=""; SEEN=-1; STORE_TOT=""
for _ in $(seq 1 150); do
    S2="$(call experience '{"kind":"stats"}')"
    ENTRY_LANE="$(printf '%s' "$S2" | grep -o '"experience_entry":{[^}]*}')"
    ENTRY_TOT="$(printf '%s' "$ENTRY_LANE" | grep -oE '"total":[0-9]+' | cut -d: -f2)"
    STORE_TOT="$(store_total "$S2")"
    if [ -n "$ENTRY_TOT" ] && [ "$ENTRY_TOT" -gt 0 ] \
            && [ -n "$STORE_TOT" ] && [ "$ENTRY_TOT" -eq "$STORE_TOT" ] \
            && lane_closed "$S2" "experience_entry" && lane_closed "$S2" "tool_experience"; then
        CONVERGED="yes"; break
    fi
    NOW="$(printf '%s' "$ENTRY_LANE" | grep -oE '"embedded":[0-9]+' | cut -d: -f2)"
    if [ "${NOW:-0}" != "$SEEN" ]; then
        SEEN="${NOW:-0}"
        printf '    ... backfill embedded %s of %s\n' "$SEEN" "${ENTRY_TOT:-?}"
    fi
    sleep 3
done
if [ -n "$CONVERGED" ]; then
    pass "backfill-closes-both-lanes the startup reconciliation converged, BOTH lanes, and the entry lane covers EVERY row the store holds ($ENTRY_LANE, store total $STORE_TOT)"
else
    fail "backfill-closes-both-lanes the entry lane never came to cover the whole store.
          entry lane: ${ENTRY_LANE:-absent}
          store total: ${STORE_TOT:-unknown}
          SHORT BY: $(( ${STORE_TOT:-0} - ${ENTRY_TOT:-0} )) row(s).
          A row the store holds and the meaning lane does not is a row that can be
          written, listed and exported, and NEVER found by asking — which is what the
          three recall failures below were, before this check could see the cause."
fi

# --- restored-found-by-meaning: fixture knowledge is reachable by MEANING ---------------------
M="$(call experience '{"kind":"recall","lane":"experience,patterns,domain,code,rules",
  "symptom":"my sourdough fell in on itself after I let it rise for too long",
  "format":"text"}')"
case "$M" in
    *poke-test*|*sourdough*) pass "restored-found-by-meaning a fixture lesson is found by meaning after the restore" ;;
    # Sprint 28f Stage 3. THIS CHECK AND TWO OTHERS FAIL INTERMITTENTLY INSIDE THE
    # SUITE AND PASS 102/0 STANDALONE, measured four ways and reproducing on the
    # pre-Stage-4 tree, so it is not this sprint's doing. It was undiagnosable
    # because `fail` prints a LABEL and nothing else: the three say a recall did
    # not return a row and never say what it DID return, which cannot tell an
    # empty answer from a wrong one from a transport failure.
    #
    # The other two are `past-run-dispatch` (same lifecycle) and
    # `words-only-answers` (lifecycle 3, embedder OFF). All three are recalls for
    # a row written earlier in the same run — so whatever this is, it is not the
    # embedder: one of the three runs with it deliberately disabled.
    # THE SECOND PROBE IS WHAT MAKES THE FIRST READABLE. Measured 2026-09-12: the
    # response is success:true and the store answers — it simply answers with
    # NOMINEES instead of this row. So "invisible to meaning recall" has two very
    # different causes and the label cannot tell them apart: the row is GONE, or the
    # row is PRESENT AND OUTRANKED. Asking for it in its OWN WORDS separates them —
    # if the row comes back here, the store holds it and the meaning lane ranked
    # something else above it, which is a retrieval-quality finding and not a loss.
    *) fail "restored-found-by-meaning the restored fixture is invisible to meaning recall.
          WHAT THE MEANING CUE RETURNED: $(printf '%s' "$M" | head -c 1200)
          AND THE SAME ROW ASKED FOR IN ITS OWN WORDS: $(call experience '{"kind":"recall","lane":"experience,patterns,domain,code,rules","symptom":"the sourdough collapsed after proofing past the poke-test window","format":"text"}' | head -c 400)" ;;
esac
no_score "recall(meaning)" "$M"

# --- nonsense-never-vouched: nonsense produces NO VOUCHED ANSWER, nominees labelled --------
N="$(call experience '{"kind":"recall","lane":"experience,patterns,domain,code,rules",
  "symptom":"the marzipan barometer forgot its velvet inventory",
  "format":"text"}')"
answered "nonsense-never-vouched" "$N"
case "$N" in
    *'"result":"match"'*) fail "nonsense-never-vouched nonsense produced a VOUCHED answer" ;;
    *) pass "nonsense-never-vouched nonsense is never vouched" ;;
esac
case "$N" in
    *meaning-near*|*"shares distinctive wording"*|*analogy*)
        pass "nonsense-never-vouched whatever nonsense surfaces is labelled a nominee (basis in words)" ;;
    *) fail "nonsense-never-vouched nominees rendered without their basis labels" ;;
esac
no_score "recall(nonsense)" "$N"

# --- anchorless: the two-step lane, through the real front door -------------------------
# Sprint 28c D2. The question carries NO symbol, package or operation — the case the
# store could not serve, where the old path returned the maximum eleven candidates for
# each of seven nonsense questions. The claims asserted here are the design itself:
# nominating is not answering, and choosing nothing is a real answer.
NOM="$(call experience '{"kind":"nominate","lane":"experience,patterns,domain,code,rules",
  "question":"the marzipan barometer forgot its velvet inventory"}')"
case "$NOM" in
    *'"result":"match"'*)
        fail "anchorless nominate returned a MATCH — ranking must never vouch: $(printf '%s' "$NOM" | head -c 200)" ;;
    *'"result":"nominated"'*)
        pass "anchorless nominate ranks candidates and does not call it a match" ;;
    *) fail "anchorless nominate produced no nomination: $(printf '%s' "$NOM" | head -c 200)" ;;
esac

QID="$(printf '%s' "$NOM" | sed -n 's/.*"query_id":"\([^"]*\)".*/\1/p')"
case "$QID" in
    "") fail "anchorless nominate returned no query_id, so nothing could be decided against it" ;;
    *)  pass "anchorless the nomination carries a query_id to decide against" ;;
esac

# Sprint 28c D13 — WHY THIS ONE. A ranking nobody can interrogate is a ranking
# nobody can correct: this sprint lost a day to a regression whose cause was one
# lane reading a different field set from its twin, and no response carried enough
# to see it. Every candidate now states the four proximities that placed it, over
# the wire and not only in a unit test. All FIVE keys are demanded — a response
# carrying `total` alone would satisfy a laxer check while saying nothing about
# which lane decided, which is the whole point.
#
# Matched as the exact key SEQUENCE the merge emits, not as five loose key names:
# "situation", "summary" and "details" are already candidate fields, so a loose
# check would pass on a response with no scores block at all.
case "$NOM" in
    *'"count":0'*)
        fail "anchorless the nonsense question produced NO candidates, so the scores"\
" clause could not be measured — nothing here filters on score, so an empty list is"\
" itself a finding" ;;
    *'"scores":{"situation":'*'"summary":'*'"details":'*'"words":'*'"total":'*)
        pass "anchorless every candidate carries the four lane scores and the total that placed it" ;;
    *'"scores"'*)
        fail "anchorless a scores block is present but not the four lanes plus the total: $(printf '%s' "$NOM" | head -c 300)" ;;
    *)
        fail "anchorless no candidate carried a scores block, so the ranking cannot be interrogated: $(printf '%s' "$NOM" | head -c 250)" ;;
esac

# THE HEADLINE: an empty selection on a nonsense question is an ABSENCE, with no
# entries and no consolation pile. This is the measured defect, inverted.
DEC="$(call experience "{\"kind\":\"decide\",\"query_id\":\"$QID\",\"selected_ids\":[]}")"
# The absence must be THE DECISION'S absence. Asserting only result=absence is not
# discriminating: recall answers a cue-less call with an absence too, so a decide
# verb bypassed to plain recall passed this arm. The decision echoes the QUESTION
# back, which nothing else on the answer surface does.
case "$DEC" in
    *'"result":"absence"'*marzipan*|*marzipan*'"result":"absence"'*)
        pass "anchorless choosing none of the candidates yields an ABSENCE for THAT question" ;;
    *) fail "anchorless an empty selection did not produce the decision's own absence: $(printf '%s' "$DEC" | head -c 250)" ;;
esac
case "$DEC" in
    *'"count":0'*) pass "anchorless the absence carries zero entries" ;;
    *) fail "anchorless the absence carried entries: $(printf '%s' "$DEC" | head -c 250)" ;;
esac

# And the door the query_id exists to close: an id the nomination never offered is
# refused, so a caller cannot vouch for an arbitrary entry through the decide verb.
#
# A FRESH nomination, because deciding CONSUMES one — the probe above already spent
# $QID. Reusing it here tested the already-decided refusal instead, which is a real
# behaviour but not this one; the tightened assertion is what surfaced the mix-up.
NOM2="$(call experience '{"kind":"nominate","lane":"experience,patterns,domain,code,rules",
  "question":"the marzipan barometer forgot its velvet inventory"}')"
QID2="$(printf '%s' "$NOM2" | sed -n 's/.*"query_id":"\([^"]*\)".*/\1/p')"
BAD="$(call experience "{\"kind\":\"decide\",\"query_id\":\"$QID2\",\"selected_ids\":[\"not-a-candidate\"]}")"
# Positive evidence only. A bare catch-all here would pass on a transport error,
# on an empty body, and — measured — on the decide verb bypassed to plain recall.
case "$BAD" in
    *not-a-candidate*)
        pass "anchorless an id the nomination never offered is refused, and named" ;;
    *) fail "anchorless the refusal did not name the un-nominated id, so nothing proves it was checked: $(printf '%s' "$BAD" | head -c 250)" ;;
esac

# --- rejected-stays-gone: a rejected note stays gone BY MEANING -------------------------
G="$(call experience '{"kind":"recall","lane":"experience,patterns,domain,code,rules",
  "symptom":"when in the lunar cycle is the right time to prune fruit trees",
  "format":"text"}')"
answered "rejected-stays-gone" "$G"
case "$G" in
    *"moon phase determines"*) fail "rejected-stays-gone the REJECTED note came back through the meaning path" ;;
    *) pass "rejected-stays-gone the rejected note stays gone by meaning" ;;
esac

# --- past-run-dispatch: dispatch rides recall — the seeded seat run is found ----------
DS="$(call experience '{"kind":"recall","lane":"experience,patterns,domain,code,rules",
  "symptom":"how was the scheduler retry loop covered before its refactor",
  "format":"json"}')"
case "$DS" in
    *dispatch*) pass "past-run-dispatch the seeded seat run arrives dispatch-decorated" ;;
    # Evidence attached for the intermittency named at restored-found-by-meaning.
    # `format":"json"` here, so the whole answer shape is visible — an empty
    # candidate list and a populated one carrying no dispatch key are different
    # failures and the label alone could not tell them apart.
    # Measured 2026-09-12: this one answered success:true with result=analogy,
    # count:0, entries:[] — and the analogy it offered was a CATALOGUE DESIGN
    # PATTERN ("The Retry pattern in Java transparently retries..."), returned for
    # the cue "scheduler retry loop". The seeded seat run exists in the fixture
    # (type seat_run, "covered the scheduler retry loop with characterization tests
    # before the refactor"), so the second probe below says whether the store can
    # reach it at all when asked in its own words.
    *) fail "past-run-dispatch no dispatch decoration on the seat-run recall.
          WHAT THE CUE RETURNED: $(printf '%s' "$DS" | head -c 1200)
          AND THE SEAT RUN ASKED FOR IN ITS OWN WORDS: $(call experience '{"kind":"recall","lane":"experience,patterns,domain,code,rules","symptom":"covered the scheduler retry loop with characterization tests before the refactor","format":"text"}' | head -c 400)" ;;
esac
no_score "recall(dispatch)" "$DS"

# --- choke-gate: the LIVE warning cycle on a real project --------------------
# fire (a reverted refactor becomes a precedent) → warn (advisory steer,
# uncharged) → charge (the identity tier refuses an unjustified repeat) →
# pay (a written justification proceeds) → the outcome-after counter fills.
REPO_ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cp -r "$REPO_ROOT/org.jawata.core.tests/test-resources/sample-projects/compile-clean" "$WS/proj"
# Sprint 28d, for the cure-resolves promise below: compile-clean is clean by
# design, so it carries no OCP trace to cure. The gate builds its OWN target
# rather than hunting the repository for a class that happens to violate
# something — a gate that depends on somebody else's code failing is a gate
# that breaks when they fix it. A type-code constant group AND a switch over
# it: two traces, two findings, both cured by the same catalogue designs.
cat > "$WS/proj/src/main/java/com/example/OcpTarget.java" << 'EOF_OCP'
package com.example;

/** Deliberately closed for extension: a new status must EDIT both members. */
public class OcpTarget {
    public static final int STATUS_NEW = 0;
    public static final int STATUS_OPEN = 1;
    public static final int STATUS_CLOSED = 2;
    public static final int STATUS_VOID = 3;

    public String describe(int status) {
        switch (status) {
            case STATUS_NEW: return "new";
            case STATUS_OPEN: return "open";
            case STATUS_CLOSED: return "closed";
            default: return "void";
        }
    }
}
EOF_OCP
# Sprint 28d Stage 7 (S7.5): the Extract Class target. Written BEFORE load_project
# so the model sees it — a class added afterwards may or may not be picked up, and
# a promise that depends on a refresh race is a promise that fails for the wrong
# reason. The field pair {street, city} travels together; quantity does not, which
# is what makes the extraction a choice rather than "move everything".
cat > "$WS/proj/src/main/java/com/example/ExtractTarget.java" << 'EOF_EXTRACT'
package com.example;

/** A field group that travels together — the shape Extract Class moves out. */
public class ExtractTarget {
    private String street;
    private String city;
    private int quantity;

    public ExtractTarget(String street, String city, int quantity) {
        this.street = street;
        this.city = city;
        this.quantity = quantity;
    }

    public String label() {
        return street + ", " + city + " x" + quantity;
    }
}
EOF_EXTRACT
# 28d Stage 8 (S8.6): the rank-3 target, written BEFORE load_project for the same
# reason. A constructor plus a call site in a SECOND file — the call site is the
# point, since Replace Constructor with Factory Method exists to rewrite it, and a
# rewrite inside the declaring file would prove much less.
cat > "$WS/proj/src/main/java/com/example/FactoryTarget.java" << 'EOF_FACTORY'
package com.example;

/** The constructor Replace Constructor with Factory Method acts on. */
public class FactoryTarget {
    private final String name;

    public FactoryTarget(String name) {
        this.name = name;
    }

    public String name() {
        return name;
    }
}
EOF_FACTORY
cat > "$WS/proj/src/main/java/com/example/FactoryCaller.java" << 'EOF_FACTORY_CALLER'
package com.example;

/** The CALL SITE, in a file other than the one declaring the constructor. */
public class FactoryCaller {
    public FactoryTarget make(String name) {
        return new FactoryTarget(name);
    }
}
EOF_FACTORY_CALLER
# 28d Stage 8 (S8.12): the rank-2 target, written BEFORE load_project for the same
# reason. The arms read a method PARAMETER on purpose: the generated behaviour
# method has to carry it, so this exercises the whole shape rather than the easy
# half where every arm touches only fields.
#
# The caret below is line 14, column 8 (both zero-based) — the `switch (signal)`
# line. Counted from this heredoc; if you edit the comment above the class, recount.
cat > "$WS/proj/src/main/java/com/example/SignalRouter.java" << 'EOF_SIGNAL'
package com.example;

/**
 * The switch Replace Conditional with Polymorphism acts on: an ENUM
 * discriminator, arrow arms, and a method PARAMETER the arms read.
 */
public class SignalRouter {

    public enum Signal { START, STOP, PAUSE }

    private int count;
    private int multiplier = 2;

    public void handle(Signal signal, int amount) {
        switch (signal) {
            case START -> {
                this.count = amount * multiplier;
            }
            case STOP -> {
                this.count = 0;
            }
            default -> {
                this.count = count + amount;
            }
        }
    }

    public int count() {
        return count;
    }
}
EOF_SIGNAL
LP="$(call load_project "{\"projectPath\":\"$WS/proj\"}")"
case "$LP" in
    *'"success":true'*|*sourceFiles*|*packages*) pass "choke-gate a real project loads in the throwaway resident" ;;
    *) fail "choke-gate load_project failed: $(printf '%s' "$LP" | head -c 200)" ;;
esac
check_empty_search_carries_searched loaded   # R1.1 5.4 (M8): the project just loaded is the Java project searched

# --- extract-class-stages: 28d Stage 7 (S7.5), the new operation at the front door
# C7 requires the E2E to add "a front-door refactoring(action=plan) staging each new
# kind". Read literally that does not fit: refactoring(action=plan)'s kind enum holds
# the multi-step PATTERN transforms (compose_method, refactor_to_state, ...), and
# Extract Class is an atomic operation reached as extract(kind=class). A one-step
# plan would be a degenerate wrapper invented to match a sentence.
#
# So the SUBSTANCE is asserted instead, and the deviation is named here rather than
# left for an auditor: the new kind is reachable through the real front door, and it
# STAGES — auto_apply=false returns a changeId and a diff and writes nothing, which
# is the staging contract refactoring(action=apply) then performs.
#
# Why this belongs at the front door at all: every unit test of an operation
# constructs the tool itself. Sprint 27a shipped a central feature that was 1591/1591
# green and inert in production, because the tests supplied the very wiring that was
# missing. Only the endpoint an editor uses can tell "wired" from "works when called".
EXTRACT_SRC="$WS/proj/src/main/java/com/example/ExtractTarget.java"
EX="$(call extract "{\"kind\":\"class\",\"filePath\":\"$EXTRACT_SRC\",\"line\":3,\"column\":13,
      \"newTypeName\":\"Address\",\"fields\":[\"street\",\"city\"],
      \"createGetterSetter\":false,\"auto_apply\":false}")"
case "$EX" in
    *'"changeId"'*)
        pass "extract-class-stages extract(kind=class) stages a change at the front door" ;;
    *'Unknown kind'*)
        fail "extract-class-stages the front door does not know kind=class — the operation
          exists but is NOT wired into extract's dispatch: $(printf '%s' "$EX" | head -c 300)" ;;
    *)
        fail "extract-class-stages no changeId from a staged extract(kind=class): $(printf '%s' "$EX" | head -c 300)" ;;
esac
# STAGED means NOTHING WAS WRITTEN. A tool that applies while reporting a staged
# change has taken the decision away from the caller, and the response looks the
# same either way.
if grep -q "private String street;" "$EXTRACT_SRC"; then
    pass "extract-class-stages staging wrote nothing — the source still holds its fields"
else
    fail "extract-class-stages auto_apply=false MODIFIED the source; staging is not staging"
fi
if [ -e "$WS/proj/src/main/java/com/example/Address.java" ]; then
    fail "extract-class-stages auto_apply=false created the extracted class on disk"
else
    pass "extract-class-stages staging created no file"
fi

# --- factory-stages: 28d Stage 8 (S8.6), rank 3 at the front door ------------
# Same substance and the same declared deviation as the Stage 7 promise above:
# refactor_to_pattern(kind=replace_constructor_with_factory) is reachable through
# the real JSON-RPC endpoint an editor uses, and it STAGES.
#
# The kind was ADDED to a front door whose published schema had never carried its
# delegates' parameters — that defect shipped twice (extract, generate) before a
# guard existed. So "Unknown kind" gets its own failure arm here: it is the exact
# signature of an operation that exists and was never wired into dispatch, and it
# reads identically to any other failure unless it is separated.
FACTORY_SRC="$WS/proj/src/main/java/com/example/FactoryTarget.java"
FACTORY_CALLER="$WS/proj/src/main/java/com/example/FactoryCaller.java"
FX="$(call refactor_to_pattern "{\"kind\":\"replace_constructor_with_factory\",
      \"filePath\":\"$FACTORY_SRC\",\"line\":6,\"column\":11,
      \"factoryMethodName\":\"of\",\"auto_apply\":false}")"
case "$FX" in
    *'"changeId"'*)
        pass "factory-stages replace_constructor_with_factory stages at the front door" ;;
    *'Unknown kind'*)
        fail "factory-stages the front door does not know replace_constructor_with_factory —
          the operation exists but is NOT wired into dispatch: $(printf '%s' "$FX" | head -c 300)" ;;
    *)
        fail "factory-stages no changeId from a staged replace_constructor_with_factory: $(printf '%s' "$FX" | head -c 300)" ;;
esac
# STAGED means NOTHING WAS WRITTEN — asserted on BOTH files, because this operation
# is cross-file by nature and a staging leak would most likely show at the call site
# rather than at the declaration.
if grep -q "public FactoryTarget(String name)" "$FACTORY_SRC"; then
    pass "factory-stages staging left the constructor untouched"
else
    fail "factory-stages auto_apply=false MODIFIED the constructor; staging is not staging"
fi
if grep -q "new FactoryTarget(name)" "$FACTORY_CALLER"; then
    pass "factory-stages staging left the CALL SITE untouched"
else
    fail "factory-stages auto_apply=false rewrote the call site while reporting a staged change"
fi

# --- round-trip: 28d Stage 9 (S9.2), the fixed point OVER THE WIRE ------------
# Stage 9's named promise. The unit test proves the property in-process; this
# proves the two directions compose to the identity when driven through the real
# JSON-RPC endpoint, APPLIED rather than staged — which is the only way the undo
# path, the compile gate and the file writes are all in play.
#
# Both legs are asserted for success separately. A round trip that closes because
# NEITHER direction did anything is the failure mode this whole stage is about,
# so the midpoint is checked between them.
RT_SRC="$WS/proj/src/main/java/com/example/FactoryTarget.java"
RT_CALLER="$WS/proj/src/main/java/com/example/FactoryCaller.java"
RT_BEFORE_SRC="$(cat "$RT_SRC")"
RT_BEFORE_CALLER="$(cat "$RT_CALLER")"

# TOWARD, applied. protectConstructor=false is load-bearing: the default makes
# the constructor private, and inlining the factory would then rewrite call
# sites into something they cannot reach.
RT1="$(call refactor_to_pattern "{\"kind\":\"replace_constructor_with_factory\",
      \"filePath\":\"$RT_SRC\",\"line\":6,\"column\":11,
      \"factoryMethodName\":\"of\",\"protectConstructor\":false}")"
case "$RT1" in
    *'"undoChangeId"'*) pass "round-trip TOWARD applied at the front door" ;;
    *) fail "round-trip TOWARD did not apply: $(printf '%s' "$RT1" | head -c 300)" ;;
esac
if grep -q "FactoryTarget.of(name)" "$RT_CALLER"; then
    pass "round-trip the call site moved to the factory"
else
    fail "round-trip TOWARD reported success and the call site did not move — the AWAY leg would then close trivially: $(head -c 300 "$RT_CALLER")"
fi

# AWAY: inline the factory back. The caret is the generated method.
RT_OF_LINE="$(grep -n ' of(' "$RT_SRC" | head -1 | cut -d: -f1)"
RT_OF_LINE=$((RT_OF_LINE - 1))
RT_OF_COL="$(awk -v n="$((RT_OF_LINE + 1))" 'NR==n{print index($0, "of(") - 1}' "$RT_SRC")"
RT2="$(call inline "{\"kind\":\"method\",\"filePath\":\"$RT_SRC\",
      \"line\":$RT_OF_LINE,\"column\":$RT_OF_COL}")"
case "$RT2" in
    *'"undoChangeId"'*) pass "round-trip AWAY applied at the front door" ;;
    *) fail "round-trip AWAY did not apply — inline(kind=method) does not invert the factory over the wire: $(printf '%s' "$RT2" | head -c 300)" ;;
esac

# THE FIXED POINT. Byte-identical, both files, or the two directions do not
# compose to the identity outside the test harness.
if [ "$(cat "$RT_CALLER")" = "$RT_BEFORE_CALLER" ]; then
    pass "round-trip the CALL SITE returned byte-identically"
else
    fail "round-trip the call site did not return: $(diff <(printf '%s' "$RT_BEFORE_CALLER") "$RT_CALLER" | head -c 400)"
fi
if [ "$(cat "$RT_SRC")" = "$RT_BEFORE_SRC" ]; then
    pass "round-trip the DECLARING file returned byte-identically"
else
    fail "round-trip the declaring file did not return: $(diff <(printf '%s' "$RT_BEFORE_SRC") "$RT_SRC" | head -c 400)"
fi

# --- polymorphism-stages: 28d Stage 8 (S8.12), rank 2 at the front door -------
# The same promise as the two above, for the stage's second floor operation:
# refactor_to_pattern(kind=replace_conditional_with_polymorphism) is reachable
# through the real JSON-RPC endpoint an editor uses, and it STAGES.
#
# "Unknown kind" keeps its own failure arm here for the reason it has one above:
# it is the exact signature of an operation that exists and was never wired into
# dispatch, and it reads identically to any other failure unless separated.
SIGNAL_SRC="$WS/proj/src/main/java/com/example/SignalRouter.java"
PX="$(call refactor_to_pattern "{\"kind\":\"replace_conditional_with_polymorphism\",
      \"filePath\":\"$SIGNAL_SRC\",\"line\":14,\"column\":8,\"auto_apply\":false}")"
case "$PX" in
    *'"changeId"'*)
        pass "polymorphism-stages replace_conditional_with_polymorphism stages at the front door" ;;
    *'Unknown kind'*)
        fail "polymorphism-stages the front door does not know replace_conditional_with_polymorphism —
          the operation exists but is NOT wired into dispatch: $(printf '%s' "$PX" | head -c 300)" ;;
    *'No switch statement'*)
        fail "polymorphism-stages the caret missed the switch — the heredoc above moved and the
          hardcoded line/column no longer point at it: $(printf '%s' "$PX" | head -c 300)" ;;
    *)
        fail "polymorphism-stages no changeId from a staged replace_conditional_with_polymorphism: $(printf '%s' "$PX" | head -c 300)" ;;
esac
# STAGED means NOTHING WAS WRITTEN.
if grep -q "switch (signal)" "$SIGNAL_SRC"; then
    pass "polymorphism-stages staging wrote nothing — the source still holds its switch"
else
    fail "polymorphism-stages auto_apply=false MODIFIED the source; staging is not staging"
fi
# The generated hierarchy is NESTED, so a staging leak shows as the interface
# appearing in the same file rather than as a new one — which the extract check
# above would not catch.
if grep -q "interface HandleBehaviour" "$SIGNAL_SRC"; then
    fail "polymorphism-stages auto_apply=false wrote the generated hierarchy into the source"
else
    pass "polymorphism-stages staging generated no nested types on disk"
fi

# --- cure-resolves: 28d Stage 5, a detector's cure carries a REAL address ----
# Sprint 28d. The cure lookup resolves a smell kind to the catalogue entries
# that cure it and reads the address off the row. Every unit test of it passed
# while production shipped it unreachable: the detectors were built by a
# registration path that had no store, so `store == null`, so every finding
# took the stated-DEGRADED branch — a degraded cure is still a cure, and
# nothing went red. Only the front door can prove otherwise, because the thing
# under test is a CONSTRUCTION LINE in the application, not a class.
#
# The two outcomes are deliberately distinguished. DEGRADED is the exact
# signature of the unwired build, so it gets its own failure message rather
# than falling into a catch-all that would read as "no findings".
OCPQ="$(call find_quality_issue '{"kind":"ocp"}')"
case "$OCPQ" in
    *'DEGRADED — catalogue namespace'*)
        # The exact prefix from the cure lookup, not a bare DEGRADED: the AST
        # scanner emits its own "DEGRADED SCAN:" steering on an unrelated
        # failure, and matching that here would report a true failure with an
        # entirely wrong diagnosis.
        fail "cure-resolves the detector answered DEGRADED — it reached no store, so the cure is the hardcoded map and not the catalogue. This is the unwired signature: $(printf '%s' "$OCPQ" | head -c 400)" ;;
    *'design(s) in the catalogue:'*)
        pass "cure-resolves an ocp finding carries a cure whose catalogue address resolved from the live store" ;;
    *'"findings":[]'*)
        fail "cure-resolves the ocp detector found nothing on a target built to violate it — the promise proves nothing about cures until it fires: $(printf '%s' "$OCPQ" | head -c 400)" ;;
    *) fail "cure-resolves no resolved cure and no degradation on the ocp findings — the cure sentence is neither the store's nor declared as a fallback: $(printf '%s' "$OCPQ" | head -c 400)" ;;
esac

# --- cure-tier-derived: 28d Stage 11a, the tier is DERIVED, not assigned -----
# The cure model: a runnable route whose step the front door publishes derives
# RUN, and the finding says so, naming what to run. OcpTarget carries both
# traces, so both run-tier answers must appear — the switch trace's and the
# type-code trace's, each with its own step.
#
# v4.1.0: the tier was renamed PERFORM -> RUN at 28d-rescue S8b step 1, and the
# rename swept src and tests — not build/*.sh. So this script went on asserting
# the OLD word, and the first release run after the rename was the red run that
# found it: the sixth pinned copy, one more than the comment below counted. The
# literal below is copied from what the built product renders, not retyped.
case "$OCPQ" in
    # v4.0.2: the FIFTH place this one fact was pinned — four test files and
    # this script each held 'which refactoring does the switch kind recommend'
    # as their own literal. The kind routes to the operation its own prose
    # names now, and every copy had to be found by a red run of its owner.
    *'TIER: RUN — run refactor_to_pattern kind=replace_conditional_with_polymorphism.'*)
        pass "cure-tier-derived the switch trace derives RUN and names replace_conditional_with_polymorphism" ;;
    *) fail "cure-tier-derived no RUN tier naming replace_conditional_with_polymorphism on the switch trace — the derivation did not reach the finding: $(printf '%s' "$OCPQ" | head -c 400)" ;;
esac
# v4.1.0: the type-code trace no longer renders ONE step. 28d-rescue S8b step 9
# routed rows 59 and 54 to type_code as well, and step 3 made the verdict stop
# counting cures — so the smell now carries THREE runnable cures, ranked, each
# with the sentence that tells it from its neighbours, and the tier line reads
# "3 alternatives; pick the one that fits and perform it: (1) ...". The old
# single-step literal could never match again. The needle below is the ranked
# form with replace_type_code_with_class in FIRST place, copied from what the
# built product renders on this very fixture.
case "$OCPQ" in
    *'TIER: RUN — 3 alternatives; pick the one that fits and perform it: (1) refactor_to_pattern kind=replace_type_code_with_class'*)
        pass "cure-tier-derived the type-code trace derives RUN and ranks replace_type_code_with_class first of three" ;;
    *) fail "cure-tier-derived no RUN tier ranking replace_type_code_with_class first on the type-code trace: $(printf '%s' "$OCPQ" | head -c 400)" ;;
esac
# THE CONTROL: the missing-step signature must NOT fire on a real build. It
# appears only when the cure table declares a step the shipped front door does
# not publish — which is exactly the drift the derivation exists to surface,
# and exactly what must not be true of a dist we are about to trust.
case "$OCPQ" in
    *'not in the operation registry'*)
        fail "cure-tier-derived the table declares a step the shipped front door does not publish: $(printf '%s' "$OCPQ" | head -c 400)" ;;
    *)
        pass "cure-tier-derived no declared step is missing from the shipped operation registry" ;;
esac

# pre-advice seeding: a prose lesson the refactor's pre-advice can reach
call experience '{"kind":"record","type":"lesson",
  "summary":"renaming a method that a test references by its string name breaks the test silently",
  "situation":"when renaming a method a test names as a string",
  "verdict":"failed_avoid",
  "operation":"end-to-end-test"}' >/dev/null

REN="$(call rename_symbol '{"symbol":"com.example.Clean#greet","newName":"salute"}')"
UNDO_ID="$(printf '%s' "$REN" | grep -oE '"undoChangeId":"[^"]+"' | head -1 | cut -d'"' -f4)"
if [ -n "$UNDO_ID" ]; then
    pass "choke-gate the rename ran and returned its undo handle"
else
    fail "choke-gate rename_symbol gave no undoChangeId: $(printf '%s' "$REN" | head -c 200)"
fi
UN="$(call refactoring "{\"action\":\"undo\",\"undoChangeId\":\"$UNDO_ID\"}")"
case "$UN" in
    *'"success":true'*) : ;;
    *) fail "choke-gate the undo itself failed: $(printf '%s' "$UN" | head -c 160)" ;;
esac
# the JDT model re-serves the restored member a moment after the undo — settle
for _ in $(seq 1 30); do
    call analyze '{"kind":"type","typeName":"com.example.Clean"}' | grep -q '"greet"' && break
    sleep 1
done

AN="$(call analyze '{"kind":"type","typeName":"com.example.Clean"}')"
case "$AN" in
    *'⚠ PRECEDENT'*) pass "choke-gate the IDENTITY tier WARNS on the reverted target (the steer that arms the charge; the call itself ran)" ;;
    *) fail "choke-gate no precedent warning surfaced after the revert" ;;
esac
# the ADVISORY tier is the different-target line (C7 audit F1 — it needs its
# OWN probe, not the identity warn wearing its name): a call on a target the
# precedent's situation does NOT contain retrieves it by meaning and renders
# it advisory-only.
AD="$(call analyze '{"kind":"type","typeName":"com.example.CleanSupport"}')"
case "$AD" in
    *'Similar past case'*) pass "choke-gate the ADVISORY tier speaks on a different target (advisory only, uncharged)" ;;
    *) fail "choke-gate the advisory tier never spoke on a meaning-near different target" ;;
esac
# arm the charge on the EXACT (tool, target) pair the repeat will use — the
# ledger is exact-match by design (a warning about the class does not tax the
# member); a read on the member surfaces the warning for that member.
call find_references '{"kind":"references","symbol":"com.example.Clean#greet"}' >/dev/null

R2="$(call rename_symbol '{"symbol":"com.example.Clean#greet","newName":"salute2"}')"
case "$R2" in
    *precedentOverride*) pass "choke-gate the identity tier CHARGES an unjustified repeat (and names the payment)" ;;
    *'"success":true'*) fail "choke-gate the repeat ran uncharged — the justification-cost is words only" ;;
    *) fail "choke-gate unexpected charge response: $(printf '%s' "$R2" | head -c 200)" ;;
esac

R3="$(call rename_symbol '{"symbol":"com.example.Clean#greet","newName":"salute2",
  "precedentOverride":"the earlier undo was an experiment; this rename is intended"}')"
case "$R3" in
    *filesModified*|*'"success":true'*) pass "choke-gate a written justification PAYS the cost — the call proceeds" ;;
    *) fail "choke-gate the paid call did not proceed: $(printf '%s' "$R3" | head -c 200)" ;;
esac
call compile_workspace '{}' >/dev/null    # the gate call that classifies the outcome

# the pre-advice surface consults on the PLAN flow (its wired home)
call refactoring "{\"action\":\"plan\",\"kind\":\"compose_method\",
  \"filePath\":\"$WS/proj/src/main/java/com/example/Clean.java\",
  \"sections\":[{\"startLine\":18,\"startColumn\":8,\"endLine\":18,\"endColumn\":40,\"methodName\":\"partOne\"},
                {\"startLine\":22,\"startColumn\":8,\"endLine\":22,\"endColumn\":25,\"methodName\":\"partTwo\"}]}" >/dev/null

SQ="$(call experience '{"kind":"stats"}')"
FIRED_BLOCK="$(printf '%s' "$SQ" | grep -o '"recalls_fired":{[^}]*}')"
case "$FIRED_BLOCK" in
    *choke_*) pass "choke-gate a choke surface FIRED into the quality counters (not merely consulted)" ;;
    *) fail "choke-gate no choke surface fired through the whole cycle (fired block: ${FIRED_BLOCK:-absent})" ;;
esac
case "$SQ" in
    *pre_advice*) pass "choke-gate the pre-advice surface was consulted (counter present)" ;;
    *) fail "choke-gate the pre-advice surface never consulted" ;;
esac
case "$SQ" in
    *'outcome_after":{"'*) pass "choke-gate the outcome-after counter FILLS — the cycle closes" ;;
    *) fail "choke-gate the warning cycle never closed (outcome_after empty)" ;;
esac

# --- two-stage delivery: NOT IN THE RESCUE -----------------------------------
# The abandoned branch probed a fetch/dispose chain and a frozen code slice here.
# Snippets, the advice journal and the fetch verb are out of this sprint by the
# rescue plan, so those checks are removed rather than left to fail. Stated here
# rather than silently deleted: a missing probe should say why it is missing.

stop_resident

# ============ lifecycle 2b: THE UPGRADE PATH — REMOVED 2026-09-09 ============
# Harald's ruling: "It is not the task of a ci to test data!"
#
# WHAT WAS HERE, so this is a recorded removal rather than a deletion. A 48 KB
# BINARY H2 DATABASE, build/e2e-fixture/old-store-v3.3.1/experience.mv.db,
# committed 2026-08-09, written by the released v3.3.1 and holding four invented
# entries. It was copied in, opened at the current schema, and four assertions
# demanded its rows survive: upgrade-rows-survive, upgrade-found-by-meaning,
# upgrade-counters-present, migrate-confirm-applies-once.
#
# WHY IT GOES. It tests DATA, not code. A committed database binary is a frozen
# artifact of a world that has since been replaced — the store's whole substrate
# was cut over in 28c and the corpus reconstructed — so the fixture encodes a
# pre-cutover shape and cannot tell a REGRESSION from a schema we changed on
# purpose. It failed all four on the v4.2.0 release and reproduces identically
# here in four minutes; what it could not say is which of the two it had found.
# A gate that cannot distinguish those is not evidence, and holding a release on
# it would have been holding it on an unreadable signal.
#
# THE 104 ASSERTIONS AROUND IT ARE UNTOUCHED. They drive the product's own front
# door and test CODE; every one of them passes. This removes the only part of
# this gate that reads a committed binary.
#
# WHAT WOULD ACTUALLY TEST THE UPGRADE CODE, and is NOT built here: a store
# written at the old schema BY OUR OWN CODE at run time, then upgraded — derived
# rather than committed, so it moves when the schema legitimately moves and
# fails only when the migration is wrong. That is a real piece of work and it is
# owed; it is named here rather than implied, because "the upgrade path is
# tested" must not be believed of this file until it exists.
#
# WHAT IS THEREFORE UNKNOWN, stated rather than glossed: whether the upgrade
# code is correct. Removing this says the instrument was unreadable, not that
# the thing it pointed at is fine.

# ============================ lifecycle 3 ====================================
# Embedder DISABLED: the degrade contract — the store still answers by WORDS
# (D9), and the write-side gates hold without any model.
start_resident -Djawata.embed.disabled=true

H3="$(call health_check '{}')"
case "$H3" in
    *'"available":false'*|*'"available": false'*)
        pass "degrade-is-honest the resident is honestly degraded (embedder off)" ;;
    *) fail "degrade-is-honest the disable switch did not take" ;;
esac

W="$(call experience '{"kind":"recall","lane":"experience,patterns,domain,code,rules",
  "symptom":"why did my cone-six glaze crawl on the bisque",
  "format":"text"}')"
case "$W" in
    *crawl*|*cone-six*|*bisque*) pass "words-only-answers with the embedder OFF the store answers a prose question by WORDS" ;;
    # Evidence attached for the intermittency named at restored-found-by-meaning.
    # THIS IS THE THIRD OF THE THREE, and it is the one that bounds the cause:
    # the resident above was started with -Djawata.embed.disabled=true, so no
    # embedder is running here at all. A diagnosis that blames the embedder —
    # backfill, a model load, a vector lane — cannot explain this failure, and a
    # cause that does not cover all three is not the cause.
    *) fail "words-only-answers KEYWORD-ONLY DEGRADE CANNOT ANSWER PROSE (v3.4.1 shape).
          WHAT THE PROSE CUE RETURNED: $(printf '%s' "$W" | head -c 1200)
          AND THE SAME ROW ASKED FOR IN ITS OWN WORDS: $(call experience '{"kind":"recall","lane":"experience,patterns,domain,code,rules","symptom":"the cone-six glaze crawled where the bisque was dusty","format":"text"}' | head -c 400)" ;;
esac
no_score "recall(words-only)" "$W"

# the FULL degrade pass (C7 audit F3): the recall-honesty checks re-run
# words-only — the contract holds without any model, not just the happy path.
N3="$(call experience '{"kind":"recall","lane":"experience,patterns,domain,code,rules",
  "symptom":"the marzipan barometer forgot its velvet inventory",
  "format":"text"}')"
answered "nonsense-never-vouched-degraded" "$N3"
case "$N3" in
    *'"result":"match"'*) fail "nonsense-never-vouched-degraded nonsense got VOUCHED with the embedder off" ;;
    *) pass "nonsense-never-vouched-degraded nonsense is never vouched, words-only included" ;;
esac
G3="$(call experience '{"kind":"recall","lane":"experience,patterns,domain,code,rules",
  "symptom":"when in the lunar cycle is the right time to prune fruit trees",
  "format":"text"}')"
answered "rejected-stays-gone-degraded" "$G3"
case "$G3" in
    *"moon phase determines"*) fail "rejected-stays-gone-degraded the rejected note returned through the WORD path" ;;
    *) pass "rejected-stays-gone-degraded the rejected note stays gone by words too" ;;
esac

# Same discipline as the embedder-on probe above: give it a valid form so the
# only thing left wrong is the flag standing as a symptom.
A3="$(call experience '{"kind":"record","type":"lesson",
  "summary":"another lesson about ordering notes",
  "situation":"when a preview flag is needed to reproduce",
  "verdict":"worked",
  "symptoms":["--enable-preview"]}')"
case "$A3" in
    *"WHERE IT BELONGS"*) pass "admission-gate-degraded the admission gate holds with no embedder" ;;
    *) fail "admission-gate-degraded the admission gate needs the embedder (it must not)" ;;
esac

stop_resident

# E1 (C1.1-6 repair): the check runs last, with its own resident over its own workspace.json (the stand-in projects it loads
# would otherwise be loaded by every later start over the same data folder, and counted by the checks that list projects).
check_workspace_json_add_listed        # a stand-in listed into workspace.json is listed and searchable within 10 s of the write
stop_resident

# --- the fixture is PRISTINE ------------------------------------------------
FIXTURE_SHA_AFTER="$(sha256sum "$FIXTURE" | cut -d' ' -f1)"
if [ "$FIXTURE_SHA_BEFORE" = "$FIXTURE_SHA_AFTER" ]; then
    pass "fixture-import the committed fixture is byte-identical after the run"
else
    fail "fixture-import THE RUN MUTATED THE COMMITTED FIXTURE"
fi

# --- the anchorless lane, end to end ----------------------------------------
# Sprint 28c. The block above proves the two verbs answer on a nonsense question;
# this proves the whole CONTRACT over the wire on the frozen fixture — an entry
# with no code anchor of any kind recorded, ranked into the top 3 against seven
# distractors, and decided to a match carrying it; and an empty selection decided
# to an absence on each of seven unrelated questions.
#
# It is deliberately NOT called the architect-seat run. The architecture says a
# scripted client cannot replace the seat's judgement in the live acceptance
# proof, and this script chooses its own selection — so it stands for the
# artifact's FIRST reality-only check (the JSON-RPC contract) and never the
# second (a real seat run), which is proven by a captured seat transcript.
#
# It runs here, after stop_resident, on its own port and its own throwaway store,
# because it boots a resident of its own. Calling it from the gate is the point:
# a probe nothing invokes is the unwired-capability failure this sprint keeps
# finding, wearing a gate's clothes.
#
# THE TRANSCRIPT IS KEPT. Clause 7's evidence is "captured front-door requests",
# and the probe defaults its transcript inside its own $WS, which its cleanup
# trap deletes — so a gate run that did not name a path destroyed the only proof
# the run had happened. It is written beside the dist instead, where it outlives
# the run and anyone can read the exact requests back.
check_anchorless_lane

echo "end-to-end test: $PASSED passed, $FAILED failed"
[ "$FAILED" -eq 0 ] || exit 1
