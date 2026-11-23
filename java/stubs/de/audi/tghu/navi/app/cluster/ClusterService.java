/* SPDX-License-Identifier: GPL-3.0-or-later
 * Compile-time stub: signatures only, matching the MHI2 HMI (checked by tests/stubs_check.sh).
 * Never packaged; the unit's own classes are used at run time. */
package de.audi.tghu.navi.app.cluster;
public final class ClusterService {
    public ClusterViewMode getClusterViewMode() { return null; }
    public ClusterInputListener getClusterInputListener() { return null; }
    public void updateTurnToStreet(String street, boolean b) {}
    public void updateCurrentStreet(String street) {}
    public void refreshDistanceToNextManeuver() {}
    public void updateRGIString(short[] rgi) {}
    public void updateRgActive(boolean active) {}
    public void updateCombiServiceHUDInfo(boolean b) {}
    public void mostAvailable(boolean available) {}
}
