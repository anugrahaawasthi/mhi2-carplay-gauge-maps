#!/bin/ksh
# SPDX-License-Identifier: GPL-3.0-or-later
# mhi2-c75-carplay installer, runs ON the head unit (MHI2 High, QNX 6.5, ksh).
#
#   sh c75cp.sh check            read-only: is this unit supported, is it stock?
#   sh c75cp.sh install          back up, install, verify (rolls itself back on any error)
#   sh c75cp.sh uninstall        put every changed file back byte-for-byte
#   sh c75cp.sh status           what is installed and what it is doing
#   sh c75cp.sh set KEY=VALUE    change an option in c75cp.conf (applies after a restart)
#   sh c75cp.sh disable|enable   switch everything off/on without uninstalling
#   sh c75cp.sh reset-guard      leave safe mode after you have fixed the cause (also the
#                                cluster map's guards: MAP_SAFE_MODE, bad boots, inert)
#   sh c75cp.sh collect          copy the files needed to port a new firmware to the SD card
#
# Run it from the payload folder (e.g. /fs/sda0/c75cp/). Nothing is written by check,
# status or collect (collect writes to the SD card only).
# Tools: the unit has no awk/cmp/sha256sum; hashes use RCC's sha1sum through `on -f rcc`.

VERSION=0.1.0
APP=${C75_ROOT:-}/mnt/app
SYS=${C75_ROOT:-}/mnt/system
OTA=${C75_ROOT:-}/mnt/ota
RCCP=${C75_RCC:-/net/rcc}
D=$APP/c75cp
S=$OTA/c75cp
SHM=${C75_SHM:-/dev/shmem}
BK=$D/backup
LSD=$APP/eso/hmi/lsd/lsd.sh
LUA=$SYS/etc/usblauncher_otg.lua
BUNDLES=$APP/eso/hmi/lsd/bundles.properties
DRIVER=$APP/armle/lib/dll/ipod-drvr-iap2.so
TRAINFILE=$RCCP/mnt/efs-persist/SWDL/CachedTrain.txt
HERE=$(cd "$(dirname "$0")" && pwd)
PAYLOAD="libc75cp.so mm-ipod-c75.sh c75cp.jar c75cp.sh c75cp.conf"
LSD_ANCHOR='^on -p 12 /ifs/jre/bin/j9 '
LUA_FROM='return "mm-ipod -d iap2,'
LUA_TO='return "sh /mnt/app/c75cp/mm-ipod-c75.sh -d iap2,'

# Deletion safety: the folders are fixed literals. Every delete below uses ${VAR:?}, so an
# empty variable aborts the command instead of turning into a path at the root.
case "$D" in */mnt/app/c75cp) ;; *) echo "ERROR: unexpected install folder '$D'"; exit 1;; esac
case "$S" in */mnt/ota/c75cp) ;; *) echo "ERROR: unexpected state folder '$S'"; exit 1;; esac

# Driver builds the native library knows (it re-checks SHA-256 itself before doing anything).
KNOWN_DRIVERS="
50b85c875c2b7d97dad8bbeba075c15e42f49e50 K3341_MU1426
"

say() { echo "$*"; if [ -n "$LOG" ]; then echo "$*" >> "$LOG"; fi; return 0; }
fail() { say "ERROR: $*"; exit 1; }

sha1() {
  # prints the SHA-1 of $1, or nothing
  if [ -n "$C75_SHA1" ]; then $C75_SHA1 "$1" 2>/dev/null | sed 's/ .*//'; return; fi
  case "$1" in /net/*) p=$1;; *) p=/net/mmx$1;; esac
  on -f rcc /usr/bin/sha1sum "$p" 2>/dev/null | sed 's/ .*//'
}

count() { c=$(grep -c -- "$1" "$2" 2>/dev/null); echo "${c:-0}"; }

size() { wc -c < "$1" 2>/dev/null | sed 's/ //g'; }

rw() { [ -n "$C75_ROOT" ] && return 0; mount -uw "$1" 2>/dev/null; }

ro() { [ -n "$C75_ROOT" ] && return 0; sync; mount -ur "$1" 2>/dev/null; }

installed() { [ -f "$D/VERSION" ]; }

train() { sed -n 1p "$TRAINFILE" 2>/dev/null; }

# ---- check -----------------------------------------------------------------------------
check() {
  ok=1
  t=$(train)
  case "$t" in
    MHI2_US_AU57x_K3341*) say "PASS train $t (tested)";;
    MHI2_ER_AU57x_K3663*) say "PASS train $t (same driver layout, not yet tested with this package)";;
    "") say "WARN train unknown (cannot read $TRAINFILE)";;
    *) say "FAIL train $t: only C7.5 A6/A7 AU57x K3341/K3663 are supported"; ok=0;;
  esac
  n=$(size "$DRIVER")
  if [ "$n" = 739925 ]; then
    h=$(sha1 "$DRIVER")
    k=$(echo "$KNOWN_DRIVERS" | grep "^$h " | sed 's/.* //')
    if [ -n "$k" ]; then say "PASS iAP2 driver $k ($h)"
    else say "WARN iAP2 driver sha1 $h not in this installer's list: the native part will check its SHA-256 and stay off if unknown"; fi
  else
    say "FAIL iAP2 driver size $n (expected 739925)"; ok=0
  fi
  if installed; then
    say "INFO already installed: version $(cat $D/VERSION)"
  else
    c=$(count "$LSD_ANCHOR" "$LSD"); [ "$c" = 1 ] && say "PASS lsd.sh has one j9 start line" || { say "FAIL lsd.sh j9 start lines: $c"; ok=0; }
    c=$(count 'c75cp begin' "$LSD"); [ "$c" = 0 ] || { say "FAIL lsd.sh already carries a c75cp block"; ok=0; }
    c=$(count "$LUA_FROM" "$LUA"); [ "$c" = 1 ] && say "PASS usblauncher_otg.lua starts mm-ipod once" || { say "FAIL usblauncher_otg.lua mm-ipod lines: $c"; ok=0; }
    for other in k3663-rgi mm-ipod-rgi libaltscreen gal_dualscreen; do
      if grep -q "$other" "$LSD" "$LUA" 2>/dev/null; then say "FAIL another mod ($other) edits these files: uninstall it first"; ok=0; fi
    done
    c=$(count '^Bundle.Startup.Autostart' "$BUNDLES"); [ "$c" = 1 ] && say "PASS bundles.properties autostart line" || { say "FAIL bundles.properties autostart lines: $c"; ok=0; }
  fi
  if [ -d "$OTA" ]; then say "PASS $OTA present (safe-mode counter)"; else say "WARN $OTA missing: the boot guard cannot count"; fi
  free=$(df -k "$APP" 2>/dev/null | sed -n '2p' | sed 's/  */ /g' | cut -d' ' -f4)
  [ -n "$free" ] && say "INFO free on $APP: ${free} KB"
  [ -f "$S/SAFE_MODE" ] && say "WARN safe mode is set: $(cat $S/SAFE_MODE)"
  [ $ok = 1 ] && say "CHECK=PASS" || say "CHECK=FAIL"
  [ $ok = 1 ]
}

# ---- install -------------------------------------------------------------------------
verify_payload() {
  [ -f "$HERE/MANIFEST.sha1" ] || fail "MANIFEST.sha1 missing in $HERE"
  for f in $PAYLOAD; do
    want=$(grep " $f\$" "$HERE/MANIFEST.sha1" | sed 's/ .*//')
    got=$(sha1 "$HERE/$f")
    [ -n "$want" ] && [ "$want" = "$got" ] || fail "payload file $f does not match MANIFEST.sha1 (copy the folder again)"
  done
  say "PASS payload matches MANIFEST.sha1"
}

backup_one() {   # $1 file, $2 name in backup
  cp -p "$1" "$BK/$2" || return 1
  a=$(sha1 "$1"); b=$(sha1 "$BK/$2")
  [ -n "$a" ] && [ "$a" = "$b" ] || return 1
  echo "$a $2 $1" >> "$BK/MANIFEST"
}

rollback_edits() {
  for line in $(sed 's/ /|/g' "$BK/MANIFEST" 2>/dev/null); do
    name=$(echo "$line" | cut -d'|' -f2); dest=$(echo "$line" | cut -d'|' -f3)
    cp -p "$BK/$name" "$dest.c75tmp" && mv "$dest.c75tmp" "$dest"
  done
}

install() {
  mkdir -p "$S" 2>/dev/null
  LOG=$S/install.log
  say "mhi2-c75-carplay $VERSION install $(date 2>/dev/null)"
  installed && fail "already installed ($(cat $D/VERSION)); run uninstall first"
  check || fail "check failed; nothing was changed"
  verify_payload
  rw "$APP" || fail "cannot remount $APP writable"
  rw "$SYS" || { ro "$APP"; fail "cannot remount $SYS writable"; }
  trap 'say "interrupted: rolling back"; undo; exit 1' INT TERM HUP
  mkdir -p "$BK" "$S" || fail "mkdir"
  : > "$BK/MANIFEST"
  backup_one "$LSD" lsd.sh && backup_one "$LUA" usblauncher_otg.lua || { undo; fail "backup failed; nothing was changed"; }
  say "PASS originals backed up to $BK (sha1 checked)"

  for f in $PAYLOAD; do cp "$HERE/$f" "$D/$f" || { undo; fail "copy $f"; }; done
  [ -f "$HERE/rgi-table.txt" ] && cp "$HERE/rgi-table.txt" "$D/"
  for f in $PAYLOAD; do
    [ "$(sha1 "$D/$f")" = "$(sha1 "$HERE/$f")" ] || { undo; fail "verify copy $f"; }
  done
  chmod 755 "$D/mm-ipod-c75.sh" "$D/c75cp.sh"
  # short command for SSH sessions: "c75 status", "c75 set arrow_view=0"
  { echo '#!/bin/sh'; echo 'exec sh /mnt/app/c75cp/c75cp.sh "$@"'; } > "$D/c75" && chmod 755 "$D/c75"

  # our own bundle list: the unit's list plus this bundle (the stock file is not edited)
  sed 's/^\(Bundle.Startup.Autostart[ 	]*=.*\)$/\1,C75CP/' "$BUNDLES" > "$D/bundles.properties" &&
    echo "C75CP=c75.carplay.Activator" >> "$D/bundles.properties" || { undo; fail "bundle list"; }
  [ "$(count ',C75CP$' "$D/bundles.properties")" = 1 ] || { undo; fail "bundle list edit"; }

  # lsd.sh: the HMI loads the jar and the list only while the boot guard allows it.
  # The block goes right before the j9 start line (line numbers: no sed dialect issues).
  cat > "$D/lsd-block.txt" <<'BLOCK'
# c75cp begin (mhi2-c75-carplay; remove with: sh /mnt/app/c75cp/c75cp.sh uninstall)
C75=/mnt/app/c75cp; C75S=/mnt/ota/c75cp
if [ -f $C75/c75cp.jar ] && [ -f $C75/bundles.properties ] && [ ! -f $C75/disable ] && [ ! -f $C75S/SAFE_MODE ]; then
  C75N=$(cat $C75S/bootcount 2>/dev/null); case "$C75N" in [0-9]|[0-9][0-9]) ;; *) C75N=0;; esac
  if [ $C75N -ge 3 ]; then echo "3 HMI starts in a row without c75cp reporting healthy" > $C75S/SAFE_MODE
  else mkdir -p $C75S; echo $((C75N+1)) > $C75S/bootcount
    BOOTCLASSPATH="$BOOTCLASSPATH:$C75/c75cp.jar"; VMOPTIONS="$VMOPTIONS -Dlsd.bundles=$C75/bundles.properties"; fi
fi
# c75cp end
BLOCK
  n=$(grep -n -- "$LSD_ANCHOR" "$LSD" | cut -d: -f1)
  case "$n" in [1-9]*) ;; *) undo; fail "lsd.sh anchor";; esac
  { [ "$n" -gt 1 ] && sed -n "1,$((n-1))p" "$LSD"; cat "$D/lsd-block.txt"; sed -n "$n,\$p" "$LSD"; } > "$LSD.c75tmp" || { undo; fail "lsd.sh edit"; }
  [ "$(count 'c75cp begin' "$LSD.c75tmp")" = 1 ] && [ "$(count "$LSD_ANCHOR" "$LSD.c75tmp")" = 1 ] &&
    [ $(( $(wc -l < "$LSD") + 9 )) = $(wc -l < "$LSD.c75tmp") ] || { rm -f -- "${LSD:?}.c75tmp"; undo; fail "lsd.sh edit check"; }

  sed "s|$LUA_FROM|$LUA_TO|" "$LUA" > "$LUA.c75tmp" || { undo; fail "usblauncher edit"; }
  [ "$(count "$LUA_TO" "$LUA.c75tmp")" = 1 ] && [ "$(count "$LUA_FROM" "$LUA.c75tmp")" = 0 ] || { rm -f -- "${LUA:?}.c75tmp"; undo; fail "usblauncher edit check"; }

  mv "$LSD.c75tmp" "$LSD" && mv "$LUA.c75tmp" "$LUA" || { undo; fail "replace files"; }
  echo "$VERSION" > "$D/VERSION"
  rm -f -- "${S:?}/bootcount" "${S:?}/SAFE_MODE"
  trap - INT TERM HUP
  ro "$SYS"; ro "$APP"
  say "changed: $LSD (c75cp block), $LUA (mm-ipod launcher); added: $D"
  say "INSTALL=PASS"
  say "DONE - restart the MMI (hold the volume knob + upper-right soft key ~10 s)"
}

undo() {
  rollback_edits
  rm -f -- "${LSD:?}.c75tmp" "${LUA:?}.c75tmp"
  for f in $PAYLOAD VERSION bundles.properties rgi-table.txt lsd-block.txt c75; do rm -f -- "${D:?}/${f:?}"; done
  ro "$SYS"; ro "$APP"
  say "AUTO_ROLLBACK=PASS (originals restored)"
}

# ---- uninstall ---------------------------------------------------------------------------
uninstall() {
  LOG=$S/uninstall.log
  installed || [ -f "$BK/MANIFEST" ] || fail "not installed"
  rw "$APP" || fail "cannot remount $APP writable"
  rw "$SYS" || { ro "$APP"; fail "cannot remount $SYS writable"; }
  bad=0
  for line in $(sed 's/ /|/g' "$BK/MANIFEST"); do
    want=$(echo "$line" | cut -d'|' -f1); name=$(echo "$line" | cut -d'|' -f2); dest=$(echo "$line" | cut -d'|' -f3)
    [ "$(sha1 "$BK/$name")" = "$want" ] || { say "ERROR backup $name is damaged; $dest left as is"; bad=1; continue; }
    cp -p "$BK/$name" "$dest.c75tmp" && mv "$dest.c75tmp" "$dest" || { say "ERROR restore $dest"; bad=1; continue; }
    [ "$(sha1 "$dest")" = "$want" ] && say "PASS restored $dest" || { say "ERROR $dest differs after restore"; bad=1; }
  done
  [ $bad = 0 ] || { ro "$SYS"; ro "$APP"; fail "uninstall incomplete; $D kept"; }
  mkdir -p "$S/last-backup" && cp -p "$BK"/* "$S/last-backup/" 2>/dev/null
  rm -rf -- "${D:?}"
  rm -f -- "${S:?}/bootcount" "${S:?}/SAFE_MODE"
  ro "$SYS"; ro "$APP"
  say "UNINSTALL=PASS (a copy of the backup stays in $S/last-backup)"
  say "DONE - restart the MMI"
}

# ---- options and switches -----------------------------------------------------------------
setopt() {
  installed || fail "not installed"
  case "$1" in *=*) ;; *) fail "use: set key=value";; esac
  k=${1%%=*}; v=${1#*=}
  echo "$k" | grep -q '^[a-z_][a-z0-9_]*$' || fail "bad key $k"
  rw "$APP" || fail "cannot remount $APP writable"
  grep -v "^$k=" "$D/c75cp.conf" > "$D/c75cp.conf.tmp" && echo "$k=$v" >> "$D/c75cp.conf.tmp" &&
    mv "$D/c75cp.conf.tmp" "$D/c75cp.conf"
  ro "$APP"
  case "$k" in
    rg*|native_*|clustermap) say "set $k=$v (applies at the next iPhone connection)";;
    *) say "set $k=$v (applies within about 5 seconds)";;
  esac
}

switch() {
  installed || fail "not installed"
  rw "$APP" || fail "cannot remount $APP writable"
  if [ "$1" = off ]; then touch "$D/disable"; say "disabled (stock behaviour after a restart)"
  else rm -f -- "${D:?}/disable"; say "enabled (after a restart)"; fi
  ro "$APP"
}

status() {
  if installed; then say "installed: $(cat $D/VERSION)$( [ -f $D/disable ] && echo ', DISABLED')"; else say "not installed"; fi
  [ -f "$S/SAFE_MODE" ] && say "SAFE MODE: $(cat $S/SAFE_MODE)  (fix the cause, then: sh c75cp.sh reset-guard)"
  say "HMI boot count: $(cat $S/bootcount 2>/dev/null || echo -)"
  [ -f /dev/shmem/c75cp-mmipod.skipped ] && say "mm-ipod: $(cat /dev/shmem/c75cp-mmipod.skipped)"
  [ -f "$S/STALLED" ] && say "WATCHDOG fired earlier: $(cat $S/STALLED) (mm-ipod runs stock until reset-guard)"
  if [ -d "$APP/c75map" ] || [ -f "$S/MAP_SAFE_MODE" ]; then
    say "--- cluster map (details: sh /mnt/app/c75map/c75map.sh status)"
    [ -f "$S/MAP_SAFE_MODE" ] && say "MAP SAFE MODE: $(cat $S/MAP_SAFE_MODE)  (fix the cause, then: sh c75cp.sh reset-guard)"
    [ -f "$SHM/c75cp-map.inert" ] && say "map inert until the next restart: $(cat $SHM/c75cp-map.inert)"
    say "map guard: boots with bad sessions $(cat $S/map-bad-boots 2>/dev/null || echo 0) of 3," \
        "bad sessions in a row this boot $(cat $SHM/c75cp-map.bad 2>/dev/null || echo 0) of 2"
  fi
  say "--- native (mm-ipod)"; cat /dev/shmem/c75cp-native.status 2>/dev/null || say "no status yet (connect the iPhone)"
  tail -8 "$S/native.log" 2>/dev/null
  say "--- HMI bundle"; tail -8 "$S/java.log" 2>/dev/null || say "no log yet"
  [ -f "$D/c75cp.conf" ] && { say "--- options"; grep -v '^#' "$D/c75cp.conf" | grep '='; }
}

resetguard() {
  rm -f -- "${S:?}/SAFE_MODE" "${S:?}/STALLED" "${S:?}/bootcount"
  rm -f -- /dev/shmem/c75cp-mmipod.pending /dev/shmem/c75cp-mmipod.skipped /dev/shmem/c75cp-ident.rejected
  rm -f -- "${S:?}/MAP_SAFE_MODE" "${S:?}/map-bad-boots"
  rm -f -- "${SHM:?}/c75cp-map.inert" "${SHM:?}/c75cp-map.starts" "${SHM:?}/c75cp-map.bad"
  say "safe mode cleared (c75cp and the cluster map)"
}

collect() {
  out=$HERE/collect-$(train | sed 's/[^A-Za-z0-9_]/_/g')
  case "$HERE" in /fs/sda*|/fs/sdb*) [ -z "$C75_ROOT" ] && mount -uw "$(echo "$HERE" | cut -d/ -f1-3)" 2>/dev/null;; esac
  mkdir -p "$out" || fail "mkdir $out (is the SD card writable?)"
  for f in "$DRIVER" "$APP/eso/lib/libairplay.so" /proc/boot/libc.so.3 /ifs/lsd.jxe "$LSD" "$LUA" "$BUNDLES" \
           "$SYS/etc/mm/iap2.cfg" "$TRAINFILE"; do
    [ -f "$f" ] && cp "$f" "$out/" && say "copied $f"
  done
  sync
  case "$HERE" in /fs/sda*|/fs/sdb*) [ -z "$C75_ROOT" ] && mount -ur "$(echo "$HERE" | cut -d/ -f1-3)" 2>/dev/null;; esac
  say "Files are Audi/Harman/QNX property: use them to port, do not publish them."
}

case "$1" in
  check) check;;
  install) install;;
  uninstall) uninstall;;
  status) status;;
  set) setopt "$2";;
  disable) switch off;;
  enable) switch on;;
  reset-guard) resetguard;;
  collect) collect;;
  *) sed -n '3,15p' "$0";;
esac
