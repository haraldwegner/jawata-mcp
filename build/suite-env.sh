# Sourced by build/release-gate.sh (R1.3 gate 2, cause A). It defines jawata_suite_env, which names the suite's environment
# before the suite starts: JAWATA_STUDIO (a studio checkout holding a seats folder), and the tools ninja and cmake, which the
# C++ tests need. The test JVM's search path (build/test-path.sh) reads one folder for the tools, so the function finds each
# tool in the system folders, in the folder named by JAWATA_TEST_TOOLS, or on the search path of this shell. A tool found only
# on the search path is linked into a folder the function makes under /tmp, together with the executable files of
# JAWATA_TEST_TOOLS, and JAWATA_TEST_TOOLS is exported as that folder. It prints one line and returns 0 or 1; it never exits
# the calling shell.
#
# jawata_suite_env [<repository root>]: the root is the argument, else the folder above the folder of this file.
#   JAWATA_SUITE_ENV_SYSTEM_DIRS  the system folders (default "/usr/bin /bin"; only the self-test sets it)
#   JAWATA_SUITE_ENV_PATH         the search path (default: the caller's PATH; only the self-test sets it)
#   JAWATA_SUITE_ENV_MADE         exported when the function made a folder: the folder, so the gate can remove it

# _suite_env_find <tool> <folders>: prints the path of the first executable regular file <tool> in the space-separated
# folders; returns 1 when there is none.
_suite_env_find() {
    local tool="$1" dir
    for dir in $2; do
        if [ -f "$dir/$tool" ] && [ -x "$dir/$tool" ]; then
            printf '%s' "$dir/$tool"
            return 0
        fi
    done
    return 1
}

jawata_suite_env() {
    local root studio sysdirs dirs pathdirs tool found ninja_path="" cmake_path="" linked="" made=""
    if [ -n "${1:-}" ]; then
        root="$1"
    else
        root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
    fi

    studio="${JAWATA_STUDIO:-$root/../jawata-studio}"
    if [ ! -d "$studio/seats" ]; then
        echo "suite-env: the studio checkout $studio holds no seats folder: set JAWATA_STUDIO"
        return 1
    fi
    export JAWATA_STUDIO="$studio"

    sysdirs="${JAWATA_SUITE_ENV_SYSTEM_DIRS:-/usr/bin /bin}"
    dirs="$sysdirs"
    [ -d "${JAWATA_TEST_TOOLS:-}" ] && dirs="$dirs $JAWATA_TEST_TOOLS"
    pathdirs="${JAWATA_SUITE_ENV_PATH:-$PATH}"
    pathdirs="${pathdirs//:/ }"

    for tool in ninja cmake; do
        if found="$(_suite_env_find "$tool" "$dirs")"; then
            :
        elif found="$(_suite_env_find "$tool" "$pathdirs")"; then
            linked="$linked $tool"
        else
            echo "suite-env: $tool was not found in $sysdirs, in JAWATA_TEST_TOOLS (${JAWATA_TEST_TOOLS:-unset}) or on the PATH of this shell: install it (for example sudo apt install ninja-build or cmake) or put it in a folder and set JAWATA_TEST_TOOLS to that folder"
            return 1
        fi
        if [ "$tool" = ninja ]; then ninja_path="$found"; else cmake_path="$found"; fi
    done

    if [ -n "$linked" ]; then
        made="$(mktemp -d /tmp/suite-tools.XXXXXX)" || return 1
        for tool in $linked; do
            if [ "$tool" = ninja ]; then ln -s "$ninja_path" "$made/ninja"; ninja_path="$made/ninja"
            else ln -s "$cmake_path" "$made/cmake"; cmake_path="$made/cmake"; fi
        done
        if [ -d "${JAWATA_TEST_TOOLS:-}" ]; then
            for found in "$JAWATA_TEST_TOOLS"/*; do
                if [ -f "$found" ] && [ -x "$found" ]; then ln -sf "$found" "$made/$(basename "$found")"; fi
            done
        fi
        export JAWATA_TEST_TOOLS="$made"
        export JAWATA_SUITE_ENV_MADE="$made"
    fi

    echo "suite-env: JAWATA_STUDIO=$JAWATA_STUDIO JAWATA_TEST_TOOLS=${JAWATA_TEST_TOOLS:-none} ninja=$ninja_path cmake=$cmake_path"
    return 0
}
