#!/bin/sh
# SPDX-License-Identifier: GPL-3.0-or-later
# Build libc75map.so (the CarPlay cluster-map hook, preloaded into dio_manager) for QNX 6.5
# armle-v7 with arm-none-eabi-gcc and the QNX 6.5 headers.
#
#   sh native/clustermap/build.sh [OUTDIR] [unit libc.so.3 unit libsocket.so.3]
#
# Headers: $QNX_INC, or a sparse checkout of luka-dev/qnx65-armv7-toolchain (headers only,
# pinned below) made into .cache/ on first use. The link uses stub libraries that export just
# what the objects import, so it proves nothing about the unit; pass a unit's own
# /proc/boot/libc.so.3 and /lib/libsocket.so.3 to prove every import exists on that firmware.
set -eu
H=$(cd "$(dirname "$0")" && pwd)
OUT=${1:-$H/../../out}
ULIBC=${2:-}
ULIBSOCKET=${3:-}
B=$OUT/clustermap-build
mkdir -p "$B" "$OUT"
X=${CROSS:-arm-none-eabi}
CC=$X-gcc
command -v "$CC" >/dev/null || { echo "need $CC (brew install arm-none-eabi-gcc arm-none-eabi-binutils)"; exit 1; }

# C75_SDP_REPO: another copy of that repo (e.g. a local mirror clone) if GitHub's is unavailable
SDP_REPO=${C75_SDP_REPO:-https://github.com/luka-dev/qnx65-armv7-toolchain}
SDP_REV=baa4522
if [ -z "${QNX_INC:-}" ]; then
  CACHE=${C75_CACHE:-$H/../../.cache}
  QNX_INC=$CACHE/qnx65-sdp/sdp/target/qnx6/usr/include
  if [ ! -f "$QNX_INC/dlfcn.h" ]; then
    echo "fetching the QNX 6.5 headers ($SDP_REPO @ $SDP_REV, headers only)"
    mkdir -p "$CACHE"
    rm -rf -- "${CACHE:?}/qnx65-sdp"
    git clone -q --filter=blob:none --no-checkout "$SDP_REPO" "$CACHE/qnx65-sdp"
    git -C "$CACHE/qnx65-sdp" sparse-checkout set sdp/target/qnx6/usr/include
    git -C "$CACHE/qnx65-sdp" checkout -q "$SDP_REV"
  fi
fi
[ -f "$QNX_INC/dlfcn.h" ] || { echo "no QNX headers at $QNX_INC"; exit 1; }
GI=$($CC -print-file-name=include)

# QNX 6.5 ABI: 32-bit enums, no unaligned accesses, soft-float calling convention
CF="-march=armv7-a -marm -mfloat-abi=soft -mno-unaligned-access -fno-short-enums -fPIC -O2 -std=gnu99
 -nostdinc -isystem $QNX_INC -isystem $GI
 -D__QNX__ -D__QNXNTO__ -D__ARM__ -D__ARMEL__ -D__LITTLEENDIAN__ -D__unix__ -D__unix -D__ELF__
 -Wall -Wno-unused-parameter"
T=$H/thirdparty/mhi2_altscreen_carplay
# ours: warnings are errors
$CC $CF -Wextra -Werror -c "$H/c75gate.c" -o "$B/c75gate.o"
$CC $CF -Wextra -Werror -c "$H/../sha256.c" -o "$B/sha256.o"
# vendored (harman-f, mib-cluster-map) with our c75cp patches
$CC $CF -I"$T/include" -c "$T/libaltscreen111_gen2.c" -o "$B/gen2.o"
for s in profile control video resync; do
  $CC $CF -I"$T/include" -c "$T/src/alt111_$s.c" -o "$B/alt111_$s.o"
done
$CC $CF -c "$H/launcher.c" -o "$B/launcher.o"
# dmdt flush shim (c75map.sh check reads "dmdt gd" through a pipe)
$CC $CF -Wextra -Werror -c "$H/dmdt_flush.c" -o "$B/dmdt_flush.o"
OBJS="$B/gen2.o $B/alt111_profile.o $B/alt111_control.o $B/alt111_video.o $B/alt111_resync.o $B/launcher.o $B/c75gate.o $B/sha256.o"
LIBGCC=$($CC -march=armv7-a -mfloat-abi=soft -print-libgcc-file-name)

# stub libc.so.3 / libsocket.so.3: exactly the functions the objects import
# (libgcc's helpers are linked in statically and left out)
$X-ld -r -o "$B/all.o" $OBJS "$LIBGCC" 2>/dev/null || $X-ld -r -o "$B/all.o" $OBJS
SOCK=" accept bind connect getpeername getsockname getsockopt listen recv recvfrom recvmsg send sendmsg sendto setsockopt shutdown socket socketpair inet_ntoa inet_addr inet_aton inet_pton inet_ntop getaddrinfo freeaddrinfo gethostbyname "
$X-nm -u "$B/all.o" "$B/dmdt_flush.o" | awk 'NF==2 {print $2}' | grep -v '^_GLOBAL_OFFSET_TABLE_$' | sort -u > "$B/imports.txt"
: > "$B/libc.S"; : > "$B/libsocket.S"
while read -r n; do
  case "$SOCK" in *" $n "*) f=$B/libsocket.S ;; *) f=$B/libc.S ;; esac
  case "$n" in errno|environ|_Errno) printf '.data\n.global %s\n.type %s,%%object\n%s: .word 0\n' "$n" "$n" "$n" >> "$f" ;;
               *) printf '.text\n.global %s\n.type %s,%%function\n%s: bx lr\n' "$n" "$n" "$n" >> "$f" ;; esac
done < "$B/imports.txt"
for l in libc libsocket; do
  { echo '.syntax unified'; cat "$B/$l.S"; } > "$B/$l.full.S"
  $X-as -march=armv7-a -o "$B/$l.o" "$B/$l.full.S"
  $X-ld -shared -soname $l.so.3 -o "$B/$l.so.3" "$B/$l.o"
done

$X-ld -shared -soname libc75map.so --no-undefined --hash-style=sysv \
  --version-script "$H/exports.map" -o "$OUT/libc75map.so" \
  $OBJS "$LIBGCC" "$B/libc.so.3" "$B/libsocket.so.3"
# QNX's own libraries carry e_flags 0x5000002 (EABI5); the linker writes the soft-float bit.
python3 -I -c "import struct,sys;f=open(sys.argv[1],'r+b');f.seek(0x24);f.write(struct.pack('<I',0x5000002))" "$OUT/libc75map.so"

$X-ld -shared -soname libdmdtflush.so --no-undefined --hash-style=sysv -o "$OUT/libdmdtflush.so" \
  "$B/dmdt_flush.o" "$B/libc.so.3"
python3 -I -c "import struct,sys;f=open(sys.argv[1],'r+b');f.seek(0x24);f.write(struct.pack('<I',0x5000002))" "$OUT/libdmdtflush.so"

PY="python3 -I $H/../../tools/elfsyms.py"
EXP=$($PY exports "$OUT/libc75map.so" | tr '\n' ' ')
echo "libc75map.so exports: $EXP"
WANT="AES_CBCFrame_Init AirPlayCopyServerInfo AirPlayReceiverSessionControl AirPlayReceiverSessionPlatformControl AirPlayReceiverSessionSetNightMode AirPlayReceiverSessionSetup AirPlayReceiverSessionStart AirPlayReceiverSessionTearDown "
[ "$EXP" = "$WANT" ] || { echo "ERROR: unexpected exports"; exit 1; }
if $X-readelf -d "$OUT/libc75map.so" | grep -q TEXTREL; then echo "ERROR: TEXTREL"; exit 1; fi
if [ -n "$ULIBC" ]; then $PY check "$OUT/libc75map.so" "$ULIBC" ${ULIBSOCKET:+"$ULIBSOCKET"}; fi
shasum -a 256 "$OUT/libc75map.so"
