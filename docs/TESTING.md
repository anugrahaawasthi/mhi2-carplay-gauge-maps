# Testing in the car

Every step is parked. Engine running (or a charger on the battery) for every write. Telnet or SSH stays
available even if the MMI screen does not come back, so every step below can be undone from the laptop.

## 0. Before

- `./build.sh` ends with `BUILD=PASS`; `tools/sd.sh /Volumes/CARD` ends with `SD=PASS`.
- M.I.B. is on the same card (rescue path) and your own backups are on the laptop.
- CarPlay works on a cable and an Apple Maps route starts. Write down what the cluster shows today
  during a CarPlay route (photo): that is the baseline.

## One USB port? Swap, don't restart

On many C7.5 cars the D-Link adapter and the iPhone share the MMI's USB port. That is fine: the
status and logs live in `/dev/shmem` (RAM) until the MMI restarts. Install and check over Ethernet,
swap to the iPhone and test, swap back and read `c75 status`. Do not restart the MMI in between, or
the logs of the test are gone.

## 1. Read-only

```
tools/unit.py c75 check          # expect CHECK=PASS
tools/unit.py run 'LD_PRELOAD=/fs/sda0/c75cp/libc75cp.so /bin/ls /fs/sda0/c75cp; echo loaded=$?'
```
The second line loads the library into a harmless program (RAM only): expect the file list and
`loaded=0`. It proves QNX accepts the library before anything is installed.

## 2. Install, restart, does everything still work?

```
tools/unit.py c75 install        # expect INSTALL=PASS
```
Restart the MMI. Check: MMI boots normally, radio/media/phone/navigation work, CarPlay connects.
`tools/unit.py c75 status` should show `attached=1`, `ident_added=1`, `accepted=1`, `start_ok=1`.

If CarPlay does not connect: `tools/unit.py c75 status` (copy the output), then `c75 disable` and
restart. If the MMI does not come back: `tools/unit.py c75 uninstall` and restart.

## 3. A route, parked

Start an Apple Maps route to somewhere a few turns away. Switch the cluster to its navigation tab.
Look at the cluster and the HUD, take photos, and run `c75 status`: `rx_5201` and `rx_5202` should rise.
Then end the route: the cluster and HUD should clear.

Also try: start a factory navigation route (CarPlay must step back), reverse camera, a phone call
during a route, unplug and replug the iPhone.

## 4. Arrows without a route

```
tools/unit.py run 'echo 250 13 192 -1 > /fs/tmpfs/c75cp-test'    # right turn in 250 m
tools/unit.py run 'echo 250 13 64 -1 > /fs/tmpfs/c75cp-test'     # left
tools/unit.py run 'echo 0 > /fs/tmpfs/c75cp-test'                # clear
```

## 5. Uninstall and reinstall

```
tools/unit.py c75 uninstall      # expect UNINSTALL=PASS (byte-for-byte restore, checked)
```
Restart, confirm stock behaviour, then install again.

## 6. On the road

Only when you choose to. With `capture=1` the factory arrows are logged to
`/mnt/ota/c75cp/rgi-capture.log`, which settles any arrow that draws wrong.

## 7. CarPlay map on the cluster (c75map), in stages, parked

Each stage is one change; go to the next only when the one before is clean. Rollback at any point:
`c75 set clustermap=off` (next connection), or `sh /mnt/app/c75map/c75map.sh uninstall` + restart.

1. **Check (read-only).** `sh /fs/sda0/c75map/c75map.sh check`: expect `CHECK=PASS`, the player's
   libraries found, and `dmdt` reporting window 33 at 800x298 (open the map in the cluster once first).
2. **Install, map still off.** `c75map.sh install` → `INSTALL=PASS`; restart. CarPlay, Android Auto
   (if you use it), radio, phone, factory nav: all as before. `c75map.sh status`: preload line present,
   one firewall line per file.
3. **verify.** `c75 set clustermap=verify`, reconnect the iPhone. `/mnt/ota/c75cp/map.log` ends with
   `c75cp verify: ALL GATES PASSED`. CarPlay unchanged.
4. **passive.** `c75 set clustermap=passive`, reconnect. Hooks in, nothing shown; CarPlay, Siri, calls,
   audio, a parked Apple Maps route with arrows on the cluster/HUD: all as before. Unplug/replug once.
5. **on.** iPhone: Settings → General → CarPlay → the car → **Forget This Car**. `c75 set
   clustermap=on`, restart the MMI, plug in and set CarPlay up again. Expect the log to show the
   second display set up (`stream111 SETUP accepted`) and the cluster's map window to show CarPlay's
   map within a few seconds. Then: a parked route (map plus HUD arrows), unplug/replug, reverse
   camera, a call, a factory navigation route, and switching the cluster's view with the left wheel.
   The kill switch: three plug-ins within two minutes make the map inert until the next restart.

