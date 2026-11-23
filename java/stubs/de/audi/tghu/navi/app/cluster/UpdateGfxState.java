/* SPDX-License-Identifier: GPL-3.0-or-later
 * Compile-time stub: signatures only, matching the MHI2 HMI (checked by tests/stubs_check.sh).
 * Never packaged; the unit's own classes are used at run time. */
package de.audi.tghu.navi.app.cluster;
public class UpdateGfxState implements de.audi.tghu.navi.app.eventbus.IEvent {
    public UpdateGfxState(int state) {}
    public int getGfxState() { return 0; }
}
