#!/bin/ksh
# SPDX-License-Identifier: GPL-3.0-or-later
# Started by usblauncher instead of mm-ipod (same arguments). Preloads libc75cp.so into
# mm-ipod unless switched off, in safe mode, or after 3 starts in a row that never
# reached an accepted iPhone identification (crash guard, reset at every reboot).
D=/mnt/app/c75cp
S=/mnt/ota/c75cp
P=/dev/shmem/c75cp-mmipod.pending
if [ -f $D/libc75cp.so ] && [ ! -f $D/disable ] && [ ! -f $S/SAFE_MODE ] && [ ! -f /dev/shmem/c75cp-ident.rejected ] && [ ! -f $S/STALLED ]; then
  n=$(cat $P 2>/dev/null)
  case "$n" in [0-9]|[0-9][0-9]) ;; *) n=0;; esac
  if [ $n -lt 3 ]; then
    echo $((n+1)) > $P
    LD_PRELOAD=$D/libc75cp.so exec mm-ipod "$@"
  fi
  echo "3 mm-ipod starts without an accepted identification: stock until reboot" > /dev/shmem/c75cp-mmipod.skipped
fi
exec mm-ipod "$@"
