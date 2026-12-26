#!/usr/bin/env bash
# Bumps the version entries of the repository the script is run in, from the old version to the new one.
#
# It changes exactly these tracked entries, and only when their content equals the old version:
#   - every pom.xml: the <version> that is a direct child of <project>, and the <version> inside <parent>;
#   - every META-INF/MANIFEST.MF whose top folder name starts with org.jawata.: the Bundle-Version line.
# It never changes a dependency or plugin version, a Require-Bundle bundle-version, a comment, a doc,
# an untracked file, or a bundle folder that is not org.jawata.*. An entry is matched by file AND
# position, never by the old number alone: a hand bump once changed coincidental version strings.
# The release notes docs/release-notes/v<version>.md are written by hand and are not part of the bump.
# One more file is written, not bumped: docs/version.json, by build/make-version-file.sh from the manifest of org.jawata.resident, when the
# repository has that bundle (28l S11); it holds the engine version and the minimum Java version that a starter reads.
#
# Usage: bump-version.sh <x.y.z>      (run from inside the repository to bump)
#   e.g. bump-version.sh 4.6.37
# The repository is the one the working directory is in, never the one this script file sits in.
# Exit: 2 for a malformed new version, a folder outside git, or a root pom without an x.y.z project
#   version (nothing changed); 0 when at least one file changed; 1 when none did.
set -uo pipefail

NEW="${1:-}"
if [ "$#" -ne 1 ] || ! printf '%s\n' "$NEW" | grep -Eq '^[0-9]+\.[0-9]+\.[0-9]+$'; then
    echo "usage: bump-version.sh <x.y.z>   (three dot-separated numbers, such as 4.6.37; got '$NEW')" >&2
    exit 2
fi
ROOT="$(git rev-parse --show-toplevel 2>/dev/null)" || {
    echo "bump-version: this folder is not inside a git repository, so nothing was changed" >&2
    exit 2
}
cd "$ROOT" || exit 2

# POM_AWK reads the poms by their nesting, so a dependency or plugin <version> is never an entry.
# mode=read prints the project-level version; mode=count prints how many entries hold old;
# mode=replace prints the file with those entries set to new.
POM_AWK='
function ppath(   i, p) { p = ""; for (i = 1; i <= depth; i++) p = p "/" st[i]; return p }
# strip(s): s without its XML comments, from <!-- to -->; a comment may run over several lines, and incm carries it over (28hb-208).
function strip(s,   out, a, b) {
  out = ""
  while (1) {
    if (incm) {
      b = index(s, "-->")
      if (b == 0) return out
      s = substr(s, b + 3); incm = 0
    } else {
      a = index(s, "<!--")
      if (a == 0) return out s
      out = out substr(s, 1, a - 1)
      s = substr(s, a + 4); incm = 1
    }
  }
}
BEGIN { depth = 0; hits = 0; incm = 0 }
{
  t = strip($0)
  sub(/^[ \t]+/, "", t); sub(/[ \t\r]+$/, "", t)
  if (t ~ /^<\//) depth--
  else if (t ~ /^<[A-Za-z]/) {
    n = t; sub(/^</, "", n); sub(/[ \t>\/].*$/, "", n)
    if (t ~ /<\/[A-Za-z]/) {
      if (n == "version" && t ~ /^<version>.*<\/version>$/) {
        v = t; sub(/^<version>/, "", v); sub(/<\/version>$/, "", v)
        p = ppath()
        if (mode == "read") { if (p == "/project") { print v; exit } }
        else if ((p == "/project" || p == "/project/parent") && v == old) {
          hits++
          if (mode == "replace") {
            i = index($0, "<version>" old "</version>")
            $0 = substr($0, 1, i - 1) "<version>" new "</version>" substr($0, i + 19 + length(old))
          }
        }
      }
    } else if (t !~ /\/>$/) { depth++; st[depth] = n }
  }
  if (mode == "replace") print
}
END { if (mode == "count") print hits + 0 }
'

# MF_AWK changes only a line that is exactly Bundle-Version: <old> (a trailing carriage return is kept).
MF_AWK='
{
  l = $0; cr = ""
  if (l ~ /\r$/) { sub(/\r$/, "", l); cr = "\r" }
  if (l == "Bundle-Version: " old) {
    hits++
    if (mode == "replace") { print "Bundle-Version: " new cr; next }
  }
  if (mode == "replace") print $0
}
END { if (mode == "count") print hits + 0 }
'

OLD="$(awk -v mode=read "$POM_AWK" "$ROOT/pom.xml" 2>/dev/null)"
if ! printf '%s\n' "$OLD" | grep -Eq '^[0-9]+\.[0-9]+\.[0-9]+$'; then
    echo "bump-version: the root pom.xml has no project-level version x.y.z, so nothing was changed" >&2
    exit 2
fi

COUNT=0
# bump_file <file> <program>: rewrites the file only when it holds an entry; prints the path it changed.
bump_file() {
    local n tmp
    n="$(awk -v mode=count -v old="$OLD" -v new="$NEW" "$2" "$1")" || return 0
    [ "${n:-0}" -gt 0 ] || return 0
    tmp="$(mktemp)"
    awk -v mode=replace -v old="$OLD" -v new="$NEW" "$2" "$1" > "$tmp" && cat "$tmp" > "$1"
    rm -f "$tmp"
    echo "changed: $1"
    COUNT=$((COUNT + 1))
}

while IFS= read -r -d '' f; do
    case "$f" in
        pom.xml|*/pom.xml) bump_file "$f" "$POM_AWK" ;;
        */META-INF/MANIFEST.MF)
            top="${f%%/*}"
            case "$top" in org.jawata.*) bump_file "$f" "$MF_AWK" ;; esac
            ;;
    esac
done < <(git ls-files -z)

if [ "$COUNT" -eq 0 ]; then
    echo "bump-version: no tracked entry holds $OLD, so nothing was changed"
    exit 1
fi
# 28l S11: the published version file follows the manifest the bump has just changed. A repository without the resident bundle has no
# such file to keep, so nothing is written there (the fixtures of bump-version-test.sh are such repositories).
RESIDENT_MF="$ROOT/org.jawata.resident/META-INF/MANIFEST.MF"
if [ -f "$RESIDENT_MF" ]; then
    bash "$(dirname "${BASH_SOURCE[0]}")/make-version-file.sh" "$RESIDENT_MF" "$ROOT/docs/version.json" || {
        echo "bump-version: the entries were bumped but docs/version.json could not be written" >&2
        exit 3
    }
    echo "changed: docs/version.json"
fi
echo "bump-version: $COUNT file(s) changed from $OLD to $NEW"
exit 0
