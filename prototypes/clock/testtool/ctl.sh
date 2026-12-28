#!/usr/bin/env bash
# Drives the clock prototype and the phone's time settings over adb, the way Settings does.
#
#   S=emulator-5560 ./ctl.sh status            # the prototype's status screen
#   ./ctl.sh events [N]                        # last N events (default 30)
#   ./ctl.sh shift <seconds>                   # turn off automatic time, move the clock by +/- seconds
#   ./ctl.sh zone <Olson id>                   # turn off automatic zone, set the zone
#   ./ctl.sh auto on|off                       # automatic date and time (and zone)
#   ./ctl.sh airplane on|off
#   ./ctl.sh reboot                            # reboot and wait until the phone is up
#   ./ctl.sh app <am start extras...>          # e.g. ./ctl.sh app --ei session 5
#
# Never run this against the owner's phone without asking first.
set -euo pipefail
adb="${ANDROID_HOME:-$HOME/android-sdk}/platform-tools/adb"
S=${S:-emulator-5560}
a() { "$adb" -s "$S" "$@"; }
pkg=dev.kemanda.clock
# Setting the time needs root (emulator only); adbd drops root on every reboot.
root() { [ "$(a shell id -u | tr -d '\r')" = 0 ] || { a root >/dev/null; sleep 3; a wait-for-device; }; }

case "${1:-}" in
  status) a shell run-as $pkg cat files/status.txt ;;
  events) a shell run-as $pkg cat files/events.log | tail -n "${2:-30}" ;;
  shift)
    root
    if st=$(a shell cmd time_detector get_time_state 2>/dev/null) && [[ $st == TimeState* ]]; then
      # Android 14+: the same path as Settings' date picker.
      a shell cmd time_detector set_auto_detection_enabled false
      e=$(sed -E 's/.*mElapsedRealtimeMillis=([0-9]+).*/\1/' <<<"$st")
      u=$(sed -E 's/.*mUnixEpochTimeMillis=([0-9]+).*/\1/' <<<"$st")
      a shell cmd time_detector suggest_manual_time --elapsed_realtime "$e" --unix_epoch_time $((u + $2 * 1000))
    else
      # Older: AlarmManager.setTime, which Settings used, and which also sets the hardware clock.
      a shell settings put global auto_time 0
      u=$(a shell date +%s | tr -d '\r')
      a shell service call alarm 2 i64 $(((u + $2) * 1000)) >/dev/null
    fi
    a shell date ;;
  zone)
    root
    if a shell cmd time_zone_detector help 2>/dev/null | grep -q suggest_manual_time_zone; then
      a shell cmd time_zone_detector set_auto_detection_enabled false
      a shell cmd time_zone_detector suggest_manual_time_zone --zone_id "$2"
    else
      a shell settings put global auto_time_zone 0
      a shell service call alarm 3 s16 "$2" >/dev/null
    fi
    a shell date ;;
  auto)
    root
    v=$([ "$2" = on ] && echo 1 || echo 0)
    a shell settings put global auto_time $v
    a shell settings put global auto_time_zone $v
    a shell date ;;
  airplane)
    v=$([ "$2" = on ] && echo enable || echo disable)
    a shell cmd connectivity airplane-mode $v ;;
  reboot)
    a reboot
    sleep 20
    a wait-for-device
    until [ "$(a shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = 1 ]; do sleep 5; done
    echo "booted: $(a shell date)" ;;
  app) shift; a shell am start -n $pkg/.MainActivity "$@" ;;
  *) sed -n 2,14p "$0"; exit 1 ;;
esac
