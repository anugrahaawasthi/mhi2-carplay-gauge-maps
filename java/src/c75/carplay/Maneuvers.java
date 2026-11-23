/* SPDX-License-Identifier: GPL-3.0-or-later */
package c75.carplay;

/**
 * CarPlay maneuver -> the cluster's arrow ("RGI") array.
 *
 * The array is the navigation ManeuverDescriptor as shorts: [main element, direction,
 * z-level, side-street directions...]. Main element codes are the MHI2 HMI's own
 * (de.audi.atip.interapp.combi.bap.data.CombiBAPConstantsNavi.MAIN_ELEMENT_*). Directions
 * are 0..255 for a full turn from straight ahead (192 = right, 128 = back,
 * 64 = left); side streets are the same scale as signed bytes. A roundabout uses -128 in
 * the z-level slot (its entry marker); turns use -1 (no z-level). The layout was decoded
 * from a factory-navigation capture by ekuka86 (audi-mhi2-carplay-hud, GPL-3.0).
 * Direction runs COUNTER-clockwise: car-tested on a K3341 cluster and HUD, 64 draws a left
 * turn and 192 a right turn.
 *
 * CarPlay maneuver types are the iAP2 RouteGuidanceManeuverUpdate ManeuverType values.
 */
public final class Maneuvers {
    /* CombiBAPConstantsNavi.MAIN_ELEMENT_* */
    public static final int NO_SYMBOL = 0, NO_INFO = 1, ARRIVED = 3, FOLLOW_STREET = 11, CHANGE_LANE = 12,
            TURN = 13, EXIT_RIGHT = 15, EXIT_LEFT = 16, FORK_2 = 19, ROUNDABOUT_TRS_RIGHT = 21,
            ROUNDABOUT_TRS_LEFT = 22, UTURN = 25, EXIT_ROUNDABOUT_TRS_RIGHT = 26, EXIT_ROUNDABOUT_TRS_LEFT = 27;

    /* iAP2 ManeuverType */
    public static final int NO_TURN = 0, LEFT = 1, RIGHT = 2, STRAIGHT = 3, U_TURN = 4, FOLLOW_ROAD = 5,
            ENTER_ROUNDABOUT = 6, EXIT_ROUNDABOUT = 7, OFF_RAMP = 8, ON_RAMP = 9, ARRIVE_END_OF_NAV = 10,
            START_ROUTE = 11, ARRIVE_AT_DEST = 12, KEEP_LEFT = 13, KEEP_RIGHT = 14, ENTER_FERRY = 15,
            EXIT_FERRY = 16, CHANGE_FERRY = 17, START_ROUTE_UTURN = 18, UTURN_AT_ROUNDABOUT = 19,
            LEFT_AT_END = 20, RIGHT_AT_END = 21, HIGHWAY_OFF_LEFT = 22, HIGHWAY_OFF_RIGHT = 23,
            ARRIVE_LEFT = 24, ARRIVE_RIGHT = 25, UTURN_WHEN_POSSIBLE = 26, ARRIVE_END_OF_DIRECTIONS = 27,
            ROUNDABOUT_EXIT_1 = 28, ROUNDABOUT_EXIT_19 = 46, SHARP_LEFT = 47, SHARP_RIGHT = 48,
            SLIGHT_LEFT = 49, SLIGHT_RIGHT = 50, CHANGE_HIGHWAY = 51, CHANGE_HIGHWAY_LEFT = 52,
            CHANGE_HIGHWAY_RIGHT = 53;

    public static final short NO_Z = -1, ROUNDABOUT_ENTRY = -128;

    /** +1: iAP2 angles grow clockwise (to the right). -1: they grow to the left. */
    public int angleSign = 1;

    /** Degrees (0 ahead, +90 right, -90 left with angleSign=1) to the cluster's 0..255,
     *  which counts counter-clockwise (right = 192). */
    int dir(int degrees) {
        int a = -degrees * angleSign;
        int d = (int) Math.floor(a * 256.0 / 360.0 + 0.5);
        return ((d % 256) + 256) % 256;
    }

    static int defaultDegrees(int type) {
        switch (type) {
            case LEFT: case LEFT_AT_END: return -90;
            case RIGHT: case RIGHT_AT_END: return 90;
            case SHARP_LEFT: return -135;
            case SHARP_RIGHT: return 135;
            case SLIGHT_LEFT: case KEEP_LEFT: case HIGHWAY_OFF_LEFT: case CHANGE_HIGHWAY_LEFT: return -45;
            case SLIGHT_RIGHT: case KEEP_RIGHT: case HIGHWAY_OFF_RIGHT: case CHANGE_HIGHWAY_RIGHT: return 45;
            case U_TURN: case START_ROUTE_UTURN: case UTURN_WHEN_POSSIBLE: case UTURN_AT_ROUNDABOUT: return 180;
            default: return 0;
        }
    }

    public static boolean isRoundabout(int type) {
        return type == ENTER_ROUNDABOUT || type == UTURN_AT_ROUNDABOUT
            || (type >= ROUNDABOUT_EXIT_1 && type <= ROUNDABOUT_EXIT_19);
    }

    public static boolean isArrival(int type) {
        return type == ARRIVE_END_OF_NAV || type == ARRIVE_AT_DEST || type == ARRIVE_LEFT
            || type == ARRIVE_RIGHT || type == ARRIVE_END_OF_DIRECTIONS;
    }

    /** Main element for a maneuver; NO_INFO when there is nothing sensible to draw. */
    static int main(RouteGuidance.Maneuver m) {
        boolean lht = m.drivingSide == 1;
        int t = m.type;
        if (isRoundabout(t)) return lht ? ROUNDABOUT_TRS_LEFT : ROUNDABOUT_TRS_RIGHT;
        if (isArrival(t)) return ARRIVED;
        switch (t) {
            case EXIT_ROUNDABOUT: return lht ? EXIT_ROUNDABOUT_TRS_LEFT : EXIT_ROUNDABOUT_TRS_RIGHT;
            case U_TURN: case START_ROUTE_UTURN: case UTURN_WHEN_POSSIBLE: return UTURN;
            case HIGHWAY_OFF_LEFT: return EXIT_LEFT;
            case HIGHWAY_OFF_RIGHT: return EXIT_RIGHT;
            case OFF_RAMP: {
                int a = m.exitAngle != RouteGuidance.UNKNOWN ? m.exitAngle : (lht ? -1 : 1);
                return a < 0 ? EXIT_LEFT : EXIT_RIGHT;
            }
            /* car test 2026-11-22 (K3341 cluster + HUD): FORK_2 draws only with direction 64/192
             * (a side, not an angle); CHANGE_LANE (12) and FORK_3 (20) draw nothing at all */
            case KEEP_LEFT: case KEEP_RIGHT: return FORK_2;
            /* factory capture 2026-11-22: lane changes are [12 64] / [12 192] (two values only) */
            case CHANGE_HIGHWAY_LEFT: case CHANGE_HIGHWAY_RIGHT: return CHANGE_LANE;
            case CHANGE_HIGHWAY: return m.exitAngle != RouteGuidance.UNKNOWN && m.exitAngle != 0 ? CHANGE_LANE : FOLLOW_STREET;
            case NO_TURN: case FOLLOW_ROAD: case ENTER_FERRY: case EXIT_FERRY: case CHANGE_FERRY: return FOLLOW_STREET;
            case LEFT: case RIGHT: case STRAIGHT: case ON_RAMP: case LEFT_AT_END: case RIGHT_AT_END:
            case SHARP_LEFT: case SHARP_RIGHT: case SLIGHT_LEFT: case SLIGHT_RIGHT:
                return TURN;
            default:
                return NO_INFO;
        }
    }

    /** Which side a keep / lane-change / exit maneuver goes to. */
    boolean sideIsLeft(RouteGuidance.Maneuver m) {
        switch (m.type) {
            case KEEP_LEFT: case CHANGE_HIGHWAY_LEFT: case HIGHWAY_OFF_LEFT: return true;
            case KEEP_RIGHT: case CHANGE_HIGHWAY_RIGHT: case HIGHWAY_OFF_RIGHT: return false;
            default:
                if (m.exitAngle != RouteGuidance.UNKNOWN && m.exitAngle != 0) return m.exitAngle * angleSign < 0;
                return m.drivingSide == 1;     /* exits leave on the driving side */
        }
    }

    /** Factory bargraph start distances (capture on this car, 2026-11-22): the bar is linear,
     *  full (254) at about 1730 m for highway maneuvers (exits, forks, lane changes), about
     *  1300 m on faster roads and about 427 m in town. */
    public static final long BAR_HIGHWAY_M = 1730, BAR_FAST_M = 1300, BAR_TOWN_M = 427;

    public static boolean isHighwayManeuver(int type) {
        return type == OFF_RAMP || type == ON_RAMP || type == KEEP_LEFT || type == KEEP_RIGHT
            || type == HIGHWAY_OFF_LEFT || type == HIGHWAY_OFF_RIGHT
            || type == CHANGE_HIGHWAY || type == CHANGE_HIGHWAY_LEFT || type == CHANGE_HIGHWAY_RIGHT;
    }

    /** Arrow array for the cluster, or null when CarPlay gave nothing drawable. */
    public short[] encode(RouteGuidance.Maneuver m) {
        if (m == null || m.type < 0) return null;
        int main = main(m);
        if (main == NO_INFO || main == NO_SYMBOL) return null;
        boolean roundabout = main == ROUNDABOUT_TRS_LEFT || main == ROUNDABOUT_TRS_RIGHT;
        int deg = m.exitAngle != RouteGuidance.UNKNOWN ? m.exitAngle : defaultDegrees(m.type);
        if (main == ARRIVED || main == FOLLOW_STREET) deg = 0;
        int direction = dir(deg);
        /* Shapes from the factory navigation's own arrays (capture on this car, 2026-11-22):
         *   follow street [11 255]; lane change [12 side]; fork [19 side]; U-turn [25 side];
         *   exits [15 192 -1] / [16 64 -1]; turns [13 dir -1 side streets...].
         * "side" is 64 = left, 192 = right. Lane change, fork and U-turn carry no z-level slot
         * (our first tries with one drew nothing for lane change). */
        boolean leftSide = sideIsLeft(m);
        if (main == FOLLOW_STREET) return new short[] {FOLLOW_STREET, 255};
        if (main == UTURN) return new short[] {UTURN, (short) (m.drivingSide == 1 ? 192 : 64)};
        if (main == FORK_2 || main == CHANGE_LANE) return new short[] {(short) main, (short) (leftSide ? 64 : 192)};
        if (main == EXIT_RIGHT) return new short[] {EXIT_RIGHT, 192, NO_Z};
        if (main == EXIT_LEFT) return new short[] {EXIT_LEFT, 64, NO_Z};

        /* side streets: every other junction arm except the one we take and the one we come from */
        int[] ja = m.junctionAngles == null ? new int[0] : m.junctionAngles;
        short[] side = new short[ja.length];
        int n = 0;
        if (main == TURN || roundabout) {
            for (int i = 0; i < ja.length; i++) {
                int a = ja[i];
                if (m.exitAngle != RouteGuidance.UNKNOWN && a == m.exitAngle) continue;
                if (a == 180 || a == -180) continue;
                side[n++] = (byte) dir(a);
            }
        }
        short[] r = new short[3 + n];
        r[0] = (short) main;
        r[1] = (short) direction;
        r[2] = roundabout ? ROUNDABOUT_ENTRY : NO_Z;
        for (int i = 0; i < n; i++) r[3 + i] = side[i];
        return r;
    }

    public static String join(short[] a) {
        if (a == null) return "null";
        StringBuffer b = new StringBuffer();
        for (int i = 0; i < a.length; i++) b.append(i == 0 ? "" : " ").append(a[i]);
        return b.toString();
    }
}
