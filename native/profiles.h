/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Known builds of /mnt/app/armle/lib/dll/ipod-drvr-iap2.so. The library only touches a
 * driver whose SHA-256 is listed here, and then re-checks every address in memory.
 * Offsets are ELF virtual addresses (llvm-nm on the unstripped driver).
 *
 * Adding a firmware: hash the driver, then fill a new entry from its symbols
 * (docs/PORTING.md). Never reuse an entry for a driver with another hash.
 */
#ifndef C75_PROFILES_H
#define C75_PROFILES_H

typedef struct {
    const char *name;
    unsigned char sha256[32];
    unsigned int size;
    /* exported symbols, used to find and cross-check the load base */
    unsigned int ipod_module;
    unsigned int link_get_transport_data;
    unsigned int ident_info_funcs;
    unsigned int packet_addparam_blob;
    unsigned int packet_sendlist_pop;
    unsigned int packet_sendlist_push;
    unsigned int link_send_message;
    /* ident_info_funcs[] entries {param id, builder}: index and stock builder */
    unsigned int ident_sendmsgs_idx, ident_sendmsgs_fn;
    unsigned int ident_recvmsgs_idx, ident_recvmsgs_fn;
    unsigned int ident_gps_idx, ident_gps_fn;
    /* GOT slot of the driver's memcpy import, and the receive path that copies one whole
     * link packet (return address of that call, and the BL instruction before it) */
    unsigned int got_memcpy;
    unsigned int rx_return;
    unsigned int rx_bl_insn;
    /* iap2_ctrl_msg_table: one row {group name, messages, count} per message group (msgid >> 8).
     * Group 0x52 (route guidance) is empty in the stock driver; link_handle_reply then calls
     * every 0x52xx message "Invalid packet" and the receive buffer is never returned. */
    unsigned int ctrl_msg_table;
    /* free receive buffers: an int in the device context (packet_recvlist_pop/push) */
    unsigned int dev_recv_free;
} c75_profile;

static const c75_profile C75_PROFILES[] = {
    {
        /* MHI2_US_AU57x_K3341 MU1426 (A6/A7 C7.5, North America). "Media 1.0.61.1", 2015-10-16.
         * Car-verified offsets: this project. */
        "K3341_MU1426",
        {0x0a, 0xc1, 0x3f, 0x43, 0xd3, 0xfb, 0x25, 0x9e, 0xee, 0x32, 0x8c, 0x27, 0x2f, 0xa1, 0x21, 0x1b,
         0xb5, 0x58, 0xb6, 0xe2, 0xcd, 0x97, 0xc6, 0xe3, 0x8e, 0xf3, 0x8e, 0x4e, 0x71, 0x46, 0x9d, 0x51},
        739925,
        0x27e7c, 0x12208, 0xa9af0, 0x1e2c4, 0x1f198, 0x1ee00, 0x1165c,
        6, 0xc454, 7, 0xbd48, 22, 0xcb70,
        0xa98fc, 0x125e8, 0xebffc8e7,
        0xace80, 0x98,
    },
    {
        /* MHI2_ER_AU57x_K3663 MU1425 (A6/A7 C7.5, Europe/RoW). Same size and the same symbol
         * addresses as K3341 (all offsets verified by ekuka86/audi-mhi2-carplay-hud on a car);
         * the files differ elsewhere. Untested with this library. */
        "K3663_MU1425",
        {0xaf, 0x8d, 0x2a, 0xb3, 0xec, 0xef, 0xed, 0x79, 0x51, 0x54, 0x7f, 0xf3, 0xc8, 0x58, 0xc1, 0xd0,
         0x3b, 0xf2, 0x25, 0x12, 0x38, 0x4b, 0x89, 0x7d, 0x10, 0x88, 0x37, 0x10, 0xbc, 0xa3, 0x65, 0xa7},
        739925,
        0x27e7c, 0x12208, 0xa9af0, 0x1e2c4, 0x1f198, 0x1ee00, 0x1165c,
        6, 0xc454, 7, 0xbd48, 22, 0xcb70,
        0xa98fc, 0x125e8, 0xebffc8e7,
        0xace80, 0x98,
    },
};

#define C75_NPROFILES (sizeof(C75_PROFILES) / sizeof(C75_PROFILES[0]))

#endif
