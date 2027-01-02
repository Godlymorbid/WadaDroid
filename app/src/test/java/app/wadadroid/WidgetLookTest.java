// SPDX-License-Identifier: GPL-3.0-or-later
package app.wadadroid;

import static org.junit.Assert.*;

import app.wadadroid.WidgetLook.Choice;

import org.junit.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class WidgetLookTest {
    private static final long NOW = 1790000000000L, HOUR = 3600000L;
    private final MeshData d = new MeshData();

    private MeshData.Node node(String key, int type, double lat, double lon, long heard) {
        MeshData.Node n = new MeshData.Node(key);
        n.name = key;
        n.type = type;
        n.lat = (int) Math.round(lat * 1e6);
        n.lon = (int) Math.round(lon * 1e6);
        n.heard = heard;
        d.nodes.put(key, n);
        return n;
    }

    private static WidgetLook look(Choice c, int value) { return WidgetLook.USUAL.with(c, value); }

    @Test public void eachWidgetHasItsOwnChoices() {
        Map<String, Object> saved = new HashMap<>();
        saved.put(Choice.COLOR.key(12), 3);
        saved.put(Choice.HOURS.key(1), 2);
        saved.put(Choice.BACK.key(12), 9);        // what no version of the app would save
        saved.put(Choice.KINDS.key(12), "all");
        assertTrue(WidgetLook.of(saved, 12).same(look(Choice.COLOR, 3)));
        assertEquals(12, WidgetLook.of(saved, 1).hours());
        assertTrue(WidgetLook.of(saved, 2).same(WidgetLook.USUAL));
    }

    @Test public void unchangedIsAsBefore() {
        WidgetLook l = WidgetLook.USUAL;
        assertEquals(7 * 24 * HOUR, l.heardMs());
        assertEquals(24 * HOUR, l.sinceMs());
        assertEquals(24, l.hours());
        assertEquals(7, l.days());
        assertEquals(0, l.linesMs());
        assertEquals(0, l.rangeKm(true), 0);
        assertFalse(l.picks());
    }

    @Test public void rangesAreInTheChosenUnit() {
        assertEquals(10, look(Choice.RANGE, 3).rangeKm(false), 0);
        assertEquals(16.09, look(Choice.RANGE, 3).rangeKm(true), 0.01);
        assertEquals(10, look(Choice.RANGE, 3).with(Choice.UNITS, WidgetLook.KM).rangeKm(true), 0);
        assertEquals(16.09, look(Choice.RANGE, 3).with(Choice.UNITS, WidgetLook.MILES).rangeKm(false), 0.01);
    }

    @Test public void showsOnlyTheChosenNodes() {
        d.lat = 52000000; d.lon = 5000000;
        node("hill", MeshData.REPEATER, 52.01, 5, NOW - HOUR);
        node("ana", MeshData.CHAT, 52.02, 5, NOW - 20 * HOUR);
        node("room", MeshData.ROOM, 52.5, 5, NOW - 100 * HOUR);
        node("known", MeshData.CHAT, 52.03, 5, 0).contact = true;
        double[] from = Radar.radio(d);
        assertEquals(4, Radar.of(d, NOW, from).dots.size());
        assertEquals("hill", Radar.of(d, NOW, from, look(Choice.KINDS, WidgetLook.REPEATERS), 0).dots.get(0).key);
        assertEquals(1, Radar.of(d, NOW, from, look(Choice.KINDS, WidgetLook.REPEATERS), 0).nodes);
        assertEquals(2, Radar.of(d, NOW, from, look(Choice.KINDS, WidgetLook.PEOPLE), 0).nodes);
        assertEquals(1, Radar.of(d, NOW, from, look(Choice.KINDS, WidgetLook.OTHERS), 0).nodes);
        assertEquals(1, Radar.of(d, NOW, from, look(Choice.HEARD, 1), 0).nodes);   // 12 h: one never heard is not in it
        assertEquals(2, Radar.of(d, NOW, from, look(Choice.HEARD, 2), 0).nodes);
    }

    @Test public void aChosenDistanceIsTheOuterRing() {
        d.lat = 52000000; d.lon = 5000000;
        node("near", MeshData.CHAT, 52.01, 5, NOW);
        node("away", MeshData.CHAT, 52.5, 5, NOW);
        Radar r = Radar.of(d, NOW, Radar.radio(d), look(Choice.RANGE, 3), 10);
        assertEquals(10, r.reach(), 0);
        assertEquals(1, r.far);
        assertEquals(10, Radar.of(new MeshData(), NOW, new double[]{1, 1}, look(Choice.RANGE, 3), 10).reach(), 0);   // also without nodes
    }

    @Test public void linesNeedBothEnds() {
        d.lat = 52000000; d.lon = 5000000;
        node("hill", MeshData.REPEATER, 52.01, 5, NOW);
        node("harbor", MeshData.REPEATER, 52.02, 5, NOW);
        d.lines.put(MeshData.line("hill", "harbor"), NOW - HOUR / 2);
        d.lines.put(MeshData.line("hill", MeshData.ME), NOW - HOUR / 4);
        d.lines.put(MeshData.line("hill", "gone"), NOW);
        d.lines.put(MeshData.line("harbor", MeshData.ME), NOW - 2 * HOUR);
        Radar r = Radar.of(d, NOW);
        List<Radar.Link> l = r.links(NOW, HOUR, true);
        assertEquals(2, l.size());
        assertEquals(0.5f, l.get(0).left, 0.001f);
        assertEquals(0.75f, l.get(1).left, 0.001f);
        assertTrue(l.get(1).a == null || l.get(1).b == null);   // the middle
        assertEquals(1, r.links(NOW, HOUR, false).size());      // the radio is not in the middle
        assertEquals(0, r.links(NOW, 0, true).size());
    }

    @Test public void tellsPeopleFromGroups() {
        MeshData.Message person = new MeshData.Message(), channel = new MeshData.Message(), room = new MeshData.Message();
        channel.channel = 0;
        room.room = "ab";
        assertTrue(WidgetLook.USUAL.wants(person) && WidgetLook.USUAL.wants(channel) && WidgetLook.USUAL.wants(room));
        WidgetLook l = look(Choice.CHATS, WidgetLook.PERSONAL);
        assertTrue(l.wants(person) && !l.wants(channel) && !l.wants(room));
        l = look(Choice.CHATS, WidgetLook.GROUPS);
        assertTrue(!l.wants(person) && l.wants(channel) && l.wants(room));
    }
}
