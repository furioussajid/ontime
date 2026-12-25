#!/bin/bash
# Fills the database with a year of believable data and photographs every screen, light and dark.
. "$(dirname "$0")/kit.sh"
a install -r "$1" | tail -1; fakebat; lab_rules high; a shell "logcat -c; am force-stop $P"
N=$(now); D=86400000; Q="delete from sessions;delete from caps;delete from charges;delete from rests;delete from chargeuse;"
for i in $(seq 0 13); do Q="$Q insert into caps(wall,mah,weight) values($((N-i*30*D-3600000)),$((5190+i*22+(i%3)*18)),100);"; done
for i in 1 2 3 4 5 6; do
  Q="$Q insert into sessions(start,trig,startLevel,fin,endLevel,onMs,offMs,onDrop,offDrop,gapDrop) values($((N-i*D)),'FULL',100,$((N-i*D+72000000)),$((10+i*3)),$((20000000+i*900000)),$((50000000-i*900000)),$((80-i*3)),9,1);"
  Q="$Q insert into rests values($(((N-i*D)/D)),$((N-i*D-28000000)),$((N-i*D)),$((60+i)),$((55-i%3)),$((i==3?1:0)));"
  Q="$Q insert into charges values($((N-i*D-9000000)),$((N-i*D-5400000)),$((10+i)),$((i%2?100:86)),$((i==4?2:1)),$((i%2)),$((36+i)),$((i*240000)),$((i==4?9:62-i*3)),$((i==4?6:34-i)),NULL,NULL,$([ $i = 1 ] && echo "'Bedroom 90 W'" || echo NULL));"
done
Q="$Q insert into chargeuse values($((N/D)),'com.android.settings',5400000,2700000,$((5400000*39)));insert into chargeuse values($((N/D)),'com.android.chrome',2400000,0,$((2400000*34)));"
sql "$Q"; a shell "sed -i -E '/name=\"(testSince|testEnd|designMah)\"/d; s|</map>|<int name=\"designMah\" value=\"5700\" /></map>|' /data/data/$P/shared_prefs/ontime.xml"
bat 45 2335 off; a shell cmd uimode night no >/dev/null; open_app; sleep 3
page() { # page <tab> <screens> <suffix>
  tap "text=\"$1\""; sleep 2; shot "s-$1-1$3"
  for k in $(seq 2 $2); do a shell input swipe 600 2000 600 300 400; sleep 1; shot "s-$1-$k$3"; done; }
page Now 2 ""; page Apps 1 ""; page Charge 3 ""; tap 'text="Health"'; sleep 2; T=$(texts); has "headline uses recent charges only" "92%" "$T"; has "graph shows the newest month" "91.1%" "$T"; page Health 4 ""; page History 3 ""
a shell cmd uimode night yes >/dev/null; sleep 3
page Charge 2 -dark; page Health 3 -dark; page History 1 -dark; a shell cmd uimode night no >/dev/null
near "crashes" "$(crashes)" 0 0; echo "== $PASS passed, $FAIL failed"
python - "$(cygpath -m "$(cygpath "$LAB")")" <<'PY'
import sys,glob,os
from PIL import Image
L=sys.argv[1]
fs=sorted(glob.glob(L+"/s-*.png"))
for tag,sel in (("light",[f for f in fs if "-dark" not in f]),("dark",[f for f in fs if "-dark" in f])):
    for n in range(0,len(sel),5):
        g=[Image.open(f).convert("RGB").resize((608,1320)) for f in sel[n:n+5]]
        o=Image.new("RGB",(618*len(g),1320),"red")
        for i,x in enumerate(g): o.paste(x,(i*618,0))
        p=f"{L}/sheet-{tag}-{n//5}.png"; o.save(p); print(p,[os.path.basename(f)[2:-4] for f in sel[n:n+5]])
PY
