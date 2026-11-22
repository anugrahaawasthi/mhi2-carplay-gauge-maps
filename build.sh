#!/bin/sh
# SPDX-License-Identifier: GPL-3.0-or-later
# Build and test mhi2-c75-carplay. Needs: arm-none-eabi-gcc + binutils, a JDK 8, python3, cc.
#   ./build.sh                       build + all tests -> out/c75cp/ (copy that folder to the SD card)
#   ./build.sh --unit DIR            also check against files from a unit (c75cp.sh collect):
#                                    ipod-drvr-iap2.so, libc.so.3, lsd.jxe or lsd.jar
# No Audi/Harman file is needed to build, and none ends up in the output.
set -eu
H=$(cd "$(dirname "$0")" && pwd)
cd "$H"
UNIT=""
[ "${1:-}" = "--unit" ] && UNIT=$(cd "$2" && pwd)
OUT=$H/out
PKG=$OUT/c75cp
VERSION=$(sed -n 's/.*VERSION = "\(.*\)".*/\1/p' java/src/c75/carplay/Activator.java)
rm -rf "$OUT"; mkdir -p "$PKG"

if [ -z "${JAVA8_HOME:-}" ]; then
  JAVA8_HOME=$(/usr/libexec/java_home -v 1.8 2>/dev/null || true)
fi
[ -x "${JAVA8_HOME:-}/bin/javac" ] || { echo "need a JDK 8: set JAVA8_HOME (the MMI's Java runs Java 1.4 class files; newer JDKs cannot build them)"; exit 1; }

echo "== native: host tests"
cc -Wall -Wextra -Wno-unused-parameter -DC75_HOST -Inative native/sha256.c native/iap2.c native/elfcheck.c \
   tests/native_test.c -o "$OUT/native_test"
if [ -n "$UNIT" ] && [ -f "$UNIT/ipod-drvr-iap2.so" ]; then "$OUT/native_test" "$UNIT/ipod-drvr-iap2.so"; else "$OUT/native_test"; fi

echo "== native: libc75cp.so (QNX 6.5 armle-v7)"
ULIBC=""; [ -n "$UNIT" ] && [ -f "$UNIT/libc.so.3" ] && ULIBC=$UNIT/libc.so.3
sh native/build.sh "$OUT" $ULIBC
cp "$OUT/libc75cp.so" "$PKG/"

echo "== java: c75cp.jar (Java 1.4 class files, compiled against stubs)"
mkdir -p "$OUT/java/stubs" "$OUT/java/cls" "$OUT/java/test"
JC="$JAVA8_HOME/bin/javac -nowarn -encoding UTF-8"
$JC -source 1.4 -target 1.4 -d "$OUT/java/stubs" $(find java/stubs -name '*.java') 2>&1 | grep -v -E '^warning|^[0-9]+ warning|bootstrap' || true
$JC -source 1.4 -target 1.4 -cp "$OUT/java/stubs" -d "$OUT/java/cls" $(find java/src -name '*.java') 2>&1 | grep -v -E '^warning|^[0-9]+ warning|bootstrap' || true
[ -f "$OUT/java/cls/c75/carplay/Activator.class" ] || { echo "java build failed"; exit 1; }
if find "$OUT/java/cls" -name '*.class' | grep -v '/c75/' | grep -q .; then echo "ERROR: stub classes in the jar"; exit 1; fi
(cd "$OUT/java/cls" && "$JAVA8_HOME/bin/jar" cf "$PKG/c75cp.jar" c75)

echo "== java: host tests"
$JC -cp "$OUT/java/cls:$OUT/java/stubs" -d "$OUT/java/test" java/test/c75/carplay/HostTest.java
"$JAVA8_HOME/bin/java" -cp "$OUT/java/cls:$OUT/java/test" c75.carplay.HostTest

if [ -n "$UNIT" ]; then
  LSDJAR=""
  [ -f "$UNIT/lsd.jar" ] && LSDJAR=$UNIT/lsd.jar
  if [ -z "$LSDJAR" ] && [ -f "$UNIT/lsd.jxe" ] && [ -n "${JXE2JAR:-}" ]; then
    python3 "$JXE2JAR" "$UNIT/lsd.jxe" "$OUT/lsd.jar" >/dev/null && LSDJAR=$OUT/lsd.jar
  fi
  if [ -n "$LSDJAR" ]; then
    echo "== java: stubs against the unit's HMI classes"
    JAVA8_HOME=$JAVA8_HOME sh tests/stubs_check.sh "$OUT/java/stubs" "$LSDJAR"
  else
    echo "(no lsd.jar: skipped the stub check; set JXE2JAR=path/to/jxe2jar.py to convert lsd.jxe)"
  fi
fi

echo "== package"
cp install/c75cp.sh install/mm-ipod-c75.sh install/c75cp.conf install/c75ssh.sh "$PKG/"
sed -i.bak "s/^VERSION=.*/VERSION=$VERSION/" "$PKG/c75cp.sh" && rm -f "$PKG/c75cp.sh.bak"
(cd "$PKG" && shasum -a 1 libc75cp.so mm-ipod-c75.sh c75cp.jar c75cp.sh c75cp.conf > MANIFEST.sha1 \
  && shasum -a 256 libc75cp.so mm-ipod-c75.sh c75cp.jar c75cp.sh c75cp.conf > MANIFEST.sha256)
echo "$VERSION" > "$PKG/VERSION"

echo "== installer: dry runs on a fake unit"
sh tests/install_test.sh "$PKG"

echo
echo "out/c75cp/ (version $VERSION):"
cat "$PKG/MANIFEST.sha256"
echo "BUILD=PASS"
