/* SPDX-License-Identifier: GPL-3.0-or-later */
package c75.carplay;

import de.audi.tghu.navi.app.Navigation;
import de.audi.tghu.navi.app.cluster.ClusterService;
import org.osgi.framework.BundleActivator;
import org.osgi.framework.BundleContext;

import java.io.File;
import java.io.FileWriter;

/**
 * HMI bundle (listed in the bundle list that lsd.sh hands to the HMI). It waits for the
 * navigation app, then follows the route-guidance stream from mm-ipod and drives the
 * cluster/HUD. All work happens on its own thread; any failure only logs.
 *
 * Boot guard: lsd.sh counts HMI starts with this bundle in /mnt/ota/c75cp/bootcount and
 * stops loading it after three starts in a row. This bundle sets the count back to 0
 * once the HMI has run with it for HEALTHY_MS.
 */
public final class Activator implements BundleActivator, StreamTail.Sink {
    public static final String VERSION = "0.1.18";
    static final String STREAM = "/dev/shmem/c75cp-rg.stream";
    static final String BOOTCOUNT = "/mnt/ota/c75cp/bootcount";
    static final long HEALTHY_MS = 60000;

    private volatile boolean stopping;
    private Thread thread;
    private Conf conf;
    private final RouteGuidance rg = new RouteGuidance();
    private ClusterBridge bridge;
    private RollerZoom zoom;
    /** What this tree's cluster-map hook reads on its zoom port (the in-house hook reads "C75Z"). */
    static final String ZOOM_TAG = "MZ01";
    private boolean dirty;
    private long lastData;

    public void start(BundleContext ctx) {
        conf = Conf.load(Conf.PATH);
        Log.debug = conf.on("debug", false);
        Log.i("c75cp " + VERSION + " starting: debug=" + Log.debug + " capture=" + conf.on("capture", false)
            + " cluster=" + conf.on("cluster", true));
        thread = new Thread(new Runnable() {
            public void run() { loop(); }
        }, "c75cp");
        thread.setDaemon(true);
        thread.setPriority(Thread.MIN_PRIORITY + 1);
        thread.start();
    }

    public void stop(BundleContext ctx) {
        stopping = true;
        if (zoom != null) zoom.stop();
        if (bridge != null) bridge.shutdown();
    }

    private void loop() {
        long started = System.currentTimeMillis();
        boolean healthy = false;
        StreamTail tail = new StreamTail(STREAM);
        int staleMs = conf.num("stale_s", 60) * 1000;
        Capture capture = conf.on("capture", false) ? new Capture() : null;
        boolean enabled = conf.on("cluster", true);
        java.io.File confFile = new java.io.File(Conf.PATH);
        long confStamp = confFile.lastModified();
        long confCheck = 0;

        while (!stopping) {
            try {
                Thread.sleep(200);
                long now = System.currentTimeMillis();
                if (!healthy && now - started > HEALTHY_MS) { healthy = true; resetBootCount(); }
                /* options apply live: c75cp.sh set key=value changes the file, we pick it up */
                if (now - confCheck > 5000) {
                    confCheck = now;
                    long stamp = confFile.lastModified();
                    if (stamp != confStamp) {
                        confStamp = stamp;
                        conf = Conf.load(Conf.PATH);
                        Log.debug = conf.on("debug", false);
                        staleMs = conf.num("stale_s", 60) * 1000;
                        capture = conf.on("capture", false) ? (capture != null ? capture : new Capture()) : null;
                        enabled = conf.on("cluster", true);
                        if (bridge != null) { bridge.shutdown(); bridge = null; }
                        if (zoom != null) { zoom.stop(); zoom = null; }
                        dirty = true;     /* redraw the current guidance with the new options */
                        Log.i("options reloaded: debug=" + Log.debug + " capture=" + (capture != null));
                    }
                }
                if (bridge == null && enabled) {
                    ClusterService cs = clusterService();
                    if (cs != null) bridge = new ClusterBridge(cs, conf);
                    else continue;
                }
                if (tail.poll(this) > 0) lastData = now;
                if (bridge != null) {
                    if (dirty) { dirty = false; bridge.update(rg); }
                    else if (bridge.owning() && now - lastData > staleMs) bridge.release("no data for " + staleMs / 1000 + " s", true);
                    bridge.pollTestFile();
                    bridge.tick();
                }
                if (zoom == null && conf.on("zoom", true))
                    zoom = new RollerZoom(ZOOM_TAG, conf.num("zoom_port", 19822), conf.on("zoom_invert", false));
                if (zoom != null) zoom.tick(bridge != null && bridge.mapLiveNow());
                if (capture != null) capture.poll(bridge != null && bridge.owning());
            } catch (InterruptedException e) {
                return;
            } catch (Throwable t) {
                Log.e("loop", t);
                try { Thread.sleep(2000); } catch (InterruptedException e) { return; }
            }
        }
    }

    public void message(int msgid, byte[] params) {
        Params p = Params.parse(params, 0, params.length);
        switch (msgid) {
            case 0x1D02:
                rg.reset();
                Log.i("iPhone session started");
                break;
            case 0x5201:
                rg.applyUpdate(p);
                Log.d("update " + rg);
                break;
            case 0x5202:
                rg.applyManeuver(p);
                Log.d("maneuver " + p.num(RouteGuidance.M_INDEX, -1) + " type " + p.num(RouteGuidance.M_TYPE, -1));
                break;
            default:
                return;
        }
        dirty = true;
    }

    private static ClusterService clusterService() {
        try {
            Navigation n = Navigation.getInstance();
            return n == null ? null : n.getClusterService();
        } catch (Throwable t) {
            return null;
        }
    }

    private static void resetBootCount() {
        FileWriter w = null;
        try {
            new File(BOOTCOUNT).getParentFile().mkdirs();
            w = new FileWriter(BOOTCOUNT, false);
            w.write("0\n");
            Log.i("healthy: boot count reset");
        } catch (Throwable t) {
            Log.e("boot count", t);
        } finally {
            if (w != null) try { w.close(); } catch (Throwable ignored) {}
        }
    }
}
