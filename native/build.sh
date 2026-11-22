#!/bin/sh
# SPDX-License-Identifier: GPL-3.0-or-later
# Build libc75cp.so for QNX 6.5 armle-v7 with arm-none-eabi-gcc (no QNX SDP needed).
# It links against a stub libc.so.3 that exports exactly the functions declared in qnx.h,
# so the link fails if the code uses anything else. Optional: pass a unit's own
# /proc/boot/libc.so.3 to prove every import exists on that firmware.
#   sh native/build.sh [OUTDIR] [unit libc.so.3]
set -eu
H=$(cd "$(dirname "$0")" && pwd)
OUT=${1:-$H/../out}
ULIBC=${2:-}
B=$OUT/native-build
mkdir -p "$B" "$OUT"
CC=${CROSS:-arm-none-eabi}-gcc
command -v "$CC" >/dev/null || { echo "need $CC (brew install arm-none-eabi-gcc arm-none-eabi-binutils)"; exit 1; }
GI=$($CC -print-file-name=include)
CF="-march=armv7-a -marm -mfloat-abi=soft -mno-unaligned-access -fno-short-enums -fPIC -O2 -std=gnu99
 -ffreestanding -fno-builtin -nostdinc -isystem $GI -fvisibility=hidden
 -Wall -Wextra -Wno-unused-parameter -Werror"
for s in sha256 iap2 elfcheck hook; do
  $CC $CF -c "$H/$s.c" -o "$B/$s.o"
done
# libgcc for 64-bit and division helpers the compiler may call
LIBGCC=$($CC -march=armv7-a -mfloat-abi=soft -print-libgcc-file-name)

# stub libc.so.3: every function declared in qnx.h, nothing else
SYMS=$(sed 's|/\*.*\*/||' "$H/qnx.h" | sed -n 's/^[a-z_ ]*[ *]\([a-z_][a-z_0-9]*\)(.*); *$/\1/p' | sort -u)
{ echo '.syntax unified'; echo '.text'
  for n in $SYMS; do printf '.global %s\n.type %s,%%function\n%s: bx lr\n' "$n" "$n" "$n"; done; } > "$B/libc-stub.S"
${CROSS:-arm-none-eabi}-as -march=armv7-a -o "$B/libc-stub.o" "$B/libc-stub.S"
${CROSS:-arm-none-eabi}-ld -shared -soname libc.so.3 -o "$B/libc.so.3" "$B/libc-stub.o"

${CROSS:-arm-none-eabi}-ld -shared -soname libc75cp.so --no-undefined --hash-style=sysv \
  --version-script "$H/exports.map" -o "$OUT/libc75cp.so" \
  "$B/sha256.o" "$B/iap2.o" "$B/elfcheck.o" "$B/hook.o" "$LIBGCC" "$B/libc.so.3"
# QNX's own libraries carry e_flags 0x5000002 (EABI5); the linker writes the soft-float bit.
python3 -I -c "import struct,sys;f=open(sys.argv[1],'r+b');f.seek(0x24);f.write(struct.pack('<I',0x5000002))" "$OUT/libc75cp.so"

PY="python3 -I $H/../tools/elfsyms.py"
echo "libc75cp.so exports: $($PY exports "$OUT/libc75cp.so" | tr '\n' ' ')"
if ${CROSS:-arm-none-eabi}-readelf -d "$OUT/libc75cp.so" | grep -q TEXTREL; then echo "ERROR: TEXTREL"; exit 1; fi
if [ -n "$ULIBC" ]; then $PY check "$OUT/libc75cp.so" "$ULIBC"; fi
shasum -a 256 "$OUT/libc75cp.so"
