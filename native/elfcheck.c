/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * File checks on the iAP2 driver before anything is hooked. Builds for the unit (qnx.h)
 * and for the build machine (-DC75_HOST, tests/native_test.c).
 */
#ifdef C75_HOST
#include <fcntl.h>
#include <string.h>
#include <unistd.h>
#else
#include "qnx.h"
#endif
#include "sha256.h"
#include "elfcheck.h"

int sha_file(const char *path, unsigned char out[32], unsigned int *size)
{
    static unsigned char buf[16384];
    c75_sha256 c;
    int fd = open(path, O_RDONLY), n;
    if (fd < 0) return -1;
    c75_sha256_init(&c);
    *size = 0;
    while ((n = read(fd, buf, sizeof buf)) > 0) { c75_sha256_update(&c, buf, n); *size += n; }
    close(fd);
    c75_sha256_final(&c, out);
    return 0;
}

/* The profile's GOT slot must be the driver file's R_ARM_JUMP_SLOT for memcpy. */
static int read_at(int fd, unsigned int off, void *buf, unsigned int n)
{
    return (lseek(fd, off, 0) == (off_t)off && read(fd, buf, n) == (ssize_t)n) ? 0 : -1;
}

int got_is_memcpy(const char *path, unsigned int got)
{
    unsigned int eh[13], ph[8][8], dyn[2], jmprel = 0, relsz = 0, symtab = 0, strtab = 0, i, j, nph;
    int fd = open(path, O_RDONLY), ok = -1;
    unsigned int dynoff = 0, dynsz = 0;
    if (fd < 0) return -1;
    if (read_at(fd, 0, eh, 52)) goto done;
    nph = eh[11] & 0xffff;                       /* e_phnum: low half of word 11 */
    if (nph > 8) goto done;
    for (i = 0; i < nph; i++) {
        if (read_at(fd, eh[7] + i * 32, ph[i], 32)) goto done;   /* e_phoff */
        if (ph[i][0] == 2) { dynoff = ph[i][1]; dynsz = ph[i][4]; }
    }
    for (j = 0; j + 8 <= dynsz; j += 8) {
        if (read_at(fd, dynoff + j, dyn, 8)) goto done;
        if (dyn[0] == 0) break;
        if (dyn[0] == 23) jmprel = dyn[1];
        else if (dyn[0] == 2) relsz = dyn[1];
        else if (dyn[0] == 6) symtab = dyn[1];
        else if (dyn[0] == 5) strtab = dyn[1];
    }
#define V2O(v, o) do { o = 0; for (i = 0; i < nph; i++) \
        if (ph[i][0] == 1 && (v) >= ph[i][2] && (v) < ph[i][2] + ph[i][4]) o = ph[i][1] + (v) - ph[i][2]; } while (0)
    {
        unsigned int jo, so, to, rel[2], sym[4];
        char name[8];
        V2O(jmprel, jo); V2O(symtab, so); V2O(strtab, to);
        if (!jo || !so || !to) goto done;
        for (j = 0; j + 8 <= relsz; j += 8) {
            if (read_at(fd, jo + j, rel, 8)) goto done;
            if (rel[0] != got) continue;
            if ((rel[1] & 0xff) != 22) goto done;      /* R_ARM_JUMP_SLOT */
            if (read_at(fd, so + (rel[1] >> 8) * 16, sym, 16)) goto done;
            if (read_at(fd, to + sym[0], name, 7)) goto done;
            ok = memcmp(name, "memcpy", 7) == 0 ? 0 : -1;
            break;
        }
    }
#undef V2O
done:
    close(fd);
    return ok;
}
