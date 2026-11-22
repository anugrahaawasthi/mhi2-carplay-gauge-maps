#!/bin/sh
# SPDX-License-Identifier: GPL-3.0-or-later
# Every class and member in java/stubs must exist in the unit's HMI with the same kind
# (class/interface), the same static-ness and the same descriptor.
#   sh tests/stubs_check.sh out/java/stubs lsd.jar
set -eu
STUBS=$1; JAR=$2
JP="${JAVA8_HOME:?}/bin/javap"
fail=0
norm() { sed -e 's/ synchronized / /; s/ final / /; s/ abstract / /' -e 's/ throws .*;/;/' -e 's/^  *//'; }
for f in $(cd "$STUBS" && find . -name '*.class' | sed 's|^\./||; s|\.class$||'); do
  cls=$(echo "$f" | tr / .)
  stub=$("$JP" -cp "$STUBS" "$cls")
  real=$("$JP" -cp "$JAR" "$cls" 2>/dev/null) || { echo "FAIL $cls missing"; fail=1; continue; }
  sk=$(echo "$stub" | grep -E '(class|interface) ' | head -1 | grep -o -E '(class|interface) ')
  rk=$(echo "$real" | grep -E '(class|interface) ' | head -1 | grep -o -E '(class|interface) ')
  [ "$sk" = "$rk" ] || { echo "FAIL $cls is a ${rk}in the HMI, ${sk}in the stub"; fail=1; }
  echo "$real" | norm > /tmp/c75-real.$$
  echo "$stub" | grep -E '^  .*;$' | norm | while IFS= read -r m; do
    grep -qxF "$m" /tmp/c75-real.$$ || { echo "FAIL $cls: $m"; echo x >> /tmp/c75-bad.$$; }
  done
  rm -f /tmp/c75-real.$$
done
[ -f /tmp/c75-bad.$$ ] && { rm -f /tmp/c75-bad.$$; fail=1; }
[ $fail = 0 ] && echo "stubs: PASS" || { echo "stubs: FAILED"; exit 1; }
