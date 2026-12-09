#!/usr/bin/env bash
# 28hb-161 — end the Gradle daemons a test run's fixtures started, and nothing else.
#
# A Gradle daemon a fixture's build starts outlives the suite: nothing ended it, so one ran on
# after the suite that started it (pid 1953419, tmpdir /tmp/jawata-suite-run.s7Unur).
# build/tmp-sweep.sh removes folders and never ends a process.
#
# THE SELECTION RULE. A process is selected when its command line (/proc/<pid>/cmdline, the
# arguments joined by spaces) contains GradleDaemon AND either its working folder
# (readlink /proc/<pid>/cwd) is the folder or under it, OR its environment holds the entry
# TMPDIR=<folder>. This script and its parents are never selected. Where /proc does not exist
# nothing is selected. See build/daemon-sweep-test.sh, which drives THIS script — no copy of the
# rule lives there.
#
# Usage:  daemon-sweep.sh list <folder>   prints the selected pids, one per line, nothing else
#         daemon-sweep.sh end  <folder>   TERM each, waits up to 5 s, KILL what is left; prints one
#                                         line only when it ended some
# Exit:   0 for list and end, always (a failure to end a process never changes the suite's exit
#         code); 2 = bad usage.
set -uo pipefail

MODE="${1:-}"; FOLDER="${2:-}"
case "$MODE" in
    list|end) ;;
    *) echo "usage: $(basename "$0") list|end <folder>" >&2; exit 2 ;;
esac
[ -n "$FOLDER" ] || { echo "usage: $(basename "$0") list|end <folder>" >&2; exit 2; }
# Canonical path when the folder exists, so a symlinked /tmp still matches what readlink reports.
if [ -d "$FOLDER" ]; then FOLDER="$(cd "$FOLDER" && pwd -P)"; fi

selected() {
    [ -d /proc/self ] || return 0
    local p pid cmd cwd
    for p in /proc/[0-9]*; do
        pid="${p#/proc/}"
        [ "$pid" = "$$" ] || [ "$pid" = "$PPID" ] && continue
        cmd="$(tr '\0' ' ' 2>/dev/null < "$p/cmdline")" || continue
        case "$cmd" in *GradleDaemon*) ;; *) continue ;; esac
        cwd="$(readlink "$p/cwd" 2>/dev/null)"
        if [ "$cwd" = "$FOLDER" ] || [[ "$cwd" == "$FOLDER"/* ]]; then
            echo "$pid"; continue
        fi
        if tr '\0' '\n' 2>/dev/null < "$p/environ" | grep -qxF "TMPDIR=$FOLDER"; then
            echo "$pid"
        fi
    done
}

# alive: running and not a zombie (a TERM-ed child that its parent has not reaped is gone).
alive() {
    kill -0 "$1" 2>/dev/null || return 1
    [ "$(sed 's/^.*) //' "/proc/$1/stat" 2>/dev/null | cut -d' ' -f1)" != "Z" ]
}

end_all() {
    local pid i left n=0 targets=""
    for pid in $(selected); do
        alive "$pid" || continue
        kill -TERM "$pid" 2>/dev/null
        targets="$targets $pid"; n=$((n + 1))
    done
    for i in $(seq 50); do
        left=0
        for pid in $targets; do alive "$pid" && left=1; done
        [ "$left" -eq 0 ] && break
        sleep 0.1
    done
    for pid in $targets; do
        alive "$pid" && kill -KILL "$pid" 2>/dev/null
    done
    if [ "$n" -gt 0 ]; then
        echo "ended $n Gradle daemon(s) whose working folder or TMPDIR is $FOLDER"
    fi
}

case "$MODE" in
    list) selected ;;
    end)  end_all ;;
esac
exit 0
