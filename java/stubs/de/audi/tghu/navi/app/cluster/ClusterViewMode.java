/* SPDX-License-Identifier: GPL-3.0-or-later
 * Compile-time stub: signatures only, matching the MHI2 HMI (checked by tests/stubs_check.sh).
 * Never packaged; the unit's own classes are used at run time. */
package de.audi.tghu.navi.app.cluster;
public class ClusterViewMode {
    private ClusterViewMode() {}
    public int getCurrentViewMode() { return 0; }
    public boolean isMostValid() { return false; }
    public boolean isRgiValid() { return false; }
    public boolean isRgActive() { return false; }
    public boolean isFallbackVisible() { return false; }
}
