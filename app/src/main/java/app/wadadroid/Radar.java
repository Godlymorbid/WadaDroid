// SPDX-License-Identifier: GPL-3.0-or-later
package app.wadadroid;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Where the nodes are, seen from the radio: distance and direction, nearest first. No Android here. */
final class Radar {
    /** Drawn filled. Repeaters often advertise only twice a day. */
    static final long FRESH = 12 * 3600000L;
    private static final long GONE = 7 * 86400000L;

    static final class Dot {
        String key, name;
        double km, bearing;   // degrees from north, clockwise
        double lat, lon;
        boolean fresh;
    }

    final List<Dot> dots = new ArrayList<>();
    final Map<String, Long> lines = new HashMap<>();   // as in MeshData
    int nodes;                // all of them
    int unplaced;             // of which without a position: counted, never drawn at an invented place
    int far;                  // of the dots, how many lie beyond the outer ring
    boolean here;             // there is a place to look from
    boolean linked;           // for the wallpaper: the radio is connected
    private double reach;

    /** Where a node is, seen from {lat, lon} in degrees. */
    static double[] kmAndBearing(double lat, double lon, MeshData.Node n) {
        double a = Math.toRadians(lat), b = Math.toRadians(n.lat / 1e6), east = Math.toRadians(n.lon / 1e6 - lon);
        double s = Math.pow(Math.sin((b - a) / 2), 2) + Math.cos(a) * Math.cos(b) * Math.pow(Math.sin(east / 2), 2);
        return new double[]{2 * 6371 * Math.asin(Math.min(1, Math.sqrt(s))),
                (Math.toDegrees(Math.atan2(Math.sin(east) * Math.cos(b),
                        Math.cos(a) * Math.sin(b) - Math.sin(a) * Math.cos(b) * Math.cos(east))) + 360) % 360};
    }

    /** The radio's position, or null. */
    static double[] radio(MeshData d) { return d.lat == 0 && d.lon == 0 ? null : new double[]{d.lat / 1e6, d.lon / 1e6}; }

    static Radar of(MeshData d, long now) { return of(d, now, radio(d)); }

    /** from: the middle, {lat, lon} in degrees, or null. */
    static Radar of(MeshData d, long now, double[] from) {
        Radar r = new Radar();
        r.here = from != null;
        long known = d.knownAt(now);
        for (MeshData.Node n : d.nodes.values()) {
            // Not heard for a week is gone; a contact without any time is drawn as an old one.
            if (n.heard == 0 ? !n.contact : known - n.heard > GONE) continue;
            r.nodes++;
            if (!n.placed()) { r.unplaced++; continue; }
            if (!r.here) continue;
            Dot p = new Dot();
            p.key = n.key;
            p.name = MeshData.nameOf(n);
            p.fresh = n.heard != 0 && known - n.heard <= FRESH;
            double[] seen = kmAndBearing(from[0], from[1], n);
            p.km = seen[0];
            p.bearing = seen[1];
            p.lat = n.lat / 1e6;
            p.lon = n.lon / 1e6;
            r.dots.add(p);
        }
        r.measure();
        r.lines.putAll(d.lines);
        return r;
    }

    /** Once the dots are there: nearest first, and how far the outer ring is. */
    void measure() {
        dots.sort((x, y) -> Double.compare(x.km, y.km));
        if (dots.isEmpty()) return;
        // One node very far away, or with a wrong position, must not press all others into the middle.
        int n = dots.size();   // with few nodes the farthest must not be its own measure
        double most = Math.max(0.5, (n < 5 ? 10 : 5) * dots.get(n < 3 ? n - 1 : (n - 1) * 3 / 4).km);
        for (Dot p : dots) if (p.km <= most) reach = Math.max(0.5, p.km); else far++;
    }

    /** The distance of the outer ring. Anything farther is drawn on it. */
    double reach() { return reach; }

    /** From the middle (0) to the outer ring (1): the square root spreads out the near ones. */
    static double radius(double km, double reach) { return reach <= 0 ? 0 : Math.sqrt(Math.min(1, km / reach)); }
}
