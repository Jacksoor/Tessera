#!/usr/bin/env bash
# Prepares a Tessera release: version bump, changelog, shipped database schema, commit and tag.
#
#   tools/release.sh 1.0.1              # versionName 1.0.1, versionCode + 1, tag v1.0.1
#   tools/release.sh 1.0.0              # same versionName as now: keeps versionCode, only tags
#   tools/release.sh 1.0.1 --no-edit    # don't open $EDITOR on the changelog
#   tools/release.sh 1.0.1 --skip-tests
#
# Nothing is pushed. Afterwards: git push origin main v1.0.1 (the tag starts the release workflow).
set -euo pipefail

cd "$(dirname "$0")/.."

die() { echo "release: $*" >&2; exit 1; }

version="${1:-}"
shift || true
edit=1
tests=1
for arg in "$@"; do
  case "$arg" in
    --no-edit) edit=0 ;;
    --skip-tests) tests=0 ;;
    *) die "unknown option $arg" ;;
  esac
done

[[ "$version" =~ ^[0-9]+\.[0-9]+\.[0-9]+$ ]] || die "usage: tools/release.sh X.Y.Z [--no-edit] [--skip-tests]"

gradle_file=app/build.gradle.kts
cur_name=$(sed -n 's/^ *versionName = "\(.*\)"$/\1/p' "$gradle_file")
cur_code=$(sed -n 's/^ *versionCode = \([0-9][0-9]*\)$/\1/p' "$gradle_file")
[ -n "$cur_name" ] && [ -n "$cur_code" ] || die "can't find versionName/versionCode in $gradle_file"

git diff --quiet && git diff --cached --quiet || die "the working tree has uncommitted changes"
tag="v$version"
if git rev-parse -q --verify "refs/tags/$tag" >/dev/null; then die "tag $tag exists already"; fi

if [ "$version" = "$cur_name" ]; then
  code=$cur_code
else
  newest=$(printf '%s\n%s\n' "$cur_name" "$version" | sort -V | tail -n 1)
  [ "$newest" = "$version" ] || die "$version is older than the current version $cur_name"
  code=$((cur_code + 1))
fi
echo "release: $cur_name ($cur_code) -> $version ($code)"

# Changelog for F-Droid and the GitHub release (F-Droid shows at most 500 characters).
changelog="fastlane/metadata/android/en-US/changelogs/$code.txt"
if [ ! -f "$changelog" ]; then
  mkdir -p "$(dirname "$changelog")"
  previous=$(git describe --tags --abbrev=0 --match 'v*' 2>/dev/null || true)
  git log ${previous:+"$previous"..}HEAD --no-merges --format='• %s' | head -n 15 > "$changelog"
  echo "release: wrote $changelog from the commits since ${previous:-the start}"
fi
editor="${VISUAL:-${EDITOR:-}}"
if [ "$edit" = 1 ] && [ -n "$editor" ] && [ -t 0 ]; then
  $editor "$changelog"
fi
if [ ! -s "$changelog" ]; then
  rm -f "$changelog"
  die "the changelog is empty (no commits since the last tag?); write $changelog and run again"
fi
chars=$(wc -m < "$changelog" | tr -d ' ')
if [ "$chars" -gt 500 ]; then
  echo "release: warning: $changelog has $chars characters; F-Droid shows only 500" >&2
fi

# The database schema this release ships must never change again (SchemaGuardTest).
db_version=$(sed -n 's/.*version *= *\([0-9][0-9]*\).*/\1/p' app/src/main/java/app/tessera/launcher/data/db/TesseraDatabase.kt | head -n 1)
schema="app/schemas/app.tessera.launcher.data.db.TesseraDatabase/$db_version.json"
released=app/schemas/released-schemas.txt
[ -f "$schema" ] || die "missing $schema (build once so Room exports it)"
if ! grep -q "^$db_version=" "$released"; then
  hash=$(sed -n 's/.*"identityHash" *: *"\([0-9a-f]*\)".*/\1/p' "$schema" | head -n 1)
  echo "$db_version=$hash" >> "$released"
  echo "release: recorded database schema $db_version as shipped"
fi

sed -i.bak -e "s/^\( *versionCode = \)[0-9][0-9]*$/\1$code/" -e "s/^\( *versionName = \)\".*\"$/\1\"$version\"/" "$gradle_file"
rm -f "$gradle_file.bak"

if [ "$tests" = 1 ]; then
  ./gradlew -q :logic:test :app:testDebugUnitTest
fi

git add -- "$gradle_file" "$changelog" "$released"
if git diff --cached --quiet; then
  echo "release: nothing to commit, tagging HEAD"
else
  git commit -q -m "Release $version"
fi
git tag -a "$tag" -m "Tessera $version"

echo "release: tagged $tag. Push with:"
echo "  git push origin $(git rev-parse --abbrev-ref HEAD) $tag"
