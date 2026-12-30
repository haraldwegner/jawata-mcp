#!/usr/bin/env bash
# Self-test for build/suite-env.sh (R1.3 gate 2, cause A) and for the text of build/release-gate.sh that calls it.
# jawata_suite_env names the suite's studio folder; it finds ninja and cmake in the system folders, in the folder named by
# JAWATA_TEST_TOOLS, or on the search path, and links the tools found only on the search path into a folder it makes.
# Each case runs the function in a clean environment (env -i) with scratch folders under /tmp; no suite, no build and no
# test class is run here. The gate-text cases read the file named by JAWATA_SUITE_ENV_TEST_GATE (default: the repository's
# build/release-gate.sh). The last line is "<n> ok, <m> failed".
set -u
HERE="$(cd "$(dirname "$0")" && pwd)"
R="$(mktemp -d /tmp/suite-env-test.XXXXXX)"
cleanup() {
    if [ -f "$R/mades" ]; then while read -r m; do rm -rf "$m"; done < "$R/mades"; fi
    rm -rf "$R"
}
trap cleanup EXIT
GATE="${JAWATA_SUITE_ENV_TEST_GATE:-$HERE/release-gate.sh}"
PASSES=0
FAILS=0
TAIL="or on the PATH of this shell: install it (for example sudo apt install ninja-build or cmake) or put it in a folder and set JAWATA_TEST_TOOLS to that folder"

check() {   # check <name> <0 = holds>
    if [ "$2" = "0" ]; then echo "  ok   $1"; PASSES=$((PASSES + 1))
    else echo "  FAIL $1"; FAILS=$((FAILS + 1)); fi
}
exe() { printf '#!/bin/sh\n' > "$1"; chmod +x "$1"; }        # a stand-in executable tool
noexe() { printf '#!/bin/sh\n' > "$1"; chmod -x "$1"; }      # a stand-in file that is not executable
run_fn() {   # run_fn <root> <VAR=value>...: runs jawata_suite_env in a clean environment.
    # Sets OUT (all output), FINAL (its last line), RC (its return code), ST (JAWATA_STUDIO after it),
    # TL (JAWATA_TEST_TOOLS after it, UNSET when unset) and MA (JAWATA_SUITE_ENV_MADE, UNSET when unset).
    local root="$1"; shift
    OUT="$(env -i PATH=/usr/bin:/bin "$@" bash -c 'source "$1"; jawata_suite_env "$2"; echo "RC=$? STUDIO=${JAWATA_STUDIO-UNSET} TOOLS=${JAWATA_TEST_TOOLS-UNSET} MADE=${JAWATA_SUITE_ENV_MADE-UNSET}"' _ "$HERE/suite-env.sh" "$root" 2>&1)"
    FINAL="$(printf '%s\n' "$OUT" | tail -1)"
    RC="${FINAL#RC=}"; RC="${RC%% *}"
    ST="${FINAL#*STUDIO=}"; ST="${ST% TOOLS=*}"
    TL="${FINAL#*TOOLS=}"; TL="${TL% MADE=*}"
    MA="${FINAL##*MADE=}"
    if [ "$MA" != UNSET ]; then echo "$MA" >> "$R/mades"; fi
}
has() { printf '%s\n' "$OUT" | grep -qF -- "$1"; }   # has <text>: the output holds the text on a line

mkdir -p "$R/studio-ok/seats" "$R/empty"
echo "suite-env self-test:"

# (1) JAWATA_STUDIO unset and <root>/../jawata-studio holds a seats folder: returns 0 and exports that folder.
mkdir -p "$R/c1/root" "$R/c1/jawata-studio/seats" "$R/c1/sys"; exe "$R/c1/sys/ninja"; exe "$R/c1/sys/cmake"
run_fn "$R/c1/root" JAWATA_SUITE_ENV_SYSTEM_DIRS="$R/c1/sys" JAWATA_SUITE_ENV_PATH="$R/empty"
c=1; [ "$RC" = 0 ] && [ "$ST" -ef "$R/c1/jawata-studio" ] && c=0
check "(1) studio defaults to <root>/../jawata-studio, returns 0 and exports it as JAWATA_STUDIO" "$c"

# (2) JAWATA_STUDIO names a folder without a seats folder: returns 1 and the line names that folder and JAWATA_STUDIO.
mkdir -p "$R/c2/root" "$R/c2/nostudio"
run_fn "$R/c2/root" JAWATA_STUDIO="$R/c2/nostudio" JAWATA_SUITE_ENV_SYSTEM_DIRS="$R/c2/root" JAWATA_SUITE_ENV_PATH="$R/empty"
c=1; [ "$RC" = 1 ] && has "suite-env: the studio checkout $R/c2/nostudio holds no seats folder: set JAWATA_STUDIO" && c=0
check "(2) a studio folder without seats: returns 1 and names the folder and JAWATA_STUDIO" "$c"

# (3) ninja and cmake executable only in JAWATA_TEST_TOOLS: returns 0, the success line names both paths, and no folder is made.
mkdir -p "$R/c3/tools" "$R/c3/sys"; exe "$R/c3/tools/ninja"; exe "$R/c3/tools/cmake"
run_fn "$R/c3/root" JAWATA_STUDIO="$R/studio-ok" JAWATA_TEST_TOOLS="$R/c3/tools" JAWATA_SUITE_ENV_SYSTEM_DIRS="$R/c3/sys" JAWATA_SUITE_ENV_PATH="$R/empty"
c=1; [ "$RC" = 0 ] && has "ninja=$R/c3/tools/ninja" && has "cmake=$R/c3/tools/cmake" && [ "$MA" = UNSET ] && c=0
check "(3) ninja and cmake only in JAWATA_TEST_TOOLS: returns 0, the line names both paths, makes no folder" "$c"

# (4) ninja and cmake executable only in a system folder, JAWATA_TEST_TOOLS unset: returns 0, JAWATA_TEST_TOOLS stays unset, no folder is made.
mkdir -p "$R/c4/sys"; exe "$R/c4/sys/ninja"; exe "$R/c4/sys/cmake"
run_fn "$R/c4/root" JAWATA_STUDIO="$R/studio-ok" JAWATA_SUITE_ENV_SYSTEM_DIRS="$R/c4/sys" JAWATA_SUITE_ENV_PATH="$R/empty"
c=1; [ "$RC" = 0 ] && [ "$TL" = UNSET ] && [ "$MA" = UNSET ] && c=0
check "(4) ninja and cmake in a system folder: returns 0, JAWATA_TEST_TOOLS stays unset, makes no folder" "$c"

# (5) ninja found nowhere (the search path is empty): returns 1 and the line names ninja, the system folders, JAWATA_TEST_TOOLS and how to install it.
mkdir -p "$R/c5/sys"; exe "$R/c5/sys/cmake"
run_fn "$R/c5/root" JAWATA_STUDIO="$R/studio-ok" JAWATA_SUITE_ENV_SYSTEM_DIRS="$R/c5/sys" JAWATA_SUITE_ENV_PATH="$R/empty"
c=1; [ "$RC" = 1 ] && has "suite-env: ninja was not found in $R/c5/sys, in JAWATA_TEST_TOOLS (unset) $TAIL" && c=0
check "(5) ninja found nowhere: returns 1 and the line names ninja, the folders, JAWATA_TEST_TOOLS and how to install it" "$c"

# (6) cmake found nowhere (the search path is empty): returns 1 and the line names cmake.
mkdir -p "$R/c6/sys"; exe "$R/c6/sys/ninja"
run_fn "$R/c6/root" JAWATA_STUDIO="$R/studio-ok" JAWATA_SUITE_ENV_SYSTEM_DIRS="$R/c6/sys" JAWATA_SUITE_ENV_PATH="$R/empty"
c=1; [ "$RC" = 1 ] && has "suite-env: cmake was not found in $R/c6/sys, in JAWATA_TEST_TOOLS (unset) $TAIL" && c=0
check "(6) cmake found nowhere: returns 1 and the line names cmake, the folders, JAWATA_TEST_TOOLS and how to install it" "$c"

# (7) JAWATA_TEST_TOOLS names a folder that does not exist, ninja found nowhere: returns 1 and the line names that folder.
mkdir -p "$R/c7/sys"; exe "$R/c7/sys/cmake"
run_fn "$R/c7/root" JAWATA_STUDIO="$R/studio-ok" JAWATA_TEST_TOOLS="$R/c7/no-such" JAWATA_SUITE_ENV_SYSTEM_DIRS="$R/c7/sys" JAWATA_SUITE_ENV_PATH="$R/empty"
c=1; [ "$RC" = 1 ] && has "suite-env: ninja was not found in $R/c7/sys, in JAWATA_TEST_TOOLS ($R/c7/no-such) $TAIL" && c=0
check "(7) JAWATA_TEST_TOOLS naming a missing folder, ninja found nowhere: returns 1" "$c"

# (8) a file named ninja that is not executable in a system folder counts as missing: returns 1.
mkdir -p "$R/c8/sys"; noexe "$R/c8/sys/ninja"; exe "$R/c8/sys/cmake"
run_fn "$R/c8/root" JAWATA_STUDIO="$R/studio-ok" JAWATA_SUITE_ENV_SYSTEM_DIRS="$R/c8/sys" JAWATA_SUITE_ENV_PATH="$R/empty"
c=1; [ "$RC" = 1 ] && has "suite-env: ninja was not found in" && c=0
check "(8) a non-executable ninja in a system folder counts as missing: returns 1" "$c"

# (9) ninja and cmake executable only in the search-path folder, JAWATA_TEST_TOOLS unset: returns 0; JAWATA_TEST_TOOLS and
# JAWATA_SUITE_ENV_MADE name one new folder under /tmp whose ninja and cmake are links to the stand-in files; the line names them.
mkdir -p "$R/c9/path" "$R/c9/sys"; exe "$R/c9/path/ninja"; exe "$R/c9/path/cmake"
run_fn "$R/c9/root" JAWATA_STUDIO="$R/studio-ok" JAWATA_SUITE_ENV_SYSTEM_DIRS="$R/c9/sys" JAWATA_SUITE_ENV_PATH="$R/c9/path"
c=1; [ "$RC" = 0 ] && [[ "$MA" == /tmp/suite-tools.* ]] && [ -d "$MA" ] && [ "$TL" = "$MA" ] \
    && [ "$(readlink "$MA/ninja")" = "$R/c9/path/ninja" ] && [ "$(readlink "$MA/cmake")" = "$R/c9/path/cmake" ] \
    && has "ninja=$MA/ninja" && has "cmake=$MA/cmake" && c=0
check "(9) ninja and cmake only on the search path: returns 0, one made folder of links, named by JAWATA_TEST_TOOLS and the line" "$c"

# (10) ninja only in JAWATA_TEST_TOOLS, cmake only on the search path: returns 0 and the made folder holds links to both.
mkdir -p "$R/c10/tools" "$R/c10/path" "$R/c10/sys"; exe "$R/c10/tools/ninja"; exe "$R/c10/path/cmake"
run_fn "$R/c10/root" JAWATA_STUDIO="$R/studio-ok" JAWATA_TEST_TOOLS="$R/c10/tools" JAWATA_SUITE_ENV_SYSTEM_DIRS="$R/c10/sys" JAWATA_SUITE_ENV_PATH="$R/c10/path"
c=1; [ "$RC" = 0 ] && [[ "$MA" == /tmp/suite-tools.* ]] && [ "$TL" = "$MA" ] \
    && [ "$(readlink "$MA/ninja")" = "$R/c10/tools/ninja" ] && [ "$(readlink "$MA/cmake")" = "$R/c10/path/cmake" ] && c=0
check "(10) ninja in JAWATA_TEST_TOOLS and cmake on the search path: returns 0, the made folder links both" "$c"

# (11) a non-executable ninja on the search path counts as missing: returns 1.
mkdir -p "$R/c11/path" "$R/c11/sys"; noexe "$R/c11/path/ninja"; exe "$R/c11/path/cmake"
run_fn "$R/c11/root" JAWATA_STUDIO="$R/studio-ok" JAWATA_SUITE_ENV_SYSTEM_DIRS="$R/c11/sys" JAWATA_SUITE_ENV_PATH="$R/c11/path"
c=1; [ "$RC" = 1 ] && has "suite-env: ninja was not found in $R/c11/sys" && c=0
check "(11) a non-executable ninja on the search path counts as missing: returns 1" "$c"

# (12) a non-executable ninja in JAWATA_TEST_TOOLS counts as missing: returns 1 and the line names that folder.
mkdir -p "$R/c12/tools" "$R/c12/sys"; noexe "$R/c12/tools/ninja"; exe "$R/c12/sys/cmake"
run_fn "$R/c12/root" JAWATA_STUDIO="$R/studio-ok" JAWATA_TEST_TOOLS="$R/c12/tools" JAWATA_SUITE_ENV_SYSTEM_DIRS="$R/c12/sys" JAWATA_SUITE_ENV_PATH="$R/empty"
c=1; [ "$RC" = 1 ] && has "suite-env: ninja was not found in $R/c12/sys, in JAWATA_TEST_TOOLS ($R/c12/tools) $TAIL" && c=0
check "(12) a non-executable ninja in JAWATA_TEST_TOOLS counts as missing: returns 1" "$c"

# Gate text (the step that calls jawata_suite_env, the source line, the trap and the suite lines of the checked file).
L_CALL="$(grep -n 'jawata_suite_env "\$ROOT"' "$GATE" 2>/dev/null | head -1 | cut -d: -f1)"
L_SRC="$(grep -n 'source "\$ROOT/build/suite-env.sh"' "$GATE" 2>/dev/null | head -1 | cut -d: -f1)"
L_CLEAN="$(grep -n 'step "clean install of this version"' "$GATE" 2>/dev/null | head -1 | cut -d: -f1)"
L_SUITE="$(grep -n 'build/run-suite.sh' "$GATE" 2>/dev/null | head -1 | cut -d: -f1)"

# (G1) the step that calls jawata_suite_env stands before the clean install step and before the first suite line.
c=1; [ -n "$L_CALL" ] && [ -n "$L_CLEAN" ] && [ "$L_CALL" -lt "$L_CLEAN" ] && [ -n "$L_SUITE" ] && [ "$L_CALL" -lt "$L_SUITE" ] && c=0
check "(G1) the jawata_suite_env step stands before the clean install step and the suite lines" "$c"

# (G2) the checked file holds source "$ROOT/build/suite-env.sh" before that step.
c=1; [ -n "$L_SRC" ] && [ -n "$L_CALL" ] && [ "$L_SRC" -lt "$L_CALL" ] && c=0
check "(G2) the checked file sources build/suite-env.sh before the jawata_suite_env step" "$c"

# (G3) the checked file holds a trap that names JAWATA_SUITE_ENV_MADE.
c=1; grep -q '^trap .*JAWATA_SUITE_ENV_MADE' "$GATE" 2>/dev/null && c=0
check "(G3) the checked file holds a trap whose text names JAWATA_SUITE_ENV_MADE" "$c"

# (G4) the suite lines set neither JAWATA_TEST_TOOLS= nor JAWATA_STUDIO= by hand; they inherit what the function exported.
c=1; ! grep -n 'build/run-suite.sh' "$GATE" 2>/dev/null | grep -q 'JAWATA_TEST_TOOLS=\|JAWATA_STUDIO=' && c=0
check "(G4) the suite lines do not set JAWATA_TEST_TOOLS= or JAWATA_STUDIO= by hand" "$c"

echo "$PASSES ok, $FAILS failed"
[ "$FAILS" -eq 0 ]
