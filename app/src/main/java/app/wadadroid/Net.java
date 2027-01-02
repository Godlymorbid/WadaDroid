// SPDX-License-Identifier: GPL-3.0-or-later
package app.wadadroid;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import java.io.IOException;

/**
 * Is there internet worth waiting for? A radio's own Wi-Fi, a hotel's sign-in page or one bar of
 * signal all look like a network, so one failed request counts too. Then there is none until a small
 * request of our own gets through: tried a few seconds later where Android has seen the internet work, then
 * less and less often. (By the clock alone the map would go black again and again: with internet wadamesh
 * waits for each piece, without it shows what it has.) Any thread.
 */
final class Net {
    private static final long[] GOOD_MS = {5000, 15000, 45000, 60000};
    private static final long DOUBTFUL_MS = 60000;

    interface Listener { void internet(boolean there); }
    /** Any answer will do. */
    interface Probe { void run(Network n) throws IOException; }

    private final ConnectivityManager cm;
    private final Listener listener;
    private final Probe probe;
    private final Runnable look = this::look;
    private final Handler main = new Handler(Looper.getMainLooper());
    private volatile Network now;   // the default network, if it offers internet
    private Network failed;        // until a probe gets through, or the network changes
    private int failures;
    private long changed;          // when it last failed, or came back
    private boolean inSight, due;  // due: the next probe waits for the app to be in sight
    private Boolean told;

    private final ConnectivityManager.NetworkCallback callback = new ConnectivityManager.NetworkCallback() {
        private Network last;
        private boolean worked;
        @Override public void onCapabilitiesChanged(Network n, NetworkCapabilities c) {
            now = c.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) ? n : null;
            boolean works = c.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED);
            boolean better = !n.equals(last) || works && !worked;   // a new network, or Android now sees it work
            last = n;
            worked = works;
            if (better) forget();
            tell();
        }
        @Override public void onLost(Network n) { now = last = null; tell(); }
    };

    Net(Context c, Listener listener, Probe probe) {
        cm = c.getSystemService(ConnectivityManager.class);
        this.listener = listener;
        this.probe = probe;
        Network n = cm.getActiveNetwork();   // until the first notice. Later it can still name one that is just lost.
        NetworkCapabilities c0 = n == null ? null : cm.getNetworkCapabilities(n);
        now = c0 != null && c0.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) ? n : null;
        cm.registerDefaultNetworkCallback(callback);
    }

    void close() {
        main.removeCallbacksAndMessages(null);
        cm.unregisterNetworkCallback(callback);
    }

    /** The network to use, or null: then answer from what is saved, at once. */
    Network usable() {
        Network n = now;
        synchronized (this) { return n == null || n.equals(failed) ? null : n; }
    }

    static long waitMs(int failures, boolean good) {
        return good ? GOOD_MS[Math.min(Math.max(failures, 1), GOOD_MS.length) - 1] : DOUBTFUL_MS;
    }

    private boolean good(Network n) {
        NetworkCapabilities c = cm.getNetworkCapabilities(n);
        return c != null && c.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED);
    }

    /** A request over this network, begun then, got no answer. Several that go wrong together are one failure. */
    void failed(Network n, long begun) {
        boolean good = good(n);
        synchronized (this) {
            if (n.equals(failed) || begun < changed || !n.equals(now)) return;
            fail(n, good);
        }
        tell();
    }

    private synchronized void fail(Network n, boolean good) {
        failed = n;
        changed = SystemClock.elapsedRealtime();
        main.removeCallbacks(look);
        main.postDelayed(look, waitMs(++failures, good));
    }

    /** Nobody looks at the map while the app is not in sight. */
    void inSight(boolean yes) {
        inSight = yes;
        if (yes && due) look();
    }

    private void look() {
        Network n;
        synchronized (this) { n = failed; }
        due = n != null && !inSight;
        if (n == null || due) return;
        new Thread(() -> {
            boolean there = true;
            try { probe.run(n); } catch (IOException | RuntimeException e) { there = false; }
            boolean good = good(n);
            synchronized (this) {
                if (!n.equals(failed)) return;
                if (there) { failed = null; changed = SystemClock.elapsedRealtime(); }   // not forgotten: a real request may still be too much
                else fail(n, good);
            }
            tell();
        }, "internet?").start();
    }

    /** A real request got its answer. One that began before another failed changes nothing: the probe decides. */
    synchronized void worked() { if (failed == null) failures = 0; }

    private synchronized void forget() {
        failed = null;
        failures = 0;
        changed = SystemClock.elapsedRealtime();
        main.removeCallbacks(look);
    }

    /** One at a time, or an older answer could be the last one told. The listener only posts. */
    private synchronized void tell() {
        boolean there = usable() != null;
        if (told != null && told == there) return;
        told = there;
        listener.internet(there);
    }
}
