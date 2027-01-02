// SPDX-License-Identifier: GPL-3.0-or-later
package app.wadadroid;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class RadarTest {
    private static RadarLook look(Object... pairs) {
        java.util.Map<String, Object> m = new java.util.HashMap<>();
        for (int i = 0; i < pairs.length; i += 2) m.put((String) pairs[i], pairs[i + 1]);
        return RadarLook.of(m);
    }

    @Test public void wallpaperIsAsUsualUnlessChosen() {
        RadarLook l = look("COLOR", 99, "SIZE", "big", "HUE", -1);   // what no version of the app would save
        for (RadarLook.Choice c : RadarLook.Choice.values()) assertEquals(c.name(), c.usual, l.get(c));
        assertFalse(l.is(RadarLook.Choice.NAMES));
        assertEquals(2, look("NAMES", 2).get(RadarLook.Choice.NAMES));
    }

    @Test public void wallpaperMovesForAsLongAsChosen() {
        assertTrue(look().strength(0) > 0);
        assertEquals(1, look().strength(30000), 0);
        assertEquals(1, look().strength(86400000L * 30), 0);           // as it comes it does not stop while in sight
        assertEquals(0, look("LASTS", 1).strength(60000), 0);
        assertEquals(1, look("LASTS", 3).strength(86400000L * 30), 0);
        assertEquals(0, look("MOVE", RadarLook.STILL).strength(1000), 0);
        assertEquals(0.5f, look("SPEED", 2).turn(6000), 0.001f);
        assertTrue(look("MOVE", RadarLook.LIVE).live());
        assertEquals(1, look("MOVE", RadarLook.LIVE, "LASTS", 0).strength(3600000), 0);   // it waits as long as it takes
        assertFalse(look().live());
    }

    @Test public void linesStayForAsLongAsChosen() {
        long day = 86400000L;
        assertEquals(0, look("MOVE", RadarLook.LIVE).fadeMs());
        assertEquals(60000, look("MOVE", RadarLook.LIVE, "FADE", 1).fadeMs());
        assertEquals(day, look("MOVE", RadarLook.LIVE, "FADE", 5).fadeMs());
        assertEquals(0, look("FADE", 5).fadeMs());             // the other styles have none
        assertEquals(1, RadarLook.left(0, day), 0);
        assertEquals(0.5f, RadarLook.left(day / 2, day), 0.001f);
        assertEquals(0, RadarLook.left(day, day), 0);
        assertEquals(0, RadarLook.left(-day, day), 0);
        assertEquals(0, RadarLook.left(0, 0), 0);
        assertEquals(1000, RadarLook.stepMs(60000));
        assertEquals(1440000, RadarLook.stepMs(day));
    }

    @Test public void beamAndWavePassANodeOnce() {
        assertEquals(0, RadarLook.since(RadarLook.SWEEP, 0.25f, 90, 1), 0.001f);
        assertEquals(0.5f, RadarLook.since(RadarLook.SWEEP, 0.25f, 270, 1), 0.001f);
        assertEquals(0.1f, RadarLook.since(RadarLook.PULSE, 0.59f, 0, 0.5f), 0.001f);
        for (int move = 0; move < 3; move++) for (float t = 0; t < 1; t += 0.05f) {
            float s = RadarLook.since(move, t, 359.9f, 1);
            assertTrue(s >= 0 && s < 1);
        }
    }

    private static final long NOW = 1790000000000L, HOUR = 3600000L;
    private final MeshData d = new MeshData();

    private MeshData.Node node(String key, double lat, double lon, long heard) {
        MeshData.Node n = new MeshData.Node(key);
        n.name = key;
        n.lat = (int) Math.round(lat * 1e6);
        n.lon = (int) Math.round(lon * 1e6);
        n.heard = heard;
        d.nodes.put(key, n);
        return n;
    }

    private void radioAt(double lat, double lon) {
        d.lat = (int) Math.round(lat * 1e6);
        d.lon = (int) Math.round(lon * 1e6);
    }

    @Test public void knowsDistanceAndDirection() {
        radioAt(52.37, 4.89);
        node("a", 52.4, 4.95, NOW);
        node("b", 52.0, 4.89, NOW);
        node("c", 52.37, 4.88, NOW);
        Radar r = Radar.of(d, NOW);
        assertEquals("c", r.dots.get(0).name);
        assertEquals(270, r.dots.get(0).bearing, 0.1);
        assertEquals(5.26, r.dots.get(1).km, 0.01);
        assertEquals(50.7, r.dots.get(1).bearing, 0.1);
        assertEquals(180, r.dots.get(2).bearing, 0.001);
        assertEquals(r.dots.get(2).km, r.reach(), 0);
    }

    @Test public void worksAcrossTheDateLine() {
        radioAt(0, 179.9);
        node("a", 0, -179.9, NOW);
        Radar r = Radar.of(d, NOW);
        assertEquals(22.2, r.dots.get(0).km, 0.1);
        assertEquals(90, r.dots.get(0).bearing, 0.001);
    }

    @Test public void nodesWithoutAPositionAreOnlyCounted() {
        radioAt(52, 5);
        node("a", 52.1, 5, NOW);
        node("b", 0, 0, NOW);
        Radar r = Radar.of(d, NOW);
        assertEquals(2, r.nodes);
        assertEquals(1, r.unplaced);
        assertEquals(1, r.dots.size());
    }

    @Test public void withoutItsOwnPositionNothingIsDrawn() {
        node("a", 52.1, 5, NOW);
        Radar r = Radar.of(d, NOW);
        assertFalse(r.here);
        assertEquals(1, r.nodes);
        assertTrue(r.dots.isEmpty());
        assertEquals(0, r.reach(), 0);
    }

    @Test public void ageDecidesTheShape() {
        radioAt(52, 5);
        node("a", 52.1, 5, NOW - HOUR);
        node("b", 52.2, 5, NOW - 13 * HOUR);
        node("c", 52.3, 5, NOW - 8 * 24 * HOUR);
        node("d", 52.4, 5, 0).contact = true;
        node("e", 52.5, 5, 0);
        Radar r = Radar.of(d, NOW);
        assertEquals(3, r.nodes);
        assertTrue(r.dots.get(0).fresh);
        assertFalse(r.dots.get(1).fresh);
        assertEquals("d", r.dots.get(2).name);
        assertFalse(r.dots.get(2).fresh);
    }

    @Test public void nobodyListeningIsNotSilence() {
        radioAt(52, 5);
        node("a", 52.1, 5, NOW - 8 * 24 * HOUR);
        node("b", 52.2, 5, NOW - 16 * 24 * HOUR);
        d.lastData = NOW - 8 * 24 * HOUR;             // the app was not opened since
        Radar r = Radar.of(d, NOW);
        assertEquals(1, r.nodes);
        assertTrue(r.dots.get(0).fresh);              // it was then; the widget tells when that was
        assertEquals(1, d.heardSince(d.knownAt(NOW) - 24 * HOUR));
        d.lastData = NOW + HOUR;                      // the phone's clock was wrong then
        assertEquals(NOW, d.knownAt(NOW));
    }

    @Test public void oneFarNodeDoesNotFlattenTheRest() {
        radioAt(52, 5);
        for (int i = 1; i <= 10; i++) node("n" + i, 52 + i / 100.0, 5, NOW);
        node("far", -33, 151, NOW);
        Radar r = Radar.of(d, NOW);
        assertEquals(11, r.dots.size());
        assertEquals(1, r.far);
        assertEquals(11.1, r.reach(), 0.1);
        d.nodes.remove("far");
        assertEquals(0, Radar.of(d, NOW).far);
    }

    @Test public void norDoesItAmongFew() {
        radioAt(52, 5);
        for (int i = 1; i <= 3; i++) node("n" + i, 52 + i / 100.0, 5, NOW);
        node("far", -33, 151, NOW);
        Radar r = Radar.of(d, NOW);
        assertEquals(1, r.far);
        assertEquals(3.3, r.reach(), 0.1);
    }

    @Test public void theScaleSpreadsOutNearNodes() {
        assertEquals(0, Radar.radius(0, 100), 0);
        assertEquals(0.1, Radar.radius(1, 100), 1e-9);
        assertEquals(1, Radar.radius(100, 100), 0);
        assertEquals(1, Radar.radius(200, 100), 0);
        assertEquals(0, Radar.radius(0, 0), 0);
    }
}
