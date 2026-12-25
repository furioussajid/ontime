#!/bin/bash
# Test helpers for the lab: a battery that can be set to any state, and ways to read OnTime's own data.
. "$(dirname "${BASH_SOURCE[0]}")/lab.sh"
BAT=/sys/class/power_supply/battery
PASS=0; FAIL=0
fakebat() { a shell "setenforce 0; for f in charge_counter temp cycle_count; do cat $BAT/\$f > /data/local/tmp/b_\$f; mount | grep -q $BAT/\$f || mount --bind /data/local/tmp/b_\$f $BAT/\$f; done"; }
# bat <level> <mAh> <off|charging|full> [temperature]
bat() {
  a shell "echo $(($2*1000)) > /data/local/tmp/b_charge_counter; echo $(( ${4:-30}*10 )) > /data/local/tmp/b_temp"
  case $3 in off) e="ac off;status discharging";; charging) e="ac on;status charging";; full) e="ac on;status full";; esac
  IFS=';' ; for c in $e; do timeout 5 adb -s $DEV emu power $c >/dev/null; done; unset IFS
  timeout 5 adb -s $DEV emu power capacity $1 >/dev/null
}
state() { a shell cat /data/data/$P/shared_prefs/ontime.xml | sed 's/&quot;/"/g'; }
ses() { state | grep -oE '"session":\{[^}]*\}' | grep -oE "\"$1\":[^,}]*" | cut -d: -f2 | tr -d '"'; }
sql() { a shell "sqlite3 /data/data/$P/databases/ontime.db \"$1\"" | tr -d '\r'; }
open_app() { a shell am start -n $P/.MainActivity >/dev/null 2>&1; }
now() { a shell date +%s%3N | tr -d '\r'; }
ok() { if [ "$2" = 1 ]; then PASS=$((PASS+1)); echo "PASS $1"; else FAIL=$((FAIL+1)); echo "FAIL $1"; fi; }
near() { ok "$1: got $2, expected $3 (within $4)" "$(awk "BEGIN{d=$2-($3); if(d<0)d=-d; print (d<=$4)?1:0}")"; }
tap() { # tap the first item whose text contains $1
  a shell "uiautomator dump /data/local/tmp/u.xml >/dev/null 2>&1; cat /data/local/tmp/u.xml" | tr '>' '\n' | grep -F "$1" | head -1 | grep -oE '\[[0-9]+,[0-9]+\]' | tr -d '[]' | tr ',' ' ' | paste -sd' ' | { read x1 y1 x2 y2; [ -n "$x1" ] && a shell input tap $(((x1+x2)/2)) $(((y1+y2)/2)); }; }
texts() { a shell "uiautomator dump /data/local/tmp/u.xml >/dev/null 2>&1; cat /data/local/tmp/u.xml" | grep -oE 'text="[^"]+"' | sed 's/^text="//;s/"$//'; }
notes() { a shell dumpsys notification --noredact | grep -oE 'android.title=String \([^)]*\)' | sort -u; }
shot() { a exec-out screencap -p > "$(cygpath "$LAB")/$1.png"; }
crashes() { a logcat -d -s AndroidRuntime:E | grep -c "$P"; }
skip() { a shell "settings put global auto_time 0; date @\$((\$(date +%s)+$1*60)) >/dev/null"; } # move the clock forward, in minutes
look() { a shell input keyevent KEYCODE_HOME; sleep 1; open_app; sleep ${1:-2}; } # reopening makes OnTime read everything again
has() { ok "$1" "$(echo "$3" | grep -qF "$2" && echo 1 || echo 0)"; }
