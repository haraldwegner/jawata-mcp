#!/usr/bin/env bash
# jawata-gate: long
# C26-12: the test of build/unwired-gate.sh's second repository (UNWIRED_EXTRA_REPOS).
# Two stand-in Maven repositories are built in a temp folder:
#   A (repo-a): a public method Api#m() whose only caller is a test in A's own src/test/java.
#   B (repo-b): a production class that calls A's Api#m(); A and B are PDE bundles (META-INF/MANIFEST.MF): A exports example.a, B imports it, which is how the resident links workspace projects.
# The gate runs three times, each on its own port: a CONTROL (A alone), B scanned beside A, and a folder that does not exist.
# Exit 0 = all three checks PASS; exit 1 = a check FAILED. Prints one PASS or FAIL line per check and removes its temp folder.
set -uo pipefail

SCRIPT_ROOT="$(cd "$(dirname "$0")/.." && pwd)"
TMP="$(mktemp -d -t unwired-second-repo-XXXXXX)"
trap 'rm -rf "$TMP"' EXIT
A="$TMP/repo-a"
B="$TMP/repo-b"
EMPTY_BASELINE="$TMP/empty-baseline.txt"
: > "$EMPTY_BASELINE"

mkdir -p "$A/src/main/java/example/a" "$A/src/test/java/example/a" "$B/src/main/java/example/b"

write_pom() {   # write_pom <folder> <artifactId>
    cat > "$1/pom.xml" <<POM
<project xmlns="http://maven.apache.org/POM/4.0.0">
  <modelVersion>4.0.0</modelVersion>
  <groupId>example</groupId>
  <artifactId>$2</artifactId>
  <version>1.0.0</version>
  <packaging>jar</packaging>
  <properties>
    <maven.compiler.release>21</maven.compiler.release>
  </properties>
</project>
POM
}
write_pom "$A" repo-a
write_pom "$B" repo-b

cat > "$A/src/main/java/example/a/Api.java" <<'JAVA'
package example.a;

public class Api {
    public String m() {
        return "a";
    }

    public String n() {
        return "n";
    }
}
JAVA

cat > "$A/src/test/java/example/a/ApiTest.java" <<'JAVA'
package example.a;

public class ApiTest {
    public static void main(String[] args) {
        if (!"a".equals(new Api().m())) {
            throw new AssertionError("m() must answer a");
        }
        if (!"n".equals(new Api().n())) {
            throw new AssertionError("n() must answer n");
        }
    }
}
JAVA

cat > "$B/src/main/java/example/b/Caller.java" <<'JAVA'
package example.b;

import example.a.Api;

public class Caller {
    public String call() {
        return new Api().m();
    }
}
JAVA

cat > "$B/.classpath" <<'XML'
<?xml version="1.0" encoding="UTF-8"?>
<classpath>
  <classpathentry kind="src" path="src/main/java"/>
  <classpathentry kind="output" path="target/classes"/>
</classpath>
XML

mkdir -p "$A/META-INF" "$B/META-INF"
cat > "$A/META-INF/MANIFEST.MF" <<'MF'
Manifest-Version: 1.0
Bundle-ManifestVersion: 2
Bundle-SymbolicName: example.a
Bundle-Version: 1.0.0
Export-Package: example.a

MF
cat > "$B/META-INF/MANIFEST.MF" <<'MF'
Manifest-Version: 1.0
Bundle-ManifestVersion: 2
Bundle-SymbolicName: example.b
Bundle-Version: 1.0.0
Import-Package: example.a

MF

# n() has only a test caller in both runs, so the sweep always carries one hollow member (the gate stops when it carries none); check 2 declares it in its baseline, so it is not NEW and only m() decides.
N_BASELINE="$TMP/n-baseline.txt"
printf 'example.a.Api#n()\n' > "$N_BASELINE"

run_gate() {   # run_gate <extra-repos> <port> <outfile> [<baseline>]
    UNWIRED_ROOT="$A" UNWIRED_BASELINE="${4:-$EMPTY_BASELINE}" UNWIRED_PORT="$2" UNWIRED_EXTRA_REPOS="$1" \
        bash "$SCRIPT_ROOT/build/unwired-gate.sh" > "$3" 2>&1
    return $?
}

FAILS=0

OUT1="$TMP/control.out"
run_gate "" 18811 "$OUT1"; RC1=$?
if [ "$RC1" = "1" ] && grep -q 'NEW hollow member' "$OUT1" && grep -q 'example.a.Api#m' "$OUT1"; then
    echo "PASS check 1 (control): A's m() reported as a NEW hollow member, exit 1"
else
    echo "FAIL check 1 (control): exit $RC1 (want 1), and A's m() must be named as NEW"; FAILS=$((FAILS+1))
fi

OUT2="$TMP/with-b.out"
run_gate "$B" 18812 "$OUT2" "$N_BASELINE"; RC2=$?
SCANNED_LINE="$(grep 'gate: repositories scanned:' "$OUT2" || true)"
if [ "$RC2" = "0" ] && grep -q 'gate: PASS' "$OUT2" && ! grep -q 'NEW hollow member' "$OUT2" \
   && echo "$SCANNED_LINE" | grep -q 'repo-a' && echo "$SCANNED_LINE" | grep -q 'repo-b'; then
    echo "PASS check 2 (B scanned): no NEW member, gate PASS, exit 0, both repositories named as scanned"
else
    echo "FAIL check 2 (B scanned): exit $RC2 (want 0), PASS line or both names missing"; FAILS=$((FAILS+1))
fi

OUT3="$TMP/missing.out"
run_gate "$TMP/does-not-exist" 18813 "$OUT3"; RC3=$?
if [ "$RC3" = "2" ] && grep -q 'RESULT=extra-repo-not-added' "$OUT3"; then
    echo "PASS check 3 (missing folder): exit 2 with RESULT=extra-repo-not-added"
else
    echo "FAIL check 3 (missing folder): exit $RC3 (want 2), RESULT=extra-repo-not-added missing"; FAILS=$((FAILS+1))
fi

echo "--- tail of the control run ---"; tail -n 5 "$OUT1"
echo "--- tail of the B run ---";       tail -n 5 "$OUT2"
echo "--- tail of the missing-folder run ---"; tail -n 5 "$OUT3"

[ "$FAILS" -eq 0 ]
