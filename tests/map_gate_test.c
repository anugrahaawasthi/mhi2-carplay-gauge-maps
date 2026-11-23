/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Host tests for the cluster-map gate (native/clustermap/c75gate.c): mode parsing, the safety
 * guards, the libairplay identity check and the flash-friendly log. Every path is redirected
 * into a temporary folder with c75_gate_set_root.
 *   cc -Inative native/sha256.c native/clustermap/c75gate.c tests/map_gate_test.c
 *   ./a.out [libairplay.so]   (with the unit's library: it must be recognised)
 */
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>
#include <sys/stat.h>
#include "clustermap/c75gate.h"

static int fails;
#define CHECK(c) do { if (!(c)) { printf("FAIL %s:%d %s\n", __FILE__, __LINE__, #c); fails++; } } while (0)

static char root[256];
static long fake_now;
static long now_fn(void) { return fake_now; }

static void path(char *out, const char *p) { snprintf(out, 320, "%s%s", root, p); }

static void put(const char *p, const char *text)
{
    char f[320];
    FILE *o;
    path(f, p);
    o = fopen(f, "w");
    if (!o) { printf("cannot write %s\n", f); exit(2); }
    fputs(text, o);
    fclose(o);
}

static int has(const char *p) { char f[320]; path(f, p); return access(f, F_OK) == 0; }
static void del(const char *p) { char f[320]; path(f, p); unlink(f); }

static long num(const char *p)
{
    char f[320];
    long v = -1;
    FILE *i;
    path(f, p);
    i = fopen(f, "r");
    if (!i) return -1;
    if (fscanf(i, "%ld", &v) != 1) v = -1;
    fclose(i);
    return v;
}

static int lines(const char *p)
{
    char f[320];
    int c, n = 0;
    FILE *i;
    path(f, p);
    i = fopen(f, "r");
    if (!i) return 0;
    while ((c = fgetc(i)) != EOF) if (c == '\n') n++;
    fclose(i);
    return n;
}

static void reset_volatile(void)
{
    /* a reboot clears /dev/shmem */
    del("/dev/shmem/c75cp-map.inert");
    del("/dev/shmem/c75cp-map.starts");
    del("/dev/shmem/c75cp-map.bad");
}

static void test_mode(void)
{
    CHECK(c75_map_mode_parse("") == C75_MAP_OFF);
    CHECK(c75_map_mode_parse("debug=1\n") == C75_MAP_OFF);
    CHECK(c75_map_mode_parse("clustermap=on\n") == C75_MAP_ON);
    CHECK(c75_map_mode_parse("clustermap=on") == C75_MAP_ON);
    CHECK(c75_map_mode_parse("clustermap=passive   # comment\n") == C75_MAP_PASSIVE);
    CHECK(c75_map_mode_parse("clustermap=verify\r\n") == C75_MAP_VERIFY);
    CHECK(c75_map_mode_parse("clustermap=off\n") == C75_MAP_OFF);
    CHECK(c75_map_mode_parse("clustermap=1\n") == C75_MAP_OFF);          /* unknown: off */
    CHECK(c75_map_mode_parse("clustermap=onn\n") == C75_MAP_OFF);
    CHECK(c75_map_mode_parse("clustermap=\n") == C75_MAP_OFF);
    CHECK(c75_map_mode_parse("# clustermap=on\n") == C75_MAP_OFF);       /* commented out */
    CHECK(c75_map_mode_parse(" clustermap=on\n") == C75_MAP_OFF);        /* keys start a line */
    CHECK(c75_map_mode_parse("clustermap=on\nclustermap=verify\n") == C75_MAP_VERIFY); /* last wins */
    CHECK(c75_map_mode_parse("xclustermap=on\n") == C75_MAP_OFF);
    CHECK(!strcmp(c75_map_mode_name(C75_MAP_PASSIVE), "passive"));
    CHECK(!strcmp(c75_map_mode_name(99), "off"));

    CHECK(c75_map_mode() == C75_MAP_OFF);                                /* no conf file */
    put("/mnt/app/c75cp/c75cp.conf", "debug=1\nclustermap=verify\narrow_view=1\n");
    CHECK(c75_map_mode() == C75_MAP_VERIFY);
    put("/mnt/app/c75cp/c75cp.conf", "debug=1\n");
    CHECK(c75_map_mode() == C75_MAP_OFF);
}

static void test_guards(void)
{
    char why[128];
    reset_volatile();
    fake_now = 100000;
    CHECK(!c75_map_inert(why, sizeof why));

    put("/mnt/app/c75cp/disable", "");
    CHECK(c75_map_inert(why, sizeof why) && strstr(why, "disabled"));
    del("/mnt/app/c75cp/disable");
    put("/mnt/ota/c75cp/SAFE_MODE", "");
    CHECK(c75_map_inert(why, sizeof why) && strstr(why, "safe mode"));
    del("/mnt/ota/c75cp/SAFE_MODE");
    put("/mnt/ota/c75cp/MAP_SAFE_MODE", "");
    CHECK(c75_map_inert(why, sizeof why) && strstr(why, "map safe mode"));
    del("/mnt/ota/c75cp/MAP_SAFE_MODE");

    /* replug kill switch: 3 CarPlay starts within 120 s */
    reset_volatile();
    fake_now = 200000; CHECK(!c75_map_inert(why, sizeof why));
    fake_now += 50;    CHECK(!c75_map_inert(why, sizeof why));
    fake_now += 60;    CHECK(c75_map_inert(why, sizeof why) && strstr(why, "kill switch"));
    CHECK(has("/dev/shmem/c75cp-map.inert"));
    fake_now += 1000;  /* stays inert until a reboot clears /dev/shmem */
    CHECK(c75_map_inert(why, sizeof why) && strstr(why, "until reboot"));

    /* spaced-out starts never trip it */
    reset_volatile();
    fake_now = 300000;
    {
        int i, tripped = 0;
        for (i = 0; i < 20; i++) { tripped |= c75_map_inert(why, sizeof why); fake_now += 70; }
        CHECK(!tripped);
    }
    /* garbage in the starts file is ignored */
    reset_volatile();
    put("/dev/shmem/c75cp-map.starts", "x\n\n999999999999\n-5\n");
    fake_now = 400000;
    CHECK(!c75_map_inert(why, sizeof why));
    reset_volatile();
}

static void test_bad_sessions(void)
{
    char why[128];
    reset_volatile();
    del("/mnt/ota/c75cp/map-bad-boots");
    del("/mnt/ota/c75cp/MAP_SAFE_MODE");
    fake_now = 500000;

    /* a session that streams is good and resets the count */
    c75_map_session_started(); fake_now += 5; c75_map_streaming(); fake_now += 5; c75_map_session_ended();
    CHECK(num("/dev/shmem/c75cp-map.bad") == 0);

    /* a long session without video is not counted (the phone may just not show the map) */
    c75_map_session_started(); fake_now += 60; c75_map_session_ended();
    CHECK(num("/dev/shmem/c75cp-map.bad") == 0);

    /* two short sessions without video in a row: inert until reboot, one bad boot */
    c75_map_session_started(); fake_now += 5; c75_map_session_ended();
    CHECK(num("/dev/shmem/c75cp-map.bad") == 1);
    CHECK(!has("/dev/shmem/c75cp-map.inert"));
    c75_map_session_started(); fake_now += 5; c75_map_session_ended();
    CHECK(has("/dev/shmem/c75cp-map.inert"));
    CHECK(num("/mnt/ota/c75cp/map-bad-boots") == 1);
    CHECK(c75_map_inert(why, sizeof why));

    /* an end without a start (teardown before Start) does nothing */
    reset_volatile();
    c75_map_session_ended();
    CHECK(num("/dev/shmem/c75cp-map.bad") == -1);

    /* the same on two more boots: map safe mode, which survives reboots */
    {
        int boot;
        for (boot = 2; boot <= 3; boot++) {
            reset_volatile();
            fake_now += 1000;
            c75_map_session_started(); fake_now += 3; c75_map_session_ended();
            c75_map_session_started(); fake_now += 3; c75_map_session_ended();
            CHECK(num("/mnt/ota/c75cp/map-bad-boots") == boot);
        }
    }
    CHECK(has("/mnt/ota/c75cp/MAP_SAFE_MODE"));
    reset_volatile();
    CHECK(c75_map_inert(why, sizeof why) && strstr(why, "map safe mode"));
    del("/mnt/ota/c75cp/MAP_SAFE_MODE");
    del("/mnt/ota/c75cp/map-bad-boots");
    reset_volatile();
}

static void test_log(void)
{
    char line[64], f[320];
    int i;
    del("/mnt/ota/c75cp/map.log");
    del("/mnt/ota/c75cp/map.log.1");
    fake_now = 600000 * 60L;
    for (i = 0; i < 130; i++) {
        int n = snprintf(line, sizeof line, "line %d\n", i);
        c75_map_persist(line, (size_t)n);
    }
    CHECK(lines("/mnt/ota/c75cp/map.log") == 120);       /* rate limit: 120 a minute */
    fake_now += 60;
    c75_map_persist("next\n", 5);
    CHECK(lines("/mnt/ota/c75cp/map.log") == 122);       /* + "10 log lines not kept" + next */

    /* rotation at 256 KB: one old copy */
    path(f, "/mnt/ota/c75cp/map.log");
    {
        FILE *o = fopen(f, "a");
        for (i = 0; i < 3000; i++) fputs("0123456789012345678901234567890123456789012345678901234567890123456789012345678901234567890\n", o);
        fclose(o);
    }
    fake_now += 60;
    c75_map_persist("after\n", 6);
    CHECK(has("/mnt/ota/c75cp/map.log.1"));
    CHECK(lines("/mnt/ota/c75cp/map.log") == 1);
}

static void test_identity(const char *unit_lib)
{
    char f[320];
    path(f, "/not-airplay.so");
    put("/not-airplay.so", "not the library");
    CHECK(!c75_libairplay_known(f));
    CHECK(!c75_libairplay_known("/nonexistent/libairplay.so"));
    if (unit_lib) {
        CHECK(c75_libairplay_known(unit_lib));
        printf("unit libairplay recognised: %s\n", c75_libairplay_known(unit_lib) ? "yes" : "NO");
    }
}

int main(int argc, char **argv)
{
    char d[320];
    const char *dirs[] = {"/mnt/app/c75cp", "/mnt/ota/c75cp", "/dev/shmem", NULL};
    int i;
    snprintf(root, sizeof root, "%s/c75map-test-XXXXXX", getenv("TMPDIR") ? getenv("TMPDIR") : "/tmp");
    if (!mkdtemp(root)) { perror("mkdtemp"); return 2; }
    for (i = 0; dirs[i]; i++) {
        char *p;
        path(d, dirs[i]);
        for (p = d + strlen(root) + 1; *p; p++) if (*p == '/') { *p = 0; mkdir(d, 0755); *p = '/'; }
        mkdir(d, 0755);
    }
    c75_gate_set_root(root);
    c75_now = now_fn;

    test_mode();
    test_guards();
    test_bad_sessions();
    test_log();
    test_identity(argc > 1 ? argv[1] : NULL);

    printf("map gate tests: %s (%s)\n", fails ? "FAILED" : "all passed", root);
    return fails ? 1 : 0;
}
