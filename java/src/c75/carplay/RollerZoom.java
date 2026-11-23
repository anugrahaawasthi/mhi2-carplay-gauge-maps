/* SPDX-License-Identifier: GPL-3.0-or-later
 * Own work; the in-house tree carries the same file under its own licence tag. */
package c75.carplay;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;

/**
 * Steering-wheel roller zoom for the CarPlay map on the cluster.
 *
 * While the cluster's navigation tab shows a map, the thumbwheel reaches the HMI as increment and
 * decrement events on range model 42481 (NaviModelBank.NAV_MAP_KOMBI_MAGNIFICATION_RANGE): the
 * first argument is the model id, the second the number of steps. Its one listener is the
 * navigation app's map GUI interface (registered once, when that object is built), which zooms the
 * factory's own cluster map. RollerZoom puts a forwarding listener in front of it. Every event goes
 * on to the factory listener unchanged, except roller steps while the CarPlay map is live: those
 * go to the cluster-map hook instead, so the factory map behind the CarPlay video keeps its zoom.
 *
 * To the hook: one loopback UDP datagram per event, 8 bytes: a 4-character ASCII tag, then the
 * step count as a signed 32-bit big-endian integer (positive = zoom out). The hook paces the steps
 * into CarPlay zoom commands and drops them when its stream is not up.
 *
 * Self-contained (reflection only, no HMI stubs; needs Log). Wiring, from one owner thread:
 *   RollerZoom zoom = new RollerZoom(tag, port, invert);  // tag: what this tree's hook expects
 *   zoom.tick(carPlayMapLive);                             // every loop pass
 *   zoom.stop();                                           // on shutdown: the factory listener is back
 */
final class RollerZoom {
    static final int KOMBI_ZOOM_MODEL = 42481;
    static final String LISTENER = "de.audi.atip.hmi.model.RangeListener";
    static final String MODEL_APP = "de.audi.atip.hmi.modelaccess.RangeModelApp";
    static final String HMI_SERVICE = "de.audi.atip.hmi.HMIService";
    static final String NAVIGATION = "de.audi.tghu.navi.app.Navigation";
    static final long RETRY_MS = 5000;      /* looking for the HMI objects, and checking they stayed */

    /** Where roller steps go (the hook, or a test). */
    interface StepSink { void steps(int n); }

    private final byte[] tag;
    private final int port;
    private final Router router;
    private Object model;                   /* the range model our wrapper is registered on */
    private Object proxy;
    private long nextCheck;
    private boolean warned;
    private DatagramSocket socket;
    private InetAddress loopback;
    private long sendFailLogged;

    RollerZoom(String tag, int port, boolean invert) {
        this.tag = tagBytes(tag);
        this.port = port;
        this.router = new Router(KOMBI_ZOOM_MODEL, invert, new StepSink() {
            public void steps(int n) { send(n); }
        });
    }

    /** From the owner's loop: whether the CarPlay map is on the cluster now. The wrapper goes in
     *  the first time the map is live (never before: without the CarPlay map the factory path stays
     *  untouched), and again if the navigation app rebuilt its GUI interface (which then registered
     *  itself on the model and replaced us). */
    synchronized void tick(boolean live) {
        router.live = live;
        if (proxy == null && !live) return;
        long now = System.currentTimeMillis();
        if (now < nextCheck && now > nextCheck - RETRY_MS) return;
        nextCheck = now + (proxy == null ? 1000 : RETRY_MS);
        try {
            Object gui = factoryListener();
            if (gui == null) return;
            if (proxy != null && gui == router.target) return;      /* still in place */
            Object m = zoomModel();
            if (m == null) return;
            Class iface = Class.forName(LISTENER);
            if (!iface.isInstance(gui)) { warnOnce("the map GUI interface is no range listener"); return; }
            router.target = gui;
            if (proxy == null) proxy = wrap(iface, router);
            setListener(m, proxy);
            model = m;
            Log.i("roller zoom ready: cluster-map roller steps go to the CarPlay map while it shows"
                + " (tag " + new String(tag, "US-ASCII") + ", port " + port + ", invert " + router.invert + ")");
        } catch (Throwable t) {
            warnOnce("roller zoom unavailable: " + t);
        }
    }

    /** Puts the factory listener back and closes the socket. */
    synchronized void stop() {
        router.live = false;
        try {
            if (model != null && router.target != null) {
                setListener(model, router.target);
                Log.i("roller zoom stopped: the factory map has its roller back");
            }
        } catch (Throwable t) {
            Log.e("roller zoom stop", t);
        }
        model = null;
        proxy = null;
        DatagramSocket s = socket;
        socket = null;
        if (s != null) s.close();
    }

    /** Steps since the start (for the log line on shutdown and for checks). */
    int handled() { return router.handled; }

    private void send(int n) {
        try {
            DatagramSocket s = socket;
            if (s == null) { loopback = InetAddress.getByName("127.0.0.1"); s = socket = new DatagramSocket(); }
            byte[] d = datagram(tag, n);
            s.send(new DatagramPacket(d, d.length, loopback, port));
            if (router.handled <= 1) Log.i("roller zoom: first steps sent (" + n + ")");
            else Log.d("roller zoom: " + n);
        } catch (Throwable t) {
            long now = System.currentTimeMillis();
            if (now - sendFailLogged > 60000 || now < sendFailLogged) { sendFailLogged = now; Log.e("roller zoom send", t); }
        }
    }

    private void warnOnce(String what) {
        if (warned) return;
        warned = true;
        Log.w(what);
    }

    /* --- the factory objects, by reflection (these names are the HMI's own) --- */

    /** Navigation.getInstance().getMapInterface().getMap().getGuiInterface(), or null. */
    private static Object factoryListener() throws Exception {
        Class nav = Class.forName(NAVIGATION);
        Object n = nav.getMethod("getInstance", new Class[0]).invoke(null, new Object[0]);
        if (n == null) return null;
        Object mi = getter(n, "getMapInterface");
        Object map = mi == null ? null : getter(mi, "getMap");
        if (map == null) return null;
        Method g = map.getClass().getDeclaredMethod("getGuiInterface", new Class[0]);
        g.setAccessible(true);                       /* package-private in the HMI */
        return g.invoke(map, new Object[0]);
    }

    /** Navigation.getFramework().getHMIService().getModel(42481), or null. */
    private static Object zoomModel() throws Exception {
        Class nav = Class.forName(NAVIGATION);
        Object fw = nav.getMethod("getFramework", new Class[0]).invoke(null, new Object[0]);
        if (fw == null) return null;
        Object hmi = getter(fw, "getHMIService");
        if (hmi == null) return null;
        Method get = Class.forName(HMI_SERVICE).getMethod("getModel", new Class[] { Integer.TYPE });
        Object m = get.invoke(hmi, new Object[] { new Integer(KOMBI_ZOOM_MODEL) });
        return m != null && Class.forName(MODEL_APP).isInstance(m) ? m : null;
    }

    private static void setListener(Object model, Object listener) throws Exception {
        Method set = Class.forName(MODEL_APP).getMethod("setRangeListener", new Class[] { Class.forName(LISTENER) });
        set.invoke(model, new Object[] { listener });
    }

    /** A public no-argument method, looked up on a public type the object implements. */
    private static Object getter(Object owner, String method) throws Exception {
        Method m = publicMethod(owner.getClass(), method);
        return m == null ? null : m.invoke(owner, new Object[0]);
    }

    private static Method publicMethod(Class c, String name) {
        for (Class k = c; k != null; k = k.getSuperclass()) {
            if (java.lang.reflect.Modifier.isPublic(k.getModifiers())) {
                try { return k.getMethod(name, new Class[0]); } catch (NoSuchMethodException e) { /* next */ }
            }
            Class[] is = k.getInterfaces();
            for (int i = 0; i < is.length; i++) {
                try { return is[i].getMethod(name, new Class[0]); } catch (NoSuchMethodException e) { /* next */ }
            }
        }
        return null;
    }

    /* --- the parts host tests reach --- */

    static Object wrap(Class iface, InvocationHandler h) {
        ClassLoader cl = iface.getClassLoader();
        if (cl == null) cl = RollerZoom.class.getClassLoader();
        return Proxy.newProxyInstance(cl, new Class[] { iface }, h);
    }

    /** Roller steps of one event: increment = +n, decrement = -n (positive = zoom out unless
     *  inverted); 0 for anything else. */
    static int steps(String method, int n, boolean invert) {
        int s;
        if ("increment".equals(method)) s = n;
        else if ("decrement".equals(method)) s = -n;
        else return 0;
        return invert ? -s : s;
    }

    static byte[] datagram(byte[] tag, int steps) {
        byte[] d = new byte[8];
        System.arraycopy(tag, 0, d, 0, 4);
        d[4] = (byte) (steps >>> 24);
        d[5] = (byte) (steps >>> 16);
        d[6] = (byte) (steps >>> 8);
        d[7] = (byte) steps;
        return d;
    }

    static byte[] tagBytes(String tag) {
        byte[] t = new byte[4];
        for (int i = 0; i < 4; i++) t[i] = (byte) (tag != null && i < tag.length() ? tag.charAt(i) : ' ');
        return t;
    }

    /** The forwarding listener's logic. Runs on the HMI's thread. */
    static final class Router implements InvocationHandler {
        final int modelId;
        final boolean invert;
        final StepSink sink;
        volatile Object target;             /* the factory listener */
        volatile boolean live;
        volatile int handled;

        Router(int modelId, boolean invert, StepSink sink) {
            this.modelId = modelId;
            this.invert = invert;
            this.sink = sink;
        }

        public Object invoke(Object self, Method m, Object[] args) throws Throwable {
            String name = m.getName();
            if (m.getDeclaringClass() == Object.class) {
                if ("equals".equals(name)) return self == args[0] ? Boolean.TRUE : Boolean.FALSE;
                if ("hashCode".equals(name)) return new Integer(System.identityHashCode(self));
                return "RollerZoom listener";
            }
            if (live && args != null && args.length == 3 && args[0] instanceof Integer && args[1] instanceof Integer
                    && ((Integer) args[0]).intValue() == modelId) {
                int s = steps(name, ((Integer) args[1]).intValue(), invert);
                if (s != 0) {
                    handled++;
                    try { sink.steps(s); } catch (Throwable t) { /* the sink logs its own failures */ }
                    return null;
                }
            }
            Object t = target;
            if (t == null) return null;
            try {
                return m.invoke(t, args);
            } catch (InvocationTargetException e) {
                throw e.getTargetException();      /* the factory's own exception, as without us */
            }
        }
    }
}
