/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * iAP2 framing helpers with no libc and no driver knowledge, so they can be unit-tested
 * on the build machine (tests/native_test.c).
 */
#ifndef C75_IAP2_H
#define C75_IAP2_H

/* iAP2 control-session message ids used here. */
#define IAP2_IDENT_ACCEPTED 0x1D02
#define IAP2_IDENT_REJECTED 0x1D03
#define IAP2_RG_START 0x5200          /* StartRouteGuidanceUpdates (accessory -> device) */
#define IAP2_RG_UPDATE 0x5201         /* RouteGuidanceUpdate (device -> accessory) */
#define IAP2_RG_MANEUVER 0x5202       /* RouteGuidanceManeuverUpdate */
#define IAP2_RG_STOP 0x5203           /* StopRouteGuidanceUpdates */
#define IAP2_RG_LANE 0x5204           /* LaneGuidanceInformation */

/* IdentificationInformation parameter ids. */
#define IDENT_MSGS_SENT 6
#define IDENT_MSGS_RECEIVED 7
#define IDENT_RG_DISPLAY_COMPONENT 30

typedef struct {
    unsigned int msgid;
    const unsigned char *params;   /* first parameter header */
    unsigned int params_len;
} c75_ctrl_msg;

/* A whole iAP2 link packet (FF 5A len ctrl seq ack session hdrcksum | payload | cksum),
 * as the driver copies it out of its receive buffer. Returns 1 when the payload is one
 * well-formed control-session message (40 40 len msgid params...). Checksums are the
 * driver's job and were already checked when this copy is made. */
int c75_parse_link_packet(const unsigned char *p, unsigned int n, c75_ctrl_msg *out);

/* Value of the RouteGuidanceDisplayComponent parameter (its sub-parameters).
 * Returns the length written, or -1 if cap is too small. */
int c75_build_rg_component(unsigned char *buf, unsigned int cap, unsigned int component_id,
                           const char *name, unsigned int max_text, unsigned int max_maneuvers,
                           int lanes);

/* param points at a parameter header (len16 id16 data...) holding big-endian uint16
 * message ids. Adds the ids from add[] that are not already listed, right after the
 * parameter, and fixes its length. room = bytes free after the parameter.
 * Returns the number of bytes added (0 if none were missing) or -1 if there is no room. */
int c75_extend_msgid_param(unsigned char *param, unsigned int room, const unsigned int *add, int nadd);

/* Lower-case hex of n bytes into out (2n+1 bytes, NUL-terminated). */
void c75_hex(char *out, const unsigned char *p, unsigned int n);

unsigned int c75_be16(const unsigned char *p);

#endif
