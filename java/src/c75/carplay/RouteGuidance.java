/* SPDX-License-Identifier: GPL-3.0-or-later */
package c75.carplay;

import java.util.Hashtable;

/**
 * CarPlay route-guidance state built from the iPhone's iAP2 messages.
 * RouteGuidanceUpdate (0x5201) carries the route state, the distance to the next maneuver
 * and the list of current maneuver indexes; RouteGuidanceManeuverUpdate (0x5202) carries
 * one maneuver by index. Updates may carry only the fields that changed.
 */
public final class RouteGuidance {
    /* RouteGuidanceUpdate parameters */
    static final int U_STATE = 1, U_MANEUVER_STATE = 2, U_ROAD = 3, U_DEST = 4, U_ETA = 5, U_TIME_REMAIN = 6, U_DIST_REMAIN = 7,
            U_DIST_NEXT = 10, U_DIST_NEXT_STR = 11, U_DIST_NEXT_UNITS = 12, U_CURRENT_LIST = 13,
            U_MANEUVER_COUNT = 14, U_SOURCE = 19;
    /* RouteGuidanceManeuverUpdate parameters */
    static final int M_INDEX = 1, M_DESC = 2, M_TYPE = 3, M_AFTER_ROAD = 4, M_DIST_BETWEEN = 5,
            M_DRIVING_SIDE = 8, M_JUNCTION_TYPE = 9, M_JUNCTION_ANGLE = 10, M_EXIT_ANGLE = 11;

    /* RouteGuidanceState values */
    public static final int NO_ROUTE = 0, ROUTE_SET = 1, ARRIVED = 2, LOADING = 3, LOCATING = 4,
            REROUTING = 5, PROCEED_TO_ROUTE = 6;

    public static final int UNKNOWN = Integer.MIN_VALUE;

    public static final class Maneuver {
        public int index;
        public int type = -1;
        public String description, afterRoad;
        public long distBetween = -1;
        public int drivingSide;          /* 0 right-hand traffic, 1 left-hand */
        public int junctionType;         /* 0 intersection, 1 roundabout */
        public int[] junctionAngles = new int[0];
        public int exitAngle = UNKNOWN;
    }

    public int state = -1;
    public int maneuverState = -1;
    /** ManeuverState values: the phone's own stages towards the next maneuver */
    public static final int MS_CONTINUE = 0, MS_INITIAL = 1, MS_PREPARE = 2, MS_EXECUTE = 3;
    /** Distance (m) to the first current maneuver when the phone entered EXECUTE for it ("this
     *  is the one, now"); -1 unknown. Car drive 2026-11-22 (Google Maps, highway): INITIAL at
     *  ~3.1 mi, PREPARE at ~1.2 mi, EXECUTE at 0.5 mi. */
    public long executeDist = -1;
    private int executeFor = -1;
    public String road, destination, source;
    public long distNext = -1, distRemaining = -1;
    public long eta = -1, timeRemaining = -1;     /* seconds since 1970, seconds */
    public String distNextStr;
    public int distNextUnits = -1;
    public int[] current = new int[0];
    public int maneuverCount = -1;
    public final Hashtable maneuvers = new Hashtable();   /* Integer index -> Maneuver */
    public int updates;

    public void reset() {
        state = -1; maneuverState = -1; road = destination = source = distNextStr = null;
        distNext = distRemaining = eta = timeRemaining = -1; distNextUnits = -1; current = new int[0]; maneuverCount = -1;
        maneuvers.clear();
        executeDist = -1; executeFor = -1;
    }

    public void applyUpdate(Params p) {
        updates++;
        if (p.has(U_STATE)) state = (int) p.num(U_STATE, -1);
        if (p.has(U_MANEUVER_STATE)) maneuverState = (int) p.num(U_MANEUVER_STATE, -1);
        if (p.has(U_ROAD)) road = p.str(U_ROAD);
        if (p.has(U_DEST)) destination = p.str(U_DEST);
        if (p.has(U_SOURCE)) source = p.str(U_SOURCE);
        if (p.has(U_ETA)) eta = p.num(U_ETA, -1);
        if (p.has(U_TIME_REMAIN)) timeRemaining = p.num(U_TIME_REMAIN, -1);
        if (p.has(U_DIST_REMAIN)) distRemaining = p.num(U_DIST_REMAIN, -1);
        if (p.has(U_DIST_NEXT)) distNext = p.num(U_DIST_NEXT, -1);
        if (p.has(U_DIST_NEXT_STR)) distNextStr = p.str(U_DIST_NEXT_STR);
        if (p.has(U_DIST_NEXT_UNITS)) distNextUnits = (int) p.num(U_DIST_NEXT_UNITS, -1);
        if (p.has(U_CURRENT_LIST)) current = p.u16Array(U_CURRENT_LIST);
        if (p.has(U_MANEUVER_COUNT)) {
            maneuverCount = (int) p.num(U_MANEUVER_COUNT, -1);
            if (maneuverCount == 0) maneuvers.clear();
        }
        if (state == NO_ROUTE) maneuvers.clear();
        int first = current.length > 0 ? current[0] : -1;
        if (first != executeFor) { executeFor = first; executeDist = -1; }   /* new maneuver */
        if (executeDist < 0 && maneuverState == MS_EXECUTE && distNext > 0) executeDist = distNext;
    }

    public void applyManeuver(Params p) {
        if (!p.has(M_INDEX)) return;
        Integer key = new Integer((int) p.num(M_INDEX, 0));
        Maneuver m = (Maneuver) maneuvers.get(key);
        if (m == null) { m = new Maneuver(); m.index = key.intValue(); maneuvers.put(key, m); }
        if (p.has(M_TYPE)) m.type = (int) p.num(M_TYPE, -1);
        if (p.has(M_DESC)) m.description = p.str(M_DESC);
        if (p.has(M_AFTER_ROAD)) m.afterRoad = p.str(M_AFTER_ROAD);
        if (p.has(M_DIST_BETWEEN)) m.distBetween = p.num(M_DIST_BETWEEN, -1);
        if (p.has(M_DRIVING_SIDE)) m.drivingSide = (int) p.num(M_DRIVING_SIDE, 0);
        if (p.has(M_JUNCTION_TYPE)) m.junctionType = (int) p.num(M_JUNCTION_TYPE, 0);
        if (p.has(M_JUNCTION_ANGLE)) m.junctionAngles = p.s16All(M_JUNCTION_ANGLE);
        if (p.has(M_EXIT_ANGLE)) m.exitAngle = p.s16(M_EXIT_ANGLE, UNKNOWN);
    }

    /** True while the phone has a route: any state except none/arrived/unknown. A car test
     *  (K3341, iOS, 2026-11-22) showed state 3 right after a route started, so do not wait
     *  for exactly ROUTE_SET; next() still needs a real maneuver before anything is drawn. */
    public boolean guiding() { return state > NO_ROUTE && state != ARRIVED; }

    /** The next maneuver to show: the first current one that is a real maneuver. While the
     *  phone's current maneuver is only the start of the route ("Resume on ...", car test
     *  2026-11-22), the one after it. */
    public Maneuver next() {
        int last = -1;
        for (int i = 0; i < current.length; i++) {
            Maneuver m = (Maneuver) maneuvers.get(new Integer(current[i]));
            if (m != null && m.type >= 0 && m.type != Maneuvers.START_ROUTE) return m;
            if (current[i] > last) last = current[i];
        }
        if (last < 0) return null;
        Maneuver after = (Maneuver) maneuvers.get(new Integer(last + 1));
        return (after != null && after.type >= 0 && after.type != Maneuvers.START_ROUTE) ? after : null;
    }

    /** Metres to m. distNext is the distance to the FIRST current maneuver; for a later one
     *  (Apple Maps: the turn after the route start; Google Maps lists start and turn both as
     *  current, car test 2026-11-22) add the distance between maneuvers up to m. */
    public long distanceTo(Maneuver m) {
        if (m == null || distNext < 0 || current.length == 0) return distNext;
        int first = current[0];
        if (m.index <= first) return distNext;
        long d = distNext;
        for (int i = first + 1; i <= m.index; i++) {
            Maneuver x = (Maneuver) maneuvers.get(new Integer(i));
            if (x == null || x.distBetween < 0) return distNext;   /* unknown gap: do not guess */
            d += x.distBetween;
        }
        return d;
    }

    public String toString() {
        StringBuffer b = new StringBuffer();
        b.append("state=").append(state).append(" mstate=").append(maneuverState)
         .append(" dist=").append(distNext).append(" (").append(distNextStr).append(" u").append(distNextUnits)
         .append(") cur=");
        for (int i = 0; i < current.length; i++) b.append(i == 0 ? "" : ",").append(current[i]);
        b.append(" n=").append(maneuvers.size()).append(" road=").append(road)
         .append(" remain=").append(distRemaining).append("m/").append(timeRemaining).append("s eta=").append(eta);
        return b.toString();
    }
}
