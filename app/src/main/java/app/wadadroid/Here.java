// SPDX-License-Identifier: GPL-3.0-or-later
package app.wadadroid;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.location.Location;

import java.util.Locale;

/**
 * Where the radar, the map and the followed node look from: the radio if it knows its position, else
 * this phone, which usually is next to it. Android tells an app where the phone is only while it is in
 * sight, so that is when it is noted, and only if the user allowed WadaDroid to know it. It is not sent
 * anywhere, but the map widget gets the map pieces around it.
 */
final class Here {
    private static final String WHERE = "here", WHEN = "here at";
    private static final long OLD = 3 * 86400000L, RECENT = 3600000;

    final double[] at;      // {lat, lon} in degrees, or null
    final boolean phone;    // it is the phone's
    final long since;       // it was there then, and may have moved; 0 = it is there now

    private Here(double[] at, boolean phone, long since) { this.at = at; this.phone = phone; this.since = since; }

    static Here of(Context c, MeshData d) {
        double[] radio = Radar.radio(d);
        if (radio != null) return new Here(radio, false, 0);
        String s = WidgetKit.prefs(c).getString(WHERE, "");
        long when = WidgetKit.prefs(c).getLong(WHEN, 0), age = System.currentTimeMillis() - when;
        if (s.isEmpty() || age < 0 || age > OLD) return new Here(null, false, 0);
        String[] p = s.split(",");
        return new Here(new double[]{Double.parseDouble(p[0]), Double.parseDouble(p[1])}, true, age > RECENT ? when : 0);
    }

    static void note(Context c) {
        if (c.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED
                && c.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            WidgetKit.prefs(c).edit().remove(WHERE).remove(WHEN).apply();   // no longer allowed
            return;
        }
        Location l = Weather.lastKnown(c);
        if (l == null || l.getTime() <= WidgetKit.prefs(c).getLong(WHEN, 0)) return;
        WidgetKit.prefs(c).edit().putString(WHERE, String.format(Locale.ROOT, "%.3f,%.3f", l.getLatitude(), l.getLongitude()))
                .putLong(WHEN, Math.min(l.getTime(), System.currentTimeMillis())).apply();   // its clock may be ahead
    }
}
