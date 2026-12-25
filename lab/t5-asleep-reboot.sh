#!/bin/bash
# A full charge slept through while frozen, High mode staying alive with the screen off, and a reboot during a charge.
. "$(dirname "$0")/kit.sh"
fakebat; a shell "logcat -c; am force-stop $P; sed -i -E '/name=\"(testSince|testEnd)\"/d' /data/data/$P/shared_prefs/ontime.xml"
bat 15 757 off; lab_rules high; open_app; sleep 3; tap 'text="Health"'; sleep 2; tap 'text="Capacity test"'; sleep 2
C0=$(sql 'select count(*) from charges'); lab_rules smart; look 1; a shell am start -a android.settings.SETTINGS >/dev/null; sleep 14
ok "frozen" "$(a shell "cat /sys/fs/cgroup/uid_*/pid_\$(pidof $P)/cgroup.freeze" | tr -d '\r')"
bat 40 2020 charging; bat 100 5050 full; bat 100 5050 off; sleep 1; T=$(now); open_app; sleep 5
near "sleeping through a charge starts a session at 100%" "$(ses startLevel)" 100 0; near "session starts now" "$(ses start)" "$T" 4000
near "charge saved" "$(sql 'select count(*) from charges')" $((C0+1)) 0; near "from 15%" "$(sql 'select startLevel from charges order by start desc limit 1')" 15 0
has "told why it did not count" "did not count" "$(notes)"
lab_rules high; a shell am start -a android.settings.SETTINGS >/dev/null; sleep 1; PID=$(a shell pidof $P); a shell input keyevent KEYCODE_SLEEP; sleep 14; bat 97 4898 off; sleep 3
near "High mode: level seen with the screen off" "$(ses endLevel)" 97 0; ok "High mode: same process" "$([ "$PID" = "$(a shell pidof $P)" ] && echo 1 || echo 0)"
a shell input keyevent KEYCODE_WAKEUP; a shell wm dismiss-keyguard; bat 97 4898 charging; sleep 3; S=$(ses start); a shell sync; a reboot; sleep 12; lab_ready 40 >/dev/null
for i in $(seq 30); do [ -n "$(a shell pidof $P)" ] && break; sleep 2; done; sleep 4
ok "running again after reboot" "$([ -n "$(a shell pidof $P)" ] && echo 1 || echo 0)"; near "session kept after reboot" "$(ses start)" "$S" 0
near "crashes" "$(crashes)" 0 0; echo "== $PASS passed, $FAIL failed"
