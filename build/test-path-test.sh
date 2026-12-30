#!/usr/bin/env bash
# Self-test for build/test-path.sh and for the four launchers that start the test JVM with it:
# build/run-class.sh, build/run-classlist.sh, build/run-suite.sh, build/container-marker-gate.sh.
# Main's order, word for word: "The engine's suite launcher runs every test with a search path of a
# stand-in folder under /tmp plus the system folders, never the user's local bin folders".
#
# The cases read what the test JVM was started with: a stand-in `java` put at the front of the
# caller's PATH records its own $PATH, and whether its first folder existed, so the cases read what
# the launcher did, not a copy of what it is meant to do. The two launchers that the suite and the
# gate use are not run here (the suite is not run by a developer); they are checked by reading.
#
# Usage: test-path-test.sh [--quiet]
set -uo pipefail
HERE="$(cd "$(dirname "$0")" && pwd)"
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
say "test-path self-test:"

# A caller home with the folders a developer really has: ~/.local/bin (with cursor-agent) and ~/.nvm.
HOME_FAKE="$R/home"
mkdir -p "$HOME_FAKE/.local/bin" "$HOME_FAKE/.nvm/versions/node/bin"
: > "$HOME_FAKE/.local/bin/cursor-agent"
CALLER_PATH="$R/bin:$HOME_FAKE/.local/bin:$HOME_FAKE/.nvm/versions/node/bin:/usr/bin:/bin"

# The stand-in java: writes its own $PATH to <marker>.path, and whether the first folder of that
# PATH existed when it ran to <marker>.first-exists. It exits 0.
mkdir -p "$R/bin"
cat > "$R/bin/java" <<'EOF'
#!/usr/bin/env bash
printf '%s' "$PATH" > "$TEST_PATH_MARKER.path"
printf '%s\n' "$@" > "$TEST_PATH_MARKER.args"
first="${PATH%%:*}"
if [ -d "$first" ]; then echo yes > "$TEST_PATH_MARKER.first-exists"; else echo no > "$TEST_PATH_MARKER.first-exists"; fi
if [ -x "$first/ninja" ]; then echo yes > "$TEST_PATH_MARKER.ninja-present"; else echo no > "$TEST_PATH_MARKER.ninja-present"; fi
exit 0
EOF
chmod +x "$R/bin/java"

# scenario <name>: a scratch dist newer than a scratch source root, so the freshness rule passes and
# the launcher reaches java.
scenario() {
    mkdir -p "$R/$1/root/src" "$R/$1/dist/bundles" "$R/$1/fixtures"
    : > "$R/$1/dist/bundles/org.jawata.fake-1.0.jar"
    touch -d '2030-01-01 00:00:00' "$R/$1/dist/bundles/org.jawata.fake-1.0.jar"
    : > "$R/$1/dist/jawata.jar"
    : > "$R/$1/root/src/Old.java"; touch -d '2020-01-01 00:00:00' "$R/$1/root/src/Old.java"
}

# launch <case> <launcher> <argument>: runs the real launcher with the stand-in java first on the
# caller's PATH. Sets RC (its exit status) and RC_OUT (its output).
launch() {
    RC_OUT=$(env PATH="$CALLER_PATH" HOME="$HOME_FAKE" TEST_PATH_MARKER="$R/$1/marker" \
        RUN_CLASS_ROOT="$R/$1/root" RUN_CLASS_DIST="$R/$1/dist" RUN_CLASS_FIXTURES="$R/$1/fixtures" \
        bash "$HERE/$2" "$3" 2>&1)
    RC=$?
}

# (1) jawata_test_path makes a folder under the parent named jawata-test-path.*, sets TEST_BIN to it,
# and sets TEST_PATH to exactly <TEST_BIN>:/usr/bin:/bin.
mkdir -p "$R/parent1"
OUT1="$(source "$HERE/test-path.sh" 2>/dev/null; jawata_test_path "$R/parent1"; printf '%s|%s' "${TEST_BIN:-}" "${TEST_PATH:-}")"
TB1="${OUT1%%|*}"; TP1="${OUT1#*|}"
c1=1
[ -d "$TB1" ] && [ "$(dirname "$TB1")" = "$R/parent1" ] && [[ "$(basename "$TB1")" == jawata-test-path.* ]] \
    && [ "$TP1" = "$TB1:/usr/bin:/bin" ] && c1=0
check "(1) jawata_test_path makes jawata-test-path.* under the parent, and TEST_PATH is <TEST_BIN>:/usr/bin:/bin" "$c1"

# (2) with a caller PATH and HOME holding .local/bin and .nvm, TEST_PATH holds no entry with .local or .nvm.
mkdir -p "$R/parent2"
OUT2="$(export HOME="$HOME_FAKE" PATH="$CALLER_PATH"; source "$HERE/test-path.sh" 2>/dev/null; jawata_test_path "$R/parent2"; printf '%s' "${TEST_PATH:-}")"
c2=1
case "$OUT2" in *.local*|*.nvm*) ;; *) [ -n "$OUT2" ] && c2=0 ;; esac
check "(2) TEST_PATH holds no entry containing .local or .nvm" "$c2"

# (3) run-class.sh: the stand-in java's PATH is <a jawata-test-path.* folder under /tmp>:/usr/bin:/bin,
# with no .local and no .nvm, and that folder existed when java ran.
scenario a3
launch a3 run-class.sh "$CLASS"
check "(3) run-class.sh returns the JVM's exit 0" "$RC"
REC3="$(cat "$R/a3/marker.path" 2>/dev/null)"
FIRST3="${REC3%%:*}"
c3=1
[[ "$FIRST3" == /tmp/jawata-test-path.* ]] && [ "${REC3#*:}" = "/usr/bin:/bin" ] && c3=0
check "(3) run-class.sh: java's PATH is <folder under /tmp named jawata-test-path.*>:/usr/bin:/bin" "$c3"
c3b=1
case "$REC3" in *.local*|*.nvm*) ;; *) [ -n "$REC3" ] && c3b=0 ;; esac
check "(3) run-class.sh: java's PATH holds no .local and no .nvm" "$c3b"
[ "$(cat "$R/a3/marker.first-exists" 2>/dev/null)" = "yes" ]; check "(3) run-class.sh: that folder existed when java ran" "$?"

# (4) after run-class.sh has returned, that folder no longer exists.
c4=1
[ -n "$FIRST3" ] && [ ! -e "$FIRST3" ] && c4=0
check "(4) run-class.sh: the folder is gone after it returns" "$c4"

# (5) run-classlist.sh: the same facts as (3) and (4), with a one-line class list file.
scenario a5
printf '%s\n' "$CLASS" > "$R/list5.txt"
launch a5 run-classlist.sh "$R/list5.txt"
check "(5) run-classlist.sh returns the JVM's exit 0" "$RC"
REC5="$(cat "$R/a5/marker.path" 2>/dev/null)"
FIRST5="${REC5%%:*}"
c5=1
[[ "$FIRST5" == /tmp/jawata-test-path.* ]] && [ "${REC5#*:}" = "/usr/bin:/bin" ] && c5=0
check "(5) run-classlist.sh: java's PATH is <folder under /tmp named jawata-test-path.*>:/usr/bin:/bin" "$c5"
c5b=1
case "$REC5" in *.local*|*.nvm*) ;; *) [ -n "$REC5" ] && c5b=0 ;; esac
check "(5) run-classlist.sh: java's PATH holds no .local and no .nvm" "$c5b"
[ "$(cat "$R/a5/marker.first-exists" 2>/dev/null)" = "yes" ]; check "(5) run-classlist.sh: that folder existed when java ran" "$?"
c5c=1
[ -n "$FIRST5" ] && [ ! -e "$FIRST5" ] && c5c=0
check "(5) run-classlist.sh: the folder is gone after it returns" "$c5c"

# (6) build/run-suite.sh and build/container-marker-gate.sh each source build/test-path.sh and start the
# test JVM through env PATH="$TEST_PATH" with an absolute java path ($JAVA_BIN), and keep -runTests.
# Checked by reading the two files: the suite itself is not run here.
for f in run-suite.sh container-marker-gate.sh; do
    grep -qF 'test-path.sh' "$HERE/$f"; check "(6) $f sources build/test-path.sh" "$?"
    grep -qF 'env PATH="$TEST_PATH" "$JAVA_BIN"' "$HERE/$f"; check "(6) $f starts the test JVM through env PATH=\"\$TEST_PATH\" and \"\$JAVA_BIN\"" "$?"
    grep -qF -- '-runTests' "$HERE/$f"; check "(6) $f still passes -runTests" "$?"
done

# (7) jawata_test_path also sets TEST_JVM_FLAGS to exactly -Djava.security.manager=allow.
OUT7="$(source "$HERE/test-path.sh" 2>/dev/null; jawata_test_path "$R"; printf '%s' "${TEST_JVM_FLAGS:-}")"
[ "$OUT7" = "-Djava.security.manager=allow" ]; check "(7) TEST_JVM_FLAGS is exactly -Djava.security.manager=allow" "$?"

# (8) the stand-in java of run-class.sh and run-classlist.sh gets -Djava.security.manager=allow before -jar.
for c in a3 a5; do
    ARGS="$R/$c/marker.args"
    FLAG_LINE="$(grep -nx -- '-Djava.security.manager=allow' "$ARGS" 2>/dev/null | head -1 | cut -d: -f1)"
    JAR_LINE="$(grep -nx -- '-jar' "$ARGS" 2>/dev/null | head -1 | cut -d: -f1)"
    c8=1
    [ -n "$FLAG_LINE" ] && [ -n "$JAR_LINE" ] && [ "$FLAG_LINE" -lt "$JAR_LINE" ] && c8=0
    check "(8) the java call of $c's launcher carries -Djava.security.manager=allow before -jar" "$c8"
done

# (9) run-suite.sh and container-marker-gate.sh put $TEST_JVM_FLAGS right after the absolute java path.
for f in run-suite.sh container-marker-gate.sh; do
    grep -qF '"$JAVA_BIN" $TEST_JVM_FLAGS' "$HERE/$f"; check "(9) $f carries \$TEST_JVM_FLAGS after \"\$JAVA_BIN\" on the -runTests start line" "$?"
done

# (10) with JAWATA_TEST_TOOLS naming a folder with an executable ninja and a non-executable notes.txt,
# TEST_BIN holds a symbolic link ninja that is executable and no notes.txt, and TEST_PATH is still
# exactly <TEST_BIN>:/usr/bin:/bin.
mkdir -p "$R/tools10" "$R/parent10"
: > "$R/tools10/ninja"; chmod +x "$R/tools10/ninja"; : > "$R/tools10/notes.txt"
OUT10="$(export JAWATA_TEST_TOOLS="$R/tools10"; source "$HERE/test-path.sh" 2>/dev/null; jawata_test_path "$R/parent10"; printf '%s|%s' "${TEST_BIN:-}" "${TEST_PATH:-}")"
TB10="${OUT10%%|*}"; TP10="${OUT10#*|}"
c10=1
[ -n "$TB10" ] && [ -L "$TB10/ninja" ] && [ -x "$TB10/ninja" ] && [ ! -e "$TB10/notes.txt" ] && [ "$TP10" = "$TB10:/usr/bin:/bin" ] && c10=0
check "(10) JAWATA_TEST_TOOLS links the executable ninja into TEST_BIN, not notes.txt, and TEST_PATH is <TEST_BIN>:/usr/bin:/bin" "$c10"

# (11) with JAWATA_TEST_TOOLS unset, or naming a folder that does not exist, TEST_BIN holds no entry.
mkdir -p "$R/parent11a" "$R/parent11b"
OUT11A="$(unset JAWATA_TEST_TOOLS; source "$HERE/test-path.sh" 2>/dev/null; jawata_test_path "$R/parent11a"; printf '%s' "${TEST_BIN:-}")"
OUT11B="$(export JAWATA_TEST_TOOLS="$R/no-such-tools"; source "$HERE/test-path.sh" 2>/dev/null; jawata_test_path "$R/parent11b"; printf '%s' "${TEST_BIN:-}")"
c11=1
[ -n "$OUT11A" ] && [ -z "$(ls -A "$OUT11A")" ] && [ -n "$OUT11B" ] && [ -z "$(ls -A "$OUT11B")" ] && c11=0
check "(11) with JAWATA_TEST_TOOLS unset or missing, TEST_BIN holds no entry" "$c11"

# (12) with JAWATA_STUDIO naming a folder that holds a seats folder, TEST_JVM_FLAGS is exactly
# -Djava.security.manager=allow -Djawata.studio=<that folder>.
mkdir -p "$R/studio12/seats" "$R/parent12"
OUT12="$(export JAWATA_STUDIO="$R/studio12"; source "$HERE/test-path.sh" 2>/dev/null; jawata_test_path "$R/parent12"; printf '%s' "${TEST_JVM_FLAGS:-}")"
c12=1
[ "$OUT12" = "-Djava.security.manager=allow -Djawata.studio=$R/studio12" ] && c12=0
check "(12) JAWATA_STUDIO with a seats folder: TEST_JVM_FLAGS is -Djava.security.manager=allow -Djawata.studio=<that folder>" "$c12"

# (13) with JAWATA_STUDIO unset, or naming a folder without a seats folder, TEST_JVM_FLAGS is exactly
# -Djava.security.manager=allow.
mkdir -p "$R/studio13" "$R/parent13a" "$R/parent13b"
OUT13A="$(unset JAWATA_STUDIO; source "$HERE/test-path.sh" 2>/dev/null; jawata_test_path "$R/parent13a"; printf '%s' "${TEST_JVM_FLAGS:-}")"
OUT13B="$(export JAWATA_STUDIO="$R/studio13"; source "$HERE/test-path.sh" 2>/dev/null; jawata_test_path "$R/parent13b"; printf '%s' "${TEST_JVM_FLAGS:-}")"
c13=1
[ "$OUT13A" = "-Djava.security.manager=allow" ] && [ "$OUT13B" = "-Djava.security.manager=allow" ] && c13=0
check "(13) without JAWATA_STUDIO or without a seats folder, TEST_JVM_FLAGS is exactly -Djava.security.manager=allow" "$c13"

# (14) run-class.sh started with JAWATA_TEST_TOOLS and JAWATA_STUDIO set hands java
# -Djawata.studio=<that folder> before -jar, and the first folder of java's PATH held an executable
# ninja when java ran.
mkdir -p "$R/studio14/seats" "$R/tools14"
: > "$R/tools14/ninja"; chmod +x "$R/tools14/ninja"
scenario a14
export JAWATA_TEST_TOOLS="$R/tools14" JAWATA_STUDIO="$R/studio14"
launch a14 run-class.sh "$CLASS"
unset JAWATA_TEST_TOOLS JAWATA_STUDIO
check "(14) run-class.sh returns the JVM's exit 0 with both variables set" "$RC"
F14="$(grep -nx -- "-Djawata.studio=$R/studio14" "$R/a14/marker.args" 2>/dev/null | head -1 | cut -d: -f1)"
J14="$(grep -nx -- '-jar' "$R/a14/marker.args" 2>/dev/null | head -1 | cut -d: -f1)"
c14=1
[ -n "$F14" ] && [ -n "$J14" ] && [ "$F14" -lt "$J14" ] && c14=0
check "(14) run-class.sh hands java -Djawata.studio=<that folder> before -jar" "$c14"
c14b=1
[ "$(cat "$R/a14/marker.ninja-present" 2>/dev/null)" = "yes" ] && c14b=0
check "(14) the first folder of java's PATH held an executable ninja when java ran" "$c14b"

# (15) JAWATA_TEST_PATH_FIRST, a colon-separated list of folders, puts its existing folders between
# TEST_BIN and the system folders, in the order given; a name that is no folder is left out.
mkdir -p "$R/a" "$R/b" "$R/parent15a" "$R/parent15b" "$R/parent15c"
OUT15A="$(export JAWATA_TEST_PATH_FIRST="$R/a:$R/missing:$R/b"; source "$HERE/test-path.sh" 2>/dev/null; jawata_test_path "$R/parent15a"; printf '%s|%s' "${TEST_BIN:-}" "${TEST_PATH:-}")"
TB15A="${OUT15A%%|*}"; TP15A="${OUT15A#*|}"
c15a=1
[ -n "$TB15A" ] && [ "$TP15A" = "$TB15A:$R/a:$R/b:/usr/bin:/bin" ] && c15a=0
check "(15) JAWATA_TEST_PATH_FIRST=<a>:<missing>:<b>: TEST_PATH is <TEST_BIN>:<a>:<b>:/usr/bin:/bin" "$c15a"
OUT15B="$(unset JAWATA_TEST_PATH_FIRST; source "$HERE/test-path.sh" 2>/dev/null; jawata_test_path "$R/parent15b"; printf '%s|%s' "${TEST_BIN:-}" "${TEST_PATH:-}")"
TB15B="${OUT15B%%|*}"; TP15B="${OUT15B#*|}"
c15b=1
[ -n "$TB15B" ] && [ "$TP15B" = "$TB15B:/usr/bin:/bin" ] && c15b=0
check "(15) JAWATA_TEST_PATH_FIRST unset: TEST_PATH is exactly <TEST_BIN>:/usr/bin:/bin" "$c15b"
OUT15C="$(export JAWATA_TEST_PATH_FIRST="$R/no-such-folder"; source "$HERE/test-path.sh" 2>/dev/null; jawata_test_path "$R/parent15c"; printf '%s|%s' "${TEST_BIN:-}" "${TEST_PATH:-}")"
TB15C="${OUT15C%%|*}"; TP15C="${OUT15C#*|}"
c15c=1
[ -n "$TB15C" ] && [ "$TP15C" = "$TB15C:/usr/bin:/bin" ] && c15c=0
check "(15) JAWATA_TEST_PATH_FIRST naming no folder: TEST_PATH is exactly <TEST_BIN>:/usr/bin:/bin" "$c15c"

if [ "$FAILURES" -ne 0 ]; then
    echo "test-path self-test: $FAILURES case(s) FAILED — the test JVM does not get the stand-in search path as ordered."
    exit 1
fi
say "test-path self-test: all cases pass"
exit 0
