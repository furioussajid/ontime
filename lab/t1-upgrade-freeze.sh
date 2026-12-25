#!/bin/bash
# Upgrade keeps data; under vivo's freezing, screen-off time is not counted.
. "$(dirname "$0")/kit.sh"
a uninstall $P >/dev/null 2>&1; a install "$LAB/OnTime-1.1.apk" | tail -1
fakebat; bat 80 4160 off
a shell "appops set $P GET_USAGE_STATS allow; pm grant $P android.permission.POST_NOTIFICATIONS; cmd deviceidle whitelist +$P >/dev/null; logcat -c"
open_app; sleep 4; a shell am start-foreground-service -n $P/.service.TrackerService -a $P.START_MANUAL >/dev/null 2>&1; sleep 3
bat 78 4056 off; sleep 3; S0=$(ses start); D0=$(ses onDrop)
a install -r "$1" | tail -1; open_app; sleep 4
near "session kept after upgrade" "$(ses start)" "$S0" 0
near "database upgraded" "$(sql 'pragma user_version')" 2 0
near "old drain kept as wear" "$(sql 'select round(sum(wear)-sum(dropPct),3) from apps')" 0 0.001
lab_rules smart; T0=$(now); ON0=$(ses onMs); L0=$(state | grep -oE '"last":\{[^}]*' | grep -oE '"wall":[0-9]*' | cut -d: -f2)
a shell am start -a android.settings.SETTINGS >/dev/null; sleep 16
ok "vivo rule froze the app" "$(a shell "cat /sys/fs/cgroup/uid_*/pid_\$(pidof $P)/cgroup.freeze" | tr -d '\r')"
a shell input keyevent KEYCODE_SLEEP; OFF=$(now); sleep 22; bat 76 3952 off; sleep 1
a shell input keyevent KEYCODE_WAKEUP; ONN=$(now); a shell wm dismiss-keyguard; sleep 5; open_app; sleep 5
L1=$(state | grep -oE '"last":\{[^}]*' | grep -oE '"wall":[0-9]*' | cut -d: -f2); ON1=$(ses onMs)
near "screen-on time while frozen (ms)" $((ON1-ON0)) $(( (OFF-L0)+(L1-ONN) )) 1500
near "screen-off time (ms)" "$(ses offMs)" $((ONN-OFF)) 1500
echo "drain on $(ses onDrop) off $(ses offDrop)"; near "crashes" "$(crashes)" 0 0
echo "== $PASS passed, $FAIL failed"
