#!/usr/bin/env bash
# Opens an app from the home screen N times and reads how fast the cover came up.
#
#   testtool/latency.sh <adb serial> <package> <runs> [SCREEN|OVERLAY|AUTO] [interval ms]
#
# Needs the prototype installed with both permissions on. Clears the event log first.
set -euo pipefail
serial=$1 pkg=$2 runs=$3 mode=${4:-AUTO} interval=${5:-500}
adb="${ANDROID_HOME:-$HOME/android-sdk}/platform-tools/adb -s $serial"
here=$(cd "$(dirname "$0")" && pwd)
P=dev.kemanda.softlock

$adb shell input keyevent KEYCODE_WAKEUP
$adb shell am start -S --user 0 -n $P/.MainActivity --es mode "$mode" --ei interval "$interval" --ez clearLog true --ez start true >/dev/null
sleep 2
for i in $(seq 1 "$runs"); do
	$adb shell input keyevent KEYCODE_HOME
	sleep 3
	$adb shell monkey -p "$pkg" -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1
	sleep 5
done
$adb shell input keyevent KEYCODE_HOME
$adb shell run-as $P cat files/events.jsonl > /tmp/softlock-events.jsonl
python3 -I "$here/analyze.py" /tmp/softlock-events.jsonl
