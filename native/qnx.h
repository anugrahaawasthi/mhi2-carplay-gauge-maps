/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Minimal QNX 6.5 (armle-v7) declarations for a freestanding build without the QNX SDP.
 * Only what this library uses. Values are QNX's, not Linux's.
 */
#ifndef C75_QNX_H
#define C75_QNX_H

typedef unsigned int size_t;
typedef int ssize_t;
typedef int off_t;
typedef unsigned char uint8_t;
typedef unsigned short uint16_t;
typedef unsigned int uint32_t;
typedef unsigned long long uint64_t;
typedef int int32_t;
typedef unsigned int uintptr_t;
typedef int time_t;
typedef unsigned int pthread_t;
typedef __builtin_va_list va_list;
#define va_start(v, l) __builtin_va_start(v, l)
#define va_end(v) __builtin_va_end(v)
#define NULL ((void *)0)

#define O_RDONLY 000000
#define O_WRONLY 000001
#define O_APPEND 000010
#define O_CREAT 000400
#define O_TRUNC 001000

#define RTLD_DEFAULT ((void *)-2)
#define RTLD_NEXT ((void *)-3)

typedef struct {
    const char *dli_fname;
    void *dli_fbase;
    const char *dli_sname;
    void *dli_saddr;
} Dl_info;

void *dlopen(const char *path, int mode);
void *dlsym(void *handle, const char *name);
int dladdr(void *addr, Dl_info *info);

int open(const char *path, int oflag, ...);
ssize_t read(int fd, void *buf, size_t n);
ssize_t write(int fd, const void *buf, size_t n);
int close(int fd);
int rename(const char *from, const char *to);
off_t lseek(int fd, off_t off, int whence);

int pthread_create(pthread_t *tid, const void *attr, void *(*fn)(void *), void *arg);
int pthread_detach(pthread_t tid);
unsigned int delay(unsigned int ms);   /* QNX: sleep in milliseconds */
time_t time(time_t *t);
int getpid(void);
int mkdir(const char *path, unsigned int mode);
void _exit(int status);

int vsnprintf(char *s, size_t n, const char *fmt, va_list ap);
int snprintf(char *s, size_t n, const char *fmt, ...);
size_t strlen(const char *s);
int strcmp(const char *a, const char *b);
int strncmp(const char *a, const char *b, size_t n);
char *strstr(const char *h, const char *n);
void *memcpy(void *d, const void *s, size_t n);
void *memset(void *d, int c, size_t n);
int memcmp(const void *a, const void *b, size_t n);
unsigned long strtoul(const char *s, char **end, int base);

#endif
