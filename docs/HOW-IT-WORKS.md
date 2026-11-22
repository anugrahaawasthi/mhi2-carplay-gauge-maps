# How it works

```
iPhone ──iAP2──> mm-ipod + ipod-drvr-iap2.so ──(libc75cp.so)──> /dev/shmem/c75cp-rg.stream
                                                                        │
             cluster + HUD <──MOST (KOMO/DDP2)── HMI navigation app <── c75cp.jar (HMI bundle)
```

## Native: libc75cp.so (in mm-ipod)

`mm-ipod-c75.sh` starts `mm-ipod` with `LD_PRELOAD=libc75cp.so`. The library exports only `dlopen`.
When `mm-ipod` loads `ipod-drvr-iap2.so`, the library:

1. hashes the driver file and looks it up in `native/profiles.h`; unknown build → it stays off;
2. checks every address it will use: exported symbols, the three `ident_info_funcs[]` entries, the
   instruction before the receive call site, and that the GOT slot is memcpy's relocation in the file;
3. wraps three identification builders: `MessagesSentByAccessory` gets 0x5200/0x5203,
   `MessagesReceivedFromDevice` gets 0x5201/0x5202 (+0x5204 with `rg_lanes=1`), and a
   `RouteGuidanceDisplayComponent` (iAP2 parameter 30) is added after the location component;
4. points the driver's memcpy GOT entry at a wrapper. The driver copies every received link packet
   with one memcpy in `link_get_transport_data`; the wrapper recognises that call by its return address
   and looks at the control message in the copy: IdentificationAccepted schedules
   StartRouteGuidanceUpdates (sent from a worker thread with the driver's own `packet_*` and
   `link_send_message`); IdentificationRejected turns the additions off; route-guidance messages go
   into a ring buffer;
5. a worker thread writes the ring to `/dev/shmem/c75cp-rg.stream` as `seq msgid hex-params` lines and
   keeps `/dev/shmem/c75cp-native.status` up to date.

## Java: c75cp.jar (in the HMI)

`lsd.sh` adds the jar to the boot class path and points the HMI at a copy of its bundle list with
`C75CP=c75.carplay.Activator` added. The bundle waits for the navigation app, follows the stream
(`StreamTail`), keeps the guidance state (`RouteGuidance`), maps the next maneuver to the cluster's
arrow array (`Maneuvers`) and drives the cluster/HUD through the navigation app (`ClusterBridge`),
the same calls the factory navigation makes.

## The arrow array

`[main element, direction, z-level, side streets...]`, as shorts. Main element codes are the HMI's
`CombiBAPConstantsNavi.MAIN_ELEMENT_*` (13 turn, 21/22 roundabout, 25 U-turn, 3 arrived, ...).
Directions are 0..255 for a full turn counter-clockwise from straight ahead (192 right, 64 left; car-tested). A roundabout
puts -128 in the z-level slot. If one maneuver type draws wrong on your car, override it in
`/mnt/app/c75cp/rgi-table.txt`: one line per CarPlay maneuver type, e.g. `2 13 192 -1` for a right turn.
