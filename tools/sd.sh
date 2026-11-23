#!/bin/sh
# SPDX-License-Identifier: GPL-3.0-or-later
# Copy the built payload (out/c75cp) to an SD card and verify it. Other folders on the
# card (M.I.B., your backups) are left alone.
#   tools/sd.sh /Volumes/SDCARD
set -eu
H=$(cd "$(dirname "$0")/.." && pwd)
CARD=${1:?usage: tools/sd.sh /Volumes/SDCARD}
[ -d "$CARD" ] || { echo "no such card: $CARD"; exit 1; }
[ -f "$H/out/c75cp/MANIFEST.sha256" ] || { echo "build first: ./build.sh"; exit 1; }
rm -rf -- "${CARD:?}/c75cp"
mkdir "$CARD/c75cp"
cp "$H"/out/c75cp/* "$CARD/c75cp/"
# macOS litter that the unit does not need
find "$CARD/c75cp" -name '._*' -delete 2>/dev/null || true
(cd "$CARD/c75cp" && shasum -a 256 -c MANIFEST.sha256)
sync
echo "SD=PASS: $CARD/c75cp ready. Eject the card, put it in the car's SD1 slot."
