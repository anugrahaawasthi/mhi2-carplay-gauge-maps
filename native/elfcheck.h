/* SPDX-License-Identifier: GPL-3.0-or-later */
#ifndef C75_ELFCHECK_H
#define C75_ELFCHECK_H
/* SHA-256 and size of a file. 0 on success. */
int sha_file(const char *path, unsigned char out[32], unsigned int *size);
/* 0 if got (an ELF virtual address) is the R_ARM_JUMP_SLOT relocation of memcpy in path. */
int got_is_memcpy(const char *path, unsigned int got);
#endif
