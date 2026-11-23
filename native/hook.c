/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Copyright (C) 2026 mhi2-c75-carplay contributors.
 *
 * libc75cp.so: preloaded into mm-ipod (the MHI2 iPhone process) by mm-ipod-c75.sh.
 * It asks the iPhone for CarPlay route guidance and hands the replies to the HMI.
 *
 *  1. Identification: the accessory declares a RouteGuidanceDisplayComponent and the
 *     route-guidance message ids, by wrapping three entries of the driver's own
 *     ident_info_funcs[] table (no file on the unit is changed for this).
 *  2. After IdentificationAccepted it sends StartRouteGuidanceUpdates through the
 *     driver's own packet functions.
 *  3. Every received link packet passes one memcpy in link_get_transport_data. The
 *     driver's GOT entry for memcpy is pointed at a wrapper that copies route-guidance
 *     messages into a ring; a worker thread writes them to /dev/shmem for the HMI bundle.
 *
 * Safety: nothing is touched unless the driver file's SHA-256 is in profiles.h and every
 * address checks out in memory. If the iPhone rejects the identification, the additions
 * are dropped for every later attempt, so the retry is the stock identification.
 * Only dlopen is exported; everything else is internal.
 */
#include "qnx.h"
#include "sha256.h"
#include "iap2.h"
#include "profiles.h"
#include "elfcheck.h"

#define HIDDEN __attribute__((visibility("hidden")))

#define CONF_PATH "/mnt/app/c75cp/c75cp.conf"
#define LOG_PATH "/mnt/ota/c75cp/native.log"           /* flash: survives a restart */
#define LOG_OLD "/mnt/ota/c75cp/native.log.1"
#define STATUS_PATH "/dev/shmem/c75cp-native.status"
#define STREAM_PATH "/dev/shmem/c75cp-rg.stream"
#define PENDING_PATH "/dev/shmem/c75cp-mmipod.pending"
#define REJECTED_PATH "/dev/shmem/c75cp-ident.rejected"
#define STALL_PATH "/mnt/ota/c75cp/STALLED"
#define DRIVER_DEFAULT "/mnt/app/armle/lib/dll/ipod-drvr-iap2.so"

#define LOG_MAX (256 * 1024)                    /* then rotated once to .1 */
#define STREAM_MAX (512 * 1024)

/* ---- configuration (c75cp.conf, key=value) ---------------------------------------- */
static struct {
    int rg;                 /* route guidance on */
    unsigned int comp_id;   /* RouteGuidanceDisplayComponent identifier */
    char name[48];
    unsigned int start_delay_ms;
    unsigned int max_text;
    unsigned int max_maneuvers;
    int lanes;
    int trace;              /* log every received control message id */
    int watchdog;           /* end mm-ipod if its receive buffers stay exhausted */
} conf = {1, 0x0C75, "Instrument cluster", 1500, 64, 8, 0, 0, 1};

/* ---- state -------------------------------------------------------------------------- */
typedef int (*ident_fn)(void *dev, void *pkt);
typedef int (*blob_fn)(void *dev, void *pkt, unsigned int id, const void *data, unsigned int len);
typedef void *(*pop_fn)(void *dev);
typedef int (*push_fn)(void *dev, void *pkt);
typedef int (*send_fn)(void *dev, void *pkt, unsigned int msgid);
typedef void *(*dlopen_fn)(const char *, int);

static const c75_profile *prof;
static uintptr_t base;
static ident_fn orig_sendmsgs, orig_recvmsgs, orig_gps;
static blob_fn p_blob;
static pop_fn p_pop;
static push_fn p_push;
static send_fn p_send;
static volatile void *g_dev;
static volatile int attached, rejected;
static volatile unsigned int n_rx[5], n_accepted, n_rejected_seen, n_ident_added, n_drop, n_start_ok, n_start_fail;
static volatile int start_due;          /* worker sends StartRouteGuidanceUpdates when set */
static volatile unsigned int start_at;  /* in worker ticks of 50 ms */
static char inactive_reason[96] = "not loaded yet";

/* ---- small file helpers ------------------------------------------------------------- */

static void write_file(const char *path, const char *s)
{
    char tmp[96];
    int fd;
    snprintf(tmp, sizeof tmp, "%s.tmp", path);
    fd = open(tmp, O_WRONLY | O_CREAT | O_TRUNC, 0644);
    if (fd < 0) return;
    write(fd, s, strlen(s));
    close(fd);
    if (rename(tmp, path) != 0) {      /* /dev/shmem on QNX 6.5 does not rename: write in place */
        fd = open(path, O_WRONLY | O_CREAT | O_TRUNC, 0644);
        if (fd >= 0) { write(fd, s, strlen(s)); close(fd); }
    }
}

static void c75_log(const char *fmt, ...)
{
    char b[256];
    int n;
    va_list ap;
    n = snprintf(b, sizeof b, "%u [%d] ", (unsigned int)time(0), getpid());
    va_start(ap, fmt);
    n += vsnprintf(b + n, sizeof b - n, fmt, ap);
    va_end(ap);
    if (n > (int)sizeof b - 2) n = sizeof b - 2;
    b[n++] = '\n';
    {
        int fd = open(LOG_PATH, O_WRONLY | O_CREAT | O_APPEND, 0644);
        if (fd < 0) return;
        if (lseek(fd, 0, 2) > (off_t)LOG_MAX) {
            close(fd);
            rename(LOG_PATH, LOG_OLD);
            fd = open(LOG_PATH, O_WRONLY | O_CREAT | O_APPEND, 0644);
            if (fd < 0) return;
        }
        write(fd, b, n);
        close(fd);
    }
}

/* ---- config ------------------------------------------------------------------------- */
static void load_conf(void)
{
    static char buf[2048];
    char *p, *line;
    int fd = open(CONF_PATH, O_RDONLY), n;
    if (fd < 0) return;
    n = read(fd, buf, sizeof buf - 1);
    close(fd);
    if (n <= 0) return;
    buf[n] = 0;
    for (line = buf; line && *line; line = p) {
        char *eq, *end;
        p = line;
        while (*p && *p != '\n') p++;
        if (*p) *p++ = 0;
        {   /* inline comment: " #" or "\t#" */
            char *h = line;
            while (*h && !(*h == '#' && h > line && (h[-1] == ' ' || h[-1] == '\t'))) h++;
            *h = 0;
        }
        end = line + strlen(line);
        while (end > line && (end[-1] == '\r' || end[-1] == ' ' || end[-1] == '\t')) *--end = 0;
        if (line[0] == '#' || !(eq = (char *)strstr(line, "="))) continue;
        *eq++ = 0;
        if (!strcmp(line, "rg")) conf.rg = strtoul(eq, 0, 0) != 0;
        else if (!strcmp(line, "rg_component_id")) conf.comp_id = strtoul(eq, 0, 0) & 0xffff;
        else if (!strcmp(line, "rg_start_delay_ms")) conf.start_delay_ms = strtoul(eq, 0, 0);
        else if (!strcmp(line, "rg_max_text")) conf.max_text = strtoul(eq, 0, 0);
        else if (!strcmp(line, "rg_max_maneuvers")) conf.max_maneuvers = strtoul(eq, 0, 0);
        else if (!strcmp(line, "rg_lanes")) conf.lanes = strtoul(eq, 0, 0) != 0;
        else if (!strcmp(line, "native_trace")) conf.trace = strtoul(eq, 0, 0) != 0;
        else if (!strcmp(line, "native_watchdog")) conf.watchdog = strtoul(eq, 0, 0) != 0;
        else if (!strcmp(line, "rg_name")) {
            unsigned int i;
            for (i = 0; eq[i] && i < sizeof conf.name - 1; i++) conf.name[i] = eq[i];
            conf.name[i] = 0;
        }
    }
    if (conf.max_text < 16) conf.max_text = 16;
    if (conf.max_text > 256) conf.max_text = 256;
    if (conf.max_maneuvers < 1) conf.max_maneuvers = 1;
    if (conf.max_maneuvers > 32) conf.max_maneuvers = 32;
    if (conf.start_delay_ms > 10000) conf.start_delay_ms = 10000;
}

/* ---- the driver's receive-buffer pool --------------------------------------------------- */
static int recv_free_min = -1, group_registered;

static int recv_free(void)
{
    void *dev = (void *)g_dev;
    return (dev && prof) ? *(volatile int *)((char *)dev + prof->dev_recv_free) : -1;
}

/* Group 0x52 for iap2_ctrl_msg_table: {name, flags, reply-to, parameter names}.
 * flags 1 = accessory sends, 2 = device sends (as the driver's own groups; never 4 = "reply",
 * never 0x20 = "disabled"), so link_handle_reply answers "Not a reply" and the receive buffer
 * goes back to the pool after dispatch. */
struct c75_msg { const char *name; unsigned short flags, reply; const void *params; };
_Static_assert(sizeof(struct c75_msg) == 12, "iap2_ctrl_msg_table entries are 12 bytes");
static const struct c75_msg rg_msgs[5] = {
    {"StartRouteGuidanceUpdates", 1, 0, 0},
    {"RouteGuidanceUpdate", 2, 0, 0},
    {"RouteGuidanceManeuverUpdate", 2, 0, 0},
    {"StopRouteGuidanceUpdates", 1, 0, 0},
    {"LaneGuidanceInformation", 2, 0, 0},
};

static int register_group(void)
{
    unsigned int *row = (unsigned int *)(base + prof->ctrl_msg_table + 0x52 * 12);
    if (row[0] || row[1] || row[2]) {
        /* someone (another mod) already registered it: only accept an equivalent table */
        const struct c75_msg *m = (const struct c75_msg *)row[1];
        unsigned int i;
        if (!m || row[2] < 3) return -1;
        for (i = 0; i < row[2]; i++)
            if (m[i].flags & 0x24) return -1;
        return 0;
    }
    row[1] = (unsigned int)(uintptr_t)rg_msgs;
    row[0] = (unsigned int)(uintptr_t)"Route Guidance";
    __sync_synchronize();
    row[2] = 5;                        /* count last: readers check it first */
    __sync_synchronize();
    return 0;
}

/* ---- status ------------------------------------------------------------------------- */
static void write_status(void)
{
    char s[640];
    snprintf(s, sizeof s,
             "attached=%d\nprofile=%s\nreason=%s\nrejected=%d\nident_added=%u\naccepted=%u\n"
             "rejected_seen=%u\nstart_ok=%u\nstart_fail=%u\nrx_5201=%u\nrx_5202=%u\nrx_5204=%u\n"
             "dropped=%u\ncomponent_id=%u\nlanes=%d\nrecv_free=%d\nrecv_free_min=%d\nmsg_group_52=%d\n",
             attached, prof ? prof->name : "-", attached ? "ok" : inactive_reason, rejected,
             n_ident_added, n_accepted, n_rejected_seen, n_start_ok, n_start_fail, n_rx[1], n_rx[2],
             n_rx[4], n_drop, conf.comp_id, conf.lanes, recv_free(), recv_free_min, group_registered);
    write_file(STATUS_PATH, s);
}

/* ---- identification wrappers -------------------------------------------------------- */
/* Packet fields, from packet_addparam_blob: +0x1c total length (u32), +0x20 capacity (u32),
 * +0x24 payload pointer (link header skipped), +0x28 payload length (u16).
 * A parameter starts at payload + 6 + length (6 = control message header). */
#define PKT_TOTAL(p) (*(unsigned int *)((char *)(p) + 0x1c))
#define PKT_CAP(p) (*(unsigned int *)((char *)(p) + 0x20))
#define PKT_PAYLOAD(p) (*(unsigned char **)((char *)(p) + 0x24))
#define PKT_LEN(p) (*(unsigned short *)((char *)(p) + 0x28))

static int injecting(void) { return attached && conf.rg && !rejected; }

static int extend_msgs(void *dev, void *pkt, ident_fn orig, unsigned int param_id,
                       const unsigned int *ids, int nids)
{
    unsigned int before = PKT_PAYLOAD(pkt) ? PKT_LEN(pkt) : 0, after;
    unsigned char *param;
    int r = orig(dev, pkt), added;
    if (r == -1 || !injecting()) return r;
    after = PKT_LEN(pkt);
    if (!PKT_PAYLOAD(pkt) || after <= before) {
        c75_log("ident: builder for param %u added nothing, skipped", param_id);
        return r;
    }
    param = PKT_PAYLOAD(pkt) + 6 + before;
    if (c75_be16(param) != after - before || c75_be16(param + 2) != param_id) {
        c75_log("ident: param %u layout unexpected (len %u id %u), skipped", param_id,
             c75_be16(param), c75_be16(param + 2));
        return r;
    }
    if (PKT_CAP(pkt) < 0x14 + after) return r;
    added = c75_extend_msgid_param(param, PKT_CAP(pkt) - 0x14 - after, ids, nids);
    if (added > 0) {
        PKT_LEN(pkt) = (unsigned short)(after + added);
        PKT_TOTAL(pkt) += added;
    } else if (added < 0) {
        c75_log("ident: no room to add message ids to param %u", param_id);
    }
    return r;
}

static int w_sendmsgs(void *dev, void *pkt)
{
    static const unsigned int ids[] = {IAP2_RG_START, IAP2_RG_STOP};
    return extend_msgs(dev, pkt, orig_sendmsgs, IDENT_MSGS_SENT, ids, 2);
}

static int w_recvmsgs(void *dev, void *pkt)
{
    static const unsigned int ids[] = {IAP2_RG_UPDATE, IAP2_RG_MANEUVER, IAP2_RG_LANE};
    return extend_msgs(dev, pkt, orig_recvmsgs, IDENT_MSGS_RECEIVED, ids, conf.lanes ? 3 : 2);
}

static int w_gps(void *dev, void *pkt)
{
    unsigned char comp[160];
    int r = orig_gps(dev, pkt), n;
    g_dev = dev;
    if (r == -1 || !injecting()) return r;
    n = c75_build_rg_component(comp, sizeof comp, conf.comp_id, conf.name, conf.max_text,
                               conf.max_maneuvers, conf.lanes);
    if (n > 0 && p_blob(dev, pkt, IDENT_RG_DISPLAY_COMPONENT, comp, n) == 0) {
        n_ident_added++;
        c75_log("ident: RouteGuidanceDisplayComponent id=%u added (%d bytes)", conf.comp_id, n);
    } else {
        c75_log("ident: could not add RouteGuidanceDisplayComponent");
    }
    return r;
}

/* ---- receive path ------------------------------------------------------------------- */
#define RING_SLOTS 16
#define SLOT_BYTES 2040
static struct {
    unsigned int msgid, len;
    unsigned char data[SLOT_BYTES];
} ring[RING_SLOTS];
static volatile unsigned int ring_head, ring_tail;   /* head: rx thread, tail: worker */

static void on_ctrl_msg(const c75_ctrl_msg *m)
{
    unsigned int i;
    if (conf.trace) c75_log("rx msg %04x len %u", m->msgid, m->params_len);
    switch (m->msgid) {
    case IAP2_IDENT_ACCEPTED:
        n_accepted++;
        write_file(PENDING_PATH, "0\n");
        if (!injecting() || !n_ident_added) return;
        start_due = 1;
        break;              /* queued with no parameters: the HMI bundle's "new session" marker */
    case IAP2_IDENT_REJECTED:
        n_rejected_seen++;
        if (!rejected && injecting()) {   /* any of our additions may be the reason */
            rejected = 1;   /* every later attempt in this process is the stock identification */
            write_file(REJECTED_PATH, "1\n");
            c75_log("ident: REJECTED by the device; route guidance off for this connection");
        }
        return;
    case IAP2_RG_UPDATE: n_rx[1]++; break;
    case IAP2_RG_MANEUVER: n_rx[2]++; break;
    case IAP2_RG_LANE: n_rx[4]++; break;
    default: return;
    }
    if (m->msgid == IAP2_IDENT_ACCEPTED) {
        if (ring_head - ring_tail >= RING_SLOTS) { n_drop++; return; }
        i = ring_head % RING_SLOTS;
        ring[i].msgid = m->msgid;
        ring[i].len = 0;
        __sync_synchronize();
        ring_head++;
        return;
    }
    if (m->params_len > SLOT_BYTES || ring_head - ring_tail >= RING_SLOTS) { n_drop++; return; }
    i = ring_head % RING_SLOTS;
    ring[i].msgid = m->msgid;
    ring[i].len = m->params_len;
    memcpy(ring[i].data, m->params, m->params_len);
    __sync_synchronize();
    ring_head++;
}

static void *hook_memcpy(void *dst, const void *src, size_t n)
{
    void *r = memcpy(dst, src, n);
    if ((uintptr_t)__builtin_return_address(0) == base + prof->rx_return) {
        c75_ctrl_msg m;
        if (c75_parse_link_packet((const unsigned char *)dst, n, &m)) on_ctrl_msg(&m);
    }
    return r;
}

/* ---- worker ------------------------------------------------------------------------- */
static int send_start(void)
{
    void *dev = (void *)g_dev, *pkt;
    unsigned char id[2];
    int rc;
    if (!dev) return -1;
    pkt = p_pop(dev);
    if (!pkt) return -1;
    id[0] = (unsigned char)(conf.comp_id >> 8);
    id[1] = (unsigned char)conf.comp_id;
    /* StartRouteGuidanceUpdates: 0 RouteGuidanceDisplayComponentIdentifier */
    rc = p_blob(dev, pkt, 0, id, 2);
    if (rc == 0) rc = p_send(dev, pkt, IAP2_RG_START);
    p_push(dev, pkt);
    return rc;
}

static void flush_ring(void)
{
    static char line[2 * SLOT_BYTES + 32];
    static unsigned int seq;
    while (ring_tail != ring_head) {
        unsigned int i = ring_tail % RING_SLOTS, n;
        __sync_synchronize();
        n = snprintf(line, 32, "%u %04x ", ++seq, ring[i].msgid);
        c75_hex(line + n, ring[i].data, ring[i].len);
        n += 2 * ring[i].len;
        line[n++] = '\n';
        {
            int fd = open(STREAM_PATH, O_WRONLY | O_CREAT | O_APPEND, 0644);
            if (fd >= 0) {
                off_t size = lseek(fd, 0, 2);
                if (size > STREAM_MAX) {      /* rotate: the reader notices the file shrank */
                    close(fd);
                    rename(STREAM_PATH, STREAM_PATH ".1");
                    fd = open(STREAM_PATH, O_WRONLY | O_CREAT | O_APPEND, 0644);
                }
                if (fd >= 0) { write(fd, line, n); close(fd); }
            }
        }
        ring_tail++;
    }
}

static void *worker(void *arg)
{
    unsigned int tick = 0, last_status = 0, zero_ticks = 0;
    (void)arg;
    for (;;) {
        delay(50);
        tick++;
        flush_ring();
        if (start_due) {
            start_due = 0;
            start_at = tick + conf.start_delay_ms / 50;
        }
        if (start_at && tick >= start_at) {
            int rc = send_start();
            start_at = 0;
            if (rc == 0) n_start_ok++; else n_start_fail++;
            c75_log("StartRouteGuidanceUpdates sent rc=%d", rc);
        }
        {
            int f = recv_free();
            if (f >= 0 && (recv_free_min < 0 || f < recv_free_min)) {
                recv_free_min = f;
                c75_log("receive buffers free: %d (new low)", f);
            }
            if (f == 0) zero_ticks++; else zero_ticks = 0;
            if (conf.watchdog && zero_ticks == 200) {        /* 10 s with no free receive buffer */
                c75_log("WATCHDOG: receive buffers exhausted for 10 s; ending mm-ipod, next start is stock");
                write_file(REJECTED_PATH, "stalled\n");
                write_file(STALL_PATH, "receive buffers exhausted\n");
                write_status();
                _exit(3);
            }
        }
        if (tick - last_status >= 40) { last_status = tick; write_status(); }
    }
    return 0;
}

/* ---- attach --------------------------------------------------------------------------- */

static int check_sym(void *h, const char *name, unsigned int off)
{
    void *s = dlsym(h, name);
    if ((uintptr_t)s != base + off) {
        snprintf(inactive_reason, sizeof inactive_reason, "symbol %s not where the profile says", name);
        return -1;
    }
    return 0;
}

static unsigned int *funcs_entry(unsigned int idx) { return (unsigned int *)(base + prof->ident_info_funcs + idx * 8); }

/* entries {param id, builder}; for the three wrapped ones the param id equals the index */
static int check_entry(unsigned int idx, unsigned int fn)
{
    unsigned int *e = funcs_entry(idx);
    return (e[0] == idx && e[1] == base + fn) ? 0 : -1;
}



static void attach(void *h)
{
    unsigned char sha[32];
    unsigned int size = 0, i;
    void *mod = dlsym(h, "ipod_module");
    Dl_info info;
    const char *path = DRIVER_DEFAULT;
    uintptr_t real_memcpy = (uintptr_t)dlsym(RTLD_DEFAULT, "memcpy");
    unsigned int *got;
    pthread_t tid;

    if (attached || !mod) return;
    mkdir("/mnt/ota/c75cp", 0755);
    load_conf();
    if (!conf.rg) { snprintf(inactive_reason, sizeof inactive_reason, "rg=0 in c75cp.conf"); goto out; }
    if (dladdr(mod, &info) && info.dli_fname && info.dli_fname[0] == '/') path = info.dli_fname;
    if (sha_file(path, sha, &size) < 0) {
        snprintf(inactive_reason, sizeof inactive_reason, "cannot read %s", path);
        goto out;
    }
    for (i = 0; i < C75_NPROFILES; i++)
        if (!memcmp(C75_PROFILES[i].sha256, sha, 32) && C75_PROFILES[i].size == size) prof = &C75_PROFILES[i];
    if (!prof) {
        char hex[65];
        c75_hex(hex, sha, 32);
        snprintf(inactive_reason, sizeof inactive_reason, "unknown driver sha256 %.16s... size %u", hex, size);
        goto out;
    }
    base = (uintptr_t)mod - prof->ipod_module;
    if (check_sym(h, "link_get_transport_data", prof->link_get_transport_data) ||
        check_sym(h, "ident_info_funcs", prof->ident_info_funcs) ||
        check_sym(h, "packet_addparam_blob", prof->packet_addparam_blob) ||
        check_sym(h, "packet_sendlist_pop", prof->packet_sendlist_pop) ||
        check_sym(h, "packet_sendlist_push", prof->packet_sendlist_push) ||
        check_sym(h, "link_send_message", prof->link_send_message))
        goto out;
    if (check_entry(prof->ident_sendmsgs_idx, prof->ident_sendmsgs_fn) ||
        check_entry(prof->ident_recvmsgs_idx, prof->ident_recvmsgs_fn) ||
        check_entry(prof->ident_gps_idx, prof->ident_gps_fn)) {
        snprintf(inactive_reason, sizeof inactive_reason, "ident_info_funcs differs from the profile");
        goto out;
    }
    if (*(unsigned int *)(base + prof->rx_return - 4) != prof->rx_bl_insn) {
        snprintf(inactive_reason, sizeof inactive_reason, "receive call site differs from the profile");
        goto out;
    }
    if (got_is_memcpy(path, prof->got_memcpy)) {
        snprintf(inactive_reason, sizeof inactive_reason, "GOT slot is not memcpy's in this file");
        goto out;
    }
    got = (unsigned int *)(base + prof->got_memcpy);
    /* bound now (the real memcpy) or still lazy (points into the driver's own PLT) */
    if (*got != real_memcpy && !(*got >= base && *got < base + prof->ident_info_funcs)) {
        snprintf(inactive_reason, sizeof inactive_reason, "memcpy GOT slot holds %#x", *got);
        goto out;
    }
    if (register_group()) {
        snprintf(inactive_reason, sizeof inactive_reason, "message group 0x52 already taken by something else");
        goto out;
    }
    group_registered = 1;
    p_blob = (blob_fn)(base + prof->packet_addparam_blob);
    p_pop = (pop_fn)(base + prof->packet_sendlist_pop);
    p_push = (push_fn)(base + prof->packet_sendlist_push);
    p_send = (send_fn)(base + prof->link_send_message);
    orig_sendmsgs = (ident_fn)funcs_entry(prof->ident_sendmsgs_idx)[1];
    orig_recvmsgs = (ident_fn)funcs_entry(prof->ident_recvmsgs_idx)[1];
    orig_gps = (ident_fn)funcs_entry(prof->ident_gps_idx)[1];
    if (pthread_create(&tid, 0, worker, 0) != 0) {
        snprintf(inactive_reason, sizeof inactive_reason, "cannot start worker thread");
        goto out;
    }
    pthread_detach(tid);
    attached = 1;
    __sync_synchronize();
    funcs_entry(prof->ident_sendmsgs_idx)[1] = (unsigned int)(uintptr_t)w_sendmsgs;
    funcs_entry(prof->ident_recvmsgs_idx)[1] = (unsigned int)(uintptr_t)w_recvmsgs;
    funcs_entry(prof->ident_gps_idx)[1] = (unsigned int)(uintptr_t)w_gps;
    *got = (unsigned int)(uintptr_t)hook_memcpy;
    __sync_synchronize();
    c75_log("attached: profile %s base %#x component %u lanes %d, group 0x52 registered, watchdog %d",
         prof->name, (unsigned int)base, conf.comp_id, conf.lanes, conf.watchdog);
    write_status();
    return;
out:
    c75_log("inactive: %s", inactive_reason);
    prof = 0;
    write_file(PENDING_PATH, "0\n");   /* not our fault if mm-ipod stops now */
    write_status();
}

/* ---- the one exported symbol ----------------------------------------------------------- */
__attribute__((visibility("default"))) void *dlopen(const char *path, int mode)
{
    static dlopen_fn real;
    void *h;
    if (!real) real = (dlopen_fn)dlsym(RTLD_NEXT, "dlopen");
    if (!real) return 0;
    h = real(path, mode);
    if (h && path && strstr(path, "ipod-drvr-iap2")) attach(h);
    return h;
}
