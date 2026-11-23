#!/bin/sh
# SPDX-License-Identifier: GPL-3.0-or-later
# Dry runs of install/c75map.sh on a fake unit (a temp folder standing in for /mnt/app,
# /mnt/system, /mnt/ota). The JSON and firewall files are made-up stand-ins with the same
# layout and anchor lines as the real ones; no Audi file is used.
#   sh tests/map_install_test.sh out/c75map
set -u
PKG=$(cd "$1" && pwd)
SH=${C75_TEST_SHELL:-ksh}
command -v "$SH" >/dev/null || SH=sh
T=$(mktemp -d /tmp/c75maptest.XXXXXX)
trap 'rm -rf -- "${T:?}"' EXIT
fails=0
ok() { if "$@"; then :; else echo "FAIL: $*"; fails=$((fails+1)); fi; }
has() { grep -q -- "$1" "$2"; }
same() { cmp -s "$1" "$2"; }
lines() { grep -c -- "$1" "$2"; }

cat > "$T/jsonlint" <<'EOF'
#!/bin/sh
# stand-in for the unit's jsonlint: jsonlint --file F
[ "$1" = --file ] || exit 2
[ -n "${FAKE_LINT_REJECT:-}" ] && grep -q "$FAKE_LINT_REJECT" "$2" && exit 1
python3 -I -c 'import json,sys,re; json.loads("".join(l for l in open(sys.argv[1]) if not re.match(r"\s*#", l)))' "$2" 2>/dev/null
EOF
chmod 755 "$T/jsonlint"

mkunit() {
  rm -rf -- "${T:?}/root" "${T:?}/sd"
  R=$T/root
  mkdir -p "$R/mnt/app/c75cp" "$R/mnt/app/eso/lib" "$R/mnt/system/etc/eso/production" "$R/mnt/ota" "$T/sd"
  echo 0.1.8 > "$R/mnt/app/c75cp/VERSION"
  printf 'debug=1\nclustermap=off   # comment\n' > "$R/mnt/app/c75cp/c75cp.conf"
  echo "stand-in airplay library" > "$R/mnt/app/eso/lib/libairplay.so"
  cat > "$R/mnt/system/etc/eso/production/smartphone_integrator.json" <<'EOF'
{
    ############################
    # stand-in, comment lines like the unit's file
    ############################
    "version":1,
    "children":{
        "androidauto":{
            "exec":"gal",
            "path":"/mnt/app/eso/bin/apps",
            "params":"",
            "envs":[
                "LD_LIBRARY_PATH=/a:/b"
            ],
            "restartDelay":2000
        },
        "mirrorlink":{
            "exec":"ml",
            "path":"/mnt/app/eso/bin/apps",
            "params":"",
            "envs":[
                "LD_PRELOAD=/eso/lib/stock_hack.so",
                "LD_LIBRARY_PATH=/a"
            ],
            "restartDelay":2000
        },
        "carplay":{
            "exec":"dio_manager",
            "path":"/mnt/app/eso/bin/apps",
            "params":"",
            "envs":[
                "LD_LIBRARY_PATH=/a:/b:/c",
                "IPL_CONFIG_DIR_DIO_MANAGER=/etc/eso/production"
            ],
            "startupTimeout":10000,
            "restartDelay":2000
        }
    }
}
EOF
  for n in mlan0 ecm0; do
    cat > "$R/mnt/system/etc/pf.$n.conf" <<'EOF'
# stand-in firewall
ext_if = "x0"
pass in quick on $wlan_if proto udp from any to any port domain keep state
pass in quick on carplay0 proto tcp from any to any port { 5000:5001, 7000 } allow-opts
pass in quick on carplay0 proto udp from any to any port { 5353 } allow-opts
block drop in on carplay0 all
pass out on carplay0 all allow-opts
EOF
  done
  printf '# stand-in, no carplay0 here\npass out all\n' > "$R/mnt/system/etc/pf.ppp0.conf"
  cp -R "$PKG" "$T/sd/c75map"
  mkdir -p "$T/orig"
  cp "$R/mnt/system/etc/eso/production/smartphone_integrator.json" "$R/mnt/system/etc/pf."*.conf "$T/orig/"
}

AIR=$(printf 'stand-in airplay library\n' | shasum -a 1 | sed 's/ .*//')
run() {
  C75_ROOT=$T/root C75_SHA1="shasum -a 1" C75_JSONLINT=$T/jsonlint \
  C75_KNOWN_AIRPLAY="$AIR K3341_TEST" $SH "$T/sd/c75map/c75map.sh" "$@" > "$T/out" 2>&1
}

R=$T/root; D=$R/mnt/app/c75map; JSON=$R/mnt/system/etc/eso/production/smartphone_integrator.json
ETC=$R/mnt/system/etc

# a recorded "dmdt gd" (tab-separated, as the unit prints it)
printf 'displaymanager knows 2 displayables:\n\tID:\ttype:\t\tsize:\n\t16  \twindow    \t800  x 480 \t2   \t\tDISPLAYABLE_HMI\n\t33  \twindow    \t800  x 298 \t2   \t\tDISPLAYABLE_KOMBI_MAP_VIEW\n' > "$T/gd.txt"
printf '\t33  \twindow    \t1024  x 376 \t2   \t\tDISPLAYABLE_KOMBI_MAP_VIEW\n' > "$T/gd-other.txt"

# --- check / install / status / uninstall ---
mkunit
run check; ok has CHECK=PASS "$T/out"
mkdir -p "$T/root/tmp"
C75_DMDT_OUT=$T/gd.txt run check; ok has 'PASS map window 800x298 matches player.conf' "$T/out"
C75_DMDT_OUT=$T/gd-other.txt run check; ok has 'WARN map window is 1024x376' "$T/out"
printf 'nothing\n' > "$T/gd-none.txt"; C75_DMDT_OUT=$T/gd-none.txt run check; ok has 'window 33 not listed' "$T/out"
grep -q CHECK=PASS "$T/out" || cat "$T/out"
run install; ok has INSTALL=PASS "$T/out"
grep -q INSTALL=PASS "$T/out" || cat "$T/out"
for f in libc75map.so libdmdtflush.so clustermap.sh stream-player player.conf c75map.sh VERSION; do ok test -f "$D/$f"; done
ok test -x "$D/stream-player"
ok python3 -I - "$JSON" <<'EOF'
import json, sys
import re
d = json.loads("".join(l for l in open(sys.argv[1]) if not re.match(r"\s*#", l)))
cp = d["children"]["carplay"]["envs"]
assert cp[:3] == ["LD_PRELOAD=/mnt/app/c75map/libc75map.so", "ALTSCREEN111_WIDTH=800", "ALTSCREEN111_HEIGHT=298"], cp
assert cp[3:] == ["LD_LIBRARY_PATH=/a:/b:/c", "IPL_CONFIG_DIR_DIO_MANAGER=/etc/eso/production"], cp
assert d["children"]["androidauto"]["envs"] == ["LD_LIBRARY_PATH=/a:/b"]
assert d["children"]["mirrorlink"]["envs"] == ["LD_PRELOAD=/eso/lib/stock_hack.so", "LD_LIBRARY_PATH=/a"]
EOF
for n in mlan0 ecm0; do
  ok test "$(lines 'port 6031' "$ETC/pf.$n.conf")" = 1
  # the new line sits right before the first carplay0 TCP rule
  ok test "$(grep -n 'port 6031' "$ETC/pf.$n.conf" | cut -d: -f1)" = 4
done
ok same "$ETC/pf.ppp0.conf" "$T/orig/pf.ppp0.conf"
ok has 'smartphone_integrator.json' "$D/backup/MANIFEST"
run status; ok has 'preload line present' "$T/out"; ok has 'clustermap=off' "$T/out"
run install; ok has 'already installed' "$T/out"
run uninstall; ok has UNINSTALL=PASS "$T/out"
grep -q UNINSTALL=PASS "$T/out" || cat "$T/out"
ok has 'byte-exact' "$T/out"
ok same "$JSON" "$T/orig/smartphone_integrator.json"
for n in mlan0 ecm0 ppp0; do ok same "$ETC/pf.$n.conf" "$T/orig/pf.$n.conf"; done
ok test ! -d "$D"
ok test -f "$R/mnt/ota/c75cp/map-last-backup/MANIFEST"
run uninstall; ok has 'not installed' "$T/out"

# --- rollback paths: each backup copy alone, neither, folder gone, half removed ---
OB=$R/mnt/ota/c75cp/map-backup
pristine() {
  ok same "$JSON" "$T/orig/smartphone_integrator.json"
  for n in mlan0 ecm0 ppp0; do ok same "$ETC/pf.$n.conf" "$T/orig/pf.$n.conf"; done
  ok test ! -d "$D"; ok test ! -d "$OB"
}
mkunit; run install; ok has INSTALL=PASS "$T/out"
ok test -f "$OB/MANIFEST"; ok test "$(wc -l < "$OB/MANIFEST" | tr -d ' ')" = 3
ok same "$OB/smartphone_integrator.json" "$T/orig/smartphone_integrator.json"
rm -rf -- "${D:?}/backup"
run uninstall; ok has UNINSTALL=PASS "$T/out"; ok has "backup list: $OB" "$T/out"; ok has 'byte-exact' "$T/out"; pristine

mkunit; run install; rm -rf -- "${OB:?}"
run uninstall; ok has UNINSTALL=PASS "$T/out"; ok has "backup list: $D/backup" "$T/out"; pristine

mkunit; run install; rm -rf -- "${D:?}/backup" "${OB:?}"
run uninstall; ok has UNINSTALL=PASS "$T/out"; ok has 'no backup list' "$T/out"; pristine

mkunit; run install; rm -rf -- "${D:?}"          # the whole folder deleted by hand: CarPlay's line must still go
run uninstall; ok has UNINSTALL=PASS "$T/out"; pristine

mkunit; run install; cp "$T/orig/smartphone_integrator.json" "$JSON"   # JSON already put back, firewall not
run uninstall; ok has UNINSTALL=PASS "$T/out"; ok has 'has no c75map line' "$T/out"; pristine

# a JSON broken elsewhere, with a damaged /mnt/app backup copy: the /mnt/ota copy goes back
for keep in ours none; do
  mkunit; run install
  echo damaged > "$D/backup/smartphone_integrator.json"
  if [ $keep = ours ]; then sed 's/"version":1,/"version":1,,/' "$JSON" > "$JSON.x"
  else grep -v 'LD_PRELOAD=/mnt/app/c75map' "$JSON" | sed 's/"version":1,/"version":1,,/' > "$JSON.x"; fi
  mv "$JSON.x" "$JSON"
  run uninstall; ok has 'restored from' "$T/out"; ok has "$OB" "$T/out"; ok has UNINSTALL=PASS "$T/out"
  ok same "$JSON" "$T/orig/smartphone_integrator.json"
done

# --- coexistence: c75ssh adds its block after the install; uninstall keeps it ---
mkunit
run install; ok has INSTALL=PASS "$T/out"
for n in mlan0 ecm0; do
  f=$ETC/pf.$n.conf
  { sed -n '1,3p' "$f"; echo '# c75ssh begin: SSH'; echo 'pass in quick on $dbg_if proto tcp from any to ($dbg_if) port 22 keep state allow-opts'; echo '# c75ssh end'; sed -n '4,$p' "$f"; } > "$f.x" && mv "$f.x" "$f"
  { sed -n '1,3p' "$T/orig/pf.$n.conf"; echo '# c75ssh begin: SSH'; echo 'pass in quick on $dbg_if proto tcp from any to ($dbg_if) port 22 keep state allow-opts'; echo '# c75ssh end'; sed -n '4,$p' "$T/orig/pf.$n.conf"; } > "$T/want.$n"
done
run uninstall; ok has UNINSTALL=PASS "$T/out"
ok has 'other changes since the install' "$T/out"
for n in mlan0 ecm0; do ok same "$ETC/pf.$n.conf" "$T/want.$n"; done
ok same "$JSON" "$T/orig/smartphone_integrator.json"

# --- the edited JSON fails jsonlint: automatic rollback, nothing changed ---
mkunit
FAKE_LINT_REJECT=libc75map run install; ok has AUTO_ROLLBACK=PASS "$T/out"
ok has 'fails jsonlint' "$T/out"
ok same "$JSON" "$T/orig/smartphone_integrator.json"
for n in mlan0 ecm0 ppp0; do ok same "$ETC/pf.$n.conf" "$T/orig/pf.$n.conf"; done
ok test ! -f "$D/VERSION"
ok test ! -f "$D/libc75map.so"

# --- refusals: nothing is changed ---
refuse() {   # $1 reason pattern; unit already prepared
  run install; ok has "$1" "$T/out"; ok has 'check failed' "$T/out"
  ok same "$JSON" "$T/orig/smartphone_integrator.json"
  ok test ! -d "$D"
}
mkunit; sed -i.b 's|"LD_LIBRARY_PATH=/a:/b:/c"|"LD_PRELOAD=/x/other.so"|' "$JSON"; rm -f -- "${JSON:?}.b"; cp "$JSON" "$T/orig/"
refuse "CarPlay's entry already preloads"
mkunit; rm -f -- "${R:?}/mnt/app/c75cp/VERSION"; refuse 'c75cp is not installed'
mkunit; echo other > "$R/mnt/app/eso/lib/libairplay.so"; refuse 'not a build the map was verified on'
mkunit; mkdir -p "$R/mnt/app/eso/lib/gal_dualscreen"; refuse 'mib-cluster-map is installed'
mkunit; echo 'pass in quick on carplay0 proto tcp from any to any port 6031' >> "$ETC/pf.ecm0.conf"; refuse 'already opens 6031'
mkunit; sed -i.b 's|"exec":"dio_manager"|"exec":"other"|' "$JSON"; rm -f -- "${JSON:?}.b"; cp "$JSON" "$T/orig/"
refuse 'does not start dio_manager'
mkunit; printf '{"broken": \n' > "$JSON"; cp "$JSON" "$T/orig/"; refuse 'does not pass jsonlint'

# --- a damaged payload is refused before anything happens ---
mkunit; echo x >> "$T/sd/c75map/stream-player"
run install; ok has 'does not match MANIFEST.sha1' "$T/out"; ok test ! -d "$D"

# --- scripts parse ---
ok $SH -n "$PKG/c75map.sh"
ok $SH -n "$PKG/clustermap.sh"
ok $SH -n "$PKG/mib-rescue.sh"

if [ $fails = 0 ]; then echo "map installer tests: all passed"; else echo "map installer tests: $fails FAILED"; exit 1; fi
