#!/bin/bash
# vivo test lab: an Android 15 emulator that applies vivo's background rules to OnTime.
#   lab/lab.sh start | stop | rules smart|high | shell <command>
#   lab/all.sh <apk>   runs every test in a running lab, about 8 minutes
# The image (from the Android SDK, google_apis x86_64-35_r09) and all emulator data live in $LAB.
export LAB=${LAB:-S:/ontime-lab}
export MSYS_NO_PATHCONV=1 ANDROID_ADB_SERVER_PORT=5038
SDK="${LOCALAPPDATA//\\//}/Android/Sdk"
# Another, older adb on PATH would fight with this one.
export PATH="$(cygpath "$SDK")/platform-tools:$(echo "$PATH" | tr ':' '\n' | grep -v '^/c/adb$' | paste -sd:)"
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
P=com.ontime.battery
DEV=emulator-5580
a() { timeout 40 adb -s $DEV "$@"; }

lab_start() {
  mkdir -p "$(cygpath "$LAB")/avd/vivo.avd"
  printf 'avd.ini.encoding=UTF-8\npath=%s/avd/vivo.avd\ntarget=android-35\n' "$LAB" > "$(cygpath "$LAB")/avd/vivo.ini"
  cat > "$(cygpath "$LAB")/avd/vivo.avd/config.ini" <<C
AvdId=vivo
abi.type=x86_64
hw.cpu.arch=x86_64
hw.cpu.ncore=4
hw.ramSize=2048
hw.lcd.width=1216
hw.lcd.height=2640
hw.lcd.density=480
hw.battery=yes
hw.keyboard=yes
hw.gpu.enabled=yes
hw.gpu.mode=host
disk.dataPartition.size=2G
image.sysdir.1=$LAB/image/x86_64/
tag.id=google_apis
C
  adb start-server 2>/dev/null
  ANDROID_AVD_HOME="$LAB/avd" ANDROID_SDK_ROOT="$SDK" ANDROID_HOME="$SDK" nohup "$SDK/emulator/emulator" -avd vivo \
    -sysdir "$LAB/image/x86_64" -no-window -no-audio -no-boot-anim -no-snapshot -port 5580 > "$(cygpath "$LAB")/emulator.log" 2>&1 &
}
lab_ready() {
  for i in $(seq 1 ${1:-45}); do
    [ "$(a shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = 1 ] && a shell service check deviceidle | grep -q ': found' && break; sleep 2
  done
  a root >/dev/null; sleep 3; a wait-for-device; a shell getprop sys.boot_completed
}
lab_rules() {
  a shell "echo $1 > /data/local/tmp/vivo-mode"
  a push "$(cygpath -m "$HERE")/vivo-rules.sh" /data/local/tmp/vivo-rules.sh >/dev/null
  # A pid file, because pgrep -f would match this very command. Restarted each time, as reinstalling can change the uid.
  a shell "[ -f /data/local/tmp/vivo.pid ] && kill \$(cat /data/local/tmp/vivo.pid) 2>/dev/null; rm -f /data/local/tmp/vivo.log; (setsid sh /data/local/tmp/vivo-rules.sh </dev/null >/dev/null 2>&1 &)"
  sleep 2
  a shell "kill -0 \$(cat /data/local/tmp/vivo.pid) && cat /data/local/tmp/vivo.log" || { echo "vivo rules did not start"; return 1; }
}
if [ "${BASH_SOURCE[0]}" = "$0" ]; then
  case "$1" in
    start) lab_start; lab_ready ;;
    stop) adb -s $DEV emu kill; sleep 5; adb kill-server ;;
    rules) lab_rules "$2" ;;
    shell) shift; a shell "$@" ;;
    *) sed -n '2,5p' "$0" ;;
  esac
fi
