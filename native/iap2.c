/* SPDX-License-Identifier: GPL-3.0-or-later */
#include "iap2.h"

unsigned int c75_be16(const unsigned char *p) { return ((unsigned int)p[0] << 8) | p[1]; }

static void put16(unsigned char *p, unsigned int v)
{
    p[0] = (unsigned char)(v >> 8);
    p[1] = (unsigned char)v;
}

int c75_parse_link_packet(const unsigned char *p, unsigned int n, c75_ctrl_msg *out)
{
    const unsigned int hdr = 9;
    unsigned int plen, mlen;
    const unsigned char *m;
    if (!p || !out || n < hdr + 6 + 1) return 0;
    if (p[0] != 0xFF || p[1] != 0x5A) return 0;
    plen = c75_be16(p + 2);
    if (plen != n) return 0;
    m = p + hdr;                       /* payload; last byte of the packet is its checksum */
    if (m[0] != 0x40 || m[1] != 0x40) return 0;
    mlen = c75_be16(m + 2);
    if (mlen < 6 || mlen > n - hdr - 1) return 0;
    out->msgid = c75_be16(m + 4);
    out->params = m + 6;
    out->params_len = mlen - 6;
    return 1;
}

static int put_param(unsigned char *buf, unsigned int cap, unsigned int *pos, unsigned int id,
                     const unsigned char *data, unsigned int len)
{
    unsigned int i;
    if (*pos + 4 + len > cap) return -1;
    put16(buf + *pos, len + 4);
    put16(buf + *pos + 2, id);
    for (i = 0; i < len; i++) buf[*pos + 4 + i] = data[i];
    *pos += 4 + len;
    return 0;
}

static int put_u16_param(unsigned char *buf, unsigned int cap, unsigned int *pos, unsigned int id,
                         unsigned int v)
{
    unsigned char b[2];
    put16(b, v);
    return put_param(buf, cap, pos, id, b, 2);
}

int c75_build_rg_component(unsigned char *buf, unsigned int cap, unsigned int component_id,
                           const char *name, unsigned int max_text, unsigned int max_maneuvers,
                           int lanes)
{
    unsigned int pos = 0, nlen = 0;
    while (name[nlen]) nlen++;
    /* RouteGuidanceDisplayComponent sub-parameters (iAP2):
     * 0 Identifier, 1 Name (UTF-8, NUL-terminated), 2 MaxCurrentRoadNameLength,
     * 3 MaxDestinationNameLength, 4 MaxAfterManeuverRoadNameLength,
     * 5 MaxManeuverDescriptionLength, 6 MaxGuidanceManeuverStorageCapacity,
     * 7 MaxLaneGuidanceDescriptionLength, 8 MaxLaneGuidanceStorageCapacity. */
    if (put_u16_param(buf, cap, &pos, 0, component_id) ||
        put_param(buf, cap, &pos, 1, (const unsigned char *)name, nlen + 1) ||
        put_u16_param(buf, cap, &pos, 2, max_text) ||
        put_u16_param(buf, cap, &pos, 3, max_text) ||
        put_u16_param(buf, cap, &pos, 4, max_text) ||
        put_u16_param(buf, cap, &pos, 5, max_text) ||
        put_u16_param(buf, cap, &pos, 6, max_maneuvers))
        return -1;
    if (lanes && (put_u16_param(buf, cap, &pos, 7, max_text) ||
                  put_u16_param(buf, cap, &pos, 8, max_maneuvers)))
        return -1;
    return (int)pos;
}

int c75_extend_msgid_param(unsigned char *param, unsigned int room, const unsigned int *add, int nadd)
{
    unsigned int len = c75_be16(param), have = 0, i;
    int k, added = 0;
    if (len < 4 || ((len - 4) & 1)) return -1;
    for (k = 0; k < nadd; k++) {
        int dup = 0;
        for (i = 4; i + 1 < len; i += 2)
            if (c75_be16(param + i) == add[k]) { dup = 1; break; }
        if (dup) continue;
        if (have + 2 > room) return -1;
        have += 2;
    }
    if (have == 0) return 0;
    for (k = 0; k < nadd; k++) {
        int dup = 0;
        for (i = 4; i + 1 < len + (unsigned int)added; i += 2)
            if (c75_be16(param + i) == add[k]) { dup = 1; break; }
        if (dup) continue;
        put16(param + len + added, add[k]);
        added += 2;
    }
    put16(param, len + added);
    return added;
}

void c75_hex(char *out, const unsigned char *p, unsigned int n)
{
    static const char d[] = "0123456789abcdef";
    unsigned int i;
    for (i = 0; i < n; i++) {
        out[2 * i] = d[p[i] >> 4];
        out[2 * i + 1] = d[p[i] & 15];
    }
    out[2 * n] = 0;
}
