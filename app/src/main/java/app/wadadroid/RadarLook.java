// SPDX-License-Identifier: GPL-3.0-or-later
package app.wadadroid;

import java.util.Arrays;
import java.util.Map;

/** What the user chose for the radar wallpaper. Never changed once made. No Android here. */
final class RadarLook {
    /** One thing to choose. What is saved is the number of the choice, so their order must stay. */
    enum Choice {
        COLOR(0, 0, 8), HUE(170, 0, 359), BACK(0, 0, 2), LIGHT(100, 30, 100),
        NAMES(0, 0, 2), LOCKED(1, 0, 1), OLD(1, 0, 1),
        MOVE(0, 0, 4), SPEED(1, 0, 2), LASTS(3, 0, 3), SMOOTH(0, 0, 1), ANYWAY(0, 0, 1), FADE(0, 0, 5),
        SIZE(2, 0, 2), PLACE(1, 0, 2), RINGS(1, 0, 1), FAR(0, 0, 1);

        final int usual, least, most;
        Choice(int usual, int least, int most) { this.usual = usual; this.least = least; this.most = most; }
    }

    /** COLOR: first the ready-made ones of {@link #COLORS}, then these. */
    static final int PHONE = 7, OWN = 8;
    static final int GLOW = 1, TINT = 2;                     // BACK; 0 is black
    static final int NEAREST = 1;                            // NAMES; 0 is none, 2 is all that fit
    static final int SWEEP = 0, PULSE = 1, PING = 2, STILL = 3, LIVE = 4;   // MOVE

    /** The radar itself, a node heard lately, an older one, and the background. */
    static final int[][] COLORS = {
            {0x19D6C2, 0xFFC857, 0x9DB5B1, 0x000400},   // teal, wadamesh's own
            {0x3DDC5B, 0xE4FFB0, 0x86A68B, 0x000400},   // green
            {0xFFB000, 0xFFF0C4, 0xB59A66, 0x040200},   // amber
            {0x4DA3FF, 0xFFD479, 0x93A6BD, 0x000206},   // blue
            {0xB388FF, 0xFFC857, 0xA79DB8, 0x020006},   // violet
            {0xFF4D3D, 0xFF9E80, 0x9C5A52, 0x040000},   // red: kind to eyes that are used to the dark
            {0xC4CCD2, 0xFFFFFF, 0x8C9399, 0x000000},   // white
    };

    private static final int[] TURN_MS = {12000, 8000, 4000};
    private static final long[] LASTS_MS = {30000, 60000, 300000, Long.MAX_VALUE};
    private static final long[] FADE_MS = {0, 60000, 600000, 3600000, 6 * 3600000, 24 * 3600000};
    private static final float[] SIZES = {0.6f, 0.8f, 1}, PLACES = {0.28f, 0.45f, 0.66f};

    private final int[] v = new int[Choice.values().length];
    private boolean page;

    /** From what is saved. Anything missing or out of range is as usual. */
    static RadarLook of(Map<String, ?> saved) {
        RadarLook l = new RadarLook();
        for (Choice c : Choice.values()) {
            Object o = saved.get(c.name());
            int n = o instanceof Integer ? (Integer) o : c.usual;
            l.v[c.ordinal()] = n < c.least || n > c.most ? c.usual : n;
        }
        return l;
    }

    /** For the radar's own page: the beam turns, and there are lines too. */
    static RadarLook page(int color) {
        RadarLook l = of(java.util.Collections.emptyMap());
        l.page = true;
        l.v[Choice.COLOR.ordinal()] = color;
        l.v[Choice.NAMES.ordinal()] = 2;
        l.v[Choice.FAR.ordinal()] = 1;
        l.v[Choice.FADE.ordinal()] = 3;
        return l;
    }

    boolean same(RadarLook o) { return Arrays.equals(v, o.v); }
    int get(Choice c) { return v[c.ordinal()]; }
    boolean is(Choice c) { return get(c) != 0; }

    boolean moves() { return get(Choice.MOVE) != STILL; }
    /** Moves only when the radio hears something. */
    boolean live() { return get(Choice.MOVE) == LIVE; }
    int turnMs() { return TURN_MS[get(Choice.SPEED)]; }
    /** How long it moves after it came into sight. */
    long lastsMs() { return live() ? Long.MAX_VALUE : LASTS_MS[get(Choice.LASTS)]; }   // Live rests by itself
    /** How long a line stays once its packet has come by. 0: it goes with the packet, in 3 s. */
    long fadeMs() { return live() || page ? FADE_MS[get(Choice.FADE)] : 0; }
    /** What is left of a line of this age, 1 to 0. One from the future was drawn before the phone's clock was set back. */
    static float left(long age, long fadeMs) { return age >= fadeMs || age < -60000 ? 0 : 1 - Math.max(0, age) / (float) fadeMs; }
    /** So often does a line that fades look any different. */
    static long stepMs(long fadeMs) { return Math.max(1000, fadeMs / 60); }
    /** Of the largest circle that fits. */
    float size() { return SIZES[get(Choice.SIZE)]; }
    /** Where its middle is, from the top (0) to the bottom (1) of an upright screen. */
    float place() { return PLACES[get(Choice.PLACE)]; }

    /** How strongly it moves, 0 to 1, this long after it came into sight: it fades in, and out at the end. */
    float strength(long ms) {
        if (!moves() || ms < 0 || ms >= lastsMs()) return 0;
        return Math.min(1, Math.min(0.05f + ms / 600f, (lastsMs() - ms) / 1500f));
    }

    /** How far the turn is, 0 to 1. */
    float turn(long ms) { return (float) (ms % turnMs()) / turnMs(); }

    /** How long ago, 0 to 1 turns, the beam or the wave passed a node in this direction (degrees) and at this radius (0 to 1). */
    static float since(int move, float turn, float bearing, float radius) {
        float at = move == SWEEP ? bearing / 360 : move == PULSE ? radius * 0.98f : (bearing * 7 % 360) / 360;   // PING: each in its own time
        float d = turn - at;
        return d - (float) Math.floor(d);
    }
}
