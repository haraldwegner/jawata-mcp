#!/usr/bin/env bash
# Self-test for build/bump-version.sh. Drives the REAL script (BUMP_VERSION_SCRIPT, default
# bump-version.sh next to this file) over a scratch git repository built in a temp folder, so the
# jawata-mcp repository itself is never bumped by a test. The fixture holds the four kinds of
# version entry (pom project version, pom parent version, MANIFEST Bundle-Version) and the
# coincidental strings that must NOT change: a dependency and a plugin version, a Require-Bundle
# bundle-version, a bundle folder that is not org.jawata.*, a doc, and an untracked file.
#
# Usage: bump-version-test.sh
set -uo pipefail
HERE="$(cd "$(dirname "$0")" && pwd)"
BUMP_VERSION_SCRIPT="${BUMP_VERSION_SCRIPT:-$HERE/bump-version.sh}"
FAILURES=0
OK=0
check() {   # check <name> <condition-result: 0 = holds>
    if [ "$2" = "0" ]; then echo "  ok   $1"; OK=$((OK + 1))
    else echo "  FAIL $1"; FAILURES=$((FAILURES + 1)); fi
}

TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT

# make_fixture <dir>: a git repository with every version entry at 1.2.3, committed; then one
# untracked file holding 1.2.3.
make_fixture() {
    local d="$1"
    mkdir -p "$d/build/mod" "$d/org.jawata.x/META-INF" "$d/org.other/META-INF" "$d/docs"
    cat > "$d/pom.xml" <<'EOF'
<project>
  <modelVersion>4.0.0</modelVersion>
  <artifactId>org.jawata.root</artifactId>
  <version>1.2.3</version>
  <dependencies>
    <dependency>
      <groupId>example</groupId>
      <artifactId>other</artifactId>
      <version>1.2.3</version>
    </dependency>
  </dependencies>
</project>
EOF
    cat > "$d/build/pom.xml" <<'EOF'
<project>
  <modelVersion>4.0.0</modelVersion>
  <artifactId>org.jawata.build</artifactId>
  <version>1.2.3</version>
</project>
EOF
    cat > "$d/build/mod/pom.xml" <<'EOF'
<project>
  <modelVersion>4.0.0</modelVersion>
  <parent>
    <groupId>org.jawata</groupId>
    <artifactId>org.jawata.build</artifactId>
    <version>1.2.3</version>
  </parent>
  <artifactId>mod</artifactId>
  <build>
    <plugins>
      <plugin>
        <artifactId>maven-x-plugin</artifactId>
        <version>1.2.3</version>
      </plugin>
    </plugins>
  </build>
</project>
EOF
    printf 'Manifest-Version: 1.0\nBundle-Version: 1.2.3\nRequire-Bundle: other.bundle;bundle-version="1.2.3"\n' \
        > "$d/org.jawata.x/META-INF/MANIFEST.MF"
    printf 'Manifest-Version: 1.0\nBundle-Version: 1.2.3\n' > "$d/org.other/META-INF/MANIFEST.MF"
    printf 'Release 1.2.3 notes.\n' > "$d/docs/notes.md"
    # 28hb-208: the three real sample poms (their comment heads copied from HEAD, versions at 1.2.3) and a pom whose comment
    # opens and closes on one line before <project>, with an opening-looking line in a following multi-line comment.
    mkdir -p "$d/build/samples/compose-method" "$d/build/samples/replace-pattern-with-idiom" "$d/build/oneline"
    cat > "$d/build/samples/pom.xml" <<'EOF'
<?xml version="1.0" encoding="UTF-8"?>
<!-- Sprint 28d Stage 6 / S3: org.jawata.samples — the CURE SPECIMENS, in the
     upstream pattern repository's own form.

     BUILT, because an address that points at code which does not compile is
     worse than no address, and the cures ship an address.

     NOT SHIPPED: these artifacts are deliberately absent from build/dist, so
     the dist-completeness enforcer keeps the product byte-identical. The
     samples are read on GitHub or in a workspace, never loaded at runtime.

     NO DEPENDENCIES, by design. A specimen that needed the engine to compile
     would couple the product's dependency graph to demonstration code.

     WHY THIS IS AN AGGREGATOR WITH ONE MODULE PER SLUG, and not one module
     with build-helper add-source. The upstream form is <slug>/README.md beside
     <slug>/src/main/java, so two slugs are two source roots, and a Maven
     module carries exactly one <sourceDirectory>. -->
<project xmlns="http://maven.apache.org/POM/4.0.0"
         xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
         xsi:schemaLocation="http://maven.apache.org/POM/4.0.0 http://maven.apache.org/xsd/maven-4.0.0.xsd">
    <modelVersion>4.0.0</modelVersion>
    <parent>
        <groupId>org.jawata</groupId>
        <artifactId>org.jawata.build</artifactId>
        <version>1.2.3</version>
    </parent>
    <artifactId>org.jawata.samples</artifactId>
</project>
EOF
    cat > "$d/build/samples/compose-method/pom.xml" <<'EOF'
<?xml version="1.0" encoding="UTF-8"?>
<!-- Sprint 28d Stage 6 / S3 — the compose-method specimen slug.

     One Maven module per slug, because a module carries exactly one
     <sourceDirectory> and the upstream form puts src/main/java under each
     slug. The reason build-helper add-source was rejected instead is recorded
     once, in the aggregator beside this file. -->
<project xmlns="http://maven.apache.org/POM/4.0.0"
         xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
         xsi:schemaLocation="http://maven.apache.org/POM/4.0.0 http://maven.apache.org/xsd/maven-4.0.0.xsd">
    <modelVersion>4.0.0</modelVersion>
    <parent>
        <groupId>org.jawata</groupId>
        <artifactId>org.jawata.samples</artifactId>
        <version>1.2.3</version>
    </parent>

    <artifactId>org.jawata.samples.composemethod</artifactId>
</project>
EOF
    cat > "$d/build/samples/replace-pattern-with-idiom/pom.xml" <<'EOF'
<?xml version="1.0" encoding="UTF-8"?>
<!-- Sprint 28d Stage 6 / S3 — the replace-pattern-with-idiom specimen slug.

     One Maven module per slug, because a module carries exactly one
     <sourceDirectory> and the upstream form puts src/main/java under each
     slug. The reason build-helper add-source was rejected instead is recorded
     once, in the aggregator beside this file. -->
<project xmlns="http://maven.apache.org/POM/4.0.0"
         xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
         xsi:schemaLocation="http://maven.apache.org/POM/4.0.0 http://maven.apache.org/xsd/maven-4.0.0.xsd">
    <modelVersion>4.0.0</modelVersion>
    <parent>
        <groupId>org.jawata</groupId>
        <artifactId>org.jawata.samples</artifactId>
        <version>1.2.3</version>
    </parent>

    <artifactId>org.jawata.samples.replacepatternwithidiom</artifactId>
</project>
EOF
    cat > "$d/build/oneline/pom.xml" <<'EOF'
<!-- a comment that opens and closes on one line -->
<!-- a comment that runs on
     <slug>/README.md
     and only then ends -->
<project>
  <modelVersion>4.0.0</modelVersion>
  <parent>
    <groupId>org.jawata</groupId>
    <artifactId>org.jawata.build</artifactId>
    <version>1.2.3</version>
  </parent>
  <artifactId>oneline</artifactId>
</project>
EOF
    git -C "$d" init -q
    git -C "$d" config user.name "bump fixture"
    git -C "$d" config user.email "bump-fixture@example.invalid"
    git -C "$d" add -A
    git -C "$d" -c commit.gpgsign=false commit -q -m "fixture at 1.2.3"
    printf 'Bundle-Version: 1.2.3\n' > "$d/untracked.txt"
}

# snap <dir>: one checksum of every file under the folder, .git excluded.
snap() {
    (cd "$1" && find . -path ./.git -prune -o -type f -print | sort | xargs cksum) | md5sum
}

# (1) and (2): a bump to 1.2.4 over the fixture.
F1="$TMP/case1"
make_fixture "$F1"
SAVE="$TMP/saved"
mkdir -p "$SAVE"
cp "$F1/org.other/META-INF/MANIFEST.MF" "$SAVE/org.other.MANIFEST.MF"
cp "$F1/docs/notes.md" "$SAVE/notes.md"
cp "$F1/untracked.txt" "$SAVE/untracked.txt"
(cd "$F1" && bash "$BUMP_VERSION_SCRIPT" 1.2.4) >"$TMP/out1" 2>&1
RC1=$?

[ "$RC1" -eq 0 ]; check "(1) the bump exits 0" "$?"
grep -qx '  <version>1.2.4</version>' "$F1/pom.xml"; check "(1) root pom project version is 1.2.4" "$?"
grep -qx '  <version>1.2.4</version>' "$F1/build/pom.xml"; check "(1) build/pom.xml project version is 1.2.4" "$?"
grep -qx '    <version>1.2.4</version>' "$F1/build/mod/pom.xml"; check "(1) build/mod/pom.xml parent version is 1.2.4" "$?"
grep -qx 'Bundle-Version: 1.2.4' "$F1/org.jawata.x/META-INF/MANIFEST.MF"; check "(1) org.jawata.x Bundle-Version is 1.2.4" "$?"
grep -qx '        <version>1.2.4</version>' "$F1/build/samples/pom.xml"; check "(1) build/samples/pom.xml parent version is 1.2.4" "$?"
grep -qx '        <version>1.2.4</version>' "$F1/build/samples/compose-method/pom.xml"; check "(1) build/samples/compose-method/pom.xml parent version is 1.2.4" "$?"
grep -qx '        <version>1.2.4</version>' "$F1/build/samples/replace-pattern-with-idiom/pom.xml"; check "(1) build/samples/replace-pattern-with-idiom/pom.xml parent version is 1.2.4" "$?"
grep -qx '    <version>1.2.4</version>' "$F1/build/oneline/pom.xml"; check "(1) the single-line-comment pom parent version is 1.2.4" "$?"

grep -qx '      <version>1.2.3</version>' "$F1/pom.xml"; check "(2) root pom dependency version stays 1.2.3" "$?"
grep -qx '        <version>1.2.3</version>' "$F1/build/mod/pom.xml"; check "(2) module plugin version stays 1.2.3" "$?"
grep -qx 'Require-Bundle: other.bundle;bundle-version="1.2.3"' "$F1/org.jawata.x/META-INF/MANIFEST.MF"; check "(2) Require-Bundle line stays 1.2.3" "$?"
cmp -s "$F1/org.other/META-INF/MANIFEST.MF" "$SAVE/org.other.MANIFEST.MF"; check "(2) org.other MANIFEST is byte for byte unchanged" "$?"
cmp -s "$F1/docs/notes.md" "$SAVE/notes.md"; check "(2) docs/notes.md is byte for byte unchanged" "$?"
cmp -s "$F1/untracked.txt" "$SAVE/untracked.txt"; check "(2) the untracked file is byte for byte unchanged" "$?"

# (3) the changed files are exactly the eight entry files; the untracked file stays untracked.
STATUS="$(git -C "$F1" status --porcelain | sort)"
EXPECT="$(printf '%s\n' ' M build/mod/pom.xml' ' M build/oneline/pom.xml' ' M build/pom.xml' ' M build/samples/compose-method/pom.xml' ' M build/samples/pom.xml' ' M build/samples/replace-pattern-with-idiom/pom.xml' ' M org.jawata.x/META-INF/MANIFEST.MF' ' M pom.xml' '?? untracked.txt' | sort)"
[ "$STATUS" = "$EXPECT" ]; check "(3) git status names exactly the eight changed files and the untracked file" "$?"

# (4) malformed versions exit 2 and change nothing.
F4="$TMP/case4"
make_fixture "$F4"
BEFORE4="$(snap "$F4")"
for v in 1.2 v1.2.4 1.2.4-rc1 ""; do
    (cd "$F4" && bash "$BUMP_VERSION_SCRIPT" "$v") >/dev/null 2>&1
    RC=$?
    [ "$RC" -eq 2 ]; check "(4) version '$v' exits 2" "$?"
done
[ "$(snap "$F4")" = "$BEFORE4" ]; check "(4) the fixture is unchanged after the malformed versions" "$?"

# (5) a root pom with no project-level version exits 2 and changes nothing.
F5="$TMP/case5"
make_fixture "$F5"
sed -i '/^  <version>1.2.3<\/version>$/d' "$F5/pom.xml"
BEFORE5="$(snap "$F5")"
(cd "$F5" && bash "$BUMP_VERSION_SCRIPT" 1.2.4) >/dev/null 2>&1
RC5=$?
[ "$RC5" -eq 2 ]; check "(5) a root pom with no project-level version exits 2" "$?"
[ "$(snap "$F5")" = "$BEFORE5" ]; check "(5) the fixture is unchanged" "$?"

# (6) a folder that is not a git repository exits non-zero and says so.
NG="$TMP/notgit"
mkdir -p "$NG"
(cd "$NG" && bash "$BUMP_VERSION_SCRIPT" 1.2.4) >"$TMP/out6" 2>&1
RC6=$?
[ "$RC6" -ne 0 ]; check "(6) a folder that is not a git repository exits non-zero" "$?"
grep -qi 'git' "$TMP/out6"; check "(6) the output says it is not a git repository" "$?"

echo "bump-version self-test: $OK ok, $FAILURES failed"
if [ "$FAILURES" -ne 0 ]; then exit 1; fi
exit 0
