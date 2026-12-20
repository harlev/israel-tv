#!/usr/bin/env bash
# Builds a signed IsraelTV.apk and publishes it as a GitHub release (the download page and README
# link to the latest one). Usage: ./release.sh 1.1   (bump versionCode / versionName in app/build.gradle first)
# Needs the signing key: SIGNING_DIR (default ../israel-tv-signing) with release.jks and password.txt.
set -euo pipefail
cd "$(dirname "$0")"
VERSION="${1:?usage: ./release.sh <version>}"
KEYS="${SIGNING_DIR:-../israel-tv-signing}"
export SIGNING_KEYSTORE="$(cd "$KEYS" && pwd)/release.jks"
SIGNING_PASSWORD="$(cat "$KEYS/password.txt")"
export SIGNING_PASSWORD
./gradlew assembleRelease -q
cp app/build/outputs/apk/release/app-release.apk IsraelTV.apk
gh release create "v$VERSION" IsraelTV.apk --title "Israel TV $VERSION" --notes "Install: see the README (Downloader app on the TV, or adb)."
rm IsraelTV.apk
