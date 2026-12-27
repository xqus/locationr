#!/usr/bin/env bash
# Builds the F-Droid repository in fdroid/repo from the APKs in the GitHub releases.
#
# Needs fdroidserver, the Android build tools, gh, and FDROID_REPO_KEY: the password and the
# base64 of the PKCS12 keystore, with a colon between. Give a directory of APKs to use those
# instead of the releases.
set -euo pipefail
apks=$(realpath "${1:-.}")
source=$(cd "$(dirname "$0")" && pwd)
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
cp -r "$source/config.yml" "$source/metadata" "$work/"
chmod 600 "$work/config.yml"
cd "$work"
mkdir repo

if [ $# -gt 0 ]; then
  cp -p "$apks"/*.apk repo/
else
  # Drafts and pre-releases stay out. The file date becomes the date that F-Droid shows.
  gh api "repos/$GITHUB_REPOSITORY/releases?per_page=100" --jq '
    .[] | select((.draft or .prerelease) | not) | .published_at as $date | .assets[]
    | select(.name | endswith(".apk")) | [.id, $date, .name] | @tsv' |
    while IFS=$'\t' read -r id date name; do
      gh api -H "Accept: application/octet-stream" \
        "repos/$GITHUB_REPOSITORY/releases/assets/$id" > "repo/$name" < /dev/null
      touch -d "$date" "repo/$name"
    done
fi
ls repo/*.apk > /dev/null || { echo "No release has an APK." >&2; exit 1; }

export FDROID_KEY_PASSWORD=${FDROID_REPO_KEY%%:*}
[ -z "${GITHUB_ACTIONS:-}" ] || echo "::add-mask::$FDROID_KEY_PASSWORD"
(umask 077; printf %s "${FDROID_REPO_KEY#*:}" | base64 -d > keystore.p12)
cp metadata/com.xqus.locationr/en-US/images/icon.png icon.png

# fdroid shows what is new only for versions that are listed as builds.
echo "Builds:" >> metadata/com.xqus.locationr.yml
for file in $(ls metadata/com.xqus.locationr/en-US/changelogs | sort -n); do
  printf '  - versionCode: %s\n' "${file%.txt}" >> metadata/com.xqus.locationr.yml
done

fdroid update --use-date-from-apk
# fdroid leaves out an APK that it does not accept, such as one signed with another key.
for apk in repo/*.apk; do
  grep -q "\"/$(basename "$apk")\"" repo/index-v2.json ||
    { echo "$apk is not in the index." >&2; exit 1; }
done

rm -rf "$source/repo"
mv repo "$source/repo"
