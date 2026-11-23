/* SPDX-License-Identifier: GPL-3.0-or-later
 * Host tests for everything that does not need the HMI (run by build.sh with JDK 8). */
package c75.carplay;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileWriter;
import java.io.StringReader;
import java.util.Hashtable;

public final class HostTest {
    static int fails;

    static void check(boolean ok, String what) {
        if (!ok) { fails++; System.out.println("FAIL " + what); }
    }

    static void eq(String got, String want, String what) {
        check(want.equals(got), what + ": got [" + got + "] want [" + want + "]");
    }

    /* builds a param: len16 id16 data */
    static String p(int id, String hexData) {
        int len = hexData.length() / 2 + 4;
        return hex4(len) + hex4(id) + hexData;
    }

    static String hex4(int v) { String s = Integer.toHexString(v); while (s.length() < 4) s = "0" + s; return s; }

    static String u8(int v) { String s = Integer.toHexString(v & 0xff); return s.length() < 2 ? "0" + s : s; }

    static String u16(int v) { return hex4(v & 0xffff); }

    static String u32(long v) { String s = Long.toHexString(v); while (s.length() < 8) s = "0" + s; return s; }

    static String utf8(String s) throws Exception {
        byte[] b = s.getBytes("UTF-8");
        StringBuffer r = new StringBuffer();
        for (int i = 0; i < b.length; i++) r.append(u8(b[i]));
        return r.append("00").toString();
    }

    static Params params(String hex) { byte[] b = Params.unhex(hex, 0); return Params.parse(b, 0, b.length); }

    public static void main(String[] a) throws Exception {
        testParams();
        testRouteGuidance();
        testManeuvers();
        testStream();
        testConf();
        testTable();
        testRollerZoom();
        System.out.println(fails == 0 ? "java tests: PASS" : "java tests: " + fails + " FAILED");
        System.exit(fails == 0 ? 0 : 1);
    }

    static void testParams() throws Exception {
        Params q = params(p(3, utf8("Main St")) + p(10, u32(450)) + p(10, u16(-90)) + p(13, u16(4) + u16(5)));
        eq(q.str(3), "Main St", "utf8");
        check(q.num(10, -1) == 450, "first u32 wins in num()");
        check(q.s16All(10).length == 2, "repeated params kept");
        int[] l = q.u16Array(13);
        check(l.length == 2 && l[0] == 4 && l[1] == 5, "u16 array");
        check(!q.has(99) && q.num(99, 7) == 7 && q.str(99) == null, "absent");
        Params bad = params("0003000141");    /* length shorter than a header */
        check(bad.size() == 0, "malformed stops parsing");
        Params trunc = params(p(1, "01") + "0009000a41");   /* second runs past the end */
        check(trunc.size() == 1, "truncated tail ignored");
        check(params(p(11, u16(-45))).s16(11, 0) == -45, "signed 16");
    }

    static void testRouteGuidance() throws Exception {
        RouteGuidance rg = new RouteGuidance();
        rg.applyUpdate(params(p(1, u8(1)) + p(10, u32(320)) + p(13, u16(0) + u16(1)) + p(3, utf8("Elm"))
            + p(5, "00000000" + u32(1800000000L)) + p(6, "00000000" + u32(900)) + p(7, u32(12000))));
        check(rg.guiding(), "route set");
        check(rg.distNext == 320 && rg.distRemaining == 12000 && rg.timeRemaining == 900, "distances/time");
        check(rg.eta == 1800000000L, "eta seconds");
        check(rg.next() == null, "no maneuvers yet");
        rg.applyManeuver(params(p(1, u16(0)) + p(3, u8(Maneuvers.START_ROUTE))));
        rg.applyManeuver(params(p(1, u16(1)) + p(3, u8(Maneuvers.RIGHT)) + p(4, utf8("Oak Ave"))
            + p(10, u16(0)) + p(10, u16(90)) + p(10, u16(-90)) + p(11, u16(90))));
        RouteGuidance.Maneuver m = rg.next();
        check(m != null && m.index == 1, "start route skipped");
        eq(m.afterRoad, "Oak Ave", "after road");
        check(m.exitAngle == 90 && m.junctionAngles.length == 3, "angles");
        rg.applyUpdate(params(p(10, u32(150))));      /* partial update keeps the rest */
        check(rg.distNext == 150 && rg.guiding() && "Elm".equals(rg.road), "partial update");
        rg.applyUpdate(params(p(1, u8(0))));
        check(!rg.guiding() && rg.maneuvers.size() == 0, "no route clears");

        /* parked at the start (car test): current = [0] = start route; show maneuver 1 */
        RouteGuidance st = new RouteGuidance();
        st.applyUpdate(params(p(1, u8(6)) + p(10, u32(4)) + p(13, u16(0))));
        st.applyManeuver(params(p(1, u16(0)) + p(3, u8(Maneuvers.START_ROUTE))));
        check(st.next() == null, "only the start known yet");
        st.applyManeuver(params(p(1, u16(1)) + p(3, u8(Maneuvers.LEFT)) + p(5, u32(482)) + p(11, u16(-90))));
        RouteGuidance.Maneuver nx = st.next();
        check(nx != null && nx.index == 1, "maneuver after the start");
        check(st.distanceTo(nx) == 486, "distance = to start + between");
        st.applyUpdate(params(p(10, u32(300)) + p(13, u16(1))));
        check(st.distanceTo(st.next()) == 300, "once current, plain distance");

        /* Google Maps: start and turn both current, distNext is to the start */
        RouteGuidance gm = new RouteGuidance();
        gm.applyUpdate(params(p(1, u8(1)) + p(10, u32(4)) + p(13, u16(0) + u16(1))));
        gm.applyManeuver(params(p(1, u16(0)) + p(3, u8(Maneuvers.START_ROUTE))));
        gm.applyManeuver(params(p(1, u16(1)) + p(3, u8(Maneuvers.LEFT)) + p(5, u32(402))));
        check(gm.next().index == 1 && gm.distanceTo(gm.next()) == 406, "google: start + gap, not 4 m");
        gm.applyManeuver(params(p(1, u16(2)) + p(3, u8(Maneuvers.RIGHT))));
        check(gm.distanceTo((RouteGuidance.Maneuver) gm.maneuvers.get(new Integer(2))) == 4, "unknown gap: no guess");

        /* bar start follows the phone's EXECUTE point for the current maneuver */
        RouteGuidance pr = new RouteGuidance();
        pr.applyUpdate(params(p(1, u8(1)) + p(2, u8(2)) + p(10, u32(2000)) + p(13, u16(4))));
        check(pr.executeDist == -1, "prepare is not execute");
        pr.applyUpdate(params(p(2, u8(3)) + p(10, u32(804))));
        check(pr.executeDist == 804, "execute distance remembered");
        pr.applyUpdate(params(p(10, u32(100))));
        check(pr.executeDist == 804, "kept while approaching");
        pr.applyUpdate(params(p(2, u8(1)) + p(10, u32(4988)) + p(13, u16(5))));
        check(pr.executeDist == -1, "new maneuver forgets it");
        check(Conf.parseMeters("0.5mi", -1) == 805, "miles");
        check(Conf.parseMeters("1300ft", -1) == 396, "feet");
        check(Conf.parseMeters("0.8 km", -1) == 800, "km with a space");
        check(Conf.parseMeters("400", -1) == 400, "bare number = metres");
        check(Conf.parseMeters("lots", -1) == -1 && Conf.parseMeters("3 parsecs", -1) == -1, "junk");

        /* Google Maps parked (car test): no distance to the next maneuver at all -> show none */
        RouteGuidance nd = new RouteGuidance();
        nd.applyUpdate(params(p(1, u8(1)) + p(7, u32(4184)) + p(13, u16(1))));
        nd.applyManeuver(params(p(1, u16(1)) + p(3, u8(Maneuvers.LEFT))));
        check(nd.distanceTo(nd.next()) == -1, "no turn distance known: -1, never the trip distance");
    }

    static RouteGuidance.Maneuver man(int type, int exit, int[] ja, int side) {
        RouteGuidance.Maneuver m = new RouteGuidance.Maneuver();
        m.type = type; m.exitAngle = exit; m.junctionAngles = ja; m.drivingSide = side;
        return m;
    }

    static void testManeuvers() {
        Maneuvers mv = new Maneuvers();
        int U = RouteGuidance.UNKNOWN;
        eq(Maneuvers.join(mv.encode(man(Maneuvers.RIGHT, U, new int[0], 0))), "13 192 -1", "right, no angles (car-tested: 192 draws right)");
        eq(Maneuvers.join(mv.encode(man(Maneuvers.LEFT, U, new int[0], 0))), "13 64 -1", "left (car-tested: 64 draws left)");
        eq(Maneuvers.join(mv.encode(man(Maneuvers.RIGHT, 90, new int[] {0, 90, -90, 180}, 0))),
            "13 192 -1 0 64", "right with side streets (entry and exit dropped)");
        eq(Maneuvers.join(mv.encode(man(Maneuvers.ROUNDABOUT_EXIT_1 + 1, 0, new int[] {90, 0, -90}, 0))),
            "21 0 -128 -64 64", "roundabout, right-hand traffic");
        eq(Maneuvers.join(mv.encode(man(Maneuvers.ENTER_ROUNDABOUT, 90, new int[0], 1))), "22 192 -128",
            "roundabout, left-hand traffic");
        eq(Maneuvers.join(mv.encode(man(Maneuvers.U_TURN, U, new int[0], 0))), "25 64", "u-turn left, right-hand traffic (factory shape)");
        eq(Maneuvers.join(mv.encode(man(Maneuvers.UTURN_WHEN_POSSIBLE, 180, new int[0], 1))), "25 192", "u-turn right, left-hand traffic");
        eq(Maneuvers.join(mv.encode(man(Maneuvers.ARRIVE_AT_DEST, 45, new int[0], 0))), "3 0 -1", "arrival");
        eq(Maneuvers.join(mv.encode(man(Maneuvers.HIGHWAY_OFF_RIGHT, U, new int[0], 0))), "15 192 -1", "exit right (factory shape)");
        eq(Maneuvers.join(mv.encode(man(Maneuvers.OFF_RAMP, -30, new int[0], 0))), "16 64 -1", "off ramp left by angle");
        eq(Maneuvers.join(mv.encode(man(Maneuvers.KEEP_LEFT, U, new int[0], 0))), "19 64", "keep left fork (factory shape)");
        eq(Maneuvers.join(mv.encode(man(Maneuvers.KEEP_RIGHT, 20, new int[] {-20, 20}, 0))), "19 192", "keep right fork");
        eq(Maneuvers.join(mv.encode(man(Maneuvers.CHANGE_HIGHWAY_LEFT, U, new int[0], 0))), "12 64", "change highway left = lane change (factory shape)");
        eq(Maneuvers.join(mv.encode(man(Maneuvers.CHANGE_HIGHWAY, 30, new int[0], 0))), "12 192", "change highway by angle");
        eq(Maneuvers.join(mv.encode(man(Maneuvers.CHANGE_HIGHWAY, U, new int[0], 0))), "11 255", "change highway, no side known");
        eq(Maneuvers.join(mv.encode(man(Maneuvers.SHARP_RIGHT, U, new int[0], 0))), "13 160 -1", "sharp right");
        eq(Maneuvers.join(mv.encode(man(Maneuvers.FOLLOW_ROAD, 30, new int[] {10}, 0))), "11 255", "follow road (factory shape)");
        check(mv.encode(man(Maneuvers.START_ROUTE, U, new int[0], 0)) == null, "start route draws nothing");
        check(mv.encode(man(99, U, new int[0], 0)) == null, "unknown type draws nothing");
        mv.angleSign = -1;
        eq(Maneuvers.join(mv.encode(man(Maneuvers.RIGHT, -90, new int[0], 0))), "13 192 -1", "angle_sign=-1 flips");
    }

    static void testStream() throws Exception {
        File f = File.createTempFile("c75", ".stream");
        f.deleteOnExit();
        final StringBuffer got = new StringBuffer();
        StreamTail.Sink sink = new StreamTail.Sink() {
            public void message(int msgid, byte[] params) { got.append(Integer.toHexString(msgid)).append(':').append(params.length).append(' '); }
        };
        write(f, "1 5201 " + p(1, "01") + "\n2 1d02 \n3 5201 " + p(1, "01") + "\n", false);
        StreamTail t = new StreamTail(f.getPath());
        check(t.poll(sink) == 2, "replay from the last session marker");
        eq(got.toString(), "1d02:0 5201:5 ", "replayed messages");
        got.setLength(0);
        write(f, "4 5202 " + p(1, "0001") + "\n5 5201 0005", true);   /* second line incomplete */
        check(t.poll(sink) == 1, "only complete lines");
        write(f, "000101\n", true);
        check(t.poll(sink) == 1, "completed line delivered");
        eq(got.toString(), "5202:6 5201:5 ", "tail order");
        got.setLength(0);
        write(f, "6 1d02 \n", false);   /* rotated: shorter file */
        check(t.poll(sink) == 1 && got.toString().equals("1d02:0 "), "rotation restarts at 0");
        check(new StreamTail("/nonexistent/x").poll(sink) == 0, "missing file is quiet");
    }

    static void write(File f, String s, boolean append) throws Exception {
        FileWriter w = new FileWriter(f.getPath(), append);
        w.write(s);
        w.close();
    }

    static void testConf() throws Exception {
        File f = File.createTempFile("c75", ".conf");
        f.deleteOnExit();
        write(f, "# comment\nstreet=0   # inline comment\nrg_name=Instrument cluster # x\n angle_sign = -1 \nrg_component_id=0x0C75\nbargraph=yes\nbad line\n", false);
        Log.path = File.createTempFile("c75", ".log").getPath();
        Conf c = Conf.load(f.getPath());
        check(!c.on("street", true), "off with inline comment");
        eq(c.str("rg_name", ""), "Instrument cluster", "comment stripped from text");
        check(c.num("angle_sign", 1) == -1, "trimmed negative");
        check(c.num("rg_component_id", 0) == 0x0C75, "hex");
        check(c.on("bargraph", false), "yes");
        check(c.on("missing", true) && c.num("missing", 5) == 5, "defaults");
        check(Conf.load("/nonexistent").num("x", 3) == 3, "missing file");
        check(ClusterBridge.gfxSwallows(0, 1000, 2500, 2000), "gate: unavailable held back while the lease is fresh");
        check(!ClusterBridge.gfxSwallows(1, 1000, 2500, 2000), "gate: available always passed on");
        check(!ClusterBridge.gfxSwallows(3, 1000, 2500, 2000), "gate: other states passed on");
        check(!ClusterBridge.gfxSwallows(0, 3000, 2500, 2000), "gate: lease expired -> passed on (dead-man switch)");
        check(!ClusterBridge.gfxSwallows(0, 1000, 0, 2000), "gate: never renewed -> passed on");
        check(!ClusterBridge.gfxSwallows(0, 1000, 90000, 2000), "gate: lease too far ahead (clock went back) -> passed on");
        check(ClusterBridge.heartbeatFresh(10000, 9000, 1500), "heartbeat changed 1 s ago: live");
        check(!ClusterBridge.heartbeatFresh(10000, 8000, 1500), "heartbeat unchanged 2 s: not live");
        check(!ClusterBridge.heartbeatFresh(10000, 0, 1500), "heartbeat never seen: not live");
        check(!ClusterBridge.heartbeatFresh(5000, 9000, 1500), "clock went back: not live");
        check(ClusterBridge.streetOption("blank").equals("blank"), "map_street=blank");
        check(ClusterBridge.streetOption("on").equals("on"), "map_street=on");
        check(ClusterBridge.streetOption("weird").equals("off"), "map_street unknown -> off");
        check(ClusterBridge.streetMode(true, "blank", true).equals("blank"), "map shows: the map's street option");
        check(ClusterBridge.streetMode(false, "blank", true).equals("on"), "no map: global street=1");
        check(ClusterBridge.streetMode(false, "blank", false).equals("off"), "no map: global street=0");
        check(ClusterBridge.viewOption("map") == 2, "map_view=map -> MAP");
        check(ClusterBridge.viewOption("kdk") == 3, "map_view=kdk -> KDK");
        check(ClusterBridge.viewOption("off") == -1, "map_view=off -> leave the view");
        check(ClusterBridge.streamingState("streaming"), "map state streaming");
        check(ClusterBridge.streamingState("streaming  "), "map state streaming, trailing blanks");
        check(!ClusterBridge.streamingState("ready"), "map state ready is not streaming");
        check(!ClusterBridge.streamingState("idle"), "map state idle");
        check(!ClusterBridge.streamingState(null), "no map state file");
        check(ClusterBridge.etaMillis(1800000000L) == 1800000000000L, "eta seconds -> ms");
        check(ClusterBridge.etaMillis(1800000000000L) == 1800000000000L, "eta already ms");
        check(ClusterBridge.arrival(1000000L, 360) == 1360000L, "arrival = car clock + remaining");
        check(ClusterBridge.barValue(254, 400, 400) == 254, "bar full at the start");
        check(ClusterBridge.barValue(254, 400, 200) == 127, "bar half way");
        check(ClusterBridge.barValue(254, 400, 0) == 0, "bar empty at the turn");
        check(ClusterBridge.barValue(254, 400, 401) == -1, "no bar before the start");
        check(ClusterBridge.barValue(0, 400, 100) == -1, "bar off");
        check(Conf.parseMeters("2mi", -1) == 3219, "2 mi cap in metres");
        check(Maneuvers.isHighwayManeuver(Maneuvers.OFF_RAMP) && !Maneuvers.isHighwayManeuver(Maneuvers.RIGHT), "road class by maneuver");
        check(ClusterBridge.barValue(254, Maneuvers.BAR_HIGHWAY_M, 1722) == 253, "factory highway sample (1722 m -> 253)");
        check(ClusterBridge.barValue(254, Maneuvers.BAR_TOWN_M, 416) == 247, "factory town sample (416 m -> 248)");
    }

    static void testTable() throws Exception {
        Hashtable t = new Hashtable();
        ClusterBridge.parseTable(new BufferedReader(new StringReader("# x\n2 13 64 -1\n\n6 21 64 -128 112 0 -112\n")), t);
        check(t.size() == 2, "table entries");
        eq(Maneuvers.join((short[]) t.get(new Integer(6))), "21 64 -128 112 0 -112", "table values");
    }

    /* --- roller zoom: the factory's range-listener shape, a stand-in factory listener, a sink --- */
    public interface Range {
        void increment(int model, int n, int x);
        void decrement(int model, int n, int x);
        void keyPressed(int model, int n, int x);
    }

    static final class Factory implements Range {
        final StringBuffer calls = new StringBuffer();
        boolean fail;
        public void increment(int m, int n, int x) { calls.append("inc " + m + " " + n + ";"); if (fail) throw new IllegalStateException("factory"); }
        public void decrement(int m, int n, int x) { calls.append("dec " + m + " " + n + ";"); }
        public void keyPressed(int m, int n, int x) { calls.append("key " + m + ";"); }
    }

    static final class Sink implements RollerZoom.StepSink {
        final StringBuffer got = new StringBuffer();
        public void steps(int n) { got.append(n).append(";"); }
    }

    static String hexBytes(byte[] b) { StringBuffer r = new StringBuffer(); for (int i = 0; i < b.length; i++) r.append(u8(b[i])); return r.toString(); }

    static void testRollerZoom() {
        eq(hexBytes(RollerZoom.datagram(RollerZoom.tagBytes("MZ01"), 3)), "4d5a303100000003", "zoom datagram +3, installed hook's tag");
        eq(hexBytes(RollerZoom.datagram(RollerZoom.tagBytes("C75Z"), -2)), "4337355afffffffe", "zoom datagram -2, in-house tag");
        eq(hexBytes(RollerZoom.tagBytes("AB")), "41422020", "short tag padded");
        check(RollerZoom.steps("increment", 2, false) == 2, "increment = +n");
        check(RollerZoom.steps("decrement", 2, false) == -2, "decrement = -n");
        check(RollerZoom.steps("increment", 1, true) == -1, "inverted");
        check(RollerZoom.steps("keyPressed", 1, false) == 0, "no steps from keys");

        Factory f = new Factory();
        Sink sink = new Sink();
        RollerZoom.Router r = new RollerZoom.Router(RollerZoom.KOMBI_ZOOM_MODEL, false, sink);
        r.target = f;
        Range l = (Range) RollerZoom.wrap(Range.class, r);
        l.increment(42481, 2, 0);
        eq(f.calls.toString(), "inc 42481 2;", "not live: the factory map zooms");
        eq(sink.got.toString(), "", "not live: nothing to the hook");
        r.live = true;
        l.increment(42481, 2, 0);
        l.decrement(42481, 1, 0);
        eq(sink.got.toString(), "2;-1;", "live: roller steps to the hook");
        eq(f.calls.toString(), "inc 42481 2;", "live: the factory map keeps its zoom");
        l.increment(40429, 1, 0);
        l.keyPressed(42481, 0, 0);
        eq(f.calls.toString(), "inc 42481 2;inc 40429 1;key 42481;", "live: other models and keys still reach the factory");
        check(r.handled == 2, "two roller events handled");
        check(l.equals(l) && !l.equals(f) && l.toString().length() > 0, "Object methods answered by the wrapper");
        eq(f.calls.toString(), "inc 42481 2;inc 40429 1;key 42481;", "Object methods never reach the factory");

        RollerZoom.Router inv = new RollerZoom.Router(RollerZoom.KOMBI_ZOOM_MODEL, true, sink);
        inv.live = true;
        ((Range) RollerZoom.wrap(Range.class, inv)).increment(42481, 3, 0);
        eq(sink.got.toString(), "2;-1;-3;", "inverted router");

        r.live = false;
        f.fail = true;
        try {
            l.increment(42481, 1, 0);
            check(false, "factory exception passed through");
        } catch (IllegalStateException e) {
            eq(e.getMessage(), "factory", "the factory's own exception, unwrapped");
        }
        RollerZoom.Router none = new RollerZoom.Router(RollerZoom.KOMBI_ZOOM_MODEL, false, sink);
        ((Range) RollerZoom.wrap(Range.class, none)).decrement(42481, 1, 0);
        check(true, "no target: no exception");
    }
}

