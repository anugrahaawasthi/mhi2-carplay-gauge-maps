/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Host tests for the parts of libc75cp.so that do not need the unit:
 *   cc -DC75_HOST -Inative native/sha256.c native/iap2.c native/elfcheck.c tests/native_test.c
 *   ./a.out [driver.so]   (with a driver file: checks its profile hash and GOT slot)
 */
#include <stdio.h>
#include <string.h>
#include "sha256.h"
#include "iap2.h"
#include "elfcheck.h"

static int fails;
#define CHECK(c) do { if (!(c)) { printf("FAIL %s:%d %s\n", __FILE__, __LINE__, #c); fails++; } } while (0)

static void hex32(const unsigned char *h, char *out) { c75_hex(out, h, 32); }

static void test_sha(void)
{
    unsigned char h[32];
    char x[65];
    c75_sha256 c;
    c75_sha256_init(&c); c75_sha256_update(&c, "abc", 3); c75_sha256_final(&c, h); hex32(h, x);
    CHECK(!strcmp(x, "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"));
    c75_sha256_init(&c);
    {   /* 1,000,000 x 'a' in odd-sized pieces */
        static char a[997]; int left = 1000000; memset(a, 'a', sizeof a);
        while (left > 0) { int n = left < 997 ? left : 997; c75_sha256_update(&c, a, n); left -= n; }
    }
    c75_sha256_final(&c, h); hex32(h, x);
    CHECK(!strcmp(x, "cdc76e5c9914fb9281a1c7e284d73e67f1809a48a497200e046d39ccc7112cd0"));
}

static void test_parse(void)
{
    /* link packet: FF 5A len(2) ctrl seq ack sess hdrck | 40 40 len(2) 52 01 | param | ck */
    unsigned char p[64] = {0xFF, 0x5A, 0, 0, 0x40, 1, 2, 1, 0,
                           0x40, 0x40, 0x00, 0x0e, 0x52, 0x01,
                           0x00, 0x08, 0x00, 0x03, 'A', '1', 0, 0};
    unsigned int n = 9 + 14 + 1;
    c75_ctrl_msg m;
    p[2] = 0; p[3] = (unsigned char)n;
    CHECK(c75_parse_link_packet(p, n, &m) == 1);
    CHECK(m.msgid == 0x5201);
    CHECK(m.params_len == 8);
    CHECK(c75_be16(m.params) == 8 && c75_be16(m.params + 2) == 3);
    CHECK(c75_parse_link_packet(p, n - 1, &m) == 0);           /* length mismatch */
    p[9] = 0x41; CHECK(c75_parse_link_packet(p, n, &m) == 0);   /* not a control message */
    p[9] = 0x40; p[0] = 0xFE; CHECK(c75_parse_link_packet(p, n, &m) == 0);
    p[0] = 0xFF; p[12] = 0x40; CHECK(c75_parse_link_packet(p, n, &m) == 0);  /* msg longer than packet */
    CHECK(c75_parse_link_packet(p, 9, &m) == 0);                /* ACK-only packet */
}

static void test_component(void)
{
    unsigned char b[160];
    int n = c75_build_rg_component(b, sizeof b, 0x0C75, "Cluster", 64, 8, 0);
    /* 6 uint16 params (6 bytes each) + name (4 + 8) */
    CHECK(n == 6 * 6 + 12);
    CHECK(c75_be16(b) == 6 && c75_be16(b + 2) == 0 && c75_be16(b + 4) == 0x0C75);
    CHECK(c75_be16(b + 6) == 12 && c75_be16(b + 8) == 1 && !memcmp(b + 10, "Cluster", 8));
    CHECK(c75_be16(b + n - 6) == 6 && c75_be16(b + n - 4) == 6 && c75_be16(b + n - 2) == 8);
    CHECK(c75_build_rg_component(b, sizeof b, 1, "x", 64, 8, 1) == 8 * 6 + 6);
    CHECK(c75_build_rg_component(b, 20, 1, "x", 64, 8, 0) == -1);
}

static void test_extend(void)
{
    /* param 7 with 0x4E09 and 0x5201 already listed */
    unsigned char b[32] = {0x00, 0x08, 0x00, 0x07, 0x4E, 0x09, 0x52, 0x01};
    unsigned int add[] = {0x5201, 0x5202, 0x5204};
    CHECK(c75_extend_msgid_param(b, 4, add, 3) == 4);
    CHECK(c75_be16(b) == 12);
    CHECK(c75_be16(b + 8) == 0x5202 && c75_be16(b + 10) == 0x5204);
    CHECK(c75_extend_msgid_param(b, 0, add, 3) == 0);           /* all present now */
    {
        unsigned char e[16] = {0x00, 0x04, 0x00, 0x06};          /* empty list */
        unsigned int s[] = {0x5200, 0x5203};
        CHECK(c75_extend_msgid_param(e, 2, s, 2) == -1);         /* no room for both */
        CHECK(c75_be16(e) == 4);                                 /* untouched */
        CHECK(c75_extend_msgid_param(e, 4, s, 2) == 4 && c75_be16(e) == 8);
    }
    {
        unsigned char d[16] = {0x00, 0x04, 0x00, 0x06};
        unsigned int s[] = {0x5200, 0x5200};                     /* duplicate in the request */
        CHECK(c75_extend_msgid_param(d, 8, s, 2) == 2 && c75_be16(d) == 6);
    }
}

static void test_driver(const char *path)
{
    unsigned char h[32];
    unsigned int size;
    char x[65];
    CHECK(sha_file(path, h, &size) == 0);
    hex32(h, x);
    printf("driver %s size %u sha256 %s\n", path, size, x);
    CHECK(got_is_memcpy(path, 0xa98fc) == 0);
    CHECK(got_is_memcpy(path, 0xa9940) != 0);   /* that slot is write() */
}

int main(int argc, char **argv)
{
    test_sha();
    test_parse();
    test_component();
    test_extend();
    if (argc > 1) test_driver(argv[1]);
    printf(fails ? "native tests: %d FAILED\n" : "native tests: PASS\n", fails);
    return fails != 0;
}
