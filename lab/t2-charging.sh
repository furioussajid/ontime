#!/bin/bash
# Charge alarm, capacity test, charger speed, heat while charging, and a crash in the middle of a charge.
. "$(dirname "$0")/kit.sh"
a install -r "$1" | tail -1; fakebat; lab_rules high; a shell "logcat -c; am force-stop $P"; bat 70 3535 off; open_app; sleep 4
tap 'text="Charge"'; sleep 2; tap 'text="Charge alarm"'; sleep 1; a shell input keyevent KEYCODE_HOME
bat 75 3787 charging; sleep 2; ok "no alarm at 75" "$(notes | grep -q 'Battery is at' && echo 0 || echo 1)"
bat 80 4040 charging; sleep 2; has "alarm at 80" "Battery is at 80%" "$(notes)"
bat 80 4040 off; sleep 3; ok "alarm cleared by unplugging" "$(notes | grep -q 'Battery is at' && echo 0 || echo 1)"
open_app; sleep 2; tap 'text="Health"'; sleep 2; tap 'text="Capacity test"'; sleep 2
ok "test turned on" "$(state | grep -q testSince && echo 1 || echo 0)"
bat 50 2525 off; sleep 2; bat 52 2626 charging; sleep 2; bat 100 5050 full; sleep 2; bat 100 5050 off; sleep 3
has "miss is explained" "did not count" "$(notes)"
run() { # run <mAh at full> <kill in the middle?>
  bat 10 $(($1/10)) off; sleep 2; bat 10 $(($1/10)) charging 40; look; skip 10; bat 40 $(($1*4/10)) charging 40; look
  if [ "$2" = 1 ]; then a shell "kill -9 \$(pidof $P)"; sleep 3; open_app; sleep 3; fi
  skip 20; bat 80 $(($1*8/10)) charging 39; look; skip 15; bat 100 $1 full 35; look
  if [ "$2" = 1 ]; then skip 31; look; has "told to unplug after top-up" "this charge is complete" "$(notes)"; fi
  bat 100 $1 off; sleep 3; }
run 5050 1; has "first charge counted" "1 of 3 done" "$(notes)"; shot t2-test
run 5100 0; run 5060 0; has "report ready" "capacity report is ready" "$(notes)"
sql 'select startLevel,endLevel,full,maxTempC,hotMs,round(peakW,1),round(avgW,1),round(readMah),round(countedMah) from charges order by start'
near "charges saved" "$(sql 'select count(*) from charges')" 5 0
near "measured at full" "$(sql 'select avg(readMah) from charges where startLevel=10')" 5070 1
near "counted on the way" "$(sql 'select avg(countedMah) from charges where startLevel=10')" 5070 60
V=$(a shell dumpsys battery | grep -oE '^ *voltage: [0-9]+' | grep -oE '[0-9]+' | tr -d '\r'); echo "voltage $V mV"
near "peak watts: 30% of 5050 mAh in 10 min" "$(sql 'select peakW from charges where startLevel=10 order by start limit 1')" "$(awk "BEGIN{v=$V; if(v>1000)v/=1000; print 1.515*v*6}")" 2.5
look; tap 'text="Health"'; sleep 2; T=$(texts); has "report on screen" "Capacity report" "$T"; has "report value" "5070 mAh" "$T"; shot t2-report
ok "heat while charging recorded" "$(sql 'select sum(ms)>0 and sum(hotMs)>0 from chargeuse')"
near "crashes" "$(crashes)" 0 0; echo "== $PASS passed, $FAIL failed"
