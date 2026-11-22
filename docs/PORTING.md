# Porting to another firmware

1. On the unit: `sh /fs/sda0/c75cp/c75cp.sh collect` copies the driver, `libairplay.so`, `libc.so.3`,
   `lsd.jxe` and the config files to the SD card. Keep them private.
2. Native: if `ipod-drvr-iap2.so` has a new SHA-256, add an entry to `native/profiles.h` with its
   symbols (`llvm-nm` works, the driver is not stripped): `ipod_module`, `link_get_transport_data`,
   `ident_info_funcs`, `packet_addparam_blob`, `packet_sendlist_pop`/`push`, `link_send_message`, the
   three `ident_info_funcs[]` entries (`ident_info_sendmsgs`, `ident_info_recvmsgs`,
   `ident_info_gpscomp`), the memcpy `R_ARM_JUMP_SLOT`, and the return address of the memcpy in
   `link_get_transport_data` that copies a whole link packet (plus the BL word before it). Then run
   `./build.sh --unit DIR`: the host test checks the GOT slot against the file.
3. Java: convert `lsd.jxe` with jxe2jar and run `./build.sh --unit DIR` with `JXE2JAR=...`; the stub
   check must pass. If the navigation app differs, `ClusterBridge` is the place to adapt.
4. Add the train to the installer's `check` and share your result in a discussion.
