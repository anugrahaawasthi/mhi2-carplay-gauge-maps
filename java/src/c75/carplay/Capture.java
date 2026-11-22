/* SPDX-License-Identifier: GPL-3.0-or-later */
package c75.carplay;

import de.audi.tghu.navi.app.command.DSIResponseContainer;
import org.dsi.ifc.navigation.DistanceToNextManeuver;

/**
 * Option capture=1: logs every distinct arrow array the FACTORY navigation draws, with its
 * distance, to /mnt/ota/c75cp/rgi-capture.log. Drive (or simulate) a factory route through
 * a few maneuver types to see exactly what this cluster expects; rgi-table.txt can then
 * override any CarPlay maneuver type with a captured array.
 */
final class Capture {
    private String last = "";

    void poll(boolean ours) {
        try {
            DSIResponseContainer c = DSIResponseContainer.getInstance();
            if (c == null) return;
            DistanceToNextManeuver d = c.getDistanceToNextManeuver();
            String now = "rg=" + c.isRgActive() + " ours=" + ours + " dist=" + (d == null ? -1 : d.distance)
                + " bar=" + (d == null ? -1 : d.bargraph) + "/" + (d != null && d.showBargraph)
                + " rgi=[" + Maneuvers.join(c.getRGIString()) + "]";
            if (!now.equals(last)) {
                last = now;
                Log.persist("rgi-capture.log", System.currentTimeMillis() + " " + now);
            }
        } catch (Throwable t) {
            Log.d("capture: " + t);
        }
    }
}
