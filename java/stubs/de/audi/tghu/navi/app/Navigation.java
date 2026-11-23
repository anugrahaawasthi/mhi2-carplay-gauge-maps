/* SPDX-License-Identifier: GPL-3.0-or-later
 * Compile-time stub: signatures only, matching the MHI2 HMI (checked by tests/stubs_check.sh).
 * Never packaged; the unit's own classes are used at run time. */
package de.audi.tghu.navi.app;
public final class Navigation {
    private Navigation() {}
    public static Navigation getInstance() { return null; }
    public static de.audi.atip.base.IFrameworkAccess getFramework() { return null; }
    public de.audi.tghu.navi.app.cluster.DSIKOMOManager getDSIKOMOManager() { return null; }
    public de.audi.tghu.navi.app.cluster.ClusterService getClusterService() { return null; }
    public de.audi.tghu.navi.app.cluster.GfxStreamController getGfxStreamController() { return null; }
    public de.audi.tghu.navi.app.guidance.Vehicle getVehicle() { return null; }
}
