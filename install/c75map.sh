#!/bin/ksh
# SPDX-License-Identifier: GPL-3.0-or-later
# CarPlay map on the cluster for mhi2-c75-carplay. Runs ON the head unit (QNX 6.5, ksh).
#
#   sh c75map.sh check       read-only: can the map be installed on this unit?
#   sh c75map.sh install     back up, then: CarPlay's entry in smartphone_integrator.json gets
#                            LD_PRELOAD=/mnt/app/c75map/libc75map.so (+ the window size), the
#                            firewall gets one line for TCP 6031 on carplay0, the files go to
#                            /mnt/app/c75map. Active after an MMI restart.
#   sh c75map.sh uninstall   take both edits out again (byte-exact when nothing else changed
#                            those files since), delete /mnt/app/c75map
#   sh c75map.sh status
#
# The map itself is switched with c75cp's option file:  c75 set clustermap=off|verify|passive|on
# (off until you choose otherwise; verify and passive never show anything on the cluster).
# It applies at the next iPhone connection. Requires c75cp (mhi2-c75-carplay) installed.

APP=${C75_ROOT:-}/mnt/app
SYS=${C75_ROOT:-}/mnt/system
OTA=${C75_ROOT:-}/mnt/ota
D=$APP/c75map
BK=$D/backup
S=$OTA/c75cp
OB=$S/map-backup        # second backup copy, on the separate persistent /mnt/ota partition
JSON=$SYS/etc/eso/production/smartphone_integrator.json
JSONLINT=${C75_JSONLINT:-$APP/eso/bin/jsonlint}
LINT_LD=/proc/boot:/lib:/lib/dll:/usr/lib:/mnt/app/root/lib-target:/mnt/app/usr/lib:/mnt/app/armle/lib:/mnt/app/armle/lib/dll:/mnt/app/armle/usr/lib:/eso/lib:/mnt/app/eso/lib
AIRPLAY=$APP/eso/lib/libairplay.so
HERE=$(cd "$(dirname "$0")" && pwd)
PAYLOAD="libc75map.so libdmdtflush.so clustermap.sh stream-player player.conf c75map.sh"
PRELOAD=/mnt/app/c75map/libc75map.so
PF_TCP='^pass in quick on carplay0 proto tcp '
PF_MARK='# c75map: CarPlay cluster map'
PF_RULE="pass in quick on carplay0 proto tcp from any to any port 6031 allow-opts $PF_MARK"

# Deletion safety: fixed literal folders; every delete uses ${VAR:?}.
case "$D" in */mnt/app/c75map) ;; *) echo "ERROR: unexpected install folder '$D'"; exit 1;; esac
case "$BK" in */mnt/app/c75map/backup) ;; *) echo "ERROR: unexpected backup folder '$BK'"; exit 1;; esac
case "$OB" in */mnt/ota/c75cp/map-backup) ;; *) echo "ERROR: unexpected backup folder '$OB'"; exit 1;; esac

# libairplay.so builds the hook is verified against (it re-checks SHA-256 itself at every start)
KNOWN_AIRPLAY=${C75_KNOWN_AIRPLAY:-"
71310df9e6bc4f02906678b506269274fae5b627 K3341_MU1426
"}

say() { echo "$*"; if [ -n "$LOG" ]; then echo "$*" >> "$LOG"; fi; return 0; }
fail() { say "ERROR: $*"; exit 1; }
sha1() {
  if [ -n "$C75_SHA1" ]; then $C75_SHA1 "$1" 2>/dev/null | sed 's/ .*//'; return; fi
  # RCC resolves /tmp as its own; on the MMX it is a link to /dev/shmem
  case "$1" in /net/*) p=$1;; /tmp/*) p=/net/mmx/dev/shmem/${1#/tmp/};; *) p=/net/mmx$1;; esac
  on -f rcc /usr/bin/sha1sum "$p" 2>/dev/null | sed 's/ .*//'
}
count() { c=$(grep -c -- "$1" "$2" 2>/dev/null); echo "${c:-0}"; }
rw() { [ -n "$C75_ROOT" ] && return 0; mount -uw "$1" 2>/dev/null; }
ro() { [ -n "$C75_ROOT" ] && return 0; sync; mount -ur "$1" 2>/dev/null; }
installed() { [ -f "$D/VERSION" ]; }
lint() { LD_LIBRARY_PATH=$LINT_LD $JSONLINT --file "$1" >/dev/null 2>&1; }

# window size for CarPlay: GAL_PLAYER_WINDOW in the payload's player.conf
size() { sed -n 's/^GAL_PLAYER_WINDOW=\([0-9]*x[0-9]*\).*/\1/p' "$1" | sed -n '$p'; }

# line numbers: "carplay": entry, and its "envs":[ line (must follow within the entry)
cp_line() { grep -n '^ *"carplay" *: *{' "$JSON" | cut -d: -f1; }
envs_line() {
  n=$1; i=0
  while [ $i -lt 12 ]; do
    n=$(expr $n + 1); i=$(expr $i + 1)
    l=$(sed -n "${n}p" "$JSON")
    case "$l" in *'"envs"'*'['*) echo $n; return 0;; *'}'*) return 1;; esac
  done
  return 1
}

# CarPlay's entry: from its "carplay":{ line to the closing brace at the same indentation
carplay_entry() {
  ind=$(sed -n "${1}p" "$JSON" | sed 's/^\( *\).*/\1/')
  sed -n "${1},\$p" "$JSON" | sed -n "1,/^${ind}}/p"
}

pf_files() {
  for pf in $SYS/etc/pf*.conf; do
    [ -f "$pf" ] && grep -q '^[^#]*carplay0' "$pf" && echo "$pf"   # a rule, not a comment
  done
}

# ---- check -----------------------------------------------------------------------------
check() {
  ok=1
  bad() { say "FAIL $*"; ok=0; }
  [ -f "$APP/c75cp/VERSION" ] && say "PASS c75cp installed ($(cat $APP/c75cp/VERSION))" ||
    bad "c75cp is not installed (the map is switched with its options; install it first)"
  a=$(sha1 "$AIRPLAY")
  kn=$(echo "$KNOWN_AIRPLAY" | grep "^$a " | cut -d' ' -f2)
  [ -n "$a" ] && [ -n "$kn" ] && say "PASS libairplay.so is a verified build ($kn)" ||
    bad "libairplay.so ${a:-missing} is not a build the map was verified on"
  [ -d "$APP/eso/lib/gal_dualscreen" ] && bad "mib-cluster-map is installed (/mnt/app/eso/lib/gal_dualscreen): uninstall it first"
  if [ -f "$JSON" ]; then
    [ -x "$JSONLINT" ] || [ -n "$C75_JSONLINT" ] || bad "jsonlint missing at $JSONLINT"
    lint "$JSON" && say "PASS smartphone_integrator.json is valid JSON" || bad "smartphone_integrator.json does not pass jsonlint"
    [ "$(count '^ *"carplay" *: *{' "$JSON")" = 1 ] || bad "expected one \"carplay\" entry in smartphone_integrator.json"
    n=$(cp_line)
    if [ -n "$n" ]; then
      sed -n "$(expr $n + 1)p" "$JSON" | grep -q '"exec" *: *"dio_manager"' || bad "the carplay entry does not start dio_manager"
      e=$(envs_line "$n") || bad "no \"envs\" list in the carplay entry"
      [ -n "$e" ] && { sed -n "$(expr $e + 1)p" "$JSON" | grep -q '^ *"' || bad "the carplay envs list is empty (unexpected layout)"; }
    fi
    # stock firmware preloads its own library into other entries (mirrorlink); only CarPlay's matters
    [ -n "$n" ] && carplay_entry "$n" | grep -q 'LD_PRELOAD' && bad "CarPlay's entry already preloads a library (another mod?)"
  else
    bad "no $JSON"
  fi
  files=$(pf_files)
  [ -n "$files" ] || bad "no firewall file with carplay0 rules"
  for pf in $files; do
    [ "$(count "$PF_TCP" "$pf")" = 1 ] || bad "$(basename $pf): expected one carplay0 TCP pass line"
    grep -q 'port 6031' "$pf" && bad "$(basename $pf) already opens 6031"
  done
  for f in /fs/sda0/gal_dualscreen.conf /fs/sdb0/gal_dualscreen.conf; do
    [ -f "${C75_ROOT:-}$f" ] && bad "$f exists: the player would use it instead of ours (remove it)"
  done
  # the player's own libraries (OpenGL ES for the picture)
  for l in libEGL.so.1 libGLESv2.so.1 libm.so.2; do
    found=""
    for dir in /proc/boot /lib /usr/lib /mnt/app/root/lib-target /mnt/app/usr/lib /mnt/app/armle/lib /mnt/app/armle/usr/lib /eso/lib /mnt/app/eso/lib; do
      [ -f "${C75_ROOT:-}$dir/$l" ] && { found=$dir; break; }
    done
    if [ -n "$found" ]; then say "PASS player library $l ($found)"
    elif [ -n "$C75_ROOT" ]; then say "INFO (test unit: $l not looked for)"
    else bad "the player needs $l, not found on this unit"; fi
  done
  dmdt_window
  installed && say "INFO c75map is installed ($(cat $D/VERSION))"
  [ $ok = 1 ] && say "CHECK=PASS" || say "CHECK=FAIL"
  [ $ok = 1 ]
}

# The cockpit's map window, from the display manager (read-only). dmdt needs the flush shim
# to print through a pipe; give it 3 s.
dmdt_window() {
  t=${C75_ROOT:-}/tmp/c75map-dmdt.$$
  if [ -n "$C75_DMDT_OUT" ]; then cp "$C75_DMDT_OUT" $t      # tests: a recorded "dmdt gd"
  elif [ -n "$C75_ROOT" ]; then say "INFO (test unit: dmdt skipped)"; return 0
  else
    [ -f "$HERE/libdmdtflush.so" ] || return 0
    ( cd /eso && LD_PRELOAD=$HERE/libdmdtflush.so LD_LIBRARY_PATH=/eso/lib:/lib:/usr/lib \
        IPL_CONFIG_DIR=/etc/eso/production exec ./bin/apps/dmdt gd > $t 2>/dev/null ) &
    p=$!
    sleep 3; kill $p 2>/dev/null; wait $p 2>/dev/null
  fi
  w=$(grep '^[ 	]*33[ 	]' $t 2>/dev/null | sed -n 1p | sed 's/[ 	][ 	]*/ /g')
  rm -f -- "${t:?}"
  want=$(size "$HERE/player.conf")
  if [ -z "$w" ]; then say "INFO dmdt: window 33 not listed (open the map in the cluster once, then check again)"
  else
    say "INFO dmdt: $w"
    got=$(echo "$w" | sed 's/.* \([0-9][0-9]*\) *x *\([0-9][0-9]*\) .*/\1x\2/')
    [ "$got" = "$want" ] && say "PASS map window $got matches player.conf" ||
      say "WARN map window is $got, player.conf says $want (set GAL_PLAYER_WINDOW in player.conf and rebuild)"
  fi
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

backup_one() {   # $1 file, $2 name: two copies (/mnt/app and /mnt/ota), each sha1-checked
  a=$(sha1 "$1"); [ -n "$a" ] || return 1
  for dir in "$BK" "$OB"; do
    cp -p "$1" "$dir/$2" || return 1
    [ "$(sha1 "$dir/$2")" = "$a" ] || return 1
    echo "$a $2 $1" >> "$dir/MANIFEST"
  done
}

restore_named() {   # $1 name in backup, $2 destination, $3 sha1: from whichever copy is intact
  for dir in "$BK" "$OB"; do
    if [ -n "$3" ] && [ "$(sha1 "$dir/$1")" = "$3" ]; then
      cp -p "$dir/$1" "$2.c75tmp" && mv "$2.c75tmp" "$2" && [ "$(sha1 "$2")" = "$3" ] &&
        { say "PASS $2 restored from $dir"; return 0; }
    fi
  done
  say "ERROR no intact backup of $1"
  return 1
}

restore_backups() {
  for line in $(sed 's/ /|/g' "$BK/MANIFEST" 2>/dev/null); do
    want=$(echo "$line" | cut -d'|' -f1); name=$(echo "$line" | cut -d'|' -f2); dest=$(echo "$line" | cut -d'|' -f3)
    [ "$(sha1 "$dest")" = "$want" ] || restore_named "$name" "$dest" "$want"
  done
}

# Proves the uninstall before anything is replaced: taking our line out of the edited copy
# must give back the original byte for byte (and nothing else may match our line).
reverts() {   # $1 edited copy, $2 pattern of our line, $3 sha1 of the original
  grep -v -- "$2" "$1" > "$1.rev" || { rm -f -- "${1:?}.rev"; return 1; }
  r=$(sha1 "$1.rev"); rm -f -- "${1:?}.rev"
  [ -n "$r" ] && [ "$r" = "$3" ]
}

install() {
  mkdir -p "$S" 2>/dev/null
  LOG=$S/map-install.log
  say "c75map install $(date 2>/dev/null)"
  installed && fail "already installed; uninstall first"
  verify_payload
  check || fail "check failed; nothing changed"
  wh=$(size "$HERE/player.conf"); W=${wh%x*}; H=${wh#*x}
  [ -n "$W" ] && [ -n "$H" ] || fail "no GAL_PLAYER_WINDOW in player.conf"
  files=$(pf_files)

  rw "$APP" || fail "cannot remount $APP writable"
  rw "$SYS" || { ro "$APP"; fail "cannot remount $SYS writable"; }
  mkdir -p "$BK" "$OB" || { ro "$SYS"; ro "$APP"; fail "mkdir $BK $OB"; }
  : > "$BK/MANIFEST"; : > "$OB/MANIFEST"
  backup_one "$JSON" smartphone_integrator.json || { undo; fail "backup smartphone_integrator.json"; }
  for pf in $files; do backup_one "$pf" "$(basename $pf)" || { undo; fail "backup $pf"; }; done
  say "PASS originals backed up to $BK and $OB (sha1 checked)"

  for f in $PAYLOAD; do cp "$HERE/$f" "$D/$f" || { undo; fail "copy $f"; }; done
  chmod 755 "$D/stream-player" "$D/clustermap.sh" "$D/c75map.sh"
  for f in $PAYLOAD; do
    [ "$(sha1 "$D/$f")" = "$(sha1 "$HERE/$f")" ] || { undo; fail "$f differs after copy"; }
  done
  say "PASS files in $D"

  # smartphone_integrator.json: one line at the top of CarPlay's envs list
  n=$(cp_line); e=$(envs_line "$n") || { undo; fail "carplay envs list not found"; }
  {
    sed -n "1,${e}p" "$JSON"
    echo "                \"LD_PRELOAD=$PRELOAD\", \"ALTSCREEN111_WIDTH=$W\", \"ALTSCREEN111_HEIGHT=$H\","
    sed -n "$(expr $e + 1),\$p" "$JSON"
  } > "$JSON.c75tmp" || { undo; fail "edit smartphone_integrator.json"; }
  lint "$JSON.c75tmp" || { rm -f -- "${JSON:?}.c75tmp"; undo; fail "the edited smartphone_integrator.json fails jsonlint"; }
  [ "$(count "LD_PRELOAD=$PRELOAD" "$JSON.c75tmp")" = 1 ] || { rm -f -- "${JSON:?}.c75tmp"; undo; fail "json edit check"; }
  reverts "$JSON.c75tmp" "\"LD_PRELOAD=$PRELOAD\"" "$(sha1 "$JSON")" ||
    { rm -f -- "${JSON:?}.c75tmp"; undo; fail "smartphone_integrator.json would not uninstall byte-exact; not changed"; }
  mv "$JSON.c75tmp" "$JSON" || { undo; fail "replace smartphone_integrator.json"; }
  say "PASS CarPlay (dio_manager) preloads $PRELOAD, window ${W}x${H}"

  # firewall: CarPlay's cluster stream comes in on TCP 6031 over the iPhone's link
  for pf in $files; do
    n=$(grep -n -- "$PF_TCP" "$pf" | cut -d: -f1)
    [ -n "$n" ] && [ "$n" -gt 1 ] || { undo; fail "unexpected layout of $pf"; }
    { sed -n "1,$(expr $n - 1)p" "$pf"; echo "$PF_RULE"; sed -n "${n},\$p" "$pf"; } > "$pf.c75tmp" ||
      { undo; fail "edit $pf"; }
    [ "$(count "$PF_MARK" "$pf.c75tmp")" = 1 ] && reverts "$pf.c75tmp" "$PF_MARK" "$(sha1 "$pf")" ||
      { rm -f -- "${pf:?}.c75tmp"; undo; fail "$(basename $pf) would not uninstall byte-exact; not changed"; }
    if [ -z "$C75_ROOT" ]; then
      a=$(/mnt/app/armle/sbin/pfctl -n -f "$pf" 2>&1); ra=$?
      b=$(/mnt/app/armle/sbin/pfctl -n -f "$pf.c75tmp" 2>&1); rb=$?
      if [ $rb != 0 ] && { [ $ra = 0 ] || [ "$a" != "$b" ]; }; then
        rm -f -- "${pf:?}.c75tmp"; undo; fail "pfctl rejects the edited $(basename $pf): $b"
      fi
    fi
  done
  for pf in $files; do mv "$pf.c75tmp" "$pf" || { undo; fail "replace $pf"; }; done
  say "PASS firewall: TCP 6031 on carplay0 in $(echo $files | wc -w | sed 's/ //g') file(s)"

  echo 1 > "$D/VERSION"
  ro "$SYS"; ro "$APP"
  say "INSTALL=PASS"
  say "The map stays off until you choose a mode, then restart the MMI:"
  say "  c75 set clustermap=verify    (checks only; CarPlay stays stock)"
}

undo() {
  restore_backups
  rm -f -- "${JSON:?}.c75tmp"
  for pf in $SYS/etc/pf*.conf; do rm -f -- "${pf:?}.c75tmp"; done
  for f in $PAYLOAD VERSION; do rm -f -- "${D:?}/${f:?}"; done
  ro "$SYS"; ro "$APP"
  say "AUTO_ROLLBACK=PASS (originals restored; the backups stay in $BK and $OB)"
}

# ---- uninstall ---------------------------------------------------------------------------
# Takes out only our line from each edited file, CarPlay's JSON first (once that line is out,
# CarPlay loads nothing from /mnt/app/c75map). When nothing else changed a file since the
# install, the result equals the backup byte for byte; when something did (c75ssh adds its
# own firewall lines), only our line goes. Works with either backup copy, or with none.
unedit() {   # $1 file, $2 pattern of our line, $3 sha1 of the original (may be empty)
  grep -v -- "$2" "$1" > "$1.c75tmp" || { rm -f -- "${1:?}.c75tmp"; return 1; }
  if [ -n "$3" ] && [ "$(sha1 "$1.c75tmp")" = "$3" ]; then
    mv "$1.c75tmp" "$1" && say "PASS $1 restored (byte-exact)"
  elif [ -n "$3" ]; then
    mv "$1.c75tmp" "$1" && say "PASS our line removed from $1 (it has other changes since the install, kept)"
  else
    mv "$1.c75tmp" "$1" && say "PASS our line removed from $1 (no backup to compare with)"
  fi
  [ "$(count "$2" "$1")" = 0 ]
}

uninstall() {
  mkdir -p "$S" 2>/dev/null
  LOG=$S/map-uninstall.log
  say "c75map uninstall $(date 2>/dev/null)"
  M=""
  [ -f "$BK/MANIFEST" ] && M=$BK
  [ -z "$M" ] && [ -f "$OB/MANIFEST" ] && M=$OB
  jl=$(count "LD_PRELOAD=$PRELOAD" "$JSON")
  pl=0; for pf in $SYS/etc/pf*.conf; do [ "$(count "$PF_MARK" "$pf")" = 0 ] || pl=1; done
  [ -n "$M" ] || [ -d "$D" ] || [ "$jl" != 0 ] || [ $pl != 0 ] || fail "not installed"
  [ -n "$M" ] && say "INFO backup list: $M/MANIFEST" || say "WARN no backup list: removing our lines only"
  rw "$APP" || fail "cannot remount $APP writable"
  rw "$SYS" || { ro "$APP"; fail "cannot remount $SYS writable"; }
  bad=0
  want=""; [ -n "$M" ] && want=$(grep ' smartphone_integrator.json ' "$M/MANIFEST" | cut -d' ' -f1)
  if [ "$jl" != 0 ]; then
    unedit "$JSON" "\"LD_PRELOAD=$PRELOAD\"" "$want" || { say "ERROR edit $JSON"; bad=1; }
  else
    say "INFO $JSON has no c75map line"
  fi
  # a JSON that fails jsonlint stops CarPlay and Android Auto: put the checked original back
  if ! lint "$JSON"; then
    say "ERROR $JSON fails jsonlint; putting the original from the backup back"
    restore_named smartphone_integrator.json "$JSON" "$want" || bad=1
  fi
  lint "$JSON" || { say "ERROR $JSON still does not pass jsonlint"; bad=1; }
  for pf in $SYS/etc/pf*.conf; do
    [ "$(count "$PF_MARK" "$pf")" = 0 ] && continue
    w=""; [ -n "$M" ] && w=$(grep " $(basename $pf) " "$M/MANIFEST" | cut -d' ' -f1)
    unedit "$pf" "$PF_MARK" "$w" || { say "ERROR edit $pf"; bad=1; }
  done
  [ $bad = 0 ] || { ro "$SYS"; ro "$APP"; fail "uninstall incomplete; $D and the backups kept"; }
  if [ -n "$M" ]; then mkdir -p "$S/map-last-backup" && cp -p "$M"/* "$S/map-last-backup/" 2>/dev/null; fi
  rm -rf -- "${D:?}"
  rm -rf -- "${OB:?}"
  ro "$SYS"; ro "$APP"
  say "UNINSTALL=PASS (a copy of the backup stays in $S/map-last-backup)"
  say "DONE - restart the MMI"
}

status() {
  if installed; then say "installed: $(cat $D/VERSION)"; else say "not installed"; fi
  m=$(sed -n 's/^clustermap=\([a-z]*\).*/\1/p' "$APP/c75cp/c75cp.conf" 2>/dev/null | sed -n '$p')
  say "clustermap=${m:-off}$( [ -f $APP/c75cp/disable ] && echo ' (c75cp DISABLED)')"
  [ -f "$S/MAP_SAFE_MODE" ] && say "MAP SAFE MODE: $(cat $S/MAP_SAFE_MODE)  (fix the cause, then: sh c75map.sh reset-guard)"
  [ -f /dev/shmem/c75cp-map.inert ] && say "inert until the next restart: $(cat /dev/shmem/c75cp-map.inert)"
  say "stream state: $(cat /tmp/mibr-carplay111.state 2>/dev/null || echo -)"
  grep -q "LD_PRELOAD=$PRELOAD" "$JSON" 2>/dev/null && say "smartphone_integrator.json: preload line present" ||
    say "smartphone_integrator.json: no preload line"
  for pf in $(pf_files); do say "$(basename $pf): $(count "$PF_MARK" "$pf") c75map line(s)"; done
  say "--- map log"; tail -12 "$S/map.log" 2>/dev/null || say "no log yet"
}

resetguard() {
  rm -f -- "${S:?}/MAP_SAFE_MODE" "${S:?}/map-bad-boots"
  rm -f -- /dev/shmem/c75cp-map.inert /dev/shmem/c75cp-map.starts /dev/shmem/c75cp-map.bad
  say "map guards cleared"
}

case "$1" in
  check) check;;
  install) install;;
  uninstall) uninstall;;
  status) status;;
  reset-guard) resetguard;;
  *) sed -n '3,16p' "$0";;
esac
