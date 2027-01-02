// SPDX-License-Identifier: GPL-3.0-or-later
package app.wadadroid;

import java.util.Arrays;
import java.util.Map;

/** What the user chose for one widget. Never changed once made. No Android here. */
final class WidgetLook {
    /** One thing to choose. 0 is as usual. What is saved is the number of the choice, so their order must stay. */
    enum Choice {
        COLOR(7), BACK(2), KINDS(3), HEARD(3), RANGE(6), LINES(3), UNITS(2), DIRECT(1), FAR(1), SINCE(3), ORDER(2), HOURS(3), DAYS(2), VOLTS(1), CHATS(2);

        final int most;
        Choice(int most) { this.most = most; }

        /** Under which name it is saved for this widget. */
        String key(int id) { return "look " + name() + " " + id; }
    }

    static final int HALF = 1, NONE = 2;                      // BACK; 0 is solid
    static final int REPEATERS = 1, PEOPLE = 2, OTHERS = 3;   // KINDS; 0 is all
    static final int KM = 1, MILES = 2;                       // UNITS; 0 is as in the phone's country
    static final int WEAKEST = 1, NEWEST = 2;                 // ORDER; 0 is strongest first
    static final int PERSONAL = 1, GROUPS = 2;                // CHATS; 0 is all

    /** In the user's own unit. 0: as far as the nodes need. */
    static final int[] RANGES = {0, 2, 5, 10, 25, 50, 100};
    private static final long HOUR = 3600000L, DAY = 24 * HOUR;
    private static final long[] HEARD_MS = {7 * DAY, 12 * HOUR, DAY, 3 * DAY}, LINES_MS = {0, HOUR, 6 * HOUR, DAY}, SINCE_MS = {DAY, HOUR, 6 * HOUR, 7 * DAY};
    private static final int[] HOURS = {24, 6, 12, 48}, DAYS = {7, 1, 3};

    static final WidgetLook USUAL = new WidgetLook(new int[Choice.values().length]);

    private final int[] v;

    private WidgetLook(int[] v) { this.v = v; }

    /** From what is saved. Anything missing or out of range is as usual. */
    static WidgetLook of(Map<String, ?> saved, int id) {
        int[] v = new int[Choice.values().length];
        for (Choice c : Choice.values()) {
            Object o = saved.get(c.key(id));
            int n = o instanceof Integer ? (Integer) o : 0;
            v[c.ordinal()] = n < 0 || n > c.most ? 0 : n;
        }
        return new WidgetLook(v);
    }

    WidgetLook with(Choice c, int value) {
        int[] n = v.clone();
        n[c.ordinal()] = value;
        return new WidgetLook(n);
    }

    boolean same(WidgetLook o) { return Arrays.equals(v, o.v); }
    int get(Choice c) { return v[c.ordinal()]; }
    boolean is(Choice c) { return get(c) != 0; }

    boolean wants(MeshData.Node n) {
        boolean repeater = n.type == MeshData.REPEATER, other = n.type == MeshData.ROOM || n.type == MeshData.SENSOR;
        switch (get(Choice.KINDS)) {
            case REPEATERS: return repeater;
            case PEOPLE: return !repeater && !other;
            case OTHERS: return other;
            default: return true;
        }
    }

    /** Only some of the nodes, so that there may be none although the radio knows some. */
    boolean picks() { return is(Choice.KINDS) || is(Choice.HEARD) || is(Choice.DIRECT); }

    long heardMs() { return HEARD_MS[get(Choice.HEARD)]; }
    /** How long a line between two nodes stays. 0: there are none. */
    long linesMs() { return LINES_MS[get(Choice.LINES)]; }
    long sinceMs() { return SINCE_MS[get(Choice.SINCE)]; }
    int hours() { return HOURS[get(Choice.HOURS)]; }
    int days() { return DAYS[get(Choice.DAYS)]; }

    /** usual: what the phone's country uses. */
    boolean miles(boolean usual) { return is(Choice.UNITS) ? get(Choice.UNITS) == MILES : usual; }
    /** How far the picture reaches, or 0. */
    double rangeKm(boolean usual) { return RANGES[get(Choice.RANGE)] * (miles(usual) ? 1.609344 : 1); }

    boolean wants(MeshData.Message m) {
        boolean group = m.channel >= 0 || !m.room.isEmpty();
        return !is(Choice.CHATS) || group == (get(Choice.CHATS) == GROUPS);
    }
}
