#!/system/bin/sh
# Runs inside the emulator as root and treats OnTime the way vivo OriginOS 5 did on a real phone:
#   smart: frozen 10 s after leaving the app, alarms and jobs held, battery exemption removed
#   high:  left alone, battery exemption kept
# The mode is read from /data/local/tmp/vivo-mode, so it can change while this runs.
P=com.ontime.battery
UID_=$(stat -c %u /data/data/$P)
LOG=/data/local/tmp/vivo.log
echo $$ > /data/local/tmp/vivo.pid
away=0
frozen=0
last=
setfreeze() { for f in /sys/fs/cgroup/uid_$UID_/pid_*/cgroup.freeze /sys/fs/cgroup/apps/uid_$UID_/pid_*/cgroup.freeze; do [ -e "$f" ] && echo $1 > "$f"; done; }
while true; do
  mode=$(cat /data/local/tmp/vivo-mode 2>/dev/null)
  if [ "$mode" != "$last" ]; then
    [ "$mode" = smart ] && cmd deviceidle whitelist -$P >/dev/null || cmd deviceidle whitelist +$P >/dev/null
    last=$mode; echo "$(date +%T) mode $mode" >> $LOG
  fi
  if dumpsys activity activities | grep -m1 topResumedActivity | grep -q $P; then top=1; away=0; else top=0; away=$((away+1)); fi
  if [ "$mode" = smart ] && [ $top = 0 ] && [ $away -ge 8 ] && [ -n "$(pidof $P)" ]; then
    [ $frozen = 0 ] && echo "$(date +%T) freeze" >> $LOG && am freeze --sticky $P >/dev/null 2>&1
    frozen=1
    cmd jobscheduler cancel $P >/dev/null 2>&1
    setfreeze 1
  elif [ $frozen = 1 ]; then
    am unfreeze --sticky $P >/dev/null 2>&1
    setfreeze 0
    frozen=0; echo "$(date +%T) thaw" >> $LOG
  fi
  sleep 1
done
