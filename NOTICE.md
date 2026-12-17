# Notice

mhi2-carplay-gauge-maps (developed as mhi2-c75-carplay; packages `c75cp` and `c75map`) is licensed
under the GNU General Public License v3.0 (see `LICENSE`). Our own files are GPL-3.0-or-later. Files based
on mib-cluster-map (`native/clustermap/launcher.c`, `install/clustermap.sh`) and harman-f's hook
(`native/clustermap/thirdparty/mhi2_altscreen_carplay/`) are GPL-3.0, as those projects state, so the
cluster-map package as a whole is GPL-3.0.

## Projects it builds on

| Project | What came from it |
| --- | --- |
| [ekuka86/audi-mhi2-carplay-hud](https://github.com/ekuka86/audi-mhi2-carplay-hud) (GPL-3.0-or-later) | The factory cluster/HUD path on AU57x (`ClusterService` + `DSIResponseContainer` instead of BAP), the choice-model-1141 compass fix, the arrow-view and frame-update options, the arrow array layout decoded from a factory capture, the capture and parked-test ideas, and the K3663 driver offsets that showed K3341 shares the layout. `java/src/c75/carplay/ClusterBridge.java` is a rewrite of its `BAPBridge.java` and carries its copyright. |
| [edzenis/mib2high-carplay-altscreen-rgi](https://github.com/edzenis/mib2high-carplay-altscreen-rgi) | Showed that MIB2 High can request CarPlay route guidance by hooking `mm-ipod`. **No code from it is used here**: it has no open licence, so the native hook, the iAP2 handling and the Java decoder were written from scratch against the unit's own driver and HMI. |
| [MacsInSpace/mib-cluster-map](https://github.com/MacsInSpace/mib-cluster-map) (GPL-3.0) | Firmware facts for AU57x K3341/K3663 and the NavActiveIgnore findings that shaped the "never fight the cockpit" design. For the CarPlay map: the CarPlay launcher (`native/clustermap/launcher.c`) and supervisor (`install/clustermap.sh`), both changed by us; the dmdt flush idea; and `stream-player`, used unmodified from its v1.2.7 release (see `docs/STREAM-PLAYER.txt`). The K3341 cluster geometry (window 33, 800x298, context 73, display 4) comes from an owner's Android Auto test reported there. |
| [harman-f/mhi2_altscreen_carplay](https://github.com/harman-f/mhi2_altscreen_carplay) (GPL-3.0) at `47b1dcc`, as vendored in mib-cluster-map v1.2.7 (with its `mib-cluster-map` changes: night mode, navigation query) | The CarPlay second-display hook in `native/clustermap/thirdparty/mhi2_altscreen_carplay/`, with its `LICENSE` and `PROVENANCE.md`. Our changes are marked `c75cp:` in the source (modes, stock teardown rule, fail-closed wrappers, libairplay identity check, guards, relocated paths); the first commit that adds it has it unmodified. |
| Changes inside the vendored hook, made in mib-cluster-map and kept here (see its `PROVENANCE.md`) | Steering-wheel zoom of the cluster map, as [aberbic/Audi-MHI2-Virtual-Cockpit-Altscreen-CarPlay-AndroidAuto](https://github.com/aberbic/Audi-MHI2-Virtual-Cockpit-Altscreen-CarPlay-AndroidAuto) (GPL-3.0) does it; the car's day/night passed to the cluster, as [luka-dev/mib2q-carplay-rgi](https://github.com/luka-dev/mib2q-carplay-rgi) (GPL-3.0) does it; the optional `zoomFactor`, as [RandomGenerated543/seat-cupra-mu1409-carplay](https://github.com/RandomGenerated543/seat-cupra-mu1409-carplay) (GPL-3.0) does it. |
| [luka-dev/qnx65-armv7-toolchain](https://github.com/luka-dev/qnx65-armv7-toolchain) | QNX 6.5 headers used to compile the cluster-map hook (fetched at build time, not shipped). |
| [luka-dev/jxe2jar](https://github.com/luka-dev/jxe2jar) | Used during development (not shipped) to read the HMI classes the stubs are checked against. |
| [Mr-MIBonk/M.I.B.](https://github.com/Mr-MIBonk/M.I.B._More-Incredible-Bash) | The rescue and backup tool this project assumes you have. |
| [st1ng/nbtevo-carplay-advanced](https://github.com/st1ng/nbtevo-carplay-advanced), [jdog-35/nbtevo-hud-shiftlight](https://github.com/jdog-35/nbtevo-hud-shiftlight) | The BMW NBT Evo projects whose design this one follows: a preloaded hook, an installer that backs up and verifies every file it changes, a clean uninstall, and a boot guard. |

## Libraries in the prebuilt packages

| Library | Where | Licence |
| --- | --- | --- |
| GCC runtime library (`libgcc`) | a few arithmetic helper routines (division, floating point) linked into `libc75map.so` | GPL-3.0 with the GCC Runtime Library Exception |
| [FFmpeg](https://ffmpeg.org) | H.264 decoding inside `stream-player` (statically linked by mib-cluster-map) | LGPL-2.1-or-later |
| [stream-player](https://github.com/MacsInSpace/mib-cluster-map/releases/tag/v1.2.7) | the cluster map's player, unmodified; source and details in `docs/STREAM-PLAYER.txt` | GPL-3.0 |

Everything else in the packages is built from this repository. On the unit, the libraries link only to
the unit's own `libc.so.3` and `libsocket.so.3`; the jar uses only the HMI's own classes.

Build tools (not shipped): GNU `arm-none-eabi-gcc` and binutils, a JDK 8 (`javac`, `jar`), Python 3 (standard
library only) and a host C compiler.

## Audi, Harman and Apple

No Audi, Harman, QNX or Apple file is included. The Java stubs in `java/stubs/` (Audi's HMI classes, the
DSI interfaces and the OSGi framework interfaces the HMI runs on) declare only the signatures of the methods
this project calls, so it can compile without the unit's software; the
unit's own classes are used at run time. Main element codes come from the HMI's
`CombiBAPConstantsNavi`. Files you `collect` from your own car stay on your computer.

Audi, MMI, Apple, CarPlay and iPhone are trademarks of their owners. This project is not affiliated
with or endorsed by any of them.
