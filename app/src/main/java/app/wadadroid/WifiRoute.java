// SPDX-License-Identifier: GPL-3.0-or-later
package app.wadadroid;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.LinkAddress;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.UnknownHostException;

/**
 * A radio on a Wi-Fi without internet: Android then sends everything over mobile data, where the
 * radio's address leads nowhere. While the page talks to such a radio, the app uses that Wi-Fi.
 * (Tiles and forecasts name their own network, see {@link Net}.)
 */
final class WifiRoute {
    private WifiRoute() { }

    static void to(Context c, String host) {
        ConnectivityManager cm = c.getSystemService(ConnectivityManager.class);
        cm.bindProcessToNetwork(host.isEmpty() ? null : find(cm, host));
    }

    @SuppressWarnings("deprecation")   // its replacement is a callback that would come too late
    private static Network find(ConnectivityManager cm, String host) {
        if (!host.matches("\\d{1,3}(\\.\\d{1,3}){3}")) return null;
        byte[] want;
        try { want = InetAddress.getByName(host).getAddress(); } catch (UnknownHostException e) { return null; }
        for (Network n : cm.getAllNetworks()) {
            NetworkCapabilities caps = cm.getNetworkCapabilities(n);
            LinkProperties p = cm.getLinkProperties(n);
            if (caps == null || p == null || n.equals(cm.getActiveNetwork())
                    || !caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) continue;
            for (LinkAddress a : p.getLinkAddresses())
                if (a.getAddress() instanceof Inet4Address && same(a.getAddress().getAddress(), want, a.getPrefixLength())) return n;
        }
        return null;
    }

    static boolean same(byte[] a, byte[] b, int bits) {
        for (int i = 0; i < bits; i++) if (((a[i / 8] ^ b[i / 8]) >> (7 - i % 8) & 1) != 0) return false;
        return true;
    }
}
