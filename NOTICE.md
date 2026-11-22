# Notice

mhi2-c75-carplay is licensed under the GNU General Public License v3.0 or later (see `LICENSE`).

## Projects it builds on

| Project | What came from it |
| --- | --- |
| [ekuka86/audi-mhi2-carplay-hud](https://github.com/ekuka86/audi-mhi2-carplay-hud) (GPL-3.0-or-later) | The factory cluster/HUD path on AU57x (`ClusterService` + `DSIResponseContainer` instead of BAP), the choice-model-1141 compass fix, the arrow-view and frame-update options, the arrow array layout decoded from a factory capture, the capture and parked-test ideas, and the K3663 driver offsets that showed K3341 shares the layout. `java/src/c75/carplay/ClusterBridge.java` is a rewrite of its `BAPBridge.java` and carries its copyright. |
| [edzenis/mib2high-carplay-altscreen-rgi](https://github.com/edzenis/mib2high-carplay-altscreen-rgi) | Showed that MIB2 High can request CarPlay route guidance by hooking `mm-ipod`. **No code from it is used here**: it has no open licence, so the native hook, the iAP2 handling and the Java decoder were written from scratch against the unit's own driver and HMI. |
| [MacsInSpace/mib-cluster-map](https://github.com/MacsInSpace/mib-cluster-map) (GPL-3.0) | Firmware facts for AU57x K3341/K3663 and the NavActiveIgnore findings that shaped the "never fight the cockpit" design. |
| [luka-dev/jxe2jar](https://github.com/luka-dev/jxe2jar) | Used during development (not shipped) to read the HMI classes the stubs are checked against. |
| [Mr-MIBonk/M.I.B.](https://github.com/Mr-MIBonk/M.I.B._More-Incredible-Bash) | The rescue and backup tool this project assumes you have. |
| [st1ng/nbtevo-carplay-advanced](https://github.com/st1ng/nbtevo-carplay-advanced), [jdog-35/nbtevo-hud-shiftlight](https://github.com/jdog-35/nbtevo-hud-shiftlight) | The BMW NBT Evo projects whose design this one follows: a preloaded hook, an installer that backs up and verifies every file it changes, a clean uninstall, and a boot guard. |

## Audi, Harman and Apple

No Audi, Harman, QNX or Apple file is included. The Java stubs in `java/stubs/` declare only the
signatures of the HMI methods this project calls, so it can compile without the unit's software; the
unit's own classes are used at run time. Main element codes come from the HMI's
`CombiBAPConstantsNavi`. Files you `collect` from your own car stay on your computer.

Audi, MMI, Apple, CarPlay and iPhone are trademarks of their owners. This project is not affiliated
with or endorsed by any of them.
