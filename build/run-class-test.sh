#!/usr/bin/env bash
# Self-test for build/run-class.sh. Drives the REAL script (RUN_CLASS_SCRIPT, default run-class.sh
# next to this file) over a scratch source root and a scratch dist, with a stand-in `java` put at
# the front of PATH. The stand-in records its own arguments and the class list it was given, so the
# cases read what the script would have started, not a copy of what the script is meant to do.
#
# It exists because a single-class run on the in-framework runner runs the LAST BUILT dist and
# never checked it: on 2026-12-09 a tester got a class as unloadable on a dist built before that
# class existed. run-class.sh refuses a stale dist through build/dist-freshness.sh, and this test
# pins that refusal. No copy of the freshness rule lives here.
#
# Usage: run-class-test.sh [--quiet]
set -uo pipefail
HERE="$(cd "$(dirname "$0")" && pwd)"
RUN_CLASS_SCRIPT="${RUN_CLASS_SCRIPT:-$HERE/run-class.sh}"
QUIET=0; [ "${1:-}" = "--quiet" ] && QUIET=1
FAILURES=0
CLASS="org.jawata.mcp.tools.HireToolPublishesItsStepsRuleTest"
say() { [ "$QUIET" -eq 1 ] || echo "$@"; }
check() {   # check <name> <condition-result: 0 = holds>
    if [ "$2" = "0" ]; then say "  ok   $1"
    else echo "  FAIL $1"; FAILURES=$((FAILURES + 1)); fi
}

R="$(mktemp -d)"
trap 'rm -rf "$R"' EXIT
say "run-class self-test:"

# The stand-in java: writes one marker file with its own arguments, one per line, and copies the
# class list named by its -Djawata.test.classlist= argument beside it. It exits 0.
mkdir -p "$R/bin"
cat > "$R/bin/java" <<'EOF'
#!/usr/bin/env bash
classlist=""
for arg in "$@"; do
    case "$arg" in -Djawata.test.classlist=*) classlist="${arg#-Djawata.test.classlist=}" ;; esac
done
printf '%s\n' "$@" > "$RUN_CLASS_TEST_MARKER"
[ -n "$classlist" ] && cp "$classlist" "$RUN_CLASS_TEST_MARKER.classlist"
exit 0
EOF
chmod +x "$R/bin/java"

# scenario <name> <dist-jar-date>: a scratch dist holding one of OUR artifacts, dated as given,
# and an empty scratch source root. The caller creates the source files.
scenario() {
    mkdir -p "$R/$1/root/src" "$R/$1/dist/bundles"
    : > "$R/$1/dist/bundles/org.jawata.fake-1.0.jar"
    touch -d "$2" "$R/$1/dist/bundles/org.jawata.fake-1.0.jar"
    : > "$R/$1/dist/jawata.jar"
}

# run_case <name> <class>: runs the real script with the stand-in java. Sets RC and RC_OUT.
run_case() {
    RC_OUT=$(PATH="$R/bin:$PATH" RUN_CLASS_TEST_MARKER="$R/$1/marker" \
        RUN_CLASS_ROOT="$R/$1/root" RUN_CLASS_DIST="$R/$1/dist" RUN_CLASS_FIXTURES="$R/$1/fixtures" \
        bash "$RUN_CLASS_SCRIPT" "$2" 2>&1)
    RC=$?
}

# (1) a source file newer than the dist is refused: exit 2, the FATAL text, and java never called.
scenario a '2020-01-01 00:00:00'
: > "$R/a/root/src/Changed.java"
run_case a "$CLASS"
[ "$RC" -eq 2 ]; check "(1) a source newer than the dist exits 2" "$?"
printf '%s\n' "$RC_OUT" | grep -qF 'FATAL: the dist is OLDER than the source'; check "(1) its output carries the FATAL text" "$?"
[ ! -e "$R/a/marker" ]; check "(1) the stand-in java was never called" "$?"

# (2) a dist newer than every source starts the runner: exit 0, java called with -jar <dist jawata.jar>,
# -runTests, and a class list file holding exactly the one class name given.
scenario b '2030-01-01 00:00:00'
: > "$R/b/root/src/Old.java"; touch -d '2020-01-01 00:00:00' "$R/b/root/src/Old.java"
run_case b "$CLASS"
[ "$RC" -eq 0 ]; check "(2) a dist newer than every source exits 0" "$?"
M="$R/b/marker"
[ -e "$M" ]; check "(2) the stand-in java was called" "$?"
[ "$(grep -A1 -x -- '-jar' "$M" 2>/dev/null | sed -n 2p)" = "$R/b/dist/jawata.jar" ]; check "(2) -jar is followed by the dist's jawata.jar" "$?"
grep -qx -- '-runTests' "$M" 2>/dev/null; check "(2) -runTests is passed" "$?"
[ "$(cat "$M.classlist" 2>/dev/null)" = "$CLASS" ]; check "(2) the class list file holds exactly the one class name" "$?"

if [ "$FAILURES" -ne 0 ]; then
    echo "run-class self-test: $FAILURES case(s) FAILED — run-class.sh does not refuse a stale dist or does not start the runner as written."
    exit 1
fi
say "run-class self-test: all cases pass"
exit 0
