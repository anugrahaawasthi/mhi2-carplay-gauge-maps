/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * dmdt (the display manager tool) buffers stdout when it is not a terminal and exits
 * without flushing, so a script reading "dmdt gd" through a pipe gets nothing. Preloaded
 * into dmdt only, this flushes before the exit. Same idea as mib-cluster-map's
 * dmdt_flush/dmdt_flush.c (GPL-3.0, MacsInSpace and contributors).
 */
#include <stdio.h>
#include <stdlib.h>

void _exit(int status)
{
    (void)fflush(stdout);
    (void)fflush(stderr);
    _Exit(status);
}
