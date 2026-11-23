/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Copyright (C) 2026 ekuka86 (audi-mhi2-carplay-hud, BAPBridge.java: the factory
 *   ClusterService path, the model-1141 compass fix, view/frame handling, capture idea).
 * Copyright (C) 2026 mhi2-c75-carplay contributors (this rewrite and its options).
 *
 * Draws CarPlay guidance on the C7.5 cluster and factory HUD the way the factory
 * navigation does. On MHI2 AU57x the cluster and HUD are fed over MOST (KOMO/DDP2)
 * through the navigation app's ClusterService:
 *   arrow     ClusterService.updateRGIString(short[])
 *   distance  DSIResponseContainer.setDistanceToNextManeuver + refreshDistanceToNextManeuver
 *   street    ClusterService.updateTurnToStreet
 *   gate      ClusterService.updateRgActive(true)
 * It never competes with the factory navigation: while that guides, it steps back.
 */
package c75.carplay;

import de.audi.tghu.navi.app.Navigation;
import de.audi.tghu.navi.app.cluster.ClusterService;
import de.audi.tghu.navi.app.cluster.ClusterViewMode;
import de.audi.tghu.navi.app.command.DSIResponseContainer;
import org.dsi.ifc.navigation.DistanceToNextManeuver;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.util.Hashtable;
import java.util.StringTokenizer;

public final class ClusterBridge {
    /** HMI choice model 1141: "the phone is guiding". While it is 1 the cluster shows its compass. */
    static final int TM_RG_MODEL = 1141;
    static final int VIEW_ARROW = 1;
    /** HMI ClusterViewMode values: 0 WAITING, 1 RGI (arrow), 2 MAP, 3 KDK, 4 COMPASS. */
    static final int VIEW_MAP = 2, VIEW_KDK = 3;
    static final String TEST_FILE = "/fs/tmpfs/c75cp-test";
    /** The CarPlay cluster map's hook writes its stream state here (c75map). */
    static final String MAP_STATE = "/tmp/mibr-carplay111.state";

    private final ClusterService cs;
    private final Maneuvers maneuvers;
    private final Hashtable table = new Hashtable();   /* Integer type -> short[] */
    private final boolean street, currentStreet, destDistance, compassFix, arrowView, frameUpdate, yieldToFactory;
    private final String tripTime;            /* auto | eta | rtt | off */
    private final int mapView;                /* view held while the CarPlay map streams; -1 = leave */
    private final boolean mapValid;           /* tell the HMI the cluster has a valid map then */
    private final boolean mapCompassFix;      /* compass fix also while the map streams (HUD needs it) */
    private final boolean mapGfxGate;         /* hold the car's "map unavailable" events back meanwhile */
    private final String mapTick;             /* log | hold | off: what the 200 ms check does */
    /* bisect switches (car test 0.1.13: the cluster shows its arrow over the CarPlay map after a
     * re-send on a route update); each only matters while the map shows, after the first send */
    private final boolean mapAssert, mapHud, mapDistance, mapTrip, mapRgi;
    /* car test 0.1.14: rgActive(true) and hudInfo(true) in the same burst make the cluster show its
     * route-start arrow over the CarPlay map; each alone does not. At guidance start with the map
     * up, the one HUD-info call therefore goes later, on its own. */
    private final String mapHudFirst;          /* delay | now | never */
    /* while the CarPlay map shows: the cluster's street line. "blank" empties it; "off" leaves the
     * car's own road name there; "on" shows the iPhone's turn-into street (as street=1 does) */
    private final String mapStreet;            /* blank | off | on */
    private final boolean mapCurrentStreet;
    private boolean blankedStreet;             /* we emptied the line: the car's road goes back after */
    private final long mapHudDelayMs;
    private long hudDueAt;                     /* deferred HUD info, 0 = none */
    private GfxGate gate;
    private final int bargraphMax;                    /* bargraph off when <= 0 */
    private final long bargraphStartM, bargraphCapM;
    private final boolean bargraphAdaptive;
    private final String bargraphStyle;              /* factory | phone | fixed */
    private String lastCurrentStreet;
    private long lastTripPush;
    private boolean owning;
    private String lastKey = "";
    private long lastAssert;
    private int savedView = -1, savedTm = -1;

    ClusterBridge(ClusterService cs, Conf c) {
        this.cs = cs;
        maneuvers = new Maneuvers();
        maneuvers.angleSign = c.num("angle_sign", 1) < 0 ? -1 : 1;
        street = c.on("street", true);
        currentStreet = c.on("current_street", true);
        destDistance = c.on("dest_distance", true);
        tripTime = c.str("trip_time", "auto");
        bargraphMax = c.on("bargraph", true) ? Math.min(254, c.num("bargraph_max", 254)) : 0;
        bargraphStartM = Math.max(30, c.meters("bargraph_start", 805));       /* 0.5 mi */
        bargraphCapM = c.meters("bargraph_max_start", 3219);    /* 2 mi safety net; 0 = no limit */
        bargraphStyle = c.str("bargraph_style", "factory");
        bargraphAdaptive = !bargraphStyle.equals("fixed");
        compassFix = c.on("compass_fix", true);
        arrowView = c.on("arrow_view", true);
        frameUpdate = c.on("frame_update", false);
        yieldToFactory = c.on("yield_to_factory", true);
        mapView = viewOption(c.str("map_view", "map"));
        mapValid = c.on("map_valid", true);
        mapCompassFix = c.on("map_compass_fix", true);
        mapGfxGate = c.on("map_gfx_gate", true);
        mapTick = c.str("map_tick", "log");
        mapAssert = c.on("map_assert", true);
        mapHud = c.on("map_hud", false);
        mapHudFirst = c.str("map_hud_first", "delay");
        mapStreet = streetOption(c.str("map_street", "blank"));
        mapCurrentStreet = c.on("map_current_street", false);
        mapHudDelayMs = Math.max(1, c.num("map_hud_delay_s", 5)) * 1000L;
        mapDistance = c.on("map_distance", true);
        mapTrip = c.on("map_trip", true);
        mapRgi = c.on("map_rgi", true);
        loadTable(c.str("rgi_table", "/mnt/app/c75cp/rgi-table.txt"));
        Log.i("bridge ready: street=" + street + " compass_fix=" + compassFix + " arrow_view=" + arrowView
            + " frame_update=" + frameUpdate + " angle_sign=" + maneuvers.angleSign + " table=" + table.size()
            + " current_street=" + currentStreet + " dest_distance=" + destDistance + " trip_time=" + tripTime
            + " bargraph=" + bargraphMax + "/" + bargraphStyle + "/" + bargraphStartM + "m"
            + " map_view=" + mapView + " map_valid=" + mapValid + " map_compass_fix=" + mapCompassFix
            + " map_gfx_gate=" + mapGfxGate + " map_tick=" + mapTick + " map_assert=" + mapAssert
            + " map_hud=" + mapHud + " map_hud_first=" + mapHudFirst + "/" + mapHudDelayMs + "ms"
            + " map_distance=" + mapDistance + " map_trip=" + mapTrip + " map_rgi=" + mapRgi
            + " map_street=" + mapStreet + " map_current_street=" + mapCurrentStreet);
    }

    static boolean factoryGuiding() {
        DSIResponseContainer c = DSIResponseContainer.getInstance();
        return c != null && c.isRgActive();
    }

    public synchronized void update(RouteGuidance rg) {
        try {
            if (yieldToFactory && factoryGuiding() && !owning) return;
            if (yieldToFactory && factoryGuiding()) {
                Log.i("factory navigation is guiding: stepping back");
                owning = false;      /* leave every factory state alone */
                return;
            }
            RouteGuidance.Maneuver m = rg.guiding() ? rg.next() : null;
            if (m == null) { release("no route", true); return; }

            short[] rgi = (short[]) table.get(new Integer(m.type));
            if (rgi == null) rgi = maneuvers.encode(m);

            boolean acquired = false;
            if (!owning) {
                owning = true;
                lastKey = "";
                cs.updateRgActive(true);   /* before the first distance: distance shows only when rgActive */
                acquired = true;
                Log.i("guiding on cluster/HUD");
            }
            boolean map = mapLive();
            String key = Maneuvers.join(rgi);
            boolean changed = !key.equals(lastKey);
            long now = System.currentTimeMillis();
            if (changed) {
                if (!map || mapRgi || acquired) { cs.updateRGIString(rgi); trace(map, "arrow " + key); }
                if (frameUpdate) frameChanged();
                lastKey = key;
                Log.i("maneuver idx=" + m.index + " type=" + m.type + " exit=" + m.exitAngle + " jt="
                    + m.junctionType + " side=" + m.drivingSide + " rgi=[" + key + "] " + rg);
            }
            /* with the CarPlay map on the cluster, the map is the view: arrows would hide it */
            if (arrowView && !map) holdArrowView();
            /* car test 0.1.10: with the "phone navigates" flag left set, the HMI shows its compass
             * and sends the HUD nothing, so the compass fix stays on with the map too */
            if (compassFix && (!map || mapCompassFix)) holdCompassFlagOff();
            if (changed || now - lastAssert > 10000) {
                if (!map || mapAssert || acquired) { cs.updateRgActive(true); trace(map, "rgActive(true)"); }
                if (!map || mapHud) {
                    cs.updateCombiServiceHUDInfo(true);
                    trace(map, "hudInfo(true)");
                } else if (acquired) {
                    if (mapHudFirst.equals("now")) { cs.updateCombiServiceHUDInfo(true); trace(map, "hudInfo(true)"); }
                    else if (mapHudFirst.equals("delay")) hudDueAt = now + mapHudDelayMs;
                }
                lastAssert = now;
            }
            if (map) holdMapView(); else letGoOfMap();
            /* distance and street the factory way, after the arrow; the refresh repaints the
             * navigation frame, which is what copies the arrow into the cluster's DDP2 bank */
            String st = m.afterRoad;
            if ((st == null || st.length() == 0)) st = m.description;
            long dist = rg.distanceTo(m);
            DistanceToNextManeuver d = new DistanceToNextManeuver();
            d.showDistance = dist >= 0;
            d.distance = dist < 0 ? 0 : (int) Math.min(dist, Integer.MAX_VALUE);
            String streetMode = streetMode(map, mapStreet, street);
            boolean blank = streetMode.equals("blank");
            boolean hasStreet = streetMode.equals("on") && st != null && st.length() > 0;
            if (blankedStreet && !blank) restoreCarStreet();          /* the map went, the route goes on */
            int bar = bargraph(dist, (m.index == firstCurrent(rg)) ? rg.executeDist : -1, m.type);
            /* showBargraph gates both the "turn into" street and the bargraph value */
            d.showBargraph = hasStreet || bar >= 0;
            d.bargraph = bar;
            if (!map || mapDistance || acquired) {
                if (hasStreet) cs.updateTurnToStreet(st, false);
                else if (blank) blankStreetLine(d);
                DSIResponseContainer.getInstance().setDistanceToNextManeuver(d);
                cs.refreshDistanceToNextManeuver();
                trace(map, "distance " + d.distance + " bar " + bar + (hasStreet ? " street" : blank ? " street line empty" : ""));
            }

            boolean curOn = !blank && (map ? mapCurrentStreet : currentStreet);
            if (curOn) {
                if (rg.road != null && !rg.road.equals(lastCurrentStreet)) {
                    cs.updateCurrentStreet(rg.road);
                    lastCurrentStreet = rg.road;
                }
            } else {
                lastCurrentStreet = null;         /* not ours on the line now: sent again once it is */
            }
            if (changed || now - lastTripPush > 5000) {
                if (!map || mapTrip || acquired) { pushTrip(rg); trace(map, "trip"); }
                lastTripPush = now;
            }
        } catch (Throwable t) {
            Log.e("update", t);
        }
    }

    /** While the CarPlay map shows: every call to the cluster, timestamped, to match against flips. */
    private static void trace(boolean map, String what) {
        if (map) Log.i("-> cluster: " + what);
    }

    /** Gives the cluster/HUD back. routeEnded: the phone is no longer guiding (route ended, no
     *  data), so the "phone navigates" flag (model 1141) must say so; otherwise (factory takes
     *  over, options changed) the value found before is put back. Car test 2026-11-22: always
     *  restoring left the flag at 1 after every route and the cluster stuck on its compass. */
    public synchronized void release(String why) { release(why, false); }

    public synchronized void release(String why, boolean routeEnded) {
        if (!owning) return;
        owning = false;
        hudDueAt = 0;
        try {
            letGoOfMap();                 /* every path, also when factory navigation took over */
            cs.updateRGIString(null);
            if (!factoryGuiding()) {
                clearTrip();
                boolean streetTouched = blankedStreet || lastCurrentStreet != null;
                lastCurrentStreet = null;
                DSIResponseContainer.getInstance().setDistanceToNextManeuver(new DistanceToNextManeuver());
                cs.updateRgActive(false);
                if (streetTouched) restoreCarStreet();    /* not guiding now: sent to the cluster at once */
                restoreView();
                if (routeEnded) clearCompassFlag(); else restoreCompassFlag();
            }
        } catch (Throwable t) {
            Log.e("release", t);
        }
        blankedStreet = false;            /* factory guidance (or the restore above) owns the line */
        Log.i("released cluster/HUD (" + why + ")");
    }

    public boolean owning() { return owning; }

    /*
     * The cluster's street line shows the turn-into street when there is one, else the current
     * street. Only two HMI calls send them: updateCurrentStreet (sends at once only while nothing
     * guides) and refreshDistanceToNextManeuver. While we guide, the car's navigation therefore
     * only stores its road name (Vehicle.refreshCurrentStreet), and it reaches the cluster with
     * our next distance refresh. Emptying both stored streets just before each refresh keeps the
     * line empty without polling and without a moment in which the car's name shows.
     * The bargraph branch sends only the turn-into street, so the first time (when the cluster
     * may still hold the car's name) one refresh without the bargraph goes first.
     */
    private void blankStreetLine(DistanceToNextManeuver d) {
        cs.updateTurnToStreet("", false);
        cs.updateCurrentStreet("");
        if (!blankedStreet && d.showBargraph) {
            DistanceToNextManeuver p = new DistanceToNextManeuver();
            p.showDistance = d.showDistance;
            p.distance = d.distance;
            p.showBargraph = false;
            p.bargraph = -1;
            DSIResponseContainer.getInstance().setDistanceToNextManeuver(p);
            cs.refreshDistanceToNextManeuver();
        }
        if (!blankedStreet) Log.i("street line emptied while the CarPlay map shows");
        blankedStreet = true;
    }

    /** The car's own road name (what its navigation would show) back on the line. */
    private void restoreCarStreet() {
        blankedStreet = false;
        String s = CarStreet.get();
        cs.updateCurrentStreet(s == null ? "" : s);
        Log.i("street line: car road name back" + (s == null ? " (none known)" : ""));
    }

    private static int firstCurrent(RouteGuidance rg) { return rg.current.length > 0 ? rg.current[0] : -1; }

    /* ---- trip information: arrival time / remaining time / distance to destination ---- */
    /* The factory calls private ClusterService methods that update both the MMI models and
     * the cluster (KOMO): updateArrivalTime(valid, epoch ms), updateRemainingTravelTime(valid, ms),
     * updateDistanceToDestination(metres, <= 0 clears), then flushes travelParametersGroup. */

    /** Bar value for the cluster/HUD (car test: the cell takes 0..254, 255 = invalid; it is
     *  full at the start and empties at the maneuver). The start is where the phone itself
     *  said "execute" for this maneuver (as native CarPlay cluster integrations follow the
     *  phone's final approach), never further out than bargraph_max_start (2 mi, a safety net
     *  that normal Apple/Google Maps output stays under); without that, bargraph_start. */
    int bargraph(long distM, long executeDist, int maneuverType) {
        long start;
        if (bargraphStyle.equals("factory")) {
            /* the factory's three road classes; the phone's execute point tells fast roads
             * (>= 600 m: it warns early) from town */
            if (Maneuvers.isHighwayManeuver(maneuverType)) start = Maneuvers.BAR_HIGHWAY_M;
            else if (executeDist >= 600) start = Maneuvers.BAR_FAST_M;
            else start = Maneuvers.BAR_TOWN_M;
        } else if (bargraphStyle.equals("phone") && executeDist > 0) {
            start = bargraphCapM > 0 ? Math.min(executeDist, bargraphCapM) : executeDist;
        } else {
            start = bargraphStartM;
        }
        return barValue(bargraphMax, start, distM);
    }

    static int barValue(int max, long startM, long distM) {
        if (max <= 0 || startM <= 0 || distM < 0 || distM > startM) return -1;
        return (int) ((max * distM + startM / 2) / startM);
    }

    private void pushTrip(RouteGuidance rg) {
        boolean eta = useEta();
        if (!tripTime.equals("off")) {
            long kombi = kombiTime();
            if (eta && rg.timeRemaining >= 0 && kombi > 0) callPrivate("updateArrivalTime", true, arrival(kombi, rg.timeRemaining));
            else if (!eta && rg.timeRemaining >= 0) callPrivate("updateRemainingTravelTime", true, rg.timeRemaining * 1000L);
        }
        if (destDistance && rg.distRemaining >= 0) callPrivateInt("updateDistanceToDestination", (int) Math.min(rg.distRemaining, Integer.MAX_VALUE));
        flushGroup("travelParametersGroup");
    }

    private void clearTrip() {
        callPrivate("updateArrivalTime", false, 0);
        callPrivate("updateRemainingTravelTime", false, 0);
        callPrivateInt("updateDistanceToDestination", -1);
        flushGroup("travelParametersGroup");
    }

    /** Arrival on the cluster's clock, exactly the factory formula (TripHandler: getKombiTime()
     *  + remaining). Car tests 2026-11-22: the iPhone's UTC arrival time showed 5 h ahead, and
     *  Java's own clock on this unit counts from boot (1970), so it gave "12:4x AM". The
     *  cluster clock is local wall time, which is what the ETA display expects. */
    static long arrival(long kombiMs, long remainingS) { return kombiMs + remainingS * 1000L; }

    static long kombiTime() {
        try { return Navigation.getFramework().getKombiTime(); }
        catch (Throwable t) { return -1; }
    }

    /** iAP2 gives the arrival time as seconds since 1970; accept milliseconds too. */
    static long etaMillis(long v) { return v > 100000000000L ? v : v * 1000L; }

    /** trip_time=auto follows the factory navigation's own ETA/remaining-time setting. */
    private boolean useEta() {
        if (tripTime.equals("eta")) return true;
        if (tripTime.equals("rtt")) return false;
        try {
            Object th = Navigation.class.getMethod("getTripHandler", new Class[0]).invoke(Navigation.getInstance(), new Object[0]);
            Object td = th.getClass().getMethod("getTripDataAuto", new Class[0]).invoke(th, new Object[0]);
            return td.getClass().getField("etaModeActive").getBoolean(td);
        } catch (Throwable t) {
            return true;
        }
    }

    private void callPrivate(String name, boolean valid, long v) {
        try {
            java.lang.reflect.Method m = ClusterService.class.getDeclaredMethod(name, new Class[] {Boolean.TYPE, Long.TYPE});
            m.setAccessible(true);
            m.invoke(cs, new Object[] {new Boolean(valid), new Long(v)});
        } catch (Throwable t) {
            Log.d(name + ": " + t);
        }
    }

    private void callPrivateInt(String name, int v) {
        try {
            java.lang.reflect.Method m = ClusterService.class.getDeclaredMethod(name, new Class[] {Integer.TYPE});
            m.setAccessible(true);
            m.invoke(cs, new Object[] {new Integer(v)});
        } catch (Throwable t) {
            Log.d(name + ": " + t);
        }
    }

    private void flushGroup(String field) {
        try {
            java.lang.reflect.Field f = ClusterService.class.getDeclaredField(field);
            f.setAccessible(true);
            Object g = f.get(cs);
            g.getClass().getMethod("flush", new Class[0]).invoke(g, new Object[0]);
        } catch (Throwable t) {
            Log.d("flush " + field + ": " + t);
        }
    }

    /* ---- options ---------------------------------------------------------------------- */

    private static de.audi.atip.hmi.modelaccess.ChoiceModelApp tmModel() {
        try { return Navigation.getFramework().getHMIService().getChoiceModel(TM_RG_MODEL); }
        catch (Throwable t) { return null; }
    }

    private void holdCompassFlagOff() {
        de.audi.atip.hmi.modelaccess.ChoiceModelApp m = tmModel();
        if (m == null || m.getValue() == 0) return;
        if (savedTm < 0) savedTm = m.getValue();
        m.setValue(0);
        Log.d("model 1141 " + savedTm + " -> 0");
    }

    private void clearCompassFlag() {
        de.audi.atip.hmi.modelaccess.ChoiceModelApp m = tmModel();
        if (m != null && m.getValue() != 0) m.setValue(0);
        savedTm = -1;
    }

    private void restoreCompassFlag() {
        if (savedTm < 0) return;
        de.audi.atip.hmi.modelaccess.ChoiceModelApp m = tmModel();
        if (m != null) m.setValue(savedTm);
        savedTm = -1;
    }

    private long mapChecked;
    private boolean mapOn;

    /** True while c75map's player shows CarPlay's map on the cluster (checked every 2 s). */
    private boolean mapStreaming() {
        long now = System.currentTimeMillis();
        if (now - mapChecked < 2000) return mapOn;
        mapChecked = now;
        boolean on = streamingState(readSmall(MAP_STATE));
        if (on != mapOn) Log.i("CarPlay map on the cluster: " + (on ? "streaming, arrow view left to the map" : "not streaming"));
        mapOn = on;
        return on;
    }

    static boolean streamingState(String line) {
        return line != null && line.trim().equals("streaming");
    }

    /** GfxGate's rule, here so host tests need no HMI classes: hold back only "unavailable" (0),
     *  and only while the lease is fresh. A lease further away than one lease length (the clock
     *  went back) counts as expired, so a clock jump can never keep the gate holding. */
    static boolean gfxSwallows(int state, long now, long leaseUntil, long leaseMs) {
        return state == 0 && leaseUntil > now && leaseUntil - now <= leaseMs;
    }

    /** The hook's heartbeat counter changed within maxAgeMs, by our own clock. */
    static boolean heartbeatFresh(long now, long changedAt, long maxAgeMs) {
        return changedAt > 0 && now >= changedAt && now - changedAt <= maxAgeMs;
    }

    static String streetOption(String v) {
        return v.equals("on") || v.equals("blank") ? v : "off";
    }

    /** The street-line mode for this update: the map's own option while the map shows. */
    static String streetMode(boolean map, String mapStreetOpt, boolean street) {
        return map ? mapStreetOpt : (street ? "on" : "off");
    }

    static int viewOption(String v) {
        if (v.equals("map")) return VIEW_MAP;
        if (v.equals("kdk")) return VIEW_KDK;
        return -1;
    }

    private int savedMostValid = -1, savedMapView = -1;
    private String lastViewState = "";

    /** While the CarPlay map streams during guidance: the HMI only allows its map views while
     *  its own map stream is "valid" (ClusterViewMode.mostValid, set by mostAvailable), and
     *  every updateRgActive re-picks a view, which then becomes the arrow. So mark the map
     *  valid (the cluster does show a map: ours) and keep the view on it. Both are undone in
     *  letGoOfMap. */
    private int mapFlips;

    /** From the main loop (every 200 ms) while guiding: the HMI moves the cluster back to its
     *  arrow between route updates (car test 0.1.11: the arrow won for longer as a parked
     *  iPhone sent fewer updates), so the map is held independently of them. */
    public synchronized void tick() {
        try {
            if (hudDueAt > 0) {
                long now = System.currentTimeMillis();
                if (!owning) hudDueAt = 0;
                else if (now >= hudDueAt || hudDueAt - now > mapHudDelayMs) {   /* also on a clock jump */
                    hudDueAt = 0;
                    cs.updateCombiServiceHUDInfo(true);
                    trace(true, "hudInfo(true) (deferred, on its own)");
                }
            }
            boolean live = owning && mapLive();
            boolean want = live && mapGfxGate && !factoryGuiding();
            if (want) {
                if (gate == null) {
                    gate = GfxGate.install();
                    if (gate != null) holdMapView();   /* once, with the gate in place */
                }
                if (gate != null) gate.renew();
            } else {
                dropGate();
            }
            if (!live && (savedMostValid >= 0 || savedMapView >= 0)) letGoOfMap();
            if (live && mapTick.equals("hold")) holdMapView();
            else if (live && mapTick.equals("log")) watchMapView();
        } catch (Throwable t) {
            Log.e("tick", t);
        }
    }

    /** Removes the gate; if removal fails it stays transparent and the next tick tries again. */
    private void dropGate() {
        if (gate == null) return;
        gate.expire();
        if (gate.uninstall()) gate = null;
    }

    /** The bridge is being replaced or the bundle stops: give everything back, owning or not. */
    public synchronized void shutdown() {
        if (owning) release("bridge shutdown");
        else letGoOfMap();
        dropGate();
    }

    private static final String MAP_HEARTBEAT = "/tmp/mibr-carplay111.heartbeat";
    private static final long HEARTBEAT_MAX_AGE_MS = 1500;
    private String hbLast;
    private long hbChangedAt;

    /** The CarPlay map is proven live: the hook says "streaming" and its video heartbeat (a counter
     *  it rewrites at least every 250 ms while frames flow) changed within 1.5 s. A crashed
     *  dio_manager leaves "streaming" in the state file, but its heartbeat stops. */
    /** For the roller zoom: whether the CarPlay map is on the cluster now, with or without a route. */
    public synchronized boolean mapLiveNow() { return mapLive(); }

    private boolean mapLive() {
        if (!mapStreaming()) { hbChangedAt = 0; return false; }
        long now = System.currentTimeMillis();
        /* sampled every 500 ms (not every 200 ms tick): well inside the 2 s gate lease */
        if (now - hbSampled >= 500 || now < hbSampled) {
            hbSampled = now;
            String v = readSmall(MAP_HEARTBEAT);
            if (v != null && !v.equals(hbLast)) { hbLast = v; hbChangedAt = now; }
        }
        return heartbeatFresh(now, hbChangedAt, HEARTBEAT_MAX_AGE_MS);
    }

    private long hbSampled;
    private final byte[] smallBuf = new byte[32];

    /** First line of a tiny file (state, heartbeat) without per-call buffers; null if missing. */
    private String readSmall(String path) {
        java.io.FileInputStream in = null;
        try {
            in = new java.io.FileInputStream(path);
            int n = in.read(smallBuf, 0, smallBuf.length);
            if (n <= 0) return null;
            int e = 0;
            while (e < n && smallBuf[e] != '\n' && smallBuf[e] != '\r') e++;
            return new String(smallBuf, 0, e);
        } catch (Throwable t) {
            return null;
        } finally {
            if (in != null) try { in.close(); } catch (Throwable ignored) {}
        }
    }

    /** map_tick=log: only report when the cluster leaves the map, never touch it. */
    private void watchMapView() {
        ClusterViewMode vm = cs.getClusterViewMode();
        if (vm == null || savedMapView < 0) return;
        boolean away = (mapValid && !vm.isMostValid()) || (mapView >= 0 && vm.getCurrentViewMode() != mapView);
        if (away != watchAway) {
            watchAway = away;
            if (away) {
                mapFlips++;
                Log.i("cluster left the map (#" + mapFlips + "): view=" + vm.getCurrentViewMode() + " mapValid="
                    + vm.isMostValid() + " rgiValid=" + vm.isRgiValid() + " rg=" + vm.isRgActive()
                    + " fallback=" + vm.isFallbackVisible());
            } else {
                Log.i("cluster back on the map");
            }
        }
    }

    private boolean watchAway;

    private void holdMapView() {
        ClusterViewMode vm = cs.getClusterViewMode();
        if (vm == null) return;
        boolean moved = (mapValid && !vm.isMostValid()) || (mapView >= 0 && vm.getCurrentViewMode() != mapView);
        if (moved && savedMapView >= 0) {        /* we held it before: the HMI moved it since */
            mapFlips++;
            Log.i("cluster moved away (#" + mapFlips + "): view=" + vm.getCurrentViewMode() + " mapValid="
                + vm.isMostValid() + " rgiValid=" + vm.isRgiValid() + " rg=" + vm.isRgActive()
                + " fallback=" + vm.isFallbackVisible() + "; putting the map back");
        }
        if (mapValid && !vm.isMostValid()) {
            if (savedMostValid < 0) savedMostValid = 0;
            cs.mostAvailable(true);
        }
        if (mapView >= 0 && vm.getCurrentViewMode() != mapView) {
            if (savedMapView < 0) savedMapView = vm.getCurrentViewMode();
            cs.getClusterInputListener().setFavoredViewMode(mapView, false);
        } else if (savedMapView < 0) {
            savedMapView = vm.getCurrentViewMode();  /* already on the map: remember that we hold it */
        }
        logViewState(vm);
    }

    /** Our own changes back first, then the gate goes, replaying the last real graphics state, so
     *  the HMI always ends on the truth rather than on our restore. */
    private void letGoOfMap() {
        watchAway = false;
        try {
            boolean factory = factoryGuiding();
            if (savedMostValid == 0 && !factory) cs.mostAvailable(false);
            if (savedMapView >= 0 && !factory) cs.getClusterInputListener().setFavoredViewMode(savedMapView, false);
        } catch (Throwable t) {
            Log.e("let go of map", t);
        }
        if (savedMostValid >= 0 || savedMapView >= 0) Log.i("cluster view given back (" + savedMapView + ")");
        savedMostValid = -1;
        savedMapView = -1;
        dropGate();
    }

    private void logViewState(ClusterViewMode vm) {
        String s = "view=" + vm.getCurrentViewMode() + " mapValid=" + vm.isMostValid() + " rgiValid="
            + vm.isRgiValid() + " rg=" + vm.isRgActive() + " fallback=" + vm.isFallbackVisible();
        if (!s.equals(lastViewState)) { Log.i("cluster " + s); lastViewState = s; }
    }

    private void holdArrowView() {
        ClusterViewMode vm = cs.getClusterViewMode();
        if (vm == null || vm.getCurrentViewMode() == VIEW_ARROW) return;
        if (savedView < 0) savedView = vm.getCurrentViewMode();
        cs.getClusterInputListener().setFavoredViewMode(VIEW_ARROW, false);
        Log.i("cluster view " + savedView + " -> arrows");
    }

    private void restoreView() {
        if (savedView < 0) return;
        try { cs.getClusterInputListener().setFavoredViewMode(savedView, true); }
        catch (Throwable t) { Log.e("restore view", t); }
        savedView = -1;
    }

    /** Tell the cluster frame 5 (the arrow) has new content, with the status it asked for. */
    private void frameChanged() {
        try {
            java.lang.reflect.Field f = ClusterService.class.getDeclaredField("combiService");
            f.setAccessible(true);
            Object conn = f.get(cs);
            java.lang.reflect.Field h = conn.getClass().getDeclaredField("frameStatusHandler");
            h.setAccessible(true);
            Object fsh = h.get(conn);
            Class k = fsh.getClass();
            int st = ((Integer) k.getMethod("getFrameStatusRequest", new Class[] {Integer.TYPE})
                .invoke(fsh, new Object[] {new Integer(5)})).intValue();
            if (st >= 0) k.getMethod("updateFrame", new Class[] {Integer.TYPE, Integer.TYPE, Integer.TYPE})
                .invoke(fsh, new Object[] {new Integer(0), new Integer(5), new Integer(st)});
        } catch (Throwable t) {
            Log.d("frame update: " + t);
        }
    }

    /* ---- parked test and arrow overrides ------------------------------------------------ */

    /** "/fs/tmpfs/c75cp-test" holding "<metres> <rgi shorts...>" draws once; "0" alone clears. */
    void pollTestFile() {
        File f = new File(TEST_FILE);
        if (!f.exists()) return;
        BufferedReader r = null;
        try {
            r = new BufferedReader(new FileReader(f));
            StringTokenizer t = new StringTokenizer(r.readLine());
            int dist = Integer.parseInt(t.nextToken());
            short[] v = new short[t.countTokens()];
            for (int i = 0; i < v.length; i++) v[i] = Short.parseShort(t.nextToken());
            if (factoryGuiding()) { Log.w("test ignored: factory navigation is guiding"); return; }
            if (v.length == 0) {
                cs.updateRGIString(null);
                cs.updateRgActive(false);
            } else {
                cs.updateRgActive(true);
                cs.updateCombiServiceHUDInfo(true);
                cs.updateRGIString(v);
                DistanceToNextManeuver d = new DistanceToNextManeuver();
                d.showDistance = true; d.distance = dist; d.bargraph = -1;
                DSIResponseContainer.getInstance().setDistanceToNextManeuver(d);
                cs.refreshDistanceToNextManeuver();
            }
            Log.i("test drawn: dist=" + dist + " rgi=[" + Maneuvers.join(v) + "]");
        } catch (Throwable e) {
            Log.w("test file: " + e);
        } finally {
            if (r != null) try { r.close(); } catch (Throwable ignored) {}
            f.delete();
        }
    }

    private void loadTable(String path) {
        BufferedReader r = null;
        try {
            if (!new File(path).exists()) return;
            r = new BufferedReader(new FileReader(path));
            parseTable(r, table);
        } catch (Throwable e) {
            Log.w("arrow table " + path + ": " + e);
        } finally {
            if (r != null) try { r.close(); } catch (Throwable ignored) {}
        }
    }

    /** "<CarPlay maneuver type> <short>..." per line; '#' comments. */
    static void parseTable(BufferedReader r, Hashtable out) throws java.io.IOException {
        for (String line; (line = r.readLine()) != null; ) {
            String s = line.trim();
            if (s.length() == 0 || s.charAt(0) == '#') continue;
            StringTokenizer t = new StringTokenizer(s);
            Integer type = Integer.valueOf(t.nextToken());
            short[] v = new short[t.countTokens()];
            for (int i = 0; i < v.length; i++) v[i] = Short.parseShort(t.nextToken());
            if (v.length > 0) out.put(type, v);
        }
    }
}
