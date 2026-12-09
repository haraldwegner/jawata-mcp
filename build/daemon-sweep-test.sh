#!/usr/bin/env bash
# Self-test for build/daemon-sweep.sh. Drives the REAL script over a scratch folder, with stand-in
# processes whose command line contains GradleDaemon — no copy of the selection rule lives here,
# or this would test the copy and not the sweep.
#
# It exists because the sweep ENDS processes. A Gradle daemon a fixture's build started outlived
# its suite (pid 1953419, tmpdir /tmp/jawata-suite-run.s7Unur), and nothing ended it. A sweep that
# ends the wrong process is worse than none, so each case of the selection rule is pinned here,
# and run-suite.sh runs this self-test before it trusts the script.
#
# Usage: daemon-sweep-test.sh [--quiet]
set -uo pipefail
SWEEP="$(cd "$(dirname "$0")" && pwd)/daemon-sweep.sh"
QUIET=0; [ "${1:-}" = "--quiet" ] && QUIET=1
FAILURES=0
STANDINS=""
say() { [ "$QUIET" -eq 1 ] || echo "$@"; }
check() {   # check <name> <condition-result: 0 = holds>
    if [ "$2" = "0" ]; then say "  ok   $1"
    else echo "  FAIL $1"; FAILURES=$((FAILURES + 1)); fi
}
alive() {   # alive <pid>: running and not a zombie
    kill -0 "$1" 2>/dev/null || return 1
    [ "$(sed 's/^.*) //' "/proc/$1/stat" 2>/dev/null | cut -d' ' -f1)" != "Z" ]
}
in_list() { printf '%s\n' "$LIST" | grep -qx "$1"; }

R="$(mktemp -d)"
trap 'for p in $STANDINS; do kill "$p" 2>/dev/null; done; rm -rf "$R"' EXIT
mkdir -p "$R/fixture" "$R/elsewhere" "$R/empty"
say "daemon-sweep self-test:"

# (1) a stand-in whose working folder is under the folder: a daemon the sweep must end.
( cd "$R/fixture" && exec -a GradleDaemonStandIn sleep 60 ) & P1=$!; STANDINS="$STANDINS $P1"
# (4) a plain sleep under the folder: not a daemon, must survive.
( cd "$R/fixture" && exec sleep 60 ) & P4=$!; STANDINS="$STANDINS $P4"
# (2) a daemon started elsewhere, with no TMPDIR entry for the folder: not ours, must survive.
( cd "$R/elsewhere" && exec -a GradleDaemonStandIn sleep 60 ) & P2=$!; STANDINS="$STANDINS $P2"
# (3) a daemon started elsewhere whose environment holds TMPDIR=<folder>: ours, must be ended.
( cd "$R/elsewhere" && export TMPDIR="$R/fixture" && exec -a GradleDaemonStandIn sleep 60 ) & P3=$!; STANDINS="$STANDINS $P3"
sleep 0.5

alive "$P1"; check "control: the working-folder daemon is alive before the sweep" "$?"
alive "$P4"; check "control: the plain sleep is alive before the sweep" "$?"

LIST="$("$SWEEP" list "$R/fixture")"
in_list "$P1";  check "(1) list selects a daemon whose working folder is under the folder" "$?"
in_list "$P3";  check "(3) list selects a daemon whose TMPDIR is the folder" "$?"
in_list "$P2";  [ "$?" -ne 0 ]; check "(2) list does NOT select a daemon started elsewhere with no TMPDIR entry" "$?"
in_list "$P4";  [ "$?" -ne 0 ]; check "(4) list does NOT select a process whose command line lacks GradleDaemon" "$?"

END_OUT="$("$SWEEP" end "$R/fixture")"; END_RC=$?
say "  $END_OUT"
[ "$END_RC" -eq 0 ]; check "end exits 0" "$?"
printf '%s\n' "$END_OUT" | grep -qxF "ended 2 Gradle daemon(s) whose working folder or TMPDIR is $R/fixture"; check "end reports the two daemons it ended" "$?"
alive "$P1"; [ "$?" -ne 0 ]; check "(1) the working-folder daemon is gone after end" "$?"
alive "$P3"; [ "$?" -ne 0 ]; check "(3) the TMPDIR daemon is gone after end" "$?"
alive "$P2"; check "(2) the daemon started elsewhere is still alive after end of the folder" "$?"
alive "$P4"; check "(4) the plain sleep survives end" "$?"

NOMATCH="$("$SWEEP" end "$R/empty")"; NM_RC=$?
[ -z "$NOMATCH" ] && [ "$NM_RC" -eq 0 ]; check "(5) end on a folder with no match prints nothing and exits 0" "$?"

"$SWEEP" >/dev/null 2>&1; [ "$?" -eq 2 ]; check "(6) no argument exits 2" "$?"
"$SWEEP" frob "$R/fixture" >/dev/null 2>&1; [ "$?" -eq 2 ]; check "(6) an unknown mode exits 2" "$?"

if [ "$FAILURES" -ne 0 ]; then
    echo "daemon-sweep self-test: $FAILURES case(s) FAILED — the sweep is not safe to run."
    exit 1
fi
say "daemon-sweep self-test: all cases pass"
exit 0
