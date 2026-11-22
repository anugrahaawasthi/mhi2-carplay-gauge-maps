/* SPDX-License-Identifier: GPL-3.0-or-later */
#ifndef C75_SHA256_H
#define C75_SHA256_H

typedef struct {
    unsigned int h[8];
    unsigned char buf[64];
    unsigned int nbuf;
    unsigned long long total;
} c75_sha256;

void c75_sha256_init(c75_sha256 *c);
void c75_sha256_update(c75_sha256 *c, const void *data, unsigned int n);
void c75_sha256_final(c75_sha256 *c, unsigned char out[32]);

#endif
