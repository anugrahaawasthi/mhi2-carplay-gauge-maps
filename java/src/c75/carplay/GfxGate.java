/* SPDX-License-Identifier: GPL-3.0-or-later */
package c75.carplay;

import de.audi.tghu.navi.app.Navigation;
import de.audi.tghu.navi.app.cluster.UpdateGfxState;
import de.audi.tghu.navi.app.eventbus.IEvent;
import de.audi.tghu.navi.app.eventbus.IEventSource;
import de.audi.tghu.navi.app.eventbus.IEventSubscriber;

/**
 * Stands between the cluster's graphics-stream status and the HMI while the CarPlay map shows.
 *
 * The HMI's GfxStreamController subscribes to UpdateGfxState events on the KOMO DSI handler's
 * event bus; each one calls ClusterService.mostAvailable(state == 1) and re-picks the cluster
 * view. Those states describe the car's own map renderer, which does not run while CarPlay is
 * up, so they keep marking the map invalid and the cluster drops to its arrow over the CarPlay
 * map (car test 0.1.11). While installed, this subscriber forwards every event to the HMI's
 * own subscriber, except state 0 ("unavailable") while its lease is fresh.
 *
 * Safety (nothing here may outlive its purpose):
 *  - Memory only: the subscriber list lives in the HMI process; an MMI restart, crash or power
 *    loss rebuilds the stock subscription (Navigation.initialize -> connectTo).
 *  - Dead-man lease: events are held back only while the lease, renewed by c75cp every 200 ms
 *    while the map is proven live, is fresh. If c75cp stops renewing for any reason, the gate
 *    passes everything on within LEASE_MS: stock behaviour, even if never uninstalled.
 *  - At most one gate: a new install first removes any earlier one (another bridge instance).
 *  - Install is transactional; uninstall puts the original back first and is retried by the
 *    caller until it succeeds (the gate stays transparent meanwhile).
 *  - The event bus is copy-on-write and synchronized (EventBus.subscribe/unsubscribe/publish),
 *    so swapping subscribers from our thread cannot break a dispatch in progress.
 */
final class GfxGate implements IEventSubscriber {
    static final long LEASE_MS = 2000;

    private static GfxGate current;          /* the one gate subscribed, if any */

    private final IEventSource source;
    private final IEventSubscriber original;
    private volatile long leaseUntil;        /* System.currentTimeMillis() bound; 0 = expired */
    private volatile int lastState = -1;     /* last state seen, replayed to the HMI on uninstall */
    private int lastLogged = -2;

    private GfxGate(IEventSource source, IEventSubscriber original) {
        this.source = source;
        this.original = original;
    }

    /** Swaps itself in for the HMI's subscriber; null (and nothing changed) on any problem. */
    static synchronized GfxGate install() {
        if (current != null && !current.uninstallLocked()) return null;   /* never two gates */
        IEventSource source;
        IEventSubscriber original;
        try {
            Navigation nav = Navigation.getInstance();
            if (nav == null || nav.getDSIKOMOManager() == null) return null;
            Object gfx = nav.getGfxStreamController();
            if (gfx == null) return null;
            java.lang.reflect.Field f = gfx.getClass().getDeclaredField("updateGfxStateSubscriber");
            f.setAccessible(true);
            original = (IEventSubscriber) f.get(gfx);
            source = nav.getDSIKOMOManager().getDSIDefaultHandler();
            if (original == null || source == null) return null;
        } catch (Throwable t) {
            Log.e("gfx gate: HMI objects", t);
            return null;
        }
        GfxGate g = new GfxGate(source, original);
        try {
            source.subscribe(UpdateGfxState.class, g);          /* ours first: never no subscriber */
        } catch (Throwable t) {
            Log.e("gfx gate subscribe", t);
            return null;
        }
        try {
            source.unsubscribe(UpdateGfxState.class, original);
        } catch (Throwable t) {
            Log.e("gfx gate: original stays subscribed; rolling back", t);
            try { source.unsubscribe(UpdateGfxState.class, g); } catch (Throwable u) { Log.e("gfx gate rollback", u); }
            return null;
        }
        current = g;
        Log.i("gfx gate installed");
        return g;
    }

    /** Held back only while renewed: called every 200 ms while the CarPlay map is proven live. */
    void renew() { leaseUntil = System.currentTimeMillis() + LEASE_MS; }

    void expire() { leaseUntil = 0; }

    /** Puts the HMI's own subscriber back and tells it the last real state. False: try again. */
    boolean uninstall() {
        expire();                                               /* transparent from here on */
        synchronized (GfxGate.class) {                          /* the one lock install uses too */
            return uninstallLocked();
        }
    }

    private boolean uninstallLocked() {
        try {
            source.subscribe(UpdateGfxState.class, original);   /* original back first */
        } catch (Throwable t) {
            Log.e("gfx gate: resubscribe the HMI (will retry)", t);
            return false;
        }
        try {
            source.unsubscribe(UpdateGfxState.class, this);
        } catch (Throwable t) {
            /* both subscribed: this one is transparent, so the HMI just sees duplicates */
            Log.e("gfx gate: unsubscribe (will retry)", t);
            return false;
        }
        if (current == this) current = null;
        int s = lastState;
        if (s >= 0) {
            try { original.notify(new UpdateGfxState(s)); } catch (Throwable t) { Log.e("gfx gate replay", t); }
        }
        Log.i("gfx gate removed" + (s >= 0 ? ", HMI told state " + s : ""));
        return true;
    }

    public void notify(IEvent event) {
        int s = -1;
        try {
            if (event instanceof UpdateGfxState) s = ((UpdateGfxState) event).getGfxState();
        } catch (Throwable t) {
            s = -1;
        }
        if (s >= 0) lastState = s;
        boolean hold = ClusterBridge.gfxSwallows(s, System.currentTimeMillis(), leaseUntil, LEASE_MS);
        if (s != lastLogged) {
            Log.i("car gfx state " + s + (hold ? ": held back while the CarPlay map shows" : ": passed on"));
            lastLogged = s;
        }
        if (hold) return;
        original.notify(event);
    }
}
