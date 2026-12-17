# mhi2-carplay-gauge-maps

Apple CarPlay turn-by-turn guidance on the factory instrument cluster and head-up display of the
**Audi A6/A7 C7.5 (4G, 2016–2018)** with **MMI Navigation plus (MIB2 High / MHI2)**, drawn the way the
factory navigation draws its own: turn arrow, distance to the turn, the street you turn into, and
trip information. Start a route in Apple Maps on a cabled iPhone and the cluster and HUD follow it.

> **AI disclosure.** This project was built with AI assistance. The code, tests and documentation were
> written by Claude (Anthropic) in Claude Code, directed by the owner, who tests every step in their own
> car. Read it and test it yourself before you trust it in yours.

> **Status: alpha.** Turn-by-turn on the cluster and HUD is car-tested on `MHI2_US_AU57x_K3341` MU 1426
> (2016 A7, Apple Maps and Google Maps, town and highway). The **CarPlay map on the cluster** and the
> **steering-wheel zoom** for it are new and **not yet car-tested**: the map ships switched off and is
> tested in stages (see below and [docs/TESTING.md](docs/TESTING.md)). The last build tested in a car is
> the `v0.1.16` tag; later builds add features that have not been in a car yet.

> **At your own risk.** This puts native code into the head unit's iPhone process and a bundle into the
> MMI's Java HMI. It never writes to other control units, flashes firmware or touches licences/coding.
> A bug can still make CarPlay or the MMI misbehave. Keep a way back: the uninstall below, and
> [M.I.B.](https://github.com/Mr-MIBonk/M.I.B._More-Incredible-Bash) on an SD card.

## What it shows

| On the cluster / HUD | From CarPlay | Option (default) |
| --- | --- | --- |
| Turn arrow: turns, sharp/slight, forks, ramps, roundabouts (with exit direction), U-turns, arrival | yes | `cluster` (1) |
| Distance to the next turn, in your MMI units (mi/ft or km/m) | yes | always with the arrow |
| Street you turn into | yes | `street` (1) |
| Street you are on | yes | `current_street` (1) |
| Distance to destination | yes | `dest_distance` (1) |
| Arrival time or remaining time (follows the MMI's own choice) | yes | `trip_time` (auto) |
| Approach bargraph (cluster and HUD), starting where the iPhone prepares you | derived | `bargraph` (1) |
| Arrows instead of the compass while CarPlay navigates | — | `compass_fix` (1) |
| Cluster switches to its arrow view while CarPlay guides | — | `arrow_view` (1) |
| Lane guidance | yes | not possible: this cluster has no lane display |

It never fights the factory navigation: when the MMI's own navigation guides, CarPlay steps back.
Waze sends no guidance to cars, so Waze routes show nothing (that is Apple/Waze, not this project).
Wireless CarPlay adapters drop the guidance data; use a cable.

## CarPlay map on the cluster (experimental, off by default)

CarPlay's own map in the cluster's map window (the colour DIS between the dials), the way cars with
native CarPlay cluster support show it. A separate install, `c75map`, on top of c75cp:

- `libc75map.so`, preloaded into `dio_manager` (the CarPlay program), advertises a second display to
  the iPhone and receives its video. It is [harman-f's altscreen111 hook](https://github.com/harman-f/mhi2_altscreen_carplay)
  as shipped in [mib-cluster-map](https://github.com/MacsInSpace/mib-cluster-map), with our safety
  changes: it does nothing unless your `libairplay.so` is a build it was verified on (SHA-256); with the
  map off, every call goes straight to stock CarPlay; the session-end rule matches stock CarPlay's (the
  original rule is the likely cause of a black centre screen reported on another Audi); and guards stop
  it after repeated bad sessions or three plug-ins within two minutes.
- `stream-player`, mib-cluster-map's player (unmodified, pinned), draws that video in the cluster's
  map window and gives the window back to the stock map when CarPlay stops.

```
sh /fs/sda0/c75map/c75map.sh check       # read-only; also reads the map window size from the cockpit
sh /fs/sda0/c75map/c75map.sh install     # backs up, edits smartphone_integrator.json + firewall
c75 set clustermap=verify                # then restart the MMI
```

`clustermap` steps through `off` → `verify` (only checks and logs; CarPlay stays stock) → `passive`
(hooks in, nothing shown) → `on`. Each step applies at the next iPhone connection. Before the first
`on`, use **Forget This Car** on the iPhone, so it asks the car again which displays it has. While the
map is showing, `arrow_view` leaves the cluster on the map; the HUD keeps its arrows.
While the map shows, the steering-wheel roller zooms it (`zoom`, on by default; `zoom_invert=1` if it
zooms the wrong way). This is **not yet car-tested**. Without the CarPlay map the roller works as always.
`sh /mnt/app/c75map/c75map.sh uninstall` takes both edits out again (byte-for-byte, checked).

## Supported

| Firmware (MMI → Setup → Version information) | Status |
| --- | --- |
| `MHI2_US_AU57x_K3341`, MU 1426 (North America, final US release) | primary target: turn-by-turn car-tested; cluster map and wheel zoom not yet |
| `MHI2_ER_AU57x_K3663`, MU 1425 (Europe/RoW) | same iPhone driver layout; untested with this package |

The native part checks the SHA-256 of your iPhone driver and does nothing on any build it does not know.
Other MHI2 cars and trains: see [docs/PORTING.md](docs/PORTING.md).

## What you will need

- CarPlay already working on the car, on a cable.
- A way to run commands on the unit: telnet over a **D-Link DUB-E100** USB Ethernet adapter in the
  MMI's USB port (unit at `172.16.250.248`), or SSH if you have set it up. The telnet root password
  depends on your firmware train; it is not published here.
- An SD card, and **M.I.B.** on it as a rescue path.
- To build: macOS or Linux with `arm-none-eabi-gcc` and binutils (`brew install arm-none-eabi-gcc
  arm-none-eabi-binutils`), a **JDK 8** (the MMI runs Java 1.4 class files; newer JDKs cannot target
  them), Python 3 and a C compiler. No QNX SDK and no file from the car are needed to build.

## Download (alpha) or build

Prebuilt packages are on the [Releases](../../releases) page. They are **alpha builds**: test them parked,
keep M.I.B. at hand, and check each zip against the release's `SHA256SUMS`. `c75cp-*.zip` is the
turn-by-turn package, `c75map-*.zip` the optional CarPlay map. Unzip one to get the `c75cp/` (or `c75map/`)
folder used in the steps below. Each release is built from the commit its tag points to. To build it
yourself:

```
./build.sh
```

This runs every test on your computer (iAP2 framing and the identification additions, SHA-256, the
arrow mapping, the guidance decoder, the options, the stub signatures, and installer dry runs on a fake
unit) and puts the payload in `out/c75cp/`. `./build.sh --unit DIR` also checks against files collected
from your own unit.

## Install

Parked, **engine running or a charger on the battery** for every write step.

1. `tools/sd.sh /Volumes/YOURCARD` copies `out/c75cp/` to the card and verifies it (with a release zip,
   copy its `c75cp/` folder to the card's top level). Put the card in SD1.
2. Connect to the unit and run the read-only check:
   `tools/unit.py c75 check` (or on the unit: `sh /fs/sda0/c75cp/c75cp.sh check`). Expect `CHECK=PASS`.
3. `tools/unit.py c75 install`. It verifies the payload, backs up the two files it edits and checks the
   backups, installs, and checks the result. On any error it puts everything back by itself.
   Expect `INSTALL=PASS`.
4. Restart the MMI (hold the volume knob and the upper-right soft key for about 10 s).
5. Connect the iPhone by cable, start an Apple Maps route, and switch the cluster to its navigation tab.

What changes on the unit:

- new folder `/mnt/app/c75cp/` (library, jar, launcher, options, installer, backups);
- `/mnt/app/eso/hmi/lsd/lsd.sh`: one block before the Java start line that loads the bundle while the
  boot guard allows it;
- `/mnt/system/etc/usblauncher_otg.lua`: `mm-ipod` is started through `mm-ipod-c75.sh` (same arguments);
- counters and logs in `/mnt/ota/c75cp/` and `/dev/shmem/`.

Not changed: firmware, licences (FEC), coding, the stock bundle list, `iap2.cfg`, any Audi binary.

## Options

`ssh mmi c75 set arrow_view=0` style: on the unit, `sh /mnt/app/c75cp/c75cp.sh set key=value`
(or `tools/unit.py c75 set key=value` over telnet). Every option, with what it does, is listed in
[install/c75cp.conf](install/c75cp.conf). Display options apply within about 5 seconds, no restart;
native (`rg_*`, `native_*`) options at the next iPhone connection.

`c75 disable` / `c75 enable` switch everything off/on without uninstalling (then restart the MMI).

## Uninstall

`tools/unit.py c75 uninstall`, then restart the MMI. Both edited files come back byte-for-byte (checked
by SHA-1 against the backup taken at install); a copy of the backup stays in `/mnt/ota/c75cp/last-backup`.

## Safety

- **iPhone identification fallback.** If the iPhone ever rejects the accessory's identification with the
  route-guidance additions, they are dropped for every retry, so the retry is the stock identification.
- **mm-ipod crash guard.** After three `mm-ipod` starts in a row that never reach an accepted
  identification, the launcher runs stock `mm-ipod` until the next reboot.
- **HMI boot guard (safe mode).** `lsd.sh` counts HMI starts with the bundle; after three in a row
  without the bundle reporting healthy (60 s of running), it stops loading it and writes
  `/mnt/ota/c75cp/SAFE_MODE`. `c75 status` shows it; `c75 reset-guard` clears it after you fix the cause.
- **Cluster map guard (map safe mode).** A CarPlay session that ends within 20 s without cluster video
  counts as bad; two in a row leave the map off until the next restart, and the third boot on which that
  happens writes `/mnt/ota/c75cp/MAP_SAFE_MODE` (map off until cleared; CarPlay and the arrows keep
  working). `c75 status` shows it under "cluster map"; `c75 reset-guard` clears it with the rest.
- **Exact builds only.** The native library acts only on a known driver SHA-256 and re-checks every
  address in memory first; the installer edits a file only if its anchor line appears exactly once.

## Diagnostics

`tools/unit.py c75 status` shows the native counters (identification, StartRouteGuidanceUpdates,
messages received) and the tail of both logs. Logs are in RAM (`/dev/shmem/c75cp-*`) and gone after a
restart. `capture=1` records what the factory navigation draws, to compare or override arrows
(`rgi-table.txt`, see [docs/HOW-IT-WORKS.md](docs/HOW-IT-WORKS.md)). A parked arrow test without a
route: write `<metres> <arrow shorts>` to `/fs/tmpfs/c75cp-test` (e.g. `echo 250 13 192 -1 > /fs/tmpfs/c75cp-test`, a right turn).

## Credits and licences

GNU General Public License v3.0 ([LICENSE](LICENSE)): our own files are GPL-3.0-or-later, and the files
based on mib-cluster-map and harman-f's hook are GPL-3.0 as those projects state. Built on the work of
others; see [NOTICE.md](NOTICE.md) for who did what and every library used. The cluster map's hook is
harman-f's (GPL-3.0) with our changes marked `c75cp:`; its player is mib-cluster-map's (GPL-3.0, with
FFmpeg under LGPL-2.1+), see [docs/STREAM-PLAYER.txt](docs/STREAM-PLAYER.txt). The package itself is
called `c75cp` (and `c75map`); this repository was developed as `mhi2-c75-carplay`.

## Discussion

Likely limited support, but [discussions](../../discussions) are welcome for sharing findings, other
firmware and fixes, so owners of other cars can help each other. Fork it and make it yours, within
the licence.
