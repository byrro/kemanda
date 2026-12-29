#!/usr/bin/env bash
# Builds the prototype APK outside Dropbox, in a git checkout of upstream
# tailscale-android with this folder's tailscale-android/ copied over it.
#
#   ./build.sh            # phone (arm64) + emulator (x86_64)
#   KEMANDA_TARGETS=android/arm64 ./build.sh   # phone only, half the size
#   ./build.sh go-check   # only compile the Go code for Android
#   ./build.sh kotlin     # rebuild the app, reusing the last Go library
#
# Needs: Android SDK (ANDROID_HOME), NDK 27, JDK 17. Tailscale's Go toolchain
# is downloaded by tool/go on first run.
set -euo pipefail

here=$(cd "$(dirname "$0")" && pwd)
build=${KEMANDA_BUILD_DIR:-$HOME/.cache/kemanda/tsfilter-build}
rev=e2465cc6d288e5c556feb44a556804799be7849e

if [[ ! -d "$build/.git" ]]; then
	git clone https://github.com/tailscale/tailscale-android "$build"
	git -C "$build" checkout -q "$rev"
fi

# Copy sources; files ignored by upstream's .gitignore (build outputs) are
# neither copied nor deleted.
rsync -a --delete --exclude=.git --filter=':- .gitignore' \
	--exclude=tailscale.version --exclude='libgojni.so.*' \
	"$here/tailscale-android/" "$build/"

cd "$build"
export ANDROID_HOME=${ANDROID_HOME:-$HOME/android-sdk}

if [[ "${1:-}" == "go-check" ]]; then
	ndk=$(ls -1d "$ANDROID_HOME"/ndk/* | sort -V | tail -n 1)
	export CGO_ENABLED=1 GOOS=android GOARCH=arm64
	export CC="$ndk/toolchains/llvm/prebuilt/linux-x86_64/bin/aarch64-linux-android26-clang"
	./tool/go vet ./kemanda/...
	./tool/go build ./kemanda/... ./libtailscale/...
	echo "go-check ok"
	exit 0
fi

out=${KEMANDA_OUT_DIR:-$HOME/.cache/kemanda/out}
mkdir -p "$out"
if [[ "${1:-}" == "kotlin" ]]; then
	# Reuse the last Go library; rebuild only the Android app.
	(cd android && ./gradlew assembleDebug)
	cp android/build/outputs/apk/debug/android-debug.apk "$out/kemanda-tsfilter.apk"
else
	# Upstream's Makefile sometimes keeps the old stripped library after Go
	# changes, so the APK ships stale Go code. Start it fresh each time.
	rm -f android/libs/libtailscale.aar libgojni.so.unstripped libgojni.so.stripped libgojni.so.debug
	make apk GOMOBILE_TARGET=${KEMANDA_TARGETS:-android/arm64,android/amd64}
	cp tailscale-debug.apk "$out/kemanda-tsfilter.apk"
fi
echo "APK: $out/kemanda-tsfilter.apk"
