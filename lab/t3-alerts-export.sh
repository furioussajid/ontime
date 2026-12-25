#!/bin/bash
# Heat, fast-drain and wear-report alerts, a reboot of the app's data, and the contents of the CSV export.
. "$(dirname "$0")/kit.sh"
fakebat; lab_rules high; a shell logcat -c; bat 60 3030 off; open_app; sleep 3
bat 60 3030 off 46; look; has "heat alert" "Battery is 46" "$(notes)"; bat 60 3030 off 30
# A usual drain of 10% an hour, then 6% in just over a minute.
a shell am force-stop $P
a shell "sed -i -E 's/&quot;lifeOnMs&quot;:[0-9]+/\&quot;lifeOnMs\&quot;:14400000/; s/&quot;lifeOnDrop&quot;:[0-9.E-]+/\&quot;lifeOnDrop\&quot;:40/' /data/data/$P/shared_prefs/ontime.xml"
ok "usual drain seeded" "$(state | grep -q '"lifeOnDrop":40' && echo 1 || echo 0)"
# Four finished sessions, so the next one triggers the report.
sql "delete from sessions"; C=$(a shell "sqlite3 /data/data/$P/databases/ontime.db '.schema sessions'"); echo "$C" | head -3
N=$(now); for i in 1 2 3 4; do sql "insert into sessions(start,trig,startLevel,fin,endLevel,onMs,offMs,onDrop,offDrop,gapDrop) values($((N-i*86400000)),'FULL',100,$((N-i*86400000+30000000)),30,18000000,12000000,60,8,2)" || echo insert failed; done
near "sessions seeded" "$(sql 'select count(*) from sessions')" 4 0
open_app; sleep 66; bat 54 2727 off; look
has "fast drain alert" "dropping fast" "$(notes)"
bat 70 3535 charging; sleep 2; bat 100 5050 full; sleep 2; bat 100 5050 off; sleep 3
near "session finished" "$(sql 'select count(*) from sessions')" 5 0; notes; has "wear report at 5 sessions" "wear report is ready" "$(notes)"
a shell "rm -f /sdcard/Download/ontime-*.zip"; look; tap 'text="History"'; sleep 2
for i in 1 2 3 4; do a shell input swipe 600 2100 600 500 200; done; sleep 1; tap 'text="Export to CSV"'; sleep 4; tap 'text="SAVE"'; sleep 4
has "export says saved" "Saved." "$(texts)"; shot t3-export
F=$(a shell "ls /sdcard/Download/ontime-*.zip" | tr -d '\r'); O="$(cygpath "$LAB")/export"; mkdir -p "$O"; a pull "$F" "$(cygpath -m "$O")/export.zip" >/dev/null
python - "$(cygpath -m "$O")/export.zip" <<'PY'
import sys,zipfile,csv,io
z=zipfile.ZipFile(sys.argv[1]); print("zip ok:", z.testzip() is None)
for n in z.namelist():
    r=list(csv.reader(io.StringIO(z.read(n).decode()))); print(n,len(r)-1,"rows","even" if all(len(x)==len(r[0]) for x in r) else "BAD ROWS", r[0], r[1] if len(r)>1 else "")
PY
near "crashes" "$(crashes)" 0 0; echo "== $PASS passed, $FAIL failed"
