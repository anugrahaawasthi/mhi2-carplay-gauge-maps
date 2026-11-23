/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * mhi2-c75-carplay gate for the CarPlay cluster-map hook: which mode to run in, the
 * safety guards, the libairplay identity check and a persistent log. The hook calls
 * these; everything here fails towards "inert" (exactly stock CarPlay).
 */
#ifndef C75GATE_H
#define C75GATE_H

#include <stddef.h>

enum c75_map_mode {
    C75_MAP_OFF = 0,      /* hook loaded but does nothing (pure pass-through) */
    C75_MAP_VERIFY = 1,   /* run every check, log the result, install nothing */
    C75_MAP_PASSIVE = 2,  /* install the hooks, never advertise the cluster display */
    C75_MAP_ON = 3        /* full feature */
};

/* Folder prefix for every path below ("" on the unit; a temp folder in host tests). */
void c75_gate_set_root(const char *root);

/* Mode from c75cp.conf ("clustermap=off|verify|passive|on", default off). */
int c75_map_mode(void);
int c75_map_mode_parse(const char *conf_text);
const char *c75_map_mode_name(int mode);

/* 1 if a guard says stay inert; why gets a short reason. Also records this start for
 * the replug kill switch (3 CarPlay starts within 120 s: inert until reboot). */
int c75_map_inert(char *why, size_t n);

/* 1 if the file's SHA-256 is a libairplay build this hook was verified against. */
int c75_libairplay_known(const char *path);

/* Session accounting for the bad-session guard (mode on only): a whole-session teardown
 * within 20 s of Start that never streamed counts as bad; 2 in a row make the map inert
 * until reboot, and the third time that happens across boots sets MAP_SAFE_MODE. */
void c75_map_session_started(void);
void c75_map_streaming(void);
void c75_map_session_ended(void);

/* Append one log line to /mnt/ota/c75cp/map.log (rotated once at 256 KB). Flash-friendly:
 * at most 120 lines a minute reach the file; the rest are counted and the count logged. */
void c75_map_persist(const char *line, size_t n);

/* Starts the player supervisor (launcher.c); the hook calls it in clustermap=on only. */
void c75_launcher_start(void);

/* Time source for the guards (seconds); replaceable in host tests. */
extern long (*c75_now)(void);

#endif
