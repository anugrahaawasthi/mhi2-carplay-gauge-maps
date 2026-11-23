#!/bin/sh
# SPDX-License-Identifier: GPL-3.0-or-later
# mhi2-c75-carplay emergency script for the SD card: no laptop, no SSH needed.
# Copy it to the SD card as /mod/ssh/sshd_install.sh, the script M.I.B.'s green-menu entry
# "install SSHD server on unit" runs. Pressing that entry then:
#   1. collects logs into a new folder c75cp-logs-N on the card;
#   2. removes the CarPlay cluster map (c75map) if any part of it is installed, using the
#      c75map.sh in /c75map on the card, or the installed one.
# Restart the MMI afterwards. It does not touch c75cp's turn-by-turn or c75ssh.
export PATH=/proc/boot:/bin:/usr/bin:/usr/sbin:/sbin:/mnt/app/armle/bin:/mnt/app/armle/sbin:/mnt/app/armle/usr/bin:/mnt/app/armle/usr/sbin
SD=/net/mmx/fs/sda0
mount -uw $SD 2>/dev/null
N=1; while [ -d $SD/c75cp-logs-$N ]; do N=$((N+1)); done
O=$SD/c75cp-logs-$N
mkdir -p $O
echo "c75cp rescue: logs to $O"
cp /dev/shmem/c75cp-* $O/ 2>/dev/null
cp /dev/shmem/iap2.log* $O/ 2>/dev/null
cp /dev/shmem/altscreen111.log /dev/shmem/mibr-* /dev/shmem/c75map-* $O/ 2>/dev/null
ls -la /dev/shmem > $O/shmem-ls.txt 2>&1
cp -R /mnt/ota/c75cp $O/ota-c75cp 2>/dev/null
pidin -f aenA > $O/pidin.txt 2>&1
sloginfo > $O/sloginfo.txt 2>&1
ifconfig -a > $O/ifconfig.txt 2>&1
date > $O/date.txt 2>&1

# the cluster map: run its uninstall from RAM (it deletes /mnt/app/c75map, its own folder)
R=""
[ -f $SD/c75map/c75map.sh ] && R=$SD/c75map/c75map.sh
[ -z "$R" ] && [ -f /mnt/app/c75map/c75map.sh ] && R=/mnt/app/c75map/c75map.sh
if [ -n "$R" ]; then
  cp "$R" /dev/shmem/c75map-rescue.sh
  ksh /dev/shmem/c75map-rescue.sh uninstall > $O/map-uninstall.txt 2>&1
  cat $O/map-uninstall.txt
else
  echo "c75cp rescue: no c75map.sh found (map not installed?)"
fi
sync
mount -ur $SD 2>/dev/null
echo "c75cp rescue: DONE - restart the MMI"
