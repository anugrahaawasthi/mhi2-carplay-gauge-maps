#!/bin/sh
# SPDX-License-Identifier: GPL-3.0-or-later
# Dry runs of install/c75cp.sh on a fake unit (a temp folder standing in for /mnt/app,
# /mnt/system, /mnt/ota). The files here are made-up stand-ins with the same anchor
# lines as the real ones; no Audi file is used.
#   sh tests/install_test.sh out/c75cp
set -u
PKG=$(cd "$1" && pwd)
H=$(cd "$(dirname "$0")" && pwd)
SH=${C75_TEST_SHELL:-ksh}
command -v "$SH" >/dev/null || SH=sh
T=$(mktemp -d /tmp/c75test.XXXXXX)
trap 'rm -rf -- "${T:?}"' EXIT
fails=0
ok() { if "$@"; then :; else echo "FAIL: $*"; fails=$((fails+1)); fi; }
has() { grep -q -- "$1" "$2"; }

mkunit() {
  rm -rf -- "${T:?}/root" "${T:?}/rcc" "${T:?}/sd"
  mkdir -p "$T/root/mnt/app/eso/hmi/lsd" "$T/root/mnt/app/armle/lib/dll" "$T/root/mnt/system/etc/mm" \
           "$T/root/mnt/ota" "$T/rcc/mnt/efs-persist/SWDL" "$T/sd"
  cat > "$T/root/mnt/app/eso/hmi/lsd/lsd.sh" <<'EOF'
#!/bin/sh
VMOPTIONS="$VMOPTIONS -Dexample=1"
BOOTCLASSPATH="$BOOTCLASSPATH:$LSD_DIR/lsd.jxe"
on -p 12 /ifs/jre/bin/j9 $VMOPTIONS -Xbootclasspath:$BOOTCLASSPATH -jxe:$LSD_DIR/lsd.jxe &
EOF
  cat > "$T/root/mnt/system/etc/usblauncher_otg.lua" <<'EOF'
-- example
function start_ipod()
          return "mm-ipod -d iap2,config=/etc/mm/iap2.cfg,probe -t usbdevice,path=/dev/io-usb/otg_dev -l /dev/shmem/iap2.log  -"
      -- driver"mm-ipod -d iap2,config=/etc/mm/iap2.cfg,probe -l /dev/console  -vvvvvv";
end
EOF
  printf 'Bundle.Startup.Autostart = A,B,C\nA=x.A\n' > "$T/root/mnt/app/eso/hmi/lsd/bundles.properties"
  head -c 739925 /dev/zero > "$T/root/mnt/app/armle/lib/dll/ipod-drvr-iap2.so"
  printf 'MHI2_US_AU57x_K3341\n44c71087\n' > "$T/rcc/mnt/efs-persist/SWDL/CachedTrain.txt"
  cp -R "$PKG" "$T/sd/c75cp"
  cp "$T/root/mnt/app/eso/hmi/lsd/lsd.sh" "$T/lsd.orig"
  cp "$T/root/mnt/system/etc/usblauncher_otg.lua" "$T/lua.orig"
}

run() { C75_ROOT=$T/root C75_RCC=$T/rcc C75_SHM=$T/shm C75_SHA1="shasum -a 1" $SH "$T/sd/c75cp/c75cp.sh" "$@" > "$T/out" 2>&1; }

APP=$T/root/mnt/app; D=$APP/c75cp; LSD=$APP/eso/hmi/lsd/lsd.sh; LUA=$T/root/mnt/system/etc/usblauncher_otg.lua

# --- check / install ---
mkunit
run check; ok has CHECK=PASS "$T/out"
run install; ok has INSTALL=PASS "$T/out"
[ -f "$T/out" ] && grep -q INSTALL=PASS "$T/out" || cat "$T/out"
ok test -f "$D/libc75cp.so"
ok test -f "$D/VERSION"
ok has 'c75cp begin' "$LSD"
ok has 'sh /mnt/app/c75cp/mm-ipod-c75.sh -d iap2,' "$LUA"
ok has 'driver"mm-ipod -d iap2' "$LUA"                     # the commented line is untouched
ok has '^Bundle.Startup.Autostart = A,B,C,C75CP$' "$D/bundles.properties"
ok has '^C75CP=c75.carplay.Activator$' "$D/bundles.properties"
ok has '^Bundle.Startup.Autostart = A,B,C$' "$APP/eso/hmi/lsd/bundles.properties"   # stock list untouched
ok $SH -n "$LSD"
# the c75cp block comes right before the j9 line
ok test "$(grep -n 'c75cp end' "$LSD" | cut -d: -f1)" -lt "$(grep -n '^on -p 12' "$LSD" | cut -d: -f1)"
run install; ok has 'already installed' "$T/out"

# --- the boot guard in lsd.sh, with its paths moved into the temp folder ---
sed -n '/c75cp begin/,/c75cp end/p' "$LSD" | sed "s|/mnt/app/c75cp|$D|; s|/mnt/ota/c75cp|$T/ota|" > "$T/guard.sh"
mkdir -p "$T/ota"
guard() { BOOTCLASSPATH=x VMOPTIONS=y; . "$T/guard.sh"; echo "$BOOTCLASSPATH|$VMOPTIONS"; }
for i in 1 2 3; do r=$(guard); ok test "$r" = "x:$D/c75cp.jar|y -Dlsd.bundles=$D/bundles.properties"; done
r=$(guard); ok test "$r" = "x|y"; ok test -f "$T/ota/SAFE_MODE"
rm -f -- "${T:?}/ota/SAFE_MODE"; echo 0 > "$T/ota/bootcount"
r=$(guard); ok test "$r" != "x|y"
touch "$D/disable"; r=$(guard); ok test "$r" = "x|y"; rm -f -- "${D:?}/disable"

# --- the mm-ipod launcher, with a stand-in mm-ipod ---
mkdir -p "$T/bin"
printf '#!/bin/sh\necho "LD_PRELOAD=${LD_PRELOAD:-} ARGS=$*"\n' > "$T/bin/mm-ipod"; chmod +x "$T/bin/mm-ipod"
sed "s|/mnt/app/c75cp|$D|; s|/mnt/ota/c75cp|$T/ota|; s|/dev/shmem/|$T/shm-|g" "$D/mm-ipod-c75.sh" > "$T/launch.sh"
for i in 1 2 3; do r=$(PATH=$T/bin:$PATH $SH "$T/launch.sh" -d iap2,x); ok test "$r" = "LD_PRELOAD=$D/libc75cp.so ARGS=-d iap2,x"; done
r=$(PATH=$T/bin:$PATH $SH "$T/launch.sh" -d iap2,x); ok test "$r" = "LD_PRELOAD= ARGS=-d iap2,x"   # 3 starts without identification
echo 0 > "$T/shm-c75cp-mmipod.pending"
r=$(PATH=$T/bin:$PATH $SH "$T/launch.sh" -d iap2,x); ok test "$r" = "LD_PRELOAD=$D/libc75cp.so ARGS=-d iap2,x"
echo 1 > "$T/shm-c75cp-ident.rejected"
r=$(PATH=$T/bin:$PATH $SH "$T/launch.sh" -d iap2,x); ok test "$r" = "LD_PRELOAD= ARGS=-d iap2,x"

# --- options ---
run set street=0; ok has '^street=0$' "$D/c75cp.conf"
ok test "$(grep -c '^street=' "$D/c75cp.conf")" = 1
run set 'bad key=1'; ok has ERROR "$T/out"
run disable; ok test -f "$D/disable"
run enable; ok test ! -f "$D/disable"
run status; ok has 'installed: ' "$T/out"

# --- the cluster map's guard: shown by status, cleared by reset-guard (car 2026-11-24: the map
# was off and c75 status said nothing) ---
mkdir -p "$T/root/mnt/ota/c75cp" "$T/shm" "$APP/c75map"
echo 'bad CarPlay sessions with the cluster map on 3 boots' > "$T/root/mnt/ota/c75cp/MAP_SAFE_MODE"
echo 3 > "$T/root/mnt/ota/c75cp/map-bad-boots"
echo '2 CarPlay sessions in a row ended within 20 s without cluster video' > "$T/shm/c75cp-map.inert"
echo 2 > "$T/shm/c75cp-map.bad"; echo 1 > "$T/shm/c75cp-map.starts"
run status
ok has 'MAP SAFE MODE: bad CarPlay sessions with the cluster map on 3 boots' "$T/out"
ok has 'map inert until the next restart: 2 CarPlay sessions' "$T/out"
ok has 'boots with bad sessions 3 of 3, bad sessions in a row this boot 2 of 2' "$T/out"
run reset-guard; ok has 'cleared (c75cp and the cluster map)' "$T/out"
for f in "$T/root/mnt/ota/c75cp/MAP_SAFE_MODE" "$T/root/mnt/ota/c75cp/map-bad-boots" \
         "$T/shm/c75cp-map.inert" "$T/shm/c75cp-map.bad" "$T/shm/c75cp-map.starts"; do ok test ! -e "$f"; done
run status; ok has 'boots with bad sessions 0 of 3, bad sessions in a row this boot 0 of 2' "$T/out"
ok test "$(grep -c 'MAP SAFE MODE' "$T/out")" = 0
rm -rf -- "${APP:?}/c75map"
run status; ok test "$(grep -c -- '--- cluster map' "$T/out")" = 0     # no map installed, no map section

# --- uninstall: byte-for-byte originals ---
run uninstall; ok has UNINSTALL=PASS "$T/out"
ok cmp -s "$LSD" "$T/lsd.orig"
ok cmp -s "$LUA" "$T/lua.orig"
ok test ! -d "$D"
run uninstall; ok has 'not installed' "$T/out"

# --- refusals leave the unit untouched ---
mkunit; echo 'on -p 12 /ifs/jre/bin/j9 again' >> "$LSD"
run install; ok has 'nothing was changed' "$T/out"; ok test ! -d "$D/backup" -o ! -f "$D/VERSION"
mkunit; printf 'MHI2_ER_AU37x_P5089\n' > "$T/rcc/mnt/efs-persist/SWDL/CachedTrain.txt"
run install; ok has 'FAIL train' "$T/out"; ok cmp -s "$LSD" "$T/lsd.orig"
mkunit; echo tampered >> "$T/sd/c75cp/libc75cp.so"
run install; ok has 'does not match MANIFEST' "$T/out"; ok cmp -s "$LSD" "$T/lsd.orig"; ok cmp -s "$LUA" "$T/lua.orig"
mkunit; echo 'LD_PRELOAD=/mnt/app/root/hooks/libk3663-rgi.so' >> "$LSD"
run install; ok has 'another mod' "$T/out"
mkunit; head -c 1000 /dev/zero > "$APP/armle/lib/dll/ipod-drvr-iap2.so"
run check; ok has 'FAIL iAP2 driver size' "$T/out"

[ $fails = 0 ] && echo "installer tests: PASS" || { echo "installer tests: $fails FAILED"; exit 1; }
