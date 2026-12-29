#!/usr/bin/env bash
# Builds the hard-lock prototype APK outside Dropbox.
#
#   ./build.sh            # test-only debug APK in ~/.cache/kemanda/out/kemanda-lock.apk
#   ./build.sh qr         # QR setup build (not test-only) in ~/.cache/kemanda/out/kemanda-lock-qr.apk,
#                         # plus the QR code's contents in kemanda-lock-qr.json
#
# Needs: Android SDK (ANDROID_HOME, platform 37), JDK 17. Gradle downloads itself on the first run.
# Test-only APKs install with `adb install -t`.
# The QR build is signed with a throwaway test key, created on first use outside the repo:
#   keytool -genkeypair -keystore ~/.cache/kemanda/keys/qr-test.jks -alias qr -keyalg RSA -keysize 3072 \
#     -validity 3650 -dname "CN=Kemanda test build" -storepass "$KEMANDA_QR_KEYSTORE_PASSWORD" ...
# KEMANDA_QR_URL is where the phone downloads the APK during setup.
set -euo pipefail

here=$(cd "$(dirname "$0")" && pwd)
build=${KEMANDA_BUILD_DIR:-$HOME/.cache/kemanda/lock-build}
out=${KEMANDA_OUT_DIR:-$HOME/.cache/kemanda/out}
export ANDROID_HOME=${ANDROID_HOME:-$HOME/android-sdk}

mkdir -p "$build" "$out"
rsync -a --delete --exclude=build --exclude=.gradle --exclude=local.properties "$here/app/" "$build/"
echo "sdk.dir=$ANDROID_HOME" > "$build/local.properties"
cd "$build"

if [ "${1:-}" != qr ]; then
  ./gradlew --quiet assembleDebug
  cp build/outputs/apk/debug/*-debug.apk "$out/kemanda-lock.apk"
  echo "APK: $out/kemanda-lock.apk"
  exit 0
fi

export KEMANDA_QR_KEYSTORE=${KEMANDA_QR_KEYSTORE:-$HOME/.cache/kemanda/keys/qr-test.jks}
: "${KEMANDA_QR_KEYSTORE_PASSWORD:?set KEMANDA_QR_KEYSTORE_PASSWORD}"
: "${KEMANDA_QR_URL:?set KEMANDA_QR_URL to the APK download link}"
./gradlew --quiet assembleRelease
apk="$out/kemanda-lock-qr.apk"
cp build/outputs/apk/release/*-release.apk "$apk"

# Android checks the download against the SHA-256 of the signing certificate, in URL-safe
# base64 without padding.
cert_sha=$(keytool -list -rfc -keystore "$KEMANDA_QR_KEYSTORE" -storepass "$KEMANDA_QR_KEYSTORE_PASSWORD" -alias qr \
  | sed -n '/BEGIN CERTIFICATE/,/END CERTIFICATE/p' | openssl x509 -outform der | openssl dgst -sha256 -binary \
  | base64 | tr '+/' '-_' | tr -d '=')
cat > "$out/kemanda-lock-qr.json" <<EOF
{
  "android.app.extra.PROVISIONING_DEVICE_ADMIN_COMPONENT_NAME": "dev.kemanda.lock/dev.kemanda.lock.LockAdmin",
  "android.app.extra.PROVISIONING_DEVICE_ADMIN_PACKAGE_DOWNLOAD_LOCATION": "$KEMANDA_QR_URL",
  "android.app.extra.PROVISIONING_DEVICE_ADMIN_SIGNATURE_CHECKSUM": "$cert_sha",
  "android.app.extra.PROVISIONING_LEAVE_ALL_SYSTEM_APPS_ENABLED": true
}
EOF
echo "APK: $apk"
echo "QR contents: $out/kemanda-lock-qr.json"
