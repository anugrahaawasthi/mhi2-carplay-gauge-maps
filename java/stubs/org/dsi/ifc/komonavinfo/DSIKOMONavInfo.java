/* SPDX-License-Identifier: GPL-3.0-or-later
 * Compile-time stub: signatures only, matching the MHI2 HMI (checked by tests/stubs_check.sh).
 * Never packaged; the unit's own classes are used at run time. */
package org.dsi.ifc.komonavinfo;
public interface DSIKOMONavInfo {
    void setDistanceToNextManeuver(long distance, int unit, boolean valid);
    void setTurnToStreet(String a, String b);
}
