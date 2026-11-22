/* SPDX-License-Identifier: GPL-3.0-or-later
 * Compile-time stub: signatures only, matching the MHI2 HMI (checked by tests/stubs_check.sh).
 * Never packaged; the unit's own classes are used at run time. */
package de.audi.tghu.navi.app.command;
public final class DSIResponseContainer {
    private DSIResponseContainer() {}
    public static synchronized DSIResponseContainer getInstance() { return null; }
    public synchronized boolean isRgActive() { return false; }
    public synchronized short[] getRGIString() { return null; }
    public synchronized void setDistanceToNextManeuver(org.dsi.ifc.navigation.DistanceToNextManeuver d) {}
    public synchronized org.dsi.ifc.navigation.DistanceToNextManeuver getDistanceToNextManeuver() { return null; }
}
