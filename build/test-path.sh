#!/usr/bin/env bash
# Sourced helper, never run: the search path the test JVM is started with.
#
# Main's order, word for word: "The engine's suite launcher runs every test with a search path of a
# stand-in folder under /tmp plus the system folders, never the user's local bin folders".
#
# Why: the test JVM inherited the developer's PATH, so a test that looks up a program found
# ~/.local/bin and the nvm folders. jawata_test_path makes a fresh folder under a parent folder and
# sets TEST_PATH to that folder followed by the system folders only. The launchers start the test JVM
# as env PATH="$TEST_PATH" "$JAVA_BIN" ..., and remove TEST_BIN when they end.
#
# Usage: source build/test-path.sh; jawata_test_path <parent folder>; then use $TEST_BIN and $TEST_PATH.
# Sets: TEST_BIN (the stand-in folder, created here), TEST_PATH ($TEST_BIN:/usr/bin:/bin).

jawata_test_path() {
    TEST_BIN="$(mktemp -d "$1/jawata-test-path.XXXXXX")"
    # Opt-in: JAWATA_TEST_TOOLS names a folder of tools (ninja, cmake); each executable regular file of it is
    # linked into TEST_BIN, so the test JVM finds them on TEST_PATH without the caller's PATH.
    if [ -n "${JAWATA_TEST_TOOLS:-}" ] && [ -d "$JAWATA_TEST_TOOLS" ]; then
        for tool in "$JAWATA_TEST_TOOLS"/*; do
            if [ -f "$tool" ] && [ -x "$tool" ]; then ln -s "$tool" "$TEST_BIN/$(basename "$tool")"; fi
        done
    fi
    TEST_PATH="$TEST_BIN:/usr/bin:/bin"
    # Opt-in: JAWATA_TEST_PATH_FIRST, a colon-separated list of folders (the CI sets it to the folders of the tools it checked).
    # Its existing folders go between TEST_BIN and the system folders, in the order given; a name that is no folder is left out.
    if [ -n "${JAWATA_TEST_PATH_FIRST:-}" ]; then
        FIRST_DIRS=""
        IFS=':' read -ra first_entries <<< "$JAWATA_TEST_PATH_FIRST"
        for d in "${first_entries[@]}"; do
            if [ -n "$d" ] && [ -d "$d" ]; then FIRST_DIRS="${FIRST_DIRS:+$FIRST_DIRS:}$d"; fi
        done
        if [ -n "$FIRST_DIRS" ]; then TEST_PATH="$TEST_BIN:$FIRST_DIRS:/usr/bin:/bin"; fi
    fi
    # The test runner installs a test-side process guard (a SecurityManager) at its start; JDK 21 allows
    # that only when the JVM is started with this flag. With the flag and no guard installed, nothing changes.
    TEST_JVM_FLAGS="-Djava.security.manager=allow"
    # Opt-in: JAWATA_STUDIO names a studio checkout (one with a seats folder); the test JVM then gets its path.
    if [ -n "${JAWATA_STUDIO:-}" ] && [ -d "$JAWATA_STUDIO/seats" ]; then
        TEST_JVM_FLAGS="$TEST_JVM_FLAGS -Djawata.studio=$JAWATA_STUDIO"
    fi
}
