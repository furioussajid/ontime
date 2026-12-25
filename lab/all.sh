#!/bin/bash
# Every lab test in order, on one emulator, so they cannot run side by side. Usage: lab/all.sh <apk>
D="$(dirname "$0")"; [ -f "$1" ] || { echo "usage: lab/all.sh <apk>"; exit 2; }
bad=0
for t in t1-upgrade-freeze t2-charging t3-alerts-export t4-screens t5-asleep-reboot; do
  echo "##### $t"; out=$(bash "$D/$t.sh" "$1" 2>&1); echo "$out"
  echo "$out" | grep -q '^FAIL' && bad=1
  echo "$out" | grep -q '^PASS crashes' || { echo "FAIL $t did not finish"; bad=1; }
done
[ $bad = 0 ] && echo "ALL LAB TESTS PASSED" || echo "SOME LAB TESTS FAILED"
exit $bad
