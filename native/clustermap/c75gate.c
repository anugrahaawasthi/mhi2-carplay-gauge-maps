/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * See c75gate.h. Built into libc75map.so for the unit (QNX 6.5 headers) and on the
 * build machine for tests (tests/map_gate_test.c).
 */
#include <fcntl.h>
#include <stdio.h>
#include <string.h>
#include <time.h>
#include <unistd.h>
#include <sys/stat.h>
#include "c75gate.h"
#include "../sha256.h"

static char g_root[256] = "";

#define CONF_PATH "/mnt/app/c75cp/c75cp.conf"
#define DISABLE_PATH "/mnt/app/c75cp/disable"
#define SAFE_PATH "/mnt/ota/c75cp/SAFE_MODE"
#define MAP_SAFE_PATH "/mnt/ota/c75cp/MAP_SAFE_MODE"
#define MAP_BAD_BOOTS "/mnt/ota/c75cp/map-bad-boots"
#define MAP_LOG "/mnt/ota/c75cp/map.log"
#define MAP_LOG_OLD "/mnt/ota/c75cp/map.log.1"
#define INERT_PATH "/dev/shmem/c75cp-map.inert"
#define STARTS_PATH "/dev/shmem/c75cp-map.starts"
#define BAD_PATH "/dev/shmem/c75cp-map.bad"

#define KILL_STARTS 3
#define KILL_WINDOW_S 120
#define BAD_SESSION_S 20
#define BAD_IN_A_ROW 2
#define BAD_BOOTS_TO_SAFE 3
#define LOG_MAX (256 * 1024)

/* libairplay.so builds the hook was checked against (work/carplay-map/REPORT.md). */
static const unsigned char KNOWN[][32] = {
    /* K3341 MU1426 (= VW K3342, where the cluster map is car-tested): 857735 bytes */
    {0x34, 0x50, 0x3a, 0x9f, 0x18, 0x79, 0x94, 0x20, 0x00, 0x5d, 0x7b, 0xd4, 0x0c, 0x3c, 0xbf, 0x84,
     0x63, 0x4c, 0x8c, 0x90, 0x30, 0xbb, 0x0d, 0xcb, 0xa7, 0x9d, 0x51, 0x9f, 0x02, 0x27, 0xe9, 0x49},
};

static long default_now(void) { return (long)time(NULL); }
long (*c75_now)(void) = default_now;

void c75_gate_set_root(const char *root)
{
    size_t n = strlen(root);
    if (n >= sizeof g_root) n = sizeof g_root - 1;
    memcpy(g_root, root, n);
    g_root[n] = 0;
}

static const char *P(const char *path, char *buf, size_t n)
{
    snprintf(buf, n, "%s%s", g_root, path);
    return buf;
}

static int exists(const char *path)
{
    char b[320];
    return access(P(path, b, sizeof b), F_OK) == 0;
}

static int read_text(const char *path, char *out, size_t n)
{
    char b[320];
    int fd = open(P(path, b, sizeof b), O_RDONLY), r;
    if (fd < 0) return -1;
    r = (int)read(fd, out, n - 1);
    close(fd);
    if (r < 0) r = 0;
    out[r] = 0;
    return r;
}

static void write_text(const char *path, const char *s)
{
    char b[320];
    int fd = open(P(path, b, sizeof b), O_WRONLY | O_CREAT | O_TRUNC, 0644);
    if (fd < 0) return;
    (void)write(fd, s, strlen(s));
    close(fd);
}

static long read_long(const char *path)
{
    char t[32];
    long v = 0;
    if (read_text(path, t, sizeof t) <= 0) return 0;
    sscanf(t, "%ld", &v);
    return v;
}

static void write_long(const char *path, long v)
{
    char t[32];
    snprintf(t, sizeof t, "%ld\n", v);
    write_text(path, t);
}

/* ---- mode ---------------------------------------------------------------------- */
int c75_map_mode_parse(const char *s)
{
    const char *p = s;
    int mode = C75_MAP_OFF;
    while (p && *p) {
        const char *eol = strchr(p, '\n');
        size_t len = eol ? (size_t)(eol - p) : strlen(p);
        if (len > 11 && strncmp(p, "clustermap=", 11) == 0) {
            const char *v = p + 11;
            size_t vl = len - 11, k = 0;
            while (k < vl && v[k] != ' ' && v[k] != '\t' && v[k] != '#' && v[k] != '\r') k++;
            if (k == 2 && strncmp(v, "on", 2) == 0) mode = C75_MAP_ON;
            else if (k == 7 && strncmp(v, "passive", 7) == 0) mode = C75_MAP_PASSIVE;
            else if (k == 6 && strncmp(v, "verify", 6) == 0) mode = C75_MAP_VERIFY;
            else mode = C75_MAP_OFF;       /* off, 0, or anything unknown */
        }
        p = eol ? eol + 1 : NULL;
    }
    return mode;
}

int c75_map_mode(void)
{
    static char buf[4096];
    if (read_text(CONF_PATH, buf, sizeof buf) <= 0) return C75_MAP_OFF;
    return c75_map_mode_parse(buf);
}

const char *c75_map_mode_name(int mode)
{
    switch (mode) {
    case C75_MAP_VERIFY: return "verify";
    case C75_MAP_PASSIVE: return "passive";
    case C75_MAP_ON: return "on";
    default: return "off";
    }
}

/* ---- guards ---------------------------------------------------------------------- */
int c75_map_inert(char *why, size_t n)
{
    char buf[512], out[512];
    long now = c75_now(), t;
    int recent = 0, k = 0;
    const char *p;
    size_t o = 0;

    if (exists(DISABLE_PATH)) { snprintf(why, n, "c75cp disabled"); return 1; }
    if (exists(SAFE_PATH)) { snprintf(why, n, "c75cp safe mode"); return 1; }
    if (exists(MAP_SAFE_PATH)) { snprintf(why, n, "map safe mode (bad sessions on 3 boots)"); return 1; }
    if (exists(INERT_PATH)) {
        read_text(INERT_PATH, buf, sizeof buf);
        snprintf(why, n, "inert until reboot: %.80s", buf);
        return 1;
    }
    /* replug kill switch: keep the start times of the last 120 s, newest last */
    if (read_text(STARTS_PATH, buf, sizeof buf) < 0) buf[0] = 0;
    for (p = buf; *p; ) {
        if (sscanf(p, "%ld", &t) == 1 && now - t < KILL_WINDOW_S && t <= now) {
            o += (size_t)snprintf(out + o, sizeof out - o, "%ld\n", t);
            recent++;
        }
        while (*p && *p != '\n') p++;
        if (*p) p++;
        if (++k > 32 || o > sizeof out - 24) break;
    }
    snprintf(out + o, sizeof out - o, "%ld\n", now);
    write_text(STARTS_PATH, out);
    if (recent + 1 >= KILL_STARTS) {
        write_text(INERT_PATH, "3 CarPlay starts within 2 minutes (replug kill switch)\n");
        snprintf(why, n, "replug kill switch");
        return 1;
    }
    return 0;
}

/* ---- identity ---------------------------------------------------------------------- */
int c75_libairplay_known(const char *path)
{
    unsigned char buf[8192], h[32];
    c75_sha256 c;
    int fd = open(path, O_RDONLY), r;
    size_t i;
    if (fd < 0) return 0;
    c75_sha256_init(&c);
    while ((r = (int)read(fd, buf, sizeof buf)) > 0) c75_sha256_update(&c, buf, (unsigned int)r);
    close(fd);
    c75_sha256_final(&c, h);
    for (i = 0; i < sizeof KNOWN / sizeof KNOWN[0]; i++)
        if (memcmp(KNOWN[i], h, 32) == 0) return 1;
    return 0;
}

/* ---- bad-session guard ------------------------------------------------------------ */
static long g_started, g_streamed;

void c75_map_session_started(void) { g_started = c75_now(); g_streamed = 0; }

void c75_map_streaming(void)
{
    if (!g_streamed) write_long(BAD_PATH, 0);    /* a good session resets the count */
    g_streamed = 1;
}

void c75_map_session_ended(void)
{
    long bad;
    if (!g_started) return;
    if (!g_streamed && c75_now() - g_started < BAD_SESSION_S) {
        bad = read_long(BAD_PATH) + 1;
        write_long(BAD_PATH, bad);
        if (bad >= BAD_IN_A_ROW) {
            long boots = read_long(MAP_BAD_BOOTS) + 1;
            write_long(MAP_BAD_BOOTS, boots);
            write_text(INERT_PATH, "2 CarPlay sessions in a row ended within 20 s without cluster video\n");
            if (boots >= BAD_BOOTS_TO_SAFE)
                write_text(MAP_SAFE_PATH, "bad CarPlay sessions with the cluster map on 3 boots\n");
        }
    }
    g_started = 0;
}

/* ---- persistent log ---------------------------------------------------------------- */
#define PERSIST_PER_MIN 120
static long g_persist_minute = -1;
static int g_persist_count, g_persist_dropped;

void c75_map_persist(const char *line, size_t n)
{
    char b[320], o[320], note[64];
    struct stat st;
    int fd, k = 0;
    long minute = c75_now() / 60;
    if (minute != g_persist_minute) {
        if (g_persist_dropped)
            k = snprintf(note, sizeof note, "[c75cp] %d log lines not kept (rate limit)\n", g_persist_dropped);
        g_persist_minute = minute;
        g_persist_count = 0;
        g_persist_dropped = 0;
    }
    if (++g_persist_count > PERSIST_PER_MIN) { g_persist_dropped++; return; }
    P(MAP_LOG, b, sizeof b);
    if (stat(b, &st) == 0 && st.st_size > LOG_MAX) rename(b, P(MAP_LOG_OLD, o, sizeof o));
    fd = open(b, O_WRONLY | O_CREAT | O_APPEND, 0644);
    if (fd < 0) return;
    if (k > 0) (void)write(fd, note, (size_t)k);
    (void)write(fd, line, n);
    close(fd);
}
