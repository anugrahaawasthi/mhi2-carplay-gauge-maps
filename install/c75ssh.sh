#!/bin/ksh
# SPDX-License-Identifier: GPL-3.0-or-later
# Key-only SSH for the MHI2 head unit, reachable from the car's own Wi-Fi hotspot and the
# D-Link Ethernet adapter, nowhere else. Runs ON the unit.
#
#   sh c75ssh.sh install KEYFILE   KEYFILE = your public key (ssh-rsa ...; this sshd is too old for ed25519)
#   sh c75ssh.sh uninstall         restore inetd.conf and the firewall files byte-for-byte
#   sh c75ssh.sh status
#
# Uses the QNX OpenSSH binaries that M.I.B. ships (on the SD card: /mod/sshd), with our own
# configuration: no passwords at all, root by key only. Firewall: adds port 22 only on the
# hotspot (from hotspot clients) and on the D-Link interface; LTE and Wi-Fi client stay closed.
# Active after the next MMI restart (the unit loads its firewall and inetd at boot).

APP=${C75_ROOT:-}/mnt/app
SYS=${C75_ROOT:-}/mnt/system
D=$APP/c75ssh
BK=$D/backup
HERE=$(cd "$(dirname "$0")" && pwd)
MIB=${C75_MIB:-$(cd "$HERE/.." && pwd)/mod/sshd}
INETD=$SYS/etc/inetd.conf
SSHENV=$APP/root/.ssh/environment
ANCHOR='port domain keep state'
MARK='# c75ssh'

# Deletion safety: the folders are fixed literals. Every delete below uses ${VAR:?}, so an
# empty variable aborts the command instead of turning into a path at the root.
case "$D" in */mnt/app/c75ssh) ;; *) echo "ERROR: unexpected install folder '$D'"; exit 1;; esac
case "$SSHENV" in */mnt/app/root/.ssh/environment) ;; *) echo "ERROR: unexpected path '$SSHENV'"; exit 1;; esac

say() { echo "$*"; return 0; }
fail() { say "ERROR: $*"; exit 1; }
sha1() {
  if [ -n "$C75_SHA1" ]; then $C75_SHA1 "$1" 2>/dev/null | sed 's/ .*//'; return; fi
  case "$1" in /net/*) p=$1;; *) p=/net/mmx$1;; esac
  on -f rcc /usr/bin/sha1sum "$p" 2>/dev/null | sed 's/ .*//'
}
count() { c=$(grep -c -- "$1" "$2" 2>/dev/null); echo "${c:-0}"; }
rw() { [ -n "$C75_ROOT" ] && return 0; mount -uw "$1" 2>/dev/null; }
ro() { [ -n "$C75_ROOT" ] && return 0; sync; mount -ur "$1" 2>/dev/null; }

backup_one() {
  cp -p "$1" "$BK/$2" || return 1
  a=$(sha1 "$1"); b=$(sha1 "$BK/$2")
  [ -n "$a" ] && [ "$a" = "$b" ] || return 1
  echo "$a $2 $1" >> "$BK/MANIFEST"
}

restore_all() {
  bad=0
  for line in $(sed 's/ /|/g' "$BK/MANIFEST" 2>/dev/null); do
    want=$(echo "$line" | cut -d'|' -f1); name=$(echo "$line" | cut -d'|' -f2); dest=$(echo "$line" | cut -d'|' -f3)
    [ "$(sha1 "$BK/$name")" = "$want" ] || { say "ERROR backup $name damaged; $dest left as is"; bad=1; continue; }
    cp -p "$BK/$name" "$dest.c75tmp" && mv "$dest.c75tmp" "$dest" && [ "$(sha1 "$dest")" = "$want" ] &&
      say "PASS restored $dest" || { say "ERROR restore $dest"; bad=1; }
  done
  return $bad
}

install() {
  key=$1
  [ -f "$key" ] || fail "public key file $key not found"
  grep -q '^ssh-rsa ' "$key" || fail "$key is not an ssh-rsa public key (this sshd only knows RSA/DSA)"
  [ -x "$MIB/usr/sbin/sshd" ] || [ -f "$MIB/usr/sbin/sshd" ] || fail "M.I.B.'s sshd not found at $MIB (keep M.I.B. on the card)"
  [ -f "$D/VERSION" ] && fail "already installed; uninstall first"
  [ "$(count "$MARK" "$INETD")" = 0 ] || fail "inetd.conf already has a c75ssh line"
  grep -q '^ssh' "$INETD" && fail "inetd.conf already starts an ssh server (M.I.B.?); remove that first"
  [ -e "$SSHENV" ] && fail "$SSHENV exists already"
  files=""
  for pf in $SYS/etc/pf*.conf; do
    [ -f "$pf" ] || continue
    [ "$(count "$ANCHOR" "$pf")" = 1 ] || fail "$(basename $pf): expected one '$ANCHOR' line"
    grep -q 'port 22 ' "$pf" && fail "$(basename $pf) already opens port 22"
    files="$files $pf"
  done
  [ -n "$files" ] || fail "no firewall files found"

  rw "$APP" || fail "cannot remount $APP writable"
  rw "$SYS" || { ro "$APP"; fail "cannot remount $SYS writable"; }
  mkdir -p "$BK" "$D/usr" || fail mkdir
  : > "$BK/MANIFEST"
  backup_one "$INETD" inetd.conf || { undo; fail "backup inetd.conf"; }
  for pf in $files; do backup_one "$pf" "$(basename $pf)" || { undo; fail "backup $pf"; }; done
  say "PASS originals backed up to $BK (sha1 checked)"

  # per folder, file by file: QNX's FAT driver shows a bogus "..." entry that breaks cp -R
  for sub in bin sbin lib libexec; do
    mkdir -p "$D/usr/$sub" || { undo; fail "mkdir $sub"; }
    for f in "$MIB/usr/$sub"/*; do
      case "$(basename "$f")" in ._*|...|.|..) continue;; esac
      [ -f "$f" ] && { cp "$f" "$D/usr/$sub/" || { undo; fail "copy $f"; }; }
    done
  done
  [ -f "$D/usr/sbin/sshd" ] && [ -f "$D/usr/bin/ssh-keygen" ] || { undo; fail "sshd binaries missing after copy"; }
  chmod 755 "$D/usr/bin/"* "$D/usr/sbin/"* "$D/usr/libexec/"* 2>/dev/null
  cp "$key" "$D/authorized_keys" && chmod 600 "$D/authorized_keys" || { undo; fail "key"; }
  cat > "$D/sshd_config" <<EOF
# c75ssh: key-only root login, nothing else
Protocol 2
HostKey /mnt/app/c75ssh/ssh_host_rsa_key
PermitRootLogin without-password
PubkeyAuthentication yes
AuthorizedKeysFile /mnt/app/c75ssh/authorized_keys
PasswordAuthentication no
PermitEmptyPasswords no
ChallengeResponseAuthentication no
UsePrivilegeSeparation no
StrictModes no
UseDNS no
PrintMotd no
LoginGraceTime 60
Subsystem sftp /mnt/app/c75ssh/sftp-wrapper
PermitUserEnvironment yes
EOF
  cat > "$D/start_sshd" <<'EOF'
#!/bin/sh
# started by inetd for each connection
export PATH=/mnt/app/c75ssh/usr/bin:/mnt/app/c75ssh/usr/sbin:/proc/boot:/bin:/usr/bin:/usr/sbin:/sbin:/mnt/app/armle/bin:/mnt/app/armle/sbin:/mnt/app/armle/usr/bin:/mnt/app/armle/usr/sbin
export LD_LIBRARY_PATH=/mnt/app/c75ssh/usr/lib:/mnt/app/root/lib-target:/eso/lib:/mnt/app/usr/lib:/mnt/app/armle/lib:/mnt/app/armle/lib/dll:/mnt/app/armle/usr/lib
exec /mnt/app/c75ssh/usr/sbin/sshd -i -f /mnt/app/c75ssh/sshd_config
EOF
  chmod 755 "$D/start_sshd"
  # sftp-server needs the bundled libcrypto; sessions otherwise start with a bare environment
  cat > "$D/sftp-wrapper" <<'EOF'
#!/bin/sh
export LD_LIBRARY_PATH=/mnt/app/c75ssh/usr/lib:/mnt/app/armle/lib:/mnt/app/armle/usr/lib
exec /mnt/app/c75ssh/usr/libexec/sftp-server "$@"
EOF
  chmod 755 "$D/sftp-wrapper"
  cat > "$D/environment" <<'EOF'
PATH=/mnt/app/c75cp:/mnt/app/c75ssh/usr/bin:/proc/boot:/bin:/usr/bin:/usr/sbin:/sbin:/mnt/app/armle/bin:/mnt/app/armle/sbin:/mnt/app/armle/usr/bin:/mnt/app/armle/usr/sbin
LD_LIBRARY_PATH=/mnt/app/c75ssh/usr/lib:/mnt/app/root/lib-target:/eso/lib:/mnt/app/usr/lib:/mnt/app/armle/lib:/mnt/app/armle/lib/dll:/mnt/app/armle/usr/lib
EOF
  mkdir -p "$APP/root/.ssh" && cp "$D/environment" "$SSHENV" || { undo; fail "ssh environment"; }
  if [ -z "$C75_ROOT" ]; then
    LD_LIBRARY_PATH=$D/usr/lib:$LD_LIBRARY_PATH $D/usr/bin/ssh-keygen -q -t rsa -b 2048 -N '' -f "$D/ssh_host_rsa_key" ||
      { undo; fail "host key generation"; }
  else
    echo fake > "$D/ssh_host_rsa_key"
  fi
  [ -s "$D/ssh_host_rsa_key" ] || { undo; fail "host key missing"; }

  # inetd: one more service line
  { cat "$INETD"; echo "$MARK: key-only SSH (sh /mnt/app/c75ssh/c75ssh.sh uninstall removes it)"
    echo "ssh        stream tcp nowait root /mnt/app/c75ssh/start_sshd in.sshd"; } > "$INETD.c75tmp" &&
    mv "$INETD.c75tmp" "$INETD" || { undo; fail "inetd.conf"; }

  # firewall: port 22 from hotspot clients, and on the D-Link interface, right after the DNS rule
  for pf in $files; do
    n=$(grep -n -- "$ANCHOR" "$pf" | cut -d: -f1)
    {
      sed -n "1,${n}p" "$pf"
      echo "$MARK begin: SSH (key only) from the car's hotspot and the D-Link adapter"
      grep -q '^wlan_if' "$pf" && echo 'pass in quick on $wlan_if proto tcp from ($wlan_if:network) to ($wlan_if) port 22 keep state allow-opts'
      grep -q '^dbg_if' "$pf" && echo 'pass in quick on $dbg_if proto tcp from any to ($dbg_if) port 22 keep state allow-opts'
      echo "$MARK end"
      sed -n "$((n+1)),\$p" "$pf"
    } > "$pf.c75tmp" || { undo; fail "edit $pf"; }
    if [ -z "$C75_ROOT" ]; then
      # the edited file must parse exactly as well as the stock one (pf.ppp0.conf names an
      # interface the car may not have, so pfctl -n can complain about the stock file too)
      a=$(/mnt/app/armle/sbin/pfctl -n -f "$pf" 2>&1); ra=$?
      b=$(/mnt/app/armle/sbin/pfctl -n -f "$pf.c75tmp" 2>&1); rb=$?
      if [ $rb != 0 ] && { [ $ra = 0 ] || [ "$a" != "$b" ]; }; then
        rm -f -- "${pf:?}.c75tmp"; undo; fail "pfctl rejects the edited $(basename $pf): $b"
      fi
    fi
  done
  for pf in $files; do mv "$pf.c75tmp" "$pf" || { undo; fail "replace $pf"; }; done
  cp "$0" "$D/c75ssh.sh" 2>/dev/null
  echo 1 > "$D/VERSION"
  ro "$SYS"; ro "$APP"
  say "INSTALL=PASS - restart the MMI, then: ssh mmi (car Wi-Fi) or ssh mmi-eth (D-Link)"
}

undo() {
  restore_all
  for pf in $SYS/etc/pf*.conf; do rm -f -- "${pf:?}.c75tmp"; done
  rm -f -- "${INETD:?}.c75tmp"
  rm -rf -- "${D:?}/usr"
  rm -f -- "${D:?}/ssh_host_rsa_key" "${D:?}/ssh_host_rsa_key.pub" "${D:?}/authorized_keys" \
           "${D:?}/sshd_config" "${D:?}/start_sshd" "${D:?}/sftp-wrapper" "${D:?}/VERSION"
  if [ -f "$D/environment" ]; then rm -f -- "${SSHENV:?}" "${D:?}/environment"; fi
  ro "$SYS"; ro "$APP"
  say "AUTO_ROLLBACK=PASS"
}

uninstall() {
  [ -f "$BK/MANIFEST" ] || fail "not installed"
  rw "$APP" || fail "cannot remount $APP writable"
  rw "$SYS" || { ro "$APP"; fail "cannot remount $SYS writable"; }
  restore_all || { ro "$SYS"; ro "$APP"; fail "uninstall incomplete; $D kept"; }
  rm -f -- "${SSHENV:?}"
  rmdir "$APP/root/.ssh" 2>/dev/null
  rm -rf -- "${D:?}"
  ro "$SYS"; ro "$APP"
  say "UNINSTALL=PASS - restart the MMI to close port 22"
}

status() {
  [ -f "$D/VERSION" ] && say "installed" || say "not installed"
  grep -n "$MARK" "$INETD" 2>/dev/null
  for pf in $SYS/etc/pf*.conf; do say "$(basename $pf): $(count "$MARK begin" "$pf") c75ssh block(s)"; done
}

case "$1" in
  install) install "$2";;
  uninstall) uninstall;;
  status) status;;
  *) sed -n '3,14p' "$0";;
esac
