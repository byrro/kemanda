#!/usr/bin/env bash
# Builds the clock prototype APK outside Dropbox.
#
#   ./build.sh            # debug APK in ~/.cache/kemanda/out/kemanda-clock.apk
#
# Needs: Android SDK (ANDROID_HOME, platform 37), JDK 17. Gradle downloads itself on the first run.
set -euo pipefail

here=$(cd "$(dirname "$0")" && pwd)
build=${KEMANDA_BUILD_DIR:-$HOME/.cache/kemanda/clock-build}
out=${KEMANDA_OUT_DIR:-$HOME/.cache/kemanda/out}
export ANDROID_HOME=${ANDROID_HOME:-$HOME/android-sdk}

mkdir -p "$build" "$out"
rsync -a --delete --exclude=build --exclude=.gradle --exclude=local.properties "$here/app/" "$build/"
echo "sdk.dir=$ANDROID_HOME" > "$build/local.properties"

cd "$build"
./gradlew --quiet assembleDebug
cp build/outputs/apk/debug/*-debug.apk "$out/kemanda-clock.apk"
echo "APK: $out/kemanda-clock.apk"
