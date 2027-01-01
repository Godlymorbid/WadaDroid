// SPDX-License-Identifier: GPL-3.0-or-later
package app.wadadroid;

/** Which piece of the map a widget shows. Web Mercator, as the tiles are. No Android here. */
final class MapLook {
    static final int MIN_ZOOM = 2, MAX_ZOOM = 15;

    final int zoom;
    final double left, top;   // of the picture, in its own pixels from the corner of the world
    final double tile;        // the side of a tile in those pixels

    private MapLook(int zoom, double left, double top, double tile) { this.zoom = zoom; this.left = left; this.top = top; this.tile = tile; }

    /** In the middle {lat, lon}, and everything within km of it, as large as that allows. */
    static MapLook of(double lat, double lon, double km, int w, int h, double tile) {
        int zoom = MAX_ZOOM;
        double room = Math.min(w, h) / 2.0 * 0.85;
        while (zoom > MIN_ZOOM && km * 1000 / metres(lat, zoom, tile) > room) zoom--;
        double side = tile * (1 << zoom);
        return new MapLook(zoom, x(lon) * side - w / 2.0, y(lat) * side - h / 2.0, tile);
    }

    private static double metres(double lat, int zoom, double tile) { return 40075016.7 * Math.cos(Math.toRadians(lat)) / (tile * (1 << zoom)); }
    private static double x(double lon) { return (lon + 180) / 360; }
    private static double y(double lat) {
        double s = Math.sin(Math.toRadians(Math.max(-85.05, Math.min(85.05, lat))));
        return 0.5 - Math.log((1 + s) / (1 - s)) / (4 * Math.PI);
    }

    /** Where it is in the picture. */
    double px(double lon) {
        double side = tile * (1 << zoom), v = x(lon) * side - left;
        return v > side / 2 ? v - side : v < -side / 2 ? v + side : v;   // the short way across the date line
    }
    double py(double lat) { return y(lat) * tile * (1 << zoom) - top; }
}
