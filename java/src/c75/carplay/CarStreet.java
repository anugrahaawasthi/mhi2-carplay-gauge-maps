/* SPDX-License-Identifier: GPL-3.0-or-later */
package c75.carplay;

import de.audi.tghu.navi.app.Navigation;
import de.audi.tghu.navi.app.guidance.Vehicle;

/** The road name the car's own navigation shows for the car's position (its own class, so the
 *  host tests can load ClusterBridge without the HMI). */
final class CarStreet {
    private CarStreet() {}

    /** Null when the HMI has none (or on any problem). */
    static String get() {
        try {
            Navigation nav = Navigation.getInstance();
            Vehicle v = nav == null ? null : nav.getVehicle();
            return v == null ? null : v.getStreet();
        } catch (Throwable t) {
            Log.e("car street", t);
            return null;
        }
    }
}
