#!/bin/ksh
# SPDX-License-Identifier: GPL-3.0-or-later
# CarPlay map on the cluster: runs stream-player while CarPlay sends its cluster video,
# and stops it when CarPlay stops.
#
#   clustermap.sh <dio_manager pid>
#
# Started by libc75map.so (preloaded into dio_manager, the CarPlay program) when CarPlay
# starts with clustermap=on; ends when that dio_manager does. The hook in the same process
# receives CarPlay's cluster stream and serves it as H.264 on 127.0.0.1:19820 at the
# cluster map window's size; while it does, it writes "streaming" to its state file.
# The player draws that stream in the cluster's map window and, on SIGTERM, gives the
# cluster back to the stock map.
#
# Based on mib-cluster-map's carplay/carplay_cluster.sh (GPL-3.0, MacsInSpace and
# contributors). c75cp changes: our folder and settings, the window size passed to the
# player, a persistent log, and it stops as soon as the map is switched off or a guard trips.
PATH=/proc/boot:/bin:/usr/bin:/usr/sbin:/sbin:/eso/bin:/mnt/app/eso/bin:/mnt/app/armle/bin:/mnt/app/armle/usr/bin
export PATH

OWNER=${1:-}
D=/mnt/app/c75map
CONF=/mnt/app/c75cp/c75cp.conf
PLAYER=$D/stream-player
SETTINGS=$D/player.conf
SOURCE=tcp://127.0.0.1:19820
STATE=/tmp/mibr-carplay111.state
PIDFILE=/tmp/c75map-supervisor.pid
PLAYER_LOG=/tmp/c75map-player.log
PLAYER_CONF=/tmp/gal_dualscreen.conf
PLOG=/mnt/ota/c75cp/map.log
PLAYER_PID=
PLAYER_START=0

log() {
  echo "c75map $*"
  echo "[supervisor] $*" >> "$PLOG" 2>/dev/null
  return 0
}

# clustermap=on in c75cp.conf (the last such line wins), and no guard set
map_on() {
  m=$(sed -n 's/^clustermap=\([a-z]*\).*/\1/p' "$CONF" 2>/dev/null | sed -n '$p')
  [ "$m" = on ] || return 1
  [ -f /mnt/app/c75cp/disable ] && return 1
  [ -f /mnt/ota/c75cp/SAFE_MODE ] && return 1
  [ -f /mnt/ota/c75cp/MAP_SAFE_MODE ] && return 1
  [ -f /dev/shmem/c75cp-map.inert ] && return 1
  return 0
}

[ -n "$OWNER" ] || { log "no dio_manager pid given"; exit 2; }
[ -x "$PLAYER" ] || { log "no player at $PLAYER"; exit 3; }
[ -f "$SETTINGS" ] || { log "no player settings at $SETTINGS"; exit 3; }

# The player reads the first gal_dualscreen.conf it finds: an SD card's copy wins over ours,
# and would put the map on whatever window that file names.
for f in /fs/sdb0/gal_dualscreen.conf /fs/sda0/gal_dualscreen.conf; do
  [ -f "$f" ] && { log "$f exists (mib-cluster-map settings?): the player would use it; not starting"; exit 4; }
done
if [ -f "$PLAYER_CONF" ] && [ "$(sed -n 1p "$PLAYER_CONF")" != "# c75map" ]; then
  log "$PLAYER_CONF belongs to something else; not starting"; exit 4
fi
cp "$SETTINGS" "$PLAYER_CONF" || { log "cannot write $PLAYER_CONF"; exit 4; }
SIZE=$(sed -n 's/^GAL_PLAYER_WINDOW=\([0-9]*x[0-9]*\).*/\1/p' "$SETTINGS" | sed -n '$p')
SIZE=${SIZE:-800x298}

# One supervisor at a time: a dio_manager restart starts a new one.
if [ -r "$PIDFILE" ]; then
  OLD=$(cat "$PIDFILE" 2>/dev/null)
  if [ -n "$OLD" ] && [ "$OLD" != $$ ] && kill -0 "$OLD" 2>/dev/null; then
    kill "$OLD" 2>/dev/null
    sleep 1
  fi
fi
echo $$ > "$PIDFILE"

player_running() { [ -n "$PLAYER_PID" ] && kill -0 "$PLAYER_PID" 2>/dev/null; }

stop_player() {
  player_running || { PLAYER_PID=; return; }
  log "stopping player $PLAYER_PID ($1)"
  kill -TERM "$PLAYER_PID" 2>/dev/null
  n=0
  # It restores the stock map before it exits; allow it the time.
  while player_running && [ $n -lt 8 ]; do sleep 1; n=$(expr $n + 1); done
  player_running && kill -9 "$PLAYER_PID" 2>/dev/null
  wait "$PLAYER_PID" 2>/dev/null
  PLAYER_PID=
}

cleanup() {
  stop_player "supervisor exit"
  [ "$(cat $PIDFILE 2>/dev/null)" = $$ ] && rm -f -- "${PIDFILE:?}"
}
trap cleanup 0
trap 'exit 0' 1 2 15

log "started for dio_manager $OWNER, window $SIZE"
FAILS=0
TICK=0
while kill -0 "$OWNER" 2>/dev/null; do
  TICK=$(expr $TICK + 1)
  if [ $(expr $TICK % 5) = 0 ] && ! map_on; then
    log "clustermap is no longer on (option, disable or a guard)"
    break
  fi
  CUR=$(cat "$STATE" 2>/dev/null)
  if [ "$CUR" = streaming ]; then
    if ! player_running; then
      if [ -n "$PLAYER_PID" ]; then
        # It ended on its own while CarPlay still streams. Only a player that dies within
        # 30 s counts towards giving up (upstream #10, #43).
        wait "$PLAYER_PID" 2>/dev/null
        PLAYER_PID=
        if [ $(expr ${SECONDS%%.*} - $PLAYER_START) -ge 30 ]; then
          FAILS=0
        fi
        FAILS=$(expr $FAILS + 1)
        [ $FAILS -ge 5 ] && { log "player failed $FAILS times; giving up until CarPlay restarts"; break; }
        sleep 2
      fi
      # keep the RAM log bounded (/tmp is /dev/shmem here: no rename, so start it again at 1 MB)
      s=$(wc -c < "$PLAYER_LOG" 2>/dev/null | sed 's/ //g')
      [ -n "$s" ] && [ "$s" -gt 1048576 ] && : > "$PLAYER_LOG"
      log "CarPlay cluster stream is up; starting player"
      echo "==== stream-player for CarPlay ====" >> "$PLAYER_LOG"
      "$PLAYER" --no-ack --size=$SIZE "$SOURCE" >> "$PLAYER_LOG" 2>&1 &
      PLAYER_PID=$!
      PLAYER_START=${SECONDS%%.*}
    fi
  else
    [ -n "$PLAYER_PID" ] && stop_player "stream state ${CUR:-none}"
    FAILS=0
  fi
  sleep 1
done
log "supervisor ends (dio_manager $OWNER)"
