// SPDX-License-Identifier: GPL-3.0-or-later
package app.wadadroid;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class MapLookTest {
    @Test public void theMiddleIsInTheMiddle() {
        MapLook m = MapLook.of(52.37, 4.89, 5, 400, 300, 256);
        assertEquals(200, m.px(4.89), 0.01);
        assertEquals(150, m.py(52.37), 0.01);
        assertTrue(m.px(4.95) > 200 && m.py(52.40) < 150);   // east is right, north is up
    }

    @Test public void allOfItFitsAndNotMuchMore() {
        for (double km : new double[]{0.5, 3, 40, 900}) {
            MapLook m = MapLook.of(45, 9, km, 400, 400, 256);
            double r = m.px(9 + km / (111.32 * Math.cos(Math.toRadians(45)))) - 200;
            assertTrue(km + ": " + r, r < 190 && (r > 80 || m.zoom == MapLook.MAX_ZOOM));
        }
    }

    @Test public void tilesAreWhereTheMapHasThem() {   // openstreetmap.org: 13/4210/2692 holds this place
        MapLook m = MapLook.of(52.3739, 5.0318, 1.2, 10, 10, 256);
        int z = m.zoom;
        double n = Math.pow(2, z);
        int x = (int) Math.floor((m.left + 5) / 256), y = (int) Math.floor((m.top + 5) / 256);
        double lat = Math.toRadians(52.3739);
        assertEquals((int) Math.floor((5.0318 + 180) / 360 * n), x);
        assertEquals((int) Math.floor((1 - Math.log(Math.tan(lat) + 1 / Math.cos(lat)) / Math.PI) / 2 * n), y);
    }

    @Test public void worksAcrossTheDateLine() {
        MapLook m = MapLook.of(0, 179.9, 30, 400, 400, 256);
        assertTrue(m.px(-179.9) > 200 && m.px(-179.9) < 400);
    }
}