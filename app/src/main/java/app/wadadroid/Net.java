// SPDX-License-Identifier: GPL-3.0-or-later
package app.wadadroid;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

/**
 * Is there internet worth waiting for? A radio's own Wi-Fi, a hotel's sign-in page or one bar of
 * signal all look like a network, so one failed request counts too: for a few seconds where
 * Android has seen the internet work, for a minute where it has not. Any thread.
 */
final class Net {
    private static final long GOOD_MS = 5000, DOUBTFUL_MS = 60000;

    interface Listener { void internet(boolean there); }

    private final ConnectivityManager cm;
    private final Listener listener;
    private final Handler main = new Handler(Looper.getMainLooper());
    private volatile Network now;   // the default network, if it offers internet
    private Network failed;
    private long until;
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

    Net(Context c, Listener listener) {
        cm = c.getSystemService(ConnectivityManager.class);
        this.listener = listener;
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
        synchronized (this) { return n == null || n.equals(failed) && SystemClock.elapsedRealtime() < until ? null : n; }
    }

    /** A request over this network got no answer. */
    void failed(Network n) {
        NetworkCapabilities c = cm.getNetworkCapabilities(n);
        boolean good = c != null && c.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED);
        synchronized (this) {
            failed = n;
            until = SystemClock.elapsedRealtime() + (good ? GOOD_MS : DOUBTFUL_MS);
        }
        tell();
        main.postDelayed(this::tell, (good ? GOOD_MS : DOUBTFUL_MS) + 50);   // then it is worth another try
    }

    void worked() { if (forget()) tell(); }

    private synchronized boolean forget() {
        boolean had = failed != null;
        failed = null;
        return had;
    }

    /** One at a time, or an older answer could be the last one told. The listener only posts. */
    private synchronized void tell() {
        boolean there = usable() != null;
        if (told != null && told == there) return;
        told = there;
        listener.internet(there);
    }
}
