/* SPDX-License-Identifier: GPL-3.0-or-later
 * Compile-time stub: signatures only, matching the MHI2 HMI (checked by tests/stubs_check.sh).
 * Never packaged; the unit's own classes are used at run time. */
package de.audi.atip.hmi.modelaccess;
public interface ChoiceModelApp {
    void setValue(int v);
    int getValue();
}
